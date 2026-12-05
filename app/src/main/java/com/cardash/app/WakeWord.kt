package com.cardash.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * "Hey Otto" hands-free trigger. A small offline speech model (Vosk) listens on the tablet's
 * microphone for just that phrase while the dashboard is on screen; nothing it hears leaves
 * the tablet. On a match it hands over to Otto's normal listening.
 *
 * The model (~40 MB) is downloaded once, when the user turns the feature on in Settings.
 */
/** How sure the recogniser must be before "Hey Otto" wakes him. Tested in PagesTest.kt. */
object WakeRules {
    val LEVELS = listOf("Lowest", "Low", "Normal", "High", "Highest")
    const val NORMAL = 2
    /** How sure (0 to 1) of each of the two words, by setting. Normal is the 0.85 Otto has always used. */
    fun minConfidence(level: Int) = listOf(0.97, 0.92, 0.85, 0.72, 0.55)[level.coerceIn(0, LEVELS.size - 1)]
    /** Exactly the two words, and the less sure of them sure enough. */
    fun fires(words: Int, minConf: Double, level: Int) = words == 2 && minConf >= minConfidence(level)
}

object WakeWord {
    private const val MODEL_NAME = "vosk-model-small-en-us-0.15"
    private const val MODEL_URL = "https://alphacephei.com/vosk/models/$MODEL_NAME.zip"

    /** Short human-readable state for Settings: "Listening for Hey Otto", "Downloading 40%"... */
    var status by mutableStateOf("Off")
    var downloading by mutableStateOf(false)
    /** What the last "Hey Otto" it heard came to, for the sensitivity setting. Blank until one is heard. */
    var last by mutableStateOf("")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var model: Model? = null
    private var service: SpeechService? = null
    private var foreground = false
    /** Set as soon as the phrase is heard, so queued duplicate results from the same utterance are ignored. */
    private var fired = false
    private val ctx get() = Otto.app

    private fun modelDir() = File(ctx.filesDir, "vosk/$MODEL_NAME")
    private fun hasModel() = File(modelDir(), "am/final.mdl").exists()
    private fun hasMic() = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Called when the Settings switch changes. Downloads the model the first time. */
    fun setEnabled(on: Boolean) {
        Prefs.wake = on; Prefs.save()
        if (!on) { stop(); status = "Off"; return }
        if (!hasMic()) { status = "Needs microphone permission"; Otto.requestMic?.invoke(); return }
        if (hasModel()) resume() else download()
    }

    private fun download() {
        if (downloading) return
        downloading = true; status = "Downloading speech model…"
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val root = File(ctx.filesDir, "vosk").apply { mkdirs() }
                    val c = URL(MODEL_URL).openConnection() as HttpURLConnection
                    c.connectTimeout = 15000; c.readTimeout = 30000
                    val total = c.contentLengthLong
                    var read = 0L
                    val counting = object : java.io.FilterInputStream(c.inputStream) {
                        override fun read(b: ByteArray, off: Int, len: Int): Int {
                            val n = super.read(b, off, len)
                            if (n > 0) { read += n; if (total > 0) status = "Downloading speech model… ${(read * 100 / total)}%" }
                            return n
                        }
                    }
                    ZipInputStream(counting).use { zip ->
                        while (true) {
                            val e = zip.nextEntry ?: break
                            val out = File(root, e.name)
                            // never write outside the model folder, whatever the archive says
                            if (!out.canonicalPath.startsWith(root.canonicalPath + File.separator)) continue
                            if (e.isDirectory) out.mkdirs() else { out.parentFile?.mkdirs(); out.outputStream().use { zip.copyTo(it) } }
                        }
                    }
                    hasModel()
                }.getOrDefault(false)
            }
            downloading = false
            if (ok) resume() else { status = "Download failed — check the connection and try again"; Prefs.wake = false; Prefs.save() }
        }
    }

    /** Dashboard came to the front (or Otto finished): start listening if everything is in place. */
    fun resume() {
        foreground = true
        if (!Prefs.wake || service != null || downloading) return
        if (Otto.state != Otto.State.IDLE) return
        if (!hasMic()) { status = "Needs microphone permission"; return }
        if (!hasModel()) { status = "Speech model not downloaded"; return }
        scope.launch {
            try {
                delay(500) // don't grab the microphone in the same instant Otto is releasing or about to take it
                val m = model ?: withContext(Dispatchers.IO) { Model(modelDir().absolutePath) }.also { model = it }
                if (!foreground || !Prefs.wake || service != null || Otto.state != Otto.State.IDLE) return@launch
                // Restricting the recogniser to these phrases makes it a keyword spotter rather than a dictation engine.
                // The extra phrases are decoys: similar-sounding speech lands on them instead of on "hey otto".
                val rec = Recognizer(m, 16000f, "[\"hey otto\", \"hey\", \"otto\", \"auto\", \"hello\", \"okay\", \"hey you\", \"hey there\", \"a lot\", \"oh no\", \"[unk]\"]")
                rec.setWords(true) // per-word confidence in final results
                fired = false
                service = SpeechService(rec, 16000f).also { it.startListening(listener) }
                status = "Listening for “Hey Otto”"
            } catch (e: Throwable) {
                status = "Couldn't start: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    /** Free the microphone (Otto is about to listen, or the dashboard left the screen). */
    fun pause(leavingScreen: Boolean = false) {
        if (leavingScreen) foreground = false
        stop()
        if (Prefs.wake && !downloading) status = "Paused"
    }

    private fun stop() {
        service?.let { runCatching { it.stop(); it.shutdown() } }
        service = null
    }

    private fun heard(json: String?, key: String) {
        if (fired) return
        // Only a finished utterance that is exactly the phrase counts, and the recogniser must be sure of both words.
        val o = runCatching { JSONObject(json ?: "{}") }.getOrNull() ?: return
        if (o.optString(key).trim() != "hey otto") return
        val words = o.optJSONArray("result") ?: return
        var minConf = 1.0
        for (i in 0 until words.length()) minConf = minOf(minConf, words.getJSONObject(i).optDouble("conf", 0.0))
        val enough = WakeRules.fires(words.length(), minConf, Prefs.wakeLevel)
        android.util.Log.i("Otto", "wake phrase heard, confidence $minConf, level ${Prefs.wakeLevel}, ${if (enough) "woke" else "not enough"}")
        last = "Last heard: ${(minConf * 100).toInt()}% sure, " + if (enough) "woke up." else "not enough at this setting (needs ${(WakeRules.minConfidence(Prefs.wakeLevel) * 100).toInt()}%)."
        if (!enough) return
        fired = true
        stop()
        // the soft chime when chimes are on; the plain beep otherwise, so there is always a sign he heard
        val tone = if (Prefs.chimes) { Chime.play(Chime.WAKE); null } else runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 70).also { it.startTone(ToneGenerator.TONE_PROP_BEEP, 120) } }.getOrNull()
        scope.launch {
            delay(if (Prefs.chimes) 420 else 250)
            runCatching { tone?.release() }
            Otto.listen()
        }
    }

    private val listener = object : RecognitionListener {
        override fun onPartialResult(hypothesis: String?) {} // partial guesses caused false triggers
        override fun onResult(hypothesis: String?) = heard(hypothesis, "text")
        override fun onFinalResult(hypothesis: String?) {}
        override fun onError(exception: Exception?) { stop(); status = "Microphone error: ${exception?.message}" }
        override fun onTimeout() {}
    }
}
