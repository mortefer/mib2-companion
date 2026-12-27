package org.mib2companion.app

import android.app.Activity
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.CompanionDeviceManager
import android.companion.WifiDeviceFilter
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.wifi.ScanResult
import android.os.Build
import androidx.core.content.IntentCompat

/**
 * Android's own list of the Wi-Fi networks nearby. A scan by the app itself
 * would need the location permission; this needs only Location switched on.
 */
object WifiPick {
    fun offered(a: Activity) = a.packageManager.hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP)

    /** [show] gets the window to open; [failed] when Android has none to show. */
    fun start(a: Activity, show: (IntentSender) -> Unit, failed: () -> Unit) {
        val any = AssociationRequest.Builder().addDeviceFilter(WifiDeviceFilter.Builder().build()).build()
        val answer = object : CompanionDeviceManager.Callback() {
            @Deprecated("The newer onAssociationPending calls this one.")
            override fun onDeviceFound(window: IntentSender) = show(window)
            override fun onFailure(error: CharSequence?) = failed()
        }
        try {
            a.getSystemService(CompanionDeviceManager::class.java).associate(any, answer, null)
        } catch (_: RuntimeException) {
            failed()
        }
    }

    /** The name of the network the owner chose; empty when Android does not say. */
    @Suppress("DEPRECATION") // EXTRA_DEVICE and SSID: the only ones on Android 10 to 12.
    fun name(data: Intent?): String {
        if (data == null) return ""
        IntentCompat.getParcelableExtra(data, CompanionDeviceManager.EXTRA_DEVICE, ScanResult::class.java)?.let { return it.SSID.orEmpty() }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return ""
        val chosen = IntentCompat.getParcelableExtra(data, CompanionDeviceManager.EXTRA_ASSOCIATION, AssociationInfo::class.java) ?: return ""
        val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) chosen.associatedDevice?.wifiDevice?.SSID else null
        return device ?: chosen.displayName?.toString().orEmpty()
    }
}
