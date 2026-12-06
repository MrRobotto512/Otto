package com.cardash.link

import java.io.File
import java.net.ServerSocket
import java.util.Base64
import kotlin.concurrent.thread

/**
 * A stand-in for the tablet, run on a computer to try the phone app without touching the tablet. It keeps one
 * pairing in a file beside the build, prints the pairing text, accepts the phone and answers every destination.
 * Arguments: "refuse" answers every destination with a refusal; "silent" never answers.
 */
fun main(args: Array<String>) {
    val keep = File("build/standin.txt")
    val saved = keep.takeIf { it.exists() }?.readLines()
    val id = saved?.getOrNull(0)?.takeIf { LinkRules.validId(it) } ?: LinkRules.newId()
    val secret = saved?.getOrNull(1)?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }?.takeIf { it.size == LinkRules.SECRET_BYTES } ?: LinkRules.newSecret()
    keep.parentFile.mkdirs(); keep.writeText(id + "\n" + Base64.getEncoder().encodeToString(secret) + "\n")
    println("PAIR " + LinkRules.pairText(id, "Stand-in Otto", secret))
    val server = ServerSocket(LinkRules.PORT)
    println("LISTENING " + LinkRules.PORT)
    while (true) {
        val c = server.accept()
        thread {
            try {
                c.soTimeout = 60000
                val a = LinkHandshake.tablet(c.getInputStream(), c.getOutputStream()) { listOf(secret) }
                println("PHONE ${a.phoneId} connected")
                if ("nosnap" !in args) a.channel.send(SnapMsg.writeAll(Garage(listOf(sampleSnap(System.currentTimeMillis())), "standin")))
                while (true) {
                    val text = a.channel.receive() ?: break
                    val m = Msg.parse(text) ?: continue
                    when (m.optString("t")) {
                        "ping" -> a.channel.send(Msg.pong())
                        "dest" -> {
                            val d = Msg.readDest(m)
                            println("DEST " + (d?.let { "${it.label} | query=${it.query} | ${it.lat},${it.lon}" } ?: "malformed: $text"))
                            if (d != null && "silent" !in args) a.channel.send(if ("refuse" in args) Msg.ack(d.id, false, "Otto could not find ${d.label}.") else Msg.ack(d.id, true, "${d.label} is on Otto's map."))
                        }
                        "svc" -> {
                            val d = SnapMsg.readDone(m, System.currentTimeMillis())
                            println("SVC " + (d?.let { "${it.car} ${it.key} at ${it.at}" } ?: "malformed: $text"))
                            if (d != null) a.channel.send(Msg.ack(d.id, true, "Logged: ${d.name}."))
                        }
                        else -> println("MSG $text")
                    }
                }
                println("PHONE ${a.phoneId} left")
            } catch (e: Exception) {
                println("REFUSED ${e.javaClass.simpleName}: ${e.message}")
            } finally { runCatching { c.close() } }
        }
    }
}

/** Made-up figures, for looking at the phone's screens only. */
private fun sampleSnap(now: Long): Snap {
    val day = 86_400_000L
    return Snap(
        "standin", "Stand-in truck", true, 62f, now - 14 * 3_600_000L, 385.0, 12.5f, now - 15 * 3_600_000L, 0, now - 14 * 3_600_000L, 15_530.0, 310f,
        listOf(SnapNote(0, "Engine oil and filter is due soon", "Last done 1 Jun 2026 · 4,610 mi ago · 92% used, by distance"), SnapNote(0, "The battery is a little low before starting", "12.1 V with the engine off. Short trips can cause this; a battery test will tell.")),
        listOf(SnapService("oil", "Engine oil and filter", 0.92f, "Last done 1 Jun 2026 · 4,610 mi ago · 92% used, by distance"), SnapService("rotate", "Tire rotation", 0.41f, "Last done 20 Aug 2026 · 3,080 mi ago · 41% used, by distance"), SnapService("air", "Engine air filter", null, "Not logged yet."), SnapService("brake", "Brake fluid", null, "Not logged yet.")),
        List(9) { i -> SnapDrive(now - (9 - i) * day + i * 2_700_000L, 6.0 + i * 4.5, 0.9 + i * 0.62, 700 + i * 310, 90 + i * 35) },
        listOf(SnapFill(now - 6 * day, 19.2f, 97f, 5.8f), SnapFill(now - 15 * day, 21.0f, 98f, 6.1f)),
    )
}
