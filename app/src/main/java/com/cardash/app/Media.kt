package com.cardash.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Exists only so Android lets us read the active media session (needs "notification access"). */
class MediaListener : NotificationListenerService()

/**
 * Music that a ringing or answered call stopped is started again when the call is over. Some players (Pandora) do
 * not come back by themselves after a call rings on the tablet. Fed once a second; pure, so it is tested on the PC.
 *
 * Only music that was playing within four seconds of the ring starting is owed a restart, and only if nothing is
 * playing two seconds after the call ends. A call longer than half an hour restarts nothing.
 */
class RingResume {
    private var lastPkg: String? = null
    private var lastAt = -1L
    private var ringAt = -1L
    private var owed: String? = null
    private var quietAt = -1L

    /** [playing]: the package playing music right now, or null. Returns the package to start again, when it is time. */
    fun step(now: Long, ringing: Boolean, playing: String?): String? {
        if (ringing) {
            if (ringAt < 0) { ringAt = now; owed = lastPkg?.takeIf { now - lastAt <= 4000 } }
            quietAt = -1
            return null
        }
        if (ringAt < 0) { if (playing != null) { lastPkg = playing; lastAt = now }; return null }
        if (quietAt < 0) quietAt = now
        if (playing == null && now - quietAt < 2000) return null
        val back = owed.takeIf { playing == null && now - ringAt <= 30 * 60_000L }
        ringAt = -1; owed = null; quietAt = -1
        return back
    }
}

/** Now-playing info and transport controls for whatever app is playing audio. */
object Media {
    private val ring = RingResume()
    private var ringWas = false

    /** A call is ringing or under way on the tablet: the phone mode says so, or something is playing as a ringtone or a call. */
    private fun ringing(am: AudioManager): Boolean = am.mode != AudioManager.MODE_NORMAL || runCatching {
        am.activePlaybackConfigurations.any { it.audioAttributes.usage == android.media.AudioAttributes.USAGE_NOTIFICATION_RINGTONE || it.audioAttributes.usage == android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION }
    }.getOrDefault(false)

