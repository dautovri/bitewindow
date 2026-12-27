package com.dautovri.bitecurve.alerts

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.dautovri.bitecurve.BiteCurveApp
import com.dautovri.bitecurve.MainActivity
import com.dautovri.bitecurve.R
import com.dautovri.bitecurve.billing.Entitlements
import com.dautovri.bitecurve.core.BiteWindow
import com.dautovri.bitecurve.data.DayOutlook
import com.dautovri.bitecurve.data.DayOutlooks
import com.dautovri.bitecurve.data.SpotSummaryInput
import com.dautovri.bitecurve.data.TripRecorder
import com.dautovri.bitecurve.data.nowSeconds
import com.dautovri.bitecurve.ui.clock
import com.dautovri.bitecurve.ui.localDigits
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * Port of App/BiteWindow/Services/BiteAlerts.swift: local notifications for good bite windows,
 * laid out on the phone from the saved forecasts. Nothing is sent from a server and nothing
 * about the spots leaves the device.
 *
 * Two kinds, both only for windows at or above the chosen index:
 * - an hour before a window starts, and a quarter of an hour after it "How did it go?", whose
 *   actions log the trip;
 * - at 19:00 the evening before the best such day among all spots.
 *
 * Everything pending is replaced each time forecasts are refreshed, so an alert always
 * reflects the latest forecast the phone has seen.
 */
object BiteAlerts {
    const val channelId = "bite"
    /** How far ahead Pro alerts are laid out, so they keep coming for a week without the app opened. */
    const val horizonDays = 7

    /** Free alerts cover the days the free forecast shows: today and tomorrow, as on iOS. */
    fun horizon(isPro: Boolean): Int = if (isPro) horizonDays else minOf(horizonDays, Entitlements.freeDays)
    private const val maxPending = 40

    /** The window an "after" notification asks about. */
    @Serializable
    data class Window(val spotId: String, val start: Double, val end: Double)

    @Serializable
    data class Alert(val id: String, val fireDate: Double, val title: String, val body: String, val window: Window? = null, val spotId: String? = null)

    const val actionNoFish = "com.dautovri.bitecurve.after.0"
    const val actionOneFish = "com.dautovri.bitecurve.after.1"
    const val actionMoreFish = "com.dautovri.bitecurve.after.more"
    const val replyKey = "fish"

    /** An "after" alarm this long overdue is given up. */
    private const val staleAfter = 12 * 3600.0

    /** The fish an action stands for; null for anything else. */
    fun catchesFor(action: String?, reply: CharSequence?): Int? = when (action) {
        actionNoFish -> 0
        actionOneFish -> 1
        // The first number typed, 2 to 500; 2 when there is none.
        actionMoreFish -> (reply?.toString().orEmpty().dropWhile { !it.isDigit() }.takeWhile { it.isDigit() }.map { Character.digit(it, 10) }.joinToString("").toIntOrNull() ?: 2).coerceIn(2, 500)
        else -> null
    }

    /**
     * The "after" alerts of an earlier plan that stay as they are: once the window has begun,
     * today's forecast no longer offers it, so it could not be planned again. Dropped only when
     * the spot now has a running trip or no longer exists.
     */
    fun keptAfters(pending: List<Alert>, existingSpots: Set<String>, busySpots: Set<String>, now: Double): List<Alert> =
        pending.filter {
            val window = it.window ?: return@filter false
            window.spotId in existingSpots && window.spotId !in busySpots && window.start - 3600 <= now + 300 && now - it.fireDate < staleAfter
        }

    /**
     * Heads-ups about to go off, or due and still held back by a sleeping phone. `plan` lays out
     * nothing that close, so without this, opening the app in those minutes would drop them.
     */
    fun keptDue(pending: List<Alert>, existingSpots: Set<String>, now: Double): List<Alert> =
        pending.filter {
            it.window == null && it.spotId in existingSpots && it.fireDate <= now + 300 && it.fireDate > now - 1800
        }

    /** The wording, so `plan` can be tested without Android. */
    interface Wording {
        fun clock(time: Double, zone: ZoneId): String
        fun startsInAnHour(range: String, index: Int): String
        fun tomorrowTitle(): String
        fun tomorrowBody(spot: String, index: Int, range: String): String
        fun howDidItGo(range: String): String
    }

