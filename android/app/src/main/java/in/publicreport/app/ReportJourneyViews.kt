package `in`.publicreport.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.webkit.WebResourceError
import android.webkit.WebResourceResponse
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.camera.view.PreviewView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.ceil
import kotlin.math.roundToInt

internal object CivicStyle {
    val navy = Color.rgb(20, 45, 59)
    val green = Color.rgb(23, 107, 87)
    val paper = Color.rgb(244, 245, 240)
    val amber = Color.rgb(232, 163, 75)
    val mint = Color.rgb(226, 243, 235)
    val muted = Color.rgb(66, 88, 92)
    val border = Color.rgb(217, 224, 218)
    val warning = Color.rgb(255, 238, 211)
}

internal open class CivicPage(context: Context) : LinearLayout(context) {
    init {
        orientation = VERTICAL
        setPadding(dp(20), dp(16), dp(20), dp(26))
        setBackgroundColor(CivicStyle.paper)
    }

    fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    fun label(value: String, size: Int = 16, bold: Boolean = false, ink: Int = CivicStyle.navy) =
        TextView(context).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(ink)
            setLineSpacing(dp(2).toFloat(), 1f)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun panel(fill: Int, outlined: Boolean = false) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(16).toFloat()
        if (outlined) setStroke(dp(1), CivicStyle.border)
    }

    fun card(fill: Int = Color.WHITE) = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = panel(fill, fill == Color.WHITE)
    }

    fun button(value: String, fill: Int = Color.WHITE, onClick: () -> Unit) =
        Button(context).apply {
            text = value
            isAllCaps = false
            textSize = 16f
            minHeight = dp(48)
            stateListAnimator = null
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setTextColor(if (fill == CivicStyle.green || fill == CivicStyle.navy) Color.WHITE else CivicStyle.navy)
            background = RippleDrawable(ColorStateList.valueOf(0x25176B57), panel(fill, fill == Color.WHITE), null)
            setOnClickListener { onClick() }
        }

    fun addRow(view: View, top: Int = 10, parent: LinearLayout = this) {
        parent.addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(top)
        })
    }

    fun progress(): ProgressBar = ProgressBar(context).apply {
        isIndeterminate = true
        indeterminateTintList = ColorStateList.valueOf(CivicStyle.green)
    }

    fun addProgress(view: ProgressBar, parent: LinearLayout = this) {
        parent.addView(view, LayoutParams(dp(26), dp(26)).apply {
            topMargin = dp(10)
            gravity = Gravity.CENTER_HORIZONTAL
        })
    }

    fun header(back: () -> Unit): TextView {
        val toolbar = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(5), dp(14), dp(5))
            background = panel(CivicStyle.navy)
        }
        val arrow = button("‹", CivicStyle.navy, back).apply {
            contentDescription = "Back"
            textSize = 25f
            minWidth = dp(48)
            minimumWidth = dp(48)
        }
        toolbar.addView(arrow, LayoutParams(dp(48), dp(48)))
        val title = label("", 21, bold = true, ink = Color.WHITE)
        ViewCompat.setAccessibilityHeading(title, true)
        toolbar.addView(title, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addRow(toolbar, 0)
        return title
    }

    fun value(parent: LinearLayout, name: String): TextView {
        addRow(label(name, 13, bold = true, ink = CivicStyle.muted), 10, parent)
        return label("").apply {
            setTextIsSelectable(true)
            addRow(this, 3, parent)
        }
    }
}

internal data class ReportPoint(val latitude: Double, val longitude: Double, val accuracy: Double?) {
    val coordinates: String get() = String.format(Locale.US, "%.5f, %.5f", latitude, longitude)
    fun accuracyText() = accuracy?.takeIf { it.isFinite() && it >= 0 }
        ?.let { "±${ceil(it).toInt()} m" }.orEmpty()

    fun canMap() = latitude.isFinite() && longitude.isFinite() &&
        latitude in -85.05..85.05 && longitude > -180.0 && longitude < 180.0

    fun mapUrl(): String {
        val box = listOf(
            (longitude - .004).coerceAtLeast(-180.0), (latitude - .003).coerceAtLeast(-85.0511),
            (longitude + .004).coerceAtMost(180.0), (latitude + .003).coerceAtMost(85.0511),
        )
        return Uri.parse("https://www.openstreetmap.org/export/embed.html").buildUpon()
            .appendQueryParameter("bbox", box.joinToString(","))
            .appendQueryParameter("layer", "mapnik")
            .appendQueryParameter("marker", "$latitude,$longitude")
            .build().toString()
    }

