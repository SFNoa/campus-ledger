package com.morchid.ecardledger.notification

import com.morchid.ecardledger.data.AccountType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 通知解析测试。
 *
 * 这里的用例分三类：
 *  1. **必须识别**的真支付通知（微信支付/支付宝的付款、收款、退款）
 *  2. **必须忽略**的噪音 —— 这一组是**真机反馈打回来补的**：
 *     用户发现「来自微信的任何消息都会被记录」，根因有两个（见下面各用例的注释）
 *  3. 微信**红包/转账通知不带金额**这一客观限制的处理方式
 *
 * ⚠️ 文案样本是按常见格式构造的，不是逐条从真机抓的；规则表可以随时加。
 */
class PaymentNotificationParserTest {

    private val wechat = "com.tencent.mm"
    private val alipay = "com.eg.android.AlipayGphone"

    /** 聊天场景里的标题通常是联系人/群名 */
    private val friend = "张三"
    private val group = "宿舍群(6)"

    private fun parse(pkg: String, title: String?, text: String?) =
        PaymentNotificationParser.parse(pkg, title, text)

    /** 只关心「解析成功」的场景用这个取结果 */
    private fun parsed(pkg: String, title: String?, text: String?) =
        (parse(pkg, title, text) as? NotificationParse.Parsed)?.payment

    // ------------------------------------------------------------ 来源

    @Test
    fun `只认微信与支付宝两个来源`() {
        assertEquals(AccountType.WECHAT, PaymentNotificationParser.channelOf(wechat))
        assertEquals(AccountType.ALIPAY, PaymentNotificationParser.channelOf(alipay))
        assertNull(PaymentNotificationParser.channelOf("com.other.app"))
        assertNull(PaymentNotificationParser.channelOf(null))
    }

    @Test
    fun `不认识的应用一律忽略`() {
        assertEquals(NotificationParse.Ignore, parse("com.other.app", "某某支付", "已支付¥10.00"))
    }

    // ------------------------------------------------------------ 噪音：必须忽略

    @Test
    fun `普通聊天消息一律忽略`() {
        assertEquals(NotificationParse.Ignore, parse(wechat, friend, "在吗"))
        assertEquals(NotificationParse.Ignore, parse(wechat, friend, "文件收到了吗"))
        assertEquals(NotificationParse.Ignore, parse(wechat, group, "晚上一起吃饭吗"))
    }

    @Test
    fun `聊天里提到金额也绝不能记账`() {
        // 这是真机反馈的核心问题：老版本只要文本里有「N 元」就记一笔支出
        assertEquals(NotificationParse.Ignore, parse(wechat, friend, "我转你 50 元"))
        assertEquals(NotificationParse.Ignore, parse(wechat, group, "今晚吃饭 AA，每人 88 元"))
        assertEquals(NotificationParse.Ignore, parse(wechat, group, "谁借我 100 元"))
        assertEquals(NotificationParse.Ignore, parse(wechat, friend, "这个手机 5000 元，太贵了"))
        // 带 ¥ 也一样：没有交易信号就不算账
        assertEquals(NotificationParse.Ignore, parse(wechat, friend, "记得给我 ¥50"))
    }

    @Test
    fun `聊天里出现交易类字眼但没有金额写法时也忽略`() {
        assertEquals(NotificationParse.Ignore, parse(wechat, friend, "你转账给我了吗"))
        assertEquals(NotificationParse.Ignore, parse(wechat, friend, "付款了没"))
    }

    @Test
    fun `聊天里同时出现交易字眼和元金额时仍然忽略`() {
        // 「转账 100 元」是聊天常见说法，不应该被当成支付
        assertEquals(NotificationParse.Ignore, parse(wechat, friend, "转账 100 元给你了"))
    }

    @Test
    fun `标题是昵称、正文也没有平台措辞时一律忽略——不靠正文里的金额猜`() {
        // 发送方优先的硬门槛：过不了这一关就不看金额了
        assertEquals(NotificationParse.Ignore, parse(wechat, null, "转账 ¥88.00"))
        assertEquals(NotificationParse.Ignore, parse(wechat, friend, "收款 ¥88.00"))
        assertEquals(NotificationParse.Ignore, parse(wechat, group, "到账 50 元"))
    }

