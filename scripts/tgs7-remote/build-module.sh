#!/bin/bash
set -euo pipefail

if [[ $# != 3 ]]; then
    printf 'Usage: %s CLIENT_PUBLIC_KEY IPV4_SUBNET OUTPUT_ZIP\n' "$0" >&2
    exit 2
fi

source_dir=$(cd -- "$(dirname -- "$0")" && pwd)
archive=$(python3 -c 'import os, sys; print(os.path.abspath(sys.argv[1]))' "$3")
work_dir=$(mktemp -d)
trap 'find "$work_dir" -depth -delete' EXIT
umask 077
module="$work_dir/module"
metadata="$module/META-INF/com/google/android"
mkdir -p "$metadata"

python3 - "$1" "$2" "$module" <<'PY'
import base64
import ipaddress
import sys
from pathlib import Path

key_path, subnet, directory = sys.argv[1:]
lines = Path(key_path).read_text(encoding="utf-8").strip().splitlines()
fields = lines[0].split(maxsplit=2) if len(lines) == 1 else []
if len(fields) < 2 or fields[0] != "ssh-ed25519":
    sys.exit("Expected one OpenSSH Ed25519 public key.")
try:
    key = base64.b64decode(fields[1], validate=True)
    network = ipaddress.IPv4Network(subnet, strict=False)
except ValueError as error:
    sys.exit(str(error))
if len(key) != 51 or not key.startswith(b"\0\0\0\x0bssh-ed25519\0\0\0\x20"):
    sys.exit("Invalid Ed25519 public key.")
module = Path(directory)
(module / "client.pub").write_text(" ".join(fields[:2]) + "\n", encoding="ascii")
(module / "subnet").write_text(str(network) + "\n", encoding="ascii")
PY

cp "$source_dir/module.prop" "$source_dir/customize.sh" "$source_dir/service.sh" "$module/"
(cd "$source_dir" && CGO_ENABLED=0 GOOS=linux GOARCH=arm GOARM=7 go build \
    -trimpath -ldflags='-s -w' -o "$module/tgs7-ssh" .)

installer="$metadata/update-binary"
curl --proto '=https' --proto-redir '=https' --fail --silent --show-error --location --max-time 30 \
    'https://raw.githubusercontent.com/topjohnwu/Magisk/v25.2/scripts/module_installer.sh' -o "$installer"
python3 - "$installer" <<'PY'
import hashlib
import sys
from pathlib import Path

expected = "bcf4b1d9913f3af17755569c853e0b5a75b8005f6a18eb3f86dadcc0e968c29d"
if hashlib.sha256(Path(sys.argv[1]).read_bytes()).hexdigest() != expected:
    sys.exit("The Magisk installer failed SHA-256 verification.")
PY
printf '#MAGISK\n' > "$metadata/updater-script"
(cd "$module" && zip -q -r "$work_dir/module.zip" .)
mv "$work_dir/module.zip" "$archive"
printf '%s\n' "$archive"