    companion object {
        fun from(report: JSONObject): ReportPoint? {
            val gps = report.optJSONObject("gps") ?: return null
            val lat = gps.optDouble("latitude")
            val lon = gps.optDouble("longitude")
            if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
            return ReportPoint(lat, lon, gps.optDouble("accuracyMeters").takeIf { it.isFinite() })
        }
    }
}

internal fun reportDate(timestamp: String, locale: String): String {
    if (timestamp.isBlank()) return ""
    val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
        isLenient = false
        timeZone = TimeZone.getTimeZone("UTC")
    }
    val time = runCatching { parser.parse(timestamp) }.getOrNull() ?: return timestamp
    return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.forLanguageTag(locale)).format(time)
}

internal class ReportLocationView(
    context: Context,
    private val language: ReportLanguage,
    back: () -> Unit,
    edit: () -> Unit,
    retryGps: () -> Unit,
    confirm: () -> Unit,
) : CivicPage(context) {
    private val title = header(back)
    private val landmarkCard = card()
    private val landmarkTitle = label("", 13, bold = true, ink = CivicStyle.muted)
    private val landmarkText = label("", 18, bold = true).apply { setTextIsSelectable(true) }
    private val editButton = button("", onClick = edit)
    private val gpsCard = card()
    private val gpsTitle = label("", 16, bold = true)
    private val coordinates = label("").apply { setTextIsSelectable(true) }
    private val gpsProgress = progress()
    private val gpsButton = button("", onClick = retryGps)
    private val confirmButton = button("", CivicStyle.amber, confirm)
    private var point: ReportPoint? = null
    private var map: WebView? = null
    private val mapMessage = label("", 14, ink = CivicStyle.muted).apply { visibility = View.GONE }
    private val mapButton = button("Load OpenStreetMap preview") { openMap() }
    private val mapContainer = FrameLayout(context)

    init {
        addRow(landmarkTitle, 0, landmarkCard)
        addRow(landmarkText, 4, landmarkCard)
        addRow(landmarkCard)
        addRow(editButton, 7)
        addRow(gpsTitle, 0, gpsCard)
        addRow(coordinates, 4, gpsCard)
        addProgress(gpsProgress, gpsCard)
        addRow(gpsCard)
        addRow(gpsButton, 7)
        addRow(mapButton, 7)
        addRow(mapMessage, 6)
        addRow(mapContainer, 6)
        addRow(confirmButton, 13)
    }

    fun bind(locale: String, landmark: String, fix: ReportPoint?, searching: Boolean, busy: Boolean) {
        title.text = if (locale == "en") "Confirm location" else language.ui(locale, "landmark")
        landmarkTitle.text = language.ui(locale, "landmark")
        landmarkText.text = landmark
        editButton.text = language.ui(locale, "editLocation")
        gpsTitle.text = when {
            fix != null -> language.ui(locale, "gps")
            searching -> language.ui(locale, "gpsWorking")
            else -> language.ui(locale, "gpsMissing")
        }
        coordinates.text = fix?.let { listOf(it.coordinates, it.accuracyText()).filter(String::isNotBlank).joinToString("  ·  ") }.orEmpty()
        coordinates.visibility = if (fix == null) View.GONE else View.VISIBLE
        gpsProgress.visibility = if (searching) View.VISIBLE else View.GONE
        gpsButton.text = language.ui(locale, "gpsRetry")
        gpsButton.isEnabled = !searching && !busy
        editButton.isEnabled = !busy
        confirmButton.text = language.address(locale, "approve")
        confirmButton.isEnabled = !busy && landmark.isNotBlank()

        if (point != fix) clearMap()
        point = fix
        mapButton.visibility = if (fix?.canMap() == true) View.VISIBLE else View.GONE
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun openMap() {
        val fix = point?.takeIf(ReportPoint::canMap) ?: return
        clearMap()
        val preview = runCatching { WebView(context) }.getOrElse {
            mapMessage.text = "Map preview unavailable"
            mapMessage.visibility = View.VISIBLE
            return
        }
        map = preview
        preview.settings.javaScriptEnabled = true
        preview.settings.allowFileAccess = false
        preview.settings.allowContentAccess = false
        preview.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView, url: String) = true
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame && map === view) showMapError()
            }
            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame && map === view) showMapError()
            }
        }
        mapContainer.addView(preview, FrameLayout.LayoutParams(-1, dp(220)))
        preview.loadUrl(fix.mapUrl())
    }

    private fun showMapError() {
        mapMessage.text = "Map preview unavailable"
        mapMessage.visibility = View.VISIBLE
    }

    fun clearMap() {
        map?.let { preview ->
            mapContainer.removeView(preview)
            preview.stopLoading()
            preview.destroy()
        }
        map = null
        mapMessage.visibility = View.GONE
    }
}

