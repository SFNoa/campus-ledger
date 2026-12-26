package com.morchid.ecardledger.accessibility

import com.morchid.ecardledger.data.AccountType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 无障碍服务当前是否被系统连着（同进程标记，语义同 `ListenerState`），
 * 并提供进程内账本变更版本号，方便后台静默记账落库后主界面立刻刷新。
 */
object AccessibilityState {
    @Volatile
    var connected: Boolean = false

    @Volatile
    private var ledgerChangedHook: (() -> Unit)? = null

    private val _ledgerVersion = MutableStateFlow(0L)

    /** 后台通知/无障碍静默记账每次写库成功后自增，UI 订阅它可消除切回瞬间的竞态 */
    val ledgerVersion: StateFlow<Long> = _ledgerVersion.asStateFlow()

    /** 注册进程内外部变更监听（例如桌面微件自动刷新） */
    fun registerExternalListener(hook: (() -> Unit)?) {
        ledgerChangedHook = hook
    }

    fun notifyLedgerChanged() {
        _ledgerVersion.update { it + 1L }
        runCatching { ledgerChangedHook?.invoke() }
    }
}

/**
 * 阶段 A（收银台 / 付款确认弹窗）暂存的草稿。
 *
 * 为什么不能在收银台直接入账：用户可能取消支付或余额不足。
 * 只放内存、有效期 60 秒；等到阶段 B（支付成功页或微信/支付宝扣款通知）确认真的付了钱，
 * 再取出这里抓到的「真实商户 + 付款方式（零钱/银行卡/花呗）」合并落库。
 */
data class CheckoutDraft(
    val channel: AccountType,
    val amountCents: Long,
    val merchant: String,
    val paymentMethod: String,
    val capturedAtMillis: Long,
)

/**
 * 进程内共享的收银台短期草稿缓存。
 *
 * `PaymentAccessibilityService` 在收银台出现时写入；
 * `PaymentAccessibilityService`（支付成功页）与 `PaymentNotificationService`（扣款通知）
 * 在确认扣款后消费并合并详情，然后立刻清除，避免同一草稿被复用两次。
 */
object CheckoutDraftCache {

    /** 精确金额匹配的草稿有效期：60 秒 */
    const val DEFAULT_TTL_MS: Long = 60_000L

    /** 优惠立减导致实付略低于收银台金额时的兜底匹配窗口：30 秒 */
    const val COUPON_FALLBACK_TTL_MS: Long = 30_000L

    private const val MAX_DRAFTS = 10
    private val drafts = ArrayDeque<CheckoutDraft>()

    fun put(draft: CheckoutDraft) {
        if (draft.merchant.isBlank() && draft.paymentMethod.isBlank() && draft.amountCents <= 0L) return
        synchronized(drafts) {
            pruneLocked(draft.capturedAtMillis)
            // 同渠道同金额的收银台刷新：合并保留已有非空字段，避免弹窗重绘时丢掉商户或付款方式
            val existingIdx = drafts.indexOfLast {
                it.channel == draft.channel &&
                    (it.amountCents == draft.amountCents || it.amountCents == 0L || draft.amountCents == 0L)
            }
            val merged = if (existingIdx >= 0) {
                val old = drafts.removeAt(existingIdx)
                CheckoutDraft(
                    channel = draft.channel,
                    amountCents = if (draft.amountCents > 0L) draft.amountCents else old.amountCents,
                    merchant = draft.merchant.ifBlank { old.merchant },
                    paymentMethod = draft.paymentMethod.ifBlank { old.paymentMethod },
                    capturedAtMillis = draft.capturedAtMillis,
                )
            } else {
                draft
            }
            drafts.addLast(merged)
            while (drafts.size > MAX_DRAFTS) drafts.removeFirst()
        }
    }