    private fun ringTick() {
        runCatching {
            val app = Otto.app
            val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val msm = app.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            val sessions = msm.getActiveSessions(ComponentName(app, MediaListener::class.java))
            val r = ringing(am)
            if (r != ringWas) { ringWas = r; android.util.Log.i("Otto", "music: a call ${if (r) "started ringing" else "is over"}") }
            ring.step(android.os.SystemClock.elapsedRealtime(), r, sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }?.packageName)?.let { p ->
                android.util.Log.i("Otto", "music: starting $p again after the call")
                sessions.firstOrNull { it.packageName == p }?.transportControls?.play()
            }
        }
        main.postDelayed({ ringTick() }, 1000)
    }

    var hasAccess by mutableStateOf(false)
    var title by mutableStateOf<String?>(null)
    var artist by mutableStateOf<String?>(null)
    /** The radio channel that is on, for apps that play channels (SiriusXM). */
    var channel by mutableStateOf<String?>(null)
    var art by mutableStateOf<ImageBitmap?>(null)
    var playing by mutableStateOf(false)
    /** Package of the app that owns the current session. */
    var pkg by mutableStateOf<String?>(null)
    var durationMs by mutableStateOf(0L)
    var posMs = 0L
    var posAt = 0L
    var speed = 1f

    /** True when the current player offers thumbs up/down (Pandora) or like/dislike (YouTube Music). */
    var canThumb by mutableStateOf(false)
    /** What was last tapped for this track: 1 = up, -1 = down, 0 = nothing. */
    var thumbed by mutableStateOf(0)
    private var upAction: PlaybackState.CustomAction? = null
    private var downAction: PlaybackState.CustomAction? = null
    private var thumbTrack: String? = null

    /**
     * True when the current song can be started over, i.e. the player allows seeking.
     * Pandora radio does not: it advertises a "Replay" action but ignores it (tested), and has no seek or previous.
     */
    var canReplay by mutableStateOf(false)

    /** Brings the dashboard back once [pkg] has started playing, or after [timeoutMs] at the latest. */
    fun returnWhenPlaying(pkg: String, timeoutMs: Long) {
        val until = android.os.SystemClock.elapsedRealtime() + timeoutMs
        fun tick() {
            // Ask the system directly: the active-session list does not always announce a change of player.
            val started = runCatching {
                val msm = Otto.app.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
                msm.getActiveSessions(ComponentName(Otto.app, MediaListener::class.java))
                    .any { it.packageName == pkg && it.playbackState?.state == PlaybackState.STATE_PLAYING }
            }.getOrDefault(false)
            if (started) refresh(Otto.app)
            if (started || android.os.SystemClock.elapsedRealtime() >= until) returnSoon(if (started) 1500 else 0)
            else main.postDelayed({ tick() }, 1000)
        }
        main.postDelayed({ tick() }, 3000)
    }

    /**
     * Asks a music app ([pkg]) to find and play [query] through its media session, without opening its screen.
     * False when the app has no session yet (it has not been opened since the tablet started).
     */
    fun playFromSearch(pkg: String, query: String): Boolean = runCatching {
        val app = Otto.app
        val msm = app.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        val c = msm.getActiveSessions(ComponentName(app, MediaListener::class.java)).firstOrNull { it.packageName == pkg } ?: return false
        c.transportControls.playFromSearch(query, null)
        true
    }.getOrDefault(false)

    /** Starts the current song again from the beginning. */
    fun replay() { runCatching { controller?.transportControls?.seekTo(0) } }

    fun thumb(up: Boolean) {
        val a = (if (up) upAction else downAction) ?: return
        if (up && pkg == "com.pandora.android") {
            // This Pandora build answers a thumbs up with a "download this track?" prompt, which it can only
            // draw on its own screen: sent while Pandora is in the background, the thumb crashes it.
            // So bring Pandora forward first, then send the thumb once its screen is up.
            Apps.launch(Otto.app, "com.pandora.android")
            main.postDelayed({ runCatching { controller?.transportControls?.sendCustomAction(a, a.extras) } }, 1500)
            // back to the dashboard once the prompt has been answered, not on a timer that can beat the driver to it
            PlayHelper.afterPandoraPrompt { returnSoon(0) }
        } else {
            controller?.transportControls?.sendCustomAction(a, a.extras)
        }
        thumbed = if (up) 1 else -1
    }

    /** Brings the dashboard back to the front after [ms], for when another app had to be opened briefly. */
    fun returnSoon(ms: Long) {
        main.postDelayed({
            runCatching {
                Otto.app.startActivity(Intent(Otto.app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            }.onFailure { android.util.Log.w("Media", "return to dashboard failed: $it") }
        }, ms)
    }

    private var controller: MediaController? = null
    private var listening = false
    private val main = Handler(Looper.getMainLooper())
    private val cb = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = sync()
        override fun onPlaybackStateChanged(state: PlaybackState?) = sync()
        override fun onSessionDestroyed() { controller = null; sync() }
    }

    fun refresh(ctx: Context) {
        val app = ctx.applicationContext
        try {
            val msm = app.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            val cn = ComponentName(app, MediaListener::class.java)
            val list = msm.getActiveSessions(cn)
            hasAccess = true
            if (!listening) {
                msm.addOnActiveSessionsChangedListener({ pick(it) }, cn, main)
                listening = true
                main.postDelayed({ ringTick() }, 1000)
            }
            pick(list)
        } catch (e: SecurityException) {
            hasAccess = false
        }
    }

    private fun pick(list: List<MediaController>?) {
        val next = list?.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list?.firstOrNull()
        if (next?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(cb)
            controller = next
            next?.registerCallback(cb, main)
        }
        sync()
    }

    private var artBmp: android.graphics.Bitmap? = null
    private var artTrack: String? = null

    private fun sync() {
        val c = controller
        val m = c?.metadata
        title = m?.getString(MediaMetadata.METADATA_KEY_TITLE)
        artist = m?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        channel = null
        if (Music.channelApp(pkg)) ChannelRules.tidy(title, artist).let { (song, line, ch) -> title = song; artist = line; channel = ch }
        val bmp = m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        // SiriusXM sends the same cover again every few seconds, and sometimes nothing for a moment in between.
        // The picture on screen is only replaced when the cover really is a different one, so it does not flash.
        val track = "${c?.packageName}|${m?.getString(MediaMetadata.METADATA_KEY_TITLE)}"
        if (bmp == null) { if (track != artTrack) { art = null; artBmp = null } }
        else if (artBmp == null || !(bmp === artBmp || runCatching { bmp.sameAs(artBmp) }.getOrDefault(false))) {
            art = runCatching { bmp.asImageBitmap() }.getOrNull(); artBmp = bmp
        }
        artTrack = track
        val st = c?.playbackState
        val custom = st?.customActions ?: emptyList()
        fun find(vararg words: String) = custom.firstOrNull { a -> words.any { w -> a.name.toString().trim().equals(w, ignoreCase = true) } }
        upAction = find("Thumb Up", "Thumbs Up", "Like")
        downAction = find("Thumb Down", "Thumbs Down", "Dislike")
        canThumb = upAction != null && downAction != null
        canReplay = ((st?.actions ?: 0L) and PlaybackState.ACTION_SEEK_TO) != 0L
        val song = m?.getString(MediaMetadata.METADATA_KEY_TITLE)
        if (song != thumbTrack) { thumbTrack = song; thumbed = 0 }
        playing = st?.state == PlaybackState.STATE_PLAYING
        pkg = c?.packageName
        posMs = st?.position ?: 0L
        posAt = st?.lastPositionUpdateTime ?: 0L
        speed = st?.playbackSpeed?.takeIf { it > 0f } ?: 1f
        durationMs = m?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        runCatching { Favorites.noteRecent(pkg, artist, title, playing, channel) }
    }

    /** Works even without notification access. */
    fun key(ctx: Context, code: Int) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        if (!hasAccess && code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) playing = !playing
    }

    fun volume(ctx: Context, up: Boolean) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
            AudioManager.FLAG_SHOW_UI,
        )
    }
}

