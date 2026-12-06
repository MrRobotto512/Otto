package com.cardash.phone

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.cardash.link.Dest
import com.cardash.link.History
import com.cardash.link.SnapRules
import com.cardash.link.LinkRules
import com.cardash.link.Msg
import com.cardash.link.Pairing
import com.cardash.link.Pos
import com.cardash.link.Snap
import com.cardash.link.SnapMsg
import com.cardash.link.SvcDone
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class PhoneApp : Application() {
    override fun onCreate() { super.onCreate(); Store.init(this) }
}

/**
 * What the phone keeps: its own random id, the tablet it paired with, and destinations waiting to be delivered.
 * The pairing secret is sealed with a key held by Android's keystore, so it is useless off this phone.
 */
object Store {
    private lateinit var prefs: SharedPreferences
    private const val ALIAS = "otto_phone"

    var phoneId = ""; private set
    var tabletId by mutableStateOf<String?>(null); private set
    var tabletName by mutableStateOf("Otto"); private set
    var secret: ByteArray? = null; private set
    /** Destinations not yet acknowledged by the tablet, oldest first. */
    val queue = mutableStateListOf<Dest>()
    /** The last few places sent, newest first, to send again with one tap. Kept on this phone only. */
    val recent = mutableStateListOf<Dest>()
    val paired get() = tabletId != null && secret != null
    /** Where the truck was when the link last dropped. Kept on this phone only; one spot, replaced each time. */
    var parked by mutableStateOf<Pos?>(null); private set
    /** For the stop under way: a note, when the parking meter runs out (0 = no timer) and whether there is a photo. On this phone only. */
    var note by mutableStateOf(""); private set
    var meterUntil by mutableStateOf(0L); private set
    /** When the photo was taken; 0 when there is none. Also tells the screen to load it afresh. */
    var photoAt by mutableStateOf(0L); private set
    /** When any of the three was last made or changed. */
    var extrasAt = 0L; private set
    val photoFile: java.io.File? get() = dir?.let { java.io.File(java.io.File(it, "park").apply { mkdirs() }, "spot.jpg") }
    val photoNew: java.io.File? get() = dir?.let { java.io.File(java.io.File(it, "park").apply { mkdirs() }, "new.jpg") }

    private fun touched(now: Long) = prefs.edit().apply { extrasAt = now; putLong("extrasAt", now) }
    fun saveNote(text: String, now: Long) { note = com.cardash.link.ParkRules.note(text); touched(now).putString("note", note).apply() }
    fun saveMeter(until: Long, now: Long) { meterUntil = until; touched(now).putLong("meterUntil", until).apply() }
    /** The camera wrote the new photo: it replaces the old one. */
    fun photoTaken(now: Long): Boolean {
        val n = photoNew ?: return false; val f = photoFile ?: return false
        if (!n.isFile || n.length() == 0L) return false
        f.delete(); if (!n.renameTo(f)) return false
        photoAt = now; touched(now).putLong("photoAt", now).apply(); return true
    }
    /** Receipt photos for service-log entries: kept on this phone only, one per entry. [receiptsAt] changes whenever one is added or removed. */
    var receiptsAt by mutableStateOf(0L); private set
    private val receiptDir: java.io.File? get() = dir?.let { java.io.File(it, "receipts").apply { mkdirs() } }
    fun receipt(car: String, key: String, at: Long): java.io.File? = com.cardash.link.SvcRules.receiptName(car, key, at)?.let { n -> receiptDir?.let { java.io.File(it, n) } }
    val receiptNew: java.io.File? get() = receiptDir?.let { java.io.File(it, "new.jpg") }
    /** The camera wrote a new photo: it becomes the receipt named [name], replacing one already there. */
    fun receiptTaken(name: String, now: Long): Boolean {
        val n = receiptNew ?: return false; val d = receiptDir ?: return false
        if (!n.isFile || n.length() == 0L || !Regex("[a-z0-9_-]{3,100}\\.jpg").matches(name)) return false
        val f = java.io.File(d, name); f.delete(); if (!n.renameTo(f)) return false
        com.cardash.link.SvcRules.receiptsOver(d.list()?.filter { it != "new.jpg" }.orEmpty()).forEach { java.io.File(d, it).delete() }
        receiptsAt = now; return true
    }
    fun removeReceipt(car: String, key: String, at: Long) { receipt(car, key, at)?.delete(); receiptsAt = System.currentTimeMillis() }
    private fun clearReceipts() { receiptDir?.listFiles()?.forEach { it.delete() }; receiptsAt = System.currentTimeMillis() }
    fun removePhoto() { photoFile?.delete(); photoNew?.delete(); photoAt = 0; prefs.edit().remove("photoAt").apply() }
    fun clearExtras() { removePhoto(); note = ""; meterUntil = 0; extrasAt = 0; prefs.edit().remove("note").remove("meterUntil").remove("extrasAt").apply() }

