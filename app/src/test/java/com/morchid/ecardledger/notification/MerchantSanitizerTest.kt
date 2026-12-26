package com.morchid.ecardledger.notification

import com.morchid.ecardledger.accessibility.PaymentPageKind
import com.morchid.ecardledger.accessibility.PaymentScreenParser
import com.morchid.ecardledger.accessibility.ScreenParseResult
import com.morchid.ecardledger.data.AccountType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 免密 / 自动扣款 / 代扣商户名清洗与端到端解析测试。
 */
class MerchantSanitizerTest {

    private val wechat = "com.tencent.mm"
    private val alipay = "com.eg.android.AlipayGphone"

    private fun parsed(pkg: String, title: String?, text: String?): ParsedPayment? =
        (PaymentNotificationParser.parse(pkg, title, text) as? NotificationParse.Parsed)?.payment

    // ------------------------------------------------------------ 1. sanitizeMerchantName 真机样本

    @Test
    fun `真机免密与自动扣款整句样本精准抽取真实商户名`() {
        val cases = listOf(
            "智云食品有限责任公司有一笔4.58元的免密/自动扣款" to "智云食品有限责任公司",
            "智云食品有限责任公司有一笔4.58元的免密/自..." to "智云食品有限责任公司",
            "智云食品有限责任公司有一笔4.58元的免密/自…" to "智云食品有限责任公司",
            "您在美团外卖有一笔18.50元的免密支付已扣款" to "美团外卖",
            "你在饿了么有一笔16.8元的自动扣款" to "饿了么",
            "中国移动自动扣费¥39.00" to "中国移动",
            "支付宝免密支付向滴滴出行付款12.30元" to "滴滴出行",
            "微信支付免密/自动扣款向「滴滴出行」扣款12.30元" to "滴滴出行",
            "京东白条有一笔 29.78 元的自动扣款" to "京东白条",
            "腾讯视频委托代扣¥25.00" to "腾讯视频",
            "中国电信代扣¥49.90" to "中国电信",
            "在「瑞幸咖啡(五一广场店)」有一笔¥18.50免密支付" to "瑞幸咖啡(五一广场店)",
            "微信支付 智云食品有限责任公司有一笔4.58元的免密/自动扣款" to "智云食品有限责任公司",
            "Apple Store 免密/自动扣款 ¥6.00" to "Apple Store",
        )
        cases.forEach { (raw, expected) ->
            assertEquals("输入：$raw", expected, PaymentNotificationParser.sanitizeMerchantName(raw))
        }
    }

    @Test
    fun `剥离商户前缀、首尾引号与截断省略号，且清空边界安全回退不返回空串`() {
        assertEquals("美团外卖", PaymentNotificationParser.sanitizeMerchantName("商户：美团外卖"))
        assertEquals("瑞幸咖啡(五一广场店)", PaymentNotificationParser.sanitizeMerchantName("收款方: 瑞幸咖啡(五一广场店)"))
        assertEquals("南校区2食堂", PaymentNotificationParser.sanitizeMerchantName("付款给「南校区2食堂」"))
        assertEquals(
            "智云食品有限责任公司",
            PaymentNotificationParser.sanitizeMerchantName("商户：智云食品有限责任公司有一笔4.58元的免密/自..."),
        )
        assertEquals("智云食品有限责任公司", PaymentNotificationParser.sanitizeMerchantName("「智云食品有限责任公司」..."))
        assertEquals("智云食品有限责任公司", PaymentNotificationParser.sanitizeMerchantName("智云食品有限责任公司…"))
        assertEquals("美团外卖", PaymentNotificationParser.sanitizeMerchantName("  “美团外卖”  "))
        assertEquals("智云食品有限责任公司", PaymentNotificationParser.sanitizeMerchantName("「智云食品有限责任公司"))

        // 剥离后若为空，必须安全回退为非空原文
        listOf("...", "……", "「」", "商户：").forEach { edge ->
            val sanitized = PaymentNotificationParser.sanitizeMerchantName(edge)
            assertTrue("边界输入 '$edge' 清洗后不应为空", sanitized.isNotEmpty())
        }
    }

