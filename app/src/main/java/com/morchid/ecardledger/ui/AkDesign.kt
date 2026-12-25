package com.morchid.ecardledger.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 配色与界面零件。
 *
 * ## 视觉方向（修正过两次）
 *
 * 《明日方舟》在这里是**动画与排布**的参考 —— 切角面板、细线分割、大写拉丁副标题、
 * 干脆的短动画、硬反馈（无涟漪）。**配色不照搬它的黑黄**。
 *
 * 底色和主题色是**两件事**，各自可换：
 *  - 底色：默认**半透明**（近白底 + 半透明白面板，压住风景图是毛玻璃），另有纯白/雾灰/深青
 *  - 主题色：默认**水色**，另有青碧/天青/藕荷/桃粉/琥珀
 *
 * ## 透明度
 *
 * 浅色底下"半透明"才有意义：面板、置顶栏、底栏都用半透明白，
 * 顶部风景图能透出来，也让"内容从下面滑过去"在视觉上成立。
 */
object Ak {
    /**
     * 当前主题色与底色：由 Compose mutableStateOf 驱动。
     * 这样切主题时会就地触发重组与自绘刷新，不需要用 key(...) 销毁整棵导航树与页面状态。
     */
    var accent: Color by mutableStateOf(AkAccent.AQUA.color)
        internal set
    var onAccent: Color by mutableStateOf(AkAccent.AQUA.onAccent)
        internal set

    /** 当前底色 */
    var base: AkBase by mutableStateOf(AkBase.FROST)
        internal set

    /** 当前激活的视觉体系（默认方舟；选 AI 品牌底色/主题色时自动切换到对应品牌美学） */
    var visualStyle: AkVisualStyle by mutableStateOf(AkVisualStyle.ARKNIGHTS)
        internal set

    /** 兼容旧调用：是否启用 Gemini 极光星辉风格 */
    val isGeminiStyle: Boolean get() = visualStyle == AkVisualStyle.GEMINI

    /** 是否启用任意 AI 品牌柔和圆角风格（Gemini / DeepSeek / ChatGPT / Claude / Qwen） */
    val isBrandStyle: Boolean get() = visualStyle.isAiBrand

    /** Google Gemini 招牌四色极光色带：晴空蓝 → 星辉鸢尾紫 → 兰花粉紫 → 绯红玫瑰 */
    val GEMINI_GRADIENT: List<Color> = AkVisualStyle.GEMINI.gradientColors

    val accentBrush: Brush
        get() = if (isBrandStyle) {
            Brush.linearGradient(visualStyle.gradientColors)
        } else {
            SolidColor(accent)
        }

    val accentVerticalBrush: Brush
        get() = if (isBrandStyle) {
            Brush.verticalGradient(visualStyle.gradientColors)
        } else {
            SolidColor(accent)
        }

    val panelBorderBrush: Brush
        get() = when (visualStyle) {
            AkVisualStyle.ARKNIGHTS -> SolidColor(Line)
            AkVisualStyle.CHATGPT -> SolidColor(if (base.isLight) Color(0x26000000) else Color(0x2EFFFFFF))
            AkVisualStyle.CLAUDE -> SolidColor(if (base.isLight) Color(0x45D97757) else Color(0x52E89B6C))
            else -> {
                val alpha = if (base.isLight) 0.46f else 0.58f
                Brush.linearGradient(visualStyle.gradientColors.map { it.copy(alpha = alpha) })
            }
        }

    // ---------------------------------------------------------------- 底色相关（随底色切换）
    var Bg: Color by mutableStateOf(Color(0xFFF5F9FA))
        internal set
    var BgDeep: Color by mutableStateOf(Color(0xFFEAF1F3))
        internal set

    /** 面板：浅色底下是「半透明白」，压住风景图就是毛玻璃 */
    var Panel: Color by mutableStateOf(Color(0xB3FFFFFF))
        internal set
    var PanelHigh: Color by mutableStateOf(Color(0xCCFFFFFF))
        internal set

    /** 需要不透明时用（对话框、输入框底） */
    var PanelSolid: Color by mutableStateOf(Color(0xFFFFFFFF))
        internal set

    /** 置顶栏 / 底栏的半透明底 */
    var Scrim: Color by mutableStateOf(Color(0xD9FFFFFF))
        internal set
    var ScrimLight: Color by mutableStateOf(Color(0x99FFFFFF))
        internal set

    /** 细线 */
    var Line: Color by mutableStateOf(Color(0x1F0B1F26))
        internal set
    var LineStrong: Color by mutableStateOf(Color(0x330B1F26))
        internal set

    var Text: Color by mutableStateOf(Color(0xFF0E1C22))
        internal set
    var TextDim: Color by mutableStateOf(Color(0xFF5A6C74))
        internal set
    var TextFaint: Color by mutableStateOf(Color(0x8C5A6C74))
        internal set

    /** 语义色：浅色底上要压深一档才看得清 */
    var Income: Color by mutableStateOf(Color(0xFF12A66A))
        internal set
    var Expense: Color by mutableStateOf(Color(0xFFE0484D))
        internal set
    var Warning: Color by mutableStateOf(Color(0xFFD9822B))
        internal set

