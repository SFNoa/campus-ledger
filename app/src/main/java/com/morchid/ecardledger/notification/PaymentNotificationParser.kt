package com.morchid.ecardledger.notification

import com.morchid.ecardledger.data.AccountType

/** 解析出来的一笔支付 */
data class ParsedPayment(
    val accountType: AccountType,
    val amountCents: Long,
    val isIncome: Boolean,
    val merchant: String,
    val rawText: String,
    val confidence: Confidence,
) {
    enum class Confidence { HIGH, LOW }
}

/**
 * 一条通知的解析结果。
 *
 * **三态是必需的**，不能只有「解析成功 / null」两种：
 * 老实现把「解析不出来」和「跟支付无关」混为一谈，于是
 * **每一条微信聊天消息都被存成了一笔「待确认」账目**（真机反馈的问题）。
 */
sealed interface NotificationParse {

    /** 跟支付无关（聊天消息、广告、验证码…）—— **什么都不记** */
    data object Ignore : NotificationParse

    /**
     * 像是支付通知，但金额没认出来 → 存成「待确认」，让用户补。
     * 比如微信的「[转账]」「[微信红包]」通知**本身不带金额**。
     */
    data class NeedsReview(
        val accountType: AccountType,
        val rawText: String,
        val reason: String,
    ) : NotificationParse

    /** 认出来了 */
    data class Parsed(val payment: ParsedPayment) : NotificationParse

    /**
     * 一条通知里有多笔支付。
     *
     * 微信会把多条支付通知合并成一条 `[3条]` 摘要（真机反馈：只记了第一笔，
     * 后面带 `[3条]` 的全被丢了）。这种要拆开逐笔入账，不能只取第一笔。
     */
    data class ParsedMany(val payments: List<ParsedPayment>) : NotificationParse
}

/**
 * 微信/支付宝通知解析。
 *
 * ## 判定顺序（**发送方优先**，这是真机反馈纠正过来的）
 *
 * 用户的原话：「一般消息会有昵称，而支付的消息会有微信支付字样，不能通过这些差别先筛一道吗」
 * —— 完全正确。聊天通知和支付通知在**通知结构**上就是两类东西：
 *
 * | | 标题（发送方） | 正文 |
 * |---|---|---|
 * | 聊天消息 | 联系人昵称 / 群名 | 消息内容 |
 * | 微信支付 | 微信支付 | 已支付¥25.50 |
 *
 * 所以顺序是：
 *  1. 命中忽略词 → [NotificationParse.Ignore]
 *  2. 命中「[转账]/[微信红包]」这类系统标记 → [NotificationParse.NeedsReview]（这类通知不带金额）
 *  3. **发送方在白名单里**，或正文含平台特有措辞（已支付/支付凭证/收款到账…）
 *     → 才去解析金额；解析不出金额也算 [NotificationParse.NeedsReview]
 *  4. 其余一律 [NotificationParse.Ignore] —— **聊天消息在第 3 步就被挡掉了**
 *
 * 白名单可以由用户增删（见 `LedgerRepository.senders()`），
 * 因为**没人能凭空知道每个微信版本把支付通知的标题写成什么** ——
 * 配合「通知诊断」页，看到真实标题就能一键加入白名单。
 */
object PaymentNotificationParser {

    /** 支持的通知来源；接入更多渠道往这里加 */
    val SUPPORTED_PACKAGES: Map<String, AccountType> = mapOf(
        "com.tencent.mm" to AccountType.WECHAT,
        "com.eg.android.AlipayGphone" to AccountType.ALIPAY,
    )

    fun channelOf(packageName: String?): AccountType? = SUPPORTED_PACKAGES[packageName ?: ""]

    // ------------------------------------------------------------ 发送方白名单

    /** 预置的支付通知发送方（标题里出现即认为是支付通知） */
    val DEFAULT_SENDERS: List<String> = listOf(
        "微信支付",
        "微信收款助手",
        "微信支付凭证",
        "支付宝支付",
        // 注意：「支付宝」**故意不在这里**。
        // 它是 App 名字，不是发送方标记 —— 支付宝所有通知的标题都带这两个字。
        // 放进来之后整个支付宝的通知都被当成"可信支付来源"，正文里随便一个数字
        // 就会被记成一笔账（真机反馈：支付宝的通知几乎全被抓了）。
        // 支付宝的支付改为**内容驱动**：正文出现支付措辞（见 PLATFORM_PHRASES）才算，
        // 而且支付宝没有聊天场景，措辞 + 金额 + 方向齐全时直接认定为确定收支。
    )

