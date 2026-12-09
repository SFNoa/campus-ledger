package com.morchid.ecardledger.ui

import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.morchid.ecardledger.data.EcardApi
import com.morchid.ecardledger.data.WebSessionBridge
import java.net.URL

/**
 * 用学校自己的登录页登录（内嵌 WebView）。
 *
 * 为什么这么做：学校 2026-10 把登录改成了「密码 + 图形码 + 短信多因子」。
 * 逆着接口做既脆弱（学校一改就废）又过不了人机验证（图形码、短信都得有人在场）。
 * 让学校的页面自己完成整套验证，App 只在登录成功后从 URL 里接走 token
 * （`synjones-auth=<token>`，和正常登录拿到的是同一个东西）。
 *
 * 好处：学校以后再改验证方式（扫码、人脸、换验证码），这里一行都不用动。
 *
 * 注意 Cookie 是全局共享的（CookieManager 单例），所以网页登录建立的会话
 * App 自己的 HTTP 请求直接能用，不需要额外搬运。
 */
@Composable
fun CampusWebLoginDialog(
    startUrl: String,
    /** 登录完成后主动跳到这里：CAS 会话已建立，会直接放行并带 token 回来 */
    serviceUrl: String,
    ecardHost: String,
    onToken: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    // 记住 WebView 实例，用户点"继续"时再让它跳；弹窗关闭时销毁释放资源
    val webRef = androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<android.webkit.WebView?>(null)
    }
    DisposableEffect(Unit) {
        onDispose {
            webRef.value?.apply {
                stopLoading()
                destroy()
            }
            webRef.value = null
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("网页登录校园卡") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    "在学校页面里完成登录。登进去之后点下面的「我登录好了」。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                AndroidView(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(400.dp),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    val u = url ?: return
                                    // 校验域名归属，避免未知跳转页伪造 synjones-auth 参数
                                    if (ecardHost.isNotBlank()) {
                                        val host = runCatching { URL(u).host }.getOrNull().orEmpty()
                                        val allowed = host.equals(ecardHost, ignoreCase = true) ||
                                            host.endsWith(".$ecardHost", ignoreCase = true)
                                        if (!allowed) return
                                    }
                                    val token = EcardApi.extractToken(u) ?: return
                                    // 顺手交出会话 cookie：WebView 与 App 的 HTTP 层
                                    // 用的不是同一个 cookie 仓库，查流水缺它会报「凭据失效」
                                    WebSessionBridge.cookieHeader =
                                        CookieManager.getInstance().getCookie(u)
                                    // UA 也要对齐：会话是手机 UA 建的，App 用桌面 UA 会被当成异常客户端
                                    WebSessionBridge.userAgent = view?.settings?.userAgentString
                                    onToken(token)
                                }
                            }
                            webRef.value = this
                            loadUrl(startUrl)
                        }
                    },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { webRef.value?.loadUrl(serviceUrl) }) {
                Text("我登录好了，继续 →")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
