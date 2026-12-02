# 天猫精灵 TG_S2（CCL）解锁与 Magisk root 实测记录

2026 年 11 月 19 日至 21 日，在一台 TG_S2 上完成了原始分区备份、引导解锁和 Magisk 25.2 安装。ADB 显示型号为 `AILABS_S1L`，Fastboot 也报告该产品名。样机运行 Android 8.1（SDK 27），应用 ABI 为 `armeabi-v7a,armeabi`。CC10 电池版的产品名是 `AILABS_S7`。恢复和修补应使用目标设备自身的镜像。

## 核对设备和引导锁

样机最初在 Fastboot 中报告 `unlocked: no`。后来引导锁状态核验为已解锁，冷启动时出现橙色 `warning unlock` 提示，随后进入 Android。处于 Fastboot 时用 `getvar` 查询产品名和锁状态。

```sh
fastboot devices -l
DEVICE_SERIAL='填入目标设备序列号'
fastboot -s "$DEVICE_SERIAL" getvar product
fastboot -s "$DEVICE_SERIAL" getvar unlocked
```

Fastboot 返回 `unlocked: yes` 表示引导程序已解锁。TG_S2 原厂锁定机目前没有已核实的厂商公开解锁流程。Android 通用的 OEM 解锁流程面向支持该功能的设备，通常会清除用户数据。 [Android 引导解锁说明](https://source.android.com/docs/core/architecture/bootloader/locking_unlocking)

## 进入 BootROM 并备份

样机使用 MediaTek MT8167，引导锁配置存放在 `seccfg` 分区。本次由 BootROM 接入 MTKClient，先保存原始分区。以下命令适用于 Apple Silicon Mac、Python 3.11 和本次使用的 MTKClient 版本。电脑需要安装 Android Platform Tools、Git 和 Homebrew 的 `libusb`。操作前备份个人数据，连接稳定电源，并只连接一台 MTK 设备。

从本仓库根目录运行以下命令。工作目录包含设备专属数据和原始镜像，应保存在私有位置。

```sh
export TGS2_REPO="$(pwd)"
umask 077
export TGS2_WORK="$(mktemp -d "$HOME/tgs2-unlock-work.XXXXXX")"
printf 'Private work directory: %s\n' "$TGS2_WORK"

git clone https://github.com/bkerler/mtkclient.git "$TGS2_WORK/mtkclient"
git -C "$TGS2_WORK/mtkclient" checkout --detach 118a000a83ea31c4f427fe5225abfe964546e05e
python3.11 -m venv "$TGS2_WORK/venv"
"$TGS2_WORK/venv/bin/python" -m pip install pyusb pycryptodome pycryptodomex colorama pyserial

export TGS2_PY="$TGS2_WORK/venv/bin/python"
export TGS2_MTKCLIENT="$TGS2_WORK/mtkclient"
export TGS2_LIBUSB="$(brew --prefix libusb)/lib/libusb-1.0.dylib"
cd "$TGS2_WORK"

tgs2_mtk() {
  sudo env CC10_MTKCLIENT="$TGS2_MTKCLIENT" CC10_LIBUSB="$TGS2_LIBUSB" \
    "$TGS2_PY" "$TGS2_REPO/scripts/cc10-mtk.py" "$@"
}
```

`cc10-mtk.py` 的名称来自另一台设备的记录，它在这里作为 macOS 上加载 libusb 的通用启动器使用。它只筛选 MediaTek USB 厂商 ID，不校验设备身份或分区。MTKClient 的命令与连接方式可参考其固定版本的使用说明。 [MTKClient 使用说明](https://github.com/bkerler/mtkclient/blob/118a000a83ea31c4f427fe5225abfe964546e05e/README-USAGE.md)

先运行下面的读取命令，再保持音箱连接原装电源，拔下 USB，按住顶部静音键和电源键并重新插入 USB，约 10 秒后松开。样机曾用这一组合进入读取模式，具体时机以工具检测结果为准。

```sh
set -o pipefail
TGS2_PARTS='gpt,boot,boot,system,system,seccfg,lk,lk2,recovery,odmdtbo,vendor,nvram,proinfo'
TGS2_FILES="$TGS2_WORK/gpt.bin,$TGS2_WORK/boot.img,$TGS2_WORK/boot.verify.img,$TGS2_WORK/system.img,$TGS2_WORK/system.verify.img,$TGS2_WORK/seccfg.bin,$TGS2_WORK/lk.bin,$TGS2_WORK/lk2.bin,$TGS2_WORK/recovery.bin,$TGS2_WORK/odmdtbo.bin,$TGS2_WORK/vendor.bin,$TGS2_WORK/nvram.bin,$TGS2_WORK/proinfo.bin"
tgs2_mtk r "$TGS2_PARTS" "$TGS2_FILES" 2>&1 | tee "$TGS2_WORK/backup.log"
```

核对工具报告的硬件代码 `0x8167`、BootROM 状态和设备标识。标识保留在私有日志中供后续比对。若读取中断或报错，停止并重新读取受影响的文件。若出现 `USB CORE ERROR` 和 `Errno 13: Access denied`，先处理 Mac 的 USB 权限，再重新连接。之前的日志中 `Done sending payload` 紧跟在该错误之后，不能单凭这一行认定连接成功。确保没有其他 MTKClient 进程同时占用设备。

读取成功后，将文件交还当前用户，检查两次读取并记录哈希：

```sh
sudo chown "$(id -u):$(id -g)" "$TGS2_WORK"/{gpt.bin,boot.img,boot.verify.img,system.img,system.verify.img,seccfg.bin,lk.bin,lk2.bin,recovery.bin,odmdtbo.bin,vendor.bin,nvram.bin,proinfo.bin}
cmp "$TGS2_WORK/boot.img" "$TGS2_WORK/boot.verify.img"
cmp "$TGS2_WORK/system.img" "$TGS2_WORK/system.verify.img"
(cd "$TGS2_WORK" && shasum -a 256 gpt.bin boot.img boot.verify.img system.img system.verify.img seccfg.bin lk.bin lk2.bin recovery.bin odmdtbo.bin vendor.bin nvram.bin proinfo.bin > SHA256SUMS.txt)
```

检查 GPT 表头和分区项 CRC，并核对这台样机的分区位置。下列位置是本次样机的实测值，其他布局需要单独分析。

```sh
"$TGS2_PY" - "$TGS2_WORK" <<'PY'
from pathlib import Path
import struct, sys, zlib
root = Path(sys.argv[1])
data = (root / 'gpt.bin').read_bytes()
header = bytearray(data[512:1024])
if len(header) != 512 or header[:8] != b'EFI PART':
    raise SystemExit('Invalid GPT header')
size, saved_crc = struct.unpack_from('<II', header, 12)
if not 92 <= size <= 512:
    raise SystemExit('Invalid GPT header size')
header[16:20] = bytes(4)
if zlib.crc32(header[:size]) != saved_crc:
    raise SystemExit('GPT header CRC mismatch')
lba = struct.unpack_from('<Q', header, 72)[0]
count, entry_size, entries_crc = struct.unpack_from('<III', header, 80)
start, length = lba * 512, count * entry_size
if entry_size < 128 or start + length > len(data):
    raise SystemExit('GPT partition table is incomplete')
entries = data[start:start + length]
if zlib.crc32(entries) != entries_crc:
    raise SystemExit('GPT partition table CRC mismatch')
parts = {}
for i in range(count):
    entry = entries[i * entry_size:(i + 1) * entry_size]
    if entry[:16] == bytes(16):
        continue
    first, last = struct.unpack_from('<QQ', entry, 32)
    name = entry[56:128].decode('utf-16le').split('\0', 1)[0].lower()
    if name in parts or last < first:
        raise SystemExit('Invalid or duplicate partition')
    parts[name] = (first * 512, (last - first + 1) * 512)
expected = {'seccfg': (0x880000, 0x40000), 'boot': (0x980000, 0x1000000),
            'system': (0x11c00000, 0x3d000000)}
if any(parts.get(name) != layout for name, layout in expected.items()):
    raise SystemExit('GPT layout differs from the documented device')
files = {'seccfg.bin': 0x40000, 'boot.img': 0x1000000,
         'boot.verify.img': 0x1000000, 'system.img': 0x3d000000,
         'system.verify.img': 0x3d000000}
if any((root / name).stat().st_size != size for name, size in files.items()):
    raise SystemExit('Backup file length differs from the GPT partition')
print('GPT CRCs, partition layout and backup lengths match')
PY
```

`boot` 和 `system` 各读取两次；其他分区的单次哈希只记录保存内容。上述命令不包含 `userdata`、`metadata`、`miscdata` 和 `para`。本次另外保存了这些分区，其中用户数据分段读取后合并，恢复受加密和文件系统状态影响。

## 修改并核验引导锁配置

原始 `seccfg` 备份为 256 KiB 的 V4 结构，锁状态字段为 `1`。本机还保留了 512 字节的解锁候选内容和写后读回的完整分区。对比显示读回的首扇区与候选内容一致，锁状态变为 `3`，dm-verity 字段保持原值，分区其余内容一致。之后设备出现解锁提示，并在 Fastboot 核验为已解锁。

当时曾启动 MTKClient 的 `da seccfg unlock`，其中一个并行进程后来被停止。现存备份能核对写入结果，未保留足以确认最终由哪个进程完成写入的完整日志。下面是 MTKClient 提供的对应操作方法；它没有自动比对设备身份和本机备份，使用时要逐项核对。 [MTKClient 引导锁命令](https://github.com/bkerler/mtkclient/blob/118a000a83ea31c4f427fe5225abfe964546e05e/README-USAGE.md#unlock-bootloader)

保持同一台设备连接，在同一个工作目录中重新读取 `seccfg`，比对备份，并确认日志中的设备标识与备份时一致。

```sh
tgs2_mtk r seccfg "$TGS2_WORK/seccfg-before-unlock.bin" 2>&1 | tee "$TGS2_WORK/seccfg-read.log"
sudo cmp "$TGS2_WORK/seccfg.bin" "$TGS2_WORK/seccfg-before-unlock.bin"
"$TGS2_PY" - "$TGS2_WORK/seccfg.bin" <<'PY'
from pathlib import Path
import struct, sys
data = Path(sys.argv[1]).read_bytes()
if len(data) != 0x40000 or struct.unpack_from('<4I', data) != (0x4d4d4d4d, 4, 60, 1):
    raise SystemExit('Unexpected seccfg or lock state')
print('Expected V4 locked header')
PY
```

只有设备身份、分区布局和写前内容均确认无误后，才执行解锁。解锁可能导致数据丢失或设备无法启动。

```sh
tgs2_mtk da seccfg unlock
```

检查工具输出。确认写入成功后，再完整读回。该版本的工具会通过日志报告部分失败，因此应检查输出和读回结果。

```sh
tgs2_mtk r seccfg "$TGS2_WORK/seccfg-after-unlock.bin"
sudo chown "$(id -u):$(id -g)" "$TGS2_WORK/seccfg-after-unlock.bin"
```

对比读回结果。下面检查头部和未修改区域，不能单独验证 `seccfg` 内的认证值。

```sh
"$TGS2_PY" - "$TGS2_WORK/seccfg.bin" "$TGS2_WORK/seccfg-after-unlock.bin" <<'PY'
from pathlib import Path
import struct, sys
before, after = (Path(p).read_bytes() for p in sys.argv[1:])
if len(before) != 0x40000 or len(after) != 0x40000:
    raise SystemExit('Incomplete seccfg read')
old, new = struct.unpack_from('<7I', before), struct.unpack_from('<7I', after)
if (old[:4] != (0x4d4d4d4d, 4, 60, 1) or new[:4] != (0x4d4d4d4d, 4, 60, 3)
        or old[4:] != new[4:] or before[60:] != after[60:]):
    raise SystemExit('Unexpected seccfg change')
print('Lock field changed to unlocked; other recorded fields match')
PY
```

写入和读回完成后重启设备。样机当时的重启请求后出现黑屏，拔下 USB 和电源约 5 秒，再只接回原装电源后出现橙色解锁提示，随后进入原系统。设备进入 Fastboot 后，再次执行本页开头的 `getvar unlocked`，样机返回 `yes`。若设备仍未正常启动，应先按文末的恢复方法检查连接和备份，再继续安装 Magisk。

## 核验本机备份

| 文件 | 实测记录 |
| --- | --- |
| `gpt.bin` | 主分区表的表头和分区项 CRC 均通过校验。 |
| `boot.img`、`boot.verify.img` | 两次独立完整读取均为 16 MiB，内容一致。原始 `boot` 是 Magisk 修补和撤回的基准。 |
| `system.img`、`system.verify.img` | 两次独立完整读取的 SHA-256 一致。原始镜像的数据块与内置 dm-verity 哈希树一致。 |
| `SHA256SUMS.txt` | 记录原始备份的 SHA-256。其余分区的单次读取以该清单核对保存后的内容。 |

在备份目录运行下面的命令，先核对哈希，再逐字节比较两次读取的 `boot` 和 `system`。

```sh
shasum -a 256 -c SHA256SUMS.txt &&
  cmp boot.img boot.verify.img &&
  cmp system.img system.verify.img
```

在修补前保留原始文件，单独存放生成的镜像。`userdata.img`、`metadata.bin`、`nvram.bin`、`proinfo.bin` 和原始日志留在私有备份中。样机的 `userdata.img` 是分段读取后合并的原始快照，恢复时仍受设备加密和文件系统状态影响。

## 在已解锁设备上安装 Magisk

1. 先执行 `adb devices -l`，把目标序列号填入 `DEVICE_SERIAL`。设备若显示 `unauthorized`，在音箱上确认当前电脑的 USB 调试授权。连上后执行 `adb -s "$DEVICE_SERIAL" shell id`，确认 shell 能打开。 [Android USB 调试说明](https://developer.android.com/tools/adb#Enabling)
2. 从官方发布页取得实测版本 Magisk 25.2。若设备允许安装管理器，可把匹配当前固件的本机原始 `boot.img` 复制到音箱，在 Magisk 中点「安装 → 选择并修补一个文件」。本例使用带 ramdisk 的 `boot.img`，Recovery Mode 保持关闭。完成后将生成的镜像复制回电脑，记录文件长度与 SHA-256。此样机当时遇到管理器兼容性问题，最终使用官方 Magisk 工具在电脑上离线修补并签名。 [Magisk 25.2 发布页](https://github.com/topjohnwu/Magisk/releases/tag/v25.2) · [Magisk 25.2 安装说明](https://github.com/topjohnwu/Magisk/blob/v25.2/docs/install.md#patching-images)
3. 按当前固件已确认支持的方式写入 `boot`，保持稳定供电，然后重启。样机的 Fastboot 不支持从内存临时启动镜像，也不支持 `fetch` 读回。若当前固件尚未确认支持写入 `boot`，先确认可用的写入和恢复入口。
4. 启动后打开 Magisk，核对核心版本。若管理器提示需要修复运行环境，按界面提示完成。历史安装中，管理器曾作为系统应用预置，即使核心能用也会出现兼容性提示。

当时写入的是基于本机备份修补并以 AVB 1.0 格式签名的 `boot-magisk-25.2-signed.img`。重启后从 `boot` 读回与镜像同长度的 **8,301,863 字节**，SHA-256 与写入文件一致。原始备份仍保存完整的 16 MiB 分区。

## 重启后验证

```sh
adb devices -l
DEVICE_SERIAL='填入目标设备序列号'
adb -s "$DEVICE_SERIAL" shell getprop ro.product.model
adb -s "$DEVICE_SERIAL" shell getprop sys.boot_completed
adb -s "$DEVICE_SERIAL" shell id
adb -s "$DEVICE_SERIAL" shell su -c id
```

- `sys.boot_completed` 返回 `1`，并且设备能进入桌面，表示系统已完成启动。
- 普通 shell 通常返回 `uid=2000(shell)`。Magisk 授权本次请求后，`su -c id` 应返回 `uid=0(root)`，这是当时验证 root 的结果。若返回 `Permission denied`，在 Magisk 的超级用户页面检查当前 Shell 的授权，尤其是临时授权是否已过期。
- ADB 显示 `device` 却返回 `error: closed` 时，先检查固件的调试入口和电脑授权。等普通 `shell id` 能执行，再检查 Magisk。

此后的真机验收测试通过了原厂唤醒词、已绑定家电的控制和状态查询、原厂闹钟到点响铃，以及待机时的原厂翻页时钟。项目应用可以在已授权的普通 ADB shell 下安装。 [设备准备与项目安装条件](device-setup.md)

## 黑屏与恢复

如果写入和校验已经结束，重启后仍黑屏，可以拔下 USB 和电源，等几秒后只接回原装电源，等启动画面稳定再接 USB。用 `adb devices -l` 和 `fastboot devices -l` 确认设备当前进了哪个模式。

撤回 Magisk 时，使用与当前固件匹配的原始 `boot.img`，通过已验证的恢复入口写回并核验。本次还曾单独改过 `system` 以加入当贝桌面等应用，并改变了原系统分区的完整性保护。因此只恢复 `boot` 会保留改过的 `system`。需要恢复原厂状态时，同时核对原厂 `system.img` 和恢复所需的其他原始分区。重新锁定引导程序前，先恢复完整的匹配原厂固件并确认能够正常启动。
