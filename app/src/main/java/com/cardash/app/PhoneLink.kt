package com.cardash.app

import android.content.Context
import android.content.SharedPreferences
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cardash.link.Dest
import com.cardash.link.LinkException
import com.cardash.link.LinkHandshake
import com.cardash.link.LinkRules
import com.cardash.link.Msg
import com.cardash.link.PosMsg
import com.cardash.link.Garage
import com.cardash.link.Snap
import com.cardash.link.SnapLog
import com.cardash.link.SvcDone
import com.cardash.link.SnapDrive
import com.cardash.link.SnapFill
import com.cardash.link.SnapMsg
import com.cardash.link.SnapNote
import com.cardash.link.SnapService
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyStore
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.concurrent.thread

/** The plain decisions of the phone link, kept apart from Android so they can be tested. */
object PhoneRules {
    /** [guestUntil] is when a guest pairing ends, by the clock; 0 for a phone paired in full. */
    class Phone(val id: String, val name: String, val secret: ByteArray, val guestUntil: Long = 0)

    /** Phones still paired: a guest whose day is over is dropped. */
    fun live(phones: List<Phone>, now: Long): List<Phone> = phones.filter { !com.cardash.link.GuestRules.expired(it.guestUntil, now) }

    /** How long the pairing picture stays good. */
    const val PAIR_MS = 5 * 60_000L
    const val MAX_PHONES = 5
    const val MAX_LINKS = 4

    /** The secrets a connecting phone may prove itself with: its own if it is known, and the one on the pairing screen. */
    fun secretsFor(id: String, phones: List<Phone>, pairing: ByteArray?): List<ByteArray> =
        listOfNotNull(phones.firstOrNull { it.id == id }?.secret, pairing)

    /** The list after a phone proved itself with the pairing secret: it replaces any older entry for the same phone. */
    fun added(phones: List<Phone>, p: Phone): List<Phone> = (phones.filter { it.id != p.id } + p).takeLast(MAX_PHONES)

    fun cleanName(name: String) = name.filter { it >= ' ' && it != '\t' }.trim().take(40).ifBlank { "Phone" }

    fun pack(phones: List<Phone>, seal: (String) -> String) = phones.joinToString("\n") { it.id + "\t" + cleanName(it.name) + "\t" + seal(Base64Std.encode(it.secret)) + if (it.guestUntil > 0) "\t" + it.guestUntil else "" }
    fun unpack(text: String, open: (String) -> String?): List<Phone> = text.split('\n').mapNotNull { l ->
        val p = l.split('\t'); if (p.size !in 3..4 || !LinkRules.validId(p[0])) return@mapNotNull null
        // a guest line whose end time cannot be read is not quietly made a full pairing
        val until = if (p.size == 4) p[3].toLongOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null else 0L
        val s = open(p[2])?.let { Base64Std.decode(it) } ?: return@mapNotNull null
        if (s.size != LinkRules.SECRET_BYTES) null else Phone(p[0], p[1], s, until)
    }

    /** What the phone is told when its destination arrives. */
    fun taken(d: Dest) = if (d.exact) "${d.label} is on Otto's screen." else "Otto has ${d.label} and will search for it when you tap Find."
}

/** java.util.Base64, so the rules above run in tests on a computer (android.util.Base64 does not). */
object Base64Std {
    fun encode(b: ByteArray): String = java.util.Base64.getEncoder().encodeToString(b)
    fun decode(s: String): ByteArray? = runCatching { java.util.Base64.getDecoder().decode(s) }.getOrNull()
}

/**
 * The tablet's end of the phone link. While a phone is paired (or the pairing screen is open) Otto listens on the
 * local network and announces itself there. A caller must prove it holds a pairing secret before any message is
 * read; everything after that is encrypted. What a phone can do is limited to the message kinds handled below.
 */
object PhoneLink {
    private const val ALIAS = "otto_phones"
    private lateinit var prefs: SharedPreferences
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    var tabletId = ""; private set
    val phones = mutableStateListOf<PhoneRules.Phone>()
    /** When each paired phone was linked, kept for tagging drives with who was aboard. Guests are not noted. */
    @Volatile private var seen = listOf<com.cardash.link.Seen>()
    private var seenSaved = 0L
    private fun noteSeen(id: String, name: String) {
        val now = System.currentTimeMillis()
        val grew = seen.size
        seen = com.cardash.link.PresenceRules.note(seen, id, name, now)
        if (seen.size != grew || now - seenSaved > 60_000) { seenSaved = now; prefs.edit().putString("seen", com.cardash.link.PresenceRules.pack(seen)).apply() }
    }
    /** Names of the paired phones linked for at least a minute between the two times. */
    fun aboard(start: Long, end: Long): List<String> = com.cardash.link.PresenceRules.aboard(seen, start, end)