    /** 背景网格线 */
    var gridLine: Color by mutableStateOf(Color(0x0A0B1F26))
        internal set

    internal fun apply(b: AkBase, a: AkAccent) {
        base = b
        accent = a.color
        onAccent = a.onAccent
        visualStyle = AkVisualStyle.resolve(b, a)
        when (b) {
            AkBase.FROST -> {
                Bg = Color(0xFFF5F9FA); BgDeep = Color(0xFFEAF1F3)
                Panel = Color(0xB3FFFFFF); PanelHigh = Color(0xCCFFFFFF)
                PanelSolid = Color(0xFFFFFFFF)
                Scrim = Color(0xD9FFFFFF); ScrimLight = Color(0x99FFFFFF)
                Line = Color(0x1F0B1F26); LineStrong = Color(0x330B1F26)
                Text = Color(0xFF0E1C22); TextDim = Color(0xFF5A6C74); TextFaint = Color(0x8C5A6C74)
                Income = Color(0xFF12A66A); Expense = Color(0xFFE0484D); Warning = Color(0xFFD9822B)
                gridLine = Color(0x0A0B1F26)
            }
            AkBase.WHITE -> {
                Bg = Color(0xFFFFFFFF); BgDeep = Color(0xFFF5F7F8)
                Panel = Color(0xFFF7FAFB); PanelHigh = Color(0xFFEDF2F4)
                PanelSolid = Color(0xFFFFFFFF)
                Scrim = Color(0xF2FFFFFF); ScrimLight = Color(0xCCFFFFFF)
                Line = Color(0x1A0B1F26); LineStrong = Color(0x330B1F26)
                Text = Color(0xFF0E1C22); TextDim = Color(0xFF5A6C74); TextFaint = Color(0x8C5A6C74)
                Income = Color(0xFF12A66A); Expense = Color(0xFFE0484D); Warning = Color(0xFFD9822B)
                gridLine = Color(0x080B1F26)
            }
            AkBase.MIST -> {
                Bg = Color(0xFFEDF1F3); BgDeep = Color(0xFFE2E8EB)
                Panel = Color(0xE6FFFFFF); PanelHigh = Color(0xF2FFFFFF)
                PanelSolid = Color(0xFFFFFFFF)
                Scrim = Color(0xE6FFFFFF); ScrimLight = Color(0xB3FFFFFF)
                Line = Color(0x240B1F26); LineStrong = Color(0x380B1F26)
                Text = Color(0xFF101E24); TextDim = Color(0xFF55666E); TextFaint = Color(0x8C55666E)
                Income = Color(0xFF0F9A62); Expense = Color(0xFFD64247); Warning = Color(0xFFC97A26)
                gridLine = Color(0x0D0B1F26)
            }
            AkBase.DARK -> {
                Bg = Color(0xFF061317); BgDeep = Color(0xFF030C0F)
                Panel = Color(0x14FFFFFF); PanelHigh = Color(0x24FFFFFF)
                PanelSolid = Color(0xFF0C1F26)
                Scrim = Color(0xE6061317); ScrimLight = Color(0x99061317)
                Line = Color(0x1FFFFFFF); LineStrong = Color(0x42FFFFFF)
                Text = Color(0xFFE9F6F8); TextDim = Color(0xFF93AEB4); TextFaint = Color(0x70FFFFFF)
                Income = Color(0xFF45E0A0); Expense = Color(0xFFFF6B7A); Warning = Color(0xFFFFA24B)
                gridLine = Color(0x0AFFFFFF)
            }
            AkBase.GEMINI -> {
                // 暮色靛蓝星云底色：提亮整体明度并带入柔和蓝紫星云质感，彻底告别纯黑压抑感
                Bg = Color(0xFF161E3D); BgDeep = Color(0xFF101630)
                Panel = Color(0xB8212D58); PanelHigh = Color(0xDB2C3B70)
                PanelSolid = Color(0xFF1F2B52)
                Scrim = Color(0xE6172042); ScrimLight = Color(0xA6172042)
                Line = Color(0x429EB8FF); LineStrong = Color(0x70C68BFF)
                Text = Color(0xFFF4F7FF); TextDim = Color(0xFFB6C4E8); TextFaint = Color(0x8FB6C4E8)
                Income = Color(0xFF4CE8BD); Expense = Color(0xFFFF7597); Warning = Color(0xFFFFBE64)
                gridLine = Color(0x149EB8FF)
            }
            AkBase.CLAUDE -> {
                // Claude 温润羊皮纸米杏底 + 柔和咖啡炭墨字
                Bg = Color(0xFFF5EFE6); BgDeep = Color(0xFFEBE2D5)
                Panel = Color(0xEBFCF9F4); PanelHigh = Color(0xFFF3ECE0)
                PanelSolid = Color(0xFFFCF9F4)
                Scrim = Color(0xEBFAF5EC); ScrimLight = Color(0xB8FAF5EC)
                Line = Color(0x2B8C5B3E); LineStrong = Color(0x4AD97757)
                Text = Color(0xFF2B221B); TextDim = Color(0xFF6B5B4E); TextFaint = Color(0x996B5B4E)
                Income = Color(0xFF2D8A68); Expense = Color(0xFFC94F42); Warning = Color(0xFFD97757)
                gridLine = Color(0x128C5B3E)
            }
            AkBase.CHATGPT -> {
                // ChatGPT 极简中性石墨炭灰暗底（零蓝紫偏色，极净高对比）
                Bg = Color(0xFF171717); BgDeep = Color(0xFF101010)
                Panel = Color(0xEB212121); PanelHigh = Color(0xFF2C2C2C)
                PanelSolid = Color(0xFF212121)
                Scrim = Color(0xEB171717); ScrimLight = Color(0xB3171717)
                Line = Color(0x26FFFFFF); LineStrong = Color(0x45FFFFFF)
                Text = Color(0xFFECECEC); TextDim = Color(0xFFA3A3A3); TextFaint = Color(0x78A3A3A3)
                Income = Color(0xFF19C37D); Expense = Color(0xFFF87171); Warning = Color(0xFFFBBF24)
                gridLine = Color(0x0DFFFFFF)
            }
        }
    }

