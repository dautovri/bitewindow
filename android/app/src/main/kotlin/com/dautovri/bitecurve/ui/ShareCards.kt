package com.dautovri.bitecurve.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristic
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import android.util.Log
import android.view.View
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.dautovri.bitecurve.R
import com.dautovri.bitecurve.core.BiteWindow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.ZoneId
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Where whoever receives a picture finds the app. */
object ShareLinks {
    /** Sent along with a picture; the referrer lets Play Console count installs from shares. */
    const val message = "https://play.google.com/store/apps/details?id=com.dautovri.bitecurve&referrer=utm_source%3Dbitecurve-app%26utm_medium%3Dshare"
    /** The short form printed on the pictures. */
    const val printed = "play.google.com/store/apps/details?id=com.dautovri.bitecurve"

    /** A file name a receiving app can keep: the spot's name without path characters. */
    fun fileName(spotName: String?): String {
        val name = spotName.orEmpty().replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").trim().take(60).trim()
        return if (name.isEmpty()) "BiteCurve.png" else "BiteCurve $name.png"
    }
}

/** What a share picture shows. */
sealed interface ShareCard {
    val day: Double
    val zone: ZoneId
    val index: Double

    /** A day's forecast at a spot, to send to a fishing partner. */
    data class Forecast(val spotName: String, override val day: Double, val window: BiteWindow, override val zone: ZoneId) : ShareCard {
        override val index: Double get() = window.meanIndex
    }

    /** A finished trip: what the forecast said and what was caught. No spot name and no place. */
    data class Trip(override val day: Double, override val zone: ZoneId, override val index: Double, val catches: Int, val hours: Double) : ShareCard

    val fileName: String get() = ShareLinks.fileName((this as? Forecast)?.spotName)
}

/**
 * Port of the cards in App/BiteWindow/Views/ForecastShare.swift, drawn straight to a bitmap.
 * Always the dark palette: it has to read in any chat. Right-to-left languages get the whole
 * card mirrored; the dial and the store address read the same everywhere.
 */
object ShareRenderer {
    private const val WIDTH = 380f
    private const val PADDING = 24f
    private const val SPACING = 18f
    private const val CONTENT = WIDTH - 2 * PADDING
    private const val SCALE = 3f

    private val colors = DarkBiteColors
    private val background = colors.background.toArgb()
    private const val WHITE = -1
    private val secondary = colors.secondaryText.toArgb()
    private const val TERTIARY = 0xFF64748B.toInt()

    private val medium: Typeface by lazy { Typeface.create(Typeface.DEFAULT, 500, false) }

    private class Pen(val rtl: Boolean) {
        val direction: TextDirectionHeuristic = if (rtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR

        fun paint(size: Float, color: Int, face: Typeface = Typeface.DEFAULT) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            textSize = size
            this.color = color
            typeface = face
        }

        fun layout(
            text: String, paint: TextPaint, width: Float, maxLines: Int = 3,
            align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL, direction: TextDirectionHeuristic = this.direction,
        ): StaticLayout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width.toInt().coerceAtLeast(1))
            .setAlignment(align).setTextDirection(direction).setIncludePad(false)
            .setMaxLines(maxLines).setEllipsize(TextUtils.TruncateAt.END)
            .build()

        /** One line, the type made smaller until it fits. */
        fun fitted(text: String, paint: TextPaint, width: Float, direction: TextDirectionHeuristic = this.direction, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL): StaticLayout {
            val needed = paint.measureText(text)
            if (needed > width - 1) paint.textSize *= (width - 1) / needed
            return layout(text, paint, width, 1, align, direction)
        }

