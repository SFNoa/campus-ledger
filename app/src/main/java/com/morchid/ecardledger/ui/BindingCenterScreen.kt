package com.morchid.ecardledger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.morchid.ecardledger.data.AccountIds
import com.morchid.ecardledger.data.AccountType
import com.morchid.ecardledger.data.PaymentAccountMatcher
import java.util.Locale
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.morchid.ecardledger.data.school.LoginKind
import com.morchid.ecardledger.data.school.SchoolProfile
import com.morchid.ecardledger.data.school.SchoolProfileCodec
import com.morchid.ecardledger.data.school.SchoolRegistry

/**
 * 绑定中心的动作集合（同 [HomeActions] 的理由：收成对象，便于扩展）。
 */
data class BindingActions(
    val onBack: () -> Unit = {},
    val onBindCampus: () -> Unit = {},
    /** 选定院校后去登录（参数是 SchoolProfile.id） */
    val onAddSchool: (String) -> Unit = {},
    val onUnbindCampus: () -> Unit = {},
    val onRenewCampusWebLogin: () -> Unit = {},
    val onSyncFullCampusHistory: () -> Unit = {},
    val onSaveCustomSchool: (SchoolProfile, Boolean) -> SchoolProfile? = { p, _ -> p },
    val onDeleteCustomSchool: (String) -> Unit = {},
    val onImportCustomSchoolJson: (String) -> SchoolProfile? = { null },
    val onProbeSchool: (SchoolProfile) -> Unit = {},
    val onClearSchoolProbe: () -> Unit = {},
    val onToggleChannel: (AccountType, Boolean) -> Unit = { _, _ -> },
    val onSetBalance: (accountId: String, yuanText: String) -> Unit = { _, _ -> },
    val onAddCustomAccount: (name: String, initialBalanceText: String) -> Unit = { _, _ -> },
    val onAddCustomAccountWithRule: ((name: String, initialBalanceText: String, matchRule: String) -> Unit)? = null,
    val onSetAccountMatchRule: (accountId: String, rule: String) -> Unit = { _, _ -> },
    val onRerouteHistoryByPaymentMethod: () -> Unit = {},
    val onRenameCustomAccount: (accountId: String, newName: String) -> Unit = { _, _ -> },
    val onToggleCustomAccount: (accountId: String, enabled: Boolean) -> Unit = { _, _ -> },
    val onDeleteCustomAccount: (accountId: String) -> Unit = {},
    val onOpenNotificationSetup: () -> Unit = {},
    val onDismissNotice: () -> Unit = {},
)