    /**
     * The alerts for these forecasts, soonest first. Pure. `busySpots`: spots with a running trip
     * (no "how did it go?" for them). `keptAfterIds`: "after" alerts still pending from an
     * earlier plan, left alone.
     */
    fun plan(
        inputs: List<SpotSummaryInput>, days: Map<String, List<DayOutlook>>, threshold: Double, now: Double, wording: Wording,
        busySpots: Set<String> = emptySet(), keptAfterIds: Set<String> = emptySet(),
    ): List<Alert> {
        val alerts = ArrayList<Alert>()
        // Best qualifying spot per evening, for the "tomorrow" heads-up.
        val eveBest = HashMap<Double, Pair<SpotSummaryInput, BiteWindow>>()

        for (input in inputs) {
            for (day in days[input.id] ?: emptyList()) {
                val window = day.window ?: continue
                if (window.meanIndex < threshold) continue
                val index = window.meanIndex.roundToInt()
                val range = "${wording.clock(window.start, input.zone)} – ${wording.clock(window.end, input.zone)}"

                val soon = window.start - 3600
                val alerted = soon > now + 300
                if (alerted) {
                    alerts.add(Alert("soon.${input.id}.${day.date.toLong()}", soon, input.name, wording.startsInAnHour(range, index), spotId = input.id))
                }

                // A quarter of an hour after the window, one tap logs how it went. Only for
                // windows alerted in this plan, so switching alerts on mid-window never asks.
                val afterId = "after.${input.id}.${day.date.toLong()}"
                val after = window.end + 900
                if (alerted && input.id !in busySpots && afterId !in keptAfterIds && after > now + 300) {
                    alerts.add(Alert(afterId, after, input.name, wording.howDidItGo(range), Window(input.id, window.start, window.end)))
                }

                // 19:00 the evening before, on the spot's clock.
                val eve = Instant.ofEpochSecond(day.date.toLong()).atZone(input.zone).minusHours(5).toEpochSecond().toDouble()
                if (eve > now + 300) {
                    val current = eveBest[eve]
                    if (current != null && current.second.meanIndex >= window.meanIndex) continue
                    eveBest[eve] = input to window
                }
            }
        }

        for ((eve, best) in eveBest) {
            val (input, window) = best
            val range = "${wording.clock(window.start, input.zone)} – ${wording.clock(window.end, input.zone)}"
            alerts.add(Alert("eve.${eve.toLong()}", eve, wording.tomorrowTitle(), wording.tomorrowBody(input.name, window.meanIndex.roundToInt(), range), spotId = input.id))
        }
        return alerts.sortedBy { it.fireDate }
    }

