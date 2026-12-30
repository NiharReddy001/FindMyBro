package com.nihar.convoy.feature.lobby

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * Non-blocking battery optimization & OEM background-killer helper for Indian/global riding devices.
 */
object OemBatteryHelper {
    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return true
        return powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun manufacturerHint(manufacturer: String = Build.MANUFACTURER): String {
        val normalized = manufacturer.lowercase()
        return when {
            normalized.contains("xiaomi") || normalized.contains("redmi") || normalized.contains("poco") ->
                "MIUI/HyperOS kills background GPS. Set Battery Saver to No restrictions & enable Autostart."
            normalized.contains("oneplus") ->
                "OxygenOS may throttle screen-off tracking. Set Battery usage to Don't optimize."
            normalized.contains("oppo") || normalized.contains("realme") ->
                "ColorOS/Realme UI suspends background GPS. Allow background activity & Auto-launch."
            normalized.contains("vivo") || normalized.contains("iqoo") ->
                "Funtouch/OriginOS restricts GPS. Set High background power usage to Allowed."
            normalized.contains("samsung") ->
                "One UI puts apps to sleep. Set Battery to Unrestricted so GPS stays live."
            normalized.contains("huawei") || normalized.contains("honor") ->
                "EMUI/MagicOS kills idle apps. Disable Manage automatically for FindMyBro."
            else ->
                "Allow unrestricted battery usage so live GPS stays active with the screen off."
        }
    }

    fun openBatteryOptimizationSettings(context: Context) {
        val listIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val started = runCatching {
            context.startActivity(listIntent)
            true
        }.getOrDefault(false)
        if (!started) {
            openAppDetailsSettings(context)
        }
    }

    fun openAppDetailsSettings(context: Context) {
        val detailsIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        runCatching { context.startActivity(detailsIntent) }
    }
}
