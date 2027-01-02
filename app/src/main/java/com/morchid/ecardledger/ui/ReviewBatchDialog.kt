package com.morchid.ecardledger.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.morchid.ecardledger.data.AmountExpression
import com.morchid.ecardledger.data.AutoCategory
import com.morchid.ecardledger.data.EntrySource
import com.morchid.ecardledger.data.LedgerEntry
import com.morchid.ecardledger.data.LedgerRepository

/** 纯函数：计算待确认连续批处理队列（过滤掉本轮已跳过的记录） */
internal fun nextReviewQueue(
    allEntries: List<LedgerEntry>,
    skippedIds: Set<String>,
): List<LedgerEntry> = allEntries.filter {
    it.kind == LedgerRepository.KIND_NEEDS_REVIEW && it.orderId !in skippedIds
}

/**
 * 「待确认」连续卡片批处理弹窗：
 * 适合集中处理多条未识别到金额的红包 / 转账待确认记录，
 * 填完金额或点删除/跳过后自动切到下一张卡片，无需反复点开关闭弹窗。
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun ReviewBatchDialog(
    entries: List<LedgerEntry>,
    customCategories: List<String> = emptyList(),
    onConfirmEntry: (orderId: String, amountText: String, isIncome: Boolean, category: String) -> Unit,
    onDeleteEntry: (orderId: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val allPending = remember(entries) {
        entries.filter { it.kind == LedgerRepository.KIND_NEEDS_REVIEW }
    }
    var skippedIds by remember { mutableStateOf(setOf<String>()) }
    var handledCount by remember { mutableIntStateOf(0) }
    val initialTotal = remember { allPending.size.coerceAtLeast(1) }

    val queue = remember(allPending, skippedIds) { nextReviewQueue(allPending, skippedIds) }
    val head = queue.firstOrNull()
    val categoryTree = remember(customCategories) { AutoCategory.mergedTree(customCategories) }
    val topCategories = remember(categoryTree) { categoryTree.keys.toList() }
    val dismissKeyboard = rememberDismissKeyboard()

    val doneCount = (handledCount + skippedIds.size).coerceAtMost(initialTotal)
    val progress = if (initialTotal > 0) doneCount.toFloat() / initialTotal else 1f
    val reduced = rememberReducedMotion()
    EntrySheet(onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(18.dp),
        ) {
            // ------------------------------------------------ 顶部标题与进度
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "待确认快速处理",
                        color = Ak.Text,
                        style = AkType.titleBar,
                    )
                    Text(
                        if (head != null) {
                            "剩余 ${queue.size} 条 · 已处理 $handledCount 条"
                        } else {
                            "本批处理完成"
                        },
                        color = Ak.TextDim,
                        style = AkType.meta,
                    )
                }
                TextButton(onClick = onDismiss) {
                    Text("关闭", color = Ak.TextDim)
                }
            }
            Spacer(Modifier.height(8.dp))
            AkProgress(fraction = if (head == null) 1f else progress, color = Ak.accent)
            Spacer(Modifier.height(14.dp))

            AnimatedContent(head, transitionSpec = {
                if (reduced) EnterTransition.None togetherWith ExitTransition.None
                else (slideInHorizontally(tween(220)) { it / 4 } + fadeIn()) togetherWith
                    (slideOutHorizontally(tween(150)) { -it / 4 } + fadeOut())
            }, label = "review", contentKey = { it?.orderId }) { item ->
                val current = item
                val active = current?.orderId == head?.orderId
                Column {
                    if (current == null) {
                        // ------------------------------------------------ 全部处理完毕
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            AkSlashes(count = 4, color = Ak.accent)
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "本轮待确认已全部过完",
                                color = Ak.Text,
                                style = AkType.bodyStrong,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(AkSpace.xs))
                            Text(
                                buildString {
                                    append("本次已处理 $handledCount 条")
                                    if (skippedIds.isNotEmpty()) {
                                        append("，暂时跳过 ${skippedIds.size} 条")
                                    }
                                },
                                color = Ak.TextDim,
                                style = AkType.meta,
                            )
                            Spacer(Modifier.height(16.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (skippedIds.isNotEmpty() && allPending.any { it.orderId in skippedIds }) {
                                    OutlinedButton(onClick = { skippedIds = emptySet() }) {
                                        Text("查看跳过的 ${skippedIds.size} 条")
                                    }
                                }
                                Button(
                                    onClick = onDismiss,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Ak.accent,
                                        contentColor = Ak.onAccent,
                                    ),
                                ) {
                                    Text("完成")
                                }
                            }
                        }
                    } else {
                        // ------------------------------------------------ 当前卡片表单
                        var amountText by remember(current.orderId) { mutableStateOf("") }
                        var income by remember(current.orderId) { mutableStateOf(current.isIncome) }
                        var category by remember(current.orderId) {
                            mutableStateOf(current.category.ifBlank { if (current.isIncome) "收入" else "其他" })
                        }

                        val evalCents = remember(amountText) {
                            AmountExpression.evalToCents(amountText, allowZero = false)
                        }
                        val sourceLabel = when (current.source) {
                            EntrySource.ACCESSIBILITY -> "支付页"
                            EntrySource.NOTIFICATION -> "通知"
                            else -> "记录"
                        }

                        Column(
                            Modifier
                                .fillMaxWidth()
                                .background(Ak.PanelHigh, RoundedCornerShape(AkRadius.card))
                                .border(0.5.dp, Ak.Line, RoundedCornerShape(AkRadius.card))
                                .padding(12.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CategoryIconBadge(category, 36.dp)
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    current.merchant.ifBlank { "待确认记录" },
                                    color = Ak.Text,
                                    style = AkType.bodyStrong,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.height(AkSpace.xs))
                            Text(
                                "${current.timeText.take(16)} · $sourceLabel",
                                color = Ak.TextDim,
                                style = AkType.meta,
                            )
                            if (current.note.isNotBlank()) {
                                Spacer(Modifier.height(AkSpace.xs))
                                Text(
                                    "备注：${current.note}",
                                    color = Ak.TextDim,
                                    style = AkType.meta,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (current.rawText.isNotBlank()) {
                                Spacer(Modifier.height(AkSpace.xs))
                                Text(
                                    "原文：${current.rawText}",
                                    color = Ak.TextFaint,
                                    style = AkType.meta,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = !income,
                                onClick = { income = false },
                                label = { Text("支出") },
                            )
                            FilterChip(
                                selected = income,
                                onClick = { income = true },
                                label = { Text("收入") },
                            )
                        }

                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                                focusedLabelColor = Ak.accentText, focusedBorderColor = Ak.accentText,
                                unfocusedBorderColor = Ak.restingOutline, cursorColor = Ak.accentText,
                            ),
                            value = amountText,
                            onValueChange = { amountText = it },
                            label = { Text("金额（元，支持如 38/2）") },
                            supportingText = if (AmountExpression.looksLikeExpression(amountText) && evalCents != null) {
                                { Text("= ¥${yuan(evalCents)}", color = Ak.accentText) }
                            } else {
                                null
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Spacer(Modifier.height(10.dp))
                        Text("分类（当前：$category）", color = Ak.TextDim, style = AkType.meta)
                        Spacer(Modifier.height(AkSpace.sm))
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                        ) {
                            topCategories.forEach { top ->
                                FilterChip(
                                    selected = AutoCategory.topLevel(category) == top,
                                    onClick = { category = top },
                                    label = { Text(top, style = AkType.metaStrong) },
                                )
                            }
                        }
                        val subs = categoryTree[AutoCategory.topLevel(category)].orEmpty()
                        if (subs.isNotEmpty()) {
                            Spacer(Modifier.height(AkSpace.xs))
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                            ) {
                                subs.forEach { sub ->
                                    val full = "${AutoCategory.topLevel(category)}/$sub"
                                    FilterChip(
                                        selected = category == full,
                                        onClick = {
                                            category = if (category == full) AutoCategory.topLevel(category) else full
                                        },
                                        label = { Text(sub, style = AkType.metaStrong) },
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(14.dp))
                        AkLine()
                        Spacer(Modifier.height(10.dp))
                        FlowRow(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                TextButton(
                                    enabled = active,
                                    onClick = {
                                        handledCount++
                                        onDeleteEntry(current.orderId)
                                    },
                                ) {
                                    Text("删除", color = Ak.Expense)
                                }
                                TextButton(
                                    onClick = {
                                        if (active) skippedIds = skippedIds + current.orderId
                                    },
                                ) {
                                    Text("跳过", color = Ak.TextDim)
                                }
                            }
                            Button(
                                onClick = {
                                    handledCount++
                                    onConfirmEntry(current.orderId, amountText, income, category)
                                    dismissKeyboard()
                                },
                                enabled = active && evalCents != null,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Ak.accent,
                                    contentColor = Ak.onAccent,
                                ),
                            ) {
                                Text(if (queue.size > 1) "确认并下一条" else "确认入账")
                            }
                        }
                    }
                }
            }
        }
    }
}
