package com.cardash.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PagesTest {
    @Test fun `song position moves on only while playing and stays inside the song`() {
        assertEquals(65_000L, AudioRules.position(60_000, 1_000, 6_000, 1f, true, 200_000))
        assertEquals(60_000L, AudioRules.position(60_000, 1_000, 6_000, 1f, false, 200_000))
        assertEquals(200_000L, AudioRules.position(199_000, 1_000, 60_000, 1f, true, 200_000))
        assertEquals(60_000L, AudioRules.position(60_000, 0, 6_000, 1f, true, 200_000))
        // a player that gives no length (radio) gets no bar
        assertNull(AudioRules.position(60_000, 1_000, 6_000, 1f, true, 0))
        assertNull(AudioRules.position(-1, 1_000, 6_000, 1f, true, 200_000))
    }
    @Test fun `times read as a clock`() {
        assertEquals("0:00", AudioRules.clock(0)); assertEquals("3:07", AudioRules.clock(187_000)); assertEquals("1:02:07", AudioRules.clock(3_727_000))
    }
    @Test fun `volume as a percentage`() {
        assertEquals(0, AudioRules.percent(0, 15)); assertEquals(100, AudioRules.percent(15, 15)); assertEquals(46, AudioRules.percent(7, 15)); assertEquals(0, AudioRules.percent(3, 0))
    }
    @Test fun `climate shows a dash for anything not read`() {
        val t = { c: Float -> "${c.toInt()} C" }
        val none = ClimateRules.facts(null, null, null, null, null, temp = t)
        assertEquals(listOf("A/C", "Fan", "Air to", "Recirculate", "Outside"), none.map { it.label })
        assertEquals(listOf<String?>(null, null, null, null, null), none.map { it.value })
        val some = ClimateRules.facts(fanOn = true, acOn = false, fanSpeed = null, ambientC = null, weatherC = 22f, temp = t)
        assertEquals(listOf("Off", "On", null, null, "22 C"), some.map { it.value })
        assertEquals("Weather service, not the vehicle", some[4].source)
        // the vehicle's own sensor and the climate module's fan speed win when they are read
        val full = ClimateRules.facts(true, true, 4, 18f, 22f, temp = t)
        assertEquals("Speed 4", full[1].value); assertEquals("18 C", full[4].value); assertEquals("The vehicle's own sensor", full[4].source)
    }
    @Test fun `favorites survive being stored and unknown apps are dropped`() {
        val list = listOf(Favorites.Item("com.pandora.android", "Tame Impala"), Favorites.Item("com.amazon.mp3", "My Soundtrack"))
        val back = Favorites.unpack(Favorites.pack(list))
        assertEquals(list.map { it.pkg to it.query }, back.map { it.pkg to it.query })
        assertEquals("Pandora", Favorites.app(back[0]).name)
        assertEquals(0, Favorites.unpack("").size); assertEquals(0, Favorites.unpack("com.unknown.app|Jazz\ncom.pandora.android|").size)
        assertEquals(Favorites.MAX, Favorites.unpack((1..9).joinToString("\n") { "com.pandora.android|Station $it" }).size)
    }
    @Test fun `what is playing becomes a favorite by its artist, in the app playing it`() {
        val i = Favorites.from("com.pandora.android", " Tame Impala ", "Let It Happen")!!
        assertEquals("Tame Impala", i.query); assertEquals("com.pandora.android", i.pkg)
        assertEquals("Let It Happen", Favorites.from("com.amazon.mp3", "", "Let It Happen")!!.query)
        // nothing playing, or an app Otto cannot start again, gives nothing to keep
        assertNull(Favorites.from(null, "A", "B")); assertNull(Favorites.from("com.spotify.music", "A", "B")); assertNull(Favorites.from("com.pandora.android", null, " "))
    }
    @Test fun `recents keep the newest first, once each`() {
        fun p(q: String) = Favorites.Item("com.pandora.android", q)
        var r = listOf<Favorites.Item>()
        for (q in listOf("A", "B", "a", "C")) r = Favorites.pushed(r, p(q), 3)
        assertEquals(listOf("C", "a", "B"), r.map { it.query })
        assertEquals(listOf("D", "C", "a"), Favorites.pushed(r, p("D"), 3).map { it.query })
    }
    @Test fun `the row shows favorites first and fills up with recents not already kept`() {
        fun p(q: String) = Favorites.Item("com.pandora.android", q)
        val t = Favorites.tiles(listOf(p("A"), p("B")), listOf(p("b"), p("C"), p("D"), p("E")))
        assertEquals(listOf("A" to true, "B" to true, "C" to false, "D" to false), t.map { it.first.query to it.second })
        assertEquals(0, Favorites.tiles(emptyList(), emptyList()).size)
        // the same artist in another app is a different thing to play
        assertEquals(2, Favorites.tiles(listOf(p("A")), listOf(Favorites.Item("com.amazon.mp3", "A"))).size)
    }
    @Test fun `the page wash is a dark version of the cover colour`() {
        assertEquals(0xFF0E0E0E.toInt(), AudioRules.wash(0xFF000000.toInt()))
        assertEquals(0xFF6B0E0E.toInt(), AudioRules.wash(0xFFFF0000.toInt()))
        assertEquals(0xFF6B6B6B.toInt(), AudioRules.wash(0xFFFFFFFF.toInt()))
    }
    @Test fun `climate colours run cold to hot and air moves only when the fan is known on`() {
        assertEquals(0xFF63B3FF, ClimateRules.tint(18f)); assertEquals(0xFFFFD9A8, ClimateRules.tint(22.2f)); assertEquals(0xFFFF6B5A, ClimateRules.tint(28f))
        assertEquals(false, ClimateRules.airMoving(null, null)); assertEquals(true, ClimateRules.airMoving(true, null)); assertEquals(false, ClimateRules.airMoving(true, 0)); assertEquals(true, ClimateRules.airMoving(null, 2))
        assertEquals(0, ClimateRules.fanBars(null)); assertEquals(3, ClimateRules.fanBars(3)); assertEquals(7, ClimateRules.fanBars(12))
    }

    @Test fun swipeOnTheCover() {
        assertEquals(-1, AudioRules.swipe(-200f, 600f))
        assertEquals(1, AudioRules.swipe(150f, 600f))
        assertEquals(0, AudioRules.swipe(-100f, 600f))
        assertEquals(0, AudioRules.swipe(100f, 600f))
        assertEquals(0, AudioRules.swipe(500f, 0f))
    }

    @Test fun airDirectionIsNamedOnlyWhenRead() {
        assertEquals("Air to face vents and feet", ClimateRules.airText(AirMode.FACE_FEET, true, true))
        assertEquals("Fan off  ·  set to windshield defrost", ClimateRules.airText(AirMode.DEFROST, false, true))
        assertEquals("Set to feet", ClimateRules.airText(AirMode.FEET, false, false))
        assertTrue(ClimateRules.airText(null, true, true).startsWith("Fan is on"))
        assertTrue(ClimateRules.airText(null, false, false).contains("not read"))
        assertTrue(AirMode.FEET_DEFROST.feet && AirMode.FEET_DEFROST.defrost && !AirMode.FEET_DEFROST.face)
        assertEquals(AirMode.FACE, ClimateRules.demoMode(5))
    }

    @Test fun climateListenReadsMonitorLines() {
        assertEquals(0x54A, ClimateTests.frameId("54A 3C 3E 7F 80 48 48 00 5A"))
        assertNull(ClimateTests.frameId("BUFFER FULL"))
        assertNull(ClimateTests.frameId("54A"))
        assertNull(ClimateTests.frameId("SEARCHING..."))
        assertTrue(ClimateTests.listenSummary(mapOf(0x54A to 12, 0x54B to 12), 40).contains("found 54A 54B (settings are broadcast)"))
        assertTrue(ClimateTests.listenSummary(mapOf(0x35D to 3), 40).endsWith("found 35D"))
        assertTrue(ClimateTests.listenSummary(emptyMap(), 40).contains("none of the climate messages among 40"))
        assertTrue(ClimateTests.listenSummary(emptyMap(), 0).contains("proves nothing"))
    }

    @Test fun ventDoorTestReadsThePage() {
        val p = ClimateTests.page("015\r0: 61 02 00 00 B0 80\r1: 10 12 78 5A 00 00 00\r2: 33 80 80 80 CC 00 00\r")
        assertEquals(0x61, p!![0])
        assertEquals(0x33, p[ClimateTests.MODE_BYTE])
        assertEquals(0xCC, p[ClimateTests.DEFROST_BYTE])
        assertNull(ClimateTests.page("NO DATA"))
        assertNull(ClimateTests.settled(listOf(1, 2, 3)))
        assertEquals(51, ClimateTests.settled(listOf(200, 150, 90, 52, 51, 51, 50, 51)))
        assertEquals("mode door 1.0 — V", ClimateTests.doorSummary(listOf(List(6) { 51 }, emptyList())))
    }

    @Test fun busRecorderListsOnlyWhatIsNotWorkingYet() {
        assertFalse(BusRules.listed("Driver door", recorded = false, builtIn = true, used = false, recordingNow = false))
        assertFalse(BusRules.listed("Tailgate", recorded = true, builtIn = true, used = true, recordingNow = false))
        assertTrue(BusRules.listed("Fan speed", recorded = true, builtIn = false, used = false, recordingNow = false))
        assertTrue(BusRules.listed("Hood", recorded = false, builtIn = false, used = false, recordingNow = false))
        assertTrue(BusRules.listed("Tailgate", recorded = true, builtIn = true, used = true, recordingNow = true))
    }

    private fun hex(s: String) = s.split(' ').map { it.toInt(16) }.toIntArray()

    @Test fun climateBroadcastAsSeenOnTheArmada() {
        // auto, A/C on, dual on, driver 60 passenger 61
        var c = ClimateBus.decode(hex("3C 3E 7F 80 3C 3D 00 49"), hex("59 84 09 E4 00 00 00 00"))!!
        assertEquals(60f, c.driverC!! * 1.8f + 32f, 0.01f); assertEquals(61f, c.passengerC!! * 1.8f + 32f, 0.01f)
        assertEquals(AirMode.FACE, c.mode); assertEquals(true, c.auto); assertEquals(true, c.ac); assertEquals(true, c.dual); assertEquals(false, c.off); assertEquals(true, c.fanOn)
        assertEquals(5, c.fan); assertEquals(false, c.recirc)
        // each direction MODE stepped through, A/C off
        val seen = listOf("10" to AirMode.FEET_DEFROST, "04" to AirMode.FACE, "08" to AirMode.FACE_FEET, "0C" to AirMode.FEET, "34" to AirMode.DEFROST)
        for ((b, m) in seen) assertEquals(m, ClimateBus.decode(null, hex("42 $b 04 E4 00 00 00 00"))!!.mode)
        c = ClimateBus.decode(null, hex("42 04 04 24 00 00 00 00"))!!
        assertEquals(false, c.ac); assertEquals(false, c.auto); assertEquals(false, c.dual); assertNull(c.driverC)
        // windshield defrost: the A/C bits are half set, so A/C is not claimed either way
        assertNull(ClimateBus.decode(null, hex("72 34 04 24 00 00 00 00"))!!.ac)
        // the seven fan steps as recorded, lowest to highest, and the recirculate button
        for ((i, raw) in listOf("02", "04", "06", "08", "0A", "0C", "0E").withIndex()) assertEquals(i + 1, ClimateBus.decode(null, hex("42 04 $raw E4 00 00 00 00"))!!.fan)
        assertEquals(true, ClimateBus.decode(null, hex("42 04 04 D2 00 00 00 02"))!!.recirc)
        assertNull(ClimateBus.decode(null, hex("42 04 1F C0 00 00 00 00"))!!.let { it.fan ?: it.recirc })
        // off: nothing but "off" is claimed
        c = ClimateBus.decode(hex("3C 3E 7F 80 3C 3D 00 49"), hex("F2 00 00 24 00 00 00 02"))!!
        assertEquals(true, c.off); assertNull(c.mode); assertNull(c.ac); assertEquals(false, c.fanOn)
        // a direction never seen, a temperature outside the dial, and Celsius are all left blank
        assertNull(ClimateBus.decode(null, hex("42 20 04 E4 00 00 00 00"))!!.mode)
        assertNull(ClimateBus.decode(hex("3C 3E 7F 80 00 FF 00 49"), null)!!.driverC)
        assertNull(ClimateBus.decode(hex("3C 3E 7F 40 3C 3D 00 49"), null)!!.driverC)
        assertNull(ClimateBus.decode(null, null))
    }

    @Test fun climateLinesArePickedOutOfWhatWasHeard() {
        val lines = listOf("54A 3C 3E 7F 80 45 45 00 49", "54B 59 84 07 24 00 00 00 02", "54B 59 84 07", "540 60 40 00 05 00 80 24 00", "54B 5A 04 04 E4 00 00 00 00", "junk")
        assertEquals(0x5A, ClimateBus.last(lines, 0x54B)!![0]); assertEquals(0x45, ClimateBus.last(lines, 0x54A)!![4]); assertNull(ClimateBus.last(lines, 0x625))
    }

    @Test fun climatePopupSaysOnlyWhatAPersonChanged() {
        val t = { c: Float -> "${Math.round(c * 1.8f + 32f)}°" }
        fun st(b: String, a: String = "3C 3E 7F 80 3C 40 00 49") = ClimateBus.decode(hex(a), hex(b))!!
        val manual = st("42 04 04 E4 00 00 00 00")
        assertEquals(emptyList<String>(), ClimateBus.changes(null, manual, t)) // first reading
        assertEquals(emptyList<String>(), ClimateBus.changes(manual, manual, t))
        assertEquals(listOf("Fan 3"), ClimateBus.changes(manual, st("42 04 06 E4 00 00 00 00"), t))
        assertEquals(listOf("Air to feet"), ClimateBus.changes(manual, st("42 0C 04 E4 00 00 00 00"), t))
        assertEquals(listOf("A/C on"), ClimateBus.changes(manual, st("5A 04 04 E4 00 00 00 00"), t))
        assertEquals(listOf("Recirculate on"), ClimateBus.changes(manual, st("42 04 04 D2 00 00 00 00"), t))
        assertEquals(listOf("Dual off"), ClimateBus.changes(manual, st("42 04 04 24 00 00 00 00"), t))
        assertEquals(listOf("Driver 61°"), ClimateBus.changes(manual, st("42 04 04 E4 00 00 00 00", "3C 3E 7F 80 3D 40 00 49"), t))
        assertEquals(listOf("Climate off"), ClimateBus.changes(manual, st("F2 00 00 24 00 00 00 00"), t))
        assertEquals(listOf("Climate on"), ClimateBus.changes(st("F2 00 00 24 00 00 00 00"), manual, t))
        // in Auto the fan and the vents move by themselves: no pop-up for those, but a temperature still counts
        val auto = st("59 84 09 E4 00 00 00 00")
        assertEquals(emptyList<String>(), ClimateBus.changes(auto, st("59 88 07 E4 00 00 00 00"), t))
        assertEquals(listOf("Passenger 70°"), ClimateBus.changes(auto, st("59 84 07 E4 00 00 00 00", "3C 3E 7F 80 3C 46 00 49"), t))
        assertEquals("Auto on", ClimateBus.changes(manual, auto, t).first())
        assertEquals("Driver 60°  ·  Passenger 64°  ·  Fan 2  ·  face vents  ·  A/C off", ClimateBus.summary(manual, t))
        assertEquals("Climate is off", ClimateBus.summary(st("F2 00 00 24 00 00 00 00"), t))
    }

    @Test fun rearDefrostAsRecordedOnTheArmada() {
        assertEquals(false, ClimateBus.rearDefrost(hex("C1 03 00 00 00 00 00 00"))); assertEquals(false, ClimateBus.rearDefrost(hex("C0 03 00 00 00 00 00 00")))
        assertEquals(true, ClimateBus.rearDefrost(hex("C7 03 00 00 00 00 00 00"))); assertEquals(true, ClimateBus.rearDefrost(hex("C6 03 00 00 00 00 00 00")))
        assertNull(ClimateBus.rearDefrost(hex("C2 03 00 00 00 00 00 00"))); assertNull(ClimateBus.rearDefrost(null))
    }

    @Test fun rearTemperatureDialFromTheClimatePage() {
        fun pg(b11: String) = ClimateTests.page("6102a579ac80f1f27e3200${b11}00e5a5f89628000000ffffffffffff")
        assertEquals(0f, ClimateBus.rearDial(pg("00"))!!, 0.001f); assertEquals(1f, ClimateBus.rearDial(pg("FF"))!!, 0.001f); assertEquals(0.49f, ClimateBus.rearDial(pg("7D"))!!, 0.01f)
        assertNull(ClimateBus.rearDial(null)); assertNull(ClimateBus.rearDial(intArrayOf(0x61, 0x02, 1, 2))); assertNull(ClimateBus.rearDial(IntArray(20) { 0x7F }))
    }

    @Test fun messengerCallsOnlyToSavedPeopleAndOnlyWhenTheNameIsClear() {
        val list = listOf(CallRules.Person("Ana Maria Lopez", "a"), CallRules.Person("Ben Carter", "b"), CallRules.Person("Ben Stone", "c"))
        assertEquals("a", CallRules.match("ana", list)!!.id); assertEquals("a", CallRules.match("Ana Lopez", list)!!.id)
        assertEquals("b", CallRules.match("ben carter", list)!!.id)
        assertNull(CallRules.match("ben", list)) // two Bens: nobody is rung on a guess
        assertNull(CallRules.match("carl", list)); assertNull(CallRules.match("", list)); assertNull(CallRules.match("ana smith", list))
        assertEquals("mom", CallRules.wanted("video call mom")); assertEquals("ana lopez", CallRules.wanted("Video call Ana Lopez on Messenger."))
        assertEquals("ben", CallRules.wanted("call ben on facebook messenger")); assertEquals("ben", CallRules.wanted("messenger call ben"))
        assertEquals("ana", CallRules.wanted("start a video chat with ana"))
        assertNull(CallRules.wanted("call ben")); assertNull(CallRules.wanted("play the video")); assertNull(CallRules.wanted("video call"))
        assertTrue(CallRules.endsCall("End call")); assertTrue(CallRules.endsCall("Hang up")); assertTrue(CallRules.endsCall(" Leave "))
        assertFalse(CallRules.endsCall("Video call")); assertFalse(CallRules.endsCall("Audio call")); assertFalse(CallRules.endsCall("Send"))
        // the call window as it opened on the tablet, bottom right of a 2560 by 1600 screen
        val p = CallRules.pinch(2150, 865, 2518, 1519, 2560, 1600)
        assertTrue(p[0] > 2150 && p[1] > 865 && p[4] < 2518 && p[5] < 1519) // both fingers start inside the window
        assertTrue(p[2] < p[0] - 400 && p[3] < p[1] - 700) // one moves far up and left
        assertTrue(p[6] >= p[4] && p[6] <= 2520f && p[7] >= p[5] && p[7] <= 1560f) // the other stays on the screen
        val back = CallRules.unpack(CallRules.pack(list) + "\nbroken\n|x\n")
        assertEquals(3, back.size); assertEquals("Ben Stone", back[2].name); assertEquals("c", back[2].id)
        assertEquals(CallRules.MAX, CallRules.unpack((1..9).joinToString("\n") { "P$it|$it" }).size)
    }

    @Test fun mapHasTheWholeScreenOnlyWhileLookingForSomewhere() {
        assertTrue(MapRules.full(searchOpen = true, pins = false, routing = false, musicBig = false))
        assertTrue(MapRules.full(searchOpen = false, pins = true, routing = false, musicBig = false))
        assertFalse(MapRules.full(searchOpen = false, pins = false, routing = false, musicBig = false))
        assertFalse(MapRules.full(searchOpen = true, pins = true, routing = true, musicBig = false)) // a route has started: everything comes back
        assertFalse(MapRules.full(searchOpen = true, pins = false, routing = false, musicBig = true))
    }

    @Test fun enteredKeysAreTidiedAndJudged() {
        assertEquals("abcDEF123_-xyz4567", KeyRules.clean("  \"abcDEF123_-xyz4567\"\n"))
        assertEquals("abcDEF123_-xyz4567", KeyRules.clean("https://example.com/x?foo=1&key=abcDEF123_-xyz4567&z=2"))
        assertEquals(null, KeyRules.problem("abcDEF123_-xyz4567"))
        assertTrue(KeyRules.problem("") != null)
        assertTrue(KeyRules.problem("short") != null)
        assertTrue(KeyRules.problem("abcDEF123 xyz/4567+more") != null)
        assertEquals("••••4567", KeyRules.mask("abcDEF123_-xyz4567"))
        assertFalse(KeyRules.mask("abc").contains("abc"))
    }

    @Test fun aServiceAnswerBecomesAPlainVerdictWithoutTheKey() {
        assertEquals(true, KeyRules.verdict(200, "{}", "k").ok)
        val refused = KeyRules.verdict(403, "{\"error\":{\"code\":403,\"message\":\"Key SECRETKEY1234567 is not allowed\"}}", "SECRETKEY1234567")
        assertEquals(false, refused.ok)
        assertFalse(refused.text.contains("SECRETKEY1234567"))
        assertTrue(refused.text.contains("not allowed"))
        assertEquals(false, KeyRules.verdict(400, "", "k").ok)
        assertEquals(null, KeyRules.verdict(429, "", "k").ok) // over the allowance says nothing about the key
        assertEquals(null, KeyRules.verdict(500, "", "k").ok)
    }

    @Test fun siriusXmIsAnAppOttoCanBeAskedFor() {
        assertEquals("SiriusXM", Music.named("play sirius xm")?.name)
        assertEquals("SiriusXM", Music.named("put on satellite radio")?.name)
        val (what, app) = Music.split("the highway on sirius xm")
        assertEquals("the highway", what); assertEquals("SiriusXM", app?.name)
        assertEquals("" to "SiriusXM", Music.split("siriusxm").let { it.first to it.second?.name })
        // on a radio app the favorite is the channel, never the artist on it
        assertEquals(null, Favorites.from("com.sirius", "Some Artist", "Some Song"))
        assertEquals("80s on 8", Favorites.from("com.sirius", "Some Artist", "Some Song", "80s on 8")?.query)
        assertTrue(Favorites.from("com.pandora.android", "Some Artist", "Some Song") != null)
    }

    @Test fun aChannelIsFoundByNumberNameOrAnUnmistakablePart() {
        val list = listOf("Ch 2 • SiriusXM Hits 1", "Ch 8 • 80s on 8", "Ch 9 • 90s on 9", "Ch 56 • The Highway", "Ch 58 • Prime Country", "Ch 59 • Willie's Roadhouse")
            .mapIndexed { i, s -> ChannelRules.parse(s, "id$i")!! }
        assertEquals(null, ChannelRules.parse("Run Away With Me", "x")) // a song line is not a channel
        assertEquals(8, list[1].number); assertEquals("80s on 8", list[1].name)
        assertEquals("80s on 8", ChannelRules.find(list, "channel 8")?.name)
        assertEquals("The Highway", ChannelRules.find(list, "56")?.name)
        assertEquals("The Highway", ChannelRules.find(list, "the highway")?.name)
        assertEquals("The Highway", ChannelRules.find(list, "Highway channel")?.name)
        assertEquals("SiriusXM Hits 1", ChannelRules.find(list, "hits 1")?.name)
        assertEquals("Willie's Roadhouse", ChannelRules.find(list, "roadhouse")?.name)
        assertEquals(null, ChannelRules.find(list, "on")) // fits two channels: Otto does not pick
        assertEquals(null, ChannelRules.find(list, "jazz"))
        assertEquals(null, ChannelRules.find(list, "channel 300"))
    }

    @Test fun whatSiriusXmReportsIsSplitIntoSongArtistAndChannel() {
        val (song, line, channel) = ChannelRules.tidy("Bryan Adams • Summer of '69 (85)", "80s on 8 • 80s on 8")
        assertEquals("Summer of '69 (85)", song); assertEquals("Bryan Adams · 80s on 8", line); assertEquals("80s on 8", channel)
        assertEquals(Triple("A Talk Show", "Some Channel", "Some Channel"), ChannelRules.tidy("A Talk Show", "Some Channel • Some Channel"))
        assertEquals(Triple(null, null, null), ChannelRules.tidy(null, null))
        // with a show on, the channel is the second half
        assertEquals("The Highway", ChannelRules.tidy("Zach Top • When You See Me", "The Highway with Jessica Wade • The Highway").third)
        val kept = ChannelRules.unpack(ChannelRules.pack(listOf(ChannelRules.Channel(56, "The Highway", "{\"id\":\"abc\"}"))))
        assertEquals(1, kept.size); assertEquals(56, kept[0].number); assertEquals("The Highway", kept[0].name); assertEquals("{\"id\":\"abc\"}", kept[0].id)
    }

    @Test fun heyOttoSensitivityMovesTheBarBothWays() {
        assertEquals(0.85, WakeRules.minConfidence(WakeRules.NORMAL), 1e-9) // Normal is what it always was
        assertTrue(WakeRules.fires(2, 0.86, WakeRules.NORMAL)); assertFalse(WakeRules.fires(2, 0.84, WakeRules.NORMAL))
        assertTrue(WakeRules.fires(2, 0.60, 4)); assertFalse(WakeRules.fires(2, 0.60, 3))
        assertFalse(WakeRules.fires(2, 0.95, 0)); assertTrue(WakeRules.fires(2, 0.98, 0))
        assertFalse(WakeRules.fires(3, 1.0, 4)) // never on more than the two words
        for (i in 1 until WakeRules.LEVELS.size) assertTrue(WakeRules.minConfidence(i) < WakeRules.minConfidence(i - 1))
        assertEquals(WakeRules.minConfidence(4), WakeRules.minConfidence(99), 1e-9)
    }

    @Test fun updaterOffersOnlyALaterReleaseFromThisProject() {
        val base = UpdateRules.FILES
        fun rel(tag: String, draft: Boolean = false, url: String = base + tag + "/Otto.apk", name: String = "Otto.apk") =
            UpdateRelease(tag, draft, listOf(UpdateFile("notes.txt", base + tag + "/notes.txt", 10, null), UpdateFile(name, url, 100, null)))
        assertEquals(listOf(0, 10, 1), UpdateRules.version("v0.10.1")); assertEquals(null, UpdateRules.version("nightly")); assertEquals(null, UpdateRules.version("v0.3-beta")); assertEquals(null, UpdateRules.version("v1.-2"))
        assertTrue(UpdateRules.compare(listOf(0, 10), listOf(0, 9)) > 0); assertEquals(0, UpdateRules.compare(listOf(0, 2), listOf(0, 2, 0)))
        // the highest version wins whatever order GitHub lists them in
        assertEquals("0.10", UpdateRules.latest(listOf(rel("v0.9"), rel("v0.10"), rel("v0.2")))?.version)
        // drafts, odd tags, releases with no APK and files hosted elsewhere are passed over
        assertEquals("0.3", UpdateRules.latest(listOf(rel("v0.9", draft = true), rel("nightly"), rel("v0.8", name = "Otto.zip"), rel("v0.7", url = "https://example.com/Otto.apk"), rel("v0.3")))?.version)
        assertEquals(null, UpdateRules.latest(emptyList()))
        // the phone app shares the release: the tablet never takes it, even when it is listed first or alone
        val both = UpdateRelease("v0.5", false, listOf(UpdateFile("OttoCompanion-0.5.apk", "https://github.com/MrRobotto512/Otto/releases/download/v0.5/OttoCompanion-0.5.apk", 50, null), UpdateFile("Otto-0.5.apk", "https://github.com/MrRobotto512/Otto/releases/download/v0.5/Otto-0.5.apk", 100, null)))
        assertEquals("Otto-0.5.apk", UpdateRules.latest(listOf(both))?.file?.name)
        assertEquals(null, UpdateRules.latest(listOf(UpdateRelease("v0.6", false, both.files.take(1)))))
        assertFalse(UpdateRules.trusted("https://github.com/someone-else/Otto/releases/download/v9/Otto.apk"))
        assertFalse(UpdateRules.trusted(base + "../../../other/x.apk")); assertFalse(UpdateRules.trusted("http://github.com/MrRobotto512/Otto/releases/download/v1/Otto.apk"))
        val pick = UpdateRules.latest(listOf(rel("v0.3")))!!
        assertTrue(UpdateRules.newer(pick, "0.2")); assertFalse(UpdateRules.newer(pick, "0.3")); assertFalse(UpdateRules.newer(pick, "0.4")); assertFalse(UpdateRules.newer(pick, "dev"))
    }

    @Test fun updaterRefusesADownloadThatDoesNotMatch() {
        val sha = "ab".repeat(32)
        assertEquals(sha, UpdateRules.digest("sha256:" + sha.uppercase())); assertEquals(null, UpdateRules.digest("md5:abcd")); assertEquals(null, UpdateRules.digest("sha256:abcd")); assertEquals(null, UpdateRules.digest(null))
        assertEquals(null, UpdateRules.problem(100, 100, sha, sha)); assertEquals(null, UpdateRules.problem(100, 100, sha, null))
        assertTrue(UpdateRules.problem(99, 100, sha, sha)!!.contains("incomplete"))
        assertTrue(UpdateRules.problem(100, 100, "cd".repeat(32), sha)!!.contains("does not match"))
        assertEquals("97 MB", UpdateRules.sizeText(101_658_038))
    }

    @Test fun phoneLinkTrustsOnlyAPairedPhoneOrTheCodeOnScreen() {
        val a = PhoneRules.Phone("00000000000000aa", "Pixel", ByteArray(32) { 1 }); val b = PhoneRules.Phone("00000000000000bb", "Galaxy", ByteArray(32) { 2 })
        val code = ByteArray(32) { 9 }
        assertEquals(0, PhoneRules.secretsFor("00000000000000cc", listOf(a, b), null).size) // a stranger with no pairing open: nothing to try
        assertEquals(listOf(a.secret), PhoneRules.secretsFor(a.id, listOf(a, b), null))
        assertEquals(listOf(code), PhoneRules.secretsFor("00000000000000cc", listOf(a, b), code))
        assertEquals(listOf(a.secret, code), PhoneRules.secretsFor(a.id, listOf(a, b), code))
        // pairing again replaces the old entry; the list never grows past the limit
        val again = PhoneRules.added(listOf(a, b), PhoneRules.Phone(a.id, "Pixel 9", code))
        assertEquals(listOf("Galaxy", "Pixel 9"), again.map { it.name })
        var many = listOf<PhoneRules.Phone>(); repeat(8) { many = PhoneRules.added(many, PhoneRules.Phone("000000000000000$it", "p$it", code)) }
        assertEquals(PhoneRules.MAX_PHONES, many.size); assertEquals("p7", many.last().name)
        assertEquals("Phone", PhoneRules.cleanName(" " + 9.toChar() + "" + 10.toChar() + " ")); assertEquals("Sam'sS24", PhoneRules.cleanName("Sam's" + 9.toChar() + "S24"))
    }

    @Test fun aGuestPhoneIsKeptAsAGuestAndDroppedWhenItsDayIsOver() {
        val full = PhoneRules.Phone("00000000000000aa", "Pixel", ByteArray(32) { 1 }); val guest = PhoneRules.Phone("00000000000000bb", "Friend", ByteArray(32) { 2 }, 5000)
        val back = PhoneRules.unpack(PhoneRules.pack(listOf(full, guest)) { it }) { it }
        assertEquals(listOf(0L, 5000L), back.map { it.guestUntil })
        assertEquals(listOf("Pixel", "Friend"), PhoneRules.live(back, 4999).map { it.name }); assertEquals(listOf("Pixel"), PhoneRules.live(back, 5000).map { it.name })
        // a guest line with a spoiled end time is dropped, never promoted to a full pairing
        val spoiled = PhoneRules.pack(listOf(guest)) { it }.replace("5000", "soon")
        assertEquals(0, PhoneRules.unpack(spoiled) { it }.size)
    }

    @Test fun pairedPhonesSurviveBeingStoredSealed() {
        val list = listOf(PhoneRules.Phone("00000000000000aa", "Pixel" + 9.toChar() + "Pro", ByteArray(32) { 5 }))
        val packed = PhoneRules.pack(list) { "sealed:" + it }
        assertFalse(packed.contains(Base64Std.encode(list[0].secret) + 10.toChar())); assertTrue(packed.contains("sealed:"))
        val back = PhoneRules.unpack(packed) { it.removePrefix("sealed:") }
        assertEquals(1, back.size); assertEquals("00000000000000aa", back[0].id); assertEquals("PixelPro", back[0].name); assertTrue(back[0].secret.contentEquals(list[0].secret))
        // a line that cannot be opened (a restored backup, another tablet's keystore) is dropped, not trusted
        assertEquals(0, PhoneRules.unpack(packed) { null }.size); assertEquals(0, PhoneRules.unpack("") { it }.size); assertEquals(0, PhoneRules.unpack("junk" + 9.toChar() + "name" + 9.toChar() + "AAAA") { it }.size)
    }

    @Test fun `a vehicle of the owner's own is kept exactly and bad figures are refused`() {
        val id = CarRules.newId("2016 Ford F-150", setOf("armada"))
        assertEquals("c-2016fordf150", id)
        assertEquals("c-2016fordf1502", CarRules.newId("2016 Ford F-150", setOf(id)))
        assertEquals("c-car", CarRules.newId("***", emptySet()))
        val car = CarRules.make(id, "2016 Ford F-150", "Red", 36f, 18f, 5f, "qx56", premium = false, confirmed = true)
        val back = CarRules.unpack(CarRules.pack(listOf(car))).single()
        assertEquals(id, back.id); assertEquals("2016 Ford F-150", back.name); assertEquals(36f, back.tankGal, 1e-4f); assertEquals(18f, back.mpg, 1e-4f); assertEquals(5f, back.litres, 1e-4f)
        assertEquals("Red", back.colorName); assertEquals(true, back.custom); assertEquals(true, back.confirmed); assertEquals(false, back.premium)
        // an id that could reach outside the vehicle's own files, or junk, is not a vehicle
        val tab = 9.toChar(); val nl = 10.toChar()
        fun line(id: String, name: String, tank: String = "20.0") = listOf(id, name, "Grey", tank, "20.0", "3.0", "qx56", "false", "true").joinToString(tab.toString())
        assertEquals(0, CarRules.unpack(line("../x", "a") + nl + line("armada", "a") + nl + line("c-ok", "")).size)
        // figures that do not read back leave the vehicle, but no longer confirmed
        assertFalse(CarRules.unpack(line("c-ok", "Truck", tank = "banana")).single().confirmed); assertTrue(CarRules.unpack(line("c-ok", "Truck")).single().confirmed)
        assertEquals(0, CarRules.unpack("not a vehicle").size); assertEquals(0, CarRules.unpack(null).size)
        assertNull(CarRules.tank(0f)); assertNull(CarRules.tank(500f)); assertNull(CarRules.tank(null)); assertEquals(26f, CarRules.tank(26f)!!, 1e-4f)
        assertNull(CarRules.mpg(1f)); assertNull(CarRules.litres(40f)); assertEquals(3.5f, CarRules.litres(3.5f)!!, 1e-4f)
        // the model has to match as a whole word: a Maxima is not a "Max", and another make's truck is nobody's Armada
        assertTrue(CarRules.sameModel("2009 Nissan Armada", "2009 Nissan Armada")); assertTrue(CarRules.sameModel("2015 Nissan Armada", "2009 Nissan Armada"))
        assertFalse(CarRules.sameModel("2016 Ford F-150", "2009 Nissan Armada")); assertFalse(CarRules.sameModel("2020 Ram Promaster", "2018 Ram Pro"))
        // the built-in profiles are unchanged and none of them is the stand-in
        assertEquals(listOf("qx56", "armada", "maxima", "qx80"), Cars.presets.map { it.id }); assertFalse(Cars.GENERIC.confirmed)
    }

    /** The Armada's body computer exactly as it was written in code before packs, kept here to prove the pack says the same. */
    private fun bodyAsItWas(b: IntArray): Map<String, Any> = mapOf(
        "driver" to (b[4] and 0x20 != 0), "passenger" to (b[4] and 0x10 != 0), "head" to (b[38] and 0x01 != 0), "high" to (b[38] and 0x02 != 0),
        "left" to (b[2] and 0x10 != 0), "right" to (b[2] and 0x20 != 0), "fan" to (b[44] and 0x40 != 0), "ac" to (b[44] and 0x20 != 0), "lightV" to b[35] * 5f / 255f,
        "Rear left door" to (b[4] and 0x04 != 0), "Rear right door" to (b[4] and 0x08 != 0), "Tailgate" to (b[4] and 0x02 != 0), "Brake pedal" to (b[2] and 0x08 != 0),
        "Lock button" to (b[5] and 0x40 != 0), "Unlock button" to (b[5] and 0x20 != 0), "Parking lights" to (b[38] and 0x04 != 0), "Fog lights" to (b[39] and 0x80 != 0),
    )

    @Test fun `the Armada pack reads the body computer exactly as the code it replaced`() {
        assertEquals(listOf("nissan-armada-2009", "infiniti-qx56-2012"), Packs.builtIn.map { it.id })
        val pack = Packs.byId("nissan-armada-2009")!!
        val rnd = java.util.Random(7)
        repeat(2000) {
            val b = IntArray(45 + rnd.nextInt(8)) { rnd.nextInt(256) }
            val was = bodyAsItWas(b); val d = Body.decode(b, pack)!!
            assertEquals(was["driver"], d.driverDoorOpen); assertEquals(was["passenger"], d.passengerDoorOpen); assertEquals(was["head"], d.headlightsOn); assertEquals(was["high"], d.highBeamsOn)
            assertEquals(was["left"], d.leftTurn); assertEquals(was["right"], d.rightTurn); assertEquals(was["fan"], d.fanOn); assertEquals(was["ac"], d.acOn)
            assertEquals(was["lightV"] as Float, d.lightV, 1e-4f)
            for (k in listOf("Rear left door", "Rear right door", "Tailgate", "Brake pedal", "Lock button", "Unlock button", "Parking lights", "Fog lights")) assertEquals(k, was[k], d.learned[k])
            assertEquals(8, d.learned.size)
        }
        // an answer cut short is not read at all, and a vehicle with no pack has no body computer to ask
        assertNull(Body.decode(IntArray(44), pack)); assertNull(Body.decode(IntArray(45), null))
        val body = pack.module("Body")!!
        assertEquals("745", body.request); assertEquals("765", body.reply); assertEquals("10C0", body.session); assertEquals("2132", body.pages[0].read); assertEquals("6132", body.pages[0].answer)
        assertEquals(listOf("Body", "IPDM", "Climate"), pack.modules.map { it.name }); assertEquals(listOf("2132", "2110", "2102"), pack.modules.map { it.pages[0].read })
        assertEquals(45, Body.payload("0: 61 32 00 00 20 00\r1: " + "00 ".repeat(39), "6132")!!.size)
        // it is for the vehicle it was proven on and no other
        assertTrue(PackRules.matches(pack, "2009 Nissan Armada")); assertTrue(PackRules.matches(pack, "2009 NISSAN Armada"))
        assertFalse(PackRules.matches(pack, "2012 Nissan Armada")); assertFalse(PackRules.matches(pack, "2009 Nissan Armada SE")); assertFalse(PackRules.matches(pack, "2009 Nissan Titan")); assertFalse(PackRules.matches(pack, "Nissan Armada"))
        assertTrue(Body.supported(Cars.presets.first { it.id == "armada" })); assertFalse(Body.supported(Cars.GENERIC))
        // the QX56's body computer is read so the recorder can find its doors and lamps, but nothing in it is known yet: nothing is called closed, off or shut
        val qx = Cars.presets.first { it.id == "qx56" }
        assertTrue(Body.supported(qx))
        val blank = Body.decode(IntArray(60), Packs.forCar(qx))!!
        assertFalse(blank.frontDoorsKnown); assertFalse(blank.signalsKnown); assertNull(blank.fan); assertNull(blank.ac); assertTrue(blank.open.isEmpty()); assertTrue(blank.lit.isEmpty())
    }

    @Test fun `a pack can only read, and one bad line refuses the whole pack`() {
        for (ok in listOf("2132", "2101", "22F190", "22f190".uppercase())) assertTrue(ok, PackRules.readOnly(ok))
        // writing, moving things, clearing codes, resets, security access, sessions, and anything misshapen
        for (bad in listOf("2E1234AA", "3B32", "2F123403", "30320100", "3101FF00", "14FFFF", "04", "1101", "2701", "10C0", "1003", "3E00", "21", "213", "2132FF", "22F1", "22F19000", "21 32", "ZZ32", ""))
            assertFalse(bad, PackRules.readOnly(bad))
        fun pack(read: String = "2132", session: String = "10C0", req: String = "745", byte: Int = 4, mask: String = "20", min: Int = 45, version: Int = 1, match: String = "{\"make\":\"Nissan\",\"model\":\"Armada\",\"from\":2009,\"to\":2009}") =
            "{\"pack\":$version,\"id\":\"test-pack\",\"name\":\"Test\",\"match\":[$match],\"modules\":[{\"name\":\"Body\",\"request\":\"$req\",\"reply\":\"765\",\"session\":\"$session\"," +
                "\"pages\":[{\"read\":\"$read\",\"minBytes\":$min,\"signals\":[{\"label\":\"Driver door\",\"byte\":$byte,\"mask\":\"$mask\",\"confirmed\":true},{\"label\":\"Guess\",\"byte\":6,\"mask\":\"01\"}]}]}]}"
        fun why(text: String) = try { PackRules.parse(text); "accepted" } catch (e: PackException) { e.message!! }
        assertEquals("accepted", why(pack()))
        assertTrue(why(pack(read = "2E3201")).contains("not a read request")); assertTrue(why(pack(read = "3101FF00")).contains("not a read request")); assertTrue(why(pack(read = "14FFFF")).contains("not a read request"))
        assertTrue(why(pack(session = "1002")).contains("does not allow")); assertTrue(why(pack(req = "123")).contains("not a module address"))
        assertTrue(why(pack(mask = "30")).contains("not one bit")); assertTrue(why(pack(mask = "00")).contains("not one bit")); assertTrue(why(pack(byte = 0)).contains("not at a possible place"))
        assertTrue(why(pack(byte = 60)).contains("beyond the answer")); assertTrue(why(pack(version = 2)).contains("different version")); assertTrue(why(pack(match = "")).contains("which vehicle"))
        assertEquals("not a pack file", why("hello"))
        // a signal nobody has confirmed on the vehicle is in the file but is never read
        val p = PackRules.parse(pack()).modules[0].pages[0]
        assertEquals(mapOf("Driver door" to true), PackRules.bits(p, IntArray(45).also { it[4] = 0x20; it[6] = 0x01 }))
        assertNull(PackRules.bits(p, IntArray(10)))
    }

    @Test fun `a pack from the tablet's folder goes through the same rules and follows the VIN, not the vehicle's name`() {
        fun pack(id: String, read: String = "2101", model: String = "F-150") =
            "{\"pack\":1,\"id\":\"$id\",\"name\":\"Ford test\",\"match\":[{\"make\":\"Ford\",\"model\":\"$model\",\"from\":2015,\"to\":2017}],\"modules\":[{\"name\":\"Body\",\"request\":\"726\",\"reply\":\"72E\"," +
                "\"pages\":[{\"read\":\"$read\",\"minBytes\":8,\"signals\":[{\"key\":\"door.driver\",\"label\":\"Driver door\",\"byte\":3,\"mask\":\"01\",\"confirmed\":true}]}]}]}"
        val (ok, bad) = Packs.read(listOf(
            "good.json" to { pack("ford-f150-2015") }, "writes.json" to { pack("ford-writes", read = "2E0101") }, "twice.json" to { pack("ford-f150-2015") },
            "ours.json" to { pack("nissan-armada-2009") }, "broken.json" to { throw java.io.IOException("x") }, "junk.json" to { "{}" },
        ), setOf("nissan-armada-2009"))
        assertEquals(listOf("ford-f150-2015"), ok.map { it.id })
        assertEquals(5, bad.size)
        assertTrue(bad[0], bad[0].startsWith("writes.json: ") && bad[0].contains("not a read request")); assertTrue(bad[1], bad[1].contains("already has a pack")); assertTrue(bad[2], bad[2].contains("already has a pack"))
        assertEquals("broken.json: could not be read", bad[3])
        // the vehicle is found by what its VIN said, so "Dad's truck" keeps its pack; a different year does not get it
        val truck = CarRules.make("c-dad", "Dad's truck", "Red", 36f, 18f, 5f, "qx56", premium = false, confirmed = true, vinName = "2016 Ford F-150")
        assertEquals("2016 Ford F-150", truck.packName); assertTrue(PackRules.matches(ok[0], truck.packName))
        assertEquals("2016 Ford F-150", CarRules.unpack(CarRules.pack(listOf(truck))).single().vinName)
        assertFalse(PackRules.matches(ok[0], CarRules.make("c-x", "Old truck", "Red", 36f, 18f, 5f, "qx56", false, true, "2012 Ford F-150").packName))
        // vehicles saved before the VIN's name was kept still load
        val tab = 9.toChar()
        assertEquals("", CarRules.unpack(listOf("c-old", "Truck", "Grey", "20.0", "20.0", "3.0", "qx56", "false", "true").joinToString(tab.toString())).single().vinName)
        // this pack reads one door and nothing else: nothing it does not read is worded as off or closed
        val d = Body.decode(IntArray(8), ok[0])!!
        assertEquals(setOf("door.driver"), d.known); assertNull(d.fan); assertNull(d.ac); assertFalse(d.signalsKnown); assertFalse(d.frontDoorsKnown)
        val armada = Body.decode(IntArray(45), Packs.byId("nissan-armada-2009"))!!
        assertEquals(false, armada.fan); assertEquals(false, armada.ac); assertTrue(armada.signalsKnown); assertTrue(armada.frontDoorsKnown)
    }
}

