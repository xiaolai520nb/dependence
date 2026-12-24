# MicMask 架构与依赖分层

> 目标：把「谁能依赖谁」说清楚，并用 `tools/check_layers.py` 做静态守卫。
> 本文记录当前分层、已做的解耦改动、允许的例外与后续重构建议。

## 1. Gradle 模块依赖

```
:app (:com.taocrypt.micmask)
 ├── :core      纯 Kotlin/JVM：Wav / Resampler / SolaPitchShifter / CpuTopology
 ├── :beacon    Android Library：公告/推荐/匿名统计/反馈 SDK（零第三方依赖）
 └── sourceSet 引入 plugins/tailscale/kotlin（com.taocrypt.micmask.ts，Tailscale 传音插件）

:cli (PC/JVM 基准) ──▶ :core（运行时用桌面 onnxruntime）
:perftest / :audiodiag / tools/mediatek-probe  独立测试 App，不依赖 :app
```

模块规则：
- `:core` 禁止 `import android.*` 或依赖 `com.taocrypt.micmask`（由检查脚本强制）。
- `:beacon` 禁止依赖 `com.taocrypt.micmask`，保持可独立复用。
- `:app` 是唯一集成点，第三方依赖（Compose/Miuix、Shizuku、ONNX Runtime、WebRTC AEC3、LiteRT、Concentus、Alkove、ZXing 等）全部收在 `:app`。

## 2. app 内部包分层（由下往上）

| 层 | 职责 | 主要位置 |
|---|---|---|
| L1 基础/公共 | 日志/国际化/偏好/目录/原子写/崩溃保护/CPU 频率 | 根包：`Log.kt`, `I18n.kt`, `Prefs.kt`, `Dirs.kt`, `AtomicWrite.kt`, `SizeFmt.kt`, `CrashGuard.kt`, `CpuPin.kt`；`:core`、`:beacon` |
| L2 音频/DSP | 不持有系统策略的纯算法/音频引擎 | `inject/`：`FxChain`, `KxDsp`, `KxScript`, `KxMixer`, `DaneDsp`, `InputDenoise`, `SoftAgc`, `EchoGuard`, `PitchShifter`, `FxPresets`；根包：`AudioIo`, `SoftAecDsp`, `SoftAec`, `SoundBoard`, `SpeakerSfx`, `SoundPreview`, `TtsEngine`, `TextFrontend`, `VoiceSender`, `Recorder`, `VstPlugin` 等 |
| L3 能力/服务 | 跨进程注入、传音、仓库、更新、备份、端口契约 | `inject` 控制器（`MicInjector`, `InjectorService`, `ShellMain`, ...）、`link/`、`repo/`、`update/`、`backup/`、`platform/ShellRunner`、`LogcatFeed`、`BeaconHub` |
| L4 应用编排 | 全局状态、ViewModel、前台服务、入口 Activity | `UiState.kt`, `MainViewModel.kt`, `LiveFloatService.kt`, `QuickRecService.kt`, `FloatingPlayService.kt`, `QqWatchService.kt`, `MainActivity.kt` |
| L5 界面 | Compose 页面、液态玻璃组件、共享主题 | `ui2/`, `ui2/glass/`, `ui/theme/` |

**允许方向**：L5 → L4/L3/L2/L1；L4 → L3/L2/L1；L3 → L2/L1；L2 → L1；L1 不依赖上层。
同一层内部允许依赖，但不应绕层反向调用（如服务层 import 界面层）。

## 3. 本次解耦改动

1. **共享主题从 `ui2` 迁出 → `ui.theme`**
   - `ui2/AppTheme.kt` → `ui/theme/AppTheme.kt`（包名 `com.taocrypt.micmask.ui.theme`）。
   - `V2App.kt`、`QuickRecService.kt` 改为 import 新包；`QuickRecService`（服务承载的 Compose 悬浮窗）不再 import `ui2`。
   - 效果：打断 `app(根包服务) → ui2` 的一条反向依赖；主题可供任意界面宿主复用。
