package io.github.nxnative.pad.link

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.nxnative.pad.model.tr
import java.net.Inet4Address
import java.net.InetAddress

/** Finds games that offer an NX Pad receiver on the local network (Bonjour `_nxpad._udp`). Used on the main thread. */
class HostBrowser(context: Context, private val allowed: () -> Boolean) {
    data class Host(
        val endpoint: Endpoint,
        /** The Bonjour service name, usually the Mac's name. */
        val name: String,
        /** The game, from the TXT record's `game` key. */
        val title: String?,
        /** The Mac's ID (`mac`), which a pairing is kept by; null for a host of protocol 1, which knows no pairing. */
        val macID: Long?,
        /** The Mac's name (`host`). */
        val macName: String?,
        /** The game's title ID (`tid`), which the phone remembers its games by. */
        val titleID: String?,
    ) {
        val id get() = name
        /** The game, as the phone remembers it. */
        val gameKey get() = titleID ?: title ?: name
        val displayTitle get() = title ?: name

        companion object {
            fun of(name: String, address: InetAddress, port: Int, txt: Map<String, ByteArray?>): Host {
                fun text(key: String) = txt[key]?.toString(Charsets.UTF_8)?.ifEmpty { null }
                return Host(
                    Endpoint(address.hostAddress.orEmpty(), port), name, text("game"),
                    text("mac")?.let { runCatching { java.lang.Long.parseUnsignedLong(it, 16) }.getOrNull() }?.takeIf { it != 0L },
                    text("host"), text("tid")?.takeIf { it != "0000000000000000" },
                )
            }
        }
    }

    var hosts by mutableStateOf(emptyList<Host>())
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    /** Every change of the list. */
    var onChange: ((List<Host>) -> Unit)? = null

    private val nsd: NsdManager? = context.getSystemService(NsdManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var search: Search? = null

    fun start() {
        if (search != null || nsd == null) return
        if (!allowed()) {
            problem = tr("Allow Local Network access for NX Pad in Settings to find games.")
            return
        }
        problem = null
        search = Search(nsd).also { it.start() }
    }

    fun stop() {
        search?.stop()
        search = null
        update(emptyMap())
    }

    internal fun update(found: Map<String, Host>) {
        val new = found.values.sortedBy { it.displayTitle.lowercase() }
        if (new == hosts) return
        hosts = new
        onChange?.invoke(new)
    }

    /** One browse, from start to stop: what comes in after that is not taken. */
    private inner class Search(private val nsd: NsdManager) : NsdManager.DiscoveryListener {
        private val found = mutableMapOf<String, Host>()
        /** The names on the network now, whether their address is known or not. */
        private val listed = mutableSetOf<String>()
        /** Names whose address is still to be asked for, one at a time (Android 13 and older). */
        private val asking = ArrayDeque<NsdServiceInfo>()
        private val watching = mutableMapOf<String, Any>()

        fun start() = nsd.discoverServices(Wire.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, this)

        fun stop() {
            runCatching { nsd.stopServiceDiscovery(this) }
            if (Build.VERSION.SDK_INT >= 34) watching.values.forEach { unwatch(it) }
            watching.clear()
        }

        private fun here(f: () -> Unit) = main.post { if (search === this) f() }.let {}

        override fun onDiscoveryStarted(type: String) = Unit
        override fun onDiscoveryStopped(type: String) = Unit
        override fun onStopDiscoveryFailed(type: String, error: Int) = Unit

        override fun onStartDiscoveryFailed(type: String, error: Int) = here {
            problem = tr("This phone cannot look for games now (error %lld).", error)
            search = null
            main.postDelayed({ this@HostBrowser.start() }, 2000)   // Wi-Fi back, access granted just now
        }

        override fun onServiceFound(info: NsdServiceInfo) = here {
            listed += info.serviceName
            lookUp(info)
        }

        override fun onServiceLost(info: NsdServiceInfo) = here {
            listed -= info.serviceName
            if (Build.VERSION.SDK_INT >= 34) watching.remove(info.serviceName)?.let(::unwatch)
            lost(info.serviceName)
        }

        private fun lookUp(info: NsdServiceInfo) {
            if (Build.VERSION.SDK_INT >= 34) return watch(info)
            asking.addLast(info)
            if (asking.size == 1) ask()
        }

        /**
         * Android would not look the address up, as it does while it still has another at work (the one from before the app was away):
         * once more in a moment, for as long as the game is there. Nothing else would bring it to the list.
         */
        private fun again(info: NsdServiceInfo) {
            main.postDelayed({ if (search === this && info.serviceName in listed && info.serviceName !in found) lookUp(info) }, 1000)
        }

        private fun take(info: NsdServiceInfo, addresses: List<InetAddress>) {
            if (info.serviceName !in listed) return   // it closed while its address was looked up
            val address = addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull() ?: return
            found[info.serviceName] = Host.of(info.serviceName, address, info.port, info.attributes)
            update(found)
        }

        private fun lost(name: String) {
            if (found.remove(name) != null) update(found)
        }

        @RequiresApi(34)
        private fun watch(info: NsdServiceInfo) {
            if (info.serviceName in watching) return
            val callback = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(error: Int) = here {
                    watching.remove(info.serviceName)
                    again(info)
                }
                override fun onServiceUpdated(new: NsdServiceInfo) = here { take(new, new.hostAddresses) }
                override fun onServiceLost() = here { lost(info.serviceName) }
                override fun onServiceInfoCallbackUnregistered() = Unit
            }
            watching[info.serviceName] = callback
            nsd.registerServiceInfoCallback(info, { it.run() }, callback)
        }

        @RequiresApi(34)
        private fun unwatch(callback: Any) {
            runCatching { nsd.unregisterServiceInfoCallback(callback as NsdManager.ServiceInfoCallback) }
        }

        @Suppress("DEPRECATION")
        private fun ask() {
            val info = asking.firstOrNull() ?: return
            fun next() = here {
                asking.removeFirstOrNull()
                ask()
            }
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(failed: NsdServiceInfo, error: Int) {
                    here { again(info) }
                    next()
                }
                override fun onServiceResolved(new: NsdServiceInfo) {
                    here { take(new, listOfNotNull(new.host)) }
                    next()
                }
            })
        }
    }
}
