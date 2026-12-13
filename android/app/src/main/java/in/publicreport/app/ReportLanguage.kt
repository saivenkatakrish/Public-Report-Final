package `in`.publicreport.app

import android.content.Context
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

internal class ReportLanguage(context: Context) {
    private val data = JSONObject(context.assets.open("report-language.json").bufferedReader().use { it.readText() })
    private val words = data.getJSONObject("words")
    private val categories = data.getJSONObject("categories")
    private val phones = data.getJSONObject("deviceMessages")
    private val potholes = data.getJSONObject("potholePrompts")
    private val interfaceText = data.getJSONObject("interfaceText")
    private val addressReview = data.getJSONObject("addressReview")

    fun supports(language: String) = words.has(language)

    fun prompt(language: String, key: String): String =
        (words.optJSONObject(language) ?: words.getJSONObject("en")).getString(key)

    fun deviceMessage(language: String, key: String): String =
        (phones.optJSONObject(language) ?: phones.getJSONObject("en")).getString(key)

    fun pothole(language: String, key: String): String =
        (potholes.optJSONObject(language) ?: potholes.getJSONObject("en")).getString(key)

    fun ui(language: String, key: String): String =
        (interfaceText.optJSONObject(language) ?: interfaceText.getJSONObject("en")).getString(key)

    fun address(language: String, key: String): String = addressReview.getJSONObject(language).getString(key)

    fun confirmsAddress(text: String, language: String): Boolean {
        val answer = normalize(text)
        return listOf("en", language).any { locale ->
            val words = addressReview.getJSONObject(locale).getJSONArray("yes")
            (0 until words.length()).any { normalize(words.getString(it)) == answer }
        }
    }

    fun matchesSpeech(left: String, right: String): Boolean {
        val first = normalize(left)
        val second = normalize(right)
        val minimum = minOf(first.length, second.length)
        return first == second || (minimum > 12 && minimum >= maxOf(first.length, second.length) * .7 &&
            (first.contains(second) || second.contains(first)))
    }

    fun typedLanguage(text: String): String = when {
        text.any { it in '\u0c00'..'\u0c7f' } -> "te"
        text.any { it in '\u0c80'..'\u0cff' } -> "kn"
        text.any { it in '\u0b80'..'\u0bff' } -> "ta"
        text.any { it in '\u0980'..'\u09ff' } -> "bn"
        text.any { it in '\u0900'..'\u097f' } -> if (marathi.containsMatchIn(text)) "mr" else "hi"
        else -> "en"
    }

    fun label(language: String, category: String): String {
        if (category.isEmpty()) return ""
        return categories.getJSONObject(category).getJSONObject("labels").getString(language)
    }

    private fun matchesCategory(normalized: String, category: String): Boolean {
        val padded = " $normalized "
        val terms = categories.getJSONObject(category).getJSONArray("terms")
        return (0 until terms.length()).any { index ->
            val term = terms.getString(index)
            if (english.matches(term)) padded.contains(" $term ") || padded.contains(" ${term}s ")
            else normalized.contains(term)
        }
    }

    fun isPotholeReport(text: String): Boolean {
        val words = normalize(text)
        if (nonReportPhrases.any { " $words ".contains(" ${normalize(it)} ") }) return false
        return matchesCategory(words, "pothole") || roadHole.containsMatchIn(words)
    }

    fun isVague(text: String): Boolean {
        val place = normalize(text)
        return place.length < 4 || vagueLocations.any { normalize(it) == place }
    }

    private fun normalize(text: String): String = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFKC)
        .replace(punctuation, " ").trim()

    private companion object {
        val english = Regex("[a-z ]+")
        val marathi = Regex("आहे|जवळ|पथदिव|खड्डा")
        val punctuation = Regex("[^\\p{L}\\p{M}\\p{N}]+")
        val roadHole = Regex("""\b(?:holes? (?:in|on) (?:the |this |our )?road|road has (?:a |some )?holes?)\b""")
        val nonReportPhrases = listOf(
            "what is a pothole", "what are potholes", "define pothole", "what does pothole mean",
            "no pothole", "no potholes", "not a pothole", "if there was a pothole", "what if there is a pothole",
            "గుంత అంటే ఏమిటి", "గుంత లేదు", "గుంత కాదు", "गड्ढा क्या है", "गड्ढा नहीं है",
            "ಗುಂಡಿ ಎಂದರೇನು", "ಗುಂಡಿ ಇಲ್ಲ", "பள்ளம் என்றால் என்ன", "பள்ளம் இல்லை",
            "खड्डा म्हणजे काय", "खड्डा नाही", "গর্ত মানে কী", "গর্ত নেই",
        )
        val vagueLocations = listOf(
            "here", "there", "near the market", "near the bus stop", "near my house",
            "మార్కెట్ దగ్గర", "బస్ స్టాప్ దగ్గర", "ఇక్కడ", "అక్కడ", "यहाँ", "वहाँ",
            "बाज़ार के पास", "बस स्टॉप के पास", "ಮಾರುಕಟ್ಟೆ ಬಳಿ", "சந்தை அருகில்",
            "बाजाराजवळ", "বাজারের কাছে",
        )
    }
}
