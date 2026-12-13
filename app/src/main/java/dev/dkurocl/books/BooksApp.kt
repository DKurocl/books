package dev.dkurocl.books

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import java.util.zip.ZipFile
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import androidx.room.Room
import java.io.File
import java.io.IOException
import java.security.DigestInputStream
import java.security.MessageDigest
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.isRestricted
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.shared.util.toUrl
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser

class BooksApp : Application() {
    val catalog by lazy {
        Room.databaseBuilder(this, BooksDatabase::class.java, "books.db").build().catalog()
    }
    val documents by lazy { Documents(this) }

    private val appearanceWrites = kotlinx.coroutines.channels.Channel<ReadingAppearance>(
        kotlinx.coroutines.channels.Channel.CONFLATED
    )

    @Volatile private var latestAppearance: ReadingAppearance? = null

    internal suspend fun currentAppearance(): ReadingAppearance =
        latestAppearance ?: readAppearance().let { latestAppearance ?: it }

    internal fun persistAppearance(value: ReadingAppearance) {
        latestAppearance = value
        appearanceWrites.trySend(value)
    }

    override fun onCreate() {
        super.onCreate()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            for (value in appearanceWrites) {
                try {
                    writeAppearance(value)
                } catch (e: IOException) {
                    android.util.Log.w("Books", "Could not save reading appearance", e)
                    withContext(Dispatchers.Main) {
                        android.widget.Toast.makeText(this@BooksApp, "Couldn’t save reading settings.", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            documents.cleanUnusedFiles()
        }
    }
}

class Documents(private val app: BooksApp) {
    private val directory = File(app.filesDir, "books")
    private val http = DefaultHttpClient()
    private val assets = AssetRetriever(app.contentResolver, http)
    private val opener = PublicationOpener(
        DefaultPublicationParser(app, http, assets, pdfFactory = null)
    )
    private val covers = File(app.cacheDir, "book-covers")
    private val chosenCovers = File(app.filesDir, "chosen-covers")
    private fun chosenFile(id: String, coverId: Long) = File(chosenCovers, "$id-$coverId.webp")

    private val thumbnails = object : LruCache<BookCoverKey, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: BookCoverKey, value: Bitmap) = value.allocationByteCount
    }
    private val importLock = Mutex()

    fun file(id: String, manga: Boolean = false) = File(directory, if (manga) "$id.cbz" else "$id.epub")

    suspend fun cleanUnusedFiles() = withContext(Dispatchers.IO) {
        importLock.withLock {
            val books = app.catalog.coverKeys()
            val ids = books.mapTo(HashSet()) { it.id }
            val retained = books.mapNotNull { book -> book.coverId?.let { chosenFile(book.id, it).name } }.toHashSet()
            chosenCovers.listFiles()?.filter { it.name !in retained }?.forEach { it.delete() }
            directory.listFiles()?.filter { it.extension in setOf("epub", "cbz") && it.nameWithoutExtension !in ids }
                ?.forEach { it.delete() }
            covers.listFiles()?.filter { it.nameWithoutExtension !in ids }?.forEach { it.delete() }
        }
    }

    suspend fun remove(id: String) = withContext(Dispatchers.IO) {
        importLock.withLock {
            val book = app.catalog.find(id) ?: return@withLock
            val selected = book.coverId
            app.catalog.remove(id)
            selected?.let { chosenFile(id, it).delete() }
            // A process death after the database commit is finished by cleanUnusedFiles().
            file(id, book.manga).delete()
            File(covers, "$id.webp").delete()
            File(covers, "$id.none").delete()
            selected?.let { thumbnails.remove(BookCoverKey(id, it)) }
            thumbnails.remove(BookCoverKey(id, null))
            Unit
        }
    }

    internal suspend fun chooseCover(id: String, coverId: Long, image: Bitmap) = withContext(Dispatchers.IO) {
        importLock.withLock {
            val book = app.catalog.find(id) ?: throw IOException("Book removed")
            chosenCovers.mkdirs()
            val target = chosenFile(id, coverId)
            val stage = File.createTempFile("cover-", ".tmp", chosenCovers)
            try {
                stage.outputStream().use {
                    if (!image.compress(Bitmap.CompressFormat.WEBP_LOSSY, 92, it)) throw IOException("Cannot encode cover")
                }
                if (!stage.renameTo(target)) throw IOException("Cannot store cover")
                withContext(NonCancellable) {
                    app.catalog.setCover(id, coverId)
                    thumbnails.put(BookCoverKey(id, coverId), image)
                    book.coverId?.takeIf { it != coverId }?.let {
                        thumbnails.remove(BookCoverKey(id, it))
                        chosenFile(id, it).delete()
                    }
                }
            } finally {
                stage.delete()
            }
            Unit
        }
    }

    internal suspend fun restoreCover(id: String) = withContext(Dispatchers.IO) {
        importLock.withLock {
            val selected = app.catalog.find(id)?.coverId ?: return@withLock
            withContext(NonCancellable) {
                app.catalog.setCover(id, null)
                thumbnails.remove(BookCoverKey(id, selected))
                chosenFile(id, selected).delete()
            }
            Unit
        }
    }

    suspend fun cover(book: Book): Bitmap? = withContext(Dispatchers.IO) {
        val id = book.id
        val key = BookCoverKey(id, book.coverId)
        importLock.withLock {
            thumbnails.get(key)?.let { return@withLock it }
            book.coverId?.let { selected ->
                BitmapFactory.decodeFile(chosenFile(id, selected).path)?.let { image ->
                    thumbnails.put(key, image)
                    return@withLock image
                }
            }
            val cached = File(covers, "$id.webp")
            val missing = File(covers, "$id.none")
            if (missing.exists() || !file(id, book.manga).isFile) return@withLock null
            val fromDisk = if (cached.exists()) BitmapFactory.decodeFile(cached.path) else null
            val bitmap = fromDisk ?: run {
                val decoded = if (book.manga) {
                    MangaVolume.open(file(id, true)).use { it.image(0, 512) }
                } else {
                    val publication = open(file(id))
                    try { publication.thumbnail() } finally { publication.close() }
                }
                covers.mkdirs()
                if (decoded == null) {
                    missing.createNewFile()
                    return@withLock null
                }
                val temp = File(covers, "$id.tmp")
                try {
                    val written = temp.outputStream().use { decoded.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 100, it) }
                    if (written) temp.renameTo(cached)
                } finally {
                    temp.delete()
                }
                decoded
            }
            thumbnails.put(key, bitmap)
            bitmap
        }
    }

