package com.morchid.ecardledger.ui

import androidx.compose.runtime.*
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.unit.Dp
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.core.content.res.ResourcesCompat
import com.morchid.ecardledger.R
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

data class BarDatum(
    val label: String,
    val value: Float,
    val detailLabel: String = label,
    val count: Int = 0,
)

data class DualBarDatum(
    val label: String,
    val income: Float,
    val expense: Float,
    val periodKey: String = label,
)

data class Slice(val label: String, val value: Float, val color: Color)

data class LinePoint(
    val label: String,
    val value: Float,
    val detailLabel: String = label,
)

/** 为坐标轴选一个整洁的人类可读上限（如 17.5 -> 20，135 -> 150，1240 -> 1500） */
internal fun niceAxisMax(rawMax: Float): Float {
    if (!rawMax.isFinite() || rawMax <= 0f) return 10f
    val exp = floor(log10(rawMax.toDouble())).toInt()
    val base = 10.0.pow(exp).toFloat().coerceAtLeast(1e-4f)
    val norm = rawMax / base
    val niceSteps = floatArrayOf(1f, 1.2f, 1.5f, 2f, 2.5f, 3f, 4f, 5f, 6f, 8f, 10f)
    val step = niceSteps.firstOrNull { it >= norm - 1e-4f } ?: 10f
    return step * base
}

/** 紧凑金额格式化：用于图表坐标轴与柱顶数字，避免重叠溢出 */
internal fun formatCompactYuan(yuan: Float): String {
    if (!yuan.isFinite()) return "0"
    val sign = if (yuan < -0.004f) AK_MINUS else ""
    val v = abs(yuan)
    val body = when {
        v < 0.005f -> "0"
        v >= 10_000f -> trimTrailingZeros(String.format(Locale.CHINA, "%.1f", v / 10_000f)) + "w"
        v >= 1_000f -> trimTrailingZeros(String.format(Locale.CHINA, "%.1f", v / 1_000f)) + "k"
        v >= 100f -> String.format(Locale.CHINA, "%.0f", v)
        v >= 10f -> trimTrailingZeros(String.format(Locale.CHINA, "%.1f", v))
        else -> trimTrailingZeros(String.format(Locale.CHINA, "%.2f", v))
    }
    return if (body == "0") "0" else "$sign$body"
}

private fun trimTrailingZeros(s: String): String =
    if (s.contains('.')) s.trimEnd('0').trimEnd('.') else s

internal fun formatAxisTick(yuan: Float): String = "¥" + formatCompactYuan(yuan)

@Composable
private fun rememberAkNumChartTypeface(bold: Boolean = false): Typeface? {
    val context = LocalContext.current
    val resId = if (bold) R.font.ak_num_sans_semibold else R.font.ak_num_sans_medium
    return remember(context, resId) {
        runCatching { ResourcesCompat.getFont(context, resId) }.getOrNull()
    }
}

/** 双柱选中态标签防重叠排版结果（两个水平胶囊的中心 X 与文字基线 Y） */
internal data class DualCalloutLayout(
    val leftCenterX: Float,
    val leftTextY: Float,
    val rightCenterX: Float,
    val rightTextY: Float,
)

/**
 * 计算收支双柱选中时的两个胶囊位置：
 * - 优先左右并排且保证两框之间保留 >= [minGap] 净空，整体限幅在 [plotLeft, plotRight] 内绝不溢出；
 * - 两柱高度接近时（基线差 < 胶囊高 + minGap/2）自动拉平到同一条水平基线，避免微弱阶梯错位；
 * - 极端窄屏连总宽都放不下时退化为上下错层，数学上杜绝双框相交重叠。
 */
