package dev.dkurocl.books

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import kotlinx.coroutines.flow.flowOf
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h892dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderPanelsTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun pageColorsAndTypographyKeepTheirSelectionsAcrossTabs() {
        val style = mutableStateOf(ReadingAppearance())
        ui.setContent {
            BooksTheme { AppearanceSheet(style.value) { style.value = it } }
        }
        ui.onNodeWithText("Serif").performClick()
        ui.onNodeWithText("Page", substring = false).performClick()
        ui.onNodeWithText("Paper").performClick()
        ui.onNodeWithText("Paper").assertIsSelected()
        ui.onNodeWithText("Text", substring = false).performClick()
        assertEquals(Typeface.Serif, style.value.font)
        assertEquals(PageTheme.Paper, style.value.theme)
        ui.onNodeWithText("Serif").assertIsSelected()
    }

    @Test
    fun showsMoreMatchesAndOpensTheSelectedPassage() {
        val hits = (1..41).map { index ->
            requireNotNull(Locator.fromJSON(JSONObject().apply {
                put("href", "chapter.xhtml")
                put("type", "application/xhtml+xml")
                put("text", JSONObject().put("highlight", "Уривок $index"))
            }))
        }
        var selected: Locator? = null
        ui.setContent {
            BooksTheme {
                Column {
                    SearchSheet(
                        find = { term -> flowOf(if (term == "Уривок") hits else emptyList()) },
                        select = { selected = it }
                    )
                }
            }
        }
        val field = ui.onNode(hasSetTextAction())
        field.performTextInput("Уривок")
        ui.mainClock.advanceTimeBy(500)
        ui.onNode(hasScrollToIndexAction()).performScrollToIndex(40)
        ui.onNodeWithText("More results").performClick()
        ui.onNode(hasScrollToIndexAction()).performScrollToIndex(40)
        ui.onNodeWithText("Уривок 41").performClick()
        assertEquals(hits.last(), selected)
        field.performTextReplacement("Інший")
        ui.mainClock.advanceTimeBy(500)
        ui.onNodeWithText("No matches").assertIsDisplayed()
        ui.onNodeWithText("Уривок 41").assertDoesNotExist()
    }
}
