package com.morchid.ecardledger.data

/**
 * 付款方式 ↔ 自定义账户（银行卡 / 花呗 / 余额宝等）智能匹配器。
 *
 * 设计原则（宁缺毋滥，绝不误归账）：
 *  1. 微信/支付宝原生主余额（「零钱」「微信零钱」「余额」「支付宝余额」）绝不转走，留在原渠道账户；
 *  2. 银行卡按「规范化银行名 + 4 位尾号 + 卡种（储蓄卡/信用卡）」精准匹配：
 *     - 银行 + 尾号双命中（最高优先级，且卡种不冲突）→ 直接匹配；
 *     - 仅尾号命中且银行/卡种不冲突 → 仅当全列表唯一命中时匹配；
 *     - 仅银行命中且尾号/卡种不冲突 → 仅当该银行在自定义账户里唯一存在时匹配（同银行多张卡绝不乱猜）；
 *  3. 特定信用/理财产品（「花呗」「余额宝」「零钱通」「白条」「数字人民币」等）：
 *     仅当用户显式创建了对应的自定义账户时才归入该账户。
 */
object PaymentAccountMatcher {

    enum class CardKind(val label: String) {
        DEBIT("储蓄卡"),
        CREDIT("信用卡"),
        UNKNOWN(""),
    }

    data class ParsedInstrument(
        val bank: String? = null,
        val last4: String? = null,
        val cardKind: CardKind = CardKind.UNKNOWN,
        val specialKey: String? = null,
    ) {
        val isEmpty: Boolean
            get() = bank == null && last4 == null && specialKey == null

        fun describe(): String? {
            if (isEmpty) return null
            if (specialKey != null) {
                return if (last4 != null) "$specialKey · 尾号 $last4" else specialKey
            }
            val parts = ArrayList<String>(3)
            if (bank != null) {
                parts += if (cardKind != CardKind.UNKNOWN) "$bank${cardKind.label}" else bank
            } else if (cardKind != CardKind.UNKNOWN) {
                parts += cardKind.label
            }
            if (last4 != null) parts += "尾号 $last4"
            return parts.joinToString(" · ").ifEmpty { null }
        }
    }

    /** 属于微信/支付宝主余额本身的付款方式，绝不路由到其他自定义账户 */
    private val NATIVE_WALLET_EXACT = setOf(
        "零钱",
        "微信零钱",
        "余额",
        "账户余额",
        "支付宝余额",
        "微信支付",
        "支付宝",
    )

    /** 银行全称与常见简称映射到统一规范名（长词优先） */
    private val BANK_ALIASES: List<Pair<String, String>> = listOf(
        "中国工商银行" to "工商银行",
        "工商银行" to "工商银行",
        "工行" to "工商银行",
        "icbc" to "工商银行",
        "中国建设银行" to "建设银行",
        "建设银行" to "建设银行",
        "建行" to "建设银行",
        "ccb" to "建设银行",
        "中国农业银行" to "农业银行",
        "农业银行" to "农业银行",
        "农行" to "农业银行",
        "abc" to "农业银行",
        "中国银行" to "中国银行",
        "中行" to "中国银行",
        "boc" to "中国银行",
        "交通银行" to "交通银行",
        "交行" to "交通银行",
        "bocom" to "交通银行",
        "中国邮政储蓄银行" to "邮储银行",
        "邮政储蓄银行" to "邮储银行",
        "邮政银行" to "邮储银行",
        "邮储银行" to "邮储银行",
        "邮储" to "邮储银行",
        "psbc" to "邮储银行",
        "招商银行" to "招商银行",
        "招行" to "招商银行",
        "cmb" to "招商银行",
        "中信银行" to "中信银行",
        "中信" to "中信银行",
        "中国光大银行" to "光大银行",
        "光大银行" to "光大银行",
        "光大" to "光大银行",
        "华夏银行" to "华夏银行",
        "华夏" to "华夏银行",
        "中国民生银行" to "民生银行",
        "民生银行" to "民生银行",
        "民生" to "民生银行",
        "广发银行" to "广发银行",
        "广发" to "广发银行",
        "平安银行" to "平安银行",
        "平安" to "平安银行",
        "兴业银行" to "兴业银行",
        "兴业" to "兴业银行",
        "上海浦东发展银行" to "浦发银行",
        "浦东发展银行" to "浦发银行",
        "浦发银行" to "浦发银行",
        "浦发" to "浦发银行",
        "浙商银行" to "浙商银行",
        "浙商" to "浙商银行",
        "渤海银行" to "渤海银行",
        "渤海" to "渤海银行",
        "恒丰银行" to "恒丰银行",
        "恒丰" to "恒丰银行",
        "北京银行" to "北京银行",
        "上海银行" to "上海银行",
        "江苏银行" to "江苏银行",
        "南京银行" to "南京银行",
        "宁波银行" to "宁波银行",
        "杭州银行" to "杭州银行",
        "长沙银行" to "长沙银行",
        "湖南银行" to "湖南银行",
        "华融湘江银行" to "湖南银行",
        "微众银行" to "微众银行",
        "微众" to "微众银行",
        "网商银行" to "网商银行",
        "网商" to "网商银行",
    )

