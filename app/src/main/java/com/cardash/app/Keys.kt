package com.cardash.app

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The three outside services Otto uses. Each person who installs Otto brings their own free key for each;
 * a copy built for sharing has none inside it.
 */
enum class KeyKind(val id: String, val label: String, val icon: ImageVector, val powers: String, val without: String, val how: String, val site: String) {
    TOMTOM(
        "tomtom", "TomTom", Icons.Filled.Map,
        "Place search, traffic on routes and the map, speed limits.",
        "Without it: simpler search, no traffic.",
        "Free at developer.tomtom.com: make an account and copy the key from its dashboard.",
        "https://developer.tomtom.com/",
    ),
    GEMINI(
        "gemini", "Gemini", Icons.Filled.Mic,
        "Otto understanding everyday speech, and deals.",
        "Without it: fixed commands only.",
        "Free at aistudio.google.com: sign in with a Google account and choose Get API key.",
        "https://aistudio.google.com/apikey",
    ),
    YOUTUBE(
        "youtube", "YouTube", Icons.Filled.SmartDisplay,
        "Finding a video by name for \"play the ... video\".",
        "Without it: saved channels still play.",
        "Free in the Google Cloud console: make a project, enable YouTube Data API v3, create an API key.",
        "https://console.cloud.google.com/apis/library/youtube.googleapis.com",
    ),
}

/** [ok]: true = the service accepted the key, false = it refused it, null = not known (not tried, or no answer). */
class KeyCheck(val ok: Boolean?, val text: String)

/** Tested in PagesTest.kt. */
object KeyRules {
    /** A pasted or scanned key: spaces, line breaks and quotes off, and the key picked out of a "key=..." link. */
    fun clean(raw: String): String {
        var s = raw.filterNot { it.isWhitespace() }.trim('"', '\'', '`')
        Regex("[?&]key=([^&#]+)").find(s)?.let { s = it.groupValues[1] }
        return s
    }

    /** Why this cannot be a key, or null when it could be one. Whether it works is for the service to say. */
    fun problem(key: String): String? = when {
        key.isEmpty() -> "nothing to save."
        key.length < 16 -> "that is too short to be a key."
        key.length > 200 -> "that is too long to be a key."
        !key.all { it.isLetterOrDigit() || it in "_-." } -> "a key has only letters, digits, dots and dashes."
        else -> null
    }

    /** Only the last four characters, so a key on screen cannot be copied by someone looking. */
    fun mask(key: String) = if (key.length < 8) "••••" else "••••" + key.takeLast(4)

    /** What a service's answer means. The key itself is taken out of anything shown. */
    fun verdict(code: Int, body: String, key: String): KeyCheck {
        if (code in 200..299) return KeyCheck(true, "Working")
        val said = Regex("\"message\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.get(1).orEmpty()
            .replace("\\n", " ").let { if (key.isNotEmpty()) it.replace(key, "(key)") else it }.take(110)
        return when {
            code == 429 -> KeyCheck(null, "Over its allowance for now (429). The key itself may be fine.")
            code in 400..403 -> KeyCheck(false, "Refused ($code)" + if (said.isEmpty()) ": the service did not accept this key." else ": $said")
            else -> KeyCheck(null, "The service answered with error $code. Try again later.")
        }
    }
}

object Keys {
    private const val ALIAS = "otto_keys"
    private var sp: SharedPreferences? = null
    private val own = mutableStateMapOf<KeyKind, String>()
    val checks = mutableStateMapOf<KeyKind, KeyCheck>()
    /** The first-start card asking about keys is still to be shown. */
    var welcome by mutableStateOf(false)
        private set
    /** Settings should open on the Keys page. */
    var openPage by mutableStateOf(false)

    val tomtom get() = get(KeyKind.TOMTOM)
    val gemini get() = get(KeyKind.GEMINI)
    val youtube get() = get(KeyKind.YOUTUBE)

    /** The key in use: the one entered on this tablet, else one built into this copy, else blank. */
    fun get(kind: KeyKind): String = own[kind] ?: builtIn(kind)
    fun entered(kind: KeyKind) = own[kind] != null

