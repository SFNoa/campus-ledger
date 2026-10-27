package com.morchid.ecardledger.data

import com.morchid.ecardledger.data.school.SchoolProfile
import com.morchid.ecardledger.data.school.SchoolRegistry
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

class AuthException(message: String) : Exception(message)

/**
 * 学校要求输入验证码。
 *
 * 2026-10-12 学校更新了统一身份认证的登录页（主题 gorgeousCsu20260806），
 * 把验证码改成了**必填**：`checkNeedCaptcha` 对任何用户名都返回 `isNeed:true`，
 * 不带 captcha 字段提交一律判失败。所以登录必须拆成两步：
 * 先拿到图片给用户看，再由用户填进来重试。
 */
class CaptchaRequiredException(message: String, val image: ByteArray?) : Exception(message)

data class CardInfo(
    val cardName: String,
    val balanceCents: Long,
    val sno: String,
    val ownerName: String,
    val frozen: Boolean,
    val lost: Boolean,
)

data class TurnoverRecord(
    /** 服务端唯一流水号，用于去重 */
    val orderId: String,
    /** 本地时间文本，如 2026-09-28 12:02:13 */
    val timeText: String,
    /** 金额，单位：分（tranamt 永远是正数，方向看 isIncome） */
    val amountCents: Long,
    val isIncome: Boolean,
    /** 消费 / 充值 … */
    val kind: String,
    val merchant: String,
    val payName: String,
    /** 交易后余额，单位：分 */
    val balanceCents: Long,
    val toAccount: String,
    val raw: String,
)

data class TurnoverPage(val total: Int, val records: List<TurnoverRecord>)

/**
 * 中南大学校园卡接口。
 *
 * 全部结论都是在真机上跑通验证过的（见 tools/ecard-v2.mjs + tools/analyze 输出）：
 *  - CAS 登录走 id=pwdFromId 表单，cllt 必须是 userNameLogin
 *    （踩过的坑：用正则抓文档里第一个 name=cllt 会拿到 fido 表单的 fidoLogin，导致 401 认证失败）
 *  - POST 的 URL 必须带上 service 参数，否则服务端 500
 *  - 登录成功后从最后一跳 URL 的 synjones-auth 参数取 JWT，之后用 bearer 方式带在 header 上
 *  - 流水接口是 /berserker-search/search/personal/turnover，日期格式 YYYY-MM-DD
 *  - tranamt/cardBalance 单位是分；typeId=1 消费(支出)、typeId=2 充值(收入)
 */
object EcardApi {

    // 所有地址与路径都来自 SchoolProfile（见 data/school/SchoolProfile.kt）。
    // 换一所同样用「新中新一卡通 + 金智统一身份认证」的学校，只需要换一份配置。

    internal fun loginUrl(profile: SchoolProfile): String = profile.casLoginUrl

    // ------------------------------------------------------------ 表单解析

    // 以下三项设为 internal 是为了让单元测试直接验证表单解析——
    // 这里正是出过致命 bug 的地方（抓到 fidoLogin 导致 401），必须有回归测试。

    internal data class Field(
        val name: String,
        val id: String,
        val type: String,
        val value: String,
        val disabled: Boolean,
        val checked: Boolean,
    )

    internal data class Form(val action: String, val fields: List<Field>)