/** Passing packs on: what an owner found becomes a small pack, a share code and a report link; the library is checked like any other pack. */
class PackShareTest {
    private val armada get() = Packs.byId("nissan-armada-2009")!!
    private fun why(block: () -> Any?) = try { block(); "accepted" } catch (e: PackException) { e.message!! }

    @Test fun whatAnOwnerFoundBecomesAPack() {
        // a brand-new vehicle: everything was overheard, nothing can be asked
        val p = PackRules.fromFindings("2016 Ford F-150", listOf(Heard("Driver door", 0x3B3, 0, 5, 1), Heard("Hood", 0x3B3, 1, 0, 0), Heard("Headlights", 0x1F9, 7, 7, 1)), null)!!
        assertEquals("ford-f-150-2016", p.id); assertEquals("2016 Ford F-150", p.name)
        assertTrue(PackRules.matches(p, "2016 Ford F-150")); assertFalse(PackRules.matches(p, "2017 Ford F-150"))
        assertTrue(p.modules.isEmpty()); assertEquals(listOf(0x1F9, 0x3B3), p.frames.map { it.id })
        val door = p.frames[1].signals[0]
        assertEquals("door.driver", door.key); assertEquals(0x20, door.mask); assertFalse(door.onWhenClear); assertTrue(door.confirmed)
        val hood = p.frames[1].signals[1]
        assertEquals("", hood.key); assertEquals(0x01, hood.mask); assertTrue(hood.onWhenClear)
        // it survives being written and read back, and the share code, unchanged
        for (back in listOf(PackRules.parse(PackRules.write(p)), PackRules.fromCode("some words\n" + PackRules.code(p) + "\nmore"))) {
            assertEquals(PackRules.write(p), PackRules.write(back))
        }
        // nothing to say which vehicle: no pack
        assertNull(PackRules.fromFindings("Old truck", listOf(Heard("Hood", 0x3B3, 1, 0, 1)), null))
        assertNull(PackRules.fromFindings("2016 Ford", listOf(Heard("Hood", 0x3B3, 1, 0, 1)), null))
        assertNull(PackRules.fromFindings("2016 Ford F-150", emptyList(), null))
        // impossible places are dropped, not guessed at
        assertNull(PackRules.fromFindings("2016 Ford F-150", listOf(Heard("Hood", 0x3B3, 9, 0, 1), Heard("Tailgate", 0x7E8, 1, 0, 1), Heard("Fog lights", 0x100, 1, 8, 1)), null))
    }