    /**
     * 平台特有措辞：即使标题不是白名单里的发送方，正文出现这些也认为是支付。
     * 这是防御性的第二道 —— 有些版本可能不在标题里写「微信支付」。
     * 这些词在日常聊天里几乎不会出现（不像「转账」「收款」那样随便就说）。
     *
     * 真机反馈补充：**微信退款**和**支付宝支出**当时认不出金额，原因有两个 ——
     *  a. 它们的标题不是白名单里的发送方，而正文只写了「N 元」（没有 ¥ 符号），
     *     老规则只允许「发送方可信」时才认这种写法 → 只能落成待确认；
     *  b. 退款通知常写的「退款到账」「原路退回」当时不在措辞表里 → 整条被忽略。
     * 现在两条都补上了，并且这类只靠措辞认出来的会标成**待确认**让用户核对一遍。
     */
    private val PLATFORM_PHRASES = listOf(
        "支付成功", "付款成功", "已支付", "已付款", "实付款", "支付凭证", "交易成功", "扣款成功",
        "已扣款", "已扣费", "扣费", "消费成功", "收款到账", "已收款", "退款成功", "已退款", "微信支付凭证", "交易提醒",
        "退款到账", "退款", "已退", "退回", "原路退",
        "免密/自动扣款", "免密/自动扣费", "免密/自", "免密支付", "自动扣款", "自动扣费", "委托代扣",
        "转账成功", "向你转账", "给你转账", "收到一笔", "收到转账", "已存入余额", "已存入零钱", "红包已存入",
    )

    /** 微信系统生成的、但**不带金额**的标记（红包/转账通知就是这样） */
    private val AMOUNTLESS_MARKERS = listOf(
        "[转账]", "[微信红包]", "[红包]", "转账待收款", "待收款", "已被退还",
    )

    /**
     * 通知**类型**词：不管来源多可信，这些都不是一笔钱。
     * 支付宝会在「支付宝」这个标题下发登录提醒 —— 标题可信不代表内容是一笔支付。
     */
    private val IGNORE_ALWAYS = listOf(
        "余额提醒", "账单提醒", "还款提醒", "安全提醒", "登录提醒", "身份验证", "验证码",
    )

    /**
     * 非交易类服务状态通知（如「微信支付 你已开通一项自动续费服务」）。
     * 标题虽然是可信的「微信支付」，但本身不涉及扣款；仅在无金额时忽略，
     * 避免把「自动续费扣款成功 ¥15.00」这类真正扣款误杀。
     */
    private val NON_TRANSACTION_SERVICE_PHRASES = listOf(
        "自动续费服务",
        "开通一项自动续费",
        "开通自动续费",
        "关闭自动续费",
        "取消自动续费",
        "开通自动扣款",
        "关闭自动扣款",
        "取消自动扣款",
        "自动扣款已开通",
        "自动扣款已关闭",
        "已开通免密",
        "开通免密",
        "免密支付已开通",
        "免密支付已关闭",
        "已关闭免密",
        "关闭免密",
        "取消免密",
        "签约成功",
        "解约成功",
        "开通服务",
        "关闭服务",
        "授权成功",
    )

    /**
     * 「可能出现在支付通知正文里」的词 —— **只在来源不可信时**才用来过滤。
     *
     * 真机反馈：微信支付的通知常写「已优惠 ¥1.00」，老规则命中「优惠」就把整条通知丢了，
     * 表现就是「有的微信/支付宝支付金额读不出来」。所以这些词不能一见就杀。
     */
    private val IGNORE_WHEN_UNTRUSTED = listOf("优惠", "红包封面", "更新", "版本")

    // ------------------------------------------------------------ 金额

    /** 强金额写法：带 ¥ 符号，支付通知都用这种 */
    private val STRONG_AMOUNT_PATTERNS = listOf(
        Regex("""[¥￥]\s*(\d{1,9}(?:\.\d{1,2})?)"""),
        Regex("""人民币\s*(\d{1,9}(?:\.\d{1,2})?)"""),
    )

    /** 弱金额写法：「N 元」。聊天里太常见，只在发送方可信时才采信 */
    private val WEAK_AMOUNT_PATTERNS = listOf(
        Regex("""(\d{1,9}(?:\.\d{1,2})?)\s*元"""),
        Regex("""金额[：:]\s*(\d{1,9}(?:\.\d{1,2})?)"""),
    )

