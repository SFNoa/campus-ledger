package com.morchid.ecardledger.notification

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import com.morchid.ecardledger.accessibility.MiniProgramContext
import com.morchid.ecardledger.accessibility.MiniProgramContextCache
import com.morchid.ecardledger.data.AccountType
import com.morchid.ecardledger.data.LedgerRepository

/** 免密支付外部线索类型 */
enum class ExternalClueKind(val label: String) {
    /** 银行 App 或银行短信通知（可同时带精确金额、真实商户与银行卡尾号） */
    BANK_OR_SMS("银行通知"),

    /** 第三方消费 App 下单/免密扣款通知（如美团、滴滴、拼多多、12306 等） */
    MERCHANT_APP("商户通知"),
}

/**
 * 内存短时只读线索（绝不落盘、绝不存储原始通知文本、绝不独立入账）。
 * 仅用于在微信/支付宝免密通知缺少商户或付款方式时做同时间窗交叉补全。
 */
data class ExternalClue(
    val packageName: String,
    val kind: ExternalClueKind,
    val merchant: String,
    val paymentMethod: String = "",
    val amountCents: Long = 0L,
    val isIncome: Boolean = false,
    val channelHint: AccountType? = null,
    val capturedAtMillis: Long,
)

/**
 * 方案 1：进程内 30 秒只读外部线索池（纯内存）。
 */
object ExternalClueCache {

    /** 精确同金额银行/商户通知的匹配有效期：30 秒 */
    const val EXACT_AMOUNT_TTL_MS: Long = 30_000L

    /** 不带金额的商户接单/免密通知的匹配有效期：25 秒 */
    const val MERCHANT_NO_AMOUNT_TTL_MS: Long = 25_000L

    private const val MAX_CLUES = 16
    private val clues = ArrayDeque<ExternalClue>()

    fun put(clue: ExternalClue) {
        if (clue.merchant.isBlank() && clue.paymentMethod.isBlank()) return
        synchronized(clues) {
            pruneLocked(clue.capturedAtMillis)
            clues.addLast(clue)
            while (clues.size > MAX_CLUES) clues.removeFirst()
        }
    }

    /**
     * 优先匹配同金额、同方向的银行/短信线索（允许前后 ±30 秒），
     * 其次匹配同金额的商户 App 通知线索；匹配成功后移除避免重复消费。
     */
    fun consumeExactAmountMatch(
        channel: AccountType,
        amountCents: Long,
        isIncome: Boolean,
        nowMillis: Long = System.currentTimeMillis(),
    ): ExternalClue? = synchronized(clues) {
        pruneLocked(nowMillis)
        if (amountCents <= 0L) return null

        val bankIdx = clues.indexOfLast { c ->
            c.kind == ExternalClueKind.BANK_OR_SMS &&
                c.amountCents == amountCents &&
                c.isIncome == isIncome &&
                (c.channelHint == null || c.channelHint == channel) &&
                kotlin.math.abs(nowMillis - c.capturedAtMillis) <= EXACT_AMOUNT_TTL_MS
        }
        if (bankIdx >= 0) return clues.removeAt(bankIdx)

        val merchantIdx = clues.indexOfLast { c ->
            c.kind == ExternalClueKind.MERCHANT_APP &&
                c.amountCents == amountCents &&
                c.isIncome == isIncome &&
                kotlin.math.abs(nowMillis - c.capturedAtMillis) <= EXACT_AMOUNT_TTL_MS
        }
        if (merchantIdx >= 0) return clues.removeAt(merchantIdx)

        null
    }

    /**
     * 匹配近期不带金额的商户 App 下单/免密通知（如「商家已接单」「订单支付成功」），仅用于支出补全。
     */
    fun consumeRecentMerchantClue(
        nowMillis: Long = System.currentTimeMillis(),
    ): ExternalClue? = synchronized(clues) {
        pruneLocked(nowMillis)
        val idx = clues.indexOfLast { c ->
            c.kind == ExternalClueKind.MERCHANT_APP &&
                c.amountCents == 0L &&
                !c.isIncome &&
                c.merchant.isNotBlank() &&
                kotlin.math.abs(nowMillis - c.capturedAtMillis) <= MERCHANT_NO_AMOUNT_TTL_MS
        }
        if (idx >= 0) clues.removeAt(idx) else null
    }

    fun clear() = synchronized(clues) { clues.clear() }

    private fun pruneLocked(nowMillis: Long) {
        val it = clues.iterator()
        while (it.hasNext()) {
            val c = it.next()
            val age = nowMillis - c.capturedAtMillis
            if (age < -10_000L || age > EXACT_AMOUNT_TTL_MS) it.remove()
        }
    }
}