internal fun layoutDualCalloutPair(
    rawLeftX: Float,
    rawRightX: Float,
    leftPillW: Float,
    rightPillW: Float,
    rawLeftY: Float,
    rawRightY: Float,
    pillH: Float,
    minGap: Float,
    plotLeft: Float,
    plotRight: Float,
    minTextY: Float,
): DualCalloutLayout {
    val plotWidth = (plotRight - plotLeft).coerceAtLeast(1f)
    val totalNeed = leftPillW + minGap + rightPillW
    if (totalNeed > plotWidth) {
        val leftCx = rawLeftX.coerceIn(plotLeft + leftPillW / 2f, (plotRight - leftPillW / 2f).coerceAtLeast(plotLeft + leftPillW / 2f))
        val rightCx = rawRightX.coerceIn(plotLeft + rightPillW / 2f, (plotRight - rightPillW / 2f).coerceAtLeast(plotLeft + rightPillW / 2f))
        val topY = minOf(rawLeftY, rawRightY).coerceAtLeast(minTextY)
        val lowerY = maxOf(rawLeftY, rawRightY).coerceAtLeast(topY + pillH + minGap / 2f)
        return if (rawLeftY <= rawRightY) {
            DualCalloutLayout(leftCx, topY, rightCx, lowerY)
        } else {
            DualCalloutLayout(leftCx, lowerY, rightCx, topY)
        }
    }

    val midX = (rawLeftX + rawRightX) / 2f
    var leftEdge = minOf(rawLeftX - leftPillW / 2f, midX - minGap / 2f - leftPillW)
    var rightEdge = maxOf(rawRightX - rightPillW / 2f, midX + minGap / 2f)
    if (leftEdge < plotLeft) {
        val shift = plotLeft - leftEdge
        leftEdge += shift
        rightEdge += shift
    }
    if (rightEdge + rightPillW > plotRight) {
        val shift = (rightEdge + rightPillW) - plotRight
        rightEdge -= shift
        leftEdge -= shift
    }
    leftEdge = leftEdge.coerceAtLeast(plotLeft)
    if (rightEdge < leftEdge + leftPillW + minGap) {
        rightEdge = leftEdge + leftPillW + minGap
    }

    val alignSameRow = abs(rawLeftY - rawRightY) < pillH + minGap / 2f
    val leftY = (if (alignSameRow) minOf(rawLeftY, rawRightY) else rawLeftY).coerceAtLeast(minTextY)
    val rightY = (if (alignSameRow) minOf(rawLeftY, rawRightY) else rawRightY).coerceAtLeast(minTextY)
    return DualCalloutLayout(
        leftCenterX = leftEdge + leftPillW / 2f,
        leftTextY = leftY,
        rightCenterX = rightEdge + rightPillW / 2f,
        rightTextY = rightY,
    )
}

/** 收支对比双柱图（带 Y 轴刻度、柱顶数值、点选高亮） */
@Composable
private fun tickInset(min: Float, range: Float, label: (Float) -> String = ::formatAxisTick) = with(LocalDensity.current) {
    val numTypeface = rememberAkNumChartTypeface(bold = false)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = AkType.micro.fontSize.toPx()
        fontFeatureSettings = AkNumFeature
        if (numTypeface != null) typeface = numTypeface
    }
    val width = listOf(min, min + range / 2, min + range)
        .maxOf { paint.measureText(label(it)) }
    width.toDp() + 8.dp
}

private fun labelCenter(x: Float, width: Float, left: Float, right: Float): Float? {
    if (width > right - left) return null
    return x.coerceIn(left + width / 2, right - width / 2)
}

// Reserve the selected tick and endpoints first. Other ticks use the remaining space.
private fun DrawScope.drawDates(
    paint: Paint, count: Int, selected: Int?, left: Float, right: Float,
    center: (Int) -> Float, label: (Int) -> String,
) {
    val occupied = mutableListOf<ClosedFloatingPointRange<Float>>()
    val gap = 6.dp.toPx()
    val priority = buildSet {
        if (selected != null && selected in 0 until count) add(selected)
        add(0)
        add(count - 1)
        val intervals = minOf(5, count - 1)
        for (i in 1 until intervals) add((count - 1) * i / intervals)
    }
    for (index in priority) {
        paint.isFakeBoldText = selected == index
        val text = label(index)
        val width = paint.measureText(text)
        val x = labelCenter(center(index), width, left, right) ?: continue
        val start = x - width / 2
        val end = start + width
        if (occupied.any { start < it.endInclusive + gap && end + gap > it.start }) continue
        occupied.add(start..end)
        drawContext.canvas.nativeCanvas.drawText(text, x, size.height - paint.descent() - 2.dp.toPx(), paint)
    }
}