    /** Ids of the phones connected right now. */
    val connected = mutableStateListOf<String>()
    /** The secret on the pairing screen, while it is open. */
    var pairing by mutableStateOf<ByteArray?>(null); private set
    /** Whether the code on screen pairs a guest: places, trips and the music remote for a day, and no vehicle details. */
    var pairingGuest by mutableStateOf(false); private set
    /** A destination a phone sent, waiting for the driver. */
    var offer by mutableStateOf<Dest?>(null)
    /** A copy of the settings a phone wants to put back, waiting for the driver to agree. [done] once it has been applied. */
    data class RestoreAsk(val copy: com.cardash.link.Backup, val phone: String, val done: Boolean = false)
    var restoreAsk by mutableStateOf<RestoreAsk?>(null)
    fun restoreNow() { val r = restoreAsk ?: return; if (r.done) return; Prefs.applyBackup(r.copy); restoreAsk = r.copy(done = true) }
    /** A change to the video channels or the call list a phone sent, waiting for the driver to agree. */
    data class ListAsk(val change: com.cardash.link.ListRules.Change, val phone: String)
    var listAsk by mutableStateOf<ListAsk?>(null)
    fun listSave() {
        val c = listAsk?.change ?: return; listAsk = null
        c.channels?.let { l -> Prefs.saveChannels(l.map { VideoRules.Channel(it.name, it.url) }) }
        c.people?.let { l -> Prefs.saveCallPeople(com.cardash.link.ListRules.applyPeople(Prefs.callPeople, { it.id }, l) { p, n -> CallRules.Person(n, p.id) }) }
    }
    /** The two lists as the phone may see them: channels as they are, people by name and a reference only the tablet can read. */
    fun listState(): String = com.cardash.link.ListRules.state(
        Prefs.channels.map { com.cardash.link.Chan(it.name, it.url) },
        Prefs.callPeople.mapNotNull { p -> com.cardash.link.ListRules.name(p.name)?.let { com.cardash.link.Callee(com.cardash.link.ListRules.ref(p.id), it) } },
    )
    /** A service key a phone sent, waiting for the driver to agree. Shown only by its last four characters. */
    data class KeyAsk(val kind: KeyKind, val key: String, val phone: String)
    val keyAsks = mutableStateListOf<KeyAsk>()
    fun keySave() { val k = keyAsks.firstOrNull() ?: return; keyAsks.removeAt(0); Keys.set(k.kind, k.key); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { Keys.check(k.kind) } }
    fun keySkip() { if (keyAsks.isNotEmpty()) keyAsks.removeAt(0) }
    /** How each key stands, for the phone: set or not, working or not. Never the key. */
    fun keyStates(): List<com.cardash.link.KeyState> = KeyKind.entries.map { k -> val c = Keys.checks[k]; com.cardash.link.KeyState(k.id, Keys.get(k).isNotEmpty(), c?.ok, c?.text.orEmpty()) }
    /** The settings as they stand, for a phone paired in full to keep. */
    fun backup(): com.cardash.link.Backup = com.cardash.link.BackupRules.make(tabletId, System.currentTimeMillis(), Prefs.backupValues())
    /** A trip of several stops sent from a phone, and where the truck is in it. Each stop is put to the driver in turn. */
    var trip by mutableStateOf<com.cardash.link.TripState?>(null)
        private set

    private fun holdTrip(s: com.cardash.link.TripState?) {
        trip = s
        prefs.edit().apply { if (s == null) remove("trip") else putString("trip", com.cardash.link.TripRules.pack(s)) }.apply()
        // the stop on offer shows as the card; while one is being driven to there is nothing to ask
        if (s != null && !s.driving) offer = s.stop
    }

    /** A phone sent a trip: the first stop goes on offer. It replaces any trip already under way. */
    fun startTrip(t: com.cardash.link.Trip) = holdTrip(com.cardash.link.TripRules.start(t))
    /** Leave this stop out and offer the next. */
    fun skipStop() { val s = trip ?: return; offer = null; holdTrip(com.cardash.link.TripRules.next(s)) }
    fun endTrip() { offer = null; holdTrip(null) }
    /** Guidance ended, by arriving or by the driver. Called from the navigation. */
    fun legEnded() { val s = trip ?: return; holdTrip(com.cardash.link.TripRules.legEnded(s)) }

