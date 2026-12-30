package com.nihar.convoy

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.Configuration
import android.graphics.Color
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.nihar.convoy.core.audio.ConvoyAudioCueManager
import com.nihar.convoy.core.location.LocationForegroundService
import com.nihar.convoy.core.model.ConvoyTransport
import com.nihar.convoy.core.model.RoomSession
import com.nihar.convoy.data.transport.FakeConvoyTransport
import com.nihar.convoy.data.transport.OkHttpWebSocketTransport
import com.nihar.convoy.feature.hud.HudScreen
import com.nihar.convoy.feature.hud.HudViewModel
import com.nihar.convoy.feature.lobby.LobbyAction
import com.nihar.convoy.feature.lobby.LobbyScreen
import com.nihar.convoy.feature.lobby.LobbyUiState
import com.nihar.convoy.feature.lobby.LobbyViewModel
import com.nihar.convoy.feature.lobby.PendingLobbyAction
import com.nihar.convoy.feature.lobby.hasLocationPermission
import com.nihar.convoy.ui.theme.ConvoyTheme
import com.nihar.convoy.ui.theme.LocalIsDarkTheme
import com.nihar.convoy.ui.theme.MapThemeMode
import com.nihar.convoy.ui.theme.ThemePreferenceStore
import com.nihar.convoy.ui.theme.resolveIsDarkTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Activity-scoped session coordinator surviving configuration changes.
 * Owns the active [ConvoyTransport] and [ConvoyAudioCueManager] across Lobby -> HUD transitions.
 */
class ConvoyAppViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val audioCueManager = ConvoyAudioCueManager(application)
    val themePreferenceStore = ThemePreferenceStore(application)

    private val _activeSession = MutableStateFlow<ActiveConvoySession?>(null)
    val activeSession: StateFlow<ActiveConvoySession?> = _activeSession.asStateFlow()

    var activeTransport: ConvoyTransport? = null
        private set

    fun savedCallsign(): String = prefs.getString(KEY_CALLSIGN, "").orEmpty()

    fun savedDemoMode(): Boolean = prefs.getBoolean(KEY_DEMO_MODE, false)

    fun savedServerUrl(): String =
        prefs.getString(KEY_SERVER_URL, LobbyUiState.DEFAULT_SERVER_URL)
            .orEmpty()
            .ifBlank { LobbyUiState.DEFAULT_SERVER_URL }

    fun persistPreferences(callsign: String, demoMode: Boolean, serverUrl: String) {
        prefs.edit()
            .putString(KEY_CALLSIGN, callsign)
            .putBoolean(KEY_DEMO_MODE, demoMode)
            .putString(KEY_SERVER_URL, serverUrl)
            .apply()
    }

    fun startSession(
        pending: PendingLobbyAction,
        hasLocationPermission: Boolean,
        lobbyViewModel: LobbyViewModel,
        onStarted: (ActiveConvoySession) -> Unit,
    ) {
        lobbyViewModel.setSubmitting(true)
        viewModelScope.launch {
            val coldStartJob = if (!pending.demoMode) {
                launch {
                    delay(COLD_START_HINT_DELAY_MS)
                    lobbyViewModel.setWakingServer(true)
                }
            } else {
                null
            }
            try {
                activeTransport?.disconnect()

                val transport: ConvoyTransport = if (pending.demoMode) {
                    FakeConvoyTransport()
                } else {
                    OkHttpWebSocketTransport(baseUrl = pending.serverUrl)
                }

                val sessionResult = when (pending.action) {
                    LobbyAction.CREATE -> transport.createRoom(pending.callsign)
                    LobbyAction.JOIN -> transport.joinRoom(
                        roomCode = pending.roomCode.orEmpty(),
                        callsign = pending.callsign,
                    )
                }

                val session = sessionResult.getOrElse { err ->
                    runCatching { transport.disconnect() }
                    lobbyViewModel.showError(err.message ?: "Unable to connect to convoy room.")
                    return@launch
                }

                val connectResult = transport.connect(session)
                if (connectResult.isFailure) {
                    val err = connectResult.exceptionOrNull()
                    runCatching { transport.disconnect() }
                    lobbyViewModel.showError(err?.message ?: "Failed to open convoy stream.")
                    return@launch
                }

                activeTransport = transport
                lobbyViewModel.setSubmitting(false)
                val active = ActiveConvoySession(
                    session = session,
                    isDemoMode = pending.demoMode,
                    hasLocationPermission = hasLocationPermission,
                )
                _activeSession.value = active
                onStarted(active)
            } finally {
                coldStartJob?.cancel()
            }
        }
    }

    fun clearActiveSession() {
        val prev = activeTransport
        activeTransport = null
        _activeSession.value = null
        if (prev != null) {
            viewModelScope.launch { runCatching { prev.disconnect() } }
        }
    }

    fun readBatteryPercent(): Int? {
        val bm = getApplication<Application>().getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            ?: return null
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return pct.takeIf { it in 0..100 }
    }

    override fun onCleared() {
        audioCueManager.release()
        activeTransport?.let { transport ->
            // Non-blocking cleanup; process exit handles final socket teardown if needed.
            viewModelScope.launch { runCatching { transport.disconnect() } }
        }
        super.onCleared()
    }

    companion object {
        private const val PREFS_NAME = "convoy_prefs"
        private const val KEY_CALLSIGN = "callsign"
        private const val KEY_DEMO_MODE = "demo_mode"
        private const val KEY_SERVER_URL = "server_url"
        private const val COLD_START_HINT_DELAY_MS = 3_000L
    }
}

