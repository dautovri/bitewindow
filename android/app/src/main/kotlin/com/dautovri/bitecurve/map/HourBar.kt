package com.dautovri.bitecurve.map

import com.dautovri.bitecurve.ui.localDigits
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dautovri.bitecurve.R
import com.dautovri.bitecurve.billing.Entitlements
import com.dautovri.bitecurve.core.BiteWindow
import com.dautovri.bitecurve.core.ScorePoint
import com.dautovri.bitecurve.ui.AppleWeatherAttribution
import com.dautovri.bitecurve.ui.Motion
import com.dautovri.bitecurve.ui.PaywallContext
import com.dautovri.bitecurve.ui.Theme
import com.dautovri.bitecurve.ui.app
import com.dautovri.bitecurve.ui.biteLabel
import com.dautovri.bitecurve.ui.clock
import com.dautovri.bitecurve.ui.dayOfMonth
import com.dautovri.bitecurve.ui.hourLabel
import com.dautovri.bitecurve.ui.weekdayShort
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A control floating over the map. */
@Composable
fun Modifier.floating(shape: androidx.compose.ui.graphics.Shape): Modifier =
    shadow(3.dp, shape).background(Theme.colors.card.copy(alpha = 0.95f), shape).border(1.dp, Theme.colors.stroke, shape).clip(shape)

/** Under the map: the days, and the bite curve of the chosen one, which folds away. */
@Composable
fun HourBar(model: WaterMapModel, isShort: Boolean, onPaywall: (PaywallContext) -> Unit, modifier: Modifier = Modifier) {
    val app = app()
    val colors = Theme.colors
    val isPro by app.entitlements.isPro.collectAsStateWithLifecycle()
    val foldedByUser by app.prefs.mapGraphFolded.collectAsStateWithLifecycle()
    // No room for the graph on a phone on its side.
    val isFolded = foldedByUser || isShort
    var showNotes by rememberSaveable { mutableStateOf(false) }
    val quiet = MaterialTheme.typography.labelSmall
    Column(
        modifier.floating(RoundedCornerShape(24.dp)).animateContentSize(Motion.spec(Motion.SELECT))
            .padding(horizontal = 14.dp, vertical = if (isFolded) 4.dp else 10.dp),
        verticalArrangement = Arrangement.spacedBy(if (isFolded) 0.dp else 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val today = model.today
                model.shownDays.forEachIndexed { offset, day ->
                    val isSelected = day.date == model.dayStart
                    val isLocked = !isPro && offset >= Entitlements.freeDays
                    Row(
                        Modifier.clip(CircleShape).background(if (isSelected) colors.accent.copy(alpha = 0.22f) else Color.Transparent)
                            .clickable(role = Role.Tab) { if (isLocked) onPaywall(PaywallContext.DAYS) else model.showDay(day.date) }
                            .semantics { selected = isSelected }.heightIn(min = 44.dp).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            if (day.date == today) stringResource(R.string.map_today) else "${weekdayShort(day.date, model.zone)} ${dayOfMonth(day.date, model.zone)}",
                            style = MaterialTheme.typography.bodyMedium, fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal, color = colors.primaryText, maxLines = 1,
                        )
                        if (isLocked) Icon(Icons.Filled.Lock, stringResource(R.string.bitecurve_pro), Modifier.size(12.dp), tint = colors.secondaryText)
                        else day.window?.let { Box(Modifier.size(9.dp).background(WaterRamp.color(it.meanIndex), CircleShape)) }
                    }
                }
            }
            if (!isShort) {
                val turn by animateFloatAsState(if (isFolded) 180f else 0f, Motion.spec(Motion.SELECT), label = "fold")
                IconButton({ app.prefs.setMapGraphFolded(!foldedByUser) }) {
                    Icon(Icons.Filled.ExpandMore, stringResource(if (isFolded) R.string.map_show_graph else R.string.map_hide_graph), Modifier.rotate(turn), tint = colors.secondaryText)
                }
            }
        }
        if (isFolded) {
            // Apple's credit stays wherever its weather is shown.
            Text("Apple Weather", style = quiet, color = colors.secondaryText, modifier = Modifier.padding(start = 12.dp, bottom = 4.dp))
        } else {
            val day = model.shownDay
            HourStrip(
                day?.points ?: emptyList(), model.nights, day?.window, model.dayStart, model.dayEnd, model.time, model.zone,
                if (isPro) null else ({ onPaywall(PaywallContext.CURVE) }), model::showTime, Modifier.fillMaxWidth().height(stripHeight(82)),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // The credit and the button come first; the scale's words give way in large text.
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.slow), style = quiet, color = colors.secondaryText, maxLines = 1)
                    Box(Modifier.width(64.dp).height(6.dp).background(Brush.horizontalGradient(WaterRamp.gradient), CircleShape))
                    Text(stringResource(R.string.strong_bite), style = quiet, color = colors.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text("Apple Weather", style = quiet, color = colors.secondaryText, maxLines = 1)
                IconButton({ showNotes = true }, Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.Info, stringResource(R.string.map_about), Modifier.size(20.dp), tint = colors.secondaryText)
                }
            }
        }
    }
    if (showNotes) {
        AlertDialog(
            { showNotes = false }, title = { Text(stringResource(R.string.map_about)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.map_about_colour))
                    Text(stringResource(R.string.map_about_grey))
                    Text(stringResource(R.string.map_about_sources), style = MaterialTheme.typography.bodySmall, color = colors.secondaryText)
                    AppleWeatherAttribution()
                }
            },
            confirmButton = { TextButton({ showNotes = false }) { Text(stringResource(R.string.close)) } },
        )
    }
}

