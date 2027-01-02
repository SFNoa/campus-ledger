package com.morchid.ecardledger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.morchid.ecardledger.data.AutoCategory
import com.morchid.ecardledger.data.LedgerEntry
import com.morchid.ecardledger.data.LedgerRepository
import com.morchid.ecardledger.data.school.SchoolTime
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 流水页：能看总流水，也能按日 / 月 / 年看，支持关键词搜索、分类/方向筛选与任意历史跨度翻阅。
 */
enum class LedgerPeriod(val label: String, val latin: String) {
    ALL("全部", "ALL"),
    DAY("日", "DAILY"),
    MONTH("月", "MONTHLY"),
    YEAR("年", "YEARLY"),
}

/** 流水页视图切换：列表 / 收支日历热力视图 */
internal enum class LedgerViewMode(val label: String) {
    LIST("列表"),
    CALENDAR("日历"),
}

/** 流水页收支/转账类型筛选 */
enum class LedgerDirectionFilter(val label: String) {
    ALL("全部"),
    EXPENSE("仅支出"),
    INCOME("仅收入"),
    TRANSFER("内部转账"),
}

/** 流水页纯函数筛选：关键词（商户/备注/原文/分类/付款方式/标签）+ 一级分类 + 标签 + 收支方向 */
internal fun filterLedgerEntries(
    entries: List<LedgerEntry>,
    query: String = "",
    categoryFilter: String? = null,
    directionFilter: LedgerDirectionFilter = LedgerDirectionFilter.ALL,
    tagFilter: String? = null,
): List<LedgerEntry> {
    val kw = query.trim().lowercase()
    val kwNoHash = kw.trimStart('#', '＃')
    return entries.filter { e ->
        val matchDirection = when (directionFilter) {
            LedgerDirectionFilter.ALL -> true
            LedgerDirectionFilter.EXPENSE -> !e.isIncome && !e.isTransfer
            LedgerDirectionFilter.INCOME -> e.isIncome && !e.isTransfer
            LedgerDirectionFilter.TRANSFER -> e.isTransfer
        }
        if (!matchDirection) return@filter false

        if (categoryFilter != null) {
            val top = AutoCategory.topLevel(e.category.ifBlank { "其他" })
            if (top != categoryFilter) return@filter false
        }

        if (tagFilter != null) {
            if (tagFilter !in e.tags) return@filter false
        }

        if (kw.isNotEmpty()) {
            val hit = e.merchant.lowercase().contains(kw) ||
                e.note.lowercase().contains(kw) ||
                e.rawText.lowercase().contains(kw) ||
                e.category.lowercase().contains(kw) ||
                e.payName.lowercase().contains(kw) ||
                (kwNoHash.isNotEmpty() && e.tags.any { it.lowercase().contains(kwNoHash) })
            if (!hit) return@filter false
        }
        true
    }
}

/** 列表里的一行：要么是分组表头，要么是一条流水 */
sealed interface LedgerRow {
    val key: String

    data class Header(
        override val key: String,
        val title: String,
        val latin: String,
        val incomeCents: Long,
        val expenseCents: Long,
    ) : LedgerRow

