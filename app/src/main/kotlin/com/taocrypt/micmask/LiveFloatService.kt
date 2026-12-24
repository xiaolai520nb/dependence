package com.taocrypt.micmask

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.taocrypt.micmask.inject.MicInjector
import com.taocrypt.micmask.inject.cardPresets
import kotlin.math.abs

/**
 * 实时变声悬浮窗：收起是小球（颜色=运行状态，字=当前模式），展开是面板：
 * 性能（CPU/温度/内存/进程/断流）· 三模式切换 · 当前模式预设 · 启动/停止 · 耳返；单击悬浮球展开/收起，双击打开 App，长按关闭悬浮窗。
 * 操作经 MainViewModel.current（App 进程在就能用；Activity 被回收时提示打开 App）。
 */
class LiveFloatService : Service() {
    companion object {
        private const val CH = "micmask_live_float"; private const val NID = 0xA772
        @Volatile var running = false; private set
        fun toggle(ctx: Context, on: Boolean) {
            val i = Intent(ctx, LiveFloatService::class.java).setAction(if (on) "show" else "hide")
            runCatching { ctx.startService(i) }.onFailure { L.w("LiveFloatService：${it.message}") }
        }
        private const val ACCENT = 0xFF3482FF.toInt()
        private const val RING_OFF = 0x66FFFFFF
        val LOOK_KEYS = setOf("lf_ball_dp", "lf_ball_alpha", "lf_panel_scale", "lf_panel_alpha", "lf_autohide", "lf_panel_w", "lf_panel_h")
        private const val RING_BUSY = 0xFFFF9F0A.toInt()
        /** round5：麦克风临时静音中（色环 + 角标 + 按钮同色） */
        private const val MUTE_RED = 0xFFE5484D.toInt()
    }

