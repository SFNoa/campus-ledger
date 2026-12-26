package com.morchid.ecardledger.ui

import android.net.Uri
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.morchid.ecardledger.data.AmountExpression
import com.morchid.ecardledger.data.AutoCategory
import com.morchid.ecardledger.data.GeminiAssistant
import com.morchid.ecardledger.data.GeminiClient
import com.morchid.ecardledger.data.ImageStore
import com.morchid.ecardledger.data.LedgerRepository
import com.morchid.ecardledger.data.school.SchoolTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class AiAssistantTab(val label: String, val latin: String) {
    QUICK_ENTRY("智能记账", "SMART ENTRY"),
    RANGE_ANALYSIS("时段账单分析", "RANGE INSIGHT"),
}

private enum class DateRangePreset(val label: String) {
    LAST_7("近 7 天"),
    LAST_30("近 30 天"),
    THIS_MONTH("本月"),
    LAST_MONTH("上月"),
    LAST_90("近 90 天"),
    THIS_YEAR("今年"),
}

/**
 * AI 助手页（双模式）：
 *  1. **智能记账**：一句话多笔自然语言解析 + 小票/支付截图多模态识别，支持入账前就地微调金额/商户/分类/账户后一键入账；
 *  2. **时段账单分析**：任选快捷或自定义起止日期 + 可选账户筛选，对已有账单做脱敏统计 + AI 消费诊断与一键复制报告。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiEntryScreen(
    state: UiState,
    onBack: () -> Unit,
    onParse: (text: String, imageUri: Uri?) -> Unit,
    onSaveEntries: (List<GeminiAssistant.AiParsedEntry>) -> Unit,
    onClearResults: () -> Unit = {},
    onAnalyzeRange: (startDate: String, endDate: String, customQuestion: String, accountId: String?) -> Unit =
        { _, _, _, _ -> },
    onCopiedReport: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    initialTab: AiAssistantTab = AiAssistantTab.QUICK_ENTRY,
    initialImageUri: String? = null,
) {
    val parsedInitialUri = remember(initialImageUri) {
        initialImageUri?.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }
    }
    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }
    var promptText by remember { mutableStateOf("") }
    var pickedImageUri by remember(initialImageUri) { mutableStateOf(parsedInitialUri) }
    var imageFromSystemShare by remember(initialImageUri) { mutableStateOf(parsedInitialUri != null) }
    var autoParseTriggeredForUri by remember { mutableStateOf<String?>(null) }
    var editableEntries by remember(state.aiParsedEntries) { mutableStateOf(state.aiParsedEntries) }
    var selectedIds by remember(state.aiParsedEntries) {
        mutableStateOf(state.aiParsedEntries.map { it.id }.toSet())
    }
    var editingEntryId by remember(state.aiParsedEntries) { mutableStateOf<String?>(null) }
    val dismissKeyboard = rememberDismissKeyboard()
    val clipboard = LocalClipboardManager.current

    val enabledAccounts = remember(state.accounts) { state.accounts.filter { it.enabled } }
    val topCategories = remember(state.customCategories) {
        AutoCategory.mergedTree(state.customCategories).keys.toList()
    }

    val zoneId = remember(state.schoolTimeZoneId) {
        runCatching { java.time.ZoneId.of(state.schoolTimeZoneId) }
            .getOrDefault(SchoolTime.zoneOf(state.schoolTimeZoneId).toZoneId())
    }
    val dateFmt = remember { DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.CHINA) }
    val todayDate = remember(zoneId) { LocalDate.now(zoneId) }

    var startDateText by remember { mutableStateOf(todayDate.minusDays(29).format(dateFmt)) }
    var endDateText by remember { mutableStateOf(todayDate.format(dateFmt)) }
    var activePreset by remember { mutableStateOf<DateRangePreset?>(DateRangePreset.LAST_30) }
    var selectedRangeAccountId by remember { mutableStateOf<String?>(null) }
    var customQuestion by remember { mutableStateOf("") }

    fun applyPreset(preset: DateRangePreset) {
        activePreset = preset
        val (s, e) = when (preset) {
            DateRangePreset.LAST_7 -> todayDate.minusDays(6) to todayDate
            DateRangePreset.LAST_30 -> todayDate.minusDays(29) to todayDate
            DateRangePreset.THIS_MONTH -> todayDate.withDayOfMonth(1) to todayDate
            DateRangePreset.LAST_MONTH -> {
                val prev = todayDate.minusMonths(1)
                prev.withDayOfMonth(1) to prev.withDayOfMonth(prev.lengthOfMonth())
            }
            DateRangePreset.LAST_90 -> todayDate.minusDays(89) to todayDate
            DateRangePreset.THIS_YEAR -> todayDate.withDayOfYear(1) to todayDate
        }
        startDateText = s.format(dateFmt)
        endDateText = e.format(dateFmt)
    }

    fun updateCandidate(id: String, transform: (GeminiAssistant.AiParsedEntry) -> GeminiAssistant.AiParsedEntry) {
        editableEntries = editableEntries.map { if (it.id == id) transform(it) else it }
    }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            pickedImageUri = uri
            imageFromSystemShare = false
        }
    }

    // 系统分享进入且已配置大模型 Key 时自动触发一次识图解析（同时兼容冷启动异步加载 Key 完成的时机）
    LaunchedEffect(initialImageUri, state.geminiConfigured) {
        val raw = initialImageUri?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        val uri = parsedInitialUri ?: return@LaunchedEffect
        if (state.geminiConfigured &&
            autoParseTriggeredForUri != raw &&
            !state.aiParsing &&
            pickedImageUri == uri
        ) {
            autoParseTriggeredForUri = raw
            onParse(promptText, uri)
        }
    }

    val context = LocalContext.current
    val previewBitmap by produceState<ImageBitmap?>(initialValue = null, pickedImageUri) {
        val uri = pickedImageUri
        value = if (uri == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    val b64 = ImageStore.encodeUriToJpegBase64(context, uri, maxEdge = 480, quality = 75)
                        ?: return@runCatching null
                    val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }.getOrNull()
            }
        }
    }

    val examples = remember {
        listOf(
            "午饭在二食堂吃麻辣烫18.5，回寝室买奶茶12用微信",
            "昨天晚上打车去高铁站34.6，支付宝付款",
            "收到兼职稿费300元入微信，顺便买了本算法书48",
        )
    }
    val questionExamples = remember {
        listOf(
            "这段时间哪些非必要消费最容易省下来？",
            "餐饮和饮品占比是否偏高？给个下月预算建议",
            "总结一下高频商户和消费习惯变化",
        )
    }

    val rangePreviewEntries = remember(
        state.entries,
        startDateText,
        endDateText,
        selectedRangeAccountId,
        state.schoolTimeZoneId,
    ) {
        GeminiAssistant.filterEntriesByDateRange(
            entries = state.entries,
            startDate = startDateText,
            endDate = endDateText,
            timeZoneId = state.schoolTimeZoneId,
        )?.filter {
            !it.isTransfer &&
                it.kind != LedgerRepository.KIND_NEEDS_REVIEW &&
                it.amountCents > 0L &&
                (selectedRangeAccountId == null || it.accountId == selectedRangeAccountId)
        }
    }

    AkBackground(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
        ) {
            AkTopBar(
                title = "AI 智能记账",
                latin = "AI ASSISTANT",
                onBack = {
                    onClearResults()
                    onBack()
                },
            )

            // 双模式切换条：智能记账 | 时段账单分析
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Ak.Scrim)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AiAssistantTab.entries.forEach { tab ->
                    val selected = activeTab == tab
                    val interaction = remember { MutableInteractionSource() }
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(if (Ak.isBrandStyle) RoundedCornerShape(10.dp) else RoundedCornerShape(2.dp))
                            .background(akChipBackground(selected))
                            .clickable(interactionSource = interaction, indication = null) {
                                activeTab = tab
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            tab.label,
                            color = akChipText(selected),
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                }
            }

            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 未配置 API Key 引导
                if (!state.geminiConfigured) {
                    AkPanel(tag = "SETUP REQUIRED", accent = Ak.Warning) {
                        Text(
                            "尚未配置大模型 API Key",
                            color = Ak.Text,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "本应用默认纯离线运行。可在「我的 → AI 记账助手」配置 Gemini、DeepSeek、通义千问、Kimi、智谱或任意 OpenAI 兼容 API Key（按服务商独立 Keystore 加密存储）。",
                            color = Ak.TextDim,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(onClick = onOpenSettings) {
                            Text("前往配置大模型 API")
                        }
                    }
                }

                if (activeTab == AiAssistantTab.QUICK_ENTRY) {
                    // ------------------------------------------------ 模式 1：一句话 / 识小票智能记账
                    AkPanel(tag = state.geminiModel.uppercase(), accent = Ak.accent) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "输入消费描述或上传小票截图",
                                color = Ak.Text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                if (state.geminiProtocol == GeminiClient.ApiProtocol.GEMINI_INTERACTIONS) {
                                    "store=false"
                                } else {
                                    "OpenAI 兼容"
                                },
                                color = Ak.TextFaint,
                                fontSize = 10.sp,
                                letterSpacing = 0.8.sp,
                            )
                        }
                        Spacer(Modifier.height(8.dp))

                        OutlinedTextField(
                            value = promptText,
                            onValueChange = { promptText = it },
                            label = { Text("一句话记多笔（可留空仅识图）") },
                            placeholder = { Text("例：中午食堂吃面16元，下午瑞幸9.9用支付宝") },
                            minLines = 3,
                            maxLines = 5,
                            enabled = !state.aiParsing,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Spacer(Modifier.height(8.dp))
                        Text("示例模板（点击填入）", color = Ak.TextFaint, fontSize = 11.sp)
                        Spacer(Modifier.height(4.dp))
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            examples.forEach { sample ->
                                Box(
                                    Modifier
                                        .background(Ak.PanelHigh)
                                        .border(1.dp, Ak.Line)
                                        .clickable(enabled = !state.aiParsing) { promptText = sample }
                                        .padding(horizontal = 8.dp, vertical = 5.dp),
                                ) {
                                    Text(
                                        sample.take(18) + if (sample.length > 18) "…" else "",
                                        color = Ak.TextDim,
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        AkLine()
                        Spacer(Modifier.height(10.dp))

                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedButton(
                                onClick = { imagePicker.launch(arrayOf("image/*")) },
                                enabled = !state.aiParsing,
                            ) {
                                Text(if (pickedImageUri == null) "选择小票 / 账单截图" else "更换图片")
                            }
                            if (pickedImageUri != null) {
                                TextButton(
                                    onClick = {
                                        pickedImageUri = null
                                        imageFromSystemShare = false
                                    },
                                    enabled = !state.aiParsing,
                                ) {
                                    Text("移除图片", color = Ak.Expense)
                                }
                            }
                        }

                        if (pickedImageUri != null) {
                            Spacer(Modifier.height(8.dp))
                            if (imageFromSystemShare) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    AkTag("已从系统分享载入截图", color = Ak.accent)
                                }
                                Spacer(Modifier.height(6.dp))
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                val bmp = previewBitmap
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp,
                                        contentDescription = "已选小票预览",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(64.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .border(1.dp, Ak.LineStrong, RoundedCornerShape(4.dp)),
                                    )
                                }
                                Text(
                                    if (imageFromSystemShare && !state.geminiConfigured) {
                                        "截图已就绪，请先配置大模型 API Key 后开始识图记账"
                                    } else {
                                        "已附带 1 张图片（发送前仅在内存中压缩，不落盘留存）"
                                    },
                                    color = Ak.TextDim,
                                    fontSize = 11.sp,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (imageFromSystemShare && !state.geminiConfigured) {
                                Spacer(Modifier.height(6.dp))
                                OutlinedButton(onClick = onOpenSettings) {
                                    Text("去配置 AI 识图 Key")
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = {
                                dismissKeyboard()
                                onParse(promptText, pickedImageUri)
                            },
                            enabled = state.geminiConfigured && !state.aiParsing &&
                                (promptText.isNotBlank() || pickedImageUri != null),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (state.aiParsing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = Ak.onAccent,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("正在由 AI 解析…")
                            } else {
                                Text("开始 AI 解析")
                            }
                        }

                        state.aiParseError?.let { err ->
                            Spacer(Modifier.height(8.dp))
                            Text(err, color = Ak.Expense, fontSize = 12.sp)
                        }
                    }

                    // 解析结果预览、就地微调与勾选入账
                    if (editableEntries.isNotEmpty()) {
                        val chosen = editableEntries.filter { it.id in selectedIds }
                        AkPanel(tag = "PREVIEW · ${editableEntries.size} ITEMS", accent = Ak.Income) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "核对识别结果（已选 ${chosen.size}/${editableEntries.size} 笔）",
                                    color = Ak.Text,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                TextButton(
                                    onClick = {
                                        selectedIds = if (chosen.size == editableEntries.size) {
                                            emptySet()
                                        } else {
                                            editableEntries.map { it.id }.toSet()
                                        }
                                    },
                                ) {
                                    Text(
                                        if (chosen.size == editableEntries.size) "取消全选" else "全选",
                                        fontSize = 12.sp,
                                    )
                                }
                            }

                            Spacer(Modifier.height(6.dp))
                            editableEntries.forEachIndexed { idx, item ->
                                if (idx > 0) {
                                    Spacer(Modifier.height(6.dp))
                                    AkLine()
                                    Spacer(Modifier.height(6.dp))
                                }
                                val checked = item.id in selectedIds
                                val isEditing = editingEntryId == item.id
                                Column(Modifier.fillMaxWidth()) {
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                selectedIds = if (checked) selectedIds - item.id else selectedIds + item.id
                                            }
                                            .padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(
                                            checked = checked,
                                            onCheckedChange = { isChecked ->
                                                selectedIds = if (isChecked) selectedIds + item.id else selectedIds - item.id
                                            },
                                        )
                                        Column(Modifier.weight(1f)) {
                                            Row(
                                                Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    item.merchant,
                                                    color = Ak.Text,
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                Text(
                                                    (if (item.isIncome) "+¥" else "-¥") + item.amountYuanText,
                                                    color = if (item.isIncome) Ak.Income else Ak.Expense,
                                                    fontSize = 15.sp,
                                                    fontWeight = FontWeight.Bold,
                                                )
                                            }
                                            Spacer(Modifier.height(2.dp))
                                            val metaParts = buildList {
                                                add(item.category)
                                                if (item.accountLabel.isNotBlank()) add(item.accountLabel)
                                                add(item.timeText)
                                            }
                                            Row(
                                                Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    metaParts.joinToString(" · "),
                                                    color = Ak.TextDim,
                                                    fontSize = 11.sp,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                TextButton(
                                                    onClick = {
                                                        editingEntryId = if (isEditing) null else item.id
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                                ) {
                                                    Text(
                                                        if (isEditing) "收起" else "微调",
                                                        color = Ak.accent,
                                                        fontSize = 11.sp,
                                                    )
                                                }
                                            }
                                            if (item.note.isNotBlank() || item.tags.isNotEmpty()) {
                                                val extra = buildList {
                                                    if (item.note.isNotBlank()) add(item.note)
                                                    item.tags.forEach { add("#$it") }
                                                }.joinToString("  ")
                                                Text(extra, color = Ak.TextFaint, fontSize = 11.sp)
                                            }
                                        }
                                    }

                                    // 入账前就地微调面板（修改收支方向 / 商户 / 金额 / 账户 / 分类）
                                    if (isEditing) {
                                        var amountDraft by remember(item.id) { mutableStateOf(item.amountYuanText) }
                                        Column(
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(start = 12.dp, end = 4.dp, bottom = 6.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(Ak.PanelHigh)
                                                .border(1.dp, Ak.Line, RoundedCornerShape(10.dp))
                                                .padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                FilterChip(
                                                    selected = !item.isIncome,
                                                    onClick = { updateCandidate(item.id) { it.copy(isIncome = false) } },
                                                    label = { Text("支出", fontSize = 11.sp) },
                                                )
                                                FilterChip(
                                                    selected = item.isIncome,
                                                    onClick = { updateCandidate(item.id) { it.copy(isIncome = true) } },
                                                    label = { Text("收入", fontSize = 11.sp) },
                                                )
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                OutlinedTextField(
                                                    value = item.merchant,
                                                    onValueChange = { v ->
                                                        updateCandidate(item.id) { it.copy(merchant = v.take(40)) }
                                                    },
                                                    label = { Text("商户") },
                                                    singleLine = true,
                                                    modifier = Modifier.weight(1.3f),
                                                )
                                                OutlinedTextField(
                                                    value = amountDraft,
                                                    onValueChange = { v ->
                                                        amountDraft = v
                                                        val cents = AmountExpression.evalToCents(v, allowZero = false)
                                                        if (cents != null && cents > 0L) {
                                                            updateCandidate(item.id) { it.copy(amountCents = cents) }
                                                        }
                                                    },
                                                    label = { Text("金额(元)") },
                                                    singleLine = true,
                                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                            if (enabledAccounts.isNotEmpty()) {
                                                Text("账户", color = Ak.TextDim, fontSize = 11.sp)
                                                FlowRow(
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    enabledAccounts.forEach { acc ->
                                                        FilterChip(
                                                            selected = item.accountId == acc.id,
                                                            onClick = {
                                                                updateCandidate(item.id) {
                                                                    it.copy(accountId = acc.id, accountLabel = acc.name)
                                                                }
                                                            },
                                                            label = { Text(acc.name, fontSize = 11.sp) },
                                                        )
                                                    }
                                                }
                                            }
                                            Text("一级分类", color = Ak.TextDim, fontSize = 11.sp)
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                topCategories.forEach { cat ->
                                                    val top = AutoCategory.topLevel(item.category)
                                                    FilterChip(
                                                        selected = top == cat,
                                                        onClick = {
                                                            updateCandidate(item.id) { it.copy(category = cat) }
                                                        },
                                                        label = { Text(cat, fontSize = 11.sp) },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            Spacer(Modifier.height(12.dp))
                            Button(
                                onClick = {
                                    onSaveEntries(chosen)
                                    promptText = ""
                                    pickedImageUri = null
                                    imageFromSystemShare = false
                                    onBack()
                                },
                                enabled = chosen.isNotEmpty(),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("保存选中的 ${chosen.size} 笔账目")
                            }
                        }
                    }
                } else {
                    // ------------------------------------------------ 模式 2：自定义时间段已有账单 AI 分析
                    AkPanel(tag = "RANGE ANALYSIS", accent = Ak.accent) {
                        Text(
                            "选择要分析的账单时间段",
                            color = Ak.Text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "仅发送该时段内脱敏后的分类/商户汇总统计（自动排除内部转账与待确认，绝不上传原始通知与密码）。",
                            color = Ak.TextDim,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                        )
                        Spacer(Modifier.height(10.dp))

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            DateRangePreset.entries.forEach { preset ->
                                FilterChip(
                                    selected = activePreset == preset,
                                    onClick = { applyPreset(preset) },
                                    label = { Text(preset.label, fontSize = 12.sp) },
                                )
                            }
                        }

                        if (enabledAccounts.size >= 2) {
                            Spacer(Modifier.height(8.dp))
                            Text("账户范围", color = Ak.TextDim, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(4.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                FilterChip(
                                    selected = selectedRangeAccountId == null,
                                    onClick = { selectedRangeAccountId = null },
                                    label = { Text("全部账户", fontSize = 11.sp) },
                                )
                                enabledAccounts.forEach { acc ->
                                    FilterChip(
                                        selected = selectedRangeAccountId == acc.id,
                                        onClick = { selectedRangeAccountId = acc.id },
                                        label = { Text(acc.name, fontSize = 11.sp) },
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = startDateText,
                                onValueChange = {
                                    startDateText = it
                                    activePreset = null
                                },
                                label = { Text("开始日期") },
                                placeholder = { Text("yyyy-MM-dd") },
                                singleLine = true,
                                enabled = !state.aiRangeLoading,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = endDateText,
                                onValueChange = {
                                    endDateText = it
                                    activePreset = null
                                },
                                label = { Text("结束日期") },
                                placeholder = { Text("yyyy-MM-dd") },
                                singleLine = true,
                                enabled = !state.aiRangeLoading,
                                modifier = Modifier.weight(1f),
                            )
                        }

                        Spacer(Modifier.height(10.dp))
                        // 实时区间汇总预览条
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(Ak.PanelHigh)
                                .border(1.dp, Ak.Line, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            if (rangePreviewEntries == null) {
                                Text(
                                    "请输入合法的起止日期（格式 yyyy-MM-dd，且开始不晚于结束）",
                                    color = Ak.Expense,
                                    fontSize = 11.sp,
                                )
                            } else {
                                val exp = rangePreviewEntries.filter { !it.isIncome }.sumOf { it.amountCents }
                                val inc = rangePreviewEntries.filter { it.isIncome }.sumOf { it.amountCents }
                                Text(
                                    "区间命中 ${rangePreviewEntries.size} 笔有效收支 · 支出 ¥${String.format(Locale.CHINA, "%.2f", exp / 100.0)} · 收入 ¥${String.format(Locale.CHINA, "%.2f", inc / 100.0)}",
                                    color = Ak.Text,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = customQuestion,
                            onValueChange = { customQuestion = it },
                            label = { Text("补充想问的问题（可选）") },
                            placeholder = { Text("留空则做全面消费诊断与省钱建议") },
                            minLines = 2,
                            maxLines = 3,
                            enabled = !state.aiRangeLoading,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            questionExamples.forEach { q ->
                                Box(
                                    Modifier
                                        .background(Ak.PanelHigh)
                                        .border(1.dp, Ak.Line)
                                        .clickable(enabled = !state.aiRangeLoading) { customQuestion = q }
                                        .padding(horizontal = 8.dp, vertical = 5.dp),
                                ) {
                                    Text(
                                        q.take(16) + if (q.length > 16) "…" else "",
                                        color = Ak.TextDim,
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = {
                                dismissKeyboard()
                                onAnalyzeRange(
                                    startDateText.trim(),
                                    endDateText.trim(),
                                    customQuestion.trim(),
                                    selectedRangeAccountId,
                                )
                            },
                            enabled = state.geminiConfigured && !state.aiRangeLoading &&
                                !rangePreviewEntries.isNullOrEmpty(),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (state.aiRangeLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = Ak.onAccent,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("正在分析该时段账单…")
                            } else {
                                Text("开始 AI 账单分析")
                            }
                        }

                        state.aiRangeError?.let { err ->
                            Spacer(Modifier.height(8.dp))
                            Text(err, color = Ak.Expense, fontSize = 12.sp)
                        }
                    }

                    state.aiRangeInsight?.let { insight ->
                        AkPanel(tag = state.aiRangeLabel.ifBlank { "INSIGHT" }, accent = Ak.Income) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    BrandEmblem(
                                        style = if (Ak.isBrandStyle) Ak.visualStyle else AkVisualStyle.GEMINI,
                                        size = 15.dp,
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        insight.headline,
                                        color = Ak.Text,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        clipboard.setText(
                                            AnnotatedString(formatInsightForCopy(state.aiRangeLabel, insight)),
                                        )
                                        onCopiedReport()
                                    },
                                ) {
                                    Text("复制报告", color = Ak.accent, fontSize = 11.sp)
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                insight.summary,
                                color = Ak.TextDim,
                                fontSize = 12.sp,
                                lineHeight = 19.sp,
                            )
                            if (insight.highlights.isNotEmpty()) {
                                Spacer(Modifier.height(10.dp))
                                Text("消费特点", color = Ak.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(4.dp))
                                insight.highlights.forEach { item ->
                                    Text("· $item", color = Ak.Text, fontSize = 12.sp, lineHeight = 18.sp)
                                }
                            }
                            if (insight.warnings.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                Text("留意提醒", color = Ak.Warning, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(4.dp))
                                insight.warnings.forEach { item ->
                                    Text("· $item", color = Ak.Text, fontSize = 12.sp, lineHeight = 18.sp)
                                }
                            }
                            if (insight.suggestions.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                Text("实用建议", color = Ak.Income, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(4.dp))
                                insight.suggestions.forEach { item ->
                                    Text("· $item", color = Ak.Text, fontSize = 12.sp, lineHeight = 18.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
