package com.morchid.ecardledger.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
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
                .padding(16.dp),
        ) {
            (state.error ?: state.message)?.let { text ->
                Card(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (state.error != null) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        },
                    ),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(text, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(6.dp))
                        TextButton(onClick = actions.onDismissNotice) { Text("知道了") }
                    }
                }
            }

            Text(
                "每一项都可以不绑定，按自己需要开启即可；不绑定也能随时手动记账。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(16.dp))

            // ------------------------------------------------ 校园卡
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        "校园卡" + if (state.schoolName.isNotEmpty()) " · ${state.schoolName}" else "",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(8.dp))

                    if (state.loggedIn) {
                        val badge = when {
                            state.schoolVerified -> "已实测"
                            state.schoolCustom -> "自定义院校"
                            else -> "标准模板"
                        }
                        Text(
                            "✅ 已绑定：" + state.username.ifBlank { "网页登录会话" } + "（$badge）",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        val cardStatus = state.cardStatus
                        if (cardStatus.frozen || cardStatus.lost) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                buildString {
                                    append("⚠️ 校园卡当前状态：")
                                    if (cardStatus.frozen) append("已冻结 ")
                                    if (cardStatus.lost) append("已挂失")
                                }.trim(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        if (cardStatus.pendingBalanceCents > 0L) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "待圈存 / 过渡余额：¥" + yuanText(cardStatus.pendingBalanceCents) +
                                    "（刷卡贴机后自动到账）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "日常同步自动按增量拉取以减少请求并保护账号；登录过期时可随时原地续签。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))

                        if (!confirmUnbind) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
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
                                "解除后不再自动同步校园卡；已经同步进来的记录会保留，不会删除。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = {
                                    actions.onUnbindCampus()
                                    confirmUnbind = false
                                }) { Text("确认解除") }
                                TextButton(onClick = { confirmUnbind = false }) { Text("取消") }
                            }
                        }
                    } else {
                        Text(
                            "未绑定。支持内置同型高校标准模板与自定义添加，绑定后可自动同步余额与消费记录。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        val showSchoolPicker = remember { mutableStateOf(false) }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(onClick = { showSchoolPicker.value = true }) { Text("添加高校") }
                            OutlinedButton(
                                onClick = {
                                    editingSchool = null
                                    actions.onClearSchoolProbe()
                                    showCustomSchoolEditor = !showCustomSchoolEditor
                                },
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
            }

            if (showCustomSchoolEditor) {
                Spacer(Modifier.height(12.dp))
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

            Spacer(Modifier.height(12.dp))

            // ------------------------------------------------ 微信 / 支付宝
            ChannelCard(
                title = "微信",
                accountId = AccountIds.WECHAT,
                type = AccountType.WECHAT,
                state = state,
                actions = actions,
                balanceInputs = balanceInputs,
            )
            Spacer(Modifier.height(12.dp))
            ChannelCard(
                title = "支付宝",
                accountId = AccountIds.ALIPAY,
                type = AccountType.ALIPAY,
                state = state,
                actions = actions,
                balanceInputs = balanceInputs,
            )

            Spacer(Modifier.height(16.dp))

            // ------------------------------------------------ 自定义多账户（现金 / 银行卡 / 花呗等）
            CustomAccountsSection(
                state = state,
                actions = actions,
                balanceInputs = balanceInputs,
            )

            Spacer(Modifier.height(16.dp))

            val detectedRom = remember { DeviceRomGuide.detectCurrent() }
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text(
                        "自动记账权限状态（${detectedRom.shortLabel}）",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "通知使用权：" + (if (state.notificationAccessGranted) "已开启" else "未开启") +
                            " · 无障碍增强：" + (if (state.accessibilityConnected) "运行中" else "未开启") +
                            " · 电池优化：" + (if (state.batteryExempt) "已豁免" else "建议开启"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = actions.onOpenNotificationSetup,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("自动记账权限与本机教程")
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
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

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Switch(checked = on, onCheckedChange = { actions.onToggleChannel(type, it) })
            }
            Spacer(Modifier.height(4.dp))
            Text(
                if (on) {
                    "✅ 已开启：自动监听${title}支付通知并入账"
                } else {
                    "未开启。打开开关并授权通知权限后，自动记录${title}收支。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (on) {
                Spacer(Modifier.height(12.dp))

                // 当前余额 = 快照 + 快照之后的流水。
                // 老实现只存了快照，所以流水进进出出、余额纹丝不动（真机反馈过）。
                val snapshot = account?.balanceCents ?: 0L
                val current = state.accountBalances[accountId] ?: snapshot
                Text(
                    "当前余额 ¥" + yuanText(current),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (current != snapshot) {
                    Text(
                        "按上次保存的余额 ¥" + yuanText(snapshot) + " 加减后续流水自动算出",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                        // 提交后收键盘（输入框不会自己失焦）
                        dismissKeyboard()
                    }) { Text("保存") }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "填入当前在${title}里看到的实际余额即可，之后每笔收支都会自动加减，无需反复修改。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "自定义账户",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                TextButton(onClick = { adding = !adding }) {
                    Text(if (adding) "收起" else "+ 新增账户")
                }
            }
            Text(
                "添加银行卡（如「招行储蓄卡(1234)」「建行信用卡 5678」）、花呗或现金。微信/支付宝付款识别到对应银行和尾号时，会自动归入该账户并同步扣减余额。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (adding) {
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf("招商银行储蓄卡()", "建设银行储蓄卡()", "花呗", "信用卡()", "现金").forEach { preset ->
                        OutlinedButton(
                            onClick = { newName = preset },
                        ) { Text(preset.removeSuffix("()")) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("账户名称") },
                    placeholder = { Text("例如：招行储蓄卡(1234) / 花呗 / 现金") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = newMatchRule,
                    onValueChange = { newMatchRule = it },
                    label = { Text("自动匹配银行与尾号（选填）") },
                    placeholder = { Text("名称已写银行和尾号可留空；别名账户可填如：招商银行 1234") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                val previewDesc = PaymentAccountMatcher.describeAccountMatch(newName, newMatchRule)
                if (previewDesc != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "✓ 将自动匹配微信/支付宝付款方式：$previewDesc",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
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

            customAccounts.forEach { acc ->
                val extraRule = state.accountMatchRules[acc.id].orEmpty()
                val matchDesc = PaymentAccountMatcher.describeAccountMatch(acc.name, extraRule)

                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(acc.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        val current = state.accountBalances[acc.id] ?: acc.balanceCents
                        Text(
                            "当前余额 ¥" + yuanText(current) + if (!acc.enabled) "（已停用）" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            if (matchDesc != null) {
                                "自动归账：$matchDesc"
                            } else {
                                "未绑定银行/尾号（点下方「匹配尾号」可自动承接微信/支付宝对应卡消费）"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (matchDesc != null) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    Switch(
                        checked = acc.enabled,
                        onCheckedChange = { actions.onToggleCustomAccount(acc.id, it) },
                    )
                }

                if (renamingId == acc.id) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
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

                if (editingRuleId == acc.id) {
                    Spacer(Modifier.height(6.dp))
                    val editingPreview = PaymentAccountMatcher.describeAccountMatch(acc.name, ruleInput)
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "识别结果：$editingPreview",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                if (acc.enabled) {
                    Spacer(Modifier.height(8.dp))
                    val current = state.accountBalances[acc.id] ?: acc.balanceCents
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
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

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    TextButton(onClick = {
                        if (editingRuleId == acc.id) {
                            editingRuleId = null
                        } else {
                            editingRuleId = acc.id
                            ruleInput = extraRule
                        }
                    }) { Text(if (editingRuleId == acc.id) "收起匹配" else "匹配尾号") }
                    TextButton(onClick = {
                        if (renamingId == acc.id) {
                            renamingId = null
                        } else {
                            renamingId = acc.id
                            renameInput = acc.name
                        }
                    }) { Text(if (renamingId == acc.id) "取消改名" else "重命名") }
                    TextButton(onClick = { actions.onDeleteCustomAccount(acc.id) }) {
                        Text("删除", color = MaterialTheme.colorScheme.error)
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
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = actions.onRerouteHistoryByPaymentMethod,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("按付款方式归类历史微信/支付宝账目")
                }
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
                Text(
                    "内置「金智 CAS + 新中新」同型高校标准模板，标有「已实测」的已完整跑通；其他学校可直接尝试绑定，也可点「微调」或新增自定义高校。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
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

    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                if (isEditingExisting) "编辑自定义院校" else "添加自定义高校（金智 CAS + 新中新）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "同属「金智统一身份认证 + 新中新一卡通」的高校，通常只需填写校名与下面两个域名，其余接口会自动按标准模板生成。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))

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
                Text(if (showAdvanced) "收起高级路径参数 ▲" else "高级路径参数（标准模板不通时展开）▾")
            }

            if (showAdvanced) {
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

            if (probeLoading) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "正在检测学校认证页连接与登录表单...",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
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
                    color = MaterialTheme.colorScheme.primary,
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
}