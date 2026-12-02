# 天猫精灵 CC10 电池版：解锁和 Magisk root

这是一台 CC10 电池版的实机记录：Fastboot 产品名 `AILABS_S7`，MediaTek 硬件代码 `0x8167`，Android 8.1（SDK 27），用户空间为 32 位 ARM。2026-12-02 在 Apple Silicon Mac 上完成了备份、解锁和 Magisk 25.2 安装；最终能进入原厂桌面，ADB shell 的 `su -c id` 返回 `uid=0`，SELinux 为 `Enforcing`。

**适用范围仅为与上述实测设备和分区布局一致的 CC10 电池版。** 同为 CC10 的其他版本、TG_S2/CCL 等设备不能直接套用这里的镜像或分区大小。操作可能清空数据、导致无法开机；本文不是厂商提供的解锁方案。请先备份个人资料，始终使用当前设备读取的原始分区。解锁后开机出现 `unlocked`／橙色提示是本次实测现象。

这次通过 MTKClient 修改 `seccfg`，没有执行擦除 `userdata` 或修改 `system`、`vendor`、`vbmeta`；这不代表其他设备或流程不会清空数据。写 `seccfg` 和 `boot` 前，原操作还用设备 ID、分区内容和布局进行了专门的保护检查。下面的通用命令**不会自动完成所有这些检查**，必须逐项核对后再运行；任何结果不符都应停止。

## 1. 准备工具和私有备份目录

