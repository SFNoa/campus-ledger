package com.morchid.ecardledger.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 极简多模型 AI 客户端（零新增第三方依赖，直接复用 JDK HttpURLConnection + org.json）。
 *
 * 支持两种主流协议：
 *  1. **Gemini Interactions API v1**（`POST {baseUrl}/v1/interactions`，`x-goog-api-key`，强制 `store=false`）；
 *  2. **OpenAI 兼容 Chat Completions 协议**（`POST {baseUrl}/.../chat/completions`，`Authorization: Bearer`，
 *     无缝接入 DeepSeek、通义千问 Qwen、Kimi、智谱 GLM、OpenAI、OpenRouter、硅基流动、火山方舟等）。
 *
 * 隐私与安全约束：
 *  - 仅在用户主动触发 AI 功能时调用，绝不随后台服务自动联网；
 *  - API Key 仅通过请求头发送，绝不拼进 URL、绝不回显在错误文案中；
 *  - 接口基址强制校验 `https://`，兼容官方端点及用户自建 HTTPS 代理。
 */
open class GeminiClient(
    private val transport: Transport = DefaultTransport,
) {
    fun interface Transport {
        fun postJson(
            url: String,
            headers: Map<String, String>,
            body: String,
        ): TransportResponse
    }

    data class TransportResponse(
        val status: Int,
        val body: String,
    )

    data class ImagePart(
        val mimeType: String,
        val base64Data: String,
    )

    enum class ApiProtocol(val label: String) {
        GEMINI_INTERACTIONS("Gemini Interactions v1"),
        OPENAI_COMPATIBLE("OpenAI 兼容协议"),
        ;

        companion object {
            fun byName(raw: String?): ApiProtocol =
                entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: GEMINI_INTERACTIONS
        }
    }

    data class ModelOption(
        val id: String,
        val label: String,
        val description: String,
    )

    data class ProviderPreset(
        val id: String,
        val label: String,
        val protocol: ApiProtocol,
        val baseUrl: String,
        val defaultModel: String,
        val models: List<String>,
        val supportsVision: Boolean,
        val hint: String,
    )

    class GeminiException(message: String, val httpStatus: Int? = null) : Exception(message)

    /**
     * 统一调用入口：按 [protocol] 分发至 Gemini Interactions v1 或 OpenAI 兼容 Chat Completions。
     */
    open fun createInteraction(
        apiKey: String,
        model: String = DEFAULT_MODEL,
        baseUrl: String = DEFAULT_BASE_URL,
        systemInstruction: String? = null,
        textInput: String,
        images: List<ImagePart> = emptyList(),
        jsonSchema: JSONObject? = null,
        maxOutputTokens: Int? = null,
        protocol: ApiProtocol = ApiProtocol.GEMINI_INTERACTIONS,
    ): String {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            throw GeminiException("尚未配置 AI API Key，请先在「我的 → AI 记账助手」中填写")
        }
        val normalizedBase = normalizeBaseUrl(baseUrl, protocol)
            ?: throw GeminiException("接口地址必须是以 https:// 开头的合法网址")
        val cleanModel = model.trim().ifEmpty { DEFAULT_MODEL }

        val endpoint: String
        val headers: Map<String, String>
        val payload: JSONObject

        when (protocol) {
            ApiProtocol.GEMINI_INTERACTIONS -> {
                endpoint = "$normalizedBase/v1/interactions"
                headers = mapOf(
                    "x-goog-api-key" to cleanKey,
                    "Content-Type" to "application/json; charset=UTF-8",
                    "Accept" to "application/json",
                )
                payload = buildRequestPayload(
                    model = cleanModel,
                    systemInstruction = systemInstruction,
                    textInput = textInput,
                    images = images,
                    jsonSchema = jsonSchema,
                    maxOutputTokens = maxOutputTokens,
                )
            }

            ApiProtocol.OPENAI_COMPATIBLE -> {
                endpoint = resolveOpenAiChatEndpoint(normalizedBase)
                headers = mapOf(
                    "Authorization" to "Bearer $cleanKey",
                    "Content-Type" to "application/json; charset=UTF-8",
                    "Accept" to "application/json",
                )
                payload = buildOpenAiPayload(
                    model = cleanModel,
                    systemInstruction = systemInstruction,
                    textInput = textInput,
                    images = images,
                    expectJson = jsonSchema != null,
                    maxOutputTokens = maxOutputTokens,
                )
            }
        }

        var resp = try {
            transport.postJson(endpoint, headers, payload.toString())
        } catch (e: Exception) {
            val detail = sanitizeErrorDetail(e.message, cleanKey)
            throw GeminiException("无法连接到 AI 服务：$detail")
        }

        // OpenAI 兼容端点自动降级重试：部分推理/视觉模型（如 deepseek-reasoner、glm-4v 等）
        // 不接受 response_format: json_object 或 temperature，遇到 400 时静默剥离后重试一次
        if (protocol == ApiProtocol.OPENAI_COMPATIBLE &&
            resp.status == 400 &&
            shouldRetryWithoutOpenAiStrictOptions(resp.body)
        ) {
            val fallbackPayload = buildOpenAiPayload(
                model = cleanModel,
                systemInstruction = systemInstruction,
                textInput = textInput,
                images = images,
                expectJson = false,
                maxOutputTokens = maxOutputTokens,
                includeTemperature = false,
            )
            resp = try {
                transport.postJson(endpoint, headers, fallbackPayload.toString())
            } catch (e: Exception) {
                val detail = sanitizeErrorDetail(e.message, cleanKey)
                throw GeminiException("无法连接到 AI 服务：$detail")
            }
        }

        if (resp.status !in 200..299) {
            throw GeminiException(
                formatHttpError(resp.status, resp.body, cleanKey, hasImages = images.isNotEmpty()),
                httpStatus = resp.status,
            )
        }

        val output = when (protocol) {
            ApiProtocol.GEMINI_INTERACTIONS -> extractOutputText(resp.body)
            ApiProtocol.OPENAI_COMPATIBLE -> extractOpenAiContent(resp.body)
        }
        return output ?: throw GeminiException("AI 返回结果为空，请稍后重试")
    }

    /** 轻量连通性测试：验证 API Key、协议、接口地址与所选模型是否可用 */
    open fun testConnection(
        apiKey: String,
        model: String = DEFAULT_MODEL,
        baseUrl: String = DEFAULT_BASE_URL,
        protocol: ApiProtocol = ApiProtocol.GEMINI_INTERACTIONS,
    ): String {
        val text = createInteraction(
            apiKey = apiKey,
            model = model,
            baseUrl = baseUrl,
            textInput = "Reply with OK only.",
            maxOutputTokens = 16,
            protocol = protocol,
        )
        return text.trim().ifEmpty { "OK" }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com"
        const val DEFAULT_MODEL = "gemini-helium"
        const val DEFAULT_PROVIDER_ID = "gemini"

        val SUPPORTED_MODELS: List<ModelOption> = listOf(
            ModelOption(
                id = "gemini-helium",
                label = "Gemini Helium",
                description = "默认推荐 · 响应快且省额度，适合日常记账与消费分析",
            ),
            ModelOption(
                id = "gemini-3.5-flash-lite",
                label = "Gemini 3.5 Flash-Lite",
                description = "极速轻量 · 最低成本，适合高频一句话记账",
            ),
            ModelOption(
                id = "gemini-4-neon",
                label = "Gemini 4 Neon",
                description = "高智推理 · 适合复杂长小票识别与深度月度诊断",
            ),
        )

        /** 常用大模型厂商预设（支持一键填入，也允许自由修改模型名与 HTTPS 代理地址） */
        val PROVIDER_PRESETS: List<ProviderPreset> = listOf(
            ProviderPreset(
                id = "gemini",
                label = "Gemini",
                protocol = ApiProtocol.GEMINI_INTERACTIONS,
                baseUrl = DEFAULT_BASE_URL,
                defaultModel = DEFAULT_MODEL,
                models = listOf("gemini-helium", "gemini-3.5-flash-lite", "gemini-4-neon"),
                supportsVision = true,
                hint = "Google 官方 Interactions API v1，强制 store=false，支持文字与小票识图",
            ),
            ProviderPreset(
                id = "deepseek",
                label = "DeepSeek",
                protocol = ApiProtocol.OPENAI_COMPATIBLE,
                baseUrl = "https://api.deepseek.com",
                defaultModel = "deepseek-chat",
                models = listOf("deepseek-chat", "deepseek-reasoner"),
                supportsVision = false,
                hint = "国内直连速度快、成本低，适合一句话多笔记账与消费洞察（暂不支持图片）",
            ),
            ProviderPreset(
                id = "qwen",
                label = "通义千问",
                protocol = ApiProtocol.OPENAI_COMPATIBLE,
                baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
                defaultModel = "qwen-plus",
                models = listOf("qwen-plus", "qwen-turbo", "qwen-vl-max"),
                supportsVision = true,
                hint = "阿里云百炼 OpenAI 兼容接口，选用 qwen-vl-max 可支持小票识图",
            ),
            ProviderPreset(
                id = "kimi",
                label = "Kimi",
                protocol = ApiProtocol.OPENAI_COMPATIBLE,
                baseUrl = "https://api.moonshot.cn/v1",
                defaultModel = "moonshot-v1-8k",
                models = listOf("moonshot-v1-8k", "moonshot-v1-32k"),
                supportsVision = false,
                hint = "月之暗面 Moonshot 接口，中文语境与账单摘要表现流畅",
            ),
            ProviderPreset(
                id = "zhipu",
                label = "智谱 GLM",
                protocol = ApiProtocol.OPENAI_COMPATIBLE,
                baseUrl = "https://open.bigmodel.cn/api/paas/v4",
                defaultModel = "glm-4-flash",
                models = listOf("glm-4-flash", "glm-4-plus", "glm-4v-flash"),
                supportsVision = true,
                hint = "智谱开放平台，glm-4-flash 轻量高速，glm-4v-flash 支持小票识图",
            ),
            ProviderPreset(
                id = "openai",
                label = "OpenAI / 自定义",
                protocol = ApiProtocol.OPENAI_COMPATIBLE,
                baseUrl = "https://api.openai.com/v1",
                defaultModel = "gpt-4o-mini",
                models = listOf("gpt-4o-mini", "gpt-4o"),
                supportsVision = true,
                hint = "兼容 OpenAI、OpenRouter、硅基流动、火山方舟(豆包)、OneAPI 等任意标准接口",
            ),
        )

        fun presetById(id: String?): ProviderPreset =
            PROVIDER_PRESETS.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: PROVIDER_PRESETS.first()

        /** 校验并规范化接口基址（仅接受 https://） */
        fun normalizeBaseUrl(
            raw: String?,
            protocol: ApiProtocol = ApiProtocol.GEMINI_INTERACTIONS,
        ): String? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) {
                return if (protocol == ApiProtocol.GEMINI_INTERACTIONS) DEFAULT_BASE_URL else null
            }
            val parsed = runCatching { URL(trimmed) }.getOrNull() ?: return null
            if (!parsed.protocol.equals("https", ignoreCase = true)) return null
            if (parsed.host.isNullOrBlank()) return null
            val cleaned = trimmed.trimEnd('/')
            return if (protocol == ApiProtocol.GEMINI_INTERACTIONS) {
                cleaned
                    .removeSuffix("/v1/interactions")
                    .removeSuffix("/v1")
                    .trimEnd('/')
            } else {
                cleaned
            }
        }

        /** 智能拼接 OpenAI 兼容 Chat Completions 端点，兼容含 /v1 /v3 /v4 /chat/completions 的各种厂商基址 */
        internal fun resolveOpenAiChatEndpoint(normalizedBase: String): String {
            val clean = normalizedBase.trimEnd('/')
            if (clean.endsWith("/chat/completions")) return clean
            if (Regex(".*/v\\d+$").matches(clean)) return "$clean/chat/completions"
            return "$clean/v1/chat/completions"
        }

        /** 对 API Key 做掩码展示（仅保留前后少量字符） */
        fun maskApiKey(apiKey: String?): String {
            val clean = apiKey?.trim().orEmpty()
            if (clean.isEmpty()) return ""
            if (clean.length <= 8) return "••••${clean.takeLast(2)}"
            return "${clean.take(4)}••••${clean.takeLast(4)}"
        }

        internal fun buildRequestPayload(
            model: String,
            systemInstruction: String?,
            textInput: String,
            images: List<ImagePart>,
            jsonSchema: JSONObject?,
            maxOutputTokens: Int?,
        ): JSONObject {
            val root = JSONObject()
                .put("model", model)
                // 隐私保护：禁止服务端保存请求与响应
                .put("store", false)

            if (!systemInstruction.isNullOrBlank()) {
                root.put("system_instruction", systemInstruction.trim())
            }

            if (images.isEmpty()) {
                root.put("input", textInput)
            } else {
                val contentArray = JSONArray()
                if (textInput.isNotBlank()) {
                    contentArray.put(
                        JSONObject()
                            .put("type", "text")
                            .put("text", textInput),
                    )
                }
                images.forEach { img ->
                    contentArray.put(
                        JSONObject()
                            .put("type", "image")
                            .put("mime_type", img.mimeType)
                            .put("data", img.base64Data),
                    )
                }
                root.put("input", contentArray)
            }

            if (jsonSchema != null) {
                root.put(
                    "response_format",
                    JSONObject()
                        .put("type", "text")
                        .put("mime_type", "application/json")
                        .put("schema", jsonSchema),
                )
            }

            if (maxOutputTokens != null && maxOutputTokens > 0) {
                root.put(
                    "generation_config",
                    JSONObject().put("max_output_tokens", maxOutputTokens),
                )
            }

            return root
        }

        internal fun buildOpenAiPayload(
            model: String,
            systemInstruction: String?,
            textInput: String,
            images: List<ImagePart>,
            expectJson: Boolean,
            maxOutputTokens: Int?,
            includeTemperature: Boolean = true,
        ): JSONObject {
            val messages = JSONArray()
            if (!systemInstruction.isNullOrBlank()) {
                messages.put(
                    JSONObject()
                        .put("role", "system")
                        .put("content", systemInstruction.trim()),
                )
            }
            val userMsg = JSONObject().put("role", "user")
            if (images.isEmpty()) {
                userMsg.put("content", textInput)
            } else {
                val parts = JSONArray()
                if (textInput.isNotBlank()) {
                    parts.put(
                        JSONObject()
                            .put("type", "text")
                            .put("text", textInput),
                    )
                }
                images.forEach { img ->
                    parts.put(
                        JSONObject()
                            .put("type", "image_url")
                            .put(
                                "image_url",
                                JSONObject().put("url", "data:${img.mimeType};base64,${img.base64Data}"),
                            ),
                    )
                }
                userMsg.put("content", parts)
            }
            messages.put(userMsg)

            val root = JSONObject()
                .put("model", model)
                .put("messages", messages)

            if (includeTemperature) {
                root.put("temperature", 0.2)
            }

            if (expectJson) {
                root.put("response_format", JSONObject().put("type", "json_object"))
            }
            if (maxOutputTokens != null && maxOutputTokens > 0) {
                root.put("max_tokens", maxOutputTokens)
            }
            return root
        }

        internal fun shouldRetryWithoutOpenAiStrictOptions(errorBody: String): Boolean {
            val lower = errorBody.lowercase()
            return lower.contains("response_format") ||
                lower.contains("json_object") ||
                lower.contains("temperature")
        }

        /**
         * 按 Interactions API v1 规范提取 `output_text`：
         * 取 `steps` 中末尾连续的 `model_output` 步骤里的所有 `text` 内容并拼接。
         */
        internal fun extractOutputText(responseJson: String): String? {
            val root = runCatching { JSONObject(responseJson) }.getOrNull() ?: return null
            val status = root.optString("status")
            if (status.equals("failed", ignoreCase = true)) {
                val errMsg = root.optJSONArray("errors")
                    ?.optJSONObject(0)
                    ?.optString("message")
                    ?.takeIf { it.isNotBlank() }
                    ?: "请求执行失败"
                throw GeminiException("AI 处理失败：$errMsg")
            }

            val steps = root.optJSONArray("steps")
            if (steps != null && steps.length() > 0) {
                val trailingModelOutputs = ArrayList<JSONObject>()
                for (i in steps.length() - 1 downTo 0) {
                    val step = steps.optJSONObject(i) ?: continue
                    val type = step.optString("type")
                    if (type == "model_output") {
                        trailingModelOutputs.add(step)
                    } else if (trailingModelOutputs.isNotEmpty()) {
                        break
                    }
                }
                if (trailingModelOutputs.isNotEmpty()) {
                    trailingModelOutputs.reverse()
                    val sb = StringBuilder()
                    trailingModelOutputs.forEach { step ->
                        val content = step.optJSONArray("content") ?: return@forEach
                        for (j in 0 until content.length()) {
                            val item = content.optJSONObject(j) ?: continue
                            if (item.optString("type") == "text") {
                                sb.append(item.optString("text"))
                            }
                        }
                    }
                    val text = sb.toString().trim()
                    if (text.isNotEmpty()) return text
                }
            }

            // 兼容少量代理直接返回顶层 output_text 字段
            return root.optString("output_text").trim().takeIf { it.isNotEmpty() }
        }

        /** 按 OpenAI Chat Completions 规范提取 `choices[0].message.content` */
        internal fun extractOpenAiContent(responseJson: String): String? {
            val root = runCatching { JSONObject(responseJson) }.getOrNull() ?: return null
            val msg = root.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?: return null
            val content = msg.opt("content") ?: return null
            return when (content) {
                is String -> content.trim().takeIf { it.isNotEmpty() }
                is JSONArray -> buildString {
                    for (i in 0 until content.length()) {
                        val part = content.optJSONObject(i) ?: continue
                        if (part.optString("type") == "text") {
                            append(part.optString("text"))
                        }
                    }
                }.trim().takeIf { it.isNotEmpty() }
                else -> content.toString().trim().takeIf { it.isNotEmpty() }
            }
        }

        private fun formatHttpError(
            status: Int,
            body: String,
            apiKey: String,
            hasImages: Boolean = false,
        ): String {
            val serverMessage = runCatching {
                val root = JSONObject(body)
                root.optJSONObject("error")?.optString("message")
                    ?.takeIf { it.isNotBlank() }
                    ?: root.optString("message").takeIf { it.isNotBlank() }
            }.getOrNull()

            val lowerMsg = serverMessage?.lowercase().orEmpty()
            if (hasImages && status == 400 &&
                (lowerMsg.contains("image") || lowerMsg.contains("vision") || lowerMsg.contains("multimodal"))
            ) {
                return "当前模型不支持图片识别，请切换到支持视觉的模型（如 Gemini / qwen-vl-max / glm-4v-flash / gpt-4o）或仅用文字描述"
            }

            val hint = when (status) {
                400 -> "请求参数不被接受"
                401, 403 -> "API Key 无效、已过期或无权限访问该模型"
                404 -> "所选模型或接口地址不可用"
                429 -> "请求过于频繁或额度已达上限，请稍后再试"
                in 500..599 -> "AI 服务暂时繁忙，请稍后重试"
                else -> "接口返回异常（HTTP $status）"
            }
            val safeDetail = sanitizeErrorDetail(serverMessage, apiKey)
            return if (safeDetail.isNotEmpty()) "$hint（$safeDetail）" else hint
        }

        private fun sanitizeErrorDetail(detail: String?, apiKey: String): String {
            val raw = detail?.trim().orEmpty()
            if (raw.isEmpty()) return ""
            val redacted = if (apiKey.length >= 6) raw.replace(apiKey, "[REDACTED]") else raw
            return redacted.take(180)
        }

        private val DefaultTransport = Transport { url, headers, body ->
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 45_000
                doOutput = true
                setRequestProperty("User-Agent", "EcardLedger-Android/1.0")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            try {
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val status = conn.responseCode
                val stream = if (status >= 400) conn.errorStream else conn.inputStream
                val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
                TransportResponse(status, text)
            } finally {
                conn.disconnect()
            }
        }
    }
}
