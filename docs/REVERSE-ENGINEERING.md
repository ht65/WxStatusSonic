# 微信 8.0.80 状态视频静音 —— 逆向结论与 hook 表

- 目标包：`com.tencent.mm` 8.0.80（versionCode 3220，minSdk 24，targetSdk 34）
- 样本：`samples/wechat-8.0.80.apk`（273 MB，18 个 dex，255,001 个类）
- 工具：jadx 1.5.7 + 自写 dex 解析器（类/方法索引见 `logs/class-method-index.txt`）
- 反编译产物：`D:\wxdecomp-part`（classes12/6/15）、`D:\wxdecomp2`（classes8/2/16/17）、`D:\wxdecomp14`（classes14）；关键类已复制到 `logs\reverse\`

## 一、状态视频播放链路（8.0.80 实证）

| 角色 | 类 | 关键方法 | 说明 |
|---|---|---|---|
| 状态卡片控制器（基类） | `com.tencent.mm.plugin.textstatus.ui.s3` | `M()`、`K()`、`y()` | `M()` 进入状态时算静音；`K()` 卡片重现时**强制静音** |
| 状态卡片控制器（详情/资料卡子类） | `com.tencent.mm.plugin.textstatus.ui.o2` | `y()` 覆写 | `isMute` 判定：`return !this.Q1 || this.R1;` |
| 播放器封装（ThumbPlayer） | `ts4.u` | **`C(boolean)`** | **真正的静音总开关**：`((e0) this.b).setOutputMute(z)` |
| 静音图标/状态帮助类 | `com.tencent.mm.plugin.textstatus.ui.g4` | `c(boolean)` | 切喇叭图标 + `this.k` 状态 |
| 用户点喇叭 | `com.tencent.mm.plugin.textstatus.ui.h3` | `invoke()` | `onUserToggleMute`，`newMuted=true` 时 `player.C(true)` |

### 关键代码（原文摘录）

`s3.java`（`com.tencent.mm.plugin.textstatus.ui.s3`）

```java
// K() —— 卡片重现时强制静音（对应日志 "resetMuteOnReappear: force mute for reappear card"）
public final void K() {
    ts4.u player;
    g4 g4Var = this.Y;
    if (g4Var.j && this.Z) {
        Log.i(this.f12783e, "resetMuteOnReappear: force mute for reappear card");
        this.Z = false;
        if (g4Var.j) { g4Var.c(true); }
        MMTPEffectVideoLayout mMTPEffectVideoLayout = this.M;
        if (mMTPEffectVideoLayout != null && (player = mMTPEffectVideoLayout.getPlayer()) != null) {
            player.C(true);              // ← 强制静音
        }
        ...
    }
}

