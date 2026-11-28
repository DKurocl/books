package dev.dkurocl.books

import android.os.Bundle
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.FragmentContainerView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication

@OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)
class ReaderActivity : AppCompatActivity() {
    private var publication: Publication? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // The navigator needs the reopened EPUB before its fragment can be recreated.
        // Its durable state is the book ID in the intent and the locator in Room.
        super.onCreate(null)
        val container = FragmentContainerView(this).apply { id = R.id.reader_container }
        setContentView(container, ViewGroup.LayoutParams(-1, -1))
        ViewCompat.setOnApplyWindowInsetsListener(container) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        val id = intent.getStringExtra("book") ?: return finish()
        val app = application as BooksApp
        lifecycleScope.launch {
            try {
                val book = app.catalog.find(id) ?: return@launch finish()
                withContext(Dispatchers.IO) {
                    publication = app.documents.open(app.documents.file(book.id))
                }
                val epub = requireNotNull(publication)
                val initial = book.locator?.let { Locator.fromJSON(JSONObject(it)) }
                val factory = EpubNavigatorFactory(epub).createFragmentFactory(initial)
                val reader = lifecycle.withResumed {
                    val fragment = factory.instantiate(classLoader, EpubNavigatorFragment::class.java.name) as EpubNavigatorFragment
                    supportFragmentManager.beginTransaction().replace(container.id, fragment).commitNow()
                    fragment
                }
                reader.addInputListener(org.readium.r2.navigator.util.DirectionalNavigationAdapter(reader))
                app.catalog.opened(id, System.currentTimeMillis())
                reader.currentLocator.collect { app.catalog.savePosition(id, it.toJSON().toString()) }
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
