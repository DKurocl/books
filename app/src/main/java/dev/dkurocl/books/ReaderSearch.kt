package dev.dkurocl.books

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.search.search
import org.readium.r2.shared.util.getOrElse

@OptIn(ExperimentalReadiumApi::class)
internal fun Publication.findPassages(query: String): Flow<List<Locator>> = flow {
    if (query.isBlank()) return@flow
    val iterator = search(query.trim()) ?: throw IOException("Search unavailable")
    try {
        while (true) {
            currentCoroutineContext().ensureActive()
            val page = iterator.next().getOrElse { throw IOException(it.message) } ?: break
            for (batch in page.locators.chunked(40)) emit(batch)
        }
    } finally {
        iterator.close()
    }
}.flowOn(Dispatchers.IO).buffer(0)
