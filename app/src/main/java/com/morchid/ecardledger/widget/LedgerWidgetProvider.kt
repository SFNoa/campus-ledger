package com.morchid.ecardledger.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.morchid.ecardledger.MainActivity
import com.morchid.ecardledger.R
import com.morchid.ecardledger.data.AccountType
import com.morchid.ecardledger.data.LedgerRepository
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * 桌面小组件的纯数据快照（纯离线本地 SQLite 聚合，绝不触发网络请求）。
 */
data class WidgetSnapshot(
    val todaySpentCents: Long,
    val todayIncomeCents: Long,
    val totalBalanceCents: Long,
    val campusBalanceCents: Long?,
    val hideBalance: Boolean,
    val budgetEnabled: Boolean,
    val budgetPeriod: LedgerRepository.BudgetPeriod,
    val budgetTotalCents: Long,
    val budgetSpentCents: Long,
    val budgetRemainingCents: Long,
    val overBudgetCents: Long,
    val isOverBudget: Boolean,
    /** 水平预算进度条百分比（0..100，超支时封顶 100） */
    val progressPercent: Int,
    /** 是否展示预算进度条（仅当启用预算且生效额度 > 0） */
    val showProgress: Boolean,
    /** 标题栏右侧余额标签（"校园卡" 或 "总资产"） */
    val balanceLabel: String,
    /** 余额金额文案（隐私掩码开启时恒为 "¥ ****"） */
    val balanceValueText: String,
    /** 完整余额展示文案（如 "总资产 ¥260.49" / "总资产 ¥ ****"） */
    val balanceText: String,
    /** 今日支出展示文案（如 "今日已花 ¥18.50"） */
    val todaySpentText: String,
    /** 预算状态展示文案（如 "本月剩余 ¥350.00" / "今日剩余 ¥18.50" / "今日已超 ¥5.00" / "自由支出"） */
    val budgetStatusText: String,
)

private const val MASKED_BALANCE_TEXT = "¥ ****"

/**
 * 从本地仓库构建桌面小组件快照。纯本地读取，可在单元测试中直接验证。
 */
fun buildWidgetSnapshot(repo: LedgerRepository): WidgetSnapshot {
    val enabledAccounts = repo.accounts().filter { it.enabled }
    val enabledIds = enabledAccounts.map { it.id }.toSet()
    val balances = enabledAccounts.associate { it.id to repo.currentBalanceCents(it) }
    val totalBalanceCents = balances.values.sum()
    val campusAccount = enabledAccounts.firstOrNull { it.type == AccountType.CAMPUS_CARD }
    val campusBalanceCents = campusAccount?.let { balances[it.id] }

    val hideBalance = repo.isBalanceHidden()
    val useCampusLabel = campusAccount != null && enabledAccounts.size == 1
    val balanceLabel = if (useCampusLabel) "校园卡" else "总资产"
    val primaryBalanceCents = if (useCampusLabel) (campusBalanceCents ?: 0L) else totalBalanceCents
    val balanceValueText = if (hideBalance) {
        MASKED_BALANCE_TEXT
    } else {
        formatSignedYuan(primaryBalanceCents)
    }
    val balanceText = "$balanceLabel $balanceValueText"

    val todayEntries = repo.todayEntries(enabledIds)
    val todayTotals = repo.todayTotals(todayEntries)
    val monthSummary = repo.monthBudgetSummary(enabledIds)
    val budgetEnabled = repo.isBudgetEnabled()
    val budgetPeriod = repo.budgetPeriod()

    val todaySpentText = "今日已花 ¥${formatNonNegativeYuan(todayTotals.spentCents)}"

    val budgetTotalCents: Long
    val budgetSpentCents: Long
    val budgetRemainingCents: Long
    val overBudgetCents: Long
    val isOverBudget: Boolean
    val progressPercent: Int
    val showProgress: Boolean
    val budgetStatusText: String

    when {
        budgetEnabled && budgetPeriod == LedgerRepository.BudgetPeriod.MONTHLY && monthSummary.hasBudget -> {
            budgetTotalCents = monthSummary.budgetCents
            budgetSpentCents = monthSummary.spentCents
            budgetRemainingCents = monthSummary.remainingCents
            overBudgetCents = monthSummary.overBudgetCents
            isOverBudget = monthSummary.isOverBudget
            progressPercent = clampProgressPercent(budgetSpentCents, budgetTotalCents)
            showProgress = true
            budgetStatusText = if (isOverBudget) {
                "本月已超 ¥${formatNonNegativeYuan(overBudgetCents)}"
            } else {
                "本月剩余 ¥${formatNonNegativeYuan(budgetRemainingCents)}"
            }
        }
        budgetEnabled && budgetPeriod == LedgerRepository.BudgetPeriod.DAILY && todayTotals.hasBudget -> {
            budgetTotalCents = todayTotals.budgetCents
            budgetSpentCents = todayTotals.spentCents
            budgetRemainingCents = (budgetTotalCents - budgetSpentCents).coerceAtLeast(0L)
            overBudgetCents = todayTotals.overBudgetCents
            isOverBudget = todayTotals.isOverBudget
            progressPercent = clampProgressPercent(budgetSpentCents, budgetTotalCents)
            showProgress = true
            budgetStatusText = if (isOverBudget) {
                "今日已超 ¥${formatNonNegativeYuan(overBudgetCents)}"
            } else {
                "今日剩余 ¥${formatNonNegativeYuan(budgetRemainingCents)}"
            }
        }
        else -> {
            budgetTotalCents = 0L
            budgetSpentCents = todayTotals.spentCents
            budgetRemainingCents = 0L
            overBudgetCents = 0L
            isOverBudget = false
            progressPercent = 0
            showProgress = false
            budgetStatusText = "自由支出"
        }
    }

    return WidgetSnapshot(
        todaySpentCents = todayTotals.spentCents,
        todayIncomeCents = todayTotals.incomeCents,
        totalBalanceCents = totalBalanceCents,
        campusBalanceCents = campusBalanceCents,
        hideBalance = hideBalance,
        budgetEnabled = budgetEnabled,
        budgetPeriod = budgetPeriod,
        budgetTotalCents = budgetTotalCents,
        budgetSpentCents = budgetSpentCents,
        budgetRemainingCents = budgetRemainingCents,
        overBudgetCents = overBudgetCents,
        isOverBudget = isOverBudget,
        progressPercent = progressPercent,
        showProgress = showProgress,
        balanceLabel = balanceLabel,
        balanceValueText = balanceValueText,
        balanceText = balanceText,
        todaySpentText = todaySpentText,
        budgetStatusText = budgetStatusText,
    )
}

