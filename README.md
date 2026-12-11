# WxStatusSonic

**Unmute WeChat "Status" videos** — a LSPosed / MoonHook module for WeChat 8.0.80 (ColorOS-style UI built with [COUI](https://suqi8.github.io/coui/)).

> 微信「状态」视频取消自动静音。状态/点开的状态直接出声，朋友圈信息流自动播放保持静音。

![screenshot](docs/screenshots/home.png)

## 功能 / Features

| 场景 | 行为 |
| --- | --- |
| 我的 / 好友主页 状态视频 | 🔊 有声 |
| 朋友圈里点开的状态 | 🔊 有声 |
| 朋友圈信息流自动播放 | 🔇 保持静音 |
| 语音 / 视频号 / 聊天视频 | 不受影响 |

- 打开 App 时检测一次：读取 LSP 配置库判断「模块是否启用 + 作用域是否勾选微信」
- 显示 Root 授权状态（读取配置与「停止微信」需要 root）
- COUI 主按钮「停止微信」（root 下 `am force-stop`）
- 不改微信本体、不重打包、不动签名，随时可回滚

## 原理 / How it works

WeChat's own thumbplayer does not use `MediaPlayer`; it mutes status videos by calling
`AudioTrack.setVolume(0, 0)` (Android 17 only has the single-arg `setVolume(float)`).

The module hooks `android.media.AudioTrack#setVolume` and, when the track's
`AudioAttributes.contentType == CONTENT_TYPE_MUSIC`, raises a 0 volume to `1.0`.
Feed auto-play uses `contentType == UNKNOWN`, so it stays muted.

Also hooked (fallbacks / scene hints):

- `android.media.MediaPlayer#setVolume / start`
- `ts4.u#C(boolean)`, `ts4.e0#setOutputMute`, `com.tencent.thumbplayer.tplayer.TPPlayer#setOutputMute`
- `MultiMediaEffectVideoLayout#setMute`, `MMRecyclerVideoLayout#setMute`
- `com.tencent.mm.plugin.textstatus.ui.s3#M`, `...ui.g4#c`
- `com.tencent.mm.plugin.sight.decode.ui.VideoPlayView#setMute`
- `android.app.Activity#onResume/onPause` (current-page tracking)
- `ClassLoader#loadClass` (lazy hooking, survives plugin class loaders)

More details: [docs/REVERSE-ENGINEERING.md](docs/REVERSE-ENGINEERING.md)

## 环境 / Requirements

- 微信 8.0.80 (versionCode 3220), Android 14–17 (tested on Android 17 / SDK 37)
- LSPosed 或 MoonHook（作用域勾选 `com.tencent.mm`）
- 构建：JDK 17、Android SDK platform 36、Gradle 9.1

## 构建 / Build

```bash
./gradlew :app:assembleRelease
```

或使用本机 Gradle：

```powershell
$env:JAVA_HOME="<jdk17>"; $env:ANDROID_HOME="<android-sdk>"; $env:GRADLE_USER_HOME="<gradle-home>"
gradle -p . :app:assembleRelease
```

签名是可选的：复制 `keystore.properties.example` 为 `keystore.properties` 并填写后，
release 构建才会自动签名；否则产物未签名。

## 安装 / Install

1. `adb install -r app-release.apk`
2. 在 LSPosed/MoonHook 中启用本模块，作用域勾选「微信」
3. 用 App 内「停止微信」或手动强制停止微信，再打开微信

## 鸣谢 / Credits

- UI: [COUI](https://github.com/suqi8/coui) — ColorOS 17 style Compose Multiplatform components (Apache-2.0)

## License

MIT — see [LICENSE](LICENSE).
