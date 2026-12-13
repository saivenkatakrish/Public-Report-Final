package `in`.publicreport.app

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.abs

internal class GeminiLiveVoice {
    interface Listener {
        fun onAudioState()
        fun onTranscript(text: String, resident: Boolean)
        fun onDraft(draft: JSONObject)
        fun onTurnComplete() = Unit
        fun onConfirmed(continuous: Boolean)
        fun onCapturePhoto()
        fun onReportChoice(another: Boolean)
        fun onError(message: String)
    }

    private sealed interface Playback {
        data class Chunk(val bytes: ByteArray) : Playback
        data class End(val listen: Boolean) : Playback
        data object Flush : Playback
    }

    private class Session(val listener: Listener) {
        // Gemini streams a reply faster than it plays, in many small chunks. A fixed 320-chunk cap made long
        // replies overflow and end the session mid-sentence; one reply is only a few MB even unbounded.
        val queue = LinkedBlockingQueue<Playback>()
        @Volatile var socket: WebSocket? = null
        @Volatile var closed = false
        @Volatile var ready = false
        @Volatile var continuous = false
        @Volatile var reportAudioPaused = false
        @Volatile var listening = false
        @Volatile var level = 0f
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var activeSession: Session? = null
    val active: Boolean get() = activeSession != null
    val ready: Boolean get() = activeSession?.ready == true
    val listening: Boolean get() = activeSession?.listening == true
    val audioLevel: Float get() = activeSession?.level ?: 0f

