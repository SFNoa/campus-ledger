package com.morchid.ecardledger.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.morchid.ecardledger.data.AutoCategory

object AppIcons {
    private fun line(data: String) = lazy {
        ImageVector.Builder("Ak", 24.dp, 24.dp, 24f, 24f).apply {
            addPath(
                pathData = PathParser().parsePathString(data).toNodes(),
                stroke = SolidColor(Color.Black), strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            )
        }.build()
    }

    val NavLedger by line("M6 3H20V21H6Q3 21 3 18V6Q3 3 6 3ZM3 17H20M8 8H15M8 12H13")
    val NavAsset by line("M20 8H5Q2 7 4 5L17 2V8M3 6V18Q3 21 6 21H20V8M21 12H15V17H21Z")
    val NavStats by line("M3 3V21H22M8 16V11M13 16V5M18 16V8")
    val NavProfile by line("M8 7A4 4 0 1 0 16 7A4 4 0 1 0 8 7M4 21Q4 14 12 14Q20 14 20 21")
    val Add by line("M4 12H20M12 4V20")
    val ArrowBack by line("M21 12H3L11 4M3 12L11 20")
    val ChevronRight by line("M9 5L16 12L9 19")
    val ChevronLeft by line("M15 5L8 12L15 19")
    val ChevronDown by line("M5 9L12 16L19 9")
    val Search by line("M3 10A7 7 0 1 0 17 10A7 7 0 1 0 3 10M15 15L21 21")
    val Filter by line("M2 4H22L14 13V19L10 21V13Z")
    val Calendar by line("M3 5H21V21H3ZM3 10H21M8 3V7M16 3V7M8 15H10")
    val List by line("M3 6H4M8 6H21M3 12H4M8 12H21M3 18H4M8 18H21")
    val Sync by line("M3 10A9 9 0 0 1 20 8M20 3V8H15M21 14A9 9 0 0 1 4 16M4 21V16H9")
    val Eye by line("M2 12Q12 -3 22 12Q12 27 2 12ZM9 12A3 3 0 1 0 15 12A3 3 0 1 0 9 12")
    val EyeOff by line("M3 3L21 21M6 7L2 12Q8 21 16 18M10 5Q17 4 22 12L19 16M9 10Q8 16 14 15")
    val Sparkles by line("M10 4Q11 12 18 13Q11 14 10 22Q9 14 2 13Q9 12 10 4ZM19 2V8M16 5H22")
    val Trash by line("M3 6H21M9 6V3H15V6M5 6L7 21H17L19 6M10 10V17M14 10V17")
    val Edit by line("M3 21L4 16L17 3L21 7L8 20ZM14 6L18 10")
    val Check by line("M4 12L10 18L21 6")
    val Close by line("M5 5L19 19M19 5L5 19")
    val ArrowUp by line("M12 21V3M4 11L12 3L20 11")
    val Lock by line("M5 10H19V21H5ZM8 10V7A4 4 0 0 1 16 7V10M12 14V17")
    val Shield by line("M12 2L20 5V12Q20 18 12 22Q4 18 4 12V5Z")
    val Bell by line("M3 18Q6 15 6 9A6 6 0 0 1 18 9Q18 15 21 18ZM10 21H14")
    val Upload by line("M5 15V21H19V15M12 16V3L6 9M12 3L18 9")
    val Download by line("M5 15V21H19V15M12 3V16L6 10M12 16L18 10")
    val CreditCard by line("M2 5H22V19H2ZM2 10H22M6 15H10")
    val Warning by line("M12 3L22 21H2ZM12 10V14M12 17V17.5")
    val Tag by line("M3 3H12L22 13L13 22L3 12ZM7 7H8")
    val Clock by line("M3 12A9 9 0 1 0 21 12A9 9 0 1 0 3 12M12 6V12L16 14")
    val SwapHorizontal by line("M3 8H21L16 3M21 16H3L8 21")
    val Store by line("M3 10L5 4H19L21 10Q19 14 15 11Q12 14 9 11Q5 14 3 10ZM5 13V21H19V13M10 21V16H14V21")
    val Sliders by line("M3 7H8M12 7H21M3 17H13M17 17H21M8 5H12V9H8ZM13 15H17V19H13Z")

    private val categories = mapOf(
        "餐饮" to line("M3 3V9Q7 14 11 9V3M7 3V21M20 21V3Q15 5 15 13H20"),
        "购物" to line("M5 8H19L21 21H3ZM9 10V6A3 3 0 0 1 15 6V10"),
        "交通" to line("M4 4H20V18H4ZM4 12H20M7 18V21M17 18V21M7 15H8M16 15H17"),
        "生活" to line("M2 11L12 3L22 11M5 9V21H10V15H14V21H19V9"),
        "洗浴" to line("M12 2Q5 11 5 15A7 7 0 0 0 19 15Q19 11 12 2ZM9 15Q9 18 12 18"),
        "学习" to line("M2 5Q7 3 12 6Q17 3 22 5V19Q17 17 12 20Q7 17 2 19ZM12 6V20"),
        "娱乐" to line("M3 12A9 9 0 1 0 21 12A9 9 0 1 0 3 12M10 8L16 12L10 16Z"),
        "医疗" to line("M9 3H15V9H21V15H15V21H9V15H3V9H9Z"),
        "人情" to line("M12 21L3 12C-1 5 7 0 12 7C17 0 25 5 21 12Z"),
        "充值" to line("M2 5H22V19H2ZM9 12H15M12 9V15"),
        "收入" to line("M3 18L10 11L14 15L21 6M14 6H21V13"),
        "其他" to line("M4 12H5M11 12H12M18 12H19"),
    )

    fun category(name: String) = categories.getValue(name.takeIf { it in categories } ?: "其他").value
}

@Composable
fun CategoryIconBadge(category: String, size: Dp = 36.dp, modifier: Modifier = Modifier, decorative: Boolean = false) {
    val name = AutoCategory.topLevel(category)
    val colors = AkChartPalette.colors
    val hue = colors[AutoCategory.TREE.keys.indexOf(name).coerceAtLeast(0) % colors.size]
    val surface = hue.copy(alpha = 0.14f).compositeOver(Ak.PanelSolid)
    Box(modifier.size(size).background(surface, RoundedCornerShape(AkRadius.control)), contentAlignment = Alignment.Center) {
        Icon(AppIcons.category(name), if (decorative) null else name, Modifier.size(size * 0.58f), tint = hue.readableOn(surface))
    }
}

@Composable
internal fun AkDisclosure(expanded: Boolean) {
    val angle = androidx.compose.animation.core.animateFloatAsState(
        if (expanded) 180f else 0f, MotionTokens.SpatialFast, label = "disclosure",
    )
    Icon(AppIcons.ChevronDown, if (expanded) "收起" else "展开",
        Modifier.size(20.dp).rotate(angle.value), tint = Ak.TextDim)
}