    /**
     * 消费一条与当前确认付款匹配的收银台草稿。
     *
     * 优先匹配同渠道 + 精确同金额（60 秒内）；
     * 若因优惠立减导致实付略低于收银台标价，在 30 秒内退化匹配 `paidAmountCents <= draft.amountCents`
     * （或收银台未渲染出金额的草稿）。匹配成功后立即移除，绝不重复消费。
     */
    fun consumeMatching(
        channel: AccountType,
        paidAmountCents: Long,
        nowMillis: Long = System.currentTimeMillis(),
    ): CheckoutDraft? = synchronized(drafts) {
        pruneLocked(nowMillis)
        if (paidAmountCents <= 0L) return null

        val exactIdx = drafts.indexOfLast {
            it.channel == channel && it.amountCents == paidAmountCents
        }
        if (exactIdx >= 0) return drafts.removeAt(exactIdx)

        val fallbackIdx = drafts.indexOfLast { d ->
            d.channel == channel &&
                nowMillis - d.capturedAtMillis in 0..COUPON_FALLBACK_TTL_MS &&
                (d.amountCents == 0L || paidAmountCents <= d.amountCents)
        }
        if (fallbackIdx >= 0) return drafts.removeAt(fallbackIdx)
        null
    }

    /** 清空缓存（测试或服务断开时用） */
    fun clear() = synchronized(drafts) { drafts.clear() }

    private fun pruneLocked(nowMillis: Long) {
        val it = drafts.iterator()
        while (it.hasNext()) {
            val d = it.next()
            val age = nowMillis - d.capturedAtMillis
            if (age < 0L || age > DEFAULT_TTL_MS) it.remove()
        }
    }
}

/** 微信主动发起的站内款项类型（发红包 / 向他人转账） */
enum class WechatOutgoingKind(
    val defaultMerchant: String,
    val pageKind: PaymentPageKind,
    val logLabel: String,
) {
    RED_PACKET("发出微信红包", PaymentPageKind.RED_PACKET_SEND, "发红包"),
    TRANSFER("微信转账", PaymentPageKind.TRANSFER_SEND, "向他人转账"),
}

/** 已确认发出的微信红包或转账 */
data class CompletedRedPacketSend(
    val amountCents: Long,
    val paymentMethod: String,
    val merchant: String = "发出微信红包",
    val kind: WechatOutgoingKind = WechatOutgoingKind.RED_PACKET,
)

/**
 * 微信「发红包 / 向他人转账」三段状态机（纯内存，不落盘）。
 *
 * 实机抓包验证的微信主动发起款项真实窗口时序：
 * 1. 准备页：`LuckyMoneyNewPrepareUI`（发红包）或 `RemittanceUI`（向他人转账）
 *    通过 `TYPE_VIEW_TEXT_CHANGED` 捕获完整输入金额 → `PREPARING`
 * 2. 收银台：`UIPageFragmentActivity` / `WalletPayUI`（验指纹/输密码）→ `PAYING`
 * 3. 付款结果判定：
 *    - **转账结果页**（`RemittanceResultNewUI` / `RemittanceResultUI`）：只要从 `PAYING` / `RETURNING_TO_PREPARE`
 *      进入结果页，100% 确认已发出转账（取消付款只会退回编辑页，绝不进结果页）；
 *    - **直退聊天页**（发红包或无结果页转账）：收银台关闭后准备页闪回 ~44–200ms 自动 `finish()` 并回到
 *      `LauncherUI` / `ChattingMainUI` → 处于 `PAYING` 或 `RETURNING_TO_PREPARE`（≤ 1.2 秒且无取消点击）确认发出；
 *    - **取消支付**：停留在准备页超过 1.2 秒、修改了金额、或在宽限期内点了准备页按钮 → 退回 `PREPARING`，绝不误记账。
 */
class RedPacketSendTracker {

    private enum class Phase { IDLE, PREPARING, PAYING, RETURNING_TO_PREPARE }

    private var phase: Phase = Phase.IDLE
    private var activeKind: WechatOutgoingKind = WechatOutgoingKind.RED_PACKET
    private var preparedAmountCents: Long = 0L
    private var payingAmountCents: Long = 0L
    private var paymentMethod: String = ""
    private var updatedAtMillis: Long = 0L
    private var payingStartedAtMillis: Long = 0L
    private var returnedToPrepareAtMillis: Long = 0L

