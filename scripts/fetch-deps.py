"""Fetch the exact Java and DSP dependencies used by the Android build."""

import hashlib
import os
from pathlib import Path
import subprocess
import urllib.request

ROOT = Path(__file__).resolve().parent.parent
DEPENDENCIES = ROOT / "qwen-voice" / ".dependencies"
MAVEN = "https://repo.maven.apache.org/maven2/"
ARTIFACTS = (
    (
        "annotations-13.0.jar",
        MAVEN + "org/jetbrains/annotations/13.0/annotations-13.0.jar",
        "ace2a10dc8e2d5fd34925ecac03e4988b2c0f851650c94b8cef49ba1bd111478",
    ),
    (
        "kotlin-stdlib-1.9.10.jar",
        MAVEN + "org/jetbrains/kotlin/kotlin-stdlib/1.9.10/kotlin-stdlib-1.9.10.jar",
        "55e989c512b80907799f854309f3bc7782c5b3d13932442d0379d5c472711504",
    ),
    (
        "okhttp-4.12.0.jar",
        MAVEN + "com/squareup/okhttp3/okhttp/4.12.0/okhttp-4.12.0.jar",
        "b1050081b14bb7a3a7e55a4d3ef01b5dcfabc453b4573a4fc019767191d5f4e0",
    ),
    (
        "okio-jvm-3.6.0.jar",
        MAVEN + "com/squareup/okio/okio-jvm/3.6.0/okio-jvm-3.6.0.jar",
        "67543f0736fc422ae927ed0e504b98bc5e269fda0d3500579337cb713da28412",
    ),
    (
        "tools/r8-9.5.33.jar",
        "https://dl.google.com/dl/android/maven2/com/android/tools/r8/9.5.33/r8-9.5.33.jar",
        "9743e95de295fb6f5490e21da26536e4d0921809511423122ff20328a572e7f5",
    ),
    (
        "speexdsp-1.2.1.tar.gz",
        "https://downloads.xiph.org/releases/speex/speexdsp-1.2.1.tar.gz",
        "8c777343e4a6399569c72abc38a95b24db56882c83dbdb6c6424a5f4aeb54d3d",
    ),
)


def checksum(path):
    digest = hashlib.sha256()
    with path.open("rb") as file:
        for chunk in iter(lambda: file.read(65536), b""):
            digest.update(chunk)
    return digest.hexdigest()


def fetch(name, url, expected):
    dest = DEPENDENCIES / name
    if dest.is_file() and checksum(dest) == expected:
        return
    dest.parent.mkdir(parents=True, exist_ok=True)
    partial = dest.with_suffix(dest.suffix + ".download")
    print(f"Downloading {name}", flush=True)
    try:
        with urllib.request.urlopen(url, timeout=45) as response, partial.open("wb") as file:
            for chunk in iter(lambda: response.read(65536), b""):
                file.write(chunk)
        if checksum(partial) != expected:
            raise ValueError(f"Checksum mismatch for {name}")
        os.replace(partial, dest)
    finally:
        partial.unlink(missing_ok=True)


def main():
    for artifact in ARTIFACTS:
        fetch(*artifact)
    if not (DEPENDENCIES / "speexdsp-1.2.1" / "configure").is_file():
        subprocess.run(
            ["tar", "-xzf", str(DEPENDENCIES / "speexdsp-1.2.1.tar.gz"), "-C", str(DEPENDENCIES)],
            check=True,
        )


if __name__ == "__main__":
    main()
