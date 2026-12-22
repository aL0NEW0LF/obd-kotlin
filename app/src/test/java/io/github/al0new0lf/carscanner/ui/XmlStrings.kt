package io.github.al0new0lf.carscanner.ui

import io.github.al0new0lf.carscanner.R
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** One language's strings, read from the app's resource files: `values` or `values-<language>`. */
class XmlResources(val folder: String) {
    /** Strings by name, as Android shows them (quotes and escapes resolved). */
    val strings = mutableMapOf<String, String>()

    /** Plurals by name, then by quantity. */
    val plurals = mutableMapOf<String, Map<String, String>>()

    /** Strings marked translatable="false". */
    val untranslatable = mutableSetOf<String>()

    init {
        val dir = File(RES, folder)
        val files = dir.listFiles { file -> file.name.startsWith("strings") && file.extension == "xml" }.orEmpty()
        check(files.isNotEmpty()) { "No strings in $dir" }
        for (file in files.sortedBy { it.name }) {
            val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
            for (element in root.children()) {
                val name = element.getAttribute("name")
                when (element.tagName) {
                    "string" -> {
                        check(strings.put(name, aapt(element.textContent)) == null) { "$name twice in $folder" }
                        if (element.getAttribute("translatable") == "false") untranslatable += name
                    }
                    "plurals" -> {
                        val items = element.children().associate { it.getAttribute("quantity") to aapt(it.textContent) }
                        check(plurals.put(name, items) == null) { "$name twice in $folder" }
                    }
                }
            }
        }
    }

    private fun Element.children(): List<Element> =
        (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>()

    companion object {
        /** Unit tests run in the module's directory. */
        val RES = File("src/main/res")

        /** How aapt reads a string: outer whitespace trimmed and runs collapsed unless quoted, escapes resolved. */
        fun aapt(raw: String): String {
            val out = StringBuilder()
            var quoted = false
            var space = false
            var i = 0
            while (i < raw.length) {
                val c = raw[i]
                when {
                    c == '\\' && i + 1 < raw.length -> {
                        i++
                        when (val next = raw[i]) {
                            'n' -> out.append('\n')
                            't' -> out.append('\t')
                            'u' -> {
                                out.append(raw.substring(i + 1, i + 5).toInt(16).toChar())
                                i += 4
                            }
                            else -> out.append(next)
                        }
                        space = false
                    }
                    c == '"' -> quoted = !quoted
                    // Only ASCII whitespace: a no-break space is kept as it is.
                    !quoted && (c == ' ' || c == '\n' || c == '\r' || c == '\t') -> {
                        if (!space) out.append(' ')
                        space = true
                    }
                    else -> {
                        out.append(c)
                        space = false
                    }
                }
                i++
            }
            val trimmed = raw.trim()
            return if (trimmed.startsWith('"') && trimmed.endsWith('"')) out.toString() else out.toString().trim(' ')
        }
    }
}

/**
 * Puts [UiText] into words like the app does, from the XML files, so tests can check what the user
 * reads in each language without an Android device.
 */
class XmlStrings(language: String? = null) : StringSource {
    private val language = language ?: "en"
    val resources = XmlResources(if (language == null) "values" else "values-$language")
    private val defaults = if (language == null) resources else XmlResources("values")

    override fun string(id: Int): String {
        val name = STRING_NAMES.getValue(id)
        return resources.strings[name] ?: defaults.strings[name] ?: error("No string $name")
    }

    override fun quantityString(id: Int, count: Int): String {
        val name = PLURAL_NAMES.getValue(id)
        val forms = resources.plurals[name] ?: error("No plurals $name in ${resources.folder}")
        return forms[quantity(language, count)] ?: forms.getValue("other")
    }

    companion object {
        private val STRING_NAMES = R.string::class.java.fields.associate { it.getInt(null) to it.name }
        private val PLURAL_NAMES = R.plurals::class.java.fields.associate { it.getInt(null) to it.name }

        /** CLDR plural categories for whole numbers in the app's languages. */
        fun quantity(language: String, n: Int): String = when (language) {
            "ar" -> when {
                n == 0 -> "zero"
                n == 1 -> "one"
                n == 2 -> "two"
                n % 100 in 3..10 -> "few"
                n % 100 in 11..99 -> "many"
                else -> "other"
            }
            "fr" -> when {
                n == 0 || n == 1 -> "one"
                n != 0 && n % 1_000_000 == 0 -> "many"
                else -> "other"
            }
            else -> if (n == 1) "one" else "other"
        }
    }
}

/** English, the app's default language. */
val English = XmlStrings()

fun UiText.inEnglish(): String = resolve(English)
