package com.morchid.ecardledger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.morchid.ecardledger.data.AccountIds
import com.morchid.ecardledger.data.AccountType
import com.morchid.ecardledger.data.AutoCategory
import com.morchid.ecardledger.data.BackupManager
import com.morchid.ecardledger.data.EntryTags
import com.morchid.ecardledger.data.GeminiClient
import com.morchid.ecardledger.data.ImageStore
import com.morchid.ecardledger.data.LedgerRepository
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 「我的」页的动作集合（同 [HomeActions] 的理由：收成对象，便于扩展）。
 */
data class ProfileActions(
    val onBack: () -> Unit = {},
    val onOpenBindings: () -> Unit = {},
    val onOpenNotificationSetup: () -> Unit = {},
    val onOpenImport: () -> Unit = {},
    val onPickAvatar: (android.net.Uri) -> Unit = {},
    /** 换主题色（传 [AkAccent] 的枚举名） */
    val onSetThemeAccent: (String) -> Unit = {},
    /** 换底色（传 [AkBase] 的枚举名） */
    val onSetThemeBase: (String) -> Unit = {},
    val onAddHeroImage: (android.net.Uri) -> Unit = {},
    val onRemoveHeroImage: (String) -> Unit = {},
    val onResetHeroImages: () -> Unit = {},
    /** 一键切换到 Gemini 星辉极光美术风格 */
    val onApplyGeminiArtTheme: () -> Unit = {},
    /** 一键切换到任意 AI 品牌主题套装（Gemini / DeepSeek / ChatGPT / Claude / Qwen） */
    val onApplyBrandTheme: (BrandThemePreset) -> Unit = {
        if (it == BrandThemePreset.GEMINI) onApplyGeminiArtTheme()
    },
    /** 恢复默认方舟风 */
    val onResetDefaultTheme: () -> Unit = {},
    /** 省钱计划的额度（设过之后在「我的」改） */
    val onSetBudget: (String) -> Unit = {},
    /** 切换花费方式：省钱计划 / 自由支出（额度保留） */
    val onSetBudgetMode: (Boolean) -> Unit = {},
    /** 设置月度总预算 */
    val onSetMonthlyBudget: (String) -> Unit = {},
    /** 切换预算周期：每日 / 月度 */
    val onSetBudgetPeriod: (LedgerRepository.BudgetPeriod) -> Unit = {},
    val onAddCustomCategory: (topCategory: String, subCategory: String) -> Unit = { _, _ -> },
    val onRemoveCustomCategory: (fullCategory: String) -> Unit = {},
    val onAddUserTag: (tag: String) -> Unit = {},
    val onRemoveUserTag: (tag: String) -> Unit = {},
    val onExportCsv: (android.net.Uri) -> Unit = {},
    val onExportEncryptedBackup: (android.net.Uri, String) -> Unit = { _, _ -> },
    val onRestoreEncryptedBackup: (android.net.Uri, String, BackupManager.RestoreMode) -> Unit = { _, _, _ -> },
    val onChangePassword: (oldPassword: String, newPassword: String, confirm: String) -> Unit =
        { _, _, _ -> },
    val onOpenAiEntry: () -> Unit = {},
    val onSaveGeminiConfig: (apiKey: String, model: String, baseUrl: String) -> Unit = { _, _, _ -> },
    val onSaveAiProviderConfig: (
        apiKey: String,
        model: String,
        baseUrl: String,
        providerId: String,
        protocol: GeminiClient.ApiProtocol,
    ) -> Unit = { key, model, url, _, _ -> onSaveGeminiConfig(key, model, url) },
    val onClearGeminiApiKey: () -> Unit = {},
    val onClearAiProviderKey: (providerId: String) -> Unit = { onClearGeminiApiKey() },
    val onTestGeminiConnection: () -> Unit = {},
    val onLock: () -> Unit = {},
    val onDismissNotice: () -> Unit = {},
)

/**
 * 「我的」页：账号、绑定、密码、锁定。
 *
 * 改密码做成**页内展开**而不是弹窗 —— 一来设置页弹模态框体验差，
 * 二来「带输入框的对话框」在 Robolectric 下渲染测试会卡死（本项目踩过），
 * 页内表单可以直接被渲染测试覆盖。
 */
@OptIn(ExperimentalMaterial3Api::class)
/**
 * 头像：方舟那种**方形切角**头像框，而不是圆的。
 * 没有设置过就显示一个斜线占位块。
 */
@Composable
fun AvatarView(ref: String, size: androidx.compose.ui.unit.Dp) {
    val context = LocalContext.current
    val bitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(
        initialValue = null,
        ref,
    ) {
        value = if (ref.isBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                ImageStore.load(context, ref, 320)?.asImageBitmap()
            }
        }
    }
    val image = bitmap
    Box(
        Modifier
            .size(size)
            .clip(AkCutCorner(cut = 10.dp, topStart = false, topEnd = true, bottomStart = true))
            .background(Ak.PanelHigh)
            .border(
                1.dp,
                Ak.LineStrong,
                AkCutCorner(cut = 10.dp, topStart = false, topEnd = true, bottomStart = true),
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = "头像",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            AkSlashes(count = 4, color = Ak.LineStrong)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
/**
 * 外观设置里的轮换图缩略图。
 * 直接从同一个 [ImageStore] 取，改动会立刻反映到三个页面的顶部图。
 */
@Composable
private fun HeroThumb(ref: String, size: androidx.compose.ui.unit.Dp) {
    if (isBrandHeroRef(ref)) {
        BrandHeroArt(ref, Modifier.size(size))
        return
    }
    val context = LocalContext.current
    val bitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, ref) {
        value = withContext(Dispatchers.IO) {
            ImageStore.load(context, ref, 200)?.asImageBitmap()
        }
    }
    val image = bitmap
    Box(
        Modifier
            .size(size)
            .background(Ak.PanelHigh),
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            AkSlashes(count = 3, color = Ak.LineStrong)
        }
    }
}

private enum class ProfileSection {
    THEME,
    BUDGET,
    TAGS_CATS,
    AI_CONFIG,
    BACKUP,
    PASSWORD,
}

