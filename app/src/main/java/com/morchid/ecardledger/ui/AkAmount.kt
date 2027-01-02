package com.morchid.ecardledger.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle

/** 真数学减号 U+2212（圆桌共识规范 §3.2） */
internal const val AK_MINUS: String = "\u2212"

/** 隐私掩码占位（固定宽度，防止切换跳动且零泄露） */
internal const val AK_MASK_PLAIN: String = "****"
internal const val AK_MASK_YUAN: String = "¥****"

/**
 * 纯整数/字符串安全金额拆分（绝对不调用 Long.abs 溢出或转 Double）。
 * 对 Long.MIN_VALUE (-9223372036854775808) 输出 ("92,233,720,368,547,758", "08")。
 */
internal fun splitAbsCentsWithCommas(cents: Long): Pair<String, String> {
    val raw = if (cents == Long.MIN_VALUE) {
        "9223372036854775808"
    } else {
        kotlin.math.abs(cents).toString()
    }
    val padded = raw.padStart(3, '0')
    val intRaw = padded.dropLast(2)
    val frac = padded.takeLast(2)
    val intWithCommas = buildString(intRaw.length + intRaw.length / 3) {
        val len = intRaw.length
        for (i in 0 until len) {
            if (i > 0 && (len - i) % 3 == 0) append(',')
            append(intRaw[i])
        }
    }
    return intWithCommas to frac
}

/** 绝对值金额（带千分位与两位小数，无符号、无货币符号），例如 "1,234.56" */
internal fun formatAbsYuan(cents: Long): String {
    val (intPart, fracPart) = splitAbsCentsWithCommas(cents)
    return "$intPart.$fracPart"
}

/** 无方向余额/金额展示：正数与零 "¥1,234.56"，负数 "−¥0.01"（¥ 后无空格） */
internal fun formatCurrencyUnsigned(cents: Long): String =
    if (cents < 0L) "${AK_MINUS}¥${formatAbsYuan(cents)}" else "¥${formatAbsYuan(cents)}"

/** 显式带收支方向的金额展示："+¥180.00" / "−¥17.50"（符号前置，真减号，千分位，¥ 后无空格） */
internal fun formatSignedYuan(amountCents: Long, isIncome: Boolean): String =
    (if (isIncome) "+¥" else "${AK_MINUS}¥") + formatAbsYuan(amountCents)

/** 净额展示：0 -> "¥0.00"，正 -> "+¥180.00"，负 -> "−¥0.01"（Long.MIN_VALUE 安全） */
internal fun formatSignedNetYuan(netCents: Long): String = when {
    netCents == 0L -> "¥0.00"
    netCents > 0L -> "+¥${formatAbsYuan(netCents)}"
    else -> "${AK_MINUS}¥${formatAbsYuan(netCents)}"
}

/** 密集交易行（方案 2B：今日流水与流水页明细共用）：不重复 ¥，显示 "−21.30" / "+2.70" */
internal fun formatDenseRowAmount(amountCents: Long, isIncome: Boolean): String =
    (if (isIncome) "+" else AK_MINUS) + formatAbsYuan(amountCents)

/** 统一无障碍人民币朗读文本（规避 ¥ 误读为日元，隐私隐藏时零泄露） */
internal fun formatSpokenRmb(
    cents: Long,
    signMode: AkAmountSignMode,
    hidden: Boolean = false,
    prefixLabel: String? = null,
): String {
    val prefix = prefixLabel?.takeIf { it.isNotBlank() }?.let { "$it，" } ?: ""
    if (hidden) return "${prefix}金额已隐藏"
    val rawAbs = if (cents == Long.MIN_VALUE) {
        "92233720368547758.08"
    } else {
        val raw = kotlin.math.abs(cents).toString().padStart(3, '0')
        "${raw.dropLast(2)}.${raw.takeLast(2)}"
    }
    val spokenValue = when (signMode) {
        AkAmountSignMode.UNSIGNED ->
            if (cents < 0L) "负 $rawAbs 元人民币" else "$rawAbs 元人民币"
        AkAmountSignMode.INCOME -> "收入 $rawAbs 元人民币"
        AkAmountSignMode.EXPENSE -> "支出 $rawAbs 元人民币"
        AkAmountSignMode.SIGNED_NET -> when {
            cents > 0L -> "正 $rawAbs 元人民币"
            cents < 0L -> "负 $rawAbs 元人民币"
            else -> "0.00 元人民币"
        }
    }
    return "$prefix$spokenValue"
}

