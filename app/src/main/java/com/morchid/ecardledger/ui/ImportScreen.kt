package com.morchid.ecardledger.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType

/**
 * 官方账单导入页（微信 / 支付宝 CSV、XLSX 与加密 ZIP）。
 * 行动优先：顶部直接给出选文件与快捷跳转微信/支付宝按钮，导出步骤作为参考收于下方。
 */
data class ImportActions(
    val onBack: () -> Unit = {},
    val onOpenWeChat: () -> Unit = {},
    val onOpenAlipay: () -> Unit = {},
    val onPickedFile: (android.net.Uri) -> Unit = {},
    val onSubmitPassword: (password: String) -> Unit = {},
    val onDismissNotice: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ImportScreen(
    state: UiState,
    actions: ImportActions = ImportActions(),
) {
    var password by remember { mutableStateOf("") }
    /** 0 = 微信导出步骤，1 = 支付宝导出步骤 */
    var guideTab by remember { mutableIntStateOf(0) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) actions.onPickedFile(uri)
    }

    AkBackground(Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                AkTopBar(
                    title = "导入官方账单",
                    latin = "BILL IMPORT",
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
                // ------------------------------------------------ 1. 直接操作按钮（选文件 + 打开微信/支付宝）
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                    verticalArrangement = Arrangement.spacedBy(AkSpace.sm),
                ) {
                    Button(
                        onClick = {
                            picker.launch(
                                arrayOf(
                                    "text/csv",
                                    "text/comma-separated-values",
                                    "text/plain",
                                    "application/zip",
                                    "application/x-zip-compressed",
                                    "application/vnd.ms-excel",
                                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                    "application/octet-stream",
                                    "*/*",
                                ),
                            )
                        },
                        enabled = !state.importRunning,
                    ) {
                        Text(if (state.importRunning) "正在解析…" else "选择账单文件（CSV / XLSX / ZIP）")
                    }
                    OutlinedButton(onClick = actions.onOpenWeChat) { Text("打开微信") }
                    OutlinedButton(onClick = actions.onOpenAlipay) { Text("打开支付宝") }
                }

                if (state.importFileName.isNotBlank()) {
                    Spacer(Modifier.height(AkSpace.sm))
                    Text(
                        "已选择：${state.importFileName}",
                        style = AkType.meta,
                        color = Ak.TextDim,
                    )
                }

                // 加密 zip：就地输密码
                if (state.importNeedPassword) {
                    Spacer(Modifier.height(AkSpace.lg))
                    AkFocusBlock(Modifier.fillMaxWidth(), tone = Ak.accent) {
                        Text("输入账单解压密码", style = AkType.bodyStrong)
                        Spacer(Modifier.height(AkSpace.sm))
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("解压密码") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Text,
                                imeAction = ImeAction.Done,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(AkSpace.sm))
                        Button(
                            onClick = { actions.onSubmitPassword(password) },
                            enabled = password.isNotBlank() && !state.importRunning,
                        ) { Text("解密并导入") }
                    }
                }

                // 结果提示
                state.importMessage?.let { text ->
                    Spacer(Modifier.height(AkSpace.lg))
                    AkFocusBlock(Modifier.fillMaxWidth(), tone = Ak.Income) {
                        Text(text, style = AkType.meta)
                        Spacer(Modifier.height(AkSpace.xs))
                        TextButton(onClick = actions.onDismissNotice) { Text("知道了", style = AkType.metaStrong) }
                    }
                }

                state.importError?.let { text ->
                    Spacer(Modifier.height(AkSpace.lg))
                    AkFocusBlock(Modifier.fillMaxWidth(), tone = Ak.Expense) {
                        Text(text, style = AkType.meta)
                        Spacer(Modifier.height(AkSpace.xs))
                        TextButton(onClick = actions.onDismissNotice) { Text("知道了", style = AkType.metaStrong) }
                    }
                }

                Spacer(Modifier.height(AkSpace.xxl))

                // ------------------------------------------------ 2. 分平台导出步骤
                Text("导出步骤", color = Ak.Text, style = AkType.sectionTitle)
                Spacer(Modifier.height(AkSpace.sm))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                ) {
                    FilterChip(
                        selected = guideTab == 0,
                        onClick = { guideTab = 0 },
                        label = { Text("微信", style = AkType.metaStrong) },
                    )
                    FilterChip(
                        selected = guideTab == 1,
                        onClick = { guideTab = 1 },
                        label = { Text("支付宝", style = AkType.metaStrong) },
                    )
                }
                Spacer(Modifier.height(AkSpace.sm))
                if (guideTab == 0) {
                    Step("1", "打开微信：我 → 服务 → 钱包 → 账单。")
                    Step("2", "右上角「常见问题」→「下载账单」→「用于个人对账」。")
                    Step("3", "填邮箱收取加密 ZIP 与解压密码，直接选文件或用「我的账本」打开。")
                } else {
                    Step("1", "打开支付宝：我的 → 账单。")
                    Step("2", "右上角「⋯」→「开具交易流水证明」→「用于个人对账」。")
                    Step("3", "填邮箱收取加密 ZIP，直接选文件或用「我的账本」打开并填解压密码。")
                }

                Spacer(Modifier.height(AkSpace.xl))
            }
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
        Text(text, color = Ak.TextDim, style = AkType.body)
    }
}