@Composable
fun ProfileScreen(
    state: UiState,
    actions: ProfileActions = ProfileActions(),
    /** 作为主标签页时没有"上一级"，就不显示返回 */
    showBack: Boolean = true,
) {
    /** 单展开手风琴：同时只展开一项设置，彻底告别四屏长卷 */
    var expandedSection by remember { mutableStateOf<ProfileSection?>(null) }
    /** 正在查看的协议；null = 没打开 */
    var legalDoc by remember { mutableStateOf<LegalDoc?>(null) }
    var oldPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }

    val scrollState = rememberScrollState()

    val avatarPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) actions.onPickAvatar(uri) }

    val heroPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) actions.onAddHeroImage(uri) }

    val dismissKeyboard = rememberDismissKeyboard()

    val wechatOn = state.accountOf(AccountIds.WECHAT)?.enabled == true
    val alipayOn = state.accountOf(AccountIds.ALIPAY)?.enabled == true

    // 当前外观与预算摘要（显示在设置项右侧，不用点开也能一眼看到状态）
    val activeAccentLabel = AkAccent.entries.firstOrNull { it.name == state.themeAccent }?.label
        ?: AkAccent.AQUA.label
    val activeBaseLabel = AkBase.entries.firstOrNull { it.name == state.themeBase }?.label
        ?: AkBase.FROST.label
    val themeSummary = "$activeAccentLabel · $activeBaseLabel"
    val budgetSummary = when {
        state.monthBudget.hasBudget -> "月度 ${formatCurrencyUnsigned(state.monthBudget.budgetCents)}"
        state.today.hasBudget -> "每日 ${formatCurrencyUnsigned(state.today.budgetCents)}"
        else -> "自由支出"
    }
    val tagsCatsSummary = "${state.customCategories.size} 分类 · ${state.userTags.size} 标签"
    val aiPresetLabel = remember(state.geminiProviderId) {
        GeminiClient.presetById(state.geminiProviderId).label
    }
    val aiSummary = if (state.geminiConfigured) "$aiPresetLabel · 已配置" else "纯离线"

    fun toggle(section: ProfileSection) {
        expandedSection = if (expandedSection == section) null else section
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
            .fillMaxSize().statusBarsPadding()
                .verticalScroll(scrollState),
        ) {

            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                // ---------------------------------------------- 1. 顶部极简名片（无框直铺画布，含快捷锁定）
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = AkLayout.pagePadding, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val avatarInteraction = remember { MutableInteractionSource() }
                    Box(
                        Modifier.clickable(
                            interactionSource = avatarInteraction,
                            indication = null,
                        ) { avatarPicker.launch(arrayOf("image/*")) },
                    ) {
                        AvatarView(ref = state.avatarRef, size = 54.dp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            state.localUsername.ifBlank { "本机账号" },
                            color = Ak.Text,
                            style = AkType.sectionTitle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(AkSpace.xs))
                        Text(
                            "纯本地离线账号",
                            color = Ak.TextFaint,
                            style = AkType.meta,
                        )
                        Spacer(Modifier.height(AkSpace.xs))
                        val changeInteraction = remember { MutableInteractionSource() }
                        Text(
                            if (state.avatarRef.isBlank()) "+ 上传头像" else "更换头像",
                            color = Ak.accentText,
                            style = AkType.metaStrong,
                            modifier = Modifier.clickable(
                                interactionSource = changeInteraction,
                                indication = null,
                            ) { avatarPicker.launch(arrayOf("image/*")) },
                        )
                    }
                    OutlinedButton(
                        onClick = actions.onLock,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Ak.accentText),
                        contentPadding = PaddingValues(horizontal = AkSpace.md, vertical = AkSpace.xs),
                    ) {
                        Text("立即锁定", style = AkType.control)
                    }
                }
                AkLine()

                // ---------------------------------------------- 页内提示（仅存在消息/错误时显现的唯一焦点块）
                (state.error ?: state.message)?.let { text ->
                    Spacer(Modifier.height(AkSpace.md))
                    AkFocusBlock(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = AkLayout.pagePadding),
                        tone = if (state.error != null) Ak.Expense else Ak.accent,
                        contentPadding = 0.dp,
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = AkSpace.md, vertical = AkSpace.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text,
                                style = AkType.meta,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = actions.onDismissNotice,
                                contentPadding = PaddingValues(horizontal = AkSpace.sm, vertical = 0.dp),
                            ) { Text("知道了", style = AkType.metaStrong) }
                        }
                    }
                }

                Spacer(Modifier.height(20.dp))

                // ---------------------------------------------- 2. 第一组：记账与预算（无框原生设置流）
                ProfileGroupLabel("记账与预算")
                Column(Modifier.fillMaxWidth().padding(horizontal = AkLayout.pagePadding)) {
                    // 账户与绑定中心（附 4 渠道紧凑状态点，一眼看清无需展开大卡片）
                    ProfileMenuRow(
                        title = "账户与绑定中心",
                        value = "管理",
                        icon = AppIcons.CreditCard,
                        onClick = actions.onOpenBindings,
                        subtitle = {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ChannelDot("校园卡", state.loggedIn)
                                ChannelDot("微信", wechatOn)
                                ChannelDot("支付宝", alipayOn)
                                ChannelDot("无障碍", state.accessibilityConnected)
                            }
                        },
                    )
                    AkInsetDivider(startIndent = 30.dp, endIndent = 0.dp)
                    ProfileMenuRow(
                        title = "自动记账引导",
                        value = when {
                            state.accessibilityConnected -> "无障碍运行中"
                            state.notificationAccessGranted -> "通知已开启"
                            else -> "去设置"
                        },
                        valueHighlight = state.accessibilityConnected || state.notificationAccessGranted,
                        icon = AppIcons.Bell,
                        onClick = actions.onOpenNotificationSetup,
                    )
                    AkInsetDivider(startIndent = 30.dp, endIndent = 0.dp)
                    // 花费方式与预算
                    ProfileMenuRow(
                        title = "花费方式与预算",
                        value = budgetSummary,
                        icon = AppIcons.NavAsset,
                        expanded = expandedSection == ProfileSection.BUDGET,
                        onClick = { toggle(ProfileSection.BUDGET) },
                    )
                    AkExpandableVisibility(expandedSection == ProfileSection.BUDGET) {
                        Column(Modifier.fillMaxWidth()) {
                            Spacer(Modifier.height(8.dp))
                            BudgetEditor(
                                state = state,
                                onSetBudget = actions.onSetBudget,
                                onSetBudgetMode = actions.onSetBudgetMode,
                                onSetMonthlyBudget = actions.onSetMonthlyBudget,
                                onSetBudgetPeriod = actions.onSetBudgetPeriod,
                                hint = "可选每日计划或月度总预算，保存后资产页会实时显示剩余进度。",
                                embedded = true,
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                    }
                    AkInsetDivider(startIndent = 30.dp, endIndent = 0.dp)
                    // 分类与自定义标签
                    ProfileMenuRow(
                        title = "分类与自定义标签",
                        value = tagsCatsSummary,
                        icon = AppIcons.Tag,
                        expanded = expandedSection == ProfileSection.TAGS_CATS,
                        onClick = { toggle(ProfileSection.TAGS_CATS) },
                    )
                    AkExpandableVisibility(expandedSection == ProfileSection.TAGS_CATS) {
                        Column(Modifier.fillMaxWidth()) {
                            Spacer(Modifier.height(8.dp))
                            CategoryAndTagManagerPanel(
                                customCategories = state.customCategories,
                                userTags = state.userTags,
                                onAddCustomCategory = actions.onAddCustomCategory,
                                onRemoveCustomCategory = actions.onRemoveCustomCategory,
                                onAddUserTag = actions.onAddUserTag,
                                onRemoveUserTag = actions.onRemoveUserTag,
                                embedded = true,
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                    }
                }

                Spacer(Modifier.height(22.dp))
                AkLine()
                Spacer(Modifier.height(20.dp))

                // ---------------------------------------------- 3. 第二组：外观、AI 与安全（无框原生设置流）
                ProfileGroupLabel("外观、AI 与安全")
                Column(Modifier.fillMaxWidth().padding(horizontal = AkLayout.pagePadding)) {
                    // 外观与主题
                    ProfileMenuRow(
                        title = "外观与主题",
                        value = themeSummary,
                        icon = AppIcons.Sliders,
                        expanded = expandedSection == ProfileSection.THEME,
                        onClick = { toggle(ProfileSection.THEME) },
                    )
                    AkExpandableVisibility(expandedSection == ProfileSection.THEME) {
                        Column(Modifier.fillMaxWidth()) {
                            Spacer(Modifier.height(8.dp))
                            ThemeSettingsBody(
                                state = state,
                                onApplyBrandTheme = actions.onApplyBrandTheme,
                                onSetThemeBase = actions.onSetThemeBase,
                                onSetThemeAccent = actions.onSetThemeAccent,
                                onAddHeroImage = { heroPicker.launch(arrayOf("image/*")) },
                                onRemoveHeroImage = actions.onRemoveHeroImage,
                                onResetHeroImages = actions.onResetHeroImages,
                                onResetDefaultTheme = actions.onResetDefaultTheme,
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                    }

                    AkInsetDivider(startIndent = 30.dp, endIndent = 0.dp)

                    // 配置大模型 API（AI 记账与时段分析入口已移至「记一笔」与「统计」顶部）
                    ProfileMenuRow(
                        title = "配置大模型 API",
                        value = aiSummary,
                        valueHighlight = state.geminiConfigured,
                        icon = AppIcons.Sparkles,
                        expanded = expandedSection == ProfileSection.AI_CONFIG,
                        onClick = { toggle(ProfileSection.AI_CONFIG) },
                    )
                    AkExpandableVisibility(expandedSection == ProfileSection.AI_CONFIG) {
                        Column(Modifier.fillMaxWidth()) {
                            Spacer(Modifier.height(8.dp))
                            GeminiConfigPanel(
                                state = state,
                                onOpenAiEntry = actions.onOpenAiEntry,
                                onSaveConfig = actions.onSaveAiProviderConfig,
                                onClearKey = actions.onClearAiProviderKey,
                                onTestConnection = actions.onTestGeminiConnection,
                                embedded = true,
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                    }

                    AkInsetDivider(startIndent = 30.dp, endIndent = 0.dp)

                    // 账单导入与离线备份
                    ProfileMenuRow(
                        title = "账单导入与离线备份",
                        value = "导入 / CSV / 加密",
                        icon = AppIcons.Download,
                        expanded = expandedSection == ProfileSection.BACKUP,
                        onClick = { toggle(ProfileSection.BACKUP) },
                    )
                    AkExpandableVisibility(expandedSection == ProfileSection.BACKUP) {
                        Column(Modifier.fillMaxWidth()) {
                            Spacer(Modifier.height(8.dp))
                            DataBackupPanel(
                                busy = state.backupBusy,
                                onOpenImport = actions.onOpenImport,
                                onExportCsv = actions.onExportCsv,
                                onExportEncryptedBackup = actions.onExportEncryptedBackup,
                                onRestoreEncryptedBackup = actions.onRestoreEncryptedBackup,
                                embedded = true,
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                    }

                    AkInsetDivider(startIndent = 30.dp, endIndent = 0.dp)

                    // 修改密码
                    ProfileMenuRow(
                        title = "修改密码",
                        value = "本机锁屏",
                        icon = AppIcons.Lock,
                        expanded = expandedSection == ProfileSection.PASSWORD,
                        onClick = { toggle(ProfileSection.PASSWORD) },
                    )
                    AkExpandableVisibility(expandedSection == ProfileSection.PASSWORD) {
                        Column(Modifier.fillMaxWidth()) {
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = oldPassword,
                                onValueChange = { oldPassword = it },
                                label = { Text("当前密码") },
                                singleLine = true,
                                enabled = !state.loading,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    imeAction = ImeAction.Next,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = newPassword,
                                onValueChange = { newPassword = it },
                                label = { Text("新密码") },
                                singleLine = true,
                                enabled = !state.loading,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    imeAction = ImeAction.Next,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = confirmPassword,
                                onValueChange = { confirmPassword = it },
                                label = { Text("确认新密码") },
                                singleLine = true,
                                enabled = !state.loading,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    imeAction = ImeAction.Done,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(10.dp))
                            Row2(
                                left = {
                                    Button(
                                        onClick = {
                                            actions.onChangePassword(oldPassword, newPassword, confirmPassword)
                                            oldPassword = ""; newPassword = ""; confirmPassword = ""
                                            expandedSection = null
                                            dismissKeyboard()
                                        },
                                        enabled = !state.loading,
                                    ) { Text("保存") }
                                },
                                right = {
                                    TextButton(
                                        onClick = {
                                            expandedSection = null
                                            oldPassword = ""; newPassword = ""; confirmPassword = ""
                                        },
                                    ) { Text("取消") }
                                },
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "纯本地账号不支持找回密码，修改后请妥善记住。",
                                style = MaterialTheme.typography.bodySmall,
                                color = Ak.TextDim,
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }

                // ---------------------------------------------- 底部协议
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { legalDoc = LegalDoc.TERMS }) {
                        Text("用户协议", style = AkType.meta, color = Ak.TextDim)
                    }
                    Text("·", style = AkType.meta, color = Ak.TextFaint)
                    TextButton(onClick = { legalDoc = LegalDoc.PRIVACY }) {
                        Text("隐私政策", style = AkType.meta, color = Ak.TextDim)
                    }
                }
                legalDoc?.let { doc ->
                    LegalDialog(doc = doc, onDismiss = { legalDoc = null })
                }

                Spacer(Modifier.height(18.dp))
            }
        }

        // 状态栏下缘羽化，避免滚动文本透过。
        if (scrollState.value > 50) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Ak.Bg.copy(alpha = 0.96f),
                            0.72f to Ak.Bg.copy(alpha = 0.88f),
                            1.0f to Color.Transparent,
                        ),
                    )
                    .statusBarsPadding()
                    .height(12.dp),
            )
        }
    }
}

@Composable
private fun ProfileGroupLabel(title: String) {
    Text(
        text = title,
        color = Ak.TextFaint,
        style = AkType.metaStrong,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = AkLayout.pagePadding, bottom = AkSpace.sm),
    )
}

