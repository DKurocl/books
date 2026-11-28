package dev.dkurocl.books

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

@Composable
internal fun Shelf(
    books: List<Book>?,
    importing: Boolean,
    add: () -> Unit,
    read: (Book) -> Unit,
    cover: suspend (String) -> Bitmap?,
    remove: (Book) -> Unit
) {
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var removalId by rememberSaveable { mutableStateOf<String?>(null) }
    val browseState = rememberLazyListState()
    val searchState = rememberLazyListState()
    val closeSearch = { searching = false; query = "" }
    BackHandler(enabled = searching, onBack = closeSearch)

    Scaffold(
        floatingActionButton = {
            if (!searching && !books.isNullOrEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = { if (!importing) add() },
                    icon = { ShelfIcon(R.drawable.shelf_add, null) },
                    text = { Text(if (importing) "Importing…" else "Add EPUB") }
                )
            }
        }
    ) { insets ->
        Column(Modifier.fillMaxSize().padding(insets).padding(horizontal = 20.dp)) {
            if (searching) {
                val focus = remember { FocusRequester() }
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).focusRequester(focus),
                    singleLine = true, shape = RoundedCornerShape(32.dp),
                    placeholder = { Text("Title or author") },
                    leadingIcon = {
                        IconButton(onClick = closeSearch) { ShelfIcon(R.drawable.shelf_back, "Close search") }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search)
                )
                LaunchedEffect(Unit) { focus.requestFocus() }
                LaunchedEffect(query) { searchState.scrollToItem(0) }
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Books", style = MaterialTheme.typography.displayMedium)
                    if (!books.isNullOrEmpty()) {
                        FilledTonalIconButton(onClick = { searching = true }) {
                            ShelfIcon(R.drawable.shelf_search, "Search library")
                        }
                    }
                }
            }
            if (books == null) return@Column
            if (books.isEmpty() && !searching) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(painterResource(R.drawable.book_mark), null, Modifier.size(96.dp),
                        tint = MaterialTheme.colorScheme.primary)
                    Text("Your library is empty", style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = add, enabled = !importing) {
                        Text(if (importing) "Importing…" else "Add EPUB")
                    }
                }
                return@Column
            }
            val current = if (searching) null else books.firstOrNull()?.takeIf { it.openedAt > 0 }
            val rows = remember(books, query, current?.id) {
                val terms = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                books.filter { book ->
                    book.id != current?.id && terms.all { term ->
                        book.title.contains(term, ignoreCase = true) || book.author.contains(term, ignoreCase = true)
                    }
                }.sortedWith(compareByDescending<Book> { it.importedAt }.thenBy { it.id })
            }
            if (searching && rows.isEmpty()) {
                Text("No matching books", Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium)
            }
            LazyColumn(
                state = if (searching) searchState else browseState,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(bottom = if (searching) 16.dp else 96.dp)
            ) {
                if (current != null) item(key = "current") {
                    BookRow(current, true, cover, { read(current) }, { removalId = current.id })
                }
                items(rows, key = { it.id }) { book ->
                    BookRow(book, false, cover, { read(book) }, { removalId = book.id })
                }
            }
        }
    }
    val selection = books?.firstOrNull { it.id == removalId }
    if (selection != null) {
        AlertDialog(
            onDismissRequest = { removalId = null },
            title = { Text("Remove book?") },
            text = { Text("Remove “${selection.title}” and its reading position from Books? Your original EPUB stays in Files.") },
            confirmButton = {
                TextButton(onClick = { removalId = null; remove(selection) }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removalId = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun BookRow(book: Book, featured: Boolean, cover: suspend (String) -> Bitmap?, read: () -> Unit, remove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val progress = remember(book.locator) {
        book.locator?.let { runCatching { JSONObject(it).getJSONObject("locations").getDouble("totalProgression") }.getOrNull() }
    }
    Surface(
        onClick = read,
        modifier = Modifier.fillMaxWidth().padding(bottom = if (featured) 12.dp else 0.dp),
        shape = RoundedCornerShape(if (featured) 28.dp else 16.dp),
        color = if (featured) colors.secondaryContainer else colors.surfaceContainerLow
    ) {
        Row(
            Modifier.padding(start = if (featured) 16.dp else 12.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            key(book.id) { BookCover(book, if (featured) 86.dp else 46.dp, cover) }
            Column(Modifier.weight(1f).padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (featured) Text("Continue reading", style = MaterialTheme.typography.labelMedium)
                Text(book.title, maxLines = if (featured) 3 else 2, overflow = TextOverflow.Ellipsis,
                    style = if (featured) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium)
                if (book.author.isNotBlank()) Text(book.author, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium)
                if (featured && progress != null && progress.isFinite()) {
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(progress = { progress.toFloat().coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth())
                }
            }
            var expanded by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { expanded = true }) {
                    ShelfIcon(R.drawable.shelf_more, "Options for ${book.title}")
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    DropdownMenuItem(text = { Text("Remove from library") }, onClick = { expanded = false; remove() })
                }
            }
        }
    }
}

@Composable
private fun BookCover(book: Book, width: Dp, load: suspend (String) -> Bitmap?) {
    val image by produceState<Bitmap?>(null, book.id) {
        value = try { load(book.id) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
    val colors = MaterialTheme.colorScheme
    val (paper, ink) = when (Math.floorMod(book.id.hashCode(), 3)) {
        0 -> colors.tertiaryContainer to colors.onTertiaryContainer
        1 -> colors.primaryContainer to colors.onPrimaryContainer
        else -> colors.surfaceContainerHighest to colors.onSurfaceVariant
    }
    Box(Modifier.width(width).aspectRatio(0.7f).clip(RoundedCornerShape(3.dp, 8.dp, 8.dp, 3.dp))
        .background(paper), contentAlignment = Alignment.Center) {
        val bitmap = image
        if (bitmap != null) {
            Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        } else {
            Text(book.title.take(1).uppercase(), color = ink, fontFamily = FontFamily.Serif,
                style = MaterialTheme.typography.headlineMedium, modifier = Modifier.clearAndSetSemantics { })
        }
    }
}

@Composable
private fun ShelfIcon(resource: Int, description: String?) {
    Icon(painterResource(resource), contentDescription = description)
}
