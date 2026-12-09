package com.morchid.ecardledger.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 自动分类。
 *
 * 真机反馈驱动出来的两条：**「商户」这种泛称归购物**（再细分衣物/日用品…）、
 * **「广铁/中铁」归交通**。分类错不会报错，只会让人看着别扭，所以用测试钉住。
 */
class AutoCategoryTest {

    private fun guess(merchant: String, kind: String = "", payName: String = "") =
        AutoCategory.guess(merchant, kind, payName, "")

    @Test
    fun `含商户字样的归到购物`() {
        assertEquals("购物", guess("商户消费"))
        assertEquals("购物", guess("某某商户"))
        assertEquals("购物/日用品", guess("超市"))
        assertEquals("购物/日用品", guess("便利店"))
    }

    @Test
    fun `购物会按商品名细分`() {
        assertEquals("购物/衣物", guess("优衣库"))
        assertEquals("购物/衣物", guess("服饰旗舰店"))
        assertEquals("购物/数码", guess("京东数码"))
        assertEquals("购物/美妆", guess("护肤专卖店"))
    }

    @Test
    fun `铁路相关的归到交通的火车`() {
        assertEquals("交通/火车", guess("广铁集团"))
        assertEquals("交通/火车", guess("中铁网络"))
        assertEquals("交通/火车", guess("12306"))
        assertEquals("交通/火车", guess("高铁票"))
    }

    @Test
    fun `其他交通也能细分`() {
        assertEquals("交通/公交地铁", guess("长沙地铁"))
        assertEquals("交通/公交地铁", guess("校车"))
        assertEquals("交通/打车", guess("滴滴出行"))
        assertEquals("交通/单车", guess("哈啰出行"))
    }

    @Test
    fun `食堂还是餐饮`() {
        assertEquals("餐饮/食堂", guess("南校区2食堂"))
        assertEquals("餐饮/食堂", guess("白案组"))
        assertTrue(guess("奶茶店").startsWith("餐饮"))
    }

    @Test
    fun `充值的判定优先于其他规则`() {
        // 「微信支付转账」里含"转账"，但它本质是充值，不能被后面的规则抢走
        assertEquals("充值", guess("微信支付转账", payName = "零钱"))
        assertEquals("充值", AutoCategory.guess("某商户", "充值", "", ""))
    }

    @Test
    fun `认不出来就是其他`() {
        assertEquals("其他", guess("某笔说不清的支出"))
    }

    @Test
    fun `一级二级的拆解与默认列表`() {
        assertEquals("购物", AutoCategory.topLevel("购物/衣物"))
        assertEquals("衣物", AutoCategory.subLevel("购物/衣物"))
        assertEquals("餐饮", AutoCategory.topLevel("餐饮"))
        assertEquals("", AutoCategory.subLevel("餐饮"))
        assertEquals(
            listOf("衣物", "日用品", "数码", "美妆", "寝室家居", "网购百货", "其他购物"),
            AutoCategory.subsOf("购物"),
        )
        assertTrue(AutoCategory.DEFAULT_CATEGORIES.contains("购物"))
        assertTrue(AutoCategory.DEFAULT_CATEGORIES.contains("生活"))
        assertTrue(AutoCategory.DEFAULT_CATEGORIES.contains("人情"))
        assertTrue(AutoCategory.DEFAULT_CATEGORIES.contains("收入"))
    }

    @Test
    fun `细化分类关键词能准确命中各二级子类`() {
        assertEquals("餐饮/外卖", guess("美团外卖"))
        assertEquals("餐饮/饮品", guess("瑞幸咖啡"))
        assertEquals("餐饮/零食水果", guess("百果园水果"))
        assertEquals("餐饮/烘焙夜宵", guess("麦当劳"))
        assertEquals("餐饮/正餐聚餐", guess("海底捞火锅"))
        assertEquals("生活/话费网费", guess("中国联通宽带"))
        assertEquals("生活/水电宿费", guess("宿舍电费"))
        assertEquals("生活/快递寄件", guess("顺丰速运"))
        assertEquals("生活/洗衣理发", guess("校内理发店"))
        assertEquals("交通/机票", guess("南方航空机票"))
        assertEquals("学习/打印", guess("南区打印店"))
        assertEquals("学习/文具耗材", guess("晨光文具"))
        assertEquals("学习/考试报名", guess("四六级报名费"))
        assertEquals("娱乐/游戏", guess("Steam游戏"))
        assertEquals("娱乐/电影演出", guess("猫眼电影"))
        assertEquals("娱乐/影音会员", guess("网易云音乐会员"))
        assertEquals("医疗/买药", guess("益丰大药房"))
        assertEquals("医疗/门诊挂号", guess("湘雅医院门诊"))
        assertEquals("人情/发红包", guess("微信红包"))
        assertEquals("收入/奖助学金", guess("国家奖学金"))
        assertEquals("收入/工资兼职", guess("家教兼职"))
    }

    @Test
    fun `自定义分类与内置分类树合并时保留其他在末尾并去重`() {
        val merged = AutoCategory.mergedTree(listOf("宠物", "宠物/猫粮", "娱乐/桌游", "购物/衣物"))
        assertEquals("其他", merged.keys.last())
        assertTrue("宠物" in merged)
        assertEquals(listOf("猫粮"), merged["宠物"])
        assertTrue("桌游" in merged["娱乐"].orEmpty())
        assertEquals(1, merged["购物"].orEmpty().count { it == "衣物" })
    }
}
