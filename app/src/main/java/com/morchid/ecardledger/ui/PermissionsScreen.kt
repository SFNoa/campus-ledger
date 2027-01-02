package com.morchid.ecardledger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * 首次运行的权限引导（一次性，可跳过）。
 * 自动识别当前手机系统，按钮直达目标权限开关。
 */
data class PermissionActions(
    val onOpenNotificationAccess: () -> Unit = {},
    val onOpenBatterySettings: () -> Unit = {},
    val onOpenAccessibilitySettings: () -> Unit = {},
    val onOpenAppDetails: () -> Unit = {},
    val onOpenAutostartSettings: (DeviceRom) -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onDone: () -> Unit = {},
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PermissionsScreen(
    state: UiState,
    actions: PermissionActions = PermissionActions(),
    romGuide: RomGuide = remember { DeviceRomGuide.guideFor() },
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) actions.onRefresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = AkLayout.pagePadding, vertical = AkSpace.lg),
    ) {
        Spacer(Modifier.height(AkSpace.md))
        Text("开启必要的权限", color = Ak.Text, style = AkType.sectionTitle)
        Spacer(Modifier.height(AkSpace.xs))
        Text(
            "不想用自动记账就直接跳过，手动记账不需要任何权限。",
            style = AkType.body,
            color = Ak.TextDim,
        )
        Spacer(Modifier.height(AkSpace.sm))
        var showRestrictedGuide by remember { mutableStateOf(false) }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                romGuide.systemBadge,
                style = AkType.meta,
                color = Ak.TextFaint,
            )
            if (romGuide.needsRestrictedSettings &&
                (!state.notificationAccessGranted || !state.accessibilityEnabledInSystem)
            ) {
                TextButton(
                    onClick = { showRestrictedGuide = !showRestrictedGuide },
                    contentPadding = PaddingValues(horizontal = AkSpace.xs, vertical = 0.dp),
                ) {
                    Text(
                        if (showRestrictedGuide) "收起受限设置" else "开关灰掉？受限设置",
                        color = Ak.accentText,
                        style = AkType.metaStrong,
                        maxLines = 1,
                        softWrap = false,
                    )
                    AkDisclosure(showRestrictedGuide)
                }
            }
        }
        if (romGuide.needsRestrictedSettings &&
            (!state.notificationAccessGranted || !state.accessibilityEnabledInSystem)
        ) {
            AkExpandableVisibility(showRestrictedGuide) {
                Column(Modifier.fillMaxWidth().padding(top = AkSpace.sm)) {
                    RestrictedSettingsStepsBody(
                        romGuide = romGuide,
                        onTryNotification = actions.onOpenNotificationAccess,
                        onTryAccessibility = actions.onOpenAccessibilitySettings,
                        onOpenAppDetails = actions.onOpenAppDetails,
                    )
                }
            }
        }

        Spacer(Modifier.height(AkSpace.xxl))

        PermissionItem(
            title = "通知使用权",
            required = true,
            granted = state.notificationAccessGranted,
            why = "自动读取微信、支付宝收付款通知。",
            onOpen = actions.onOpenNotificationAccess,
        )

        Spacer(Modifier.height(AkSpace.xl))

        PermissionItem(
            title = "忽略电池优化",
            required = false,
            granted = state.batteryExempt,
            why = "防止后台被系统省电清理导致漏记。",
            onOpen = actions.onOpenBatterySettings,
            extraButtonLabel = if (romGuide.supportsAutostartShortcut) "去开自启动" else null,
            onExtraClick = if (romGuide.supportsAutostartShortcut) {
                { actions.onOpenAutostartSettings(romGuide.rom) }
            } else {
                null
            },
        )

        Spacer(Modifier.height(AkSpace.xl))

        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "无障碍读取支付页",
                    color = Ak.Text,
                    style = AkType.bodyStrong,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state.accessibilityConnected || state.accessibilityEnabledInSystem) {
                        Icon(AppIcons.Check, null, Modifier.size(18.dp), tint = Ak.Income)
                        Spacer(Modifier.width(AkSpace.xs))
                    }
                    Text(
                        if (state.accessibilityConnected || state.accessibilityEnabledInSystem) {
                            "已开启"
                        } else {
                            "可选增强"
                        },
                        style = AkType.meta,
                        color = if (state.accessibilityConnected || state.accessibilityEnabledInSystem) {
                            Ak.Income
                        } else {
                            Ak.TextDim
                        },
                    )
                }
            }
            Spacer(Modifier.height(AkSpace.xs))
            Text(
                romGuide.accessibilityPath,
                style = AkType.meta,
                color = Ak.TextDim,
            )
            Spacer(Modifier.height(AkSpace.sm))
            Row(horizontalArrangement = Arrangement.spacedBy(AkSpace.sm)) {
                Button(onClick = actions.onOpenAccessibilitySettings) {
                    Text(
                        if (state.accessibilityEnabledInSystem) "查看无障碍" else "去开启无障碍",
                    )
                }
                TextButton(onClick = actions.onOpenAppDetails) {
                    Text("受限设置")
                }
            }
        }

        Spacer(Modifier.height(AkSpace.xxl))

        Button(onClick = actions.onDone, modifier = Modifier.fillMaxWidth()) {
            Text(if (state.notificationAccessGranted) "完成，开始记账" else "先跳过")
        }
        Spacer(Modifier.height(AkSpace.xl))
    }
}

