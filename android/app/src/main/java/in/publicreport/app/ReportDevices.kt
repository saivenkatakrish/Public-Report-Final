package `in`.publicreport.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.ExifInterface
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

internal class ReportRecorder(private val directory: File) {
    private val main = Handler(Looper.getMainLooper())
    private var capture: Capture? = null

    val isRecording get() = capture != null
    val audioLevel: Float get() = capture?.level ?: 0f
    var onCancelled: (() -> Unit)? = null

    @SuppressLint("MissingPermission")
    fun start(automatic: Boolean, confirmation: Boolean, finish: (File?) -> Unit) {
        if (isRecording) return
        val chunk = ShortArray(1600)
        val sampleBytes = chunk.size * Short.SIZE_BYTES
        val minBuffer = AudioRecord.getMinBufferSize(
            RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        check(minBuffer > 0)
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer, sampleBytes * 4),
        )
        try {
            check(recorder.state == AudioRecord.STATE_INITIALIZED)
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
        } catch (error: Exception) {
            recorder.release()
            throw error
        }
        val current = Capture()
        capture = current
        Thread({
            val audio = runCatching {
                val file = File.createTempFile("public-report-", ".wav", directory)
                try {
                    RandomAccessFile(file, "rw").use { stream ->
                        stream.write(ByteArray(44))
                        val buffer = ByteBuffer.allocate(sampleBytes).order(ByteOrder.LITTLE_ENDIAN)
                        var samples = 0
                        var lastVoice = 0
                        var voicedSamples = 0
                        var peak = 0
                        val limit = if (confirmation) 8 else 20
                        val silence = RATE * (if (confirmation) 7 else 8) / 10
                        while (current.running.get() && samples < RATE * limit) {
                            val count = recorder.read(chunk, 0, chunk.size)
                            if (count <= 0) throw IOException("Audio recording ended")
                            buffer.clear()
                            var energy = 0.0
                            for (index in 0 until count) {
                                val sample = chunk[index]
                                peak = maxOf(peak, kotlin.math.abs(sample.toInt()))
                                buffer.putShort(sample)
                                energy += sample.toDouble() * sample
                            }
                            samples += count
                            current.level = (kotlin.math.sqrt(energy / count) / 6500.0)
                                .toFloat()
                                .coerceIn(0f, 1f)
                            if (energy / count > 230.0 * 230.0) {
                                lastVoice = samples
                                voicedSamples += count
                            }
                            stream.write(buffer.array(), 0, buffer.position())
                            if (automatic && voicedSamples >= RATE / 5 && samples - lastVoice >= silence) break
                            if (automatic && lastVoice == 0 && samples >= RATE * 12) break
                        }
                        android.util.Log.i("PublicReportMic", "samples=$samples voiced=$voicedSamples peak=$peak")
                        if (samples < RATE / 4) throw IOException("Audio recording was too short")
                        stream.seek(0)
                        stream.write(wavHeader(samples * Short.SIZE_BYTES))
                    }
                    file
                } catch (error: Exception) {
                    file.delete()
                    throw error
                }
            }.onFailure { error ->
                android.util.Log.w("PublicReportMic", "Audio capture failed: ${error.javaClass.simpleName}")
            }.getOrNull()
            runCatching { recorder.stop() }
            recorder.release()
            main.post {
                if (capture === current) capture = null
                if (current.cancelled) {
                    audio?.delete()
                    onCancelled?.invoke()
                } else {
                    finish(audio)
                }
            }
        }, "public-report-recording").start()
    }

    fun stop() {
        capture?.running?.set(false)
    }

    fun cancel() {
        capture?.cancelled = true
        stop()
    }

    private class Capture {
        val running = AtomicBoolean(true)
        @Volatile var level = 0f
        var cancelled = false
    }

    private companion object {
        const val RATE = 16_000

        fun wavHeader(size: Int) = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".encodeToByteArray())
            putInt(size + 36)
            put("WAVEfmt ".encodeToByteArray())
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(RATE)
            putInt(RATE * Short.SIZE_BYTES)
            putShort(Short.SIZE_BYTES.toShort())
            putShort(16)
            put("data".encodeToByteArray())
            putInt(size)
        }.array()
    }
}

