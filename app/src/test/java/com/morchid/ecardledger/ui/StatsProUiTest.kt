package com.morchid.ecardledger.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.size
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

    @Test
    fun darkThemeAndAkPanelProvideLightContentColorAndWarmClaudePalette() {
        var rootContent = androidx.compose.ui.graphics.Color.Unspecified
        var panelContent = androidx.compose.ui.graphics.Color.Unspecified
        var panelBg = androidx.compose.ui.graphics.Color.Unspecified
        compose.setContent {
            EcardLedgerTheme(base = AkBase.GEMINI, accent = AkAccent.GEMINI) {
                rootContent = androidx.compose.material3.LocalContentColor.current
                panelBg = Ak.PanelSolid
                AkPanel {
                    panelContent = androidx.compose.material3.LocalContentColor.current
                }
            }
        }
        compose.runOnIdle {
            assertEquals(Ak.Text, rootContent)
            assertEquals(Ak.Text, panelContent)
            check(contrast(panelContent, panelBg) >= 4.5f) {
                "Dark AkPanel content color contrast too low: ${contrast(panelContent, panelBg)}"
            }
        }
    }

    @Test
    fun claudeAccentUsesWarmChartPaletteOnWhiteBase() {
        var firstSlice = androidx.compose.ui.graphics.Color.Unspecified
        compose.setContent {
            EcardLedgerTheme(base = AkBase.WHITE, accent = AkAccent.CLAUDE) {
                firstSlice = AkChartPalette.colors.first()
            }
        }
        compose.runOnIdle {
            assertEquals(androidx.compose.ui.graphics.Color(0xFFB85435), firstSlice)
        }
    }

    @Test
    fun stageThreeLargestRemaindersAreStable() {
        assertEquals(emptyList<Int>(), allocateDisplayPercents(emptyList()))
        assertEquals(listOf(0, 0), allocateDisplayPercents(listOf(0, 0)))
        assertEquals(listOf(100), allocateDisplayPercents(listOf(1)))
        assertEquals(listOf(34, 33, 33), allocateDisplayPercents(listOf(1, 1, 1)))
        assertEquals(listOf(50, 50, 0), allocateDisplayPercents(listOf(Long.MAX_VALUE, Long.MAX_VALUE, 1)))
        assertEquals(100, allocateDisplayPercents(List(300) { 1L }).sum())
    }

    @Test
    fun stageThreeStepperAndRing() {
        val entries = listOf(entry("meal", 2026, 9, 3, 1250), entry("rail", 2026, 9, 2, 500, category = "交通/地铁"),
            entry("earlier", 2026, 7, 1, 300))
        compose.setContent { EcardLedgerTheme { StatsScreen(entries) } }
        compose.onNodeWithText("${AK_MINUS}¥17.50").assertIsDisplayed()
        compose.onAllNodesWithText("¥ -", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("¥ ${AK_MINUS}", substring = true).assertCountEquals(0)
        compose.onNodeWithContentDescription("上一周期").performClick()
        compose.onNodeWithText("2026年7月").assertIsDisplayed()
        compose.onNodeWithContentDescription("下一周期").performClick()
        compose.onNodeWithText("2026年9月").performClick()
        compose.onNodeWithText("2026-07").assertExists()
        compose.onNodeWithText("2026年9月").performClick()
        compose.onNodeWithTag("expenseRing").performScrollTo().performTouchInput {
            click(androidx.compose.ui.geometry.Offset(width * 0.90f, height * 0.5f))
        }
        compose.onNodeWithText("食堂").assertExists()
        compose.onNode(hasText("71%") and hasAnyAncestor(hasTestTag("ringSummary"))).assertExists()
        compose.onNode(hasText("交通") and hasClickAction()).performScrollTo().performClick()
        compose.onNode(hasText("29%") and hasAnyAncestor(hasTestTag("ringSummary"))).assertExists()
        compose.onNodeWithText("地铁").assertExists()
    }

    @Test
    fun stageThreeMotionOffAndScrubbing() {
        // Robolectric's shadow resolver is isolated from the host and devices.
        val settings = org.robolectric.RuntimeEnvironment.getApplication().contentResolver
        val key = android.provider.Settings.Global.ANIMATOR_DURATION_SCALE
        val previous = android.provider.Settings.Global.getString(settings, key)
        try {
            android.provider.Settings.Global.putFloat(settings, key, 0f)
            val selected = androidx.compose.runtime.mutableStateOf<Int?>(null)
            compose.setContent {
                EcardLedgerTheme {
                    androidx.compose.foundation.layout.Column {
                        androidx.compose.material3.Text(if (rememberReducedMotion()) "无动态" else "动态")
                        val size = androidx.compose.ui.Modifier.size(260.dp, 140.dp)
                        BarChart(List(5) { BarDatum("$it", it + 1f) }, modifier = size.testTag("bar"),
                            selectedIndex = selected.value, onSelect = { selected.value = it })
                        DualBarChart(listOf(DualBarDatum("月", 1f, 2f)), size)
                        BalanceLineChart(listOf(LinePoint("一", 1f), LinePoint("二", 2f)), size)
                        DonutChart(listOf(Slice("其他", 1f, Ak.accent)), size)
                    }
                }
            }
            compose.onNodeWithText("无动态").assertExists()
            compose.onNodeWithTag("bar").performTouchInput { swipeRight() }
            compose.runOnIdle { assertEquals(4, selected.value) }
        } finally {
            android.provider.Settings.Global.putString(settings, key, previous)
        }
    }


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
        compose.onAllNodesWithText("¥120.00").onFirst().assertIsDisplayed()
        compose.onNodeWithText("¥300.00").assertIsDisplayed()
        compose.onNodeWithText("¥180.00").assertIsDisplayed()
        compose.onNodeWithText("较上月 ${AK_MINUS}40.0%（少花 ¥80.00）").assertIsDisplayed()
        compose.onNodeWithText("餐饮占比 58%").assertIsDisplayed()
        compose.onNodeWithText("每日支出").assertIsDisplayed()
    }

    @Test
    fun categorySharesUseExactCentsAndParentDenominators() {
        assertEquals("0%", shareLabel(0, 0))
        assertEquals("0%", shareLabel(0, 99))
        assertEquals("100%", shareLabel(99, 99))
        assertEquals("<1%", shareLabel(1, Long.MAX_VALUE))
        assertEquals("<1%", shareLabel(99, 10000))
        assertEquals("1%", shareLabel(1, 100))
        assertEquals("33%", shareLabel(1, 3))
        assertEquals("13%", shareLabel(1, 8))
        assertEquals("50%", shareLabel(Long.MAX_VALUE / 2, Long.MAX_VALUE))
        val data = listOf(
            entry("a", 2026, 9, 2, 100),
            entry("b", 2026, 9, 2, 300, category = "餐饮/外卖"),
            entry("c", 2026, 9, 2, 1350, category = "洗浴"),
            entry("d", 2026, 9, 2, 9000, isTransfer = true),
        )
        val groups = aggregateExpenseByTopCategory(data)
        val food = groups.single { it.topCategory == "餐饮" }
        val total = groups.sumOf { it.totalCents }
        assertEquals(1750L, total)
        assertEquals("23%", shareLabel(food.totalCents, total))
        assertEquals("77%", shareLabel(groups.first().totalCents, total))
        assertEquals(listOf("75%", "25%"), food.subCategories.map { shareLabel(it.second, food.totalCents) })
        assertEquals(23, computePeriodComparison(data, StatsMode.MONTHLY, "2026-09").foodRatioPercent)
    }

    @Test
    fun fixedPaletteContrastAndMaterialRoles() {
        assertEquals(77, AkBase.entries.size * AkAccent.entries.size)
        val palette = androidx.compose.runtime.mutableStateOf(AkBase.FROST to AkAccent.AQUA)
        compose.setContent {
            val (base, accent) = palette.value
            EcardLedgerTheme(base = base, accent = accent) {
                val scheme = androidx.compose.material3.MaterialTheme.colorScheme
                assertEquals(accent.color, scheme.primary)
                assertEquals(Ak.onAccent, scheme.onPrimary)
                assertEquals(Ak.PanelSolid, scheme.surface)
                assertEquals(1f, Ak.restingOutline.alpha)
                check(contrast(Ak.restingOutline, scheme.surface) in 3f..3.2f)
                assertEquals(Ak.TextDim, scheme.onSurfaceVariant)
                assertEquals(Ak.Income, scheme.secondary)
                assertEquals(Ak.Expense, scheme.tertiary)
                val textRoles = listOf(
                    Ak.Text, Ak.TextDim, Ak.TextFaint, Ak.Income, Ak.Expense,
                    Ak.Warning, Ak.accentText,
                )
                val pairs = listOf(
                    scheme.primary to scheme.onPrimary, scheme.secondary to scheme.onSecondary,
                    scheme.tertiary to scheme.onTertiary, scheme.error to scheme.onError,
                ) + textRoles.map { Ak.PanelSolid to it } + textRoles.map { Ak.Bg to it }
                pairs.forEach { (bg, fg) ->
                    check(fg.alpha == 1f && bg.alpha == 1f && contrast(bg, fg) >= 4.5f) {
                        "$base $accent $bg $fg ratio=${contrast(bg, fg)}"
                    }
                }
            }
        }
        for (base in AkBase.entries) for (accent in AkAccent.entries) {
            compose.runOnIdle { palette.value = base to accent }
            compose.runOnIdle { assertEquals(base, Ak.base); assertEquals(accent.color, Ak.accent) }
        }
    }
}
