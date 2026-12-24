package com.taocrypt.micmask

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import android.os.SystemClock
import android.view.View
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.core.animation.doOnEnd
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.taocrypt.micmask.ui2.V2App

class MainActivity : ComponentActivity() {

    private var vmRef: MainViewModel? = null

    /** 首帧画完前一直保留启动页，避免露出空白窗口 */
    @Volatile private var firstFrame = false

    override fun onCreate(savedInstanceState: Bundle?) {
        // 上次启动崩溃 → 先去 :crash 进程的提示页（导出日志 / 安全模式 / 忽略），这里什么都不初始化
        if (CrashGuard.onLaunch(applicationContext)) {
            super.onCreate(savedInstanceState)
            CrashActivity.open(this, "prompt")
            finish()
            return
        }
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        val t0 = SystemClock.uptimeMillis()
        // 首帧就绪或最多 0.8 秒后放行
        splash.setKeepOnScreenCondition { !firstFrame && SystemClock.uptimeMillis() - t0 < 800 }
        splash.setOnExitAnimationListener { p ->
            // 退场：背景和图标整体一起淡出（同 GitHub），图标不单独停留
            p.view.animate().alpha(0f).setDuration(180)
                .setInterpolator(android.view.animation.AccelerateInterpolator())
                .withEndAction { p.remove() }.start()
        }
        enableEdgeToEdge()
        L.init(applicationContext)
        I18n.init(applicationContext)
        if (savedInstanceState == null) handleIntent(intent)
        // 全屏开屏图：系统启动页（Theme.SplashScreen）的 splash_icon 现在是透明 1×1，只露底色；
        // 这里在 decorView 顶层盖一张全屏 ImageView 显示 assets/splash_full.png（铺满屏幕），首帧后 900ms 淡出移除。
        val splashOverlay = if (savedInstanceState == null) runCatching {
            val iv = android.widget.ImageView(this)
            iv.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            iv.setBackgroundColor(0xFFF7F7F7.toInt())
            assets.open("splash_full.png").use { ins ->
                android.graphics.BitmapFactory.decodeStream(ins)?.let { iv.setImageBitmap(it) }
            }
            (window.decorView as android.view.ViewGroup).addView(iv,
                android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT))
            iv
        }.getOrNull() else null
        setContent {
            val vm: MainViewModel = viewModel()
            vmRef = vm
            // 直接进主界面
            V2App(vm)
            LaunchedEffect(Unit) {
                withFrameNanos { }; firstFrame = true; CrashGuard.onFirstFrame(applicationContext)
                splashOverlay?.let { iv ->
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        iv.animate().alpha(0f).setDuration(260).withEndAction {
                            (iv.parent as? android.view.ViewGroup)?.removeView(iv)
                        }.start()
                    }, 900)
                }
            }
        }
        // 有些平台在主题切换前就把 decor 建出来时，系统会多出一条 ActionBar（标题=应用名 dependence），这里显式隐藏
        actionBar?.hide()
        run {
            val abId = resources.getIdentifier("action_bar_container", "id", "android")
            if (abId != 0) window.decorView.post { window.decorView.findViewById<View>(abId)?.visibility = View.GONE }
        }
        if (CrashGuard.safeMode) android.widget.Toast.makeText(this,
            tr("安全模式：本次未加载插件与实验功能、未自动连接。下次正常打开即恢复。"), android.widget.Toast.LENGTH_LONG).show()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: android.content.Intent?) {
        // 从 QQ/微信/文件管理器「分享」或「打开方式」进来（借鉴 mobile-rvc）：交给界面按扩展名分流
        val uris = when (i?.action) {
            android.content.Intent.ACTION_SEND -> listOfNotNull(androidx.core.content.IntentCompat.getParcelableExtra(i, android.content.Intent.EXTRA_STREAM, android.net.Uri::class.java))
            android.content.Intent.ACTION_SEND_MULTIPLE -> androidx.core.content.IntentCompat.getParcelableArrayListExtra(i, android.content.Intent.EXTRA_STREAM, android.net.Uri::class.java).orEmpty()
            android.content.Intent.ACTION_VIEW -> listOfNotNull(i.data)
            else -> emptyList()
        }
        if (uris.isNotEmpty()) {
            // 第 6 轮：分享 / 打开方式选的是「导入到 MicMask 音效包」（activity-alias .SfxImport）→ 导入音效包。round10 已删除该别名（只剩「导入到 MicMask」），这里只为兼容旧快捷方式
            val toSfx = i?.component?.className?.endsWith(".SfxImport") == true
            L.i("收到分享/打开 ${uris.size} 个文件 type=${i?.type}${if (toSfx) "（导入音效包）" else ""}")
            SharedIn.toSfx = toSfx; SharedIn.uris.value = uris; i?.action = null
        }
    }

    // 从系统授权页 / 无障碍设置返回时刷新状态
    override fun onResume() {
        super.onResume()
        vmRef?.refreshQqWatchState()
        vmRef?.refreshInjectState()
        vmRef?.refreshFloatingState()
        vmRef?.refreshLiveFloat()
        // 传音「自动连接」：回到前台时恢复接收 / 连上已配对的接收端（开关在传音页「高级」里，默认开）
        if (!CrashGuard.safeMode) com.taocrypt.micmask.link.LinkHub.onForeground()
    }
}

/** 外部分享/打开方式送进来的文件，界面取走后清空 */
object SharedIn {
    val uris = kotlinx.coroutines.flow.MutableStateFlow<List<android.net.Uri>>(emptyList())
    /** 这批文件是从「导入到 MicMask 音效包」分享 / 打开进来的 */
    @Volatile var toSfx = false
}