@Composable
private fun PermissionItem(
    title: String,
    required: Boolean,
    granted: Boolean,
    why: String,
    onOpen: () -> Unit,
    extraButtonLabel: String? = null,
    onExtraClick: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, color = Ak.Text, style = AkType.bodyStrong, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (granted) {
                    Icon(AppIcons.Check, null, Modifier.size(18.dp), tint = Ak.Income)
                    Spacer(Modifier.width(AkSpace.xs))
                }
                Text(
                    when {
                        granted -> "已开启"
                        required -> "需要开启"
                        else -> "建议开启"
                    },
                    style = AkType.meta,
                    color = if (granted) Ak.Income else Ak.TextDim,
                )
            }
        }
        Spacer(Modifier.height(AkSpace.xs))
        Text(
            why,
            style = AkType.meta,
            color = Ak.TextDim,
        )
        Spacer(Modifier.height(AkSpace.sm))
        Row(horizontalArrangement = Arrangement.spacedBy(AkSpace.sm)) {
            if (!granted) {
                Button(onClick = onOpen) { Text("去开启") }
            } else {
                TextButton(onClick = onOpen) { Text("查看 / 修改") }
            }
            if (extraButtonLabel != null && onExtraClick != null) {
                OutlinedButton(onClick = onExtraClick) { Text(extraButtonLabel) }
            }
        }
    }
}

/**
 * Android 13+「受限设置」前置 3 步放行引导。
 * 在权限引导页和自动记账设置页共用，保持指引一致。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RestrictedSettingsStepsBody(
    romGuide: RomGuide,
    onTryNotification: () -> Unit,
    onTryAccessibility: () -> Unit,
    onOpenAppDetails: () -> Unit,
) {
    Column {
        romGuide.restrictedSettingsSteps.forEachIndexed { idx, step ->
            Row(Modifier.padding(vertical = AkSpace.xs)) {
                Text(
                    "${idx + 1}.",
                    color = Ak.accentText,
                    style = AkType.metaStrong,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(end = AkSpace.sm),
                )
                Text(step, color = Ak.TextDim, style = AkType.meta)
            }
        }
        Spacer(Modifier.height(AkSpace.sm))
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
            verticalArrangement = Arrangement.spacedBy(AkSpace.sm),
        ) {
            OutlinedButton(onClick = onTryNotification) { Text("① 试开通知") }
            OutlinedButton(onClick = onTryAccessibility) { Text("① 试开无障碍") }
            Button(onClick = onOpenAppDetails) { Text("② 打开应用信息（允许受限设置）") }
        }
    }
}