    private val SPECIAL_INSTRUMENTS: List<Pair<String, String>> = listOf(
        "花呗" to "花呗",
        "余额宝" to "余额宝",
        "零钱通" to "零钱通",
        "白条" to "白条",
        "数字人民币" to "数字人民币",
        "云闪付" to "云闪付",
        "亲情卡" to "亲情卡",
        "亲属卡" to "亲属卡",
    )

    private val GENERIC_BANK_REGEX = Regex("""([\u4e00-\u9fa5]{2,8}(?:银行|农商行|农信社|信用社))""")
    private val EXPLICIT_LAST4_REGEX = Regex("""(?:[（(\[【*]|尾号\s*为?\s*)(\d{4})(?:[）)\]】]|(?!\d))""")
    private val TRAILING_LAST4_REGEX = Regex("""(?<![\d.])(\d{4})(?!\d)""")
    private val NOTE_METHOD_REGEX = Regex("""(?:付款方式|支付方式)[：:]\s*([^·\n]+)""")

    /** 解析一段付款方式或账户名称里的银行、4 位尾号、卡种与特定产品标识 */
    fun parseInstrument(raw: String): ParsedInstrument {
        val text = raw.trim()
        if (text.isEmpty()) return ParsedInstrument()
        val lower = text.lowercase()

        val special = SPECIAL_INSTRUMENTS.firstOrNull { (kw, _) -> kw in text }?.second
        val bank = extractBank(text, lower)
        val cardKind = when {
            "信用卡" in text || "贷记卡" in text -> CardKind.CREDIT
            "储蓄卡" in text || "借记卡" in text || "工资卡" in text || "一类卡" in text || "二类卡" in text ->
                CardKind.DEBIT
            else -> CardKind.UNKNOWN
        }
        val last4 = extractLast4(text)

        return ParsedInstrument(
            bank = bank,
            last4 = last4,
            cardKind = cardKind,
            specialKey = special,
        )
    }

    private fun extractBank(text: String, lower: String): String? {
        for ((alias, canonical) in BANK_ALIASES) {
            val matched = if (alias.all { it.code < 128 }) {
                Regex("""(?<![a-z])$alias(?![a-z])""").containsMatchIn(lower)
            } else {
                alias in text
            }
            if (matched) return canonical
        }
        val generic = GENERIC_BANK_REGEX.find(text)?.groupValues?.get(1) ?: return null
        return generic.removePrefix("中国").ifEmpty { generic }
    }

    private fun extractLast4(text: String): String? {
        EXPLICIT_LAST4_REGEX.find(text)?.groupValues?.get(1)?.let { return it }
        // 避免把单独年份（如 2026年）误当卡号尾号
        val matches = TRAILING_LAST4_REGEX.findAll(text).toList()
        for (m in matches.asReversed()) {
            val digits = m.groupValues[1]
            val after = text.getOrNull(m.range.last + 1)
            if (after == '年') continue
            return digits
        }
        return null
    }

