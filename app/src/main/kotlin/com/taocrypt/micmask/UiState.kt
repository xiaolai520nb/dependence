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

data class UiState(
    val modelDir: String = "",

    // ---- 首次启动从 APK 内解包模型（全量包才有事做） ----
    val importing: Boolean = false,
    val importDone: Int = 0,
    val importTotal: Int = 0,
    val importName: String = "",




    /** 文件变声：点开始变声后为 true（转换中+完成后保持，用于 file_result 推荐位）；换输入/失败时清掉 */

    val error: String? = null,
    val toast: String? = null,

    // ---------------------------------------------------------------- 录音
    val recording: Boolean = false,
    val recElapsedMs: Long = 0L,
    /** 0..1 实时电平 */
    val recLevel: Float = 0f,
    /** 0..1 本次录音峰值电平，贴 1 说明可能削波 */
    val recPeakLevel: Float = 0f,
    val recSampleRate: Int = 0,
    /** 最近一次录音落盘的 wav（原始采样率） */
    val recFile: File? = null,
    val recSeconds: Float = 0f,
    val recCount: Int = 0,

    // ---------------------------------------------------------------- 合成（GPT-SoVITS）
    val ttsDir: String = "",
    val ttsModelItems: List<TtsAssetStore.Item> = emptyList(),
    val ttsReady: Boolean = false,
    val ttsMissing: List<String> = emptyList(),
    /** 已就绪的情绪参考特征（joy/sad/angry/calm 的子集） */
    val ttsRefsReady: List<String> = emptyList(),
    /** 当前选中的情绪 */
    val ttsEmotion: String = "calm",

    val ttsText: String = "",
    val ttsRefText: String = "",
    val ttsLang: String = "zh",
    val ttsSpeed: Float = 1.0f,
    val ttsTemperature: Float = 1.0f,
    val ttsTopK: Int = 15,
    val ttsTopP: Float = 1.0f,
    val ttsRepetition: Float = 1.35f,
    /** 选用的参考音频（未指定时用录音目录里最新的一条） */
    val ttsRefFile: File? = null,
    val ttsRefName: String? = null,

    val ttsBusy: Boolean = false,
    val ttsStage: String = "",
    val ttsProgress: Float = 0f,
    val ttsResultFile: File? = null,
    val ttsResultSeconds: Float = 0f,
    val ttsElapsedMs: Long = 0L,
    val ttsLog: String = "",

    /** 合成指标（对齐 PC 管线，便于 A/B） */
    val ttsArSteps: Int = 0,
    val ttsMsPerStep: Double = 0.0,
    val ttsRms: Float = 0f,

    /** 常用语音收藏（最多 10 条，LFU 淘汰）。合成耗时长，留一份便于复用。 */
    val library: List<TtsLibrary.Entry> = emptyList(),

    // 参数
    /** 0 = 跟随 ORT 默认线程数（与 PC 基准一致；显式设值会改变 INT8 图的数值，见 VcEngine.load 注释） */

    // ---------------- QQ 语音代发 ----------------
    /** 总开关：允许在 QQ 录音时自动外放语音 */
    val qqAutoSend: Boolean = false,
    /** 无障碍服务是否已在系统设置里开启（开启只能在设置里手动做） */
    val qqWatchEnabled: Boolean = false,
    /** 当前待发送的语音文件名（null = 还没有） */
    val qqPendingName: String? = null,
    /** 是否正在外放 */
    val qqPlaying: Boolean = false,
    /** 音频路由：耳机（已证伪）还是手机外放（默认，唯一可行） */
    val qqHeadsetMode: Boolean = false,
    /** 悬浮小窗是否已开启（服务在跑） */
    val qqFloating: Boolean = false,
    /** 当前是否插着/连着耳机 */
    val qqHeadsetOn: Boolean = false,
    /** 当前耳机名 */
    val qqHeadsetName: String = "",
    /** 实际输出设备名（排查用） */
    val qqLastOutput: String = "",
    /** 上次播放是否因为连着耳机而没真正外放（QQ 会录成静音） */
    val qqBlockedByHeadset: Boolean = false,
    /** 测试版：Shizuku 注入模式（不外放，直接接管目标 App 麦克风） */
    val qqInjectMode: Boolean = false,
    val qqSelfTesting: Boolean = false,
    val liveOn: Boolean = false,
    val liveSemis: Float = 0f,
    /** 录制预览倒计时（秒，0=空闲） */
    val previewLeft: Int = 0,
    /** 录制预览阶段：0 空闲 1 录制中 2 转换中（等变声尾巴） 3 播放中；previewLeft 在 3 时是剩余秒数 */
    val previewPhase: Int = 0,
    /** true=通话模式（系统回声消除+降噪，外放不串音）；false=原始麦克风（音质优先，建议戴耳机） */
    val liveAec: Boolean = true,
    /** 本机性能测试结果（空=还没测） */
    /** 文件变声页：正在读取/解码选中的音频（显示在输入卡片里），值为文件名 */
    /** 热切换音色时 shell 引擎当前阶段（显示在音色列表项上），空=没在切换 */
    /** 变声中热切换音色：新音色还没真正生效前记在这里，状态行仍显示旧音色 */
    /** 置顶的本地音色 */
    /** 有单独配置的音色（本地音色列表显示「已配置」标签），见 VoiceCfg；总开关关着时为空 */
    /** 音色独立配置总开关（VoiceCfg.KEY_ENABLED，默认关） */
    /** 导入的音色包带配置、但本机该音色已有配置：等用户选「覆盖 / 保留本机」的音色 id */
    /** 关闭的音效包（不在悬浮窗显示） */
    val packsOff: Set<String> = emptySet(),
    /** 性能测试结束弹窗内容（null = 不弹） */
    /** 性能测试主测速已出结果、线程寻优在后台跑 */
    /** 缺基础模型（HuBERT/RMVPE）提示弹窗：只导入了自己的音色、没从仓库下过任何音色时出现（alpha.7） */
    /** alpha.11：当前是 MeanVC2 声纹音色但实时套装缺文件 → 开始前弹窗（缺的文件名，空 = 不弹） */
    /** 外放回音提示弹窗（每次变声最多一次，可「不再提示」） */
    val echoAsk: Boolean = false,
    /** 外放时打开耳返的确认弹窗 */
    val monSpeakerAsk: Boolean = false,
    /** alpha.32：这台手机的系统不允许 shell（Shizuku / adb）注入麦克风的说明弹窗 */
    val shellNoRouteAsk: Boolean = false,
    /** 2.1.4：模块防卡开机自救——要显示的自救记录（非 null = 弹「上次开机异常」对话框） */
    val moduleRescue: com.taocrypt.micmask.inject.ModuleRescueInfo.Rescue? = null,
    /** 2.1.4：模块当前状态 normal / soft / partial / hard（没装 2.1.4 起的模块为 ""） */
    val moduleMode: String = "",
    /** alpha.32：这台手机装的是第三方 Shizuku 兼容版（它的启动器会把注入进程带崩，自启也不行）的说明弹窗 */
    val shizukuCompatAsk: Boolean = false,
    val logMsg: String = "",
    val liveMsg: String = "",
    /** 状态行性能摘要与展开明细（实时 AI 变声中） */
    /** 实时麦克风电平 dB（-120 = 静音/未知），主控卡边缘随说话动 */
    val liveLevelDb: Float = -120f,
    /** latency-help：状态行「流畅 / 偏慢」（null = 没有推理数据）与是否显示延迟数字（高级设置「显示延迟数值」） */
    val showLatNum: Boolean = true,
    val qqSelfTest: String = "",
    /** 注入目标包名 */
    val qqInjectTarget: String = com.taocrypt.micmask.inject.MicInjector.DEFAULT_TARGET,
    /** Shizuku 状态文字 */
    val qqShizuku: String = "",
    /** 注入最近状态 */
    val qqInjectMsg: String = "",

    // ---------------- v2：在线模型仓库 ----------------
    val repoUrl: String = "",
    /** 多个模型仓库（按顺序合并，同名音色/文件以靠前的仓库为准），含备注名与开关 */
    val repos: List<RepoEntry> = emptyList(),
    /** 模型仓库清单顶层 previewSource（试听原声），没有为 null */
    val repoLoading: Boolean = false,
    val repoMsg: String = "",
    val dlId: String? = null,
    val dlProgress: Float = 0f,
    val dlName: String = "",
    /** 本次运行里最近一次获取模型列表成功拿到的音色数（>0 时设置页「模型仓库」显示醒目完成提示；开始新的获取时清零） */
    /** 最近一次获取模型仓库成功（含部分仓库失败、仓库为空）；加载中/全部失败/未配置为 false（alpha92 repo_list 推荐位用） */
    /** AI 页模型仓库分类 tab：female / male / other */
    /** AI 页模型仓库：搜索词、只看某个仓库（地址，空 = 全部） */
    /** 正在下载的音色 id（null=空闲） */
    /** 外放模式：没有 Shizuku 授权时，变声与语音包改为扬声器外放，声卡禁用 */
    val speakerMode: Boolean = false,
    /** 用户选了普通模式（不走 Shizuku） */
    val forceNormal: Boolean = false,
    /** 运行模式选了 ROOT（不经 Shizuku，su 执行） */
    val rootMode: Boolean = false,
    /** 系统权限模式生效中（App 已是 priv-app 且用户选了它） */
    val privMode: Boolean = false,
    /** App 自身已被授予 MODIFY_AUDIO_ROUTING（装了系统权限模块）；为 false 时界面不显示系统权限模式 */
    val privAvail: Boolean = false,
    /** 进程内供音（模块 Zygisk 部分）可用：MICMASK_ZYGISK 环境变量 + /dev/micmask 共享通道 */
    val zygAvail: Boolean = false,
    /** 用户开启了进程内供音 */
    val zygMode: Boolean = false,
    /** 进程内供音的目标应用白名单 */
    val zygTargets: Set<String> = emptySet(),
    /** round10：分享进来的普通音频，等用户选「文件变声 / 加入音效包」 */
    val shareAudioAsk: List<Uri> = emptyList(),
    /** round10：白名单里正在运行、加入白名单前就已启动的应用（需重启才生效） */
    val zygRestart: List<String> = emptyList(),
    /** 录播（外放模式）：转换中 / 进度 / 结果 */
    /** 仓库里 TTS 文件总大小（0=仓库没有 TTS） */
    val repoTtsSize: Long = 0L,
    /** 合成参数页面的高级参数展开 */
    val ttsAdvanced: Boolean = false,
    /** 耳返 / 实时试听 */
    val liveMonitor: Boolean = false,
    /** 效果链参数（FxChain.P_*）与当前预设名 */
    val fx: List<Float> = com.taocrypt.micmask.inject.FxChain.neutral().toList(),
    val fxPreset: String = "原声",
    /** 0=AI 1=音调 2=声卡：三种模式各自独立（音调、效果参数互不影响） */
    val liveMode: Int = 0,
    val pitchSemis: Float = 0f,
    /** 输出音量增益 dB（实时变声），AI / 普通各一份 */
    val pitchGain: Float = 0f,
    /** AI 实时高级：档位 0 自动/1 标准/2 省电、静音门限 dB、特征/合成线程 */
    val liveFloat: Boolean = false,
    val fxCard: List<Float> = com.taocrypt.micmask.inject.FxChain.neutral().toList(),
    val fxCardPreset: String = "原声",
    /** after-211：AI 实时变声的后期效果来源（AiPostFx.NONE/NORMAL/CARD）与悬浮窗开关回到的上次来源 */
    /** 用户自存预设：mode(1/2) → 列表 */
    val userPresets: Map<Int, List<UserPreset>> = emptyMap(),
    /** 用户新建的分组名（可以为空分组，没有预设也保留；虚拟声卡场景预设用） */
    val userGroups: List<String> = emptyList(),
    /** 升级弹窗：旧版本留下的没分组的场景预设数量（>0 = 显示「新建分组收拢」弹窗） */
    val presetGroupAsk: Int = 0,
    /** 虚拟声卡页「VST 插件」：用户添加的 KX 微码插件列表（VstPlugin.kt） */
    val vstPlugins: List<VstPlugin> = emptyList(),
    /** 虚拟声卡页：调音台参数（3552调音台2 / ProFx MX6 移植）与已选 .kx 效果文件名 */
    val kxMixer: com.taocrypt.micmask.inject.KxMixerParams = com.taocrypt.micmask.inject.KxMixerParams(),
    /** 音乐页独立调音台参数（只作用于「指定应用送麦」的音频，与虚拟声卡页调音台互不影响） */
    val musicMixer: com.taocrypt.micmask.inject.KxMixerParams = com.taocrypt.micmask.inject.KxMixerParams(),
    /** 音乐自动闪避（说话时压低音乐）开关与强度 0..1 */
    val duckOn: Boolean = false,
    val duckStrength: Float = 0.7f,
    /** 低延迟模式（实验性）：提高音频线程优先级 + 缩小采集/注入缓冲 */
    val lowLat: Boolean = false,
    val kxName: String = "",
    /** .kx 加载后的解析/自检报告（弹窗显示；null = 不显示） */
    val kxReport: com.taocrypt.micmask.inject.KxDsp.Report? = null,
    /** 调音台预设列表（名字 + 当时加载的 .kx + 调音台参数） */
    val kxPresets: List<KxPreset> = emptyList(),
    /** 当前选中的预设名（空 = 未选） */
    val kxPresetCur: String = "",
    /** 录制预览倒计时（秒，0=空闲） */
    /** 录制预览阶段：0 空闲 1 录制中 2 转换中（等变声尾巴） 3 播放中；previewLeft 在 3 时是剩余秒数 */
    /** 变声页当前显示 0=AI 1=音调 */
    // ---------------- 语音包 ----------------
    val sounds: List<SoundBoard.Sound> = emptyList(),
    val repoSounds: List<com.taocrypt.micmask.repo.ModelRepo.RSound> = emptyList(),
    /** 正在播放的素材 id */
    val sfxPlaying: String? = null,
    val sfxGain: Float = 0.8f,
    /** 本地音频自己的音量（和音效包的 sfxGain 分开，互不同步） */
    val localGain: Float = 0.8f,
    val sfxLoop: Boolean = false,
    /** 送音时同时外放（本机扬声器 / 当前输出）：音效包、本地音频各一个开关，默认关 */
    val sfxMonFx: Boolean = false,
    val sfxMonLocal: Boolean = false,
    /** 送麦素材叠加 KX 效果（注入进程走独立 KxDsp 实例） */
    val sfxKx: Boolean = true,
    /** 外放素材叠加 KX 效果（App 进程内存独立 KxDsp 实例） */
    val sfxMonKx: Boolean = false,
    /** 语音场景预设（语音包页独立一套，不跟虚拟声卡页的「场景预设」同步）与当前选中 */
    val sfxPresets: List<SfxPreset> = emptyList(),
    val sfxPresetCur: String = "",
    /** 语音包页独立的「语音效果」KX 文件名（和虚拟声卡页的 kxName / kx_effect.kx 分开，互不同步） */
    val sfxKxName: String = "",
    /** 本地音频自己的 KX 文件名（本地音频 tab 的音效场景预设用，和音效包 KX 分开） */
    val localKxName: String = "",
    /** 音效包 tab 的「音效场景预设」（只存名字 + KX） */
    val sfxFxPresets: List<SfxPreset> = emptyList(),
    /** 本地音频 tab 的「音效场景预设」（与音效包互不相通） */
    val localFxPresets: List<SfxPreset> = emptyList(),
    /** 指定应用送麦（按 UID 抓其他应用播放输出）：开关 / 已选应用包名 / 名称 / 送麦音量 / 外放音量 */
    val appCapOn: Boolean = false,
    val appCapPkg: String = "",
    val appCapLabel: String = "",
    val appCapSend: Float = 1f,
    val appCapMon: Float = 1f,
    /** 外放不添加 KX 效果：true = 外放放原声（送麦照旧过语音 KX） */
    val appCapMonNoKx: Boolean = false,
    /** 其他应用录音时自动恢复音乐（汽水音乐被系统暂停时，发媒体播放键试着让它继续放），默认开 */
    val appCapAutoResume: Boolean = true,
    /** 导入/下载中提示（空=空闲） */
    val sfxBusy: String = "",
    /** round6：正在下载的仓库素材 id 与进度（-1 = 未知大小 / 未开始） */
    val sfxDlId: String? = null,
    val sfxDlPct: Int = -1,
    /** 语音页分类 0=效果包 1=本地音频 */
    val sfxTab: Int = 0,
    /** 音效多选：null = 未在多选 */
    val sfxSel: Set<String>? = null,
    /** 多选条点「重命名」→ 对应分组的卡片弹编辑框 */
    val sfxRename: String? = null,
    /** 页面内试听中的素材 id（走扬声器） */
    val sfxPreview: String? = null,
    /** 预设/效果包 卡片网格（true）或列表 */
    val gridLayout: Boolean = true,
)

/** 模型仓库：地址、备注名（空则显示地址）、是否启用 */
data class RepoEntry(val url: String, val name: String = "", val on: Boolean = true) {
    val label: String get() = name.ifBlank { url.substringAfter("://").removeSuffix("/") }
}