    fun createChannel(context: Context) {
        val channel = NotificationChannel(channelId, context.getString(R.string.bite_alerts), NotificationManager.IMPORTANCE_DEFAULT)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun isAuthorized(context: Context): Boolean {
        val granted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return granted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun pending(context: Context, code: Int, alert: Alert?): PendingIntent {
        val intent = Intent(context, AlertReceiver::class.java).setAction("com.dautovri.bitecurve.ALERT.$code")
        if (alert != null) intent.putExtra("alert", json.encodeToString(Alert.serializer(), alert))
        return PendingIntent.getBroadcast(context, code, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private val json = Json { ignoreUnknownKeys = true }
    /** One reschedule at a time: two running at once could mix the alarms of two forecasts. */
    private val rescheduling = Mutex()
    /** Guards the alarms and the saved list of them. */
    private val lock = Any()

    fun decode(text: String): Alert? = runCatching { json.decodeFromString(Alert.serializer(), text) }.getOrNull()

    private fun scheduled(app: BiteCurveApp): List<Alert> =
        runCatching { json.decodeFromString(ListSerializer(Alert.serializer()), app.prefs.scheduledAlerts) }.getOrDefault(emptyList())

    private fun save(app: BiteCurveApp, alerts: List<Alert>) {
        app.prefs.scheduledAlerts = json.encodeToString(ListSerializer(Alert.serializer()), alerts)
    }

    /** An alarm went off: it is no longer pending. */
    fun delivered(context: Context, id: String) = synchronized(lock) {
        val app = context.applicationContext as BiteCurveApp
        save(app, scheduled(app).filterNot { it.id == id })
    }

    private fun cancelAlarms(context: Context) {
        val app = context.applicationContext as BiteCurveApp
        val alarms = context.getSystemService(AlarmManager::class.java)
        for (code in 0 until maxOf(app.prefs.pendingAlertCount, maxPending)) alarms.cancel(pending(context, code, null))
        app.prefs.pendingAlertCount = 0
    }

    /** Removes every pending alert of ours. */
    fun cancelAll(context: Context) = synchronized(lock) {
        cancelAlarms(context)
        save(context.applicationContext as BiteCurveApp, emptyList())
    }

    /**
     * Replaces the pending alerts with ones worked out from the saved forecasts.
     * Does nothing visible when alerts are off or not allowed. Returns the plan.
     */
    suspend fun reschedule(context: Context, now: Double? = null): List<Alert> = rescheduling.withLock {
        val app = context.applicationContext as BiteCurveApp
        fun allowed() = app.prefs.alertsEnabled.value && isAuthorized(context)
        if (!allowed()) {
            cancelAll(context)
            return@withLock emptyList()
        }
        val at = now ?: nowSeconds()
        val inputs = DayOutlooks.inputs(app.store.data.value.spots, app.forecasts)
        val days = DayOutlooks.compute(inputs, horizon(app.entitlements.isPro.value), at)
        val wording = object : Wording {
            override fun clock(time: Double, zone: ZoneId) = clock(context, time, zone)
            override fun startsInAnHour(range: String, index: Int) =
                context.getString(R.string.best_window_starts_in_an_hour_x_bite_index_x, range, index)
            override fun tomorrowTitle() = context.getString(R.string.tomorrow_looks_good_for_fishing)
            override fun tomorrowBody(spot: String, index: Int, range: String) =
                context.getString(R.string.x_bite_index_x_best_x, spot, index, range)
            override fun howDidItGo(range: String) = context.getString(R.string.how_did_x_go, range)
        }
        synchronized(lock) {
            // Switched off while the days were being worked out.
            if (!allowed()) {
                cancelAll(context)
                return@synchronized emptyList()
            }
            val data = app.store.data.value
            val existing = data.spots.map { it.id }.toSet()
            val busy = data.spots.filter { data.activeTripAt(it) != null }.map { it.id }.toSet()
            val kept = keptAfters(scheduled(app), existing, busy, at)
            val planned = plan(
                inputs.filter { it.id in existing }, days, app.prefs.alertThreshold.value, at, wording,
                busySpots = busy, keptAfterIds = kept.map { it.id }.toSet(),
            ).take(maxOf(0, maxPending - kept.size))
            // A new forecast that moved the window wins over the alert for the old one.
            val due = keptDue(scheduled(app), existing, at).filter { d -> planned.none { it.id == d.id } }
            val all = (kept + due + planned).sortedBy { it.fireDate }
            Log.i("BiteCurve", "scheduling ${all.size} bite alerts, first: ${all.firstOrNull()?.let { "${Instant.ofEpochSecond(it.fireDate.toLong())} ${it.title} | ${it.body}" } ?: "-"}")
            cancelAlarms(context)
            val alarms = context.getSystemService(AlarmManager::class.java)
            all.forEachIndexed { code, alert ->
                // Inexact on purpose: within a few minutes is fine an hour ahead, and it needs
                // no "alarms and reminders" permission.
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, (alert.fireDate * 1000).toLong(), pending(context, code, alert))
            }
            app.prefs.pendingAlertCount = all.size
            save(app, all)
            all
        }
    }

    /** One of the "How did it go?" actions; the intent names this app's own receiver. */
    private fun action(context: Context, action: String, label: Int, alert: Alert, window: Window, notification: Int): NotificationCompat.Action {
        val reply = action == actionMoreFish
        val intent = Intent(context, AlertActionReceiver::class.java).setAction(action)
            // Distinct per window, so one notification's actions never carry another's extras.
            .setData(Uri.fromParts("bitecurve", alert.id, null))
            .putExtra("spotId", window.spotId).putExtra("start", window.start).putExtra("end", window.end).putExtra("notification", notification)
        // A typed reply is written into the intent by Android, which needs it mutable.
        val mutability = if (reply && Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else if (reply) 0 else PendingIntent.FLAG_IMMUTABLE
        val builder = NotificationCompat.Action.Builder(0, localDigits(context.getString(label)), PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutability))
        if (reply) builder.addRemoteInput(RemoteInput.Builder(replyKey).setLabel(context.getString(R.string.fish)).build()).setAllowGeneratedReplies(false)
        return builder.build()
    }

    /** Replaces an answered "How did it go?" with what was logged (nothing when `catches` is null) for a few seconds. */
    fun confirm(context: Context, notification: Int, spotName: String?, catches: Int?) {
        if (!isAuthorized(context)) return
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_fish)
            .setContentTitle(spotName ?: context.getString(R.string.app_name))
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setTimeoutAfter(if (catches == null) 1 else confirmationMillis)
        if (catches != null) builder.setContentText(context.getString(R.string.fish_caught_x, catches))
        try {
            NotificationManagerCompat.from(context).notify(notification, builder.build())
        } catch (e: SecurityException) {
            Log.i("BiteCurve", "notification not allowed")
        }
    }

    private const val confirmationMillis = 4_000L

    fun show(context: Context, alert: Alert) {
        if (!isAuthorized(context)) return
        val notification = alert.id.hashCode()
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_fish)
            .setContentTitle(alert.title)
            .setContentText(alert.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(alert.body))
            .setContentIntent(open)
            .setAutoCancel(true)
        alert.window?.let { window ->
            builder.addAction(action(context, actionNoFish, R.string.no_fish, alert, window, notification))
                .addAction(action(context, actionOneFish, R.string.s_1_fish, alert, window, notification))
                .addAction(action(context, actionMoreFish, R.string.s_2_fish, alert, window, notification))
        }
        try {
            NotificationManagerCompat.from(context).notify(notification, builder.build())
        } catch (e: SecurityException) {
            Log.i("BiteCurve", "notification not allowed")
        }
    }
}

class AlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val alert = intent.getStringExtra("alert")?.let(BiteAlerts::decode)
            ?: run {
                // An alarm laid out by the previous version, before it was updated.
                val title = intent.getStringExtra("title") ?: return
                BiteAlerts.Alert("legacy.${intent.getIntExtra("code", 0)}", nowSeconds(), title, intent.getStringExtra("body") ?: "")
            }
        BiteAlerts.delivered(context, alert.id)
        // No "how did it go?" for a spot that is gone or has a trip running.
        alert.window?.let { window ->
            val data = (context.applicationContext as BiteCurveApp).store.data.value
            val spot = data.spots.firstOrNull { it.id == window.spotId } ?: return
            if (data.activeTripAt(spot) != null) return
        }
        BiteAlerts.show(context, alert)
    }
}

