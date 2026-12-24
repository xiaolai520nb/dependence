package com.taocrypt.micmask

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 用户添加的 VST（KX DSP 微码 .da）插件。
 *
 * 插件文件原样复制到 App 私有目录 files/vst_plugins/ 下，名称 = 原文件名去掉扩展名。
 * 列表以 JSON 存进 Prefs.main 的 "vst_plugins" 键；enabled 控制是否接入声卡效果链。
 * 每个插件带一个 0..100 的 mix 参数（干湿比例，默认 100）。
 */
data class VstPlugin(
    val id: String,           // 稳定 id = 文件名（不含扩展名），重名时加后缀
    val name: String,         // 显示名
    val file: String,         // 私有目录里的绝对路径
    val enabled: Boolean = true,
    val mix: Float = 100f,
    val desc: String = "",    // 取自 .da 的 comment/name
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("file", file)
        .put("enabled", enabled).put("mix", mix.toDouble()).put("desc", desc)

    companion object {
        fun fromJson(o: JSONObject): VstPlugin = VstPlugin(
            o.optString("id"), o.optString("name"), o.optString("file"),
            o.optBoolean("enabled", true), o.optDouble("mix", 100.0).toFloat().coerceIn(0f, 100f),
            o.optString("desc"),
        )
    }
}

object VstStore {
    private const val KEY = "vst_plugins"
    const val DIR = "vst_plugins"

    fun dir(ctx: Context): File = File(ctx.filesDir, DIR).also { it.mkdirs() }

    /** 读列表（缺失/损坏 → 空） */
    fun list(ctx: Context): List<VstPlugin> {
        val s = Prefs.main(ctx).getString(KEY, null) ?: return emptyList()
        return runCatching {
            val a = JSONArray(s)
            (0 until a.length()).map { VstPlugin.fromJson(a.getJSONObject(it)) }
                .filter { it.id.isNotBlank() && File(it.file).exists() }
        }.getOrDefault(emptyList())
    }

    private fun save(ctx: Context, l: List<VstPlugin>) {
        val a = JSONArray(); l.forEach { a.put(it.toJson()) }
        Prefs.main(ctx).edit().putString(KEY, a.toString()).apply()
    }

