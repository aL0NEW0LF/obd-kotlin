package io.github.al0new0lf.carscanner.ui

import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import java.util.Locale

/**
 * Text for the user, made where there is no Compose or Context (the state holder, the used-car
 * assessment) and put into words in the user's language only when shown. Being plain data, it can be
 * compared in tests and stays right when the language changes while it is on screen.
 *
 * Arguments are shown with `toString()`, never formatted for the locale, so numbers keep the digits
 * and `.` decimals of the gauges in every language; strings take every argument as `%1$s`, never
 * `%d`. An argument that is itself a [UiText] is put into words first.
 */
sealed interface UiText {
    data class Res(@param:StringRes val id: Int, val args: List<Any> = emptyList()) : UiText

    /** [count] picks the plural form; it is usually also the first argument. */
    data class Plural(@param:PluralsRes val id: Int, val count: Int, val args: List<Any>) : UiText

    /** Not ours to translate: from the car, the adapter, the OBD library or the system. */
    data class Raw(val text: String) : UiText

    /** Sentences in a row, or a list with [separator] (e.g. [R.string.list_separator]). */
    data class Joined(val parts: List<UiText>, val separator: UiText = Raw(" ")) : UiText
}

fun uiText(@StringRes id: Int, vararg args: Any): UiText = UiText.Res(id, args.toList())

/** Without [args], the count is the only argument. */
fun uiPlural(@PluralsRes id: Int, count: Int, vararg args: Any): UiText =
    UiText.Plural(id, count, if (args.isEmpty()) listOf(count) else args.toList())

fun rawText(text: String): UiText = UiText.Raw(text)

/** Where the words come from: the app's resources, or in unit tests the XML files themselves. */
interface StringSource {
    fun string(@StringRes id: Int): String
    fun quantityString(@PluralsRes id: Int, count: Int): String
}

class ResourceStrings(private val resources: Resources) : StringSource {
    override fun string(id: Int): String = resources.getString(id)
    override fun quantityString(id: Int, count: Int): String = resources.getQuantityString(id, count)
}

fun UiText.resolve(strings: StringSource): String = when (this) {
    is UiText.Res -> format(strings.string(id), args, strings)
    is UiText.Plural -> format(strings.quantityString(id, count), args, strings)
    is UiText.Raw -> text
    is UiText.Joined -> parts.joinToString(separator.resolve(strings)) { it.resolve(strings) }
}

fun UiText.resolve(resources: Resources): String = resolve(ResourceStrings(resources))

/** Put into words with the current resources; recomposed when the language changes. */
@Composable
@ReadOnlyComposable
fun UiText.asString(): String {
    LocalConfiguration.current
    return resolve(LocalResources.current)
}

// Like Resources.getString(id, args): no formatting without arguments, so a lone "%" stays as it is.
private fun format(pattern: String, args: List<Any>, strings: StringSource): String {
    if (args.isEmpty()) return pattern
    val words = args.map { if (it is UiText) it.resolve(strings) else it.toString() }
    return String.format(Locale.ROOT, pattern, *words.toTypedArray())
}
