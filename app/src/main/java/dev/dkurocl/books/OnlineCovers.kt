package dev.dkurocl.books

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.LruCache
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

internal data class CoverOption(val id: Long, val title: String, val edition: String)

internal val Book.coverQuery get() = listOf(title, author).filter { it.isNotBlank() }.joinToString(" ")

internal object OnlineCovers {
    private val client = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build().apply {
        dispatcher.maxRequestsPerHost = 3
    }
    private val previews = object : LruCache<Long, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: Long, value: Bitmap) = value.allocationByteCount
    }
    private val catalogRequests = Mutex()
    private var lastCatalogRequest = -1000L

    private suspend fun catalog(url: HttpUrl): JSONObject {
        catalogRequests.withLock {
            delay((lastCatalogRequest + 1000 - SystemClock.elapsedRealtime()).coerceAtLeast(0))
            lastCatalogRequest = SystemClock.elapsedRealtime()
        }
        return JSONObject(fetch(url, 1024 * 1024).toString(Charsets.UTF_8))
    }

    private val searches = CoverCatalog(::catalog)

    suspend fun search(book: Book, query: String) = withContext(Dispatchers.IO) { searches.search(book, query) }

    internal fun options(works: JSONArray, editions: JSONArray): List<CoverOption> {
        val found = linkedMapOf<Long, CoverOption>()
        fun add(id: Long, title: String, detail: String) {
            if (id > 0 && title.isNotBlank()) found.putIfAbsent(id, CoverOption(id, title, detail))
        }
        fun addWork(work: JSONObject) {
            add(work.optLong("cover_i"), work.optString("title"), work.optJSONArray("author_name")?.optString(0).orEmpty())
        }
        works.optJSONObject(0)?.let(::addWork)
        // Prefer editions with the matching title before translations of the same work.
        val title = works.optJSONObject(0)?.optString("title").orEmpty()
        val matches = (0 until editions.length()).mapNotNull(editions::optJSONObject)
            .sortedByDescending { it.optString("title").equals(title, ignoreCase = true) }
        for (edition in matches) {
            val covers = edition.optJSONArray("covers") ?: continue
            val detail = listOf(edition.optJSONArray("publishers")?.optString(0).orEmpty(), edition.optString("publish_date"))
                .filter { it.isNotBlank() }.joinToString(" · ")
            for (i in 0 until covers.length()) add(covers.optLong(i), edition.optString("title", title), detail)
        }
        for (i in 1 until works.length()) works.optJSONObject(i)?.let(::addWork)
        return found.values.take(12)
    }

    suspend fun image(id: Long, full: Boolean): Bitmap = withContext(Dispatchers.IO) {
        if (!full) previews.get(id)?.let { return@withContext it }
        val size = if (full) "L" else "M"
        val bytes = try {
            fetch("https://covers.openlibrary.org/b/id/$id-$size.jpg?default=false".toHttpUrl(), 8 * 1024 * 1024)
        } catch (e: FileNotFoundException) {
            if (!full) throw e
            return@withContext image(id, full = false)
        }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth <= 1 || options.outHeight <= 1) throw IOException("Invalid cover")
        val limit = if (full) 1024 else 320
        options.inSampleSize = 1
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > limit) options.inSampleSize *= 2
        options.inJustDecodeBounds = false
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: throw IOException("Invalid cover")
        if (!full) previews.put(id, bitmap)
        bitmap
    }

    private suspend fun fetch(url: HttpUrl, limit: Int): ByteArray = suspendCancellableCoroutine { pending ->
        val request = Request.Builder().url(url).header("User-Agent", "Books/0.1 (+https://github.com/DKurocl/books)").build()
        val call = client.newCall(request)
        pending.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = pending.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) {
                try {
                    val bytes = response.use {
                        if (it.code == 404) throw FileNotFoundException("Not found")
                        if (!it.isSuccessful) throw IOException("Open Library returned ${it.code}")
                        val body = it.body ?: throw IOException("Empty response")
                        if (body.contentLength() > limit) throw IOException("Response too large")
                        body.byteStream().readNBytes(limit + 1).also { data ->
                            if (data.size > limit) throw IOException("Response too large")
                        }
                    }
                    pending.resume(bytes)
                } catch (e: IOException) {
                    pending.resumeWithException(e)
                }
            }
        })
    }
}

internal class CoverCatalog(private val catalog: suspend (HttpUrl) -> JSONObject) {
    private data class Entry(val at: Long, val options: List<CoverOption>)
    private val recent = LruCache<HttpUrl, Entry>(24)

    suspend fun search(book: Book, query: String): List<CoverOption> {
        val url = "https://openlibrary.org/search.json".toHttpUrl().newBuilder()
            .addQueryParameter("fields", "key,title,author_name,cover_i")
            .addQueryParameter("limit", "6")
        val automatic = query == book.coverQuery
        if (automatic) {
            url.addQueryParameter("title", book.title)
            if (book.author.isNotBlank()) url.addQueryParameter("author", book.author)
        } else url.addQueryParameter("q", query)
        val key = url.build()
        recent.get(key)?.let { cached ->
            if (SystemClock.elapsedRealtime() - cached.at < TimeUnit.MINUTES.toMillis(15)) return cached.options
        }
        var works = catalog(key).getJSONArray("docs")
        if (works.length() == 0 && automatic && book.author.isNotBlank()) {
            works = catalog(url.removeAllQueryParameters("author").build()).getJSONArray("docs")
        }
        val best = works.optJSONObject(0) ?: return emptyList()
        val path = best.optString("key").substringAfterLast('/')
        val editions = if (path.matches(Regex("OL[0-9]+W"))) {
            try {
                catalog("https://openlibrary.org/works/$path/editions.json?limit=40".toHttpUrl()).getJSONArray("entries")
            } catch (e: IOException) {
                if ((0 until works.length()).none { works.getJSONObject(it).optLong("cover_i") > 0 }) throw e
                return OnlineCovers.options(works, JSONArray())
            }
        } else JSONArray()
        val options = OnlineCovers.options(works, editions)
        if (options.isNotEmpty()) recent.put(key, Entry(SystemClock.elapsedRealtime(), options))
        return options
    }
}
