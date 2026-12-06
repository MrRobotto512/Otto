package com.cardash.app

/**
 * The decisions behind the video window that do not need Android: which saved channel a request means, what to
 * search for otherwise, and when the picture may be shown. Tested in VideoRulesTest.kt.
 */
object VideoRules {
    class Channel(val name: String, val url: String)

    /** Live channels opened by name, without a search. */
    val CHANNELS = listOf(Channel("Fox 7", "https://www.fox7austin.com/live"))

    private val FILLER = setOf("show", "me", "play", "put", "on", "watch", "the", "a", "live", "news", "video", "videos", "tv", "channel", "stream", "please", "austin", "music")
    private fun words(s: String) = s.lowercase().replace(Regex("[^a-z0-9 ]"), " ").split(' ').filter { it.isNotBlank() }
    // "fox7news" said as one word still means "fox 7": filler stuck on the end comes off as well
    private fun key(s: String) = words(s).filter { it !in FILLER }.joinToString("").replace(Regex("(?:news|live|tv)+$"), "")

    /** The saved channel a request names, or null. "fox7news live news", "Fox 7" and "fox seven"-free spellings all match "Fox 7". */
    fun channel(query: String, list: List<Channel> = CHANNELS): Channel? {
        val q = key(query)
        if (q.isEmpty()) return null
        return list.firstOrNull { key(it.name) == q }
    }

    private val ASK = setOf("play", "show", "watch", "see", "put", "pull", "up", "on", "me", "us", "the", "a", "its", "music", "video", "official", "for", "of", "to", "in", "pop", "popup", "window", "please", "can", "could", "you", "i", "want", "wanna", "lets", "let")
    private val THIS = setOf("this", "that", "it", "song", "track", "one", "current", "currently", "whats", "what", "thats", "is", "playing", "now", "right", "were", "we", "are", "listening", "hearing")

    /**
     * True when a video request names no song of its own and so means the one playing: "play the music video",
     * "show the video for this song", "watch the video for what's playing". Any other word makes it a named request.
     */
    fun meansNowPlaying(query: String): Boolean {
        val words = query.lowercase().replace("'", "").replace("’", "").split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        return "video" in words && words.all { it in ASK || it in THIS }
    }

    /**
     * The search for the music video of the song the player reports, or null when it reports no song or no artist:
     * a title alone could be anyone's, and Otto does not guess. [artistLine] may carry a station after " · ".
     */
    fun songSearch(title: String?, artistLine: String?): String? {
        val song = title.orEmpty().replace(Regex("""\s*\(\d{2,4}\)\s*$"""), "").trim()
        val artist = artistLine.orEmpty().substringBefore(" · ").trim()
        if (song.isEmpty() || artist.isEmpty() || artist.equals(song, ignoreCase = true)) return null
        return "$artist $song official music video"
    }

