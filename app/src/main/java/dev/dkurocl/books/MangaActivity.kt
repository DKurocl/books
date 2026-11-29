package dev.dkurocl.books

import android.graphics.Bitmap
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

class MangaActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.BLACK)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        val id = intent.getStringExtra("book") ?: return finish()
        val app = application as BooksApp
        val preferences = getSharedPreferences("manga", MODE_PRIVATE)
        setContent {
            BooksTheme {
                var volume by remember { mutableStateOf<MangaVolume?>(null) }
                var book by remember { mutableStateOf<Book?>(null) }
                var rtl by remember { mutableStateOf(preferences.getBoolean("rtl", true)) }
                LaunchedEffect(id) {
                    var opened: MangaVolume? = null
                    try {
                        val record = app.catalog.find(id)
                        if (record == null || !record.manga) { finish(); return@LaunchedEffect }
                        withContext(Dispatchers.IO) { opened = MangaVolume.open(app.documents.file(id, true)) }
                        app.catalog.opened(id, System.currentTimeMillis())
                        book = record
                        volume = opened
                        awaitCancellation()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        Toast.makeText(this@MangaActivity, "Couldn’t open this volume.", Toast.LENGTH_LONG).show()
                        finish()
                    } finally {
                        withContext(Dispatchers.IO + NonCancellable) { opened?.close() }
                    }
                }
                val current = book
                val archive = volume
                if (current != null && archive != null) {
                    MangaReader(current, archive, rtl, { value ->
                        rtl = value
                        preferences.edit().putBoolean("rtl", value).apply()
                    }, { location -> app.catalog.savePosition(id, location) }, ::finish, { shown ->
                        if (shown) controller.show(WindowInsetsCompat.Type.systemBars())
                        else controller.hide(WindowInsetsCompat.Type.systemBars())
                    })
                } else Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        }
    }
}

@Composable
internal fun MangaReader(book: Book, volume: MangaVolume, rtl: Boolean, setRtl: (Boolean) -> Unit,
                         save: suspend (String) -> Unit, exit: () -> Unit, systemBars: (Boolean) -> Unit) {
    val count = volume.pages.size
    val pager = rememberPagerState(initialPage = mangaPage(book.locator, count)) { count }
    val scope = rememberCoroutineScope()
    var controls by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(controls) { systemBars(controls) }
    val saveLatest by rememberUpdatedState(save)
    LaunchedEffect(pager) {
        var previous = book.locator
        suspend fun persist(page: Int) {
            val location = mangaPosition(page, count)
            if (location != previous) withContext(NonCancellable) {
                saveLatest(location)
                previous = location
            }
        }
        try { snapshotFlow { pager.settledPage }.collect { persist(it) } }
        finally { persist(pager.settledPage) }
    }
    fun turn(delta: Int) {
        val page = (pager.currentPage + delta).coerceIn(0, count - 1)
        scope.launch { pager.animateScrollToPage(page) }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            HorizontalPager(pager, Modifier.fillMaxSize(), reverseLayout = rtl) { index ->
                MangaPage(volume, index, center = { controls = !controls }, edge = { left ->
                    turn(if (left == rtl) 1 else -1)
                })
            }
        }
        if (controls) {
            Surface(Modifier.align(Alignment.TopCenter).fillMaxWidth(), tonalElevation = 2.dp) {
                Row(Modifier.padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = exit) { Icon(painterResource(R.drawable.shelf_back), "Back to library") }
                    Text(book.title, style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), tonalElevation = 2.dp) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    var scrub by remember { mutableStateOf<Float?>(null) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("Page ${(scrub?.roundToInt() ?: pager.currentPage) + 1} of $count",
                            style = MaterialTheme.typography.labelLarge)
                        TextButton(onClick = { setRtl(!rtl) }) { Text(if (rtl) "Right to left" else "Left to right") }
                    }
                    if (count > 1) Slider(value = scrub ?: pager.currentPage.toFloat(),
                        onValueChange = { scrub = it }, valueRange = 0f..(count - 1).toFloat(),
                        onValueChangeFinished = {
                            val target = scrub?.roundToInt()
                            if (target != null) scope.launch { pager.scrollToPage(target) }
                            scrub = null
                        })
                }
            }
        }
    }
}

@Composable
private fun MangaPage(volume: MangaVolume, index: Int, center: () -> Unit, edge: (Boolean) -> Unit) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var retry by remember { mutableIntStateOf(0) }
    var bitmap by remember(volume, index) { mutableStateOf<Bitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    val requestedEdge = (maxOf(size.width, size.height).coerceAtMost(2048) * 2).coerceAtMost(3072)
    LaunchedEffect(volume, index, requestedEdge, retry) {
        if (requestedEdge == 0) return@LaunchedEffect
        failed = false
        bitmap = try { withContext(Dispatchers.IO) { volume.image(index, requestedEdge) } }
            catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        failed = bitmap == null
    }
    val transform = rememberTransformableState { zoom, pan, _ ->
        val next = (scale * zoom).coerceIn(1f, 4f)
        val image = bitmap
        if (image != null && size.width > 0 && size.height > 0) {
            val fit = min(size.width.toFloat() / image.width, size.height.toFloat() / image.height)
            val dx = ((image.width * fit * next - size.width) / 2).coerceAtLeast(0f)
            val dy = ((image.height * fit * next - size.height) / 2).coerceAtLeast(0f)
            offset = Offset((offset.x + pan.x).coerceIn(-dx, dx), (offset.y + pan.y).coerceIn(-dy, dy))
        }
        scale = next
    }
    val onEdge by rememberUpdatedState(edge)
    val onCenter by rememberUpdatedState(center)
    Box(Modifier.fillMaxSize().onSizeChanged { size = it }.clipToBounds()
        .transformable(state = transform, canPan = { scale > 1f })
        .pointerInput(index) {
            detectTapGestures(onDoubleTap = { scale = if (scale > 1f) 1f else 2f; offset = Offset.Zero },
                onTap = { tap ->
                    when {
                        scale == 1f && tap.x < size.width * .25f -> onEdge(true)
                        scale == 1f && tap.x > size.width * .75f -> onEdge(false)
                        else -> onCenter()
                    }
                })
        }, contentAlignment = Alignment.Center) {
        val page = bitmap
        when {
            page != null -> Image(page.asImageBitmap(), "Page ${index + 1}", Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
            }, contentScale = ContentScale.Fit)
            failed -> FilledTonalButton(onClick = { retry++ }) { Text("Couldn’t read page · Retry") }
            else -> CircularProgressIndicator(Modifier.size(28.dp))
        }
    }
}
