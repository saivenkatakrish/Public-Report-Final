package `in`.publicreport.app

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlin.math.pow

internal class LiveRecognition(private val context: Context) {
    private var recognizer: SpeechRecognizer? = null
    val active: Boolean get() = recognizer != null
    var finishing = false
        private set
    var audioLevel = 0f
        private set

    fun start(
        language: String,
        onPartial: (String) -> Unit,
        onFinishing: () -> Unit,
        onResult: (String?) -> Unit,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || active) return false
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) return false

        val session = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }
            .getOrNull() ?: return false
        recognizer = session
        val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "$language-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        fun text(result: Bundle?): String? =
            result?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

        fun deliver(result: String?) {
            if (recognizer !== session) return
            release()
            onResult(result)
        }
        return runCatching {
            session.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) {
                    if (recognizer !== session) return
                    audioLevel = 10.0.pow((rmsdB.toDouble() - 12.0) / 20.0)
                        .toFloat().coerceIn(0f, 1f)
                }
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() {
                    if (recognizer !== session || finishing) return
                    finishing = true
                    onFinishing()
                }
                override fun onError(error: Int) = deliver(null)
                override fun onResults(results: Bundle?) = deliver(text(results))
                override fun onPartialResults(partialResults: Bundle?) {
                    if (recognizer === session) text(partialResults)?.let(onPartial)
                }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            session.startListening(request)
        }.onFailure { release() }.isSuccess
    }

    fun stop() {
        val session = recognizer ?: return
        if (finishing) return
        finishing = true
        session.stopListening()
    }

    fun cancel() {
        val session = recognizer ?: return
        recognizer = null
        finishing = false
        audioLevel = 0f
        runCatching { session.cancel() }
        session.destroy()
    }

    private fun release() {
        val session = recognizer ?: return
        recognizer = null
        finishing = false
        audioLevel = 0f
        session.destroy()
    }
}