    /** 主题色的淡化版：给描边、装饰线用 */
    val accentSoft: Color get() = accent.copy(alpha = 0.55f)
    val accentGlow: Color get() = accent.copy(alpha = 0.20f)
    val accentDeep: Color get() = accent.copy(alpha = 0.75f)
}

/** 切角形状：默认切右上角 */
class AkCutCorner(
    private val cut: Dp = 10.dp,
    private val topStart: Boolean = false,
    private val topEnd: Boolean = true,
    private val bottomEnd: Boolean = false,
    private val bottomStart: Boolean = false,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val c = with(density) { cut.toPx() }.coerceAtMost(minOf(size.width, size.height) / 2f)
        val path = Path().apply {
            moveTo(if (topStart) c else 0f, 0f)
            if (topEnd) {
                lineTo(size.width - c, 0f)
                lineTo(size.width, c)
            } else {
                lineTo(size.width, 0f)
            }
            if (bottomEnd) {
                lineTo(size.width, size.height - c)
                lineTo(size.width - c, size.height)
            } else {
                lineTo(size.width, size.height)
            }
            if (bottomStart) {
                lineTo(c, size.height)
                lineTo(0f, size.height - c)
            } else {
                lineTo(0f, size.height)
            }
            if (topStart) lineTo(0f, c)
            close()
        }
        return Outline.Generic(path)
    }
}

/**
 * Gemini 招牌四角星芒矢量徽记（纯 Path 二次贝塞尔曲线绘制，任意 DPI 锐利清晰）。
 */
@Composable
fun GeminiSparkle(
    size: Dp = 14.dp,
    modifier: Modifier = Modifier,
    brush: Brush = Brush.linearGradient(Ak.GEMINI_GRADIENT),
) {
    Box(
        modifier
            .size(size)
            .drawBehind {
                val cx = this.size.width / 2f
                val cy = this.size.height / 2f
                val rx = this.size.width / 2f
                val ry = this.size.height / 2f
                val path = Path().apply {
                    moveTo(cx, cy - ry)
                    quadraticTo(cx, cy, cx + rx, cy)
                    quadraticTo(cx, cy, cx, cy + ry)
                    quadraticTo(cx, cy, cx - rx, cy)
                    quadraticTo(cx, cy, cx, cy - ry)
                    close()
                }
                drawPath(path, brush = brush)
            },
    )
}

/**
 * 矢量程序化绘制的 Gemini 极光星云头图（任意 DPI 零压缩伪影，且自动适配深浅底色）：
 *  - 深色星云底：暮色靛蓝 → 鸢尾紫底色 + 三层流动丝绸极光光带 + 晶透光晕 + 四角星芒星座；
 *  - 浅色底配星辉：梦幻珠光晴空蓝 → 淡薰衣草紫 → 柔和樱粉极光流带。
 */