@Composable
private fun ProfileMenuRow(
    title: String,
    value: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    expanded: Boolean? = null,
    valueHighlight: Boolean = false,
    subtitle: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .pressBounce(scaleDown = 0.99f, onClick = onClick)
            .heightIn(min = AkLayout.touch)
            .padding(vertical = AkSpace.md),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, Modifier.size(20.dp), tint = Ak.accentText)
            Spacer(Modifier.width(AkSpace.md))
            Text(
                text = title,
                color = Ak.Text,
                style = AkType.bodyStrong,
                modifier = Modifier.weight(1f),
            )
            if (value.isNotEmpty()) {
                Spacer(Modifier.width(AkSpace.sm))
                Text(
                    text = value,
                    modifier = Modifier.widthIn(max = 124.dp),
                    color = if (valueHighlight) Ak.Income else Ak.TextDim,
                    style = AkType.meta,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(AkSpace.xs))
            }
            if (expanded == null) Icon(AppIcons.ChevronRight, null, Modifier.size(18.dp), tint = Ak.TextDim)
            else AkDisclosure(expanded)
        }
        if (subtitle != null) {
            Spacer(Modifier.height(AkSpace.sm))
            subtitle()
        }
    }
}

@Composable
private fun ChannelDot(label: String, active: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (active) Ak.Income else Ak.LineStrong),
        )
        Spacer(Modifier.width(AkSpace.xs))
        Text(
            text = label,
            color = if (active) Ak.TextDim else Ak.TextFaint,
            style = AkType.meta,
        )
    }
}