    private suspend fun Publication.thumbnail(): Bitmap? {
        val link = linkWithRel("cover") ?: return null
        val resource = get(link) ?: return null
        val bytes = try {
            val length = resource.length().getOrNull() ?: return null
            if (length !in 1L..16_777_216L) return null
            resource.read(0L until length).getOrNull() ?: return null
        } finally {
            resource.close()
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val largest = maxOf(bounds.outWidth, bounds.outHeight)
        if (largest <= 0) return null
        val options = BitmapFactory.Options().apply { inSampleSize = 1 }
        while (largest / options.inSampleSize > 512) {
            options.inSampleSize = options.inSampleSize * 2
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    suspend fun open(file: File): Publication {
        val asset = assets.retrieve(file.toUrl()).getOrElse { throw IOException("Unreadable file") }
        val book = opener.open(asset, allowUserInteraction = false).getOrElse {
            asset.close()
            throw IOException("Invalid EPUB")
        }
        if (book.isRestricted || !book.conformsTo(Publication.Profile.EPUB) || book.readingOrder.isEmpty()) {
            book.close()
            throw IOException("An unprotected EPUB is required")
        }
        return book
    }

    private fun displayName(uri: Uri): String {
        val fallback = uri.lastPathSegment.orEmpty().substringAfterLast('/')
        if (uri.scheme == "file") return fallback
        return try {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } ?: fallback
        } catch (_: IllegalArgumentException) {
            fallback
        }
    }

    suspend fun import(uri: Uri): Book = withContext(Dispatchers.IO) {
        importLock.withLock {
            directory.mkdirs()
            val stage = File(directory, "incoming.epub")
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                val source = app.contentResolver.openInputStream(uri) ?: throw IOException("File unavailable")
                DigestInputStream(source, digest).use { input ->
                    stage.outputStream().use { output -> input.copyTo(output) }
                }
                val id = digest.digest().joinToString("") { "%02x".format(it) }
                val existing = app.catalog.find(id)
                if (existing != null && file(id, existing.manga).isFile) return@withLock existing

                val name = displayName(uri)
                // A FictionBook becomes an EPUB here; the id stays the original file's, so importing it again finds it.
                val fb2 = Fb2.detect(stage)
                if (fb2) {
                    val converted = File(directory, "incoming-fb2.epub")
                    try {
                        Fb2.toEpub(stage, converted)
                        converted.copyTo(stage, overwrite = true)
                    } finally {
                        converted.delete()
                    }
                }
                val extension = if (fb2) "epub" else name.substringAfterLast('.', "").lowercase()
                val mime = if (extension in setOf("epub", "cbz", "zip")) null else app.contentResolver.getType(uri)
                val archive = extension in setOf("cbz", "zip") || mime in setOf("application/vnd.comicbook+zip",
                    "application/x-cbz", "application/zip", "application/x-zip-compressed")
                val manga = archive && extension != "epub" && ZipFile(stage).use { it.getEntry("META-INF/container.xml") == null }
                val book = if (manga) {
                    MangaVolume.open(stage).close()
                    Book(id, name.substringBeforeLast('.').ifBlank { "Manga" }, "", System.currentTimeMillis(), manga = true)
                } else {
                    val publication = open(stage)
                    try {
                        Book(id, publication.metadata.title?.takeIf { it.isNotBlank() } ?: "Untitled",
                            publication.metadata.authors.joinToString { it.name }, System.currentTimeMillis())
                    } finally {
                        publication.close()
                    }
                }
                if (!stage.renameTo(file(id, book.manga))) throw IOException("Could not store book")
                app.catalog.add(book)
                existing ?: book
            } finally {
                stage.delete()
            }
        }
    }
}
