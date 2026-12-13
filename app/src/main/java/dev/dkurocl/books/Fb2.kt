package dev.dkurocl.books

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Base64
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * FictionBook 2 (.fb2, or a zip holding one .fb2) becomes an EPUB 3 on import, so the reader, covers,
 * search and saved positions work exactly as for any EPUB. Sections become chapters, nested sections
 * headings inside them, notes their own file with working links, binaries images, the cover page the cover.
 */
internal object Fb2 {
    private const val XHTML = "http://www.w3.org/1999/xhtml"

    /** Whether [file] is a FictionBook: XML whose root is FictionBook, or a zip with an .fb2 and no EPUB container. */
    fun detect(file: File): Boolean {
        val head = file.inputStream().use { it.readNBytes(4096) }
        if (head.size >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) {
            return runCatching { ZipFile(file).use { zip -> zip.getEntry("META-INF/container.xml") == null && fb2Entry(zip) != null } }.getOrDefault(false)
        }
        // A UTF-16 book opens with a byte order mark; every other encoding spells the root name in ASCII bytes.
        val utf16 = head.size >= 2 && (head[0] == 0xFF.toByte() && head[1] == 0xFE.toByte() || head[0] == 0xFE.toByte() && head[1] == 0xFF.toByte())
        return String(head, if (utf16) Charsets.UTF_16 else Charsets.ISO_8859_1).contains("<FictionBook")
    }

    /**
     * Writes [source] as an EPUB to [target]. Throws [IOException] when it is not a readable FictionBook.
     * [parsers] is Android's own DOM on the phone; tests pass the JVM's as well, so both are known to agree.
     */
    fun toEpub(source: File, target: File, parsers: DocumentBuilderFactory = DocumentBuilderFactory.newInstance()) {
        val document = runCatching {
            if (source.inputStream().use { it.read() } == 'P'.code) ZipFile(source).use { zip ->
                val entry = fb2Entry(zip) ?: throw IOException("No FB2 in this archive")
                zip.getInputStream(entry).use { parse(it, parsers) }
            } else source.inputStream().use { parse(it, parsers) }
        }.getOrElse { throw IOException("Invalid FB2", it) }
        val root = document.documentElement
        if (root.localName != "FictionBook") throw IOException("Invalid FB2")
        Book(root).write(target)
    }

    private fun fb2Entry(zip: ZipFile): ZipEntry? = zip.entries().asSequence().firstOrNull { !it.isDirectory && it.name.lowercase().endsWith(".fb2") }

    private fun parse(input: InputStream, parsers: DocumentBuilderFactory) = parsers.apply {
        isNamespaceAware = true
        isExpandEntityReferences = false
        // No document type, no external entities: a book file must not reach outside itself.
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
    }.newDocumentBuilder().parse(input)

    private fun Element.children(name: String? = null): List<Element> {
        val out = ArrayList<Element>()
        var node = firstChild
        while (node != null) {
            if (node is Element && (name == null || node.localName == name)) out += node
            node = node.nextSibling
        }
        return out
    }

    private fun Element.child(name: String) = children(name).firstOrNull()
    private fun Element.text() = textContent.replace(Regex("\\s+"), " ").trim()

    /** The link target of an FB2 element, whatever prefix the book gave the XLink namespace. */
    private fun Element.href(): String? {
        val attributes = attributes
        for (i in 0 until attributes.length) {
            val a = attributes.item(i)
            if (a.localName == "href" || a.nodeName.endsWith(":href") || a.nodeName == "href") return a.nodeValue
        }
        return null
    }

    private fun escape(text: String) = buildString(text.length) {
        for (c in text) when (c) {
            '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;"); '"' -> append("&quot;")
            else -> if (c.code >= 0x20 || c == '\n' || c == '\t') append(c)
        }
    }

    private class Image(val file: String, val type: String, val bytes: ByteArray)
    private class Chapter(val file: String, val title: String, val body: String)
    private class Part(val file: String, val nodes: List<Element>, val title: String, val headed: Boolean)

