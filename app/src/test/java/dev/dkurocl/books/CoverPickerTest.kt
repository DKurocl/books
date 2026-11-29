package dev.dkurocl.books

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.awaitCancellation
import java.util.concurrent.atomic.AtomicInteger
import java.io.IOException
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.robolectric.shadows.ShadowSystemClock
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
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun offersUniqueEditionCoversInTitleOrder() {
        val works = JSONArray("""[{"title":"Книга","cover_i":10},{"title":"Інша","cover_i":12}]""")
        val editions = JSONArray("""[{"title":"Book","covers":[13]},
            {"title":"Книга","covers":[-1,10,11],"publishers":["Друк"],"publish_date":"2024"}]""")
        val options = OnlineCovers.options(works, editions)
        assertEquals(listOf(10L, 11L, 13L, 12L), options.map { it.id })
        assertEquals("Друк · 2024", options[1].edition)
    }

    @Test fun reusesCompleteCatalogResultsAndRetriesPartialResponses() = runBlocking {
        val book = Book("id", "Лісова пісня", "Леся Українка", 0)
        var requests = 0
        var offline = true
        val catalog = CoverCatalog { url ->
            requests++
            if (url.encodedPath == "/search.json") {
                JSONObject("""{"docs":[{"key":"/works/OL1W","title":"Лісова пісня","cover_i":10}]}""")
            } else {
                if (offline) throw IOException("Offline")
                JSONObject("""{"entries":[{"title":"Лісова пісня","covers":[11]}]}""")
            }
        }
        assertEquals(1, catalog.search(book, book.coverQuery).size)
        offline = false
        assertEquals(2, catalog.search(book, book.coverQuery).size)
        assertEquals(4, requests)
        assertEquals(2, catalog.search(book, book.coverQuery).size)
        assertEquals(4, requests)
        ShadowSystemClock.advanceBy(Duration.ofMinutes(16))
        assertEquals(2, catalog.search(book, book.coverQuery).size)
        assertEquals(6, requests)
    }

    @Test fun stopsPendingLookupsInBackgroundAndKeepsCompletedPreviewsOnResume() {
        val book = Book("id", "Book", "Author", 0)
        val lookups = AtomicInteger()
        val images = AtomicInteger()
        val cancelled = AtomicInteger()
        val bitmap = Bitmap.createBitmap(8, 12, Bitmap.Config.ARGB_8888)
        suspend fun waitUntilStopped(): Nothing {
            try { awaitCancellation() } finally { cancelled.incrementAndGet() }
        }
        ui.setContent {
            BooksTheme {
                CoverPicker(book, { _, _ ->
                    if (lookups.incrementAndGet() == 1) waitUntilStopped()
                    listOf(CoverOption(17, "Edition", "2024"))
                }, {
                    if (images.incrementAndGet() == 1) waitUntilStopped()
                    bitmap
                }, {}, {})
            }
        }
        fun backgroundAndReturn() {
            ui.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            ui.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        }
        ui.waitUntil { lookups.get() == 1 }
        backgroundAndReturn()
        ui.waitUntil { images.get() == 1 }
        backgroundAndReturn()
        ui.onNodeWithText("Edition").assertIsEnabled()
        backgroundAndReturn()
        ui.onNodeWithText("Edition").assertIsEnabled()
        assertEquals(2, cancelled.get())
        assertEquals(2, lookups.get())
        assertEquals(2, images.get())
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
