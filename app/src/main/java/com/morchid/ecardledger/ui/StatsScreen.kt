package com.morchid.ecardledger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.morchid.ecardledger.data.Account
import com.morchid.ecardledger.data.AutoCategory
import com.morchid.ecardledger.data.GeminiAssistant
import com.morchid.ecardledger.data.GeminiClient
import com.morchid.ecardledger.data.LedgerEntry
import com.morchid.ecardledger.data.LedgerRepository
import com.morchid.ecardledger.data.school.SchoolTime
import java.time.YearMonth
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

enum class StatsMode(val label: String) {
    MONTHLY("月度"), YEARLY("年度"),
}

// Allocate the remaining percentage points by remainder, breaking ties in display order.
internal fun allocateDisplayPercents(parts: List<Long>): List<Int> {
    val weights = parts.map { it.coerceAtLeast(0L).toBigInteger() }
    val total = weights.fold(java.math.BigInteger.ZERO, java.math.BigInteger::add)
    if (total.signum() == 0) return List(parts.size) { 0 }
    val quotas = weights.map { (it * 100.toBigInteger()).divideAndRemainder(total) }
    val result = quotas.map { it[0].toInt() }.toMutableList()
    quotas.indices.sortedByDescending { quotas[it][1] }.take(100 - result.sum()).forEach { result[it]++ }
    return result
}

internal data class CategoryBreakdown(
    val topCategory: String,
    val totalCents: Long,
    val color: Color,
    val subCategories: List<Pair<String, Long>>,
)

internal data class TagBreakdown(
    val tag: String,
    val totalCents: Long,
    val count: Int,
    val color: Color,
)

internal data class BalanceTrendSeries(
    val points: List<LinePoint>,
    val sourceHint: String,
    val startCents: Long,
    val endCents: Long,
    val minCents: Long,
    val maxCents: Long,
) {
    val deltaCents: Long get() = endCents - startCents
}

// Round only for text. Decimal scaling avoids overflowing Long and keeps half points exact.
internal fun sharePercent(part: Long, total: Long): Int {
    if (part <= 0 || total <= 0) return 0
    return part.coerceAtMost(total).toBigDecimal().movePointRight(2)
        .divide(total.toBigDecimal(), 0, java.math.RoundingMode.HALF_UP).toInt()
}

private fun positiveShare(percent: Int) = if (percent == 0) "<1%" else "$percent%"

internal fun shareLabel(part: Long, total: Long): String = when {
    part <= 0 || total <= 0 -> "0%"
    part <= (total - 1) / 100 -> "<1%"
    else -> "${sharePercent(part, total)}%"
}

internal data class PeriodComparison(
    val currentPeriodKey: String,
    val previousPeriodKey: String,
    val currentExpenseCents: Long,
    val previousExpenseCents: Long,
    val deltaCents: Long,
    val deltaPercent: Double?,
    val foodExpenseCents: Long,
    val foodRatioPercent: Int,
) {
    val hasPrevComparison: Boolean get() = previousExpenseCents > 0L && deltaPercent != null
}

/** 纯函数：计算上月/上年支出环比变化与本期餐饮占比（恩格尔系数） */
internal fun computePeriodComparison(
    allEntries: List<LedgerEntry>,
    mode: StatsMode,
    selectedPeriodKey: String,
    timeZoneId: String = "Asia/Shanghai",
): PeriodComparison {
    val zone = SchoolTime.zoneOf(timeZoneId)
    val previousPeriodKey = when (mode) {
        StatsMode.MONTHLY -> runCatching {
            val prev = YearMonth.parse(selectedPeriodKey).minusMonths(1)
            String.format(Locale.CHINA, "%04d-%02d", prev.year, prev.monthValue)
        }.getOrDefault("")
        StatsMode.YEARLY -> selectedPeriodKey.toIntOrNull()?.let { (it - 1).toString() }.orEmpty()
    }

    var currentExpense = 0L
    var previousExpense = 0L
    var foodExpense = 0L

    for (e in allEntries) {
        if (e.isIncome || e.isTransfer || e.kind == LedgerRepository.KIND_NEEDS_REVIEW || e.amountCents <= 0L) continue
        val key = if (mode == StatsMode.MONTHLY) {
            monthKeyOf(e.epochMillis, zone)
        } else {
            yearKeyOf(e.epochMillis, zone)
        }
        if (key == selectedPeriodKey) {
            currentExpense += e.amountCents
            if (AutoCategory.topLevel(e.category.ifBlank { "其他" }) == "餐饮") {
                foodExpense += e.amountCents
            }
        } else if (previousPeriodKey.isNotEmpty() && key == previousPeriodKey) {
            previousExpense += e.amountCents
        }
    }

    val deltaCents = currentExpense - previousExpense
    val deltaPercent = if (previousExpense > 0L) {
        deltaCents.toDouble() * 100.0 / previousExpense.toDouble()
    } else {
        null
    }
    val foodRatioPercent = sharePercent(foodExpense, currentExpense)

    return PeriodComparison(
        currentPeriodKey = selectedPeriodKey,
        previousPeriodKey = previousPeriodKey,
        currentExpenseCents = currentExpense,
        previousExpenseCents = previousExpense,
        deltaCents = deltaCents,
        deltaPercent = deltaPercent,
        foodExpenseCents = foodExpense,
        foodRatioPercent = foodRatioPercent,
    )
}

/** 纯函数：按一级分类聚拢支出，并保留各二级分类小计供交互下钻 */
internal fun aggregateExpenseByTopCategory(entries: List<LedgerEntry>, palette: List<Color> = AkChartPalette.colors): List<CategoryBreakdown> {
    val expenses = entries.filter {
        !it.isIncome && !it.isTransfer && it.kind != LedgerRepository.KIND_NEEDS_REVIEW && it.amountCents > 0L
    }
    return expenses
        .groupBy { AutoCategory.topLevel(it.category.ifBlank { "其他" }) }
        .entries
        .sortedByDescending { it.value.sumOf { e -> e.amountCents } }
        .mapIndexed { index, (top, list) ->
            val subs = list
                .groupBy { AutoCategory.subLevel(it.category).ifBlank { "未细分" } }
                .map { (sub, subList) -> sub to subList.sumOf { it.amountCents } }
                .sortedByDescending { it.second }
            CategoryBreakdown(
                topCategory = top,
                totalCents = list.sumOf { it.amountCents },
                color = palette[index % palette.size],
                subCategories = if (subs.size == 1 && subs.first().first == "未细分") emptyList() else subs,
            )
        }
}

/** 纯函数：按自定义标签汇总支出（一笔带多个标签时分别计入各自标签） */
internal fun aggregateExpenseByTag(entries: List<LedgerEntry>, palette: List<Color> = AkChartPalette.colors): List<TagBreakdown> {
    val expenses = entries.filter {
        !it.isIncome && !it.isTransfer && it.kind != LedgerRepository.KIND_NEEDS_REVIEW &&
            it.amountCents > 0L && it.tags.isNotEmpty()
    }
    if (expenses.isEmpty()) return emptyList()
    val totals = LinkedHashMap<String, Pair<Long, Int>>()
    expenses.forEach { e ->
        e.tags.forEach { tag ->
            val prev = totals[tag] ?: (0L to 0)
            totals[tag] = (prev.first + e.amountCents) to (prev.second + 1)
        }
    }
    return totals.entries
        .sortedByDescending { it.value.first }
        .mapIndexed { idx, (tag, pair) ->
            TagBreakdown(
                tag = tag,
                totalCents = pair.first,
                count = pair.second,
                color = palette[idx % palette.size],
            )
        }
}

