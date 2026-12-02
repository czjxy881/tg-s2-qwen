#!/usr/bin/env python3
"""Run a separately installed MTKClient with an explicit macOS libusb path.

This is only a launcher: it does not verify the device or make write commands
safe. See docs/cc10-unlock-root.md before using it.
"""
import os
from pathlib import Path
import runpy
import sys

import usb.backend.libusb1

if not os.environ.get("CC10_MTKCLIENT") or not os.environ.get("CC10_LIBUSB"):
    raise SystemExit("Set CC10_MTKCLIENT and CC10_LIBUSB")
repo = Path(os.environ["CC10_MTKCLIENT"]).expanduser().resolve()
library = Path(os.environ["CC10_LIBUSB"]).expanduser().resolve()
if not (repo / "mtk.py").is_file():
    raise SystemExit("Set CC10_MTKCLIENT to the MTKClient source directory")
if not library.is_file():
    raise SystemExit("Set CC10_LIBUSB to the libusb-1.0.dylib file")
if usb.backend.libusb1.get_backend(find_library=lambda _: str(library)) is None:
    raise SystemExit("Unable to load libusb")

sys.path.insert(0, str(repo))
from mtkclient.config.usb_ids import default_ids

if 0x0E8D not in default_ids:
    raise SystemExit("MTKClient does not include MediaTek USB IDs")
mtk_ids = dict(default_ids[0x0E8D])
default_ids.clear()
default_ids[0x0E8D] = mtk_ids
sys.argv[0] = str(repo / "mtk.py")
runpy.run_path(sys.argv[0], run_name="__main__")
