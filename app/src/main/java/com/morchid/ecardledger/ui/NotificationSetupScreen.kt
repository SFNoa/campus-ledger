package com.morchid.ecardledger.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.morchid.ecardledger.data.AccountType

/**
 * 自动记账权限、分机型设置教程与自检页。
 *
 * 自动识别当前手机系统（小米 HyperOS/MIUI、华为、荣耀、OPPO、vivo、三星、魅族等），
 * 展示对应的准确开启路径与直达按钮；渠道开关与余额统一放在「绑定中心」。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationSetupScreen(
    state: UiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpenSystemSettings: () -> Unit,
    onSelfCheck: (AccountType, String, String) -> Unit,
    onRebuildPairs: () -> Unit,
    onToggleDiagnostics: (Boolean) -> Unit = {},
    onAddSender: (String) -> Unit = {},
    onRemoveSender: (String) -> Unit = {},
    onAddChannel: (String) -> Unit = {},
    onRemoveChannel: (String) -> Unit = {},
    onClearLog: () -> Unit = {},
    onDiagnosticsCopied: () -> Unit = {},
    onOpenAccessibilitySettings: () -> Unit = {},
    onOpenAppDetails: () -> Unit = {},
    onOpenBatterySettings: () -> Unit = {},
    onOpenAutostartSettings: (DeviceRom) -> Unit = {},
    onOpenWechatNotificationSettings: () -> Unit = {},
    onOpenAlipayNotificationSettings: () -> Unit = {},
    onToggleAccessibilityCapture: (Boolean) -> Unit = {},
    onOpenUsageAccessSettings: () -> Unit = {},
    onTogglePasswordlessEnrich: (Boolean) -> Unit = {},
    onToggleAccessibilityDiagnostics: (Boolean) -> Unit = {},
    onClearAccessibilityLog: () -> Unit = {},
    onSelfCheckAccessibility: () -> Unit = {},
    onDismissNotice: () -> Unit,
    initialRom: DeviceRom = remember { DeviceRomGuide.detectCurrent() },
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) onRefresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var selectedRom by remember(initialRom) { mutableStateOf(initialRom) }
    var showRomPicker by remember { mutableStateOf(false) }
    val romGuide = remember(selectedRom) { DeviceRomGuide.guideFor(rom = selectedRom) }
    var showSelfCheck by remember { mutableStateOf(false) }

    AkBackground(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            AkTopBar(
                title = "自动记账设置",
                latin = "AUTO LEDGER",
                onBack = onBack,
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
                        TextButton(onClick = onDismissNotice) { Text("知道了") }
                    }
                }
            }

            // ------------------------------------------------ 当前机型与系统教学适配卡
            Card(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "当前系统教程：${romGuide.systemBadge}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                "下方步骤与快捷跳转已按该系统适配。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { showRomPicker = !showRomPicker }) {
                            Text(if (showRomPicker) "收起" else "切换品牌")
                        }
                    }
                    if (showRomPicker) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            DeviceRom.entries.forEach { rom ->
                                FilterChip(
                                    selected = selectedRom == rom,
                                    onClick = { selectedRom = rom },
                                    label = { Text(rom.shortLabel, fontSize = 11.sp) },
                                )
                            }
                        }
                    }
                }
            }

            // ------------------------------------------------ Android 13+ 前置放行「受限设置」分步卡片
            if (romGuide.needsRestrictedSettings) {
                val anyLocked = !state.notificationAccessGranted || !state.accessibilityEnabledInSystem
                var restrictedExpanded by remember(anyLocked) { mutableStateOf(anyLocked) }
                Card(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (anyLocked) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                    ),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (anyLocked) {
                                    "前置步骤：放行「受限设置」（开关灰掉时必看）"
                                } else {
                                    "受限设置放行说明（已授权可忽略）"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { restrictedExpanded = !restrictedExpanded }) {
                                Text(if (restrictedExpanded) "收起" else "展开")
                            }
                        }
                        if (restrictedExpanded) {
                            Spacer(Modifier.height(6.dp))
                            RestrictedSettingsStepsBody(
                                romGuide = romGuide,
                                onTryNotification = onOpenSystemSettings,
                                onTryAccessibility = onOpenAccessibilitySettings,
                                onOpenAppDetails = onOpenAppDetails,
                            )
                        }
                    }
                }
            }

            // ------------------------------------------------ 后台保活异常提醒（按当前 ROM 给出准确方案）
            if (state.listenerNeedsAttention) {
                Card(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                    ),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            "⚠️ 通知服务暂时未连上系统",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "权限已授予，但系统当前限制了后台连接（常见于应用更新或省电清理后）。" +
                                "按 ${romGuide.rom.shortLabel} 建议排查：",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(6.dp))
                        romGuide.keepAliveSteps.forEachIndexed { idx, line ->
                            Step("${idx + 1}", line)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "上次连接：${state.listenerLastConnectedText}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (romGuide.supportsAutostartShortcut) {
                                Button(onClick = { onOpenAutostartSettings(selectedRom) }) {
                                    Text("去开自启动")
                                }
                            }
                            OutlinedButton(onClick = onOpenBatterySettings) {
                                Text("忽略电池优化")
                            }
                        }
                    }
                }
            }

            // ------------------------------------------------ 通知使用权状态与直达
            val granted = state.notificationAccessGranted
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (granted) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.errorContainer
                    },
                ),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        if (granted) "✅ 通知使用权已开启" else "⚠️ 还没开启通知使用权",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (granted) {
                            "系统已授权监听支付通知。开启微信/支付宝消息提醒后即可实时入账。"
                        } else {
                            "点下方按钮会直接跳到「我的账本」通知开关页（部分机型为权限列表），打开开关即可。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!granted) {
                            Button(onClick = onOpenSystemSettings) { Text("去开启通知使用权") }
                        } else {
                            OutlinedButton(onClick = onOpenSystemSettings) { Text("查看通知使用权") }
                        }
                        if (romGuide.needsRestrictedSettings && !granted) {
                            OutlinedButton(onClick = onOpenAppDetails) { Text("受限设置") }
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // ------------------------------------------------ 分机型开启步骤 + 微信/支付宝通知直达
            SectionTitle("开启步骤")
            romGuide.notificationSteps.forEachIndexed { idx, stepText ->
                Step("${idx + 1}", stepText)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onOpenWechatNotificationSettings) {
                    Text("检查微信通知")
                }
                OutlinedButton(onClick = onOpenAlipayNotificationSettings) {
                    Text("检查支付宝通知")
                }
            }

            Spacer(Modifier.height(12.dp))
            SectionTitle("后台保活建议（防漏记）")
            romGuide.keepAliveSteps.forEachIndexed { idx, stepText ->
                Step("${idx + 1}", stepText)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onOpenBatterySettings) {
                    Text(if (state.batteryExempt) "电池优化已豁免" else "忽略电池优化")
                }
                if (romGuide.supportsAutostartShortcut) {
                    OutlinedButton(onClick = { onOpenAutostartSettings(selectedRom) }) {
                        Text("去开自启动")
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text("隐私说明", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "仅在手机本地识别微信、支付宝的收付款通知，不读取普通聊天内容，不联网上传，也不需要账号密码。" +
                            "开启免密补全后，会在付款瞬间临时核对同时间段的银行或消费订单通知，用完即弃、不留原文。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text(
                        "开启或关闭微信、支付宝自动记账，以及修改账户余额，请到「绑定中心」。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            Spacer(Modifier.height(20.dp))

            // ------------------------------------------------ 无障碍支付页静默读取（可选增强）
            SectionTitle("无障碍读取支付页（推荐增强）")
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = when {
                        state.accessibilityConnected -> MaterialTheme.colorScheme.secondaryContainer
                        state.accessibilityEnabledInSystem -> MaterialTheme.colorScheme.errorContainer
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    },
                ),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        when {
                            state.accessibilityConnected -> "✅ 支付页无障碍服务运行中"
                            state.accessibilityEnabledInSystem -> "⚠️ 无障碍已开启，但服务当前被系统断开"
                            else -> "⚪ 未开启无障碍读取（可选增强）"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (state.accessibilityEnabledInSystem && !state.accessibilityConnected) {
                            "系统在省电清理或应用更新后偶尔会断开无障碍。请先确保电池优化设为无限制并允许自启动，再进无障碍把「我的账本（支付页自动记账）」关掉重开即可。"
                        } else {
                            "微信通知常只显示金额，不含真实商户名、付款卡和发红包金额。开启后可在付款时静默补全店名、红包金额，并将付款方式写入备注，全程无弹窗打扰。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onOpenAccessibilitySettings) {
                            Text(if (state.accessibilityEnabledInSystem) "查看无障碍设置" else "去开启无障碍")
                        }
                        OutlinedButton(onClick = onOpenAppDetails) {
                            Text("受限设置")
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            SectionTitle("无障碍开启路径（${romGuide.rom.shortLabel}）")
            if (romGuide.needsRestrictedSettings) {
                Step("1", "若系统提示「受限设置」导致开关灰掉：${romGuide.restrictedSettingsPath}")
                Step("2", "点上方「去开启无障碍」，依次进入：${romGuide.accessibilityPath}")
                Step("3", "开启后付款或发红包会自动补全详情；也可点下方自检按钮提前测试。")
            } else {
                Step("1", "点上方「去开启无障碍」，依次进入：${romGuide.accessibilityPath}")
                Step("2", "开启后付款或发红包会自动补全详情；也可点下方自检按钮提前测试。")
            }

            Spacer(Modifier.height(10.dp))
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text("无障碍读取边界", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "仅作用于微信和支付宝的支付、红包、转账和账单详情页；不读取聊天内容，不读取密码框，不申请模拟点击权限，不弹悬浮窗，全部在本地完成。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("启用支付页静默读取", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "可随时在这里临时暂停，无需到系统设置里关闭无障碍。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = state.accessibilityCaptureEnabled,
                    onCheckedChange = onToggleAccessibilityCapture,
                )
            }

            Spacer(Modifier.height(20.dp))

            // ------------------------------------------------ 免密支付商户补全（三层离线增强）
            SectionTitle("免密支付商户补全（三层离线增强）")
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (state.usageStatsGranted) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                ),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        if (state.usageStatsGranted) {
                            "✅ 免密商户补全已全部就绪"
                        } else {
                            "⚪ 前台免密识别未开启（前两项已默认生效）"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "免密扣款不会弹出收银台，通知往往只有金额。本功能通过三种本地方式自动补全店名与扣款卡：\n" +
                            "1. 自动对照同时间收到的银行通知、扣款短信或外卖/打车订单通知；\n" +
                            "2. 识别微信小程序顶部标题（如瑞幸、美团），不读取页面与聊天；\n" +
                            "3. 可选开启「使用情况访问」，仅在免密通知缺少店名时看一眼当前前台应用，平时零耗电。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onOpenUsageAccessSettings) {
                            Text(if (state.usageStatsGranted) "查看使用情况设置" else "去开启使用情况访问")
                        }
                        OutlinedButton(onClick = onOpenAppDetails) {
                            Text("受限设置")
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("启用免密支付商户补全", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "开启后会自动把免密扣款里的「微信支付/支付宝」补全为具体消费商户。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = state.passwordlessEnrichEnabled,
                    onCheckedChange = onTogglePasswordlessEnrich,
                )
            }

            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onSelfCheckAccessibility) {
                Text("自检：模拟微信支付页入账")
            }

            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("无障碍页面诊断", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "默认关闭。仅记录微信/支付宝支付页的识别结果（不记录聊天），便于排查漏记。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = state.accessibilityDiagnostics,
                    onCheckedChange = onToggleAccessibilityDiagnostics,
                )
            }

            if (state.accessibilityLog.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                state.accessibilityLog.take(10).forEach { entry ->
                    Card(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (entry.verdict == "未命中") {
                                MaterialTheme.colorScheme.surfaceVariant
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            },
                        ),
                    ) {
                        Column(Modifier.padding(10.dp)) {
                            Text(
                                "${entry.appName} · ${entry.title} · ${entry.verdict}",
                                style = MaterialTheme.typography.labelLarge,
                            )
                            Text(entry.text.take(100), style = MaterialTheme.typography.bodySmall)
                            Text(
                                entry.reason,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val a11yClipboard = LocalClipboardManager.current
                    TextButton(onClick = {
                        val dump = state.accessibilityLog.joinToString("\n") { e ->
                            "[无障碍:${e.appName}] ${e.title} | ${e.text} | ${e.verdict} | ${e.reason}"
                        }
                        a11yClipboard.setText(AnnotatedString(dump))
                        onDiagnosticsCopied()
                    }) { Text("复制无障碍诊断") }
                    TextButton(onClick = onClearAccessibilityLog) { Text("清空") }
                }
            }

            Spacer(Modifier.height(20.dp))

            // ------------------------------------------------ 功能自检
            SectionTitle("功能自检")
            Text(
                "点击下方按钮模拟一条微信或支付宝通知，快速确认自动记账是否正常工作。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    showSelfCheck = true
                    onSelfCheck(
                        AccountType.WECHAT,
                        "微信支付",
                        "微信支付凭证：已支付¥3.50 向「自检商户」付款",
                    )
                }) { Text("模拟微信支出") }
                OutlinedButton(onClick = {
                    showSelfCheck = true
                    onSelfCheck(
                        AccountType.ALIPAY,
                        "支付宝",
                        "支付宝：收款到账 ¥20.00",
                    )
                }) { Text("模拟支付宝收入") }
            }
            if (showSelfCheck) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "结果已显示在本页顶部，也可返回流水页查看测试记录。",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            Spacer(Modifier.height(12.dp))
            Text(
                "防误记测试：普通聊天里提到金额会自动忽略，无金额红包通知会记为「待确认」。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    showSelfCheck = true
                    onSelfCheck(AccountType.WECHAT, "张三", "我转你 50 元，明天还你")
                }) { Text("模拟聊天消息") }
                OutlinedButton(onClick = {
                    showSelfCheck = true
                    onSelfCheck(AccountType.WECHAT, "微信", "[微信红包]恭喜发财，大吉大利")
                }) { Text("模拟红包通知") }
            }

            Spacer(Modifier.height(20.dp))

            // ------------------------------------------------ 发送方白名单
            SectionTitle("支付通知的来源白名单")
            Text(
                "先按发送方筛一道：只识别来自白名单（或含明确收付款措辞）的通知，普通好友聊天与群消息会被自动忽略。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            state.notifSenders.forEach { sender ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(sender, style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { onRemoveSender(sender) }) { Text("移除") }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "若真实支付通知被忽略，可打开下方通知诊断查看标题后一键放行。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(20.dp))

            // ------------------------------------------------ 通知诊断
            SectionTitle("通知诊断")
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("记录收到的通知与判定结果", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "默认关闭。开启后会在本地保留近期微信/支付宝通知的标题和判定结果，方便排查漏记原因。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = state.notifDiagnostics, onCheckedChange = onToggleDiagnostics)
            }

            if (state.notifLog.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                state.notifLog.take(10).forEach { entry ->
                    Card(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (entry.verdict == "已忽略") {
                                MaterialTheme.colorScheme.surfaceVariant
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            },
                        ),
                    ) {
                        Column(Modifier.padding(10.dp)) {
                            Text(
                                entry.appName + " · " + entry.verdict,
                                style = MaterialTheme.typography.labelLarge,
                            )
                            Text(
                                "标题：" + entry.title.ifBlank { "（无）" },
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                "正文：" + entry.text.take(50),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                entry.reason,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (entry.channelId.isNotBlank()) {
                                Text(
                                    "渠道：" + entry.channelId,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (entry.verdict == "已忽略" && entry.title.isNotBlank() &&
                                entry.title !in state.notifSenders
                            ) {
                                TextButton(onClick = { onAddSender(entry.title) }) {
                                    Text("把「${entry.title.take(12)}」加入白名单")
                                }
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val clipboard = LocalClipboardManager.current
                    TextButton(onClick = {
                        val dump = state.notifLog.joinToString("\n") { e ->
                            "[${e.appName}] 标题=${e.title} | 正文=${e.text} | ${e.verdict} | ${e.reason}"
                        }
                        clipboard.setText(AnnotatedString(dump))
                        onDiagnosticsCopied()
                    }) { Text("复制诊断记录") }
                    TextButton(onClick = onClearLog) { Text("清空诊断记录") }
                }
            } else if (state.notifDiagnostics) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "暂无记录。完成一笔微信或支付宝交易后再回来查看。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(20.dp))
            SectionTitle("内部转账配对")
            Text(
                "校园卡充值与微信/支付宝对应的扣款会自动配对为内部转账，避免在收支统计里重复计算。新开自动记账或导入历史账单后，可点此重新配对一次。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onRebuildPairs) { Text("重新扫描内部转账") }

            Spacer(Modifier.height(32.dp))
        }
    }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(bottom = 8.dp),
    )
}

@Composable
private fun Step(index: String, text: String) {
    Row(Modifier.padding(vertical = 3.dp)) {
        Text(
            "$index.",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(end = 8.dp),
        )
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