/**
 * 方案 1 解析器：从银行 App / 银行短信通知或第三方消费 App 下单通知中，
 * 纯离线、只读地提取结构化线索（商户名、银行卡付款方式、精确金额）。
 *
 * 隐私边界：
 * - 硬过滤聊天软件（QQ/钉钉/飞书/企微/Telegram 等）、系统通知、验证码与营销广告；
 * - 不返回原始通知文本，绝不入账为独立记录。
 */
object ExternalNotificationClueParser {

    /** 绝不参与商户线索提取的聊天/通讯/系统/工具包名 */
    internal val EXCLUDED_PACKAGES: Set<String> = setOf(
        "com.morchid.ecardledger",
        "com.tencent.mm",
        "com.eg.android.AlipayGphone",
        "com.tencent.mobileqq",
        "com.tencent.tim",
        "com.tencent.wework",
        "com.alibaba.android.rimet",
        "com.ss.android.lark",
        "com.ss.android.feishu",
        "org.telegram.messenger",
        "org.telegram.plus",
        "com.whatsapp",
        "com.discord",
        "com.tencent.androidqqmail",
        "com.netease.mail",
        "com.android.email",
    )

    private val EXCLUDED_PACKAGE_PREFIXES = listOf(
        "android",
        "com.android.",
        "com.miui.",
        "com.xiaomi.",
        "com.huawei.",
        "com.hihonor.",
        "com.oppo.",
        "com.coloros.",
        "com.oplus.",
        "com.vivo.",
        "com.iqoo.",
        "com.samsung.android.",
        "com.google.android.",
        "com.qualcomm.",
        "com.mediatek.",
    )

    /** 短信通知包名（仅允许解析符合严格银行交易格式的短信通知，跳过验证码与普通短信） */
    private val SMS_PACKAGES = setOf(
        "com.android.mms",
        "com.miui.mms",
        "com.google.android.apps.messaging",
        "com.huawei.message",
        "com.hihonor.message",
        "com.samsung.android.messaging",
        "com.oneplus.mms",
        "com.coloros.mms",
        "com.oplus.mms",
        "com.vivo.message",
    )

    /** 常见银行与银联客户端包名关键词 */
    private val BANK_PACKAGE_HINTS = listOf(
        "cmbchina", "pb.cmb", "icbc", "chinamworld", "bankabc", "bocmbci",
        "bankcomm", "unionpay", "ecitic", "cib.", "pingan.paces", "spdb",
        "hxb.", "cmbc", "cebbank", "psbc", "cgbchina", "yitong", "bank",
    )

    private val HARD_IGNORE_WORDS = listOf(
        "验证码", "校验码", "动态密码", "安全码", "确认码", "登录提醒", "身份验证",
        "取件码", "快递", "已签收", "已发货", "派送中", "余额不足", "还款提醒",
        "账单已出", "优惠券", "领券", "限时", "秒杀", "直播", "降价",
        "待支付", "去支付", "未支付", "提醒支付", "取消订单",
    )

    private val BANK_TX_KEYWORDS = listOf(
        "消费", "支出", "扣款", "扣费", "支取", "快捷支付", "网上支付", "代扣",
        "付款", "支付", "转出", "退款", "入账", "转入", "收款", "存入",
    )

    private val BANK_INCOME_KEYWORDS = listOf(
        "退款", "退回", "入账", "收入", "收款", "转入", "存入", "到账",
    )

    private val BANK_EXPENSE_KEYWORDS = listOf(
        "支出", "消费", "扣款", "扣费", "支取", "快捷支付", "网上支付", "代扣", "付款", "转出", "支付",
    )

    private val MERCHANT_ORDER_PHRASES = listOf(
        "支付成功", "付款成功", "下单成功", "订单支付成功", "订单已支付",
        "免密扣款", "免密支付", "已自动扣款", "自动扣款成功", "行程已扣款",
        "扣款成功", "扣费成功", "商家已接单", "骑手已接单",
        "出票成功", "购票成功", "充值成功", "续费成功", "已完成支付",
    )

    /** 剔除银行短信末尾的账户余额/额度数字，避免误把余额抓成交易金额 */
    private val BALANCE_CLAUSE_REGEX = Regex(
        """(?:交易后余额|可用余额|账户余额|活期余额|当前余额|卡内余额|余额|剩余额度|可用额度)[：:\s]*(?:人民币|RMB|[¥￥])?\s*[+-]?\d{1,9}(?:,\d{3})*(?:\.\d{1,2})?\s*元?""",
    )

