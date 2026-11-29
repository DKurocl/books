package dev.dkurocl.books

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@OptIn(ExperimentalCoroutinesApi::class)
class ReadingProgressTest {
    private fun page(n: Int) = requireNotNull(Locator.fromJSON(JSONObject().apply {
        put("href", "chapter.xhtml")
        put("type", "application/xhtml+xml")
        put("locations", JSONObject().put("position", n))
    }))

    @Test fun coalescesFastTurnsAndFlushesTheLastPositionOnStop() = runTest {
        val positions = MutableStateFlow(page(1))
        val writes = mutableListOf<Locator>()
        val progress = ReadingProgress(positions.value) { writes.add(it) }
        val tracking = launch { progress.track(positions) }
        runCurrent()
        for (n in 2..21) {
            positions.value = page(n)
            advanceTimeBy(20)
        }
        advanceTimeBy(1000)
        runCurrent()
        assertEquals(listOf(page(21)), writes)
        advanceTimeBy(60000)
        positions.value = page(22)
        runCurrent()
        tracking.cancelAndJoin()
        val resumed = launch { progress.track(positions) }
        advanceTimeBy(60000)
        resumed.cancelAndJoin()
        assertEquals(listOf(page(21), page(22)), writes)
    }
}
