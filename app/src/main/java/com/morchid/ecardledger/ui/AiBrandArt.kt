package com.morchid.ecardledger.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.morchid.ecardledger.data.LedgerRepository
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 全局视觉美术体系：
 *  - ARKNIGHTS：默认明日方舟硬切角 + 极简网格风格；
 *  - GEMINI：Google Gemini 蓝→鸢尾紫→兰粉→玫瑰极光 + 四角星芒；
 *  - DEEPSEEK：DeepSeek 极客深海钴蓝→冰川青波浪 + 鲸尾流体；
 *  - CHATGPT：OpenAI 极简纯粹黑白灰高对比 + 翡翠薄荷绿点缀 + 六瓣几何环；
 *  - CLAUDE：Anthropic 温润羊皮纸米杏 + 暖陶土橙 + 放射人文星芒；
 *  - QWEN：通义千问电光靛紫→宝蓝棱镜穹顶 + 四面晶钻星。
 */
enum class AkVisualStyle {
    ARKNIGHTS,
    GEMINI,
    DEEPSEEK,
    CHATGPT,
    CLAUDE,
    QWEN,
    ;

    val isAiBrand: Boolean get() = this != ARKNIGHTS

    val gradientColors: List<Color>
        get() = when (this) {
            GEMINI -> listOf(
                Color(0xFF4FA8FF),
                Color(0xFF8B6EFF),
                Color(0xFFD06BFF),
                Color(0xFFFF729F),
            )
            DEEPSEEK -> listOf(
                Color(0xFF2B5BF5),
                Color(0xFF4D6BFE),
                Color(0xFF38BDF8),
            )
            CHATGPT -> listOf(
                Color(0xFF10A37F),
                Color(0xFF19C37D),
                Color(0xFF0E8A6B),
            )
            CLAUDE -> listOf(
                Color(0xFFC96442),
                Color(0xFFD97757),
                Color(0xFFE89B6C),
            )
            QWEN -> listOf(
                Color(0xFF4F5BFF),
                Color(0xFF615CED),
                Color(0xFF9E6BFF),
                Color(0xFF5AB8FF),
            )
            ARKNIGHTS -> listOf(Ak.accent, Ak.accent)
        }

    companion object {
        fun resolve(base: AkBase, accent: AkAccent): AkVisualStyle = when (accent) {
            AkAccent.GEMINI -> GEMINI
            AkAccent.DEEPSEEK -> DEEPSEEK
            AkAccent.CHATGPT -> CHATGPT
            AkAccent.CLAUDE -> CLAUDE
            AkAccent.QWEN -> QWEN
            else -> when (base) {
                AkBase.GEMINI -> GEMINI
                AkBase.CLAUDE -> CLAUDE
                AkBase.CHATGPT -> CHATGPT
                else -> ARKNIGHTS
            }
        }
    }
}

