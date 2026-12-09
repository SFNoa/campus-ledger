package com.morchid.ecardledger.accessibility

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.morchid.ecardledger.data.AccountIds
import com.morchid.ecardledger.data.AccountType
import com.morchid.ecardledger.data.BillImporter
import com.morchid.ecardledger.data.EntrySource
import com.morchid.ecardledger.data.LedgerRepository
import com.morchid.ecardledger.data.NotificationLogEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PaymentAccessibilityTest {

    @Before
    fun setUp() {
        CheckoutDraftCache.clear()
    }

    private fun repo(): LedgerRepository =
        LedgerRepository(ApplicationProvider.getApplicationContext<Context>())

    // ------------------------------------------------------------ 1. 解析器：两阶段与各页面

    @Test
    fun `微信收银台拆开的金额节点会被识别为阶段A草稿而不是直接入账`() {
        val result = PaymentScreenParser.parse(
            packageName = "com.tencent.mm",
            windowClassName = "com.tencent.mm.plugin.wallet.pay.ui.WalletPayUI",
            rawTexts = listOf(
                "瑞幸咖啡(中南大学店)",
                "¥",
                "18.50",
                "付款方式",
                "招商银行储蓄卡(1234)",
                "更换",
                "确认支付",
            ),
        )
        assertTrue("收银台只能是草稿，绝不能直接确认入账：$result", result is ScreenParseResult.Draft)
        val draft = result as ScreenParseResult.Draft
        assertEquals(AccountType.WECHAT, draft.channel)
        assertEquals(1850L, draft.amountCents)
        assertEquals("瑞幸咖啡(中南大学店)", draft.merchant)
        assertEquals("招商银行储蓄卡(1234)", draft.paymentMethod)
    }

    @Test
    fun `微信支付成功页缺付款方式时，可从收银台草稿合并回来且跳过优惠金额`() {
        val now = 1_790_000_000_000L
        CheckoutDraftCache.put(
            CheckoutDraft(
                channel = AccountType.WECHAT,
                amountCents = 2000L,
                merchant = "瑞幸咖啡",
                paymentMethod = "招商银行储蓄卡(1234)",
                capturedAtMillis = now,
            ),
        )

        val result = PaymentScreenParser.parse(
            packageName = "com.tencent.mm",
            windowClassName = null,
            rawTexts = listOf(
                "支付成功",
                "瑞幸咖啡",
                "已优惠",
                "¥2.00",
                "¥",
                "18.00",
                "完成",
            ),
        )
        assertTrue(result is ScreenParseResult.Confirmed)
        val confirmed = result as ScreenParseResult.Confirmed
        assertEquals(PaymentPageKind.PAY_SUCCESS, confirmed.pageKind)
        assertEquals("不能误把优惠 2.00 当成实付", 1800L, confirmed.amountCents)
        assertFalse(confirmed.isIncome)
        assertEquals("瑞幸咖啡", confirmed.merchant)
        assertEquals("", confirmed.paymentMethod)

        // 30 秒内立减场景依然能消费收银台草稿拿到付款方式，且消费后立刻清除
        val matchedDraft = CheckoutDraftCache.consumeMatching(AccountType.WECHAT, 1800L, now + 5_000L)
        assertNotNull(matchedDraft)
        assertEquals("招商银行储蓄卡(1234)", matchedDraft!!.paymentMethod)
        assertNull("草稿消费一次后应立即清除，不可复用", CheckoutDraftCache.consumeMatching(AccountType.WECHAT, 1800L, now + 6_000L))
    }

    @Test
    fun `收银台草稿超过60秒自动过期`() {
        val now = 1_790_000_000_000L
        CheckoutDraftCache.put(
            CheckoutDraft(
                channel = AccountType.WECHAT,
                amountCents = 1500L,
                merchant = "便利蜂",
                paymentMethod = "零钱",
                capturedAtMillis = now,
            ),
        )
        assertNull(CheckoutDraftCache.consumeMatching(AccountType.WECHAT, 1500L, now + 61_000L))
    }

    @Test
    fun `支付宝付款成功页同时提取收款方、金额与花呗付款方式`() {
        val result = PaymentScreenParser.parse(
            packageName = "com.eg.android.AlipayGphone",
            windowClassName = null,
            rawTexts = listOf(
                "付款成功",
                "¥32.80",
                "收款方",
                "美团外卖",
                "付款方式",
                "花呗",
                "完成",
            ),
        )
        assertTrue(result is ScreenParseResult.Confirmed)
        val c = result as ScreenParseResult.Confirmed
        assertEquals(AccountType.ALIPAY, c.channel)
        assertEquals(3280L, c.amountCents)
        assertFalse(c.isIncome)
        assertEquals("美团外卖", c.merchant)
        assertEquals("花呗", c.paymentMethod)
    }

    @Test
    fun `微信群红包详情页准确提取个人抢到的金额而非群总金额`() {
        val result = PaymentScreenParser.parse(
            packageName = "com.tencent.mm",
            windowClassName = null,
            rawTexts = listOf(
                "张三的红包",
                "恭喜发财，大吉大利",
                "3.25",
                "元",
                "已存入零钱，可直接消费",
                "已领取 3/5个，共10.00元",
                "李四",
                "4.10元",
            ),
        )
        assertTrue(result is ScreenParseResult.Confirmed)
        val c = result as ScreenParseResult.Confirmed
        assertEquals(PaymentPageKind.RED_PACKET, c.pageKind)
        assertTrue(c.isIncome)
        assertEquals("必须取已存入零钱之前的 3.25，不能错取 10.00 或别人抢的", 325L, c.amountCents)
        assertEquals("微信红包-张三", c.merchant)
        assertEquals("零钱", c.paymentMethod)
    }

    @Test
    fun `未收款的待确认转账页面会被忽略`() {
        val result = PaymentScreenParser.parse(
            packageName = "com.tencent.mm",
            windowClassName = null,
            rawTexts = listOf(
                "待你收款",
                "¥88.00",
                "1天内未确认，将退还给对方",
                "确认收款",
            ),
        )
        assertEquals(ScreenParseResult.Ignore, result)
    }

    @Test
    fun `微信账单详情页可提取商品、付款方式、时间与交易单号`() {
        val result = PaymentScreenParser.parse(
            packageName = "com.tencent.mm",
            windowClassName = null,
            rawTexts = listOf(
                "账单详情",
                "瑞幸咖啡",
                "-",
                "19.90",
                "当前状态",
                "支付成功",
                "商品",
                "生椰拿铁大杯",
                "支付时间",
                "2026-10-02 14:25:30",
                "支付方式",
                "零钱通",
                "交易单号",
                "420000234567890123",
            ),
        )
        assertTrue(result is ScreenParseResult.Confirmed)
        val c = result as ScreenParseResult.Confirmed
        assertEquals(PaymentPageKind.BILL_DETAIL, c.pageKind)
        assertEquals(1990L, c.amountCents)
        assertFalse(c.isIncome)
        assertEquals("瑞幸咖啡", c.merchant)
        assertEquals("零钱通", c.paymentMethod)
        assertEquals("生椰拿铁大杯", c.productName)
        assertEquals("2026-10-02 14:25:30", c.timeText)
        assertEquals("420000234567890123", c.orderRef)
    }

    @Test
    fun `普通微信聊天界面即便提到支付成功和金额也绝不误抓，也不进诊断`() {
        val chatTexts = listOf(
            "张三",
            "我刚才支付成功 ¥50.00，付款方式 零钱，明天转你",
            "按住说话",
            "表情",
            "更多功能按钮",
        )
        assertEquals(
            ScreenParseResult.Ignore,
            PaymentScreenParser.parse("com.tencent.mm", null, chatTexts),
        )
        assertFalse(
            "聊天界面绝不能通过诊断隐私守门",
            PaymentScreenParser.isPaymentLikeScreen(chatTexts),
        )
    }

    // ------------------------------------------------------------ 2. 仓库层静默三方融合

    @Test
    fun `通知先记下裸金额，无障碍支付页后到时原地补全商户、分类与付款方式备注且不重复`() {
        val repository = repo()
        repository.enableChannelAccount(AccountType.WECHAT)
        val at = 1_790_000_000_000L

        assertTrue(
            repository.addNotificationEntry(
                channel = AccountType.WECHAT,
                amountCents = 1850L,
                isIncome = false,
                merchant = "微信支付",
                epochMillis = at,
                orderId = "notif-bare-1",
                rawText = "微信支付 已支付¥18.50",
                needsReview = false,
            ),
        )

        val outcome = repository.recordAccessibilityPayment(
            channel = AccountType.WECHAT,
            pageKind = PaymentPageKind.PAY_SUCCESS,
            amountCents = 1850L,
            isIncome = false,
            merchant = "瑞幸咖啡",
            paymentMethod = "招商银行储蓄卡(1234)",
            nowMillis = at + 4_000L,
        )

        assertEquals(LedgerRepository.AccessibilityRecordOutcome.ENRICHED, outcome)
        val entry = repository.allEntries().single()
        assertEquals("无障碍补全后来源应升级为支付页", EntrySource.ACCESSIBILITY, entry.source)
        assertEquals("瑞幸咖啡", entry.merchant)
        assertEquals("餐饮/饮品", entry.category)
        assertEquals("付款方式：招商银行储蓄卡(1234)", entry.note)
        assertEquals("招商银行储蓄卡(1234)", entry.payName)
    }

    @Test
    fun `无障碍先记账后，晚到几秒的微信通知不会插入重复记录`() {
        val repository = repo()
        repository.enableChannelAccount(AccountType.WECHAT)
        val at = 1_790_000_000_000L

        val outcome = repository.recordAccessibilityPayment(
            channel = AccountType.WECHAT,
            pageKind = PaymentPageKind.PAY_SUCCESS,
            amountCents = 1850L,
            isIncome = false,
            merchant = "瑞幸咖啡",
            paymentMethod = "零钱",
            nowMillis = at,
        )
        assertEquals(LedgerRepository.AccessibilityRecordOutcome.INSERTED, outcome)

        val notifInserted = repository.addNotificationEntry(
            channel = AccountType.WECHAT,
            amountCents = 1850L,
            isIncome = false,
            merchant = "微信支付",
            epochMillis = at + 3_000L,
            orderId = "notif-late-1",
            rawText = "微信支付 已支付¥18.50",
            needsReview = false,
        )
        assertFalse("无障碍已经记过同一笔，通知不应再插第二条", notifInserted)
        val entry = repository.allEntries().single()
        assertEquals(EntrySource.ACCESSIBILITY, entry.source)
        assertEquals("瑞幸咖啡", entry.merchant)
        assertEquals("付款方式：零钱", entry.note)
    }

    @Test
    fun `点开微信红包详情页会自动补全刚才的0元待确认通知并更新余额`() {
        val repository = repo()
        repository.enableChannelAccount(AccountType.WECHAT)
        repository.setAccountBalance(AccountIds.WECHAT, 10_000L)
        val snapshotAt = repository.balanceSnapshotAt(AccountIds.WECHAT)
        val at = snapshotAt + 5_000L

        repository.addNotificationEntry(
            channel = AccountType.WECHAT,
            amountCents = 0L,
            isIncome = false,
            merchant = "待确认",
            epochMillis = at,
            orderId = "notif-rp-pending",
            rawText = "[微信红包]恭喜发财",
            needsReview = true,
        )

        val outcome = repository.recordAccessibilityPayment(
            channel = AccountType.WECHAT,
            pageKind = PaymentPageKind.RED_PACKET,
            amountCents = 6666L,
            isIncome = true,
            merchant = "微信红包-张三",
            paymentMethod = "零钱",
            nowMillis = at + 15_000L,
        )
        assertEquals(LedgerRepository.AccessibilityRecordOutcome.RECONCILED_PENDING, outcome)

        val entry = repository.allEntries().single()
        assertEquals(6666L, entry.amountCents)
        assertTrue(entry.isIncome)
        assertEquals("收入", entry.kind)
        assertEquals("微信红包-张三", entry.merchant)
        assertEquals("付款方式：零钱", entry.note)
        assertEquals(16_666L, repository.currentBalanceCents(repository.account(AccountIds.WECHAT)!!))
    }

    @Test
    fun `导入官方账单时把真实商户、商品和付款方式回填到已有粗糙通知记录上`() {
        val repository = repo()
        repository.enableChannelAccount(AccountType.WECHAT)
        val at = 1_790_000_000_000L

        repository.addNotificationEntry(
            channel = AccountType.WECHAT,
            amountCents = 2800L,
            isIncome = false,
            merchant = "微信支付",
            epochMillis = at,
            orderId = "notif-bare-2",
            rawText = "微信支付 已支付¥28.00",
            needsReview = false,
        )

        val billTime = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
            .apply { timeZone = TimeZone.getTimeZone("Asia/Shanghai") }
            .format(Date(at + 30_000L))
        val parsed = BillImporter.parseText(
            buildString {
                appendLine("微信支付账单明细,,,,,,,,,,")
                appendLine("交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,商户单号,备注")
                appendLine("$billTime,商户消费,星巴克咖啡,美式咖啡,支出,¥28.00,招商银行储蓄卡(1234),支付成功,420000888,,")
            },
        )
        val summary = repository.importBill(parsed.records, parsed.platform.label)

        assertEquals(1, summary.duplicateOfNotification)
        assertEquals(1, summary.enrichedExisting)
        assertEquals(0, summary.imported)
        assertEquals(1, repository.count())

        val entry = repository.allEntries().single()
        assertEquals("星巴克咖啡", entry.merchant)
        assertEquals("餐饮/饮品", entry.category)
        assertEquals("美式咖啡 · 付款方式：招商银行储蓄卡(1234)", entry.note)
    }

    @Test
    fun `反复打开同一笔带交易单号的账单详情页不会重复入账`() {
        val repository = repo()
        repository.enableChannelAccount(AccountType.WECHAT)

        val first = repository.recordAccessibilityPayment(
            channel = AccountType.WECHAT,
            pageKind = PaymentPageKind.BILL_DETAIL,
            amountCents = 1990L,
            isIncome = false,
            merchant = "瑞幸咖啡",
            paymentMethod = "零钱通",
            productName = "生椰拿铁",
            orderRef = "420000234567890123",
            timeText = "2026-10-02 14:25:30",
        )
        val second = repository.recordAccessibilityPayment(
            channel = AccountType.WECHAT,
            pageKind = PaymentPageKind.BILL_DETAIL,
            amountCents = 1990L,
            isIncome = false,
            merchant = "瑞幸咖啡",
            paymentMethod = "零钱通",
            productName = "生椰拿铁",
            orderRef = "420000234567890123",
            timeText = "2026-10-02 14:25:30",
        )
        assertEquals(LedgerRepository.AccessibilityRecordOutcome.INSERTED, first)
        assertEquals(LedgerRepository.AccessibilityRecordOutcome.DUPLICATE, second)
        assertEquals(1, repository.count())
    }

    @Test
    fun `无障碍诊断开关默认关闭，最多保留30条`() {
        val repository = repo()
        assertFalse(repository.isAccessibilityDiagnosticsOn())
        repository.setAccessibilityDiagnostics(true)
        assertTrue(repo().isAccessibilityDiagnosticsOn())

        for (i in 1..35) {
            repository.appendAccessibilityLog(
                NotificationLogEntry(
                    timeMillis = 1_790_000_000_000L + i,
                    packageName = "com.tencent.mm",
                    title = "支付成功页",
                    text = "记录$i",
                    verdict = "已记账",
                    reason = "自检",
                ),
            )
        }
        val log = repository.accessibilityLog()
        assertEquals(30, log.size)
        assertEquals("记录35", log.first().text)
        repository.clearAccessibilityLog()
        assertTrue(repository.accessibilityLog().isEmpty())
    }

    // ------------------------------------------------------------ 3. 实机发现的微信发红包与收银台边界

    @Test
    fun `微信收银台带零钱剩余余额与验证指纹文案时，提取交易金额而非零钱余额`() {
        val result = PaymentScreenParser.parse(
            packageName = "com.tencent.mm",
            windowClassName = "com.tencent.mm.framework.app.UIPageFragmentActivity",
            rawTexts = listOf(
                "微信红包",
                "¥",
                "10.00",
                "支付方式",
                "零钱(剩余¥123.45)",
                "请验证指纹",
                "使用密码",
            ),
        )
        assertTrue("应识别为收银台草稿：$result", result is ScreenParseResult.Draft)
        val draft = result as ScreenParseResult.Draft
        assertEquals("不能误把零钱剩余余额 123.45 当成交易金额", 1000L, draft.amountCents)
        assertEquals("零钱", draft.paymentMethod)
    }

    @Test
    fun `微信发红包链路：准备页进收银台后直跳聊天页，确认发出红包支出`() {
        val tracker = RedPacketSendTracker()
        val t0 = 1_790_000_000_000L

        val prepareTexts = listOf("发红包", "总金额", "10.00", "元", "¥", "10.00", "塞钱进红包")
        assertTrue(
            PaymentScreenParser.isWechatRedPacketPrepareScreen(
                "com.tencent.mm.plugin.luckymoney.ui.LuckyMoneyNewPrepareUI",
                prepareTexts,
            ),
        )
        val preparedCents = PaymentScreenParser.extractRedPacketPrepareAmountCents(prepareTexts)
        assertEquals(1000L, preparedCents)

        tracker.onPreparePage(preparedCents, t0, isWindowStateChange = true)
        tracker.onCashier(amountCents = 1000L, paymentMethod = "招商银行储蓄卡(1234)", isRedPacketCashier = true, nowMillis = t0 + 4_000L)

        // 付款成功后微信自动关掉收银台和准备页，直接回到 LauncherUI
        val completed = tracker.onReturnToChat(t0 + 8_000L)
        assertNotNull("收银台完成并直跳聊天页应当确认发出红包", completed)
        assertEquals(1000L, completed!!.amountCents)
        assertEquals("招商银行储蓄卡(1234)", completed.paymentMethod)
        assertEquals("发出微信红包", completed.merchant)

        // 再次回到聊天页不重复触发
        assertNull(tracker.onReturnToChat(t0 + 9_000L))
    }

    @Test
    fun `微信发红包在收银台取消退回准备页后，再点返回聊天绝不误记账`() {
        val tracker = RedPacketSendTracker()
        val t0 = 1_790_000_000_000L

        tracker.onPreparePage(2000L, t0, isWindowStateChange = true)
        tracker.onCashier(2000L, "零钱", isRedPacketCashier = true, nowMillis = t0 + 2_000L)
        // 用户在收银台点了关闭，窗口重新切回发红包准备页并停留超过自动关闭宽限期（> 1.8 秒）
        tracker.onPreparePage(2000L, t0 + 4_000L, isWindowStateChange = true)
        // 随后用户放弃发红包，2.5 秒后点左上角返回聊天页
        assertNull("取消过的发红包绝不能记账", tracker.onReturnToChat(t0 + 6_500L))
    }

    @Test
    fun `微信发红包成功时准备页短暂闪回200ms再自动跳回聊天页，仍能准确记账`() {
        val tracker = RedPacketSendTracker()
        val t0 = 1_790_000_000_000L

        tracker.onPreparePage(1000L, t0, isWindowStateChange = true)
        tracker.onCashier(1000L, "零钱", isRedPacketCashier = true, nowMillis = t0 + 3_000L)
        // 实机现象：收银台关闭后 LuckyMoneyNewPrepareUI 短暂恢复 200ms 执行 onActivityResult → finish()
        tracker.onPreparePage(1000L, t0 + 6_000L, isWindowStateChange = true)
        val completed = tracker.onReturnToChat(t0 + 6_250L)
        assertNotNull("准备页仅闪回 250ms 后自动回到聊天页应判定为发送成功", completed)
        assertEquals(1000L, completed!!.amountCents)
        assertEquals("零钱", completed.paymentMethod)
    }

    @Test
    fun `微信发红包即使收银台没吐出金额节点，也能回落用准备页金额完成记账`() {
        val tracker = RedPacketSendTracker()
        val t0 = 1_790_000_000_000L

        tracker.onPreparePage(520L, t0, isWindowStateChange = true)
        // 模拟 Kinda 收银台首帧节点为空
        tracker.onCashier(0L, "", isRedPacketCashier = false, nowMillis = t0 + 3_000L)

        val completed = tracker.onReturnToChat(t0 + 6_000L)
        assertNotNull(completed)
        assertEquals(520L, completed!!.amountCents)
    }

    @Test
    fun `发红包准备页仅收到输入事件文本时，支持整数、一位小数与输入中间态并过滤群红包个数`() {
        // 整数 5 元（来自 TYPE_VIEW_TEXT_CHANGED）
        assertEquals(
            500L,
            PaymentScreenParser.extractRedPacketPrepareAmountCents(
                listOf("5"),
                isDecimalInput = true,
                allowBareNumberInput = true,
            ),
        )
        // 一位小数 5.2 元（来自 TYPE_VIEW_TEXT_CHANGED）
        assertEquals(
            520L,
            PaymentScreenParser.extractRedPacketPrepareAmountCents(
                listOf("5.2"),
                allowBareNumberInput = true,
            ),
        )
        // 刚输入小数点 "10."
        assertEquals(
            1000L,
            PaymentScreenParser.extractRedPacketPrepareAmountCents(
                listOf("10."),
                hintText = "0.00",
                allowBareNumberInput = true,
            ),
        )
        // 非文本输入事件（如点击键盘按键 "1"）绝不能把单个数字解析成 1.00 元覆盖掉 0.01 元
        assertEquals(
            0L,
            PaymentScreenParser.extractRedPacketPrepareAmountCents(
                listOf("1"),
                allowBareNumberInput = false,
            ),
        )
        // 群红包个数输入框与祝福语输入框绝不能误认成金额
        assertEquals(
            0L,
            PaymentScreenParser.extractRedPacketPrepareAmountCents(
                rawTexts = listOf("3"),
                isCountInput = true,
                hintText = "填写个数",
                allowBareNumberInput = true,
            ),
        )
        assertEquals(
            0L,
            PaymentScreenParser.extractRedPacketPrepareAmountCents(
                rawTexts = listOf("666"),
                hintText = "恭喜发财，大吉大利",
                allowBareNumberInput = true,
            ),
        )
        // ChattingMainUI 也识别为微信聊天页
        assertTrue(PaymentScreenParser.isWechatLauncherWindow("com.tencent.mm.ui.chatting.ChattingMainUI"))
    }

    @Test
    fun `发红包准备页闪回宽限期内若用户点击准备页取消操作，再退回聊天绝不误记账`() {
        val tracker = RedPacketSendTracker()
        val t0 = 1_790_000_000_000L

        tracker.onPreparePage(1000L, t0, isWindowStateChange = true)
        tracker.onCashier(1000L, "零钱", isRedPacketCashier = true, nowMillis = t0 + 2_000L)
        // 用户在收银台点取消，退回准备页
        tracker.onPreparePage(0L, t0 + 4_000L, isWindowStateChange = true)
        // 400ms 后用户点了准备页左上角返回（触发 TYPE_VIEW_CLICKED）
        tracker.onUserInteractionOnPrepare(t0 + 4_400L)
        // 紧接着回到聊天页：因已识别到用户在准备页主动操作，绝不误记账
        assertNull("取消后快速手点返回也不应误记账", tracker.onReturnToChat(t0 + 4_600L))
    }

    @Test
    fun `窗口角色追踪器可仅凭窗口ID变化精确识别微信发红包成功，无需LauncherUI节点树文本`() {
        val winTracker = WechatWindowTracker()
        val rpTracker = RedPacketSendTracker()
        val t0 = 1_790_000_000_000L

        // 1. 聊天页 LauncherUI (win=7213)
        winTracker.recordLauncherWindow(7213)
        // 2. 发红包准备页 LuckyMoneyNewPrepareUI (win=7220)，输入 0.01 元，然后弹出加载弹窗 (win=7221)
        winTracker.recordPrepareWindow(7220, fromNonPrepare = true)
        rpTracker.onPreparePage(1L, t0, isWindowStateChange = true)
        // 加载框不覆盖真正的准备页 ID
        winTracker.recordPrepareWindow(7221, fromNonPrepare = false)
        // 3. 进入收银台 UIPageFragmentActivity (win=7222)
        winTracker.recordCashierWindow(7222)
        rpTracker.onCashier(0L, "", isRedPacketCashier = false, nowMillis = t0 + 3_000L)

        // 付款中（收银台窗口仍在）：STILL_PAYING
        assertEquals(
            WechatCashierExitSignal.STILL_PAYING,
            winTracker.evaluateCashierExit(
                listOf(
                    WindowSnapshot(7222, "com.tencent.mm", "", isApplication = true, isActive = true, isFocused = true),
                ),
            ),
        )

        // 收银台关闭，准备页 44ms 短暂恢复：RETURNED_TO_PREPARE
        assertEquals(
            WechatCashierExitSignal.RETURNED_TO_PREPARE,
            winTracker.evaluateCashierExit(
                listOf(
                    WindowSnapshot(7220, "com.tencent.mm", "", isApplication = true, isActive = true, isFocused = true),
                ),
            ),
        )
        rpTracker.onPreparePage(0L, t0 + 8_000L, isWindowStateChange = true)

        // 准备页 44ms 后自动 finish，窗口列表回到 LauncherUI (win=7213)：RETURNED_TO_CHAT
        assertEquals(
            WechatCashierExitSignal.RETURNED_TO_CHAT,
            winTracker.evaluateCashierExit(
                listOf(
                    WindowSnapshot(7213, "com.tencent.mm", "微信", isApplication = true, isActive = true, isFocused = true),
                ),
            ),
        )
        val completed = rpTracker.onReturnToChat(t0 + 8_150L)
        assertNotNull("即使没有 LauncherUI 的切屏事件和聊天节点树，也应凭窗口 ID 确认入账", completed)
        assertEquals(1L, completed!!.amountCents)
    }

    @Test
    fun `用户在收银台直接按Home键切到桌面不会误判为发红包成功`() {
        val winTracker = WechatWindowTracker()
        winTracker.recordLauncherWindow(7213)
        winTracker.recordPrepareWindow(7220, fromNonPrepare = true)
        winTracker.recordCashierWindow(7222)

        val signal = winTracker.evaluateCashierExit(
            listOf(
                WindowSnapshot(5746, "com.miui.home", "系统桌面", isApplication = true, isActive = true, isFocused = true),
            ),
        )
        assertEquals(WechatCashierExitSignal.LEFT_WECHAT, signal)
    }

    @Test
    fun `首次启动未见过LauncherUI时，收银台与准备页均消失且焦点回到标题为微信的主窗口也能识别完成`() {
        val winTracker = WechatWindowTracker()
        winTracker.recordPrepareWindow(7220, fromNonPrepare = true)
        winTracker.recordCashierWindow(7222)

        assertEquals(
            WechatCashierExitSignal.RETURNED_TO_CHAT,
            winTracker.evaluateCashierExit(
                listOf(
                    WindowSnapshot(7213, "com.tencent.mm", "微信", isApplication = true, isActive = true, isFocused = true),
                ),
            ),
        )
    }

    @Test
    fun `普通支付成功页与发出红包绝不劫持先前无关的0元待确认通知，且后续扣款通知正常去重`() {
        val repository = repo()
        repository.enableChannelAccount(AccountType.WECHAT)
        val t0 = 1_790_000_000_000L

        // 假设存在一条先前遗留的 0 元待确认（例如非红包/转账类的未知提醒）
        repository.addNotificationEntry(
            channel = AccountType.WECHAT,
            amountCents = 0L,
            isIncome = false,
            merchant = "待确认",
            epochMillis = t0,
            orderId = "notif-unrelated-pending",
            rawText = "微信支付 某条未知服务提醒",
            needsReview = true,
        )

        // 1 分 20 秒后通过无障碍支付成功页记录「中国电信 -49.90 · 零钱」
        val outcome = repository.recordAccessibilityPayment(
            channel = AccountType.WECHAT,
            pageKind = PaymentPageKind.PAY_SUCCESS,
            amountCents = 4990L,
            isIncome = false,
            merchant = "中国电信",
            paymentMethod = "零钱",
            nowMillis = t0 + 80_000L,
        )
        assertEquals("PAY_SUCCESS 必须新建 ACCESSIBILITY 记录，绝不劫持无关待确认", LedgerRepository.AccessibilityRecordOutcome.INSERTED, outcome)

        // 同一秒微信支付通知到达「已支付¥49.90」→ 必须与刚才的 ACCESSIBILITY 记录融合去重
        val notifInserted = repository.addNotificationEntry(
            channel = AccountType.WECHAT,
            amountCents = 4990L,
            isIncome = false,
            merchant = "微信支付",
            epochMillis = t0 + 80_500L,
            orderId = "notif-4990-1",
            rawText = "微信支付 已支付¥49.90",
            needsReview = false,
        )
        assertFalse("无障碍已记录 49.90，通知不应重复插入", notifInserted)

        val realEntries = repository.allEntries().filter { it.kind != LedgerRepository.KIND_NEEDS_REVIEW }
        assertEquals(1, realEntries.size)
        assertEquals("中国电信", realEntries.single().merchant)
        assertEquals(EntrySource.ACCESSIBILITY, realEntries.single().source)
        assertEquals("付款方式：零钱", realEntries.single().note)
    }

    @Test
    fun `合并通知跨分钟重投已记过的旧账时不再重复入账，但连续两笔真实同金额消费仍保留两笔`() {
        val repository = repo()
        repository.enableChannelAccount(AccountType.WECHAT)
        val t0 = 1_790_000_000_000L

        // 16:10 买第一瓶 3 元水（单条通知）
        assertTrue(
            repository.addNotificationEntry(
                channel = AccountType.WECHAT,
                amountCents = 300L,
                isIncome = false,
                merchant = "微信支付",
                epochMillis = t0,
                orderId = "notif-300-single",
                rawText = "微信支付 已扣费¥3.00",
                needsReview = false,
            ),
        )

        // 2 分钟后又买 12 元零食，微信合并通知跨分钟重投了 [3.00, 12.00]
        assertFalse(
            "合并通知里的旧 3.00（occ=0）已有 1 条，不应重复入账",
            repository.addNotificationEntry(
                channel = AccountType.WECHAT,
                amountCents = 300L,
                isIncome = false,
                merchant = "微信支付",
                epochMillis = t0 + 120_000L,
                orderId = "notif-300-merged-t2-0",
                rawText = "微信支付 已扣费¥3.00",
                needsReview = false,
                isFromMergedSummary = true,
                mergedOccurrenceIndex = 0,
            ),
        )
        assertTrue(
            "合并通知里的新 12.00（occ=0）应正常入账",
            repository.addNotificationEntry(
                channel = AccountType.WECHAT,
                amountCents = 1200L,
                isIncome = false,
                merchant = "微信支付",
                epochMillis = t0 + 120_000L,
                orderId = "notif-1200-merged-t2-0",
                rawText = "微信支付 已扣费¥12.00",
                needsReview = false,
                isFromMergedSummary = true,
                mergedOccurrenceIndex = 0,
            ),
        )

        // 又过 30 秒真买了第二瓶 3 元水，合并通知里 3.00 出现了第二次（occ=1）→ 必须正常记入第二笔
        assertTrue(
            "真实第二笔 3.00（occ=1）必须正常入账",
            repository.addNotificationEntry(
                channel = AccountType.WECHAT,
                amountCents = 300L,
                isIncome = false,
                merchant = "微信支付",
                epochMillis = t0 + 150_000L,
                orderId = "notif-300-merged-t3-1",
                rawText = "微信支付 已扣费¥3.00",
                needsReview = false,
                isFromMergedSummary = true,
                mergedOccurrenceIndex = 1,
            ),
        )

        assertEquals(3, repository.count())
    }

    @Test
    fun `备注合并时，带尾号的更具体付款方式原地升级替换短版本而不拼出两段付款方式`() {
        val merged = LedgerRepository.mergeNotes(
            existing = "付款方式：招商银行储蓄卡",
            incoming = "付款方式：招商银行储蓄卡(9209)",
        )
        assertEquals("付款方式：招商银行储蓄卡(9209)", merged)
    }

    @Test
    fun `微信向他人转账链路：RemittanceUI输入金额进收银台后跳RemittanceResultNewUI立即确认支出且不重复`() {
        val tracker = RedPacketSendTracker()
        val t0 = 1_790_000_000_000L

        assertTrue(
            PaymentScreenParser.isWechatTransferPrepareScreen(
                "com.tencent.mm.plugin.remittance.ui.RemittanceUI",
                emptyList(),
            ),
        )
        assertFalse(
            "跳板页 RemittanceAdapterUI 不应误判为转账编辑页",
            PaymentScreenParser.isWechatTransferPrepareScreen(
                "com.tencent.mm.plugin.remittance.ui.RemittanceAdapterUI",
                emptyList(),
            ),
        )
        assertTrue(
            PaymentScreenParser.isWechatTransferResultScreen(
                "com.tencent.mm.plugin.remittance.ui.RemittanceResultNewUI",
            ),
        )

        // 1. 在 RemittanceUI 通过 TYPE_VIEW_TEXT_CHANGED 输入 18.5
        val amount = PaymentScreenParser.extractRedPacketPrepareAmountCents(
            listOf("18.5"),
            allowBareNumberInput = true,
        )
        assertEquals(1850L, amount)
        tracker.onPreparePage(amount, t0, isWindowStateChange = false, kind = WechatOutgoingKind.TRANSFER)

        // 2. 忽略转账说明备注框里的数字
        assertEquals(
            0L,
            PaymentScreenParser.extractRedPacketPrepareAmountCents(
                listOf("2026"),
                hintText = "添加转账说明",
                allowBareNumberInput = true,
            ),
        )

        // 3. 进入收银台 UIPageFragmentActivity
        tracker.onCashier(0L, "", isRedPacketCashier = false, nowMillis = t0 + 2_000L)

        // 4. 付款成功后跳转 RemittanceResultNewUI → 立即确认支出 18.50
        val completed = tracker.onResultPage(t0 + 6_000L, kind = WechatOutgoingKind.TRANSFER)
        assertNotNull("进入转账结果页应立即确认转出", completed)
        assertEquals(1850L, completed!!.amountCents)
        assertEquals("微信转账", completed.merchant)
        assertEquals(WechatOutgoingKind.TRANSFER, completed.kind)

        // 5. 用户点「完成」回到 LauncherUI 时绝不再重复触发
        assertNull("点完成回到聊天页不应重复记账", tracker.onReturnToChat(t0 + 8_000L))
    }

    @Test
    fun `向他人转账待对方收款页面记为支出，收到转账与支付宝红包详情页记为收入`() {
        // 1. 发出去的转账「待对方收款」——钱已扣出，应记为支出
        val outgoing = PaymentScreenParser.parse(
            packageName = "com.tencent.mm",
            windowClassName = "com.tencent.mm.plugin.remittance.ui.RemittanceResultNewUI",
            rawTexts = listOf("待对方收款", "转账给张三", "¥50.00", "转账时间", "2026-11-29 17:00:00", "完成"),
        ) as? ScreenParseResult.Confirmed
        assertNotNull("发出的转账待对方收款应记为支出", outgoing)
        assertFalse(outgoing!!.isIncome)
        assertEquals(5000L, outgoing.amountCents)
        assertEquals("张三", outgoing.merchant)

        // 2. 收到转账「你已收钱，资金已存入零钱」——应记为收入
        val incomingTransfer = PaymentScreenParser.parse(
            packageName = "com.tencent.mm",
            windowClassName = "com.tencent.mm.plugin.remittance.ui.RemittanceDetailUI",
            rawTexts = listOf("你已收钱，资金已存入零钱", "¥88.00", "来自李四的转账", "收款时间", "2026-11-29 17:05:00"),
        ) as? ScreenParseResult.Confirmed
        assertNotNull("收到转账已收钱应记为收入", incomingTransfer)
        assertTrue(incomingTransfer!!.isIncome)
        assertEquals(8800L, incomingTransfer.amountCents)
        assertEquals("李四", incomingTransfer.merchant)
        assertEquals("零钱", incomingTransfer.paymentMethod)

        // 3. 支付宝收到红包详情页——应记为收入
        val alipayRedPacket = PaymentScreenParser.parse(
            packageName = "com.eg.android.AlipayGphone",
            windowClassName = null,
            rawTexts = listOf("王五的红包", "6.66", "元", "已存入余额，可直接消费"),
        ) as? ScreenParseResult.Confirmed
        assertNotNull("支付宝红包已存入余额应记为收入", alipayRedPacket)
        assertTrue(alipayRedPacket!!.isIncome)
        assertEquals(666L, alipayRedPacket.amountCents)
        assertEquals("支付宝红包-王五", alipayRedPacket.merchant)
        assertEquals("余额", alipayRedPacket.paymentMethod)
    }

    @Test
    fun `微信领取新红包与确认收款在详情页c=0时走方案1兜底，历史旧红包与返回点击绝不误触发`() {
        val tracker = WechatIncomingTracker()
        val t0 = 1_790_000_000_000L

        // 1. 真正领新红包：封面弹窗停留 800ms 或点击「開」→ 进详情页 → +950ms 未解析出金额 → 产出 RED_PACKET
        tracker.onRedPacketReceivePage(t0)
        tracker.onRedPacketReceiveClicked(t0 + 600L)
        assertTrue(tracker.onRedPacketDetailEntered(t0 + 800L))
        assertEquals(WechatIncomingKind.RED_PACKET, tracker.consumeRedPacketPendingIfUnresolved(t0 + 1_750L))
        // 已消费后同一秒不重复
        assertNull(tracker.consumeRedPacketPendingIfUnresolved(t0 + 2_000L))

        // 2. 刚领新红包不到 950ms 就火速退回聊天 → onLeftToChat 同样产出一次 RED_PACKET，且 10 秒防抖挡住下一笔同秒误触
        val t1 = t0 + 15_000L
        tracker.onRedPacketReceivePage(t1)
        assertTrue(tracker.onRedPacketDetailEntered(t1 + 600L))
        assertEquals(WechatIncomingKind.RED_PACKET, tracker.onLeftToChat(t1 + 900L))
        assertNull(tracker.consumeRedPacketPendingIfUnresolved(t1 + 1_600L))

        // 3. 翻看历史旧红包：实测封面页仅闪 168ms 自动跳过且无点击 → 绝不生成待确认
        val t2 = t0 + 30_000L
        tracker.onRedPacketReceivePage(t2)
        assertFalse("168ms 自动跳过历史红包不应触发待确认", tracker.onRedPacketDetailEntered(t2 + 168L))
        assertNull(tracker.consumeRedPacketPendingIfUnresolved(t2 + 1_200L))

        // 4. 点开未领红包按 X 关掉未进入详情页 → 绝不生成待确认
        val t3 = t0 + 45_000L
        tracker.onRedPacketReceivePage(t3)
        assertNull(tracker.onLeftToChat(t3 + 1_000L))

        // 5. 若详情页可读并已由解析器确认精确金额 → 立即抑制待确认兜底
        val t4 = t0 + 60_000L
        tracker.onRedPacketReceivePage(t4)
        assertTrue(tracker.onRedPacketDetailEntered(t4 + 700L))
        tracker.onParsedConfirmed(PaymentPageKind.RED_PACKET)
        assertNull("已有精确金额解析时绝不能再生成 0 元待确认", tracker.consumeRedPacketPendingIfUnresolved(t4 + 1_700L))

        // 6. 接收转账：进入 RemittanceDetailUI，点「确认收款」后 750ms 仍停留在详情页 → 产出 TRANSFER（同次访问仅一次）
        val t5 = t0 + 80_000L
        tracker.onTransferDetailEntered(t5)
        assertFalse("点击「返回」不能触发待确认", tracker.onTransferDetailClicked(listOf("返回"), t5 + 300L))
        assertTrue(tracker.onTransferDetailClicked(listOf("确认收款"), t5 + 500L))
        assertNull("若已离开详情页说明是导航返回而非确认收款", tracker.consumeTransferPendingIfStillOnDetail(stillOnTransferDetail = false, nowMillis = t5 + 1_250L))
        assertTrue(tracker.onTransferDetailClicked(listOf("确认收款"), t5 + 1_500L))
        assertEquals(WechatIncomingKind.TRANSFER, tracker.consumeTransferPendingIfStillOnDetail(stillOnTransferDetail = true, nowMillis = t5 + 2_250L))
        assertNull("同次访问详情页只记一次", tracker.consumeTransferPendingIfStillOnDetail(stillOnTransferDetail = true, nowMillis = t5 + 3_000L))
    }

    @Test
    fun `微信收红包无障碍待确认预置为收入，与通知待确认不重复，并在官方账单导入时自动原地补全金额与发送人`() {
        val repository = repo()
        repository.enableChannelAccount(AccountType.WECHAT)
        val at = 1_790_000_000_000L

        // 1. 聊天通知先到达 [微信红包] 待确认（默认 isIncome=false）
        assertTrue(
            repository.addNotificationEntry(
                channel = AccountType.WECHAT,
                amountCents = 0L,
                isIncome = false,
                merchant = "待确认",
                epochMillis = at,
                orderId = "notif-rp-pending-1",
                rawText = "[微信红包]恭喜发财",
                needsReview = true,
            ),
        )

        // 2. 无障碍领红包后 c=0 兜底触发 → 原地升级为「收到微信红包 + isIncome=true」，绝不插第二条
        val upgradeOutcome = repository.recordAccessibilityPendingIncome(
            channel = AccountType.WECHAT,
            pageKind = PaymentPageKind.RED_PACKET,
            nowMillis = at + 3_000L,
        )
        assertEquals(LedgerRepository.AccessibilityRecordOutcome.ENRICHED, upgradeOutcome)
        assertEquals(1, repository.count())
        val upgraded = repository.allEntries().single()
        assertTrue("升级后待确认默认方向必须是收入", upgraded.isIncome)
        assertEquals("收到微信红包", upgraded.merchant)

        // 3. 若全新直接由无障碍建待确认（聊天内抢红包无通知），15 分钟后的新红包应正常新建且后续同类通知不重复
        val t2 = at + 900_000L
        val directOutcome = repository.recordAccessibilityPendingIncome(
            channel = AccountType.WECHAT,
            pageKind = PaymentPageKind.RED_PACKET,
            nowMillis = t2,
        )
        assertEquals(LedgerRepository.AccessibilityRecordOutcome.INSERTED, directOutcome)
        assertEquals(2, repository.count())
        val directEntry = repository.allEntries().first { it.epochMillis == t2 }
        assertTrue(directEntry.isIncome)
        assertEquals(EntrySource.ACCESSIBILITY, directEntry.source)
        assertFalse(
            "已有无障碍红包待确认时，后续同类通知待确认不能重复插入",
            repository.addNotificationEntry(
                channel = AccountType.WECHAT,
                amountCents = 0L,
                isIncome = false,
                merchant = "待确认",
                epochMillis = t2 + 2_000L,
                orderId = "notif-rp-pending-2",
                rawText = "[微信红包]大吉大利",
                needsReview = true,
            ),
        )
        assertEquals(2, repository.count())

        // 4. 导入微信官方账单时，两条待确认被原地补全为真实金额与真实发送人，不重复
        val billTime = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
            .apply { timeZone = TimeZone.getTimeZone("Asia/Shanghai") }
            .format(Date(t2 + 5_000L))
        val firstBillTime = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
            .apply { timeZone = TimeZone.getTimeZone("Asia/Shanghai") }
            .format(Date(at + 5_000L))
        val parsed = BillImporter.parseText(
            buildString {
                appendLine("微信支付账单明细,,,,,,,,,,")
                appendLine("交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,商户单号,备注")
                appendLine("$billTime,微信红包,张三,/,收入,¥6.66,零钱,已存入零钱,420000902,,")
                appendLine("$firstBillTime,微信红包,李四,/,收入,¥5.20,零钱,已存入零钱,420000901,,")
            },
        )
        val summary = repository.importBill(parsed.records, parsed.platform.label)
        assertEquals(2, summary.reconciledPending)
        assertEquals(0, summary.imported)
        assertEquals(2, repository.count())
        val reconciled = repository.allEntries().first { it.epochMillis == t2 }
        assertEquals(666L, reconciled.amountCents)
        assertTrue(reconciled.isIncome)
        assertEquals("张三", reconciled.merchant)
    }

    @Test
    fun `微信转账边界加固：面对面收款码结果页、停留结果页2分钟、重建LauncherUI窗口、连发两笔同金额转账均不漏记`() {
        // 1. RemittanceBusiResultUI 归类为转账结果页，而非收款详情页
        assertTrue(PaymentScreenParser.isWechatTransferResultScreen("com.tencent.mm.plugin.remittance.ui.RemittanceBusiResultUI"))
        assertFalse(PaymentScreenParser.isWechatTransferDetailScreen("com.tencent.mm.plugin.remittance.ui.RemittanceBusiResultUI"))

        // 2. 转账停留结果页 120 秒后再点「完成」仍在 180 秒有效期内，不丢失
        val tracker = RedPacketSendTracker()
        val t0 = 1_790_000_000_000L
        tracker.onPreparePage(123400L, t0, isWindowStateChange = true, kind = WechatOutgoingKind.TRANSFER)
        tracker.onCashier(0L, "", isRedPacketCashier = false, nowMillis = t0 + 2_000L, isTransferCashier = true)
        val completed = tracker.onReturnToChat(t0 + 122_000L)
        assertNotNull("停留转账结果页 2 分钟再点完成仍应成功入库", completed)
        assertEquals(123400L, completed!!.amountCents)
        assertEquals(WechatOutgoingKind.TRANSFER, completed.kind)

        // 3. WechatWindowTracker 支持多聊天窗口 ID（ChattingMainUI + 重建后的 LauncherUI）
        val winTracker = WechatWindowTracker()
        winTracker.recordLauncherWindow(22976)
        winTracker.recordLauncherWindow(22978)
        winTracker.recordPrepareWindow(22999, fromNonPrepare = true)
        winTracker.recordCashierWindow(23001)
        assertEquals(
            WechatCashierExitSignal.RETURNED_TO_CHAT,
            winTracker.evaluateCashierExit(
                listOf(WindowSnapshot(22996, "com.tencent.mm", "微信", isApplication = true, isActive = true, isFocused = true)),
            ),
        )

        // 4. 25 秒内连发两笔同金额 50 元微信转账，两笔都必须保留（仅 10 秒内防抖）
        val repository = repo()
        repository.enableChannelAccount(AccountType.WECHAT)
        val first = repository.recordAccessibilityPayment(
            channel = AccountType.WECHAT,
            pageKind = PaymentPageKind.TRANSFER_SEND,
            amountCents = 5000L,
            isIncome = false,
            merchant = "微信转账",
            nowMillis = t0,
        )
        val second = repository.recordAccessibilityPayment(
            channel = AccountType.WECHAT,
            pageKind = PaymentPageKind.TRANSFER_SEND,
            amountCents = 5000L,
            isIncome = false,
            merchant = "微信转账",
            nowMillis = t0 + 25_000L,
        )
        assertEquals(LedgerRepository.AccessibilityRecordOutcome.INSERTED, first)
        assertEquals("25 秒后发第二笔同金额转账不应被误吞", LedgerRepository.AccessibilityRecordOutcome.INSERTED, second)
        assertEquals(2, repository.count())
    }

    @Test
    fun `方案2微信小程序窗口识别与标题清洗过滤无效泛称`() {
        assertTrue(PaymentScreenParser.isWechatMiniProgramWindow("com.tencent.mm.plugin.appbrand.ui.AppBrandUI00"))
        assertTrue(PaymentScreenParser.isWechatMiniProgramWindow("com.tencent.mm.plugin.appbrand.ui.AppBrandUI"))
        assertFalse(PaymentScreenParser.isWechatMiniProgramWindow("com.tencent.mm.plugin.appbrand.ui.AppBrandXWebDownloadProxyUI"))
        assertFalse(PaymentScreenParser.isWechatMiniProgramWindow("com.tencent.mm.ui.LauncherUI"))

        assertEquals(
            "瑞幸咖啡",
            PaymentScreenParser.extractMiniProgramTitle("瑞幸咖啡", listOf("微信")),
        )
        assertEquals(
            "美团外卖",
            PaymentScreenParser.extractMiniProgramTitle("微信", listOf("美团外卖")),
        )
        assertEquals(
            "",
            PaymentScreenParser.extractMiniProgramTitle("正在加载", listOf("微信", "小程序")),
        )
    }
}