    /** 看到发红包编辑页（`LuckyMoneyNewPrepareUI`）或向他人转账编辑页（`RemittanceUI`） */
    @Synchronized
    fun onPreparePage(
        amountCents: Long,
        nowMillis: Long,
        isWindowStateChange: Boolean,
        kind: WechatOutgoingKind = WechatOutgoingKind.RED_PACKET,
    ) {
        expireIfStale(nowMillis)
        // 从一种准备页切到另一种（例如退出发红包改点转账）→ 清空旧状态，避免串台
        if (phase != Phase.IDLE && activeKind != kind) {
            clear()
        }
        when (phase) {
            Phase.IDLE -> {
                phase = Phase.PREPARING
                activeKind = kind
                if (amountCents > 0L) preparedAmountCents = amountCents
                updatedAtMillis = nowMillis
            }
            Phase.PREPARING -> {
                activeKind = kind
                if (amountCents > 0L) preparedAmountCents = amountCents
                updatedAtMillis = nowMillis
            }
            Phase.PAYING -> {
                // 收银台刚关闭时，Android 会先把准备页拉回前台 ~44–200ms 跑 onActivityResult：
                // 不能立刻清掉 PAYING，而是进入宽限态 RETURNING_TO_PREPARE 等待判断是自动关闭还是用户取消
                if (isWindowStateChange && nowMillis - payingStartedAtMillis >= 250L) {
                    phase = Phase.RETURNING_TO_PREPARE
                    returnedToPrepareAtMillis = nowMillis
                    updatedAtMillis = nowMillis
                }
            }
            Phase.RETURNING_TO_PREPARE -> {
                val stayMs = nowMillis - returnedToPrepareAtMillis
                val effectivePaying = if (payingAmountCents > 0L) payingAmountCents else preparedAmountCents
                val amountEdited = amountCents > 0L && effectivePaying > 0L && amountCents != effectivePaying
                if (stayMs > AUTO_CLOSE_GRACE_MS || amountEdited) {
                    // 停留在准备页超过宽限期或改了金额 → 用户确实取消了支付
                    phase = Phase.PREPARING
                    payingAmountCents = 0L
                    paymentMethod = ""
                    returnedToPrepareAtMillis = 0L
                    if (amountCents > 0L) preparedAmountCents = amountCents
                    updatedAtMillis = nowMillis
                }
            }
        }
    }

    /** 看到收银台弹窗（`UIPageFragmentActivity` / `WalletPayUI` 或 `Draft`） */
    @Synchronized
    fun onCashier(
        amountCents: Long,
        paymentMethod: String,
        isRedPacketCashier: Boolean,
        nowMillis: Long,
        isTransferCashier: Boolean = false,
    ) {
        expireIfStale(nowMillis)
        val canEnterPaying = phase == Phase.PREPARING ||
            phase == Phase.RETURNING_TO_PREPARE ||
            phase == Phase.PAYING ||
            isRedPacketCashier ||
            isTransferCashier
        if (!canEnterPaying) return

        if (phase == Phase.IDLE) {
            activeKind = if (isTransferCashier && !isRedPacketCashier) {
                WechatOutgoingKind.TRANSFER
            } else {
                WechatOutgoingKind.RED_PACKET
            }
        }
        if (phase != Phase.PAYING) {
            phase = Phase.PAYING
            payingStartedAtMillis = nowMillis
            returnedToPrepareAtMillis = 0L
            payingAmountCents = 0L
            this.paymentMethod = ""
        }
        if (amountCents > 0L) {
            payingAmountCents = amountCents
        } else if (payingAmountCents == 0L && preparedAmountCents > 0L) {
            payingAmountCents = preparedAmountCents
        }
        if (paymentMethod.isNotBlank()) {
            this.paymentMethod = paymentMethod
        }
        updatedAtMillis = nowMillis
    }

    /**
     * 微信转账付款完成后跳转到明确的结果页（`RemittanceResultNewUI` / `RemittanceResultUI` / `RemittanceBusiResultUI`）：
     * 取消收银台只会退回编辑页，绝不会进结果页，因此即便中间短时退回编辑页超过宽限期或收银台类名变化，
     * 只要处于同一次转账会话且已捕获有效金额，即直接确认转出并清空状态机，
     * 避免用户稍后点「完成」回到聊天页时再次触发。
     */
    @Synchronized
    fun onResultPage(
        nowMillis: Long,
        kind: WechatOutgoingKind = WechatOutgoingKind.TRANSFER,
    ): CompletedRedPacketSend? {
        expireIfStale(nowMillis)
        val confirmed = when (phase) {
            Phase.PAYING -> true
            Phase.RETURNING_TO_PREPARE ->
                nowMillis - returnedToPrepareAtMillis in 0..AUTO_CLOSE_GRACE_MS ||
                    (kind == WechatOutgoingKind.TRANSFER && activeKind == WechatOutgoingKind.TRANSFER)
            Phase.PREPARING ->
                kind == WechatOutgoingKind.TRANSFER &&
                    activeKind == WechatOutgoingKind.TRANSFER &&
                    preparedAmountCents > 0L
            else -> false
        }
        if (!confirmed) return null
        val effectiveKind = if (phase != Phase.IDLE) activeKind else kind
        val amount = if (payingAmountCents > 0L) payingAmountCents else preparedAmountCents
        val method = paymentMethod
        clear()
        if (amount <= 0L) return null
        return CompletedRedPacketSend(
            amountCents = amount,
            paymentMethod = method,
            merchant = effectiveKind.defaultMerchant,
            kind = effectiveKind,
        )
    }