    /** 最弱：正文里单独一个「12.00」。只在来源可信时兜底用 */
    private val BARE_AMOUNT_PATTERN = Regex("""(?:^|[\s，,。:：])(\d{1,9}\.\d{2})(?=$|[\s，,。])""")

    /**
     * 优惠类金额：「已优惠 2.00 元」「立减 5 元」。
     *
     * 这类数字出现在支付通知里，但**不是实付金额**。
     * 真机样本：「支付成功 已优惠 2.00 元，实际支付 18.50 元」——
     * 取第一个金额会记成 2.00，所以提取前先把它们剔掉。
     * 只影响金额提取，原文照旧保留。
     */
    private val DISCOUNT_AMOUNT_PATTERNS = listOf(
        Regex("""(?:已优惠|优惠|立减|减免|折扣|满减)[:：\s]*[¥￥]?\s*\d{1,9}(?:\.\d{1,2})?\s*元?"""),
    )

    private fun stripDiscountAmounts(text: String): String =
        DISCOUNT_AMOUNT_PATTERNS.fold(text) { acc, pattern -> pattern.replace(acc, " ") }

    // ------------------------------------------------------------ 商户

    private val MERCHANT_PATTERNS = listOf(
        Regex("""([^\s，,。:：]{1,24}?)\s*(?:向你|给你)转账"""),
        Regex("""领取了\s*([^\s，,。:：]{1,24}?)\s*的红包"""),
        Regex("""向\s*[「“"']?([^「」“”"',，。;；]{1,30}?)[」”"']?\s*(?:付款|支付|转账)"""),
        Regex("""在\s*[「“"']?([^「”"',，。;；]{1,30}?)[」”"']?\s*(?:消费|付款|支付)"""),
        Regex("""[「“]([^」”]{1,30})[」”]\s*(?:付款|支付|消费)"""),
        Regex("""(?:商户全称|商户名称|收款方名称|收款方|交易对方|商户|商家)\s*[：:]\s*([^\s，,。;；¥￥]{2,32})"""),
    )

    // ------------------------------------------------------------ 商户名清洗（免密/自动扣款长句）

    /** 通知标题/系统前缀（仅用于剥离免密长句前导标题，不影响独立品牌名如「微信支付」「支付宝」） */
    private val LEADING_CHANNEL_PREFIX_REGEX = Regex(
        """^(?:微信支付凭证|微信收款助手|微信支付|支付宝支付|支付宝|交易提醒|交易通知|服务提醒|服务通知|扣款通知|扣款提醒|支付助手)\s*[：:\s]\s*(?=\S)""",
    )

    /** 常见商户字段前缀（如「商户：XX」「收款方：XX」「付款给XX」） */
    private val LEADING_MERCHANT_LABEL_REGEX = Regex(
        """^(?:(?:商户全称|商户名称|收款方名称|收款方|交易对方|商户|商家)\s*[：:]\s*|(?:付款给|支付给|转账给)\s*)(?=\S)""",
    )

    /**
     * 免密 / 自动扣款 / 代扣类通知或页面长句提取规则。
     * 注意顺序：优先匹配「…向<商户>付款」，避免「支付宝免密支付向滴滴出行付款」被后缀规则误截成「支付宝」。
     */
    private val PASSWORDLESS_TO_MERCHANT_WITH_PREFIX_REGEX = Regex(
        """^(?:(?:微信支付|支付宝|微信)\s*[：:]?\s*(?:免密/?自动扣款|免密/?自动扣费|免密支付|自动扣款|自动扣费|委托代扣|代扣)?|(?:免密/?自动扣款|免密/?自动扣费|免密支付|自动扣款|自动扣费|委托代扣|代扣))\s*向\s*[「『“‘"'【]?(.+?)[」』”’"'】]?\s*(?:付款|支付|扣款|扣费)(?:\s*(?:成功|完成)?\s*[¥￥]?\s*\d|[\s，,。！!….]|$).*$""",
    )

    private val PASSWORDLESS_TO_MERCHANT_DIRECT_REGEX = Regex(
        """^向\s*(?:[「『“‘"'【](.+?)[」』”’"'】]\s*(?:付款|支付|扣款|扣费)(?:\s*(?:成功|完成)?\s*[¥￥]?\s*\d|[\s，,。！!….]|$)|(.+?)\s*(?:付款|支付|扣款|扣费)\s*(?:成功|完成)?\s*[¥￥]?\s*\d).*$""",
    )

