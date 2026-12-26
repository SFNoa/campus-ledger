package com.morchid.ecardledger.accessibility

import com.morchid.ecardledger.data.AccountType
import com.morchid.ecardledger.notification.PaymentNotificationParser

/** 识别出的支付相关页面类型 */
enum class PaymentPageKind(val label: String) {
    /** 支付成功 / 付款成功页 */
    PAY_SUCCESS("支付成功页"),

    /** 发出微信红包（收银台付完直接回到聊天页） */
    RED_PACKET_SEND("发出红包"),

    /** 向他人发出转账（收银台付完跳结果页或回到聊天页） */
    TRANSFER_SEND("发出转账"),

    /** 微信 / 支付宝红包详情页（已存入零钱/余额） */
    RED_PACKET("红包详情页"),

    /** 微信 / 支付宝转账详情页 */
    TRANSFER_DETAIL("转账详情页"),

    /** 微信 / 支付宝账单详情 / 支付凭证页 */
    BILL_DETAIL("账单详情页"),
}

/**
 * 屏幕文本快照的解析结果（纯函数输出，便于离线单测）。
 */
sealed interface ScreenParseResult {
    /** 非支付页（聊天、朋友圈、首页、待收款等）—— 什么都不做 */
    data object Ignore : ScreenParseResult

    /**
     * 阶段 A：收银台 / 确认付款弹层。
     * 只暂存内存草稿，绝不直接入账，等阶段 B（成功页或扣款通知）确认扣款再合并。
     */
    data class Draft(
        val channel: AccountType,
        val amountCents: Long,
        val merchant: String,
        val paymentMethod: String,
        val summary: String,
    ) : ScreenParseResult

    /**
     * 阶段 B：已确认发生的支付 / 收款 / 红包 / 账单详情。
     */
    data class Confirmed(
        val channel: AccountType,
        val pageKind: PaymentPageKind,
        val amountCents: Long,
        val isIncome: Boolean,
        val merchant: String,
        val paymentMethod: String,
        val productName: String = "",
        val orderRef: String = "",
        val timeText: String = "",
        val rawSummary: String = "",
    ) : ScreenParseResult
}

/**
 * 微信 / 支付宝支付界面的纯文本节点解析器。
 *
 * ## 设计原则
 * 1. **不依赖易混淆的 resource-id**：微信/支付宝每次大版本都可能重排或混淆控件 id，
 *    全部基于可见文本的语义锚点 + 相邻位置提取，抗改版能力更强。
 * 2. **绝不误抓聊天消息**：先用聊天输入栏控件做硬拦截，再要求严格的支付页结构锚点
 *    （独立短标题「支付成功」「已存入零钱」「当前状态 + 交易单号」等），聊天里说“支付成功50元”不会命中。
 * 3. **两阶段互补**：收银台抓「商户 + 付款方式」暂存草稿；支付成功页或通知抓「实付金额」确认落库。
 */
object PaymentScreenParser {

    val SUPPORTED_PACKAGES: Map<String, AccountType> = mapOf(
        "com.tencent.mm" to AccountType.WECHAT,
        "com.eg.android.AlipayGphone" to AccountType.ALIPAY,
    )

    fun channelOf(packageName: String?): AccountType? = SUPPORTED_PACKAGES[packageName ?: ""]

    // ------------------------------------------------------------ 聊天与无效页拦截

    /** 微信/支付宝聊天输入栏的典型控件文案：出现即视为聊天界面，直接忽略 */
    private val CHAT_COMPOSER_MARKERS = setOf(
        "按住说话",
        "切换到按住说话",
        "切换到键盘",
        "更多功能按钮",
        "语音输入",
    )

    /** 账单/转账尚未成交或已关闭的状态：绝不记账（注意：不含「待对方收款」，发出转账时钱已实际扣出） */
    private val UNSETTLED_STATUS_KEYWORDS = listOf(
        "待你收款",
        "待确认收款",
        "等待收款",
        "交易关闭",
        "已关闭",
        "已取消",
        "支付失败",
        "付款失败",
        "未支付",
        "已过期",
        "已退还",
        "已全额退款",
        "手慢了",
        "红包派完了",
    )

    // ------------------------------------------------------------ 页面锚点

    private val BILL_STRONG_KEYS = setOf(
        "交易单号", "订单号", "商户单号", "支付时间", "创建时间", "交易时间",
        "当前状态", "交易状态", "商品说明", "转账时间", "收款时间",
    )

    private val BILL_ALL_KEYS = BILL_STRONG_KEYS + setOf(
        "支付方式", "付款方式", "收/付款方式", "扣款方式",
        "商品", "收款方", "商户全称", "交易对方", "收款方备注", "转账说明", "账单分类",
    )

    private val PAY_SUCCESS_TITLES = setOf(
        "支付成功", "付款成功", "付款已完成", "消费成功", "收款成功",
    )

    private val PAY_SUCCESS_SUPPORT_HINTS = listOf(
        "完成", "返回商家", "付款方式", "支付方式", "收款方", "商户", "实付",
        "已优惠", "立减", "查看账单", "账单详情", "微信支付", "支付宝", "商家",
    )

    private val CHECKOUT_ANCHORS = listOf(
        "付款方式", "支付方式", "优先使用此支付方式", "选择付款方式", "更换支付方式",
        "确认支付", "确认付款", "立即付款", "立即支付", "确认并支付", "确认并付款",
        "请输入支付密码", "使用指纹", "验证指纹", "请验证指纹", "指纹验证", "指纹支付",
        "面容支付", "刷脸支付", "刷脸验证", "免密支付", "使用密码", "密码支付",
    )

    private val RED_PACKET_SETTLED_ANCHORS = listOf(
        "已存入零钱", "已存入钱包", "已存入余额", "已存入你的余额", "可直接消费",
    )