    private var server: ServerSocket? = null
    private var nsd: NsdManager.RegistrationListener? = null
    private val links = AtomicInteger(0)
    private var pairEnds = 0L

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("otto_phones", Context.MODE_PRIVATE)
        tabletId = prefs.getString("id", null)?.takeIf { LinkRules.validId(it) } ?: LinkRules.newId().also { prefs.edit().putString("id", it).apply() }
        // a trip that was under way when the tablet was switched off carries on: its stop on offer comes back
        prefs.getString("trip", null)?.let { com.cardash.link.TripRules.unpack(it) }?.let { s -> trip = s; if (!s.driving) offer = s.stop }
        seen = com.cardash.link.PresenceRules.unpack(prefs.getString("seen", "[]") ?: "[]")
        val kept = PhoneRules.unpack(prefs.getString("phones", "").orEmpty()) { runCatching { open(it) }.getOrNull() }
        phones.clear(); phones.addAll(PhoneRules.live(kept, System.currentTimeMillis()))
        if (phones.size != kept.size) save()
        sync(ctx)
    }

    private fun save() = prefs.edit().putString("phones", PhoneRules.pack(phones.toList(), ::seal)).apply()

    fun pairText(): String? = pairing?.let { LinkRules.pairText(tabletId, "Otto", it) }

    fun openPairing(ctx: Context, guest: Boolean = false) { pairingGuest = guest; pairing = LinkRules.newSecret(); pairEnds = android.os.SystemClock.elapsedRealtime() + PhoneRules.PAIR_MS; sync(ctx) }
    fun closePairing(ctx: Context) { pairing = null; sync(ctx) }
    fun remove(ctx: Context, id: String) { phones.removeAll { it.id == id }; save(); sync(ctx) }

    /** Listens only while there is someone to listen for. */
    fun sync(ctx: Context) {
        val want = phones.isNotEmpty() || pairing != null
        if (want && server == null) start(ctx.applicationContext)
        if (!want && server != null) stop(ctx.applicationContext)
    }

    private fun start(ctx: Context) {
        val s = runCatching { ServerSocket(LinkRules.PORT) }.getOrElse { Log.i("Otto", "phone link: port busy"); return }
        server = s
        thread(name = "phone-link", isDaemon = true) {
            while (!s.isClosed) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                if (links.get() >= PhoneRules.MAX_LINKS) { runCatching { c.close() }; continue }
                links.incrementAndGet()
                thread(name = "phone", isDaemon = true) { try { serve(c) } finally { links.decrementAndGet(); runCatching { c.close() } } }
            }
        }
        runCatching {
            val info = NsdServiceInfo().apply { serviceName = "Otto-$tabletId"; serviceType = LinkRules.SERVICE; port = LinkRules.PORT }
            val l = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(i: NsdServiceInfo) {}
                override fun onRegistrationFailed(i: NsdServiceInfo, code: Int) { Log.i("Otto", "phone link: announce failed $code") }
                override fun onServiceUnregistered(i: NsdServiceInfo) {}
                override fun onUnregistrationFailed(i: NsdServiceInfo, code: Int) {}
            }
            (ctx.getSystemService(Context.NSD_SERVICE) as NsdManager).registerService(info, NsdManager.PROTOCOL_DNS_SD, l)
            nsd = l
        }
    }

    private fun stop(ctx: Context) {
        runCatching { server?.close() }; server = null
        runCatching { nsd?.let { (ctx.getSystemService(Context.NSD_SERVICE) as NsdManager).unregisterService(it) } }; nsd = null
    }

    private fun serve(c: Socket) {
        var id: String? = null
        try {
            c.soTimeout = 8000
            val live = pairing?.takeIf { android.os.SystemClock.elapsedRealtime() < pairEnds }
            val known = phones.toList()
            val a = LinkHandshake.tablet(c.getInputStream(), c.getOutputStream()) { PhoneRules.secretsFor(it, known, live) }
            id = a.phoneId
            val fresh = live != null && a.secret.contentEquals(live)
            // a guest's day is counted from the pairing; a phone already known keeps the role it was given then
            val until = if (fresh) (if (pairingGuest) System.currentTimeMillis() + com.cardash.link.GuestRules.MS else 0L) else known.firstOrNull { it.id == a.phoneId }?.guestUntil ?: 0L
            val guest = until > 0
            if (com.cardash.link.GuestRules.expired(until, System.currentTimeMillis())) { main.post { phones.removeAll { it.id == a.phoneId }; save() }; return }
            a.channel.send(com.cardash.link.GuestRules.role(until))
            c.soTimeout = 60000
            var name = known.firstOrNull { it.id == a.phoneId }?.name ?: "Phone"
            main.post { if (a.phoneId !in connected) connected.add(a.phoneId) }
            // Where the tablet is, for "where I parked" on the phone: only a real GPS fix with a speed, never an old or made-up one.
            thread(name = "phone-pos", isDaemon = true) {
                try {
                    var tick = 0
                    while (!c.isClosed) {
                        // what Otto knows about the truck, on linking and about once a minute after
                        // a guest is told nothing about the vehicle or where it is
                        if (guest) { Thread.sleep(8000); continue }
                        main.post { noteSeen(a.phoneId, name) }
                        if (tick++ % 8 == 0) PhoneSnap.build()?.let { a.channel.send(it) }
                        Gps.loc?.let { l ->
                            val age = (android.os.SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000
                            if (age in 0..20_000 && l.hasAccuracy() && l.hasSpeed()) a.channel.send(PosMsg.pos(l.latitude, l.longitude, l.accuracy, l.speed, age))
                        }
                        Thread.sleep(8000)
                    }
                } catch (e: Exception) {
                }
            }
            // what is playing and how loud, for the phone's remote: sent when it changes, and now and then besides
            thread(name = "phone-now", isDaemon = true) {
                try {
                    var last = ""; var lastRoute = ""; var tick = 0; var lastCopy: Map<String, Any>? = null; var lastKeys = ""; var lastLists = ""
                    while (!c.isClosed) {
                        val text = runCatching {
                            val am = Otto.app.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
                            com.cardash.link.Remote.now(com.cardash.link.NowPlaying(Media.title, Media.artist, Media.playing, am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC), am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC), Media.canReplay))
                        }.getOrNull()
                        if (text != null && (text != last || tick % 20 == 0)) { a.channel.send(text); last = text }
                        // where the navigation is headed and when it expects to arrive, for "share my arrival time"; not for a guest
                        if (!guest) {
                            val going = runCatching {
                                com.cardash.link.EtaRules.route(Nav.route?.let { r -> com.cardash.link.RouteNow(r.dest.name, System.currentTimeMillis() + (Nav.remainingS * 1000).toLong(), Nav.remainingM.toInt().coerceAtLeast(0)) })
                            }.getOrNull()
                            if (going != null && (going != lastRoute || tick % 20 == 0)) { a.channel.send(going); lastRoute = going }
                        }
                        // a copy of the settings for the phone to keep: on linking, and again when one changes; never to a guest
                        if (!guest && tick % 15 == 0) runCatching { backup() }.getOrNull()?.takeIf { it.items.isNotEmpty() && it.items != lastCopy }?.let { b -> a.channel.send(com.cardash.link.BackupRules.msg(b)); lastCopy = b.items }
                        if (!guest && tick % 3 == 1) runCatching { listState() }.getOrNull()?.takeIf { it != lastLists }?.let { a.channel.send(it); lastLists = it }
                        if (!guest && tick % 3 == 0) runCatching { com.cardash.link.KeySetup.state(keyStates()) }.getOrNull()?.takeIf { it != lastKeys }?.let { a.channel.send(it); lastKeys = it }
                        tick++
                        Thread.sleep(1000)
                    }
                } catch (e: Exception) {
                }
            }
            var remoteAt = 0L
            while (true) {
                val m = Msg.parse(a.channel.receive() ?: break) ?: continue
                if (com.cardash.link.GuestRules.expired(until, System.currentTimeMillis())) { main.post { phones.removeAll { it.id == a.phoneId }; save() }; break }
                if (!com.cardash.link.GuestRules.may(m.optString("t"), guest)) {
                    if (m.optString("t") == "job" || m.optString("t") == "jobdel") a.channel.send(Msg.ack(m.optString("id"), false, com.cardash.link.GuestRules.DENIED))
                    if (m.optString("t") == "svcundo") a.channel.send(Msg.ack(m.optString("id"), false, com.cardash.link.GuestRules.DENIED))
                    if (m.optString("t") == "svc") a.channel.send(Msg.ack(m.optString("id"), false, com.cardash.link.GuestRules.DENIED))
                    if (m.optString("t") == "setlist") a.channel.send(Msg.ack(m.optString("id"), false, com.cardash.link.ListRules.DENIED))
                    if (m.optString("t") == "key") a.channel.send(Msg.ack(m.optString("id"), false, com.cardash.link.KeySetup.DENIED))
                    if (m.optString("t") == "restore") a.channel.send(Msg.ack(m.optString("id"), false, com.cardash.link.BackupRules.DENIED))
                    continue
                }
                when (m.optString("t")) {
                    "remote" -> {
                        // the same buttons the dashboard has, pressed from a paired phone
                        val act = com.cardash.link.Remote.readAct(m) ?: continue
                        val t = android.os.SystemClock.elapsedRealtime()
                        if (!com.cardash.link.Remote.allowed(remoteAt, t)) continue
                        remoteAt = t
                        main.post {
                            runCatching {
                                when (act) {
                                    com.cardash.link.Remote.TOGGLE -> Media.key(Otto.app, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                                    com.cardash.link.Remote.NEXT -> Media.key(Otto.app, android.view.KeyEvent.KEYCODE_MEDIA_NEXT)
                                    com.cardash.link.Remote.PREV -> Media.key(Otto.app, android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                                    com.cardash.link.Remote.VOL_UP -> Media.volume(Otto.app, true)
                                    com.cardash.link.Remote.VOL_DOWN -> Media.volume(Otto.app, false)
                                }
                            }
                        }
                    }
                    "hello" -> {
                        name = PhoneRules.cleanName(m.optString("name"))
                        // a phone that proved itself with the code on screen is remembered, and that code is used up
                        if (fresh) main.post {
                            if (pairing?.contentEquals(a.secret) == true) pairing = null
                            val next = PhoneRules.added(phones.toList(), PhoneRules.Phone(a.phoneId, name, a.secret, until))
                            phones.clear(); phones.addAll(next); save()
                        } else main.post {
                            // a phone that was given a new name on its own screen goes by it here too
                            val i = phones.indexOfFirst { it.id == a.phoneId }
                            if (i >= 0 && phones[i].name != name) { val p = phones[i]; phones[i] = PhoneRules.Phone(p.id, name, p.secret, p.guestUntil); save() }
                        }
                    }
                    "ping" -> a.channel.send(Msg.pong())
                    "svc" -> {
                        val d = SnapMsg.readDone(m, System.currentTimeMillis()) ?: continue
                        val done = java.util.concurrent.CountDownLatch(1)
                        var said = ""
                        // the log is the dashboard's own: it is changed on the main thread, like a tap on the Health page
                        main.post { said = runCatching { PhoneSnap.logDone(d) }.getOrDefault("Otto could not log that."); done.countDown() }
                        done.await(5, java.util.concurrent.TimeUnit.SECONDS)
                        a.channel.send(Msg.ack(d.id, said.startsWith("Logged") || said.contains("already"), said.ifEmpty { "Otto did not answer in time." }))
                        PhoneSnap.build()?.let { a.channel.send(it) }
                    }
                    "job", "jobdel" -> {
                        val add = com.cardash.link.JobRules.readAdd(m); val del = com.cardash.link.JobRules.readDel(m)
                        if (add == null && del == null) { a.channel.send(Msg.ack(m.optString("id"), false, "Otto could not read that job.")); continue }
                        val done = java.util.concurrent.CountDownLatch(1)
                        var said = ""
                        main.post { said = runCatching { if (add != null) PhoneSnap.addJob(add) else PhoneSnap.removeJob(del!!) }.getOrDefault("Otto could not change the list."); done.countDown() }
                        done.await(5, java.util.concurrent.TimeUnit.SECONDS)
                        a.channel.send(Msg.ack(m.optString("id"), said.startsWith("Added") || said.startsWith("Removed"), said.ifEmpty { "Otto did not answer in time." }))
                        PhoneSnap.build()?.let { a.channel.send(it) }
                    }
                    "svcundo" -> {
                        val u = com.cardash.link.SvcRules.readUndo(m) ?: continue
                        val done = java.util.concurrent.CountDownLatch(1)
                        var said = ""
                        main.post { said = runCatching { PhoneSnap.undoDone(u) }.getOrDefault("Otto could not change the log."); done.countDown() }
                        done.await(5, java.util.concurrent.TimeUnit.SECONDS)
                        a.channel.send(Msg.ack(u.id, said.startsWith("Removed"), said.ifEmpty { "Otto did not answer in time." }))
                        PhoneSnap.build()?.let { a.channel.send(it) }
                    }
                    "setlist" -> {
                        val c = com.cardash.link.ListRules.readChange(m)
                        if (c == null) a.channel.send(Msg.ack(m.optString("id"), false, com.cardash.link.ListRules.BAD))
                        else { val who = name; main.post { listAsk = ListAsk(c, who) }; a.channel.send(Msg.ack(c.id, true, com.cardash.link.ListRules.ASKING)) }
                    }
                    "key" -> {
                        // stored only after the driver agrees on the tablet; one waiting key per service, the latest
                        val got = com.cardash.link.KeySetup.readSend(m)
                        val kind = got?.let { g -> KeyKind.entries.firstOrNull { it.id == g.first } }
                        if (got == null || kind == null) a.channel.send(Msg.ack(m.optString("id"), false, com.cardash.link.KeySetup.BAD))
                        else { val who = name; main.post { keyAsks.removeAll { it.kind == kind }; keyAsks.add(KeyAsk(kind, got.second, who)) }; a.channel.send(Msg.ack(m.optString("id"), true, com.cardash.link.KeySetup.ASKING)) }
                    }
                    "restore" -> {
                        // nothing is changed here: the copy waits on a card until the driver agrees on the tablet
                        val b = com.cardash.link.BackupRules.read(m)
                        if (b == null) a.channel.send(Msg.ack(m.optString("id"), false, "Otto could not read that copy."))
                        else { val who = name; main.post { restoreAsk = RestoreAsk(b, who) }; a.channel.send(Msg.ack(m.optString("id"), true, com.cardash.link.BackupRules.ASKING)) }
                    }
                    "trip" -> {
                        val t = Msg.readTrip(m) ?: continue
                        main.post { startTrip(t) }
                        a.channel.send(Msg.ack(t.id, true, com.cardash.link.TripRules.taken(t)))
                    }
                    "dest" -> {
                        val d = Msg.readDest(m) ?: continue
                        // one place sent on its own is a new instruction: it takes the place of a trip
                        main.post { holdTrip(null); offer = d }
                        a.channel.send(Msg.ack(d.id, true, PhoneRules.taken(d)))
                    }
                }
                // a phone removed in Settings is cut off at its next message
                if (!fresh && phones.none { it.id == a.phoneId }) break
            }
        } catch (e: LinkException) {
            Log.i("Otto", "phone link refused: ${e.message}")
        } catch (e: Exception) {
        } finally {
            id?.let { gone -> main.post { connected.remove(gone) } }
        }
    }

    /** The driver accepted what the phone sent: an exact point is routed to; words are searched and shown as pins to pick from. */
    fun accept() {
        val d = offer ?: return
        offer = null
        trip?.takeIf { it.stop === d }?.let { holdTrip(com.cardash.link.TripRules.accepted(it)) }
        if (d.exact) { Nav.navigateTo(Place(d.label, "Sent from your phone", d.lat!!, d.lon!!)); return }
        val q = d.query ?: return
        Nav.searching = true; Nav.error = null
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { Nav.search(q, Gps.loc).take(5) }
                if (r.isEmpty()) Nav.error = "Nothing found for “$q”"
                Nav.selected = null; Nav.resultsQuery = q; Nav.results = r
            } catch (e: Exception) {
                Nav.error = "Search failed — check the internet connection"
            }
            Nav.searching = false
        }
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return g.generateKey()
    }
    private fun seal(s: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(s.toByteArray()), Base64.NO_WRAP)
    }
    private fun open(s: String): String {
        val b = Base64.decode(s, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)) }
        return String(c.doFinal(b, 12, b.size - 12))
    }
}

