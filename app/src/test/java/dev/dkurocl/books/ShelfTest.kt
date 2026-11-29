package dev.dkurocl.books

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h892dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShelfTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun searchesAcrossTitleAndAuthorAndRequiresConfirmationToRemove() {
        val current = Book("one", "Лісова пісня", "Леся Українка", 100, openedAt = 120)
        val others = (1..99).map { Book("id$it", "Book $it", "Author", it.toLong()) }
        var opened: Book? = null
        var coverFor: Book? = null
        ui.setContent {
            var books by remember { mutableStateOf(listOf(current) + others) }
            BooksTheme {
                Shelf(books, false, {}, { opened = it }, { null }, { removed ->
                    books = books.filterNot { it.id == removed.id }
                }, { coverFor = it })
            }
        }
        ui.onNodeWithContentDescription("Options for Лісова пісня").performClick()
        ui.onNodeWithText("Find cover").performClick()
        assertEquals(current, coverFor)
        ui.onNodeWithContentDescription("Grid view").performClick()
        ui.onNodeWithContentDescription("List view").assertIsDisplayed().performClick()
        ui.onNodeWithText("Continue reading").performClick()
        assertEquals(current, opened)
        ui.onNode(hasScrollToIndexAction()).performScrollToIndex(50)
        ui.onNodeWithText("Book 50").assertIsDisplayed()
        ui.onNodeWithContentDescription("Search library").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("лісова УКРАЇНКА")
        ui.onNodeWithText(current.title).assertIsDisplayed()
        ui.onNodeWithContentDescription("Close search").performClick()
        ui.onNodeWithText("Book 50").assertIsDisplayed()
        ui.onNodeWithContentDescription("Search library").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("лісова")
        ui.onNodeWithContentDescription("Options for Лісова пісня").performClick()
        ui.onNodeWithText("Remove from library").performClick()
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText(current.title).assertIsDisplayed()
        ui.onNodeWithContentDescription("Options for Лісова пісня").performClick()
        ui.onNodeWithText("Remove from library").performClick()
        ui.onNodeWithText("Remove").performClick()
        ui.onNodeWithText("No matching books").assertIsDisplayed()
    }
}
