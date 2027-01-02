package com.morchid.ecardledger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.morchid.ecardledger.data.ImageStore
import com.morchid.ecardledger.data.LedgerEntry
import com.morchid.ecardledger.data.LedgerRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** 首页只呈现已有汇总与今日预览，跨日历史由流水页负责。 */
data class AssetActions(
    val onOpenProfile: () -> Unit = {},
    val onAddHeroImage: (android.net.Uri) -> Unit = {},
    val onRemoveHeroImage: (String) -> Unit = {},
    val onSetBudget: (String) -> Unit = {},
    val onOpenBindings: () -> Unit = {},
    val onQuickAdd: () -> Unit = {},
    val onOpenEntry: (LedgerEntry) -> Unit = {},
    val onOpenLedger: (accountId: String?) -> Unit = {},
    val onToggleBalanceHidden: () -> Unit = {},
)

private val HERO_HEIGHT = 208.dp
private val AK_EASE = CubicBezierEasing(0.16f, 0.9f, 0.14f, 1f)

@Composable
fun AssetScreen(
    state: UiState,
    actions: AssetActions = AssetActions(),
    showLocalAdd: Boolean = true,
    onImmersiveHeroChanged: (Boolean) -> Unit = {},
) {
    val scroll = rememberScrollState()
    val hasArt = state.heroImages.isNotEmpty()
    val reduced = rememberReducedMotion()
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val heroHeight = 156.dp + statusBarTop
    val threshold = with(LocalDensity.current) { (if (hasArt) heroHeight else 64.dp).roundToPx() }
    val pinned by remember(scroll, threshold) { derivedStateOf { scroll.value > threshold } }
    val immersiveHero = hasArt && !pinned
    LaunchedEffect(immersiveHero) { onImmersiveHeroChanged(immersiveHero) }
    val accounts = state.accounts.filter { it.enabled }
    val totalCents = accounts.sumOf { state.accountBalances[it.id] ?: it.balanceCents }
    // 全面屏适配：不在外层硬加 statusBarsPadding，让顶部风景图直接铺满状态栏与挖孔区；
    // 无头图或上滑出现吸顶栏时，再由各自区域内补齐 statusBarsPadding。
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            Column(Modifier.fillMaxWidth().testTag("assetScroll").verticalScroll(scroll)) {
                if (hasArt) Box(Modifier.clipToBounds()) {
                    Box(Modifier.graphicsLayer { translationY = if (reduced) 0f else scroll.value * 0.35f }) {
                        HeroBanner(
                            refs = state.heroImages,
                            height = heroHeight,
                            topScrimHeight = statusBarTop + 32.dp,
                        )
                    }
                }
                if (!hasArt) Spacer(Modifier.statusBarsPadding().height(AkSpace.md))
                AssetBalance(state, accounts.size, totalCents, actions.onToggleBalanceHidden)
                TodayTotalsBand(state.today)
                Spacer(Modifier.height(AkSpace.xl))
                TodayBlock(state, actions.onOpenEntry) { actions.onOpenLedger(null) }
                BudgetBlock(state)
                CategoryShareBlock(state.todayEntries)
                Spacer(Modifier.height(AkSpace.xxl))
                AssetsCard(
                    state = state,
                    onBindCampus = actions.onOpenBindings,
                    showTotal = false,
                    onAccountClick = { actions.onOpenLedger(it.id) },
                )
                Spacer(Modifier.height(AkSpace.xl))
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = pinned,
                enter = androidx.compose.animation.fadeIn(MotionTokens.EffectsFast),
                exit = androidx.compose.animation.ExitTransition.None,
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(Ak.Bg)
                        .background(Ak.PanelSolid.copy(alpha = 0.97f))
                        .statusBarsPadding()
                        .testTag("assetPinned"),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = AkSpace.md, vertical = AkSpace.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("总资产", color = Ak.TextDim, style = AkType.control)
                        AkFormattedAmount(
                            cents = totalCents,
                            role = AkAmountRole.ACCOUNT_BALANCE,
                            signMode = AkAmountSignMode.UNSIGNED,
                            color = Ak.Text,
                            hidden = state.balanceHidden,
                            spokenPrefix = "总资产",
                            modifier = Modifier.weight(1f).padding(horizontal = AkSpace.sm),
                        )
                        PrivacyToggle(state.balanceHidden, true, actions.onToggleBalanceHidden)
                    }
                    Box(Modifier.fillMaxWidth().height(0.5.dp).background(Ak.Line))
                }
            }
        }
        if (showLocalAdd) Box(Modifier.align(Alignment.End).padding(end = AkSpace.md)) {
            AkQuickAddFab(onClick = actions.onQuickAdd)
        }
    }
}