    /** 给定自定义账户名称与可选附加匹配规则，返回界面可展示的识别结果摘要 */
    fun describeAccountMatch(accountName: String, extraRule: String = ""): String? {
        val combined = "$accountName $extraRule".trim()
        if (combined in NATIVE_WALLET_EXACT) return null
        return parseInstrument(combined).describe()
    }

    /**
     * 把一条付款方式匹配到最合适的「已启用自定义账户」id；未命中或存在歧义返回 null。
     */
    fun matchAccountId(
        paymentMethod: String,
        customAccounts: List<Account>,
        extraRules: Map<String, String> = emptyMap(),
    ): String? {
        val methodText = paymentMethod.trim()
        if (methodText.isEmpty() || methodText in NATIVE_WALLET_EXACT) return null

        val enabledCustom = customAccounts.filter { it.enabled && it.type == AccountType.OTHER }
        if (enabledCustom.isEmpty()) return null

        val method = parseInstrument(methodText)
        if (method.isEmpty) return null

        data class Scored(val account: Account, val score: Int, val tier: Int)

        val parsedTargets = enabledCustom.map { acc ->
            val combined = listOf(acc.name, extraRules[acc.id].orEmpty())
                .filter { it.isNotBlank() }
                .joinToString(" ")
            acc to parseInstrument(combined)
        }
        // 统计各银行在已启用自定义账户里的卡片数：同银行存在多张卡时，绝不允许降级成「仅按银行名盲猜」
        val sameBankCounts = parsedTargets
            .mapNotNull { it.second.bank }
            .groupingBy { it }
            .eachCount()

        val scored = ArrayList<Scored>()
        for ((acc, target) in parsedTargets) {
            if (target.isEmpty) continue

            val kindConflict = method.cardKind != CardKind.UNKNOWN &&
                target.cardKind != CardKind.UNKNOWN &&
                method.cardKind != target.cardKind
            if (kindConflict) continue

            val bankConflict = method.bank != null && target.bank != null && method.bank != target.bank
            if (bankConflict) continue

            val last4Conflict = method.last4 != null && target.last4 != null && method.last4 != target.last4
            if (last4Conflict) continue

            val kindBonus = if (method.cardKind != CardKind.UNKNOWN && method.cardKind == target.cardKind) 5 else 0

            val candidate = when {
                // Tier 1：银行 + 4 位尾号双命中
                method.bank != null && method.last4 != null &&
                    method.bank == target.bank && method.last4 == target.last4 ->
                    Scored(acc, 100 + kindBonus, 1)

                // Tier 2：花呗 / 余额宝 / 零钱通 / 白条等专属账户命中
                method.specialKey != null && method.specialKey == target.specialKey ->
                    Scored(acc, 90, 2)

                // Tier 3：4 位尾号命中（且银行、卡种不冲突）
                method.last4 != null && method.last4 == target.last4 ->
                    Scored(acc, 80 + kindBonus, 3)

                // Tier 4：仅银行名命中（仅当该银行在已启用自定义账户里唯一存在时允许，同银行多张卡绝不乱猜）
                method.bank != null && method.bank == target.bank && (sameBankCounts[method.bank] ?: 0) == 1 ->
                    Scored(acc, 60 + kindBonus, 4)

                else -> null
            }
            if (candidate != null) scored += candidate
        }

        if (scored.isEmpty()) return null
        val bestScore = scored.maxOf { it.score }
        val winners = scored.filter { it.score == bestScore }
        // 同分存在多个候选账户（例如同银行多张卡都没写尾号）→ 宁可不猜，回落原渠道账户
        return if (winners.size == 1) winners[0].account.id else null
    }

    /** 从一条已有账目里提取付款方式文本（优先 payName，其次备注里的「付款方式：xxx」） */
    fun extractPaymentMethod(entry: LedgerEntry): String {
        val fromNote = NOTE_METHOD_REGEX.find(entry.note)?.groupValues?.get(1)?.trim().orEmpty()
        if (fromNote.isNotEmpty()) return fromNote
        val pay = entry.payName.trim()
        if (pay.isNotEmpty() && !parseInstrument(pay).isEmpty) return pay
        return ""
    }
}