internal enum class AkAmountSignMode {
    /** 余额、无符号汇总（仅负数带 −） */
    UNSIGNED,
    /** 明确支出（带 −） */
    EXPENSE,
    /** 明确收入（带 +） */
    INCOME,
    /** 净结余（正 +、负 −、零无符号） */
    SIGNED_NET,
}

internal enum class AkAmountRole {
    /** 总资产 Hero（¥ 0.7x 同基线 + 同色同字号 Medium 小数 + 宽度自适应降档） */
    HERO_TOTAL,
    /** 今日三栏、统计期三栏、详情抽屉金额（20sp Bold，带 ¥，整数小数等重） */
    SUMMARY,
    /** 账户余额（16sp SemiBold，带 ¥，整数小数等重） */
    ACCOUNT_BALANCE,
    /** 密集交易行（方案 2B：今日流水与流水页统一 16sp SemiBold，不重复 ¥） */
    DENSE_ROW,
    /** 日期组头 / 轻量行内摘要（12sp Medium，带 ¥） */
    META_CURRENCY,
}

/**
 * 格式化只读金额为纯字符串（不含富文本样式），供宽度测量、单测与单文本渲染共用。
 */
internal fun formatAmountDisplayString(
    cents: Long,
    signMode: AkAmountSignMode,
    showCurrency: Boolean,
    hidden: Boolean = false,
): String {
    if (hidden) return if (showCurrency) AK_MASK_YUAN else AK_MASK_PLAIN
    return if (showCurrency) {
        when (signMode) {
            AkAmountSignMode.UNSIGNED -> formatCurrencyUnsigned(cents)
            AkAmountSignMode.EXPENSE -> formatSignedYuan(cents, isIncome = false)
            AkAmountSignMode.INCOME -> formatSignedYuan(cents, isIncome = true)
            AkAmountSignMode.SIGNED_NET -> formatSignedNetYuan(cents)
        }
    } else {
        when (signMode) {
            AkAmountSignMode.UNSIGNED -> (if (cents < 0L) AK_MINUS else "") + formatAbsYuan(cents)
            AkAmountSignMode.EXPENSE -> formatDenseRowAmount(cents, isIncome = false)
            AkAmountSignMode.INCOME -> formatDenseRowAmount(cents, isIncome = true)
            AkAmountSignMode.SIGNED_NET -> when {
                cents > 0L -> "+${formatAbsYuan(cents)}"
                cents < 0L -> "${AK_MINUS}${formatAbsYuan(cents)}"
                else -> "0.00"
            }
        }
    }
}

/**
 * 检查当前字体与系统字号缩放下，Hero 金额整数 Bold + 小数 Medium 是否会出现小数点或数字宽位移（§3.1 硬门禁）。
 * 若存在 > 1px 漂移，自动退回整串 Bold，保证 19.01/19.10/19.99 与 111111.11/999999.99 严格对齐。
 */
internal fun heroMediumDecimalIsAligned(
    measurer: TextMeasurer,
    baseStyle: TextStyle,
): Boolean {
    val medStyle = baseStyle.copy(fontWeight = FontWeight.Medium)
    val boldWidth1 = measurer.measure("111111.11", baseStyle).size.width
    val boldWidth9 = measurer.measure("999999.99", baseStyle).size.width
    val medFrac01 = measurer.measure(".01", medStyle).size.width
    val medFrac10 = measurer.measure(".10", medStyle).size.width
    val medFrac99 = measurer.measure(".99", medStyle).size.width
    val boldFrac11 = measurer.measure(".11", baseStyle).size.width
    val boldFrac99 = measurer.measure(".99", baseStyle).size.width
    val tnumConsistent = kotlin.math.abs(boldWidth1 - boldWidth9) <= 2 &&
        kotlin.math.abs(medFrac01 - medFrac10) <= 1 &&
        kotlin.math.abs(medFrac01 - medFrac99) <= 1 &&
        kotlin.math.abs(boldFrac11 - boldFrac99) <= 1
    val crossWeightMatches = kotlin.math.abs(medFrac01 - boldFrac11) <= 1
    return tnumConsistent && crossWeightMatches
}

