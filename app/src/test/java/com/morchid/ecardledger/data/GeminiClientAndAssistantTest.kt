package com.morchid.ecardledger.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Gemini Interactions API v1 客户端与 AI 记账/消费洞察领域逻辑单测（纯离线，注入假 Transport）。
 */
class GeminiClientAndAssistantTest {

    @Test
    fun `Interactions 请求体严格携带 store=false、x-goog-api-key、json schema 与多模态图片块`() {
        var capturedUrl = ""
        var capturedHeaders = emptyMap<String, String>()
        var capturedBody = ""

        val fakeClient = GeminiClient { url, headers, body ->
            capturedUrl = url
            capturedHeaders = headers
            capturedBody = body
            val resp = JSONObject()
                .put("id", "int_123")
                .put("status", "completed")
                .put(
                    "steps",
                    JSONArray()
                        .put(JSONObject().put("type", "thought").put("summary", "分析中"))
                        .put(
                            JSONObject()
                                .put("type", "model_output")
                                .put(
                                    "content",
                                    JSONArray().put(
                                        JSONObject().put("type", "text").put("text", """{"entries":[]}"""),
                                    ),
                                ),
                        ),
                )
            GeminiClient.TransportResponse(200, resp.toString())
        }

        val output = fakeClient.createInteraction(
            apiKey = "AIzaTestSecretKey123456",
            model = "gemini-helium",
            baseUrl = "https://proxy.example.com/v1/interactions/",
            systemInstruction = "system prompt",
            textInput = "午饭 18.5",
            images = listOf(GeminiClient.ImagePart("image/jpeg", "YWJj")),
            jsonSchema = GeminiAssistant.QUICK_ENTRY_SCHEMA,
            maxOutputTokens = 512,
        )

        assertEquals("""{"entries":[]}""", output)
        assertEquals("https://proxy.example.com/v1/interactions", capturedUrl)
        assertEquals("AIzaTestSecretKey123456", capturedHeaders["x-goog-api-key"])
        assertFalse("URL 中绝不能拼接 API Key", capturedUrl.contains("AIza"))

        val json = JSONObject(capturedBody)
        assertEquals("gemini-helium", json.getString("model"))
        assertFalse("必须强制 store=false 保护隐私", json.getBoolean("store"))
        assertEquals("system prompt", json.getString("system_instruction"))
        val inputArr = json.getJSONArray("input")
        assertEquals(2, inputArr.length())
        assertEquals("text", inputArr.getJSONObject(0).getString("type"))
        assertEquals("image", inputArr.getJSONObject(1).getString("type"))
        assertEquals("image/jpeg", inputArr.getJSONObject(1).getString("mime_type"))
        assertEquals("YWJj", inputArr.getJSONObject(1).getString("data"))

        val rf = json.getJSONObject("response_format")
        assertEquals("text", rf.getString("type"))
        assertEquals("application/json", rf.getString("mime_type"))
        assertNotNull(rf.optJSONObject("schema"))
        assertEquals(512, json.getJSONObject("generation_config").getInt("max_output_tokens"))
    }

    @Test
    fun `接口地址校验仅接受 https 协议并规范化路径`() {
        assertEquals(
            GeminiClient.DEFAULT_BASE_URL,
            GeminiClient.normalizeBaseUrl(""),
        )
        assertEquals(
            "https://my-proxy.example.org",
            GeminiClient.normalizeBaseUrl("https://my-proxy.example.org/v1/interactions/"),
        )
        assertNull("必须拒绝明文 http", GeminiClient.normalizeBaseUrl("http://insecure.example.com"))
        assertNull("必须拒绝非法 URL", GeminiClient.normalizeBaseUrl("not-a-url"))
    }

    @Test
    fun `错误提示绝不回显 API Key 明文`() {
        val secretKey = "AIzaVerySecretKey987654321"
        val client = GeminiClient { _, _, _ ->
            GeminiClient.TransportResponse(
                401,
                """{"error":{"message":"API key $secretKey is invalid"}}""",
            )
        }
        val err = runCatching {
            client.createInteraction(apiKey = secretKey, textInput = "hi")
        }.exceptionOrNull()

        assertTrue(err is GeminiClient.GeminiException)
        val msg = err?.message.orEmpty()
        assertFalse("错误文案严禁泄露 API Key 明文: $msg", msg.contains(secretKey))
        assertTrue(msg.contains("API Key 无效"))
    }