2. **场景预设数据从界面层下沉到音频域**
   - `ui2/V2App.kt` 里的 `fx()` / `cardPresets` 移到 `inject/FxPresets.kt`。
   - `V2App`、`LiveFloatService` 改为 import `inject` 包；`LiveFloatService` 不再 import `ui2`。
3. **日志抓取与注入服务解耦（依赖倒置）**
   - 新增 `platform/ShellRunner.kt`（`available()` / `exec(cmd)`）。
   - `MicInjector` 暴露 `shellRunner` 适配器（实现 `ShellRunner`，转调 `shizukuRunning()` / `shellCmd()`）。
   - `LogcatFeed.start(shell)` 接收端口；`LogPage` 显式传入 `MicInjector.shellRunner`。
   - 效果：`LogcatFeed` 不再 import `inject`；以后换 shell 后端（Shizuku/Root/系统权限）不用改日志模块。
4. **状态模型与控制器拆分**
   - `UiState`、`RepoEntry` 从 `MainViewModel.kt` 拆到 `UiState.kt`（同包，类名不变，零调用方改动）。
   - `MainViewModel.kt` 从 3339 行降到 3054 行；后续可按 feature 再拆 Controller。
5. **依赖守卫**
   - 新增 `tools/check_layers.py`：检查 `:core` 纯净性、`:beacon` 独立性、`inject` 不依赖上层、`platform` 不依赖实现、`ui.theme` 不依赖业务包、`LogcatFeed` 不依赖 `MicInjector`、根包服务不依赖 `ui2`（`MainActivity` 入口例外）、`ui2.glass` 只依赖自身。

运行：`python3 tools/check_layers.py`（当前通过）。

## 4. 依赖关系速查

- 底层 → 上层：`inject` 只依赖根包的基础工具（`L`/`tr`/`CpuPin`/`BuildConfig`）与 `:core`；不依赖 `ui2`/`link`/`repo`。
- `link` → 根包（日志/偏好/入口）与 `inject`（传音发送取点、`FxChain`、`MicInjector`），单向依赖，不反向被 `inject` 引用。
- `ui2` → 根包（`MainViewModel`/`UiState`/基础工具）、`inject`（模型/预设/Shell）、`link`/`repo`/`update`/`backup` 的类型；这是展示层对能力的正常消费。
- 根包服务（`LiveFloatService`/`QuickRecService`）只剩余 `LiveFloatService → inject.MicInjector`（调注入开关）这类服务→服务调用；`MainActivity` 是唯一允许挂 `ui2.V2App` 的入口。

## 5. 已知例外与后续建议

**有意保留的例外**
- `MainActivity.kt` 引用 `ui2.V2App`：应用入口挂载根界面，属于组合根。
- `ui2` 具体页面直接引用功能包类型（如 `LinkPage→LinkHub/MmLink`、`AboutPage→Updater`、`BackupUi→BackupManager`、`LogPage→LogcatFeed`）：UI→服务方向合法，后续可收口成 ViewModel 方法减少页面直连。
- `inject` 依赖根包 `L/tr/CpuPin/BuildConfig`：运行时（App/shell）共用日志与构建标识，属基础设施下沉；真正独立成模块时再把它们拆到 `common`。

**下一步重构优先级**
1. `MainViewModel`（3054 行）：按 Live / TTS / Sfx / Repo / Link / Update 拆成若干 Controller 或委托，ViewModel 只做状态拼装与事件转发。
2. `InjectorService`（5551 行）与 `MicInjector`（约 2000 行）：按职责拆 Policy（注册/注销）、InjectTrack（写入/重建/预填）、AppCap（指定应用送麦）、LiveLoop（采集/混音）、DeviceRules（vivo/Motorola/蓝牙分支），主类保留编排。
3. `ui2` 页面上的功能包直连逐步收口到 ViewModel/contracts；`platform` 可继续扩展端口（如 `PolicyPort`、`StoragePort`）便于单测。
