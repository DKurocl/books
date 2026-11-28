package dev.dkurocl.books

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderControls(
    visible: Boolean,
    chapters: List<Chapter>,
    keepVisible: Boolean,
    hide: () -> Unit,
    select: (Chapter) -> Boolean
) {
    var contents by remember { mutableStateOf(false) }
    BackHandler(enabled = visible && !contents && !keepVisible, onBack = hide)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        AnimatedVisibility(visible) {
            Surface(
                onClick = { contents = true },
                modifier = Modifier.padding(bottom = 12.dp),
                shape = CircleShape, shadowElevation = 3.dp,
                color = MaterialTheme.colorScheme.secondaryContainer
            ) {
                Row(Modifier.padding(horizontal = 20.dp).heightIn(min = 52.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(painterResource(R.drawable.reader_contents), null)
                    Text("Contents", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
    if (contents) {
        ModalBottomSheet(onDismissRequest = { contents = false }) {
            Text("Contents", Modifier.padding(start = 24.dp, bottom = 12.dp),
                style = MaterialTheme.typography.headlineSmall)
            LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
                items(chapters) { chapter ->
                    Text(chapter.title,
                        modifier = Modifier.fillMaxWidth()
                            .clickable { if (select(chapter)) contents = false }
                            .padding(start = (24 + chapter.level.coerceAtMost(4) * 14).dp,
                                end = 24.dp, top = 14.dp, bottom = 14.dp),
                        style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}