    @Test
    fun `API Key 掩码格式化正确`() {
        assertEquals("", GeminiClient.maskApiKey(""))
        assertEquals("AIza••••5678", GeminiClient.maskApiKey("AIzaSyABC12345678"))
        assertEquals("••••67", GeminiClient.maskApiKey("1234567"))
    }

    @Test
    fun `AI 智能记账解析支持多笔金额转整数分、分类校验、账户匹配与标签清洗`() {
        val accounts = listOf(
            Account("campus:csu", "校园卡", AccountType.CAMPUS_CARD, enabled = true),
            Account(AccountIds.WECHAT, "微信", AccountType.WECHAT, enabled = true),
            Account(AccountIds.ALIPAY, "支付宝", AccountType.ALIPAY, enabled = true),
        )
        val fakeResponseJson = JSONObject()
            .put(
                "entries",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("merchant", "二食堂麻辣烫")
                            .put("amount_yuan", 18.5)
                            .put("is_income", false)
                            .put("category", "餐饮/食堂")
                            .put("account_name", "校园卡")
                            .put("date_time", "2026-12-25 12:15")
                            .put("note", "午餐")
                            .put("tags", JSONArray(listOf("#必要", "食堂,拼单"))),
                    )
                    .put(
                        JSONObject()
                            .put("merchant", "瑞幸咖啡")
                            .put("amount_yuan", "9.90")
                            .put("is_income", false)
                            .put("category", "不存在的幻觉分类")
                            .put("account_name", "支付宝花呗")
                            .put("date_time", "")
                            .put("note", "生椰拿铁")
                            .put("tags", JSONArray()),
                    )
                    // 0 元和负额幻觉应被严格过滤
                    .put(
                        JSONObject()
                            .put("merchant", "无效项")
                            .put("amount_yuan", 0)
                            .put("is_income", false)
                            .put("category", "其他"),
                    )
                    .put(
                        JSONObject()
                            .put("merchant", "兼职稿费")
                            .put("amount_yuan", 300)
                            .put("is_income", true)
                            .put("category", "收入/工资兼职")
                            .put("account_name", "微信零钱"),
                    ),
            )
            .toString()

        val fakeClient = GeminiClient { _, _, _ ->
            val wrapped = JSONObject()
                .put("status", "completed")
                .put(
                    "steps",
                    JSONArray().put(
                        JSONObject()
                            .put("type", "model_output")
                            .put(
                                "content",
                                JSONArray().put(
                                    JSONObject().put("type", "text").put("text", fakeResponseJson),
                                ),
                            ),
                    ),
                )
            GeminiClient.TransportResponse(200, wrapped.toString())
        }

        val assistant = GeminiAssistant(fakeClient)
        val parsed = assistant.parseQuickEntries(
            apiKey = "AIzaTest12345678",
            model = GeminiClient.DEFAULT_MODEL,
            baseUrl = GeminiClient.DEFAULT_BASE_URL,
            userText = "中午二食堂18.5，下午瑞幸9.9用支付宝，收到稿费300进微信",
            accounts = accounts,
            customCategories = emptyList(),
            availableTags = EntryTags.DEFAULT_TAGS,
            nowEpochMillis = 1_798_171_200_000L,
            timeZoneId = "Asia/Shanghai",
        )

        assertEquals(3, parsed.size)

        val e1 = parsed[0]
        assertEquals("二食堂麻辣烫", e1.merchant)
        assertEquals(1850L, e1.amountCents)
        assertFalse(e1.isIncome)
        assertEquals("餐饮/食堂", e1.category)
        assertEquals("campus:csu", e1.accountId)
        assertEquals(listOf("必要", "食堂拼单"), e1.tags)

        val e2 = parsed[1]
        assertEquals("瑞幸咖啡", e2.merchant)
        assertEquals(990L, e2.amountCents)
        // 不合法的幻觉分类应由 AutoCategory 本地规则接管为 餐饮/饮品
        assertEquals("餐饮/饮品", e2.category)
        assertEquals(AccountIds.ALIPAY, e2.accountId)