    private class Book(val root: Element) {
        val info = root.child("description")?.child("title-info")
        val title = info?.child("book-title")?.text()?.takeIf { it.isNotEmpty() } ?: "Untitled"
        val authors = info?.children("author").orEmpty().mapNotNull { a ->
            listOf("first-name", "middle-name", "last-name").mapNotNull { a.child(it)?.text()?.takeIf(String::isNotEmpty) }
                .joinToString(" ").ifEmpty { a.child("nickname")?.text() }?.takeIf { it.isNotEmpty() }
        }
        val language = info?.child("lang")?.text()?.takeIf { it.matches(Regex("[A-Za-z]{2,3}(-[A-Za-z0-9]+)*")) } ?: "und"
        val images: Map<String, Image> = root.children("binary").mapIndexedNotNull { i, b ->
            val id = b.getAttribute("id").takeIf { it.isNotEmpty() } ?: return@mapIndexedNotNull null
            val type = b.getAttribute("content-type").ifEmpty { "image/jpeg" }
            val extension = when (type) { "image/png" -> "png"; "image/gif" -> "gif"; "image/webp" -> "webp"; else -> "jpg" }
            val bytes = runCatching { Base64.getMimeDecoder().decode(b.textContent.trim()) }.getOrNull() ?: return@mapIndexedNotNull null
            id to Image("images/image-${i + 1}.$extension", type, bytes)
        }.toMap()
        val cover = info?.child("coverpage")?.child("image")?.href()?.removePrefix("#")?.let(images::get)
        val bodies = root.children("body")
        val main = bodies.firstOrNull { it.getAttribute("name").isEmpty() } ?: bodies.firstOrNull()
        val notes = bodies.filter { it !== main }

        /** Every element id and the chapter file it ends up in, so links and notes work across files. */
        val homes = HashMap<String, String>()

        /** Where each note is first referenced, so the note's number leads back to the text (notes are written last). */
        private val backlinks = HashMap<String, String>()
        private var references = 0

        /** The chapter files in reading order: lead matter, one per top-level section, then each notes body. */
        val parts: List<Part> = buildList {
            val body = main
            if (body != null) {
                val sections = body.children("section")
                if (sections.isEmpty()) add(Part("chapter-1.xhtml", body.children(), title, headed = false))
                else {
                    // The body's own title repeats the book's name; what else comes before the first section opens the book.
                    val lead = body.children().takeWhile { it.localName != "section" }.filter { it.localName != "title" }
                    if (lead.isNotEmpty()) add(Part("chapter-0.xhtml", lead, title, headed = false))
                    sections.forEachIndexed { i, s ->
                        add(Part("chapter-${i + 1}.xhtml", listOf(s), s.child("title")?.text()?.takeIf(String::isNotEmpty) ?: "Chapter ${i + 1}", headed = true))
                    }
                }
            }
            notes.forEachIndexed { i, n ->
                add(Part("notes-${i + 1}.xhtml", n.children(), n.child("title")?.text()?.takeIf(String::isNotEmpty) ?: "Notes", headed = false))
            }
        }

        init {
            for (part in parts) for (node in part.nodes) mark(node, part.file)
        }

        private fun mark(element: Element, file: String) {
            element.getAttribute("id").takeIf { it.isNotEmpty() }?.let { homes.putIfAbsent(it, file) }
            for (child in element.children()) mark(child, file)
        }

