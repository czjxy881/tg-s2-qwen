# 功能实现

```mermaid
flowchart LR
    A["TG_S2 固件确认唤醒词"] --> B["极简桌面转发唤醒事件"]
    B --> C["千问语音应用接管本轮"]
    C --> D["千问实时语音与意图识别"]
    D --> E["语音播报与屏幕字幕"]
    D --> F["原生家电与闹钟"]
    D --> G["QQ 音乐 HD 播放队列"]
    D --> H["Android 本机倒计时"]
```

| 功能 | 实现 |
| --- | --- |
| 保留原生唤醒词 | 不联网的极简桌面只接收本机固件已经确认的唤醒，并用受签名权限保护的明确广播通知语音应用。[监听和转发](../home/src/FirmwareWake.java) |
| 接管本轮语音 | 语音应用退出原生录音会话，通过 WebSocket 直连千问。音箱在内存中缓冲短暂的麦克风输入，用于保留紧接唤醒词的指令。[唤醒调度](../qwen-voice/src/WakeService.java) · [千问客户端](../qwen-voice/src/QwenRealtime.java) |
| 显示字幕 | 短答调用原生气泡。长答显示两行左右的大字字幕，按段落和 Android 播放位置估算切换时点，结束后短暂保留最后一页。[字幕分段](../qwen-voice/src/SpeechCaptions.java) |
| 插话和上下文 | 音箱利用扬声器参考声道做回声处理，用户开始说话时中断旧播报。近 10 分钟最多 6 轮已完成闲聊的文字保存在应用进程的内存中，用于下次连接的追问。[音频](../qwen-voice/src/VoiceAudio.java) · [临时上下文](../qwen-voice/src/RecentConversation.java) |
| 天气 | 千问识别天气意图和日期，应用等转写完成再核对。一次查询从同一来源取两天的天气、计算温差并给出穿衣建议。普通天气默认比较今天和昨天。原生助手处理其他本地天气，指定城市走联网查询。[气温比较](../qwen-voice/src/LocalWeather.java) |
| 家电和闹钟 | 千问先分流，应用核对本轮识别内容中的家电名，再使用设备上的原生文字指令接口委托。闹钟由原生组件执行。[原生接口](../qwen-voice/src/NativeGenie.java) |
| 倒计时 | Android AlarmManager 管理普通倒计时的截止时间和重启恢复，到点用本地提示音和原生语音提醒。明确要求报数时使用原生倒数功能。[计时器](../qwen-voice/src/CountdownReceiver.java) |
| QQ 音乐 HD | 播放控制和全屏播放器使用 QQ 音乐 HD 的 Android 入口。点歌和选歌会核对 QQ 曲库并打开目标歌曲列表。播放收藏时使用当前账号「我的收藏」页面的播放控件。辅助功能服务仅作用于 QQ 音乐 HD。[曲库查询](../qwen-voice/src/QQCatalog.java) · [点歌、收藏与队列](../qwen-voice/src/QQTrackPicker.java) |
| 待机 | 通过安卓播放器状态维持播放期间亮屏。关闭 QQ 音乐 HD 的「播放页常亮」后，暂停与停止由 Android 恢复闲置计时。语音唤醒会话在识别或回复长时间无进展时自动退出。夜间闲置由 Android 关闭屏幕。[音乐亮屏](../home/src/MusicScreenHold.java) · [夜间调度](../home/src/NightDisplay.java) |

## 权限与网络数据

极简桌面没有网络权限。千问语音应用在会话中将音频发给千问，授权的对话可以使用联网查询。QQ 音乐的选歌参数用于查询 QQ 曲库。已委托的家电和闹钟文字由原生助手继续处理。千问密钥通过配对设备的配置接口写入，并使用 Android Keystore 加密保存。

原生助手、日志格式、麦克风声道和 QQ 音乐 HD 的页面接口都与固件或应用版本有关。 README 的实测型号和版本是适配基准。
