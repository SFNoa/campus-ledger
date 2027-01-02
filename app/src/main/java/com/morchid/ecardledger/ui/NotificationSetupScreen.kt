package com.morchid.ecardledger.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.morchid.ecardledger.data.AccountType

/**
 * 自动记账设置页：
 * - 行动优先、平整无套框：3 项核心权限直铺展示状态与清晰操作按钮，不再折叠进多层向导与灰底框；
 * - 同组紧凑、跨段以 32dp 宏观留白自然区分，进阶与排查默认折叠收在下方。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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

    val notifOn = state.notificationAccessGranted
    val a11yOn = state.accessibilityConnected
    val batteryOn = state.batteryExempt
    val doneCount = (if (notifOn) 1 else 0) + (if (a11yOn) 1 else 0) + (if (batteryOn) 1 else 0)

    var step1GuideOpen by remember { mutableStateOf(false) }
    var passwordlessOpen by remember { mutableStateOf(false) }
    val diagnosticsActive = state.notifDiagnostics || state.accessibilityDiagnostics ||
        state.notifLog.isNotEmpty() || state.accessibilityLog.isNotEmpty()
    var toolsOpen by remember(diagnosticsActive) { mutableStateOf(diagnosticsActive) }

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
                    .padding(horizontal = AkLayout.pagePadding, vertical = AkSpace.md),
            ) {
                // 页内提示条（仅存在提示时展示）
                (state.error ?: state.message)?.let { text ->
                    AkFocusBlock(
                        Modifier.fillMaxWidth(),
                        tone = if (state.error != null) Ak.Expense else Ak.accent,
                        contentPadding = 0.dp,
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = AkSpace.md, vertical = AkSpace.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(text, style = AkType.meta, modifier = Modifier.weight(1f))
                            TextButton(onClick = onDismissNotice) { Text("知道了", style = AkType.metaStrong) }
                        }
                    }
                    Spacer(Modifier.height(AkSpace.lg))
                }

                // ------------------------------------------------ 1. 顶部总状态 + 机型切换
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (doneCount == 3) {
                                "自动记账已就绪（3/3）"
                            } else {
                                "开启以下 3 项权限（$doneCount/3）"
                            },
                            color = Ak.Text,
                            style = AkType.sectionTitle,
                        )
                        Spacer(Modifier.height(AkSpace.xs))
                        Text(
                            "当前系统教程：${romGuide.systemBadge}",
                            color = Ak.TextDim,
                            style = AkType.meta,
                        )
                    }
                    TextButton(
                        onClick = { showRomPicker = !showRomPicker },
                        contentPadding = PaddingValues(horizontal = AkSpace.sm, vertical = AkSpace.xs),
                    ) {
                        Text(
                            if (showRomPicker) "收起" else "切换品牌",
                            color = Ak.accentText,
                            style = AkType.metaStrong,
                        )
                    }
                }
                AkExpandableVisibility(showRomPicker) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = AkSpace.sm)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                    ) {
                        DeviceRom.entries.forEach { rom ->
                            FilterChip(
                                selected = selectedRom == rom,
                                onClick = {
                                    selectedRom = rom
                                    showRomPicker = false
                                },
                                label = { Text(rom.shortLabel, style = AkType.metaStrong) },
                            )
                        }
                    }
                }

                // 后台断连异常提醒（仅异常时出现）
                if (state.listenerNeedsAttention) {
                    Spacer(Modifier.height(AkSpace.lg))
                    AkFocusBlock(Modifier.fillMaxWidth(), tone = Ak.Expense) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(AppIcons.Warning, null, Modifier.size(18.dp), tint = Ak.Expense)
                            Spacer(Modifier.width(AkSpace.sm))
                            Text(
                                "通知服务未连上系统",
                                color = Ak.Expense,
                                style = AkType.bodyStrong,
                            )
                        }
                        Spacer(Modifier.height(AkSpace.xs))
                        Text(
                            "上次连接：${state.listenerLastConnectedText}",
                            color = Ak.TextDim,
                            style = AkType.meta,
                        )
                        Spacer(Modifier.height(AkSpace.sm))
                        Button(
                            onClick = onOpenBatterySettings,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Ak.Expense,
                                contentColor = Color.White,
                            ),
                        ) { Text("放开后台省电限制", style = AkType.control) }
                    }
                }

                Spacer(Modifier.height(AkSpace.xxl))

                // ------------------------------------------------ 2. 核心权限（平铺直达，无套框）
                Text("核心权限", color = Ak.TextFaint, style = AkType.metaStrong, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(AkSpace.md))

                // ---- 2.1 通知使用权 ----
                PermissionSectionHeader(
                    done = notifOn,
                    title = if (notifOn) "通知使用权已开启" else "还没开启通知使用权",
                    status = if (notifOn) "已开启" else "必需",
                )
                Spacer(Modifier.height(AkSpace.sm))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                    verticalArrangement = Arrangement.spacedBy(AkSpace.sm),
                ) {
                    if (!notifOn) {
                        Button(
                            onClick = onOpenSystemSettings,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Ak.accent,
                                contentColor = Ak.onAccent,
                            ),
                        ) { Text("去开启通知使用权", style = AkType.control) }
                    } else {
                        OutlinedButton(onClick = onOpenSystemSettings) {
                            Text("查看通知权限", style = AkType.metaStrong)
                        }
                    }
                    OutlinedButton(onClick = onOpenWechatNotificationSettings) {
                        Text("检查微信通知", style = AkType.metaStrong)
                    }
                    OutlinedButton(onClick = onOpenAlipayNotificationSettings) {
                        Text("检查支付宝通知", style = AkType.metaStrong)
                    }
                    TextButton(onClick = { step1GuideOpen = !step1GuideOpen }) {
                        Text(
                            if (step1GuideOpen) "收起步骤" else "看文字步骤",
                            color = Ak.TextDim,
                            style = AkType.metaStrong,
                        )
                    }
                }

                AkExpandableVisibility(step1GuideOpen) {
                    Column(Modifier.fillMaxWidth().padding(top = AkSpace.sm)) {
                        romGuide.notificationSteps.forEachIndexed { idx, line ->
                            Step("${idx + 1}", line)
                        }
                    }
                }

                // Android 13+ 受限设置（仅未授权时按需出现，左竖线轻缩进、零灰底大框）
                if (romGuide.needsRestrictedSettings && !notifOn) {
                    Spacer(Modifier.height(AkSpace.md))
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                        Box(
                            Modifier
                                .width(2.dp)
                                .fillMaxHeight()
                                .background(Ak.accent.copy(alpha = 0.5f), RoundedCornerShape(AkRadius.pill)),
                        )
                        Spacer(Modifier.width(AkSpace.md))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "前置步骤：放行「受限设置」（开关灰掉时先点）",
                                color = Ak.Text,
                                style = AkType.metaStrong,
                            )
                            Spacer(Modifier.height(AkSpace.xs))
                            RestrictedSettingsStepsBody(
                                romGuide = romGuide,
                                onTryNotification = onOpenSystemSettings,
                                onTryAccessibility = onOpenAccessibilitySettings,
                                onOpenAppDetails = onOpenAppDetails,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(AkSpace.xl))

                // ---- 2.2 支付页无障碍读取 ----
                PermissionSectionHeader(
                    done = a11yOn,
                    title = when {
                        a11yOn -> "支付页无障碍运行中"
                        state.accessibilityEnabledInSystem -> "无障碍已勾选，待重连"
                        else -> "支付页无障碍读取"
                    },
                    status = if (a11yOn) "运行中" else "推荐",
                    trailing = if (a11yOn || state.accessibilityEnabledInSystem) {
                        {
                            Switch(
                                checked = state.accessibilityCaptureEnabled,
                                onCheckedChange = onToggleAccessibilityCapture,
                            )
                        }
                    } else null,
                )
                Spacer(Modifier.height(AkSpace.xs))
                Text(
                    romGuide.accessibilityPath,
                    color = Ak.TextFaint,
                    style = AkType.meta,
                )
                Spacer(Modifier.height(AkSpace.sm))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                    verticalArrangement = Arrangement.spacedBy(AkSpace.sm),
                ) {
                    if (!a11yOn) {
                        Button(
                            onClick = onOpenAccessibilitySettings,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Ak.accent,
                                contentColor = Ak.onAccent,
                            ),
                        ) { Text("去开启无障碍", style = AkType.control) }
                    } else {
                        OutlinedButton(onClick = onOpenAccessibilitySettings) {
                            Text("查看系统设置", style = AkType.metaStrong)
                        }
                    }
                    if (romGuide.needsRestrictedSettings && !a11yOn) {
                        OutlinedButton(onClick = onOpenAppDetails) {
                            Text("受限设置", style = AkType.metaStrong)
                        }
                    }
                }

                Spacer(Modifier.height(AkSpace.xl))

                // ---- 2.3 后台保活 ----
                PermissionSectionHeader(
                    done = batteryOn,
                    title = "后台保活",
                    status = if (batteryOn) "已豁免" else "建议",
                )
                Spacer(Modifier.height(AkSpace.sm))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                    verticalArrangement = Arrangement.spacedBy(AkSpace.sm),
                ) {
                    if (!batteryOn) {
                        Button(
                            onClick = onOpenBatterySettings,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Ak.accent,
                                contentColor = Ak.onAccent,
                            ),
                        ) { Text("电池无限制", style = AkType.control) }
                    } else {
                        OutlinedButton(onClick = onOpenBatterySettings) {
                            Text("电池已豁免", style = AkType.metaStrong)
                        }
                    }
                    if (romGuide.supportsAutostartShortcut) {
                        OutlinedButton(onClick = { onOpenAutostartSettings(selectedRom) }) {
                            Text("允许自启动", style = AkType.metaStrong)
                        }
                    }
                }

                Spacer(Modifier.height(AkSpace.xxl))

                // ------------------------------------------------ 3. 进阶与排查（默认折叠）
                Text("进阶与排查", color = Ak.TextFaint, style = AkType.metaStrong, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(AkSpace.xs))

                val pInteraction = remember { MutableInteractionSource() }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(interactionSource = pInteraction, indication = null) {
                            passwordlessOpen = !passwordlessOpen
                        }
                        .heightIn(min = AkLayout.touch)
                        .padding(vertical = AkSpace.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "免密支付商户补全",
                        color = Ak.Text,
                        style = AkType.bodyStrong,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        if (state.usageStatsGranted) "已开启" else "可选",
                        color = if (state.usageStatsGranted) Ak.Income else Ak.TextFaint,
                        style = AkType.meta,
                    )
                    Spacer(Modifier.width(AkSpace.xs))
                    AkDisclosure(passwordlessOpen)
                }
                AkExpandableVisibility(passwordlessOpen) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = AkSpace.xs, bottom = AkSpace.lg),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(onClick = onOpenUsageAccessSettings) {
                            Text(
                                if (state.usageStatsGranted) "查看使用情况设置" else "去开启使用情况访问",
                                style = AkType.metaStrong,
                            )
                        }
                        Switch(
                            checked = state.passwordlessEnrichEnabled,
                            onCheckedChange = onTogglePasswordlessEnrich,
                        )
                    }
                }

                AkInsetDivider(startIndent = 0.dp, endIndent = 0.dp)

                val tInteraction = remember { MutableInteractionSource() }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(interactionSource = tInteraction, indication = null) {
                            toolsOpen = !toolsOpen
                        }
                        .heightIn(min = AkLayout.touch)
                        .padding(vertical = AkSpace.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "自检与排查",
                        color = Ak.Text,
                        style = AkType.bodyStrong,
                        modifier = Modifier.weight(1f),
                    )
                    AkDisclosure(toolsOpen)
                }
                AkExpandableVisibility(toolsOpen) {
                    Column(Modifier.fillMaxWidth().padding(top = AkSpace.xs, bottom = AkSpace.lg)) {
                        Text("功能自检", color = Ak.TextDim, style = AkType.metaStrong)
                        Spacer(Modifier.height(AkSpace.sm))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                            verticalArrangement = Arrangement.spacedBy(AkSpace.sm),
                        ) {
                            OutlinedButton(onClick = {
                                onSelfCheck(
                                    AccountType.WECHAT,
                                    "微信支付",
                                    "微信支付凭证：已支付¥3.50 向「自检商户」付款",
                                )
                            }) { Text("模拟微信支出", style = AkType.metaStrong) }
                            OutlinedButton(onClick = {
                                onSelfCheck(AccountType.ALIPAY, "支付宝", "支付宝：收款到账 ¥20.00")
                            }) { Text("模拟支付宝收入", style = AkType.metaStrong) }
                            OutlinedButton(onClick = {
                                onSelfCheck(AccountType.WECHAT, "张三", "我转你 50 元，明天还你")
                            }) { Text("模拟聊天忽略", style = AkType.metaStrong) }
                            OutlinedButton(onClick = onSelfCheckAccessibility) {
                                Text("模拟支付页入账", style = AkType.metaStrong)
                            }
                            OutlinedButton(onClick = onRebuildPairs) {
                                Text("重新扫描内部转账", style = AkType.metaStrong)
                            }
                        }

                        Spacer(Modifier.height(AkSpace.xl))

                        Text("支付通知白名单", color = Ak.TextDim, style = AkType.metaStrong)
                        Spacer(Modifier.height(AkSpace.sm))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                            verticalArrangement = Arrangement.spacedBy(AkSpace.sm),
                        ) {
                            state.notifSenders.forEach { sender ->
                                FilterChip(
                                    selected = false,
                                    onClick = { onRemoveSender(sender) },
                                    leadingIcon = { Icon(AppIcons.Close, "移除$sender", Modifier.size(16.dp)) },
                                    label = { Text(sender, style = AkType.metaStrong) },
                                )
                            }
                        }

                        Spacer(Modifier.height(AkSpace.xl))

                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("通知诊断", color = Ak.Text, style = AkType.bodyStrong)
                                Text("记录收到的通知与判定结果", color = Ak.TextFaint, style = AkType.meta)
                            }
                            Switch(checked = state.notifDiagnostics, onCheckedChange = onToggleDiagnostics)
                        }

                        if (state.notifLog.isNotEmpty()) {
                            Spacer(Modifier.height(AkSpace.sm))
                            state.notifLog.take(10).forEach { entry ->
                                Column(Modifier.fillMaxWidth().padding(vertical = AkSpace.sm)) {
                                    Text(entry.appName + " · " + entry.verdict, style = AkType.control)
                                    Text("标题：" + entry.title.ifBlank { "（无）" }, style = AkType.meta)
                                    Text("正文：" + entry.text.take(50), style = AkType.meta)
                                    Text(entry.reason, style = AkType.meta, color = Ak.TextDim)
                                    if (entry.verdict == "已忽略" && entry.title.isNotBlank() &&
                                        entry.title !in state.notifSenders
                                    ) {
                                        TextButton(onClick = { onAddSender(entry.title) }) {
                                            Text("把「${entry.title.take(12)}」加入白名单", style = AkType.metaStrong)
                                        }
                                    }
                                }
                                AkInsetDivider(startIndent = 0.dp, endIndent = 0.dp)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(AkSpace.sm)) {
                                val clipboard = LocalClipboardManager.current
                                TextButton(onClick = {
                                    val dump = state.notifLog.joinToString("\n") { e ->
                                        "[${e.appName}] 标题=${e.title} | 正文=${e.text} | ${e.verdict} | ${e.reason}"
                                    }
                                    clipboard.setText(AnnotatedString(dump))
                                    onDiagnosticsCopied()
                                }) { Text("复制诊断记录", style = AkType.metaStrong) }
                                TextButton(onClick = onClearLog) { Text("清空诊断记录", style = AkType.metaStrong) }
                            }
                        }

                        Spacer(Modifier.height(AkSpace.md))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("无障碍页面诊断", color = Ak.Text, style = AkType.bodyStrong)
                                Text("记录支付页识别结果", color = Ak.TextFaint, style = AkType.meta)
                            }
                            Switch(
                                checked = state.accessibilityDiagnostics,
                                onCheckedChange = onToggleAccessibilityDiagnostics,
                            )
                        }

                        if (state.accessibilityLog.isNotEmpty()) {
                            Spacer(Modifier.height(AkSpace.sm))
                            state.accessibilityLog.take(10).forEach { entry ->
                                Column(Modifier.fillMaxWidth().padding(vertical = AkSpace.sm)) {
                                    Text("${entry.appName} · ${entry.title} · ${entry.verdict}", style = AkType.control)
                                    Text(entry.text.take(100), style = AkType.meta)
                                    Text(entry.reason, style = AkType.meta, color = Ak.TextDim)
                                }
                                AkInsetDivider(startIndent = 0.dp, endIndent = 0.dp)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(AkSpace.sm)) {
                                val a11yClipboard = LocalClipboardManager.current
                                TextButton(onClick = {
                                    val dump = state.accessibilityLog.joinToString("\n") { e ->
                                        "[无障碍:${e.appName}] ${e.title} | ${e.text} | ${e.verdict} | ${e.reason}"
                                    }
                                    a11yClipboard.setText(AnnotatedString(dump))
                                    onDiagnosticsCopied()
                                }) { Text("复制无障碍诊断", style = AkType.metaStrong) }
                                TextButton(onClick = onClearAccessibilityLog) { Text("清空", style = AkType.metaStrong) }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(AkSpace.xl))
            }
        }
    }
}

@Composable
private fun PermissionSectionHeader(
    done: Boolean,
    title: String,
    status: String,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (done) Ak.Income else Ak.LineStrong),
        )
        Spacer(Modifier.width(AkSpace.sm))
        Text(
            title,
            color = Ak.Text,
            style = AkType.bodyStrong,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) {
            trailing()
        } else {
            Text(
                status,
                color = if (done) Ak.Income else Ak.TextDim,
                style = AkType.meta,
            )
        }
    }
}

@Composable
private fun Step(index: String, text: String) {
    Row(Modifier.padding(vertical = AkSpace.xs)) {
        Text(
            "$index.",
            color = Ak.accentText,
            style = AkType.metaStrong,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(end = AkSpace.sm),
        )
        Text(text, color = Ak.TextDim, style = AkType.meta)
    }
}