@Composable
private fun ThemeSettingsBody(
    state: UiState,
    onApplyBrandTheme: (BrandThemePreset) -> Unit,
    onSetThemeBase: (String) -> Unit,
    onSetThemeAccent: (String) -> Unit,
    onAddHeroImage: () -> Unit,
    onRemoveHeroImage: (String) -> Unit,
    onResetHeroImages: () -> Unit,
    onResetDefaultTheme: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Text("AI 品牌主题套装（一键换肤）", color = Ak.Text, style = AkType.control)
        Spacer(Modifier.height(AkSpace.sm))
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
        ) {
            val activeAccentName = state.themeAccent.ifBlank { AkAccent.AQUA.name }
            val activeBaseName = state.themeBase.ifBlank { AkBase.FROST.name }
            BrandThemePreset.entries.forEach { preset ->
                val selected = activeAccentName == preset.accent.name && activeBaseName == preset.base.name
                val interaction = remember { MutableInteractionSource() }
                val cardShape = RoundedCornerShape(AkRadius.card)
                Column(
                    Modifier
                        .width(128.dp)
                        .clip(cardShape)
                        .background(Ak.PanelHigh)
                        .border(
                            width = if (selected) 1.6.dp else 1.dp,
                            brush = if (selected) {
                                Brush.linearGradient(preset.style.gradientColors)
                            } else {
                                SolidColor(Ak.Line)
                            },
                            shape = cardShape,
                        )
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                        ) { onApplyBrandTheme(preset) }
                        .padding(horizontal = AkSpace.md, vertical = AkSpace.sm),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(20.dp)
                                .clip(RoundedCornerShape(AkRadius.chip))
                                .background(Brush.linearGradient(preset.style.gradientColors)),
                            contentAlignment = Alignment.Center,
                        ) {
                            BrandEmblem(
                                style = preset.style,
                                size = 12.dp,
                                brush = SolidColor(Color.White),
                            )
                        }
                        Spacer(Modifier.width(AkSpace.xs))
                        Text(
                            preset.label,
                            color = Ak.Text,
                            style = AkType.metaStrong,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(AkSpace.xs))
                    Text(
                        preset.subtitle,
                        color = Ak.TextFaint,
                        style = AkType.meta,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(AkSpace.md))

        Text("底色", color = Ak.Text, style = AkType.control)
        Spacer(Modifier.height(AkSpace.sm))
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
        ) {
            val currentBase = state.themeBase.ifBlank { AkBase.FROST.name }
            AkBase.entries.forEach { option ->
                val selected = option.name == currentBase
                ThemeTile(option.label, option, Ak.accent, selected) { onSetThemeBase(option.name) }
            }
        }
        Spacer(Modifier.height(AkSpace.md))

        Text("主题色", color = Ak.Text, style = AkType.control)
        Spacer(Modifier.height(AkSpace.sm))
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(AkSpace.md),
        ) {
            val current = state.themeAccent.ifBlank { AkAccent.AQUA.name }
            AkAccent.entries.forEach { option ->
                val selected = option.name == current
                ThemeTile(option.label, Ak.base, option.color, selected) { onSetThemeAccent(option.name) }
            }
        }
        Spacer(Modifier.height(AkSpace.md))

        Text("顶部图片", color = Ak.Text, style = AkType.control)
        Spacer(Modifier.height(AkSpace.sm))
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
            verticalAlignment = Alignment.Top,
        ) {
            state.heroImages.forEach { ref ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    HeroThumb(ref = ref, size = 50.dp)
                    TextButton(
                        onClick = { onRemoveHeroImage(ref) },
                        contentPadding = PaddingValues(horizontal = AkSpace.xs, vertical = 0.dp),
                    ) {
                        Text("移除", color = Ak.TextDim, style = AkType.meta)
                    }
                }
            }
            val addInteraction = remember { MutableInteractionSource() }
            val addShape = RoundedCornerShape(AkRadius.control)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier
                        .size(50.dp)
                        .clip(addShape)
                        .background(Ak.PanelHigh, addShape)
                        .border(0.5.dp, Ak.Line, addShape)
                        .clickable(
                            interactionSource = addInteraction,
                            indication = null,
                        ) { onAddHeroImage() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.Add, "添加顶部图片", Modifier.size(20.dp), tint = Ak.accentText)
                }
                TextButton(
                    onClick = onAddHeroImage,
                    contentPadding = PaddingValues(horizontal = AkSpace.xs, vertical = 0.dp),
                ) {
                    Text("添加", color = Ak.TextDim, style = AkType.meta)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(AkSpace.sm)) {
            TextButton(onClick = onResetHeroImages) {
                Text("恢复默认两张", color = Ak.TextDim, style = AkType.metaStrong)
            }
            TextButton(onClick = onResetDefaultTheme) {
                Text("恢复默认方舟风", color = Ak.TextDim, style = AkType.metaStrong)
            }
        }
    }
}