    data class Item(val entry: LedgerEntry) : LedgerRow {
        override val key: String get() = entry.orderId
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LedgerScreen(
    state: UiState,
    actions: HomeActions = HomeActions(),
    showLocalAdd: Boolean = true,
) {
    var viewMode by remember { mutableStateOf(LedgerViewMode.LIST) }
    var period by remember { mutableStateOf(LedgerPeriod.ALL) }
    var editing by remember { mutableStateOf<LedgerEntry?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var showReviewBatch by remember { mutableStateOf(false) }
    var bulkMode by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }
    var confirmDelete by remember { mutableStateOf(false) }
    var pendingSingleDelete by remember { mutableStateOf<LedgerEntry?>(null) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val showScrollTop by remember { derivedStateOf { listState.firstVisibleItemIndex >= 6 } }
    var pullRequested by remember { mutableStateOf(false) }

    LaunchedEffect(state.loading, pullRequested) {
        if (pullRequested && !state.loading) {
            delay(180L)
            pullRequested = false
        }
    }

    // 左滑删除后的 3.5 秒撤回浮层自动消退
    val deletedEntry = state.lastDeletedEntry
    LaunchedEffect(deletedEntry?.orderId) {
        if (deletedEntry != null && actions.onClearUndoDelete != null) {
            delay(3500L)
            actions.onClearUndoDelete.invoke()
        }
    }

    // 周期筛选：日/月/年各一个键，互斥，随时可清除
    var dateFilter by remember { mutableStateOf<String?>(null) }
    var monthFilter by remember { mutableStateOf<String?>(null) }
    var yearFilter by remember { mutableStateOf<String?>(null) }
    var stripExpanded by remember { mutableStateOf(false) }

    // 搜索与分类/标签/方向筛选
    var filterBarOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var categoryFilter by remember { mutableStateOf<String?>(null) }
    var tagFilter by remember { mutableStateOf<String?>(null) }
    var directionFilter by remember { mutableStateOf(LedgerDirectionFilter.ALL) }
    val activeFilterCount = (if (searchQuery.isNotBlank()) 1 else 0) +
        (if (categoryFilter != null) 1 else 0) +
        (if (tagFilter != null) 1 else 0) +
        (if (directionFilter != LedgerDirectionFilter.ALL) 1 else 0)

    val zone = remember(state.schoolTimeZoneId) { SchoolTime.zoneOf(state.schoolTimeZoneId) }
    val allTopCategories = remember(state.customCategories) {
        AutoCategory.mergedTree(state.customCategories).keys.toList()
    }
    val allAvailableTags = remember(state.userTags, state.entries) {
        (state.userTags + state.entries.flatMap { it.tags }).distinct()
    }

    val baseFiltered = remember(
        state.visibleEntries, searchQuery, categoryFilter, tagFilter, directionFilter,
    ) {
        filterLedgerEntries(
            state.visibleEntries,
            searchQuery,
            categoryFilter,
            directionFilter,
            tagFilter,
        )
    }

    val filtered = remember(
        baseFiltered, dateFilter, monthFilter, yearFilter, zone,
    ) {
        when {
            dateFilter != null -> baseFiltered.filter { dayKeyOf(it.epochMillis, zone) == dateFilter }
            monthFilter != null -> baseFiltered.filter { monthKeyOf(it.epochMillis, zone) == monthFilter }
            yearFilter != null -> baseFiltered.filter { yearKeyOf(it.epochMillis, zone) == yearFilter }
            else -> baseFiltered
        }
    }
    val rows = remember(filtered, period, state.schoolTimeZoneId) {
        groupEntries(filtered, period, state.schoolTimeZoneId)
    }
    val entryRows = rows.filterIsInstance<LedgerRow.Item>()

    val stripItems = remember(period, state.entries, zone) {
        buildPeriodStrip(period, System.currentTimeMillis(), state.entries, zone)
    }
    val selectedKey = dateFilter ?: monthFilter ?: yearFilter

    // 收支日历热力视图状态（默认落在当前月；若当前月尚无记录且存在历史记录则智能定位到最新有账月份）
    val todayKey = remember(zone) { dayKeyOf(System.currentTimeMillis(), zone) }
    val todayYear = todayKey.substring(0, 4).toIntOrNull() ?: 2026
    val todayMonth = todayKey.substring(5, 7).toIntOrNull() ?: 1
    val defaultCalMonth = remember(state.visibleEntries, zone, todayYear, todayMonth) {
        val curPrefix = String.format(Locale.US, "%04d-%02d", todayYear, todayMonth)
        val hasThisMonth = state.visibleEntries.any { monthKeyOf(it.epochMillis, zone) == curPrefix }
        if (hasThisMonth || state.visibleEntries.isEmpty()) {
            todayYear to todayMonth
        } else {
            val latestKey = dayKeyOf(state.visibleEntries.maxOf { it.epochMillis }, zone)
            val y = latestKey.substring(0, 4).toIntOrNull() ?: todayYear
            val m = latestKey.substring(5, 7).toIntOrNull() ?: todayMonth
            y to m
        }
    }
    var calendarYear by remember { mutableStateOf(defaultCalMonth.first) }
    var calendarMonth by remember { mutableStateOf(defaultCalMonth.second) }
    var selectedCalendarDay by remember { mutableStateOf<String?>(null) }

    val calendarData = remember(calendarYear, calendarMonth, baseFiltered, todayKey, zone) {
        buildCalendarMonthData(
            year = calendarYear,
            month = calendarMonth,
            entries = baseFiltered,
            todayKey = todayKey,
            zone = zone,
        )
    }
    val effectiveCalendarDay = remember(selectedCalendarDay, calendarData, todayKey) {
        val cur = selectedCalendarDay
        if (cur != null && calendarData.days.any { it.dayKey == cur }) {
            cur
        } else {
            calendarData.days.lastOrNull { it.entryCount > 0 }?.dayKey
                ?: calendarData.days.firstOrNull { it.isToday }?.dayKey
                ?: calendarData.days.firstOrNull()?.dayKey
        }
    }
    val calendarDayEntries = remember(baseFiltered, effectiveCalendarDay, zone) {
        if (effectiveCalendarDay == null) {
            emptyList()
        } else {
            baseFiltered.filter { dayKeyOf(it.epochMillis, zone) == effectiveCalendarDay }
        }
    }

    val recentMerchants = remember(state.entries) {
        state.entries.asSequence()
            .filter { !it.isTransfer && it.kind != LedgerRepository.KIND_NEEDS_REVIEW }
            .map { it.merchant.trim() }
            .filter { it.isNotEmpty() && !LedgerRepository.isGenericMerchant(it) }
            .distinct()
            .take(8)
            .toList()
    }

    val reduced = rememberReducedMotion()
    val compactTools = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 360 ||
        androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.2f
    BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding()) {
        val density = LocalDensity.current
        val sevenColMinPx = with(density) { (AkLayout.touch * 7).roundToPx() }
        val wideCalendarOuterMarginPx = with(density) { (AkSpace.md * 2).roundToPx() }
        val calendarWideGrid = (constraints.maxWidth - wideCalendarOuterMarginPx) >= sevenColMinPx
        PullToRefreshBox(
            isRefreshing = state.loading || pullRequested,
            onRefresh = {
                if (!state.loading && state.syncBlockedReason == null) {
                    pullRequested = true
                    actions.onSync()
                }
            },
        modifier = Modifier.fillMaxSize().padding(bottom = if (showLocalAdd) AkLayout.dock else 0.dp),
        ) {
        AnimatedContent(viewMode, transitionSpec = {
            if (reduced) EnterTransition.None togetherWith ExitTransition.None
            else fadeIn(MotionTokens.EffectsFast) togetherWith fadeOut(MotionTokens.EffectsFast)
        }, label = "ledgerMode") { displayed ->
        LazyColumn(
            state = if (displayed == LedgerViewMode.LIST) listState else rememberLazyListState(),
            modifier = Modifier
                .fillMaxSize()
                .testTag("ledger_list"),
            contentPadding = PaddingValues(bottom = if (!showLocalAdd && showScrollTop && displayed == LedgerViewMode.LIST) 64.dp else AkLayout.gap),
        ) {
            item(key = "controls") {
                Column {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = AkLayout.pagePadding, end = AkLayout.pagePadding, top = AkSpace.sm),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AkSpace.sm)) {
                        Row(
                            Modifier
                                .background(Ak.PanelHigh, AkLayout.segment)
                                .border(1.dp, Ak.Line, AkLayout.segment)
                                .padding(2.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LedgerViewMode.entries.forEach { vm ->
                                val active = displayed == vm
                                val vmInteraction = remember { MutableInteractionSource() }
                                Box(
                                    Modifier
                                        .background(
                                            if (active) Ak.accent else Color.Transparent,
                                            RoundedCornerShape(AkRadius.chip),
                                        )
                                        .selectable(
                                            selected = active,
                                            interactionSource = vmInteraction,
                                            indication = null,
                                        ) {
                                            viewMode = vm
                                            if (vm == LedgerViewMode.CALENDAR) {
                                                bulkMode = false
                                                selected.clear()
                                            }
                                        }
                                        .sizeIn(minHeight = AkLayout.touch, minWidth = AkLayout.touch)
                                        .padding(horizontal = AkSpace.sm),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (!compactTools) {
                                            Icon(if (vm == LedgerViewMode.LIST) AppIcons.List else AppIcons.Calendar,
                                                null, Modifier.size(16.dp), tint = if (active) Ak.onAccent else Ak.TextDim)
                                            Spacer(Modifier.width(AkSpace.xs))
                                        }
                                        Text(
                                            vm.label,
                                            color = if (active) Ak.onAccent else Ak.TextDim,
                                            style = AkType.metaStrong,
                                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                }
                            }
                        }
                        if (!bulkMode) {
                            val searchLabel = if (filterBarOpen) "收起筛选" else "搜索筛选"
                            Row(Modifier.pressBounce { filterBarOpen = !filterBarOpen }.sizeIn(minHeight = AkLayout.touch, minWidth = AkLayout.touch)
                                .padding(horizontal = AkSpace.xs), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center) {
                                Icon(AppIcons.Search, if (compactTools) searchLabel else null,
                                    Modifier.size(if (compactTools) 20.dp else 16.dp), tint = Ak.accentText)
                                if (!compactTools) {
                                    Spacer(Modifier.width(AkSpace.xs))
                                    Text(searchLabel, color = Ak.Text, style = AkType.metaStrong, maxLines = 1, softWrap = false)
                                }
                                if (activeFilterCount > 0) {
                                    Spacer(Modifier.width(AkSpace.xs))
                                    Text("$activeFilterCount", Modifier.background(Ak.accent, CircleShape)
                                        .padding(horizontal = AkSpace.sm), color = Ak.onAccent, style = AkType.metaStrong)
                                }
                            }
                            if (displayed == LedgerViewMode.LIST && entryRows.isNotEmpty()) {
                                Box(
                                    Modifier.pressBounce { bulkMode = true }.sizeIn(minHeight = AkLayout.touch, minWidth = AkLayout.touch)
                                        .padding(horizontal = AkSpace.sm),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("批量", color = Ak.TextDim, style = AkType.control, maxLines = 1, softWrap = false)
                                }
                            }
                            val rotating = state.loading && !reduced
                            val angle = if (rotating) rememberInfiniteTransition(label = "sync").animateFloat(
                                0f, 360f, infiniteRepeatable(tween(950, easing = LinearEasing)), label = "angle"
                            ) else null
                            IconButton(enabled = !state.loading && state.syncBlockedReason == null, onClick = actions.onSync) {
                                Icon(AppIcons.Sync, if (state.loading) "同步中" else "同步",
                                    Modifier.size(20.dp).graphicsLayer { rotationZ = angle?.value ?: 0f }, tint = Ak.TextDim)
                            }
                        }
                    }
                    if (bulkMode) Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton(onClick = {
                            if (selected.size == entryRows.size) {
                                selected.clear()
                            } else {
                                selected.clear()
                                selected.addAll(entryRows.map { it.entry.orderId })
                            }
                        }) {
                            Text(
                                if (selected.size == entryRows.size && entryRows.isNotEmpty()) {
                                    "取消全选"
                                } else {
                                    "全选"
                                },
                                color = Ak.accentText,
                                style = AkType.control,
                            )
                        }
                        TextButton(
                            onClick = { confirmDelete = true },
                            enabled = selected.isNotEmpty(),
                        ) {
                            Text("删除 " + selected.size + " 条", color = Ak.Expense, style = AkType.control)
                        }
                        TextButton(onClick = { bulkMode = false; selected.clear() }) {
                            Text("完成", color = Ak.TextDim, style = AkType.control)
                        }
                    }
                    Spacer(Modifier.height(AkSpace.md))
                    if (displayed == LedgerViewMode.LIST) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                                .padding(horizontal = AkLayout.pagePadding),
                            horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LedgerPeriod.entries.forEach { p ->
                                AkPeriodChip(
                                    label = p.label,
                                    selected = period == p,
                                    onClick = {
                                        viewMode = LedgerViewMode.LIST
                                        period = p
                                        val now = System.currentTimeMillis()
                                        stripExpanded = false
                                        when (p) {
                                            LedgerPeriod.DAY -> {
                                                dateFilter = dayKeyOf(now, zone)
                                                monthFilter = null
                                                yearFilter = null
                                            }
                                            LedgerPeriod.MONTH -> {
                                                monthFilter = monthKeyOf(now, zone)
                                                dateFilter = null
                                                yearFilter = null
                                            }
                                            LedgerPeriod.YEAR -> {
                                                yearFilter = yearKeyOf(now, zone)
                                                dateFilter = null
                                                monthFilter = null
                                            }
                                            else -> {
                                                dateFilter = null
                                                monthFilter = null
                                                yearFilter = null
                                            }
                                        }
                                    },
                                )
                            }
                        }
                        if (stripItems.isNotEmpty()) Spacer(Modifier.height(AkSpace.xs))
                        PeriodStrip(
                            items = stripItems,
                            selectedKey = selectedKey,
                            expanded = stripExpanded,
                            onSelect = { key ->
                                when (period) {
                                    LedgerPeriod.DAY -> {
                                        dateFilter = key; monthFilter = null; yearFilter = null
                                    }
                                    LedgerPeriod.MONTH -> {
                                        monthFilter = key; dateFilter = null; yearFilter = null
                                    }
                                    else -> {
                                        yearFilter = key; dateFilter = null; monthFilter = null
                                    }
                                }
                            },
                            onToggle = { stripExpanded = !stripExpanded },
                        )
                    }
                    if (state.accounts.isNotEmpty()) {
                        if (displayed == LedgerViewMode.LIST) Spacer(Modifier.height(AkSpace.sm))
                        AccountChips(state, actions.onSelectAccount, actions.onToggleReviewOnly, allLabel = "全部账户")
                    }
                    Spacer(Modifier.height(AkSpace.lg))

                    // ---------------------------------------------- 待确认连续卡片批处理入口
                    if (state.needsReviewCount > 0 && !bulkMode) {
                        val batchInteraction = remember { MutableInteractionSource() }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = AkSpace.md, vertical = AkSpace.xs)
                                .background(Ak.PanelHigh)
                                .border(1.dp, Ak.Line)
                                .padding(horizontal = AkSpace.md, vertical = AkSpace.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(width = 3.dp, height = 14.dp)
                                    .background(Ak.Warning),
                            )
                            Spacer(Modifier.width(AkSpace.sm))
                            Text(
                                "有 ${state.needsReviewCount} 条待确认记录（未读到金额）",
                                color = Ak.Text,
                                style = AkType.meta,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "逐条快速处理 ›",
                                color = Ak.accentText,
                                style = AkType.metaStrong,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clickable(
                                        interactionSource = batchInteraction,
                                        indication = null,
                                    ) { showReviewBatch = true }
                                    .padding(horizontal = AkSpace.xs, vertical = AkSpace.xs),
                            )
                        }
                        Spacer(Modifier.height(AkSpace.xs))
                    }

                    // ---------------------------------------------- 搜索与分类/方向筛选面板
                    AkExpandableVisibility(filterBarOpen) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .background(Ak.Scrim)
                                .padding(horizontal = AkSpace.md, vertical = AkSpace.sm),
                        ) {
                            if (filterBarOpen) {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    placeholder = { Text("商户、备注、分类或标签", style = AkType.meta) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Spacer(Modifier.height(AkSpace.sm))
                            }
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                LedgerDirectionFilter.entries.forEach { dir ->
                                    FilterChip(
                                        selected = directionFilter == dir,
                                        onClick = { directionFilter = dir },
                                        label = { Text(dir.label, style = AkType.metaStrong) },
                                    )
                                }
                                if (activeFilterCount > 0) {
                                    TextButton(onClick = {
                                        searchQuery = ""
                                        categoryFilter = null
                                        tagFilter = null
                                        directionFilter = LedgerDirectionFilter.ALL
                                    }) {
                                        Text("重置筛选", color = Ak.Text, style = AkType.control)
                                    }
                                }
                            }
                            if (filterBarOpen) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                                ) {
                                    FilterChip(
                                        selected = categoryFilter == null,
                                        onClick = { categoryFilter = null },
                                        label = { Text("全部分类", style = AkType.metaStrong) },
                                    )
                                    allTopCategories.forEach { cat ->
                                        FilterChip(
                                            selected = categoryFilter == cat,
                                            onClick = { categoryFilter = if (categoryFilter == cat) null else cat },
                                            label = { Text(cat, style = AkType.metaStrong) },
                                        )
                                    }
                                }
                                if (allAvailableTags.isNotEmpty()) {
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                                    ) {
                                        FilterChip(
                                            selected = tagFilter == null,
                                            onClick = { tagFilter = null },
                                            label = { Text("全部标签", style = AkType.metaStrong) },
                                        )
                                        allAvailableTags.forEach { tag ->
                                            FilterChip(
                                                selected = tagFilter == tag,
                                                onClick = { tagFilter = if (tagFilter == tag) null else tag },
                                                label = { Text("#$tag", style = AkType.metaStrong) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // ---------------------------------------------- 当前周期的合计（列表模式显示）
                    if (displayed == LedgerViewMode.LIST) {
                        val periodIncome = filtered
                            .filter { it.isIncome && !it.isTransfer }
                            .sumOf { it.amountCents }
                        val periodExpense = filtered
                            .filter { !it.isIncome && !it.isTransfer }
                            .sumOf { it.amountCents }
                        val periodNet = periodIncome - periodExpense
                        val balance = "结余 " + formatSignedNetYuan(periodNet)
                        AkTonalBand(
                            topDivider = true,
                            bottomDivider = false,
                            horizontalPadding = AkLayout.pagePadding,
                            verticalPadding = AkSpace.md,
                        ) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalArrangement = Arrangement.spacedBy(AkSpace.xs),
                            ) {
                                Text(
                                    when (period) {
                                        LedgerPeriod.DAY -> "当日合计"
                                        LedgerPeriod.MONTH -> "当月合计"
                                        LedgerPeriod.YEAR -> "当年合计"
                                        LedgerPeriod.ALL -> "全部合计"
                                    },
                                    modifier = Modifier.padding(end = AkLayout.gap),
                                    color = Ak.TextDim,
                                    style = AkType.meta,
                                )
                                Text(
                                    balance,
                                    Modifier.amountChange(balance),
                                    color = Ak.Text,
                                    style = AkType.summaryAmount,
                                )
                            }
                            Spacer(Modifier.height(AkSpace.xs))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(AkSpace.lg),
                                verticalArrangement = Arrangement.spacedBy(AkSpace.xs),
                            ) {
                                Text("共 ${entryRows.size} 条 · 人民币", color = Ak.TextDim, style = AkType.meta)
                                AkFormattedAmount(
                                    cents = periodIncome,
                                    role = AkAmountRole.META_CURRENCY,
                                    signMode = AkAmountSignMode.INCOME,
                                    color = Ak.Income,
                                )
                                AkFormattedAmount(
                                    cents = periodExpense,
                                    role = AkAmountRole.META_CURRENCY,
                                    signMode = AkAmountSignMode.EXPENSE,
                                    color = Ak.Expense,
                                )
                            }
                        }
                    }
                    AkLine()
                }
            }

