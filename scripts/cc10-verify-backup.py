#!/usr/bin/env python3
"""Validate backups against the GPT layout observed on one CC10 battery unit."""
import argparse
import hashlib
from pathlib import Path
import struct
import sys
import zlib

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("backup_dir", type=Path)
root = parser.parse_args().backup_dir
expected = {
    "gpt.bin": 0x16000,
    "boot.img": 0x1000000,
    "boot.verify.img": 0x1000000,
    "seccfg.bin": 0x40000,
    "lk.bin": 0x600000,
    "lk2.bin": 0x600000,
    "recovery.img": 0x1000000,
    "odmdtbo.img": 0x1000000,
    "nvram.bin": 0x500000,
    "proinfo.bin": 0x300000,
    "vendor.img": 0x10000000,
    "system.img": 0x65800000,
}
for filename, size in expected.items():
    actual = (root / filename).stat().st_size
    if actual != size:
        raise SystemExit(f"{filename}: expected {size} bytes, got {actual}")

gpt = (root / "gpt.bin").read_bytes()
header = bytearray(gpt[512:1024])
if header[:8] != b"EFI PART":
    raise SystemExit("Missing GPT header")
header_size, header_crc = struct.unpack_from("<II", header, 12)
if not 92 <= header_size <= 512:
    raise SystemExit("Invalid GPT header size")
header[16:20] = b"\x00" * 4
if zlib.crc32(header[:header_size]) != header_crc:
    raise SystemExit("GPT header CRC mismatch")
entries_lba = struct.unpack_from("<Q", header, 72)[0]
entries_count, entry_size, entries_crc = struct.unpack_from("<III", header, 80)
offset = entries_lba * 512
length = entries_count * entry_size
if entry_size < 128 or length > len(gpt) or offset + length > len(gpt):
    raise SystemExit("GPT entries extend beyond saved data")
entries = gpt[offset:offset + length]
if zlib.crc32(entries) != entries_crc:
    raise SystemExit("GPT partition array CRC mismatch")

partitions = {}
for n in range(entries_count):
    entry = entries[n * entry_size:(n + 1) * entry_size]
    if entry[:16] == bytes(16):
        continue
    first, last = struct.unpack_from("<QQ", entry, 32)
    name = entry[56:128].decode("utf-16le").split("\0", 1)[0].lower()
    partitions[name] = (last - first + 1) * 512
for filename, size in expected.items():
    if filename in ("gpt.bin", "boot.verify.img"):
        continue
    name = filename.rsplit(".", 1)[0]
    if partitions.get(name) != size:
        raise SystemExit(f"GPT size mismatch for {name}")

digests = {}
for filename in expected:
    with (root / filename).open("rb") as f:
        digests[filename] = hashlib.file_digest(f, "sha256").hexdigest()
if digests["boot.img"] != digests["boot.verify.img"]:
    raise SystemExit("The two boot reads differ")
print("GPT header and partition array CRCs match", file=sys.stderr)
print("All backup sizes match the device GPT", file=sys.stderr)
print("Two boot reads match:", digests["boot.img"], file=sys.stderr)
print("Other partitions were read once; their hashes record the saved bytes.", file=sys.stderr)
for name, digest in digests.items():
    print(f"{digest}  {name}")
