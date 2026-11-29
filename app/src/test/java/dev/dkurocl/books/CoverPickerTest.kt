package dev.dkurocl.books

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h892dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoverPickerTest {
    @get:Rule val ui = createComposeRule()

    @Test fun offersUniqueEditionCoversInTitleOrder() {
        val works = JSONArray("""[{"title":"Книга","cover_i":10},{"title":"Інша","cover_i":12}]""")
        val editions = JSONArray("""[{"title":"Book","covers":[13]},
            {"title":"Книга","covers":[-1,10,11],"publishers":["Друк"],"publish_date":"2024"}]""")
        val options = OnlineCovers.options(works, editions)
        assertEquals(listOf(10L, 11L, 13L, 12L), options.map { it.id })
        assertEquals("Друк · 2024", options[1].edition)
    }

    @Test fun searchesOnOpenAndAppliesOnlyTheConfirmedCover() {
        val book = Book("id", "Лісова пісня", "Леся Українка", 0)
        val bitmap = Bitmap.createBitmap(40, 60, Bitmap.Config.ARGB_8888)
        val queries = mutableListOf<String>()
        var applied: Long? = null
        var closed = false
        ui.setContent {
            BooksTheme {
                CoverPicker(book, { _, query ->
                    queries.add(query)
                    if (query == book.coverQuery) emptyList() else listOf(CoverOption(17L, "Edition", "2024"))
                }, { bitmap }, { applied = it }, { closed = true })
            }
        }
        ui.onNodeWithText("No covers found. Try another title or author.").assertIsDisplayed()
        assertEquals(listOf("Лісова пісня Леся Українка"), queries)
        ui.onNode(hasSetTextAction()).performTextReplacement("Forest Song")
        ui.onNodeWithContentDescription("Search covers").performClick()
        ui.onNodeWithText("Use cover").assertIsNotEnabled()
        ui.onNodeWithText("Edition").performClick()
        assertNull(applied)
        ui.onNodeWithText("Use cover").performClick()
        ui.runOnIdle { assertEquals(17L, applied); assertTrue(closed) }
    }
}
