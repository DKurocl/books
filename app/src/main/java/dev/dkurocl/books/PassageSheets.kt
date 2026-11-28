package dev.dkurocl.books

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import org.readium.r2.shared.publication.Locator

@Composable
internal fun BookmarkSheet(
    marks: List<Bookmark>?, current: Bookmark, save: (Bookmark) -> Unit,
    remove: (Bookmark) -> Unit, select: (Bookmark) -> Unit
) {
    val saved = marks?.any { it.locator == current.locator } == true
    FilledTonalButton(onClick = { save(current) }, enabled = marks != null && !saved,
        modifier = Modifier.padding(horizontal = 24.dp)) {
        Icon(painterResource(R.drawable.reader_bookmark), null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(if (saved) "Position saved" else "Save current position")
    }
    LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(marks.orEmpty(), key = { it.locator }) { mark ->
            Surface(onClick = { select(mark) }, shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(mark.label, Modifier.weight(1f).padding(vertical = 14.dp),
                        style = MaterialTheme.typography.bodyLarge)
                    IconButton(onClick = { remove(mark) }) {
                        Icon(painterResource(R.drawable.reader_remove), "Remove bookmark: ${mark.label}")
                    }
                }
            }
        }
    }
}

@Composable
internal fun SearchSheet(find: (String) -> Flow<List<Locator>>, select: (Locator) -> Unit) {
    var query by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true,
        label = { Text("Find in book") }, modifier = Modifier.fillMaxWidth()
            .padding(horizontal = 24.dp).focusRequester(focus), shape = MaterialTheme.shapes.large,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search))
    LaunchedEffect(Unit) { focus.requestFocus() }
    val term = query.trim()
    if (term.isNotEmpty()) key(term) {
        SearchResults(term, find, select)
    }
}

@Composable
private fun SearchResults(term: String, find: (String) -> Flow<List<Locator>>, select: (Locator) -> Unit) {
    val hits = remember { mutableStateListOf<Locator>() }
    val next = remember { Channel<Unit>(Channel.CONFLATED) }
    var more by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(true) }
    var failure by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        running = true
        failure = false
        hits.clear()
        delay(250)
        var limit = 40
        try {
            find(term).collect { batch ->
                var offset = 0
                while (offset < batch.size) {
                    if (hits.size == limit) {
                        more = true
                        next.receive()
                        more = false
                        limit += 40
                    }
                    val end = minOf(batch.size, offset + limit - hits.size)
                    hits.addAll(batch.subList(offset, end))
                    offset = end
                }
            }
        } catch (_: IOException) {
            failure = true
        } finally {
            running = false
        }
    }
    LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(hits) { hit ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable { select(hit) }
                .padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                hit.title?.let { Text(it, style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary) }
                Text(buildAnnotatedString {
                    val before = hit.text.before.orEmpty()
                    if (before.length > 60) append("…")
                    append(before.takeLast(60))
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer,
                        background = MaterialTheme.colorScheme.primaryContainer)) { append(hit.text.highlight ?: term) }
                    val after = hit.text.after.orEmpty()
                    append(after.take(90))
                    if (after.length > 90) append("…")
                }, style = MaterialTheme.typography.bodyMedium)
            }
        }
        item {
            Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                when {
                    failure -> TextButton(onClick = { attempt++ }) { Text("Couldn’t finish search · Retry") }
                    more -> TextButton(onClick = { if (more) { more = false; next.trySend(Unit) } }) { Text("More results") }
                    running -> LinearProgressIndicator()
                    hits.isEmpty() -> Text("No matches")
                }
            }
        }
    }
}
