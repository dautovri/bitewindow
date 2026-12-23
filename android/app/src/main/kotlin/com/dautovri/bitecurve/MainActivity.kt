package com.dautovri.bitecurve

import androidx.compose.runtime.toMutableStateList
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.listSaver
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dautovri.bitecurve.alerts.BiteAlerts
import com.dautovri.bitecurve.data.nowSeconds
import com.dautovri.bitecurve.ui.BiteTheme
import com.dautovri.bitecurve.core.Species
import com.dautovri.bitecurve.ui.FishGuideScreen
import com.dautovri.bitecurve.ui.ForecastScreen
import com.dautovri.bitecurve.ui.HowItWorksScreen
import com.dautovri.bitecurve.ui.LogScreen
import com.dautovri.bitecurve.ui.MapRequest
import com.dautovri.bitecurve.ui.MapScreen
import com.dautovri.bitecurve.ui.PaywallContext
import com.dautovri.bitecurve.ui.PaywallDialog
import com.dautovri.bitecurve.ui.PlannerScreen
import com.dautovri.bitecurve.ui.SettingsScreen
import com.dautovri.bitecurve.ui.SpotDetailScreen
import com.dautovri.bitecurve.ui.Theme
import com.dautovri.bitecurve.ui.TrialOfferEffect
import com.dautovri.bitecurve.ui.WelcomeChoice
import com.dautovri.bitecurve.ui.WelcomeScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** The last change is on the disk before Android may close the app. */
    override fun onStop() {
        super.onStop()
        (application as BiteCurveApp).store.flush()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as BiteCurveApp
        // One launch per fresh start, not per rotation or process restore.
        if (savedInstanceState == null) app.prefs.recordLaunch()
        if (BuildConfig.DEBUG) DebugFlags.apply(app, intent)
        setContent {
            BiteTheme {
                val scale = if (BuildConfig.DEBUG) DebugFlags.fontScale else null
                if (scale == null) Root()
                else CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) { Root() }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (BuildConfig.DEBUG) DebugFlags.apply(application as BiteCurveApp, intent)
    }
}

// Tabs as on iPhone: Map, Spots, Journal. The planner opens from Spots; settings from the gear on every tab.
private const val mapTab = 0
private const val spotsTab = 1
private const val logTab = 2

/** A screen pushed over the tabs. */
private sealed interface Pushed {
    data class Detail(val spotId: String, val day: Double?) : Pushed
    data object Settings : Pushed
    data object Planner : Pushed
    data object HowItWorks : Pushed
    data class Guide(val species: String?) : Pushed
}

private val stackSaver = listSaver<SnapshotStateList<Pushed>, String>(
    save = { stack ->
        stack.map {
            when (it) {
                is Pushed.Detail -> "detail|${it.spotId}|${it.day ?: ""}"
                Pushed.Settings -> "settings"
                Pushed.Planner -> "planner"
                Pushed.HowItWorks -> "how"
                is Pushed.Guide -> "guide|${it.species ?: ""}"
            }
        }
    },
    restore = { saved ->
        saved.mapNotNull { text ->
            val parts = text.split('|')
            when (parts[0]) {
                "detail" -> Pushed.Detail(parts[1], parts[2].toDoubleOrNull())
                "settings" -> Pushed.Settings
                "planner" -> Pushed.Planner
                "how" -> Pushed.HowItWorks
                "guide" -> Pushed.Guide(parts[1].ifEmpty { null })
                else -> null
            }
        }.toMutableStateList()
    },
)