    /** The address the tablet last answered at, tried first next time. */
    var lastHost: String? = null; private set
    /** Whether the link is kept up in the background, with a notification. */
    var keep by mutableStateOf(false); private set

    /** The last vehicle summary the tablet gave, and when this phone received it. Kept on this phone only. */
    var cars by mutableStateOf(listOf<Snap>()); private set
    /** The vehicle the tablet was in when it last spoke, and the one chosen on this phone to look at. */
    var currentCar by mutableStateOf(""); private set
    var picked by mutableStateOf<String?>(null); private set
    var snapAt by mutableStateOf(0L); private set
    /** The vehicle on screen: the one chosen here, else the one the tablet is in. */
    val snap: Snap? get() = cars.firstOrNull { it.id == picked } ?: cars.firstOrNull { it.id == currentCar } ?: cars.firstOrNull()
    /** The trip being put together on this phone, stop by stop, and one sent that the tablet has not confirmed yet. */
    val plan = mutableStateListOf<Dest>()
    var tripOut by mutableStateOf<com.cardash.link.Trip?>(null); private set
    private fun savePlan() = prefs.edit().putString("plan", JSONArray().apply { plan.forEach { put(JSONObject(Msg.dest(it))) } }.toString()).apply()
    fun planAdd(d: Dest): Boolean { if (plan.size >= com.cardash.link.TripRules.MAX) return false; plan.add(d); savePlan(); return true }
    fun planRemove(i: Int) { if (i in plan.indices) { plan.removeAt(i); savePlan() } }
    fun planMove(i: Int, by: Int) { val l = com.cardash.link.TripRules.moved(plan.toList(), i, by); plan.clear(); plan.addAll(l); savePlan() }
    /** The plan becomes a trip waiting to go to the tablet. False when it is too short to be one. */
    fun planSend(): Boolean {
        if (plan.size < com.cardash.link.TripRules.MIN) return false
        tripOut = com.cardash.link.Trip(LinkRules.newId(), plan.toList()); plan.clear(); savePlan()
        prefs.edit().putString("tripOut", Msg.trip(tripOut!!)).apply(); return true
    }
    fun dropTrip() { tripOut = null; prefs.edit().remove("tripOut").apply() }

    /** What this phone calls itself to Otto, e.g. "Dad". Blank means the phone's model name is used. */
    var myName by mutableStateOf(""); private set
    fun saveName(n: String) { myName = n.filter { it >= ' ' }.take(40); prefs.edit().putString("myName", myName).apply() }

    /** When this phone's guest pairing ends, as the tablet said; 0 when it is paired in full. */
    var guestUntil by mutableStateOf(0L); private set
    /** Copies of Otto's settings, one per tablet. Kept through unpairing: they are for the tablet that comes after a reset. */
    var backups by mutableStateOf(listOf<com.cardash.link.Backup>()); private set
    private fun holdBackups(l: List<com.cardash.link.Backup>) { if (l !== backups) { backups = l; prefs.edit().putString("backups", com.cardash.link.BackupRules.pack(l)).apply() } }
    fun keepBackup(b: com.cardash.link.Backup) = holdBackups(com.cardash.link.BackupRules.keep(backups, b))
    fun dropBackup(from: String) = holdBackups(backups.filter { it.from != from })
    val guest get() = guestUntil > 0
    fun setRole(until: Long) { if (until != guestUntil) { guestUntil = until; prefs.edit().putLong("guestUntil", until).apply() } }

    /** Leave-by reminders that are set, soonest first. */
    val leaves = mutableStateListOf<com.cardash.link.Leave>()
    private fun setLeaves(l: List<com.cardash.link.Leave>) { leaves.clear(); leaves.addAll(l); prefs.edit().putString("leaves", com.cardash.link.LeaveRules.pack(l)).apply() }
    fun putLeave(l: com.cardash.link.Leave): Boolean { setLeaves(com.cardash.link.LeaveRules.put(leaves.toList(), l) ?: return false); return true }
    fun dropLeave(id: String) = setLeaves(leaves.filter { it.id != id })
    fun pruneLeaves(now: Long) { val l = com.cardash.link.LeaveRules.live(leaves.toList(), now); if (l.size != leaves.size) setLeaves(l) }