@Composable
private fun PrivacyToggle(hidden: Boolean, compact: Boolean, toggle: () -> Unit) {
    val label = if (hidden) "显示" else "隐藏"
    val shape = RoundedCornerShape(AkRadius.control)
    Row(
        Modifier
            .clip(shape)
            .background(Ak.PanelHigh)
            .pressBounce(role = androidx.compose.ui.semantics.Role.Button, onClick = toggle)
            .sizeIn(minWidth = AkLayout.touch, minHeight = AkLayout.touch)
            .padding(horizontal = AkSpace.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(if (hidden) AppIcons.EyeOff else AppIcons.Eye, if (compact) label else null, Modifier.size(20.dp), tint = Ak.Text)
        if (!compact) Text(label, Modifier.padding(start = AkSpace.xs), color = Ak.Text, style = AkType.control, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun AssetBalance(state: UiState, count: Int, totalCents: Long, onToggle: () -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Ak.Bg, Ak.Bg.copy(alpha = 0.88f), Color.Transparent)))
            .padding(horizontal = AkLayout.pagePadding),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = AkLayout.touch),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.weight(1f).heightIn(min = AkLayout.touch),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text("总资产", color = Ak.TextDim, style = AkType.control)
            }
            PrivacyToggle(state.balanceHidden, false, onToggle)
        }
        AkFormattedAmount(
            cents = totalCents,
            role = AkAmountRole.HERO_TOTAL,
            signMode = AkAmountSignMode.UNSIGNED,
            color = Ak.Text,
            hidden = state.balanceHidden,
            animateChange = true,
            spokenPrefix = "总资产",
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(AkSpace.xs))
        Text(
            if (count == 0) "还没有账户" else "$count 个账户 · 上次同步 " + (state.lastSync ?: "从未"),
            color = Ak.TextDim,
            style = AkType.meta,
        )
        Spacer(Modifier.height(AkSpace.lg))
    }
}

@Composable
private fun TodayTotalsBand(today: LedgerRepository.TodayTotals) {
    val net = today.incomeCents - today.spentCents
    AkTonalBand(
        topDivider = true,
        bottomDivider = true,
        horizontalPadding = AkLayout.pagePadding,
        verticalPadding = AkSpace.md,
    ) {
        AkSummaryColumns(
            listOf(
                AkSummaryMetric("今日支出", today.spentCents, AkAmountSignMode.EXPENSE, Ak.Expense),
                AkSummaryMetric("今日收入", today.incomeCents, AkAmountSignMode.INCOME, Ak.Income),
                AkSummaryMetric("今日结余", net, AkAmountSignMode.SIGNED_NET, Ak.Text),
            ),
        )
    }
}

