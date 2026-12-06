package com.cardash.link

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Anything wrong with the other end: a wrong key, a changed or replayed message, a broken greeting. */
class LinkException(message: String) : Exception(message)

/** What a phone learns when it pairs: which tablet, what to call it, and the secret the two then share. */
class Pairing(val tabletId: String, val name: String, val secret: ByteArray)

object LinkRules {
    const val PORT = 47115
    /** How the tablet announces itself on the local network. */
    const val SERVICE = "_otto._tcp"
    const val VERSION = 1
    /** No message is ever this long; a longer one is a broken or hostile peer. */
    const val MAX_FRAME = 1 shl 20
    const val SECRET_BYTES = 32
    private const val PREFIX = "otto-pair:1:"
    private val random = SecureRandom()

    fun newSecret() = ByteArray(SECRET_BYTES).also { random.nextBytes(it) }
    fun newId(): String = ByteArray(8).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }
    fun validId(id: String) = Regex("[0-9a-f]{16}").matches(id)

    /** The text inside the pairing picture the tablet shows. The secret in it is random and far too long to guess. */
    fun pairText(tabletId: String, name: String, secret: ByteArray): String {
        require(validId(tabletId) && secret.size == SECRET_BYTES)
        return PREFIX + tabletId + ":" + Base64.getUrlEncoder().withoutPadding().encodeToString(secret) + ":" + URLEncoder.encode(name.take(40), "UTF-8")
    }

    /** Null for anything that is not a whole, well-formed pairing text. */
    fun parsePair(text: String): Pairing? {
        val t = text.trim()
        if (!t.startsWith(PREFIX)) return null
        val p = t.removePrefix(PREFIX).split(":")
        if (p.size != 3 || !validId(p[0])) return null
        val secret = runCatching { Base64.getUrlDecoder().decode(p[1]) }.getOrNull() ?: return null
        if (secret.size != SECRET_BYTES) return null
        val name = runCatching { URLDecoder.decode(p[2], "UTF-8") }.getOrNull()?.take(40)?.filter { it >= ' ' } ?: return null
        return Pairing(p[0], name.ifBlank { "Otto" }, secret)
    }

    /** A short mark for a secret, so two screens can show they hold the same one without showing it. */
    fun mark(secret: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(secret).take(3).joinToString("") { "%02X".format(it) }
}

/** HKDF with SHA-256 (RFC 5869), which turns the shared secret and both sides' fresh numbers into the keys of one connection. */
internal object Hkdf {
    private fun hmac(key: ByteArray, data: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)
    fun derive(secret: ByteArray, salt: ByteArray, info: String, length: Int = 32) = derive(secret, salt, info.toByteArray(), length)
    fun derive(secret: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val prk = hmac(salt, secret)
        var t = ByteArray(0); var out = ByteArray(0); var i = 1
        while (out.size < length) { t = hmac(prk, t + info + i.toByte()); out += t; i++ }
        return out.copyOf(length)
    }
}

/**
 * One encrypted connection. Every message is sealed with AES-256-GCM under a key used for this connection and this
 * direction only, and numbered: a message that was changed, repeated, dropped or moved fails to open and ends the link.
 */
class LinkChannel internal constructor(input: InputStream, private val output: OutputStream, sendKey: ByteArray, recvKey: ByteArray) {
    private val input = DataInputStream(input)
    private val send = SecretKeySpec(sendKey, "AES")
    private val recv = SecretKeySpec(recvKey, "AES")
    private var sent = 0L
    private var got = 0L

    private fun nonce(n: Long) = ByteArray(12).also { for (i in 0 until 8) it[11 - i] = (n ushr (8 * i)).toByte() }

