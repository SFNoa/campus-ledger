package com.morchid.ecardledger.ui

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.morchid.ecardledger.data.Account
import com.morchid.ecardledger.data.AmountExpression
import com.morchid.ecardledger.data.AutoCategory
import com.morchid.ecardledger.data.EntryTags
import com.morchid.ecardledger.data.school.SchoolTime
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

private enum class ManualEntryMode(val label: String) {
    EXPENSE("支出"),
    INCOME("收入"),
    TRANSFER("内部转账"),
}

/**
 * 手动记一笔（升级版）：
 * - 支持「支出 / 收入 / 内部转账」三态（内部转账一次生成配对两条，自动联动双方余额）；
 * - 金额支持四则算式（如 `12.5+6`、`38/2` AA 拼单）并附快捷运算键与实时结果预览；
 * - 支持二级分类、历史日期/时间补记、高频历史商户一键联想、以及「保存并再记一笔」。
 *
 * 保持 `fields[0]=金额`、`fields[1]=商户`、`fields[2]=备注` 及核心标签文案不变，
 * 兼容 [com.morchid.ecardledger.AddEntryDialogInstrumentedTest]。
 */
@Composable
fun AddEntryDialog(
    accounts: List<Account> = emptyList(),
    recentMerchants: List<String> = emptyList(),
    timeZoneId: String = "Asia/Shanghai",
    customCategories: List<String> = emptyList(),
    availableTags: List<String> = EntryTags.DEFAULT_TAGS,
    onAddCustomCategory: ((topCategory: String, subCategory: String) -> Unit)? = null,
    onAddUserTag: ((tag: String) -> Unit)? = null,
    onOpenAiEntry: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onConfirm: (
        amount: String,
        isIncome: Boolean,
        merchant: String,
        category: String,
        note: String,
        accountId: String?,
    ) -> Unit,
    onConfirmTimed: ((
        amount: String,
        isIncome: Boolean,
        merchant: String,
        category: String,
        note: String,
        accountId: String?,
        epochMillis: Long,
        keepOpen: Boolean,
    ) -> Unit)? = null,
    onConfirmWithTags: ((
        amount: String,
        isIncome: Boolean,
        merchant: String,
        category: String,
        note: String,
        accountId: String?,
        epochMillis: Long,
        tags: List<String>,
        keepOpen: Boolean,
    ) -> Unit)? = null,
    onConfirmTransfer: ((
        fromAccountId: String,
        toAccountId: String,
        amount: String,
        note: String,
        epochMillis: Long,
        keepOpen: Boolean,
    ) -> Unit)? = null,
) {
    val zone = remember(timeZoneId) { SchoolTime.zoneOf(timeZoneId) }
    val dateTimeFmt = remember(zone) {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).apply { timeZone = zone }
    }
    val categoryTree = remember(customCategories) { AutoCategory.mergedTree(customCategories) }
    val topCategories = remember(categoryTree) { categoryTree.keys.toList() }

    var mode by remember { mutableStateOf(ManualEntryMode.EXPENSE) }
    var amount by remember { mutableStateOf("") }
    var merchant by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(AutoCategory.DEFAULT_CATEGORIES.first()) }
    var note by remember { mutableStateOf("") }
    var selectedTags by remember { mutableStateOf<List<String>>(emptyList()) }
    var addingCustomCat by remember { mutableStateOf(false) }
    var customCatInput by remember { mutableStateOf("") }
    var addingTag by remember { mutableStateOf(false) }
    var customTagInput by remember { mutableStateOf("") }
    var accountId by remember { mutableStateOf(accounts.firstOrNull()?.id) }
    var toAccountId by remember {
        mutableStateOf(accounts.firstOrNull { it.id != accounts.firstOrNull()?.id }?.id)
    }
    var selectedEpoch by remember { mutableStateOf(System.currentTimeMillis()) }
    var editingTime by remember { mutableStateOf(false) }
    var timeInput by remember { mutableStateOf(dateTimeFmt.format(Date(selectedEpoch))) }
    var savedBatchCount by remember { mutableStateOf(0) }
    val allTags = remember(availableTags, selectedTags) { (availableTags + selectedTags).distinct() }

    val canTransfer = accounts.size >= 2 && onConfirmTransfer != null
    val exprPreviewCents = remember(amount) {
        if (AmountExpression.looksLikeExpression(amount)) {
            AmountExpression.evalToCents(amount, allowZero = false)
        } else {
            null
        }
    }

    fun resolvedEpoch(): Long {
        if (!editingTime) return selectedEpoch
        val raw = timeInput.trim()
        val withSec = if (raw.length == 16) "$raw:00" else raw
        return SchoolTime.parseWallClock(withSec, timeZoneId) ?: selectedEpoch
    }

    fun submit(keepOpen: Boolean) {
        val epoch = resolvedEpoch()
        if (mode == ManualEntryMode.TRANSFER && canTransfer) {
            val from = accountId ?: return
            val to = toAccountId ?: return
            if (from == to) return
            onConfirmTransfer?.invoke(from, to, amount, note, epoch, keepOpen)
        } else if (onConfirmWithTags != null) {
            onConfirmWithTags.invoke(
                amount,
                mode == ManualEntryMode.INCOME,
                merchant,
                category,
                note,
                accountId,
                epoch,
                selectedTags,
                keepOpen,
            )
        } else if (onConfirmTimed != null) {
            onConfirmTimed.invoke(
                amount,
                mode == ManualEntryMode.INCOME,
                merchant,
                category,
                note,
                accountId,
                epoch,
                keepOpen,
            )
        } else {
            onConfirm(amount, mode == ManualEntryMode.INCOME, merchant, category, note, accountId)
            return
        }
        if (keepOpen) {
            savedBatchCount++
            amount = ""
            merchant = ""
            note = ""
            selectedTags = emptyList()
        }
    }

    val amountFocus = remember { FocusRequester() }
    val scrimInteraction = remember { MutableInteractionSource() }
    val sheetInteraction = remember { MutableInteractionSource() }
    val maxSheetHeight = (LocalConfiguration.current.screenHeightDp * 0.88f).dp
    val sheetShape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)

    LaunchedEffect(Unit) {
        delay(120L)
        runCatching { amountFocus.requestFocus() }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = scrimInteraction,
                    indication = null,
                    onClick = onDismiss,
                ),
            contentAlignment = Alignment.BottomCenter,
        ) {
        Surface(
            shape = sheetShape,
            color = Ak.PanelSolid,
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxSheetHeight)
                .border(1.dp, Ak.LineStrong, sheetShape)
                .clickable(
                    interactionSource = sheetInteraction,
                    indication = null,
                    onClick = {},
                )
                .imePadding()
                .navigationBarsPadding(),
        ) {
            Column(Modifier.fillMaxWidth()) {
                // 顶部贴底面板拉手条
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp, bottom = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(width = 36.dp, height = 3.dp)
                            .background(Ak.LineStrong, RoundedCornerShape(2.dp)),
                    )
                }

                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp),
                ) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .size(width = 3.dp, height = 16.dp)
                                    .background(Ak.accent),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "手动记一笔",
                                color = Ak.Text,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "QUICK ENTRY",
                                color = Ak.TextFaint,
                                fontSize = 9.sp,
                                letterSpacing = 1.6.sp,
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (savedBatchCount > 0) {
                                Text(
                                    "已连记 $savedBatchCount 笔",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Ak.accent,
                                )
                            }
                            if (onOpenAiEntry != null) {
                                TextButton(
                                    onClick = onOpenAiEntry,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Text("AI 记账", color = Ak.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))

                    // 三态切换：支出 / 收入 / 内部转账
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = mode == ManualEntryMode.EXPENSE,
                            onClick = { mode = ManualEntryMode.EXPENSE },
                            label = { Text("支出") },
                        )
                        FilterChip(
                            selected = mode == ManualEntryMode.INCOME,
                            onClick = { mode = ManualEntryMode.INCOME },
                            label = { Text("收入") },
                        )
                        if (canTransfer) {
                            FilterChip(
                                selected = mode == ManualEntryMode.TRANSFER,
                                onClick = {
                                    mode = ManualEntryMode.TRANSFER
                                    if (toAccountId == null || toAccountId == accountId) {
                                        toAccountId = accounts.firstOrNull { it.id != accountId }?.id
                                    }
                                },
                                label = { Text("内部转账") },
                            )
                        }
                    }

                    // 账户选择器（普通收支选 1 个；内部转账选转出 + 转入）
                    if (accounts.size > 1) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            if (mode == ManualEntryMode.TRANSFER) "转出账户" else "记到哪个账户",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            accounts.forEach { acc ->
                                FilterChip(
                                    selected = acc.id == accountId,
                                    onClick = {
                                        accountId = acc.id
                                        if (mode == ManualEntryMode.TRANSFER && toAccountId == acc.id) {
                                            toAccountId = accounts.firstOrNull { it.id != acc.id }?.id
                                        }
                                    },
                                    label = { Text(acc.name) },
                                )
                            }
                        }
                        if (mode == ManualEntryMode.TRANSFER) {
                            Spacer(Modifier.height(8.dp))
                            Text("转入账户", style = MaterialTheme.typography.labelLarge)
                            Spacer(Modifier.height(6.dp))
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                accounts.filter { it.id != accountId }.forEach { acc ->
                                    FilterChip(
                                        selected = acc.id == toAccountId,
                                        onClick = { toAccountId = acc.id },
                                        label = { Text(acc.name) },
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    // 字段 0：金额（大字号等宽数字 + 数字键盘 + 快捷算式键，支持 12.5+6、38/2）
                    OutlinedTextField(
                        value = amount,
                        onValueChange = { amount = it },
                        label = { Text("金额（元）") },
                        placeholder = { Text("支持 AA 算式，如 38/2 或 12.5+6") },
                        supportingText = exprPreviewCents?.let { cents ->
                            { Text("= ¥${yuan(cents)}", color = Ak.accent) }
                        },
                        textStyle = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = AkTnumFeature,
                        ),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Decimal,
                            imeAction = ImeAction.Next,
                        ),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(amountFocus),
                    )
                    // 轻量算式快捷键（+ - × ÷ = ⌫ 清），单手 AA 计算一步搞定
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf("+", "-", "×", "÷").forEach { op ->
                            CalcKey(label = op, modifier = Modifier.weight(1f)) {
                                if (amount.isNotEmpty()) amount += op
                            }
                        }
                        CalcKey(label = "=", modifier = Modifier.weight(1f), highlight = true) {
                            AmountExpression.evalToCents(amount, allowZero = false)?.let { cents ->
                                amount = yuan(cents)
                            }
                        }
                        CalcKey(label = "⌫", modifier = Modifier.weight(1f)) {
                            if (amount.isNotEmpty()) amount = amount.dropLast(1)
                        }
                        CalcKey(label = "清", modifier = Modifier.weight(1f)) { amount = "" }
                    }

                    if (mode != ManualEntryMode.TRANSFER) {
                        Spacer(Modifier.height(10.dp))
                        // 字段 1：商户 / 说明
                        OutlinedTextField(
                            value = merchant,
                            onValueChange = { merchant = it },
                            label = { Text("商户 / 说明") },
                            placeholder = { Text("例如：二食堂、买书、打车") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (recentMerchants.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                recentMerchants.forEach { m ->
                                    FilterChip(
                                        selected = merchant == m,
                                        onClick = { merchant = m },
                                        label = { Text(m, fontSize = 11.sp) },
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        // 分类（支持细化二级 + 自定义分类）
                        val topSelected = AutoCategory.topLevel(category)
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("分类", style = MaterialTheme.typography.labelLarge)
                            if (onAddCustomCategory != null) {
                                TextButton(onClick = { addingCustomCat = !addingCustomCat }) {
                                    Text(if (addingCustomCat) "收起" else "+ 自定义分类", fontSize = 11.sp)
                                }
                            }
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            topCategories.forEach { item ->
                                FilterChip(
                                    selected = topSelected == item,
                                    onClick = { category = item },
                                    label = { Text(item, maxLines = 1, softWrap = false) },
                                )
                            }
                        }
                        val subs = categoryTree[topSelected].orEmpty()
                        if (subs.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                subs.forEach { sub ->
                                    val full = "$topSelected/$sub"
                                    FilterChip(
                                        selected = category == full,
                                        onClick = { category = if (category == full) topSelected else full },
                                        label = { Text(sub, fontSize = 11.sp, maxLines = 1, softWrap = false) },
                                    )
                                }
                            }
                        }
                        if (addingCustomCat && onAddCustomCategory != null) {
                            Spacer(Modifier.height(6.dp))
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                OutlinedTextField(
                                    value = customCatInput,
                                    onValueChange = { customCatInput = it },
                                    label = { Text("新子类（或填「一级/二级」）") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                Button(
                                    onClick = {
                                        val raw = customCatInput.trim()
                                        val full = if (raw.contains('/')) {
                                            val t = AutoCategory.topLevel(raw)
                                            val s = AutoCategory.subLevel(raw)
                                            onAddCustomCategory(t, s)
                                            AutoCategory.normalizeCustom(t, s)
                                        } else {
                                            onAddCustomCategory(topSelected, raw)
                                            AutoCategory.normalizeCustom(topSelected, raw)
                                        }
                                        if (full.isNotEmpty()) {
                                            category = full
                                            customCatInput = ""
                                            addingCustomCat = false
                                        }
                                    },
                                    enabled = customCatInput.isNotBlank(),
                                ) { Text("添加") }
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    // 字段 2：备注
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text("备注（可选）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    // 自定义多标签（放在备注后，且输入框默认折叠，保持 fields[0..2] 顺序不变）
                    if (mode != ManualEntryMode.TRANSFER && onConfirmWithTags != null) {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("标签（可多选）", style = MaterialTheme.typography.labelMedium)
                            TextButton(onClick = { addingTag = !addingTag }) {
                                Text(if (addingTag) "收起" else "+ 新标签", fontSize = 11.sp)
                            }
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            allTags.forEach { tag ->
                                val picked = tag in selectedTags
                                FilterChip(
                                    selected = picked,
                                    onClick = {
                                        selectedTags = if (picked) selectedTags - tag else (selectedTags + tag).distinct()
                                    },
                                    label = { Text("#$tag", fontSize = 11.sp) },
                                )
                            }
                        }
                        if (addingTag) {
                            Spacer(Modifier.height(4.dp))
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                OutlinedTextField(
                                    value = customTagInput,
                                    onValueChange = { customTagInput = it },
                                    label = { Text("自定义标签名（如 报销、聚餐）") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                Button(
                                    onClick = {
                                        val clean = EntryTags.normalize(customTagInput)
                                        if (clean.isNotEmpty()) {
                                            onAddUserTag?.invoke(clean)
                                            selectedTags = (selectedTags + clean).distinct()
                                            customTagInput = ""
                                            addingTag = false
                                        }
                                    },
                                    enabled = EntryTags.normalize(customTagInput).isNotEmpty(),
                                ) { Text("添加") }
                            }
                        }
                    }

                    // 历史日期/时间补记（默认折叠输入框，先提供快捷时间芯片）
                    Spacer(Modifier.height(12.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "时间：${dateTimeFmt.format(Date(resolvedEpoch()))}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = {
                            if (!editingTime) timeInput = dateTimeFmt.format(Date(selectedEpoch))
                            editingTime = !editingTime
                        }) {
                            Text(if (editingTime) "完成时间" else "自定义时间", fontSize = 12.sp)
                        }
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val presets = listOf(
                            "现在" to { System.currentTimeMillis() },
                            "今天中午" to {
                                Calendar.getInstance(zone).apply {
                                    set(Calendar.HOUR_OF_DAY, 12)
                                    set(Calendar.MINUTE, 0)
                                    set(Calendar.SECOND, 0)
                                }.timeInMillis
                            },
                            "昨天" to {
                                Calendar.getInstance(zone).apply {
                                    add(Calendar.DAY_OF_MONTH, -1)
                                }.timeInMillis
                            },
                            "前天" to {
                                Calendar.getInstance(zone).apply {
                                    add(Calendar.DAY_OF_MONTH, -2)
                                }.timeInMillis
                            },
                        )
                        presets.forEach { (label, supplier) ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    selectedEpoch = supplier()
                                    timeInput = dateTimeFmt.format(Date(selectedEpoch))
                                },
                                label = { Text(label, fontSize = 11.sp) },
                            )
                        }
                    }
                    if (editingTime) {
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = timeInput,
                            onValueChange = { timeInput = it },
                            label = { Text("补记日期时间（yyyy-MM-dd HH:mm）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    Spacer(Modifier.height(14.dp))
                }

                // 底部按钮固定在可视区
                val canSubmit = if (mode == ManualEntryMode.TRANSFER) {
                    canTransfer && accountId != null && toAccountId != null && accountId != toAccountId &&
                        AmountExpression.evalToCents(amount, allowZero = false) != null
                } else {
                    true
                }
                AkLine()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) { Text("取消", color = Ak.TextDim) }
                    if (onConfirmTimed != null || onConfirmWithTags != null) {
                        Spacer(Modifier.width(4.dp))
                        OutlinedButton(
                            onClick = { submit(keepOpen = true) },
                            enabled = canSubmit && AmountExpression.evalToCents(amount, allowZero = false) != null,
                        ) {
                            Text("保存并继续", fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { submit(keepOpen = false) },
                        enabled = canSubmit,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Ak.accent,
                            contentColor = Ak.onAccent,
                        ),
                    ) {
                        Text("保存")
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun CalcKey(
    label: String,
    modifier: Modifier = Modifier,
    highlight: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .background(
                if (highlight) Ak.accent else Ak.PanelHigh,
                RoundedCornerShape(4.dp),
            )
            .border(
                1.dp,
                if (highlight) Ak.accent else Ak.Line,
                RoundedCornerShape(4.dp),
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (highlight) Ak.onAccent else Ak.Text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