@Composable
private fun TodayBlock(
    state: UiState,
    onOpenEntry: (LedgerEntry) -> Unit,
    onOpenLedger: () -> Unit,
) {
    val today = state.today
    Column(Modifier.fillMaxWidth()) {
        AkSectionHeader(
            title = "今日流水",
            trailing = {
                Box(Modifier.pressBounce(onClick = onOpenLedger).heightIn(min = AkLayout.touch), contentAlignment = Alignment.Center) {
                    Text("全部流水 ›", color = Ak.accentText, style = AkType.control, maxLines = 1, softWrap = false)
                }
            },
        )
        if (state.todayEntries.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(horizontal = AkLayout.pagePadding, vertical = AkSpace.lg)) {
                Text("今天还没有记录", color = Ak.TextFaint, style = AkType.body)
            }
        } else {
            val preview = state.todayEntries.take(6)
            preview.forEachIndexed { idx, e ->
                EntryRow(
                    entry = e,
                    compactTime = true,
                    showExtendedMeta = false,
                    showDivider = idx < preview.lastIndex,
                    onClick = { onOpenEntry(e) },
                )
            }
            if (state.todayEntries.size > 6) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenLedger)
                        .sizeIn(minHeight = AkLayout.touch)
                        .padding(horizontal = AkLayout.pagePadding, vertical = AkSpace.md),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        "还有 " + (state.todayEntries.size - 6) + " 笔 · 查看全部 ›",
                        color = Ak.accentText,
                        style = AkType.metaStrong,
                    )
                }
            }
        }

        if (today.isOverBudget) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AkLayout.pagePadding, vertical = AkSpace.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AkTag("超出额度", color = Ak.Expense)
                Spacer(Modifier.width(AkSpace.sm))
                Text(
                    "今天已超出 ${formatCurrencyUnsigned(today.overBudgetCents)}，明天省一点",
                    color = Ak.Expense,
                    style = AkType.meta,
                )
            }
        }
    }
}

/** 今日分类占比：无框单行分段彩条 + 紧凑图例，今日无支出时自动隐藏，不摆空卡片 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryShareBlock(entries: List<LedgerEntry>) {
    val expenses = entries.filter { !it.isIncome && !it.isTransfer && it.amountCents > 0 }
    val byCategory = expenses
        .groupBy { it.category.ifBlank { "其他" } }
        .mapValues { (_, list) -> list.sumOf { it.amountCents } }
        .toList()
        .sortedByDescending { it.second }
    val total = byCategory.sumOf { it.second }
    if (byCategory.isEmpty() || total <= 0L) return

    val topItems = byCategory.take(5)
    val palette = AkChartPalette.colors
    Spacer(Modifier.height(AkSpace.xxl))
    Column(Modifier.fillMaxWidth()) {
        AkSectionHeader(title = "今日分类占比")
        Spacer(Modifier.height(AkSpace.sm))
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = AkLayout.pagePadding)
                .height(AkSpace.sm)
                .clip(RoundedCornerShape(AkRadius.chip)),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            topItems.forEachIndexed { idx, (_, cents) ->
                val weight = (cents.toFloat() / total).coerceAtLeast(0.03f)
                Box(
                    Modifier
                        .weight(weight)
                        .fillMaxHeight()
                        .background(palette[idx % palette.size]),
                )
            }
        }
        Spacer(Modifier.height(AkSpace.md))
        FlowRow(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = AkLayout.pagePadding),
            horizontalArrangement = Arrangement.spacedBy(AkSpace.md),
            verticalArrangement = Arrangement.spacedBy(AkSpace.sm),
        ) {
            topItems.forEachIndexed { idx, (category, cents) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(AkSpace.sm)
                            .clip(RoundedCornerShape(2.dp))
                            .background(palette[idx % palette.size]),
                    )
                    Spacer(Modifier.width(AkSpace.xs))
                    Text(
                        "$category ${formatCurrencyUnsigned(cents)} · ${shareLabel(cents, total)}",
                        color = Ak.TextDim,
                        style = AkType.meta,
                    )
                }
            }
        }
    }
}

/** 省钱计划：每日平均花费上限 */
/**
 * 省钱计划（资产页只负责"看"）。
 *
 * 没设过 → 在这一页设一次；**设过之后编辑入口搬到「我的」**（真机反馈要求的），
 * 这里只留状态：今日已花 / 还剩，以及一条**会随花费变短**的绿条。
 */
@Composable
private fun BudgetBlock(state: UiState) {
    val today = state.today
    val month = state.monthBudget
    if (!month.hasBudget && !today.hasBudget) return
    Spacer(Modifier.height(AkSpace.xxl))
    when {
        month.hasBudget -> MonthBudgetStatusCard(month)
        today.hasBudget -> BudgetStatusCard(today)
    }
}