    @Test fun onAVehicleWithAPackOnlyWhatIsNewIsShared() {
        val body = armada.module("Body")!!
        val id = body.request.toInt(16)
        // the tailgate is already in the pack at byte 4 mask 02; the hood is new
        val p = PackRules.fromFindings("2009 Nissan Armada", listOf(Heard("Tailgate", id, 4, 1, 1), Heard("Hood", id, 6, 3, 1)), armada)!!
        assertEquals(1, PackLibrary.count(p))
        assertEquals("Body", p.modules[0].name); assertEquals(body.request, p.modules[0].request); assertEquals(body.pages[0].read, p.modules[0].pages[0].read)
        assertEquals("Hood", p.modules[0].pages[0].signals[0].label); assertEquals(0x08, p.modules[0].pages[0].signals[0].mask)
        assertNull(PackRules.fromFindings("2009 Nissan Armada", listOf(Heard("Tailgate", id, 4, 1, 1)), armada))
        // beyond the end of the answer the pack reads: left out
        assertNull(PackRules.fromFindings("2009 Nissan Armada", listOf(Heard("Hood", id, 60, 3, 1)), armada))
        // whole packs go through the code too
        assertEquals(PackRules.write(armada), PackRules.write(PackRules.fromCode(PackRules.code(armada))))
    }