@Composable
fun GeminiAuroraArt(modifier: Modifier = Modifier) {
    val isLight = Ak.base.isLight
    Box(
        modifier.drawBehind {
            val w = size.width
            val h = size.height

            // 1. 氛围底色渐变
            val bgColors = if (isLight) {
                listOf(
                    Color(0xFFDBE9FF),
                    Color(0xFFE7DCFF),
                    Color(0xFFFFE0EC),
                )
            } else {
                listOf(
                    Color(0xFF1A275A),
                    Color(0xFF28205F),
                    Color(0xFF3A1E58),
                )
            }
            drawRect(
                brush = Brush.linearGradient(
                    colors = bgColors,
                    start = Offset(0f, 0f),
                    end = Offset(w, h),
                ),
            )

            // 2. 底部柔和星云光团（提供立体纵深）
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF4FC3FF).copy(alpha = if (isLight) 0.45f else 0.52f),
                        Color.Transparent,
                    ),
                    center = Offset(w * 0.16f, h * 0.28f),
                    radius = w * 0.46f,
                ),
                radius = w * 0.46f,
                center = Offset(w * 0.16f, h * 0.28f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF8B6EFF).copy(alpha = if (isLight) 0.42f else 0.58f),
                        Color.Transparent,
                    ),
                    center = Offset(w * 0.56f, h * 0.42f),
                    radius = w * 0.50f,
                ),
                radius = w * 0.50f,
                center = Offset(w * 0.56f, h * 0.42f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFFFF729F).copy(alpha = if (isLight) 0.36f else 0.46f),
                        Color.Transparent,
                    ),
                    center = Offset(w * 0.88f, h * 0.30f),
                    radius = w * 0.42f,
                ),
                radius = w * 0.42f,
                center = Offset(w * 0.88f, h * 0.30f),
            )

            // 3. 第一层流动丝绸极光丝带（天蓝 → 鸢尾紫 → 玫瑰粉）
            val ribbon1 = Path().apply {
                moveTo(-w * 0.05f, h * 0.72f)
                cubicTo(w * 0.24f, h * 0.14f, w * 0.58f, h * 0.92f, w * 1.05f, h * 0.24f)
                lineTo(w * 1.05f, h * 0.52f)
                cubicTo(w * 0.60f, h * 1.08f, w * 0.26f, h * 0.38f, -w * 0.05f, h * 0.95f)
                close()
            }
            drawPath(
                path = ribbon1,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF4FC3FF).copy(alpha = if (isLight) 0.52f else 0.62f),
                        Color(0xFF8B6EFF).copy(alpha = if (isLight) 0.55f else 0.68f),
                        Color(0xFFD06BFF).copy(alpha = if (isLight) 0.52f else 0.65f),
                        Color(0xFFFF7EA5).copy(alpha = if (isLight) 0.48f else 0.58f),
                    ),
                    start = Offset(0f, h * 0.5f),
                    end = Offset(w, h * 0.3f),
                ),
            )

            // 4. 第二层交错晶透棱镜极光带
            val ribbon2 = Path().apply {
                moveTo(-w * 0.05f, h * 0.32f)
                cubicTo(w * 0.30f, h * 0.78f, w * 0.66f, h * 0.06f, w * 1.05f, h * 0.62f)
                lineTo(w * 1.05f, h * 0.78f)
                cubicTo(w * 0.64f, h * 0.26f, w * 0.30f, h * 0.94f, -w * 0.05f, h * 0.48f)
                close()
            }
            drawPath(
                path = ribbon2,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF91D5FF).copy(alpha = if (isLight) 0.42f else 0.45f),
                        Color(0xFFC490FF).copy(alpha = if (isLight) 0.46f else 0.52f),
                        Color(0xFFFF96B8).copy(alpha = if (isLight) 0.40f else 0.46f),
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(w, h),
                ),
            )

            // 5. 高光流线描边（模拟玻璃折射边缘）
            val highlightStroke = Path().apply {
                moveTo(-w * 0.04f, h * 0.72f)
                cubicTo(w * 0.24f, h * 0.14f, w * 0.58f, h * 0.92f, w * 1.04f, h * 0.24f)
            }
            drawPath(
                path = highlightStroke,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.08f),
                        Color.White.copy(alpha = if (isLight) 0.85f else 0.68f),
                        Color(0xFFFFD1E8).copy(alpha = if (isLight) 0.75f else 0.58f),
                        Color.White.copy(alpha = 0.12f),
                    ),
                ),
                style = Stroke(width = 1.6.dp.toPx()),
            )

            // 6. Gemini 四角星芒星座（主星 + 伴星 + 微光星尘）
            fun drawStar(cx: Float, cy: Float, radius: Float, alpha: Float, glow: Boolean) {
                if (glow) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.White.copy(alpha = alpha * 0.55f),
                                Color(0xFFB594FF).copy(alpha = alpha * 0.28f),
                                Color.Transparent,
                            ),
                            center = Offset(cx, cy),
                            radius = radius * 2.4f,
                        ),
                        radius = radius * 2.4f,
                        center = Offset(cx, cy),
                    )
                }
                val star = Path().apply {
                    moveTo(cx, cy - radius)
                    quadraticTo(cx, cy, cx + radius, cy)
                    quadraticTo(cx, cy, cx, cy + radius)
                    quadraticTo(cx, cy, cx - radius, cy)
                    quadraticTo(cx, cy, cx, cy - radius)
                    close()
                }
                drawPath(
                    path = star,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = alpha),
                            Color(0xFFE3D4FF).copy(alpha = alpha * 0.95f),
                            Color(0xFFFFC2DC).copy(alpha = alpha * 0.90f),
                        ),
                        start = Offset(cx - radius, cy - radius),
                        end = Offset(cx + radius, cy + radius),
                    ),
                )
            }

            val baseR = minOf(w, h)
            drawStar(w * 0.80f, h * 0.34f, baseR * 0.15f, 0.96f, glow = true)
            drawStar(w * 0.89f, h * 0.24f, baseR * 0.075f, 0.85f, glow = true)
            drawStar(w * 0.72f, h * 0.22f, baseR * 0.055f, 0.72f, glow = false)
            drawStar(w * 0.22f, h * 0.36f, baseR * 0.095f, 0.82f, glow = true)
            drawStar(w * 0.15f, h * 0.26f, baseR * 0.048f, 0.65f, glow = false)

            // 精致微光星点
            val dotColor = if (isLight) Color.White.copy(alpha = 0.80f) else Color(0xFFEFF4FF).copy(alpha = 0.72f)
            listOf(
                Triple(0.36f, 0.26f, 2.0f),
                Triple(0.48f, 0.52f, 1.8f),
                Triple(0.62f, 0.34f, 2.2f),
                Triple(0.92f, 0.56f, 1.8f),
                Triple(0.08f, 0.52f, 1.6f),
            ).forEach { (fx, fy, r) ->
                drawCircle(dotColor, radius = r.dp.toPx(), center = Offset(w * fx, h * fy))
            }
        },
    )
}

