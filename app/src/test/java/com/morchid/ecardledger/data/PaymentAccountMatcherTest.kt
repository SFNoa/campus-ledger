package com.morchid.ecardledger.data

import androidx.test.core.app.ApplicationProvider
import com.morchid.ecardledger.accessibility.PaymentPageKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PaymentAccountMatcherTest {

    private lateinit var repo: LedgerRepository

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        repo = LedgerRepository(ctx)
    }

    @Test
    fun `银行名简称与4位尾号可精准区分同银行多张卡，冲突与歧义绝不误匹配`() {
        val cmb1234 = Account(id = "a1", name = "招行储蓄卡(1234)", type = AccountType.OTHER, enabled = true)
        val cmb5678 = Account(id = "a2", name = "招商银行信用卡 5678", type = AccountType.OTHER, enabled = true)
        val ccb1234 = Account(id = "a3", name = "建行尾号1234", type = AccountType.OTHER, enabled = true)
        val aliasCard = Account(id = "a4", name = "生活费卡", type = AccountType.OTHER, enabled = true)
        val huabei = Account(id = "a5", name = "蚂蚁花呗", type = AccountType.OTHER, enabled = true)
        val disabledCard = Account(id = "a6", name = "工商银行(9999)", type = AccountType.OTHER, enabled = false)
        val accounts = listOf(cmb1234, cmb5678, ccb1234, aliasCard, huabei, disabledCard)
        val rules = mapOf("a4" to "中国银行 8899")

        // 银行 + 尾号双命中，精准区分两张招行卡和同尾号建行卡
        assertEquals("a1", PaymentAccountMatcher.matchAccountId("招商银行储蓄卡(1234)", accounts, rules))
        assertEquals("a2", PaymentAccountMatcher.matchAccountId("招商银行信用卡（5678）", accounts, rules))
        assertEquals("a3", PaymentAccountMatcher.matchAccountId("中国建设银行储蓄卡(1234)", accounts, rules))
        // 别名账户走附加规则命中
        assertEquals("a4", PaymentAccountMatcher.matchAccountId("中国银行借记卡(8899)", accounts, rules))
        // 专属产品花呗命中
        assertEquals("a5", PaymentAccountMatcher.matchAccountId("花呗", accounts, rules))

        // 主余额绝不转走
        assertNull(PaymentAccountMatcher.matchAccountId("零钱", accounts, rules))
        assertNull(PaymentAccountMatcher.matchAccountId("微信零钱", accounts, rules))
        assertNull(PaymentAccountMatcher.matchAccountId("账户余额", accounts, rules))

        // 停用账户不参与匹配
        assertNull(PaymentAccountMatcher.matchAccountId("工商银行储蓄卡(9999)", accounts, rules))

        // 只有「招商银行」没有尾号时，存在两张招行卡产生歧义 → 返回 null 不乱猜
        assertNull(PaymentAccountMatcher.matchAccountId("招商银行", accounts, rules))

        // 卡种冲突（信用卡 vs 储蓄卡）不误匹配
        assertNull(PaymentAccountMatcher.matchAccountId("招商银行信用卡(1234)", accounts, rules))

        // 唯一尾号（即使方法里没带银行名）在无冲突且唯一时可命中
        assertEquals("a2", PaymentAccountMatcher.matchAccountId("尾号5678", accounts, rules))
        // 同尾号 1234 存在于招行和建行两张卡，仅给「尾号1234」无银行名时产生歧义 → 返回 null
        assertNull(PaymentAccountMatcher.matchAccountId("尾号1234", accounts, rules))

        // 同银行存在多张卡（一张带尾号 9209、一张无尾号「招行万事达」）时，未知尾号 0101 绝不能误归入无尾号的招行万事达
        val mixedSameBank = listOf(
            Account(id = "c1", name = "招商银行储蓄卡(9209)", type = AccountType.OTHER, enabled = true),
            Account(id = "c2", name = "招行万事达", type = AccountType.OTHER, enabled = true),
        )
        assertEquals("c1", PaymentAccountMatcher.matchAccountId("招商银行储蓄卡(9209)", mixedSameBank))
        assertNull(PaymentAccountMatcher.matchAccountId("招商银行储蓄卡(0101)", mixedSameBank))
    }

    @Test
    fun `无障碍识别微信绑定的银行卡时自动记入对应自定义卡账户，且后续微信通知跨账户防重不双记`() {
        val wx = repo.enableChannelAccount(AccountType.WECHAT, 50000L)
        val cmb = repo.addCustomAccount("招行储蓄卡(1234)", 100000L)
        val t = System.currentTimeMillis() + 5_000L

        val outcome = repo.recordAccessibilityPayment(
            channel = AccountType.WECHAT,
            pageKind = PaymentPageKind.PAY_SUCCESS,
            amountCents = 3500L,
            isIncome = false,
            merchant = "瑞幸咖啡",
            paymentMethod = "招商银行储蓄卡(1234)",
            nowMillis = t,
        )
        assertEquals(LedgerRepository.AccessibilityRecordOutcome.INSERTED, outcome)

        // 1 秒后微信通知到达（通知本身不含银行卡尾号，默认走 wechat）→ 必须跨账户识别去重，绝不重复记账
        val notifInserted = repo.addNotificationEntry(
            channel = AccountType.WECHAT,
            amountCents = 3500L,
            isIncome = false,
            merchant = "微信支付",
            epochMillis = t + 1_000L,
            orderId = "notif-wx-cmb-dup",
            rawText = "微信支付：已支付¥35.00",
            needsReview = false,
        )
        assertFalse("无障碍已按银行卡记入自定义账户，后续微信通知必须去重", notifInserted)

        val entries = repo.allEntries()
        assertEquals(1, entries.size)
        assertEquals(cmb.id, entries[0].accountId)
        assertTrue(entries[0].note.contains("付款方式：招商银行储蓄卡(1234)"))
        // 余额变化应落在招行卡上，微信零钱余额不受影响
        assertEquals(100000L - 3500L, repo.currentBalanceCents(repo.account(cmb.id)!!))
        assertEquals(50000L, repo.currentBalanceCents(repo.account(wx.id)!!))
    }

    @Test
    fun `通知先记入微信后，银行短信或无障碍回填银行卡付款方式时自动把账目迁入对应自定义卡账户`() {
        val wx = repo.enableChannelAccount(AccountType.WECHAT, 50000L)
        val ccb = repo.addCustomAccount("生活费卡", 80000L, matchRule = "建设银行 5678")
        val t = System.currentTimeMillis() + 5_000L

        assertTrue(
            repo.addNotificationEntry(
                channel = AccountType.WECHAT,
                amountCents = 2800L,
                isIncome = false,
                merchant = "美团外卖",
                epochMillis = t,
                orderId = "notif-wx-before-bank",
                rawText = "微信支付：已支付¥28.00",
                needsReview = false,
            ),
        )
        assertEquals(wx.id, repo.allEntries().first().accountId)

        // 2 秒后银行短信/App 线索到达，带出建设银行(5678)
        val enriched = repo.enrichRecentPaymentFromExternalClue(
            amountCents = 2800L,
            isIncome = false,
            merchant = "美团外卖",
            paymentMethod = "建设银行储蓄卡(5678)",
            nowMillis = t + 2_000L,
        )
        assertTrue(enriched)

        val updated = repo.allEntries().first()
        assertEquals(ccb.id, updated.accountId)
        assertTrue(updated.note.contains("付款方式：建设银行储蓄卡(5678)"))
        assertEquals(80000L - 2800L, repo.currentBalanceCents(repo.account(ccb.id)!!))
        assertEquals(50000L, repo.currentBalanceCents(repo.account(wx.id)!!))
    }

    @Test
    fun `官方账单导入与历史重配均能按付款方式归入对应自定义卡且不与无障碍记录重复`() {
        repo.enableChannelAccount(AccountType.WECHAT, 20000L)
        val cmb = repo.addCustomAccount("招行(1234)", 50000L)

        // 1. 先有一条已落入微信的带银行卡备注历史账目，以及一条零钱账目
        val t1 = System.currentTimeMillis() - 3_600_000L
        assertTrue(
            repo.addNotificationEntry(
                channel = AccountType.WECHAT,
                amountCents = 1200L,
                isIncome = false,
                merchant = "便利店",
                epochMillis = t1,
                orderId = "wx-lingqian",
                rawText = "微信支付：已支付¥12.00",
                needsReview = false,
                paymentMethod = "零钱",
            ),
        )
        assertEquals(AccountIds.WECHAT, repo.allEntries().first { it.orderId == "wx-lingqian" }.accountId)

        // 2. 新加一张建行卡前先记入微信的一条历史建行消费
        assertTrue(
            repo.addNotificationEntry(
                channel = AccountType.WECHAT,
                amountCents = 6600L,
                isIncome = false,
                merchant = "超市",
                epochMillis = t1 - 60_000L,
                orderId = "wx-old-ccb",
                rawText = "微信支付：已支付¥66.00",
                needsReview = false,
                paymentMethod = "建设银行储蓄卡(4321)",
            ),
        )
        assertEquals(AccountIds.WECHAT, repo.allEntries().first { it.orderId == "wx-old-ccb" }.accountId)

        // 用户之后补建了「建行(4321)」并点一键历史归类
        val ccb = repo.addCustomAccount("建行储蓄卡(4321)", 30000L)
        val moved = repo.rerouteHistoryByPaymentMethod()
        assertEquals(1, moved)
        assertEquals(ccb.id, repo.allEntries().first { it.orderId == "wx-old-ccb" }.accountId)
        assertEquals(AccountIds.WECHAT, repo.allEntries().first { it.orderId == "wx-lingqian" }.accountId)

        // 3. 官方账单导入：一笔新招行卡账单直接入招行卡，另一笔已有无障碍招行卡账单去重不重复插
        val a11yTime = "2026-12-08 18:00:00"
        repo.recordAccessibilityPayment(
            channel = AccountType.WECHAT,
            pageKind = PaymentPageKind.PAY_SUCCESS,
            amountCents = 4500L,
            isIncome = false,
            merchant = "肯德基",
            paymentMethod = "招商银行储蓄卡(1234)",
            timeText = a11yTime,
        )
        val summary = repo.importBill(
            records = listOf(
                BillImporter.BillRecord(
                    platform = BillImporter.Platform.WECHAT,
                    timeText = a11yTime,
                    kind = "商户消费",
                    peer = "肯德基",
                    item = "套餐",
                    direction = BillImporter.Direction.EXPENSE,
                    amountCents = 4500L,
                    method = "招商银行储蓄卡(1234)",
                    status = "支付成功",
                    orderId = "WX-DUP-1",
                    note = "",
                ),
                BillImporter.BillRecord(
                    platform = BillImporter.Platform.WECHAT,
                    timeText = "2026-12-07 12:00:00",
                    kind = "商户消费",
                    peer = "星巴克",
                    item = "拿铁",
                    direction = BillImporter.Direction.EXPENSE,
                    amountCents = 3800L,
                    method = "招商银行储蓄卡(1234)",
                    status = "支付成功",
                    orderId = "WX-NEW-2",
                    note = "",
                ),
            ),
            platformLabel = "微信账单",
        )
        assertEquals(1, summary.duplicateOfNotification)
        assertEquals(1, summary.imported)
        assertEquals(cmb.id, repo.allEntries().first { it.merchant == "星巴克" }.accountId)
    }
}