@Composable
private fun BindingLine(name: String, status: String, on: Boolean) {
    Row2(
        left = {
            Text(name, style = MaterialTheme.typography.bodyLarge)
        },
        right = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (on) Icon(AppIcons.Check, null, Modifier.size(16.dp), tint = Ak.Income)
                Text(status, style = MaterialTheme.typography.bodySmall, color = if (on) Ak.Income else Ak.TextDim)
            }
        },
    )
}

/** 一行两栏：左标题、右状态。抽出来避免各处重复写 Row + weight */
@Composable
private fun Row2(
    left: @Composable () -> Unit,
    right: @Composable () -> Unit,
) {
    androidx.compose.foundation.layout.Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        left()
        right()
    }
}

/** 给外部判断「这个渠道是否开着」用（保持和仓库层一致的语义） */
internal fun UiState.isChannelOn(type: AccountType): Boolean {
    val id = when (type) {
        AccountType.WECHAT -> AccountIds.WECHAT
        AccountType.ALIPAY -> AccountIds.ALIPAY
        else -> return false
    }
    return accountOf(id)?.enabled == true
}

/**
 * 「我的」页内联管理自定义标签与自定义分类。
 * 输入表单默认折叠，点「+ 新增标签 / + 新增分类」展开，避免页面冗长。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryAndTagManagerPanel(
    customCategories: List<String>,
    userTags: List<String>,
    onAddCustomCategory: (String, String) -> Unit,
    onRemoveCustomCategory: (String) -> Unit,
    onAddUserTag: (String) -> Unit,
    onRemoveUserTag: (String) -> Unit,
    embedded: Boolean = false,
) {
    var addingTag by remember { mutableStateOf(false) }
    var tagInput by remember { mutableStateOf("") }
    var addingCat by remember { mutableStateOf(false) }
    var selectedParentCat by remember { mutableStateOf("") }
    var topCatInput by remember { mutableStateOf("") }
    var subCatInput by remember { mutableStateOf("") }
    val dismissKeyboard = rememberDismissKeyboard()

    val content: @Composable () -> Unit = {
        if (!embedded) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(width = 3.dp, height = 14.dp)
                        .background(Ak.accent),
                )
                Spacer(Modifier.width(AkSpace.sm))
                Text("分类与自定义标签", color = Ak.Text, style = AkType.sectionTitle)
            }
            Spacer(Modifier.height(AkSpace.xs))
        }
        Text(
            "内置已细化 12 大类、50+ 子类；可再补充自定义分类与 #标签，记账和筛选时随时可用。",
            color = Ak.TextDim,
            style = AkType.meta,
        )

        Spacer(Modifier.height(AkSpace.md))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("自定义标签（点按移除）", color = Ak.Text, style = AkType.control)
            TextButton(onClick = { addingTag = !addingTag }) {
                Text(if (addingTag) "收起" else "+ 新增标签", color = Ak.accentText, style = AkType.metaStrong)
            }
        }
        if (userTags.isEmpty()) {
            Text("暂无预设标签，点右上角「+ 新增标签」添加。", color = Ak.TextFaint, style = AkType.meta)
        } else {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                verticalArrangement = Arrangement.spacedBy(AkSpace.sm),
            ) {
                userTags.forEach { tag ->
                    val inter = remember { MutableInteractionSource() }
                    Box(
                        Modifier
                            .background(Ak.PanelHigh)
                            .clickable(interactionSource = inter, indication = null) {
                                onRemoveUserTag(tag)
                            }
                            .padding(horizontal = AkSpace.sm, vertical = AkSpace.xs),
                    ) {
                        RemoveLabel("#$tag")
                    }
                }
            }
        }
        if (addingTag) {
            Spacer(Modifier.height(AkSpace.sm))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
            ) {
                OutlinedTextField(
                    value = tagInput,
                    onValueChange = { tagInput = it },
                    label = { Text("标签名（如 宿舍AA、双十一）") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        val clean = EntryTags.normalize(tagInput)
                        if (clean.isNotEmpty()) {
                            onAddUserTag(clean)
                            tagInput = ""
                            addingTag = false
                            dismissKeyboard()
                        }
                    },
                    enabled = EntryTags.normalize(tagInput).isNotEmpty(),
                ) { Text("添加") }
            }
        }

        Spacer(Modifier.height(AkSpace.md))
        AkLine()
        Spacer(Modifier.height(AkSpace.sm))

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("自定义分类（点按移除）", color = Ak.Text, style = AkType.control)
            TextButton(onClick = { addingCat = !addingCat }) {
                Text(if (addingCat) "收起" else "+ 新增分类", color = Ak.accentText, style = AkType.metaStrong)
            }
        }
        if (customCategories.isEmpty()) {
            Text("尚未添加自定义分类，可扩充一级分类或给已有分类加子类。", color = Ak.TextFaint, style = AkType.meta)
        } else {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                verticalArrangement = Arrangement.spacedBy(AkSpace.sm),
            ) {
                customCategories.forEach { cat ->
                    val inter = remember { MutableInteractionSource() }
                    Box(
                        Modifier
                            .background(Ak.PanelHigh)
                            .clickable(interactionSource = inter, indication = null) {
                                onRemoveCustomCategory(cat)
                            }
                            .padding(horizontal = AkSpace.sm, vertical = AkSpace.xs),
                    ) {
                        RemoveLabel(cat)
                    }
                }
            }
        }
        if (addingCat) {
            Spacer(Modifier.height(AkSpace.sm))
            Text("归属到已有大类（可选，不选则新建一级大类）：", color = Ak.TextDim, style = AkType.meta)
            Spacer(Modifier.height(AkSpace.xs))
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
            ) {
                val newSel = selectedParentCat.isEmpty()
                val newInter = remember { MutableInteractionSource() }
                Box(
                    Modifier
                        .background(akChipBackground(newSel))
                        .clickable(interactionSource = newInter, indication = null) {
                            selectedParentCat = ""
                        }
                        .padding(horizontal = AkSpace.sm, vertical = AkSpace.xs),
                ) {
                    Text("新建大类", color = akChipText(newSel), style = AkType.metaStrong)
                }
                AutoCategory.DEFAULT_CATEGORIES.filter { it != "其他" }.forEach { parent ->
                    val sel = selectedParentCat == parent
                    val inter = remember { MutableInteractionSource() }
                    Box(
                        Modifier
                            .background(akChipBackground(sel))
                            .clickable(interactionSource = inter, indication = null) {
                                selectedParentCat = parent
                            }
                            .padding(horizontal = AkSpace.sm, vertical = AkSpace.xs),
                    ) {
                        Text(parent, color = akChipText(sel), style = AkType.metaStrong)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            if (selectedParentCat.isEmpty()) {
                OutlinedTextField(
                    value = topCatInput,
                    onValueChange = { topCatInput = it },
                    label = { Text("一级分类名（如 宠物、兴趣）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = subCatInput,
                    onValueChange = { subCatInput = it },
                    label = {
                        Text(
                            if (selectedParentCat.isEmpty()) {
                                "二级子分类名（可选，如 宠物粮）"
                            } else {
                                "「$selectedParentCat」下的新子类名"
                            },
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                val targetTop = selectedParentCat.ifEmpty { topCatInput.trim() }
                val canAdd = targetTop.isNotEmpty() && (selectedParentCat.isEmpty() || subCatInput.isNotBlank())
                Button(
                    onClick = {
                        onAddCustomCategory(targetTop, subCatInput.trim())
                        topCatInput = ""
                        subCatInput = ""
                        addingCat = false
                        dismissKeyboard()
                    },
                    enabled = canAdd,
                ) { Text("添加") }
            }
        }
    }

    if (embedded) {
        Column(Modifier.fillMaxWidth()) { content() }
    } else {
        AkPanel(tag = "TAGS & CATS") { content() }
    }
}

/**
 * 纯本地数据导出（UTF-8 BOM CSV）与 AES-256-GCM 口令加密全量备份/恢复面板。
 * 密码输入区默认折叠，点按钮后按需展开，保持页面清爽并兼容自动化渲染测试。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DataBackupPanel(
    busy: Boolean,
    onOpenImport: (() -> Unit)? = null,
    onExportCsv: (android.net.Uri) -> Unit,
    onExportEncryptedBackup: (android.net.Uri, String) -> Unit,
    onRestoreEncryptedBackup: (android.net.Uri, String, BackupManager.RestoreMode) -> Unit,
    embedded: Boolean = false,
) {
    var mode by remember { mutableStateOf("") } // "" | "backup" | "restore"
    var backupPwd by remember { mutableStateOf("") }
    var backupPwdConfirm by remember { mutableStateOf("") }
    var pendingBackupPwd by remember { mutableStateOf("") }
    var restorePwd by remember { mutableStateOf("") }
    var restoreMode by remember { mutableStateOf(BackupManager.RestoreMode.MERGE) }
    var pendingRestorePwd by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    val dismissKeyboard = rememberDismissKeyboard()

    val csvCreator = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri -> if (uri != null) onExportCsv(uri) }

    val backupCreator = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val pwd = pendingBackupPwd
        pendingBackupPwd = ""
        if (uri != null && pwd.isNotEmpty()) {
            onExportEncryptedBackup(uri, pwd)
            backupPwd = ""
            backupPwdConfirm = ""
            mode = ""
        }
    }

    val backupOpener = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val pwd = pendingRestorePwd
        pendingRestorePwd = ""
        if (uri != null && pwd.isNotEmpty()) {
            onRestoreEncryptedBackup(uri, pwd, restoreMode)
            restorePwd = ""
            mode = ""
        }
    }

    fun stamp(): String = SimpleDateFormat("yyyyMMdd_HHmm", Locale.CHINA).format(Date())

    val content: @Composable () -> Unit = {
        if (!embedded) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(width = 3.dp, height = 14.dp)
                        .background(Ak.accent),
                )
                Spacer(Modifier.width(AkSpace.sm))
                Text("数据导出与离线备份", color = Ak.Text, style = AkType.sectionTitle)
            }
            Spacer(Modifier.height(AkSpace.xs))
        }
        Text(
            "纯离线保存与换机迁移：支持标准 CSV 表格，以及 AES-256 口令加密全量备份（含账目、账户、标签、自定义分类与院校，不含登录密码与校园卡凭据）。",
            color = Ak.TextDim,
            style = AkType.meta,
        )
        Spacer(Modifier.height(AkSpace.md))

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
            verticalArrangement = Arrangement.spacedBy(AkSpace.sm),
        ) {
            if (onOpenImport != null) {
                Button(
                    onClick = onOpenImport,
                    enabled = !busy,
                ) { Text("导入官方账单") }
            }
            OutlinedButton(
                onClick = {
                    localError = null
                    csvCreator.launch("我的账本_账单_${stamp()}.csv")
                },
                enabled = !busy,
            ) { Text("导出 CSV 账单") }

            OutlinedButton(
                onClick = {
                    localError = null
                    mode = if (mode == "backup") "" else "backup"
                },
                enabled = !busy,
            ) { Text(if (mode == "backup") "收起加密备份" else "加密全量备份") }

            OutlinedButton(
                onClick = {
                    localError = null
                    mode = if (mode == "restore") "" else "restore"
                },
                enabled = !busy,
            ) { Text(if (mode == "restore") "收起恢复" else "从加密备份恢复") }
        }

        if (busy) {
            Spacer(Modifier.height(AkSpace.sm))
            Text("正在处理数据，请稍候...", color = Ak.accentText, style = AkType.meta)
        }

        localError?.let { err ->
            Spacer(Modifier.height(AkSpace.sm))
            Text(err, color = MaterialTheme.colorScheme.error, style = AkType.meta)
        }

        AkExpandableVisibility(mode == "backup") {
            Column(Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(AkSpace.md))
                Text(
                    "请为这份备份文件设置一个加密密码（至少 ${BackupManager.MIN_PASSWORD_LENGTH} 位），换机恢复时需要输入同一密码：",
                    color = Ak.TextDim,
                    style = AkType.meta,
                )
                Spacer(Modifier.height(AkSpace.sm))
                OutlinedTextField(
                    value = backupPwd,
                    onValueChange = { backupPwd = it; localError = null },
                    label = { Text("备份密码") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(AkSpace.sm))
                OutlinedTextField(
                    value = backupPwdConfirm,
                    onValueChange = { backupPwdConfirm = it; localError = null },
                    label = { Text("再次确认备份密码") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(AkSpace.sm))
                Button(
                    onClick = {
                        val invalid = BackupManager.validateBackupPassword(backupPwd)
                        when {
                            invalid != null -> localError = invalid
                            backupPwd != backupPwdConfirm -> localError = "两次输入的备份密码不一致"
                            else -> {
                                localError = null
                                pendingBackupPwd = backupPwd
                                dismissKeyboard()
                                backupCreator.launch("我的账本_加密备份_${stamp()}.ecardbak")
                            }
                        }
                    },
                    enabled = !busy,
                ) { Text("选择保存位置并备份") }
            }
        }

        AkExpandableVisibility(mode == "restore") {
            Column(Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(AkSpace.md))
                Text("选择恢复方式：", color = Ak.Text, style = AkType.metaStrong)
                Spacer(Modifier.height(AkSpace.sm))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                    verticalArrangement = Arrangement.spacedBy(AkSpace.sm),
                ) {
                    listOf(
                        BackupManager.RestoreMode.MERGE to "合并恢复（保留现有数据）",
                        BackupManager.RestoreMode.REPLACE to "覆盖恢复（清空后还原）",
                    ).forEach { (option, label) ->
                        val sel = restoreMode == option
                        val inter = remember { MutableInteractionSource() }
                        Box(
                            Modifier
                                .background(akChipBackground(sel))
                                .clickable(interactionSource = inter, indication = null) {
                                    restoreMode = option
                                }
                                .padding(horizontal = AkSpace.md, vertical = AkSpace.sm),
                        ) {
                            Text(
                                label,
                                color = akChipText(sel),
                                style = AkType.metaStrong,
                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }
                if (restoreMode == BackupManager.RestoreMode.REPLACE) {
                    Spacer(Modifier.height(AkSpace.xs))
                    Text(
                        "注意：覆盖恢复会清空本机当前所有账目与账户，再用备份文件完整替换（不会改你的本机登录密码）。",
                        color = MaterialTheme.colorScheme.error,
                        style = AkType.meta,
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = restorePwd,
                    onValueChange = { restorePwd = it; localError = null },
                    label = { Text("输入备份密码") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        if (restorePwd.isBlank()) {
                            localError = "请先输入备份密码"
                        } else {
                            localError = null
                            pendingRestorePwd = restorePwd
                            dismissKeyboard()
                            backupOpener.launch(arrayOf("*/*"))
                        }
                    },
                    enabled = !busy,
                ) { Text("选择备份文件并恢复") }
            }
        }
    }

    if (embedded) {
        Column(Modifier.fillMaxWidth()) { content() }
    } else {
        AkPanel(tag = "DATA & BACKUP") { content() }
    }
}