    /** Jobs marked done here that the tablet has not confirmed yet, oldest first. */
    val svcQueue = mutableStateListOf<SvcDone>()

    /**
     * Each vehicle's drives and fill-ups, added to with every summary so the record reaches back further than one
     * summary does. Kept in this phone's own files only.
     */
    var history by mutableStateOf(mapOf<String, History>()); private set
    private var dir: java.io.File? = null
    private fun file(id: String) = dir?.let { java.io.File(it, "history-$id.json") }
    fun historyOf(s: Snap): History = history[s.id] ?: History(s.drives, s.fills)

    /** [record] false is for looking at a made-up summary: it is shown but never written into the kept record. */
    @Synchronized
    fun saveSnap(text: String, now: Long, record: Boolean = true) {
        val g = Msg.parse(text)?.let { SnapMsg.readAll(it) } ?: return
        cars = g.cars; currentCar = g.current; snapAt = now
        prefs.edit().putString("garage", text).putLong("snapAt", now).apply()
        if (!record) { history = g.cars.associate { it.id to History(it.drives, it.fills) }; return }
        val next = HashMap(history)
        for (c in g.cars) {
            val was = next[c.id] ?: History(emptyList(), emptyList())
            val h = SnapRules.merge(was, c.drives, c.fills)
            next[c.id] = h
            val same = h.drives.size == was.drives.size && h.fills.size == was.fills.size && h.drives.lastOrNull()?.let { a -> was.drives.lastOrNull()?.let { b -> a.start == b.start && a.km == b.km && a.runS == b.runS } } != false
            if (!same) runCatching { file(c.id)?.writeText(SnapMsg.history(h)) }
        }
        history = next
    }

    private fun loadHistory() {
        history = dir?.listFiles { f -> f.name.startsWith("history-") && f.name.endsWith(".json") }?.associate { f ->
            f.name.removePrefix("history-").removeSuffix(".json") to (runCatching { SnapMsg.readHistory(f.readText()) }.getOrNull() ?: History(emptyList(), emptyList()))
        } ?: emptyMap()
    }

    fun clearSnap() { cars = emptyList(); currentCar = ""; snapAt = 0; svcQueue.clear(); prefs.edit().remove("garage").remove("snapAt").remove("svc").apply(); loadHistory() }
    fun pick(id: String) { picked = id; prefs.edit().putString("picked", id).apply() }

