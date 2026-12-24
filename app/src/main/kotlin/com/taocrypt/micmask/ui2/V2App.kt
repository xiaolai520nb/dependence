package com.taocrypt.micmask.ui2

/**
 * 主界面（Compose）：变声 / 传音 / 语音 / 设置 四个 Tab 的全部页面与交互（含虚拟声卡、场景预设、语音音效包、KX 连线、VST 插件、外观等）。
 */
import com.taocrypt.micmask.tr

import com.taocrypt.micmask.Prefs

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.absoluteValue
import com.taocrypt.micmask.inject.FxChain
import com.taocrypt.micmask.inject.cardPresets
import com.taocrypt.micmask.ui.theme.KeyColors
import com.taocrypt.micmask.ui.theme.micMaskThemeController
import com.taocrypt.micmask.ui.theme.OledTheme
import com.taocrypt.micmask.ui.theme.PresetCardLook
import com.taocrypt.micmask.ui.theme.StartBtnLook
import com.taocrypt.micmask.ui.theme.StartTextLook
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.UiState
import com.taocrypt.micmask.repo.ModelRepo
import com.taocrypt.micmask.ui2.glass.FloatingBottomBar
import com.taocrypt.micmask.ui2.glass.FloatingBottomBarItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.textureBlur
import top.yukonga.miuix.kmp.blur.BlurDefaults
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.drawBackdrop
import com.taocrypt.micmask.ui2.glass.vibrancy
import top.yukonga.miuix.kmp.blur.blur
import com.taocrypt.micmask.ui2.glass.lens
import top.yukonga.miuix.kmp.blur.highlight.BloomStroke
import top.yukonga.miuix.kmp.blur.highlight.Highlight
import top.yukonga.miuix.kmp.blur.highlight.LightPosition
import top.yukonga.miuix.kmp.blur.highlight.LightSource
import top.yukonga.miuix.kmp.icon.MiuixIcons
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Share
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.icon.extended.Download
import top.yukonga.miuix.kmp.icon.extended.Edit
import top.yukonga.miuix.kmp.icon.extended.Link
import top.yukonga.miuix.kmp.icon.extended.Mic
import top.yukonga.miuix.kmp.icon.extended.Music
import top.yukonga.miuix.kmp.icon.extended.Pause
import top.yukonga.miuix.kmp.icon.extended.Play
import top.yukonga.miuix.kmp.icon.extended.Share
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.icon.extended.Tune
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.preference.WindowDropdownPreference
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.window.WindowDialog
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// ------------------------------------------------------------------ 外观设置（存 prefs "ui"）

// 主色列表 KeyColors、主题决定逻辑 micMaskThemeController / OledTheme 在 AppTheme.kt（App 与快捷录音悬浮窗共用）

private class UiPrefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("ui", 0)
    var mode by mutableIntStateOf(sp.getInt("mode", 0))          // 0 跟随系统 1 浅色 2 深色
    // 莫奈取色默认关闭：老版本默认是开，升级后一次性关掉（之后用户自己打开会记住）
    var monet by mutableStateOf(run {
        if (!sp.getBoolean("monet_default_off", false)) {
            sp.edit().putBoolean("monet", false).putBoolean("monet_default_off", true).apply()
            false
        } else sp.getBoolean("monet", false)
    })
    var key by mutableIntStateOf(sp.getInt("key", 0))
    var glass by mutableStateOf(sp.getBoolean("glass", true))
    var oled by mutableStateOf(sp.getBoolean("oled", false))     // 深色时背景纯黑
    fun save() = sp.edit().putInt("mode", mode).putBoolean("monet", monet).putInt("key", key).putBoolean("glass", glass).putBoolean("oled", oled).apply()
    fun controller(): ThemeController = micMaskThemeController(mode, monet, key)
}