    /**
     * 窗口回到聊天页（`LauncherUI` / `ChattingMainUI` 或聊天输入栏重新出现）：
     * - 处于 `PAYING`：直接确认发出；
     * - 处于 `RETURNING_TO_PREPARE` 且停留准备页 ≤ 1.2 秒（微信自动 `onActivityResult → finish()`）：确认发出；
     * - 否则视为用户主动取消返回聊天，清空状态不记账。
     */
    @Synchronized
    fun onReturnToChat(nowMillis: Long): CompletedRedPacketSend? {
        expireIfStale(nowMillis)
        val confirmed = when (phase) {
            Phase.PAYING -> true
            Phase.RETURNING_TO_PREPARE ->
                nowMillis - returnedToPrepareAtMillis in 0..AUTO_CLOSE_GRACE_MS
            else -> false
        }
        if (!confirmed) {
            if (phase != Phase.IDLE) clear()
            return null
        }
        val effectiveKind = activeKind
        val amount = if (payingAmountCents > 0L) payingAmountCents else preparedAmountCents
        val method = paymentMethod
        clear()
        if (amount <= 0L) return null
        return CompletedRedPacketSend(
            amountCents = amount,
            paymentMethod = method,
            merchant = effectiveKind.defaultMerchant,
            kind = effectiveKind,
        )
    }

    @Synchronized
    fun activeKind(): WechatOutgoingKind = activeKind

    /**
     * 准备页发生用户主动点击（`TYPE_VIEW_CLICKED`）：
     * 若正处于收银台关闭后的 `RETURNING_TO_PREPARE` 宽限态，说明用户已留在准备页操作（取消了支付），
     * 立刻退回 `PREPARING`，避免用户在 1.2 秒内火速点左上角返回聊天时误判为发送成功。
     */
    @Synchronized
    fun onUserInteractionOnPrepare(nowMillis: Long) {
        expireIfStale(nowMillis)
        if (phase == Phase.RETURNING_TO_PREPARE) {
            phase = Phase.PREPARING
            payingAmountCents = 0L
            paymentMethod = ""
            returnedToPrepareAtMillis = 0L
            updatedAtMillis = nowMillis
        }
    }

    @Synchronized
    fun isAwaitingCompletion(nowMillis: Long): Boolean {
        expireIfStale(nowMillis)
        return phase == Phase.PAYING ||
            (phase == Phase.RETURNING_TO_PREPARE && nowMillis - returnedToPrepareAtMillis in 0..AUTO_CLOSE_GRACE_MS)
    }

    @Synchronized
    fun phaseLabel(): String = phase.name

    @Synchronized
    fun clear() {
        phase = Phase.IDLE
        activeKind = WechatOutgoingKind.RED_PACKET
        preparedAmountCents = 0L
        payingAmountCents = 0L
        paymentMethod = ""
        updatedAtMillis = 0L
        payingStartedAtMillis = 0L
        returnedToPrepareAtMillis = 0L
    }

    private fun expireIfStale(nowMillis: Long) {
        if (phase == Phase.IDLE) return
        val ttl = when (phase) {
            Phase.PREPARING -> PREPARE_TTL_MS
            Phase.PAYING -> PAYING_TTL_MS
            Phase.RETURNING_TO_PREPARE -> PAYING_TTL_MS
            Phase.IDLE -> 0L
        }
        val age = nowMillis - updatedAtMillis
        if (age < 0L || age > ttl) clear()
    }