    @Test
    fun `正常校园、零售、品牌与特殊标点商户名保持原样不被误伤`() {
        val normalMerchants = listOf(
            "南校区2食堂2楼白案组",
            "京东",
            "美团外卖",
            "瑞幸咖啡(五一广场店)",
            "中国联通",
            "微信支付",
            "支付宝",
            "微信红包-张三",
            "支付宝红包-王五",
            "自动售货机",
            "向日葵支付服务",
            "McDonald's",
            "A.O.史密斯",
            "Apple Inc.",
        )
        normalMerchants.forEach { name ->
            assertEquals("正常商户名应保持原样：$name", name, PaymentNotificationParser.sanitizeMerchantName(name))
        }
    }

    // ------------------------------------------------------------ 2. 通知解析器端到端

    @Test
    fun `微信与支付宝免密自动扣款通知端到端解析出干净商户、准确金额与支出方向`() {
        val wxFull = parsed(wechat, "微信支付", "智云食品有限责任公司有一笔4.58元的免密/自动扣款")
        assertNotNull(wxFull)
        assertEquals(AccountType.WECHAT, wxFull!!.accountType)
        assertEquals(458L, wxFull.amountCents)
        assertFalse(wxFull.isIncome)
        assertEquals("智云食品有限责任公司", wxFull.merchant)
        assertEquals(ParsedPayment.Confidence.HIGH, wxFull.confidence)

        val wxTruncated = parsed(wechat, "微信支付", "智云食品有限责任公司有一笔4.58元的免密/自...")
        assertNotNull(wxTruncated)
        assertEquals(458L, wxTruncated!!.amountCents)
        assertFalse(wxTruncated.isIncome)
        assertEquals("智云食品有限责任公司", wxTruncated.merchant)
        assertEquals(ParsedPayment.Confidence.HIGH, wxTruncated.confidence)

        val aliTruncated = parsed(alipay, "支付宝", "智云食品有限责任公司有一笔4.58元的免密/自...")
        assertNotNull(aliTruncated)
        assertEquals(AccountType.ALIPAY, aliTruncated!!.accountType)
        assertEquals(458L, aliTruncated.amountCents)
        assertFalse(aliTruncated.isIncome)
        assertEquals("智云食品有限责任公司", aliTruncated.merchant)
        assertEquals(ParsedPayment.Confidence.HIGH, aliTruncated.confidence)

        val aliMeituan = parsed(alipay, "支付宝", "您在美团外卖有一笔18.50元的免密支付已扣款")
        assertNotNull(aliMeituan)
        assertEquals(1850L, aliMeituan!!.amountCents)
        assertFalse(aliMeituan.isIncome)
        assertEquals("美团外卖", aliMeituan.merchant)
        assertEquals(ParsedPayment.Confidence.HIGH, aliMeituan.confidence)

        val wxCmcc = parsed(wechat, "微信支付", "中国移动自动扣费¥39.00")
        assertNotNull(wxCmcc)
        assertEquals(3900L, wxCmcc!!.amountCents)
        assertFalse(wxCmcc.isIncome)
        assertEquals("中国移动", wxCmcc.merchant)

        val aliDidi = parsed(alipay, "支付宝", "支付宝免密支付向滴滴出行付款12.30元")
        assertNotNull(aliDidi)
        assertEquals(1230L, aliDidi!!.amountCents)
        assertFalse(aliDidi.isIncome)
        assertEquals("滴滴出行", aliDidi.merchant)
        assertEquals(ParsedPayment.Confidence.HIGH, aliDidi.confidence)

        val aliBaitiao = parsed(alipay, "支付宝", "京东白条有一笔 29.78 元的自动扣款")
        assertNotNull(aliBaitiao)
        assertEquals(2978L, aliBaitiao!!.amountCents)
        assertFalse(aliBaitiao.isIncome)
        assertEquals("京东白条", aliBaitiao.merchant)
        assertEquals(ParsedPayment.Confidence.HIGH, aliBaitiao.confidence)
    }

