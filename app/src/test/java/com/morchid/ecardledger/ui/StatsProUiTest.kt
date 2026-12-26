package com.morchid.ecardledger.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.morchid.ecardledger.data.AccountIds
import com.morchid.ecardledger.data.EntrySource
import com.morchid.ecardledger.data.LedgerEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class StatsProUiTest {

    @get:Rule
    val compose = createComposeRule()

    private fun entry(
        id: String,
        year: Int,
        month: Int,
        day: Int,
        cents: Long,
        isIncome: Boolean = false,
        category: String = "餐饮/食堂",
        merchant: String = id,
        accountId: String = AccountIds.WECHAT,
        isTransfer: Boolean = false,
    ): LedgerEntry {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai")).apply {
            set(year, month - 1, day, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return LedgerEntry(
            orderId = id,
            timeText = "%04d-%02d-%02d 12:00:00".format(year, month, day),
            epochMillis = cal.timeInMillis,
            amountCents = cents,
            isIncome = isIncome,
            kind = if (isIncome) "收入" else "支出",
            merchant = merchant,
            payName = "",
            balanceCents = 0L,
            toAccount = "",
            category = category,
            note = "",
            manual = true,
            accountId = accountId,
            source = EntrySource.MANUAL,
            isTransfer = isTransfer,
        )
    }

    @Test
    fun `computePeriodComparison 准确计算环比下降、环比上升、年度同比与餐饮占比`() {
        val list = listOf(
            entry("y25", 2025, 9, 10, 50_000L, category = "购物/日用品"),
            entry("aug1", 2026, 8, 5, 80_000L, category = "购物/数码"),
            entry("sep_food", 2026, 9, 3, 24_000L, category = "餐饮/正餐聚餐"),
            entry("sep_shop", 2026, 9, 8, 36_000L, category = "购物/衣物"),
            entry("oct_food", 2026, 10, 2, 45_000L, category = "餐饮/外卖"),
            entry("oct_other", 2026, 10, 9, 45_000L, category = "交通/火车"),
        )

        val sepCmp = computePeriodComparison(list, StatsMode.MONTHLY, "2026-09")
        assertEquals("2026-08", sepCmp.previousPeriodKey)
        assertEquals(80_000L, sepCmp.previousExpenseCents)
        assertEquals(60_000L, sepCmp.currentExpenseCents)
        assertEquals(-20_000L, sepCmp.deltaCents)
        assertNotNull(sepCmp.deltaPercent)
        assertEquals(-25.0, sepCmp.deltaPercent!!, 0.01)
        assertEquals(24_000L, sepCmp.foodExpenseCents)
        assertEquals(40, sepCmp.foodRatioPercent)

        val octCmp = computePeriodComparison(list, StatsMode.MONTHLY, "2026-10")
        assertEquals("2026-09", octCmp.previousPeriodKey)
        assertEquals(60_000L, octCmp.previousExpenseCents)
        assertEquals(90_000L, octCmp.currentExpenseCents)
        assertEquals(30_000L, octCmp.deltaCents)
        assertEquals(50.0, octCmp.deltaPercent!!, 0.01)
        assertEquals(50, octCmp.foodRatioPercent)

        val yearCmp = computePeriodComparison(list, StatsMode.YEARLY, "2026")
        assertEquals("2025", yearCmp.previousPeriodKey)
        assertEquals(50_000L, yearCmp.previousExpenseCents)
        assertEquals(230_000L, yearCmp.currentExpenseCents)
        assertEquals(360.0, yearCmp.deltaPercent!!, 0.01)

        val noPrevCmp = computePeriodComparison(list, StatsMode.MONTHLY, "2025-09")
        assertEquals(0L, noPrevCmp.previousExpenseCents)
        assertNull(noPrevCmp.deltaPercent)
    }

    @Test
    fun `统计页渲染环比标签与餐饮占比，且每日支出无需滚动仍首屏可见`() {
        val list = listOf(
            entry("aug1", 2026, 8, 15, 20_000L, category = "购物/日用品", merchant = "京东自营"),
            entry("sep_food", 2026, 9, 10, 7_000L, category = "餐饮/正餐聚餐", merchant = "海底捞"),
            entry("sep_shop", 2026, 9, 12, 5_000L, category = "购物/日用品", merchant = "超市"),
            entry("sep_inc", 2026, 9, 1, 30_000L, isIncome = true, category = "收入/生活费", merchant = "生活费"),
        )

        compose.setContent {
            EcardLedgerTheme {
                StatsScreen(entries = list)
            }
        }

        compose.onNodeWithText("支出").assertIsDisplayed()
        compose.onNodeWithText("¥ 120.00").assertIsDisplayed()
        compose.onNodeWithText("¥ 300.00").assertIsDisplayed()
        compose.onNodeWithText("¥ 180.00").assertIsDisplayed()
        compose.onNodeWithText("较上月 -40.0%（少花 ¥80.00）").assertIsDisplayed()
        compose.onNodeWithText("餐饮占比 58%").assertIsDisplayed()
        compose.onNodeWithText("每日支出").assertIsDisplayed()
    }
}
