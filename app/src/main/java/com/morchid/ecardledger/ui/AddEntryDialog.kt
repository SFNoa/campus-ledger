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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
    var showCalcPad by remember { mutableStateOf(false) }
    var showRecentMerchants by remember { mutableStateOf(false) }
    var showMoreOptions by remember { mutableStateOf(false) }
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
    val maxSheetHeight = (LocalConfiguration.current.screenHeightDp * 0.80f).dp
    val sheetShape = RoundedCornerShape(20.dp)

    LaunchedEffect(Unit) {
        delay(120L)
        runCatching { amountFocus.requestFocus() }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = true,
        ),
    ) {
        Surface(
            shape = sheetShape,
            color = Ak.PanelSolid,
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 16.dp)
                .heightIn(max = maxSheetHeight)
                .border(1.dp, Ak.LineStrong, sheetShape),
        ) {
            Column(Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(10.dp))

                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp),
                ) {
                    Spacer(Modifier.height(4.dp))
                    // 顶栏：标题 + 连记计数 + AI 记账
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .size(width = 3.dp, height = 15.dp)
                                    .background(Ak.accent),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "手动记一笔",
                                color = Ak.Text,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (savedBatchCount > 0) {
                                Text(
                                    "已连记 $savedBatchCount 笔",
                                    color = Ak.accent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                Spacer(Modifier.width(4.dp))
                            }
                            if (onOpenAiEntry != null) {
                                TextButton(
                                    onClick = onOpenAiEntry,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        "✦ AI 记账",
                                        color = Ak.accent,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    // 三态紧凑分段条：支出 / 收入 / 内部转账
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(Ak.PanelHigh, RoundedCornerShape(8.dp))
                            .border(1.dp, Ak.Line, RoundedCornerShape(8.dp))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        val modes = if (canTransfer) {
                            listOf(ManualEntryMode.EXPENSE, ManualEntryMode.INCOME, ManualEntryMode.TRANSFER)
                        } else {
                            listOf(ManualEntryMode.EXPENSE, ManualEntryMode.INCOME)
                        }
                        modes.forEach { m ->
                            val selected = mode == m
                            val interaction = remember { MutableInteractionSource() }
                            Box(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (selected) Ak.accent else Color.Transparent)
                                    .clickable(interactionSource = interaction, indication = null) {
                                        mode = m
                                        if (m == ManualEntryMode.TRANSFER &&
                                            (toAccountId == null || toAccountId == accountId)
                                        ) {
                                            toAccountId = accounts.firstOrNull { it.id != accountId }?.id
                                        }
                                    }
                                    .padding(vertical = 7.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    m.label,
                                    color = if (selected) Ak.onAccent else Ak.TextDim,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                )
                            }
                        }
                    }

                    // 账户选择器（单行紧凑胶囊）
                    if (accounts.size > 1) {
                        Spacer(Modifier.height(10.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (mode == ManualEntryMode.TRANSFER) "转出" else "账户",
                                color = Ak.TextDim,
                                fontSize = 12.sp,
                                modifier = Modifier.width(34.dp),
                            )
                            Row(
                                Modifier
                                    .weight(1f)
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                accounts.forEach { acc ->
                                    CompactEntryChip(
                                        label = acc.name,
                                        selected = acc.id == accountId,
                                        onClick = {
                                            accountId = acc.id
                                            if (mode == ManualEntryMode.TRANSFER && toAccountId == acc.id) {
                                                toAccountId = accounts.firstOrNull { it.id != acc.id }?.id
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        if (mode == ManualEntryMode.TRANSFER) {
                            Spacer(Modifier.height(8.dp))
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "转入",
                                    color = Ak.TextDim,
                                    fontSize = 12.sp,
                                    modifier = Modifier.width(34.dp),
                                )
                                Row(
                                    Modifier
                                        .weight(1f)
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    accounts.filter { it.id != accountId }.forEach { acc ->
                                        CompactEntryChip(
                                            label = acc.name,
                                            selected = acc.id == toAccountId,
                                            onClick = { toAccountId = acc.id },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    // 字段 0：金额（大字号等宽数字；算式键盘默认收起，点右侧「算式」或输入运算符时自动展开）
                    val calcVisible = showCalcPad || AmountExpression.looksLikeExpression(amount)
                    OutlinedTextField(
                        value = amount,
                        onValueChange = { amount = it },
                        label = { Text("金额（元）") },
                        placeholder = { Text("0.00（支持 38/2 等算式）", fontSize = 14.sp) },
                        supportingText = exprPreviewCents?.let { cents ->
                            { Text("= ¥${yuan(cents)}", color = Ak.accent) }
                        },
                        trailingIcon = {
                            TextButton(
                                onClick = { showCalcPad = !showCalcPad },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    if (calcVisible) "收起" else "算式",
                                    color = if (calcVisible) Ak.accent else Ak.TextDim,
                                    fontSize = 12.sp,
                                )
                            }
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
                    if (calcVisible) {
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
                    }

                    if (mode != ManualEntryMode.TRANSFER) {
                        Spacer(Modifier.height(10.dp))
                        // 字段 1：商户 / 说明（历史商户默认收起，按需点「常用」展开）
                        OutlinedTextField(
                            value = merchant,
                            onValueChange = { merchant = it },
                            label = { Text("商户 / 说明") },
                            placeholder = { Text("例如：二食堂、买书、打车") },
                            trailingIcon = if (recentMerchants.isNotEmpty()) {
                                {
                                    TextButton(
                                        onClick = { showRecentMerchants = !showRecentMerchants },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    ) {
                                        Text(
                                            if (showRecentMerchants) "收起" else "常用",
                                            color = if (showRecentMerchants) Ak.accent else Ak.TextDim,
                                            fontSize = 12.sp,
                                        )
                                    }
                                }
                            } else null,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (showRecentMerchants && recentMerchants.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                recentMerchants.forEach { m ->
                                    CompactEntryChip(
                                        label = m,
                                        selected = merchant == m,
                                        maxWidth = 148.dp,
                                        onClick = {
                                            merchant = m
                                            showRecentMerchants = false
                                        },
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        // 分类（紧凑两行胶囊）
                        val topSelected = AutoCategory.topLevel(category)
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("分类", color = Ak.TextDim, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            if (onAddCustomCategory != null) {
                                TextButton(
                                    onClick = { addingCustomCat = !addingCustomCat },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                ) {
                                    Text(
                                        if (addingCustomCat) "收起" else "+ 自定义",
                                        color = Ak.accent,
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            topCategories.forEach { item ->
                                CompactEntryChip(
                                    label = item,
                                    selected = topSelected == item,
                                    onClick = { category = item },
                                )
                            }
                        }
                        val subs = categoryTree[topSelected].orEmpty()
                        if (subs.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                subs.forEach { sub ->
                                    val full = "$topSelected/$sub"
                                    CompactEntryChip(
                                        label = sub,
                                        selected = category == full,
                                        subtle = true,
                                        onClick = { category = if (category == full) topSelected else full },
                                    )
                                }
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
                    // 字段 2：备注（保持 fields[0..2] 顺序与默认可见，兼容 AddEntryDialogInstrumentedTest）
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text("备注（可选）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    // 低频项收纳条：标签与补记时间默认折叠成 1 行，点开再选
                    Spacer(Modifier.height(10.dp))
                    val moreSummary = buildList {
                        if (selectedTags.isNotEmpty()) {
                            add(selectedTags.joinToString(" ") { "#$it" })
                        }
                        add(
                            if (timeCustomized || editingTime) {
                                dateTimeFmt.format(Date(resolvedEpoch())).substring(5)
                            } else {
                                "现在"
                            },
                        )
                    }.joinToString(" · ")
                    val moreInteraction = remember { MutableInteractionSource() }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Ak.PanelHigh)
                            .border(1.dp, Ak.Line, RoundedCornerShape(8.dp))
                            .clickable(interactionSource = moreInteraction, indication = null) {
                                showMoreOptions = !showMoreOptions
                            }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (mode == ManualEntryMode.TRANSFER) "记账时间" else "标签与时间",
                            color = Ak.TextDim,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                moreSummary,
                                color = if (selectedTags.isNotEmpty() || timeCustomized) Ak.accent else Ak.TextFaint,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                if (showMoreOptions) "▲" else "▾",
                                color = Ak.TextFaint,
                                fontSize = 11.sp,
                            )
                        }
                    }

                    if (showMoreOptions) {
                        if (mode != ManualEntryMode.TRANSFER && onConfirmWithTags != null) {
                            Spacer(Modifier.height(8.dp))
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("标签（可多选）", color = Ak.TextDim, fontSize = 12.sp)
                                TextButton(
                                    onClick = { addingTag = !addingTag },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                ) {
                                    Text(if (addingTag) "收起" else "+ 新标签", color = Ak.accent, fontSize = 11.sp)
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

                        Spacer(Modifier.height(10.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "时间：${dateTimeFmt.format(Date(resolvedEpoch()))}",
                                color = Ak.TextDim,
                                fontSize = 12.sp,
                            )
                            TextButton(
                                onClick = {
                                    if (!editingTime) timeInput = dateTimeFmt.format(Date(selectedEpoch))
                                    editingTime = !editingTime
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            ) {
                                Text(if (editingTime) "完成" else "自定义时间", color = Ak.accent, fontSize = 11.sp)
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

                    Spacer(Modifier.height(14.dp))
                }

                // 底部操作栏：固定可见 + 留足手势条安全边距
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
                        .padding(horizontal = 18.dp, vertical = 12.dp),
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
        selected -> Ak.accent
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
            .padding(horizontal = 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = if (subtle) 12.sp else 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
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
