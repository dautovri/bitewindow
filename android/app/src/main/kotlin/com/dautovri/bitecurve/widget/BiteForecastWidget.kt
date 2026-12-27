package com.dautovri.bitecurve.widget

import com.dautovri.bitecurve.ui.localDigits
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.dautovri.bitecurve.BiteCurveApp
import com.dautovri.bitecurve.MainActivity
import com.dautovri.bitecurve.R
import com.dautovri.bitecurve.data.WidgetSnapshot
import com.dautovri.bitecurve.ui.APPLE_WEATHER_LEGAL
import com.dautovri.bitecurve.ui.BiteColors
import com.dautovri.bitecurve.ui.DarkBiteColors
import com.dautovri.bitecurve.ui.LightBiteColors
import com.dautovri.bitecurve.ui.clock
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

private fun themed(pick: (BiteColors) -> Color): ColorProvider = ColorProvider(day = pick(LightBiteColors), night = pick(DarkBiteColors))

private val primary = themed { it.primaryText }
private val secondary = themed { it.secondaryText }

/**
 * Port of App/BiteWidgets/BiteWidgets.swift (the home-screen sizes): small shows the best spot
 * and its best window, today or the next good day; wider shows up to three spots.
 *
 * The bite index is scored from Apple Weather data, so the widget carries the mark and a link
 * to its legal page.
 */
class BiteForecastWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val widgets = (context.applicationContext as BiteCurveApp).widgets
        provideContent {
            val state by widgets.state.collectAsState()
            BiteWidgetContent(state)
        }
    }
}

class BiteForecastWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BiteForecastWidget()

    /** Added, restored or the periodic ask: work the picks out again for this moment. */
    override fun onUpdate(context: Context, appWidgetManager: android.appwidget.AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        val app = context.applicationContext as BiteCurveApp
        app.updateWidgets()
    }
}

@Composable
internal fun BiteWidgetContent(state: Widgets.State) {
    val context = LocalContext.current
    val size = LocalSize.current
    val picks = state.snapshot?.picks(state.now) ?: emptyList()
    Box(
        GlanceModifier.fillMaxSize().appWidgetBackground().background(themed { it.card }).cornerRadius(20.dp).padding(12.dp)
            .clickable(actionStartActivity(Intent(context, MainActivity::class.java))),
    ) {
        when {
            picks.isEmpty() -> Empty(hasSpots = !state.snapshot?.spots.isNullOrEmpty())
            size.width >= 250.dp -> Medium(picks.take(rows(size.height, context.resources.configuration.fontScale)))
            else -> Small(picks.first(), size.width, size.height)
        }
    }
}

/** How many spots fit above the Apple Weather mark; three at most, as on iOS. */
internal fun rows(height: Dp, fontScale: Float = 1f): Int =
    ((height.value - 24 - 18) / (42 * max(1f, fontScale))).toInt().coerceIn(1, 3)

private fun timeRange(context: Context, pick: WidgetSnapshot.Pick): String =
    "${clock(context, pick.start, pick.spot.zone)} – ${clock(context, pick.end, pick.spot.zone)}"

/** "Today" is left unsaid; a later day is named. */
private fun dayLabel(pick: WidgetSnapshot.Pick): String? =
    if (!pick.isLater) null
    else DateTimeFormatter.ofPattern("EEEE", Locale.getDefault()).format(Instant.ofEpochSecond(pick.day.date.toLong()).atZone(pick.spot.zone))

private fun spoken(context: Context, pick: WidgetSnapshot.Pick): String =
    listOfNotNull(pick.spot.name, context.getString(R.string.bite_index_x, pick.index.roundToInt()), dayLabel(pick), timeRange(context, pick))
        .joinToString(", ")

@Composable
private fun Small(pick: WidgetSnapshot.Pick, width: Dp, height: Dp) {
    val context = LocalContext.current
    val roomy = height >= 150.dp
    val narrow = width < 150.dp
    val day = dayLabel(pick)
    // Everything above the mark gives way first, so large text never pushes the mark out.
    Column(GlanceModifier.fillMaxSize().semantics { contentDescription = spoken(context, pick) }) {
        Column(GlanceModifier.fillMaxWidth().defaultWeight()) {
            Row(GlanceModifier.fillMaxWidth()) {
                Ring(pick.index, if (roomy) 58.dp else if (height >= 130.dp) 44.dp else 30.dp)
                Spacer(GlanceModifier.defaultWeight())
                // Without room for a line of its own, a later day takes the fish's corner.
                if (day != null && !roomy) {
                    Text(day, maxLines = 1, style = TextStyle(color = secondary, fontSize = 11.sp))
                } else {
                    Image(ImageProvider(R.drawable.ic_stat_fish), null, GlanceModifier.size(18.dp), colorFilter = ColorFilter.tint(themed { it.accent }))
                }
            }
            Spacer(GlanceModifier.defaultWeight())
            Text(pick.spot.name, maxLines = 1, style = TextStyle(color = primary, fontSize = 14.sp, fontWeight = FontWeight.Medium))
            if (day != null && roomy) Text(day, maxLines = 1, style = TextStyle(color = secondary, fontSize = 11.sp))
            Text(
                timeRange(context, pick), maxLines = if (roomy) 2 else 1,
                style = TextStyle(color = themed { it.bite(pick.index) }, fontSize = if (narrow) 11.sp else 12.sp, fontWeight = FontWeight.Bold),
            )
        }
        WeatherMark()
    }
}