@Composable
fun DualBarChart(
    data: List<DualBarDatum>,
    modifier: Modifier = Modifier,
    incomeColor: Color = Ak.Income,
    expenseColor: Color = Ak.Expense,
    selectedIndex: Int? = null,
    onSelect: ((Int) -> Unit)? = null,
) {
    if (data.isEmpty()) {
        EmptyChartHint(modifier)
        return
    }
    val rawMax = data.maxOf { maxOf(it.income, it.expense) }
    val axisMax = niceAxisMax(rawMax)
    val gridColor = Ak.Line
    val axisTextColor = Ak.TextDim.toArgb()
    val highlightBg = Ak.accent.copy(alpha = 0.11f)
    val calloutBg = Ak.PanelSolid.copy(alpha = 0.94f)
    val incomeTextColor = incomeColor.toArgb()
    val expenseTextColor = expenseColor.toArgb()

    val leftPadDp = tickInset(0f, axisMax)
    val rightPadDp = 6.dp
    val growth = chartGrowth(data)
    val numAxisTypeface = rememberAkNumChartTypeface(bold = false)
    val numValTypeface = rememberAkNumChartTypeface(bold = true)
    val tapModifier = modifier.chartInput(data.size, leftPadDp, rightPadDp, false, onSelect)

    Canvas(tapModifier) {
        val leftPad = leftPadDp.toPx()
        val rightPad = rightPadDp.toPx()
        val metrics = Paint().apply {
            textSize = AkType.micro.fontSize.toPx()
            if (numAxisTypeface != null) typeface = numAxisTypeface
        }.fontMetrics
        val lineHeight = metrics.descent - metrics.ascent
        val topPad = lineHeight + 9.dp.toPx()
        val bottomPad = lineHeight * 1.5f + 6.dp.toPx()
        val plotW = (size.width - leftPad - rightPad).coerceAtLeast(1f)
        val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
        val baseY = topPad + plotH

        val axisPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = AkType.micro.fontSize.toPx()
            color = axisTextColor
            textAlign = android.graphics.Paint.Align.RIGHT
            fontFeatureSettings = AkNumFeature
            if (numAxisTypeface != null) typeface = numAxisTypeface
        }
        val xPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = AkType.micro.fontSize.toPx()
            color = axisTextColor
            textAlign = android.graphics.Paint.Align.CENTER
            fontFeatureSettings = AkNumFeature
            if (numAxisTypeface != null) typeface = numAxisTypeface
        }
        val valPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = AkType.micro.fontSize.toPx()
            textAlign = android.graphics.Paint.Align.CENTER
            fontFeatureSettings = AkNumFeature
            if (numValTypeface != null) typeface = numValTypeface else isFakeBoldText = true
        }

        // Y 轴 3 条参考线与刻度（0 / 中值 / 顶值）
        val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
        val ticks = if (plotH >= 2.4f * lineHeight) listOf(0f, 0.5f, 1f) else listOf(0f, 1f)
        ticks.forEach { frac ->
            val y = baseY - plotH * frac
            drawLine(
                color = gridColor,
                start = Offset(leftPad, y),
                end = Offset(size.width - rightPad, y),
                strokeWidth = if (frac == 0f) 1.2f else 1f,
                pathEffect = if (frac == 0f) null else dash,
            )
            drawContext.canvas.nativeCanvas.drawText(
                formatAxisTick(axisMax * frac),
                leftPad - 5.dp.toPx(),
                y - (metrics.ascent + metrics.descent) / 2,
                axisPaint,
            )
        }

        val slot = plotW / data.size
        val pairWidth = (slot * 0.72f).coerceAtLeast(4f)
        val gap = (pairWidth * 0.12f).coerceAtLeast(1.5f)
        val barWidth = ((pairWidth - gap) / 2f).coerceAtLeast(2f)
        val fallbackHighlight = data.indices.maxByOrNull { maxOf(data[it].income, data[it].expense) }
        val allFitUnselected = selectedIndex == null && data.size <= 6 && data.all { d ->
            val incW = if (d.income > 0f) valPaint.measureText(formatCompactYuan(d.income)) else 0f
            val expW = if (d.expense > 0f) valPaint.measureText(formatCompactYuan(d.expense)) else 0f
            if (d.income > 0f && d.expense > 0f) {
                incW + expW + 4.dp.toPx() <= slot * 0.94f
            } else {
                maxOf(incW, expW) + 2.dp.toPx() <= slot * 0.94f
            }
        }

        data.forEachIndexed { index, datum ->
            val slotLeft = leftPad + index * slot
            val groupLeft = slotLeft + (slot - pairWidth) / 2f
            val isSelected = selectedIndex == index

            if (isSelected) {
                guide(slotLeft + slot / 2, topPad, baseY)
                drawRect(
                    color = highlightBg,
                    topLeft = Offset(slotLeft + 1f, topPad),
                    size = Size((slot - 2f).coerceAtLeast(1f), plotH),
                )
            }

            val alpha = if (selectedIndex == null || isSelected) 1f else 0.48f
            val incH = if (datum.income > 0f) {
                (plotH * (datum.income / axisMax)).coerceAtLeast(2.5f) * growth
            } else {
                0f
            }
            val expH = if (datum.expense > 0f) {
                (plotH * (datum.expense / axisMax)).coerceAtLeast(2.5f) * growth
            } else {
                0f
            }

            if (incH > 0f) {
                roundedBar(
                    color = incomeColor.copy(alpha = alpha),
                    topLeft = Offset(groupLeft, baseY - incH),
                    size = Size(barWidth, incH),
                )
            }
            if (expH > 0f) {
                roundedBar(
                    color = expenseColor.copy(alpha = alpha),
                    topLeft = Offset(groupLeft + barWidth + gap, baseY - expH),
                    size = Size(barWidth, expH),
                )
            }

            // 选中某月时仅标注该月（彻底消除未选中月份的孤立残留数字如 2k）；
            // 未选中时仅在全月全部放得下时全标，否则只标注峰值月。
            val shouldAnnotate = when {
                selectedIndex != null -> isSelected
                allFitUnselected -> true
                else -> index == fallbackHighlight
            }
            if (shouldAnnotate) {
                val plotRight = size.width - rightPad
                val hPad = 4.dp.toPx()
                val vPad = 1.5.dp.toPx()
                val minGap = 4.dp.toPx()
                val pillH = (valPaint.descent() - valPaint.ascent()) + vPad * 2f
                val minTextY = -valPaint.ascent() + vPad + 1.dp.toPx()
                fun drawPillText(text: String, tw: Float, cx: Float, textY: Float, ink: Int, pillColor: Color, withPill: Boolean) {
                    if (withPill) {
                        val pillTop = textY + valPaint.ascent() - vPad
                        drawRoundRect(
                            color = calloutBg,
                            topLeft = Offset(cx - tw / 2f - hPad, pillTop),
                            size = Size(tw + hPad * 2f, pillH),
                            cornerRadius = CornerRadius(4.dp.toPx()),
                        )
                        drawRoundRect(
                            color = pillColor.copy(alpha = 0.35f),
                            topLeft = Offset(cx - tw / 2f - hPad, pillTop),
                            size = Size(tw + hPad * 2f, pillH),
                            cornerRadius = CornerRadius(4.dp.toPx()),
                            style = Stroke(width = 0.75.dp.toPx()),
                        )
                    }
                    valPaint.color = ink
                    drawContext.canvas.nativeCanvas.drawText(text, cx, textY, valPaint)
                }

                val hasInc = datum.income > 0f
                val hasExp = datum.expense > 0f
                val rawIncX = groupLeft + barWidth / 2f
                val rawExpX = groupLeft + barWidth * 1.5f + gap
                val rawIncY = (baseY - incH - valPaint.descent() - 4.dp.toPx()).coerceAtLeast(minTextY)
                val rawExpY = (baseY - expH - valPaint.descent() - 4.dp.toPx()).coerceAtLeast(minTextY)

                if (hasInc && hasExp) {
                    val incText = formatCompactYuan(datum.income)
                    val expText = formatCompactYuan(datum.expense)
                    val incTw = valPaint.measureText(incText)
                    val expTw = valPaint.measureText(expText)
                    val pad = if (isSelected) hPad * 2f else 0f
                    val layout = layoutDualCalloutPair(
                        rawLeftX = rawIncX,
                        rawRightX = rawExpX,
                        leftPillW = incTw + pad,
                        rightPillW = expTw + pad,
                        rawLeftY = rawIncY,
                        rawRightY = rawExpY,
                        pillH = pillH,
                        minGap = minGap,
                        plotLeft = leftPad,
                        plotRight = plotRight,
                        minTextY = minTextY,
                    )
                    drawPillText(incText, incTw, layout.leftCenterX, layout.leftTextY, incomeTextColor, incomeColor, isSelected)
                    drawPillText(expText, expTw, layout.rightCenterX, layout.rightTextY, expenseTextColor, expenseColor, isSelected)
                } else if (hasInc) {
                    val incText = formatCompactYuan(datum.income)
                    val incTw = valPaint.measureText(incText)
                    val boxW = incTw + if (isSelected) hPad * 2f else 0f
                    val cx = labelCenter(rawIncX, boxW, leftPad, plotRight)
                    if (cx != null) drawPillText(incText, incTw, cx, rawIncY, incomeTextColor, incomeColor, isSelected)
                } else if (hasExp) {
                    val expText = formatCompactYuan(datum.expense)
                    val expTw = valPaint.measureText(expText)
                    val boxW = expTw + if (isSelected) hPad * 2f else 0f
                    val cx = labelCenter(rawExpX, boxW, leftPad, plotRight)
                    if (cx != null) drawPillText(expText, expTw, cx, rawExpY, expenseTextColor, expenseColor, isSelected)
                }
            }
        }
        drawDates(xPaint, data.size, selectedIndex, leftPad, size.width - rightPad,
            { leftPad + (it + 0.5f) * slot }, { data[it].label })
    }
}

