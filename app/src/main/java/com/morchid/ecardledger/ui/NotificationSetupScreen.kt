package com.morchid.ecardledger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
 * 自动记账引导与设置页（一步一步纵向向导）：
 * - 任何时刻只展开「当前这一步」作为唯一焦点，每步只有 1 个清晰主按钮，不再把一堆按钮摊开；
 * - 已完成的步骤自动收拢为 1 行绿勾状态，未开始的下一步收拢为 1 行预告，点任意行可随时切换复查；
 * - 全部 3/3 就绪后全部收拢成清爽的 3 行状态清单，进阶项与诊断默认折叠在底部。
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

    // 自动聚焦第一个未完成的步骤；全部 3/3 完成时为 null（全部收拢成干净状态清单）
    fun firstIncompleteStep(): Int? = when {
        !notifOn -> 1
        !a11yOn -> 2
        !batteryOn -> 3
        else -> null
    }

    var activeStep by remember { mutableStateOf(firstIncompleteStep()) }
    LaunchedEffect(notifOn, a11yOn, batteryOn) {
        // 当前聚焦的步骤刚被用户开启完成时，丝滑自动推进到下一个未完成步骤
        when (activeStep) {
            1 -> if (notifOn) activeStep = firstIncompleteStep()
            2 -> if (a11yOn) activeStep = firstIncompleteStep()
            3 -> if (batteryOn) activeStep = firstIncompleteStep()
        }
    }

    var step1GuideOpen by remember { mutableStateOf(false) }
    var passwordlessOpen by remember { mutableStateOf(false) }
    val diagnosticsActive = state.notifDiagnostics || state.accessibilityDiagnostics ||
        state.notifLog.isNotEmpty() || state.accessibilityLog.isNotEmpty()
    var toolsOpen by remember(diagnosticsActive) { mutableStateOf(diagnosticsActive) }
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
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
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
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(text, style = AkType.meta, modifier = Modifier.weight(1f))
                            TextButton(onClick = onDismissNotice) { Text("知道了", style = AkType.metaStrong) }
                        }
                    }
                }

                // ------------------------------------------------ 顶部：总进度 + 机型切换（无框直铺）
                Column(Modifier.fillMaxWidth().padding(vertical = AkSpace.xs)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (doneCount == 3) {
                                    "自动记账已全部就绪（3/3）"
                                } else {
                                    "按顺序完成以下 3 步（已完成 $doneCount/3）"
                                },
                                color = Ak.Text,
                                style = AkType.bodyStrong,
                                fontWeight = FontWeight.Bold,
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
                        Column(Modifier.fillMaxWidth()) {
                            Spacer(Modifier.height(AkSpace.sm))
                            Row(
                                Modifier
                                    .fillMaxWidth()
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
                    }
                }

                // ------------------------------------------------ 后台断连异常提醒（仅异常时出现的唯一焦点块）
                if (state.listenerNeedsAttention) {
                    AkFocusBlock(Modifier.fillMaxWidth(), tone = Ak.Expense) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(AppIcons.Warning, null, Modifier.size(18.dp), tint = Ak.Expense)
                        Spacer(Modifier.width(AkSpace.sm))
                        Text(
                            "通知服务暂时未连上系统",
                            color = Ak.Expense,
                            style = AkType.bodyStrong,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                        Spacer(Modifier.height(AkSpace.xs))
                        Text(
                            "系统限制了后台连接（上次：${state.listenerLastConnectedText}），请重新放开省电或自启动。",
                            color = Ak.TextDim,
                            style = AkType.meta,
                        )
                        Spacer(Modifier.height(AkSpace.sm))
                        Button(
                            onClick = { activeStep = 3 },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Ak.Expense,
                                contentColor = Color.White,
                            ),
                        ) { Text("前往第 3 步修复后台保活", style = AkType.control) }
                    }
                }

                AkLine()

                // ------------------------------------------------ 纵向三步向导（一次只展开 1 步，无框直铺）
                Column(Modifier.fillMaxWidth()) {
                    // ======== 步骤 1：通知使用权 ========
                    WizardStepHeader(
                        stepNum = "1",
                        title = if (notifOn) "通知使用权已开启" else "还没开启通知使用权",
                        status = if (notifOn) "已就绪" else "第 1 步 · 必需",
                        done = notifOn,
                        expanded = activeStep == 1,
                        onClick = { activeStep = if (activeStep == 1) null else 1 },
                    )
                    AkExpandableVisibility(activeStep == 1) {
                        Column(Modifier.fillMaxWidth()) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(start = 30.dp, top = AkSpace.xs, bottom = AkSpace.md),
                            ) {
                                Text(
                                    "监听微信、支付宝收付款通知，实时记账。",
                                    color = Ak.TextDim,
                                    style = AkType.meta,
                                )
                                Spacer(Modifier.height(AkSpace.md))

                                // 唯一清晰主按钮
                                if (!notifOn) {
                                    Button(
                                        onClick = onOpenSystemSettings,
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Ak.accent,
                                            contentColor = Ak.onAccent,
                                        ),
                                    ) { Text("去开启通知使用权", style = AkType.control, fontWeight = FontWeight.SemiBold) }
                                } else {
                                    Button(
                                        onClick = { activeStep = 2 },
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Ak.Income,
                                            contentColor = Color.White,
                                        ),
                                    ) { Text("已完成，下一步：无障碍", style = AkType.control, fontWeight = FontWeight.SemiBold); Icon(AppIcons.ChevronRight, null, Modifier.size(18.dp)) }
                                }

                                // Android 13+ 受限设置前置说明（仅未开通知时展示，按 1-2-3 清晰编号）
                                if (romGuide.needsRestrictedSettings && !notifOn) {
                                    Spacer(Modifier.height(AkSpace.md))
                                    Column(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(AkRadius.control))
                                            .background(Ak.PanelHigh)
                                            .padding(AkSpace.md),
                                    ) {
                                        Text(
                                            "前置步骤：放行「受限设置」（开关灰掉时看这里）",
                                            color = Ak.Text,
                                            style = AkType.metaStrong,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Spacer(Modifier.height(AkSpace.sm))
                                        RestrictedSettingsStepsBody(
                                            romGuide = romGuide,
                                            onTryNotification = onOpenSystemSettings,
                                            onTryAccessibility = onOpenAccessibilitySettings,
                                            onOpenAppDetails = onOpenAppDetails,
                                        )
                                    }
                                }

                                Spacer(Modifier.height(AkSpace.md))
                                AkLine()
                                Spacer(Modifier.height(AkSpace.sm))

                                // 次级核对动作：清晰分条，绝不和主按钮抢焦点
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("收不到通知提醒？检查微信/支付宝", color = Ak.TextDim, style = AkType.meta, modifier = Modifier.weight(1f))
                                    Row {
                                        TextButton(
                                            onClick = onOpenWechatNotificationSettings,
                                            contentPadding = PaddingValues(horizontal = AkSpace.sm, vertical = 0.dp),
                                        ) { Text("检查微信通知", color = Ak.accentText, style = AkType.metaStrong) }
                                        TextButton(
                                            onClick = onOpenAlipayNotificationSettings,
                                            contentPadding = PaddingValues(horizontal = AkSpace.sm, vertical = 0.dp),
                                        ) { Text("支付宝", color = Ak.accentText, style = AkType.metaStrong) }
                                    }
                                }

                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    val gInteraction = remember { MutableInteractionSource() }
                                    Text(
                                        if (step1GuideOpen) "收起文字步骤" else "看文字步骤（${romGuide.rom.shortLabel}）",
                                        color = Ak.TextFaint,
                                        style = AkType.meta,
                                        modifier = Modifier
                                            .clickable(interactionSource = gInteraction, indication = null) {
                                                step1GuideOpen = !step1GuideOpen
                                            }
                                            .padding(vertical = AkSpace.xs),
                                    )
                                    AkDisclosure(step1GuideOpen)
                                    if (notifOn) {
                                        TextButton(
                                            onClick = onOpenSystemSettings,
                                            contentPadding = PaddingValues(horizontal = AkSpace.sm, vertical = 0.dp),
                                        ) { Text("查看系统权限", color = Ak.TextDim, style = AkType.metaStrong) }
                                    } else {
                                        TextButton(
                                            onClick = { activeStep = 2 },
                                            contentPadding = PaddingValues(horizontal = AkSpace.sm, vertical = 0.dp),
                                        ) { Text("下一步", color = Ak.TextDim, style = AkType.metaStrong); Icon(AppIcons.ChevronRight, null, Modifier.size(16.dp)) }
                                    }
                                }
                                AkExpandableVisibility(step1GuideOpen) {
                                    Column(Modifier.fillMaxWidth()) {
                                        Spacer(Modifier.height(AkSpace.xs))
                                        romGuide.notificationSteps.forEachIndexed { idx, line ->
                                            Step("${idx + 1}", line)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    AkLine()

                    // ======== 步骤 2：支付页无障碍读取 ========
                    WizardStepHeader(
                        stepNum = "2",
                        title = when {
                            a11yOn -> "支付页无障碍运行中"
                            state.accessibilityEnabledInSystem -> "无障碍已勾选，待重连"
                            else -> "支付页无障碍读取"
                        },
                        status = if (a11yOn) "已就绪" else "第 2 步 · 推荐",
                        done = a11yOn,
                        expanded = activeStep == 2,
                        trailingContent = if (a11yOn && activeStep != 2) {
                            {
                                Switch(
                                    checked = state.accessibilityCaptureEnabled,
                                    onCheckedChange = onToggleAccessibilityCapture,
                                )
                            }
                        } else null,
                        onClick = { activeStep = if (activeStep == 2) null else 2 },
                    )
                    AkExpandableVisibility(activeStep == 2) {
                        Column(Modifier.fillMaxWidth()) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(start = 30.dp, top = AkSpace.xs, bottom = AkSpace.md),
                            ) {
                                Text(
                                    "静默补全真实店名、红包金额与付款卡，不弹悬浮窗。",
                                    color = Ak.TextDim,
                                    style = AkType.meta,
                                )
                                Spacer(Modifier.height(AkSpace.xs))
                                Text(
                                    "开启路径：${romGuide.accessibilityPath}",
                                    color = Ak.TextFaint,
                                    style = AkType.meta,
                                )
                                Spacer(Modifier.height(AkSpace.md))

                                // 唯一清晰主按钮
                                if (!a11yOn) {
                                    Button(
                                        onClick = onOpenAccessibilitySettings,
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Ak.accent,
                                            contentColor = Ak.onAccent,
                                        ),
                                    ) { Text("去开启无障碍", style = AkType.control, fontWeight = FontWeight.SemiBold) }
                                } else {
                                    Button(
                                        onClick = { activeStep = 3 },
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Ak.Income,
                                            contentColor = Color.White,
                                        ),
                                    ) { Text("已完成，下一步：后台保活", style = AkType.control, fontWeight = FontWeight.SemiBold); Icon(AppIcons.ChevronRight, null, Modifier.size(18.dp)) }
                                }

                                if (state.accessibilityEnabledInSystem || a11yOn) {
                                    Spacer(Modifier.height(AkSpace.sm))
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text("启用支付页静默读取", color = Ak.Text, style = AkType.metaStrong)
                                        Switch(
                                            checked = state.accessibilityCaptureEnabled,
                                            onCheckedChange = onToggleAccessibilityCapture,
                                        )
                                    }
                                }

                                Spacer(Modifier.height(AkSpace.sm))
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TextButton(
                                        onClick = { activeStep = 1 },
                                        contentPadding = PaddingValues(horizontal = AkSpace.sm, vertical = 0.dp),
                                    ) { Text("‹ 上一步", color = Ak.TextDim, style = AkType.metaStrong) }
                                    Row {
                                        if (romGuide.needsRestrictedSettings && !a11yOn) {
                                            TextButton(
                                                onClick = onOpenAppDetails,
                                                contentPadding = PaddingValues(horizontal = AkSpace.sm, vertical = 0.dp),
                                            ) { Text("受限设置", color = Ak.accentText, style = AkType.metaStrong) }
                                        } else if (a11yOn) {
                                            TextButton(
                                                onClick = onOpenAccessibilitySettings,
                                                contentPadding = PaddingValues(horizontal = AkSpace.sm, vertical = 0.dp),
                                            ) { Text("查看系统设置", color = Ak.TextDim, style = AkType.metaStrong) }
                                        }
                                        TextButton(
                                            onClick = { activeStep = 3 },
                                            contentPadding = PaddingValues(horizontal = AkSpace.sm, vertical = 0.dp),
                                        ) { Text("跳过此步", color = Ak.TextDim, style = AkType.metaStrong); Icon(AppIcons.ChevronRight, null, Modifier.size(16.dp)) }
                                    }
                                }
                            }
                        }
                    }

                    AkLine()

                    // ======== 步骤 3：后台保活防漏记 ========
                    WizardStepHeader(
                        stepNum = "3",
                        title = "后台保活防漏记",
                        status = if (batteryOn) "已豁免" else "第 3 步 · 建议",
                        done = batteryOn,
                        expanded = activeStep == 3,
                        onClick = { activeStep = if (activeStep == 3) null else 3 },
                    )
                    AkExpandableVisibility(activeStep == 3) {
                        Column(Modifier.fillMaxWidth()) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(start = 30.dp, top = AkSpace.xs, bottom = AkSpace.md),
                            ) {
                                Text(
                                    "防止切回桌面后被系统省电清理导致漏记，按顺序点下面两项即可：",
                                    color = Ak.TextDim,
                                    style = AkType.meta,
                                )
                                Spacer(Modifier.height(AkSpace.md))

                                // 子步骤 3.1：单行明确动作
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(AkRadius.control))
                                        .background(Ak.PanelHigh)
                                        .padding(horizontal = AkSpace.md, vertical = AkSpace.sm),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text("① 电池优化设为无限制", color = Ak.Text, style = AkType.control)
                                        Text(
                                            if (batteryOn) "已豁免，无需重复设置" else "推荐先点这一项",
                                            color = if (batteryOn) Ak.Income else Ak.TextFaint,
                                            style = AkType.meta,
                                        )
                                    }
                                    if (!batteryOn) {
                                        Button(
                                            onClick = onOpenBatterySettings,
                                            contentPadding = PaddingValues(horizontal = AkSpace.md, vertical = AkSpace.xs),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = Ak.accent,
                                                contentColor = Ak.onAccent,
                                            ),
                                        ) { Text("去设置", style = AkType.metaStrong) }
                                    } else {
                                        TextButton(
                                            onClick = onOpenBatterySettings,
                                            contentPadding = PaddingValues(horizontal = AkSpace.sm, vertical = AkSpace.xs),
                                        ) { Text("已豁免 ✓", color = Ak.Income, style = AkType.metaStrong) }
                                    }
                                }

                                if (romGuide.supportsAutostartShortcut) {
                                    Spacer(Modifier.height(AkSpace.sm))
                                    // 子步骤 3.2：单行明确动作
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(AkRadius.control))
                                            .background(Ak.PanelHigh)
                                            .padding(horizontal = AkSpace.md, vertical = AkSpace.sm),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text("② 允许后台自启动", color = Ak.Text, style = AkType.control)
                                            Text(
                                                "${romGuide.rom.shortLabel} 手机重启后自动恢复记账",
                                                color = Ak.TextFaint,
                                                style = AkType.meta,
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = { onOpenAutostartSettings(selectedRom) },
                                            contentPadding = PaddingValues(horizontal = AkSpace.md, vertical = AkSpace.xs),
                                        ) { Text("去开自启动", style = AkType.metaStrong) }
                                    }
                                }

                                Spacer(Modifier.height(AkSpace.sm))
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TextButton(
                                        onClick = { activeStep = 2 },
                                        contentPadding = PaddingValues(horizontal = AkSpace.sm, vertical = 0.dp),
                                    ) { Text("‹ 上一步", color = Ak.TextDim, style = AkType.metaStrong) }
                                    TextButton(
                                        onClick = { activeStep = null },
                                        contentPadding = PaddingValues(horizontal = AkSpace.sm, vertical = 0.dp),
                                    ) { Text("完成引导 ✓", color = Ak.accentText, style = AkType.metaStrong, fontWeight = FontWeight.SemiBold) }
                                }
                            }
                        }
                    }
                }

                AkLine()

                // ------------------------------------------------ 进阶与排查（默认全折叠，无框直铺）
                Column(Modifier.fillMaxWidth()) {
                    val pInteraction = remember { MutableInteractionSource() }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(interactionSource = pInteraction, indication = null) {
                                passwordlessOpen = !passwordlessOpen
                            }
                            .padding(vertical = AkSpace.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "免密支付商户补全（三层离线增强）",
                            color = Ak.Text,
                            style = AkType.control,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            if (state.usageStatsGranted) "已就绪" else "可选",
                            color = if (state.usageStatsGranted) Ak.Income else Ak.TextFaint,
                            style = AkType.meta,
                        )
                        Spacer(Modifier.width(AkSpace.sm))
                        AkDisclosure(passwordlessOpen)
                    }
                    AkExpandableVisibility(passwordlessOpen) {
                        Column(Modifier.fillMaxWidth()) {
                            Spacer(Modifier.height(AkSpace.xs))
                            Text(
                                "免密扣款没有收银台时，通过银行/订单通知、小程序标题及可选的前台应用识别自动补全商户名。",
                                color = Ak.TextDim,
                                style = AkType.meta,
                            )
                            Spacer(Modifier.height(AkSpace.sm))
                            Row(
                                Modifier.fillMaxWidth(),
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
                            Spacer(Modifier.height(AkSpace.sm))
                        }
                    }

                    AkLine()

                    val tInteraction = remember { MutableInteractionSource() }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(interactionSource = tInteraction, indication = null) {
                                toolsOpen = !toolsOpen
                            }
                            .padding(vertical = AkSpace.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "功能自检、白名单与排查工具",
                            color = Ak.Text,
                            style = AkType.control,
                            modifier = Modifier.weight(1f),
                        )
                        AkDisclosure(toolsOpen)
                    }
                    AkExpandableVisibility(toolsOpen) {
                        Column(Modifier.fillMaxWidth()) {
                            Spacer(Modifier.height(AkSpace.sm))
                            Text("功能自检", color = Ak.Text, style = AkType.control, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(AkSpace.sm))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                                verticalArrangement = Arrangement.spacedBy(AkSpace.sm),
                            ) {
                                OutlinedButton(onClick = {
                                    showSelfCheck = true
                                    onSelfCheck(
                                        AccountType.WECHAT,
                                        "微信支付",
                                        "微信支付凭证：已支付¥3.50 向「自检商户」付款",
                                    )
                                }) { Text("模拟微信支出", style = AkType.metaStrong) }
                                OutlinedButton(onClick = {
                                    showSelfCheck = true
                                    onSelfCheck(AccountType.ALIPAY, "支付宝", "支付宝：收款到账 ¥20.00")
                                }) { Text("模拟支付宝收入", style = AkType.metaStrong) }
                                OutlinedButton(onClick = {
                                    showSelfCheck = true
                                    onSelfCheck(AccountType.WECHAT, "张三", "我转你 50 元，明天还你")
                                }) { Text("模拟聊天忽略", style = AkType.metaStrong) }
                                OutlinedButton(onClick = onSelfCheckAccessibility) {
                                    Text("模拟支付页入账", style = AkType.metaStrong)
                                }
                                OutlinedButton(onClick = onRebuildPairs) {
                                    Text("重新扫描内部转账", style = AkType.metaStrong)
                                }
                            }
                            AkExpandableVisibility(showSelfCheck) {
                                Column(Modifier.fillMaxWidth()) {
                                    Spacer(Modifier.height(AkSpace.xs))
                                    Text("测试结果见本页顶部提示。", color = Ak.TextDim, style = AkType.meta)
                                }
                            }

                            Spacer(Modifier.height(AkSpace.md))
                            AkLine()
                            Spacer(Modifier.height(AkSpace.md))

                            Text("支付通知的来源白名单", color = Ak.Text, style = AkType.control, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(AkSpace.xs))
                            Text(
                                "仅识别白名单或明确收付款通知，自动过滤普通聊天。",
                                color = Ak.TextDim,
                                style = AkType.meta,
                            )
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

                            Spacer(Modifier.height(AkSpace.md))
                            AkLine()
                            Spacer(Modifier.height(AkSpace.md))

                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("通知诊断", color = Ak.Text, style = AkType.control)
                                    Text("记录收到的通知与判定结果", color = Ak.TextDim, style = AkType.meta)
                                }
                                Switch(checked = state.notifDiagnostics, onCheckedChange = onToggleDiagnostics)
                            }

                            if (state.notifLog.isNotEmpty()) {
                                Spacer(Modifier.height(AkSpace.sm))
                                state.notifLog.take(10).forEach { entry ->
                                    Column(Modifier.fillMaxWidth().padding(vertical = AkSpace.sm)) {
                                        Text(
                                            entry.appName + " · " + entry.verdict,
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                        Text("标题：" + entry.title.ifBlank { "（无）" }, style = MaterialTheme.typography.bodySmall)
                                        Text("正文：" + entry.text.take(50), style = MaterialTheme.typography.bodySmall)
                                        Text(entry.reason, style = MaterialTheme.typography.bodySmall, color = Ak.TextDim)
                                        if (entry.verdict == "已忽略" && entry.title.isNotBlank() &&
                                            entry.title !in state.notifSenders
                                        ) {
                                            TextButton(onClick = { onAddSender(entry.title) }) {
                                                Text("把「${entry.title.take(12)}」加入白名单")
                                            }
                                        }
                                    }
                                    AkLine()
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(AkSpace.sm)) {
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
                            }

                            Spacer(Modifier.height(AkSpace.sm))
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("无障碍页面诊断", color = Ak.Text, style = AkType.control)
                                    Text("仅记录微信/支付宝支付页识别结果", color = Ak.TextDim, style = AkType.meta)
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
                                        Text(
                                            "${entry.appName} · ${entry.title} · ${entry.verdict}",
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                        Text(entry.text.take(100), style = MaterialTheme.typography.bodySmall)
                                        Text(entry.reason, style = MaterialTheme.typography.bodySmall, color = Ak.TextDim)
                                    }
                                    AkLine()
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(AkSpace.sm)) {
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
                            Spacer(Modifier.height(AkSpace.xs))
                        }
                    }
                }

                Text(
                    "纯本地离线解析，不读聊天与密码框、不弹悬浮窗、不联网上传；渠道开关与余额请到「绑定中心」。",
                    color = Ak.TextFaint,
                    style = AkType.meta,
                    modifier = Modifier.padding(horizontal = AkSpace.sm, vertical = AkSpace.xs),
                )
                Spacer(Modifier.height(AkSpace.lg))
            }
        }
    }
}