    fun start(origin: String, idToken: String, draft: JSONObject, listener: Listener) {
        stop()
        val request = Request.Builder()
            .url(origin.replaceFirst("https://", "wss://") + "/voice")
            .header("Authorization", "Bearer $idToken")
            .build()
        val session = Session(listener)
        activeSession = session
        session.socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (session.closed || !webSocket.send(draft.toString())) webSocket.cancel()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (session.closed) return
                val event = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (event.optString("kind")) {
                    "ready" -> {
                        if (session.ready) return
                        session.ready = true
                        session.continuous = event.optBoolean("fullReport")
                        setListening(session, true)
                        startPlayback(session)
                        startMicrophone(session)
                    }
                    "input" -> dispatch(session) { onTranscript(event.optString("text"), true) }
                    "output" -> dispatch(session) { onTranscript(event.optString("text"), false) }
                    "draft" -> dispatch(session) { onDraft(event) }
                    "confirmed" -> dispatch(session) {
                        if (!session.continuous) stop()
                        else pauseReportAudio(session)
                        onConfirmed(session.continuous)
                    }
                    "capture_photo" -> {
                        pauseReportAudio(session)
                        dispatch(session) { onCapturePhoto() }
                    }
                    "report_choice" -> {
                        pauseReportAudio(session)
                        if (event.has("another")) dispatch(session) { onReportChoice(event.getBoolean("another")) }
                    }
                    "turn_done" -> {
                        dispatch(session) { onTurnComplete() }
                        enqueue(session, Playback.End(event.optBoolean("listen", true)))
                    }
                    "interrupt" -> {
                        session.queue.clear()
                        enqueue(session, Playback.Flush)
                    }
                    "error" -> fail(session, event.optString("message"))
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (session.closed || bytes.size == 0) return
                setListening(session, false)
                enqueue(session, Playback.Chunk(bytes.toByteArray()))
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
                fail(session, "The live voice session ended. Tap the mic to start again.")
            }

            override fun onFailure(webSocket: WebSocket, error: Throwable, response: Response?) {
                val message = if (response?.code in setOf(401, 403)) {
                    "The voice gateway declined sign-in. Tap the microphone to retry."
                } else {
                    "Gemini Live could not connect. Check your internet and try again."
                }
                fail(session, message)
            }
        })
    }

    fun stop() {
        val session = activeSession ?: return
        activeSession = null
        session.closed = true
        session.listening = false
        session.queue.clear()
        session.socket?.cancel()
    }

    fun sendReportEvent(event: String, waitForReply: Boolean): Boolean {
        val session = activeSession?.takeIf { it.ready && it.continuous } ?: return false
        session.reportAudioPaused = !waitForReply
        setListening(session, false)
        return session.socket?.send(JSONObject().put("kind", "report_event").put("event", event).toString()) == true
    }

    private fun pauseReportAudio(session: Session) {
        session.reportAudioPaused = true
        setListening(session, false)
    }

    private fun setListening(session: Session, value: Boolean) {
        if (session.closed || session.listening == value || value && session.reportAudioPaused) return
        session.listening = value
        dispatch(session) { onAudioState() }
    }

    private fun enqueue(session: Session, item: Playback) {
        session.queue.offer(item)
    }

    private fun dispatch(session: Session, callback: Listener.() -> Unit) {
        main.post {
            if (!session.closed && activeSession === session) session.listener.callback()
        }
    }

    private fun fail(session: Session, text: String) {
        dispatch(session) {
            stop()
            onError(text.ifBlank { "The live voice session ended." })
        }
    }

    @SuppressLint("MissingPermission")
    private fun startMicrophone(session: Session) {
        thread(name = "gemini-live-mic", isDaemon = true) {
            var recorder: AudioRecord? = null
            try {
                val chunk = ByteArray(1280)
                val min = AudioRecord.getMinBufferSize(16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                require(min > 0)
                val capture = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION, 16_000,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(min, chunk.size * 3),
                )
                recorder = capture
                check(capture.state == AudioRecord.STATE_INITIALIZED)
                if (session.closed) return@thread
                capture.startRecording()
                check(capture.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                var stalledSince = 0L
                while (!session.closed) {
                    val count = capture.read(chunk, 0, chunk.size)
                    check(count > 0)
                    if (!session.listening) continue
                    var peak = 0
                    for (index in 0 until count - 1 step 2) {
                        val sample = ((chunk[index + 1].toInt() shl 8) or (chunk[index].toInt() and 255))
                        peak = maxOf(peak, abs(sample))
                    }
                    session.level = (peak / 8000f).coerceIn(0f, 1f)
                    val socket = session.socket ?: break
                    if (socket.queueSize() > 64 * 1024) {
                        // About two seconds of speech is waiting to go out. On mobile data this is usually a
                        // short stall, so skip this frame and keep the session; give up only if it lasts.
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (stalledSince == 0L) stalledSince = now
                        if (now - stalledSince > 15_000) {
                            fail(session, "The connection is too slow for live voice. Try again.")
                            break
                        }
                        continue
                    }
                    stalledSince = 0L
                    if (!socket.send(chunk.toByteString(0, count - count % 2))) {
                        fail(session, "The live voice connection was interrupted.")
                        break
                    }
                }
            } catch (_: Exception) {
                if (!session.closed) fail(session, "The microphone is unavailable. Check the app permission.")
            } finally {
                recorder?.let {
                    runCatching { it.stop() }
                    it.release()
                }
            }
        }
    }

    private fun startPlayback(session: Session) {
        thread(name = "gemini-live-audio", isDaemon = true) {
            var track: AudioTrack? = null
            try {
                val channel = AudioFormat.CHANNEL_OUT_MONO
                val format = AudioFormat.ENCODING_PCM_16BIT
                val min = AudioTrack.getMinBufferSize(24_000, channel, format)
                require(min > 0)
                val output = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder().setSampleRate(24_000).setChannelMask(channel)
                            .setEncoding(format).build(),
                    )
                    .setBufferSizeInBytes(min * 2).setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                track = output
                check(output.state == AudioTrack.STATE_INITIALIZED)
                if (session.closed) return@thread
                output.play()
                var framesWritten = 0L
                while (!session.closed) {
                    when (val segment = session.queue.poll(150, TimeUnit.MILLISECONDS)) {
                        is Playback.Chunk -> {
                            var offset = 0
                            while (!session.closed && offset < segment.bytes.size) {
                                val written = output.write(
                                    segment.bytes, offset, segment.bytes.size - offset, AudioTrack.WRITE_BLOCKING,
                                )
                                check(written > 0)
                                offset += written
                                framesWritten += written / 2
                            }
                        }
                        is Playback.End -> {
                            while (!session.closed &&
                                (output.playbackHeadPosition.toLong() and 0xffffffffL) < framesWritten &&
                                session.queue.isEmpty()
                            ) {
                                Thread.sleep(15)
                            }
                            if (segment.listen && session.queue.isEmpty()) setListening(session, true)
                        }
                        Playback.Flush -> {
                            output.pause()
                            output.flush()
                            framesWritten = 0
                            output.play()
                            if (session.queue.isEmpty()) setListening(session, true)
                        }
                        null -> Unit
                    }
                }
            } catch (_: Exception) {
                if (!session.closed) fail(session, "Could not play the live voice. Try again.")
            } finally {
                track?.let {
                    runCatching { it.stop() }
                    it.release()
                }
            }
        }
    }

    private companion object {
        val client = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).build()
    }
}
