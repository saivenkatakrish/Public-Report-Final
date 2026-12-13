package `in`.publicreport.app

import android.Manifest
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.content.pm.PackageManager
import android.location.Location
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.EditText
import android.widget.Toast
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlin.coroutines.resume
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private enum class Step { DESCRIPTION, CATEGORY, LANDMARK, ADDRESS_REVIEW, PHOTO, COMPLETE }

    private lateinit var languageTools: ReportLanguage
    private lateinit var handsFree: HandsFree
    private lateinit var recorder: ReportRecorder
    private val geminiLive = GeminiLiveVoice()
    private var geminiAuthJob: Job? = null
    private var stageReplyTimeout: Job? = null
    private var liveReply = ""
    private var liveInputStarted = false
    private val geminiEnabled get() = BuildConfig.GEMINI_LIVE_SERVER.isNotBlank()
    private lateinit var location: ReportLocation
    private lateinit var queue: ReportQueue
    private val service = ReportService()
    private var closeVoice: (() -> Unit)? = null
    private var replyVersion = 0
    private var step = Step.DESCRIPTION
    private var language: String? = null
    private var replyLanguage: String? = null
    private var preferredLanguage: String? = null
    private var category = ""
    private var description = ""
    private var landmark = ""
    private var gps: Location? = null
    private var gpsCapture: CompletableDeferred<Unit>? = null
    private var gpsAttempted = false
    private var receipt = ""
    private var pending = false
    private var busy = false
    private var instruction = ""
    private var camera: LifecycleCameraController? = null
    private var cameraUnavailable = false

    private lateinit var homeView: ReportHomeView
    private lateinit var reportingView: View
    private var showingHome = true
    private var handledForegroundEntry = false
    private lateinit var voiceView: ReportVoiceView
    private lateinit var editVoiceDescription: android.widget.Button
    private lateinit var repeatVoicePrompt: android.widget.Button
    private lateinit var locationView: ReportLocationView
    private lateinit var photoView: ReportPhotoView
    private lateinit var receiptView: ReportReceiptView
    private lateinit var historyView: ReportHistoryView
    private lateinit var historyScroll: ScrollView
    private val preview: PreviewView get() = photoView.preview
    private var historyShowing = false
    private var historyFromHome = true
    private var historyRequest = 0
    private var historyDetailId: String? = null
    private val liveStatuses = mutableMapOf<String, String>()
    private var voiceRequest = 0
    private var transcribing = false
    private var lastTranscript = ""
    private var lastDetectedLanguage: String? = null
    private var evidenceState = EvidenceState.READY
    private var evidencePhoto: Bitmap? = null
    private var commandRetries = 0
    private var receiptReport: JSONObject? = null
    private lateinit var startOver: android.widget.Button

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) ReportStatusJob.scheduleNow(this)
    }

    private fun enableResolvedAlerts() {
        ReportStatusJob.schedule(this)
        if (hasPermission(Manifest.permission.POST_NOTIFICATIONS) || android.os.Build.VERSION.SDK_INT < 33) {
            ReportStatusJob.scheduleNow(this)
            return
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            !hasPermission(Manifest.permission.POST_NOTIFICATIONS)
        ) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) startVoiceWithGreeting()
        else if (!showingHome && !historyShowing) {
            showInstruction(languageTools.deviceMessage(displayLanguage, "mic"))
        }
    }
    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (step == Step.PHOTO && !showingHome && !historyShowing) {
            if (allowed) openCamera() else cameraFailed()
        }
    }
    private val gallery = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && step == Step.PHOTO && !showingHome && !historyShowing) {
            preparePhoto()
            lifecycleScope.launch {
                val file = withContext(Dispatchers.IO) {
                    runCatching {
                        val photo = File.createTempFile("public-gallery-", ".jpg", cacheDir)
                        try {
                            contentResolver.openInputStream(uri)?.use { input ->
                                photo.outputStream().use { output ->
                                    val buffer = ByteArray(8192)
                                    var total = 0
                                    while (true) {
                                        val size = input.read(buffer)
                                        if (size < 0) break
                                        total += size
                                        require(total <= 20 * 1024 * 1024)
                                        output.write(buffer, 0, size)
                                    }
                                }
                            } ?: error("Photo is unavailable")
                            photo
                        } catch (error: Exception) {
                            photo.delete()
                            throw error
                        }
                    }.getOrNull()
                }
                if (file == null) rejectPhoto(EvidenceState.INVALID, languageTools.deviceMessage(displayLanguage, "image"))
                else checkPhoto(file)
            }
        } else if (step == Step.PHOTO && camera != null && !showingHome && !historyShowing) {
            promptPhoto()
        }
    }
    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (step == Step.PHOTO || step == Step.ADDRESS_REVIEW) {
            requestGps()
            if (step == Step.PHOTO && !showingHome && !historyShowing && camera == null && !cameraUnavailable) {
                requestCamera()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ReportStatusJob.schedule(this)
        volumeControlStream = AudioManager.STREAM_MUSIC
        languageTools = ReportLanguage(this)
        handsFree = HandsFree(this)
        recorder = ReportRecorder(cacheDir)
        recorder.onCancelled = {
            if (!isDestroyed && ::voiceView.isInitialized) render()
        }
        location = ReportLocation(this)
        queue = ReportQueue(this)
        restorePotholeDraft()
        service.address = BuildConfig.HOSTED_SERVER.ifBlank {
            getPreferences(MODE_PRIVATE).getString("server", BuildConfig.DEFAULT_SERVER).orEmpty()
        }
        reportingView = buildScreen()
        val preferences = getPreferences(MODE_PRIVATE)
        preferredLanguage = preferences.getString("home-language", null)
            ?.takeIf(languageTools::supports) ?: preferredLanguage

        homeView = ReportHomeView(
            context = this,
            languageTools = languageTools,
            onReport = { beginReporting() },
            onLanguage = { showHomeLanguagePicker() },
            onHistory = { showHistory() },
            onSettings = when {
                BuildConfig.HOSTED_SERVER.isBlank() -> {
                    {
                        showReportingScreen()
                        showSettings()
                    }
                }
                else -> null
            },
        )

        historyView = ReportHistoryView(
            context = this,
            language = languageTools,
            back = { leaveHistory() },
            refresh = { showHistory() },
            open = { openHistoryRecord(it) },
            copy = { copyReportId(it) },
            retryUpload = { retryUpload(it) },
        )
        historyScroll = scrollingPage(historyView).apply { visibility = View.GONE }
        val root = FrameLayout(this).apply {
            addView(reportingView, FrameLayout.LayoutParams(-1, -1))
            addView(photoView, FrameLayout.LayoutParams(-1, -1))
            addView(homeView, FrameLayout.LayoutParams(-1, -1))
            addView(historyScroll, FrameLayout.LayoutParams(-1, -1))
        }
        setContentView(root)

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (historyShowing) {
                        leaveHistory()
                    } else if (showingHome) {
                        isEnabled = false
                        try {
                            onBackPressedDispatcher.onBackPressed()
                        } finally {
                            isEnabled = true
                        }
                    } else {
                        leaveReportingScreen()
                    }
                }
            },
        )

        showHomeScreen()
        if (BuildConfig.HOSTED_SERVER.isNotBlank()) {
            lifecycleScope.launch(Dispatchers.IO) {
                // Start the hosted server while the user begins the report.
                runCatching { service.unavailableServices(readTimeoutMs = 75_000) }
            }
        }
    }

    override fun onStop() {
        stageReplyTimeout?.cancel()
        geminiAuthJob?.cancel()
        geminiLive.stop()
        if (transcribing) {
            voiceRequest++
            transcribing = false
            busy = false
        }
        if (recorder.isRecording) {
            recorder.cancel()
            instruction = ""
        }
        closeVoice?.invoke()
        replyVersion++
        super.onStop()
    }

    override fun onStart() {
        super.onStart()
        if (::voiceView.isInitialized) render()
    }

    override fun onResume() {
        super.onResume()
        homeView.post {
            if (handledForegroundEntry || !showingHome || historyShowing || busy ||
                !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || service.address.isBlank()
            ) return@post
            handledForegroundEntry = true
            if (hasPermission(Manifest.permission.RECORD_AUDIO)) beginReporting()
        }
    }

    override fun onDestroy() {
        geminiLive.stop()
        location.close()
        closeCamera()
        if (::locationView.isInitialized) locationView.clearMap()
        super.onDestroy()
    }

    private val displayLanguage: String
        get() = language ?: replyLanguage ?: preferredLanguage ?: Locale.getDefault().language.takeIf(languageTools::supports) ?: "en"
    
    private fun showHomeScreen() {
        showingHome = true
        historyShowing = false
        historyScroll.visibility = View.GONE
        locationView.clearMap()
        reportingView.visibility = View.GONE
        homeView.visibility = View.VISIBLE
        render()
    }

    private fun showReportingScreen() {
        showingHome = false
        historyShowing = false
        historyScroll.visibility = View.GONE
        homeView.visibility = View.GONE
        reportingView.visibility = View.VISIBLE
        render()
    }

    private fun beginReporting() {
        if (busy || recorder.isRecording) return
        showReportingScreen()
        if (step == Step.COMPLETE) resetReport()
        if (step == Step.DESCRIPTION || step == Step.CATEGORY) {
            if (service.address.isBlank()) showSettings()
            else if (hasPermission(Manifest.permission.RECORD_AUDIO)) startVoiceWithGreeting()
            else micPermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        if (geminiEnabled && isVoiceStep()) {
            tapMic()
            return
        }
        when (step) {
            Step.DESCRIPTION, Step.CATEGORY -> Unit
            Step.LANDMARK -> deliver("location", autoRecord = true)
            Step.ADDRESS_REVIEW -> say(languageTools.address(displayLanguage, "prompt"), autoRecord = true)
            Step.PHOTO -> if (camera == null) requestCamera() else promptPhoto()
            Step.COMPLETE -> Unit
        }
    }

    private fun startVoiceWithGreeting() {
        // The live assistant owns the greeting and every normal spoken reply.
        if (geminiEnabled) startRecording()
        else if (step == Step.DESCRIPTION) say(languageTools.pothole(displayLanguage, "welcome"), autoRecord = true)
        else startRecording()
    }

    private fun showHomeLanguagePicker() {
        val current = preferredLanguage ?: displayLanguage
        val auto = when (current) {
            "te" -> "మాట్లాడే భాషను గుర్తించండి"
            "hi" -> "बोली जाने वाली भाषा पहचानें"
            "kn" -> "ಮಾತಿನ ಭಾಷೆಯನ್ನು ಗುರುತಿಸಿ"
            "ta" -> "பேசும் மொழியைக் கண்டறி"
            "mr" -> "बोलण्याची भाषा ओळखा"
            "bn" -> "কথার ভাষা শনাক্ত করুন"
            else -> "Detect spoken language"
        }
        val names = arrayOf(auto, "English", "తెలుగు", "हिन्दी", "ಕನ್ನಡ", "தமிழ்", "मराठी", "বাংলা")
        val codes = listOf(null, "en", "te", "hi", "kn", "ta", "mr", "bn")
        val preferences = getPreferences(MODE_PRIVATE)
        val selectedLanguage = preferences.getString("home-language", null)

        AlertDialog.Builder(this)
            .setSingleChoiceItems(names, codes.indexOf(selectedLanguage)) { dialog, index ->
                val selected = codes[index]
                preferredLanguage = selected
                if (step == Step.DESCRIPTION && language == null) replyLanguage = null
                preferences.edit().putString("home-language", selected).apply()
                dialog.dismiss()
                render()
            }
            .setNegativeButton(languageTools.ui(current, "close"), null)
            .show()
    }

    private fun isVoiceStep() = step != Step.PHOTO && step != Step.COMPLETE

    private fun leaveReportingScreen() {
        stageReplyTimeout?.cancel()
        geminiAuthJob?.cancel()
        geminiLive.stop()
        if (transcribing) {
            voiceRequest++
            transcribing = false
            busy = false
        }
        if (!busy) {
            recorder.cancel()
            cancelReply()
            if (isVoiceStep()) instruction = ""
        }
        closeCamera()
        showHomeScreen()
    }

    private fun scrollingPage(content: View) = ScrollView(this).apply {
        setBackgroundColor(CivicStyle.paper)
        isFillViewport = true
        ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
            val safeArea = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom)
            insets
        }
        addView(content, FrameLayout.LayoutParams(-1, -2))
    }

    private fun buildScreen(): View {
        val page = CivicPage(this)
        locationView = ReportLocationView(
            context = this,
            language = languageTools,
            back = { leaveReportingScreen() },
            edit = { showTypedAnswer(Step.LANDMARK) },
            retryGps = { requestGpsPermission() },
            confirm = { openPhotoStep() },
        )
        page.addRow(locationView, 0)
        voiceView = ReportVoiceView(
            context = this,
            languageTools = languageTools,
            audioLevel = { if (geminiLive.active) geminiLive.audioLevel else recorder.audioLevel },
            onMic = { tapMic() },
            onCancel = { leaveReportingScreen() },
            onType = { showTypedAnswer() },
        )
        page.addRow(voiceView, 0)
        editVoiceDescription = page.button("") { showTypedAnswer(Step.DESCRIPTION) }
        repeatVoicePrompt = page.button("") {
            when (step) {
                Step.CATEGORY -> say(languageTools.pothole(displayLanguage, "scope"))
                Step.LANDMARK -> deliver("location", autoRecord = true)
                Step.ADDRESS_REVIEW -> {
                    recorder.cancel()
                    say(
                        languageTools.prompt(displayLanguage, "locationLabel") + ". " + landmark.take(150),
                        autoRecord = true,
                    )
                }
                else -> Unit
            }
        }
        page.addRow(editVoiceDescription, 8)
        page.addRow(repeatVoicePrompt, 6)
        photoView = ReportPhotoView(
            context = this,
            language = languageTools,
            back = { leaveReportingScreen() },
            capture = { if (camera == null) requestCamera() else takePhoto() },
            pick = {
                recorder.cancel()
                cancelReply()
                gallery.launch("image/*")
            },
            editLocation = { showTypedAnswer(Step.LANDMARK) },
            editDescription = { showTypedAnswer(Step.DESCRIPTION) },
            retryGps = { requestGpsPermission() },
            repeat = { if (camera != null) promptPhoto() else deliver("photo") },
        )
        receiptView = ReportReceiptView(
            context = this,
            language = languageTools,
            home = { leaveReportingScreen() },
            copy = { copyReportId(receipt) },
            history = { showHistory() },
            detail = { if (receipt.isNotBlank()) openHistoryRecord(receipt) },
            retry = { if (receipt.isNotBlank()) retryUpload(receipt) },
        )
        page.addRow(receiptView, 0)
        startOver = page.button("") { resetReport() }
        page.addRow(startOver, 8)
        return scrollingPage(page)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private fun render() {
        val locale = displayLanguage
        val recording = recorder.isRecording || geminiLive.listening
        if (showingHome) {
            homeView.bind(
                locale = preferredLanguage ?: locale,
                enabled = !busy && !recording,
            )
        }
        val voiceStep = isVoiceStep()
        val reviewing = step == Step.ADDRESS_REVIEW
        val visible = !showingHome && !historyShowing
        locationView.visibility = if (reviewing) View.VISIBLE else View.GONE
        if (reviewing && visible) {
            val fix = gps?.let { location ->
                val accuracy = if (location.hasAccuracy()) location.accuracy.toDouble() else null
                ReportPoint(location.latitude, location.longitude, accuracy)
            }
            locationView.bind(locale, landmark, fix, gpsCapture != null, busy)
        }
        editVoiceDescription.text = languageTools.ui(locale, "editDescription")
        editVoiceDescription.visibility = if (voiceStep && description.isNotBlank()) View.VISIBLE else View.GONE
        editVoiceDescription.isEnabled = !busy
        repeatVoicePrompt.text = languageTools.prompt(locale, "repeat")
        val showLegacyRepeat = !geminiLive.active && (step == Step.CATEGORY || step == Step.LANDMARK || reviewing)
        repeatVoicePrompt.visibility = if (showLegacyRepeat) View.VISIBLE else View.GONE
        repeatVoicePrompt.isEnabled = !busy && (!recording || reviewing)
        voiceView.visibility = if (voiceStep) View.VISIBLE else View.GONE
        if (voiceStep && visible) {
            val title = if (step == Step.LANDMARK || reviewing) languageTools.ui(locale, "landmark")
                else if (locale == "en") "Describe the pothole" else languageTools.ui(locale, "title")
            val defaultPrompt = when (step) {
                Step.CATEGORY -> languageTools.pothole(locale, "scope")
                Step.LANDMARK -> languageTools.prompt(locale, "location")
                Step.ADDRESS_REVIEW -> languageTools.address(locale, "prompt")
                else -> languageTools.pothole(locale, "welcome")
            }
            val spokenLanguage = lastDetectedLanguage?.let { code ->
                val detected = Locale.forLanguageTag(code)
                detected.getDisplayLanguage(detected)
            }
            voiceView.bind(
                locale = locale,
                titleText = title,
                prompt = when {
                    geminiAuthJob != null || (geminiLive.active && !geminiLive.ready) -> "Connecting to Gemini Live…"
                    geminiLive.active -> liveReply.ifBlank { defaultPrompt }
                    recording || transcribing -> defaultPrompt
                    else -> instruction.ifBlank { defaultPrompt }
                },
                recording = recording,
                processing = transcribing || geminiAuthJob != null || (geminiLive.active && !geminiLive.ready),
                inputEnabled = !busy && geminiAuthJob == null,
                transcript = lastTranscript,
                languageName = spokenLanguage,
                canType = !reviewing,
                compact = reviewing,
                liveSession = geminiLive.active,
                speaking = geminiLive.active && geminiLive.ready && !geminiLive.listening,
            )
        } else {
            voiceView.stopRecordingDisplay()
        }
        photoView.visibility = if (visible && step == Step.PHOTO) View.VISIBLE else View.GONE
        if (visible && step == Step.PHOTO) {
            photoView.bind(
                locale, evidenceState, instruction, evidencePhoto, camera != null, busy,
                (gps?.accuracy ?: Float.MAX_VALUE) > 50 && gpsCapture == null,
            )
        }
        receiptView.visibility = if (step == Step.COMPLETE) View.VISIBLE else View.GONE
        if (step == Step.COMPLETE) receiptReport?.let {
            receiptView.bind(locale, it, pending, busy, pendingText(locale), instruction)
        }
        startOver.text = languageTools.prompt(locale, "newReport")
        startOver.visibility = if (reviewing || step == Step.COMPLETE) View.VISIBLE else View.GONE
        startOver.isEnabled = !busy
    }

    private fun showInstruction(value: String) {
        instruction = value
        render()
    }

    private fun tapMic() {
        android.util.Log.i("PublicReportMic", "Mic tapped. recording=${recorder.isRecording}")
        when {
            geminiLive.active -> {
                geminiLive.stop()
                showInstruction("")
            }
            recorder.isRecording -> recorder.stop()
            busy -> Unit
            service.address.isBlank() -> showSettings()
            hasPermission(Manifest.permission.RECORD_AUDIO) -> startRecording()
            else -> micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun hasPermission(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun startRecording() {
        if (showingHome || historyShowing || busy || recorder.isRecording || geminiLive.active ||
            geminiAuthJob != null || !isVoiceStep() ||
            !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        ) return
        try {
            cancelReply()
            if (geminiEnabled) {
                startGeminiVoice()
                return
            }
            recorder.start(automatic = true, confirmation = step == Step.ADDRESS_REVIEW) { file ->
                if (showingHome) {
                    file?.delete()
                } else if (file == null) {
                    showInstruction(languageTools.deviceMessage(displayLanguage, "mic"))
                } else {
                    recognize(file)
                }
            }
            showInstruction(languageTools.prompt(displayLanguage, "listening"))
        } catch (error: Exception) {
            android.util.Log.w("PublicReportMic", "Could not start recording: ${error.javaClass.simpleName}")
            showInstruction(languageTools.deviceMessage(displayLanguage, "mic"))
        }
    }

    private fun startGeminiVoice() {
        val authJob = lifecycleScope.launch(start = CoroutineStart.LAZY) {
            try {
                val idToken = FirebaseVoiceAuth.idToken()
                if (!showingHome && !historyShowing && isVoiceStep() &&
                    lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                ) {
                    connectGeminiVoice(idToken)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("PublicReportVoice", "Firebase sign-in failed: ${error.javaClass.simpleName}")
                instruction = "Voice sign-in failed. Check your connection and tap the microphone to retry."
            } finally {
                geminiAuthJob = null
                render()
            }
        }
        geminiAuthJob = authJob
        render()
        authJob.start()
    }

    private fun connectGeminiVoice(idToken: String) {
        val preferences = getPreferences(MODE_PRIVATE)
        liveReply = ""
        liveInputStarted = false
        lastTranscript = ""
        instruction = ""
        val draft = JSONObject()
            .put("description", description)
            .put("landmark", landmark)
            .put("preferred", preferences.getString("home-language", null))
            .put("fullReport", true)
        var pendingIssue: JSONObject? = null
        geminiLive.start(BuildConfig.GEMINI_LIVE_SERVER, idToken, draft, object : GeminiLiveVoice.Listener {
            override fun onAudioState() {
                if (geminiLive.listening) {
                    stageReplyTimeout?.cancel()
                    liveInputStarted = false
                    if (step == Step.PHOTO || step == Step.COMPLETE) {
                        instruction = languageTools.prompt(displayLanguage, "listening") + " " +
                            handsFree.text(displayLanguage, if (step == Step.PHOTO) "capturePrompt" else "nextPrompt")
                    }
                }
                render()
            }

            override fun onTranscript(text: String, resident: Boolean) {
                if (text.isEmpty()) return
                if (resident) {
                    if (!liveInputStarted) {
                        liveInputStarted = true
                        lastTranscript = ""
                        liveReply = ""
                    }
                    lastTranscript = (lastTranscript + text).takeLast(1200)
                } else {
                    liveReply = (liveReply + text).takeLast(550)
                    if (step == Step.PHOTO || step == Step.COMPLETE) instruction = liveReply
                }
                render()
            }

            override fun onDraft(draft: JSONObject) {
                if (!isVoiceStep()) return
                if (description.isBlank()) pendingIssue = draft
                else updateGeminiDraft(draft)
            }

            override fun onTurnComplete() {
                val candidate = pendingIssue ?: return
                pendingIssue = null
                if (languageTools.isPotholeReport(lastTranscript) &&
                    languageTools.isPotholeReport(candidate.optString("description"))
                ) {
                    updateGeminiDraft(candidate)
                } else {
                    rejectVoiceIssue(candidate.optString("language"))
                }
            }

            override fun onConfirmed(continuous: Boolean) {
                if (description.isBlank() && isVoiceStep()) rejectVoiceIssue()
                else openPhotoStep(continueVoice = continuous)
            }

            override fun onCapturePhoto() {
                if (camera != null && step == Step.PHOTO) takePhoto()
            }

            override fun onReportChoice(another: Boolean) {
                if (step == Step.COMPLETE && !pending && !busy) finishReportChoice(another)
            }

            override fun onError(message: String) {
                stageReplyTimeout?.cancel()
                if (showingHome || historyShowing || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
                when {
                    step == Step.PHOTO && !busy && camera != null -> promptPhoto()
                    step == Step.COMPLETE && !busy && !pending -> askForNextReport()
                    else -> showInstruction(message)
                }
            }
        })
        render()
    }

    private fun rejectVoiceIssue(detected: String = "") {
        geminiLive.stop()
        liveReply = ""
        lastTranscript = ""
        val locale = detected.takeIf(languageTools::supports) ?: displayLanguage
        say(languageTools.pothole(locale, "scope"), autoRecord = true, locale = locale)
    }

    private fun updateGeminiDraft(draft: JSONObject) {
        val issue = draft.optString("description").trim()
        if (!languageTools.isPotholeReport(issue) || !isVoiceStep()) return
        val oldLandmark = landmark
        description = issue
        category = "pothole"
        landmark = draft.optString("landmark").trim()
        val locale = draft.optString("language")
        if (languageTools.supports(locale)) {
            language = locale
            preferredLanguage = locale
            lastDetectedLanguage = locale
        }
        if (oldLandmark != landmark) locationView.clearMap()
        step = if (landmark.isBlank()) Step.LANDMARK else Step.ADDRESS_REVIEW
        savePotholeDraft()
        if (step == Step.ADDRESS_REVIEW && !gpsAttempted && hasLocationPermission()) requestGps()
        render()
    }

    private fun recognize(file: File) {
        val request = ++voiceRequest
        val recordedStep = step
        val isCommand = recordedStep == Step.PHOTO || recordedStep == Step.COMPLETE
        val existingLanguage = language
        val selectedLanguage = getPreferences(MODE_PRIVATE).getString("home-language", null)
            ?.takeIf(languageTools::supports)
        val requestedLanguage = if (isCommand) displayLanguage else existingLanguage ?: selectedLanguage
        busy = true
        transcribing = true
        showInstruction(languageTools.prompt(displayLanguage, "processing"))
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val confirmation = isCommand || recordedStep == Step.ADDRESS_REVIEW
                    val first = transcribeWithTiming(file, requestedLanguage, confirmation)
                    if (!isCommand && existingLanguage == null && selectedLanguage != null &&
                        first?.optString("reason") == "unclear_speech"
                    ) {
                        // Try detection on the same audio when the selected language could not decode it.
                        transcribeWithTiming(file, null, confirmation) ?: first
                    } else {
                        first
                    }
                } finally {
                    file.delete()
                }
            }
            if (request != voiceRequest) return@launch
            busy = false
            transcribing = false
            if (step != recordedStep || showingHome || historyShowing) {
                render()
                return@launch
            }
            if (result == null) {
                showInstruction(languageTools.ui(displayLanguage, "voiceError"))
                return@launch
            }
            if (isCommand) {
                acceptCommand(result.optString("text"))
                return@launch
            }
            if (result.optString("reason") == "quiet") {
                showInstruction(languageTools.deviceMessage(displayLanguage, "mic"))
                return@launch
            }
            val heard = result.optString("text").trim()
            val detected = result.optString("language")
            if (heard.isBlank() || !languageTools.supports(detected)) {
                reportUnclear(detected)
                return@launch
            }
            if (recordedStep != Step.ADDRESS_REVIEW) {
                lastTranscript = heard
                lastDetectedLanguage = detected
            }
            acceptAnswer(heard, detected, spoken = true)
        }
    }

    private fun transcribeWithTiming(file: File, locale: String?, confirmation: Boolean): JSONObject? {
        val started = SystemClock.elapsedRealtime()
        val result = runCatching { service.transcribe(file, locale, confirmation) }.getOrNull()
        val elapsed = SystemClock.elapsedRealtime() - started
        val mode = if (locale == null) "auto" else "selected"
        android.util.Log.i("PublicReportVoiceTiming", "transcriptionMs=$elapsed languageMode=$mode")
        return result
    }

    private fun acceptAnswer(heard: String, detected: String, spoken: Boolean) {
        val locale = language ?: detected
        when (step) {
            Step.DESCRIPTION, Step.CATEGORY -> {
                if (!languageTools.isPotholeReport(heard)) {
                    say(languageTools.pothole(locale, "scope"), autoRecord = spoken, locale = locale)
                    return
                }
                language = locale
                preferredLanguage = locale
                category = "pothole"
                description = heard
                if (landmark.isNotBlank()) {
                    reviewAddress(spoken)
                    return
                }
                step = Step.LANDMARK
                deliver("location", autoRecord = spoken)
            }
            Step.LANDMARK -> {
                val echo = spoken && listOf(instruction, description, languageTools.prompt(locale, "location"))
                    .any { languageTools.matchesSpeech(heard, it) }
                if (languageTools.isVague(heard) || languageTools.confirmsAddress(heard, locale) || echo) deliver("precise", autoRecord = spoken)
                else {
                    landmark = heard
                    reviewAddress(spoken)
                }
            }
            Step.ADDRESS_REVIEW -> {
                if (languageTools.confirmsAddress(heard, locale)) openPhotoStep()
                else say(languageTools.address(locale, "prompt"))
            }
            Step.PHOTO, Step.COMPLETE -> Unit
        }
    }

    private fun reviewAddress(spoken: Boolean) {
        step = Step.ADDRESS_REVIEW
        savePotholeDraft()
        if (!gpsAttempted && hasLocationPermission()) requestGps()
        val locale = displayLanguage
        say(languageTools.address(locale, "prompt"), autoRecord = spoken)
    }

    private fun openPhotoStep(continueVoice: Boolean = false) {
        if (step != Step.ADDRESS_REVIEW || landmark.isBlank() || busy || !languageTools.isPotholeReport(description)) return
        if (!continueVoice) geminiLive.stop()
        recorder.cancel()
        cancelReply()
        locationView.clearMap()
        step = Step.PHOTO
        clearPhoto()
        instruction = ""
        render()
        requestLocationAndCamera()
    }

    private fun showTypedAnswer(field: Step = step) {
        geminiLive.stop()
        val locale = displayLanguage
        if (recorder.isRecording) instruction = ""
        recorder.cancel()
        cancelReply()
        val previous = if (field == Step.LANDMARK) landmark else description
        val input = EditText(this).apply {
            hint = languageTools.ui(locale, "input")
            filters = arrayOf(android.text.InputFilter.LengthFilter(400))
            setText(previous)
            setSelection(text.length)
        }
        AlertDialog.Builder(this).setTitle(languageTools.ui(locale, "type")).setView(input)
            .setNegativeButton(languageTools.ui(locale, "close"), null)
            .setPositiveButton(languageTools.ui(locale, "next")) { _, _ ->
                val value = input.text.toString().trim()
                if (value.isNotBlank()) {
                    if (step == Step.PHOTO) {
                        closeCamera()
                        clearPhoto()
                    }
                    step = field
                    acceptAnswer(value, languageTools.typedLanguage(value), spoken = false)
                }
            }.show()
    }

    private fun cancelReply() {
        replyVersion++
        closeVoice?.invoke()
    }

    private fun reportUnclear(candidate: String? = null) {
        val locale = language ?: candidate?.takeIf(languageTools::supports) ?: displayLanguage
        say(languageTools.prompt(locale, "retry"), locale = locale)
    }

    private fun deliver(key: String, autoRecord: Boolean = false) {
        say(languageTools.prompt(displayLanguage, key), autoRecord)
    }

    private fun say(
        message: String,
        autoRecord: Boolean = false,
        locale: String = displayLanguage,
        afterSpeech: (() -> Unit)? = null,
    ) {
        cancelReply()
        val version = replyVersion
        busy = false
        replyLanguage = locale
        showInstruction(message)
        lifecycleScope.launch {
            val audio = withContext(Dispatchers.IO) {
                val started = SystemClock.elapsedRealtime()
                val response = runCatching { service.speak(locale, message) }.getOrNull()
                val elapsed = SystemClock.elapsedRealtime() - started
                android.util.Log.i("PublicReportVoiceTiming", "spokenReplyMs=$elapsed")
                response
            }
            if (version != replyVersion) return@launch
            val active = !showingHome && !historyShowing &&
                lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            if (active && audio != null) playVoice(audio, version)
            if (active && (autoRecord || afterSpeech != null) && hasPermission(Manifest.permission.RECORD_AUDIO)) {
                delay(300)
                if (version == replyVersion && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    if (afterSpeech != null) afterSpeech() else startRecording()
                }
            }
        }
    }

    private suspend fun playVoice(audio: ByteArray, version: Int): Boolean {
        val file = withContext(Dispatchers.IO) {
            runCatching { File.createTempFile("public-reply-", ".wav", cacheDir).apply { writeBytes(audio) } }.getOrNull()
        } ?: return false
        if (version != replyVersion) {
            file.delete()
            return false
        }
        return suspendCancellableCoroutine { continuation ->
            val player = MediaPlayer()
            var released = false
            fun end(heard: Boolean) {
                if (released) return
                released = true
                closeVoice = null
                player.release()
                file.delete()
                if (continuation.isActive) continuation.resume(heard)
            }
            closeVoice = { end(false) }
            continuation.invokeOnCancellation { runOnUiThread { end(false) } }
            runCatching {
                player.setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build())
                player.setDataSource(file.path)
                player.setOnPreparedListener { prepared ->
                    runCatching { prepared.start() }.onFailure { end(false) }
                }
                player.setOnCompletionListener { end(true) }
                player.setOnErrorListener { _, _, _ ->
                    end(false)
                    true
                }
                player.prepareAsync()
            }.onFailure { end(false) }
        }
    }

    private fun requestLocationAndCamera() {
        if (hasLocationPermission()) {
            requestGps()
            requestCamera()
        } else {
            requestGpsPermission()
        }
    }

    private fun hasLocationPermission() = hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION) || hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun requestGpsPermission() {
        if (hasLocationPermission()) requestGps()
        else locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    private fun requestGps() {
        if ((gps?.accuracy ?: Float.MAX_VALUE) <= 50 || gpsCapture != null) return
        gpsAttempted = true
        if (!hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION) && !hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            render()
            return
        }
        val capture = CompletableDeferred<Unit>()
        gpsCapture = capture
        render()
        location.request(onFix = { fix ->
            if (fix.accuracy < (gps?.accuracy ?: Float.MAX_VALUE)) gps = fix
            savePotholeDraft()
            render()
        }, onComplete = {
            gpsCapture = null
            capture.complete(Unit)
            render()
        })
    }

    private fun requestCamera() {
        if (hasPermission(Manifest.permission.CAMERA)) openCamera()
        else cameraPermission.launch(Manifest.permission.CAMERA)
    }

    private fun openCamera() {
        if (camera != null || step != Step.PHOTO) return
        try {
            val controller = LifecycleCameraController(this).apply {
                cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
                setEnabledUseCases(CameraController.IMAGE_CAPTURE)
                bindToLifecycle(this@MainActivity)
            }
            camera = controller
            preview.controller = controller
            cameraUnavailable = false
            promptPhoto()
        } catch (_: Exception) {
            closeCamera()
            cameraFailed()
        }
    }

    private fun cameraFailed() {
        cameraUnavailable = true
        speakForReport("camera_unavailable", languageTools.deviceMessage(displayLanguage, "camera"))
    }

    private fun closeCamera() {
        camera?.unbind()
        if (::photoView.isInitialized) preview.controller = null
        camera = null
    }

    private fun takePhoto() {
        if (busy || step != Step.PHOTO || showingHome || historyShowing) return
        val controller = camera ?: return
        val photo = runCatching { File.createTempFile("public-photo-", ".jpg", cacheDir) }.getOrNull() ?: return
        preparePhoto()
        val callback = object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(result: ImageCapture.OutputFileResults) = checkPhoto(photo)
            override fun onError(error: ImageCaptureException) = discardPhoto(photo)
        }
        runCatching {
            controller.takePicture(ImageCapture.OutputFileOptions.Builder(photo).build(), ContextCompat.getMainExecutor(this), callback)
        }.onFailure { discardPhoto(photo) }
    }

    private fun clearPhoto() {
        evidenceState = EvidenceState.READY
        evidencePhoto = null
    }

    private fun preparePhoto() {
        recorder.cancel()
        cancelReply()
        stageReplyTimeout?.cancel()
        geminiLive.sendReportEvent("photo_checking", waitForReply = false)
        clearPhoto()
        evidenceState = EvidenceState.PREPARING
        busy = true
        showInstruction("")
    }

    private fun promptPhoto(prefix: String = "", event: String = "camera_ready") {
        commandRetries = 0
        val hint = handsFree.text(displayLanguage, "capturePrompt")
        speakForReport(event, listOf(prefix, hint).filter(String::isNotBlank).joinToString(" "), listen = true)
    }

    private fun speakForReport(event: String, message: String, listen: Boolean = false) {
        stageReplyTimeout?.cancel()
        cancelReply()
        liveReply = ""
        liveInputStarted = false
        busy = false
        if (!geminiLive.sendReportEvent(event, waitForReply = listen)) {
            geminiLive.stop()
            if (listen) say(message, afterSpeech = ::listenForCommand) else say(message)
            return
        }
        showInstruction(message)
        if (listen) stageReplyTimeout = lifecycleScope.launch {
            delay(8_000)
            if (!geminiLive.listening && !showingHome && !historyShowing && !busy &&
                lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            ) {
                geminiLive.stop()
                say(message, afterSpeech = ::listenForCommand)
            }
        }
    }

    private fun askForNextReport() {
        commandRetries = 0
        val locale = displayLanguage
        speakForReport("report_saved",
            languageTools.prompt(locale, "saved") + " " + handsFree.text(locale, "nextPrompt"), listen = true)
    }

    private fun finishReportChoice(another: Boolean) {
        resetReport()
        if (another) beginReporting() else showHomeScreen()
    }

    private fun listenForCommand() {
        if (showingHome || historyShowing || busy || recorder.isRecording ||
            !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
            !hasPermission(Manifest.permission.RECORD_AUDIO)
        ) return
        val canListen = when (step) {
            Step.PHOTO -> camera != null
            Step.COMPLETE -> !pending
            else -> false
        }
        if (!canListen) return
        try {
            recorder.start(automatic = true, confirmation = true) { file ->
                if (file == null) showInstruction(languageTools.deviceMessage(displayLanguage, "mic"))
                else if (showingHome || historyShowing || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) file.delete()
                else recognize(file)
            }
            val hint = handsFree.text(displayLanguage, if (step == Step.PHOTO) "capturePrompt" else "nextPrompt")
            showInstruction(languageTools.prompt(displayLanguage, "listening") + " " + hint)
        } catch (error: Exception) {
            android.util.Log.w("PublicReportMic", "Could not start voice command: ${error.javaClass.simpleName}")
            showInstruction(languageTools.deviceMessage(displayLanguage, "mic"))
        }
    }

    private fun acceptCommand(heard: String) {
        val locale = displayLanguage
        when (step) {
            Step.PHOTO -> if (handsFree.matches(heard, locale, "capture")) {
                takePhoto()
                return
            }
            Step.COMPLETE -> if (!pending) {
                val declined = handsFree.matches(heard, locale, "no")
                if (declined || languageTools.confirmsAddress(heard, locale)) {
                    finishReportChoice(!declined)
                    return
                }
            }
            else -> return
        }
        val hint = handsFree.text(locale, if (step == Step.PHOTO) "capturePrompt" else "nextPrompt")
        if (commandRetries++ == 0) say(languageTools.prompt(locale, "retry") + " " + hint, afterSpeech = ::listenForCommand)
        else showInstruction(hint)
    }

    private fun discardPhoto(photo: File) {
        photo.delete()
        rejectPhoto(EvidenceState.INVALID, languageTools.prompt(displayLanguage, "retake"))
    }

    private fun rejectPhoto(state: EvidenceState, message: String) {
        evidenceState = state
        evidencePhoto = null
        val event = when (state) {
            EvidenceState.MISMATCH -> "photo_mismatch"
            EvidenceState.UNCERTAIN -> "photo_uncertain"
            EvidenceState.UNAVAILABLE -> "photo_unavailable"
            else -> "photo_invalid"
        }
        if (camera != null && state != EvidenceState.UNAVAILABLE) promptPhoto(message, event)
        else speakForReport(event, message)
    }

    private fun checkPhoto(file: File) {
        lifecycleScope.launch {
            val (image, thumbnail) = withContext(Dispatchers.IO) {
                try {
                    val encoded = runCatching { ReportPhoto.checkedJpeg(file) }.getOrNull()
                    val checked = encoded?.let(::decodePhoto)
                    val fallback = if (checked == null) {
                        runCatching {
                            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeFile(file.path, size)
                            var sample = 1
                            while (maxOf(size.outWidth, size.outHeight) / sample > 1500) sample *= 2
                            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
                        }.getOrNull()
                    } else null
                    encoded to (checked ?: fallback)
                } finally {
                    file.delete()
                }
            }
            evidencePhoto = thumbnail
            if (image == null) {
                rejectPhoto(EvidenceState.INVALID, languageTools.prompt(displayLanguage, "retake"))
                return@launch
            }
            evidenceState = EvidenceState.CHECKING
            showInstruction("")
            val verdict = withContext(Dispatchers.IO) {
                runCatching { service.checkPhoto(image) }.getOrDefault("unavailable")
            }
            val locale = displayLanguage
            when (verdict) {
                "match" -> {
                    evidenceState = EvidenceState.MATCH
                    submitVerifiedPhoto(image)
                }
                "mismatch" -> rejectPhoto(EvidenceState.MISMATCH, languageTools.pothole(locale, "mismatch"))
                "uncertain" -> rejectPhoto(EvidenceState.UNCERTAIN, languageTools.pothole(locale, "uncertain"))
                else -> rejectPhoto(EvidenceState.UNAVAILABLE, languageTools.pothole(locale, "unavailable"))
            }
        }
    }

    private fun submitVerifiedPhoto(image: String) {
        busy = true
        render()
        lifecycleScope.launch {
            gpsCapture?.await()
            val time = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val report = JSONObject().put("id", UUID.randomUUID().toString())
                .put("category", category).put("language", displayLanguage)
                .put("description", description.take(1200)).put("landmark", landmark.take(1200))
                .put("gps", gpsRecord()).put("reportedAt", time.format(Date())).put("photo", image)
            val saved = withContext(Dispatchers.IO) { runCatching { queue.save(report, pending = true) }.isSuccess }
            if (!saved) {
                rejectPhoto(EvidenceState.UNAVAILABLE, languageTools.deviceMessage(displayLanguage, "save"))
                return@launch
            }
            closeCamera()
            location.close()
            clearPhoto()
            queue.clearIntake()
            showReceipt(report)
        }
    }

    private fun decodePhoto(encoded: String): Bitmap? = runCatching {
        val bytes = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()

    private fun gpsRecord(): Any = gps?.let {
        JSONObject().put("latitude", it.latitude).put("longitude", it.longitude)
            .put("accuracyMeters", it.accuracy.toDouble())
    } ?: JSONObject.NULL

    private fun savePotholeDraft() {
        val intake = JSONObject().put("language", displayLanguage)
            .put("description", description).put("landmark", landmark).put("gps", gpsRecord())
        runCatching { queue.saveIntake(intake) }
    }

    private fun restorePotholeDraft() {
        val intake = queue.readIntake() ?: return
        val locale = intake.optString("language")
        val details = intake.optString("description")
        val place = intake.optString("landmark")
        if (!languageTools.supports(locale) || !languageTools.isPotholeReport(details)) return
        language = locale
        description = details
        landmark = place
        category = "pothole"
        step = if (place.isBlank()) Step.LANDMARK else Step.ADDRESS_REVIEW
        instruction = if (place.isBlank()) languageTools.prompt(locale, "location")
        else languageTools.address(locale, "prompt")
        gps = intake.optJSONObject("gps")?.let { coordinates ->
            Location("draft").apply {
                latitude = coordinates.getDouble("latitude")
                longitude = coordinates.getDouble("longitude")
                accuracy = coordinates.getDouble("accuracyMeters").toFloat()
            }
        }
    }

    private fun showReceipt(report: JSONObject) {
        receipt = report.getString("id")
        receiptReport = report
        step = Step.COMPLETE
        pending = true
        busy = true
        render()
        lifecycleScope.launch {
            pending = !withContext(Dispatchers.IO) {
                runCatching {
                    service.submit(report) && queue.save(report, pending = false).let { true }
                }.getOrDefault(false)
            }
            if (pending) {
                speakForReport("report_pending", pendingText(displayLanguage))
            } else {
                askForNextReport()
            }
        }
    }

    private fun retryUpload(id: String) {
        busy = true
        showReportingScreen()
        lifecycleScope.launch {
            val record = withContext(Dispatchers.IO) { queue.record(id) }
            if (record == null) {
                busy = false
                render()
                return@launch
            }
            val report = record.getJSONObject("report")
            location.close()
            closeCamera()
            language = report.getString("language")
            showReceipt(report)
        }
    }

    private fun resetReport() {
        stageReplyTimeout?.cancel()
        geminiLive.stop()
        recorder.cancel()
        cancelReply()
        lastTranscript = ""
        lastDetectedLanguage = null
        receiptReport = null
        clearPhoto()
        locationView.clearMap()
        closeCamera()
        location.close()
        gpsCapture?.cancel()
        gpsCapture = null
        gpsAttempted = false
        queue.clearIntake()
        language = null
        replyLanguage = null
        category = ""
        description = ""
        landmark = ""
        receipt = ""
        gps = null
        pending = false
        cameraUnavailable = false
        step = Step.DESCRIPTION
        showInstruction("")
    }

    private fun enterHistory() {
        if (historyShowing) return
        recorder.cancel()
        stageReplyTimeout?.cancel()
        geminiLive.stop()
        cancelReply()
        if (!historyShowing) historyFromHome = showingHome
        historyShowing = true
        homeView.visibility = View.GONE
        reportingView.visibility = View.GONE
        historyScroll.visibility = View.VISIBLE
        voiceView.stopRecordingDisplay()
    }

    private fun leaveHistory() {
        historyRequest++
        if (historyFromHome) showHomeScreen() else showReportingScreen()
    }

    private fun showHistory() {
        if (busy || recorder.isRecording) return
        enterHistory()
        historyDetailId = null
        val request = ++historyRequest
        val locale = displayLanguage
        historyView.loading(locale)
        historyScroll.scrollTo(0, 0)
        lifecycleScope.launch {
            val records = withContext(Dispatchers.IO) { runCatching { queue.recent() }.getOrNull() }
            if (!historyShowing || request != historyRequest) return@launch
            if (records == null) historyView.unavailable(locale)
            else {
                historyView.records(locale, records, liveStatuses)
                val uploaded = records.filterNot { it.optBoolean("pending") }
                if (uploaded.isNotEmpty()) enableResolvedAlerts()
                var statusUnavailable = false
                for (batch in uploaded.chunked(3)) {
                    val checked = batch.map { entry ->
                        async(Dispatchers.IO) {
                            val report = entry.optJSONObject("report")
                            val id = report?.optString("id").orEmpty()
                            val kind = report?.optString("category").orEmpty()
                            id to runCatching { service.track(id, kind) }.getOrNull()
                        }
                    }.awaitAll()
                    if (!historyShowing || request != historyRequest) return@launch
                    checked.forEach { (id, status) ->
                        if (status == null) statusUnavailable = true else liveStatuses[id] = status
                    }
                }
                if (uploaded.isNotEmpty()) {
                    historyView.records(locale, records, liveStatuses, liveUnavailable = statusUnavailable)
                }
            }
        }
    }

    private fun openHistoryRecord(id: String, refreshStatus: Boolean = true) {
        if (!fullId.matches(id) || busy) return
        enterHistory()
        historyDetailId = id
        val request = ++historyRequest
        val locale = displayLanguage
        historyView.detailLoading(locale)
        historyScroll.scrollTo(0, 0)
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) {
                val record = queue.record(id) ?: return@withContext null
                val report = record.optJSONObject("report") ?: return@withContext null
                val photo = decodePhoto(report.optString("photo"))
                Triple(report, record.optBoolean("pending"), photo)
            }
            if (!historyShowing || request != historyRequest) return@launch
            if (saved == null) {
                historyView.detailUnavailable(locale, id)
                return@launch
            }
            val (report, waitingToUpload, photo) = saved
            val checkStatus = refreshStatus && !waitingToUpload
            historyView.detail(locale, report, waitingToUpload, photo, liveStatuses[id], checking = checkStatus)
            if (checkStatus) {
                val status = withContext(Dispatchers.IO) {
                    runCatching { service.track(id, report.getString("category")) }.getOrNull()
                }
                if (!historyShowing || request != historyRequest) return@launch
                if (status != null) liveStatuses[id] = status
                historyView.detail(locale, report, false, photo, liveStatuses[id], liveUnavailable = status == null)
            }
        }
    }

    private val fullId = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

    private fun copyReportId(id: String) {
        if (id.isBlank()) return
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Report ID", id))
        if (android.os.Build.VERSION.SDK_INT < 33) Toast.makeText(this, "Report ID copied", Toast.LENGTH_SHORT).show()
    }

    private fun showSettings() {
        if (busy || recorder.isRecording) return
        val input = EditText(this).apply {
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            hint = BuildConfig.DEFAULT_SERVER.ifBlank { "http://192.168.1.20:8000" }
            setText(service.address)
        }
        val panel = LinearLayout(this).apply {
            setPadding(dp(24), 0, dp(24), 0)
            addView(input, LinearLayout.LayoutParams(-1, -2))
        }
        val builder = AlertDialog.Builder(this).setTitle("Test server")
            .setMessage("Enter the server address supplied with the APK. Use a trusted Wi-Fi network for a local demo.")
            .setView(panel).setNegativeButton("Cancel", null).setPositiveButton("Save", null)
        if (BuildConfig.DEFAULT_SERVER.isNotBlank()) builder.setNeutralButton("Use laptop address", null)
        val dialog = builder.show()
        fun connect(address: String) {
            service.address = address
            getPreferences(MODE_PRIVATE).edit().putString("server", address).apply()
            dialog.dismiss()
            checkConnection()
        }
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
            ReportService.validateAddress(BuildConfig.DEFAULT_SERVER)?.let(::connect)
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val address = ReportService.validateAddress(input.text.toString())
            if (address == null) input.error = "Enter an HTTPS or local network address with its port."
            else connect(address)
        }
    }

    private fun checkConnection() {
        busy = true
        showInstruction("Checking the test server…")
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { service.unavailableServices() } }
            busy = false
            val message = result.fold(
                onSuccess = { missing ->
                    if (missing.isEmpty()) "Connected to the Public Report server."
                    else "Server reached. Unavailable services: ${missing.joinToString()}."
                },
                onFailure = { error ->
                    val reason = when (error) {
                        is SocketTimeoutException -> "The server did not respond"
                        is ConnectException -> "Could not connect"
                        else -> "Connection failed (${error.javaClass.simpleName})"
                    }
                    "$reason at ${service.address}. Check that Public Report has Wi-Fi access."
                },
            )
            showInstruction(message)
        }
    }

    private fun pendingText(locale: String) = when (locale) {
        "te" -> "నివేదిక ఫోన్‌లో సేవ్ అయింది. ఇంకా పంపబడలేదు."
        "hi" -> "रिपोर्ट फ़ोन में सेव है। अभी भेजी नहीं गई है।"
        "kn" -> "ವರದಿ ಫೋನ್‌ನಲ್ಲಿ ಉಳಿದಿದೆ. ಇನ್ನೂ ಕಳುಹಿಸಲಾಗಿಲ್ಲ."
        "ta" -> "புகார் போனில் சேமிக்கப்பட்டுள்ளது. இன்னும் அனுப்பப்படவில்லை."
        "mr" -> "तक्रार फोनमध्ये जतन झाली आहे. अजून पाठवलेली नाही."
        "bn" -> "অভিযোগ ফোনে সংরক্ষিত আছে। এখনও পাঠানো হয়নি।"
        else -> "Your report is saved on this phone and waiting to upload."
    }
}
