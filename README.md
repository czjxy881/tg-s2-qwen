# TG-S2 Qwen

在天猫精灵 TG_S2（CCL）上使用「天猫精灵」唤醒千问。项目包含两个 Android 应用，可在已经授权 USB 调试的兼容设备上通过 ADB 安装。

- **千问对话**支持实时语音、插话、联网查询和短期上下文。短答显示在原生气泡里，长答在屏幕底部按播放进度分段显示。
- **QQ 音乐 HD**支持点名歌曲，也能按歌手、情绪、场景和首数选歌。千问生成候选，应用核对 QQ 曲库中的歌名和歌手后加载播放队列。「放音乐」「下一首」「暂停」「继续」「闭嘴」使用 QQ 播放控制。
- **家电和闹钟**由千问判断意图，调用原生助手执行。家电走天猫精灵 App 里已有的绑定。普通倒计时使用 Android 定时并调用原生语音提醒，要求出声倒数时交给原生助手。
- **极简桌面**在播放音乐时保持亮屏。设备本地时间 23:00 至次日 07:00，空闲后关闭内置屏幕。07:00 恢复日间时钟屏保设置。

## 设备准备

真机验证环境为 TG_S2、Android 8.1（SDK 27）、`armeabi-v7a`。这台样机此前已完成引导解锁和 Magisk 配置。本项目的构建、安装和日常运行使用已授权的普通 ADB shell 和 Android 权限，兼容固件能提供这些条件即可开始。原厂系统还需保留天猫精灵原生助手；音乐功能需要用户自行安装并登录 QQ 音乐 HD（测试版本 6.12.0.5）。

[设备准备、root 状态检查与兼容性](docs/device-setup.md)

## 从源码构建

电脑需要 macOS 或 Linux、JDK 17 或更新版、Python 3.10 或更新版、Bash、make、tar、zip 和 OpenSSL。先使用 [Android SDK Manager](https://developer.android.com/tools/sdkmanager) 安装工具。

```sh
sdkmanager 'platform-tools' 'platforms;android-27' 'build-tools;34.0.0' 'ndk;27.2.12479018'
export ANDROID_HOME="/实际路径/Android/sdk"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
git clone https://github.com/czjxy881/tg-s2-qwen.git
cd tg-s2-qwen
./build.sh
```

`build.sh` 会下载固定版本的依赖并校验 SHA-256。产物是 `home/TG-S2-Home.apk` 和 `qwen-voice/QwenVoice.apk`。首次构建会在各模块的 `.signing/` 中创建签名。升级同一安装时保留原签名文件。Android 会拒绝用不同证书直接更新同包名应用。

已有独立 SDK 路径时，可以通过 `ANDROID_BUILD_TOOLS`、`ANDROID_PLATFORM_JAR` 和 `ANDROID_NDK_ROOT` 指定对应组件。

## 安装与配置

1. 用数据线连接音箱，在设备上授权 USB 调试。执行 `adb devices`，确认音箱的状态为 `device`，并将它的序列号填入下面的变量。

   ```sh
   DEVICE_SERIAL='实际设备序列号'
   ./scripts/install.sh "$DEVICE_SERIAL"
   ```

   脚本安装两个 APK、启用项目的辅助功能服务并打开极简桌面。桌面申请的 `READ_LOGS` 用于识别本机固件确认的唤醒，`WRITE_SECURE_SETTINGS` 用于切换屏保。语音应用申请麦克风权限。辅助功能服务会保留音箱原来已启用的服务。

2. 在电脑上创建 Python 虚拟环境，运行千问授权页。

   ```sh
   python3 -m venv .venv
   .venv/bin/python -m pip install -r qwen-voice/requirements.txt
   .venv/bin/python qwen-voice/provision.py --serial "$DEVICE_SERIAL"
   ```

   在打开的本机页面输入支持 `qwen-audio-3.0-realtime-plus` 的千问 Token Plan API Key。脚本只在回环地址监听，先验证语音会话，再通过授权的 ADB 连接将密钥加密写入语音应用。需要从环境变量读取时，使用 `--env` 和 `TOKEN_PLAN_API_KEY`。[千问实时语音接入文档](https://platform.qianwenai.com/docs/token-plan/best-practices/realtime-voice)

3. 登录天猫精灵现有账号完成家电配对。通过 QQ 音乐的分发渠道获取兼容的 HD 版，在音箱上安装并登录。用 `adb -s "$DEVICE_SERIAL" shell pm path com.tencent.qqmusicpad` 检查 HD 版是否安装。若要使用原生翻页时钟和约一分钟的空闲超时，按[时钟设置](docs/device-setup.md#翻页时钟和夜间黑屏)操作。

4. 在音箱上试用并核对结果。

   - 「天猫精灵，八乘七是多少？」应显示原生气泡里的答案。
   - 「天猫精灵，讲一个稍长的故事」应在播报时逐段显示字幕。
   - 「天猫精灵，播放一些快乐的梁静茹的歌」应在 QQ 音乐 HD 建立多曲队列。
   - 查询一个已绑定家电的状态，再试一轮闹钟或短倒计时。
   - 夜间空闲后，`adb -s "$DEVICE_SERIAL" shell dumpsys power` 的显示状态应为 `Display Power: state=OFF`。

[架构与功能对应源码](docs/architecture.md) · [第三方许可](THIRD_PARTY_NOTICES.md) · [MIT 许可](LICENSE)
