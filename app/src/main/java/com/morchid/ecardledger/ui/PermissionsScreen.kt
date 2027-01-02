package com.morchid.ecardledger.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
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
 * 自动识别当前手机系统，按钮尽量直达目标权限开关，减少在系统设置里翻找。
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
            .fillMaxSize().statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
    ) {
        Spacer(Modifier.height(16.dp))
        Text("开启必要的权限", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            "不想用自动记账就直接跳过，手动记账不需要任何权限。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .background(Ak.Panel, RoundedCornerShape(AkRadius.control))
                .padding(12.dp),
        ) {
            Text(
                "已识别机型：${romGuide.systemBadge}",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "下方按钮已按当前系统做了直达适配，点进去直接打开开关即可。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (romGuide.needsRestrictedSettings &&
                (!state.notificationAccessGranted || !state.accessibilityEnabledInSystem)
            ) {
                var showRestrictedGuide by remember { mutableStateOf(false) }
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        "开关灰掉？需先放行「受限设置」",
                        style = MaterialTheme.typography.labelMedium,
                        color = Ak.accentText,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                    TextButton(onClick = { showRestrictedGuide = !showRestrictedGuide }) {
                        Text(
                            if (showRestrictedGuide) "收起步骤" else "3 步放行教程",
                            color = Ak.accentText,
                            maxLines = 1,
                            softWrap = false,
                        )
                        AkDisclosure(showRestrictedGuide)
                    }
                }
                AkExpandableVisibility(showRestrictedGuide) {
                    Column(Modifier.fillMaxWidth()) {
                        RestrictedSettingsStepsBody(
                            romGuide = romGuide,
                            onTryNotification = actions.onOpenNotificationAccess,
                            onTryAccessibility = actions.onOpenAccessibilitySettings,
                            onOpenAppDetails = actions.onOpenAppDetails,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(20.dp))
        AkLine()

        PermissionItem(
            title = "通知使用权",
            required = true,
            granted = state.notificationAccessGranted,
            why = buildString {
                append("点击后将直接打开「我的账本」通知开关，开启后即可自动记录微信和支付宝收支。")
                if (romGuide.needsRestrictedSettings) {
                    append("\n如果开关呈灰色，先点下方无障碍栏里的「受限设置」放行后再回来打开。")
                }
            },
            onOpen = actions.onOpenNotificationAccess,
        )

        AkLine()

        PermissionItem(
            title = "忽略电池优化",
            required = false,
            granted = state.batteryExempt,
            why = "点击后在弹窗中选择「允许」，防止系统在后台暂停自动记账服务导致漏记。",
            onOpen = actions.onOpenBatterySettings,
            extraButtonLabel = if (romGuide.supportsAutostartShortcut) "去开自启动" else null,
            onExtraClick = if (romGuide.supportsAutostartShortcut) {
                { actions.onOpenAutostartSettings(romGuide.rom) }
            } else {
                null
            },
        )

        AkLine()

        Column(Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "无障碍读取支付页",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state.accessibilityConnected || state.accessibilityEnabledInSystem) {
                        Icon(AppIcons.Check, null, Modifier.size(18.dp), tint = Ak.Income)
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        if (state.accessibilityConnected || state.accessibilityEnabledInSystem) {
                            "已开启"
                        } else {
                            "可选增强"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.accessibilityConnected || state.accessibilityEnabledInSystem) {
                            Ak.accentText
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                buildString {
                    append("静默补全微信、支付宝的真实商户名、付款方式（写入备注）及红包金额，不读取聊天和密码。\n")
                    append("开启路径：${romGuide.accessibilityPath}")
                    if (romGuide.needsRestrictedSettings) {
                        append("\n受限提示：${romGuide.restrictedSettingsPath}")
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
        AkLine()

        Spacer(Modifier.height(24.dp))

        Button(onClick = actions.onDone, modifier = Modifier.fillMaxWidth()) {
            Text(if (state.notificationAccessGranted) "完成，开始记账" else "先跳过")
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "之后随时可以在「我的 → 自动记账设置」里调整权限或查看本机教程。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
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
    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (granted) {
                    Icon(AppIcons.Check, null, Modifier.size(18.dp), tint = Ak.Income)
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    when {
                        granted -> "已开启"
                        required -> "需要开启"
                        else -> "建议开启"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (granted) {
                        Ak.accentText
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            why,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
 * Android 13+「受限设置」前置 3 步放行引导（先干嘛 → 按哪个按钮 → 再干嘛）。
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
        Text(
            "非应用商店安装的 App，系统默认锁住通知与无障碍开关。按下面顺序 10 秒即可解锁：",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        romGuide.restrictedSettingsSteps.forEachIndexed { idx, step ->
            Row(Modifier.padding(vertical = 2.dp)) {
                Text(
                    "${idx + 1}.",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(end = 6.dp),
                )
                Text(step, style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedButton(onClick = onTryNotification) { Text("① 试开通知") }
            OutlinedButton(onClick = onTryAccessibility) { Text("① 试开无障碍") }
            Button(onClick = onOpenAppDetails) { Text("② 打开应用信息（允许受限设置）") }
        }
    }
}
