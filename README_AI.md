# 给其他 AI 协作者的说明（dependence 1.33.1 源码）

> 这份源码对应版本 v1.33.1（包名 com.taocrypt.micmask，versionName 1.33.1 / versionCode 1331）。
> 上游是 Taocrypt/MicMask（2.1.4-alpha.11，GPL-3.0），这个分支是「声卡 / 创新5.1 / 客所思效果 / KX 插件 / 指定应用送麦」移植版，并去掉了授权验证系统。

## 一、这个项目是什么

- 安卓端实时变声 / 虚拟声卡 App。核心是 `inject/InjectorService.kt`（约 5600 行）：以 Shizuku 拉起的 shell(uid 2000) 进程运行，通过 AudioPolicy 的 AudioMixingRule / AudioPolicyMix 把处理后的 PCM 注入目标 App 的麦克风，同时负责：
  - 实时 AI 变声（RVC / MeanVC2，ONNX Runtime）、普通变声（PitchShifter）
  - 虚拟声卡效果：FxChain、KX 脚本（KxScript → KxDsp）、Dane .da 微码解释器（DaneDsp）、调音台（KxMixer）
  - 「指定应用送麦」：按 UID 抓其他应用播放的声音（REMOTE_SUBMIX），外放到本机并混进麦克风（appCap* 相关字段）
  - 语音包 / 本地音频送麦、耳返、软件 AEC3（SoftAec / SoftAecDsp）
  - 注入轨道的预填静音（prefillInjectTrack）、短语音重开麦（lastShortStopNs）、外放轨缓冲（appCapMon 220ms + 预填 160ms 静音）
- App 侧：`MainViewModel.kt`（3000+ 行，业务编排）、`ui2/V2App.kt`（2900+ 行，主界面）、`inject/MicInjector.kt`（通过 Shizuku 拉起注入服务）、`link/`（传音协议）、`repo/`（模型仓库）、`update/`（更新）。

## 二、目录速览

| 位置 | 作用 |
| --- | --- |
| `app/src/main/kotlin/com/taocrypt/micmask/` | App 主源码（根包：服务/工具；`inject/` 注入与 DSP；`ui2/` Compose 界面；`link/` 传音；`repo/` 仓库；`update/` 更新；`backup/` 备份） |
| `app/src/main/assets/` | 内置资源：kx_drv（KX 插件/皮肤/微码）、vst（VST .da）、i18n、tts、sfx、floatvid 等 |
| `core/` | 纯 Kotlin/JVM 算法（Wav、Resampler、SolaPitchShifter、CpuTopology 等，禁止 import android.*） |
| `beacon/` | 公告/推荐位/反馈 SDK（零第三方依赖） |
| `tools/` | check_layers.py 分层检查、magisk-module 系统权限模块、vocoder/pthkit 转换工具等 |
| `docs/` | architecture.md 架构分层、manual.md 使用手册、FILES.md 每个源码文件的用途清单 |
| `testapps/` `cli/` | 测试 App 与 PC 端基准 CLI（不参与正式包） |

每个 `.kt` 文件开头都有 KDoc 说明这个文件干什么；完整清单见 `docs/FILES.md`。

另：`com.audx.android.Audx`（RNNoise 输入降噪）不在 Maven，属于本地预编译依赖，已随仓库放在 `app/libs/audx-core-classes.jar` + `app/src/main/jniLibs/arm64-v8a/libaudx-android.so` / `libaudx_src.so`，见 `docs/audx.md`；`app/build.gradle.kts` 已加 `implementation(files("libs/audx-core-classes.jar"))`，不要漏。

## 三、构建 / 出包流程（重要）

1. 编译：`./gradlew :app:assembleRelease -PsigningProps=signing.properties`（JDK 17、Android SDK compileSdk 37、NDK 28.2.13676358）。**不要用 assembleDebug 出成品**：debug 包 `debuggable=true` 会让 ART 开 CheckJNI，JNI 调用（ONNX / Audx / ShmSink）开销变大。
2. 签名：`-PsigningProps=signing.properties`（storeFile / storePassword / keyAlias / keyPassword），签名文件不要进仓库。
3. 仓库里 `.github/workflows/build.yml` 是 GitHub Actions 用；Gitee 镜像不用动它。
4. 分层检查：`python3 tools/check_layers.py`（改完代码跑一遍，确保没反向依赖）。

## 四、给其他 AI 协作者的注意事项

