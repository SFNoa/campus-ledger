package com.morchid.ecardledger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.morchid.ecardledger.data.Account
import com.morchid.ecardledger.data.AmountExpression
import com.morchid.ecardledger.data.AutoCategory
import com.morchid.ecardledger.data.EntryTags
import com.morchid.ecardledger.data.school.SchoolTime
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private enum class ManualEntryMode(val label: String) {
    EXPENSE("支出"),
    INCOME("收入"),
    TRANSFER("转账"),
}

/**
 * 手动记一笔（升级版）：
 * - 支持「支出 / 收入 / 内部转账」三态（内部转账一次生成配对两条，自动联动双方余额）；
 * - 金额支持四则算式（如 `12.5+6`、`38/2` AA 拼单）并附快捷运算键与实时结果预览；
 * - 支持二级分类、历史日期/时间补记、高频历史商户一键联想、以及「保存并再记一笔」。
 *
 */
@OptIn(ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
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
    var timeCustomized by remember { mutableStateOf(false) }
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

    var closing by remember { mutableStateOf(false) }
    fun submit(keepOpen: Boolean) {
        if (closing || amount.isBlank()) return
        if (!keepOpen) closing = true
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

    var panel by remember { mutableStateOf("") }
    val dismissKeyboard = rememberDismissKeyboard()
    val transfer = mode == ManualEntryMode.TRANSFER
    val typing = panel == "商户" || panel == "备注" || addingTag || addingCustomCat || (editingTime && panel == "时间")
    val valid = !closing && AmountExpression.evalToCents(amount, allowZero = false) != null &&
        (!transfer || (canTransfer && accountId != null && toAccountId != null && accountId != toAccountId))
    val evaluating = AmountExpression.looksLikeExpression(amount)
    val modeColor by androidx.compose.animation.animateColorAsState(when (mode) {
        ManualEntryMode.EXPENSE -> Ak.Expense
        ManualEntryMode.INCOME -> Ak.Income
        ManualEntryMode.TRANSFER -> Ak.accent
    }, MotionTokens.EffectsFastColor, label = "entryMode")
    val ink = modeColor.readableOn(Ak.PanelSolid)
    val onModeColor = Color.White.readableOn(modeColor)

    fun switchPanel(next: String) {
        dismissKeyboard()
        addingCustomCat = false
        addingTag = false
        panel = next
    }

    EntrySheet(onDismiss) {
        val fieldColors = OutlinedTextFieldDefaults.colors(
            focusedLabelColor = Ak.accentText,
            unfocusedLabelColor = Ak.TextDim,
            focusedSupportingTextColor = Ak.TextDim,
            unfocusedSupportingTextColor = Ak.TextDim,
            focusedBorderColor = Ak.accentText,
            unfocusedBorderColor = Ak.restingOutline,
            cursorColor = Ak.accentText,
        )
        val topSelected = AutoCategory.topLevel(category)
        val scroll = rememberScrollState()
        val focus = remember { FocusRequester() }
        val metadata = remember { BringIntoViewRequester() }
        LaunchedEffect(panel, editingTime, addingTag) {
            if (panel.isNotEmpty()) {
                withFrameNanos { }
                metadata.bringIntoView()
            }
        }
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(scroll)
            .padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f, fill = false).background(Ak.PanelHigh, AkLayout.segment).horizontalScroll(rememberScrollState())) {
                    ManualEntryMode.entries.filter { it != ManualEntryMode.TRANSFER || canTransfer }.forEach { option ->
                        val selected = mode == option
                        Box(Modifier.clip(AkLayout.segment)
                            .pressBounce {
                                if (option != mode) {
                                    mode = option
                                    if (mode == ManualEntryMode.INCOME) category = "收入"
                                    if (mode == ManualEntryMode.EXPENSE && topSelected == "收入") category = topCategories.first()
                                    switchPanel("")
                                }
                            }.semantics { this.selected = selected }.sizeIn(minHeight = 48.dp, minWidth = 48.dp),
                                contentAlignment = Alignment.Center) {
                            Box(Modifier.background(if (selected) modeColor else Color.Transparent, AkLayout.segment)
                                .heightIn(min = 36.dp).widthIn(min = 48.dp).padding(horizontal = 6.dp),
                                contentAlignment = Alignment.Center) {
                                Text(option.label, color = if (selected) onModeColor else Ak.TextDim, style = AkType.control)
                            }
                        }
                    }
                }
                if (savedBatchCount > 0) Text("连记 $savedBatchCount", color = Ak.TextDim, style = AkType.meta)
                if (onOpenAiEntry != null) {
                    if (androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.2f ||
                        androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp <= 320) {
                        IconButton(onClick = onOpenAiEntry) {
                            Icon(AppIcons.Sparkles, "AI 记账", tint = Ak.accentText)
                        }
                    } else {
                        TextButton(onClick = onOpenAiEntry) {
                            Icon(AppIcons.Sparkles, null, Modifier.size(17.dp), tint = Ak.accentText)
                            Spacer(Modifier.width(AkSpace.xs))
                            Text("AI 记账", color = Ak.accentText, style = AkType.metaStrong)
                        }
                    }
                }
                IconButton(onClick = onDismiss) { Icon(AppIcons.Close, "取消", tint = Ak.TextDim) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val quickDisplay = "¥" + amount.ifBlank { "0.00" }
                val amountMeasurer = rememberTextMeasurer()
                BoxWithConstraints(Modifier.weight(1f)) {
                    val fitsRegular = amountMeasurer.measure(quickDisplay, AkType.displayAmount).size.width <= constraints.maxWidth
                    Text(
                        quickDisplay,
                        Modifier.testTag("quickAmount"),
                        color = if (amount.isBlank()) Ak.TextDim else ink,
                        style = if (fitsRegular) AkType.displayAmount else AkType.displayAmountCompact,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(onClick = { amount = "" }) { Text("清空", color = Ak.TextDim) }
            }
            AkExpandableVisibility(exprPreviewCents != null) {
                exprPreviewCents?.let { Text("= ${formatCurrencyUnsigned(it)}", color = ink, style = AkType.bodyStrong) }
            }
            if (transfer) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    listOf(true, false).forEach { from ->
                        if (!from) IconButton(onClick = {
                            val old = accountId
                            accountId = toAccountId
                            toAccountId = old
                        }) { Icon(AppIcons.SwapHorizontal, "交换账户", tint = ink) }
                        val title = if (from) "转出账户" else "转入账户"
                        val id = if (from) accountId else toAccountId
                        Column(Modifier.weight(1f).background(Ak.PanelHigh, AkLayout.segment)
                            .pressBounce { switchPanel(title) }.padding(AkSpace.md)) {
                            Text(title, color = Ak.TextDim, style = AkType.meta)
                            Text(accounts.firstOrNull { it.id == id }?.name.orEmpty(), color = Ak.Text, style = AkType.bodyStrong)
                        }
                    }
                }
                if (accountId == toAccountId) Text("请选择不同的转入账户", color = Ak.Expense, style = AkType.meta)
            } else {
                val income = mode == ManualEntryMode.INCOME
                val grid = if (income) categoryTree["收入"].orEmpty().map { "收入/$it" } + "收入"
                    else topCategories.filterNot { it == "收入" }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val cols = if (maxWidth >= 340.dp) 5 else 4
                    Column {
                        grid.chunked(cols).forEach { line ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(AkSpace.xs)) {
                                line.forEach { cat ->
                                    val active = if (income) category == cat else topSelected == cat
                                    Column(Modifier.weight(1f).clip(AkLayout.segment)
                                        .border(1.dp, if (active) modeColor else Color.Transparent, AkLayout.segment)
                                        .pressBounce { category = cat; switchPanel("") }
                                        .semantics { selected = active }.padding(horizontal = 2.dp, vertical = AkSpace.xs),
                                        horizontalAlignment = Alignment.CenterHorizontally) {
                                        CategoryIconBadge(cat, 34.dp)
                                        Text(
                                            if (cat == "收入") "其他来源" else cat.substringAfter('/'),
                                            color = if (active) ink else Ak.Text,
                                            style = AkType.meta,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                repeat(cols - line.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
                AkExpandableVisibility(!income || onAddCustomCategory != null) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        if (!income) categoryTree[topSelected].orEmpty().forEach { sub ->
                            val full = "$topSelected/$sub"
                            CompactEntryChip(sub, category == full) { category = if (category == full) topSelected else full }
                        }
                        if (onAddCustomCategory != null) TextButton(onClick = {
                            switchPanel("")
                            addingCustomCat = true
                        }) { Text("+ 自定义", color = Ak.accentText) }
                    }
                }
                if (addingCustomCat && onAddCustomCategory != null) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedTextField(
                            colors = fieldColors,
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
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                val fields = buildList {
                    if (!transfer && accounts.isNotEmpty()) add(Triple("账户", AppIcons.CreditCard, accounts.find { it.id == accountId }?.name.orEmpty()))
                    if (!transfer) add(Triple("商户", AppIcons.Store, merchant))
                    add(Triple("备注", AppIcons.Edit, note))
                    add(Triple("时间", AppIcons.Clock, if (timeCustomized) dateTimeFmt.format(Date(resolvedEpoch())) else "现在"))
                    if (!transfer && onConfirmWithTags != null) add(Triple("标签", AppIcons.Tag, selectedTags.joinToString()))
                }
                fields.forEach { (label, icon, summary) ->
                    val active = panel == label || (summary.isNotEmpty() && summary != "现在")
                    Row(Modifier.clip(AkLayout.segment).background(if (active) modeColor.copy(alpha = 0.14f) else Ak.PanelHigh)
                        .pressBounce { switchPanel(if (panel == label) "" else label) }
                        .heightIn(min = 48.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, null, Modifier.size(16.dp), tint = ink)
                        Spacer(Modifier.width(4.dp))
                        Text(label, color = Ak.Text, style = AkType.metaStrong)
                        if (summary.isNotBlank()) Text(" · $summary", Modifier.widthIn(max = 104.dp),
                            color = Ak.TextDim, style = AkType.meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            AkExpandableVisibility(panel.isNotEmpty()) {
                Column(Modifier.bringIntoViewRequester(metadata)) {
                    if (panel == "商户" || panel == "备注") {
                        val shop = panel == "商户"
                        LaunchedEffect(shop) { focus.requestFocus() }
                        OutlinedTextField(value = if (shop) merchant else note,
                            onValueChange = { if (shop) merchant = it else note = it },
                            label = { Text(if (shop) "商户 / 说明" else "备注（可选）") },
                            colors = fieldColors, singleLine = true,
                            modifier = Modifier.fillMaxWidth().focusRequester(focus))
                        if (shop) Row(Modifier.horizontalScroll(rememberScrollState())) {
                            recentMerchants.forEach { name -> CompactEntryChip(name, merchant == name) { merchant = name } }
                        }
                    }
                    if (panel.endsWith("账户")) Row(Modifier.horizontalScroll(rememberScrollState())) {
                        accounts.forEach { acc ->
                            val to = panel == "转入账户"
                            CompactEntryChip(acc.name, acc.id == if (to) toAccountId else accountId) {
                                if (to) toAccountId = acc.id else accountId = acc.id
                            }
                        }
                    }
                    if (panel == "标签") {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("标签（可多选）", color = Ak.TextDim, style = AkType.meta)
                            TextButton(
                                onClick = { addingTag = !addingTag },
                                contentPadding = PaddingValues(horizontal = AkSpace.sm, vertical = 0.dp),
                            ) {
                                Text(if (addingTag) "收起" else "+ 新标签", color = Ak.accentText, style = AkType.metaStrong)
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
                                CompactEntryChip(
                                    label = "#$tag",
                                    selected = picked,
                                    subtle = true,
                                    onClick = {
                                        selectedTags = if (picked) {
                                            selectedTags - tag
                                        } else {
                                            (selectedTags + tag).distinct()
                                        }
                                    },
                                )
                            }
                        }
                        if (addingTag) {
                            Spacer(Modifier.height(6.dp))
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                OutlinedTextField(
                                    colors = fieldColors,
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
                    if (panel == "时间") {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "时间：${dateTimeFmt.format(Date(resolvedEpoch()))}",
                                modifier = Modifier.weight(1f),
                                color = Ak.TextDim,
                                style = AkType.meta,
                            )
                            TextButton(
                                onClick = {
                                    if (!editingTime) timeInput = dateTimeFmt.format(Date(selectedEpoch))
                                    if (editingTime) selectedEpoch = resolvedEpoch()
                                    editingTime = !editingTime
                                },
                                contentPadding = PaddingValues(horizontal = AkSpace.sm, vertical = 0.dp),
                            ) {
                                Text(if (editingTime) "完成" else "自定义时间", color = Ak.accentText, style = AkType.metaStrong)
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
                                CompactEntryChip(
                                    label = label,
                                    selected = false,
                                    subtle = true,
                                    onClick = {
                                        selectedEpoch = supplier()
                                        timeInput = dateTimeFmt.format(Date(selectedEpoch))
                                        timeCustomized = label != "现在"
                                    },
                                )
                            }
                        }
                        if (editingTime) {
                            Spacer(Modifier.height(6.dp))
                            OutlinedTextField(
                                colors = fieldColors,
                                value = timeInput,
                                onValueChange = {
                                    timeInput = it
                                    timeCustomized = true
                                },
                                label = { Text("补记日期时间（yyyy-MM-dd HH:mm）") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
        AkExpandableVisibility(!typing) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                listOf("789÷", "456×", "123-", ".0⌫+").forEach { keys ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        keys.forEach { key ->
                            Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(AkLayout.segment)
                                .background(Ak.PanelHigh).pressBounce {
                                    when {
                                        key == '⌫' -> amount = amount.dropLast(1)
                                        amount.length >= 48 -> Unit
                                        key.isDigit() -> amount += key
                                        key == '.' -> {
                                            val last = amount.takeLastWhile { it.isDigit() || it == '.' }
                                            if ('.' !in last) amount += if (last.isEmpty()) "0." else "."
                                        }
                                        amount.lastOrNull()?.isDigit() == true -> amount += key
                                    }
                                }, contentAlignment = Alignment.Center) {
                                Text(
                                    if (key == '-') AK_MINUS else key.toString(),
                                    color = if (key.isDigit()) Ak.Text else ink,
                                    style = AkType.summaryAmount,
                                    fontWeight = if (key == '.') FontWeight.Black else FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = AkSpace.md, vertical = AkSpace.xs),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AkSpace.sm)) {
            if (typing) TextButton(onClick = { switchPanel("") }) {
                Text("切回数字键盘", color = Ak.accentText, style = AkType.control)
            } else if (onConfirmTimed != null || onConfirmWithTags != null || transfer) {
                TextButton(enabled = valid && !evaluating, onClick = {
                    if (amount.isNotBlank()) { submit(true); switchPanel("") }
                }) { Text("保存并继续", color = if (valid && !evaluating) Ak.accentText else Ak.TextFaint) }
            }
            Button(modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = AkLayout.segment,
                colors = ButtonDefaults.buttonColors(containerColor = modeColor, contentColor = onModeColor),
                enabled = if (evaluating) exprPreviewCents != null else valid,
                onClick = {
                    if (evaluating) exprPreviewCents?.let { amount = yuan(it) }
                    else { dismissKeyboard(); submit(false) }
                }) { Text(if (evaluating) "=" else "保存", fontWeight = FontWeight.Bold) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EntrySheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Ak.PanelSolid,
        contentColor = Ak.Text,
        shape = RoundedCornerShape(topStart = AkRadius.sheet, topEnd = AkRadius.sheet),
        content = content,
    )
}

@Composable
private fun CompactEntryChip(
    label: String,
    selected: Boolean,
    subtle: Boolean = false,
    maxWidth: Dp = Dp.Unspecified,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(if (Ak.isBrandStyle) 10.dp else 6.dp)
    val bg = when {
        selected -> Ak.accentGlow
        subtle -> Color.Transparent
        else -> Ak.PanelHigh
    }
    val borderColor = if (selected) Ak.accent else Ak.Line
    val textColor = when {
        selected -> Ak.accentText
        subtle -> Ak.TextDim
        else -> Ak.Text
    }
    Box(
        Modifier
            .then(if (maxWidth != Dp.Unspecified) Modifier.widthIn(max = maxWidth) else Modifier)
            .clip(shape)
            .background(bg)
            .border(if (selected) 1.2.dp else 1.dp, borderColor, shape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .semantics { this.selected = selected }
            .sizeIn(minWidth = AkLayout.touch, minHeight = AkLayout.touch)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = textColor,
            style = if (subtle) AkType.meta else AkType.metaStrong,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
