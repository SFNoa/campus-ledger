package com.morchid.ecardledger.ui

import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

/**
 * 可选主题色。
 *
 * 默认是**水色**（青蓝那一挂），其余几档也都在水色/柔和的范围内 ——
 * 界面是长时间盯着的，跳脱的高饱和色只在需要被看见的地方用。
 */
enum class AkAccent(
    val label: String,
    val latin: String,
    val color: Color,
    /** 铺在主题色**实底**上的文字色（保证对比度） */
    val onAccent: Color,
) {
    AQUA("水色", "AQUA", Color(0xFF3FD4DE), Color(0xFF00252A)),
    TEAL("青碧", "TEAL", Color(0xFF2FC0A8), Color(0xFF00201B)),
    AZURE("天青", "AZURE", Color(0xFF4FA8FF), Color(0xFF001A33)),
    VIOLET("藕荷", "VIOLET", Color(0xFF9C8CFF), Color(0xFF150E33)),
    SAKURA("桃粉", "SAKURA", Color(0xFFFF8FB1), Color(0xFF3A0E1C)),
    AMBER("琥珀", "AMBER", Color(0xFFFFC24B), Color(0xFF2A1B00)),
    GEMINI("星辉", "GEMINI", Color(0xFF6D4DFF), Color.White),
    DEEPSEEK("鲸蓝", "DEEPSEEK", Color(0xFF3B5BF5), Color.White),
    CHATGPT("极简", "CHATGPT", Color(0xFF0B7D61), Color.White),
    CLAUDE("暖陶", "CLAUDE", Color(0xFFB85435), Color.White),
    QWEN("紫穹", "QWEN", Color(0xFF615CED), Color(0xFFFFFFFF)),
    ;

    companion object {
        fun byName(name: String?): AkAccent =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: AQUA
    }

    /** 实底文字由强调色决定，与外层底色无关。 */
    fun onOnAccentSafe(): Color = onAccent
}

/**
 * 可选**底色**。
 *
 * 真机反馈纠正过一次：「基础底色不该是黑色…最好是白色或者半透明」。
 * 所以默认是**半透明**（毛玻璃感），另外给纯白/雾灰，也保留深青给喜欢暗色的人。
 */
enum class AkBase(val label: String, val latin: String) {
    /** 半透明：近白底 + 半透明白面板，压住风景图时是毛玻璃 */
    FROST("半透明", "FROST"),

    /** 纯白 */
    WHITE("纯白", "WHITE"),

    /** 雾灰：比纯白柔和一点 */
    MIST("雾灰", "MIST"),

    /** 深青：暗色底 */
    DARK("深青", "DARK"),

    /** 星云：Gemini 风格深空极光玻璃底色 */
    GEMINI("星云", "GEMINI"),

    /** 暖纸：Claude 标志性温润羊皮纸米杏底色 */
    CLAUDE("暖纸", "CLAUDE"),

    /** 石墨：ChatGPT 标志性极简中性炭灰暗底 */
    CHATGPT("石墨", "CHATGPT"),
    ;

    /** 浅色底要配浅色 Material 配色，否则对话框/输入框还是黑底 */
    val isLight: Boolean get() = this != DARK && this != GEMINI && this != CHATGPT

    companion object {
        fun byName(name: String?): AkBase =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: FROST
    }
}

/**
 * 应用主题。
 *
 * ⚠️ 这里**不是** Material 的常规写法：配色不是通过 `MaterialTheme.colorScheme` 传下去的，
 * 而是直接写进 [Ak] 这个单例 —— 因为界面上大量绘制（`drawBehind`、自绘切角、Canvas）
 * 拿不到 `@Composable` 上下文，读不到 colorScheme。用 [key] 把子树按主题重建，
 * 保证换色时一定生效（换主题是低频操作，重建一次完全不心疼）。
 */