/** Room for the hours and the time under and over the curve, which grow with the text size. */
@Composable
fun stripHeight(normal: Int): Dp = (normal + 34 * (LocalDensity.current.fontScale - 1).coerceAtLeast(0f)).dp

/**
 * The day's bite curve; dragging along it picks the hour. With `unlock` (free users) the day with
 * its nights and best time shows, and the curve is Pro.
 */
@Composable
fun HourStrip(
    points: List<ScorePoint>, nights: List<ClosedFloatingPointRange<Double>>, window: BiteWindow?, dayStart: Double, dayEnd: Double,
    time: Double, zone: ZoneId, unlock: (() -> Unit)?, onPick: (Double) -> Unit, modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = Theme.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelSmall
    val index = points.firstOrNull { abs(it.time - time) <= 450 }?.index
    val length = dayEnd - dayStart
    val pick by rememberUpdatedState { x: Float, width: Int ->
        onPick(dayStart + (((x / width).coerceIn(0f, 1f) * length) / 900).roundToInt() * 900.0)
    }
    val label = stringResource(if (unlock == null) R.string.map_hour else R.string.map_unlock_curve)
    val spoken = "${clock(context, time, zone)}${index?.let { ", " + biteLabel(context, it) } ?: ""}"
    val hour = ((time - dayStart) / 3600).toFloat().coerceIn(0f, 24f)
    // Time runs left to right in every language, like the drag.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            modifier.then(
                if (unlock != null) Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = unlock)
                    .clearAndSetSemantics { contentDescription = label; role = Role.Button; onClick { unlock(); true } }
                else Modifier
                    .pointerInput(Unit) { detectTapGestures { pick(it.x, size.width) } }
                    .pointerInput(Unit) { detectHorizontalDragGestures({ pick(it.x, size.width) }) { change, _ -> change.consume(); pick(change.position.x, size.width) } }
                    .clearAndSetSemantics {
                        contentDescription = label
                        stateDescription = spoken
                        progressBarRangeInfo = ProgressBarRangeInfo(hour, 0f..24f, 23)
                        setProgress { onPick(dayStart + it.roundToInt() * 3600.0); true }
                    },
            ),
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val hours = (0..24 step 6).map { h -> measurer.measure(hourLabel(context, dayStart + h * 3600.0, zone), small.copy(color = colors.secondaryText)) }
                val axis = hours[0].size.height + 3.dp.toPx()
                val width = size.width
                val height = size.height - axis
                fun x(t: Double) = ((t - dayStart) / length * width).toFloat().coerceIn(0f, width)
                fun y(v: Double) = height - ((v.coerceIn(15.0, 90.0) - 15) / 75).toFloat() * (height - 14.dp.toPx())
                for (night in nights) if (night.endInclusive > dayStart && night.start < dayEnd) {
                    drawRect(colors.primaryText.copy(alpha = 0.07f), Offset(x(night.start), 0f), Size(x(night.endInclusive) - x(night.start), height))
                }
                if (unlock != null) {
                    window?.let { drawRect(WaterRamp.color(it.meanIndex).copy(alpha = 0.45f), Offset(x(it.start), 0f), Size(x(it.end) - x(it.start), height)) }
                } else {
                    val slot = (900 / length * width).toFloat()
                    for (point in points) if (point.time < dayEnd) {
                        val top = y(point.index)
                        val isBest = window != null && point.time >= window.start && point.time <= window.end
                        // Whole pixels, or thin gaps show between the bars.
                        val left = kotlin.math.floor(x(point.time))
                        val right = kotlin.math.floor(min(width, x(point.time) + slot))
                        drawRect(WaterRamp.color(point.index).copy(alpha = if (isBest) 1f else 0.55f), Offset(left, top), Size(right - left, height - top))
                    }
                }
                // Large text: midnight, noon and midnight are enough.
                val isTight = hours.sumOf { it.size.width } > width * 0.85f
                hours.forEachIndexed { i, text ->
                    if (isTight && i % 2 == 1) return@forEachIndexed
                    drawText(text, topLeft = Offset((x(dayStart + i * 21_600.0) - text.size.width / 2f).coerceIn(0f, max(0f, width - text.size.width)), height + 3.dp.toPx()))
                }
                val now = x(time)
                drawRect(colors.primaryText, Offset(now - 1.dp.toPx(), 0f), Size(2.dp.toPx(), height))
                val text = measurer.measure(clock(context, time, zone) + (index?.let { " · ${localDigits("${it.roundToInt()}")}" } ?: ""), small.copy(color = colors.primaryText, fontWeight = FontWeight.SemiBold))
                val tag = Size(text.size.width + 16.dp.toPx(), text.size.height + 4.dp.toPx())
                val left = (now - tag.width / 2).coerceIn(0f, max(0f, width - tag.width))
                drawRoundRect(colors.background, Offset(left, 0f), tag, CornerRadius(tag.height / 2))
                drawText(text, topLeft = Offset(left + 8.dp.toPx(), 2.dp.toPx()))
            }
            if (unlock != null) {
                Row(
                    Modifier.align(Alignment.Center).background(colors.card, CircleShape).border(1.dp, colors.stroke, CircleShape).padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Filled.Lock, null, Modifier.size(14.dp), tint = colors.accent)
                    Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = colors.primaryText)
                }
            }
        }
    }
}