/** 柱状图（每日/各月支出，带 Y 轴刻度、峰值与选中柱顶标数、点选查看明细） */
@Composable
fun BarChart(
    data: List<BarDatum>,
    modifier: Modifier = Modifier,
    barColor: Color = MaterialTheme.colorScheme.primary,
    selectedIndex: Int? = null,
    onSelect: ((Int) -> Unit)? = null,
) {
    if (data.isEmpty()) {
        EmptyChartHint(modifier)
        return
    }
    val rawMax = data.maxOf { it.value }
    val axisMax = niceAxisMax(rawMax)
    val gridColor = Ak.Line
    val axisTextColor = Ak.TextDim.toArgb()
    val strongTextColor = Ak.Text.toArgb()
    val highlightBg = barColor.copy(alpha = 0.14f)

    val leftPadDp = tickInset(0f, axisMax)
    val rightPadDp = 6.dp
    val growth = chartGrowth(data)
    val numAxisTypeface = rememberAkNumChartTypeface(bold = false)
    val numValTypeface = rememberAkNumChartTypeface(bold = true)
    val tapModifier = modifier.chartInput(data.size, leftPadDp, rightPadDp, false, onSelect)

    Canvas(tapModifier) {
        val leftPad = leftPadDp.toPx()
        val rightPad = rightPadDp.toPx()
        val metrics = Paint().apply {
            textSize = AkType.micro.fontSize.toPx()
            if (numAxisTypeface != null) typeface = numAxisTypeface
        }.fontMetrics
        val lineHeight = metrics.descent - metrics.ascent
        val topPad = lineHeight + 9.dp.toPx()
        val bottomPad = lineHeight * 1.5f + 6.dp.toPx()
        val plotW = (size.width - leftPad - rightPad).coerceAtLeast(1f)
        val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
        val baseY = topPad + plotH

        val axisPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = AkType.micro.fontSize.toPx()
            color = axisTextColor
            textAlign = android.graphics.Paint.Align.RIGHT
            fontFeatureSettings = AkNumFeature
            if (numAxisTypeface != null) typeface = numAxisTypeface
        }
        val xPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = AkType.micro.fontSize.toPx()
            color = axisTextColor
            textAlign = android.graphics.Paint.Align.CENTER
            fontFeatureSettings = AkNumFeature
            if (numAxisTypeface != null) typeface = numAxisTypeface
        }
        val valPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = AkType.micro.fontSize.toPx()
            color = strongTextColor
            textAlign = android.graphics.Paint.Align.CENTER
            fontFeatureSettings = AkNumFeature
            if (numValTypeface != null) typeface = numValTypeface else isFakeBoldText = true
        }

        val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
        val ticks = if (plotH >= 2.4f * lineHeight) listOf(0f, 0.5f, 1f) else listOf(0f, 1f)
        ticks.forEach { frac ->
            val y = baseY - plotH * frac
            drawLine(
                color = gridColor,
                start = Offset(leftPad, y),
                end = Offset(size.width - rightPad, y),
                strokeWidth = if (frac == 0f) 1.2f else 1f,
                pathEffect = if (frac == 0f) null else dash,
            )
            drawContext.canvas.nativeCanvas.drawText(
                formatAxisTick(axisMax * frac),
                leftPad - 5.dp.toPx(),
                y - (metrics.ascent + metrics.descent) / 2,
                axisPaint,
            )
        }

        val slot = plotW / data.size
        val barWidth = (slot * 0.64f).coerceAtLeast(2.5f)
        val peakIndex = data.indices.maxByOrNull { data[it].value }?.takeIf { data[it].value > 0f }
        val showAllValues = data.size <= 12 && data.all {
            valPaint.measureText(formatCompactYuan(it.value)) + 4.dp.toPx() <= slot
        }

        data.forEachIndexed { index, datum ->
            val slotLeft = leftPad + index * slot
            val left = slotLeft + (slot - barWidth) / 2f
            val isSelected = selectedIndex == index

            if (isSelected) {
                guide(slotLeft + slot / 2, topPad, baseY)
                drawRect(
                    color = highlightBg,
                    topLeft = Offset(slotLeft, topPad),
                    size = Size(slot, plotH),
                )
            }

            val ratio = (datum.value / axisMax).coerceIn(0f, 1f)
            val barHeight = if (datum.value > 0f) (plotH * ratio).coerceAtLeast(2.5f) * growth else 0f
            val alpha = if (selectedIndex == null || isSelected) 1f else 0.42f
            if (barHeight > 0f) {
                roundedBar(
                    color = barColor.copy(alpha = alpha),
                    topLeft = Offset(left, baseY - barHeight),
                    size = Size(barWidth, barHeight),
                )
            }

            val shouldLabel = when {
                isSelected -> true
                showAllValues -> datum.value > 0f
                selectedIndex == null -> index == peakIndex
                else -> false
            }
            if (shouldLabel) {
                val text = formatCompactYuan(datum.value)
                val cx = labelCenter(left + barWidth / 2, valPaint.measureText(text), leftPad, size.width - rightPad)
                val cy = baseY - barHeight - valPaint.descent() - 3.dp.toPx()
                valPaint.color = if (isSelected || index == peakIndex) strongTextColor else axisTextColor
                if (cx != null) drawContext.canvas.nativeCanvas.drawText(text, cx, cy, valPaint)
            }
        }
        drawDates(xPaint, data.size, selectedIndex, leftPad, size.width - rightPad,
            { leftPad + (it + 0.5f) * slot }, { data[it].label })
    }
}