    private val TRANSFER_INCOME_TITLES = listOf(
        "已收钱", "你已收钱", "已收款", "你已收款", "已存入零钱", "已存入余额",
        "已转入你的零钱", "已转入你的余额", "收到转账", "收款成功",
    )

    private val TRANSFER_EXPENSE_TITLES = listOf(
        "对方已收款", "待对方收款", "等待对方收款", "等待对方确认收款",
        "转账成功", "已转账", "转账已发出", "已转入对方账户", "已转入对方余额",
    )

    // ------------------------------------------------------------ 金额与字段提取规则

    private val PURE_NUMBER_REGEX = Regex("""^\d{1,9}(?:\.\d{1,2})?$""")
    private val PREPARE_INPUT_NUMBER_REGEX = Regex("""^\d{1,6}(?:\.\d{1,2})?$""")
    private const val MAX_PREPARE_AMOUNT_CENTS = 10_000_000L
    private val SIGNED_NUMBER_REGEX = Regex("""^([+-])\s*[¥￥]?\s*(\d{1,9}(?:\.\d{1,2})?)\s*元?$""")
    private val CURRENCY_AMOUNT_REGEX = Regex("""([+-])?\s*[¥￥]\s*(\d{1,9}(?:\.\d{1,2})?)""")
    private val YUAN_AMOUNT_REGEX = Regex("""([+-])?\s*(\d{1,9}(?:\.\d{1,2})?)\s*元""")
    private val STANDALONE_DECIMAL_REGEX = Regex("""^([+-])?\s*(\d{1,9}\.\d{2})$""")

    private val DISCOUNT_CONTEXT_KEYWORDS = listOf(
        "已优惠", "优惠", "立减", "随机立减", "满减", "代金券", "抵扣", "原价", "省了", "共省", "奖励金", "积分抵",
        // 收银台付款方式行常带「零钱(剩余¥123.45)」或「可用余额 ¥500」，不能错当成本次交易金额
        "剩余", "可用余额", "账户余额", "零钱余额", "当前余额",
    )

    private val PAYMENT_METHOD_LABELS = setOf(
        "付款方式", "支付方式", "扣款方式", "收/付款方式", "收付款方式", "优先使用此支付方式",
    )

    private val PAYMENT_METHOD_INLINE_REGEX = Regex(
        """(?:付款方式|支付方式|扣款方式|优先使用|使用)\s*[：:]?\s*([^\s，,。;；]{2,28})""",
    )

    /** 常见支付工具关键词/银行卡格式 */
    private val PAYMENT_INSTRUMENT_REGEX = Regex(
        """(?:[\u4e00-\u9fa5A-Za-z]{2,12}(?:银行|农信|邮储|信用社)(?:储蓄卡|信用卡|借记卡|贷记卡)?(?:\(\d{4}\)|（\d{4}）|尾号\d{4})?|(?:储蓄卡|信用卡|借记卡)\(\d{4}\)|零钱通|零钱|余额宝|账户余额|余额|花呗|亲情卡|微信分付|分付|先用后付)""",
    )

    private val MERCHANT_LABELS = setOf(
        "商户全称", "收款方", "收款方名称", "交易对方", "商户名称", "商家", "商户",
    )

    private val MERCHANT_INLINE_PATTERNS = listOf(
        Regex("""向\s*[「“"']?([^「」“”"',，。;；\n]{1,30}?)[」”"']?\s*(?:付款|支付|转账)"""),
        Regex("""付款给\s*[「“"']?([^「」“”"',，。;；\n]{1,30})[」”"']?$"""),
        Regex("""转账给\s*[「“"']?([^「」“”"',，。;；\n]{1,30})[」”"']?$"""),
        Regex("""来自\s*([^\s，,。]{1,24}?)\s*的(?:红包|转账)"""),
        Regex("""^([^\s，,。]{1,24}?)的红包$"""),
    )

    private val TIME_REGEX = Regex("""\d{4}[-/年]\d{1,2}[-/月]\d{1,2}日?\s+\d{1,2}:\d{2}(?::\d{2})?""")

    private val ORDER_REF_REGEX = Regex("""^[A-Za-z0-9_-]{8,48}$""")

    /** 不应被当成「商户名」的界面按钮/系统固定文案 */
    private val MERCHANT_NOISE_EXACT = setOf(
        "支付成功", "付款成功", "付款已完成", "消费成功", "收款成功", "转账成功",
        "完成", "返回商家", "返回", "确定", "取消", "关闭", "更换", "修改", "管理",
        "付款方式", "支付方式", "扣款方式", "收/付款方式", "优先使用此支付方式", "选择付款方式",
        "确认支付", "确认付款", "立即支付", "立即付款", "确认并支付",
        "使用指纹", "指纹支付", "面容支付", "刷脸支付", "使用密码", "请输入支付密码", "忘记密码",
        "微信支付", "支付宝", "账单详情", "查看账单", "查看详情", "支付凭证", "当前状态",
        "交易单号", "订单号", "商户单号", "支付时间", "创建时间", "交易时间", "商品", "商品说明",
        "已存入零钱", "已存入钱包", "可直接消费", "已收钱", "已收款", "对方已收款",
        "服务", "账单服务", "对此订单有疑惑", "常见问题", "联系商户", "开发票", "电子发票",
        "零钱", "零钱通", "余额", "账户余额", "余额宝", "花呗", "亲情卡", "元", "¥", "￥", ">",
        "领红包", "摇一摇", "去看看", "立即领取", "免密支付", "已验证指纹",
    )

    private val MERCHANT_NOISE_PREFIXES = listOf(
        "已优惠", "优惠", "立减", "满减", "共", "已领取", "微信支付", "付款方式", "支付方式",
        "优先使用", "当前状态", "交易单号", "商户单号", "订单号", "支付时间", "创建时间",
        "对此订单", "如已", "未领取", "服务提供", "由", "付款给",
    )