    private fun builtIn(kind: KeyKind): String = when (kind) {
        KeyKind.TOMTOM -> BuildConfig.TOMTOM_KEY
        KeyKind.GEMINI -> BuildConfig.GEMINI_KEY
        KeyKind.YOUTUBE -> BuildConfig.YOUTUBE_KEY
    }

    fun init(ctx: Context) {
        if (sp != null) return
        val p = ctx.applicationContext.getSharedPreferences("otto_keys", Context.MODE_PRIVATE)
        sp = p
        // a stored key that no longer opens (the tablet's lock on it is gone) counts as not entered
        KeyKind.entries.forEach { k -> p.getString(k.id, null)?.let { runCatching { open(it) }.getOrNull() }?.takeIf { it.isNotEmpty() }?.let { own[k] = it } }
        welcome = !p.getBoolean("seen", false) && KeyKind.entries.any { get(it).isEmpty() }
    }

    fun set(kind: KeyKind, key: String) {
        val sealed = runCatching { seal(key) }.getOrNull() ?: return
        sp?.edit()?.putString(kind.id, sealed)?.apply()
        own[kind] = key; checks.remove(kind)
    }

    fun clear(kind: KeyKind) { sp?.edit()?.remove(kind.id)?.apply(); own.remove(kind); checks.remove(kind) }

    fun seen() { sp?.edit()?.putBoolean("seen", true)?.apply(); welcome = false }

    /** One small request to the service with the key in use, to see whether it is accepted. */
    suspend fun check(kind: KeyKind) {
        val key = get(kind)
        if (key.isEmpty()) { checks.remove(kind); return }
        checks[kind] = KeyCheck(null, "Testing…")
        checks[kind] = withContext(Dispatchers.IO) {
            try {
                val c = URL(
                    when (kind) {
                        KeyKind.TOMTOM -> "https://api.tomtom.com/search/2/geocode/Austin.json?limit=1&key=$key"
                        KeyKind.GEMINI -> "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1"
                        KeyKind.YOUTUBE -> "https://www.googleapis.com/youtube/v3/videos?part=id&id=jNQXAC9IVRw&key=$key"
                    },
                ).openConnection() as HttpURLConnection
                c.connectTimeout = 8000; c.readTimeout = 8000
                if (kind == KeyKind.GEMINI) c.setRequestProperty("x-goog-api-key", key)
                val code = c.responseCode
                val body = runCatching { (if (code >= 400) c.errorStream else c.inputStream)?.bufferedReader()?.use { it.readText().take(4000) } }.getOrNull().orEmpty()
                c.disconnect()
                KeyRules.verdict(code, body, key)
            } catch (e: Exception) {
                KeyCheck(null, "No answer from ${kind.label}. Check the internet connection and test again.")
            }
        }
    }

    private fun secret(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build(),
        )
        return g.generateKey()
    }

    private fun seal(s: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secret()) }
        return Base64.encodeToString(c.iv + c.doFinal(s.toByteArray()), Base64.NO_WRAP)
    }

    private fun open(s: String): String {
        val b = Base64.decode(s, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, b, 0, 12)) }
        return String(c.doFinal(b, 12, b.size - 12))
    }
}