/** 分类占比环形图 */
@Composable
fun DonutChart(
    slices: List<Slice>,
    modifier: Modifier = Modifier,
    selectedIndex: Int? = null,
    onSelect: ((Int) -> Unit)? = null,
) {
    val total = slices.sumOf { it.value.toDouble() }.toFloat()
    if (slices.isEmpty() || total <= 0f) {
        EmptyChartHint(modifier)
        return
    }
    val growth = chartGrowth(slices)
    val select by rememberUpdatedState(onSelect)
    Canvas(modifier.pointerInput(slices) {
        detectTapGestures { pos ->
            val delta = pos - Offset(size.width / 2f, size.height / 2f)
            val radius = minOf(size.width, size.height) / 2f
            if (delta.getDistance() !in (radius - 30.dp.toPx())..radius) return@detectTapGestures
            val degrees = (Math.toDegrees(kotlin.math.atan2(delta.y, delta.x).toDouble()) + 450.0) % 360.0
            var end = 0.0
            slices.forEachIndexed { index, slice ->
                end += 360.0 * slice.value / total
                if (degrees < end) {
                    select?.invoke(index)
                    return@detectTapGestures
                }
            }
        }
    }) {
        val stroke = 22.dp.toPx()
        var start = -90f
        slices.forEachIndexed { index, slice ->
            val sweep = 360f * slice.value / total
            val gap = if (slices.size == 1) 0f else minOf(2f, sweep * 0.2f)
            val radius = size.minDimension / 2 - stroke / 2 - if (selectedIndex == index) 0f else 4.dp.toPx()
            val shown = (360f * growth - (start + 90f)).coerceIn(0f, sweep)
            if (shown > gap) drawArc(slice.color, start + gap / 2, shown - gap, false,
                topLeft = center - Offset(radius, radius), size = Size(radius * 2, radius * 2),
                style = Stroke(width = stroke))
            start += sweep
        }
    }
}

