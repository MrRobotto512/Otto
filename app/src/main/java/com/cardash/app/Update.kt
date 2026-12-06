package com.cardash.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** One file attached to a release. [sha256] is the fingerprint GitHub lists for it, when it lists one. */
class UpdateFile(val name: String, val url: String, val size: Long, val sha256: String?)

/** One published release, as GitHub lists it. */
class UpdateRelease(val tag: String, val draft: Boolean, val files: List<UpdateFile>)

/** A release picked as the one to offer. */
class UpdatePick(val version: String, val file: UpdateFile)

/** The plain decisions of the updater, kept apart from the network and Android so they can be tested. */
object UpdateRules {
    const val REPO = "MrRobotto512/Otto"
    const val LIST = "https://api.github.com/repos/$REPO/releases?per_page=20"
    /** Downloads are only ever taken from this project's own release files. */
    const val FILES = "https://github.com/$REPO/releases/download/"

    /** "v0.2" or "0.10.1" as numbers; null when it is not a plain version. */
    fun version(tag: String): List<Int>? {
        val t = tag.trim().removePrefix("v").removePrefix("V")
        if (t.isEmpty()) return null
        return t.split('.').map { p -> p.toIntOrNull()?.takeIf { it >= 0 && p.all(Char::isDigit) } ?: return null }
    }

    /** Above 0 when [a] is the later version. Missing parts count as 0, so 0.2 equals 0.2.0. */
    fun compare(a: List<Int>, b: List<Int>): Int {
        for (i in 0 until maxOf(a.size, b.size)) {
            val d = (a.getOrNull(i) ?: 0).compareTo(b.getOrNull(i) ?: 0)
            if (d != 0) return d
        }
        return 0
    }

    fun trusted(url: String) = url.startsWith(FILES) && !url.contains("..")

    /** The latest release that has an APK from this project. Drafts, odd tags and other files are passed over, and so is the phone app's APK. */
    fun latest(list: List<UpdateRelease>): UpdatePick? = list.mapNotNull { r ->
        val v = version(r.tag) ?: return@mapNotNull null
        if (r.draft) return@mapNotNull null
        val f = r.files.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) && !it.name.contains("companion", ignoreCase = true) && trusted(it.url) && it.size > 0 } ?: return@mapNotNull null
        v to UpdatePick(r.tag.trim().removePrefix("v").removePrefix("V"), f)
    }.sortedWith { x, y -> compare(y.first, x.first) }.firstOrNull()?.second

    /** True when [pick] is later than the installed [current]. An unreadable current version is never "newer". */
    fun newer(pick: UpdatePick, current: String): Boolean {
        val c = version(current) ?: return false
        val p = version(pick.version) ?: return false
        return compare(p, c) > 0
    }

    fun sizeText(bytes: Long) = "${(bytes + 524_288) / 1_048_576} MB"

    /** "sha256:ab12…" as GitHub gives it, to bare lower-case hex; null when it is some other kind or malformed. */
    fun digest(raw: String?): String? {
        val d = raw?.trim()?.lowercase() ?: return null
        if (!d.startsWith("sha256:")) return null
        return d.removePrefix("sha256:").takeIf { h -> h.length == 64 && h.all { it in "0123456789abcdef" } }
    }

    /** Why a downloaded file must not be installed, or null when it may be. */
    fun problem(gotSize: Long, wantSize: Long, gotSha: String, wantSha: String?): String? = when {
        gotSize != wantSize -> "The download is incomplete. Try again."
        wantSha != null && !gotSha.equals(wantSha, ignoreCase = true) -> "The download does not match the published file. It was deleted."
        else -> null
    }
}

sealed class UpdateState {
    data object Idle : UpdateState()
    data object Checking : UpdateState()
    data object Current : UpdateState()
    class Found(val pick: UpdatePick) : UpdateState()
    class Downloading(val pick: UpdatePick, val percent: Int) : UpdateState()
    class Ready(val pick: UpdatePick) : UpdateState()
    class Installing(val pick: UpdatePick) : UpdateState()
    class Failed(val text: String, val pick: UpdatePick? = null) : UpdateState()
}

object Updater {
    var state by mutableStateOf<UpdateState>(UpdateState.Idle)
    private const val ACTION = "com.cardash.app.UPDATE_STATUS"
    // its own scope, so a download carries on when Settings is closed
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    fun go(work: suspend () -> Unit) { scope.launch { work() } }