/** 月度总预算进度块（首页唯一克制焦点块）：显示本月已花、剩余额度与日均可用 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonthBudgetStatusCard(month: LedgerRepository.MonthBudgetSummary) {
    val target = if (month.budgetCents > 0) {
        month.remainingCents.toFloat() / month.budgetCents
    } else {
        0f
    }
    val fraction by animateFloatAsState(
        targetValue = target.coerceIn(0f, 1f),
        animationSpec = if (rememberReducedMotion()) androidx.compose.animation.core.snap() else tween(durationMillis = AkMotion.progress, easing = AK_EASE),
        label = "month-budget-remaining",
    )

    val remainingAnnotated = budgetStatusAmountText(
        prefix = if (month.isOverBudget) "超支 " else "还剩 ",
        amount = formatCurrencyUnsigned(if (month.isOverBudget) month.overBudgetCents else month.remainingCents),
    )
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = LocalDensity.current

    AkFocusBlock(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AkLayout.pagePadding),
        tone = if (month.isOverBudget) Ak.Expense else null,
        contentPadding = AkSpace.md,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val leftW = measurer.measure("月度总预算", AkType.bodyStrong).size.width +
                measurer.measure(if (month.isOverBudget) "已超支" else "预算内", AkType.metaStrong).size.width +
                with(density) { (AkSpace.lg + AkSpace.md).roundToPx() }
            val rightW = measurer.measure(remainingAnnotated, AkType.rowAmount).size.width
            val singleHeader = leftW + rightW + with(density) { AkSpace.sm.roundToPx() } <= constraints.maxWidth
            if (singleHeader) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("月度总预算", color = Ak.Text, style = AkType.bodyStrong)
                        BudgetPill(month.isOverBudget)
                    }
                    Text(
                        remainingAnnotated,
                        color = if (month.isOverBudget) Ak.Expense else Ak.Income,
                        style = AkType.rowAmount,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(AkSpace.xs)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("月度总预算", color = Ak.Text, style = AkType.bodyStrong)
                        BudgetPill(month.isOverBudget)
                    }
                    Text(
                        remainingAnnotated,
                        color = if (month.isOverBudget) Ak.Expense else Ak.Income,
                        style = AkType.rowAmount,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        Spacer(Modifier.height(AkSpace.sm))
        AkProgress(fraction = fraction, color = if (month.isOverBudget) Ak.Expense else Ak.Income)
        Spacer(Modifier.height(AkSpace.sm))
        Column(verticalArrangement = Arrangement.spacedBy(AkSpace.xs)) {
            Text(
                "本月已花 ${formatCurrencyUnsigned(month.spentCents)} / ${formatCurrencyUnsigned(month.budgetCents)}",
                color = Ak.TextDim,
                style = AkType.meta,
            )
            Text(
                if (month.isOverBudget) {
                    "本月剩 ${month.remainingDaysInMonth} 天"
                } else {
                    "剩 ${month.remainingDaysInMonth} 天 · 日均 ${formatCurrencyUnsigned(month.dailyAllowanceCents)}"
                },
                color = Ak.TextFaint,
                style = AkType.meta,
            )
        }
    }
}

/** 已设额度时的状态块：绿条代表**剩余**，花掉多少就短多少（带动画） */

/** 中数同行混排（如「还剩 ¥75.70」）：中文前缀走系统 CJK，金额走 AkNumSans，避免混排割裂 */
private fun budgetStatusAmountText(prefix: String, amount: String): AnnotatedString = buildAnnotatedString {
    withStyle(SpanStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Medium)) {
        append(prefix)
    }
    append(amount)
}

