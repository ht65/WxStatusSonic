package com.lcs.wxstatus;

import android.media.MediaPlayer;
import android.util.Log;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * 微信「状态」视频取消默认静音 —— v1.3
 *
 * v1.3 关键：实测发现微信自带播放器(thumbplayer) 不经 MediaPlayer，
 * 而是直接对 AudioTrack 调 setVolume(0,0) 静音（日志：
 *   AudioTrack(10446): setVolume left 0.000 right 0.000 / start）。
 * 因此新增 hook android.media.AudioTrack#setVolume，0 音量一律抬到 1.0。
 *
 * 其余保留 v1.2 的惰性挂钩与 thumbplayer 层 hook 作为补充。
 */
public class UnmuteEntry implements IXposedHookLoadPackage {

    private static final String TAG = "WXSU";
    private static final boolean VERBOSE = true;
    private static final String WECHAT = "com.tencent.mm";
    private static final boolean ALLOW_MANUAL_MUTE = false;

    static final AtomicBoolean STATUS_ACTIVE = new AtomicBoolean(false);
    private static final AtomicLong LAST_STATUS_TS = new AtomicLong(0L);
    private static final long WINDOW_MS = 5000L;
    private static long lastAudioLog = 0L;

    /**
     * 8.0.80 实测：不同场景用不同混淆播放器类调 AudioTrack.setVolume(0)。
     *   状态视频  -> android.location.FloundoShientToorst
     *   朋友圈    -> android.media.ThingGainundZirleam
     * 只放行状态那个，其它保持静音。
     */
    private static final String CALLER_STATUS = "android.location.FloundoShientToorst";
    private static final String CALLER_SNS = "android.media.ThingGainundZirleam";

    interface Installer {
        void install(Class<?> c);
    }

    private final Map<String, Installer> pending = new HashMap<String, Installer>();
    private final Set<String> installed = new HashSet<String>();
    private ClassLoader appCl;

    static void log(String s) {
        if (!VERBOSE) {
            return;
        }
        Log.i(TAG, s);
        try {
            XposedBridge.log("[WXSU] " + s);
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------ 场景判定

    private static boolean isStatusFrame(String className) {
        if (className == null) {
            return false;
        }
        String s = className.toLowerCase(Locale.ROOT);
        if (s.contains("statusbar") || s.contains("status_bar")
                || s.contains("installstatus") || s.contains("jobstatus")) {
            return false;
        }
        return s.contains("textstatus");
    }

    private static boolean inStatusScene() {
        if (STATUS_ACTIVE.get()) {
            return true;
        }
        if (System.currentTimeMillis() - LAST_STATUS_TS.get() < WINDOW_MS) {
            return true;
        }
        for (StackTraceElement e : Thread.currentThread().getStackTrace()) {
            if (isStatusFrame(e.getClassName())) {
                LAST_STATUS_TS.set(System.currentTimeMillis());
                return true;
            }
        }
        return false;
    }

    private static boolean userToggledMute() {
        for (StackTraceElement e : Thread.currentThread().getStackTrace()) {
            String cn = e.getClassName();
            if (cn != null && cn.endsWith("textstatus.ui.h3")) {
                return true;
            }
        }
        return false;
    }

    private static String stack() {
        StackTraceElement[] st = Thread.currentThread().getStackTrace();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(st.length, 40); i++) {
            sb.append("  @ ").append(st[i].getClassName())
                    .append('.').append(st[i].getMethodName())
                    .append(':').append(st[i].getLineNumber()).append('\n');
        }
        return sb.toString();
    }

    // ------------------------------------------------------------ 入口

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (lp == null || lp.packageName == null || !WECHAT.equals(lp.packageName)) {
            return;
        }
        appCl = lp.classLoader;
        log("attached: pkg=" + lp.packageName + " proc=" + lp.processName);

        register();
        hookClassLoader();
        hookActivityTracker();
        for (String n : pending.keySet().toArray(new String[0])) {
            tryInstall(n);
        }
        hookAudioTrack();
        hookMediaPlayer();
        startHeartbeat();
    }

    // ------------------------------------------------------------ 惰性挂钩

