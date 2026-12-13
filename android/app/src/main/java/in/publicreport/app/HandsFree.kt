package `in`.publicreport.app

import android.content.Context
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

internal class HandsFree(context: Context) {
    private val copy = context.assets.open("hands-free.json").bufferedReader().use { JSONObject(it.readText()) }

    fun text(locale: String, key: String): String =
        (copy.optJSONObject(locale) ?: copy.getJSONObject("en")).getString(key)

    fun matches(heard: String, locale: String, command: String): Boolean {
        val answer = normalize(heard)
        return listOf(locale, "en").any { code ->
            val phrases = (copy.optJSONObject(code) ?: copy.getJSONObject("en")).getJSONArray(command)
            (0 until phrases.length()).any { normalize(phrases.getString(it)) == answer }
        }
    }

    private fun normalize(value: String) = Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFKC)
        .replace(separator, " ").trim()

    private companion object {
        val separator = Regex("[^\\p{L}\\p{M}\\p{N}]+")
    }
}