    @Test
    fun `微信合并免密通知拆解多笔后每笔商户名均清洗干净`() {
        val result = PaymentNotificationParser.parse(
            wechat,
            "微信支付",
            "[2条]微信支付：智云食品有限责任公司有一笔4.58元的免密/自动扣款 微信支付：中国移动自动扣费¥39.00",
        )
        val many = result as? NotificationParse.ParsedMany
        assertNotNull("合并免密通知应拆为多笔：$result", many)
        assertEquals(listOf(458L, 3900L), many!!.payments.map { it.amountCents })
        assertEquals(listOf("智云食品有限责任公司", "中国移动"), many.payments.map { it.merchant })
        assertTrue(many.payments.all { !it.isIncome })
    }

    @Test
    fun `不削弱聊天过滤与非交易开通提醒拦截，且不把人称代词当商户`() {
        // 微信聊天里贴免密文案依然必须忽略
        assertEquals(
            NotificationParse.Ignore,
            PaymentNotificationParser.parse(wechat, "张三", "智云食品有限责任公司有一笔4.58元的免密/自动扣款"),
        )
        // 无金额的开通免密/自动扣款服务通知仍忽略，不生成待确认
        assertEquals(
            NotificationParse.Ignore,
            PaymentNotificationParser.parse(wechat, "微信支付", "你已开通免密支付"),
        )
        assertEquals(
            NotificationParse.Ignore,
            PaymentNotificationParser.parse(alipay, "支付宝", "你已开通自动扣款"),
        )
        // 含「你有一笔…」但无真实商户名时回落到渠道名，绝不抽出「你」
        val generic = parsed(alipay, "交易提醒", "你有一笔1.91元的支出，点击领取6个支付宝积分。")
        assertNotNull(generic)
        assertEquals(191L, generic!!.amountCents)
        assertEquals("支付宝", generic.merchant)
    }

    // ------------------------------------------------------------ 3. 无障碍屏幕解析器端到端

    @Test
    fun `无障碍支付成功页与账单详情页含免密扣款整句时清洗出干净商户名`() {
        val wxSuccess = PaymentScreenParser.parse(
            packageName = wechat,
            windowClassName = null,
            rawTexts = listOf(
                "支付成功",
                "智云食品有限责任公司有一笔4.58元的免密/自动扣款",
                "付款方式",
                "零钱",
                "完成",
            ),
        ) as? ScreenParseResult.Confirmed
        assertNotNull(wxSuccess)
        assertEquals(PaymentPageKind.PAY_SUCCESS, wxSuccess!!.pageKind)
        assertEquals(458L, wxSuccess.amountCents)
        assertFalse(wxSuccess.isIncome)
        assertEquals("智云食品有限责任公司", wxSuccess.merchant)
        assertEquals("零钱", wxSuccess.paymentMethod)

        val aliBill = PaymentScreenParser.parse(
            packageName = alipay,
            windowClassName = null,
            rawTexts = listOf(
                "账单详情",
                "收款方",
                "智云食品有限责任公司有一笔4.58元的免密/自...",
                "-",
                "4.58",
                "当前状态",
                "交易成功",
                "付款方式",
                "花呗",
                "创建时间",
                "2026-10-02 14:25:30",
                "订单号",
                "202610022200148899112233",
            ),
        ) as? ScreenParseResult.Confirmed
        assertNotNull(aliBill)
        assertEquals(PaymentPageKind.BILL_DETAIL, aliBill!!.pageKind)
        assertEquals(458L, aliBill.amountCents)
        assertFalse(aliBill.isIncome)
        assertEquals("智云食品有限责任公司", aliBill.merchant)
        assertEquals("花呗", aliBill.paymentMethod)

        val aliDidi = PaymentScreenParser.parse(
            packageName = alipay,
            windowClassName = null,
            rawTexts = listOf(
                "付款成功",
                "支付宝免密支付向滴滴出行付款12.30元",
                "付款方式",
                "余额宝",
                "完成",
            ),
        ) as? ScreenParseResult.Confirmed
        assertNotNull(aliDidi)
        assertEquals(1230L, aliDidi!!.amountCents)
        assertEquals("滴滴出行", aliDidi.merchant)
        assertEquals("余额宝", aliDidi.paymentMethod)

        val checkoutDraft = PaymentScreenParser.parse(
            packageName = alipay,
            windowClassName = null,
            rawTexts = listOf(
                "中国移动自动扣费¥39.00",
                "付款方式",
                "花呗",
                "免密支付",
            ),
        ) as? ScreenParseResult.Draft
        assertNotNull(checkoutDraft)
        assertEquals(3900L, checkoutDraft!!.amountCents)
        assertEquals("中国移动", checkoutDraft.merchant)
        assertEquals("花呗", checkoutDraft.paymentMethod)
    }

