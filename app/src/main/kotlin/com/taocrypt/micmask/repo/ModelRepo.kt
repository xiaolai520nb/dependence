package com.taocrypt.micmask.repo

import com.taocrypt.micmask.writeAtomic
import com.taocrypt.micmask.tr

import android.content.Context
import com.taocrypt.micmask.L
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 在线模型仓库。
 *
 * 仓库根目录放一个 models.json（清单），格式：
 * {
 *   "version": 1,
 *   "base": [ {"name":"hubert_dyn8.onnx","url":"base/hubert_dyn8.onnx","sha256":"…","size":122470000} , … ],
 *   "models": [
 *     {"id":"myvoice","name":"我的音色","author":"…","desc":"…","license":"…","sr":48000,
 *      "files":[ {"name":"myvoice_stream_b50_qdq.onnx","url":"myvoice/myvoice_stream_b50_qdq.onnx","sha256":"…","size":41800000} ]}
 *   ]
 * }
 * url 可写绝对地址，也可写相对清单所在目录的路径（GitHub raw / HF resolve 都行）。
 * base = 所有音色共用的特征模型（hubert/rmvpe），缺了才下（下任意音色时一起下）。
 * pitch = 可选音高模型（目前只有 FCPE：{"name":"fcpe_q8.onnx","url":"…","sha256":"…","size":…}），2.1.1-alpha.27 之后的版本起，
 *   只在用户选该音高算法时下载。故意不放 base：旧版只读固定的几个顶层段（JSONObject.optJSONArray），
 *   不认识的 "pitch" 段整段忽略；放进 base 则旧版下载音色时会把它算进「缺的基础文件」，且文件名不在白名单里会报「文件名不合法」。
 * 大文件可写 "parts":[url…]（按顺序拼接，sha256/size 是拼好后的整体），url 仍填第一片以兼容旧版。
 * 下载先写 .part，校验 sha256（清单里有才校验）后改名，落到 ModelStore.internalDir。
 */
object ModelRepo {

    data class RFile(val name: String, val url: String, val sha256: String, val size: Long, val parts: List<String> = emptyList())
    /** 语音包素材：清单 "sounds":[{"pack":"综艺","name":"掌声","url":"sounds/综艺/掌声.mp3","sha256":"…","size":123}] */
    data class RSound(val pack: String, val name: String, val url: String, val sha256: String, val size: Long) {
        val id: String get() = "$pack/$name"
    }
    /** TTS（GPT-SoVITS）文件：清单 "tts":[{"name":"bert.onnx","path":"bert.onnx"|"ref/ref_joy.refbin","url":"tts/…","sha256":"…","size":1}] */
    data class RTts(val path: String, val url: String, val sha256: String, val size: Long, val parts: List<String> = emptyList())
    data class Manifest(val base: List<RFile>, val sounds: List<RSound> = emptyList(), val tts: List<RTts> = emptyList(),
                        val file: List<RFile> = emptyList(), val pitch: List<RFile> = emptyList(),
                        val errors: List<String> = emptyList()
) {
        val ttsSize: Long get() = tts.sumOf { it.size }
    }

