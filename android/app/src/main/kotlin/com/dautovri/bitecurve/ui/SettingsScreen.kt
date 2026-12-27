package com.dautovri.bitecurve.ui

import androidx.lifecycle.compose.LifecycleResumeEffect
import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dautovri.bitecurve.R
import com.dautovri.bitecurve.alerts.BiteAlerts
import com.dautovri.bitecurve.billing.Entitlements
import com.android.billingclient.api.ProductDetails
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.heightIn
import com.dautovri.bitecurve.data.TripSharing
import kotlinx.coroutines.launch
import java.time.Period
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onPaywall: (PaywallContext) -> Unit, onHowItWorks: () -> Unit) {
    val app = app()
    val context = LocalContext.current
    val colors = Theme.colors
    val isPro by app.entitlements.isPro.collectAsStateWithLifecycle()
    val hasSubscription by app.entitlements.hasSubscription.collectAsStateWithLifecycle()
    val unlimitedSpots by app.entitlements.hasUnlimitedSpots.collectAsStateWithLifecycle()
    val alertsWanted by app.prefs.alertsEnabled.collectAsStateWithLifecycle()
    // Blocked in Android's settings since: nothing would come, so the switch does not claim it.
    var alertsAllowed by remember { mutableStateOf(BiteAlerts.isAuthorized(context)) }
    LifecycleResumeEffect(Unit) {
        alertsAllowed = BiteAlerts.isAuthorized(context)
        onPauseOrDispose { }
    }
    val alertsOn = alertsWanted && alertsAllowed
    val threshold by app.prefs.alertThreshold.collectAsStateWithLifecycle()
    val lastPrefetch by app.forecasts.lastPrefetch.collectAsStateWithLifecycle()
    /** Android refused notifications: the switch goes back off and the footer says where to allow them. */
    var alertsDenied by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var downloadResult by remember { mutableStateOf<String?>(null) }
    val data by app.store.data.collectAsStateWithLifecycle()
    val sharingOn by app.prefs.sharingEnabled.collectAsStateWithLifecycle()
    val deletingShared by app.sharing.deleting.collectAsStateWithLifecycle()
    val deleteFailed by app.sharing.deleteFailed.collectAsStateWithLifecycle()

    val turnOnAlerts = rememberTurnOnAlerts { on -> alertsDenied = !on; alertsAllowed = BiteAlerts.isAuthorized(context) }

    Scaffold(
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.close)) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = Theme.readableWidth).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(Theme.gap)) {
                if (isPro) {
                    BiteCard {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(Icons.Filled.Verified, null, tint = colors.accent)
                                Text(stringResource(R.string.pro_is_active), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = colors.primaryText)
                            }
                            // Google Play is where a subscription is changed or cancelled; a lifetime purchase has nothing to manage.
                            if (hasSubscription) {
                                Hairline()
                                LinkRow(stringResource(R.string.manage_subscription)) { open(context, Legal.manageSubscription) }
                            }
                        }
                    }
                } else {
                    ProBannerCard { onPaywall(PaywallContext.GENERAL) }
                    if (unlimitedSpots) {
                        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Filled.Verified, null, Modifier.size(18.dp), tint = colors.accent)
                            Text(stringResource(R.string.unlimited_spots_unlocked), style = MaterialTheme.typography.bodyMedium, color = colors.primaryText)
                        }
                    }
                }

                Section(
                    footer = stringResource(if (alertsDenied || (alertsWanted && !alertsAllowed)) R.string.notifications_are_off_for_bitecurve_allow_them_i else R.string.a_notification_an_hour_before_a_good_window_at_o),
                ) {
                    SwitchRow(stringResource(R.string.bite_alerts), alertsOn) { on ->
                        if (!on) {
                            app.prefs.setAlertsEnabled(false)
                            BiteAlerts.cancelAll(app)
                        } else {
                            turnOnAlerts()
                        }
                    }
                    if (alertsOn) {
                        Hairline()
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.alert_me_for), Modifier.weight(1f), color = colors.primaryText)
                            val options = listOf(50.0 to localDigits(stringResource(R.string.above_average_50)), 65.0 to localDigits(stringResource(R.string.strong_bite_65)))
                            MenuPicker(stringResource(R.string.alert_me_for), options.first { it.first == if (threshold < 60) 50.0 else 65.0 }.second, options) { picked ->
                                app.prefs.setAlertThreshold(picked)
                                app.scope.launch { BiteAlerts.reschedule(app) }
                            }
                        }
                        // Free alerts cover today and tomorrow.
                        if (!isPro) {
                            Hairline()
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPaywall(PaywallContext.ALERTS) }.padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(localDigits(stringResource(R.string.alerts_up_to_7_days_ahead)), Modifier.weight(1f), color = colors.primaryText)
                                Text(stringResource(R.string.bitecurve_pro), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.accent)
                                Icon(Icons.Filled.Lock, null, Modifier.size(16.dp), tint = colors.accent)
                            }
                        }
                    }
                }

                // Phones without a barometer see nothing of this.
                if (app.pressureSampler.isAvailable) {
                    val livePressure by app.prefs.livePressure.collectAsStateWithLifecycle()
                    val station by app.pressureSampler.latestHPa.collectAsStateWithLifecycle()
                    Section(footer = stringResource(R.string.samples_are_stored_on_this_device_only_while_the)) {
                        SwitchRow(stringResource(R.string.live_pressure_from_my_phone), livePressure) { app.prefs.setLivePressure(it) }
                        val hPa = station
                        if (livePressure && hPa != null) {
                            Hairline()
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.station_pressure), Modifier.weight(1f), color = colors.primaryText)
                                Text(stationPressure(hPa), color = colors.secondaryText)
                            }
                        }
                    }
                }

                val shared = TripSharing.sharedCount(data.trips)
                Section(
                    footer = localDigits(stringResource(R.string.off_unless_you_switch_it_on_helps_tune_the_forec)) + " " + stringResource(R.string.trips_already_in_your_log_are_sent_too),
                ) {
                    SwitchRow(stringResource(R.string.share_my_catches), sharingOn, enabled = !deletingShared) { on ->
                        app.prefs.setSharingEnabled(on)
                        if (on) app.scope.launch { app.sharing.sendPending() }
                    }
                    // An id means something may have reached the server, even when the log no longer
                    // holds those trips: it has to stay deletable.
                    if (sharingOn || deletingShared || shared > 0 || app.prefs.sharingAngler != null) {
                        Hairline()
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.trips_shared), Modifier.weight(1f), color = colors.primaryText)
                            Text(localDigits("$shared"), color = colors.secondaryText)
                        }
                        Hairline()
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = !deletingShared) {
                                // In the app's scope: leaving Settings must not stop the deletion.
                                app.scope.launch { app.sharing.deleteShared() }
                            }.heightIn(min = 40.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (deletingShared) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text(stringResource(R.string.delete_what_i_shared), color = if (deletingShared) colors.secondaryText else MaterialTheme.colorScheme.error)
                        }
                    }
                }
                if (deleteFailed) {
                    AlertDialog(
                        onDismissRequest = { app.sharing.dismissFailure() },
                        text = { Text(stringResource(R.string.could_not_reach_the_server_nothing_was_deleted)) },
                        confirmButton = { TextButton({ app.sharing.dismissFailure() }) { Text(stringResource(R.string.ok)) } },
                    )
                }

                Section(
                    header = stringResource(R.string.offline),
                    footer = localDigits(stringResource(R.string.forecasts_for_your_spots_are_saved_on_this_devic)),
                ) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = !downloading) {
                            downloading = true
                            // In the app's scope: leaving Settings must not stop the download.
                            app.scope.launch {
                                val (saved, total) = app.refresh()
                                downloadResult = context.getString(R.string.saved_x_of_x_spots, saved, total)
                                downloading = false
                            }
                        }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (downloading) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text(stringResource(R.string.downloading), color = colors.secondaryText)
                        } else {
                            Icon(Icons.Filled.Download, null, tint = colors.accent)
                            Text(stringResource(R.string.download_forecasts_for_all_spots), color = colors.accent)
                        }
                    }
                    downloadResult?.let { Text(it, color = colors.secondaryText) }
                    if (lastPrefetch > 0) Text(stringResource(R.string.last_download_x, relative(lastPrefetch)), color = colors.secondaryText)
                }

                Section {
                    LinkRow(stringResource(R.string.how_the_score_works), onHowItWorks)
                }

                if (SisterApp.isEnabled) {
                    Section(header = stringResource(R.string.more_from_the_developer), padding = 0.dp) {
                        HoubyPromoCard(onOpen = {
                            // Seen here, so the one-time card on a spot stays away.
                            app.prefs.setHoubyPromoDone()
                            SisterApp.openListing(context)
                        })
                    }
                }

                Section {
                    LinkRow(stringResource(R.string.rate_bitecurve)) { StoreLinks.rate(context) }
                    Hairline()
                    LinkRow(stringResource(R.string.send_feedback)) { StoreLinks.sendFeedback(context) }
                    Hairline()
                    // A Play promo code unlocks Pro like a purchase; it is picked up when the app comes forward again.
                    LinkRow(stringResource(R.string.redeem_offer_code)) { open(context, StoreLinks.redeem) }
                }

                Section {
                    LinkRow(stringResource(R.string.support)) { open(context, Legal.support) }
                    Hairline()
                    LinkRow(stringResource(R.string.privacy_policy)) { open(context, Legal.privacy) }
                    Hairline()
                    LinkRow(stringResource(R.string.terms_of_use)) { open(context, Legal.terms) }
                    Hairline()
                    // A purchase made on another phone, or before a reinstall.
                    LinkRow(stringResource(R.string.restore_purchases)) { app.entitlements.restore(context) }
                }
            }
        }
    }
}