    companion object {
        private const val PREPARE_TTL_MS = 120_000L
        /** 微信 8.0.78 把转账后的「待对方收款」结果页也画在 UIPageFragmentActivity 内，给足 3 分钟等待用户点「完成」 */
        private const val PAYING_TTL_MS = 180_000L

        /**
         * 微信发红包成功后，收银台关闭到准备页自动 `finish()` 跳回聊天页的实测间隔约 44~200ms；
         * 给 1.2 秒宽限覆盖慢机型，同时配合点击检测挡住用户取消收银台后停留准备页再手动返回的情况。
         */
        const val AUTO_CLOSE_GRACE_MS = 1_200L
    }
}

/**
 * 轻量级应用窗口摘要（只含窗口 ID / 包名 / 标题 / 焦点状态，绝不含页面隐私文本）。
 * 用于在微信 8.0.x 节点树受限时，仅凭窗口角色切换就能精准判定收银台是否完成并回到聊天页。
 */
data class WindowSnapshot(
    val id: Int,
    val packageName: String,
    val title: String,
    val isApplication: Boolean,
    val isActive: Boolean,
    val isFocused: Boolean,
)

/** 微信发红包收银台期间的窗口去向判断 */
enum class WechatCashierExitSignal {
    /** 仍在微信收银台（或收银台之上的指纹/改卡弹窗） */
    STILL_PAYING,

    /** 收银台已关闭，焦点回到发红包准备页（进入宽限态判断是 44ms 自动关闭还是取消） */
    RETURNED_TO_PREPARE,

    /** 收银台与准备页均已关闭，焦点回到微信聊天页（LauncherUI）→ 确认发出红包 */
    RETURNED_TO_CHAT,

    /** 焦点已离开微信（如切去桌面/其他 App）：保守等待，不盲判成功也不立刻清空 */
    LEFT_WECHAT,
}

/**
 * 追踪微信三大核心窗口的 `AccessibilityWindowInfo.id`：
 * `LauncherUI`（聊天页）、`LuckyMoneyNewPrepareUI`（发红包准备页）、`UIPageFragmentActivity`（收银台）。
 *
 * 为什么需要它：
 * 真机（Android 16 + 微信 8.0.78）实测表明：
 * 1. 发红包成功后微信会在 ~44ms 内依次 finish 收银台与准备页回到 `LauncherUI`，
 *    若用户随即切回桌面/本 App，Android 往往只送出 `TYPE_WINDOWS_CHANGED` 而来不及送 `LauncherUI` 的切屏事件；
 * 2. 微信在 Android 14+ 上对主界面节点树裁剪导致 `LauncherUI` 无聊天输入栏文本。
 * 通过记录三个窗口的稳定 ID，只需检查窗口列表变化即可毫秒级、零隐私读取地识别「回到聊天页」与「退回准备页」。
 */
class WechatWindowTracker {

    /** 微信主界面与独立聊天窗（LauncherUI / ChattingMainUI / 重建后的窗口）可能并存，保留最近 4 个窗口 ID */
    private val knownLauncherIds = ArrayDeque<Int>(4)
    private var prepareWindowId: Int = NO_WINDOW_ID
    private var cashierWindowId: Int = NO_WINDOW_ID

    @Synchronized
    fun recordLauncherWindow(windowId: Int) {
        if (windowId == NO_WINDOW_ID) return
        knownLauncherIds.remove(windowId)
        knownLauncherIds.addLast(windowId)
        while (knownLauncherIds.size > MAX_LAUNCHER_IDS) {
            knownLauncherIds.removeFirst()
        }
    }

    /**
     * 记录发红包准备页的主窗口 ID。
     * 注意：`LuckyMoneyNewPrepareUI` 点击「塞钱进红包」时会临时弹出小加载 Dialog（第 4 个窗口），
     * 这里只在尚未记录或刚从非准备页切入时写入，避免被加载弹窗的 ID 覆盖。
     */
    @Synchronized
    fun recordPrepareWindow(windowId: Int, fromNonPrepare: Boolean) {
        if (windowId == NO_WINDOW_ID) return
        if (windowId in knownLauncherIds) return
        if (fromNonPrepare || prepareWindowId == NO_WINDOW_ID) {
            prepareWindowId = windowId
        }
    }

    @Synchronized
    fun recordCashierWindow(windowId: Int, onlyIfUnset: Boolean = false) {
        if (windowId == NO_WINDOW_ID) return
        if (windowId in knownLauncherIds || windowId == prepareWindowId) return
        if (onlyIfUnset && cashierWindowId != NO_WINDOW_ID) return
        cashierWindowId = windowId
    }

