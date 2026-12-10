package `in`.publicreport.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONObject
import java.util.Locale

internal class ReportHistoryView(
    context: Context,
    private val language: ReportLanguage,
    back: () -> Unit,
    private val refresh: () -> Unit,
    private val track: () -> Unit,
    private val open: (String) -> Unit,
    private val copy: (String) -> Unit,
    private val retryUpload: (String) -> Unit,
    private val lookup: (String, String) -> Unit,
) : CivicPage(context) {
    private val title = header(back)
    private val content = LinearLayout(context).apply { orientation = VERTICAL }

    init {
        addRow(content, 14)
    }

    fun loading(locale: String) {
        prepare(locale)
        addProgress(progress(), content)
        addRow(label("Loading reports…"), 10, content)
    }

    fun unavailable(locale: String) {
        prepare(locale)
        info("Reports are unavailable", "You can try loading your saved reports again.")
        addRow(button("Retry", onClick = refresh), 10, content)
    }

    fun records(locale: String, records: List<JSONObject>, live: Map<String, String>) {
        prepare(locale)
        val count = records.count { !it.optBoolean("pending") }
        addRow(label("$count submitted  ·  ${records.size - count} waiting to upload", 14, ink = CivicStyle.muted), 0, content)
        addRow(button("Track by report ID", onClick = track), 9, content)
        addRow(button("Refresh", onClick = refresh), 6, content)
        if (records.isEmpty()) {
            info(language.ui(locale, "empty"), "")
            return
        }
        records.forEach { record ->
            val report = record.optJSONObject("report") ?: return@forEach
            val id = report.optString("id")
            val category = category(locale, report)
            val waiting = record.optBoolean("pending")
            val state = if (waiting) "waiting" else live[id] ?: "submitted"
            val card = card()
            addRow(label(category, 13, bold = true, ink = CivicStyle.green), 0, card)
            addRow(label(report.optString("description"), 17, bold = true).apply {
                maxLines = 3
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, 4, card)
            addRow(label(report.optString("landmark"), 15, ink = CivicStyle.muted), 3, card)
            addRow(label(reportDate(report.optString("reportedAt"), locale), 13, ink = CivicStyle.muted), 4, card)
            addRow(badge(state, locale), 7, card)
            addRow(label(id, 12, ink = CivicStyle.muted), 6, card)
            addRow(button("View report") { open(id) }, 7, card)
            addRow(card, 10, content)
        }
    }

    fun detailLoading(locale: String) {
        prepare(locale, inDetail = true)
        addProgress(progress(), content)
        addRow(label("Loading report…"), 10, content)
    }

    fun detailUnavailable(locale: String, id: String) {
        prepare(locale, inDetail = true)
        info("Report details are unavailable", "")
        addRow(button("Retry") { open(id) }, 10, content)
        addRow(button("Back to My Reports", onClick = refresh), 8, content)
    }

    fun detail(
        locale: String,
        report: JSONObject,
        pending: Boolean,
        image: Bitmap?,
        live: String?,
        checking: Boolean = false,
        liveUnavailable: Boolean = false,
    ) {
        prepare(locale, inDetail = true)
        val id = report.optString("id")
        if (image != null) {
            addViewToContent(ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = language.ui(locale, "photo")
                setImageBitmap(image)
                setBackgroundColor(Color.WHITE)
            })
        } else {
            addRow(label("Photo unavailable on this device", 14, ink = CivicStyle.muted), 0, content)
        }
        val details = card()
        addRow(label(category(locale, report), 18, bold = true), 0, details)
        value(details, language.ui(locale, "id")).text = id
        value(details, language.ui(locale, "description")).text = report.optString("description")
        value(details, language.ui(locale, "landmark")).text = report.optString("landmark")
        value(details, language.ui(locale, "gps")).text = ReportPoint.from(report)?.let {
            listOf(it.coordinates, it.accuracyText()).filter(String::isNotBlank).joinToString("  ·  ")
        } ?: language.ui(locale, "gpsMissing")
        value(details, "Reported at").text = reportDate(report.optString("reportedAt"), locale)
        val confirmed = if (pending) "waiting" else live ?: "submitted"
        addRow(badge(confirmed, locale), 9, details)
        if (checking) {
            addProgress(progress(), details)
            addRow(label("Checking live status…", 14, ink = CivicStyle.muted), 4, details)
        } else if (liveUnavailable) {
            addRow(label("Live status unavailable. Showing the last known status.", 14, ink = CivicStyle.muted), 4, details)
        }
        addRow(details, 12, content)
        addRow(button("Copy report ID") { copy(id) }, 10, content)
        if (pending) {
            addRow(button(language.ui(locale, "retrySave"), CivicStyle.amber) { retryUpload(id) }, 6, content)
        } else {
            val check = button("Check live status", CivicStyle.green) {
                lookup(id, report.optString("category"))
            }.apply { isEnabled = !checking }
            addRow(check, 6, content)
        }
        addRow(button("Back to My Reports", onClick = refresh), 6, content)
    }

    private fun prepare(locale: String, inDetail: Boolean = false) {
        title.text = if (inDetail) language.ui(locale, "id")
        else if (locale == "en") "My Reports"
        else language.ui(locale, "saved")
        content.removeAllViews()
    }

    private fun info(heading: String, description: String) {
        val card = card()
        addRow(label(heading, 17, bold = true), 0, card)
        if (description.isNotBlank()) addRow(label(description, 15, ink = CivicStyle.muted), 5, card)
        addRow(card, 10, content)
    }

    private fun addViewToContent(image: ImageView) {
        content.addView(image, LayoutParams(-1, dp(220)))
    }

    private fun badge(status: String, locale: String) = label(workflowLabel(status, locale), 14, bold = true).apply {
        setPadding(dp(10), dp(6), dp(10), dp(6))
        val fill = when (status.lowercase(Locale.ROOT)) {
            "submitted", "received", "new" -> Color.rgb(229, 237, 244)
            "under_review", "waiting" -> CivicStyle.warning
            "in_progress" -> CivicStyle.mint
            "resolved" -> CivicStyle.green
            else -> CivicStyle.paper
        }
        setBackgroundColor(fill)
        if (fill == CivicStyle.green) setTextColor(Color.WHITE)
        gravity = Gravity.START
    }

    private fun category(locale: String, report: JSONObject): String {
        val code = report.optString("category")
        return runCatching { language.label(locale, code) }.getOrDefault(code)
    }
}