// M() —— 进入状态时决定静音
public final void M() {
    ts4.u player;
    if (this.M == null) { Log.i(this.f12783e, "trySetMute but videoLayout not init"); return; }
    boolean z = false;
    if (y()) { H(); }
    else {
        ua5.l0 l0VarT3 = fi5.n0.c(ua5.m0.class).T3(x.c, new p3(this));
        this.P1 = l0VarT3;
        if (l0VarT3 != null && ((va5.e) l0VarT3).f34058c) { z = true; }
    }
    MMTPEffectVideoLayout mMTPEffectVideoLayout = this.M;
    if (mMTPEffectVideoLayout == null || (player = mMTPEffectVideoLayout.getPlayer()) == null) { return; }
    player.C(true ^ z);              // ← 静音/非静音
}
```

`o2.java`（`com.tencent.mm.plugin.textstatus.ui.o2`）—— `y()` 即 isMute

```java
@Override // com.tencent.mm.plugin.textstatus.ui.s3
public boolean y() {
    if (super.y()) { Log.i(str, "isMute: super true"); return true; }
    if (this.C.f() == lr4.q1.CLOSED) { return true; }
    ...
    Log.i(str, "isMute: isInOpen=" + this.R1 + ", isPostOpen=" + this.Q1);
    return !this.Q1 || this.R1;
}
```

`ts4\u.java`（`ts4.u`）—— 静音总开关

```java
public void C(boolean z2) {
    c cVar = this.b;
    if (cVar != null) {
        ((e0) cVar).setOutputMute(z2);   // ← 最终落到 TPPlayer.setOutputMute
    }
}
```

`g4.java`（`com.tencent.mm.plugin.textstatus.ui.g4`）—— 图标

```java
public final void c(boolean z) {
    ImageView imageView = this.f12712i;
    if (imageView == null) return;
    this.k = z;
    imageView.setImageDrawable(z ? (Drawable) this.g.getValue() : (Drawable) this.f12711h.getValue());
}
```

`h3.java`（`com.tencent.mm.plugin.textstatus.ui.h3`）—— 用户点喇叭

```java
public Object invoke(Object obj) {
    boolean zBooleanValue = ((Boolean) obj).booleanValue();
    ...
    Log.i(s3Var.f12783e, "onUserToggleMute: newMuted=" + zBooleanValue + ...);
    s3Var.Z = !zBooleanValue;
    if (zBooleanValue) {                 // 用户选择静音
        ...; player2.C(true); s3Var.H();
    } else { s3Var.M(); ... uVar.A(false); }
    ...
}
```

## 二、hook 表（v1.2 实现）

| # | 目标 | 方法 | 动作 | 作用 |
|---|---|---|---|---|
| 1 | `ts4.u` | `C(boolean)` | 状态场景内 `args[0]=false` | 状态卡片控制器调用的封装层开关 |
| 2 | `ts4.e0` | `setOutputMute(boolean)` | 状态场景内 `args[0]=false` | **最深一层 Java 静音开关**（日志 `setOutputMute true/false`） |
| 3 | `com.tencent.thumbplayer.tplayer.TPPlayer` | `setOutputMute(boolean)` | 状态场景内 `args[0]=false` | 原生播放器 Java 封装兜底 |
| 4 | `com.tencent.mm.plugin.thumbplayer.view.MultiMediaEffectVideoLayout` | `setMute(boolean)` | 状态场景内 `args[0]=false` | 布局层 `setMute`（内部 `o.p=z`） |
| 5 | `...thumbplayer.view.recycler.MMRecyclerVideoLayout` | `setMute(boolean)` | 状态场景内 `args[0]=false` | 列表卡片播放器兜底 |
| 6 | `com.tencent.mm.plugin.textstatus.ui.g4` | `c(boolean)` | `args[0]=false` | 喇叭图标与实际一致 |
| 7 | `com.tencent.mm.plugin.sight.decode.ui.VideoPlayView` | `setMute(boolean)` | 状态场景内 `args[0]=false` | 兜底（其它媒体类型） |
| 8 | `com.tencent.mm.pluginsdk.ui.tools.VideoSightView` | `setMute(boolean)` | 状态场景内 `args[0]=false` | 兜底 |
| 9 | `android.media.MediaPlayer` | `setVolume(float,float)` / `start()` | 状态场景内强制 1.0 | 兜底（系统播放器路径） |
| 10 | 状态页 Activity（6 个） | `onResume`/`onPause`/`onDestroy` | 维护 `STATUS_ACTIVE` | 场景判定 |

**v1.1→v1.2 关键修复：**
- v1.1 直接 `findClass` 找混淆类，微信插件类常由自有 ClassLoader 加载 → 命中不了、hook 不生效。
  v1.2 改为 hook `ClassLoader.loadClass(String,boolean)`，目标类一加载就立即挂钩（`Hooked OK` / `pending (wait load)` 日志可辨）。
- 场景判定从"只看调用栈"升级为"Activity 生命周期 + 调用栈 + 5 秒时间窗"三保险，覆盖播放线程脱离 UI 栈的情况。

## 三、为什么 v1.1 可能"没反应"
1. **作用域没勾微信**：LSPosed 里只开模块开关、未在作用域勾 `com.tencent.mm`，模块不会注入微信进程（v1.2 用 `xposedscope` 内置推荐作用域）。
2. **类加载器不匹配**：见上（v1.2 惰性挂钩解决）。


## 四、副作用与取舍

- **状态视频点喇叭也静音不了**（`ALLOW_MANUAL_MUTE=false`）。若要保留手动静音，把该常量改 `true`，即按 `h3` 调用栈放行。
- 只影响 `textstatus` 场景；语音、朋友圈、视频号、直播不受影响（均有场景栈校验）。
- 类名 `s3/o2/g4/h3/ts4.u` 是 8.0.80 的混淆名，微信升级后需按同样方法重定位（流程见 README）。

## 五、复现/重定位步骤（换版本时）

1. `jadx -d out -r --no-res <apk>`（或按 dex 分包反编译）。
2. 全量 grep 关键日志串：`resetMuteOnReappear`、`trySetMute but videoLayout not init`、`onUserToggleMute`、`setOutputMute`。
3. 命中类里找 `player.C(true)` / `setOutputMute(` 的调用点，即为静音开关，替换 hook 目标。

## 六、v1.3→v2.0 实测突破：静音真正发生在 AudioTrack

### 6.1 证据（真机 logcat）
```
D/AudioTrack(10446): setVolume(2026) left 1.000 right 1.000
D/AudioTrack(10446): setVolume(2026) left 0.000 right 0.000   <-- 静音
I/AudioTrack(10446): start(2026): prior state:STATE_STOPPED ...
```
说明微信自带 thumbplayer **不经 MediaPlayer**，直接对 `AudioTrack` 写 0 音量。

### 6.2 Android 17 的坑
`AudioTrack.setVolume(float,float)` 在 SDK 37 已不存在，只有 `setVolume(float)`；两参 hook 会 `NoSuchMethodError`，只有单参可用。

### 6.3 类名不可用（反分析）
深层调用栈里的播放器类是**每个进程随机名**，多轮实测得到：
`android.location.FloundoShientToorst`、`android.media.ThingGainundZirleam`、`android.provider.Hoult`、`android.location.Bliedaep`、`android.net.Queelt` ……
同一逻辑类每进程换名，**不能按类名过滤**。

### 6.4 最终判定信号：content_type
`AudioTrack.getAudioAttributes().getContentType()` 实测：
| 场景 | content_type | flags | output | 期望 |
|---|---|---|---|---|
| 我/好友主页状态视频 | 2 (MUSIC) | 0x900 | 13 | 有声 |
| 朋友圈里点开的状态 | 2 (MUSIC) | 0x900 | 13 | 有声 |
| 朋友圈信息流自动播放 | 0 (UNKNOWN) | 0xa00 | 37 | 静音 |

规则：`content_type == 2` → 放行（0→1.0）；否则保持静音。再叠加当前 Activity（`LauncherUI` 放行 / `ImproveSnsTimelineUI` 默认静音）与 `textstatus` 栈兜底。

### 6.5 最终 hook 表
见 README-安装说明.md「hook 清单（v2.0）」。核心一条：
```
android.media.AudioTrack#setVolume(float)  ->  0 音量且 content_type==2 时改为 1.0f
```