    @Test
    fun `忽略非交易类通知`() {
        assertEquals(NotificationParse.Ignore, parse(wechat, "微信", "你的账户余额提醒"))
        assertEquals(NotificationParse.Ignore, parse(alipay, "支付宝", "登录提醒：你的账号在新设备登录"))
        assertEquals(NotificationParse.Ignore, parse(alipay, "支付宝", "验证码 123456，请勿告诉他人"))
        assertEquals(NotificationParse.Ignore, parse(wechat, "微信", "双十一优惠：满300减50"))
    }

    @Test
    fun `标题与内容都为空时忽略`() {
        assertEquals(NotificationParse.Ignore, parse(wechat, null, null))
        assertEquals(NotificationParse.Ignore, parse(wechat, "", ""))
    }

    // ------------------------------------------------------------ 真支付通知

    @Test
    fun `微信付款被识别为支出，并抽出金额与商户`() {
        val payment = parsed(wechat, "微信支付", "微信支付凭证：已支付¥25.50，向「南校区2食堂」付款")
        assertEquals(AccountType.WECHAT, payment!!.accountType)
        assertEquals("25.50 元应换算成 2550 分", 2550L, payment.amountCents)
        assertFalse(payment.isIncome)
        assertEquals("南校区2食堂", payment.merchant)
        assertEquals(ParsedPayment.Confidence.HIGH, payment.confidence)
    }

    @Test
    fun `支付宝消费被识别为支出`() {
        val payment = parsed(alipay, "支付宝", "支付宝支付成功 ￥12.00 在 便利店消费")
        assertEquals(1200L, payment!!.amountCents)
        assertFalse(payment.isIncome)
        assertEquals("便利店", payment.merchant)
    }

    @Test
    fun `收款到账被识别为收入`() {
        val payment = parsed(wechat, "微信支付", "微信支付：收款到账 ¥50.00")
        assertTrue("收款到账应当是收入", payment!!.isIncome)
        assertEquals(5000L, payment.amountCents)
        assertEquals(ParsedPayment.Confidence.HIGH, payment.confidence)
    }

    @Test
    fun `支付宝退款被识别为收入`() {
        val payment = parsed(alipay, "支付宝", "退款成功 ¥19.90 已退回到你的账户")
        assertTrue(payment!!.isIncome)
        assertEquals(1990L, payment.amountCents)
    }

    // ------------------------------------------------------------ 红包 / 转账

    @Test
    fun `红包与转账通知不带金额——记成待确认让用户补，而不是丢掉`() {
        // 真机反馈：「微信的红包、转账并不会有通知金额」。
        // 这是微信本身的行为，App 拿不到数额，所以只能提示用户补。
        val transfer = parse(wechat, "微信", "[转账]待收款")
        assertTrue(transfer is NotificationParse.NeedsReview)
        assertEquals(AccountType.WECHAT, (transfer as NotificationParse.NeedsReview).accountType)
        assertTrue(transfer.reason.contains("手动补"))

        val redPacket = parse(wechat, "微信", "[微信红包]恭喜发财，大吉大利")
        assertTrue(redPacket is NotificationParse.NeedsReview)
        assertTrue((redPacket as NotificationParse.NeedsReview).reason.contains("红包"))
    }

    @Test
    fun `红包封面这类通知不该被当成红包`() {
        assertEquals(
            NotificationParse.Ignore,
            parse(wechat, "微信", "新红包封面已到账，快来看看"),
        )
    }

    // ------------------------------------------------------------ 降级

    @Test
    fun `弱信号加不确定方向时降级为待确认`() {
        // 「转账 ¥88.00」既没说收还是付；标题是可信发送方，所以能解析，但方向不明 → 待确认
        val payment = parsed(wechat, "微信支付", "转账 ¥88.00")
        assertEquals(8800L, payment!!.amountCents)
        assertEquals(ParsedPayment.Confidence.LOW, payment.confidence)
    }

