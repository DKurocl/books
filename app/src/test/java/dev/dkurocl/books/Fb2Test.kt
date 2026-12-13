package dev.dkurocl.books

import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException
import java.nio.charset.Charset
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Fb2Test {
    private val png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8/5+hHgAHggJ/PchI7wAAAABJRU5ErkJggg=="

    private fun book(encoding: String = "UTF-8", title: String = "Тіні забутих предків") = """<?xml version="1.0" encoding="$encoding"?>
<FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
 <description><title-info>
  <genre>prose</genre>
  <author><first-name>Михайло</first-name><last-name>Коцюбинський</last-name></author>
  <book-title>$title</book-title>
  <coverpage><image l:href="#cover.png"/></coverpage>
  <lang>uk</lang>
 </title-info></description>
 <body>
  <title><p>$title</p></title>
  <epigraph><p>Епіграф &amp; більше</p><text-author>Автор</text-author></epigraph>
  <section id="s1">
   <title><p>Розділ перший</p></title>
   <p>Іван був дев’ятнадцятою дитиною<a l:href="#n1" type="note">1</a>, <emphasis>а</emphasis> <strong>Марічка</strong> &lt;співала&gt;.</p>
   <empty-line/>
   <poem><stanza><v>Ой, у лісі</v><v>на горі</v></stanza></poem>
   <section><title><p>Частина</p></title><p>Вкладений текст.</p><image l:href="#cover.png"/></section>
  </section>
  <section><p>Без назви, але з <a l:href="#s1">посиланням назад</a>.</p></section>
 </body>
 <body name="notes"><title><p>Примітки</p></title>
  <section id="n1"><title><p>1</p></title><p>Примітка до тексту.</p></section>
 </body>
 <binary id="cover.png" content-type="image/png">$png</binary>
</FictionBook>
"""

    private fun write(name: String, text: String, encoding: Charset = Charsets.UTF_8) =
        File(RuntimeEnvironment.getApplication().cacheDir, name).apply { writeBytes(text.toByteArray(encoding)) }

    private fun zipped(name: String, inner: File) = File(inner.parentFile, name).apply {
        ZipOutputStream(outputStream()).use { z -> z.putNextEntry(ZipEntry(inner.name)); z.write(inner.readBytes()); z.closeEntry() }
    }

    private fun xhtml(zip: ZipFile, name: String) = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        .newDocumentBuilder().parse(zip.getInputStream(requireNotNull(zip.getEntry(name)) { "$name missing" }))

    /**
     * The phone parses with Android's own DOM (harmony over KXmlParser), which Robolectric's android-all carries;
     * DocumentBuilderFactory.newInstance() here is the JVM's Xerces. Every conversion runs through both.
     */
    private fun parsers(): List<DocumentBuilderFactory> = listOf(
        Class.forName("org.apache.harmony.xml.parsers.DocumentBuilderFactoryImpl").getDeclaredConstructor().newInstance() as DocumentBuilderFactory,
        DocumentBuilderFactory.newInstance(),
    )

    /** Each parser's EPUB, after checking that both wrote the same entries with the same bytes. */
    private fun converted(source: File): File {
        val outputs = parsers().mapIndexed { i, parser -> File(source.parentFile, "${source.name}-$i.epub").also { Fb2.toEpub(source, it, parser) } }
        val contents = outputs.map { out -> ZipFile(out).use { zip -> zip.entries().asSequence().associate { it.name to zip.getInputStream(it).readBytes().decodeToString() } } }
        assertEquals(source.name, contents[0], contents[1])
        return outputs[0]
    }

    @Test
    fun aFictionBookBecomesAWellFormedEpubWithChaptersNotesAndCover() {
        val source = write("book.fb2", book())
        assertTrue(Fb2.detect(source))
        ZipFile(converted(source)).use { zip ->
            val first = zip.entries().nextElement()
            assertEquals("mimetype", first.name)
            assertEquals(ZipEntry.STORED, first.method)
            assertEquals("application/epub+zip", zip.getInputStream(first).readBytes().decodeToString())
            val opf = zip.getInputStream(zip.getEntry("OEBPS/content.opf")).readBytes().decodeToString()
            assertTrue(opf.contains("<dc:title>Тіні забутих предків</dc:title>"))
            assertTrue(opf.contains("<dc:creator>Михайло Коцюбинський</dc:creator>"))
            assertTrue(opf.contains("<dc:language>uk</dc:language>"))
            assertTrue(opf.contains("properties=\"cover-image\""))
            // Lead matter (the epigraph), one file per top-level section, then the notes, in that order.
            val spine = Regex("idref=\"([^\"]+)\"").findAll(opf.substringAfter("<spine>")).map { it.groupValues[1] }.toList()
            assertEquals(listOf("cover-page", "c0", "c1", "c2", "c3"), spine)
            for (name in listOf("OEBPS/nav.xhtml", "OEBPS/cover.xhtml", "OEBPS/chapter-0.xhtml", "OEBPS/chapter-1.xhtml", "OEBPS/chapter-2.xhtml", "OEBPS/notes-1.xhtml")) xhtml(zip, name)
            val one = zip.getInputStream(zip.getEntry("OEBPS/chapter-1.xhtml")).readBytes().decodeToString()
            assertTrue(one.contains("<h1>Розділ перший</h1>"))
            assertTrue(one.contains("<h2>Частина</h2>"))
            assertTrue(one.contains("<a href=\"notes-1.xhtml#n1\" epub:type=\"noteref\" class=\"note\" id=\"noteref-1\">1</a>"))
            // The note's number leads back to where it was referenced.
            val notes = zip.getInputStream(zip.getEntry("OEBPS/notes-1.xhtml")).readBytes().decodeToString()
            assertTrue(notes.contains("<h1>Примітки</h1>"))
            assertTrue(notes.contains("<section id=\"n1\"><h2><a href=\"chapter-1.xhtml#noteref-1\">1</a></h2><p>Примітка до тексту.</p></section>"))
            assertTrue(one.contains("<em>а</em> <strong>Марічка</strong> &lt;співала&gt;."))
            assertTrue(one.contains("<p class=\"verse\">Ой, у лісі</p>"))
            assertTrue(zip.getInputStream(zip.getEntry("OEBPS/chapter-2.xhtml")).readBytes().decodeToString().contains("<a href=\"chapter-1.xhtml#s1\">"))
            assertTrue(zip.getInputStream(zip.getEntry("OEBPS/chapter-0.xhtml")).readBytes().decodeToString().contains("Епіграф &amp; більше"))
            val nav = zip.getInputStream(zip.getEntry("OEBPS/nav.xhtml")).readBytes().decodeToString()
            assertTrue(nav.contains(">Розділ перший</a>") && nav.contains(">Chapter 2</a>") && nav.contains(">Примітки</a>"))
            assertArrayEquals(Base64.getDecoder().decode(png), zip.getInputStream(zip.getEntry("OEBPS/images/image-1.png")).readBytes())
        }
    }

    @Test
    fun windows1251Utf16AndZippedBooksReadTheSame() {
        val plain = write("cp.fb2", book("windows-1251", "Захар Беркут"), Charset.forName("windows-1251"))
        val packed = zipped("cp.fb2.zip", plain)
        val wide = write("wide.fb2", book("UTF-16", "Захар Беркут"), Charsets.UTF_16)
        for (source in listOf(plain, packed, wide)) {
            assertTrue(source.name, Fb2.detect(source))
            val opf = ZipFile(converted(source)).use { it.getInputStream(it.getEntry("OEBPS/content.opf")).readBytes().decodeToString() }
            assertTrue(source.name, opf.contains("<dc:title>Захар Беркут</dc:title>"))
        }
    }

    @Test
    fun otherFilesAreNotTakenForFictionBooks() {
        val text = write("notes.txt", "Just text")
        assertTrue(!Fb2.detect(text))
        for (parser in parsers()) {
            val failed = runCatching { Fb2.toEpub(text, File(text.parentFile, "x.epub"), parser) }.exceptionOrNull()
            assertTrue(parser.javaClass.name, failed is IOException)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun importingAFictionBookAddsItOnceWithItsTitleAuthorAndCover() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as BooksApp
        val source = write("Kotsiubynskyi.fb2", book())
        val book = app.documents.import(Uri.fromFile(source))
        assertEquals("Тіні забутих предків", book.title)
        assertEquals("Михайло Коцюбинський", book.author)
        assertTrue(app.documents.file(book.id).isFile)
        assertNotNull(app.documents.cover(book))
        assertEquals(book.id, app.documents.import(Uri.fromFile(source)).id)
        val packed = app.documents.import(Uri.fromFile(zipped("Kotsiubynskyi.fb2.zip", source)))
        assertNotEquals(book.id, packed.id)
        assertEquals(book.title, packed.title)
    }
}
