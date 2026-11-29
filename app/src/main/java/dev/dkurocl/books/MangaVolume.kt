package dev.dkurocl.books

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import org.json.JSONObject

/** Holds the ZIP directory in memory. Each decode streams a single entry directly from the volume. */
internal class MangaVolume private constructor(private val zip: ZipFile, val pages: List<ZipEntry>) : Closeable {
    companion object {
        private val formats = setOf("jpg", "jpeg", "png", "webp")
        fun open(file: File): MangaVolume {
            val zip = ZipFile(file)
            try {
                val pages = zip.entries().asSequence().filter { entry ->
                    !entry.isDirectory && entry.name.split('/').none { it.startsWith(".") || it == "__MACOSX" } &&
                        entry.name.substringAfterLast('.', "").lowercase() in formats
                }.sortedWith { a, b -> comparePagePaths(a.name, b.name) }.toList()
                if (pages.isEmpty()) throw IOException("No readable image entries")
                return MangaVolume(zip, pages)
            } catch (e: Exception) {
                zip.close()
                throw e
            }
        }
    }

    fun image(index: Int, maxEdge: Int): Bitmap? {
        val entry = pages[index]
        if (entry.size !in 1L..64L * 1024 * 1024) return null
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, options) }
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        val edge = maxOf(options.outWidth, options.outHeight)
        var sample = 1
        while (edge / sample > maxEdge) sample *= 2
        options.inJustDecodeBounds = false
        options.inSampleSize = sample
        return zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, options) }
    }

    override fun close() = zip.close()
}

// Numeric runs are compared by magnitude without converting potentially long file names to integers.
private fun comparePagePaths(a: String, b: String): Int {
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        if (a[i] in '0'..'9' && b[j] in '0'..'9') {
            val startA = i
            val startB = j
            while (i < a.length && a[i] in '0'..'9') i++
            while (j < b.length && b[j] in '0'..'9') j++
            val left = a.substring(startA, i).trimStart('0')
            val right = b.substring(startB, j).trimStart('0')
            val magnitude = left.length.compareTo(right.length)
            if (magnitude != 0) return magnitude
            val digits = left.compareTo(right)
            if (digits != 0) return digits
        } else {
            val difference = a[i++].lowercaseChar().compareTo(b[j++].lowercaseChar())
            if (difference != 0) return difference
        }
    }
    val remaining = (a.length - i).compareTo(b.length - j)
    return if (remaining == 0) a.compareTo(b) else remaining
}

internal fun mangaPosition(index: Int, total: Int): String = JSONObject()
    .put("page", index)
    .put("title", "Page ${index + 1} of $total")
    .put("locations", JSONObject().put("totalProgression", (index + 1).toDouble() / total))
    .toString()

internal fun mangaPage(locator: String?, total: Int): Int =
    (locator?.let { runCatching { JSONObject(it).optInt("page", 0) }.getOrNull() } ?: 0).coerceIn(0, total - 1)