/** 一键切换的 AI 品牌美术主题套装（底色 + 主题色 + 专属矢量头图） */
enum class BrandThemePreset(
    val label: String,
    val subtitle: String,
    val style: AkVisualStyle,
    val base: AkBase,
    val accent: AkAccent,
    val heroRef: String,
) {
    GEMINI(
        label = "Gemini 星辉",
        subtitle = "极光星云 · 四角星芒",
        style = AkVisualStyle.GEMINI,
        base = AkBase.GEMINI,
        accent = AkAccent.GEMINI,
        heroRef = LedgerRepository.GEMINI_HERO_IMAGE,
    ),
    DEEPSEEK(
        label = "DeepSeek 鲸蓝",
        subtitle = "深海钴蓝 · 极客鲸浪",
        style = AkVisualStyle.DEEPSEEK,
        base = AkBase.FROST,
        accent = AkAccent.DEEPSEEK,
        heroRef = "brand:deepseek",
    ),
    CHATGPT(
        label = "ChatGPT 极简",
        subtitle = "石墨炭灰 · 翡翠极净",
        style = AkVisualStyle.CHATGPT,
        base = AkBase.CHATGPT,
        accent = AkAccent.CHATGPT,
        heroRef = "brand:chatgpt",
    ),
    CLAUDE(
        label = "Claude 暖陶",
        subtitle = "温润暖纸 · 陶土人文",
        style = AkVisualStyle.CLAUDE,
        base = AkBase.CLAUDE,
        accent = AkAccent.CLAUDE,
        heroRef = "brand:claude",
    ),
    QWEN(
        label = "Qwen 紫穹",
        subtitle = "电光紫蓝 · 棱镜光穹",
        style = AkVisualStyle.QWEN,
        base = AkBase.FROST,
        accent = AkAccent.QWEN,
        heroRef = "brand:qwen",
    ),
    ;

    companion object {
        const val BRAND_HERO_DEEPSEEK = "brand:deepseek"
        const val BRAND_HERO_CHATGPT = "brand:chatgpt"
        const val BRAND_HERO_CLAUDE = "brand:claude"
        const val BRAND_HERO_QWEN = "brand:qwen"
    }
}

fun isBrandHeroRef(ref: String): Boolean =
    ref == LedgerRepository.GEMINI_HERO_IMAGE ||
        ref == LedgerRepository.LEGACY_GEMINI_HERO_IMAGE ||
        ref.startsWith("brand:")

/**
 * 各 AI 品牌专属矢量徽记（纯 Path/Canvas 绘制，任意 DPI 锐利清晰）。
 */
@Composable
fun BrandEmblem(
    style: AkVisualStyle,
    size: Dp = 14.dp,
    modifier: Modifier = Modifier,
    brush: Brush = Brush.linearGradient(style.gradientColors),
) {
    Box(
        modifier
            .size(size)
            .drawBehind {
                val cx = this.size.width / 2f
                val cy = this.size.height / 2f
                val r = minOf(cx, cy)
                when (style) {
                    AkVisualStyle.GEMINI, AkVisualStyle.ARKNIGHTS -> {
                        // Google Gemini 四角星芒
                        val path = Path().apply {
                            moveTo(cx, cy - r)
                            quadraticTo(cx, cy, cx + r, cy)
                            quadraticTo(cx, cy, cx, cy + r)
                            quadraticTo(cx, cy, cx - r, cy)
                            quadraticTo(cx, cy, cx, cy - r)
                            close()
                        }
                        drawPath(path, brush = brush)
                    }

                    AkVisualStyle.DEEPSEEK -> {
                        // DeepSeek 鲸尾流体双翼 + 跃动水滴
                        val fluke = Path().apply {
                            moveTo(cx, cy + r * 0.85f)
                            cubicTo(cx - r * 0.15f, cy + r * 0.10f, cx - r * 0.85f, cy + r * 0.10f, cx - r * 0.92f, cy - r * 0.45f)
                            cubicTo(cx - r * 0.42f, cy - r * 0.60f, cx - r * 0.10f, cy - r * 0.25f, cx, cy - r * 0.05f)
                            cubicTo(cx + r * 0.10f, cy - r * 0.25f, cx + r * 0.42f, cy - r * 0.60f, cx + r * 0.92f, cy - r * 0.45f)
                            cubicTo(cx + r * 0.85f, cy + r * 0.10f, cx + r * 0.15f, cy + r * 0.10f, cx, cy + r * 0.85f)
                            close()
                        }
                        drawPath(fluke, brush = brush)
                        drawCircle(brush = brush, radius = r * 0.17f, center = Offset(cx, cy - r * 0.68f))
                    }

                    AkVisualStyle.CHATGPT -> {
                        // OpenAI 几何六瓣交织环（克制利落的线条旋花）
                        val stroke = Stroke(width = (r * 0.22f).coerceAtLeast(1.3f), cap = StrokeCap.Round)
                        val orbit = r * 0.44f
                        val loopR = r * 0.44f
                        repeat(6) { i ->
                            val angle = i * PI / 3.0
                            val px = cx + (cos(angle) * orbit).toFloat()
                            val py = cy + (sin(angle) * orbit).toFloat()
                            drawCircle(brush = brush, radius = loopR, center = Offset(px, py), style = stroke)
                        }
                    }

                    AkVisualStyle.CLAUDE -> {
                        // Anthropic Claude 标志性 8 射线人文星芒（✳）
                        val strokeW = (r * 0.24f).coerceAtLeast(1.6f)
                        repeat(8) { i ->
                            val angle = i * PI / 4.0
                            val len = if (i % 2 == 0) r * 0.95f else r * 0.72f
                            val ex = cx + (cos(angle) * len).toFloat()
                            val ey = cy + (sin(angle) * len).toFloat()
                            drawLine(
                                brush = brush,
                                start = Offset(cx, cy),
                                end = Offset(ex, ey),
                                strokeWidth = strokeW,
                                cap = StrokeCap.Round,
                            )
                        }
                        drawCircle(brush = brush, radius = r * 0.24f, center = Offset(cx, cy))
                    }

                    AkVisualStyle.QWEN -> {
                        // 通义千问立体六角棱钻星
                        val outer = Path().apply {
                            repeat(6) { i ->
                                val a = (i * 60.0 - 90.0) * PI / 180.0
                                val rad = if (i % 2 == 0) r * 0.98f else r * 0.78f
                                val x = cx + (cos(a) * rad).toFloat()
                                val y = cy + (sin(a) * rad).toFloat()
                                if (i == 0) moveTo(x, y) else lineTo(x, y)
                            }
                            close()
                        }
                        drawPath(outer, brush = brush)
                        val inner = Path().apply {
                            moveTo(cx, cy - r * 0.42f)
                            lineTo(cx + r * 0.36f, cy)
                            lineTo(cx, cy + r * 0.42f)
                            lineTo(cx - r * 0.36f, cy)
                            close()
                        }
                        drawPath(inner, color = Color.White.copy(alpha = 0.55f))
                    }
                }
            },
    )
}