    private val DISCOUNT_CLAUSE_REGEX = Regex(
        """(?:已优惠|优惠|立减|满减|减免)[：:\s]*(?:人民币|RMB|[¥￥])?\s*\d{1,9}(?:\.\d{1,2})?\s*元?""",
    )

    private val BANK_AMOUNT_PATTERNS = listOf(
        Regex("""(?:人民币|RMB|[¥￥])\s*([+-])?\s*(\d{1,9}(?:,\d{3})*(?:\.\d{1,2})?)"""),
        Regex("""([+-])?\s*(\d{1,9}(?:,\d{3})*(?:\.\d{1,2})?)\s*元"""),
        Regex("""(?:金额|支出|消费|扣款|扣费|支取|退款|入账)[：:\s()（）\u4e00-\u9fa5\-—·]{0,16}?([+-])?\s*(\d{1,9}(?:,\d{3})*\.\d{2})(?!\d)"""),
    )

    private val BANK_NAME_REGEX = Regex(
        """(?:中国)?[\u4e00-\u9fa5]{2,6}(?:银行|农信|信用社|邮储)""",
    )

    private val BANK_SHORT_ALIAS: List<Pair<String, String>> = listOf(
        "掌上生活" to "招商银行",
        "招行" to "招商银行",
        "工行" to "工商银行",
        "建行" to "建设银行",
        "农行" to "农业银行",
        "中行" to "中国银行",
        "交行" to "交通银行",
        "邮储" to "邮储银行",
        "云闪付" to "云闪付",
    )

    private val CARD_LAST4_PATTERNS = listOf(
        Regex("""(?:尾号|尾数|卡号|账户|账号|储蓄卡|借记卡|信用卡|贷记卡|一卡通)\s*[*＊]?\s*(\d{4})"""),
        Regex("""(?:银行|储蓄卡|借记卡|信用卡|贷记卡)[（(]\s*[*＊]*(\d{4})\s*[）)]"""),
        Regex("""[*＊]{2,6}(\d{4})"""),
    )

    private val BANK_MERCHANT_PATTERNS = listOf(
        Regex("""(?:财付通|微信支付|支付宝)[-－—·/\s]+([^\s，,。；;（）()【】]{2,28})"""),
        Regex("""(?:商户名称|商户全称|商户|交易对方|对方户名|收款方)[：:]\s*([^\s，,。；;（）()【】]{2,32})"""),
        Regex("""(?:在|向|于)\s*([^\s，,。；;（）()【】]{2,32}?)\s*(?:快捷支付|网上支付|刷卡消费|消费|付款|扣款|支付)"""),
    )

    private val MERCHANT_SUBSHOP_PATTERNS = listOf(
        Regex("""[「【\[]([^」】\]]{2,24})[」】\]]"""),
        Regex("""向\s*([^\s，,。；;]{2,24}?)\s*(?:付款|支付)"""),
    )

    private val GENERIC_GATEWAY_MERCHANTS = setOf(
        "", "财付通", "微信", "微信支付", "支付宝", "支付宝(中国)", "银联", "网联",
        "快捷支付", "网上支付", "特约商户", "消费", "扣款", "商户", "银行卡",
    )

    /**
     * 解析非微信/支付宝应用的通知，命中银行交易或消费 App 下单通知时返回结构化 [ExternalClue]，否则返回 null。
     */
    fun parse(
        packageName: String?,
        appLabel: String?,
        title: String?,
        body: String?,
        nowMillis: Long,
    ): ExternalClue? {
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isEmpty() || pkg in EXCLUDED_PACKAGES) return null

        val combined = listOfNotNull(title?.trim(), body?.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .trim()
        if (combined.isEmpty()) return null
        if (HARD_IGNORE_WORDS.any { combined.contains(it) }) return null

        // 1. 优先判定银行 App 或银行短信通知（允许短信包名走严格银行交易校验）
        val isSms = pkg in SMS_PACKAGES
        val isBankPkg = BANK_PACKAGE_HINTS.any { pkg.contains(it, ignoreCase = true) }
        if (isSms || isBankPkg || hasExplicitBankSignature(combined)) {
            parseBankOrSmsClue(pkg, title.orEmpty(), combined, nowMillis)?.let { return it }
            if (isSms || isBankPkg) return null
        }

        // 2. 非系统 / 非聊天消费 App 的下单或免密扣款通知
        if (isSystemOrExcludedPackage(pkg)) return null
        return parseMerchantAppClue(pkg, appLabel, title.orEmpty(), combined, nowMillis)
    }

