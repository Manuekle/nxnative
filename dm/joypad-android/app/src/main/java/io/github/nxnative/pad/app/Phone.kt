package io.github.nxnative.pad.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import io.github.nxnative.pad.link.LinkPlatform

/** What the app asks of the phone it runs on. */
class Phone(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())

    /** The name its owner gave it, or its model. */
    val name: String = runCatching { Settings.Global.getString(context.contentResolver, "device_name") }.getOrNull()?.ifBlank { null } ?: Build.MODEL ?: "Android"

    /** The clock the sensors stamp their samples with. */
    val platform = LinkPlatform(SystemClock::elapsedRealtimeNanos, { main.post(it) }, { socket ->
        // On a Wi-Fi without internet the phone sends everything over its mobile network, and no Mac is there
        val manager = context.getSystemService(ConnectivityManager::class.java)
        fun local(n: android.net.Network?) = manager?.getNetworkCapabilities(n)?.let {
            it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        } ?: false
        if (manager != null && !local(manager.activeNetwork)) {
            @Suppress("DEPRECATION")
            manager.allNetworks.firstOrNull(::local)?.let { runCatching { it.bindSocket(socket) } }
        }
    })

    /** Android 17 asks before an app may reach the local network. */
    val networkPermission: String? = if (Build.VERSION.SDK_INT >= 37) Manifest.permission.ACCESS_LOCAL_NETWORK else null

    fun mayUseNetwork() = networkPermission == null || context.checkSelfPermission(networkPermission) == PackageManager.PERMISSION_GRANTED

    /** Keeps the Wi-Fi from dozing between packets while a game is played: without it a press may wait 100 ms and more. */
    private val fastWifi = context.getSystemService(WifiManager::class.java)?.createWifiLock(
        if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF, "nxpad",
    )?.apply { setReferenceCounted(false) }

    fun setFastWifi(on: Boolean) {
        runCatching { if (on) fastWifi?.acquire() else fastWifi?.release() }
    }
}
