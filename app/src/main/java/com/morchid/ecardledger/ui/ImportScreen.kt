package com.morchid.ecardledger.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/**
 * 官方账单导入页（微信 / 支付宝 CSV、XLSX 与加密 ZIP）。
 */
data class ImportActions(
    val onBack: () -> Unit = {},
    val onOpenWeChat: () -> Unit = {},
    val onOpenAlipay: () -> Unit = {},
    val onPickedFile: (android.net.Uri) -> Unit = {},
    val onSubmitPassword: (password: String) -> Unit = {},
    val onDismissNotice: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportScreen(
    state: UiState,
    actions: ImportActions = ImportActions(),
) {
    var password by remember { mutableStateOf("") }
    /** 0 = 微信导出教程，1 = 支付宝导出教程 */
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
                .padding(16.dp),
        ) {
            Text(
                "自动记账负责实时入账，定期导入官方账单可以补全历史记录、红包和转账明细，已记过的账目会自动合并去重。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(14.dp))

            // ------------------------------------------------ 分平台导出步骤
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = guideTab == 0,
                            onClick = { guideTab = 0 },
                            label = { Text("微信导出步骤") },
                        )
                        FilterChip(
                            selected = guideTab == 1,
                            onClick = { guideTab = 1 },
                            label = { Text("支付宝导出步骤") },
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    if (guideTab == 0) {
                        Step("1", "点下方「打开微信」，进入：我 → 服务 → 钱包 → 账单。")
                        Step("2", "点右上角「常见问题」→「下载账单」→ 选「用于个人对账」。")
                        Step("3", "选好时间范围并填写邮箱，微信会发送加密 zip 到邮箱，并单独推送解压密码。")
                        Step("4", "在邮箱里打开附件，选「用我的账本打开」，或下载后回来点下方选文件导入。")
                    } else {
                        Step("1", "点下方「打开支付宝」，进入：我的 → 账单。")
                        Step("2", "点右上角「⋯」→「开具交易流水证明」→ 选「用于个人对账」。")
                        Step("3", "选好时间范围并填写邮箱，收到邮件后下载或直接用「我的账本」打开压缩包。")
                        Step("4", "如提示输入密码，填入支付宝发送的解压密码即可自动解析。")
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // ------------------------------------------------ 快捷打开微信 / 支付宝
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = actions.onOpenWeChat) { Text("打开微信") }
                OutlinedButton(onClick = actions.onOpenAlipay) { Text("打开支付宝") }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "提示：收到邮箱里的加密 zip 后，无需手动解压，直接用「我的账本」打开或从下方选择即可。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(16.dp))

            // ------------------------------------------------ 选文件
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
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (state.importRunning) "正在解析…" else "选择账单文件（CSV / XLSX / ZIP）")
            }

            if (state.importFileName.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "上次选择：" + state.importFileName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 加密 zip：就地输密码
            if (state.importNeedPassword) {
                Spacer(Modifier.height(12.dp))
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    ),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text("请输入账单解压密码", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "微信解压密码通常在「微信支付」消息里，支付宝在账单导出通知里。",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(8.dp))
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
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = { actions.onSubmitPassword(password) },
                            enabled = password.isNotBlank() && !state.importRunning,
                        ) { Text("解密并导入") }
                    }
                }
            }

            // ------------------------------------------------ 结果
            state.importMessage?.let { text ->
                Spacer(Modifier.height(12.dp))
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                    ),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(text, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(6.dp))
                        TextButton(onClick = actions.onDismissNotice) { Text("知道了") }
                    }
                }
            }

            state.importError?.let { text ->
                Spacer(Modifier.height(12.dp))
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                    ),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(text, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(6.dp))
                        TextButton(onClick = actions.onDismissNotice) { Text("知道了") }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
    }
}

@Composable
private fun Step(index: String, text: String) {
    Row(Modifier.padding(vertical = 2.dp)) {
        Text(
            "$index.",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(end = 8.dp),
        )
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