    @Test
    fun `强信号但金额为 0 时交给用户确认，而不是静默丢弃`() {
        assertTrue(parse(wechat, "微信支付", "已支付¥0") is NotificationParse.NeedsReview)
    }

    @Test
    fun `强信号但认不出金额时记成待确认`() {
        val result = parse(wechat, "微信支付", "你有一笔交易，详情请点击查看")
        assertTrue(result is NotificationParse.NeedsReview)
    }

    // ------------------------------------------------------------ 金额换算

    @Test
    fun `强信号的整元金额也能正确换算`() {
        assertEquals(600L, PaymentNotificationParser.extractAmountCents("已支付¥6"))
        assertEquals(10_000L, PaymentNotificationParser.extractAmountCents("支付100元"))
        assertEquals(1250L, PaymentNotificationParser.extractAmountCents("消费12.5元"))
        assertEquals(1L, PaymentNotificationParser.extractAmountCents("¥0.01"))
    }

    @Test
    fun `金额换算不受浮点误差影响`() {
        assertEquals(1234L, PaymentNotificationParser.extractAmountCents("¥12.34"))
        assertEquals(9_999L, PaymentNotificationParser.extractAmountCents("¥99.99"))
    }

    @Test
    fun `不允许弱金额写法时只认带货币符号的`() {
        assertEquals(500L, PaymentNotificationParser.extractAmountCents("¥5.00", allowWeakPatterns = false))
        assertNull(
            "「5 元」在聊天里太常见，弱信号下不能采信",
            PaymentNotificationParser.extractAmountCents("5 元", allowWeakPatterns = false),
        )
    }

    // ------------------------------------------------------------ 信号与方向

    @Test
    fun `发送方白名单判定`() {
        val defaults = PaymentNotificationParser.DEFAULT_SENDERS
        assertTrue(PaymentNotificationParser.isTrustedSender("微信支付", defaults))
        assertTrue("标题里含白名单词即可，允许前后有其它字", PaymentNotificationParser.isTrustedSender("微信支付凭证", defaults))
        assertFalse(
            "「支付宝」是 App 名字不是发送方：把它当可信来源的话，整个支付宝的通知都会被抓",
            PaymentNotificationParser.isTrustedSender("支付宝", defaults),
        )
        assertFalse("联系人昵称不是支付来源", PaymentNotificationParser.isTrustedSender("张三", defaults))
        assertFalse("群名也不是", PaymentNotificationParser.isTrustedSender("宿舍群(6)", defaults))
        assertFalse("没有标题就不可信", PaymentNotificationParser.isTrustedSender(null, defaults))
        assertFalse(PaymentNotificationParser.isTrustedSender("", defaults))
    }

    @Test
    fun `用户可以把没认出来的发送方加进白名单`() {
        // 假设某个微信版本把支付通知的标题写成了「XX收款」
        assertEquals(
            NotificationParse.Ignore,
            parse(wechat, "XX收款", "收款 ¥66.00"),
        )
        // 加进白名单后就能识别了 —— 这正是诊断页那个按钮要做的事
        val custom = PaymentNotificationParser.DEFAULT_SENDERS + "XX收款"
        val payment = (
            PaymentNotificationParser.parse(wechat, "XX收款", "收款 ¥66.00", custom)
                as? NotificationParse.Parsed
            )?.payment
        assertEquals(6600L, payment!!.amountCents)
    }

    @Test
    fun `标题不在白名单但正文有平台措辞时仍然识别——第二道防线`() {
        // 微信现在要求标题可信（或强支付词），所以这条防线用支付宝验证
        val payment = parsed(alipay, "服务提醒", "支付成功 ¥18.00 在 便利店消费")
        assertEquals(1800L, payment!!.amountCents)
        assertFalse(payment.isIncome)
    }