            // ---------------------------------------------- 日历热力视图 / 流水列表
            if (displayed == LedgerViewMode.CALENDAR) {
                item(key = "calendar-heatmap") {
                    CalendarHeatmapPanel(
                        data = calendarData,
                        selectedDayKey = effectiveCalendarDay,
                        isCurrentMonth = calendarYear == todayYear && calendarMonth == todayMonth,
                        interactiveGrid = calendarWideGrid,
                        onPrevMonth = {
                            if (calendarMonth == 1) {
                                calendarYear -= 1
                                calendarMonth = 12
                            } else {
                                calendarMonth -= 1
                            }
                            selectedCalendarDay = null
                        },
                        onNextMonth = {
                            if (calendarMonth == 12) {
                                calendarYear += 1
                                calendarMonth = 1
                            } else {
                                calendarMonth += 1
                            }
                            selectedCalendarDay = null
                        },
                        onJumpToday = {
                            calendarYear = todayYear
                            calendarMonth = todayMonth
                            selectedCalendarDay = todayKey
                        },
                        onSelectDay = { key -> selectedCalendarDay = key },
                    )
                }
                item(key = "calendar-day-summary") {
                    val selKey = effectiveCalendarDay ?: todayKey
                    val selExpense = calendarDayEntries
                        .filter { !it.isIncome && !it.isTransfer }
                        .sumOf { it.amountCents }
                    val selIncome = calendarDayEntries
                        .filter { it.isIncome && !it.isTransfer }
                        .sumOf { it.amountCents }
                    val selNet = selIncome - selExpense
                    AkTonalBand(
                        topDivider = true,
                        bottomDivider = true,
                        horizontalPadding = AkLayout.pagePadding,
                        verticalPadding = AkSpace.sm,
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "$selKey · 共 ${calendarDayEntries.size} 笔",
                                color = Ak.TextDim,
                                style = AkType.metaStrong,
                            )
                            Spacer(Modifier.weight(1f))
                            if (calendarDayEntries.isEmpty()) {
                                Text("零支出", color = Ak.Income, style = AkType.metaStrong)
                            } else {
                                AkFormattedAmount(
                                    cents = selNet,
                                    role = AkAmountRole.META_CURRENCY,
                                    signMode = AkAmountSignMode.SIGNED_NET,
                                    color = when {
                                        selNet < 0L -> Ak.Expense
                                        selNet > 0L -> Ak.Income
                                        else -> Ak.TextDim
                                    },
                                )
                            }
                        }
                    }
                }
                if (!calendarWideGrid) {
                    // 窄屏（< 7 × 48dp，如 320dp）：复用 48dp 可点日期列表覆盖当月全部有效日期（含零支出日），点选即地展开当天流水
                    items(calendarData.days, key = { "cal-narrow-${it.dayKey}" }) { cell ->
                        val isSelected = cell.dayKey == effectiveCalendarDay
                        val dayEntries = remember(baseFiltered, cell.dayKey, zone) {
                            baseFiltered.filter { dayKeyOf(it.epochMillis, zone) == cell.dayKey }
                        }
                        val rowInteraction = remember { MutableInteractionSource() }
                        Column(Modifier.fillMaxWidth().testTag("calendar_narrow_day_${cell.dayKey}")) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .background(if (isSelected) Ak.PanelHigh else Color.Transparent)
                                    .selectable(
                                        selected = isSelected,
                                        interactionSource = rowInteraction,
                                        indication = null,
                                    ) { selectedCalendarDay = cell.dayKey }
                                    .sizeIn(minHeight = AkLayout.touch)
                                    .padding(horizontal = AkLayout.pagePadding, vertical = AkSpace.sm),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "${calendarData.month}月${cell.day}日",
                                    color = if (cell.isFuture) Ak.TextFaint else Ak.Text,
                                    style = AkType.bodyStrong,
                                )
                                Spacer(Modifier.width(AkSpace.sm))
                                when {
                                    cell.netExpenseCents > 0L -> {
                                        Box(
                                            Modifier
                                                .size(width = 12.dp, height = 4.dp)
                                                .clip(RoundedCornerShape(AkRadius.pill))
                                                .background(Ak.Expense),
                                        )
                                    }
                                    cell.isZeroSpendDay -> {
                                        Box(Modifier.size(8.dp).border(1.5.dp, Ak.Income, CircleShape))
                                    }
                                }
                                Spacer(Modifier.weight(1f))
                                when {
                                    cell.netExpenseCents > 0L -> {
                                        AkFormattedAmount(
                                            cents = cell.netExpenseCents,
                                            role = AkAmountRole.META_CURRENCY,
                                            signMode = AkAmountSignMode.EXPENSE,
                                            color = Ak.Expense,
                                        )
                                    }
                                    cell.isZeroSpendDay -> {
                                        Text("零支出", color = Ak.Income, style = AkType.metaStrong)
                                    }
                                    else -> {
                                        Text("无数据", color = Ak.TextFaint, style = AkType.meta)
                                    }
                                }
                                Spacer(Modifier.width(AkSpace.sm))
                                AkDisclosure(isSelected)
                            }
                            if (isSelected) {
                                if (dayEntries.isEmpty()) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = AkLayout.pagePadding, vertical = AkSpace.md),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text("当天无收支记录 · 保持零花销好习惯", color = Ak.TextDim, style = AkType.body)
                                    }
                                } else {
                                    dayEntries.forEachIndexed { idx, entry ->
                                        EntryRow(
                                            entry = entry,
                                            compactTime = true,
                                            selectable = false,
                                            checked = false,
                                            showDivider = idx < dayEntries.lastIndex,
                                            onClick = { editing = entry },
                                        )
                                    }
                                }
                            }
                            AkInsetDivider()
                        }
                    }
                } else if (calendarDayEntries.isEmpty()) {
                    item(key = "calendar-day-empty") {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = AkSpace.xl),
                            contentAlignment = Alignment.Center,
                        ) {
                            AkEmpty("当天无收支记录 · 保持零花销好习惯")
                        }
                    }
                } else {
                    items(calendarDayEntries, key = { "cal-${it.orderId}" }) { entry ->
                        EntryRow(
                            entry = entry, compactTime = true,
                            selectable = false,
                            checked = false,
                            onClick = { editing = entry },
                        )
                    }
                }
            } else if (rows.isEmpty()) {
                item(key = "empty") {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        AkEmpty(
                            if (activeFilterCount > 0) {
                                "没有匹配当前搜索/筛选条件的流水，点「重置筛选」可查看全部。"
                            } else if (state.loggedIn) {
                                "还没有记录。\n绑定校园卡可以自动同步；也可以在「我的 → 绑定中心」\n开启微信/支付宝的通知记账，或者点底部「+」。"
                            } else {
                                "还没有记录。\n绑定校园卡可以自动同步；也可以先点底部「+」记一笔，\n或者在「我的 → 绑定中心」里开启微信/支付宝的通知记账。"
                            },
                        )
                    }
                }
            } else {
                items(rows, key = { it.key }) { row ->
                    // Fade additions only. Never move tap targets or leave removed rows visible.
                    Box(Modifier.animateItem(fadeInSpec = tween(AkMotion.selection), placementSpec = null, fadeOutSpec = null)) {
                        when (row) {
                            is LedgerRow.Header -> GroupHeader(row)
                            is LedgerRow.Item -> EntryRow(
                                compactTime = period == LedgerPeriod.DAY,
                                entry = row.entry,
                                selectable = bulkMode,
                                checked = row.entry.orderId in selected,
                                onClick = {
                                    if (bulkMode) {
                                        if (row.entry.orderId in selected) {
                                            selected.remove(row.entry.orderId)
                                        } else {
                                            selected.add(row.entry.orderId)
                                        }
                                    } else {
                                        editing = row.entry
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
        }
        }

        // 左滑删除后的底部撤回提示条（3.5 秒自动消失，避让右下角 FAB）
        androidx.compose.animation.AnimatedVisibility(
            visible = deletedEntry != null, modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically { it } + fadeIn(), exit = fadeOut(),
        ) {
            deletedEntry?.let { deleted ->
            Row(
                Modifier
                    .padding(start = 12.dp, end = 12.dp, bottom = if (showLocalAdd) AkLayout.dock else 8.dp)
                    .fillMaxWidth()
                    .background(Ak.PanelSolid, RoundedCornerShape(10.dp))
                    .border(1.dp, Ak.LineStrong, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(width = 3.dp, height = 16.dp)
                        .background(Ak.Expense),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "已删除「${deleted.merchant}」",
                    color = Ak.Text,
                    style = AkType.body,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(AkSpace.sm))
                TextButton(
                    onClick = { actions.onUndoDelete?.invoke() },
                    contentPadding = PaddingValues(horizontal = AkSpace.sm, vertical = AkSpace.xs),
                ) {
                    Text(
                        "撤销",
                        color = Ak.accentText,
                        style = AkType.control,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            }
        }

        // 右下角单手操作区：下滑过深浮现「回顶」按钮 + 悬浮「+ 记一笔」（非批量模式）
        Row(
            modifier = Modifier.align(Alignment.BottomEnd)
                .height(AkLayout.dock).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AkLayout.gap),
        ) {
            AnimatedVisibility(
                visible = showScrollTop && viewMode == LedgerViewMode.LIST && deletedEntry == null,
                enter = fadeIn() + scaleIn(),
                exit = fadeOut() + scaleOut(),
            ) {
                Box(Modifier.size(48.dp).clip(CircleShape).background(Ak.PanelSolid)
                    .pressBounce { scope.launch { listState.animateScrollToItem(0) } },
                    contentAlignment = Alignment.Center) {
                    Icon(AppIcons.ArrowUp, "回到顶部", tint = Ak.Text)
                }
            }
            if (showLocalAdd && !bulkMode) {
                AkQuickAddFab(onClick = { showAdd = true })
            }
        }
    }

    if (showReviewBatch) {
        ReviewBatchDialog(
            entries = state.entries,
            customCategories = state.customCategories,
            onConfirmEntry = actions.onConfirmEntry,
            onDeleteEntry = actions.onDelete,
            onDismiss = { showReviewBatch = false },
        )
    }

    // 单条删除的二次确认
    pendingSingleDelete?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingSingleDelete = null },
            containerColor = Ak.PanelSolid,
            titleContentColor = Ak.Text,
            textContentColor = Ak.Text,
            title = { Text("删除这条记录？") },
            text = {
                Text(
                    entry.merchant + " · " + yuan(entry.amountCents) + " 元\n\n" +
                        "删除后不会再被同步或重复通知插回来。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (actions.onDeleteWithUndo != null) {
                        actions.onDeleteWithUndo.invoke(entry)
                    } else {
                        actions.onDelete(entry.orderId)
                    }
                    pendingSingleDelete = null
                }) { Text("删除", color = Ak.Expense) }
            },
            dismissButton = {
                TextButton(onClick = { pendingSingleDelete = null }) { Text("取消") }
            },
        )
    }

    if (confirmDelete) {
        val count = selected.size
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = Ak.PanelSolid,
            titleContentColor = Ak.Text,
            textContentColor = Ak.Text,
            title = { Text("删除 $count 条记录？") },
            text = {
                Text(
                    "删除后不会再被同步或重复通知插回来。\n" +
                        "如果这些是误抓的待确认记录，删掉就行；" +
                        "如果里面有真实收支，建议先手动补记再删。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    actions.onDeleteMany(selected.toList())
                    confirmDelete = false
                    bulkMode = false
                    selected.clear()
                }) { Text("删除", color = Ak.Expense) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("取消") }
            },
        )
    }

    editing?.let { entry ->
        CategoryPickerDialog(
            entry = entry,
            onDismiss = { editing = null },
            onPick = { category ->
                actions.onSetCategory(entry.orderId, category)
                editing = null
            },
            onPickWithHistory = actions.onSetCategoryWithHistory?.let { fn ->
                { category, applyToHistory ->
                    fn(entry.orderId, category, applyToHistory)
                    editing = null
                }
            },
            onDelete = {
                pendingSingleDelete = entry
                editing = null
            },
            // 修复 bug：即使历史单边手动标记的内部转账 transferGroupId == null，也必须允许取消标记
            onUnpair = if (entry.isTransfer) {
                {
                    val gid = entry.transferGroupId
                    if (!gid.isNullOrBlank()) {
                        actions.onUnpairTransfer(gid)
                    } else {
                        actions.onMarkTransfer(entry.orderId, false)
                    }
                    editing = null
                }
            } else null,
            onMarkTransfer = if (!entry.isTransfer) {
                {
                    actions.onMarkTransfer(entry.orderId, true)
                    editing = null
                }
            } else null,
            onConfirmAmount = { amountText, income, category ->
                actions.onConfirmEntry(entry.orderId, amountText, income, category)
                editing = null
            },
            onRename = { newName -> actions.onRename(entry.orderId, newName) },
            onRenameWithHistory = actions.onRenameWithHistory?.let { fn ->
                { newName, applyToHistory -> fn(entry.orderId, newName, applyToHistory) }
            },
            accounts = state.accounts.filter { it.enabled },
            timeZoneId = state.schoolTimeZoneId,
            customCategories = state.customCategories,
            availableTags = allAvailableTags,
            onSetTags = actions.onSetTags?.let { fn ->
                { tags -> fn(entry.orderId, tags) }
            },
            onAddCustomCategory = actions.onAddCustomCategory,
            onAddUserTag = actions.onAddUserTag,
            onUpdateEntry = actions.onUpdateEntry?.let { fn ->
                { amountText, income, merchant, category, note, accountId, epochMillis, applyToHistory ->
                    fn(
                        entry.orderId,
                        amountText,
                        income,
                        merchant,
                        category,
                        note,
                        accountId,
                        epochMillis,
                        applyToHistory,
                    )
                    editing = null
                }
            },
            onUpdateEntryWithTags = actions.onUpdateEntryWithTags?.let { fn ->
                { amountText, income, merchant, category, note, accountId, epochMillis, applyToHistory, tags ->
                    fn(
                        entry.orderId,
                        amountText,
                        income,
                        merchant,
                        category,
                        note,
                        accountId,
                        epochMillis,
                        applyToHistory,
                        tags,
                    )
                    editing = null
                }
            },
        )
    }

    if (showAdd) {
        AddEntryDialog(
            accounts = state.accounts.filter { it.enabled },
            recentMerchants = recentMerchants,
            timeZoneId = state.schoolTimeZoneId,
            customCategories = state.customCategories,
            availableTags = allAvailableTags,
            onAddCustomCategory = actions.onAddCustomCategory,
            onAddUserTag = actions.onAddUserTag,
            onOpenAiEntry = actions.onOpenAiEntry?.let { fn ->
                {
                    showAdd = false
                    fn()
                }
            },
            onDismiss = { showAdd = false },
            onConfirm = { amount, income, merchant, category, note, accountId ->
                actions.onAddManual(amount, income, merchant, category, note, accountId)
                showAdd = false
            },
            onConfirmTimed = actions.onAddManualTimed?.let { fn ->
                { amount, income, merchant, category, note, accountId, epochMillis, keepOpen ->
                    fn(amount, income, merchant, category, note, accountId, epochMillis)
                    if (!keepOpen) showAdd = false
                }
            },
            onConfirmWithTags = actions.onAddManualWithTags?.let { fn ->
                { amount, income, merchant, category, note, accountId, epochMillis, tags, keepOpen ->
                    fn(amount, income, merchant, category, note, accountId, epochMillis, tags)
                    if (!keepOpen) showAdd = false
                }
            },
            onConfirmTransfer = actions.onAddTransfer?.let { fn ->
                { fromId, toId, amount, note, epochMillis, keepOpen ->
                    fn(fromId, toId, amount, note, epochMillis)
                    if (!keepOpen) showAdd = false
                }
            },
        )
    }
}

