package `in`.publicreport.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.roundToInt

internal class ReportHomeView(
    context: Context,
    private val languageTools: ReportLanguage,
    onReport: () -> Unit,
    onLanguage: () -> Unit,
    onHistory: () -> Unit,
    onTrack: () -> Unit,
    onSettings: (() -> Unit)?,
) : ScrollView(context) {

    data class LatestReport(
        val category: String,
        val waitingToUpload: Boolean,
    )

    private val navy = Color.rgb(20, 45, 59)
    private val green = Color.rgb(23, 107, 87)
    private val paper = Color.rgb(244, 245, 240)
    private val muted = Color.rgb(66, 88, 92)
    private val border = Color.rgb(217, 224, 218)
    private val amber = Color.rgb(232, 163, 75)
    private val cream = Color.rgb(235, 249, 240)

    private val brand = label(20, bold = true)
    private val languageButton = button(Color.WHITE, navy, border, onLanguage)
    private val welcome = label(16, bold = true, color = green)
    private val reportTitle = label(30, bold = true, color = Color.WHITE)
    private val reportIntro = label(16, color = cream)
    private val reportButton = button(Color.WHITE, navy, null, onReport)
    private val reportsButton = button(Color.WHITE, navy, border, onHistory)
    private val trackButton = button(Color.WHITE, navy, border, onTrack)
    private val guidesTitle = label(18, bold = true)
    private val guidesSteps = label(15, bold = true, color = green)
    private val privacy = label(14, color = muted)
    private val latestTitle = label(16, bold = true)
    private val latestStatus = label(14, bold = true)
    private val latestCard = card()
    private val settingsButton = onSettings?.let {
        button(Color.WHITE, navy, border, it)
    }

    init {
        setBackgroundColor(paper)
        isFillViewport = true
        isVerticalScrollBarEnabled = false

        ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
            val safeArea = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout(),
            )
            view.setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom)
            insets
        }

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(28))
        }
        val layout = FrameLayout.LayoutParams(
            LayoutParams.MATCH_PARENT,
            LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL,
        )
        addView(content, layout)

        addOnLayoutChangeListener { view, left, _, right, _, _, _, _, _ ->
            val available = right - left - view.paddingLeft - view.paddingRight
            val width = available.coerceAtMost(dp(560))
            if (width > 0 && content.layoutParams.width != width) {
                layout.width = width
                content.layoutParams = layout
            }
        }

        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(micIcon(), LinearLayout.LayoutParams(dp(36), dp(36)))
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = dp(10)
            marginEnd = dp(8)
        })
        header.addView(languageButton, LinearLayout.LayoutParams(-2, -2))
        content.addView(header, row(0))
        content.addView(welcome, row(20))

        val hero = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(navy, green),
            ).apply {
                cornerRadius = dp(24).toFloat()
            }
        }
        val heroHeader = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
        }
        ViewCompat.setAccessibilityHeading(reportTitle, true)
        heroHeader.addView(reportTitle, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginEnd = dp(12)
        })
        heroHeader.addView(micIcon(), LinearLayout.LayoutParams(dp(64), dp(64)))
        hero.addView(heroHeader, row(0))
        hero.addView(reportIntro, row(8))
        hero.addView(reportButton, row(16))
        content.addView(hero, row(8))

        content.addView(reportsButton, row(16))
        content.addView(trackButton, row(7))
        latestCard.addView(latestTitle, row(0))
        latestCard.addView(latestStatus, row(4))
        latestCard.visibility = View.GONE
        content.addView(latestCard, row(10))

        val guide = card()
        ViewCompat.setAccessibilityHeading(guidesTitle, true)
        guide.addView(guidesTitle, row(0))
        guide.addView(guidesSteps, row(6))
        guide.addView(privacy, row(8))
        content.addView(guide, row(12))
        settingsButton?.let { content.addView(it, row(12)) }
    }

    fun bind(
        locale: String,
        hasDraft: Boolean,
        latest: LatestReport?,
        enabled: Boolean,
    ) {
        val copy = copyFor(locale)
        brand.text = languageTools.ui(locale, "brand")
        languageButton.text = copy.language
        welcome.text = copy.welcome
        reportTitle.text = languageTools.ui(locale, "title")
        reportIntro.text = languageTools.ui(locale, "summary")
        reportButton.text = if (hasDraft) {
            languageTools.ui(locale, "next")
        } else {
            languageTools.ui(locale, "title")
        }
        reportsButton.text = copy.reports
        trackButton.text = when (locale) {
            "te" -> "నివేదిక స్థితిని చూడండి"
            "hi" -> "रिपोर्ट की स्थिति देखें"
            "kn" -> "ವರದಿಯ ಸ್ಥಿತಿಯನ್ನು ನೋಡಿ"
            "ta" -> "புகாரின் நிலையைக் காண்க"
            "mr" -> "तक्रारीची स्थिती पहा"
            "bn" -> "অভিযোগের অবস্থা দেখুন"
            else -> "Track report"
        }
        guidesTitle.text = copy.guide
        guidesSteps.text = copy.steps
        privacy.text = copy.privacy
        settingsButton?.text = languageTools.ui(locale, "settings")

        listOfNotNull(reportButton, reportsButton, trackButton, languageButton, settingsButton)
            .forEach { it.isEnabled = enabled }

        latestCard.visibility = if (latest == null) View.GONE else View.VISIBLE
        if (latest != null) {
            val category = runCatching {
                languageTools.label(locale, latest.category)
            }.getOrDefault("")
            latestTitle.text = listOf(copy.latest, category)
                .filter(String::isNotBlank)
                .joinToString(" · ")
            latestStatus.text = if (latest.waitingToUpload) copy.pending else copy.sent
            latestStatus.setBackgroundColor(if (latest.waitingToUpload) amber else cream)
            latestStatus.setPadding(dp(8), dp(4), dp(8), dp(4))
        }
    }

    private fun micIcon() = ImageView(context).apply {
        setImageResource(R.drawable.ic_public_report)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        scaleType = ImageView.ScaleType.FIT_CENTER
    }

    private fun label(size: Int, bold: Boolean = false, color: Int = navy) =
        TextView(context).apply {
            textSize = size.toFloat()
            setTextColor(color)
            gravity = Gravity.START
            setLineSpacing(dp(3).toFloat(), 1f)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun card() = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = surface(Color.WHITE, border)
    }

    private fun button(fill: Int, ink: Int, stroke: Int?, action: () -> Unit) =
        Button(context).apply {
            isAllCaps = false
            textSize = 15f
            minHeight = dp(48)
            stateListAnimator = null
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setTextColor(ink)
            background = RippleDrawable(
                ColorStateList.valueOf(0x24176B57),
                surface(fill, stroke),
                null,
            )
            setOnClickListener { action() }
        }

    private fun surface(fill: Int, stroke: Int?) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(14).toFloat()
        stroke?.let { setStroke(dp(1), it) }
    }

    private fun row(top: Int) = LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = dp(top)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private data class Copy(
        val language: String,
        val welcome: String,
        val reports: String,
        val guide: String,
        val steps: String,
        val privacy: String,
        val latest: String,
        val pending: String,
        val sent: String,
    )

    private fun copyFor(locale: String): Copy = when (locale) {
        "te" -> Copy(
            "భాష", "స్వాగతం", "నా నివేదికలు", "ఎలా నివేదించాలి",
            "మాట్లాడండి → స్థానం నిర్ధారించండి → ఫోటో జోడించండి",
            "అనుమతిస్తే ఫోన్ స్థానం నివేదికకు జోడించబడుతుంది. GPS ఐచ్ఛికం.",
            "ఇటీవలి నివేదిక", "పంపడానికి వేచి ఉంది", "పంపబడింది",
        )
        "hi" -> Copy(
            "भाषा", "स्वागत है", "मेरी रिपोर्टें", "रिपोर्ट कैसे करें",
            "बोलें → जगह की पुष्टि करें → फ़ोटो जोड़ें",
            "अनुमति देने पर फ़ोन की लोकेशन रिपोर्ट में जुड़ती है। GPS वैकल्पिक है।",
            "हाल की रिपोर्ट", "भेजना बाकी है", "भेज दी गई",
        )
        "kn" -> Copy(
            "ಭಾಷೆ", "ಸ್ವಾಗತ", "ನನ್ನ ವರದಿಗಳು", "ವರದಿ ಮಾಡುವ ವಿಧಾನ",
            "ಮಾತನಾಡಿ → ಸ್ಥಳ ದೃಢೀಕರಿಸಿ → ಫೋಟೋ ಸೇರಿಸಿ",
            "ಅನುಮತಿ ನೀಡಿದರೆ ಫೋನ್‌ನ ಸ್ಥಳ ವರದಿಗೆ ಸೇರುತ್ತದೆ. GPS ಐಚ್ಛಿಕ.",
            "ಇತ್ತೀಚಿನ ವರದಿ", "ಕಳುಹಿಸಲು ಬಾಕಿ", "ಕಳುಹಿಸಲಾಗಿದೆ",
        )
        "ta" -> Copy(
            "மொழி", "வரவேற்கிறோம்", "என் புகார்கள்", "புகாரளிக்கும் முறை",
            "பேசுங்கள் → இடத்தை உறுதிசெய்யுங்கள் → படம் சேருங்கள்",
            "அனுமதித்தால் தொலைபேசியின் இருப்பிடம் புகாரில் சேர்க்கப்படும். GPS விருப்பமானது.",
            "சமீபத்திய புகார்", "அனுப்பக் காத்திருக்கிறது", "அனுப்பப்பட்டது",
        )
        "mr" -> Copy(
            "भाषा", "स्वागत आहे", "माझ्या तक्रारी", "तक्रार कशी करावी",
            "बोला → ठिकाणाची खात्री करा → फोटो जोडा",
            "परवानगी दिल्यास फोनचे स्थान तक्रारीत जोडले जाते. GPS ऐच्छिक आहे.",
            "अलीकडील तक्रार", "पाठवणे बाकी आहे", "पाठवली",
        )
        "bn" -> Copy(
            "ভাষা", "স্বাগতম", "আমার রিপোর্ট", "কীভাবে রিপোর্ট করবেন",
            "বলুন → অবস্থান নিশ্চিত করুন → ছবি যোগ করুন",
            "অনুমতি দিলে ফোনের অবস্থান রিপোর্টে যোগ হবে। GPS ঐচ্ছিক।",
            "সাম্প্রতিক রিপোর্ট", "পাঠানোর অপেক্ষায়", "পাঠানো হয়েছে",
        )
        else -> Copy(
            "Language", "Welcome", "My Reports", "How to report",
            "Speak → Confirm location → Add a photo",
            "If you allow location access, your phone’s position is added to the report. GPS is optional.",
            "Latest report", "Waiting to upload", "Sent",
        )
    }
}