@Composable
private fun Section(header: String? = null, footer: String? = null, padding: Dp = Theme.cardPadding, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (header != null) CardHeader(header)
        BiteCard(padding = padding) { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { content() } }
        if (footer != null) Text(footer, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = Theme.colors.secondaryText)
    }
}

/** The whole row switches, and a screen reader hears the label with the switch. */
@Composable
private fun SwitchRow(title: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, Modifier.weight(1f), color = Theme.colors.primaryText)
        Switch(checked, null, enabled = enabled)
    }
}

@Composable
private fun LinkRow(title: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), color = Theme.colors.primaryText)
        Icon(Icons.Filled.ChevronRight, null, tint = Theme.colors.secondaryText)
    }
}

@Composable
private fun ProBannerCard(onSeePlans: () -> Unit) {
    val colors = Theme.colors
    val shape = RoundedCornerShape(Theme.cardRadius)
    Column(
        Modifier.fillMaxWidth().background(colors.deepWater, shape).border(1.dp, colors.stroke, shape).padding(Theme.cardPadding),
        verticalArrangement = Arrangement.spacedBy(Theme.gap),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FishIcon(Modifier.size(24.dp), Color(0xFF2DD4BF))
            Text(stringResource(R.string.bitecurve_pro), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color.White)
        }
        Text(localDigits(stringResource(R.string.hourly_bite_curve_tide_curve_expected_catch_tune)), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.85f))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (icon in listOf(Icons.AutoMirrored.Filled.ShowChart, Icons.Filled.Waves, FishGlyph, Icons.Filled.CalendarMonth)) {
                Box(Modifier.size(36.dp).background(Color.White.copy(alpha = 0.1f), RoundedCornerShape(Theme.wellRadius)), contentAlignment = Alignment.Center) {
                    Icon(icon, null, Modifier.size(18.dp), tint = Color(0xFF2DD4BF))
                }
            }
        }
        Button(onSeePlans, Modifier.fillMaxWidth()) { Text(stringResource(R.string.see_pro_plans), fontWeight = FontWeight.SemiBold) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HowItWorksScreen(onBack: () -> Unit) {
    val colors = Theme.colors
    Scaffold(
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.how_the_score_works)) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.close)) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = Theme.readableWidth).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(Theme.gap)) {
                Section { Text(localDigits(stringResource(R.string.the_bite_index_combines_light_water_temperature)), color = colors.primaryText) }
                Section(header = stringResource(R.string.what_the_evidence_supports)) {
                    Text(stringResource(R.string.low_light_at_dawn_and_dusk_suitable_water_temper), color = colors.primaryText)
                    Hairline()
                    Text(stringResource(R.string.barometric_pressure_is_used_only_as_a_sign_of_pa), color = colors.primaryText)
                    Hairline()
                    Text(stringResource(R.string.solunar_tables_failed_to_predict_trout_catch_rat), color = colors.primaryText)
                }
                Section(header = stringResource(R.string.weights)) {
                    Text(stringResource(R.string.the_starting_weights_are_estimates_your_trip_log), color = colors.primaryText)
                }
                // Where the fish of a place come from; the licence asks for the credit.
                Section(header = stringResource(R.string.fish)) {
                    Text("GBIF.org (CC0, CC BY 4.0) · Natural Earth", color = colors.secondaryText)
                }
            }
        }
    }
}
