package app.remoto.feature.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/** What the recognizer is doing, for the listening sheet. */
sealed interface VoiceState {
    data object Idle : VoiceState

    /** Listening; [partial] is the text heard so far, [level] 0..1 the input loudness (drives the pulse). */
    data class Listening(val partial: String = "", val level: Float = 0f) : VoiceState

    /** Final transcript. */
    data class Heard(val text: String) : VoiceState

    data class Error(val kind: VoiceErrorKind) : VoiceState
}

enum class VoiceErrorKind {
    /** Nothing understood / silence. */
    NO_MATCH,
    /** No recognition service on this phone. */
    UNAVAILABLE,
    /** Microphone permission missing. */
    PERMISSION,
    /** Audio, network or service failure. */
    OTHER,
}

/**
 * Thin wrapper over [SpeechRecognizer] (must be used on the main thread). Prefers on-device recognition
 * ([SpeechRecognizer.createOnDeviceSpeechRecognizer], API 33+ when the phone has it) and falls back to the default
 * recognition service once if the on-device one cannot handle the language. Either way the phone's own speech service
 * does the work: Remoto never records, stores or sends audio itself.
 */
class VoiceRecognizer(private val context: Context, private val onState: (VoiceState) -> Unit) {
    private var recognizer: SpeechRecognizer? = null
    private var usingOnDevice = false
    private var fellBack = false

    /** `true` when the on-device recognizer is in use (shown in the privacy note). */
    val isOnDevice: Boolean get() = usingOnDevice

    fun start() {
        stop()
        if (!SpeechRecognizer.isRecognitionAvailable(context) && !onDeviceAvailable()) {
            onState(VoiceState.Error(VoiceErrorKind.UNAVAILABLE))
            return
        }
        val onDevice = !fellBack && onDeviceAvailable()
        val created = runCatching {
            if (onDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context)
            }
        }.getOrNull()
        if (created == null) {
            onState(VoiceState.Error(VoiceErrorKind.UNAVAILABLE))
            return
        }
        usingOnDevice = onDevice
        recognizer = created
        created.setRecognitionListener(listener)
        onState(VoiceState.Listening())
        created.startListening(recognizerIntent())
    }

    /** Stops listening early; the recognizer still delivers what it heard. */
    fun finish() {
        recognizer?.stopListening()
    }

    fun stop() {
        recognizer?.let {
            runCatching { it.cancel() }
            runCatching { it.destroy() }
        }
        recognizer = null
    }

    private fun onDeviceAvailable(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)

    private fun recognizerIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
    }

    private var lastPartial = ""

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            lastPartial = ""
        }

        override fun onBeginningOfSpeech() = Unit

        override fun onRmsChanged(rmsdB: Float) {
            // Typical range −2..10 dB.
            onState(VoiceState.Listening(lastPartial, ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)))
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() = Unit

        override fun onError(error: Int) {
            val languageProblem = error == ERROR_LANGUAGE_NOT_SUPPORTED || error == ERROR_LANGUAGE_UNAVAILABLE ||
                error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED || error == SpeechRecognizer.ERROR_CLIENT
            if (usingOnDevice && !fellBack && languageProblem && SpeechRecognizer.isRecognitionAvailable(context)) {
                fellBack = true
                start()
                return
            }
            val kind = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> VoiceErrorKind.NO_MATCH
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> VoiceErrorKind.PERMISSION
                else -> if (lastPartial.isNotBlank()) null else VoiceErrorKind.OTHER
            }
            if (kind == null) onState(VoiceState.Heard(lastPartial)) else onState(VoiceState.Error(kind))
            stop()
        }

        override fun onResults(results: Bundle?) {
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull { it.isNotBlank() } ?: lastPartial
            onState(if (text.isBlank()) VoiceState.Error(VoiceErrorKind.NO_MATCH) else VoiceState.Heard(text))
            stop()
        }

        override fun onPartialResults(partialResults: Bundle?) {
            partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
                lastPartial = it
                onState(VoiceState.Listening(it))
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private companion object {
        // SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED / ERROR_LANGUAGE_UNAVAILABLE (API 31), inlined for minSdk 26.
        const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
        const val ERROR_LANGUAGE_UNAVAILABLE = 13
    }
}
