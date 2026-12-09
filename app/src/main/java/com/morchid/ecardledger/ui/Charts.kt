package com.morchid.ecardledger.ui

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
    val sign = if (yuan < -0.004f) "-" else ""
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

/** 收支对比双柱图（带 Y 轴刻度、柱顶数值、点选高亮） */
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
    val incomeTextColor = incomeColor.toArgb()
    val expenseTextColor = expenseColor.toArgb()

    val leftPadDp = 42.dp
    val rightPadDp = 6.dp
    val tapModifier = if (onSelect != null) {
        modifier.pointerInput(data.size, onSelect) {
            detectTapGestures { offset ->
                val lp = leftPadDp.toPx()
                val rp = rightPadDp.toPx()
                val pw = (size.width - lp - rp).coerceAtLeast(1f)
                val rel = ((offset.x - lp) / pw).coerceIn(0f, 0.9999f)
                val idx = (rel * data.size).toInt().coerceIn(0, data.lastIndex)
                onSelect(idx)
            }
        }
    } else {
        modifier
    }

    Canvas(tapModifier) {
        val leftPad = leftPadDp.toPx()
        val rightPad = rightPadDp.toPx()
        val topPad = 18.dp.toPx()
        val bottomPad = 20.dp.toPx()
        val plotW = (size.width - leftPad - rightPad).coerceAtLeast(1f)
        val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
        val baseY = topPad + plotH

        val axisPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = 9.dp.toPx()
            color = axisTextColor
            textAlign = android.graphics.Paint.Align.RIGHT
        }
        val xPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = 9.dp.toPx()
            color = axisTextColor
            textAlign = android.graphics.Paint.Align.CENTER
        }
        val valPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = 8.5.dp.toPx()
            textAlign = android.graphics.Paint.Align.CENTER
            isFakeBoldText = true
        }

        // Y 轴 3 条参考线与刻度（0 / 中值 / 顶值）
        val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
        listOf(0f, 0.5f, 1f).forEach { frac ->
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
                y + 3.dp.toPx(),
                axisPaint,
            )
        }

        val slot = plotW / data.size
        val pairWidth = (slot * 0.72f).coerceAtLeast(4f)
        val gap = (pairWidth * 0.12f).coerceAtLeast(1.5f)
        val barWidth = ((pairWidth - gap) / 2f).coerceAtLeast(2f)
        val showAllValues = data.size <= 6
        val fallbackHighlight = data.indices.maxByOrNull { maxOf(data[it].income, data[it].expense) }

        data.forEachIndexed { index, datum ->
            val slotLeft = leftPad + index * slot
            val groupLeft = slotLeft + (slot - pairWidth) / 2f
            val isSelected = selectedIndex == index

            if (isSelected) {
                drawRect(
                    color = highlightBg,
                    topLeft = Offset(slotLeft + 1f, topPad),
                    size = Size((slot - 2f).coerceAtLeast(1f), plotH),
                )
            }

            val alpha = if (selectedIndex == null || isSelected) 1f else 0.48f
            val incH = if (datum.income > 0f) {
                (plotH * (datum.income / axisMax)).coerceAtLeast(2.5f)
            } else {
                0f
            }
            val expH = if (datum.expense > 0f) {
                (plotH * (datum.expense / axisMax)).coerceAtLeast(2.5f)
            } else {
                0f
            }

            if (incH > 0f) {
                drawRect(
                    color = incomeColor.copy(alpha = alpha),
                    topLeft = Offset(groupLeft, baseY - incH),
                    size = Size(barWidth, incH),
                )
            }
            if (expH > 0f) {
                drawRect(
                    color = expenseColor.copy(alpha = alpha),
                    topLeft = Offset(groupLeft + barWidth + gap, baseY - expH),
                    size = Size(barWidth, expH),
                )
            }

            // 柱顶数字：6 个月全部直显；12 个月显示选中（或最高）那一组，避免横向挤压重叠
            val drawVals = showAllValues || isSelected || (selectedIndex == null && index == fallbackHighlight)
            if (drawVals) {
                val minX = leftPad + 10.dp.toPx()
                val maxX = size.width - rightPad - 10.dp.toPx()
                if (datum.income > 0f) {
                    valPaint.color = incomeTextColor
                    val cx = (groupLeft + barWidth / 2f).coerceIn(minX, maxX)
                    val cy = (baseY - incH - 3.dp.toPx()).coerceAtLeast(10.dp.toPx())
                    drawContext.canvas.nativeCanvas.drawText(formatCompactYuan(datum.income), cx, cy, valPaint)
                }
                if (datum.expense > 0f) {
                    valPaint.color = expenseTextColor
                    val cx = (groupLeft + barWidth + gap + barWidth / 2f).coerceIn(minX, maxX)
                    val cy = (baseY - expH - 3.dp.toPx()).coerceAtLeast(10.dp.toPx())
                    drawContext.canvas.nativeCanvas.drawText(formatCompactYuan(datum.expense), cx, cy, valPaint)
                }
            }

            val step = if (data.size > 8) 2 else 1
            if (index % step == 0 || index == data.lastIndex || isSelected) {
                xPaint.isFakeBoldText = isSelected
                drawContext.canvas.nativeCanvas.drawText(
                    datum.label,
                    slotLeft + slot / 2f,
                    size.height - 4.dp.toPx(),
                    xPaint,
                )
            }
        }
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

    val leftPadDp = 42.dp
    val rightPadDp = 6.dp
    val tapModifier = if (onSelect != null) {
        modifier.pointerInput(data.size, onSelect) {
            detectTapGestures { offset ->
                val lp = leftPadDp.toPx()
                val rp = rightPadDp.toPx()
                val pw = (size.width - lp - rp).coerceAtLeast(1f)
                val rel = ((offset.x - lp) / pw).coerceIn(0f, 0.9999f)
                val idx = (rel * data.size).toInt().coerceIn(0, data.lastIndex)
                onSelect(idx)
            }
        }
    } else {
        modifier
    }

    Canvas(tapModifier) {
        val leftPad = leftPadDp.toPx()
        val rightPad = rightPadDp.toPx()
        val topPad = 18.dp.toPx()
        val bottomPad = 20.dp.toPx()
        val plotW = (size.width - leftPad - rightPad).coerceAtLeast(1f)
        val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
        val baseY = topPad + plotH

        val axisPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = 9.dp.toPx()
            color = axisTextColor
            textAlign = android.graphics.Paint.Align.RIGHT
        }
        val xPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = 9.dp.toPx()
            color = axisTextColor
            textAlign = android.graphics.Paint.Align.CENTER
        }
        val valPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = 8.5.dp.toPx()
            color = strongTextColor
            textAlign = android.graphics.Paint.Align.CENTER
            isFakeBoldText = true
        }

        val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
        listOf(0f, 0.5f, 1f).forEach { frac ->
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
                y + 3.dp.toPx(),
                axisPaint,
            )
        }

        val slot = plotW / data.size
        val barWidth = (slot * 0.64f).coerceAtLeast(2.5f)
        val peakIndex = data.indices.maxByOrNull { data[it].value }?.takeIf { data[it].value > 0f }
        val showAllValues = data.size <= 12

        data.forEachIndexed { index, datum ->
            val slotLeft = leftPad + index * slot
            val left = slotLeft + (slot - barWidth) / 2f
            val isSelected = selectedIndex == index

            if (isSelected) {
                drawRect(
                    color = highlightBg,
                    topLeft = Offset(slotLeft, topPad),
                    size = Size(slot, plotH),
                )
            }

            val ratio = (datum.value / axisMax).coerceIn(0f, 1f)
            val barHeight = if (datum.value > 0f) (plotH * ratio).coerceAtLeast(2.5f) else 0f
            val alpha = if (selectedIndex == null || isSelected) 1f else 0.42f
            if (barHeight > 0f) {
                drawRect(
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
                val minX = leftPad + 14.dp.toPx()
                val maxX = size.width - rightPad - 14.dp.toPx()
                val cx = (left + barWidth / 2f).coerceIn(minX, maxX)
                val cy = (baseY - barHeight - 4.dp.toPx()).coerceAtLeast(10.dp.toPx())
                valPaint.color = if (isSelected || index == peakIndex) strongTextColor else axisTextColor
                valPaint.isFakeBoldText = isSelected || index == peakIndex
                drawContext.canvas.nativeCanvas.drawText(
                    formatCompactYuan(datum.value),
                    cx,
                    cy,
                    valPaint,
                )
            }

            val step = ((data.size + 5) / 6).coerceAtLeast(1)
            if (index % step == 0 || index == data.lastIndex) {
                xPaint.isFakeBoldText = isSelected
                xPaint.color = if (isSelected) strongTextColor else axisTextColor
                drawContext.canvas.nativeCanvas.drawText(
                    datum.label,
                    left + barWidth / 2f,
                    size.height - 4.dp.toPx(),
                    xPaint,
                )
            }
        }
    }
}

