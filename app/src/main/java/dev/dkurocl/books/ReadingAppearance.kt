package dev.dkurocl.books

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import org.readium.r2.navigator.epub.EpubPreferences
import org.readium.r2.navigator.preferences.FontFamily
import org.readium.r2.navigator.preferences.Theme
import org.readium.r2.shared.ExperimentalReadiumApi
import kotlin.math.roundToInt

private val Context.readingStore by preferencesDataStore("reading-appearance")
private val scaleKey = intPreferencesKey("scalePercent")
private val leadingKey = intPreferencesKey("lineHeightPercent")
private val marginsKey = intPreferencesKey("marginsPercent")
private val themeKey = stringPreferencesKey("theme")
private val fontKey = stringPreferencesKey("font")

internal enum class PageTheme { System, Light, Dark, Paper }
internal enum class Typeface { Original, Serif, Sans }

internal data class ReadingAppearance(
    val scale: Int = 100,
    val leading: Int? = null,
    val margins: Int = 100,
    val theme: PageTheme = PageTheme.System,
    val font: Typeface = Typeface.Original
) {
    @OptIn(ExperimentalReadiumApi::class)
    fun preferences(systemDark: Boolean) = EpubPreferences(
        fontSize = scale / 100.0,
        lineHeight = leading?.div(100.0),
        pageMargins = margins / 100.0,
        publisherStyles = if (leading != null || font != Typeface.Original) false else null,
        fontFamily = when (font) {
            Typeface.Original -> null
            Typeface.Serif -> FontFamily.SERIF
            Typeface.Sans -> FontFamily.SANS_SERIF
        },
        theme = when (theme) {
            PageTheme.System -> if (systemDark) Theme.DARK else Theme.LIGHT
            PageTheme.Light -> Theme.LIGHT
            PageTheme.Dark -> Theme.DARK
            PageTheme.Paper -> Theme.SEPIA
        }
    )
}

internal suspend fun Context.readAppearance(): ReadingAppearance {
    val p = readingStore.data.first()
    return ReadingAppearance(
        scale = (p[scaleKey] ?: 100).coerceIn(70, 200),
        leading = p[leadingKey]?.coerceIn(100, 200),
        margins = (p[marginsKey] ?: 100).coerceIn(50, 200),
        theme = PageTheme.entries.find { it.name == p[themeKey] } ?: PageTheme.System,
        font = Typeface.entries.find { it.name == p[fontKey] } ?: Typeface.Original
    )
}

internal suspend fun Context.writeAppearance(value: ReadingAppearance) {
    readingStore.edit { p ->
        p[scaleKey] = value.scale
        if (value.leading == null) p.remove(leadingKey) else p[leadingKey] = value.leading
        p[marginsKey] = value.margins
        p[themeKey] = value.theme.name
        p[fontKey] = value.font.name
    }
}

@Composable
internal fun AppearanceSheet(value: ReadingAppearance, change: (ReadingAppearance) -> Unit) {
    Column(Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState())
        .padding(start = 24.dp, end = 24.dp, bottom = 16.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PageTheme.entries.forEach {
                FilterChip(value.theme == it, { change(value.copy(theme = it)) }, { Text(it.name) })
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Typeface.entries.forEach {
                FilterChip(value.font == it, { change(value.copy(font = it)) }, { Text(it.name) })
            }
        }
        ReadingSlider("Text size", value.scale, "${value.scale}%", 70..200, 10) { change(value.copy(scale = it)) }
        ReadingSlider("Line spacing", value.leading ?: 120, value.leading?.let { "${it}%" } ?: "Original",
            100..200, 10) { change(value.copy(leading = it)) }
        ReadingSlider("Margins", value.margins, "${value.margins}%", 50..200, 25) { change(value.copy(margins = it)) }
        if (value != ReadingAppearance()) TextButton(onClick = { change(ReadingAppearance()) },
            modifier = Modifier.align(Alignment.End)) { Text("Reset") }
    }
}

@Composable
private fun ReadingSlider(label: String, value: Int, display: String, range: IntRange,
                          step: Int, change: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Text(display, style = MaterialTheme.typography.labelLarge)
    }
    Slider(value.toFloat(), onValueChange = {
        val snapped = range.first + ((it - range.first) / step).roundToInt() * step
        if (snapped != value) change(snapped)
    }, modifier = Modifier.semantics { contentDescription = label },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        steps = (range.last - range.first) / step - 1)
}