internal enum class EvidenceState { READY, PREPARING, CHECKING, MATCH, MISMATCH, UNCERTAIN, UNAVAILABLE, INVALID }

internal class ReportPhotoView(
    context: Context,
    private val language: ReportLanguage,
    back: () -> Unit,
    capture: () -> Unit,
    pick: () -> Unit,
    editLocation: () -> Unit,
    editDescription: () -> Unit,
    retryGps: () -> Unit,
    repeat: () -> Unit,
) : FrameLayout(context) {
    val preview = PreviewView(context).apply {
        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        scaleType = PreviewView.ScaleType.FILL_CENTER
    }
    private val controls = CivicPage(context).apply {
        setPadding(dp(16), dp(10), dp(16), dp(14))
    }
    private val image = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        visibility = View.GONE
    }
    private val message = controls.label("", 16, bold = true).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val captureButton = controls.button("", CivicStyle.green, capture)
    private val pickButton = controls.button("", onClick = pick)
    private val repeatButton = controls.button("", onClick = repeat)
    private val backButton = controls.button("‹", CivicStyle.navy, back).apply { contentDescription = "Back" }
    private val options = controls.button("⋮", CivicStyle.navy) {}.apply { contentDescription = "Report options" }
    private val analyzing = controls.card().apply { gravity = Gravity.CENTER }
    private val analysisLabel = controls.label("", 16, bold = true).apply { gravity = Gravity.CENTER }
    private var shownImage: Bitmap? = null
    private var activeLocale = "en"
    private var canRetryGps = false

    init {
        setBackgroundColor(Color.BLACK)
        addView(preview, LayoutParams(-1, -1))
        addView(image, LayoutParams(-1, -1))
        addView(backButton, LayoutParams(controls.dp(52), -2, Gravity.TOP or Gravity.START))
        addView(options, LayoutParams(controls.dp(52), -2, Gravity.TOP or Gravity.END))
        ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        options.setOnClickListener {
            val actions = mutableListOf(
                language.ui(activeLocale, "editLocation") to editLocation,
                language.ui(activeLocale, "editDescription") to editDescription,
            )
            if (canRetryGps) actions.add(language.ui(activeLocale, "gpsRetry") to retryGps)
            android.widget.PopupMenu(context, options).apply {
                actions.forEachIndexed { index, action -> menu.add(0, index, index, action.first) }
                setOnMenuItemClickListener { item ->
                    actions[item.itemId].second()
                    true
                }
                show()
            }
        }
        controls.addRow(message, 0)
        controls.addRow(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(captureButton, LinearLayout.LayoutParams(0, -2, 1f))
            addView(pickButton, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = controls.dp(8) })
        })
        controls.addRow(repeatButton, 4)
        addView(controls, LayoutParams(-1, -2, Gravity.BOTTOM))
        controls.addRow(analysisLabel, 0, analyzing)
        controls.addProgress(controls.progress(), analyzing)
        addView(analyzing, LayoutParams(-2, -2, Gravity.CENTER).apply {
            marginStart = controls.dp(18)
            marginEnd = controls.dp(18)
        })
    }

    fun bind(locale: String, state: EvidenceState, statusText: String, photo: Bitmap?, hasCamera: Boolean, busy: Boolean, gpsRetry: Boolean) {
        activeLocale = locale
        canRetryGps = gpsRetry
        image.contentDescription = language.ui(locale, "photo")
        if (shownImage !== photo) {
            image.setImageBitmap(photo)
            shownImage = photo
        }
        image.visibility = if (photo == null) View.GONE else View.VISIBLE
        preview.visibility = if (photo == null && hasCamera) View.VISIBLE else View.GONE
        val checking = state == EvidenceState.PREPARING || state == EvidenceState.CHECKING
        val verdict = when (state) {
            EvidenceState.READY -> language.prompt(locale, "photo")
            EvidenceState.PREPARING, EvidenceState.CHECKING -> language.pothole(locale, "checking")
            EvidenceState.MATCH -> submittingText(locale)
            EvidenceState.MISMATCH -> language.pothole(locale, "mismatch")
            EvidenceState.UNCERTAIN -> language.pothole(locale, "uncertain")
            EvidenceState.UNAVAILABLE -> language.pothole(locale, "unavailable")
            EvidenceState.INVALID -> language.prompt(locale, "retake")
        }
        message.text = statusText.ifBlank { verdict }
        analysisLabel.text = verdict
        analyzing.visibility = if (checking || state == EvidenceState.MATCH) View.VISIBLE else View.GONE
        captureButton.text = language.prompt(locale, "camera")
        pickButton.text = language.prompt(locale, "pick")
        repeatButton.text = language.prompt(locale, "repeat")
        listOf(captureButton, pickButton, options, repeatButton, backButton).forEach { it.isEnabled = !busy }
    }
}