    @Test fun aShareCodeIsHeldToEveryRule() {
        fun codeOf(json: String): String {
            val d = java.util.zip.Deflater(); d.setInput(json.toByteArray()); d.finish()
            val buf = ByteArray(100_000); val n = d.deflate(buf)
            return PackRules.CODE + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(buf.copyOf(n))
        }
        val head = """{"pack":1,"id":"x-y-2016","name":"x","match":[{"make":"Ford","model":"F-150","from":2016,"to":2016}]"""
        assertEquals("no share code in it", why { PackRules.fromCode("hello") })
        assertEquals("share code is damaged", why { PackRules.fromCode(PackRules.CODE + "AAAA") })
        assertEquals("share code is cut short", why { PackRules.fromCode(PackRules.code(armada).dropLast(40)) })
        assertEquals("Body: \"2E0101\" is not a read request", why { PackRules.fromCode(codeOf("""$head,"modules":[{"name":"Body","request":"745","reply":"765","pages":[{"read":"2E0101","signals":[]}]}]}""")) })
        assertEquals("a message it listens for is in the range kept for modules", why { PackRules.fromCode(codeOf("""$head,"frames":[{"id":"7DF","signals":[{"label":"Hood","byte":1,"mask":"01"}]}]}""")) })
        assertEquals("message 3B3: Hood is not at a possible place", why { PackRules.fromCode(codeOf("""$head,"frames":[{"id":"3B3","signals":[{"label":"Hood","byte":8,"mask":"01"}]}]}""")) })
        assertEquals("a message is listed twice", why { PackRules.fromCode(codeOf("""$head,"frames":[{"id":"3B3","signals":[{"label":"Hood","byte":1,"mask":"01"}]},{"id":"3b3","signals":[{"label":"Hood","byte":1,"mask":"01"}]}]}""")) })
        assertEquals("nothing in it", why { PackRules.fromCode(codeOf("$head}")) })
        // something huge squeezed small is stopped while it is being unpacked
        assertEquals("too large to be a pack", why { PackRules.fromCode(codeOf(" ".repeat(3_000_000))) })
    }

