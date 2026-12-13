package dev.dkurocl.books

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class ImportBatch(val books: List<Book>, val failed: Int) {
    fun message(): String {
        if (books.isEmpty()) return "Choose a DRM-free EPUB, an FB2 or a CBZ with JPG, PNG or WebP pages."
        val ready = if (books.size == 1) "1 book ready to read" else "${books.size} books ready to read"
        if (failed == 0) return "$ready."
        val skipped = if (failed == 1) "1 file couldn't be imported" else "$failed files couldn't be imported"
        return "$ready. $skipped."
    }
}

internal suspend fun <Source> importBooks(sources: List<Source>, import: suspend (Source) -> Book): ImportBatch {
    val books = linkedMapOf<String, Book>()
    var failed = 0
    for (source in sources.distinct()) {
        currentCoroutineContext().ensureActive()
        try {
            val book = import(source)
            books[book.id] = book
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed++
        }
    }
    return ImportBatch(books.values.toList(), failed)
}