    private void hookClassLoader() {
        try {
            XposedHelpers.findAndHookMethod(ClassLoader.class, "loadClass",
                    String.class, boolean.class, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            Object r = param.getResult();
                            if (!(r instanceof Class)) {
                                return;
                            }
                            String n = ((Class<?>) r).getName();
                            if (pending.containsKey(n) && !installed.contains(n)) {
                                tryInstall(n);
                            }
                        }
                    });
            log("hooked ClassLoader.loadClass (lazy install)");
        } catch (Throwable t) {
            log("hook ClassLoader FAIL: " + t);
        }
    }

    private void tryInstall(String name) {
        if (installed.contains(name)) {
            return;
        }
        Installer ins = pending.get(name);
        if (ins == null) {
            return;
        }
        Class<?> c = null;
        try {
            c = XposedHelpers.findClassIfExists(name, appCl);
        } catch (Throwable ignored) {
        }
        if (c == null) {
            try {
                c = Class.forName(name, false, appCl);
            } catch (Throwable ignored) {
            }
        }
        if (c == null) {
            log("pending (wait load): " + name);
            return;
        }
        installed.add(name);
        try {
            ins.install(c);
            log("Hooked OK: " + name);
        } catch (Throwable t) {
            log("install FAIL " + name + " : " + t);
        }
    }

    private void reg(String name, Installer ins) {
        pending.put(name, ins);
    }

    // ------------------------------------------------------------ 注册目标

    private void register() {
        reg("com.tencent.mm.plugin.textstatus.ui.s3", new Installer() {
            @Override
            public void install(Class<?> c) {
                try {
                    XposedHelpers.findAndHookMethod(c, "M", new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam p) {
                            STATUS_ACTIVE.set(true);
                            LAST_STATUS_TS.set(System.currentTimeMillis());
                            log("s3.M() " + p.thisObject.getClass().getName());
                        }
                    });
                } catch (Throwable t) {
                    log("hook s3.M fail " + t);
                }
            }
        });

        reg("ts4.u", new Installer() {
            @Override
            public void install(Class<?> c) {
                hookMuteBool(c, "C", "ts4.u.C");
            }
        });
        reg("ts4.e0", new Installer() {
            @Override
            public void install(Class<?> c) {
                hookMuteBool(c, "setOutputMute", "ts4.e0.setOutputMute");
            }
        });
        reg("com.tencent.thumbplayer.tplayer.TPPlayer", new Installer() {
            @Override
            public void install(Class<?> c) {
                hookMuteBool(c, "setOutputMute", "TPPlayer.setOutputMute");
            }
        });
        reg("com.tencent.mm.plugin.thumbplayer.view.MultiMediaEffectVideoLayout", new Installer() {
            @Override
            public void install(Class<?> c) {
                hookMuteBool(c, "setMute", "MultiMediaEffectVideoLayout.setMute");
            }
        });
        reg("com.tencent.mm.plugin.thumbplayer.view.recycler.MMRecyclerVideoLayout", new Installer() {
            @Override
            public void install(Class<?> c) {
                hookMuteBool(c, "setMute", "MMRecyclerVideoLayout.setMute");
            }
        });

        reg("com.tencent.mm.plugin.textstatus.ui.g4", new Installer() {
            @Override
            public void install(Class<?> c) {
                try {
                    XposedHelpers.findAndHookMethod(c, "c", boolean.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam p) {
                            if (Boolean.TRUE.equals(p.args[0])) {
                                p.args[0] = false;
                                log("g4.c(true) -> false (icon)");
                            }
                        }
                    });
                } catch (Throwable t) {
                    log("hook g4.c fail " + t);
                }
            }
        });

        reg("com.tencent.mm.plugin.sight.decode.ui.VideoPlayView", new Installer() {
            @Override
            public void install(Class<?> c) {
                hookMuteBool(c, "setMute", "VideoPlayView.setMute");
            }
        });
        reg("com.tencent.mm.pluginsdk.ui.tools.VideoSightView", new Installer() {
            @Override
            public void install(Class<?> c) {
                hookMuteBool(c, "setMute", "VideoSightView.setMute");
            }
        });

        regActivity("com.tencent.mm.plugin.textstatus.ui.TextStatusDetailActivity");
        regActivity("com.tencent.mm.plugin.textstatus.ui.TextStatusShowStatusCardUI");
        regActivity("com.tencent.mm.plugin.textstatus.ui.TextStatusProfileCardFeedActivity");
        regActivity("com.tencent.mm.plugin.textstatus.ui.card.TextStatusCardFeedUIC");
        regActivity("com.tencent.mm.plugin.textstatus.ui.TextStatusCardFeedsActivity");
        regActivity("com.tencent.mm.plugin.textstatus.ui.TextStatusPreviewFinderActivity");
    }

    private void regActivity(String name) {
        reg(name, new Installer() {
            @Override
            public void install(Class<?> c) {
                hookLife(c, "onResume", true);
                hookLife(c, "onPause", false);
                hookLife(c, "onDestroy", false);
                log("track activity: " + c.getName());
            }
        });
    }

    private void hookLife(Class<?> c, String m, final boolean active) {
        try {
            XposedHelpers.findAndHookMethod(c, m, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    STATUS_ACTIVE.set(active);
                    if (active) {
                        LAST_STATUS_TS.set(System.currentTimeMillis());
                    }
                    log("status scene " + (active ? "ENTER" : "EXIT")
                            + " via " + p.thisObject.getClass().getSimpleName());
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private void hookMuteBool(Class<?> c, String m, final String label) {
        try {
            XposedHelpers.findAndHookMethod(c, m, boolean.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    boolean st = inStatusScene();
                    boolean manual = userToggledMute();
                    if (VERBOSE && Boolean.TRUE.equals(p.args[0])) {
                        log(label + "(true) status=" + st + " manual=" + manual);
                    }
                    if (st && (ALLOW_MANUAL_MUTE ? !manual : true)
                            && Boolean.TRUE.equals(p.args[0])) {
                        p.args[0] = false;
                        log(label + " -> forced false");
                    }
                }
            });
            log("hook " + label);
        } catch (Throwable t) {
            log("hook " + label + " FAIL " + t);
        }
    }

    // ------------------------------------------------------------ AudioTrack（核心）

    private static long lastSkipLog = 0L;
    private static volatile String CURRENT_ACT = "";

    private void hookActivityTracker() {
        try {
            XposedHelpers.findAndHookMethod(android.app.Activity.class, "onResume",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam p) {
                            CURRENT_ACT = p.thisObject.getClass().getName();
                            log("activity: " + CURRENT_ACT);
                        }
                    });
            XposedHelpers.findAndHookMethod(android.app.Activity.class, "onPause",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam p) {
                            if (p.thisObject.getClass().getName().equals(CURRENT_ACT)) {
                                CURRENT_ACT = "";
                            }
                        }
                    });
            log("hooked Activity tracker");
        } catch (Throwable t) {
            log("hook Activity tracker FAIL " + t);
        }
    }

    private static boolean sceneAllows() {
        String a = CURRENT_ACT == null ? "" : CURRENT_ACT.toLowerCase(Locale.ROOT);
        if (a.length() == 0) {
            return false;
        }
        if (a.contains("snstimeline") || a.contains("finder") || a.contains("appbrand")
                || a.contains("webview") || a.contains("xweb") || a.contains("sns.ui")) {
            return false;
        }
        return true;
    }

    /** 取 AudioTrack.setVolume 的直接业务调用者（跳过 Xposed/AudioTrack/框架自身帧）。 */
    private static String audioCaller() {
        for (StackTraceElement e : Thread.currentThread().getStackTrace()) {
            String c = e.getClassName();
            String m = e.getMethodName();
            if (c.startsWith("com.lcs.wxstatus") || c.startsWith("de.robv.")) {
                continue;
            }
            // LSPosed 桥接帧：类名 u / 方法 intercept，类名 n / 方法 proceed
            if ((c.equals("u") && m.equals("intercept")) || (c.equals("n") && m.equals("proceed"))) {
                continue;
            }
            if (c.startsWith("dalvik.") || c.startsWith("java.lang.")
                    || c.startsWith("android.media.AudioTrack") || c.equals("android.media.Roon")) {
                continue;
            }
            return c;
        }
        return null;
    }

    private void hookAudioTrack() {
        final XC_MethodHook zeroHook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                float l;
                float r;
                if (p.args.length == 2) {
                    l = (Float) p.args[0];
                    r = (Float) p.args[1];
                } else {
                    l = (Float) p.args[0];
                    r = l;
                }
                if (l > 0.001f || r > 0.001f) {
                    return;
                }
                String caller = audioCaller();
                int ct = -1;
                try {
                    android.media.AudioAttributes aa =
                            ((android.media.AudioTrack) p.thisObject).getAudioAttributes();
                    if (aa != null) {
                        ct = aa.getContentType();
                    }
                } catch (Throwable ignored) {
                }
                // content_type: 0=UNKNOWN(朋友圈自动播放) 2=MUSIC(状态/用户点开的视频)
                boolean allow = (ct == 2) || sceneAllows() || inStatusScene()
                        || (caller != null && caller.contains("textstatus"));
                if (!allow) {
                    long n = System.currentTimeMillis();
                    if (n - lastSkipLog > 1500) {
                        lastSkipLog = n;
                        log("keep muted act=" + CURRENT_ACT + " ct=" + ct + " caller=" + caller);
                    }
                    return;
                }
                if (p.args.length == 2) {
                    p.args[0] = 1.0f;
                    p.args[1] = 1.0f;
                } else {
                    p.args[0] = 1.0f;
                }
                long now = System.currentTimeMillis();
                if (now - lastAudioLog > 1000) {
                    lastAudioLog = now;
                    log("unmute act=" + CURRENT_ACT + " ct=" + ct + " caller=" + caller + "\n" + stack());
                }
            }
        };
        try {
            XposedHelpers.findAndHookMethod(android.media.AudioTrack.class, "setVolume",
                    float.class, float.class, zeroHook);
            log("hooked AudioTrack.setVolume(float,float)");
        } catch (Throwable t) {
            log("hook AudioTrack.setVolume2 FAIL " + t);
        }
        try {
            XposedHelpers.findAndHookMethod(android.media.AudioTrack.class, "setVolume",
                    float.class, zeroHook);
            log("hooked AudioTrack.setVolume(float)");
        } catch (Throwable t) {
            log("hook AudioTrack.setVolume1 FAIL " + t);
        }
    }

    // ------------------------------------------------------------ MediaPlayer（兜底）

    private void hookMediaPlayer() {
        try {
            XposedHelpers.findAndHookMethod(MediaPlayer.class, "setVolume",
                    float.class, float.class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam p) {
                            if (((Float) p.args[0]) == 0.0f && ((Float) p.args[1]) == 0.0f) {
                                p.args[0] = 1.0f;
                                p.args[1] = 1.0f;
                                log("MediaPlayer.setVolume(0,0) -> 1.0");
                            }
                        }
                    });
            XposedHelpers.findAndHookMethod(MediaPlayer.class, "start", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        ((MediaPlayer) p.thisObject).setVolume(1.0f, 1.0f);
                    } catch (Throwable ignored) {
                    }
                }
            });
            log("hooked MediaPlayer.setVolume/start");
        } catch (Throwable t) {
            log("hook MediaPlayer FAIL " + t);
        }
    }

    // ------------------------------------------------------------ 心跳（供主页检测是否生效）

    private static android.content.Context currentApp() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            java.lang.reflect.Method m = at.getMethod("currentApplication");
            return (android.content.Context) m.invoke(null);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 每 15 秒向本模块的 AliveProvider 发一次 ping；模块被禁用后 ping 停止，主页会显示未生效。 */
    private void startHeartbeat() {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                while (true) {
                    try {
                        android.content.Context ctx = currentApp();
                        if (ctx != null) {
                            android.os.Bundle b = new android.os.Bundle();
                            ctx.getContentResolver().call(
                                    android.net.Uri.parse("content://com.lcs.wxstatus.alive"),
                                    "ping", null, b);
                        }
                    } catch (Throwable ignored) {
                    }
                    try {
                        Thread.sleep(15000L);
                    } catch (Throwable e) {
                        return;
                    }
                }
            }
        });
        t.setDaemon(true);
        t.start();
        log("heartbeat thread started");
    }
}