    private val PASSWORDLESS_HAS_ONE_REGEX = Regex(
        """^(?:您的账户在|你的账户在|您在|你在|您于|你于|在)?\s*[「『“‘"'【]?(.+?)[」』”’"'】]?\s*[：:]?\s*有一笔\s*[¥￥]?\s*\d+(?:\.\d{1,2})?\s*元?\s*的?\s*(?:免密|自动扣款|自动扣费|自动续费|自动|代扣|扣款|扣费|支付|消费|支出|免(?:\.{2,}|…+)|自(?:\.{2,}|…+)|\.{2,}|…+).*$""",
    )

    private val PASSWORDLESS_SUFFIX_REGEX = Regex(
        """^(?:您的账户在|你的账户在|您在|你在|您于|你于|在)?\s*[「『“‘"'【]?(.+?)[」』”’"'】]?\s*[：:\-—·的]?\s*(?:免密/?自动扣款|免密/?自动扣费|免密/?自(?:\.{2,}|…+)|免密支付|免密扣款|自动续费扣款|自动续费扣费|自动续费|自动扣款|自动扣费|委托代扣|代扣).*$""",
    )

    /** 截断省略号后缀（仅去除 2 个及以上连续点或省略号，不误伤 Inc. / A.O.） */
    private val TRAILING_TRUNCATION_REGEX = Regex("""(?:\.{2,}|…+)\s*$""")

    private val MULTI_WHITESPACE_REGEX = Regex("""\s+""")

    private val SENTENCE_SPLIT_REGEX = Regex("""[，,。;；\n]+""")

    private val EDGE_QUOTE_CHARS = charArrayOf('「', '」', '『', '』', '“', '”', '‘', '’', '"', '\'', '【', '】')

    /** 从免密/自动扣款长句中截出的人称代词、系统文案或泛称不是有效商户实体 */
    private val INVALID_EXTRACTED_MERCHANTS = setOf(
        "你", "您", "我", "你的", "您的", "我的", "本人", "用户", "您的账户", "你的账户", "账户", "本账户", "该账户",
        "微信", "微信支付", "微信支付凭证", "微信收款助手", "支付宝", "支付宝支付", "财付通",
        "零钱", "零钱通", "余额", "余额宝", "账户余额", "花呗", "银行卡", "储蓄卡", "信用卡",
        "优先使用", "选择", "使用", "本单使用", "本次使用", "默认使用",
        "已开通", "开通", "开启", "已开启", "关闭", "已关闭", "取消", "已取消",
        "支持", "已支持", "管理", "设置", "签约", "解约",
        "小额", "极速", "刷脸", "指纹", "一键",
        "商户", "商家", "收款方", "交易对方", "服务", "自动", "免密", "扣款", "扣费", "支付", "付款", "交易", "账单", "订单",
        "本笔", "该笔", "此笔", "本次", "本单", "系统", "平台", "已", "您已", "你已", "已为您", "已为你", "为您", "为你",
    )

    private val INVALID_EXTRACTED_PREFIXES = listOf(
        "已为您", "已为你", "为您", "为你", "您已", "你已",
        "已开通", "已开启", "已关闭", "已取消",
        "开通", "开启", "关闭", "取消",
        "优先使用", "请使用", "点击", "查看", "管理", "如已", "如需", "若需",
    )

    /**
     * 渠道品牌词要先剔掉再判断方向。
     * 「微信支付」四个字里含「支付」，不剔除的话所有微信通知都会被判成支出。
     */
    private val BRAND_TOKENS = listOf("微信支付", "支付宝", "微信", "Alipay", "WeChat", "alipay")

    private fun stripBrands(text: String): String {
        var result = text
        BRAND_TOKENS.forEach { result = result.replace(it, " ") }
        return result
    }

    /**
     * 微信里"聊天几乎不会出现"的强支付词。
     *
     * 微信的聊天和支付共用同一个渠道，标题是联系人昵称时（正常聊天）必须挡住；
     * 但真实支付通知的标题偶尔也不是白名单里的字样（真机样本：「服务提醒 / 退款到账 19.90元」）。
     * 这类正文只有支付系统会写，可以放心放行。
     */
    private val WECHAT_STRONG_PHRASES = listOf(
        "已扣费", "扣费", "微信支付凭证", "退款到账", "已退款", "已支付", "收款到账",
    )

