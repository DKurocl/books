package dev.dkurocl.books

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CoverPicker(
    book: Book,
    search: suspend (Book, String) -> List<CoverOption>,
    thumbnail: suspend (Long) -> Bitmap,
    apply: suspend (Long?) -> Unit,
    close: () -> Unit
) {
    var draft by rememberSaveable { mutableStateOf(book.coverQuery) }
    var query by rememberSaveable { mutableStateOf(draft) }
    var attempt by remember { mutableIntStateOf(0) }
    var results by remember { mutableStateOf<List<CoverOption>?>(null) }
    var searchFailed by remember { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(book.coverId) }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    fun submit() {
        if (draft.isBlank() || saving) return
        focus.clearFocus()
        query = draft.trim()
        attempt++
    }
    fun save(id: Long?) {
        if (saving) return
        saving = true
        saveError = false
        scope.launch {
            try {
                apply(id)
                close()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                saveError = true
            } finally {
                saving = false
            }
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, query, attempt) {
        results = null
        searchFailed = false
        saveError = false
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (results != null || searchFailed) return@repeatOnLifecycle
            try {
                results = search(book, query)
                selected = selected?.takeIf { id -> results.orEmpty().any { it.id == id } }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                searchFailed = true
            }
        }
    }
    ModalBottomSheet(onDismissRequest = { if (!saving) close() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.88f).imePadding().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Find cover", style = MaterialTheme.typography.headlineMedium)
            OutlinedTextField(value = draft, onValueChange = { draft = it }, enabled = !saving,
                label = { Text("Search Open Library") }, modifier = Modifier.fillMaxWidth(),
                singleLine = true, shape = MaterialTheme.shapes.large,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }),
                trailingIcon = {
                    IconButton(onClick = ::submit, enabled = draft.isNotBlank() && !saving) {
                        Icon(painterResource(R.drawable.shelf_search), "Search covers")
                    }
                })
            val options = results
            if (options.isNullOrEmpty()) {
                Column(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    when {
                        searchFailed -> {
                            Text("Couldn’t reach Open Library.")
                            TextButton(onClick = ::submit) { Text("Try again") }
                        }
                        options == null -> CircularProgressIndicator()
                        else -> Text("No covers found. Try another title or author.")
                    }
                }
            } else {
                key(query, attempt) {
                    LazyVerticalGrid(GridCells.Adaptive(120.dp), Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(vertical = 4.dp)) {
                        items(options, key = { it.id }) { option ->
                            CoverTile(option, selected == option.id, !saving, thumbnail) {
                                focus.clearFocus()
                                selected = option.id
                                saveError = false
                            }
                        }
                    }
                }
            }
            if (saveError) Text("Couldn’t save this cover. Try again.", color = colors.error)
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                if (book.coverId != null) TextButton(onClick = { save(null) }, enabled = !saving) { Text("Restore original") }
                else Spacer(Modifier.width(1.dp))
                Button(onClick = { selected?.let { save(it) } },
                    enabled = !saving && options.orEmpty().any { it.id == selected && it.id != book.coverId }) {
                    Text(if (saving) "Saving…" else "Use cover")
                }
            }
        }
    }
}

@Composable
private fun CoverTile(option: CoverOption, selected: Boolean, enabled: Boolean,
                      load: suspend (Long) -> Bitmap, pick: () -> Unit) {
    var image by remember(option.id) { mutableStateOf<Bitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, option.id, attempt) {
        failed = false
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (image != null || failed) return@repeatOnLifecycle
            try {
                image = load(option.id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            }
        }
    }
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    Column(Modifier.clip(shape).selectable(selected, enabled = enabled && image != null,
        role = Role.RadioButton, onClick = pick).padding(3.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(.72f).clip(shape).background(colors.surfaceContainerHigh)
            .then(if (selected) Modifier.border(3.dp, colors.primary, shape) else Modifier).padding(6.dp),
            contentAlignment = Alignment.Center) {
            val cover = image
            when {
                cover != null -> Image(cover.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                failed -> TextButton(onClick = { attempt++ }, enabled = enabled) { Text("Retry image") }
                else -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            }
        }
        Text(option.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (option.edition.isNotBlank()) Text(option.edition, style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
