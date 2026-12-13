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
    onSettings: (() -> Unit)?,
) : ScrollView(context) {

    private val navy = Color.rgb(20, 45, 59)
    private val green = Color.rgb(23, 107, 87)
    private val paper = Color.rgb(244, 245, 240)
    private val border = Color.rgb(217, 224, 218)

    private val brand = label(20, bold = true)
    private val languageButton = button(Color.WHITE, navy, border, onLanguage)
    private val greeting = label(23, bold = true, color = Color.WHITE)
    private val microphone = micIcon().apply {
        isFocusable = true
        setOnClickListener { onReport() }
    }
    private val reportsButton = button(Color.WHITE, navy, border, onHistory)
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

        val hero = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(24), dp(20), dp(24))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(navy, green),
            ).apply { cornerRadius = dp(24).toFloat() }
        }
        hero.addView(microphone, LinearLayout.LayoutParams(dp(112), dp(112)))
        greeting.gravity = Gravity.CENTER
        ViewCompat.setAccessibilityHeading(greeting, true)
        hero.addView(greeting, row(22))
        content.addView(hero, LinearLayout.LayoutParams(-1, dp(280), 1f).apply {
            topMargin = dp(18)
        })
        content.addView(reportsButton, row(16))
        settingsButton?.let { content.addView(it, row(10)) }
    }

    fun bind(locale: String, enabled: Boolean) {
        brand.text = languageTools.ui(locale, "brand")
        languageButton.text = when (locale) {
            "te" -> "భాష"
            "hi" -> "भाषा"
            "kn" -> "ಭಾಷೆ"
            "ta" -> "மொழி"
            "mr" -> "भाषा"
            "bn" -> "ভাষা"
            else -> "Language"
        }
        greeting.text = languageTools.pothole(locale, "welcome")
        microphone.contentDescription = languageTools.ui(locale, "title")
        reportsButton.text = languageTools.ui(locale, "saved")
        settingsButton?.text = languageTools.ui(locale, "settings")
        listOfNotNull(microphone, reportsButton, languageButton, settingsButton)
            .forEach { it.isEnabled = enabled }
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
}