@Composable
private fun BudgetPill(over: Boolean) {
    val ink = if (over) Ak.Expense else Ak.Income
    Text(
        if (over) "已超支" else "预算内",
        Modifier
            .padding(start = AkSpace.sm)
            .background(ink.copy(alpha = 0.12f), RoundedCornerShape(AkRadius.chip))
            .padding(horizontal = AkSpace.sm, vertical = AkSpace.xs),
        color = ink,
        style = AkType.metaStrong,
        maxLines = 1,
        softWrap = false,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BudgetStatusCard(today: LedgerRepository.TodayTotals) {
    val remaining = (today.budgetCents - today.spentCents).coerceAtLeast(0L)
    val target = if (today.budgetCents > 0) {
        remaining.toFloat() / today.budgetCents
    } else {
        0f
    }
    val fraction by animateFloatAsState(
        targetValue = target.coerceIn(0f, 1f),
        animationSpec = if (rememberReducedMotion()) androidx.compose.animation.core.snap() else tween(durationMillis = AkMotion.progress, easing = AK_EASE),
        label = "budget-remaining",
    )
    val remainingAnnotated = budgetStatusAmountText(
        prefix = if (today.isOverBudget) "超支 " else "还剩 ",
        amount = formatCurrencyUnsigned(if (today.isOverBudget) today.overBudgetCents else remaining),
    )
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = LocalDensity.current

    AkFocusBlock(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AkLayout.pagePadding),
        tone = if (today.isOverBudget) Ak.Expense else null,
        contentPadding = AkSpace.md,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val leftW = measurer.measure("省钱计划", AkType.bodyStrong).size.width +
                measurer.measure(if (today.isOverBudget) "已超支" else "预算内", AkType.metaStrong).size.width +
                with(density) { (AkSpace.lg + AkSpace.md).roundToPx() }
            val rightW = measurer.measure(remainingAnnotated, AkType.rowAmount).size.width
            val singleHeader = leftW + rightW + with(density) { AkSpace.sm.roundToPx() } <= constraints.maxWidth
            if (singleHeader) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("省钱计划", color = Ak.Text, style = AkType.bodyStrong)
                        BudgetPill(today.isOverBudget)
                    }
                    Text(
                        remainingAnnotated,
                        color = if (today.isOverBudget) Ak.Expense else Ak.Income,
                        style = AkType.rowAmount,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(AkSpace.xs)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("省钱计划", color = Ak.Text, style = AkType.bodyStrong)
                        BudgetPill(today.isOverBudget)
                    }
                    Text(
                        remainingAnnotated,
                        color = if (today.isOverBudget) Ak.Expense else Ak.Income,
                        style = AkType.rowAmount,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        Spacer(Modifier.height(AkSpace.sm))
        AkProgress(fraction = fraction, color = if (today.isOverBudget) Ak.Expense else Ak.Income)
        Spacer(Modifier.height(AkSpace.sm))
        Text(
            "今日已花 ${formatCurrencyUnsigned(today.spentCents)} / 额度 ${formatCurrencyUnsigned(today.budgetCents)}",
            color = Ak.TextFaint,
            style = AkType.meta,
        )
    }
}

/**
 * 花费方式：**自由支出** / **每日省钱计划** / **月度总预算**（含额度编辑）。
 * 切换模式时各自保留已保存的额度，切回来立刻恢复。
 */
@Composable
internal fun BudgetEditor(
    state: UiState,
    onSetBudget: (String) -> Unit,
    onSetBudgetMode: (Boolean) -> Unit,
    onSetMonthlyBudget: (String) -> Unit = {},
    onSetBudgetPeriod: (LedgerRepository.BudgetPeriod) -> Unit = {},
    hint: String = "",
    embedded: Boolean = false,
) {
    val today = state.today
    val month = state.monthBudget
    val dismissKeyboard = rememberDismissKeyboard()
    val activeAnyBudget = today.hasBudget || month.hasBudget
    var selectedMode by remember(activeAnyBudget, state.budgetPeriod) {
        mutableStateOf(
            when {
                !activeAnyBudget -> 0 // 自由支出
                state.budgetPeriod == LedgerRepository.BudgetPeriod.MONTHLY -> 2 // 月度总预算
                else -> 1 // 每日计划
            },
        )
    }
    var dailyInput by remember(state.budgetSavedCents) {
        mutableStateOf(if (state.budgetSavedCents > 0L) yuan(state.budgetSavedCents) else "")
    }
    var monthlyInput by remember(state.monthlyBudgetSavedCents) {
        mutableStateOf(if (state.monthlyBudgetSavedCents > 0L) yuan(state.monthlyBudgetSavedCents) else "")
    }
    val overAny = today.isOverBudget || month.isOverBudget

    val body: @Composable () -> Unit = {
        if (!embedded) {
            Text("花费方式", color = Ak.Text, style = AkType.sectionTitle)
            Spacer(Modifier.height(AkSpace.sm))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(AkSpace.sm)) {
            ModeChip(label = "自由支出", selected = selectedMode == 0) {
                selectedMode = 0
                onSetBudgetMode(false)
                dismissKeyboard()
            }
            ModeChip(label = "每日计划", selected = selectedMode == 1) {
                selectedMode = 1
                onSetBudgetPeriod(LedgerRepository.BudgetPeriod.DAILY)
                if (state.budgetSavedCents > 0L) onSetBudgetMode(true)
            }
            ModeChip(label = "月度预算", selected = selectedMode == 2) {
                selectedMode = 2
                onSetBudgetPeriod(LedgerRepository.BudgetPeriod.MONTHLY)
                if (state.monthlyBudgetSavedCents > 0L) onSetBudgetMode(true)
            }
        }
        if (hint.isNotBlank()) {
            Spacer(Modifier.height(AkSpace.sm))
            Text(hint, color = Ak.TextDim, style = AkType.meta)
        }

        if (selectedMode == 1) {
            Spacer(Modifier.height(AkSpace.md))
            if (today.hasBudget) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("今日已花 ${formatCurrencyUnsigned(today.spentCents)}", color = Ak.Text, style = AkType.body)
                    Text("每日额度 ${formatCurrencyUnsigned(state.budgetSavedCents)}", color = Ak.TextDim, style = AkType.body)
                }
                Spacer(Modifier.height(AkSpace.md))
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
            ) {
                OutlinedTextField(
                    value = dailyInput,
                    onValueChange = { dailyInput = it },
                    label = { Text("每日额度（元）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        onSetBudget(dailyInput)
                        dismissKeyboard()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Ak.accent,
                        contentColor = Ak.onAccent,
                    ),
                ) { Text("保存") }
            }
        } else if (selectedMode == 2) {
            Spacer(Modifier.height(AkSpace.md))
            if (month.hasBudget) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("本月已花 ${formatCurrencyUnsigned(month.spentCents)}", color = Ak.Text, style = AkType.body)
                    Text(
                        "剩 ${month.remainingDaysInMonth} 天 · 日均 ${formatCurrencyUnsigned(month.dailyAllowanceCents)}",
                        color = Ak.TextDim,
                        style = AkType.meta,
                    )
                }
                Spacer(Modifier.height(AkSpace.md))
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
            ) {
                OutlinedTextField(
                    value = monthlyInput,
                    onValueChange = { monthlyInput = it },
                    label = { Text("月度总预算（元）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        onSetMonthlyBudget(monthlyInput)
                        dismissKeyboard()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Ak.accent,
                        contentColor = Ak.onAccent,
                    ),
                ) { Text("保存") }
            }
        }
    }

    if (embedded) {
        Column(Modifier.fillMaxWidth()) { body() }
    } else {
        AkFocusBlock(tone = if (overAny) Ak.Expense else null) { body() }
    }
}