    internal fun isSystemOrExcludedPackage(pkg: String): Boolean {
        if (pkg in EXCLUDED_PACKAGES || pkg in SMS_PACKAGES) return true
        // 允许少数官方内置品牌商城（如小米商城 com.xiaomi.shop），其余系统前缀一律排除
        if (pkg in KNOWN_APP_NAMES) return false
        return EXCLUDED_PACKAGE_PREFIXES.any { pkg == it || pkg.startsWith(it) }
    }

    private fun hasExplicitBankSignature(text: String): Boolean =
        (text.contains("【") && BANK_NAME_REGEX.containsMatchIn(text)) ||
            (text.contains("尾号") && (BANK_NAME_REGEX.containsMatchIn(text) || BANK_SHORT_ALIAS.any { text.contains(it.first) }))

    private fun parseBankOrSmsClue(
        pkg: String,
        title: String,
        combined: String,
        nowMillis: Long,
    ): ExternalClue? {
        if (BANK_TX_KEYWORDS.none { combined.contains(it) }) return null

        val bankName = extractBankName(title, combined)
        if (bankName.isEmpty() && BANK_PACKAGE_HINTS.none { pkg.contains(it, ignoreCase = true) }) {
            return null
        }

        val cleanedForAmount = DISCOUNT_CLAUSE_REGEX.replace(
            BALANCE_CLAUSE_REGEX.replace(combined, " "),
            " ",
        )
        val amountMatch = extractBankAmount(cleanedForAmount) ?: return null
        val (amountCents, sign) = amountMatch
        if (amountCents <= 0L) return null

        val isIncome = when (sign) {
            '+' -> true
            '-' -> false
            else -> {
                val hasIncome = BANK_INCOME_KEYWORDS.any { combined.contains(it) }
                val hasExpense = BANK_EXPENSE_KEYWORDS.any { combined.contains(it) }
                hasIncome && !hasExpense
            }
        }

        val channelHint = when {
            combined.contains("财付通") || combined.contains("微信") -> AccountType.WECHAT
            combined.contains("支付宝") -> AccountType.ALIPAY
            else -> null
        }

        val paymentMethod = formatBankPaymentMethod(bankName, combined)
        val merchant = extractBankMerchant(combined)
        if (merchant.isBlank() && paymentMethod.isBlank()) return null

        return ExternalClue(
            packageName = pkg,
            kind = ExternalClueKind.BANK_OR_SMS,
            merchant = merchant,
            paymentMethod = paymentMethod,
            amountCents = amountCents,
            isIncome = isIncome,
            channelHint = channelHint,
            capturedAtMillis = nowMillis,
        )
    }

    private fun parseMerchantAppClue(
        pkg: String,
        appLabel: String?,
        title: String,
        combined: String,
        nowMillis: Long,
    ): ExternalClue? {
        if (MERCHANT_ORDER_PHRASES.none { combined.contains(it) }) return null

        val cleanedForAmount = DISCOUNT_CLAUSE_REGEX.replace(
            BALANCE_CLAUSE_REGEX.replace(combined, " "),
            " ",
        )
        val amountCents = PaymentNotificationParser.extractAmountCents(
            cleanedForAmount,
            allowWeakPatterns = true,
            allowBareNumber = false,
        ) ?: 0L

        val baseAppName = KNOWN_APP_NAMES[pkg]
            ?: appLabel?.trim()?.takeIf { it.length in 2..20 }
            ?: title.trim().takeIf { it.length in 2..16 && !MERCHANT_ORDER_PHRASES.any { p -> it.contains(p) } }
            ?: return null

        val shopName = extractMerchantSubShop(combined, baseAppName)
        val finalMerchant = shopName.ifBlank { baseAppName }

        return ExternalClue(
            packageName = pkg,
            kind = ExternalClueKind.MERCHANT_APP,
            merchant = finalMerchant,
            paymentMethod = "",
            amountCents = amountCents,
            isIncome = false,
            channelHint = null,
            capturedAtMillis = nowMillis,
        )
    }

    private fun extractBankAmount(text: String): Pair<Long, Char?>? {
        for (pattern in BANK_AMOUNT_PATTERNS) {
            val m = pattern.find(text) ?: continue
            val sign = m.groupValues[1].firstOrNull()
            val rawNum = m.groupValues[2].replace(",", "")
            val cents = yuanToCents(rawNum) ?: continue
            if (cents > 0L) return cents to sign
        }
        return null
    }

