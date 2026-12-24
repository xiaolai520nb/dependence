package com.taocrypt.micmask

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import micmask.core.Wav
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private typealias FxChain = com.taocrypt.micmask.inject.FxChain
const val GAIN_MIN = -24f
const val GAIN_MAX = 24f

class MainViewModel(app: Application) : AndroidViewModel(app) {

    companion object {
        /** phone15：音色导出包里的说明文件名 */
        const val VOICE_MANIFEST = "micmask-voice.json"
        /** 测速配置口径代号（与 RvcCalSettings 的 s3 / RvcTuner.CAL_LOGIC_PINNED 同步变）；变了启动时清一次旧测速摘要 */
        const val CAL_EPOCH = "s3-cal2"
        /** latency-help：高级设置「显示延迟数值」 */
        const val KEY_SHOW_LAT_NUM = "show_latency_num"
        /** 文件变声最长时长（秒）：整段推理内存随时长涨，超了解码前就拦 */
        const val MAX_FILE_SEC = 600
        /** round10 分享分流：模型文件（与原模型导入识别的一致）/ 普通音频 / 其它已知非音频后缀 */
        val SHARE_MODEL_EXT = setOf("onnx", "zip", "index", "bin", "pth")
        val SHARE_AUDIO_EXT = setOf("mp3", "wav", "m4a", "ogg", "oga", "opus", "flac", "aac", "amr", "wma", "3gp", "3ga", "mp4", "webm", "mka", "aif", "aiff", "caf", "slk", "silk")
        val SHARE_KNOWN_OTHER = setOf("txt", "json", "pdf", "apk", "jpg", "jpeg", "png", "gif", "webp", "doc", "docx", "7z", "rar")
        /** 结果历史保留条数（App 内副本，LRU） */
        const val MAX_RESULTS = 30
        @Volatile var current: MainViewModel? = null
        /** 不内置任何模型仓库：用户在设置里填自己有权使用的仓库 */
        const val DEFAULT_REPO = ""
        /** 仓库列表：新键 repos（JSON），没有就沿用 alpha41 的 repoUrls 或更早的单个 repoUrl */
        fun loadRepos(ctx: android.content.Context): List<RepoEntry> {
            val sp = Prefs.main(ctx)
            sp.getString("repos", null)?.let { js -> runCatching {
                val a = org.json.JSONArray(js)
                return (0 until a.length()).map { a.getJSONObject(it) }
                    .map { RepoEntry(it.optString("url"), it.optString("name"), it.optBoolean("on", true)) }.filter { it.url.isNotBlank() }
            } }
            val l = sp.getString("repoUrls", null)?.split('\n') ?: listOf(sp.getString("repoUrl", null).orEmpty())
            return l.map { it.trim() }.filter { it.isNotEmpty() }.distinct().map { RepoEntry(it) }
        }
        /**
         * 无障碍**自动**触发时的外放时长（秒）。
         *
         * 手动操作一律「点一次播一次」（[playPendingNow]），不用这个值。
         * 只有无障碍自动触发时才需要它：那时用户可能还没切到 QQ，
         * 得让声音多留一会儿才来得及按住说话。
         */
        const val QQ_LOOP_SEC = 12
    }

    private val ctx: Context get() = getApplication()

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var ttsEngine: TtsEngine? = null
    private var pendingSrc: Uri? = null
    private var pending16k: FloatArray? = null
        set(v) { field = v; _srcWave.value = v?.let { AudioIo.waveOf(it) } }
    /** 文件变声输入的波形缩略图 */
    private val _srcWave = MutableStateFlow<FloatArray?>(null)
    val srcWave: StateFlow<FloatArray?> = _srcWave.asStateFlow()

    private val recorder = Recorder(app)

    private val prefs = Prefs.main(ctx)

    init {
        // 外部数据目录存在但写不进（属主错乱）：每次启动记一行日志，提示只给一次
        Thread({ runCatching { ExtDirCheck.onAppStart(ctx)?.let { msg ->
            // 直接弹系统长 Toast（不走 state.toast：初始化期间别处整体 copy 状态可能把它覆盖掉，而提示只给一次）
            android.os.Handler(android.os.Looper.getMainLooper()).post { android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show() }
        } }.onFailure { L.w("外部数据目录检查失败：${it.javaClass.simpleName}: ${it.message}") } }, "ext-dir-check").start()
        // 传音：接收端注入沿用实时变声的目标应用与录音源
        com.taocrypt.micmask.link.LinkHub.init(ctx)
        // P3 快捷录音：悬浮窗录完交回的文件按调用方处理
        viewModelScope.launch { QuickRec.result.collect { r -> if (r != null) { QuickRec.result.value = null; onQuickRec(r) } } }
        // 协议修订 2（E8）：已配对设备（电脑）查看 / 切换本机音色（手机开关「允许已配对设备切换本机音色」默认关，关时根本到不了这里）
        // 第 6 轮：节点「降噪跟随本机」；请求方把本机声纹门限交给节点
        com.taocrypt.micmask.link.LinkHub.targetProvider = {
            liveTarget() to (if (_state.value.liveAec) android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION else android.media.MediaRecorder.AudioSource.MIC)
        }
        // alpha.32：shell 没有 MODIFY_AUDIO_ROUTING（ROM 不允许 Shizuku / adb 注入）→ 弹说明；之后同设备同模式点开始直接弹，不再启动注入
        com.taocrypt.micmask.inject.MicInjector.onShellNoRoute = {
            _state.value = _state.value.copy(shellNoRouteAsk = true)
        }
        // KX 未知 GUID：先把 assets/kx_drv/da 里同 guid 的 .da 找出来，随 .kx 一起下发给注入进程执行
        com.taocrypt.micmask.inject.MicInjector.daProvider = { txt -> KxDrv.daForKx(ctx, txt) }
        // alpha.32：第三方 Shizuku 兼容版。刚识别到 → 提示再点一次（下次改用自启）；自启也不行 → 弹说明
        com.taocrypt.micmask.inject.MicInjector.onShizukuCompat = { blocked ->
            _state.value = if (blocked) _state.value.copy(shizukuCompatAsk = true)
                else _state.value.copy(liveMsg = tr("检测到第三方 Shizuku 兼容版：已改用自启方式启动注入进程，请再点一次开始"))
        }
        // 外放回音（两台外放、同时开麦 → 对方声音被收进麦克风再变声送回、越来越尖）：每次变声最多提示一次，可「不再提示」
        com.taocrypt.micmask.inject.MicInjector.onEchoRisk = {
            if (prefs.getBoolean("echo_hint_off", false)) L.i("UI 外放回音提示：已设「不再提示」，不弹")
            else {
                L.i("UI 外放回音提示")
                // 弹窗只在 App 前台可见；Toast 在悬浮窗 / 后台也能看到
                _state.value = _state.value.copy(echoAsk = true, toast = tr("外放回音：对方声音被麦克风收进去再变声送回（越来越尖）。请戴耳机，或关闭耳返、调高静音门限"))
            }
        }
        com.taocrypt.micmask.inject.MicInjector.forceNormal = prefs.getBoolean("force_normal", false)
        com.taocrypt.micmask.inject.MicInjector.rootMode = prefs.getBoolean("root_mode", false)
        val privAvail = com.taocrypt.micmask.inject.MicInjector.privGranted(ctx)
        if (privAvail) {
            // 第一次检测到系统权限（刚刷模块）且没选普通模式：自动切到系统权限模式；之后以用户选择为准
            if (!prefs.contains("priv_mode") && !com.taocrypt.micmask.inject.MicInjector.forceNormal) {
                prefs.edit().putBoolean("priv_mode", true).apply()
                L.i("检测到系统权限（MODIFY_AUDIO_ROUTING 已授予），自动启用系统权限模式")
            }
            com.taocrypt.micmask.inject.MicInjector.privMode = prefs.getBoolean("priv_mode", false) && !com.taocrypt.micmask.inject.MicInjector.forceNormal
        }
        if (com.taocrypt.micmask.inject.MicInjector.rootMode && !com.taocrypt.micmask.inject.MicInjector.forceNormal && !com.taocrypt.micmask.inject.MicInjector.privMode)
            Thread { com.taocrypt.micmask.inject.MicInjector.checkRoot(); android.os.Handler(android.os.Looper.getMainLooper()).post { refreshInjectState() } }.start()
        // 进程内供音（模块 Zygisk 部分）：第一次检测到可用自动开启（白名单默认空，选了目标应用才真正生效）；之后以用户选择为准
        val zygAvail = com.taocrypt.micmask.inject.MicInjector.zygAvailable()
        if (zygAvail && !prefs.contains("zyg_mode")) {
            prefs.edit().putBoolean("zyg_mode", true).apply()
            L.i("检测到 MicMask 模块的进程内供音（Zygisk ${com.taocrypt.micmask.inject.MicInjector.zygiskVersion()}），自动开启；选择目标应用后生效")
        }
        com.taocrypt.micmask.inject.MicInjector.zygMode = prefs.getBoolean("zyg_mode", false)
        com.taocrypt.micmask.inject.MicInjector.zygTargets = prefs.getStringSet("zyg_targets", emptySet())?.toSet() ?: emptySet()
        com.taocrypt.micmask.inject.MicInjector.zygModuleMismatch?.let { L.w("MicMask 模块：$it（status: ${com.taocrypt.micmask.inject.ShmSink.status().replace('\n', ' ')}）") }
        if (com.taocrypt.micmask.inject.MicInjector.zygMode && !zygAvail) L.w("进程内供音已开启但不可用：${com.taocrypt.micmask.inject.MicInjector.zygUnavailableWhy()}，变声时回退 AudioPolicy 注入")
        if (zygAvail) Thread { com.taocrypt.micmask.inject.MicInjector.pushZygTargets()?.let { L.w("进程内供音：同步白名单失败：$it") } }.start()
        // round11：旧版选的白名单没有「加入时刻」→ 记为 0（时刻未知，按已生效处理，不提示重启；只有之后新加入且未接入的目标才提示）
        run { val m = zygAddedAt(); val miss = com.taocrypt.micmask.inject.MicInjector.zygTargets - m.keys; if (miss.isNotEmpty()) { miss.forEach { m[it] = 0L }; saveZygAddedAt(m) } }
        _state.value = _state.value.copy(zygAvail = zygAvail, zygMode = com.taocrypt.micmask.inject.MicInjector.zygMode, zygTargets = com.taocrypt.micmask.inject.MicInjector.zygTargets)
        // 2.1.4：本机所有桌面（HOME）应用 → 进程内供音硬拒绝；模块防卡开机自救：有没读过的自救事件就弹提示
        runCatching {
            val home = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME)
            com.taocrypt.micmask.inject.ZygDeny.homePkgs = ctx.packageManager.queryIntentActivities(home, android.content.pm.PackageManager.MATCH_ALL)
                .map { it.activityInfo.packageName }.filter { it != ctx.packageName }.toSet()
        }
        com.taocrypt.micmask.inject.ZygDeny.rejected(com.taocrypt.micmask.inject.MicInjector.zygTargets).takeIf { it.isNotEmpty() }
            ?.let { L.w("进程内供音：白名单里有关键系统进程，模块不会加载：${it.joinToString()}") }
        runCatching {
            val mm = com.taocrypt.micmask.inject.ModuleRescue.mode(ctx)
            _state.value = _state.value.copy(moduleMode = mm, moduleRescue = com.taocrypt.micmask.inject.ModuleRescue.pending(ctx))
            if (mm.isNotEmpty() && mm != "normal") L.w("MicMask 模块当前状态：$mm（防卡开机自救已降级，可在「设置 → 运行模式 → 模块自救」恢复）")
        }
        // round11：开着进程内供音、模块却与 App 不一致 → 启动时提示一次
        if (com.taocrypt.micmask.inject.MicInjector.zygMode) com.taocrypt.micmask.inject.MicInjector.zygModuleMismatch?.let { _state.value = _state.value.copy(toast = it) }
        com.taocrypt.micmask.inject.MicInjector.recCompat = prefs.getBoolean("rec_compat", false)
        com.taocrypt.micmask.inject.MicInjector.loadScope(prefs)
        // exitstuck：上一个 App 进程（被一键清理 / 强停）留下的注入进程是孤儿，启动时检查并清理
        com.taocrypt.micmask.inject.MicInjector.startupSweep(ctx)
        _state.value = _state.value.copy(forceNormal = com.taocrypt.micmask.inject.MicInjector.forceNormal, rootMode = com.taocrypt.micmask.inject.MicInjector.rootMode,
            privMode = com.taocrypt.micmask.inject.MicInjector.privMode, privAvail = privAvail)
        // Toast 由 ViewModel 直接用系统 Toast 弹出：App 在后台（悬浮窗操作）时也能看到
        viewModelScope.launch {
            _state.collect { st -> st.toast?.let { msg ->
                android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
                _state.value = _state.value.copy(toast = null)
            } }
        }
        _state.value = _state.value.copy(liveAec = ctx.getSharedPreferences("live", 0).getBoolean("aec", true),
            repos = loadRepos(ctx), repoUrl = loadRepos(ctx).firstOrNull { it.on }?.url ?: DEFAULT_REPO)
        migrateRoutingOnce()
        runCatching { restoreLiveFloat() }
        // 旧的独立悬浮球（FloatingPlayService）已并入变声悬浮窗：升级后若还开着就关掉
        runCatching { if (FloatingPlayService.running) FloatingPlayService.toggle(ctx, false) }

