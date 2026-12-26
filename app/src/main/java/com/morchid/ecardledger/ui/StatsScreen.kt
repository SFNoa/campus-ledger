package com.morchid.ecardledger.ui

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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

private val SLICE_COLORS = listOf(
    Color(0xFF1E88E5), Color(0xFF26A69A), Color(0xFFFF7043), Color(0xFFAB47BC),
    Color(0xFF66BB6A), Color(0xFFFFCA28), Color(0xFF8D6E63), Color(0xFF42A5F5),
    Color(0xFFEC407A), Color(0xFF78909C),
)

enum class StatsMode(val label: String, val latin: String) {
    MONTHLY("月度", "MONTHLY"),
    YEARLY("年度", "YEARLY"),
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
    val foodRatioPercent = if (currentExpense > 0L && foodExpense > 0L) {
        round(foodExpense.toDouble() * 100.0 / currentExpense.toDouble()).toInt().coerceIn(1, 100)
    } else {
        0
    }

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
internal fun aggregateExpenseByTopCategory(entries: List<LedgerEntry>): List<CategoryBreakdown> {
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
                color = SLICE_COLORS[index % SLICE_COLORS.size],
                subCategories = if (subs.size == 1 && subs.first().first == "未细分") emptyList() else subs,
            )
        }
}