/** 纯函数：生成近 [monthsCount] 个月（6 或 12 个月）的收支对比趋势数据 */
internal fun buildMonthlyTrendData(
    entries: List<LedgerEntry>,
    anchorMonth: String,
    monthsCount: Int,
    timeZoneId: String = "Asia/Shanghai",
): List<DualBarDatum> {
    val zone = SchoolTime.zoneOf(timeZoneId)
    val anchor = runCatching { YearMonth.parse(anchorMonth) }.getOrNull() ?: run {
        val cal = Calendar.getInstance(zone)
        YearMonth.of(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)
    }
    val valid = entries.filter { !it.isTransfer && it.kind != LedgerRepository.KIND_NEEDS_REVIEW }
    val byMonth = valid.groupBy { monthKeyOf(it.epochMillis, zone) }
    val count = monthsCount.coerceIn(1, 24)
    return (count - 1 downTo 0).map { back ->
        val ym = anchor.minusMonths(back.toLong())
        val key = String.format(Locale.CHINA, "%04d-%02d", ym.year, ym.monthValue)
        val list = byMonth[key].orEmpty()
        DualBarDatum(
            label = "${ym.monthValue}月",
            income = list.filter { it.isIncome }.sumOf { it.amountCents } / 100f,
            expense = list.filter { !it.isIncome }.sumOf { it.amountCents } / 100f,
            periodKey = key,
        )
    }
}

/**
 * 纯函数：生成「余额趋势」时间序列。
 *
 * - 优先使用校园卡流水上服务端返回的真实 `balanceCents`（选中校园卡或无账户列表时）；
 * - 查看「总资产」或微信/支付宝/自定义账户时，根据各账户当前余额与历史流水（含内部转账）
 *   按日（月度模式）或按月（年度模式）精确反推余额变化，并补上「期初」锚点，
 *   让周期净变化（期末 − 期初）与真实收支完全对得上。
 */
internal fun buildBalanceTrendSeries(
    allEntries: List<LedgerEntry>,
    accounts: List<Account>,
    accountBalances: Map<String, Long>,
    selectedAccountId: String?,
    mode: StatsMode,
    selectedPeriodKey: String,
    timeZoneId: String = "Asia/Shanghai",
): BalanceTrendSeries {
    val zone = SchoolTime.zoneOf(timeZoneId)
    fun bucketOf(epoch: Long): String =
        if (mode == StatsMode.MONTHLY) dayKeyOf(epoch, zone) else monthKeyOf(epoch, zone)

    fun periodOf(epoch: Long): String =
        if (mode == StatsMode.MONTHLY) monthKeyOf(epoch, zone) else yearKeyOf(epoch, zone)

    fun shortLabelOf(bucketKey: String): String =
        if (mode == StatsMode.MONTHLY) {
            bucketKey.substring(5) // MM-dd
        } else {
            "${bucketKey.substring(5).toIntOrNull() ?: bucketKey}月"
        }

    fun finalizeSeries(pts: List<LinePoint>, hint: String): BalanceTrendSeries {
        if (pts.isEmpty()) return BalanceTrendSeries(emptyList(), hint, 0L, 0L, 0L, 0L)
        val centsList = pts.map { kotlin.math.round(it.value * 100f).toLong() }
        return BalanceTrendSeries(
            points = pts,
            sourceHint = hint,
            startCents = centsList.first(),
            endCents = centsList.last(),
            minCents = centsList.min(),
            maxCents = centsList.max(),
        )
    }

    fun fromRealCardBalances(list: List<LedgerEntry>, hint: String): BalanceTrendSeries {
        val withBal = list
            .filter { it.balanceCents > 0L && it.kind != LedgerRepository.KIND_NEEDS_REVIEW }
            .sortedBy { it.epochMillis }
        if (withBal.isEmpty()) return BalanceTrendSeries(emptyList(), hint, 0L, 0L, 0L, 0L)
        val byBucket = withBal.groupBy { bucketOf(it.epochMillis) }.toSortedMap()
        val pts = if (byBucket.size >= 2) {
            byBucket.map { (bk, bucketEntries) ->
                val last = bucketEntries.maxBy { it.epochMillis }
                LinePoint(
                    label = shortLabelOf(bk),
                    value = last.balanceCents / 100f,
                    detailLabel = bk,
                )
            }
        } else {
            // 同一天有多笔校园卡流水：按每笔时间展开，照样能看清卡内余额变动
            withBal.map { e ->
                val hhmm = e.timeText.drop(11).take(5).ifBlank { shortLabelOf(bucketOf(e.epochMillis)) }
                LinePoint(
                    label = hhmm,
                    value = e.balanceCents / 100f,
                    detailLabel = e.timeText.take(16),
                )
            }
        }
        return finalizeSeries(pts, hint)
    }

    val enabledAccounts = accounts.filter { it.enabled }

    // 1. 兼容未传 accounts 的场景（如单元测试直接 StatsScreen(entries)）
    if (enabledAccounts.isEmpty()) {
        val inPeriod = allEntries.filter { periodOf(it.epochMillis) == selectedPeriodKey }
        return fromRealCardBalances(inPeriod, "校园卡实测卡内余额走势")
    }

    // 2. 指定单账户且该账户为校园卡（balanceManual == false）且有实测余额字段 → 直接用实测卡内余额
    val targetAcc = selectedAccountId?.let { id -> enabledAccounts.firstOrNull { it.id == id } }
    if (targetAcc != null && !targetAcc.balanceManual) {
        val inPeriod = allEntries.filter {
            it.accountId == targetAcc.id && periodOf(it.epochMillis) == selectedPeriodKey
        }
        val realSeries = fromRealCardBalances(inPeriod, "${targetAcc.name}实测卡内余额走势（含充值）")
        if (realSeries.points.size >= 2) return realSeries
    }

    // 3. 总资产 或 微信/支付宝/自定义账户 → 从当前余额按时间倒推每个有流水的日/月期末余额
    val targets = if (targetAcc != null) listOf(targetAcc) else enabledAccounts
    val targetIds = targets.map { it.id }.toSet()
    val currentBalanceCents = targets.sumOf { accountBalances[it.id] ?: it.balanceCents }
    val hint = if (targetAcc != null) {
        "${targetAcc.name}余额走势（按当前余额与流水推算，含转账）"
    } else {
        "全部启用账户合计总资产走势（按当前余额与流水推算）"
    }

    val relevantAll = allEntries.filter {
        it.kind != LedgerRepository.KIND_NEEDS_REVIEW && it.accountId in targetIds
    }
    val periodEntries = relevantAll.filter { periodOf(it.epochMillis) == selectedPeriodKey }
    if (periodEntries.isEmpty()) {
        return BalanceTrendSeries(emptyList(), hint, currentBalanceCents, currentBalanceCents, currentBalanceCents, currentBalanceCents)
    }

    val buckets = periodEntries.map { bucketOf(it.epochMillis) }.distinct().sorted()
    val bucketPoints = ArrayList<LinePoint>(buckets.size + 1)

    // 先算第一个有流水桶的期末余额，再减去该桶自身净变动得到「期初」锚点
    val firstBk = buckets.first()
    val afterFirstDelta = relevantAll.filter { bucketOf(it.epochMillis) > firstBk }.sumOf { it.signedCents }
    val firstEndCents = currentBalanceCents - afterFirstDelta
    val firstBucketDelta = periodEntries.filter { bucketOf(it.epochMillis) == firstBk }.sumOf { it.signedCents }
    val startCents = firstEndCents - firstBucketDelta
    bucketPoints += LinePoint(
        label = "期初",
        value = startCents / 100f,
        detailLabel = "$selectedPeriodKey 期初",
    )

    buckets.forEach { bk ->
        val afterDelta = relevantAll.filter { bucketOf(it.epochMillis) > bk }.sumOf { it.signedCents }
        val endCents = currentBalanceCents - afterDelta
        bucketPoints += LinePoint(
            label = shortLabelOf(bk),
            value = endCents / 100f,
            detailLabel = bk,
        )
    }

    return finalizeSeries(bucketPoints, hint)
}

