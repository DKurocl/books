package dev.dkurocl.books

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.readium.r2.shared.publication.Locator

internal class ReadingProgress(initial: Locator?, private val write: suspend (Locator) -> Unit) {
    private var saved = initial

    suspend fun track(positions: StateFlow<Locator>) {
        try {
            positions.collect { position ->
                if (position != saved) {
                    // Layout changes and quick page turns can emit several intermediate locations.
                    delay(800)
                    save(positions.value)
                }
            }
        } finally {
            save(positions.value)
        }
    }

    private suspend fun save(position: Locator) {
        if (position == saved) return
        withContext(NonCancellable) {
            write(position)
            saved = position
        }
    }
}
