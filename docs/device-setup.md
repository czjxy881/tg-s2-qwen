# 设备准备与 root

应用方案的起点是可以进入 Android、已经授权 USB 调试的 TG_S2。需要设备的 ADB shell 能安装应用，并能授予桌面声明的开发权限。仅在电脑上看到一个 USB 设备或看到 Fastboot，仍需先核对 Android 的 ADB 状态。

```sh
adb devices
DEVICE_SERIAL='实际设备序列号'
adb -s "$DEVICE_SERIAL" shell getprop ro.build.version.sdk
adb -s "$DEVICE_SERIAL" shell getprop ro.product.cpu.abilist
adb -s "$DEVICE_SERIAL" shell id
```

实机返回 SDK `27` 和 `armeabi-v7a,armeabi`。普通 Android shell 通常显示 `uid=2000(shell)`。如果设备显示 `unauthorized`，请在音箱上确认连接电脑的 USB 调试授权。ADB 的入口由具体固件决定。

## 引导解锁和 Magisk

开发时使用的是已经解锁并配置 Magisk 的样机。若你想核对已有 root，在该设备上打开 Magisk 查看安装状态，也可在确认授权提示后运行 `adb -s "$DEVICE_SERIAL" shell su -c id`。显示 `uid=0` 表示本次调用已得到 root，是否能调用取决于设备上的授权。

对于厂商明确支持解锁的设备，标准流程是备份个人资料，按厂商流程解锁引导程序，从与正在运行的固件版本匹配的可信镜像取得正确的引导镜像，在本机用 Magisk 修补，再按该型号支持的方式安装并验证。引导解锁通常会清除用户数据。[Android 引导解锁说明](https://source.android.com/docs/core/architecture/bootloader/locking_unlocking) · [Magisk 官方安装说明](https://topjohnwu.github.io/Magisk/install.html)

目前未核实到适用于 TG_S2 原厂锁定机的厂商公开解锁流程。这台样机保留了锁定前后的分区备份及解锁后的验证记录；最终写入命令的完整历史日志未保存。安装项目应用前先确认 ADB，满足条件后按 README 构建和安装两个 APK，后续步骤无需运行 `su`。

这台 TG_S2 的引导锁状态、原始分区核验、Magisk 安装和恢复记录见 [TG_S2（CCL）解锁与 root 实测记录](tg-s2-unlock-root.md)。

另一台设备的实测过程见 [CC10 电池版解锁和 Magisk root](cc10-unlock-root.md)。CC10（`AILABS_S7`）与本项目的 TG_S2 是不同设备，不能混用启动镜像；该记录也不代表项目应用已在 CC10 上验证兼容。

## 翻页时钟和夜间黑屏

在保留原生屏保组件的 TG_S2 上，可选中原来的翻页时钟，并设置约一分钟闲置超时。执行前可用 `adb -s "$DEVICE_SERIAL" shell pm path com.alibaba.ailabs.genie.screensaver` 确认原生屏保已安装。

```sh
adb -s "$DEVICE_SERIAL" shell settings --user 0 put secure screensaver_components com.alibaba.ailabs.genie.screensaver/com.alibaba.ailabs.genie.screensaver.FlipperDream
adb -s "$DEVICE_SERIAL" shell settings --user 0 put secure screensaver_activate_on_sleep 1
adb -s "$DEVICE_SERIAL" shell settings --user 0 put system screen_off_timeout 60000
```

极简桌面在本地时间 23:00 关闭屏保，让 Android 在夜间待机时关闭显示器。07:00 恢复屏保选项，下一次进入待机时即可显示时钟。时间可以在 `home/src/NightDisplay.java` 中修改后重建。

## 检查安装

- 设备上找不到千问时，检查 ADB 安装输出，并在极简桌面里点「千问对话」。用 README 中的脚本重新配置可用的 Token Plan Key。
- 有原生气泡但唤醒后仍由原厂助手回复时，确认极简桌面的返回主页辅助服务已启用。用 `adb -s "$DEVICE_SERIAL" shell dumpsys package local.tgs2.home` 核对 `android.permission.READ_LOGS` 是否已授予。这部分依赖固件的唤醒事件。
- QQ 音乐无法点名选曲时，确认安装的是 QQ 音乐 HD 并完成登录。被选择的歌曲由现有 QQ 音乐账号权限决定。
- 想回到原厂桌面时，可以停用或卸载极简桌面。如果夜间卸载时屏保处于关闭状态，可用 `adb -s "$DEVICE_SERIAL" shell settings --user 0 put secure screensaver_enabled 1` 恢复屏保。
