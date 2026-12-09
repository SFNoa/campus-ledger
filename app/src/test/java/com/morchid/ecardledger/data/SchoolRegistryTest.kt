package com.morchid.ecardledger.data

import com.morchid.ecardledger.data.school.LoginKind
import com.morchid.ecardledger.data.school.SchoolProfileCodec
import com.morchid.ecardledger.data.school.SchoolRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 院校注册表与自定义院校模板编解码测试。
 *
 * 重点：
 *  - 中南大学明确标记为已实测（verified = true）；
 *  - 内置同型高校（金智 CAS + 新中新）使用标准模板并诚实标记为未实测（verified = false）；
 *  - 自定义院校模板生成、域名规范化与 JSON 分享编解码可靠无异常。
 */
class SchoolRegistryTest {

    @Test
    fun `中南大学是实测可用的账号密码登录`() {
        val csu = SchoolRegistry.byId("csu")
        assertNotNull(csu)
        assertEquals(LoginKind.CAS_FORM, csu!!.loginKind)
        assertTrue(csu.verified)
        assertFalse(csu.custom)
        assertTrue(csu.ecardServiceUrl.isNotBlank())
        assertTrue(csu.cardUrl.isNotBlank())
        assertTrue(csu.turnoverUrl.isNotBlank())
    }

    @Test
    fun `默认学校是实测通过的中南大学`() {
        assertEquals("csu", SchoolRegistry.default.id)
        assertEquals(LoginKind.CAS_FORM, SchoolRegistry.default.loginKind)
        assertEquals(listOf("csu"), SchoolRegistry.verifiedSchools.map { it.id })
    }

    @Test
    fun `列表里的学校不能重名或重 id，且所有接口地址合法齐全`() {
        assertTrue("内置应包含中南大学及同型标准模板", SchoolRegistry.all.size >= 5)
        val ids = SchoolRegistry.all.map { it.id }
        assertEquals("id 不能重复：$ids", ids.size, ids.toSet().size)
        val names = SchoolRegistry.all.map { it.displayName }
        assertEquals("名字不能重复：$names", names.size, names.toSet().size)
        SchoolRegistry.all.forEach { school ->
            assertEquals(LoginKind.CAS_FORM, school.loginKind)
            assertTrue(school.casBaseUrl.startsWith("https://"))
            assertTrue(school.ecardBaseUrl.startsWith("https://"))
            assertTrue(school.ecardServiceUrl.startsWith("https://"))
            assertTrue(school.cardUrl.startsWith("https://"))
            assertTrue(school.turnoverUrl.startsWith("https://"))
            if (school.id != "csu") {
                assertFalse("未真机实测的模板学校 ${school.displayName} 不得标为 verified", school.verified)
            }
        }
    }

    @Test
    fun `标准模板可自动补全协议与接口地址，并支持 JSON 往返编解码`() {
        val custom = SchoolRegistry.custom(
            id = "custom-demo",
            displayName = "示例理工大学",
            casBaseUrl = "ca.demo.edu.cn/",
            ecardBaseUrl = "ecard.demo.edu.cn/",
        )
        assertTrue(custom.custom)
        assertFalse(custom.verified)
        assertEquals("https://ca.demo.edu.cn", custom.casBaseUrl)
        assertEquals("https://ecard.demo.edu.cn", custom.ecardBaseUrl)
        assertTrue(custom.cardUrl.endsWith(SchoolRegistry.STANDARD_CARD_SUFFIX))
        assertTrue(custom.turnoverUrl.endsWith(SchoolRegistry.STANDARD_TURNOVER_SUFFIX))

        val encoded = SchoolProfileCodec.encodeSingle(custom)
        val decoded = SchoolProfileCodec.decodeSingle(encoded)
        assertNotNull(decoded)
        assertEquals("示例理工大学", decoded!!.displayName)
        assertEquals("https://ca.demo.edu.cn", decoded.casBaseUrl)
        assertEquals("https://ecard.demo.edu.cn", decoded.ecardBaseUrl)
        assertTrue(decoded.custom)
        assertFalse(decoded.verified)

        // 导入与内置 id 冲突的配置时自动加 custom- 前缀，绝不覆盖内置中南大学
        val collided = SchoolProfileCodec.decodeSingle(
            """{"id":"csu","displayName":"仿中南","casBaseUrl":"https://ca.a.edu.cn","ecardBaseUrl":"https://ecard.a.edu.cn"}""",
        )
        assertNotNull(collided)
        assertEquals("custom-csu", collided!!.id)
    }

    @Test
    fun `byId 对未知 id 和 null 都返回 null，resolve 可识别自定义院校`() {
        assertEquals(null, SchoolRegistry.byId("不存在的学校"))
        assertEquals(null, SchoolRegistry.byId(null))
        assertEquals(null, SchoolRegistry.byId("scnu"))

        val custom = SchoolRegistry.custom(
            id = "custom-test",
            displayName = "测试大学",
            casBaseUrl = "https://ca.test.edu.cn",
            ecardBaseUrl = "https://ecard.test.edu.cn",
        )
        assertEquals(custom, SchoolRegistry.resolve("custom-test", listOf(custom)))
        assertEquals(SchoolRegistry.CSU, SchoolRegistry.resolve("csu", listOf(custom)))
    }
}