    @Synchronized
    fun clearCashierAndPrepare() {
        prepareWindowId = NO_WINDOW_ID
        cashierWindowId = NO_WINDOW_ID
    }

    @Synchronized
    fun clearAll() {
        knownLauncherIds.clear()
        prepareWindowId = NO_WINDOW_ID
        cashierWindowId = NO_WINDOW_ID
    }

    @Synchronized
    fun debugSummary(): String =
        "L=${knownLauncherIds.lastOrNull() ?: NO_WINDOW_ID} P=$prepareWindowId C=$cashierWindowId"

    /**
     * 在 `RedPacketSendTracker.isAwaitingCompletion() == true` 期间调用，
     * 根据当前可见的应用窗口快照判断收银台的去向。
     */
    @Synchronized
    fun evaluateCashierExit(windows: List<WindowSnapshot>): WechatCashierExitSignal {
        val appWins = windows.filter { it.isApplication }
        if (appWins.isEmpty()) return WechatCashierExitSignal.LEFT_WECHAT

        val active = appWins.firstOrNull { it.isFocused }
            ?: appWins.firstOrNull { it.isActive }
            ?: return WechatCashierExitSignal.LEFT_WECHAT

        if (active.packageName != WECHAT_PACKAGE) {
            return WechatCashierExitSignal.LEFT_WECHAT
        }

        val wechatWins = appWins.filter { it.packageName == WECHAT_PACKAGE }
        val cashierStillPresent = cashierWindowId != NO_WINDOW_ID &&
            wechatWins.any { it.id == cashierWindowId }

        if (cashierStillPresent) {
            return WechatCashierExitSignal.STILL_PAYING
        }

        // 收银台窗口已不在可见窗口列表中：检查焦点回到了谁
        if (prepareWindowId != NO_WINDOW_ID && active.id == prepareWindowId) {
            return WechatCashierExitSignal.RETURNED_TO_PREPARE
        }

        val prepareStillPresent = prepareWindowId != NO_WINDOW_ID &&
            wechatWins.any { it.id == prepareWindowId }

        val isKnownLauncher = active.id in knownLauncherIds
        val isTitledLauncherFallback = active.id != cashierWindowId &&
            active.id != prepareWindowId &&
            active.title == "微信"

        if (!prepareStillPresent && (isKnownLauncher || isTitledLauncherFallback)) {
            return WechatCashierExitSignal.RETURNED_TO_CHAT
        }

        // 兜底：若收银台是嵌套/同窗口或微信跳到了收银台内部子页（如选择银行卡），保守保持等待
        return WechatCashierExitSignal.STILL_PAYING
    }

    companion object {
        const val NO_WINDOW_ID = -1
        private const val MAX_LAUNCHER_IDS = 4
        private const val WECHAT_PACKAGE = "com.tencent.mm"
    }
}

/** 方案 2：最近打开的微信小程序标题（纯内存，不落盘，用于补全小程序内免密支付的泛化「微信支付」商户名） */
data class MiniProgramContext(
    val title: String,
    val capturedAtMillis: Long,
)

object MiniProgramContextCache {

    const val DEFAULT_TTL_MS: Long = 25_000L

    @Volatile
    private var latest: MiniProgramContext? = null

    fun record(title: String, nowMillis: Long = System.currentTimeMillis()) {
        val clean = title.trim()
        if (clean.length < 2) return
        latest = MiniProgramContext(title = clean, capturedAtMillis = nowMillis)
    }

    fun peekRecent(
        nowMillis: Long = System.currentTimeMillis(),
        maxAgeMs: Long = DEFAULT_TTL_MS,
    ): MiniProgramContext? {
        val cur = latest ?: return null
        val age = nowMillis - cur.capturedAtMillis
        return if (age in -5_000L..maxAgeMs) cur else null
    }

    fun clear() {
        latest = null
    }
}

/** 微信收到款项但被 Android 14–16 裁剪详情页读不到金额时的待确认兜底类型 */
enum class WechatIncomingKind(
    val pageKind: PaymentPageKind,
    val logLabel: String,
) {
    RED_PACKET(PaymentPageKind.RED_PACKET, "收到微信红包"),
    TRANSFER(PaymentPageKind.TRANSFER_DETAIL, "收到微信转账"),
}

