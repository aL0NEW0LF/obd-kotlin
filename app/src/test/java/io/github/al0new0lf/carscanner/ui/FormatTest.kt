package io.github.al0new0lf.carscanner.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class FormatTest {

    @Test
    fun fileSizesUseThousandsAndPlainDigits() {
        assertEquals("0 kB", fileSize(0).inEnglish())
        assertEquals("1 kB", fileSize(1).inEnglish())
        assertEquals("4 kB", fileSize(3_400).inEnglish())
        assertEquals("1.2 MB", fileSize(1_234_567).inEnglish())
        assertEquals("1.2 ميغابايت", fileSize(1_234_567).resolve(XmlStrings("ar")))
    }

    @Test
    fun languagesAreNamedInTheirOwnLanguage() {
        val app = listOf(Locale.forLanguageTag("en-US"), Locale.FRENCH, Locale.forLanguageTag("ar"))
        assertEquals("English", languageName(app[0], app))
        assertEquals("Français", languageName(app[1], app))
        assertEquals("العربية", languageName(app[2], app))
        // A debug build also lists the en-XA pseudo-locale: the two English entries need telling apart.
        val debug = app + Locale.forLanguageTag("en-XA")
        assertEquals("English (United States)", languageName(app[0], debug))
    }
}