    @Test fun theReportLinkCarriesOnlyThePack() {
        val p = PackRules.fromFindings("2016 Ford F-150", listOf(Heard("Driver door", 0x3B3, 0, 5, 1), Heard("Hood", 0x3B3, 1, 0, 0)), null)!!
        val url = PackLibrary.issueUrl(p)
        assertTrue(url.startsWith("https://github.com/MrRobotto512/Otto/issues/new?title=Vehicle+pack%3A+2016+Ford+F-150&body="))
        val body = java.net.URLDecoder.decode(url.substringAfter("&body="), "UTF-8")
        assertEquals(PackRules.write(p), PackRules.write(PackRules.fromCode(body)))
        // the whole of the Armada's 17 signals still fits a link and a code to scan
        assertTrue(PackLibrary.issueUrl(armada).length < 2500)
        // left in the build folder so the maintainer's tool can be tried against codes the app really makes
        java.io.File("build").mkdirs()
        java.io.File("build/share-codes.txt").writeText(PackRules.code(p) + 10.toChar() + PackRules.code(PackRules.fromFindings("2009 Nissan Armada", listOf(Heard("Hood", 0x745, 6, 3, 1), Heard("Reverse gear", 0x1F9, 2, 4, 1)), armada)!!) + 10.toChar() + PackRules.code(PackRules.fromFindings("2009 Nissan Armada", listOf(Heard("Hood", 0x745, 7, 3, 1)), armada)!!))
    }

    @Test fun theLibraryInTheRepositoryPassesEveryRule() {
        val dir = generateSequence(java.io.File("").absoluteFile) { it.parentFile }.map { java.io.File(it, "packs") }.first { java.io.File(it, "index.json").isFile }
        val list = PackLibrary.entries(java.io.File(dir, "index.json").readText())
        val files = dir.listFiles { f -> f.name.endsWith(".json") && f.name != "index.json" }!!
        assertEquals(files.map { it.name.removeSuffix(".json") }.sorted(), list.map { it.id }.sorted())
        for (e in list) {
            val text = java.io.File(dir, e.id + ".json").readText()
            val name = e.match[0].let { "${it.from} ${it.make} ${it.model}" }
            val p = PackLibrary.check(text, e, name)
            // a different computer's line endings do not change the fingerprint
            assertEquals(e.sha256, PackLibrary.fingerprint(text.replace("\n", "\r\n") + "\r\n"))
            assertTrue(e.id, PackLibrary.count(p) > 0)
        }
        // the pack that comes with the app and its copy in the library say the same thing
        assertEquals(PackRules.write(armada), PackRules.write(PackRules.parse(java.io.File(dir, "nissan-armada-2009.json").readText())))
    }

    @Test fun aLibraryPackIsOnlyUsedWhenItIsTheOneListedAndForThisVehicle() {
        val p = PackRules.fromFindings("2016 Ford F-150", listOf(Heard("Hood", 0x3B3, 1, 0, 1)), null)!!
        val text = PackRules.write(p)
        val index = """{"index":1,"packs":[
            {"id":"ford-f-150-2016","name":"2016 Ford F-150","match":[{"make":"Ford","model":"F-150","from":2016,"to":2016}],"confirmedBy":3,"sha256":"${PackLibrary.fingerprint(text)}"},
            {"id":"Bad Id","match":[{"make":"A","model":"B","from":2016,"to":2016}],"sha256":"${PackLibrary.fingerprint(text)}"},
            {"id":"no-proof","match":[{"make":"A","model":"B","from":2016,"to":2016}],"sha256":"abc"},
            {"id":"nobody","match":[],"sha256":"${PackLibrary.fingerprint(text)}"}]}"""
        val list = PackLibrary.entries(index)
        assertEquals(listOf("ford-f-150-2016"), list.map { it.id }); assertEquals(3, list[0].confirmedBy)
        assertEquals("https://raw.githubusercontent.com/MrRobotto512/Otto/main/packs/ford-f-150-2016.json", list[0].url)
        val e = PackLibrary.find(list, "2016 ford f-150", emptySet())!!
        assertNull(PackLibrary.find(list, "2017 Ford F-150", emptySet())); assertNull(PackLibrary.find(list, "2016 Ford F-150", setOf("ford-f-150-2016"))); assertNull(PackLibrary.find(list, "Old truck", emptySet()))
        assertEquals("ford-f-150-2016", PackLibrary.check(text, e, "2016 Ford F-150").id)
        assertEquals("is not the file the library lists", why { PackLibrary.check(text.replace("\"01\"", "\"02\""), e, "2016 Ford F-150") })
        assertEquals("is for a different vehicle", why { PackLibrary.check(text, e, "2016 Ford Ranger") })
        // listed under one name, holding another
        val other = PackLibrary.Entry("ford-ranger-2016", "x", e.sha256, 1, e.match)
        assertEquals("is not the pack the library lists", why { PackLibrary.check(text, other, "2016 Ford F-150") })
        assertEquals("the library's list could not be read", why { PackLibrary.entries("<html>") })
        assertEquals("the library is for a different version of Otto", why { PackLibrary.entries("""{"index":2}""") })
    }
}

/** Overheard signals: what a moment of listening says about doors and lamps, and how it joins what the body computer said. */
class ListenTest {
    private val pack = PackRules.fromFindings("2016 Ford F-150", listOf(
        Heard("Driver door", 0x3B3, 0, 5, 1), Heard("Hood", 0x3B3, 1, 0, 0), Heard("Left signal", 0x3B3, 2, 0, 1), Heard("Lock button", 0x3B3, 2, 1, 1),
        Heard("Headlights", 0x1F9, 7, 7, 1), Heard("Brake pedal", 0x2A0, 0, 0, 1)), null)!!

