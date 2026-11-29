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
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun rebuildsCoverAfterCacheLossAndRemovesOnlyThePrivateCopy() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as BooksApp
        val source = File(app.cacheDir, "original.epub")
        source.writeBytes(requireNotNull(javaClass.getResourceAsStream("/illustrated.epub")).use { it.readBytes() })
        val book = app.documents.import(Uri.fromFile(source))
        val image = requireNotNull(app.documents.cover(book))
        assertTrue(maxOf(image.width, image.height) in 1..512)
        val cached = File(app.cacheDir, "book-covers/${book.id}.webp")
        assertTrue(cached.delete())
        val reopened = Documents(app)
        assertNotNull(reopened.cover(book))
        assertTrue(cached.exists())
        app.documents.remove(book.id)
        assertNull(app.catalog.find(book.id))
        assertFalse(app.documents.file(book.id).exists())
        assertFalse(cached.exists())
        assertNull(app.documents.cover(book))
        assertTrue(source.isFile)
        assertEquals(book.id, app.documents.import(Uri.fromFile(source)).id)
        // Simulate interruption after the deletion was committed but before unlinking the file.
        app.catalog.remove(book.id)
        app.documents.cleanUnusedFiles()
        assertFalse(app.documents.file(book.id).exists())
    }

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun chosenCoverSurvivesCacheLossAndRestoresEmbeddedArtwork() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as BooksApp
        val source = File(app.cacheDir, "selected.epub")
        val original = requireNotNull(javaClass.getResourceAsStream("/illustrated.epub")).use { it.readBytes() }
        source.writeBytes(original)
        val book = app.documents.import(Uri.fromFile(source))
        val embedded = requireNotNull(app.documents.cover(book))
        val chosen = android.graphics.Bitmap.createBitmap(37, 61, android.graphics.Bitmap.Config.ARGB_8888)
        app.documents.chooseCover(book.id, 42, chosen)
        assertEquals(42L, app.catalog.find(book.id)?.coverId)
        File(app.cacheDir, "book-covers").deleteRecursively()
        val documents = Documents(app)
        assertEquals(37, documents.cover(requireNotNull(app.catalog.find(book.id)))?.width)
        documents.restoreCover(book.id)
        assertNull(app.catalog.find(book.id)?.coverId)
        assertEquals(embedded.width, documents.cover(book)?.width)
        documents.chooseCover(book.id, 49, chosen)
        documents.remove(book.id)
        assertTrue(File(app.filesDir, "chosen-covers").list().orEmpty().isEmpty())
        assertArrayEquals(original, source.readBytes())
    }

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
            val contents = chaptersOf(epub)
            assertEquals(listOf("Один", "Два"), contents.map { it.title })
            assertEquals(epub.readingOrder.last().href, contents.last().link.href)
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