    private fun extractBankName(title: String, combined: String): String {
        BANK_NAME_REGEX.find(title)?.let { return normalizeBankName(it.value) }
        BANK_NAME_REGEX.find(combined)?.let { return normalizeBankName(it.value) }
        for ((alias, canonical) in BANK_SHORT_ALIAS) {
            if (title.contains(alias) || combined.contains(alias)) return canonical
        }
        return ""
    }

    private fun normalizeBankName(raw: String): String {
        val cleaned = raw.trim()
        return when {
            cleaned == "中国工商银行" -> "工商银行"
            cleaned == "中国建设银行" -> "建设银行"
            cleaned == "中国农业银行" -> "农业银行"
            cleaned == "中国邮政储蓄银行" || cleaned == "中国邮储银行" -> "邮储银行"
            else -> cleaned
        }
    }

    private fun formatBankPaymentMethod(bankName: String, text: String): String {
        val cardType = when {
            text.contains("信用卡") || text.contains("贷记卡") || text.contains("掌上生活") -> "信用卡"
            text.contains("储蓄卡") || text.contains("借记卡") || text.contains("一卡通") -> "储蓄卡"
            else -> ""
        }
        val last4 = CARD_LAST4_PATTERNS.firstNotNullOfOrNull { p ->
            p.find(text)?.groupValues?.getOrNull(1)
        }.orEmpty()
        if (bankName.isEmpty() && last4.isEmpty()) return ""
        return buildString {
            append(bankName.ifBlank { "银行卡" })
            if (cardType.isNotEmpty() && !bankName.endsWith(cardType) && bankName != "云闪付") {
                append(cardType)
            }
            if (last4.isNotEmpty()) {
                append('(').append(last4).append(')')
            }
        }
    }

    private fun extractBankMerchant(text: String): String {
        for (pattern in BANK_MERCHANT_PATTERNS) {
            val m = pattern.find(text) ?: continue
            val candidate = cleanBankMerchant(m.groupValues[1])
            if (candidate.isNotEmpty()) return candidate
        }
        return ""
    }

    private fun cleanBankMerchant(raw: String): String {
        var s = raw.trim()
            .replace(Regex("""^(?:财付通|微信支付|支付宝|银联|网联)[-－—·/\s]+"""), "")
            .replace(Regex("""(?:快捷支付|网上支付|刷卡消费|自动扣款|免密扣款|免密支付|消费|付款|扣款|扣费|支取|代扣|支付|交易).*$"""), "")
            .trim(' ', '-', '－', '—', '·', '/', ':', '：', '(', ')', '（', '）')
        if (s.length !in 2..28) return ""
        if (s in GENERIC_GATEWAY_MERCHANTS) return ""
        if (s.all { it.isDigit() || it == '.' || it == '-' }) return ""
        return s
    }

    private fun extractMerchantSubShop(text: String, appName: String): String {
        for (p in MERCHANT_SUBSHOP_PATTERNS) {
            val candidate = p.find(text)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            if (candidate.length in 2..20 &&
                candidate != appName &&
                !candidate.contains("订单") &&
                !candidate.contains("通知") &&
                !candidate.contains("提醒") &&
                !MERCHANT_ORDER_PHRASES.any { candidate.contains(it) }
            ) {
                return candidate
            }
        }
        return ""
    }

    private fun yuanToCents(raw: String): Long? = runCatching {
        val parts = raw.split('.')
        val yuan = parts[0].toLongOrNull() ?: return@runCatching null
        val fraction = parts.getOrNull(1)?.padEnd(2, '0')?.take(2)?.toLongOrNull() ?: 0L
        yuan * 100L + fraction
    }.getOrNull()