    @Test
    fun `微信退款认得出金额——真机反馈过这条`() {
        // 退款通知常写成「退款到账 19.90元」，标题也不是「微信支付」
        val payment = parsed(wechat, "服务提醒", "退款到账 19.90元")
        assertEquals(1990L, payment!!.amountCents)
        assertTrue("退款是收入", payment.isIncome)
        assertEquals(
            "金额 + 方向 + 支付措辞齐全，且不是聊天渠道 → 直接入账",
            ParsedPayment.Confidence.HIGH,
            payment.confidence,
        )
    }

    @Test
    fun `支付宝支出认得出金额——真机反馈过这条`() {
        // 正文只有「N 元」、没有 ¥ 符号，标题也不在白名单里
        val payment = parsed(alipay, "服务提醒", "支付成功 12.00元")
        assertEquals(1200L, payment!!.amountCents)
        assertFalse(payment.isIncome)
        assertEquals(
            "支付宝没有聊天场景：措辞 + 金额 + 方向齐了就直接入账，不打扰用户",
            ParsedPayment.Confidence.HIGH,
            payment.confidence,
        )
    }

    @Test
    fun `聊天渠道里出现支付措辞和金额，也一律忽略`() {
        // 老规则会记成待确认（"宁可多一条"），但真机被灌了 230 条聊天记录 —— 不能这么权衡。
        // 聊天渠道的判定必须在白名单之前，见 CHAT_CHANNEL_HINTS。
        assertEquals(
            NotificationParse.Ignore,
            PaymentNotificationParser.parse(wechat, friend, "我支付成功了，50 元已经转你了", channelId = "message_channel_new_id"),
        )
    }

    @Test
    fun `可信发送方下允许 N 元的写法`() {
        // 标题是微信支付，金额没带 ¥ 也认
        val payment = parsed(wechat, "微信支付", "已支付 25 元")
        assertEquals(2500L, payment!!.amountCents)
    }

    @Test
    fun `带「已优惠」的支付通知不能被整条丢掉——真机反馈过这条`() {
        // 老规则一见「优惠」就 Ignore，于是这类支付通知完全记不上账
        val payment = parsed(wechat, "微信支付", "已支付 ¥12.00，已优惠 ¥1.00")
        assertEquals(1200L, payment!!.amountCents)
        assertFalse(payment.isIncome)
    }

    @Test
    fun `来源不可信时「优惠」仍然用来挡广告`() {
        assertEquals(
            NotificationParse.Ignore,
            parse(wechat, friend, "这个优惠券给你，满 100 减 20"),
        )
    }

    @Test
    fun `支付宝的登录提醒仍然被忽略——标题可信不代表内容是一笔钱`() {
        assertEquals(
            NotificationParse.Ignore,
            parse(alipay, "支付宝", "登录提醒，你的账号在新设备登录"),
        )
        assertEquals(
            NotificationParse.Ignore,
            parse(wechat, "微信支付", "验证码 123456，请勿告诉他人"),
        )
    }

    @Test
    fun `来源可信时，正文里孤零零一个两位小数也认`() {
        val payment = parsed(wechat, "微信支付", "付款成功 12.00")
        assertEquals(1200L, payment!!.amountCents)
    }

    @Test
    fun `来源不可信时，孤零零的数字不当金额`() {
        // 聊天里说「12.00」不能记账
        assertEquals(
            NotificationParse.Ignore,
            parse(wechat, friend, "12.00"),
        )
    }

    // ------------------------------------------------ 渠道白名单

    @Test
    fun `渠道白名单不再参与判定——聊天和支付共用同一个渠道`() {
        // 微信的聊天和支付都走 message_channel_new_id，渠道分不开它们。
        // 所以判定只看标题和正文；渠道白名单不再影响结果。
        assertEquals(
            NotificationParse.Ignore,
            PaymentNotificationParser.parse(
                wechat, "Ame", "我支付成功了，50 元转你了",
                channelId = "message_channel_new_id",
                channels = listOf("message_channel_new_id"),
            ),
        )
    }