/** The card shown when a phone sends a destination: what it is, and two big buttons. Nothing happens until one is tapped. */
@Composable
fun PhoneOfferLayer(modifier: Modifier) {
    val d = PhoneLink.offer ?: return
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier.padding(top = 14.dp).widthIn(max = 860.dp).clip(shape).background(Color(0xF214181E)).border(1.dp, Accent.copy(alpha = 0.7f), shape).padding(horizontal = 22.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Smartphone, null, Modifier.size(40.dp), tint = Accent)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f, fill = false)) {
            Text(d.label, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val t = PhoneLink.trip?.takeIf { it.stop === d }
            Text(if (t != null) com.cardash.link.TripRules.caption(t) else if (d.exact) "Sent from your phone" else "Sent from your phone · Otto will search for it", fontSize = 16.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(18.dp))
        Button({ PhoneLink.accept() }, Modifier.height(58.dp), contentPadding = PaddingValues(horizontal = 26.dp)) { Text(if (d.exact) "Go" else "Find", fontSize = 20.sp) }
        Spacer(Modifier.width(10.dp))
        val onTrip = PhoneLink.trip?.takeIf { it.stop === d }
        if (onTrip != null) {
            if (!onTrip.last) { OutlinedButton({ PhoneLink.skipStop() }, Modifier.height(58.dp), contentPadding = PaddingValues(horizontal = 20.dp)) { Text("Skip", fontSize = 20.sp) }; Spacer(Modifier.width(10.dp)) }
            OutlinedButton({ PhoneLink.endTrip() }, Modifier.height(58.dp), contentPadding = PaddingValues(horizontal = 20.dp)) { Text("End trip", fontSize = 20.sp, maxLines = 1) }
        } else OutlinedButton({ PhoneLink.offer = null }, Modifier.height(58.dp), contentPadding = PaddingValues(horizontal = 22.dp)) { Text("Dismiss", fontSize = 20.sp) }
    }
}

