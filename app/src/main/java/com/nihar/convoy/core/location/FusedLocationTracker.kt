package com.nihar.convoy.core.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.nihar.convoy.core.model.RiderTelemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Coordinates [FusedLocationProviderClient], [GpsFilter], and [ThermalMonitor] to emit
 * jitter-free, thermally throttled location fixes.
 */
class FusedLocationTracker(
    context: Context,
    private val gpsFilter: GpsFilter = GpsFilter(),
    private val thermalMonitor: ThermalMonitor = ThermalMonitor(context),
    private val client: FusedLocationProviderClient = LocationServices.getFusedLocationProviderClient(context),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val appContext: Context = context.applicationContext

    private val _isTracking = MutableStateFlow(false)
    val isTracking: StateFlow<Boolean> = _isTracking.asStateFlow()

    private val _latestFix = MutableStateFlow<FilteredLocation?>(null)
    val latestFix: StateFlow<FilteredLocation?> = _latestFix.asStateFlow()

    private val _fixes = MutableSharedFlow<FilteredLocation>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val fixes: SharedFlow<FilteredLocation> = _fixes.asSharedFlow()

    val cadence: StateFlow<LocationCadence> = thermalMonitor.cadence

    private var cadenceObserverJob: Job? = null
    private var lastAppliedCadence: LocationCadence? = null
    private var lastEmittedAtMs: Long? = null

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            for (location in result.locations) {
                processLocation(location)
            }
        }
    }

    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun start(): Boolean {
        if (_isTracking.value) return true
        if (!hasLocationPermission()) {
            Log.w(TAG, "Cannot start tracking: location permission missing")
            return false
        }

        gpsFilter.reset()
        lastEmittedAtMs = null
        thermalMonitor.start()

        val initialCadence = thermalMonitor.cadence.value
        if (!registerUpdates(initialCadence)) {
            thermalMonitor.stop()
            return false
        }

        _isTracking.value = true
        cadenceObserverJob = scope.launch {
            thermalMonitor.cadence.collect { nextCadence ->
                if (_isTracking.value &&
                    (nextCadence.activeIntervalMs != lastAppliedCadence?.activeIntervalMs ||
                        nextCadence.stationaryIntervalMs != lastAppliedCadence?.stationaryIntervalMs)
                ) {
                    registerUpdates(nextCadence)
                }
            }
        }
        return true
    }

    fun stop() {
        if (!_isTracking.value) return
        _isTracking.value = false
        cadenceObserverJob?.cancel()
        cadenceObserverJob = null
        lastAppliedCadence = null
        lastEmittedAtMs = null
        runCatching { client.removeLocationUpdates(locationCallback) }
        thermalMonitor.stop()
    }

    @SuppressLint("MissingPermission")
    private fun registerUpdates(targetCadence: LocationCadence): Boolean {
        if (!hasLocationPermission()) return false
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, targetCadence.activeIntervalMs)
            .setMinUpdateIntervalMillis(targetCadence.activeIntervalMs)
            .setWaitForAccurateLocation(false)
            .build()

        return try {
            client.removeLocationUpdates(locationCallback)
            client.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
            lastAppliedCadence = targetCadence
            Log.i(
                TAG,
                "Location cadence set: active=${targetCadence.activeIntervalMs}ms " +
                    "stationary=${targetCadence.stationaryIntervalMs}ms eco=${targetCadence.isEcoThermal}",
            )
            true
        } catch (se: SecurityException) {
            Log.w(TAG, "SecurityException requesting location updates", se)
            false
        }
    }

    private fun processLocation(location: Location) {
        val raw = RawLocationFix(
            lat = location.latitude,
            lng = location.longitude,
            accuracyMeters = if (location.hasAccuracy()) location.accuracy else Float.POSITIVE_INFINITY,
            speedMps = if (location.hasSpeed()) location.speed.toDouble() else 0.0,
            bearingDeg = if (location.hasBearing()) location.bearing.toDouble() else null,
            timestampMs = if (location.time > 0L) location.time else clock(),
        )

        val currentCadence = thermalMonitor.cadence.value
        when (val filtered = gpsFilter.filter(raw)) {
            is GpsFilterResult.Accepted -> {
                emitFix(filtered.fix)
            }
            is GpsFilterResult.Held -> {
                val lastSent = lastEmittedAtMs
                if (lastSent == null || filtered.fix.timestampMs - lastSent >= currentCadence.stationaryIntervalMs) {
                    emitFix(filtered.fix)
                }
            }
            is GpsFilterResult.Rejected -> {
                Log.d(TAG, "Dropped GPS fix: ${filtered.reason}")
            }
        }
    }

    private fun emitFix(fix: FilteredLocation) {
        lastEmittedAtMs = fix.timestampMs
        _latestFix.value = fix
        _fixes.tryEmit(fix)
    }

    companion object {
        private const val TAG = "FusedLocationTracker"
    }
}

/**
 * Maps a [FilteredLocation] into the shared Stage 0 [RiderTelemetry] wire/domain model.
 */
fun FilteredLocation.toRiderTelemetry(
    riderId: String,
    callsign: String,
    batteryPercent: Int? = null,
    isEcoThermal: Boolean = false,
): RiderTelemetry = RiderTelemetry(
    riderId = riderId,
    callsign = callsign,
    lat = lat,
    lng = lng,
    speedMps = speedMps,
    bearingDeg = bearingDeg,
    accuracyMeters = accuracyMeters,
    batteryPercent = batteryPercent?.coerceIn(0, 100),
    isEcoThermal = isEcoThermal,
    timestampMs = timestampMs,
)
