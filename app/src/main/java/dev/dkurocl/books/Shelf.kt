package dev.dkurocl.books

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.core.graphics.ColorUtils
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun Shelf(
    books: List<Book>?,
    importing: Boolean,
    add: () -> Unit,
    read: (Book) -> Unit,
    cover: suspend (Book) -> Bitmap?,
    remove: (Book) -> Unit,
    findCover: (Book) -> Unit
) {
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var removalId by rememberSaveable { mutableStateOf<String?>(null) }
    val browseState = rememberLazyGridState()
    val searchState = rememberLazyGridState()
    val closeSearch = { searching = false; query = "" }
    BackHandler(enabled = searching, onBack = closeSearch)

    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("shelf-layout", android.content.Context.MODE_PRIVATE) }
    var grid by rememberSaveable { mutableStateOf(prefs.getBoolean("grid", false)) }
    Scaffold(
        modifier = if (searching) Modifier else Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            if (searching) {
                val focus = remember { FocusRequester() }
                TextField(
                    value = query, onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp).focusRequester(focus),
                    singleLine = true, shape = RoundedCornerShape(32.dp),
                    placeholder = { Text("Title or author") },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                    ),
                    leadingIcon = {
                        IconButton(onClick = closeSearch) { ShelfIcon(R.drawable.shelf_back, "Close search") }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search)
                )
                LaunchedEffect(Unit) { focus.requestFocus() }
                LaunchedEffect(query) { searchState.scrollToItem(0) }
            } else {
                MediumFlexibleTopAppBar(title = { Text("Books") }, scrollBehavior = scroll,
                    actions = {
                        if (!books.isNullOrEmpty()) {
                            IconButton(onClick = { searching = true }) { ShelfIcon(R.drawable.shelf_search, "Search library") }
                            FilledTonalIconButton(onClick = add, enabled = !importing,
                                modifier = Modifier.padding(end = 8.dp)) {
                                ShelfIcon(R.drawable.shelf_add, if (importing) "Importing…" else "Add book")
                            }
                        }
                    })
            }
        }
    ) { insets ->
        Column(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).padding(horizontal = 16.dp)) {
            if (books == null) return@Column
            if (books.isEmpty() && !searching) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(painterResource(R.drawable.book_mark), null, Modifier.size(96.dp),
                        tint = MaterialTheme.colorScheme.primary)
                    Text("Add your first book", style = MaterialTheme.typography.headlineSmall)
                    Text("EPUB, FB2 or CBZ", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = add, enabled = !importing) {
                        Text(if (importing) "Importing…" else "Add book")
                    }
                }
                return@Column
            }
            val current = if (searching) null else books.firstOrNull()?.takeIf { it.openedAt > 0 }
            val byImport = remember(books) { books.sortedWith(compareByDescending<Book> { it.importedAt }.thenBy { it.id }) }
            val rows = remember(byImport, query, current?.id) {
                val terms = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                byImport.filter { book ->
                    book.id != current?.id && terms.all { term ->
                        book.title.contains(term, ignoreCase = true) || book.author.contains(term, ignoreCase = true)
                    }
                }
            }
            if (searching && rows.isEmpty()) {
                Text("No matching books", Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium)
            }
            val largeType = LocalDensity.current.fontScale >= 1.45f
            val compact = searching || largeType || !grid
            LazyVerticalGrid(
                columns = if (compact) GridCells.Fixed(1) else GridCells.Adaptive(148.dp),
                state = if (searching) searchState else browseState,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 12.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
            ) {
                if (current != null) item(key = "current", span = { GridItemSpan(maxLineSpan) }) {
                    key(current.id) { ContinueBook(current, cover, { read(current) }, { findCover(current) }, { removalId = current.id }) }
                }
                if (!searching && rows.isNotEmpty()) item(key = "shelf-title", span = { GridItemSpan(maxLineSpan) }) {
                    Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = if (current == null) 0.dp else 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Library", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                        if (!largeType) IconButton(onClick = {
                            grid = !grid
                            prefs.edit().putBoolean("grid", grid).apply()
                        }) { ShelfIcon(if (grid) R.drawable.reader_contents else R.drawable.shelf_grid,
                            if (grid) "List view" else "Grid view") }
                    }
                }
                itemsIndexed(rows, key = { _, book -> book.id }) { index, book ->
                    ShelfBook(book, compact, index == 0, index == rows.lastIndex, cover,
                        { read(book) }, { findCover(book) }, { removalId = book.id })
                }
            }
        }
    }
    val selection = removalId?.let { id -> books?.firstOrNull { it.id == id } }
    if (selection != null) {
        AlertDialog(
            onDismissRequest = { removalId = null },
            title = { Text("Remove book?") },
            text = { Text("Remove “${selection.title}” and its reading position from Books? Your original file stays in Files.") },
            confirmButton = {
                TextButton(onClick = { removalId = null; remove(selection) }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removalId = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ContinueBook(book: Book, load: suspend (Book) -> Bitmap?, read: () -> Unit, findCover: () -> Unit, remove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val locator = remember(book.locator) { book.locator?.let { runCatching { JSONObject(it) }.getOrNull() } }
    val fraction = locator?.optJSONObject("locations")?.optDouble("totalProgression")
        ?.takeIf { it.isFinite() }?.toFloat()?.coerceIn(0f, 1f)
    val chapter = locator?.optString("title")?.takeIf { it.isNotBlank() && it != book.title }
    val bitmap by rememberCover(book, load)
    val dark = isSystemInDarkTheme()
    val tone = remember(bitmap, dark, colors.primaryContainer) {
        coverTone(bitmap, dark) ?: colors.primaryContainer
    }
    val ink = if (ColorUtils.calculateLuminance(tone.toArgb()) > 0.4) Color(0xff20211d) else Color(0xfff2f1ea)
    Surface(color = tone, contentColor = ink, shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.padding(start = 20.dp, end = 16.dp, top = 18.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(book.title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Medium,
                        maxLines = 4, overflow = TextOverflow.Ellipsis)
                    if (book.author.isNotBlank()) Text(book.author, style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (fraction != null || chapter != null) {
                        Spacer(Modifier.height(8.dp))
                        if (chapter != null) Text(chapter, style = MaterialTheme.typography.labelMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (fraction != null) Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.weight(1f),
                                color = ink, trackColor = ink.copy(alpha = .15f))
                            Text("${(fraction * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                CoverArt(book, bitmap, Modifier.width(88.dp).aspectRatio(.68f))
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = read, colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = tone)) {
                    ShelfIcon(R.drawable.shelf_read, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Continue reading")
                }
                BookMenu(book, findCover, remove)
            }
        }
    }
}

// Sample the jacket once. Its muted hue belongs only to the book's reading surface.
private fun coverTone(image: Bitmap?, dark: Boolean): Color? {
    if (image == null || image.config == Bitmap.Config.HARDWARE) return null
    val hsl = FloatArray(3)
    var red = 0.0
    var green = 0.0
    var blue = 0.0
    var total = 0.0
    for (y in 0 until 6) for (x in 0 until 6) {
        val pixel = image.getPixel((2 * x + 1) * image.width / 12, (2 * y + 1) * image.height / 12)
        ColorUtils.colorToHSL(pixel, hsl)
        if (android.graphics.Color.alpha(pixel) < 200 || hsl[2] !in 0.15f..0.86f || hsl[1] < .15f) continue
        val weight = hsl[1].toDouble()
        red += android.graphics.Color.red(pixel) * weight
        green += android.graphics.Color.green(pixel) * weight
        blue += android.graphics.Color.blue(pixel) * weight
        total += weight
    }
    if (total == 0.0) return null
    ColorUtils.RGBToHSL((red / total).roundToInt(), (green / total).roundToInt(), (blue / total).roundToInt(), hsl)
    hsl[1] = hsl[1].coerceIn(.25f, .48f)
    hsl[2] = if (dark) .21f else .86f
    return Color(ColorUtils.HSLToColor(hsl))
}

@Composable
private fun ShelfBook(book: Book, compact: Boolean, first: Boolean, last: Boolean, cover: suspend (Book) -> Bitmap?, read: () -> Unit, findCover: () -> Unit, remove: () -> Unit) {
    val top = if (first) 24.dp else 5.dp
    val bottom = if (last) 24.dp else 5.dp
    Surface(onClick = read, shape = if (compact) RoundedCornerShape(top, top, bottom, bottom) else RoundedCornerShape(12.dp),
        color = if (compact) MaterialTheme.colorScheme.surfaceContainer else Color.Transparent) {
        if (compact) {
            ListItem(headlineContent = { Text(book.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                supportingContent = if (book.author.isBlank()) null else ({
                    Text(book.author, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }),
                leadingContent = { BookCover(book, Modifier.width(44.dp).height(60.dp), cover) },
                trailingContent = { BookMenu(book, findCover, remove) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent))
        } else {
            Column {
                BookCover(book, Modifier.fillMaxWidth().aspectRatio(.75f), cover)
                Row(Modifier.padding(top = 6.dp, start = 3.dp), verticalAlignment = Alignment.Top) {
                    BookCaption(book, Modifier.weight(1f).padding(top = 4.dp))
                    BookMenu(book, findCover, remove)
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
private fun BookMenu(book: Book, findCover: () -> Unit, remove: () -> Unit) {
    var expanded by remember(book.id) { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) { ShelfIcon(R.drawable.shelf_more, "Options for ${book.title}") }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text("Find cover") }, onClick = { expanded = false; findCover() })
            DropdownMenuItem(text = { Text("Remove from library") }, onClick = { expanded = false; remove() })
        }
    }
}

@Composable
private fun rememberCover(book: Book, load: suspend (Book) -> Bitmap?) =
    produceState<Bitmap?>(null, book.id, book.coverId) {
        value = try {
            load(book)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

@Composable
private fun BookCover(book: Book, modifier: Modifier, load: suspend (Book) -> Bitmap?) {
    val image by rememberCover(book, load)
    CoverArt(book, image, modifier)
}

@Composable
private fun CoverArt(book: Book, image: Bitmap?, modifier: Modifier) {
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
            Icon(painterResource(R.drawable.shelf_read), null, Modifier.fillMaxSize(.5f), tint = ink)
        }
    }
}

@Composable
private fun ShelfIcon(resource: Int, description: String?) {
    Icon(painterResource(resource), contentDescription = description)
}