internal data class CalendarDayCell(
    val day: Int,
    val dayKey: String,
    val netExpenseCents: Long,
    val incomeCents: Long,
    val entryCount: Int,
    val isToday: Boolean,
    val isFuture: Boolean,
    val isZeroSpendDay: Boolean,
)

internal data class CalendarMonthData(
    val year: Int,
    val month: Int,
    val leadingBlanks: Int,
    val days: List<CalendarDayCell>,
    val maxExpenseCents: Long,
    val totalExpenseCents: Long,
    val totalIncomeCents: Long,
    val zeroSpendDays: Int,
)

internal fun buildCalendarMonthData(
    year: Int,
    month: Int,
    entries: List<LedgerEntry>,
    todayKey: String,
    zone: TimeZone = AkTimeZone,
): CalendarMonthData {
    val cal = Calendar.getInstance(zone).apply {
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, (month - 1).coerceIn(0, 11))
        set(Calendar.DAY_OF_MONTH, 1)
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
    // 周一为首列：Sunday=1->6, Monday=2->0, ..., Saturday=7->5
    val leadingBlanks = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7
    val monthPrefix = String.format(Locale.US, "%04d-%02d", year, month)
    val byDay = entries
        .filter { monthKeyOf(it.epochMillis, zone) == monthPrefix }
        .groupBy { dayKeyOf(it.epochMillis, zone) }

    val cells = ArrayList<CalendarDayCell>(daysInMonth)
    var maxExpense = 0L
    var totalExpense = 0L
    var totalIncome = 0L
    var zeroSpendDays = 0

    for (day in 1..daysInMonth) {
        val key = String.format(Locale.US, "%04d-%02d-%02d", year, month, day)
        val dayEntries = byDay[key].orEmpty()
        val netExp = dayEntries
            .filter { !it.isIncome && !it.isTransfer }
            .sumOf { it.amountCents }
        val inc = dayEntries
            .filter {
                it.isIncome && !it.isTransfer &&
                    it.kind != LedgerRepository.KIND_NEEDS_REVIEW
            }
            .sumOf { it.amountCents }
        val isFuture = key > todayKey
        val isToday = key == todayKey
        val isZeroSpend = !isFuture && netExp == 0L
        if (netExp > maxExpense) maxExpense = netExp
        totalExpense += netExp
        totalIncome += inc
        if (isZeroSpend) zeroSpendDays++
        cells.add(
            CalendarDayCell(
                day = day,
                dayKey = key,
                netExpenseCents = netExp,
                incomeCents = inc,
                entryCount = dayEntries.size,
                isToday = isToday,
                isFuture = isFuture,
                isZeroSpendDay = isZeroSpend,
            ),
        )
    }
    return CalendarMonthData(
        year = year,
        month = month,
        leadingBlanks = leadingBlanks,
        days = cells,
        maxExpenseCents = maxExpense,
        totalExpenseCents = totalExpense,
        totalIncomeCents = totalIncome,
        zeroSpendDays = zeroSpendDays,
    )
}

