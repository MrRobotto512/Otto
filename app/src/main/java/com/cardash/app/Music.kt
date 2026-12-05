package com.cardash.app

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Starts music in a named app without leaving the dashboard.
 *
 * Each of these apps offers the same door that a car's own screen uses (its media browser service). Otto knocks on
 * that door, and asks the app to play or to find something and play it. Only if the app will not answer is its
 * screen opened, and the dashboard brought back once it is playing.
 */
object Music {
    /**
     * [service]: the app's media browser service when its name is known; null to look it up on the tablet.
     * [keeps]: favorites and recents can replay it by asking the app for the artist. Not so for radio channels.
     */
    class App(val name: String, val pkg: String, val service: String?, vararg val said: String, val keeps: Boolean = true)

    val APPS = listOf(
        App("Pandora", "com.pandora.android", "com.pandora.android.media.PandoraBrowserService", "pandora"),
        App("Amazon Music", "com.amazon.mp3", "com.amazon.mp3.auto.AutoMusicService", "amazon music", "amazon"),
        App("YouTube Music", PlayHelper.YTM, "com.google.android.apps.youtube.music.mediabrowser.MusicBrowserService", "youtube music", "youtube", "you tube music", "you tube"),
        // SiriusXM: started and controlled like the others. Not kept as a favorite yet: what is on is a song on a channel,
        // and asking the app for the artist would not bring the channel back. Not yet tried on the tablet.
        App("SiriusXM", "com.sirius", null, "sirius xm", "siriusxm", "sirius", "satellite radio", "xm radio", "xm", keeps = false),
    )

    /** Favorites and recents are kept for this app. */
    fun keeps(pkg: String?) = APPS.any { it.pkg == pkg && it.keeps }

    private fun serviceOf(a: App): String? = a.service ?: runCatching {
        Otto.app.packageManager.queryIntentServices(android.content.Intent("android.media.browse.MediaBrowserService").setPackage(a.pkg), 0).firstOrNull()?.serviceInfo?.name
    }.getOrNull()

    /** The app a request names, by any of the ways it is said. */
    fun named(text: String): App? {
        val t = " " + text.lowercase().trim() + " "
        return APPS.firstOrNull { a -> a.said.any { t.contains(" $it ") } }
    }

    /**
     * Splits "tame impala on pandora" into what to play and where. "pandora" alone is the app with nothing named.
     * Pure, so it is tested on the PC.
     */
    fun split(request: String): Pair<String, App?> {
        val t = request.trim()
        val low = t.lowercase()
        for (a in APPS) for (s in a.said) {
            for (lead in listOf(" on ", " in ", " from ", " using ", " with ")) if (low.endsWith(lead + s)) return t.dropLast((lead + s).length).trim() to a
            for (lead in listOf("my ", "some ", "")) if (low == lead + s) return "" to a
        }
        return t to null
    }

    private fun installed(a: App) = runCatching { Otto.app.packageManager.getPackageInfo(a.pkg, 0) }.isSuccess

    private fun session(a: App): MediaController? = runCatching {
        val msm = Otto.app.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        msm.getActiveSessions(ComponentName(Otto.app, MediaListener::class.java)).firstOrNull { it.packageName == a.pkg }
    }.getOrNull()

    private var browser: MediaBrowser? = null

    /** Knocks on the app's media browser service; null when it does not answer in time or turns the dashboard away. */
    private suspend fun connect(a: App): MediaController? = withContext(Dispatchers.Main) {
        runCatching { browser?.disconnect() }
        val service = serviceOf(a)
        if (service == null) { android.util.Log.i("Otto", "music: ${a.name} offers no browser service"); return@withContext null }
        val done = CompletableDeferred<Boolean>()
        val b = MediaBrowser(Otto.app, ComponentName(a.pkg, service), object : MediaBrowser.ConnectionCallback() {
            override fun onConnected() { done.complete(true) }
            override fun onConnectionFailed() { done.complete(false) }
            override fun onConnectionSuspended() { if (!done.isCompleted) done.complete(false) }
        }, null)
        browser = b
        val ok = runCatching { b.connect(); withTimeoutOrNull(7000) { done.await() } ?: false }.getOrDefault(false)
        android.util.Log.i("Otto", "music: ${a.name} browser service ${if (ok) "answered" else "did not answer"}")
        if (ok) runCatching { MediaController(Otto.app, b.sessionToken) }.getOrNull() else null
    }