data class AppInfo(val label: String, val pkg: String, val icon: ImageBitmap)

/** Installed launchable apps, for the app drawer and dock. */
object Apps {
    var all by mutableStateOf(listOf<AppInfo>())
    private val scope = CoroutineScope(Dispatchers.IO)
    private val defaults = listOf(
        "com.spotify.music", "com.google.android.apps.youtube.music", "com.sirius", "com.google.android.apps.maps",
        "com.waze", "com.google.android.youtube", "com.samsung.android.dialer", "com.sec.android.app.music",
    )

    fun load(ctx: Context) {
        val app = ctx.applicationContext
        scope.launch {
            val pm = app.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val list = pm.queryIntentActivities(intent, 0)
                .filter { it.activityInfo.packageName != app.packageName }
                .distinctBy { it.activityInfo.packageName }
                .mapNotNull { ri ->
                    runCatching {
                        val d: Drawable = ri.loadIcon(pm)
                        AppInfo(ri.loadLabel(pm).toString(), ri.activityInfo.packageName, d.toBitmap(112, 112).asImageBitmap())
                    }.getOrNull()
                }
                .sortedBy { it.label.lowercase() }
            all = list
            if (!Prefs.pinsInitialised) {
                val have = list.map { it.pkg }.toSet()
                Prefs.pinned = defaults.filter { it in have }.take(5)
                Prefs.save()
            }
        }
    }

    /** Opens whichever app is playing; with nothing playing, the first music app that is installed. */
    fun openPlayer(ctx: Context) {
        val pkg = Media.pkg ?: listOf("com.pandora.android", "com.google.android.apps.youtube.music", "com.sirius", "com.spotify.music").firstOrNull { p -> all.any { it.pkg == p } } ?: return
        launch(ctx, pkg)
    }

    /** Opens Google Maps (Waze as a fallback): navigating to the current destination if there is one, else at the car's position. */
    fun openMaps(ctx: Context) {
        val dest = Nav.route?.dest
        val here = Gps.loc
        val uri = when {
            dest != null -> "google.navigation:q=${dest.lat},${dest.lon}"
            here != null -> "geo:${here.latitude},${here.longitude}?z=15"
            else -> "geo:0,0"
        }
        val ok = runCatching {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(uri)).setPackage("com.google.android.apps.maps").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        if (!ok) launch(ctx, "com.waze")
    }

    fun launch(ctx: Context, pkg: String) {
        val i = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(i) }
    }
}