/**
 * 构建总资产 Hero 富文本（单个 Text 渲染，¥ 0.7x 与整数天然共享文字基线）。
 * 隐藏状态在构建前拦截，绝不携带任何真实数字或正负号痕迹。
 */
internal fun buildHeroAmountAnnotated(
    cents: Long,
    baseStyle: TextStyle,
    hidden: Boolean,
    useMediumDecimal: Boolean,
): AnnotatedString {
    if (hidden) return AnnotatedString(AK_MASK_PLAIN)
    val sign = if (cents < 0L) AK_MINUS else ""
    val (intPart, fracPart) = splitAbsCentsWithCommas(cents)
    val currencySize = baseStyle.fontSize * 0.7f
    val decimalWeight = if (useMediumDecimal) FontWeight.Medium else FontWeight.Bold
    return buildAnnotatedString {
        if (sign.isNotEmpty()) {
            append(sign)
        }
        withStyle(
            SpanStyle(
                fontSize = currencySize,
                fontWeight = FontWeight.Medium,
            ),
        ) {
            append("¥")
        }
        append(intPart)
        withStyle(
            SpanStyle(
                fontWeight = decimalWeight,
            ),
        ) {
            append(".")
            append(fracPart)
        }
    }
}

/**
 * 全站唯一只读金额组件（圆桌共识规范 §3）。
 * 统一封装：字阶样式、千分位/真减号/2B 规则、隐私零泄露掩码、人民币无障碍语义、Hero 宽度自适应与基线对齐。
 */
