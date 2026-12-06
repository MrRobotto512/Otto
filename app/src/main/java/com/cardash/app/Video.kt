package com.cardash.app

import android.annotation.SuppressLint
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The video window: a saved live channel or a YouTube video the driver asked for, in a pop-up over the dashboard
 * that can go full screen.
 *
 * The picture is covered whenever the truck is moving, unless someone has pressed "A passenger is watching" for
 * this video; the sound carries on either way. Requests go out only when a video is asked for: the search words to
 * YouTube's search service, then the player or the station's own page loads in the window.
 */
object Video {
    /** [page] is a web address to open as it is; [yt] a YouTube video to show in YouTube's embedded player. */
    class Item(val title: String, val page: String?, val yt: String?)

    var now by mutableStateOf<Item?>(null)
        private set
    var full by mutableStateOf(false)
    var passenger by mutableStateOf(false)
    private var pausedMusic = false

    suspend fun show(query: String): String {
        if (query.isBlank()) return "Say what to show."
        val ch = VideoRules.channel(query, Prefs.channels)
        val item = if (ch != null) Item(ch.name, ch.url, null) else {
            val key = Keys.youtube
            if (key.isEmpty()) return "Video search is not set up yet: it needs a YouTube search key. Saved channels work without one."
            // "the video for this song": search for what the audio player says is on
            val song = VideoRules.meansNowPlaying(query)
            val q = if (song) {
                if (Media.title.isNullOrBlank()) return "Nothing is playing, so I do not know which song you mean."
                VideoRules.songSearch(Media.title, if (Media.channel != null) Media.artist?.takeIf { it.contains(" · ") } else Media.artist)
                    ?: return "The player is not showing a song and an artist right now, so I cannot look up its video."
            } else VideoRules.search(query)
            val found = try {
                withContext(Dispatchers.IO) {
                    val url = "https://www.googleapis.com/youtube/v3/search?part=snippet&type=video&videoEmbeddable=true&maxResults=1" +
                        (if (VideoRules.wantsLive(query)) "&eventType=live" else "") + "&q=" + java.net.URLEncoder.encode(q, "UTF-8") + "&key=" + key
                    val it0 = JSONObject(Nav.httpGet(url)).optJSONArray("items")?.optJSONObject(0)
                    val id = it0?.optJSONObject("id")?.optString("videoId").orEmpty()
                    val title = android.text.Html.fromHtml(it0?.optJSONObject("snippet")?.optString("title").orEmpty(), android.text.Html.FROM_HTML_MODE_LEGACY).toString()
                    if (VideoRules.validId(id)) Item(title.ifBlank { q }, null, id) else null
                }
            } catch (e: Exception) {
                android.util.Log.i("Otto", "video search failed: ${e.message?.take(120)?.replace(key, "…")}")
                return "The video search failed. There may be no connection, or the search key was refused."
            }
            found ?: return "I found no video for $q that can be played here."
        }
        if (Media.playing) { pausedMusic = true; runCatching { OttoActions.run("media_control", JSONObject().put("action", "pause")) } }
        passenger = false
        now = item
        val moving = VideoRules.moving(if (Obd.live) Obd.data.speedKmh else null, Gps.loc?.speed)
        return "Showing ${item.title}." + if (moving) " The picture is off while the truck is moving; the sound plays." else ""
    }

    suspend fun window(action: String): String {
        if (now == null) return "No video is showing."
        return when (action.lowercase().trim()) {
            "full", "fullscreen", "full screen", "big" -> { full = true; "Full screen." }
            "small", "window", "popup", "pop up", "pop-up" -> { full = false; "Back to the small window." }
            "close", "stop", "off" -> { close(); "Video closed." }
            else -> "Say full screen, small, or close."
        }
    }

