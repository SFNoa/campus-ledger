package com.morchid.ecardledger.notification

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.morchid.ecardledger.accessibility.MiniProgramContext
import com.morchid.ecardledger.accessibility.MiniProgramContextCache
import com.morchid.ecardledger.data.AccountType
import com.morchid.ecardledger.data.LedgerRepository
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PasswordlessEnricherTest {

    @Before
    fun setUp() {
        ExternalClueCache.clear()
        MiniProgramContextCache.clear()
    }

    private fun repo(): LedgerRepository =
        LedgerRepository(ApplicationProvider.getApplicationContext<Context>())

    // ------------------------------------------------------------ 方案 1：银行 App / 短信通知解析

    @Test
    fun `方案1可从常见银行短信与App通知提取商户、金额与带尾号付款方式，且绝不误抓余额与验证码`() {
        val t0 = 1_790_000_000_000L

        // 1. 招商银行短信（带财付通-商户 + 快捷支付 + 末尾账户余额）
        val cmb = ExternalNotificationClueParser.parse(
            packageName = "com.android.mms",
            appLabel = "短信",
            title = "95555",
            body = "您账户9209于12月06日17:30在财付通-中国电信快捷支付人民币49.90元，余额1234.56元。【招商银行】",
            nowMillis = t0,
        )
        assertNotNull(cmb)
        assertEquals(ExternalClueKind.BANK_OR_SMS, cmb!!.kind)
        assertEquals(4990L, cmb.amountCents)
        assertFalse(cmb.isIncome)
        assertEquals("中国电信", cmb.merchant)
        assertEquals("招商银行(9209)", cmb.paymentMethod)
        assertEquals(AccountType.WECHAT, cmb.channelHint)

        // 2. 工商银行（带储蓄卡尾号 + 括号商户）
        val icbc = ExternalNotificationClueParser.parse(
            packageName = "com.icbc",
            appLabel = "中国工商银行",
            title = "中国工商银行",
            body = "您尾号1234储蓄卡12月6日17:30快捷支付支出(财付通-美团外卖)26.50元，余额800.00元。",
            nowMillis = t0,
        )
        assertNotNull(icbc)
        assertEquals(2650L, icbc!!.amountCents)
        assertEquals("美团外卖", icbc.merchant)
        assertEquals("工商银行储蓄卡(1234)", icbc.paymentMethod)

        // 3. 农业银行（无「元」字，带负号小数金额与商户名称）
        val abc = ExternalNotificationClueParser.parse(
            packageName = "com.android.bankabc",
            appLabel = "中国农业银行",
            title = "农业银行",
            body = "您尾号4321借记卡完成网上支付交易，金额-35.00，商户名称：支付宝-饿了么，余额100.00。",
            nowMillis = t0,
        )
        assertNotNull(abc)
        assertEquals(3500L, abc!!.amountCents)
        assertFalse(abc.isIncome)
        assertEquals("饿了么", abc.merchant)
        assertEquals("农业银行储蓄卡(4321)", abc.paymentMethod)
        assertEquals(AccountType.ALIPAY, abc.channelHint)

        // 4. 信用卡消费（商户仅写网关财付通时，商户留空但仍保留带尾号信用卡付款方式）
        val credit = ExternalNotificationClueParser.parse(
            packageName = "com.cmbchina.ccd.pluto.cmbActivity",
            appLabel = "掌上生活",
            title = "掌上生活",
            body = "您尾号5678的信用卡快捷支付消费18.50元，商户：财付通，可用额度20000.00元。",
            nowMillis = t0,
        )
        assertNotNull(credit)
        assertEquals(1850L, credit!!.amountCents)
        assertEquals("", credit.merchant)
        assertEquals("招商银行信用卡(5678)", credit.paymentMethod)

        // 5. 银行退款入账识别为收入
        val refund = ExternalNotificationClueParser.parse(
            packageName = "com.android.mms",
            appLabel = "短信",
            title = "95533",
            body = "【建设银行】您尾号8888储蓄卡12月06日退款入账19.90元（财付通-瑞幸咖啡），活期余额500.00元。",
            nowMillis = t0,
        )
        assertNotNull(refund)
        assertTrue(refund!!.isIncome)
        assertEquals(1990L, refund.amountCents)
        assertEquals("瑞幸咖啡", refund.merchant)
        assertEquals("建设银行储蓄卡(8888)", refund.paymentMethod)

        // 6. 验证码、取件码、账单提醒一律硬忽略
        assertNull(
            ExternalNotificationClueParser.parse(
                "com.android.mms", "短信", "95555",
                "【招商银行】验证码123456，您正在进行快捷支付26.50元，请勿泄露。", t0,
            ),
        )
        assertNull(
            ExternalNotificationClueParser.parse(
                "com.android.mms", "短信", "菜鸟驿站",
                "凭取件码12-3-4567取件，已签收。", t0,
            ),
        )
    }

    @Test
    fun `方案1可解析第三方消费App下单与免密扣款通知，同时硬隔离聊天软件与营销通知`() {
        val t0 = 1_790_000_000_000L

        // 1. 美团外卖接单通知提取子店铺名
        val meituan = ExternalNotificationClueParser.parse(
            packageName = "com.sankuai.meituan.takeoutnew",
            appLabel = "美团外卖",
            title = "美团外卖",
            body = "商家已接单，骑手正在赶往「霸王茶姬」取餐",
            nowMillis = t0,
        )
        assertNotNull(meituan)
        assertEquals(ExternalClueKind.MERCHANT_APP, meituan!!.kind)
        assertEquals("霸王茶姬", meituan.merchant)
        assertEquals(0L, meituan.amountCents)

        // 2. 滴滴出行免密自动扣款带精确金额
        val didi = ExternalNotificationClueParser.parse(
            packageName = "com.sdu.didi.psnger",
            appLabel = "滴滴出行",
            title = "滴滴出行",
            body = "您的行程已自动扣款18.20元，祝您出行愉快",
            nowMillis = t0,
        )
        assertNotNull(didi)
        assertEquals("滴滴出行", didi!!.merchant)
        assertEquals(1820L, didi.amountCents)

        // 3. QQ/钉钉/系统通知与营销优惠券/待支付提醒全部忽略
        assertNull(
            ExternalNotificationClueParser.parse(
                "com.tencent.mobileqq", "QQ", "张三", "我刚支付成功50元", t0,
            ),
        )
        assertNull(
            ExternalNotificationClueParser.parse(
                "com.sankuai.meituan", "美团", "美团", "送你20元满减优惠券，限时领取", t0,
            ),
        )
        assertNull(
            ExternalNotificationClueParser.parse(
                "com.xunmeng.pinduoduo", "拼多多", "拼多多", "您有一笔待支付订单¥39.90，请尽快支付", t0,
            ),
        )
    }

    // ------------------------------------------------------------ 方案 3（方式 A）：UsageStats 纯逻辑

    @Test
    fun `方案3方式A精准识别扣款瞬间的前台消费App，并在锁屏、微信内或离开超时后安全放弃`() {
        val anchor = 1_790_000_120_000L

        // 1. 在美团停留 45 秒后点免密支付 → 命中美团
        val hitMeituan = ForegroundAppResolver.resolveFromEvents(
            events = listOf(
                UsageEventRecord("com.sankuai.meituan", ForegroundAppResolver.EVENT_ACTIVITY_RESUMED, anchor - 45_000L),
            ),
            anchorMillis = anchor,
        )
        assertEquals("com.sankuai.meituan", hitMeituan?.first)

        // 2. 在拼多多免密付完 1 秒切回本 App 看账本 → 仍正确归属拼多多
        val hitPddBeforeSwitch = ForegroundAppResolver.resolveFromEvents(
            events = listOf(
                UsageEventRecord("com.xunmeng.pinduoduo", ForegroundAppResolver.EVENT_ACTIVITY_RESUMED, anchor - 8_000L),
                UsageEventRecord("com.morchid.ecardledger", ForegroundAppResolver.EVENT_ACTIVITY_RESUMED, anchor + 500L),
            ),
            anchorMillis = anchor,
        )
        assertEquals("com.xunmeng.pinduoduo", hitPddBeforeSwitch?.first)

        // 3. 锁屏后触发的后台自动续费/乘车码延迟扣款 → 绝不把锁屏前的美团乱扣上去
        val lockedScreen = ForegroundAppResolver.resolveFromEvents(
            events = listOf(
                UsageEventRecord("com.sankuai.meituan", ForegroundAppResolver.EVENT_ACTIVITY_RESUMED, anchor - 40_000L),
                UsageEventRecord("android", ForegroundAppResolver.EVENT_SCREEN_NON_INTERACTIVE, anchor - 10_000L),
            ),
            anchorMillis = anchor,
        )
        assertNull("锁屏自动扣款不应错归给旧前台 App", lockedScreen)

        // 4. 10 秒前从美团切去微信扫码付款 → 当前在微信内，绝不把微信扫码错归给美团
        val inWechat = ForegroundAppResolver.resolveFromEvents(
            events = listOf(
                UsageEventRecord("com.sankuai.meituan", ForegroundAppResolver.EVENT_ACTIVITY_RESUMED, anchor - 30_000L),
                UsageEventRecord("com.tencent.mm", ForegroundAppResolver.EVENT_ACTIVITY_RESUMED, anchor - 10_000L),
            ),
            anchorMillis = anchor,
        )
        assertNull("当前在微信内支付时不应错归给先前浏览过的美团", inWechat)

        // 5. 切回桌面已超过 5 秒 → 返回 null
        val leftToHome = ForegroundAppResolver.resolveFromEvents(
            events = listOf(
                UsageEventRecord("com.sankuai.meituan", ForegroundAppResolver.EVENT_ACTIVITY_RESUMED, anchor - 20_000L),
                UsageEventRecord("com.miui.home", ForegroundAppResolver.EVENT_ACTIVITY_RESUMED, anchor - 8_000L),
            ),
            anchorMillis = anchor,
        )
        assertNull("回桌面超过 5 秒不应归属旧 App", leftToHome)
    }

    // ------------------------------------------------------------ 三层融合与事后回填

    @Test
    fun `方案1+2+3协同融合：银行卡尾号可与前台App叠加补全，小程序与前台App按时间先后仲裁`() {
        val t0 = 1_790_000_000_000L

        // 1. 银行线索只带卡号（无子商户）+ 方案 3 前台应用（中国电信）→ 叠加产出「中国电信 + 招商银行储蓄卡(9209)」
        ExternalClueCache.put(
            ExternalClue(
                packageName = "com.cmbchina.pb",
                kind = ExternalClueKind.BANK_OR_SMS,
                merchant = "",
                paymentMethod = "招商银行储蓄卡(9209)",
                amountCents = 4990L,
                isIncome = false,
                channelHint = AccountType.WECHAT,
                capturedAtMillis = t0 - 1_000L,
            ),
        )
        val composed = PasswordlessEnricher.resolve(
            channel = AccountType.WECHAT,
            amountCents = 4990L,
            isIncome = false,
            currentMerchant = "微信支付",
            currentPaymentMethod = "",
            postTimeMillis = t0,
            miniProgram = null,
            foregroundApp = ForegroundAppResult("com.ct.client", "中国电信", t0 - 3_000L),
        )
        assertEquals("中国电信", composed.merchant)
        assertEquals("招商银行储蓄卡(9209)", composed.paymentMethod)
        assertEquals("银行通知+前台应用", composed.sourceTag)

        // 2. 微信内小程序免密（foregroundApp = null）→ 方案 2 补全为「瑞幸咖啡」
        MiniProgramContextCache.record("瑞幸咖啡", t0 - 4_000L)
        val fromMini = PasswordlessEnricher.resolve(
            channel = AccountType.WECHAT,
            amountCents = 990L,
            isIncome = false,
            currentMerchant = "微信支付",
            currentPaymentMethod = "",
            postTimeMillis = t0,
            foregroundApp = null,
        )
        assertEquals("瑞幸咖啡", fromMini.merchant)
        assertEquals("小程序标题", fromMini.sourceTag)

        // 3. 18 秒前开过瑞幸小程序，2 秒前切到美团下单 → 按时间戳取更近的「美团」
        val newerApp = PasswordlessEnricher.resolve(
            channel = AccountType.WECHAT,
            amountCents = 2650L,
            isIncome = false,
            currentMerchant = "微信支付",
            currentPaymentMethod = "",
            postTimeMillis = t0,
            miniProgram = MiniProgramContext("瑞幸咖啡", t0 - 18_000L),
            foregroundApp = ForegroundAppResult("com.sankuai.meituan", "美团", t0 - 2_000L),
        )
        assertEquals("美团", newerApp.merchant)
        assertEquals("前台应用", newerApp.sourceTag)
    }

    @Test
    fun `银行短信比微信免密通知晚到8秒时，可按同金额原地回填商户、分类与银行卡付款方式且不重复`() {
        val repository = repo()
        repository.enableChannelAccount(AccountType.WECHAT)
        val t0 = 1_790_000_000_000L

        // 1. 微信先推送极简免密通知「已支付¥49.90」落库
        assertTrue(
            repository.addNotificationEntry(
                channel = AccountType.WECHAT,
                amountCents = 4990L,
                isIncome = false,
                merchant = "微信支付",
                epochMillis = t0,
                orderId = "notif-passwordless-4990",
                rawText = "微信支付 已支付¥49.90",
                needsReview = false,
            ),
        )

        // 2. 8 秒后招行短信到达 → 事后原地回填商户与带尾号付款方式
        val upgraded = repository.enrichRecentPaymentFromExternalClue(
            amountCents = 4990L,
            isIncome = false,
            merchant = "中国电信",
            paymentMethod = "招商银行储蓄卡(9209)",
            channelHint = AccountType.WECHAT,
            nowMillis = t0 + 8_000L,
        )
        assertTrue(upgraded)
        assertEquals(1, repository.count())
        val entry = repository.allEntries().single()
        assertEquals("中国电信", entry.merchant)
        assertEquals("付款方式：招商银行储蓄卡(9209)", entry.note)
        assertEquals("招商银行储蓄卡(9209)", entry.payName)

        // 3. 金额不匹配的银行通知绝不误改其他账目，也不新增记录
        val unrelated = repository.enrichRecentPaymentFromExternalClue(
            amountCents = 9999L,
            isIncome = false,
            merchant = "线下POS刷卡",
            paymentMethod = "招商银行储蓄卡(9209)",
            channelHint = null,
            nowMillis = t0 + 10_000L,
        )
        assertFalse(unrelated)
        assertEquals(1, repository.count())
    }
}
