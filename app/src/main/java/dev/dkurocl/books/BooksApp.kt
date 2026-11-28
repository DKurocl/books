package dev.dkurocl.books

import android.app.Application
import android.net.Uri
import androidx.room.Room
import java.io.File
import java.io.IOException
import java.security.DigestInputStream
import java.security.MessageDigest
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
}

class Documents(private val app: BooksApp) {
    private val directory = File(app.filesDir, "books")
    private val http = DefaultHttpClient()
    private val assets = AssetRetriever(app.contentResolver, http)
    private val opener = PublicationOpener(
        DefaultPublicationParser(app, http, assets, pdfFactory = null)
    )
    private val importLock = Mutex()

    fun file(id: String) = File(directory, "$id.epub")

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
                if (existing != null && file(id).isFile) return@withLock existing

                val publication = open(stage)
                val book = try {
                    Book(id, publication.metadata.title?.takeIf { it.isNotBlank() } ?: "Untitled",
                        publication.metadata.authors.joinToString { it.name }, System.currentTimeMillis())
                } finally {
                    publication.close()
                }
                if (!stage.renameTo(file(id))) throw IOException("Could not store EPUB")
                app.catalog.add(book)
                existing ?: book
            } finally {
                stage.delete()
            }
        }
    }
}