    private fun file(ctx: Context) = File(File(ctx.cacheDir, "update").apply { mkdirs() }, "otto.apk")

    /** Asks GitHub for the list of releases. Nothing about the tablet or the user is sent. */
    suspend fun check() {
        state = UpdateState.Checking
        state = withContext(Dispatchers.IO) {
            try {
                val c = URL(UpdateRules.LIST).openConnection() as HttpURLConnection
                c.connectTimeout = 10000; c.readTimeout = 10000
                c.setRequestProperty("Accept", "application/vnd.github+json")
                c.setRequestProperty("User-Agent", "Otto-updater")
                val code = c.responseCode
                if (code != 200) { c.disconnect(); return@withContext UpdateState.Failed(if (code == 403 || code == 429) "GitHub is limiting requests from this network. Try again in an hour." else "GitHub answered $code. Try again later.") }
                val body = c.inputStream.bufferedReader().use { it.readText() }
                c.disconnect()
                val pick = UpdateRules.latest(parse(body))
                when {
                    pick == null -> UpdateState.Failed("No release with an install file was found.")
                    UpdateRules.newer(pick, BuildConfig.VERSION_NAME) -> UpdateState.Found(pick)
                    else -> UpdateState.Current
                }
            } catch (e: Exception) {
                UpdateState.Failed("No answer from GitHub. Check the internet connection.")
            }
        }
    }

    private fun parse(body: String): List<UpdateRelease> {
        val a = JSONArray(body)
        return (0 until a.length()).map { i ->
            val r = a.getJSONObject(i)
            val fs = r.optJSONArray("assets")
            UpdateRelease(
                r.optString("tag_name"), r.optBoolean("draft"),
                (0 until (fs?.length() ?: 0)).map { j ->
                    val f = fs!!.getJSONObject(j)
                    UpdateFile(f.optString("name"), f.optString("browser_download_url"), f.optLong("size"), UpdateRules.digest(if (f.isNull("digest")) null else f.optString("digest")))
                },
            )
        }
    }

    /** Downloads the file, checks it against what GitHub lists, and checks Android would accept it over this copy. */
    suspend fun download(ctx: Context, pick: UpdatePick) {
        state = UpdateState.Downloading(pick, 0)
        state = withContext(Dispatchers.IO) {
            val out = file(ctx)
            try {
                if (!UpdateRules.trusted(pick.file.url)) return@withContext UpdateState.Failed("The download address is not this project's.", pick)
                val c = URL(pick.file.url).openConnection() as HttpURLConnection
                c.connectTimeout = 15000; c.readTimeout = 30000
                c.setRequestProperty("User-Agent", "Otto-updater")
                if (c.responseCode != 200) { c.disconnect(); return@withContext UpdateState.Failed("The download answered ${c.responseCode}. Try again later.", pick) }
                val sha = MessageDigest.getInstance("SHA-256")
                var got = 0L; var shown = 0
                c.inputStream.use { ins ->
                    out.outputStream().use { os ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            val n = ins.read(buf); if (n < 0) break
                            os.write(buf, 0, n); sha.update(buf, 0, n); got += n
                            val p = (got * 100 / pick.file.size).toInt().coerceIn(0, 100)
                            if (p != shown) { shown = p; state = UpdateState.Downloading(pick, p) }
                        }
                    }
                }
                c.disconnect()
                val hex = sha.digest().joinToString("") { "%02x".format(it) }
                (UpdateRules.problem(got, pick.file.size, hex, pick.file.sha256) ?: fits(ctx, out))?.let { out.delete(); return@withContext UpdateState.Failed(it, pick) }
                UpdateState.Ready(pick)
            } catch (e: Exception) {
                out.delete()
                UpdateState.Failed("The download stopped. Check the internet connection and try again.", pick)
            }
        }
    }

    /** Why Android would refuse this file over the installed copy, or null. Android makes the same checks itself at install. */
    private fun fits(ctx: Context, apk: File): String? {
        val pm = ctx.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val new = pm.getPackageArchiveInfo(apk.path, flags) ?: return "The downloaded file is not an Android app."
        val old = pm.getPackageInfo(ctx.packageName, flags)
        if (new.packageName != ctx.packageName) return "The downloaded file is a different app."
        if (new.longVersionCode < old.longVersionCode) return "The downloaded file is older than this copy."
        val a = new.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet()
        val b = old.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet()
        // an archive's signers cannot always be read on older Android; then Android's own check decides
        if (a != null && b != null && a.isNotEmpty() && a != b) return "This copy of Otto was built with a different signing key, so the release cannot install over it. Uninstall Otto first, then install the release from GitHub."
        return null
    }

    fun allowed(ctx: Context) = ctx.packageManager.canRequestPackageInstalls()

    /** Opens Android's own "Install unknown apps" switch for Otto. The owner turns it on, not Otto. */
    fun askAllow(ctx: Context) {
        runCatching { ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** Hands the checked file to Android. Android then shows its own "update this app?" question. */
    suspend fun install(ctx: Context, pick: UpdatePick) {
        state = UpdateState.Installing(pick)
        withContext(Dispatchers.IO) {
            try {
                val apk = file(ctx)
                val pi = ctx.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(ctx.packageName); setSize(apk.length()) }
                val id = pi.createSession(params)
                pi.openSession(id).use { s ->
                    s.openWrite("otto", 0, apk.length()).use { os -> apk.inputStream().use { it.copyTo(os) }; s.fsync(os) }
                    val back = Intent(ctx, UpdateReceiver::class.java).setAction(ACTION)
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    s.commit(PendingIntent.getBroadcast(ctx, id, back, flags).intentSender)
                }
            } catch (e: Exception) {
                state = UpdateState.Failed("Android would not start the install.", pick)
            }
        }
    }

    /** What Android reported back about the install. */
    fun result(ctx: Context, i: Intent) {
        val pick = (state as? UpdateState.Installing)?.pick
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION") val ask = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (ask != null) runCatching { ctx.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> { file(ctx).delete(); state = UpdateState.Current }
            PackageInstaller.STATUS_FAILURE_ABORTED -> state = if (pick != null) UpdateState.Ready(pick) else UpdateState.Idle
            else -> state = UpdateState.Failed("Android did not install it: " + (i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "no reason given") + ".", pick)
        }
    }
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) = Updater.result(ctx, i)
}

