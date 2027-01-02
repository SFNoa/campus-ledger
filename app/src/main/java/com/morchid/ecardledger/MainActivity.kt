package com.morchid.ecardledger

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip

import com.morchid.ecardledger.ui.MotionTokens
import com.morchid.ecardledger.ui.AkRadius
import com.morchid.ecardledger.ui.AppIcons
import com.morchid.ecardledger.ui.pressBounce
import com.morchid.ecardledger.ui.rememberReducedMotion
import com.morchid.ecardledger.ui.readableOn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.compositeOver
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.morchid.ecardledger.accessibility.AccessibilityState
import com.morchid.ecardledger.data.LedgerEntry
import com.morchid.ecardledger.data.LedgerRepository
import com.morchid.ecardledger.widget.LedgerWidgetProvider
import com.morchid.ecardledger.ui.AddEntryDialog
import com.morchid.ecardledger.ui.Ak
import com.morchid.ecardledger.ui.AkAccent
import com.morchid.ecardledger.ui.AkBackground
import com.morchid.ecardledger.ui.AkBase
import com.morchid.ecardledger.ui.AkToastBanner
import com.morchid.ecardledger.ui.AkType
import com.morchid.ecardledger.ui.AssetActions
import com.morchid.ecardledger.ui.AssetScreen
import com.morchid.ecardledger.ui.CampusWebLoginDialog
import com.morchid.ecardledger.ui.BindingActions
import com.morchid.ecardledger.ui.BindingCenterScreen
import com.morchid.ecardledger.ui.CategoryPickerDialog
import com.morchid.ecardledger.ui.EcardLedgerTheme
import com.morchid.ecardledger.ui.HomeActions
import com.morchid.ecardledger.ui.ImportActions
import com.morchid.ecardledger.ui.AiAssistantTab
import com.morchid.ecardledger.ui.AiEntryScreen
import com.morchid.ecardledger.ui.ImportScreen
import com.morchid.ecardledger.ui.LedgerScreen
import com.morchid.ecardledger.ui.LedgerViewModel
import com.morchid.ecardledger.ui.LocalAuthScreen
import com.morchid.ecardledger.ui.LoginScreen
import com.morchid.ecardledger.ui.NotificationSetupScreen
import com.morchid.ecardledger.ui.PermissionActions
import com.morchid.ecardledger.ui.PermissionsScreen
import com.morchid.ecardledger.ui.ProfileActions
import com.morchid.ecardledger.ui.ProfileScreen
import com.morchid.ecardledger.ui.StatsScreen
import com.morchid.ecardledger.ui.SystemSettingsNavigator
import com.morchid.ecardledger.ui.UiState
import com.morchid.ecardledger.ui.yuan
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 界面路由。
 *
 * 加新页面只需要：在这里加一项 + 在下面的 `when` 里加一个分支。
 * 刻意不用导航库 —— 页面就这几个，一个 list 当栈足够，而且没有额外依赖。
 */
private sealed interface Screen {
    /** 主界面：底部三标签（流水 / 资产 / 我的） */
    data object Tabs : Screen

    /** 绑定中心：校园卡 / 微信 / 支付宝 */
    data object Bindings : Screen

    /** 通知子系统的设置页：权限、教程、自检、配对 */
    data object NotificationSetup : Screen

    /** 账单导入（半自动：一键打开微信 + 从邮件里直接选本 App + 就地解密） */
    data object Import : Screen

    /** 绑定校园卡（从绑定中心进来时保留返回） */
    data object CampusBind : Screen

    /** AI 助手（智能记账 / 时段账单分析，纯可选 BYOK） */
    data class AiEntry(
        val initialTab: AiAssistantTab = AiAssistantTab.QUICK_ENTRY,
        val initialImageUri: String? = null,
    ) : Screen
}

/**
 * 界面流程：
 *
 * ```
 * 本机账号（注册 / 解锁）      ← 入口，只存在这台手机上
 *   ↓
 * 绑定校园卡（可跳过，会记住）  ← 想自动同步校园卡流水才需要
 *   ↓
 * 主页 ──→ 我的 ──→ 绑定中心 ──→ 通知权限与自检
 *                 └─→ 绑定校园卡
 * ```
 */
class MainActivity : ComponentActivity() {

    /** 从外部邮件/文件管理器「打开方式 / 分享」传入的账单 URI；必须等本机账号解锁后再消费 */
    private var incomingUri by mutableStateOf<Uri?>(null)

    /** 桌面长按 App Shortcut 或小组件「快速记一笔」触发标记；同样需等本机账号解锁后再弹出 */
    private var pendingQuickAdd by mutableStateOf(false)

    /** 桌面长按 App Shortcut 或小组件「AI 记一笔」触发标记；同样需等本机账号解锁后再打开 */
    private var pendingAiQuickAdd by mutableStateOf(false)