        fun write(target: File) {
            val chapters = parts.map { part ->
                val out = StringBuilder()
                // A part's own title is its main heading; in a headed part the section's title is.
                for (node in part.nodes) block(node, part.file, if (part.headed || node.localName == "title") 1 else 2, out)
                Chapter(part.file, part.title, out.toString())
            }
            val identifier = "urn:uuid:" + UUID.nameUUIDFromBytes((title + "\u0000" + authors.joinToString() + "\u0000" + chapters.joinToString("") { it.body }).toByteArray())
            ZipOutputStream(target.outputStream().buffered()).use { zip ->
                val mimetype = "application/epub+zip".toByteArray()
                zip.putNextEntry(ZipEntry("mimetype").apply {
                    method = ZipEntry.STORED; size = mimetype.size.toLong(); compressedSize = size
                    crc = CRC32().apply { update(mimetype) }.value
                })
                zip.write(mimetype); zip.closeEntry()
                fun put(name: String, bytes: ByteArray) { zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() }
                fun put(name: String, text: String) = put(name, text.toByteArray())
                put("META-INF/container.xml", """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>
""")
                put("OEBPS/style.css", STYLE)
                for (image in images.values) put("OEBPS/${image.file}", image.bytes)
                if (cover != null) put("OEBPS/cover.xhtml", page("Cover", "<div class=\"cover\"><img src=\"${cover.file}\" alt=\"${escape(title)}\"/></div>"))
                for (c in chapters) put("OEBPS/${c.file}", page(c.title, c.body))
                put("OEBPS/nav.xhtml", page("Contents", "<nav epub:type=\"toc\" id=\"toc\"><h1>Contents</h1><ol>" +
                    chapters.joinToString("") { "<li><a href=\"${it.file}\">${escape(it.title)}</a></li>" } + "</ol></nav>"))
                put("OEBPS/content.opf", buildString {
                    append("""<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id" xml:lang="${escape(language)}"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/">""")
                    append("<dc:identifier id=\"id\">$identifier</dc:identifier><dc:title>${escape(title)}</dc:title><dc:language>${escape(language)}</dc:language>")
                    for (a in authors) append("<dc:creator>${escape(a)}</dc:creator>")
                    append("<meta property=\"dcterms:modified\">2000-01-01T00:00:00Z</meta></metadata><manifest>")
                    append("<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>")
                    append("<item id=\"css\" href=\"style.css\" media-type=\"text/css\"/>")
                    if (cover != null) append("<item id=\"cover-page\" href=\"cover.xhtml\" media-type=\"application/xhtml+xml\"/>")
                    images.values.forEachIndexed { i, image ->
                        append("<item id=\"img$i\" href=\"${image.file}\" media-type=\"${escape(image.type)}\"${if (image === cover) " properties=\"cover-image\"" else ""}/>")
                    }
                    chapters.forEachIndexed { i, c -> append("<item id=\"c$i\" href=\"${c.file}\" media-type=\"application/xhtml+xml\"/>") }
                    append("</manifest><spine>")
                    if (cover != null) append("<itemref idref=\"cover-page\"/>")
                    chapters.indices.forEach { append("<itemref idref=\"c$it\"/>") }
                    append("</spine></package>\n")
                })
            }
        }

