package dev.dkurocl.books

import android.content.Context
import androidx.room.Room
import org.json.JSONObject
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h892dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MangaTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val app get() = RuntimeEnvironment.getApplication() as BooksApp
    private fun volume(vararg names: String): File {
        val picture = Bitmap.createBitmap(112, 160, Bitmap.Config.ARGB_8888)
        val stream = ByteArrayOutputStream()
        picture.compress(Bitmap.CompressFormat.PNG, 100, stream)
        val source = File(app.cacheDir, "Test volume.cbz")
        ZipOutputStream(source.outputStream()).use { zip ->
            names.forEach { name ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(stream.toByteArray())
                zip.closeEntry()
            }
        }
        return source
    }

    @Test fun importsOrdersResumesAndRemovesVolumeWithoutChangingOriginal() = runBlocking {
        val source = volume("ch2/10.png", "ch2/02.png", "__MACOSX/junk.png", "ch1/1.png", "ComicInfo.xml", ".hidden.png")
        val book = app.documents.import(Uri.fromFile(source))
        assertTrue(book.manga)
        assertEquals("Test volume", book.title)
        assertEquals(book.id, app.documents.import(Uri.fromFile(source)).id)
        val stored = app.documents.file(book.id, true)
        MangaVolume.open(stored).use { archive ->
            assertEquals(listOf("ch1/1.png", "ch2/02.png", "ch2/10.png"), archive.pages.map { it.name })
            assertNotNull(archive.image(2, 2048))
            assertTrue(requireNotNull(archive.image(0, 80)).height <= 80)
        }
        assertNotNull(app.documents.cover(book))
        app.catalog.savePosition(book.id, mangaPosition(2, 3))
        val reopened = requireNotNull(app.catalog.find(book.id))
        assertEquals(2, mangaPage(reopened.locator, 3))
        app.documents.cleanUnusedFiles()
        assertTrue(stored.exists())
        app.documents.remove(book.id)
        assertFalse(stored.exists())
        assertTrue(source.exists())
    }

    @Test fun upgradingTheReleaseDatabasePreservesEpubProgressAndChosenCover() = runBlocking {
        val name = "manga-upgrade.db"
        val schema = requireNotNull(javaClass.getResourceAsStream("/dev.dkurocl.books.BooksDatabase/3.json"))
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
        app.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.execSQL("INSERT INTO books(id,title,author,importedAt,openedAt,locator,coverId) VALUES ('old','Book','Author',1,2,'saved',42)")
            db.version = 3
        }
        val upgraded = Room.databaseBuilder(app, BooksDatabase::class.java, name).build()
        try {
            val book = requireNotNull(upgraded.catalog().find("old"))
            assertFalse(book.manga)
            assertEquals("saved", book.locator)
            assertEquals(42L, book.coverId)
        } finally {
            upgraded.close()
        }
    }

    @Test fun rejectsArchivesWithoutPages() = runBlocking {
        val source = volume("ComicInfo.xml", "__MACOSX/001.png")
        try {
            app.documents.import(Uri.fromFile(source))
            fail("Image-free archive was accepted")
        } catch (_: IOException) {
            assertTrue(app.catalog.coverKeys().isEmpty())
        }
    }

    @Test fun rtlSwipesDisplayAndSaveTheNextPageAndDirectionCanBeSwitched() {
        MangaVolume.open(volume("3.png", "1.png", "2.png")).use { archive ->
            val book = Book("test", "Test volume", "", 0L, locator = mangaPosition(1, 3), manga = true)
            var location: String? = null
            ui.setContent {
                var rtl by remember { mutableStateOf(true) }
                BooksTheme { MangaReader(book, archive, rtl, { rtl = it }, { location = it }, {}, {}) }
            }
            ui.onNodeWithText("Page 2 of 3").assertIsDisplayed()
            ui.waitUntil(5000) { ui.onAllNodesWithContentDescription("Page 2").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithContentDescription("Page 2").performTouchInput { swipeRight() }
            ui.onNodeWithText("Page 3 of 3").assertIsDisplayed()
            ui.runOnIdle { assertEquals(2, mangaPage(location, 3)) }
            ui.onNodeWithText("Right to left").performClick()
            ui.onNodeWithText("Left to right").assertIsDisplayed()
            ui.waitUntil(5000) { ui.onAllNodesWithContentDescription("Page 3").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithContentDescription("Page 3").performTouchInput { swipeRight() }
            ui.onNodeWithText("Page 2 of 3").assertIsDisplayed()
        }
    }
}