data class ActiveConvoySession(
    val session: RoomSession,
    val isDemoMode: Boolean,
    val hasLocationPermission: Boolean,
)

class MainActivity : ComponentActivity() {
    private lateinit var appViewModel: ConvoyAppViewModel
    private lateinit var lobbyViewModel: LobbyViewModel

    private val boundService = MutableStateFlow<LocationForegroundService?>(null)
    private var isServiceBound = false

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val localBinder = service as? LocationForegroundService.LocalBinder
            boundService.value = localBinder?.service
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            boundService.value = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        appViewModel = ViewModelProvider(this)[ConvoyAppViewModel::class.java]
        val systemInDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val initialIsDark = resolveIsDarkTheme(
            mode = appViewModel.themePreferenceStore.themeMode.value,
            isSystemInDarkTheme = systemInDark,
        )
        val initialBarStyle = if (initialIsDark) {
            SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        }
        enableEdgeToEdge(
            statusBarStyle = initialBarStyle,
            navigationBarStyle = initialBarStyle,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }

        val lobbyFactory = LobbyViewModel.Factory(
            initialCallsign = appViewModel.savedCallsign(),
            initialDemoMode = appViewModel.savedDemoMode(),
            initialServerUrl = appViewModel.savedServerUrl(),
            onPersistPreferences = appViewModel::persistPreferences,
        )
        lobbyViewModel = ViewModelProvider(this, lobbyFactory)[LobbyViewModel::class.java]

