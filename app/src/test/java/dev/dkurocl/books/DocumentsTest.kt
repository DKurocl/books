package dev.dkurocl.books

import android.net.Uri
import androidx.room.Room
import org.json.JSONObject
import org.readium.r2.shared.publication.Locator
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DocumentsTest {
    @Test
    fun importsOnceAndReadsPrivateCopyAfterOriginalIsRemoved() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as BooksApp
        val source = File(app.cacheDir, "first.epub")
        source.writeBytes(requireNotNull(javaClass.getResourceAsStream("/two-chapters.epub")).use { it.readBytes() })
        val first = app.documents.import(Uri.fromFile(source))
        assertEquals("Дві глави", first.title)
        assertEquals("Автор", first.author)
        val renamed = File(app.cacheDir, "renamed.epub")
        assertTrue(source.renameTo(renamed))
        assertEquals(first.id, app.documents.import(Uri.fromFile(renamed)).id)
        assertTrue(renamed.delete())
        val epub = app.documents.open(app.documents.file(first.id))
        try {
            assertEquals(2, epub.readingOrder.size)
            val chapter = requireNotNull(epub.locatorFromLink(epub.readingOrder.last()))
            app.catalog.savePosition(first.id, chapter.toJSON().toString())
            val reopened = Room.databaseBuilder(app, BooksDatabase::class.java, "books.db").build()
            try {
                val stored = requireNotNull(reopened.catalog().find(first.id)?.locator)
                assertEquals(chapter.href, Locator.fromJSON(JSONObject(stored))?.href)
            } finally {
                reopened.close()
            }
        } finally {
            epub.close()
        }
        source.writeText("not a book")
        try {
            app.documents.import(Uri.fromFile(source))
            fail("Invalid file was accepted")
        } catch (_: IOException) {
            assertEquals(listOf(first.id), app.catalog.observe().first().map { it.id })
        }
    }
}