    /** 微信群聊合并消息的铁证：正文以 `[4条]` 这种开头 */
    private val MERGED_MESSAGE_PREFIX = Regex("""^\[\d+\s*条\]""")

    // ------------------------------------------------------------ 入口

    /**
     * @param senders 发送方白名单；调用方从仓库取（用户可增删）。不传则用预置的。
     */
    fun parse(
        packageName: String?,
        title: String?,
        text: String?,
        senders: Collection<String> = DEFAULT_SENDERS,
        channelId: String? = null,
        channels: Collection<String> = emptyList(),
    ): NotificationParse {
        val channel = channelOf(packageName) ?: return NotificationParse.Ignore
        val body = listOfNotNull(title, text).joinToString(" ").trim()
        if (body.isEmpty()) return NotificationParse.Ignore

        // 合并通知（正文以 `[N条]` 开头）：微信会把**多条支付通知**合成一条摘要，
        // 里面可能有好几笔钱。不能整条忽略（那会漏记），要拆开逐笔解析。
        // ⚠️ 也不能按渠道过滤聊天：微信的 `message_channel_new_id` 里既有聊天也有支付
        // （真机样本：「标题：微信支付 / 正文：已扣费￥35.28」就走这个渠道）。
        if (MERGED_MESSAGE_PREFIX.containsMatchIn(text.orEmpty().trim())) {
            return parseMerged(channel, title, text.orEmpty(), senders)
        }

        // 先判断来源可不可信 —— 后面几条规则都取决于它
        // 只认标题。渠道白名单在这里**故意不用**：
        // 微信的聊天和支付共用 `message_channel_new_id`，一旦把渠道加进白名单，
        // 整个聊天渠道的消息都会变成"可信来源"，每条聊天都记成一笔待确认（真机踩过）。
        val senderTrusted = isTrustedSender(title, senders)
        val platformPhrase = PLATFORM_PHRASES.any { body.contains(it) }

        // 通知类型词：不管来源多可信都不是钱（支付宝会在「支付宝」标题下发登录提醒）
        if (IGNORE_ALWAYS.any { body.contains(it) }) return NotificationParse.Ignore

        // 开通/关闭自动续费、免密签约等非交易服务提醒：无金额时直接忽略，绝不生成 0 元待确认
        if (NON_TRANSACTION_SERVICE_PHRASES.any { body.contains(it) } &&
            extractAmountCents(stripDiscountAmounts(body), allowWeakPatterns = true, allowBareNumber = true) == null
        ) {
            return NotificationParse.Ignore
        }

        // 忽略词**只在来源不可信时生效**：它们是用来挡聊天/广告的。
        // 真机反馈：微信支付的通知里常写「已优惠 ¥1.00」，老规则命中「优惠」把整条通知丢了，
        // 表现就是「有的微信/支付宝支付金额读不出来」。
        // 命中支付措辞的一律不拦 —— 那已经是确认的支付了（比如支付宝的「支付成功，已优惠2元」）。
        if (!senderTrusted && !platformPhrase && IGNORE_WHEN_UNTRUSTED.any { body.contains(it) }) {
            return NotificationParse.Ignore
        }

        // 红包/转账：系统标记，不带金额，记成待确认让用户补
        if (AMOUNTLESS_MARKERS.any { body.contains(it) }) {
            return NotificationParse.NeedsReview(
                accountType = channel,
                rawText = body,
                reason = "这类通知（红包/转账）本身不带金额，需要你手动补上",
            )
        }

        // **发送方优先的硬门槛**：标题不是支付发送方、正文也没有平台措辞 → 直接忽略。
        if (!senderTrusted && !platformPhrase) return NotificationParse.Ignore

        // 微信额外加一道：**标题必须可信**。
        // 微信的聊天和支付共用 `message_channel_new_id`，渠道分不开；而聊天里也会写
        // 「我支付成功了，50 元转你了」，正文措辞同样不可靠。
        // 唯一稳的判据是标题：聊天是联系人昵称，支付是「微信支付」这类固定字样。
        // 支付宝没有聊天场景，不受这条限制（它的支付通知标题很杂）。
        if (channel == AccountType.WECHAT && !senderTrusted &&
            WECHAT_STRONG_PHRASES.none { body.contains(it) }
        ) {
            return NotificationParse.Ignore
        }

        val payment = buildPayment(channel, body, senderTrusted)
        if (payment == null) {
            return NotificationParse.NeedsReview(
                accountType = channel,
                rawText = body,
                reason = "没能自动识别金额，需要你手动补上",
            )
        }
        return NotificationParse.Parsed(payment)
    }

