package com.morchid.ecardledger.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.morchid.ecardledger.accessibility.PaymentPageKind
import com.morchid.ecardledger.ui.aggregateExpenseByTopCategory
import com.morchid.ecardledger.ui.buildMonthlyTrendData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Group1And2FeaturesTest {

    private fun repo(): LedgerRepository =
        LedgerRepository(ApplicationProvider.getApplicationContext<Context>())

    // ------------------------------------------------------------ 1. 算式计算器

    @Test
    fun `金额算式求值支持AA拼单、括号与全角符号，并拦截非法输入`() {
        assertEquals(1850L, AmountExpression.evalToCents("12.5+6"))
        assertEquals(1900L, AmountExpression.evalToCents("38/2"))
        assertEquals(1500L, AmountExpression.evalToCents("(18+12)/2"))
        assertEquals(8450L, AmountExpression.evalToCents("100-15.5"))
        assertEquals(2000L, AmountExpression.evalToCents("（20＋10）×2÷3"))
        assertEquals(0L, AmountExpression.evalToCents("0", allowZero = true))

        assertNull("不允许除零", AmountExpression.evalToCents("10/0"))
        assertNull("记账金额不允许为 0", AmountExpression.evalToCents("0", allowZero = false))
        assertNull("不允许负数结果", AmountExpression.evalToCents("5-12"))
        assertNull("括号不匹配应返回 null", AmountExpression.evalToCents("(10+5"))
        assertNull("非法字符应返回 null", AmountExpression.evalToCents("abc"))
    }

    // ------------------------------------------------------------ 2. 全字段编辑 + 转账取消修复 + 商户自学习

    @Test
    fun `全字段编辑更新金额、方向、时间、账户与备注，并联动账户余额`() {
        val repository = repo()
        repository.enableChannelAccount(AccountType.WECHAT)
        repository.enableChannelAccount(AccountType.ALIPAY)
        repository.setAccountBalance(AccountIds.WECHAT, 10_000L)
        repository.setAccountBalance(AccountIds.ALIPAY, 5_000L)
        val snapAt = repository.balanceSnapshotAt(AccountIds.WECHAT)

        repository.addManualEntry(
            amountCents = 2_000L,
            isIncome = false,
            merchant = "测试小店",
            category = "其他",
            note = "原备注",
            epochMillis = snapAt + 2_000L,
            accountId = AccountIds.WECHAT,
        )
        val orderId = repository.allEntries().single().orderId
        assertEquals(8_000L, repository.currentBalanceCents(repository.account(AccountIds.WECHAT)!!))

        // 把这笔改成 35 元、移到支付宝、改分类和备注、改历史时间
        val newEpoch = snapAt + 60_000L
        repository.updateEntry(
            orderId = orderId,
            amountCents = 3_500L,
            isIncome = false,
            merchant = "南区打印店",
            category = "学习/打印",
            note = "论文装订",
            accountId = AccountIds.ALIPAY,
            epochMillis = newEpoch,
        )

        val updated = repository.allEntries().single()
        assertEquals(3_500L, updated.amountCents)
        assertEquals("南区打印店", updated.merchant)
        assertEquals("学习/打印", updated.category)
        assertEquals("论文装订", updated.note)
        assertEquals(AccountIds.ALIPAY, updated.accountId)
        assertEquals(newEpoch, updated.epochMillis)
        // 微信恢复 100 元，支付宝扣掉 35 元剩 15 元
        assertEquals(10_000L, repository.currentBalanceCents(repository.account(AccountIds.WECHAT)!!))
        assertEquals(1_500L, repository.currentBalanceCents(repository.account(AccountIds.ALIPAY)!!))
    }

    @Test
    fun `单边手动标记的内部转账即便transferGroupId为空也能正常取消标记`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repository = repo()
        repository.enableChannelAccount(AccountType.WECHAT)
        val db = LedgerDb.shared(context)

        // 模拟一条历史遗留的 isTransfer=true 且 transferGroupId=null 的记录
        db.insert(
            LedgerEntry(
                orderId = "legacy-xfer-1",
                timeText = "2026-11-01 10:00:00",
                epochMillis = 1_793_500_000_000L,
                amountCents = 5_000L,
                isIncome = false,
                kind = "支出",
                merchant = "零钱提现",
                payName = "零钱",
                balanceCents = 0L,
                toAccount = "",
                category = "其他",
                note = "",
                manual = false,
                accountId = AccountIds.WECHAT,
                source = EntrySource.NOTIFICATION,
                isTransfer = true,
                transferGroupId = null,
            ),
        )
        assertTrue(repository.allEntries().single().isTransfer)

        repository.markAsTransfer("legacy-xfer-1", false)
        val after = repository.allEntries().single()
        assertFalse("取消内部转账后 isTransfer 必须变为 false", after.isTransfer)
        assertNull(after.transferGroupId)
    }

    @Test
    fun `商户分类与别名本地自学习可同步历史同名流水并自动命中后续新账`() {
        val repository = repo()
        repository.enableChannelAccount(AccountType.WECHAT)
        val t0 = 1_790_000_000_000L

        repository.addNotificationEntry(
            channel = AccountType.WECHAT,
            amountCents = 1200L,
            isIncome = false,
            merchant = "南校某档口A",
            epochMillis = t0,
            orderId = "learn-1",
            rawText = "微信支付",
            needsReview = false,
        )
        repository.addNotificationEntry(
            channel = AccountType.WECHAT,
            amountCents = 1500L,
            isIncome = false,
            merchant = "南校某档口A",
            epochMillis = t0 + 60_000L,
            orderId = "learn-2",
            rawText = "微信支付",
            needsReview = false,
        )

        // 1. 改名 + 勾选应用历史同名 → 两条都改名，并记住别名规则
        val renamedCount = repository.updateMerchant("learn-1", "三食堂黄焖鸡", applyToHistory = true)
        assertEquals(2, renamedCount)
        assertTrue(repository.allEntries().all { it.merchant == "三食堂黄焖鸡" })

        // 2. 改分类 + 勾选应用历史同名 → 两条都归到「餐饮/食堂」，并记住分类规则
        val catCount = repository.updateCategory("learn-1", "餐饮/食堂", applyToHistory = true)
        assertEquals(2, catCount)
        assertTrue(repository.allEntries().all { it.category == "餐饮/食堂" })

        // 3. 之后再来一条同商户的无障碍支付 → 自动替换别名并命中「餐饮/食堂」
        repository.recordAccessibilityPayment(
            channel = AccountType.WECHAT,
            pageKind = PaymentPageKind.PAY_SUCCESS,
            amountCents = 1800L,
            isIncome = false,
            merchant = "南校某档口A",
            paymentMethod = "零钱",
            nowMillis = t0 + 300_000L,
        )
        val newest = repository.allEntries().first { it.amountCents == 1800L }
        assertEquals("三食堂黄焖鸡", newest.merchant)
        assertEquals("餐饮/食堂", newest.category)
    }

    // ------------------------------------------------------------ 3. 手动内部转账、月度总预算、自定义多账户与统计聚合

    @Test
    fun `手动内部转账一次生成配对两条并准确联动双方余额`() {
        val repository = repo()
        repository.enableChannelAccount(AccountType.WECHAT)
        val cash = repository.addCustomAccount("现金", initialBalanceCents = 10_000L)
        repository.setAccountBalance(AccountIds.WECHAT, 20_000L)
        val t0 = repository.balanceSnapshotAt(AccountIds.WECHAT) + 2_000L

        val groupId = repository.addManualTransfer(
            fromAccountId = AccountIds.WECHAT,
            toAccountId = cash.id,
            amountCents = 5_000L,
            note = "取现备用",
            epochMillis = t0,
        )

        val pair = repository.transferGroup(groupId)
        assertEquals(2, pair.size)
        assertTrue(pair.all { it.isTransfer })
        assertEquals(15_000L, repository.currentBalanceCents(repository.account(AccountIds.WECHAT)!!))
        assertEquals(15_000L, repository.currentBalanceCents(repository.account(cash.id)!!))

        // 内部转账绝不计入今日支出或收入
        val today = repository.todayTotals()
        assertEquals(0L, today.spentCents)
        assertEquals(0L, today.incomeCents)
    }

    @Test
    fun `月度总预算正确计算本月剩余与日均可用，且切换模式不丢已存额度`() {
        val repository = repo()
        repository.enableChannelAccount(AccountType.WECHAT)

        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai")).apply {
            set(2026, Calendar.OCTOBER, 21, 12, 0, 0) // 10 月共 31 天，21 日含今天剩余 11 天
            set(Calendar.MILLISECOND, 0)
        }
        val now = cal.timeInMillis

        repository.setDailyBudget(5_000L)
        repository.setMonthlyBudget(150_000L) // 1500 元/月
        assertEquals(LedgerRepository.BudgetPeriod.MONTHLY, repository.budgetPeriod())
        assertEquals("切到月度模式时每日额度保留在库里不丢", 5_000L, repository.dailyBudgetCents())
        assertEquals(0L, repository.effectiveBudgetCents())
        assertEquals(150_000L, repository.effectiveMonthlyBudgetCents())

        repository.addManualEntry(
            amountCents = 40_000L, // 本月已花 400 元
            isIncome = false,
            merchant = "超市采购",
            category = "购物/日用品",
            note = "",
            epochMillis = now,
            accountId = AccountIds.WECHAT,
        )

        val summary = repository.monthBudgetSummary(setOf(AccountIds.WECHAT), nowMillis = now)
        assertTrue(summary.hasBudget)
        assertEquals(40_000L, summary.spentCents)
        assertEquals(110_000L, summary.remainingCents)
        assertEquals(11, summary.remainingDaysInMonth)
        assertEquals(10_000L, summary.dailyAllowanceCents) // 1100 / 11 = 100 元/天
        assertFalse(summary.isOverBudget)
    }

    @Test
    fun `自定义多账户支持新增、改名、停用、无流水删除及有流水防误删`() {
        val repository = repo()
        val acc = repository.addCustomAccount("招行储蓄卡", 50_000L)
        assertEquals(AccountType.OTHER, acc.type)
        assertTrue(repository.renameCustomAccount(acc.id, "招商储蓄卡"))
        assertEquals("招商储蓄卡", repository.account(acc.id)?.name)

        // 有流水时禁止直接删除，防止孤儿记录
        repository.addManualEntry(
            amountCents = 1000L,
            isIncome = false,
            merchant = "超市",
            category = "购物",
            note = "",
            accountId = acc.id,
        )
        assertFalse("有流水的自定义账户不允许直接删除", repository.deleteCustomAccount(acc.id))

        // 无流水的空账户可正常删除
        val emptyAcc = repository.addCustomAccount("临时钱包", 0L)
        assertTrue(repository.deleteCustomAccount(emptyAcc.id))
        assertNull(repository.account(emptyAcc.id))
    }

    @Test
    fun `统计页一级分类聚拢带二级下钻与近6月趋势计算准确`() {
        fun mk(id: String, y: Int, m: Int, d: Int, cents: Long, cat: String, income: Boolean = false): LedgerEntry {
            val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai")).apply {
                set(y, m - 1, d, 12, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }
            return LedgerEntry(
                orderId = id, timeText = "%04d-%02d-%02d 12:00:00".format(y, m, d),
                epochMillis = cal.timeInMillis, amountCents = cents, isIncome = income,
                kind = if (income) "收入" else "支出", merchant = id, payName = "",
                balanceCents = 0, toAccount = "", category = cat, note = "", manual = false,
                accountId = AccountIds.WECHAT, source = EntrySource.MANUAL,
            )
        }

        val list = listOf(
            mk("a", 2026, 10, 5, 1500, "餐饮/食堂"),
            mk("b", 2026, 10, 6, 3000, "餐饮/外卖"),
            mk("c", 2026, 10, 7, 2000, "购物/日用品"),
            mk("d", 2026, 9, 15, 5000, "其他", income = true),
        )

        val breakdowns = aggregateExpenseByTopCategory(list)
        assertEquals(2, breakdowns.size)
        assertEquals("餐饮", breakdowns[0].topCategory)
        assertEquals(4500L, breakdowns[0].totalCents)
        assertEquals(listOf("外卖" to 3000L, "食堂" to 1500L), breakdowns[0].subCategories)

        val trend = buildMonthlyTrendData(list, anchorMonth = "2026-10", monthsCount = 6)
        assertEquals(6, trend.size)
        assertEquals("9月", trend[4].label)
        assertEquals(50f, trend[4].income, 0.01f)
        assertEquals("10月", trend[5].label)
        assertEquals(65f, trend[5].expense, 0.01f)
    }
}
