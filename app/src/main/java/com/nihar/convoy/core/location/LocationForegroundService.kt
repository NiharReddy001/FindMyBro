package com.nihar.convoy.core.location

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.nihar.convoy.MainActivity
import com.nihar.convoy.core.model.GeoMath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Foreground location service (`foregroundServiceType="location"`) keeping GPS telemetry alive
 * during screen-off or backgrounded convoy rides with a low-noise live notification.
 */
class LocationForegroundService : Service() {
    inner class LocalBinder : Binder() {
        val service: LocationForegroundService
            get() = this@LocationForegroundService
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var tracker: FusedLocationTracker
        private set

    private var activeRoomCode: String? = null
    private var liveRiderCount: Int? = null
    private var isObserverStarted = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        tracker = FusedLocationTracker(context = this, scope = serviceScope)
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopTrackingAndSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE_NOTIFICATION -> {
                activeRoomCode = intent.getStringExtra(EXTRA_ROOM_CODE) ?: activeRoomCode
                if (intent.hasExtra(EXTRA_LIVE_RIDER_COUNT)) {
                    liveRiderCount = intent.getIntExtra(EXTRA_LIVE_RIDER_COUNT, 0)
                }
                if (tracker.isTracking.value) {
                    updateNotification(tracker.latestFix.value, tracker.cadence.value)
                }
                return START_STICKY
            }
            else -> {
                activeRoomCode = intent?.getStringExtra(EXTRA_ROOM_CODE) ?: activeRoomCode
                if (intent?.hasExtra(EXTRA_LIVE_RIDER_COUNT) == true) {
                    liveRiderCount = intent.getIntExtra(EXTRA_LIVE_RIDER_COUNT, 0)
                }
                val initialNotification = buildNotification(
                    fix = tracker.latestFix.value,
                    cadence = tracker.cadence.value,
                )
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        startForeground(
                            NOTIFICATION_ID,
                            initialNotification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
                        )
                    } else {
                        startForeground(NOTIFICATION_ID, initialNotification)
                    }
                } catch (_: SecurityException) {
                    stopSelf()
                    return START_NOT_STICKY
                }

                if (!tracker.start()) {
                    stopTrackingAndSelf()
                    return START_NOT_STICKY
                }

                startNotificationObserver()
                return START_STICKY
            }
        }
    }

    override fun onDestroy() {
        tracker.stop()
        serviceScope.cancel()
        super.onDestroy()
    }

    fun readBatteryPercent(): Int? {
        val batteryManager = getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return null
        val pct = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return pct.takeIf { it in 0..100 }
    }

    private fun startNotificationObserver() {
        if (isObserverStarted) return
        isObserverStarted = true
        serviceScope.launch {
            combine(tracker.latestFix, tracker.cadence) { fix, cadence ->
                fix to cadence
            }.collect { (fix, cadence) ->
                if (tracker.isTracking.value) {
                    updateNotification(fix, cadence)
                }
            }
        }
    }

    private fun stopTrackingAndSelf() {
        tracker.stop()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun updateNotification(fix: FilteredLocation?, cadence: LocationCadence) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(fix, cadence))
    }

    private fun buildNotification(
        fix: FilteredLocation?,
        cadence: LocationCadence,
    ): Notification {
        val title = activeRoomCode?.let { "Convoy $it active" } ?: "Convoy tracking active"
        val parts = buildList {
            liveRiderCount?.let { add("$it live") }
            fix?.let {
                val speedKmh = GeoMath.speedMpsToKmh(it.speedMps).toInt()
                add("$speedKmh km/h")
            }
            val cadenceLabel = if (cadence.isEcoThermal) {
                "ECO ${cadence.activeIntervalMs / 1_000L}s"
            } else {
                "${cadence.activeIntervalMs / 1_000.0}s"
            }
            add(cadenceLabel)
        }
        val contentText = parts.joinToString(" • ").ifEmpty { "Waiting for GPS fix" }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, LocationForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(title)
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPendingIntent)
            .addAction(0, "Stop", stopPendingIntent)
            .build()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Convoy Location Tracking",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Keeps live GPS telemetry running during active convoy rides."
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID: String = "convoy_location_tracking"
        const val NOTIFICATION_ID: Int = 1001

        const val ACTION_START: String = "com.nihar.convoy.action.START_TRACKING"
        const val ACTION_UPDATE_NOTIFICATION: String = "com.nihar.convoy.action.UPDATE_NOTIFICATION"
        const val ACTION_STOP: String = "com.nihar.convoy.action.STOP_TRACKING"

        const val EXTRA_ROOM_CODE: String = "extra_room_code"
        const val EXTRA_LIVE_RIDER_COUNT: String = "extra_live_rider_count"

        fun startIntent(
            context: Context,
            roomCode: String? = null,
            liveRiderCount: Int? = null,
        ): Intent = Intent(context, LocationForegroundService::class.java).apply {
            action = ACTION_START
            if (roomCode != null) putExtra(EXTRA_ROOM_CODE, roomCode)
            if (liveRiderCount != null) putExtra(EXTRA_LIVE_RIDER_COUNT, liveRiderCount)
        }

        fun updateNotificationIntent(
            context: Context,
            roomCode: String? = null,
            liveRiderCount: Int? = null,
        ): Intent = Intent(context, LocationForegroundService::class.java).apply {
            action = ACTION_UPDATE_NOTIFICATION
            if (roomCode != null) putExtra(EXTRA_ROOM_CODE, roomCode)
            if (liveRiderCount != null) putExtra(EXTRA_LIVE_RIDER_COUNT, liveRiderCount)
        }

        fun stopIntent(context: Context): Intent =
            Intent(context, LocationForegroundService::class.java).apply {
                action = ACTION_STOP
            }
    }
}