    private val MINI_PROGRAM_GENERIC_TITLES = setOf(
        "微信", "WeChat", "小程序", "微信支付", "微信收款", "服务通知", "扫一扫",
        "发现", "通讯录", "我", "支付", "加载中", "正在加载", "更多", "设置", "首页",
    )

    // ------------------------------------------------------------ 入口

    /**
     * 判断屏幕文本是否包含支付相关线索（用于诊断日志的隐私守门：绝不记录普通聊天页面）。
     */
    fun isPaymentLikeScreen(texts: List<String>): Boolean {
        val norm = normalizeTokens(texts)
        if (norm.isEmpty() || isLikelyChatScreen(norm)) return false
        return norm.any { t ->
            t.contains("支付") || t.contains("付款") || t.contains("收款") ||
                t.contains("转账") || t.contains("红包") || t.contains("账单") ||
                t.contains("零钱") || t.contains("花呗") || t.contains("余额宝") ||
                t.contains('¥') || t.contains('￥')
        }
    }

    /** 是否为微信「发红包」编辑页（LuckyMoneyNewPrepareUI / 含「塞钱进红包」） */
    fun isWechatRedPacketPrepareScreen(windowClassName: String?, rawTexts: List<String>): Boolean {
        val cls = windowClassName.orEmpty()
        if (cls.contains("LuckyMoneyNewPrepareUI") || cls.contains("LuckyMoneyPrepareUI")) return true
        val norm = normalizeTokens(rawTexts)
        if (isLikelyChatScreen(norm)) return false
        return norm.any { it.contains("塞钱进红包") } ||
            (norm.any { it == "发红包" } && norm.any { it.contains("红包个数") || it.contains("总金额") || it.contains("单个金额") })
    }

    /** 是否为微信「向他人转账」金额输入页（`RemittanceUI` / `RemittanceNewUI` / `RemittanceBusiUI`） */
    fun isWechatTransferPrepareScreen(windowClassName: String?, rawTexts: List<String>): Boolean {
        val cls = windowClassName.orEmpty()
        val simple = cls.substringAfterLast('.')
        if (simple == "RemittanceUI" ||
            simple == "RemittanceNewUI" ||
            simple == "RemittanceBusiUI" ||
            simple == "RemittanceF2fDynamicCodeUI"
        ) {
            return true
        }
        // 排除跳板页 RemittanceAdapterUI、详情页 RemittanceDetailUI、结果页 RemittanceResult*
        if (simple.contains("RemittanceAdapter") ||
            simple.contains("RemittanceDetail") ||
            simple.contains("RemittanceResult")
        ) {
            return false
        }
        val norm = normalizeTokens(rawTexts)
        if (isLikelyChatScreen(norm)) return false
        return norm.any { it == "转账金额" } && norm.any { it == "转账" || it == "添加转账说明" }
    }

    /** 是否为微信「向他人转账 / 面对面收款码」付款成功结果页（`RemittanceResultNewUI` / `RemittanceResultUI` / `RemittanceBusiResultUI`） */
    fun isWechatTransferResultScreen(windowClassName: String?): Boolean {
        val simple = windowClassName.orEmpty().substringAfterLast('.')
        return simple.contains("RemittanceResult") || simple.contains("RemittanceBusiResult")
    }

    /** 是否为微信「领红包封面弹窗」（点「開」前的页面：`LuckyMoneyNewReceiveUI`） */
    fun isWechatRedPacketReceiveScreen(windowClassName: String?): Boolean {
        val simple = windowClassName.orEmpty().substringAfterLast('.')
        return simple.contains("LuckyMoneyNewReceiveUI") ||
            simple.contains("LuckyMoneyReceiveUI") ||
            simple.contains("LuckyMoneyNotHookReceiveUI")
    }

    /** 是否为微信「红包详情页」（`LuckyMoneyNewDetailUI` / `LuckyMoneyBeforeDetailUI`） */
    fun isWechatRedPacketDetailScreen(windowClassName: String?): Boolean {
        val simple = windowClassName.orEmpty().substringAfterLast('.')
        return simple.contains("LuckyMoneyNewDetailUI") ||
            simple.contains("LuckyMoneyDetailUI") ||
            simple.contains("LuckyMoneyBeforeDetailUI")
    }

    /** 是否为微信「转账详情/收款页」（`RemittanceDetailUI` / `RemittanceReceiveUI`） */
    fun isWechatTransferDetailScreen(windowClassName: String?): Boolean {
        val simple = windowClassName.orEmpty().substringAfterLast('.')
        return simple.contains("RemittanceDetailUI") ||
            simple.contains("RemittanceReceiveUI")
    }

    /** 是否为微信小程序窗口（`AppBrandUI` / `AppBrandUI00` 等，排除下载/预加载跳板页） */
    fun isWechatMiniProgramWindow(windowClassName: String?): Boolean {
        val simple = windowClassName.orEmpty().substringAfterLast('.')
        if (!simple.startsWith("AppBrand")) return false
        if (simple.contains("Proxy") || simple.contains("Download") ||
            simple.contains("Preload") || simple.contains("Launcher") ||
            simple.contains("Launch")
        ) {
            return false
        }
        return simple.startsWith("AppBrandUI") ||
            simple.startsWith("AppBrandPluginUI") ||
            simple.startsWith("AppBrandInToolsUI")
    }

    /**
     * 方案 2：仅从微信小程序的窗口标题 / 切屏标题中提取干净的小程序名称（绝不遍历节点树、绝不碰聊天）。
     * 过滤「微信」「小程序」「加载中」等无效泛称。
     */
    fun extractMiniProgramTitle(windowTitle: String?, eventTexts: List<String> = emptyList()): String {
        val candidates = buildList {
            windowTitle?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
            eventTexts.forEach { raw ->
                raw.trim().takeIf { it.isNotEmpty() }?.let { add(it) }
            }
        }
        for (raw in candidates) {
            val cleaned = raw
                .replace("小程序", "")
                .trim(' ', '-', '·', '|', '：', ':')
            if (cleaned.length !in 2..24) continue
            if (cleaned in MINI_PROGRAM_GENERIC_TITLES) continue
            if (cleaned.startsWith("正在") || cleaned.contains("加载中") || cleaned.contains("权限")) continue
            if (cleaned.all { it.isDigit() || it == '.' || it == ':' || it == '-' }) continue
            return cleaned
        }
        return ""
    }