/** The "How did it go?" actions: logs the trip, also when the app was not running. */
class AlertActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as BiteCurveApp
        val spotId = intent.getStringExtra("spotId") ?: return
        val reply = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(BiteAlerts.replyKey)
        val catches = BiteAlerts.catchesFor(intent.action, reply) ?: return
        val job = TripRecorder.logWindow(app, spotId, intent.getDoubleExtra("start", 0.0), intent.getDoubleExtra("end", 0.0), catches)
        val notification = intent.getIntExtra("notification", 0)
        if (reply == null) NotificationManagerCompat.from(context).cancel(notification)
        // After a typed reply Android ignores a plain cancel and keeps the notification: it is
        // replaced by a short confirmation that takes itself away.
        else BiteAlerts.confirm(context, notification, app.store.data.value.spots.firstOrNull { it.id == spotId }?.name, catches.takeIf { job != null })
        if (job == null) return
        // On the disk before this short-lived process may end.
        app.store.flush()
        // Held while the trip's forecast is fetched, so Android does not drop the process. The
        // trip is saved already; past the time a receiver may take, it keeps the neutral estimate.
        val result = goAsync()
        app.scope.launch {
            try {
                withTimeoutOrNull(8_000) { job.join() }
            } finally {
                result.finish()
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                BiteAlerts.reschedule(context)
            } finally {
                result.finish()
            }
        }
    }
}
