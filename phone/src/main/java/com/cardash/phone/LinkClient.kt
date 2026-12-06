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
import com.cardash.link.ParkRules
import com.cardash.link.Pos
import com.cardash.link.PosMsg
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

    /**
     * Only Wi-Fi and the phone's own hotspot are searched. A mobile-data interface can carry a private-looking
     * address too, and its neighbours are strangers on the carrier's network.
     */
    fun wifiLike(name: String) = Regex("^(wlan|swlan|ap|softap|wl|wifi)[a-z_]*\\d*$").matches(name.lowercase())

    /** How long to wait before looking again: quick while the app is on screen, slow and battery-friendly behind it. */
    fun retryMs(onScreen: Boolean) = if (onScreen) 4_000L else 30_000L

    /** Behind the screen the whole network is tried at most this often; in between only the addresses already known. */
    const val SWEEP_MS = 120_000L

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
    /** Whether [note] is good news; decides its mark on screen. */
    var noteGood by mutableStateOf(true); private set
    fun say(text: String, good: Boolean = true) { noteGood = good; note = text }
    /** Testing only: an address to try first. */
    var manualHost: String? = null
    /** The tablet's latest position while the link is up; null when it has sent none. */
    var live by mutableStateOf<Pos?>(null); private set
    /** What the tablet is playing, while linked. Never kept: it is only true this minute. */
    var playing by mutableStateOf<com.cardash.link.NowPlaying?>(null); private set
    /** Where Otto's navigation is headed and when it expects to arrive, while linked and a route is under way. */
    var route by mutableStateOf<com.cardash.link.RouteNow?>(null); private set
    private fun myName() = Store.myName.trim().ifBlank { Build.MODEL ?: "Phone" }
    /** Tells the tablet this phone's name again, after it was changed. */
    fun rename() { val ch = channel ?: return; scope.launch { runCatching { ch.send(Msg.hello(myName(), "phone")) } } }
    /** Otto's video channels and call list as the tablet has them, while linked. Not kept on the phone. */
    var channels by mutableStateOf(listOf<com.cardash.link.Chan>()); private set
    var people by mutableStateOf(listOf<com.cardash.link.Callee>()); private set
    fun sendChannels(list: List<com.cardash.link.Chan>) = sendNow(com.cardash.link.ListRules.setChannels(com.cardash.link.LinkRules.newId(), list))
    fun sendPeople(list: List<com.cardash.link.Callee>) = sendNow(com.cardash.link.ListRules.setPeople(com.cardash.link.LinkRules.newId(), list))
    /** Adds a job of the owner's own to a vehicle's list on the tablet, or takes one off. Only while linked. */
    fun addJob(car: String, name: String, miles: Int, months: Int) = sendNow(com.cardash.link.JobRules.addMsg(com.cardash.link.LinkRules.newId(), car, name, miles, months))
    fun removeJob(car: String, key: String) = sendNow(com.cardash.link.JobRules.delMsg(com.cardash.link.LinkRules.newId(), car, key))
    private fun sendNow(text: String) {
        val ch = channel ?: return say("Link to Otto to change the list.", good = false)
        scope.launch { runCatching { ch.send(text) }.onFailure { say("That did not reach Otto.", good = false) } }
    }
    /** Asks the tablet to take one entry out of its service log. Only while linked: it is not kept for later. */
    fun undoService(car: String, key: String, at: Long) {
        val ch = channel ?: return say("Link to Otto to remove an entry.", good = false)
        scope.launch { runCatching { ch.send(com.cardash.link.SvcRules.undo(com.cardash.link.SvcUndo(com.cardash.link.LinkRules.newId(), car, key, at))) }.onFailure { say("That did not reach Otto.", good = false) } }
    }
    /** How each of Otto's service keys stands on the tablet, while linked. Never the keys. */
    var keys by mutableStateOf(listOf<com.cardash.link.KeyState>()); private set
    /** Sends a service key to the tablet, once. It is not kept on this phone. */
    fun sendKey(kind: String, raw: String) {
        val ch = channel ?: return say("Not linked to Otto just now.", good = false)
        val text = com.cardash.link.KeySetup.send(com.cardash.link.LinkRules.newId(), kind, raw) ?: return say("That is not a key Otto can use.", good = false)
        scope.launch { runCatching { ch.send(text) }.onFailure { say("That did not reach Otto.", good = false) } }
    }
    /** Asks the tablet to put a settings copy back. The tablet changes nothing until the driver agrees there. */
    fun restore(b: com.cardash.link.Backup) {
        val ch = channel ?: return say("Not linked to Otto just now.", good = false)
        scope.launch { runCatching { ch.send(com.cardash.link.BackupRules.restore(com.cardash.link.LinkRules.newId(), b)) }.onFailure { say("That did not reach Otto.", good = false) } }
    }
    /** Presses one of the remote's buttons on the tablet. Nothing happens when the link is down. */
    fun remote(act: String) { val ch = channel ?: return; scope.launch { runCatching { ch.send(com.cardash.link.Remote.act(act)) } } }
    private val seen = ArrayList<Pos>()
    /** Who wants the link up: the screen, the background service, or both. It runs while anyone does. */
    private val holders = HashSet<String>()
    private var lastSweep = 0L
    private val onScreen get() = "screen" in holders

    @Volatile private var appCtx: Context? = null
    @Synchronized fun hold(ctx: Context, who: String) { appCtx = ctx.applicationContext; holders.add(who); start(ctx) }
    @Synchronized fun release(who: String) { holders.remove(who); if (holders.isEmpty()) stop() }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var channel: LinkChannel? = null
    /** The open connection, kept so that stopping can close it: a blocked read does not notice a cancelled job. */
    @Volatile private var socket: Socket? = null
    @Volatile private var announced: String? = null
    private var nsd: NsdManager? = null
    private var listener: NsdManager.DiscoveryListener? = null
    private var lock: WifiManager.MulticastLock? = null

    private fun start(ctx: Context) {
        if (job?.isActive == true) return
        if (!Store.paired) { state = State.NOT_PAIRED; return }
        state = State.SEARCHING
        discover(ctx.applicationContext)
        job = scope.launch {
            while (isActive && Store.paired) {
                runCatching { session() }.onFailure { if (it is LinkException) { Log.i("OttoPhone", "link refused: ${it.message}"); say("A device answered but is not your Otto: ${it.message}.", good = false) } }
                channel = null
                if (Store.paired) state = State.SEARCHING
                // look again at once when the screen asks; otherwise wait, in short steps so that opening the app is not held up
                val until = System.currentTimeMillis() + FindRules.retryMs(onScreen)
                while (isActive && System.currentTimeMillis() < until && !(onScreen && System.currentTimeMillis() > until - FindRules.retryMs(false) + FindRules.retryMs(true))) delay(1000)
            }
        }
    }

    /** Ends the link whoever holds it: for unpairing and pairing afresh. Holders must ask again. */
    @Synchronized fun reset() { holders.clear(); stop() }

    private fun stop() {
        job?.cancel(); job = null; channel = null
        runCatching { socket?.close() }; socket = null
        runCatching { listener?.let { nsd?.stopServiceDiscovery(it) } }; listener = null
        runCatching { lock?.release() }; lock = null
        state = if (Store.paired) State.SEARCHING else State.NOT_PAIRED
    }

    /** Sends whatever is waiting, if the link is up. Safe to call at any time. */
    fun flush() {
        val ch = channel ?: return
        scope.launch { runCatching { Store.queue.toList().forEach { ch.send(Msg.dest(it)) }; Store.svcQueue.toList().forEach { ch.send(com.cardash.link.SnapMsg.done(it)) }; Store.tripOut?.let { ch.send(Msg.trip(it)) } } }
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
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && FindRules.wifiLike(it.name) }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }
    }.getOrDefault(emptyList())

    private fun open(host: String, timeoutMs: Int): Socket? = runCatching {
        Socket().apply { connect(InetSocketAddress(host, LinkRules.PORT), timeoutMs) }
    }.getOrNull()

    /** The first address that accepts a connection on Otto's port: a named one, the announced one, then the neighbours. */
    private suspend fun find(): Socket? {
        listOfNotNull(manualHost, announced, Store.lastHost).distinct().forEach { h -> open(h, 2500)?.let { return it } }
        val now = System.currentTimeMillis()
        if (!onScreen && now - lastSweep < FindRules.SWEEP_MS) return null
        lastSweep = now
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
            ch.send(Msg.hello(myName(), "phone"))
            // back at the truck: the note, photo and meter timer of the stop that just ended are done with
            if (com.cardash.link.ParkRules.finished(Store.extrasAt, System.currentTimeMillis())) { Store.clearExtras(); appCtx?.let { Meter.cancel(it) } }
            channel = ch; state = State.CONNECTED
            (s.inetAddress?.hostAddress)?.takeIf { it != "127.0.0.1" }?.let { Store.saveHost(it) }
            synchronized(seen) { seen.clear() }
            Store.queue.toList().forEach { ch.send(Msg.dest(it)) }
            s.soTimeout = 45000
            val pinger = scope.launch { while (isActive) { delay(15000); runCatching { ch.send(Msg.ping()) }.onFailure { runCatching { s.close() } } } }
            try {
                while (true) {
                    val text = ch.receive() ?: break
                    val m = Msg.parse(text) ?: continue
                    when (m.optString("t")) {
                        "garage" -> { Store.saveSnap(text, System.currentTimeMillis()); appCtx?.let { OttoWidget.refresh(it) } }
                        "ack" -> { Store.done(m.optString("id")); say(m.optString("text").take(200), good = m.optBoolean("ok", true)) }
                        "ping" -> ch.send(Msg.pong())
                        // only the paired tablet's own copy is kept, and never by a guest
                        "backup" -> if (!Store.guest) com.cardash.link.BackupRules.read(m)?.takeIf { it.from == Store.tabletId }?.let { Store.keepBackup(it) }
                        "lists" -> com.cardash.link.ListRules.readState(m)?.let { (c, p) -> channels = c; people = p }
                        "keys" -> com.cardash.link.KeySetup.readState(m)?.let { keys = it }
                        "now" -> playing = com.cardash.link.Remote.readNow(m)
                        "route" -> route = com.cardash.link.EtaRules.readRoute(m)
                        "role" -> com.cardash.link.GuestRules.readRole(m)?.let { Store.setRole(it); appCtx?.let { c -> OttoWidget.refresh(c) } }
                        "pos" -> PosMsg.read(m, System.currentTimeMillis())?.let { p -> live = p; synchronized(seen) { seen.add(p); if (seen.size > 400) seen.removeAt(0) } }
                    }
                }
            } finally {
                pinger.cancel()
                // The link is gone: the truck is where it last said it was, if that fix was still, sharp and recent.
                val all = synchronized(seen) { seen.toList().also { seen.clear() } }
                live = null; playing = null; route = null; keys = emptyList(); channels = emptyList(); people = emptyList()
                if (Store.paired) Store.savePark(ParkRules.after(Store.parked, all, System.currentTimeMillis()))
            }
        }
    }
}