    /** 常见国内消费/出行/外卖/票务/运营商应用包名映射（离线直出中文名，不依赖全量应用列表权限） */
    val KNOWN_APP_NAMES: Map<String, String> = mapOf(
        "com.sankuai.meituan" to "美团",
        "com.sankuai.meituan.takeoutnew" to "美团外卖",
        "com.dianping.v1" to "大众点评",
        "me.ele" to "饿了么",
        "com.xunmeng.pinduoduo" to "拼多多",
        "com.taobao.taobao" to "淘宝",
        "com.tmall.wireless" to "天猫",
        "com.taobao.idlefish" to "闲鱼",
        "com.jingdong.app.mall" to "京东",
        "com.sdu.didi.psnger" to "滴滴出行",
        "com.autonavi.minimap" to "高德地图",
        "com.baidu.BaiduMap" to "百度地图",
        "com.MobileTicket" to "铁路12306",
        "ctrip.android.view" to "携程旅行",
        "com.Qunar" to "去哪儿旅行",
        "com.taobao.trip" to "飞猪旅行",
        "com.tongcheng.android" to "同程旅行",
        "com.lucky.luckyclient" to "瑞幸咖啡",
        "com.starbucks.cn" to "星巴克",
        "com.yek.android.kfc.activitys" to "肯德基",
        "com.mcdonalds.gma.cn" to "麦当劳",
        "com.mxbc.mxsa" to "蜜雪冰城",
        "com.heytea.app" to "喜茶",
        "tv.danmaku.bili" to "哔哩哔哩",
        "com.ss.android.ugc.aweme" to "抖音",
        "com.smile.gifmaker" to "快手",
        "com.xingin.xhs" to "小红书",
        "com.netease.cloudmusic" to "网易云音乐",
        "com.tencent.qqmusic" to "QQ音乐",
        "com.qiyi.video" to "爱奇艺",
        "com.tencent.qqlive" to "腾讯视频",
        "com.youku.phone" to "优酷",
        "com.hunantv.imgo.activity" to "芒果TV",
        "com.baidu.netdisk" to "百度网盘",
        "com.quark.browser" to "夸克",
        "com.jingyao.easybike" to "哈啰",
        "com.sf.activity" to "顺丰速运",
        "com.cainiao.wireless" to "菜鸟",
        "com.greenpoint.android.mc10086.activity" to "中国移动",
        "com.sinovatech.unicom.ui" to "中国联通",
        "com.ct.client" to "中国电信",
        "com.wudaokou.hippo" to "盒马",
        "com.yaya.zone" to "叮咚买菜",
        "cn.samsclub.app" to "山姆会员商店",
        "com.shizhuang.duapp" to "得物",
        "com.wuba.zhuanzhuan" to "转转",
        "com.achievo.vipshop" to "唯品会",
        "com.xiaomi.shop" to "小米商城",
        "com.xiaomi.youpin" to "小米有品",
        "com.vmall.client" to "华为商城",
        "com.valvesoftware.android.steam.community" to "Steam",
        "cn.wps.moffice_eng" to "WPS Office",
        "com.zhihu.android" to "知乎",
        "com.sina.weibo" to "微博",
        "com.sankuai.movie" to "猫眼",
        "cn.damai" to "大麦",
        "com.taobao.movie.android" to "淘票票",
        "com.gotokeep.keep" to "Keep",
        "com.tmri.app.main" to "交管12123",
        "com.unionpay" to "云闪付",
        "com.cmbchina.pb" to "招商银行",
        "com.cmbchina.ccd.pluto.cmbActivity" to "掌上生活",
        "com.icbc" to "工商银行",
        "com.chinamworld.main" to "建设银行",
        "com.android.bankabc" to "农业银行",
        "com.chinamworld.bocmbci" to "中国银行",
        "com.bankcomm.Bankcomm" to "交通银行",
        "com.yitong.mbank.psbc" to "邮储银行",
        "com.pingan.paces.ccms" to "平安口袋银行",
    )
}

/** `UsageEvents` 的轻量纯数据投影，便于离线单测 */
data class UsageEventRecord(
    val packageName: String,
    val eventType: Int,
    val timestamp: Long,
)

/** 方案 3（方式 A）：通过 `UsageStatsManager` 单点查询得到的前台应用结果 */
data class ForegroundAppResult(
    val packageName: String,
    val appName: String,
    val atMillis: Long,
)

/**
 * 方案 3（方式 A）：按需 `UsageStatsManager` 前台应用识别器。
 *
 * 设计红线：
 * - 不扩大无障碍 `packageNames` 隔离边界（无障碍仍严格锁定微信/支付宝）；
 * - 平时 0 监听、0 耗电；仅在收到缺少真实商户名的泛化免密支出通知那一瞬间，单点查一次近期前台事件；
 * - 若屏幕已锁屏（`SCREEN_NON_INTERACTIVE`）或用户当时正在微信/支付宝内部，返回 null，绝不乱扣给旧 App。
 */
object ForegroundAppResolver {

    const val EVENT_ACTIVITY_RESUMED = 1 // UsageEvents.Event.ACTIVITY_RESUMED / MOVE_TO_FOREGROUND
    const val EVENT_SCREEN_INTERACTIVE = 15 // UsageEvents.Event.SCREEN_INTERACTIVE
    const val EVENT_SCREEN_NON_INTERACTIVE = 16 // UsageEvents.Event.SCREEN_NON_INTERACTIVE

    /** 回溯窗口：覆盖在美团/拼多多结账页停留 2 分钟再点免密支付的场景 */
    const val LOOKBACK_WINDOW_MS = 120_000L

