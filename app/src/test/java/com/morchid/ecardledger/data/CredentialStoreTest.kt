package com.morchid.ecardledger.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 凭据存储的契约测试。
 *
 * Robolectric 没有实现 AndroidKeyStore，于是这里顺带覆盖了「密钥库不可用」这条失败路径：
 * 它必须返回 false 而不是抛异常 —— 否则保存凭据失败会把已经成功的登录一起带崩。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CredentialStoreTest {

    private fun store() = CredentialStore(RuntimeEnvironment.getApplication())

    @Test
    fun `save 绝不抛异常；成功则可读回，失败则返回 false 且不留半截数据`() {
        val s = store()
        val outcome = runCatching { s.save("2026000001", "p@ss word 中文") }
        assertTrue("save 不允许抛异常，实际: ${outcome.exceptionOrNull()}", outcome.isSuccess)

        val saved = outcome.getOrThrow()
        println("[keystore] Robolectric 下 CredentialStore.save 返回 = $saved")

        if (saved) {
            assertEquals("2026000001" to "p@ss word 中文", s.load())
            assertTrue(s.hasCredentials())
        } else {
            assertNull("保存失败时必须读不到凭据", s.load())
        }
    }

    @Test
    fun `没存过凭据时 load 返回 null 且不抛异常`() {
        val s = store()
        assertNull(s.load())
        assertEquals(false, s.hasCredentials())
    }

    @Test
    fun `clear 之后读不到凭据`() {
        val s = store()
        s.save("u", "p")
        s.clear()
        assertNull(s.load())
        assertEquals(false, s.hasCredentials())
    }

    @Test
    fun `重复保存会覆盖旧凭据`() {
        val s = store()
        if (!s.save("u1", "p1")) return // 密钥库不可用，这条不适用
        s.save("u2", "p2")
        assertEquals("u2" to "p2", s.load())
    }

    @Test
    fun `网页登录会话加密保存不抛异常，clearWebSession 后读不到`() {
        val s = store()
        val session = CredentialStore.WebSession(
            token = "aaa.bbb.ccc",
            cookieHeader = "JSESSIONID=123; route=abc",
            userAgent = "Mozilla/5.0 Mobile",
        )
        val outcome = runCatching { s.saveWebSession(session) }
        assertTrue("saveWebSession 不允许抛异常", outcome.isSuccess)
        if (outcome.getOrThrow()) {
            assertEquals(session, s.loadWebSession())
            assertTrue(s.hasWebSession())
        } else {
            assertNull(s.loadWebSession())
        }
        s.clearWebSession()
        assertNull(s.loadWebSession())
        assertEquals(false, s.hasWebSession())
    }

    @Test
    fun `Gemini API Key 加密保存不抛异常，clearGeminiApiKey 后读不到`() {
        val s = store()
        val outcome = runCatching { s.saveGeminiApiKey("AIzaTestKey1234567890") }
        assertTrue("saveGeminiApiKey 不允许抛异常", outcome.isSuccess)
        if (outcome.getOrThrow()) {
            assertEquals("AIzaTestKey1234567890", s.loadGeminiApiKey())
            assertTrue(s.hasGeminiApiKey())
        } else {
            assertNull(s.loadGeminiApiKey())
        }
        s.clearGeminiApiKey()
        assertNull(s.loadGeminiApiKey())
        assertEquals(false, s.hasGeminiApiKey())
    }

    @Test
    fun `多服务商 API Key 独立隔离保存，清除单个不影响其他服务商`() {
        val s = store()
        val gSaved = runCatching { s.saveAiApiKey("gemini", "AIzaGeminiOnlyKey") }.getOrDefault(false)
        val dSaved = runCatching { s.saveAiApiKey("deepseek", "sk-DeepSeekOnlyKey") }.getOrDefault(false)
        if (gSaved && dSaved) {
            assertEquals("AIzaGeminiOnlyKey", s.loadAiApiKey("gemini"))
            assertEquals("sk-DeepSeekOnlyKey", s.loadAiApiKey("deepseek"))
            assertEquals(setOf("gemini", "deepseek"), s.configuredAiProviders(listOf("gemini", "deepseek", "qwen")))
            s.clearAiApiKey("deepseek")
            assertNull(s.loadAiApiKey("deepseek"))
            assertEquals("AIzaGeminiOnlyKey", s.loadAiApiKey("gemini"))
            s.clearAllAiApiKeys()
            assertNull(s.loadAiApiKey("gemini"))
        } else {
            s.clearAllAiApiKeys()
            assertNull(s.loadAiApiKey("gemini"))
            assertNull(s.loadAiApiKey("deepseek"))
        }
    }
}
