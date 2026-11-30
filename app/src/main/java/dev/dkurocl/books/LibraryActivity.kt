package dev.dkurocl.books

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class LibraryActivity : ComponentActivity() {
    private val app get() = application as BooksApp
    private var importing by mutableStateOf(false)
    private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty() && !importing) {
            importing = true
            lifecycleScope.launch {
                try {
                    val result = importBooks(uris, app.documents::import)
                    if (uris.size == 1 && result.books.size == 1) {
                        read(result.books.single())
                    } else {
                        Toast.makeText(this@LibraryActivity, result.message(), Toast.LENGTH_LONG).show()
                    }
                } finally {
                    importing = false
                }
            }
        }
    }

    private fun read(book: Book) {
        startActivity(Intent(this, if (book.manga) MangaActivity::class.java else ReaderActivity::class.java).putExtra("book", book.id))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val catalog = remember { app.catalog.observe() }
            val books by catalog.collectAsStateWithLifecycle(initialValue = null)
            var editingCover by rememberSaveable { mutableStateOf<String?>(null) }
            BooksTheme {
                Shelf(
                    books = books,
                    importing = importing,
                    // Some document providers label CBZ files with a vendor-specific MIME type.
                    add = { picker.launch(arrayOf("*/*")) },
                    read = ::read,
                    findCover = { editingCover = it.id },
                    cover = app.documents::cover,
                    remove = { book ->
                        lifecycleScope.launch {
                            try {
                                app.documents.remove(book.id)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Toast.makeText(this@LibraryActivity, "Couldn’t remove this book.", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                )
                val book = editingCover?.let { id -> books?.find { it.id == id } }
                if (book != null) key(book.id) {
                    CoverPicker(book, OnlineCovers::search, { OnlineCovers.image(it, full = false) },
                        apply = { id ->
                            if (id == null) app.documents.restoreCover(book.id)
                            else app.documents.chooseCover(book.id, id, OnlineCovers.image(id, full = true))
                        }, close = { editingCover = null })
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun BooksTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colors = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    MaterialExpressiveTheme(colorScheme = colors, content = content)
}
