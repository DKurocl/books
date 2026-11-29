package dev.dkurocl.books

import android.os.Bundle
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import android.view.Gravity
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.FragmentContainerView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.withResumed
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.input.InputListener
import org.readium.r2.navigator.input.TapEvent
import org.readium.r2.navigator.util.DirectionalNavigationAdapter
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication

@OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)
class ReaderActivity : AppCompatActivity() {
    private var publication: Publication? = null

    private var positions: StateFlow<Locator>? = null
    private var returnLocation by mutableStateOf<String?>(null)

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("searchOrigin", returnLocation)
        positions?.let { outState.putString("readingPosition", it.value.toJSON().toString()) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // The navigator needs the reopened EPUB before its fragment can be recreated.
        // Its durable state is the book ID in the intent and the locator in Room.
        super.onCreate(null)
        returnLocation = savedInstanceState?.getString("searchOrigin")
        val container = FragmentContainerView(this).apply { id = R.id.reader_container }
        val root = FrameLayout(this)
        root.addView(container, FrameLayout.LayoutParams(-1, -1))
        val controls = ComposeView(this)
        root.addView(controls, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(root, ViewGroup.LayoutParams(-1, -1))
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        val id = intent.getStringExtra("book") ?: return finish()
        val app = application as BooksApp
        lifecycleScope.launch {
            try {
                val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
                var appearance by mutableStateOf(app.currentAppearance())
                fun applyPageColor(theme: PageTheme) {
                    val color = theme.resolve(dark).backgroundColor
                    root.setBackgroundColor(color)
                    val light = ColorUtils.calculateLuminance(color) > 0.45
                    WindowCompat.getInsetsController(window, root).apply {
                        isAppearanceLightStatusBars = light
                        isAppearanceLightNavigationBars = light
                    }
                }
                applyPageColor(appearance.theme)
                val book = app.catalog.find(id) ?: return@launch finish()
                withContext(Dispatchers.IO) {
                    publication = app.documents.open(app.documents.file(book.id))
                }
                val epub = requireNotNull(publication)
                val persisted = book.locator?.let { Locator.fromJSON(JSONObject(it)) }
                val initial = savedInstanceState?.getString("readingPosition")?.let { Locator.fromJSON(JSONObject(it)) } ?: persisted
                val factory = EpubNavigatorFactory(epub).createFragmentFactory(initial,
                    initialPreferences = appearance.preferences(dark))
                val reader = lifecycle.withResumed {
                    val fragment = factory.instantiate(classLoader, EpubNavigatorFragment::class.java.name) as EpubNavigatorFragment
                    supportFragmentManager.beginTransaction().replace(container.id, fragment).commitNow()
                    fragment
                }
                val accessibility = getSystemService(AccessibilityManager::class.java)
                var controlsVisible by mutableStateOf(accessibility.isTouchExplorationEnabled)
                reader.addInputListener(DirectionalNavigationAdapter(reader))
                reader.addInputListener(object : InputListener {
                    override fun onTap(event: TapEvent): Boolean {
                        val fraction = event.point.x / reader.publicationView.width.coerceAtLeast(1)
                        if (fraction !in 0.3f..0.7f) return false
                        controlsVisible = !controlsVisible || accessibility.isTouchExplorationEnabled
                        return true
                    }
                })
                val chapters = chaptersOf(epub)
                controls.setContent {
                    BooksTheme {
                        BackHandler(enabled = returnLocation != null) {
                            val origin = returnLocation?.let { Locator.fromJSON(JSONObject(it)) }
                            if (origin != null && reader.go(origin)) controlsVisible = accessibility.isTouchExplorationEnabled
                            returnLocation = null
                        }
                        ReaderControls(controlsVisible, chapters, reader, epub, app.catalog, book,
                            appearance = appearance,
                            changeAppearance = { chosen ->
                                if (chosen.theme != appearance.theme) applyPageColor(chosen.theme)
                                appearance = chosen
                                reader.submitPreferences(chosen.preferences(dark))
                                app.persistAppearance(chosen)
                            },
                            hide = { controlsVisible = false },
                            keepVisible = accessibility.isTouchExplorationEnabled,
                            select = { chapter -> reader.go(chapter.link) },
                            navigate = { locator, fromSearch ->
                                val origin = reader.currentLocator.value
                                reader.go(locator).also { moved ->
                                    if (moved && fromSearch && returnLocation == null) {
                                        returnLocation = origin.toJSON().toString()
                                    }
                                }
                            },
                            afterJump = { controlsVisible = accessibility.isTouchExplorationEnabled }
                        )
                    }
                }
                val locations = reader.currentLocator
                positions = locations
                val progress = ReadingProgress(persisted) { position ->
                    app.catalog.savePosition(id, position.toJSON().toString())
                }
                app.catalog.opened(id, System.currentTimeMillis())
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { progress.track(locations) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(this@ReaderActivity, "Couldn’t open this book.", Toast.LENGTH_LONG).show()
                finish()
            } finally {
                if (lifecycle.currentState == Lifecycle.State.DESTROYED) release()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        release()
    }

    private fun release() {
        publication?.close()
        publication = null
    }
}
