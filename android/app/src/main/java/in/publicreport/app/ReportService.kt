package `in`.publicreport.app

import android.content.Context
import android.util.AtomicFile
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.nio.charset.StandardCharsets

internal class ReportService {
    @Volatile
    var address: String = ""

    fun transcribe(recording: File, language: String?, confirmation: Boolean): JSONObject {
        return JSONObject(call("/api/transcribe", "audio/wav", recording.readBytes(), language, confirmation).decodeToString())
    }

    fun speak(language: String, message: String): ByteArray = sendJson(
        "/api/speak", JSONObject().put("text", message).put("language", language),
    )

    fun checkPhoto(photo: String): String {
        val jpeg = Base64.decode(photo, Base64.NO_WRAP)
        return JSONObject(call("/api/photo-check", "image/jpeg", jpeg, null).decodeToString()).getString("verdict")
    }

    fun submit(report: JSONObject): Boolean {
        val receipt = JSONObject(sendJson("/api/reports", report).decodeToString())
        return receipt.optString("id") == report.getString("id")
    }

    fun track(id: String, category: String): String {
        val request = JSONObject().put("id", id).put("category", category)
        val answer = call(
            "/api/track", "application/json; charset=utf-8",
            request.toString().toByteArray(StandardCharsets.UTF_8), null, readTimeoutMs = 12_000,
        )
        val result = JSONObject(answer.decodeToString())
        if (result.optString("id") != id || result.optString("category") != category) {
            throw IOException("Tracking result did not match the report")
        }
        return result.getString("status").takeIf { it.isNotBlank() }
            ?: throw IOException("Tracking result had no status")
    }

    fun unavailableServices(readTimeoutMs: Int = 5_000): List<String> {
        val status = call("/api/status?client=android", null, null, null, readTimeoutMs = readTimeoutMs)
        val health = JSONObject(status.decodeToString())
        return listOf("transcription", "speech", "photo").filterNot(health::optBoolean)
    }

    private fun sendJson(path: String, data: JSONObject): ByteArray =
        call(path, "application/json; charset=utf-8", data.toString().toByteArray(StandardCharsets.UTF_8), null)

    private fun call(
        path: String,
        contentType: String?,
        body: ByteArray?,
        language: String?,
        confirmation: Boolean = false,
        readTimeoutMs: Int = if (body == null) 5_000 else 75_000,
    ): ByteArray {
        val endpoint = validateAddress(address) ?: throw IOException("Set the server address first")
        val uri = URI.create(endpoint + path)
        val url = uri.toURL()
        // A trusted LAN endpoint must be reached directly, including on Wi-Fi with a system proxy.
        val connection = (if (uri.scheme.equals("http", ignoreCase = true)) url.openConnection(Proxy.NO_PROXY)
        else url.openConnection()) as HttpURLConnection
        try {
            connection.connectTimeout = 5_000
            connection.readTimeout = readTimeoutMs
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent", "PublicReport-Android/${BuildConfig.VERSION_NAME}")
            if (body != null) {
                connection.requestMethod = "POST"
                connection.setRequestProperty("Content-Type", contentType)
                if (language != null) connection.setRequestProperty("X-RoadReport-Language", language)
                if (confirmation) connection.setRequestProperty("X-RoadReport-Phase", "confirmation")
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            Log.d("PublicReportService", "${uri.path} returned $status")
            if (status !in 200..299) throw IOException("Server response $status")
            return connection.inputStream.use { it.readBytes() }
        } catch (error: IOException) {
            Log.w("PublicReportService", "${uri.path} failed: ${error.javaClass.simpleName}")
            throw error
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        fun validateAddress(raw: String): String? {
            val address = raw.trim().trimEnd('/')
            val uri = runCatching { URI(address) }.getOrNull() ?: return null
            val host = uri.host ?: return null
            if (uri.userInfo != null || !uri.rawPath.isNullOrEmpty() || uri.query != null || uri.fragment != null) return null
            if (uri.port != -1 && uri.port !in 1..65535) return null
            if (uri.scheme.equals("https", ignoreCase = true)) return address
            if (!uri.scheme.equals("http", ignoreCase = true)) return null
            if (host == "localhost" || host == "[::1]") return address
            val octets = host.split('.').map { it.toIntOrNull() ?: -1 }
            if (octets.size != 4 || octets.any { it !in 0..255 }) return null
            val (first, second) = octets
            val local = first == 10 || first == 127 || (first == 192 && second == 168) || (first == 172 && second in 16..31)
            return address.takeIf { local }
        }
    }
}

internal class ReportQueue(context: Context) {
    private val directory = File(context.filesDir, "reports").apply { mkdirs() }
    private val intake = AtomicFile(File(context.filesDir, "pothole-draft.json"))

    fun save(report: JSONObject, pending: Boolean) {
        val file = AtomicFile(File(directory, report.getString("id") + ".json"))
        val record = JSONObject().put("pending", pending).put("report", report)
        write(file, record)
    }

    fun saveIntake(draft: JSONObject) = write(intake, draft)

    fun readIntake(): JSONObject? = runCatching {
        JSONObject(intake.readFully().decodeToString())
    }.getOrNull()

    fun clearIntake() = intake.delete()

    private fun write(file: AtomicFile, record: JSONObject) {
        val stream = file.startWrite()
        try {
            stream.write(record.toString().toByteArray(StandardCharsets.UTF_8))
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }

    fun recent(): List<JSONObject> = directory.listFiles().orEmpty()
        .filter { it.extension == "json" }
        .sortedByDescending { it.lastModified() }
        .mapNotNull { file -> record(file.nameWithoutExtension)?.apply { getJSONObject("report").remove("photo") } }

    fun record(id: String): JSONObject? = runCatching {
        JSONObject(AtomicFile(File(directory, "$id.json")).readFully().decodeToString())
    }.getOrNull()
}
