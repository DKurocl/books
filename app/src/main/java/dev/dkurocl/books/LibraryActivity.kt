package dev.dkurocl.books

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class LibraryActivity : ComponentActivity() {
    private val app get() = application as BooksApp
    private var importing by mutableStateOf(false)
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) lifecycleScope.launch {
            importing = true
            try {
                val book = app.documents.import(uri)
                read(book)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(this@LibraryActivity, "Couldn’t import this EPUB. Check that it opens and is DRM-free.", Toast.LENGTH_LONG).show()
            } finally {
                importing = false
            }
        }
    }

    private fun read(book: Book) {
        startActivity(Intent(this, ReaderActivity::class.java).putExtra("book", book.id))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val catalog = remember { app.catalog.observe() }
            val books by catalog.collectAsStateWithLifecycle(initialValue = null)
            BooksTheme {
                Shelf(books, importing, { picker.launch(arrayOf("application/epub+zip")) }, ::read)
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

@Composable
private fun Shelf(books: List<Book>?, importing: Boolean, add: () -> Unit, read: (Book) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Scaffold { insets ->
        Column(Modifier.fillMaxSize().padding(insets).padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 32.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Books", style = MaterialTheme.typography.displayMedium)
                FilledTonalButton(onClick = add, enabled = !importing) { Text(if (importing) "Importing…" else "Add EPUB") }
            }
            if (books == null) return@Column
            if (books.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Add your first book", style = MaterialTheme.typography.headlineSmall,
                        color = colors.onSurfaceVariant)
                }
            } else {
                val current = books.firstOrNull()?.takeIf { it.openedAt > 0 }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)) {
                    if (current != null) item(key = current.id) {
                        Surface(onClick = { read(current) }, shape = RoundedCornerShape(28.dp),
                            color = colors.secondaryContainer, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Continue reading", style = MaterialTheme.typography.labelLarge)
                                Text(current.title, style = MaterialTheme.typography.headlineMedium)
                                if (current.author.isNotBlank()) Text(current.author)
                            }
                        }
                    }
                    items(books.filter { it.id != current?.id }, key = { it.id }) { book ->
                        Surface(onClick = { read(book) }, color = colors.surfaceContainer,
                            shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(20.dp)) {
                                Text(book.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
                                if (book.author.isNotBlank()) Text(book.author, color = colors.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}
