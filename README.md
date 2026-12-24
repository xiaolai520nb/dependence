# dependence1.33.1

> 安卓虚拟声卡 App —— **纯净版**源码（包名 `com.taocrypt.micmask`，版本 `1.33.1` / versionCode `1331`）。
> 基于 [Taocrypt/MicMask](https://github.com/Taocrypt/MicMask)（GPL-3.0）的移植分支，围绕「创新 5.1 / 客所思效果 / KX 插件 / 指定应用送麦」做了大量改造，并移除了授权验证相关代码。

## 这个软件可以干嘛

**一句话：把手机变成一台带专业声卡效果的「虚拟声卡」，把应用里的声音处理后再送进微信 / QQ / 游戏等 App 的麦克风。**

### 1. 虚拟声卡与 KX 效果（核心玩法）
- **场景预设**：内置多套虚拟声卡预设，支持长按改名 / 移动 / 删除、分组管理、卡片液态玻璃外观、图片 / 视频背景。
- **KX 脚本效果**：直接解析并运行 `.kx` 脚本（客所思 / 创新 5.1 风格的效果链），支持 KX 连线 / 寄存器面板。
- **Dane .da 微码解释器**：把凯撒 Kx 驱动的 98 个 `.da` 微码插件（ProFx / EQ / 激励器 / 混响 / 压缩 / 失真等）在手机上直接执行，并支持 VST 插件（.da）添加到效果链。
- **调音台**：参数与 ProFx 一致（音量、噪声门、增益、均衡等），音乐页还有独立的调音台（musicMixer），随场景预设保存。
- **音效包 / 本地音频**：内置和可导入的音效包，送麦时可外放，音量独立，各自一套场景预设。

### 2. 指定应用送麦（放歌进麦）
- 选择任意已安装应用（如酷狗、QQ 音乐、微信），通过 REMOTE_SUBMIX 抓取该应用正在播放的声音：
  - 一路 **混进麦克风** 送给对方（送麦音量可调）；
  - 一路 **外放到本机** 给自己听（外放音量可调，支持「外放不添加 KX 效果」）。
- 支持「其他应用录音时自动恢复音乐」、「检测到人声就自动闪避（压低音乐）」、「低延迟模式」等开关。
- 针对短语音（微信）、切后台、放歌卡顿都做了专门修复（外放轨 220ms 缓冲 + 预填 160ms 静音、音频线程常驻高优先级等）。

### 3. 其他功能
- **传音（Link）**：手机 ↔ 电脑 / 另一台手机之间局域网或远程（Tailscale）互传声音，带延迟悬浮窗。
- **悬浮窗**：悬浮窗（小球/面板）、快捷录音悬浮窗、传音性能悬浮窗。
- **音效包**：内置 CC0 音效，支持 `.mim3` 音效包的制作/导入/分享。
- **模型仓库**：在线模型仓库下载音色、基础模型、MeanVC2 等；支持本机导入 `.pth` + `.index` 或 ONNX。
- **备份 / 恢复**、应用内更新、使用手册、日志导出与「系统 Logcat」查看。

### 4. 运行方式
- **Shizuku 模式**：通过 Shizuku 以 shell(uid 2000) 身份拉起注入服务，无需 Root，就能把声音注入任意 App 的麦克风。
- **系统权限模式 / 进程内供音**：刷 Magisk 模块获得系统级权限（仅进阶用途）。
- **普通模式**：没有 Shizuku 时回退为扬声器外放的录播变声。

## 这个版本（1.33.1）是什么

- **纯净版**：已移除 Zz、DecoyGate、Honeypot、TamperLock 黑屏锁定、Obf 字符串混淆、classes6 诱饵 dex、网易易盾壳残留、am_adv_* 元数据与 bnp/adv 的 provider、libnesec 壳 so 等；`MainActivity` 直接进入主界面。
- 版本号 `1.33.1`（versionCode 1331）。
- 1.33.0 新增：**KX 效果链里不认识的 GUID 插件，会自动按 guid 去 `assets/kx_drv/da` 里匹配同名 .da 微码，用 DaneDsp 直接执行**（覆盖 63 个此前未识别的插件，例如 agc、phaser、Dither、HQ FX6/FX8、kxm 系列等）；解析弹窗新增绿色的「.da 执行」列表，日志会写 `.da:xxxxxxxx`。
- 1.32.2 相对 1.32.1 修了：**微信短语音开头空/旧尾巴**、**指定应用送麦放歌卡顿**、**切后台音乐会卡一下**（细节见 `README_AI.md`）。

## 目录结构

| 目录 | 作用 |
| --- | --- |
| `app/` | 安卓主工程（Kotlin + Compose）；`inject/` 注入与 DSP，`ui2/` 界面，`link/` 传音，`repo/` 仓库，`update/` 更新，`backup/` 备份 |
| `core/` | 纯 Kotlin/JVM 算法（Wav、Resampler、SolaPitchShifter、CpuTopology 等） |
| `beacon/` | 公告/反馈 SDK（无第三方依赖） |
| `tools/` | 构建检查脚本、Magisk 模块、模型转换工具等 |
| `docs/` | `architecture.md` 架构分层、`manual.md` 使用手册、`FILES.md` 每个源码文件的用途 |
| `testapps/` `cli/` | 测试 App 与 PC 端基准 CLI |

每个源码文件开头都有注释说明它干什么；完整清单见 [docs/FILES.md](docs/FILES.md)。
给其他 AI 协作者的注意事项（含「出包前必须删注释」）见 [README_AI.md](README_AI.md)。

## 更新日志

> 安装包统一放在 `apk/` 目录（旧版本保留，不删除）。每次更新都要在下面补一条日志并更新版本号。

- 1.33.1：修复 1.33.0 启动闪退（`MainActivity` 旧编译产物仍引用已删除的 `DexGuard`，重新编译 `MainActivity`）。
- 1.33.0：KX 效果链未知 GUID 插件自动按 guid 匹配 `assets/kx_drv/da` 里的 `.da` 微码并用 DaneDsp 执行（覆盖 63 个此前未识别插件）；解析弹窗新增「.da 执行」列表；日志新增 `.da 执行` 提示。
- 1.32.2：修复微信短语音开头空/旧尾巴；修复指定应用送麦放歌卡顿、切后台音乐卡一下（外放轨 220ms 缓冲 + 预填 160ms 静音、音频线程常驻高优先级、live/s 新增「外放轨断+」）。

## 构建

```sh
./gradlew :app:assembleRelease -PsigningProps=signing.properties
```

> 出成品不要用 `assembleDebug`：debug 包会带 `android:debuggable="true"`，ART 会开启 CheckJNI（每次 JNI 调用都做校验），遇到 ONNX / Audx / ShmSink 这类 JNI 调用时开销明显变大。

需要 JDK 17、Android SDK（compileSdk 37）、NDK 28.2.13676358。
发版签名通过 `-PsigningProps=signing.properties` 传入（storeFile / storePassword / keyAlias / keyPassword），签名文件不要放进仓库。

## 开源协议

[GPL-3.0](LICENSE)。上游 MicMask 及其全部第三方声明见 [NOTICE.md](NOTICE.md)。