    /** What to hand the video search: the request without "show me", "play the" and a trailing "video". */
    fun search(query: String): String = query.trim(' ', '.', '?', '!')
        .replace(Regex("^(?:(?:can you |please )?(?:show me|play me|play|put on|watch|show))\\s+", RegexOption.IGNORE_CASE), "")
        .replace(Regex("^the\\s+", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s+(?:music )?video\\s*$", RegexOption.IGNORE_CASE), "")
        .trim(' ', '.', '?', '!')

    /** At most this many saved channels: the list is shown on one page. */
    const val MAX_CHANNELS = 5

    /** A typed web address made ready to open, or null when it is not one. Only secure (https) pages are opened. */
    fun cleanUrl(typed: String): String? {
        val t = typed.trim()
        val u = when {
            t.startsWith("https://", ignoreCase = true) -> "https://" + t.substring(8)
            t.startsWith("http://", ignoreCase = true) -> "https://" + t.substring(7)
            t.contains("://") || t.contains(':') && t.substringAfter(':').firstOrNull()?.isDigit() != true -> return null
            else -> "https://$t"
        }
        val host = u.removePrefix("https://").substringBefore('/').substringBefore('?')
        if (u.any { it.isWhitespace() } || !Regex("[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(?::\\d+)?").matches(host)) return null
        return u
    }

    /** Saved channels as one line of text each ("name|address"), and back. Bad lines are dropped. */
    fun pack(list: List<Channel>) = list.joinToString("\n") { it.name.replace("|", " ").replace("\n", " ") + "|" + it.url }
    fun unpack(text: String): List<Channel> = text.split('\n').mapNotNull { l ->
        val name = l.substringBefore('|').trim(); val url = cleanUrl(l.substringAfter('|', ""))
        if (name.isEmpty() || url == null) null else Channel(name, url)
    }.take(MAX_CHANNELS)

    fun wantsLive(query: String) = Regex("\\blive\\b", RegexOption.IGNORE_CASE).containsMatchIn(query)

    /** Moving means either speed source says more than a crawl. No speed known at all counts as not moving. */
    fun moving(obdKmh: Float?, gpsMs: Float?): Boolean = (obdKmh ?: 0f) > 5f || (gpsMs ?: 0f) * 3.6f > 5f

    /** The picture is shown when the truck is not moving, or when a passenger has said they are the one watching. */
    fun picture(moving: Boolean, passenger: Boolean) = !moving || passenger

    /** YouTube's own embedded player, on a page that says which app it is in, as YouTube asks of apps. */
    fun embedPage(id: String) = "<html><body style=\"margin:0;background:#000;height:100%\"><iframe style=\"position:fixed;inset:0;width:100%;height:100%;border:0\" " +
        "src=\"https://www.youtube.com/embed/$id?autoplay=1&playsinline=1&rel=0\" allow=\"autoplay; encrypted-media; fullscreen\" referrerpolicy=\"strict-origin-when-cross-origin\"></iframe></body></html>"

    /**
     * Run in a station's page: once its player has appeared, everything on the page except the player is hidden and
     * the player is stretched over the whole window, so the site's header and headlines are not what is shown. The
     * player's own controls and adverts stay inside it, and its sound is switched on, since stations start muted.
     * Nothing is read from the page or sent anywhere.
     * Gives up after 40 seconds.
     */
    const val FILL = "(function(){if(window.__otto)return;window.__otto=1;var n=0;var t=setInterval(function(){n++;var v=document.querySelector('video');" +
        "if(v){var r=v.getBoundingClientRect();if(r.width>50){var p=v;while(p.parentElement&&p.parentElement!==document.body){var q=p.parentElement.getBoundingClientRect();" +
        "if(Math.abs(q.width-r.width)>4||Math.abs(q.height-r.height)>4)break;p=p.parentElement;if(p!==v)p.setAttribute('data-otto','i')}p.setAttribute('data-otto','p');" +
        "var a=p;while(a.parentElement){var m=a.parentElement;for(var i=0;i<m.children.length;i++){var c=m.children[i];if(c!==a&&!/^(SCRIPT|STYLE|LINK|HEAD)$/.test(c.tagName))c.setAttribute('data-otto','x')}" +
        "a=m;if(a===document.documentElement)break;a.setAttribute('data-otto','a')}" +
        "var s=document.createElement('style');s.textContent='[data-otto=x]{display:none!important}[data-otto=a],[data-otto=p],[data-otto=i]{display:block!important;position:static!important;margin:0!important;padding:0!important;border:0!important;" +
        "width:100%!important;max-width:none!important;min-width:0!important;height:var(--otto-h)!important;max-height:none!important;min-height:0!important;overflow:hidden!important;transform:none!important;float:none!important;background:#000!important}" +
        "[data-otto=p],[data-otto=i]{position:relative!important}[data-otto] video{width:100%!important;height:100%!important;object-fit:contain!important}html{overflow:hidden!important}';" +
        "document.documentElement.appendChild(s);var z=function(){document.documentElement.style.setProperty('--otto-h',window.innerHeight+'px')};z();window.addEventListener('resize',z);window.scrollTo(0,0);var k=0;var u=setInterval(function(){k++;try{var w=document.querySelector('video');if(w&&w.muted)w.muted=false}catch(e){}if(k>15)clearInterval(u)},1000);clearInterval(t)}}if(n>40)clearInterval(t)},1000)})()"

    fun validId(id: String) = Regex("[A-Za-z0-9_-]{6,20}").matches(id)
}