internal fun formatCompactYuan(cents: Long): String {
    if (cents <= 0L) return "0"
    val yuanVal = cents / 100.0
    return when {
        cents >= 100_000L -> String.format(Locale.CHINA, "%.1fk", yuanVal / 1000.0)
        cents % 100L == 0L -> (cents / 100L).toString()
        cents % 10L == 0L -> String.format(Locale.CHINA, "%.1f", yuanVal)
        else -> String.format(Locale.CHINA, "%.2f", yuanVal)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CalendarHeatmapPanel(
    data: CalendarMonthData,
    selectedDayKey: String?,
    isCurrentMonth: Boolean,
    interactiveGrid: Boolean,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onJumpToday: () -> Unit,
    onSelectDay: (String) -> Unit,
) {
    // 方案 A（§5.3）：禁止任何横向滚动以免抢占 HorizontalPager 手势。
    // 宽屏（≥ 7 × 48dp，如 360dp）使用 12dp 左右外边距、0 格间距、48dp 无重叠触区网格；
    // 窄屏（< 7 × 48dp，如 320dp）将七列网格转为只读热力概览（仅暴露月摘要语义），点击选日交给下方 48dp 日期列表。
    val outerHorizontalPadding = if (interactiveGrid) AkSpace.md else AkLayout.pagePadding
    val overviewSummary = "${data.year}年${data.month}月热力概览，月支出 ${formatSpokenRmb(data.totalExpenseCents, AkAmountSignMode.UNSIGNED)}，零支出 ${data.zeroSpendDays} 天"

    AkFocusBlock(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = outerHorizontalPadding, vertical = AkSpace.sm),
        contentPadding = 0.dp,
    ) {
        Column(Modifier.fillMaxWidth()) {
            // 月份切换栏
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AkSpace.md, vertical = AkSpace.xs),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onPrevMonth,
                    contentPadding = PaddingValues(horizontal = AkSpace.sm, vertical = AkSpace.xs),
                ) {
                    Icon(AppIcons.ChevronLeft, null, Modifier.size(18.dp), tint = Ak.TextDim)
                    Text("上月", color = Ak.TextDim, style = AkType.metaStrong)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${data.year}年${data.month}月",
                        color = Ak.Text,
                        style = AkType.bodyStrong,
                        fontWeight = FontWeight.Bold,
                    )
                    if (!isCurrentMonth) {
                        Spacer(Modifier.width(AkSpace.xs))
                        TextButton(onClick = onJumpToday, contentPadding = PaddingValues(horizontal = AkSpace.xs)) {
                            Text("回本月", color = Ak.accentText, style = AkType.metaStrong)
                        }
                    }
                }
                TextButton(
                    onClick = onNextMonth,
                    contentPadding = PaddingValues(horizontal = AkSpace.sm, vertical = AkSpace.xs),
                ) {
                    Text("下月", color = Ak.TextDim, style = AkType.metaStrong)
                    Icon(AppIcons.ChevronRight, null, Modifier.size(18.dp), tint = Ak.TextDim)
                }
            }

            // 本月热力汇总
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = AkSpace.md, end = AkSpace.md, bottom = AkSpace.sm),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "月支出 ${formatCurrencyUnsigned(data.totalExpenseCents)}",
                    color = Ak.Expense,
                    style = AkType.metaStrong,
                )
                Text(
                    "0花省钱 ${data.zeroSpendDays} 天",
                    color = Ak.Income,
                    style = AkType.metaStrong,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            // 七列热力网格：0 横滑、0 格间距（靠格内 2dp 内边距形成视觉缝隙）
            val gridModifier = if (interactiveGrid) {
                Modifier.fillMaxWidth().testTag("calendar_interactive_grid")
            } else {
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AkSpace.sm)
                    .testTag("calendar_readonly_overview")
                    .clearAndSetSemantics { contentDescription = overviewSummary }
            }
            Column(gridModifier) {
                // 周一至周日表头
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = AkSpace.xs),
                ) {
                    listOf("一", "二", "三", "四", "五", "六", "日").forEach { wd ->
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            Text(wd, color = Ak.TextFaint, style = AkType.metaStrong)
                        }
                    }
                }

                // 日历网格
                val slots: List<CalendarDayCell?> = buildList {
                    repeat(data.leadingBlanks) { add(null) }
                    addAll(data.days)
                    while (size % 7 != 0) add(null)
                }
                val cellShape = RoundedCornerShape(AkRadius.chip)
                slots.chunked(7).forEach { week ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Max),
                    ) {
                        week.forEach { cell ->
                            if (cell == null) {
                                Spacer(
                                    Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .defaultMinSize(minHeight = if (interactiveGrid) AkLayout.touch else 36.dp),
                                )
                            } else {
                                val isSelected = cell.dayKey == selectedDayKey
                                val heatRatio = if (cell.netExpenseCents > 0L && data.maxExpenseCents > 0L) {
                                    (cell.netExpenseCents.toFloat() / data.maxExpenseCents.toFloat()).coerceIn(0f, 1f)
                                } else {
                                    0f
                                }
                                val bgColor = when {
                                    cell.netExpenseCents > 0L -> Ak.Expense.copy(alpha = 0.08f + 0.28f * heatRatio)
                                    cell.isZeroSpendDay -> Ak.Income.copy(alpha = 0.11f)
                                    else -> Color.Transparent
                                }
                                val borderColor = when {
                                    isSelected -> Ak.accent
                                    cell.isToday -> Ak.accentSoft
                                    else -> Color.Transparent
                                }
                                val borderWidth = if (isSelected) 1.5.dp else 0.5.dp
                                val daySpoken = buildString {
                                    append("${data.month}月${cell.day}日，")
                                    when {
                                        cell.netExpenseCents > 0L -> append("支出 ${formatAbsYuan(cell.netExpenseCents)} 元人民币")
                                        cell.isZeroSpendDay -> append("零支出")
                                        else -> append("无数据")
                                    }
                                }
                                val cellOuterMod = if (interactiveGrid) {
                                    val dayInteraction = remember { MutableInteractionSource() }
                                    Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .sizeIn(minWidth = AkLayout.touch, minHeight = AkLayout.touch)
                                        .selectable(
                                            selected = isSelected,
                                            interactionSource = dayInteraction,
                                            indication = null,
                                        ) { onSelectDay(cell.dayKey) }
                                        .semantics { contentDescription = daySpoken }
                                        .padding(2.dp)
                                } else {
                                    Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .defaultMinSize(minHeight = 36.dp)
                                        .padding(2.dp)
                                }
                                Box(cellOuterMod) {
                                    Column(
                                        Modifier
                                            .fillMaxSize()
                                            .background(bgColor, cellShape)
                                            .border(borderWidth, borderColor, cellShape)
                                            .padding(vertical = AkSpace.xs, horizontal = 2.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            cell.day.toString(),
                                            color = when {
                                                isSelected -> Ak.Text
                                                cell.isFuture -> Ak.TextFaint
                                                else -> Ak.Text
                                            },
                                            style = AkType.meta,
                                            fontWeight = if (isSelected || cell.isToday) FontWeight.Bold else FontWeight.Normal,
                                        )
                                        when {
                                            cell.netExpenseCents > 0L -> {
                                                // 实心横条表达支出强度，与零支出空心圆环形成非纯色区分
                                                Box(
                                                    Modifier
                                                        .size(width = (10f + 10f * heatRatio).dp, height = 3.dp)
                                                        .clip(RoundedCornerShape(AkRadius.pill))
                                                        .background(Ak.Expense),
                                                )
                                            }
                                            cell.isZeroSpendDay -> {
                                                // 空心圆环表达零支出，与未来无数据空白区分
                                                Box(
                                                    Modifier
                                                        .size(6.dp)
                                                        .border(1.5.dp, Ak.Income, CircleShape),
                                                )
                                            }
                                            else -> Spacer(Modifier.height(6.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 热力图例（明确区分零支出、无数据与支出热力强弱）
            Spacer(Modifier.height(AkSpace.sm))
            FlowRow(
                Modifier
                    .fillMaxWidth()
                    .padding(start = AkSpace.md, end = AkSpace.md, bottom = AkSpace.md),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(AkSpace.xs),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AkSpace.xs),
                ) {
                    Box(Modifier.size(7.dp).border(1.5.dp, Ak.Income, CircleShape))
                    Text("0花省钱日", color = Ak.TextDim, style = AkType.meta)
                    Spacer(Modifier.width(AkSpace.xs))
                    Box(Modifier.size(7.dp).border(0.5.dp, Ak.LineStrong, RoundedCornerShape(2.dp)))
                    Text("无数据", color = Ak.TextFaint, style = AkType.meta)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AkSpace.xs),
                ) {
                    Text("低", color = Ak.TextFaint, style = AkType.meta)
                    listOf(0.10f, 0.18f, 0.27f, 0.36f).forEach { alpha ->
                        Box(
                            Modifier
                                .size(9.dp)
                                .background(Ak.Expense.copy(alpha = alpha), RoundedCornerShape(2.dp)),
                        )
                    }
                    Text("高支出", color = Ak.TextFaint, style = AkType.meta)
                }
            }
        }
    }
}

/** 资产页与流水页共用的悬浮「+ 记一笔」按钮（AI 品牌风格下自动切换为圆角渐变 + 品牌角标） */
@Composable
internal fun AkQuickAddFab(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val brand = Ak.isBrandStyle
    val shape = if (brand) RoundedCornerShape(16.dp) else RoundedCornerShape(0.dp)
    Box(
        modifier
            .height(50.dp)
            .sizeIn(minWidth = 128.dp)
            .clip(shape)
            .background(Ak.accent)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "+ 记一笔",
            modifier = Modifier.padding(horizontal = AkSpace.lg),
            color = Ak.onAccent,
            style = AkType.bodyStrong,
            fontWeight = FontWeight.Bold,
        )
        if (brand) {
            BrandEmblem(
                style = Ak.visualStyle,
                size = 10.dp,
                brush = androidx.compose.ui.graphics.SolidColor(Color.White.copy(alpha = 0.9f)),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = AkSpace.xs, end = AkSpace.xs),
            )
        }
    }
}