/**
 * 绑定中心：校园卡 / 微信 / 支付宝都在这里绑定与解绑。
 *
 * 设计立场：**没有一个是必须的**。不绑校园卡可以用手动记账，
 * 不绑微信/支付宝也不影响校园卡同步。页面上要明说这一点，
 * 否则用户会以为「不绑定就没法用」。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BindingCenterScreen(
    state: UiState,
    actions: BindingActions = BindingActions(),
) {
    var confirmUnbind by remember { mutableStateOf(false) }
    var editingSchool by remember { mutableStateOf<SchoolProfile?>(null) }
    var showCustomSchoolEditor by remember { mutableStateOf(false) }
    val balanceInputs = remember { mutableStateMapOf<String, String>() }

    AkBackground(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            AkTopBar(
                title = "绑定中心",
                latin = "BINDINGS",
                onBack = actions.onBack,
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = AkLayout.pagePadding, vertical = AkSpace.md),
        ) {
            (state.error ?: state.message)?.let { text ->
                AkFocusBlock(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = AkSpace.lg),
                    tone = if (state.error != null) Ak.Expense else Ak.accent,
                    contentPadding = AkSpace.md,
                ) {
                    Text(text, style = AkType.meta)
                    Spacer(Modifier.height(AkSpace.xs))
                    TextButton(onClick = actions.onDismissNotice) { Text("知道了", style = AkType.metaStrong) }
                }
            }

            Text(
                "每一项都可以不绑定，按需开启即可",
                style = AkType.meta,
                color = Ak.TextFaint,
            )

            Spacer(Modifier.height(AkSpace.lg))

            // ------------------------------------------------ 1. 校园卡
            Column(Modifier.fillMaxWidth()) {
                Text(
                    "校园卡" + if (state.schoolName.isNotEmpty()) " · ${state.schoolName}" else "",
                    color = Ak.Text,
                    style = AkType.sectionTitle,
                )
                Spacer(Modifier.height(AkSpace.sm))

                if (state.loggedIn) {
                    val badge = when {
                        state.schoolVerified -> "已实测"
                        state.schoolCustom -> "自定义院校"
                        else -> "标准模板"
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(AppIcons.Check, null, Modifier.size(18.dp), tint = Ak.Income)
                        Spacer(Modifier.width(AkSpace.sm))
                        Text(
                            "已绑定：" + state.username.ifBlank { "网页登录会话" } + "（$badge）",
                            color = Ak.Text,
                            style = AkType.body,
                        )
                    }
                    val cardStatus = state.cardStatus
                    if (cardStatus.frozen || cardStatus.lost) {
                        Spacer(Modifier.height(AkSpace.xs))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(AppIcons.Warning, null, Modifier.size(18.dp), tint = Ak.Expense)
                            Spacer(Modifier.width(AkSpace.sm))
                            Text(
                                buildString {
                                    append("校园卡异常：")
                                    if (cardStatus.frozen) append("已冻结 ")
                                    if (cardStatus.lost) append("已挂失")
                                }.trim(),
                                style = AkType.metaStrong,
                                color = Ak.Expense,
                            )
                        }
                    }
                    if (cardStatus.pendingBalanceCents > 0L) {
                        Spacer(Modifier.height(AkSpace.xs))
                        Text(
                            "待圈存余额：${formatCurrencyUnsigned(cardStatus.pendingBalanceCents)}",
                            style = AkType.meta,
                            color = Ak.accentText,
                        )
                    }
                    Spacer(Modifier.height(AkSpace.md))

                    if (!confirmUnbind) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                            verticalArrangement = Arrangement.spacedBy(AkSpace.sm),
                        ) {
                            Button(
                                onClick = actions.onRenewCampusWebLogin,
                                enabled = !state.loading,
                            ) { Text("网页登录续签") }
                            OutlinedButton(
                                onClick = actions.onSyncFullCampusHistory,
                                enabled = !state.loading,
                            ) { Text("补拉近 1 年历史") }
                            OutlinedButton(onClick = { confirmUnbind = true }) { Text("解除绑定") }
                        }
                    } else {
                        Text(
                            "解除后不再自动同步，已同步的记录会保留。",
                            style = AkType.meta,
                            color = Ak.Expense,
                        )
                        Spacer(Modifier.height(AkSpace.sm))
                        Row(horizontalArrangement = Arrangement.spacedBy(AkSpace.sm)) {
                            Button(onClick = {
                                actions.onUnbindCampus()
                                confirmUnbind = false
                            }) { Text("确认解除") }
                            TextButton(onClick = { confirmUnbind = false }) { Text("取消") }
                        }
                    }
                } else {
                    val showSchoolPicker = remember { mutableStateOf(false) }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                        verticalArrangement = Arrangement.spacedBy(AkSpace.sm),
                    ) {
                        Button(onClick = { showSchoolPicker.value = true }) { Text("添加高校") }
                        OutlinedButton(
                            onClick = {
                                editingSchool = null
                                actions.onClearSchoolProbe()
                                showCustomSchoolEditor = !showCustomSchoolEditor
                            },
                            colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = Ak.accentText),
                        ) {
                            Text(if (showCustomSchoolEditor) "收起自定义表单" else "自定义院校")
                        }
                    }
                    if (showSchoolPicker.value) {
                        SchoolPickerDialog(
                            schools = state.availableSchools,
                            currentId = state.schoolId,
                            onDismiss = { showSchoolPicker.value = false },
                            onPick = { id ->
                                showSchoolPicker.value = false
                                actions.onAddSchool(id)
                            },
                            onCustomize = { template ->
                                showSchoolPicker.value = false
                                editingSchool = template
                                actions.onClearSchoolProbe()
                                showCustomSchoolEditor = true
                            },
                            onDeleteCustom = actions.onDeleteCustomSchool,
                        )
                    }
                }
            }

            AkExpandableVisibility(showCustomSchoolEditor) {
                Column(Modifier.fillMaxWidth().padding(top = AkSpace.md)) {
                    CustomSchoolEditorCard(
                        initial = editingSchool,
                        probeLoading = state.schoolProbeLoading,
                        probeResult = state.schoolProbeResult,
                        onProbe = actions.onProbeSchool,
                        onImportJson = { raw ->
                            val imported = actions.onImportCustomSchoolJson(raw)
                            if (imported != null) {
                                showCustomSchoolEditor = false
                                editingSchool = null
                            }
                        },
                        onSaveAndLogin = { profile ->
                            val saved = actions.onSaveCustomSchool(profile, true)
                            if (saved != null) {
                                showCustomSchoolEditor = false
                                editingSchool = null
                                actions.onAddSchool(saved.id)
                            }
                        },
                        onCancel = {
                            showCustomSchoolEditor = false
                            editingSchool = null
                            actions.onClearSchoolProbe()
                        },
                    )
                }
            }

            Spacer(Modifier.height(AkSpace.xxl))

            // ------------------------------------------------ 2. 微信 / 支付宝（同组紧凑，内缩细线分层）
            Text("支付渠道", color = Ak.TextFaint, style = AkType.metaStrong, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(AkSpace.xs))
            ChannelCard(
                title = "微信",
                accountId = AccountIds.WECHAT,
                type = AccountType.WECHAT,
                state = state,
                actions = actions,
                balanceInputs = balanceInputs,
            )
            AkInsetDivider(startIndent = 0.dp, endIndent = 0.dp)
            ChannelCard(
                title = "支付宝",
                accountId = AccountIds.ALIPAY,
                type = AccountType.ALIPAY,
                state = state,
                actions = actions,
                balanceInputs = balanceInputs,
            )

            Spacer(Modifier.height(AkSpace.xxl))

            // ------------------------------------------------ 3. 自定义多账户（现金 / 银行卡 / 花呗等）
            CustomAccountsSection(
                state = state,
                actions = actions,
                balanceInputs = balanceInputs,
            )

            Spacer(Modifier.height(AkSpace.xxl))

            // ------------------------------------------------ 4. 自动记账权限直达
            val detectedRom = remember { DeviceRomGuide.detectCurrent() }
            Column(Modifier.fillMaxWidth()) {
                Text(
                    "自动记账权限（${detectedRom.shortLabel}）",
                    color = Ak.Text,
                    style = AkType.sectionTitle,
                )
                Spacer(Modifier.height(AkSpace.xs))
                Text(
                    "通知：" + (if (state.notificationAccessGranted) "已开" else "未开") +
                        " · 无障碍：" + (if (state.accessibilityConnected) "运行中" else "未开") +
                        " · 电池：" + (if (state.batteryExempt) "已豁免" else "未设置"),
                    style = AkType.meta,
                    color = Ak.TextDim,
                )
                Spacer(Modifier.height(AkSpace.md))
                OutlinedButton(
                    onClick = actions.onOpenNotificationSetup,
                    colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = Ak.accentText),
                ) {
                    Text("前往自动记账设置")
                }
            }

            Spacer(Modifier.height(AkSpace.xl))
        }
    }
    }
}

@Composable
private fun ChannelCard(
    title: String,
    accountId: String,
    type: AccountType,
    state: UiState,
    actions: BindingActions,
    balanceInputs: MutableMap<String, String>,
) {
    val account = state.accountOf(accountId)
    val on = account?.enabled == true
    val dismissKeyboard = rememberDismissKeyboard()

    Column(Modifier.fillMaxWidth().padding(vertical = AkSpace.md)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, color = Ak.Text, style = AkType.bodyStrong)
                if (on) {
                    val snapshot = account?.balanceCents ?: 0L
                    val current = state.accountBalances[accountId] ?: snapshot
                    Spacer(Modifier.height(AkSpace.xs))
                    Text(
                        formatCurrencyUnsigned(current),
                        color = Ak.TextDim,
                        style = AkType.rowAmount,
                    )
                }
            }
            Switch(checked = on, onCheckedChange = { actions.onToggleChannel(type, it) })
        }

        if (on) {
            val snapshot = account?.balanceCents ?: 0L
            val current = state.accountBalances[accountId] ?: snapshot
            Spacer(Modifier.height(AkSpace.sm))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
            ) {
                OutlinedTextField(
                    value = balanceInputs[accountId] ?: yuanText(current),
                    onValueChange = { balanceInputs[accountId] = it },
                    label = { Text("$title 余额（元）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = {
                    actions.onSetBalance(
                        accountId,
                        balanceInputs[accountId] ?: yuanText(current),
                    )
                    balanceInputs.remove(accountId)
                    dismissKeyboard()
                }) { Text("保存") }
            }
        }
    }
}

private fun yuanText(cents: Long): String = String.format(Locale.CHINA, "%.2f", cents / 100.0)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomAccountsSection(
    state: UiState,
    actions: BindingActions,
    balanceInputs: MutableMap<String, String>,
) {
    val customAccounts = state.accounts.filter { it.type == AccountType.OTHER }
    var adding by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newBalance by remember { mutableStateOf("0") }
    var newMatchRule by remember { mutableStateOf("") }
    var renamingId by remember { mutableStateOf<String?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var editingRuleId by remember { mutableStateOf<String?>(null) }
    var ruleInput by remember { mutableStateOf("") }
    val dismissKeyboard = rememberDismissKeyboard()

    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "自定义账户",
                color = Ak.Text,
                style = AkType.sectionTitle,
            )
            TextButton(
                onClick = { adding = !adding },
                colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = Ak.accentText),
            ) {
                Text(if (adding) "收起" else "+ 新增账户", style = AkType.metaStrong)
            }
        }

        AkExpandableVisibility(adding) {
            Column(Modifier.padding(top = AkSpace.sm, bottom = AkSpace.md)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                    verticalArrangement = Arrangement.spacedBy(AkSpace.sm),
                ) {
                    listOf("招商银行储蓄卡()", "建设银行储蓄卡()", "花呗", "信用卡()", "现金").forEach { preset ->
                        OutlinedButton(
                            onClick = { newName = preset },
                        ) { Text(preset.removeSuffix("()"), style = AkType.metaStrong) }
                    }
                }
                Spacer(Modifier.height(AkSpace.sm))
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("账户名称") },
                    placeholder = { Text("如：招行储蓄卡(1234) / 花呗 / 现金") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(AkSpace.sm))
                OutlinedTextField(
                    value = newMatchRule,
                    onValueChange = { newMatchRule = it },
                    label = { Text("自动匹配银行与尾号（选填）") },
                    placeholder = { Text("如：招商银行 1234") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                val previewDesc = PaymentAccountMatcher.describeAccountMatch(newName, newMatchRule)
                if (previewDesc != null) {
                    Spacer(Modifier.height(AkSpace.xs))
                    Text(
                        "自动归账：$previewDesc",
                        style = AkType.meta,
                        color = Ak.accentText,
                    )
                }
                Spacer(Modifier.height(AkSpace.sm))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                ) {
                    OutlinedTextField(
                        value = newBalance,
                        onValueChange = { newBalance = it },
                        label = { Text("初始余额（元）") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            if (actions.onAddCustomAccountWithRule != null) {
                                actions.onAddCustomAccountWithRule.invoke(newName, newBalance, newMatchRule)
                            } else {
                                actions.onAddCustomAccount(newName, newBalance)
                            }
                            newName = ""
                            newBalance = "0"
                            newMatchRule = ""
                            adding = false
                            dismissKeyboard()
                        },
                        enabled = newName.isNotBlank(),
                    ) { Text("创建") }
                }
            }
        }

        customAccounts.forEachIndexed { idx, acc ->
            val extraRule = state.accountMatchRules[acc.id].orEmpty()
            val matchDesc = PaymentAccountMatcher.describeAccountMatch(acc.name, extraRule)

            if (idx > 0) AkInsetDivider(startIndent = 0.dp, endIndent = 0.dp)
            Column(Modifier.fillMaxWidth().padding(vertical = AkSpace.md)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(acc.name, color = Ak.Text, style = AkType.bodyStrong)
                        val current = state.accountBalances[acc.id] ?: acc.balanceCents
                        Spacer(Modifier.height(AkSpace.xs))
                        Text(
                            formatCurrencyUnsigned(current) + if (!acc.enabled) "（已停用）" else "",
                            style = AkType.rowAmount,
                            color = Ak.TextDim,
                        )
                        if (matchDesc != null) {
                            Spacer(Modifier.height(AkSpace.xs))
                            Text(
                                "自动归账：$matchDesc",
                                style = AkType.meta,
                                color = Ak.accentText,
                            )
                        }
                    }
                    Switch(
                        checked = acc.enabled,
                        onCheckedChange = { actions.onToggleCustomAccount(acc.id, it) },
                    )
                }

                if (renamingId == acc.id) {
                    Spacer(Modifier.height(AkSpace.sm))
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                    ) {
                        OutlinedTextField(
                            value = renameInput,
                            onValueChange = { renameInput = it },
                            label = { Text("新名称") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                actions.onRenameCustomAccount(acc.id, renameInput)
                                renamingId = null
                                dismissKeyboard()
                            },
                            enabled = renameInput.isNotBlank(),
                        ) { Text("改名") }
                    }
                }

                AkExpandableVisibility(editingRuleId == acc.id) {
                    Column(Modifier.padding(top = AkSpace.sm)) {
                        val editingPreview = PaymentAccountMatcher.describeAccountMatch(acc.name, ruleInput)
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                        ) {
                            OutlinedTextField(
                                value = ruleInput,
                                onValueChange = { ruleInput = it },
                                label = { Text("银行与 4 位尾号（如 招商银行 1234）") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            Button(
                                onClick = {
                                    actions.onSetAccountMatchRule(acc.id, ruleInput)
                                    editingRuleId = null
                                    dismissKeyboard()
                                },
                            ) { Text("保存规则") }
                        }
                        if (editingPreview != null) {
                            Spacer(Modifier.height(AkSpace.xs))
                            Text(
                                "识别结果：$editingPreview",
                                style = AkType.meta,
                                color = Ak.accentText,
                            )
                        }
                    }
                }

                if (acc.enabled) {
                    Spacer(Modifier.height(AkSpace.sm))
                    val current = state.accountBalances[acc.id] ?: acc.balanceCents
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                    ) {
                        OutlinedTextField(
                            value = balanceInputs[acc.id] ?: yuanText(current),
                            onValueChange = { balanceInputs[acc.id] = it },
                            label = { Text("${acc.name} 余额（元）") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = {
                            actions.onSetBalance(acc.id, balanceInputs[acc.id] ?: yuanText(current))
                            balanceInputs.remove(acc.id)
                            dismissKeyboard()
                        }) { Text("保存") }
                    }
                }

                Spacer(Modifier.height(AkSpace.xs))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(AkSpace.xs),
                    verticalArrangement = Arrangement.spacedBy(AkSpace.xs),
                ) {
                    TextButton(onClick = {
                        if (editingRuleId == acc.id) {
                            editingRuleId = null
                        } else {
                            editingRuleId = acc.id
                            ruleInput = extraRule
                        }
                    }) { Text(if (editingRuleId == acc.id) "收起匹配" else "匹配尾号", style = AkType.metaStrong) }
                    TextButton(onClick = {
                        if (renamingId == acc.id) {
                            renamingId = null
                        } else {
                            renamingId = acc.id
                            renameInput = acc.name
                        }
                    }) { Text(if (renamingId == acc.id) "取消改名" else "重命名", style = AkType.metaStrong) }
                    TextButton(onClick = { actions.onDeleteCustomAccount(acc.id) }) {
                        Text("删除", color = Ak.Expense, style = AkType.metaStrong)
                    }
                }
            }
        }

        val hasAutoMatchAccount = customAccounts.any { acc ->
            acc.enabled && PaymentAccountMatcher.describeAccountMatch(
                acc.name,
                state.accountMatchRules[acc.id].orEmpty(),
            ) != null
        }
        if (hasAutoMatchAccount) {
            Spacer(Modifier.height(AkSpace.sm))
            OutlinedButton(
                onClick = actions.onRerouteHistoryByPaymentMethod,
            ) {
                Text("按付款方式归类历史微信/支付宝账目")
            }
        }
    }
}

/**
 * 院校选择：先选学校，再去登录。
 *
 * 展示所有内置高校（中南大学标「已实测」，其余同型高校标「标准模板」）以及用户自定义院校；
 * 支持点任意模板「微调」或点底部「+ 添加自定义高校」进入内联配置面板。
 */