/** 统一分发各 AI 品牌的程序化矢量头图 */
@Composable
fun BrandHeroArt(ref: String, modifier: Modifier = Modifier) {
    when (ref) {
        LedgerRepository.GEMINI_HERO_IMAGE,
        LedgerRepository.LEGACY_GEMINI_HERO_IMAGE,
        -> GeminiAuroraArt(modifier)
        BrandThemePreset.BRAND_HERO_DEEPSEEK -> DeepSeekWaveArt(modifier)
        BrandThemePreset.BRAND_HERO_CHATGPT -> ChatGptMinimalArt(modifier)
        BrandThemePreset.BRAND_HERO_CLAUDE -> ClaudeWarmArt(modifier)
        BrandThemePreset.BRAND_HERO_QWEN -> QwenPrismArt(modifier)
        else -> GeminiAuroraArt(modifier)
    }
}

/** DeepSeek 鲸蓝头图：深海钴蓝流体波浪 + 冰川青科技高光线 + 极简鲸尾光徽 */
@Composable
private fun DeepSeekWaveArt(modifier: Modifier = Modifier) {
    val isLight = Ak.base.isLight
    Box(
        modifier.drawBehind {
            val w = size.width
            val h = size.height
            drawRect(
                brush = Brush.linearGradient(
                    colors = if (isLight) {
                        listOf(Color(0xFFD6E4FF), Color(0xFFE4EEFF), Color(0xFFD8F3FF))
                    } else {
                        listOf(Color(0xFF0A173D), Color(0xFF132A6B), Color(0xFF0C254B))
                    },
                    start = Offset.Zero,
                    end = Offset(w, h),
                ),
            )
            // 科技矩阵点阵
            val dotColor = if (isLight) Color(0x284D6BFE) else Color(0x3860A5FA)
            val step = 22.dp.toPx()
            var gx = step * 0.6f
            while (gx < w) {
                var gy = step * 0.6f
                while (gy < h * 0.78f) {
                    drawCircle(dotColor, radius = 1.1.dp.toPx(), center = Offset(gx, gy))
                    gy += step
                }
                gx += step
            }
            // 深海流体鲸浪
            val wave1 = Path().apply {
                moveTo(-w * 0.05f, h * 0.68f)
                cubicTo(w * 0.25f, h * 0.16f, w * 0.62f, h * 0.88f, w * 1.05f, h * 0.28f)
                lineTo(w * 1.05f, h * 1.05f)
                lineTo(-w * 0.05f, h * 1.05f)
                close()
            }
            drawPath(
                wave1,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF2B5BF5).copy(alpha = if (isLight) 0.34f else 0.56f),
                        Color(0xFF4D6BFE).copy(alpha = if (isLight) 0.42f else 0.64f),
                        Color(0xFF38BDF8).copy(alpha = if (isLight) 0.36f else 0.50f),
                    ),
                ),
            )
            val wave2 = Path().apply {
                moveTo(-w * 0.05f, h * 0.48f)
                cubicTo(w * 0.32f, h * 0.86f, w * 0.68f, h * 0.18f, w * 1.05f, h * 0.56f)
            }
            drawPath(
                wave2,
                brush = Brush.linearGradient(
                    listOf(Color(0xFF93C5FD).copy(alpha = 0.2f), Color.White.copy(alpha = 0.75f), Color(0xFF38BDF8)),
                ),
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
            )
            // 右侧鲸尾发光水印
            val cx = w * 0.82f
            val cy = h * 0.38f
            val r = minOf(w, h) * 0.22f
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Color(0xFF4D6BFE).copy(alpha = 0.42f), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = r * 2.1f,
                ),
                radius = r * 2.1f,
                center = Offset(cx, cy),
            )
            val fluke = Path().apply {
                moveTo(cx, cy + r * 0.78f)
                cubicTo(cx - r * 0.14f, cy + r * 0.1f, cx - r * 0.82f, cy + r * 0.1f, cx - r * 0.88f, cy - r * 0.42f)
                cubicTo(cx - r * 0.4f, cy - r * 0.58f, cx - r * 0.1f, cy - r * 0.22f, cx, cy - r * 0.04f)
                cubicTo(cx + r * 0.1f, cy - r * 0.22f, cx + r * 0.4f, cy - r * 0.58f, cx + r * 0.88f, cy - r * 0.42f)
                cubicTo(cx + r * 0.82f, cy + r * 0.1f, cx + r * 0.14f, cy + r * 0.1f, cx, cy + r * 0.78f)
                close()
            }
            drawPath(
                fluke,
                brush = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.92f), Color(0xFFBAE6FD).copy(alpha = 0.85f)),
                ),
            )
        },
    )
}