    /**
     * after-211：自动修正用户填的仓库地址（添加 / 修改仓库时用）：
     * 去掉所有空白和零宽字符；中文 / 全角标点改半角（：／。．，？＝＆＃％～＿－）；
     * 协议头写错（htps、http:/、https//、hhttps、HTTPS、重复协议头等）改成 http(s)://；
     * 没写协议头的补 https://（owner/repo 简写保持不变）。
     */
    fun normalizeInput(input: String): String {
        var s = input.filterNot { it.isWhitespace() || it == '\u200B' || it == '\u200C' || it == '\u200D' || it == '\uFEFF' || it == '\u3000' }
        val map = mapOf('：' to ':', '／' to '/', '。' to '.', '．' to '.', '，' to ',', '？' to '?', '＝' to '=', '＆' to '&',
            '＃' to '#', '％' to '%', '～' to '~', '＿' to '_', '－' to '-', '＼' to '/', '\\' to '/')
        s = s.map { map[it] ?: it }.joinToString("")
        s = s.trim('"', '\'', '“', '”', '‘', '’', '<', '>', '(', ')', '（', '）', '[', ']', '【', '】', '《', '》')
        // 协议头：字母部分像 http / https（允许多打少打字母、大小写），后面冒号和斜杠数量不对都修
        val m = Regex("^([A-Za-z]{3,6})[:;]*/*", RegexOption.IGNORE_CASE).find(s)
        if (m != null) {
            val w = m.groupValues[1].lowercase()
            val sep = m.value.substring(m.groupValues[1].length)
            val looksHttp = w.length >= 3 && w.count { it == 't' } >= 1 && w.first() == 'h' && w.all { it in "htps" }
            if (looksHttp && (sep.isNotEmpty() || w != "http" && w != "https")) {
                s = (if ('s' in w) "https://" else "http://") + s.substring(m.value.length)
            }
        }
        // 重复协议头 https://https://x
        while (Regex("^https?://https?:/*", RegexOption.IGNORE_CASE).containsMatchIn(s))
            s = s.replaceFirst(Regex("^https?://", RegexOption.IGNORE_CASE), "")
        // 主机名小写，路径保持原样
        Regex("^(https?://)([^/?#]+)(.*)$").matchEntire(s)?.let { r -> s = r.groupValues[1] + r.groupValues[2].lowercase() + r.groupValues[3] }
        if (!s.startsWith("http://") && !s.startsWith("https://") && s.isNotEmpty()) {
            val shorthand = Regex("^[\\w-]+/[\\w.-]+$").matches(s)
            if (!shorthand) s = "https://" + s.trimStart('/')
        }
        return s.replace(Regex("(?<!:)/{2,}"), "/")
    }

    /** 用户填的仓库地址 → 清单 URL。支持直接给 models.json，或给 GitHub 仓库主页。 */
    fun manifestUrl(input: String): String {
        val s = input.trim().trimEnd('/')
        if (s.isEmpty()) return ""
        if (s.endsWith(".json")) return s
        // https://cnb.cool|cnb.build/group/repo[/-/tree/branch] → raw（CNB 国内/国际）
        Regex("^(?:https?://)?(cnb\\.(?:cool|build))/(.+?)(?:\\.git)?(?:/-/tree/([^/]+))?$").matchEntire(s)?.let { m ->
            val br = m.groupValues[3].ifEmpty { "main" }
            return "https://${m.groupValues[1]}/${m.groupValues[2]}/-/git/raw/$br/models.json"
        }
        // https://modelscope.cn/models/owner/repo[/files|/summary|/tree/branch] → resolve（魔搭国内站/国际站）
        Regex("^(?:https?://)?(?:www\\.)?(modelscope\\.(?:cn|ai))/models/([^/]+)/([^/]+?)(?:/(?:files|summary|feedback))?(?:/tree/([^/]+))?$").matchEntire(s)?.let { m ->
            val br = m.groupValues[4].ifEmpty { "master" }
            return "https://${m.groupValues[1]}/models/${m.groupValues[2]}/${m.groupValues[3]}/resolve/$br/models.json"
        }
        // https://github.com/owner/repo[/tree/branch] → raw
        Regex("^https?://github\\.com/([^/]+)/([^/]+?)(?:\\.git)?(?:/tree/([^/]+))?$").matchEntire(s)?.let { m ->
            val br = m.groupValues[3].ifEmpty { "main" }
            return "https://raw.githubusercontent.com/${m.groupValues[1]}/${m.groupValues[2]}/$br/models.json"
        }
        // owner/repo 简写
        Regex("^([\\w.-]+)/([\\w.-]+)$").matchEntire(s)?.let { m ->
            return "https://raw.githubusercontent.com/${m.groupValues[1]}/${m.groupValues[2]}/main/models.json"
        }
        return "$s/models.json"
    }

