package com.morchid.ecardledger.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.morchid.ecardledger.ui.StatsMode
import com.morchid.ecardledger.ui.aggregateExpenseByTag
import com.morchid.ecardledger.ui.buildBalanceTrendSeries
import com.morchid.ecardledger.ui.filterLedgerEntries
import com.morchid.ecardledger.ui.formatCompactYuan
import com.morchid.ecardledger.ui.niceAxisMax
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StatsAndTagFeaturesTest {

    private fun repo(): LedgerRepository =
        LedgerRepository(ApplicationProvider.getApplicationContext<Context>())

    private fun mkEntry(
        id: String,
        y: Int,
        m: Int,
        d: Int,
        cents: Long,
        accountId: String = AccountIds.WECHAT,
        income: Boolean = false,
        balanceCents: Long = 0L,
        transfer: Boolean = false,
        tags: List<String> = emptyList(),
        category: String = "餐饮/食堂",
    ): LedgerEntry {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai")).apply {
            set(y, m - 1, d, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return LedgerEntry(
            orderId = id,
            timeText = "%04d-%02d-%02d 12:00:00".format(y, m, d),
            epochMillis = cal.timeInMillis,
            amountCents = cents,
            isIncome = income,
            kind = if (income) "收入" else "支出",
            merchant = id,
            payName = "",
            balanceCents = balanceCents,
            toAccount = "",
            category = category,
            note = "",
            manual = true,
            accountId = accountId,
            source = EntrySource.MANUAL,
            isTransfer = transfer,
            tags = tags,
        )
    }

    // ------------------------------------------------------------ 1. 图表刻度与数值格式化

    @Test
    fun `图表坐标轴上限取整与紧凑金额格式化准确可读`() {
        assertEquals(20f, niceAxisMax(17.5f), 0.01f)
        assertEquals(150f, niceAxisMax(135f), 0.01f)
        assertEquals(1500f, niceAxisMax(1240f), 0.01f)
        assertEquals(10f, niceAxisMax(0f), 0.01f)

        assertEquals("0", formatCompactYuan(0f))
        assertEquals("0.01", formatCompactYuan(0.01f))
        assertEquals("3.5", formatCompactYuan(3.5f))
        assertEquals("17.5", formatCompactYuan(17.5f))
        assertEquals("246", formatCompactYuan(245.8f))
        assertEquals("1.2k", formatCompactYuan(1200f))
        assertEquals("2k", formatCompactYuan(2000f))
        assertEquals("1.5w", formatCompactYuan(15000f))
        assertEquals("${com.morchid.ecardledger.ui.AK_MINUS}45.5", formatCompactYuan(-45.5f))
    }

    // ------------------------------------------------------------ 2. 余额趋势：校园卡实测 vs 总资产与单账户反推

    @Test
    fun `余额趋势按总资产反推准确扣除内部转账并计算期初期末净变化`() {
        val wechat = Account(AccountIds.WECHAT, "微信", AccountType.WECHAT, balanceCents = 10_000, balanceManual = true)
        val campus = Account("campus:csu", "校园卡", AccountType.CAMPUS_CARD, balanceCents = 5_000, balanceManual = false)
        val accounts = listOf(wechat, campus)
        val balances = mapOf(AccountIds.WECHAT to 10_000L, "campus:csu" to 5_000L) // 当前总资产 150 元

        // 10 月流水：
        // - 10-05 微信消费 20 元
        // - 10-07 微信向校园卡充值 50 元（内部转账一出一入）
        // - 10-10 微信消费 10 元
        // 推算：总资产 10 月净支出 30 元，期初应为 180 元 -> 10-05 160 元 -> 10-07 160 元 -> 10-10 150 元
        val entries = listOf(
            mkEntry("e1", 2026, 10, 5, 2_000, AccountIds.WECHAT, income = false),
            mkEntry("t1", 2026, 10, 7, 5_000, AccountIds.WECHAT, income = false, transfer = true),
            mkEntry("t2", 2026, 10, 7, 5_000, "campus:csu", income = true, transfer = true, balanceCents = 5_000),
            mkEntry("e2", 2026, 10, 10, 1_000, AccountIds.WECHAT, income = false),
        )

        val totalSeries = buildBalanceTrendSeries(
            allEntries = entries,
            accounts = accounts,
            accountBalances = balances,
            selectedAccountId = null,
            mode = StatsMode.MONTHLY,
            selectedPeriodKey = "2026-10",
        )
        assertEquals(4, totalSeries.points.size)
        assertEquals("期初", totalSeries.points[0].label)
        assertEquals(18_000L, totalSeries.startCents)
        assertEquals(15_000L, totalSeries.endCents)
        assertEquals(-3_000L, totalSeries.deltaCents)
        // 10-07 内部转账在总资产视角下余额保持 160 元不虚跳
        assertEquals(160f, totalSeries.points[2].value, 0.01f)

        // 切到「微信」单账户视角：10-07 转出 50 元真实反映在微信余额里（期初 180 -> 160 -> 110 -> 100）
        val wechatSeries = buildBalanceTrendSeries(
            allEntries = entries,
            accounts = accounts,
            accountBalances = balances,
            selectedAccountId = AccountIds.WECHAT,
            mode = StatsMode.MONTHLY,
            selectedPeriodKey = "2026-10",
        )
        assertEquals(18_000L, wechatSeries.startCents)
        assertEquals(10_000L, wechatSeries.endCents)
        assertEquals(-8_000L, wechatSeries.deltaCents)
    }

    @Test
    fun `余额趋势在校园卡模式优先使用实测卡内余额并保留充值节点`() {
        val campus = Account("campus:csu", "校园卡", AccountType.CAMPUS_CARD, balanceCents = 20_000, balanceManual = false)
        val entries = listOf(
            mkEntry("c1", 2026, 10, 1, 1_500, "campus:csu", income = false, balanceCents = 8_500),
            mkEntry("c2", 2026, 10, 3, 20_000, "campus:csu", income = true, transfer = true, balanceCents = 28_500),
            mkEntry("c3", 2026, 10, 5, 8_500, "campus:csu", income = false, balanceCents = 20_000),
        )
        val series = buildBalanceTrendSeries(
            allEntries = entries,
            accounts = listOf(campus),
            accountBalances = mapOf("campus:csu" to 20_000L),
            selectedAccountId = "campus:csu",
            mode = StatsMode.MONTHLY,
            selectedPeriodKey = "2026-10",
        )
        assertEquals(3, series.points.size)
        assertEquals("10-01", series.points[0].label)
        assertEquals(8_500L, series.startCents)
        assertEquals(20_000L, series.endCents)
        assertEquals(28_500L, series.maxCents)
    }

    // ------------------------------------------------------------ 3. 自定义分类、多标签落库、筛选与统计

    @Test
    fun `标签编解码规范化去井号去重并截断超长标签`() {
        assertEquals("报销", EntryTags.normalize(" #报销 "))
        assertEquals("宿舍AA", EntryTags.normalize("＃宿舍,AA\n"))
        assertEquals("报销,AA", EntryTags.encode(listOf("#报销", "AA", "报销", "")))
        assertEquals(listOf("报销", "AA"), EntryTags.parse("报销,AA,报销"))
    }

    @Test
    fun `自定义分类与标签支持增删持久化，且账目多标签支持读写、筛选与统计汇总`() {
        val repository = repo()
        repository.enableChannelAccount(AccountType.WECHAT)

        // 自定义分类 CRUD（内置分类与重复项被拦截）
        assertTrue(repository.addCustomCategory("宠物"))
        assertTrue(repository.addCustomCategory("娱乐", "桌游"))
        assertFalse("重复添加应返回 false", repository.addCustomCategory("娱乐", "桌游"))
        assertFalse("已存在的内置子类不应重复入库", repository.addCustomCategory("购物", "衣物"))
        assertEquals(listOf("宠物", "娱乐/桌游"), repository.customCategories())
        assertTrue(repository.removeCustomCategory("宠物"))
        assertEquals(listOf("娱乐/桌游"), repository.customCategories())

        // 用户标签库 CRUD（默认带预设，可增可删；全部删空后不再复活预设）
        assertTrue(repository.userTags().contains("报销"))
        assertTrue(repository.addUserTag("#社团活动"))
        assertTrue("社团活动" in repository.userTags())
        repository.userTags().toList().forEach { repository.removeUserTag(it) }
        assertTrue("全部删除后应保持为空", repository.userTags().isEmpty())
        assertTrue(repository.addUserTag("报销"))
        assertTrue(repository.addUserTag("宿舍AA"))

        // 写入带多标签的手动记账，并验证落盘与更新
        repository.addManualEntry(
            amountCents = 4_800L,
            isIncome = false,
            merchant = "海底捞聚餐",
            category = "餐饮/正餐聚餐",
            note = "期末庆祝",
            accountId = AccountIds.WECHAT,
            tags = listOf("#报销", "宿舍AA"),
        )
        repository.addManualEntry(
            amountCents = 2_000L,
            isIncome = false,
            merchant = "桌游吧",
            category = "娱乐/桌游",
            note = "",
            accountId = AccountIds.WECHAT,
            tags = listOf("宿舍AA"),
        )

        val entries = repository.allEntries()
        assertEquals(2, entries.size)
        val first = entries.first { it.merchant == "海底捞聚餐" }
        assertEquals(listOf("报销", "宿舍AA"), first.tags)

        // 流水页按标签筛选 + 关键词搜 #标签
        assertEquals(1, filterLedgerEntries(entries, tagFilter = "报销").size)
        assertEquals(2, filterLedgerEntries(entries, tagFilter = "宿舍AA").size)
        assertEquals(1, filterLedgerEntries(entries, query = "#报销").size)

        // 统计页标签支出汇总
        val tagStats = aggregateExpenseByTag(entries)
        assertEquals(2, tagStats.size)
        assertEquals("宿舍AA", tagStats[0].tag)
        assertEquals(6_800L, tagStats[0].totalCents)
        assertEquals(2, tagStats[0].count)
        assertEquals("报销", tagStats[1].tag)
        assertEquals(4_800L, tagStats[1].totalCents)
        assertEquals(1, tagStats[1].count)

        // 更新标签
        repository.updateTags(first.orderId, listOf("旅行"))
        assertEquals(listOf("旅行"), repository.allEntries().first { it.orderId == first.orderId }.tags)
    }
}