    /**
     * 从微信「发红包」或「向他人转账」编辑页提取准备发送的总金额（分）。
     * 优先取页面下方大号 `¥xx.xx`（普通多包红包时它已经乘以个数得到总金额），
     * 其次取「总金额 / 转账金额 / 金额」后面的数值或独立两位小数。
     *
     * 当微信 8.0+ 在 Android 14+ 屏蔽页面节点树、仅剩 `TYPE_VIEW_TEXT_CHANGED` 的输入文本时，
     * 结合输入框元信息（[isDecimalInput] / [isCountInput] / [hintText]）还能准确解析整数或一位小数
     * （例如 `"5"` → 500 分、`"5.2"` → 520 分、`"5."` → 500 分），同时过滤群红包个数与备注/祝福语输入框。
     */
    fun extractRedPacketPrepareAmountCents(
        rawTexts: List<String>,
        isDecimalInput: Boolean = false,
        isCountInput: Boolean = false,
        hintText: String = "",
        allowBareNumberInput: Boolean = false,
    ): Long {
        val hintLooksLikeNonAmount = isCountInput ||
            hintText.contains("个数") ||
            (hintText.contains("个") && !hintText.contains("单个")) ||
            hintText.contains("恭喜") ||
            hintText.contains("大吉") ||
            hintText.contains("祝福") ||
            hintText.contains("留言") ||
            hintText.contains("转账说明") ||
            hintText.contains("备注")
        if (hintLooksLikeNonAmount) return 0L

        val tokens = normalizeTokens(rawTexts)
        if (tokens.isEmpty()) return 0L
        // 1. 优先取带 ¥ / ￥ 的大字总金额（过滤 0.00）
        for ((idx, t) in tokens.withIndex()) {
            if (isDiscountToken(t, tokens.getOrNull(idx - 1))) continue
            val m = CURRENCY_AMOUNT_REGEX.find(t) ?: continue
            val cents = yuanToCents(m.groupValues[2]) ?: continue
            if (cents in 1L..MAX_PREPARE_AMOUNT_CENTS) return cents
        }
        // 2. 「总金额 / 单个金额 / 转账金额 / 金额」后面紧跟的数字
        valueAfterAny(tokens, setOf("总金额", "单个金额", "转账金额", "金额"))?.let { raw ->
            val cleaned = raw.replace("¥", "").replace("￥", "").replace("元", "").trim()
            val cents = yuanToCents(cleaned)
            if (cents != null && cents in 1L..MAX_PREPARE_AMOUNT_CENTS) return cents
        }
        // 3. 页面上的独立两位小数（如 "0.01" / "10.00"）
        findPrimaryAmount(tokens, allowBareDecimal = true)?.cents
            ?.takeIf { it in 1L..MAX_PREPARE_AMOUNT_CENTS }
            ?.let { return it }

        // 4. 输入框直接数字（整数 "5" / 一位小数 "5.2" / 中间态 "5."）：
        //    只允许来自 TYPE_VIEW_TEXT_CHANGED（allowBareNumberInput=true）或明确金额提示框，
        //    绝不从 TYPE_VIEW_CLICKED 读取单个键盘按键（如按下 "1" 键会覆盖刚输入完的 "0.01"！）
        val hintLooksLikeAmount = hintText.contains("0.00") || hintText.contains("金额")
        val noCountContext = tokens.none { it.contains("红包个数") || it.contains("填写个数") }
        if ((allowBareNumberInput || isDecimalInput || hintLooksLikeAmount) && noCountContext) {
            for (t in tokens) {
                val cleaned = t.replace(",", "").trim().trimEnd('.')
                if (!PREPARE_INPUT_NUMBER_REGEX.matches(cleaned)) continue
                val cents = yuanToCents(cleaned) ?: continue
                if (cents in 1L..MAX_PREPARE_AMOUNT_CENTS) return cents
            }
        }
        return 0L
    }

    /** 判断类名是否属于微信支付收银台容器（Kinda `UIPageFragmentActivity` / `WalletPayUI`） */
    fun isWechatCashierWindow(windowClassName: String?): Boolean {
        val cls = windowClassName.orEmpty()
        return cls.contains("UIPageFragmentActivity") ||
            cls.contains("WalletPayUI") ||
            cls.contains("WalletPayDeductUI")
    }

    /** 判断类名是否为微信主聊天窗口（发红包成功后会直接跳过准备页回到这里） */
    fun isWechatLauncherWindow(windowClassName: String?): Boolean {
        val cls = windowClassName.orEmpty()
        return cls.contains("LauncherUI") ||
            cls.contains("ChattingUI") ||
            cls.contains("ChattingMainUI")
    }

    /** 判断文本集合是否为聊天输入界面（供发红包状态机识别回到聊天页） */
    fun isChatComposerVisible(rawTexts: List<String>): Boolean =
        isLikelyChatScreen(normalizeTokens(rawTexts))

    fun parse(
        packageName: String?,
        windowClassName: String?,
        rawTexts: List<String>,
    ): ScreenParseResult {
        val channel = channelOf(packageName) ?: return ScreenParseResult.Ignore
        val tokens = normalizeTokens(rawTexts)
        if (tokens.size < 2) return ScreenParseResult.Ignore
        if (isLikelyChatScreen(tokens)) return ScreenParseResult.Ignore

        // 1. 账单详情 / 支付凭证（字段最全，且可能包含历史时间，必须最先识别）
        parseBillDetail(channel, tokens)?.let { return it }

        // 2. 微信 / 支付宝红包详情页（已存入零钱/余额）
        parseRedPacket(channel, tokens)?.let { return it }

        // 3. 转账详情页
        parseTransferDetail(channel, tokens)?.let { return it }

        // 4. 支付成功 / 付款成功页
        parsePaySuccess(channel, tokens)?.let { return it }

        // 5. 收银台 / 确认付款弹窗（阶段 A：只暂存草稿，绝不直接入账）
        parseCheckoutDraft(channel, windowClassName, tokens)?.let { return it }

        return ScreenParseResult.Ignore
    }