/**
 * 多模型 AI 助手配置面板（页内展开表单，不弹模态框）：
 *  - 默认关闭（保持 100% 纯离线）；
 *  - 支持 Google Gemini（Interactions v1）及 DeepSeek / 通义千问 / Kimi / 智谱 GLM / OpenAI 等任意兼容接口；
 *  - 用户自备 API Key（BYOK），经 Android Keystore AES-256-GCM 加密存储。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GeminiConfigPanel(
    state: UiState,
    onOpenAiEntry: () -> Unit,
    onSaveConfig: (
        apiKey: String,
        model: String,
        baseUrl: String,
        providerId: String,
        protocol: GeminiClient.ApiProtocol,
    ) -> Unit,
    onClearKey: (providerId: String) -> Unit,
    onTestConnection: () -> Unit,
    embedded: Boolean = false,
) {
    var expanded by remember { mutableStateOf(embedded) }
    var apiKeyInput by remember { mutableStateOf("") }
    var showApiKey by remember { mutableStateOf(false) }
    var selectedProviderId by remember(state.geminiProviderId) { mutableStateOf(state.geminiProviderId) }
    var selectedProtocol by remember(state.geminiProtocol) { mutableStateOf(state.geminiProtocol) }
    var modelInput by remember(state.geminiModel) { mutableStateOf(state.geminiModel) }
    var baseUrlInput by remember(state.geminiBaseUrl) { mutableStateOf(state.geminiBaseUrl) }
    val dismissKeyboard = rememberDismissKeyboard()
    val clipboard = LocalClipboardManager.current

    val currentPreset = remember(selectedProviderId) { GeminiClient.presetById(selectedProviderId) }
    val savedPresetLabel = remember(state.geminiProviderId) { GeminiClient.presetById(state.geminiProviderId).label }

    val content: @Composable () -> Unit = {
        if (!embedded) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GeminiSparkle(size = 15.dp)
                    Spacer(Modifier.width(AkSpace.sm))
                    Text(
                        "AI 记账助手（支持多模型）",
                        color = Ak.Text,
                        style = AkType.sectionTitle,
                    )
                }
                Text(
                    if (state.geminiConfigured) "已启用" else "纯离线",
                    color = if (state.geminiConfigured) Ak.Income else Ak.TextFaint,
                    style = AkType.metaStrong,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(AkSpace.xs))
        }
        Text(
            if (state.geminiConfigured) {
                "当前：$savedPresetLabel · ${state.geminiModel}（${state.geminiKeyMasked.ifBlank { "已加密保存" }}）"
            } else {
                "可选功能：可接入 Gemini / DeepSeek / 通义千问 / Kimi / 智谱 / OpenAI 等任意兼容 API Key。"
            },
            color = Ak.TextDim,
            style = AkType.meta,
        )
        Spacer(Modifier.height(AkSpace.xs))
        Text(
            "隐私边界：仅手动点击时联网；API Key 走系统 Keystore AES-GCM 加密，绝不写入备份或日志；Gemini 协议强制 store=false。",
            color = Ak.TextFaint,
            style = AkType.meta,
        )
        if (!embedded) {
            Spacer(Modifier.height(AkSpace.md))
            Button(
                onClick = onOpenAiEntry,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("打开 AI 助手（智能记账 / 时段账单分析）")
            }
            Spacer(Modifier.height(AkSpace.sm))
            OutlinedButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (expanded) "收起 AI 模型配置" else "配置大模型 API")
            }
        }

        AkExpandableVisibility(expanded) {
            Column(Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(AkSpace.md))
                if (!embedded) {
                    AkLine()
                    Spacer(Modifier.height(AkSpace.md))
                }

                Text("选择服务商（各厂商密钥独立加密保存）", color = Ak.TextDim, style = AkType.metaStrong, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(AkSpace.sm))
                val selectedProviderHasKey = selectedProviderId in state.configuredAiProviders ||
                    (state.geminiConfigured && selectedProviderId == state.geminiProviderId)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                    verticalArrangement = Arrangement.spacedBy(AkSpace.sm),
                ) {
                    GeminiClient.PROVIDER_PRESETS.forEach { preset ->
                        val hasSaved = preset.id in state.configuredAiProviders ||
                            (state.geminiConfigured && preset.id == state.geminiProviderId)
                        FilterChip(
                            selected = selectedProviderId == preset.id,
                            onClick = {
                                selectedProviderId = preset.id
                                selectedProtocol = preset.protocol
                                baseUrlInput = preset.baseUrl
                                modelInput = preset.defaultModel
                            },
                            label = {
                                Text(
                                    if (hasSaved) "${preset.label} ●" else preset.label,
                                    style = AkType.metaStrong,
                                )
                            },
                        )
                    }
                }
                Spacer(Modifier.height(AkSpace.xs))
                Text(currentPreset.hint, color = Ak.TextFaint, style = AkType.meta)

                Spacer(Modifier.height(AkSpace.md))
                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = { apiKeyInput = it },
                    label = {
                        Text(
                            if (selectedProviderHasKey) {
                                "${currentPreset.label} API Key（已存，留空保留）"
                            } else {
                                "${currentPreset.label} API Key"
                            },
                        )
                    },
                    placeholder = { Text(if (selectedProtocol == GeminiClient.ApiProtocol.GEMINI_INTERACTIONS) "AIza..." else "sk-...") },
                    singleLine = true,
                    // 用普通 Ascii 键盘避免小米/国产 ROM 弹出禁用粘贴的安全密码键盘，并提供一键粘贴
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next,
                    ),
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(
                                onClick = {
                                    val pasted = clipboard.getText()?.text?.trim().orEmpty()
                                    if (pasted.isNotEmpty()) apiKeyInput = pasted
                                },
                                contentPadding = PaddingValues(horizontal = AkSpace.sm, vertical = 0.dp),
                            ) {
                                Text("粘贴", color = Ak.accentText, style = AkType.metaStrong)
                            }
                            TextButton(
                                onClick = { showApiKey = !showApiKey },
                                contentPadding = PaddingValues(horizontal = AkSpace.sm, vertical = 0.dp),
                            ) {
                                Text(if (showApiKey) "隐藏" else "显示", color = Ak.TextDim, style = AkType.meta)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(AkSpace.md))
                Text("模型名称（可点选或自由输入）", color = Ak.TextDim, style = AkType.metaStrong, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(AkSpace.sm))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                    verticalArrangement = Arrangement.spacedBy(AkSpace.sm),
                ) {
                    currentPreset.models.forEach { presetModel ->
                        FilterChip(
                            selected = modelInput == presetModel,
                            onClick = { modelInput = presetModel },
                            label = { Text(presetModel, style = AkType.metaStrong) },
                        )
                    }
                }
                Spacer(Modifier.height(AkSpace.sm))
                OutlinedTextField(
                    value = modelInput,
                    onValueChange = { modelInput = it },
                    label = { Text("自定义模型 ID") },
                    placeholder = { Text(currentPreset.defaultModel) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(AkSpace.md))
                Text("接口协议", color = Ak.TextDim, style = AkType.metaStrong, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(AkSpace.sm))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                    verticalArrangement = Arrangement.spacedBy(AkSpace.sm),
                ) {
                    GeminiClient.ApiProtocol.entries.forEach { proto ->
                        FilterChip(
                            selected = selectedProtocol == proto,
                            onClick = { selectedProtocol = proto },
                            label = { Text(proto.label, style = AkType.metaStrong) },
                        )
                    }
                }

                Spacer(Modifier.height(AkSpace.sm))
                OutlinedTextField(
                    value = baseUrlInput,
                    onValueChange = { baseUrlInput = it },
                    label = { Text("接口地址（支持 HTTPS 官方或中转站）") },
                    placeholder = { Text(currentPreset.baseUrl) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(AkSpace.md))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(AkSpace.sm),
                ) {
                    Button(
                        onClick = {
                            onSaveConfig(
                                apiKeyInput,
                                modelInput,
                                baseUrlInput,
                                selectedProviderId,
                                selectedProtocol,
                            )
                            apiKeyInput = ""
                            dismissKeyboard()
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("保存配置")
                    }
                    OutlinedButton(
                        onClick = {
                            dismissKeyboard()
                            onTestConnection()
                        },
                        enabled = state.geminiConfigured && !state.geminiTesting,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (state.geminiTesting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(AkSpace.sm))
                            Text("测试中…")
                        } else {
                            Text("测试连通")
                        }
                    }
                }

                if (selectedProviderHasKey) {
                    Spacer(Modifier.height(AkSpace.xs))
                    TextButton(
                        onClick = {
                            apiKeyInput = ""
                            onClearKey(selectedProviderId)
                        },
                    ) {
                        Text("清除「${currentPreset.label}」本地 API Key", color = Ak.Expense, style = AkType.metaStrong)
                    }
                }

                state.geminiTestResult?.let { resultText ->
                    Spacer(Modifier.height(AkSpace.sm))
                    Text(
                        resultText,
                        color = if (resultText.startsWith("连接成功")) Ak.Income else Ak.Expense,
                        style = AkType.meta,
                    )
                }
            }
        }
    }

    if (embedded) {
        Column(Modifier.fillMaxWidth()) { content() }
    } else {
        AkPanel(tag = "AI ASSISTANT", accent = Ak.accent) { content() }
    }
}

@Composable
private fun RemoveLabel(name: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 38.dp)) {
        Text(name, color = Ak.Text, style = AkType.metaStrong)
        Icon(AppIcons.Close, "移除$name", Modifier.size(16.dp), tint = Ak.TextDim)
    }
}

@Composable
private fun ThemeTile(label: String, base: AkBase, accent: Color, selected: Boolean, choose: () -> Unit) {
    val (background, surface) = when (base) {
        AkBase.FROST -> Color(0xFFD7EBF2) to Color(0xF0FFFFFF)
        AkBase.WHITE -> Color.White to Color(0xFFF3F6F8)
        AkBase.MIST -> Color(0xFFE1E8EC) to Color.White
        AkBase.GEMINI -> Color(0xFF161E3D) to Color(0xFF1F2B52)
        AkBase.DARK -> Color(0xFF061317) to Color(0xFF0C1F26)
        AkBase.CLAUDE -> Color(0xFFF5EFE6) to Color(0xFFFCF9F4)
        AkBase.CHATGPT -> Color(0xFF141414) to Color(0xFF242424)
    }
    Column(Modifier.width(70.dp).selectable(selected, onClick = choose),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(48.dp).background(background, AkLayout.segment)
            .border(if (selected) 2.dp else 0.5.dp, if (selected) Ak.accentText else Ak.LineStrong, AkLayout.segment)
            .padding(AkSpace.sm)) {
            Row(Modifier.fillMaxSize().background(surface, RoundedCornerShape(AkRadius.chip)).padding(AkSpace.xs),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Box(Modifier.size(14.dp).background(accent, CircleShape))
                if (selected) Icon(AppIcons.Check, "已选择", Modifier.size(18.dp), tint = accent.readableOn(surface))
            }
        }
        Text(label, color = if (selected) Ak.Text else Ak.TextDim, style = AkType.meta)
    }
}