    // 系统分享（ACTION_SEND 图片 MIME 类型）传入的小票/支付截图 URI；必须等本机账号解锁后再消费
    private var pendingAiImageUri by mutableStateOf<Uri?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 全面屏：内容画到屏幕边缘，透明状态栏/导航栏，insets 由各页自己留（顶部风景图直接铺满状态栏与挖孔区）
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
            navigationBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
        )
        // 后台通知/无障碍静默记账写库后自动刷新桌面小组件
        AccessibilityState.registerExternalListener {
            LedgerWidgetProvider.requestUpdate(applicationContext)
        }
        // 从邮件附件 / 文件管理器打开账单、系统分享截图、或桌面快捷方式/小组件启动
        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        }

        setContent {
            // ViewModel 必须**在主题之前**取：主题色存在状态里，主题得按它来渲染
            val viewModel: LedgerViewModel = viewModel()
            val state by viewModel.state.collectAsStateWithLifecycle()

            // 从微信/支付宝付完款切回本 App 时立刻刷新列表与余额；退到桌面时同步刷新桌面小组件
            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_RESUME -> viewModel.refresh()
                        Lifecycle.Event.ON_STOP -> LedgerWidgetProvider.requestUpdate(applicationContext)
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            val themeBase = AkBase.byName(state.themeBase)
            val view = LocalView.current
            // 资产页有顶图且未滑到吸顶态时，风景图铺满状态栏，自动切换为白色状态栏图标；其余页面遵循主题明暗
            var immersiveHeroStatusBar by remember { mutableStateOf(false) }

            EcardLedgerTheme(
                base = themeBase,
                accent = AkAccent.byName(state.themeAccent),
            ) {
                Surface(
                    // 键盘弹起时**整屏往上让**。
                    // 全面屏（edge-to-edge）下 adjustResize 不再自动生效，必须自己吃 ime inset ——
                    // 放在根容器上一次搞定，三个标签页和所有子页面（绑定中心/导入/登录）全覆盖。
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding(),
                    color = MaterialTheme.colorScheme.background,
                ) {

                    // 极简返回栈：push / pop 而已，附带方向标记驱动 180ms 轻快侧滑过渡
                    val stack = remember { mutableStateListOf<Screen>(Screen.Tabs) }
                    var navForward by remember { mutableStateOf(true) }
                    val current = stack.last()
                    val useLightStatusBars = if (current is Screen.Tabs && immersiveHeroStatusBar) {
                        false
                    } else {
                        themeBase.isLight
                    }
                    if (!view.isInEditMode) {
                        SideEffect {
                            val controller = WindowCompat.getInsetsController(window, view)
                            controller.isAppearanceLightStatusBars = useLightStatusBars
                            controller.isAppearanceLightNavigationBars = themeBase.isLight
                        }
                    }
                    fun push(screen: Screen) {
                        navForward = true
                        stack.add(screen)
                    }
                    fun pop() {
                        if (stack.size > 1) {
                            navForward = false
                            stack.removeAt(stack.lastIndex)
                        }
                    }
                    // 加密 zip 输密码后要接着读同一个 uri
                    var pendingImportUri by remember { mutableStateOf<android.net.Uri?>(null) }
                    // 二级页请求回主界面并切到指定底栏 Tab（如未配 Key 时点「前往配置大模型 API」直达「我的」）
                    var pendingMainTab by remember { mutableStateOf<Int?>(null) }

                    /**
                     * 系统返回键（手势返回同理）：**先按层级退回上一级**，而不是直接退出。
                     *
                     * 真机反馈过「习惯性回退一下，App 就没了」—— 因为之前根本没接管返回键，
                     * 系统在子页面上也照退不误。现在：
                     *  - 有子页面（绑定中心/通知设置/账单导入/绑定校园卡）→ 弹掉子页面
                     *  - 已经在主界面 → 交给 MainTabs 去处理「不在资产页就先回资产页」
                     *  - 已经在资产页 → 不拦截，这时才真的退出（符合系统惯例）
                     */
                    BackHandler(enabled = stack.size > 1) { pop() }

                    // 从外部点进来的账单：必须等本机密码锁解锁后才跳转并导入，防止锁屏被绕过
                    val pendingExternal = incomingUri
                    LaunchedEffect(pendingExternal, state.unlocked) {
                        if (pendingExternal != null && state.unlocked) {
                            pendingImportUri = pendingExternal
                            incomingUri = null
                            if (stack.last() != Screen.Import) push(Screen.Import)
                            viewModel.importBill(pendingExternal)
                        }
                    }

                    // 桌面快捷方式 / 小组件「AI 记一笔」及系统分享截图（ACTION_SEND image/*）：
                    // 同样必须等本机密码锁解锁与首次权限引导完成后再打开 AI 助手
                    val pendingSharedImage = pendingAiImageUri
                    val pendingAiEntry = pendingAiQuickAdd
                    LaunchedEffect(
                        pendingSharedImage,
                        pendingAiEntry,
                        state.unlocked,
                        state.permissionsOnboarded,
                    ) {
                        if (!state.unlocked || !state.permissionsOnboarded) return@LaunchedEffect
                        when {
                            pendingSharedImage != null -> {
                                pendingAiImageUri = null
                                pendingAiQuickAdd = false
                                viewModel.clearAiParseState()
                                val target = Screen.AiEntry(
                                    initialTab = AiAssistantTab.QUICK_ENTRY,
                                    initialImageUri = pendingSharedImage.toString(),
                                )
                                if (stack.last() is Screen.AiEntry) {
                                    stack[stack.lastIndex] = target
                                } else {
                                    push(target)
                                }
                            }
                            pendingAiEntry -> {
                                pendingAiQuickAdd = false
                                val target = Screen.AiEntry(initialTab = AiAssistantTab.QUICK_ENTRY)
                                if (stack.last() !is Screen.AiEntry) {
                                    push(target)
                                }
                            }
                        }
                    }

                    // 从桌面点「+ 记一笔」时若当前停留在二级页，先退回主界面以便立刻弹出快速记账框
                    LaunchedEffect(pendingQuickAdd, state.unlocked, state.permissionsOnboarded) {
                        if (pendingQuickAdd && state.unlocked && state.permissionsOnboarded && stack.size > 1) {
                            navForward = false
                            while (stack.size > 1) stack.removeAt(stack.lastIndex)
                        }
                    }

                    // 校园卡绑定成功后自动退回上一页（这里不做导航跳转判断，
                    // 只负责「绑定页已经完成使命」这一件事）
                    LaunchedEffect(state.loggedIn) {
                        if (state.loggedIn && stack.last() == Screen.CampusBind) pop()
                    }

                    // ① 还没解锁：App 自己的账号，不是学校账号
                    if (!state.unlocked) {
                        LocalAuthScreen(
                            state = state,
                            onRegister = viewModel::registerLocal,
                            onLogin = viewModel::loginLocal,
                            onDismissNotice = viewModel::consumeMessage,
                            // 注册页就能传头像
                            onPickAvatar = viewModel::setAvatar,
                        )
                        return@Surface
                    }

                    // ② 首次运行：权限引导（一次性，可跳过）
                    //    放在绑定之前 —— 用户一开始就知道「要用自动记账得先给权限」
                    if (!state.permissionsOnboarded) {
                        PermissionsScreen(
                            state = state,
                            actions = PermissionActions(
                                onOpenNotificationAccess = {
                                    SystemSettingsNavigator.openNotificationAccess(this@MainActivity)
                                },
                                onOpenBatterySettings = {
                                    SystemSettingsNavigator.openBatteryOptimization(this@MainActivity)
                                },
                                onOpenAccessibilitySettings = {
                                    SystemSettingsNavigator.openAccessibilitySettings(this@MainActivity)
                                },
                                onOpenAppDetails = {
                                    SystemSettingsNavigator.openAppDetails(this@MainActivity)
                                },
                                onOpenAutostartSettings = { rom ->
                                    SystemSettingsNavigator.openAutostartSettings(this@MainActivity, rom)
                                },
                                onRefresh = viewModel::refresh,
                                // 权限教学之后直接进绑定中心（注册 → 权限 → 绑定中心）
                                onDone = {
                                    viewModel.completePermissionsOnboarding()
                                    push(Screen.Bindings)
                                },
                            ),
                        )
                        return@Surface
                    }

                    // 自动恢复 / 主动续签学校网页登录（资产页自动同步过期或绑定中心点「网页登录续签」共用）
                    if (state.restoringLogin && state.webServiceUrl.isNotBlank() && current != Screen.CampusBind) {
                        CampusWebLoginDialog(
                            startUrl = state.webServiceUrl,
                            serviceUrl = state.webServiceUrl,
                            ecardHost = state.ecardHost,
                            onToken = viewModel::acceptWebToken,
                            onDismiss = { viewModel.dismissRestore() },
                        )
                    }

                    val reduced = rememberReducedMotion()
                    AnimatedContent(
                        targetState = current,
                        label = "screen-nav",
                        transitionSpec = {
                            if (reduced) {
                                androidx.compose.animation.EnterTransition.None togetherWith
                                    androidx.compose.animation.ExitTransition.None
                            } else if (navForward) {
                                (slideInHorizontally(tween(220)) { it / 3 } + fadeIn(MotionTokens.EffectsFast)) togetherWith
                                    (slideOutHorizontally(tween(220)) { -it / 10 } +
                                        scaleOut(MotionTokens.EffectsStandard, targetScale = 0.97f) + fadeOut(MotionTokens.EffectsStandard))
                            } else {
                                (slideInHorizontally(tween(220)) { -it / 10 } +
                                    scaleIn(MotionTokens.EffectsStandard, initialScale = 0.97f) + fadeIn(MotionTokens.EffectsStandard)) togetherWith
                                    (slideOutHorizontally(tween(220)) { it / 3 } + fadeOut(MotionTokens.EffectsFast))
                            }
                        },
                    ) { screen ->
                    when (screen) {
                        // ------------------------------------------ 主界面：四个标签与记账入口
                        // 真机反馈：**首次进入不要再弹校园卡绑定**。
                        // 现在的路径是「注册 → 权限教学 →（onDone 推入）绑定中心」，
                        // 校园卡登录页只在用户主动去绑定时才出现（见 Screen.CampusBind）。
                        Screen.Tabs -> {
                            MainTabs(
                                state = state,
                                viewModel = viewModel,
                                onPush = ::push,
                                openQuickAddRequest = pendingQuickAdd,
                                onConsumeQuickAddRequest = { pendingQuickAdd = false },
                                pendingTab = pendingMainTab,
                                onConsumePendingTab = { pendingMainTab = null },
                                onImmersiveStatusBarChanged = { immersiveHeroStatusBar = it },
                            )
                        }

                        Screen.Bindings -> BindingCenterScreen(
                            state = state,
                            actions = BindingActions(
                                onBack = ::pop,
                                onBindCampus = { push(Screen.CampusBind) },
                                // 选了学校再进登录页：schoolId 一换，后面的同步和账户 id 全跟着换
                                onAddSchool = { id ->
                                    viewModel.selectSchool(id)
                                    push(Screen.CampusBind)
                                },
                                onUnbindCampus = viewModel::unbindCampus,
                                onRenewCampusWebLogin = viewModel::renewCampusWebLogin,
                                onSyncFullCampusHistory = viewModel::syncFullCampusHistory,
                                onSaveCustomSchool = viewModel::saveCustomSchool,
                                onDeleteCustomSchool = viewModel::deleteCustomSchool,
                                onImportCustomSchoolJson = viewModel::importCustomSchoolJson,
                                onProbeSchool = viewModel::probeSchool,
                                onClearSchoolProbe = viewModel::clearSchoolProbeResult,
                                onToggleChannel = viewModel::setChannelEnabled,
                                onSetBalance = viewModel::setAccountBalance,
                                onAddCustomAccount = { name, bal -> viewModel.addCustomAccount(name, bal) },
                                onAddCustomAccountWithRule = { name, bal, rule ->
                                    viewModel.addCustomAccount(name, bal, rule)
                                },
                                onSetAccountMatchRule = viewModel::setAccountMatchRule,
                                onRerouteHistoryByPaymentMethod = viewModel::rerouteHistoryByPaymentMethod,
                                onRenameCustomAccount = viewModel::renameCustomAccount,
                                onToggleCustomAccount = viewModel::setCustomAccountEnabled,
                                onDeleteCustomAccount = viewModel::deleteCustomAccount,
                                onOpenNotificationSetup = { push(Screen.NotificationSetup) },
                                onDismissNotice = viewModel::consumeMessage,
                            ),
                        )

                        Screen.CampusBind -> LoginScreen(
                            state = state,
                            onLogin = { username, password, remember, captcha ->
                                viewModel.login(username, password, remember, captcha)
                            },
                            onRefreshCaptcha = viewModel::refreshCaptcha,
                            onResetThrottle = viewModel::resetSyncThrottle,
                            onWebToken = viewModel::acceptWebToken,
                            onBack = ::pop,
                        )

                        Screen.NotificationSetup -> NotificationSetupScreen(
                            state = state,
                            onBack = ::pop,
                            onRefresh = viewModel::refresh,
                            onOpenSystemSettings = {
                                SystemSettingsNavigator.openNotificationAccess(this@MainActivity)
                            },
                            onOpenAccessibilitySettings = {
                                SystemSettingsNavigator.openAccessibilitySettings(this@MainActivity)
                            },
                            onOpenAppDetails = {
                                SystemSettingsNavigator.openAppDetails(this@MainActivity)
                            },
                            onOpenBatterySettings = {
                                SystemSettingsNavigator.openBatteryOptimization(this@MainActivity)
                            },
                            onOpenAutostartSettings = { rom ->
                                SystemSettingsNavigator.openAutostartSettings(this@MainActivity, rom)
                            },
                            onOpenWechatNotificationSettings = {
                                SystemSettingsNavigator.openAppNotificationSettings(
                                    this@MainActivity,
                                    SystemSettingsNavigator.PKG_WECHAT,
                                )
                            },
                            onOpenAlipayNotificationSettings = {
                                SystemSettingsNavigator.openAppNotificationSettings(
                                    this@MainActivity,
                                    SystemSettingsNavigator.PKG_ALIPAY,
                                )
                            },
                            onToggleAccessibilityCapture = viewModel::setAccessibilityCaptureEnabled,
                            onOpenUsageAccessSettings = {
                                SystemSettingsNavigator.openUsageAccess(this@MainActivity)
                            },
                            onTogglePasswordlessEnrich = viewModel::setPasswordlessEnrichEnabled,
                            onToggleAccessibilityDiagnostics = viewModel::setAccessibilityDiagnostics,
                            onClearAccessibilityLog = viewModel::clearAccessibilityLog,
                            onSelfCheckAccessibility = viewModel::simulateAccessibilityFlow,
                            onSelfCheck = viewModel::simulateNotification,
                            onRebuildPairs = viewModel::pairTransfersNow,
                            onToggleDiagnostics = viewModel::setNotificationDiagnostics,
                            onAddSender = viewModel::addSender,
                            onRemoveSender = viewModel::removeSender,
                            onAddChannel = viewModel::addChannel,
                            onRemoveChannel = viewModel::removeChannel,
                            onClearLog = viewModel::clearNotificationLog,
                            onDiagnosticsCopied = viewModel::notifyDiagnosticsCopied,
                            onDismissNotice = viewModel::consumeMessage,
                        )

                        Screen.Import -> ImportScreen(
                            state = state,
                            actions = ImportActions(
                                onBack = ::pop,
                                // 只能帮到「打开 App 主页」这一步：
                                // 微信内部的「钱包/账单」页面没有对外暴露，别的 App 起不来
                                onOpenWeChat = { openAppSafely("com.tencent.mm") },
                                onOpenAlipay = { openAppSafely("com.eg.android.AlipayGphone") },
                                onPickedFile = { uri ->
                                    pendingImportUri = uri
                                    viewModel.importBill(uri)
                                },
                                onSubmitPassword = { pwd ->
                                    pendingImportUri?.let { viewModel.importBill(it, pwd) }
                                },
                                onDismissNotice = viewModel::dismissImportNotice,
                            ),
                        )

                        is Screen.AiEntry -> AiEntryScreen(
                            state = state,
                            onBack = ::pop,
                            onParse = viewModel::parseWithGemini,
                            onSaveEntries = viewModel::saveAiParsedEntries,
                            onClearResults = viewModel::clearAiParseState,
                            onAnalyzeRange = viewModel::analyzeRangeWithGemini,
                            onCopiedReport = { viewModel.notifyCopied(" AI 账单分析报告") },
                            onOpenSettings = {
                                pendingMainTab = TAB_PROFILE
                                pop()
                            },
                            initialTab = screen.initialTab,
                            initialImageUri = screen.initialImageUri,
                        )
                    }
                    }
                }
            }
        }
    }

    /**
     * 跳系统设置页。
     * 某些 ROM 会缺这些 Activity，所以失败就静默忽略 —— 不能让一次跳转把 App 弄崩。
     */
    private fun openSafely(intent: Intent) {
        runCatching { startActivity(intent) }
    }

    /** 打开另一个 App 的主页（微信/支付宝）。拿不到入口就说明没装。 */
    private fun openAppSafely(packageName: String) {
        val intent = packageManager.getLaunchIntentForPackage(packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent != null) openSafely(intent)
    }


    private fun handleIncomingIntent(intent: Intent?) {
        incomingAiImageUri(intent)?.let { pendingAiImageUri = it }
        incomingFileUri(intent)?.let { incomingUri = it }
        if (isQuickAddIntent(intent)) pendingQuickAdd = true
        if (isAiQuickAddIntent(intent)) pendingAiQuickAdd = true
    }

    private fun extractStreamUri(intent: Intent): Uri? {
        val stream = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
        }
        return stream ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
    }

    private fun isImageShareIntent(intent: Intent?): Boolean {
        val i = intent ?: return false
        return i.action == Intent.ACTION_SEND && i.type?.startsWith("image/", ignoreCase = true) == true
    }

    private fun incomingAiImageUri(intent: Intent?): Uri? {
        val i = intent ?: return null
        if (!isImageShareIntent(i)) return null
        return extractStreamUri(i)
    }

    /**
     * 从「打开方式 / 分享」进来的账单文件 uri（CSV / ZIP）。
     * 排除图片类型的系统分享（后者走 AI 识图记账），支持 ACTION_VIEW 的 intent.data 与 ACTION_SEND 的 EXTRA_STREAM。
     */
    private fun incomingFileUri(intent: Intent?): Uri? {
        val i = intent ?: return null
        if (isImageShareIntent(i)) return null
        return when (i.action) {
            Intent.ACTION_VIEW -> i.data
            Intent.ACTION_SEND -> extractStreamUri(i)
            else -> null
        }
    }

    private fun isQuickAddIntent(intent: Intent?): Boolean =
        intent?.action == ACTION_QUICK_ADD

    private fun isAiQuickAddIntent(intent: Intent?): Boolean =
        intent?.action == ACTION_AI_QUICK_ADD

    companion object {
        const val ACTION_QUICK_ADD = "com.morchid.ecardledger.ACTION_QUICK_ADD"
        const val ACTION_AI_QUICK_ADD = "com.morchid.ecardledger.ACTION_AI_QUICK_ADD"
    }
}