internal fun clampProgressPercent(spentCents: Long, budgetCents: Long): Int {
    if (budgetCents <= 0L || spentCents <= 0L) return 0
    if (spentCents >= budgetCents) return 100
    return ((spentCents.toDouble() / budgetCents.toDouble()) * 100.0)
        .roundToInt()
        .coerceIn(0, 100)
}

private fun formatNonNegativeYuan(cents: Long): String =
    String.format(Locale.CHINA, "%.2f", cents.coerceAtLeast(0L) / 100.0)

private fun formatSignedYuan(cents: Long): String = if (cents < 0L) {
    "-¥${String.format(Locale.CHINA, "%.2f", -(cents / 100.0))}"
} else {
    "¥${String.format(Locale.CHINA, "%.2f", cents / 100.0)}"
}

/**
 * 桌面小组件提供者（纯原生 AppWidgetProvider + RemoteViews，零额外依赖、纯离线刷新）。
 *
 * - 支持 4x2 默认视图与 2x1 紧凑自适应缩放；
 * - 所有 SQLite 读取在单线程后台执行器配合 `goAsync()` 完成，绝不阻塞主线程；
 * - 绝不自动发起任何网络请求。
 */
class LedgerWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        if (appWidgetIds.isEmpty()) return
        val appCtx = context.applicationContext
        val pendingResult: BroadcastReceiver.PendingResult? = runCatching { goAsync() }.getOrNull()
        executor.execute {
            try {
                updateWidgetsSync(appCtx, appWidgetManager, appWidgetIds)
            } catch (_: Throwable) {
                // 静默兜底，防止异常导致桌面进程反复重试
            } finally {
                runCatching { pendingResult?.finish() }
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        val appCtx = context.applicationContext
        val pendingResult: BroadcastReceiver.PendingResult? = runCatching { goAsync() }.getOrNull()
        executor.execute {
            try {
                val snapshot = buildWidgetSnapshot(LedgerRepository(appCtx))
                val minW = newOptions.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
                val minH = newOptions.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
                appWidgetManager.updateAppWidget(
                    appWidgetId,
                    buildRemoteViews(appCtx, snapshot, minW, minH),
                )
            } catch (_: Throwable) {
                // 忽略单次尺寸变化刷新异常
            } finally {
                runCatching { pendingResult?.finish() }
            }
        }
    }

    companion object {
        private const val REQ_OPEN_APP = 1001
        private const val REQ_QUICK_ADD = 1002
        private const val REQ_AI_QUICK_ADD = 1003
        private const val PENDING_FLAGS =
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        private const val COLOR_STATUS_BUDGET = 0xFF6CE5EC.toInt()
        private const val COLOR_STATUS_OVER = 0xFFFF7A7A.toInt()
        private const val COLOR_STATUS_FREE = 0xFFA9C5CE.toInt()
        private const val COLOR_ACCENT_BAR = 0xFF3FD4DE.toInt()
        private const val COLOR_OVER_BUDGET_BAR = 0xFFFF6B6B.toInt()

        private val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "ledger-widget-update").apply { isDaemon = true }
        }

        /**
         * 主动请求刷新所有已添加到桌面的小组件实例。
         * 若用户未添加小组件则直接返回，零额外开销；全程仅读本地 SQLite。
         */
        fun requestUpdate(context: Context) {
            runCatching {
                val appCtx = context.applicationContext
                val manager = AppWidgetManager.getInstance(appCtx) ?: return
                val ids = manager.getAppWidgetIds(
                    ComponentName(appCtx, LedgerWidgetProvider::class.java),
                )
                if (ids.isEmpty()) return
                executor.execute {
                    runCatching {
                        updateWidgetsSync(appCtx, manager, ids)
                    }
                }
            }
        }

        private fun updateWidgetsSync(
            context: Context,
            manager: AppWidgetManager,
            appWidgetIds: IntArray,
        ) {
            val snapshot = buildWidgetSnapshot(LedgerRepository(context))
            for (widgetId in appWidgetIds) {
                val options = runCatching { manager.getAppWidgetOptions(widgetId) }.getOrNull()
                val minW = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0
                val minH = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
                manager.updateAppWidget(
                    widgetId,
                    buildRemoteViews(context, snapshot, minW, minH),
                )
            }
        }

        internal fun buildRemoteViews(
            context: Context,
            snapshot: WidgetSnapshot,
            minWidthDp: Int = 0,
            minHeightDp: Int = 0,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_ledger)
            val compactHeight = minHeightDp in 1..95
            val compactWidth = minWidthDp in 1..175

            // 标题行：在极紧凑的 2x1 / 4x1 单行模式下自动隐藏，保证主金额与快捷按钮不裁切
            views.setViewVisibility(
                R.id.widget_title_row,
                if (compactHeight) View.GONE else View.VISIBLE,
            )
            views.setTextViewText(
                R.id.widget_balance,
                if (compactWidth) snapshot.balanceValueText else snapshot.balanceText,
            )

            // 主行：今日已花 + 预算状态
            val spentLabel = if (compactWidth) {
                "今日 ¥${formatNonNegativeYuan(snapshot.todaySpentCents)}"
            } else {
                snapshot.todaySpentText
            }
            views.setTextViewText(R.id.widget_today_spent, spentLabel)
            views.setTextViewText(R.id.widget_budget_status, snapshot.budgetStatusText)
            val hideStatusOnTinyCell = compactWidth && compactHeight && minWidthDp in 1..135
            views.setViewVisibility(
                R.id.widget_budget_status,
                if (hideStatusOnTinyCell) View.GONE else View.VISIBLE,
            )
            val statusColor = when {
                snapshot.isOverBudget -> COLOR_STATUS_OVER
                snapshot.showProgress -> COLOR_STATUS_BUDGET
                else -> COLOR_STATUS_FREE
            }
            views.setTextColor(R.id.widget_budget_status, statusColor)

            // 水平预算进度条
            val showBar = snapshot.showProgress && !compactHeight
            views.setViewVisibility(
                R.id.widget_progress,
                if (showBar) View.VISIBLE else View.GONE,
            )
            views.setProgressBar(R.id.widget_progress, 100, snapshot.progressPercent, false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching {
                    val barColor = if (snapshot.isOverBudget) COLOR_OVER_BUDGET_BAR else COLOR_ACCENT_BAR
                    views.setColorStateList(
                        R.id.widget_progress,
                        "setProgressTintList",
                        ColorStateList.valueOf(barColor),
                    )
                }
            }

            // 底部双快捷按钮
            views.setTextViewText(
                R.id.widget_btn_quick_add,
                if (compactWidth) "+ 记" else "+ 记一笔",
            )
            views.setTextViewText(
                R.id.widget_btn_ai_add,
                if (compactWidth) "✦ AI" else "✦ AI 记",
            )

            // 点击跳转（均受 MainActivity 本机密码锁保护）
            views.setOnClickPendingIntent(R.id.widget_root, openAppPendingIntent(context))
            views.setOnClickPendingIntent(
                R.id.widget_btn_quick_add,
                actionPendingIntent(context, MainActivity.ACTION_QUICK_ADD, REQ_QUICK_ADD),
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_ai_add,
                actionPendingIntent(context, MainActivity.ACTION_AI_QUICK_ADD, REQ_AI_QUICK_ADD),
            )
            return views
        }

        private fun openAppPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
                addCategory(Intent.CATEGORY_LAUNCHER)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            return PendingIntent.getActivity(context, REQ_OPEN_APP, intent, PENDING_FLAGS)
        }

        private fun actionPendingIntent(
            context: Context,
            action: String,
            requestCode: Int,
        ): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                this.action = action
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            return PendingIntent.getActivity(context, requestCode, intent, PENDING_FLAGS)
        }
    }
}