@Composable
fun EcardLedgerTheme(
    base: AkBase = AkBase.FROST,
    accent: AkAccent = AkAccent.AQUA,
    content: @Composable () -> Unit,
) {
    // Ak 字段已是 mutableStateOf：就地更新即可触发所有读取它的组件和自绘刷新，
    // 不再用 key(...) 销毁整棵树，避免换主题色时导航栈、当前 Tab 和入场动画全部重置。
    if (Ak.base != base || Ak.accent != accent.color) {
        Ak.apply(base, accent)
    }
    val surfaceContainerLowest = when (base) {
        AkBase.DARK -> Color(0xFF061317)
        AkBase.GEMINI -> Color(0xFF121833)
        AkBase.CHATGPT -> Color(0xFF141414)
        AkBase.CLAUDE -> Color(0xFFFDFBF7)
        else -> Color(0xFFFFFFFF)
    }
    val surfaceContainerLow = when (base) {
        AkBase.FROST -> Color(0xC2FFFFFF)
        AkBase.WHITE -> Color(0xFFFAFDFE)
        AkBase.MIST -> Color(0xEBFFFFFF)
        AkBase.DARK -> Color(0xFF0A1B21)
        AkBase.GEMINI -> Color(0xE01B254A)
        AkBase.CHATGPT -> Color(0xFF1C1C1C)
        AkBase.CLAUDE -> Color(0xFFF9F4EC)
    }
    val surfaceContainer = when (base) {
        AkBase.FROST -> Color(0xDEFFFFFF)
        AkBase.WHITE -> Color(0xFFF5F9FA)
        AkBase.MIST -> Color(0xF5FFFFFF)
        AkBase.DARK -> Color(0xFF0E232B)
        AkBase.GEMINI -> Color(0xEB212D58)
        AkBase.CHATGPT -> Color(0xFF212121)
        AkBase.CLAUDE -> Color(0xFFF3ECE0)
    }
    // 对话框（AlertDialog）默认读 surfaceContainerHigh，必须是不透明且无紫色偏置的纯色
    val surfaceContainerHigh = when (base) {
        AkBase.DARK -> Color(0xFF102830)
        AkBase.GEMINI -> Color(0xFF23305E)
        AkBase.CHATGPT -> Color(0xFF282828)
        AkBase.CLAUDE -> Color(0xFFFBF7F0)
        else -> Color(0xFFFFFFFF)
    }
    // Card 默认读 surfaceContainerHighest，在浅色半透明/暗色深青底上与网格背景自然分层
    val surfaceContainerHighest = when (base) {
        AkBase.FROST -> Color(0xD6FFFFFF)
        AkBase.WHITE -> Color(0xFFF2F6F8)
        AkBase.MIST -> Color(0xF0FFFFFF)
        AkBase.DARK -> Color(0xFF132D36)
        AkBase.GEMINI -> Color(0xF028376B)
        AkBase.CHATGPT -> Color(0xFF2C2C2C)
        AkBase.CLAUDE -> Color(0xFFF0E7D8)
    }

    MaterialTheme(
        typography = AkTypography,
        colorScheme = if (base.isLight) {
            lightColorScheme(
                primary = accent.color,
                onPrimary = Ak.onAccent,
                primaryContainer = Ak.accent.copy(alpha = 0.18f),
                onPrimaryContainer = Ak.Text,
                // 容器色与 surfaceContainer* 全量显式指定，彻底去掉 Material 3 默认淡紫叠色
                secondary = Ak.Income,
                onSecondary = Color.White.readableOn(Ak.Income),
                secondaryContainer = Ak.accent.copy(alpha = 0.16f),
                onSecondaryContainer = Ak.Text,
                tertiary = Ak.Expense,
                onTertiary = Color.White.readableOn(Ak.Expense),
                tertiaryContainer = Ak.Expense.copy(alpha = 0.14f),
                onTertiaryContainer = Ak.Text,
                background = Ak.Bg,
                onBackground = Ak.Text,
                surface = Ak.PanelSolid,
                onSurface = Ak.Text,
                surfaceVariant = Ak.PanelHigh,
                onSurfaceVariant = Ak.TextDim,
                surfaceTint = Color.Transparent,
                surfaceContainerLowest = surfaceContainerLowest,
                surfaceContainerLow = surfaceContainerLow,
                surfaceContainer = surfaceContainer,
                surfaceContainerHigh = surfaceContainerHigh,
                surfaceContainerHighest = surfaceContainerHighest,
                outline = Ak.LineStrong,
                outlineVariant = Ak.Line,
                error = Ak.Expense,
                onError = Color.White.readableOn(Ak.Expense),
                errorContainer = Ak.Expense.copy(alpha = 0.13f),
                onErrorContainer = Color(0xFF7A1418),
            )
        } else {
            darkColorScheme(
                primary = accent.color,
                onPrimary = Ak.onAccent,
                primaryContainer = Ak.accent.copy(alpha = 0.22f),
                onPrimaryContainer = Ak.Text,
                secondary = Ak.Income,
                onSecondary = Color.White.readableOn(Ak.Income),
                secondaryContainer = Ak.accent.copy(alpha = 0.20f),
                onSecondaryContainer = Ak.Text,
                tertiary = Ak.Expense,
                onTertiary = Color.White.readableOn(Ak.Expense),
                tertiaryContainer = Ak.Expense.copy(alpha = 0.18f),
                onTertiaryContainer = Ak.Text,
                background = Ak.Bg,
                onBackground = Ak.Text,
                surface = Ak.PanelSolid,
                onSurface = Ak.Text,
                surfaceVariant = Ak.PanelHigh,
                onSurfaceVariant = Ak.TextDim,
                surfaceTint = Color.Transparent,
                surfaceContainerLowest = surfaceContainerLowest,
                surfaceContainerLow = surfaceContainerLow,
                surfaceContainer = surfaceContainer,
                surfaceContainerHigh = surfaceContainerHigh,
                surfaceContainerHighest = surfaceContainerHighest,
                outline = Ak.LineStrong,
                outlineVariant = Ak.Line,
                error = Ak.Expense,
                onError = Color.White.readableOn(Ak.Expense),
                errorContainer = Ak.Expense.copy(alpha = 0.22f),
                onErrorContainer = Color(0xFFFFD6DA),
            )
        },
        content = {
            CompositionLocalProvider(LocalContentColor provides Ak.Text) {
                content()
            }
        },
    )
}