/** 周期选择：方舟那种细边框小方块，选中时填主题色 */
@Composable
private fun AkPeriodChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val shape = AkLayout.segment
    Box(
        Modifier
            .clip(shape)
            .background(akChipBackground(selected))
            .selectable(selected = selected, interactionSource = interaction, indication = null, onClick = onClick)
            .sizeIn(minWidth = AkLayout.touch, minHeight = AkLayout.touch)
            .padding(horizontal = AkSpace.sm),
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

/** 分组表头：日期 + 单一主金额（带 ¥ 的当日净额，避免 320dp 塞双金额） */
@Composable
private fun GroupHeader(row: LedgerRow.Header) {
    val net = row.incomeCents - row.expenseCents
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = AkLayout.pagePadding, end = AkLayout.pagePadding, top = AkSpace.lg, bottom = AkSpace.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(row.title, color = Ak.TextDim, style = AkType.metaStrong, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            AkFormattedAmount(
                cents = net,
                role = AkAmountRole.META_CURRENCY,
                signMode = AkAmountSignMode.SIGNED_NET,
                color = when {
                    net > 0L -> Ak.Income
                    net < 0L -> Ak.Expense
                    else -> Ak.TextDim
                },
            )
        }
        AkInsetDivider()
    }
}

internal val AkTimeZone: TimeZone get() = SchoolTime.zoneOf("Asia/Shanghai")

