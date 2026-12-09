package com.morchid.ecardledger.notification

import android.app.Notification
import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.morchid.ecardledger.accessibility.AccessibilityState
import com.morchid.ecardledger.accessibility.CheckoutDraftCache
import com.morchid.ecardledger.data.AccountType
import com.morchid.ecardledger.data.LedgerRepository
import com.morchid.ecardledger.data.NotificationLogEntry
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * 监听微信/支付宝的支付通知，自动记账。
 *
 * 设计要点：
 *  1. **不碰微信/支付宝的服务器** —— 只读系统投递过来的通知内容。
 *     不用账号密码、不逆向它们的私有接口，所以不存在封号风险。
 *  2. **用户没开启的渠道不记账**（[LedgerRepository.isChannelEnabled]）。
 *  3. **解析失败不丢数据** —— 认不出金额的通知会以「待确认」存入，原文保留给用户补全。
 *  4. **任何异常都不许蹦** —— 监听服务崩了会连带影响系统通知，所以整体 try/catch。
 *  5. 同一分钟内的重复/更新通知按同一条处理（通知会刷新，不做去重会重复记账）。
 */
class PaymentNotificationService : NotificationListenerService() {

    /**
     * 整个服务复用一个仓库实例（底层共享进程级 LedgerDb）。
     */
    private val repository: LedgerRepository by lazy { LedgerRepository(applicationContext) }

