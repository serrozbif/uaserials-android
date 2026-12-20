package ua.serials.client

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.jsoup.HttpStatusException
import java.io.IOException

private const val MIN_YEAR = 1980
private val yearPattern = Regex("/best/(\\d{4})/")
private fun yearOf(url: String) = yearPattern.find(url)?.groupValues?.get(1)?.toIntOrNull()

enum class Screen { Home, Category, Search, Saved, Collections }

data class CatalogState(
    val home: List<Shelf> = emptyList(),
    val homeError: Boolean = false,
    val screen: Screen = Screen.Home,
    val heading: String = "",
    val page: Page = Page(emptyList()),
    val loading: Boolean = false,
    val failed: Boolean = false,
    val selected: Movie? = null,
    val info: Info? = null,
    val section: String? = null,
    val genre: Genre? = null,
    val year: Int? = null,
    val byRating: Boolean = false,
    val collections: List<Collection> = emptyList(),
    val collectionsFailed: Boolean = false,
    val parent: Screen = Screen.Home,
) {
    /** Category pages are rating-ordered when a year is chosen or "all years" rating mode is on; search has its own switch. */
    val sortedByRating get() = if (screen == Screen.Search) byRating else year != null || byRating
    /** Rating mode without a year: the newest year's ranking, then the next older year, and so on. */
    val allYearsRanked get() = screen != Screen.Search && section != null && year == null && byRating
}

class CatalogModel(private val catalog: Catalog = SiteCatalog()) : ViewModel() {
    private val state = MutableStateFlow(CatalogState())
    val ui = state.asStateFlow()
    private var listing: Job? = null
    private var details: Job? = null
    private val known = MutableStateFlow<Map<String, String>>(emptyMap())
    private val pending = mutableSetOf<String>()
    private val gate = Semaphore(2)

    /** IMDb ratings by page URL; the listings themselves do not carry them. */
    val ratings = known.asStateFlow()

    init { refresh(); loadCollections() }

    fun refresh() {
        state.update { it.copy(homeError = false) }
        viewModelScope.launch {
            try {
                val shelves = catalog.home()
                state.update { it.copy(home = shelves) }
            } catch (_: IOException) {
                state.update { it.copy(homeError = true) }
            }
        }
    }

    fun loadCollections() {
        if (state.value.collections.isNotEmpty()) return
        state.update { it.copy(collectionsFailed = false) }
        viewModelScope.launch {
            try {
                val all = catalog.collections()
                state.update { it.copy(collections = all) }
            } catch (_: IOException) {
                state.update { it.copy(collectionsFailed = true) }
            }
        }
    }

    fun open(screen: Screen, shelf: Shelf? = null, parent: Screen = Screen.Home) {
        listing?.cancel()
        state.update {
            CatalogState(it.home, it.homeError, screen, shelf?.title.orEmpty(), Page(emptyList(), shelf?.url),
                section = shelf?.url?.let(Filters::section), collections = it.collections,
                collectionsFailed = it.collectionsFailed, parent = parent)
        }
        if (screen == Screen.Collections) loadCollections()
        if (shelf != null) load()
    }

    fun openCollection(collection: Collection) =
        open(Screen.Category, Shelf(collection.title, collection.url, emptyList()), Screen.Collections)

    /** One step back: from a collection to the list of collections, otherwise to the home screen. */
    fun back() = open(state.value.parent)

    fun filter(genre: Genre?, year: Int?, byRating: Boolean = false) {
        val section = state.value.section ?: return
        listing?.cancel()
        val ranked = byRating && year == null
        state.update {
            it.copy(genre = genre, year = year, byRating = ranked,
                page = Page(emptyList(), Filters.url(section, genre, year ?: Filters.years().first().takeIf { ranked })),
                loading = false, failed = false)
        }
        load()
    }

    fun search(query: String) {
        if (query.isBlank()) return
        listing?.cancel()
        state.update {
            it.copy(heading = query.trim(), page = Page(emptyList(), searchUrl(query, it.byRating)),
                loading = false, failed = false)
        }
        load()
    }

    fun sort(byRating: Boolean) {
        val now = state.value
        when {
            now.screen == Screen.Search -> {
                state.update { it.copy(byRating = byRating) }
                if (now.heading.isNotBlank()) search(now.heading)
            }
            now.section != null -> filter(now.genre, if (byRating) now.year else null, byRating)
        }
    }

    /** Fetches a title's rating once, a few at a time, for tiles that are on screen. */
    fun rate(movie: Movie) {
        if (movie.rating.isNotBlank() || movie.url in known.value || !pending.add(movie.url)) return
        viewModelScope.launch {
            try {
                val rating = gate.withPermit { catalog.rating(movie) }
                known.update { it + (movie.url to rating) }
            } catch (_: IOException) {
            } finally {
                pending.remove(movie.url)
            }
        }
    }

    fun load() {
        if (state.value.loading) return
        val url = state.value.page.next ?: return
        listing = viewModelScope.launch {
            state.update { it.copy(loading = true, failed = false) }
            try {
                val ranked = state.value.allYearsRanked
                val section = state.value.section
                val genre = state.value.genre
                fun older(link: String) = if (ranked && section != null) yearOf(link)?.takeIf { it > MIN_YEAR }
                    ?.let { Filters.url(section, genre, it - 1) } else null
                var target = url
                var result: Page
                while (true) {
                    try {
                        result = catalog.page(target)
                        break
                    } catch (e: IOException) {
                        // A year without titles (404 or an empty page) is skipped in all-years mode.
                        val empty = e is HttpStatusException && e.statusCode == 404 || e.message == "Missing cards"
                        target = if (empty) older(target) ?: throw e else throw e
                    }
                }
                val link = target
                state.update {
                    val all = (it.page.movies + result.movies).distinctBy(Movie::url)
                    it.copy(page = Page(all, result.next?.takeUnless { n -> n == link } ?: older(link)), loading = false)
                }
            } catch (_: IOException) {
                state.update { it.copy(loading = false, failed = true) }
            }
        }
    }

    fun select(movie: Movie?) {
        details?.cancel()
        state.update { it.copy(selected = movie, info = null) }
        if (movie == null) return
        details = viewModelScope.launch {
            val data = try { catalog.info(movie) } catch (_: IOException) { Info("", "", "") }
            if (data.rating.isNotBlank()) known.update { it + (movie.url to data.rating) }
            state.update { it.copy(info = data) }
        }
    }
}
