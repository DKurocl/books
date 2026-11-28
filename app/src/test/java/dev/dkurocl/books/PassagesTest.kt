@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package dev.dkurocl.books

import android.content.Context
import android.net.Uri
import androidx.room.Room
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PassagesTest {
    @Test
    fun restoresAppearanceAndResetsPublisherTypography() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as BooksApp
        val chosen = ReadingAppearance(140, 170, 75, PageTheme.Paper, Typeface.Sans)
        app.writeAppearance(chosen)
        val restored = app.readAppearance()
        assertEquals(chosen, restored)
        val preferences = restored.preferences(systemDark = true)
        assertEquals(1.4, requireNotNull(preferences.fontSize), 0.001)
        assertEquals(false, preferences.publisherStyles)
        assertEquals(org.readium.r2.navigator.preferences.Theme.SEPIA, preferences.theme)
        app.writeAppearance(ReadingAppearance())
        assertNull(app.readAppearance().preferences(systemDark = false).lineHeight)
    }

    @Test
    fun updatesV1InPlaceAndKeepsBookmarksWithTheirBook() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val name = "upgrade-test.db"
        val schema = requireNotNull(javaClass.getResourceAsStream("/dev.dkurocl.books.BooksDatabase/1.json"))
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
            val book = schema.getJSONArray("entities").getJSONObject(0)
            db.execSQL(book.getString("createSql").replace("\${TABLE_NAME}", "books"))
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.execSQL("INSERT INTO books VALUES ('a','First','',1,2,'original location')")
            db.version = 1
        }
        val mark = Bookmark("a", "chapter two", "Chapter 2", 3)
        val upgraded = Room.databaseBuilder(context, BooksDatabase::class.java, name).build()
        try {
            val catalog = upgraded.catalog()
            assertEquals("original location", catalog.find("a")?.locator)
            catalog.saveBookmark(mark)
            catalog.saveBookmark(mark.copy(savedAt = 4))
            assertEquals(listOf(mark), catalog.bookmarks("a").first())
        } finally {
            upgraded.close()
        }
        val reopened = Room.databaseBuilder(context, BooksDatabase::class.java, name).build()
        try {
            val catalog = reopened.catalog()
            assertEquals(listOf(mark), catalog.bookmarks("a").first())
            catalog.add(Book("b", "Another", "", 4))
            val other = mark.copy(bookId = "b")
            catalog.saveBookmark(other)
            catalog.remove("a")
            assertTrue(catalog.bookmarks("a").first().isEmpty())
            assertEquals(listOf(other), catalog.bookmarks("b").first())
            catalog.removeBookmark(other)
            assertTrue(catalog.bookmarks("b").first().isEmpty())
        } finally {
            reopened.close()
        }
    }

    @Test
    fun findsUkrainianPassagesInReadingOrderWithRestorableLocations() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as BooksApp
        val file = File(app.cacheDir, "chapters.epub")
        file.writeBytes(requireNotNull(javaClass.getResourceAsStream("/two-chapters.epub")).use { it.readBytes() })
        val book = app.documents.import(Uri.fromFile(file))
        val epub = app.documents.open(app.documents.file(book.id))
        try {
            val results = epub.findPassages("перевірки").toList().flatten()
            assertEquals(epub.readingOrder.map { it.href.toString() }, results.map { it.href.toString() })
            assertTrue(epub.findPassages("відсутнє").toList().isEmpty())
            assertTrue(results.all { it.text.highlight == "перевірки" })
            val mark = bookmarkAt(book, results.last(), chaptersOf(epub))
            assertEquals(results.last(), Locator.fromJSON(JSONObject(mark.locator)))
            assertTrue(mark.label.contains("перевірки"))
        } finally {
            epub.close()
        }
    }
}
