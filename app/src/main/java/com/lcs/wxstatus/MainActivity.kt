package com.lcs.wxstatus

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.suqi8.coui.kmp.basic.Button
import io.github.suqi8.coui.kmp.basic.ButtonDefaults
import io.github.suqi8.coui.kmp.basic.COUIScrollBehavior
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.Scaffold
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TextButton
import io.github.suqi8.coui.kmp.basic.TopAppBar
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.theme.ColorSchemeMode
import io.github.suqi8.coui.kmp.theme.ThemeController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        run {
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
        }
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        val night = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val insets = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        insets.isAppearanceLightStatusBars = !night
        insets.isAppearanceLightNavigationBars = !night
        setContent {
            val controller = remember { ThemeController(ColorSchemeMode.System) }
            COUITheme(controller = controller) {
                AppPage()
            }
        }
    }
}

private fun copyText(ctx: Context, text: String, tip: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("text", text))
    Toast.makeText(ctx, tip, Toast.LENGTH_LONG).show()
}

private val SU_PATHS = listOf(
    "su", "/system/bin/su", "/system/xbin/su", "/sbin/su",
    "/debug_ramdisk/su", "/data/adb/ksu/bin/su", "/data/adb/magisk/su"
)

/** 0=未授予 1=已授予 2=已授权但 su 被拒 */
private fun rootState(): Int {
    var denied = false
    for (su in SU_PATHS) {
        try {
            val pb = ProcessBuilder(su, "-c", "id")
            pb.redirectErrorStream(true)
            val p = pb.start()
            val out = p.inputStream.bufferedReader().readText()
            val code = p.waitFor()
            android.util.Log.i("WXSU_UI", "su[$su] code=$code out=" + out.trim().take(80))
            if (code == 0 && out.contains("uid=0")) return 1
        } catch (t: Throwable) {
            val m = t.message ?: ""
            if (m.contains("error=13") || m.contains("Permission denied")) denied = true
        }
    }
    return if (denied) 2 else 0
}

private fun suExec(cmd: String): String {
    for (su in SU_PATHS) {
        try {
            val pb = ProcessBuilder(su, "-c", cmd)
            pb.redirectErrorStream(true)
            val p = pb.start()
            val out = p.inputStream.bufferedReader().readText()
            if (p.waitFor() == 0) return out
        } catch (_: Throwable) {
        }
    }
    return ""
}

/** 只用 root 停止微信；未授权则失败。 */
private fun stopWeChat(): String {
    for (su in SU_PATHS) {
        try {
            val p = Runtime.getRuntime().exec(arrayOf(su, "-c", "am force-stop com.tencent.mm"))
            if (p.waitFor() == 0) {
                Thread.sleep(250)
                return "已停止微信"
            }
        } catch (_: Throwable) {
        }
    }
    return "Root 未授予，停止失败"
}

/**
 * 读取管理器配置库，判断本模块在 LSP 里是否启用、作用域是否勾选微信。
 * 3=已启用且勾选微信 2=已启用但未勾选 1=未启用 0=读取失败
 */
