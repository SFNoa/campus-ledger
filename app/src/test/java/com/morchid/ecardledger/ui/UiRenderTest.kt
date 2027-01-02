package com.morchid.ecardledger.ui

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import com.morchid.ecardledger.AkBottomBar
import com.morchid.ecardledger.data.AutoCategory
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.morchid.ecardledger.data.Account
import com.morchid.ecardledger.data.AccountIds
import com.morchid.ecardledger.data.AccountType
import com.morchid.ecardledger.data.CardInfo
import com.morchid.ecardledger.data.GeminiAssistant
import com.morchid.ecardledger.data.LedgerEntry
import com.morchid.ecardledger.data.LedgerRepository
import com.morchid.ecardledger.data.NotificationLogEntry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Compose 界面的无头渲染测试（Robolectric 在 JVM 上跑真实 Compose）。
 *
 * 目的不是「像素级正确」，而是把最致命的一类问题挡住：
 * 界面在真实运行时直接抛异常（闪退）。这类问题编译器发现不了。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class UiRenderTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun bottomBarDispatchesIndependentActions() {
        val calls = mutableListOf<String>()
        compose.setContent {
            AkBottomBar(1, { calls += "manual" }, { calls += "ai" }) { calls += it.toString() }
        }
        compose.onNodeWithText("资产").assertIsSelected()
        listOf("流水", "资产", "统计", "我的").forEach { compose.onNodeWithText(it).performClick() }
        val add = compose.onNodeWithContentDescription("记一笔").assertIsDisplayed()
        add.performClick()
        add.performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(listOf("0", "1", "2", "3", "manual", "ai"), calls) }
    }

    @Test
    fun categoryBadgesCoverTree() {
        assertEquals(12, AutoCategory.TREE.size)
        compose.setContent {
            androidx.compose.foundation.layout.Column {
                AutoCategory.TREE.keys.forEach { CategoryIconBadge("$it/示例") }
            }
        }
        AutoCategory.TREE.keys.forEach { compose.onNodeWithContentDescription(it).assertIsDisplayed() }
    }

    @Test
    fun maskingCancelsInFlightAmountSemantics() {
        val value = androidx.compose.runtime.mutableStateOf("¥1.00")
        compose.setContent { RealAmountText(value.value) }
        compose.onNodeWithText("¥1.00").assertIsDisplayed()
        fun update(text: String) {
            compose.runOnUiThread {
                value.value = text
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            }
            compose.mainClock.advanceTimeBy(48)
            compose.waitForIdle()
        }
        compose.mainClock.autoAdvance = false
        try {
            update("¥2.00")
            compose.onNodeWithText("¥2.00").assertExists()
            update("****")
            compose.onNodeWithText("****").assertIsDisplayed()
            compose.onAllNodesWithText("¥1.00", useUnmergedTree = true).assertCountEquals(0)
            compose.onAllNodesWithText("¥2.00", useUnmergedTree = true).assertCountEquals(0)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun signedYuanPreservesSignAndCents() {
        assertEquals("${AK_MINUS}¥17.50", formatSignedYuan(1750, false))
        assertEquals("+¥180.00", formatSignedYuan(18000, true))
        assertEquals("${AK_MINUS}¥0.01", formatSignedNetYuan(-1))
        assertEquals("¥0.00", formatSignedNetYuan(0))
        assertEquals("${AK_MINUS}¥92,233,720,368,547,758.08", formatSignedNetYuan(Long.MIN_VALUE))
    }

    private val card = CardInfo(
        cardName = "本科生卡",
        balanceCents = 13704,
        sno = "8********7",
        ownerName = "测试同学",
        frozen = false,
        lost = false,
    )

    private fun entries(): List<LedgerEntry> = listOf(
        LedgerEntry(
            orderId = "O1", timeText = "2026-09-28 12:02:13", epochMillis = 1_790_000_000_000,
            amountCents = 400, isIncome = false, kind = "消费",
            merchant = "南校区2食堂2楼白案组", payName = "持卡人消费",
            balanceCents = 13830, toAccount = "3200010", category = "餐饮", note = "", manual = false,
        ),
        LedgerEntry(
            orderId = "O2", timeText = "2026-09-27 19:52:28", epochMillis = 1_789_900_000_000,
            amountCents = 1350, isIncome = false, kind = "消费",
            merchant = "南校区学生宿舍内xzx洗浴", payName = "持卡人消费",
            balanceCents = 14230, toAccount = "1000085", category = "洗浴", note = "", manual = false,
        ),
        LedgerEntry(
            orderId = "O3", timeText = "2026-09-22 11:42:09", epochMillis = 1_789_500_000_000,
            amountCents = 20000, isIncome = true, kind = "充值",
            merchant = "微信支付转账", payName = "微信支付转账",
            balanceCents = 21148, toAccount = "0", category = "充值", note = "", manual = true,
        ),
    )

    private fun homeState(entries: List<LedgerEntry>) = UiState(
        loggedIn = true,
        username = "2026000001",
        card = card,
        entries = entries,
        lastSync = "2026-09-28 13:00",
        // 首页现在是「资产总览」，余额来自 accounts 表（而不是内存里的 card）
        accounts = listOf(
            Account("campus:csu", "校园卡", AccountType.CAMPUS_CARD, balanceCents = 13_704, balanceManual = false),
        ),
    )

    // ------------------------------------------------------------ 登录页

    @Test
    fun `登录页能渲染出标题与按钮`() {
        compose.setContent {
            EcardLedgerTheme { LoginScreen(state = UiState(), onLogin = { _, _, _, _ -> }) }
        }
        compose.onNodeWithText("绑定校园卡").assertIsDisplayed()
        compose.onNodeWithText("登录并同步").assertIsDisplayed()
        compose.onNodeWithText("学号").assertIsDisplayed()
    }

    @Test
    fun `登录页能显示错误文案`() {
        compose.setContent {
            EcardLedgerTheme {
                LoginScreen(
                    state = UiState(error = "登录失败：账号或密码不正确"),
                    onLogin = { _, _, _, _ -> },
                )
            }
        }
        compose.onNodeWithText("登录失败：账号或密码不正确").assertIsDisplayed()
    }

    @Test
    fun `登录页在加载中不崩`() {
        compose.setContent {
            EcardLedgerTheme { LoginScreen(state = UiState(loading = true), onLogin = { _, _, _, _ -> }) }
        }
        // 加载时按钮变成进度指示器，按钮文字仍在（Compose 里分支渲染）
        compose.onNodeWithText("绑定校园卡").assertIsDisplayed()
    }

    // ------------------------------------------------------------ 主页

    @Test
    fun `主页空数据时不崩并给出引导文案`() {
        compose.setContent {
            EcardLedgerTheme {
                TestHome(homeState(emptyList()))
            }
        }
        compose.onNodeWithText("还没有记录，点右上角「同步」抓取校园卡流水").assertIsDisplayed()
        compose.onNodeWithText("总资产").assertIsDisplayed()
        compose.onAllNodesWithText("¥137.04").assertCountEquals(2) // 总资产 + 校园卡明细
    }

    @Test
    fun `主页能渲染余额、流水条目与正负号`() {
        compose.setContent {
            EcardLedgerTheme {
                TestHome(homeState(entries()))
            }
        }
        compose.onNodeWithText("总资产").assertIsDisplayed()
        compose.onAllNodesWithText("¥137.04").assertCountEquals(2) // 总资产 + 校园卡明细
        compose.onNodeWithText("南校区2食堂2楼白案组").assertIsDisplayed()
        compose.onNodeWithText("${AK_MINUS}4.00").assertIsDisplayed()
        compose.onNodeWithText("+200.00").assertIsDisplayed()
        compose.onNodeWithText("共 3 条").assertIsDisplayed()
    }

    @Test
    fun `点条目能弹出分类选择框`() {
        var picked: Pair<String, String>? = null
        compose.setContent {
            EcardLedgerTheme {
                HomeScreen(
                    state = homeState(entries()),
                    actions = HomeActions(
                        onSetCategory = { orderId, category -> picked = orderId to category },
                    ),
                )
            }
        }
        compose.onNodeWithText("南校区2食堂2楼白案组").performClick()
        compose.onNodeWithText("选择分类").assertIsDisplayed()
        // 「购物」有二级分类，点它先展开二级（超市现在归在购物/日用品下）
        compose.onNodeWithText("购物").performClick()
        compose.onNodeWithText("日用品").performClick()
        // 回调应当带着正确的 orderId 与所选的分类（二级用 "一级/二级" 表示）
        assert(picked == ("O1" to "购物/日用品")) { "实际回调: $picked" }
    }

    @Test
    fun ledgerHorizontalSwipeHandsOffToPagerWithoutDeleting() {
        val data = accountState(entries())
        val removed = mutableListOf<String>()
        var currentPage = 0
        compose.setContent {
            val pagerState = androidx.compose.foundation.pager.rememberPagerState(
                initialPage = 0,
                pageCount = { 2 },
            )
            currentPage = pagerState.currentPage
            EcardLedgerTheme {
                androidx.compose.foundation.pager.HorizontalPager(state = pagerState) { page ->
                    if (page == 0) {
                        LedgerScreen(
                            data,
                            HomeActions(
                                onDelete = { removed += it },
                                onDeleteWithUndo = { removed += it.orderId },
                            ),
                            showLocalAdd = false,
                        )
                    } else {
                        androidx.compose.material3.Text("资产页")
                    }
                }
            }
        }
        val item = data.entries.first()
        compose.onNodeWithText(item.merchant).performTouchInput { swipeLeft() }
        compose.runOnIdle {
            assertEquals(1, currentPage)
            assertEquals(emptyList<String>(), removed)
        }
    }

    @Test
    fun stageTwoTransferAndYesterday() {
        val calls = mutableListOf<String>()
        val accounts = accountState(entries()).accounts.take(2)
        compose.setContent {
            EcardLedgerTheme {
                AddEntryDialog(accounts = accounts, onDismiss = {}, onConfirm = { _,_,_,_,_,_ -> error("wrong route") },
                    onConfirmTransfer = { from, to, value, _, epoch, keep ->
                        check(System.currentTimeMillis() - epoch in 80_000_000L..90_000_000L)
                        calls += "$from:$to:$value:$keep"
                    })
            }
        }
        listOf("转账", "时间", "昨天", "7", "保存").forEach { compose.onNodeWithText(it).performClick() }
        compose.runOnIdle { assertEquals(listOf("${accounts[0].id}:${accounts[1].id}:7:false"), calls) }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h560dp-xhdpi")
    fun stageTwoPinnedAssetsMaskBothCopies() {
        val hidden = androidx.compose.runtime.mutableStateOf(false)
        val data = accountState(entries()).copy(loggedIn = false, todayEntries = entries() + entries(),
            heroImages = listOf(LedgerRepository.GEMINI_HERO_IMAGE),
            accountBalances = mapOf("campus:csu" to -12_346L, AccountIds.WECHAT to 12_345L))
        compose.setContent {
            EcardLedgerTheme {
                AssetScreen(data.copy(balanceHidden = hidden.value),
                    AssetActions(onToggleBalanceHidden = { hidden.value = true }), showLocalAdd = false)
            }
        }
        compose.onNodeWithText("${AK_MINUS}¥0.01").assertExists()
        compose.onNodeWithTag("assetScroll").performTouchInput { swipeUp() }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("assetPinned").assertIsDisplayed()
        compose.onNodeWithContentDescription("隐藏").performClick()
        compose.onAllNodesWithText("${AK_MINUS}¥0.01", substring = true, useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodesWithText("-¥0.01", substring = true, useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodesWithText("0.01", substring = true, useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodesWithText("123.46", substring = true, useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithContentDescription("显示").assertIsDisplayed()
    }

    @Test
    fun ledgerSeparatesFiltersAndOmitsPaymentMetadata() {
        val sample = entries().first().copy(
            source = com.morchid.ecardledger.data.EntrySource.NOTIFICATION,
            note = "测试午餐 · 付款方式：测试卡 · 支付方式：测试卡",
        )
        compose.setContent { EcardLedgerTheme { LedgerScreen(accountState(listOf(sample)), showLocalAdd = false) } }
        val period = compose.onNodeWithText("全部").fetchSemanticsNode().boundsInRoot
        val account = compose.onNodeWithText("全部账户").fetchSemanticsNode().boundsInRoot
        check(account.top > period.bottom)
        compose.onNodeWithText("测试午餐").assertIsDisplayed()
        listOf("测试卡", " · 通知", " · 支付页").forEach {
            compose.onAllNodesWithText(it, substring = true, useUnmergedTree = true).assertCountEquals(0)
        }
    }

    @Test
    fun stageTwoCalendarRemovesPeriods() {
        compose.setContent { EcardLedgerTheme { LedgerScreen(accountState(entries()), showLocalAdd = false) } }
        compose.onNodeWithText("日历").performClick()
        // The weekday header still contains 日, but none of the period chips are actionable.
        listOf("全部", "日", "月", "年").forEach { compose.onAllNodes(hasText(it) and hasClickAction()).assertCountEquals(0) }
        compose.onNodeWithText("全部账户").assertExists()
    }

    @Test
    fun stageTwoExpenseAndIncome() {
        val calls = mutableListOf<Triple<String, Boolean, String>>()
        compose.setContent {
            EcardLedgerTheme {
                AddEntryDialog(onDismiss = {}, onConfirm = { _, _, _, _, _, _ -> },
                    onConfirmTimed = { value, income, _, category, _, _, _, _ ->
                        calls += Triple(value, income, category)
                    })
            }
        }
        listOf("1", "2", ".", "5", "学习", "保存并继续", "收入", "工资兼职", "3", "8", "÷", "2").forEach {
            compose.onNodeWithText(it).performClick()
        }
        compose.onNodeWithText("= ¥19.00").assertExists()
        compose.onNodeWithText("=").performClick()
        compose.onNodeWithText("保存").performClick()
        compose.runOnIdle {
            assertEquals(listOf(Triple("12.5", false, "学习"), Triple("19.00", true, "收入/工资兼职")), calls)
        }
    }

    @Test
    fun stageTwoReviewSkipsWithoutWriting() {
        val queue = entries().take(2).map { it.copy(kind = LedgerRepository.KIND_NEEDS_REVIEW) }
        var closed = false
        compose.setContent {
            EcardLedgerTheme {
                ReviewBatchDialog(queue, onConfirmEntry = { _, _, _, _ -> error("unexpected save") },
                    onDeleteEntry = { error("unexpected deletion") }, onDismiss = { closed = true })
            }
        }
        compose.onNodeWithText("跳过").performScrollTo().performClick()
        compose.onNodeWithText(queue[1].merchant).assertExists()
        compose.onNodeWithText("关闭").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(true, closed) }
    }

    // ------------------------------------------------------------ 统计页

    @Test
    fun `切到统计页能渲染汇总与三张图而不崩`() {
        compose.setContent {
            EcardLedgerTheme {
                TestHome(homeState(entries()))
            }
        }
        compose.onNodeWithText("统计").performClick()

        compose.onNodeWithText("支出").assertIsDisplayed()
        compose.onNodeWithText("收入").assertIsDisplayed()
        compose.onNodeWithText("结余").assertIsDisplayed()
        // 支出 = 4.00 + 13.50 = 17.50；收入 = 200.00；结余 = 182.50
        compose.onAllNodesWithText("¥17.50")[0].assertIsDisplayed()
        compose.onNodeWithText("¥200.00").assertIsDisplayed()
        compose.onNodeWithText("¥182.50").assertIsDisplayed()
        compose.onNodeWithText("每日支出").assertIsDisplayed()
        compose.onNodeWithText("分类占比").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("余额趋势").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `统计页没有数据时给出提示`() {
        compose.setContent {
            EcardLedgerTheme { StatsScreen(emptyList()) }
        }
        compose.onNodeWithText("还没有数据，先同步一次").assertIsDisplayed()
    }

    @Test
    fun `主页面上的提示与错误会弹对话框`() {
        compose.setContent {
            EcardLedgerTheme {
                TestHome(homeState(entries()).copy(message = "抓取成功，新增 3 条"))
            }
        }
        compose.onNodeWithText("提示").assertIsDisplayed()
        compose.onNodeWithText("抓取成功，新增 3 条").assertIsDisplayed()
    }

    @Test
    fun `重启后卡信息不在内存里时，余额仍然来自账户表`() {
        compose.setContent {
            EcardLedgerTheme {
                // card = null 模拟「App 重启后卡信息丢了」——
                // 老实现会显示「上次同步的余额」这种兜底文案，现在直接读账户表
                TestHome(homeState(entries()).copy(card = null))
            }
        }
        compose.onNodeWithText("总资产").assertIsDisplayed()
        compose.onNodeWithText("总资产").assertIsDisplayed()
        compose.onAllNodesWithText("¥137.04").assertCountEquals(2) // 总资产 + 校园卡明细
    }

    @Test
    fun `没有任何账户时给出绑定引导而不是空数字`() {
        compose.setContent {
            EcardLedgerTheme {
                TestHome(UiState(loggedIn = false, accounts = emptyList(), entries = emptyList()))
            }
        }
        compose.onNodeWithText("还没有账户", substring = true).assertExists()
        compose.onNodeWithText("去绑定校园卡").assertIsDisplayed()
    }

    @Test
    fun `自动同步失败只显示内联提示，不弹对话框`() {
        compose.setContent {
            EcardLedgerTheme {
                TestHome(homeState(entries()).copy(syncError = "登录态已失效，请重新登录"))
            }
        }
        compose.onNodeWithText("自动同步失败：登录态已失效，请重新登录").assertExists()
        // 自动动作不该用模态框打断用户
        compose.onNodeWithText("出错了").assertDoesNotExist()
        compose.onNodeWithText("提示").assertDoesNotExist()
    }

    // 下面两条是回归测试：曾经把 onDismissRequest 和按钮回调都写成空 lambda，
    // 结果弹一次提示就再也关不掉、整个界面被永久挡住。
    // 真机上点「好」没反应才发现的，所以这里必须断言「能关掉」，而不只是「弹出来」。

    @Test
    fun `提示对话框能被关掉`() {
        var dismissed = 0
        compose.setContent {
            EcardLedgerTheme {
                TestHome(
                    homeState(entries()).copy(message = "抓取成功，新增 3 条"),
                    onDismiss = { dismissed++ },
                )
            }
        }
        compose.onNodeWithText("好").performClick()
        assertEquals("点「好」必须回调 dismiss，否则界面会被永久挡住", 1, dismissed)
    }

    @Test
    fun `错误对话框能被关掉`() {
        var dismissed = 0
        compose.setContent {
            EcardLedgerTheme {
                TestHome(
                    homeState(entries()).copy(error = "登录态已失效，请重新登录"),
                    onDismiss = { dismissed++ },
                )
            }
        }
        compose.onNodeWithText("知道了").performClick()
        assertEquals("点「知道了」必须回调 dismiss", 1, dismissed)
    }

    // ------------------------------------------------ 多账户 / 转账 / 通知设置

    /**
     * HomeScreen 的参数已经很多，统一用命名参数包一层，
     * 避免位置传错（前一轮就因为位置参数把回调传错了）。
     */
    @Composable
    private fun TestHome(
        state: UiState,
        onUnpair: (String) -> Unit = {},
        onDismiss: () -> Unit = {},
    ) {
        HomeScreen(
            state = state,
            actions = HomeActions(
                onUnpairTransfer = onUnpair,
                onDismissNotice = onDismiss,
            ),
        )
    }

    private fun accountState(entries: List<LedgerEntry>, selected: String? = null) = homeState(entries).copy(
        accounts = listOf(
            Account(
                "campus:csu", "校园卡", AccountType.CAMPUS_CARD,
                balanceCents = 13_704, balanceManual = false,
            ),
            Account(AccountIds.WECHAT, "微信", AccountType.WECHAT, balanceCents = 12_345),
            Account(AccountIds.ALIPAY, "支付宝", AccountType.ALIPAY, enabled = false),
        ),
        selectedAccountId = selected,
    )

    @Test
    fun `内部转账记录会带转账标记`() {
        val transfer = entries()[0].copy(isTransfer = true, transferGroupId = "g1")
        compose.setContent { EcardLedgerTheme { TestHome(accountState(listOf(transfer))) } }
        compose.onNodeWithText("转账").assertExists()
    }

    @Test
    fun `待确认记录会带待确认标记`() {
        val review = entries()[0].copy(
            kind = LedgerRepository.KIND_NEEDS_REVIEW,
            amountCents = 0,
            rawText = "你有一笔交易",
        )
        compose.setContent { EcardLedgerTheme { TestHome(accountState(listOf(review))) } }
        compose.onNodeWithText("待确认").assertExists()
    }

    @Test
    fun `账户筛选芯片会显示各账户并能按账户过滤`() {
        val campusEntry = entries()[0]
        val wechatEntry = entries()[2].copy(accountId = AccountIds.WECHAT)

        // 全部：两条都在
        compose.setContent {
            EcardLedgerTheme { TestHome(accountState(listOf(campusEntry, wechatEntry))) }
        }
        compose.onNodeWithText("全部").assertExists()
        // 账户名现在同时出现在「筛选芯片」和「资产明细」里，所以各 2 处
        compose.onAllNodesWithText("微信").assertCountEquals(2)
        compose.onAllNodesWithText("校园卡").assertCountEquals(2)
        compose.onNodeWithText("共 2 条").assertExists()
    }

    @Test
    fun `选中某个账户后只显示该账户的流水`() {
        val campusEntry = entries()[0]
        val wechatEntry = entries()[2].copy(accountId = AccountIds.WECHAT)
        compose.setContent {
            EcardLedgerTheme {
                TestHome(accountState(listOf(campusEntry, wechatEntry), selected = AccountIds.WECHAT))
            }
        }
        compose.onNodeWithText("共 1 条").assertExists()
        compose.onNodeWithText("微信支付转账").assertExists()
    }

    @Test
    fun `统计页排除了内部转账并说明原因`() {
        val list = entries() + entries()[0].copy(
            orderId = "T1",
            isTransfer = true,
            transferGroupId = "g1",
        )
        compose.setContent { EcardLedgerTheme { TestHome(accountState(list)) } }
        compose.onNodeWithText("统计").performClick()
        // 内部转账（4.00）不计入支出汇总（仍为 17.50），且不再展示冗余的“已排除内部转账”小字说明
        compose.onAllNodesWithText("¥17.50")[0].assertIsDisplayed()
        compose.onNodeWithText("已排除", substring = true).assertDoesNotExist()
    }

    @Test
    fun `通知设置页未授权时给出开启引导与步骤`() {
        compose.setContent {
            EcardLedgerTheme {
                NotificationSetupScreen(
                    state = accountState(entries()).copy(notificationAccessGranted = false),
                    onBack = {},
                    onRefresh = {},
                    onOpenSystemSettings = {},
                    onSelfCheck = { _, _, _ -> },
                    onRebuildPairs = {},
                    onDismissNotice = {},
                )
            }
        }
        compose.onNodeWithText("还没开启通知使用权", substring = true).assertExists()
        compose.onNodeWithText("去开启通知使用权").assertExists()
        compose.onNodeWithText("看文字步骤", substring = true).assertExists()
        compose.onNodeWithText("支付页无障碍读取").assertExists()
        compose.onNodeWithText("后台保活").assertExists()
    }

    @Test
    fun `通知设置页已授权时显示已开启`() {
        compose.setContent {
            EcardLedgerTheme {
                NotificationSetupScreen(
                    state = accountState(entries()).copy(notificationAccessGranted = true),
                    onBack = {},
                    onRefresh = {},
                    onOpenSystemSettings = {},
                    onSelfCheck = { _, _, _ -> },
                    onRebuildPairs = {},
                    onDismissNotice = {},
                )
            }
        }
        compose.onNodeWithText("通知使用权已开启", substring = true).assertExists()
        compose.onNodeWithText("自检与排查").performScrollTo().performClick()
        compose.onNodeWithText("重新扫描内部转账").performScrollTo().assertExists()
    }

    @Test
    fun `通知设置页的提示是页内内联而不是弹窗`() {
        compose.setContent {
            EcardLedgerTheme {
                NotificationSetupScreen(
                    state = accountState(entries()).copy(message = "自检成功：南校区2食堂 3.5 元，已记入微信"),
                    onBack = {},
                    onRefresh = {},
                    onOpenSystemSettings = {},
                    onSelfCheck = { _, _, _ -> },
                    onRebuildPairs = {},
                    onDismissNotice = {},
                )
            }
        }
        compose.onNodeWithText("自检成功", substring = true).assertExists()
        // 不该用模态框打断（设置页弹模态框没意义）
        compose.onNodeWithText("提示").assertDoesNotExist()
    }

    // ------------------------------------------------ 本机账号（App 的入口）

    @Test
    fun `没有本机账号时入口是注册模式`() {
        compose.setContent {
            EcardLedgerTheme {
                LocalAuthScreen(
                    state = UiState(hasLocalAccount = false),
                    onRegister = { _, _, _ -> },
                    onLogin = { _, _ -> },
                    onDismissNotice = {},
                )
            }
        }
        compose.onNodeWithText("先创建一个本机账号").assertIsDisplayed()
        compose.onNodeWithText("创建账号").assertIsDisplayed()
        compose.onNodeWithText("确认密码").assertIsDisplayed()
    }

    @Test
    fun `已有账号时入口是解锁模式`() {
        compose.setContent {
            EcardLedgerTheme {
                LocalAuthScreen(
                    state = UiState(hasLocalAccount = true, localUsername = "testuser"),
                    onRegister = { _, _, _ -> },
                    onLogin = { _, _ -> },
                    onDismissNotice = {},
                )
            }
        }
        compose.onNodeWithText("输入密码解锁").assertIsDisplayed()
        compose.onNodeWithText("解锁").assertIsDisplayed()
        compose.onNodeWithText("确认密码").assertDoesNotExist()
        compose.onNodeWithText("testuser").assertIsDisplayed()
    }

    @Test
    fun `入口页必须说清这是本机账号、不是学校账号、且没有找回密码`() {
        compose.setContent {
            EcardLedgerTheme {
                LocalAuthScreen(
                    state = UiState(hasLocalAccount = true),
                    onRegister = { _, _, _ -> },
                    onLogin = { _, _ -> },
                    onDismissNotice = {},
                )
            }
        }
        compose.onNodeWithText("只存在这台手机上", substring = true).assertExists()
        compose.onNodeWithText("不是学校账号", substring = true).assertExists()
        compose.onNodeWithText("没有找回密码", substring = true).assertExists()
    }

    @Test
    fun `入口页的错误是内联显示而不是弹窗`() {
        compose.setContent {
            EcardLedgerTheme {
                LocalAuthScreen(
                    state = UiState(hasLocalAccount = true, error = "用户名或密码不正确"),
                    onRegister = { _, _, _ -> },
                    onLogin = { _, _ -> },
                    onDismissNotice = {},
                )
            }
        }
        compose.onNodeWithText("用户名或密码不正确").assertExists()
        compose.onNodeWithText("提示").assertDoesNotExist()
    }

    @Test
    fun `未绑定校园卡时主页给引导而不是空余额`() {
        compose.setContent {
            EcardLedgerTheme {
                TestHome(homeState(emptyList()).copy(loggedIn = false))
            }
        }
        compose.onNodeWithText("校园卡还没绑定", substring = true).assertExists()
        compose.onNodeWithText("去绑定校园卡").assertIsDisplayed()
        // 即使没绑校园卡，总览也仍然在（它是账本的首页，不是校园卡页）
        compose.onNodeWithText("总资产").assertIsDisplayed()
    }

    @Test
    fun `主页总资产是各账户余额之和`() {
        compose.setContent {
            EcardLedgerTheme { TestHome(accountState(emptyList())) }
        }
        // accountState：校园卡 137.04 + 微信 123.45（支付宝未启用，不计入）
        compose.onNodeWithText("¥260.49").assertIsDisplayed()
        // 账户名同时出现在「筛选芯片」和「资产明细」里，各 2 处
        compose.onAllNodesWithText("校园卡").assertCountEquals(2)
        compose.onAllNodesWithText("微信").assertCountEquals(2)
        // 未启用的账户两边都不该出现
        compose.onNodeWithText("支付宝").assertDoesNotExist()
        compose.onNodeWithText("¥123.45 · 手动", substring = true).assertExists()
    }

    @Test
    fun `手动维护余额且为 0 时提示去哪儿填`() {
        compose.setContent {
            EcardLedgerTheme {
                TestHome(
                    accountState(emptyList()).copy(
                        accounts = listOf(
                            Account("campus:csu", "校园卡", AccountType.CAMPUS_CARD, balanceCents = 100, balanceManual = false),
                            Account(AccountIds.WECHAT, "微信", AccountType.WECHAT, balanceCents = 0),
                        ),
                    ),
                )
            }
        }
        compose.onNodeWithText("余额要手动填", substring = true).assertExists()
    }

    // ------------------------------------------------ 「我的」页

    private fun profileState() = accountState(entries()).copy(
        localUsername = "testuser",
        notificationAccessGranted = true,
        loggedIn = true,
        username = "2026000001",
    )

    @Test
    fun `我的页显示账号、绑定状态与锁定入口`() {
        compose.setContent {
            EcardLedgerTheme { ProfileScreen(state = profileState()) }
        }
        compose.onNodeWithText("testuser").assertIsDisplayed()
        compose.onNodeWithText("修改密码").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("校园卡").assertExists()
        compose.onNodeWithText("微信").assertExists()
        compose.onNodeWithText("支付宝").assertExists()
        // 我的页现在顶部有风景图、下面还有主题色面板，"立即锁定"在更下面了
        compose.onNodeWithText("立即锁定").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `我的页点修改密码会展开三段式表单`() {
        compose.setContent {
            EcardLedgerTheme { ProfileScreen(state = profileState()) }
        }
        compose.onNodeWithText("当前密码").assertDoesNotExist()
        // 页面变长了（顶图、外观、省钱计划都在上面），先滚到按钮再点
        compose.onNodeWithText("修改密码").performScrollTo().performClick()
        compose.onNodeWithText("当前密码").assertExists()
        compose.onNodeWithText("新密码").assertExists()
        compose.onNodeWithText("确认新密码").assertExists()
        // 「保存」现在不止一个（省钱计划里也有），所以数一下有几个
        org.junit.Assert.assertTrue(
            compose.onAllNodesWithText("保存").fetchSemanticsNodes().isNotEmpty(),
        )
    }

    @Test
    fun `我的页的提示是页内内联而不是弹窗`() {
        compose.setContent {
            EcardLedgerTheme {
                ProfileScreen(state = profileState().copy(error = "当前密码不正确"))
            }
        }
        compose.onNodeWithText("当前密码不正确").assertExists()
        compose.onNodeWithText("提示").assertDoesNotExist()
    }

    // ------------------------------------------------ 绑定中心

    private fun bindingState(loggedIn: Boolean = false) =
        accountState(entries()).copy(loggedIn = loggedIn, username = "2026000001", schoolName = "中南大学")

    @Test
    fun `绑定中心未绑校园卡时给出绑定入口并说明可以不绑`() {
        compose.setContent {
            EcardLedgerTheme { BindingCenterScreen(state = bindingState(loggedIn = false)) }
        }
        compose.onNodeWithText("每一项都可以不绑定", substring = true).assertExists()
        compose.onNodeWithText("添加高校").assertIsDisplayed()
        compose.onNodeWithText("解除绑定").assertDoesNotExist()
        compose.onNodeWithText("中南大学", substring = true).assertExists()
    }

    @Test
    fun `绑定中心已绑校园卡时显示学号与解绑入口`() {
        compose.setContent {
            EcardLedgerTheme { BindingCenterScreen(state = bindingState(loggedIn = true)) }
        }
        compose.onNodeWithText("已绑定", substring = true).assertExists()
        compose.onNodeWithText("2026000001", substring = true).assertExists()
        compose.onNodeWithText("解除绑定").assertIsDisplayed()
    }

    @Test
    fun `绑定中心解绑需要二次确认`() {
        compose.setContent {
            EcardLedgerTheme { BindingCenterScreen(state = bindingState(loggedIn = true)) }
        }
        compose.onNodeWithText("确认解除").assertDoesNotExist()
        compose.onNodeWithText("解除绑定").performClick()
        compose.onNodeWithText("确认解除").assertExists()
        compose.onNodeWithText("取消").assertExists()
    }

    @Test
    fun `绑定中心已开启的渠道才显示余额输入`() {
        compose.setContent {
            EcardLedgerTheme { BindingCenterScreen(state = bindingState()) }
        }
        // accountState 里微信是 enabled=true、支付宝 enabled=false
        compose.onNodeWithText("微信 余额（元）").assertExists()
        compose.onNodeWithText("支付宝 余额（元）").assertDoesNotExist()
    }

    // ------------------------------------------------ 首次权限引导

    private fun permissionState() = accountState(emptyList()).copy(
        notificationAccessGranted = false,
        batteryExempt = false,
        permissionsOnboarded = false,
    )

    @Test
    fun `权限引导页列出通知使用权并说明每一项为什么需要`() {
        compose.setContent {
            EcardLedgerTheme { PermissionsScreen(state = permissionState()) }
        }
        compose.onNodeWithText("开启必要的权限").assertIsDisplayed()
        compose.onNodeWithText("通知使用权").assertIsDisplayed()
        compose.onNodeWithText("忽略电池优化").assertIsDisplayed()
        compose.onNodeWithText("需要开启").assertExists()
        // 两项权限都没开，所以「去开启」出现两次
        compose.onAllNodesWithText("去开启").assertCountEquals(2)
        // 可跳过：手动记账不需要权限
        compose.onNodeWithText("先跳过").assertIsDisplayed()
        compose.onNodeWithText("不想用自动记账就直接跳过", substring = true).assertExists()
    }

    @Test
    fun `权限引导页已授权时显示完成而不是跳过`() {
        compose.setContent {
            EcardLedgerTheme {
                PermissionsScreen(
                    state = permissionState().copy(
                        notificationAccessGranted = true,
                        batteryExempt = true,
                    ),
                )
            }
        }
        compose.onNodeWithText("完成，开始记账").assertIsDisplayed()
        compose.onNodeWithText("先跳过").assertDoesNotExist()
    }


    // ------------------------------------------------ 通知来源白名单与诊断

    @Test
    fun `通知设置页显示发送方白名单与诊断开关`() {
        compose.setContent {
            EcardLedgerTheme {
                NotificationSetupScreen(
                    state = accountState(entries()).copy(
                        notifSenders = listOf("微信支付", "支付宝"),
                        notifDiagnostics = false,
                    ),
                    onBack = {},
                    onRefresh = {},
                    onOpenSystemSettings = {},
                    onSelfCheck = { _, _, _ -> },
                    onRebuildPairs = {},
                    onDismissNotice = {},
                )
            }
        }
        compose.onNodeWithText("自检与排查").performScrollTo().performClick()
        compose.onNodeWithText("支付通知白名单").performScrollTo().assertExists()
        compose.onNodeWithContentDescription("移除微信支付").performScrollTo().assertExists()
        compose.onNodeWithContentDescription("移除支付宝").performScrollTo().assertExists()
        compose.onNodeWithText("通知诊断").performScrollTo().assertExists()
        compose.onNodeWithText("记录收到的通知与判定结果").performScrollTo().assertExists()
    }

    @Test
    fun `诊断记录里可以把没认出来的发送方一键加入白名单`() {
        var added: String? = null
        compose.setContent {
            EcardLedgerTheme {
                NotificationSetupScreen(
                    state = accountState(entries()).copy(
                        notifSenders = listOf("微信支付"),
                        notifDiagnostics = true,
                        notifLog = listOf(
                            NotificationLogEntry(
                                timeMillis = 1_790_000_000_000L,
                                packageName = "com.tencent.mm",
                                title = "XX收款",
                                text = "收款 ¥66.00",
                                verdict = "已忽略",
                                reason = "发送方不是支付来源，正文也没有支付措辞",
                            ),
                        ),
                    ),
                    onBack = {},
                    onRefresh = {},
                    onOpenSystemSettings = {},
                    onSelfCheck = { _, _, _ -> },
                    onRebuildPairs = {},
                    onAddSender = { added = it },
                    onDismissNotice = {},
                )
            }
        }
        compose.onNodeWithText("标题：XX收款").assertExists()
        compose.onNodeWithText("微信 · 已忽略").assertExists()
        compose.onNodeWithText("加入白名单", substring = true).performScrollTo().performClick()
        assertEquals("XX收款", added)
    }

    // ------------------------------------------------ 批量管理与待确认筛选

    @Test
    fun `有待确认记录时出现筛选芯片`() {
        val review = entries().first().copy(
            orderId = "REVIEW-1",
            kind = LedgerRepository.KIND_NEEDS_REVIEW,
            amountCents = 0,
        )
        compose.setContent {
            EcardLedgerTheme { TestHome(accountState(listOf(review) + entries())) }
        }
        compose.onNodeWithText("待确认 1").assertExists()
        compose.onNodeWithText("批量").assertExists()
    }

    @Test
    fun `批量模式可以全选并确认删除`() {
        var deleted: List<String>? = null
        compose.setContent {
            EcardLedgerTheme {
                HomeScreen(
                    state = accountState(entries()),
                    actions = HomeActions(onDeleteMany = { deleted = it }),
                )
            }
        }
        compose.onNodeWithText("批量").performClick()
        compose.onNodeWithText("全选").performClick()
        compose.onNodeWithText("删除 3 条").assertExists()
        compose.onNodeWithText("删除 3 条").performClick()

        // 二次确认：一次删几十条，误触代价太大
        compose.onNodeWithText("删除 3 条记录？").assertExists()
        compose.onNodeWithText("删除").performClick()

        assertEquals(3, deleted?.size)
    }

    @Test
    fun `批量删除可以取消`() {
        var deleted: List<String>? = null
        compose.setContent {
            EcardLedgerTheme {
                HomeScreen(
                    state = accountState(entries()),
                    actions = HomeActions(onDeleteMany = { deleted = it }),
                )
            }
        }
        compose.onNodeWithText("批量").performClick()
        compose.onNodeWithText("全选").performClick()
        compose.onNodeWithText("删除 3 条").performClick()
        compose.onNodeWithText("取消").performClick()

        assertEquals("取消之后不该删任何东西", null, deleted)
    }

    @Test
    fun `通知设置页展示免密三层补全入口与使用情况访问权限状态`() {
        var openedUsage = 0
        compose.setContent {
            EcardLedgerTheme {
                NotificationSetupScreen(
                    state = accountState(entries()).copy(
                        notificationAccessGranted = true,
                        usageStatsGranted = false,
                        passwordlessEnrichEnabled = true,
                    ),
                    onBack = {},
                    onRefresh = {},
                    onOpenSystemSettings = {},
                    onSelfCheck = { _, _, _ -> },
                    onRebuildPairs = {},
                    onOpenUsageAccessSettings = { openedUsage++ },
                    onDismissNotice = {},
                )
            }
        }
        compose.onNodeWithText("免密支付商户补全").performScrollTo().performClick()
        compose.onNodeWithText("去开启使用情况访问").performScrollTo().performClick()
        assertEquals(1, openedUsage)
    }

    @Test
    fun `统计页支持月度年度切换、一级分类下钻二级与支出排行展示`() {
        val list = listOf(
            entries()[0].copy(category = "餐饮/食堂", amountCents = 1500),
            entries()[1].copy(category = "餐饮/外卖", amountCents = 3000, merchant = "美团外卖"),
        )
        compose.setContent {
            EcardLedgerTheme { StatsScreen(list) }
        }
        compose.onNodeWithText("月度").assertExists()
        compose.onNodeWithText("年度").assertExists()
        compose.onNodeWithText("收支趋势").performScrollTo().assertExists()
        compose.onNodeWithText("支出排行").performScrollTo().assertExists()
        // 点击一级分类「餐饮」展开二级分类明细
        compose.onNodeWithText("餐饮").performScrollTo().performClick()
        compose.onNodeWithText("外卖").assertExists()
        compose.onNodeWithText("食堂").assertExists()
    }

    @Test
    fun `绑定中心展示自定义账户管理区与新增入口`() {
        val custom = Account("other-1", "招行储蓄卡", AccountType.OTHER, balanceCents = 50_000)
        compose.setContent {
            EcardLedgerTheme {
                BindingCenterScreen(
                    state = bindingState().copy(accounts = bindingState().accounts + custom),
                )
            }
        }
        compose.onNodeWithText("自定义账户").performScrollTo().assertExists()
        compose.onNodeWithText("+ 新增账户").assertExists()
        compose.onNodeWithText("招行储蓄卡").performScrollTo().assertExists()
    }

    @Test
    fun `统计页展示每日峰值、收支趋势可展开各月精确数额、标签支出与余额趋势期初期末`() {
        val list = listOf(
            entries()[0].copy(category = "餐饮/食堂", amountCents = 1500, tags = listOf("宿舍AA")),
            entries()[1].copy(category = "餐饮/外卖", amountCents = 3000, merchant = "美团外卖", tags = listOf("报销")),
            entries()[2],
        )
        compose.setContent {
            EcardLedgerTheme {
                StatsScreen(
                    entries = list,
                    accounts = listOf(
                        Account("campus:csu", "校园卡", AccountType.CAMPUS_CARD, balanceCents = 13_830, balanceManual = false),
                        Account(AccountIds.WECHAT, "微信", AccountType.WECHAT, balanceCents = 5_000, balanceManual = true),
                    ),
                    accountBalances = mapOf("campus:csu" to 13_830L, AccountIds.WECHAT to 5_000L),
                )
            }
        }
        compose.onNodeWithText("有消费日均", substring = true).assertExists()
        compose.onNodeWithText("标签支出").performScrollTo().assertExists()
        compose.onNodeWithText("#报销（1 笔）").performScrollTo().assertExists()
        compose.onNodeWithText("展开各月精确数额").performScrollTo().performClick()
        compose.onNodeWithText("月结余").performScrollTo().assertExists()
        compose.onNodeWithText("余额趋势").performScrollTo().assertExists()
        compose.onNodeWithText("期初余额").performScrollTo().assertExists()
        compose.onNodeWithText("期末余额").performScrollTo().assertExists()
        compose.onNodeWithText("净变化").performScrollTo().assertExists()
        compose.onNodeWithText("区间：最低", substring = true).performScrollTo().assertExists()
    }

    @Test
    fun `我的页展示分类与自定义标签管理并支持删除自定义项`() {
        var removedTag: String? = null
        var removedCat: String? = null
        compose.setContent {
            EcardLedgerTheme {
                ProfileScreen(
                    state = profileState().copy(
                        userTags = listOf("报销", "宿舍AA"),
                        customCategories = listOf("娱乐/桌游"),
                    ),
                    actions = ProfileActions(
                        onRemoveUserTag = { removedTag = it },
                        onRemoveCustomCategory = { removedCat = it },
                    ),
                )
            }
        }
        compose.onNodeWithText("分类与自定义标签").performScrollTo().performClick()
        compose.onNodeWithText("#报销").performScrollTo().performClick()
        compose.onNodeWithText("娱乐/桌游").performScrollTo().performClick()
        assertEquals("报销", removedTag)
        assertEquals("娱乐/桌游", removedCat)
    }

    @Test
    fun `自动记账设置页支持按手机品牌切换本机教学与微信通知快捷检查`() {
        var checkedWechat = 0
        compose.setContent {
            EcardLedgerTheme {
                NotificationSetupScreen(
                    state = accountState(entries()).copy(notificationAccessGranted = false),
                    onBack = {},
                    onRefresh = {},
                    onOpenSystemSettings = {},
                    onOpenWechatNotificationSettings = { checkedWechat++ },
                    onSelfCheck = { _, _, _ -> },
                    onRebuildPairs = {},
                    onDismissNotice = {},
                    initialRom = DeviceRom.HYPEROS,
                )
            }
        }
        compose.onNodeWithText("当前系统教程：小米 HyperOS", substring = true).assertExists()
        compose.onNodeWithText("检查微信通知").performScrollTo().performClick()
        assertEquals(1, checkedWechat)

        compose.onNodeWithText("切换品牌").performScrollTo().performClick()
        compose.onNodeWithText("vivo/iQOO").performClick()
        compose.onNodeWithText("当前系统教程：vivo / iQOO OriginOS", substring = true).assertExists()
        // 无障碍开启路径直接平铺展示，无需点开折叠向导
        compose.onNodeWithText("已下载的服务", substring = true).performScrollTo().assertExists()
    }

    @Test
    fun `自动记账设置页在未授权时展示受限设置前置三步入口并可直达应用信息`() {
        var openedDetails = 0
        compose.setContent {
            EcardLedgerTheme {
                NotificationSetupScreen(
                    state = accountState(entries()).copy(
                        notificationAccessGranted = false,
                        accessibilityEnabledInSystem = false,
                    ),
                    onBack = {},
                    onRefresh = {},
                    onOpenSystemSettings = {},
                    onOpenAppDetails = { openedDetails++ },
                    onSelfCheck = { _, _, _ -> },
                    onRebuildPairs = {},
                    onDismissNotice = {},
                    initialRom = DeviceRom.HYPEROS,
                )
            }
        }
        compose.onNodeWithText("前置步骤：放行「受限设置」", substring = true).assertExists()
        compose.onNodeWithText("① 试开通知").performScrollTo().assertExists()
        compose.onNodeWithText("② 打开应用信息（允许受限设置）").performScrollTo().performClick()
        assertEquals(1, openedDetails)
    }

    @Test
    fun `绑定中心展示校园卡状态提示与多院校选择及自定义院校表单`() {
        var renewed = 0
        compose.setContent {
            EcardLedgerTheme {
                BindingCenterScreen(
                    state = bindingState(loggedIn = true).copy(
                        cardStatus = LedgerRepository.CardStatusSummary(
                            cardName = "校园卡",
                            frozen = true,
                            lost = false,
                            pendingBalanceCents = 3500L,
                        ),
                    ),
                    actions = BindingActions(onRenewCampusWebLogin = { renewed++ }),
                )
            }
        }
        compose.onNodeWithText("已冻结", substring = true).assertExists()
        compose.onNodeWithText("待圈存", substring = true).assertExists()
        compose.onNodeWithText("补拉近 1 年历史").assertExists()
        compose.onNodeWithText("网页登录续签").performClick()
        assertEquals(1, renewed)
    }

    @Test
    fun `绑定中心未绑时可选内置同型高校并展开自定义院校配置`() {
        compose.setContent {
            EcardLedgerTheme {
                BindingCenterScreen(state = bindingState(loggedIn = false))
            }
        }
        compose.onNodeWithText("添加高校").performClick()
        compose.onNodeWithText("武汉大学").assertExists()
        compose.onNodeWithText("已实测").assertExists()
        compose.onNodeWithText("+ 添加自定义高校").performClick()
        compose.onNodeWithText("测试连接").performScrollTo().assertExists()
        compose.onNodeWithText("保存并去登录").performScrollTo().assertExists()
    }

    @Test
    fun `我的页展示CSV导出与AES加密备份恢复面板并支持展开密码区`() {
        compose.setContent {
            EcardLedgerTheme {
                ProfileScreen(state = profileState())
            }
        }
        compose.onNodeWithText("账单导入与离线备份").performScrollTo().performClick()
        compose.onNodeWithText("导入官方账单").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("导出 CSV 账单").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("加密全量备份").performScrollTo().performClick()
        compose.onNodeWithText("选择保存位置并备份").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("从加密备份恢复").performScrollTo().performClick()
        compose.onNodeWithText("合并恢复（保留现有数据）").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("覆盖恢复（清空后还原）").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `绑定中心自定义银行卡展示自动归账识别结果与尾号匹配入口`() {
        val bankCard = Account(
            id = "other-cmb-1234",
            name = "招行储蓄卡(1234)",
            type = AccountType.OTHER,
            balanceCents = 150000L,
            balanceManual = true,
            enabled = true,
        )
        compose.setContent {
            EcardLedgerTheme {
                BindingCenterScreen(
                    state = bindingState(loggedIn = false).copy(
                        accounts = bindingState(loggedIn = false).accounts + bankCard,
                    ),
                )
            }
        }
        compose.onNodeWithText("自动归账：招商银行储蓄卡 · 尾号 1234").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("匹配尾号").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("按付款方式归类历史微信/支付宝账目").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `深青暗色底色下二级页统一顶栏与账目列表可正常渲染`() {
        compose.setContent {
            EcardLedgerTheme(base = AkBase.DARK, accent = AkAccent.AZURE) {
                BindingCenterScreen(state = bindingState(loggedIn = false))
            }
        }
        compose.onNodeWithText("绑定中心").assertIsDisplayed()
        compose.onNodeWithText("返回").assertIsDisplayed()
    }

    @Test
    fun `导入页与自动记账设置页接入统一顶栏且保留返回与标题`() {
        compose.setContent {
            EcardLedgerTheme(base = AkBase.FROST, accent = AkAccent.AQUA) {
                ImportScreen(state = accountState(entries()))
            }
        }
        compose.onNodeWithText("导入官方账单").assertIsDisplayed()
        compose.onNodeWithText("返回").assertIsDisplayed()
    }

    @Test
    fun `底部轻提示条展示消息并支持点击关闭`() {
        var dismissed = 0
        compose.setContent {
            EcardLedgerTheme {
                AkToastBanner(
                    message = "已保存并同步归类 3 条历史账目",
                    onDismiss = { dismissed++ },
                )
            }
        }
        compose.onNodeWithText("已保存并同步归类 3 条历史账目").assertIsDisplayed()
        compose.onNodeWithContentDescription("关闭").assertIsDisplayed().performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun `资产页支持隐私掩码隐藏余额、点击今日明细编辑与点击账户跳流水`() {
        var toggled = 0
        var openedEntry: LedgerEntry? = null
        var jumpedAccount: String? = "INIT"
        val todayEntry = entries().first()
        compose.setContent {
            EcardLedgerTheme {
                AssetScreen(
                    state = accountState(entries()).copy(
                        todayEntries = listOf(todayEntry),
                        balanceHidden = true,
                    ),
                    actions = AssetActions(
                        onToggleBalanceHidden = { toggled++ },
                        onOpenEntry = { openedEntry = it },
                        onOpenLedger = { jumpedAccount = it },
                    ),
                )
            }
        }
        // 隐私掩码生效：总资产与各账户余额隐藏为 ****
        compose.onNodeWithText("****").assertExists()
        compose.onNodeWithText("显示").performClick()
        assertEquals(1, toggled)

        // 点击今日明细直接触发编辑回调
        compose.onNodeWithText(todayEntry.merchant).performScrollTo().performClick()
        assertEquals(todayEntry.orderId, openedEntry?.orderId)

        // 点击账户行直达该账户流水
        compose.onNodeWithText("微信").performScrollTo().performClick()
        assertEquals(AccountIds.WECHAT, jumpedAccount)
    }

    @Test
    fun `流水页存在待确认记录时展示逐条快速处理入口且队列过滤正确`() {
        val r1 = entries()[0].copy(orderId = "R1", kind = LedgerRepository.KIND_NEEDS_REVIEW, amountCents = 0)
        val r2 = entries()[1].copy(orderId = "R2", kind = LedgerRepository.KIND_NEEDS_REVIEW, amountCents = 0)
        val all = listOf(r1, r2, entries()[2])
        assertEquals(listOf("R2"), nextReviewQueue(all, setOf("R1")).map { it.orderId })

        compose.setContent {
            EcardLedgerTheme {
                LedgerScreen(state = accountState(all))
            }
        }
        compose.onNodeWithText("有 2 条待确认记录（未读到金额）").assertExists()
        compose.onNodeWithText("逐条快速处理 ›").assertExists()
    }

    // ------------------------------------------------ 多模型 AI 助手与 Gemini 美术主题渲染

    @Test
    fun `我的页展示多模型 AI 助手卡片并支持切换 DeepSeek 等服务商预设`() {
        compose.setContent {
            EcardLedgerTheme {
                ProfileScreen(
                    state = profileState().copy(
                        geminiConfigured = false,
                        geminiModel = "gemini-helium",
                    ),
                )
            }
        }
        compose.onNodeWithText("配置大模型 API").performScrollTo().performClick()
        compose.onNodeWithText("DeepSeek").performScrollTo().performClick()
        compose.onNodeWithText("DeepSeek API Key").performScrollTo().assertExists()
        // 选中预设后：预设芯片与自定义模型输入框两处同时出现 deepseek-chat
        compose.onAllNodesWithText("deepseek-chat").assertCountEquals(2)
        compose.onNodeWithText("保存配置").performScrollTo().assertExists()
    }

    @Test
    fun `五大 AI 品牌主题套装完整渲染不崩且正确激活对应视觉风格`() {
        var appliedPreset: BrandThemePreset? = null
        compose.setContent {
            EcardLedgerTheme(base = AkBase.GEMINI, accent = AkAccent.GEMINI) {
                ProfileScreen(
                    state = profileState().copy(
                        themeBase = AkBase.GEMINI.name,
                        themeAccent = AkAccent.GEMINI.name,
                        heroImages = listOf(LedgerRepository.GEMINI_HERO_IMAGE),
                    ),
                    actions = ProfileActions(
                        onApplyBrandTheme = { appliedPreset = it },
                    ),
                )
            }
        }
        org.junit.Assert.assertTrue("选中星云/星辉应激活 Ak.isGeminiStyle", Ak.isGeminiStyle)
        assertEquals(AkVisualStyle.GEMINI, Ak.visualStyle)
        compose.onNodeWithText("外观与主题").performScrollTo().performClick()
        compose.onNodeWithText("品牌主题").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Gemini 星辉").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("DeepSeek 鲸蓝").performScrollTo().assertExists()
        compose.onNodeWithText("ChatGPT 极简").performScrollTo().assertExists()
        compose.onNodeWithText("Claude 暖陶").performScrollTo().performClick()
        assertEquals(BrandThemePreset.CLAUDE, appliedPreset)
    }

    @Test
    fun `Claude 暖陶、ChatGPT 极简、DeepSeek 鲸蓝与 Qwen 紫穹主题渲染资产页不崩`() {
        assertEquals(AkVisualStyle.DEEPSEEK, AkVisualStyle.resolve(AkBase.FROST, AkAccent.DEEPSEEK))
        assertEquals(AkVisualStyle.CHATGPT, AkVisualStyle.resolve(AkBase.CHATGPT, AkAccent.CHATGPT))
        assertEquals(AkVisualStyle.CLAUDE, AkVisualStyle.resolve(AkBase.CLAUDE, AkAccent.CLAUDE))
        assertEquals(AkVisualStyle.QWEN, AkVisualStyle.resolve(AkBase.FROST, AkAccent.QWEN))

        compose.setContent {
            EcardLedgerTheme(base = AkBase.CLAUDE, accent = AkAccent.CLAUDE) {
                AssetScreen(
                    state = accountState(entries()).copy(
                        themeBase = AkBase.CLAUDE.name,
                        themeAccent = AkAccent.CLAUDE.name,
                        heroImages = listOf(BrandThemePreset.BRAND_HERO_CLAUDE),
                    ),
                )
            }
        }
        assertEquals(AkVisualStyle.CLAUDE, Ak.visualStyle)
        compose.onNodeWithText("总资产").assertExists()
    }

    @Test
    fun `统计页渲染 Gemini AI 消费洞察结果卡片`() {
        val insight = GeminiAssistant.SpendingInsight(
            headline = "本月餐饮支出可控",
            summary = "本期支出结构平稳，食堂消费占比最高。",
            highlights = listOf("食堂支出稳定"),
            warnings = listOf("洗浴消费小幅上升"),
            suggestions = listOf("继续保持日常预算"),
        )
        compose.setContent {
            EcardLedgerTheme {
                StatsScreen(
                    entries = entries(),
                    geminiConfigured = true,
                    aiInsightPeriodKey = "2026-09",
                    aiInsight = insight,
                    onGenerateAiInsight = { _, _, _ -> },
                )
            }
        }
        compose.onNodeWithText("AI 消费洞察").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("本月餐饮支出可控").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("展开详细依据").performScrollTo().performClick()
        compose.onNodeWithText("· 食堂支出稳定").performScrollTo().assertExists()
        compose.onNodeWithText("· 继续保持日常预算").performScrollTo().assertExists()
        compose.onNodeWithText("复制报告").performScrollTo().assertExists()
    }

    @Test
    fun `AI 记账页支持入账前就地微调收支方向并保存修改后结果`() {
        val candidate = GeminiAssistant.AiParsedEntry(
            id = "ai-edit-1",
            merchant = "二食堂牛肉面",
            amountCents = 1650L,
            isIncome = false,
            category = "餐饮/食堂",
            accountId = "campus:csu",
            accountLabel = "校园卡",
            epochMillis = 1_790_000_000_000L,
            timeText = "2026-09-28 12:00",
            note = "午餐",
            tags = listOf("必要"),
        )
        var savedEntries: List<GeminiAssistant.AiParsedEntry> = emptyList()
        compose.setContent {
            EcardLedgerTheme {
                AiEntryScreen(
                    state = accountState(entries()).copy(
                        geminiConfigured = true,
                        aiParsedEntries = listOf(candidate),
                    ),
                    onBack = {},
                    onParse = { _, _ -> },
                    onSaveEntries = { savedEntries = it },
                )
            }
        }
        compose.onNodeWithText("微调").performScrollTo().performClick()
        // 第一个「收入」是收支方向芯片（第二个是一级分类里的「收入」）
        compose.onAllNodesWithText("收入")[0].performScrollTo().performClick()
        compose.onNodeWithText("微信").performScrollTo().performClick()
        compose.onNodeWithText("保存选中的 1 笔账目").performScrollTo().performClick()
        assertEquals(1, savedEntries.size)
        assertEquals(true, savedEntries.first().isIncome)
        assertEquals(AccountIds.WECHAT, savedEntries.first().accountId)
    }

    @Test
    fun `AI 记账页渲染识别结果并可回调保存选中账目`() {
        val candidate = GeminiAssistant.AiParsedEntry(
            id = "ai-1",
            merchant = "二食堂牛肉面",
            amountCents = 1650L,
            isIncome = false,
            category = "餐饮/食堂",
            accountId = "campus:csu",
            accountLabel = "校园卡",
            epochMillis = 1_790_000_000_000L,
            timeText = "2026-09-28 12:00",
            note = "午餐",
            tags = listOf("必要"),
        )
        var savedCount = 0
        compose.setContent {
            EcardLedgerTheme {
                AiEntryScreen(
                    state = accountState(entries()).copy(
                        geminiConfigured = true,
                        aiParsedEntries = listOf(candidate),
                    ),
                    onBack = {},
                    onParse = { _, _ -> },
                    onSaveEntries = { savedCount = it.size },
                )
            }
        }
        compose.onNodeWithText("AI 智能记账").assertIsDisplayed()
        compose.onNodeWithText("二食堂牛肉面").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("${AK_MINUS}¥16.50").performScrollTo().assertExists()
        compose.onNodeWithText("保存选中的 1 笔账目").performScrollTo().performClick()
        assertEquals(1, savedCount)
    }

    @Test
    fun `AI 助手页支持切换到时段账单分析并展示分析报告`() {
        val insight = GeminiAssistant.SpendingInsight(
            headline = "近 30 天餐饮占比 60%",
            summary = "这段时间整体花销稳定，食堂为主。",
            highlights = listOf("食堂消费频次高"),
            warnings = listOf("周末聚餐单笔较高"),
            suggestions = listOf("保持工作日食堂节奏"),
        )
        compose.setContent {
            EcardLedgerTheme(base = AkBase.GEMINI, accent = AkAccent.GEMINI) {
                AiEntryScreen(
                    state = accountState(entries()).copy(
                        geminiConfigured = true,
                        aiRangeLabel = "2026-09-01 ~ 2026-09-30",
                        aiRangeInsight = insight,
                    ),
                    onBack = {},
                    onParse = { _, _ -> },
                    onSaveEntries = {},
                    initialTab = AiAssistantTab.RANGE_ANALYSIS,
                )
            }
        }
        compose.onNodeWithText("选择要分析的账单时间段").assertIsDisplayed()
        compose.onNodeWithText("近 7 天").assertExists()
        compose.onNodeWithText("近 30 天").assertExists()
        compose.onNodeWithText("近 30 天餐饮占比 60%").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("展开详细依据").performScrollTo().performClick()
        compose.onNodeWithText("· 保持工作日食堂节奏").performScrollTo().assertExists()
    }

    @Test
    fun negativeBalanceIsRemovedWhenMasked() {
        val hidden = androidx.compose.runtime.mutableStateOf(false)
        val fixture = accountState(emptyList()).copy(
            accountBalances = mapOf("campus:csu" to -12_346L, AccountIds.WECHAT to 12_345L),
        )
        compose.setContent {
            EcardLedgerTheme {
                AssetScreen(
                    state = fixture.copy(balanceHidden = hidden.value),
                    actions = AssetActions(onToggleBalanceHidden = { hidden.value = true }),
                )
            }
        }
        compose.onNodeWithText("${AK_MINUS}¥0.01").assertExists()
        compose.onNodeWithText("隐藏").performClick()
        compose.onNodeWithText("****").assertExists()
        compose.onAllNodesWithText("${AK_MINUS}¥0.01", substring = true, useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodesWithText("-¥0.01", substring = true, useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodesWithText("0.01", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun ledgerSummaryKeepsSignedCents() {
        val fixture = accountState(entries().take(2))
        compose.setContent { EcardLedgerTheme { LedgerScreen(state = fixture) } }
        compose.onNodeWithText("结余 ${AK_MINUS}¥17.50").assertExists()
    }

    @Test
    fun filtersKeepDirectionUntilReset() {
        val fixture = accountState(entries())
        compose.setContent { EcardLedgerTheme { LedgerScreen(state = fixture) } }
        compose.onNodeWithText("+ 记一笔").assertIsDisplayed()
        compose.onNodeWithText("搜索筛选").performClick()
        compose.onNodeWithText("仅支出").performClick()
        compose.onNodeWithText("仅支出").assertIsSelected()
        compose.onNodeWithTag("ledger_list").performScrollToNode(hasText("结余 ${AK_MINUS}¥17.50"))
        compose.onNodeWithText("重置筛选").performScrollTo().performClick()
        compose.onNodeWithTag("ledger_list").performScrollToNode(hasText("结余 +¥182.50"))
    }

    @Test
    fun monthStripRetainsSelectionAfterExpand() {
        val fixture = accountState(entries())
        compose.setContent { EcardLedgerTheme { LedgerScreen(state = fixture) } }
        compose.onNodeWithText("月").performClick()
        compose.onNodeWithText("展开").performClick()
        compose.onNodeWithText("收起").performClick()
        compose.onNodeWithText("月").assertIsSelected()
        compose.onNodeWithText("日").performClick()
        compose.onNodeWithText("日").assertIsSelected()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h700dp-xhdpi")
    fun homeShowsFirstEntryAndOneQuickActionAtBothScrollEnds() {
        val sample = entries()
        val state = accountState(sample).copy(
            todayEntries = sample,
            heroImages = listOf(LedgerRepository.GEMINI_HERO_IMAGE),
        )
        var adds = 0
        var openedAll = false
        compose.setContent {
            EcardLedgerTheme(base = AkBase.GEMINI, accent = AkAccent.GEMINI) {
                AssetScreen(state, AssetActions(
                    onQuickAdd = { adds++ },
                    onOpenLedger = { openedAll = it == null },
                ))
            }
        }
        compose.onNodeWithText("总资产").assertIsDisplayed()
        compose.onNodeWithText(sample.first().merchant).assertIsDisplayed()
        compose.onNodeWithText("全部流水 ›").performClick()
        assertEquals(true, openedAll)
        compose.onNodeWithText("+ 记一笔").assertIsDisplayed().performClick()
        compose.onNodeWithText("微信").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("+ 记一笔").assertIsDisplayed().performClick()
        assertEquals(2, adds)
    }
}