internal fun contrast(a: Color, b: Color): Float {
    val x = a.luminance()
    val y = b.luminance()
    return (maxOf(x, y) + 0.05f) / (minOf(x, y) + 0.05f)
}

// Resolve opaque text once per palette change, retaining hue where possible.
internal fun Color.readableOn(surface: Color): Color {
    val ink = if (surface.luminance() > 0.179f) Color.Black else Color.White
    for (step in 0..32) {
        val candidate = if (step == 0) this else lerp(this, ink, step / 32f)
        if (contrast(candidate, surface) >= 4.5f) return candidate
    }
    return ink
}

// Resolve opaque text readable on BOTH flat canvas (Bg) and elevated surface (PanelSolid).
// Dark themes target >= 5.8:1 so tinted text (e.g. lavender on starry navy) stays luminous on translucent surfaces.
internal fun Color.readableOnBoth(surfaceA: Color, surfaceB: Color): Color {
    val isLight = surfaceA.luminance() > 0.179f
    val ink = if (isLight) Color.Black else Color.White
    val minRatio = if (isLight) 4.5f else 5.8f
    for (step in 0..32) {
        val candidate = if (step == 0) this else lerp(this, ink, step / 32f)
        if (contrast(candidate, surfaceA) >= minRatio && contrast(candidate, surfaceB) >= minRatio) {
            return candidate
        }
    }
    return ink
}

// Opaque outline for resting fields only. Text and focus retain the stronger ink.
internal fun fieldOutline(surface: Color, ink: Color): Color {
    var low = 0f
    var high = 1f
    repeat(10) {
        val mid = (low + high) / 2
        if (contrast(lerp(surface, ink, mid), surface) >= 3.05f) high = mid else low = mid
    }
    return lerp(surface, ink, high)
}

internal object AkLayout {
    val segment get() = RoundedCornerShape(AkRadius.control)
    val inset = AkSpace.md
    val pagePadding = AkSpace.lg
    val sectionGap = AkSpace.xl
    val dock = 64.dp
    val touch = 48.dp
    val gap = AkSpace.sm
    val rowIcon = 38.dp
    val rowDividerIndent = 66.dp
    val outline = 1.dp
    val amount = TextStyle(
        fontFeatureSettings = AkNumFeature,
        platformStyle = AkPlatformTextStyle,
        lineHeightStyle = AkLineHeightStyle,
    )
    val balance = AkType.summaryAmount
}

internal object AkMotion {
    const val selection = 160
    const val value = 240
    const val progress = 360
}

object AkRadius {
    val sheet = 20.dp
    val card = 10.dp
    val control = 8.dp
    val chip = 6.dp
    val pill = 999.dp
}

object AkChartPalette {
    private val warm = listOf(0xFFB85435, 0xFFBB832D, 0xFF648568, 0xFF567A94,
        0xFF976987, 0xFF32847F, 0xFFA45C64, 0xFF887658).map { Color(it) }
    private val night = listOf(0xFF70BAEF, 0xFFA794EF, 0xFF65C7AE, 0xFFEA8CA4,
        0xFFEABA65, 0xFF839CEE, 0xFFE89972, 0xFFADCE85).map { Color(it) }
    private val day = listOf(0xFF367FB5, 0xFF7166B3, 0xFF278473, 0xFFBF606F,
        0xFFAB8129, 0xFF546AA3, 0xFFBB6849, 0xFF678943).map { Color(it) }

    val colors get() = when {
        Ak.base == AkBase.CLAUDE || Ak.visualStyle == AkVisualStyle.CLAUDE -> warm
        !Ak.base.isLight -> night
        else -> day
    }
}