    @Test
    fun `渠道不在白名单、标题也不认识时仍然是忽略`() {
        val result = PaymentNotificationParser.parse(
            packageName = wechat,
            title = "服务通知",
            text = "在吗",
            senders = emptyList(),
            channelId = "channel_id=2",
            channels = listOf("channel_id=9"),
        )
        assertEquals(NotificationParse.Ignore, result)
    }

    @Test
    fun `渠道是精确匹配，不会因为前缀相同而误判`() {
        // 渠道 id 是稳定标识，做包含匹配反而会误伤：channel_id=2 不该匹配 channel_id=20
        assertFalse(
            PaymentNotificationParser.isTrustedChannel("channel_id=20", listOf("channel_id=2")),
        )
        assertTrue(
            PaymentNotificationParser.isTrustedChannel("channel_id=2", listOf("channel_id=2")),
        )
        assertFalse("空渠道不参与判断", PaymentNotificationParser.isTrustedChannel("", listOf("x")))
    }

    @Test
    fun `方向判断：两个关键词都出现时看谁先出现`() {
        assertEquals(false, PaymentNotificationParser.detectDirection("已支付¥10，收款方已确认"))
        assertEquals(true, PaymentNotificationParser.detectDirection("收款到账¥10，来自付款方"))
        assertNull(PaymentNotificationParser.detectDirection("¥10.00"))
    }

    @Test
    fun `渠道名里的「支付」不能把收款通知误判成支出`() {
        assertEquals(true, PaymentNotificationParser.detectDirection("微信支付 收款到账 ¥50.00"))
        assertEquals(true, PaymentNotificationParser.detectDirection("支付宝 退款成功 ¥19.90"))
        assertEquals(false, PaymentNotificationParser.detectDirection("微信支付 已支付 ¥25.50"))
    }

    @Test
    fun `认不出商户时回落到渠道名，不留空`() {
        assertEquals("支付宝", parsed(alipay, "支付宝", "支付宝支付成功 ￥5.00")!!.merchant)
    }

    @Test
    fun `同一份通知重复解析结果稳定（纯函数）`() {
        val a = parsed(wechat, "微信支付", "已支付¥25.50，向「南校区2食堂」付款")
        val b = parsed(wechat, "微信支付", "已支付¥25.50，向「南校区2食堂」付款")
        assertEquals(a, b)
    }

    // ------------------------------------------------------------ 支付宝：内容驱动

    @Test
    fun `支付宝的真实交易提醒直接入账——真机抓到的原文`() {
        // 这是手机上实际抓到的那条，标题「交易提醒」不在白名单里，
        // 以前金额和方向都认出来了，却还是落在待确认，要用户手动确认一遍
        val payment = parsed(alipay, "交易提醒", "你有一笔1.91元的支出，点击领取6个支付宝积分。")
        assertEquals(191L, payment!!.amountCents)
        assertFalse(payment.isIncome)
        assertEquals(ParsedPayment.Confidence.HIGH, payment.confidence)
    }

    @Test
    fun `支付宝的噪音通知一律忽略——没有支付措辞就不是钱`() {
        // 「支付宝」是标题，正文是营销/积分/收益之类，以前只要带数字就会记一笔
        val noises = listOf(
            "你的余额宝昨日收益 0.35 元，点击查看",
            "恭喜获得 6 个支付宝积分，快去使用吧",
            "本期花呗账单已出，共 1523.00 元，请及时还款",
            "运动步数 8000 步，可兑换 20 积分",
            "你有 3 张外卖红包待领取，最高 15 元",
            "支付宝会员日，满 50 元减 10 元",
        )
        noises.forEach { body ->
            assertEquals("这条不该被记账：$body", NotificationParse.Ignore, parse(alipay, "支付宝", body))
        }
    }

    @Test
    fun `支付宝标题下孤零零一个金额但没有任何措辞——忽略`() {
        // 这条最危险：以前 senderTrusted 为真 + 允许裸金额 → 任何数字都成账
        assertEquals(NotificationParse.Ignore, parse(alipay, "支付宝", "18.50"))
        assertEquals(NotificationParse.Ignore, parse(alipay, "支付宝", "今天消费排行第 3 名，共 12 元"))
    }

