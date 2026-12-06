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