    @Test fun onlySteadyThingsAreListenedFor() {
        val f = Listen.frames(pack)
        // the message with only a brake pedal in it is not listened for at all; signals and buttons are dropped
        assertEquals(listOf(0x1F9, 0x3B3), f.map { it.id })
        assertEquals(listOf("Driver door", "Hood"), f[1].signals.map { it.label })
        assertTrue(Listen.frames(null).isEmpty()); assertTrue(Listen.frames(Packs.byId("nissan-armada-2009")).isEmpty())
        // a signal that is not marked confirmed is not followed
        val un = PackRules.parse(PackRules.write(pack).replace("\"confirmed\":true", "\"confirmed\":false"))
        assertTrue(Listen.frames(un).isEmpty())
    }

    @Test fun aLineIsAMessageOrNothing() {
        assertEquals(0x3B3, Listen.line("3B3 00 20 00 00 00 00 00 00")!!.first)
        assertEquals(listOf(0, 0x20), Listen.line(" 3B3 00 20 ")!!.second.toList())
        for (bad in listOf("", "3B3", "SEARCHING...", "BUFFER FULL", "3B3 0 20", "3B3 00 2G", "18DAF110 00 20", "3B3 00 01 02 03 04 05 06 07 08", "?")) assertNull(bad, Listen.line(bad))
    }

    @Test fun whatWasHeardIsKeptThenForgotten() {
        val f = Listen.frames(pack); val doors = f[1]; val lamps = f[0]
        val s = Listen.State()
        assertTrue(s.all().isEmpty())
        // the newest whole message counts; other messages and a cut-off line are passed over
        assertTrue(s.heard(doors, listOf("3B3 00 01 00 00 00 00 00 00", "1F9 FF FF FF FF FF FF FF FF", "3B3 20 01 00 00 00 00 00 00", "3B3 00")))
        assertEquals(mapOf("door.driver" to true, "Hood" to false), s.all())
        assertTrue(s.heard(lamps, listOf("1F9 00 00 00 00 00 00 00 80")))
        assertEquals(mapOf("lamp.head" to true, "door.driver" to true, "Hood" to false), s.all())
        // hood reads open when its bit is clear
        assertTrue(s.heard(doors, listOf("3B3 00 00 00 00 00 00 00 00")))
        assertEquals(true, s.all()["Hood"]); assertEquals(false, s.all()["door.driver"])
        // silence: kept twice, then forgotten rather than shown as it was
        assertFalse(s.heard(doors, emptyList())); assertFalse(s.heard(doors, listOf("NO DATA")))
        assertEquals(3, s.all().size)
        assertFalse(s.heard(doors, listOf("3B3 00")))
        assertEquals(mapOf("lamp.head" to true), s.all())
        // heard again: back
        assertTrue(s.heard(doors, listOf("3B3 20 01")))
        assertEquals(true, s.all()["door.driver"])
    }

    @Test fun overheardSignalsJoinWhatTheBodyComputerSaid() {
        assertNull(Body.merge(null, emptyMap()))
        // a vehicle that can only be listened to: just what was heard is known, nothing else is worded
        val only = Body.merge(null, mapOf("door.driver" to true, "Hood" to true, "lamp.head" to false))!!
        assertEquals(setOf("door.driver", "Hood", "lamp.head"), only.known)
        assertEquals(listOf("Driver door", "Hood"), only.open); assertTrue(only.lit.isEmpty())
        assertFalse(only.frontDoorsKnown); assertFalse(only.signalsKnown); assertNull(only.fan); assertNull(only.ac)
        // with a body computer: its answer stands where both speak, and the rest is added
        val armada = Body.decode(IntArray(45).also { it[4] = 0x20 }, Packs.byId("nissan-armada-2009"))!!
        assertTrue(armada.driverDoorOpen)
        val both = Body.merge(armada, mapOf("door.driver" to false, "Tailgate" to true, "Hood" to true))!!
        assertTrue(both.driverDoorOpen); assertEquals(listOf("Driver door", "Hood"), both.open)
        assertTrue("Hood" in both.known!!); assertTrue(both.frontDoorsKnown)
        assertEquals(armada, Body.merge(armada, emptyMap()))
    }
}