    // ------------------------------------------------------------ 文本归一化

    /**
     * 清理空白，并把微信/支付宝常拆成两个 TextView 的金额拼回一起：
     *   ["¥", "18.50"] → ["¥18.50"]
     *   ["-", "18.50"] → ["-18.50"]
     *   ["18.50", "元"] → ["18.50元"]
     */
    internal fun normalizeTokens(rawTexts: List<String>): List<String> {
        val cleaned = rawTexts
            .flatMap { it.split('\n') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) return emptyList()

        val out = ArrayList<String>(cleaned.size)
        var i = 0
        while (i < cleaned.size) {
            val cur = cleaned[i]
            val next = cleaned.getOrNull(i + 1)
            val next2 = cleaned.getOrNull(i + 2)
            when {
                // ["-", "¥", "18.50"] or ["+", "￥", "88.00"]
                (cur == "-" || cur == "+") &&
                    (next == "¥" || next == "￥") &&
                    next2 != null && PURE_NUMBER_REGEX.matches(next2) -> {
                    out += "$cur$next$next2"
                    i += 3
                }
                // ["¥", "18.50"] or ["-¥", "18.50"]
                (cur == "¥" || cur == "￥" || cur == "-¥" || cur == "+¥" || cur == "-￥" || cur == "+￥") &&
                    next != null && PURE_NUMBER_REGEX.matches(next) -> {
                    out += "$cur$next"
                    i += 2
                }
                // ["-", "18.50"] or ["+", "88.00"]
                (cur == "-" || cur == "+") &&
                    next != null && PURE_NUMBER_REGEX.matches(next) -> {
                    out += "$cur$next"
                    i += 2
                }
                // ["18.50", "元"]
                PURE_NUMBER_REGEX.matches(cur) && next == "元" -> {
                    out += "${cur}元"
                    i += 2
                }
                else -> {
                    out += cur
                    i++
                }
            }
        }
        return out
    }

    private fun isLikelyChatScreen(tokens: List<String>): Boolean {
        if (tokens.any { it in CHAT_COMPOSER_MARKERS }) return true
        val hasSend = tokens.any { it == "发送" }
        val hasEmojiOrVoice = tokens.any { it == "表情" || it == "语音" || it == "相册" }
        return hasSend && hasEmojiOrVoice
    }

    // ------------------------------------------------------------ 1. 账单详情页

    private fun parseBillDetail(channel: AccountType, tokens: List<String>): ScreenParseResult? {
        val matchedAll = tokens.count { stripColon(it) in BILL_ALL_KEYS }
        val matchedStrong = tokens.count { stripColon(it) in BILL_STRONG_KEYS }
        if (matchedAll < 2 || matchedStrong < 1) return null

        val status = valueAfterAny(tokens, setOf("当前状态", "交易状态")).orEmpty()
        if (status.isNotBlank() && UNSETTLED_STATUS_KEYWORDS.any { status.contains(it) }) {
            return ScreenParseResult.Ignore
        }

        val amount = findPrimaryAmount(tokens, allowBareDecimal = true) ?: return null
        val isIncome = when (amount.sign) {
            '+' -> true
            '-' -> false
            else -> inferDirection(status, tokens)
        }
        val paymentMethod = extractPaymentMethod(tokens)
        val productName = valueAfterAny(tokens, setOf("商品", "商品说明"))
            ?.takeUnless { it == "/" || it == "-" || it == "无" }
            .orEmpty()
        val orderRef = valueAfterAny(tokens, setOf("交易单号", "订单号"))
            ?.replace(" ", "")
            ?.takeIf { ORDER_REF_REGEX.matches(it) }
            .orEmpty()
        val timeText = extractTimeText(tokens)
        val merchant = extractMerchant(tokens, amount.index, channel)

        return ScreenParseResult.Confirmed(
            channel = channel,
            pageKind = PaymentPageKind.BILL_DETAIL,
            amountCents = amount.cents,
            isIncome = isIncome,
            merchant = merchant,
            paymentMethod = paymentMethod,
            productName = productName,
            orderRef = orderRef,
            timeText = timeText,
            rawSummary = buildSummary("账单详情", merchant, amount.cents, isIncome, paymentMethod, productName),
        )
    }

    // ------------------------------------------------------------ 2. 微信 / 支付宝红包详情页

    private fun parseRedPacket(channel: AccountType, tokens: List<String>): ScreenParseResult? {
        val settledIdx = tokens.indexOfFirst { t ->
            RED_PACKET_SETTLED_ANCHORS.any { t.contains(it) }
        }
        if (settledIdx < 0) return null
        val looksLikeRedPacket = tokens.any {
            it.contains("红包") || it.contains("手气最佳") || it.contains("恭喜发财")
        }
        if (!looksLikeRedPacket) return null

        // 群红包页面下方会有「已领取 3/5个，共10.00元」，所以优先取「已存入零钱/余额」**之前**最接近的金额
        val amountBeforeSettled = findLastAmountBefore(tokens, settledIdx)
            ?: findPrimaryAmount(tokens, allowBareDecimal = true)
            ?: return null

        val sender = tokens.firstNotNullOfOrNull { t ->
            (Regex("""^(.{1,24}?)的红包$""").find(t) ?: Regex("""^(.{1,24}?)发出的红包$""").find(t))
                ?.groupValues?.get(1)?.trim()
                ?.takeIf { it.isNotEmpty() && it != "我" }
        }
        val prefix = if (channel == AccountType.ALIPAY) "支付宝红包" else "微信红包"
        val defaultMethod = if (channel == AccountType.ALIPAY) "余额" else "零钱"
        val merchant = if (!sender.isNullOrBlank()) "$prefix-$sender" else prefix
        return ScreenParseResult.Confirmed(
            channel = channel,
            pageKind = PaymentPageKind.RED_PACKET,
            amountCents = amountBeforeSettled.cents,
            isIncome = true,
            merchant = merchant,
            paymentMethod = defaultMethod,
            rawSummary = buildSummary("红包详情", merchant, amountBeforeSettled.cents, true, defaultMethod, ""),
        )
    }