    /** 中文路径等非 ASCII 字符转成 %XX */
    private fun ascii(url: String): URL = URL(url).let { u ->
        URL(java.net.URI(u.protocol, u.userInfo, u.host, u.port, java.net.URLDecoder.decode(u.path.replace("+", "%2B"), "UTF-8"), u.query, null).toASCIIString())
    }

    /** 下载到的是 Git LFS 指针而不是文件本体 */
    private fun checkLfs(f: File) {
        if (f.length() in 1..1024 && f.readText(Charsets.UTF_8).startsWith("version https://git-lfs"))
            throw java.io.IOException(tr("{0} 在仓库里是 LFS 指针，raw 地址拿不到本体；请把这个文件放到 Release 附件，清单里写绝对地址", f.name))
    }

    private fun open(url: String): HttpURLConnection {
        var u = ascii(url)
        repeat(6) {
            val c = (u.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000; readTimeout = 30000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "MicMask")
            }
            val code = try { c.responseCode } catch (e: java.io.IOException) { c.disconnect(); throw e }
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw java.io.IOException(tr("重定向无地址"))
                c.disconnect(); u = URL(u, loc); return@repeat
            }
            if (code != 200) { c.disconnect(); throw java.io.IOException("HTTP $code：$u") }
            return c
        }
        throw java.io.IOException(tr("重定向次数过多"))
    }

    /**
     * 多仓库：逐个拉清单后合并。音色按 id、素材按 pack/name、base/文件变声/TTS 按文件名去重，靠前的仓库优先。
     * 单个仓库失败不影响其它，原因放进 errors；全部失败才抛异常。
     */
    fun fetchAll(inputs: List<String>): Manifest {
        val ok = ArrayList<Manifest>(); val err = ArrayList<String>()
        for (u in inputs) runCatching { fetch(u) }.onSuccess { ok += it }.onFailure {
            L.w("模型仓库 $u 获取失败：${it.message}"); err += (u.substringAfter("://").take(40) + "：" + (it.message ?: tr("未知错误")))
        }
        if (ok.isEmpty()) throw java.io.IOException(err.joinToString("；"))
        fun <T, K> merge(sel: (Manifest) -> List<T>, key: (T) -> K) = ok.flatMap(sel).distinctBy(key)
        return Manifest(base = merge({ it.base }, { it.name }), sounds = merge({ it.sounds }, { it.id }),
            tts = merge({ it.tts }, { it.path }), file = merge({ it.file }, { it.name }),
            pitch = ok.flatMap { it.pitch }, errors = err)
    }

    fun fetch(repoInput: String): Manifest {
        val mu = manifestUrl(repoInput)
        require(mu.isNotEmpty()) { tr("还没填模型仓库地址") }
        val text = open(mu).let { c -> c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }.also { c.disconnect() } }
        return parse(mu, text)
    }

    /** 添加仓库时的检查结果：error 非空 = 不能用；warnings = 能用但不规范；summary = 内容概览 */
    data class Check(val manifestUrl: String, val error: String = "", val warnings: List<String> = emptyList(), val summary: String = "")

    /**
     * after-211：添加 / 修改仓库前先拉一次清单并按格式检查，不规范的当场提示（不再等到刷新时报「部分仓库获取失败」）。
     * 只读清单，不下载模型文件。
     */
    fun check(repoInput: String): Check {
        val mu = manifestUrl(normalizeInput(repoInput))
        if (mu.isEmpty()) return Check(mu, tr("还没填模型仓库地址"))
        if (!mu.startsWith("http://") && !mu.startsWith("https://")) return Check(mu, tr("地址要以 http:// 或 https:// 开头"))
        val text = try { open(mu).let { c -> c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }.also { c.disconnect() } } }
            catch (e: Exception) { return Check(mu, tr("打不开清单 {0}：{1}", mu, e.message ?: e.javaClass.simpleName)) }
        return checkText(mu, text)
    }

    /** 纯文本检查（单测用） */
    internal fun checkText(mu: String, text: String): Check {
        val t = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        if (t.startsWith("<")) return Check(mu, tr("这个地址返回的是网页，不是 models.json；请填仓库主页或清单的原始（raw）链接"))
        if (t.startsWith("version https://git-lfs")) return Check(mu, tr("models.json 是 LFS 指针，请不要用 LFS 存清单"))
        val root = try { JSONObject(t) } catch (e: Exception) { return Check(mu, tr("models.json 不是合法的 JSON：{0}", e.message ?: "")) }
        val m = try { parse(mu, t) } catch (e: Exception) { return Check(mu, tr("清单字段缺失或类型不对：{0}", e.message ?: "")) }
        val total = m.sounds.size + m.base.size + m.tts.size + m.file.size + m.pitch.size
        if (total == 0) return Check(mu, tr("清单里没有任何内容（models、sounds、base 等都为空或缺失）"))
        val w = ArrayList<String>()
        val all = m.base + m.file + m.pitch
        all.filter { it.sha256.isEmpty() }.takeIf { it.isNotEmpty() }?.let { l -> w += tr("{0} 个文件没写 sha256，下载后无法校验：{1}", l.size, l.take(3).joinToString("、") { it.name }) }
        all.filter { it.size <= 0L }.takeIf { it.isNotEmpty() }?.let { l -> w += tr("{0} 个文件没写 size，进度和完整性无法判断：{1}", l.size, l.take(3).joinToString("、") { it.name }) }
        val sum = tr("{0} 个素材，基础文件 {1} 个，TTS {2} 个", m.sounds.size, m.base.size, m.tts.size)
        return Check(mu, warnings = w, summary = sum)
    }

    /** 解析清单文本（fetch 与 check 共用） */
    internal fun parse(mu: String, text: String): Manifest {
        val root = JSONObject(text.trimStart('\uFEFF'))
        val baseDir = mu.substringBeforeLast('/') + "/"
        // 相对路径按清单所在目录解析；"/…" 按清单所在站点解析（同一份清单国内 cnb.cool / 国际 cnb.build 通用）
        fun abs(raw: String): String = if (raw.startsWith("http")) raw else URL(URL(mu), raw).toString()
        fun parts(o: JSONObject): List<String> = o.optJSONArray("parts")?.let { a -> (0 until a.length()).map { abs(a.getString(it)) } } ?: emptyList()
        fun files(a: org.json.JSONArray?): List<RFile> = if (a == null) emptyList() else (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val raw = o.getString("url")
            RFile(o.getString("name"), abs(raw),
                o.optString("sha256", ""), o.optLong("size", 0L), parts(o))
        }
        val ss = root.optJSONArray("sounds")
        val sounds = if (ss == null) emptyList() else (0 until ss.length()).map { i ->
            val o = ss.getJSONObject(i); val raw = o.getString("url")
            RSound(o.optString("pack", "仓库"), o.optString("name", raw.substringAfterLast('/').substringBeforeLast('.')),
                abs(raw), o.optString("sha256", ""), o.optLong("size", 0L))
        }
        val ta = root.optJSONArray("tts")
        val tts = if (ta == null) emptyList() else (0 until ta.length()).map { i ->
            val o = ta.getJSONObject(i); val raw = o.getString("url")
            RTts(o.optString("path", o.optString("name")), abs(raw),
                o.optString("sha256", ""), o.optLong("size", 0L), parts(o))
        }
        val pitch = files(root.optJSONArray("pitch"))
        L.i("模型仓库 $mu：基础文件 ${root.optJSONArray("base")?.length() ?: 0} 个，素材 ${sounds.size} 个，TTS ${tts.size} 个")
        return Manifest(base = files(root.optJSONArray("base")), sounds = sounds, tts = tts, file = files(root.optJSONArray("file")), pitch = pitch)
    }

    /** TTS 文件名白名单（含 ref/ 子目录），防止清单写出奇怪路径 */
    private val TTS_RE = Regex("^(?:[\\w.]+\\.(?:onnx|data|txt)|ref/[\\w.]+\\.(?:refbin|txt))$")

    /** 下载全部 TTS 文件到 [dst]（缺的、大小或校验不符的才下）。 */
    fun downloadTts(man: Manifest, dst: File, progress: (Float, String) -> Unit) {
        require(man.tts.isNotEmpty()) { tr("仓库里没有 TTS 模型") }
        man.tts.forEach { require(TTS_RE.matches(it.path)) { tr("清单里的 TTS 路径不合法：{0}", it.path) } }
        val total = man.ttsSize.coerceAtLeast(1L)
        var done = 0L
        for (f in man.tts) {
            val out = File(dst, f.path).also { it.parentFile?.mkdirs() }
            if (out.exists() && f.size > 0 && out.length() == f.size && (f.sha256.isEmpty() || sha256(out) == f.sha256.lowercase())) {
                done += f.size; progress(done.toFloat() / total, f.path); continue
            }
            receive(f.parts.ifEmpty { listOf(f.url) }, out, f.size, f.sha256) { bytes ->
                progress(((done + bytes).toFloat() / total).coerceAtMost(1f), f.path)
            }
            done += out.length()
            L.i("TTS 下载完成 ${f.path} ${out.length() / 1048576}MB")
        }
        progress(1f, "")
    }

    /**
     * 下载一个素材并解码进语音包。round6：[progress] 回调已下字节（约每 0.2 s 一次）；读数据时喂 [DownloadNetHint]（慢速提示），
     * 失败由调用方交给 DownloadNetHint.failed（网络问题弹「下载慢或中断？」音效包版）。
     */
    fun downloadSound(ctx: Context, s: RSound, progress: (Long) -> Unit = {}): com.taocrypt.micmask.SoundBoard.Sound {
        val tmp = File(ctx.cacheDir, "sfx_${System.currentTimeMillis()}.${s.url.substringAfterLast('.').take(5)}")
        val md = MessageDigest.getInstance("SHA-256")
        val c = open(s.url)
        try { c.inputStream.use { ins -> tmp.outputStream().use { out ->
            val b = ByteArray(1 shl 16); var tot = 0L; var lastTick = 0L
            while (true) { val n = ins.read(b); if (n < 0) break; out.write(b, 0, n); md.update(b, 0, n); tot += n
                DownloadNetHint.bytes(n.toLong())
                val now = System.nanoTime()
                if (now - lastTick >= 200_000_000L) { progress(tot); lastTick = now }
                if (tot > 200L shl 20) throw java.io.IOException(tr("素材过大")) }
            progress(tot)
            val length = c.contentLengthLong
            if (c.contentEncoding == null && length >= 0 && tot != length) throw java.io.EOFException(tr("{0} 下载不完整（连接中断），请重试", s.name))
        } } } finally { c.disconnect() }
        try {
            checkLfs(tmp)
            val hex = md.digest().joinToString("") { "%02x".format(it) }
            if (s.sha256.isNotEmpty() && hex != s.sha256.lowercase()) throw java.io.IOException(tr("{0} 校验失败", s.name))
            return if (tmp.name.endsWith(".mim3", true)) com.taocrypt.micmask.SoundBoard.importMim3(ctx, tmp, s.name).first()
                   else com.taocrypt.micmask.SoundBoard.importFile(ctx, tmp, s.pack, s.name)
        } finally { tmp.delete() }
    }

    /**
     * 单个文件直链下载（声纹模型等不在仓库清单里的固定文件）：[mirrors] 是同一文件的多个地址，按顺序试，
     * 先写 .part、校验大小与 sha256 后改名为 [dst]。已存在且校验一致直接返回。全部失败抛异常（各地址的原因）。
     */
    fun downloadDirect(mirrors: List<String>, dst: File, sha256: String, size: Long, progress: (Float) -> Unit) =
        downloadMirrors(mirrors.map { listOf(it) }, dst, sha256, size, progress = progress)

    /** [sources] 每项是同一文件的一个来源（单个地址或按顺序拼接的分片），按顺序试，第一个成功的为准 */
    private fun downloadMirrors(sources: List<List<String>>, dst: File, sha256: String, size: Long, hint: Boolean = true, progress: (Float) -> Unit) {
        if (dst.isFile && dst.length() == size && sha256(dst) == sha256.lowercase()) { progress(1f); return }
        dst.parentFile?.mkdirs()
        val errs = ArrayList<String>()
        for (u in sources) {
            val r = runCatching {
                receive(u, dst, size, sha256, hint) { bytes ->
                    progress((bytes.toFloat() / size.coerceAtLeast(1L)).coerceAtMost(1f))
                }
            }
            if (r.isSuccess) { L.i("直链下载完成 ${dst.name} ${dst.length() / 1048576}MB（${u.first()}）"); progress(1f); return }
            val why = r.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName } ?: "?"
            L.w("直链下载失败 ${dst.name}（${u.first()}）：$why")
            errs += u.first().substringAfter("://").substringBefore('/') + "：" + why
        }
        throw java.io.IOException(errs.joinToString("；"))
    }

    @JvmName("receive")
    internal fun receive(urls: List<String>, dst: File, size: Long, expectedSha: String, hint: Boolean = true, progress: (Long) -> Unit) {
        require(urls.isNotEmpty())
        writeAtomic(dst.absoluteFile) { tmp ->
            java.io.RandomAccessFile(tmp, "rw").use { out ->
                val buf = ByteArray(1 shl 16)
                var lastTick = 0L
                for (url in urls) {
                    val start = out.filePointer
                    var retried = false
                    while (true) {
                        try {
                            val c = open(url)
                            try {
                                c.inputStream.buffered().use { input ->
                                    val prefix = "version https://git-lfs".toByteArray()
                                    input.mark(prefix.size)
                                    val peek = java.io.DataInputStream(input)
                                    val head = ByteArray(prefix.size)
                                    try { peek.readFully(head) } catch (_: java.io.EOFException) { }
                                    input.reset()
                                    if (head.contentEquals(prefix)) throw java.io.IOException(tr("{0} 下到的是 LFS 指针，仓库里这个对象还没上传", dst.name))
                                    while (true) {
                                        val n = input.read(buf)
                                        if (n < 0) break
                                        out.write(buf, 0, n)
                                        if (hint) DownloadNetHint.bytes(n.toLong())
                                        val now = System.nanoTime()
                                        if (now - lastTick >= 200_000_000L) { progress(out.filePointer); lastTick = now }
                                    }
                                    val length = c.contentLengthLong
                                    if (c.contentEncoding == null && length >= 0 && out.filePointer - start != length)
                                        throw java.io.EOFException("模型分片提前结束")
                                }
                            } finally { c.disconnect() }
                            break
                        } catch (e: java.io.IOException) {
                            val interruptedTransfer = e is java.net.SocketException || e is java.net.SocketTimeoutException ||
                                e is java.io.EOFException || (e is java.net.ProtocolException && e.message.orEmpty().contains("end of stream", true))
                            if (retried || !interruptedTransfer || Thread.currentThread().isInterrupted) throw e
                            retried = true
                            if (hint) DownloadNetHint.retry(e)
                            out.setLength(start); out.seek(start)
                            progress(start)
                            L.w("模型下载分片重试：${dst.name} 已保留 ${start} 字节，${e.javaClass.simpleName}")
                        }
                    }
                }
            }
            if (tmp.length() == 0L || (size > 0 && tmp.length() != size))
                throw java.io.IOException(tr("{0} 下载不完整（文件长度不符），请重新下载", dst.name))
            if (expectedSha.isNotEmpty() && !sha256(tmp).equals(expectedSha, ignoreCase = true))
                throw java.io.IOException(tr("{0} 校验失败（sha256 不符）", dst.name))
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { ins -> val b = ByteArray(1 shl 16); while (true) { val n = ins.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
