package com.nihar.convoy.core.location

import android.content.Context
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Adaptive GPS & telemetry cadence selected from device thermal state.
 * Both stationary intervals stay safely under `ConvoyConstants.PRESENCE_STALE_THRESHOLD_MS` (15 s).
 */
data class LocationCadence(
    val activeIntervalMs: Long,
    val stationaryIntervalMs: Long,
    val isEcoThermal: Boolean,
    val thermalStatusCode: Int,
)

/**
 * Pure-Kotlin thermal stepping policy matching Android `PowerManager.THERMAL_STATUS_*` codes.
 *
 * - Normal (`NONE`, `LIGHT`, `MODERATE` from cold start): `1.5s` moving / `8s` stationary.
 * - Eco (`SEVERE`, `CRITICAL`, `EMERGENCY`, `SHUTDOWN`): `3s` moving / `12s` stationary.
 * - Hysteresis: once in eco, stays throttled at `MODERATE` and only recovers at `<= LIGHT`.
 */
object ThermalPolicy {
    const val THERMAL_STATUS_NONE: Int = 0
    const val THERMAL_STATUS_LIGHT: Int = 1
    const val THERMAL_STATUS_MODERATE: Int = 2
    const val THERMAL_STATUS_SEVERE: Int = 3
    const val THERMAL_STATUS_CRITICAL: Int = 4
    const val THERMAL_STATUS_EMERGENCY: Int = 5
    const val THERMAL_STATUS_SHUTDOWN: Int = 6

    const val NORMAL_ACTIVE_INTERVAL_MS: Long = 1_500L
    const val NORMAL_STATIONARY_INTERVAL_MS: Long = 8_000L
    const val ECO_ACTIVE_INTERVAL_MS: Long = 3_000L
    const val ECO_STATIONARY_INTERVAL_MS: Long = 12_000L

    val NORMAL_CADENCE: LocationCadence = LocationCadence(
        activeIntervalMs = NORMAL_ACTIVE_INTERVAL_MS,
        stationaryIntervalMs = NORMAL_STATIONARY_INTERVAL_MS,
        isEcoThermal = false,
        thermalStatusCode = THERMAL_STATUS_NONE,
    )

    fun resolveCadence(statusCode: Int, currentlyEco: Boolean): LocationCadence {
        val enterEco = statusCode >= THERMAL_STATUS_SEVERE
        val stayEco = currentlyEco && statusCode > THERMAL_STATUS_LIGHT
        val isEco = enterEco || stayEco
        return if (isEco) {
            LocationCadence(
                activeIntervalMs = ECO_ACTIVE_INTERVAL_MS,
                stationaryIntervalMs = ECO_STATIONARY_INTERVAL_MS,
                isEcoThermal = true,
                thermalStatusCode = statusCode,
            )
        } else {
            LocationCadence(
                activeIntervalMs = NORMAL_ACTIVE_INTERVAL_MS,
                stationaryIntervalMs = NORMAL_STATIONARY_INTERVAL_MS,
                isEcoThermal = false,
                thermalStatusCode = statusCode,
            )
        }
    }
}

/**
 * Monitors `PowerManager` thermal status on API 29+ (`ThermalStatusListener`) and exposes
 * the active [LocationCadence]. On API 26-28, remains safely on the normal cadence.
 */
class ThermalMonitor(
    context: Context,
) {
    private val appContext: Context = context.applicationContext
    private val powerManager: PowerManager? =
        appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager

    private val _cadence = MutableStateFlow(ThermalPolicy.NORMAL_CADENCE)
    val cadence: StateFlow<LocationCadence> = _cadence.asStateFlow()

    private var listener: PowerManager.OnThermalStatusChangedListener? = null
    private var started = false

    @Synchronized
    fun start() {
        if (started) return
        started = true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val pm = powerManager ?: return

        updateStatus(pm.currentThermalStatus)

        val statusListener = PowerManager.OnThermalStatusChangedListener { status ->
            updateStatus(status)
        }
        listener = statusListener
        pm.addThermalStatusListener(appContext.mainExecutor, statusListener)
    }

    @Synchronized
    fun stop() {
        if (!started) return
        started = false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val pm = powerManager ?: return
        val existing = listener ?: return
        pm.removeThermalStatusListener(existing)
        listener = null
    }

    internal fun updateStatus(statusCode: Int) {
        _cadence.value = ThermalPolicy.resolveCadence(
            statusCode = statusCode,
            currentlyEco = _cadence.value.isEcoThermal,
        )
    }
}
