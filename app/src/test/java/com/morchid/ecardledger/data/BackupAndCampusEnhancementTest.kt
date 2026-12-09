package com.morchid.ecardledger.data

import androidx.test.core.app.ApplicationProvider
import com.morchid.ecardledger.data.school.SchoolRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupAndCampusEnhancementTest {

    private lateinit var repo: LedgerRepository

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        repo = LedgerRepository(ctx)
    }

    // ------------------------------------------------------------ 新中新深层字段与增量同步

    @Test
    fun `新中新卡信息解析可提取冻结、挂失与待圈存过渡余额`() {
        val body = """
            {
              "code": 200,
              "data": {
                "card": [
                  {
                    "card_name": "校园一卡通",
                    "db_balance": 12345,
                    "unsettle_amount": 5000,
                    "sno": "8********7",
                    "name": "测试用户",
                    "freezeflag": 1,
                    "lostflag": 0
                  }
                ]
              }
            }
        """.trimIndent()
        val info = EcardApi.parseCardBody(body, 200)
        assertEquals(12345L, info.balanceCents)
        assertEquals(5000L, info.pendingBalanceCents)
        assertTrue(info.frozen)
        assertFalse(info.lost)

        val decimalBody = """
            {
              "code": 200,
              "data": {
                "card": [
                  {
                    "card_name": "校园卡",
                    "db_balance": 8800,
                    "tmp_balance": "12.50"
                  }
                ]
              }
            }
        """.trimIndent()
        val info2 = EcardApi.parseCardBody(decimalBody, 200)
        assertEquals(1250L, info2.pendingBalanceCents)
    }

    @Test
    fun `新中新流水提取地点、终端、钱包与充值方式，且在 resume 为持卡人消费时用地点终端兜底`() {
        val body = """
            {
              "code": 200,
              "data": {
                "total": 2,
                "records": [
                  {
                    "orderId": "ord-1",
                    "effectdateStr": "2026-12-08 12:10:00",
                    "tranamt": 1450,
                    "typeId": "1",
                    "turnoverType": "消费",
                    "resume": "南校区二食堂二楼白案组-持卡人消费",
                    "payName": "校园卡",
                    "cardBalance": 8550,
                    "toAccount": "3200010",
                    "locationName": "南校区二食堂",
                    "devName": "3号窗口POS",
                    "walletName": "主钱包"
                  },
                  {
                    "orderId": "ord-2",
                    "effectdateStr": "2026-12-08 21:00:00",
                    "tranamt": 120,
                    "typeId": "1",
                    "turnoverType": "消费",
                    "resume": "持卡人消费",
                    "payName": "持卡人消费",
                    "cardBalance": 8430,
                    "toAccount": "1000085",
                    "locationName": "升华学生公寓18栋",
                    "devName": "水控终端04"
                  }
                ]
              }
            }
        """.trimIndent()
        val page = EcardApi.parseTurnoverBody(body, 200)
        assertEquals(2, page.records.size)

        val canteen = page.records[0]
        assertEquals("南校区二食堂二楼白案组", canteen.merchant)
        assertTrue(canteen.detailNote.contains("终端：3号窗口POS"))
        assertTrue(canteen.detailNote.contains("钱包：主钱包"))
        // 商户名已包含「南校区二食堂」，不应在备注里重复拼接
        assertFalse(canteen.detailNote.contains("地点：南校区二食堂"))

        val water = page.records[1]
        assertEquals("升华学生公寓18栋", water.merchant)
        assertTrue(water.detailNote.contains("终端：水控终端04"))
    }

    @Test
    fun `智能增量同步窗口：首次拉365天，后续按间隔加7天并限制在14到90天`() {
        val now = 1_800_000_000_000L
        assertEquals(365, LedgerRepository.recommendedSyncDays(null, now))
        assertEquals(14, LedgerRepository.recommendedSyncDays(now - 2L * 86_400_000L, now))
        assertEquals(27, LedgerRepository.recommendedSyncDays(now - 20L * 86_400_000L, now))
        assertEquals(90, LedgerRepository.recommendedSyncDays(now - 200L * 86_400_000L, now))
    }

    @Test
    fun `仓库支持自定义院校增删查且删除当前自定义校自动回退默认中南大学`() {
        val saved = repo.saveCustomSchool(
            SchoolRegistry.custom(
                id = "",
                displayName = "华东示例大学",
                casBaseUrl = "ca.ecdemo.edu.cn",
                ecardBaseUrl = "ecard.ecdemo.edu.cn",
            ),
        )
        assertTrue(saved.id.startsWith("custom-"))
        assertTrue(repo.allSchools().any { it.id == saved.id })

        repo.schoolId = saved.id
        assertEquals("华东示例大学", repo.schoolProfile().displayName)
        assertEquals(saved.id, repo.ensureCampusAccount().schoolId)

        assertTrue(repo.deleteCustomSchool(saved.id))
        assertEquals(SchoolRegistry.default.id, repo.schoolId)
        assertFalse(repo.allSchools().any { it.id == saved.id })
    }

    // ------------------------------------------------------------ CSV 导出与 AES-GCM 加密备份/恢复

    @Test
    fun `CSV 导出带 UTF-8 BOM 并正确转义逗号引号、多标签与二级分类`() {
        val wx = repo.enableChannelAccount(AccountType.WECHAT, 50000L)
        repo.addManualEntry(
            amountCents = 2350L,
            isIncome = false,
            merchant = "美团, \"外卖\"",
            category = "餐饮/外卖",
            note = "付款方式：零钱\n备注",
            accountId = wx.id,
            tags = listOf("AA", "必要"),
        )
        val (bytes, count) = repo.exportCsvBytes()
        assertEquals(1, count)
        assertEquals(0xEF.toByte(), bytes[0])
        assertEquals(0xBB.toByte(), bytes[1])
        assertEquals(0xBF.toByte(), bytes[2])

        val csv = bytes.toString(Charsets.UTF_8)
        assertTrue(csv.contains("时间,账户,方向,金额(元),一级分类,二级分类,商户,标签"))
        assertTrue(csv.contains("微信,支出,23.50,餐饮,外卖,\"美团, \"\"外卖\"\"\",#AA #必要"))
    }

    @Test
    fun `加密备份过滤敏感键、错误口令或篡改密文必报错`() {
        val filtered = BackupManager.filterSafePreferences(
            mapOf(
                "custom_categories" to "娱乐/桌游",
                "user_tags" to "报销\nAA",
                "balance_snapshot_at:wechat" to "1700000000000",
                "web_campus_token" to "SECRET_JWT",
                "web_campus_cookie" to "JSESSIONID=SECRET",
                "local_session_unlocked" to "1",
                "notif_diag_log" to "raw_notif",
                "a11y_diag_log" to "raw_a11y",
            ),
        )
        assertTrue("custom_categories" in filtered)
        assertTrue("user_tags" in filtered)
        assertTrue("balance_snapshot_at:wechat" in filtered)
        assertFalse("web_campus_token" in filtered)
        assertFalse("web_campus_cookie" in filtered)
        assertFalse("local_session_unlocked" in filtered)
        assertFalse("notif_diag_log" in filtered)
        assertFalse("a11y_diag_log" in filtered)

        val wx = repo.enableChannelAccount(AccountType.WECHAT, 12000L)
        repo.addManualEntry(
            amountCents = 1800L,
            isIncome = false,
            merchant = "蜜雪冰城",
            category = "餐饮/饮品",
            note = "少冰",
            accountId = wx.id,
            tags = listOf("必要"),
        )
        val (encrypted, count) = repo.exportEncryptedBackup("pass1234")
        assertEquals(1, count)
        val rawEnvelope = encrypted.toString(Charsets.UTF_8)
        assertFalse("密文文件中绝不能泄漏明文商户名", rawEnvelope.contains("蜜雪冰城"))

        // 错误密码必须失败
        try {
            BackupManager.decryptSnapshot(encrypted, "wrong999")
            fail("错误备份密码应当抛出 BackupException")
        } catch (e: BackupManager.BackupException) {
            assertTrue(e.message.orEmpty().contains("密码不正确"))
        }

        // 篡改密文必须触发 GCM 认证失败
        val tamperedJson = org.json.JSONObject(rawEnvelope).apply {
            val orig = getString("ciphertext")
            val flipped = (if (orig[0] == 'A') 'B' else 'A') + orig.substring(1)
            put("ciphertext", flipped)
        }
        val tampered = tamperedJson.toString().toByteArray(Charsets.UTF_8)
        try {
            BackupManager.decryptSnapshot(tampered, "pass1234")
            fail("篡改密文应当抛出 BackupException")
        } catch (_: BackupManager.BackupException) {
            // expected
        }
    }

    @Test
    fun `加密备份支持合并恢复与覆盖恢复，且不动本机登录账号`() {
        assertEquals(null, repo.registerLocalAccount("owner", "localPass1", "localPass1"))
        val wx = repo.enableChannelAccount(AccountType.WECHAT, 30000L)
        repo.addCustomCategory("兴趣", "摄影")
        repo.addUserTag("旅拍")
        repo.saveCustomSchool(
            SchoolRegistry.custom(
                id = "custom-bak",
                displayName = "备份高校",
                casBaseUrl = "https://ca.bak.edu.cn",
                ecardBaseUrl = "https://ecard.bak.edu.cn",
            ),
        )
        repo.addManualEntry(
            amountCents = 4200L,
            isIncome = false,
            merchant = "老账目咖啡",
            category = "餐饮/饮品",
            note = "备份测试",
            accountId = wx.id,
            tags = listOf("旅拍"),
        )
        val (backupBytes, exportedCount) = repo.exportEncryptedBackup("secret2026")
        assertEquals(1, exportedCount)

        // 再写一条本地新记录后执行「合并恢复」：不丢新记录、不重复旧记录
        repo.addManualEntry(
            amountCents = 990L,
            isIncome = false,
            merchant = "本地新增早餐",
            category = "餐饮/食堂",
            note = "",
            accountId = wx.id,
        )
        val mergeRes = repo.restoreEncryptedBackup(
            backupBytes,
            "secret2026",
            BackupManager.RestoreMode.MERGE,
        )
        assertEquals(0, mergeRes.entriesInserted)
        assertEquals(1, mergeRes.entriesSkipped)
        assertEquals(2, repo.allEntries().size)

        // 执行「覆盖恢复」：精准还原到备份时的 1 笔账目、自定义分类/标签/院校，且本机账号仍在
        val replaceRes = repo.restoreEncryptedBackup(
            backupBytes,
            "secret2026",
            BackupManager.RestoreMode.REPLACE,
        )
        assertEquals(1, replaceRes.entriesInserted)
        assertEquals(1, repo.allEntries().size)
        val restored = repo.allEntries().first()
        assertEquals("老账目咖啡", restored.merchant)
        assertEquals(listOf("旅拍"), restored.tags)
        assertTrue(repo.customCategories().contains("兴趣/摄影"))
        assertTrue(repo.userTags().contains("旅拍"))
        assertTrue(repo.customSchools().any { it.displayName == "备份高校" })
        assertNotNull(repo.localUsername())
        assertEquals("owner", repo.localUsername())
    }
}