    /**
     * 从一段已经通过来源/措辞门槛的文本里提取一笔支付。
     * 金额认不出返回 null（单条路径会落成待确认，合并路径会跳过这一段）。
     */
    private fun buildPayment(
        channel: AccountType,
        body: String,
        senderTrusted: Boolean,
    ): ParsedPayment? {
        val platformPhrase = PLATFORM_PHRASES.any { body.contains(it) }
        val amountCents = extractAmountCents(
            // 先剔掉优惠金额，否则「已优惠 2.00 元，实际支付 18.50 元」会记成 2.00
            stripDiscountAmounts(body),
            allowWeakPatterns = true,
            allowBareNumber = senderTrusted || platformPhrase,
        )
        if (amountCents == null || amountCents <= 0L) return null
        val direction = detectDirection(body)
        // 能走到这里的都不是聊天（聊天在来源门槛就被挡了）。
        // 金额 + 方向齐全就是确定收支，直接入账，不再降级成待确认。
        return ParsedPayment(
            accountType = channel,
            amountCents = amountCents,
            isIncome = direction == true,
            merchant = extractMerchant(body, channel),
            rawText = body,
            confidence = if (direction != null) ParsedPayment.Confidence.HIGH else ParsedPayment.Confidence.LOW,
        )
    }

    /**
     * 解析合并通知（`[N条]` 摘要）：拆成多段，逐笔提取。
     *
     * 微信的聊天合并和支付合并都长这样，靠标题区分：
     * 标题是「微信支付」这类可信发送方 → 支付合并，拆开入账；
     * 标题是联系人昵称又没有强支付词 → 聊天合并，忽略。
     */
    private fun parseMerged(
        channel: AccountType,
        title: String?,
        text: String,
        senders: Collection<String>,
    ): NotificationParse {
        val senderTrusted = isTrustedSender(title, senders)
        if (channel == AccountType.WECHAT && !senderTrusted &&
            WECHAT_STRONG_PHRASES.none { text.contains(it) }
        ) {
            return NotificationParse.Ignore
        }
        val payments = splitMerged(text, senders).mapNotNull { seg ->
            val body = listOfNotNull(title, seg).joinToString(" ").trim()
            buildPayment(channel, body, senderTrusted)
        }
        return when {
            payments.isEmpty() -> NotificationParse.Ignore
            payments.size == 1 -> NotificationParse.Parsed(payments.first())
            else -> NotificationParse.ParsedMany(payments)
        }
    }

    /**
     * 把合并通知的正文拆成"每笔一段"。
     *
     * 优先按发送方名切（微信合并通知每条都重复发送方，如「微信支付：已扣费￥X」）；
     * 切不开就按金额切兜底 —— 方向词（已扣费/收款到账…）在金额前面，会随段一起带上。
     */
    private fun splitMerged(text: String, senders: Collection<String>): List<String> {
        val stripped = MERGED_MESSAGE_PREFIX.replace(text.trim(), "").trim()
        if (stripped.isEmpty()) return emptyList()

        val senderAlt = senders.filter { it.isNotBlank() }.joinToString("|") { Regex.escape(it) }
        if (senderAlt.isNotEmpty()) {
            val bySender = stripped.split(Regex("(?:$senderAlt)\\s*[：:]?\\s*"))
                .map { it.trim() }.filter { it.isNotEmpty() }
            if (bySender.size > 1) return bySender
        }

        val amounts = STRONG_AMOUNT_PATTERNS
            .flatMap { p -> p.findAll(stripped).toList() }
            .distinctBy { it.range.first }
            .sortedBy { it.range.first }
        if (amounts.size <= 1) return listOf(stripped)
        val segs = mutableListOf<String>()
        var prevEnd = 0
        for (m in amounts) {
            val end = m.range.last + 1
            if (end > prevEnd) {
                segs += stripped.substring(prevEnd, end).trim()
                prevEnd = end
            }
        }
        return segs.filter { it.isNotEmpty() }
    }

    // ------------------------------------------------------------ 内部实现

    /** 标题里是否出现了白名单中的发送方 */
    internal fun isTrustedSender(title: String?, senders: Collection<String>): Boolean {
        val t = title.orEmpty()
        if (t.isBlank()) return false
        return senders.any { it.isNotBlank() && t.contains(it) }
    }