/**
 * 微信「接收红包 / 接收转账」状态机（方案 1 兜底，纯内存不落盘）。
 *
 * 解决的问题：
 * 在 Android 16 + 微信 8.0.78 上，`LuckyMoneyNewDetailUI` / `RemittanceDetailUI` 的节点树可能被系统
 * 敏感保护裁剪为 `c=0` 读不到金额，而在微信聊天界面里直接领红包/收转账又不会弹通知。
 * 本追踪器严格区分「真正领取新红包 / 点击确认收款」与「翻看历史旧红包 / 误点返回」：
 * - **领新红包**：先停留在 `LuckyMoneyNewReceiveUI`（封面「開」弹窗 ≥ 400ms 或触发点击），再跳入 `LuckyMoneyNewDetailUI`；
 *   （实测翻看已领历史红包时 `LuckyMoneyNewReceiveUI` 仅闪 168ms 自动跳过且无点击，绝不会误触发！）
 * - **收新转账**：在 `RemittanceDetailUI` 上发生非导航类点击（点「确认收款」），且 750ms 后仍停留在 `RemittanceDetailUI`；
 *   （点左上角返回键或「查看零钱」会立刻离开页面，绝不会误触发！）
 * - 若详情页节点树可读并已由解析器提取出精确金额，自动标记已解决，绝不生成 0 元待确认。
 */
class WechatIncomingTracker {

    private var rpReceiveEnteredAt: Long = 0L
    private var rpReceiveClicked: Boolean = false
    private var rpPendingEligible: Boolean = false
    private var rpResolvedByParser: Boolean = false
    private var rpLastRecordedAt: Long = 0L

    private var transferDetailActive: Boolean = false
    private var transferClickedAt: Long = 0L
    private var transferResolvedByParser: Boolean = false
    private var transferRecordedThisVisit: Boolean = false
    private var transferLastRecordedAt: Long = 0L

    @Synchronized
    fun onRedPacketReceivePage(nowMillis: Long) {
        rpReceiveEnteredAt = nowMillis
        rpReceiveClicked = false
        rpPendingEligible = false
        rpResolvedByParser = false
    }

    @Synchronized
    fun onRedPacketReceiveClicked(nowMillis: Long) {
        if (rpReceiveEnteredAt > 0L && nowMillis - rpReceiveEnteredAt in 0..MAX_RECEIVE_TTL_MS) {
            rpReceiveClicked = true
        }
    }

    /**
     * 进入红包详情页（`LuckyMoneyNewDetailUI` / `LuckyMoneyBeforeDetailUI`）。
     * 只有先前在封面弹窗停留 ≥ 400ms 或捕获到点击「開」的，才视为刚领了一笔新红包。
     */
    @Synchronized
    fun onRedPacketDetailEntered(nowMillis: Long): Boolean {
        val stayMs = if (rpReceiveEnteredAt > 0L) nowMillis - rpReceiveEnteredAt else -1L
        val fromNewClaim = stayMs in MIN_NEW_RP_STAY_MS..MAX_RECEIVE_TTL_MS ||
            (rpReceiveClicked && stayMs in 0..MAX_RECEIVE_TTL_MS)
        if (fromNewClaim) {
            rpPendingEligible = true
            rpResolvedByParser = false
            rpReceiveEnteredAt = 0L
            rpReceiveClicked = false
        } else if (!rpPendingEligible) {
            // 翻看历史旧红包（封面弹窗未出现或仅闪 168ms 自动跳过）→ 清空，绝不误生成待确认
            rpReceiveEnteredAt = 0L
            rpReceiveClicked = false
        }
        return rpPendingEligible
    }

    /**
     * 在红包详情页延迟核验（例如 +950ms）仍未解析出金额时调用；
     * 若符合刚领新红包且 10 秒内未记过，消费并返回 `RED_PACKET`。
     */
    @Synchronized
    fun consumeRedPacketPendingIfUnresolved(nowMillis: Long): WechatIncomingKind? {
        if (!rpPendingEligible || rpResolvedByParser) return null
        rpPendingEligible = false
        if (nowMillis - rpLastRecordedAt in 0..PENDING_DEBOUNCE_MS) return null
        rpLastRecordedAt = nowMillis
        return WechatIncomingKind.RED_PACKET
    }

