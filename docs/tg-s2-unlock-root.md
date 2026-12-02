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

Fastboot 返回 `unlocked: yes` 表示引导程序已解锁。Magisk 的安装步骤以引导锁已解锁、USB 调试已授权为前提。TG_S2 原厂锁定机目前没有已核实的厂商公开解锁流程。Android 通用的 OEM 解锁流程面向支持该功能的设备，通常会清除用户数据。 [Android 引导解锁说明](https://source.android.com/docs/core/architecture/bootloader/locking_unlocking)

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
2. 从官方发布页取得实测版本 Magisk 25.2。在允许安装应用的设备上将管理器作为普通应用安装，把匹配当前固件的本机原始 `boot.img` 复制到音箱，在 Magisk 中点「安装 → 选择并修补一个文件」。本例使用带 ramdisk 的 `boot.img`，Recovery Mode 保持关闭。完成后将生成的镜像复制回电脑，记录文件长度与 SHA-256。 [Magisk 25.2 发布页](https://github.com/topjohnwu/Magisk/releases/tag/v25.2) · [Magisk 25.2 安装说明](https://github.com/topjohnwu/Magisk/blob/v25.2/docs/install.md#patching-images)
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