@Composable
fun StatsScreen(
    entries: List<LedgerEntry>,
    modifier: Modifier = Modifier,
    heroImages: List<String> = emptyList(),
    timeZoneId: String = "Asia/Shanghai",
    showHero: Boolean = false,
    accounts: List<Account> = emptyList(),
    accountBalances: Map<String, Long> = emptyMap(),
    geminiConfigured: Boolean = false,
    geminiModel: String = GeminiClient.DEFAULT_MODEL,
    aiInsightLoading: Boolean = false,
    aiInsightPeriodKey: String = "",
    aiInsight: GeminiAssistant.SpendingInsight? = null,
    aiInsightError: String? = null,
    onGenerateAiInsight: ((periodKey: String, isMonthly: Boolean, periodEntries: List<LedgerEntry>) -> Unit)? = null,
    onOpenAiConfig: (() -> Unit)? = null,
    onOpenRangeAnalysis: (() -> Unit)? = null,
    onCopiedInsight: (() -> Unit)? = null,
) {
    if (entries.isEmpty()) {
        Column(modifier.statusBarsPadding()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Text("还没有数据，先同步一次", color = Ak.TextDim, style = AkType.body)
            }
        }
        return
    }

    val zone = remember(timeZoneId) { SchoolTime.zoneOf(timeZoneId) }
    var mode by remember { mutableStateOf(StatsMode.MONTHLY) }
    var trendMonths by remember { mutableIntStateOf(6) }
    var expandedCategory by remember { mutableStateOf<String?>(null) }
    var selectedBarIndex by remember { mutableStateOf<Int?>(null) }
    var selectedTrendIndex by remember { mutableStateOf<Int?>(null) }
    var showTrendTable by remember { mutableStateOf(false) }
    var balanceAccountId by remember { mutableStateOf<String?>(null) }
    var selectedBalanceIndex by remember { mutableStateOf<Int?>(null) }

    val months = remember(entries, zone) {
        entries.map { monthKeyOf(it.epochMillis, zone) }
            .distinct()
            .sortedDescending()
    }
    val years = remember(entries, zone) {
        entries.map { yearKeyOf(it.epochMillis, zone) }
            .distinct()
            .sortedDescending()
    }

    var selectedMonth by remember(months) { mutableStateOf(months.firstOrNull().orEmpty()) }
    var selectedYear by remember(years) { mutableStateOf(years.firstOrNull().orEmpty()) }
    val selectedPeriodKey = if (mode == StatsMode.MONTHLY) selectedMonth else selectedYear

    val periodEntries = remember(entries, mode, selectedPeriodKey, zone) {
        entries.filter {
            val key = if (mode == StatsMode.MONTHLY) {
                monthKeyOf(it.epochMillis, zone)
            } else {
                yearKeyOf(it.epochMillis, zone)
            }
            key == selectedPeriodKey
        }
    }
    val statEntries = remember(periodEntries) {
        periodEntries.filter { !it.isTransfer && it.kind != LedgerRepository.KIND_NEEDS_REVIEW }
    }
    val transferCount = periodEntries.count { it.isTransfer }
    val expenseCents = statEntries.filter { !it.isIncome }.sumOf { it.amountCents }
    val incomeCents = statEntries.filter { it.isIncome }.sumOf { it.amountCents }

    val palette = AkChartPalette.colors
    val breakdowns = remember(statEntries, palette) { aggregateExpenseByTopCategory(statEntries, palette) }
    val tagBreakdowns = remember(statEntries, palette) { aggregateExpenseByTag(statEntries, palette) }
    val shares = remember(breakdowns) { allocateDisplayPercents(breakdowns.map { it.totalCents }) }
    val slices = remember(breakdowns) {
        breakdowns.map { b -> Slice(label = b.topCategory, value = b.totalCents / 100f, color = b.color) }
    }
    val topExpenses = remember(statEntries) {
        statEntries.filter { !it.isIncome && it.amountCents > 0L }
            .sortedByDescending { it.amountCents }
            .take(5)
    }
    val periodComparison = remember(entries, mode, selectedPeriodKey, timeZoneId) {
        computePeriodComparison(entries, mode, selectedPeriodKey, timeZoneId)
    }

    val foodIndex = breakdowns.indexOfFirst { it.topCategory == "餐饮" }
    val foodShare = shares.getOrNull(foodIndex)?.let(::positiveShare)
        ?: shareLabel(periodComparison.foodExpenseCents, periodComparison.currentExpenseCents)

    val enabledAccounts = remember(accounts) { accounts.filter { it.enabled } }

    val periodOptions = if (mode == StatsMode.MONTHLY) months else years
    var open by remember(mode) { mutableStateOf(false) }
    fun selectPeriod(index: Int) {
        val key = periodOptions.getOrNull(index) ?: return
        if (mode == StatsMode.MONTHLY) selectedMonth = key else selectedYear = key
        expandedCategory = null
        selectedBarIndex = null
        selectedTrendIndex = null
        selectedBalanceIndex = null
        open = false
    }
    Column(modifier.statusBarsPadding().verticalScroll(rememberScrollState())) {
        Column(Modifier.fillMaxWidth().padding(top = AkSpace.md)) {
            val index = periodOptions.indexOf(selectedPeriodKey)
            val date = if (mode == StatsMode.MONTHLY) {
                val ym = YearMonth.parse(selectedPeriodKey)
                "${ym.year}年${ym.monthValue}月"
            } else "${selectedPeriodKey}年"
            val measurer = rememberTextMeasurer()
            val density = LocalDensity.current

            val modeSwitch: @Composable () -> Unit = {
                Row(Modifier.background(Ak.PanelHigh, AkLayout.segment)) {
                    StatsMode.entries.forEach { m ->
                        val selected = mode == m
                        Box(
                            Modifier
                                .background(akChipBackground(selected), AkLayout.segment)
                                .selectable(selected) {
                                    mode = m
                                    selectedBarIndex = null
                                    expandedCategory = null
                                    selectedBalanceIndex = null
                                }
                                .sizeIn(minWidth = AkLayout.touch, minHeight = AkLayout.touch)
                                .padding(horizontal = AkSpace.md),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(m.label, color = akChipText(selected), style = AkType.control, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
            val periodStepper: @Composable (Modifier) -> Unit = { stepperMod ->
                Row(
                    stepperMod.background(Ak.Panel, AkLayout.segment),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Box(
                        Modifier
                            .sizeIn(minWidth = AkLayout.touch, minHeight = AkLayout.touch)
                            .pressBounce(enabled = index < periodOptions.lastIndex) { selectPeriod(index + 1) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            AppIcons.ChevronLeft,
                            "上一周期",
                            Modifier.size(18.dp),
                            tint = if (index < periodOptions.lastIndex) Ak.Text else Ak.TextDim.copy(alpha = .45f),
                        )
                    }
                    Box(
                        Modifier
                            .pressBounce { open = !open }
                            .sizeIn(minWidth = AkLayout.touch, minHeight = AkLayout.touch)
                            .padding(horizontal = AkSpace.xs),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(date, style = AkType.control, color = Ak.Text, maxLines = 1, softWrap = false)
                    }
                    Box(
                        Modifier
                            .sizeIn(minWidth = AkLayout.touch, minHeight = AkLayout.touch)
                            .pressBounce(enabled = index > 0) { selectPeriod(index - 1) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            AppIcons.ChevronRight,
                            "下一周期",
                            Modifier.size(18.dp),
                            tint = if (index > 0) Ak.Text else Ak.TextDim.copy(alpha = .45f),
                        )
                    }
                }
            }
            val aiButton: @Composable (Boolean) -> Unit = { iconOnly ->
                if (onOpenRangeAnalysis != null) {
                    Row(
                        Modifier
                            .background(Ak.accentGlow, AkLayout.segment)
                            .pressBounce(onClick = onOpenRangeAnalysis)
                            .sizeIn(minHeight = AkLayout.touch, minWidth = AkLayout.touch)
                            .padding(horizontal = if (iconOnly) AkSpace.sm else AkSpace.md),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(AppIcons.Sparkles, if (iconOnly) "AI 助手" else null, Modifier.size(18.dp), tint = Ak.accentText)
                        if (!iconOnly) {
                            Spacer(Modifier.width(AkSpace.xs))
                            Text("AI 助手", color = Ak.accentText, style = AkType.control, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            // 顶栏自适应（§5.2）：先收纳 AI 为无障碍图标，再将周期步进器独立成行并保留四位年份，全程 >= 48dp 触区
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = AkLayout.pagePadding)) {
                val touchPx = with(density) { AkLayout.touch.roundToPx() }
                val padMdPx = with(density) { AkSpace.md.roundToPx() }
                val gapPx = with(density) { AkSpace.sm.roundToPx() }
                val modeW = StatsMode.entries.sumOf { maxOf(touchPx, measurer.measure(it.label, AkType.control).size.width + padMdPx * 2) }
                val dateW = maxOf(touchPx, measurer.measure(date, AkType.control).size.width + with(density) { AkSpace.sm.roundToPx() })
                val stepperW = touchPx * 2 + dateW
                val aiFullW = if (onOpenRangeAnalysis != null) {
                    maxOf(touchPx, measurer.measure("AI 助手", AkType.control).size.width + with(density) { (18.dp + AkSpace.xs + AkSpace.md * 2).roundToPx() })
                } else 0
                val aiIconW = if (onOpenRangeAnalysis != null) touchPx else 0
                val gapCount = if (onOpenRangeAnalysis != null) 2 else 1
                val fitsFullSingleRow = modeW + stepperW + aiFullW + gapPx * gapCount <= constraints.maxWidth
                val fitsCompactAiSingleRow = modeW + stepperW + aiIconW + gapPx * gapCount <= constraints.maxWidth

                if (fitsFullSingleRow) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        modeSwitch()
                        periodStepper(Modifier)
                        aiButton(false)
                    }
                } else if (fitsCompactAiSingleRow) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        modeSwitch()
                        periodStepper(Modifier)
                        aiButton(true)
                    }
                } else {
                    Column(
                        Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(AkSpace.sm),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            modeSwitch()
                            aiButton(true)
                        }
                        periodStepper(Modifier.fillMaxWidth())
                    }
                }
            }
            AkExpandableVisibility(open) {
                Row(Modifier.padding(horizontal = AkLayout.pagePadding).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(AkSpace.sm)) {
                    periodOptions.forEachIndexed { i, key ->
                        FilterChip(selected = i == index, onClick = { selectPeriod(i) }, label = { Text(key) })
                    }
                }
            }

            Spacer(Modifier.height(AkSpace.lg))

            // ------------------------------------------------ 当期收支大数字汇总（无框直铺画布）
            Column(Modifier.fillMaxWidth().padding(horizontal = AkLayout.pagePadding)) {
                PeriodSummary(expenseCents, incomeCents)
                if (periodComparison.hasPrevComparison || periodComparison.foodExpenseCents > 0) {
                    Spacer(Modifier.height(AkSpace.md))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (periodComparison.hasPrevComparison) {
                            val delta = periodComparison.deltaCents
                            val pctAbs = String.format(Locale.CHINA, "%.1f", abs(periodComparison.deltaPercent ?: 0.0))
                            val prefix = if (mode == StatsMode.MONTHLY) "较上月" else "较上年"
                            val (deltaText, deltaColor) = when {
                                delta < 0L -> "$prefix ${AK_MINUS}$pctAbs%（少花 ${formatCurrencyUnsigned(abs(delta))}）" to Ak.Income
                                delta > 0L -> "$prefix +$pctAbs%（多花 ${formatCurrencyUnsigned(delta)}）" to Ak.Expense
                                else -> "$prefix 0.0%（持平）" to Ak.TextDim
                            }
                            Text(
                                text = deltaText,
                                color = deltaColor,
                                style = AkType.metaStrong,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                        if (periodComparison.foodExpenseCents > 0) {
                            if (periodComparison.hasPrevComparison) Spacer(Modifier.width(AkSpace.sm))
                            Text(
                                text = "餐饮占比 $foodShare",
                                color = Ak.TextDim,
                                style = AkType.meta,
                            )
                        }
                    }
                }
                if (transferCount > 0) {
                    Spacer(Modifier.height(AkSpace.sm))
                    Text(
                        "已排除 $transferCount 笔内部转账，避免同一笔钱被算两次",
                        color = Ak.TextDim,
                        style = AkType.meta,
                    )
                }
            }

            Spacer(Modifier.height(AkSpace.lg))
            AkLine()
            Spacer(Modifier.height(AkSpace.xl))

            // ------------------------------------------------ 每日支出 / 各月支出柱图（画布直铺）
            Column(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(horizontal = AkLayout.pagePadding)) {
                    StatsHeader(
                        title = if (mode == StatsMode.MONTHLY) "每日支出" else "各月支出",
                    )
                }
                Spacer(Modifier.height(AkSpace.sm))
                val barData = remember(statEntries, mode, selectedPeriodKey, zone) {
                    if (mode == StatsMode.MONTHLY) {
                        val ym = runCatching { YearMonth.parse(selectedPeriodKey) }.getOrNull()
                        val days = ym?.lengthOfMonth() ?: 31
                        val monthNum = ym?.monthValue
                        val byDay = statEntries.filter { !it.isIncome }
                            .groupBy { dayKeyOf(it.epochMillis, zone).takeLast(2) }
                        (1..days).map { day ->
                            val key = String.format(Locale.CHINA, "%02d", day)
                            val dayList = byDay[key].orEmpty()
                            BarDatum(
                                label = day.toString(),
                                value = dayList.sumOf { it.amountCents } / 100f,
                                detailLabel = if (monthNum != null) "${monthNum}月${day}日" else "${day}日",
                                count = dayList.size,
                            )
                        }
                    } else {
                        val byMonth = statEntries.filter { !it.isIncome }
                            .groupBy { monthKeyOf(it.epochMillis, zone).takeLast(2) }
                        (1..12).map { m ->
                            val key = String.format(Locale.CHINA, "%02d", m)
                            val mList = byMonth[key].orEmpty()
                            BarDatum(
                                label = "${m}月",
                                value = mList.sumOf { it.amountCents } / 100f,
                                detailLabel = "$selectedPeriodKey-$key",
                                count = mList.size,
                            )
                        }
                    }
                }
                val safeBarIdx = selectedBarIndex?.takeIf { it in barData.indices }
                val activeDays = barData.count { it.value > 0f }
                val peakDatum = barData.maxByOrNull { it.value }?.takeIf { it.value > 0f }

                // 数值明细带：点任意柱子或长按横拖显示当天/当月精确金额与笔数；默认显示峰值与均值
                AkTonalBand(
                    topDivider = false,
                    bottomDivider = false,
                    horizontalPadding = AkLayout.pagePadding,
                    verticalPadding = AkSpace.sm,
                ) {
                    if (safeBarIdx != null) {
                        val d = barData[safeBarIdx]
                        val cents = kotlin.math.round(d.value * 100f).toLong()
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${d.detailLabel}：${formatCurrencyUnsigned(cents)}（${d.count} 笔）",
                                color = Ak.Text,
                                style = AkType.metaStrong,
                                fontWeight = FontWeight.SemiBold,
                            )
                            val clearInteraction = remember { MutableInteractionSource() }
                            Text(
                                "看均值",
                                color = Ak.accentText,
                                style = AkType.metaStrong,
                                modifier = Modifier.clickable(
                                    interactionSource = clearInteraction,
                                    indication = null,
                                ) { selectedBarIndex = null },
                            )
                        }
                    } else if (peakDatum != null) {
                        val peakCents = kotlin.math.round(peakDatum.value * 100f).toLong()
                        val avgCents = if (activeDays > 0) expenseCents / activeDays else 0L
                        Text(
                            "最高 ${peakDatum.detailLabel} ${formatCurrencyUnsigned(peakCents)} · " +
                                "${if (mode == StatsMode.MONTHLY) "有消费日均" else "有消费月均"} ${formatCurrencyUnsigned(avgCents)}",
                            color = Ak.TextDim,
                            style = AkType.meta,
                        )
                    } else {
                        Text("该周期暂无支出记录", color = Ak.TextFaint, style = AkType.meta)
                    }
                }

                Spacer(Modifier.height(AkSpace.md))
                BarChart(
                    data = barData,
                    barColor = Ak.accent,
                    selectedIndex = safeBarIdx,
                    onSelect = { idx ->
                        selectedBarIndex = idx
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = AkLayout.pagePadding)
                        .height(172.dp),
                )
            }

            Spacer(Modifier.height(AkSpace.xl))
            AkLine()
            Spacer(Modifier.height(AkSpace.xl))

            // ------------------------------------------------ 分类占比（画布直铺：居中圆环 + 唯一明细列表）
            Column(Modifier.fillMaxWidth().padding(horizontal = AkLayout.pagePadding)) {
                StatsHeader(title = "分类占比（仅支出）")
                Spacer(Modifier.height(AkSpace.md))
                if (breakdowns.isEmpty()) {
                    AkEmpty("该周期没有支出")
                } else {
                    val selected = breakdowns.indexOfFirst { it.topCategory == expandedCategory }.takeIf { it >= 0 }
                    fun toggle(index: Int) {
                        expandedCategory = if (selected == index) null else breakdowns[index].topCategory
                    }
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        androidx.compose.runtime.key(selectedPeriodKey) {
                            DonutChart(slices, Modifier.size(172.dp).testTag("expenseRing"), selected, ::toggle)
                        }
                        val group = selected?.let { breakdowns[it] }
                        val amount = formatCurrencyUnsigned(group?.totalCents ?: expenseCents)
                        val ringStyle = AkType.rowAmount
                        val fits = measurer.measure(amount, ringStyle).size.width <= with(density) { 108.dp.toPx() }
                        Column(
                            Modifier.width(108.dp).testTag("ringSummary"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                group?.topCategory ?: "总支出",
                                style = AkType.meta,
                                color = Ak.TextDim,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (fits) Text(amount, style = ringStyle, color = Ak.Text, maxLines = 1, softWrap = false)
                            if (selected != null) Text("${positiveShare(shares[selected])}", style = AkType.meta, color = Ak.TextDim)
                        }
                        if (!fits) Text(amount, Modifier.padding(top = 176.dp), style = ringStyle, color = Ak.Text)
                    }
                    Spacer(Modifier.height(AkSpace.md))
                    breakdowns.forEachIndexed { i, group ->
                        val active = selected == i
                        val children = group.subCategories
                        val fraction = if (expenseCents > 0L) group.totalCents.toFloat() / expenseCents else 0f
                        // 选中展开时把主行与二级明细合并为单一连续微明度块，且保持图标列严格对齐（不内缩跳动）
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .background(if (active) Ak.PanelHigh else Color.Transparent, AkLayout.segment),
                        ) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .selectable(active) { toggle(i) }
                                    .sizeIn(minHeight = AkLayout.touch)
                                    .padding(vertical = AkSpace.sm),
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CategoryIconBadge(group.topCategory, 32.dp)
                                    Spacer(Modifier.width(AkSpace.sm))
                                    Text(group.topCategory, Modifier.weight(1f), color = Ak.Text, style = AkType.bodyStrong)
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(formatCurrencyUnsigned(group.totalCents), color = Ak.Text, style = AkType.rowAmount)
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Box(Modifier.size(AkSpace.sm).background(group.color, RoundedCornerShape(3.dp)))
                                            Text(" ${positiveShare(shares[i])}", color = Ak.TextDim, style = AkType.meta)
                                        }
                                    }
                                    Box(Modifier.width(AkSpace.xl), contentAlignment = Alignment.CenterEnd) {
                                        if (children.isNotEmpty()) AkDisclosure(active)
                                    }
                                }
                                Spacer(Modifier.height(AkSpace.xs))
                                AkProgress(fraction = fraction, color = group.color)
                            }
                            AkExpandableVisibility(active && children.isNotEmpty()) {
                                val subShares = remember(children) { allocateDisplayPercents(children.map { it.second }) }
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(start = 40.dp, end = AkSpace.xl, bottom = AkSpace.md),
                                    verticalArrangement = Arrangement.spacedBy(AkSpace.sm),
                                ) {
                                    AkLine()
                                    children.forEachIndexed { j, (name, cents) ->
                                        Row(Modifier.fillMaxWidth()) {
                                            Text(name, Modifier.weight(1f), color = Ak.TextDim, style = AkType.meta)
                                            Text("${formatCurrencyUnsigned(cents)} · ${positiveShare(subShares[j])}", color = Ak.Text, style = AkType.metaStrong)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ------------------------------------------------ 自定义标签支出统计（有打标签时自动出现，画布直铺）
            if (tagBreakdowns.isNotEmpty()) {
                Spacer(Modifier.height(AkSpace.xl))
                AkLine()
                Spacer(Modifier.height(AkSpace.xl))
                Column(Modifier.fillMaxWidth().padding(horizontal = AkLayout.pagePadding)) {
                    StatsHeader(title = "标签支出")
                    Spacer(Modifier.height(AkSpace.xs))
                    Text(
                        "按自定义 #标签 汇总（单笔带多个标签时分别计入）",
                        color = Ak.TextFaint,
                        style = AkType.meta,
                    )
                    Spacer(Modifier.height(AkSpace.md))
                    val maxTagCents = tagBreakdowns.maxOf { it.totalCents }.coerceAtLeast(1L)
                    tagBreakdowns.forEach { tb ->
                        Column(Modifier.padding(vertical = AkSpace.xs)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "#${tb.tag}（${tb.count} 笔）",
                                    color = Ak.Text,
                                    style = AkType.bodyStrong,
                                )
                                Text(
                                    formatCurrencyUnsigned(tb.totalCents),
                                    color = Ak.Expense,
                                    style = AkType.rowAmount,
                                )
                            }
                            Spacer(Modifier.height(AkSpace.xs))
                            AkProgress(
                                fraction = tb.totalCents.toFloat() / maxTagCents,
                                color = tb.color,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(AkSpace.xl))
            AkLine()
            Spacer(Modifier.height(AkSpace.xl))

            // ------------------------------------------------ 近 6 / 12 个月收支趋势对比柱图（画布直铺）
            Column(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = AkLayout.pagePadding),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatsHeader(title = "收支趋势")
                    Row(horizontalArrangement = Arrangement.spacedBy(AkSpace.sm)) {
                        listOf(6, 12).forEach { n ->
                            val sel = trendMonths == n
                            val interaction = remember { MutableInteractionSource() }
                            Box(
                                Modifier
                                    .background(akChipBackground(sel), AkLayout.segment)
                                    .selectable(selected = sel, interactionSource = interaction, indication = null) {
                                        trendMonths = n
                                        selectedTrendIndex = null
                                    }
                                    .sizeIn(minWidth = AkLayout.touch, minHeight = AkLayout.touch)
                                    .padding(horizontal = AkSpace.sm),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("近${n}月", color = akChipText(sel), style = AkType.metaStrong)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(AkSpace.sm))
                Row(
                    Modifier.padding(horizontal = AkLayout.pagePadding),
                    horizontalArrangement = Arrangement.spacedBy(AkSpace.md),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(AkSpace.sm).background(Ak.Income, RoundedCornerShape(2.dp)))
                        Spacer(Modifier.width(AkSpace.xs))
                        Text("月收入", color = Ak.TextDim, style = AkType.meta)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(AkSpace.sm).background(Ak.Expense, RoundedCornerShape(2.dp)))
                        Spacer(Modifier.width(AkSpace.xs))
                        Text("月支出", color = Ak.TextDim, style = AkType.meta)
                    }
                }
                Spacer(Modifier.height(AkSpace.sm))
                val trendData = remember(entries, selectedMonth, trendMonths, timeZoneId) {
                    buildMonthlyTrendData(entries, selectedMonth, trendMonths, timeZoneId)
                }
                val defaultTrendIdx = remember(trendData) {
                    trendData.indexOfLast { it.income > 0f || it.expense > 0f }
                        .takeIf { it >= 0 } ?: trendData.lastIndex
                }
                val activeTrendIdx = (selectedTrendIndex ?: defaultTrendIdx).coerceIn(0, trendData.lastIndex.coerceAtLeast(0))

                if (trendData.isNotEmpty()) {
                    val active = trendData[activeTrendIdx]
                    val incCents = kotlin.math.round(active.income * 100f).toLong()
                    val expCents = kotlin.math.round(active.expense * 100f).toLong()
                    val netCents = incCents - expCents
                    AkTonalBand(
                        topDivider = false,
                        bottomDivider = false,
                        horizontalPadding = AkLayout.pagePadding,
                        verticalPadding = AkSpace.sm,
                    ) {
                        Text(
                            active.periodKey,
                            color = Ak.Text,
                            style = AkType.metaStrong,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(AkSpace.xs))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("收 ${formatSignedYuan(incCents, true)}", color = Ak.Income, style = AkType.metaStrong)
                            Text("支 ${formatSignedYuan(expCents, false)}", color = Ak.Expense, style = AkType.metaStrong)
                            Text(
                                "净 ${formatSignedNetYuan(netCents)}",
                                color = Ak.Text,
                                style = AkType.metaStrong,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Spacer(Modifier.height(AkSpace.md))
                }

                DualBarChart(
                    data = trendData,
                    selectedIndex = activeTrendIdx,
                    onSelect = { selectedTrendIndex = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = AkLayout.pagePadding)
                        .height(172.dp),
                )

                if (trendData.isNotEmpty()) {
                    Spacer(Modifier.height(AkSpace.sm))
                    val tableToggleInteraction = remember { MutableInteractionSource() }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = AkLayout.pagePadding)
                            .clickable(interactionSource = tableToggleInteraction, indication = null) {
                                showTrendTable = !showTrendTable
                            }
                            .sizeIn(minHeight = AkLayout.touch),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (showTrendTable) "收起各月明细" else "展开各月精确数额",
                            color = Ak.accentText,
                            style = AkType.metaStrong,
                        )
                        AkDisclosure(showTrendTable)
                    }
                    AkExpandableVisibility(showTrendTable) {
                        AkTonalBand(
                            topDivider = true,
                            bottomDivider = true,
                            horizontalPadding = AkLayout.pagePadding,
                            verticalPadding = AkSpace.sm,
                        ) {
                            Row(Modifier.fillMaxWidth()) {
                                Text("月份", color = Ak.TextFaint, style = AkType.meta, modifier = Modifier.weight(1.1f))
                                Text("月收入", color = Ak.TextFaint, style = AkType.meta, modifier = Modifier.weight(1f))
                                Text("月支出", color = Ak.TextFaint, style = AkType.meta, modifier = Modifier.weight(1f))
                                Text("月结余", color = Ak.TextFaint, style = AkType.meta, modifier = Modifier.weight(1f))
                            }
                            Spacer(Modifier.height(AkSpace.xs))
                            AkLine()
                            Spacer(Modifier.height(AkSpace.xs))
                            trendData.reversed().forEach { row ->
                                val ic = kotlin.math.round(row.income * 100f).toLong()
                                val ec = kotlin.math.round(row.expense * 100f).toLong()
                                val nc = ic - ec
                                Row(Modifier.fillMaxWidth().padding(vertical = AkSpace.xs)) {
                                    Text(row.periodKey, color = Ak.Text, style = AkType.meta, modifier = Modifier.weight(1.1f))
                                    Text("+${formatAbsYuan(ic)}", color = Ak.Income, style = AkType.meta, modifier = Modifier.weight(1f))
                                    Text("${AK_MINUS}${formatAbsYuan(ec)}", color = Ak.Expense, style = AkType.meta, modifier = Modifier.weight(1f))
                                    Text(
                                        "${if (nc >= 0) "+" else AK_MINUS}${formatAbsYuan(nc)}",
                                        color = Ak.Text,
                                        style = AkType.meta,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(AkSpace.xl))
            AkLine()
            Spacer(Modifier.height(AkSpace.xl))

            // ------------------------------------------------ 支出 Top 排行（画布直铺）
            Column(Modifier.fillMaxWidth().padding(horizontal = AkLayout.pagePadding)) {
                StatsHeader(title = "支出排行")
                Spacer(Modifier.height(AkSpace.sm))
                if (topExpenses.isEmpty()) {
                    AkEmpty("暂无大额支出记录")
                } else {
                    topExpenses.forEachIndexed { idx, e ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = AkSpace.sm),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                "${idx + 1}",
                                color = if (idx == 0) Ak.accentText else Ak.TextFaint,
                                style = AkType.bodyStrong,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.width(AkSpace.xl),
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    e.merchant,
                                    color = Ak.Text,
                                    style = AkType.bodyStrong,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(AkSpace.xs))
                                Text(
                                    buildString {
                                        append(e.timeText.take(10))
                                        append(" · ")
                                        append(e.category.ifBlank { "其他" })
                                        if (e.tags.isNotEmpty()) {
                                            append(" · ")
                                            append(e.tags.joinToString(" ") { "#$it" })
                                        }
                                    },
                                    color = Ak.TextFaint,
                                    style = AkType.meta,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.width(AkSpace.sm))
                            AkFormattedAmount(
                                cents = e.amountCents,
                                role = AkAmountRole.DENSE_ROW,
                                signMode = AkAmountSignMode.EXPENSE,
                                color = Ak.Expense,
                            )
                        }
                        if (idx < topExpenses.lastIndex) AkInsetDivider(startIndent = AkSpace.xl, endIndent = 0.dp)
                    }
                }
            }

            Spacer(Modifier.height(AkSpace.xl))
            AkLine()
            Spacer(Modifier.height(AkSpace.xl))

            // ------------------------------------------------ 余额趋势（画布直铺）
            Column(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(horizontal = AkLayout.pagePadding)) {
                    StatsHeader(title = "余额趋势")
                    Spacer(Modifier.height(AkSpace.sm))

                    // 多账户时支持在「总资产」和各个独立账户之间切换
                    if (enabledAccounts.size > 1) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                        ) {
                            val allSel = balanceAccountId == null
                            val allInter = remember { MutableInteractionSource() }
                            Box(
                                Modifier
                                    .background(akChipBackground(allSel), AkLayout.segment)
                                    .selectable(selected = allSel, interactionSource = allInter, indication = null) {
                                        balanceAccountId = null
                                        selectedBalanceIndex = null
                                    }
                                    .sizeIn(minWidth = AkLayout.touch, minHeight = AkLayout.touch)
                                    .padding(horizontal = AkSpace.sm),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("总资产", color = akChipText(allSel), style = AkType.metaStrong)
                            }
                            enabledAccounts.forEach { acc ->
                                val sel = balanceAccountId == acc.id
                                val inter = remember { MutableInteractionSource() }
                                Box(
                                    Modifier
                                        .background(akChipBackground(sel), AkLayout.segment)
                                        .selectable(selected = sel, interactionSource = inter, indication = null) {
                                            balanceAccountId = acc.id
                                            selectedBalanceIndex = null
                                        }
                                        .sizeIn(minWidth = AkLayout.touch, minHeight = AkLayout.touch)
                                        .padding(horizontal = AkSpace.sm),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(acc.name, color = akChipText(sel), style = AkType.metaStrong)
                                }
                            }
                        }
                        Spacer(Modifier.height(AkSpace.sm))
                    }
                }

                val balanceSeries = remember(
                    entries, enabledAccounts, accountBalances,
                    balanceAccountId, mode, selectedPeriodKey, timeZoneId,
                ) {
                    buildBalanceTrendSeries(
                        allEntries = entries,
                        accounts = enabledAccounts,
                        accountBalances = accountBalances,
                        selectedAccountId = balanceAccountId,
                        mode = mode,
                        selectedPeriodKey = selectedPeriodKey,
                        timeZoneId = timeZoneId,
                    )
                }

                Text(
                    balanceSeries.sourceHint,
                    color = Ak.TextFaint,
                    style = AkType.meta,
                    modifier = Modifier.padding(horizontal = AkLayout.pagePadding),
                )
                Spacer(Modifier.height(AkSpace.sm))

                if (balanceSeries.points.size >= 2) {
                    val delta = balanceSeries.deltaCents
                    AkTonalBand(
                        topDivider = false,
                        bottomDivider = false,
                        horizontalPadding = AkLayout.pagePadding,
                        verticalPadding = AkSpace.sm,
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(AkSpace.md),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("期初余额", color = Ak.TextFaint, style = AkType.meta)
                                Spacer(Modifier.height(AkSpace.xs))
                                Text(
                                    formatCurrencyUnsigned(balanceSeries.startCents),
                                    color = Ak.Text,
                                    style = AkType.rowAmount,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Column(Modifier.weight(1f)) {
                                Text("期末余额", color = Ak.TextFaint, style = AkType.meta)
                                Spacer(Modifier.height(AkSpace.xs))
                                Text(
                                    formatCurrencyUnsigned(balanceSeries.endCents),
                                    color = Ak.Text,
                                    style = AkType.rowAmount,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Column(Modifier.weight(1f)) {
                                Text("净变化", color = Ak.TextFaint, style = AkType.meta)
                                Spacer(Modifier.height(AkSpace.xs))
                                Text(
                                    formatSignedNetYuan(delta),
                                    color = if (delta >= 0L) Ak.Income else Ak.Expense,
                                    style = AkType.rowAmount,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(AkSpace.sm))

                    val activeBalIdx = (selectedBalanceIndex ?: balanceSeries.points.lastIndex)
                        .coerceIn(0, balanceSeries.points.lastIndex)
                    val selPt = balanceSeries.points[activeBalIdx]
                    val selCents = kotlin.math.round(selPt.value * 100f).toLong()
                    val stepDelta = if (activeBalIdx > 0) {
                        selCents - kotlin.math.round(balanceSeries.points[activeBalIdx - 1].value * 100f).toLong()
                    } else {
                        null
                    }
                    Text(
                        buildString {
                            append("节点 ${selPt.detailLabel}：${formatCurrencyUnsigned(selCents)}")
                            if (stepDelta != null) {
                                append("（较前点 ")
                                append(formatSignedNetYuan(stepDelta))
                                append("）")
                            }
                        },
                        color = Ak.TextDim,
                        style = AkType.meta,
                        modifier = Modifier.padding(horizontal = AkLayout.pagePadding),
                    )
                    Spacer(Modifier.height(AkSpace.sm))

                    BalanceLineChart(
                        points = balanceSeries.points,
                        lineColor = Ak.accent,
                        selectedIndex = activeBalIdx,
                        onSelect = { selectedBalanceIndex = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = AkLayout.pagePadding)
                            .height(168.dp),
                    )

                    Spacer(Modifier.height(AkSpace.sm))
                    Text(
                        "区间：最低 ${formatCurrencyUnsigned(balanceSeries.minCents)} ~ 最高 ${formatCurrencyUnsigned(balanceSeries.maxCents)}",
                        color = Ak.TextDim,
                        style = AkType.meta,
                        modifier = Modifier.padding(horizontal = AkLayout.pagePadding),
                    )
                } else {
                    BalanceLineChart(
                        points = balanceSeries.points,
                        lineColor = Ak.accent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = AkLayout.pagePadding)
                            .height(120.dp),
                    )
                }
            }

            if (onGenerateAiInsight != null || aiInsight != null || aiInsightError != null) {
                Spacer(Modifier.height(AkSpace.xl))
                val matchingInsight = if (aiInsightPeriodKey.isBlank() || aiInsightPeriodKey == selectedPeriodKey) {
                    aiInsight
                } else {
                    null
                }
                val matchingError = if (aiInsightPeriodKey.isBlank() || aiInsightPeriodKey == selectedPeriodKey) {
                    aiInsightError
                } else {
                    null
                }
                val clipboard = LocalClipboardManager.current
                var showEvidence by remember(matchingInsight) { mutableStateOf(false) }
                // 本页唯一克制焦点块：明确区分「AI 点评建议」与上方客观财务报表
                AkFocusBlock(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = AkLayout.pagePadding),
                    tone = Ak.accent,
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatsHeader("AI 消费洞察")
                        if (onOpenRangeAnalysis != null) {
                            TextButton(onClick = onOpenRangeAnalysis) {
                                Text("自定义时段 ›", color = Ak.accentText, style = AkType.metaStrong)
                            }
                        }
                    }
                    Spacer(Modifier.height(AkSpace.xs))
                    Text(
                        "仅发送本期脱敏分类/商户汇总数据（不含原始通知、卡号与密码），支持 Gemini 及 DeepSeek/千问/OpenAI 等兼容模型。",
                        color = Ak.TextDim,
                        style = AkType.meta,
                    )
                    Spacer(Modifier.height(AkSpace.md))

                    if (!geminiConfigured && matchingInsight == null) {
                        Text(
                            "尚未配置大模型 API Key，当前保持 100% 纯离线统计。",
                            color = Ak.TextFaint,
                            style = AkType.body,
                        )
                        if (onOpenAiConfig != null) {
                            Spacer(Modifier.height(AkSpace.sm))
                            OutlinedButton(onClick = onOpenAiConfig) {
                                Text("去「我的」配置大模型 AI")
                            }
                        }
                    } else if (onGenerateAiInsight != null) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "当前模型：$geminiModel",
                                color = Ak.TextFaint,
                                style = AkType.meta,
                            )
                            Button(
                                onClick = {
                                    onGenerateAiInsight(
                                        selectedPeriodKey,
                                        mode == StatsMode.MONTHLY,
                                        periodEntries,
                                    )
                                },
                                enabled = !aiInsightLoading && statEntries.isNotEmpty(),
                            ) {
                                if (aiInsightLoading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                        color = Ak.onAccent,
                                    )
                                    Spacer(Modifier.width(AkSpace.sm))
                                    Text("分析中…")
                                } else {
                                    Text(if (matchingInsight != null) "重新生成洞察" else "生成本期 AI 洞察")
                                }
                            }
                        }
                    }

                    matchingError?.let { err ->
                        Spacer(Modifier.height(AkSpace.sm))
                        Text(err, color = Ak.Expense, style = AkType.body)
                    }

                    matchingInsight?.let { insight ->
                        Spacer(Modifier.height(AkSpace.md))
                        AkLine()
                        Spacer(Modifier.height(AkSpace.md))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                insight.headline,
                                color = Ak.Text,
                                style = AkType.bodyStrong,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(formatInsightForCopy(selectedPeriodKey, insight)))
                                    onCopiedInsight?.invoke()
                                },
                            ) {
                                Text("复制报告", color = Ak.accentText, style = AkType.metaStrong)
                            }
                        }
                        Spacer(Modifier.height(AkSpace.xs))
                        Text(
                            insight.summary,
                            color = Ak.TextDim,
                            style = AkType.body,
                        )
                        val hasEvidence = insight.highlights.isNotEmpty() ||
                            insight.warnings.isNotEmpty() ||
                            insight.suggestions.isNotEmpty()
                        if (hasEvidence) {
                            Spacer(Modifier.height(AkSpace.sm))
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { showEvidence = !showEvidence }
                                    .sizeIn(minHeight = AkLayout.touch),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    if (showEvidence) "收起详细依据" else "展开详细依据",
                                    color = Ak.accentText,
                                    style = AkType.control,
                                )
                                AkDisclosure(showEvidence)
                            }
                            AkExpandableVisibility(showEvidence) {
                                Column(Modifier.fillMaxWidth()) {
                                    if (insight.highlights.isNotEmpty()) {
                                        Spacer(Modifier.height(AkSpace.sm))
                                        Text("消费特点", color = Ak.accentText, style = AkType.metaStrong, fontWeight = FontWeight.SemiBold)
                                        Spacer(Modifier.height(AkSpace.xs))
                                        insight.highlights.forEach { item ->
                                            Text("· $item", color = Ak.Text, style = AkType.body)
                                        }
                                    }
                                    if (insight.warnings.isNotEmpty()) {
                                        Spacer(Modifier.height(AkSpace.sm))
                                        Text("留意提醒", color = Ak.Warning, style = AkType.metaStrong, fontWeight = FontWeight.SemiBold)
                                        Spacer(Modifier.height(AkSpace.xs))
                                        insight.warnings.forEach { item ->
                                            Text("· $item", color = Ak.Text, style = AkType.body)
                                        }
                                    }
                                    if (insight.suggestions.isNotEmpty()) {
                                        Spacer(Modifier.height(AkSpace.sm))
                                        Text("优化建议", color = Ak.Income, style = AkType.metaStrong, fontWeight = FontWeight.SemiBold)
                                        Spacer(Modifier.height(AkSpace.xs))
                                        insight.suggestions.forEach { item ->
                                            Text("· $item", color = Ak.Text, style = AkType.body)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(AkSpace.xl))
        }
    }
}

