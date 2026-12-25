package com.morchid.ecardledger.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 用 Android Keystore 里生成的一把 AES 密钥加密学号密码与网页登录会话，密文存 SharedPreferences。
 * 密钥由系统密钥库保管、不出应用，磁盘上不会出现明文密码、JWT 或会话 Cookie。
 */
class CredentialStore(context: Context) {

    data class WebSession(
        val token: String,
        val cookieHeader: String,
        val userAgent: String,
    )

    private val prefs = context.getSharedPreferences("ecard_credentials", Context.MODE_PRIVATE)

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: String): Pair<String, String> {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) to
            Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    private fun decrypt(ivBase64: String, ctBase64: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            secretKey(),
            GCMParameterSpec(128, Base64.decode(ivBase64, Base64.NO_WRAP)),
        )
        return String(cipher.doFinal(Base64.decode(ctBase64, Base64.NO_WRAP)), Charsets.UTF_8)
    }

    /**
     * 加密保存凭据。
     *
     * @return true 表示已保存；Keystore 不可用或加密失败时返回 false，**不抛异常**。
     *   这一点很关键：保存凭据失败不该把已经成功的登录流程一起带崩
     *   （登录本身只依赖网络，和密钥库可用性无关）。
     */
    fun save(username: String, password: String): Boolean = runCatching {
        val (iv, ct) = encrypt(password)
        prefs.edit()
            .putString(KEY_USERNAME, username)
            .putString(KEY_IV, iv)
            .putString(KEY_CIPHERTEXT, ct)
            .apply()
        true
    }.getOrDefault(false)

    /** @return 学号 to 密码；没有或解不开则返回 null */
    fun load(): Pair<String, String>? {
        val username = prefs.getString(KEY_USERNAME, null) ?: return null
        val iv = prefs.getString(KEY_IV, null) ?: return null
        val ct = prefs.getString(KEY_CIPHERTEXT, null) ?: return null
        return runCatching { username to decrypt(iv, ct) }.getOrNull()
    }

    fun hasCredentials(): Boolean = prefs.contains(KEY_CIPHERTEXT)

    /**
     * 加密保存网页登录会话（token + cookie + User-Agent）。
     * 与账号密码等价，绝不明文落进未加密的 SQLite meta 表。
     */
    fun saveWebSession(session: WebSession): Boolean = runCatching {
        val payload = JSONObject()
            .put("token", session.token)
            .put("cookie", session.cookieHeader)
            .put("ua", session.userAgent)
            .toString()
        val (iv, ct) = encrypt(payload)
        prefs.edit()
            .putString(KEY_WEB_IV, iv)
            .putString(KEY_WEB_CIPHERTEXT, ct)
            .apply()
        true
    }.getOrDefault(false)

    fun loadWebSession(): WebSession? {
        val iv = prefs.getString(KEY_WEB_IV, null) ?: return null
        val ct = prefs.getString(KEY_WEB_CIPHERTEXT, null) ?: return null
        return runCatching {
            val json = JSONObject(decrypt(iv, ct))
            val token = json.optString("token").trim()
            if (token.isEmpty()) return null
            WebSession(
                token = token,
                cookieHeader = json.optString("cookie"),
                userAgent = json.optString("ua"),
            )
        }.getOrNull()
    }

    fun hasWebSession(): Boolean = prefs.contains(KEY_WEB_CIPHERTEXT)

    fun clearWebSession() {
        prefs.edit()
            .remove(KEY_WEB_IV)
            .remove(KEY_WEB_CIPHERTEXT)
            .apply()
    }

    /**
     * 按服务商 ID 加密保存大模型 API Key（BYOK，各厂商独立隔离，切换厂商绝不串用或互覆）。
     * 走 Android Keystore AES-256-GCM，绝不明文落进 SQLite meta 或备份文件。
     */
    fun saveAiApiKey(providerId: String, apiKey: String): Boolean = runCatching {
        val norm = normalizeProviderId(providerId)
        val trimmed = apiKey.trim()
        if (trimmed.isEmpty()) return false
        val (iv, ct) = encrypt(trimmed)
        prefs.edit()
            .putString(aiIvKey(norm), iv)
            .putString(aiCtKey(norm), ct)
            .apply()
        true
    }.getOrDefault(false)

    fun loadAiApiKey(providerId: String): String? {
        val norm = normalizeProviderId(providerId)
        val iv = prefs.getString(aiIvKey(norm), null)
        val ct = prefs.getString(aiCtKey(norm), null)
        if (iv != null && ct != null) {
            return runCatching { decrypt(iv, ct).trim().takeIf { it.isNotEmpty() } }.getOrNull()
        }
        // 兼容升级前存放在单槽里的历史密钥（仅回退给默认 gemini 服务商，绝不串给其他厂商）
        if (norm == DEFAULT_AI_PROVIDER) {
            val legIv = prefs.getString(KEY_GEMINI_IV, null) ?: return null
            val legCt = prefs.getString(KEY_GEMINI_CIPHERTEXT, null) ?: return null
            return runCatching { decrypt(legIv, legCt).trim().takeIf { it.isNotEmpty() } }.getOrNull()
        }
        return null
    }

    fun hasAiApiKey(providerId: String): Boolean {
        val norm = normalizeProviderId(providerId)
        if (prefs.contains(aiCtKey(norm))) return true
        return norm == DEFAULT_AI_PROVIDER && prefs.contains(KEY_GEMINI_CIPHERTEXT)
    }

    fun clearAiApiKey(providerId: String) {
        val norm = normalizeProviderId(providerId)
        val editor = prefs.edit()
            .remove(aiIvKey(norm))
            .remove(aiCtKey(norm))
        if (norm == DEFAULT_AI_PROVIDER) {
            editor.remove(KEY_GEMINI_IV).remove(KEY_GEMINI_CIPHERTEXT)
        }
        editor.apply()
    }

    fun clearAllAiApiKeys() {
        val editor = prefs.edit()
            .remove(KEY_GEMINI_IV)
            .remove(KEY_GEMINI_CIPHERTEXT)
        prefs.all.keys
            .filter { it.startsWith(PREFIX_AI_IV) || it.startsWith(PREFIX_AI_CT) }
            .forEach { editor.remove(it) }
        editor.apply()
    }

    fun configuredAiProviders(knownIds: Collection<String>): Set<String> =
        knownIds.map(::normalizeProviderId).filter(::hasAiApiKey).toSet()

    /** 兼容旧单槽 API：默认操作 gemini 服务商 */
    fun saveGeminiApiKey(apiKey: String): Boolean = saveAiApiKey(DEFAULT_AI_PROVIDER, apiKey)

    fun loadGeminiApiKey(): String? = loadAiApiKey(DEFAULT_AI_PROVIDER)

    fun hasGeminiApiKey(): Boolean = hasAiApiKey(DEFAULT_AI_PROVIDER)

    fun clearGeminiApiKey() = clearAiApiKey(DEFAULT_AI_PROVIDER)

    fun clear() = prefs.edit().clear().apply()

    private fun normalizeProviderId(raw: String): String =
        raw.trim().lowercase().replace(Regex("[^a-z0-9_-]"), "").ifEmpty { DEFAULT_AI_PROVIDER }

    private fun aiIvKey(normId: String): String = "$PREFIX_AI_IV$normId"
    private fun aiCtKey(normId: String): String = "$PREFIX_AI_CT$normId"

    private companion object {
        const val ALIAS = "ecard_ledger_master_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val DEFAULT_AI_PROVIDER = "gemini"
        const val KEY_USERNAME = "username"
        const val KEY_IV = "iv"
        const val KEY_CIPHERTEXT = "ciphertext"
        const val KEY_WEB_IV = "web_session_iv"
        const val KEY_WEB_CIPHERTEXT = "web_session_ciphertext"
        const val KEY_GEMINI_IV = "gemini_api_key_iv"
        const val KEY_GEMINI_CIPHERTEXT = "gemini_api_key_ciphertext"
        const val PREFIX_AI_IV = "ai_api_key_iv:"
        const val PREFIX_AI_CT = "ai_api_key_ct:"
    }
}