@Composable
private fun WizardStepHeader(
    stepNum: String,
    title: String,
    status: String,
    done: Boolean,
    expanded: Boolean,
    trailingContent: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(vertical = AkSpace.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(
                    when {
                        done -> Ak.Income
                        expanded -> Ak.accent
                        else -> Ak.PanelHigh
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (done) Icon(AppIcons.Check, "已完成", Modifier.size(16.dp), tint = Color.White.readableOn(Ak.Income))
            else Text(
                stepNum,
                color = if (expanded) Ak.onAccent else Ak.TextDim,
                style = AkType.metaStrong,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.width(AkSpace.sm))
        Text(
            title,
            color = if (done && !expanded) Ak.TextDim else Ak.Text,
            style = AkType.bodyStrong,
            fontWeight = if (expanded) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        if (trailingContent != null) {
            trailingContent()
            Spacer(Modifier.width(AkSpace.sm))
        } else {
            Text(
                status,
                color = when {
                    done -> Ak.Income
                    expanded -> Ak.accent
                    else -> Ak.TextFaint
                },
                style = AkType.meta,
                fontWeight = if (expanded || done) FontWeight.SemiBold else FontWeight.Normal,
            )
            Spacer(Modifier.width(AkSpace.sm))
        }
        AkDisclosure(expanded)
    }
}

@Composable
private fun Step(index: String, text: String) {
    Row(Modifier.padding(vertical = 2.dp)) {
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
