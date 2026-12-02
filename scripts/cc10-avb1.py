#!/usr/bin/env python3
"""Inspect or append an AVB 1.0 boot signature using Magisk's test key.

Layout follows Magisk v25.2's signing/SignBoot.java and CryptoUtils.java.
This tool is for the documented CC10 boot image; it never contacts the device.
Set CC10_MAGISK_KEYS to the official v25.2 tools/keys directory when signing.
"""
import argparse
import base64
import os
from pathlib import Path
import struct
from Crypto.Hash import SHA1, SHA256, SHA512
from Crypto.PublicKey import RSA
from Crypto.Signature import pkcs1_15
from Crypto.Util.asn1 import DerObject, DerObjectId, DerOctetString, DerSequence

KEYDIR = Path(os.environ.get("CC10_MAGISK_KEYS", "."))
ALGOS = {
    "1.2.840.113549.1.1.5": SHA1,
    "1.2.840.113549.1.1.11": SHA256,
    "1.2.840.113549.1.1.13": SHA512,
}

def image_size(data):
    if len(data) < 2048 or data[:8] != b"ANDROID!":
        raise ValueError("Not an Android boot image")
    u32 = lambda offset: struct.unpack_from("<I", data, offset)[0]
    kernel, ramdisk, second, page, version = (u32(i) for i in (8, 16, 24, 36, 40))
    if page < 512 or page >= 0x02000000 or page & (page - 1):
        raise ValueError("Unsupported page size")
    align = lambda n: (n + page - 1) // page * page
    length = page + align(kernel) + align(ramdisk) + align(second)
    if 0 < version < 8:
        length += align(u32(1632))
        hdr_size = u32(1644)
        if version == 2:
            length += align(u32(1648))
            expect_hdr = 1660
        else:
            expect_hdr = 1648
        if hdr_size != expect_hdr:
            raise ValueError("Unexpected extended boot header size")
    else:
        length += align(version)
    if length > len(data):
        raise ValueError("Incomplete boot image")
    return length

def der_first(data):
    if len(data) < 2 or data[0] != 0x30:
        raise ValueError("No AVB1 DER signature")
    length_byte = data[1]
    if length_byte & 0x80:
        n = length_byte & 0x7f
        if not n or n > 4 or len(data) < 2 + n:
            raise ValueError("Invalid DER length")
        end = 2 + n + int.from_bytes(data[2:2+n], "big")
    else:
        end = 2 + length_byte
    if end > len(data):
        raise ValueError("Truncated DER signature")
    return data[:end]

def cert_der():
    pem = (KEYDIR / "verity.x509.pem").read_text()
    body = "".join(line.strip() for line in pem.splitlines() if not line.startswith("---"))
    return base64.b64decode(body, validate=True)

def verify(data):
    size = image_size(data)
    sig_der = der_first(data[size:])
    sig = DerSequence().decode(sig_der)
    if len(sig) != 5 or sig[0] != 1:
        raise ValueError("Unsupported signature structure")
    algo = DerSequence().decode(sig[2])
    oid = DerObjectId().decode(algo[0]).value
    if oid not in ALGOS:
        raise ValueError("Unsupported signature algorithm: " + oid)
    attrs = DerSequence().decode(sig[3])
    target = DerObject(0x13).decode(attrs[0]).payload.decode("ascii")
    if len(attrs) != 2 or attrs[1] != size:
        raise ValueError("Signed length does not match the image")
    signature = DerOctetString().decode(sig[4]).payload
    digest = ALGOS[oid].new(data[:size] + sig[3])
    pkcs1_15.new(RSA.import_key(sig[1])).verify(digest, signature)
    return {"target": target, "image_bytes": size, "signature_bytes": len(sig_der), "oid": oid}

def sign(data):
    size = image_size(data)
    key = RSA.import_key((KEYDIR / "verity.pk8").read_bytes())
    cert = cert_der()
    if key.public_key() != RSA.import_key(cert).public_key():
        raise ValueError("Signing key does not match certificate")
    target = DerObject(0x13, b"/boot").encode()
    attrs = DerSequence([target, size]).encode()
    signature = pkcs1_15.new(key).sign(SHA256.new(data[:size] + attrs))
    oid = DerObjectId("1.2.840.113549.1.1.11").encode()
    footer = DerSequence([1, cert, DerSequence([oid]).encode(), attrs,
                          DerOctetString(signature).encode()]).encode()
    result = data[:size] + footer
    checked = verify(result)
    if checked["target"] != "/boot":
        raise ValueError("Wrong signed target")
    return result

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("operation", choices=["verify", "sign"])
    parser.add_argument("input", type=Path)
    parser.add_argument("output", nargs="?", type=Path)
    args = parser.parse_args()
    data = args.input.read_bytes()
    if args.operation == "verify":
        print(verify(data))
    else:
        if args.output is None:
            parser.error("sign requires an output filename")
        result = sign(data)
        with args.output.open("xb") as f:
            f.write(result)
        print("Signed and verified", args.output, verify(result))

if __name__ == "__main__":
    main()
