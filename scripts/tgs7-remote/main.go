package main

import (
	"bytes"
	"crypto/ed25519"
	"crypto/rand"
	"crypto/x509"
	"errors"
	"flag"
	"io"
	"log"
	"net"
	"net/netip"
	"os"
	"time"

	"golang.org/x/crypto/ssh"
)

const adbHost = "127.0.0.1"
const adbPort = 5567

func main() {
	addr := flag.String("listen", "0.0.0.0:2222", "SSH IPv4 listen address")
	subnet := flag.String("subnet", "", "allowed IPv4 source CIDR")
	hostKey := flag.String("host-key", "", "private host key file")
	clientKey := flag.String("client-key", "", "authorized client public key file")
	initialize := flag.Bool("initialize", false, "create host key if absent and print its public key")
	flag.Parse()

	signer, err := loadHostKey(*hostKey, *initialize)
	if err != nil {
		log.Fatal(err)
	}
	if *initialize {
		if _, err := os.Stdout.Write(ssh.MarshalAuthorizedKey(signer.PublicKey())); err != nil {
			log.Fatal(err)
		}
		return
	}

	allowed, err := netip.ParsePrefix(*subnet)
	if err != nil || !allowed.Addr().Is4() {
		log.Fatal("an allowed IPv4 subnet is required")
	}
	encoded, err := os.ReadFile(*clientKey)
	if err != nil {
		log.Fatal(err)
	}
	key, _, _, rest, err := ssh.ParseAuthorizedKey(encoded)
	if err != nil || len(bytes.TrimSpace(rest)) != 0 || key.Type() != ssh.KeyAlgoED25519 {
		log.Fatal("expected one Ed25519 client public key")
	}
	config := &ssh.ServerConfig{
		MaxAuthTries: 2,
		PublicKeyCallback: func(metadata ssh.ConnMetadata, candidate ssh.PublicKey) (*ssh.Permissions, error) {
			if metadata.User() == "adb" && bytes.Equal(candidate.Marshal(), key.Marshal()) {
				return nil, nil
			}
			return nil, errors.New("unauthorized client")
		},
	}
	config.AddHostKey(signer)
	listener, err := net.Listen("tcp4", *addr)
	if err != nil {
		log.Fatal(err)
	}
	log.Printf("SSH listener ready on %s", listener.Addr())
	clients := make(chan struct{}, 6)
	for {
		peer, err := listener.Accept()
		if err != nil {
			log.Fatal(err)
		}
		if !allowed.Contains(peer.RemoteAddr().(*net.TCPAddr).AddrPort().Addr().Unmap()) {
			peer.Close()
			continue
		}
		select {
		case clients <- struct{}{}:
			go func() {
				defer func() { <-clients }()
				serve(peer, config)
			}()
		default:
			peer.Close()
		}
	}
}

func loadHostKey(filename string, create bool) (ssh.Signer, error) {
	data, err := os.ReadFile(filename)
	if errors.Is(err, os.ErrNotExist) && create {
		_, privateKey, err := ed25519.GenerateKey(rand.Reader)
		if err != nil {
			return nil, err
		}
		data, err = x509.MarshalPKCS8PrivateKey(privateKey)
		if err != nil {
			return nil, err
		}
		file, err := os.OpenFile(filename, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0600)
		if err != nil {
			return nil, err
		}
		_, writeErr := file.Write(data)
		if err := errors.Join(writeErr, file.Close()); err != nil {
			os.Remove(filename)
			return nil, err
		}
	} else if err != nil {
		return nil, err
	}
	privateKey, err := x509.ParsePKCS8PrivateKey(data)
	if err != nil {
		return nil, err
	}
	return ssh.NewSignerFromKey(privateKey)
}

func serve(peer net.Conn, config *ssh.ServerConfig) {
	defer peer.Close()
	peer.SetDeadline(time.Now().Add(10 * time.Second))
	conn, channels, requests, err := ssh.NewServerConn(peer, config)
	if err != nil {
		return
	}
	defer conn.Close()
	peer.SetDeadline(time.Time{})
	go ssh.DiscardRequests(requests)

	streams := make(chan struct{}, 4)
	for incoming := range channels {
		var address struct {
			Host       string
			Port       uint32
			Origin     string
			OriginPort uint32
		}
		if incoming.ChannelType() != "direct-tcpip" || ssh.Unmarshal(incoming.ExtraData(), &address) != nil ||
			address.Host != adbHost || address.Port != adbPort {
			incoming.Reject(ssh.Prohibited, "only the device ADB port can be forwarded")
			continue
		}
		select {
		case streams <- struct{}{}:
			go func() {
				defer func() { <-streams }()
				forward(incoming)
			}()
		default:
			incoming.Reject(ssh.ResourceShortage, "too many forwarded channels")
		}
	}
}

func forward(incoming ssh.NewChannel) {
	upstream, err := net.DialTimeout("tcp4", "127.0.0.1:5567", 3*time.Second)
	if err != nil {
		incoming.Reject(ssh.ConnectionFailed, "device ADB is unavailable")
		return
	}
	defer upstream.Close()
	channel, requests, err := incoming.Accept()
	if err != nil {
		return
	}
	defer channel.Close()
	go ssh.DiscardRequests(requests)
	finished := make(chan struct{})
	go func() {
		io.Copy(upstream, channel)
		upstream.(*net.TCPConn).CloseWrite()
		close(finished)
	}()
	io.Copy(channel, upstream)
	channel.CloseWrite()
	<-finished
}