/** ChatGPT 极简头图：纯粹黑白灰几何建筑同心弧 + 一抹克制翡翠薄荷绿呼吸光 + 几何旋花 */
@Composable
private fun ChatGptMinimalArt(modifier: Modifier = Modifier) {
    val isLight = Ak.base.isLight
    Box(
        modifier.drawBehind {
            val w = size.width
            val h = size.height
            drawRect(
                brush = Brush.linearGradient(
                    colors = if (isLight) {
                        listOf(Color(0xFFF3F5F4), Color(0xFFE9EEEC), Color(0xFFF6F7F7))
                    } else {
                        listOf(Color(0xFF151515), Color(0xFF1F2322), Color(0xFF181818))
                    },
                    start = Offset.Zero,
                    end = Offset(w, h),
                ),
            )
            // 一抹克制的 OpenAI 翡翠绿微光
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(
                        Color(0xFF10A37F).copy(alpha = if (isLight) 0.22f else 0.34f),
                        Color.Transparent,
                    ),
                    center = Offset(w * 0.78f, h * 0.36f),
                    radius = w * 0.42f,
                ),
                radius = w * 0.42f,
                center = Offset(w * 0.78f, h * 0.36f),
            )
            // 极简精密同心圆线
            val arcColor = if (isLight) Color(0x1F10A37F) else Color(0x28FFFFFF)
            val cx = w * 0.78f
            val cy = h * 0.38f
            listOf(0.22f, 0.36f, 0.52f, 0.70f).forEach { factor ->
                drawCircle(
                    color = arcColor,
                    radius = minOf(w, h) * factor,
                    center = Offset(cx, cy),
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
            // 右侧几何六瓣旋花主标
            val r = minOf(w, h) * 0.20f
            val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
            val rosetteBrush = Brush.linearGradient(
                if (isLight) {
                    listOf(Color(0xFF10A37F), Color(0xFF111827))
                } else {
                    listOf(Color(0xFF19C37D), Color(0xFFE5E7EB))
                },
            )
            repeat(6) { i ->
                val angle = i * PI / 3.0
                val px = cx + (cos(angle) * r * 0.45f).toFloat()
                val py = cy + (sin(angle) * r * 0.45f).toFloat()
                drawCircle(brush = rosetteBrush, radius = r * 0.45f, center = Offset(px, py), style = stroke)
            }
        },
    )
}

