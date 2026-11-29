package dev.dkurocl.books

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily as ComposeFont
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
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
@OptIn(ExperimentalReadiumApi::class)
internal fun PageTheme.resolve(systemDark: Boolean): Theme = when (this) {
    PageTheme.System -> if (systemDark) Theme.DARK else Theme.LIGHT
    PageTheme.Light -> Theme.LIGHT
    PageTheme.Dark -> Theme.DARK
    PageTheme.Paper -> Theme.SEPIA
}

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
        theme = theme.resolve(systemDark)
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

@OptIn(ExperimentalReadiumApi::class)
@Composable
internal fun AppearanceSheet(value: ReadingAppearance, change: (ReadingAppearance) -> Unit) {
    var page by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().heightIn(max = 368.dp).verticalScroll(rememberScrollState())
        .padding(start = 24.dp, end = 24.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PrimaryTabRow(selectedTabIndex = if (page) 1 else 0,
            containerColor = Color.Transparent, divider = {}) {
            listOf("Text", "Page").forEachIndexed { index, title ->
                Tab(selected = page == (index == 1), onClick = { page = index == 1 },
                    text = { Text(title) })
            }
        }
        if (page) {
            Text("Page color", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PageTheme.entries.forEach { theme ->
                    val chosen = value.theme == theme
                    val swatch = theme.resolve(isSystemInDarkTheme())
                    Column(Modifier.clip(RoundedCornerShape(16.dp))
                        .selectable(selected = chosen, role = Role.RadioButton, onClick = { change(value.copy(theme = theme)) })
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val shape = RoundedCornerShape(8.dp, 12.dp, 12.dp, 8.dp)
                        Box(Modifier.size(width = 52.dp, height = 60.dp).border(if (chosen) 2.dp else 1.dp,
                            if (chosen) colors.primary else colors.outlineVariant, shape)
                            .padding(4.dp).clip(shape).background(Color(swatch.backgroundColor)),
                            contentAlignment = Alignment.Center) {
                            if (theme == PageTheme.System) {
                                Row(Modifier.fillMaxSize().clearAndSetSemantics { }) {
                                    for (sample in listOf(Theme.LIGHT, Theme.DARK)) {
                                        Box(Modifier.weight(1f).fillMaxHeight().background(Color(sample.backgroundColor)),
                                            contentAlignment = Alignment.Center) {
                                            Text("a", color = Color(sample.contentColor), fontFamily = ComposeFont.Serif)
                                        }
                                    }
                                }
                            } else Text("Aa", color = Color(swatch.contentColor), fontFamily = ComposeFont.Serif,
                                style = MaterialTheme.typography.titleMedium, modifier = Modifier.clearAndSetSemantics { })
                        }
                        Text(theme.name, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            ReadingSlider("Margins", value.margins, "${value.margins}%", 50..200, 25) { change(value.copy(margins = it)) }
        } else {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Typeface.entries.forEach { face ->
                    FilterChip(value.font == face, { change(value.copy(font = face)) }, {
                        Text(face.name, fontFamily = when (face) {
                            Typeface.Serif -> ComposeFont.Serif
                            Typeface.Sans -> ComposeFont.SansSerif
                            Typeface.Original -> null
                        })
                    })
                }
            }
            ReadingSlider("Text size", value.scale, "${value.scale}%", 70..200, 10) { change(value.copy(scale = it)) }
            ReadingSlider("Line spacing", value.leading ?: 120, value.leading?.let { "${it}%" } ?: "Original",
                100..200, 10) { change(value.copy(leading = it)) }
        }
    }
}

@Composable
private fun ReadingSlider(label: String, value: Int, display: String, range: IntRange,
                          step: Int, change: (Int) -> Unit) {
    Column {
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
}