    // ------------------------------------------------------------ 3. 转账详情页

    private fun parseTransferDetail(channel: AccountType, tokens: List<String>): ScreenParseResult? {
        if (tokens.any { t -> UNSETTLED_STATUS_KEYWORDS.any { t.contains(it) } }) {
            return null
        }
        val isTransferContext = tokens.any {
            it.contains("转账") || it.contains("收钱") || it.contains("收款时间") || it.contains("转账时间")
        }
        if (!isTransferContext) return null

        val incomeHit = tokens.any { t ->
            t.length <= 24 && TRANSFER_INCOME_TITLES.any { t == it || t.startsWith(it) || t.contains(it) }
        }
        val expenseHit = tokens.any { t ->
            t.length <= 24 && TRANSFER_EXPENSE_TITLES.any { t == it || t.startsWith(it) || t.contains(it) }
        }
        if (!incomeHit && !expenseHit) return null

        val amount = findPrimaryAmount(tokens, allowBareDecimal = true) ?: return null
        val isIncome = when {
            incomeHit && !expenseHit -> true
            expenseHit && !incomeHit -> false
            else -> amount.sign == '+'
        }
        val paymentMethod = extractPaymentMethod(tokens).ifBlank {
            when {
                isIncome && tokens.any { it.contains("零钱") } -> "零钱"
                isIncome && tokens.any { it.contains("余额") } -> "余额"
                else -> ""
            }
        }
        val timeText = extractTimeText(tokens)
        val rawMerchant = extractMerchant(tokens, amount.index, channel)
        val merchant = if (isGenericMerchantName(rawMerchant)) {
            if (isIncome) "收到转账" else "转出转账"
        } else {
            rawMerchant
        }

        return ScreenParseResult.Confirmed(
            channel = channel,
            pageKind = PaymentPageKind.TRANSFER_DETAIL,
            amountCents = amount.cents,
            isIncome = isIncome,
            merchant = merchant,
            paymentMethod = paymentMethod,
            timeText = timeText,
            rawSummary = buildSummary("转账详情", merchant, amount.cents, isIncome, paymentMethod, ""),
        )
    }

    // ------------------------------------------------------------ 4. 支付成功页

    private fun parsePaySuccess(channel: AccountType, tokens: List<String>): ScreenParseResult? {
        val titleIdx = tokens.indexOfFirst { t ->
            t.length <= 12 && PAY_SUCCESS_TITLES.any { t == it || t.startsWith(it) }
        }
        if (titleIdx < 0) return null

        val exactTitle = tokens[titleIdx] in PAY_SUCCESS_TITLES
        val hasSupport = tokens.any { t -> PAY_SUCCESS_SUPPORT_HINTS.any { t.contains(it) } }
        if (!exactTitle && !hasSupport) return null

        val amount = findPrimaryAmount(tokens, allowBareDecimal = true) ?: return null
        val isIncome = tokens[titleIdx].contains("收款") || amount.sign == '+'
        val merchant = extractMerchant(tokens, amount.index, channel)
        val paymentMethod = extractPaymentMethod(tokens)

        return ScreenParseResult.Confirmed(
            channel = channel,
            pageKind = PaymentPageKind.PAY_SUCCESS,
            amountCents = amount.cents,
            isIncome = isIncome,
            merchant = merchant,
            paymentMethod = paymentMethod,
            rawSummary = buildSummary("支付成功", merchant, amount.cents, isIncome, paymentMethod, ""),
        )
    }

    // ------------------------------------------------------------ 5. 收银台弹窗（阶段 A 草稿）

    private fun parseCheckoutDraft(
        channel: AccountType,
        windowClassName: String?,
        tokens: List<String>,
    ): ScreenParseResult? {
        val isKnownCashierWindow = channel == AccountType.WECHAT && isWechatCashierWindow(windowClassName)
        val hasCheckoutAnchor = tokens.any { t ->
            t.length <= 24 && CHECKOUT_ANCHORS.any { t.contains(it) }
        }
        val paymentMethod = extractPaymentMethod(tokens)
        val amount = findPrimaryAmount(tokens, allowBareDecimal = isKnownCashierWindow)
        if (!hasCheckoutAnchor && !(isKnownCashierWindow && (amount != null || paymentMethod.isNotBlank()))) {
            return null
        }

        // 如果已经在待收款/已关闭等状态，不做草稿
        if (tokens.any { t -> UNSETTLED_STATUS_KEYWORDS.any { t.contains(it) } }) return null

        val rawMerchant = extractMerchant(tokens, amount?.index ?: -1, channel)
        val merchant = if (isGenericMerchantName(rawMerchant)) "" else rawMerchant

        if ((amount == null || amount.cents <= 0L) && paymentMethod.isBlank()) return null
        if (merchant.isBlank() && paymentMethod.isBlank() && !isKnownCashierWindow) return null

        return ScreenParseResult.Draft(
            channel = channel,
            amountCents = amount?.cents ?: 0L,
            merchant = merchant,
            paymentMethod = paymentMethod,
            summary = buildSummary("收银台草稿", merchant.ifBlank { "待确认商户" }, amount?.cents ?: 0L, false, paymentMethod, ""),
        )
    }