class CodeWordsTest {
    @Test fun aCodeIsPutIntoWordsWithItsCauses() {
        val lean = codeInWords(Fault("P0171", "Engine", "Stored"))
        assertEquals("P0171", lean.code); assertEquals("Engine", lean.module); assertEquals("Stored", lean.state)
        assertTrue(lean.meaning.isNotEmpty()); assertEquals("Vacuum leak (unmetered air)", lean.causes[0].what); assertTrue(lean.causes[0].check.startsWith("Smoke-test"))
        // a code Otto has no checklist for still crosses, with its meaning and no causes made up
        val body = codeInWords(Fault("B2190", "Body control", "Past"))
        assertTrue(body.causes.isEmpty()); assertTrue(body.meaning.isNotEmpty())
        // and it survives the trip to the phone
        val back = com.cardash.link.SnapMsg.readCodes(com.cardash.link.SnapMsg.codesJson(listOf(lean, body)))
        assertEquals(listOf("P0171", "B2190"), back.map { it.code }); assertEquals(lean.causes.size.coerceAtMost(com.cardash.link.SnapMsg.MAX_CAUSES), back[0].causes.size)
    }
    private fun hex(h: String) = IntArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16) }

    // Answers the 2012 QX56 gave on 2026-12-06, and what the scan tool showed for them at the same moment.
    @Test fun `only the QX56 engine computer is put back to normal, and only the scan tool's way`() {
        val pack = Packs.byId("infiniti-qx56-2012")!!
        assertEquals(listOf("Engine"), pack.modules.filter { it.leave != null }.map { it.name })
        assertEquals("1081", pack.modules.first { it.name == "Engine" }.leave)
        assertEquals("1081", PackRules.parse(PackRules.write(pack)).modules.first { it.name == "Engine" }.leave)
        assertThrows(PackException::class.java) { PackRules.parse(PackRules.write(pack).replace("\"1081\"", "\"1085\"")) }
    }
    @Test fun `the engine view shows each cylinder's own counters and nothing it was not told`() {
        // as read from the QX56 on 2026-12-06: cylinder 7 counted 1666 this drive, cylinder 3 counted 57
        fun m(cyl: Int, tid: Int, v: Int) = M06(0xA1 + cyl, tid, 0x24, v, 0, 0xFFFF)
        val results = listOf(m(7, 0x0C, 1666), m(7, 0x0B, 44), m(3, 0x0C, 57), m(3, 0x0B, 2), m(1, 0x0C, 0), m(1, 0x0B, 0), M06(0xA1, 0x0C, 0x24, 99, 0, 0xFFFF))
        val c = EngineRules.cylinders(8, results, listOf("P0307", "P0300", "P0305"))
        assertEquals(1666, c[6].drive); assertEquals(44, c[6].average); assertEquals(3, c[6].level)
        assertEquals(57, c[2].drive); assertEquals(2, c[2].level)
        assertEquals(0, c[0].drive); assertEquals(1, c[0].level)
        assertNull(c[1].drive); assertEquals(0, c[1].level)
        assertEquals(3, c[4].level) // a stored code marks the cylinder even with no counter reported
        val art = EngineRules.art(Cars.presets.first { it.id == "qx56" })!!
        // on the QX56 bank 1 (odd cylinders) is the driver side: the left of a picture whose front is up
        assertFalse(art.place(1).third); assertTrue(art.place(2).third)
        assertTrue(EngineRules.art(Cars.presets.first { it.id == "armada" })!!.place(1).third)
        assertTrue(art.place(1).second < art.place(7).second); assertEquals(art.place(7).second, art.place(8).second, 0f)
        assertEquals("short -3.9%  long +4.7%", EngineRules.trims(-3.9f, 4.7f)); assertNull(EngineRules.trims(null, null))
    }
    @Test fun `the QX56 pack reads the truck's own answers as the scan tool showed them`() {
        val pack = Packs.byId("infiniti-qx56-2012")!!
        assertTrue(PackRules.matches(pack, "2012 Infiniti QX56")); assertFalse(PackRules.matches(pack, "2019 Infiniti QX80"))
        val jobs = Readings.jobs(pack)
        fun read(module: String, page: String, answer: String) = Readings.decode(jobs.first { it.module.name == module && it.page.read == page }, hex(answer)).associate { it.label to it.value }
        val c = read("Climate", "2110", "6110463F4102423F0041020200006A4100414166007F000000056A00000000000000000000000000")
        assertEquals(26f, c["Outside"]!!, 0.001f); assertEquals(23f, c["Cabin"]!!, 0.001f); assertEquals(30f, c["Outside sensor, raw"]!!, 0.001f)
        assertEquals(10f, c["Sun, driver side"]!!, 0.001f); assertEquals(25f, c["Sun, passenger side"]!!, 0.001f); assertEquals(87f, c["Engine coolant"]!!, 0.001f)
        val t = read("Transmission", "2101", "61010000000000000002450000010B0261001B000074742C8C34CB035E0000000004A9000004A7049E00000260000100050320000D031F031E000400000000006E006E006E007C1324F63C000035983598000000000000FF00000200000301470001010000026E0004000000")
        assertEquals(13.515f, t["Battery voltage"]!!, 0.001f); assertEquals(0.862f, t["Line pressure solenoid"]!!, 0.001f); assertEquals(1.193f, t["Front brake solenoid"]!!, 0.001f)
        assertEquals(0.88f, t["Fluid temperature sensor"]!!, 0.001f); assertEquals(490f, t["Line pressure target"]!!, 0.01f); assertEquals(6.22f, t["Road slope"]!!, 0.001f)
        // not settled yet, so not shown: one matching point, or a figure that cannot be right
        assertNull(t["Fluid temperature"]); assertNull(t["Converter clutch target"]); assertNull(t["Engine speed"])
        val h = read("Headlight aiming", "2101", "61010000FF680000017F029103A03A40FCA3FDC90000")
        assertEquals(-15.2f, h["Steering angle"]!!, 0.001f); assertEquals(4.531f, h["Front height sensor"]!!, 0.001f); assertEquals(-0.841f, h["Right headlight swivel sensor"]!!, 0.001f)
        assertEquals(-15.2f, read("Cruise radar", "2101", "610100000000000000775F00000000FF00000000E28000001DFD3800FF68000021000700000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000")["Steering angle"]!!, 0.001f)
        assertEquals(14.16f, read("Engine", "221103", "621103B1")["Battery voltage"]!!, 0.001f)
        assertEquals(29.875f, read("Engine", "22127B", "62127B027F")["Engine computer temperature 1"]!!, 0.001f)
        // an answer cut short gives nothing at all, not the part that arrived
        assertTrue(Readings.decode(jobs.first { it.module.name == "Climate" }, hex("6110463F41")).isEmpty())
        // every request in it is a read, and the Climate page finds its sensors
        assertTrue(pack.modules.all { m -> m.session == "10C0" && m.pages.all { PackRules.readOnly(it.read) } })
        val qx = Cars.list.first { it.id == "qx56" }
        assertEquals("2110", Climate.sensorPage(qx)!!.second.read); assertNull(Climate.sensorPage(Cars.list.first { it.id == "armada" }))
        val s = Climate.sensorsIn("0:6110463F4102\r1:423F0041020200\r2:006A4100414166\r3:007F000000056A\r4:00000000000000\r5:00000000000000", Climate.sensorPage(qx)!!.second)!!
        assertEquals(23f, s["temp.cabin"]!!, 0.001f); assertEquals(26f, s["temp.outside"]!!, 0.001f)
        val facts = ClimateRules.facts(null, null, null, 18f, 22f, s) { "${it.toInt()} C" }
        assertEquals(listOf("A/C", "Fan", "Air to", "Recirculate", "Outside", "Cabin", "Sun"), facts.map { it.label })
        assertEquals("26 C", facts[4].value); assertEquals("Climate module", facts[4].source); assertEquals("23 C", facts[5].value); assertEquals("10 / 25 W/m²", facts[6].value)
    }

    @Test fun `pack numbers can be two bytes, signed and shifted, and are shown to a sensible number of places`() {
        fun pack(sig: String) = """{"pack":1,"id":"abc","name":"x","match":[{"make":"A","model":"B","from":2012,"to":2012}],"modules":[{"name":"M","request":"7E0","reply":"7E8","pages":[{"read":"221101","minBytes":5,"signals":[$sig]}]}]}"""
        val p = PackRules.parse(pack("""{"label":"T","byte":3,"bytes":2,"signed":true,"scale":0.5,"offset":-10,"unit":"C","confirmed":true}"""))
        val j = Readings.jobs(p).single()
        assertEquals(-10.5f, Readings.decode(j, hex("621101FFFF")).single().value, 0.001f); assertEquals(6.5f, Readings.decode(j, hex("6211010021")).single().value, 0.001f)
        // what is written out reads back the same
        val again = PackRules.parse(PackRules.write(p)).modules[0].pages[0].signals[0]
        assertEquals(2, again.bytes); assertTrue(again.signed); assertEquals(-10f, again.offset, 0f)
        // a number that would run past the answer, or is three bytes wide, is refused
        assertThrows(PackException::class.java) { PackRules.parse(pack("""{"label":"T","byte":4,"bytes":2,"scale":1,"confirmed":true}""")) }
        assertThrows(PackException::class.java) { PackRules.parse(pack("""{"label":"T","byte":3,"bytes":3,"scale":1}""")) }
        // an unconfirmed number is never read
        assertTrue(Readings.jobs(PackRules.parse(pack("""{"label":"T","byte":3,"scale":1}"""))).isEmpty())
        val t = { c: Float -> "${c.toInt()}" }
        assertEquals("87°", Readings.text(Reading("M", "Coolant", 87f, "C", 1f), t, "°")); assertEquals("14.16 V", Readings.text(Reading("M", "V", 14.16f, "V", 0.08f), t, "°"))
        assertEquals("1.193 A", Readings.text(Reading("M", "A", 1.193f, "A", 0.001f), t, "°")); assertEquals("579 rpm", Readings.text(Reading("M", "R", 579f, "rpm", 1f), t, "°"))
        assertEquals("0.0 deg", Readings.text(Reading("M", "S", -0.04f, "deg", 0.1f), t, "°")); assertEquals("25 W/m²", Readings.text(Reading("M", "S", 25f, "W/m2", 5f), t, "°"))
    }

    @Test fun `performance view reads torque only where a pack confirms it`() {
        val qx = Packs.forCar(Cars.presets.first { it.id == "qx56" })
        val (m, page) = PerfRules.torqueJob(qx)!!
        assertEquals("Transmission", m.name); assertNull(m.leave)
        assertNull(PerfRules.torqueJob(Packs.forCar(Cars.presets.first { it.id == "armada" }))); assertNull(PerfRules.torqueJob(null))
        val b = IntArray(page.minBytes)
        b[63] = 0x0F; b[64] = 0xA0   // 4000 x 0.1 = 400 Nm
        assertEquals(400f, PerfRules.torque(page, b)!!, 0.01f)
        b[63] = 0xFF; b[64] = 0xF0   // a wrapped negative is not a torque
        assertNull(PerfRules.torque(page, b)); assertNull(PerfRules.torque(page, IntArray(page.minBytes - 1)))
        // one lb-ft at 5252 rpm is one horsepower
        assertEquals(1f, PerfRules.hp(PerfRules.kw(1f / PerfRules.lbft(1f), 5252f)), 0.002f)
        assertEquals(listOf("0–60 mph", "30–50 mph", "50–70 mph"), PerfRules.sprints(true).map { it.first })
        assertEquals("—", PerfRules.time(null)); assertEquals("9.4 s ±0.5", PerfRules.time(SprintResult(9.42f, 0.5f)))
    }

    @Test fun `graph keeps each step's highest torque and joins only neighbours`() {
        var c = emptyMap<Int, Pair<Float, Float>>()
        c = PerfRules.curve(c, 50f, 400f); assertTrue(c.isEmpty())           // under 500 rpm
        c = PerfRules.curve(c, 300f, 2100f); c = PerfRules.curve(c, 280f, 2200f); c = PerfRules.curve(c, 320f, 2240f)
        assertEquals(mapOf(8 to (2240f to 320f)), c)                           // one step, the highest reading with its own rpm
        c = PerfRules.curve(c, 350f, 2300f); c = PerfRules.curve(c, 400f, 4000f)
        assertEquals(listOf(listOf(2240f to 320f, 2300f to 350f), listOf(4000f to 400f)), PerfRules.runs(c))
        assertEquals(100f, PerfRules.top(0f), 0f); assertEquals(400f, PerfRules.top(301f), 0f); assertEquals(400f, PerfRules.top(400f), 0f)
    }

    @Test fun `misfire watch takes rises from the computer's counters and never counts itself`() {
        fun res(vararg c: Pair<Int, Int>, all: Int = 0, limit: Int = 0xFFFF) = c.flatMap { (cyl, n) -> listOf(M06(0xA1 + cyl, 0x0B, 0x24, 0, 0, 0xFFFF), M06(0xA1 + cyl, 0x0C, 0x24, n, 0, 0xFFFF)) } + M06(0xA1, 0x0C, 0x24, all, 0, limit)
        val a = WatchRules.counts(res(7 to 100, 3 to 0)); val b = WatchRules.counts(res(7 to 130, 3 to 2))
        assertEquals(mapOf(7 to 100, 3 to 0), a)
        assertEquals(mapOf(7 to 30, 3 to 2), WatchRules.gains(a, b)); assertEquals(emptyMap<Int, Int>(), WatchRules.gains(a, a))
        assertNull(WatchRules.gains(b, a))                                       // a counter fell: the computer began again
        assertEquals(emptyMap<Int, Int>(), WatchRules.gains(emptyMap(), b))      // a first reading is not a rise
        assertNull(WatchRules.failing(res(7 to 5000))); assertNull(WatchRules.failing(res(7 to 5000, all = 43, limit = 43)))
        assertEquals(0xA1, WatchRules.failing(res(7 to 10, all = 58, limit = 43))!!.mid)   // only the computer's own limit fails a test
        assertEquals(WatchRules.LOAD, WatchRules.band(2000f, 70f)); assertEquals(WatchRules.LOAD, WatchRules.band(3500f, 20f))
        assertEquals(WatchRules.IDLE, WatchRules.band(650f, 25f)); assertEquals(WatchRules.LIGHT, WatchRules.band(1800f, 30f)); assertNull(WatchRules.band(null, 30f))
        val t = WatchRules.Tally(); repeat(3) { t.add(VehicleData(rpm = 650f, loadPct = 20f, coolantC = 30f)) }; t.add(VehicleData(rpm = 2000f, loadPct = 80f))
        assertEquals(WatchRules.IDLE, t.most()); assertTrue(t.cold()); t.clear(); assertNull(t.most())
        var d = WatchRules.update(null, 1000L, 2000L, "qx56", a, emptyMap(), WatchRules.IDLE, true)
        d = WatchRules.update(d, 9999L, 3000L, "qx56", b, WatchRules.gains(a, b)!!, WatchRules.IDLE, true)
        d = WatchRules.update(d, 9999L, 4000L, "qx56", mapOf(7 to 140, 3 to 2), mapOf(7 to 10), WatchRules.LOAD, false)
        assertEquals(1000L, d.start); assertEquals(4000L, d.last); assertEquals(140, d.counts[7]); assertEquals(40, d.seen(7)); assertEquals(30, d.cold[7])
        assertEquals(WatchRules.IDLE, WatchRules.mostly(d, 7)); assertNull(WatchRules.mostly(d, 1)); assertEquals(7, WatchRules.worst(d.counts)); assertNull(WatchRules.worst(mapOf(1 to 0)))
        assertTrue(WatchRules.sameDrive(d, 500L)); assertTrue(WatchRules.sameDrive(d, null)); assertFalse(WatchRules.sameDrive(d, 5000L))
    }

    @Test fun `animation overload paces the engine drawing from engine speed`() {
        assertEquals(0f, EngineRules.sweep(null), 0f); assertEquals(0f, EngineRules.sweep(300f), 0f)
        assertEquals(650f / 960f, EngineRules.sweep(650f), 0.001f); assertEquals(4f, EngineRules.sweep(6000f), 0f)
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8), EngineRules.FIRING.sorted())
        assertEquals(1f, EngineRules.glow(0f, 1), 0.001f); assertEquals(1f, EngineRules.glow(0.125f, 8), 0.001f)   // 8 fires second
        assertEquals(0f, EngineRules.glow(0.5f, 1), 0f); assertEquals(0.25f, EngineRules.glow(0.25f, 1), 0.001f); assertEquals(0f, EngineRules.glow(0f, 9), 0f)
        assertEquals(0.5f, PerfRules.share(100f, 200f)!!, 0f); assertEquals(1f, PerfRules.share(300f, 200f)!!, 0f); assertNull(PerfRules.share(null, 200f)); assertNull(PerfRules.share(1f, null))
    }

    @Test fun `timed runs give the middle of what the readings allow`() {
        // 10 km/h gained each second, read twice a second, moving off at t = 2.2 s: 60 mph (96.56) comes 9.656 s later
        fun run(s: Sprint, lift: Double? = null, gap: Double? = null): SprintResult? {
            var out: SprintResult? = null; var t = 0.0
            while (t < 20) {
                var v = Math.floor(maxOf(0.0, (t - 2.2) * 10)).toFloat()
                if (lift != null && t > lift) v = 30f
                if (gap == null || t < gap || t > gap + 3) s.step(t, v)?.let { out = it }
                t += 0.5
            }
            return out
        }
        val r = run(Sprint(0f, 60 * PerfRules.MILE))!!
        assertTrue(Math.abs(r.seconds - 9.656f) <= r.within); assertEquals(0.5f, r.within, 0.01f)
        val pass = run(Sprint(30 * PerfRules.MILE, 50 * PerfRules.MILE))!!
        assertTrue(Math.abs(pass.seconds - 3.22f) <= pass.within)
        assertNull(run(Sprint(0f, 60 * PerfRules.MILE), lift = 8.0))   // lifted off before the target
        assertNull(run(Sprint(0f, 60 * PerfRules.MILE), gap = 6.0))    // readings missing for three seconds
    }

    @Test fun chargingAndBatteryShownTogether() {
        val weak = HealthNote(1, "Charging is weak", "a"); val batt = HealthNote(0, "The battery is low before starting", "b"); val hot = HealthNote(0, "The engine is running hot", "c")
        val g = Health.group(listOf(weak, batt, hot))
        assertEquals(listOf("Charging is weak", "The engine is running hot"), g.map { it.first.title })
        assertEquals("The battery is low before starting", g[0].second?.title); assertNull(g[1].second)
        // alone, each stays its own finding
        assertEquals(2, Health.group(listOf(batt, hot)).size); assertTrue(Health.group(listOf(batt, hot)).all { it.second == null })
        assertEquals(1, Health.group(listOf(weak)).size)
        assertEquals("warns under 12.5 V", VehicleRules.tileLimit("volt")); assertNull(VehicleRules.tileLimit("trim1"))
    }

    @Test fun keyOffShowsTheLastDrive() {
        val t = TripRec(0L, "x").apply { restV = 11.24f; chargeV = 13.1f; ltft1 = 4.6f; ltft2 = -3.2f; idleRpm = 612.7f; codes = 2 }
        val o = VehicleRules.keptOverview(t)
        assertEquals(listOf("Battery, key on", "Charging", "Coolant, warm", "Warm idle"), o.map { it.label })
        assertEquals(listOf("11.2", "13.1", null, "613"), o.map { it.value })
        val e = VehicleRules.keptEngine(t)
        assertEquals(6, e.size); assertEquals("+5", e[0].value); assertEquals("-3", e[1].value)
        assertEquals("Last drive: 2 codes held", VehicleRules.keptCodes(t))
        assertEquals("Last drive: no codes held", VehicleRules.keptCodes(TripRec(0L, "x")))
    }

    @Test fun voltageComesFromTheEngineComputer() {
        assertEquals(13.84f, VehicleData(voltage = 13.1f, ecuVolts = 13.84f).battV)
        assertEquals(13.1f, VehicleData(voltage = 13.1f).battV)
        val port = TripRec(1L, "x").apply { chargeV = 13.1f; peakV = 13.2f }
        val ecu = TripRec(2L, "x").apply { chargeV = 13.8f; peakV = 14.0f; ecuV = true }
        // adapter-only drives are judged as before; one engine-computer drive replaces them
        assertEquals(2, Health.voltDrives(listOf(port, port)).size)
        assertEquals(listOf(ecu), Health.voltDrives(listOf(port, port, ecu)))
        assertTrue(Health.findings(listOf(port, port, port)).any { it.title == "Charging is weak" })
        assertFalse(Health.findings(listOf(port, port, port, ecu)).any { it.title == "Charging is weak" })
        assertTrue(TripRec.from(ecu.json()).ecuV); assertFalse(TripRec.from(port.json()).ecuV)
    }

    @Test fun vehiclePageSections() {
        val items = listOf(
            Attention(1, "Fuel: low fuel", VehicleTab.OVERVIEW),
            Attention(0, "Just a note", VehicleTab.ENGINE),
            Attention(2, "Cooling: running hot", VehicleTab.ENGINE),
            Attention(1, "2 fault codes stored", VehicleTab.FAULTS),
            Attention(2, "Misfire test failing", VehicleTab.ENGINE),
            Attention(2, "Misfire test failing", VehicleTab.ENGINE),
        )
        val o = VehicleRules.order(items)
        // most serious first, in the order found; the repeat and the note below "worth a look" are gone
        assertEquals(listOf("Cooling: running hot", "Misfire test failing", "Fuel: low fuel", "2 fault codes stored"), o.map { it.text })
        // the rail counts what waits in each section, and the Overview, where they are listed, has none
        assertEquals(mapOf(VehicleTab.ENGINE to 2, VehicleTab.FAULTS to 1), VehicleRules.counts(items))
        assertEquals(2, VehicleRules.worst(items)[VehicleTab.ENGINE])
        assertEquals(1, VehicleRules.worst(items)[VehicleTab.FAULTS])
        assertTrue(VehicleRules.counts(emptyList()).isEmpty())
        // "keep an eye on it" findings stay listed, after the amber ones, and a section with only those counts in blue
        val w = listOf(Attention(1, "The battery is low before starting", VehicleTab.HISTORY, watch = true), Attention(1, "Charging is weak", VehicleTab.HISTORY), Attention(1, "Note", VehicleTab.ENGINE, watch = true))
        assertEquals(listOf("Charging is weak", "The battery is low before starting", "Note"), VehicleRules.order(w).map { it.text })
        assertEquals(1, VehicleRules.worst(w)[VehicleTab.HISTORY]); assertEquals(0, VehicleRules.worst(w)[VehicleTab.ENGINE])
        // the header says only what was read
        assertNull(VehicleRules.state(null, false, null))
        assertNull(VehicleRules.state(null, false, 700f))
        assertEquals("Stopped", VehicleRules.state(0f, false, null))
        assertEquals("Driving", VehicleRules.state(40f, false, null))
        assertEquals("Engine running", VehicleRules.state(0f, true, 650f))
        assertEquals("Engine off", VehicleRules.state(0f, true, 0f))
        // the Engine tiles: both fuel trims are there, road speed and oil are not, and a turbo swaps intake air for boost
        val tiles = VehicleRules.engineTiles(false)
        assertEquals(9, tiles.size); assertTrue(tiles.containsAll(listOf("trim1", "trim2", "intake"))); assertFalse("speed" in tiles); assertFalse("oil" in tiles)
        assertTrue("boost" in VehicleRules.engineTiles(true)); assertFalse("intake" in VehicleRules.engineTiles(true))
        assertTrue(tiles.all { it in Obd.hist })
        // trip time and average wait for the trip to move
        assertFalse(VehicleRules.tripMoved(0.0)); assertTrue(VehicleRules.tripMoved(0.2))
        // each health-check line is explained in one section
        assertEquals(VehicleTab.FAULTS, VehicleRules.checkTab("Engine computer"))
        assertEquals(VehicleTab.ENGINE, VehicleRules.checkTab("Cooling"))
        assertEquals(VehicleTab.OVERVIEW, VehicleRules.checkTab("Battery"))
        // six sections, Overview first
        assertEquals(6, VehicleTab.values().size)
        assertEquals(VehicleTab.OVERVIEW, VehicleTab.values().first())
    }

    @Test fun shiftingPanel() {
        val pack = Packs.forCar(Cars.presets.first { it.id == "qx56" })
        val (m, page) = ShiftRules.job(pack)!!
        assertEquals("Transmission", m.name)
        // the same page the Performance section reads, so one request serves both
        assertEquals(PerfRules.torqueJob(pack)!!.second.read, page.read)
        // no answer: the eight solenoids are named and nothing has a value
        val empty = ShiftRules.view(page, null)
        assertEquals(listOf("Line pressure", "Converter clutch", "Low brake", "Front brake", "High/low reverse", "Input clutch", "Direct clutch", "2-3-4-6 brake"), empty.solenoids.map { it.name })
        assertTrue(empty.solenoids.all { it.commanded == null && it.measured == null }); assertNull(empty.lineKpa); assertNull(empty.fluidV)
        assertTrue(ShiftRules.view(page, IntArray(40)).solenoids.all { it.measured == null })
        // a whole answer: commanded and measured pair up, also where the two labels differ
        val b = IntArray(page.minBytes)
        fun put(at: Int, v: Int) { b[at] = v shr 8; b[at + 1] = v and 0xFF }
        put(27, 500); put(43, 480); put(35, 750); put(51, 760); put(71, 5200); b[23] = 76
        val v = ShiftRules.view(page, b)
        assertEquals(0.5f, v.solenoids[0].commanded!!, 0.001f); assertEquals(0.48f, v.solenoids[0].measured!!, 0.001f)
        assertEquals(0.75f, v.solenoids[4].commanded!!, 0.001f); assertEquals(0.76f, v.solenoids[4].measured!!, 0.001f)
        assertEquals(0f, v.solenoids[7].measured!!, 0.001f)
        assertEquals(520f, v.lineKpa!!, 0.01f); assertEquals(1.52f, v.fluidV!!, 0.001f)
        // bars run 0 to 1 A and never past either end
        assertEquals(0.48f, ShiftRules.share(0.48f), 0.001f); assertEquals(1f, ShiftRules.share(1.4f)); assertEquals(0f, ShiftRules.share(null)); assertEquals(0f, ShiftRules.share(-0.1f))
        // a vehicle without such a page keeps the plain panel
        assertNull(ShiftRules.job(null))
    }

    @Test fun readingsBySectionAndDrives() {
        // each module's readings have one home
        assertEquals(VehicleTab.ENGINE, VehicleRules.readingsTab("Engine"))
        assertEquals(VehicleTab.DRIVETRAIN, VehicleRules.readingsTab("Transmission"))
        assertEquals(VehicleTab.DRIVETRAIN, VehicleRules.readingsTab("Transfer case"))
        for (m in listOf("Body", "Climate", "Suspension", "Headlight aiming", "Cruise radar", "Pedal actuator", "IPDM", "Lane camera"))
            assertEquals(m, VehicleTab.OVERVIEW, VehicleRules.readingsTab(m))
        assertEquals("Engine readings", VehicleRules.readingsTitle(VehicleTab.ENGINE))
        assertEquals("All readings", VehicleRules.readingsTitle(null))
        // the QX56 pack splits with nothing lost and nothing listed twice
        val pack = Packs.forCar(Cars.presets.first { it.id == "qx56" })
        val all = Readings.count(Readings.jobs(pack)).first
        val parts = listOf(VehicleTab.OVERVIEW, VehicleTab.ENGINE, VehicleTab.DRIVETRAIN).map { Readings.count(Readings.jobs(pack, it)).first }
        assertTrue(all > 0); assertTrue(parts.all { it > 0 }); assertEquals(all, parts.sum())
        assertEquals(all, Readings.count(Readings.jobs(pack, null)).first)
        // how long a drive ran
        assertEquals("7 min", DriveRules.ran(445)); assertEquals("1 h 5 min", DriveRules.ran(3900)); assertEquals("0 min", DriveRules.ran(30))
    }

    @Test fun greenTheme() {
        // page and panel greys land on the warm scale, in the same order
        assertEquals(0xFF191715, Theme.warmArgb(0xFF000000)); assertEquals(0xFF27231F, Theme.warmArgb(0xFF14181E))
        assertEquals(0xFFF4EDE0, Theme.warmArgb(0xFFFFFFFF)); assertEquals(0xFFF4EDE0, Theme.warmArgb(0xFFD5DAE1))
        // strong blues become green: dark ones the block green, bright ones the light green
        assertEquals(0xFF1F4D3A, Theme.warmArgb(0xFF12305E)); assertEquals(0xFF8FD9B0, Theme.warmArgb(0xFF3D8BFF))
        // amber, red and green keep their meaning, and transparency is kept
        assertEquals(0xFFFFB02E, Theme.warmArgb(0xFFFFB02E)); assertEquals(0xFFFF5A4D, Theme.warmArgb(0xFFFF5A4D)); assertEquals(0xFF6FE08A, Theme.warmArgb(0xFF6FE08A))
        assertEquals(0x33F4EDE0, Theme.warmArgb(0x33FFFFFF))
        // the Olive theme: the same rules on its own scale, with lime where Green has light green
        assertEquals(0xFF12150F, Theme.warmArgb(0xFF000000, 2)); assertEquals(0xFFF1F0E4, Theme.warmArgb(0xFFFFFFFF, 2))
        assertEquals(0xFFCFE46A, Theme.warmArgb(0xFF3D8BFF, 2)); assertEquals(0xFF2E3526, Theme.warmArgb(0xFF12305E, 2)); assertEquals(0xFFFFB02E, Theme.warmArgb(0xFFFFB02E, 2))
        // no blue is left anywhere on the scale
        for (v in listOf(0xFF0B0D10, 0xFF171B20, 0xFF252A31, 0xFF8B94A1, 0xFF7FD4FF, 0xFFB9D6FF)) { val c = Theme.warmArgb(v); assertTrue((c and 0xFF) <= ((c shr 16) and 0xFF) || (c and 0xFF) <= ((c shr 8) and 0xFF)) }
    }
}