    suspend fun close() {
        now = null; full = false; passenger = false
        if (pausedMusic) { pausedMusic = false; runCatching { OttoActions.run("media_control", JSONObject().put("action", "play")) } }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BoxScope.VideoLayer() {
    val item = Video.now ?: return
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val moving = VideoRules.moving(if (Obd.live) Obd.data.speedKmh else null, Gps.loc?.speed)
    val picture = VideoRules.picture(moving, Video.passenger)
    val shape = RoundedCornerShape(if (Video.full) 0.dp else 18.dp)
    val frame = if (Video.full) Modifier.fillMaxSize() else Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 14.dp).size(560.dp, 362.dp)
    Column(frame.clip(shape).background(Color(0xFF0B0E13)).border(1.dp, Color(0x33FFFFFF), shape).clickable(enabled = false) {}) {
        Row(Modifier.fillMaxWidth().height(46.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(item.title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (moving && Video.passenger) Text("Passenger watching", fontSize = 12.sp, color = Color(0xFFFFB74D), modifier = Modifier.padding(end = 6.dp))
            Icon(if (Video.full) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen, if (Video.full) "Small window" else "Full screen", Modifier.clip(RoundedCornerShape(50)).clickable { Video.full = !Video.full }.padding(9.dp).size(26.dp), tint = Color.White)
            Icon(Icons.Filled.Close, "Close video", Modifier.clip(RoundedCornerShape(50)).clickable { scope.launchClose() }.padding(9.dp).size(26.dp), tint = Color.White)
        }
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black)) {
            key(item) {
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val web = remember {
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        // links stay in this window. On a station's page the picture is made to fill the window, so the
                        // site's header and headlines are not what is shown; a page with no video of its own is left as it is.
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView, url: String?) {
                                if (item.page != null) view.evaluateJavascript(VideoRules.FILL, null)
                            }
                        }
                        webChromeClient = WebChromeClient()
                        setBackgroundColor(android.graphics.Color.BLACK)
                        if (item.yt != null) loadDataWithBaseURL("https://" + ctx.packageName, VideoRules.embedPage(item.yt), "text/html", "utf-8", null)
                        else loadUrl(item.page ?: "about:blank")
                    }
                }
                DisposableEffect(Unit) { onDispose { web.stopLoading(); web.loadUrl("about:blank"); web.destroy() } }
                AndroidView({ web }, Modifier.fillMaxSize())
            }
            if (!picture) Column(Modifier.fillMaxSize().background(Color(0xFF0B0E13)).clickable(enabled = false) {}, verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Picture is off while moving", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                Spacer(Modifier.height(6.dp))
                Text("The sound is still playing. The picture comes back when the truck stops.", fontSize = 14.sp, color = Color(0xFFAAB2BD), textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
                Spacer(Modifier.height(16.dp))
                OutlinedButton({ Video.passenger = true }) { Text("A passenger is watching", fontSize = 15.sp) }
            }
        }
    }
}

/** Settings: the saved channels, with one to add. Kept to one page. */
@Composable
fun VideoChannelsDialog(onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    val list = Prefs.channels
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { androidx.compose.material3.TextButton(onClose) { Text("Done", fontSize = 16.sp) } },
        title = { Text("Video channels") },
        text = {
            Column {
                Text("Say \"show me\" and a channel's name to open its page in the video window.", fontSize = 14.sp, color = Color(0xFFAAB2BD))
                if (list.isEmpty()) Text("No channels saved.", fontSize = 15.sp, modifier = Modifier.padding(top = 10.dp))
                list.forEach { c ->
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(c.name, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(c.url.removePrefix("https://"), fontSize = 12.sp, color = Color(0xFFAAB2BD), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        androidx.compose.material3.TextButton({ Prefs.saveChannels(list - c) }) { Text("Remove", fontSize = 14.sp) }
                    }
                }
                if (list.size < VideoRules.MAX_CHANNELS) {
                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.OutlinedTextField(name, { name = it.take(24); problem = null }, Modifier.weight(0.8f), singleLine = true, label = { Text("Name") })
                        androidx.compose.material3.OutlinedTextField(address, { address = it.take(200); problem = null }, Modifier.weight(1.4f), singleLine = true, label = { Text("Web address") })
                        OutlinedButton({
                            val url = VideoRules.cleanUrl(address)
                            problem = when {
                                name.isBlank() -> "Give it a name to say."
                                url == null -> "That is not a web address."
                                VideoRules.channel(name, list) != null -> "A channel with that name is already saved."
                                else -> { Prefs.saveChannels(list + VideoRules.Channel(name.trim(), url)); name = ""; address = ""; null }
                            }
                        }) { Text("Add", fontSize = 15.sp) }
                    }
                    problem?.let { Text(it, fontSize = 13.sp, color = Color(0xFFFFB74D), modifier = Modifier.padding(top = 4.dp)) }
                } else Text("That is the most that can be saved. Remove one to add another.", fontSize = 13.sp, color = Color(0xFFAAB2BD), modifier = Modifier.padding(top = 8.dp))
            }
        },
    )
}

private fun kotlinx.coroutines.CoroutineScope.launchClose() { launch { Video.close() } }
