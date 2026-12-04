package com.dautovri.bitecurve.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import com.dautovri.bitecurve.DebugFlags
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The app's few small animations: one set of durations and one easing, nothing that bounces,
 * overshoots or repeats. Everything is off when the system's "remove animations" is on. None of
 * it changes layout, and nothing waits for it. Share pictures and the widget are drawn elsewhere.
 */
object Motion {
    /** The catch button going down and coming back. */
    const val PRESS = 150
    /** A selection moving: the day strip, the paywall's plans. */
    const val SELECT = 220
    /** The fish count rolling over. */
    const val ROLL = 250
    /** A card coming in. */
    const val ENTER = 300
    /** A dial filling and a curve drawing itself. */
    const val SWEEP = 400

    /** How far a card rises while it comes in, in dp. */
    const val RISE_DP = 8
    /** The catch button's size while pressed. */
    const val PRESSED_SCALE = 0.97f

    /** `durationScale` is the system's animator duration scale; 0 is "remove animations". */
    fun allowed(durationScale: Float, debugOff: Boolean): Boolean = durationScale > 0f && !debugOff

    /** Asked when an animation is about to start, so a changed setting counts at once. */
    val enabled: Boolean
        get() = allowed(if (ValueAnimator.areAnimatorsEnabled()) 1f else 0f, DebugFlags.reduceMotion)

    /** The standard easing over `millis`, or no animation at all when motion is off. */
    fun <T> spec(millis: Int, on: Boolean = enabled): FiniteAnimationSpec<T> = if (on) tween(millis, easing = FastOutSlowInEasing) else snap()
}

/**
 * Which entrance animations have run. Kept for the life of the process, so coming back to a tab,
 * scrolling, rotating or reopening a screen shows things as they are. Main thread only.
 */
object PlayedMotions {
    private val played = mutableSetOf<String>()

    fun hasPlayed(key: String): Boolean = key in played

    fun markPlayed(key: String) {
        played.add(key)
    }
}

/**
 * Progress from 0 to 1, run once per `key` and not before `ready`. Values that change later
 * (a refreshed forecast, another day) are drawn at progress 1, so nothing plays again.
 * A null key never animates.
 */
@Composable
fun rememberEntrance(key: String?, millis: Int, ready: Boolean = true): State<Float> {
    val progress = remember(key) { Animatable(if (key == null || PlayedMotions.hasPlayed(key) || !Motion.enabled) 1f else 0f) }
    LaunchedEffect(key, ready) {
        if (key == null || !ready) return@LaunchedEffect
        PlayedMotions.markPlayed(key)
        if (progress.value < 1f) progress.animateTo(1f, Motion.spec(millis))
    }
    return progress.asState()
}

/** Shrinks a little while pressed. A quick tap still shows the whole dip; the click itself is not delayed. */
fun Modifier.pressScale(source: InteractionSource): Modifier = composed {
    val scale = remember { Animatable(1f) }
    LaunchedEffect(source) {
        var job: Job? = null
        source.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> {
                    job?.cancel()
                    job = if (Motion.enabled) launch { scale.animateTo(Motion.PRESSED_SCALE, Motion.spec(Motion.PRESS)) } else null
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    val down = job
                    job = launch {
                        // A released tap finishes going down first; a press taken over by a scroll turns back at once.
                        if (interaction is PressInteraction.Cancel) down?.cancel() else down?.join()
                        scale.animateTo(1f, Motion.spec(Motion.PRESS))
                    }
                }
            }
        }
    }
    graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

/** The characters that differ between two labels: the range in the old one and in the new one. */
internal fun changedRanges(old: String, new: String): Pair<IntRange, IntRange> {
    val shorter = minOf(old.length, new.length)
    var start = 0
    while (start < shorter && old[start] == new[start]) start++
    var end = 0
    while (end < shorter - start && old[old.length - 1 - end] == new[new.length - 1 - end]) end++
    return (start until old.length - end) to (start until new.length - end)
}

private fun TextLayoutResult.boxOf(range: IntRange): Rect = range.map { getBoundingBox(it) }.reduce { a, b ->
    Rect(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))
}

/** The last layout of a label with a number in it, and the number it showed. */
class RollMemory {
    var layout: TextLayoutResult? = null
    var count: Int? = null
}

/**
 * Rolls the digits that changed when `count` does, upwards for more and downwards for fewer,
 * inside a `Text` that reports its layout to `memory`. Only drawing moves: the rest of the label
 * and its size stay as laid out, in any language and writing direction.
 */
fun Modifier.rollingDigits(count: Int, memory: RollMemory, color: Color): Modifier = composed {
    // Read while composing the new count, so `memory` still holds the old label.
    val change = remember(count) {
        val before = memory.count
        val from = memory.layout?.takeIf { before != null && before != count && Motion.enabled }
        from to (before != null && count > before)
    }
    // Only once the new count is really on screen, also if a composition is thrown away.
    SideEffect { memory.count = count }
    val (from, up) = change
    val progress = remember(count) { Animatable(if (from == null) 1f else 0f) }
    LaunchedEffect(progress) { if (progress.value < 1f) progress.animateTo(1f, Motion.spec(Motion.ROLL)) }
    drawWithContent {
        val p = progress.value
        val to = memory.layout
        // A label that has just taken another line is drawn as it is: the old digits have no matching slot.
        if (p >= 1f || from == null || to == null || from.lineCount != to.lineCount) {
            drawContent()
            return@drawWithContent
        }
        val (oldRange, newRange) = changedRanges(from.layoutInput.text.text, to.layoutInput.text.text)
        if (oldRange.isEmpty() || newRange.isEmpty()) {
            drawContent()
            return@drawWithContent
        }
        val oldBox = from.boxOf(oldRange)
        val newBox = to.boxOf(newRange)
        val way = if (up) 1f else -1f
        val height = newBox.height
        clipRect(newBox.left, newBox.top, newBox.right, newBox.bottom, ClipOp.Difference) { this@drawWithContent.drawContent() }
        clipRect(newBox.left, newBox.top, newBox.right, newBox.bottom) {
            // Clipped again once moved: on a wrapped label the line above or below must not slide in.
            translate(top = way * (1 - p) * height) {
                clipRect(newBox.left, newBox.top, newBox.right, newBox.bottom) { this@drawWithContent.drawContent() }
            }
            // The old digits leave through the same slot. Wider ones (10 back to 9) would not fit
            // it and would run over the words beside it, so then only the new ones roll in.
            if (oldBox.width <= newBox.width + 1f) {
                translate(newBox.center.x - oldBox.center.x, newBox.top - oldBox.top - way * p * height) {
                    clipRect(oldBox.left, oldBox.top, oldBox.right, oldBox.bottom) { drawText(from, color = color, alpha = 1 - p) }
                }
            }
        }
    }
}