/**
 * 面板：默认方舟硬切角；切换为 Gemini 星辉/星云风时自动切换为柔和星云玻璃卡片 + 蓝紫粉极光描边与星芒徽记。
 *
 * @param accent 左上角的小色块；null 不画
 * @param tag 右上角的短标签（如 "TODAY"）
 */
@Composable
fun AkPanel(
    modifier: Modifier = Modifier,
    accent: Color? = null,
    tag: String? = null,
    contentPadding: Dp = 14.dp,
    content: @Composable () -> Unit,
) {
    val style = Ak.visualStyle
    val brand = style.isAiBrand
    val cornerDp = when (style) {
        AkVisualStyle.GEMINI, AkVisualStyle.QWEN -> 16.dp
        AkVisualStyle.CLAUDE -> 14.dp
        AkVisualStyle.DEEPSEEK, AkVisualStyle.CHATGPT -> 12.dp
        AkVisualStyle.ARKNIGHTS -> 0.dp
    }
    val shape: Shape = if (brand) RoundedCornerShape(cornerDp) else AkCutCorner()
    val panelWash: Brush = when (style) {
        AkVisualStyle.GEMINI -> {
            val a = if (Ak.base.isLight) 0.08f else 0.14f
            Brush.linearGradient(listOf(Color(0xFF8B6EFF).copy(alpha = a), Color(0xFFD06BFF).copy(alpha = a * 0.65f), Color.Transparent))
        }
        AkVisualStyle.DEEPSEEK -> {
            val a = if (Ak.base.isLight) 0.06f else 0.12f
            Brush.linearGradient(listOf(Color(0xFF4D6BFE).copy(alpha = a), Color(0xFF38BDF8).copy(alpha = a * 0.45f), Color.Transparent))
        }
        AkVisualStyle.QWEN -> {
            val a = if (Ak.base.isLight) 0.07f else 0.13f
            Brush.linearGradient(listOf(Color(0xFF615CED).copy(alpha = a), Color(0xFF9E6BFF).copy(alpha = a * 0.55f), Color.Transparent))
        }
        AkVisualStyle.CLAUDE -> {
            val a = if (Ak.base.isLight) 0.05f else 0.10f
            Brush.linearGradient(listOf(Color(0xFFD97757).copy(alpha = a), Color.Transparent))
        }
        else -> SolidColor(Color.Transparent)
    }
    Box(
        modifier
            .clip(shape)
            .background(Ak.Panel)
            .background(panelWash)
            .border(if (style == AkVisualStyle.GEMINI || style == AkVisualStyle.QWEN) 1.2.dp else 1.dp, Ak.panelBorderBrush, shape),
    ) {
        if (accent != null) {
            if (brand) {
                Box(
                    Modifier
                        .padding(start = 1.dp, top = 12.dp)
                        .size(width = 3.dp, height = 22.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(
                            if (accent == Ak.accent) Ak.accentVerticalBrush else SolidColor(accent),
                        ),
                )
            } else {
                Box(
                    Modifier
                        .padding(start = 1.dp, top = 1.dp)
                        .size(width = 3.dp, height = 22.dp)
                        .background(accent),
                )
            }
        }
        Column(Modifier.padding(contentPadding)) {
            if (tag != null) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (brand) {
                        BrandEmblem(style = style, size = 10.dp)
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        tag,
                        color = Ak.TextFaint,
                        fontSize = 10.sp,
                        letterSpacing = 1.6.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Spacer(Modifier.height(2.dp))
            }
            content()
        }
    }
}

/** 区块标题：黄条 + 中文 + 大写拉丁 + 一条延伸的细线 */
@Composable
fun AkSectionTitle(
    cn: String,
    latin: String,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(width = 3.dp, height = 16.dp)
                .background(Ak.accentVerticalBrush),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            cn,
            color = Ak.Text,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            latin.uppercase(),
            color = Ak.TextFaint,
            fontSize = 10.sp,
            letterSpacing = 2.sp,
        )
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier
                .weight(1f)
                .height(1.dp)
                .background(Ak.Line),
        )
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