@Composable
private fun Root() {
    val app = com.dautovri.bitecurve.ui.app()
    val colors = Theme.colors
    var tab by rememberSaveable { mutableIntStateOf(mapTab) }
    // All of this survives a rotation, a switch to dark mode and the app being closed by Android.
    val stack = rememberSaveable(saver = stackSaver) { mutableStateListOf() }
    /** Keeps each tab as it was left (the map where it was) while another tab or a screen is in front. */
    val tabStates = rememberSaveableStateHolder()
    var paywall by rememberSaveable { mutableStateOf<PaywallContext?>(null) }
    var mapRequest by rememberSaveable { mutableStateOf<MapRequest?>(null) }
    val didOnboard by app.prefs.didOnboard.collectAsStateWithLifecycle()
    var showWelcome by remember { mutableStateOf(false) }

    // A first launch with nothing saved gets the welcome screen; anyone who already has
    // spots never sees it.
    LaunchedEffect(Unit) {
        if (!app.prefs.didOnboard.value) {
            if (app.store.data.value.spots.isEmpty() && !DebugFlags.skipWelcome) showWelcome = true else app.prefs.setDidOnboard(true)
        }
    }
    // Refresh saved forecasts whenever the app comes forward, at most hourly.
    LifecycleResumeEffect(Unit) {
        app.scope.launch {
            if (nowSeconds() - app.forecasts.lastPrefetch.value > 3600) app.refresh()
            // No download due, but time has passed: lay the alerts out again from now.
            else {
                BiteAlerts.reschedule(app)
                app.widgets.update()
            }
        }
        app.scope.launch { app.entitlements.refresh() }
        // Trips that could not be sent earlier (no signal at the water) go now.
        app.scope.launch { app.sharing.sendPending() }
        onPauseOrDispose { }
    }

    BackHandler(stack.isNotEmpty()) { stack.removeAt(stack.lastIndex) }

    val data by app.store.data.collectAsStateWithLifecycle()
    TrialOfferEffect(data.spots.size, listInFront = !(showWelcome && !didOnboard) && tab == spotsTab && stack.isEmpty() && paywall == null) {
        paywall = PaywallContext.GENERAL
    }

    if (showWelcome && !didOnboard) {
        WelcomeScreen { choice ->
            // The trial is offered once, after the first forecast has been seen.
            app.prefs.offerTrialAfterFirstSpot = true
            app.prefs.setDidOnboard(true)
            showWelcome = false
            when (choice) {
                WelcomeChoice.LOCATE -> { mapRequest = MapRequest.LOCATE; tab = mapTab }
                WelcomeChoice.SEARCH -> { mapRequest = MapRequest.SEARCH; tab = mapTab }
                WelcomeChoice.SKIP -> {}
            }
        }
        return
    }

    val top = stack.lastOrNull()
    Box(Modifier.fillMaxSize()) {
        when (top) {
            is Pushed.Detail -> SpotDetailScreen(
                top.spotId, top.day, onBack = { stack.remove(top) }, onPaywall = { paywall = it },
                // The running trip lives on the Log tab.
                onTripStarted = { stack.clear(); tab = logTab },
            )
            Pushed.Planner -> PlannerScreen(onBack = { stack.remove(top) }, onOpen = { spot, day -> stack.add(Pushed.Detail(spot.id, day)) }, onPaywall = { paywall = it })
            Pushed.Settings -> SettingsScreen(onBack = { stack.remove(top) }, onPaywall = { paywall = it }, onHowItWorks = { stack.add(Pushed.HowItWorks) })
            Pushed.HowItWorks -> HowItWorksScreen { stack.remove(top) }
            // The guide is drawn over the tabs below, so the map keeps its open card and position.
            is Pushed.Guide, null -> Box(
                Modifier.fillMaxSize().then(if (top != null) Modifier.clearAndSetSemantics {} else Modifier),
            ) { Scaffold(
                containerColor = colors.background,
                bottomBar = {
                    NavigationBar(containerColor = colors.card) {
                        val tabs = listOf(
                            R.string.map to Icons.Filled.Map, R.string.spots to Icons.AutoMirrored.Filled.List,
                            R.string.journal to Icons.AutoMirrored.Filled.MenuBook,
                        )
                        tabs.forEachIndexed { i, (title, icon) ->
                            NavigationBarItem(
                                selected = tab == i, onClick = { tab = i },
                                icon = { Icon(icon, null) }, label = { Text(stringResource(title), maxLines = 1) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = colors.accent, selectedTextColor = colors.accent, indicatorColor = colors.accent.copy(alpha = 0.16f),
                                    unselectedIconColor = colors.secondaryText, unselectedTextColor = colors.secondaryText,
                                ),
                            )
                        }
                    }
                },
            ) { padding ->
                // The tab bar already covers the system bar at the bottom; the screens inside must not pad for it again.
                // In landscape the system bar (and a camera cutout) is at a side: keep the header buttons clear of it.
                Box(
                    Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                        .consumeWindowInsets(WindowInsets.navigationBars),
                ) {
                    tabStates.SaveableStateProvider(tab) { when (tab) {
                        mapTab -> MapScreen(
                            mapRequest, onRequestHandled = { mapRequest = null },
                            // The first spot: straight to its forecast, curve and all.
                            onOpenSpot = { spot -> tab = spotsTab; stack.add(Pushed.Detail(spot.id, null)) },
                            onPaywall = { paywall = it },
                            onSettings = { stack.add(Pushed.Settings) },
                            onGuide = { stack.add(Pushed.Guide(it.raw)) },
                        )
                        spotsTab -> ForecastScreen(
                            onAddSpot = { tab = mapTab }, onOpen = { stack.add(Pushed.Detail(it.id, null)) },
                            onPlanner = { stack.add(Pushed.Planner) }, onSettings = { stack.add(Pushed.Settings) },
                            onGuide = { stack.add(Pushed.Guide(null)) },
                        )
                        else -> LogScreen(onPaywall = { paywall = it }, onSettings = { stack.add(Pushed.Settings) }, onGuide = { stack.add(Pushed.Guide(null)) })
                    } }
                }
            } }
        }
        if (top is Pushed.Guide) {
            // Takes every touch, so nothing reaches the map underneath.
            Box(Modifier.fillMaxSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }) {
                FishGuideScreen(Species.fromRaw(top.species)) { stack.remove(top) }
            }
        }
    }
    paywall?.let { context -> PaywallDialog(context) { paywall = null } }
}
