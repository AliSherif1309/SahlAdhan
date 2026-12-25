package com.sahl.adhan

import android.content.Context

/**
 * Shared helper for displaying digits in Eastern Arabic-Indic (٠..٩) or Western (0..9) style.
 * Never use for internal storage, ISO dates, numeric calculations, or ContentProvider numeric columns.
 */
object NumeralFormatter {
    const val STYLE_ARABIC = "ar"
    const val STYLE_WESTERN = "en"

    private const val EASTERN_DIGITS = "٠١٢٣٤٥٦٧٨٩"

    /**
     * Converts ASCII digits '0'..'9' to Eastern Arabic-Indic digits '٠'..'٩' when [useArabicIndic] is true,
     * and converts Eastern Arabic-Indic digits back to ASCII '0'..'9' when false (idempotent & safe).
     */
    fun formatDigits(text: String, useArabicIndic: Boolean): String {
        if (text.isEmpty()) return text
        val sb = StringBuilder(text.length)
        for (ch in text) {
            sb.append(
                when {
                    useArabicIndic && ch in '0'..'9' -> EASTERN_DIGITS[ch - '0']
                    !useArabicIndic && ch in '٠'..'٩' -> ('0' + (ch - '٠'))
                    else -> ch
                }
            )
        }
        return sb.toString()
    }

    /** Formats digits according to the user's Numeral Style preference (or language default if unset). */
    fun format(ctx: Context, text: String): String =
        formatDigits(text, Prefs(ctx).useArabicNumerals)

    /** Resolves effective Arabic-Indic preference: explicit override if saved, else Arabic lang -> true, English -> false. */
    fun resolveArabicIndic(storedPref: String?, effectiveLang: String): Boolean = when (storedPref) {
        STYLE_ARABIC -> true
        STYLE_WESTERN -> false
        else -> effectiveLang == "ar"
    }

    /** Round-trip helper to normalize any Eastern Arabic-Indic digits back to ASCII '0'..'9'. */
    fun toAsciiDigits(text: String): String = formatDigits(text, false)
}
