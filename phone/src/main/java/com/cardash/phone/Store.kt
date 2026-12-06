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
import com.cardash.link.LinkRules
import com.cardash.link.Msg
import com.cardash.link.Pairing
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
    val paired get() = tabletId != null && secret != null

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("otto_phone", Context.MODE_PRIVATE)
        phoneId = prefs.getString("phoneId", null)?.takeIf { LinkRules.validId(it) } ?: LinkRules.newId().also { prefs.edit().putString("phoneId", it).apply() }
        val s = prefs.getString("secret", null)?.let { runCatching { Base64.decode(open(it), Base64.NO_WRAP) }.getOrNull() }
        if (s != null && s.size == LinkRules.SECRET_BYTES) { secret = s; tabletId = prefs.getString("tabletId", null); tabletName = prefs.getString("tabletName", null) ?: "Otto" }
        runCatching { JSONArray(prefs.getString("queue", "[]")) }.getOrNull()?.let { a -> for (i in 0 until a.length()) Msg.readDest(a.getJSONObject(i))?.let { queue.add(it) } }
    }

    fun pair(p: Pairing) {
        secret = p.secret; tabletId = p.tabletId; tabletName = p.name
        prefs.edit().putString("secret", seal(Base64.encodeToString(p.secret, Base64.NO_WRAP))).putString("tabletId", p.tabletId).putString("tabletName", p.name).apply()
    }

    fun unpair() {
        secret = null; tabletId = null; queue.clear()
        prefs.edit().remove("secret").remove("tabletId").remove("tabletName").remove("queue").apply()
    }

    fun enqueue(d: Dest) { queue.add(d); while (queue.size > 10) queue.removeAt(0); saveQueue() }
    fun done(id: String): Dest? = queue.firstOrNull { it.id == id }?.also { queue.remove(it); saveQueue() }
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