internal fun dayKeyOf(epochMillis: Long, zone: TimeZone = AkTimeZone): String {
    val cal = Calendar.getInstance(zone).apply { timeInMillis = epochMillis }
    return String.format(
        "%04d-%02d-%02d",
        cal.get(Calendar.YEAR),
        cal.get(Calendar.MONTH) + 1,
        cal.get(Calendar.DAY_OF_MONTH),
    )
}

internal fun monthKeyOf(epochMillis: Long, zone: TimeZone = AkTimeZone): String =
    dayKeyOf(epochMillis, zone).substring(0, 7)

internal fun yearKeyOf(epochMillis: Long, zone: TimeZone = AkTimeZone): String =
    dayKeyOf(epochMillis, zone).substring(0, 4)

/**
 * 把流水按周期分组（统一使用 [SchoolTime.zoneOf] 时区）。
 */
internal fun groupEntries(
    entries: List<LedgerEntry>,
    period: LedgerPeriod,
    timeZoneId: String = "Asia/Shanghai",
): List<LedgerRow> {
    if (period == LedgerPeriod.ALL) {
        return entries.map { LedgerRow.Item(it) }
    }
    val zone = SchoolTime.zoneOf(timeZoneId)

    val rows = ArrayList<LedgerRow>()
    var currentKey: String? = null
    var income = 0L
    var expense = 0L

    entries.forEach { entry ->
        val key = when (period) {
            LedgerPeriod.DAY -> dayKeyOf(entry.epochMillis, zone)
            LedgerPeriod.MONTH -> monthKeyOf(entry.epochMillis, zone)
            else -> yearKeyOf(entry.epochMillis, zone)
        }

        if (key != currentKey) {
            if (currentKey != null) {
                val idx = rows.indexOfLast { it is LedgerRow.Header }
                val old = rows[idx] as LedgerRow.Header
                rows[idx] = old.copy(incomeCents = income, expenseCents = expense)
            }
            income = 0L
            expense = 0L
            currentKey = key
            rows.add(
                LedgerRow.Header(
                    key = "header-$key",
                    title = key,
                    latin = period.latin,
                    incomeCents = 0L,
                    expenseCents = 0L,
                ),
            )
        }
        if (!entry.isTransfer) {
            if (entry.isIncome) income += entry.amountCents else expense += entry.amountCents
        }
        rows.add(LedgerRow.Item(entry))
    }
    if (currentKey != null) {
        val idx = rows.indexOfLast { it is LedgerRow.Header }
        val old = rows[idx] as LedgerRow.Header
        rows[idx] = old.copy(incomeCents = income, expenseCents = expense)
    }
    return rows
}