        setContent {
            val themeMode by appViewModel.themePreferenceStore.themeMode.collectAsState()

            ConvoyTheme(themeMode = themeMode) {
                val isDarkTheme = LocalIsDarkTheme.current
                val view = LocalView.current
                if (!view.isInEditMode) {
                    SideEffect {
                        val controller = WindowInsetsControllerCompat(window, view)
                        controller.isAppearanceLightStatusBars = !isDarkTheme
                        controller.isAppearanceLightNavigationBars = !isDarkTheme
                    }
                }

                val active by appViewModel.activeSession.collectAsState()
                val locationService by boundService.collectAsState()

                val currentActive = active
                val transport = appViewModel.activeTransport
                val isHudVisible = currentActive != null && transport != null

                // Keep screen awake only while actively displaying the handlebar HUD.
                DisposableEffect(isHudVisible) {
                    if (isHudVisible) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                    onDispose {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }

                if (currentActive == null || transport == null) {
                    LobbyScreen(
                        viewModel = lobbyViewModel,
                        themeMode = themeMode,
                        onThemeModeChange = appViewModel.themePreferenceStore::setThemeMode,
                        onExecuteAction = { pending, hasLocation ->
                            appViewModel.startSession(
                                pending = pending,
                                hasLocationPermission = hasLocation,
                                lobbyViewModel = lobbyViewModel,
                                onStarted = { started ->
                                    if (started.hasLocationPermission) {
                                        startAndBindLocationService(started.session.roomCode)
                                    }
                                },
                            )
                        },
                    )
                } else {
                    val hudKey = "hud:${currentActive.session.roomCode}:${currentActive.session.riderId}"
                    val hudViewModel = remember(hudKey) {
                        val factory = HudViewModel.Factory(
                            transport = transport,
                            audioCueManager = appViewModel.audioCueManager,
                            isDemoMode = currentActive.isDemoMode,
                            hasLocationPermission = currentActive.hasLocationPermission,
                            batteryProvider = {
                                locationService?.readBatteryPercent()
                                    ?: appViewModel.readBatteryPercent()
                            },
                            onLeaveCompleted = {
                                stopAndUnbindLocationService()
                                appViewModel.clearActiveSession()
                            },
                        )
                        ViewModelProvider(this@MainActivity, factory)[hudKey, HudViewModel::class.java]
                    }

                    // Pipe filtered GPS fixes & thermal cadence from the foreground service into HUD + transport.
                    LaunchedEffect(locationService, hudViewModel) {
                        val service = locationService ?: return@LaunchedEffect
                        service.tracker.fixes.collect { fix ->
                            hudViewModel.onLocationFix(fix)
                        }
                    }
                    LaunchedEffect(locationService, hudViewModel) {
                        val service = locationService ?: return@LaunchedEffect
                        service.tracker.cadence.collect { cadence ->
                            hudViewModel.onThermalCadenceChanged(cadence)
                        }
                    }
                    // Keep the ongoing foreground notification live count in sync.
                    LaunchedEffect(locationService, hudViewModel, currentActive.session.roomCode) {
                        val service = locationService ?: return@LaunchedEffect
                        hudViewModel.uiState
                            .map { it.liveRiderCount }
                            .distinctUntilChanged()
                            .collect { liveCount ->
                                if (service.tracker.isTracking.value) {
                                    startService(
                                        LocationForegroundService.updateNotificationIntent(
                                            context = this@MainActivity,
                                            roomCode = currentActive.session.roomCode,
                                            liveRiderCount = liveCount,
                                        ),
                                    )
                                }
                            }
                    }

                    HudScreen(
                        viewModel = hudViewModel,
                        themeMode = themeMode,
                        isDarkTheme = isDarkTheme,
                        onToggleTheme = {
                            appViewModel.themePreferenceStore.setThemeMode(
                                if (isDarkTheme) MapThemeMode.LIGHT else MapThemeMode.DARK,
                            )
                        },
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val active = appViewModel.activeSession.value ?: return
        if (active.hasLocationPermission && hasLocationPermission(this)) {
            bindLocationServiceOnly()
        }
    }

    override fun onStop() {
        unbindLocationServiceOnly()
        super.onStop()
    }

    private fun startAndBindLocationService(roomCode: String) {
        if (!hasLocationPermission(this)) return
        val startIntent = LocationForegroundService.startIntent(
            context = this,
            roomCode = roomCode,
        )
        runCatching {
            ContextCompat.startForegroundService(this, startIntent)
        }
        bindLocationServiceOnly()
    }

    private fun bindLocationServiceOnly() {
        if (isServiceBound) return
        val bindIntent = Intent(this, LocationForegroundService::class.java)
        isServiceBound = runCatching {
            bindService(bindIntent, serviceConnection, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
    }

    private fun unbindLocationServiceOnly() {
        if (!isServiceBound) return
        isServiceBound = false
        boundService.value = null
        runCatching { unbindService(serviceConnection) }
    }

    private fun stopAndUnbindLocationService() {
        unbindLocationServiceOnly()
        runCatching {
            startService(LocationForegroundService.stopIntent(this))
        }
    }
}