    /**
     * 渠道是否在白名单里。
     *
     * 比标题更硬的结构性信号：微信支付的通知走独立渠道，和聊天消息不是一个渠道。
     * 精确匹配 —— 渠道 id 是 `channel_id` 这种稳定标识，做包含匹配反而会误伤。
     */
    internal fun isTrustedChannel(channelId: String?, channels: Collection<String>): Boolean {
        val id = channelId.orEmpty().trim()
        if (id.isEmpty()) return false
        return channels.any { it.isNotBlank() && it.trim().equals(id, ignoreCase = true) }
    }

    internal fun extractAmountCents(
        text: String,
        allowWeakPatterns: Boolean = true,
        /** 来源可信时才允许「正文里孤零零一个 12.00」这种写法 */
        allowBareNumber: Boolean = false,
    ): Long? {
        for (pattern in STRONG_AMOUNT_PATTERNS) {
            val cents = pattern.find(text)?.groupValues?.get(1)?.let { yuanToCents(it) }
            if (cents != null && cents > 0L) return cents
        }
        if (!allowWeakPatterns) return null
        for (pattern in WEAK_AMOUNT_PATTERNS) {
            val cents = pattern.find(text)?.groupValues?.get(1)?.let { yuanToCents(it) }
            if (cents != null && cents > 0L) return cents
        }
        if (!allowBareNumber) return null
        // 最后一道：来源可信（微信支付/支付宝/用户白名单渠道）时，正文里单独一个两位小数
        // 基本就是金额。要求前后是边界，避免把订单号、手机号里的数字当成钱。
        val cents = BARE_AMOUNT_PATTERN.find(text)?.groupValues?.get(1)?.let { yuanToCents(it) }
        return if (cents != null && cents > 0L) cents else null
    }

    /** 用字符串处理避免浮点误差："12.34" → 1234 */
    private fun yuanToCents(raw: String): Long? = runCatching {
        val parts = raw.split('.')
        val yuan = parts[0].toLongOrNull() ?: return@runCatching null
        val fraction = parts.getOrNull(1)?.padEnd(2, '0')?.take(2)?.toLongOrNull() ?: 0L
        yuan * 100 + fraction
    }.getOrNull()

    /** @return true=收入 false=支出 null=判断不出 */
    internal fun detectDirection(text: String): Boolean? {
        val cleaned = stripBrands(text)
        val income = INCOME_KEYWORDS.any { cleaned.contains(it) }
        val expense = EXPENSE_KEYWORDS.any { cleaned.contains(it) }
        return when {
            income && !expense -> true
            expense && !income -> false
            income && expense -> {
                val firstIncome = INCOME_KEYWORDS
                    .mapNotNull { k -> cleaned.indexOf(k).takeIf { it >= 0 } }.minOrNull()
                val firstExpense = EXPENSE_KEYWORDS
                    .mapNotNull { k -> cleaned.indexOf(k).takeIf { it >= 0 } }.minOrNull()
                when {
                    firstIncome == null -> false
                    firstExpense == null -> true
                    else -> firstIncome < firstExpense
                }
            }
            else -> null
        }
    }

    private val INCOME_KEYWORDS = listOf(
        "收款", "到账", "已收", "收入", "退款", "退回", "转入", "收到",
        "向你转账", "给你转账", "已存入零钱", "已存入余额", "红包已存入", "领取了",
    )

    private val EXPENSE_KEYWORDS = listOf(
        "支付成功", "付款成功", "已支付", "支出", "消费", "扣款", "扣费", "免密", "代扣", "转出",
        "付款", "已付", "支付", "转账成功", "转账给",
    )

    /**
     * 清洗微信/支付宝免密、自动扣款通知或支付页面中混入商户字段的整句模板、字段前缀、
     * 多余引号及截断省略号（如 `智云食品有限责任公司有一笔4.58元的免密/自...` → `智云食品有限责任公司`）。
     *
     * 正常商户名（如「南校区2食堂2楼白案组」「瑞幸咖啡(五一广场店)」「微信支付」「支付宝」）保持原样；
     * 若输入非空但清洗后为空，安全回退到规范化后的原字符串，绝不返回空串。
     */
    fun sanitizeMerchantName(raw: String): String {
        val normalized = normalizeSpaces(raw)
        if (normalized.isEmpty()) return ""

        // 1. 优先从免密/自动扣款长句中精准提取真实商户实体
        extractPasswordlessMerchant(normalized)?.let { return it }

        // 2. 剥离「商户：」「收款方：」「付款给」等前缀及首尾引号、截断省略号
        val stripped = stripEdgeArtifacts(stripLeadingMerchantLabels(normalized))
        return stripped.ifEmpty { normalized }
    }

