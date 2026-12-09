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

    fun clear() = prefs.edit().clear().apply()

    private companion object {
        const val ALIAS = "ecard_ledger_master_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_USERNAME = "username"
        const val KEY_IV = "iv"
        const val KEY_CIPHERTEXT = "ciphertext"
        const val KEY_WEB_IV = "web_session_iv"
        const val KEY_WEB_CIPHERTEXT = "web_session_ciphertext"
    }
}