    @Test
    fun `无障碍页面出现免密状态提示或微信支付服务说明时不误抽系统文案为商户`() {
        val withHint = PaymentScreenParser.parse(
            packageName = wechat,
            windowClassName = null,
            rawTexts = listOf(
                "支付成功",
                "瑞幸咖啡(五一广场店)",
                "¥",
                "18.50",
                "已开启免密支付",
                "微信支付 服务由财付通提供",
                "完成",
            ),
        ) as? ScreenParseResult.Confirmed
        assertNotNull(withHint)
        assertEquals(1850L, withHint!!.amountCents)
        assertEquals("瑞幸咖啡(五一广场店)", withHint.merchant)
    }

    // ------------------------------------------------------------ 4. 常规商户防回归

    @Test
    fun `常规校园食堂、零售、转账与红包在通知与无障碍解析中均无回归`() {
        val campusNotif = parsed(wechat, "微信支付", "微信支付凭证：已支付¥13.50，向「南校区2食堂2楼白案组」付款")
        assertEquals("南校区2食堂2楼白案组", campusNotif!!.merchant)
        assertEquals(1350L, campusNotif.amountCents)
        assertFalse(campusNotif.isIncome)

        val transferIn = parsed(alipay, "支付宝", "张三向你转账10.00元，已存入余额")
        assertEquals("张三", transferIn!!.merchant)
        assertTrue(transferIn.isIncome)

        val redPacketNotif = parsed(alipay, "支付宝", "你领取了王五的红包8.88元，已存入余额")
        assertEquals("王五", redPacketNotif!!.merchant)
        assertTrue(redPacketNotif.isIncome)

        val redPacketScreen = PaymentScreenParser.parse(
            packageName = wechat,
            windowClassName = null,
            rawTexts = listOf("张三的红包", "恭喜发财", "6.66", "元", "已存入零钱，可直接消费"),
        ) as? ScreenParseResult.Confirmed
        assertNotNull(redPacketScreen)
        assertEquals("微信红包-张三", redPacketScreen!!.merchant)
        assertEquals(666L, redPacketScreen.amountCents)
        assertTrue(redPacketScreen.isIncome)

        val transferScreen = PaymentScreenParser.parse(
            packageName = wechat,
            windowClassName = "com.tencent.mm.plugin.remittance.ui.RemittanceResultNewUI",
            rawTexts = listOf("待对方收款", "转账给张三", "¥50.00", "转账时间", "2026-11-29 17:00:00", "完成"),
        ) as? ScreenParseResult.Confirmed
        assertNotNull(transferScreen)
        assertEquals("张三", transferScreen!!.merchant)
        assertFalse(transferScreen.isIncome)

        // 聊天页面即便出现免密文案也必须忽略
        assertEquals(
            ScreenParseResult.Ignore,
            PaymentScreenParser.parse(
                packageName = wechat,
                windowClassName = null,
                rawTexts = listOf("张三", "智云食品有限责任公司有一笔4.58元的免密/自动扣款", "按住说话", "表情", "更多功能按钮"),
            ),
        )
    }
}
