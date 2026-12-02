# S7 无线调试

无线调试模块为 AILABS_S7 提供基于密钥的局域网 SSH 隧道。首次配置需要已经授权的 USB ADB 和可用的 Magisk 模块安装入口。电脑准备 Go 1.26、OpenSSH、Python 3、curl 和 zip。

在仓库根目录创建专用密钥，并把示例网段换成音箱所在的 IPv4 网段。

```sh
config_dir="$HOME/.ssh/tgs7-remote"
mkdir -p -m 700 "$config_dir"
ssh-keygen -t ed25519 -f "$config_dir/client"
./scripts/tgs7-remote/build-module.sh "$config_dir/client.pub" 192.168.1.0/24 "$config_dir/S7-remote-debug.zip"
```

用 Magisk 安装生成的 ZIP。从实际音箱的安装日志复制 `SSH host public key` 后面的完整公钥。随后保存音箱的局域网地址和刚核对的设备公钥。若为客户端密钥设置了口令，先用 `ssh-add` 将其载入 SSH agent。

```sh
printf '%s\n' '192.168.1.42' > "$config_dir/address"
printf '%s\n' 'tgs7-remote ssh-ed25519 这里填设备公钥的Base64部分' > "$config_dir/known_hosts"
chmod 600 "$config_dir/address" "$config_dir/known_hosts"
```

重启音箱。电脑与音箱接入同一局域网后，可以运行下面的命令。音箱的 DHCP 地址变化时，可把新地址作为连接脚本的第一个参数。

```sh
./scripts/tgs7-remote/connect.sh
adb -s 127.0.0.1:15567 shell
```

模块先设置 IPv4 和 IPv6 防火墙，再启用 ADB 的设备端 TCP 监听。SSH 使用端口 2222，密钥认证只允许转发到音箱的 ADB 服务。调试会话仍使用 Android 的 ADB 认证。可在 Magisk 停用 `S7 Remote ADB`，重启后关闭无线调试监听。
