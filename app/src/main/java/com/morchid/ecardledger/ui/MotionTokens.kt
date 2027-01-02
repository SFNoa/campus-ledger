package com.morchid.ecardledger.ui

import android.provider.Settings
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle

internal object MotionTokens {
    val SpatialFast = spring<Float>(0.82f, 550f)
    val SpatialStandard = spring<Float>(0.85f, 380f)
    val SpatialGentle = spring<Float>(0.90f, 260f)
    val EffectsFast = tween<Float>(150, easing = FastOutSlowInEasing)
    val EffectsFastColor = tween<Color>(150, easing = FastOutSlowInEasing)
    val EffectsStandard = tween<Float>(220, easing = FastOutSlowInEasing)
}

@Composable
internal fun rememberReducedMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    if (LocalInspectionMode.current) return false
    return produceState(false, resolver) {
        fun refresh() {
            value = runCatching {
                Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
            }.getOrDefault(false)
        }
        val observer = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = refresh()
        }
        refresh()
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        runCatching { resolver.registerContentObserver(uri, false, observer) }
        awaitDispose { runCatching { resolver.unregisterContentObserver(observer) } }
    }.value
}

@OptIn(ExperimentalFoundationApi::class)
internal fun Modifier.pressBounce(
    enabled: Boolean = true,
    scaleDown: Float = 0.96f,
    haptic: Boolean = true,
    role: Role? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    onClick: () -> Unit,
) = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val feedback = LocalHapticFeedback.current
    val reduced = rememberReducedMotion()
    val scale by animateFloatAsState(if (pressed) scaleDown else 1f, MotionTokens.SpatialFast, label = "press")
    graphicsLayer {
        scaleX = if (reduced) 1f else scale
        scaleY = scaleX
    }.combinedClickable(
        interactionSource = source, indication = androidx.compose.foundation.LocalIndication.current,
        enabled = enabled, role = role, onLongClick = onLongClick, onLongClickLabel = onLongClickLabel,
    ) {
        if (haptic) feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onClick()
    }
}

@Composable
internal fun RealAmountText(text: String, modifier: Modifier = Modifier, style: TextStyle = TextStyle.Default,
                            color: Color = Ak.Text) {
    val reduced = rememberReducedMotion()
    if (reduced || text.contains('*')) {
        Text(text, modifier, style = style, color = color)
    } else {
        AnimatedContent(text, modifier, transitionSpec = {
            ((slideInVertically(tween(150)) { it / 8 } + fadeIn(MotionTokens.EffectsFast)) togetherWith
                ExitTransition.None).using(null)
        }, label = "amount") { value -> Text(value, style = style, color = color) }
    }
}

@Composable
internal fun AkExpandableVisibility(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val reduced = rememberReducedMotion()
    AnimatedVisibility(
        visible, modifier,
        enter = if (reduced) fadeIn() else expandVertically(spring(0.85f, 380f)) + fadeIn(MotionTokens.EffectsFast),
        exit = if (reduced) fadeOut() else shrinkVertically(spring(0.9f, 260f)) + fadeOut(MotionTokens.EffectsFast),
    ) { content() }
}
