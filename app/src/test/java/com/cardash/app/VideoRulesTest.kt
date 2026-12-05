package com.cardash.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoRulesTest {
    @Test fun `the ways of asking for the saved channel`() {
        for (q in listOf("show me fox7news live news", "Fox 7", "put on fox 7 news", "watch FOX 7 Austin live", "fox7")) assertEquals(q, "Fox 7", VideoRules.channel(q)?.name)
    }
    @Test fun `other requests are not taken for the channel`() {
        for (q in listOf("play the all I want for Christmas video", "show me fox news", "fox 70s rock video", "show me the news", "")) assertNull(q, VideoRules.channel(q))
    }
    @Test fun `the search is the request without its wrapping`() {
        assertEquals("all I want for Christmas", VideoRules.search("play the all I want for Christmas video"))
        assertEquals("NASA live", VideoRules.search("show me NASA live"))
        assertEquals("Thriller", VideoRules.search("Play the Thriller music video."))
        assertEquals("how to change a tire", VideoRules.search("watch how to change a tire"))
    }
    @Test fun `live is only the whole word`() { assertTrue(VideoRules.wantsLive("show me NASA live")); assertFalse(VideoRules.wantsLive("play the Deliver Us video")) }
    @Test fun `moving needs more than a crawl from either source`() {
        assertFalse(VideoRules.moving(null, null)); assertFalse(VideoRules.moving(0f, 0.4f)); assertFalse(VideoRules.moving(4f, null))
        assertTrue(VideoRules.moving(12f, null)); assertTrue(VideoRules.moving(null, 3f)); assertTrue(VideoRules.moving(0f, 3f))
    }
    @Test fun `picture off while moving unless a passenger is watching`() {
        assertTrue(VideoRules.picture(moving = false, passenger = false)); assertFalse(VideoRules.picture(moving = true, passenger = false))
        assertTrue(VideoRules.picture(moving = true, passenger = true))
    }
    @Test fun `only a plain video id goes into the page`() {
        assertTrue(VideoRules.validId("dQw4w9WgXcQ")); assertFalse(VideoRules.validId("x\"><script>")); assertFalse(VideoRules.validId(""))
        assertTrue(VideoRules.embedPage("dQw4w9WgXcQ").contains("youtube.com/embed/dQw4w9WgXcQ?autoplay=1"))
    }
}