    private suspend fun waitPlaying(a: App, ms: Long, notTitle: String? = null): MediaController? {
        var left = ms
        while (left > 0) {
            val c = session(a)
            val title = c?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
            if (c?.playbackState?.state == PlaybackState.STATE_PLAYING && (notTitle == null || title != notTitle)) return c
            delay(400); left -= 400
        }
        return null
    }

    /**
     * Asks a session to play. With nothing named, a plain play; and if the app does not take that (Amazon Music does
     * not until something has been played), a search for nothing in particular, which is how a car asks for "some music".
     */
    private suspend fun start(c: MediaController, a: App, q: String, oldTitle: String?): MediaController? {
        if (q.isNotEmpty()) {
            runCatching { c.transportControls.playFromSearch(q, Bundle()) }
            // a search has to land on something new
            return waitPlaying(a, 12000, oldTitle)
        }
        runCatching { c.transportControls.play() }
        waitPlaying(a, 5000)?.let { return it }
        val canSearch = ((c.playbackState?.actions ?: 0L) and PlaybackState.ACTION_PLAY_FROM_SEARCH) != 0L
        if (!canSearch) return null
        android.util.Log.i("Otto", "music: ${a.name} did not take a plain play; asking it for any music")
        runCatching { c.transportControls.playFromSearch("", Bundle()) }
        return waitPlaying(a, 9000)
    }

    private fun nowText(c: MediaController, a: App): String {
        val m = c.metadata
        val title = m?.getString(MediaMetadata.METADATA_KEY_TITLE)
        val artist = m?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        return if (title.isNullOrBlank()) "${a.name} is playing." else "${a.name} is playing $title${if (artist.isNullOrBlank()) "" else " by $artist"}."
    }

    /**
     * Plays [query] in [a], or just starts it when nothing is named. The answer says what the app is actually playing,
     * read back from the app, and says so plainly when it could not be started.
     */
    suspend fun play(a: App, query: String): String {
        if (!installed(a)) return "${a.name} is not installed on this tablet."
        val q = query.trim()
        val before = session(a)
        val wasPlaying = before?.playbackState?.state == PlaybackState.STATE_PLAYING
        val oldTitle = if (wasPlaying) before?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) else null
        val c = before ?: connect(a)
        if (c != null) {
            val now = start(c, a, q, oldTitle)
            Media.refresh(Otto.app)
            android.util.Log.i("Otto", "music: ${a.name} ${if (q.isEmpty()) "play" else "search"} in the background ${if (now != null) "worked" else "did not start"}")
            if (now != null) return (if (q.isEmpty()) "" else "Asked ${a.name} for $q. ") + nowText(now, a)
            if (q.isNotEmpty() && wasPlaying && a.pkg != PlayHelper.YTM) return "${a.name} did not change what it is playing for \"$q\". " + (session(a)?.let { nowText(it, a) } ?: "")
        }
        // the app would not start from behind the dashboard: open its screen, and come back once it plays
        if (a.pkg == PlayHelper.YTM && q.isNotEmpty()) return OttoActions.playOnYouTubeMusic(q)
        Apps.launch(Otto.app, a.pkg)
        delay(2500)
        val now = session(a)?.let { start(it, a, q, null) } ?: waitPlaying(a, 8000)
        Media.returnSoon(if (now != null) 800 else 0)
        Media.refresh(Otto.app)
        android.util.Log.i("Otto", "music: ${a.name} opened on screen, ${if (now != null) "playing" else "not playing"}")
        return when {
            now == null -> "I opened ${a.name} but it did not start playing."
            q.isEmpty() -> nowText(now, a)
            else -> "I opened ${a.name}. " + nowText(now, a) + " I could not confirm it is what you asked for."
        }
    }
}