internal fun workflowLabel(status: String, locale: String): String {
    val index = when (status.lowercase(Locale.ROOT)) {
        "new", "received", "submitted" -> 0
        "under_review" -> 1
        "in_progress" -> 2
        "resolved" -> 3
        "waiting" -> 4
        else -> return status
    }
    return (workflowText[locale] ?: workflowText.getValue("en"))[index]
}

private val workflowText = mapOf(
    "en" to listOf("Received", "Under review", "In progress", "Resolved", "Waiting to upload"),
    "te" to listOf("అందింది", "పరిశీలనలో ఉంది", "పని జరుగుతోంది", "పరిష్కరించబడింది", "పంపాల్సి ఉంది"),
    "hi" to listOf("प्राप्त", "समीक्षा में", "काम जारी है", "समाधान हुआ", "भेजना बाकी है"),
    "kn" to listOf("ಸ್ವೀಕರಿಸಲಾಗಿದೆ", "ಪರಿಶೀಲನೆಯಲ್ಲಿದೆ", "ಕೆಲಸ ನಡೆಯುತ್ತಿದೆ", "ಪರಿಹರಿಸಲಾಗಿದೆ", "ಕಳುಹಿಸುವುದು ಬಾಕಿಯಿದೆ"),
    "ta" to listOf("பெறப்பட்டது", "பரிசீலனையில்", "பணி நடைபெறுகிறது", "தீர்க்கப்பட்டது", "அனுப்பக் காத்திருக்கிறது"),
    "mr" to listOf("प्राप्त झाले", "तपासणी सुरू आहे", "काम सुरू आहे", "निराकरण झाले", "पाठवणे बाकी आहे"),
    "bn" to listOf("গৃহীত", "পর্যালোচনাধীন", "কাজ চলছে", "সমাধান হয়েছে", "পাঠানো বাকি আছে"),
)