/** The card shown when a phone sends a new channel list or call list. It is saved only when Save is tapped here. */
@Composable
fun ListAskLayer(modifier: Modifier) {
    if (PhoneLink.offer != null || PhoneLink.restoreAsk != null || PhoneLink.keyAsks.isNotEmpty()) return
    val l = PhoneLink.listAsk ?: return
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier.padding(top = 14.dp).widthIn(max = 940.dp).clip(shape).background(Color(0xF214181E)).border(1.dp, Accent.copy(alpha = 0.7f), shape).padding(horizontal = 22.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Smartphone, null, Modifier.size(40.dp), tint = Accent)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f, fill = false)) {
            Text("Save the ${if (l.change.channels != null) "video channels" else "call list"} from ${l.phone}?", fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                com.cardash.link.ListRules.count(l.change) + " · replaces the list on this tablet: " + (l.change.channels?.joinToString(", ") { it.name } ?: l.change.people!!.joinToString(", ") { it.name }).ifEmpty { "nothing left on it" },
                fontSize = 16.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(18.dp))
        Button({ PhoneLink.listSave() }, Modifier.height(58.dp), contentPadding = PaddingValues(horizontal = 26.dp)) { Text("Save", fontSize = 20.sp) }
        Spacer(Modifier.width(10.dp))
        OutlinedButton({ PhoneLink.listAsk = null }, Modifier.height(58.dp), contentPadding = PaddingValues(horizontal = 22.dp)) { Text("Not now", fontSize = 20.sp, maxLines = 1) }
    }
}

