package com.example.pdfreader

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Reads text aloud with Android's TextToSpeech. Long pages are split into chunks the engine
 * accepts; [Listener.onFinished] is called when the last chunk of a page has been spoken.
 */
class ReadAloud(context: Context, private val listener: Listener) : TextToSpeech.OnInitListener {

    interface Listener {
        fun onFinished()
        fun onUnavailable()
    }

    private val main = Handler(Looper.getMainLooper())
    private val tts = TextToSpeech(context.applicationContext, this)
    private var ready = false
    private var pending: String? = null

    // Each speak() or stop() starts a new generation, so callbacks from old text are ignored.
    @Volatile
    private var generation = 0

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            main.post { listener.onUnavailable() }
            return
        }
        ready = true
        tts.setLanguage(Locale.getDefault())
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) {
                pageEnded(utteranceId)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                pageEnded(utteranceId)
            }
        })
        pending?.let {
            pending = null
            speakNow(it)
        }
    }

    fun speak(text: String) {
        generation++
        if (ready) speakNow(text) else pending = text
    }

    fun stop() {
        generation++
        pending = null
        if (ready) tts.stop()
    }

    fun shutdown() {
        stop()
        tts.shutdown()
    }

    private fun pageEnded(utteranceId: String?) {
        val expected = endId(generation)
        if (utteranceId != expected) return
        main.post { if (utteranceId == endId(generation)) listener.onFinished() }
    }

    private fun speakNow(text: String) {
        val chunks = split(text, (TextToSpeech.getMaxSpeechInputLength() - 100).coerceAtLeast(500))
        val gen = generation
        chunks.forEachIndexed { i, chunk ->
            val id = if (i == chunks.lastIndex) endId(gen) else "part_${gen}_$i"
            val mode = if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            tts.speak(chunk, mode, null, id)
        }
    }

    private fun endId(gen: Int) = "end_$gen"

    private fun split(text: String, max: Int): List<String> {
        val chunks = ArrayList<String>()
        var rest = text
        while (rest.length > max) {
            var cut = rest.lastIndexOf(". ", max)
            if (cut < max / 2) cut = rest.lastIndexOf(' ', max)
            if (cut <= 0) cut = max else cut += 1
            chunks.add(rest.substring(0, cut).trim())
            rest = rest.substring(cut)
        }
        if (rest.isNotBlank()) chunks.add(rest.trim())
        return chunks
    }
}