/** 带坐标轴、日期标签、面积填充、节点圆点与点选准星的余额趋势折线图 */
@Composable
fun BalanceLineChart(
    points: List<LinePoint>,
    modifier: Modifier = Modifier,
    lineColor: Color = Ak.accent,
    selectedIndex: Int? = null,
    onSelect: ((Int) -> Unit)? = null,
) {
    if (points.size < 2) {
        EmptyChartHint(modifier)
        return
    }
    val rawMin = points.minOf { it.value }
    val rawMax = points.maxOf { it.value }
    val (yMin, yMax) = if (rawMax - rawMin < 0.01f) {
        val pad = (abs(rawMax) * 0.1f).coerceAtLeast(10f)
        val lo = if (rawMin >= 0f) (rawMin - pad).coerceAtLeast(0f) else rawMin - pad
        lo to (rawMax + pad)
    } else {
        val pad = (rawMax - rawMin) * 0.14f
        val lo = if (rawMin >= 0f) (rawMin - pad).coerceAtLeast(0f) else rawMin - pad
        lo to (rawMax + pad)
    }
    val yRange = (yMax - yMin).coerceAtLeast(0.01f)

    val gridColor = Ak.Line
    val axisTextColor = Ak.TextDim.toArgb()
    val strongTextColor = Ak.Text.toArgb()
    val fillColor = lineColor.copy(alpha = 0.14f)
    val guideColor = lineColor.copy(alpha = 0.55f)
    val dotCenterColor = Ak.PanelSolid

    fun lineTick(value: Float) = if (yRange < kotlin.math.abs(value) * .2f)
        "¥" + String.format(java.util.Locale.CHINA, "%.2f", value) else formatAxisTick(value)
    val leftPadDp = tickInset(yMin, yRange, ::lineTick)
    val rightPadDp = 12.dp
    val growth = chartGrowth(points)
    val numAxisTypeface = rememberAkNumChartTypeface(bold = false)
    val numValTypeface = rememberAkNumChartTypeface(bold = true)
    val tapModifier = modifier.chartInput(points.size, leftPadDp, rightPadDp, true, onSelect)

    Canvas(tapModifier) {
        val leftPad = leftPadDp.toPx()
        val rightPad = rightPadDp.toPx()
        val metrics = Paint().apply {
            textSize = AkType.micro.fontSize.toPx()
            if (numAxisTypeface != null) typeface = numAxisTypeface
        }.fontMetrics
        val lineHeight = metrics.descent - metrics.ascent
        val topPad = lineHeight + 9.dp.toPx()
        val bottomPad = lineHeight * 1.5f + 6.dp.toPx()
        val plotW = (size.width - leftPad - rightPad).coerceAtLeast(1f)
        val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
        val baseY = topPad + plotH

        val axisPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = AkType.micro.fontSize.toPx()
            color = axisTextColor
            textAlign = android.graphics.Paint.Align.RIGHT
            fontFeatureSettings = AkNumFeature
            if (numAxisTypeface != null) typeface = numAxisTypeface
        }
        val xPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = AkType.micro.fontSize.toPx()
            color = axisTextColor
            textAlign = android.graphics.Paint.Align.CENTER
            fontFeatureSettings = AkNumFeature
            if (numAxisTypeface != null) typeface = numAxisTypeface
        }
        val tagPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = AkType.micro.fontSize.toPx()
            color = strongTextColor
            textAlign = android.graphics.Paint.Align.CENTER
            fontFeatureSettings = AkNumFeature
            if (numValTypeface != null) typeface = numValTypeface else isFakeBoldText = true
        }

        // Y 轴 3 条参考线与刻度
        val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
        val ticks = if (plotH >= 2.4f * lineHeight) listOf(0f, 0.5f, 1f) else listOf(0f, 1f)
        ticks.forEach { frac ->
            val y = baseY - plotH * frac
            drawLine(
                color = gridColor,
                start = Offset(leftPad, y),
                end = Offset(size.width - rightPad, y),
                strokeWidth = if (frac == 0f) 1.2f else 1f,
                pathEffect = if (frac == 0f) null else dash,
            )
            val tickVal = yMin + yRange * frac
            drawContext.canvas.nativeCanvas.drawText(
                lineTick(tickVal),
                leftPad - 5.dp.toPx(),
                y - (metrics.ascent + metrics.descent) / 2,
                axisPaint,
            )
        }

        val coords = points.mapIndexed { index, pt ->
            val x = leftPad + plotW * index / (points.size - 1).toFloat()
            val y = topPad + plotH * (1f - (pt.value - yMin) / yRange)
            Offset(x, y)
        }

        clipRect(right = leftPad + (plotW + rightPad) * growth) {
        val areaPath = Path().apply {
            moveTo(coords.first().x, baseY)
            coords.forEach { lineTo(it.x, it.y) }
            lineTo(coords.last().x, baseY)
            close()
        }
        drawPath(areaPath, brush = Brush.verticalGradient(listOf(fillColor, Color.Transparent), topPad, baseY))

        // 主折线
        val linePath = Path().apply {
            coords.forEachIndexed { idx, pt ->
                if (idx == 0) moveTo(pt.x, pt.y) else lineTo(pt.x, pt.y)
            }
        }
        drawPath(linePath, color = lineColor, style = Stroke(width = 2.2.dp.toPx()))

        // 节点小圆点
        val activeIdx = (selectedIndex ?: points.lastIndex).coerceIn(0, points.lastIndex)
        val dotStep = if (points.size <= 16) 1 else (points.size / 12).coerceAtLeast(1)
        coords.forEachIndexed { idx, pt ->
            if (idx % dotStep == 0 || idx == points.lastIndex || idx == activeIdx) {
                drawCircle(color = lineColor, radius = 2.8.dp.toPx(), center = pt)
                drawCircle(color = dotCenterColor, radius = 1.3.dp.toPx(), center = pt)
            }
        }

        // 选中点的竖向准星 + 高亮圆点 + 上方精确数值
        val selCoord = coords[activeIdx]
        val selPt = points[activeIdx]
        drawLine(
            color = guideColor,
            start = Offset(selCoord.x, topPad),
            end = Offset(selCoord.x, baseY),
            strokeWidth = 1.2f,
            pathEffect = dash,
        )
        drawCircle(color = lineColor.copy(alpha = 0.25f), radius = 6.5.dp.toPx(), center = selCoord)
        drawCircle(color = lineColor, radius = 4.dp.toPx(), center = selCoord)
        drawCircle(color = dotCenterColor, radius = 1.8.dp.toPx(), center = selCoord)

        val tag = lineTick(selPt.value)
        val tagW = tagPaint.measureText(tag)
        val tagH = tagPaint.descent() - tagPaint.ascent()
        val hPad = 5.dp.toPx()
        val vPad = 2.dp.toPx()
        val pillW = tagW + hPad * 2f
        val pillH = tagH + vPad * 2f
        val pillCenterX = labelCenter(selCoord.x, pillW, leftPad, size.width - rightPad)
        if (pillCenterX != null) {
            val aboveTop = selCoord.y - 9.dp.toPx() - pillH
            val belowTop = selCoord.y + 9.dp.toPx()
            val pillTop = if (aboveTop >= 1.dp.toPx()) {
                aboveTop
            } else if (belowTop + pillH <= baseY - 2.dp.toPx()) {
                belowTop
            } else {
                1.dp.toPx()
            }
            val pillLeft = pillCenterX - pillW / 2f
            drawRoundRect(
                color = dotCenterColor.copy(alpha = 0.94f),
                topLeft = Offset(pillLeft, pillTop),
                size = Size(pillW, pillH),
                cornerRadius = CornerRadius(6.dp.toPx()),
            )
            drawRoundRect(
                color = lineColor.copy(alpha = 0.42f),
                topLeft = Offset(pillLeft, pillTop),
                size = Size(pillW, pillH),
                cornerRadius = CornerRadius(6.dp.toPx()),
                style = Stroke(width = 0.75.dp.toPx()),
            )
            val textBaseline = pillTop + vPad - tagPaint.ascent()
            drawContext.canvas.nativeCanvas.drawText(tag, pillCenterX, textBaseline, tagPaint)
        }
        }
        drawDates(xPaint, points.size, selectedIndex, leftPad, size.width - rightPad,
            { coords[it].x }, { points[it].label })
    }
}

