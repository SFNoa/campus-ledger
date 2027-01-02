package com.morchid.ecardledger

import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.morchid.ecardledger.ui.AddEntryDialog
import com.morchid.ecardledger.ui.EcardLedgerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 「手动记一笔」对话框的 **instrumented 测试**（跑在真机或模拟器上的真实 Android 运行时）。
 *
 * 数字键、模式与连记另有离线覆盖。这里重点检查文本输入和键盘切换。
 *   gradle connectedDebugAndroidTest
 */
@RunWith(AndroidJUnit4::class)
class AddEntryDialogInstrumentedTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun 对话框渲染出全部输入项与按钮() {
        compose.setContent {
            EcardLedgerTheme { AddEntryDialog(onDismiss = {}, onConfirm = { _, _, _, _, _, _ -> }) }
        }
        listOf("支出", "收入", "商户", "备注", "保存", "清空", "⌫").forEach { compose.onNodeWithText(it).assertExists() }
        compose.onNodeWithContentDescription("取消").assertExists()
    }

    @Test
    fun 填好内容点保存会把值回调出去() {
        var captured: List<Any?>? = null
        compose.setContent {
            EcardLedgerTheme {
                AddEntryDialog(
                    onDismiss = {},
                    onConfirm = { amount, income, merchant, category, note, accountId ->
                        captured = listOf(amount, income, merchant, category, note, accountId)
                    },
                )
            }
        }

        listOf("1", "2", ".", "5").forEach { compose.onNodeWithText(it).performClick() }
        compose.onNodeWithText("学习").performScrollTo().performClick()
        compose.onNodeWithText("商户").performScrollTo().performClick()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("打印店")
        compose.onNodeWithText("备注").performScrollTo().performClick()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("打印资料")
        compose.onNodeWithText("切回数字键盘").performClick()
        compose.onNodeWithText("保存").performClick()

        assertEquals(
            listOf("12.5", false, "打印店", "学习", "打印资料", null),
            captured,
        )
    }

    @Test
    fun 切到收入后回调的_isIncome_为_true() {
        var captured: List<Any?>? = null
        compose.setContent {
            EcardLedgerTheme {
                AddEntryDialog(
                    onDismiss = {},
                    onConfirm = { amount, income, merchant, category, note, accountId ->
                        captured = listOf(amount, income, merchant, category, note, accountId)
                    },
                )
            }
        }
        compose.onNodeWithText("收入").performClick()
        compose.onNodeWithText("工资兼职").performScrollTo().performClick()
        compose.onNodeWithText("8").performClick()
        compose.onNodeWithText("保存").performClick()
        assertEquals(true, captured?.get(1))
    }

    @Test
    fun 点取消触发_onDismiss_而不是_onConfirm() {
        var dismissed = false
        var confirmed = false
        compose.setContent {
            EcardLedgerTheme {
                AddEntryDialog(
                    onDismiss = { dismissed = true },
                    onConfirm = { _, _, _, _, _, _ -> confirmed = true },
                )
            }
        }
        compose.onNodeWithContentDescription("取消").performClick()
        assertEquals(true, dismissed)
        assertEquals(false, confirmed)
    }
}