        private fun page(name: String, body: String) = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE html>
<html xmlns="$XHTML" xmlns:epub="http://www.idpf.org/2007/ops" xml:lang="${escape(language)}" lang="${escape(language)}"><head><meta charset="UTF-8"/><title>${escape(name)}</title><link rel="stylesheet" href="style.css" type="text/css"/></head><body>$body</body></html>
"""

        private fun id(e: Element) = e.getAttribute("id").takeIf { it.isNotEmpty() }?.let { " id=\"${escape(it)}\"" }.orEmpty()

        private fun link(href: String, file: String): String {
            if (!href.startsWith("#")) return href
            val home = homes[href.removePrefix("#")] ?: return href
            return if (home == file) href else home + href
        }

        private fun block(e: Element, file: String, level: Int, out: StringBuilder) {
            when (e.localName) {
                "section" -> {
                    out.append("<section").append(id(e)).append('>')
                    val back = backlinks[e.getAttribute("id")]
                    for (c in e.children()) {
                        if (back != null && c.localName == "title") {
                            val h = level.coerceIn(1, 6)
                            out.append("<h$h").append(id(c)).append("><a href=\"").append(escape(back)).append("\">").append(escape(c.text())).append("</a></h$h>")
                        } else block(c, file, if (c.localName == "section") level + 1 else level, out)
                    }
                    if (back != null && e.child("title") == null) out.append("<p class=\"back\"><a href=\"").append(escape(back)).append("\">↩</a></p>")
                    out.append("</section>")
                }
                "title" -> {
                    val h = level.coerceIn(1, 6)
                    out.append("<h$h").append(id(e)).append('>')
                    e.children("p").forEachIndexed { i, p -> if (i > 0) out.append("<br/>"); inline(p, file, out) }
                    out.append("</h$h>")
                }
                "subtitle" -> { out.append("<p class=\"subtitle\"").append(id(e)).append('>'); inline(e, file, out); out.append("</p>") }
                "p" -> { out.append("<p").append(id(e)).append('>'); inline(e, file, out); out.append("</p>") }
                "v" -> { out.append("<p class=\"verse\"").append(id(e)).append('>'); inline(e, file, out); out.append("</p>") }
                "text-author" -> { out.append("<p class=\"author\">"); inline(e, file, out); out.append("</p>") }
                "date" -> { out.append("<p class=\"date\">"); inline(e, file, out); out.append("</p>") }
                "empty-line" -> out.append("<p class=\"empty\">&#160;</p>")
                "epigraph" -> { out.append("<blockquote class=\"epigraph\"").append(id(e)).append('>'); e.children().forEach { block(it, file, level + 1, out) }; out.append("</blockquote>") }
                "cite" -> { out.append("<blockquote").append(id(e)).append('>'); e.children().forEach { block(it, file, level + 1, out) }; out.append("</blockquote>") }
                "annotation" -> { out.append("<div class=\"annotation\">"); e.children().forEach { block(it, file, level + 1, out) }; out.append("</div>") }
                "poem" -> { out.append("<div class=\"poem\"").append(id(e)).append('>'); e.children().forEach { block(it, file, level + 1, out) }; out.append("</div>") }
                "stanza" -> { out.append("<div class=\"stanza\">"); e.children().forEach { block(it, file, level + 1, out) }; out.append("</div>") }
                "image" -> image(e)?.let { out.append("<div class=\"image\"").append(id(e)).append("><img src=\"").append(it.file).append("\" alt=\"\"/></div>") }
                "table" -> {
                    out.append("<table").append(id(e)).append('>')
                    for (row in e.children("tr")) {
                        out.append("<tr>")
                        for (cell in row.children()) {
                            val tag = if (cell.localName == "th") "th" else "td"
                            out.append('<').append(tag).append('>'); inline(cell, file, out); out.append("</").append(tag).append('>')
                        }
                        out.append("</tr>")
                    }
                    out.append("</table>")
                }
                else -> { out.append("<p>"); inline(e, file, out); out.append("</p>") }
            }
        }

        private fun image(e: Element) = e.href()?.removePrefix("#")?.let(images::get)

        private fun inline(e: Element, file: String, out: StringBuilder) {
            var node: Node? = e.firstChild
            while (node != null) {
                when (node) {
                    is Element -> when (node.localName) {
                        "strong" -> wrap("strong", node, file, out)
                        "emphasis" -> wrap("em", node, file, out)
                        "strikethrough" -> wrap("s", node, file, out)
                        "sub" -> wrap("sub", node, file, out)
                        "sup" -> wrap("sup", node, file, out)
                        "code" -> wrap("code", node, file, out)
                        "a" -> {
                            val href = node.href()
                            if (href == null) inline(node, file, out)
                            else {
                                val note = node.getAttribute("type") == "note"
                                out.append("<a href=\"").append(escape(link(href, file))).append('"')
                                if (note) {
                                    out.append(" epub:type=\"noteref\" class=\"note\"")
                                    val target = href.removePrefix("#")
                                    if (href.startsWith("#") && target !in backlinks) {
                                        var anchor: String
                                        do { anchor = "noteref-${++references}" } while (anchor in homes)
                                        backlinks[target] = "$file#$anchor"
                                        out.append(" id=\"").append(anchor).append('"')
                                    }
                                }
                                out.append('>'); inline(node, file, out); out.append("</a>")
                            }
                        }
                        "image" -> image(node)?.let { out.append("<img class=\"inline\" src=\"").append(it.file).append("\" alt=\"\"/>") }
                        else -> inline(node, file, out)
                    }
                    else -> if (node.nodeType == Node.TEXT_NODE || node.nodeType == Node.CDATA_SECTION_NODE) out.append(escape(node.nodeValue))
                }
                node = node.nextSibling
            }
        }

        private fun wrap(tag: String, e: Element, file: String, out: StringBuilder) {
            out.append('<').append(tag).append('>'); inline(e, file, out); out.append("</").append(tag).append('>')
        }
    }

    private const val STYLE = """p { margin: 0; text-indent: 1.5em; }
h1, h2, h3, h4, h5, h6 { text-align: center; text-indent: 0; margin: 1.2em 0 0.8em; }
.subtitle { text-align: center; text-indent: 0; margin: 1em 0; }
.empty { text-indent: 0; }
blockquote { margin: 1em 0 1em 2em; }
.epigraph { font-style: italic; }
.author { text-align: right; font-style: italic; text-indent: 0; }
.poem { margin: 1em 0 1em 2em; }
.stanza { margin-bottom: 1em; }
.verse { text-indent: 0; }
.image, .cover { text-align: center; text-indent: 0; margin: 1em 0; }
.image img, .cover img { max-width: 100%; }
a.note { vertical-align: super; font-size: 0.75em; }
.back { text-indent: 0; }
"""
}