    fun markDone(car: String, key: String, name: String, now: Long, cost: Float = 0f, note: String = "") {
        svcQueue.add(SvcDone(LinkRules.newId(), car, key, name, now, cost, note)); while (svcQueue.size > 20) svcQueue.removeAt(0); saveSvc()
    }
    private fun saveSvc() = prefs.edit().putString("svc", JSONArray().apply { svcQueue.forEach { put(JSONObject(SnapMsg.done(it))) } }.toString()).apply()

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("otto_phone", Context.MODE_PRIVATE)
        dir = ctx.filesDir; loadHistory()
        note = prefs.getString("note", "") ?: ""; meterUntil = prefs.getLong("meterUntil", 0); extrasAt = prefs.getLong("extrasAt", 0)
        photoAt = prefs.getLong("photoAt", 0).takeIf { photoFile?.isFile == true } ?: 0
        phoneId = prefs.getString("phoneId", null)?.takeIf { LinkRules.validId(it) } ?: LinkRules.newId().also { prefs.edit().putString("phoneId", it).apply() }
        val s = prefs.getString("secret", null)?.let { runCatching { Base64.decode(open(it), Base64.NO_WRAP) }.getOrNull() }
        if (s != null && s.size == LinkRules.SECRET_BYTES) { secret = s; tabletId = prefs.getString("tabletId", null); tabletName = prefs.getString("tabletName", null) ?: "Otto" }
        prefs.getString("garage", null)?.let { t -> Msg.parse(t)?.let { SnapMsg.readAll(it) } }?.let { cars = it.cars; currentCar = it.current; snapAt = prefs.getLong("snapAt", 0) }
        picked = prefs.getString("picked", null)
        runCatching { JSONArray(prefs.getString("svc", "[]")) }.getOrNull()?.let { a -> for (i in 0 until a.length()) SnapMsg.readDone(a.getJSONObject(i), System.currentTimeMillis())?.let { svcQueue.add(it) } }
        runCatching { JSONArray(prefs.getString("plan", "[]")) }.getOrNull()?.let { a -> for (i in 0 until a.length()) Msg.readDest(a.getJSONObject(i))?.let { plan.add(it) } }
        leaves.addAll(com.cardash.link.LeaveRules.live(com.cardash.link.LeaveRules.unpack(prefs.getString("leaves", "[]") ?: "[]"), System.currentTimeMillis()))
        backups = com.cardash.link.BackupRules.unpack(prefs.getString("backups", "[]") ?: "[]")
        guestUntil = prefs.getLong("guestUntil", 0); myName = prefs.getString("myName", "") ?: ""
        tripOut = prefs.getString("tripOut", null)?.let { Msg.parse(it) }?.let { Msg.readTrip(it) }
        lastHost = prefs.getString("lastHost", null); keep = prefs.getBoolean("keep", false)
        if (prefs.contains("parkLat")) parked = Pos(java.lang.Double.longBitsToDouble(prefs.getLong("parkLat", 0)), java.lang.Double.longBitsToDouble(prefs.getLong("parkLon", 0)), prefs.getFloat("parkAcc", 0f), 0f, prefs.getLong("parkAt", 0))
        runCatching { JSONArray(prefs.getString("recent", "[]")) }.getOrNull()?.let { a -> for (i in 0 until a.length()) Msg.readDest(a.getJSONObject(i))?.let { recent.add(it) } }
        runCatching { JSONArray(prefs.getString("queue", "[]")) }.getOrNull()?.let { a -> for (i in 0 until a.length()) Msg.readDest(a.getJSONObject(i))?.let { queue.add(it) } }
    }

    fun pair(p: Pairing) {
        secret = p.secret; tabletId = p.tabletId; tabletName = p.name
        prefs.edit().putString("secret", seal(Base64.encodeToString(p.secret, Base64.NO_WRAP))).putString("tabletId", p.tabletId).putString("tabletName", p.name).apply()
    }

    fun unpair() {
        secret = null; tabletId = null; queue.clear(); recent.clear(); lastHost = null; cars = emptyList(); currentCar = ""; picked = null; snapAt = 0; svcQueue.clear()
        prefs.edit().remove("garage").remove("snap").remove("picked").remove("svc").remove("snapAt").remove("recent").remove("secret").remove("tabletId").remove("tabletName").remove("queue").remove("lastHost").apply()
        dir?.listFiles { f -> f.name.startsWith("history-") }?.forEach { it.delete() }; history = emptyMap()
        savePark(null); saveKeep(false); clearExtras(); clearReceipts(); plan.clear(); savePlan(); dropTrip(); setRole(0)
    }

    fun savePark(p: Pos?) {
        parked = p
        prefs.edit().apply {
            if (p == null) { remove("parkLat"); remove("parkLon"); remove("parkAcc"); remove("parkAt") }
            else { putLong("parkLat", java.lang.Double.doubleToLongBits(p.lat)); putLong("parkLon", java.lang.Double.doubleToLongBits(p.lon)); putFloat("parkAcc", p.acc); putLong("parkAt", p.at) }
        }.apply()
    }
    fun saveHost(h: String) { if (h != lastHost) { lastHost = h; prefs.edit().putString("lastHost", h).apply() } }
    fun saveKeep(v: Boolean) { keep = v; prefs.edit().putBoolean("keep", v).apply() }

    fun enqueue(d: Dest) {
        queue.add(d); while (queue.size > 10) queue.removeAt(0); saveQueue()
        recent.removeAll { it.label.equals(d.label, ignoreCase = true) }; recent.add(0, d); while (recent.size > 6) recent.removeAt(recent.size - 1)
        prefs.edit().putString("recent", JSONArray().apply { recent.forEach { put(JSONObject(Msg.dest(it))) } }.toString()).apply()
    }
    fun forgetRecent(d: Dest) { recent.remove(d); prefs.edit().putString("recent", JSONArray().apply { recent.forEach { put(JSONObject(Msg.dest(it))) } }.toString()).apply() }
    fun done(id: String): Dest? {
        svcQueue.firstOrNull { it.id == id }?.let { svcQueue.remove(it); saveSvc() }
        if (tripOut?.id == id) dropTrip()
        return queue.firstOrNull { it.id == id }?.also { queue.remove(it); saveQueue() }
    }
    private fun saveQueue() = prefs.edit().putString("queue", JSONArray().apply { queue.forEach { put(JSONObject(Msg.dest(it))) } }.toString()).apply()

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