    /** 把选中的 .da 文件复制进私有目录并加入列表；返回新列表（重复添加同名文件会覆盖旧条目） */
    fun add(ctx: Context, uri: Uri): Pair<List<VstPlugin>, VstPlugin?> {
        val name = displayName(ctx, uri) ?: "plugin"
        val base = name.substringBeforeLast('.').ifBlank { name }
        val ext = name.substringAfterLast('.', "").lowercase()
        val dst = File(dir(ctx), if (ext.isEmpty()) base else "$base.$ext")
        runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { inp -> dst.outputStream().use { inp.copyTo(it) } }
        }.onFailure { return list(ctx) to null }
        val desc = readDesc(dst)
        val p = VstPlugin(id = base + if (ext.isEmpty()) "" else ".$ext", name = base, file = dst.absolutePath, desc = desc)
        val cur = list(ctx).filterNot { it.id == p.id } + p
        save(ctx, cur)
        return cur to p
    }

    /** 删除：数据条目 + 私有目录里的文件 */
    fun remove(ctx: Context, id: String): List<VstPlugin> {
        if (id == BUILTIN_KAISA) return list(ctx)   // 内置插件不删（常驻列表）
        val cur = list(ctx)
        cur.firstOrNull { it.id == id }?.let { runCatching { File(it.file).delete() } }
        val next = cur.filterNot { it.id == id }
        save(ctx, next)
        return next
    }

    fun setEnabled(ctx: Context, id: String, on: Boolean): List<VstPlugin> {
        val next = list(ctx).map { if (it.id == id) it.copy(enabled = on) else it }
        save(ctx, next); return next
    }

    fun setMix(ctx: Context, id: String, v: Float): List<VstPlugin> {
        val next = list(ctx).map { if (it.id == id) it.copy(mix = v.coerceIn(0f, 100f)) else it }
        save(ctx, next); return next
    }

    // ---------------------------------------------------------------- 内置插件
    /** 内置插件 id：凯撒 Kx 整套 DSP 微码（assets/vst/kx 下全部 .da，98 个） */
    const val BUILTIN_KAISA = "builtin_kaisa_kx"
    const val BUILTIN_KAISA_NAME = "dependence (内置)"

    /** 内置资产里的 .da 文件名清单（sorted，第一次调用时由 AssetManager 读取） */
    fun builtinDaNames(ctx: Context): List<String> = runCatching { ctx.assets.list("vst/kx")?.filter { it.endsWith(".da") }?.sorted().orEmpty() }.getOrDefault(emptyList())

    /** 把内置凯撒 .da 解包到私有目录 files/vst_plugins/，并保证列表里有这条内置插件（幂等） */
    fun ensureBuiltin(ctx: Context, existing: List<VstPlugin>? = null): List<VstPlugin> {
        val cur = existing ?: list(ctx)
        // 先把 .da 解出来（只补缺失/大小不一的）
        val dir = dir(ctx)
        val names = builtinDaNames(ctx)
        names.forEach { n ->
            val dst = File(dir, "kaisa_$n")
            val assetSize = runCatching { ctx.assets.openFd("vst/kx/$n").length }.getOrDefault(-1L)
            if (!dst.isFile || (assetSize >= 0 && dst.length() != assetSize) || !DaCrypt.hasMagic(dst)) {
                runCatching { ctx.assets.open("vst/kx/$n").use { inp -> dst.outputStream().use { inp.copyTo(it) } } }
            }
        }
        val has = cur.any { it.id == BUILTIN_KAISA }
        val entry = VstPlugin(
            id = BUILTIN_KAISA, name = BUILTIN_KAISA_NAME,
            file = dir.absolutePath, enabled = cur.firstOrNull { it.id == BUILTIN_KAISA }?.enabled ?: true,
            mix = cur.firstOrNull { it.id == BUILTIN_KAISA }?.mix ?: 100f,
            desc = "使用创新5.1声卡效果",
        )
        if (has) {
            // 只更新 desc/name（文件清单可能变了），保持 enabled/mix 不动
            val next = cur.map { if (it.id == BUILTIN_KAISA) it.copy(name = entry.name, file = entry.file, desc = entry.desc) else it }
            if (next != cur) save(ctx, next)
            return next
        }
        val next = cur + entry
        save(ctx, next)
        return next
    }

    /** 内置插件的 .da 文件路径列表（给 KxDsp 加载用） */
    fun builtinDaFiles(ctx: Context): List<File> = builtinDaNames(ctx).map { File(dir(ctx), "kaisa_$it") }.filter { it.isFile }


    /** 内置包当前选中的 .da 安全名（空 = 未选） */
    const val KEY_BUILTIN_DA = "vst_builtin_da"
    /** 没存过选择时的默认 .da：装上就有效果，不用先去选码（Pitch.da = ProFx PitchShift） */
    const val DEFAULT_BUILTIN_DA = "Pitch.da"
    fun builtinPick(ctx: Context): String {
        val p = Prefs.main(ctx)
        if (!p.contains(KEY_BUILTIN_DA)) return DEFAULT_BUILTIN_DA
        return p.getString(KEY_BUILTIN_DA, DEFAULT_BUILTIN_DA) ?: DEFAULT_BUILTIN_DA
    }
    fun setBuiltinPick(ctx: Context, safe: String) { Prefs.main(ctx).edit().putString(KEY_BUILTIN_DA, safe).apply() }

    /**
     * 内置 .da 的（实际资产文件名 → 原始显示名）表。
     * assets 里的文件名有的是小写安全名（dc_filter.da）、有的是原名（B3_Scanner.da），
     * index.txt 是「安全名\t原名」两列；两边按小写对齐查原始显示名。
     */
    fun builtinDisplayNames(ctx: Context): List<Pair<String, String>> {
        val names = builtinDaNames(ctx)
        val orig = HashMap<String, String>()
        runCatching {
            val idx = DaCrypt.decText(ctx.assets.open("vst/kx/index.txt").use { it.readBytes() })
            idx.lineSequence().forEach { l ->
                val a = l.split('\t')
                if (a.size >= 2) {
                    val safe = a[0].trim(); val o = a[1].trim()
                    if (safe.isNotEmpty() && o.isNotEmpty()) {
                        orig[safe.lowercase()] = o
                        orig[o.lowercase()] = o
                    }
                }
            }
        }
        return names.map { n -> n to (orig[n.lowercase()] ?: n) }
    }

    /** 该 .da（内置安全名）在私有目录里的文件 */
    fun builtinDaFile(ctx: Context, safe: String): File = File(dir(ctx), "kaisa_$safe")

    private fun displayName(ctx: Context, uri: Uri): String? = runCatching {
        ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

    /** 从 .da 文本里读 name / comment 当说明 */
    private fun readDesc(f: File): String = runCatching {
        val t = f.readText().take(4096)
        val n = Regex("name\\s+\"([^\"]*)\"").find(t)?.groupValues?.get(1).orEmpty()
        val c = Regex("comment\\s+\"([^\"]*)\"").find(t)?.groupValues?.get(1).orEmpty()
        listOf(n, c).filter { it.isNotBlank() }.joinToString(" · ").take(80)
    }.getOrDefault("")
}