/** 纯函数：按自定义标签汇总支出（一笔带多个标签时分别计入各自标签） */
internal fun aggregateExpenseByTag(entries: List<LedgerEntry>): List<TagBreakdown> {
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
                color = SLICE_COLORS[idx % SLICE_COLORS.size],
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
        Column(modifier) {
            if (showHero) HeroBanner(refs = heroImages, height = 118.dp)
            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Text("还没有数据，先同步一次", color = Ak.TextDim, fontSize = 13.sp)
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

    val breakdowns = remember(statEntries) { aggregateExpenseByTopCategory(statEntries) }
    val tagBreakdowns = remember(statEntries) { aggregateExpenseByTag(statEntries) }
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

    val enabledAccounts = remember(accounts) { accounts.filter { it.enabled } }

    Column(
        modifier.verticalScroll(rememberScrollState()),
    ) {
        if (showHero) {
            HeroBanner(refs = heroImages, height = 118.dp)
        }

        Column(Modifier.padding(12.dp)) {
            // ------------------------------------------------ 月度 / 年度切换
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Ak.Scrim)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatsMode.entries.forEach { m ->
                    val selected = mode == m
                    val interaction = remember { MutableInteractionSource() }
                    Box(
                        Modifier
                            .background(akChipBackground(selected))
                            .clickable(interactionSource = interaction, indication = null) {
                                mode = m
                                expandedCategory = null
                                selectedBarIndex = null
                                selectedBalanceIndex = null
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                m.label,
                                color = akChipText(selected),
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                m.latin,
                                color = if (selected) Ak.onAccent.copy(alpha = 0.6f) else Ak.TextFaint,
                                fontSize = 9.sp,
                                letterSpacing = 1.2.sp,
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                if (onOpenRangeAnalysis != null) {
                    val aiShortcutInteraction = remember { MutableInteractionSource() }
                    val aiPillShape = androidx.compose.foundation.shape.RoundedCornerShape(
                        if (Ak.isBrandStyle) 10.dp else 4.dp,
                    )
                    Box(
                        Modifier
                            .background(Ak.accentGlow, aiPillShape)
                            .border(1.dp, Ak.accentSoft, aiPillShape)
                            .clickable(
                                interactionSource = aiShortcutInteraction,
                                indication = null,
                                onClick = onOpenRangeAnalysis,
                            )
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            GeminiSparkle(size = 11.dp)
                            Spacer(Modifier.width(4.dp))
                            Text(
                                "AI 助手 ›",
                                color = Ak.accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // 周期列表选择
            val periodOptions = if (mode == StatsMode.MONTHLY) months else years
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                periodOptions.forEach { key ->
                    val selected = key == selectedPeriodKey
                    val interaction = remember { MutableInteractionSource() }
                    Box(
                        Modifier
                            .background(akChipBackground(selected))
                            .clickable(interactionSource = interaction, indication = null) {
                                if (mode == StatsMode.MONTHLY) selectedMonth = key else selectedYear = key
                                expandedCategory = null
                                selectedBarIndex = null
                                selectedTrendIndex = null
                                selectedBalanceIndex = null
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            key,
                            color = akChipText(selected),
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // ------------------------------------------------ 汇总卡
            AkPanel(tag = selectedPeriodKey.ifBlank { "STATS" }, accent = Ak.accent) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    SummaryItem("支出", expenseCents, Ak.Expense)
                    SummaryItem("收入", incomeCents, Ak.Income)
                    SummaryItem("结余", incomeCents - expenseCents, Ak.Text)
                }
                if (periodComparison.hasPrevComparison || periodComparison.foodRatioPercent > 0) {
                    Spacer(Modifier.height(7.dp))
                    AkLine()
                    Spacer(Modifier.height(5.dp))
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
                                delta < 0L -> "$prefix -$pctAbs%（少花 ¥${fmtYuan(abs(delta))}）" to Ak.Income
                                delta > 0L -> "$prefix +$pctAbs%（多花 ¥${fmtYuan(delta)}）" to Ak.Expense
                                else -> "$prefix 0.0%（持平）" to Ak.TextDim
                            }
                            Text(
                                text = deltaText,
                                color = deltaColor,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = TextStyle(fontFeatureSettings = AkTnumFeature),
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                        if (periodComparison.foodRatioPercent > 0) {
                            if (periodComparison.hasPrevComparison) Spacer(Modifier.width(8.dp))
                            Text(
                                text = "餐饮占比 ${periodComparison.foodRatioPercent}%",
                                color = Ak.TextDim,
                                fontSize = 11.sp,
                                style = TextStyle(fontFeatureSettings = AkTnumFeature),
                            )
                        }
                    }
                }
                if (transferCount > 0) {
                    Spacer(Modifier.height(10.dp))
                    AkLine()
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "已排除 $transferCount 笔内部转账，避免同一笔钱被算两次",
                        color = Ak.TextDim,
                        fontSize = 11.sp,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // ------------------------------------------------ 每日支出 / 各月支出柱图（带刻度 + 点选精确数额）
            AkPanel(tag = if (mode == StatsMode.MONTHLY) "DAILY" else "MONTHLY") {
                StatsHeader(
                    title = if (mode == StatsMode.MONTHLY) "每日支出" else "各月支出",
                    latin = if (mode == StatsMode.MONTHLY) "DAILY EXPENSE" else "MONTHLY EXPENSE",
                )
                Spacer(Modifier.height(8.dp))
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

                // 数值明细栏：点任意柱子显示当天/当月精确金额与笔数；默认显示峰值与均值
                Box(
                    Modifier
                        .fillMaxWidth()
                        .background(Ak.PanelHigh)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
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
                                "${d.detailLabel}：¥${fmtYuan(cents)}（${d.count} 笔）",
                                color = Ak.Text,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            val clearInteraction = remember { MutableInteractionSource() }
                            Text(
                                "看均值",
                                color = Ak.accent,
                                fontSize = 11.sp,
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
                            "最高 ${peakDatum.detailLabel} ¥${fmtYuan(peakCents)} · " +
                                "${if (mode == StatsMode.MONTHLY) "有消费日均" else "有消费月均"} ¥${fmtYuan(avgCents)}（点击柱子看精确数额）",
                            color = Ak.TextDim,
                            fontSize = 11.sp,
                        )
                    } else {
                        Text("该周期暂无支出记录", color = Ak.TextFaint, fontSize = 11.sp)
                    }
                }

                Spacer(Modifier.height(8.dp))
                BarChart(
                    data = barData,
                    barColor = Ak.accent,
                    selectedIndex = safeBarIdx,
                    onSelect = { idx ->
                        selectedBarIndex = if (selectedBarIndex == idx) null else idx
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(172.dp),
                )
            }

            Spacer(Modifier.height(14.dp))

            // ------------------------------------------------ 分类占比（一级聚拢 + 二级下钻）
            AkPanel(tag = "CATEGORY") {
                StatsHeader(title = "分类占比（仅支出）", latin = "DRILLDOWN")
                Spacer(Modifier.height(10.dp))
                if (breakdowns.isEmpty()) {
                    AkEmpty("该周期没有支出")
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DonutChart(
                            slices = slices,
                            modifier = Modifier
                                .size(140.dp)
                                .padding(6.dp),
                        )
                        Column(
                            Modifier
                                .weight(1f)
                                .padding(start = 10.dp),
                        ) {
                            breakdowns.take(6).forEach { b ->
                                val pct = if (expenseCents > 0L) (b.totalCents * 100 / expenseCents).toInt() else 0
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(vertical = 2.dp),
                                ) {
                                    Box(
                                        Modifier
                                            .size(9.dp)
                                            .background(b.color, RoundedCornerShape(2.dp)),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "${b.topCategory}  ${pct}%",
                                        color = Ak.Text,
                                        fontSize = 12.sp,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        fmtYuan(b.totalCents),
                                        color = Ak.TextDim,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    AkLine()
                    Spacer(Modifier.height(8.dp))
                    breakdowns.forEach { b ->
                        val fraction = if (expenseCents > 0L) b.totalCents.toFloat() / expenseCents else 0f
                        val hasSubs = b.subCategories.isNotEmpty()
                        val isExpanded = expandedCategory == b.topCategory
                        val interaction = remember { MutableInteractionSource() }
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable(
                                    enabled = hasSubs,
                                    interactionSource = interaction,
                                    indication = null,
                                ) {
                                    expandedCategory = if (isExpanded) null else b.topCategory
                                }
                                .padding(vertical = 5.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    b.topCategory + if (hasSubs) (if (isExpanded) " ▾" else " ▸") else "",
                                    color = Ak.Text,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    "¥${fmtYuan(b.totalCents)} · ${(fraction * 100).toInt()}%",
                                    color = Ak.TextDim,
                                    fontSize = 12.sp,
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            AkProgress(fraction = fraction, color = b.color)

                            // 二级分类下钻明细
                            if (isExpanded && hasSubs) {
                                Spacer(Modifier.height(6.dp))
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .background(Ak.PanelHigh)
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    b.subCategories.forEach { (sub, subCents) ->
                                        val subPct = if (b.totalCents > 0L) (subCents * 100 / b.totalCents).toInt() else 0
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text("↳ $sub", color = Ak.TextDim, fontSize = 11.sp)
                                            Text(
                                                "¥${fmtYuan(subCents)} ($subPct%)",
                                                color = Ak.Text,
                                                fontSize = 11.sp,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ------------------------------------------------ 自定义标签支出统计（有打标签时自动出现）
            if (tagBreakdowns.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                AkPanel(tag = "TAGS") {
                    StatsHeader(title = "标签支出", latin = "CUSTOM TAGS")
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "按自定义 #标签 汇总（单笔带多个标签时分别计入）",
                        color = Ak.TextFaint,
                        fontSize = 10.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    val maxTagCents = tagBreakdowns.maxOf { it.totalCents }.coerceAtLeast(1L)
                    tagBreakdowns.forEach { tb ->
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "#${tb.tag}（${tb.count} 笔）",
                                    color = Ak.Text,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    "¥${fmtYuan(tb.totalCents)}",
                                    color = Ak.Expense,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            Spacer(Modifier.height(3.dp))
                            AkProgress(
                                fraction = tb.totalCents.toFloat() / maxTagCents,
                                color = tb.color,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // ------------------------------------------------ 近 6 / 12 个月收支趋势对比柱图（带精确数额与可展开明细表）
            AkPanel(tag = "TREND") {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatsHeader(title = "收支趋势", latin = "CASHFLOW")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(6, 12).forEach { n ->
                            val sel = trendMonths == n
                            val interaction = remember { MutableInteractionSource() }
                            Box(
                                Modifier
                                    .background(akChipBackground(sel))
                                    .clickable(interactionSource = interaction, indication = null) {
                                        trendMonths = n
                                        selectedTrendIndex = null
                                    }
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            ) {
                                Text("近${n}月", color = akChipText(sel), fontSize = 11.sp)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).background(Ak.Income))
                        Spacer(Modifier.width(4.dp))
                        Text("月收入", color = Ak.TextDim, fontSize = 10.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).background(Ak.Expense))
                        Spacer(Modifier.width(4.dp))
                        Text("月支出", color = Ak.TextDim, fontSize = 10.sp)
                    }
                }
                Spacer(Modifier.height(8.dp))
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
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(Ak.PanelHigh)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                active.periodKey,
                                color = Ak.Text,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                "点击月份柱切换",
                                color = Ak.TextFaint,
                                fontSize = 10.sp,
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("收 +¥${fmtYuan(incCents)}", color = Ak.Income, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                            Text("支 -¥${fmtYuan(expCents)}", color = Ak.Expense, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "净 ${if (netCents >= 0) "+" else "-"}¥${fmtYuan(abs(netCents))}",
                                color = Ak.Text,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                DualBarChart(
                    data = trendData,
                    selectedIndex = activeTrendIdx,
                    onSelect = { selectedTrendIndex = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(172.dp),
                )

                if (trendData.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    val tableToggleInteraction = remember { MutableInteractionSource() }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(interactionSource = tableToggleInteraction, indication = null) {
                                showTrendTable = !showTrendTable
                            }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Text(
                            if (showTrendTable) "收起各月明细 ▴" else "展开各月精确数额 ▾",
                            color = Ak.accent,
                            fontSize = 11.sp,
                        )
                    }
                    if (showTrendTable) {
                        Spacer(Modifier.height(4.dp))
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .background(Ak.PanelHigh)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(Modifier.fillMaxWidth()) {
                                Text("月份", color = Ak.TextFaint, fontSize = 10.sp, modifier = Modifier.weight(1.1f))
                                Text("月收入", color = Ak.TextFaint, fontSize = 10.sp, modifier = Modifier.weight(1f))
                                Text("月支出", color = Ak.TextFaint, fontSize = 10.sp, modifier = Modifier.weight(1f))
                                Text("月结余", color = Ak.TextFaint, fontSize = 10.sp, modifier = Modifier.weight(1f))
                            }
                            AkLine()
                            trendData.reversed().forEach { row ->
                                val ic = kotlin.math.round(row.income * 100f).toLong()
                                val ec = kotlin.math.round(row.expense * 100f).toLong()
                                val nc = ic - ec
                                Row(Modifier.fillMaxWidth()) {
                                    Text(row.periodKey, color = Ak.Text, fontSize = 11.sp, modifier = Modifier.weight(1.1f))
                                    Text("+${fmtYuan(ic)}", color = Ak.Income, fontSize = 11.sp, modifier = Modifier.weight(1f))
                                    Text("-${fmtYuan(ec)}", color = Ak.Expense, fontSize = 11.sp, modifier = Modifier.weight(1f))
                                    Text(
                                        "${if (nc >= 0) "+" else "-"}${fmtYuan(abs(nc))}",
                                        color = Ak.Text,
                                        fontSize = 11.sp,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // ------------------------------------------------ 支出 Top 排行
            AkPanel(tag = "TOP 5") {
                StatsHeader(title = "支出排行", latin = "TOP EXPENSES")
                Spacer(Modifier.height(8.dp))
                if (topExpenses.isEmpty()) {
                    AkEmpty("暂无大额支出记录")
                } else {
                    topExpenses.forEachIndexed { idx, e ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${idx + 1}",
                                color = if (idx == 0) Ak.accent else Ak.TextFaint,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.width(20.dp),
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    e.merchant,
                                    color = Ak.Text,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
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
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "-¥${fmtYuan(e.amountCents)}",
                                color = Ak.Expense,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = TextStyle(fontFeatureSettings = AkTnumFeature),
                            )
                        }
                        if (idx < topExpenses.lastIndex) AkLine()
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // ------------------------------------------------ 余额趋势（支持总资产/各账户切换 + 坐标轴 + 期初期末与点选明细）
            AkPanel(tag = "BALANCE") {
                StatsHeader(title = "余额趋势", latin = "BALANCE TREND")
                Spacer(Modifier.height(6.dp))

                // 多账户时支持在「总资产」和各个独立账户之间切换
                if (enabledAccounts.size > 1) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val allSel = balanceAccountId == null
                        val allInter = remember { MutableInteractionSource() }
                        Box(
                            Modifier
                                .background(akChipBackground(allSel))
                                .clickable(interactionSource = allInter, indication = null) {
                                    balanceAccountId = null
                                    selectedBalanceIndex = null
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text("总资产", color = akChipText(allSel), fontSize = 11.sp)
                        }
                        enabledAccounts.forEach { acc ->
                            val sel = balanceAccountId == acc.id
                            val inter = remember { MutableInteractionSource() }
                            Box(
                                Modifier
                                    .background(akChipBackground(sel))
                                    .clickable(interactionSource = inter, indication = null) {
                                        balanceAccountId = acc.id
                                        selectedBalanceIndex = null
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text(acc.name, color = akChipText(sel), fontSize = 11.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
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
                    fontSize = 10.sp,
                )
                Spacer(Modifier.height(8.dp))

                if (balanceSeries.points.size >= 2) {
                    val delta = balanceSeries.deltaCents
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(Ak.PanelHigh)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text("期初余额", color = Ak.TextFaint, fontSize = 10.sp)
                            Text(
                                "¥${fmtYuan(balanceSeries.startCents)}",
                                color = Ak.Text,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = TextStyle(fontFeatureSettings = AkTnumFeature),
                            )
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("期末余额", color = Ak.TextFaint, fontSize = 10.sp)
                            Text(
                                "¥${fmtYuan(balanceSeries.endCents)}",
                                color = Ak.Text,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                style = TextStyle(fontFeatureSettings = AkTnumFeature),
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("净变化", color = Ak.TextFaint, fontSize = 10.sp)
                            Text(
                                (if (delta >= 0L) "+¥" else "-¥") + fmtYuan(abs(delta)),
                                color = if (delta >= 0L) Ak.Income else Ak.Expense,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                style = TextStyle(fontFeatureSettings = AkTnumFeature),
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))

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
                            append("节点 ${selPt.detailLabel}：¥${fmtYuan(selCents)}")
                            if (stepDelta != null) {
                                append("（较前点 ")
                                append(if (stepDelta >= 0L) "+¥" else "-¥")
                                append(fmtYuan(abs(stepDelta)))
                                append("）")
                            }
                        },
                        color = Ak.TextDim,
                        fontSize = 11.sp,
                    )
                    Spacer(Modifier.height(6.dp))

                    BalanceLineChart(
                        points = balanceSeries.points,
                        lineColor = Ak.accent,
                        selectedIndex = activeBalIdx,
                        onSelect = { selectedBalanceIndex = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(168.dp),
                    )

                    Spacer(Modifier.height(6.dp))
                    Text(
                        "区间：最低 ¥${fmtYuan(balanceSeries.minCents)} ~ 最高 ¥${fmtYuan(balanceSeries.maxCents)}（点击折线查看各日余额）",
                        color = Ak.TextDim,
                        fontSize = 10.sp,
                    )
                } else {
                    BalanceLineChart(
                        points = balanceSeries.points,
                        lineColor = Ak.accent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp),
                    )
                }
            }

            if (onGenerateAiInsight != null || aiInsight != null || aiInsightError != null) {
                Spacer(Modifier.height(14.dp))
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
                AkPanel(tag = "AI INSIGHT", accent = Ak.accent) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatsHeader("AI 消费洞察", "AI INSIGHT")
                        if (onOpenRangeAnalysis != null) {
                            TextButton(onClick = onOpenRangeAnalysis) {
                                Text("自定义时段 ›", color = Ak.accent, fontSize = 11.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "仅发送本期脱敏分类/商户汇总数据（不含原始通知、卡号与密码），支持 Gemini 及 DeepSeek/千问/OpenAI 等兼容模型。",
                        color = Ak.TextDim,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                    )
                    Spacer(Modifier.height(10.dp))

                    if (!geminiConfigured && matchingInsight == null) {
                        Text(
                            "尚未配置大模型 API Key，当前保持 100% 纯离线统计。",
                            color = Ak.TextFaint,
                            fontSize = 12.sp,
                        )
                        if (onOpenAiConfig != null) {
                            Spacer(Modifier.height(8.dp))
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
                                fontSize = 11.sp,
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
                                    Spacer(Modifier.width(6.dp))
                                    Text("分析中…")
                                } else {
                                    Text(if (matchingInsight != null) "重新生成洞察" else "生成本期 AI 洞察")
                                }
                            }
                        }
                    }

                    matchingError?.let { err ->
                        Spacer(Modifier.height(8.dp))
                        Text(err, color = Ak.Expense, fontSize = 12.sp)
                    }

                    matchingInsight?.let { insight ->
                        Spacer(Modifier.height(10.dp))
                        AkLine()
                        Spacer(Modifier.height(10.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                insight.headline,
                                color = Ak.Text,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(formatInsightForCopy(selectedPeriodKey, insight)))
                                    onCopiedInsight?.invoke()
                                },
                            ) {
                                Text("复制报告", color = Ak.accent, fontSize = 11.sp)
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            insight.summary,
                            color = Ak.TextDim,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        )
                        if (insight.highlights.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            Text("消费特点", color = Ak.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            insight.highlights.forEach { item ->
                                Text("· $item", color = Ak.Text, fontSize = 12.sp, lineHeight = 18.sp)
                            }
                        }
                        if (insight.warnings.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text("留意提醒", color = Ak.Warning, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            insight.warnings.forEach { item ->
                                Text("· $item", color = Ak.Text, fontSize = 12.sp, lineHeight = 18.sp)
                            }
                        }
                        if (insight.suggestions.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text("优化建议", color = Ak.Income, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            insight.suggestions.forEach { item ->
                                Text("· $item", color = Ak.Text, fontSize = 12.sp, lineHeight = 18.sp)
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun StatsHeader(title: String, latin: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(width = 3.dp, height = 14.dp)
                .background(Ak.accent),
        )
        Spacer(Modifier.width(8.dp))
        Text(title, color = Ak.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(8.dp))
        Text(latin, color = Ak.TextFaint, fontSize = 10.sp, letterSpacing = 1.6.sp)
    }
}

@Composable
private fun SummaryItem(label: String, cents: Long, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Ak.TextDim, fontSize = 11.sp)
        Spacer(Modifier.height(4.dp))
        Text(
            "¥ " + fmtYuan(cents),
            color = color,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = AkTnumFeature),
        )
    }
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