/**
 * 周期条的可选项（按实际流水历史跨度构建，去掉未来日期占位，突破 ±15 天 / ±6 月硬限制）。
 *
 * - 日：默认近 30 天（截至今天，不含未来），并自动并入所有更早的历史有账日期，可浏览任意久远的记录；
 * - 月：默认近 12 个月（截至本月，不含未来），若有更早流水则连续延伸至最早月份（最多 10 年）；
 * - 年：从最早流水年份（至少近 3 年）连续到今年，不含未来年份。
 * 返回 `筛选键 to 显示文本`，键与分组表头（[dayKeyOf] 等）严格一致。
 */
internal fun buildPeriodStrip(
    period: LedgerPeriod,
    nowMillis: Long,
    entries: List<LedgerEntry> = emptyList(),
    zone: TimeZone = AkTimeZone,
): List<Pair<String, String>> {
    if (period == LedgerPeriod.ALL) return emptyList()
    val nowCal = Calendar.getInstance(zone).apply { timeInMillis = nowMillis }
    val curYear = nowCal.get(Calendar.YEAR)

    return when (period) {
        LedgerPeriod.DAY -> {
            val todayKey = dayKeyOf(nowMillis, zone)
            val keys = LinkedHashSet<String>()
            entries.forEach { e ->
                val k = dayKeyOf(e.epochMillis, zone)
                if (k <= todayKey) keys += k
            }
            val cal = Calendar.getInstance(zone)
            for (offset in -29..0) {
                cal.timeInMillis = nowMillis
                cal.add(Calendar.DAY_OF_MONTH, offset)
                keys += dayKeyOf(cal.timeInMillis, zone)
            }
            keys.sorted().map { key ->
                val label = if (key == todayKey) {
                    "今天"
                } else {
                    val y = key.substring(0, 4).toIntOrNull() ?: curYear
                    val m = key.substring(5, 7).toIntOrNull() ?: 1
                    val d = key.substring(8, 10).toIntOrNull() ?: 1
                    if (y == curYear) "$m.$d" else "${y % 100}.$m.$d"
                }
                key to label
            }
        }
        LedgerPeriod.MONTH -> {
            val thisMonthKey = monthKeyOf(nowMillis, zone)
            val curYearMonth = curYear * 12 + nowCal.get(Calendar.MONTH)
            var earliestYearMonth = curYearMonth - 11
            entries.forEach { e ->
                val k = monthKeyOf(e.epochMillis, zone)
                if (k <= thisMonthKey && k.length == 7) {
                    val y = k.substring(0, 4).toIntOrNull() ?: return@forEach
                    val m = k.substring(5, 7).toIntOrNull() ?: return@forEach
                    val ym = y * 12 + (m - 1)
                    if (ym < earliestYearMonth) earliestYearMonth = ym
                }
            }
            earliestYearMonth = earliestYearMonth.coerceAtLeast(curYearMonth - 119)
            (earliestYearMonth..curYearMonth).map { ym ->
                val y = ym / 12
                val m = ym % 12 + 1
                val key = String.format("%04d-%02d", y, m)
                val label = when {
                    key == thisMonthKey -> "本月"
                    y == curYear -> "${m}月"
                    else -> "${y % 100}.${m}月"
                }
                key to label
            }
        }
        LedgerPeriod.YEAR -> {
            var earliestYear = curYear - 2
            entries.forEach { e ->
                val y = yearKeyOf(e.epochMillis, zone).toIntOrNull() ?: return@forEach
                if (y in 2000..curYear && y < earliestYear) earliestYear = y
            }
            (earliestYear..curYear).map { y ->
                val key = y.toString()
                val label = if (y == curYear) "今年" else key
                key to label
            }
        }
        LedgerPeriod.ALL -> emptyList()
    }
}

@Composable
private fun PeriodStrip(
    items: List<Pair<String, String>>,
    selectedKey: String?,
    expanded: Boolean,
    onSelect: (String) -> Unit,
    onToggle: () -> Unit,
) {
    if (items.isEmpty()) return
    val selectedIndex = items.indexOfFirst { it.first == selectedKey }.takeIf { it >= 0 }
        ?: items.lastIndex

    Column(
        Modifier
            .fillMaxWidth()
            .background(Ak.Scrim),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = AkSpace.md, end = AkSpace.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (expanded) "全部 ${items.size} 项（最新在前）" else "左右滑动翻阅历史",
                color = Ak.TextFaint,
                style = AkType.meta,
            )
            Spacer(Modifier.weight(1f))
            val latestKey = items.last().first
            if (selectedKey != latestKey) {
                TextButton(onClick = { onSelect(latestKey) }) {
                    Text("回${items.last().second}", color = Ak.TextDim, style = AkType.metaStrong)
                }
            }
            TextButton(onClick = onToggle) {
                Text(if (expanded) "收起" else "展开", color = Ak.accentText, style = AkType.metaStrong)
            }
        }
        if (expanded) {
            val newestFirst = items.asReversed()
            val columns = if (LocalDensity.current.fontScale > 1.15f) 3 else 4
            Column(Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
                newestFirst.chunked(columns).forEach { row ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        row.forEach { (key, label) ->
                            Box(Modifier.weight(1f)) {
                                StripChip(key, label, key == selectedKey, onSelect)
                            }
                        }
                        repeat(columns - row.size) { Box(Modifier.weight(1f)) {} }
                    }
                }
            }
        } else {
            val listState = rememberLazyListState(
                initialFirstVisibleItemIndex = (selectedIndex - 3).coerceAtLeast(0),
            )
            LazyRow(
                state = listState,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(items, key = { it.first }) { (key, label) ->
                    StripChip(key, label, key == selectedKey, onSelect)
                }
            }
            LaunchedEffect(selectedKey, items.size) {
                listState.animateScrollToItem((selectedIndex - 3).coerceAtLeast(0))
            }
        }
    }
}

@Composable
private fun StripChip(
    key: String,
    label: String,
    selected: Boolean,
    onSelect: (String) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .fillMaxWidth()
            .background(akChipBackground(selected))
            .selectable(selected = selected, interactionSource = interaction, indication = null) { onSelect(key) }
            .sizeIn(minWidth = AkLayout.touch, minHeight = AkLayout.touch)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = akChipText(selected),
            style = AkType.metaStrong,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}
