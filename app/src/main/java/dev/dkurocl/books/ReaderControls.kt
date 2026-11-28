package dev.dkurocl.books

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.epub.EpubLayout
import org.readium.r2.shared.publication.presentation.presentation
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Publication

internal data class Chapter(val title: String, val level: Int, val link: Link)

internal fun chaptersOf(publication: Publication): List<Chapter> = buildList {
    fun appendLinks(links: List<Link>, level: Int) {
        for (link in links) {
            add(Chapter(link.title?.takeIf { it.isNotBlank() } ?: "Section ${size + 1}", level, link))
            appendLinks(link.children, level + 1)
        }
    }
    appendLinks(publication.tableOfContents.ifEmpty { publication.readingOrder }, 0)
}

internal fun activeChapter(chapters: List<Chapter>, position: Locator): Int {
    val resource = position.href.toString().substringBefore('#')
    val candidates = chapters.indices.filter { chapters[it].link.href.toString().substringBefore('#') == resource }
    if (candidates.size == 1) return candidates.first()
    return candidates.firstOrNull { index ->
        val href = chapters[index].link.href.toString()
        href == position.href.toString() && '#' in href ||
            href.substringAfter('#', "").let { it.isNotEmpty() && it in position.locations.fragments }
    } ?: candidates.singleOrNull { chapters[it].title == position.title } ?: -1
}

private enum class Panel(val title: String, val icon: Int) {
    Contents("Contents", R.drawable.reader_contents),
    Bookmarks("Bookmarks", R.drawable.reader_bookmark),
    Search("Search", R.drawable.shelf_search),
    Appearance("Appearance", 0)
}

internal fun bookmarkAt(book: Book, position: Locator, chapters: List<Chapter>): Bookmark {
    val name = position.title?.takeIf { it.isNotBlank() }
        ?: chapters.firstOrNull { it.link.href.toString().substringBefore('#') == position.href.toString().substringBefore('#') }?.title
        ?: book.title
    val percent = position.locations.totalProgression?.let { kotlin.math.round(it * 100).toInt() }
    val excerpt = position.text.highlight?.trim()?.takeIf { it.isNotEmpty() }?.take(100)
    val label = listOfNotNull(name, percent?.let { "$it%" }, excerpt).joinToString(" · ")
    return Bookmark(book.id, position.toJSON().toString(), label, System.currentTimeMillis())
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderControls(
    visible: Boolean,
    chapters: List<Chapter>,
    reader: EpubNavigatorFragment,
    publication: Publication,
    catalog: Catalog,
    book: Book,
    appearance: ReadingAppearance,
    changeAppearance: (ReadingAppearance) -> Unit,
    keepVisible: Boolean,
    hide: () -> Unit,
    select: (Chapter) -> Boolean,
    navigate: (Locator, Boolean) -> Boolean,
    afterJump: () -> Unit
) {
    var panel by remember { mutableStateOf<Panel?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun jump(moved: Boolean) {
        if (moved) {
            panel = null
            afterJump()
        } else Toast.makeText(context, "Couldn’t open that passage.", Toast.LENGTH_SHORT).show()
    }
    fun store(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: android.database.SQLException) {
                Toast.makeText(context, "Couldn’t update bookmarks.", Toast.LENGTH_SHORT).show()
            }
        }
    }
    BackHandler(enabled = visible && panel == null && !keepVisible, onBack = hide)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        AnimatedVisibility(visible, enter = fadeIn() + slideInVertically { it / 3 },
            exit = fadeOut() + slideOutVertically { it / 3 }) {
            Surface(modifier = Modifier.padding(bottom = 12.dp), shape = CircleShape,
                shadowElevation = 4.dp, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Row(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Panel.entries.forEach { action ->
                        if (action == Panel.Appearance && publication.metadata.presentation.layout == EpubLayout.FIXED) return@forEach
                        if (action == Panel.Appearance) {
                            FilledTonalIconButton(onClick = { panel = action }) {
                                Text("Aa", Modifier.semantics { contentDescription = action.title },
                                    style = MaterialTheme.typography.titleMedium)
                            }
                        } else IconButton(onClick = { panel = action }) {
                            Icon(painterResource(action.icon), action.title)
                        }
                    }
                }
            }
        }
    }
    val active = panel ?: return
    ModalBottomSheet(onDismissRequest = { panel = null },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, bottom = 8.dp).heightIn(min = 48.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(active.title, style = MaterialTheme.typography.headlineMedium)
            if (active == Panel.Appearance) TextButton(onClick = { changeAppearance(ReadingAppearance()) },
                enabled = appearance != ReadingAppearance()) { Text("Reset") }
        }
        when (active) {
            Panel.Contents -> {
                val position by reader.currentLocator.collectAsStateWithLifecycle()
                val activeIndex = remember(position, chapters) { activeChapter(chapters, position) }
                val listState = rememberLazyListState(initialFirstVisibleItemIndex = activeIndex.coerceAtLeast(0))
                LazyColumn(state = listState, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp)) {
                    itemsIndexed(chapters) { index, chapter ->
                        val current = index == activeIndex
                        Text(chapter.title, Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                            .background(if (current) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                            .clickable { jump(select(chapter)) }.semantics { selected = current }
                            .padding(start = (16 + chapter.level.coerceAtMost(4) * 14).dp,
                                end = 16.dp, top = 14.dp, bottom = 14.dp),
                            color = if (current) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                            style = if (current) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            Panel.Bookmarks -> {
                val marks by remember(book.id) { catalog.bookmarks(book.id) }.collectAsStateWithLifecycle(initialValue = null)
                val position by reader.currentLocator.collectAsStateWithLifecycle()
                val mark = remember(position) { bookmarkAt(book, position, chapters) }
                BookmarkSheet(marks, mark,
                    save = { store { catalog.saveBookmark(it) } },
                    remove = { store { catalog.removeBookmark(it) } },
                    select = { saved ->
                        val locator = Locator.fromJSON(JSONObject(saved.locator))
                        jump(locator != null && navigate(locator, false))
                    })
            }
            Panel.Appearance -> AppearanceSheet(appearance, changeAppearance)
            Panel.Search -> SearchSheet(publication::findPassages) { jump(navigate(it, true)) }
        }
    }
}
