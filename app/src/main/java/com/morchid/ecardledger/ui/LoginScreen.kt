package com.morchid.ecardledger.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@Composable
fun LoginScreen(
    state: UiState,
    /** 第 4 个参数是验证码：学校要求时由用户填入，否则传 null */
    onLogin: (String, String, Boolean, String?) -> Unit,
    /** 换一张验证码 */
    onRefreshCaptcha: () -> Unit = {},
    /** 立即清零登录/同步冷却 */
    onResetThrottle: () -> Unit = {},
    /** 网页登录成功后回传 token */
    onWebToken: (String) -> Unit = {},
    /** 传非 null 时显示「先跳过」—— 绑定校园卡是可选的，不是进门条件 */
    onSkip: (() -> Unit)? = null,
    /** 从「绑定中心」进来时显示返回按钮（那里不需要「跳过」） */
    onBack: (() -> Unit)? = null,
) {
    var username by remember { mutableStateOf(state.username) }
    var password by remember { mutableStateOf("") }
    var remember by remember { mutableStateOf(true) }
    var captcha by remember { mutableStateOf("") }
    var showWebLogin by remember { mutableStateOf(false) }

    // 验证码图片：学校 2026-10 更新登录页后变成必填
    val captchaBitmap = remember(state.captchaImage) {
        state.captchaImage?.let {
            runCatching {
                BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap()
            }.getOrNull()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        if (onBack != null) {
            TextButton(onClick = onBack) { Text("← 返回") }
            Spacer(Modifier.height(8.dp))
        }
        Text("绑定校园卡", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            "用中南大学统一身份认证登录，自动同步校园卡收支流水。\n" +
                "这一步可以跳过 —— 微信/支付宝的自动记账和手动记账都不依赖它。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))

        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text("学号") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("统一身份认证密码") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))

        // 学校要求验证码时才会出现
        if (captchaBitmap != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    bitmap = captchaBitmap,
                    contentDescription = "验证码",
                    modifier = Modifier
                        .height(44.dp)
                        .background(Color(0xFFF2F2F2)),
                )
                Spacer(Modifier.width(10.dp))
                TextButton(onClick = { captcha = ""; onRefreshCaptcha() }) {
                    Text("换一张")
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = captcha,
                onValueChange = { captcha = it },
                label = { Text("验证码（看左边图，区分大小写）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = remember, onCheckedChange = { remember = it })
            Text("在本机记住密码（Android Keystore 加密保存）")
        }

        Spacer(Modifier.height(20.dp))
        TextButton(
            onClick = { showWebLogin = true },
            enabled = !state.loading,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                "学校要求短信验证？用网页登录 →",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        if (showWebLogin && state.webLoginUrl.isNotBlank()) {
            CampusWebLoginDialog(
                startUrl = state.webLoginUrl,
                // 只有中南大学一所，先写死；接第二所学校时跟着 SchoolProfile 走
                serviceUrl = "https://ecard.csu.edu.cn/berserker-auth/cas/login/wisedu" +
                    "?targetUrl=https://ecard.csu.edu.cn/plat-pc/?name=loginTransit",
                ecardHost = "ecard.csu.edu.cn",
                onToken = { t ->
                    showWebLogin = false
                    onWebToken(t)
                    // 弹窗拿到 token 就直接退回上一页（绑定中心 → 再退就是主界面）。
                    // 不依赖 state.loggedIn 的变化：解除绑定后它一直是 true，
                    // 状态不变，靠它触发的 LaunchedEffect pop 就永远不会执行。
                    onBack?.invoke()
                },
                onDismiss = { showWebLogin = false },
            )
        }

        TextButton(
            onClick = onResetThrottle,
            enabled = !state.loading,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                "登录被冷却锁住了？点这里立即重置",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Button(
            onClick = {
                // 有验证码时才带上去；没有就传 null，让 API 判断学校要不要
                onLogin(username.trim(), password, remember, captcha.trim().ifBlank { null })
            },
            enabled = !state.loading,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (state.loading) {
                CircularProgressIndicator(
                    modifier = Modifier.height(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.height(0.dp))
            } else {
                Text("登录并同步")
            }
        }

        state.error?.let { message ->
            Spacer(Modifier.height(16.dp))
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                ),
            ) {
                Text(
                    message,
                    modifier = Modifier.padding(12.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        if (onSkip != null) {
            Spacer(Modifier.height(12.dp))
            TextButton(onClick = onSkip, enabled = !state.loading) {
                Text("先跳过，稍后再绑定")
            }
        }

        Spacer(Modifier.height(20.dp))
        Text(
            "说明：密码只在你手机上加密保存，不会上传到任何服务器；" +
                "同步时会直接向 ca.csu.edu.cn 与 ecard.csu.edu.cn 发请求。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
