package com.cardash.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Soft chimes: a quiet tone when a warning arrives, on arrival, and when Otto wakes. Each one is a few bell-like
 * notes made here from sine waves, so there are no sound files. Music is asked to dip for the half second or so a
 * chime lasts. One setting turns them all off; urgent warnings are still spoken either way.
 */
object Chime {
    const val NOTE = 0     // something to look at
    const val URGENT = 1   // an urgent warning
    const val ARRIVE = 2
    const val WAKE = 3     // Otto heard his name

    private const val RATE = 44100

    /** Each chime as notes: pitch in Hz and how long before the next note starts, in seconds. */
    private fun notes(kind: Int): List<Pair<Double, Double>> = when (kind) {
        URGENT -> listOf(784.0 to 0.17, 784.0 to 0.17, 587.3 to 0.45)
        ARRIVE -> listOf(523.3 to 0.13, 659.3 to 0.13, 784.0 to 0.5)
        WAKE -> listOf(880.0 to 0.09, 1174.7 to 0.22)
        else -> listOf(880.0 to 0.40)
    }

    /** The sound itself, 16-bit mono. Pure, so its length and loudness are checked on the PC. */
    fun samples(kind: Int): ShortArray {
        val ns = notes(kind)
        val total = ((ns.sumOf { it.second } + 0.25) * RATE).toInt()
        val out = FloatArray(total)
        var at = 0
        for ((hz, gap) in ns) {
            val len = minOf(total - at, (0.6 * RATE).toInt())
            for (i in 0 until len) {
                val t = i / RATE.toDouble()
                // a quick, click-free start, then dying away like a struck bell; a little of the octave above for colour
                val env = minOf(1.0, t / 0.008) * exp(-t * 7.5)
                out[at + i] += (env * (sin(2 * PI * hz * t) + 0.25 * sin(4 * PI * hz * t))).toFloat()
            }
            at += (gap * RATE).toInt()
        }
        // quiet: about a fifth of full scale at its loudest
        val peak = out.maxOf { kotlin.math.abs(it) }.coerceAtLeast(1e-6f)
        return ShortArray(total) { (out[it] / peak * 0.22f * Short.MAX_VALUE).toInt().toShort() }
    }

    fun play(kind: Int) {
        if (!Prefs.chimes) return
        thread(isDaemon = true, name = "chime") {
            runCatching {
                val pcm = samples(kind)
                val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                val am = Otto.app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attrs).setOnAudioFocusChangeListener { }.build()
                am.requestAudioFocus(focus)
                val track = AudioTrack.Builder().setAudioAttributes(attrs)
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 2).build()
                try {
                    track.write(pcm, 0, pcm.size)
                    track.play()
                    Thread.sleep(pcm.size * 1000L / RATE + 60)
                } finally {
                    runCatching { track.release() }
                    am.abandonAudioFocusRequest(focus)
                }
            }
        }
    }
}
