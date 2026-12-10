package `in`.publicreport.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.Chronometer
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

internal class ReportVoiceView(
    context: Context,
    private val languageTools: ReportLanguage,
    audioLevel: () -> Float,
    onMic: () -> Unit,
    onCancel: () -> Unit,
    onType: () -> Unit,
) : LinearLayout(context) {

    private val navy = Color.rgb(20, 45, 59)
    private val green = Color.rgb(23, 107, 87)
    private val muted = Color.rgb(66, 88, 92)
    private val border = Color.rgb(217, 224, 218)

    private val title = label(21, bold = true, ink = Color.WHITE)
    private val instruction = label(19, bold = true)
    private val microphone = MicrophoneButton(context).apply {
        setOnClickListener { onMic() }
    }
    private val waveform = Waveform(context, green, audioLevel)
    private val state = label(15, bold = true, ink = green)
    private val timer = Chronometer(context).apply {
        gravity = Gravity.CENTER
        typeface = Typeface.MONOSPACE
        textSize = 19f
        setTextColor(navy)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val transcriptTitle = label(14, bold = true)
    private val transcriptBody = label(16, ink = muted).apply {
        gravity = Gravity.START
        setTextIsSelectable(true)
    }
    private val detectedLanguage = label(14, bold = true, ink = green).apply {
        gravity = Gravity.START
    }
    private val recordButton = button("", green, Color.WHITE, null, onMic)
    private val cancelButton = button("", Color.WHITE, navy, green, onCancel)
    private val typeButton = button("", Color.WHITE, green, border, onType)
    private lateinit var titleBar: LinearLayout
    private lateinit var transcriptPanel: LinearLayout
    private var timerRunning = false

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL

        titleBar = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = surface(navy, 16, null)
        }
        title.gravity = Gravity.START
        titleBar.addView(title, LayoutParams(-1, -2))
        addView(titleBar, row(0))

        instruction.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        addView(instruction, row(22))

        microphone.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        microphone.stateListAnimator = null
        microphone.background = RippleDrawable(
            ColorStateList.valueOf(0x33FFFFFF),
            surface(green, 70, Color.rgb(187, 223, 208)),
            null,
        )
        addView(microphone, LayoutParams(dp(120), dp(120)).apply {
            topMargin = dp(18)
            gravity = Gravity.CENTER_HORIZONTAL
        })

        addView(waveform, LayoutParams(-1, dp(42)).apply { topMargin = dp(12) })
        addView(state, row(6))
        addView(timer, row(3))

        transcriptPanel = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(16), dp(13), dp(16), dp(13))
            background = surface(Color.WHITE, 14, border)
        }
        transcriptTitle.gravity = Gravity.START
        transcriptPanel.addView(transcriptTitle, row(0))
        transcriptPanel.addView(transcriptBody, row(5))
        transcriptPanel.addView(detectedLanguage, row(6))
        addView(transcriptPanel, row(16))

        val buttons = LinearLayout(context)
        buttons.addView(recordButton, LayoutParams(0, -2, 1f).apply {
            marginEnd = dp(8)
        })
        buttons.addView(cancelButton, LayoutParams(0, -2, 1f))
        addView(buttons, row(14))
        addView(typeButton, row(8))
    }

    fun bind(
        locale: String,
        titleText: String,
        prompt: String,
        recording: Boolean,
        processing: Boolean,
        inputEnabled: Boolean,
        transcript: String,
        languageName: String?,
        canType: Boolean,
        compact: Boolean = false,
        liveSession: Boolean = false,
        speaking: Boolean = false,
    ) {
        titleBar.visibility = if (compact) View.GONE else View.VISIBLE
        transcriptPanel.visibility = if (compact) View.GONE else View.VISIBLE
        title.text = titleText
        instruction.text = prompt
        state.text = when {
            speaking -> speakingText(locale)
            recording -> languageTools.prompt(locale, "listening")
            processing -> languageTools.prompt(locale, "processing")
            else -> ""
        }
        state.visibility = if (state.text.isEmpty()) View.GONE else View.VISIBLE
        state.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        waveform.setRecording(recording)

        if (recording && !timerRunning) {
            timer.base = SystemClock.elapsedRealtime()
            timer.start()
            timerRunning = true
        } else if (!recording && timerRunning) {
            timer.stop()
            timerRunning = false
        }
        timer.visibility = if (recording) View.VISIBLE else View.GONE

        transcriptTitle.text = if (locale == "en") {
            "Transcript"
        } else {
            languageTools.ui(locale, "heard")
        }
        transcriptBody.text = transcript.ifBlank {
            if (locale == "en" && liveSession) "Your words appear here." else if (locale == "en") "Appears after recording." else "—"
        }
        detectedLanguage.text = languageName.orEmpty()
        detectedLanguage.visibility = if (languageName == null) View.GONE else View.VISIBLE

        recordButton.text = if (recording || liveSession) {
            languageTools.ui(locale, "stop")
        } else {
            languageTools.ui(locale, "tap")
        }
        cancelButton.text = cancelText(locale)
        typeButton.text = languageTools.ui(locale, "type")
        microphone.isEnabled = inputEnabled
        recordButton.isEnabled = inputEnabled
        typeButton.isEnabled = inputEnabled
        typeButton.visibility = if (canType) View.VISIBLE else View.GONE
    }

    fun stopRecordingDisplay() {
        waveform.setRecording(false)
        if (timerRunning) {
            timer.stop()
            timerRunning = false
        }
        timer.visibility = View.GONE
    }

    override fun onDetachedFromWindow() {
        stopRecordingDisplay()
        super.onDetachedFromWindow()
    }

    private fun speakingText(locale: String) = when (locale) {
        "te" -> "మాట్లాడుతోంది…"
        "hi" -> "बोल रहा है…"
        "kn" -> "ಮಾತನಾಡುತ್ತಿದೆ…"
        "ta" -> "பேசுகிறது…"
        "mr" -> "बोलत आहे…"
        "bn" -> "কথা বলছে…"
        else -> "Speaking…"
    }

    private fun cancelText(locale: String) = when (locale) {
        "te" -> "రద్దు"
        "hi" -> "रद्द करें"
        "kn" -> "ರದ್ದುಮಾಡಿ"
        "ta" -> "ரத்து செய்"
        "mr" -> "रद्द करा"
        "bn" -> "বাতিল করুন"
        else -> "Cancel"
    }

    private fun row(top: Int) = LayoutParams(-1, -2).apply {
        topMargin = dp(top)
    }

    private fun label(size: Int, bold: Boolean = false, ink: Int = navy) =
        TextView(context).apply {
            gravity = Gravity.CENTER
            textSize = size.toFloat()
            setTextColor(ink)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun button(
        value: String,
        fill: Int,
        ink: Int,
        stroke: Int?,
        onClick: () -> Unit,
    ) = Button(context).apply {
        text = value
        isAllCaps = false
        textSize = 15f
        minHeight = dp(48)
        setPadding(dp(10), dp(8), dp(10), dp(8))
        setTextColor(ink)
        stateListAnimator = null
        background = RippleDrawable(
            ColorStateList.valueOf(0x33176B57),
            surface(fill, 14, stroke),
            null,
        )
        setOnClickListener { onClick() }
    }

    private fun surface(fill: Int, radius: Int, stroke: Int?) =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radius).toFloat()
            stroke?.let { setStroke(dp(1), it) }
        }

    private fun dp(value: Int) =
        (value * resources.displayMetrics.density).roundToInt()

    private class MicrophoneButton(context: Context) : ImageButton(context) {
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeWidth = 1.8f
            strokeCap = Paint.Cap.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val unit = minOf(width, height) / 54f
            val saved = canvas.save()
            canvas.translate(width / 2f - 12f * unit, height / 2f - 12f * unit)
            canvas.scale(unit, unit)

            ink.style = Paint.Style.FILL
            canvas.drawRoundRect(9f, 2f, 15f, 14f, 3f, 3f, ink)
            ink.style = Paint.Style.STROKE
            canvas.drawArc(5f, 4f, 19f, 18f, 0f, 180f, false, ink)
            canvas.drawLine(12f, 18f, 12f, 22f, ink)
            canvas.drawLine(8f, 22f, 16f, 22f, ink)
            canvas.restoreToCount(saved)
        }
    }

    private class Waveform(
        context: Context,
        color: Int,
        private val audioLevel: () -> Float,
    ) : View(context) {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        private val history = FloatArray(25)
        private var recording = false

        init {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        fun setRecording(value: Boolean) {
            if (recording == value) return
            recording = value
            if (!recording) history.fill(0f)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (recording) {
                for (index in 0 until history.lastIndex) {
                    history[index] = history[index + 1]
                }
                history[history.lastIndex] = audioLevel().coerceIn(0f, 1f)
            }

            val spacing = width * 0.76f / history.size
            val left = width * 0.12f
            val center = height / 2f
            val barWidth = spacing * 0.22f
            paint.alpha = if (recording) 255 else 85

            history.forEachIndexed { index, level ->
                val x = left + spacing * (index + 0.5f)
                val half = height * (0.045f + level * 0.37f)
                canvas.drawRoundRect(
                    x - barWidth, center - half, x + barWidth, center + half,
                    barWidth, barWidth, paint,
                )
            }

            if (recording && isShown) postInvalidateDelayed(100)
        }
    }
}