/** Claude 暖陶头图：温润羊皮纸米杏底 + 暖阳陶土橙柔和丝带 + 人文 8 射线星芒 */
@Composable
private fun ClaudeWarmArt(modifier: Modifier = Modifier) {
    val isLight = Ak.base.isLight
    Box(
        modifier.drawBehind {
            val w = size.width
            val h = size.height
            drawRect(
                brush = Brush.linearGradient(
                    colors = if (isLight) {
                        listOf(Color(0xFFF6EBDC), Color(0xFFF1DEC9), Color(0xFFF8EFE3))
                    } else {
                        listOf(Color(0xFF2B211B), Color(0xFF3D291F), Color(0xFF261D18))
                    },
                    start = Offset.Zero,
                    end = Offset(w, h),
                ),
            )
            // 暖阳陶土柔光晕
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(
                        Color(0xFFD97757).copy(alpha = if (isLight) 0.34f else 0.44f),
                        Color.Transparent,
                    ),
                    center = Offset(w * 0.76f, h * 0.34f),
                    radius = w * 0.48f,
                ),
                radius = w * 0.48f,
                center = Offset(w * 0.76f, h * 0.34f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(
                        Color(0xFFE9B384).copy(alpha = if (isLight) 0.32f else 0.28f),
                        Color.Transparent,
                    ),
                    center = Offset(w * 0.22f, h * 0.56f),
                    radius = w * 0.44f,
                ),
                radius = w * 0.44f,
                center = Offset(w * 0.22f, h * 0.56f),
            )
            // 柔和的书页弧线丝带
            val arc = Path().apply {
                moveTo(-w * 0.05f, h * 0.76f)
                cubicTo(w * 0.30f, h * 0.34f, w * 0.64f, h * 0.80f, w * 1.05f, h * 0.24f)
                lineTo(w * 1.05f, h * 0.44f)
                cubicTo(w * 0.64f, h * 0.96f, w * 0.30f, h * 0.54f, -w * 0.05f, h * 0.92f)
                close()
            }
            drawPath(
                arc,
                brush = Brush.linearGradient(
                    listOf(
                        Color(0xFFD97757).copy(alpha = if (isLight) 0.26f else 0.36f),
                        Color(0xFFE8A47C).copy(alpha = if (isLight) 0.30f else 0.40f),
                        Color(0xFFC96442).copy(alpha = if (isLight) 0.22f else 0.32f),
                    ),
                ),
            )
            // Anthropic 标志性 8 射线暖陶星芒
            val cx = w * 0.78f
            val cy = h * 0.38f
            val r = minOf(w, h) * 0.22f
            val rayBrush = Brush.linearGradient(
                listOf(Color(0xFFD97757), Color(0xFFF3A678)),
            )
            repeat(8) { i ->
                val angle = i * PI / 4.0
                val len = if (i % 2 == 0) r else r * 0.72f
                drawLine(
                    brush = rayBrush,
                    start = Offset(cx, cy),
                    end = Offset(cx + (cos(angle) * len).toFloat(), cy + (sin(angle) * len).toFloat()),
                    strokeWidth = 3.2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
            drawCircle(brush = rayBrush, radius = r * 0.22f, center = Offset(cx, cy))
        },
    )
}

