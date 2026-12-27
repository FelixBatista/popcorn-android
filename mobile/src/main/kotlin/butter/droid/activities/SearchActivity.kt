// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.activities

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.database.MatrixCursor
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.BaseColumns
import android.speech.RecognizerIntent
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Toast
import androidx.appcompat.widget.SearchView
import androidx.appcompat.widget.Toolbar
import androidx.cursoradapter.widget.SimpleCursorAdapter
import butter.droid.MobileButterApplication
import butter.droid.R
import butter.droid.activities.base.ButterBaseActivity
import butter.droid.base.providers.media.AndroidCatalogDiscovery
import butter.droid.base.providers.media.DiscoveryFiltersDialog
import butter.droid.base.providers.media.models.Media
import butter.droid.base.utils.LibraryStore
import butter.droid.fragments.SearchResultsFragment
import butter.droid.utils.ToolbarUtils
import org.popcorntime.shared.DiscoveryFilter
import org.popcorntime.shared.SearchQuery
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Search suggestions and filters use the same local catalog index as the results. */
class SearchActivity : ButterBaseActivity() {
    private var fragment: SearchResultsFragment? = null
    private var search: SearchView? = null
    private var filters = DiscoveryFilter()
    private var suggestions: SimpleCursorAdapter? = null
    private var suggestionProfile: String? = null
    private var suggestionQuery: String? = null
    private var suggestionGeneration = 0
    private val main = Handler(Looper.getMainLooper())
    private val suggestionWorker = Executors.newSingleThreadExecutor()
    private var suggestionTask: Runnable? = null
    private var suggestionWork: Future<*>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        MobileButterApplication.getAppContext().component.inject(this)
        super.onCreate(savedInstanceState)
        initializeLayout(R.layout.activity_search)
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        val input = findViewById<SearchView>(R.id.searchview)
        search = input
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        setShowCasting(true)
        ToolbarUtils.updateToolbarHeight(this, toolbar)
        if (savedInstanceState == null) {
            @Suppress("DEPRECATION")
            val media = intent.getParcelableExtra<Media>(EXTRA_SIMILAR)
            fragment = SearchResultsFragment.newInstance(media)
            supportFragmentManager.beginTransaction().replace(R.id.fragment, checkNotNull(fragment)).commitNow()
        } else {
            fragment = supportFragmentManager.findFragmentById(R.id.fragment) as? SearchResultsFragment
            filters = DiscoveryFilter(savedInstanceState.getString("genre"), savedInstanceState.getString("year"),
                savedInstanceState.getString("certification"))
        }

        if (intent.hasExtra(EXTRA_SIMILAR)) {
            input.visibility = View.GONE
            supportActionBar?.title = getString(R.string.plan3_similar)
            return
        }
        input.onActionViewExpanded()
        suggestions = SimpleCursorAdapter(this, android.R.layout.simple_list_item_1, null,
            arrayOf("suggest_text_1"), intArrayOf(android.R.id.text1), 0)
        input.suggestionsAdapter = suggestions
        input.setOnSuggestionListener(object : SearchView.OnSuggestionListener {
            override fun onSuggestionSelect(position: Int) = false
            override fun onSuggestionClick(position: Int): Boolean {
                val cursor = suggestions?.cursor ?: return false
                if (!cursor.moveToPosition(position)) return false
                input.setQuery(cursor.getString(cursor.getColumnIndexOrThrow("suggest_text_1")), true)
                return true
            }
        })
        input.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean {
                clearSuggestions()
                fragment?.submit(query.orEmpty(), filters, immediate = true)
                input.clearFocus()
                return true
            }
            override fun onQueryTextChange(query: String?): Boolean {
                val value = query.orEmpty()
                updateSuggestions(value)
                fragment?.submit(value, filters)
                return true
            }
        })
    }

    private fun updateSuggestions(value: String) {
        if (suggestions == null) return
        val query = SearchQuery.normalize(value)
        val profile = LibraryStore.activeProfileId(this)
        if (query == suggestionQuery && profile == suggestionProfile) return
        clearSuggestions()
        suggestionQuery = query
        suggestionProfile = profile
        if (query.isEmpty()) return
        val generation = suggestionGeneration
        val app = applicationContext
        val currentFilters = filters
        val task = Runnable {
            suggestionWork = suggestionWorker.submit {
                val titles = runCatching {
                    AndroidCatalogDiscovery.search(app, query, currentFilters, profile)
                        .mapNotNull { it.title }.distinct().take(6)
                }.getOrDefault(emptyList())
                main.post {
                    if (generation != suggestionGeneration || isFinishing || isDestroyed ||
                        profile != LibraryStore.activeProfileId(this)) return@post
                    val cursor = MatrixCursor(arrayOf(BaseColumns._ID, "suggest_text_1"))
                    titles.forEachIndexed { index, title -> cursor.addRow(arrayOf(index, title)) }
                    suggestions?.changeCursor(cursor) ?: cursor.close()
                }
            }
        }
        suggestionTask = task
        main.postDelayed(task, 150)
    }

    private fun clearSuggestions() {
        suggestionGeneration++
        suggestionTask?.let(main::removeCallbacks)
        suggestionTask = null
        suggestionWork?.cancel(true)
        suggestionWork = null
        suggestionQuery = null
        suggestions?.changeCursor(null)
    }

    override fun onResume() {
        super.onResume()
        if (suggestions != null && suggestionProfile != LibraryStore.activeProfileId(this)) {
            updateSuggestions(search?.query?.toString().orEmpty())
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        if (intent.hasExtra(EXTRA_SIMILAR)) return true
        menu.add(0, FILTERS, 0, R.string.plan3_search_filters).apply {
            setIcon(android.R.drawable.ic_menu_manage)
            setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }
        val voice = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        if (voice.resolveActivity(packageManager) != null) {
            menu.add(0, VOICE, 1, R.string.plan3_voice_search).apply {
                setIcon(android.R.drawable.ic_btn_speak_now)
                setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            }
        }
        return true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("genre", filters.genre)
        outState.putString("year", filters.year)
        outState.putString("certification", filters.certification)
        super.onSaveInstanceState(outState)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == VOICE && resultCode == Activity.RESULT_OK) {
            data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { search?.setQuery(it, true) }
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> { onHomePressed(); return true }
            FILTERS -> {
                DiscoveryFiltersDialog.show(this, filters) { value ->
                    filters = value
                    clearSuggestions()
                    updateSuggestions(search?.query?.toString().orEmpty())
                    fragment?.submit(search?.query?.toString().orEmpty(), filters, immediate = true)
                }
                return true
            }
            VOICE -> {
                val voice = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                try { @Suppress("DEPRECATION") startActivityForResult(voice, VOICE) }
                catch (_: ActivityNotFoundException) { Toast.makeText(this, R.string.unknown_error, Toast.LENGTH_SHORT).show() }
                return true
            }
        }
        return super.onOptionsItemSelected(item)
    }

    override fun onDestroy() {
        clearSuggestions()
        main.removeCallbacksAndMessages(null)
        suggestionWorker.shutdownNow()
        suggestions = null
        search = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PROVIDER = "extra_provider"
        private const val EXTRA_SIMILAR = "similar"
        private const val FILTERS = 7101
        private const val VOICE = 7102
        @JvmStatic fun startActivity(activity: Activity): Intent =
            Intent(activity, SearchActivity::class.java).apply { activity.startActivity(this) }
        @JvmStatic fun startSimilar(context: Context, media: Media) {
            context.startActivity(Intent(context, SearchActivity::class.java).putExtra(EXTRA_SIMILAR, media))
        }
    }
}