/** 二选一的小方块（自由支出 / 省钱计划） */
@Composable
private fun ModeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .clip(AkLayout.segment)
            .background(akChipBackground(selected))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .sizeIn(minHeight = AkLayout.touch)
            .padding(horizontal = AkSpace.md, vertical = AkSpace.sm),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = akChipText(selected),
            style = AkType.control,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * 顶部风景图轮换（三个页面共用）。
 *
 * 每 6 秒换一张；传了回调才显示"换图/移除"按钮（流水页和我的页只当装饰用）。
 */
@Composable
internal fun HeroBanner(
    refs: List<String>,
    height: Dp = HERO_HEIGHT,
    topScrimHeight: Dp = 0.dp,
    onPickImage: (() -> Unit)? = null,
    onRemoveImage: ((String) -> Unit)? = null,
) {
    if (refs.isEmpty() && onPickImage == null) {
        val density = LocalDensity.current
        val top = with(density) { WindowInsets.statusBars.getTop(density).toDp() }
        Spacer(Modifier.height(top + AkLayout.gap))
        return
    }
    val pages = refs.ifEmpty { listOf("") }
    val pagerState = rememberPagerState(pageCount = { pages.size })

    // 自动轮换：只有一张时不转会（也就不会自己滚回第一张）
    LaunchedEffect(pages.size) {
        if (pages.size <= 1) return@LaunchedEffect
        while (true) {
            delay(6000)
            val next = (pagerState.currentPage + 1) % pages.size
            runCatching { pagerState.animateScrollToPage(next) }
        }
    }

    Box(
        Modifier
            .fillMaxWidth()
            .height(height),
    ) {
        // 在分页器上统一淡出，避免改变原图或遮挡页码。
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            userScrollEnabled = pages.size > 1,
        ) { page ->
            HeroImage(ref = pages[page])
        }

        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0.50f to Color.Transparent,
            0.88f to Ak.Bg.copy(alpha = 0.86f),
            1f to Ak.Bg,
        )))
        // 全面屏顶入状态栏时，在最顶部加一层极轻暗幕，确保白色状态栏图标在明暗风景图上均清晰可读
        if (topScrimHeight > 0.dp) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(topScrimHeight)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Black.copy(alpha = 0.40f),
                            0.55f to Color.Black.copy(alpha = 0.16f),
                            1.0f to Color.Transparent,
                        ),
                    ),
            )
        }
        // 页码指示：AI 品牌风下使用圆角胶囊 + 品牌渐变，方舟风保持锐利短横线
        Row(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = 16.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val pillShape = if (Ak.isBrandStyle) RoundedCornerShape(99.dp) else RoundedCornerShape(0.dp)
            pages.indices.forEach { i ->
                val active = i == pagerState.currentPage
                Box(
                    Modifier
                        .size(width = if (active) 18.dp else 8.dp, height = if (Ak.isBrandStyle) 3.dp else 2.dp)
                        .clip(pillShape)
                        .background(if (active) Ak.accentBrush else androidx.compose.ui.graphics.SolidColor(Ak.LineStrong)),
                )
            }
        }

        // 加图 / 删图：只有资产页传了回调，另外两个页面只当装饰
        if (onPickImage != null || onRemoveImage != null) {
            Row(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onRemoveImage != null && pages.size > 1) {
                    TextButton(onClick = { onRemoveImage.invoke(pages[pagerState.currentPage]) }) {
                        Text("移除", color = Ak.TextDim, style = AkType.metaStrong)
                    }
                }
                if (onPickImage != null) {
                    TextButton(onClick = { onPickImage.invoke() }) {
                        Text("+ 换图", color = Ak.accentText, style = AkType.metaStrong)
                    }
                }
            }
        }
    }
}