/** Qwen 通义紫穹头图：电光靛紫→宝蓝棱镜光穹 + 折射光束 + 立体晶钻星 */
@Composable
private fun QwenPrismArt(modifier: Modifier = Modifier) {
    val isLight = Ak.base.isLight
    Box(
        modifier.drawBehind {
            val w = size.width
            val h = size.height
            drawRect(
                brush = Brush.linearGradient(
                    colors = if (isLight) {
                        listOf(Color(0xFFE0DEFF), Color(0xFFE9E2FF), Color(0xFFD9ECFF))
                    } else {
                        listOf(Color(0xFF15133A), Color(0xFF251E66), Color(0xFF14245C))
                    },
                    start = Offset.Zero,
                    end = Offset(w, h),
                ),
            )
            // 紫蓝棱镜光束
            val beam1 = Path().apply {
                moveTo(w * 0.12f, 0f)
                lineTo(w * 0.46f, 0f)
                lineTo(w * 0.28f, h)
                lineTo(-w * 0.06f, h)
                close()
            }
            drawPath(
                beam1,
                brush = Brush.verticalGradient(
                    listOf(
                        Color(0xFF615CED).copy(alpha = if (isLight) 0.28f else 0.44f),
                        Color.Transparent,
                    ),
                ),
            )
            val beam2 = Path().apply {
                moveTo(w * 0.58f, 0f)
                lineTo(w * 0.96f, 0f)
                lineTo(w * 0.74f, h)
                lineTo(w * 0.36f, h)
                close()
            }
            drawPath(
                beam2,
                brush = Brush.verticalGradient(
                    listOf(
                        Color(0xFF9E6BFF).copy(alpha = if (isLight) 0.26f else 0.42f),
                        Color(0xFF5AB8FF).copy(alpha = if (isLight) 0.18f else 0.26f),
                        Color.Transparent,
                    ),
                ),
            )
            // 穹顶光弧
            val dome = Path().apply {
                moveTo(-w * 0.05f, h * 0.85f)
                quadraticTo(w * 0.50f, h * 0.05f, w * 1.05f, h * 0.82f)
            }
            drawPath(
                dome,
                brush = Brush.linearGradient(
                    listOf(Color(0xFF5AB8FF), Color(0xFF615CED), Color(0xFFB388FF)),
                ),
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
            )
            // 右侧晶钻棱星
            val cx = w * 0.80f
            val cy = h * 0.36f
            val r = minOf(w, h) * 0.20f
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Color(0xFF8A63FF).copy(alpha = 0.48f), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = r * 2.2f,
                ),
                radius = r * 2.2f,
                center = Offset(cx, cy),
            )
            val hex = Path().apply {
                repeat(6) { i ->
                    val a = (i * 60.0 - 90.0) * PI / 180.0
                    val rad = if (i % 2 == 0) r else r * 0.74f
                    val x = cx + (cos(a) * rad).toFloat()
                    val y = cy + (sin(a) * rad).toFloat()
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
            }
            drawPath(
                hex,
                brush = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.94f), Color(0xFFC4B5FD), Color(0xFF7DD3FC)),
                ),
            )
        },
    )
}
