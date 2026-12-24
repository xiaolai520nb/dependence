package com.taocrypt.micmask

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.mutableIntStateOf
import java.io.File

/**
 * 「开始」大卡片（HeroCard）的自定义背景：用户在外观页选的图片或视频。
 * 文件存到私有目录：hero_bg.img（图片）或 hero_bg.vid（视频），二者只留一个。
 * version 是 Compose 状态：选完 / 清除后 +1，HeroCard 会跟着刷新。
 */
object HeroBg {
    val version = mutableIntStateOf(0)
    private const val IMG = "hero_bg.img"
    private const val VID = "hero_bg.vid"

    /** 0 = 没有自定义背景，1 = 图片，2 = 视频 */
    fun kind(ctx: Context): Int = when {
        File(ctx.filesDir, IMG).isFile -> 1
        File(ctx.filesDir, VID).isFile -> 2
        else -> 0
    }

    fun file(ctx: Context): File? = when (kind(ctx)) {
        1 -> File(ctx.filesDir, IMG)
        2 -> File(ctx.filesDir, VID)
        else -> null
    }

    fun set(ctx: Context, uri: Uri, video: Boolean): Boolean = runCatching {
        val target = File(ctx.filesDir, if (video) VID else IMG)
        val tmp = File(ctx.filesDir, "hero_bg.tmp")
        ctx.contentResolver.openInputStream(uri)?.use { ins -> tmp.outputStream().use { ins.copyTo(it) } } ?: return false
        File(ctx.filesDir, if (video) IMG else VID).delete()
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
        version.intValue++
        true
    }.getOrDefault(false)

    fun clear(ctx: Context) {
        runCatching { File(ctx.filesDir, IMG).delete(); File(ctx.filesDir, VID).delete() }
        version.intValue++
    }

    fun loadBitmap(ctx: Context): Bitmap? = runCatching {
        if (kind(ctx) == 1) BitmapFactory.decodeFile(File(ctx.filesDir, IMG).absolutePath) else null
    }.getOrNull()
}

/**
 * 「场景预设」面板的背景（外观页可选图片 / 视频 / 清除）。
 * 文件存到私有目录：scene_bg.img / scene_bg.vid，二者只留一个。
 */
object SceneBg {
    val version = mutableIntStateOf(0)
    private const val IMG = "scene_bg.img"
    private const val VID = "scene_bg.vid"

    /** 0 = 没有自定义背景，1 = 图片，2 = 视频 */
    fun kind(ctx: Context): Int = when {
        File(ctx.filesDir, IMG).isFile -> 1
        File(ctx.filesDir, VID).isFile -> 2
        else -> 0
    }

    fun file(ctx: Context): File? = when (kind(ctx)) {
        1 -> File(ctx.filesDir, IMG)
        2 -> File(ctx.filesDir, VID)
        else -> null
    }

    fun set(ctx: Context, uri: Uri, video: Boolean): Boolean = runCatching {
        val target = File(ctx.filesDir, if (video) VID else IMG)
        val tmp = File(ctx.filesDir, "scene_bg.tmp")
        ctx.contentResolver.openInputStream(uri)?.use { ins -> tmp.outputStream().use { ins.copyTo(it) } } ?: return false
        File(ctx.filesDir, if (video) IMG else VID).delete()
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
        version.intValue++
        true
    }.getOrDefault(false)

    fun clear(ctx: Context) {
        runCatching { File(ctx.filesDir, IMG).delete(); File(ctx.filesDir, VID).delete() }
        version.intValue++
    }

    fun loadBitmap(ctx: Context): Bitmap? = runCatching {
        if (kind(ctx) == 1) BitmapFactory.decodeFile(File(ctx.filesDir, IMG).absolutePath) else null
    }.getOrNull()
}