    /** 刚付完款切回桌面（Launcher）的宽限：5 秒内仍视为刚离开的消费 App */
    const val LAUNCHER_EXIT_GRACE_MS = 5_000L

    private val LAUNCHER_HINTS = listOf(
        "launcher", "home", "trebuchet", "nexuslauncher", "miui.home", "systemui",
    )

    private val PAYMENT_PACKAGES = setOf(
        "com.tencent.mm",
        "com.eg.android.AlipayGphone",
    )

    fun hasUsageStatsAccess(context: Context): Boolean = runCatching {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
        }
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    fun resolveAppDisplayName(context: Context, packageName: String): String {
        ExternalNotificationClueParser.KNOWN_APP_NAMES[packageName]?.let { return it }
        return runCatching {
            val pm = context.packageManager
            val info = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(info)?.toString()?.trim().orEmpty()
        }.getOrDefault("")
    }

    /**
     * 在收到泛化免密支出通知的瞬间，按 `anchorMillis`（通知 `postTime`）单点查询当时前台消费 App。
     */
    fun queryRecentForegroundApp(
        context: Context,
        anchorMillis: Long,
    ): ForegroundAppResult? {
        if (!hasUsageStatsAccess(context)) return null
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
        val start = (anchorMillis - LOOKBACK_WINDOW_MS).coerceAtLeast(0L)
        val end = anchorMillis + 1_500L
        val events = ArrayList<UsageEventRecord>(32)
        runCatching {
            val usageEvents = usm.queryEvents(start, end) ?: return null
            val ev = UsageEvents.Event()
            while (usageEvents.hasNextEvent()) {
                usageEvents.getNextEvent(ev)
                val type = ev.eventType
                if (type == EVENT_ACTIVITY_RESUMED ||
                    type == EVENT_SCREEN_INTERACTIVE ||
                    type == EVENT_SCREEN_NON_INTERACTIVE
                ) {
                    events += UsageEventRecord(
                        packageName = ev.packageName.orEmpty(),
                        eventType = type,
                        timestamp = ev.timeStamp,
                    )
                }
            }
        }.onFailure { return null }

        val resolved = resolveFromEvents(events, anchorMillis) ?: return null
        val displayName = resolveAppDisplayName(context, resolved.first)
        if (displayName.isBlank() || LedgerRepository.isGenericMerchant(displayName)) return null
        return ForegroundAppResult(
            packageName = resolved.first,
            appName = displayName,
            atMillis = resolved.second,
        )
    }

    /**
     * 纯函数核心：从 `UsageEvents` 序列中精准识别扣款瞬间的前台消费 App。
     * @return `packageName to resumedTimestamp`，若锁屏/在微信支付宝内/在系统或聊天 App 内则返回 null。
     */
    internal fun resolveFromEvents(
        events: List<UsageEventRecord>,
        anchorMillis: Long,
    ): Pair<String, Long>? {
        val relevant = events
            .filter { it.timestamp in (anchorMillis - LOOKBACK_WINDOW_MS)..(anchorMillis + 1_500L) }
            .sortedBy { it.timestamp }
        if (relevant.isEmpty()) return null

        var screenLocked = false
        var lastRealPkg = ""
        var lastRealAt = 0L
        var leftToLauncherAt = 0L

        for (ev in relevant) {
            when (ev.eventType) {
                EVENT_SCREEN_NON_INTERACTIVE -> screenLocked = true
                EVENT_SCREEN_INTERACTIVE -> screenLocked = false
                EVENT_ACTIVITY_RESUMED -> {
                    val pkg = ev.packageName.trim()
                    if (pkg.isEmpty()) continue
                    if (isLauncherOrTransientSystem(pkg)) {
                        if (lastRealPkg.isNotEmpty() && leftToLauncherAt == 0L) {
                            leftToLauncherAt = ev.timestamp
                        }
                        continue
                    }
                    // 刚付完款马上切回本 App 看账本：不覆盖扣款前的前台消费 App
                    if (pkg == "com.morchid.ecardledger" && ev.timestamp >= anchorMillis - 2_000L) {
                        continue
                    }
                    lastRealPkg = pkg
                    lastRealAt = ev.timestamp
                    leftToLauncherAt = 0L
                }
            }
        }

        // 1. 锁屏状态下的后台自动扣款（订阅续费/乘车码延迟扣款）→ 绝不把旧前台 App 扣上去
        if (screenLocked) return null
        if (lastRealPkg.isEmpty()) return null

        // 2. 已切回桌面超过 5 秒 → 并非当前前台 App 触发的免密
        if (leftToLauncherAt > 0L && anchorMillis - leftToLauncherAt > LAUNCHER_EXIT_GRACE_MS) {
            return null
        }

        // 3. 当前停留在微信/支付宝/聊天/系统应用内 → 交由小程序标题或账单回填处理，不张冠李戴
        if (lastRealPkg in PAYMENT_PACKAGES) return null
        if (ExternalNotificationClueParser.isSystemOrExcludedPackage(lastRealPkg)) return null

        return lastRealPkg to lastRealAt
    }