/** 细分割线；[strong] 时更亮一档 */
@Composable
fun AkLine(modifier: Modifier = Modifier, strong: Boolean = false) {
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(if (strong) Ak.LineStrong else Ak.Line),
    )
}

/** 斜线装饰（三个斜杠） */
@Composable
fun AkSlashes(
    count: Int = 3,
    color: Color = Ak.accent,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .size(width = (count * 5 + 2).dp, height = 12.dp)
            .drawBehind {
                val w = 2.dp.toPx()
                val gap = 5.dp.toPx()
                repeat(count) { i ->
                    val x = i * gap
                    drawLine(
                        color = color,
                        start = Offset(x, size.height),
                        end = Offset(x + w + 2.dp.toPx(), 0f),
                        strokeWidth = w,
                    )
                }
            },
    )
}

/** 等宽数字排版（Tabular Numerals）：让列表与报表中的金额小数点严格竖直对齐 */
internal const val AkTnumFeature: String = "tnum"

/**
 * 金额数字：大字号 + 小一号的货币符号 + 等宽数字对齐。
 * 方舟的数字排版很有辨识度 —— 金额本身是主角，符号和单位都退到后面。
 */
@Composable
fun AkAmount(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Ak.Text,
    fontSize: Int = 34,
    prefix: String = "¥",
    suffix: String? = null,
) {
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        Text(
            prefix,
            color = color.copy(alpha = 0.7f),
            fontSize = (fontSize * 0.45f).sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(bottom = (fontSize * 0.12f).dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text,
            color = color,
            fontSize = fontSize.sp,
            fontWeight = FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = AkTnumFeature),
        )
        if (suffix != null) {
            Spacer(Modifier.width(6.dp))
            Text(
                suffix,
                color = Ak.TextFaint,
                fontSize = (fontSize * 0.35f).sp,
                modifier = Modifier.padding(bottom = (fontSize * 0.14f).dp),
            )
        }
    }
}

/** 二级页统一顶栏：半透明底 + 状态栏留白 + 主题色竖条 + 中文主标题 + 大写拉丁副标 + 细底线 */
@Composable
fun AkTopBar(
    title: String,
    latin: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier
            .fillMaxWidth()
            .background(Ak.Scrim)
            .statusBarsPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) {
                Text("返回", color = Ak.TextDim, fontSize = 14.sp)
            }
            if (Ak.isBrandStyle) {
                BrandEmblem(style = Ak.visualStyle, size = 16.dp)
            } else {
                Box(
                    Modifier
                        .size(width = 3.dp, height = 16.dp)
                        .background(Ak.accent),
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    color = Ak.Text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    latin.uppercase(),
                    color = Ak.TextFaint,
                    fontSize = 9.sp,
                    letterSpacing = 1.6.sp,
                )
            }
            if (trailing != null) {
                trailing()
            }
        }
        AkLine()
    }
}

/**
 * 底部非打断式轻提示条（替代频繁弹出的模态 AlertDialog）。
 * 带切角、主题色竖条与关闭按钮，可点击立刻收起，也可由调用方定时自动消退。
 */
