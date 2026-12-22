package com.netadmindave.inknotes2

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Speech to text with Android's recognizer. Keeps listening across pauses until stop() (the system
 * recognizer ends a session after a few seconds of silence, so it is restarted and the text appended).
 */
class Dictation(private val ctx: Context) {
    private var sr: SpeechRecognizer? = null
    private var done = StringBuilder()
    private var onText: ((String) -> Unit)? = null
    private var onEnd: ((String) -> Unit)? = null
    private var onError: ((String) -> Unit)? = null
    @Volatile var active = false; private set
    private var continuous = true

    val available get() = SpeechRecognizer.isRecognitionAvailable(ctx)

    /** `text` gets the running transcript (final words + the current partial phrase); `end` the final text. */
    fun start(continuous: Boolean, text: (String) -> Unit, end: (String) -> Unit, error: (String) -> Unit) {
        stop(silent = true)
        if (!available) { error("Speech recognition isn't available on this device"); return }
        this.continuous = continuous
        done = StringBuilder(); onText = text; onEnd = end; onError = error
        active = true
        listen()
    }

    private fun listen() {
        val r = SpeechRecognizer.createSpeechRecognizer(ctx)
        sr = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) {
                val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
                onText?.invoke(join(done.toString(), p))
            }
            override fun onResults(results: Bundle?) {
                val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (t.isNotBlank()) { if (done.isNotEmpty()) done.append(' '); done.append(t.trim()) }
                onText?.invoke(done.toString())
                restartOrFinish()
            }
            override fun onError(error: Int) {
                val silence = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                if (silence) { restartOrFinish(); return }
                val msg = when (error) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is needed"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "No connection for speech recognition (download offline speech in Android settings to use it offline)"
                    else -> "Speech recognition stopped (code $error)"
                }
                if (done.isNotEmpty()) finish() else { active = false; release(); onError?.invoke(msg) }
            }
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3000L)
        if (android.os.Build.VERSION.SDK_INT >= 33) i.putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY)
        r.startListening(i)
    }

    private fun join(a: String, b: String) = if (a.isEmpty()) b else "$a $b"

    private fun restartOrFinish() {
        if (active && continuous) { release(); listen() } else finish()
    }

    private fun finish() {
        val t = done.toString()
        active = false
        release()
        onEnd?.invoke(t)
    }

    private fun release() { try { sr?.destroy() } catch (_: Exception) {}; sr = null }

    /** Stop listening; the text so far is delivered to `end` (unless silent). */
    fun stop(silent: Boolean = false) {
        if (!active) { release(); return }
        if (silent) { active = false; release(); return }
        finish()
    }
}