    internal fun parseForm(html: String, formId: String): Form? {
        val formTag = Regex(
            "<form[^>]*id=[\"']" + Regex.escape(formId) + "[\"'][^>]*>",
            RegexOption.IGNORE_CASE,
        ).find(html) ?: return null

        val start = formTag.range.last + 1
        val closeIdx = html.indexOf("</form>", start)
        val inner = html.substring(start, if (closeIdx < 0) html.length else closeIdx)

        fun attr(tag: String, name: String): String =
            Regex("$name\\s*=\\s*[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE)
                .find(tag)?.groupValues?.get(1) ?: ""

        val fields = Regex("<input[^>]*>", RegexOption.IGNORE_CASE).findAll(inner).map { m ->
            val tag = m.value
            Field(
                name = attr(tag, "name"),
                id = attr(tag, "id"),
                type = attr(tag, "type").ifEmpty { "text" }.lowercase(),
                value = attr(tag, "value"),
                disabled = Regex("\\bdisabled\\b", RegexOption.IGNORE_CASE).containsMatchIn(tag),
                checked = Regex("\\bchecked\\b", RegexOption.IGNORE_CASE).containsMatchIn(tag),
            )
        }.toList()

        val action = attr(formTag.value, "action").ifEmpty { "/authserver/login" }
        return Form(action, fields)
    }

    internal fun extractToken(url: String): String? {
        val query = runCatching { URL(url).query }.getOrNull() ?: return null
        val raw = query.split("&").firstOrNull { it.startsWith("synjones-auth=") }
            ?.substringAfter("=") ?: return null
        return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
    }

    // ------------------------------------------------------------ 验证码

    /**
     * 登录页是否要求验证码。
     *
     * 金智 CAS 在页面里写一个开关变量 `captchaSwitch = "1"`。
     * 学校 2026-10 把这玩意打开之后，`pwdFromId` 表单里虽然一直有 `captcha` 字段，
     * 但以前提交空值也能过，现在不行了。
     */
    internal fun captchaRequired(html: String): Boolean =
        Regex("""captchaSwitch\s*=\s*["']1["']""").containsMatchIn(html)

    /**
     * 取验证码图片。
     *
     * 图片和登录 POST 靠**同一个会话 cookie** 关联，所以调用顺序必须是：
     * 请求登录页 → 取图 → 提交表单。重复请求登录页不会让图片失效（验证码挂在会话上）。
     */
    fun fetchCaptcha(
        http: HttpClient,
        profile: SchoolProfile = SchoolRegistry.default,
    ): ByteArray? = http.requestBytes(
        profile.casBaseUrl + "/authserver/getCaptcha.htl?" + System.currentTimeMillis(),
        headers = mapOf("Referer" to profile.casLoginUrl),
    )

    // ------------------------------------------------------------ 登录

    /**
     * 验证码往返期间缓存下来的登录页（用户名 → HTML）。
     *
     * 关键：**每请求一次登录页，学校就会重新生成一张验证码**（旧的立即作废）。
     * 所以「取页 → 取图给用户 → 用户填完 → 提交」这一轮里，第二次绝对不能再去取页，
     * 否则用户填的那张就废了，服务端只会回一句"账号或密码错误"（它不告诉你是验证码错了）。
     */
    @Volatile
    private var pendingLoginPage: Pair<String, String>? = null

    /**
     * 是不是"多因子认证"页面。
     *
     * 学校 2026-10 起对**非可信浏览器**强制短信二次验证：密码验证通过之后，
     * 服务端会跳到这个页面要短信验证码。此时密码其实是对的。
     */
    internal fun isMfaPage(html: String): Boolean =
        html.contains("多因子认证") || (html.contains("短信验证码") && html.contains("获取验证码"))

    /** @return berserker token（JWT） */
    fun login(
        http: HttpClient,
        username: String,
        password: String,
        profile: SchoolProfile = SchoolRegistry.default,
        /** 学校要求验证码时由用户填入；为空且需要验证码时抛 [CaptchaRequiredException] */
        captcha: String? = null,
    ): String {
        val page = if (!captcha.isNullOrBlank()) {
            // 复用取验证码时的那一份页面，不再重新请求（重新请求会让验证码作废）
            pendingLoginPage
                ?.takeIf { it.first == username }
                ?.let { HttpResponse(200, profile.casLoginUrl, it.second, emptyList()) }
                ?: http.request(profile.casLoginUrl)
        } else {
            http.request(profile.casLoginUrl)
        }
        if (!page.ok) throw AuthException("打不开统一身份认证登录页（HTTP ${page.status}）")

        // 学校把验证码改成必填之后，先把图取出来让用户填 —— 不填就提交必然失败
        if (captcha.isNullOrBlank() && captchaRequired(page.body)) {
            pendingLoginPage = username to page.body
            throw CaptchaRequiredException(
                "学校要求输入验证码（统一身份认证更新后新加的）",
                fetchCaptcha(http, profile),
            )
        }
        pendingLoginPage = null

        val form = parseForm(page.body, profile.loginFormId)
            ?: return reuseSessionOrFail(page, profile)
        val salt = form.fields.firstOrNull { it.id == "pwdEncryptSalt" }?.value?.trim().orEmpty()
        if (salt.isEmpty()) throw AuthException("登录页结构变了：缺少 pwdEncryptSalt")

        val encrypted = AesPwd.encrypt(password, salt)
        val body = LinkedHashMap<String, String>()
        for (f in form.fields) {
            when {
                f.name.isEmpty() -> Unit                       // 无 name 不提交
                f.id == "saltPassword" -> body[f.name] = encrypted
                f.type == "password" -> Unit                   // 站点 JS 会 disable 掉，浏览器不提交
                f.name == "username" -> body[f.name] = username
                f.name == "captcha" -> body[f.name] = captcha.orEmpty()
                f.type == "checkbox" && !f.checked -> Unit      // 未勾选不提交
                f.disabled -> Unit
                else -> body[f.name] = f.value
            }
        }

        // 站点的 JS 用 utils.setUrlParam("pwdFromId","?service",…) 把 service 拼到 action 上；
        // 少了这个参数服务端直接 500（踩过的坑）。
        val postUrl = if (form.action.contains("service=")) {
            URL(URL(profile.casBaseUrl), form.action).toString()
        } else {
            profile.casBaseUrl + form.action +
                "?service=" + URLEncoder.encode(profile.ecardServiceUrl, "UTF-8")
        }

        val res = http.request(
            postUrl,
            method = "POST",
            form = body,
            headers = mapOf("Origin" to profile.casBaseUrl, "Referer" to page.url),
        )

        // ⚠️ 必须先认多因子认证页面，再判断"是不是登录失败"。
        // 学校 2026-10 起对非可信浏览器强制短信二次验证：密码验证通过后跳到这个页面，
        // 而它仍然停在 CAS 域上，会被下面的 isOnEcard 判成失败，再读到页面上残留的提示文字，
        // 报出误导性的「账号或密码错误」——用户会以为自己密码错了，实际密码是对的。
        if (isMfaPage(res.body)) {
            throw AuthException(
                "密码是对的，但学校要求**短信二次验证**（多因子认证），App 目前走不到这一步。\n\n" +
                    "可以先用浏览器登录校园卡，App 这边用通知记账或手动维护余额。",
            )
        }

        // ⚠️ 这里必须比较 **host**，不能拿整个 URL 去找校园卡域名子串：
        // 登录失败时响应仍停在 CAS 域上，而它的 service 查询参数里就编码了校园卡域名
        // （...%2F%2Fecard.xxx.edu.cn%2F...），用子串判断会把「密码错误」误判成
        // 「登录成功但没取到 token」，让人完全找不到方向。
        if (!isOnEcard(res.url, profile)) {
            val tip = Regex("id=\"showErrorTip\"[^>]*>([\\s\\S]{0,400}?)</span>")
                .find(res.body)?.groupValues?.get(1)
                ?.replace(Regex("<[^>]+>"), "")?.trim()
            throw AuthException(describeLoginFailure(tip, res.status))
        }
        return extractToken(res.url)
            ?: throw AuthException("已跳到校园卡站点但没取到 token，建议退出后重新登录")
    }

    /**
     * 把学校的失败提示翻译成用户能照着做的说明。
     *
     * 学校的风控会临时冻结账号（实测原文：
     * 「该账号已被冻结，预计解冻时间：…，冻结原因：账号频繁访问，可通过账号解禁功能自助解冻」）。
     * 这种情况下照抄原文最有用，但必须补一句「怎么办」——
     * 否则用户只看到一串系统文案，完全不知道该等还是该去改密码。
     */
    internal fun describeLoginFailure(tip: String?, status: Int): String {
        if (tip.isNullOrBlank()) return "登录失败：账号或密码不正确（HTTP $status）"
        val actionable = when {
            tip.contains("冻结") || tip.contains("解禁") ->
                "$tip\n\n这通常是短时间内登录太频繁触发的风控。等到解冻时间后再试即可，" +
                    "也可以去统一身份认证的「账号解禁」自助处理。本 App 的自动同步默认 6 小时一次，不会频繁触发。"
            tip.contains("锁定") ->
                "$tip\n\n账号被锁定，请按学校提示处理后再试。"
            else -> tip
        }
        return "登录失败：$actionable"
    }

    /** 最终地址是否已经落在校园卡站点的 host 上（比较 host，理由见上面登录处的注释） */
    private fun isOnEcard(url: String, profile: SchoolProfile): Boolean {
        val expected = runCatching { URL(profile.ecardBaseUrl).host }.getOrNull() ?: return false
        return runCatching { URL(url).host.equals(expected, ignoreCase = true) }.getOrDefault(false)
    }

    /**
     * 登录页里**没有**账号密码表单时的处理。
     *
     * 这是线上真实报过的 bug：CookieManager 是进程级的，第一次登录成功后 CAS 会话仍然有效，
     * 于是第二次 GET 登录页会被 CAS **直接 302 送回 ecard** 并带上新的 synjones-auth，
     * 页面里根本没有表单。老代码在这里直接抛「找不到 id=pwdFromId 的表单」，
     * 结果就是同一个 App 会话里第二次同步必然失败（用户看到的现象）。
     *
     * 正确做法是复用已有会话：不必再交一次密码（少一次密码交换，对风控也更友好），
     * 同时能拿到一个全新的 token。
     */
    private fun reuseSessionOrFail(page: HttpResponse, profile: SchoolProfile): String {
        extractToken(page.url)?.let { return it }
        throw AuthException(
            if (isOnEcard(page.url, profile)) {
                "登录态异常：已跳到校园卡站点但没取到 token，建议退出后重新登录"
            } else {
                "登录页结构变了：找不到 id=${profile.loginFormId} 的表单（最终地址 ${page.url}）"
            },
        )
    }

    // ------------------------------------------------------------ 卡信息

    fun queryCard(
        http: HttpClient,
        token: String,
        profile: SchoolProfile = SchoolRegistry.default,
    ): CardInfo {
        val res = http.getJson(profile.cardUrl, token)
        return parseCardBody(res.body, res.status)
    }

    /** 纯解析逻辑，便于用真实响应做离线单元测试 */
    internal fun parseCardBody(body: String, status: Int): CardInfo {
        val json = runCatching { JSONObject(body) }.getOrNull()
            ?: throw AuthException("卡信息接口返回异常（HTTP $status）")
        val cards = json.optJSONObject("data")?.optJSONArray("card")
        if (cards == null || cards.length() == 0) {
            throw AuthException("没查到校园卡，token 可能已失效，请重新登录")
        }
        val c = cards.getJSONObject(0)
        return CardInfo(
            cardName = c.optString("card_name").ifEmpty { "校园卡" },
            balanceCents = c.optLong("db_balance"),
            sno = c.optString("sno").trim(),
            ownerName = c.optString("name"),
            frozen = c.optInt("freezeflag") == 1,
            lost = c.optInt("lostflag") == 1,
        )
    }

    // ------------------------------------------------------------ 流水

    fun queryTurnover(
        http: HttpClient,
        token: String,
        from: String,
        to: String,
        page: Int = 1,
        size: Int = 100,
        profile: SchoolProfile = SchoolRegistry.default,
    ): TurnoverPage {
        val params = buildString {
            append("timeFrom=").append(from)
            append("&timeTo=").append(to)
            append("&size=").append(size)
            append("&current=").append(page)
            // 缺了这个参数服务端返回 405（中南大学实测）
            profile.synAccessSource?.let { append("&synAccessSource=").append(it) }
        }
        val res = http.getJson("${profile.turnoverUrl}?$params", token)
        // 诊断日志：排查"凭据失效"时，我们需要看到服务端到底回了什么。
        // 只在失败时打（成功时打一行总数，便于确认真的拉到了数据）
        val bodySnippet = res.body.take(300).replace(10.toChar(), 32.toChar())
        if (res.status !in 200..299) {
            android.util.Log.e(
                "EcardSync",
                "turnover HTTP ${res.status} url=${profile.turnoverUrl} tokenLen=${token.length} " +
                    "body=$bodySnippet",
            )
        } else {
            val page0 = runCatching { parseTurnoverBody(res.body, res.status) }.getOrNull()
            android.util.Log.i(
                "EcardSync",
                "turnover OK total=${page0?.total} records=${page0?.records?.size}",
            )
        }
        return parseTurnoverBody(res.body, res.status)
    }

    /** 纯解析逻辑，便于用真实响应做离线单元测试 */
    internal fun parseTurnoverBody(body: String, status: Int): TurnoverPage {
        val json = runCatching { JSONObject(body) }.getOrNull()
            ?: throw AuthException("流水接口返回异常（HTTP $status）")
        if (json.optInt("code", 200) == 401) throw AuthException("登录态已失效，请重新登录")

        val data = json.optJSONObject("data") ?: JSONObject()
        val arr: JSONArray = data.optJSONArray("records") ?: JSONArray()
        val list = ArrayList<TurnoverRecord>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val kind = o.optString("turnoverType")
            val typeId = o.optString("typeId")
            // 实测：消费 → typeId=1 / icon=consume；充值 → typeId=2 / icon=recharge
            val isIncome = typeId == "2" ||
                kind.contains("充值") || kind.contains("转入") ||
                kind.contains("退款") || kind.contains("补助") ||
                o.optBoolean("isRefund", false)

            list += TurnoverRecord(
                orderId = o.optString("orderId"),
                timeText = o.optString("effectdateStr")
                    .ifEmpty { o.optString("jndatetimeStr") },
                amountCents = o.optLong("tranamt"),
                isIncome = isIncome,
                kind = kind.ifEmpty { if (isIncome) "收入" else "支出" },
                merchant = cleanMerchant(o.optString("resume"), o.optString("payName")),
                payName = o.optString("payName"),
                balanceCents = o.optLong("cardBalance"),
                toAccount = o.optString("toAccount"),
                raw = o.toString(),
            )
        }
        return TurnoverPage(data.optInt("total", list.size), list)
    }

    /**
     * resume 形如「南校区2食堂2楼白案组-持卡人消费」，去掉后缀才是商户名。
     *
     * 实测有一批记录（宿舍水控等小额消费）的 resume 恰好就是「持卡人消费」，
     * 没有商户前缀。这时不能把「持卡人消费」当成商户名显示给用户，
     * 要回落到更通用的文案。
     */
    internal fun cleanMerchant(resume: String, payName: String): String {
        val trimmed = resume.substringBefore("-持卡人消费").trim()
        if (trimmed.isNotEmpty() && trimmed != "持卡人消费") return trimmed
        if (payName.isNotEmpty() && payName != "持卡人消费") return payName
        return "校园卡消费"
    }
}