        val e3 = parsed[2]
        assertEquals(30000L, e3.amountCents)
        assertTrue(e3.isIncome)
        assertEquals(AccountIds.WECHAT, e3.accountId)
        assertEquals("收入/工资兼职", e3.category)
    }

    @Test
    fun `脱敏统计摘要排除内部转账与待确认记录且不泄露 rawText 与敏感备注`() {
        val entries = listOf(
            LedgerEntry(
                orderId = "E1", timeText = "2026-12-01 12:00:00", epochMillis = 1_796_097_600_000L,
                amountCents = 2500, isIncome = false, kind = "消费",
                merchant = "二食堂", payName = "校园卡", balanceCents = 0, toAccount = "",
                category = "餐饮/食堂", note = "秘密个人笔记", manual = false,
                rawText = "SECRET_CHAT_RAW_TEXT_SHOULD_NOT_LEAK",
                tags = listOf("必要"),
            ),
            LedgerEntry(
                orderId = "E2", timeText = "2026-12-02 18:00:00", epochMillis = 1_796_205_600_000L,
                amountCents = 20000, isIncome = false, kind = "充值",
                merchant = "微信转校园卡", payName = "微信", balanceCents = 0, toAccount = "",
                category = "充值", note = "", manual = false,
                isTransfer = true, transferGroupId = "tg1",
            ),
            LedgerEntry(
                orderId = "E3", timeText = "2026-12-03 10:00:00", epochMillis = 1_796_263_200_000L,
                amountCents = 0, isIncome = false, kind = LedgerRepository.KIND_NEEDS_REVIEW,
                merchant = "待确认红包", payName = "", balanceCents = 0, toAccount = "",
                category = "其他", note = "", manual = false,
            ),
        )

        val digest = GeminiAssistant.buildStatsDigest(
            periodLabel = "2026-12",
            isMonthly = true,
            periodEntries = entries,
            budgetLabel = "月度预算 ¥1500.00",
        )
        assertEquals(1, digest.entryCount)
        assertEquals(2500L, digest.expenseCents)
        assertEquals(0L, digest.incomeCents)
        assertEquals("餐饮", digest.topCategories.first().name)
        assertEquals(100, digest.topCategories.first().percent)

        val prompt = GeminiAssistant.formatDigestPrompt(digest)
        assertFalse("脱敏提示词绝不能包含 rawText", prompt.contains("SECRET_CHAT_RAW_TEXT"))
        assertFalse("脱敏提示词绝不能包含个人备注原文", prompt.contains("秘密个人笔记"))
        assertFalse("脱敏提示词不应包含内部转账", prompt.contains("微信转校园卡"))
        assertTrue(prompt.contains("25.00元"))
        assertTrue(prompt.contains("#必要"))
    }

    @Test
    fun `消费洞察解析返回完整结构化字段`() {
        val raw = """
            {
              "headline": "本月餐饮占比偏高但整体结余健康",
              "summary": "2026-12 共支出 650.00 元，结余 350.00 元，整体控制在预算内。",
              "highlights": ["餐饮支出占 62%", "校园卡消费稳定"],
              "warnings": ["饮品频次较上月上升"],
              "suggestions": ["将每周奶茶次数控制在 2 次以内", "继续保持食堂就餐习惯"]
            }
        """.trimIndent()
        val insight = GeminiAssistant.parseInsightResponse(raw)
        assertEquals("本月餐饮占比偏高但整体结余健康", insight.headline)
        assertEquals(2, insight.highlights.size)
        assertEquals(1, insight.warnings.size)
        assertEquals(2, insight.suggestions.size)
    }

    @Test
    fun `备份白名单绝不导出任何 Gemini API Key 相关字段`() {
        val safe = BackupManager.filterSafePreferences(
            mapOf(
                "school_id" to "csu",
                "gemini_api_key" to "AIzaSecret",
                "gemini_api_key_iv" to "iv",
                "gemini_api_key_ciphertext" to "ct",
            ),
        )
        assertTrue(safe.containsKey("school_id"))
        assertFalse(safe.keys.any { it.contains("api_key", ignoreCase = true) })
    }

    @Test
    fun `OpenAI 兼容协议正确拼接 DeepSeek、通义千问、智谱等厂商端点并携带 Bearer 头与多模态图片`() {
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            GeminiClient.resolveOpenAiChatEndpoint("https://api.deepseek.com"),
        )
        assertEquals(
            "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions",
            GeminiClient.resolveOpenAiChatEndpoint("https://dashscope.aliyuncs.com/compatible-mode/v1"),
        )
        assertEquals(
            "https://open.bigmodel.cn/api/paas/v4/chat/completions",
            GeminiClient.resolveOpenAiChatEndpoint("https://open.bigmodel.cn/api/paas/v4"),
        )

        var capturedUrl = ""
        var capturedHeaders = emptyMap<String, String>()
        var capturedBody = ""

        val fakeClient = GeminiClient { url, headers, body ->
            capturedUrl = url
            capturedHeaders = headers
            capturedBody = body
            val resp = JSONObject().put(
                "choices",
                JSONArray().put(
                    JSONObject().put(
                        "message",
                        JSONObject().put(
                            "content",
                            """{"entries":[{"merchant":"食堂盖浇饭","amount_yuan":15.5,"is_income":false,"category":"餐饮/食堂","account_name":"微信"}]}""",
                        ),
                    ),
                ),
            )
            GeminiClient.TransportResponse(200, resp.toString())
        }

        val assistant = GeminiAssistant(fakeClient)
        val parsed = assistant.parseQuickEntries(
            apiKey = "sk-deepseek-test-key-123456",
            model = "deepseek-chat",
            baseUrl = "https://api.deepseek.com",
            userText = "午饭食堂盖浇饭15.5用微信",
            imageJpegBase64 = "YWJj",
            accounts = listOf(Account(AccountIds.WECHAT, "微信", AccountType.WECHAT, enabled = true)),
            customCategories = emptyList(),
            availableTags = EntryTags.DEFAULT_TAGS,
            protocol = GeminiClient.ApiProtocol.OPENAI_COMPATIBLE,
        )

        assertEquals("https://api.deepseek.com/v1/chat/completions", capturedUrl)
        assertEquals("Bearer sk-deepseek-test-key-123456", capturedHeaders["Authorization"])
        val json = JSONObject(capturedBody)
        assertEquals("deepseek-chat", json.getString("model"))
        assertEquals("json_object", json.getJSONObject("response_format").getString("type"))
        val userContent = json.getJSONArray("messages").getJSONObject(1).getJSONArray("content")
        assertEquals("image_url", userContent.getJSONObject(1).getString("type"))
        assertTrue(
            userContent.getJSONObject(1).getJSONObject("image_url").getString("url")
                .startsWith("data:image/jpeg;base64,"),
        )

        assertEquals(1, parsed.size)
        assertEquals("食堂盖浇饭", parsed[0].merchant)
        assertEquals(1550L, parsed[0].amountCents)
        assertEquals(AccountIds.WECHAT, parsed[0].accountId)
    }

    @Test
    fun `纯文本模型收到图片报错时给出清晰中文视觉模型提示`() {
        val client = GeminiClient { _, _, _ ->
            GeminiClient.TransportResponse(
                400,
                """{"error":{"message":"This model does not support image_url input"}}""",
            )
        }
        val err = runCatching {
            client.createInteraction(
                apiKey = "sk-test-12345678",
                model = "deepseek-chat",
                baseUrl = "https://api.deepseek.com",
                textInput = "帮我识图",
                images = listOf(GeminiClient.ImagePart("image/jpeg", "YWJj")),
                protocol = GeminiClient.ApiProtocol.OPENAI_COMPATIBLE,
            )
        }.exceptionOrNull()

        assertTrue(err is GeminiClient.GeminiException)
        assertTrue(err?.message.orEmpty().contains("不支持图片识别"))
    }

    @Test
    fun `自定义日期区间筛选闭区间精确生效并支持补充关注问题分析`() {
        val t1 = com.morchid.ecardledger.data.school.SchoolTime.parseWallClock("2026-12-01 08:30:00", "Asia/Shanghai")!!
        val t2 = com.morchid.ecardledger.data.school.SchoolTime.parseWallClock("2026-12-10 23:59:50", "Asia/Shanghai")!!
        val t3 = com.morchid.ecardledger.data.school.SchoolTime.parseWallClock("2026-12-11 00:01:00", "Asia/Shanghai")!!
        val list = listOf(
            LedgerEntry(
                orderId = "D1", timeText = "2026-12-01 08:30:00", epochMillis = t1,
                amountCents = 1200, isIncome = false, kind = "消费",
                merchant = "早餐店", payName = "微信", balanceCents = 0, toAccount = "",
                category = "餐饮/食堂", note = "", manual = false,
            ),
            LedgerEntry(
                orderId = "D2", timeText = "2026-12-10 23:59:50", epochMillis = t2,
                amountCents = 2800, isIncome = false, kind = "消费",
                merchant = "喜茶", payName = "微信", balanceCents = 0, toAccount = "",
                category = "餐饮/饮品", note = "", manual = false,
            ),
            LedgerEntry(
                orderId = "D3", timeText = "2026-12-11 00:01:00", epochMillis = t3,
                amountCents = 9900, isIncome = false, kind = "消费",
                merchant = "次日消费", payName = "微信", balanceCents = 0, toAccount = "",
                category = "购物/日用品", note = "", manual = false,
            ),
        )

        val ranged = GeminiAssistant.filterEntriesByDateRange(list, "2026-12-01", "2026-12-10")
        assertNotNull(ranged)
        assertEquals(listOf("D1", "D2"), ranged!!.map { it.orderId })
        assertNull("开始晚于结束应返回 null", GeminiAssistant.filterEntriesByDateRange(list, "2026-12-12", "2026-12-10"))

        var sentBody = ""
        val fakeClient = GeminiClient { _, _, body ->
            sentBody = body
            val resp = JSONObject().put(
                "choices",
                JSONArray().put(
                    JSONObject().put(
                        "message",
                        JSONObject().put(
                            "content",
                            """{"headline":"饮品占比偏高","summary":"10天内饮品花28元占70%","highlights":["早餐稳定"],"warnings":["饮品偏多"],"suggestions":["每周少喝1杯奶茶"]}""",
                        ),
                    ),
                ),
            )
            GeminiClient.TransportResponse(200, resp.toString())
        }
        val digest = GeminiAssistant.buildStatsDigest("2026-12-01 ~ 2026-12-10", isMonthly = false, periodEntries = ranged)
        val insight = GeminiAssistant(fakeClient).analyzeSpending(
            apiKey = "sk-test-12345678",
            model = "deepseek-chat",
            baseUrl = "https://api.deepseek.com",
            digest = digest,
            protocol = GeminiClient.ApiProtocol.OPENAI_COMPATIBLE,
            customQuestion = "饮品是不是花太多了？",
        )
        assertEquals("饮品占比偏高", insight.headline)
        assertTrue("应把用户的补充关注问题传给模型", sentBody.contains("饮品是不是花太多了？"))
    }

    @Test
    fun `OpenAI 兼容接口遇到 response_format 400 自动剥离降级重试，并从推理文本中提取平衡 JSON`() {
        val bodies = ArrayList<String>()
        val fakeClient = GeminiClient { _, _, body ->
            bodies += body
            if (bodies.size == 1) {
                GeminiClient.TransportResponse(
                    400,
                    """{"error":{"message":"Unsupported parameter: response_format json_object is not supported for this reasoning model"}}""",
                )
            } else {
                val proseWrapped = """好的，已为您解析完成：{"entries":[{"merchant":"图书馆文印","amount_yuan":3.5,"is_income":false,"category":"学习/打印"}]} 以上是结果。"""
                val resp = JSONObject().put(
                    "choices",
                    JSONArray().put(
                        JSONObject().put(
                            "message",
                            JSONObject().put("content", proseWrapped),
                        ),
                    ),
                )
                GeminiClient.TransportResponse(200, resp.toString())
            }
        }

        val parsed = GeminiAssistant(fakeClient).parseQuickEntries(
            apiKey = "sk-r1-test-key-123456",
            model = "deepseek-reasoner",
            baseUrl = "https://api.deepseek.com",
            userText = "图书馆打印3.5元",
            accounts = listOf(Account(AccountIds.WECHAT, "微信", AccountType.WECHAT, enabled = true)),
            customCategories = emptyList(),
            availableTags = EntryTags.DEFAULT_TAGS,
            protocol = GeminiClient.ApiProtocol.OPENAI_COMPATIBLE,
        )

        assertEquals("首次 400 后应自动降级重试 1 次", 2, bodies.size)
        val firstReq = JSONObject(bodies[0])
        val retryReq = JSONObject(bodies[1])
        assertTrue(firstReq.has("response_format"))
        assertFalse("降级重试不应再携带 response_format", retryReq.has("response_format"))
        assertFalse("降级重试不应再携带 temperature", retryReq.has("temperature"))

        assertEquals(1, parsed.size)
        assertEquals("图书馆文印", parsed[0].merchant)
        assertEquals(350L, parsed[0].amountCents)
        assertEquals("学习/打印", parsed[0].category)
    }
}
