package com.morchid.ecardledger.accessibility

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.morchid.ecardledger.data.AccountType
import com.morchid.ecardledger.data.LedgerRepository
import com.morchid.ecardledger.data.NotificationLogEntry
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 无障碍支付页静默读取服务（可选增强模块）。
 *
 * ## 工作方式（两阶段 + 发红包状态机 + 窗口角色追踪 + 纯静默）
 * 1. 只在微信 / 支付宝窗口变化时读取支付相关页面（见 `res/xml/payment_accessibility_service.xml`）。
 * 2. 阶段 A（收银台弹窗）：只抓「商户 + 付款方式」暂存内存草稿 60 秒，绝不入账。
 * 3. 阶段 B（支付成功页 / 红包详情页 / 转账详情页 / 账单详情页）：
 *    结合收银台草稿与已有的通知记录做双向静默融合，把「付款方式」写入备注，绝不重复记账。
 * 4. 微信发红包特殊链路：发红包成功后微信不弹「支付成功」页也不发通知，而是从
 *    `LuckyMoneyNewPrepareUI` → `UIPageFragmentActivity`（收银台）在 ~44ms 内自动关闭准备页回到 `LauncherUI`。
 *    由 [RedPacketSendTracker] 配合 [WechatWindowTracker]（监听 `TYPE_WINDOWS_CHANGED` + 仅在付款中运行的
 *    150ms 轻量窗口守护者）精确区分「发送成功」与「取消退回准备页 / 切后台」。
 * 5. 隐私与安全边界：
 *    - `canPerformGestures = false`：只读，绝不模拟点击或输入；
 *    - 遍历节点树时硬跳过 `isPassword` 节点；
 *    - 聊天界面在解析器入口即丢弃，即便打开诊断也不记录任何聊天内容；
 *    - 非微信/支付宝应用绝不读取任何窗口文本内容。
 */
class PaymentAccessibilityService : AccessibilityService() {

    private val repository: LedgerRepository by lazy { LedgerRepository(applicationContext) }

    private val mainHandler = Handler(Looper.getMainLooper())

