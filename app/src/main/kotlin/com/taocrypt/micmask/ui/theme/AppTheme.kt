package com.taocrypt.micmask.ui.theme

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.taocrypt.micmask.tr
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle

// ------------------------------------------------------------------ App 主题（外观设置存 prefs "ui"），App 本体与悬浮窗共用

/** 主色候选（设置 → 外观 → 主色）；第 0 项「壁纸取色」= 不指定主色，用系统动态取色 */
internal val KeyColors get() = listOf(tr("壁纸取色") to null, tr("蓝") to Color(0xFF3482FF), tr("绿") to Color(0xFF36D167),
    tr("紫") to Color(0xFF7C4DFF), tr("橙") to Color(0xFFFF5722), tr("粉") to Color(0xFFE91E63), tr("青") to Color(0xFF00BCD4))

/** 由外观设置决定 Miuix 主题：[mode] 0 跟随系统 1 浅色 2 深色；[monet] 动态取色；[key] 主色下标（见 [KeyColors]） */
internal fun micMaskThemeController(mode: Int, monet: Boolean, key: Int): ThemeController {
    val m = when (mode) {
        1 -> if (monet) ColorSchemeMode.MonetLight else ColorSchemeMode.Light
        2 -> if (monet) ColorSchemeMode.MonetDark else ColorSchemeMode.Dark
        else -> if (monet) ColorSchemeMode.MonetSystem else ColorSchemeMode.System
    }
    return if (monet) ThemeController(m, keyColor = KeyColors.getOrNull(key)?.second, paletteStyle = ThemePaletteStyle.TonalSpot)
    else ThemeController(m)
}

/** 深色 + 纯黑开启时，把背景/表面换成 #000，卡片用极深灰保持层次（OLED 省电） */
@Composable
internal fun OledTheme(controller: ThemeController, oled: Boolean, content: @Composable () -> Unit) {
    MiuixTheme(controller = controller) {
        val base = MiuixTheme.colorScheme
        if (base.background.luminance() < 0.5f) {
            if (oled) {
                val black = Color.Black
                MiuixTheme(colors = base.copy(background = black, surface = black, surfaceVariant = black,
                    surfaceContainer = Color(0xFF121212), surfaceContainerHigh = Color(0xFF1A1A1A),
                    surfaceContainerHighest = Color(0xFF222222)), content = content)
            } else content()
        } else {
            // 浅色主题：背景默认纯白 #FFFFFF
            MiuixTheme(colors = base.copy(background = Color.White), content = content)
        }
    }
}

/**
 * 不在 [V2App] 里的界面（如 Service 里的悬浮窗）用：读取同一份外观设置，套与 App 一致的 Miuix 主题（深浅色、动态取色、主色、纯黑）。
 * 设置在悬浮窗打开时读一次；悬浮窗开着时改外观，下次打开生效。
 */
@Composable
fun MicMaskTheme(ctx: Context, content: @Composable () -> Unit) {
    val sp = remember { ctx.getSharedPreferences("ui", 0) }
    val mode = sp.getInt("mode", 0); val monet = sp.getBoolean("monet", false); val key = sp.getInt("key", 0); val oled = sp.getBoolean("oled", false)
    val controller = remember(mode, monet, key) { micMaskThemeController(mode, monet, key) }
    OledTheme(controller, oled, content)
}

/**
 * 「场景预设」里的效果卡片外观（外观页可调节、带预览）：圆角 dp / 高度 dp / 文字大小 sp / 卡片不透明度。
 * 存在 prefs "ui"；V2App 启动时调 [load] 读一次，之后改值直接写回。
 */
internal object PresetCardLook {
    val radius = mutableFloatStateOf(18f)
    val height = mutableFloatStateOf(44f)
    val fontSize = mutableFloatStateOf(14f)
    val alpha = mutableFloatStateOf(0.65f)

    fun load(ctx: Context) {
        val sp = ctx.getSharedPreferences("ui", 0)
        radius.floatValue = sp.getFloat("preset_card_radius", 18f).coerceIn(0f, 28f)
        height.floatValue = sp.getFloat("preset_card_height", 44f).coerceIn(24f, 160f)
        fontSize.floatValue = sp.getFloat("preset_card_font", 14f).coerceIn(11f, 18f)
        alpha.floatValue = sp.getFloat("preset_card_alpha", 0.65f).coerceIn(0.3f, 1f)
    }

    private fun put(ctx: Context, k: String, v: Float) {
        ctx.getSharedPreferences("ui", 0).edit().putFloat(k, v).apply()
    }

    fun setRadius(ctx: Context, v: Float) { radius.floatValue = v.coerceIn(0f, 28f); put(ctx, "preset_card_radius", radius.floatValue) }
    fun setHeight(ctx: Context, v: Float) { height.floatValue = v.coerceIn(24f, 160f); put(ctx, "preset_card_height", height.floatValue) }
    fun setFontSize(ctx: Context, v: Float) { fontSize.floatValue = v.coerceIn(11f, 18f); put(ctx, "preset_card_font", fontSize.floatValue) }
    fun setAlpha(ctx: Context, v: Float) { alpha.floatValue = v.coerceIn(0.3f, 1f); put(ctx, "preset_card_alpha", alpha.floatValue) }
    fun reset(ctx: Context) { setRadius(ctx, 18f); setHeight(ctx, 44f); setFontSize(ctx, 14f); setAlpha(ctx, 0.65f) }
}

/** 「开始 / 停止」毛玻璃按钮的不透明度（外观页可调），0..1，默认 0.35 */
internal object StartBtnLook {
    val alpha = mutableFloatStateOf(0.35f)
    fun load(ctx: Context) {
        alpha.floatValue = ctx.getSharedPreferences("ui", 0).getFloat("start_btn_alpha", 0.35f).coerceIn(0f, 1f)
    }
    fun setAlpha(ctx: Context, v: Float) {
        alpha.floatValue = v.coerceIn(0f, 1f)
        ctx.getSharedPreferences("ui", 0).edit().putFloat("start_btn_alpha", alpha.floatValue).apply()
    }
}

/** 「开始控件」里全部文字的不透明度（外观页可调），0.05..1，默认 1 */
internal object StartTextLook {
    val alpha = mutableFloatStateOf(1f)
    fun load(ctx: Context) {
        alpha.floatValue = ctx.getSharedPreferences("ui", 0).getFloat("start_text_alpha", 1f).coerceIn(0.05f, 1f)
    }
    fun setAlpha(ctx: Context, v: Float) {
        alpha.floatValue = v.coerceIn(0.05f, 1f)
        ctx.getSharedPreferences("ui", 0).edit().putFloat("start_text_alpha", alpha.floatValue).apply()
    }
}