/** 资产页在 pager 里的下标 —— 返回键要退回这里 */
private const val TAB_ASSET = 1
private const val TAB_STATS = 2
private const val TAB_PROFILE = 3

/**
 * 主界面：底部四标签（流水 / 资产 / 统计 / 我的）+ 左右滑动切换。
 *
 * 打开 App 依然**默认落在资产页**（下标 1）：第一眼看到总资产与今日流水。
 */
@Composable
private fun MainTabs(
    state: UiState,
    viewModel: LedgerViewModel,
    onPush: (Screen) -> Unit,
    openQuickAddRequest: Boolean = false,
    onConsumeQuickAddRequest: () -> Unit = {},
    pendingTab: Int? = null,
    onConsumePendingTab: () -> Unit = {},
    onImmersiveStatusBarChanged: (Boolean) -> Unit = {},
) {
    val pagerState = rememberPagerState(initialPage = TAB_ASSET, pageCount = { 4 })
    val scope = rememberCoroutineScope()
    var showQuickAdd by remember { mutableStateOf(false) }
    var assetEditingEntry by remember { mutableStateOf<LedgerEntry?>(null) }
    var assetPendingDelete by remember { mutableStateOf<LedgerEntry?>(null) }
    var assetHeroAtTop by remember { mutableStateOf(state.heroImages.isNotEmpty()) }

    LaunchedEffect(pagerState.currentPage, assetHeroAtTop) {
        onImmersiveStatusBarChanged(pagerState.currentPage == TAB_ASSET && assetHeroAtTop)
    }

    val allTags = remember(state.userTags, state.entries) {
        (state.userTags + state.entries.flatMap { it.tags }).distinct()
    }

    LaunchedEffect(openQuickAddRequest) {
        if (openQuickAddRequest) {
            showQuickAdd = true
            onConsumeQuickAddRequest()
        }
    }

    LaunchedEffect(pendingTab) {
        if (pendingTab != null) {
            pagerState.animateScrollToPage(pendingTab.coerceIn(0, 3))
            onConsumePendingTab()
        }
    }

    // 主界面（非我的页）的普通提示采用底部自动消退轻浮层，2.4 秒后自动收起
    val toastMessage = if (pagerState.currentPage != TAB_PROFILE) state.message else null
    LaunchedEffect(toastMessage) {
        if (toastMessage != null) {
            delay(2400L)
            viewModel.consumeMessage()
        }
    }

    // 返回键：不在资产页 → 先回资产页；已经在资产页 → 不拦截（这时才真的退出）
    BackHandler(enabled = pagerState.currentPage != TAB_ASSET) {
        scope.launch { pagerState.animateScrollToPage(TAB_ASSET) }
    }

    // 报错仍用明确弹窗提醒，避免一闪而过漏看；普通提示改由下方非打断式 AkToastBanner 呈现
    if (pagerState.currentPage != TAB_PROFILE) {
        state.error?.let { text ->
            AlertDialog(
                onDismissRequest = viewModel::consumeMessage,
                containerColor = Ak.PanelSolid,
                titleContentColor = Ak.Text,
                textContentColor = Ak.Text,
                confirmButton = {
                    TextButton(onClick = viewModel::consumeMessage) { Text("知道了") }
                },
                title = { Text("出错了") },
                text = { Text(text) },
            )
        }
    }

    // 从资产页「今日流水」点击单条直接弹出编辑详情
    assetPendingDelete?.let { entry ->
        AlertDialog(
            onDismissRequest = { assetPendingDelete = null },
            containerColor = Ak.PanelSolid,
            titleContentColor = Ak.Text,
            textContentColor = Ak.Text,
            title = { Text("删除这条记录？") },
            text = {
                Text(
                    entry.merchant + " · " + yuan(entry.amountCents) + " 元\n\n" +
                        "删除后不会再被同步或重复通知插回来。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteEntry(entry.orderId)
                    assetPendingDelete = null
                }) { Text("删除", color = Ak.Expense) }
            },
            dismissButton = {
                TextButton(onClick = { assetPendingDelete = null }) { Text("取消") }
            },
        )
    }

    assetEditingEntry?.let { entry ->
        CategoryPickerDialog(
            entry = entry,
            onDismiss = { assetEditingEntry = null },
            onPick = { category ->
                viewModel.setCategory(entry.orderId, category)
                assetEditingEntry = null
            },
            onPickWithHistory = { category, applyToHistory ->
                viewModel.setCategory(entry.orderId, category, applyToHistory)
                assetEditingEntry = null
            },
            onDelete = {
                assetPendingDelete = entry
                assetEditingEntry = null
            },
            onUnpair = if (entry.isTransfer) {
                {
                    val gid = entry.transferGroupId
                    if (!gid.isNullOrBlank()) {
                        viewModel.unpairTransfer(gid)
                    } else {
                        viewModel.setManualTransfer(entry.orderId, false)
                    }
                    assetEditingEntry = null
                }
            } else null,
            onMarkTransfer = if (!entry.isTransfer) {
                {
                    viewModel.setManualTransfer(entry.orderId, true)
                    assetEditingEntry = null
                }
            } else null,
            onConfirmAmount = { amountText, income, category ->
                viewModel.confirmEntry(entry.orderId, amountText, income, category)
                assetEditingEntry = null
            },
            onRename = { newName -> viewModel.renameEntry(entry.orderId, newName) },
            onRenameWithHistory = { newName, applyToHistory ->
                viewModel.renameEntry(entry.orderId, newName, applyToHistory)
            },
            accounts = state.accounts.filter { it.enabled },
            timeZoneId = state.schoolTimeZoneId,
            customCategories = state.customCategories,
            availableTags = allTags,
            onSetTags = { tags -> viewModel.setEntryTags(entry.orderId, tags) },
            onAddCustomCategory = viewModel::addCustomCategory,
            onAddUserTag = viewModel::addUserTag,
            onUpdateEntryWithTags = { amountText, income, merchant, category, note, accountId, epochMillis, applyToHistory, tags ->
                viewModel.updateEntry(
                    entry.orderId,
                    amountText,
                    income,
                    merchant,
                    category,
                    note,
                    accountId,
                    epochMillis,
                    applyToHistory,
                    tags,
                )
                assetEditingEntry = null
            },
        )
    }

    if (showQuickAdd) {
        val recentMerchants = remember(state.entries) {
            state.entries.asSequence()
                .filter { !it.isTransfer && it.kind != LedgerRepository.KIND_NEEDS_REVIEW }
                .map { it.merchant.trim() }
                .filter { it.isNotEmpty() && !LedgerRepository.isGenericMerchant(it) }
                .distinct()
                .take(8)
                .toList()
        }
        AddEntryDialog(
            accounts = state.accounts.filter { it.enabled },
            recentMerchants = recentMerchants,
            timeZoneId = state.schoolTimeZoneId,
            customCategories = state.customCategories,
            availableTags = allTags,
            onAddCustomCategory = viewModel::addCustomCategory,
            onAddUserTag = viewModel::addUserTag,
            onOpenAiEntry = {
                showQuickAdd = false
                onPush(Screen.AiEntry())
            },
            onDismiss = { showQuickAdd = false },
            onConfirm = { amount, income, merchant, category, note, accountId ->
                viewModel.addManualEntry(amount, income, merchant, category, note, accountId)
                showQuickAdd = false
            },
            onConfirmTimed = { amount, income, merchant, category, note, accountId, epochMillis, keepOpen ->
                viewModel.addManualEntry(amount, income, merchant, category, note, accountId, epochMillis)
                if (!keepOpen) showQuickAdd = false
            },
            onConfirmWithTags = { amount, income, merchant, category, note, accountId, epochMillis, tags, keepOpen ->
                viewModel.addManualEntry(amount, income, merchant, category, note, accountId, epochMillis, tags)
                if (!keepOpen) showQuickAdd = false
            },
            onConfirmTransfer = { fromId, toId, amount, note, epochMillis, keepOpen ->
                viewModel.addManualTransfer(fromId, toId, amount, note, epochMillis)
                if (!keepOpen) showQuickAdd = false
            },
        )
    }

    Scaffold(
        containerColor = Ak.Bg,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            AkBottomBar(
                current = pagerState.currentPage,
                onQuickAdd = { showQuickAdd = true },
                onAiQuickAdd = { onPush(Screen.AiEntry()) },
                onSelect = { page -> scope.launch { pagerState.animateScrollToPage(page) } },
            )
        },
    ) { padding ->
        AkBackground(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            Box(Modifier.fillMaxSize()) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 1,
            ) { page ->
                when (page) {
                    0 -> LedgerScreen(
                        showLocalAdd = false,
                        state = state,
                        actions = HomeActions(
                            onSync = { viewModel.syncNow() },
                            onOpenProfile = {},
                            onSetCategory = { id, cat -> viewModel.setCategory(id, cat) },
                            onSetCategoryWithHistory = viewModel::setCategory,
                            onAddManual = { amount, income, merchant, category, note, accountId ->
                                viewModel.addManualEntry(
                                    amount, income, merchant, category, note, accountId,
                                )
                            },
                            onAddManualTimed = { amount, income, merchant, category, note, accountId, epoch ->
                                viewModel.addManualEntry(
                                    amount, income, merchant, category, note, accountId, epoch,
                                )
                            },
                            onAddManualWithTags = { amount, income, merchant, category, note, accountId, epoch, tags ->
                                viewModel.addManualEntry(
                                    amount, income, merchant, category, note, accountId, epoch, tags,
                                )
                            },
                            onAddTransfer = viewModel::addManualTransfer,
                            onDelete = viewModel::deleteEntry,
                            onMarkTransfer = viewModel::setManualTransfer,
                            onDismissNotice = viewModel::consumeMessage,
                            onSelectAccount = viewModel::selectAccount,
                            onUnpairTransfer = viewModel::unpairTransfer,
                            onBindCampus = viewModel::openCampusBinding,
                            onToggleReviewOnly = viewModel::toggleReviewOnly,
                            onDeleteMany = viewModel::deleteEntries,
                            onConfirmEntry = viewModel::confirmEntry,
                            onRename = { id, name -> viewModel.renameEntry(id, name) },
                            onRenameWithHistory = viewModel::renameEntry,
                            onUpdateEntry = { id, amt, inc, m, cat, n, acc, ep, hist ->
                                viewModel.updateEntry(id, amt, inc, m, cat, n, acc, ep, hist)
                            },
                            onUpdateEntryWithTags = viewModel::updateEntry,
                            onSetTags = viewModel::setEntryTags,
                            onAddCustomCategory = viewModel::addCustomCategory,
                            onAddUserTag = viewModel::addUserTag,
                            onOpenAiEntry = { onPush(Screen.AiEntry()) },
                            onDeleteWithUndo = viewModel::deleteEntryWithUndo,
                            onUndoDelete = viewModel::undoLastDelete,
                            onClearUndoDelete = viewModel::clearUndoDelete,
                        ),
                    )
                    TAB_ASSET -> AssetScreen(
                        showLocalAdd = false,
                        state = state,
                        onImmersiveHeroChanged = { assetHeroAtTop = it },
                        actions = AssetActions(
                            onAddHeroImage = viewModel::addHeroImage,
                            onRemoveHeroImage = viewModel::removeHeroImage,
                            onSetBudget = viewModel::setDailyBudget,
                            onOpenBindings = { onPush(Screen.Bindings) },
                            onQuickAdd = { showQuickAdd = true },
                            onOpenEntry = { entry -> assetEditingEntry = entry },
                            onOpenLedger = { accountId ->
                                viewModel.selectAccount(accountId)
                                scope.launch { pagerState.animateScrollToPage(0) }
                            },
                            onToggleBalanceHidden = viewModel::toggleBalanceHidden,
                        ),
                    )
                    TAB_STATS -> StatsScreen(
                        entries = state.entries,
                        heroImages = state.heroImages,
                        timeZoneId = state.schoolTimeZoneId,
                        showHero = true,
                        accounts = state.accounts,
                        accountBalances = state.accountBalances,
                        geminiConfigured = state.geminiConfigured,
                        geminiModel = state.geminiModel,
                        aiInsightLoading = state.aiInsightLoading,
                        aiInsightPeriodKey = state.aiInsightPeriodKey,
                        aiInsight = state.aiInsight,
                        aiInsightError = state.aiInsightError,
                        onGenerateAiInsight = viewModel::analyzeStatsWithGemini,
                        onOpenAiConfig = { scope.launch { pagerState.animateScrollToPage(TAB_PROFILE) } },
                        onOpenRangeAnalysis = { onPush(Screen.AiEntry(AiAssistantTab.RANGE_ANALYSIS)) },
                        onCopiedInsight = { viewModel.notifyCopied(" AI 消费洞察") },
                        modifier = Modifier.fillMaxSize(),
                    )
                    else -> ProfileScreen(
                        state = state,
                        actions = ProfileActions(
                            onOpenBindings = { onPush(Screen.Bindings) },
                            onOpenNotificationSetup = { onPush(Screen.NotificationSetup) },
                            onOpenImport = { onPush(Screen.Import) },
                            onPickAvatar = viewModel::setAvatar,
                            onSetThemeAccent = viewModel::setThemeAccent,
                            onSetThemeBase = viewModel::setThemeBase,
                            onAddHeroImage = viewModel::addHeroImage,
                            onRemoveHeroImage = viewModel::removeHeroImage,
                            onResetHeroImages = viewModel::resetHeroImages,
                            onApplyGeminiArtTheme = viewModel::applyGeminiArtTheme,
                            onApplyBrandTheme = viewModel::applyBrandTheme,
                            onResetDefaultTheme = viewModel::resetDefaultTheme,
                            onSetBudget = viewModel::setDailyBudget,
                            onSetBudgetMode = viewModel::setBudgetMode,
                            onSetMonthlyBudget = viewModel::setMonthlyBudget,
                            onSetBudgetPeriod = viewModel::setBudgetPeriod,
                            onAddCustomCategory = viewModel::addCustomCategory,
                            onRemoveCustomCategory = viewModel::removeCustomCategory,
                            onAddUserTag = viewModel::addUserTag,
                            onRemoveUserTag = viewModel::removeUserTag,
                            onExportCsv = viewModel::exportCsvToUri,
                            onExportEncryptedBackup = viewModel::exportEncryptedBackupToUri,
                            onRestoreEncryptedBackup = viewModel::restoreEncryptedBackupFromUri,
                            onChangePassword = viewModel::changeLocalPassword,
                            onOpenAiEntry = { onPush(Screen.AiEntry()) },
                            onSaveGeminiConfig = { key, model, url ->
                                viewModel.saveGeminiConfig(key, model, url)
                            },
                            onSaveAiProviderConfig = viewModel::saveGeminiConfig,
                            onClearGeminiApiKey = { viewModel.clearGeminiApiKey() },
                            onClearAiProviderKey = viewModel::clearGeminiApiKey,
                            onTestGeminiConnection = viewModel::testGeminiConnection,
                            onLock = viewModel::lockLocal,
                            onDismissNotice = viewModel::consumeMessage,
                        ),
                        showBack = false,
                    )
                }
            }
            AnimatedVisibility(
                visible = toastMessage != null,
                enter = slideInVertically(tween(180)) { it / 2 } + fadeIn(tween(180)),
                exit = slideOutVertically(tween(180)) { it / 2 } + fadeOut(tween(160)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                toastMessage?.let { text ->
                    AkToastBanner(
                        message = text,
                        onDismiss = viewModel::consumeMessage,
                    )
                }
            }
            }
        }
    }
}

