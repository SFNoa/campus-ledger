package com.morchid.ecardledger.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

@Composable
fun ProfileScreen(
    state: UiState,
    actions: ProfileActions = ProfileActions(),
    /** 作为主标签页时没有"上一级"，就不显示返回 */
    showBack: Boolean = true,
) {
    var changingPassword by remember { mutableStateOf(false) }
    /** 正在查看的协议；null = 没打开 */
    var legalDoc by remember { mutableStateOf<LegalDoc?>(null) }
    var oldPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }

    // 头像：从相册选一张，复制进 App 私有目录后展示
    val avatarPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) actions.onPickAvatar(uri) }

    // 顶部轮换图（外观设置里）
    val heroPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) actions.onAddHeroImage(uri) }

    // 提交后收键盘
    val dismissKeyboard = rememberDismissKeyboard()

    val wechatOn = state.accountOf(AccountIds.WECHAT)?.enabled == true
    val alipayOn = state.accountOf(AccountIds.ALIPAY)?.enabled == true

    // 刻意**不套 Scaffold**：它默认注入系统栏 inset，会把风景图从屏幕最上沿顶下去。
    // 真机反馈「我的页全面屏没修好、别的页正常」就是这个原因（另外两页没套 Scaffold）。
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
            // 风景图作为**内容的第一项** —— 下滑时跟着滚上去，和资产页/流水页一致
            HeroBanner(refs = state.heroImages, height = 130.dp)

            Column(Modifier.padding(16.dp)) {
            // ---------------------------------------------- 头像 + 账号
            AkPanel(tag = "PROFILE", accent = Ak.accent) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AvatarView(ref = state.avatarRef, size = 64.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            state.localUsername.ifBlank { "本机账号" },
                            color = Ak.Text,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "纯本地离线账号 · LOCAL ONLY",
                            color = Ak.TextFaint,
                            fontSize = 10.sp,
                            letterSpacing = 0.8.sp,
                        )
                        Spacer(Modifier.height(8.dp))
                        TextButton(
                            onClick = { avatarPicker.launch(arrayOf("image/*")) },
                            contentPadding = PaddingValues(0.dp),
                        ) {
                            Text(
                                if (state.avatarRef.isBlank()) "+ 上传头像" else "更换头像",
                                color = Ak.accent,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))

            // ---------------------------------------------- 底色 + 主题色
            AkPanel(tag = "THEME", accent = Ak.accent) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(width = 3.dp, height = 14.dp)
                            .background(Ak.accent),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("外观", color = Ak.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(8.dp))
                    Text("APPEARANCE", color = Ak.TextFaint, fontSize = 10.sp, letterSpacing = 2.sp)
                }
                Spacer(Modifier.height(8.dp))

                // AI 品牌视觉套装一键换肤（Gemini / DeepSeek / ChatGPT / Claude / Qwen）
                Text("AI 品牌主题套装（一键换肤）", color = Ak.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val activeAccentName = state.themeAccent.ifBlank { AkAccent.AQUA.name }
                    val activeBaseName = state.themeBase.ifBlank { AkBase.FROST.name }
                    BrandThemePreset.entries.forEach { preset ->
                        val selected = activeAccentName == preset.accent.name && activeBaseName == preset.base.name
                        val interaction = remember { MutableInteractionSource() }
                        val cardShape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp)
                        Column(
                            Modifier
                                .width(114.dp)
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
                                ) { actions.onApplyBrandTheme(preset) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier
                                        .size(20.dp)
                                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
                                        .background(Brush.linearGradient(preset.style.gradientColors)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    BrandEmblem(
                                        style = preset.style,
                                        size = 12.dp,
                                        brush = SolidColor(Color.White),
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    preset.label,
                                    color = Ak.Text,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                preset.subtitle,
                                color = Ak.TextFaint,
                                fontSize = 9.sp,
                                maxLines = 1,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))

                // 底色（支持自由混搭）
                Text("底色", color = Ak.Text, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val currentBase = state.themeBase.ifBlank { AkBase.FROST.name }
                    AkBase.entries.forEach { option ->
                        val selected = option.name == currentBase
                        val interaction = remember { MutableInteractionSource() }
                        val baseStyle = when (option) {
                            AkBase.GEMINI -> AkVisualStyle.GEMINI
                            AkBase.CLAUDE -> AkVisualStyle.CLAUDE
                            AkBase.CHATGPT -> AkVisualStyle.CHATGPT
                            else -> null
                        }
                        val chipBg = if (selected && baseStyle != null) {
                            Brush.linearGradient(baseStyle.gradientColors)
                        } else {
                            SolidColor(akChipBackground(selected))
                        }
                        Box(
                            Modifier
                                .background(chipBg)
                                .clickable(
                                    interactionSource = interaction,
                                    indication = null,
                                ) { actions.onSetThemeBase(option.name) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (baseStyle != null) {
                                    BrandEmblem(
                                        style = baseStyle,
                                        size = 11.dp,
                                        brush = if (selected) {
                                            SolidColor(Color.White)
                                        } else {
                                            Brush.linearGradient(baseStyle.gradientColors)
                                        },
                                    )
                                    Spacer(Modifier.width(4.dp))
                                }
                                Text(
                                    option.label,
                                    color = if (selected && baseStyle != null) Color.White else akChipText(selected),
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))

                // 顶部轮换图：从资产页挪过来的 —— 那儿是"看"的地方，这儿才是"设置"的地方
                Text("顶部图片", color = Ak.Text, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    state.heroImages.forEach { ref ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            HeroThumb(ref = ref, size = 54.dp)
                            TextButton(onClick = { actions.onRemoveHeroImage(ref) }) {
                                Text("移除", color = Ak.TextDim, fontSize = 10.sp)
                            }
                        }
                    }
                    val addInteraction = remember { MutableInteractionSource() }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier
                                .size(54.dp)
                                .background(Ak.PanelHigh)
                                .border(1.dp, Ak.Line)
                                .clickable(
                                    interactionSource = addInteraction,
                                    indication = null,
                                ) { heroPicker.launch(arrayOf("image/*")) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("+", color = Ak.accent, fontSize = 22.sp)
                        }
                        TextButton(onClick = { heroPicker.launch(arrayOf("image/*")) }) {
                            Text("添加", color = Ak.TextDim, fontSize = 10.sp)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = actions.onResetHeroImages) {
                        Text("恢复默认两张", color = Ak.TextDim, fontSize = 11.sp)
                    }
                    TextButton(onClick = actions.onResetDefaultTheme) {
                        Text("恢复默认方舟风", color = Ak.TextDim, fontSize = 11.sp)
                    }
                }

                // 主题色（属于「外观」，必须紧跟底色和顶部图片，别被别的面板插进来）
                Spacer(Modifier.height(12.dp))
                Text("主题色", color = Ak.Text, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val current = state.themeAccent.ifBlank { AkAccent.AQUA.name }
                    AkAccent.entries.forEach { option ->
                        val selected = option.name == current
                        val interaction = remember { MutableInteractionSource() }
                        Column(
                            Modifier.clickable(
                                interactionSource = interaction,
                                indication = null,
                            ) { actions.onSetThemeAccent(option.name) },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            val accentBrandStyle = when (option) {
                                AkAccent.GEMINI -> AkVisualStyle.GEMINI
                                AkAccent.DEEPSEEK -> AkVisualStyle.DEEPSEEK
                                AkAccent.CHATGPT -> AkVisualStyle.CHATGPT
                                AkAccent.CLAUDE -> AkVisualStyle.CLAUDE
                                AkAccent.QWEN -> AkVisualStyle.QWEN
                                else -> null
                            }
                            Box(
                                Modifier
                                    .size(34.dp)
                                    .background(
                                        if (accentBrandStyle != null) {
                                            Brush.linearGradient(accentBrandStyle.gradientColors)
                                        } else {
                                            SolidColor(option.color)
                                        },
                                    )
                                    .then(if (selected) Modifier.border(2.dp, Ak.Text) else Modifier),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (accentBrandStyle != null) {
                                    BrandEmblem(
                                        style = accentBrandStyle,
                                        size = 16.dp,
                                        brush = SolidColor(Color.White),
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                option.label,
                                color = if (selected) Ak.Text else Ak.TextDim,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))

            // ---------------------------------------------- 省钱计划
            // 额度设过之后，改额度的地方在这儿（资产页只显示状态 + 会变短的绿条）。
            // ⚠️ 它必须**独立成一个面板**，不能塞进上面的「外观」里 ——
            // 之前就是塞进去了，结果主题色被挤到省钱计划下面（真机反馈抓到的）。
            BudgetEditor(
                state = state,
                onSetBudget = actions.onSetBudget,
                onSetBudgetMode = actions.onSetBudgetMode,
                onSetMonthlyBudget = actions.onSetMonthlyBudget,
                onSetBudgetPeriod = actions.onSetBudgetPeriod,
                hint = "可选每日计划或月度总预算，保存后资产页会实时显示剩余额度与日均可用。",
            )
            Spacer(Modifier.height(14.dp))

            // ---------------------------------------------- 分类与自定义标签管理
            CategoryAndTagManagerPanel(
                customCategories = state.customCategories,
                userTags = state.userTags,
                onAddCustomCategory = actions.onAddCustomCategory,
                onRemoveCustomCategory = actions.onRemoveCustomCategory,
                onAddUserTag = actions.onAddUserTag,
                onRemoveUserTag = actions.onRemoveUserTag,
            )
            Spacer(Modifier.height(14.dp))

            // ---------------------------------------------- 安全提示（如果有）
            (state.error ?: state.message)?.let { text ->
                Card(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (state.error != null) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        },
                    ),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(text, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(6.dp))
                        TextButton(onClick = actions.onDismissNotice) { Text("知道了") }
                    }
                }
            }

            // ------------------------------------------------ 账号安全
            // 用户名和「只在本机」在上面的头像区已经显示过一次了，这里不再重复，
            // 只留真正的安全操作（改密码）
            AkPanel(tag = "SECURITY", accent = Ak.accent) {
                Text(
                    "账号安全",
                    style = MaterialTheme.typography.titleSmall,
                    color = Ak.Text,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(8.dp))

                if (!changingPassword) {
                    OutlinedButton(onClick = { changingPassword = true }) { Text("修改密码") }
                } else {
                    Text("修改密码", style = MaterialTheme.typography.labelLarge, color = Ak.Text)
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
                    Spacer(Modifier.height(12.dp))
                    Row2(
                        left = {
                            Button(
                                onClick = {
                                    actions.onChangePassword(oldPassword, newPassword, confirmPassword)
                                    oldPassword = ""; newPassword = ""; confirmPassword = ""
                                    changingPassword = false
                                    dismissKeyboard()
                                },
                                enabled = !state.loading,
                            ) { Text("保存") }
                        },
                        right = {
                            TextButton(
                                onClick = {
                                    changingPassword = false
                                    oldPassword = ""; newPassword = ""; confirmPassword = ""
                                },
                            ) { Text("取消") }
                        },
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "修改密码需要验证当前密码。纯本地账号不支持找回密码，请妥善记住。",
                        style = MaterialTheme.typography.bodySmall,
                        color = Ak.TextDim,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // ------------------------------------------------ 绑定状态
            AkPanel(tag = "BINDINGS", accent = Ak.accent) {
                Text("绑定", style = MaterialTheme.typography.titleSmall, color = Ak.Text, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))

                BindingLine(
                    name = "校园卡",
                    status = if (state.loggedIn) "已绑定 " + state.username else "未绑定",
                    on = state.loggedIn,
                )
                BindingLine(
                    name = "微信",
                    status = if (wechatOn) "已开启通知记账" else "未开启",
                    on = wechatOn,
                )
                BindingLine(
                    name = "支付宝",
                    status = if (alipayOn) "已开启通知记账" else "未开启",
                    on = alipayOn,
                )
                BindingLine(
                    name = "无障碍增强",
                    status = when {
                        state.accessibilityConnected -> "运行中（支付页/红包）"
                        state.accessibilityEnabledInSystem -> "已勾选待重连"
                        else -> "未开启（可选）"
                    },
                    on = state.accessibilityConnected,
                )

                Spacer(Modifier.height(12.dp))
                Button(onClick = actions.onOpenBindings, modifier = Modifier.fillMaxWidth()) {
                    Text("打开绑定中心")
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = actions.onOpenNotificationSetup,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("自动记账权限与本机教程")
                }
                Spacer(Modifier.height(8.dp))
                // 账单导入：通知抓不到红包/转账，官方账单才是完整来源
                OutlinedButton(
                    onClick = actions.onOpenImport,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("导入官方账单（补全红包/转账）")
                }
            }

            Spacer(Modifier.height(14.dp))

            // ------------------------------------------------ 多模型 AI 助手（可选 BYOK）
            GeminiConfigPanel(
                state = state,
                onOpenAiEntry = actions.onOpenAiEntry,
                onSaveConfig = actions.onSaveAiProviderConfig,
                onClearKey = actions.onClearAiProviderKey,
                onTestConnection = actions.onTestGeminiConnection,
            )

            Spacer(Modifier.height(14.dp))

            // ------------------------------------------------ 数据导出与加密备份/恢复
            DataBackupPanel(
                busy = state.backupBusy,
                onExportCsv = actions.onExportCsv,
                onExportEncryptedBackup = actions.onExportEncryptedBackup,
                onRestoreEncryptedBackup = actions.onRestoreEncryptedBackup,
            )

            Spacer(Modifier.height(14.dp))

            // ------------------------------------------------ 锁定
            AkPanel(tag = "LOCK", accent = Ak.accent) {
                Text("锁定", style = MaterialTheme.typography.titleSmall, color = Ak.Text, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(
                    "锁定后再次打开需要输入密码，已绑定的账户与账目数据不会受影响。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Ak.TextDim,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = actions.onLock) { Text("立即锁定") }
            }

            // ---------------------------------------------- 协议与政策（离线可读）
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { legalDoc = LegalDoc.TERMS }) {
                    Text("用户协议", fontSize = 12.sp, color = Ak.TextDim)
                }
                TextButton(onClick = { legalDoc = LegalDoc.PRIVACY }) {
                    Text("隐私政策", fontSize = 12.sp, color = Ak.TextDim)
                }
            }
            legalDoc?.let { doc ->
                LegalDialog(doc = doc, onDismiss = { legalDoc = null })
            }

            Spacer(Modifier.height(24.dp))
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
            Text(
                if (on) "✅ $status" else status,
                style = MaterialTheme.typography.bodySmall,
                color = if (on) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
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
) {
    var addingTag by remember { mutableStateOf(false) }
    var tagInput by remember { mutableStateOf("") }
    var addingCat by remember { mutableStateOf(false) }
    var selectedParentCat by remember { mutableStateOf("") }
    var topCatInput by remember { mutableStateOf("") }
    var subCatInput by remember { mutableStateOf("") }
    val dismissKeyboard = rememberDismissKeyboard()

    AkPanel(tag = "TAGS & CATS") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(width = 3.dp, height = 14.dp)
                    .background(Ak.accent),
            )
            Spacer(Modifier.width(8.dp))
            Text("分类与自定义标签", color = Ak.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "内置已细化 12 大类、50+ 子类；可再补充自定义分类与 #标签，记账和筛选时随时可用。",
            color = Ak.TextDim,
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )

        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("自定义标签（点 × 移除）", color = Ak.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            TextButton(onClick = { addingTag = !addingTag }) {
                Text(if (addingTag) "收起" else "+ 新增标签", color = Ak.accent, fontSize = 12.sp)
            }
        }
        if (userTags.isEmpty()) {
            Text("暂无预设标签，点右上角「+ 新增标签」添加。", color = Ak.TextFaint, fontSize = 11.sp)
        } else {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                userTags.forEach { tag ->
                    val inter = remember { MutableInteractionSource() }
                    Box(
                        Modifier
                            .background(Ak.PanelHigh)
                            .clickable(interactionSource = inter, indication = null) {
                                onRemoveUserTag(tag)
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    ) {
                        Text("#$tag ×", color = Ak.Text, fontSize = 12.sp)
                    }
                }
            }
        }
        if (addingTag) {
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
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

        Spacer(Modifier.height(10.dp))
        AkLine()
        Spacer(Modifier.height(8.dp))

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("自定义分类（点 × 移除）", color = Ak.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            TextButton(onClick = { addingCat = !addingCat }) {
                Text(if (addingCat) "收起" else "+ 新增分类", color = Ak.accent, fontSize = 12.sp)
            }
        }
        if (customCategories.isEmpty()) {
            Text("尚未添加自定义分类，可扩充一级分类或给已有分类加子类。", color = Ak.TextFaint, fontSize = 11.sp)
        } else {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                customCategories.forEach { cat ->
                    val inter = remember { MutableInteractionSource() }
                    Box(
                        Modifier
                            .background(Ak.PanelHigh)
                            .clickable(interactionSource = inter, indication = null) {
                                onRemoveCustomCategory(cat)
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    ) {
                        Text("$cat ×", color = Ak.Text, fontSize = 12.sp)
                    }
                }
            }
        }
        if (addingCat) {
            Spacer(Modifier.height(6.dp))
            Text("归属到已有大类（可选，不选则新建一级大类）：", color = Ak.TextDim, fontSize = 11.sp)
            Spacer(Modifier.height(4.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val newSel = selectedParentCat.isEmpty()
                val newInter = remember { MutableInteractionSource() }
                Box(
                    Modifier
                        .background(akChipBackground(newSel))
                        .clickable(interactionSource = newInter, indication = null) {
                            selectedParentCat = ""
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text("新建大类", color = akChipText(newSel), fontSize = 11.sp)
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
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(parent, color = akChipText(sel), fontSize = 11.sp)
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
}

/**
 * 纯本地数据导出（UTF-8 BOM CSV）与 AES-256-GCM 口令加密全量备份/恢复面板。
 * 密码输入区默认折叠，点按钮后按需展开，保持页面清爽并兼容自动化渲染测试。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DataBackupPanel(
    busy: Boolean,
    onExportCsv: (android.net.Uri) -> Unit,
    onExportEncryptedBackup: (android.net.Uri, String) -> Unit,
    onRestoreEncryptedBackup: (android.net.Uri, String, BackupManager.RestoreMode) -> Unit,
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

    AkPanel(tag = "DATA & BACKUP") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(width = 3.dp, height = 14.dp)
                    .background(Ak.accent),
            )
            Spacer(Modifier.width(8.dp))
            Text("数据导出与离线备份", color = Ak.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "纯离线保存与换机迁移：支持标准 CSV 表格，以及 AES-256 口令加密全量备份（含账目、账户、标签、自定义分类与院校，不含登录密码与校园卡凭据）。",
            color = Ak.TextDim,
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )
        Spacer(Modifier.height(10.dp))

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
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
            Spacer(Modifier.height(8.dp))
            Text("正在处理数据，请稍候...", color = Ak.accent, fontSize = 12.sp)
        }

        localError?.let { err ->
            Spacer(Modifier.height(6.dp))
            Text(err, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
        }

        if (mode == "backup") {
            Spacer(Modifier.height(10.dp))
            Text(
                "请为这份备份文件设置一个加密密码（至少 ${BackupManager.MIN_PASSWORD_LENGTH} 位），换机恢复时需要输入同一密码：",
                color = Ak.TextDim,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = backupPwd,
                onValueChange = { backupPwd = it; localError = null },
                label = { Text("备份密码") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = backupPwdConfirm,
                onValueChange = { backupPwdConfirm = it; localError = null },
                label = { Text("再次确认备份密码") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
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

        if (mode == "restore") {
            Spacer(Modifier.height(10.dp))
            Text("选择恢复方式：", color = Ak.Text, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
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
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            label,
                            color = akChipText(sel),
                            fontSize = 11.sp,
                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                }
            }
            if (restoreMode == BackupManager.RestoreMode.REPLACE) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "注意：覆盖恢复会清空本机当前所有账目与账户，再用备份文件完整替换（不会改你的本机登录密码）。",
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 11.sp,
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
) {
    var expanded by remember { mutableStateOf(false) }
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

    AkPanel(tag = "AI ASSISTANT", accent = Ak.accent) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GeminiSparkle(size = 15.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    "AI 记账助手（支持多模型）",
                    color = Ak.Text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(
                if (state.geminiConfigured) "已启用" else "纯离线",
                color = if (state.geminiConfigured) Ak.Income else Ak.TextFaint,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            if (state.geminiConfigured) {
                "当前：$savedPresetLabel · ${state.geminiModel}（${state.geminiKeyMasked.ifBlank { "已加密保存" }}）"
            } else {
                "可选功能：可接入 Gemini / DeepSeek / 通义千问 / Kimi / 智谱 / OpenAI 等任意兼容 API Key。"
            },
            color = Ak.TextDim,
            fontSize = 12.sp,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "隐私边界：仅手动点击时联网；API Key 走系统 Keystore AES-GCM 加密，绝不写入备份或日志；Gemini 协议强制 store=false。",
            color = Ak.TextFaint,
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )
        Spacer(Modifier.height(10.dp))

        Button(
            onClick = onOpenAiEntry,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("打开 AI 助手（智能记账 / 时段账单分析）")
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = { expanded = !expanded },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (expanded) "收起 AI 模型配置" else "配置大模型 API")
        }

        if (expanded) {
            Spacer(Modifier.height(12.dp))
            AkLine()
            Spacer(Modifier.height(10.dp))

            Text("选择服务商（各厂商密钥独立加密保存）", color = Ak.TextDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            val selectedProviderHasKey = selectedProviderId in state.configuredAiProviders ||
                (state.geminiConfigured && selectedProviderId == state.geminiProviderId)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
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
                                fontSize = 12.sp,
                            )
                        },
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(currentPreset.hint, color = Ak.TextFaint, fontSize = 11.sp)

            Spacer(Modifier.height(10.dp))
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
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        ) {
                            Text("粘贴", color = Ak.accent, fontSize = 12.sp)
                        }
                        TextButton(
                            onClick = { showApiKey = !showApiKey },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        ) {
                            Text(if (showApiKey) "隐藏" else "显示", color = Ak.TextDim, fontSize = 11.sp)
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(10.dp))
            Text("模型名称（可点选或自由输入）", color = Ak.TextDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                currentPreset.models.forEach { presetModel ->
                    FilterChip(
                        selected = modelInput == presetModel,
                        onClick = { modelInput = presetModel },
                        label = { Text(presetModel, fontSize = 11.sp) },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = modelInput,
                onValueChange = { modelInput = it },
                label = { Text("自定义模型 ID") },
                placeholder = { Text(currentPreset.defaultModel) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(10.dp))
            Text("接口协议", color = Ak.TextDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                GeminiClient.ApiProtocol.entries.forEach { proto ->
                    FilterChip(
                        selected = selectedProtocol == proto,
                        onClick = { selectedProtocol = proto },
                        label = { Text(proto.label, fontSize = 11.sp) },
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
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

            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                        Spacer(Modifier.width(6.dp))
                        Text("测试中…")
                    } else {
                        Text("测试连通")
                    }
                }
            }

            if (selectedProviderHasKey) {
                Spacer(Modifier.height(4.dp))
                TextButton(
                    onClick = {
                        apiKeyInput = ""
                        onClearKey(selectedProviderId)
                    },
                ) {
                    Text("清除「${currentPreset.label}」本地 API Key", color = Ak.Expense, fontSize = 12.sp)
                }
            }

            state.geminiTestResult?.let { resultText ->
                Spacer(Modifier.height(6.dp))
                Text(
                    resultText,
                    color = if (resultText.startsWith("连接成功")) Ak.Income else Ak.Expense,
                    fontSize = 12.sp,
                )
            }
        }
    }
}