/** The update row on the System page: installed version, what was found, and one button for the next step. */
@Composable
fun UpdateRow(ctx: Context) {
    val s = Updater.state
    val (line, tint) = when (s) {
        UpdateState.Idle -> "Updates come from the project's GitHub releases." to Dim
        UpdateState.Checking -> "Checking…" to Dim
        UpdateState.Current -> "This is the latest version." to Good
        is UpdateState.Found -> "Otto ${s.pick.version} is available (${UpdateRules.sizeText(s.pick.file.size)})." to Color.White
        is UpdateState.Downloading -> "Downloading Otto ${s.pick.version}: ${s.percent}%" to Color.White
        is UpdateState.Ready -> (if (Updater.allowed(ctx)) "Otto ${s.pick.version} is downloaded and checked. Otto closes while it installs." else "Otto ${s.pick.version} is downloaded. Android must first be told Otto may install apps.") to Color.White
        is UpdateState.Installing -> "Waiting for Android…" to Dim
        is UpdateState.Failed -> s.text to Warn
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Otto ${BuildConfig.VERSION_NAME}", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            Text(line, fontSize = 15.sp, color = tint)
        }
        Spacer(Modifier.width(12.dp))
        val pad = PaddingValues(horizontal = 20.dp, vertical = 14.dp)
        when (s) {
            is UpdateState.Found -> Button({ Updater.go { Updater.download(ctx, s.pick) } }, contentPadding = pad) { Text("Download", fontSize = 17.sp) }
            is UpdateState.Ready ->
                if (Updater.allowed(ctx)) Button({ Updater.go { Updater.install(ctx, s.pick) } }, contentPadding = pad) { Text("Install", fontSize = 17.sp) }
                else Button({ Updater.askAllow(ctx) }, contentPadding = pad) { Text("Allow", fontSize = 17.sp) }
            is UpdateState.Failed ->
                if (s.pick != null) OutlinedButton({ Updater.go { Updater.download(ctx, s.pick) } }, contentPadding = pad) { Text("Try again", fontSize = 17.sp) }
                else OutlinedButton({ Updater.go { Updater.check() } }, contentPadding = pad) { Text("Check again", fontSize = 17.sp) }
            UpdateState.Checking, is UpdateState.Downloading, is UpdateState.Installing -> {}
            else -> OutlinedButton({ Updater.go { Updater.check() } }, contentPadding = pad) { Text("Check for updates", fontSize = 17.sp) }
        }
    }
}