/** 分类占比环形图 */
@Composable
fun DonutChart(
    slices: List<Slice>,
    modifier: Modifier = Modifier,
) {
    val total = slices.sumOf { it.value.toDouble() }.toFloat()
    if (slices.isEmpty() || total <= 0f) {
        EmptyChartHint(modifier)
        return
    }
    Canvas(modifier) {
        val strokeWidth = 26.dp.toPx()
        val inset = strokeWidth / 2f + 2.dp.toPx()
        val diameter = minOf(size.width, size.height) - inset * 2
        val topLeft = Offset(
            (size.width - diameter) / 2f,
            (size.height - diameter) / 2f,
        )
        var startAngle = -90f
        for (slice in slices) {
            val sweep = 360f * (slice.value / total)
            drawArc(
                color = slice.color,
                startAngle = startAngle,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = topLeft,
                size = Size(diameter, diameter),
                style = Stroke(width = strokeWidth),
            )
            startAngle += sweep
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

    val leftPadDp = 48.dp
    val rightPadDp = 12.dp
    val tapModifier = if (onSelect != null) {
        modifier.pointerInput(points.size, onSelect) {
            detectTapGestures { offset ->
                val lp = leftPadDp.toPx()
                val rp = rightPadDp.toPx()
                val pw = (size.width - lp - rp).coerceAtLeast(1f)
                val rel = ((offset.x - lp) / pw).coerceIn(0f, 1f)
                val idx = (rel * (points.size - 1)).roundToInt().coerceIn(0, points.lastIndex)
                onSelect(idx)
            }
        }
    } else {
        modifier
    }

    Canvas(tapModifier) {
        val leftPad = leftPadDp.toPx()
        val rightPad = rightPadDp.toPx()
        val topPad = 20.dp.toPx()
        val bottomPad = 22.dp.toPx()
        val plotW = (size.width - leftPad - rightPad).coerceAtLeast(1f)
        val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
        val baseY = topPad + plotH

        val axisPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = 9.dp.toPx()
            color = axisTextColor
            textAlign = android.graphics.Paint.Align.RIGHT
        }
        val xPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = 9.dp.toPx()
            color = axisTextColor
            textAlign = android.graphics.Paint.Align.CENTER
        }
        val tagPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = 9.dp.toPx()
            color = strongTextColor
            textAlign = android.graphics.Paint.Align.CENTER
            isFakeBoldText = true
        }

        // Y 轴 3 条参考线与刻度
        val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
        listOf(0f, 0.5f, 1f).forEach { frac ->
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
                formatAxisTick(tickVal),
                leftPad - 5.dp.toPx(),
                y + 3.dp.toPx(),
                axisPaint,
            )
        }

        val coords = points.mapIndexed { index, pt ->
            val x = leftPad + plotW * index / (points.size - 1).toFloat()
            val y = topPad + plotH * (1f - (pt.value - yMin) / yRange)
            Offset(x, y)
        }

        // 折线下方浅色面积填充
        val areaPath = Path().apply {
            moveTo(coords.first().x, baseY)
            coords.forEach { lineTo(it.x, it.y) }
            lineTo(coords.last().x, baseY)
            close()
        }
        drawPath(areaPath, color = fillColor)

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

        val minLabelX = leftPad + 20.dp.toPx()
        val maxLabelX = size.width - rightPad - 20.dp.toPx()
        val tagX = selCoord.x.coerceIn(minLabelX, maxLabelX)
        val tagY = (selCoord.y - 8.dp.toPx()).coerceAtLeast(11.dp.toPx())
        drawContext.canvas.nativeCanvas.drawText(
            formatAxisTick(selPt.value),
            tagX,
            tagY,
            tagPaint,
        )

        // X 轴日期标签（最多 5 个均匀采样，保证首尾必显且不超出左右边界）
        val labelIndices = buildSet {
            add(0)
            add(points.lastIndex)
            val slots = minOf(4, points.size - 1)
            if (slots >= 2) {
                for (i in 1 until slots) {
                    add((points.lastIndex * i) / slots)
                }
            }
        }.sorted()
        labelIndices.forEach { idx ->
            val lx = coords[idx].x.coerceIn(leftPad + 14.dp.toPx(), size.width - rightPad - 14.dp.toPx())
            drawContext.canvas.nativeCanvas.drawText(
                points[idx].label,
                lx,
                size.height - 4.dp.toPx(),
                xPaint,
            )
        }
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
