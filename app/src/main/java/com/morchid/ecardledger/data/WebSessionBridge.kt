package com.morchid.ecardledger.data

/**
 * WebView 会话 cookie 的交接处。
 *
 * 为什么需要这个：
 * - WebView 的 cookie 存在 `android.webkit.CookieManager` 里
 * - App 自己的 HttpURLConnection 用的是 `java.net.CookieManager`
 * - **两者互不相通**
 *
 * 网页登录之后，查余额只需要 URL 里的 token（所以能成功），
 * 但查流水还要会话 cookie —— 拿不到就报「凭据失效」。
 * 所以 WebView 抓到 token 时顺手把 cookie 字符串放这儿，仓库层再接进自己的 cookie 仓库。
 */
object WebSessionBridge {
    @Volatile
    var cookieHeader: String? = null

    /** WebView 的 User-Agent：App 后续请求要用同一个，否则会话会被 WAF 作废 */
    @Volatile
    var userAgent: String? = null
}