    // ------------------------------------------------------------ 字段提取工具

    private data class AmountMatch(val cents: Long, val sign: Char?, val index: Int)

    private fun findPrimaryAmount(tokens: List<String>, allowBareDecimal: Boolean): AmountMatch? {
        // 第一优先：带 ¥ / ￥ 的非优惠金额
        for ((idx, t) in tokens.withIndex()) {
            if (isDiscountToken(t, tokens.getOrNull(idx - 1))) continue
            val m = CURRENCY_AMOUNT_REGEX.find(t) ?: continue
            val cents = yuanToCents(m.groupValues[2]) ?: continue
            if (cents > 0L) {
                return AmountMatch(cents, m.groupValues[1].firstOrNull(), idx)
            }
        }
        // 第二优先：带符号的独立数字（如账单详情 "-18.50" / "+88.00"）
        for ((idx, t) in tokens.withIndex()) {
            if (isDiscountToken(t, tokens.getOrNull(idx - 1))) continue
            val m = SIGNED_NUMBER_REGEX.find(t) ?: continue
            val cents = yuanToCents(m.groupValues[2]) ?: continue
            if (cents > 0L) {
                return AmountMatch(cents, m.groupValues[1].firstOrNull(), idx)
            }
        }
        // 第三优先：带「元」的金额
        for ((idx, t) in tokens.withIndex()) {
            if (isDiscountToken(t, tokens.getOrNull(idx - 1))) continue
            // 跳过「共10.00元」「已领取 3/5个，共10.00元」这种群汇总
            if (t.contains("共") && t.contains("个")) continue
            val m = YUAN_AMOUNT_REGEX.find(t) ?: continue
            val cents = yuanToCents(m.groupValues[2]) ?: continue
            if (cents > 0L) {
                return AmountMatch(cents, m.groupValues[1].firstOrNull(), idx)
            }
        }
        if (!allowBareDecimal) return null
        // 第四优先：独立两位小数（如 "18.50"）
        for ((idx, t) in tokens.withIndex()) {
            if (isDiscountToken(t, tokens.getOrNull(idx - 1))) continue
            val m = STANDALONE_DECIMAL_REGEX.find(t) ?: continue
            val cents = yuanToCents(m.groupValues[2]) ?: continue
            if (cents > 0L) {
                return AmountMatch(cents, m.groupValues[1].firstOrNull(), idx)
            }
        }
        return null
    }

    private fun findLastAmountBefore(tokens: List<String>, beforeIndex: Int): AmountMatch? {
        for (idx in (beforeIndex - 1) downTo 0) {
            val t = tokens[idx]
            if (isDiscountToken(t, tokens.getOrNull(idx - 1))) continue
            val m = CURRENCY_AMOUNT_REGEX.find(t)
                ?: YUAN_AMOUNT_REGEX.find(t)
                ?: STANDALONE_DECIMAL_REGEX.find(t)
                ?: continue
            val cents = yuanToCents(m.groupValues[2]) ?: continue
            if (cents > 0L) return AmountMatch(cents, m.groupValues[1].firstOrNull(), idx)
        }
        return null
    }

    private fun isDiscountToken(token: String, prevToken: String?): Boolean {
        if (DISCOUNT_CONTEXT_KEYWORDS.any { token.contains(it) }) return true
        if (prevToken != null && prevToken.length <= 10 &&
            DISCOUNT_CONTEXT_KEYWORDS.any { prevToken.contains(it) }
        ) {
            return true
        }
        return false
    }

    internal fun extractPaymentMethod(tokens: List<String>): String {
        // 1. 显式键值行：「付款方式」→ 下一项
        valueAfterAny(tokens, PAYMENT_METHOD_LABELS)?.let { raw ->
            val cleaned = cleanPaymentMethod(raw)
            if (cleaned.isNotBlank()) return cleaned
        }
        // 2. 同行内联：「付款方式：招商银行储蓄卡(1234)」
        for (t in tokens) {
            val m = PAYMENT_METHOD_INLINE_REGEX.find(t) ?: continue
            val cleaned = cleanPaymentMethod(m.groupValues[1])
            if (cleaned.isNotBlank()) return cleaned
        }
        // 3. 直接命中常见支付工具（跳过太长的广告/说明文案）
        for (t in tokens) {
            if (t.length > 36) continue
            if (t.contains("已存入") || t.contains("零钱明细") || t.contains("免费提现")) continue
            val m = PAYMENT_INSTRUMENT_REGEX.find(t) ?: continue
            val cleaned = cleanPaymentMethod(m.value)
            if (cleaned.isNotBlank()) return cleaned
        }
        return ""
    }