    private fun isLauncherOrTransientSystem(pkg: String): Boolean {
        val lower = pkg.lowercase()
        if (lower == "android" || lower == "com.android.systemui") return true
        return LAUNCHER_HINTS.any { lower.contains(it) }
    }
}

/** 免密三层补全的最终合并输出 */
data class PasswordlessEnrichment(
    val merchant: String,
    val paymentMethod: String,
    val sourceTag: String,
)

/**
 * 将「方案 1（银行/商户通知线索）+ 方案 2（微信小程序窗口标题）+ 方案 3（按需前台 App）」
 * 按置信度与时间先后统一融合成一次补全决策（纯函数核心，便于单测）。
 */
object PasswordlessEnricher {

    fun resolve(
        channel: AccountType,
        amountCents: Long,
        isIncome: Boolean,
        currentMerchant: String,
        currentPaymentMethod: String,
        postTimeMillis: Long,
        miniProgram: MiniProgramContext? = if (channel == AccountType.WECHAT && !isIncome) {
            MiniProgramContextCache.peekRecent(postTimeMillis)
        } else {
            null
        },
        foregroundApp: ForegroundAppResult? = null,
        allowNoAmountMerchantClue: Boolean = true,
    ): PasswordlessEnrichment {
        var merchant = currentMerchant
        var method = currentPaymentMethod
        val tags = ArrayList<String>(2)

        // 1. 最高优先：精确同金额的银行/短信或商户通知线索（银行线索可同时补全商户 + 银行卡尾号，连后台自动续费也能命中）
        val exactClue = ExternalClueCache.consumeExactAmountMatch(
            channel = channel,
            amountCents = amountCents,
            isIncome = isIncome,
            nowMillis = postTimeMillis,
        )
        if (exactClue != null) {
            var used = false
            if (LedgerRepository.isGenericMerchant(merchant) &&
                exactClue.merchant.isNotBlank() &&
                !LedgerRepository.isGenericMerchant(exactClue.merchant)
            ) {
                merchant = exactClue.merchant
                used = true
            }
            if (method.isBlank() && exactClue.paymentMethod.isNotBlank()) {
                method = exactClue.paymentMethod
                used = true
            }
            if (used) tags += exactClue.kind.label
        }

        // 2. 若商户名仍为泛称且属于支出，按「无金额商户通知 / 小程序标题 / 前台 App」比对补全
        if (!isIncome && LedgerRepository.isGenericMerchant(merchant)) {
            val noAmountMerchantClue = if (allowNoAmountMerchantClue) {
                ExternalClueCache.consumeRecentMerchantClue(postTimeMillis)
            } else {
                null
            }
            val validMiniProgram = if (channel == AccountType.WECHAT && miniProgram != null &&
                postTimeMillis - miniProgram.capturedAtMillis in -5_000L..MiniProgramContextCache.DEFAULT_TTL_MS
            ) {
                miniProgram
            } else {
                null
            }

            // 若同时存在小程序标题与前台 App，取时间更近者（例如刚从微信切去美团，美团更近；在微信里用瑞幸小程序，foregroundApp 为 null）
            when {
                validMiniProgram != null &&
                    (foregroundApp == null || validMiniProgram.capturedAtMillis >= foregroundApp.atMillis) -> {
                    merchant = validMiniProgram.title
                    tags += "小程序标题"
                }

                noAmountMerchantClue != null && noAmountMerchantClue.merchant.isNotBlank() &&
                    (foregroundApp == null || noAmountMerchantClue.capturedAtMillis >= foregroundApp.atMillis - 3_000L) -> {
                    merchant = noAmountMerchantClue.merchant
                    tags += noAmountMerchantClue.kind.label
                }

                foregroundApp != null && foregroundApp.appName.isNotBlank() -> {
                    merchant = foregroundApp.appName
                    tags += "前台应用"
                }
            }
        }

        return PasswordlessEnrichment(
            merchant = merchant,
            paymentMethod = method,
            sourceTag = tags.distinct().joinToString("+"),
        )
    }
}
