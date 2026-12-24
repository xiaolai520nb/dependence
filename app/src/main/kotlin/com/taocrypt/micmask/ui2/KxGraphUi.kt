package com.taocrypt.micmask.ui2

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taocrypt.micmask.KxDrv
import com.taocrypt.micmask.tr
import com.taocrypt.micmask.inject.KxScript
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * 「kX 连线 · 寄存器」面板（测试版）。
 *
 * 素材全部来自原版：
 *   - 对话框顶部横幅：kxskin.kxs 里的 dsp/background.jpg（原版 kX DSP 窗口背景）
 *   - 节点底板：11插件.kxl 的 143 号位图（assets/kx_ui/bitmap/143）
 *   - 连线：原版素材里没有线的图片，按原版配色用 Canvas 画
 * 数据：当前加载的 .kx（KxScript.parse 的 plugins/conns/params）+ .da 寄存器表（KxDrv.daRegisters）
 */
@Composable
fun KxGraphDialog(kxName: String, kxText: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val script = remember(kxText) { runCatching { KxScript.parse(kxText) }.getOrNull() }
    val ids = remember(script) {
        script?.let { s ->
            s.order.filter { s.plugins.containsKey(it) }.ifEmpty { s.plugins.keys.toList() }
        } ?: emptyList()
    }
    var sel by remember { mutableStateOf(-1) }
    val bg = remember { loadAsset(ctx, "kx_ui/dsp_bg.jpg") }
    val plate = remember { loadAsset(ctx, "kx_ui/bitmap/143") }
    val btnImg = remember { loadAsset(ctx, "kx_ui/bitmap/123") }

    WindowDialog(show = true, title = tr("kX 连线 · 寄存器"),
        summary = tr("{0} · 原版素材：11插件.kxl 位图 + kxskin.kxs DSP 背景", kxName.ifEmpty { tr("未加载") }),
        onDismissRequest = onClose) {
        Column(Modifier.fillMaxWidth()) {
            // 原版 DSP 窗口背景横幅
            Box(Modifier.fillMaxWidth().height(86.dp).clip(RoundedCornerShape(12.dp))) {
                if (bg != null) Image(bg, contentDescription = null, modifier = Modifier.fillMaxWidth().height(86.dp), contentScale = ContentScale.Crop)
                else Box(Modifier.fillMaxWidth().height(86.dp).background(Color(0xFF263238)))
                Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                    Text(tr("DSP 连线图"), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text(tr("{0} 个插件 · {1} 条连线", ids.size, edgeCount(script)), color = Color(0xFFFFE0B2), fontSize = 11.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
            if (script == null || ids.isEmpty()) {
                Text(tr("还没有加载 .kx 效果（当前：{0}）", kxName.ifEmpty { tr("无") }),
                    fontSize = 13.sp, color = Color(0xFF777777), modifier = Modifier.padding(8.dp))
                return@WindowDialog
            }
            // 连线图（竖向滚动）
            val rowH = 78.dp
            Column(Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                Canvas(Modifier.fillMaxWidth().height(rowH * ids.size + 6.dp)
                    .pointerInput(ids) {
                        detectTapGestures { off ->
                            val rh = rowH.toPx()
                            val idx = (off.y / rh).toInt()
                            sel = if (idx in ids.indices) ids[idx] else -1
                        }
                    }) {
                    val w = size.width
                    val rh = rowH.toPx()
                    val nodeL = 10.dp.toPx()
                    val nodeR = w - 10.dp.toPx()
                    val nodeH = rh - 16.dp.toPx()
                    drawRoundRect(Color(0xFF1C1F24), size = size, cornerRadius = CornerRadius(0f))
                    val idxOf = HashMap<Int, Int>()
                    ids.forEachIndexed { i, id -> idxOf[id] = i }
                    val lineW = 2.2.dp.toPx()
                    // 先画连线（源 → 本插件输入）
                    for (p in script.plugins.values) {
                        val ti = idxOf[p.id] ?: continue
                        for ((_, src) in p.conns) {
                            val si = idxOf[src.first] ?: continue
                            if (si == ti) continue
                            val sy = si * rh + 8.dp.toPx() + nodeH / 2f
                            val ey = ti * rh + 8.dp.toPx() + nodeH / 2f
                            val path = Path()
                            path.moveTo(nodeR, sy)
                            path.cubicTo(nodeR + 34.dp.toPx(), sy, nodeL - 34.dp.toPx(), ey, nodeL, ey)
                            drawPath(path, Color(0xFFE6A23C), style = Stroke(width = lineW, cap = StrokeCap.Round))
                            drawCircle(Color(0xFFFFD48A), radius = 3.dp.toPx(), center = Offset(nodeL, ey))
                        }
                    }
                    // 再画节点（原版 143.bmp 上半部分作为底板）
                    val tp = Paint().apply { isAntiAlias = true; color = 0xFF161616.toInt(); textSize = 13.5.sp.toPx(); typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
                    val sp2 = Paint().apply { isAntiAlias = true; color = 0xFF303030.toInt(); textSize = 10.sp.toPx() }
                    for ((i, id) in ids.withIndex()) {
                        val p = script.plugins[id] ?: continue
                        val top = i * rh + 8.dp.toPx()
                        if (plate != null) {
                            drawImage(plate, srcOffset = IntOffset(0, 0), srcSize = IntSize(plate.width, plate.height / 2),
                                dstOffset = IntOffset(nodeL.toInt(), top.toInt()),
                                dstSize = IntSize((nodeR - nodeL).toInt(), nodeH.toInt()), alpha = 0.95f)
                        } else {
                            drawRoundRect(Color(0xFFE0E0E0), topLeft = Offset(nodeL, top),
                                size = androidx.compose.ui.geometry.Size(nodeR - nodeL, nodeH),
                                cornerRadius = CornerRadius(10.dp.toPx()))
                        }
                        if (id == sel) drawRoundRect(Color(0xFFFFB300), topLeft = Offset(nodeL, top),
                            size = androidx.compose.ui.geometry.Size(nodeR - nodeL, nodeH),
                            cornerRadius = CornerRadius(10.dp.toPx()), style = Stroke(width = 3.dp.toPx()))
                        val nc = drawContext.canvas.nativeCanvas
                        nc.drawText("pgm_$id  ·  " + KxScript.typeLabel(p.type), nodeL + 14.dp.toPx(), top + 25.dp.toPx(), tp)
                        val sub = "参数 ${p.params.size} 个 · 输入口 ${p.conns.size} 个" + (if (p.guidOriginal.isNotBlank()) " · " + p.guidOriginal.take(18) else "")
                        nc.drawText(sub, nodeL + 14.dp.toPx(), top + 46.dp.toPx(), sp2)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            if (btnImg != null) {
                Image(btnImg, contentDescription = null, modifier = Modifier.width(76.dp).height(20.dp),
                    contentScale = ContentScale.Crop)
            }
            val detail = remember(sel, script) { detailRows(ctx, script, sel) }
            if (sel >= 0) {
                Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("pgm_{0} 寄存器", sel), fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text(tr("返回连线列表"), Modifier.clip(RoundedCornerShape(10.dp)).clickable { sel = -1 }
                        .padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 12.sp, color = Color(0xFF3B82F6))
                }
            } else {
                Text(tr("点上面的方块看寄存器；下面是全部连线"), fontSize = 12.sp, color = Color(0xFF777777))
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 210.dp)) {
                items(detail) { line ->
                    val head = line.startsWith("—")
                    Text(line, fontSize = if (head) 11.sp else 11.sp,
                        color = if (head) Color(0xFF3B82F6) else Color(0xFF333333),
                        fontWeight = if (head) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.padding(vertical = 1.dp))
                }
            }
        }
    }
}

private fun loadAsset(ctx: Context, path: String): ImageBitmap? =
    runCatching { ctx.assets.open(path).use { BitmapFactory.decodeStream(it) }?.asImageBitmap() }.getOrNull()

private fun edgeCount(script: KxScript.Script?): Int {
    if (script == null) return 0
    var n = 0
    for (p in script.plugins.values) n += p.conns.size
    return n
}

/** 给某个类型找同名的 .da 微码（去掉下划线/大小写差异） */
private fun findDa(ctx: Context, type: KxScript.Type): String? {
    val key = type.name.lowercase().replace("_", "")
    val files = runCatching { KxDrv.daFiles(ctx) }.getOrDefault(emptyList())
    fun norm(s: String) = s.removeSuffix(".da").lowercase().filter { it.isLetterOrDigit() }
    files.firstOrNull { norm(it) == key }?.let { return it }
    if (type == KxScript.Type.MX8) files.firstOrNull { norm(it) == "mx6" }?.let { return it }
    return null
}

private fun detailRows(ctx: Context, script: KxScript.Script?, sel: Int): List<String> {
    if (script == null) return emptyList()
    val out = ArrayList<String>()
    if (sel < 0) {
        for (p in script.active) {
            for ((inPort, src) in p.conns) {
                out.add("pgm_${src.first} 输出 0x${Integer.toHexString(src.second)}  →  pgm_${p.id} 输入 0x${Integer.toHexString(inPort)}  (${KxScript.typeLabel(p.type)})")
            }
        }
        if (out.isEmpty()) out.add("这条 .kx 没有连线")
        return out
    }
    val p = script.plugins[sel] ?: return listOf("pgm_$sel 不存在")
    out.add("— pgm_${p.id} · ${KxScript.typeLabel(p.type)} —")
    if (p.guidOriginal.isNotBlank()) out.add("guid: ${p.guidOriginal}")
    out.add("— .kx 参数（p0..p${p.params.size - 1}）—")
    for (i in p.params.indices) {
        val v = p.params[i]
        out.add("p$i = $v  (0x${Integer.toHexString(v)})")
    }
    out.add("— 连线 —")
    if (p.conns.isEmpty()) out.add("(无输入连线)")
    for ((inPort, src) in p.conns) {
        out.add("in 0x${Integer.toHexString(inPort)} ← pgm_${src.first} out 0x${Integer.toHexString(src.second)}")
    }
    val da = findDa(ctx, p.type)
    if (da == null) {
        out.add("— .da 寄存器 —")
        out.add("(没找到同名 .da)")
    } else {
        out.add("— .da 寄存器（$da）—")
        val regs = runCatching { KxDrv.daRegisters(KxDrv.daText(ctx, da)) }.getOrDefault(emptyList())
        if (regs.isEmpty()) out.add("(空)")
        for (r in regs) {
            out.add(r.kind + " " + r.name + (if (r.init.isNotEmpty()) " = " + r.init else "") + (if (r.note.isNotEmpty()) "  ; " + r.note else ""))
        }
    }
    return out
}
