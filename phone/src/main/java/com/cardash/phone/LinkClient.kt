package com.cardash.phone

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.cardash.link.LinkChannel
import com.cardash.link.LinkException
import com.cardash.link.LinkHandshake
import com.cardash.link.LinkRules
import com.cardash.link.Msg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

/** Where on the local network to look for the tablet, worked out without Android so it can be tested. */
object FindRules {
    /** The other addresses of a home-sized network this phone is on: a.b.c.1 to a.b.c.254, without the phone's own. */
    fun neighbours(own: String): List<String> {
        val p = own.split('.').mapNotNull { it.toIntOrNull() }
        if (p.size != 4 || p.any { it !in 0..255 }) return emptyList()
        val local = p[0] == 10 || (p[0] == 172 && p[1] in 16..31) || (p[0] == 192 && p[1] == 168)
        if (!local) return emptyList() // never knock on doors outside a private network
        return (1..254).filter { it != p[3] }.map { "${p[0]}.${p[1]}.${p[2]}.$it" }
    }

    /** The name the tablet announces itself under. */
    fun serviceName(tabletId: String) = "Otto-$tabletId"
}

/**
 * Keeps one encrypted connection to the paired tablet while the app is open. The tablet is found by its network
 * announcement, or failing that by trying the other addresses of the local network; whoever answers still has to
 * prove it holds the pairing secret before anything is sent to it.
 */
object LinkClient {
    enum class State { NOT_PAIRED, SEARCHING, CONNECTED }
    var state by mutableStateOf(State.NOT_PAIRED); private set
    /** The tablet's last answer, or what went wrong, in one sentence. */
    var note by mutableStateOf<String?>(null)
    /** Testing only: an address to try first. */
    var manualHost: String? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var channel: LinkChannel? = null
    /** The open connection, kept so that stopping can close it: a blocked read does not notice a cancelled job. */
    @Volatile private var socket: Socket? = null
    @Volatile private var announced: String? = null
    private var nsd: NsdManager? = null
    private var listener: NsdManager.DiscoveryListener? = null
    private var lock: WifiManager.MulticastLock? = null

    fun start(ctx: Context) {
        if (job?.isActive == true) return
        if (!Store.paired) { state = State.NOT_PAIRED; return }
        state = State.SEARCHING
        discover(ctx.applicationContext)
        job = scope.launch {
            while (isActive && Store.paired) {
                runCatching { session() }.onFailure { if (it is LinkException) { Log.i("OttoPhone", "link refused: ${it.message}"); note = "A device answered but is not your Otto: ${it.message}." } }
                channel = null
                if (Store.paired) state = State.SEARCHING
                delay(4000)
            }
        }
    }

    fun stop() {
        job?.cancel(); job = null; channel = null
        runCatching { socket?.close() }; socket = null
        runCatching { listener?.let { nsd?.stopServiceDiscovery(it) } }; listener = null
        runCatching { lock?.release() }; lock = null
        state = if (Store.paired) State.SEARCHING else State.NOT_PAIRED
    }

    /** Sends whatever is waiting, if the link is up. Safe to call at any time. */
    fun flush() {
        val ch = channel ?: return
        scope.launch { runCatching { Store.queue.toList().forEach { ch.send(Msg.dest(it)) } } }
    }

    private fun discover(ctx: Context) {
        val want = FindRules.serviceName(Store.tabletId ?: return)
        runCatching {
            lock = (ctx.getSystemService(Context.WIFI_SERVICE) as WifiManager).createMulticastLock("otto").apply { setReferenceCounted(false); acquire() }
            val m = ctx.getSystemService(Context.NSD_SERVICE) as NsdManager
            nsd = m
            val l = object : NsdManager.DiscoveryListener {
                override fun onServiceFound(s: NsdServiceInfo) {
                    if (s.serviceName != want) return
                    @Suppress("DEPRECATION") m.resolveService(s, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(s: NsdServiceInfo, code: Int) {}
                        override fun onServiceResolved(s: NsdServiceInfo) { @Suppress("DEPRECATION") announced = s.host?.hostAddress }
                    })
                }
                override fun onServiceLost(s: NsdServiceInfo) { if (s.serviceName == want) announced = null }
                override fun onDiscoveryStarted(t: String) {}
                override fun onDiscoveryStopped(t: String) {}
                override fun onStartDiscoveryFailed(t: String, code: Int) {}
                override fun onStopDiscoveryFailed(t: String, code: Int) {}
            }
            listener = l
            m.discoverServices(LinkRules.SERVICE, NsdManager.PROTOCOL_DNS_SD, l)
        }
    }

    private fun ownAddresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }
    }.getOrDefault(emptyList())

    private fun open(host: String, timeoutMs: Int): Socket? = runCatching {
        Socket().apply { connect(InetSocketAddress(host, LinkRules.PORT), timeoutMs) }
    }.getOrNull()

    /** The first address that accepts a connection on Otto's port: a named one, the announced one, then the neighbours. */
    private suspend fun find(): Socket? {
        listOfNotNull(manualHost, announced).forEach { h -> open(h, 2500)?.let { return it } }
        val hosts = ownAddresses().flatMap { FindRules.neighbours(it) }.distinct()
        if (hosts.isEmpty()) return null
        return coroutineScope { hosts.map { h -> async { open(h, 700) } }.awaitAll() }.let { all -> all.filterNotNull().also { it.drop(1).forEach { s -> runCatching { s.close() } } }.firstOrNull() }
    }

    private suspend fun session() {
        val secret = Store.secret ?: return
        val sock = find() ?: return
        socket = sock
        sock.use { s ->
            s.soTimeout = 8000
            val ch = LinkHandshake.phone(s.getInputStream(), s.getOutputStream(), Store.phoneId, secret)
            ch.send(Msg.hello(Build.MODEL ?: "Phone", "phone"))
            channel = ch; state = State.CONNECTED
            Store.queue.toList().forEach { ch.send(Msg.dest(it)) }
            s.soTimeout = 45000
            val pinger = scope.launch { while (isActive) { delay(15000); runCatching { ch.send(Msg.ping()) }.onFailure { runCatching { s.close() } } } }
            try {
                while (true) {
                    val m = Msg.parse(ch.receive() ?: break) ?: continue
                    when (m.optString("t")) {
                        "ack" -> { Store.done(m.optString("id")); note = m.optString("text").take(200) }
                        "ping" -> ch.send(Msg.pong())
                    }
                }
            } finally { pinger.cancel() }
        }
    }
}