/** Settings, Keys: one row per service. Fills the height; nothing scrolls. */
@Composable
fun ColumnScope.KeysPage(ctx: Context) {
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<KeyKind?>(null) }
    var typed by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    fun take(kind: KeyKind, raw: String?) {
        val k = KeyRules.clean(raw.orEmpty())
        KeyRules.problem(k)?.let { note = "${kind.label}: $it"; return }
        Keys.set(kind, k)
        if (!Keys.entered(kind)) { note = "${kind.label}: this tablet could not store the key."; return }
        note = ""; editing = null; typed = ""
        scope.launch { Keys.check(kind) }
    }
    fun paste(kind: KeyKind) {
        val clip = (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.primaryClip
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        if (text.isNullOrBlank()) note = "Nothing copied yet. Copy the key first, then tap Paste." else take(kind, text)
    }
    fun scan(kind: KeyKind) {
        runCatching {
            GmsBarcodeScanning.getClient(ctx, GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()).startScan()
                .addOnSuccessListener { take(kind, it.rawValue) }
                .addOnFailureListener { note = "The scanner could not start. Paste or type the key instead." }
        }.onFailure { note = "The scanner could not start. Paste or type the key instead." }
    }

    Box(Modifier.fillMaxWidth().height(64.dp), contentAlignment = Alignment.CenterStart) {
        val kind = editing
        if (kind == null) Text(
            "Otto uses three outside services, and each needs a free key from your own account. Add the ones you want; Otto works without any of them, with less.",
            fontSize = 15.sp, color = Dim, maxLines = 3, overflow = TextOverflow.Ellipsis,
        ) else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(typed, { typed = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("${kind.label} key") })
            Button({ take(kind, typed) }) { Text("Save", fontSize = 16.sp) }
            OutlinedButton({ editing = null; typed = ""; note = "" }) { Text("Cancel", fontSize = 16.sp) }
        }
    }
    Column(Modifier.weight(1f).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        KeyKind.entries.forEach { kind ->
            val key = Keys.get(kind)
            val mine = Keys.entered(kind)
            val check = Keys.checks[kind]
            Column(
                Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card).padding(horizontal = 16.dp, vertical = 2.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(kind.icon, null, tint = if (key.isEmpty()) Dim else Accent)
                    Text(kind.label, fontSize = 19.sp, fontWeight = FontWeight.Medium, maxLines = 1, color = Color.White)
                    Text(
                        if (mine) "Your key ${KeyRules.mask(key)}" else if (key.isNotEmpty()) "Built in" else "Not set",
                        fontSize = 14.sp, color = if (key.isEmpty()) Warn else Dim, maxLines = 1,
                    )
                    // "Working" sits beside the name; anything longer gets the line underneath
                    Text(if (check?.ok == true) check.text else "", fontSize = 14.sp, maxLines = 1, color = Good, modifier = Modifier.weight(1f))
                    if (key.isNotEmpty()) OutlinedButton({ scope.launch { Keys.check(kind) } }) { Text("Test", fontSize = 15.sp) }
                    if (mine) OutlinedButton({ Keys.clear(kind); note = "" }) { Text("Remove", fontSize = 15.sp) }
                    else {
                        if (key.isEmpty()) OutlinedButton({ runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(kind.site)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }) { Text("Get a key", fontSize = 15.sp) }
                        OutlinedButton({ paste(kind) }) { Text("Paste", fontSize = 15.sp) }
                        OutlinedButton({ note = ""; scan(kind) }) { Text("Scan", fontSize = 15.sp) }
                        OutlinedButton({ note = ""; typed = ""; editing = kind }) { Text("Type", fontSize = 15.sp) }
                    }
                }
                Text(kind.powers + " " + kind.without, fontSize = 14.sp, color = Color(0xFFD5DAE1), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                if (key.isEmpty()) Text(kind.how, fontSize = 13.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                else if (check != null && check.ok != true) Text(check.text, fontSize = 13.sp, color = if (check.ok == false) Color(0xFFFF6B5E) else Warn, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    Text(
        note.ifEmpty { "Keys stay on this tablet only, locked, and out of backups. Use counts against your own free allowance." },
        fontSize = 13.sp, color = if (note.isEmpty()) Dim else Warn, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp),
    )
}

/** First start of a copy that came without keys: say so once, and offer the Keys page. */
@Composable
fun KeysWelcome(modifier: Modifier) {
    if (!Keys.welcome) return
    Column(
        modifier.width(620.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xFF14181E)).border(1.dp, Color(0xFF2A313B), RoundedCornerShape(24.dp)).padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Welcome to Otto", fontSize = 26.sp, fontWeight = FontWeight.Medium, color = Color.White)
        Text(
            "The gauges, the map and the vehicle pages work straight away. Place search with traffic, everyday speech and video search each need a free key from your own account. It takes a few minutes, once.",
            fontSize = 17.sp, color = Color(0xFFD5DAE1),
        )
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button({ Keys.seen(); Keys.openPage = true; Ui.overlay = Overlay.SETTINGS }, Modifier.height(54.dp)) { Text("Set up keys", fontSize = 18.sp) }
            OutlinedButton({ Keys.seen() }, Modifier.height(54.dp)) { Text("Later", fontSize = 18.sp) }
        }
        Text("You can do this any time in Settings, Keys.", fontSize = 14.sp, color = Dim)
    }
}
