package com.taocrypt.micmask.inject

/**
 * 虚拟声卡场景预设的数据目录（纯音频域数据，不依赖界面层）。
 * 从 ui2/V2App.kt 移到 inject 包：服务层（LiveFloatService）和 UI 层都可以复用，
 * 避免服务层反向 import UI 包。
 */
internal fun fx(vararg kv: Pair<Int, Float>): FloatArray = FxChain.neutral().also { a -> kv.forEach { (k, v) -> a[k] = v } }

/** 虚拟声卡「场景预设」：名称 → FX 参数数组（当前默认只有「原声」） */
internal val cardPresets: List<Pair<String, FloatArray>> = listOf(
    "原声" to fx(),
)