internal object ReportPhoto {
    fun checkedJpeg(file: File): String? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (minOf(bounds.outWidth, bounds.outHeight) < 96) return null
        val decode = BitmapFactory.Options()
        while (maxOf(bounds.outWidth, bounds.outHeight) / decode.inSampleSize.coerceAtLeast(1) > 2400) {
            decode.inSampleSize = decode.inSampleSize.coerceAtLeast(1) * 2
        }
        val decoded = BitmapFactory.decodeFile(file.path, decode) ?: return null
        val source = orient(decoded, file)
        if (source !== decoded) decoded.recycle()
        try {
            val longEdge = maxOf(source.width, source.height)
            val sampleSize = 128
            val aspect = sampleSize.toDouble() / longEdge
            val sample = Bitmap.createScaledBitmap(
                source, (source.width * aspect).roundToInt(), (source.height * aspect).roundToInt(), true,
            )
            try {
                if (!hasDetail(sample)) return null
            } finally {
                if (sample !== source) sample.recycle()
            }
            val scale = minOf(1.0, 1280.0 / longEdge)
            val image = Bitmap.createScaledBitmap(
                source, (source.width * scale).roundToInt(), (source.height * scale).roundToInt(), true,
            )
            try {
                return ByteArrayOutputStream().use { bytes ->
                    if (!image.compress(Bitmap.CompressFormat.JPEG, 82, bytes)) return null
                    Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
                }
            } finally {
                if (image !== source) image.recycle()
            }
        } finally {
            source.recycle()
        }
    }

    private fun orient(bitmap: Bitmap, file: File): Bitmap {
        val rotation = runCatching {
            val exif = ExifInterface(file.path)
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
        if (rotation == 0f) return bitmap
        return Bitmap.createBitmap(
            bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(rotation) }, true,
        )
    }

    private fun hasDetail(bitmap: Bitmap): Boolean {
        val width = bitmap.width
        val height = bitmap.height
        if (width < 3 || height < 3) return false
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val luminance = DoubleArray(pixels.size) { index ->
            val color = pixels[index]
            (color shr 16 and 255) * .2126 + (color shr 8 and 255) * .7152 + (color and 255) * .0722
        }
        val mean = luminance.average()
        val contrast = luminance.sumOf { (it - mean) * (it - mean) } / luminance.size
        if (mean < 18 || mean > 248 || contrast < 60) return false
        var edges = 0.0
        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                val index = y * width + x
                val laplace = 4 * luminance[index] - luminance[index - 1] - luminance[index + 1] -
                    luminance[index - width] - luminance[index + width]
                edges += laplace * laplace
            }
        }
        return edges / ((width - 2) * (height - 2)) >= 3
    }
}

internal class ReportLocation(context: Context) {
    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val main = Handler(Looper.getMainLooper())
    private var listener: LocationListener? = null

    @SuppressLint("MissingPermission")
    fun request(onFix: (Location) -> Unit, onComplete: () -> Unit) {
        close()
        var best: Location? = null
        fun finish() {
            close()
            onComplete()
        }
        fun accept(location: Location?) {
            if (location == null || !location.hasAccuracy() || location.accuracy !in 0f..100_000f) return
            if (System.currentTimeMillis() - location.time > 30_000) return
            val saved = best
            if (saved == null || location.accuracy < saved.accuracy) {
                best = location
                onFix(location)
                if (location.accuracy <= 50) finish()
            }
        }
        val update = object : LocationListener {
            override fun onLocationChanged(location: Location) = accept(location)
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
            @Deprecated("Platform callback") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        listener = update
        var providerCount = 0
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            runCatching {
                if (manager.isProviderEnabled(provider)) {
                    accept(manager.getLastKnownLocation(provider))
                    if (listener === update) {
                        manager.requestLocationUpdates(provider, 0L, 0f, update, Looper.getMainLooper())
                        providerCount++
                    }
                }
            }
            if (listener !== update) return
        }
        if (providerCount == 0) finish()
        else main.postDelayed({ if (listener === update) finish() }, 12_000)
    }

    fun close() {
        listener?.let { runCatching { manager.removeUpdates(it) } }
        listener = null
    }
}