private fun lspScopeState(ctx: Context): Int {
    val found = suExec("find /data/adb -maxdepth 5 -name modules_config.db 2>/dev/null")
        .lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
    android.util.Log.i("WXSU_UI", "lsp db=" + found)
    if (found == null) return 0
    return try {
        val dst = File(ctx.cacheDir, "lsp.db")
        suExec("cp '$found' '${dst.absolutePath}' && chmod 644 '${dst.absolutePath}'")
        suExec("[ -f '$found-wal' ] && cp '$found-wal' '${dst.absolutePath}-wal' && chmod 644 '${dst.absolutePath}-wal'")
        suExec("[ -f '$found-shm' ] && cp '$found-shm' '${dst.absolutePath}-shm' && chmod 644 '${dst.absolutePath}-shm'")
        val db = SQLiteDatabase.openDatabase(dst.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        val enabled = db.rawQuery(
            "SELECT enabled FROM modules_state WHERE module_pkg_name=? AND user_id=0",
            arrayOf("com.lcs.wxstatus")
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else -1 }
        val scoped = db.rawQuery(
            "SELECT COUNT(*) FROM scope WHERE module_pkg_name=? AND app_pkg_name=? AND user_id=0",
            arrayOf("com.lcs.wxstatus", "com.tencent.mm")
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        android.util.Log.i("WXSU_UI", "enabled=" + enabled + " scoped=" + scoped)
        db.close()
        when {
            enabled <= 0 -> 1
            scoped > 0 -> 3
            else -> 2
        }
    } catch (t: Throwable) {
        android.util.Log.i("WXSU_UI", "lsp read EX " + t)
        0
    }
}

@Composable
fun AppPage() {
    val ctx = LocalContext.current
    val cs = COUITheme.colorScheme
    val ts = COUITheme.textStyles
    val scroll = COUIScrollBehavior(followScroll = false)
    val scope = rememberCoroutineScope()

    // 打开 App 时只检测一次
    var lspState by remember { mutableStateOf(0) }
    var rootSt by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        lspState = withContext(Dispatchers.IO) { lspScopeState(ctx) }
        rootSt = withContext(Dispatchers.IO) { rootState() }
    }

    val title = when (lspState) {
        3 -> "已勾选微信"
        2 -> "已启用，但没勾选微信"
        1 -> "模块未启用"
        else -> "无法读取 LSP 配置"
    }
    val desc = when (lspState) {
        3 -> "模块已启用，作用域包含 微信 com.tencent.mm"
        2 -> "请到作用域里勾选 微信 com.tencent.mm 并保存"
        1 -> "请先在管理器里启用本模块"
        else -> "需要 Root 读取管理器配置；或管理器配置结构不兼容"
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = "WxStatusSonic",
                largeTitle = "WxStatusSonic",
                subtitle = "Unmute WeChat status videos",
                scrollBehavior = scroll
            )
        }
    ) { padding ->
        val contentPadding = remember(padding) { PagePadding(padding) }
        LazyColumn(
            modifier = Modifier.fillMaxSize().nestedScroll(scroll.nestedScrollConnection),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(insideMargin = PaddingValues(16.dp)) {
                    Column {
                        Text(
                            title,
                            style = ts.headlineXS,
                            color = if (lspState == 3) cs.primary else cs.labelPrimary
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "微信 8.0.80 · 模块 v3.9",
                            style = ts.bodyM,
                            color = cs.labelSecondaryVariant
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(desc, style = ts.bodyM, color = cs.labelPrimary)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "检测为一次性：打开本页时读取 LSP 配置库，判断模块是否启用并勾选微信。",
                            style = ts.bodyM,
                            color = cs.labelSecondaryVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            when (rootSt) {
                                1 -> "Root 权限：已授予"
                                2 -> "Root：已授予但 su 不可用 —— 请在 KernelSU 打开「su 兼容模式 / Su compat」"
                                else -> "Root 权限：未授予（读取配置和「停止微信」需要）"
                            },
                            style = ts.bodyM,
                            color = if (rootSt == 1) cs.primary else cs.labelSecondaryVariant
                        )
                    }
                }
            }

            item {
                Card(insideMargin = PaddingValues(16.dp)) {
                    Column {
                        Text("效果", style = ts.headlineXS, color = cs.labelPrimary)
                        Spacer(Modifier.height(8.dp))
                        EffectRow("我的 / 好友主页 状态视频", "有声")
                        EffectRow("朋友圈里点开的状态", "有声")
                        EffectRow("朋友圈信息流自动播放", "静音")
                        EffectRow("语音 / 视频号 / 聊天视频", "不受影响")
                    }
                }
            }

            item {
                Card(insideMargin = PaddingValues(16.dp)) {
                    Column {
                        Text("核心挂钩", style = ts.headlineXS, color = cs.labelPrimary)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "AudioTrack#setVolume(float)\n" +
                                "0 音量且 content_type == 2(MUSIC) 时抬到 1.0\n" +
                                "另有 MediaPlayer / thumbplayer(ts4.u、TPPlayer) 兜底",
                            style = ts.bodyM,
                            color = cs.labelSecondaryVariant
                        )
                    }
                }
            }

            item {
                Card(insideMargin = PaddingValues(16.dp)) {
                    Column {
                        Text("启用步骤", style = ts.headlineXS, color = cs.labelPrimary)
                        Spacer(Modifier.height(8.dp))
                        StepRow("1", "打开你的管理器 → 模块 → 开启本模块")
                        StepRow("2", "作用域 → 勾选 微信 com.tencent.mm → 保存")
                        StepRow("3", "点下面的「停止微信」，再重新打开微信")
                        StepRow("4", "回到本页确认显示「已勾选微信」")
                    }
                }
            }

            item {
                Button(
                    onClick = {
                        scope.launch {
                            val msg = withContext(Dispatchers.IO) { stopWeChat() }
                            Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = rootSt == 1,
                    colors = ButtonDefaults.buttonColorsPrimary()
                ) {
                    Text(if (rootSt == 1) "停止微信" else "停止微信（需 Root）")
                }
            }

            item {
                TextButton(
                    text = "复制诊断命令",
                    onClick = {
                        copyText(ctx, "adb logcat -c; adb logcat -s WXSU:I", "已复制诊断命令")
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            item {
                Text(
                    "回滚：adb uninstall com.lcs.wxstatus，或在管理器关闭开关。本模块不改微信本体、不重打包、不动签名。",
                    style = ts.bodyM,
                    color = cs.labelSecondaryVariant,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun EffectRow(title: String, badge: String) {
    val cs = COUITheme.colorScheme
    val ts = COUITheme.textStyles
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = ts.bodyM, color = cs.labelPrimary, modifier = Modifier.weight(1f))
        Text(badge, style = ts.bodyM, color = cs.primary)
    }
}

@Composable
private fun StepRow(no: String, text: String) {
    val cs = COUITheme.colorScheme
    val ts = COUITheme.textStyles
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(no, style = ts.bodyM, color = cs.primary, modifier = Modifier.width(22.dp))
        Text(text, style = ts.bodyM, color = cs.labelPrimary)
    }
}

/** 惰性 PaddingValues：布局阶段才读取 Scaffold padding。 */
private class PagePadding(private val inner: PaddingValues) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: androidx.compose.ui.unit.LayoutDirection) = 16.dp
    override fun calculateTopPadding() = inner.calculateTopPadding() + 12.dp
    override fun calculateRightPadding(layoutDirection: androidx.compose.ui.unit.LayoutDirection) = 16.dp
    override fun calculateBottomPadding(): androidx.compose.ui.unit.Dp {
        val b = inner.calculateBottomPadding()
        return if (b > 32.dp) b else 32.dp
    }
}
