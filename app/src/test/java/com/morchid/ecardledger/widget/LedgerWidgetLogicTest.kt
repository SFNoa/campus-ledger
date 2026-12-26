package com.morchid.ecardledger.widget

import com.morchid.ecardledger.accessibility.AccessibilityState
import com.morchid.ecardledger.data.AccountIds
import com.morchid.ecardledger.data.AccountType
import com.morchid.ecardledger.data.LedgerRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 桌面小组件核心纯函数 `buildWidgetSnapshot` 与状态联动单元测试。
 *
 * 覆盖：自由支出模式、每日预算模式、月度预算模式、超支 100% 封顶截断、
 * 余额隐私掩码（`¥ ****`）、RemoteViews 响应构建及 `AccessibilityState` 外部钩子安全触发。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LedgerWidgetLogicTest {

    private fun repo(): LedgerRepository =
        LedgerRepository(RuntimeEnvironment.getApplication())

    @Test
    fun `自由支出模式展示今日已花与自由支出状态且不显示进度条`() {
        val repository = repo()
        val campus = repository.ensureCampusAccount()
        repository.setAccountBalance(campus.id, 13_704L)
        // 先设过每日预算再切为自由支出：额度保留但小组件必须展示自由支出
        repository.setDailyBudget(5_000L)
        repository.setBudgetEnabled(false)
        repository.addManualEntry(
            amountCents = 1_850L,
            isIncome = false,
            merchant = "二食堂麻辣烫",
            category = "餐饮/食堂",
            note = "",
            epochMillis = System.currentTimeMillis(),
            accountId = campus.id,
        )

        val snap = buildWidgetSnapshot(repository)

        assertFalse(snap.budgetEnabled)
        assertFalse(snap.showProgress)
        assertFalse(snap.isOverBudget)
        assertEquals(0, snap.progressPercent)
        assertEquals(1_850L, snap.todaySpentCents)
        assertEquals("今日已花 ¥18.50", snap.todaySpentText)
        assertEquals("自由支出", snap.budgetStatusText)
        assertEquals(13_704L, snap.campusBalanceCents)
        assertEquals(13_704L, snap.totalBalanceCents)
        assertEquals("校园卡 ¥137.04", snap.balanceText)
        assertFalse(snap.hideBalance)
    }

    @Test
    fun `每日预算模式正确计算剩余额度与进度百分比`() {
        val repository = repo()
        val campus = repository.ensureCampusAccount()
        repository.setAccountBalance(campus.id, 10_000L)
        repository.enableChannelAccount(AccountType.WECHAT)
        repository.setAccountBalance(AccountIds.WECHAT, 25_050L)

        repository.setDailyBudget(5_000L)
        repository.addManualEntry(
            amountCents = 2_000L,
            isIncome = false,
            merchant = "食堂午餐",
            category = "餐饮/食堂",
            note = "",
            epochMillis = System.currentTimeMillis(),
            accountId = campus.id,
        )

        val snap = buildWidgetSnapshot(repository)

        assertTrue(snap.budgetEnabled)
        assertEquals(LedgerRepository.BudgetPeriod.DAILY, snap.budgetPeriod)
        assertTrue(snap.showProgress)
        assertFalse(snap.isOverBudget)
        assertEquals(5_000L, snap.budgetTotalCents)
        assertEquals(2_000L, snap.budgetSpentCents)
        assertEquals(3_000L, snap.budgetRemainingCents)
        assertEquals(0L, snap.overBudgetCents)
        assertEquals(40, snap.progressPercent)
        assertEquals("今日已花 ¥20.00", snap.todaySpentText)
        assertEquals("今日剩余 ¥30.00", snap.budgetStatusText)
        // 多账户并存时标题栏展示总资产，同时快照保留校园卡余额
        assertEquals(10_000L, snap.campusBalanceCents)
        assertEquals(35_050L, snap.totalBalanceCents)
        assertEquals("总资产 ¥350.50", snap.balanceText)
    }

    @Test
    fun `月度预算模式正确汇总本月剩余额度与进度`() {
        val repository = repo()
        val campus = repository.ensureCampusAccount()
        repository.setAccountBalance(campus.id, 8_800L)
        repository.setMonthlyBudget(100_000L)

        val now = System.currentTimeMillis()
        repository.addManualEntry(
            amountCents = 15_000L,
            isIncome = false,
            merchant = "教材购买",
            category = "学习/图书",
            note = "",
            epochMillis = now,
            accountId = campus.id,
        )
        repository.addManualEntry(
            amountCents = 10_000L,
            isIncome = false,
            merchant = "超市采购",
            category = "购物/日用品",
            note = "",
            epochMillis = now,
            accountId = campus.id,
        )

        val snap = buildWidgetSnapshot(repository)

        assertTrue(snap.budgetEnabled)
        assertEquals(LedgerRepository.BudgetPeriod.MONTHLY, snap.budgetPeriod)
        assertTrue(snap.showProgress)
        assertFalse(snap.isOverBudget)
        assertEquals(100_000L, snap.budgetTotalCents)
        assertEquals(25_000L, snap.budgetSpentCents)
        assertEquals(75_000L, snap.budgetRemainingCents)
        assertEquals(25, snap.progressPercent)
        assertEquals("今日已花 ¥250.00", snap.todaySpentText)
        assertEquals("本月剩余 ¥750.00", snap.budgetStatusText)
    }

    @Test
    fun `每日与月度预算超支时进度截断在 100 且剩余不出现负数`() {
        val repository = repo()
        val campus = repository.ensureCampusAccount()
        repository.setDailyBudget(3_000L)
        repository.addManualEntry(
            amountCents = 4_500L,
            isIncome = false,
            merchant = "聚餐火锅",
            category = "餐饮/正餐聚餐",
            note = "",
            epochMillis = System.currentTimeMillis(),
            accountId = campus.id,
        )

        val dailySnap = buildWidgetSnapshot(repository)
        assertTrue(dailySnap.isOverBudget)
        assertTrue(dailySnap.showProgress)
        assertEquals(0L, dailySnap.budgetRemainingCents)
        assertEquals(1_500L, dailySnap.overBudgetCents)
        assertEquals(100, dailySnap.progressPercent)
        assertEquals("今日已超 ¥15.00", dailySnap.budgetStatusText)

        // 切为月度预算并验证月度超支同样封顶 100%
        repository.setMonthlyBudget(4_000L)
        val monthSnap = buildWidgetSnapshot(repository)
        assertTrue(monthSnap.isOverBudget)
        assertTrue(monthSnap.showProgress)
        assertEquals(0L, monthSnap.budgetRemainingCents)
        assertEquals(500L, monthSnap.overBudgetCents)
        assertEquals(100, monthSnap.progressPercent)
        assertEquals("本月已超 ¥5.00", monthSnap.budgetStatusText)
    }

    @Test
    fun `开启隐藏余额后小组件余额严格脱敏为星号`() {
        val repository = repo()
        val campus = repository.ensureCampusAccount()
        repository.setAccountBalance(campus.id, 13_704L)
        repository.setBalanceHidden(true)

        val singleSnap = buildWidgetSnapshot(repository)
        assertTrue(singleSnap.hideBalance)
        assertEquals("¥ ****", singleSnap.balanceValueText)
        assertEquals("校园卡 ¥ ****", singleSnap.balanceText)
        assertFalse(singleSnap.balanceText.contains("137"))

        repository.enableChannelAccount(AccountType.WECHAT)
        repository.setAccountBalance(AccountIds.WECHAT, 20_000L)
        val multiSnap = buildWidgetSnapshot(repository)
        assertTrue(multiSnap.hideBalance)
        assertEquals("¥ ****", multiSnap.balanceValueText)
        assertEquals("总资产 ¥ ****", multiSnap.balanceText)
        assertFalse(multiSnap.balanceText.contains("337"))
        assertFalse(multiSnap.balanceText.contains("200"))
    }

    @Test
    fun `RemoteViews 构建同时兼容 4x2 标准尺寸与 2x1 紧凑尺寸`() {
        val app = RuntimeEnvironment.getApplication()
        val repository = repo()
        repository.ensureCampusAccount()
        repository.setDailyBudget(5_000L)
        val snap = buildWidgetSnapshot(repository)

        val expanded = LedgerWidgetProvider.buildRemoteViews(app, snap, minWidthDp = 260, minHeightDp = 120)
        val compact = LedgerWidgetProvider.buildRemoteViews(app, snap, minWidthDp = 130, minHeightDp = 60)
        assertNotNull(expanded)
        assertNotNull(compact)
    }

    @Test
    fun `AccessibilityState 外部监听在账本变更时安全触发且异常不传播`() {
        var hits = 0
        try {
            AccessibilityState.registerExternalListener { hits++ }
            AccessibilityState.notifyLedgerChanged()
            assertEquals(1, hits)

            AccessibilityState.registerExternalListener { error("simulated widget error") }
            AccessibilityState.notifyLedgerChanged()
        } finally {
            AccessibilityState.registerExternalListener(null)
        }
    }
}
