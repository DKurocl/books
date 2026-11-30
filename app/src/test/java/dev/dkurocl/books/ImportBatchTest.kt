package dev.dkurocl.books

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class ImportBatchTest {
    @Test fun keepsGoodBooksAndCountsUnreadableFilesOnce() = runBlocking {
        val attempted = mutableListOf<String>()
        val result = importBooks(listOf("novel", "broken", "manga", "copy", "broken")) { source ->
            attempted += source
            when (source) {
                "broken" -> throw IOException("Unavailable")
                "manga" -> Book("manga", "Volume 1", "", 0, manga = true)
                else -> Book("novel", "The Novel", "Author", 0)
            }
        }
        assertEquals(listOf("novel", "broken", "manga", "copy"), attempted)
        assertEquals(listOf("novel", "manga"), result.books.map { it.id })
        assertEquals(1, result.failed)
        assertEquals("2 books ready to read. 1 file couldn't be imported.", result.message())
    }

    @Test fun cancellationStopsTheBatch() = runBlocking {
        val attempted = mutableListOf<String>()
        try {
            importBooks(listOf("first", "second")) { source ->
                attempted += source
                throw CancellationException("Closed")
            }
            fail("Cancellation should have been propagated")
        } catch (_: CancellationException) {
            assertEquals(listOf("first"), attempted)
        }
    }
}
