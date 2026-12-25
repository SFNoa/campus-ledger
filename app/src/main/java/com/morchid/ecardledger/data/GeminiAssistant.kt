package com.morchid.ecardledger.data

import com.morchid.ecardledger.data.school.SchoolTime
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Gemini AI 记账助手：封装结构化提示词、JSON Schema 与本地严格防幻觉校验。
 *
 * 两大核心能力：
 *  1. **一句话 / 小票截图智能记账**：把口语消费描述或纸质小票/支付截图解析为多笔标准化账目候选，
 *     金额严格经 [BigDecimal] 转整数「分」，分类校验回落至账本真实分类树，由用户核对后一键入账。
 *  2. **月度 / 年度 AI 消费洞察**：仅发送脱敏后的聚合统计摘要（不含原始通知文本、账号与密码），
 *     输出结构化总结、亮点、风险预警与可执行省钱建议。
 */
class GeminiAssistant(
    private val client: GeminiClient = GeminiClient(),
) {

    /** AI 解析出的单笔候选账目（金额已严格转为整数分） */
    data class AiParsedEntry(
        val id: String,
        val merchant: String,
        val amountCents: Long,
        val isIncome: Boolean,
        val category: String,
        val accountId: String?,
        val accountLabel: String,
        val epochMillis: Long,
        val timeText: String,
        val note: String,
        val tags: List<String>,
    ) {
        val amountYuanText: String
            get() = String.format(Locale.CHINA, "%.2f", amountCents / 100.0)
    }

    /** 传给 AI 的脱敏统计摘要（绝不包含 rawText、卡号、学号、密码等敏感原文） */
    data class StatsDigest(
        val periodLabel: String,
        val isMonthly: Boolean,
        val entryCount: Int,
        val expenseCents: Long,
        val incomeCents: Long,
        val netCents: Long,
        val dailyAvgExpenseCents: Long,
        val budgetLabel: String?,
        val topCategories: List<CategoryStat>,
        val topMerchants: List<MerchantStat>,
        val topTags: List<TagStat>,
        val recentTrend: List<PeriodTrend>,
    ) {
        data class CategoryStat(val name: String, val cents: Long, val percent: Int)
        data class MerchantStat(val name: String, val cents: Long, val count: Int)
        data class TagStat(val tag: String, val cents: Long, val count: Int)
        data class PeriodTrend(val period: String, val expenseCents: Long, val incomeCents: Long)
    }

    /** AI 消费洞察结构化结果 */
    data class SpendingInsight(
        val headline: String,
        val summary: String,
        val highlights: List<String>,
        val warnings: List<String>,
        val suggestions: List<String>,
    )

    // ------------------------------------------------------------ 能力 1：智能记账解析

    fun parseQuickEntries(
        apiKey: String,
        model: String,
        baseUrl: String,
        userText: String,
        imageJpegBase64: String? = null,
        accounts: List<Account>,
        customCategories: List<String>,
        availableTags: List<String>,
        nowEpochMillis: Long = System.currentTimeMillis(),
        timeZoneId: String = "Asia/Shanghai",
        protocol: GeminiClient.ApiProtocol = GeminiClient.ApiProtocol.GEMINI_INTERACTIONS,
    ): List<AiParsedEntry> {
        val cleanText = userText.trim()
        if (cleanText.isEmpty() && imageJpegBase64.isNullOrBlank()) {
            throw GeminiClient.GeminiException("请输入消费描述，或选择一张小票/账单截图")
        }

        val zone = SchoolTime.zoneOf(timeZoneId)
        val nowFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).apply { timeZone = zone }
        val nowStr = nowFmt.format(Date(nowEpochMillis))
        val categoryTree = AutoCategory.mergedTree(customCategories)
        val flatCategories = flattenCategories(categoryTree)
        val enabledAccounts = accounts.filter { it.enabled }
        val accountNames = enabledAccounts.map { it.name }

        val systemInstruction = buildString {
            appendLine("你是中文个人与校园记账助手「我的账本」的结构化账目解析器。")
            appendLine("请根据用户的文字描述或小票/支付截图，提取出所有独立的收支记录，严格输出符合给定 JSON Schema 的结果。")
            appendLine("解析规则：")
            appendLine("1. 金额必须为正数（人民币元，最多保留两位小数）；如果小票有优惠/实付金额，以最终实付金额为准。")
            appendLine("2. 若同一张小票只有一笔总支付（如超市小票总计），默认合并为 1 条记录并把商品概要写入 note；若用户句子明确提到多笔独立消费（如午饭15，奶茶12），拆成多条。")
            appendLine("3. category 必须优先从允许的分类列表中选择最贴切的一项（优先使用「一级/二级」）。")
            appendLine("4. account_name 仅当输入明确提到付款渠道（如微信、支付宝、校园卡、某银行卡）时填写，且尽量与用户账户名一致；未提及则填空字符串。")
            appendLine("5. date_time 使用 yyyy-MM-dd HH:mm 格式；未提及具体时间时参考当前时间合理推算或留空。")
            appendLine("6. tags 仅从用户可选标签中挑选确实相关的 0~2 个标签（不含 #），不要硬凑。")
            appendLine("7. 若内容与收支完全无关或无法识别出任何有效金额，返回空数组 entries: []。")
            if (protocol == GeminiClient.ApiProtocol.OPENAI_COMPATIBLE) {
                appendLine("""8. 仅输出合法 JSON 对象，结构为：{"entries":[{"merchant":"字符串","amount_yuan":数字,"is_income":布尔,"category":"字符串","account_name":"字符串","date_time":"yyyy-MM-dd HH:mm","note":"字符串","tags":["标签"]}]}。""")
            }
        }

        val prompt = buildString {
            appendLine("当前本地时间：$nowStr（时区：$timeZoneId）")
            if (accountNames.isNotEmpty()) {
                appendLine("用户已启用账户：${accountNames.joinToString("、")}")
            }
            appendLine("允许分类：${flatCategories.joinToString("、")}")
            if (availableTags.isNotEmpty()) {
                appendLine("可选标签：${availableTags.take(20).joinToString("、")}")
            }
            appendLine()
            if (cleanText.isNotEmpty()) {
                appendLine("用户输入：$cleanText")
            } else {
                appendLine("请识别图片中的收支小票或支付凭证，提取其中的账目信息。")
            }
        }

        val images = if (!imageJpegBase64.isNullOrBlank()) {
            listOf(GeminiClient.ImagePart("image/jpeg", imageJpegBase64))
        } else {
            emptyList()
        }

        val rawJson = client.createInteraction(
            apiKey = apiKey,
            model = model,
            baseUrl = baseUrl,
            systemInstruction = systemInstruction,
            textInput = prompt,
            images = images,
            jsonSchema = QUICK_ENTRY_SCHEMA,
            maxOutputTokens = 1600,
            protocol = protocol,
        )

        return parseQuickEntriesResponse(
            rawJson = rawJson,
            accounts = enabledAccounts,
            categoryTree = categoryTree,
            nowEpochMillis = nowEpochMillis,
            timeZoneId = timeZoneId,
        )
    }

    // ------------------------------------------------------------ 能力 2：月度/年度 AI 消费洞察

    fun analyzeSpending(
        apiKey: String,
        model: String,
        baseUrl: String,
        digest: StatsDigest,
        protocol: GeminiClient.ApiProtocol = GeminiClient.ApiProtocol.GEMINI_INTERACTIONS,
        customQuestion: String = "",
    ): SpendingInsight {
        if (digest.entryCount <= 0) {
            throw GeminiClient.GeminiException("当前所选时间段暂无有效收支记录，无法生成 AI 分析")
        }

        val systemInstruction = buildString {
            appendLine("你是中文个人理财与校园生活账本的消费分析顾问。")
            appendLine("请根据提供的脱敏统计摘要，给出简洁、克制、具体、可执行的中文财务洞察，严格遵循给定 JSON Schema。")
            appendLine("要求：")
            appendLine("1. 所有金额引用必须与输入数字一致，不得编造不存在的交易或商户。")
            appendLine("2. 语言自然清晰、不说教；headline 不超过 24 字；summary 控制在 2~3 句。")
            appendLine("3. highlights 给出 2~3 条消费结构特点；warnings 给出 0~2 条值得留意的异常/超支点；suggestions 给出 2~3 条贴合日常/校园生活的实用优化建议。")
            if (customQuestion.isNotBlank()) {
                appendLine("4. 请在 summary 和 suggestions 中直接、明确地回应用户的补充关注问题。")
            }
            if (protocol == GeminiClient.ApiProtocol.OPENAI_COMPATIBLE) {
                appendLine("""5. 仅输出合法 JSON 对象，结构为：{"headline":"标题","summary":"总结","highlights":["特点"],"warnings":["提醒"],"suggestions":["建议"]}。""")
            }
        }

        val prompt = buildString {
            append(formatDigestPrompt(digest))
            val q = customQuestion.trim()
            if (q.isNotEmpty()) {
                appendLine()
                appendLine("用户特别关注的问题：$q")
            }
        }
        val rawJson = client.createInteraction(
            apiKey = apiKey,
            model = model,
            baseUrl = baseUrl,
            systemInstruction = systemInstruction,
            textInput = prompt,
            jsonSchema = INSIGHT_SCHEMA,
            maxOutputTokens = 1400,
            protocol = protocol,
        )

        return parseInsightResponse(rawJson)
    }

    companion object {

        /**
         * 解析闭区间日期范围 `[startDate 00:00:00, endDate 23:59:59.999]`（按院校时区）。
         * 格式非法或开始晚于结束时返回 null。
         */
        fun parseDateRangeBounds(
            startDate: String,
            endDate: String,
            timeZoneId: String = "Asia/Shanghai",
        ): Pair<Long, Long>? {
            val s = startDate.trim().replace('/', '-')
            val e = endDate.trim().replace('/', '-')
            val dateRegex = Regex("^\\d{4}-\\d{2}-\\d{2}$")
            if (!dateRegex.matches(s) || !dateRegex.matches(e)) return null
            val startEpoch = SchoolTime.parseWallClock("$s 00:00:00", timeZoneId) ?: return null
            val endEpochBase = SchoolTime.parseWallClock("$e 23:59:59", timeZoneId) ?: return null
            val endEpoch = endEpochBase + 999L
            if (startEpoch > endEpoch) return null
            return startEpoch to endEpoch
        }

        /** 按闭区间日期范围筛选有效账目（保留原始条目供统计与分析复用） */
        fun filterEntriesByDateRange(
            entries: List<LedgerEntry>,
            startDate: String,
            endDate: String,
            timeZoneId: String = "Asia/Shanghai",
        ): List<LedgerEntry>? {
            val (startMs, endMs) = parseDateRangeBounds(startDate, endDate, timeZoneId) ?: return null
            return entries.filter { it.epochMillis in startMs..endMs }
        }

        internal fun flattenCategories(tree: Map<String, List<String>>): List<String> {
            val out = ArrayList<String>()
            tree.forEach { (top, subs) ->
                if (subs.isEmpty()) {
                    out += top
                } else {
                    subs.forEach { sub -> out += "$top/$sub" }
                }
            }
            return out
        }

        /** 解析 Gemini 返回的账目候选 JSON，并做本地强校验与「分」转换 */
        internal fun parseQuickEntriesResponse(
            rawJson: String,
            accounts: List<Account>,
            categoryTree: Map<String, List<String>>,
            nowEpochMillis: Long,
            timeZoneId: String,
        ): List<AiParsedEntry> {
            val cleaned = extractJsonObject(rawJson)
            val root = runCatching { JSONObject(cleaned) }.getOrNull()
                ?: throw GeminiClient.GeminiException("AI 返回格式异常，无法解析账目数据")
            val arr = root.optJSONArray("entries") ?: return emptyList()

            val zone = SchoolTime.zoneOf(timeZoneId)
            val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).apply { timeZone = zone }
            val validCategories = buildSet {
                categoryTree.forEach { (top, subs) ->
                    add(top)
                    subs.forEach { sub -> add("$top/$sub") }
                }
            }

            val result = ArrayList<AiParsedEntry>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val cents = parseAmountToCents(obj.opt("amount_yuan")) ?: continue
                if (cents <= 0L) continue

                val isIncome = obj.optBoolean("is_income", false)
                val merchant = obj.optString("merchant").trim()
                    .replace("\n", " ")
                    .take(40)
                    .ifEmpty { if (isIncome) "收入" else "日常消费" }

                val rawCat = obj.optString("category").trim()
                val category = resolveCategory(rawCat, validCategories, merchant, isIncome)

                val rawAccount = obj.optString("account_name").trim()
                val matchedAccount = matchAccount(rawAccount, accounts)

                val rawTime = obj.optString("date_time").trim()
                val epoch = parseDateTime(rawTime, timeZoneId) ?: nowEpochMillis

                val note = obj.optString("note").trim()
                    .replace("\n", " ")
                    .take(80)

                val tagsArr = obj.optJSONArray("tags")
                val tags = ArrayList<String>()
                if (tagsArr != null) {
                    for (t in 0 until tagsArr.length()) {
                        val normalized = EntryTags.normalize(tagsArr.optString(t))
                        if (normalized.isNotEmpty() && normalized !in tags) {
                            tags += normalized
                        }
                    }
                }

                result += AiParsedEntry(
                    id = "ai-$nowEpochMillis-$i",
                    merchant = merchant,
                    amountCents = cents,
                    isIncome = isIncome,
                    category = category,
                    accountId = matchedAccount?.id,
                    accountLabel = matchedAccount?.name ?: accounts.firstOrNull()?.name.orEmpty(),
                    epochMillis = epoch,
                    timeText = timeFmt.format(Date(epoch)),
                    note = note,
                    tags = tags.take(EntryTags.MAX_TAGS_PER_ENTRY),
                )
            }
            return result
        }

        internal fun parseInsightResponse(rawJson: String): SpendingInsight {
            val cleaned = extractJsonObject(rawJson)
            val root = runCatching { JSONObject(cleaned) }.getOrNull()
                ?: throw GeminiClient.GeminiException("AI 洞察返回格式异常，请稍后重试")

            fun stringList(key: String): List<String> {
                val arr = root.optJSONArray(key) ?: return emptyList()
                return (0 until arr.length())
                    .mapNotNull { arr.optString(it).trim().takeIf(String::isNotEmpty) }
                    .take(5)
            }

            val headline = root.optString("headline").trim().ifEmpty { "本期消费洞察" }
            val summary = root.optString("summary").trim()
            if (summary.isEmpty()) {
                throw GeminiClient.GeminiException("AI 未能生成有效总结，请稍后重试")
            }
            return SpendingInsight(
                headline = headline,
                summary = summary,
                highlights = stringList("highlights"),
                warnings = stringList("warnings"),
                suggestions = stringList("suggestions"),
            )
        }

        /**
         * 纯函数：从周期账目生成脱敏统计摘要。
         * 严格排除内部转账与待确认记录，绝不携带 `rawText`、`orderId`、卡号、学号或备注原文。
         */
        fun buildStatsDigest(
            periodLabel: String,
            isMonthly: Boolean,
            periodEntries: List<LedgerEntry>,
            allEntries: List<LedgerEntry> = periodEntries,
            budgetLabel: String? = null,
            timeZoneId: String = "Asia/Shanghai",
        ): StatsDigest {
            val valid = periodEntries.filter {
                !it.isTransfer && it.kind != LedgerRepository.KIND_NEEDS_REVIEW && it.amountCents > 0L
            }
            val expenses = valid.filter { !it.isIncome }
            val incomes = valid.filter { it.isIncome }
            val expenseCents = expenses.sumOf { it.amountCents }
            val incomeCents = incomes.sumOf { it.amountCents }

            val zone = SchoolTime.zoneOf(timeZoneId)
            val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).apply { timeZone = zone }
            val activeDays = expenses.map { dayFmt.format(Date(it.epochMillis)) }.distinct().size
            val dailyAvg = if (activeDays > 0) expenseCents / activeDays else 0L

            val topCategories = expenses
                .groupBy { AutoCategory.topLevel(it.category.ifBlank { "其他" }) }
                .map { (cat, list) -> cat to list.sumOf { it.amountCents } }
                .sortedByDescending { it.second }
                .take(6)
                .map { (cat, cents) ->
                    val pct = if (expenseCents > 0L) ((cents * 100L) / expenseCents).toInt() else 0
                    StatsDigest.CategoryStat(cat, cents, pct)
                }

            val topMerchants = expenses
                .groupBy { it.merchant.trim().ifEmpty { "未命名商户" }.take(20) }
                .map { (merchant, list) ->
                    StatsDigest.MerchantStat(merchant, list.sumOf { it.amountCents }, list.size)
                }
                .sortedByDescending { it.cents }
                .take(5)

            val tagTotals = LinkedHashMap<String, Pair<Long, Int>>()
            expenses.forEach { e ->
                e.tags.forEach { tag ->
                    val prev = tagTotals[tag] ?: (0L to 0)
                    tagTotals[tag] = (prev.first + e.amountCents) to (prev.second + 1)
                }
            }
            val topTags = tagTotals.entries
                .sortedByDescending { it.value.first }
                .take(5)
                .map { StatsDigest.TagStat(it.key, it.value.first, it.value.second) }

            val monthFmt = SimpleDateFormat("yyyy-MM", Locale.CHINA).apply { timeZone = zone }
            val recentTrend = allEntries
                .filter { !it.isTransfer && it.kind != LedgerRepository.KIND_NEEDS_REVIEW && it.amountCents > 0L }
                .groupBy { monthFmt.format(Date(it.epochMillis)) }
                .toSortedMap()
                .entries
                .toList()
                .takeLast(6)
                .map { (month, list) ->
                    StatsDigest.PeriodTrend(
                        period = month,
                        expenseCents = list.filter { !it.isIncome }.sumOf { it.amountCents },
                        incomeCents = list.filter { it.isIncome }.sumOf { it.amountCents },
                    )
                }

            return StatsDigest(
                periodLabel = periodLabel,
                isMonthly = isMonthly,
                entryCount = valid.size,
                expenseCents = expenseCents,
                incomeCents = incomeCents,
                netCents = incomeCents - expenseCents,
                dailyAvgExpenseCents = dailyAvg,
                budgetLabel = budgetLabel,
                topCategories = topCategories,
                topMerchants = topMerchants,
                topTags = topTags,
                recentTrend = recentTrend,
            )
        }

        internal fun formatDigestPrompt(d: StatsDigest): String = buildString {
            fun fmt(cents: Long): String = String.format(Locale.CHINA, "%.2f元", cents / 100.0)
            appendLine("统计周期：${d.periodLabel}（${if (d.isMonthly) "月度" else "年度"}，共 ${d.entryCount} 笔有效收支，已排除内部转账）")
            appendLine("总支出：${fmt(d.expenseCents)}；总收入：${fmt(d.incomeCents)}；结余：${fmt(d.netCents)}")
            if (d.dailyAvgExpenseCents > 0L) {
                appendLine("有消费日日均支出：${fmt(d.dailyAvgExpenseCents)}")
            }
            if (!d.budgetLabel.isNullOrBlank()) {
                appendLine("预算参考：${d.budgetLabel}")
            }
            if (d.topCategories.isNotEmpty()) {
                appendLine("支出分类占比：")
                d.topCategories.forEach {
                    appendLine("- ${it.name}：${fmt(it.cents)}（${it.percent}%）")
                }
            }
            if (d.topMerchants.isNotEmpty()) {
                appendLine("高频/大额商户（脱敏汇总）：")
                d.topMerchants.forEach {
                    appendLine("- ${it.name}：${fmt(it.cents)}（${it.count} 笔）")
                }
            }
            if (d.topTags.isNotEmpty()) {
                appendLine("标签支出：")
                d.topTags.forEach {
                    appendLine("- #${it.tag}：${fmt(it.cents)}（${it.count} 笔）")
                }
            }
            if (d.recentTrend.size >= 2) {
                appendLine("近期月度走势：")
                d.recentTrend.forEach {
                    appendLine("- ${it.period}：支出 ${fmt(it.expenseCents)}，收入 ${fmt(it.incomeCents)}")
                }
            }
        }

        private fun parseAmountToCents(raw: Any?): Long? {
            if (raw == null || raw == JSONObject.NULL) return null
            val text = raw.toString().trim().removePrefix("¥").removePrefix("￥")
            if (text.isEmpty()) return null
            return runCatching {
                val bd = BigDecimal(text)
                if (bd <= BigDecimal.ZERO || bd > BigDecimal("10000000")) return null
                bd.multiply(BigDecimal(100)).setScale(0, RoundingMode.HALF_UP).longValueExact()
            }.getOrNull() ?: AmountExpression.evalToCents(text, allowZero = false)
        }

        private fun resolveCategory(
            rawCategory: String,
            validCategories: Set<String>,
            merchant: String,
            isIncome: Boolean,
        ): String {
            if (rawCategory in validCategories) return rawCategory
            val top = AutoCategory.topLevel(rawCategory)
            if (top in validCategories) return top
            val guessed = AutoCategory.guess(merchant, if (isIncome) "收入" else "消费", "", "")
            if (isIncome && !guessed.startsWith("收入") && guessed != "充值") return "收入/其他收入"
            return guessed
        }

        private fun matchAccount(rawName: String, accounts: List<Account>): Account? {
            if (rawName.isBlank() || accounts.isEmpty()) return accounts.firstOrNull()
            val lower = rawName.lowercase()
            accounts.firstOrNull { it.name.equals(rawName, ignoreCase = true) }?.let { return it }
            accounts.firstOrNull {
                val n = it.name.lowercase()
                n.contains(lower) || lower.contains(n)
            }?.let { return it }
            if (lower.contains("微信") || lower.contains("零钱") || lower.contains("wechat")) {
                accounts.firstOrNull { it.type == AccountType.WECHAT }?.let { return it }
            }
            if (lower.contains("支付宝") || lower.contains("花呗") || lower.contains("alipay")) {
                accounts.firstOrNull { it.type == AccountType.ALIPAY }?.let { return it }
            }
            if (lower.contains("校园") || lower.contains("一卡通") || lower.contains("饭卡")) {
                accounts.firstOrNull { it.type == AccountType.CAMPUS_CARD }?.let { return it }
            }
            return accounts.firstOrNull()
        }

        private fun parseDateTime(raw: String, timeZoneId: String): Long? {
            if (raw.isBlank()) return null
            val normalized = raw.replace('/', '-').replace('T', ' ').trim()
            val full = when (normalized.length) {
                10 -> "$normalized 12:00:00"
                16 -> "$normalized:00"
                else -> normalized
            }
            return SchoolTime.parseWallClock(full, timeZoneId)
        }

        /**
         * 健壮提取最外层 JSON 对象：
         *  1. 先剥离 ```json ... ``` 围栏；
         *  2. 若模型在 JSON 前后附带说明文字，按引号与转义感知的平衡括号精确提取首个完整 `{ ... }`。
         */
        internal fun extractJsonObject(raw: String): String {
            val stripped = stripCodeFence(raw)
            if (stripped.startsWith("{") && stripped.endsWith("}")) return stripped
            val start = stripped.indexOf('{')
            if (start < 0) return stripped
            var depth = 0
            var inString = false
            var escaped = false
            for (i in start until stripped.length) {
                val ch = stripped[i]
                if (escaped) {
                    escaped = false
                    continue
                }
                if (ch == '\\' && inString) {
                    escaped = true
                    continue
                }
                if (ch == '"') {
                    inString = !inString
                    continue
                }
                if (!inString) {
                    if (ch == '{') {
                        depth++
                    } else if (ch == '}') {
                        depth--
                        if (depth == 0) {
                            return stripped.substring(start, i + 1)
                        }
                    }
                }
            }
            return stripped
        }

        private fun stripCodeFence(raw: String): String {
            val trimmed = raw.trim()
            if (!trimmed.startsWith("```")) return trimmed
            val firstNewline = trimmed.indexOf('\n')
            if (firstNewline < 0) return trimmed
            return trimmed.substring(firstNewline + 1)
                .trimEnd()
                .removeSuffix("```")
                .trim()
        }

        internal val QUICK_ENTRY_SCHEMA: JSONObject = JSONObject().apply {
            put("type", "object")
            put(
                "properties",
                JSONObject().put(
                    "entries",
                    JSONObject()
                        .put("type", "array")
                        .put(
                            "items",
                            JSONObject()
                                .put("type", "object")
                                .put(
                                    "properties",
                                    JSONObject()
                                        .put("merchant", JSONObject().put("type", "string").put("description", "商户或消费项目名称"))
                                        .put("amount_yuan", JSONObject().put("type", "number").put("description", "人民币金额（元，正数）"))
                                        .put("is_income", JSONObject().put("type", "boolean").put("description", "true表示收入，false表示支出"))
                                        .put("category", JSONObject().put("type", "string").put("description", "分类名（如 餐饮/食堂）"))
                                        .put("account_name", JSONObject().put("type", "string").put("description", "付款或收款账户名，未提及留空"))
                                        .put("date_time", JSONObject().put("type", "string").put("description", "yyyy-MM-dd HH:mm 格式时间，未知可留空"))
                                        .put("note", JSONObject().put("type", "string").put("description", "简短补充备注或商品明细"))
                                        .put(
                                            "tags",
                                            JSONObject()
                                                .put("type", "array")
                                                .put("items", JSONObject().put("type", "string")),
                                        ),
                                )
                                .put("required", JSONArray(listOf("merchant", "amount_yuan", "is_income", "category"))),
                        ),
                ),
            )
            put("required", JSONArray(listOf("entries")))
        }

        internal val INSIGHT_SCHEMA: JSONObject = JSONObject().apply {
            put("type", "object")
            put(
                "properties",
                JSONObject()
                    .put("headline", JSONObject().put("type", "string").put("description", "一句精炼标题（<=24字）"))
                    .put("summary", JSONObject().put("type", "string").put("description", "2-3句整体评价"))
                    .put(
                        "highlights",
                        JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")),
                    )
                    .put(
                        "warnings",
                        JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")),
                    )
                    .put(
                        "suggestions",
                        JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")),
                    ),
            )
            put("required", JSONArray(listOf("headline", "summary", "highlights", "warnings", "suggestions")))
        }
    }
}