@Composable
private fun StatsHeader(title: String) {
    Text(title, color = Ak.Text, style = AkType.sectionTitle)
}

@Composable
private fun PeriodSummary(expense: Long, income: Long) {
    val net = income - expense
    AkSummaryColumns(
        listOf(
            AkSummaryMetric("支出", expense, AkAmountSignMode.UNSIGNED, Ak.Expense),
            AkSummaryMetric("收入", income, AkAmountSignMode.UNSIGNED, Ak.Income),
            AkSummaryMetric("结余", net, AkAmountSignMode.UNSIGNED, Ak.Text),
        ),
    )
}


private fun fmtYuan(cents: Long): String =
    String.format(Locale.CHINA, "%.2f", cents / 100.0)

internal fun formatInsightForCopy(
    periodLabel: String,
    insight: GeminiAssistant.SpendingInsight,
): String = buildString {
    if (periodLabel.isNotBlank()) appendLine("【AI 消费分析 · $periodLabel】")
    appendLine(insight.headline)
    appendLine(insight.summary)
    if (insight.highlights.isNotEmpty()) {
        appendLine("\n消费特点：")
        insight.highlights.forEach { appendLine("- $it") }
    }
    if (insight.warnings.isNotEmpty()) {
        appendLine("\n留意提醒：")
        insight.warnings.forEach { appendLine("- $it") }
    }
    if (insight.suggestions.isNotEmpty()) {
        appendLine("\n实用建议：")
        insight.suggestions.forEach { appendLine("- $it") }
    }
}.trim()