    @Test
    fun `支付宝支付通知里带「已优惠」不能被丢掉`() {
        // 支付宝现在是"来源不可信"（标题是 App 名），但命中了支付措辞，所以忽略词不该生效
        val payment = parsed(alipay, "支付宝", "支付成功 已优惠 2.00 元，实际支付 18.50 元")
        assertEquals(1850L, payment!!.amountCents)
        assertFalse(payment.isIncome)
    }

    @Test
    fun `可信标题的合并通知不再被当成聊天丢掉`() {
        // 以前 [N条] 一律忽略，把真实支付的合并摘要也丢了（真机反馈）。
        // 现在标题可信就要拆开入账，而不是整条忽略。
        val result = PaymentNotificationParser.parse(
            wechat, "微信支付", "[2条]微信支付：已扣费￥5.00 微信支付：已扣费￥6.00",
            channelId = "message_channel_new_id",
        )
        assertTrue(result is NotificationParse.ParsedMany || result is NotificationParse.Parsed)
    }

    @Test
    fun `支付宝方向不明时仍然降级为待确认`() {
        // 有措辞、有金额、但看不出收还是付 → 让用户确认，这是待确认该管的事
        val payment = parsed(alipay, "交易提醒", "交易成功 12.00元")
        assertEquals(ParsedPayment.Confidence.LOW, payment!!.confidence)
    }

    @Test
    fun `支付渠道的扣费通知，金额与方向齐全就直接入账`() {
        // 真机反馈：扣费通知明明读到了金额，却因为标题不在白名单而被降级成待确认
        val payment = parsed(wechat, "微信支付", "已扣费￥18.50")
        assertEquals(1850L, payment!!.amountCents)
        assertEquals(ParsedPayment.Confidence.HIGH, payment.confidence)
    }

    @Test
    fun `真实的已扣费通知照常识别——真机抓到的原文`() {
        // 标题是「微信支付」，正文是「已扣费￥35.28」。
        // 以前「已扣费」不在措辞表里、标题又被误判成不可信，于是被整条忽略。
        val payment = (
            PaymentNotificationParser.parse(
                wechat, "微信支付", "已扣费￥35.28 微信支付：已扣费￥35.28",
                channelId = "message_channel_new_id",
            ) as? NotificationParse.Parsed
            )?.payment
        assertEquals(3528L, payment?.amountCents)
        assertFalse("扣费是支出", payment!!.isIncome)
        assertEquals(ParsedPayment.Confidence.HIGH, payment.confidence)
    }


    // ------------------------------------------------------------ 合并通知（[N条]）

    @Test
    fun `微信合并的多笔扣费要逐笔拆出来`() {
        // 真机反馈：只记了第一笔，后面带 [3条] 的全被丢了。
        // 微信把多条支付合成一条摘要，每条都重复发送方名。
        val result = PaymentNotificationParser.parse(
            wechat, "微信支付",
            "[3条]微信支付：已扣费￥35.28 微信支付：已扣费￥12.00 微信支付：已扣费￥8.50",
        )
        val many = result as? NotificationParse.ParsedMany
        assertTrue("应当拆成多笔", many != null)
        assertEquals(listOf(3528L, 1200L, 850L), many!!.payments.map { it.amountCents })
        assertTrue("扣费都是支出", many.payments.all { !it.isIncome })
    }

    @Test
    fun `合并通知不重复发送方名时按金额拆`() {
        val result = PaymentNotificationParser.parse(
            wechat, "微信支付", "[2条]已扣费￥10.00 已扣费￥20.00",
        )
        val many = result as? NotificationParse.ParsedMany
        assertTrue(many != null)
        assertEquals(listOf(1000L, 2000L), many!!.payments.map { it.amountCents })
    }

    @Test
    fun `合并通知只有一笔时按单笔处理`() {
        val payment = parsed(wechat, "微信支付", "[1条]微信支付：已扣费￥6.66")
        assertEquals(666L, payment?.amountCents)
    }

