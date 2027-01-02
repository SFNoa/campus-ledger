package com.morchid.ecardledger.ui

import androidx.compose.material3.Typography
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.morchid.ecardledger.R

/**
 * 严格 4dp 网格的 6 档全局留白标尺：
 * 组内紧密（xs/sm/md = 4/8/12dp）与跨功能段距（xl/xxl = 24/32dp）形成明确节奏，
 * 优先靠留白与对齐分层，而非堆砌卡片或通栏横线。
 */
internal object AkSpace {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
}

/**
 * Phase 2 离线 DIN 系数字与金额专属字体子集（`AkNumSans`，5 档静态字重合计 ~58.6 KB，
 * 派生自开源 DINish v4.007，已按 SIL OFL 1.1 去除保留字体名并随包附带 `assets/licenses/AkNumSans-OFL.txt`）。
 * 直腰修长比例（`tnum` 槽宽 `0.512em`，全 5 档字重等宽差为 `0`），与 MiSans / 思源黑体 / 苹方协调搭配；
 * 作用域严格限定于金额、百分比、图表刻度与算式结果，严禁挂到中文正文、商户名或中文标题。
 */
internal val AkNumFont: FontFamily = FontFamily(
    Font(R.font.ak_num_sans_regular, FontWeight.Normal),
    Font(R.font.ak_num_sans_medium, FontWeight.Medium),
    Font(R.font.ak_num_sans_semibold, FontWeight.SemiBold),
    Font(R.font.ak_num_sans_bold, FontWeight.Bold),
    Font(R.font.ak_num_sans_black, FontWeight.Black),
)

/** 等宽衬线对齐数字（Tabular + Lining Numerals） */
internal const val AkNumFeature: String = "tnum, lnum"

/** 兼容旧引用：中数混排仅开启等宽数字 */
internal const val AkTnumFeature: String = "tnum"

@Suppress("DEPRECATION")
internal val AkPlatformTextStyle: PlatformTextStyle = PlatformTextStyle(includeFontPadding = false)

internal val AkLineHeightStyle: LineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None,
)

/**
 * 应用 8 档冻结语义字阶（圆桌共识规范 §2）。
 * 全站彻底清零 9sp/10sp，中文严禁负字距，所有档位均带显式 lineHeight 与 includeFontPadding=false。
 */
internal object AkType {
    /** 总资产 Hero 与记一笔输入主金额 */
    val displayAmount = TextStyle(
        fontFamily = AkNumFont,
        fontWeight = FontWeight.Bold,
        fontSize = 34.sp,
        lineHeight = 42.sp,
        letterSpacing = (-0.5).sp,
        fontFeatureSettings = AkNumFeature,
        platformStyle = AkPlatformTextStyle,
        lineHeightStyle = AkLineHeightStyle,
    )

    /** 极长金额经 TextMeasurer 实测超宽时的唯一降档（禁止用字符数硬阈值） */
    val displayAmountCompact = TextStyle(
        fontFamily = AkNumFont,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.4).sp,
        fontFeatureSettings = AkNumFeature,
        platformStyle = AkPlatformTextStyle,
        lineHeightStyle = AkLineHeightStyle,
    )

    /** 今日三栏、统计当期三栏与收据详情抽屉金额 */
    val summaryAmount = TextStyle(
        fontFamily = AkNumFont,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.3).sp,
        fontFeatureSettings = AkNumFeature,
        platformStyle = AkPlatformTextStyle,
        lineHeightStyle = AkLineHeightStyle,
    )

    /** 全站段落大标题（资产/统计/我的用户名） */
    val sectionTitle = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 17.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.sp,
        platformStyle = AkPlatformTextStyle,
        lineHeightStyle = AkLineHeightStyle,
    )

    /** 二级页顶栏标题、详情抽屉标题 */
    val titleBar = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.sp,
        platformStyle = AkPlatformTextStyle,
        lineHeightStyle = AkLineHeightStyle,
    )

    /** 全站列表行金额（今日流水、流水页明细、账户余额） */
    val rowAmount = TextStyle(
        fontFamily = AkNumFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.sp,
        fontFeatureSettings = AkNumFeature,
        platformStyle = AkPlatformTextStyle,
        lineHeightStyle = AkLineHeightStyle,
    )

    /** 主行标题：商户名、账户名、设置主行、预算标题 */
    val bodyStrong = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.sp,
        platformStyle = AkPlatformTextStyle,
        lineHeightStyle = AkLineHeightStyle,
    )

    /** 正文与多行说明（AI 洞察正文、空状态提示、说明段落） */
    val body = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.sp,
        letterSpacing = 0.sp,
        platformStyle = AkPlatformTextStyle,
        lineHeightStyle = AkLineHeightStyle,
    )

    /** 常规按钮、主控件、总资产标签、日期步进器 */
    val control = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 21.sp,
        letterSpacing = 0.sp,
        fontFeatureSettings = AkTnumFeature,
        platformStyle = AkPlatformTextStyle,
        lineHeightStyle = AkLineHeightStyle,
    )

    /** 辅助元信息底线：时间·分类、三栏标签、说明副文、设置右值、底栏 Tab */
    val meta = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.sp,
        fontFeatureSettings = AkTnumFeature,
        platformStyle = AkPlatformTextStyle,
        lineHeightStyle = AkLineHeightStyle,
    )

    /** 强调型元信息：日期组头、状态胶囊、简短筛选芯片、设置分组标签 */
    val metaStrong = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.sp,
        fontFeatureSettings = AkTnumFeature,
        platformStyle = AkPlatformTextStyle,
        lineHeightStyle = AkLineHeightStyle,
    )

    /** 仅限 Canvas 坐标轴刻度使用，禁止用于普通 Compose Text */
    val micro = TextStyle(
        fontFamily = AkNumFont,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.sp,
        fontFeatureSettings = AkNumFeature,
        platformStyle = AkPlatformTextStyle,
        lineHeightStyle = AkLineHeightStyle,
    )
}

/**
 * 注入 `MaterialTheme(typography = AkTypography)` 的唯一事实来源。
 * Material 3 Typography 不支持全局 defaultFontFamily，故逐档显式声明。
 */
internal val AkTypography: Typography = Typography(
    displayLarge = AkType.displayAmount,
    displayMedium = AkType.displayAmount,
    displaySmall = AkType.summaryAmount,
    headlineLarge = AkType.summaryAmount,
    headlineMedium = AkType.summaryAmount,
    headlineSmall = AkType.sectionTitle,
    titleLarge = AkType.sectionTitle,
    titleMedium = AkType.titleBar,
    titleSmall = AkType.bodyStrong,
    bodyLarge = AkType.bodyStrong,
    bodyMedium = AkType.body,
    bodySmall = AkType.meta,
    labelLarge = AkType.control,
    labelMedium = AkType.metaStrong,
    labelSmall = AkType.meta,
)