@Composable
private fun Medium(picks: List<WidgetSnapshot.Pick>) {
    val context = LocalContext.current
    // No spacers between rows: Glance draws at most 10 children per Column.
    Column(GlanceModifier.fillMaxSize()) {
        // The rows give way first, so the mark below is always whole.
        Column(GlanceModifier.fillMaxWidth().defaultWeight()) {
            for (pick in picks) {
                Row(
                    GlanceModifier.fillMaxWidth().padding(bottom = 4.dp).semantics { contentDescription = spoken(context, pick) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Ring(pick.index, 34.dp)
                    Spacer(GlanceModifier.width(10.dp))
                    Column(GlanceModifier.defaultWeight()) {
                        Text(pick.spot.name, maxLines = 1, style = TextStyle(color = primary, fontSize = 14.sp, fontWeight = FontWeight.Medium))
                        Text(
                            listOfNotNull(dayLabel(pick), timeRange(context, pick)).joinToString(" · "), maxLines = 1,
                            style = TextStyle(color = themed { it.bite(pick.index) }, fontSize = 12.sp),
                        )
                    }
                }
            }
        }
        // At the trailing end, where the rows end in empty space.
        Row(GlanceModifier.fillMaxWidth(), horizontalAlignment = Alignment.End) { WeatherMark() }
    }
}

/** The mark, as a link to Apple's legal page. */
@Composable
private fun WeatherMark() {
    Text(
        "Apple Weather", maxLines = 1, style = TextStyle(color = secondary, fontSize = 11.sp, fontWeight = FontWeight.Medium),
        modifier = GlanceModifier.padding(top = 2.dp).clickable(actionStartActivity(Intent(Intent.ACTION_VIEW, Uri.parse(APPLE_WEATHER_LEGAL)))),
    )
}

@Composable
private fun Empty(hasSpots: Boolean) {
    val context = LocalContext.current
    Column(GlanceModifier.fillMaxSize()) {
        Image(ImageProvider(R.drawable.ic_stat_fish), null, GlanceModifier.size(22.dp), colorFilter = ColorFilter.tint(themed { it.accent }))
        Spacer(GlanceModifier.height(6.dp))
        Text(
            context.getString(if (hasSpots) R.string.open_bitecurve_to_update_the_forecast else R.string.add_a_spot_in_bitecurve_to_see_its_bite_forecast),
            style = TextStyle(color = secondary, fontSize = 12.sp),
        )
    }
}

/**
 * The app's open 270° dial, with the tick at the top for the neutral 50. Drawn as three masks
 * that Android tints, so it follows light and dark; the same in every language.
 */
@Composable
private fun Ring(index: Double, size: Dp) {
    val context = LocalContext.current
    val px = (size.value * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
    val masks = ringMasks(px, index)
    Box(GlanceModifier.size(size), contentAlignment = Alignment.Center) {
        Image(ImageProvider(masks[0]), null, GlanceModifier.size(size), colorFilter = ColorFilter.tint(secondary))
        Image(ImageProvider(masks[1]), null, GlanceModifier.size(size), colorFilter = ColorFilter.tint(themed { it.bite(index) }))
        Image(ImageProvider(masks[2]), null, GlanceModifier.size(size), colorFilter = ColorFilter.tint(primary))
        // The dial does not grow with the font size, so neither does the number in it.
        val scale = context.resources.configuration.fontScale
        Text(localDigits("${index.roundToInt()}"), maxLines = 1, style = TextStyle(color = primary, fontSize = (size.value * 0.34f / scale).sp, fontWeight = FontWeight.Bold))
    }
}

/**
 * Track, filled arc and neutral tick, each white on clear. How faint the track and the tick are
 * is in the mask: a tint with transparency would be mixed with the white instead.
 */
private fun ringMasks(px: Int, index: Double): List<Bitmap> {
    val size = px.toFloat()
    val line = size * 0.11f
    val arc = RectF(line / 2, line / 2, size - line / 2, size - line / 2)
    val width = max(1.5f, size * 0.04f)
    val gap = max(1.5f, size * 0.03f)
    val height = line + size * 0.06f
    fun capsule(canvas: Canvas, w: Float, paint: Paint) =
        canvas.drawRoundRect(RectF(size / 2 - w / 2, 0f, size / 2 + w / 2, height), w / 2, w / 2, paint)

    fun dial(sweep: Float, alpha: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = line; strokeCap = Paint.Cap.ROUND; color = (alpha shl 24) or 0xFFFFFF }
        if (sweep > 0) canvas.drawArc(arc, 135f, sweep, false, stroke)
        // Room around the tick, so an arc that ends right at 50 does not hide it.
        capsule(canvas, width + 2 * gap, Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) })
        return bitmap
    }

    val tick = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    capsule(Canvas(tick), width, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (178 shl 24) or 0xFFFFFF })
    return listOf(dial(270f, 51), dial((index.coerceIn(0.0, 100.0) / 100 * 270).toFloat(), 255), tick)
}