1. **出完安装包必须删除源码里的注释**：交付/打包前把源码注释（KDoc、`//`、`/* */`）全部清掉再出包，不要把带注释的源码和成品包一起发。清注释后要保证代码仍能编译（注释里没有影响编译的 `@` 标记残留）。
2. **改代码前先读 `docs/architecture.md` 和各文件开头注释**：`core` 不许 import android.*，`beacon` 不许依赖 app，`inject` 不许反向依赖 `ui2`/`link`。
3. **改注入 / 音频链路用增量编译**：`InjectorService.kt` 有 5600 行，全量编译很慢；只改个别文件时用增量编译（kotlinc 只传改动文件 + 其余 class 走 classpath）。
4. **版本号规则**：末位数字变化 = 修 bug；中间数字变化 = 加功能（如 1.32.1 → 1.32.2 是修 bug，1.32.2 → 1.33.0 是加功能）。改版本要同时改 `app/build.gradle.kts` 的 versionName/versionCode、AndroidManifest（如有）以及 dex 里的 BuildConfig。
5. **改 dex 用 qingfeng / NP 的 MCP**（不要手改二进制）；分析 so 用 so MCP 或手机 IDA。
6. **UI 日志要全面**：新代码第一行就带日志，关键分支打点；日志写固定路径文件，日志里用 `live/s`、`readMax`、`外放轨断+`、`送麦欠载+` 这类已有格式方便排查。
7. **不要把只在本地骗自己的功能当交付**：只做服务端真生效 / 链路真通的功能；界面不显示就是代码有 bug，要自己修好。
8. **本版本已删除**：Zz、DecoyGate、Honeypot、TamperLock（黑屏锁定）、Obf（字符串混淆）、classes6.dex 诱饵、网易易盾残留、am_adv_* meta-data 与 bnp.* / adv.reg.* provider、libnesec 等壳 so。`MainActivity` 已改为直接进入 `V2App`。**不要再把这些加回来**。
9. **不要删原包 / 历史成品**：交付目录只保留原包 + 最新成品，旧的中间产物按用户规矩清理，历史成品不要删。
10. **用户自己的安装由用户来**：AI 只准备成品，不要自动装包。
11. **本分支做过的重要修复（别回退）**：
    - 微信短语音：开麦裁切 + `prefillInjectTrack` 预填不足时的阻塞兜底 + 1.5s 内重开麦清空轨道（`lastShortStopNs`）。
    - 切后台卡一下 / 放歌卡顿：`applyLowLatPriority` 去掉 `if (!lowLatOn) return`（线程优先级常驻 URGENT_AUDIO，低延迟关也不再降回 DEFAULT）；`appCapMon` 缓冲 22×10ms = 220ms，建好后先写 160ms 静音再 play，并 `appCapRefAlign.writeZeros(160ms)`；`secStat` live/s 行加「外放轨断+N」。
12. **网络 / 依赖**：本机访问不到 dl.google.com / mavenCentral 时全部走阿里云镜像；NPU 运行库（QNN / LiteRT）不随包分发，首次使用时经同意后从官方源下载。


13. **KX 未知 GUID 走 .da 的机制（1.33.0 新增）**：`KxScript.parse(text)` 得到的 `Script` 可用 `withDa(guids)` 带入「有 .da 微码的 guid 集合」；`KxDsp(sr, script, daByGuid)` 的 `buildNode` 对 `Type.UNKNOWN` 且 `daByGuid` 里有同 guid 原文的插件，会建 `DaneDaNode`（DaneDsp 跑 .da，默认参数，不读 .kx 的 pN）。App 侧 `KxDrv.daForKx(ctx, kxText)` 扫描 `assets/kx_drv/da` 的 `guid "..."` 并缓存（`daByGuid`）；`MainViewModel.init` 注册 `MicInjector.daProvider`，`MicInjector.loadKx/loadSfxKx/loadLocalKx` 把 `.kx` 原文 + n 个 `(guid, .da 原文)` 写进同一个 Parcel（`InjectorService.readDaPayload` 读）；注入进程 `InjectorService` 的 `kxDa / sfxKxDa / localKxDa` 在重建 DSP 时复用同一份。改这条通路时，写入和读取顺序必须一致（先 `.kx` 字符串，再 `int n`，再 n×(`guid` 串 + `.da` 串)）。

## 五、更新规则（每次改动必须遵守）

1. **每次更新都要在 `README.md` 里添加更新日志**：写清这次改了什么（功能 / 修复 / 影响）。
2. **每次更新都要更新版本号**：`app/build.gradle.kts` 的 `versionName` / `versionCode`（末位数字 = 修 bug，中间数字 = 加功能）。
4. **旧版本不要删除**：新包放到 `apk/` 目录，旧包保留，方便回退。

## 六、上游与许可

GPL-3.0（见 LICENSE）。上游 MicMask 及其全部第三方声明见 NOTICE.md。