        /** The left edge of something `width` wide placed `start` in from the leading side. */
        fun x(start: Float, width: Float): Float = if (rtl) WIDTH - PADDING - start - width else PADDING + start
    }

    private fun Canvas.put(layout: StaticLayout, x: Float, y: Float) {
        save()
        translate(x, y)
        layout.draw(this)
        restore()
    }

    /** `mark`: Apple's Weather logo for dark backgrounds; null writes the name out. */
    fun draw(context: Context, card: ShareCard, mark: Bitmap? = null): Bitmap {
        val rtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        // Measured first, then drawn on a bitmap of exactly that height.
        val height = compose(context, Pen(rtl), card, mark, null)
        val bitmap = Bitmap.createBitmap((WIDTH * SCALE).toInt(), kotlin.math.ceil(height * SCALE).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(background)
        canvas.scale(SCALE, SCALE)
        compose(context, Pen(rtl), card, mark, canvas)
        return bitmap
    }

    /** Lays the card out, drawing it when there is a canvas. Returns its height. */
    private fun compose(context: Context, pen: Pen, card: ShareCard, mark: Bitmap?, canvas: Canvas?): Float {
        var y = PADDING

        // The app and the date.
        val brand = pen.layout("BiteCurve", pen.paint(17f, WHITE, Typeface.DEFAULT_BOLD), 90f, 1)
        val brandWidth = brand.getLineWidth(0)
        val dateStart = 28f + brandWidth + 10f
        val date = pen.layout(fullDay(card.day, card.zone), pen.paint(15f, secondary), CONTENT - dateStart, 2, Layout.Alignment.ALIGN_OPPOSITE)
        val header = max(brand.height, date.height).toFloat()
        if (canvas != null) {
            fish(context, canvas, pen.x(0f, 20f), y + (brand.height - 20f) / 2, 20f, colors.accent.toArgb())
            canvas.put(brand, pen.x(28f, brand.width.toFloat()), y)
            canvas.put(date, pen.x(dateStart, date.width.toFloat()), y + 1)
        }
        y += header + SPACING

        if (card is ShareCard.Forecast) {
            val name = pen.layout(card.spotName, pen.paint(28f, WHITE, Typeface.DEFAULT_BOLD), CONTENT, 2)
            canvas?.put(name, pen.x(0f, CONTENT), y)
            y += name.height + SPACING
        }

        // The dial and what it means.
        val dial = 96f
        val textStart = dial + SPACING
        val textWidth = CONTENT - textStart
        val bite = colors.bite(card.index).toArgb()
        val lines = ArrayList<Pair<StaticLayout, Float>>()
        var blankFish = false
        when (card) {
            is ShareCard.Forecast -> {
                lines.add(pen.layout(context.getString(R.string.best_window), pen.paint(15f, secondary), textWidth, 2) to 0f)
                val range = "${clock(context, card.window.start, card.zone)} – ${clock(context, card.window.end, card.zone)}"
                lines.add(pen.fitted(range, pen.paint(22f, WHITE, Typeface.DEFAULT_BOLD), textWidth) to 4f)
                lines.add(pen.layout(biteLabel(context, card.index), pen.paint(17f, bite, Typeface.DEFAULT_BOLD), textWidth, 2) to 4f)
            }
            is ShareCard.Trip -> {
                val verdict = context.getString(R.string.forecast_x_x, card.index.roundToInt(), biteLabel(context, card.index))
                lines.add(pen.layout(verdict, pen.paint(17f, bite, Typeface.DEFAULT_BOLD), textWidth, 3) to 0f)
                blankFish = card.catches == 0
                val caught = if (blankFish) context.getString(R.string.blank) else "${card.catches}"
                // Room for the fish beside it.
                lines.add(pen.fitted(caught, pen.paint(34f, WHITE, Typeface.DEFAULT_BOLD), textWidth - 40f) to 6f)
                lines.add(pen.layout(durationHours(card.hours), pen.paint(15f, secondary), textWidth, 1) to 6f)
            }
        }
        val textHeight = lines.sumOf { (layout, gap) -> (layout.height + gap).toDouble() }.toFloat()
        val row = max(dial, textHeight)
        if (canvas != null) {
            gauge(canvas, pen.x(0f, dial), y + (row - dial) / 2, dial, card.index)
            var top = y + (row - textHeight) / 2
            lines.forEachIndexed { i, (layout, gap) ->
                top += gap
                if (card is ShareCard.Trip && i == 1) {
                    fish(context, canvas, pen.x(textStart, 32f), top + (layout.height - 32f) / 2, 32f, if (blankFish) secondary else WHITE)
                    canvas.put(layout, pen.x(textStart + 40f, layout.width.toFloat()), top)
                } else {
                    canvas.put(layout, pen.x(textStart, layout.width.toFloat()), top)
                }
                top += layout.height
            }
        }
        y += row + SPACING

        // The index is scored from WeatherKit data, so the picture carries the mark too.
        val markPaint = pen.paint(12f, secondary, medium)
        val markHeight = 13f
        val markWidth = if (mark != null) mark.width * markHeight / mark.height else kotlin.math.ceil(markPaint.measureText("Apple Weather")) + 1
        val disclaimer = pen.layout(context.getString(R.string.bite_index_0_100_an_estimate_not_a_guarantee), pen.paint(12f, secondary), CONTENT - markWidth - 10f, 4)
        val footer = max(disclaimer.height.toFloat(), markHeight)
        if (canvas != null) {
            canvas.put(disclaimer, pen.x(0f, disclaimer.width.toFloat()), y)
            val left = pen.x(CONTENT - markWidth, markWidth)
            if (mark != null) {
                canvas.drawBitmap(mark, null, RectF(left, y, left + markWidth, y + markHeight), Paint(Paint.FILTER_BITMAP_FLAG))
            } else {
                canvas.put(pen.layout("Apple Weather", markPaint, markWidth, 1, direction = TextDirectionHeuristics.LTR), left, y)
            }
        }
        y += footer + SPACING

        // The quiet last line: where the app is. An address reads left to right in every language.
        val address = pen.fitted(
            "BiteCurve · ${ShareLinks.printed}", pen.paint(11f, TERTIARY), CONTENT, TextDirectionHeuristics.LTR,
            if (pen.rtl) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL,
        )
        canvas?.put(address, PADDING, y)
        return y + address.height + PADDING
    }

    private fun fish(context: Context, canvas: Canvas, x: Float, y: Float, size: Float, color: Int) {
        val icon = ContextCompat.getDrawable(context, R.drawable.ic_stat_fish)?.mutate() ?: return
        icon.setTint(color)
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(size / 24f, size / 24f)
        icon.setBounds(0, 0, 24, 24)
        icon.draw(canvas)
        canvas.restore()
    }

    /** The app's open 270° dial (`IndexGauge`), with the tick at the top for the neutral 50. */
    private fun gauge(canvas: Canvas, x: Float, y: Float, size: Float, index: Double) {
        val line = size * 0.1f
        val arc = RectF(x + line / 2, y + line / 2, x + size - line / 2, y + size - line / 2)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = line; strokeCap = Paint.Cap.ROUND }
        stroke.color = colors.secondaryText.copy(alpha = 0.18f).toArgb()
        canvas.drawArc(arc, 135f, 270f, false, stroke)
        val sweep = (max(0.0, min(100.0, index)) / 100 * 270).toFloat()
        if (sweep > 0) {
            stroke.color = colors.bite(index).toArgb()
            canvas.drawArc(arc, 135f, sweep, false, stroke)
        }
        val width = size * 0.035f
        val gap = size * 0.03f
        val height = line + max(3f, size * 0.06f)
        val top = y + line / 2 - height / 2
        fun capsule(color: Int, w: Float) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
            canvas.drawRoundRect(RectF(x + size / 2 - w / 2, top, x + size / 2 + w / 2, top + height), w / 2, w / 2, paint)
        }
        capsule(background, width + 2 * gap)
        capsule(colors.primaryText.copy(alpha = 0.7f).toArgb(), width)
        val number = Paint(Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            color = colors.primaryText.toArgb(); textSize = size * 0.34f; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
        }
        canvas.drawText("${index.roundToInt()}", x + size / 2, y + size * 0.53f - (number.ascent() + number.descent()) / 2, number)
    }
}

