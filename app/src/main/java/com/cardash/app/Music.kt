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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
/** Radio channels: reading an app's list, finding the one that was asked for, and tidying what it reports. Tested in PagesTest.kt. */
object ChannelRules {
    class Channel(val number: Int, val name: String, val id: String)

    /** A list entry is a channel when its second line reads "Ch 8 • 80s on 8". Anything else (shows, episodes) is not. */
    fun parse(subtitle: String?, id: String?): Channel? {
        val m = Regex("^Ch\\s*(\\d+)\\s*[•·]\\s*(.+)$").find(subtitle?.trim().orEmpty()) ?: return null
        return Channel(m.groupValues[1].toIntOrNull() ?: return null, m.groupValues[2].trim(), id?.takeIf { it.isNotEmpty() } ?: return null)
    }

    private val filler = setOf("the", "channel", "station", "siriusxm", "sirius", "xm", "radio")
    private fun words(s: String) = s.lowercase().replace("&", " and ").replace(Regex("[^a-z0-9 ]"), " ").split(' ').filter { it.isNotEmpty() && it !in filler }

    /**
     * The channel that was asked for: by number ("8", "channel 8"), by its whole name, or by part of its name when
     * only one channel has that part. Several fits, or none, is no answer: Otto does not pick one for the driver.
     */
    /** One line each, "number, name, id" split by tabs, for keeping the list between starts. */
    fun pack(list: List<Channel>) = list.joinToString("\n") { "${it.number}\t${it.name.replace('\t', ' ')}\t${it.id}" }
    fun unpack(text: String): List<Channel> = text.split('\n').mapNotNull { l ->
        val p = l.split('\t', limit = 3)
        if (p.size < 3 || p[2].isEmpty()) null else p[0].toIntOrNull()?.let { Channel(it, p[1], p[2]) }
    }

    fun find(list: List<Channel>, said: String): Channel? {
        Regex("^(?:channel |ch )?(\\d+)$").find(said.trim().lowercase())?.let { m -> return list.firstOrNull { it.number == m.groupValues[1].toInt() } }
        val w = words(said)
        if (w.isEmpty()) return null
        list.firstOrNull { words(it.name) == w }?.let { return it }
        val part = list.filter { c -> val n = words(c.name); n.size > w.size && (0..n.size - w.size).any { i -> n.subList(i, i + w.size) == w } }
        return part.singleOrNull()
    }

    /**
     * SiriusXM reports "Artist • Song" as the title and "Show • Channel" as the artist (the channel twice when no show is on).
     * Gives the song, the line under it ("Artist · Channel") and the channel. Other shapes pass through untouched.
     */
    fun tidy(title: String?, artist: String?): Triple<String?, String?, String?> {
        val channel = artist?.substringAfterLast(" • ")?.trim()?.takeIf { it.isNotEmpty() }
        val by = title?.takeIf { " • " in it }?.substringBefore(" • ")?.trim()
        val song = if (by != null) title.substringAfter(" • ").trim() else title
        return Triple(song, listOfNotNull(by, channel).distinct().joinToString(" · ").ifEmpty { null }, channel)
    }
}

object Music {
    /**
     * [service]: the app's media browser service when its name is known; null to look it up on the tablet.
     * [channels]: a radio app. What it plays is picked from its own channel list by name or number, not searched for,
     * and a favorite is the channel, not the artist on it.
     */
    class App(val name: String, val pkg: String, val service: String?, vararg val said: String, val keeps: Boolean = true, val channels: Boolean = false)

    val APPS = listOf(
        App("Pandora", "com.pandora.android", "com.pandora.android.media.PandoraBrowserService", "pandora"),
        App("Amazon Music", "com.amazon.mp3", "com.amazon.mp3.auto.AutoMusicService", "amazon music", "amazon"),
        App("YouTube Music", PlayHelper.YTM, "com.google.android.apps.youtube.music.mediabrowser.MusicBrowserService", "youtube music", "youtube", "you tube music", "you tube"),
        // SiriusXM will not resume or search for another app (tried 2026-12-05), but it hands over its channel list,
        // and a channel picked from that list starts in the background.
        App("SiriusXM", "com.sirius", null, "sirius xm", "siriusxm", "sirius", "satellite radio", "xm radio", "xm", channels = true),
    )

    fun channelApp(pkg: String?) = APPS.any { it.pkg == pkg && it.channels }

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