@Composable
private fun SchoolPickerDialog(
    schools: List<SchoolProfile>,
    currentId: String,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
    onCustomize: (SchoolProfile?) -> Unit,
    onDeleteCustom: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Ak.PanelSolid,
        titleContentColor = Ak.Text,
        textContentColor = Ak.Text,
        title = { Text("选择院校") },
        text = {
            Column(
                Modifier
                    .heightIn(max = 400.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                schools.forEach { school ->
                    val selected = school.id == currentId
                    val usable = school.loginKind == LoginKind.CAS_FORM
                    val interaction = remember { MutableInteractionSource() }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(
                                enabled = usable,
                                interactionSource = interaction,
                                indication = null,
                            ) { onPick(school.id) }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    school.displayName,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = if (usable) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                                val tag = when {
                                    school.verified -> "已实测"
                                    school.custom -> "自定义"
                                    else -> "标准模板"
                                }
                                Text(
                                    tag,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (school.verified || school.custom) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                                if (selected) {
                                    Text(
                                        "当前",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary,
                                    )
                                }
                            }
                            Text(
                                "${school.casBaseUrl.removePrefix("https://")} · ${school.ecardBaseUrl.removePrefix("https://")}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (school.custom) {
                            TextButton(onClick = { onCustomize(school) }) { Text("编辑") }
                            TextButton(onClick = { onDeleteCustom(school.id) }) {
                                Text("删除", color = MaterialTheme.colorScheme.error)
                            }
                        } else if (!school.verified) {
                            TextButton(onClick = { onCustomize(school) }) { Text("微调") }
                        }
                    }
                    HorizontalDivider()
                }
            }
        },
        dismissButton = {
            TextButton(onClick = { onCustomize(null) }) { Text("+ 添加自定义高校") }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/**
 * 自定义院校内联编辑器（默认折叠，点击「自定义院校 / + 添加自定义高校 / 微调」展开）。
 * 极简模式只填校名 + 两个域名即可套用标准模板；高级路径参数默认折叠按需微调。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomSchoolEditorCard(
    initial: SchoolProfile?,
    probeLoading: Boolean,
    probeResult: String?,
    onProbe: (SchoolProfile) -> Unit,
    onImportJson: (String) -> Unit,
    onSaveAndLogin: (SchoolProfile) -> Unit,
    onCancel: () -> Unit,
) {
    val isEditingExisting = initial?.custom == true
    var displayName by remember(initial) {
        mutableStateOf(
            when {
                initial == null -> ""
                initial.custom -> initial.displayName
                else -> "${initial.displayName}（自定义）"
            },
        )
    }
    var casBaseUrl by remember(initial) { mutableStateOf(initial?.casBaseUrl ?: "") }
    var ecardBaseUrl by remember(initial) { mutableStateOf(initial?.ecardBaseUrl ?: "") }
    var showAdvanced by remember(initial) { mutableStateOf(false) }
    var casLoginPath by remember(initial) { mutableStateOf(initial?.casLoginPath ?: "/authserver/login") }
    var loginFormId by remember(initial) { mutableStateOf(initial?.loginFormId ?: "pwdFromId") }
    var ecardServiceUrl by remember(initial) { mutableStateOf(if (isEditingExisting) initial?.ecardServiceUrl.orEmpty() else "") }
    var cardUrl by remember(initial) { mutableStateOf(if (isEditingExisting) initial?.cardUrl.orEmpty() else "") }
    var turnoverUrl by remember(initial) { mutableStateOf(if (isEditingExisting) initial?.turnoverUrl.orEmpty() else "") }
    var synAccessSource by remember(initial) { mutableStateOf(initial?.synAccessSource ?: "pc") }
    var copyFeedback by remember { mutableStateOf<String?>(null) }

    val clipboard = LocalClipboardManager.current
    val dismissKeyboard = rememberDismissKeyboard()

    fun buildCandidate(): SchoolProfile = SchoolRegistry.custom(
        id = if (isEditingExisting) initial!!.id else "",
        displayName = displayName.trim(),
        casBaseUrl = casBaseUrl.trim(),
        ecardBaseUrl = ecardBaseUrl.trim(),
        casLoginPath = casLoginPath.trim().ifBlank { "/authserver/login" },
        loginFormId = loginFormId.trim().ifBlank { "pwdFromId" },
        ecardServiceUrl = ecardServiceUrl.trim(),
        cardUrl = cardUrl.trim(),
        turnoverUrl = turnoverUrl.trim(),
        synAccessSource = synAccessSource.trim().ifBlank { null },
    )

    Column(Modifier.fillMaxWidth()) {
        Text(
            if (isEditingExisting) "编辑自定义院校" else "添加自定义高校",
            color = Ak.Text,
            style = AkType.bodyStrong,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(AkSpace.sm))

            OutlinedTextField(
                value = displayName,
                onValueChange = { displayName = it },
                label = { Text("学校名称（如 某某大学）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = casBaseUrl,
                onValueChange = { casBaseUrl = it },
                label = { Text("统一身份认证域名（如 https://ca.xxx.edu.cn）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = ecardBaseUrl,
                onValueChange = { ecardBaseUrl = it },
                label = { Text("一卡通域名（如 https://ecard.xxx.edu.cn）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(6.dp))
            TextButton(onClick = { showAdvanced = !showAdvanced }) {
                Text(if (showAdvanced) "收起高级路径参数" else "高级路径参数（标准模板不通时展开）")
                AkDisclosure(showAdvanced)
            }

            AkExpandableVisibility(showAdvanced) {
                Column(Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = casLoginPath,
                        onValueChange = { casLoginPath = it },
                        label = { Text("登录路径（默认 /authserver/login 或 /cas/login）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = loginFormId,
                        onValueChange = { loginFormId = it },
                        label = { Text("登录表单 id（默认 pwdFromId）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = ecardServiceUrl,
                        onValueChange = { ecardServiceUrl = it },
                        label = { Text("CAS 回调 service 地址（留空按模板生成）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = cardUrl,
                        onValueChange = { cardUrl = it },
                        label = { Text("卡信息接口（留空按模板生成）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = turnoverUrl,
                        onValueChange = { turnoverUrl = it },
                        label = { Text("流水接口（留空按模板生成）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = synAccessSource,
                        onValueChange = { synAccessSource = it },
                        label = { Text("synAccessSource 参数（默认 pc，留空不带）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            if (probeLoading) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "正在检测学校认证页连接与登录表单...",
                    style = MaterialTheme.typography.bodySmall,
                    color = Ak.accentText,
                )
            } else if (!probeResult.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    probeResult,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            copyFeedback?.let { tip ->
                Spacer(Modifier.height(6.dp))
                Text(
                    tip,
                    style = MaterialTheme.typography.bodySmall,
                    color = Ak.accentText,
                )
            }

            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = {
                        dismissKeyboard()
                        onSaveAndLogin(buildCandidate())
                    },
                    enabled = displayName.isNotBlank() && casBaseUrl.isNotBlank() && ecardBaseUrl.isNotBlank(),
                ) { Text("保存并去登录") }
                OutlinedButton(
                    onClick = {
                        dismissKeyboard()
                        onProbe(buildCandidate())
                    },
                    enabled = !probeLoading && casBaseUrl.isNotBlank(),
                ) { Text("测试连接") }
                TextButton(
                    onClick = {
                        val pasted = clipboard.getText()?.text.orEmpty()
                        if (pasted.isBlank()) {
                            copyFeedback = "剪贴板为空，请先复制一段院校配置文本"
                        } else {
                            copyFeedback = null
                            onImportJson(pasted)
                        }
                    },
                ) { Text("从剪贴板导入") }
                TextButton(
                    onClick = {
                        val candidate = buildCandidate()
                        clipboard.setText(AnnotatedString(SchoolProfileCodec.encodeSingle(candidate)))
                        copyFeedback = "已复制该校配置，可直接发给校友导入"
                    },
                    enabled = displayName.isNotBlank() && casBaseUrl.isNotBlank() && ecardBaseUrl.isNotBlank(),
                ) { Text("复制配置") }
                TextButton(onClick = onCancel) { Text("取消") }
            }
    }
}