    @Synchronized
    fun onTransferDetailEntered(@Suppress("UNUSED_PARAMETER") nowMillis: Long) {
        if (!transferDetailActive) {
            transferDetailActive = true
            transferClickedAt = 0L
            transferResolvedByParser = false
            transferRecordedThisVisit = false
        }
    }

    /**
     * 在微信转账详情页 `RemittanceDetailUI` 发生点击：排除返回/关闭/退还/查看零钱等非收款按钮。
     * @return true 表示值得预约 750ms 后核验是否仍停留在详情页
     */
    @Synchronized
    fun onTransferDetailClicked(clickTexts: List<String>, nowMillis: Long): Boolean {
        if (!transferDetailActive || transferRecordedThisVisit || transferResolvedByParser) return false
        val isNavigationOrReject = clickTexts.any { t ->
            val s = t.trim()
            NON_ACCEPT_TRANSFER_BUTTONS.any { s == it || s.contains(it) }
        }
        if (isNavigationOrReject) return false
        transferClickedAt = nowMillis
        return true
    }

    /**
     * 点击确认收款 750ms 后若仍停留在 `RemittanceDetailUI` 且节点树读不到金额，消费并返回 `TRANSFER`。
     */
    @Synchronized
    fun consumeTransferPendingIfStillOnDetail(stillOnTransferDetail: Boolean, nowMillis: Long): WechatIncomingKind? {
        if (!stillOnTransferDetail || !transferDetailActive || transferResolvedByParser || transferRecordedThisVisit) {
            return null
        }
        if (transferClickedAt <= 0L || nowMillis - transferClickedAt !in 0..MAX_TRANSFER_CLICK_WINDOW_MS) {
            return null
        }
        transferRecordedThisVisit = true
        transferClickedAt = 0L
        if (nowMillis - transferLastRecordedAt in 0..PENDING_DEBOUNCE_MS) return null
        transferLastRecordedAt = nowMillis
        return WechatIncomingKind.TRANSFER
    }

    /** 页面节点树已成功解析出精确金额 → 立即取消对应待确认兜底 */
    @Synchronized
    fun onParsedConfirmed(pageKind: PaymentPageKind) {
        when (pageKind) {
            PaymentPageKind.RED_PACKET -> {
                rpResolvedByParser = true
                rpPendingEligible = false
                rpReceiveEnteredAt = 0L
                rpReceiveClicked = false
            }
            PaymentPageKind.TRANSFER_DETAIL -> {
                transferResolvedByParser = true
                transferClickedAt = 0L
            }
            else -> Unit
        }
    }

    /**
     * 离开详情/封面页回到聊天页（例如点 X 关掉未领红包，或领完新红包不到 950ms 就火速点返回）。
     * 若在详情页还来不及等到 950ms 核验就已经确定刚刚领过新红包且尚未落库，在此立刻触发一次消费并返回 `RED_PACKET`。
     */
    @Synchronized
    fun onLeftToChat(nowMillis: Long): WechatIncomingKind? {
        val quickClaimPending = consumeRedPacketPendingIfUnresolved(nowMillis)
        rpReceiveEnteredAt = 0L
        rpReceiveClicked = false
        rpPendingEligible = false
        transferDetailActive = false
        transferClickedAt = 0L
        transferRecordedThisVisit = false
        return quickClaimPending
    }

    @Synchronized
    fun clear() {
        rpReceiveEnteredAt = 0L
        rpReceiveClicked = false
        rpPendingEligible = false
        rpResolvedByParser = false
        rpLastRecordedAt = 0L
        transferDetailActive = false
        transferClickedAt = 0L
        transferResolvedByParser = false
        transferRecordedThisVisit = false
        transferLastRecordedAt = 0L
    }

    companion object {
        /** 实测翻看已领历史红包时 LuckyMoneyNewReceiveUI 仅闪 ~168ms 自动跳过；400ms 足以精准区分 */
        const val MIN_NEW_RP_STAY_MS = 400L
        private const val MAX_RECEIVE_TTL_MS = 30_000L
        private const val MAX_TRANSFER_CLICK_WINDOW_MS = 10_000L
        private const val PENDING_DEBOUNCE_MS = 10_000L
        private val NON_ACCEPT_TRANSFER_BUTTONS = listOf(
            "返回", "关闭", "取消", "退还", "立即退还", "查看零钱", "零钱", "常见问题", "联系客服",
        )
    }
}