    @Test
    fun `聊天的合并通知仍然忽略`() {
        // 标题是联系人昵称、没有强支付词 → 是聊天合并，不是钱
        assertEquals(
            NotificationParse.Ignore,
            PaymentNotificationParser.parse(wechat, friend, "[3条]张三: 美味 张三: 醋 张三: 好吃"),
        )
    }

    @Test
    fun `单条通知升级为合并通知时第一笔指纹一致不重复，同分钟两笔同金额指纹不同不漏记`() {
        val t = 1_790_000_000_000L
        val single = (PaymentNotificationParser.parse(wechat, "微信支付", "已扣费￥10.00")
            as NotificationParse.Parsed).payment
        val merged = (PaymentNotificationParser.parse(
            wechat, "微信支付",
            "[2条]微信支付：已扣费￥10.00 微信支付：已扣费￥20.00",
        ) as NotificationParse.ParsedMany).payments

        val singleId = PaymentNotificationService.paymentFingerprint(wechat, single, t, 0)
        val mergedFirstId = PaymentNotificationService.paymentFingerprint(wechat, merged[0], t + 10_000L, 0)
        val mergedSecondId = PaymentNotificationService.paymentFingerprint(wechat, merged[1], t + 10_000L, 0)

        assertEquals("单条升级为合并通知时，第一笔必须算出相同的 orderId 才能去重", singleId, mergedFirstId)
        assertTrue("第二笔必须有不同 orderId", singleId != mergedSecondId)

        val duplicateFirst = PaymentNotificationService.paymentFingerprint(wechat, single, t + 10_000L, 0)
        val duplicateSecond = PaymentNotificationService.paymentFingerprint(wechat, single, t + 10_000L, 1)
        assertTrue("同分钟连续两笔同金额（occurrenceIndex 0 vs 1）不能互相吞掉", duplicateFirst != duplicateSecond)
    }

    @Test
    fun `微信开通自动续费等非交易服务通知直接忽略，不生成待确认；但真正自动续费扣款仍正常记账`() {
        assertEquals(
            NotificationParse.Ignore,
            parse(wechat, "微信支付", "你已开通一项自动续费服务"),
        )
        assertEquals(
            NotificationParse.Ignore,
            parse(wechat, "微信支付", "已开通免密支付"),
        )
        val billed = parsed(wechat, "微信支付", "自动续费扣款成功 ¥15.00")
        assertEquals(1500L, billed?.amountCents)
        assertFalse(billed!!.isIncome)
    }

    @Test
    fun `合并通知的EXTRA_TEXT与EXTRA_BIG_TEXT和tickerText镜像重复时只拆出一笔，绝不重复入账`() {
        val body = PaymentNotificationService.extractNotificationBody(
            title = "微信支付",
            text = "[2条]微信支付：已支付¥49.90",
            bigText = "微信支付：已支付¥49.90",
            subText = null,
            infoText = null,
            summaryText = null,
            textLines = emptyList(),
            tickerText = "微信支付：已支付¥49.90",
        )
        val result = PaymentNotificationParser.parse(wechat, "微信支付", body)
        assertTrue("镜像重复的合并通知只能解析为单笔 Parsed，实得：$result (body=$body)", result is NotificationParse.Parsed)
        assertEquals(4990L, (result as NotificationParse.Parsed).payment.amountCents)
    }

    @Test
    fun `合并通知展开bigText包含开通续费和49_90扣款两行时只拆出49_90一笔`() {
        val body = PaymentNotificationService.extractNotificationBody(
            title = "微信支付",
            text = "[2条]微信支付：已支付¥49.90",
            bigText = "微信支付：你已开通一项自动续费服务\n微信支付：已支付¥49.90",
            subText = null,
            infoText = null,
            summaryText = null,
            textLines = emptyList(),
            tickerText = "微信支付：已支付¥49.90",
        )
        val result = PaymentNotificationParser.parse(wechat, "微信支付", body)
        assertTrue("只能提取出 49.90 一笔，实得：$result (body=$body)", result is NotificationParse.Parsed)
        assertEquals(4990L, (result as NotificationParse.Parsed).payment.amountCents)
    }