@Composable
internal fun AkBottomBar(
    current: Int,
    onQuickAdd: () -> Unit,
    onAiQuickAdd: () -> Unit,
    onSelect: (Int) -> Unit,
) {
    val reduced = rememberReducedMotion()
    val items = remember {
        listOf("流水" to AppIcons.NavLedger, "资产" to AppIcons.NavAsset,
            "统计" to AppIcons.NavStats, "我的" to AppIcons.NavProfile)
    }
    Column(Modifier.fillMaxWidth().background(Ak.PanelSolid.copy(alpha = 0.96f)).navigationBarsPadding()) {
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(Ak.Line))
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            items.forEachIndexed { index, (title, icon) ->
                if (index == TAB_STATS) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier.size(52.dp, 48.dp).clip(RoundedCornerShape(AkRadius.card))
                                .pressBounce(role = Role.Button, onLongClick = onAiQuickAdd,
                                    onLongClickLabel = "AI 记一笔", onClick = onQuickAdd)
                                .background(Ak.accent, RoundedCornerShape(AkRadius.card)),
                            contentAlignment = Alignment.Center,
                        ) { Icon(AppIcons.Add, "记一笔", tint = Ak.onAccent) }
                    }
                }
                val active = current == index
                val tint = if (active) Ak.accentText.readableOn(Ak.accent.copy(alpha = 0.10f).compositeOver(Ak.PanelSolid)) else Ak.TextDim
                val lift by animateFloatAsState(if (active) -2f else 0f, MotionTokens.SpatialFast, label = "tab")
                val fill by animateColorAsState(Ak.accent.copy(alpha = if (active) 0.10f else 0f),
                    MotionTokens.EffectsFastColor, label = "selection")
                Column(
                    Modifier.weight(1f).padding(horizontal = 3.dp).heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(14.dp)).background(fill)
                        .selectable(active, role = Role.Tab) { onSelect(index) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(icon, null, Modifier.size(22.dp).graphicsLayer {
                        translationY = if (reduced) 0f else lift.dp.toPx()
                    }, tint = tint)
                    Text(title, color = tint, style = AkType.meta, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}