/** v2 界面：四栏（变声〔AI 变声 / 普通变声 / 虚拟声卡 三段〕/ 传音 / 语音 / 设置）+ 二级页，悬浮液态玻璃底栏 */
@Composable
fun V2App(vm: MainViewModel) {
    val ctx = LocalContext.current
    val ui = remember { UiPrefs(ctx) }
    remember { PresetCardLook.load(ctx); StartBtnLook.load(ctx); StartTextLook.load(ctx) }
    val controller = remember(ui.mode, ui.monet, ui.key) { ui.controller() }
    OledTheme(controller, ui.oled) {
        val isLight = MiuixTheme.colorScheme.background.luminance() >= 0.5f
        val window = (ctx as? Activity)?.window
        SideEffect {
            window?.let { w -> WindowCompat.getInsetsController(w, w.decorView).apply {
                isAppearanceLightStatusBars = isLight; isAppearanceLightNavigationBars = isLight } }
        }
        val st by vm.state.collectAsStateWithLifecycle()
        // toast 改由 MainViewModel 统一弹出（后台/悬浮窗也显示）
        LaunchedEffect(st.error) { st.error?.let { Toast.makeText(ctx, it, Toast.LENGTH_LONG).show(); vm.clearError() } }

        var sub by rememberSaveable { mutableStateOf<String?>(null) }
        // 从说明弹窗打开使用教程时要跳到的小节锚点（null = 从头看）
        var manualJump by rememberSaveable { mutableStateOf<String?>(null) }
        val shared by com.taocrypt.micmask.SharedIn.uris.collectAsStateWithLifecycle()
        LaunchedEffect(shared) {
            if (shared.isEmpty()) return@LaunchedEffect
            val list = shared; com.taocrypt.micmask.SharedIn.uris.value = emptyList()
            val toSfx = com.taocrypt.micmask.SharedIn.toSfx; com.taocrypt.micmask.SharedIn.toSfx = false
            vm.handleShared(list, toSfx)?.let { if (it == "@sfx") { sub = null; PageJump.go(2) } else sub = it }
        }
        // 主页当前 tab 提到外层：进二级页再返回时 MainTabs 会重建，靠它回到原来的 tab
        var mainPage by rememberSaveable { mutableStateOf(0) }
        LaunchedEffect(sub) { com.taocrypt.micmask.L.i("打开页面：${sub ?: "主页"}") }
        BackHandler(enabled = sub != null) { sub = null }

        LaunchedEffect(Unit) { vm.initFx() }
        // 子页面：从右侧推入 + 主页轻微后退变暗；返回时反向（仿 MIUI 页面转场）
        AnimatedContent(
            targetState = sub,
            transitionSpec = {
                val forward = targetState != null
                val dur = 380
                val ease = CubicBezierEasing(0.2f, 0.9f, 0.1f, 1f)
                if (forward) {
                    (slideInHorizontally(tween(dur, easing = ease)) { it } + fadeIn(tween(dur / 2))) togetherWith
                        (slideOutHorizontally(tween(dur, easing = ease)) { -it / 4 } + fadeOut(tween(dur, easing = ease), 0.6f))
                } else {
                    (slideInHorizontally(tween(dur, easing = ease)) { -it / 4 } + fadeIn(tween(dur, easing = ease), 0.6f)) togetherWith
                        (slideOutHorizontally(tween(dur, easing = ease)) { it } + fadeOut(tween(dur / 2)))
                }.apply { targetContentZIndex = if (forward) 1f else 0f }
            },
            label = "sub",
        ) { page ->
            Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.background)) {
                when (page) {
                    "tts" -> SubPage(tr("文字转语音"), { sub = null }) { TtsPage(vm, st) }
                    "whitelist" -> SubPage(tr("目标应用"), { sub = null }) { WhitelistPage(vm) }
                    "zygtargets" -> SubPage(tr("进程内供音目标应用"), { sub = null }) { WhitelistPage(vm, zyg = true, restart = st.zygRestart) }
                    "theme" -> SubPage(tr("外观"), { sub = null }) { ThemePage(ui) }
                    "about" -> SubPage(tr("关于"), { sub = null }) { AboutPage(vm, { sub = "logs" }, { sub = "mirrors" }, { sub = "disclaimer" }, { sub = "refs" }, { sub = "privacy" }, { sub = "feedback" }) }
                    "disclaimer" -> SubPage(tr("免责声明"), { sub = "about" }) { DisclaimerPage() }
                    "refs" -> SubPage(tr("参考项目"), { sub = "about" }) { RefsPage() }
                    "mirrors" -> SubPage(tr("下载镜像"), { sub = "about" }) { com.taocrypt.micmask.update.MirrorPage() }
                    "logs" -> SubPage(tr("日志"), { sub = null }) { LogPage(vm) }
                    "mim3" -> SubPage(tr("制作音效包"), { sub = null }) { Mim3Page(vm, st) }
                    "feedback" -> SubPage(tr("反馈问题"), { sub = null }) { FeedbackPage(0, st.speakerMode) }
                    "privacy" -> SubPage(tr("隐私说明"), { sub = null }) { PrivacyPage() }
                    "manual" -> SubPage(tr("使用教程"), { sub = null; manualJump = null }) { ManualPage(manualJump) }
                    else -> MainTabs(vm, st, ui, mainPage, { mainPage = it }) { sub = it }
                }
            }
        }
        // round10：分享 / 打开方式进来的普通音频 → 选「文件变声 / 导入本地音频 / 加入音效包」
        if (st.shareAudioAsk.isNotEmpty()) {
            fun go(r: String?) { r?.let { if (it == "@sfx") { sub = null; PageJump.go(2) } else sub = it } }
            WindowDialog(show = true, title = tr("导入到 MicMask"), summary = tr("收到 {0} 个音频，要用来做什么？", st.shareAudioAsk.size),
                onDismissRequest = { vm.shareAudioChoose(null) }) {
                top.yukonga.miuix.kmp.basic.TextButton(tr("文件变声"), onClick = { go(vm.shareAudioChoose(true)) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
                top.yukonga.miuix.kmp.basic.TextButton(tr("导入本地音频"), onClick = { go(vm.shareAudioToLocal()) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                top.yukonga.miuix.kmp.basic.TextButton(tr("加入音效包"), onClick = { go(vm.shareAudioChoose(false)) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                top.yukonga.miuix.kmp.basic.TextButton(tr("取消"), onClick = { vm.shareAudioChoose(null) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        if (st.echoAsk) {
            WindowDialog(show = true, title = tr("外放回音提醒"), onDismissRequest = { vm.echoHintDone(false) }) {
                Text(tr("两人同时开麦时，对方说的话被你这边又变声传了出去，而且声音越来越尖？\n\n外放时对方声音会被麦克风收进去再变声送回，形成回音。每绕一圈就再变一次调，所以越来越尖。请戴耳机，或关闭耳返、调高静音门限。\n\n只要有一方戴耳机，越绕越尖的循环就会断开；两人都戴效果最好。"), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.TextButton(tr("知道了"), onClick = { vm.echoHintDone(false) }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
                top.yukonga.miuix.kmp.basic.TextButton(tr("不再提示"), onClick = { vm.echoHintDone(true) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        // alpha.10：安卓 13 以下 + Magisk Alpha，下载模块前再确认一次
        var moduleRiskAsk by remember { mutableStateOf(false) }
        LaunchedEffect(st.shellNoRouteAsk) { if (st.shellNoRouteAsk) vm.refreshMagiskAlphaRisk() }
        if (moduleRiskAsk) {
            WindowDialog(show = true, title = tr("刷入模块前请注意"), onDismissRequest = { moduleRiskAsk = false }) {
                MagiskAlphaWarning()
                top.yukonga.miuix.kmp.basic.TextButton(tr("我已了解风险，继续下载"), onClick = {
                    moduleRiskAsk = false
                    runCatching { com.taocrypt.micmask.L.w("模块风险提示：用户确认后继续打开模块下载页") }
                    openUrl(ctx, AboutLinks.SITE_MODULE)
                }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                top.yukonga.miuix.kmp.basic.TextButton(tr("取消"), onClick = { moduleRiskAsk = false }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
            }
        }
        // alpha.32：这台手机的系统不允许 shell（Shizuku / adb）注入麦克风
        if (st.shellNoRouteAsk) {
            WindowDialog(show = true, title = tr("这台手机不能用 Shizuku 注入"), onDismissRequest = { vm.dismissShellNoRoute() }) {
                Text(tr("这台手机的系统没有给 shell（Shizuku / adb 启动的服务）音频路由权限（MODIFY_AUDIO_ROUTING），MicMask 没法把变声送进其他应用的麦克风，反复点开始也不会成功。\n\n解决办法：\n· 手机已 ROOT：刷入 MicMask 模块，在「设置 → 运行模式」开启「系统权限模式」（ROOT 模式注入时同样降为 shell 身份，单开 ROOT 模式通常也不行）。\n· 没有 ROOT：可以用普通模式（外放录播），或用传音让电脑 / 另一台手机变声。\n\n已记住这个结果：之后在当前模式下点开始会直接显示这条说明，不再启动注入。切换运行模式、升级 App 或在「设置 → 其他 → 重置换源」后会重新检测。"), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.TextButton(tr("知道了"), onClick = { vm.dismissShellNoRoute() }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
                top.yukonga.miuix.kmp.basic.TextButton(tr("查看说明"), onClick = {
                    vm.dismissShellNoRoute()
                    manualJump = Md.slug(com.taocrypt.micmask.inject.ShellRouteGate.MANUAL_HEADING)
                    sub = "manual"
                }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                if (vm.magiskAlphaRisk.value) MagiskAlphaWarning(Modifier.padding(top = 12.dp))
                top.yukonga.miuix.kmp.basic.TextButton(tr("下载模块"), onClick = {
                    vm.dismissShellNoRoute()
                    if (vm.magiskAlphaRisk.value) moduleRiskAsk = true else openUrl(ctx, AboutLinks.SITE_MODULE)
                }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        // 2.1.4：模块防卡开机自救——上次开机异常，模块已自动降级 / 停用
        st.moduleRescue?.let { r ->
            val why = when (r.reason) {
                "privapp-allowlist" -> tr("系统权限白名单不全（privapp 权限）")
                "micmask-zygisk" -> tr("进程内供音（Zygisk）崩溃")
                "zygisk-env" -> tr("Zygisk 环境（Zygisk 实现冲突或不兼容）")
                "system_server-crash" -> tr("系统服务崩溃")
                "watchdog-loop" -> tr("开机时系统进程反复重启")
                else -> tr("未知（请导出日志）")
            }
            WindowDialog(show = true, title = tr("上次开机异常，模块已自动降级"), onDismissRequest = { vm.dismissModuleRescue() }) {
                Text((if (r.mode == "hard") tr("关闭功能后开机仍然失败，MicMask 模块已整体停用（管理器里显示为已停用），手机这次已正常开机。")
                    else tr("上次开机没有完成（卡在开机画面 45 秒以上，或系统进程反复重启），MicMask 模块已自动关闭「系统权限」和「进程内供音」，手机这次已正常开机。")) +
                    tr("\n\n时间：{0}\n原因猜测：{1}\n\n建议先导出日志反馈，再逐项恢复：每次只恢复一项并重启，能正常开机再恢复另一项。恢复后如果再开机失败，模块会再次自动关闭。恢复需要 ROOT 授权，重启手机后生效。", r.time.ifEmpty { "-" }, why),
                    fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.TextButton(tr("导出日志反馈"), onClick = { vm.dismissModuleRescue(); sub = "logs" }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
                top.yukonga.miuix.kmp.basic.TextButton(tr("只恢复系统权限"), onClick = { vm.restoreModule(com.taocrypt.micmask.inject.ModuleRescueInfo.Kind.PRIV) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                top.yukonga.miuix.kmp.basic.TextButton(tr("只恢复进程内供音"), onClick = { vm.restoreModule(com.taocrypt.micmask.inject.ModuleRescueInfo.Kind.ZYG) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                top.yukonga.miuix.kmp.basic.TextButton(tr("全部恢复"), onClick = { vm.restoreModule(com.taocrypt.micmask.inject.ModuleRescueInfo.Kind.ALL) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                top.yukonga.miuix.kmp.basic.TextButton(tr("保持关闭"), onClick = { vm.dismissModuleRescue() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        // alpha.32：装的是第三方 Shizuku 兼容版，它启动注入进程后会立即退出（自启也不行）
        if (st.shizukuCompatAsk) {
            WindowDialog(show = true, title = tr("当前 Shizuku 不是官方版"), onDismissRequest = { vm.dismissShizukuCompat() }) {
                Text(tr("这台手机装的是第三方 Shizuku 兼容版，不是 RikkaApps 的官方 Shizuku。它启动 MicMask 的注入进程后会立即退出（日志里是「ClassNotFoundException: moe.shizuku.api.BinderContainer」），MicMask 换用自启方式也没有成功，反复点开始不会好。\n\n解决办法：卸载这个兼容版，安装官方 Shizuku（RikkaApps 出品，从 GitHub 或 Google Play 下载），启动后回到 MicMask 重新授权。\n\n已记住这个结果：之后在 Shizuku 模式下点开始会直接显示这条说明，不再启动注入。换装官方 Shizuku 后重新授权、切换运行模式、升级 App 或在「设置 → 其他 → 重置换源」后会重新检测。"), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.TextButton(tr("知道了"), onClick = { vm.dismissShizukuCompat() }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
                top.yukonga.miuix.kmp.basic.TextButton(tr("查看说明"), onClick = {
                    vm.dismissShizukuCompat()
                    manualJump = Md.slug(com.taocrypt.micmask.inject.ShizukuCompatGate.MANUAL_HEADING)
                    sub = "manual"
                }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        // latency-help：「延迟太高？」自检弹窗（状态行按钮 / 反馈分流打开）
        LatencyHelpDialog(vm, st) { sub = null; PageJump.go(1) }
        DownloadNetHintDialog(openRepo = {
            ctx.getSharedPreferences("ui", 0).edit().putBoolean("fold_repo", false).apply()
            sub = null; PageJump.go(3)
        })
        if (vm.shizukuMissing.value) {
            WindowDialog(show = true, title = tr("没有安装 Shizuku"), onDismissRequest = { vm.shizukuMissing.value = false }) {
                Text(tr("Shizuku 注入模式需要先安装 Shizuku 并启动它的服务。可以在官网资源下载页下载 Shizuku，安装、启动后回到这里再点「授权 Shizuku」。已 Root 的手机也可以改用 Root 模式。"), fontSize = 14.sp)
                TextButton(tr("打开资源下载页"), onClick = {
                    vm.shizukuMissing.value = false
                    runCatching { com.taocrypt.micmask.L.i("Shizuku 未安装：打开资源下载页 shizuku") }
                    openUrl(ctx, com.taocrypt.micmask.repo.ResourcePage.url(com.taocrypt.micmask.repo.ResourcePage.SHIZUKU))
                }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp), colors = ButtonDefaults.textButtonColorsPrimary())
                TextButton(tr("知道了"), onClick = { vm.shizukuMissing.value = false }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        if (st.monSpeakerAsk) {
            WindowDialog(show = true, title = tr("外放时打开耳返？"), onDismissRequest = { vm.monSpeakerDone(false) }) {
                Text(tr("现在没有戴耳机。耳返会从扬声器放出变声后的声音，再被麦克风收进去，容易啸叫或产生回音，对方也会听到。建议先戴耳机。"), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.TextButton(tr("取消"), onClick = { vm.monSpeakerDone(false) }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
                top.yukonga.miuix.kmp.basic.TextButton(tr("仍然打开"), onClick = { vm.monSpeakerDone(true) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        if (st.importing && st.importTotal > 0) {
            WindowDialog(show = true, title = tr("正在导入模型"), summary = "${st.importDone}/${st.importTotal}  ${st.importName}") {
                LinearProgressIndicator(progress = st.importDone.toFloat() / st.importTotal.coerceAtLeast(1))
            }
        }
        // 首启同意弹窗：等导入弹窗结束再弹（启动后稍等一下）
        var consentNeed by remember { mutableStateOf(com.taocrypt.micmask.BeaconHub.consentNeeded(ctx)) }
        var settled by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(1500); settled = true }
        val otherDialog = st.importing
        // 阻断公告（停服维护）优先于同意弹窗与其他公告；变声中不打断，停止后再弹（期间不能开始新的变声，见 MainViewModel.toggleLive）
        val blockShown = BeaconBlockDialog(blocked = !settled || otherDialog || st.liveOn)
        BeaconConsentDialog(show = consentNeed && settled && !otherDialog && !blockShown) { consentNeed = false }
        // dialog 公告：同意之后、变声中不弹
        BeaconNoticeDialogs(blocked = !settled || consentNeed || otherDialog || st.liveOn || blockShown)
        // 旧版本覆盖安装：旧预设没有分组 → 问要不要新建一个分组全部收进去（问过一次就不再问）
        if (st.presetGroupAsk > 0 && settled && !otherDialog && !blockShown) {
            var gname by remember { mutableStateOf(tr("我的预设")) }
            WindowDialog(show = true, title = tr("新建分组"), summary = tr("检测到旧版本留下的 {0} 个没分组的场景预设，要新建一个分组把它们全部放进去吗？", st.presetGroupAsk),
                onDismissRequest = { vm.dismissPresetGroupAsk() }) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextField(value = gname, onValueChange = { gname = it.take(24) }, label = tr("分组名"), singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(tr("不用了"), onClick = { vm.dismissPresetGroupAsk() }, modifier = Modifier.weight(1f))
                        TextButton(tr("全部放进去"), onClick = { vm.confirmPresetGroupAsk(gname) }, enabled = gname.isNotBlank(), modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColorsPrimary())
                    }
                }
            }
        }
    }
}

private val tabSpring = spring<Float>(dampingRatio = 0.86f, stiffness = 260f)

private data class Tab(val title: String, val icon: ImageVector)
// 2.1.1-alpha.11：原第 2 栏「效果」（虚拟声卡页）并入「变声」页第 3 段，空出的第 2 栏改为「传音」
private val Tabs get() = listOf(Tab(tr("变声"), MiuixIcons.Mic), Tab(tr("传音"), MiuixIcons.Link), Tab(tr("语音"), MiuixIcons.Music), Tab(tr("设置"), MiuixIcons.Settings))
private val TabTitles get() = listOf(tr("变声"), tr("传音"), tr("语音"), tr("设置"))

/** 请求主页切到某一页（[page]：0 变声 1 传音 2 语音（音效包）3 设置），请求号递增 */
internal object PageJump {
    val req = androidx.compose.runtime.mutableIntStateOf(0)
    @Volatile var page = 0
    var done = 0
    fun go(p: Int) { page = p; req.intValue++ }
}

@Composable
private fun MainTabs(vm: MainViewModel, st: UiState, ui: UiPrefs, page0: Int, onPage: (Int) -> Unit, open: (String) -> Unit) {
    val pager = rememberPagerState(initialPage = page0.coerceIn(0, Tabs.size - 1)) { Tabs.size }
    LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.collect { onPage(it) } }
    // 外部请求切页（第 6 轮：分享音频导入音效包后跳到音效包页）
    val jump = PageJump.req.intValue
    LaunchedEffect(jump) { if (jump > PageJump.done) { PageJump.done = jump; pager.animateScrollToPage(PageJump.page.coerceIn(0, Tabs.size - 1), animationSpec = tabSpring) } }
    val scope = rememberCoroutineScope()
    // after-211：底栏双击当前页 → 滚回顶部，并把本页临时展开的内容恢复成默认（重建本页列表；记在设置里的折叠分组保持用户选择）
    val topReq = remember { androidx.compose.runtime.mutableStateListOf(*Array(Tabs.size) { 0 }) }
    val resetGen = remember { androidx.compose.runtime.mutableStateListOf(*Array(Tabs.size) { 0 }) }
    val lastTap = remember { longArrayOf(0L, -1L) }  // [时间, 页]
    val tabTap: (Int) -> Unit = { i ->
        val now = android.os.SystemClock.uptimeMillis()
        if (i == pager.currentPage && lastTap[1] == i.toLong() && now - lastTap[0] < 400L) { topReq[i]++; lastTap[0] = 0L }
        else { lastTap[0] = now; lastTap[1] = i.toLong(); if (i != pager.targetPage) scope.launch { pager.animateScrollToPage(i, animationSpec = tabSpring) } }
    }
    val floating = Build.VERSION.SDK_INT >= 33
    val surface = MiuixTheme.colorScheme.surface
    val backdrop = rememberLayerBackdrop { drawRect(surface); drawContent() }
    Scaffold(
        bottomBar = {
            if (!floating) NavigationBar {
                Tabs.forEachIndexed { i, t -> NavigationBarItem(selected = pager.currentPage == i,
                    onClick = { tabTap(i) }, icon = t.icon, label = t.title) }
            }
        },
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
    ) { _ ->
        Box(Modifier.fillMaxSize()) {
            HorizontalPager(pager, Modifier.fillMaxSize().then(if (floating) Modifier.layerBackdrop(backdrop) else Modifier),
                userScrollEnabled = !presetReordering.value,
                beyondViewportPageCount = 1) { page ->
                val sb = MiuixScrollBehavior()
                Scaffold(modifier = Modifier.graphicsLayer {
                        // 翻页时：离开的页轻微缩小、变淡，进来的页反向，减少「硬切」感
                        val off = ((pager.currentPage - page) + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                        alpha = 1f - off * 0.35f
                        val sc = 1f - off * 0.06f
                        scaleX = sc; scaleY = sc
                    }, topBar = { TopAppBar(title = TabTitles[page], scrollBehavior = sb) },
                    contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0)) { pad ->
                    val bottom = if (floating) 100.dp else 16.dp
                    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
                    val req = topReq[page]
                    val done = remember { intArrayOf(req) }
                    LaunchedEffect(req) {
                        if (req != done[0]) { done[0] = req; listState.animateScrollToItem(0); resetGen[page]++ }
                    }
                    val heroRun = true   // 背景视频持续播放；App 进后台由 HeroVideo 按生命周期暂停
                    androidx.compose.runtime.key(resetGen[page]) {
                    androidx.compose.runtime.CompositionLocalProvider(LocalHeroVideoRun provides heroRun) {
                    LazyColumn(
                        Modifier.fillMaxSize().overScrollVertical().nestedScroll(sb.nestedScrollConnection),
                        state = listState,
                        userScrollEnabled = !presetReordering.value,
                        contentPadding = PaddingValues(top = pad.calculateTopPadding(), bottom = bottom),
                    ) {
                        when (page) {
                            0 -> voicePage(vm, st, open)
                            1 -> linkPage(vm, st)
                            2 -> soundBoardPage(vm, st, open)
                            else -> settingsPage(vm, st, open)
                        }
                    }
                    }
                    }
                }
            }
            if (floating) {
                FloatingBottomBar(
                    modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 12.dp)
                        .clickable(remember { MutableInteractionSource() }, null) {},
                    // 用 targetPage：跨两页切换时 currentPage 会经过中间页，玻璃条拿到中间页会回调 onSelected 把翻页截停在中间
                    selectedIndex = { pager.targetPage },
                    onSelected = { i -> if (i != pager.targetPage) scope.launch { pager.animateScrollToPage(i, animationSpec = tabSpring) } },
                    backdrop = backdrop,
                    onReselect = { tabTap(pager.targetPage) },
                    tabsCount = Tabs.size,
                    isBlurEnabled = ui.glass,
                    isGaussianBlurEnabled = !ui.glass,
                ) {
                    Tabs.forEachIndexed { i, t ->
                        FloatingBottomBarItem(onClick = { tabTap(i) },
                            modifier = Modifier.defaultMinSize(minWidth = 72.dp)) {
                            Icon(t.icon, t.title, tint = MiuixTheme.colorScheme.onSurface)
                            Text(t.title, fontSize = 11.sp, lineHeight = 14.sp, color = MiuixTheme.colorScheme.onSurface,
                                maxLines = 1, softWrap = false, overflow = TextOverflow.Visible)
                        }
                    }
                }
            }
        }
    }
    // AI/音调页 LiveCard 共用 ui 状态，无需额外处理
}

@Composable
private fun SubPage(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Scaffold(topBar = {
        SmallTopAppBar(title = title, navigationIcon = {
            IconButton(onClick = onBack, modifier = Modifier.padding(start = 12.dp)) { Icon(MiuixIcons.Back, tr("返回")) }
        })
    }) { pad -> Box(Modifier.padding(top = pad.calculateTopPadding()).fillMaxSize()) { content() } }
}

private val PagePad = PaddingValues(horizontal = 12.dp)
private val Summary @Composable get() = MiuixTheme.colorScheme.onSurfaceVariantSummary

// ------------------------------------------------------------------ 主控卡（三栏共用）

/** 正在变声时的卡片背景图（assets/floatvid/live_bg.webp） */
@Composable
private fun liveBgBitmap(): ImageBitmap? {
    val ctx = LocalContext.current
    return remember { runCatching {
        ctx.assets.open("floatvid/live_bg").use { ins ->
            android.graphics.BitmapFactory.decodeStream(ins).asImageBitmap()
        }
    }.getOrNull() }
}

/** 背景视频首帧缓存：从别的页面回来重建 TextureView 时先画这一帧，避免闪黑 */
private val heroFirstFrameCache = HashMap<String, android.graphics.Bitmap?>()
private fun heroFirstFrame(file: java.io.File, keyVersion: Int = 0): android.graphics.Bitmap? {
    val k = file.absolutePath + "#" + keyVersion
    if (heroFirstFrameCache.containsKey(k)) return heroFirstFrameCache[k]
    val b = runCatching {
        val r = android.media.MediaMetadataRetriever()
        r.setDataSource(k)
        val f = runCatching { r.getFrameAtTime(0L) }.getOrNull() ?: runCatching { r.frameAtTime }.getOrNull()
        runCatching { r.release() }
        f
    }.getOrNull()
    heroFirstFrameCache[k] = b
    return b
}

/** 页面正在滑动 / 不在当前页时暂停背景视频（避免滚动卡顿） */
private val LocalHeroVideoRun = androidx.compose.runtime.staticCompositionLocalOf { true }

/** 「开始」大卡片的背景视频 / 毛玻璃按钮里的模糊视频：TextureView + MediaPlayer，[fitCover]=true 时按控件比例居中铺满裁剪 */
@Composable
private fun HeroVideo(file: java.io.File, modifier: Modifier, fitCover: Boolean, blurPx: Float = 0f, cornerRadiusPx: Float = 0f, keyVersion: Int = 0,
                      tvRef: Array<android.view.TextureView?>? = null, onFrame: () -> Unit = {}, followScroll: Boolean = true) {
    // 背景视频：App 在前台时持续播放（不再随滑动/翻页暂停），进后台（ON_PAUSE/ON_STOP）暂停
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    var resumed by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(life.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) }
    androidx.compose.runtime.DisposableEffect(life) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, ev ->
            when (ev) {
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> resumed = true
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE, androidx.lifecycle.Lifecycle.Event.ON_STOP -> resumed = false
                else -> {}
            }
        }
        life.addObserver(obs)
        onDispose { life.removeObserver(obs) }
    }
    val run = resumed && (if (followScroll) LocalHeroVideoRun.current else true)
    val runNow = androidx.compose.runtime.rememberUpdatedState(run)
    val onFrameNow = androidx.compose.runtime.rememberUpdatedState(onFrame)
    val mpRef = androidx.compose.runtime.remember { arrayOfNulls<android.media.MediaPlayer>(1) }
    androidx.compose.runtime.key(file, keyVersion) {
        androidx.compose.ui.viewinterop.AndroidView(factory = { c ->
            android.view.TextureView(c).apply {
                val tv = this
                tvRef?.set(0, tv)
                if (cornerRadiusPx > 0f) {
                    outlineProvider = object : android.view.ViewOutlineProvider() {
                        override fun getOutline(view: android.view.View, outline: android.graphics.Outline) {
                            outline.setRoundRect(0, 0, view.width, view.height, cornerRadiusPx)
                        }
                    }
                    clipToOutline = true
                }
                if (blurPx > 0f && Build.VERSION.SDK_INT >= 31) {
                    runCatching {
                        setRenderEffect(android.graphics.RenderEffect.createBlurEffect(blurPx, blurPx, android.graphics.Shader.TileMode.CLAMP))
                    }
                }
                surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
                    private var mp: android.media.MediaPlayer? = null
                    private var sf: android.view.Surface? = null
                    private var vw = 0
                    private var vh = 0
                    private fun fit() {
                        if (!fitCover) return
                        val w = tv.width.toFloat(); val h = tv.height.toFloat()
                        if (w <= 0f || h <= 0f || vw <= 0 || vh <= 0) return
                        val s = maxOf(w / vw, h / vh)
                        val m = android.graphics.Matrix()
                        m.setScale(vw * s / w, vh * s / h, w / 2f, h / 2f)
                        tv.setTransform(m)
                    }
                    override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, width: Int, height: Int) {
                        if (mp != null) return
                        // 先画首帧（缓存）：从别的页回来重建 TextureView 时不会先黑屏卡一下
                        runCatching {
                            val bmp = heroFirstFrame(file, keyVersion)
                            if (bmp != null && width > 0 && height > 0) {
                                runCatching { st.setDefaultBufferSize(width, height) }
                                val s0 = android.view.Surface(st)
                                val cv = s0.lockCanvas(null)
                                cv.drawColor(android.graphics.Color.BLACK)
                                val sc = maxOf(width / bmp.width.toFloat(), height / bmp.height.toFloat())
                                val dw = (bmp.width * sc).toInt(); val dh = (bmp.height * sc).toInt()
                                cv.drawBitmap(bmp, null, android.graphics.Rect((width - dw) / 2, (height - dh) / 2, (width + dw) / 2, (height + dh) / 2), null)
                                s0.unlockCanvasAndPost(cv)
                                s0.release()
                            }
                        }
                        runCatching {
                            val p = android.media.MediaPlayer()
                            mp = p
                            mpRef[0] = p
                            val s = android.view.Surface(st)
                            sf = s
                            p.setDataSource(c, android.net.Uri.fromFile(file))
                            p.setSurface(s)
                            p.isLooping = true
                            p.setVolume(0f, 0f)
                            p.setOnVideoSizeChangedListener { _, w, h -> vw = w; vh = h; fit() }
                            p.setOnPreparedListener { p2 -> vw = p2.videoWidth; vh = p2.videoHeight; fit(); if (runNow.value) runCatching { p2.start() } }
                            p.setOnErrorListener { _, what, extra ->
                                com.taocrypt.micmask.L.e("背景视频错误 what=$what extra=$extra")
                                true
                            }
                            p.prepareAsync()
                        }.onFailure { com.taocrypt.micmask.L.e("背景视频播放失败", it) }
                    }
                    override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, width: Int, height: Int) { fit() }
                    override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean {
                        runCatching { mp?.release() }; mp = null; mpRef[0] = null
                        runCatching { sf?.release() }; sf = null
                        return true
                    }
                    override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) { onFrameNow.value() }
                }
            }
        }, modifier = modifier, update = { tv ->
            tv.visibility = if (run) android.view.View.VISIBLE else android.view.View.INVISIBLE
            val p = mpRef[0]
            if (p != null) runCatching {
                if (run) { if (!p.isPlaying) p.start() } else { if (p.isPlaying) p.pause() }
            }
        })
    }
}

/** mode: 0=AI 1=音调 2=声卡（声卡暂复用变调链路，效果器下一版接入） */
@Composable
private fun HeroCard(vm: MainViewModel, st: UiState, mode: Int) {
    val ai = mode == 0
    val mine = st.liveOn && st.liveMode == mode
    val otherMode = st.liveOn && !mine
    val primary = MiuixTheme.colorScheme.primary
    val onPrimary = MiuixTheme.colorScheme.onPrimary
    val cSpec = tween<androidx.compose.ui.graphics.Color>(420)
    val c1 by animateColorAsState(if (mine) primary else MiuixTheme.colorScheme.surfaceContainer, cSpec, label = "c1")
    val c2 by animateColorAsState(if (mine) primary.copy(alpha = 0.65f) else MiuixTheme.colorScheme.surfaceContainer, cSpec, label = "c2")
    val bg = Brush.linearGradient(listOf(c1, c2))
    val bgImg = if (mine) liveBgBitmap() else null
    // 用户在外观页选的「开始卡片背景」（图片 / 视频）
    val ctx = LocalContext.current
    val hbv = com.taocrypt.micmask.HeroBg.version.intValue
    val hbKind = remember(hbv) { com.taocrypt.micmask.HeroBg.kind(ctx) }
    val hbImg = if (hbKind == 1) remember(hbv) { com.taocrypt.micmask.HeroBg.loadBitmap(ctx) } else null
    val hbVid = if (hbKind == 2) remember(hbv) { com.taocrypt.micmask.HeroBg.file(ctx) } else null
    val onCustom = hbImg != null || hbVid != null
    val heroBg = rememberLayerBackdrop()
    val liquidHighlight = remember {
        Highlight(
            width = 1.5.dp, alpha = 1f,
            style = BloomStroke(
                color = Color.White.copy(alpha = 0.45f),
                innerBlurRadius = 2.dp,
                primaryLight = LightSource(position = LightPosition(0.5f, -0.3f, -0.05f), color = Color.White, intensity = 0.9f),
                secondaryLight = LightSource(position = LightPosition(0.5f, 0.8f, -0.5f), color = Color.White, intensity = 0.4f),
                dualPeak = true,
            ),
        )
    }
    val fg by animateColorAsState(if (mine || onCustom) onPrimary else MiuixTheme.colorScheme.onSurface, cSpec, label = "fg")
    val fg2 by animateColorAsState(if (mine || onCustom) onPrimary.copy(alpha = 0.8f) else Summary, cSpec, label = "fg2")
    // 开始控件里全部文字的不透明度（外观页可调）
    val ta = StartTextLook.alpha.floatValue
    val fgt = fg.copy(alpha = fg.alpha * ta)
    val fg2t = fg2.copy(alpha = fg2.alpha * ta)
    // 说话音量 → 边缘动效强度（-55..0 dB 映射到 0..1；越大边缘越亮越粗）
    val lvlRaw = if (mine) ((st.liveLevelDb + 55f) / 55f).coerceIn(0f, 1f) else 0f
    val lvl by androidx.compose.animation.core.animateFloatAsState(lvlRaw,
        androidx.compose.animation.core.tween(110), label = "lvl")
    Card(Modifier.fillMaxWidth().padding(PagePad).padding(top = 4.dp, bottom = 12.dp).animateContentSize(), insideMargin = PaddingValues(0.dp)) {
        Box {
            // 背景层：视频 / 图片 / 渐变（layerBackdrop 给毛玻璃按钮取背景）
            Box(Modifier.matchParentSize().then(if (hbVid != null) Modifier else Modifier.layerBackdrop(heroBg))) {
                if (hbVid != null) {
                    val vidRun = LocalHeroVideoRun.current
                    val tvRef = remember { arrayOfNulls<android.view.TextureView>(1) }
                    var frameCount by remember { androidx.compose.runtime.mutableIntStateOf(0) }
                    var coverBmp by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
                    var coverOn by remember { mutableStateOf(false) }
                    androidx.compose.runtime.LaunchedEffect(vidRun) {
                        if (!vidRun) {
                            // 开始滑动：抓当前这一帧当封面（比首帧更像当前画面）
                            coverBmp = runCatching { tvRef[0]?.let { if (it.isAvailable) it.bitmap else null } }.getOrNull()
                            coverOn = true
                        } else if (coverOn) {
                            // 停止滑动：等视频出新帧（或最多 400ms）再撤封面
                            val seq0 = frameCount
                            var waited = 0
                            while (frameCount == seq0 && waited < 400) { kotlinx.coroutines.delay(16); waited += 16 }
                            kotlinx.coroutines.delay(30)
                            coverOn = false
                        }
                    }
                    HeroVideo(hbVid, Modifier.matchParentSize(), fitCover = true, keyVersion = hbv,
                        tvRef = tvRef, onFrame = { frameCount++ })
                    if (coverOn || !vidRun) {
                        val bmp = coverBmp ?: remember(hbv) { heroFirstFrame(hbVid, hbv) }
                        if (bmp != null) Image(bitmap = bmp.asImageBitmap(), contentDescription = null,
                            contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
                    }
                    Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.35f)))
                } else if (hbImg != null) {
                    Box(Modifier.matchParentSize().drawBehind {
                        val iw = hbImg.width; val ih = hbImg.height
                        val sc = maxOf(size.width / iw, size.height / ih)
                        val dw = iw * sc; val dh = ih * sc
                        drawImage(hbImg.asImageBitmap(), dstOffset = IntOffset(((size.width - dw) / 2).toInt(), ((size.height - dh) / 2).toInt()),
                            dstSize = IntSize(dw.toInt(), dh.toInt()))
                    })
                } else if (bgImg != null) {
                    Box(Modifier.matchParentSize().drawBehind {
                        val iw = bgImg.width; val ih = bgImg.height
                        val sc = maxOf(size.width / iw, size.height / ih)
                        val dw = iw * sc; val dh = ih * sc
                        drawImage(bgImg, dstOffset = IntOffset(((size.width - dw) / 2).toInt(), ((size.height - dh) / 2).toInt()),
                            dstSize = IntSize(dw.toInt(), dh.toInt()))
                    })
                } else {
                    Box(Modifier.matchParentSize().background(bg))
                }
            }
            Column(Modifier
                .then(if (mine) Modifier.border(
                    width = (1.5f + lvl * 5f).dp,
                    color = onPrimary.copy(alpha = 0.18f + 0.62f * lvl),
                    shape = RoundedCornerShape(16.dp)) else Modifier)
                .padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(CircleShape).background(if (mine) onPrimary.copy(alpha = 0.2f) else primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center) {
                    Icon(listOf(MiuixIcons.Mic, MiuixIcons.Tune, MiuixIcons.Music)[mode], null, tint = if (mine) onPrimary else primary)
                }
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text(when { mine -> tr("正在变声"); otherMode -> tr("另一模式运行中"); else -> tr("未运行") },
                        fontWeight = FontWeight.Bold, fontSize = 20.sp, color = fgt)
                    val target = vm.whitelist()
                    Text(if (st.speakerMode) tr("外放模式 · 扬声器播放，对方也会听到原声") else if (vm.scopeAuto()) tr("自动识别录音应用 · {0}", if (st.liveAec) tr("通话录音") else tr("原始麦克风")) else if (target.isEmpty()) tr("未选目标应用 · 仅本机试听") else tr("目标 {0} 个应用 · {1}", target.size, if (st.liveAec) tr("通话录音") else tr("原始麦克风")),
                        fontSize = 13.sp, color = fg2t)
                }
            }
            if (st.speakerMode && !st.liveOn && mode < 2) {
                Text(tr("普通模式（录播）：按住下方按钮录一句，松手自动转换并从扬声器播放；悬浮窗里也能按住录音。"),
                    fontSize = 12.sp, color = fg2t)
                TextButton(tr("授权 Shizuku（切换到实时变声）"), onClick = { vm.setNormalMode(false) }, modifier = Modifier.fillMaxWidth())
                return@Column
            }
            if (st.liveMsg.isNotEmpty() && (mine || !st.liveOn)) Text(st.liveMsg, fontSize = 12.sp, color = fg2t, maxLines = 2, overflow = TextOverflow.Ellipsis)
            // 「开始 / 停止」液态玻璃按钮：drawBackdrop 折射/模糊/高光；视频背景时清晰视频+放大+高光描边（外观页「开始按钮」）
            val glassShape = RoundedCornerShape(16.dp)
            val tint = (if (mine) onPrimary else primary).copy(alpha = StartBtnLook.alpha.floatValue)
            val canTap = !otherMode
            Box(
                Modifier.fillMaxWidth().height(48.dp).clip(glassShape)
                    .then(
                        if (hbVid == null && Build.VERSION.SDK_INT >= 33 && StartBtnLook.alpha.floatValue > 0.02f) {
                            // 液态玻璃（对齐底栏）：背景折射透镜 + 模糊 + 高光描边 + 可调不透明度着色
                            Modifier.drawBackdrop(
                                backdrop = heroBg,
                                shape = { glassShape },
                                effects = {
                                    vibrancy()
                                    blur(4.dp.toPx(), 4.dp.toPx())
                                    lens(
                                        refractionHeight = 24.dp.toPx(),
                                        refractionAmount = 24.dp.toPx(),
                                    )
                                },
                                highlight = { liquidHighlight.copy(alpha = 0.85f * StartBtnLook.alpha.floatValue) },
                                onDrawSurface = { drawRect(tint) },
                            )
                        } else if (hbVid == null) Modifier.background(tint)
                        else Modifier
                    )
                    .border(1.2.dp, Brush.linearGradient(listOf(
                        Color.White.copy(alpha = 0.85f * StartBtnLook.alpha.floatValue),
                        Color.White.copy(alpha = 0.22f * StartBtnLook.alpha.floatValue),
                        Color.White.copy(alpha = 0.65f * StartBtnLook.alpha.floatValue),
                    )), glassShape)
                    .clickable(enabled = canTap) { vm.toggleLive() },
                contentAlignment = Alignment.Center,
            ) {
                if (hbVid != null) {
                    // 不在按钮里再画一路视频/背景：按钮只做透明玻璃层，直接透出大卡片后面的背景视频
                    Box(Modifier.matchParentSize().background(tint))
                    // 液态玻璃高光：顶部镜面亮带 + 底部反光，中间保持透亮能看到后面的背景
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(
                        Color.White.copy(alpha = 0.35f * StartBtnLook.alpha.floatValue),
                        Color.White.copy(alpha = 0.05f * StartBtnLook.alpha.floatValue),
                        Color.Transparent,
                        Color.Transparent,
                        Color.White.copy(alpha = 0.10f * StartBtnLook.alpha.floatValue)
                    ))))
                } else {
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.12f * StartBtnLook.alpha.floatValue), Color.White.copy(alpha = 0f)))))
                }
                Text(if (mine) tr("停止") else tr("开始"), fontWeight = FontWeight.SemiBold,
                    color = (if (mine) primary else onPrimary).copy(alpha = (if (canTap) 1f else 0.5f) * StartTextLook.alpha.floatValue), fontSize = 16.sp)
            }
            }
        }
    }
 
    // 按住录制预览（松手回放，上滑取消）
    HoldToRecord(vm, st, enabled = mine)
}

@Composable
private fun HoldToRecord(vm: MainViewModel, st: UiState, enabled: Boolean) {
    val primary = MiuixTheme.colorScheme.primary
    var pressed by remember { mutableStateOf(false) }
    var cancel by remember { mutableStateOf(false) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val cancelPx = with(density) { 72.dp.toPx() }
    val scale by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.96f else 1f, label = "hold")
    val bgc by animateColorAsState(when { !enabled -> MiuixTheme.colorScheme.surfaceContainer; cancel -> androidx.compose.ui.graphics.Color(0xFFE5484D)
        pressed -> primary; else -> primary.copy(alpha = 0.12f) }, label = "holdc")
    val fgc = if (pressed || cancel) MiuixTheme.colorScheme.onPrimary else if (enabled) primary else Summary
    Box(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 12.dp).height(56.dp).graphicsLayer { scaleX = scale; scaleY = scale }
        .clip(androidx.compose.foundation.shape.RoundedCornerShape(28.dp)).background(bgc)
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown()
                pressed = true; cancel = false; vm.holdPreview(true)
                while (true) {
                    val ev = awaitPointerEvent()
                    val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                    cancel = (down.position.y - c.position.y) > cancelPx
                    if (!c.pressed) break
                    c.consume()
                }
                vm.holdPreview(false, cancel); pressed = false; cancel = false
            }
        }, contentAlignment = Alignment.Center) {
        Text(when { !enabled -> tr("开始变声后可按住录制预览"); cancel -> tr("松开取消"); pressed -> tr("录制中 {0}s · 松手回放，上滑取消", st.previewLeft)
            st.previewPhase == 2 -> tr("转换中…"); st.previewPhase == 3 -> tr("播放中 {0}s · 按住重录", st.previewLeft); else -> tr("按住 录制预览") },
            color = fgc, fontWeight = FontWeight.SemiBold)
    }
}

// ------------------------------------------------------------------ 卡片网格 / 列表

internal class Tile(val text: String, val sel: Boolean, val accent: Boolean = false, val sub: String? = null,
                    val onLong: (() -> Unit)? = null, val action: (@Composable () -> Unit)? = null, val onClick: () -> Unit)

/** 保存的卡片文本（am_adv_register_cache 里的 *\_card） */
@Composable
private fun savedCardText(): String {
    val ctx = LocalContext.current
    return remember {
        runCatching {
            val sp = ctx.getSharedPreferences("am_adv_register_cache", Context.MODE_PRIVATE)
            sp.all.entries.firstOrNull { it.key.endsWith("_card") }?.value as? String ?: ""
        }.getOrDefault("")
    }
}

/** 标题 + 网格/列表切换（全局记忆）；[tail] 非空时在标题旁边用灰色显示 */
@Composable
private fun SectionHead(title: String, vm: MainViewModel, st: UiState, tail: String? = null, extra: (@Composable () -> Unit)? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (tail.isNullOrEmpty()) {
            SmallTitle(title, Modifier.weight(1f))
        } else {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                SmallTitle(title, textColor = Summary)
                Text(tail, Modifier.padding(start = 2.dp), fontSize = 13.sp, color = Summary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        extra?.invoke()
        Text(if (st.gridLayout) tr("▦ 网格") else tr("☰ 列表"), Modifier.padding(end = 24.dp).clip(RoundedCornerShape(10.dp))
            .clickable { vm.setGridLayout(!st.gridLayout) }.padding(horizontal = 10.dp, vertical = 4.dp),
            fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
    }
}

@Composable
private fun TileCell(t: Tile, grid: Boolean, modifier: Modifier, tuned: Boolean = false, darkGlass: Boolean = false, darkCard: Boolean = false, gestures: Boolean = true) {
    val primary = MiuixTheme.colorScheme.primary
    val offBg = when {
        darkGlass -> Color.White.copy(alpha = 0.92f)
        darkCard -> Color(0xFF2C2C2E)
        else -> MiuixTheme.colorScheme.secondaryContainer
    }
    val bg by animateColorAsState(if (t.sel) primary else offBg, label = "tile")
    val bgc = if (tuned) bg.copy(alpha = if (darkGlass && !t.sel) 0.95f else PresetCardLook.alpha.floatValue) else bg
    val fg = when {
        t.sel -> MiuixTheme.colorScheme.onPrimary
        darkGlass -> Color.Black.copy(alpha = 0.87f)
        darkCard -> Color.White.copy(alpha = 0.87f)
        t.accent -> primary
        else -> MiuixTheme.colorScheme.onSecondaryContainer
    }
    val radius = if (tuned) PresetCardLook.radius.floatValue.dp else 16.dp
    val cardH = if (tuned) PresetCardLook.height.floatValue.dp else 64.dp
    val fs = if (tuned) PresetCardLook.fontSize.floatValue else 14f
    val tShape = RoundedCornerShape(radius)
    // 手势键固定 Unit + rememberUpdatedState：界面频繁重组（状态更新）时不会打断长按/点击
    val tapNow by androidx.compose.runtime.rememberUpdatedState(t.onClick)
    val longNow by androidx.compose.runtime.rememberUpdatedState(t.onLong)
    Box(modifier.clip(tShape).background(bgc)
        .then(if (tuned) Modifier.border(1.dp, Color.White.copy(alpha = 0.28f), tShape) else Modifier)
        .then(if (gestures) Modifier.pointerInput(Unit) { detectTapGestures(onTap = { tapNow() }, onLongPress = { longNow?.invoke() }) } else Modifier)) {
        if (grid) Column(Modifier.fillMaxWidth().defaultMinSize(minHeight = cardH).padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(t.text, fontSize = fs.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (t.sub != null) Text(t.sub, fontSize = (fs * 0.786f).sp, color = fg.copy(alpha = 0.7f), maxLines = 1)
            if (t.action != null) { Spacer(Modifier.height(4.dp)); t.action.invoke() }
        } else Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = if (tuned) cardH * 0.75f else 48.dp).padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(t.text, fontSize = (if (tuned) fs + 1f else 15f).sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (t.sub != null) Text(t.sub, fontSize = (if (tuned) fs * 0.857f else 12f).sp, color = fg.copy(alpha = 0.7f))
            }
            t.action?.invoke()
        }
    }
}

/** 默认多行多列卡片（3 列）；列表模式一行一个。[tuned]=true 用外观页的「场景预设卡片」样式（PresetCardLook） */
@Composable
private fun TileGroup(tiles: List<Tile>, grid: Boolean, cols: Int = 3, tuned: Boolean = false) {
    Column(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 4.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (grid) tiles.chunked(cols).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { t -> TileCell(t, true, Modifier.weight(1f), tuned) }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        } else tiles.forEach { t -> TileCell(t, false, Modifier.fillMaxWidth(), tuned) }
    }
}

// ------------------------------------------------------------------ 预设行（内置 + 自存 + 保存/导入）

@Composable
private fun PresetBar(vm: MainViewModel, st: UiState, mode: Int, builtins: List<String>, reorderMode: Boolean = false, onBuiltin: (Int) -> Unit) {
    val selected = if (mode == 2) st.fxCardPreset else st.fxPreset
    val mine = st.userPresets[mode].orEmpty()
    var saving by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf<com.taocrypt.micmask.UserPreset?>(null) }
    val groups = mine.filter { it.group.isNotBlank() }.groupBy { it.group }
    val ungrouped = mine.filter { it.group.isBlank() }
    val groupNames = buildList {
        // 稳定顺序：先按「新建分组」记下的顺序（st.userGroups），其余只在预设里出现的分组按名字排序，避免换预设顺序时左列跟着乱跳
        val rest = groups.keys.filter { it !in st.userGroups }.sorted()
        (st.userGroups + rest).distinct().forEach { add(it) }
        if (ungrouped.isNotEmpty()) add("__none__")
    }
    var selGroup by remember { mutableStateOf("") }
    var renameG by remember { mutableStateOf<String?>(null) }
    var delGroupAsk by remember { mutableStateOf<String?>(null) }
    var newGroupDlg by remember { mutableStateOf(false) }
    // 排序：记录每个预设卡片在屏幕上的位置；长按拖动时命中谁就跟谁交换，两张卡平滑滑到对方位置
    val tileBounds = remember { HashMap<String, androidx.compose.ui.geometry.Rect>() }
    var dragName by remember { mutableStateOf<String?>(null) }
    var dragVisual by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    androidx.compose.runtime.DisposableEffect(reorderMode) {
        presetReordering.value = reorderMode
        onDispose { if (reorderMode) presetReordering.value = false }
    }
    val reorderScope = rememberCoroutineScope()
    class TileShift {
        val x = androidx.compose.animation.core.Animatable(0f)
        val y = androidx.compose.animation.core.Animatable(0f)
    }
    val tileShifts = remember { HashMap<String, TileShift>() }
    fun shiftOf(name: String): TileShift = tileShifts.getOrPut(name) { TileShift() }
    fun settleAnim(sh: TileShift, dx: Float, dy: Float) {
        val spec = spring<Float>(dampingRatio = 0.62f, stiffness = 520f)
        reorderScope.launch { sh.x.snapTo(dx); sh.x.animateTo(0f, spec) }
        reorderScope.launch { sh.y.snapTo(dy); sh.y.animateTo(0f, spec) }
    }
    val colOrigin = remember { arrayOf(androidx.compose.ui.geometry.Offset.Zero) }
    fun Modifier.reorderHandle(t: Tile): Modifier =
        this.graphicsLayer {
                if (reorderMode) {
                    if (dragName == t.text) {
                        translationX = dragVisual.x; translationY = dragVisual.y
                        scaleX = 1.06f; scaleY = 1.06f; alpha = 0.9f
                    } else {
                        val sh = shiftOf(t.text)
                        translationX = sh.x.value; translationY = sh.y.value
                    }
                }
            }
    val curGroup = if (selGroup in groupNames) selGroup else (groupNames.firstOrNull() ?: "__none__")
    fun titleOf(g: String): String = when (g) { "__orig__" -> tr("效果"); "__none__" -> tr("未分组"); else -> g }
    fun tileOf(p: com.taocrypt.micmask.UserPreset) = Tile(p.name, selected == p.name, onLong = { menu = p }) { vm.applyUserPreset(p) }
    // 液态玻璃面板：半透明渐变 + 高光描边 + 柔和投影（亮/暗主题各自适配）
    val glassDark = MiuixTheme.colorScheme.background.luminance() < 0.5f
    val glassShape = RoundedCornerShape(24.dp)
    val glassBg = Brush.linearGradient(listOf(
        Color.White.copy(alpha = if (glassDark) 0.20f else 0.85f),
        Color.White.copy(alpha = if (glassDark) 0.06f else 0.55f),
        Color.White.copy(alpha = if (glassDark) 0.13f else 0.72f)))
    val glassEdge = Brush.linearGradient(listOf(
        Color.White.copy(alpha = if (glassDark) 0.80f else 1f),
        Color.White.copy(alpha = if (glassDark) 0.10f else 0.30f),
        Color.White.copy(alpha = if (glassDark) 0.45f else 0.90f)))
    // 场景预设背景（外观页选的图片/视频）
    val pctx = LocalContext.current
    val sbv = com.taocrypt.micmask.SceneBg.version.intValue
    val sbKind = remember(sbv) { com.taocrypt.micmask.SceneBg.kind(pctx) }
    val sbFile = remember(sbv) { com.taocrypt.micmask.SceneBg.file(pctx) }
    val sbImg = if (sbKind == 1) remember(sbv) { com.taocrypt.micmask.SceneBg.loadBitmap(pctx) } else null
    // 看背景整体偏暗还是偏亮：偏暗 → 文字用浅色（黑背景上也看得清）
    fun _lumDark(b: android.graphics.Bitmap?): Boolean = runCatching {
        if (b == null) glassDark else {
            val px = android.graphics.Bitmap.createScaledBitmap(b, 1, 1, true).getPixel(0, 0)
            (0.299f * android.graphics.Color.red(px) + 0.587f * android.graphics.Color.green(px) + 0.114f * android.graphics.Color.blue(px)) < 128f
        }
    }.getOrDefault(glassDark)
    val sceneDark = remember(sbv, sbKind) {
        when (sbKind) {
            1 -> _lumDark(sbImg)
            2 -> _lumDark(sbFile?.let { heroFirstFrame(it, sbv) })
            else -> false   // 默认纯白背景
        }
    }
    // 默认（没选图片/视频）= 纯白底；选了背景时罩层淡一点，能透出背景
    val panelScrim: Brush = if (sbKind == 0) androidx.compose.ui.graphics.SolidColor(if (glassDark) Color(0xFF1C1C1E) else Color.White) else Brush.linearGradient(listOf(
        Color.White.copy(alpha = if (sceneDark) 0.10f else 0.55f),
        Color.White.copy(alpha = if (sceneDark) 0.02f else 0.30f),
        Color.White.copy(alpha = if (sceneDark) 0.07f else 0.42f)))
    val panelEdge: Brush = if (sbKind == 0) Brush.linearGradient(if (glassDark) listOf(Color(0x33FFFFFF), Color(0x14FFFFFF), Color(0x22FFFFFF)) else listOf(Color(0x1F000000), Color(0x0D000000), Color(0x18000000))) else glassEdge
    val chipBgOff = when {
        sbKind == 0 -> if (glassDark) Color(0xFF2C2C2E) else Color(0xFFBDBDBD)   // 纯白底(浅色)/深灰底(深色)：未选中分组按钮
        sceneDark -> Color.White.copy(alpha = 0.92f)                  // 黑背景下：未选中的按钮白底
        else -> Color.White.copy(alpha = 0.78f)
    }
    val chipEdge = Color.White.copy(alpha = if (sceneDark) 0.55f else if (sbKind == 0 && glassDark) 0.22f else 0.95f)
    val chipTextOff = if (sbKind == 0 && glassDark) Color.White.copy(alpha = 0.87f) else Color.Black.copy(alpha = 0.87f)
    val btnTextColor = when {
        sceneDark -> Color.Black.copy(alpha = 0.87f)
        sbKind == 0 && glassDark -> Color.White.copy(alpha = 0.92f)
        MiuixTheme.colorScheme.primary.luminance() < 0.55f -> MiuixTheme.colorScheme.primary
        else -> Color.Black.copy(alpha = 0.87f)
    }
    Box(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 4.dp).shadow(12.dp, glassShape).clip(glassShape).border(1.dp, panelEdge, glassShape)) {
    if (sbKind == 1 && sbImg != null) {
        Image(bitmap = sbImg.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
    } else if (sbKind == 2 && sbFile != null) {
        HeroVideo(sbFile, Modifier.matchParentSize(), fitCover = true, keyVersion = sbv, followScroll = false)
    }
    Box(Modifier.matchParentSize().background(panelScrim))
    Column(Modifier.fillMaxWidth().padding(9.dp)) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // 左边：分组竖排（不折叠）；最上面固定「原声」（不是分组，点了直接切原声）
        Column(Modifier.width(102.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (builtins.isNotEmpty()) {
                val on = selected == builtins[0]
                val oshape = RoundedCornerShape(16.dp)
                Box(Modifier.fillMaxWidth().clip(oshape)
                    .background(if (on) MiuixTheme.colorScheme.primary else chipBgOff)
                    .border(1.dp, if (on) Color.White.copy(alpha = 0.55f) else chipEdge, oshape)
                    .pointerInput(Unit) { detectTapGestures(onTap = { onBuiltin(0) }) }
                    .padding(horizontal = 10.dp, vertical = 12.dp)) {
                    Text(tr(builtins[0]), fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (on) MiuixTheme.colorScheme.onPrimary else chipTextOff,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            groupNames.forEach { g ->
                val on = curGroup == g
                val shape = RoundedCornerShape(16.dp)
                Box(Modifier.fillMaxWidth().clip(shape)
                    .background(if (on) MiuixTheme.colorScheme.primary else chipBgOff)
                    .border(1.dp, if (on) Color.White.copy(alpha = 0.55f) else chipEdge, shape)
                    .pointerInput(g) { detectTapGestures(onTap = { selGroup = g }, onLongPress = { if (g != "__orig__") renameG = g }) }
                    .padding(horizontal = 10.dp, vertical = 12.dp)) {
                    Text(titleOf(g), fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (on) MiuixTheme.colorScheme.onPrimary else chipTextOff,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(2.dp))
            val bs = RoundedCornerShape(14.dp)
            Box(Modifier.fillMaxWidth().clip(bs).background(chipBgOff).border(1.dp, chipEdge, bs)
                .clickable { saving = true }.padding(horizontal = 10.dp, vertical = 9.dp)) {
                Text(tr("保存"), fontSize = 12.sp, color = btnTextColor, fontWeight = FontWeight.SemiBold)
            }
            Box(Modifier.fillMaxWidth().clip(bs).background(chipBgOff).border(1.dp, chipEdge, bs)
                .clickable { vm.importPresetFromClipboard() }.padding(horizontal = 10.dp, vertical = 9.dp)) {
                Text(tr("导入"), fontSize = 12.sp, color = btnTextColor, fontWeight = FontWeight.SemiBold)
            }
            Box(Modifier.fillMaxWidth().clip(bs).background(chipBgOff).border(1.dp, chipEdge, bs)
                .clickable { newGroupDlg = true }.padding(horizontal = 10.dp, vertical = 9.dp)) {
                Text(tr("新建分组"), fontSize = 12.sp, color = btnTextColor, fontWeight = FontWeight.SemiBold)
            }
        }
        // 右边：当前分组的预设
        val tiles: List<Tile> = when (curGroup) {
            "__none__" -> ungrouped.map { tileOf(it) }
            else -> groups[curGroup].orEmpty().map { tileOf(it) }
        }
        Column(Modifier.weight(1f)
            .onGloballyPositioned { colOrigin[0] = it.localToRoot(androidx.compose.ui.geometry.Offset.Zero) }
            .then(if (reorderMode) Modifier.pointerInput(Unit) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { off ->
                        val rp = colOrigin[0] + off
                        val hit = tileBounds.entries.firstOrNull { it.value.contains(rp) }
                            ?: tileBounds.entries.minByOrNull { (it.value.center - rp).getDistanceSquared() }
                        if (hit != null) {
                            dragName = hit.key
                            dragVisual = rp - hit.value.center
                            shiftOf(hit.key)
                        }
                    },
                    onDragEnd = {
                        val nm = dragName
                        if (nm != null) settleAnim(shiftOf(nm), dragVisual.x, dragVisual.y)
                        dragName = null; dragVisual = androidx.compose.ui.geometry.Offset.Zero
                    },
                    onDragCancel = {
                        val nm = dragName
                        if (nm != null) settleAnim(shiftOf(nm), dragVisual.x, dragVisual.y)
                        dragName = null; dragVisual = androidx.compose.ui.geometry.Offset.Zero
                    },
                    onDrag = { ch, amt ->
                        ch.consume()
                        val nm = dragName
                        if (nm != null) {
                            val rp = colOrigin[0] + ch.position   // 手指绝对位置：直接按它算位移，跟手
                            val c = tileBounds[nm]?.center
                            if (c != null) {
                                dragVisual = rp - c
                                val hit = tileBounds.entries.firstOrNull { it.key != nm && it.value.contains(rp) }
                                if (hit != null) {
                                    val cA = c; val cB = hit.value.center
                                    // 两张卡片从原位置滑到对方的新位置（带弹性回位）
                                    settleAnim(shiftOf(nm), cA.x - cB.x, cA.y - cB.y)
                                    settleAnim(shiftOf(hit.key), cB.x - cA.x, cB.y - cA.y)
                                    vm.swapUserPresets(2, nm, hit.key)
                                    tileBounds[nm] = hit.value      // 立即把拖动卡的新位置记成对方原位置，避免下一帧按旧位置算导致抖动
                                    dragVisual = rp - cB
                                }
                            }
                        }
                    })
            } else Modifier),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (st.gridLayout) {
                tiles.chunked(2).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { t -> Box(Modifier.weight(1f).onGloballyPositioned { tileBounds[t.text] = it.boundsInRoot() }) {
                            TileCell(t, true, Modifier.fillMaxWidth().reorderHandle(t), tuned = true, darkGlass = sceneDark, darkCard = sbKind == 0 && glassDark, gestures = !reorderMode)
                        } }
                        if (row.size < 2) Spacer(Modifier.weight(1f))
                    }
                }
            } else tiles.forEach { t -> Box(Modifier.fillMaxWidth().onGloballyPositioned { tileBounds[t.text] = it.boundsInRoot() }) {
                TileCell(t, false, Modifier.fillMaxWidth().reorderHandle(t), tuned = true, darkGlass = sceneDark, darkCard = sbKind == 0 && glassDark, gestures = !reorderMode)
            } }
        }
    }
    }
    }
    if (mine.isNotEmpty()) Text(if (reorderMode) tr("排序中：长按预设拖动位置，点右上角「完成」退出") else tr("长按预设可分享、改名、改分组、删除"), Modifier.padding(horizontal = 24.dp, vertical = 4.dp), fontSize = 11.sp, color = Summary)
    if (saving) {
        // 加载了 KX 效果时，预设名默认填 KX 的文件名（去掉扩展名）
        var text by remember { mutableStateOf(when {
            st.kxName.isNotBlank() -> st.kxName.substringBeforeLast('.')
            selected == "自定义" || selected in builtins -> ""
            else -> selected
        }) }
        // 默认选中当前正在看的分组（未分组/没有 → 留空）
        var gtext by remember { mutableStateOf(if (curGroup == "__none__") "" else curGroup) }
        WindowDialog(show = true, title = tr("保存为预设"), summary = if (mode == 1) tr("保存当前音调和音色参数") else tr("保存当前声卡参数：全部旋钮推子 + 当前 KX 效果 + 调音台（音量、发送、噪声门）"), onDismissRequest = { saving = false }) {
            Column {
                TextField(value = text, onValueChange = { text = it.take(24) }, label = tr("预设名称"), singleLine = true)
                if (groups.isEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    TextField(value = gtext, onValueChange = { gtext = it.take(24) }, label = tr("分组名字"), singleLine = true)
                    Text(tr("当前无分组，请输入分组名字即可保存"), Modifier.padding(top = 4.dp), fontSize = 12.sp, color = Summary)
                } else Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    groups.keys.forEach { gn ->
                        TextButton(gn, onClick = { gtext = gn }, colors = if (gtext == gn) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors())
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("取消"), onClick = { saving = false }, modifier = Modifier.weight(1f))
                    TextButton(tr("保存"), onClick = { vm.saveCurrentPreset(mode, text, gtext); saving = false }, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
    menu?.let { p ->
        var text by remember(p) { mutableStateOf(p.name) }
        WindowDialog(show = true, title = p.name, onDismissRequest = { menu = null }) {
            Column {
                TextField(value = text, onValueChange = { text = it.take(24) }, label = tr("名称"), singleLine = true)
                // 移动到别的分组：只列其他分组（不显示「未分组」），点一下立即移动并关闭
                val moveTargets = (groups.keys + st.userGroups).distinct().filter { it != p.group }
                Text(tr("移动到别的分组"), Modifier.padding(top = 10.dp), fontSize = 12.sp, color = Summary)
                if (moveTargets.isEmpty()) {
                    Text(tr("当前还没有多余分组"), Modifier.padding(top = 2.dp), fontSize = 12.sp, color = Summary)
                } else Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    moveTargets.forEach { tgt ->
                        TextButton(tgt, onClick = {
                            vm.updateUserPreset(mode, p.name, p.name, tgt); menu = null
                        })
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("复制到音效"), onClick = { vm.copyUserPresetTo(p, 0); menu = null }, modifier = Modifier.weight(1f))
                    TextButton(tr("复制到本地音频"), onClick = { vm.copyUserPresetTo(p, 1); menu = null }, modifier = Modifier.weight(1f))
                    TextButton(tr("复制到音乐"), onClick = { vm.copyUserPresetTo(p, 2); menu = null }, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("删除"), onClick = { vm.deleteUserPreset(mode, p.name); menu = null }, modifier = Modifier.weight(1f))
                    TextButton(tr("分享"), onClick = { vm.sharePreset(p); menu = null }, modifier = Modifier.weight(1f))
                    TextButton(tr("保存"), onClick = { vm.updateUserPreset(mode, p.name, text, p.group); menu = null }, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
    // 长按分组 → 分组改名 / 删除分组
    renameG?.let { g ->
        var text by remember(g) { mutableStateOf(if (g == "__none__") "" else g) }
        WindowDialog(show = true, title = if (g == "__none__") tr("未分组") else g, onDismissRequest = { renameG = null }) {
            Column {
                TextField(value = text, onValueChange = { text = it.take(24) }, label = tr("分组名"), singleLine = true)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("删除分组"), onClick = {
                        renameG = null
                        val cnt = if (g == "__none__") mine.count { it.group.isBlank() } else mine.count { it.group == g }
                        if (cnt > 0) delGroupAsk = g else {
                            vm.deleteUserGroup(mode, if (g == "__none__") "" else g)
                            if (selGroup == g) selGroup = ""
                        }
                    }, modifier = Modifier.weight(1f))
                    TextButton(tr("取消"), onClick = { renameG = null }, modifier = Modifier.weight(1f))
                    TextButton(tr("保存"), onClick = {
                        val nn = text.trim()
                        if (nn.isNotEmpty()) {
                            vm.renameUserGroup(mode, if (g == "__none__") "" else g, nn)
                            if (selGroup == g && g != "__none__") selGroup = nn
                        }
                        renameG = null
                    }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
    // 删除有内容的分组：先确认
    delGroupAsk?.let { g ->
        WindowDialog(show = true, title = tr("删除分组"), summary = tr("分组里仍有保存的效果，确定要删除吗"), onDismissRequest = { delGroupAsk = null }) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(tr("取消"), onClick = { delGroupAsk = null }, modifier = Modifier.weight(1f))
                TextButton(tr("确定"), onClick = {
                    vm.deleteUserGroup(mode, if (g == "__none__") "" else g)
                    if (selGroup == g) selGroup = ""
                    delGroupAsk = null
                }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
    // 新建分组弹窗
    if (newGroupDlg) {
        var text by remember { mutableStateOf("") }
        WindowDialog(show = true, title = tr("新建分组"), onDismissRequest = { newGroupDlg = false }) {
            Column {
                TextField(value = text, onValueChange = { text = it.take(24) }, label = tr("分组名"), singleLine = true)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("取消"), onClick = { newGroupDlg = false }, modifier = Modifier.weight(1f))
                    TextButton(tr("保存"), onClick = { vm.createUserGroup(text); newGroupDlg = false }, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
}

// ------------------------------------------------------------------ 变声（虚拟声卡）

private fun LazyListScope.voicePage(vm: MainViewModel, st: UiState, open: (String) -> Unit) {
    if (com.taocrypt.micmask.BeaconHub.banners.isNotEmpty()) item(key = "beacon_banners") { BeaconBanners() }
    // 推荐位 banner：复用横幅样式，排在公告横幅之后，标题前自动打「推广」
    item(key = "slot_banner") { BeaconSlotBanner(st.liveOn) }
    // 只保留虚拟声卡（AI 变声 / 普通变声与顶部三档切换已移除）
    soundCardPage(vm, st)
    item(key = "slot_home_bottom") { BeaconSlotCard("home_bottom", st.liveOn, Modifier.fillMaxWidth().padding(PagePad).padding(top = 12.dp)) }
}



// ------------------------------------------------------------------ 效果链参数（声卡页）

private class FxCtl(val label: String, val idx: Int, val min: Float, val max: Float, val unit: String = "") {
    fun norm(v: Float) = ((v - min) / (max - min)).coerceIn(0f, 1f)
    fun denorm(n: Float) = min + (max - min) * n
    fun show(v: Float): String = when (unit) {
        "dB" -> "${if (v > 0) "+" else ""}${v.roundToInt()}dB"
        "Hz" -> if (v <= 25f) tr("关") else "${v.roundToInt()}Hz"
        "ms" -> "${v.roundToInt()}ms"
        "gate" -> if (v <= -79f) tr("关") else "${v.roundToInt()}dB"
        else -> "${(norm(v) * 100).roundToInt()}"
    }
}

private val ctlReverb = FxCtl("混响", FxChain.P_REVERB, 0f, 1f)
private val ctlRoom = FxCtl("房间", FxChain.P_ROOM, 0f, 1f)
private val ctlEcho = FxCtl("回声", FxChain.P_ECHO, 0f, 1f)
private val ctlEchoMs = FxCtl("延时", FxChain.P_ECHO_MS, 60f, 600f, "ms")
private val ctlEchoFb = FxCtl("反馈", FxChain.P_ECHO_FB, 0f, 0.85f)
private val ctlChorus = FxCtl("合唱", FxChain.P_CHORUS, 0f, 1f)
private val ctlComp = FxCtl("压缩", FxChain.P_COMP, 0f, 1f)
private val ctlDrive = FxCtl("激励", FxChain.P_DRIVE, 0f, 1f)
private val ctlSub = FxCtl("低音炮", FxChain.P_DUCK, 0f, 1f)
private val ctlGate = FxCtl("噪声门", FxChain.P_GATE, -80f, -30f, "gate")
private val ctlLowCut = FxCtl("低切", FxChain.P_LOWCUT, 20f, 400f, "Hz")
private val ctlLow = FxCtl("低", FxChain.P_LOW, -12f, 12f, "dB")
private val ctlMid = FxCtl("中", FxChain.P_MID, -12f, 12f, "dB")
private val ctlHigh = FxCtl("高", FxChain.P_HIGH, -12f, 12f, "dB")
private val ctlOut = FxCtl("总输出", FxChain.P_OUT, -12f, 12f, "dB")
private val ctlPre = FxCtl("爆音", FxChain.P_PREAMP, 0f, 36f, "dB")
private val ctlCrush = FxCtl("全损", FxChain.P_CRUSH, 0f, 1f)

/** 场景预设「调整排序」模式中 → 临时禁用页面上下滚动，避免拖卡片时页面跟着滑 */
internal val presetReordering = androidx.compose.runtime.mutableStateOf(false)

// ------------------------------------------------------------------ 虚拟声卡

private fun LazyListScope.soundCardPage(vm: MainViewModel, st: UiState) {
    if (st.speakerMode && !st.liveOn) {
        item {
            Card(Modifier.fillMaxWidth().padding(PagePad).padding(top = 4.dp, bottom = 12.dp)) {
                Column(Modifier.padding(18.dp)) {
                    Text(tr("声卡需要 Shizuku"), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(tr("当前是外放模式：没有 Shizuku 授权时，变声和语音改为扬声器外放，声卡效果不可用。授权 Shizuku 后即可使用。"),
                        fontSize = 13.sp, color = Summary)
                    Spacer(Modifier.height(10.dp))
                    TextButton(tr("授权 Shizuku"), onClick = { vm.requestShizuku() }, modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
        return
    }
    item { HeroCard(vm, st, 2) }
    item { SoundCardRack(vm, st) }
}

@Composable
private fun KnobRow(vm: MainViewModel, st: UiState, ctls: List<FxCtl>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        ctls.forEach { c -> Knob(tr(c.label), c.norm(st.fxCard[c.idx]), size = if (ctls.size > 3) 56.dp else 64.dp, text = c.show(st.fxCard[c.idx]), reset = c.norm(FxChain.neutral()[c.idx])) { vm.setFx(2, c.idx, c.denorm(it)) } }
    }
}

@Composable
private fun SoundCardRack(vm: MainViewModel, st: UiState) {
    val card = savedCardText()
    var reorder by remember { mutableStateOf(false) }
    Column {
        SectionHead(tr("场景预设"), vm, st, card) {
            Text(if (reorder) tr("完成") else tr("调整排序"), Modifier.padding(end = 6.dp).clip(RoundedCornerShape(10.dp))
                .clickable { reorder = !reorder }.padding(horizontal = 8.dp, vertical = 4.dp),
                fontSize = 13.sp, color = MiuixTheme.colorScheme.primary,
                fontWeight = if (reorder) FontWeight.SemiBold else FontWeight.Normal)
        }
        PresetBar(vm, st, 2, cardPresets.map { it.first }, reorderMode = reorder) { i -> vm.applyFxPreset(2, cardPresets[i].first, cardPresets[i].second) }
        VstPluginSection(vm, st)
        SmallTitle(tr("空间"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                KnobRow(vm, st, listOf(ctlReverb, ctlRoom, ctlChorus))
                KnobRow(vm, st, listOf(ctlEcho, ctlEchoMs, ctlEchoFb))
            }
        }
        SmallTitle(tr("动态"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                KnobRow(vm, st, listOf(ctlComp, ctlDrive, ctlSub, ctlPre))
                KnobRow(vm, st, listOf(ctlGate, ctlLowCut, ctlCrush))
            }
        }
        SmallTitle(tr("均衡 / 总线"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                listOf(ctlLow, ctlMid, ctlHigh, ctlOut).forEach { c ->
                    Fader(tr(c.label), c.norm(st.fxCard[c.idx]), text = c.show(st.fxCard[c.idx]), reset = c.norm(FxChain.neutral()[c.idx])) { vm.setFx(2, c.idx, c.denorm(it)) }
                }
            }
        }
        Text(tr("双击旋钮或推子复位。耳返开关在设置里，外放会啸叫，请戴耳机。"), Modifier.padding(horizontal = 24.dp, vertical = 8.dp), fontSize = 12.sp, color = Summary)
        // 高级功能（折叠）：普通变声 · 半音（音调）
        val uiSp = LocalContext.current.getSharedPreferences("ui", 0)
        var advFold by remember { mutableStateOf(uiSp.getBoolean("fold_sc_adv", true)) }
        val semisTxt = (if (st.liveSemis > 0f) "+" else "") + "%.1f".format(st.liveSemis) + " 半音"
        FoldTitle("sc_adv", tr("高级"), if (advFold) semisTxt else "", advFold) { advFold = it }
        if (!advFold) Card(Modifier.fillMaxWidth().padding(PagePad)) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("半音（音调）"), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    Text(semisTxt, fontSize = 13.sp, color = Summary)
                }
                Slider(value = st.liveSemis, onValueChange = { vm.setLiveSemis((it * 2).roundToInt() / 2f) }, valueRange = -12f..12f)
                Text(tr("普通变声的半音/音调（+ 升调 / − 降调），叠在声卡效果前面；0 = 不变调。"), fontSize = 12.sp, color = Summary)
            }
        }
    }
}

// ------------------------------------------------------------------ VST 插件（虚拟声卡页）

@Composable
private fun VstPluginSection(vm: MainViewModel, st: UiState) {
    val ctx = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            vm.addVstPlugin(uri)
        }
    }
    var confirming by remember { mutableStateOf<String?>(null) }
    var mixerOpen by remember { mutableStateOf(false) }
    var graphOpen by remember { mutableStateOf(false) }
    // 「加载kx」：选 .kx 效果脚本 → 加载效果
    val kxPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            vm.loadKxFile(uri)
        }
    }
    SmallTitle(tr("VST 插件"))
    Card(Modifier.fillMaxWidth().padding(PagePad)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            // 当前生效的 kx 效果：当前：无 / 当前：xxx.kx
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("当前：") + (if (st.kxName.isNotEmpty()) st.kxName else tr("无")), Modifier.weight(1f),
                    fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                if (st.kxName.isNotEmpty()) Text(tr("解析"), Modifier.clip(RoundedCornerShape(10.dp)).clickable { vm.analyzeKx() }
                    .padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
                if (st.kxName.isNotEmpty()) Text(tr("连线"), Modifier.clip(RoundedCornerShape(10.dp)).clickable { graphOpen = true }
                    .padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
                if (st.kxName.isNotEmpty()) Text(tr("清除"), Modifier.clip(RoundedCornerShape(10.dp)).clickable { vm.clearKx() }
                    .padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 13.sp, color = Color(0xFFE5484D))
            }
            // 「添加 VST 插件」按钮：点一下打开文件选择器选 .da 微码插件
            Button(onClick = { picker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                Text(tr("添加 VST 插件"), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }
            Spacer(Modifier.height(10.dp))
            // 「加载kx效果」按钮（和「添加 VST 插件」同尺寸）：选 .kx 效果脚本
            Button(onClick = { kxPicker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                Text(tr("加载kx效果"), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }
            Spacer(Modifier.height(10.dp))
            if (st.vstPlugins.isEmpty()) {
                Text(tr("还没有添加插件"), fontSize = 13.sp, color = Summary, modifier = Modifier.padding(vertical = 6.dp))
            } else {
                st.vstPlugins.forEach { p ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            if (p.desc.isNotBlank()) Text(p.desc, fontSize = 11.sp, color = Summary, maxLines = 1)
                        }
                        if (p.id != com.taocrypt.micmask.VstStore.BUILTIN_KAISA) {
                            Text(tr("删除"), Modifier.clip(RoundedCornerShape(10.dp)).clickable { confirming = p.id }
                                .padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 13.sp, color = Color(0xFFE5484D))
                        } else {
                            Text(tr("调音台"), Modifier.clip(RoundedCornerShape(10.dp)).clickable { mixerOpen = true }
                                .padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
                        }
                        // 开关始终保持在最右边
                        top.yukonga.miuix.kmp.basic.Switch(checked = p.enabled, onCheckedChange = { vm.setVstEnabled(p.id, it) })
                    }

                    if (confirming == p.id) {
                        WindowDialog(show = true, title = tr("删除插件"), summary = tr("「{0}」会从插件列表移除。", p.name), onDismissRequest = { confirming = null }) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(tr("取消"), onClick = { confirming = null }, modifier = Modifier.weight(1f))
                                TextButton(tr("删除"), onClick = { vm.removeVstPlugin(p.id); confirming = null }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                            }
                        }
                    }
                }
            }
        }
    }
    if (mixerOpen) MixerDialog(vm, st) { mixerOpen = false }
    if (graphOpen) {
        val kxTxt = remember(graphOpen) { runCatching { java.io.File(ctx.filesDir, "kx_effect.kx").readText() }.getOrDefault("") }
        KxGraphDialog(st.kxName, kxTxt) { graphOpen = false }
    }
    st.kxReport?.let { rep -> KxReportDialog(rep, st.kxName) { vm.clearKxReport() } }
}

@Composable
private fun KxReportDialog(rep: com.taocrypt.micmask.inject.KxDsp.Report, kxName: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val name = kxName.ifEmpty { tr("（未命名）") }
    val ok = rep.unknown.isEmpty() && rep.passThrough.isEmpty()
    if (ok) {
        // 解析正常：弹一下「xxxx.xk 效果已生效」，几秒后自动消失
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(2500); onClose() }
        WindowDialog(show = true, title = tr("解析正常"), summary = name, onDismissRequest = onClose) {
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text(tr("{0} 效果已生效", name), fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.primary)
            }
        }
    } else {
        // 有未找到 / 未实现的插件：可关闭的真实弹窗 + 复制(发给开发者)
        val copyText = buildString {
            append(name).append("\n")
            rep.unknown.forEach { append(it).append(tr(" 未找到")).append("\n") }
            rep.passThrough.forEach { append(it).append(tr(" 未实现")).append("\n") }
            rep.daDriven.forEach { append(it).append(tr(" .da 执行")).append("\n") }
        }
        WindowDialog(show = true, title = name, summary = tr("解析异常：有未找到 / 未实现"), onDismissRequest = onClose) {
            Column(Modifier.fillMaxWidth()) {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    if (rep.unknown.isNotEmpty()) item {
                        Column(Modifier.padding(bottom = 6.dp)) {
                            rep.unknown.forEach { s -> Text(s + tr(" 未找到"), fontSize = 13.sp, color = Color(0xFFE5484D)) }
                        }
                    }
                    if (rep.passThrough.isNotEmpty()) item {
                        Column(Modifier.padding(bottom = 6.dp)) {
                            rep.passThrough.forEach { s -> Text(s + tr(" 未实现"), fontSize = 13.sp, color = Summary) }
                        }
                    }
                    if (rep.daDriven.isNotEmpty()) item {
                        Column(Modifier.padding(bottom = 6.dp)) {
                            rep.daDriven.forEach { s -> Text(s + tr(" .da 执行"), fontSize = 13.sp, color = Color(0xFF2F9E44)) }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("复制(发给开发者)"), onClick = {
                        runCatching {
                            val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("kx", copyText))
                        }
                        Toast.makeText(ctx, tr("已复制"), Toast.LENGTH_SHORT).show()
                    }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                    TextButton(tr("关闭"), onClick = onClose, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

// ------------------------------------------------------------------ 调音台（3552调音台2 / ProFx MX6 移植）

@Composable
private fun MxSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, text: String, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(text, fontSize = 12.sp, color = Summary)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}

@Composable
private fun MxSwitch(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = onChange)
    }
}

@Composable
private fun MixerContent(mx: com.taocrypt.micmask.inject.KxMixerParams, onSet: (com.taocrypt.micmask.inject.KxMixerParams) -> Unit, onReset: () -> Unit) {
    fun setVol(i: Int, v: Float) { val l = mx.chVol.toMutableList(); l[i] = v; onSet(mx.copy(chVol = l)) }
    fun setS1(v: Float) { val l = mx.send1.toMutableList(); l[0] = v; onSet(mx.copy(send1 = l)) }
    fun setS2(v: Float) { val l = mx.send2.toMutableList(); l[0] = v; onSet(mx.copy(send2 = l)) }
    fun setOn(i: Int, b: Boolean) { val l = mx.chOn.toMutableList(); l[i] = b; onSet(mx.copy(chOn = l)) }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
            item(key = "reset") {
                Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("调音台（全部音量默认 0）"), fontSize = 12.sp, color = Summary, modifier = Modifier.weight(1f))
                    Text(tr("恢复默认"), Modifier.clip(RoundedCornerShape(10.dp)).clickable { onReset() }
                        .padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
                }
            }
            item(key = "ch1") {
                Column {
                    Text(tr("通道 1（麦克风）"), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    MxSlider(tr("通道 1 音量"), mx.chVol[0], -50f..50f, "%.1f dB".format(mx.chVol[0])) { setVol(0, it) }
                    MxSlider(tr("通道 1 发送 1（Send 1）"), mx.send1[0], -50f..50f, if (mx.send1[0] <= -90f) tr("关") else "%.1f dB".format(mx.send1[0])) { setS1(it) }
                    MxSlider(tr("通道 1 发送 2（Send 2）"), mx.send2[0], -50f..50f, if (mx.send2[0] <= -90f) tr("关") else "%.1f dB".format(mx.send2[0])) { setS2(it) }
                    MxSwitch(tr("启用通道 1"), mx.chOn[0]) { setOn(0, it) }
                }
            }
            item(key = "main") {
                Column {
                    Text(tr("主控"), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    MxSlider(tr("主音量"), mx.mainVol, -50f..50f, "%.1f dB".format(mx.mainVol)) { onSet(mx.copy(mainVol = it)) }
                    MxSlider(tr("录音电平"), mx.recLevel, -50f..50f, "%.1f dB".format(mx.recLevel)) { onSet(mx.copy(recLevel = it)) }
                    MxSwitch(tr("推子前录音（Pre Fader）"), mx.preFaderRec) { onSet(mx.copy(preFaderRec = it)) }
                    MxSwitch(tr("主/录音互换（Swap Main/Record）"), mx.swapMainRec) { onSet(mx.copy(swapMainRec = it)) }
                }
            }
            item(key = "gate") {
                Column {
                    Text(tr("噪声门"), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    MxSwitch(tr("噪声门开关"), mx.gateOn) { onSet(mx.copy(gateOn = it)) }
                    MxSlider(tr("开启阈值"), mx.gateThr, -80f..-5f, "%.0f dB".format(mx.gateThr)) { onSet(mx.copy(gateThr = it)) }
                    MxSlider(tr("关闭差值"), mx.gateDelta, 0f..30f, "%.1f dB".format(mx.gateDelta)) { onSet(mx.copy(gateDelta = it)) }
                    MxSlider(tr("保持时间"), mx.gateHold, 0f..1f, "%.2f s".format(mx.gateHold)) { onSet(mx.copy(gateHold = it)) }
                    MxSlider(tr("起音时间（Attack）"), mx.gateAttack, 0.001f..0.2f, "%.3f s".format(mx.gateAttack)) { onSet(mx.copy(gateAttack = it)) }
                    MxSlider(tr("释放时间（Release）"), mx.gateRelease, 0.01f..1f, "%.2f s".format(mx.gateRelease)) { onSet(mx.copy(gateRelease = it)) }
                }
            }
            item(key = "ch26") {
                Text(tr("通道 2–6：没有信号源（改它们不影响声音）"), fontSize = 11.sp, color = Summary)
            }
        }
}

@Composable
private fun MixerDialog(vm: MainViewModel, st: UiState, onClose: () -> Unit) {
    WindowDialog(show = true, title = tr("调音台"),
        summary = tr("ProFx MX6 + NoiseGate · 3552调音台2 移植（只有 Ch1 接麦克风信号）"),
        onDismissRequest = onClose) {
        MixerContent(st.kxMixer, { vm.setKxMixer(it) }, { vm.resetKxMixer() })
    }
}

/** 音乐页的独立调音台（只作用于「指定应用送麦」抓到的音频） */
@Composable
private fun MusicMixerDialog(vm: MainViewModel, st: UiState, onClose: () -> Unit) {
    WindowDialog(show = true, title = tr("音乐调音台"),
        summary = tr("独立调音台（3552调音台2 移植）· 只作用于「指定应用送麦」抓到的音频，和虚拟声卡页的调音台互不影响"),
        onDismissRequest = onClose) {
        MixerContent(st.musicMixer, { vm.setMusicMixer(it) }, { vm.resetMusicMixer() })
    }
}

// ------------------------------------------------------------------ kx_drv 全部内容（ProFx 插件 + .da 寄存器）

@Composable
private fun KxDrvDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    val daFiles = remember { com.taocrypt.micmask.KxDrv.daFiles(ctx) }
    val rootFiles = remember { com.taocrypt.micmask.KxDrv.rootFiles(ctx) }
    var openDa by remember { mutableStateOf<String?>(null) }
    WindowDialog(show = true, title = tr("kx_drv 全部内容"),
        summary = tr("assets/kx_drv · 129 个文件 · ProFx {0} 个插件 · {1} 个 .da 寄存器表",
            com.taocrypt.micmask.KxDrv.PROFX.size, daFiles.size),
        onDismissRequest = onClose) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(tr("ProFx 插件"), tr(".da 寄存器"), tr("文件清单")).forEachIndexed { i, n ->
                    Text(n, Modifier.clip(RoundedCornerShape(10.dp)).clickable { tab = i }
                        .background(if (tab == i) MiuixTheme.colorScheme.primary else Color.Transparent)
                        .padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 12.sp,
                        color = if (tab == i) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.primary)
                }
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
                if (tab == 0) {
                    items(com.taocrypt.micmask.KxDrv.PROFX) { p ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                            Text(p.id + "  ·  " + p.title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(p.guid, fontSize = 10.sp, color = Summary)
                            Text(p.desc, fontSize = 11.sp, color = Summary)
                            p.params.forEach { s -> Text("· " + s, fontSize = 11.sp) }
                        }
                    }
                } else if (tab == 1) {
                    items(daFiles) { nm ->
                        Column(Modifier.fillMaxWidth().clickable { openDa = if (openDa == nm) null else nm }.padding(vertical = 4.dp)) {
                            Text(nm, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            if (openDa == nm) {
                                val regs = remember(nm) { com.taocrypt.micmask.KxDrv.daRegisters(com.taocrypt.micmask.KxDrv.daText(ctx, nm)) }
                                regs.forEach { r ->
                                    Text(r.kind + " " + r.name + (if (r.init.isNotEmpty()) " = " + r.init else "") + (if (r.note.isNotEmpty()) "  ; " + r.note else ""),
                                        fontSize = 11.sp, color = Summary)
                                }
                            }
                        }
                    }
                } else {
                    items(rootFiles) { f -> Text(f, fontSize = 12.sp, modifier = Modifier.padding(vertical = 2.dp)) }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ 语音包

/** 语音包页自己的「语音场景预设」：只存语音包页的设置（KX 脚本、送麦叠加KX、外放叠加KX、送麦时外放、音量、循环），
 *  和虚拟声卡页的「场景预设」分开，互不同步。 */
@Composable
private fun SfxPresetBar(vm: MainViewModel, st: UiState) {
    var saving by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf<com.taocrypt.micmask.SfxPreset?>(null) }
    val entries = buildList {
        st.sfxPresets.forEach { p ->
            if (p.name == "原声") add(Tile(p.name, st.sfxPresetCur == p.name) { vm.applySfxPreset(p) })
            else add(Tile(p.name, st.sfxPresetCur == p.name, onLong = { menu = p }) { vm.applySfxPreset(p) })
        }
        add(Tile(tr("保存"), false, accent = true) { saving = true })
    }
    TileGroup(entries, st.gridLayout, tuned = true)
    if (st.sfxPresets.isNotEmpty()) Text(tr("语音场景预设只属于语音包页（不跟虚拟声卡的场景预设同步）；长按可重命名、删除"), Modifier.padding(horizontal = 24.dp, vertical = 4.dp), fontSize = 11.sp, color = Summary)
    if (saving) {
        var text by remember { mutableStateOf("") }
        WindowDialog(show = true, title = tr("保存语音场景预设"), summary = tr("保存语音包页当前设置：KX 效果、音量、循环（送麦时外放 / 外放叠加 KX 开关单独记忆，不受预设影响）"), onDismissRequest = { saving = false }) {
            Column {
                TextField(value = text, onValueChange = { text = it.take(24) }, label = tr("预设名称"), singleLine = true)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("取消"), onClick = { saving = false }, modifier = Modifier.weight(1f))
                    TextButton(tr("保存"), onClick = { vm.saveSfxPreset(text); saving = false }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
    menu?.let { p ->
        var text by remember(p) { mutableStateOf(p.name) }
        WindowDialog(show = true, title = p.name, onDismissRequest = { menu = null }) {
            Column {
                TextField(value = text, onValueChange = { text = it.take(24) }, label = tr("名称"), singleLine = true)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("删除"), onClick = { vm.deleteSfxPreset(p.name); menu = null }, modifier = Modifier.weight(1f))
                    TextButton(tr("保存"), onClick = { vm.renameSfxPreset(p.name, text); menu = null }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
}

/** 语音包页顶部：「语音场景预设」+「加载kx效果」；预设与 KX 都是语音包页自己的一份（sfx_kx_effect.kx），不跟虚拟声卡页的「场景预设」同步 */
@Composable
private fun SfxKxSection(vm: MainViewModel, st: UiState) {
    val ctx = LocalContext.current
    val kxPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            vm.loadSfxKxFile(uri)
        }
    }
    Column {
        SectionHead(tr("语音场景预设"), vm, st, savedCardText())
        SfxPresetBar(vm, st)
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("当前：") + (if (st.sfxKxName.isNotEmpty()) st.sfxKxName else tr("无")), Modifier.weight(1f),
                        fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    if (st.sfxKxName.isNotEmpty()) Text(tr("解析"), Modifier.clip(RoundedCornerShape(10.dp)).clickable { vm.analyzeSfxKx() }
                        .padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
                    if (st.sfxKxName.isNotEmpty()) Text(tr("清除"), Modifier.clip(RoundedCornerShape(10.dp)).clickable { vm.clearSfxKx() }
                        .padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 13.sp, color = Color(0xFFE5484D))
                }
                Button(onClick = { kxPicker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("加载kx效果"), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                }
            }
        }
    }
    st.kxReport?.let { rep -> KxReportDialog(rep, st.sfxKxName) { vm.clearKxReport() } }
}

/** 音效包 / 本地音频 各自的「音效场景预设」：只存 KX（可加载 kx 效果），两个 tab 各一份互不相通 */
@Composable
private fun SfxFxPresetSection(vm: MainViewModel, st: UiState, local: Boolean) {
    val ctx = LocalContext.current
    val kxPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            if (local) vm.loadLocalKxFile(uri) else vm.loadSfxKxFile(uri)
        }
    }
    var saving by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf<com.taocrypt.micmask.SfxPreset?>(null) }
    val list = if (local) st.localFxPresets else st.sfxFxPresets
    val curName = if (local) st.localKxName else st.sfxKxName
    Column {
        SectionHead(if (local) tr("音频场景预设") else tr("音效场景预设"), vm, st)
        val entries = buildList {
            // 内置「原声」：无 KX 效果，不能删改
            add(Tile(tr("原声"), curName.isEmpty()) { if (local) vm.clearLocalKx() else vm.clearSfxKx() })
            list.forEach { p -> add(Tile(p.name, curName.isNotEmpty() && p.kxName == curName, onLong = { menu = p }) { vm.applySfxFxPreset(local, p) }) }
            add(Tile(tr("保存"), false, accent = true) { saving = true })
        }
        TileGroup(entries, st.gridLayout, tuned = true)
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("当前：") + (if (curName.isNotEmpty()) curName else tr("无")), Modifier.weight(1f),
                        fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    if (curName.isNotEmpty()) Text(tr("清除"), Modifier.clip(RoundedCornerShape(10.dp)).clickable {
                        if (local) vm.clearLocalKx() else vm.clearSfxKx()
                    }.padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 13.sp, color = Color(0xFFE5484D))
                }
                Button(onClick = { kxPicker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("加载kx效果"), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                }
            }
        }
    }
    if (saving) {
        var text by remember { mutableStateOf("") }
        WindowDialog(show = true, title = tr("保存音效场景预设"), onDismissRequest = { saving = false }) {
            Column {
                TextField(value = text, onValueChange = { text = it.take(24) }, label = tr("预设名称"), singleLine = true)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("取消"), onClick = { saving = false }, modifier = Modifier.weight(1f))
                    TextButton(tr("保存"), onClick = { vm.saveSfxFxPreset(local, text); saving = false }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
    menu?.let { p ->
        var text by remember(p) { mutableStateOf(p.name) }
        WindowDialog(show = true, title = p.name, onDismissRequest = { menu = null }) {
            Column {
                TextField(value = text, onValueChange = { text = it.take(24) }, label = tr("名称"), singleLine = true)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("删除"), onClick = { vm.deleteSfxFxPreset(local, p.name); menu = null }, modifier = Modifier.weight(1f))
                    TextButton(tr("保存"), onClick = { vm.renameSfxFxPreset(local, p.name, text); menu = null }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
}

/** 音乐页的调音台入口：独立于虚拟声卡页的调音台（只作用于「指定应用送麦」抓到的音频） */
@Composable
private fun MusicMixerSection(vm: MainViewModel, st: UiState) {
    var open by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().padding(PagePad)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(tr("音乐调音台"), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            Text(tr("独立调音台（3552调音台2 移植）· 只作用于「指定应用送麦」抓到的音频，和虚拟声卡页的调音台互不影响"), fontSize = 12.sp, color = Summary)
            Spacer(Modifier.height(8.dp))
            Button(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
                Text(tr("打开调音台"), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }
        }
    }
    if (open) MusicMixerDialog(vm, st) { open = false }
}

/** 应用搜索：按应用名模糊匹配（不分大小写包含 + 子序列，如 "qqyy"→QQ音乐），空格分词每个词都要命中；包名作次要匹配 */
private fun filterAppsByQuery(list: List<Triple<String, String, Int>>, q: String): List<Triple<String, String, Int>> {
    val s = q.trim().lowercase()
    if (s.isEmpty()) return list
    val words = s.split(Regex("\\s+")).filter { it.isNotEmpty() }
    fun subseq(t: String, w: String): Boolean {
        var i = 0
        for (c in t) { if (i < w.length && c == w[i]) { i++; if (i == w.length) return true } }
        return i == w.length
    }
    fun one(w: String, label: String, pkg: String): Boolean {
        val t = label.lowercase()
        if (t.contains(w) || subseq(t, w)) return true
        return pkg.lowercase().contains(w)
    }
    return list.filter { (pkg, label, _) -> words.all { one(it, label, pkg) } }
}

/** 指定应用送麦：按 UID 抓所选应用的播放输出，送进麦克风 + 按外放音量放出，两个音量各一条滑块 */
@Composable
private fun AppCapSection(vm: MainViewModel, st: UiState) {
    val ctx = LocalContext.current
    var picking by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().padding(PagePad).padding(top = 4.dp, bottom = 8.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("指定应用送麦"), Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                top.yukonga.miuix.kmp.basic.Switch(checked = st.appCapOn, onCheckedChange = { vm.setAppCapOn(it) })
            }
            Text(if (st.appCapPkg.isEmpty()) tr("还没选应用：点下面选一个正在放歌的 App（如汽水音乐）")
                 else tr("应用：{0}（{1}）", st.appCapLabel, st.appCapPkg), fontSize = 13.sp, color = Summary)
            TextButton(tr("选择应用"), onClick = { picking = true }, modifier = Modifier.fillMaxWidth())
            Row { Text(tr("送麦音量"), Modifier.weight(1f), fontSize = 14.sp); Text("${(st.appCapSend * 100).roundToInt()}%", fontSize = 13.sp, color = Summary) }
            Slider(value = st.appCapSend, onValueChange = { vm.setAppCapSend((it * 20).roundToInt() / 20f) }, valueRange = 0f..8f)
            Row { Text(tr("外放音量"), Modifier.weight(1f), fontSize = 14.sp); Text("${(st.appCapMon * 100).roundToInt()}%", fontSize = 13.sp, color = Summary) }
            Slider(value = st.appCapMon, onValueChange = { vm.setAppCapMon((it * 20).roundToInt() / 20f) }, valueRange = 0f..8f)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("外放不添加 KX 效果"), Modifier.weight(1f), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.Switch(checked = st.appCapMonNoKx, onCheckedChange = { vm.setAppCapMonNoKx(it) })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("其他应用录音时自动恢复音乐"), Modifier.weight(1f), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.Switch(checked = st.appCapAutoResume, onCheckedChange = { vm.setAppCapAutoResume(it) })
            }
            // 自动闪避：检测到人声就把音乐压低，停止说话自动升回
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("自动闪避（说话时音乐自动压低）"), Modifier.weight(1f), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.Switch(checked = st.duckOn, onCheckedChange = { vm.setDuck(it) })
            }
            if (st.duckOn) {
                Row(Modifier.fillMaxWidth()) { Text(tr("闪避强度"), fontSize = 13.sp, modifier = Modifier.weight(1f)); Text("${(st.duckStrength * 100).roundToInt()}%", fontSize = 13.sp, color = Summary) }
                Slider(value = st.duckStrength, onValueChange = { vm.setDuck(true, (it * 20).roundToInt() / 20f) }, valueRange = 0f..1f)
            }
            // 低延迟模式（参照声桥）：提高音频线程优先级 + 缩小采集/注入缓冲
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("低延迟模式"), fontSize = 14.sp)
                    Text(tr("实验性：提高音频线程优先级 + 缩小采集/注入缓冲，可能增加耗电或偶发欠载，不稳可关"), fontSize = 11.sp, color = Summary)
                }
                top.yukonga.miuix.kmp.basic.Switch(checked = st.lowLat, onCheckedChange = { vm.setLowLatency(it) })
            }
        }
    }
    if (picking) {
        var apps by remember { mutableStateOf<List<Triple<String, String, Int>>?>(null) }
        LaunchedEffect(Unit) {
            apps = withContext(Dispatchers.IO) {
                runCatching {
                    val pm = ctx.packageManager
                    val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    pm.queryIntentActivities(i, 0).mapNotNull { it.activityInfo?.applicationInfo }
                        .distinctBy { it.packageName }
                        .map { Triple(it.packageName, it.loadLabel(pm).toString(), it.uid) }
                        .sortedBy { it.second.lowercase() }
                }.getOrDefault(emptyList())
            }
        }
        WindowDialog(show = true, title = tr("选择要送麦的应用"), onDismissRequest = { picking = false }) {
            Column {
                var q by remember { mutableStateOf("") }
                TextField(value = q, onValueChange = { q = it.take(30) }, label = tr("搜索应用名"), singleLine = true)
                Spacer(Modifier.height(8.dp))
                val list = apps
                val hits = if (list == null) null else filterAppsByQuery(list, q)
                if (hits == null) Text(tr("正在读取应用列表…"), fontSize = 14.sp)
                else if (hits.isEmpty()) Text(tr("没找到「{0}」", q.trim()), fontSize = 14.sp, color = Summary, modifier = Modifier.padding(vertical = 16.dp))
                else LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(hits, key = { it.first }) { a ->
                        Row(Modifier.fillMaxWidth().clickable { vm.setAppCapPkg(a.first, a.second); picking = false }
                            .padding(vertical = 10.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(a.second, fontSize = 15.sp, fontWeight = if (a.first == st.appCapPkg) FontWeight.SemiBold else FontWeight.Normal)
                                Text(a.first, fontSize = 11.sp, color = Summary)
                            }
                            if (a.first == st.appCapPkg) Text(tr("已选"), fontSize = 12.sp, color = MiuixTheme.colorScheme.primary)
                        }
                    }
                }
                TextButton(tr("关闭"), onClick = { picking = false }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
    }
}

private fun LazyListScope.soundBoardPage(vm: MainViewModel, st: UiState, open: (String) -> Unit) {
    item(key = "sfx_tabs") { SfxTabs(vm, st) }
    if (st.sfxTab == 2) {
        // 「音乐」分页：指定应用送麦 + 语音场景预设（含加载kx效果）+ 调音台
        item(key = "sfx_appcap") { AppCapSection(vm, st) }
        item(key = "sfx_kx") { SfxKxSection(vm, st) }
        item(key = "sfx_mixer") { MusicMixerSection(vm, st) }
        return
    }
    item(key = "sfx_head") { SfxHeader(vm, st, open) }
    val fx = st.sfxTab == 0
    item(key = "sfx_fxpreset_$fx") { SfxFxPresetSection(vm, st, local = !fx) }
    val mine = st.sounds.filter { com.taocrypt.micmask.SoundBoard.isFx(it) == fx }
    item(key = "sfx_title_$fx") { SectionHead(if (fx) tr("音效包") else tr("本地音频"), vm, st) }
    st.sfxSel?.let { sel -> item(key = "sfx_selbar") { SfxSelBar(vm, st, sel, mine) } }
    if (mine.isEmpty()) item(key = "sfx_empty") {
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            Text(if (fx) tr("音效包是空的。添加 mp3 音效、导入 .mim3 音效包，或从下方仓库下载。") else tr("还没有本地音频。导入手机里的音乐或录音。"), Modifier.padding(16.dp), color = Summary)
        }
    }
    mine.groupBy { it.pack }.forEach { (pack, list) ->
        if (fx) item(key = "sfx_pack_$pack") {
            val info = remember(pack, list.size) { vm.packInfo(pack) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 二级标题：分组名用正文色加粗小字 + 左侧色条 + 数量，和上面的「音效包」大标题区分
                Row(Modifier.weight(1f).padding(start = 28.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(width = 3.dp, height = 14.dp).clip(RoundedCornerShape(2.dp)).background(MiuixTheme.colorScheme.primary))
                    Text((if (pack == com.taocrypt.micmask.SoundBoard.PACK_FX) tr("预设音效") else pack), Modifier.padding(start = 8.dp),
                        fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = MiuixTheme.colorScheme.onBackground)
                    Text(tr(" {0} 个", list.size) + (info?.author?.takeIf { it.isNotBlank() }?.let { " · by $it" } ?: ""), fontSize = 12.sp, color = Summary, maxLines = 1)
                }
                var askDel by remember(pack) { mutableStateOf(false) }
                // 预设音效分组：只有用户自己加进来的才可删，全是预设时不显示「删除」
                val delCount = list.count { !com.taocrypt.micmask.SoundBoard.isPreset(it) }
                if (delCount > 0) Text(tr("删除"), Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = st.sfxBusy.isEmpty()) { askDel = true }
                    .padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 13.sp, color = Color(0xFFE5484D))
                if (askDel) WindowDialog(show = true, title = tr("删除分组"), summary = tr("「{0}」里的 {1} 个音效会全部删除，不能恢复。", if (pack == com.taocrypt.micmask.SoundBoard.PACK_FX) tr("预设音效") else pack, delCount) + if (delCount < list.size) tr("预设音效保留。") else "",
                    onDismissRequest = { askDel = false }) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(tr("取消"), onClick = { askDel = false }, modifier = Modifier.weight(1f))
                        TextButton(tr("删除"), onClick = { vm.deleteGroup(pack); askDel = false }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                    }
                }
                // round5：分组改名（预设音效分组不能改）
                var askRen by remember(pack) { mutableStateOf(false) }
                if (pack != com.taocrypt.micmask.SoundBoard.PACK_FX) Text(tr("改名"), Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = st.sfxBusy.isEmpty()) { askRen = true }
                    .padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
                if (askRen) {
                    var nn by remember(pack) { mutableStateOf(pack) }
                    WindowDialog(show = true, title = tr("分组改名"), summary = tr("改名后音效、悬浮窗开关和导出的音效包都用新名字。"), onDismissRequest = { askRen = false }) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            TextField(value = nn, onValueChange = { nn = it.take(40) }, label = tr("新分组名"), singleLine = true)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(tr("取消"), onClick = { askRen = false }, modifier = Modifier.weight(1f))
                                TextButton(tr("保存"), onClick = { if (vm.renameGroup(pack, nn)) askRen = false }, enabled = nn.isNotBlank(),
                                    modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                            }
                        }
                    }
                }
                Text(tr("导出"), Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = st.sfxBusy.isEmpty()) { vm.exportGroup(pack) }
                    .padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
                // 开关：关闭后不在悬浮窗显示（App 内照常可播）
                top.yukonga.miuix.kmp.basic.Switch(checked = pack !in st.packsOff, onCheckedChange = { vm.togglePack(pack, it) },
                    modifier = Modifier.padding(start = 4.dp, end = 24.dp))
            }
            if (pack in st.packsOff) Text(tr("已关闭，不在悬浮窗显示"), Modifier.padding(horizontal = 28.dp).padding(bottom = 4.dp), fontSize = 12.sp, color = Summary)
            info?.description?.takeIf { it.isNotBlank() }?.let { Text(it, Modifier.padding(horizontal = 28.dp).padding(bottom = 4.dp), fontSize = 12.sp, color = Summary) }
        }
        item(key = "sfx_grid_${pack}_${st.gridLayout}") { SoundTiles(vm, st, list) }
    }
}

@Composable
private fun SfxTabs(vm: MainViewModel, st: UiState) {
    val primary = MiuixTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().padding(PagePad).padding(top = 4.dp, bottom = 4.dp)
        .clip(RoundedCornerShape(16.dp)).background(MiuixTheme.colorScheme.secondaryContainer).padding(4.dp)) {
        listOf(tr("音效包"), tr("本地音频"), tr("音乐")).forEachIndexed { i, n ->
            val sel = st.sfxTab == i
            val bg by animateColorAsState(if (sel) primary else Color.Transparent, tween(260), label = "sfxseg$i")
            Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(bg).clickable { vm.setSfxTab(i) }.padding(vertical = 10.dp),
                contentAlignment = Alignment.Center) {
                Text(n, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                    color = if (sel) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}

@Composable
private fun SfxHeader(vm: MainViewModel, st: UiState, open: (String) -> Unit) {
    LaunchedEffect(Unit) { vm.refreshSounds(); if (st.repoSounds.isEmpty() && st.repoUrl.isNotBlank() && !st.repoLoading) vm.refreshRepo() }
    val fxPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) vm.importSounds(uris, fx = true) }
    val localPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) vm.importSounds(uris, fx = false) }
    var pendingAdd by remember { mutableStateOf<List<android.net.Uri>>(emptyList()) }
    val addPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) pendingAdd = uris }
    if (pendingAdd.isNotEmpty()) {
        val groups = remember { vm.fxGroups() }
        var g by remember { mutableStateOf(groups.firstOrNull { it != com.taocrypt.micmask.SoundBoard.PACK_FX } ?: tr("我的音效")) }
        WindowDialog(show = true, title = tr("添加 {0} 个音效到分组", pendingAdd.size), onDismissRequest = { pendingAdd = emptyList() }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (groups.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    groups.forEach { x ->
                        val label = if (x == com.taocrypt.micmask.SoundBoard.PACK_FX) tr("预设音效") else x
                        TextButton(label, onClick = { g = x }, colors = if (g == x) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors())
                    }
                }
                TextField(value = if (g == com.taocrypt.micmask.SoundBoard.PACK_FX) tr("预设音效") else g,
                    onValueChange = { g = it.take(40) }, label = tr("分组名（填新名字即新建分组）"), singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("取消"), onClick = { pendingAdd = emptyList() }, modifier = Modifier.weight(1f))
                    TextButton(tr("添加"), onClick = {
                        val target = if (g == tr("预设音效")) com.taocrypt.micmask.SoundBoard.PACK_FX else g
                        vm.importToGroup(pendingAdd, target); pendingAdd = emptyList()
                    }, enabled = g.isNotBlank(), modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
    val fx = st.sfxTab == 0
    Card(Modifier.fillMaxWidth().padding(PagePad).padding(top = 4.dp, bottom = 8.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val sending = st.sounds.firstOrNull { it.id == st.sfxPlaying }
            Text(when {
                sending != null -> tr("正在送进麦克风：{0}", sending.name)
                st.sfxPreview != null -> tr("试听中（扬声器）：{0}", st.sounds.firstOrNull { it.id == st.sfxPreview }?.name.orEmpty())
                else -> tr("点卡片试听（扬声器），点「送麦」播给对方")
            }, fontWeight = FontWeight.SemiBold)
            Text(tr("送麦会叠加在变声之后，没在变声时自动用声卡模式打开麦克风通道。悬浮窗里点素材也是送麦。"), fontSize = 12.sp, color = Summary)
            val vol = if (fx) st.sfxGain else st.localGain
            Row { Text(tr("音量"), Modifier.weight(1f), fontSize = 14.sp); Text("${(vol * 100).roundToInt()}%", fontSize = 13.sp, color = Summary) }
            Slider(value = vol, onValueChange = { v0 -> val vv = (v0 * 20).roundToInt() / 20f; if (fx) vm.setSfxGain(vv) else vm.setLocalGain(vv) }, valueRange = 0f..8f)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("送麦时循环"), Modifier.weight(1f), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.Switch(checked = st.sfxLoop, onCheckedChange = { vm.setSfxLoop(it) })
            }
            // 送音时同时外放（音效包、本地音频各自一个开关）
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("送麦时外放"), Modifier.weight(1f), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.Switch(checked = if (fx) st.sfxMonFx else st.sfxMonLocal, onCheckedChange = { vm.setSfxMonitor(fx, it) })
            }
            // 外放素材叠加 KX 效果
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("外放叠加 KX 效果"), Modifier.weight(1f), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.Switch(checked = st.sfxMonKx, onCheckedChange = { vm.setSfxMonKx(it) })
            }
            Text(tr("送给对方的同时在本机播放（扬声器或当前耳机），音量跟随媒体音量。外放可能被麦克风收进去，建议戴耳机。"), fontSize = 12.sp, color = Summary)
            if (fx) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(tr("制作音效包"), onClick = { open("mim3") }, enabled = st.sfxBusy.isEmpty(), modifier = Modifier.weight(1f))
                TextButton(if (st.sfxBusy.isNotEmpty()) st.sfxBusy else tr("导入音效包"), onClick = { fxPicker.launch(arrayOf("*/*")) },
                    enabled = st.sfxBusy.isEmpty(), modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (fx) TextButton(tr("添加音效"), onClick = { addPicker.launch(arrayOf("audio/*")) }, enabled = st.sfxBusy.isEmpty(), modifier = Modifier.weight(1f))
                else TextButton(if (st.sfxBusy.isNotEmpty()) st.sfxBusy else tr("导入本地音频"), onClick = { localPicker.launch(arrayOf("audio/*")) },
                    enabled = st.sfxBusy.isEmpty(), modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                TextButton(tr("全部停止"), onClick = { vm.stopPreview(); vm.stopSound() }, enabled = st.sfxPlaying != null || st.sfxPreview != null, modifier = Modifier.weight(1f))
            }
            // P3：悬浮窗快捷录音，录完作为导入文件处理（音效包 → 「快捷录音」分组；本地音频 → 导入本地音频）
            QuickRecButton(vm, if (fx) com.taocrypt.micmask.QuickRec.TARGET_SFX else com.taocrypt.micmask.QuickRec.TARGET_LOCAL, Modifier.fillMaxWidth(),
                enabled = st.sfxBusy.isEmpty(), live = st.liveOn)
            Text(if (fx) tr("音效包为 .mim3 文件：「制作音效包」把手机里的音频打包成 .mim3，「导入音效包」导入别人分享的 .mim3；「添加音效」支持 mp3 等常见音频，可自选分组；每个分组标题右侧「导出」可打包分享。")
                else tr("支持 mp3、m4a、wav、ogg、flac 等常见音频。"), fontSize = 12.sp, color = Summary)
        }
    }
}

/** 多选操作条：已选数 / 全选 / 重命名（选 1 个时）/ 删除 / 完成 */
@Composable
private fun SfxSelBar(vm: MainViewModel, st: UiState, sel: Set<String>, all: List<com.taocrypt.micmask.SoundBoard.Sound>) {
    var ask by remember { mutableStateOf(false) }
    var move by remember { mutableStateOf(false) }
    if (move) {
        val groups = remember { vm.fxGroups() }
        var g by remember { mutableStateOf("") }
        WindowDialog(show = true, title = tr("移动 {0} 个音效到分组", sel.size), summary = tr("目标分组里有同名音效时自动加序号；预设音效不移动。"), onDismissRequest = { move = false }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (groups.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    groups.forEach { x ->
                        val label = if (x == com.taocrypt.micmask.SoundBoard.PACK_FX) tr("预设音效") else x
                        TextButton(label, onClick = { g = label }, colors = if (g == label) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors())
                    }
                }
                TextField(value = g, onValueChange = { g = it.take(40) }, label = tr("分组名（填新名字即新建分组）"), singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("取消"), onClick = { move = false }, modifier = Modifier.weight(1f))
                    TextButton(tr("移动"), onClick = { vm.moveSelectedTo(g); move = false }, enabled = g.isNotBlank(), modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
    val ids = all.filterNot { com.taocrypt.micmask.SoundBoard.isPreset(it) }.map { it.id }.toSet()
    Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 8.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("已选 {0} 个", sel.size), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(if (sel.containsAll(ids) && ids.isNotEmpty()) tr("全不选") else tr("全选"),
                    onClick = { vm.sfxSelSet(if (sel.containsAll(ids)) emptySet() else ids) }, modifier = Modifier.weight(1f))
                TextButton(tr("重命名"), enabled = sel.size == 1, onClick = { vm.sfxRename(sel.first()) }, modifier = Modifier.weight(1f))
            }
            // round5：移动到其他分组（只在音效包页；本地音频不分组）
            if (st.sfxTab == 0) TextButton(tr("移动到分组"), enabled = sel.isNotEmpty(), onClick = { move = true }, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(tr("完成"), onClick = { vm.sfxSelEnd() }, modifier = Modifier.weight(1f))
                TextButton(tr("删除 {0}", sel.size), enabled = sel.isNotEmpty(), onClick = { ask = true }, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
    if (ask) WindowDialog(show = true, title = tr("删除 {0} 个音效", sel.size), summary = tr("删除后不能恢复。"), onDismissRequest = { ask = false }) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(tr("取消"), onClick = { ask = false }, modifier = Modifier.weight(1f))
            TextButton(tr("删除"), onClick = { vm.deleteSelectedSounds(); ask = false }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
        }
    }
}

@Composable
private fun SoundTiles(vm: MainViewModel, st: UiState, list: List<com.taocrypt.micmask.SoundBoard.Sound>) {
    var edit by remember { mutableStateOf<com.taocrypt.micmask.SoundBoard.Sound?>(null) }
    val primary = MiuixTheme.colorScheme.primary
    val sel = st.sfxSel
    val tiles = list.map { s ->
        val d = s.durMs / 1000
        val prev = st.sfxPreview == s.id
        val send = st.sfxPlaying == s.id
        if (sel != null) {
            val on = s.id in sel
            Tile((if (on) "✓ " else "") + s.name, on, sub = "%d:%02d".format(d / 60, d % 60), onLong = { vm.sfxSelToggle(s.id) }) { vm.sfxSelToggle(s.id) }
        } else
        Tile((if (prev) "▶ " else "") + s.name, prev, sub = if (send) tr("送麦中") else "%d:%02d".format(d / 60, d % 60), onLong = { vm.sfxSelStart(s.id) },
            action = {
                Text(if (send) tr("■ 停止") else tr("送麦"), Modifier.clip(RoundedCornerShape(10.dp))
                    .background(if (send) Color(0xFFE5484D) else primary.copy(alpha = 0.15f))
                    .clickable { vm.playSound(s.id) }.padding(horizontal = 10.dp, vertical = 4.dp),
                    fontSize = 12.sp, color = if (send) Color.White else if (prev) MiuixTheme.colorScheme.onPrimary else primary)
            }) { vm.previewSound(s.id) }
    }
    TileGroup(tiles, st.gridLayout)
    if (sel == null && (st.gridLayout || list.isNotEmpty())) Text(tr("长按进入多选（删除、重命名、移动到分组）"), Modifier.padding(horizontal = 24.dp), fontSize = 11.sp, color = Summary)
    LaunchedEffect(st.sfxRename) { st.sfxRename?.let { id -> list.firstOrNull { it.id == id }?.let { edit = it; vm.sfxRenameDone() } } }
    edit?.let { s ->
        var text by remember(s.id) { mutableStateOf(s.name) }
        WindowDialog(show = true, title = tr("编辑素材"), onDismissRequest = { edit = null }) {
            Column {
                TextField(value = text, onValueChange = { text = it.take(40) }, label = tr("名称"), singleLine = true)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("取消"), onClick = { edit = null }, modifier = Modifier.weight(1f))
                    TextButton(tr("保存"), onClick = { vm.renameSound(s, text); edit = null }, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
}

// ------------------------------------------------------------------ 设置

/** 悬浮窗外观：悬浮球大小/透明度、控制窗大小/透明度（悬浮窗监听配置变化即时重建） */
@Composable
private fun FloatLookSettings() {
    val ctx = LocalContext.current
    val sp = remember { com.taocrypt.micmask.Prefs.main(ctx) }
    var ball by remember { mutableStateOf(sp.getInt("lf_ball_dp", 45).toFloat()) }
    var ballA by remember { mutableStateOf(sp.getFloat("lf_ball_alpha", 0.9f)) }
    var scale by remember { mutableStateOf(sp.getFloat("lf_panel_scale", 0.85f)) }
    var panelA by remember { mutableStateOf(sp.getFloat("lf_panel_alpha", 1f)) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        @Composable fun row(t: String, v: String, value: Float, range: ClosedFloatingPointRange<Float>, on: (Float) -> Unit, done: () -> Unit) {
            Row(Modifier.padding(top = 6.dp)) { Text(t, Modifier.weight(1f), fontSize = 14.sp); Text(v, fontSize = 13.sp, color = Summary) }
            Slider(value = value, onValueChange = on, valueRange = range, onValueChangeFinished = done)
        }
        row(tr("悬浮球大小"), "${ball.roundToInt()} dp", ball, 32f..80f, { ball = it.roundToInt().toFloat() }) { sp.edit().putInt("lf_ball_dp", ball.roundToInt()).apply() }
        row(tr("悬浮球不透明度"), "${(ballA * 100).roundToInt()}%", ballA, 0.2f..1f, { ballA = (it * 20).roundToInt() / 20f }) { sp.edit().putFloat("lf_ball_alpha", ballA).apply() }
        row(tr("控制窗内容缩放"), "${(scale * 100).roundToInt()}%", scale, 0.7f..1.5f, { scale = (it * 20).roundToInt() / 20f }) { sp.edit().putFloat("lf_panel_scale", scale).apply() }
        row(tr("控制窗不透明度"), "${(panelA * 100).roundToInt()}%", panelA, 0.3f..1f, { panelA = (it * 20).roundToInt() / 20f }) { sp.edit().putFloat("lf_panel_alpha", panelA).apply() }
        var ah by remember { mutableStateOf(sp.getBoolean("lf_autohide", true)) }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(tr("收起后自动贴边半隐藏"), fontSize = 14.sp); Text(tr("3 秒不操作，悬浮球缩进屏幕边缘一半"), fontSize = 12.sp, color = Summary) }
            Switch(checked = ah, onCheckedChange = { ah = it; sp.edit().putBoolean("lf_autohide", it).apply() })
        }
        Text(tr("点模式按钮启动，再点一次停止；拖动悬浮球可贴边。控制窗右下角「⤡」长按后拖动，可自由调宽和高；双击「⤡」恢复默认大小。"), fontSize = 12.sp, color = Summary, modifier = Modifier.padding(vertical = 6.dp))
        Text(tr("恢复默认"), Modifier.clip(RoundedCornerShape(8.dp)).clickable {
            // 一次性写入，悬浮窗只重建一次；窗口宽高也一并恢复
            sp.edit().remove("lf_ball_dp").remove("lf_ball_alpha").remove("lf_panel_scale").remove("lf_panel_alpha")
                .remove("lf_autohide").remove("lf_panel_w").remove("lf_panel_h").apply()
            ball = 45f; ballA = 0.9f; scale = 0.85f; panelA = 1f; ah = true
        }.padding(vertical = 4.dp), fontSize = 14.sp, color = MiuixTheme.colorScheme.primary)
    }
}

/** 可折叠分组标题（借鉴 mobile-rvc）：折叠后标题旁显示当前值摘要；折叠状态记在 ui prefs fold_<key> */
@Composable
private fun FoldTitle(key: String, title: String, summary: String, folded: Boolean, onToggle: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    Row(Modifier.fillMaxWidth().clickable {
            val f = !folded; ctx.getSharedPreferences("ui", 0).edit().putBoolean("fold_$key", f).apply(); onToggle(f)
        }.padding(horizontal = 28.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Summary)
        if (folded && summary.isNotEmpty()) Text(summary, Modifier.weight(1f).padding(start = 10.dp), fontSize = 12.sp, color = Summary,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        else Spacer(Modifier.weight(1f))
        Text(if (folded) "▸" else "▾", fontSize = 14.sp, color = Summary)
    }
}

@Composable
private fun rememberFold(key: String): androidx.compose.runtime.MutableState<Boolean> {
    val ctx = LocalContext.current
    return remember { mutableStateOf(ctx.getSharedPreferences("ui", 0).getBoolean("fold_$key", false)) }
}

/**
 * 设置页「声纹」：下拉选 关 / 声纹门限（CAM++）/ 声纹聚焦（Alkove），二者互斥，默认关；只作用于 AI 实时变声。
 * 门限：录入声纹（约 10 秒）、阈值、删除；聚焦：Timbre 学习声纹（约 8 秒）、删除，未注册时按就近人声运行。
 */

private fun LazyListScope.settingsPage(vm: MainViewModel, st: UiState, open: (String) -> Unit) {
    item {
        var f by rememberFold("voice")
        val sum = listOf(if (vm.scopeAuto()) tr("自动识别") else tr("手动 {0} 个", vm.whitelist().size),
            if (st.liveAec) tr("降噪开") else tr("降噪关"), if (st.liveMonitor) tr("耳返开") else tr("耳返关"),
            if (st.liveFloat) tr("悬浮窗开") else tr("悬浮窗关")).joinToString(" · ")
        Column {
        FoldTitle("voice", tr("变声设置"), sum, f) { f = it }
        if (!f) Card(Modifier.fillMaxWidth().padding(PagePad)) {
            val n = vm.whitelist().size
            var auto by remember { mutableStateOf(vm.scopeAuto()) }
            WindowDropdownPreference(items = listOf(tr("自动识别"), tr("手动选择")), selectedIndex = if (auto) 0 else 1, title = tr("生效范围"),
                summary = if (st.liveOn) tr("变声中不可修改，先关闭变声") else if (auto) tr("任何应用开始录音都会变声，不用选应用") else tr("只对下面选中的目标应用变声"),
                enabled = !st.liveOn, onSelectedIndexChange = { auto = it == 0; vm.setScopeAuto(auto) })
            if (!auto) ArrowPreference(title = tr("目标应用"), summary = if (st.liveOn) tr("变声中不可修改，先关闭变声") else if (n == 0) tr("未选择，只做本机试听") else tr("已选 {0} 个应用", n),
                enabled = !st.liveOn, onClick = { if (st.liveOn) vm.toast(tr("请先关闭变声，再修改目标应用")) else open("whitelist") })
            var mic by remember(vm.aiResetGen.intValue) { mutableIntStateOf(vm.aiMic()) }
            val micCtx = LocalContext.current
            // phone15：「蓝牙耳机」需要 BLUETOOTH_CONNECT（API 31+）：选择时申请，拒绝就不切换
            // 2.1.4-alpha.2 B1：第一次选「蓝牙耳机」弹一次说明（蓝牙麦 = 通话模式，视频 / 音乐变单声道）
            var btHint by remember { mutableStateOf(false) }
            val btPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
                if (ok) { mic = 3; vm.setAiMic(3); if (!vm.btMicHintSeen()) btHint = true }
                else android.widget.Toast.makeText(micCtx, tr("没有蓝牙权限，无法使用蓝牙耳机麦克风"), android.widget.Toast.LENGTH_LONG).show()
            }
            WindowDropdownPreference(items = listOf(tr("自动"), tr("机身麦"), tr("耳机麦"), tr("蓝牙耳机")), selectedIndex = mic, title = tr("输入通道"),
                summary = when (mic) {
                    1 -> tr("始终使用机身麦克风"); 2 -> tr("使用耳机麦克风，未连接时用机身")
                    3 -> tr("使用蓝牙耳机麦克风（通话音质，约 16 kHz），断开时自动回退") + vm.btInputNames().let { if (it.isEmpty()) tr("（当前未连接）") else "（$it）" } +
                        tr("。期间耳机处于通话模式，播放的视频 / 音乐会变成单声道、音质下降，建议用机身麦")
                    else -> tr("连接耳机时自动使用耳机麦克风")
                },
                onSelectedIndexChange = {
                    if (it == 3 && !vm.btConnectGranted()) btPerm.launch(android.Manifest.permission.BLUETOOTH_CONNECT)
                    else { mic = it; vm.setAiMic(it); if (it == 3 && !vm.btMicHintSeen()) btHint = true }
                })
            if (mic == 3) {
                var lazy by remember { mutableStateOf(vm.btLazy()) }
                SwitchPreference(checked = lazy, onCheckedChange = { lazy = it; vm.setBtLazy(it) }, title = tr("按需占用"),
                    summary = if (lazy) tr("已开：目标应用停止录音 3 秒后释放蓝牙通话链路，视频 / 音乐恢复立体声；开麦时先用机身麦顶上，约 0.5–1.5 秒后切到蓝牙麦")
                    else tr("已关：变声期间一直占用蓝牙通话链路（开头不会混入机身麦，但视频 / 音乐一直是单声道）"))
            }
            if (btHint) WindowDialog(show = true, title = tr("蓝牙耳机麦克风"), onDismissRequest = { btHint = false; vm.setBtMicHintSeen() }) {
                Text(tr("用蓝牙耳机的麦克风时，系统会让耳机进入通话模式：期间播放的视频、音乐会变成单声道，音质也明显下降（只有约 16 kHz）。这是蓝牙通话协议的限制，不是 MicMask 的问题。"), fontSize = 14.sp)
                Text(tr("建议：输入通道用机身麦，耳机只用来听。一定要用蓝牙麦时，可打开下面的「按需占用」，只在目标应用录音时占用通话链路。"), fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(top = 8.dp))
                TextButton(tr("改用机身麦"), onClick = { btHint = false; vm.setBtMicHintSeen(); mic = 1; vm.setAiMic(1) },
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                TextButton(tr("知道了"), onClick = { btHint = false; vm.setBtMicHintSeen() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    colors = ButtonDefaults.textButtonColorsPrimary())
            }
            SwitchPreference(checked = st.liveAec, onCheckedChange = { if (it != st.liveAec) vm.toggleLiveAecAnywhere() }, title = tr("输入降噪"),
                summary = (if (st.liveAec) tr("已开：RNNoise 输入降噪（说话→降噪→KX）+ 通话录音源") else tr("已关：原始麦克风，音质优先")) + if (st.liveOn) tr("（切换会重启变声）") else "")
            var aecOn by remember { mutableStateOf(vm.aecMode() != 0) }
            SwitchPreference(checked = aecOn, onCheckedChange = { aecOn = it; vm.setAecMode(if (it) 1 else 0) }, title = tr("回声消除"),
                summary = if (aecOn) tr("实验功能，已开：消除耳返/录制预览外放进麦克风的回声；通话录音源的系统回声消除确实生效时、或耳返关闭时自动旁路。消不掉 QQ 等应用外放出来的对方声音，外放请戴耳机") else tr("实验功能，默认关闭。外放耳返时可打开试试"))
            SwitchPreference(checked = st.liveMonitor, onCheckedChange = { vm.requestLiveMonitor(it) }, title = tr("实时耳返"),
                summary = tr("变声后的声音送到耳机"))
            var cr by remember { mutableStateOf(vm.callRecycle()) }
            SwitchPreference(checked = cr, onCheckedChange = { cr = it; vm.setCallRecycle(it) }, title = tr("通话接管"),
                summary = tr("通话开始后对方无声时，自动重新接管"))
            var rc by remember { mutableStateOf(vm.recCompat()) }
            SwitchPreference(checked = rc, onCheckedChange = { rc = it; vm.setRecCompat(it) }, title = tr("兼容录音"),
                summary = tr("录音失败时自动启用，打开则始终使用"))
            SwitchPreference(checked = st.liveFloat, onCheckedChange = { vm.setLiveFloat(it) }, title = tr("悬浮窗开关"),
                summary = tr("单击展开 · 双击打开 App · 长按关闭"))
            if (st.liveFloat) FloatLookSettings()
        }
        }
    }
    item {
        var f by rememberFold("mode")
        Column {
            FoldTitle("mode", tr("运行模式"), (if (st.privMode) tr("系统权限实时") else if (st.speakerMode) tr("普通模式（录播）") else tr("Shizuku 实时")) +
                (if (st.zygMode && st.zygAvail && st.zygTargets.isNotEmpty()) tr(" · 进程内供音") else ""), f) { f = it }
            if (!f) PermModeCard(vm, st, open)
        }
    }
    item { SmallTitle(tr("其他")) }
    item {
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            ArrowPreference(title = tr("外观"), summary = tr("深浅色、莫奈取色、液态玻璃"), onClick = { open("theme") })
            ArrowPreference(title = tr("日志"), summary = tr("查看、筛选、导出日志"), onClick = { open("logs") })
            ArrowPreference(title = tr("音频还原"), summary = tr("应用没声音时点这里还原"), onClick = { vm.repairAudio() })
            ArrowPreference(title = tr("停止注入"), summary = tr("变声停不下来时点这里"), onClick = { vm.forceStopInjectors() })
            var askReset by remember { mutableStateOf(false) }
            ArrowPreference(title = tr("重置换源"), summary = tr("某个应用一直没声音时点这里重试"), onClick = { askReset = true })
            if (askReset) WindowDialog(show = true, title = tr("重置换源"), onDismissRequest = { askReset = false }) {
                Text(tr("清掉本机记住的换源结果（哪些应用换录音方式无效、通话录音方式会被抢占），下次变声重新判定。确定重置？"), fontSize = 14.sp)
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(tr("取消"), onClick = { askReset = false }, modifier = Modifier.weight(1f))
                    TextButton(tr("重置"), onClick = { askReset = false; vm.clearSwitchRecords() }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
            ArrowPreference(title = tr("使用教程"), summary = tr("安装、模式、AI 变声与常见问题"), onClick = { open("manual") })
            var bw by remember { mutableStateOf(vm.batteryWhitelisted()) }
            ArrowPreference(title = tr("电池白名单"), summary = if (bw) tr("已加入。只影响 App 进程（界面、悬浮窗），不影响 shell 注入进程里的变声推理") else tr("未加入，点此一键加入。只影响 App 进程（界面、悬浮窗），对 shell 注入进程里的变声推理无效，切后台卡顿通常不是它造成的"),
                onClick = { vm.addBatteryWhitelist { bw = it } })
            BackupRestorePreference(vm, st)
        }
    }
}

@Composable
private fun ThemePage(ui: UiPrefs) {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        SmallTitle(tr("语言"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            WindowDropdownPreference(items = listOf(tr("跟随系统"), "简体中文", "English"),
                selectedIndex = com.taocrypt.micmask.I18n.lang.coerceIn(0, 2), title = tr("界面语言"),
                summary = tr("日志始终为中文"),
                onSelectedIndexChange = { v ->
                    if (v != com.taocrypt.micmask.I18n.lang) {
                        com.taocrypt.micmask.I18n.set(ctx, v)
                        (ctx as? android.app.Activity)?.recreate()
                    }
                })
        }
        SmallTitle(tr("主题"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            WindowDropdownPreference(items = listOf(tr("跟随系统"), tr("浅色"), tr("深色")), selectedIndex = ui.mode, title = tr("深浅色"),
                onSelectedIndexChange = { ui.mode = it; ui.save() })
            SwitchPreference(checked = ui.oled, onCheckedChange = { ui.oled = it; ui.save() }, title = tr("纯黑背景"),
                summary = tr("深色模式下背景改为纯黑，OLED 屏更省电"), enabled = ui.mode != 1)
            SwitchPreference(checked = ui.monet, onCheckedChange = { ui.monet = it; ui.save() }, title = tr("莫奈取色"),
                summary = tr("按壁纸或所选主色生成整套配色"))
            if (ui.monet) WindowDropdownPreference(items = KeyColors.map { it.first }, selectedIndex = ui.key, title = tr("主色"),
                onSelectedIndexChange = { ui.key = it; ui.save() })
        }
        SmallTitle(tr("底栏"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            SwitchPreference(checked = ui.glass, onCheckedChange = { ui.glass = it; ui.save() }, title = tr("液态玻璃"),
                summary = if (Build.VERSION.SDK_INT >= 33) tr("关闭后改用高斯模糊") else tr("需要 Android 13 及以上"),
                enabled = Build.VERSION.SDK_INT >= 33)
        }
        SmallTitle(tr("开始卡片背景"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            Column(Modifier.padding(vertical = 6.dp)) {
                var hbver by remember { mutableStateOf(com.taocrypt.micmask.HeroBg.version.intValue) }
                val imgPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                    if (uri != null && com.taocrypt.micmask.HeroBg.set(ctx, uri, false)) hbver++
                }
                val vidPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                    if (uri != null && com.taocrypt.micmask.HeroBg.set(ctx, uri, true)) hbver++
                }
                val hbKind = remember(hbver) { com.taocrypt.micmask.HeroBg.kind(ctx) }
                Text(tr("当前：{0}", when (hbKind) { 1 -> tr("图片"); 2 -> tr("视频"); else -> tr("默认") }),
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(tr("选择图片"), onClick = { imgPicker.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, modifier = Modifier.weight(1f))
                    TextButton(tr("选择视频"), onClick = { vidPicker.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }, modifier = Modifier.weight(1f))
                    TextButton(tr("清除"), onClick = { com.taocrypt.micmask.HeroBg.clear(ctx); hbver++ }, enabled = hbKind != 0, modifier = Modifier.weight(1f))
                }
                Text(tr("「变声」页点「开始」那张大卡片的背景；视频循环静音播放。"), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 12.sp, color = Summary)
            }
        }
        SmallTitle(tr("开始按钮"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            Column(Modifier.padding(vertical = 6.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("液态玻璃不透明度"), Modifier.weight(1f), fontSize = 14.sp)
                    Text("${(StartBtnLook.alpha.floatValue * 100).roundToInt()}%", fontSize = 13.sp, color = Summary)
                }
                Slider(value = StartBtnLook.alpha.floatValue, onValueChange = { StartBtnLook.setAlpha(ctx, (it * 20).roundToInt() / 20f) }, valueRange = 0f..1f)
                Text(tr("「变声」页大卡片里的「开始 / 停止」按钮是液态玻璃效果，这里调它的不透明度。"), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 12.sp, color = Summary)
            }
        }
        SmallTitle(tr("开始控件文字"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            Column(Modifier.padding(vertical = 6.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("文字不透明度"), Modifier.weight(1f), fontSize = 14.sp)
                    Text("${(StartTextLook.alpha.floatValue * 100).roundToInt()}%", fontSize = 13.sp, color = Summary)
                }
                Slider(value = StartTextLook.alpha.floatValue, onValueChange = { StartTextLook.setAlpha(ctx, (it * 20).roundToInt() / 20f) }, valueRange = 0.05f..1f)
                Text(tr("「变声」页开始控件（大卡片）里的全部文字：状态、提示、性能行、开始 / 停止按钮文字。"), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 12.sp, color = Summary)
            }
        }
        SmallTitle(tr("场景预设背景"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            Column(Modifier.padding(vertical = 6.dp)) {
                var sbver by remember { mutableStateOf(com.taocrypt.micmask.SceneBg.version.intValue) }
                val simgPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                    if (uri != null && com.taocrypt.micmask.SceneBg.set(ctx, uri, false)) sbver++
                }
                val svidPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                    if (uri != null && com.taocrypt.micmask.SceneBg.set(ctx, uri, true)) sbver++
                }
                val sbKind = remember(sbver) { com.taocrypt.micmask.SceneBg.kind(ctx) }
                Text(tr("当前：{0}", when (sbKind) { 1 -> tr("图片"); 2 -> tr("视频"); else -> tr("默认") }),
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(tr("选择图片"), onClick = { simgPicker.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, modifier = Modifier.weight(1f))
                    TextButton(tr("选择视频"), onClick = { svidPicker.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }, modifier = Modifier.weight(1f))
                    TextButton(tr("清除"), onClick = { com.taocrypt.micmask.SceneBg.clear(ctx); sbver++ }, enabled = sbKind != 0, modifier = Modifier.weight(1f))
                }
                Text(tr("场景预设面板的背景：默认纯白；选了图片/视频会铺满面板，按钮和预设卡片透出背景。"), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 12.sp, color = Summary)
            }
        }
        SmallTitle(tr("场景预设卡片"))
        Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 12.dp)) {
            Column(Modifier.padding(vertical = 8.dp)) {
                // 预览：和场景预设 / 语音场景预设里同一套卡片（TileCell）实时渲染
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TileCell(Tile(tr("原声"), true) {}, grid = true, modifier = Modifier.weight(1f), tuned = true)
                    TileCell(Tile(tr("我的预设"), false) {}, grid = true, modifier = Modifier.weight(1f), tuned = true)
                    TileCell(Tile(tr("保存"), false, accent = true) {}, grid = true, modifier = Modifier.weight(1f), tuned = true)
                }
                Text(tr("预览：场景预设 / 语音场景预设里的效果卡片"), Modifier.padding(horizontal = 16.dp), fontSize = 12.sp, color = Summary)
                CardTuneSlider(tr("卡片圆角"), "${PresetCardLook.radius.floatValue.roundToInt()} dp",
                    PresetCardLook.radius.floatValue, 0f..28f) { PresetCardLook.setRadius(ctx, (it * 2).roundToInt() / 2f) }
                CardTuneSlider(tr("卡片高度"), "${PresetCardLook.height.floatValue.roundToInt()} dp",
                    PresetCardLook.height.floatValue, 24f..160f) { PresetCardLook.setHeight(ctx, it.roundToInt().toFloat()) }
                CardTuneSlider(tr("文字大小"), "${PresetCardLook.fontSize.floatValue.roundToInt()} sp",
                    PresetCardLook.fontSize.floatValue, 11f..18f) { PresetCardLook.setFontSize(ctx, (it * 2).roundToInt() / 2f) }
                CardTuneSlider(tr("卡片不透明度"), "${(PresetCardLook.alpha.floatValue * 100).roundToInt()}%",
                    PresetCardLook.alpha.floatValue, 0.3f..1f) { PresetCardLook.setAlpha(ctx, (it * 20).roundToInt() / 20f) }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(tr("恢复默认"), onClick = { PresetCardLook.reset(ctx) })
                }
            }
        }
    }
}

@Composable
private fun CardTuneSlider(title: String, valueText: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontSize = 14.sp)
        Text(valueText, fontSize = 13.sp, color = Summary)
    }
    Slider(value = value, onValueChange = onChange, valueRange = range)
}

/** 仿真旋钮：上下拖动调值，270° 行程 */
@Composable
fun Knob(label: String, value: Float, size: Dp = 64.dp, text: String? = null, reset: Float? = null, onChange: (Float) -> Unit) {
    val track = MiuixTheme.colorScheme.secondaryContainer
    val accent = MiuixTheme.colorScheme.primary
    val body = MiuixTheme.colorScheme.surfaceContainerHigh
    val cur by androidx.compose.runtime.rememberUpdatedState(value)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        val start = remember { value }
        val hap = rememberHaptics()
        Canvas(Modifier.size(size).pointerInput(Unit) {
            detectDragGestures { ch, drag -> ch.consume(); val nv = (cur - drag.y / 300f + drag.x / 600f).coerceIn(0f, 1f); hap.onValue(cur, nv, reset ?: start); onChange(nv) }
        }.pointerInput(Unit) { detectTapGestures(onDoubleTap = { hap.edge(); onChange(reset ?: start) }) }) {
            val r = this.size.minDimension / 2
            val sw = r * 0.14f
            drawArc(track, 135f, 270f, false, style = Stroke(sw, cap = StrokeCap.Round),
                topLeft = Offset(sw / 2, sw / 2), size = androidx.compose.ui.geometry.Size(r * 2 - sw, r * 2 - sw))
            drawArc(accent, 135f, 270f * value, false, style = Stroke(sw, cap = StrokeCap.Round),
                topLeft = Offset(sw / 2, sw / 2), size = androidx.compose.ui.geometry.Size(r * 2 - sw, r * 2 - sw))
            drawCircle(body, r * 0.68f)
            val a = ((135f + 270f * value) * PI / 180).toFloat()
            drawLine(accent, center + Offset(cos(a), sin(a)) * (r * 0.25f), center + Offset(cos(a), sin(a)) * (r * 0.6f),
                strokeWidth = sw * 0.7f, cap = StrokeCap.Round)
        }
        Text(label, fontSize = 12.sp)
        Text(text ?: "${(value * 100).roundToInt()}", fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

/** 调音推子：竖直拖动 */
@Composable
fun Fader(label: String, value: Float, text: String? = null, reset: Float? = null, onChange: (Float) -> Unit) {
    val track = MiuixTheme.colorScheme.secondaryContainer
    val accent = MiuixTheme.colorScheme.primary
    val cap = MiuixTheme.colorScheme.onSurface
    val cur by androidx.compose.runtime.rememberUpdatedState(value)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        val start = remember { value }
        val hap = rememberHaptics()
        Canvas(Modifier.width(44.dp).height(180.dp).pointerInput(Unit) {
            detectVerticalDragGestures { ch, dy -> ch.consume(); val nv = (cur - dy / size.height).coerceIn(0f, 1f); hap.onValue(cur, nv, reset ?: start); onChange(nv) }
        }.pointerInput(Unit) { detectTapGestures(onDoubleTap = { hap.edge(); onChange(reset ?: start) }) }) {
            val cx = size.width / 2
            val top = 12f; val bot = size.height - 12f
            drawLine(track, Offset(cx, top), Offset(cx, bot), strokeWidth = 8f, cap = StrokeCap.Round)
            val y = bot - (bot - top) * value
            drawLine(accent, Offset(cx, y), Offset(cx, bot), strokeWidth = 8f, cap = StrokeCap.Round)
            for (i in 0..10) { val ty = top + (bot - top) * i / 10f; drawLine(track, Offset(cx + 10f, ty), Offset(cx + 18f, ty), 2f) }
            drawRoundRect(cap, topLeft = Offset(cx - 18f, y - 10f), size = androidx.compose.ui.geometry.Size(36f, 20f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f))
        }
        Text(label, fontSize = 12.sp)
        Text(text ?: "${(value * 100).roundToInt()}", fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}


// ------------------------------------------------------------------ 白名单选择

/** round5：一行 = 一个应用在一个用户里（主空间 / 分身 / 工作资料各一行）；[user] = userId，[kind] 见 CloneUids.userKind */
private class AppInfo(val pkg: String, val label: String, val icon: ImageBitmap?, val installed: Long, val system: Boolean, val game: Boolean = false,
                      val user: Int = 0, val kind: Int = 0) {
    val key: String get() = com.taocrypt.micmask.inject.TargetSpec.token(pkg, user)
}

/** 行标题：主空间不加标注；分身 / 工作资料 / 其他用户标注用户号 */
private fun appRowLabel(a: AppInfo): String = when (a.kind) {
    com.taocrypt.micmask.inject.CloneUids.KIND_MAIN -> a.label
    com.taocrypt.micmask.inject.CloneUids.KIND_CLONE -> tr("{0}（分身 {1}）", a.label, a.user)
    com.taocrypt.micmask.inject.CloneUids.KIND_WORK -> tr("{0}（工作资料 {1}）", a.label, a.user)
    else -> tr("{0}（用户 {1}）", a.label, a.user)
}

@Composable
private fun WhitelistPage(vm: MainViewModel, zyg: Boolean = false, restart: List<String> = emptyList()) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs.main(ctx) }
    var all by remember { mutableStateOf<List<AppInfo>?>(null) }
    // zyg=true：进程内供音的白名单（模块 Zygisk 只在这些应用里加载），与 AudioPolicy 的目标应用分开
    var sel by remember { mutableStateOf(if (zyg) vm.zygTargets() else vm.whitelist()) }
    var q by remember { mutableStateOf("") }
    // 排序：0=名称（默认） 1=安装时间（新→旧）；记住上次选择（新键 wlSort2，旧 wlSort 的 0/1 含义相反，弃用）
    var sort by remember { mutableStateOf(prefs.getInt("wlSort2", 0)) }
    var showSys by remember { mutableStateOf(prefs.getBoolean("wlSystem", false)) }
    // 方向：安装时间默认新→旧，名称默认 A→Z；再点一次当前项切换
    var desc by remember { mutableStateOf(prefs.getBoolean("wlDesc2", sort == 1)) }
    LaunchedEffect(Unit) {
        if (zyg) vm.checkZygRestart()
        all = withContext(Dispatchers.IO) {
            val pm = ctx.packageManager
            val me = com.taocrypt.micmask.inject.MicInjector.myUserId()
            val selPkgs = com.taocrypt.micmask.inject.TargetSpec.pkgs(sel)
            val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val launchable = pm.queryIntentActivities(launch, PackageManager.MATCH_ALL).map { it.activityInfo.packageName }.toSet()
            fun row(ai: android.content.pm.ApplicationInfo, pkg: String, installed: Long, user: Int, kind: Int, mainUser: Boolean): AppInfo? {
                if (pkg == ctx.packageName) return null
                // round7 N12：uid < 10000 的系统应用（系统电话 com.android.phone / incallui 等）注入接管不了，不列出（已选中的保留以便取消）
                if (com.taocrypt.micmask.inject.CloneUids.appId(ai.uid) < android.os.Process.FIRST_APPLICATION_UID && pkg !in selPkgs) return null
                // 2.1.4：进程内供音不列关键系统进程（SystemUI、桌面、GMS、电话、设置…，模块 loader 也会硬拒绝）；已选中的保留并标红以便取消
                if (zyg && pkg !in selPkgs && com.taocrypt.micmask.inject.ZygDeny.isCritical(pkg)) return null
                val sysFlag = (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0 &&
                    (ai.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                // 默认只列有桌面图标的用户应用（分身里的只看系统标志）；勾选「系统应用」后列出全部，已选中的始终保留
                return AppInfo(pkg, ai.loadLabel(pm).toString(),
                    runCatching { ai.loadIcon(pm).toBitmap(96, 96).asImageBitmap() }.getOrNull(),
                    installed, sysFlag || (mainUser && pkg !in launchable),
                    @Suppress("DEPRECATION") (ai.category == android.content.pm.ApplicationInfo.CATEGORY_GAME || (ai.flags and android.content.pm.ApplicationInfo.FLAG_IS_GAME) != 0),
                    user, kind)
            }
            val out = ArrayList<AppInfo>()
            pm.getInstalledPackages(0).forEach { pi -> val ai = pi.applicationInfo ?: return@forEach
                row(ai, pi.packageName, pi.firstInstallTime, me, com.taocrypt.micmask.inject.CloneUids.KIND_MAIN, true)?.let { out += it } }
            // round5：分身 / 工作资料等其他用户里的应用各列一行（只装在分身里、主空间没装的也列出）
            runCatching { vm.userApps() }.getOrDefault(emptyList()).forEach { u ->
                u.pkgs.forEach { pkg ->
                    val pi = runCatching { pm.getPackageInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES) }.getOrNull() ?: return@forEach
                    val ai = pi.applicationInfo ?: return@forEach
                    row(ai, pkg, pi.firstInstallTime, u.id, u.kind, false)?.let { out += it }
                }
            }
            // 已选但本机查不到的条目（如分身已删除）：仍列出以便取消
            sel.mapNotNull { com.taocrypt.micmask.inject.TargetSpec.parseToken(it) }.filter { e -> e.user != null && out.none { it.pkg == e.pkg && it.user == e.user } }
                .forEach { e -> out += AppInfo(e.pkg, e.pkg, null, 0L, false, false, e.user!!,
                    com.taocrypt.micmask.inject.CloneUids.userKind(e.user!!, me, 0, null, null)) }
            out
        }
    }
    val collator = remember { java.text.Collator.getInstance(java.util.Locale.CHINA) }
    Column(Modifier.fillMaxSize()) {
        TextField(value = q, onValueChange = { q = it }, label = tr("搜索应用"), singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            val primary = MiuixTheme.colorScheme.primary
            Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(MiuixTheme.colorScheme.secondaryContainer).padding(3.dp)) {
                listOf(tr("名称"), tr("安装时间")).forEachIndexed { i, t ->
                    val on = sort == i
                    val bg by animateColorAsState(if (on) primary else Color.Transparent, label = "wlsort")
                    Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp)).background(bg)
                        .clickable {
                            if (on) desc = !desc else { sort = i; desc = i == 1 }
                            prefs.edit().putInt("wlSort2", sort).putBoolean("wlDesc2", desc).apply()
                        },
                        contentAlignment = Alignment.Center) {
                        Text(if (on) t + if (desc) " ↓" else " ↑" else t, fontSize = 13.sp, maxLines = 1, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (on) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
                    }
                }
            }
            Row(Modifier.padding(start = 12.dp).clip(RoundedCornerShape(10.dp))
                .clickable { showSys = !showSys; prefs.edit().putBoolean("wlSystem", showSys).apply() }.padding(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(state = ToggleableState(showSys), onClick = { showSys = !showSys; prefs.edit().putBoolean("wlSystem", showSys).apply() })
                Text(tr("系统应用"), fontSize = 13.sp, modifier = Modifier.padding(start = 6.dp))
            }
        }
        val src = all
        if (src == null) Text(tr("正在读取应用列表…"), Modifier.padding(24.dp))
        else {
            val asc: Comparator<AppInfo> = if (sort == 1) compareBy { it.installed }
                else Comparator { x, y -> collator.compare(x.label, y.label) }
            val byOrder = if (desc) asc.reversed() else asc
            // 已选的置顶，其余按所选方式排
            val isOn = { a: AppInfo -> com.taocrypt.micmask.inject.TargetSpec.isOn(sel, a.pkg, a.user) }
            // 同一应用的主空间 / 分身行排在一起（主空间在前）
            val list = src.filter { (showSys || !it.system || isOn(it)) &&
                    (q.isBlank() || it.label.contains(q, true) || it.pkg.contains(q, true)) }
                .sortedWith(compareBy<AppInfo> { !isOn(it) }.then(byOrder).thenBy { it.pkg }.thenBy { it.kind }.thenBy { it.user })
            val fmt = remember { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA) }
            if (zyg) Text(tr("进程内供音只在勾选的应用里加载（默认不选任何应用）。已在运行的应用需重启后生效；游戏的反作弊可能检测到进程内加载的代码。"),
                fontSize = 12.sp, color = Summary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            if (zyg) Text(tr("为防止卡开机，系统界面、桌面、Google 服务、电话、设置等关键系统应用不会列出，模块也不会在其中加载。"),
                fontSize = 12.sp, color = Summary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
            // round10：勾选 / 保存后检测正在运行、加入白名单前就已启动的目标 → 提示需重启，并提供一键重启（root am force-stop）
            if (zyg && restart.isNotEmpty()) {
                val names = restart.joinToString("、") { p -> src.firstOrNull { it.pkg == p && it.kind == com.taocrypt.micmask.inject.CloneUids.KIND_MAIN }?.label ?: src.firstOrNull { it.pkg == p }?.label ?: p }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("需重启这些应用才能生效：{0}", names), fontSize = 12.sp, color = MiuixTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                    TextButton(tr("一键重启"), onClick = { vm.restartZygTargets() }, modifier = Modifier.padding(start = 8.dp))
                }
            }
            if (src.any { it.kind != com.taocrypt.micmask.inject.CloneUids.KIND_MAIN }) Text(tr("主空间和每个分身 / 工作资料里的应用分别列出"),
                fontSize = 12.sp, color = Summary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
            Text(tr("{0} 个应用", list.size) + if (sel.isNotEmpty()) tr(" · 已选 {0} 个置顶", list.count(isOn)) else "", fontSize = 12.sp, color = Summary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            LazyColumn(Modifier.weight(1f)) {
                items(list, key = { it.key }) { a ->
                    val on = isOn(a)
                    val denied = zyg && com.taocrypt.micmask.inject.ZygDeny.isCritical(a.pkg)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (a.icon != null) Image(a.icon, null, Modifier.size(40.dp)) else Spacer(Modifier.size(40.dp))
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(appRowLabel(a) + (if (a.system) tr(" · 系统") else "") + (if (zyg && a.game) tr(" · 游戏（反作弊风险）") else ""), fontWeight = FontWeight.Medium)
                            if (denied) Text(tr("系统关键应用，模块不会加载，请取消勾选"), fontSize = 11.sp, color = Color(0xFFE53935))
                            Text("${a.pkg} · ${fmt.format(java.util.Date(a.installed))}", fontSize = 11.sp, color = Summary, maxLines = 1)
                        }
                        Checkbox(state = ToggleableState(on), onClick = cb@{
                            if (denied && !on) { vm.toast(tr("系统关键应用，模块不会加载，请取消勾选")); return@cb }
                            // round5：按用户勾选；旧配置的纯包名第一次改动时展开成当时列出的各用户条目
                            sel = com.taocrypt.micmask.inject.TargetSpec.toggle(sel, a.pkg, a.user, src.filter { it.pkg == a.pkg }.map { it.user })
                            if (zyg) {
                                vm.setZygTargets(sel)
                                // 游戏：进程内供音会把代码加载进它的进程，反作弊可能检测到
                                if (!on && a.game) android.widget.Toast.makeText(ctx, tr("{0} 是游戏：进程内供音会把代码加载进游戏进程，可能被反作弊检测，请自行斟酌", a.label), android.widget.Toast.LENGTH_LONG).show()
                                else if (!on) vm.toast(tr("已加入；若该应用正在运行，需重启它才生效"))
                            } else vm.setWhitelist(sel)
                        })
                    }
                }
            }
        }
    }
}


// ------------------------------------------------------------------ 制作音效包

@Composable
private fun Mim3Page(vm: MainViewModel, st: UiState) {
    val ctx = LocalContext.current
    var group by rememberSaveable { mutableStateOf("") }
    var author by rememberSaveable { mutableStateOf("") }
    var desc by rememberSaveable { mutableStateOf("") }
    var alsoImport by rememberSaveable { mutableStateOf(true) }
    val items = remember { androidx.compose.runtime.mutableStateListOf<com.taocrypt.micmask.SoundBoard.PackItem>() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { u -> if (items.none { it.uri == u }) items += com.taocrypt.micmask.SoundBoard.PackItem(u, com.taocrypt.micmask.SoundBoard.safe(com.taocrypt.micmask.SoundBoard.displayName(ctx, u)), com.taocrypt.micmask.SoundBoard.audioExt(ctx, u)) }
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item { SmallTitle(tr("包信息")) }
        item {
            Card(Modifier.fillMaxWidth().padding(PagePad)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextField(value = group, onValueChange = { group = it.take(40) }, label = tr("分组名（导入后显示的分组）"), singleLine = true)
                    TextField(value = author, onValueChange = { author = it.take(40) }, label = tr("创作者"), singleLine = true)
                    TextField(value = desc, onValueChange = { desc = it.take(200) }, label = tr("简介（可选）"))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("打包后同时导入本机"), Modifier.weight(1f), fontSize = 14.sp)
                        top.yukonga.miuix.kmp.basic.Switch(checked = alsoImport, onCheckedChange = { alsoImport = it })
                    }
                }
            }
        }
        item {
            Row(Modifier.padding(top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                SmallTitle(tr("音效 {0} 个", items.size), Modifier.weight(1f))
                TextButton(tr("添加音频"), onClick = { picker.launch(arrayOf("audio/*")) }, modifier = Modifier.padding(end = 12.dp))
            }
        }
        if (items.isEmpty()) item {
            Text(tr("点「添加音频」选择多个 mp3（也支持 ogg/m4a/wav/flac），文件原样打包不转码。"), Modifier.padding(horizontal = 28.dp, vertical = 4.dp), fontSize = 13.sp, color = Summary)
        }
        items(items.size, key = { items[it].uri.toString() }) { i ->
            val it0 = items[i]
            Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 8.dp)) {
                Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        TextField(value = it0.name, onValueChange = { v -> val k = items.indexOfFirst { x -> x.uri == it0.uri }; if (k >= 0) items[k] = it0.copy(name = v.take(40)) },
                            label = tr("名称 · .{0}", it0.ext), singleLine = true)
                    }
                    IconButton(onClick = { items.removeAll { x -> x.uri == it0.uri } }) { Icon(MiuixIcons.Delete, tr("移除")) }
                }
            }
        }
        item {
            Column(Modifier.padding(PagePad).padding(vertical = 12.dp)) {
                TextButton(if (st.sfxBusy.isNotEmpty()) st.sfxBusy else tr("打包为音效包"),
                    onClick = { vm.buildMim3(group, author, desc, items.toList(), alsoImport) },
                    enabled = st.sfxBusy.isEmpty() && items.isNotEmpty() && group.isNotBlank(), modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColorsPrimary())
                Text(tr("保存到 Download/MicMask/<分组名>.mim3，可直接发给别人导入。"),
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp), fontSize = 12.sp, color = Summary)
            }
        }
    }
}


/** 设置页「权限模式」：Shizuku（实时注入）/ 普通（扬声器外放）两个卡片按钮，底部描述随所选模式变化 */
@Composable
private fun PermModeCard(vm: MainViewModel, st: UiState, open: (String) -> Unit) {
    val primary = MiuixTheme.colorScheme.primary
    // 授权状态变化后 refreshInjectState 会更新 qqShizuku / speakerMode，以此作为 key 重新读取
    val permitted = remember(st.qqShizuku, st.speakerMode, st.forceNormal, st.rootMode, st.privMode) { com.taocrypt.micmask.inject.MicInjector.shizukuPermitted() }
    // 未授权 Shizuku 时实际按普通模式工作，选中态也显示为普通模式
    val effNormal = st.forceNormal || !permitted
    Card(Modifier.fillMaxWidth().padding(PagePad)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // 0=Shizuku 1=ROOT 2=普通
                listOf(0 to tr("Shizuku 模式"), 1 to tr("ROOT 模式"), 2 to tr("普通模式")).forEach { (mode, name) ->
                    val isNormal = mode == 2
                    // 系统权限模式生效时三个按钮都不选中，点任意一个即退出系统权限模式（st.privMode=false 时与原逻辑相同）
                    val sel = !st.privMode && (if (isNormal) effNormal else !effNormal && st.rootMode == (mode == 1))
                    val selMode = !st.privMode && !isNormal && !st.forceNormal && st.rootMode == (mode == 1)
                    val bg by animateColorAsState(if (sel) primary else MiuixTheme.colorScheme.surfaceContainer, label = "perm")
                    val fg = if (sel) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSurface
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(bg)
                        .clickable(enabled = !st.liveOn) { if (!sel || (!isNormal && !permitted)) vm.setPermMode(mode) }
                        .padding(vertical = 14.dp, horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(name, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = fg, maxLines = 1)
                        Text(if (isNormal) tr("无需授权") else if (selMode && permitted) tr("已授权") else if (selMode) tr("未授权") else tr("点击切换"), fontSize = 12.sp, color = fg.copy(alpha = 0.75f))
                    }
                }
            }
            Text(when {
                st.liveOn -> tr("变声中不能切换，先关闭变声。")
                st.privMode -> tr("系统权限模式：MicMask 已作为系统特权应用安装（Magisk/KernelSU 模块），自带音频路由权限，注入服务在 App 内运行，不需要 Shizuku 或 Root 授权。适用于 shell 没有 MODIFY_AUDIO_ROUTING 的机型。实验功能。")
                effNormal -> tr("普通模式：不使用 Shizuku。变声和音效从扬声器外放，AI/普通变声为「录一句再放」的录播方式，声卡不可用；对方可能听到原声。") +
                    if (!st.forceNormal && !permitted) (if (st.rootMode) tr("\nRoot 未授权，点上方「ROOT 模式」重新申请。") else tr("\nShizuku 未授权，点上方「Shizuku 模式」申请。")) else ""
                st.rootMode -> tr("ROOT 模式：不需要 Shizuku，用 su 拉起注入服务（降为 shell 身份），功能与 Shizuku 模式相同。实验功能，没在 Magisk 上测过。")
                else -> tr("Shizuku 模式：把变声直接送进目标应用的麦克风，支持实时 AI 变声、普通变声和虚拟声卡。")
            }, fontSize = 12.sp, color = Summary)
        }
        // 只有 App 已被授予 MODIFY_AUDIO_ROUTING（刷了系统权限模块）才显示
        if (st.privAvail) WindowDropdownPreference(items = listOf(tr("关"), tr("开启")), selectedIndex = if (st.privMode) 1 else 0, title = tr("系统权限模式"),
            summary = if (st.liveOn) tr("变声中不可修改，先关闭变声") else if (st.privMode) tr("已开启：App 自带音频路由权限，不需要 Shizuku / Root") else tr("已检测到系统权限，可开启"),
            enabled = !st.liveOn, onSelectedIndexChange = { vm.setPrivMode(it == 1) })
        // 进程内供音（模块 Zygisk 部分）：检测到模块或用户开过才显示
        if (st.zygAvail || st.zygMode) {
            WindowDropdownPreference(items = listOf(tr("关"), tr("开启")), selectedIndex = if (st.zygMode) 1 else 0, title = tr("进程内供音（模块）"),
                summary = when {
                    st.liveOn -> tr("变声中不可修改，先关闭变声")
                    !st.zygAvail -> tr("不可用：") + com.taocrypt.micmask.inject.MicInjector.zygUnavailableWhy()
                    com.taocrypt.micmask.inject.MicInjector.zygModuleMismatch != null -> com.taocrypt.micmask.inject.MicInjector.zygModuleMismatch!!
                    st.zygMode && st.zygTargets.isEmpty() -> tr("已开启，但还没选目标应用：未选时仍走 AudioPolicy 注入")
                    st.zygMode -> tr("已开启：变声直接送进所选应用的录音读取，不走 AudioPolicy 注入；不可用时自动回退")
                    else -> tr("模块已生效，可开启")
                },
                enabled = !st.liveOn, onSelectedIndexChange = { vm.setZygMode(it == 1) })
            if (st.zygMode) ArrowPreference(title = tr("进程内供音目标应用"),
                summary = if (st.liveOn) tr("变声中不可修改，先关闭变声") else if (st.zygTargets.isEmpty()) tr("未选择（默认空）")
                    else if (st.zygRestart.isNotEmpty()) tr("已选 {0} 个应用；{1} 个正在运行，需重启才生效（点进去可一键重启）", st.zygTargets.size, st.zygRestart.size)
                    else tr("已选 {0} 个应用；已在运行的应用需重启才生效", st.zygTargets.size),
                enabled = !st.liveOn, onClick = { if (st.liveOn) vm.toast(tr("请先关闭变声，再修改目标应用")) else open("zygtargets") })
        }
        // 2.1.4：模块防卡开机自救——模块被自动降级 / 停用后显示，点开是恢复对话框
        if (st.moduleMode == "soft" || st.moduleMode == "partial" || st.moduleMode == "hard")
            ArrowPreference(title = tr("模块自救"), summary = when (st.moduleMode) {
                "hard" -> tr("模块已整体停用（上次开机异常），点此恢复")
                "partial" -> tr("模块已部分恢复，另一项仍关闭；点此查看")
                else -> tr("上次开机异常，模块已自动关闭系统权限与进程内供音，点此恢复")
            }, onClick = { vm.showModuleRescue() })
    }
}

/** alpha.10：安卓 13 以下 + Magisk Alpha 刷模块卡开机的醒目警告（红底） */
@Composable
internal fun MagiskAlphaWarning(modifier: Modifier = Modifier) {
    val red = androidx.compose.ui.graphics.Color(0xFFE5484D)
    androidx.compose.foundation.layout.Column(modifier.fillMaxWidth()
        .background(red.copy(alpha = 0.12f), androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
        .then(Modifier.border(1.5.dp, red, androidx.compose.foundation.shape.RoundedCornerShape(12.dp))).padding(12.dp)) {
        Text(tr("⚠ 高风险：可能卡开机"), fontSize = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = red)
        Text(tr("检测到这台手机是安卓 13 以下，并且在用 Magisk Alpha。近期刷入 MicMask 模块后卡开机、卡 fastboot 的反馈基本都是这个组合。\n\n建议先换用官方 Magisk 或 KernelSU 再刷；一定要刷的话，请先备份数据，并确认会用救砖方法（开机看到厂商 logo 时一直按住「音量下」进管理器安全模式，再在管理器里删除 MicMask 模块）。"),
            fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
    }
}
