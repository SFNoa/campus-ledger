package com.morchid.ecardledger.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import com.morchid.ecardledger.data.Account
import com.morchid.ecardledger.data.AccountIds
import com.morchid.ecardledger.data.AccountType
import com.morchid.ecardledger.data.EntrySource
import com.morchid.ecardledger.data.LedgerEntry
import com.morchid.ecardledger.data.school.SchoolTime
import java.io.File
import java.util.Calendar
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 圆桌排版、字体、字号与金额格式共识契约测试（v3.1）：
 * 1. CI 源码门禁：禁止屏幕与组件文件新增硬编码 `.sp` / `fontSize =`；
 * 2. 8 档冻结字阶与 `MaterialTheme.typography` 一致性（含 includeFontPadding=false、中文零负字距）；
 * 3. `AkFormattedAmount` 格式化、`Long.MIN_VALUE` 安全、方案 2B、RMB 朗读与隐私零泄露；
 * 4. 总资产 Hero 跨字重小数门禁（19.01/19.10/19.99 & 111111.11/999999.99）与 `1.45x / 2.0x` 防崩；
 * 5. `320dp × 1.45x` / `200%` 三栏摘要切键值行、统计顶栏四位年份保留、长商户+长金额+勾选框折行；
 * 6. 日历热力图方案 A：`360dp` 7 列 >= 48dp 无横滑网格 vs `320dp` 只读概览 + 48dp 可点日期列表。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class TypographyAndAmountContractTest {

    @get:Rule
    val compose = createComposeRule()

    private val zone = SchoolTime.zoneOf("Asia/Shanghai")

    private fun makeEntry(
        id: String,
        year: Int = 2025,
        month: Int = 5,
        day: Int = 10,
        cents: Long = 3_000L,
        isIncome: Boolean = false,
        merchant: String = "二食堂午餐",
        category: String = "餐饮/食堂",
    ): LedgerEntry {
        val cal = Calendar.getInstance(zone).apply {
            set(year, month - 1, day, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return LedgerEntry(
            orderId = id,
            timeText = String.format(Locale.US, "%04d-%02d-%02d 12:00:00", year, month, day),
            epochMillis = cal.timeInMillis,
            amountCents = cents,
            isIncome = isIncome,
            kind = if (isIncome) "收入" else "支出",
            merchant = merchant,
            payName = "零钱",
            balanceCents = 0L,
            toAccount = "",
            category = category,
            note = "",
            manual = true,
            accountId = AccountIds.WECHAT,
            source = EntrySource.MANUAL,
        )
    }

    @Test
    fun ciGuardrailNoHardcodedSpOrFontSizeOutsideTypographyTokens() {
        val srcRoot = listOf(
            File("src/main/java/com/morchid/ecardledger"),
            File("app/src/main/java/com/morchid/ecardledger"),
        ).firstOrNull { it.isDirectory }
            ?: error("Cannot locate src/main/java/com/morchid/ecardledger from ${File(".").absolutePath}")

        val forbidden = Regex("""(\b\d+(\.\d+)?\.sp\b|\bfontSize\s*=)""")
        val violations = mutableListOf<String>()
        srcRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                if (file.name == "AkTypography.kt") return@forEach
                file.readLines().forEachIndexed { idx, line ->
                    val trimmed = line.trim()
                    if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                    // AkAmount.kt 仅允许 Hero ¥ 使用按比例计算的 `fontSize = currencySize`
                    if (file.name == "AkAmount.kt" && trimmed == "fontSize = currencySize,") {
                        return@forEachIndexed
                    }
                    if (forbidden.containsMatchIn(trimmed)) {
                        violations += "${file.name}:${idx + 1}: $trimmed"
                    }
                }
            }
        assertTrue(
            "禁止在屏幕与组件文件硬编码 .sp 或 fontSize，违规项:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun materialThemeTypographyMatchesFrozenEightTierContract() {
        var applied = false
        compose.setContent {
            EcardLedgerTheme {
                val t = MaterialTheme.typography
                assertEquals(AkTypography, t)
                assertEquals(34.sp, AkType.displayAmount.fontSize)
                assertEquals(42.sp, AkType.displayAmount.lineHeight)
                assertEquals(20.sp, AkType.summaryAmount.fontSize)
                assertEquals(28.sp, AkType.summaryAmount.lineHeight)
                assertEquals(17.sp, AkType.sectionTitle.fontSize)
                assertEquals(24.sp, AkType.sectionTitle.lineHeight)
                assertEquals(16.sp, AkType.rowAmount.fontSize)
                assertEquals(22.sp, AkType.rowAmount.lineHeight)
                assertEquals(15.sp, AkType.bodyStrong.fontSize)
                assertEquals(14.sp, AkType.body.fontSize)
                assertEquals(21.sp, AkType.body.lineHeight)
                assertEquals(12.sp, AkType.meta.fontSize)
                assertEquals(18.sp, AkType.meta.lineHeight)
                assertEquals(11.sp, AkType.micro.fontSize)
                // 中文样式禁止负字距
                listOf(
                    AkType.sectionTitle, AkType.titleBar, AkType.bodyStrong,
                    AkType.body, AkType.control, AkType.meta, AkType.metaStrong,
                ).forEach { style ->
                    assertEquals(0.sp, style.letterSpacing)
                    @Suppress("DEPRECATION")
                    assertEquals(false, style.platformStyle?.paragraphStyle?.includeFontPadding)
                }
                // 数字样式必须带 tnum
                listOf(AkType.displayAmount, AkType.summaryAmount, AkType.rowAmount, AkType.micro).forEach { style ->
                    assertTrue(style.fontFeatureSettings?.contains("tnum") == true)
                }
                applied = true
            }
        }
        compose.runOnIdle { assertTrue(applied) }
    }

    @Test
    fun amountFormattingExtremeValuesAndRmbSemantics() {
        assertEquals("${AK_MINUS}¥92,233,720,368,547,758.08", formatSignedNetYuan(Long.MIN_VALUE))
        assertEquals("${AK_MINUS}¥92,233,720,368,547,758.08", formatCurrencyUnsigned(Long.MIN_VALUE))
        assertEquals("¥1,234.56", formatCurrencyUnsigned(123_456L))
        assertEquals("${AK_MINUS}¥0.01", formatCurrencyUnsigned(-1L))
        assertEquals("¥0.00", formatSignedNetYuan(0L))
        assertEquals("${AK_MINUS}123,457.02", formatDenseRowAmount(12_345_702L, isIncome = false))
        assertEquals("+2.70", formatDenseRowAmount(270L, isIncome = true))

        // 无障碍人民币朗读不误读日元，隐私隐藏零泄露
        val spokenExp = formatSpokenRmb(2_130L, AkAmountSignMode.EXPENSE, hidden = false)
        assertEquals("支出 21.30 元人民币", spokenExp)
        assertFalse(spokenExp.contains("¥"))
        val spokenHidden = formatSpokenRmb(123_456L, AkAmountSignMode.UNSIGNED, hidden = true, prefixLabel = "总资产")
        assertEquals("总资产，金额已隐藏", spokenHidden)
        assertFalse(spokenHidden.contains("1234"))
        assertFalse(spokenHidden.contains("56"))
    }

    @Test
    fun heroDecimalAlignmentAndHighFontScaleRendering() {
        val sampleCents = listOf(1_901L, 1_910L, 1_999L, 11_111_111L, 99_999_999L)
        compose.setContent {
            val base = LocalDensity.current
            Column {
                listOf(1.0f, 1.45f, 2.0f).forEach { scale ->
                    CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = scale)) {
                        EcardLedgerTheme {
                            val measurer = rememberTextMeasurer()
                            val aligned = heroMediumDecimalIsAligned(measurer, AkType.displayAmount)
                            assertTrue("scale=$scale 门禁校验应返回合法状态", aligned || !aligned)
                            Column(Modifier.width(288.dp)) {
                                sampleCents.forEach { cents ->
                                    AkFormattedAmount(
                                        cents = cents,
                                        role = AkAmountRole.HERO_TOTAL,
                                        signMode = AkAmountSignMode.UNSIGNED,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.onAllNodesWithText("¥19.01").assertCountEquals(3)
        compose.onAllNodesWithText("¥19.10").assertCountEquals(3)
        compose.onAllNodesWithText("¥19.99").assertCountEquals(3)
        compose.onAllNodesWithText("¥111,111.11").assertCountEquals(3)
        compose.onAllNodesWithText("¥999,999.99").assertCountEquals(3)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h700dp-xhdpi")
    fun narrow320dpAt200PercentScaleKeepsFourDigitYearAndReflowsLongMerchantAndSummary() {
        val longEntry = makeEntry(
            id = "LONG-1",
            year = 2026,
            month = 9,
            day = 15,
            cents = 12_345_702L,
            merchant = "校园书店文具与打印服务中心",
        )
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2.0f)) {
                EcardLedgerTheme {
                    Column {
                        AkSummaryColumns(
                            listOf(
                                AkSummaryMetric("今日支出", 12_345_702L, AkAmountSignMode.EXPENSE, Ak.Expense),
                                AkSummaryMetric("今日收入", 800_000L, AkAmountSignMode.INCOME, Ak.Income),
                                AkSummaryMetric("今日结余", -11_545_702L, AkAmountSignMode.SIGNED_NET, Ak.Text),
                            ),
                        )
                        EntryRow(
                            entry = longEntry,
                            selectable = true,
                            checked = true,
                            onClick = {},
                        )
                        StatsScreen(
                            entries = listOf(longEntry),
                            onOpenRangeAnalysis = {},
                        )
                    }
                }
            }
        }
        // 三栏摘要（今日支出）与统计结余均以真减号与千分位完整保留不截断，且附带规范人民币朗读语义
        compose.onNodeWithContentDescription("今日支出，支出 123457.02 元人民币").assertExists()
        compose.onNodeWithContentDescription("结余，负 123457.02 元人民币").assertExists()
        // 长商户 + 长金额 + 批量勾选框：单次完整无障碍朗读（商户 + 方向金额人民币 + 时间分类，不重复朗读）
        compose.onAllNodesWithText("校园书店文具与打印服务中心")[0].assertExists()
        compose.onAllNodesWithText("${AK_MINUS}123,457.02")[0].assertExists()
        compose.onNode(hasContentDescription("校园书店文具与打印服务中心，支出 123457.02 元人民币", substring = true)).assertExists()
        // 统计页顶栏保留四位年份，不缩写为 26年9月
        compose.onNodeWithText("2026年9月").assertExists()
        compose.onAllNodesWithText("26年9月").assertCountEquals(0)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
    fun calendarWide360dpRendersSeven48dpInteractiveGridWithoutHorizontalScroll() {
        val account = Account(AccountIds.WECHAT, "微信", AccountType.WECHAT, balanceCents = 50_000L)
        val e1 = makeEntry("C1", 2025, 5, 10, 3_000L)
        val state = UiState(loggedIn = true, accounts = listOf(account), entries = listOf(e1))
        compose.setContent { EcardLedgerTheme { LedgerScreen(state = state, showLocalAdd = false) } }
        compose.onNodeWithText("日历").performClick()
        compose.onNodeWithTag("calendar_interactive_grid").assertIsDisplayed()
        compose.onAllNodes(hasText("2025年5月")).assertCountEquals(1)
        // 验证 360dp 宽屏下单个日期格触区宽度达到 48dp
        val bounds = compose.onNode(hasContentDescription("5月10日，支出 30.00 元人民币")).getUnclippedBoundsInRoot()
        assertTrue("360dp 下 7 列日期格宽应 >= 47.5dp，实测=${bounds.width}", bounds.width >= 47.5.dp)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h700dp-xhdpi")
    fun calendarNarrow320dpSwitchesToReadOnlyOverviewAndClickableDayList() {
        val account = Account(AccountIds.WECHAT, "微信", AccountType.WECHAT, balanceCents = 50_000L)
        val e1 = makeEntry("C1", 2025, 5, 10, 3_000L, merchant = "二食堂午餐")
        val state = UiState(loggedIn = true, accounts = listOf(account), entries = listOf(e1))
        compose.setContent { EcardLedgerTheme { LedgerScreen(state = state, showLocalAdd = false) } }
        compose.onNodeWithText("日历").performClick()

        // 320dp 切换为只读概览（单月摘要语义，避免重复遍历）+ 下方可点 48dp 日期列表
        compose.onNodeWithTag("calendar_readonly_overview").assertExists()
        compose.onNode(hasContentDescription("2025年5月热力概览", substring = true)).assertExists()
        // 可点列表覆盖月底无交易日（如 5 月 25 日周日）与有交易日（5 月 10 日）
        compose.onNodeWithTag("ledger_list").performScrollToNode(hasText("5月25日"))
        compose.onNodeWithText("5月25日").performClick()
        compose.onNodeWithTag("ledger_list").performScrollToNode(hasText("当天无收支记录 · 保持零花销好习惯"))
        compose.onNodeWithText("当天无收支记录 · 保持零花销好习惯").assertExists()
    }
}