    @Test
    fun `真正包含两笔不同金额的InboxStyle合并通知仍完整拆出两笔`() {
        val body = PaymentNotificationService.extractNotificationBody(
            title = "微信支付",
            text = "[2条]微信支付：已扣费￥6.00",
            bigText = null,
            subText = null,
            infoText = null,
            summaryText = null,
            textLines = listOf("微信支付：已扣费￥5.00", "微信支付：已扣费￥6.00"),
            tickerText = "微信支付：已扣费￥6.00",
        )
        val result = PaymentNotificationParser.parse(wechat, "微信支付", body) as? NotificationParse.ParsedMany
        assertTrue("两笔真实交易应拆为 ParsedMany", result != null)
        assertEquals(listOf(500L, 600L), result!!.payments.map { it.amountCents })
    }

    @Test
    fun `支付宝收转账、发转账与收红包通知正确识别方向与商户，微信普通聊天提到向你转账仍忽略`() {
        val incomingTransfer = parsed(alipay, "支付宝", "张三向你转账10.00元，已存入余额")
        assertTrue("收到转账必须是收入", incomingTransfer!!.isIncome)
        assertEquals(1000L, incomingTransfer.amountCents)
        assertEquals("张三", incomingTransfer.merchant)

        val outgoingTransfer = parsed(alipay, "支付宝", "转账成功，你向李四转账20.00元")
        assertFalse("向他人转账必须是支出", outgoingTransfer!!.isIncome)
        assertEquals(2000L, outgoingTransfer.amountCents)
        assertEquals("李四", outgoingTransfer.merchant)

        val incomingRedPacket = parsed(alipay, "支付宝", "你领取了王五的红包8.88元，已存入余额")
        assertTrue("收到红包必须是收入", incomingRedPacket!!.isIncome)
        assertEquals(888L, incomingRedPacket.amountCents)
        assertEquals("王五", incomingRedPacket.merchant)

        assertEquals(
            "微信聊天里说向你转账绝不能误记账",
            NotificationParse.Ignore,
            parse(wechat, friend, "我刚向你转账10.00元"),
        )
    }

    @Test
    fun `无障碍开启时仅对实时已识别支付通知短延迟礼让，未开启或历史补拉或待确认不延迟`() {
        val now = 1_790_000_000_000L
        assertTrue(
            "无障碍已连接且实时通知到达应延迟礼让",
            PaymentNotificationService.shouldDeferForAccessibility(
                accessibilityConnected = true,
                accessibilityCaptureEnabled = true,
                postTimeMillis = now - 500L,
                nowMillis = now,
                isNeedsReview = false,
            ),
        )
        assertFalse(
            "无障碍未连接时不礼让",
            PaymentNotificationService.shouldDeferForAccessibility(
                accessibilityConnected = false,
                accessibilityCaptureEnabled = true,
                postTimeMillis = now - 500L,
                nowMillis = now,
                isNeedsReview = false,
            ),
        )
        assertFalse(
            "应用内无障碍读取开关关闭时不礼让",
            PaymentNotificationService.shouldDeferForAccessibility(
                accessibilityConnected = true,
                accessibilityCaptureEnabled = false,
                postTimeMillis = now - 500L,
                nowMillis = now,
                isNeedsReview = false,
            ),
        )
        assertFalse(
            "服务重连时补拉的历史旧通知不延迟",
            PaymentNotificationService.shouldDeferForAccessibility(
                accessibilityConnected = true,
                accessibilityCaptureEnabled = true,
                postTimeMillis = now - 60_000L,
                nowMillis = now,
                isNeedsReview = false,
            ),
        )
        assertFalse(
            "0元待确认通知不延迟",
            PaymentNotificationService.shouldDeferForAccessibility(
                accessibilityConnected = true,
                accessibilityCaptureEnabled = true,
                postTimeMillis = now - 500L,
                nowMillis = now,
                isNeedsReview = true,
            ),
        )
    }

}