    /**
     * 仅在输入匹配免密 / 自动扣款 / 向商户付款长句模板且抽出的实体合法时返回清洗后的商户名，
     * 否则返回 null（供通知解析与无障碍屏幕解析共用）。
     */
    internal fun extractPasswordlessMerchant(raw: String): String? {
        val normalized = normalizeSpaces(raw)
        if (normalized.isEmpty()) return null
        val candidate = stripLeadingMerchantLabels(stripLeadingChannelPrefixes(normalized))
        if (candidate.isEmpty()) return null

        val extracted = matchPasswordlessEntity(candidate) ?: return null
        val cleaned = stripEdgeArtifacts(stripLeadingMerchantLabels(extracted))
            .trimEnd('：', ':', '-', '—', '·')
            .trim()
        return cleaned.takeIf { isValidExtractedMerchant(it) }
    }

    private fun extractPasswordlessMerchantFromText(text: String): String? {
        extractPasswordlessMerchant(text)?.let { return it }
        val segments = text.split(SENTENCE_SPLIT_REGEX)
        if (segments.size > 1) {
            for (seg in segments) {
                extractPasswordlessMerchant(seg)?.let { return it }
            }
        }
        return null
    }

    private fun matchPasswordlessEntity(text: String): String? {
        PASSWORDLESS_TO_MERCHANT_WITH_PREFIX_REGEX.matchEntire(text)
            ?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { return it }

        PASSWORDLESS_TO_MERCHANT_DIRECT_REGEX.matchEntire(text)?.let { m ->
            val entity = m.groupValues.getOrNull(1)?.takeIf { it.isNotEmpty() }
                ?: m.groupValues.getOrNull(2)?.takeIf { it.isNotEmpty() }
            if (!entity.isNullOrBlank()) return entity.trim()
        }

        PASSWORDLESS_HAS_ONE_REGEX.matchEntire(text)
            ?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { return it }

        PASSWORDLESS_SUFFIX_REGEX.matchEntire(text)
            ?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { return it }

        return null
    }

    private fun normalizeSpaces(raw: String): String =
        MULTI_WHITESPACE_REGEX.replace(raw.trim(), " ")

    private fun stripLeadingChannelPrefixes(text: String): String {
        var cur = text
        repeat(2) {
            val next = LEADING_CHANNEL_PREFIX_REGEX.replace(cur, "").trim()
            if (next == cur) return cur
            cur = next
        }
        return cur
    }

    private fun stripLeadingMerchantLabels(text: String): String {
        var cur = text
        repeat(2) {
            val next = LEADING_MERCHANT_LABEL_REGEX.replace(cur, "").trim()
            if (next == cur) return cur
            cur = next
        }
        return cur
    }

    private fun stripEdgeArtifacts(text: String): String {
        var cur = text.trim()
        repeat(2) {
            cur = TRAILING_TRUNCATION_REGEX.replace(cur, "").trim()
            cur = cur.trim(*EDGE_QUOTE_CHARS).trim()
        }
        return cur
    }

    private fun isValidExtractedMerchant(name: String): Boolean {
        if (name.isBlank()) return false
        if (name in INVALID_EXTRACTED_MERCHANTS) return false
        if (INVALID_EXTRACTED_PREFIXES.any { name.startsWith(it) }) return false
        return true
    }

    internal fun extractMerchant(text: String, channel: AccountType): String {
        // 1. 优先识别免密/自动扣款长句，避免被通用模式截出脏句或直接退回渠道名
        extractPasswordlessMerchantFromText(text)?.let { return it }

        // 2. 常见商户/转账/红包模式，抽出后统一清洗
        for (pattern in MERCHANT_PATTERNS) {
            val raw = pattern.find(text)?.groupValues?.get(1)?.trim()
            if (!raw.isNullOrEmpty()) {
                val cleaned = sanitizeMerchantName(raw)
                if (cleaned.isNotEmpty() && isValidExtractedMerchant(cleaned)) return cleaned
            }
        }
        return when (channel) {
            AccountType.WECHAT -> "微信支付"
            AccountType.ALIPAY -> "支付宝"
            else -> "未知商户"
        }
    }
}