/** The card shown when a phone sends a service key. It is stored only when Save is tapped here. */
@Composable
fun KeyAskLayer(modifier: Modifier) {
    if (PhoneLink.offer != null || PhoneLink.restoreAsk != null) return
    val k = PhoneLink.keyAsks.firstOrNull() ?: return
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier.padding(top = 14.dp).widthIn(max = 940.dp).clip(shape).background(Color(0xF214181E)).border(1.dp, Accent.copy(alpha = 0.7f), shape).padding(horizontal = 22.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(k.kind.icon, null, Modifier.size(40.dp), tint = Accent)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f, fill = false)) {
            Text("Save the ${k.kind.label} key from ${k.phone}?", fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Key ending ${KeyRules.mask(k.key)}" + if (Keys.entered(k.kind)) " · replaces the one entered on this tablet" else "", fontSize = 16.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(18.dp))
        Button({ PhoneLink.keySave() }, Modifier.height(58.dp), contentPadding = PaddingValues(horizontal = 26.dp)) { Text("Save", fontSize = 20.sp) }
        Spacer(Modifier.width(10.dp))
        OutlinedButton({ PhoneLink.keySkip() }, Modifier.height(58.dp), contentPadding = PaddingValues(horizontal = 22.dp)) { Text("Not now", fontSize = 20.sp, maxLines = 1) }
    }
}