/** 兼容旧签名的简洁折线入口 */
@Composable
fun LineChart(
    points: List<Float>,
    modifier: Modifier = Modifier,
    lineColor: Color = MaterialTheme.colorScheme.secondary,
) {
    BalanceLineChart(
        points = points.mapIndexed { i, v -> LinePoint(label = "#${i + 1}", value = v) },
        modifier = modifier,
        lineColor = lineColor,
    )
}

@Composable
private fun EmptyChartHint(modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(
            "暂无数据",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun chartGrowth(values: Any): Float {
    val reduced = rememberReducedMotion()
    val progress = remember(values, reduced) { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(progress) {
        if (!reduced) progress.animateTo(1f, MotionTokens.SpatialGentle)
    }
    return progress.value.coerceIn(0f, 1f)
}

private fun DrawScope.guide(x: Float, top: Float, bottom: Float) {
    drawLine(Ak.TextDim, Offset(x, top), Offset(x, bottom), 1.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
}

private fun DrawScope.roundedBar(color: Color, topLeft: Offset, size: Size) {
    val radius = minOf(4.dp.toPx(), size.width / 2, size.height)
    clipRect(bottom = topLeft.y + size.height) {
        drawRoundRect(color, topLeft, Size(size.width, size.height + radius), CornerRadius(radius))
    }
}

@Composable
private fun Modifier.chartInput(count: Int, left: Dp, right: Dp, line: Boolean, onSelect: ((Int) -> Unit)?): Modifier {
    if (onSelect == null) return this
    val feedback = LocalHapticFeedback.current
    val select by rememberUpdatedState(onSelect)
    fun index(x: Float, width: Int, start: Float, end: Float): Int {
        val fraction = ((x - start) / (width - start - end).coerceAtLeast(1f)).coerceIn(0f, 1f)
        return if (line) (fraction * (count - 1)).roundToInt() else (fraction * count).toInt().coerceAtMost(count - 1)
    }
    return pointerInput(count, left, right) {
        detectTapGestures { select(index(it.x, size.width, left.toPx(), right.toPx())) }
    }.pointerInput(count, left, right) {
        var last = -1
        fun scrub(position: Offset) {
            val next = index(position.x, size.width, left.toPx(), right.toPx())
            if (last != next) {
                last = next
                select(next)
                feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        }
        // 长按触发后才接管横向拖拽擦洗，普通左右滑动 100% 让位给 HorizontalPager 切页
        detectDragGesturesAfterLongPress(
            onDragStart = {
                last = -1
                feedback.performHapticFeedback(HapticFeedbackType.LongPress)
                scrub(it)
            },
        ) { change, _ ->
            change.consume()
            scrub(change.position)
        }
    }
}