    private val h = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var root: LinearLayout? = null
    private lateinit var lp: WindowManager.LayoutParams
    private var expanded = false
    private lateinit var ball: android.widget.FrameLayout
    private lateinit var ring: GradientDrawable
    private var muteBadge: TextView? = null
    private var dockRight = false
    private var homeY = 0
    /** 外观（设置页可调）：悬浮球直径 dp、悬浮球透明度、控制窗缩放、控制窗透明度 */
    private var ballDp = 45; private var ballAlpha = 0.9f; private var ps = 0.85f; private var panelAlpha = 1f
    private fun sdp(v: Int) = (v * ps * resources.displayMetrics.density).toInt()
    private val prefL = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, k ->
        if (k != null && k in LOOK_KEYS) h.post { if (root != null) { val ex = expanded; remove(); add(); running = true; if (ex) setExpanded(true) } }
    }
    private lateinit var panel: LinearLayout
    private lateinit var stat: TextView
    private lateinit var modeRow: LinearLayout
    private lateinit var presetRow: LinearLayout
    private lateinit var presetHead: LinearLayout
    /** after-211：AI 模式开了「后期」时，在音色下面列出对应普通变声 / 声卡的预设 */
    private lateinit var postRow: LinearLayout
    private lateinit var postWrap: LinearLayout
    /** 悬浮窗「指定应用送麦」行（开关 + 选择应用） */
    private lateinit var appCapRow: LinearLayout
    /** 悬浮窗「音乐场景预设」行（语音场景预设） */
    private lateinit var sfxPsRow: LinearLayout
    private lateinit var musicHead: LinearLayout
    private lateinit var sfxFxHead: LinearLayout
    private lateinit var sfxFxRow: LinearLayout
    private lateinit var localFxHead: LinearLayout
    private lateinit var localFxRow: LinearLayout
    private lateinit var sfxTopHead: LinearLayout
    private var lastSfxFxKey = ""
    private var lastLocalFxKey = ""
    private var lastSfxTopKey = ""
    private var appCapPicker: View? = null
    private var lastAppCapKey = ""
    private var lastSfxPsKey = ""
    private var lastPostKey = ""
    /** 普通模式（无 Shizuku）录播按钮：按住录音，松手转换并外放，上滑取消 */
    private lateinit var recBtn: TextView
    private lateinit var playBtn: TextView
    private lateinit var recRow: LinearLayout
    private lateinit var sfxRow: LinearLayout
    /** 「音效包」小标题和上下间隔：音效包全部关闭（且没在放音效）时连同 sfxRow 一起隐藏，不留空白（2.1.1-alpha.27） */
    private val sfxHead = ArrayList<View>()
    private var lastSfxKey = ""
    private var lastPresetKey = ""
    /** 悬浮窗场景预设：当前选中的分组（"" = 还没选过，默认第一个分组） */
    private var presetGroupSel = ""
    private var lastStatT = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // round5：intent == null = 进程被杀后系统按 sticky 重建服务。用户没打开 App，不自己弹悬浮球；lf_on 不动，打开 App 时 restoreLiveFloat 照常恢复
        if (intent == null) {
            L.note(applicationContext, "悬浮窗服务被系统重建，已忽略（flags=$flags startId=$startId）")
            stopSelf(); return START_NOT_STICKY
        }
        I18n.init(applicationContext)
        if (intent.action == "hide") { Prefs.main(applicationContext).edit().putBoolean("lf_on", false).apply(); remove(); stopSelf(); return START_NOT_STICKY }
        // 不单独发通知：悬浮窗可见时进程本身算前台可感知；变声时由 LiveService 的常驻通知提供「开启悬浮窗」
        runCatching { getSystemService(NotificationManager::class.java).deleteNotificationChannel(CH) }
        if (root == null) {
            if (!FloatingPlayService.canDraw(this)) { stopSelf(); return START_NOT_STICKY }
            add()
        }
        running = true
        return START_NOT_STICKY
    }

    override fun onDestroy() { Prefs.main(applicationContext).unregisterOnSharedPreferenceChangeListener(prefL); remove(); running = false; super.onDestroy() }

    private fun foreground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, tr("变声悬浮窗"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        val hide = PendingIntent.getService(this, 2, Intent(this, LiveFloatService::class.java).setAction("hide"), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(tr("变声悬浮窗")).setContentText(tr("点小球展开：切换模式、预设、看性能"))
            .addAction(Notification.Action.Builder(null, tr("关闭悬浮窗"), hide).build()).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(NID, n)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private val R1 = 6
    private val R2 = 16
    private fun round(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }

    private fun add() {
        wm = getSystemService(WindowManager::class.java)
        val p = Prefs.main(applicationContext)
        lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // SPLIT_TOUCH：别的 App 里正按住按钮（如长按微信录音）时，第二根手指也能点到悬浮窗
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_SPLIT_TOUCH,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; x = p.getInt("lf_x", dp(8)); y = p.getInt("lf_y", dp(200)) }

        dockRight = p.getBoolean("lf_right", false); homeY = lp.y
        ballDp = p.getInt("lf_ball_dp", 45).coerceIn(32, 80); ballAlpha = p.getFloat("lf_ball_alpha", 0.9f).coerceIn(0.2f, 1f)
        ps = p.getFloat("lf_panel_scale", 0.85f).coerceIn(0.7f, 1.5f); panelAlpha = p.getFloat("lf_panel_alpha", 1f).coerceIn(0.3f, 1f)
        lastSfxKey = ""; lastPresetKey = ""; 
        p.unregisterOnSharedPreferenceChangeListener(prefL); p.registerOnSharedPreferenceChangeListener(prefL)
        // 悬浮球 = App 图标 + 状态色环（灰=未开启，蓝=变声中，橙=AI 还在输出）
        ring = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x00000000); setStroke(dp(3), RING_OFF) }
        ball = android.widget.FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(ballDp), dp(ballDp)); alpha = ballAlpha
            background = ring; setPadding(dp(3), dp(3), dp(3), dp(3)); elevation = dp(6).toFloat()
            // 悬浮球 = 循环播放的 GIF 动图（assets/floatvid/float_ball.gif）
            addView(makeBallVideo(), android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            // round5：麦克风临时静音角标（收起成小球时也看得出在静音）
            val badge = TextView(this@LiveFloatService).apply {
                text = tr("静音"); setTextColor(Color.WHITE); textSize = 8f; typeface = Typeface.DEFAULT_BOLD; includeFontPadding = false
                gravity = Gravity.CENTER; background = round(MUTE_RED, 6); setPadding(dp(3), dp(1), dp(3), dp(1)); visibility = View.GONE
            }
            muteBadge = badge
            addView(badge, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        }
        stat = TextView(this).apply { setTextColor(0xFFAAAAAA.toInt()); textSize = 10f * ps; typeface = Typeface.MONOSPACE; text = tr("读取中…") }
        modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        presetHead = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        postRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        lastPostKey = ""
        postWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            addView(space(6))
            addView(HorizontalScrollView(this@LiveFloatService).apply { isHorizontalScrollBarEnabled = false; addView(postRow) })
        }
        recBtn = recButton()
        playBtn = playButton()
        recRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; visibility = View.GONE
            addView(recBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { topMargin = sdp(8) })
            addView(playBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = sdp(8); marginStart = sdp(6) })
        }
        sfxRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        appCapRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sfxPsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        musicHead = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sfxFxHead = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sfxFxRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        localFxHead = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        localFxRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sfxTopHead = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        // 底栏：左下性能信息（可换行，占满剩余宽度），右下缩放工具 A− / A+ / ⤡
        // 启动/停止按钮已去掉：点正在运行的模式按钮即停止；「打开 App」「关闭」改为双击 / 长按悬浮球
        val tools = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false; gravity = Gravity.END or Gravity.BOTTOM
            addView(scaleBtn("A−", -0.05f)); addView(scaleBtn("A+", 0.05f)); addView(resizeHandle())
        }
        val bottomWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false; gravity = Gravity.CENTER_VERTICAL
            addView(stat, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(tools, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        relayBottom = null
        val pw = panelW(); val ph = panelH()
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // after-211：模式行可横向滑动（窗口被拖窄时不再挤扁按钮）；默认宽 / 双击恢复仍按整行按钮宽度（fitDefaultWidth）
            addView(HorizontalScrollView(this@LiveFloatService).apply { isHorizontalScrollBarEnabled = false; isFillViewport = true
                (modeRow.parent as? ViewGroup)?.removeView(modeRow); addView(modeRow) })
            addView(recRow)
            addView(space(8)); addView(presetHead)
            addView(presetRow)
            addView(postWrap)
            addView(space(8)); addView(HorizontalScrollView(this@LiveFloatService).apply { isHorizontalScrollBarEnabled = false; addView(appCapRow) })
            addView(space(4)); addView(musicHead)
            addView(HorizontalScrollView(this@LiveFloatService).apply { isHorizontalScrollBarEnabled = false; addView(sfxPsRow) })
            addView(space(4)); addView(sfxFxHead)
            addView(HorizontalScrollView(this@LiveFloatService).apply { isHorizontalScrollBarEnabled = false; addView(sfxFxRow) })
            addView(space(4)); addView(localFxHead)
            addView(HorizontalScrollView(this@LiveFloatService).apply { isHorizontalScrollBarEnabled = false; addView(localFxRow) })
            sfxHead.clear()
            listOf(space(8), sfxTopHead, space(2)).forEach { v -> sfxHead += v; addView(v) }
            addView(sfxRow)

        }
        bodyScroll = android.widget.ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFillViewport = false; addView(body) }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            background = round(0xE61C1C1E.toInt(), 10); setPadding(sdp(12), sdp(10), sdp(12), sdp(10)); alpha = panelAlpha
            layoutParams = LinearLayout.LayoutParams(pw, ph).apply { topMargin = dp(6) }
            addView(bodyScroll, scrollLp(ph))
            addView(space(8)); addView(bottomWrap)
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = if (dockRight) Gravity.END else Gravity.START; addView(ball); addView(panel)
        }
        attachDrag(ball)
        wm.addView(root, lp)
        peeked = false
        root?.post { place(false) }
        tick(); scheduleHide()
    }

    /** after-211：默认宽度（没手动拖过 / 双击恢复默认后）至少放得下整行模式按钮（加了「后期」后 268dp 放不下，最后一个被挤扁） */
    private fun fitDefaultWidth() {
        if (resizing || Prefs.main(applicationContext).getInt("lf_panel_w", 0) > 0) return
        val p = panel.layoutParams as? LinearLayout.LayoutParams ?: return
        modeRow.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val want = minOf(maxOf(dp(268), modeRow.measuredWidth + panel.paddingLeft + panel.paddingRight), screen().first - dp(8))
        val base = minOf(dp(268), screen().first - dp(8))
        val target = maxOf(base, want)
        if (p.width != target) { p.width = target; panel.layoutParams = p; root?.post { place(true) } }
    }

    /** 悬浮球动图：assets/floatvid/float_ball.gif（API 28+ 用 ImageDecoder 播 AnimatedImageDrawable，旧系统退化成静态首帧） */
    private fun makeBallVideo(): View {
        val iv = android.widget.ImageView(this)
        iv.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
        // GIF 是方的：按圆形裁剪，正好贴合外面的圆形状态圈（API 21+）
        iv.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }
        iv.clipToOutline = true
        runCatching {
            if (Build.VERSION.SDK_INT >= 28) {
                val src = android.graphics.ImageDecoder.createSource(assets, "floatvid/float_ball")
                val dr = android.graphics.ImageDecoder.decodeDrawable(src)
                iv.setImageDrawable(dr)
                if (dr is android.graphics.drawable.AnimatedImageDrawable) dr.start()
            } else {
                assets.open("floatvid/float_ball").use { ins ->
                    val bmp = android.graphics.BitmapFactory.decodeStream(ins)
                    if (bmp != null) iv.setImageBitmap(bmp)
                }
            }
        }
        return iv
    }

    private fun space(h: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, sdp(h)) }

    /** 正在拖「⤡」缩放：期间不重排底栏；松手后 relayBottom 重排一次 */
    private var resizing = false
    private var relayBottom: (() -> Unit)? = null
    /** 右下角缩放柄：长按后拖动缩放控制窗，松手保存 */
    private var bodyScroll: android.widget.ScrollView? = null
    /** 控制窗宽高（px）：宽默认 268dp，高 0 = 随内容 */
    private fun panelW() = Prefs.main(applicationContext).getInt("lf_panel_w", 268).let { minOf(dp(it), screen().first - dp(8)) }
    private fun panelH() = Prefs.main(applicationContext).getInt("lf_panel_h", 0).let { if (it <= 0) ViewGroup.LayoutParams.WRAP_CONTENT else minOf(dp(it), screen().second - dp(80)) }
    private fun scrollLp(ph: Int) = if (ph == ViewGroup.LayoutParams.WRAP_CONTENT) LinearLayout.LayoutParams(-1, -2) else LinearLayout.LayoutParams(-1, 0, 1f)

    private var scaleToast: android.widget.Toast? = null
    /** 内容缩放：文字/按钮整体变大变小（0.7–1.5），写配置后自动重建并保持展开 */
    private fun scaleBtn(t: String, step: Float) = TextView(this).apply {
        // 纯文字图标，无按钮底：省位置，和底栏「启动/停止」同一行贴右下角
        text = t; setTextColor(0xCCFFFFFF.toInt()); textSize = 13f * ps; gravity = Gravity.CENTER; includeFontPadding = false
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        setPadding(sdp(5), sdp(6), sdp(5), sdp(6))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setOnClickListener {
            // 每次 5%，点击时短暂提示当前比例
            val n = (Math.round((ps + step) * 20) / 20f).coerceIn(0.7f, 1.5f)
            if (n != ps) Prefs.main(applicationContext).edit().putFloat("lf_panel_scale", n).apply()
            scaleToast?.cancel()
            scaleToast = android.widget.Toast.makeText(applicationContext,
                tr("内容缩放 {0}%", Math.round(n * 100)) + (if (n == ps) (if (step > 0) tr("（已最大）") else tr("（已最小）")) else ""), android.widget.Toast.LENGTH_SHORT).also { it.show() }
        }
    }

    /** 「⤡」长按后拖动：横向改宽、纵向改高，宽高比例自由；双击恢复默认 */
    private fun resizeHandle() = object : View(this) {
        // 自绘双向斜箭头：字体里的「⤡」基线/大小和 A−/A+ 不一致，永远对不齐；这里按 A 的字高居中画
        val tp = android.graphics.Paint().apply { textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 13f * ps, resources.displayMetrics) }
        val fm = tp.fontMetrics
        val capH = android.graphics.Rect().also { tp.getTextBounds("A", 0, 1, it) }.height().toFloat()
        val padV = sdp(6); val padH = sdp(5)
        val pen = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCCFFFFFF.toInt(); style = android.graphics.Paint.Style.STROKE
            strokeWidth = capH * 0.13f; strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND
        }
        override fun onMeasure(wms: Int, hms: Int) {
            setMeasuredDimension((capH + padH * 2).toInt(), (fm.descent - fm.ascent + padV * 2).toInt())
        }
        override fun onDraw(c: android.graphics.Canvas) {
            val cy = padV - fm.ascent - capH / 2; val cx = width / 2f; val r = capH / 2
            val a = r * 0.55f
            c.drawLine(cx - r, cy - r, cx + r, cy + r, pen)
            c.drawLine(cx - r, cy - r, cx - r + a, cy - r, pen); c.drawLine(cx - r, cy - r, cx - r, cy - r + a, pen)
            c.drawLine(cx + r, cy + r, cx + r - a, cy + r, pen); c.drawLine(cx + r, cy + r, cx + r, cy + r - a, pen)
        }
    }.apply {
        contentDescription = tr("调整窗口大小")
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = sdp(2) }
        var armed = false; var sx = 0f; var sy = 0f; var w0 = 0; var h0 = 0; var lastTap = 0L
        setOnClickListener {
            val now = SystemClock.uptimeMillis()
            if (now - lastTap < 350) {
                Prefs.main(applicationContext).edit().remove("lf_panel_w").remove("lf_panel_h").apply()
                // after-211：恢复默认时宽度按整行模式按钮重算（含「后期」）
                h.post { fitDefaultWidth() }
            }
            lastTap = now
        }
        setOnLongClickListener { armed = true; resizing = true; w0 = panel.width; h0 = panel.height
            parent?.requestDisallowInterceptTouchEvent(true)
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); true }
        setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; false }
                MotionEvent.ACTION_MOVE -> if (armed) {
                    val (sw, sh) = screen()
                    val dx = (e.rawX - sx).toInt() * (if (dockRight) -1 else 1)
                    val nw = (w0 + dx).coerceIn(dp(180), sw - dp(8))
                    val nh = (h0 + (e.rawY - sy).toInt()).coerceIn(dp(120), sh - dp(80))
                    val l = panel.layoutParams as LinearLayout.LayoutParams
                    if (l.width != nw || l.height != nh) {
                        l.width = nw; l.height = nh; panel.layoutParams = l
                        bodyScroll?.layoutParams = scrollLp(nh)
                    }
                    true } else false
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (armed) {
                    armed = false; resizing = false; relayBottom?.invoke()
                    val d = resources.displayMetrics.density
                    Prefs.main(applicationContext).edit().putInt("lf_panel_w", (panel.layoutParams.width / d).toInt())
                        .putInt("lf_panel_h", (panel.layoutParams.height / d).toInt()).apply()
                    root?.post { place(true) }
                    true } else false
                else -> false
            }
        }
    }

    /** 一级按钮（模式/启动停止/耳返）小圆角 R1，二级按钮（预设/音效等）胶囊 R2 */
    private fun chip(text: String, bg: Int, r: Int = R2, onLong: (() -> Unit)? = null, onClick: () -> Unit) = TextView(this).apply {
        if (onLong != null) setOnLongClickListener { onLong(); h.postDelayed({ refresh(true) }, 150); true }
        this.text = text; setTextColor(Color.WHITE); textSize = 13f * ps; gravity = Gravity.CENTER
        background = round(bg, r); setPadding(sdp(12), sdp(6), sdp(12), sdp(6))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = sdp(6) }
        setOnClickListener { onClick(); h.postDelayed({ refresh(true) }, 150) }
    }

    private fun attachDrag(v: View) {
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
        // 单击展开/收起（等双击超时才执行）；双击打开 App；长按关闭悬浮窗
        var longFired = false; var lastUp = 0L
        val dbl = android.view.ViewConfiguration.getDoubleTapTimeout().toLong()
        val singleRun = Runnable { setExpanded(!expanded) }
        val longRun = Runnable {
            longFired = true
            runCatching { v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) }
            h.post { vm()?.setLiveFloat(false) ?: toggle(applicationContext, false) }
        }
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { cancelHide(); if (peeked) unpeek(); dockAnim?.cancel(); sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; moved = false
                    longFired = false; h.postDelayed(longRun, android.view.ViewConfiguration.getLongPressTimeout().toLong()); true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - sx; val dy = e.rawY - sy
                    if (!moved && abs(dx) + abs(dy) > dp(6)) { moved = true; h.removeCallbacks(longRun) }
                    if (moved) {
                        // 展开时整个窗口一起移动，不收起；按整个窗口尺寸夹在屏内
                        val (w, hh) = screen(); val r = root
                        val rw = r?.width?.takeIf { it > 0 } ?: ball.width; val rh = r?.height?.takeIf { it > 0 } ?: ball.height
                        // 只要求悬浮球留在屏内，面板可暂时伸出屏幕；松手贴边后再整体收回屏内
                        val bw = ball.width
                        val minX = if (dockRight) -(rw - bw) else 0; val maxX = if (dockRight) w - rw else w - bw
                        val nx = (ox + dx.toInt()).coerceIn(minX, maxOf(minX, maxX)); val ny = (oy + dy.toInt()).coerceIn(0, maxOf(0, hh - rh))
                        if (nx != lp.x || ny != lp.y) { lp.x = nx; lp.y = ny; r?.let { runCatching { wm.updateViewLayout(it, lp) } } }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    h.removeCallbacks(longRun)
                    if (longFired) { /* 长按已关闭悬浮窗 */ }
                    else if (!moved) {
                        if (e.action == MotionEvent.ACTION_UP) {
                            val t = e.eventTime
                            if (t - lastUp <= dbl) { h.removeCallbacks(singleRun); lastUp = 0L; openApp() }
                            else { lastUp = t; h.postDelayed(singleRun, dbl) }
                        }
                    }
                    else {
                        // 贴边：按悬浮球中心吸到最近的左/右边
                        val (w, _) = screen()
                        val rw = root?.width?.takeIf { it > 0 } ?: ball.width
                        val cx = lp.x + if (dockRight) rw - ball.width / 2 else ball.width / 2
                        dockRight = cx > w / 2
                        homeY = lp.y
                        root?.gravity = if (dockRight) Gravity.END else Gravity.START
                        Prefs.main(applicationContext).edit().putBoolean("lf_right", dockRight).putInt("lf_y", homeY).apply()
                        root?.post { place(true) }
                    }
                    scheduleHide()
                    true
                }
                else -> false
            }
        }
    }

    // 收起几秒后半隐藏到屏幕边缘，碰一下恢复
    private var peeked = false
    private val hideRun = Runnable { peek() }
    private fun autoHide() = Prefs.main(applicationContext).getBoolean("lf_autohide", true)
    private fun cancelHide() = h.removeCallbacks(hideRun)
    private fun scheduleHide() { cancelHide(); if (!expanded && autoHide()) h.postDelayed(hideRun, 3000) }
    private fun peek() {
        val r = root ?: return
        if (expanded || peeked) return
        peeked = true
        val (w, _) = screen()
        val bw = ball.width
        val tx = if (dockRight) w - bw / 2 else -bw / 2
        dockAnim?.cancel()
        val x0 = lp.x
        dockAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240; interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { a -> lp.x = (x0 + (tx - x0) * (a.animatedValue as Float)).toInt(); if (root != null) runCatching { wm.updateViewLayout(r, lp) } }
            start()
        }
        ball.animate().alpha(ballAlpha * 0.55f).setDuration(240).start()
    }
    private fun unpeek() {
        peeked = false
        ball.animate().alpha(ballAlpha).setDuration(150).start()
        place(true)
    }

    private fun setExpanded(on: Boolean) {
        expanded = on
        cancelHide(); if (peeked) { peeked = false; ball.alpha = ballAlpha }
        panel.visibility = if (on) View.VISIBLE else View.GONE
        panel.alpha = 0f; if (on) panel.animate().alpha(1f).setDuration(160).start()
        refresh(true)
        root?.post { place(false) }
        scheduleHide()
    }

    /** 屏幕可用尺寸（像素） */
    private fun screen(): Pair<Int, Int> =
        if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds.let { it.width() to it.height() }
        else resources.displayMetrics.let { it.widthPixels to it.heightPixels }

    private var dockAnim: android.animation.ValueAnimator? = null
    /** 贴边 + 夹在屏幕内：靠右时整个窗口右对齐（面板往左展开），展开放不下就往上挪，收起回原位 */
    private fun place(animate: Boolean) {
        val r = root ?: return
        val (w, hh) = screen()
        val rw = if (r.width > 0) r.width else ball.width
        val rh = if (r.height > 0) r.height else ball.height
        val tx = if (dockRight) maxOf(0, w - rw) else 0
        val ty = (if (expanded) homeY else homeY).coerceIn(0, maxOf(0, hh - rh))
        dockAnim?.cancel()
        if (!animate) { lp.x = tx; lp.y = ty; runCatching { wm.updateViewLayout(r, lp) }; return }
        val x0 = lp.x; val y0 = lp.y
        dockAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220; interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { a -> val f = a.animatedValue as Float
                lp.x = (x0 + (tx - x0) * f).toInt(); lp.y = (y0 + (ty - y0) * f).toInt()
                if (root != null) runCatching { wm.updateViewLayout(r, lp) } }
            start()
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig); root?.post { place(false) }
    }

    // AI 变声时快速轮询输出状态，给色环上色
    private var outVoiced = false
    private var lastClip = false
    private val fast = object : Runnable { override fun run() {
        val st = vm()?.state?.value
        val ai = (st?.liveOn == true) && st.liveMode == 0
        outVoiced = ai && (MicInjector.outState()?.let { it.first in 0..250 } ?: false)
        paintRing(st?.liveOn == true)
        val clip = expanded && (st?.recording == true || st?.qqPlaying == true)
        if (clip || clip != lastClip) paintRec(st)
        lastClip = clip
        h.postDelayed(this, if (ai) 120 else if (clip) 200 else 600)
    } }
    private fun paintRing(on: Boolean) {
        val muted = on && MicInjector.liveOn && MicInjector.micMuted
        ring.setStroke(dp(3), when { muted -> MUTE_RED; outVoiced -> RING_BUSY; on -> ACCENT; else -> RING_OFF })
        muteBadge?.visibility = if (muted) View.VISIBLE else View.GONE
    }

    private fun vm(): MainViewModel? = MainViewModel.current

    private fun openApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    private val loop = object : Runnable { override fun run() { refresh(false); h.postDelayed(this, 1000) } }
    private fun tick() { h.post(loop); h.post(fast) }

    private fun refresh(force: Boolean) {
        if (root == null) return
        val vm = vm()
        val st = vm?.state?.value
        val on = st?.liveOn == true
        // 普通模式（无 Shizuku、未在变声）：悬浮窗换成录播 UI —— 模式只有 AI/普通，按住录音松手转换外放
        val speaker = st?.speakerMode == true && !on
        val mode = (st?.liveMode ?: 0).let { if (speaker) minOf(it, 1) else it }
        paintRing(on)
        if (!expanded) return
        // 性能：每秒一次
        val now = System.currentTimeMillis()
        if (force || now - lastStatT >= 900) { lastStatT = now; stat.text = statText() }
        // 模式按钮
        modeRow.removeAllViews()
        recRow.visibility = if (speaker) View.VISIBLE else View.GONE
        if (speaker) {
            // AI 变声 / 普通变声 已移除：外放录播模式不再提供模式切换
            paintRec(st)
        } else {
            // 只剩虚拟声卡：模式行只有一个「声卡」按钮（依赖 Shizuku 注入，未授权时不显示）
            if (runCatching { com.taocrypt.micmask.inject.MicInjector.shizukuGranted() }.getOrDefault(false)) {
                val sel = st != null && mode == 2
                modeRow.addView(chip(if (on && sel) "■ " + tr("声卡") else tr("声卡"), if (on && sel) ACCENT else if (sel) 0x553482FF else 0x33FFFFFF, R1) {
                    if (vm == null) openApp() else vm.toggleLive()
                })
            }
        }
        if (!speaker) {
            // 耳返（放在声卡后面）：只写「耳返」，颜色标识开关；戴耳机用，外放会啸叫
            val mon = st?.liveMonitor == true
            modeRow.addView(chip(tr("耳返"), if (mon) ACCENT else 0x33FFFFFF, R1) { if (vm == null) openApp() else vm.requestLiveMonitor(!mon, fromFloat = true) })
            // 降噪（通话录音源，带回声消除/降噪）：变声中切换会自动重启一次
            val aec = st?.liveAec == true
            modeRow.addView(chip(tr("降噪"), if (aec) ACCENT else 0x33FFFFFF, R1) { if (vm == null) openApp() else vm.toggleLiveAecAnywhere() })
            // round5：麦克风临时静音（只在注入变声中显示）：人声置零，音效包 / 本地音频照常送出；停止变声自动复位
            if (on && MicInjector.liveOn) {
                val muted = MicInjector.micMuted
                modeRow.addView(chip(if (muted) tr("已静音") else tr("静音"), if (muted) MUTE_RED else 0x33FFFFFF, R1) { toggleMute() })
            }
        }
        fitDefaultWidth()
        // 语音包。round5：播放 / 停止只改按钮文字和颜色，不再整栏重建——以前每次开始 / 结束播放都 removeAllViews 重建，
        // 各分组的横向滚动和面板的纵向滚动都被重置回开头（用户看到的「播放后悬浮窗位置重置」）。素材 / 分组变化需要重建时也先记下滚动位置再恢复。
        val sk = "${st?.sounds?.joinToString(",") { it.id }}|${st?.packsOff}|${vm != null}"
        if (force || sk != lastSfxKey) {
            if (sk != lastSfxKey || sfxChips.isEmpty()) {
                lastSfxKey = sk
                rebuildSfx(vm, st)
            }
        }
        paintSfx(st)
        paintSfxTop()
        paintAppCap(vm, st)
        paintSfxPresets(vm, st)
        paintSfxFxPresets(vm, st)
        paintLocalFxPresets(vm, st)
        // 预设：仅在模式/选中变化时重建 —— 跟 App 场景预设页一致：左边分组竖排（最上面「原声」），右边当前分组的预设竖着排
        val sel = (if (mode == 2) st?.fxCardPreset else st?.fxPreset).orEmpty()
        val mine = st?.userPresets?.get(2).orEmpty()
        val pGroups = mine.filter { it.group.isNotBlank() }.groupBy { it.group }
        val pUngrouped = mine.filter { it.group.isBlank() }
        val pGroupNames = buildList {
            val rest = pGroups.keys.filter { g -> g !in st?.userGroups.orEmpty() }.sorted()
            (st?.userGroups.orEmpty() + rest).distinct().forEach { add(it) }
            if (pUngrouped.isNotEmpty()) add("__none__")
        }
        val pCur = if (presetGroupSel in pGroupNames) presetGroupSel else (pGroupNames.firstOrNull() ?: "__none__")
        val presetCollapsed = Prefs.main(applicationContext).getBoolean("lf_preset_collapsed", false)
        val key = "$mode|$sel|$pCur|${st?.gridLayout}|$presetCollapsed|${mine.joinToString(",") { it.name + ":" + it.group }}|${st?.userGroups?.joinToString(",")}"
        if (force || key != lastPresetKey) {
            lastPresetKey = key
            presetRow.removeAllViews()
            // 标题栏：整条大控件可点切换折叠/展开（右侧挂 ▦ 网格 / ☰ 列表）
            val gl = st?.gridLayout == true
            buildSectionHead(presetHead, "场景预设", presetCollapsed, "lf_preset_collapsed") { h ->
                h.addView(TextView(this).apply {
                    text = if (gl) tr("▦ 网格") else tr("☰ 列表")
                    setTextColor(ACCENT); textSize = 11.5f * ps
                    setPadding(sdp(6), 0, sdp(2), 0)
                    setOnClickListener { vm?.setGridLayout(!gl) }
                })
            }
            presetRow.visibility = if (presetCollapsed) View.GONE else View.VISIBLE
            if (vm == null || st == null) { presetRow.addView(chip(tr("先打开 App"), 0x33FFFFFF) { openApp() }); return }
            fun colChip(t: String, on: Boolean, cb: () -> Unit): TextView {
                val c = chip(t, if (on) ACCENT else 0x33FFFFFF) { cb() }
                (c.layoutParams as? LinearLayout.LayoutParams)?.bottomMargin = sdp(4)
                return c
            }
            // 左列：分组竖排（原声固定在最上面，不是分组）
            val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            left.addView(colChip(tr(cardPresets[0].first), sel == cardPresets[0].first) { vm.applyFxPreset(2, cardPresets[0].first, cardPresets[0].second) })
            pGroupNames.forEach { g ->
                left.addView(colChip(if (g == "__none__") tr("未分组") else g, pCur == g) { presetGroupSel = g })
            }
            presetRow.addView(left)
            // 右列：当前分组的预设（▦ 网格 = 两列网格；☰ 列表 = 单列竖排）
            val items = if (pCur == "__none__") pUngrouped else pGroups[pCur].orEmpty()
            if (st.gridLayout) {
                val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                items.chunked(2).forEach { rowItems ->
                    val rowL = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    rowItems.forEach { p ->
                        val c = chip(p.name, if (p.name == sel) ACCENT else 0x33FFFFFF) { vm.applyUserPreset(p) }
                        val lp = c.layoutParams as LinearLayout.LayoutParams
                        lp.width = 0; lp.weight = 1f; lp.marginEnd = sdp(4)
                        rowL.addView(c)
                    }
                    if (rowItems.size == 1) rowL.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
                    right.addView(rowL, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = sdp(4) })
                }
                if (pGroupNames.isNotEmpty() || items.isNotEmpty()) presetRow.addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            } else {
                val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                items.forEach { p -> right.addView(colChip(p.name, p.name == sel) { vm.applyUserPreset(p) }) }
                if (pGroupNames.isNotEmpty() || items.isNotEmpty()) presetRow.addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
        }
    }

    /** 可折叠分区标题栏：整条大控件可点切换折叠/展开；[extra] 可在右侧再挂按钮（如 ▦ 网格） */
    private fun buildSectionHead(head: LinearLayout, title: String, collapsed: Boolean, prefKey: String, extra: ((LinearLayout) -> Unit)? = null) {
        head.removeAllViews()
        head.background = round(0x26FFFFFF, 10)
        head.setPadding(sdp(6), sdp(4), sdp(6), sdp(4))
        head.setOnClickListener {
            Prefs.main(applicationContext).edit().putBoolean(prefKey, !collapsed).apply()
            refresh(true)
        }
        head.addView(TextView(this).apply {
            text = (if (collapsed) "▸ " else "▾ ") + tr(title)
            setTextColor(0xFFDDDDDD.toInt()); textSize = 11.5f * ps
        })
        head.addView(TextView(this).apply {
            text = if (collapsed) tr("展开") else tr("收起")
            setTextColor(ACCENT); textSize = 11f * ps
            setPadding(sdp(6), 0, 0, 0)
        })
        head.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        extra?.invoke(head)
    }

    private fun toggleMute() {
        val want = !MicInjector.micMuted
        Thread {
            val err = MicInjector.setMicMute(want)
            h.post {
                if (err != null) android.widget.Toast.makeText(applicationContext, tr("静音失败：{0}", err), android.widget.Toast.LENGTH_SHORT).show()
                else android.widget.Toast.makeText(applicationContext, if (want) tr("麦克风已静音：对方听不到你说话，音效和本地音频照常播放") else tr("已取消静音"), android.widget.Toast.LENGTH_SHORT).show()
                paintRing(vm()?.state?.value?.liveOn == true); refresh(true)
            }
        }.start()
    }

    /** 音效包按钮：id → 按钮（播放状态变化时就地改字改色） */
    private val sfxChips = LinkedHashMap<String, Pair<TextView, String>>()
    private var sfxStop: View? = null
    /** 各分组横向滚动位置（按分组名记，重建 / 重新挂窗后恢复） */
    private val sfxScrollX = HashMap<String, Int>()
    private val sfxScrolls = HashMap<String, HorizontalScrollView>()

    private fun rebuildSfx(vm: MainViewModel?, st: UiState?) {
        sfxScrolls.forEach { (k, v) -> sfxScrollX[k] = v.scrollX }
        val y = bodyScroll?.scrollY ?: 0
        sfxRow.removeAllViews(); sfxChips.clear(); sfxScrolls.clear(); sfxStop = null
        sfxHead.forEach { it.visibility = View.VISIBLE }; sfxRow.visibility = View.VISIBLE
        if (vm == null || st == null) return
        if (st.sounds.isEmpty()) sfxRow.addView(chip(tr("去 App 导入素材"), 0x33FFFFFF) { openApp() })
        val stopWrap = LinearLayout(this).apply { setPadding(0, sdp(2), 0, sdp(2)); visibility = View.GONE
            addView(chip(tr("■ 停止音效"), 0xFFE5484D.toInt()) { vm()?.stopSound() }) }
        sfxStop = stopWrap; sfxRow.addView(stopWrap)
        // 按分组展示：每组一个小标题 + 一行横向滚动
        st.sounds.filter { it.pack !in st.packsOff }.groupBy { it.pack }.forEach { (pack, list) ->
            val title = when (pack) { SoundBoard.PACK_FX -> tr("预设音效"); SoundBoard.PACK_LOCAL -> tr("本地音频"); else -> pack }
            sfxRow.addView(TextView(this).apply { text = "▍$title"; setTextColor(0xFFBBBBBB.toInt()); textSize = 10.5f * ps; setPadding(0, sdp(4), 0, sdp(3)) })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            list.forEach { so ->
                val c = chip(so.name, 0x33FFFFFF, onLong = { vm()?.playSoundSpeaker(so.id) }) { vm()?.playSound(so.id) }
                sfxChips[so.id] = c to so.name; row.addView(c)
            }
            val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) }
            sfxScrolls[pack] = hs
            sfxRow.addView(hs)
            sfxScrollX[pack]?.let { x -> hs.post { hs.scrollTo(x, 0) } }
        }
        bodyScroll?.let { b -> b.post { b.scrollTo(0, y) } }
    }

    private fun paintSfx(st: UiState?) {
        val playing = st?.sfxPlaying
        sfxChips.forEach { (id, p) ->
            val (c, name) = p; val on = id == playing
            val t = (if (on) "▶ " else "") + name
            if (c.text.toString() != t) { c.text = t; c.background = round(if (on) ACCENT else 0x33FFFFFF, R2) }
        }
        sfxStop?.visibility = if (playing != null) View.VISIBLE else View.GONE
        if (st != null) {
            // 音效包全部关闭：整栏（小标题 + 间隔 + 内容）隐藏；开任一包或正在放音效时恢复显示
            val hide = st.sounds.isNotEmpty() && st.sounds.none { it.pack !in st.packsOff } && playing == null
            sfxHead.forEach { it.visibility = if (hide) View.GONE else View.VISIBLE }
            val col = Prefs.main(applicationContext).getBoolean("lf_sfx_collapsed", false)
            sfxRow.visibility = if (hide || col) View.GONE else View.VISIBLE
        }
    }

    /** 悬浮窗：指定应用送麦开关 + 选择应用 */
    private fun paintAppCap(vm: MainViewModel?, st: UiState?) {
        if (!::appCapRow.isInitialized) return
        val key = "${st?.appCapOn}|${st?.appCapPkg}|${st?.appCapLabel}|${vm != null}"
        if (key == lastAppCapKey && appCapRow.childCount > 0) return
        lastAppCapKey = key
        appCapRow.removeAllViews()
        if (vm == null || st == null) {
            appCapRow.addView(chip(tr("指定应用送麦：先打开 App"), 0x33FFFFFF) { openApp() })
            return
        }
        val on = st.appCapOn
        appCapRow.addView(chip(if (on) "■ " + tr("指定应用送麦") else tr("指定应用送麦"), if (on) ACCENT else 0x33FFFFFF, R1) {
            if (!on && st.appCapPkg.isEmpty()) android.widget.Toast.makeText(applicationContext, tr("先选应用"), android.widget.Toast.LENGTH_SHORT).show()
            else vm.setAppCapOn(!on)
        })
        val lab = if (st.appCapPkg.isEmpty()) tr("选择应用") else tr("应用：{0}", st.appCapLabel.ifBlank { st.appCapPkg })
        appCapRow.addView(chip(lab, 0x33FFFFFF, R1) { showAppPicker() })
    }

    /** 悬浮窗：选择语音场景预设（音乐场景预设）；标题栏可折叠 */
    private fun paintSfxPresets(vm: MainViewModel?, st: UiState?) {
        if (!::sfxPsRow.isInitialized) return
        val col = Prefs.main(applicationContext).getBoolean("lf_musicps_collapsed", false)
        val key = "${st?.sfxPresets?.joinToString(",") { it.name }}|${st?.sfxPresetCur}|${vm != null}|$col"
        if (key == lastSfxPsKey && sfxPsRow.childCount > 0) return
        lastSfxPsKey = key
        buildSectionHead(musicHead, "音乐场景预设", col, "lf_musicps_collapsed")
        sfxPsRow.removeAllViews()
        if (vm == null || st == null) { sfxPsRow.addView(chip(tr("先打开 App"), 0x33FFFFFF) { openApp() }); sfxPsRow.visibility = if (col) View.GONE else View.VISIBLE; return }
        st.sfxPresets.forEach { p ->
            val t = p.name
            sfxPsRow.addView(chip(t, if (p.name == st.sfxPresetCur) ACCENT else 0x33FFFFFF) { vm.applySfxPreset(p) })
        }
        sfxPsRow.visibility = if (col) View.GONE else View.VISIBLE
    }

    /** 悬浮窗：音效场景预设（音效包 tab 的 fxpresets_sfx）；标题栏可折叠 */
    private fun paintSfxFxPresets(vm: MainViewModel?, st: UiState?) {
        if (!::sfxFxRow.isInitialized) return
        val col = Prefs.main(applicationContext).getBoolean("lf_sfxfx_collapsed", false)
        val key = "${st?.sfxFxPresets?.joinToString(",") { it.name }}|${st?.sfxKxName}|${vm != null}|$col"
        if (key == lastSfxFxKey && sfxFxRow.childCount > 0) return
        lastSfxFxKey = key
        buildSectionHead(sfxFxHead, "音效场景预设", col, "lf_sfxfx_collapsed")
        sfxFxRow.removeAllViews()
        if (vm == null || st == null) { sfxFxRow.addView(chip(tr("先打开 App"), 0x33FFFFFF) { openApp() }); sfxFxRow.visibility = if (col) View.GONE else View.VISIBLE; return }
        sfxFxRow.addView(chip(tr("原声"), if (st.sfxKxName.isEmpty()) ACCENT else 0x33FFFFFF) { vm.clearSfxKx() })
        st.sfxFxPresets.forEach { p ->
            sfxFxRow.addView(chip(p.name, if (st.sfxKxName.isNotEmpty() && p.kxName == st.sfxKxName) ACCENT else 0x33FFFFFF) { vm.applySfxFxPreset(false, p) })
        }
        sfxFxRow.visibility = if (col) View.GONE else View.VISIBLE
    }

    /** 悬浮窗：音频场景预设（本地音频 tab 的 fxpresets_local）；标题栏可折叠 */
    private fun paintLocalFxPresets(vm: MainViewModel?, st: UiState?) {
        if (!::localFxRow.isInitialized) return
        val col = Prefs.main(applicationContext).getBoolean("lf_localfx_collapsed", false)
        val key = "${st?.localFxPresets?.joinToString(",") { it.name }}|${st?.localKxName}|${vm != null}|$col"
        if (key == lastLocalFxKey && localFxRow.childCount > 0) return
        lastLocalFxKey = key
        buildSectionHead(localFxHead, "音频场景预设", col, "lf_localfx_collapsed")
        localFxRow.removeAllViews()
        if (vm == null || st == null) { localFxRow.addView(chip(tr("先打开 App"), 0x33FFFFFF) { openApp() }); localFxRow.visibility = if (col) View.GONE else View.VISIBLE; return }
        localFxRow.addView(chip(tr("原声"), if (st.localKxName.isEmpty()) ACCENT else 0x33FFFFFF) { vm.clearLocalKx() })
        st.localFxPresets.forEach { p ->
            localFxRow.addView(chip(p.name, if (st.localKxName.isNotEmpty() && p.kxName == st.localKxName) ACCENT else 0x33FFFFFF) { vm.applySfxFxPreset(true, p) })
        }
        localFxRow.visibility = if (col) View.GONE else View.VISIBLE
    }

    /** 悬浮窗：音效包分区标题栏（可折叠） */
    private fun paintSfxTop() {
        if (!::sfxTopHead.isInitialized) return
        val col = Prefs.main(applicationContext).getBoolean("lf_sfx_collapsed", false)
        val key = col.toString()
        if (key == lastSfxTopKey && sfxTopHead.childCount > 0) return
        lastSfxTopKey = key
        buildSectionHead(sfxTopHead, "音效包", col, "lf_sfx_collapsed")
    }

    /** 悬浮窗选择「指定应用送麦」的应用：扫桌面应用，弹一个可滚动列表窗口 */
    private fun showAppPicker() {
        if (vm() == null) { openApp(); return }
        if (appCapPicker != null) return
        Thread {
            val list = runCatching {
                val pm = packageManager
                val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                pm.queryIntentActivities(i, 0).mapNotNull { it.activityInfo?.applicationInfo }
                    .distinctBy { it.packageName }
                    .map { Triple(it.packageName, it.loadLabel(pm).toString(), it.uid) }
                    .sortedBy { it.second.lowercase() }
            }.getOrDefault(emptyList())
            h.post { showAppPickerUi(list) }
        }.start()
    }

    private fun showAppPickerUi(apps: List<Triple<String, String, Int>>) {
        if (appCapPicker != null) return
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = round(0xF01C1C1E.toInt(), 16)
            setPadding(sdp(12), sdp(10), sdp(12), sdp(10)) }
        col.addView(TextView(this).apply { text = tr("选择要送麦的应用"); setTextColor(Color.WHITE); textSize = 14f * ps
            typeface = Typeface.DEFAULT_BOLD; setPadding(0, 0, 0, sdp(6)) })
        val items = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (apps.isEmpty()) items.addView(TextView(this).apply { text = tr("没有可选应用"); setTextColor(0xFFAAAAAA.toInt()); textSize = 13f * ps; setPadding(sdp(4), sdp(8), 0, sdp(8)) })
        apps.forEach { (pkg, label, _) ->
            items.addView(TextView(this).apply {
                text = label; setTextColor(0xFFEEEEEE.toInt()); textSize = 13f * ps
                setPadding(sdp(4), sdp(8), sdp(4), sdp(8))
                setOnClickListener { vm()?.setAppCapPkg(pkg, label); closeAppPicker() }
            })
        }
        val sc = android.widget.ScrollView(this).apply { addView(items) }
        col.addView(sc, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        col.addView(chip(tr("取消"), 0x33FFFFFF, R1) { closeAppPicker() })
        val lp2 = WindowManager.LayoutParams(
            (screen().first * 0.9f).toInt(),
            (screen().second * 0.7f).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.CENTER }
        runCatching { wm.addView(col, lp2) }.onSuccess { appCapPicker = col }
    }

    private fun closeAppPicker() {
        val v = appCapPicker ?: return
        appCapPicker = null
        runCatching { wm.removeViewImmediate(v) }
    }

    private fun paintRec(st: UiState?) {
        if (!::recBtn.isInitialized) return
        val rec = st?.recording == true; val playing = st?.qqPlaying == true
        recBtn.text = when {
            st == null -> tr("先打开 App")
            recCancel -> tr("松开取消")
            rec -> tr("录音中 %d:%02d").format(st.recElapsedMs / 60000, st.recElapsedMs / 1000 % 60)
            else -> tr("按住 录一句")
        }
        recBtn.background = round(when { recCancel -> 0xFFE5484D.toInt(); rec -> ACCENT; else -> 0x33FFFFFF }, R2)
        if (::playBtn.isInitialized) {
            val has = st?.qqPendingName != null && !rec
            playBtn.text = if (playing) "■" else "▶"
            playBtn.alpha = if (has || playing) 1f else 0.35f
            playBtn.background = round(if (playing) ACCENT else 0x33FFFFFF, R2)
        }
    }

    private var recCancel = false
    /** 普通模式悬浮窗：手动播放/停止最近一次转换结果 */
    private fun playButton() = TextView(this).apply {
        setTextColor(Color.WHITE); textSize = 14f * ps; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
        setPadding(sdp(16), sdp(12), sdp(16), sdp(12)); text = "▶"
        setOnClickListener {
            cancelHide()
            val vm = vm(); val st = vm?.state?.value
            when {
                vm == null || st == null -> openApp()
                st.qqPlaying -> vm.stopQqLoop()
                else -> android.widget.Toast.makeText(applicationContext, tr("还没有录音，先按住录一句"), android.widget.Toast.LENGTH_SHORT).show()
            }
            h.postDelayed({ paintRec(vm()?.state?.value) }, 80); scheduleHide()
        }
    }
    private fun recButton() = TextView(this).apply {
        setTextColor(Color.WHITE); textSize = 14f * ps; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
        setPadding(sdp(12), sdp(12), sdp(12), sdp(12))
        setOnClickListener { cancelHide(); openApp() }
    }

    private fun statText(): String {
        val am = getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val avail = mi.availMem / (1 shl 20); val total = mi.totalMem / (1 shl 20)
        val bat = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val ss = if (MicInjector.liveOn) MicInjector.sysStat() else null
        val cpu = ss?.cpu?.takeIf { it >= 0 }?.let { "%.0f%%".format(it) } ?: "—"
        val temp = ss?.temp?.takeIf { it > 0 }?.let { "%.0f℃".format(it) } ?: if (bat > 0) tr("电池%.0f℃").format(bat / 10f) else "—"
        val rss = ss?.rssMb?.takeIf { it > 0 }?.let { "${it}M" } ?: "—"
        // 一行显示：段内不断行（不换行空格），宽度不够时才在段与段之间换行
        val segs = mutableListOf("CPU $cpu", temp, tr("内存 %.1f/%.1fG").format(avail / 1024f, total / 1024f) + if (mi.lowMemory) " ⚠" else "")
        if (ss != null) { segs += tr("进程 {0}", rss); segs += tr("断流 {0}", ss.underruns) } else segs += tr("未开始变声")
        // 每段内部用不换行空格 + 词连接符（U+2060）粘住，只在段与段之间换行，避免「进/程624M」这种拆字
        return segs.joinToString("  ") { seg -> seg.replace(' ', '\u00A0').toList().joinToString("\u2060") }
    }

    private fun remove() {
        closeAppPicker()
        h.removeCallbacksAndMessages(null)
        root?.let { runCatching { wm.removeViewImmediate(it) } }
        root = null; running = false
    }
}