    /** What the app lists under [id] in its browser, or nothing when it does not answer. */
    private suspend fun children(b: MediaBrowser, id: String): List<MediaBrowser.MediaItem> = withContext(Dispatchers.Main) {
        val done = CompletableDeferred<List<MediaBrowser.MediaItem>>()
        val cb = object : MediaBrowser.SubscriptionCallback() {
            override fun onChildrenLoaded(parentId: String, kids: MutableList<MediaBrowser.MediaItem>) { if (!done.isCompleted) done.complete(kids) }
            override fun onError(parentId: String) { if (!done.isCompleted) done.complete(emptyList()) }
        }
        runCatching { b.subscribe(id, cb) }
        val kids = withTimeoutOrNull(8000) { done.await() } ?: emptyList()
        runCatching { b.unsubscribe(id, cb) }
        kids
    }

    private val allChannels = mutableMapOf<String, List<ChannelRules.Channel>>()

    /**
     * The app's channels, read from its browser list: the "Channels" folder, whose "All" list holds the first fifty and
     * whose other folders (Music, Talk, Sports and the kinds inside them) hold the rest. [full] reads every folder,
     * all at once; one after another took 41 seconds on the tablet. The full list is kept between starts.
     */
    private suspend fun channelList(a: App, b: MediaBrowser, full: Boolean): List<ChannelRules.Channel> {
        allChannels[a.pkg]?.let { return it }
        val folders = children(b, b.root).firstOrNull { it.description.title?.toString().equals("Channels", true) }?.mediaId?.let { children(b, it) }.orEmpty()
        fun read(items: List<MediaBrowser.MediaItem>) = items.filter { it.isPlayable }.mapNotNull { ChannelRules.parse(it.description.subtitle?.toString(), it.mediaId) }
        val first = folders.firstOrNull { it.description.title?.toString().equals("All", true) }?.mediaId?.let { read(children(b, it)) }.orEmpty()
        if (!full) return first
        val found = first + kotlinx.coroutines.coroutineScope {
            folders.filter { f -> val n = f.description.title?.toString().orEmpty(); !n.equals("All", true) && !n.contains("Library", true) }
                .map { f -> async {
                    val kids = f.mediaId?.let { children(b, it) }.orEmpty()
                    read(kids) + kids.filter { it.isBrowsable }.take(60).map { k -> async { k.mediaId?.let { read(children(b, it)) }.orEmpty() } }.awaitAll().flatten()
                } }.awaitAll().flatten()
        }
        val list = found.distinctBy { it.number }.sortedBy { it.number }
        android.util.Log.i("Otto", "music: ${a.name} channel list read, ${list.size} channels")
        if (list.size > first.size) { allChannels[a.pkg] = list; Prefs.saveChannelList(a.pkg, ChannelRules.pack(list)) }
        return list
    }

    private fun channelOn(c: MediaController?) = ChannelRules.tidy(c?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE), c?.metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)).third

    /** Plays a channel by name or number; with nothing named, the last one Otto started, else the first on the list. */
    private suspend fun playChannel(a: App, q: String): String {
        val c = connect(a) ?: run {
            // not running, or it turned the dashboard away: open it once so it is up, and try again
            Apps.launch(Otto.app, a.pkg); delay(4000)
            val again = connect(a); Media.returnSoon(0)
            again ?: return "${a.name} did not answer. Open it once and check it is signed in."
        }
        val b = browser ?: return "${a.name} did not answer."
        val quick = channelList(a, b, false)
        val want = q.ifEmpty { Prefs.lastChannel(a.pkg).orEmpty() }
        // looked for in the first fifty, then in the list kept from last time, and only then by reading every folder
        val kept = ChannelRules.unpack(Prefs.channelList(a.pkg))
        val target = (if (want.isEmpty()) null else ChannelRules.find(quick, want) ?: ChannelRules.find(kept, want) ?: ChannelRules.find(channelList(a, b, true), want))
            ?: if (q.isEmpty()) quick.firstOrNull() else null
        if (target == null) return if (quick.isEmpty()) "${a.name} did not give me its channel list. Open it once and check it is signed in." else "I could not find one ${a.name} channel called $q."
        runCatching { c.transportControls.playFromMediaId(target.id, Bundle()) }
        var left = 14000L; var playing = false; var confirmed = false
        while (left > 0 && !confirmed) {
            delay(500); left -= 500
            val s = session(a)
            playing = s?.playbackState?.state == PlaybackState.STATE_PLAYING
            confirmed = playing && channelOn(s).equals(target.name, true)
        }
        Media.refresh(Otto.app)
        android.util.Log.i("Otto", "music: ${a.name} channel ${target.number} ${if (confirmed) "playing" else if (playing) "not confirmed" else "did not start"}")
        if (confirmed) Prefs.saveLastChannel(a.pkg, target.name)
        return when {
            confirmed -> "Playing ${target.name}, channel ${target.number}, on ${a.name}."
            playing -> "I asked ${a.name} for ${target.name}, but I could not confirm that is what it is playing."
            else -> "I asked ${a.name} for ${target.name}, but it did not start."
        }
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
        if (a.channels) return playChannel(a, q)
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