/** The card shown when a phone asks to put a settings copy back. Nothing changes until Restore is tapped here. */
@Composable
fun RestoreAskLayer(modifier: Modifier) {
    if (PhoneLink.offer != null) return
    val r = PhoneLink.restoreAsk ?: return
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier.padding(top = 14.dp).widthIn(max = 940.dp).clip(shape).background(Color(0xF214181E)).border(1.dp, Accent.copy(alpha = 0.7f), shape).padding(horizontal = 22.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Smartphone, null, Modifier.size(40.dp), tint = Accent)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f, fill = false)) {
            Text(if (r.done) "Settings restored" else "Restore Otto's settings from ${r.phone}?", fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (r.done) "Close and reopen Otto so every one of them takes hold."
                else com.cardash.link.BackupRules.line(r.copy, java.time.ZoneId.systemDefault()) + " · replaces the settings on this tablet",
                fontSize = 16.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(18.dp))
        if (r.done) Button({ PhoneLink.restoreAsk = null }, Modifier.height(58.dp), contentPadding = PaddingValues(horizontal = 26.dp)) { Text("OK", fontSize = 20.sp) }
        else {
            Button({ PhoneLink.restoreNow() }, Modifier.height(58.dp), contentPadding = PaddingValues(horizontal = 26.dp)) { Text("Restore", fontSize = 20.sp) }
            Spacer(Modifier.width(10.dp))
            OutlinedButton({ PhoneLink.restoreAsk = null }, Modifier.height(58.dp), contentPadding = PaddingValues(horizontal = 22.dp)) { Text("Not now", fontSize = 20.sp, maxLines = 1) }
        }
    }
}

/** Settings, Phone: the pairing picture and the phones that are paired. Fills the height; nothing scrolls. */
@Composable
fun ColumnScope.PhonePage(ctx: Context) {
    DisposableEffect(Unit) { onDispose { PhoneLink.closePairing(ctx) } }
    val text = PhoneLink.pairText()
    Text("The Otto Companion app on a phone can send destinations to this screen, and is told where this tablet is so it can show where you parked. The two talk directly over the Wi-Fi or hotspot they share, encrypted; nothing goes through a server.", fontSize = 15.sp, color = Dim)
    Row(Modifier.fillMaxWidth().weight(1f).padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
        Column(Modifier.width(300.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (text != null) {
                val bits = remember(text) { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2)) }
                Canvas(Modifier.size(220.dp).clip(RoundedCornerShape(12.dp)).background(Color.White)) {
                    val cell = size.width / bits.width
                    for (y in 0 until bits.height) for (x in 0 until bits.width) if (bits[x, y]) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
                }
                Text(if (PhoneLink.pairingGuest) "Guest code. Scan it in Otto Companion within five minutes. The guest can send places and work the music for a day, and sees nothing about the vehicle." else "Scan this in Otto Companion. Good for one phone, for five minutes.", fontSize = 14.sp, color = Dim)
                OutlinedButton({ PhoneLink.closePairing(ctx) }, Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 12.dp)) { Text("Done", fontSize = 17.sp) }
            } else {
                Button({ PhoneLink.openPairing(ctx) }, Modifier.fillMaxWidth(), enabled = PhoneLink.phones.size < PhoneRules.MAX_PHONES, contentPadding = PaddingValues(vertical = 16.dp)) { Text("Pair a phone", fontSize = 17.sp) }
                Text("Shows a code to scan with the phone app.", fontSize = 14.sp, color = Dim)
                OutlinedButton({ PhoneLink.openPairing(ctx, guest = true) }, Modifier.fillMaxWidth(), enabled = PhoneLink.phones.size < PhoneRules.MAX_PHONES, contentPadding = PaddingValues(vertical = 14.dp)) { Text("Pair a guest for a day", fontSize = 17.sp) }
                Text("A passenger can send places and work the music. No vehicle details, and it ends by itself.", fontSize = 14.sp, color = Dim)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                when {
                    PhoneLink.phones.isNotEmpty() -> "Paired phones"
                    text != null -> "Waiting for a phone to scan the code. Keep this page open until it shows here."
                    else -> "No phone is paired. Otto is not listening on the network."
                },
                fontSize = 16.sp, color = Dim,
            )
            PhoneLink.phones.toList().forEach { p ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p.name, fontSize = 18.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val role = if (p.guestUntil > 0) "Guest " + com.cardash.link.GuestRules.until(p.guestUntil, java.time.ZoneId.systemDefault()) + " · " else ""
                        Text(role + if (p.id in PhoneLink.connected) "Connected" else "Not in reach", fontSize = 14.sp, color = if (p.id in PhoneLink.connected) Good else Dim)
                    }
                    OutlinedButton({ PhoneLink.remove(ctx, p.id) }, contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp)) { Text("Remove", fontSize = 16.sp) }
                }
            }
        }
    }
}

/**
 * The vehicle summaries sent to a linked phone, one for every vehicle this tablet holds something about: the last
 * timed fuel reading, the battery before a recent start, the codes on the last recorded drive, what the health
 * check has to say, the service log and the recorded drives. Only what Otto has read from the real vehicle:
 * nothing in demo mode, and a figure it does not have is left out.
 */
object PhoneSnap {
    private const val DAYS = 35
    /** A drive file's totals, kept until the file grows: path to (length, totals). */
    private val sums = HashMap<String, Pair<Long, DriveSum?>>()

    private fun drives(car: String, since: Long): List<DriveSum> = DriveLog.files(car, since).mapNotNull { f ->
        val len = f.length()
        val hit = sums[f.path]
        if (hit != null && hit.first == len) hit.second else runCatching { f.useLines { Week.drive(it) } }.getOrNull().also { sums[f.path] = len to it }
    }