internal class ReportReceiptView(
    context: Context,
    private val language: ReportLanguage,
    home: () -> Unit,
    copy: () -> Unit,
    history: () -> Unit,
    detail: () -> Unit,
    retry: () -> Unit,
) : CivicPage(context) {
    private val title = header(home)
    private val stateCard = card(CivicStyle.mint)
    private val successMark = label("✓", 30, bold = true, ink = CivicStyle.green).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val headline = label("", 23, bold = true)
    private val status = label("")
    private val progress = progress()
    private val summary = card()
    private val id = value(summary, "Report ID")
    private val description = value(summary, "Description")
    private val landmark = value(summary, "Spoken location")
    private val coordinates = value(summary, "Device location")
    private val date = value(summary, "Reported at")
    private val copyButton = button("Copy report ID", onClick = copy)
    private val detailButton = button("View report details", onClick = detail)
    private val historyButton = button("View My Reports", onClick = history)
    private val retryButton = button("", CivicStyle.amber, retry)
    private val homeButton = button("Return home", CivicStyle.green, home)
    private var animatedId = ""

    init {
        addRow(successMark, 0, stateCard)
        addRow(headline, 3, stateCard)
        addRow(status, 5, stateCard)
        addProgress(progress, stateCard)
        addRow(stateCard, 16)
        addRow(summary)
        addRow(copyButton)
        addRow(detailButton, 6)
        addRow(historyButton, 6)
        addRow(retryButton, 6)
        addRow(homeButton, 8)
    }

    fun bind(locale: String, report: JSONObject, pending: Boolean, busy: Boolean, pendingMessage: String, followUp: String) {
        title.text = if (locale == "en") "Report receipt" else language.ui(locale, "id")
        headline.text = when {
            busy -> submittingText(locale)
            pending -> pendingMessage
            locale != "en" -> language.prompt(locale, "saved")
            else -> "Report submitted successfully"
        }
        headline.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        val acknowledged = !busy && !pending
        successMark.visibility = if (acknowledged) View.VISIBLE else View.GONE
        stateCard.backgroundTintList = ColorStateList.valueOf(
            if (acknowledged) CivicStyle.mint else if (busy) Color.WHITE else CivicStyle.warning,
        )
        headline.setTextColor(if (acknowledged) CivicStyle.green else CivicStyle.navy)
        status.text = when {
            busy -> ""
            pending -> workflowLabel("waiting", locale)
            else -> followUp.ifBlank { workflowLabel("submitted", locale) }
        }
        status.visibility = if (status.text.isBlank()) View.GONE else View.VISIBLE
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        id.text = report.optString("id")
        description.text = report.optString("description")
        landmark.text = report.optString("landmark")
        coordinates.text = ReportPoint.from(report)?.let { listOf(it.coordinates, it.accuracyText()).filter(String::isNotBlank).joinToString("  ·  ") }
            ?: language.ui(locale, "gpsMissing")
        date.text = reportDate(report.optString("reportedAt"), locale)
        retryButton.text = language.ui(locale, "retrySave")
        retryButton.visibility = if (pending && !busy) View.VISIBLE else View.GONE
        detailButton.isEnabled = !busy
        historyButton.text = if (locale == "en") "View My Reports" else language.ui(locale, "saved")
        historyButton.isEnabled = !busy
        copyButton.isEnabled = id.text.isNotBlank()
        if (!pending && !busy && id.text.isNotBlank() && animatedId != id.text.toString()) {
            animatedId = id.text.toString()
            stateCard.alpha = .65f
            stateCard.animate().alpha(1f).setDuration(180).start()
        }
    }
}

private fun submittingText(locale: String): String = when (locale) {
    "te" -> "నివేదికను పంపుతున్నాం…"
    "hi" -> "रिपोर्ट भेजी जा रही है…"
    "kn" -> "ವರದಿಯನ್ನು ಕಳುಹಿಸಲಾಗುತ್ತಿದೆ…"
    "ta" -> "புகார் அனுப்பப்படுகிறது…"
    "mr" -> "तक्रार पाठवत आहोत…"
    "bn" -> "অভিযোগ পাঠানো হচ্ছে…"
    else -> "Submitting report…"
}
