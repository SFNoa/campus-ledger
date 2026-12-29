package com.morchid.ecardledger.ui

import android.app.Application
import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.morchid.ecardledger.accessibility.AccessibilityState
import com.morchid.ecardledger.accessibility.CheckoutDraft
import com.morchid.ecardledger.accessibility.CheckoutDraftCache
import com.morchid.ecardledger.accessibility.PaymentAccessibilityService
import com.morchid.ecardledger.accessibility.PaymentScreenParser
import com.morchid.ecardledger.accessibility.ScreenParseResult
import com.morchid.ecardledger.data.Account
import com.morchid.ecardledger.data.AccountType
import com.morchid.ecardledger.data.AmountExpression
import com.morchid.ecardledger.data.AuthException
import com.morchid.ecardledger.data.BackupManager
import com.morchid.ecardledger.data.BillFileReader
import com.morchid.ecardledger.data.BillImporter
import com.morchid.ecardledger.data.GeminiAssistant
import com.morchid.ecardledger.data.GeminiClient
import com.morchid.ecardledger.data.ImageStore
import com.morchid.ecardledger.data.CaptchaRequiredException
import com.morchid.ecardledger.data.CardInfo
import com.morchid.ecardledger.data.LedgerEntry
import com.morchid.ecardledger.data.LedgerRepository
import com.morchid.ecardledger.data.NotificationLogEntry
import com.morchid.ecardledger.data.school.SchoolProfile
import com.morchid.ecardledger.data.school.SchoolProfileCodec
import com.morchid.ecardledger.data.school.SchoolRegistry
import com.morchid.ecardledger.notification.ForegroundAppResolver
import com.morchid.ecardledger.notification.NotificationParse
import com.morchid.ecardledger.notification.ParsedPayment
import com.morchid.ecardledger.notification.PaymentNotificationParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URL
import java.util.concurrent.atomic.AtomicLong

data class UiState(
    val loggedIn: Boolean = false,
    val loading: Boolean = false,
    val username: String = "",
    val card: CardInfo? = null,
    /** 卡信息只在内存里；App 重启后用它记录「最近一笔流水的余额」兜底展示 */
    val lastKnownBalanceCents: Long? = null,
    val entries: List<LedgerEntry> = emptyList(),
    val lastSync: String? = null,
    val message: String? = null,
    val error: String? = null,
    /** 最近一次左滑删除的账目，供底部 3.5 秒撤回浮层一键恢复 */
    val lastDeletedEntry: LedgerEntry? = null,
    /** 自动同步失败时的**非弹窗**提示：自动动作不该用模态框打扰用户 */
    val syncError: String? = null,
    /**
     * 现在不能同步的原因（频率限制/风控冻结），带「还要等多久」。
     * 非 null 时界面应当禁用同步按钮。
     */
    val syncBlockedReason: String? = null,
    /** 所有账户：校园卡 / 微信 / 支付宝…… */
    val accounts: List<Account> = emptyList(),
    /** null = 看全部账户 */
    val selectedAccountId: String? = null,
    /** 用户是否已授予通知使用权（决定能不能自动记账） */
    val notificationAccessGranted: Boolean = false,
    /** 监听服务此刻是否被系统绑着（同进程标记） */
    val listenerConnected: Boolean = false,
    /** 上次连上的时间，0 = 从没连上 */
    val listenerLastConnectedAt: Long = 0L,

    // ------------------------------------------------ 账单导入
    val importRunning: Boolean = false,
    /** 是加密 zip，等用户输密码 */
    val importNeedPassword: Boolean = false,
    /** 选中的文件名，显示给用户确认选对了 */
    val importFileName: String = "",
    val importMessage: String? = null,
    val importError: String? = null,

    // ------------------------------------------------ 本机账号（App 自己的账号）
    /** 本机账号是否已解锁。冷启动一律为 false —— 所以要输自己设的密码 */
    val unlocked: Boolean = false,
    /** 本机是否已经注册过账号。false 时界面走「注册」，true 时走「登录」 */
    val hasLocalAccount: Boolean = false,
    val localUsername: String = "",
    /** 用户是否明确表示过「先不绑定校园卡」（持久化，不再每次启动都拦） */
    val campusBindSkipped: Boolean = false,
    /** 当前接入的学校名（多校适配后由 SchoolRegistry 提供） */
    val schoolName: String = "",
    /** 当前选中的院校 id（绑定中心的选择器用） */
    val schoolId: String = "",
    /** 当前院校时区（流水日/月/年分组、日期条与统计页统一使用，替换硬编码 Asia/Shanghai） */
    val schoolTimeZoneId: String = "Asia/Shanghai",
    /** 学校统一身份认证的登录页地址（网页登录用） */
    val webLoginUrl: String = "",
    /** 学校 CAS 回调到校园卡站点的地址（多校适配，避免界面硬编码中南大学） */
    val webServiceUrl: String = "",
    /** 校园卡站点域名（用于校验网页登录回传 token 的来源域） */
    val ecardHost: String = "",
    /** 首次运行的权限引导是否走过了 */
    val permissionsOnboarded: Boolean = false,
    /** 是否已把本 App 加入电池优化白名单（不豁免的话后台容易被杀，漏记通知） */
    val batteryExempt: Boolean = false,
    /** 支付通知的发送方白名单（通知标题里出现即认为是支付通知） */
    val notifSenders: List<String> = emptyList(),
    /** 渠道白名单：比标题更硬的结构性信号 */
    val notifChannels: List<String> = emptyList(),
    /** 「通知诊断」是否打开 */
    val notifDiagnostics: Boolean = false,
    /** 最近的判定记录（新的在前）。默认关闭时不记录。 */
    val notifLog: List<NotificationLogEntry> = emptyList(),
    /** 系统无障碍设置里是否已勾选本 App */
    val accessibilityEnabledInSystem: Boolean = false,
    /** 无障碍服务此刻是否连着（同进程标记） */
    val accessibilityConnected: Boolean = false,
    /** 应用内无障碍支付页静默读取开关 */
    val accessibilityCaptureEnabled: Boolean = true,
    /** 系统「使用情况访问权限」是否已开启（免密方案 3 方式 A 可选增强） */
    val usageStatsGranted: Boolean = false,
    /** 免密支付商户/付款方式三层补全开关（方案 1 通知交叉 + 方案 2 小程序标题 + 方案 3 按需前台 App） */
    val passwordlessEnrichEnabled: Boolean = true,
    /** 无障碍页面诊断开关（默认关闭） */
    val accessibilityDiagnostics: Boolean = false,
    /** 无障碍页面诊断记录（仅记录支付相关页，不记录聊天） */
    val accessibilityLog: List<NotificationLogEntry> = emptyList(),
    /**
     * 各账户**当前**余额（账户 id → 分）。
     *
     * 和 `Account.balanceCents` 的区别：微信/支付宝是「快照 + 快照之后的流水」，
     * 所以通知抓进来的收支会让余额跟着动。
     */
    val accountBalances: Map<String, Long> = emptyMap(),
    /** 只看「待确认」的记录（通知抓来的、金额没认出来的那些） */
    val reviewOnly: Boolean = false,
    /**
     * 学校要求的验证码图片（PNG 字节）。
     *
     * 非 null 表示"登录被验证码拦住了，等用户填"。
     * 2026-10 学校更新统一身份认证后，不带验证码的登录一律失败。
     */
    val captchaImage: ByteArray? = null,

    /**
     * 正在自动恢复学校登录。
     *
     * 同步失败（token 过期）时置 true → 界面弹出一个小窗，靠 WebView 里还活着的会话
     * 秒拿一个新 token → 拿到后自动关闭并重试同步。用户看到的就是"闪了一下就好了"。
     */
    val restoringLogin: Boolean = false,

    // ------------------------------------------------ 资产页
    /** 今日收支 + 省钱计划额度 */
    val today: LedgerRepository.TodayTotals = LedgerRepository.TodayTotals(0, 0, 0),
    /** 顶部轮换图（`asset:` 或 `file:` 引用） */
    val heroImages: List<String> = emptyList(),
    /** 头像引用；空串表示没设 */
    val avatarRef: String = "",
    /** 今日流水（资产页用；按时间倒序） */
    val todayEntries: List<LedgerEntry> = emptyList(),
    /** 主题色枚举名；空串 = 默认水色 */
    val themeAccent: String = "",
    /** 存下来的每日额度（分）：即使用户选了「自由支出」也保留着，切回来还在 */
    val budgetSavedCents: Long = 0,
    /** 省钱计划周期：每日额度 / 月度总预算 */
    val budgetPeriod: LedgerRepository.BudgetPeriod = LedgerRepository.BudgetPeriod.DAILY,
    /** 存下来的月度总预算（分） */
    val monthlyBudgetSavedCents: Long = 0,
    /** 本月总预算进度摘要 */
    val monthBudget: LedgerRepository.MonthBudgetSummary = LedgerRepository.MonthBudgetSummary(0, 0, 1),
    /** 底色枚举名；空串 = 默认半透明 */
    val themeBase: String = "",
    /** 资产隐私掩码开关：true 时在资产页隐藏总资产和账户余额为 **** */
    val balanceHidden: Boolean = false,
    /** 用户自定义分类（`"一级"` 或 `"一级/二级"`） */
    val customCategories: List<String> = emptyList(),
    /** 用户标签库（不含 `#` 前缀） */
    val userTags: List<String> = com.morchid.ecardledger.data.EntryTags.DEFAULT_TAGS,
    /** 当前院校是否已实测 / 是否为用户自定义 */
    val schoolVerified: Boolean = true,
    val schoolCustom: Boolean = false,
    /** 可选高校全集（内置 + 用户自定义） */
    val availableSchools: List<SchoolProfile> = SchoolRegistry.all,
    /** 校园卡最新状态摘要（冻结/挂失/待圈存余额） */
    val cardStatus: LedgerRepository.CardStatusSummary = LedgerRepository.CardStatusSummary(),
    /** 自定义院校连通性测试状态 */
    val schoolProbeLoading: Boolean = false,
    val schoolProbeResult: String? = null,
    /** 导出 / 加密备份 / 恢复进行中 */
    val backupBusy: Boolean = false,
    /** 自定义账户的附加银行/尾号匹配规则（accountId → 规则文本） */
    val accountMatchRules: Map<String, String> = emptyMap(),

    // ------------------------------------------------ 多模型 AI 助手（纯可选 BYOK）
    val geminiConfigured: Boolean = false,
    val geminiKeyMasked: String = "",
    val configuredAiProviders: Set<String> = emptySet(),
    val geminiProviderId: String = GeminiClient.DEFAULT_PROVIDER_ID,
    val geminiProtocol: GeminiClient.ApiProtocol = GeminiClient.ApiProtocol.GEMINI_INTERACTIONS,
    val geminiModel: String = GeminiClient.DEFAULT_MODEL,
    val geminiBaseUrl: String = GeminiClient.DEFAULT_BASE_URL,
    val geminiTesting: Boolean = false,
    val geminiTestResult: String? = null,
    val aiParsing: Boolean = false,
    val aiParsedEntries: List<GeminiAssistant.AiParsedEntry> = emptyList(),
    val aiParseError: String? = null,
    val aiInsightLoading: Boolean = false,
    val aiInsightPeriodKey: String = "",
    val aiInsight: GeminiAssistant.SpendingInsight? = null,
    val aiInsightError: String? = null,
    val aiRangeLoading: Boolean = false,
    val aiRangeLabel: String = "",
    val aiRangeInsight: GeminiAssistant.SpendingInsight? = null,
    val aiRangeError: String? = null,
) {

    /**
     * 需要提醒用户去开自启动：**权限给了，但服务没绑上**。
     * 留 2 分钟宽限，避免刚开机、服务还没绑好时误报。
     */
    val listenerNeedsAttention: Boolean
        get() = notificationAccessGranted &&
            !listenerConnected &&
            (listenerLastConnectedAt == 0L ||
                System.currentTimeMillis() - listenerLastConnectedAt > 120_000L)

    /** 自检面板上显示的文字 */
    val listenerLastConnectedText: String
        get() = if (listenerLastConnectedAt == 0L) {
            "从未连上"
        } else {
            java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
                .format(java.util.Date(listenerLastConnectedAt))
        }

    /** 当前筛选下要显示的记录 */
    val visibleEntries: List<LedgerEntry>
        get() {
            var list = entries
            if (reviewOnly) list = list.filter { it.kind == LedgerRepository.KIND_NEEDS_REVIEW }
            if (selectedAccountId != null) list = list.filter { it.accountId == selectedAccountId }
            return list
        }

    /** 待确认（通知没解析出金额）的条数，界面上要提示用户去补 */
    val needsReviewCount: Int
        get() = entries.count { it.kind == LedgerRepository.KIND_NEEDS_REVIEW }

    fun accountOf(id: String): Account? = accounts.firstOrNull { it.id == id }
}

class LedgerViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = LedgerRepository(app)
    private val geminiClient = GeminiClient()
    private val geminiAssistant = GeminiAssistant(geminiClient)
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** token 失效弹小窗恢复成功后，是否紧接着自动重试刚才中断的同步 */
    private var retrySyncAfterRestore = false
    private var retryRestoreQuiet = false

    /** 后台 IO 刷新节流与保序：合并高频触发的 refresh()，避免主线程 SQLite 卡顿与旧快照倒灌 */
    private val refreshSeq = AtomicLong(0L)
    private var appliedRefreshSeq = 0L
    private var refreshJob: Job? = null

    init {
        // 先恢复持久化的网页会话，再构造初始状态，避免冷启动瞬间误判 loggedIn
        repo.restoreWebCredential()
        val saved = repo.savedCredentials()
        val profile = repo.schoolProfile()
        // 冷启动第一帧只读极轻量的身份/开关/外观键值（避免首帧闪烁错误主题色或空轮换图）；
        // 账目、账户聚合余额、今日收支、预算与诊断日志等较重 SQLite 查询统一由 refresh() 在 Dispatchers.IO 补齐。
        _state.value = UiState(
            // 网页登录没有密码可存，但 token 也算绑定成功 —— 否则「我的」页永远显示未绑定
            loggedIn = saved != null || repo.hasCampusCredential(),
            username = saved?.first.orEmpty(),
            lastKnownBalanceCents = repo.lastKnownBalanceCents(),
            // 记住登录：注册/解锁过就一直保持，只有主动点「锁定」才要重新输密码。
            // （用户明确反馈「每次进入都要重新输入密码 很麻烦」）
            unlocked = repo.hasLocalAccount() && repo.isSessionUnlocked(),
            hasLocalAccount = repo.hasLocalAccount(),
            localUsername = repo.localUsername().orEmpty(),
            campusBindSkipped = repo.isCampusBindSkipped(),
            schoolName = profile.displayName,
            schoolId = repo.schoolId,
            webLoginUrl = profile.casLoginUrl,
            webServiceUrl = profile.ecardServiceUrl,
            ecardHost = runCatching { URL(profile.ecardBaseUrl).host }.getOrDefault(""),
            permissionsOnboarded = repo.isPermissionsOnboarded(),
            batteryExempt = isBatteryExempt(),
            notifDiagnostics = repo.isNotificationDiagnosticsOn(),
            heroImages = repo.heroImages(),
            avatarRef = repo.avatarRef(),
            themeAccent = repo.themeAccent(),
            themeBase = repo.themeBase(),
            balanceHidden = repo.isBalanceHidden(),
        )
        // 记录、账户、余额、今日收支、预算与诊断日志…… 全部在 Dispatchers.IO 异步填上
        refresh()
        // 监听后台通知 / 无障碍静默记账的落库信号，消除切回本 App 瞬间的读写竞态
        viewModelScope.launch {
            AccessibilityState.ledgerVersion.drop(1).collect {
                refresh()
            }
        }
        // 还没有本机账号、或还没解锁时不该自动同步 —— 用户还没真正进到 App 里。
        // 用 quiet 模式：失败只在内联位置提示，不弹对话框打断用户。
        // 网页登录拿到的 token 也算凭据：否则走这条路的人永远等不到启动自动同步
        if (_state.value.unlocked && repo.hasCampusCredential() &&
            LedgerRepository.shouldAutoSync(repo.lastSyncMillis(), System.currentTimeMillis())
        ) {
            syncNow(quiet = true)
        }
    }

    /** 首次登录：验证凭据 + 同步流水；学校要验证码时先返回图片，用户填完再调一次 */
    fun login(
        username: String,
        password: String,
        remember: Boolean,
        captcha: String? = null,
    ) {
        if (username.isBlank() || password.isEmpty()) {
            _state.value = _state.value.copy(error = "请填写学号和密码")
            return
        }
        _state.value = _state.value.copy(loading = true, error = null, message = null)
        viewModelScope.launch {
            try {
                val outcome = repo.sync(username, password, manual = true, captcha = captcha)
                // 被频率限制拦住：这次**没发任何请求**，直接告诉用户等多久
                outcome.throttled?.let {
                    _state.value = _state.value.copy(loading = false, error = it)
                    return@launch
                }
                val saved = if (remember) repo.saveCredentials(username, password) else false
                _state.value = _state.value.copy(
                    loading = false,
                    loggedIn = true,
                    username = username,
                    card = outcome.card,
                    entries = repo.allEntries(),
                    lastSync = repo.lastSyncText(),
                    captchaImage = null,
                    // 密钥库不可用时只提示一句，不影响已经成功的登录
                    message = (outcome.message ?: "") + if (remember && !saved) {
                        "\n\n注意：密码没能保存到本机（系统密钥库不可用），下次打开需要重新登录。"
                    } else {
                        ""
                    },
                )
            } catch (e: CaptchaRequiredException) {
                // 学校要验证码：把图给用户看，登录状态先不动
                _state.value = _state.value.copy(
                    loading = false,
                    captchaImage = e.image,
                    error = "学校要求输入验证码，填好后点登录",
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    loading = false,
                    error = e.message ?: e.javaClass.simpleName,
                )
            }
        }
    }

    /**
     * 网页登录成功：接住 token、立刻查一次卡，确认能用就把账户点亮。
     *
     * 这条路绕开了学校的图形码和短信多因子 —— 那些验证全部在 WebView 里由学校页面完成，
     * App 只拿最终结果。
     */
    fun acceptWebToken(token: String) {
        val shouldRetrySync = retrySyncAfterRestore
        val retryQuiet = retryRestoreQuiet
        retrySyncAfterRestore = false
        _state.value = _state.value.copy(loading = true, error = null, restoringLogin = false)
        viewModelScope.launch {
            val card = withContext(Dispatchers.IO) { repo.acceptWebToken(token) }
            refresh()
            if (card != null) {
                if (shouldRetrySync) {
                    _state.value = _state.value.copy(loading = false, card = card)
                    // 刚拿到新 token，自动重试刚才中断的同步（最多重试一次，避免死循环）
                    syncNow(quiet = retryQuiet, allowAutoRestore = false)
                } else {
                    _state.value = _state.value.copy(
                        loading = false,
                        card = card,
                        message = "校园卡已通过网页登录绑定（余额 ¥" + yuan(card.balanceCents) + "）",
                    )
                }
            } else {
                _state.value = _state.value.copy(
                    loading = false,
                    error = "拿到了 token 但取不到校园卡数据，可能已失效，请再登一次",
                )
            }
        }
    }

    /**
     * 手动清零登录/同步冷却。
     *
     * 退避本意是保护账号（连续失败会被学校风控冻结），但它也会把正常用户锁在门外。
     * 给它一个显式的逃生门：用户知道自己为什么失败、也愿意再试一次时，让他能重来。
     */
    fun resetSyncThrottle() {
        runCatching { repo.resetThrottle() }
        refresh()
        _state.value = _state.value.copy(message = "已重置登录冷却，可以立即重试")
    }

    /** 用户主动关掉"恢复登录"的小窗 */
    fun dismissRestore() {
        retrySyncAfterRestore = false
        _state.value = _state.value.copy(restoringLogin = false)
    }

    /** 换一张验证码（重新取图即可，图片挂在会话上） */
    fun refreshCaptcha() {
        viewModelScope.launch {
            val image = withContext(Dispatchers.IO) { repo.fetchCaptchaImage() }
            _state.value = _state.value.copy(
                captchaImage = image,
                error = if (image == null) "取验证码失败，检查网络后点「换一张」" else null,
            )
        }
    }

    /**
     * 同步流水。
     *
     * @param quiet 自动同步用：失败只写 [UiState.syncError]（内联提示），不弹对话框；
     *              成功也不弹「新增 N 条」的提示。手动点「同步」时传 false。
     */
    fun syncNow(
        quiet: Boolean = false,
        allowAutoRestore: Boolean = true,
        daysBack: Int? = null,
    ) {
        // 凭据有两条来源：本机存的账号密码，或者网页登录拿到的 token
        // （网页登录没有密码可存，但 token 在内存里就是有效凭据）
        if (!repo.hasCampusCredential()) {
            _state.value = _state.value.copy(
                error = if (quiet) null else "还没有校园卡凭据，去绑定中心用网页登录一次",
                syncError = if (quiet) "没有校园卡凭据，无法自动同步" else null,
            )
            return
        }
        val saved = repo.savedCredentials() ?: Pair("", "")
        val targetDays = daysBack ?: LedgerRepository.recommendedSyncDays(
            repo.lastSyncMillis(),
            System.currentTimeMillis(),
        )
        _state.value = _state.value.copy(
            loading = true, error = null, message = null, syncError = null,
        )
        viewModelScope.launch {
            try {
                val outcome = repo.sync(
                    saved.first,
                    saved.second,
                    daysBack = targetDays,
                    manual = !quiet,
                )
                val throttleNotice = outcome.throttled
                refresh()
                _state.value = _state.value.copy(
                    loading = false,
                    card = outcome.card,
                    lastKnownBalanceCents = repo.lastKnownBalanceCents(),
                    // 手动点同步被限流 → 用「提示」弹窗说清等多久；
                    // 自动同步被限流 → 只做内联提示，不打断用户
                    message = when {
                        quiet -> null
                        throttleNotice != null -> throttleNotice
                        else -> outcome.message
                    },
                    syncError = if (quiet) throttleNotice else null,
                )
            } catch (e: AuthException) {
                val text = e.message ?: "登录态已失效，请重新登录"
                // 手动同步遇到 token 失效（或仅靠网页登录且会话失效）时，
                // 弹出内嵌网页小窗借 WebView 会话自动拿新 token 并重试同步
                val canRestore = allowAutoRestore &&
                    _state.value.unlocked &&
                    _state.value.webServiceUrl.isNotBlank() &&
                    (!quiet || repo.savedCredentials() == null)
                if (canRestore) {
                    retrySyncAfterRestore = true
                    retryRestoreQuiet = quiet
                    _state.value = _state.value.copy(
                        loading = false,
                        loggedIn = repo.hasCampusCredential(),
                        restoringLogin = true,
                        error = null,
                        syncError = null,
                        syncBlockedReason = repo.throttleDescription(manual = true),
                    )
                } else {
                    _state.value = _state.value.copy(
                        loading = false,
                        loggedIn = repo.hasCampusCredential(),
                        error = if (quiet) null else text,
                        syncError = if (quiet) text else null,
                        syncBlockedReason = repo.throttleDescription(manual = true),
                    )
                }
            } catch (e: Exception) {
                val text = e.message ?: e.javaClass.simpleName
                _state.value = _state.value.copy(
                    loading = false,
                    error = if (quiet) null else text,
                    syncError = if (quiet) text else null,
                    syncBlockedReason = repo.throttleDescription(manual = true),
                )
            }
        }
    }

    private data class RefreshSnapshot(
        val loggedIn: Boolean,
        val entries: List<LedgerEntry>,
        val lastSync: String?,
        val accounts: List<Account>,
        val notificationAccessGranted: Boolean,
        val listenerConnected: Boolean,
        val listenerLastConnectedAt: Long,
        val syncBlockedReason: String?,
        val schoolName: String,
        val schoolId: String,
        val schoolTimeZoneId: String,
        val webLoginUrl: String,
        val webServiceUrl: String,
        val ecardHost: String,
        val batteryExempt: Boolean,
        val notifSenders: List<String>,
        val notifChannels: List<String>,
        val notifLog: List<NotificationLogEntry>,
        val accessibilityEnabledInSystem: Boolean,
        val accessibilityConnected: Boolean,
        val accessibilityCaptureEnabled: Boolean,
        val usageStatsGranted: Boolean,
        val passwordlessEnrichEnabled: Boolean,
        val accessibilityDiagnostics: Boolean,
        val accessibilityLog: List<NotificationLogEntry>,
        val accountBalances: Map<String, Long>,
        val today: LedgerRepository.TodayTotals,
        val heroImages: List<String>,
        val avatarRef: String,
        val todayEntries: List<LedgerEntry>,
        val themeAccent: String,
        val themeBase: String,
        val balanceHidden: Boolean,
        val budgetSavedCents: Long,
        val budgetPeriod: LedgerRepository.BudgetPeriod,
        val monthlyBudgetSavedCents: Long,
        val monthBudget: LedgerRepository.MonthBudgetSummary,
        val customCategories: List<String>,
        val userTags: List<String>,
        val schoolVerified: Boolean,
        val schoolCustom: Boolean,
        val availableSchools: List<SchoolProfile>,
        val cardStatus: LedgerRepository.CardStatusSummary,
        val accountMatchRules: Map<String, String>,
        val geminiConfigured: Boolean,
        val geminiKeyMasked: String,
        val configuredAiProviders: Set<String>,
        val geminiProviderId: String,
        val geminiProtocol: GeminiClient.ApiProtocol,
        val geminiModel: String,
        val geminiBaseUrl: String,
    )

    private fun loadRefreshSnapshot(): RefreshSnapshot {
        val accounts = repo.accounts()
        val entries = repo.allEntries()
        val enabledIds = accounts.filter { it.enabled }.map { it.id }.toSet()
        // 今日明细与今日合计严格共享同一份查询结果（排除待确认、内部转账及未启用账户）
        val todayList = repo.todayEntries(enabledIds)
        val todayTotals = repo.todayTotals(todayList)
        val monthBudget = repo.monthBudgetSummary(enabledIds)
        // 各账户余额走 SQL SUM 聚合，不受 entries 2000 条查询上限截断
        val balances = accounts.associate { it.id to repo.currentBalanceCents(it) }
        val profile = repo.schoolProfile()
        return RefreshSnapshot(
            loggedIn = repo.hasCampusCredential(),
            entries = entries,
            lastSync = repo.lastSyncText(),
            accounts = accounts,
            notificationAccessGranted = hasNotificationAccess(),
            listenerConnected = com.morchid.ecardledger.notification.ListenerState.connected,
            listenerLastConnectedAt = repo.listenerLastConnectedAt(),
            syncBlockedReason = repo.throttleDescription(manual = true),
            schoolName = profile.displayName,
            schoolId = repo.schoolId,
            schoolTimeZoneId = profile.timeZoneId,
            webLoginUrl = profile.casLoginUrl,
            webServiceUrl = profile.ecardServiceUrl,
            ecardHost = runCatching { URL(profile.ecardBaseUrl).host }.getOrDefault(""),
            batteryExempt = isBatteryExempt(),
            notifSenders = repo.senders(),
            notifChannels = repo.channels(),
            notifLog = repo.notificationLog(),
            accessibilityEnabledInSystem = hasAccessibilityAccess(),
            accessibilityConnected = AccessibilityState.connected,
            accessibilityCaptureEnabled = repo.isAccessibilityCaptureEnabled(),
            usageStatsGranted = hasUsageStatsAccess(),
            passwordlessEnrichEnabled = repo.isPasswordlessEnrichEnabled(),
            accessibilityDiagnostics = repo.isAccessibilityDiagnosticsOn(),
            accessibilityLog = repo.accessibilityLog(),
            accountBalances = balances,
            today = todayTotals,
            heroImages = repo.heroImages(),
            avatarRef = repo.avatarRef(),
            todayEntries = todayList,
            themeAccent = repo.themeAccent(),
            themeBase = repo.themeBase(),
            balanceHidden = repo.isBalanceHidden(),
            budgetSavedCents = repo.dailyBudgetCents(),
            budgetPeriod = repo.budgetPeriod(),
            monthlyBudgetSavedCents = repo.monthlyBudgetCents(),
            monthBudget = monthBudget,
            customCategories = repo.customCategories(),
            userTags = repo.userTags(),
            schoolVerified = profile.verified,
            schoolCustom = profile.custom,
            availableSchools = repo.allSchools(),
            cardStatus = repo.lastCardStatus(),
            accountMatchRules = repo.accountMatchRules(),
            geminiConfigured = repo.hasGeminiApiKey(),
            geminiKeyMasked = repo.maskedGeminiApiKey(),
            configuredAiProviders = repo.configuredAiProviders(),
            geminiProviderId = repo.geminiProviderId(),
            geminiProtocol = repo.geminiProtocol(),
            geminiModel = repo.geminiModel(),
            geminiBaseUrl = repo.geminiBaseUrl(),
        )
    }

    private fun applyRefreshSnapshot(seq: Long, snap: RefreshSnapshot) {
        if (seq < appliedRefreshSeq) return
        appliedRefreshSeq = seq
        // 使用 StateFlow.update 仅合并数据库派生字段，绝不覆盖异步期间写入的 message / error / loading 等瞬态字段
        _state.update { current ->
            current.copy(
                loggedIn = snap.loggedIn,
                entries = snap.entries,
                lastSync = snap.lastSync,
                accounts = snap.accounts,
                notificationAccessGranted = snap.notificationAccessGranted,
                listenerConnected = snap.listenerConnected,
                listenerLastConnectedAt = snap.listenerLastConnectedAt,
                syncBlockedReason = snap.syncBlockedReason,
                schoolName = snap.schoolName,
                schoolId = snap.schoolId,
                schoolTimeZoneId = snap.schoolTimeZoneId,
                webLoginUrl = snap.webLoginUrl,
                webServiceUrl = snap.webServiceUrl,
                ecardHost = snap.ecardHost,
                batteryExempt = snap.batteryExempt,
                notifSenders = snap.notifSenders,
                notifChannels = snap.notifChannels,
                notifLog = snap.notifLog,
                accessibilityEnabledInSystem = snap.accessibilityEnabledInSystem,
                accessibilityConnected = snap.accessibilityConnected,
                accessibilityCaptureEnabled = snap.accessibilityCaptureEnabled,
                usageStatsGranted = snap.usageStatsGranted,
                passwordlessEnrichEnabled = snap.passwordlessEnrichEnabled,
                accessibilityDiagnostics = snap.accessibilityDiagnostics,
                accessibilityLog = snap.accessibilityLog,
                accountBalances = snap.accountBalances,
                today = snap.today,
                heroImages = snap.heroImages,
                avatarRef = snap.avatarRef,
                todayEntries = snap.todayEntries,
                themeAccent = snap.themeAccent,
                themeBase = snap.themeBase,
                balanceHidden = snap.balanceHidden,
                budgetSavedCents = snap.budgetSavedCents,
                budgetPeriod = snap.budgetPeriod,
                monthlyBudgetSavedCents = snap.monthlyBudgetSavedCents,
                monthBudget = snap.monthBudget,
                customCategories = snap.customCategories,
                userTags = snap.userTags,
                schoolVerified = snap.schoolVerified,
                schoolCustom = snap.schoolCustom,
                availableSchools = snap.availableSchools,
                cardStatus = snap.cardStatus,
                accountMatchRules = snap.accountMatchRules,
                geminiConfigured = snap.geminiConfigured,
                geminiKeyMasked = snap.geminiKeyMasked,
                configuredAiProviders = snap.configuredAiProviders,
                geminiProviderId = snap.geminiProviderId,
                geminiProtocol = snap.geminiProtocol,
                geminiModel = snap.geminiModel,
                geminiBaseUrl = snap.geminiBaseUrl,
            )
        }
    }

    /** 在后台 IO 线程刷新所有 SQLite 派生状态，切回 App 或高频编辑时不再阻塞主线程掉帧 */
    fun refresh() {
        val seq = refreshSeq.incrementAndGet()
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val snap = withContext(Dispatchers.IO) { loadRefreshSnapshot() }
            applyRefreshSnapshot(seq, snap)
        }
    }

    private suspend fun refreshAndAwait(): RefreshSnapshot {
        val seq = refreshSeq.incrementAndGet()
        val snap = withContext(Dispatchers.IO) { loadRefreshSnapshot() }
        applyRefreshSnapshot(seq, snap)
        return snap
    }

    /** 补拉近 1 年校园卡历史流水（跳过默认增量窗口） */
    fun syncFullCampusHistory() {
        syncNow(quiet = false, allowAutoRestore = true, daysBack = 365)
    }

    /** 主动打开网页登录续签校园卡 token（不丢失已同步的历史记录） */
    fun renewCampusWebLogin() {
        if (_state.value.webServiceUrl.isBlank()) {
            _state.value = _state.value.copy(error = "当前学校未配置网页登录地址")
            return
        }
        retrySyncAfterRestore = true
        retryRestoreQuiet = false
        _state.value = _state.value.copy(restoringLogin = true, error = null, message = null)
    }

    fun saveCustomSchool(profile: SchoolProfile, selectAfterSave: Boolean = false): SchoolProfile? {
        if (profile.displayName.isBlank()) {
            _state.value = _state.value.copy(error = "请填写学校名称")
            return null
        }
        if (SchoolRegistry.normalizeBaseUrl(profile.casBaseUrl).isEmpty()) {
            _state.value = _state.value.copy(error = "统一身份认证域名格式不正确（示例：https://ca.xxx.edu.cn）")
            return null
        }
        if (SchoolRegistry.normalizeBaseUrl(profile.ecardBaseUrl).isEmpty()) {
            _state.value = _state.value.copy(error = "一卡通域名格式不正确（示例：https://ecard.xxx.edu.cn）")
            return null
        }
        val saved = repo.saveCustomSchool(profile)
        if (selectAfterSave) {
            repo.schoolId = saved.id
        }
        refresh()
        _state.value = _state.value.copy(
            schoolProbeResult = null,
            message = "已保存自定义院校「${saved.displayName}」",
        )
        return saved
    }

    fun deleteCustomSchool(id: String) {
        if (repo.deleteCustomSchool(id)) {
            refresh()
            _state.value = _state.value.copy(message = "已删除该自定义院校")
        }
    }

    fun importCustomSchoolJson(raw: String): SchoolProfile? {
        val parsed = SchoolProfileCodec.decodeSingle(raw)
        if (parsed == null) {
            _state.value = _state.value.copy(error = "配置格式不正确，请粘贴由本 App 复制的完整学校配置文本")
            return null
        }
        val saved = repo.saveCustomSchool(parsed)
        refresh()
        _state.value = _state.value.copy(message = "已导入自定义院校「${saved.displayName}」")
        return saved
    }

    fun probeSchool(profile: SchoolProfile) {
        if (SchoolRegistry.normalizeBaseUrl(profile.casBaseUrl).isEmpty()) {
            _state.value = _state.value.copy(
                schoolProbeLoading = false,
                schoolProbeResult = "请先填写有效的统一身份认证域名（示例：https://ca.xxx.edu.cn）",
            )
            return
        }
        _state.value = _state.value.copy(schoolProbeLoading = true, schoolProbeResult = null)
        viewModelScope.launch {
            val result = repo.probeSchool(profile)
            _state.value = _state.value.copy(
                schoolProbeLoading = false,
                schoolProbeResult = result.summary,
            )
        }
    }

    fun clearSchoolProbeResult() {
        _state.value = _state.value.copy(schoolProbeLoading = false, schoolProbeResult = null)
    }

    // ---------------------------------------------------------------- 数据导出与加密备份/恢复

    fun exportCsvToUri(uri: android.net.Uri) {
        _state.value = _state.value.copy(backupBusy = true, error = null, message = null)
        viewModelScope.launch {
            try {
                val count = withContext(Dispatchers.IO) {
                    val (bytes, total) = repo.exportCsvBytes()
                    val resolver = getApplication<Application>().contentResolver
                    val out = resolver.openOutputStream(uri)
                        ?: throw IllegalStateException("无法写入目标文件")
                    out.use { it.write(bytes) }
                    total
                }
                _state.value = _state.value.copy(
                    backupBusy = false,
                    message = "已导出 $count 笔账目到 CSV（UTF-8 格式，Excel / WPS 可直接打开）",
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    backupBusy = false,
                    error = "导出 CSV 失败：${e.message ?: "请检查存储空间或重新选择位置"}",
                )
            }
        }
    }

    fun exportEncryptedBackupToUri(uri: android.net.Uri, password: String) {
        BackupManager.validateBackupPassword(password)?.let { msg ->
            _state.value = _state.value.copy(error = msg)
            return
        }
        _state.value = _state.value.copy(backupBusy = true, error = null, message = null)
        viewModelScope.launch {
            try {
                val count = withContext(Dispatchers.IO) {
                    val (bytes, total) = repo.exportEncryptedBackup(password)
                    val resolver = getApplication<Application>().contentResolver
                    val out = resolver.openOutputStream(uri)
                        ?: throw IllegalStateException("无法写入备份文件")
                    out.use { it.write(bytes) }
                    total
                }
                _state.value = _state.value.copy(
                    backupBusy = false,
                    message = "已完成加密全量备份（共 $count 笔账目，已采用 AES-256-GCM 加密；不含登录密码和校园卡凭据）。请妥善保存文件和备份密码。",
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    backupBusy = false,
                    error = "创建加密备份失败：${e.message ?: "请重试"}",
                )
            }
        }
    }

    fun restoreEncryptedBackupFromUri(
        uri: android.net.Uri,
        password: String,
        mode: BackupManager.RestoreMode = BackupManager.RestoreMode.MERGE,
    ) {
        if (password.isBlank()) {
            _state.value = _state.value.copy(error = "请输入备份时设置的密码")
            return
        }
        _state.value = _state.value.copy(backupBusy = true, error = null, message = null)
        viewModelScope.launch {
            try {
                val summary = withContext(Dispatchers.IO) {
                    val resolver = getApplication<Application>().contentResolver
                    val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw BackupManager.BackupException("无法读取所选备份文件")
                    repo.restoreEncryptedBackup(bytes, password, mode)
                }
                refresh()
                val modeLabel = if (mode == BackupManager.RestoreMode.REPLACE) "覆盖恢复" else "合并恢复"
                val skipNote = if (summary.entriesSkipped > 0) "，跳过已存在 ${summary.entriesSkipped} 笔" else ""
                _state.value = _state.value.copy(
                    backupBusy = false,
                    message = "${modeLabel}完成：恢复 ${summary.accountsRestored} 个账户、写入 ${summary.entriesInserted} 笔账目$skipNote。",
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    backupBusy = false,
                    error = e.message ?: "恢复失败，请确认备份密码与文件是否正确",
                )
            }
        }
    }

    /** 批量删除（一次性清掉一堆待确认的旧消息） */
    fun deleteEntries(orderIds: Collection<String>) {
        if (orderIds.isEmpty()) return
        val n = repo.deleteEntries(orderIds)
        refresh()
        _state.value = _state.value.copy(message = "已删除 $n 条记录")
    }

    /** 待确认的记录 id（供「全部清理」用） */
    fun pendingReviewIds(): List<String> =
        repo.allEntries()
            .filter { it.kind == LedgerRepository.KIND_NEEDS_REVIEW }
            .map { it.orderId }

    // ---------------------------------------------------------------- 通知来源与诊断

    fun setNotificationDiagnostics(on: Boolean) {
        repo.setNotificationDiagnostics(on)
        refresh()
        _state.value = _state.value.copy(
            message = if (on) {
                "已打开通知诊断。之后收到的微信/支付宝通知都会记下标题和判定结果" +
                    "（只存本机，方便排查为什么某条没记上）。"
            } else {
                "已关闭通知诊断。"
            },
        )
    }

    /** 把某个发送方加进白名单 —— 诊断页看到没认出来的标题时用 */
    fun addSender(sender: String) {
        val added = repo.addSender(sender)
        refresh()
        _state.value = _state.value.copy(
            message = if (added) {
                "已把「$sender」加入支付通知白名单。之后来自它的通知就会正常识别。"
            } else {
                "「$sender」已经在白名单里了。"
            },
        )
    }

    fun removeSender(sender: String) {
        repo.removeSender(sender)
        refresh()
        _state.value = _state.value.copy(message = "已从白名单移除「$sender」")
    }

    fun resetSenders() {
        repo.resetSenders()
        refresh()
        _state.value = _state.value.copy(message = "白名单已恢复默认")
    }

    /**
     * 把某个**通知渠道**加进白名单。
     *
     * 渠道比标题硬：微信支付的通知走独立渠道，和聊天消息不是一个渠道。
     * 诊断页里能看到每条通知的渠道 id。
     */
    fun addChannel(channelId: String) {        val added = repo.addChannel(channelId)
        refresh()
        _state.value = _state.value.copy(
            message = if (added) {
                "已把渠道「$channelId」加入白名单。这个渠道上的通知都会被当成支付通知。"
            } else {
                "渠道「$channelId」已经在白名单里了。"
            },
        )
    }

    fun removeChannel(channelId: String) {
        repo.removeChannel(channelId)
        refresh()
        _state.value = _state.value.copy(message = "已移除渠道白名单「$channelId」")
    }

    fun resetChannels() {
        repo.resetChannels()
        refresh()
        _state.value = _state.value.copy(message = "渠道白名单已清空")
    }

    // ---------------------------------------------------------------- 资产页

    /**
     * 设置每日平均花费上限（省钱计划）。
     * 传空或 0 表示取消计划。
     */
    fun setDailyBudget(yuanText: String) {
        val cents = if (yuanText.isBlank()) {
            0L
        } else {
            parseYuanToCents(yuanText, allowZero = true) ?: run {
                _state.value = _state.value.copy(error = "每日额度要填一个有效的非负数字")
                return
            }
        }
        repo.setDailyBudget(cents)
        refresh()
        _state.value = _state.value.copy(
            message = if (cents == 0L) {
                "已取消省钱计划，不再提醒每日花费。"
            } else {
                "省钱计划已设定：每天平均不超过 ¥" + "%.2f".format(cents / 100.0) +
                    "。今天已花 ¥" + "%.2f".format(repo.todayTotals().spentCents / 100.0) + "。"
            },
        )
    }

    /** 切换花费方式：省钱计划 / 自由支出（**额度保留**，不清空） */
    fun setBudgetMode(enabled: Boolean) {
        repo.setBudgetEnabled(enabled)
        refresh()
    }

    /** 切换预算周期：每日省钱计划 / 月度总预算 */
    fun setBudgetPeriod(period: LedgerRepository.BudgetPeriod) {
        repo.setBudgetPeriod(period)
        val saved = if (period == LedgerRepository.BudgetPeriod.MONTHLY) {
            repo.monthlyBudgetCents()
        } else {
            repo.dailyBudgetCents()
        }
        if (saved > 0L) repo.setBudgetEnabled(true)
        refresh()
    }

    /** 设置月度总预算 */
    fun setMonthlyBudget(yuanText: String) {
        val cents = if (yuanText.isBlank()) {
            0L
        } else {
            parseYuanToCents(yuanText, allowZero = true) ?: run {
                _state.value = _state.value.copy(error = "月度预算要填一个有效的非负数字")
                return
            }
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repo.setMonthlyBudget(cents) }
            val summary = refreshAndAwait().monthBudget
            _state.update {
                it.copy(
                    message = if (cents == 0L) {
                        "已取消月度总预算。"
                    } else {
                        "月度总预算已设定：每月 ¥" + "%.2f".format(cents / 100.0) +
                            "。本月已花 ¥" + "%.2f".format(summary.spentCents / 100.0) +
                            "，剩余 ${summary.remainingDaysInMonth} 天日均可用 ¥" +
                            "%.2f".format(summary.dailyAllowanceCents / 100.0) + "。"
                    },
                )
            }
        }
    }

    /** 换底色（白/半透明/雾灰/深青） */
    fun setThemeBase(name: String) {
        repo.setThemeBase(name)
        _state.update { it.copy(themeBase = name, message = "底色已切换") }
        refresh()
    }

    /** 一键切换资产隐私掩码（隐藏/显示总资产与各账户余额） */
    fun toggleBalanceHidden() {
        val next = !_state.value.balanceHidden
        repo.setBalanceHidden(next)
        _state.update { it.copy(balanceHidden = next) }
    }

    /** 换主题色（持久化；界面由 MainActivity 按这个值重建主题） */
    fun setThemeAccent(name: String) {
        repo.setThemeAccent(name)
        _state.update { it.copy(themeAccent = name, message = "主题色已切换") }
        refresh()
    }

    /** 把用户选的图加进顶部轮换；失败会给提示 */
    fun addHeroImage(uri: android.net.Uri) {
        viewModelScope.launch {
            val ref = withContext(Dispatchers.IO) {
                ImageStore.importFromUri(getApplication(), uri, "hero")
            }
            if (ref == null) {
                _state.update { it.copy(error = "这张图读不出来，换一张试试") }
                return@launch
            }
            withContext(Dispatchers.IO) { repo.addHeroImage(ref) }
            refresh()
            _state.update { it.copy(message = "已加入顶部轮换图") }
        }
    }

    fun removeHeroImage(ref: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                repo.removeHeroImage(ref)
                pruneOrphanImages()
            }
            refresh()
            _state.update { it.copy(message = "已移除这张轮换图") }
        }
    }

    fun resetHeroImages() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                repo.resetHeroImages()
                pruneOrphanImages()
            }
            refresh()
            _state.update { it.copy(message = "轮换图已恢复成预置的两张") }
        }
    }

    /** 一键切换到 Gemini 星辉极光美术风格（星云底色 + 星辉渐变主题色 + 极光星云顶图） */
    fun applyGeminiArtTheme() = applyBrandTheme(BrandThemePreset.GEMINI)

    /** 一键切换到指定 AI 品牌主题套装（底色 + 主题色 + 专属矢量头图） */
    fun applyBrandTheme(preset: BrandThemePreset) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                repo.setThemeBase(preset.base.name)
                repo.setThemeAccent(preset.accent.name)
                repo.setSingleHeroImage(preset.heroRef)
            }
            refresh()
            _state.update {
                it.copy(
                    themeBase = preset.base.name,
                    themeAccent = preset.accent.name,
                    message = "已切换为「${preset.label}」主题风格",
                )
            }
        }
    }

    /** 一键恢复默认方舟风（半透明底色 + 水色主题色 + 默认两张风景头图） */
    fun resetDefaultTheme() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                repo.setThemeBase(AkBase.FROST.name)
                repo.setThemeAccent(AkAccent.AQUA.name)
                repo.resetHeroImages()
                pruneOrphanImages()
            }
            refresh()
            _state.update {
                it.copy(
                    themeBase = AkBase.FROST.name,
                    themeAccent = AkAccent.AQUA.name,
                    message = "已恢复默认方舟水色风格",
                )
            }
        }
    }

    /** 上传头像（成功后自动清理已被替换的旧孤儿头像文件） */
    fun setAvatar(uri: android.net.Uri) {
        viewModelScope.launch {
            val ref = withContext(Dispatchers.IO) {
                ImageStore.importFromUri(getApplication(), uri, "avatar")
            }
            if (ref == null) {
                _state.update { it.copy(error = "这张图读不出来，换一张试试") }
                return@launch
            }
            withContext(Dispatchers.IO) {
                repo.setAvatar(ref)
                pruneOrphanImages()
            }
            refresh()
            _state.update { it.copy(message = "头像已更新") }
        }
    }

    private fun pruneOrphanImages() {
        val active = buildList {
            addAll(repo.heroImages())
            val avatar = repo.avatarRef()
            if (avatar.isNotBlank()) add(avatar)
        }
        ImageStore.pruneOrphans(getApplication(), active)
    }

    fun clearNotificationLog() {
        repo.clearNotificationLog()
        refresh()
    }

    /** 诊断记录已复制到剪贴板 */
    fun notifyDiagnosticsCopied() {
        _state.value = _state.value.copy(
            message = "诊断记录已复制到剪贴板。若发现真实支付通知被忽略，可按其标题加入上方的来源白名单。",
        )
    }

    // ---------------------------------------------------------------- 账单导入

    /**
     * 导入账单。第一次调用可以不传密码；如果是加密 zip，会回到「等密码」状态，
     * 用户输完密码再调一次即可。
     */
    fun importBill(uri: android.net.Uri, password: String? = null) {
        _state.value = _state.value.copy(
            importRunning = true,
            importNeedPassword = false,
            importMessage = null,
            importError = null,
        )
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching { readAndImport(uri, password) }
                    .getOrElse { "读取失败：${it.message ?: it.javaClass.simpleName}" }
            }
            when (outcome) {
                null -> Unit // 成功，readAndImport 里已经把状态写好了
                NEED_PASSWORD -> _state.value = _state.value.copy(
                    importRunning = false,
                    importNeedPassword = true,
                )
                else -> _state.value = _state.value.copy(
                    importRunning = false,
                    importError = outcome,
                )
            }
        }
    }

    /** @return null 表示成功（状态已写好）；返回字符串表示错误信息 */
    private fun readAndImport(uri: android.net.Uri, password: String?): String? {
        val app = getApplication<Application>()
        val name = queryDisplayName(uri)
        val bytes = app.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: return "读不到这个文件（可能是权限被回收了，重新选一次）"

        return when (val read = BillFileReader.read(name, bytes, password)) {
            is BillFileReader.Result.NeedPassword -> NEED_PASSWORD
            is BillFileReader.Result.Failed -> read.reason
            is BillFileReader.Result.Rows -> {
                val parsed = BillImporter.parseRows(read.rows)
                importParsed(parsed, fromZipNote = "XLSX：${read.innerName}", fileName = name)
            }
            is BillFileReader.Result.Text -> {
                val parsed = BillImporter.parseText(read.content)
                importParsed(
                    parsed = parsed,
                    fromZipNote = if (read.fromZip) "压缩包里的 ${read.innerName}" else "",
                    fileName = name,
                )
            }
        }
    }

    /** 解析结果入库并写好界面提示；返回 null 表示成功，否则是错误信息 */
    private fun importParsed(
        parsed: BillImporter.Result,
        fromZipNote: String,
        fileName: String,
    ): String? {
        if (parsed.records.isEmpty()) {
            val why = parsed.warnings.firstOrNull() ?: "没解析出任何记录"
            return "这份文件里没找到账单记录：$why"
        }
        val wechatBefore = repo.account(com.morchid.ecardledger.data.AccountIds.WECHAT)?.let { repo.currentBalanceCents(it) }
        val wechatSnapBefore = repo.balanceSnapshotAt(com.morchid.ecardledger.data.AccountIds.WECHAT)
        val summary = repo.importBill(
            records = parsed.records,
            platformLabel = parsed.platform.label,
            skippedRows = parsed.skippedRows,
            warnings = parsed.warnings,
        )
        logBillImportAudit(parsed, summary, wechatBefore, wechatSnapBefore)
        val text = buildString {
            append("${summary.platformLabel}账单导入完成\n\n")
            append("新增 ${summary.imported} 条")
            if (summary.reconciledPending > 0) {
                append("\n补全 ${summary.reconciledPending} 条待确认：红包/转账通知没有金额，账单里有")
            }
            if (summary.alreadyImported > 0) {
                append("\n其中 ${summary.alreadyImported} 条之前已经导入过")
            }
            if (summary.duplicateOfNotification > 0) {
                append("\n合并 ${summary.duplicateOfNotification} 条：实时自动记账已抓到过同一笔")
                if (summary.enrichedExisting > 0) {
                    append("（其中 ${summary.enrichedExisting} 条已用官方账单回填商户/商品/付款方式）")
                }
            }
            if (summary.skippedRows > 0) {
                append("\n忽略 ${summary.skippedRows} 行：不计收支、已关闭、或表尾汇总")
            }
            if (fromZipNote.isNotBlank()) append("\n\n来源：$fromZipNote")
            append("\n\n提示：导入的历史账单不会重复改变当前余额，余额仍以你最近一次校准后的流水为准。")
        }
        refresh()
        _state.value = _state.value.copy(
            importRunning = false,
            importNeedPassword = false,
            importFileName = fileName,
            importMessage = text,
        )
        return null
    }

    /** 输出脱敏结构化账单导入审计日志（仅统计分类/金额/状态/付款方式，不记录交易对方或商品名） */
    private fun logBillImportAudit(
        parsed: BillImporter.Result,
        summary: LedgerRepository.ImportSummary,
        wechatBefore: Long?,
        wechatSnapAt: Long,
    ) {
        runCatching {
            val tag = "BillImportAudit"
            val wechatAfter = repo.account(com.morchid.ecardledger.data.AccountIds.WECHAT)?.let { repo.currentBalanceCents(it) }
            android.util.Log.i(
                tag,
                "SUMMARY platform=${parsed.platform.name} parsed=${parsed.records.size} " +
                    "transfers=${parsed.records.count { it.isTransfer }} " +
                    "inCents=${parsed.incomeCents} outCents=${parsed.expenseCents} " +
                    "imported=${summary.imported} dupAuto=${summary.duplicateOfNotification} " +
                    "enriched=${summary.enrichedExisting} reconciledPending=${summary.reconciledPending} " +
                    "alreadyImported=${summary.alreadyImported} skipped=${summary.skippedRows} " +
                    "wechatBefore=$wechatBefore wechatAfter=$wechatAfter wechatSnapAt=$wechatSnapAt",
            )
            // 按付款方式汇总收支，快速识别银行卡/零钱通是否混入微信账户
            val byMethod = parsed.records.groupBy { it.method.ifBlank { "(空)" } }
            for ((method, rows) in byMethod.entries.sortedByDescending { it.value.size }) {
                val inc = rows.filter { it.direction == BillImporter.Direction.INCOME }.sumOf { it.amountCents }
                val exp = rows.filter { it.direction == BillImporter.Direction.EXPENSE }.sumOf { it.amountCents }
                android.util.Log.i(tag, "METHOD method=$method count=${rows.size} inCents=$inc outCents=$exp")
            }
            // 按交易状态汇总（重点标出含退款/退还状态）
            val byStatus = parsed.records.groupBy { it.status.ifBlank { "(空)" } }
            for ((st, rows) in byStatus.entries.sortedByDescending { it.value.size }) {
                val inc = rows.filter { it.direction == BillImporter.Direction.INCOME }.sumOf { it.amountCents }
                val exp = rows.filter { it.direction == BillImporter.Direction.EXPENSE }.sumOf { it.amountCents }
                android.util.Log.i(tag, "STATUS status=$st count=${rows.size} inCents=$inc outCents=$exp")
            }
            // 跳过行按原因 + 类型汇总，并逐条打印非汇总跳过行（如 / 中性交易、零钱充值/提现/零钱通）
            val byReason = parsed.skippedDetails.groupBy { it.reason }
            for ((reason, rows) in byReason) {
                val totalAmt = rows.sumOf { it.amountCents ?: 0L }
                android.util.Log.i(tag, "SKIP_GROUP reason=${reason.name} count=${rows.size} sumCents=$totalAmt")
            }
            parsed.skippedDetails
                .filter { it.reason != BillImporter.SkipReason.SUMMARY_OR_EMPTY }
                .take(120)
                .forEach { s ->
                    android.util.Log.i(
                        tag,
                        "SKIP_ROW row=${s.rowNumber} reason=${s.reason.name} time=${s.timeText} " +
                            "dir=${s.direction} amtCents=${s.amountCents} kind=${s.kind} " +
                            "method=${s.method} status=${s.status}",
                    )
                }
        }
    }

    /** 从 content:// 拿文件名（拿不到就返回空） */
    private fun queryDisplayName(uri: android.net.Uri): String {
        val app = getApplication<Application>()
        return runCatching {
            app.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
            }
        }.getOrNull().orEmpty()
    }

    fun dismissImportNotice() {
        _state.value = _state.value.copy(importMessage = null, importError = null)
    }

    companion object {
        private const val NEED_PASSWORD = "\u0000need-password"
        private val MAX_AMOUNT_YUAN = BigDecimal("100000000") // 1 亿元上限，防溢出

        /**
         * 严格将用户输入的元文本解析为分（使用 BigDecimal，避免 Double 的 NaN / Infinity 和浮点误差）。
         */
        internal fun parseYuanToCents(text: String, allowZero: Boolean = false): Long? =
            AmountExpression.evalToCents(text, allowZero)
    }

    // ---------------------------------------------------------------- 本机账号

    /**
     * 注册本机账号。
     *
     * PBKDF2 要跑 10 万轮（几十到一两百毫秒），所以放到后台线程，
     * 别让它卡住输入框的响应。
     */
    fun registerLocal(username: String, password: String, confirm: String) {
        _state.value = _state.value.copy(loading = true, error = null, message = null)
        viewModelScope.launch {
            val error = withContext(Dispatchers.Default) {
                runCatching { repo.registerLocalAccount(username, password, confirm) }
                    .getOrElse { it.message ?: "注册失败" }
            }
            _state.value = if (error != null) {
                _state.value.copy(loading = false, error = error)
            } else {
                repo.setSessionUnlocked(true)
                _state.value.copy(
                    loading = false,
                    unlocked = true,
                    hasLocalAccount = true,
                    localUsername = repo.localUsername().orEmpty(),
                    message = "账号已创建。接下来可按需开启自动记账权限或绑定账户，也可以直接手动记账。",
                )
            }
        }
    }

    fun loginLocal(username: String, password: String) {
        _state.value = _state.value.copy(loading = true, error = null, message = null)
        viewModelScope.launch {
            val error = withContext(Dispatchers.Default) {
                runCatching { repo.verifyLocalLogin(username, password) }
                    .getOrElse { it.message ?: "登录失败" }
            }
            _state.value = if (error != null) {
                _state.value.copy(loading = false, error = error)
            } else {
                repo.setSessionUnlocked(true)
                _state.value.copy(
                    loading = false,
                    unlocked = true,
                    localUsername = repo.localUsername().orEmpty(),
                )
            }
        }
    }

    /**
     * 锁定 App：下次打开要重新输密码。
     *
     * 注意这是**用户主动**的动作。平时重启/从后台回来都不再要求密码
     * （已按用户反馈改成「记住登录」）。校园卡绑定不受影响。
     */
    fun lockLocal() {
        repo.setSessionUnlocked(false)
        _state.value = _state.value.copy(
            unlocked = false,
            error = null,
            message = null,
            syncError = null,
        )
    }

    /** 「先跳过，稍后再绑定」—— 记下来，别每次启动都拦 */
    fun skipCampusBinding() {
        repo.setCampusBindSkipped(true)
        _state.value = _state.value.copy(campusBindSkipped = true, error = null)
    }

    /** 从主页的「去绑定校园卡」进来 */
    /**
     * 选定院校后再去登录。
     *
     * 真机反馈：绑定中心不该"直接绑中南大学"，应该是用户先添加/选择高校。
     * 好在整条链路本来就是按 schoolId 走的（`CampusCardProviders.of(schoolId)`），
     * 所以这里只要把 schoolId 写进去，后面的登录、同步、账户 id 全都会跟着换。
     */
    fun selectSchool(id: String) {
        repo.schoolId = id
        refresh()
    }

    fun openCampusBinding() {
        repo.setCampusBindSkipped(false)
        _state.value = _state.value.copy(campusBindSkipped = false, error = null, message = null)
    }

    fun changeLocalPassword(oldPassword: String, newPassword: String, confirm: String) {
        _state.value = _state.value.copy(loading = true, error = null, message = null)
        viewModelScope.launch {
            val error = withContext(Dispatchers.Default) {
                runCatching { repo.changeLocalPassword(oldPassword, newPassword, confirm) }
                    .getOrElse { it.message ?: "修改失败" }
            }
            _state.value = if (error != null) {
                _state.value.copy(loading = false, error = error)
            } else {
                _state.value.copy(loading = false, message = "密码已更新")
            }
        }
    }

    // ---------------------------------------------------------------- 账户

    /** 通知使用权是否已授予。App 自己开不了，只能引导用户去系统设置里勾。 */
    fun hasNotificationAccess(): Boolean = runCatching {
        val app = getApplication<Application>()
        NotificationManagerCompat.getEnabledListenerPackages(app).contains(app.packageName)
    }.getOrDefault(false)

    /** 系统无障碍服务里是否已勾选本 App 的支付页读取服务 */
    fun hasAccessibilityAccess(): Boolean = runCatching {
        val app = getApplication<Application>()
        val enabled = Settings.Secure.getString(
            app.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ).orEmpty()
        val fullName = "${app.packageName}/${PaymentAccessibilityService::class.java.name}"
        val shortName = "${app.packageName}/.accessibility.PaymentAccessibilityService"
        enabled.split(':').any { entry ->
            entry.equals(fullName, ignoreCase = true) ||
                entry.equals(shortName, ignoreCase = true) ||
                (entry.startsWith(app.packageName + "/") && entry.endsWith("PaymentAccessibilityService"))
        }
    }.getOrDefault(false)

    fun setAccessibilityCaptureEnabled(on: Boolean) {
        repo.setAccessibilityCaptureEnabled(on)
        refresh()
        _state.value = _state.value.copy(
            message = if (on) "已启用支付页无障碍静默读取" else "已暂停支付页无障碍读取（通知记账不受影响）",
        )
    }

    /** 系统「使用情况访问权限」是否已授予（用于免密方案 3 方式 A 单点识别前台消费 App） */
    fun hasUsageStatsAccess(): Boolean =
        ForegroundAppResolver.hasUsageStatsAccess(getApplication())

    fun setPasswordlessEnrichEnabled(on: Boolean) {
        repo.setPasswordlessEnrichEnabled(on)
        refresh()
        _state.value = _state.value.copy(
            message = if (on) {
                "已启用免密支付商户补全（银行/商户通知交叉 + 小程序标题 + 按需前台应用）"
            } else {
                "已关闭免密支付商户补全（常规通知与无障碍支付页读取不受影响）"
            },
        )
    }

    fun setAccessibilityDiagnostics(on: Boolean) {
        repo.setAccessibilityDiagnostics(on)
        refresh()
        _state.value = _state.value.copy(
            message = if (on) {
                "已打开无障碍页面诊断。仅记录微信/支付宝的支付相关页，绝不记录聊天内容。"
            } else {
                "已关闭无障碍页面诊断。"
            },
        )
    }

    fun clearAccessibilityLog() {
        repo.clearAccessibilityLog()
        refresh()
    }

    /**
     * 模拟一次「微信收银台（带付款方式）→ 支付成功页（无付款方式）」的两阶段无障碍自检。
     */
    fun simulateAccessibilityFlow() {
        if (!repo.isChannelEnabled(AccountType.WECHAT)) {
            repo.enableChannelAccount(AccountType.WECHAT)
        }
        val now = System.currentTimeMillis()
        val draftRes = PaymentScreenParser.parse(
            packageName = "com.tencent.mm",
            windowClassName = null,
            rawTexts = listOf("瑞幸咖啡(自检)", "¥", "18.50", "付款方式", "招商银行储蓄卡(1234)", "确认支付"),
        )
        if (draftRes is ScreenParseResult.Draft) {
            CheckoutDraftCache.put(
                CheckoutDraft(
                    channel = draftRes.channel,
                    amountCents = draftRes.amountCents,
                    merchant = draftRes.merchant,
                    paymentMethod = draftRes.paymentMethod,
                    capturedAtMillis = now,
                ),
            )
        }
        val confirmRes = PaymentScreenParser.parse(
            packageName = "com.tencent.mm",
            windowClassName = null,
            rawTexts = listOf("支付成功", "瑞幸咖啡(自检)", "¥", "18.50", "完成"),
        )
        if (confirmRes !is ScreenParseResult.Confirmed) {
            _state.value = _state.value.copy(error = "自检解析失败：未识别支付成功页")
            return
        }
        val draft = CheckoutDraftCache.consumeMatching(confirmRes.channel, confirmRes.amountCents, now + 2_000L)
        val method = confirmRes.paymentMethod.ifBlank { draft?.paymentMethod.orEmpty() }
        val merchant = if (LedgerRepository.isGenericMerchant(confirmRes.merchant) && !draft?.merchant.isNullOrBlank()) {
            draft!!.merchant
        } else {
            confirmRes.merchant
        }
        val outcome = repo.recordAccessibilityPayment(
            channel = confirmRes.channel,
            pageKind = confirmRes.pageKind,
            amountCents = confirmRes.amountCents,
            isIncome = confirmRes.isIncome,
            merchant = merchant,
            paymentMethod = method,
            nowMillis = now + 2_000L,
            rawSummary = confirmRes.rawSummary,
        )
        refresh()
        _state.value = _state.value.copy(
            message = when (outcome) {
                LedgerRepository.AccessibilityRecordOutcome.INSERTED ->
                    "无障碍自检成功：已静默记入「$merchant」¥18.50，备注「付款方式：$method」"
                LedgerRepository.AccessibilityRecordOutcome.ENRICHED ->
                    "无障碍自检成功：已与现有记录融合并补全备注「付款方式：$method」"
                else ->
                    "无障碍自检完成（状态：${outcome.name}），近 3 分钟内同金额记录已自动去重"
            },
        )
    }

    /**
     * 本 App 是否已被允许忽略电池优化。
     * 不豁免的话，系统可能在后台把通知监听服务杀掉，导致漏记。
     */
    fun isBatteryExempt(): Boolean = runCatching {
        val app = getApplication<Application>()
        val power = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        power.isIgnoringBatteryOptimizations(app.packageName)
    }.getOrDefault(false)

    /** 首次权限引导走完了（或用户明确跳过） */
    fun completePermissionsOnboarding() {
        repo.setPermissionsOnboarded(true)
        _state.value = _state.value.copy(permissionsOnboarded = true, error = null, message = null)
    }

    fun selectAccount(accountId: String?) {
        _state.value = _state.value.copy(selectedAccountId = accountId)
    }

    /** 切换「只看待确认」筛选 */
    fun toggleReviewOnly() {
        _state.value = _state.value.copy(reviewOnly = !_state.value.reviewOnly)
    }

    /** 一键清理所有待确认记录（通知误抓的旧消息） */
    fun deleteAllPendingReview() {
        val ids = pendingReviewIds()
        if (ids.isEmpty()) {
            _state.value = _state.value.copy(message = "没有待确认的记录")
            return
        }
        val n = repo.deleteEntries(ids)
        refresh()
        _state.value = _state.value.copy(message = "已清理 $n 条待确认记录")
    }

    fun setChannelEnabled(type: AccountType, enabled: Boolean) {
        runCatching { repo.setChannelEnabled(type, enabled) }
            .onFailure { _state.value = _state.value.copy(error = it.message ?: "开启失败") }
        refresh()
    }

    /** 微信/支付宝余额是手动维护的（拿不到自动余额） */
    fun setAccountBalance(accountId: String, balanceYuanText: String) {
        val cents = parseYuanToCents(balanceYuanText, allowZero = true)
        if (cents == null) {
            _state.value = _state.value.copy(error = "余额请填不小于 0 的有效数字")
            return
        }
        repo.setAccountBalance(accountId, cents)
        refresh()
        _state.value = _state.value.copy(message = "余额已更新")
    }

    /** 新增自定义账户（现金 / 银行卡 / 花呗等），可选附带「银行 + 尾号」匹配规则 */
    fun addCustomAccount(
        name: String,
        initialBalanceYuanText: String = "0",
        matchRule: String = "",
    ) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) {
            _state.value = _state.value.copy(error = "账户名称不能为空")
            return
        }
        val cents = if (initialBalanceYuanText.isBlank()) {
            0L
        } else {
            parseYuanToCents(initialBalanceYuanText, allowZero = true) ?: run {
                _state.value = _state.value.copy(error = "初始余额请填不小于 0 的有效数字")
                return
            }
        }
        val created = repo.addCustomAccount(cleanName, cents, matchRule)
        val desc = com.morchid.ecardledger.data.PaymentAccountMatcher.describeAccountMatch(
            created.name,
            matchRule,
        )
        refresh()
        _state.value = _state.value.copy(
            message = if (desc != null) {
                "已新增账户「${created.name}」（微信/支付宝识别到「$desc」时将自动归入此账户）"
            } else {
                "已新增账户「${created.name}」"
            },
        )
    }

    fun setAccountMatchRule(accountId: String, rule: String) {
        if (!repo.setAccountMatchRule(accountId, rule)) return
        val acc = repo.account(accountId)
        val desc = acc?.let {
            com.morchid.ecardledger.data.PaymentAccountMatcher.describeAccountMatch(it.name, rule)
        }
        refresh()
        _state.value = _state.value.copy(
            message = if (desc != null) {
                "已更新匹配规则：微信/支付宝识别到「$desc」时自动归入「${acc.name}」"
            } else {
                "已清除附加匹配规则"
            },
        )
    }

    fun rerouteHistoryByPaymentMethod() {
        val moved = repo.rerouteHistoryByPaymentMethod()
        refresh()
        _state.value = _state.value.copy(
            message = if (moved > 0) {
                "已按付款方式将 $moved 笔历史账目归入对应银行卡/自定义账户"
            } else {
                "没有发现需要重新归类的历史账目（已匹配或未包含可识别的银行/尾号）"
            },
        )
    }

    fun renameCustomAccount(accountId: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) {
            _state.value = _state.value.copy(error = "账户名称不能为空")
            return
        }
        if (repo.renameCustomAccount(accountId, clean)) {
            refresh()
            _state.value = _state.value.copy(message = "账户已改名为「$clean」")
        }
    }

    fun setCustomAccountEnabled(accountId: String, enabled: Boolean) {
        repo.setCustomAccountEnabled(accountId, enabled)
        refresh()
    }

    fun deleteCustomAccount(accountId: String) {
        if (repo.deleteCustomAccount(accountId)) {
            refresh()
            _state.value = _state.value.copy(message = "已删除该自定义账户")
        } else {
            _state.value = _state.value.copy(error = "该账户下已有流水记录，无法直接删除；可以先关闭停用开关。")
        }
    }

    // ---------------------------------------------------------------- 内部转账

    /** 手动标记/取消"内部转账"（不计入收支） */
    fun setManualTransfer(orderId: String, on: Boolean) {
        repo.markAsTransfer(orderId, on)
        refresh()
    }

    fun unpairTransfer(groupId: String) {
        repo.unpairTransfer(groupId)
        refresh()
        _state.value = _state.value.copy(message = "已解除配对，这两笔会重新计入收支统计")
    }

    /** 导入账单/刚开启通知之后，把之前没配上的补一遍 */
    fun pairTransfersNow() {
        val groups = repo.rebuildTransferPairs()
        refresh()
        _state.value = _state.value.copy(
            message = if (groups > 0) "又配对出 $groups 笔内部转账" else "没有新的可配对记录",
        )
    }

    fun transferGroup(groupId: String): List<LedgerEntry> = repo.transferGroup(groupId)

    // ---------------------------------------------------------------- 通知自检

    /**
     * 模拟一条支付通知，验证「通知 → 解析 → 入库」链路是否通。
     * 真机上没法随便造一条微信通知，所以给用户一个自检入口。
     */
    fun simulateNotification(channel: AccountType, title: String, body: String) {
        val pkg = if (channel == AccountType.WECHAT) "com.tencent.mm" else "com.eg.android.AlipayGphone"
        val now = System.currentTimeMillis()

        when (val result = PaymentNotificationParser.parse(pkg, title, body, repo.senders())) {
            // 与支付无关——自检时要把这件事说清楚，不然用户以为「怎么没反应」
            NotificationParse.Ignore -> {
                _state.value = _state.value.copy(
                    message = "这条通知与支付无关，已自动忽略（普通聊天中提到金额不会误记账）。",
                )
            }

            is NotificationParse.NeedsReview -> {
                val inserted = repo.addNotificationEntry(
                    channel = result.accountType,
                    amountCents = 0,
                    isIncome = false,
                    merchant = "待确认",
                    epochMillis = now,
                    orderId = "sim-$now",
                    rawText = result.rawText,
                    needsReview = true,
                    note = result.reason,
                )
                refresh()
                _state.value = _state.value.copy(
                    message = if (inserted) {
                        "自检成功：这条通知本身不带金额，已记成「待确认」。\n\n${result.reason}"
                    } else {
                        "这条已存在，没有重复记"
                    },
                )
            }

            is NotificationParse.Parsed -> {
                val payment = result.payment
                val inserted = repo.addNotificationEntry(
                    channel = payment.accountType,
                    amountCents = payment.amountCents,
                    isIncome = payment.isIncome,
                    merchant = payment.merchant,
                    epochMillis = now,
                    orderId = "sim-$now",
                    rawText = payment.rawText,
                    needsReview = payment.confidence == ParsedPayment.Confidence.LOW,
                    note = if (payment.confidence == ParsedPayment.Confidence.LOW) {
                        "方向未确认（自检）"
                    } else {
                        "自检生成"
                    },
                )
                refresh()
                _state.value = _state.value.copy(
                    message = if (inserted) {
                        "自检成功：${payment.merchant} ${payment.amountCents / 100.0} 元，" +
                            "已记入${if (payment.accountType == AccountType.WECHAT) "微信" else "支付宝"}"
                    } else {
                        "这条已存在，没有重复记"
                    },
                )
            }

            is NotificationParse.ParsedMany -> {
                var count = 0
                result.payments.forEachIndexed { i, payment ->
                    val inserted = repo.addNotificationEntry(
                        channel = payment.accountType,
                        amountCents = payment.amountCents,
                        isIncome = payment.isIncome,
                        merchant = payment.merchant,
                        epochMillis = now,
                        orderId = "sim-$now-$i",
                        rawText = payment.rawText,
                        needsReview = payment.confidence == ParsedPayment.Confidence.LOW,
                        note = "自检生成（合并通知）",
                    )
                    if (inserted) count++
                }
                refresh()
                _state.value = _state.value.copy(
                    message = "自检成功：合并通知共 ${result.payments.size} 笔，记入 $count 笔",
                )
            }
        }
    }

    fun setCategory(orderId: String, category: String, applyToHistory: Boolean = false) {
        val count = repo.updateCategory(orderId, category, applyToHistory)
        refresh()
        if (applyToHistory && count > 1) {
            _state.value = _state.value.copy(message = "已记住分类规则，并同步归类 $count 条历史同名流水")
        }
    }

    /** 给单条账目设置多标签（同时把新出现的标签加入用户标签库） */
    fun setEntryTags(orderId: String, tags: List<String>) {
        tags.forEach { repo.addUserTag(it) }
        repo.updateTags(orderId, tags)
        refresh()
    }

    /** 新增自定义分类（支持只填一级，或填一级 + 二级） */
    fun addCustomCategory(topCategory: String, subCategory: String = "") {
        val full = com.morchid.ecardledger.data.AutoCategory.normalizeCustom(topCategory, subCategory)
        if (full.isEmpty()) {
            _state.value = _state.value.copy(error = "分类名不能为空")
            return
        }
        val added = repo.addCustomCategory(topCategory, subCategory)
        refresh()
        _state.value = _state.value.copy(
            message = if (added) "已添加自定义分类「$full」" else "分类「$full」已存在",
        )
    }

    fun removeCustomCategory(fullCategory: String) {
        repo.removeCustomCategory(fullCategory)
        refresh()
        _state.value = _state.value.copy(message = "已移除自定义分类「$fullCategory」")
    }

    fun addUserTag(tag: String) {
        val clean = com.morchid.ecardledger.data.EntryTags.normalize(tag)
        if (clean.isEmpty()) {
            _state.value = _state.value.copy(error = "标签名不能为空")
            return
        }
        val added = repo.addUserTag(clean)
        refresh()
        _state.value = _state.value.copy(
            message = if (added) "已添加标签 #$clean" else "标签 #$clean 已存在",
        )
    }

    fun removeUserTag(tag: String) {
        repo.removeUserTag(tag)
        refresh()
        _state.value = _state.value.copy(message = "已移除标签 #$tag（历史账目上的标签保留）")
    }

    /**
     * 给一笔记录改名。
     *
     * 账单/通知里的名字经常没法看（「商户消费」「微信支付转账」「POS消费」），
     * 改成自己认得的说法（「三食堂」「充饭卡」）是刚需。
     */
    fun renameEntry(orderId: String, newName: String, applyToHistory: Boolean = false) {
        val name = newName.trim()
        if (name.isEmpty()) {
            _state.value = _state.value.copy(error = "名称不能为空")
            return
        }
        val count = repo.updateMerchant(orderId, name, applyToHistory)
        refresh()
        _state.value = _state.value.copy(
            message = if (applyToHistory && count > 1) {
                "已改名为「$name」，并同步更新 $count 条历史同名流水"
            } else {
                "已改名为「$name」"
            },
        )
    }

    /** 全字段编辑一笔账目（金额支持四则算式、收支方向、名称、分类、备注、归属账户、时间与可选标签） */
    fun updateEntry(
        orderId: String,
        amountYuanText: String,
        isIncome: Boolean,
        merchant: String,
        category: String,
        note: String,
        accountId: String,
        epochMillis: Long,
        applyToHistory: Boolean = false,
        tags: List<String>? = null,
    ) {
        val cents = parseYuanToCents(amountYuanText, allowZero = false)
        if (cents == null || cents <= 0L) {
            _state.value = _state.value.copy(error = "金额要填大于 0 的有效数字或算式")
            return
        }
        tags?.forEach { repo.addUserTag(it) }
        val count = repo.updateEntry(
            orderId = orderId,
            amountCents = cents,
            isIncome = isIncome,
            merchant = merchant.trim(),
            category = category.ifBlank { "其他" },
            note = note.trim(),
            accountId = accountId,
            epochMillis = epochMillis,
            applyToHistory = applyToHistory,
            tags = tags,
        )
        refresh()
        _state.value = _state.value.copy(
            message = if (applyToHistory && count > 1) {
                "账目已更新，并同步应用到 $count 条历史同名流水"
            } else {
                "账目详情已更新"
            },
        )
    }

    /**
     * 补全一条「待确认」记录：用户手动填金额 + 选支出/收入。
     *
     * 补完之后它就是一条正常账目，**账户余额会自动跟着更新**
     * （余额是「快照 + 快照之后的流水」算出来的，不需要另外改余额）。
     */
    fun confirmEntry(
        orderId: String,
        amountYuanText: String,
        isIncome: Boolean,
        category: String,
    ) {
        val cents = parseYuanToCents(amountYuanText, allowZero = false)
        if (cents == null || cents <= 0L) {
            _state.value = _state.value.copy(error = "金额要填大于 0 的有效数字")
            return
        }
        repo.confirmEntry(
            orderId = orderId,
            amountCents = cents,
            isIncome = isIncome,
            category = category,
        )
        refresh()
        _state.value = _state.value.copy(message = "已补全，余额已跟着更新")
    }

    fun addManualEntry(
        amountYuanText: String,
        isIncome: Boolean,
        merchant: String,
        category: String,
        note: String,
        accountId: String? = null,
        epochMillis: Long = System.currentTimeMillis(),
        tags: List<String> = emptyList(),
    ) {
        val cents = parseYuanToCents(amountYuanText, allowZero = false)
        if (cents == null || cents <= 0L) {
            _state.value = _state.value.copy(error = "金额要填大于 0 的有效数字或算式")
            return
        }
        tags.forEach { repo.addUserTag(it) }
        // accountId 为空时用仓库默认（校园卡账户）
        val target = accountId ?: repo.campusAccountId()
        repo.addManualEntry(
            amountCents = cents,
            isIncome = isIncome,
            merchant = merchant.trim(),
            category = category,
            note = note.trim(),
            epochMillis = epochMillis,
            accountId = target,
            tags = tags,
        )
        val accountName = repo.account(target)?.name ?: "账户"
        _state.value = _state.value.copy(message = "已记一笔（$accountName）")
        refresh()
    }

    /** 手动记一笔内部转账（一次生成转出 + 转入配对两条，不计入收支） */
    fun addManualTransfer(
        fromAccountId: String,
        toAccountId: String,
        amountYuanText: String,
        note: String = "",
        epochMillis: Long = System.currentTimeMillis(),
    ) {
        if (fromAccountId == toAccountId) {
            _state.value = _state.value.copy(error = "转出账户和转入账户不能相同")
            return
        }
        val cents = parseYuanToCents(amountYuanText, allowZero = false)
        if (cents == null || cents <= 0L) {
            _state.value = _state.value.copy(error = "金额要填大于 0 的有效数字或算式")
            return
        }
        repo.addManualTransfer(
            fromAccountId = fromAccountId,
            toAccountId = toAccountId,
            amountCents = cents,
            note = note,
            epochMillis = epochMillis,
        )
        val fromName = repo.account(fromAccountId)?.name ?: "账户"
        val toName = repo.account(toAccountId)?.name ?: "账户"
        _state.value = _state.value.copy(message = "已记内部转账：$fromName → $toName ¥${"%.2f".format(cents / 100.0)}")
        refresh()
    }

    fun deleteEntry(orderId: String) {
        repo.deleteEntry(orderId)
        refresh()
    }

    /** 删除单条账目并暂存最近被删条目，供界面在 3.5 秒内一键撤回 */
    fun deleteEntryWithUndo(entry: LedgerEntry) {
        repo.deleteEntry(entry.orderId)
        _state.update { it.copy(lastDeletedEntry = entry) }
        refresh()
    }

    /** 撤回最近一次删除（移除墓碑并原样写回账目） */
    fun undoLastDelete() {
        val target = _state.value.lastDeletedEntry ?: return
        val restored = repo.restoreDeletedEntry(target)
        _state.update {
            it.copy(
                lastDeletedEntry = null,
                message = if (restored) "已撤回删除「${target.merchant}」" else null,
            )
        }
        refresh()
    }

    /** 清空待撤回状态（提示条自动超时消失时调用） */
    fun clearUndoDelete() {
        _state.update { it.copy(lastDeletedEntry = null) }
    }

    /**
     * 解除校园卡绑定：清掉学校凭据，**保留已经同步进来的账目**。
     *
     * ⚠️ 不能像老代码那样用 `UiState(entries = ...)` 重建整个状态 ——
     * 那会把 unlocked / hasLocalAccount 这些本机账号字段一起清掉，
     * 用户会被莫名其妙弹回本机登录页（这是加锁之后才出现的坑）。
     *
     * 另外**有意不重置频率限制**：退避和冻结冷却针对的是「学校账号」，
     * 解绑再绑不代表可以立刻重试一轮，那正是触发风控的动作。
     */
    fun unbindCampus() {
        repo.clearCredentials()
        _state.value = _state.value.copy(
            loggedIn = false,
            username = "",
            card = null,
            entries = repo.allEntries(),
            accounts = repo.accounts(),
            message = "已解除校园卡绑定。已经同步进来的记录都还在，随时可以重新绑定。",
        )
    }

    // ---------------------------------------------------------------- 多模型 AI 助手（可选 BYOK）

    fun saveGeminiConfig(
        apiKeyInput: String,
        model: String,
        baseUrl: String,
        providerId: String = _state.value.geminiProviderId,
        protocol: GeminiClient.ApiProtocol = _state.value.geminiProtocol,
    ) {
        val cleanUrl = GeminiClient.normalizeBaseUrl(baseUrl, protocol)
        if (cleanUrl == null) {
            _state.update { it.copy(error = "接口地址必须以 https:// 开头，例如 https://api.deepseek.com") }
            return
        }
        val cleanModel = model.trim()
        if (cleanModel.isEmpty()) {
            _state.update { it.copy(error = "请填写模型名称（例如 gemini-helium / deepseek-chat / qwen-plus）") }
            return
        }
        val trimmedKey = apiKeyInput.trim()
        if (trimmedKey.isNotEmpty()) {
            val saved = repo.saveGeminiApiKey(trimmedKey, providerId)
            if (!saved) {
                _state.update { it.copy(error = "保存 API Key 失败（系统密钥库不可用）") }
                return
            }
        } else if (!repo.hasGeminiApiKey(providerId)) {
            val label = GeminiClient.presetById(providerId).label
            _state.update { it.copy(error = "尚未为「$label」保存过 API Key，请先填写密钥") }
            return
        }
        repo.setGeminiProviderId(providerId)
        repo.setGeminiProtocol(protocol)
        repo.setGeminiModel(cleanModel)
        repo.setGeminiBaseUrl(cleanUrl, protocol)
        refresh()
        val presetLabel = GeminiClient.presetById(providerId).label
        _state.update {
            it.copy(
                geminiTestResult = null,
                error = null,
                message = "已加密保存 AI 配置（$presetLabel · $cleanModel）",
            )
        }
    }

    fun clearGeminiApiKey(providerId: String = _state.value.geminiProviderId) {
        val label = GeminiClient.presetById(providerId).label
        repo.clearGeminiApiKey(providerId)
        refresh()
        _state.update {
            it.copy(
                geminiTestResult = null,
                aiParsedEntries = emptyList(),
                aiParseError = null,
                aiInsight = null,
                aiInsightError = null,
                message = "已清除「$label」本地保存的 API Key",
            )
        }
    }

    fun testGeminiConnection() {
        val apiKey = repo.loadGeminiApiKey()
        if (apiKey.isNullOrBlank()) {
            _state.update { it.copy(geminiTestResult = "尚未配置 API Key，请先保存密钥") }
            return
        }
        val protocol = repo.geminiProtocol()
        val model = repo.geminiModel()
        val baseUrl = repo.geminiBaseUrl()
        _state.update { it.copy(geminiTesting = true, geminiTestResult = null, error = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    geminiClient.testConnection(
                        apiKey = apiKey,
                        model = model,
                        baseUrl = baseUrl,
                        protocol = protocol,
                    )
                }
            }
            _state.update { current ->
                result.fold(
                    onSuccess = {
                        val suffix = if (protocol == GeminiClient.ApiProtocol.GEMINI_INTERACTIONS) {
                            "（已启用 store=false 隐私模式）"
                        } else {
                            "（${protocol.label}）"
                        }
                        current.copy(
                            geminiTesting = false,
                            geminiTestResult = "连接成功：$model 可用$suffix",
                        )
                    },
                    onFailure = { err ->
                        current.copy(
                            geminiTesting = false,
                            geminiTestResult = "连接失败：${err.message ?: "网络异常"}",
                        )
                    },
                )
            }
        }
    }

    fun parseWithGemini(userText: String, imageUri: android.net.Uri?) {
        val apiKey = repo.loadGeminiApiKey()
        if (apiKey.isNullOrBlank()) {
            _state.update { it.copy(aiParseError = "请先在「我的 → AI 记账助手」配置 API Key") }
            return
        }
        if (userText.isBlank() && imageUri == null) {
            _state.update { it.copy(aiParseError = "请输入消费描述，或选择一张小票/账单截图") }
            return
        }
        val snapshot = _state.value
        val protocol = repo.geminiProtocol()
        val model = repo.geminiModel()
        val baseUrl = repo.geminiBaseUrl()
        _state.update {
            it.copy(
                aiParsing = true,
                aiParseError = null,
                aiParsedEntries = emptyList(),
            )
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val base64Image = imageUri?.let { uri ->
                        ImageStore.encodeUriToJpegBase64(getApplication(), uri)
                            ?: throw GeminiClient.GeminiException("无法读取所选图片，请换一张小票或截图")
                    }
                    geminiAssistant.parseQuickEntries(
                        apiKey = apiKey,
                        model = model,
                        baseUrl = baseUrl,
                        userText = userText,
                        imageJpegBase64 = base64Image,
                        accounts = snapshot.accounts,
                        customCategories = snapshot.customCategories,
                        availableTags = snapshot.userTags,
                        timeZoneId = snapshot.schoolTimeZoneId,
                        protocol = protocol,
                    )
                }
            }
            _state.update { current ->
                result.fold(
                    onSuccess = { parsed ->
                        current.copy(
                            aiParsing = false,
                            aiParsedEntries = parsed,
                            aiParseError = if (parsed.isEmpty()) "未识别出有效收支金额，可补充具体金额后重试" else null,
                        )
                    },
                    onFailure = { err ->
                        current.copy(
                            aiParsing = false,
                            aiParseError = err.message ?: "AI 解析失败，请稍后重试",
                        )
                    },
                )
            }
        }
    }

    fun saveAiParsedEntries(selected: List<GeminiAssistant.AiParsedEntry>) {
        if (selected.isEmpty()) {
            _state.update { it.copy(aiParseError = "请至少勾选 1 条识别结果") }
            return
        }
        val defaultAccountId = _state.value.accounts.firstOrNull { it.enabled }?.id ?: repo.campusAccountId()
        var savedCount = 0
        selected.forEach { item ->
            if (item.amountCents <= 0L) return@forEach
            item.tags.forEach { repo.addUserTag(it) }
            val targetAccount = item.accountId ?: defaultAccountId
            val noteText = if (item.note.isBlank()) "AI 智能记账" else "${item.note} · AI 记账"
            repo.addManualEntry(
                amountCents = item.amountCents,
                isIncome = item.isIncome,
                merchant = item.merchant,
                category = item.category,
                note = noteText,
                epochMillis = item.epochMillis,
                accountId = targetAccount,
                tags = item.tags,
            )
            savedCount++
        }
        refresh()
        _state.update {
            it.copy(
                aiParsedEntries = emptyList(),
                aiParseError = null,
                message = "已保存 $savedCount 笔 AI 识别账目",
            )
        }
    }

    fun clearAiParseState() {
        _state.update { it.copy(aiParsing = false, aiParsedEntries = emptyList(), aiParseError = null) }
    }

    fun analyzeStatsWithGemini(
        periodKey: String,
        isMonthly: Boolean,
        periodEntries: List<LedgerEntry>,
    ) {
        val apiKey = repo.loadGeminiApiKey()
        if (apiKey.isNullOrBlank()) {
            _state.update {
                it.copy(
                    aiInsightPeriodKey = periodKey,
                    aiInsightError = "请先在「我的 → AI 记账助手」配置 API Key",
                )
            }
            return
        }
        val current = _state.value
        val budgetLabel = when {
            isMonthly && current.budgetPeriod == LedgerRepository.BudgetPeriod.MONTHLY &&
                current.monthlyBudgetSavedCents > 0L ->
                "月度预算 ¥${"%.2f".format(current.monthlyBudgetSavedCents / 100.0)}"
            current.today.budgetCents > 0L ->
                "每日参考预算 ¥${"%.2f".format(current.today.budgetCents / 100.0)}"
            else -> null
        }
        val protocol = repo.geminiProtocol()
        val model = repo.geminiModel()
        val baseUrl = repo.geminiBaseUrl()
        _state.update {
            it.copy(
                aiInsightLoading = true,
                aiInsightPeriodKey = periodKey,
                aiInsightError = null,
            )
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val digest = GeminiAssistant.buildStatsDigest(
                        periodLabel = periodKey,
                        isMonthly = isMonthly,
                        periodEntries = periodEntries,
                        allEntries = current.entries,
                        budgetLabel = budgetLabel,
                        timeZoneId = current.schoolTimeZoneId,
                    )
                    geminiAssistant.analyzeSpending(
                        apiKey = apiKey,
                        model = model,
                        baseUrl = baseUrl,
                        digest = digest,
                        protocol = protocol,
                    )
                }
            }
            _state.update { stateNow ->
                result.fold(
                    onSuccess = { insight ->
                        stateNow.copy(
                            aiInsightLoading = false,
                            aiInsightPeriodKey = periodKey,
                            aiInsight = insight,
                            aiInsightError = null,
                        )
                    },
                    onFailure = { err ->
                        stateNow.copy(
                            aiInsightLoading = false,
                            aiInsightPeriodKey = periodKey,
                            aiInsightError = err.message ?: "生成 AI 洞察失败，请稍后重试",
                        )
                    },
                )
            }
        }
    }

    fun clearAiInsight() {
        _state.update { it.copy(aiInsight = null, aiInsightError = null, aiInsightPeriodKey = "") }
    }

    /** 分析任意自定义起止日期范围内的已有账单（支持按账户过滤及附加用户自定义关注问题） */
    fun analyzeRangeWithGemini(
        startDate: String,
        endDate: String,
        customQuestion: String = "",
        accountId: String? = null,
    ) {
        val apiKey = repo.loadGeminiApiKey()
        if (apiKey.isNullOrBlank()) {
            _state.update {
                it.copy(aiRangeError = "请先在「我的 → AI 记账助手」配置大模型 API Key")
            }
            return
        }
        val current = _state.value
        val rangedAll = GeminiAssistant.filterEntriesByDateRange(
            entries = current.entries,
            startDate = startDate,
            endDate = endDate,
            timeZoneId = current.schoolTimeZoneId,
        )
        if (rangedAll == null) {
            _state.update {
                it.copy(aiRangeError = "日期格式不正确或开始日期晚于结束日期（请使用 yyyy-MM-dd）")
            }
            return
        }
        val ranged = if (accountId.isNullOrBlank()) {
            rangedAll
        } else {
            rangedAll.filter { it.accountId == accountId }
        }
        val accountSuffix = accountId?.let { id ->
            current.accountOf(id)?.name?.let { " · $it" }
        }.orEmpty()
        val validCount = ranged.count {
            !it.isTransfer && it.kind != LedgerRepository.KIND_NEEDS_REVIEW && it.amountCents > 0L
        }
        if (validCount == 0) {
            _state.update {
                it.copy(aiRangeError = "所选范围（$startDate ~ $endDate$accountSuffix）内没有有效收支记录")
            }
            return
        }

        val label = "$startDate ~ $endDate$accountSuffix"
        val budgetLabel = when {
            current.budgetPeriod == LedgerRepository.BudgetPeriod.MONTHLY &&
                current.monthlyBudgetSavedCents > 0L ->
                "月度预算参考 ¥${"%.2f".format(current.monthlyBudgetSavedCents / 100.0)}"
            current.today.budgetCents > 0L ->
                "每日预算参考 ¥${"%.2f".format(current.today.budgetCents / 100.0)}"
            else -> null
        }
        val protocol = repo.geminiProtocol()
        val model = repo.geminiModel()
        val baseUrl = repo.geminiBaseUrl()
        _state.update {
            it.copy(
                aiRangeLoading = true,
                aiRangeLabel = label,
                aiRangeError = null,
            )
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val digest = GeminiAssistant.buildStatsDigest(
                        periodLabel = label,
                        isMonthly = false,
                        periodEntries = ranged,
                        allEntries = current.entries,
                        budgetLabel = budgetLabel,
                        timeZoneId = current.schoolTimeZoneId,
                    )
                    geminiAssistant.analyzeSpending(
                        apiKey = apiKey,
                        model = model,
                        baseUrl = baseUrl,
                        digest = digest,
                        protocol = protocol,
                        customQuestion = customQuestion,
                    )
                }
            }
            _state.update { stateNow ->
                result.fold(
                    onSuccess = { insight ->
                        stateNow.copy(
                            aiRangeLoading = false,
                            aiRangeLabel = label,
                            aiRangeInsight = insight,
                            aiRangeError = null,
                        )
                    },
                    onFailure = { err ->
                        stateNow.copy(
                            aiRangeLoading = false,
                            aiRangeLabel = label,
                            aiRangeError = err.message ?: "生成时段账单分析失败，请稍后重试",
                        )
                    },
                )
            }
        }
    }

    fun clearAiRangeState() {
        _state.update {
            it.copy(aiRangeLoading = false, aiRangeInsight = null, aiRangeError = null, aiRangeLabel = "")
        }
    }

    fun notifyCopied(label: String) {
        _state.update { it.copy(message = "已复制$label") }
    }

    fun consumeMessage() {
        _state.value = _state.value.copy(message = null, error = null)
    }
}