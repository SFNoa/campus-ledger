package com.morchid.ecardledger.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.morchid.ecardledger.data.Account
import com.morchid.ecardledger.data.AccountType
import com.morchid.ecardledger.data.EntrySource
import com.morchid.ecardledger.data.LedgerDb
import com.morchid.ecardledger.data.LedgerEntry
import com.morchid.ecardledger.data.school.SchoolTime
import java.util.Calendar
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class LedgerProUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val zone = SchoolTime.zoneOf("Asia/Shanghai")

    private val campusAccount = Account(
        id = "campus:csu",
        name = "校园卡",
        type = AccountType.CAMPUS_CARD,
        balanceCents = 15_000L,
        balanceManual = false,
    )

    private fun epochOf(year: Int, month: Int, day: Int, hour: Int = 12): Long {
        return Calendar.getInstance(zone).apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month - 1)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun sampleEntry(
        orderId: String,
        year: Int = 2025,
        month: Int = 5,
        day: Int = 10,
        amountCents: Long = 3000L,
        isIncome: Boolean = false,
        merchant: String = "二食堂午餐",
        category: String = "餐饮/食堂",
        accountId: String = "campus:csu",
    ): LedgerEntry = LedgerEntry(
        orderId = orderId,
        timeText = String.format(Locale.US, "%04d-%02d-%02d 12:00:00", year, month, day),
        epochMillis = epochOf(year, month, day),
        amountCents = amountCents,
        isIncome = isIncome,
        kind = if (isIncome) "收入" else "消费",
        merchant = merchant,
        payName = "测试",
        balanceCents = 0L,
        toAccount = "",
        category = category,
        note = "",
        manual = true,
        accountId = accountId,
        source = EntrySource.MANUAL,
    )

    @Test
    fun `日历热力数据准确汇总月支出并统计0花省钱天数`() {
        val e1 = sampleEntry("E1", 2025, 5, 10, amountCents = 3000L, merchant = "二食堂午餐")
        val e2 = sampleEntry("E2", 2025, 5, 15, amountCents = 1850L, merchant = "地铁卡")
        val data = buildCalendarMonthData(
            year = 2025,
            month = 5,
            entries = listOf(e1, e2),
            todayKey = "2025-05-20",
            zone = zone,
        )
        assertEquals(31, data.days.size)
        // 2025-05-01 是周四 -> 周一为首列，前置 3 个空白格
        assertEquals(3, data.leadingBlanks)
        assertEquals(3000L, data.days[9].netExpenseCents)
        assertEquals(1850L, data.days[14].netExpenseCents)
        assertEquals(4850L, data.totalExpenseCents)
        // 5月1..20 共 20 天（截至今天），其中 10 号和 15 号有支出 -> 18 天 0 花
        assertEquals(18, data.zeroSpendDays)
        assertTrue(data.days[11].isZeroSpendDay) // 5月12日 0花
        assertFalse(data.days[25].isZeroSpendDay) // 5月26日为未来日期
    }

    @Test
    fun `流水页可切换到收支日历热力视图并点选日期查看当日流水与0花提示`() {
        val day10 = sampleEntry("D10", 2025, 5, 10, amountCents = 3000L, merchant = "二食堂午餐")
        val day15 = sampleEntry("D15", 2025, 5, 15, amountCents = 1850L, merchant = "星巴克拿铁")
        val state = UiState(
            loggedIn = true,
            accounts = listOf(campusAccount),
            entries = listOf(day15, day10),
        )

        compose.setContent {
            EcardLedgerTheme {
                LedgerScreen(state = state)
            }
        }

        // 默认处于列表视图
        compose.onNodeWithText("二食堂午餐").assertExists()
        compose.onNodeWithText("日历").performClick()

        // 切到日历热力视图后展示月度汇总、方案 A 7 列 48dp 无横滑交互网格
        compose.onNodeWithText("2025年5月").assertIsDisplayed()
        compose.onNodeWithText("月支出 ¥48.50").assertExists()
        compose.onNodeWithText("0花省钱 29 天").assertExists()
        compose.onNodeWithTag("calendar_interactive_grid").assertExists()

        // 点选 10 号，读数带明示笔数与精确金额，底部列出当天消费
        compose.onNodeWithText("10").performClick()
        compose.onNodeWithTag("ledger_list").performScrollToNode(hasText("2025-05-10 · 共 1 笔"))
        compose.onNodeWithText("2025-05-10 · 共 1 笔").assertExists()
        compose.onNodeWithText("${AK_MINUS}¥30.00").assertExists()
        compose.onNodeWithTag("ledger_list").performScrollToNode(hasText("二食堂午餐"))
        compose.onNodeWithText("二食堂午餐").assertExists()

        // 点选 0 花日（12 号），展示零支出状态与空态提示
        compose.onNodeWithTag("ledger_list").performScrollToNode(hasText("12"))
        compose.onNodeWithText("12").performClick()
        compose.onNodeWithTag("ledger_list").performScrollToNode(hasText("2025-05-12 · 共 0 笔"))
        compose.onNodeWithText("2025-05-12 · 共 0 笔").assertExists()
        compose.onNodeWithText("零支出").assertExists()
        compose.onNodeWithTag("ledger_list").performScrollToNode(hasText("当天无收支记录 · 保持零花销好习惯"))
        compose.onNodeWithText("当天无收支记录 · 保持零花销好习惯").assertExists()
    }

    @Test
    fun `流水页展示已删除撤销提示条并响应撤销回调`() {
        val e1 = sampleEntry("E1", 2025, 5, 10, amountCents = 3000L, merchant = "二食堂午餐")
        val deletedGhost = sampleEntry("DEL1", 2025, 5, 13, amountCents = 800L, merchant = "便利店矿泉水")

        var undoCount = 0
        compose.setContent {
            EcardLedgerTheme {
                LedgerScreen(
                    state = UiState(
                        loggedIn = true,
                        accounts = listOf(campusAccount),
                        entries = listOf(e1),
                        lastDeletedEntry = deletedGhost,
                    ),
                    actions = HomeActions(
                        onUndoDelete = { undoCount++ },
                    ),
                )
            }
        }

        compose.onNodeWithText("已删除「便利店矿泉水」").assertIsDisplayed()
        compose.onNodeWithText("撤销").performClick()
        assertEquals(1, undoCount)
    }

    @Test
    fun `LedgerDb restoreDeletedEntry 在单事务内清除墓碑并原样恢复账目`() {
        val db = LedgerDb(ApplicationProvider.getApplicationContext())
        try {
            val e = sampleEntry("UNDO-1", 2025, 5, 10, amountCents = 1250L, merchant = "瑞幸咖啡")
            assertTrue(db.insert(e))
            db.delete(e.orderId)
            assertTrue(db.isDeleted(e.orderId))
            assertNull(db.byOrderId(e.orderId))

            assertTrue(db.restoreDeletedEntry(e))
            assertFalse(db.isDeleted(e.orderId))
            val restored = db.byOrderId(e.orderId)
            assertNotNull(restored)
            assertEquals("瑞幸咖啡", restored?.merchant)
            assertEquals(1250L, restored?.amountCents)
        } finally {
            db.close()
        }
    }
}
