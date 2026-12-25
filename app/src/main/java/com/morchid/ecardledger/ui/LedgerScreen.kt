package com.morchid.ecardledger.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.morchid.ecardledger.data.AutoCategory
import com.morchid.ecardledger.data.LedgerEntry
import com.morchid.ecardledger.data.LedgerRepository
import com.morchid.ecardledger.data.school.SchoolTime
import java.util.Calendar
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LedgerScreen(
    state: UiState,
    actions: HomeActions = HomeActions(),
) {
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

    val filtered = remember(
        state.visibleEntries, dateFilter, monthFilter, yearFilter,
        searchQuery, categoryFilter, tagFilter, directionFilter, zone,
    ) {
        val byPeriod = when {
            dateFilter != null -> state.visibleEntries.filter { dayKeyOf(it.epochMillis, zone) == dateFilter }
            monthFilter != null -> state.visibleEntries.filter { monthKeyOf(it.epochMillis, zone) == monthFilter }
            yearFilter != null -> state.visibleEntries.filter { yearKeyOf(it.epochMillis, zone) == yearFilter }
            else -> state.visibleEntries
        }
        filterLedgerEntries(byPeriod, searchQuery, categoryFilter, directionFilter, tagFilter)
    }
    val rows = remember(filtered, period, state.schoolTimeZoneId) {
        groupEntries(filtered, period, state.schoolTimeZoneId)
    }
    val entryRows = rows.filterIsInstance<LedgerRow.Item>()

    val stripItems = remember(period, state.entries, zone) {
        buildPeriodStrip(period, System.currentTimeMillis(), state.entries, zone)
    }
    val selectedKey = dateFilter ?: monthFilter ?: yearFilter

    val recentMerchants = remember(state.entries) {
        state.entries.asSequence()
            .filter { !it.isTransfer && it.kind != LedgerRepository.KIND_NEEDS_REVIEW }
            .map { it.merchant.trim() }
            .filter { it.isNotEmpty() && !LedgerRepository.isGenericMerchant(it) }
            .distinct()
            .take(8)
            .toList()
    }

    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = state.loading || pullRequested,
            onRefresh = {
                if (!state.loading && state.syncBlockedReason == null) {
                    pullRequested = true
                    actions.onSync()
                }
            },
            modifier = Modifier.fillMaxSize(),
        ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 84.dp),
        ) {
            item(key = "hero") {
                HeroBanner(refs = state.heroImages, height = 118.dp)
            }
            item(key = "controls") {
                Column {
                    // ---------------------------------------------- 周期选择
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(Ak.Scrim)
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LedgerPeriod.entries.forEach { p ->
                            AkPeriodChip(
                                label = p.label,
                                latin = p.latin,
                                selected = period == p,
                                onClick = {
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
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier
                                .weight(1f)
                                .height(1.dp)
                                .background(Ak.Line),
                        )
                    }

                    // ---------------------------------------------- 日期条（无未来占位，覆盖真实历史跨度）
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

                    // ---------------------------------------------- 账户筛选
                    if (state.accounts.isNotEmpty()) {
                        AccountChips(
                            state = state,
                            onSelect = actions.onSelectAccount,
                            onToggleReview = actions.onToggleReviewOnly,
                        )
                        Spacer(Modifier.height(6.dp))
                    }

                    // ---------------------------------------------- 待确认连续卡片批处理入口
                    if (state.needsReviewCount > 0 && !bulkMode) {
                        val batchInteraction = remember { MutableInteractionSource() }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 2.dp)
                                .background(Ak.PanelHigh)
                                .border(1.dp, Ak.Line)
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(width = 3.dp, height = 14.dp)
                                    .background(Ak.Warning),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "有 ${state.needsReviewCount} 条待确认记录（未读到金额）",
                                color = Ak.Text,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "逐条快速处理 ›",
                                color = Ak.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clickable(
                                        interactionSource = batchInteraction,
                                        indication = null,
                                    ) { showReviewBatch = true }
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                    }

                    // ---------------------------------------------- 工具条
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "共 " + entryRows.size + " 条 · " + period.latin,
                            color = Ak.TextDim,
                            fontSize = 11.sp,
                            letterSpacing = 0.6.sp,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            if (bulkMode) {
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
                                        color = Ak.accent,
                                        fontSize = 12.sp,
                                    )
                                }
                                TextButton(
                                    onClick = { confirmDelete = true },
                                    enabled = selected.isNotEmpty(),
                                ) {
                                    Text("删除 " + selected.size + " 条", color = Ak.Expense, fontSize = 12.sp)
                                }
                                TextButton(onClick = { bulkMode = false; selected.clear() }) {
                                    Text("完成", color = Ak.TextDim, fontSize = 12.sp)
                                }
                            } else {
                                TextButton(onClick = { filterBarOpen = !filterBarOpen }) {
                                    Text(
                                        if (activeFilterCount > 0) "筛选($activeFilterCount)" else "搜索",
                                        color = if (filterBarOpen || activeFilterCount > 0) Ak.accent else Ak.TextDim,
                                        fontSize = 12.sp,
                                    )
                                }
                                if (entryRows.isNotEmpty()) {
                                    TextButton(onClick = { bulkMode = true }) {
                                        Text("批量", color = Ak.TextDim, fontSize = 12.sp)
                                    }
                                }
                                TextButton(
                                    onClick = actions.onSync,
                                    enabled = !state.loading && state.syncBlockedReason == null,
                                ) {
                                    Text(
                                        if (state.loading) "同步中…" else "同步",
                                        color = if (state.syncBlockedReason == null) Ak.TextDim else Ak.TextFaint,
                                        fontSize = 12.sp,
                                    )
                                }
                                TextButton(onClick = { showAdd = true }) {
                                    Text("+ 记一笔", color = Ak.accent, fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    // ---------------------------------------------- 搜索与分类/方向筛选面板
                    if (filterBarOpen || activeFilterCount > 0) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .background(Ak.Scrim)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            if (filterBarOpen) {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    placeholder = { Text("搜商户 / 备注 / #标签 / 原始通知文本", fontSize = 12.sp) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Spacer(Modifier.height(6.dp))
                            }
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                LedgerDirectionFilter.entries.forEach { dir ->
                                    FilterChip(
                                        selected = directionFilter == dir,
                                        onClick = { directionFilter = dir },
                                        label = { Text(dir.label, fontSize = 11.sp) },
                                    )
                                }
                                if (activeFilterCount > 0) {
                                    TextButton(onClick = {
                                        searchQuery = ""
                                        categoryFilter = null
                                        tagFilter = null
                                        directionFilter = LedgerDirectionFilter.ALL
                                    }) {
                                        Text("重置筛选", color = Ak.accent, fontSize = 11.sp)
                                    }
                                }
                            }
                            if (filterBarOpen) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    FilterChip(
                                        selected = categoryFilter == null,
                                        onClick = { categoryFilter = null },
                                        label = { Text("全部分类", fontSize = 11.sp) },
                                    )
                                    allTopCategories.forEach { cat ->
                                        FilterChip(
                                            selected = categoryFilter == cat,
                                            onClick = { categoryFilter = if (categoryFilter == cat) null else cat },
                                            label = { Text(cat, fontSize = 11.sp) },
                                        )
                                    }
                                }
                                if (allAvailableTags.isNotEmpty()) {
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        FilterChip(
                                            selected = tagFilter == null,
                                            onClick = { tagFilter = null },
                                            label = { Text("全部标签", fontSize = 11.sp) },
                                        )
                                        allAvailableTags.forEach { tag ->
                                            FilterChip(
                                                selected = tagFilter == tag,
                                                onClick = { tagFilter = if (tagFilter == tag) null else tag },
                                                label = { Text("#$tag", fontSize = 11.sp) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // ---------------------------------------------- 当前周期的合计
                    val periodIncome = filtered.filter { it.isIncome && !it.isTransfer }.sumOf { it.amountCents }
                    val periodExpense = filtered.filter { !it.isIncome && !it.isTransfer }.sumOf { it.amountCents }
                    val periodNet = periodIncome - periodExpense
                    val periodTransfer = filtered.filter { it.isTransfer }.sumOf { it.amountCents }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(Ak.Scrim)
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            when (period) {
                                LedgerPeriod.DAY -> "当日合计"
                                LedgerPeriod.MONTH -> "当月合计"
                                LedgerPeriod.YEAR -> "当年合计"
                                LedgerPeriod.ALL -> "全部合计"
                            },
                            color = Ak.TextDim,
                            fontSize = 11.sp,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            "+" + yuan(periodIncome),
                            color = Ak.Income,
                            fontSize = 12.sp,
                            style = TextStyle(fontFeatureSettings = AkTnumFeature),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "-" + yuan(periodExpense),
                            color = Ak.Expense,
                            fontSize = 12.sp,
                            style = TextStyle(fontFeatureSettings = AkTnumFeature),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "结余 " + (if (periodNet < 0) "-" else "+") + yuan(kotlin.math.abs(periodNet)),
                            color = Ak.Text,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            style = TextStyle(fontFeatureSettings = AkTnumFeature),
                        )
                    }
                    if (periodTransfer > 0L) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(Ak.Scrim)
                                .padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
                        ) {
                            Text(
                                "已排除内部转账 ¥" + yuan(periodTransfer) + "（不计入收支）",
                                color = Ak.TextFaint,
                                fontSize = 10.sp,
                            )
                        }
                    }
                    AkLine()
                }
            }

            // ---------------------------------------------- 列表
            if (rows.isEmpty()) {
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
                                "还没有记录。\n绑定校园卡可以自动同步；也可以在「我的 → 绑定中心」\n开启微信/支付宝的通知记账，或者点右下角「+」。"
                            } else {
                                "还没有记录。\n绑定校园卡可以自动同步；也可以先点右下角「+」记一笔，\n或者在「我的 → 绑定中心」里开启微信/支付宝的通知记账。"
                            },
                        )
                    }
                }
            } else {
                items(rows, key = { it.key }) { row ->
                    when (row) {
                        is LedgerRow.Header -> GroupHeader(row)
                        is LedgerRow.Item -> EntryRow(
                            entry = row.entry,
                            accountLabel = state.accounts
                                .firstOrNull { it.id == row.entry.accountId }?.name,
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

        // 右下角单手操作区：下滑过深浮现「回顶」按钮 + 悬浮「+ 记一笔」（非批量模式）
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AnimatedVisibility(
                visible = showScrollTop,
                enter = fadeIn() + scaleIn(),
                exit = fadeOut() + scaleOut(),
            ) {
                val topInteraction = remember { MutableInteractionSource() }
                Box(
                    Modifier
                        .size(42.dp)
                        .background(Ak.PanelSolid)
                        .border(1.dp, Ak.LineStrong)
                        .clickable(
                            interactionSource = topInteraction,
                            indication = null,
                        ) {
                            scope.launch { listState.animateScrollToItem(0) }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "↑",
                        color = Ak.Text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            if (!bulkMode) {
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
                    actions.onDelete(entry.orderId)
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
            .size(50.dp)
            .clip(shape)
            .background(Ak.accentBrush)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "+",
            color = Ak.onAccent,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
        )
        if (brand) {
            BrandEmblem(
                style = Ak.visualStyle,
                size = 10.dp,
                brush = androidx.compose.ui.graphics.SolidColor(Color.White.copy(alpha = 0.9f)),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 6.dp, end = 6.dp),
            )
        }
    }
}

/** 周期选择：方舟那种细边框小方块，选中时填主题色 */
@Composable
private fun AkPeriodChip(
    label: String,
    latin: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .background(akChipBackground(selected))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                color = akChipText(selected),
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            )
            Spacer(Modifier.width(5.dp))
            Text(
                latin,
                color = if (selected) AkSelectedInkDim else Ak.TextFaint,
                fontSize = 9.sp,
                letterSpacing = 1.2.sp,
            )
        }
    }
}

private val AkSelectedInkDim: androidx.compose.ui.graphics.Color
    get() = Ak.onAccent.copy(alpha = 0.6f)

/** 分组表头：日期 + 该组收支合计 */
@Composable
private fun GroupHeader(row: LedgerRow.Header) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(Ak.PanelHigh)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .width(2.dp)
                    .height(12.dp)
                    .background(Ak.accent),
            )
            Spacer(Modifier.width(8.dp))
            Text(row.title, color = Ak.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(6.dp))
            Text(row.latin, color = Ak.TextFaint, fontSize = 9.sp, letterSpacing = 1.4.sp)
            Spacer(Modifier.weight(1f))
            if (row.incomeCents > 0) {
                Text(
                    "+" + yuan(row.incomeCents),
                    color = Ak.Income,
                    fontSize = 11.sp,
                    style = TextStyle(fontFeatureSettings = AkTnumFeature),
                )
                Spacer(Modifier.width(8.dp))
            }
            if (row.expenseCents > 0) {
                Text(
                    "-" + yuan(row.expenseCents),
                    color = Ak.Expense,
                    fontSize = 11.sp,
                    style = TextStyle(fontFeatureSettings = AkTnumFeature),
                )
            }
        }
        AkLine()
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
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (expanded) "全部 ${items.size} 项（最新在前）" else "左右滑动翻阅历史",
                color = Ak.TextFaint,
                fontSize = 10.sp,
                letterSpacing = 0.5.sp,
            )
            Spacer(Modifier.weight(1f))
            val latestKey = items.last().first
            if (selectedKey != latestKey) {
                TextButton(onClick = { onSelect(latestKey) }) {
                    Text("回${items.last().second}", color = Ak.TextDim, fontSize = 11.sp)
                }
            }
            TextButton(onClick = onToggle) {
                Text(if (expanded) "收起" else "展开", color = Ak.accent, fontSize = 11.sp)
            }
        }
        if (expanded) {
            val newestFirst = items.asReversed()
            Column(Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
                newestFirst.chunked(5).forEach { row ->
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
                        repeat(5 - row.size) { Box(Modifier.weight(1f)) {} }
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
            .clickable(interactionSource = interaction, indication = null) { onSelect(key) }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) Ak.onAccent else Ak.Text,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        )
    }
}
