# audx（RNNoise 输入降噪）本地依赖说明

仓库里 `InputDenoise.kt` 用的 `com.audx.android.Audx` 来自一个**本地预编译库**（无公开 Maven 坐标），
以前只发了 classes 没进仓库，导致别人编不过。现已补齐到仓库：

| 文件 | 作用 |
| --- | --- |
| `app/libs/audx-core-classes.jar` | Kotlin/Java classes：`com.audx.android.Audx`、`AudxConfig`、`AudxException` 等 |
| `app/src/main/jniLibs/arm64-v8a/libaudx-android.so` | JNI 桥（5 KB）：`Java_com_audx_android_Audx_denoiseCreateJNI / _denoiseProcessJNI / _denoiseDestroyJNI` |
| `app/src/main/jniLibs/arm64-v8a/libaudx_src.so` | RNNoise 本体（14.8 MB） |

`app/build.gradle.kts` 里已经加了 `implementation(files("libs/audx-core-classes.jar"))`；`jniLibs` 是 AGP 默认目录，不用额外配置。

## API 速查

- `Audx.FRAME_SIZE == 480`（48 kHz 下 10 ms），`Audx.FRAME_RATE == 48000`
- `Audx.Builder().inputRate(48000).resampleQuality(Audx.AUDX_RESAMPLER_QUALITY_VOIP).build()` → 建实例并 native create
- `audx.process(ShortArray(480), ShortArray(480)) { vadProb -> }` → 降噪，回调返回 VAD 概率
- `audx.close()` → 释放 native 指针
- 第一帧（frameCount <= 1）输出会被清 0，所以要像 `InputDenoise.ensure()` 那样先喂一帧静音。

> ⚠️ 不要再按 JNI 签名自己补写一个 Kotlin 实现——直接用仓库里的 jar + so 即可。