@Composable
internal fun AkFormattedAmount(
    cents: Long,
    role: AkAmountRole,
    modifier: Modifier = Modifier,
    signMode: AkAmountSignMode = AkAmountSignMode.UNSIGNED,
    color: Color = Ak.Text,
    hidden: Boolean = false,
    animateChange: Boolean = false,
    maxLines: Int = 1,
    spokenPrefix: String? = null,
    suffix: String? = null,
    attachSpokenSemantics: Boolean = true,
) {
    val spoken = remember(cents, signMode, hidden, spokenPrefix, suffix) {
        val base = formatSpokenRmb(cents, signMode, hidden, spokenPrefix)
        if (!hidden && !suffix.isNullOrBlank()) "$base，$suffix" else base
    }

    if (role == AkAmountRole.HERO_TOTAL) {
        val measurer = rememberTextMeasurer()
        val reduced = rememberReducedMotion()
        BoxWithConstraints(modifier) {
            val regularStyle = AkType.displayAmount
            val compactStyle = AkType.displayAmountCompact
            val regularUseMed = remember(measurer, regularStyle) {
                heroMediumDecimalIsAligned(measurer, regularStyle)
            }
            val regularText = remember(cents, hidden, regularUseMed) {
                buildHeroAmountAnnotated(cents, regularStyle, hidden, regularUseMed)
            }
            val fitsRegular = measurer.measure(regularText, regularStyle).size.width <= constraints.maxWidth
            val finalStyle = if (fitsRegular) regularStyle else compactStyle
            val finalText = if (fitsRegular) {
                regularText
            } else {
                val compactUseMed = heroMediumDecimalIsAligned(measurer, compactStyle)
                buildHeroAmountAnnotated(cents, compactStyle, hidden, compactUseMed)
            }
            val semMod = Modifier.semantics { contentDescription = spoken }
            if (reduced || hidden || !animateChange) {
                Text(
                    text = finalText,
                    modifier = semMod,
                    style = finalStyle,
                    color = color,
                    maxLines = maxLines,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                AnimatedContent(
                    targetState = finalText,
                    modifier = semMod,
                    transitionSpec = {
                        ((slideInVertically(tween(150)) { it / 8 } + fadeIn(MotionTokens.EffectsFast)) togetherWith
                            ExitTransition.None).using(null)
                    },
                    label = "heroAmount",
                ) { value ->
                    Text(
                        text = value,
                        style = finalStyle,
                        color = color,
                        maxLines = maxLines,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        return
    }

    val showCurrency = role != AkAmountRole.DENSE_ROW
    val style = when (role) {
        AkAmountRole.HERO_TOTAL -> AkType.displayAmount
        AkAmountRole.SUMMARY -> AkType.summaryAmount
        AkAmountRole.ACCOUNT_BALANCE -> AkType.rowAmount
        AkAmountRole.DENSE_ROW -> AkType.rowAmount
        AkAmountRole.META_CURRENCY -> AkType.metaStrong
    }
    val rawText = formatAmountDisplayString(cents, signMode, showCurrency, hidden)
    val displayText = if (!suffix.isNullOrBlank()) "$rawText$suffix" else rawText
    val baseMod = modifier
        .let { if (animateChange && !hidden) it.amountChange(displayText) else it }
        .let { if (attachSpokenSemantics) it.semantics { contentDescription = spoken } else it }
    Text(
        text = displayText,
        modifier = baseMod,
        style = style,
        color = color,
        maxLines = maxLines,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
    )
}

internal data class AkSummaryMetric(
    val label: String,
    val cents: Long,
    val signMode: AkAmountSignMode,
    val color: Color,
    val hidden: Boolean = false,
)

/**
 * 资产页 TodayTotalsBand 与统计页 PeriodSummary 共用的三栏摘要组件（圆桌共识规范 §4.2 & §5.1）。
 * - 宽屏：等宽三列、列距 12dp、列内左对齐（隐私掩码切换时左起点稳定）
 * - 窄屏/大字（320dp × 1.45x / 200%）：任一列放不下即整组切换为三行键值布局，保持 summaryAmount 20sp 不缩字不截断。
 */
@Composable
internal fun AkSummaryColumns(
    metrics: List<AkSummaryMetric>,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val gapPx = with(density) { AkSpace.md.roundToPx() }
        val colCount = metrics.size.coerceAtLeast(1)
        val colAvailPx = ((constraints.maxWidth - gapPx * (colCount - 1)) / colCount).coerceAtLeast(1)
        val allFit = metrics.all { m ->
            val labelW = measurer.measure(m.label, AkType.meta).size.width
            val amtStr = formatAmountDisplayString(m.cents, m.signMode, showCurrency = true, hidden = m.hidden)
            val amtW = measurer.measure(amtStr, AkType.summaryAmount).size.width
            maxOf(labelW, amtW) <= colAvailPx
        }
        if (allFit) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AkSpace.md),
            ) {
                metrics.forEach { m ->
                    Column(Modifier.weight(1f)) {
                        Text(m.label, color = Ak.TextDim, style = AkType.meta, maxLines = 1, softWrap = false)
                        Spacer(Modifier.height(AkSpace.xs))
                        AkFormattedAmount(
                            cents = m.cents,
                            role = AkAmountRole.SUMMARY,
                            signMode = m.signMode,
                            color = m.color,
                            hidden = m.hidden,
                            animateChange = true,
                            spokenPrefix = m.label,
                        )
                    }
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(AkSpace.sm)) {
                metrics.forEach { m ->
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(m.label, color = Ak.TextDim, style = AkType.meta, maxLines = 1, softWrap = false)
                        Spacer(Modifier.width(AkSpace.md))
                        Spacer(Modifier.weight(1f))
                        AkFormattedAmount(
                            cents = m.cents,
                            role = AkAmountRole.SUMMARY,
                            signMode = m.signMode,
                            color = m.color,
                            hidden = m.hidden,
                            animateChange = true,
                            spokenPrefix = m.label,
                        )
                    }
                }
            }
        }
    }
}