    @Synchronized fun send(text: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, send, GCMParameterSpec(128, nonce(sent))) }
        val sealed = c.doFinal(text.toByteArray(Charsets.UTF_8))
        if (sealed.size > LinkRules.MAX_FRAME) throw LinkException("message too long")
        sent++
        val n = sealed.size
        output.write(byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte()) + sealed)
        output.flush()
    }

    /** The next message, or null when the other end closed the connection cleanly between messages. */
    fun receive(): String? {
        val n = try { input.readInt() } catch (e: EOFException) { return null }
        if (n < 16 || n > LinkRules.MAX_FRAME) throw LinkException("bad message length")
        val sealed = ByteArray(n)
        try { input.readFully(sealed) } catch (e: EOFException) { throw LinkException("message cut short") }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, recv, GCMParameterSpec(128, nonce(got))) }
        val plain = try { c.doFinal(sealed) } catch (e: Exception) { throw LinkException("message did not open") }
        got++
        return String(plain, Charsets.UTF_8)
    }
}

/**
 * The greeting. Each side sends a fresh random number in the clear; the keys come from those and the shared secret, so
 * a recording of an old connection opens nothing. Each side then proves it holds the secret by sealing one message
 * the other can open. Nothing secret is ever sent, and a stranger learns only the phone's random id.
 */
object LinkHandshake {
    private val MAGIC = "OTTO1".toByteArray()
    private const val HELLO = "otto-hello"
    private const val WELCOME = "otto-welcome"
    private val random = SecureRandom()

    private fun channel(i: InputStream, o: OutputStream, secret: ByteArray, cn: ByteArray, sn: ByteArray, client: Boolean): LinkChannel {
        val c2s = Hkdf.derive(secret, cn + sn, "otto phone to tablet")
        val s2c = Hkdf.derive(secret, cn + sn, "otto tablet to phone")
        return if (client) LinkChannel(i, o, c2s, s2c) else LinkChannel(i, o, s2c, c2s)
    }

    /** The phone's side. Throws [LinkException] when the other end is not the tablet it paired with. */
    fun phone(input: InputStream, output: OutputStream, phoneId: String, secret: ByteArray): LinkChannel {
        require(LinkRules.validId(phoneId))
        val cn = ByteArray(16).also { random.nextBytes(it) }
        output.write(MAGIC + cn + phoneId.toByteArray()); output.flush()
        val sn = ByteArray(16)
        try { DataInputStream(input).readFully(sn) } catch (e: java.io.IOException) { throw LinkException("the tablet hung up") }
        val ch = channel(input, output, secret, cn, sn, client = true)
        ch.send(HELLO)
        if (ch.receive() != WELCOME) throw LinkException("the tablet did not prove itself")
        return ch
    }

    class Accepted(val channel: LinkChannel, val phoneId: String, val secret: ByteArray)

    /**
     * The tablet's side. [secretsFor] gives the secrets worth trying for a phone id: the one stored for that phone,
     * and the one on the pairing screen if it is open. Throws [LinkException] for anyone holding none of them.
     */
    fun tablet(input: InputStream, output: OutputStream, secretsFor: (String) -> List<ByteArray>): Accepted {
        val din = DataInputStream(input)
        val head = ByteArray(MAGIC.size + 16 + 16)
        try { din.readFully(head) } catch (e: EOFException) { throw LinkException("greeting cut short") }
        if (!head.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) throw LinkException("not an Otto phone")
        val cn = head.copyOfRange(MAGIC.size, MAGIC.size + 16)
        val id = String(head, MAGIC.size + 16, 16, Charsets.US_ASCII)
        if (!LinkRules.validId(id)) throw LinkException("bad phone id")
        val sn = ByteArray(16).also { random.nextBytes(it) }
        output.write(sn); output.flush()
        // the phone's first sealed message is read once, then tried against each candidate secret
        val n = try { din.readInt() } catch (e: EOFException) { throw LinkException("greeting cut short") }
        if (n < 16 || n > 256) throw LinkException("bad greeting")
        val first = ByteArray(n); try { din.readFully(first) } catch (e: EOFException) { throw LinkException("greeting cut short") }
        val framed = byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte()) + first
        for (secret in secretsFor(id).take(4)) {
            val ch = channel(java.io.SequenceInputStream(framed.inputStream(), input), output, secret, cn, sn, client = false)
            val ok = try { ch.receive() == HELLO } catch (e: LinkException) { false }
            if (ok) { ch.send(WELCOME); return Accepted(ch, id, secret) }
        }
        throw LinkException("unknown phone")
    }
}
