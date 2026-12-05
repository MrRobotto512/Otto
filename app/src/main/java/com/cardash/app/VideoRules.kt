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

    /** What to hand the video search: the request without "show me", "play the" and a trailing "video". */
    fun search(query: String): String = query.trim(' ', '.', '?', '!')
        .replace(Regex("^(?:(?:can you |please )?(?:show me|play me|play|put on|watch|show))\\s+", RegexOption.IGNORE_CASE), "")
        .replace(Regex("^the\\s+", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s+(?:music )?video\\s*$", RegexOption.IGNORE_CASE), "")
        .trim(' ', '.', '?', '!')

    fun wantsLive(query: String) = Regex("\\blive\\b", RegexOption.IGNORE_CASE).containsMatchIn(query)

    /** Moving means either speed source says more than a crawl. No speed known at all counts as not moving. */
    fun moving(obdKmh: Float?, gpsMs: Float?): Boolean = (obdKmh ?: 0f) > 5f || (gpsMs ?: 0f) * 3.6f > 5f

    /** The picture is shown when the truck is not moving, or when a passenger has said they are the one watching. */
    fun picture(moving: Boolean, passenger: Boolean) = !moving || passenger

    /** YouTube's own embedded player, on a page that says which app it is in, as YouTube asks of apps. */
    fun embedPage(id: String) = "<html><body style=\"margin:0;background:#000;height:100%\"><iframe style=\"position:fixed;inset:0;width:100%;height:100%;border:0\" " +
        "src=\"https://www.youtube.com/embed/$id?autoplay=1&playsinline=1&rel=0\" allow=\"autoplay; encrypted-media; fullscreen\" referrerpolicy=\"strict-origin-when-cross-origin\"></iframe></body></html>"

    /**
     * Run in a station's page: once its player has appeared, the box holding the player is pinned over the whole
     * window, so the site's header and headlines are not what is shown. The player's own controls and adverts stay
     * inside it. Styling only; nothing is read from the page or sent anywhere. Gives up after 40 seconds.
     */
    const val FILL = "(function(){if(window.__otto)return;window.__otto=1;var n=0;var t=setInterval(function(){n++;var v=document.querySelector('video');" +
        "if(v){var r=v.getBoundingClientRect();if(r.width>50){var p=v;while(p.parentElement&&p.parentElement!==document.body){var q=p.parentElement.getBoundingClientRect();" +
        "if(Math.abs(q.width-r.width)>4||Math.abs(q.height-r.height)>4)break;p=p.parentElement}" +
        "p.style.cssText+=';position:fixed!important;top:0!important;left:0!important;width:100vw!important;height:100vh!important;z-index:2147483647!important;background:#000!important;margin:0!important;max-width:none!important;padding:0!important';" +
        "var s=document.createElement('style');s.textContent='video{width:100%!important;height:100%!important;object-fit:contain!important}';document.documentElement.appendChild(s);clearInterval(t)}}" +
        "if(n>40)clearInterval(t)},1000)})()"

    fun validId(id: String) = Regex("[A-Za-z0-9_-]{6,20}").matches(id)
}
