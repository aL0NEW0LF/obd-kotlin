package io.github.al0new0lf.carscanner.ui

import io.github.al0new0lf.carscanner.R
import java.util.Locale

/** 75 -> "1:15", 3725 -> "1:02:05", with 0-9 digits in every language. */
fun formatDuration(totalSeconds: Long): String {
    val s = totalSeconds.coerceAtLeast(0)
    val hours = s / 3600
    val minutes = s % 3600 / 60
    val seconds = s % 60
    return if (hours > 0) {
        String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
    }
}

/** 1_234_567 -> "1.2 MB", 3_400 -> "4 kB": units of 1000 bytes like Android's settings, 0-9 digits. */
fun fileSize(bytes: Long): UiText = when {
    bytes < 1_000_000 -> uiText(R.string.settings_size_kb, (bytes + 999) / 1000)
    else -> uiText(R.string.settings_size_mb, String.format(Locale.ROOT, "%.1f", bytes / 1_000_000.0))
}

/**
 * [locale]'s name in its own language, as language pickers show them: "English", "Français",
 * "العربية". The country is added only when [all] has the language more than once (en-US and the
 * en-XA pseudo-locale of debug builds).
 */
fun languageName(locale: Locale, all: List<Locale>): String {
    val name = if (all.count { it.language == locale.language } > 1) {
        locale.getDisplayName(locale)
    } else {
        locale.getDisplayLanguage(locale)
    }
    return name.replaceFirstChar { it.titlecase(locale) }
}