    private fun cleanPaymentMethod(raw: String): String {
        val trimmed = raw
            .replace("优先使用", "")
            .replace("更换", "")
            .replace(">", "")
            .trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed in setOf("修改", "选择", "管理", "查看", "详情", "使用", "付款方式", "支付方式")) return ""
        // 如果包含具体工具名，优先截出干净的支付工具部分
        PAYMENT_INSTRUMENT_REGEX.find(trimmed)?.let { return it.value }
        return trimmed.take(28)
    }

    internal fun extractMerchant(tokens: List<String>, amountIndex: Int, channel: AccountType): String {
        // 1. 显式键值行：「商户全称」「收款方」「交易对方」
        valueAfterAny(tokens, MERCHANT_LABELS)?.let { v ->
            val cleaned = cleanMerchantCandidate(v)
            if (cleaned.isNotBlank()) return cleaned
        }
        // 2. 内联模式：优先提取免密/自动扣款长句及「向 XX 付款」「付款给 XX」「XX的红包」
        for (t in tokens) {
            PaymentNotificationParser.extractPasswordlessMerchant(t)?.let { extracted ->
                val cleaned = cleanMerchantCandidate(extracted)
                if (cleaned.isNotBlank()) return cleaned
            }
            for (p in MERCHANT_INLINE_PATTERNS) {
                val found = p.find(t)?.groupValues?.get(1)?.trim().orEmpty()
                val cleaned = cleanMerchantCandidate(found)
                if (cleaned.isNotBlank()) return cleaned
            }
        }
        // 3. 位置启发：主金额**上方**紧邻的非噪音短文本（微信/支付宝收银台、成功页、账单详情页通用规律）
        if (amountIndex > 0) {
            for (idx in (amountIndex - 1) downTo maxOf(0, amountIndex - 4)) {
                val cleaned = cleanMerchantCandidate(tokens[idx])
                if (cleaned.isNotBlank()) return cleaned
            }
        }
        // 4. 兜底：成功页上金额下方 1~2 位
        if (amountIndex >= 0) {
            for (idx in (amountIndex + 1)..minOf(tokens.lastIndex, amountIndex + 2)) {
                val cleaned = cleanMerchantCandidate(tokens[idx])
                if (cleaned.isNotBlank()) return cleaned
            }
        }
        return when (channel) {
            AccountType.WECHAT -> "微信支付"
            AccountType.ALIPAY -> "支付宝"
            else -> "未知商户"
        }
    }

    private fun cleanMerchantCandidate(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val s = PaymentNotificationParser.sanitizeMerchantName(trimmed)
        if (s.length < 2 || s.length > 32) return ""
        if (s in MERCHANT_NOISE_EXACT) return ""
        if (MERCHANT_NOISE_PREFIXES.any { s.startsWith(it) }) return ""
        if (stripColon(s) in BILL_ALL_KEYS) return ""
        if (CURRENCY_AMOUNT_REGEX.containsMatchIn(s) || YUAN_AMOUNT_REGEX.containsMatchIn(s)) return ""
        if (PURE_NUMBER_REGEX.matches(s) || STANDALONE_DECIMAL_REGEX.matches(s)) return ""
        if (TIME_REGEX.containsMatchIn(s)) return ""
        if (PAYMENT_INSTRUMENT_REGEX.matches(s)) return ""
        return s
    }

    private fun extractTimeText(tokens: List<String>): String {
        val timeKeys = setOf("支付时间", "创建时间", "交易时间", "付款时间", "转账时间", "收款时间")
        valueAfterAny(tokens, timeKeys)?.let { raw ->
            TIME_REGEX.find(raw)?.let { return normalizeChineseDateTime(it.value) }
        }
        for (t in tokens) {
            TIME_REGEX.find(t)?.let { return normalizeChineseDateTime(it.value) }
        }
        return ""
    }

    private fun normalizeChineseDateTime(raw: String): String {
        val normalized = raw
            .replace('年', '-')
            .replace('月', '-')
            .replace("日", "")
            .replace('/', '-')
            .trim()
        val parts = normalized.split(Regex("""\s+"""))
        if (parts.size != 2) return normalized
        val dateParts = parts[0].split('-')
        if (dateParts.size != 3) return normalized
        val y = dateParts[0]
        val m = dateParts[1].padStart(2, '0')
        val d = dateParts[2].padStart(2, '0')
        val timeParts = parts[1].split(':')
        val hh = timeParts.getOrElse(0) { "00" }.padStart(2, '0')
        val mm = timeParts.getOrElse(1) { "00" }.padStart(2, '0')
        val ss = timeParts.getOrElse(2) { "00" }.padStart(2, '0')
        return "$y-$m-$d $hh:$mm:$ss"
    }

    private fun valueAfterAny(tokens: List<String>, labels: Set<String>): String? {
        for (i in tokens.indices) {
            val t = tokens[i]
            // 同行「键：值」
            val colonIdx = t.indexOfFirst { it == '：' || it == ':' }
            if (colonIdx > 0) {
                val k = t.substring(0, colonIdx).trim()
                val v = t.substring(colonIdx + 1).trim()
                if (k in labels && v.isNotEmpty()) return v
            }
            // 跨节点「键」→ 下一项「值」
            if (stripColon(t) in labels) {
                for (j in (i + 1)..minOf(tokens.lastIndex, i + 2)) {
                    val candidate = tokens[j].trim()
                    if (candidate.isEmpty() || candidate == ">" || candidate == "更换") continue
                    if (stripColon(candidate) in BILL_ALL_KEYS) break
                    return candidate
                }
            }
        }
        return null
    }

    private fun inferDirection(status: String, tokens: List<String>): Boolean {
        val joined = status + " " + tokens.take(6).joinToString(" ")
        if (joined.contains("已存入零钱") || joined.contains("已收钱") ||
            joined.contains("已收款") || joined.contains("退款") || joined.contains("收入")
        ) {
            return true
        }
        return false
    }

    private fun stripColon(s: String): String = s.trimEnd('：', ':').trim()

    private fun isGenericMerchantName(name: String): Boolean =
        name.isBlank() || name in setOf("微信支付", "支付宝", "未知商户", "商户消费")

    private fun yuanToCents(raw: String): Long? = runCatching {
        val parts = raw.split('.')
        val yuan = parts[0].toLongOrNull() ?: return@runCatching null
        val frac = parts.getOrNull(1)?.padEnd(2, '0')?.take(2)?.toLongOrNull() ?: 0L
        yuan * 100L + frac
    }.getOrNull()

    private fun buildSummary(
        tag: String,
        merchant: String,
        amountCents: Long,
        isIncome: Boolean,
        paymentMethod: String,
        productName: String,
    ): String = buildString {
        append(tag)
        if (amountCents > 0L) {
            append(' ').append(if (isIncome) "+" else "-").append("%.2f".format(amountCents / 100.0))
        }
        if (merchant.isNotBlank()) append(" · ").append(merchant)
        if (productName.isNotBlank()) append(" · ").append(productName)
        if (paymentMethod.isNotBlank()) append(" · 付款方式：").append(paymentMethod)
    }
}