/** 单张风景图；引用可能是内置品牌矢量图、预置 asset，或用户传进来的文件 */
@Composable
private fun HeroImage(ref: String) {
    if (isBrandHeroRef(ref)) {
        BrandHeroArt(ref, Modifier.fillMaxSize())
        return
    }
    val context = LocalContext.current
    // 只按屏幕实际宽度解码：原来固定 900px，等于白解一倍像素、白占一倍显存（滑动掉帧的元凶之一）
    val targetPx = heroTargetWidthPx()
    val bitmap by produceState<ImageBitmap?>(initialValue = null, ref) {
        value = if (ref.isBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                ImageStore.load(context, ref, targetPx)?.asImageBitmap()
            }
        }
    }
    val image = bitmap
    if (image != null) {
        Image(
            bitmap = image,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        // 图还没解码好 / 图没了：给一块干净的斜线占位底色，不闪现内部文件名
        Box(
            Modifier
                .fillMaxSize()
                .background(Ak.PanelHigh),
            contentAlignment = Alignment.Center,
        ) {
            AkSlashes(count = 5, color = Ak.LineStrong)
        }
    }
}

/**
 * 顶部图按**屏幕宽度**解码就够。
 *
 * 之前固定 900px：在 320dp 的屏上等于白解一倍像素、白占一倍显存 —— 滑动掉帧的元凶之一。
 */
@Composable
private fun heroTargetWidthPx(): Int = with(LocalDensity.current) {
    LocalConfiguration.current.screenWidthDp.dp.toPx().toInt().coerceAtLeast(320)
}