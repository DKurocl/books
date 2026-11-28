package dev.dkurocl.books

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.roundToInt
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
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
    val browseState = rememberLazyGridState()
    val searchState = rememberLazyGridState()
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
                TextField(
                    value = query, onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).focusRequester(focus),
                    singleLine = true, shape = RoundedCornerShape(32.dp),
                    placeholder = { Text("Title or author") },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent
                    ),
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
                    Text("Add your first book", style = MaterialTheme.typography.headlineSmall)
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
            val largeType = LocalDensity.current.fontScale >= 1.45f
            LazyVerticalGrid(
                columns = if (searching || largeType) GridCells.Fixed(1) else GridCells.Adaptive(148.dp),
                state = if (searching) searchState else browseState,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(if (searching) 4.dp else 16.dp),
                contentPadding = PaddingValues(bottom = if (searching) 16.dp else 96.dp)
            ) {
                if (current != null) item(key = "current", span = { GridItemSpan(maxLineSpan) }) {
                    ContinueBook(current, cover, { read(current) }, { removalId = current.id })
                }
                items(rows, key = { it.id }) { book ->
                    ShelfBook(book, searching || largeType, cover, { read(book) }, { removalId = book.id })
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
private fun ContinueBook(book: Book, load: suspend (String) -> Bitmap?, read: () -> Unit, remove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val locator = remember(book.locator) { book.locator?.let { runCatching { JSONObject(it) }.getOrNull() } }
    val fraction = locator?.optJSONObject("locations")?.optDouble("totalProgression")
        ?.takeIf { it.isFinite() }?.toFloat()?.coerceIn(0f, 1f)
    val chapter = locator?.optString("title")?.takeIf { it.isNotBlank() && it != book.title }
    Surface(onClick = read, shape = RoundedCornerShape(28.dp), color = colors.surfaceContainerHigh) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 18.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Continue reading", color = colors.primary, style = MaterialTheme.typography.labelLarge)
                BookMenu(book, remove)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                key(book.id) { BookCover(book, Modifier.width(92.dp).aspectRatio(0.72f), load) }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(book.title, style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Medium, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    if (book.author.isNotBlank()) Text(book.author, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (fraction != null || chapter != null) {
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (chapter != null) Text(chapter, Modifier.weight(1f), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                    if (fraction != null) {
                        LinearProgressIndicator(progress = { fraction },
                            modifier = if (chapter == null) Modifier.weight(1f) else Modifier.width(48.dp),
                            color = colors.primary,
                            trackColor = colors.onSurface.copy(alpha = 0.13f))
                        Text("${(fraction * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
private fun ShelfBook(book: Book, compact: Boolean, cover: suspend (String) -> Bitmap?, read: () -> Unit, remove: () -> Unit) {
    Surface(onClick = read, shape = RoundedCornerShape(14.dp),
        color = if (compact) MaterialTheme.colorScheme.surfaceContainerLow else Color.Transparent) {
        if (compact) {
            Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                BookCover(book, Modifier.width(46.dp).aspectRatio(0.72f), cover)
                BookCaption(book, Modifier.weight(1f).padding(start = 14.dp))
                BookMenu(book, remove)
            }
        } else {
            Column {
                BookCover(book, Modifier.fillMaxWidth().aspectRatio(.75f), cover)
                Row(Modifier.padding(top = 6.dp, start = 3.dp), verticalAlignment = Alignment.Top) {
                    BookCaption(book, Modifier.weight(1f).padding(top = 4.dp))
                    BookMenu(book, remove)
                }
            }
        }
    }
}

@Composable
private fun BookCaption(book: Book, modifier: Modifier) {
    Column(modifier) {
        Text(book.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (book.author.isNotBlank()) Text(book.author, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun BookMenu(book: Book, remove: () -> Unit) {
    var expanded by remember(book.id) { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) { ShelfIcon(R.drawable.shelf_more, "Options for ${book.title}") }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text("Remove from library") }, onClick = { expanded = false; remove() })
        }
    }
}

@Composable
private fun BookCover(book: Book, modifier: Modifier, load: suspend (String) -> Bitmap?) {
    val image by produceState<Bitmap?>(null, book.id) {
        value = try { load(book.id) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
    val colors = MaterialTheme.colorScheme
    val (paper, ink) = when (Math.floorMod(book.id.hashCode(), 4)) {
        0 -> colors.tertiaryContainer to colors.onTertiaryContainer
        1 -> colors.primaryContainer to colors.onPrimaryContainer
        2 -> colors.surfaceContainerHighest to colors.primary
        else -> colors.secondary to colors.onSecondary
    }
    val corners = RoundedCornerShape(3.dp, 8.dp, 8.dp, 3.dp)
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val bitmap = image
        if (bitmap != null) {
            val ratio = bitmap.width.toFloat() / bitmap.height
            val width = minOf(maxWidth, maxHeight * ratio)
            Image(bitmap.asImageBitmap(), null, Modifier.size(width, width / ratio).clip(corners),
                contentScale = ContentScale.Fit)
        } else Box(Modifier.fillMaxSize().clip(corners).background(paper), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                drawRect(ink.copy(alpha = .09f), size = Size(w * .075f, h))
                drawLine(ink.copy(alpha = .22f), Offset(w * .082f, 0f), Offset(w * .082f, h))
                val center = Offset(w * .55f, h * 1.2f)
                for (radius in listOf(.45f, .57f, .69f)) {
                    drawCircle(ink.copy(alpha = .21f), w * radius, center, style = Stroke(width = w * .009f))
                }
            }
            Text(book.title.trim().take(1).uppercase(), color = ink, fontFamily = FontFamily.Serif,
                style = MaterialTheme.typography.displaySmall, modifier = Modifier.clearAndSetSemantics { })
        }
    }
}

@Composable
private fun ShelfIcon(resource: Int, description: String?) {
    Icon(painterResource(resource), contentDescription = description)
}