    /**
     * 单线程后台工作队列（带定时礼让）：onNotificationPosted 跑在主线程，不能在主线程做 SQLite 读写；
     * 当无障碍增强开启时，实时入账通知通过该队列短暂礼让 3.5 秒，优先由无障碍支付页带更全详情落库。
     */
    private val worker: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "payment-notif-worker").apply { isDaemon = true }
    }

    override fun onDestroy() {
        ExternalClueCache.clear()
        runCatching { worker.shutdown() }
        runCatching { repository.close() }
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn ?: return
        runCatching {
            worker.execute {
                try {
                    handle(notification)
                } catch (t: Throwable) {
                    // 绝不能让监听服务抛出异常
                    Log.w(TAG, "处理通知失败：${t.message}", t)
                }
            }
        }
    }

    /**
     * 服务刚连上（授权后、或从被系统解绑中恢复）时，下拉栏里可能还挂着刚才错过的支付通知。
     * 顺手把它们处理掉，比干等新通知强。
     */
    override fun onListenerConnected() {
        super.onListenerConnected()
        ListenerState.connected = true
        val active = runCatching { activeNotifications?.toList() }.getOrNull().orEmpty()
        runCatching {
            worker.execute {
                runCatching { repository.markListenerConnected() }
                active.forEach { sbn ->
                    runCatching { handle(sbn) }
                }
            }
        }
    }

    /**
     * 被系统解绑时请求重绑。
     *
     * 国产 ROM 在省电/内存压力下会解绑通知监听，用户看到的现像是「突然不记账了」，
     * 而 App 那边完全无感。requestRebind 让系统尽快把服务接回来。
     */
    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        ListenerState.connected = false
        runCatching {
            requestRebind(ComponentName(this, PaymentNotificationService::class.java))
        }
    }

    private fun handle(sbn: StatusBarNotification) {
        val extras = sbn.notification?.extras ?: return
        val title = firstNonBlank(
            extras.getCharSequence(Notification.EXTRA_TITLE),
            extras.getCharSequence(Notification.EXTRA_TITLE_BIG),
        )
        // 提取去镜像冗余后的通知正文：避免把 EXTRA_TEXT、EXTRA_BIG_TEXT 与 tickerText 里的同一笔金额
        // 拼成 2~3 份，在 [N条] 合并通知里被误拆成多笔重复入账。
        val body = extractNotificationBody(
            title = title,
            text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
            subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
            infoText = extras.getCharSequence(Notification.EXTRA_INFO_TEXT)?.toString(),
            summaryText = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString(),
            textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.mapNotNull { it?.toString() }
                .orEmpty(),
            tickerText = sbn.notification?.tickerText?.toString(),
        )

        if (title.isNullOrBlank() && body.isBlank()) return

        val channel = PaymentNotificationParser.channelOf(sbn.packageName)
        if (channel == null) {
            // 方案 1（零新权限）：对非微信/支付宝通知绝不独立入账，也不记录原文；
            // 仅当开启免密补全时，在内存短时提取银行交易/消费 App 下单线索，用于交叉补全免密商户与卡号。
            handleExternalClueIfEnabled(sbn.packageName, title, body, sbn.postTime)
            return
        }

        val channelId = channelIdOf(sbn)
        val repository = this.repository
        if (!repository.isChannelEnabled(channel)) {
            Log.d(TAG, "${sbn.packageName} 渠道未开启，忽略")
            return
        }

        val orderId = fingerprint(sbn.packageName, title, body, sbn.postTime)
        // 解码时把用户维护的白名单传进去 —— 标题不是支付来源、渠道也不在白名单、
        // 正文也没有支付措辞的，在这里就被判成 Ignore（聊天消息走的就是这条路）
        val result = PaymentNotificationParser.parse(
            packageName = sbn.packageName,
            title = title,
            text = body,
            senders = repository.senders(),
            channelId = channelId,
            channels = repository.channels(),
        )

        val verdict: String
        val reason: String

        when (result) {
            // 与支付无关（聊天消息、广告…）→ **什么都不记**。
            // 老实现把「解析不出来」也存成「待确认」，于是每条微信聊天消息都进了账本 ——
            // 这是真机反馈「任何微信消息都被抓取记录」的根因。
            NotificationParse.Ignore -> {
                Log.d(TAG, "与支付无关，忽略：${body.take(40)}")
                verdict = "已忽略"
                reason = "发送方不是支付来源，正文也没有支付措辞"
            }

            // 像支付但没金额（微信的红包/转账通知本身不带金额）→ 记成待确认，让用户补
            is NotificationParse.NeedsReview -> {
                val inserted = repository.addNotificationEntry(
                    channel = result.accountType,
                    amountCents = 0,
                    isIncome = false,
                    merchant = "待确认",
                    epochMillis = sbn.postTime,
                    orderId = orderId,
                    rawText = result.rawText,
                    needsReview = true,
                    note = result.reason,
                )
                Log.i(TAG, "待确认入库=$inserted reason=${result.reason}")
                if (inserted) AccessibilityState.notifyLedgerChanged()
                verdict = "待确认"
                reason = result.reason
            }

            is NotificationParse.Parsed,
            is NotificationParse.ParsedMany -> {
                val defer = shouldDeferForAccessibility(
                    accessibilityConnected = AccessibilityState.connected,
                    accessibilityCaptureEnabled = repository.isAccessibilityCaptureEnabled(),
                    postTimeMillis = sbn.postTime,
                    nowMillis = System.currentTimeMillis(),
                    isNeedsReview = false,
                )
                if (defer) {
                    Log.i(TAG, "无障碍已开启，礼让 ${ACCESSIBILITY_PRIORITY_DELAY_MS}ms 等待支付页详情入账：channel=$channel")
                    worker.schedule(
                        {
                            runCatching {
                                commitParsedNotification(
                                    pkg = sbn.packageName,
                                    title = title,
                                    body = body,
                                    channelId = channelId,
                                    postTime = sbn.postTime,
                                    result = result,
                                    deferredForAccessibility = true,
                                )
                            }.onFailure { t ->
                                Log.w(TAG, "延迟提交支付通知失败：${t.message}", t)
                            }
                        },
                        ACCESSIBILITY_PRIORITY_DELAY_MS,
                        TimeUnit.MILLISECONDS,
                    )
                    return
                }
                commitParsedNotification(
                    pkg = sbn.packageName,
                    title = title,
                    body = body,
                    channelId = channelId,
                    postTime = sbn.postTime,
                    result = result,
                    deferredForAccessibility = false,
                )
                return
            }
        }

        // 诊断记录（默认关闭，开了才写；只存本机）
        appendDiagnosticsIfOn(sbn.postTime, sbn.packageName, title, body, verdict, reason, channelId)
    }

    private fun handleExternalClueIfEnabled(
        packageName: String?,
        title: String?,
        body: String,
        postTime: Long,
    ) {
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isEmpty() || !repository.isPasswordlessEnrichEnabled()) {
            Log.d(TAG, "忽略非支付来源通知：$pkg")
            return
        }
        // 只对实时到达的外部通知做 30 秒交叉匹配，避免服务重连补拉历史通知误污染线索池
        val age = System.currentTimeMillis() - postTime
        if (age !in -5_000L..ExternalClueCache.EXACT_AMOUNT_TTL_MS) return

        val appLabel = ForegroundAppResolver.resolveAppDisplayName(applicationContext, pkg)
        val clue = ExternalNotificationClueParser.parse(
            packageName = pkg,
            appLabel = appLabel,
            title = title,
            body = body,
            nowMillis = postTime,
        ) ?: return

        ExternalClueCache.put(clue)
        Log.i(
            TAG,
            "捕获免密外部线索 kind=${clue.kind.name} amountCents=${clue.amountCents} hasMerchant=${clue.merchant.isNotBlank()} hasMethod=${clue.paymentMethod.isNotBlank()}",
        )
        // 若微信/支付宝通知先到几秒已入库，立即尝试按精确同金额事后原地回填商户与银行卡尾号
        if (clue.amountCents > 0L) {
            val upgraded = repository.enrichRecentPaymentFromExternalClue(
                amountCents = clue.amountCents,
                isIncome = clue.isIncome,
                merchant = clue.merchant,
                paymentMethod = clue.paymentMethod,
                channelHint = clue.channelHint,
                nowMillis = postTime,
            )
            if (upgraded) {
                AccessibilityState.notifyLedgerChanged()
                Log.i(TAG, "免密外部线索事后回填成功 kind=${clue.kind.name} amountCents=${clue.amountCents}")
            }
        }
    }

    private fun enrichPaymentDetails(
        payment: ParsedPayment,
        postTime: Long,
        allowContextualFallback: Boolean = true,
    ): PasswordlessEnrichment {
        // 1. 优先消费 60 秒内无障碍在收银台暂存的真实商户与付款方式
        val draft = if (!payment.isIncome) {
            CheckoutDraftCache.consumeMatching(payment.accountType, payment.amountCents, postTime)
        } else {
            null
        }
        var merchant = if (LedgerRepository.isGenericMerchant(payment.merchant) &&
            !draft?.merchant.isNullOrBlank()
        ) {
            draft!!.merchant
        } else {
            payment.merchant
        }
        var method = draft?.paymentMethod.orEmpty()
        val tags = ArrayList<String>(2)
        if (draft != null && (merchant != payment.merchant || method.isNotBlank())) {
            tags += "收银台草稿"
        }

        // 2. 方案 1 + 2 + 3（方式 A）：当商户仍为泛称或缺少付款方式且用户开启免密补全时启用
        if (repository.isPasswordlessEnrichEnabled() &&
            (LedgerRepository.isGenericMerchant(merchant) || method.isBlank())
        ) {
            // 方案 3（方式 A）：仅在支出且泛化商户且允许上下文兜底时按需单点查询 postTime 时的前台消费 App，平时 0 耗电
            val foregroundApp = if (allowContextualFallback && !payment.isIncome && LedgerRepository.isGenericMerchant(merchant)) {
                ForegroundAppResolver.queryRecentForegroundApp(applicationContext, postTime)
            } else {
                null
            }
            val resolved = PasswordlessEnricher.resolve(
                channel = payment.accountType,
                amountCents = payment.amountCents,
                isIncome = payment.isIncome,
                currentMerchant = merchant,
                currentPaymentMethod = method,
                postTimeMillis = postTime,
                miniProgram = if (allowContextualFallback && payment.accountType == AccountType.WECHAT && !payment.isIncome) {
                    com.morchid.ecardledger.accessibility.MiniProgramContextCache.peekRecent(postTime)
                } else {
                    null
                },
                foregroundApp = foregroundApp,
                allowNoAmountMerchantClue = allowContextualFallback,
            )
            merchant = resolved.merchant
            method = resolved.paymentMethod
            if (resolved.sourceTag.isNotBlank()) tags += resolved.sourceTag
        }

        return PasswordlessEnrichment(
            merchant = merchant,
            paymentMethod = method,
            sourceTag = tags.distinct().joinToString("+"),
        )
    }

    private fun commitParsedNotification(
        pkg: String,
        title: String?,
        body: String,
        channelId: String,
        postTime: Long,
        result: NotificationParse,
        deferredForAccessibility: Boolean,
    ) {
        val verdict: String
        val reason: String
        when (result) {
            is NotificationParse.Parsed -> {
                val payment = result.payment
                val lowConfidence = payment.confidence == ParsedPayment.Confidence.LOW
                val enriched = enrichPaymentDetails(payment, postTime)
                val mergedMerchant = enriched.merchant
                val mergedMethod = enriched.paymentMethod
                val payOrderId = paymentFingerprint(pkg, payment, postTime, 0)
                val inserted = repository.addNotificationEntry(
                    channel = payment.accountType,
                    amountCents = payment.amountCents,
                    isIncome = payment.isIncome,
                    merchant = mergedMerchant,
                    epochMillis = postTime,
                    orderId = payOrderId,
                    rawText = payment.rawText,
                    needsReview = lowConfidence,
                    note = if (lowConfidence) "收支方向未确认，请核对" else "",
                    paymentMethod = mergedMethod,
                )
                Log.i(
                    TAG,
                    "通知入库=$inserted deferred=$deferredForAccessibility channel=${payment.accountType} enrich=${enriched.sourceTag.ifBlank { "无" }}",
                )
                if (inserted) AccessibilityState.notifyLedgerChanged()
                if (deferredForAccessibility && !inserted) {
                    verdict = "无障碍优先"
                    reason = "已由无障碍支付页优先记账，通知自动退让"
                } else {
                    verdict = "已记账"
                    reason = buildString {
                        append(if (payment.isIncome) "收入 " else "支出 ")
                        append(payment.amountCents / 100.0).append(" 元 · ").append(mergedMerchant)
                        if (mergedMethod.isNotBlank()) append(" · 付款方式：").append(mergedMethod)
                        if (enriched.sourceTag.isNotBlank()) append(" · 补全：").append(enriched.sourceTag)
                    }
                }
            }

            is NotificationParse.ParsedMany -> {
                var count = 0
                val seenInBatch = HashMap<String, Int>()
                val seenAmountInBatch = HashMap<String, Int>()
                result.payments.forEachIndexed { idx, payment ->
                    val low = payment.confidence == ParsedPayment.Confidence.LOW
                    val isNewestInMerged = idx == result.payments.lastIndex
                    val enriched = enrichPaymentDetails(
                        payment = payment,
                        postTime = postTime,
                        allowContextualFallback = isNewestInMerged,
                    )
                    val mergedMerchant = enriched.merchant
                    val sig = "${payment.isIncome}|${payment.amountCents}|${payment.merchant}"
                    val occ = seenInBatch.getOrDefault(sig, 0)
                    seenInBatch[sig] = occ + 1
                    val amountSig = "${payment.isIncome}|${payment.amountCents}"
                    val amountOcc = seenAmountInBatch.getOrDefault(amountSig, 0)
                    seenAmountInBatch[amountSig] = amountOcc + 1
                    val payOrderId = paymentFingerprint(pkg, payment, postTime, occ)
                    val inserted = repository.addNotificationEntry(
                        channel = payment.accountType,
                        amountCents = payment.amountCents,
                        isIncome = payment.isIncome,
                        merchant = mergedMerchant,
                        epochMillis = postTime,
                        orderId = payOrderId,
                        rawText = payment.rawText,
                        needsReview = low,
                        note = if (low) "收支方向未确认，请核对" else "",
                        paymentMethod = enriched.paymentMethod,
                        isFromMergedSummary = true,
                        mergedOccurrenceIndex = amountOcc,
                    )
                    if (inserted) count++
                }
                Log.i(TAG, "合并通知入库 $count/${result.payments.size} deferred=$deferredForAccessibility")
                if (count > 0) AccessibilityState.notifyLedgerChanged()
                if (deferredForAccessibility && count == 0) {
                    verdict = "无障碍优先"
                    reason = "已由无障碍支付页优先记账或此前已记，合并通知自动退让"
                } else {
                    verdict = "已记账"
                    reason = "合并通知，共 ${result.payments.size} 笔"
                }
            }

            else -> return
        }

        appendDiagnosticsIfOn(postTime, pkg, title, body, verdict, reason, channelId)
    }

    private fun appendDiagnosticsIfOn(
        postTime: Long,
        packageName: String,
        title: String?,
        body: String,
        verdict: String,
        reason: String,
        channelId: String,
    ) {
        if (repository.isNotificationDiagnosticsOn()) {
            repository.appendNotificationLog(
                NotificationLogEntry(
                    timeMillis = postTime,
                    packageName = packageName,
                    title = title.orEmpty(),
                    text = body,
                    verdict = verdict,
                    reason = reason,
                    channelId = channelId,
                ),
            )
        }
    }

    /**
     * 通知渠道 id。
     * 这是个比标题更硬的结构性信号 —— 微信支付走的是它自己的渠道，
     * 和聊天消息不是一个渠道。诊断页会显示出来，方便排查和后续做渠道白名单。
     */
    internal fun channelIdOf(sbn: StatusBarNotification): String =
        runCatching { sbn.notification?.channelId.orEmpty() }.getOrDefault("")

    private fun firstNonBlank(vararg values: CharSequence?): String? =
        values.firstOrNull { !it.isNullOrBlank() }?.toString()

    /**
     * 内容指纹，用于去重。
     * 同一分钟内的相同内容只记一条 —— 通知被更新（比如「支付中」→「支付成功」）时会重复投递。
     */
    internal fun fingerprint(
        packageName: String,
        title: String?,
        body: String,
        postTime: Long,
    ): String {
        val bucket = postTime / 60_000L
        val raw = "$packageName|$title|$body|$bucket"
        val digest = MessageDigest.getInstance("SHA-1").digest(raw.toByteArray(Charsets.UTF_8))
        return "notif-" + digest.joinToString("") { "%02x".format(it) }.take(24)
    }

    /**
     * 基于单笔支付语义生成去重指纹（同一分钟内单条升级为 [N条] 合并通知时保持一致）。
     */
    internal fun paymentFingerprint(
        packageName: String,
        payment: ParsedPayment,
        postTime: Long,
        occurrenceIndex: Int = 0,
    ): String = Companion.paymentFingerprint(packageName, payment, postTime, occurrenceIndex)

    companion object {
        private const val TAG = "PaymentNotif"
        const val ACCESSIBILITY_PRIORITY_DELAY_MS = 3_500L
        const val REALTIME_NOTIF_MAX_AGE_MS = 8_000L
        private val MERGED_PREFIX_REGEX = Regex("""^\[\d+\s*条\]""")
        private val REDUNDANCY_STRIP_REGEX = Regex("""[\s:：]+""")

        /**
         * 判断当前实时支付通知是否应短延迟礼让无障碍支付页先落库。
         * 只对刚到达的实时通知启用；历史补拉通知（`onListenerConnected`）或待确认通知直接处理。
         */
        internal fun shouldDeferForAccessibility(
            accessibilityConnected: Boolean,
            accessibilityCaptureEnabled: Boolean,
            postTimeMillis: Long,
            nowMillis: Long,
            isNeedsReview: Boolean,
        ): Boolean =
            accessibilityConnected &&
                accessibilityCaptureEnabled &&
                !isNeedsReview &&
                (nowMillis - postTimeMillis in -5_000L..REALTIME_NOTIF_MAX_AGE_MS)

        /**
         * 从通知的多个字段里合并提取正文，但严格剔除跨字段的镜像重复
         * （如 `EXTRA_TEXT="[2条]微信支付：已支付¥49.90"` 与 `tickerText="微信支付：已支付¥49.90"`），
         * 防止合并通知把同一笔金额拆成两笔重复记账。
         */
        internal fun extractNotificationBody(
            title: String?,
            text: String?,
            bigText: String?,
            subText: String?,
            infoText: String?,
            summaryText: String?,
            textLines: List<String>,
            tickerText: String?,
        ): String {
            val cleanText = text?.trim().orEmpty()
            val cleanBig = bigText?.trim().orEmpty()
            val cleanLines = textLines.map { it.trim() }.filter { it.isNotEmpty() }
            val mergedPrefix = MERGED_PREFIX_REGEX.find(cleanText)?.value
                ?: MERGED_PREFIX_REGEX.find(cleanBig)?.value
                ?: ""

            val primary: String = when {
                cleanLines.isNotEmpty() -> {
                    val joined = cleanLines.joinToString(" ")
                    if (mergedPrefix.isNotEmpty() && !MERGED_PREFIX_REGEX.containsMatchIn(joined)) {
                        "$mergedPrefix$joined"
                    } else {
                        joined
                    }
                }
                cleanBig.isNotEmpty() && cleanText.isNotEmpty() -> {
                    val normText = normalizeForRedundancy(cleanText, title)
                    val normBig = normalizeForRedundancy(cleanBig, title)
                    when {
                        normBig.contains(normText) -> {
                            if (mergedPrefix.isNotEmpty() && !MERGED_PREFIX_REGEX.containsMatchIn(cleanBig)) {
                                "$mergedPrefix$cleanBig"
                            } else {
                                cleanBig
                            }
                        }
                        normText.contains(normBig) -> cleanText
                        else -> "$cleanText $cleanBig"
                    }
                }
                cleanBig.isNotEmpty() -> cleanBig
                else -> cleanText
            }

            val parts = ArrayList<String>(4)
            if (primary.isNotEmpty()) parts += primary

            val primaryIsMerged = MERGED_PREFIX_REGEX.containsMatchIn(primary)
            val extras = listOf(
                subText?.trim().orEmpty() to false,
                infoText?.trim().orEmpty() to false,
                summaryText?.trim().orEmpty() to false,
                tickerText?.trim().orEmpty() to true,
            )
            for ((raw, isTicker) in extras) {
                if (raw.isEmpty()) continue
                if (isTicker && primary.isNotEmpty() && (primaryIsMerged || primary.any { it.isDigit() })) {
                    continue
                }
                val normCandidate = normalizeForRedundancy(raw, title)
                if (normCandidate.isEmpty()) continue
                val normCurrent = normalizeForRedundancy(parts.joinToString(" "), title)
                if (normCurrent.contains(normCandidate)) continue
                parts += raw
            }
            return parts.joinToString(" ").trim()
        }

        private fun normalizeForRedundancy(raw: String, title: String?): String {
            var s = MERGED_PREFIX_REGEX.replace(raw.trim(), "").trim()
            val t = title?.trim().orEmpty()
            if (t.isNotEmpty() && s.startsWith(t)) {
                s = s.removePrefix(t).trimStart(' ', ':', '：')
            }
            return REDUNDANCY_STRIP_REGEX.replace(s, "")
        }

        internal fun paymentFingerprint(
            packageName: String,
            payment: ParsedPayment,
            postTime: Long,
            occurrenceIndex: Int = 0,
        ): String {
            val bucket = postTime / 60_000L
            val raw = "$packageName|${payment.isIncome}|${payment.amountCents}|${payment.merchant}|$bucket|$occurrenceIndex"
            val digest = MessageDigest.getInstance("SHA-1").digest(raw.toByteArray(Charsets.UTF_8))
            return "notif-pay-" + digest.joinToString("") { "%02x".format(it) }.take(24)
        }
    }
}