@Composable
fun AkToastBanner(
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val closeInteraction = remember { MutableInteractionSource() }
    val shape: Shape = if (Ak.isBrandStyle) RoundedCornerShape(14.dp) else AkCutCorner(cut = 8.dp)
    Box(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Ak.PanelSolid)
            .border(1.dp, if (Ak.isBrandStyle) Ak.panelBorderBrush else SolidColor(Ak.LineStrong), shape),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (Ak.isBrandStyle) {
                BrandEmblem(style = Ak.visualStyle, size = 14.dp)
            } else {
                Box(
                    Modifier
                        .size(width = 3.dp, height = 18.dp)
                        .background(Ak.accent),
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                message,
                color = Ak.Text,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "×",
                color = Ak.TextDim,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clickable(
                        interactionSource = closeInteraction,
                        indication = null,
                        onClick = onDismiss,
                    )
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

/** 状态小标签：细边框 + 彩色文字 */
@Composable
fun AkTag(
    text: String,
    color: Color = Ak.accent,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .clip(RoundedCornerShape(1.dp))
            .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(1.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text,
            color = color,
            fontSize = 10.sp,
            letterSpacing = 0.5.sp,
        )
    }
}

/**
 * 背景装饰：
 *  - 默认方舟模式：极暗网格 + 右上角斜向色块；
 *  - Gemini 极光星辉模式：蓝紫粉柔和极光光晕 + 细腻星点微光。
 * 用 drawBehind 画，不给布局增加任何节点。
 */
@Composable
fun AkBackground(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val style = Ak.visualStyle
    val light = Ak.base.isLight
    Box(
        modifier
            .background(Ak.Bg)
            .drawBehind {
                when (style) {
                    AkVisualStyle.GEMINI -> {
                        if (!light) {
                            drawRect(
                                brush = Brush.linearGradient(
                                    colors = listOf(Color(0xFF17224A), Color(0xFF1D1D48), Color(0xFF281D4B)),
                                    start = Offset.Zero,
                                    end = Offset(size.width, size.height),
                                ),
                            )
                        } else {
                            drawRect(
                                brush = Brush.linearGradient(
                                    colors = listOf(
                                        Color(0xFF4FA8FF).copy(alpha = 0.08f),
                                        Color(0xFF8B6EFF).copy(alpha = 0.07f),
                                        Color(0xFFFF729F).copy(alpha = 0.06f),
                                    ),
                                    start = Offset.Zero,
                                    end = Offset(size.width, size.height),
                                ),
                            )
                        }
                        val glowAlphaPrimary = if (light) 0.20f else 0.42f
                        val glowAlphaSecondary = if (light) 0.18f else 0.36f
                        val glowAlphaRose = if (light) 0.14f else 0.28f
                        drawCircle(
                            brush = Brush.radialGradient(
                                listOf(Color(0xFF4FA8FF).copy(alpha = glowAlphaPrimary), Color.Transparent),
                                center = Offset(size.width * 0.88f, size.height * 0.10f),
                                radius = size.width * 0.78f,
                            ),
                            radius = size.width * 0.78f,
                            center = Offset(size.width * 0.88f, size.height * 0.10f),
                        )
                        drawCircle(
                            brush = Brush.radialGradient(
                                listOf(Color(0xFF8B6EFF).copy(alpha = glowAlphaSecondary), Color.Transparent),
                                center = Offset(size.width * 0.12f, size.height * 0.42f),
                                radius = size.width * 0.72f,
                            ),
                            radius = size.width * 0.72f,
                            center = Offset(size.width * 0.12f, size.height * 0.42f),
                        )
                        drawCircle(
                            brush = Brush.radialGradient(
                                listOf(Color(0xFFFF729F).copy(alpha = glowAlphaRose), Color.Transparent),
                                center = Offset(size.width * 0.80f, size.height * 0.85f),
                                radius = size.width * 0.68f,
                            ),
                            radius = size.width * 0.68f,
                            center = Offset(size.width * 0.80f, size.height * 0.85f),
                        )
                        val starColor = if (light) Color(0x4D8B6EFF) else Color(0x75E5EEFF)
                        listOf(
                            Triple(0.14f, 0.12f, 2.2f),
                            Triple(0.84f, 0.22f, 2.8f),
                            Triple(0.68f, 0.08f, 1.8f),
                            Triple(0.26f, 0.66f, 2.0f),
                            Triple(0.90f, 0.58f, 2.4f),
                            Triple(0.18f, 0.88f, 1.8f),
                        ).forEach { (fx, fy, r) ->
                            drawCircle(starColor, radius = r.dp.toPx(), center = Offset(size.width * fx, size.height * fy))
                        }
                    }

                    AkVisualStyle.DEEPSEEK -> {
                        // DeepSeek 冰川雾蓝 / 深海科技蓝渐变 + 极细科技点阵
                        drawRect(
                            brush = Brush.linearGradient(
                                colors = if (light) {
                                    listOf(Color(0xFFF3F7FF), Color(0xFFEDF4FF), Color(0xFFF5FAFF))
                                } else {
                                    listOf(Color(0xFF0A1430), Color(0xFF10204A), Color(0xFF0B1A3B))
                                },
                                start = Offset.Zero,
                                end = Offset(size.width, size.height),
                            ),
                        )
                        drawCircle(
                            brush = Brush.radialGradient(
                                listOf(Color(0xFF4D6BFE).copy(alpha = if (light) 0.14f else 0.30f), Color.Transparent),
                                center = Offset(size.width * 0.85f, size.height * 0.18f),
                                radius = size.width * 0.72f,
                            ),
                            radius = size.width * 0.72f,
                            center = Offset(size.width * 0.85f, size.height * 0.18f),
                        )
                        drawCircle(
                            brush = Brush.radialGradient(
                                listOf(Color(0xFF38BDF8).copy(alpha = if (light) 0.12f else 0.22f), Color.Transparent),
                                center = Offset(size.width * 0.15f, size.height * 0.72f),
                                radius = size.width * 0.68f,
                            ),
                            radius = size.width * 0.68f,
                            center = Offset(size.width * 0.15f, size.height * 0.72f),
                        )
                    }

                    AkVisualStyle.CHATGPT -> {
                        // ChatGPT 极净无干扰背景，仅在右上角留一缕极克制的翡翠微光
                        drawCircle(
                            brush = Brush.radialGradient(
                                listOf(Color(0xFF10A37F).copy(alpha = if (light) 0.08f else 0.14f), Color.Transparent),
                                center = Offset(size.width * 0.86f, size.height * 0.12f),
                                radius = size.width * 0.60f,
                            ),
                            radius = size.width * 0.60f,
                            center = Offset(size.width * 0.86f, size.height * 0.12f),
                        )
                    }

                    AkVisualStyle.CLAUDE -> {
                        // Claude 暖阳羊皮纸柔和暖光，温润人文感
                        drawCircle(
                            brush = Brush.radialGradient(
                                listOf(Color(0xFFD97757).copy(alpha = if (light) 0.11f else 0.22f), Color.Transparent),
                                center = Offset(size.width * 0.85f, size.height * 0.16f),
                                radius = size.width * 0.74f,
                            ),
                            radius = size.width * 0.74f,
                            center = Offset(size.width * 0.85f, size.height * 0.16f),
                        )
                        drawCircle(
                            brush = Brush.radialGradient(
                                listOf(Color(0xFFE9B384).copy(alpha = if (light) 0.14f else 0.16f), Color.Transparent),
                                center = Offset(size.width * 0.14f, size.height * 0.74f),
                                radius = size.width * 0.68f,
                            ),
                            radius = size.width * 0.68f,
                            center = Offset(size.width * 0.14f, size.height * 0.74f),
                        )
                    }

                    AkVisualStyle.QWEN -> {
                        // Qwen 通义电光紫蓝穹顶渐变
                        drawRect(
                            brush = Brush.linearGradient(
                                colors = if (light) {
                                    listOf(Color(0xFFF4F3FF), Color(0xFFF6F2FF), Color(0xFFF1F7FF))
                                } else {
                                    listOf(Color(0xFF141236), Color(0xFF1E1A52), Color(0xFF13204C))
                                },
                                start = Offset.Zero,
                                end = Offset(size.width, size.height),
                            ),
                        )
                        drawCircle(
                            brush = Brush.radialGradient(
                                listOf(Color(0xFF615CED).copy(alpha = if (light) 0.16f else 0.34f), Color.Transparent),
                                center = Offset(size.width * 0.84f, size.height * 0.15f),
                                radius = size.width * 0.75f,
                            ),
                            radius = size.width * 0.75f,
                            center = Offset(size.width * 0.84f, size.height * 0.15f),
                        )
                        drawCircle(
                            brush = Brush.radialGradient(
                                listOf(Color(0xFF9E6BFF).copy(alpha = if (light) 0.13f else 0.26f), Color.Transparent),
                                center = Offset(size.width * 0.16f, size.height * 0.68f),
                                radius = size.width * 0.66f,
                            ),
                            radius = size.width * 0.66f,
                            center = Offset(size.width * 0.16f, size.height * 0.68f),
                        )
                    }

                    AkVisualStyle.ARKNIGHTS -> {
                        val step = 44.dp.toPx()
                        val lineColor = Ak.gridLine
                        var x = 0f
                        while (x <= size.width) {
                            drawLine(lineColor, Offset(x, 0f), Offset(x, size.height), 1f)
                            x += step
                        }
                        var y = 0f
                        while (y <= size.height) {
                            drawLine(lineColor, Offset(0f, y), Offset(size.width, y), 1f)
                            y += step
                        }
                        val band = Path().apply {
                            moveTo(size.width * 0.72f, 0f)
                            lineTo(size.width, 0f)
                            lineTo(size.width, size.height * 0.16f)
                            close()
                        }
                        drawPath(band, Ak.accentGlow)
                    }
                }
            },
    ) {
        content()
    }
}

/** 空状态：斜线 + 一句人话 */
@Composable
fun AkEmpty(text: String, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AkSlashes(count = 4, color = Ak.LineStrong)
        Spacer(Modifier.height(10.dp))
        Text(
            text,
            color = Ak.TextDim,
            fontSize = 13.sp,
            lineHeight = 20.sp,
        )
    }
}

/** 只有描边的进度条（方舟里常见的那种细长条） */
@Composable
fun AkProgress(
    fraction: Float,
    modifier: Modifier = Modifier,
    color: Color = Ak.accent,
    trackColor: Color = Ak.Line,
) {
    val shape = if (Ak.isBrandStyle) RoundedCornerShape(4.dp) else RoundedCornerShape(0.dp)
    Box(
        modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(shape)
            .background(trackColor),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(6.dp)
                .clip(shape)
                .background(if (Ak.isBrandStyle && color == Ak.accent) Ak.accentBrush else SolidColor(color)),
        )
    }
}

/**
 * 提交后收键盘 + 清焦点。
 *
 * 真机反馈：「调整每日额度点了保存之后，光标和输入法还赖在界面上」——
 * 输入框不会自己失焦，输入法自然也不走。凡是有"提交"动作的输入框都该调这个。
 */
@Composable
fun rememberDismissKeyboard(): () -> Unit {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    return {
        focus.clearFocus()
        keyboard?.hide()
    }
}

/**
 * 选中态配色（**带动画**）。
 *
 * 自己搭的芯片（周期、日期条、花费方式、底部标签）原来是一下子换色，
 * 而 Material 的 FilterChip 是渐变过去的 —— 观感差在这。这两个函数把节奏对齐。
 */
@Composable
fun akChipBackground(selected: Boolean): Color = animateColorAsState(
    targetValue = if (selected) Ak.accent else Ak.PanelHigh,
    animationSpec = tween(durationMillis = 220),
    label = "chip-bg",
).value

@Composable
fun akChipText(selected: Boolean): Color = animateColorAsState(
    targetValue = if (selected) Ak.onAccent else Ak.Text,
    animationSpec = tween(durationMillis = 220),
    label = "chip-text",
).value