    /** What a job is called, for a key from the service or repair lists. */
    fun jobName(key: String, car: String = Cars.current.id): String? = Health.serviceFor(car).firstOrNull { it.key == key }?.name ?: Health.REPAIRS.firstOrNull { it.first == key }?.second

    private fun one(car: Car, now: Long): Snap {
        val trips = Health.trips.filter { it.car == car.id }
        val fuel = Health.fuelKnown(car.id)
        val rest = trips.takeLast(3).lastOrNull { it.restV != null }
        val last = trips.lastOrNull()
        return Snap(
            car.id, car.name, Prefs.imperial,
            fuel?.first, fuel?.second ?: 0, fuel?.takeIf { car.confirmed }?.let { it.first / 100.0 * car.tankGal * car.mpg * 1.609344 },
            rest?.restV, rest?.start ?: 0,
            last?.codes, last?.let { it.start + it.runS * 1000L } ?: 0,
            Health.kmOf(car.id), Health.hoursOf(car.id),
            Health.findings(trips, car.id).map { SnapNote(it.level, it.title, it.detail) },
            Health.serviceFor(car.id).map { item -> Health.serviceState(item, car.id).let { SnapService(item.key, item.name, it.used, it.text) } },
            drives(car.id, now - DAYS * 86_400_000L).filter { it.runS >= 60 }.map { SnapDrive(it.startMs, it.km, it.fuelL, it.runS.toInt(), it.idleS.toInt().coerceIn(0, it.runS.toInt()), PhoneLink.aboard(it.startMs, it.startMs + (it.runS * 1000).toLong()), it.style) },
            Health.fills.filter { it.car == car.id }.map { SnapFill(it.at, it.gal, it.toPct, it.kmPerL) },
            Health.logOf(car.id).mapNotNull { e -> jobName(e.key, car.id)?.let { SnapLog(e.key, it, e.at, e.cost, e.note) } },
            // the price of the grade this vehicle runs on, when one is set
            (if (Fuel.premiumFor(car.premium, car.id in Prefs.otherGrade)) Prefs.gasPremium else Prefs.gasPrice).takeIf { it > 0f },
            Diag.kept[car.id]?.codes ?: emptyList(), Diag.kept[car.id]?.at ?: 0, Diag.kept[car.id]?.milOn == true,
        )
    }

    @Synchronized
    fun build(now: Long = System.currentTimeMillis()): String? = runCatching {
        if (Prefs.demo) return null
        val seen = Health.carsSeen()
        val current = Cars.current
        // the vehicle the tablet is in comes first; a stand-in "my vehicle" with nothing recorded is not a vehicle
        val cars = (listOf(current) + Cars.list.filter { it.id != current.id && it.id in seen }).filter { it.id != Cars.GENERIC.id || it.id in seen }
        SnapMsg.writeAll(Garage(cars.map { one(it, now) }, current.id))
    }.getOrNull()

    /** Puts a job the phone reported into that vehicle's log. The distance and engine time since are what its recorded drives since then add up to. */
    @Synchronized
    fun addJob(a: com.cardash.link.JobRules.Add): String {
        val car = Cars.list.firstOrNull { it.id == a.car } ?: return "Otto does not have that vehicle any more."
        if (Prefs.demo) return "Otto is in demo mode, so nothing was changed."
        return if (Health.addJob(car.id, a.name, a.miles, a.months)) "Added: ${a.name}, ${car.name}." else "Otto could not add that: the name is in use, or the list is full."
    }
    fun removeJob(d: com.cardash.link.JobRules.Del): String {
        val car = Cars.list.firstOrNull { it.id == d.car } ?: return "Otto does not have that vehicle any more."
        if (Prefs.demo) return "Otto is in demo mode, so nothing was changed."
        val name = jobName(d.key, car.id)
        return if (Health.removeJob(car.id, d.key)) "Removed: ${name ?: "job"}, ${car.name}." else "That job is not on Otto's list any more."
    }

    /** Takes out the one entry the phone named, matched exactly. Nothing else in the log is touched. */
    fun undoDone(u: com.cardash.link.SvcUndo): String {
        val car = Cars.list.firstOrNull { it.id == u.car } ?: return "Otto does not have that vehicle any more."
        if (Prefs.demo) return "Otto is in demo mode, so nothing was changed."
        val e = Health.log.firstOrNull { it.car == u.car && it.key == u.key && it.at == u.at } ?: return "That entry is not in Otto's log any more."
        Health.undo(e)
        return "Removed: ${jobName(u.key, car.id) ?: "entry"}, ${car.name}."
    }

    fun logDone(d: SvcDone): String {
        val car = Cars.list.firstOrNull { it.id == d.car } ?: return "Otto does not have that vehicle any more."
        val name = jobName(d.key, car.id) ?: return "Otto does not know that job."
        if (Prefs.demo) return "Otto is in demo mode, so nothing was logged."
        val since = if (System.currentTimeMillis() - d.at > 600_000) drives(car.id, d.at).filter { it.startMs >= d.at } else emptyList()
        val added = Health.logFor(car.id, d.key, d.at, since.sumOf { it.km }, since.sumOf { it.runS }.toLong(), d.cost, d.note)
        return if (added) "Logged: $name, ${car.name}." else "$name was already logged for then."
    }
}