/** Draws a card and hands it to the app the user picks, with the Play Store link as the message. */
object ShareSender {
    /** One picture at a time (main thread): a second would delete the file of the first. */
    private var busy = false

    /** `scope` outlives the screen, so a slow download of the mark is not thrown away. */
    suspend fun send(context: Context, scope: CoroutineScope, card: ShareCard) {
        if (busy) return
        busy = true
        try {
            val language = Locale.getDefault().toLanguageTag()
            val app = context.applicationContext
            // The mark as Apple serves it when it is quickly at hand, else the name written out.
            val loading = scope.async { AppleWeatherMark.load(app, dark = true, language = language)?.asAndroidBitmap() }
            val mark = withTimeoutOrNull(2_000) { loading.await() }
            val file = withContext(Dispatchers.IO) {
                val dir = File(context.cacheDir, "share").apply { mkdirs() }
                // Only the latest picture is kept.
                dir.listFiles()?.forEach { it.delete() }
                File(dir, card.fileName).also { file ->
                    file.outputStream().use { ShareRenderer.draw(context, card, mark).compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.share", file)
            val intent = Intent(Intent.ACTION_SEND).setType("image/png")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_TEXT, ShareLinks.message)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // The share sheet's own preview reads the picture from here.
            intent.clipData = ClipData.newUri(context.contentResolver, "BiteCurve", uri)
            // The app was left while the picture was made: no share sheet out of nowhere.
            val owner = context.activity() as? LifecycleOwner
            if (owner?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == false) return
            context.startActivity(Intent.createChooser(intent, null))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("BiteCurve", "sharing failed", e)
        } finally {
            busy = false
        }
    }
}