        val s = _state.value
        _state.value = s.copy(
            ttsLang = prefs.getString("ttsLang", "zh") ?: "zh",
            ttsSpeed = prefs.getFloat("ttsSpeed", 1.0f),
            ttsTemperature = prefs.getFloat("ttsTemperature", 1.0f),
            ttsTopK = prefs.getInt("ttsTopK", 15),
            ttsTopP = prefs.getFloat("ttsTopP", 1.0f),
            ttsRepetition = prefs.getFloat("ttsRepetition", 1.35f),
            qqAutoSend = prefs.getBoolean("qqAutoSend", false),
            // 默认外放：耳机通路已实测证伪（耳机麦收不到喇叭声）
            qqHeadsetMode = prefs.getBoolean("qqHeadsetMode", false),
        )
        // bind() 会先从 qq_pending.txt 恢复「上次待发送的语音」，
        // 再用 prefs 里的开关覆盖 armed（prefs 是开关的唯一真源）。
        VoiceSender.bind(ctx)
        VoiceSender.setArmedState(_state.value.qqAutoSend)
        // bind() 可能从磁盘恢复了上次合成的待发语音 → 同步进 UI，
        // 否则界面会显示「还没有待发送语音」但内部其实有（按钮点了没反应）。
        _state.value = _state.value.copy(qqPendingName = VoiceSender.pendingFile?.name)
        // ⚠️ 必须订阅播放状态：循环播放是 Handler 定时自动停的，
        // 不回调的话 UI 会一直停在「正在外放中」，「开始代发」按钮也就一直点不动。
        VoiceSender.injectTarget = prefs.getString("qqInjectTarget", null)
            ?: com.taocrypt.micmask.inject.MicInjector.DEFAULT_TARGET
        VoiceSender.applyRoute(
            if (prefs.getBoolean("qqInjectMode", false)) VoiceSender.Route.INJECT
            else if (prefs.getBoolean("qqHeadsetMode", false)) VoiceSender.Route.HEADSET
            else VoiceSender.Route.SPEAKER
        )
        _state.value = _state.value.copy(
            qqInjectMode = prefs.getBoolean("qqInjectMode", false),
            qqInjectTarget = VoiceSender.injectTarget,
        )
        refreshInjectState()
        _state.value = _state.value.copy(qqFloating = FloatingPlayService.running)
        refreshHeadsetState()
        VoiceSender.onState = { st ->
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
                _state.value = _state.value.copy(
                    qqPlaying = st == VoiceSender.State.PLAYING,
                    qqPendingName = VoiceSender.pendingFile?.name,
                    // 播放开始/结束时再读一次设备名：getRoutedDevice() 是异步解析的，
                    // 同步读会拿到「未知」。
                    qqLastOutput = VoiceSender.lastOutputName,
                    qqBlockedByHeadset = VoiceSender.lastBlockedByHeadset,
                    qqHeadsetOn = VoiceSender.hasHeadset(ctx),
                    qqHeadsetName = VoiceSender.headsetName(ctx),
                    qqInjectMsg = VoiceSender.injectMessage,
                )
            }
        }
        refreshTtsModels()
        refreshLibrary()
        // 全量包：首次启动把 APK 里的模型解包到工作目录，用户装完即用。
        // 轻量包 assets 里没有 models/，这里会立刻返回。
        startAutoImport()
        restoreLastRecording()
        ttsAutoRunIfRequested()
        viewModelScope.launch {
            recorder.state.collect { r ->
                _state.value = _state.value.copy(
                    recording = r.recording,
                    recElapsedMs = r.elapsedMs,
                    recLevel = r.level,
                    recPeakLevel = r.peakLevel,
                    recSampleRate = r.sampleRate,
                )
            }
        }
    }

    /**
     * 一次性路由迁移（版本 2）。
     *
     * 背景：v1 的默认路由是 `qqHeadsetMode = true`（"耳机当虚拟麦"），
     * 但那条路后来被实测**证伪**（耳机麦收不到喇叭声 → QQ 录成静音）。
     * 而 `getBoolean(key, false)` 遇到已存在的 key 会直接读旧值 `true`，
     * 于是**老用户升级后仍然停在已废弃的耳机模式上**，表现为"QQ 里什么声音都没有"。
     *
     * 这里做一次硬迁移：只在首次跑到 v2 时把路由重置为外放。
     * 之后用户手动改回耳机也尊重（但会在 UI 上看到"此模式 QQ 会录成静音"的警告）。
     */
    private fun queryName(u: Uri): String? = runCatching {
        ctx.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    fun refreshSounds() {
        viewModelScope.launch {
            val l = kotlinx.coroutines.withContext(Dispatchers.IO) { SoundBoard.installBuiltins(ctx); SoundBoard.list(ctx) }
            _state.value = _state.value.copy(sounds = l)
        }
    }

    fun setRepos(list: List<RepoEntry>, refresh: Boolean = false) {
        val l = list.map { it.copy(url = it.url.trim(), name = it.name.trim()) }.filter { it.url.isNotEmpty() }.distinctBy { it.url }
        val arr = org.json.JSONArray(); l.forEach { arr.put(org.json.JSONObject().put("url", it.url).put("name", it.name).put("on", it.on)) }
        val first = l.firstOrNull { it.on }?.url.orEmpty()
        prefs.edit().putString("repos", arr.toString()).putString("repoUrl", first).apply()
        _state.value = _state.value.copy(repos = l, repoUrl = first)
        if (refresh) refreshRepo(com.taocrypt.micmask.repo.RepoRefreshGate.Kind.FORCE)
    }
    fun setRepoUrl(v: String) = setRepos(listOf(RepoEntry(v.trim())))

    private fun selectMode(mode: Int) {
        val semis = if (mode == 1) _state.value.pitchSemis else 0f
        _state.value = _state.value.copy(liveMode = mode, liveSemis = semis)
        prefs.edit().putInt("live_mode", mode).apply()
        com.taocrypt.micmask.inject.MicInjector.modeLabel = listOf(tr("AI 变声"), tr("普通变声"), tr("虚拟声卡")).getOrNull(mode)
        L.i("UI 模式 → ${listOf("AI", "普通", "声卡").getOrElse(mode) { "?" }} 半音=$semis")
    }

    val magiskAlphaRisk = androidx.compose.runtime.mutableStateOf(false)
    fun dismissShellNoRoute() { _state.value = _state.value.copy(shellNoRouteAsk = false) }
    fun refreshMagiskAlphaRisk() { Thread { val r = runCatching { com.taocrypt.micmask.inject.MicInjector.magiskAlphaRisk(ctx) }.getOrDefault(false); android.os.Handler(android.os.Looper.getMainLooper()).post { magiskAlphaRisk.value = r } }.start() }
    /** 2.1.4：模块自救对话框——设置里手动打开（没有自救记录时按当前状态显示） */
    fun showModuleRescue() {
        val r = com.taocrypt.micmask.inject.ModuleRescue.rescue(ctx)
            ?: com.taocrypt.micmask.inject.ModuleRescueInfo.Rescue("", 0L, if (_state.value.moduleMode == "hard") "hard" else "soft", "unknown", "", "")
        _state.value = _state.value.copy(moduleRescue = r)
    }

    fun setQqAutoSend(v: Boolean) {
        prefs.edit().putBoolean("qqAutoSend", v).apply()
        VoiceSender.setArmedState(v)
        _state.value = _state.value.copy(qqAutoSend = v)
        L.i("QQ 语音代发 = $v（无障碍服务 running=${QqWatchService.running}）")
    }

    fun ttsModelBytes() = TtsAssetStore.modelBytes(ctx)

    private fun migrateRoutingOnce() {
        val v = prefs.getInt("routeMigrated", 0)
        if (v >= 2) return
        prefs.edit()
            .putBoolean("qqHeadsetMode", false)
            .putInt("routeMigrated", 2)
            .apply()
        L.i("路由迁移 v1->v2：qqHeadsetMode 强制置为 false（外放），原值=$v")
    }

    // ------------------------------------------------ 首次启动自动导入模型

    /**
     * 把 APK 里打包的模型解包到外部私有目录。
     *
     * 放在后台 IO 线程 —— 910 MB 的拷贝，UI 线程会直接 ANR。
     * 已存在且大小一致的文件会跳过，所以第二次启动是一瞬间的事。
     */
    private fun startAutoImport() {
        if (!TtsAssetStore.hasBundledModels(ctx)) return
        if (_state.value.importing) return

        viewModelScope.launch {
            _state.value = _state.value.copy(importing = true, importDone = 0,
                importTotal = 0, importName = tr("正在准备…"))
            val copied = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    TtsAssetStore.ensureExtractedFromAssets(ctx) { d, t, n ->
                        _state.value = _state.value.copy(
                            importDone = d, importTotal = t, importName = n)
                    }
                }.getOrElse { t ->
                    L.w("自动导入模型失败：${t.message}")
                    -1
                }
            }
            L.i("自动导入完成：copied=$copied")
            _state.value = _state.value.copy(importing = false, importName = "")
            refreshTtsModels()
            if (copied > 0) {
                _state.value = _state.value.copy(toast = tr("模型已自动导入完成（{0} 个文件）", copied))
            } else if (copied < 0) {
                _state.value = _state.value.copy(error = tr("模型自动导入失败，请检查存储空间后重试"))
            }
        }
    }

    /**
     * 从手机里选模型导入：可以选模型 zip 包，也可以直接多选那几个 .onnx/.bin。
     * 只认 ModelStore 里的四个文件名，写到内部私有目录（先写 .part 再改名）。
     */
    fun refreshQqWatchState() {
        val on = isQqWatchEnabled() || QqWatchService.running
        if (on && _state.value.qqAutoSend) VoiceSender.armed = true
        _state.value = _state.value.copy(
            qqWatchEnabled = on,
            qqPendingName = VoiceSender.pendingFile?.name,
            qqPlaying = VoiceSender.isPlaying,
        )
    }

    /** 系统「无障碍」列表里是否启用了本服务的 QQ 监听 */
    private fun isQqWatchEnabled(): Boolean {
        val want = ctx.packageName + "http://x/" + QqWatchService::class.java.name
        val want2 = ctx.packageName + "/" + QqWatchService::class.java.name
        val flat = runCatching {
            android.provider.Settings.Secure.getString(
                ctx.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            )
        }.getOrNull()
        if (flat.isNullOrBlank()) return false
        val hit = flat.split(":").any { it.equals(want2, ignoreCase = true) || it.equals(want, ignoreCase = true) }
        L.i("无障碍列表：$flat -> hit=$hit")
        return hit
    }

    /** 把刚合成好的音频设为「待发送」 */
    fun armQqPending(file: File) {
        VoiceSender.arm(file)
        _state.value = _state.value.copy(qqPendingName = file.name)
    }

    /** 刷新耳机检测结果（插拔耳机 / 连断蓝牙后调用） */
    fun refreshHeadsetState() {
        _state.value = _state.value.copy(
            qqHeadsetOn = VoiceSender.hasHeadset(ctx),
            qqHeadsetName = VoiceSender.headsetName(ctx),
        )
    }

    // ---------------- 测试版：Shizuku 麦克风注入 ----------------

    fun refreshInjectState() {
        val inj = com.taocrypt.micmask.inject.MicInjector
        val txt = when {
            inj.privMode -> tr("系统权限模式（App 自带音频路由权限）") + (if (inj.binder != null) tr("，注入服务：") + inj.ping() else "")
            inj.rootMode -> if (inj.rootOk) tr("Root 已授权") + (if (inj.binder != null) tr("，注入服务：") + inj.ping() else "") else tr("Root 未授权（在 Magisk / KernelSU / APatch 里允许 MicMask）")
            !inj.shizukuRunning() -> tr("Shizuku 未运行（先装 Shizuku 并用无线调试启动）")
            !inj.shizukuPermitted() -> tr("Shizuku 已运行，未授权本 App")
            else -> tr("Shizuku 已授权") + (if (inj.binder != null) tr("，注入服务：") + inj.ping() else "")
        }
        // round5：目标可带用户（包名@userId）
        val uids = com.taocrypt.micmask.inject.TargetSpec.tokens(_state.value.qqInjectTarget)
            .joinToString { t -> val tg = inj.resolveTargets(ctx, t); if (tg.uids.isEmpty()) tr("{0} 未安装", t) else "uid=" + tg.uids.joinToString("/") }
        _state.value = _state.value.copy(
            speakerMode = !inj.shizukuGranted(),
            qqShizuku = txt + tr("\n目标：{0}", uids) + "\nAndroid ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}) ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
            qqInjectMsg = VoiceSender.injectMessage,
        )
    }

    fun toast(msg: String) { _state.value = _state.value.copy(toast = msg) }

    /** 无条件停止（悬浮窗/通知用）：不看状态，一律下发 DISARM */
    fun stopAll() {
        stopSoundLocal(); stopPreview()
        // 用户停止：顺带清掉其他（孤儿）注入进程；没连上注入服务时（如 App 被清理后重开）结束所有注入进程
        com.taocrypt.micmask.inject.MicInjector.stopLive(ctx)
        SpeakerSfx.stopSfx()
        _state.value = _state.value.copy(liveOn = false, liveMsg = tr("已停止"), sfxPlaying = null)
        L.i("UI 停止（悬浮窗）")
    }

    /** 当前是否走外放模式（无 Shizuku 授权） */
    fun speakerMode(): Boolean = !com.taocrypt.micmask.inject.MicInjector.shizukuGranted().also { g ->
        if (_state.value.speakerMode == g) _state.value = _state.value.copy(speakerMode = !g)
    }

    @Volatile private var lastStuckMs = 0L
    fun toggleLive() {
        val inj = com.taocrypt.micmask.inject.MicInjector
        // 传音接收正在注入时麦克风被它占用（MicInjector.liveOn 也是 true），不能当成「停止变声」处理
        if (com.taocrypt.micmask.link.LinkHub.rxInjecting && !_state.value.liveOn) {
            L.w("UI 开始变声被拒：传音接收正在注入")
            _state.value = _state.value.copy(toast = tr("传音接收正在注入，请先在「传音」页关闭接收"))
            return
        }
        if (!inj.liveOn && !_state.value.liveOn && speakerMode()) {
            L.w("UI 开始变声被拒：未授权 Shizuku / 外放录播模式")
            _state.value = _state.value.copy(toast = if (_state.value.liveMode == 2) tr("外放模式下声卡不可用（需要 Shizuku）") else tr("未授权 Shizuku：当前为录播模式，在变声页按住按钮录一句"))
            return
        }
        if (inj.liveOn || _state.value.liveOn) {
            stopSoundLocal()
            inj.stopLive(ctx)
            _state.value = _state.value.copy(liveOn = false, liveMsg = tr("已停止"))
            return
        }
        // Beacon 阻断公告（停服维护等）生效期间不允许开始新的变声；已在变声中的不打断，停止后再弹阻断弹窗
        com.taocrypt.micmask.BeaconHub.blockingNotice()?.let { n ->
            L.i("阻断公告 #${n.id} 生效中，不开始变声")
            _state.value = _state.value.copy(toast = tr("暂停使用：{0}", n.title.ifBlank { tr("公告") }))
            return
        }
        // alpha.32：已记住这台手机的 shell 没有音频路由权限（同设备 + 同授权模式 + 同版本）→ 直接弹说明，不启动注入，日志只记这一行
        if (inj.shellRouteBlocked(ctx)) {
            L.i("UI 开始变声被拒：已记住本机系统不允许 shell 注入麦克风（${inj.routeGateMode()}），直接弹说明")
            _state.value = _state.value.copy(liveMsg = tr("启动失败：{0}", tr("这台手机的系统不允许 Shizuku / adb 注入麦克风")), shellNoRouteAsk = true)
            return
        }
        // alpha.32：已记住本机是第三方 Shizuku 兼容版且自启也不行 → 直接弹说明，不启动注入，日志只记这一行
        if (inj.shizukuCompatBlocked(ctx)) {
            L.i("UI 开始变声被拒：已记住本机装的是第三方 Shizuku 兼容版（自启也不行），直接弹说明")
            _state.value = _state.value.copy(liveMsg = tr("启动失败：{0}", tr("当前 Shizuku 不是官方版")), shizukuCompatAsk = true)
            return
        }
        val src = if (_state.value.liveAec) android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION else android.media.MediaRecorder.AudioSource.MIC
        // 传音发送中用的是 App 自己录的麦：先放掉，变声起来后改从 shell 取点
        com.taocrypt.micmask.link.LinkHub.onLiveStarting()
        if (!scopeAuto() && whitelist().isEmpty()) L.i("UI 白名单为空：只做本机试听（目标=自身）")
        Thread { runCatching { com.taocrypt.micmask.inject.MicInjector.auditPlayAudio() } }.start()
        com.taocrypt.micmask.inject.MicInjector.modeLabel = listOf(tr("AI 变声"), tr("普通变声"), tr("虚拟声卡")).getOrNull(_state.value.liveMode)
        L.i("UI 开始实时变声：模式=${com.taocrypt.micmask.inject.MicInjector.modeLabel} 录音=${if (_state.value.liveAec) "通话(回声消除)" else "原始麦克风"} 半音=${_state.value.liveSemis} 目标=${if (scopeAuto()) "自动识别" else _state.value.qqInjectTarget}")
        _state.value = _state.value.copy(liveOn = true, liveMsg = tr("启动中…"))
        val cb: (String) -> Unit = { msg ->
            val ended = msg.startsWith("已停止") || msg.contains("失败") || msg.startsWith("缺") || msg.startsWith("没找到") || msg.contains("Shizuku") ||
                msg.startsWith("Stopped") || msg.contains("fail", true) || msg.startsWith("Missing") || msg.startsWith("Not found") || msg.startsWith("Couldn't find")
            _state.value = _state.value.copy(liveOn = inj.liveOn || !ended, liveMsg = msg,
                liveLevelDb = if (ended) -120f else com.taocrypt.micmask.inject.MicInjector.liveLevelDb)
        }
        // round7 N13：普通变声半音 0 且没开音效 = 原声（用户以为「没效果」），开始时提示一次并落日志
        val fxNow = activeFx()
        if (_state.value.liveMode == 1 && _state.value.liveSemis == 0f && fxNow.contentEquals(FxChain.neutral().also { it[FxChain.P_OUT] = fxNow[FxChain.P_OUT] })) {
            L.i("UI 普通变声：半音 0 且没开音效，输出就是原声")
            _state.value = _state.value.copy(toast = tr("半音为 0 且没开音效：声音不会变化"))
        }
        inj.startLive(ctx, liveTarget(), _state.value.liveSemis,
            src, external = false, inputDenoise = _state.value.liveAec) { msg -> cb(msg) }
        viewModelScope.launch {
            repeat(60) { if (inj.liveOn) { kotlinx.coroutines.delay(600); sendFx(); pushVst(); pushKx(); pushSfxKx(); pushMixer(); com.taocrypt.micmask.inject.MicInjector.setSfxKx(_state.value.sfxKx); pushAppCap(); return@launch }; kotlinx.coroutines.delay(250) }
        }
        if (_state.value.liveMonitor) viewModelScope.launch {
            repeat(60) { if (inj.liveOn) { kotlinx.coroutines.delay(800); inj.setMonitor(true); return@launch }; kotlinx.coroutines.delay(250) }
        }
    }

    /** 白名单为空时用自身包名占位，变声只用于本机试听/耳返 */
    private fun liveTarget(): String = _state.value.qqInjectTarget.ifBlank { ctx.packageName }


    // ---------------- 自定义预设：存 prefs JSON；分享为文本分享码 ----------------
    private fun loadUserPresets(mode: Int): List<UserPreset> = runCatching {
        val a = org.json.JSONArray(prefs.getString("user_presets_$mode", "[]"))
        (0 until a.length()).map { UserPreset.fromJson(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())
    private fun saveUserPresets(mode: Int, l: List<UserPreset>) {
        prefs.edit().putString("user_presets_$mode", org.json.JSONArray(l.map { it.toJson() }).toString()).apply()
        _state.value = _state.value.copy(userPresets = _state.value.userPresets + (mode to l))
    }
    /** 同名时自动追加版本号：名字 → 名字 (2) → 名字 (3)…，不覆盖已有预设 */
    private fun uniquePresetName(mode: Int, want: String, except: String? = null): String {
        val taken = _state.value.userPresets[mode].orEmpty().map { it.name }.filter { it != except }.toSet()
        if (want !in taken) return want
        val base = Regex("^(.*?) \\((\\d+)\\)$").matchEntire(want)?.groupValues?.get(1) ?: want
        var n = 2
        while ("$base ($n)" in taken) n++
        return "$base ($n)"
    }
    fun saveCurrentPreset(mode: Int, name: String, group: String = "") {
        val st = _state.value
        // 声卡预设（mode 2）把当前加载的 KX 效果（名字+原文）和调音台全部参数一起存进去
        val kxTxt = if (mode == 2) runCatching { java.io.File(ctx.filesDir, "kx_effect.kx").readText() }.getOrNull() ?: "" else ""
        val p = UserPreset(
            uniquePresetName(mode, name.trim().ifEmpty { tr("我的预设") }), mode,
            if (mode == 1) st.pitchSemis else 0f, if (mode == 2) st.fxCard else st.fx,
            kxName = if (mode == 2) st.kxName else "", kxText = kxTxt,
            mixer = if (mode == 2) st.kxMixer.toJson() else "",
            group = if (mode == 2) group.trim().take(24) else "",
        )
        saveUserPresets(mode, st.userPresets[mode].orEmpty() + p)
        if (mode == 2) _state.value = _state.value.copy(fxCardPreset = p.name) else _state.value = _state.value.copy(fxPreset = p.name)
        _state.value = _state.value.copy(toast = tr("已保存「{0}」", p.name))
    }
    /** 场景预设排序：交换两个预设的位置（长按拖动排序用） */
    fun swapUserPresets(mode: Int, a: String, b: String) {
        val l = _state.value.userPresets[mode].orEmpty().toMutableList()
        val i = l.indexOfFirst { it.name == a }
        val j = l.indexOfFirst { it.name == b }
        if (i < 0 || j < 0 || i == j) return
        val t = l[i]; l[i] = l[j]; l[j] = t
        saveUserPresets(mode, l)
    }
    fun deleteUserPreset(mode: Int, name: String) = saveUserPresets(mode, _state.value.userPresets[mode].orEmpty().filter { it.name != name })
    fun renameUserPreset(mode: Int, old: String, new: String) {
        if (new.isBlank()) return
        val nm = uniquePresetName(mode, new.trim(), except = old)
        saveUserPresets(mode, _state.value.userPresets[mode].orEmpty().map { if (it.name == old) it.copy(name = nm) else it })
    }
    /** 改名 + 改分组（长按菜单保存用） */
    fun updateUserPreset(mode: Int, old: String, newName: String, group: String) {
        val nm = if (newName.isBlank()) old else uniquePresetName(mode, newName.trim(), except = old)
        val g = group.trim().take(24)
        saveUserPresets(mode, _state.value.userPresets[mode].orEmpty().map {
            if (it.name == old) it.copy(name = nm, group = if (mode == 2) g else it.group) else it
        })
    }
    private fun loadUserGroups(): List<String> = runCatching {
        val a = org.json.JSONArray(prefs.getString("preset_groups", "[]"))
        (0 until a.length()).map { a.getString(it) }
    }.getOrDefault(emptyList())
    private fun saveUserGroups(l: List<String>) {
        prefs.edit().putString("preset_groups", org.json.JSONArray(l).toString()).apply()
        _state.value = _state.value.copy(userGroups = l)
    }
    /** 新建分组（空分组也能建，之后可把预设移动进去） */
    fun createUserGroup(name: String) {
        val g = name.trim().take(24)
        if (g.isEmpty()) return
        if (g in _state.value.userGroups || _state.value.userPresets[2].orEmpty().any { it.group == g }) {
            _state.value = _state.value.copy(toast = tr("分组「{0}」已存在", g)); return
        }
        saveUserGroups(_state.value.userGroups + g)
        _state.value = _state.value.copy(toast = tr("已新建分组「{0}」", g))
    }
    /** 分组改名（长按分组）：该分组下的预设一起改名；oldGroup 为空 = 「未分组」全部归到新分组 */
    fun renameUserGroup(mode: Int, oldGroup: String, newGroup: String) {
        val g = newGroup.trim().take(24)
        if (g.isEmpty()) return
        val cur = _state.value.userPresets[mode].orEmpty()
        if (oldGroup.isBlank()) {
            if (cur.none { it.group.isBlank() }) return
            saveUserPresets(mode, cur.map { if (it.group.isBlank()) it.copy(group = g) else it })
            return
        }
        if (g == oldGroup) return
        saveUserPresets(mode, cur.map { if (it.group == oldGroup) it.copy(group = g) else it })
        val ug = _state.value.userGroups
        if (oldGroup in ug) saveUserGroups(ug.map { if (it == oldGroup) g else it }.distinct())
    }
    /** 删除分组（连同该分组下的预设一起删掉）；group 为空 = 删除「未分组」里的全部预设 */
    fun deleteUserGroup(mode: Int, group: String) {
        val cur = _state.value.userPresets[mode].orEmpty()
        if (group.isBlank()) {
            if (cur.none { it.group.isBlank() }) return
            saveUserPresets(mode, cur.filter { it.group.isNotBlank() })
            return
        }
        saveUserPresets(mode, cur.filter { it.group != group })
        if (group in _state.value.userGroups) saveUserGroups(_state.value.userGroups.filter { it != group })
    }
    /** 升级弹窗：跳过（记住，不再问） */
    fun dismissPresetGroupAsk() {
        prefs.edit().putBoolean("preset_group_asked", true).apply()
        _state.value = _state.value.copy(presetGroupAsk = 0)
    }
    /** 升级弹窗：新建一个分组，把旧版没分组的场景预设全部放进去 */
    fun confirmPresetGroupAsk(group: String) {
        val g = group.trim().take(24).ifEmpty { tr("我的预设") }
        val l = _state.value.userPresets[2].orEmpty().map { if (it.group.isBlank()) it.copy(group = g) else it }
        saveUserPresets(2, l)
        prefs.edit().putBoolean("preset_group_asked", true).apply()
        _state.value = _state.value.copy(presetGroupAsk = 0, toast = tr("已新建分组「{0}」，{1} 个预设放进去", g, l.count { it.group == g }))
        L.i("场景预设：升级后新建分组「$g」收拢旧预设 ${l.count { it.group == g }} 个")
    }
    // ---------------- 语音场景预设（语音包页独立一套，不碰虚拟声卡的预设 / 参数） ----------------
    private fun loadSfxPresets(): List<SfxPreset> {
        val l = runCatching {
            val a = org.json.JSONArray(prefs.getString("sfx_presets", "[]"))
            (0 until a.length()).map { SfxPreset.fromJson(a.getJSONObject(it)) }
        }.getOrDefault(emptyList())
        if (l.any { it.name == "原声" }) return l
        // 默认模板「原声」：无 KX、叠加 KX 全关、音量 0.8、不循环，第一次进来就有
        val nl = listOf(SfxPreset("原声")) + l
        runCatching { prefs.edit().putString("sfx_presets", org.json.JSONArray(nl.map { it.toJson() }).toString()).apply() }
        L.i("语音场景预设：补上默认「原声」模板")
        return nl
    }
    private fun saveSfxPresets(l: List<SfxPreset>) {
        prefs.edit().putString("sfx_presets", org.json.JSONArray(l.map { it.toJson() }).toString()).apply()
        _state.value = _state.value.copy(sfxPresets = l)
    }
    private fun uniqueSfxPresetName(want: String, except: String? = null): String {
        val taken = _state.value.sfxPresets.map { it.name }.filter { it != except }.toSet()
        if (want !in taken) return want
        val base = Regex("^(.*?) \\((\\d+)\\)$").matchEntire(want)?.groupValues?.get(1) ?: want
        var n = 2
        while ("$base ($n)" in taken) n++
        return "$base ($n)"
    }
    fun saveSfxPreset(name: String) {
        val st = _state.value
        val kxTxt = runCatching { java.io.File(ctx.filesDir, "sfx_kx_effect.kx").readText() }.getOrNull() ?: ""
        val nm = uniqueSfxPresetName(name.trim().ifEmpty { tr("我的语音场景") })
        val p = SfxPreset(nm, st.sfxKxName, kxTxt, true, st.sfxMonKx, st.sfxMonFx, st.sfxMonLocal, st.sfxGain, st.sfxLoop,
            st.musicMixer.toJson())
        saveSfxPresets(st.sfxPresets + p)
        prefs.edit().putString("sfx_preset_cur", nm).apply()
        _state.value = _state.value.copy(sfxPresetCur = nm, toast = tr("已保存「{0}」", nm))
        L.i("语音场景预设已保存：$nm（语音KX=${st.sfxKxName} 送麦KX=${st.sfxKx} 外放KX=${st.sfxMonKx} 音量=${st.sfxGain}）")
    }
    fun applySfxPreset(p: SfxPreset) {
        prefs.edit().putString("sfx_preset_cur", p.name).apply()
        _state.value = _state.value.copy(sfxPresetCur = p.name)
        // 语音 KX 是语音包页自己的一份（sfx_kx_effect.kx），不动虚拟声卡页的 kx_effect.kx / kxName
        if (p.kxText.isNotBlank()) {
            runCatching { java.io.File(ctx.filesDir, "sfx_kx_effect.kx").writeText(p.kxText) }
            prefs.edit().putString("sfx_kx_file", p.kxName).apply()
            _state.value = _state.value.copy(sfxKxName = p.kxName)
            com.taocrypt.micmask.inject.MicInjector.loadSfxKx(p.kxText)
        } else {
            prefs.edit().remove("sfx_kx_file").apply()
            runCatching { java.io.File(ctx.filesDir, "sfx_kx_effect.kx").delete() }
            _state.value = _state.value.copy(sfxKxName = "")
            com.taocrypt.micmask.inject.MicInjector.loadSfxKx(null)
        }
        // 「送麦时外放」「外放叠加 KX 效果」两个开关由用户自己拨、存 prefs 记忆；应用预设时不改它们，避免自己关闭
        _state.value = _state.value.copy(sfxKx = true, sfxGain = p.sfxGain, sfxLoop = p.sfxLoop)
        prefs.edit().putBoolean("sfx_kx", true)
            .putFloat("sfx_gain", p.sfxGain).putBoolean("sfx_loop", p.sfxLoop).apply()
        com.taocrypt.micmask.inject.MicInjector.setSfxKx(true)
        // 恢复该预设保存的音乐调音台（没存过 = 默认）
        val mm = if (p.musicMixer.isNotBlank()) com.taocrypt.micmask.inject.KxMixerParams.fromJson(p.musicMixer)
                 else com.taocrypt.micmask.inject.KxMixerParams()
        _state.value = _state.value.copy(musicMixer = mm)
        prefs.edit().putString("music_mixer", mm.toJson()).apply()
        pushMusicMixer()
        L.i("语音场景预设已应用：${p.name}（语音KX=${p.kxName} 送麦KX=恒开 外放KX=${p.sfxMonKx} 音量=${p.sfxGain}）")
        _state.value = _state.value.copy(toast = tr("已应用「{0}」", p.name))
    }
    fun deleteSfxPreset(name: String) {
        if (name == "原声") return   // 软件自带模板：不可删除
        saveSfxPresets(_state.value.sfxPresets.filter { it.name != name })
        if (_state.value.sfxPresetCur == name) { prefs.edit().putString("sfx_preset_cur", "").apply(); _state.value = _state.value.copy(sfxPresetCur = "") }
    }
    fun renameSfxPreset(old: String, new: String) {
        if (old == "原声") return   // 软件自带模板：不可改名
        if (new.isBlank()) return
        val nm = uniqueSfxPresetName(new.trim(), except = old)
        saveSfxPresets(_state.value.sfxPresets.map { if (it.name == old) it.copy(name = nm) else it })
        if (_state.value.sfxPresetCur == old) { prefs.edit().putString("sfx_preset_cur", nm).apply(); _state.value = _state.value.copy(sfxPresetCur = nm) }
    }
    fun applyUserPreset(p: UserPreset) {
        if (p.mode == 1) setPitchSemis(p.semis)
        applyFxPreset(p.mode, p.name, p.fx.toFloatArray())
        if (p.mode == 2 && (p.mixer.isNotEmpty() || p.kxText.isNotEmpty() || p.kxName.isNotEmpty())) {
            // 应用自己的预设：调音台先恢复默认（全部 0），再套预设里保存的参数 + KX 效果
            val defMx = com.taocrypt.micmask.inject.KxMixerParams()
            _state.value = _state.value.copy(kxMixer = defMx)
            prefs.edit().putString("kx_mixer", defMx.toJson()).apply()
            if (p.mixer.isNotEmpty()) {
                val mx = com.taocrypt.micmask.inject.KxMixerParams.fromJson(p.mixer)
                _state.value = _state.value.copy(kxMixer = mx)
                prefs.edit().putString("kx_mixer", mx.toJson()).apply()
                pushMixer()
            }
            if (p.kxText.isNotEmpty()) {
                runCatching { java.io.File(ctx.filesDir, "kx_effect.kx").writeText(p.kxText) }
                prefs.edit().putString("kx_file", p.kxName).apply()
                _state.value = _state.value.copy(kxName = p.kxName)
                com.taocrypt.micmask.inject.MicInjector.loadKx(p.kxText)
            } else if (p.kxName.isEmpty() && p.mixer.isNotEmpty()) {
                // 预设保存时没有 kx → 清掉
                prefs.edit().remove("kx_file").apply()
                runCatching { java.io.File(ctx.filesDir, "kx_effect.kx").delete() }
                _state.value = _state.value.copy(kxName = "")
                com.taocrypt.micmask.inject.MicInjector.loadKx(null)
            }
            L.i("场景预设已应用：${p.name}（kx=${p.kxName}）")
        }
    }
    fun sharePreset(p: UserPreset) {
        val code = p.toShareCode()
        val i = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
            .putExtra(android.content.Intent.EXTRA_TEXT, tr("【{0}预设·{1}】复制整段后在 App 里点「导入」\n{2}", if (p.mode == 2) tr("声卡场景") else tr("声线"), p.name, code))
        ctx.startActivity(android.content.Intent.createChooser(i, tr("分享预设")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    /** 分享模型仓库：系统分享面板，文字格式见 RepoShare */
    fun shareRepo(r: RepoEntry) {
        val i = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
            .putExtra(android.content.Intent.EXTRA_TEXT, com.taocrypt.micmask.repo.RepoShare.format(r.name, r.url, I18n.english))
        ctx.startActivity(android.content.Intent.createChooser(i, tr("分享模型仓库")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    fun copyRepo(r: RepoEntry) {
        ctx.getSystemService(android.content.ClipboardManager::class.java)
            ?.setPrimaryClip(android.content.ClipData.newPlainText("MicMask", com.taocrypt.micmask.repo.RepoShare.format(r.name, r.url, I18n.english)))
        _state.value = _state.value.copy(toast = tr("已复制"))
    }
    /** 添加仓库弹窗打开时读剪贴板，判断要不要自动填（规则见 RepoShare.clipFill） */
    fun repoClipFill(): com.taocrypt.micmask.repo.RepoShare.Fill {
        val text = runCatching { ctx.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip
            ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString() }.getOrNull()
        return com.taocrypt.micmask.repo.RepoShare.clipFill(text, _state.value.repos.map { it.url })
    }
    /** 从剪贴板导入；返回导入到的模式（失败 -1） */
    fun importPresetFromClipboard(): Int {
        val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
        val text = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
        val p0 = UserPreset.fromShareCode(text)
        if (p0 == null) { _state.value = _state.value.copy(toast = tr("剪贴板里没有预设分享码")); return -1 }
        val p = p0.copy(name = uniquePresetName(p0.mode, p0.name))
        saveUserPresets(p.mode, _state.value.userPresets[p.mode].orEmpty() + p)
        applyUserPreset(p)
        _state.value = _state.value.copy(toast = tr("已导入「{0}」到{1}", p.name, if (p.mode == 2) tr("声卡") else tr("普通变声")))
        return p.mode
    }


    private fun loadFx(key: String): List<Float> {
        val raw = prefs.getString(key, null) ?: return com.taocrypt.micmask.inject.FxChain.neutral().toList()
        val a = raw.split(',').mapNotNull { it.toFloatOrNull() }
        return if (a.size == com.taocrypt.micmask.inject.FxChain.N) a else com.taocrypt.micmask.inject.FxChain.neutral().toList()
    }
    /** 当前模式该用的效果参数：音调用音色参数，声卡用机架参数 */
    fun activeFx(st: UiState = _state.value): FloatArray = when (st.liveMode) {
        2 -> st.fxCard.toFloatArray()
        else -> st.fx.toFloatArray().also { it[FxChain.P_OUT] += st.pitchGain }
    }
    /** 送效果参数给注入进程 */
    private fun sendFx(st: UiState = _state.value) =
        com.taocrypt.micmask.inject.MicInjector.setFx(activeFx(st))
    // ---------------------------------------------------------------- VST 插件（虚拟声卡页）
    /** 添加一个 .da 插件（文件选择器回调）：复制到私有目录并加入列表 */
    fun addVstPlugin(uri: android.net.Uri) {
        viewModelScope.launch {
            val (list, added) = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { VstStore.add(ctx, uri) }.getOrDefault(VstStore.list(ctx) to null) }
            _state.value = _state.value.copy(vstPlugins = list, toast = if (added != null) tr("已添加插件：{0}", added.name) else tr("添加插件失败"))
            if (added != null) L.i("VST 插件已添加：${added.name} -> ${added.file}")
            if (added != null) pushVst()
        }
    }
    fun removeVstPlugin(id: String) {
        val name = _state.value.vstPlugins.firstOrNull { it.id == id }?.name ?: id
        val list = VstStore.remove(ctx, id)
        _state.value = _state.value.copy(vstPlugins = list, toast = tr("已删除插件：{0}", name))
        L.i("VST 插件已删除：$name")
        pushVst()
    }
    fun setVstEnabled(id: String, on: Boolean) {
        val list = VstStore.setEnabled(ctx, id, on)
        _state.value = _state.value.copy(vstPlugins = list)
        L.i("VST 插件${if (on) "启用" else "停用"}：$id")
        pushVst()
    }
    fun setVstMix(id: String, v: Float) {
        val list = VstStore.setMix(ctx, id, v)
        _state.value = _state.value.copy(vstPlugins = list)
        pushVst()
    }
    /** 内置凯撒包：选哪个 .da 当生效插件（"": 不用） */
    fun pickBuiltinDa(safe: String) {
        VstStore.setBuiltinPick(ctx, safe)
        val cur = _state.value.vstPlugins.map { if (it.id == VstStore.BUILTIN_KAISA) it.copy(desc = builtinDesc(safe)) else it }
        _state.value = _state.value.copy(vstPlugins = cur)
        L.i("VST 内置凯撒选码：${safe.ifEmpty { "无" }}")
        pushVst()
    }
    private fun builtinDesc(safe: String): String =
        if (safe.isEmpty()) tr("未选择 .da 微码") else "当前：$safe"

    /**
     * 把当前「已启用的 VST 插件」送进注入进程：每项 (名, mix, .da 原文)。
     * 内置凯撒包：按 pickBuiltinDa 选中的那个 .da；用户插件：读私有目录里的文件。
     * 注入进程按顺序串联处理。没在变声 / 没连上时静默跳过（下次开始变声会再推一次）。
     */
    fun pushVst() {
        val list = _state.value.vstPlugins.filter { it.enabled }
        if (list.isEmpty()) { Thread { com.taocrypt.micmask.inject.MicInjector.loadVst(emptyList()) }.start(); return }
        Thread {
            val items = ArrayList<Triple<String, Float, String>>()
            for (p in list) {
                if (p.id == VstStore.BUILTIN_KAISA) {
                    val safe = VstStore.builtinPick(ctx)
                    if (safe.isEmpty()) continue
                    val f = VstStore.builtinDaFile(ctx, safe)
                    val txt = runCatching { DaCrypt.decText(f.readBytes()) }.getOrNull() ?: continue
                    items += Triple(safe, p.mix, txt)
                } else {
                    val txt = runCatching { DaCrypt.decText(java.io.File(p.file).readBytes()) }.getOrNull() ?: continue
                    items += Triple(p.name, p.mix, txt)
                }
            }
            com.taocrypt.micmask.inject.MicInjector.loadVst(items)
        }.start()
    }

    // ---------------------------------------------------------------- 调音台（3552调音台2 / ProFx MX6 移植）
    /** 设置调音台参数：存 prefs + 立即下发注入进程 */
    fun setKxMixer(p: com.taocrypt.micmask.inject.KxMixerParams) {
        _state.value = _state.value.copy(kxMixer = p)
        prefs.edit().putString("kx_mixer", p.toJson()).apply()
        pushMixer()
    }
    /** 调音台恢复默认：所有音量 0、发送关闭、噪声门关（加载 kx / 点「默认」/ 应用预设时用） */
    fun resetKxMixer() {
        val d = com.taocrypt.micmask.inject.KxMixerParams()
        _state.value = _state.value.copy(kxMixer = d)
        prefs.edit().putString("kx_mixer", d.toJson()).apply()
        pushMixer()
    }
    /** 把当前调音台参数送进注入进程（开始变声 / 每次改动时；声卡 + 音乐两个一起送） */
    fun pushMixer() {
        val p = _state.value.kxMixer
        val mp = _state.value.musicMixer
        val dOn = _state.value.duckOn; val dStr = _state.value.duckStrength
        val ll = _state.value.lowLat
        Thread { com.taocrypt.micmask.inject.MicInjector.setMixer(p); com.taocrypt.micmask.inject.MicInjector.setMusicMixer(mp)
            com.taocrypt.micmask.inject.MicInjector.setDuck(dOn, dStr); com.taocrypt.micmask.inject.MicInjector.setLowLatency(ll) }.start()
    }
    /** 低延迟模式：存 prefs + 立即下发注入进程 */
    fun setLowLatency(v: Boolean) {
        _state.value = _state.value.copy(lowLat = v)
        prefs.edit().putBoolean("low_latency", v).apply()
        Thread { com.taocrypt.micmask.inject.MicInjector.setLowLatency(v) }.start()
    }
    /** 音乐自动闪避开关/强度：存 prefs + 立即下发注入进程 */
    fun setDuck(on: Boolean, strength: Float = _state.value.duckStrength) {
        val s = strength.coerceIn(0f, 1f)
        _state.value = _state.value.copy(duckOn = on, duckStrength = s)
        prefs.edit().putBoolean("duck_on", on).putFloat("duck_strength", s).apply()
        pushDuck()
    }
    fun pushDuck() {
        val st = _state.value
        Thread { com.taocrypt.micmask.inject.MicInjector.setDuck(st.duckOn, st.duckStrength) }.start()
    }
    /** 音乐页独立调音台：存 prefs + 立即下发注入进程 */
    fun setMusicMixer(p: com.taocrypt.micmask.inject.KxMixerParams) {
        _state.value = _state.value.copy(musicMixer = p)
        prefs.edit().putString("music_mixer", p.toJson()).apply()
        pushMusicMixer()
    }
    fun resetMusicMixer() {
        val d = com.taocrypt.micmask.inject.KxMixerParams()
        _state.value = _state.value.copy(musicMixer = d)
        prefs.edit().putString("music_mixer", d.toJson()).apply()
        pushMusicMixer()
    }
    fun pushMusicMixer() {
        val p = _state.value.musicMixer
        Thread { com.taocrypt.micmask.inject.MicInjector.setMusicMixer(p) }.start()
    }
    /** 选择 .kx 效果文件：读文本 → 存一份到私有目录（下次还用它）→ 送注入进程 */
    fun loadKxFile(uri: android.net.Uri) {
        viewModelScope.launch {
            val (nm, txt) = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching {
                    val nm = runCatching {
                        ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "effect.kx"
                    val t = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
                    nm to t
                }.getOrDefault("" to "")
            }
            if (txt.isBlank()) { _state.value = _state.value.copy(toast = tr("KX 文件读取失败")); return@launch }
            runCatching { java.io.File(ctx.filesDir, "kx_effect.kx").writeText(txt) }
            prefs.edit().putString("kx_file", nm).apply()
            // 加载 kx 效果：调音台恢复默认（全部 0）；场景预设变成「空」= 什么都没选
            prefs.edit().putString("fx_card_preset", "").apply()
            val d = com.taocrypt.micmask.inject.KxMixerParams()
            prefs.edit().putString("kx_mixer", d.toJson()).apply()
            // 解析 + 自检：这条 .kx 里哪些插件真的生效、哪些直通、哪些不认识
            val rep = runCatching {
                val da = KxDrv.daForKx(ctx, txt)
                val sc = com.taocrypt.micmask.inject.KxScript.parse(txt).withDa(da.keys)
                com.taocrypt.micmask.inject.KxDsp(48000, sc, da).selfTest()
            }.getOrNull()
            _state.value = _state.value.copy(kxName = nm, kxMixer = d, fxCardPreset = "", kxReport = rep, toast = tr("已加载 KX 效果：{0}", nm))
            pushMixer()
            L.i("KX 效果已选择：$nm（${txt.length} 字符），调音台已恢复默认；自检：" +
                (rep?.let { "插件=${it.total} 生效=${it.implemented} 直通=${it.passThrough.size} 未知=${it.unknown.size} 输出有变化=${it.changed}" } ?: "失败"))
            com.taocrypt.micmask.inject.MicInjector.loadKx(txt)
        }
    }
    /** 重新解析当前 .kx 并弹报告（界面上的「解析」按钮） */
    fun analyzeKx() {
        val txt = runCatching { java.io.File(ctx.filesDir, "kx_effect.kx").readText() }.getOrNull() ?: return
        val rep = runCatching {
            val da = KxDrv.daForKx(ctx, txt)
            val sc = com.taocrypt.micmask.inject.KxScript.parse(txt).withDa(da.keys)
            com.taocrypt.micmask.inject.KxDsp(48000, sc, da).selfTest()
        }.getOrNull()
        if (rep == null) { _state.value = _state.value.copy(toast = tr("KX 解析失败")); return }
        _state.value = _state.value.copy(kxReport = rep)
        L.i("KX 自检：插件=${rep.total} 生效=${rep.implemented} 直通=${rep.passThrough.size} 未知=${rep.unknown.size} changed=${rep.changed} peak=${rep.inPeak}->${rep.outPeak}")
    }
    fun clearKxReport() { _state.value = _state.value.copy(kxReport = null) }

    /** 把上次选的 .kx（私有目录里的副本）重新送进注入进程 */
    fun pushKx() {
        if (_state.value.kxName.isEmpty()) return
        val txt = runCatching { java.io.File(ctx.filesDir, "kx_effect.kx").readText() }.getOrNull() ?: return
        com.taocrypt.micmask.inject.MicInjector.loadKx(txt)
    }

    // ---------------------------------------------------------------- 调音台预设（保存当前 .kx + 调音台全部参数）
    /** 保存当前状态为一个预设（同名覆盖），并设为当前 */
    fun saveKxPreset(name: String) {
        val nm = name.trim().take(30)
        if (nm.isEmpty()) return
        val st = _state.value
        val kxTxt = runCatching { java.io.File(ctx.filesDir, "kx_effect.kx").readText() }.getOrNull() ?: ""
        val p = KxPreset(nm, st.kxName, kxTxt, st.kxMixer.toJson())
        val list = KxPresetStore.put(ctx, p)
        KxPresetStore.setCurrent(ctx, nm)
        _state.value = _state.value.copy(kxPresets = list, kxPresetCur = nm, toast = tr("已保存预设：{0}", nm))
        L.i("调音台预设已保存：$nm（kx=${st.kxName}）")
    }
    /** 应用一个预设：恢复它保存的 .kx、调音台参数、当前预设名 */
    fun applyKxPreset(name: String) {
        val p = KxPresetStore.list(ctx).firstOrNull { it.name == name } ?: return
        val mix = com.taocrypt.micmask.inject.KxMixerParams.fromJson(p.mixerJson)
        _state.value = _state.value.copy(kxMixer = mix, kxPresetCur = name,
            toast = tr("已应用预设：{0}", name))
        prefs.edit().putString("kx_mixer", mix.toJson()).apply()
        if (p.kxText.isNotBlank()) {
            runCatching { java.io.File(ctx.filesDir, "kx_effect.kx").writeText(p.kxText) }
            prefs.edit().putString("kx_file", p.kxName).apply()
            _state.value = _state.value.copy(kxName = p.kxName)
            com.taocrypt.micmask.inject.MicInjector.loadKx(p.kxText)
        } else {
            prefs.edit().putString("kx_file", p.kxName).apply()
            _state.value = _state.value.copy(kxName = p.kxName)
        }
        KxPresetStore.setCurrent(ctx, name)
        pushMixer()
        L.i("调音台预设已应用：$name（kx=${p.kxName}）")
    }
    fun deleteKxPreset(name: String) {
        val list = KxPresetStore.remove(ctx, name)
        val cur = if (_state.value.kxPresetCur == name) "" else _state.value.kxPresetCur
        if (cur.isEmpty()) KxPresetStore.setCurrent(ctx, "")
        _state.value = _state.value.copy(kxPresets = list, kxPresetCur = cur, toast = tr("已删除预设：{0}", name))
    }
    /** 清除当前 kx 效果（回退无声卡 kx），用于「当前:无」 */
    fun clearKx() {
        prefs.edit().remove("kx_file").apply()
        runCatching { java.io.File(ctx.filesDir, "kx_effect.kx").delete() }
        _state.value = _state.value.copy(kxName = "")
        com.taocrypt.micmask.inject.MicInjector.loadKx(null)
        L.i("KX 效果已清除")
    }
    /** 语音包页独立「语音效果」KX：读文本 → 存 sfx_kx_effect.kx → 送注入进程（不动虚拟声卡页的 kx_effect.kx） */
    fun loadSfxKxFile(uri: android.net.Uri) {
        viewModelScope.launch {
            val (nm, txt) = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching {
                    val nm = runCatching {
                        ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "effect.kx"
                    val t = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
                    nm to t
                }.getOrDefault("" to "")
            }
            if (txt.isBlank()) { _state.value = _state.value.copy(toast = tr("KX 文件读取失败")); return@launch }
            runCatching { java.io.File(ctx.filesDir, "sfx_kx_effect.kx").writeText(txt) }
            prefs.edit().putString("sfx_kx_file", nm).apply()
            val rep = runCatching {
                val da = KxDrv.daForKx(ctx, txt)
                val sc = com.taocrypt.micmask.inject.KxScript.parse(txt).withDa(da.keys)
                com.taocrypt.micmask.inject.KxDsp(48000, sc, da).selfTest()
            }.getOrNull()
            _state.value = _state.value.copy(sfxKxName = nm, kxReport = rep, toast = tr("已加载语音 KX 效果：{0}", nm))
            L.i("语音 KX 效果已选择：$nm（${txt.length} 字符）；自检：" +
                (rep?.let { "插件=${it.total} 生效=${it.implemented} 直通=${it.passThrough.size} 未知=${it.unknown.size} 输出有变化=${it.changed}" } ?: "失败"))
            com.taocrypt.micmask.inject.MicInjector.loadSfxKx(txt)
        }
    }
    /** 重新解析当前语音 KX 并弹报告（语音包页的「解析」按钮） */
    fun analyzeSfxKx() {
        val txt = runCatching { java.io.File(ctx.filesDir, "sfx_kx_effect.kx").readText() }.getOrNull() ?: return
        val rep = runCatching {
            val da = KxDrv.daForKx(ctx, txt)
            val sc = com.taocrypt.micmask.inject.KxScript.parse(txt).withDa(da.keys)
            com.taocrypt.micmask.inject.KxDsp(48000, sc, da).selfTest()
        }.getOrNull()
        if (rep == null) { _state.value = _state.value.copy(toast = tr("KX 解析失败")); return }
        _state.value = _state.value.copy(kxReport = rep)
        L.i("语音 KX 自检：插件=${rep.total} 生效=${rep.implemented} 直通=${rep.passThrough.size} 未知=${rep.unknown.size} changed=${rep.changed} peak=${rep.inPeak}->${rep.outPeak}")
    }
    /** 清除语音 KX（回退原声） */
    fun clearSfxKx() {
        prefs.edit().remove("sfx_kx_file").apply()
        runCatching { java.io.File(ctx.filesDir, "sfx_kx_effect.kx").delete() }
        _state.value = _state.value.copy(sfxKxName = "")
        com.taocrypt.micmask.inject.MicInjector.loadSfxKx(null)
        L.i("语音 KX 效果已清除")
    }
    private fun loadFxPresetsList(k: String): List<SfxPreset> = runCatching {
        val a = org.json.JSONArray(prefs.getString(k, "[]"))
        (0 until a.length()).map { SfxPreset.fromJson(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())
    private fun saveFxPresetsList(local: Boolean, l: List<SfxPreset>) {
        prefs.edit().putString(if (local) "fxpresets_local" else "fxpresets_sfx",
            org.json.JSONArray(l.map { it.toJson() }).toString()).apply()
        if (local) _state.value = _state.value.copy(localFxPresets = l)
        else _state.value = _state.value.copy(sfxFxPresets = l)
    }
    fun setLocalGain(v: Float) { _state.value = _state.value.copy(localGain = v); prefs.edit().putFloat("local_gain", v).apply() }
    /** 本地音频自己的 KX：读文本 → 存 sfx_local_kx_effect.kx → 送注入进程（不动音效包的 sfx_kx_effect.kx） */
    fun loadLocalKxFile(uri: android.net.Uri) {
        viewModelScope.launch {
            val (nm, txt) = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching {
                    val nm = runCatching {
                        ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "effect.kx"
                    val t = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
                    nm to t
                }.getOrDefault("" to "")
            }
            if (txt.isBlank()) { _state.value = _state.value.copy(toast = tr("KX 文件读取失败")); return@launch }
            runCatching { java.io.File(ctx.filesDir, "sfx_local_kx_effect.kx").writeText(txt) }
            prefs.edit().putString("sfx_local_kx_file", nm).apply()
            _state.value = _state.value.copy(localKxName = nm, toast = tr("已加载本地音频 KX 效果：{0}", nm))
            com.taocrypt.micmask.inject.MicInjector.loadLocalKx(txt)
        }
    }
    fun clearLocalKx() {
        prefs.edit().remove("sfx_local_kx_file").apply()
        runCatching { java.io.File(ctx.filesDir, "sfx_local_kx_effect.kx").delete() }
        _state.value = _state.value.copy(localKxName = "")
        com.taocrypt.micmask.inject.MicInjector.loadLocalKx(null)
    }
    /** 保存当前 tab 的「音效场景预设」（音效包=语音KX；本地音频=本地 KX，两者互不相通） */
    fun saveSfxFxPreset(local: Boolean, name: String) {
        val st = _state.value
        val txt = runCatching { java.io.File(ctx.filesDir, if (local) "sfx_local_kx_effect.kx" else "sfx_kx_effect.kx").readText() }.getOrNull() ?: ""
        val kxNm = if (local) st.localKxName else st.sfxKxName
        val cur = if (local) st.localFxPresets else st.sfxFxPresets
        val baseName = name.trim().ifEmpty { tr("我的音效场景") }
        var nm = baseName; var n = 2
        while (cur.any { it.name == nm }) { nm = "$baseName ($n)"; n++ }
        saveFxPresetsList(local, cur + SfxPreset(nm, kxNm, txt))
        _state.value = _state.value.copy(toast = tr("已保存「{0}」", nm))
    }
    fun applySfxFxPreset(local: Boolean, p: SfxPreset) {
        if (local) {
            if (p.kxText.isNotBlank()) {
                runCatching { java.io.File(ctx.filesDir, "sfx_local_kx_effect.kx").writeText(p.kxText) }
                prefs.edit().putString("sfx_local_kx_file", p.kxName).apply()
                _state.value = _state.value.copy(localKxName = p.kxName)
                com.taocrypt.micmask.inject.MicInjector.loadLocalKx(p.kxText)
            } else {
                prefs.edit().remove("sfx_local_kx_file").apply()
                runCatching { java.io.File(ctx.filesDir, "sfx_local_kx_effect.kx").delete() }
                _state.value = _state.value.copy(localKxName = "")
                com.taocrypt.micmask.inject.MicInjector.loadLocalKx(null)
            }
        } else {
            if (p.kxText.isNotBlank()) {
                runCatching { java.io.File(ctx.filesDir, "sfx_kx_effect.kx").writeText(p.kxText) }
                prefs.edit().putString("sfx_kx_file", p.kxName).apply()
                _state.value = _state.value.copy(sfxKxName = p.kxName)
                com.taocrypt.micmask.inject.MicInjector.loadSfxKx(p.kxText)
            } else {
                prefs.edit().remove("sfx_kx_file").apply()
                runCatching { java.io.File(ctx.filesDir, "sfx_kx_effect.kx").delete() }
                _state.value = _state.value.copy(sfxKxName = "")
                com.taocrypt.micmask.inject.MicInjector.loadSfxKx(null)
            }
        }
        _state.value = _state.value.copy(toast = tr("已应用「{0}」", p.name))
    }
    fun renameSfxFxPreset(local: Boolean, old: String, new: String) {
        if (new.isBlank()) return
        val cur = if (local) _state.value.localFxPresets else _state.value.sfxFxPresets
        val baseName = new.trim()
        var nm = baseName; var n = 2
        while (cur.any { it.name == nm && it.name != old }) { nm = "$baseName ($n)"; n++ }
        saveFxPresetsList(local, cur.map { if (it.name == old) it.copy(name = nm) else it })
    }
    fun deleteSfxFxPreset(local: Boolean, name: String) {
        val cur = if (local) _state.value.localFxPresets else _state.value.sfxFxPresets
        saveFxPresetsList(local, cur.filter { it.name != name })
    }
    /** 把虚拟声卡「场景预设」里的效果复制一份到：音效(0) / 本地音频(1) / 音乐(2) 的场景预设（带它保存的 KX） */
    fun copyUserPresetTo(p: com.taocrypt.micmask.UserPreset, dest: Int) {
        val pn = p.name
        if (dest == 0 || dest == 1) {
            val local = dest == 1
            val cur = if (local) _state.value.localFxPresets else _state.value.sfxFxPresets
            var nm = pn; var n = 2
            while (cur.any { it.name == nm }) { nm = "$pn ($n)"; n++ }
            saveFxPresetsList(local, cur + SfxPreset(nm, p.kxName, p.kxText))
            _state.value = _state.value.copy(toast = tr("已复制到{0}：「{1}」", if (local) tr("本地音频") else tr("音效"), nm))
        } else {
            val cur = _state.value.sfxPresets
            var nm = pn; var n = 2
            while (cur.any { it.name == nm }) { nm = "$pn ($n)"; n++ }
            saveSfxPresets(cur + SfxPreset(nm, p.kxName, p.kxText))
            _state.value = _state.value.copy(toast = tr("已复制到音乐：「{0}」", nm))
        }
    }
    /** 把上次选的语音 KX（私有目录里的副本）重新送进注入进程 */
    fun pushSfxKx() {
        if (_state.value.sfxKxName.isEmpty()) { L.i("语音 KX 未加载：音效 / 指定应用送麦都不套 KX 效果"); return }
        val txt = runCatching { java.io.File(ctx.filesDir, "sfx_kx_effect.kx").readText() }.getOrNull() ?: return
        L.i("语音 KX 重发注入进程：${_state.value.sfxKxName}（${txt.length} 字符）")
        com.taocrypt.micmask.inject.MicInjector.loadSfxKx(txt)
    }
    /** 悬浮窗「后期」按钮：后期（无）→ 普通 → 声卡 → 后期 循环 */
    /** mode 1=普通；dB */
    fun setGain(mode: Int, db: Float) {
        val v = db.coerceIn(GAIN_MIN, GAIN_MAX)
        if (mode == 1) { _state.value = _state.value.copy(pitchGain = v); prefs.edit().putFloat("pitch_gain", v).apply(); pushIfActive(mode) }
    }
    private fun pushIfActive(mode: Int) {
        val st = _state.value
        if (st.liveOn && st.liveMode == mode) sendFx(st)
    }
    /** mode: 1=音调 2=声卡 */
    fun setFx(mode: Int, i: Int, v: Float) {
        if (mode == 2) { val l = _state.value.fxCard.toMutableList(); l[i] = v
            // 改了任意声卡控件（空间/动态/均衡…）→ 预设选择清空（什么都不选）
            _state.value = _state.value.copy(fxCard = l, fxCardPreset = ""); prefs.edit().putString("fx_card", l.joinToString(",")).putString("fx_card_preset", "").apply()
        } else { val l = _state.value.fx.toMutableList(); l[i] = v
            _state.value = _state.value.copy(fx = l, fxPreset = "自定义"); prefs.edit().putString("fx", l.joinToString(",")).putString("fx_preset", "自定义").apply() }
        pushIfActive(mode)
    }
    fun applyFxPreset(mode: Int, name: String, values: FloatArray) {
        val l = values.toList()
        if (mode == 2 && name == "原声") {
            // 原声 = 无 kx 效果 + 调音台默认
            prefs.edit().remove("kx_file").apply()
            runCatching { java.io.File(ctx.filesDir, "kx_effect.kx").delete() }
            val dm = com.taocrypt.micmask.inject.KxMixerParams()
            prefs.edit().putString("kx_mixer", dm.toJson()).apply()
            _state.value = _state.value.copy(kxName = "", kxMixer = dm)
            com.taocrypt.micmask.inject.MicInjector.loadKx(null)
            pushMixer()
        }
        if (mode == 2) { _state.value = _state.value.copy(fxCard = l, fxCardPreset = name); prefs.edit().putString("fx_card", l.joinToString(",")).putString("fx_card_preset", name).apply() }
        else { _state.value = _state.value.copy(fx = l, fxPreset = name); prefs.edit().putString("fx", l.joinToString(",")).putString("fx_preset", name).apply() }
        L.i("UI 效果预设[$mode] → $name"); pushIfActive(mode)
        BeaconHub.event("preset_apply", mapOf("mode" to mode, "user" to (_state.value.userPresets[mode].orEmpty().any { it.name == name })))
    }
    fun setPitchSemis(v: Float) {
        _state.value = _state.value.copy(pitchSemis = v); prefs.edit().putFloat("pitch_semis", v).apply()
        if (_state.value.liveOn && _state.value.liveMode == 1) setLiveSemis(v)
    }
    fun initFx() {
        current = this
        _state.value = _state.value.copy(sounds = SoundBoard.list(ctx), sfxTab = prefs.getInt("sfx_tab", 0), gridLayout = prefs.getBoolean("grid_layout", true),
            sfxGain = prefs.getFloat("sfx_gain", 0.8f), sfxLoop = prefs.getBoolean("sfx_loop", false),
            localGain = prefs.getFloat("local_gain", 0.8f),
            sfxMonFx = prefs.getBoolean("sfx_mon_fx", false), sfxMonLocal = prefs.getBoolean("sfx_mon_local", false),
            sfxKx = true, sfxMonKx = prefs.getBoolean("sfx_mon_kx", false), fx = loadFx("fx"), fxPreset = prefs.getString("fx_preset", "原声") ?: "原声",
            sfxPresets = loadSfxPresets(), sfxPresetCur = prefs.getString("sfx_preset_cur", "") ?: "",
            sfxKxName = prefs.getString("sfx_kx_file", "") ?: "",
            localKxName = prefs.getString("sfx_local_kx_file", "") ?: "",
            sfxFxPresets = loadFxPresetsList("fxpresets_sfx"),
            localFxPresets = loadFxPresetsList("fxpresets_local"),
            appCapPkg = prefs.getString("appcap_pkg", "") ?: "", appCapLabel = prefs.getString("appcap_label", "") ?: "",
            appCapSend = prefs.getFloat("appcap_send", 1f), appCapMon = prefs.getFloat("appcap_mon", 1f),
            appCapMonNoKx = prefs.getBoolean("appcap_mon_nokx", false),
            appCapAutoResume = prefs.getBoolean("appcap_auto_resume", true),
            fxCard = loadFx("fx_card"), fxCardPreset = prefs.getString("fx_card_preset", "原声") ?: "原声",
            userPresets = mapOf(1 to loadUserPresets(1), 2 to loadUserPresets(2)),
            userGroups = loadUserGroups(),
            presetGroupAsk = runCatching {
                val u2 = loadUserPresets(2)
                if (!prefs.getBoolean("preset_group_asked", false) && u2.any { it.group.isBlank() }) u2.count { it.group.isBlank() } else 0
            }.getOrDefault(0),
            pitchSemis = prefs.getFloat("pitch_semis", 0f),
            pitchGain = prefs.getFloat("pitch_gain", 0f), liveMonitor = prefs.getBoolean("monitor", false), liveMode = 2,
            vstPlugins = runCatching { VstStore.ensureBuiltin(ctx) }.getOrDefault(VstStore.list(ctx)),
            kxMixer = com.taocrypt.micmask.inject.KxMixerParams.fromJson(prefs.getString("kx_mixer", null)),
            musicMixer = com.taocrypt.micmask.inject.KxMixerParams.fromJson(prefs.getString("music_mixer", null)),
            duckOn = prefs.getBoolean("duck_on", false),
            duckStrength = prefs.getFloat("duck_strength", 0.7f).coerceIn(0f, 1f),
            lowLat = prefs.getBoolean("low_latency", false),
            kxName = prefs.getString("kx_file", "") ?: "",
            kxPresets = KxPresetStore.list(ctx),
            kxPresetCur = KxPresetStore.current(ctx),
            showLatNum = prefs.getBoolean(KEY_SHOW_LAT_NUM, true))
        syncTune()
    }
    private fun syncTune() {
        val inj = com.taocrypt.micmask.inject.MicInjector
        inj.tuneMic = aiMic()
        inj.tuneBtLazy = btLazy()
        inj.tuneAec = aecMode()
        inj.tuneCallRecycle = callRecycle()
    }
    /** 快捷录音（悬浮窗）交回：音效包添加到「快捷录音」分组 / 导入本地音频 */
    private fun onQuickRec(r: QuickRec.Result) {
        val u = Uri.fromFile(r.file)
        L.i("快捷录音：处理 ${r.target} ${r.file.name} ${r.ms}ms 来源 ${if (r.src == 1) "其他 App 的声音" else "麦克风"}")
        when (r.target) {
            QuickRec.TARGET_SFX -> importToGroup(listOf(u), tr("快捷录音"))
            QuickRec.TARGET_LOCAL -> importSounds(listOf(u), fx = false)
            else -> L.w("快捷录音：未知调用方 ${r.target}")
        }
    }
    /** 高级页「恢复默认」后自增，界面据此刷新本地开关状态 */
    val aiResetGen = androidx.compose.runtime.mutableIntStateOf(0)

    fun callRecycle(): Boolean = prefs.getBoolean("call_recycle", true)
    fun setCallRecycle(on: Boolean) {
        prefs.edit().putBoolean("call_recycle", on).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneCallRecycle = on
        L.i("UI 通话接管 → ${if (on) "开" else "关"}")
        if (_state.value.liveOn) Thread { com.taocrypt.micmask.inject.MicInjector.pushTune() }.start()
    }
    fun aecMode(): Int = prefs.getInt("aec_mode", 0)
    fun setAecMode(v: Int) {
        val n = v.coerceIn(0, 1)
        prefs.edit().putInt("aec_mode", n).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneAec = n
        L.i("UI 软件回声消除 → ${if (n != 0) "开" else "关"}")
        if (_state.value.liveOn) Thread { com.taocrypt.micmask.inject.MicInjector.pushTune() }.start()
    }
    /** 输入麦克风 0=自动 1=机身麦 2=耳机麦 3=蓝牙耳机（phone15）；变声中改了即推给 shell（每 1 s 重选时生效） */
    fun aiMic(): Int = prefs.getInt("ai_mic", 0).coerceIn(0, 3)
    fun setAiMic(v: Int) {
        val n = v.coerceIn(0, 3)
        prefs.edit().putInt("ai_mic", n).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneMic = n
        L.i("输入麦克风 → ${listOf("自动", "机身麦", "耳机麦", "蓝牙耳机")[n]}" + if (n == 3) "（已连接的蓝牙耳机麦：${btInputNames().ifEmpty { "无" }}）" else "")
        // round7 N9：注入进程只为传音（接收注入 / 发送取点）在跑时也下发；App 自己录音的传音发送下次开麦生效
        if (_state.value.liveOn) Thread { com.taocrypt.micmask.inject.MicInjector.pushTune() }.start()
        else Thread { com.taocrypt.micmask.inject.MicInjector.pushTuneIfAlive() }.start()
    }
    /**
     * 2.1.4-alpha.2：按需占用（只在目标应用录音时打开蓝牙通话链路，停录 3 s 后释放，开麦时先用机身麦顶上）。默认关：
     * 按住说话每次都要重新建链，开头 0.5–1.5 s 是机身麦的声音，部分耳机切换时会有提示音 / 媒体声断一下
     */
    fun btLazy(): Boolean = prefs.getBoolean("bt_lazy", false)
    fun setBtLazy(v: Boolean) {
        prefs.edit().putBoolean("bt_lazy", v).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneBtLazy = v
        L.i("按需占用 → ${if (v) "开" else "关"}")
        if (_state.value.liveOn) Thread { com.taocrypt.micmask.inject.MicInjector.pushTune() }.start()
        else Thread { com.taocrypt.micmask.inject.MicInjector.pushTuneIfAlive() }.start()
    }
    /** 2.1.4-alpha.2 B1：选「蓝牙耳机」时的一次性说明（通话模式 → 视频 / 音乐变单声道）是否已看过 */
    fun btMicHintSeen(): Boolean = prefs.getBoolean("bt_mic_hint_seen", false)
    fun setBtMicHintSeen() { prefs.edit().putBoolean("bt_mic_hint_seen", true).apply() }
    /** 当前能看到的蓝牙耳机输入（SCO / LE Audio），给设置页提示用 */
    fun btInputNames(): String = runCatching {
        val am = ctx.getSystemService(android.media.AudioManager::class.java)
        am.getDevices(android.media.AudioManager.GET_DEVICES_INPUTS).filter { it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == 26 }
            .joinToString("、") { it.productName.toString().ifBlank { if (it.type == 26) "LE Audio" else "SCO" } }
    }.getOrDefault("")
    fun btConnectGranted(): Boolean = android.os.Build.VERSION.SDK_INT < 31 ||
        ctx.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED
    fun setSfxTab(t: Int) { _state.value = _state.value.copy(sfxTab = t, sfxSel = null); prefs.edit().putInt("sfx_tab", t).apply() }
    fun setGridLayout(v: Boolean) { _state.value = _state.value.copy(gridLayout = v); prefs.edit().putBoolean("grid_layout", v).apply() }
    /** fx=true 导入效果包（只认 .mim3）；false 导入本地音频 */
    fun importSounds(uris: List<Uri>, fx: Boolean = false) {
        if (uris.isEmpty() || _state.value.sfxBusy.isNotEmpty()) return
        val ok0 = if (fx) uris.filter { SoundBoard.isMim3(ctx, it) } else uris
        val skipped = uris.size - ok0.size
        if (ok0.isEmpty()) { _state.value = _state.value.copy(toast = tr("音效包只支持 .mim3 文件")); return }
        viewModelScope.launch {
            var ok = 0; var fail = ""
            ok0.forEachIndexed { i, u ->
                _state.value = _state.value.copy(sfxBusy = tr("正在解码 {0}/{1}…", i + 1, ok0.size))
                kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { if (fx) SoundBoard.importMim3Uri(ctx, u).size else { SoundBoard.importUri(ctx, u, SoundBoard.PACK_LOCAL); 1 } } }
                    .onSuccess { ok += it }.onFailure { L.e("素材导入失败", it); fail = it.message ?: tr("未知错误") }
            }
            _state.value = _state.value.copy(sfxBusy = "", sounds = SoundBoard.list(ctx),
                toast = tr("已导入 {0} 个", ok) + (if (skipped > 0) tr("，跳过 {0} 个非 .mim3", skipped) else "") + if (fail.isNotEmpty()) tr("，失败：{0}", fail) else "")
        }
    }
    /** 页面内试听：走扬声器，不进麦克风；再点同一个停止 */
    fun previewSound(id: String) {
        if (_state.value.sfxPreview == id) { stopPreview(); return }
        val s = _state.value.sounds.firstOrNull { it.id == id } ?: return
        _state.value = _state.value.copy(sfxPreview = id)
        viewModelScope.launch(Dispatchers.IO) {
            // 试听（点音效卡片）也叠加 KX：开着「外放叠加 KX 效果」就把当前 kx 传进去（本地音频用本地 KX，音量也分开）
            val loc = !com.taocrypt.micmask.SoundBoard.isFx(s)
            val kxTxt = if (_state.value.sfxMonKx) runCatching { java.io.File(ctx.filesDir, if (loc) "sfx_local_kx_effect.kx" else "sfx_kx_effect.kx").readText() }.getOrNull() else null
            val g = if (loc) _state.value.localGain else _state.value.sfxGain
            runCatching { SoundPreview.play(s.file, g, kxTxt) { if (_state.value.sfxPreview == id) _state.value = _state.value.copy(sfxPreview = null) } }
                .onFailure { L.e("试听失败", it); _state.value = _state.value.copy(sfxPreview = null, toast = tr("试听失败")) }
        }
    }
    fun stopPreview() { SoundPreview.stop(); if (_state.value.sfxPreview != null) _state.value = _state.value.copy(sfxPreview = null) }
    /**
     * 仓库素材下载。round6：进度（有大小时百分比，否则已下 MB）显示在素材行和「导入音效包」按钮上；走下载前台服务（DownloadService，
     * start / stop 经 FgStopGate 配对，立刻失败也不会在 startForeground 前 stopService）；慢速 / 网络失败弹「下载慢或中断？」音效包版。
     */
    fun downloadRepoSound(r: com.taocrypt.micmask.repo.ModelRepo.RSound) {
        if (_state.value.sfxBusy.isNotEmpty()) return
        _state.value = _state.value.copy(sfxBusy = tr("正在下载 {0}…", r.name), sfxDlId = r.id, sfxDlPct = -1)
        com.taocrypt.micmask.repo.DownloadService.start(ctx, tr("音效包素材"), com.taocrypt.micmask.repo.DownloadNetHint.TOPIC_SFX)
        L.i("素材下载开始：${r.id}（${r.size} B）")
        viewModelScope.launch {
            val res = kotlinx.coroutines.withContext(Dispatchers.IO) {
                try {
                    runCatching { com.taocrypt.micmask.repo.ModelRepo.downloadSound(ctx, r) { n ->
                        val pct = if (r.size > 0) (n * 100 / r.size).toInt().coerceIn(0, 100) else -1
                        val busy = if (pct >= 0) tr("正在下载 {0} {1}%", r.name, pct) else tr("正在下载 {0}（{1} MB）", r.name, "%.1f".format(n / 1048576f))
                        _state.value = _state.value.copy(sfxBusy = busy, sfxDlPct = pct)
                        com.taocrypt.micmask.repo.DownloadService.progress(ctx, if (pct >= 0) pct / 100f else 0f, r.name)
                    } }
                } finally { com.taocrypt.micmask.repo.DownloadService.stop(ctx) }
            }
            _state.value = _state.value.copy(sfxBusy = "", sfxDlId = null, sfxDlPct = -1, sounds = SoundBoard.list(ctx),
                toast = res.fold({ L.i("素材下载完成：${r.id}"); tr("已加入音效包：{0}", r.name) },
                    { L.e("素材下载失败 ${r.id}", it); tr("下载失败：{0}", it.message ?: it.javaClass.simpleName) + dlNetNote(it) }))
        }
    }
    /** 自定义分组：多个音频打包成 .mim3（原样不转码），可选同时导入本机 */
    fun buildMim3(group: String, author: String, desc: String, items: List<SoundBoard.PackItem>, alsoImport: Boolean) {
        if (_state.value.sfxBusy.isNotEmpty()) return
        if (group.isBlank()) { _state.value = _state.value.copy(toast = tr("先填分组名")); return }
        if (items.isEmpty()) { _state.value = _state.value.copy(toast = tr("先选音频")); return }
        _state.value = _state.value.copy(sfxBusy = tr("正在打包…"))
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching {
                val path = SoundBoard.buildMim3(ctx, group, author, desc, items)
                var n = 0
                if (alsoImport && android.os.Build.VERSION.SDK_INT >= 29) {
                    val tmp = java.io.File(ctx.cacheDir, "self.mim3")
                    // 直接再读一遍生成的文件导入，保证和别人拿到的一致
                    val uri = ctx.contentResolver.query(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(android.provider.MediaStore.Downloads._ID),
                        android.provider.MediaStore.Downloads.DISPLAY_NAME + "=?", arrayOf(path.substringAfterLast('/')), android.provider.MediaStore.Downloads.DATE_ADDED + " DESC")
                        ?.use { c -> if (c.moveToFirst()) android.content.ContentUris.withAppendedId(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)) else null }
                    if (uri != null) { ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
                        n = SoundBoard.importMim3(ctx, tmp, group).size; tmp.delete() }
                }
                path to n
            } }
            _state.value = _state.value.copy(sfxBusy = "", sounds = SoundBoard.list(ctx), toast = r.fold(
                { (p, n) -> tr("已打包到 {0}", p) + if (n > 0) tr("，并导入 {0} 个", n) else "" }, { L.e("mim3 打包失败", it); tr("打包失败：{0}", it.message) }))
        }
    }
    fun packInfo(group: String) = SoundBoard.packInfo(ctx, group)
    fun fxGroups() = SoundBoard.fxGroups(ctx)
    /** 文件变声结果加进音效包分组 */
    fun addFileToGroup(f: File, group: String, name: String) {
        val g = SoundBoard.safe(group.ifBlank { tr("我的音效") })
        if (g == SoundBoard.PACK_LOCAL) { _state.value = _state.value.copy(toast = tr("分组名不能叫「本地」")); return }
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { SoundBoard.importFile(ctx, f, g, SoundBoard.safe(name.ifBlank { f.nameWithoutExtension }.take(40))) } }
            _state.value = _state.value.copy(sounds = SoundBoard.list(ctx),
                toast = r.fold({ tr("已加入「{0}」", if (g == SoundBoard.PACK_FX) tr("预设音效") else g) }, { L.e("加入音效包失败", it); tr("加入失败：{0}", it.message) }))
        }
    }
    /** 文件变声结果：有 Shizuku 送麦，没有就设为待发送（交给变声页的悬浮球外放） */
    fun sendOrArm(f: File) {
        if (speakerMode()) { armQqPending(f); runCatching { playPendingNow() }; _state.value = _state.value.copy(toast = tr("正在外放")) }
        else sendFileToMic(f, f.nameWithoutExtension)
    }

    /** 把单独的 mp3 等音频直接加进音效包的某个分组（新分组会自动创建） */
    fun importToGroup(uris: List<Uri>, group: String) {
        val g = SoundBoard.safe(group.ifBlank { tr("我的音效") })
        if (uris.isEmpty() || _state.value.sfxBusy.isNotEmpty()) return
        if (g == SoundBoard.PACK_LOCAL) { _state.value = _state.value.copy(toast = tr("分组名不能叫「本地」")); return }
        viewModelScope.launch {
            var ok = 0; var fail = ""
            uris.forEachIndexed { i, u ->
                _state.value = _state.value.copy(sfxBusy = tr("正在添加 {0}/{1}…", i + 1, uris.size))
                kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { SoundBoard.importUri(ctx, u, g) } }
                    .onSuccess { ok++ }.onFailure { fail = it.message ?: tr("解码失败"); L.e("添加音效失败", it) }
            }
            _state.value = _state.value.copy(sfxBusy = "", sounds = SoundBoard.list(ctx),
                toast = tr("已添加 {0} 个到「{1}」", ok, if (g == SoundBoard.PACK_FX) tr("预设音效") else g) + if (fail.isNotEmpty()) tr("，{0} 个失败：{1}", uris.size - ok, fail) else "")
        }
    }
    /** 把音效包里一个分组导出成 .mim3 */
    fun exportGroup(group: String) {
        if (_state.value.sfxBusy.isNotEmpty()) return
        _state.value = _state.value.copy(sfxBusy = tr("正在导出…"))
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { SoundBoard.exportGroup(ctx, group) } }
            _state.value = _state.value.copy(sfxBusy = "", toast = r.fold({ tr("已导出到 {0}", it) }, { L.e("mim3 导出失败", it); tr("导出失败：{0}", it.message) }))
        }
    }
    /** round11 P1-c：清除换源记录（换源全部无效 / 源 7 会被抢占的学习记录） */
    fun clearSwitchRecords() {
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { com.taocrypt.micmask.inject.MicInjector.clearSwitchRecords(ctx) } }
            _state.value = _state.value.copy(toast = r.getOrElse { L.e("清除换源记录失败", it); tr("操作失败：{0}", it.message) })
        }
    }
    /** 兜底：退出后仍在变声、停不下来时，结束所有注入进程（含卡死、孤儿的），真麦克风随之还原 */
    fun forceStopInjectors() {
        stopAll()
        _state.value = _state.value.copy(toast = tr("正在结束注入进程…"))
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { com.taocrypt.micmask.inject.MicInjector.forceKillAll(ctx) } }
            _state.value = _state.value.copy(toast = r.getOrElse { L.e("停止注入失败", it); tr("操作失败：{0}", it.message) })
        }
    }

    /** 一键还原：把被设成 ignore/deny 的 PLAY_AUDIO 改回 allow，并清掉残留注入进程 */
    fun repairAudio() {
        if (_state.value.sfxBusy.isNotEmpty()) return
        stopAll()
        _state.value = _state.value.copy(toast = tr("正在检查…"))
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { com.taocrypt.micmask.inject.MicInjector.repairAudio(ctx) } }
            _state.value = _state.value.copy(toast = r.getOrElse { L.e("音频还原失败", it); tr("还原失败：{0}", it.message) })
        }
    }
    fun soundInstalled(r: com.taocrypt.micmask.repo.ModelRepo.RSound) = _state.value.sounds.any { it.id == r.id }
    private fun presetId(id: String) = _state.value.sounds.firstOrNull { it.id == id }?.let { SoundBoard.isPreset(it) } == true
    fun sfxSelStart(id: String) {
        if (presetId(id)) { _state.value = _state.value.copy(toast = tr("预设音效不能删除或改名")); return }
        _state.value = _state.value.copy(sfxSel = (_state.value.sfxSel ?: emptySet()) + id)
    }
    fun sfxSelToggle(id: String) {
        if (presetId(id)) { _state.value = _state.value.copy(toast = tr("预设音效不能删除或改名")); return }
        val c = _state.value.sfxSel ?: emptySet(); _state.value = _state.value.copy(sfxSel = if (id in c) c - id else c + id)
    }
    fun sfxSelSet(ids: Set<String>) { _state.value = _state.value.copy(sfxSel = ids.filterNot { presetId(it) }.toSet()) }
    fun sfxRename(id: String) { _state.value = _state.value.copy(sfxRename = id, sfxSel = null) }
    fun sfxRenameDone() { _state.value = _state.value.copy(sfxRename = null) }
    fun sfxSelEnd() { _state.value = _state.value.copy(sfxSel = null) }
    /** 删除多选的素材 */
    fun deleteSelectedSounds() {
        val ids = _state.value.sfxSel ?: return
        val del = _state.value.sounds.filter { it.id in ids && !SoundBoard.isPreset(it) }
        if (del.any { it.id == _state.value.sfxPlaying }) stopSound()
        if (del.any { it.id == _state.value.sfxPreview }) stopPreview()
        del.forEach { SoundBoard.delete(it) }
        _state.value = _state.value.copy(sfxSel = null, toast = tr("已删除 {0} 个", del.size))
        L.i("多选删除素材 ${del.size} 个")
        refreshSounds()
    }
    /** 整组删除 */
    fun deleteGroup(pack: String) {
        val del = _state.value.sounds.filter { it.pack == pack && !SoundBoard.isPreset(it) }
        if (del.any { it.id == _state.value.sfxPlaying }) stopSound()
        if (del.any { it.id == _state.value.sfxPreview }) stopPreview()
        del.forEach { SoundBoard.delete(it) }
        if (pack != SoundBoard.PACK_FX) File(SoundBoard.dir(ctx), pack).takeIf { it.isDirectory }?.deleteRecursively()
        _state.value = _state.value.copy(sfxSel = null, toast = tr("已删除分组（{0} 个）", del.size))
        L.i("删除分组 $pack ${del.size} 个")
        refreshSounds()
    }
    /** round5：音效分组改名（目录、.pack.json、「不在悬浮窗显示」开关一起迁移） */
    fun renameGroup(from: String, to: String): Boolean {
        val playing = _state.value.sfxPlaying; val prev = _state.value.sfxPreview
        if (playing?.startsWith("$from/") == true) stopSound()
        if (prev?.startsWith("$from/") == true) stopPreview()
        val (name, err) = SoundBoard.renameGroup(ctx, from, to)
        if (err != null || name == null) { _state.value = _state.value.copy(toast = err ?: tr("改名失败")); return false }
        if (name != from) {
            val off = SfxGroups.renameOff(_state.value.packsOff, from, name)
            prefs.edit().putString("packsOff", off.joinToString("\n")).apply()
            _state.value = _state.value.copy(packsOff = off, toast = tr("分组已改名为「{0}」", name))
        }
        refreshSounds()
        return true
    }
    /** round5：把多选的音效移到分组 [group]（已有分组或新名字）；预设音效不动，目标同名自动加序号 */
    fun moveSelectedTo(group: String) {
        val ids = _state.value.sfxSel ?: return
        val existing = SoundBoard.fxGroups(ctx)
        val g = if (SfxGroups.dirOf(group) in existing) SfxGroups.dirOf(group) else when (val c = SfxGroups.checkNew(group, existing)) {
            is SfxGroups.Check.Ok -> c.name
            is SfxGroups.Check.Exists -> c.name
            is SfxGroups.Check.Empty -> { _state.value = _state.value.copy(toast = tr("分组名不能为空")); return }
            else -> { _state.value = _state.value.copy(toast = tr("「{0}」是保留名，换一个", group.trim())); return }
        }
        val mv = _state.value.sounds.filter { it.id in ids && !SoundBoard.isPreset(it) && SoundBoard.isFx(it) && it.pack != g }
        if (mv.any { it.id == _state.value.sfxPlaying }) stopSound()
        if (mv.any { it.id == _state.value.sfxPreview }) stopPreview()
        var ok = 0
        mv.forEach { s -> runCatching { SoundBoard.moveTo(ctx, s, g) }.onSuccess { if (it != null) ok++ }.onFailure { L.e("移动音效失败 ${s.id}", it) } }
        L.i("多选移动音效 $ok/${mv.size} 个 → $g")
        _state.value = _state.value.copy(sfxSel = null, toast = tr("已移动 {0} 个到「{1}」", ok, if (g == SoundBoard.PACK_FX) tr("预设音效") else g))
        refreshSounds()
    }
    fun deleteSound(s: SoundBoard.Sound) { if (_state.value.sfxPlaying == s.id) stopSound(); SoundBoard.delete(s); refreshSounds() }
    fun renameSound(s: SoundBoard.Sound, n: String) { if (!SoundBoard.rename(s, n)) _state.value = _state.value.copy(toast = tr("重名或无法改名")); refreshSounds() }
    fun setSfxGain(v: Float) { _state.value = _state.value.copy(sfxGain = v); prefs.edit().putFloat("sfx_gain", v).apply() }
    fun setSfxLoop(v: Boolean) { _state.value = _state.value.copy(sfxLoop = v); prefs.edit().putBoolean("sfx_loop", v).apply() }
    /** 当前播放的是不是这一页的素材（[fx]=true 音效包页） */
    private fun playingInTab(fx: Boolean): Boolean {
        val p = _state.value.sfxPlaying ?: return false
        val s = _state.value.sounds.firstOrNull { it.id == p } ?: return false
        return SoundBoard.isFx(s) == fx
    }
    /** 送音时同时外放：[fx]=true 音效包页，false 本地音频页。外放由注入进程和送麦同帧写入，播放中切开关立刻生效 */
    fun setSfxMonitor(fx: Boolean, v: Boolean) {
        _state.value = if (fx) _state.value.copy(sfxMonFx = v) else _state.value.copy(sfxMonLocal = v)
        prefs.edit().putBoolean(if (fx) "sfx_mon_fx" else "sfx_mon_local", v).apply()
        if (playingInTab(fx) && com.taocrypt.micmask.inject.MicInjector.liveOn)
            com.taocrypt.micmask.inject.MicInjector.setSfxMon(v, _state.value.sfxMonKx)
        L.i("UI 送音时同时外放（${if (fx) "音效包" else "本地音频"}）→ $v")
    }
    /** 送麦素材叠加 KX 效果：已固定常开（不再给开关） */
    fun setSfxKx(v: Boolean) {
        _state.value = _state.value.copy(sfxKx = true)
        prefs.edit().putBoolean("sfx_kx", true).apply()
        com.taocrypt.micmask.inject.MicInjector.setSfxKx(true)
        L.i("送麦素材叠加 KX 效果：常开")
    }
    /** 外放素材叠加 KX 效果 */
    fun setSfxMonKx(v: Boolean) {
        _state.value = _state.value.copy(sfxMonKx = v)
        prefs.edit().putBoolean("sfx_mon_kx", v).apply()
        if (_state.value.sfxPlaying != null && com.taocrypt.micmask.inject.MicInjector.liveOn) {
            val fx = playingInTab(true)
            val mon = if (fx) _state.value.sfxMonFx else _state.value.sfxMonLocal
            com.taocrypt.micmask.inject.MicInjector.setSfxMon(mon, v)
        }
        L.i("UI 外放素材叠加 KX 效果 → $v")
    }

    // ---------------- 指定应用送麦 ----------------
    private fun appCapUid(): Int = runCatching { ctx.packageManager.getApplicationInfo(_state.value.appCapPkg, 0).uid }.getOrDefault(-1)

    private fun pushAppCap() {
        val s0 = _state.value
        if (!s0.appCapOn || s0.appCapPkg.isEmpty()) return
        val uid = appCapUid()
        if (uid < 0) return
        com.taocrypt.micmask.inject.MicInjector.setAppCap(true, uid, s0.appCapSend, s0.appCapMon, s0.appCapMonNoKx, s0.appCapAutoResume)
    }

    fun setAppCapPkg(pkg: String, label: String) {
        prefs.edit().putString("appcap_pkg", pkg).putString("appcap_label", label).apply()
        _state.value = _state.value.copy(appCapPkg = pkg, appCapLabel = label)
        L.i("UI 指定应用送麦 选应用：$label（$pkg）")
        if (_state.value.appCapOn) pushAppCap()
    }

    fun setAppCapOn(v: Boolean) {
        if (v && _state.value.appCapPkg.isEmpty()) { _state.value = _state.value.copy(toast = tr("先选一个应用")); return }
        _state.value = _state.value.copy(appCapOn = v)
        prefs.edit().putBoolean("appcap_on", v).apply()
        L.i("UI 指定应用送麦 → ${if (v) "开" else "关"}（${_state.value.appCapLabel} ${_state.value.appCapPkg}）")
        if (v) {
            if (!_state.value.liveOn) _state.value = _state.value.copy(toast = tr("已开指定应用送麦：点开始变声后生效"))
            pushAppCap()
        } else {
            com.taocrypt.micmask.inject.MicInjector.setAppCap(false, -1, _state.value.appCapSend, _state.value.appCapMon, _state.value.appCapMonNoKx, _state.value.appCapAutoResume)
        }
    }

    fun setAppCapSend(v: Float) {
        _state.value = _state.value.copy(appCapSend = v)
        prefs.edit().putFloat("appcap_send", v).apply()
        pushAppCap()
    }

    fun setAppCapMon(v: Float) {
        _state.value = _state.value.copy(appCapMon = v)
        prefs.edit().putFloat("appcap_mon", v).apply()
        pushAppCap()
    }
    /** 其他应用录音时自动恢复音乐 */
    fun setAppCapAutoResume(v: Boolean) {
        _state.value = _state.value.copy(appCapAutoResume = v)
        prefs.edit().putBoolean("appcap_auto_resume", v).apply()
        L.i("UI 其他应用录音时自动恢复音乐 → $v")
        pushAppCap()
    }
    /** 外放不添加 KX 效果：外放放原声，送麦照旧过语音 KX */
    fun setAppCapMonNoKx(v: Boolean) {
        _state.value = _state.value.copy(appCapMonNoKx = v)
        prefs.edit().putBoolean("appcap_mon_nokx", v).apply()
        L.i("UI 外放不添加 KX 效果 → $v")
        pushAppCap()
    }
    private var sfxJob: kotlinx.coroutines.Job? = null
    private fun stopSoundLocal() { sfxJob?.cancel(); sfxJob = null; if (_state.value.sfxPlaying != null) _state.value = _state.value.copy(sfxPlaying = null) }
    fun stopSound() { stopSoundLocal(); com.taocrypt.micmask.inject.MicInjector.stopSfx(); SpeakerSfx.stopSfx() }
    /** 点一下播放（再点同一个停止）。没在变声时自动以声卡模式打开麦克风通道。 */
    /** 悬浮窗长按音效：只从扬声器外放（不进麦克风）；再长按同一个停止 */
    fun playSoundSpeaker(id: String) {
        if (_state.value.sfxPlaying == id) { stopSound(); return }
        val s = _state.value.sounds.firstOrNull { it.id == id } ?: SoundBoard.find(ctx, id) ?: return
        sfxJob?.cancel()
        _state.value = _state.value.copy(sfxPlaying = id, toast = tr("外放：{0}", s.name))
        sfxJob = viewModelScope.launch {
            val loc = !com.taocrypt.micmask.SoundBoard.isFx(s)
            val kxTxt = if (_state.value.sfxMonKx) runCatching { java.io.File(ctx.filesDir, if (loc) "sfx_local_kx_effect.kx" else "sfx_kx_effect.kx").readText() }.getOrNull() else null
            val g = if (loc) _state.value.localGain else _state.value.sfxGain
            val n = kotlinx.coroutines.withContext(Dispatchers.IO) { SpeakerSfx.playSfx(s.file, g, _state.value.sfxLoop, kxTxt, 0) }
            if (n <= 0) { _state.value = _state.value.copy(sfxPlaying = null, toast = tr("播放失败")); return@launch }
            if (!_state.value.sfxLoop) { kotlinx.coroutines.delay(n * 1000L / SoundBoard.SR + 100); if (_state.value.sfxPlaying == id) _state.value = _state.value.copy(sfxPlaying = null) }
        }
    }

    fun playSound(id: String) {
        if (_state.value.sfxPlaying == id) { stopSound(); return }
        val s = _state.value.sounds.firstOrNull { it.id == id } ?: SoundBoard.find(ctx, id) ?: return
        sfxJob?.cancel()
        _state.value = _state.value.copy(sfxPlaying = id)
        sfxJob = viewModelScope.launch {
            val inj = com.taocrypt.micmask.inject.MicInjector
            if (!inj.liveOn && speakerMode()) {
                // 外放模式：直接从扬声器放（可选叠加 KX）
                val loc = !com.taocrypt.micmask.SoundBoard.isFx(s)
                val kxTxt = if (_state.value.sfxMonKx) runCatching { java.io.File(ctx.filesDir, if (loc) "sfx_local_kx_effect.kx" else "sfx_kx_effect.kx").readText() }.getOrNull() else null
                val g = if (loc) _state.value.localGain else _state.value.sfxGain
                val n = kotlinx.coroutines.withContext(Dispatchers.IO) { SpeakerSfx.playSfx(s.file, g, _state.value.sfxLoop, kxTxt, 0) }
                if (n <= 0) { _state.value = _state.value.copy(sfxPlaying = null, toast = tr("播放失败")); return@launch }
                if (!_state.value.sfxLoop) { kotlinx.coroutines.delay(n * 1000L / SoundBoard.SR + 100); if (_state.value.sfxPlaying == id) _state.value = _state.value.copy(sfxPlaying = null) }
                return@launch
            }
            if (!inj.liveOn) {
                if (!_state.value.liveOn) { _state.value = _state.value.copy(toast = tr("未在变声，已自动用声卡模式打开麦克风通道")); selectMode(2); toggleLive() }
                var w = 0
                while (!inj.liveOn && w < 150) { kotlinx.coroutines.delay(100); w++ }
                if (!inj.liveOn) { _state.value = _state.value.copy(sfxPlaying = null, toast = tr("麦克风通道没打开，播放失败")); return@launch }
                kotlinx.coroutines.delay(300)
            }
            // 送麦时外放由注入进程在同一个 10ms 混音帧写进外放轨道（与送麦同一份预渲染样本、缓冲同档）：
            // 不再在 App 里等 Binder 返回后再解析 KX / 建 AudioTrack —— 以前这两步 + 300ms 缓冲会让外放晚几百毫秒。
            val loc = !SoundBoard.isFx(s)
            val mon = if (!loc) _state.value.sfxMonFx else _state.value.sfxMonLocal
            val earMon = _state.value.liveMonitor; val injLive = inj.liveOn
            val doMon = SfxMonitorRule.playLocal(mon, earMon, injLive)
            val (n, _) = kotlinx.coroutines.withContext(Dispatchers.IO) {
                inj.playSfx(s.file, if (loc) _state.value.localGain else _state.value.sfxGain, _state.value.sfxLoop, doMon, _state.value.sfxMonKx, useLocalKx = loc)
            }
            if (n <= 0) { _state.value = _state.value.copy(sfxPlaying = null, toast = tr("播放失败")); return@launch }
            L.i("送麦 ${s.name}：送麦时外放=${if (mon) "开" else "关"} 耳返=${if (earMon) "开" else "关"}（耳返不含音效）→ 本机听音效：${SfxMonitorRule.localPath(mon, earMon, injLive)}（外放与送麦同一混音帧写入，天然对齐） 送麦KX=${_state.value.sfxKx} 外放KX=${_state.value.sfxMonKx}")
            if (!_state.value.sfxLoop) {
                kotlinx.coroutines.delay(n * 1000L / SoundBoard.SR + 100)
                if (_state.value.sfxPlaying == id) _state.value = _state.value.copy(sfxPlaying = null)
            }
        }
    }

    fun setLiveFloat(on: Boolean) {
        if (on && !canFloat()) { _state.value = _state.value.copy(toast = tr("请先授予「显示在其他应用上层」权限")); requestFloatPermission(); return }
        prefs.edit().putBoolean("lf_on", on).apply()
        LiveFloatService.toggle(ctx, on)
        _state.value = _state.value.copy(liveFloat = on)
    }
    /** 启动时恢复上次的悬浮窗开关 */
    private fun restoreLiveFloat() {
        if (CrashGuard.safeMode) return   // 安全模式不恢复悬浮窗
        if (prefs.getBoolean("lf_on", false) && !LiveFloatService.running && canFloat()) {
            LiveFloatService.toggle(ctx, true); _state.value = _state.value.copy(liveFloat = true)
            L.i("UI 恢复悬浮窗")
        }
    }
    fun refreshLiveFloat() { _state.value = _state.value.copy(liveFloat = LiveFloatService.running) }

    fun setLiveMonitor(on: Boolean) {
        _state.value = _state.value.copy(liveMonitor = on)
        prefs.edit().putBoolean("monitor", on).apply()
        com.taocrypt.micmask.inject.MicInjector.setMonitor(on)
        L.i("UI 耳返 → $on")
    }

    /** 录制预览：录 [sec] 秒变声结果，录完自动在本机回放（需实时变声在运行） */
    private var recJob: kotlinx.coroutines.Job? = null
    /** 按住录制：down=true 开始；松手 down=false 回放；cancel=true 丢弃 */
    fun holdPreview(down: Boolean, cancel: Boolean = false) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (down) {
            if (!inj.liveOn) { _state.value = _state.value.copy(toast = tr("先开始变声，再按住录制预览")); return }
            recJob?.cancel()
            inj.capturePreview(30)
            recJob = viewModelScope.launch {
                var t = 0
                while (t < 30) { _state.value = _state.value.copy(previewPhase = 1, previewLeft = t.coerceAtLeast(1)); kotlinx.coroutines.delay(1000); t++ }
                finishPreview()   // 录满 30 秒自动结束
            }
        } else {
            if (_state.value.previewPhase != 1) return
            recJob?.cancel()
            if (cancel) {
                inj.capturePreview(-1); _state.value = _state.value.copy(previewPhase = 0, previewLeft = 0)
                L.i("UI 预览 取消")
            } else recJob = viewModelScope.launch { finishPreview() }
        }
    }

    /** 松手：等变声尾巴（转换中）→ 回放（播放中，倒计时）→ 空闲 */
    private suspend fun finishPreview() {
        _state.value = _state.value.copy(previewPhase = 2, previewLeft = 0)
        val r = withContext(Dispatchers.IO) { com.taocrypt.micmask.inject.MicInjector.capturePreview(0) }
        val tail = r[0]; val dur = r[1]
        L.i("UI 预览 松手回放 尾巴=${tail}ms 时长=${dur}ms")
        if (dur <= 0) { _state.value = _state.value.copy(previewPhase = 0, previewLeft = 0, toast = tr("太短了，按住多说一会儿")); return }
        if (r.getOrNull(2) == -1) _state.value = _state.value.copy(toast = tr("试听只回放了已收到的部分，可能缺几个字，可以再录一次试试"))
        if (tail > 0) kotlinx.coroutines.delay(tail.toLong() + 150)
        var left = dur
        while (left > 0) {
            _state.value = _state.value.copy(previewPhase = 3, previewLeft = (left + 999) / 1000)
            val step = minOf(left, 1000); kotlinx.coroutines.delay(step.toLong()); left -= step
        }
        _state.value = _state.value.copy(previewPhase = 0, previewLeft = 0)
    }

    fun exportLogs() {
        _state.value = _state.value.copy(logMsg = tr("正在导出…"))
        Thread {
            val m = runCatching { tr("已导出到 ") + L.exportToDownloads(ctx) }.getOrElse { tr("导出失败：{0}", it.message) }
            _state.value = _state.value.copy(logMsg = m)
        }.start()
    }

    /** 性能测试：在本机实测各档合成器，选能稳定跑的最低延迟档，结果记住 */
    /** 关闭自救对话框（「保持关闭」/ 返回）：记为已读，下次启动不再弹这一次 */
    fun dismissModuleRescue() {
        com.taocrypt.micmask.inject.ModuleRescue.markSeen(ctx, _state.value.moduleRescue)
        _state.value = _state.value.copy(moduleRescue = null)
    }
    /** 分项恢复（经 su）：只恢复系统权限 / 只恢复进程内供音 / 全部；重启手机后生效 */
    fun restoreModule(kind: com.taocrypt.micmask.inject.ModuleRescueInfo.Kind) {
        com.taocrypt.micmask.inject.ModuleRescue.markSeen(ctx, _state.value.moduleRescue)
        _state.value = _state.value.copy(moduleRescue = null)
        L.i("UI 模块自救 → 恢复 $kind")
        Thread {
            val (m, out) = com.taocrypt.micmask.inject.ModuleRescue.restore(kind)
            when {
                m != null -> toast(tr("已恢复，重启手机后生效"))
                out.contains("MM_NOMOD") -> toast(tr("没有找到 MicMask 模块目录（可能已被移除）"))
                else -> toast(tr("恢复失败：需要 ROOT 授权。也可以在 Magisk / KernelSU / APatch 里重新启用或重刷模块"))
            }
        }.start()
    }
    fun dismissShizukuCompat() { _state.value = _state.value.copy(shizukuCompatAsk = false) }
    /** 外放回音提示：关闭；[never] = 不再提示 */
    fun echoHintDone(never: Boolean) {
        if (never) { prefs.edit().putBoolean("echo_hint_off", true).apply(); L.i("UI 外放回音提示 → 不再提示") }
        _state.value = _state.value.copy(echoAsk = false)
    }
    /** 现在是不是外放（没接有线 / USB / 蓝牙等耳机类输出） */
    fun speakerOut(): Boolean = runCatching {
        val am = ctx.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
        com.taocrypt.micmask.inject.EchoPolicy.guessFromConnected(am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).map { it.type }) ==
            com.taocrypt.micmask.inject.EchoPolicy.Out.SPEAKER
    }.getOrDefault(false)
    private var monConfirmMs = 0L
    /**
     * 用户点耳返开关：外放时打开先确认（耳返从扬声器放出来会啸叫 / 回音）。App 内弹确认框；
     * 悬浮窗（[fromFloat]）弹 Toast，4 秒内再点一次才打开。关耳返、戴着耳机时直接生效
     */
    fun requestLiveMonitor(on: Boolean, fromFloat: Boolean = false) {
        if (!on || !speakerOut()) { setLiveMonitor(on); return }
        if (!fromFloat) { _state.value = _state.value.copy(monSpeakerAsk = true); return }
        val now = System.currentTimeMillis()
        if (now - monConfirmMs <= 4000L) { monConfirmMs = 0L; L.i("UI 耳返：外放，悬浮窗二次确认打开"); setLiveMonitor(true) }
        else { monConfirmMs = now; toast(tr("外放时开耳返会啸叫、产生回音，建议先戴耳机；4 秒内再点一次确认打开")) }
    }
    fun monSpeakerDone(open: Boolean) {
        _state.value = _state.value.copy(monSpeakerAsk = false)
        L.i("UI 耳返：外放确认 → ${if (open) "仍然打开" else "取消"}")
        if (open) setLiveMonitor(true)
    }
    /**
     * 测速配置口径更新（2026-12：配置身份去掉 App 安装时间、平时绑大核的机型新增「默认绑大核」基线并换口径）后，
     * 注入进程里的旧测速配置都对不上新键、不再使用；音色列表里留着的旧「本音色测速结果」摘要会误导，启动时清掉一次并提示。
     * 旧性能测试（非天玑）的摘要不受影响（它不存测速配置）。
     */

    /** 2.1.1：性能测试的线程寻优在后台跑（主测速一完成就弹结果），寻优中点开始变声 = 停掉寻优、测完手上这组后自动开始 */
    private val threadTune = BenchThreadTune()


    // ---------------------------------------------------------------- v2 模型仓库 / 音色管理
    private var repoManifest: com.taocrypt.micmask.repo.ModelRepo.Manifest? = null

    // ---- 本地音色排序：置顶的在前（按置顶先后），其余按拖动后的顺序，新下载的排最后 ----
    private fun packsOff(): Set<String> = prefs.getString("packsOff", "")!!.split('\n').filter { it.isNotEmpty() }.toSet()
    fun togglePack(pack: String, on: Boolean) {
        val s = _state.value.packsOff.toMutableSet(); if (on) s.remove(pack) else s.add(pack)
        prefs.edit().putString("packsOff", s.joinToString("\n")).apply()
        _state.value = _state.value.copy(packsOff = s)
        L.i("UI 音效包 $pack ${if (on) "开启" else "关闭"}")
    }
    /** 拖动排序：只在同一组内移动（置顶组 / 普通组），跨组以置顶状态为准 */

    /** 新增或修改（old 为原地址，null 表示新增） */
    fun saveRepo(old: String?, url: String, name: String) {
        val e = RepoEntry(url.trim(), name.trim(), true); val l = _state.value.repos
        setRepos(if (old == null) l + e else l.map { if (it.url == old) e.copy(on = it.on) else it }, refresh = true)
    }
    /** after-211：添加 / 修改仓库前检查清单；同一清单已在列表里也算错误 */
    suspend fun checkRepo(old: String?, url: String): com.taocrypt.micmask.repo.ModelRepo.Check {
        val R = com.taocrypt.micmask.repo.ModelRepo
        val mu = R.manifestUrl(url)
        _state.value.repos.firstOrNull { it.url != old && R.manifestUrl(it.url) == mu && mu.isNotEmpty() }?.let {
            return com.taocrypt.micmask.repo.ModelRepo.Check(mu, tr("这个仓库已经添加过了（{0}）", it.label)) }
        val c = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { R.check(url) }.getOrElse { com.taocrypt.micmask.repo.ModelRepo.Check(mu, it.message ?: "?") } }
        L.i("仓库检查 $mu：" + (c.error.ifEmpty { c.summary }) + if (c.warnings.isNotEmpty()) " · 提示 ${c.warnings.size} 条" else "")
        return c
    }
    fun removeRepo(url: String) = setRepos(_state.value.repos.filter { it.url != url }, refresh = true)
    fun toggleRepo(url: String, on: Boolean) = setRepos(_state.value.repos.map { if (it.url == url) it.copy(on = on) else it }, refresh = true)
    /** 拖动排序结束时调用 */
    fun moveRepo(from: Int, to: Int) {
        val l = _state.value.repos.toMutableList()
        if (from !in l.indices || to !in l.indices || from == to) return
        l.add(to, l.removeAt(from)); setRepos(l, refresh = true)
    }

    private val repoGate = com.taocrypt.micmask.repo.RepoRefreshGate()

    /**
     * 获取模型列表。[kind]：MANUAL = 用户点刷新（冷却内只提示）；AUTO = 页面自动补拉（只防并发）；
     * FORCE = 添加 / 编辑 / 开关 / 排序仓库后（进行中则结束后再刷一次）。规则见 RepoRefreshGate
     */
    fun refreshRepo(kind: com.taocrypt.micmask.repo.RepoRefreshGate.Kind = com.taocrypt.micmask.repo.RepoRefreshGate.Kind.AUTO) {
        if (_state.value.repos.none { it.on } && !repoGate.running) { refreshRepoNow(); return }
        when (val d = repoGate.request(android.os.SystemClock.elapsedRealtime(), kind)) {
            is com.taocrypt.micmask.repo.RepoRefreshGate.Decision.Cooldown -> _state.value = _state.value.copy(toast = tr("刚刚已刷新，请 {0} 秒后再试", d.secondsLeft))
            com.taocrypt.micmask.repo.RepoRefreshGate.Decision.Start -> refreshRepoNow()
            else -> {}  // 进行中：不重复发起（FORCE 已排队，结束后再刷）
        }
    }

    private fun refreshRepoDone() {
        if (repoGate.finish(android.os.SystemClock.elapsedRealtime())) refreshRepo(com.taocrypt.micmask.repo.RepoRefreshGate.Kind.FORCE)
    }

    private fun refreshRepoNow() {
        val urls = _state.value.repos.filter { it.on }.map { it.url }
        if (urls.isEmpty()) {
            repoManifest = null
            _state.value = _state.value.copy(repoSounds = emptyList(), repoTtsSize = 0L, repoLoading = false, repoMsg = if (_state.value.repos.isEmpty()) tr("还没有添加模型仓库") else tr("没有启用的模型仓库"))
            if (repoGate.running) refreshRepoDone()
            return
        }
        _state.value = _state.value.copy(repoLoading = true, repoMsg = tr("正在获取模型列表…"))
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { com.taocrypt.micmask.repo.ModelRepo.fetchAll(urls) } }
            r.onSuccess { repoManifest = it; _state.value = _state.value.copy(repoSounds = it.sounds, repoTtsSize = it.ttsSize) }
            _state.value = _state.value.copy(repoLoading = false,
                repoMsg = r.fold({ m -> when { m.errors.isNotEmpty() && m.sounds.isEmpty() && m.tts.isEmpty() -> tr("获取失败：") + m.errors.joinToString("；")
                    m.errors.isNotEmpty() -> tr("部分仓库获取失败：") + m.errors.joinToString("；"); else -> "" } },
                    { L.e("模型仓库获取失败", it); tr("获取失败：{0}", it.message) }))
            refreshRepoDone()
        }
    }

    /** 从模型仓库下载文件变声（句级）模型，只下缺的 */

    /** 从模型仓库下载 TTS 全套（模型 + 参考特征），只下缺的 */
    fun downloadTts() {
        if (_state.value.dlId != null) return
        val man = repoManifest
        if (man == null) { refreshRepo(); _state.value = _state.value.copy(toast = tr("正在获取仓库清单，稍后再点一次")); return }
        _state.value = _state.value.copy(dlId = "tts", dlProgress = 0f, dlName = "")
        com.taocrypt.micmask.repo.DownloadService.start(ctx, tr("TTS 模型"), com.taocrypt.micmask.repo.DownloadNetHint.TOPIC_TTS)
        viewModelScope.launch {
            val r = try { kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching { com.taocrypt.micmask.repo.ModelRepo.downloadTts(man, TtsAssetStore.dir(ctx)) { p, n -> _state.value = _state.value.copy(dlProgress = p, dlName = n); com.taocrypt.micmask.repo.DownloadService.progress(ctx, p, n) } }
            } } finally { com.taocrypt.micmask.repo.DownloadService.stop(ctx) }
            _state.value = _state.value.copy(dlId = null, dlName = "",
                toast = r.fold({ tr("TTS 模型已就绪") }, { L.e("TTS 下载失败", it); tr("TTS 下载失败：{0}", it.message) + dlFailNote(it, com.taocrypt.micmask.repo.DownloadNetHint.TOPIC_TTS) }))
            refreshTtsModels()
        }
    }

    /** 从手机导入 TTS 文件：zip（内含 tts/ 或平铺）或直接多选文件；refbin 放进 ref/ */
    fun importTtsFiles(uris: List<Uri>) {
        if (uris.isEmpty() || _state.value.importing) return
        val names = (TtsAssetStore.MODELS.keys + TtsAssetStore.SHARED_DATA + TtsAssetStore.ASSETS).toSet()
        fun target(n: String): String? = when {
            n in names -> n
            Regex("^ref_[\\w]+\\.(refbin|txt)$").matches(n) -> "ref/$n"
            else -> null
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(importing = true, importDone = 0, importTotal = names.size + 5, importName = tr("正在读取…"))
            val res = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching {
                    val dir = TtsAssetStore.dir(ctx)
                    var n = 0
                    fun save(rel: String, input: java.io.InputStream) {
                        _state.value = _state.value.copy(importName = rel)
                        val dst = File(dir, rel).also { it.parentFile?.mkdirs() }
                        val tmp = File(dst.path + ".part")
                        tmp.outputStream().use { input.copyTo(it, 1 shl 20) }
                        dst.delete(); if (!tmp.renameTo(dst)) throw java.io.IOException(tr("改名失败：{0}", rel))
                        n++; _state.value = _state.value.copy(importDone = n)
                    }
                    for (u in uris) {
                        val base = (queryName(u) ?: u.lastPathSegment.orEmpty()).substringAfterLast('/')
                        if (base.lowercase().endsWith(".zip")) {
                            ctx.contentResolver.openInputStream(u)!!.use { raw ->
                                java.util.zip.ZipInputStream(raw.buffered(1 shl 20)).use { z ->
                                    while (true) { val e = z.nextEntry ?: break
                                        if (!e.isDirectory) target(e.name.substringAfterLast('/'))?.let { save(it, z) } }
                                }
                            }
                        } else target(base)?.let { rel -> ctx.contentResolver.openInputStream(u)!!.use { save(rel, it) } }
                            ?: L.w("TTS 导入跳过：$base")
                    }
                    n
                }
            }
            _state.value = _state.value.copy(importing = false, importName = "",
                toast = res.fold({ if (it > 0) tr("已导入 {0} 个 TTS 文件", it) else tr("没找到 TTS 文件") }, { L.e("TTS 导入失败", it); tr("TTS 导入失败：{0}", it.message) }))
            refreshTtsModels()
        }
    }

    fun setTtsAdvanced(v: Boolean) { _state.value = _state.value.copy(ttsAdvanced = v) }

    /** TTS 结果直接送麦：解码进本地语音包「合成」分组再播放（走实时通道） */
    fun sendFileToMic(f: File, name: String) {
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching {
                    val n = SoundBoard.safe("合成·" + name.take(16))
                    SoundBoard.find(ctx, SoundBoard.PACK_LOCAL + "/" + n)?.takeIf { it.file.lastModified() >= f.lastModified() }
                        ?: SoundBoard.find(ctx, SoundBoard.PACK_LOCAL + "/" + n)?.also { SoundBoard.delete(it) }.let { SoundBoard.importFile(ctx, f, SoundBoard.PACK_LOCAL, n) }
                }
            }
            r.onSuccess { s -> _state.value = _state.value.copy(sounds = SoundBoard.list(ctx)); playSound(s.id) }
                .onFailure { L.e("送麦失败", it); _state.value = _state.value.copy(toast = tr("送麦失败：{0}", it.message)) }
        }
    }


    // ---------------------------------------------------------------- 音色导出（phone15）
    /**
     * 导出包 = 「导入模型」能直接吃的 zip：音色的流式合成器（<音色>_stream[_b50]_<qdq|fp32|d8|compat>.onnx）、
     * 检索索引（<音色>_stream_index.bin）、说明文件 micmask-voice.json（显示名、文件清单、导出版本）。
     * 可选带上基础模型（HuBERT / RMVPE；该音色的音高算法是 FCPE 时另含 FCPE，见 [VoiceExportBase]；导入方没有时才需要）。
     * 本机生成的缓存（QNN 上下文 *.ctx.onnx、NEON 拆分前半图 *.pre.onnx、ORT 优化缓存 *.ort、测速结果）和 QNN 运行库一律不打包：
     * 文件名只按 VOICE_RE / INDEX_RE 精确匹配，另外再按关键字兜底排除。
     */
    /**
     * round7：该音色导出时用的音高算法——总开关开、该音色有单独配置且不是当前生效的音色时取它自己的配置，否则取全局（当前音色的配置就是全局值；
     * 没有单独配置的音色切过去时沿用全局）
     */
    /** round7：导出音色要打包的基础模型文件名（本机有的）；选 FCPE 时 HuBERT + FCPE + RMVPE */
    /** 导出到用户用系统文件选择器（SAF）选的位置 */
    /** 导出到 cache/voiceshare/ 后交给系统分享（FileProvider）；回调在主线程，失败为 null */

    /** 删除文件变声模型（合成器 + 检索索引）；先释放内存里的引擎 */

    /** 删除文字转语音模型；先释放引擎 */
    fun deleteTtsModels() {
        val s = _state.value
        if (s.ttsBusy || s.dlId == "tts" || s.importing) { _state.value = s.copy(toast = tr("正在合成或下载，完成后再删")); return }
        val e = ttsEngine; ttsEngine = null
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { e?.close() }
            val b = TtsAssetStore.deleteModels(ctx)
            L.i("UI 删除 TTS 模型 ${b / 1048576}MB")
            withContext(Dispatchers.Main) {
                refreshTtsModels()
                _state.value = _state.value.copy(toast = tr("已删除合成模型，释放 {0} MB", "%.0f".format(b / 1048576.0)))
            }
        }
    }


    /** 白名单：已选条目集合（存成逗号分隔，沿用注入目标字段）；round5 起条目是「包名@userId」，旧配置的纯包名 = 主空间 + 所有分身（见 TargetSpec） */
    fun whitelist(): Set<String> = com.taocrypt.micmask.inject.TargetSpec.tokens(_state.value.qqInjectTarget).toCollection(LinkedHashSet())
    fun setWhitelist(pkgs: Set<String>) = setQqInjectTarget(com.taocrypt.micmask.inject.TargetSpec.format(pkgs))
    /** round5：「指定 App」列分身用：各用户（主空间以外）已装应用（阻塞，后台线程调） */
    fun userApps(): List<com.taocrypt.micmask.inject.MicInjector.UserApps> = com.taocrypt.micmask.inject.MicInjector.userApps(ctx)

    /** 进程内供音开关（设置「运行模式」）；变声中不能改 */
    fun setZygMode(on: Boolean) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (inj.liveOn || _state.value.liveOn) { toast(tr("请先关闭变声，再切换模式")); return }
        if (on && !inj.zygAvailable()) { toast(inj.zygUnavailableWhy()); return }
        inj.zygMode = on
        prefs.edit().putBoolean("zyg_mode", on).apply()
        _state.value = _state.value.copy(zygMode = on, zygRestart = if (on) _state.value.zygRestart else emptyList())
        L.i("UI 进程内供音 → ${if (on) "开" else "关"}（目标 ${inj.zygTargets.size} 个）")
        if (on) checkZygRestart()
    }

    fun zygTargets(): Set<String> = com.taocrypt.micmask.inject.MicInjector.zygTargets

    /** 进程内供音的目标应用（白名单）：存 prefs 并立刻写到 /dev/micmask/targets.txt（已在运行的目标应用要重启才加载） */
    fun setZygTargets(pkgs: Set<String>) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        // round10：记下每个应用加入白名单的时刻，用来判断「正在运行的主进程是不是加入之前启动的」（Zygisk 只在 fork 时读白名单）
        val m = zygAddedAt(); val now = System.currentTimeMillis()
        (pkgs - m.keys).forEach { m[it] = now }; m.keys.retainAll(pkgs); saveZygAddedAt(m)
        inj.zygTargets = pkgs.toSet()
        prefs.edit().putStringSet("zyg_targets", pkgs.toSet()).apply()
        _state.value = _state.value.copy(zygTargets = pkgs.toSet(), zygRestart = _state.value.zygRestart.filter { it in com.taocrypt.micmask.inject.TargetSpec.pkgs(pkgs) })
        Thread {
            val err = inj.pushZygTargets()
            if (err != null) L.w("进程内供音：写白名单失败：$err") else L.i("进程内供音白名单：${pkgs.sorted().joinToString().ifEmpty { "（空）" }}")
            checkZygRestart0()
        }.start()
    }

    private fun zygAddedAt(): MutableMap<String, Long> = (prefs.getString("zyg_added", "") ?: "").split('\n').mapNotNull { l ->
        val i = l.lastIndexOf('='); if (i <= 0) null else l.substring(0, i) to (l.substring(i + 1).toLongOrNull() ?: return@mapNotNull null)
    }.toMap(LinkedHashMap())
    private fun saveZygAddedAt(m: Map<String, Long>) { prefs.edit().putString("zyg_added", m.entries.joinToString("\n") { "${it.key}=${it.value}" }).apply() }

    /** round10：检查白名单里哪些目标正在运行且需重启（后台线程） */
    fun checkZygRestart() { if (_state.value.zygMode && _state.value.zygAvail) Thread { checkZygRestart0() }.start() }
    private fun checkZygRestart0() {
        val inj = com.taocrypt.micmask.inject.MicInjector
        val m = zygAddedAt(); m.keys.retainAll(inj.zygTargets)
        // round5：条目可带用户（包名@userId）；进程按包名查，同一包取最晚加入的时刻
        val byPkg = LinkedHashMap<String, Long>()
        m.forEach { (k, v) -> val p = com.taocrypt.micmask.inject.TargetSpec.pkgOf(k); byPkg[p] = maxOf(byPkg[p] ?: Long.MIN_VALUE, v) }
        val list = runCatching { inj.zygStaleRunning(byPkg) }.getOrDefault(emptyList())
        _state.value = _state.value.copy(zygRestart = list)
    }

    /** round10：一键重启需要重启的目标应用（root 执行 am force-stop，用户重新打开后由 Zygisk 加载） */
    fun restartZygTargets() {
        val pkgs = _state.value.zygRestart
        if (pkgs.isEmpty()) return
        if (_state.value.liveOn) { toast(tr("请先关闭变声，再重启目标应用")); return }
        Thread {
            val err = com.taocrypt.micmask.inject.MicInjector.forceStopPkgs(pkgs)
            if (err != null) { L.w("进程内供音：一键重启失败：$err"); toast(tr("重启失败：{0}", err)) }
            else toast(tr("已结束 {0} 个应用，重新打开它们后进程内供音即生效", pkgs.size))
            Thread.sleep(800); checkZygRestart0()
        }.start()
    }


    @Volatile private var voiceSwitching = false

    /** 热切换没成功：全局值退回旧音色的（shell 还没收到新值，不用推）；新音色因「沿用」新建的配置保留（与旧音色相同） */

    fun setLiveAec(on: Boolean) {
        if (com.taocrypt.micmask.inject.MicInjector.liveOn) return
        ctx.getSharedPreferences("live", 0).edit().putBoolean("aec", on).apply()
        _state.value = _state.value.copy(liveAec = on)
    }

    /** 悬浮窗「降噪」：未变声直接切；变声中切换录音源后重启一次（录音源只能在启动时设定） */
    fun toggleLiveAecAnywhere() {
        val on = !_state.value.liveAec
        ctx.getSharedPreferences("live", 0).edit().putBoolean("aec", on).apply()
        _state.value = _state.value.copy(liveAec = on)
        L.i("UI 降噪 → $on")
        if (com.taocrypt.micmask.inject.MicInjector.liveOn || _state.value.liveOn) {
            toggleLive()
            viewModelScope.launch { kotlinx.coroutines.delay(900); if (!_state.value.liveOn) toggleLive() }
        }
    }


    /** AI 模式的音高偏移（男声转女声音色一般 +10~+12） */

    fun setLiveSemis(v: Float) {
        _state.value = _state.value.copy(liveSemis = v)
        // semis 经 TX_LIVE_SET 同步到 shell 引擎
        com.taocrypt.micmask.inject.MicInjector.setLiveSemis(v)
    }

    fun injectSelfTest() {
        if (_state.value.qqSelfTesting) return
        _state.value = _state.value.copy(qqSelfTesting = true, qqSelfTest = tr("自检中，约 10 秒，别动手机…"))
        com.taocrypt.micmask.inject.MicInjector.selfTest(ctx) { r ->
            _state.value = _state.value.copy(qqSelfTesting = false, qqSelfTest = r)
            refreshInjectState()
        }
    }

    /** latency-help：状态行是否显示延迟数字（关 = 显示「流畅 / 偏慢」，长按临时显示数字；日志照常记数字） */
    fun setShowLatNum(on: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_LAT_NUM, on).apply()
        _state.value = _state.value.copy(showLatNum = on)
        L.i("UI 显示延迟数值 → $on")
    }

    /** latency-help：「延迟太高？」自检（阻塞约 0.6 s，在 IO 线程调） */
    fun latencyCheck(): Pair<LatencySnapshot, LatencyReport> =
        LatencyProbe.run(ctx, 0, "")

    /** dl-net-hint：下载失败像网络问题时，在错误文案后加一句（并弹一次网络说明，同一次下载只弹一次） */
    private fun dlNetNote(t: Throwable?): String =
        if (com.taocrypt.micmask.repo.DownloadNetHint.failed(t)) tr("（通常是网络问题，与 App 无关）") else ""

    /** round6（第 9 项）：文件变声 / TTS 模型下载失败：网络问题弹「下载慢或中断？」，其它原因（仓库里没有、校验失败…）弹「模型下载失败」+ 腾讯频道说明（round7：按正在下的文件分基础 / 音色 tag，见 DownloadNetHint.refine） */
    private fun dlFailNote(t: Throwable?, topic: Int): String {
        val n = dlNetNote(t)
        if (n.isEmpty() && t !is java.util.concurrent.CancellationException)
            com.taocrypt.micmask.repo.DownloadNetHint.modelFail(t?.message ?: t?.javaClass?.simpleName ?: tr("未知错误"), topic)
        return n
    }

    /** 是否已在系统电池优化白名单 */
    fun batteryWhitelisted(): Boolean = runCatching {
        (ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isIgnoringBatteryOptimizations(ctx.packageName)
    }.getOrDefault(false)

    /** 设置页「电池白名单」：先用 Shizuku/root 以 shell 身份加入；失败则打开系统授权弹窗 */
    fun addBatteryWhitelist(done: (Boolean) -> Unit) {
        val pkg = ctx.packageName
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val out = runCatching {
                com.taocrypt.micmask.inject.MicInjector.shellCmd("dumpsys deviceidle whitelist +$pkg; cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow")
            }.getOrElse { "ERR ${it.message}" }
            val ok = batteryWhitelisted()
            L.i("UI 电池白名单：${if (ok) "已加入" else "未加入"} 输出=${out.replace('\n', ';').take(200)}")
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                if (!ok) runCatching {
                    ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        android.net.Uri.parse("package:$pkg")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }.onFailure { L.w("UI 电池白名单 系统弹窗打开失败：${it.message}") }
                val vivo = android.os.Build.MANUFACTURER.equals("vivo", true) || android.os.Build.MANUFACTURER.equals("iqoo", true)
                toast(if (ok && vivo) tr("已加入电池白名单。vivo 还需在 设置 → 电池 → 后台耗电管理 里允许 MicMask 后台高耗电")
                      else if (ok) tr("已加入电池白名单") else tr("请在系统弹窗中允许忽略电池优化"))
                done(ok)
            }
        }
    }

    /** 设置页「兼容录音」：下次开始变声时生效 */
    fun setRecCompat(on: Boolean) {
        prefs.edit().putBoolean("rec_compat", on).apply()
        com.taocrypt.micmask.inject.MicInjector.recCompat = on
        L.i("UI 兼容录音 → $on")
        if (com.taocrypt.micmask.inject.MicInjector.liveOn) toast(tr("重新开始变声后生效"))
    }

    fun recCompat(): Boolean = com.taocrypt.micmask.inject.MicInjector.recCompat

    /** 生效范围：自动识别 / 手动选择目标应用 */
    fun scopeAuto(): Boolean = com.taocrypt.micmask.inject.MicInjector.scopeAuto
    fun setScopeAuto(on: Boolean) {
        prefs.edit().putBoolean("scope_auto", on).apply()
        com.taocrypt.micmask.inject.MicInjector.scopeAuto = on
        L.i("UI 生效范围 → ${if (on) "自动识别" else "手动"}")
    }

    /** 设置页权限模式：true=普通模式（扬声器外放/录播），false=Shizuku 实时注入 */
    fun setNormalMode(normal: Boolean) = setPermMode(if (normal) 2 else 0)

    /** 运行模式：0=Shizuku，1=ROOT，2=普通。切换后丢掉已连的注入服务，下次开始按新模式拉起 */
    fun setPermMode(mode: Int) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (inj.liveOn || _state.value.liveOn) { toast(tr("请先关闭变声，再切换模式")); return }
        // 从系统权限模式切回 Shizuku/ROOT/普通：先注销本进程里的注入服务（不在系统权限模式时不进这里）
        if (inj.privMode) {
            inj.resetBackend()
            inj.privMode = false
            prefs.edit().putBoolean("priv_mode", false).apply()
            _state.value = _state.value.copy(privMode = false)
            L.i("UI 关闭系统权限模式")
        }
        val normal = mode == 2; val root = mode == 1
        if (!normal && root != inj.rootMode) inj.resetBackend()
        prefs.edit().putBoolean("force_normal", normal).apply { if (!normal) putBoolean("root_mode", root) }.apply()
        inj.forceNormal = normal
        if (!normal) inj.rootMode = root
        _state.value = _state.value.copy(forceNormal = normal, rootMode = inj.rootMode)
        L.i("UI 权限模式 → ${listOf("Shizuku", "ROOT", "普通")[mode]}")
        if (!normal && !inj.shizukuPermitted()) requestShizuku() else refreshInjectState()
    }

    /** 系统权限模式开关（只有 App 被授予 MODIFY_AUDIO_ROUTING 时界面才显示）；关掉后回到之前的 Shizuku/ROOT 选择 */
    fun setPrivMode(on: Boolean) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (inj.liveOn || _state.value.liveOn) { toast(tr("请先关闭变声，再切换模式")); return }
        if (on == inj.privMode) return
        if (on && !inj.privGranted(ctx)) { toast(tr("系统权限不可用：请确认已刷入 MicMask 系统权限模块并重启手机")); return }
        inj.resetBackend()
        inj.privMode = on
        if (on) inj.forceNormal = false
        prefs.edit().putBoolean("priv_mode", on).apply { if (on) putBoolean("force_normal", false) }.apply()
        _state.value = _state.value.copy(privMode = on, forceNormal = inj.forceNormal)
        L.i("UI 系统权限模式 → ${if (on) "开" else "关"}")
        if (!on && !inj.forceNormal && !inj.shizukuPermitted()) requestShizuku() else refreshInjectState()
    }

    /** alpha.10：「未安装 Shizuku」弹窗 */
    val shizukuMissing = androidx.compose.runtime.mutableStateOf(false)
    /** 官方 Shizuku 包是否已安装（manifest <queries> 已声明）；没运行时才用来区分「没装」和「没启动」，第三方版 / Sui 运行着就不会走到这里 */
    private fun shizukuInstalled(): Boolean = runCatching {
        ctx.packageManager.getPackageInfo(com.taocrypt.micmask.inject.ShizukuCompatGate.OFFICIAL_PKG, 0); true
    }.getOrDefault(false)

    fun requestShizuku() {
        if (com.taocrypt.micmask.inject.MicInjector.rootMode) {
            com.taocrypt.micmask.inject.MicInjector.requestShizuku { ok ->
                if (!ok) toast(tr("没有获取到 Root 权限，请在 Magisk / KernelSU / APatch 里允许 MicMask"))
                android.os.Handler(android.os.Looper.getMainLooper()).post { refreshInjectState() }
            }
            return
        }
        if (!com.taocrypt.micmask.inject.MicInjector.shizukuRunning()) {
            // alpha.10（用户 12-15 16:57）：没装 Shizuku 时弹窗并给资源页按钮；装了没启动照旧提示启动服务
            if (!shizukuInstalled()) { L.i("Shizuku 授权：未检测到已安装的 Shizuku，弹窗引导去资源页"); shizukuMissing.value = true }
            else toast(tr("Shizuku 没有运行，请先打开 Shizuku 并启动服务"))
            refreshInjectState(); return
        }
        com.taocrypt.micmask.inject.MicInjector.requestShizuku(ctx) { ok ->
            L.i("Shizuku 授权结果：$ok")
            if (!ok) toast(tr("Shizuku 授权被拒绝"))
            android.os.Handler(android.os.Looper.getMainLooper()).post { refreshInjectState() }
        }
        refreshInjectState()
    }

    fun setQqInjectMode(v: Boolean) {
        prefs.edit().putBoolean("qqInjectMode", v).apply()
        VoiceSender.applyRoute(
            if (v) VoiceSender.Route.INJECT
            else if (_state.value.qqHeadsetMode) VoiceSender.Route.HEADSET
            else VoiceSender.Route.SPEAKER
        )
        _state.value = _state.value.copy(qqInjectMode = v)
        if (v && !com.taocrypt.micmask.inject.MicInjector.shizukuGranted()) requestShizuku()
        refreshInjectState()
    }

    fun setQqInjectTarget(pkg: String) {
        val p = pkg.trim()
        prefs.edit().putString("qqInjectTarget", p).apply()
        VoiceSender.injectTarget = p
        _state.value = _state.value.copy(qqInjectTarget = p)
        refreshInjectState()
    }

    /** 切换「耳机当虚拟麦」/「手机外放」 */
    fun setQqHeadsetMode(v: Boolean) {
        if (!_state.value.qqInjectMode)
            VoiceSender.applyRoute(if (v) VoiceSender.Route.HEADSET else VoiceSender.Route.SPEAKER)
        prefs.edit().putBoolean("qqHeadsetMode", v).apply()
        _state.value = _state.value.copy(qqHeadsetMode = v)
        refreshHeadsetState()
        L.i("QQ 代发路由 = ${if (v) "耳机" else "外放"}，耳机=${VoiceSender.hasHeadset(ctx)}")
    }

    /**
     * **点一次播一次**（主入口，也是悬浮球的行为）。
     *
     * 不依赖无障碍服务。用户在 QQ 前台按住说话前点一下即可。
     */
    fun playPendingNow() {
        VoiceSender.playNow(ctx)
        _state.value = _state.value.copy(
            qqPlaying = VoiceSender.isPlaying,
            qqHeadsetOn = VoiceSender.hasHeadset(ctx),
            qqBlockedByHeadset = VoiceSender.lastBlockedByHeadset,
        )
        // 输出设备名由 VoiceSender 异步解析，800ms 后（通常已解析完）再同步一次
        getApplication<Application>().let { app ->
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                _state.value = _state.value.copy(qqLastOutput = VoiceSender.lastOutputName)
            }, 800)
        }
    }

    /**
     * 无障碍**自动**触发时用的循环外放（`QQ_LOOP_SEC` 秒后自动停）。
     *
     * ⚠️ 手动操作不要走这里，用 [playPendingNow]（点一次播一次）。
     * 保留它是因为自动触发时用户还没切到 QQ，需要多响一会儿。
     */
    fun startQqLoop() {
        VoiceSender.playLoop(ctx, QQ_LOOP_SEC)
        _state.value = _state.value.copy(
            qqPlaying = VoiceSender.isPlaying,
            qqLastOutput = VoiceSender.lastOutputName,
            qqHeadsetOn = VoiceSender.hasHeadset(ctx),
            qqHeadsetName = VoiceSender.headsetName(ctx),
        )
    }

    fun stopQqLoop() {
        VoiceSender.stop()
        _state.value = _state.value.copy(qqPlaying = false)
    }

    /** 悬浮窗权限是否已授予 */
    fun canFloat(): Boolean = FloatingPlayService.canDraw(ctx)

    /** 打开系统「显示在其他应用上层」授权页 */
    fun requestFloatPermission() {
        runCatching {
            ctx.startActivity(
                android.content.Intent(
                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:" + ctx.packageName),
                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure { L.w("打开悬浮窗授权页失败：${it.message}") }
    }

    /**
     * 开关悬浮小窗。
     *
     * 没权限时不硬启动（系统会静默拒绝，用户看不到任何反馈），
     * 而是直接把授权页推出来。
     */
    fun setFloating(on: Boolean) {
        if (on && !canFloat()) {
            _state.value = _state.value.copy(toast = tr("请先授予「显示在其他应用上层」权限"))
            requestFloatPermission()
            return
        }
        FloatingPlayService.toggle(ctx, on)
        _state.value = _state.value.copy(qqFloating = on)
        L.i("悬浮小窗 = $on")
    }

    /** 从授权页返回时刷新（onResume 调用） */
    fun refreshFloatingState() {
        _state.value = _state.value.copy(
            qqFloating = FloatingPlayService.running,
            qqPendingName = VoiceSender.pendingFile?.name,
        )
    }
    // ------------------------------------------------ 常用语音（LFU 收藏）

    /** 重新读一次收藏列表（最多 10 条，按用得多的排前面） */
    fun refreshLibrary() {
        _state.value = _state.value.copy(library = TtsLibrary.list(ctx))
    }

    /**
     * 标记「用过一次」——试听、设为待发送时调用。
     *
     * 这是 LFU 的计数来源：淘汰时计数最小的先走，所以常用的不会被清掉。
     */
    fun touchLibrary(e: TtsLibrary.Entry) {
        TtsLibrary.touch(ctx, e)
        refreshLibrary()
    }

    /** 把收藏里的一条设为「待发送」，悬浮球/设置页播的就是它 */
    fun useLibraryAsPending(e: TtsLibrary.Entry) {
        touchLibrary(e)
        armQqPending(e.file)
        _state.value = _state.value.copy(toast = tr("已设为待发送：{0}", e.preview))
    }

    fun deleteLibrary(e: TtsLibrary.Entry) {
        TtsLibrary.remove(ctx, e)
        // 删掉的正好是待发送那条时，一起解绑，免得播一个已经不存在的文件
        if (VoiceSender.pendingFile?.absolutePath == e.file.absolutePath) {
            VoiceSender.clear()
            _state.value = _state.value.copy(qqPendingName = null)
        }
        refreshLibrary()
    }

    fun clearToast() { _state.value = _state.value.copy(toast = null) }
    fun clearError() { _state.value = _state.value.copy(error = null) }

    // ---------------------------------------------------------------- 录音

    /** RECORD_AUDIO 是否已授权（UI 层据此决定是先要权限还是直接开录） */
    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun startRecording() {
        val s = _state.value
        if (s.recording) return
        if (!hasMicPermission()) {
            _state.value = s.copy(error = tr("需要麦克风权限才能录音"))
            return
        }
        val err = recorder.start()
        if (err != null) _state.value = _state.value.copy(error = err)
    }

    /**
     * 停止录音。录到的内容会**同时**成为变声输入和合成参考音频的默认值 ——
     * 用户录一遍自己的声音，两个页都能直接用上。
     */
    fun stopRecording() {
        val s = _state.value
        if (!s.recording) return
        val r = recorder.stop()
        if (r == null) {
            _state.value = s.copy(toast = tr("录音太短（不足 0.3 秒），已丢弃"))
            return
        }
        pending16k = r.samples16k
        pendingSrc = null
        val desc = buildString {
            append(tr("录音 %.1f 秒 · %d Hz · 已重采样到 16 kHz").format(r.seconds, r.originRate))
            if (r.clipped) append(tr(" · 峰值偏大，可能削波"))
            if (r.tooQuiet) append(tr(" · 几乎没有声音"))
        }
        L.i("录音 → 变声输入：${r.file.absolutePath}")
        _state.value = s.copy(
            recording = false,
            recFile = r.file,
            recSeconds = r.seconds,
            recCount = s.recCount + 1,
            error = null,
            toast = when {
                r.tooQuiet -> tr("录到的几乎都是底噪，请检查麦克风后重录")
                r.clipped -> tr("录音完成，但音量偏大，建议离麦克风远一点")
                else -> tr("录音完成，已作为变声输入")
            },
            ttsRefFile = s.ttsRefFile ?: r.file,
            ttsRefName = s.ttsRefName ?: r.file.name,
        )
    }

    fun cancelRecording() {
        recorder.cancel()
        _state.value = _state.value.copy(recording = false, recElapsedMs = 0L, recLevel = 0f)
    }

    /** 把之前录的某一条回放素材设为变声输入（不进录音器，直接读 wav） */
    fun useRecordingAsInput(f: File) {
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val raw = Wav.read(f)
                val mono16k = if (raw.sampleRate == AudioIo.TARGET_SR) raw.samples
                else micmask.core.Resampler.convert(raw.samples, raw.sampleRate, AudioIo.TARGET_SR)
                AudioIo.preprocess16k(mono16k)
                pending16k = mono16k
                pendingSrc = null
                _state.value = _state.value.copy(error = null)
            } catch (t: Throwable) {
                L.e("读取录音失败", t)
                _state.value = _state.value.copy(error = tr("读取录音失败：{0}", t.message))
            }
        }
    }

    fun listRecordings(): List<File> = AudioIo.listWavs(ctx, "recordings")

    /** 通过文件选择器把音频导入历史录音（解码成 16k wav 存到 recordings/） */
    fun importRecordings(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _state.value = _state.value.copy(error = null)
        viewModelScope.launch(Dispatchers.Default) {
            var ok = 0; val fail = mutableListOf<String>()
            uris.forEachIndexed { i, u ->
                runCatching {
                    val d = AudioIo.decodeTo16k(ctx, u)
                    val base = d.sourceName.substringBeforeLast('.').replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").take(40).ifBlank { "audio" }
                    var name = "imp_$base"; var k = 1
                    while (File(AudioIo.recordingsDir(ctx), "$name.wav").exists()) name = "imp_${base}_${++k}"
                    AudioIo.saveLocalWav(ctx, d.samples, 16000, "recordings", name, normalize = false)
                    ok++
                }.onFailure { L.e("导入录音失败 $u", it); fail += AudioIo.displayName(ctx, u) }
            }
            L.i("导入历史录音 $ok/${uris.size}")
            _state.value = _state.value.copy(recCount = listRecordings().size,
                toast = tr("已导入 {0} 条到历史录音", ok) + if (fail.isNotEmpty()) tr("，{0} 条失败：{1}", fail.size, fail.joinToString("、")) else "")
        }
    }

    /** 删除历史录音（多选）；删到当前录音时回落到最新一条 */
    fun deleteRecordings(files: Collection<File>): Int {
        val n = files.count { it.delete() }
        val all = AudioIo.listWavs(ctx, "recordings")
        val s = _state.value
        _state.value = s.copy(recCount = all.size,
            recFile = s.recFile?.takeIf { it.exists() },
            ttsRefFile = s.ttsRefFile?.takeIf { it.exists() },
            ttsRefName = if (s.ttsRefFile?.exists() == false) null else s.ttsRefName,
            toast = tr("已删除 {0} 条录音", n))
        if (_state.value.recFile == null) restoreLastRecording()
        L.i("删除录音 $n 条，剩 ${all.size}")
        return n
    }

    private fun restoreLastRecording() {
        val all = AudioIo.listWavs(ctx, "recordings")
        val latest = all.firstOrNull() ?: return
        _state.value = _state.value.copy(
            recFile = latest,
            recCount = all.size,
            recSeconds = try {
                val d = Wav.read(latest)
                d.samples.size.toFloat() / d.sampleRate
            } catch (_: Throwable) {
                0f
            },
            ttsRefFile = _state.value.ttsRefFile ?: latest,
            ttsRefName = _state.value.ttsRefName ?: latest.name,
        )
    }

    // ---------------------------------------------------------------- 合成（GPT-SoVITS）

    fun refreshTtsModels() {
        // 首次调用时把打包进 APK 的文本前端（symbols/syl/charmap/poly/phrases/p2s/
        // bert_vocab）与 4 个参考特征 .refbin 解包到工作目录。缺表 → G2P 全 UNK；
        // 缺 refbin → 情绪列表为空、合成不可用。
        val unpacked = TtsAssetStore.unpackTextAssets(ctx)
        if (unpacked > 0) L.i("首次解包 TTS 文本资源 $unpacked 个文件")

        val st = TtsAssetStore.status(ctx)
        val refs = TtsAssetStore.refsReady(ctx)
        _state.value = _state.value.copy(
            ttsDir = TtsAssetStore.dir(ctx).absolutePath,
            ttsModelItems = st.items,
            ttsReady = st.ready && refs.isNotEmpty(),
            ttsMissing = st.missing,
            ttsRefsReady = refs,
            ttsEmotion = _state.value.ttsEmotion.let { e ->
                if (e in refs) e else (refs.firstOrNull() ?: "calm")
            },
        )
        val assetsOk = TtsAssetStore.assetsReady(ctx)
        L.i("refreshTtsModels ready=${st.ready} assets=$assetsOk refs=$refs " +
            "missing=${st.missing} 总模型 ${"%.1f".format(st.totalMb)} MB")
    }

    fun setTtsEmotion(emo: String) {
        if (emo !in RefFeatureStore.EMOTIONS) return
        L.i("TTS 情绪切换 -> $emo (${RefFeatureStore.LABELS[emo]})")
        _state.value = _state.value.copy(ttsEmotion = emo)
    }

    fun setTtsText(v: String) { _state.value = _state.value.copy(ttsText = v) }
    fun setTtsRefText(v: String) { _state.value = _state.value.copy(ttsRefText = v) }

    fun setTtsLang(v: String) {
        prefs.edit().putString("ttsLang", v).apply()
        _state.value = _state.value.copy(ttsLang = v)
    }

    fun setTtsSpeed(v: Float) {
        prefs.edit().putFloat("ttsSpeed", v).apply()
        _state.value = _state.value.copy(ttsSpeed = v)
    }

    fun setTtsTemperature(v: Float) {
        prefs.edit().putFloat("ttsTemperature", v).apply()
        _state.value = _state.value.copy(ttsTemperature = v)
    }

    fun setTtsTopK(v: Int) {
        prefs.edit().putInt("ttsTopK", v).apply()
        _state.value = _state.value.copy(ttsTopK = v)
    }

    fun setTtsTopP(v: Float) {
        prefs.edit().putFloat("ttsTopP", v).apply()
        _state.value = _state.value.copy(ttsTopP = v)
    }

    fun setTtsRepetition(v: Float) {
        prefs.edit().putFloat("ttsRepetition", v).apply()
        _state.value = _state.value.copy(ttsRepetition = v)
    }

    /** 文字转语音：语速和高级采样参数恢复默认（语气不动） */
    fun resetTtsParams() {
        prefs.edit().remove("ttsSpeed").remove("ttsTemperature").remove("ttsTopK").remove("ttsTopP").remove("ttsRepetition").apply()
        _state.value = _state.value.copy(ttsSpeed = 1.0f, ttsTemperature = 1.0f, ttsTopK = 15, ttsTopP = 1.0f, ttsRepetition = 1.35f)
    }

    /** 用录音目录里最新的一条当参考音频 */
    fun useLatestRecordingAsRef() {
        val f = listRecordings().firstOrNull()
        if (f == null) {
            _state.value = _state.value.copy(error = tr("还没有录过音，先去变声页录一段"))
            return
        }
        _state.value = _state.value.copy(ttsRefFile = f, ttsRefName = f.name, toast = tr("参考音频已设为 {0}", f.name))
    }

    /** 选一个文件当参考音频（拷进 tts_ref 目录，采样率统一到 16k） */
    fun importTtsRef(uri: Uri) {
        _state.value = _state.value.copy(ttsBusy = true, ttsStage = tr("准备参考音频"), ttsProgress = 0.1f, error = null)
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val d = AudioIo.decodeTo16k(ctx, uri)
                val name = "ref_" + SimpleDateFormat("MMdd_HHmmss", Locale.US).format(Date())
                val f = AudioIo.saveLocalWav(ctx, d.samples, AudioIo.TARGET_SR, "tts_ref", name, normalize = false)
                _state.value = _state.value.copy(
                    ttsBusy = false, ttsStage = "", ttsProgress = 0f,
                    ttsRefFile = f, ttsRefName = f.name,
                    toast = tr("参考音频已导入（%.1f 秒）").format(d.samples.size / 16000f),
                )
            } catch (t: Throwable) {
                L.e("导入参考音频失败", t)
                _state.value = _state.value.copy(ttsBusy = false, ttsStage = "", error = tr("导入参考音频失败：{0}", t.message))
            }
        }
    }

    /**
     * 合成语音：前置校验 → 后台跑 TtsEngine → 结果落盘 → 装载为「待发送」。
     *
     * 校验顺序刻意排在起协程之前，因为这三类是用户最容易撞上的：
     * ① 没输文本 ② 模型没就位 ③ 参考特征没放。
     * 直接弹提示比起协程后再抛异常好排查得多。
     *
     * ⚠️ AR 循环在真机上要跑几十秒到两分钟，**必须有进度回调**（见 runSynthesis 的
     * onStep）。早期版本没有回调，进度条一直卡在 30%，用户报的就是「卡死/闪退」。
     */
    fun synthesizeTts() {
        val s = _state.value
        if (s.ttsBusy) return

        if (s.ttsText.isBlank()) {
            _state.value = s.copy(error = tr("请先输入要合成的文本"))
            return
        }
        if (s.ttsMissing.isNotEmpty()) {
            _state.value = s.copy(
                error = tr("合成模型未就位，缺少：") + s.ttsMissing.joinToString("、") +
                    tr("\n放到 {0}", s.ttsDir)
            )
            return
        }
        if (s.ttsRefsReady.isEmpty()) {
            _state.value = s.copy(
                error = tr("还没有参考特征。把 ref_*.refbin 放到 {0}/ref/ 后重试", s.ttsDir)
            )
            return
        }

        val emo = s.ttsEmotion
        val text = s.ttsText.trim()
        _state.value = s.copy(
            ttsBusy = true, ttsLog = "", error = null, ttsResultFile = null,
            ttsStage = tr("加载引擎…"), ttsProgress = 0f,
            ttsArSteps = 0, ttsMsPerStep = 0.0, ttsRms = 0f,
        )

        viewModelScope.launch {
            try {
                val out = withContext(Dispatchers.Default) { runSynthesis(text, emo) }
                val (file, info) = out
                // 合成成功即装载为「待发送」，QQ 录音时会自动外放它
                armQqPending(file)
                // 同时收进「常用语音」收藏：合成一次要几十秒，不留下就得重跑
                TtsLibrary.add(ctx, file, text, emo)
                refreshLibrary()
                BeaconHub.event("tts", mapOf("sec" to info.seconds.toInt(), "chars" to text.length))
                _state.value = _state.value.copy(
                    ttsBusy = false, ttsResultFile = file, ttsResultSeconds = info.seconds,
                    ttsElapsedMs = info.totalMs, ttsStage = tr("完成"),
                    ttsProgress = 1f, ttsLog = info.log,
                    ttsArSteps = info.steps, ttsMsPerStep = info.msPerStep,
                    ttsRms = info.rms, toast = tr("合成完成（%s）").format(
                        RefFeatureStore.LABELS[emo]?.let { tr(it) } ?: emo),
                )
            } catch (t: Throwable) {
                L.e("合成失败", t)
                // 带上异常类名：G2P 空、ONNX 形状不匹配、OOM 从 message 上很难区分
                val kind = t.javaClass.simpleName
                _state.value = _state.value.copy(
                    ttsBusy = false, ttsStage = tr("失败"),
                    error = tr("合成失败（{0}）：{1}", kind, t.message ?: tr("无详细信息")),
                )
            }
        }
    }

    private class SynthInfo(
        val seconds: Float, val totalMs: Long, val steps: Int,
        val msPerStep: Double, val rms: Float, val log: String,
    )

    /** 真正的合成流程（后台线程）：G2P -> BERT -> encoder -> AR -> vits */
    private fun runSynthesis(text: String, emo: String): Pair<File, SynthInfo> {
        val t0 = System.currentTimeMillis()
        val sb = StringBuilder()

        // 引擎按需加载（615 MB 模型，不想拖慢启动）
        var e = ttsEngine
        if (e == null || !e.loaded) {
            runCatching { e?.close() }
            val ne = TtsEngine(TtsAssetStore.dir(ctx), TtsAssetStore.dir(ctx))
            val info = ne.load(threads = 4)
            sb.append(tr("引擎加载：")).append(info).append('\n')
            L.i("TtsEngine $info")
            if (!ne.loaded) {
                ne.close()
                error(tr("TTS 引擎加载失败：{0}", info))
            }
            ttsEngine = ne
            e = ne
        }
        _state.value = _state.value.copy(ttsStage = tr("读取参考特征…"), ttsProgress = 0.1f)

        val ref = RefFeatureStore.load(ctx, emo)
            ?: error(tr("读取参考特征失败：ref_{0}.refbin", emo))
        val refText = RefFeatureStore.REF_TEXTS[emo] ?: ""

        _state.value = _state.value.copy(
            ttsStage = tr("推理中（AR 循环）…"), ttsProgress = 0.3f)

        // ⚠️ onStep 必须传：AR 循环在真机上要跑几十秒到两分钟，
        // 不回调的话进度条会一直停在一个值上，用户看到的就是「点下去没反应」，
        // 很容易被当成「卡死 / 合成失败 / 闪退」。
        val tAr = System.currentTimeMillis()
        val (audio, tm) = e!!.synthesize(
            text = text,
            refText = refText,
            ref = ref.feat,
            temperature = _state.value.ttsTemperature,
            topK = _state.value.ttsTopK,
            topP = _state.value.ttsTopP,
            repetition = _state.value.ttsRepetition,
            minSteps = 45,
            onStep = { step ->
                // AR 长度未知，用「已跑步数」做渐进式进度（每步最多推进到 90%）
                val p = (0.3f + 0.6f * (1f - kotlin.math.exp(-step / 60f))).coerceAtMost(0.9f)
                // 每 10 步打一条日志：UI 看不到进度条时，靠 logcat 也能确认「活着在跑」
                if (step % 10 == 0) {
                    L.i("tts> AR 第 %d 步，已用 %.1f 秒".format(step, (System.currentTimeMillis() - tAr) / 1000f))
                }
                _state.value = _state.value.copy(
                    ttsStage = tr("推理中（AR 第 %d 步，%.0f 秒）…").format(
                        step, (System.currentTimeMillis() - tAr) / 1000f),
                    ttsProgress = p,
                    ttsArSteps = step,
                )
            },
        )

        sb.append("G2P %d ms\n".format(tm.g2pMs))
        sb.append("BERT %d ms\n".format(tm.bertMs))
        sb.append("encoder %d ms\n".format(tm.encoderMs))
        sb.append("prefill %d ms\n".format(tm.prefillMs))
        sb.append(tr("AR %d 步 %.1f ms/帧 共 %d ms\n").format(
            tm.arSteps, tm.msPerStep(), tm.arMs))
        sb.append("vits %d ms\n".format(tm.vitsMs))
        sb.append(tr("合计 %d ms\n").format(tm.totalMs))

        // 归一化防削波，再落盘
        var peak = 0f
        for (v in audio) if (abs(v) > peak) peak = abs(v)
        val gain = if (peak > 0.999f) 0.999f / peak else 1f
        var sq = 0.0
        for (i in audio.indices) {
            audio[i] *= gain
            sq += audio[i].toDouble() * audio[i]
        }
        val rms = Math.sqrt(sq / audio.size).toFloat()
        sb.append(tr("峰值 %.4f 增益 %.3f rms %.5f\n").format(peak, gain, rms))

        if (peak > 0.999f) {
            L.w("合成削波（峰值 %.4f），已按 %.3f 归一化".format(peak, gain))
        }

        val stamp = SimpleDateFormat("MMdd_HHmmss", Locale.US).format(Date())
        // saveLocalWav 内部还会再做一次归一化（preprocess16k），
        // 这里传 normalize=false 自己控制增益，否则二次缩放会掩盖真实 rms。
        val f = AudioIo.saveLocalWav(
            ctx, audio, TtsEngine.SAMPLE_RATE, "tts", "tts_${emo}_$stamp",
            normalize = false,
        )
        sb.append(tr("输出 ")).append(f.absolutePath).append('\n')

        val totalMs = System.currentTimeMillis() - t0
        sb.append(tr("墙钟 %d ms").format(totalMs))

        return f to SynthInfo(
            seconds = audio.size.toFloat() / TtsEngine.SAMPLE_RATE,
            totalMs = totalMs, steps = tm.arSteps, msPerStep = tm.msPerStep(),
            rms = rms, log = sb.toString(),
        )
    }

    /** 取消加载：关闭文件变声引擎释放内存（转换中不允许） */


    // ---------------------------------------------------------------- 输入通路

    private val audioExts = setOf("wav", "mp3", "m4a", "aac", "flac", "ogg")

    /** 扫描 App 私有目录（外部优先）里的音频文件，按名字排序 */

    /**
     * 免文件选择器的导入：把 wav/mp3 丢进 App 私有目录，点一下就能载入。
     * 模拟器 / 真机自动化都用这条路。
     */

    /**
     * 分享 / 打开方式进来的文件（round10：分享菜单合并为一个「导入到 MicMask」，App 内按后缀分流）：
     *  .mim3 → 导入音效包；模型文件（zip / pth / onnx / index / bin）→ 模型导入；
     *  普通音频（mp3 / wav / m4a / ogg / flac 等，或 MIME 以 audio/ 开头）→ 弹窗选「文件变声 / 导入本地音频 / 加入音效包」；其余提示无法识别。
     * toSfx：旧版 .SfxImport 别名（已删除）的入口标记，保留兼容：为 true 时音频直接加入音效包不再询问。
     * 返回要打开的页面（"@sfx" = 音效页，"file" = 文件变声），null = 不跳转（含等待用户在弹窗里选择）
     */
    fun handleShared(uris: List<Uri>, toSfx: Boolean = false): String? {
        fun nameOf(u: Uri) = (runCatching { AudioIo.displayName(ctx, u) }.getOrNull() ?: u.lastPathSegment ?: "").lowercase()
        val names = uris.associateWith { nameOf(it) }
        fun ext(u: Uri) = names[u]!!.substringAfterLast('.', "").substringBefore('?')
        val mim3 = uris.filter { ext(it) == "mim3" || SoundBoard.isMim3(ctx, it) }
        val audio = (uris - mim3.toSet()).filter { u ->
            ext(u) in SHARE_AUDIO_EXT || (ext(u) !in SHARE_KNOWN_OTHER && runCatching { ctx.contentResolver.getType(u) }.getOrNull()?.startsWith("audio/") == true)
        }
        val unknown = uris - mim3.toSet() - audio.toSet()
        L.i("分享导入：音效包 ${mim3.size} 个，音频 ${audio.size} 个，无法识别 ${unknown.size} 个（${names.values.joinToString().take(200)}）")
        if (unknown.isNotEmpty()) toast(tr("无法识别：{0}。支持 .mim3 音效包和常见音频（mp3 / wav / m4a / ogg / flac 等）",
            unknown.joinToString("、") { names[it]!!.ifEmpty { it.lastPathSegment ?: "?" } }.take(120)))
        var route: String? = null
        if (mim3.isNotEmpty()) { setSfxTab(0); importSounds(mim3, fx = true); route = "@sfx" }
        if (audio.isNotEmpty()) {
            if (toSfx) { setSfxTab(0); importToGroup(audio, tr("我的音效")); return "@sfx" }
            _state.value = _state.value.copy(shareAudioAsk = audio)
            return null
        }
        return route
    }

    /** round10：分享进来的普通音频，用户在弹窗里选了去向：false → 加入音效包「我的音效」；返回要打开的页面 */
    fun shareAudioChoose(toFile: Boolean?): String? {
        val audio = _state.value.shareAudioAsk
        _state.value = _state.value.copy(shareAudioAsk = emptyList())
        if (audio.isEmpty() || toFile == null) { if (audio.isNotEmpty()) L.i("分享音频：用户取消"); return null }
        L.i("分享音频 ${audio.size} 个 → 加入音效包")
        setSfxTab(0); importToGroup(audio, tr("我的音效")); return "@sfx"
    }

    /** 分享进来的普通音频 → 导入「本地音频」（2.1.1-alpha.27）：拷到私有目录再解码，名字取文件名；返回要打开的页面 */
    fun shareAudioToLocal(): String? {
        val audio = _state.value.shareAudioAsk
        _state.value = _state.value.copy(shareAudioAsk = emptyList())
        if (audio.isEmpty()) return null
        if (_state.value.sfxBusy.isNotEmpty()) { _state.value = _state.value.copy(toast = tr("正在导入，完成后再分享过来")); return null }
        L.i("分享音频 ${audio.size} 个 → 本地音频")
        setSfxTab(1)
        viewModelScope.launch {
            var ok = 0; val fails = ArrayList<String>()
            audio.forEachIndexed { i, u ->
                _state.value = _state.value.copy(sfxBusy = tr("正在导入 {0}/{1}…", i + 1, audio.size))
                kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { SoundBoard.importShared(ctx, u, SoundBoard.PACK_LOCAL) } }
                    .onSuccess { ok++ }.onFailure { L.e("分享音频导入本地音频失败", it); fails += it.message ?: it.javaClass.simpleName }
            }
            _state.value = _state.value.copy(sfxBusy = "", sounds = SoundBoard.list(ctx),
                toast = if (ok == 0) tr("导入失败：{0}", fails.firstOrNull() ?: tr("未知错误"))
                        else tr("已导入 {0} 个到本地音频", ok) + if (fails.isNotEmpty()) tr("，{0} 个失败：{1}", fails.size, fails.first()) else "")
        }
        return "@sfx"
    }

    /** QQ / 微信语音是 SILK 编码（文件头 #!SILK_V3，微信前面多一个 0x02），系统解码器不认 */

    /** 用一段已经解好的 16k 音频（模拟器/测试注入用） */


    private class FileVcCancelled : RuntimeException("cancelled")
    @Volatile private var fileCancel = false

    /** 在每个约 30 s 处的 ±5 s 内找 20 ms 窗口绝对值和最小的位置（10 ms 步进） */

    // ---------------------------------------------------------------- 结果历史 / 导出



    /** 导出：wav 原样，m4a 用系统 AAC 编码；都存进「音乐/MicMask」 */

    /** 系统分享（发给 QQ / 微信等） */

    // ---------------------------------------------------------------- 调试通路

    /**
     * DEBUG 专用：耳机回环自测。
     *
     * 外部私有目录放 `LOOPTEST` 文件即触发；待播放音频取 `qq_pending.txt` 第 2 行。
     * 结果写 `looptest_result.txt`（中文 log 在 PowerShell 里会乱码，所以落盘）。
     *
     * 目的：验证「耳机喇叭放的声音能不能被耳机麦收回去」——
     * 这是蓝牙耳机当虚拟麦克风方案的唯一成立条件。
     */

    /**
     * DEBUG 专用：App 外部私有目录里若存在 `AUTORUN` 文件，则跳过所有 UI 交互，
     * 直接「加载模型 → 导入第一段音频 → 转换 → 存盘」。
     *
     * 模拟器/真机无人值守验证用；release 包里这个文件不存在，自然不触发。
     */

    /**
     * TTS 无人值守通路（调试用）。
     *
     * 真机上 `adb shell input text` 无法输入中文，所以合成验证走文件驱动：
     * ```
     * <外部目录>/TTSAUTORUN      存在即触发（内容忽略）
     * <外部目录>/tts_text.txt    要合成的文本（UTF-8）
     * <外部目录>/tts_emo.txt     可选，joy|sad|angry|calm
     * <外部目录>/tts_seed.txt    可选，采样种子（默认 11）
     * ```
     * 结果 wav 落在 `<外部目录>/output/`。
     */
    /**
     * TTS 无人值守通路（仅 debug 包）。
     *
     * 真机上 `adb shell input text` 无法输入中文，所以合成验证走文件驱动：
     * ```
     * <外部目录>/TTSAUTORUN      存在即触发（内容忽略）
     * <外部目录>/tts_text.txt    要合成的文本（UTF-8）
     * <外部目录>/tts_emo.txt     可选，joy|sad|angry|calm（默认 calm）
     * <外部目录>/tts_seed.txt    可选，采样种子（默认 11）
     * <外部目录>/tts_threads.txt 可选，ORT 线程数（默认 4）
     * ```
     * 结果 wav 落在 `<外部目录>/output/tts/`。
     */
    private fun ttsAutoRunIfRequested() {
        if (!BuildConfig.DEBUG) return
        val ext = ctx.getExternalFilesDir(null) ?: return
        if (!File(ext, "TTSAUTORUN").exists()) return
        val textFile = File(ext, "tts_text.txt")
        if (!textFile.exists()) { L.w("TTSAUTORUN 存在但缺 tts_text.txt"); return }
        L.i("=== TTSAUTORUN 触发 ===")
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val text = textFile.readText(Charsets.UTF_8).trim()
                val emo = File(ext, "tts_emo.txt").let {
                    if (it.exists()) it.readText().trim().lowercase() else "calm"
                }
                val seed = File(ext, "tts_seed.txt").let {
                    if (it.exists()) it.readText().trim().toLongOrNull() ?: 11L else 11L
                }
                val thr = File(ext, "tts_threads.txt").let {
                    if (it.exists()) it.readText().trim().toIntOrNull() ?: 4 else 4
                }
                L.i("tts-autorun> text=\"$text\" emo=$emo seed=$seed threads=$thr")

                // 诊断开关：写 tts_uipath.txt=1 就走**完整 UI 路径**（synthesizeTts），
                // 用来区分「引擎本身的问题」和「UI 编排层的问题」。
                // 用户报「合成失败/闪退」但 AUTORUN 直接调引擎是好的 —— 差异必在编排层。
                if (File(ext, "tts_uipath.txt").let { it.exists() && it.readText().trim() == "1" }) {
                    L.i("tts-autorun> 走 UI 路径（synthesizeTts）")
                    _state.value = _state.value.copy(
                        ttsText = text,
                        ttsEmotion = if (emo in RefFeatureStore.EMOTIONS) emo else "calm",
                    )
                    withContext(Dispatchers.Main) { synthesizeTts() }
                    return@launch
                }

                // 1) 加载引擎（assetsDir == modelDir：文本表与模型同目录）
                val dir = TtsAssetStore.dir(ctx)
                val e = TtsEngine(dir, dir)
                L.i("tts-autorun> " + e.load(thr))

                // 2) 参考特征
                val loaded = RefFeatureStore.load(ctx, emo)
                    ?: throw IllegalStateException("缺少 ref_$emo.refbin")
                val ref = loaded.feat
                L.i("tts-autorun> ref $emo sslLen=${ref.sslLen} prompt=${ref.prompt.size} refer=${ref.refer.size}")

                // 3) 合成
                val refText = RefFeatureStore.REF_TEXTS[emo] ?: ""
                val t0 = System.currentTimeMillis()
                val (audio, tm) = e.synthesize(
                    text = text,
                    refText = refText,
                    ref = ref,
                    temperature = _state.value.ttsTemperature,
                    topK = _state.value.ttsTopK,
                    topP = _state.value.ttsTopP,
                    repetition = _state.value.ttsRepetition,
                    minSteps = 45,
                    seed = seed,
                    noiseSeed = seed,
                )
                val ms = System.currentTimeMillis() - t0

                var peak = 0f
                var sum = 0.0
                for (v in audio) {
                    val a = kotlin.math.abs(v)
                    if (a > peak) peak = a
                    sum += v.toDouble() * v
                }
                val rms = kotlin.math.sqrt(sum / audio.size.coerceAtLeast(1)).toFloat()

                val savedFile = AudioIo.saveLocalWav(
                    ctx, audio, TtsEngine.SAMPLE_RATE, "tts", "tts_${emo}_aut$seed", normalize = false
                )
                L.i("tts-autorun> 耗时 g2p=${tm.g2pMs} bert=${tm.bertMs} encoder=${tm.encoderMs} " +
                    "prefill=${tm.prefillMs} ar=${tm.arMs}(${tm.arSteps} 步, ${"%.2f".format(tm.msPerStep())}ms/步) " +
                    "vits=${tm.vitsMs} 合计=${ms}ms")
                L.i("tts-autorun> 音频 ${audio.size} 点 @32k = ${"%.2f".format(audio.size / 32000f)}s " +
                    "peak=${"%.4f".format(peak)} rms=${"%.5f".format(rms)}")
                L.i("=== TTSAUTORUN DONE === ${savedFile.absolutePath}")

                // ttsEmotion 必须同步，否则结果卡会显示上一次（或默认）的情绪名，
                // 出现「文件是 sad 却显示平淡」这种对不上的情况。
                _state.value = _state.value.copy(
                    ttsBusy = false,
                    ttsEmotion = if (emo in RefFeatureStore.EMOTIONS) emo else "calm",
                    ttsArSteps = tm.arSteps,
                    ttsMsPerStep = tm.msPerStep(),
                    ttsRms = rms,
                    ttsResultFile = savedFile,
                    ttsResultSeconds = audio.size / 32000f,
                    ttsElapsedMs = ms,
                )
            } catch (t: Throwable) {
                L.e("=== TTSAUTORUN FAILED ===", t)
                _state.value = _state.value.copy(error = "tts autorun 失败：${t.message}")
            }
        }
    }

    override fun onCleared() {
        if (current === this) current = null
        super.onCleared()
        recorder.release()
    }

    @Suppress("unused")
    private suspend fun unusedWithContext() = withContext(Dispatchers.Default) { Unit }
}
