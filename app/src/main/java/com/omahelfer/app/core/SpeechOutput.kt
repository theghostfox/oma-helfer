package com.omahelfer.app.core

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** Liest Antworten mit der Sprachausgabe des Handys vor (ohne Internet-Dienst). */
class SpeechOutput(
    context: Context,
    private val onSpeakingChanged: (Boolean) -> Unit,
    private val onUnavailable: () -> Unit
) {
    private enum class State { STARTING, READY, UNAVAILABLE }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var state = State.STARTING
    private var pendingText: String? = null
    private var lastUtteranceId = ""
    private var jobCounter = 0
    private var tts: TextToSpeech? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status -> mainHandler.post { onInit(status) } }
    }

    private fun onInit(status: Int) {
        val engine = tts ?: return
        val hasGerman = status == TextToSpeech.SUCCESS &&
            listOf(Locale.GERMANY, Locale.GERMAN).any { engine.setLanguage(it) >= TextToSpeech.LANG_AVAILABLE }
        if (!hasGerman) {
            AppLogger.warn("Vorlesen", "Keine deutsche Sprachausgabe verfügbar (Status $status).")
            state = State.UNAVAILABLE
            if (pendingText != null) {
                pendingText = null
                onUnavailable()
            }
            return
        }
        engine.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        engine.setSpeechRate(0.88f)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) = finished(utteranceId)

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finished(utteranceId)
        })
        state = State.READY
        pendingText?.let { text ->
            pendingText = null
            speak(text)
        }
    }

    private fun finished(utteranceId: String?) {
        mainHandler.post { if (utteranceId == lastUtteranceId) onSpeakingChanged(false) }
    }

    fun speak(text: String) {
        when (state) {
            State.UNAVAILABLE -> onUnavailable()
            State.STARTING -> pendingText = text
            State.READY -> {
                val engine = tts ?: return
                val chunks = splitForSpeech(text, TextToSpeech.getMaxSpeechInputLength() - 1)
                if (chunks.isEmpty()) return
                val job = ++jobCounter
                lastUtteranceId = "$job-${chunks.lastIndex}"
                val allQueued = chunks.withIndex().all { (index, chunk) ->
                    val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                    engine.speak(chunk, mode, null, "$job-$index") == TextToSpeech.SUCCESS
                }
                if (allQueued) {
                    onSpeakingChanged(true)
                } else {
                    engine.stop()
                    onSpeakingChanged(false)
                    onUnavailable()
                }
            }
        }
    }

    fun stop() {
        pendingText = null
        lastUtteranceId = ""
        tts?.stop()
        onSpeakingChanged(false)
    }

    fun shutdown() {
        pendingText = null
        lastUtteranceId = ""
        tts?.stop()
        tts?.shutdown()
        tts = null
    }

    companion object {
        /** Teilt lange Antworten möglichst an Absatz- oder Satzenden, weil Android die Länge begrenzt. */
        fun splitForSpeech(text: String, maxLength: Int): List<String> {
            val result = mutableListOf<String>()
            var rest = text.replace("•", "").trim()
            while (rest.length > maxLength) {
                val window = rest.substring(0, maxLength)
                val cut = listOf("\n", ". ", "! ", "? ", " ")
                    .map { window.lastIndexOf(it) }
                    .firstOrNull { it > maxLength / 3 }
                    ?.plus(1)
                    ?: maxLength
                result.add(rest.substring(0, cut).trim())
                rest = rest.substring(cut).trim()
            }
            if (rest.isNotBlank()) result.add(rest)
            return result
        }
    }
}