- 原装圆口电源接通；准备可靠的 USB 数据线。电池版拔掉外部电源后仍可能由电池供电。
- 电脑安装 Android [SDK Platform Tools](https://developer.android.com/tools/releases/platform-tools)、Python 3.11、Git、Homebrew 的 `libusb` 和 Docker Desktop。下面的离线修补命令使用 `linux/arm64` 容器，实测电脑为 Apple Silicon。
- 只连接一台需要处理的 MTK 设备。MTKClient 的 BootROM 阶段不能用 Android 序列号可靠地选设备。
- 下述目录中含有设备标识和原始固件。不要把它、日志、镜像、`nvram` 或 `proinfo` 上传到公开仓库。

在本仓库根目录运行，下面的变量在当前终端会话内使用：

```sh
export CC10_REPO="$(pwd)"
export CC10_WORK="$HOME/cc10-root-work"
umask 077
mkdir -p "$CC10_WORK"
chmod 700 "$CC10_WORK"

git clone https://github.com/bkerler/mtkclient.git "$CC10_WORK/mtkclient"
git -C "$CC10_WORK/mtkclient" checkout --detach 118a000a83ea31c4f427fe5225abfe964546e05e
python3.11 -m venv "$CC10_WORK/venv"
"$CC10_WORK/venv/bin/python" -m pip install pyusb pycryptodome pycryptodomex colorama pyserial

export CC10_PY="$CC10_WORK/venv/bin/python"
export CC10_MTKCLIENT="$CC10_WORK/mtkclient"
export CC10_LIBUSB="$(brew --prefix libusb)/lib/libusb-1.0.dylib"
cd "$CC10_WORK"
```

MTKClient 版本是本次使用的 `118a000`；依赖的安装方式还可参考其[安装说明](https://github.com/bkerler/mtkclient/blob/118a000a83ea31c4f427fe5225abfe964546e05e/README-INSTALL.md)。随本项目提供的 `cc10-mtk.py` 仅负责在 macOS 显式加载 libusb、限制为 MediaTek USB ID；它**不负责识别具体设备，也不会替写入命令做安全校验**。本机普通权限曾遇到 USB `Access denied`，所以下面通过 `sudo` 运行 MTKClient。

## 2. 读取并核对原始分区

先启动读取命令。然后在设备接好圆口电源和 USB 的情况下，同时按住顶部静音键和电源键约 15 秒让它重启；这台样机曾进入 BootROM。按键时机和电池状态会影响结果，不要在设备未被正确识别时继续写入。

```sh
set -o pipefail
CC10_PARTS='gpt,boot,boot,seccfg,lk,lk2,recovery,odmdtbo,nvram,proinfo,vendor,system'
CC10_FILES="$CC10_WORK/gpt.bin,$CC10_WORK/boot.img,$CC10_WORK/boot.verify.img,$CC10_WORK/seccfg.bin,$CC10_WORK/lk.bin,$CC10_WORK/lk2.bin,$CC10_WORK/recovery.img,$CC10_WORK/odmdtbo.img,$CC10_WORK/nvram.bin,$CC10_WORK/proinfo.bin,$CC10_WORK/vendor.img,$CC10_WORK/system.img"
sudo env CC10_MTKCLIENT="$CC10_MTKCLIENT" CC10_LIBUSB="$CC10_LIBUSB" \
  "$CC10_PY" "$CC10_REPO/scripts/cc10-mtk.py" r "$CC10_PARTS" "$CC10_FILES" \
  2>&1 | tee "$CC10_WORK/brom-backup.log"
```

检查日志中的硬件代码、BootROM 模式与设备标识；本次目标为 `0x8167`。保存设备标识供后续私下比对，不要发布。若命令因断线或权限错误退出，不能把不完整文件当作备份。

读取由管理员执行，可能需要把备份文件归还当前用户，再验证：

```sh
sudo chown "$(id -u):$(id -g)" "$CC10_WORK"/{gpt.bin,boot.img,boot.verify.img,seccfg.bin,lk.bin,lk2.bin,recovery.img,odmdtbo.img,nvram.bin,proinfo.bin,vendor.img,system.img}
"$CC10_PY" "$CC10_REPO/scripts/cc10-verify-backup.py" "$CC10_WORK" | tee "$CC10_WORK/SHA256SUMS.txt"
cmp "$CC10_WORK/boot.img" "$CC10_WORK/boot.verify.img"
```

检查脚本会核对 GPT 表头和分区表 CRC、每个文件的长度与本次样机的布局，并比较两次完整的 `boot` 读取；不匹配就停止。其他分区只读了一次，哈希只能记录保存的字节，不能单独证明读取正确。上述列表**不包含个人数据分区**。脚本只适用于记录中的布局，其他布局应先单独分析。

## 3. 解锁引导程序

样机的 `fastboot flashing unlock` 和 `fastboot oem unlock` 均返回 `unknown command`。实际使用 MTKClient 的 `da seccfg unlock`：写之前根据 BootROM 设备 ID 和 GPT 确认设备，再比较现场 `seccfg` 与备份；写之后完整读回，验证锁状态和硬件认证。以下示例展示核心命令，运行前须自行完成设备身份和写前比对；保持工具工作目录为 `CC10_WORK`，避免丢失当前 DA 会话状态。

```sh
sudo env CC10_MTKCLIENT="$CC10_MTKCLIENT" CC10_LIBUSB="$CC10_LIBUSB" \
  "$CC10_PY" "$CC10_REPO/scripts/cc10-mtk.py" r seccfg "$CC10_WORK/seccfg-before-unlock.bin"
sudo cmp "$CC10_WORK/seccfg.bin" "$CC10_WORK/seccfg-before-unlock.bin"
"$CC10_PY" - "$CC10_WORK/seccfg.bin" <<'PY'
from pathlib import Path
import struct, sys
data = Path(sys.argv[1]).read_bytes()
if len(data) != 0x40000 or struct.unpack_from('<4I', data) != (0x4d4d4d4d, 4, 60, 1):
    raise SystemExit('Unexpected seccfg: stop')
print('Expected V4 locked header')
PY
```

只有 `cmp` 成功、日志里的设备标识与备份一致、且已确认目标确实锁定时，才执行：

```sh
sudo env CC10_MTKCLIENT="$CC10_MTKCLIENT" CC10_LIBUSB="$CC10_LIBUSB" \
  "$CC10_PY" "$CC10_REPO/scripts/cc10-mtk.py" da seccfg unlock
sudo env CC10_MTKCLIENT="$CC10_MTKCLIENT" CC10_LIBUSB="$CC10_LIBUSB" \
  "$CC10_PY" "$CC10_REPO/scripts/cc10-mtk.py" r seccfg "$CC10_WORK/seccfg-after-unlock.bin"
sudo chown "$(id -u):$(id -g)" "$CC10_WORK/seccfg-after-unlock.bin"
```

该设备使用 `seccfg` V4；本次锁状态由 `1` 变为 `3`，dm-verity 字段保持不变，首扇区之后的内容保持一致。下面只能核对这些可见字段，**不能代替 MTKClient 对设备硬件认证值的校验**：

```sh
"$CC10_PY" - "$CC10_WORK/seccfg.bin" "$CC10_WORK/seccfg-after-unlock.bin" <<'PY'
from pathlib import Path
import struct, sys
old, new = (Path(p).read_bytes() for p in sys.argv[1:])
if len(old) != 0x40000 or len(new) != 0x40000:
    raise SystemExit('Incomplete seccfg readback: stop')
a, b = struct.unpack_from('<7I', old), struct.unpack_from('<7I', new)
if (a[:4] != (0x4d4d4d4d, 4, 60, 1) or b[:4] != (0x4d4d4d4d, 4, 60, 3)
        or a[4:] != b[4:] or old[512:] != new[512:]):
    raise SystemExit('Unexpected seccfg change: stop')
print('Header and bytes after the first sector match the expected change')
PY
```

仍在同一 DA 会话时，写入 Magisk 前还应确认现场 `boot` 与本机原始备份相同：

```sh
sudo env CC10_MTKCLIENT="$CC10_MTKCLIENT" CC10_LIBUSB="$CC10_LIBUSB" \
  "$CC10_PY" "$CC10_REPO/scripts/cc10-mtk.py" r boot "$CC10_WORK/boot-before-flash.img"
sudo cmp "$CC10_WORK/boot.img" "$CC10_WORK/boot-before-flash.img"
```

让设备退出下载模式并重新开机，进入 Fastboot 后，单独确认实际引导锁状态。若系统已经启动但 ADB shell 被厂商关闭，样机上的 `adb reboot bootloader` 仍可用；已经处于 Fastboot 时跳过该条 ADB 命令。填入 `adb devices -l` 或 `fastboot devices -l` 显示的目标序列号：

```sh
DEVICE_SERIAL='替换为目标设备序列号'
adb -s "$DEVICE_SERIAL" reboot bootloader
fastboot devices -l
fastboot -s "$DEVICE_SERIAL" getvar product
fastboot -s "$DEVICE_SERIAL" getvar unlocked
fastboot -s "$DEVICE_SERIAL" getvar partition-size:boot
```

继续之前确认目标为 `AILABS_S7`、`unlocked: yes`，且本例 `boot` 分区大小为 `1000000`（十六进制，即 16 MiB）。具体退出 DA 和恢复黑屏的方法见文末；只有设备确实重新进入 Fastboot 才能执行后续 Fastboot 命令。

## 4. 使用本机原始 boot 离线制作 Magisk 镜像

优先遵循 [Magisk 官方安装说明](https://github.com/topjohnwu/Magisk/blob/v25.2/docs/install.md)，用目标设备上的 Magisk 修补**本机**的原始 `boot`。本次原厂 ADB 的 shell 返回 `error: closed`，无法先安装管理程序，因此使用官方 Magisk 25.2 包里的工具在电脑上离线修补。下面是本次使用的替代流程；其输出已用该设备原始镜像离线复现，并与实际启动成功的镜像逐字节一致，不表示其他版本也必然适用。

```sh
curl -fL -o "$CC10_WORK/Magisk-v25.2.apk" https://github.com/topjohnwu/Magisk/releases/download/v25.2/Magisk-v25.2.apk
shasum -a 256 "$CC10_WORK/Magisk-v25.2.apk"
git clone --branch v25.2 --depth 1 https://github.com/topjohnwu/Magisk.git "$CC10_WORK/magisk-v25.2"
export CC10_MAGISK_KEYS="$CC10_WORK/magisk-v25.2/tools/keys"
```

本次官方 APK 的 SHA-256 为 `0bdc32918b6ea502dca769b1c7089200da51ea1def170824c2812925b426d509`；不一致时不要继续。以下先验证原始 boot 自带的 AVB 1.0 签名结构，再从 APK 只提取需要的文件。签名自校验只证明镜像与内嵌证书匹配，**不证明证书是厂商可信证书**。

```sh
"$CC10_PY" "$CC10_REPO/scripts/cc10-avb1.py" verify "$CC10_WORK/boot.img"
"$CC10_PY" - <<'PY'
import hashlib, os, shutil
from pathlib import Path
from zipfile import ZipFile
work = Path(os.environ['CC10_WORK'])
apk = work / 'Magisk-v25.2.apk'
if hashlib.sha256(apk.read_bytes()).hexdigest() != '0bdc32918b6ea502dca769b1c7089200da51ea1def170824c2812925b426d509':
    raise SystemExit('Unexpected Magisk APK hash: stop')
patch = work / 'patch'
patch.mkdir(mode=0o700)  # 不覆盖已有工作目录
files = {
    'assets/boot_patch.sh': 'boot_patch.sh',
    'assets/util_functions.sh': 'util_functions.sh',
    'lib/arm64-v8a/libmagiskboot.so': 'magiskboot',
    'lib/armeabi-v7a/libmagiskinit.so': 'magiskinit',
    'lib/armeabi-v7a/libmagisk32.so': 'magisk32',
}
with ZipFile(apk) as z:
    for source, target in files.items():
        path = patch / target
        path.write_bytes(z.read(source))
        path.chmod(0o755)
shutil.copy2(work / 'boot.img', patch / 'original.img')
PY
```

这里的 `magiskboot` 是供 ARM64 Linux 容器运行的程序；写进设备 ramdisk 的 `magiskinit` 和 `magisk32` 使用样机对应的 32 位版本。不要仅凭芯片名把这个选择套用到其他固件。修补时保留 verity 与强制加密设置，不设置 vbmeta 禁用标志：

```sh
docker run --rm --network none --platform linux/arm64 \
  --user "$(id -u):$(id -g)" -v "$CC10_WORK/patch:/work" -w /work \
  alpine:3.22 /bin/sh -c '
    ui_print() { printf "%s\n" "$*"; }
    abort() { printf "%s\n" "$*" >&2; exit 1; }
    export SOURCEDMODE=1 KEEPVERITY=true KEEPFORCEENCRYPT=true
    export PATCHVBMETAFLAG=false RECOVERYMODE=false
    . ./boot_patch.sh ./original.img
  '
"$CC10_PY" "$CC10_REPO/scripts/cc10-avb1.py" sign \
  "$CC10_WORK/patch/new-boot.img" "$CC10_WORK/boot-magisk-signed.img"
```

签名工具使用 Magisk 25.2 源码中公开的 `tools/keys/verity.pk8` 和 `verity.x509.pem` **测试密钥**，与原厂证书不同；它只用于本次已解锁样机，不会使锁定设备接受自定义镜像。将结果补零到备份的分区长度，并再次校验签名：

```sh
"$CC10_PY" - "$CC10_WORK/boot-magisk-signed.img" "$CC10_WORK/boot-magisk-full.img" "$CC10_WORK/boot.img" <<'PY'
from pathlib import Path
import sys
src, dst, stock = map(Path, sys.argv[1:])
data, size = src.read_bytes(), stock.stat().st_size
if size != 0x1000000 or len(data) > size:
    raise SystemExit('Unexpected boot partition or image size: stop')
with dst.open('xb') as f:
    f.write(data + bytes(size - len(data)))
PY
"$CC10_PY" "$CC10_REPO/scripts/cc10-avb1.py" verify "$CC10_WORK/boot-magisk-full.img"
shasum -a 256 "$CC10_WORK/boot-magisk-full.img"
```

## 5. 写入和首次启动

保持圆口电源连接。再次确认 Fastboot 的产品、序列号、`unlocked: yes`、分区大小和镜像均属于当前设备，再写 `boot`：

```sh
fastboot -s "$DEVICE_SERIAL" getvar product
fastboot -s "$DEVICE_SERIAL" getvar unlocked
fastboot -s "$DEVICE_SERIAL" getvar partition-size:boot
fastboot -s "$DEVICE_SERIAL" flash boot "$CC10_WORK/boot-magisk-full.img"
fastboot -s "$DEVICE_SERIAL" reboot
```

本次第一次写入使用 MTKClient，写前检查现场 `boot` 与原始备份一致，写后读回整个 16 MiB 分区并比较；后续通过 Fastboot 写回同一 Magisk 镜像，也在 Android 中用 root 对整分区做了 SHA-256 校验。样机不支持 `fastboot fetch` 或 `fastboot boot`；Fastboot 报告 `OKAY` 本身不是读回校验。

如果正常启动后 ADB shell 已可用，可以直接安装官方 APK、打开 Magisk，并按提示完成运行环境修复。若 `adb devices` 显示 `device` 但 `adb shell id` 返回 `error: closed`，按下一节处理。

## 6. 原厂 ADB 显示在线但拒绝 shell

本次用过一个**临时启动镜像**，在 Magisk 的 ramdisk `overlay.d` 添加 Android init 配置，仅设置 `persist.sys.adb.enabled=1`。这属于对原厂调试限制的修改；[Magisk 文档](https://github.com/topjohnwu/Magisk/blob/v25.2/docs/guides.md#root-directory-overlay-system)说明了 `overlay.d` 的加载方式。修复后要写回不含临时配置的正式 Magisk 镜像。

从第 4 节生成的本机镜像创建临时镜像：

```sh
mkdir -m 700 "$CC10_WORK/overlay"
cp "$CC10_WORK/boot-magisk-signed.img" "$CC10_WORK/overlay/input.img"
cp "$CC10_WORK/patch/magiskboot" "$CC10_WORK/overlay/magiskboot"
printf 'on post-fs-data\n    setprop persist.sys.adb.enabled 1\n' > "$CC10_WORK/overlay/adb-enable.rc"
docker run --rm --network none --platform linux/arm64 \
  --user "$(id -u):$(id -g)" -v "$CC10_WORK/overlay:/work" -w /work \
  alpine:3.22 /bin/sh -ec '
    ./magiskboot unpack input.img
    ./magiskboot cpio ramdisk.cpio "add 0644 overlay.d/adb-enable.rc adb-enable.rc"
    ./magiskboot repack input.img unsigned.img
  '
"$CC10_PY" "$CC10_REPO/scripts/cc10-avb1.py" sign \
  "$CC10_WORK/overlay/unsigned.img" "$CC10_WORK/boot-adb-temp-signed.img"
"$CC10_PY" - "$CC10_WORK/boot-adb-temp-signed.img" "$CC10_WORK/boot-adb-temp-full.img" "$CC10_WORK/boot.img" <<'PY'
from pathlib import Path
import sys
src, dst, stock = map(Path, sys.argv[1:])
data, size = src.read_bytes(), stock.stat().st_size
if size != 0x1000000 or len(data) > size:
    raise SystemExit('Unexpected boot partition or image size: stop')
with dst.open('xb') as f:
    f.write(data + bytes(size - len(data)))
PY
"$CC10_PY" "$CC10_REPO/scripts/cc10-avb1.py" verify "$CC10_WORK/boot-adb-temp-full.img"
```

样机的 `fastboot boot` 不支持，因此在已确认解锁和供电正常后，临时写入此镜像：

```sh
adb -s "$DEVICE_SERIAL" reboot bootloader
fastboot -s "$DEVICE_SERIAL" getvar product
fastboot -s "$DEVICE_SERIAL" getvar unlocked
fastboot -s "$DEVICE_SERIAL" getvar partition-size:boot
fastboot -s "$DEVICE_SERIAL" flash boot "$CC10_WORK/boot-adb-temp-full.img"
fastboot -s "$DEVICE_SERIAL" reboot
```

系统启动后，检查 ADB shell，安装已校验的官方管理程序，并在设备上打开它。若 Magisk 提示修复运行环境，按提示完成并等待自动重启。

```sh
adb -s "$DEVICE_SERIAL" shell id
adb -s "$DEVICE_SERIAL" install -r "$CC10_WORK/Magisk-v25.2.apk"
adb -s "$DEVICE_SERIAL" shell am start -n com.topjohnwu.magisk/.ui.MainActivity
adb -s "$DEVICE_SERIAL" shell su -c id
```

按设备上的 Magisk 提示授权 ADB shell；看到 `uid=0` 才说明**这次调用**获得 root。样机上临时配置的运行时属性为 `1`，但初次检查持久化文件尚未出现。系统完全启动后，用 root 再设置一次并确认它写入磁盘：

```sh
adb -s "$DEVICE_SERIAL" shell "su -c 'setprop persist.sys.adb.enabled 1'"
adb -s "$DEVICE_SERIAL" shell "su -c 'cat /data/property/persist.sys.adb.enabled'"
```

确认文件内容为 `1` 后，进入 Fastboot，写回第 4 节的正式 Magisk 镜像，再重启：

```sh
adb -s "$DEVICE_SERIAL" reboot bootloader
fastboot -s "$DEVICE_SERIAL" getvar product
fastboot -s "$DEVICE_SERIAL" getvar unlocked
fastboot -s "$DEVICE_SERIAL" flash boot "$CC10_WORK/boot-magisk-full.img"
fastboot -s "$DEVICE_SERIAL" reboot
```

本次重启后 ADB 仍可用。该属性会保持 USB 调试入口开启；Magisk 的超级用户授权则按应用分别管理。使用临时 ADB shell root 授权可以避免长期自动授权，到期后需重新在 Magisk 中授权。关闭调试入口前，应确保仍有其他可用的设备管理方式。

## 7. 最终核验与恢复

等待系统正常进入桌面，再检查：

```sh
adb -s "$DEVICE_SERIAL" shell getprop sys.boot_completed
adb -s "$DEVICE_SERIAL" shell getprop ro.boot.verifiedbootstate
adb -s "$DEVICE_SERIAL" shell getenforce
adb -s "$DEVICE_SERIAL" shell su -c id
adb -s "$DEVICE_SERIAL" shell "su -c 'sha256sum /dev/block/platform/bootdevice/by-name/boot'"
shasum -a 256 "$CC10_WORK/boot-magisk-full.img"
```

本次得到 `sys.boot_completed=1`、`orange`、`Enforcing`、`uid=0`，设备端整分区 SHA-256 与正式镜像一致；Magisk 管理程序显示 `25.2 (25200)`。这是对该样机的验证，不代表解锁后的引导链仍处于原厂锁定信任状态。

如果下载工具退出后黑屏，样机曾在拔掉 USB 和外部电源、按电源键重启后恢复；它有电池，拔线并不等于完全断电。之后再接回电源和 USB 检查 ADB／Fastboot。如果仍不能进入系统或识别接口，应停止写入并检查供电、连接和 BootROM，不要反复随机刷写。

需要恢复原始启动镜像时，在确认设备身份、稳定供电、备份校验无误且 Fastboot 可用后，可以写回**该设备自己的** `boot.img`：

```sh
fastboot -s "$DEVICE_SERIAL" getvar product
fastboot -s "$DEVICE_SERIAL" getvar partition-size:boot
fastboot -s "$DEVICE_SERIAL" flash boot "$CC10_WORK/boot.img"
fastboot -s "$DEVICE_SERIAL" reboot
```

样机不支持 Fastboot 读回；若要核验恢复后的完整分区，需要重新进入 BootROM、确认同一设备，再使用 MTKClient 读取 `boot` 并与备份比较。若只能进入 BootROM，也需要先确认设备和分区，再按其工具文档恢复；原厂 `boot` 以外的分区不要随意覆盖。**不要在仍装有 Magisk 或其他修改镜像时重新锁定引导锁。**

参考：[MTKClient 使用说明](https://github.com/bkerler/mtkclient/blob/118a000a83ea31c4f427fe5225abfe964546e05e/README-USAGE.md) · [Magisk 25.2](https://github.com/topjohnwu/Magisk/releases/tag/v25.2) · [原始天猫精灵资料汇总](https://github.com/0xappla/tianmao-xiaodu-crack)