    private val worker: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "payment-a11y-worker").apply { isDaemon = true }
    }

    private val redPacketTracker = RedPacketSendTracker()
    private val windowTracker = WechatWindowTracker()
    private val incomingTracker = WechatIncomingTracker()

    @Volatile
    private var currentWindowClass: String = ""

    @Volatile
    private var lastContentEventAt = 0L

    @Volatile
    private var lastSnapshotHash = 0

    @Volatile
    private var lastSnapshotAt = 0L

    @Volatile
    private var cashierWatchActive = false

    /** 防止停留在同一「支付成功」页时，页面动画刷新导致反复查库与写诊断日志 */
    private val recentConfirmed = LinkedHashMap<String, Long>()

    private data class InputMeta(
        val isDecimalInput: Boolean = false,
        val isCountInput: Boolean = false,
        val hintText: String = "",
        val rawInputType: Int = 0,
    )

    private data class TreeDump(
        val texts: List<String>,
        val rootNull: Boolean,
        val winCount: Int,
        val visited: Int,
        val winSummary: String = "",
    )

    /**
     * 仅在微信发红包进入收银台（`PAYING` / `RETURNING_TO_PREPARE`）期间运行的轻量窗口守护者。
     * 只读取 `windows` 元数据（ID/包名/标题/焦点），不遍历任何节点树，耗时 < 1ms；
     * 一旦成功入账、用户取消或 60 秒超时，立即停止，平时 0 开销。
     */
    private val cashierWatchRunnable = object : Runnable {
        override fun run() {
            if (!AccessibilityState.connected) {
                cashierWatchActive = false
                return
            }
            val now = System.currentTimeMillis()
            if (!redPacketTracker.isAwaitingCompletion(now)) {
                cashierWatchActive = false
                return
            }
            val appWindows = runCatching { captureAppWindows() }.getOrDefault(emptyList())
            dispatchWindowTransition(appWindows, now, reason = "watch")
            if (redPacketTracker.isAwaitingCompletion(System.currentTimeMillis())) {
                mainHandler.postDelayed(this, CASHIER_WATCH_INTERVAL_MS)
            } else {
                cashierWatchActive = false
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        AccessibilityState.connected = true
        Log.i(TAG, "无障碍服务已连接 flags=${serviceInfo?.flags} timeout=${serviceInfo?.notificationTimeout}")
        runCatching {
            worker.execute {
                runCatching { repository.markAccessibilityConnected() }
            }
        }
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        AccessibilityState.connected = false
        stopCashierWatcher()
        mainHandler.removeCallbacksAndMessages(null)
        CheckoutDraftCache.clear()
        MiniProgramContextCache.clear()
        redPacketTracker.clear()
        windowTracker.clearAll()
        incomingTracker.clear()
        Log.i(TAG, "无障碍服务已断开")
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {
        AccessibilityState.connected = false
        stopCashierWatcher()
    }

    override fun onDestroy() {
        AccessibilityState.connected = false
        stopCashierWatcher()
        mainHandler.removeCallbacksAndMessages(null)
        CheckoutDraftCache.clear()
        MiniProgramContextCache.clear()
        redPacketTracker.clear()
        windowTracker.clearAll()
        incomingTracker.clear()
        runCatching { worker.shutdown() }
        runCatching { repository.close() }
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        val now = System.currentTimeMillis()
        val eventType = e.eventType

        // 优先处理 TYPE_WINDOWS_CHANGED（系统级事件，e.packageName 通常为 null）以及发红包收银台等待期：
        // 绝不读取任何非微信/支付宝应用的文本，只检查窗口角色 ID 切换，解决收银台完成后秒切桌面丢事件的问题。
        val awaitingRedPacket = redPacketTracker.isAwaitingCompletion(now)
        val cachedWindows: List<WindowSnapshot>? =
            if (eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED || awaitingRedPacket) {
                runCatching { captureAppWindows() }.getOrDefault(emptyList())
            } else {
                null
            }
        if (awaitingRedPacket && cachedWindows != null) {
            val reason = if (eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) "winChanged" else "event"
            dispatchWindowTransition(cachedWindows, now, reason)
        }

        val pkg = e.packageName?.toString()
            ?: runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
            ?: return
        if (PaymentScreenParser.channelOf(pkg) == null) return

        // 普通场景下的 TYPE_WINDOWS_CHANGED 已在上面完成窗口追踪；若并非切屏事件则按节流处理
        val isWindowStateChange = eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        val rawClass = e.className?.toString().orEmpty()
        val prevClass = currentWindowClass
        if (isWindowStateChange && looksLikeActivityWindowClass(rawClass)) {
            currentWindowClass = rawClass
        }
        val effectiveClass = when {
            looksLikeActivityWindowClass(rawClass) -> rawClass
            else -> currentWindowClass
        }

        if (pkg == WECHAT_PACKAGE && awaitingRedPacket) {
            ensureCashierWatcherRunning()
        }

        // 仅在明确收到 Activity 级切屏事件（TYPE_WINDOW_STATE_CHANGED + 合法 Activity 类名）时记录窗口角色 ID，
        // 避免切屏前最后一帧内容/点击事件把新 Activity 的窗口 ID 错写进旧角色（如把准备页写进 L，把聊天页写进 C）。
        if (pkg == WECHAT_PACKAGE && isWindowStateChange && looksLikeActivityWindowClass(rawClass)) {
            val wins = cachedWindows ?: runCatching { captureAppWindows() }.getOrDefault(emptyList())
            recordWechatWindowRole(rawClass, prevClass, isWindowStateChange = true, wins)
        }

        val isHighPriority = isWindowStateChange ||
            eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED ||
            eventType == AccessibilityEvent.TYPE_VIEW_CLICKED
        if (!isHighPriority && now - lastContentEventAt < CONTENT_THROTTLE_MS) {
            return
        }
        if (!isHighPriority) {
            lastContentEventAt = now
        }

        // 1. 直接采集事件自身携带的文本与输入框元信息（如 TYPE_VIEW_TEXT_CHANGED 输入金额 / 点击按钮）
        val eventTexts = ArrayList<String>(4)
        e.text?.forEach { cs ->
            val s = cs?.toString()?.trim().orEmpty()
            if (s.isNotEmpty() && !e.isPassword) eventTexts += s.take(MAX_TEXT_LEN)
        }
        e.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() && !e.isPassword }?.let {
            if (it !in eventTexts) eventTexts += it.take(MAX_TEXT_LEN)
        }

        // 方案 2（零新权限）：微信小程序窗口仅读取窗口标题（绝不遍历节点树、绝不碰聊天），
        // 内存暂存 25 秒，紧随其后收到泛化「微信支付」免密通知时自动补全为小程序名称。
        if (pkg == WECHAT_PACKAGE && PaymentScreenParser.isWechatMiniProgramWindow(effectiveClass)) {
            val wins = cachedWindows ?: runCatching { captureAppWindows() }.getOrDefault(emptyList())
            val activeWinTitle = findActiveWechatWindowTitle(wins)
            val mpTitle = PaymentScreenParser.extractMiniProgramTitle(
                windowTitle = activeWinTitle,
                eventTexts = if (isWindowStateChange) eventTexts else emptyList(),
            )
            if (mpTitle.isNotEmpty()) {
                MiniProgramContextCache.record(mpTitle, now)
                if (isWindowStateChange) {
                    Log.i(TAG, "小程序窗口 cls=${effectiveClass.substringAfterLast('.')} titleLen=${mpTitle.length}")
                }
            }
        }
        val inputMeta = if (eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
            extractInputMeta(e)
        } else {
            InputMeta()
        }

        // 2. 在回调线程同步读完节点树并回收（不能跨线程传 AccessibilityNodeInfo）
        val dump = runCatching { collectTextsForPackage(pkg, e) }
            .getOrDefault(TreeDump(emptyList(), rootNull = true, winCount = 0, visited = 0))

        // 把事件文本并入（去重），即使节点树首帧为空也不丢输入内容
        val texts = if (eventTexts.isEmpty()) {
            dump.texts
        } else {
            val combined = ArrayList<String>(dump.texts.size + eventTexts.size)
            combined += dump.texts
            eventTexts.forEach { if (it !in combined) combined += it }
            combined
        }

        // 微信/支付宝支付窗口打开首帧常异步渲染，切屏进入支付/红包窗口时预约 +350ms / +950ms 二次读取
        if (isWindowStateChange && shouldScheduleDelayedPoll(pkg, effectiveClass)) {
            scheduleDelayedPoll(pkg, effectiveClass, 350L)
            scheduleDelayedPoll(pkg, effectiveClass, 950L)
        }

        dispatchSnapshot(
            pkg = pkg,
            className = effectiveClass,
            isWindowStateChange = isWindowStateChange,
            isTextChanged = eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            isViewClicked = eventType == AccessibilityEvent.TYPE_VIEW_CLICKED,
            inputMeta = inputMeta,
            texts = texts,
            dump = dump,
            nowMillis = now,
        )
    }

    private fun extractInputMeta(event: AccessibilityEvent): InputMeta {
        val src = runCatching { event.source }.getOrNull() ?: return InputMeta()
        return try {
            if (src.isPassword) {
                InputMeta()
            } else {
                val itype = src.inputType
                val cls = itype and InputType.TYPE_MASK_CLASS
                val hasDecimal = (itype and InputType.TYPE_NUMBER_FLAG_DECIMAL) != 0
                val isPureIntNumber = cls == InputType.TYPE_CLASS_NUMBER && !hasDecimal
                val hint = src.hintText?.toString()?.trim().orEmpty().take(30)
                InputMeta(
                    isDecimalInput = hasDecimal,
                    isCountInput = isPureIntNumber && (hint.contains("个数") || (hint.contains("个") && !hint.contains("单个"))),
                    hintText = hint,
                    rawInputType = itype,
                )
            }
        } finally {
            @Suppress("DEPRECATION")
            runCatching { src.recycle() }
        }
    }

    private fun recordWechatWindowRole(
        effectiveClass: String,
        prevClass: String,
        isWindowStateChange: Boolean,
        appWindows: List<WindowSnapshot>,
    ) {
        val activeWechatId = findActiveWechatWindowId(appWindows)
        if (activeWechatId == WechatWindowTracker.NO_WINDOW_ID) return
        when {
            PaymentScreenParser.isWechatLauncherWindow(effectiveClass) ->
                windowTracker.recordLauncherWindow(activeWechatId)
            PaymentScreenParser.isWechatRedPacketPrepareScreen(effectiveClass, emptyList()) ||
                PaymentScreenParser.isWechatTransferPrepareScreen(effectiveClass, emptyList()) -> {
                val prevWasPrepare = PaymentScreenParser.isWechatRedPacketPrepareScreen(prevClass, emptyList()) ||
                    PaymentScreenParser.isWechatTransferPrepareScreen(prevClass, emptyList())
                val fromNonPrepare = isWindowStateChange && !prevWasPrepare
                windowTracker.recordPrepareWindow(activeWechatId, fromNonPrepare = fromNonPrepare)
            }
            PaymentScreenParser.isWechatCashierWindow(effectiveClass) ->
                windowTracker.recordCashierWindow(activeWechatId, onlyIfUnset = !isWindowStateChange)
        }
    }

    private fun findActiveWechatWindowId(appWindows: List<WindowSnapshot>): Int {
        val wechatWins = appWindows.filter { it.isApplication && it.packageName == WECHAT_PACKAGE }
        val preferred = wechatWins.firstOrNull { it.isFocused }
            ?: wechatWins.firstOrNull { it.isActive }
            ?: wechatWins.lastOrNull()
        if (preferred != null) return preferred.id
        val activeRoot = runCatching { rootInActiveWindow }.getOrNull() ?: return WechatWindowTracker.NO_WINDOW_ID
        return try {
            if (activeRoot.packageName?.toString() == WECHAT_PACKAGE) activeRoot.windowId else WechatWindowTracker.NO_WINDOW_ID
        } finally {
            @Suppress("DEPRECATION")
            runCatching { activeRoot.recycle() }
        }
    }

    private fun findActiveWechatWindowTitle(appWindows: List<WindowSnapshot>): String {
        val wechatWins = appWindows.filter { it.isApplication && it.packageName == WECHAT_PACKAGE }
        val preferred = wechatWins.firstOrNull { it.isFocused }
            ?: wechatWins.firstOrNull { it.isActive }
            ?: wechatWins.lastOrNull()
        return preferred?.title.orEmpty()
    }

    private fun captureAppWindows(): List<WindowSnapshot> {
        val allWindows = runCatching { windows }.getOrNull().orEmpty()
        val out = ArrayList<WindowSnapshot>(allWindows.size)
        for (win in allWindows) {
            if (win.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = runCatching { win.root }.getOrNull()
            val pkg = try {
                root?.packageName?.toString().orEmpty()
            } finally {
                @Suppress("DEPRECATION")
                runCatching { root?.recycle() }
            }
            val title = runCatching { win.title?.toString()?.trim().orEmpty() }.getOrDefault("")
            out += WindowSnapshot(
                id = win.id,
                packageName = pkg,
                title = title,
                isApplication = true,
                isActive = win.isActive,
                isFocused = win.isFocused,
            )
        }
        return out
    }

    private fun dispatchWindowTransition(
        appWindows: List<WindowSnapshot>,
        nowMillis: Long,
        reason: String,
    ) {
        runCatching {
            worker.execute {
                try {
                    processWindowTransition(appWindows, nowMillis, reason)
                } catch (t: Throwable) {
                    Log.w(TAG, "处理窗口角色切换失败：${t.message}", t)
                }
            }
        }
    }

    private fun processWindowTransition(
        appWindows: List<WindowSnapshot>,
        nowMillis: Long,
        reason: String,
    ) {
        if (!redPacketTracker.isAwaitingCompletion(nowMillis)) {
            mainHandler.post { stopCashierWatcher() }
            return
        }
        val signal = windowTracker.evaluateCashierExit(appWindows)
        when (signal) {
            WechatCashierExitSignal.STILL_PAYING -> Unit

            // 焦点离开微信期间暂停 150ms 轮询（省电），待用户切回微信收到事件时再恢复守护者
            WechatCashierExitSignal.LEFT_WECHAT -> {
                mainHandler.post { stopCashierWatcher() }
            }

            WechatCashierExitSignal.RETURNED_TO_PREPARE -> {
                val beforePhase = redPacketTracker.phaseLabel()
                redPacketTracker.onPreparePage(
                    amountCents = 0L,
                    nowMillis = nowMillis,
                    isWindowStateChange = beforePhase == "PAYING",
                    kind = redPacketTracker.activeKind(),
                )
                val afterPhase = redPacketTracker.phaseLabel()
                if (beforePhase != afterPhase) {
                    Log.i(
                        TAG,
                        "${redPacketTracker.activeKind().logLabel}窗口回退准备页($reason) $beforePhase->$afterPhase wins=${windowTracker.debugSummary()}",
                    )
                }
                if (!redPacketTracker.isAwaitingCompletion(nowMillis)) {
                    mainHandler.post { stopCashierWatcher() }
                }
            }

            WechatCashierExitSignal.RETURNED_TO_CHAT -> {
                val completed = redPacketTracker.onReturnToChat(nowMillis)
                if (completed != null) {
                    commitCompletedRedPacket(
                        completed = completed,
                        pkg = WECHAT_PACKAGE,
                        nowMillis = nowMillis,
                        triggerReason = "窗口回聊天($reason) ${windowTracker.debugSummary()}",
                    )
                }
                windowTracker.clearCashierAndPrepare()
                mainHandler.post { stopCashierWatcher() }
            }
        }
    }

    private fun ensureCashierWatcherRunning() {
        if (cashierWatchActive) return
        cashierWatchActive = true
        mainHandler.postDelayed(cashierWatchRunnable, CASHIER_WATCH_INTERVAL_MS)
    }

    private fun stopCashierWatcher() {
        cashierWatchActive = false
        mainHandler.removeCallbacks(cashierWatchRunnable)
    }

    private fun shouldScheduleDelayedPoll(pkg: String, cls: String): Boolean {
        if (pkg == "com.eg.android.AlipayGphone") {
            return cls.contains("Pay", ignoreCase = true) ||
                cls.contains("Msp", ignoreCase = true) ||
                cls.contains("Bill", ignoreCase = true) ||
                cls.contains("Result", ignoreCase = true)
        }
        return PaymentScreenParser.isWechatRedPacketPrepareScreen(cls, emptyList()) ||
            PaymentScreenParser.isWechatCashierWindow(cls) ||
            cls.contains("LuckyMoney", ignoreCase = true) ||
            cls.contains("Remittance", ignoreCase = true) ||
            cls.contains("Wallet", ignoreCase = true) ||
            cls.contains("Pay", ignoreCase = true)
    }

    private fun scheduleDelayedPoll(pkg: String, expectedClass: String, delayMs: Long) {
        mainHandler.postDelayed(
            {
                if (!AccessibilityState.connected) return@postDelayed
                if (currentWindowClass != expectedClass) return@postDelayed
                val now = System.currentTimeMillis()
                if (pkg == WECHAT_PACKAGE) {
                    val wins = runCatching { captureAppWindows() }.getOrDefault(emptyList())
                    recordWechatWindowRole(expectedClass, expectedClass, isWindowStateChange = false, wins)
                }
                val dump = runCatching { collectTextsForPackage(pkg, null) }
                    .getOrDefault(TreeDump(emptyList(), rootNull = true, winCount = 0, visited = 0))
                if (dump.texts.isEmpty()) {
                    Log.i(
                        TAG,
                        "延迟读取(${delayMs}ms) cls=${expectedClass.substringAfterLast('.')} texts=0 rootNull=${dump.rootNull} wins=${dump.winCount} visited=${dump.visited} ${dump.winSummary}",
                    )
                    return@postDelayed
                }
                dispatchSnapshot(
                    pkg = pkg,
                    className = expectedClass,
                    isWindowStateChange = false,
                    isTextChanged = false,
                    isViewClicked = false,
                    inputMeta = InputMeta(),
                    texts = dump.texts,
                    dump = dump,
                    nowMillis = now,
                )
            },
            delayMs,
        )
    }

    private fun dispatchSnapshot(
        pkg: String,
        className: String,
        isWindowStateChange: Boolean,
        isTextChanged: Boolean,
        isViewClicked: Boolean,
        inputMeta: InputMeta,
        texts: List<String>,
        dump: TreeDump,
        nowMillis: Long,
    ) {
        val isWechatLifecycleTransition = pkg == WECHAT_PACKAGE && (
            isWindowStateChange ||
                isTextChanged ||
                isViewClicked ||
                redPacketTracker.isAwaitingCompletion(nowMillis)
            )
        if (texts.size < 2 && !isWechatLifecycleTransition) return

        val hash = computeSnapshotHash(pkg, className, isWindowStateChange, texts)
        if (!isWindowStateChange && !isTextChanged && !isViewClicked && hash == lastSnapshotHash &&
            nowMillis - lastSnapshotAt < SAME_SNAPSHOT_COOLDOWN_MS
        ) {
            return
        }
        lastSnapshotHash = hash
        lastSnapshotAt = nowMillis

        runCatching {
            worker.execute {
                try {
                    processSnapshot(
                        pkg = pkg,
                        className = className,
                        isWindowStateChange = isWindowStateChange,
                        isTextChanged = isTextChanged,
                        isViewClicked = isViewClicked,
                        inputMeta = inputMeta,
                        texts = texts,
                        dump = dump,
                        nowMillis = nowMillis,
                    )
                } catch (t: Throwable) {
                    Log.w(TAG, "处理无障碍页面失败：${t.message}", t)
                }
            }
        }
    }

    private fun processSnapshot(
        pkg: String,
        className: String,
        isWindowStateChange: Boolean,
        isTextChanged: Boolean,
        isViewClicked: Boolean,
        inputMeta: InputMeta,
        texts: List<String>,
        dump: TreeDump,
        nowMillis: Long,
    ) {
        val channel = PaymentScreenParser.channelOf(pkg) ?: return
        val repo = this.repository
        val captureEnabled = repo.isAccessibilityCaptureEnabled()
        val channelEnabled = repo.isChannelEnabled(channel)
        val shortClass = className.substringAfterLast('.')
        if (isWindowStateChange) {
            Log.i(
                TAG,
                "切屏 pkg=$pkg cls=$shortClass texts=${texts.size} rootNull=${dump.rootNull} wins=${dump.winCount} visited=${dump.visited} ${dump.winSummary} role=${windowTracker.debugSummary()} capture=$captureEnabled channel=$channelEnabled",
            )
        }
        if (!captureEnabled || !channelEnabled) return

        val diagOn = repo.isAccessibilityDiagnosticsOn()

        // -------------------------------------------------------- 微信发红包 / 向他人转账三段状态机
        if (channel == AccountType.WECHAT) {
            val prepareKind = when {
                PaymentScreenParser.isWechatRedPacketPrepareScreen(className, texts) -> WechatOutgoingKind.RED_PACKET
                PaymentScreenParser.isWechatTransferPrepareScreen(className, texts) -> WechatOutgoingKind.TRANSFER
                else -> null
            }
            if (prepareKind != null) {
                if (isViewClicked) {
                    redPacketTracker.onUserInteractionOnPrepare(nowMillis)
                    if (!redPacketTracker.isAwaitingCompletion(nowMillis)) {
                        mainHandler.post { stopCashierWatcher() }
                    }
                    // 点击数字键盘按键（如按下 "1" 键，8ms 后触发 TYPE_VIEW_CLICKED 携带 text=["1"]）
                    // 绝对不能当成准备页金额去覆盖刚刚从 TYPE_VIEW_TEXT_CHANGED 拿到的完整输入（如 "0.01"）！
                    return
                }
                val amount = PaymentScreenParser.extractRedPacketPrepareAmountCents(
                    rawTexts = texts,
                    isDecimalInput = inputMeta.isDecimalInput,
                    isCountInput = inputMeta.isCountInput,
                    hintText = inputMeta.hintText,
                    allowBareNumberInput = isTextChanged,
                )
                redPacketTracker.onPreparePage(amount, nowMillis, isWindowStateChange, kind = prepareKind)
                if (!redPacketTracker.isAwaitingCompletion(nowMillis)) {
                    mainHandler.post { stopCashierWatcher() }
                }
                if (isWindowStateChange || isTextChanged || amount > 0L) {
                    Log.i(
                        TAG,
                        "${prepareKind.logLabel}准备页 cls=$shortClass amountCents=$amount texts=${texts.size} winChange=$isWindowStateChange textChanged=$isTextChanged inType=${inputMeta.rawInputType} phase=${redPacketTracker.phaseLabel()} role=${windowTracker.debugSummary()}",
                    )
                }
                return
            }

            // 微信向他人转账付款成功后会跳到 RemittanceResultNewUI / RemittanceResultUI：直接确认发出并落库
            if (PaymentScreenParser.isWechatTransferResultScreen(className)) {
                val completed = redPacketTracker.onResultPage(nowMillis, kind = WechatOutgoingKind.TRANSFER)
                if (completed != null) {
                    commitCompletedRedPacket(
                        completed = completed,
                        pkg = pkg,
                        nowMillis = nowMillis,
                        triggerReason = "转账结果页 cls=$shortClass",
                    )
                    windowTracker.clearCashierAndPrepare()
                    mainHandler.post { stopCashierWatcher() }
                    return
                }
            }

            val returnedToChat = PaymentScreenParser.isWechatLauncherWindow(className) ||
                PaymentScreenParser.isChatComposerVisible(texts)
            if (returnedToChat) {
                val quickPending = incomingTracker.onLeftToChat(nowMillis)
                if (quickPending != null) {
                    commitPendingIncoming(
                        kind = quickPending,
                        pkg = pkg,
                        nowMillis = nowMillis,
                        triggerReason = "领红包后快速回聊天兜底 cls=$shortClass",
                    )
                }
                val completed = redPacketTracker.onReturnToChat(nowMillis)
                if (completed != null) {
                    commitCompletedRedPacket(
                        completed = completed,
                        pkg = pkg,
                        nowMillis = nowMillis,
                        triggerReason = "切屏回聊天 cls=$shortClass",
                    )
                    windowTracker.clearCashierAndPrepare()
                }
                mainHandler.post { stopCashierWatcher() }
                if (PaymentScreenParser.isChatComposerVisible(texts) ||
                    PaymentScreenParser.isWechatLauncherWindow(className)
                ) {
                    return
                }
            }

            // 微信接收红包 / 接收转账方案 1 兜底追踪（节点树被 Android 14–16 裁剪读不到金额时留收入待确认）
            if (PaymentScreenParser.isWechatRedPacketReceiveScreen(className)) {
                if (isWindowStateChange) {
                    incomingTracker.onRedPacketReceivePage(nowMillis)
                } else if (isViewClicked) {
                    incomingTracker.onRedPacketReceiveClicked(nowMillis)
                }
            } else if (PaymentScreenParser.isWechatRedPacketDetailScreen(className)) {
                if (isWindowStateChange && incomingTracker.onRedPacketDetailEntered(nowMillis)) {
                    mainHandler.postDelayed(
                        {
                            if (!AccessibilityState.connected) return@postDelayed
                            val checkNow = System.currentTimeMillis()
                            runCatching {
                                worker.execute {
                                    val pendingKind = incomingTracker.consumeRedPacketPendingIfUnresolved(checkNow)
                                    if (pendingKind != null) {
                                        commitPendingIncoming(
                                            kind = pendingKind,
                                            pkg = pkg,
                                            nowMillis = checkNow,
                                            triggerReason = "红包详情页兜底(950ms)",
                                        )
                                    }
                                }
                            }
                        },
                        INCOMING_RP_CHECK_DELAY_MS,
                    )
                }
            } else if (PaymentScreenParser.isWechatTransferDetailScreen(className)) {
                if (isWindowStateChange) {
                    incomingTracker.onTransferDetailEntered(nowMillis)
                } else if (isViewClicked && incomingTracker.onTransferDetailClicked(texts, nowMillis)) {
                    mainHandler.postDelayed(
                        {
                            if (!AccessibilityState.connected) return@postDelayed
                            val checkNow = System.currentTimeMillis()
                            val stillOnDetail = PaymentScreenParser.isWechatTransferDetailScreen(currentWindowClass)
                            runCatching {
                                worker.execute {
                                    val pendingKind = incomingTracker.consumeTransferPendingIfStillOnDetail(
                                        stillOnTransferDetail = stillOnDetail,
                                        nowMillis = checkNow,
                                    )
                                    if (pendingKind != null) {
                                        commitPendingIncoming(
                                            kind = pendingKind,
                                            pkg = pkg,
                                            nowMillis = checkNow,
                                            triggerReason = "转账详情页确认收款兜底(750ms)",
                                        )
                                    }
                                }
                            }
                        },
                        INCOMING_TRANSFER_CHECK_DELAY_MS,
                    )
                }
            }
        }

        // -------------------------------------------------------- 常规页面解析（收银台 / 成功页 / 红包 / 账单）
        val parsed = PaymentScreenParser.parse(pkg, className, texts)

        // 即便微信 Kinda 收银台首帧文本未齐全，只要进了 UIPageFragmentActivity 也推进发红包状态机并启动窗口守护者
        if (channel == AccountType.WECHAT && PaymentScreenParser.isWechatCashierWindow(className)) {
            val draft = parsed as? ScreenParseResult.Draft
            val method = draft?.paymentMethod?.ifBlank { PaymentScreenParser.extractPaymentMethod(texts) }
                ?: PaymentScreenParser.extractPaymentMethod(texts)
            val isRpCashier = texts.any { it.contains("红包") }
            val isTransferCashier = texts.any { it.contains("转账") }
            redPacketTracker.onCashier(
                amountCents = draft?.amountCents ?: 0L,
                paymentMethod = method,
                isRedPacketCashier = isRpCashier,
                nowMillis = nowMillis,
                isTransferCashier = isTransferCashier,
            )
            if (redPacketTracker.isAwaitingCompletion(nowMillis)) {
                mainHandler.post { ensureCashierWatcherRunning() }
            }
            if (isWindowStateChange || draft != null || method.isNotBlank()) {
                Log.i(
                    TAG,
                    "收银台窗口 cls=$shortClass texts=${texts.size} draft=${draft != null} amountCents=${draft?.amountCents ?: 0} method=${method.ifBlank { "无" }} phase=${redPacketTracker.phaseLabel()} role=${windowTracker.debugSummary()}",
                )
            }
        }

        when (parsed) {
            ScreenParseResult.Ignore -> {
                // 隐私守门：即便开启诊断，也只记录疑似支付页，绝不记录普通聊天内容
                if (diagOn && PaymentScreenParser.isPaymentLikeScreen(texts)) {
                    repo.appendAccessibilityLog(
                        NotificationLogEntry(
                            timeMillis = nowMillis,
                            packageName = pkg,
                            title = shortClass.ifBlank { "支付相关页" },
                            text = texts.take(10).joinToString(" | ").take(120),
                            verdict = "未命中",
                            reason = "含支付关键词但未匹配收银台/成功页/账单规则",
                        ),
                    )
                }
            }

            is ScreenParseResult.Draft -> {
                CheckoutDraftCache.put(
                    CheckoutDraft(
                        channel = parsed.channel,
                        amountCents = parsed.amountCents,
                        merchant = parsed.merchant,
                        paymentMethod = parsed.paymentMethod,
                        capturedAtMillis = nowMillis,
                    ),
                )
                if (channel == AccountType.WECHAT) {
                    redPacketTracker.onCashier(
                        amountCents = parsed.amountCents,
                        paymentMethod = parsed.paymentMethod,
                        isRedPacketCashier = parsed.merchant.contains("红包") || texts.any { it.contains("红包") },
                        nowMillis = nowMillis,
                        isTransferCashier = parsed.merchant.contains("转账") || texts.any { it.contains("转账") },
                    )
                    if (redPacketTracker.isAwaitingCompletion(nowMillis)) {
                        mainHandler.post { ensureCashierWatcherRunning() }
                    }
                }
                Log.i(TAG, "阶段A暂存 channel=${parsed.channel} amountCents=${parsed.amountCents} method=${parsed.paymentMethod.ifBlank { "无" }}")
                if (diagOn) {
                    repo.appendAccessibilityLog(
                        NotificationLogEntry(
                            timeMillis = nowMillis,
                            packageName = pkg,
                            title = "收银台暂存",
                            text = parsed.summary,
                            verdict = "已暂存",
                            reason = "等待支付成功页/扣款通知/发红包完成确认",
                        ),
                    )
                }
            }

            is ScreenParseResult.Confirmed -> {
                incomingTracker.onParsedConfirmed(parsed.pageKind)
                if (channel == AccountType.WECHAT && parsed.pageKind == PaymentPageKind.PAY_SUCCESS) {
                    redPacketTracker.clear()
                    windowTracker.clearCashierAndPrepare()
                    mainHandler.post { stopCashierWatcher() }
                }
                val draft = if (parsed.pageKind == PaymentPageKind.PAY_SUCCESS) {
                    CheckoutDraftCache.consumeMatching(parsed.channel, parsed.amountCents, nowMillis)
                } else {
                    null
                }
                val finalMerchant = pickBetterMerchant(parsed.merchant, draft?.merchant.orEmpty())
                val finalMethod = parsed.paymentMethod.ifBlank { draft?.paymentMethod.orEmpty() }

                val dedupKey = listOf(
                    parsed.channel.name,
                    parsed.pageKind.name,
                    parsed.isIncome.toString(),
                    parsed.amountCents.toString(),
                    finalMerchant,
                    finalMethod,
                    parsed.orderRef,
                ).joinToString("|")
                if (isRecentlyHandled(dedupKey, nowMillis)) return

                val outcome = repo.recordAccessibilityPayment(
                    channel = parsed.channel,
                    pageKind = parsed.pageKind,
                    amountCents = parsed.amountCents,
                    isIncome = parsed.isIncome,
                    merchant = finalMerchant,
                    paymentMethod = finalMethod,
                    productName = parsed.productName,
                    orderRef = parsed.orderRef,
                    timeText = parsed.timeText,
                    nowMillis = nowMillis,
                    rawSummary = parsed.rawSummary,
                )
                if (outcome.mutatedLedger()) {
                    AccessibilityState.notifyLedgerChanged()
                }
                Log.i(
                    TAG,
                    "无障碍静默处理=${outcome.name} channel=${parsed.channel} kind=${parsed.pageKind} amount=${parsed.amountCents}",
                )
                if (diagOn) {
                    repo.appendAccessibilityLog(
                        NotificationLogEntry(
                            timeMillis = nowMillis,
                            packageName = pkg,
                            title = parsed.pageKind.label,
                            text = buildString {
                                append(if (parsed.isIncome) "+" else "-")
                                append("%.2f".format(parsed.amountCents / 100.0))
                                append(" · ").append(finalMerchant)
                                if (finalMethod.isNotBlank()) append(" · ").append(finalMethod)
                            },
                            verdict = outcomeLabel(outcome),
                            reason = if (draft != null) "已结合收银台草稿合并详情" else parsed.pageKind.label,
                        ),
                    )
                }
            }
        }
    }

    private fun commitCompletedRedPacket(
        completed: CompletedRedPacketSend,
        pkg: String,
        nowMillis: Long,
        triggerReason: String,
    ) {
        val repo = this.repository
        if (!repo.isAccessibilityCaptureEnabled() || !repo.isChannelEnabled(AccountType.WECHAT)) return
        val outcome = repo.recordAccessibilityPayment(
            channel = AccountType.WECHAT,
            pageKind = completed.kind.pageKind,
            amountCents = completed.amountCents,
            isIncome = false,
            merchant = completed.merchant,
            paymentMethod = completed.paymentMethod,
            nowMillis = nowMillis,
            rawSummary = buildString {
                append(completed.kind.pageKind.label).append(" -").append("%.2f".format(completed.amountCents / 100.0))
                if (completed.paymentMethod.isNotBlank()) {
                    append(" · 付款方式：").append(completed.paymentMethod)
                }
            },
        )
        if (outcome.mutatedLedger()) {
            AccessibilityState.notifyLedgerChanged()
        }
        Log.i(
            TAG,
            "${completed.kind.logLabel}确认入库=${outcome.name} amountCents=${completed.amountCents} method=${completed.paymentMethod.ifBlank { "无" }} via=$triggerReason",
        )
        if (repo.isAccessibilityDiagnosticsOn()) {
            repo.appendAccessibilityLog(
                NotificationLogEntry(
                    timeMillis = nowMillis,
                    packageName = pkg,
                    title = completed.kind.pageKind.label,
                    text = buildString {
                        append("-").append("%.2f".format(completed.amountCents / 100.0))
                        append(" · ").append(completed.merchant)
                        if (completed.paymentMethod.isNotBlank()) {
                            append(" · ").append(completed.paymentMethod)
                        }
                    },
                    verdict = outcomeLabel(outcome),
                    reason = "收银台完成并进入结果页/回到聊天",
                ),
            )
        }
    }

    private fun commitPendingIncoming(
        kind: WechatIncomingKind,
        pkg: String,
        nowMillis: Long,
        triggerReason: String,
    ) {
        val repo = this.repository
        if (!repo.isAccessibilityCaptureEnabled() || !repo.isChannelEnabled(AccountType.WECHAT)) return
        val outcome = repo.recordAccessibilityPendingIncome(
            channel = AccountType.WECHAT,
            pageKind = kind.pageKind,
            nowMillis = nowMillis,
        )
        if (outcome.mutatedLedger()) {
            AccessibilityState.notifyLedgerChanged()
        }
        Log.i(TAG, "收款待确认兜底=${outcome.name} kind=${kind.logLabel} via=$triggerReason")
        if (repo.isAccessibilityDiagnosticsOn()) {
            repo.appendAccessibilityLog(
                NotificationLogEntry(
                    timeMillis = nowMillis,
                    packageName = pkg,
                    title = kind.logLabel,
                    text = "待补全收入金额 · ${kind.logLabel}",
                    verdict = when (outcome) {
                        LedgerRepository.AccessibilityRecordOutcome.INSERTED -> "已记待确认(收入)"
                        LedgerRepository.AccessibilityRecordOutcome.ENRICHED -> "已升级为收入待确认"
                        else -> outcomeLabel(outcome)
                    },
                    reason = "微信裁剪详情页节点树，已自动保留收入待确认占位",
                ),
            )
        }
    }

    private fun LedgerRepository.AccessibilityRecordOutcome.mutatedLedger(): Boolean =
        this == LedgerRepository.AccessibilityRecordOutcome.INSERTED ||
            this == LedgerRepository.AccessibilityRecordOutcome.ENRICHED ||
            this == LedgerRepository.AccessibilityRecordOutcome.RECONCILED_PENDING

    private fun outcomeLabel(outcome: LedgerRepository.AccessibilityRecordOutcome): String = when (outcome) {
        LedgerRepository.AccessibilityRecordOutcome.INSERTED -> "已记账"
        LedgerRepository.AccessibilityRecordOutcome.ENRICHED -> "已补全详情"
        LedgerRepository.AccessibilityRecordOutcome.RECONCILED_PENDING -> "已补全待确认"
        LedgerRepository.AccessibilityRecordOutcome.DUPLICATE -> "已去重"
        LedgerRepository.AccessibilityRecordOutcome.SKIPPED -> "已跳过"
    }

    /**
     * 只把真正的页面/Activity 类名记作 `currentWindowClass`，
     * 避免微信里混淆出的临时小弹框（例如 `k2`）覆盖掉 `LuckyMoneyNewPrepareUI`。
     */
    private fun looksLikeActivityWindowClass(cls: String): Boolean {
        if (cls.isBlank()) return false
        if (cls.startsWith("android.widget.") || cls.startsWith("android.view.") ||
            cls.startsWith("androidx.") || cls.startsWith("android.webkit.")
        ) {
            return false
        }
        val simple = cls.substringAfterLast('.')
        if (simple.length <= 3) return false
        return simple.endsWith("UI") ||
            simple.endsWith("Activity") ||
            simple.startsWith("AppBrand") ||
            simple.contains("Pay", ignoreCase = true) ||
            simple.contains("Wallet", ignoreCase = true) ||
            simple.contains("Lucky", ignoreCase = true) ||
            simple.contains("Remittance", ignoreCase = true) ||
            simple.contains("Bill", ignoreCase = true) ||
            simple.contains("Dialog", ignoreCase = true)
    }

    private fun pickBetterMerchant(primary: String, fallback: String): String {
        val generic = setOf("", "微信支付", "支付宝", "未知商户", "商户消费")
        return when {
            primary !in generic -> primary
            fallback !in generic -> fallback
            else -> primary
        }
    }

    private fun isRecentlyHandled(key: String, nowMillis: Long): Boolean {
        synchronized(recentConfirmed) {
            val it = recentConfirmed.entries.iterator()
            while (it.hasNext()) {
                if (nowMillis - it.next().value > CONFIRMED_DEBOUNCE_MS) it.remove()
            }
            if (key in recentConfirmed) return true
            recentConfirmed[key] = nowMillis
            return false
        }
    }

    private fun computeSnapshotHash(
        pkg: String,
        className: String,
        isWindowStateChange: Boolean,
        texts: List<String>,
    ): Int {
        var h = pkg.hashCode()
        h = 31 * h + className.hashCode()
        h = 31 * h + if (isWindowStateChange) 1 else 0
        texts.take(50).forEach { h = 31 * h + it.hashCode() }
        return h
    }

    /**
     * 综合读取 `rootInActiveWindow`、`windows` 中同一包名的所有应用窗口、以及 `event.source`。
     * 按 `windowId` 去重，避免同一个窗口重复计数；并在根节点为空壳时尝试从 `event.source` 向上爬找可见父容器。
     */
    private fun collectTextsForPackage(pkg: String, event: AccessibilityEvent?): TreeDump {
        val merged = LinkedHashSet<String>(64)
        val seenWinIds = HashSet<Int>(4)
        val winSummaries = ArrayList<String>(4)
        var totalVisited = 0

        val activeRoot = rootInActiveWindow
        val rootNull = activeRoot == null
        if (activeRoot != null) {
            val activePkg = activeRoot.packageName?.toString()
            if (activePkg == pkg || activePkg == null) {
                val wid = activeRoot.windowId
                seenWinIds += wid
                val cc = activeRoot.childCount
                winSummaries += "act:$wid(c=$cc)"
                totalVisited += collectVisibleTexts(activeRoot, merged)
            } else {
                @Suppress("DEPRECATION")
                runCatching { activeRoot.recycle() }
            }
        }

        val allWindows = runCatching { windows }.getOrNull().orEmpty()
        for (win in allWindows) {
            if (win.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = runCatching { win.root }.getOrNull() ?: continue
            val rootPkg = root.packageName?.toString()
            val wid = win.id
            if (rootPkg == pkg && wid !in seenWinIds) {
                seenWinIds += wid
                val cc = root.childCount
                winSummaries += "win:$wid(c=$cc)"
                totalVisited += collectVisibleTexts(root, merged)
            } else {
                @Suppress("DEPRECATION")
                runCatching { root.recycle() }
            }
        }

        if (merged.isEmpty() && event != null) {
            val src = runCatching { event.source }.getOrNull()
            if (src != null) {
                val climbed = climbToNearestContainer(src, maxHops = 4)
                totalVisited += collectVisibleTexts(climbed, merged)
            }
        }

        return TreeDump(
            texts = merged.toList(),
            rootNull = rootNull,
            winCount = allWindows.size,
            visited = totalVisited,
            winSummary = if (winSummaries.isEmpty()) "" else "w=[${winSummaries.joinToString(",")}]",
        )
    }

    /**
     * 当 `rootInActiveWindow` 返回空壳时，从 `event.source` 尝试向上爬几层父容器，
     * 找回带有多个子节点的真实容器（并回收沿途中间节点）。
     */
    private fun climbToNearestContainer(source: AccessibilityNodeInfo, maxHops: Int): AccessibilityNodeInfo {
        var current = source
        for (i in 0 until maxHops) {
            val parent = runCatching { current.parent }.getOrNull() ?: break
            @Suppress("DEPRECATION")
            runCatching { current.recycle() }
            current = parent
        }
        return current
    }

    /**
     * 安全遍历无障碍节点树，提取非密码框的文本。
     * 注意：不能在父容器 `isVisibleToUser == false` 时跳过子树 ——
     * 窗口动画期或微信 Kinda 容器常把外层标记为不可见，但子节点有真实文案。
     */
    private fun collectVisibleTexts(root: AccessibilityNodeInfo?, out: MutableCollection<String>): Int {
        if (root == null) return 0
        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        stack.addLast(root to 0)
        var visited = 0

        try {
            while (stack.isNotEmpty() && visited < MAX_NODES) {
                val (node, depth) = stack.removeLast()
                visited++
                val isRoot = node === root
                try {
                    if (node.isPassword) continue

                    val t = node.text?.toString()?.trim().orEmpty()
                    if (t.isNotEmpty()) out += t.take(MAX_TEXT_LEN)
                    val desc = node.contentDescription?.toString()?.trim().orEmpty()
                    if (desc.isNotEmpty() && desc != t && desc.length <= 80) {
                        out += desc
                    }

                    if (depth < MAX_DEPTH) {
                        val count = node.childCount
                        for (i in count - 1 downTo 0) {
                            val child = node.getChild(i) ?: continue
                            stack.addLast(child to (depth + 1))
                        }
                    }
                } finally {
                    if (!isRoot) {
                        @Suppress("DEPRECATION")
                        runCatching { node.recycle() }
                    }
                }
            }
        } finally {
            while (stack.isNotEmpty()) {
                val (leftover, _) = stack.removeLast()
                if (leftover !== root) {
                    @Suppress("DEPRECATION")
                    runCatching { leftover.recycle() }
                }
            }
            @Suppress("DEPRECATION")
            runCatching { root.recycle() }
        }
        return visited
    }

    companion object {
        private const val TAG = "PaymentA11y"
        private const val WECHAT_PACKAGE = "com.tencent.mm"
        private const val CONTENT_THROTTLE_MS = 150L
        private const val SAME_SNAPSHOT_COOLDOWN_MS = 2_000L
        private const val CONFIRMED_DEBOUNCE_MS = 30_000L
        private const val CASHIER_WATCH_INTERVAL_MS = 150L
        private const val INCOMING_RP_CHECK_DELAY_MS = 950L
        private const val INCOMING_TRANSFER_CHECK_DELAY_MS = 750L
        private const val MAX_NODES = 800
        private const val MAX_DEPTH = 40
        private const val MAX_TEXT_LEN = 120
    }
}
