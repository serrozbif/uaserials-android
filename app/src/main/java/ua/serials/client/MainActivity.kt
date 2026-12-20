package ua.serials.client

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

fun Context.isTv() = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
    resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION

class MainActivity : ComponentActivity(), Actions {
    private val model by viewModels<CatalogModel>()
    private var picker by mutableStateOf<PickerRequest?>(null)
    private lateinit var env: UiEnv
    private lateinit var header: HeaderView
    private lateinit var home: HomeScreen
    private lateinit var listing: ListingScreen
    private lateinit var collections: CollectionsScreen
    private lateinit var ambient: AmbientView
    private var shown: Screen? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = androidx.activity.SystemBarStyle.dark(0))
        val favorites = Favorites(this)
        val players = VideoPlayers(this)
        val progress = Progress(this)
        val history = History(this)
        val tv = isTv()
        env = UiEnv(this, tv, this)
        env.onFocus = { card -> ambient.tint(card.ambient) }
        ambient = AmbientView(this)
        header = HeaderView(env)
        home = HomeScreen(env)
        listing = ListingScreen(env)
        collections = CollectionsScreen(env)
        home.header = header

        val screens = FrameLayout(this).apply {
            addView(home, FrameLayout.LayoutParams(-1, -1))
            addView(listing, FrameLayout.LayoutParams(-1, -1))
            addView(collections, FrameLayout.LayoutParams(-1, -1))
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(header, LinearLayout.LayoutParams(-1, -2))
            addView(screens, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        val dialogs = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                DialogHost(this@MainActivity, model, favorites, players, progress, history, tv, picker, { picker = null }) { launchSite(it) }
            }
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(Pal.INK)
            addView(ambient, FrameLayout.LayoutParams(-1, -1))
            addView(column, FrameLayout.LayoutParams(-1, -1))
            addView(dialogs, FrameLayout.LayoutParams(-2, -2))
        }
        val top = if (tv) env.px(14f) else 0
        ViewCompat.setOnApplyWindowInsetsListener(column) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top + top, bars.right, bars.bottom)
            insets
        }
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    model.ui.value.selected != null -> model.select(null)
                    model.ui.value.screen != Screen.Home -> model.back()
                    else -> { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
                }
            }
        })

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(model.ui, favorites.movies, history.movies) { s, f, h -> Triple(s, f, h) }
                        .collect { (s, f, h) -> render(s, f, h) }
                }
                launch { model.ratings.collect { env.ratings = it } }
            }
        }
    }

    private fun render(state: CatalogState, favorites: List<Movie>, recent: List<Movie>) {
        val screen = state.screen
        val changed = screen != shown
        if (changed) {
            shown = screen
            home.visibility = if (screen == Screen.Home) View.VISIBLE else View.GONE
            collections.visibility = if (screen == Screen.Collections) View.VISIBLE else View.GONE
            listing.visibility = if (screen == Screen.Home || screen == Screen.Collections) View.GONE else View.VISIBLE
            ambient.tint(Pal.INK)
            if (screen == Screen.Home) header.bindHome()
            else header.bindBack(title(state))
        } else if (screen == Screen.Category) {
            header.bindBack(title(state))
        }
        when (screen) {
            Screen.Home -> home.bind(state, recent)
            Screen.Collections -> collections.bind(state)
            else -> listing.bind(state, favorites)
        }
        if (changed && tvFocusHeader(screen)) header.focusBack()
    }

    private fun tvFocusHeader(screen: Screen) = env.tv && screen == Screen.Search

    private fun title(state: CatalogState) = when (state.screen) {
        Screen.Search -> "Пошук"
        Screen.Saved -> "Обране"
        Screen.Collections -> "Добірки"
        else -> state.heading
    }

    private fun launchSite(url: String) {
        startActivity(Intent(this, PlayerActivity::class.java).putExtra("url", url))
    }

    override fun open(screen: Screen) = model.open(screen)
    override fun openShelf(shelf: Shelf) = model.open(Screen.Category, shelf)
    override fun select(movie: Movie) = model.select(movie)
    override fun openCollection(collection: Collection) = model.openCollection(collection)
    override fun back() = model.back()
    override fun refresh() = model.refresh()
    override fun loadMore() = model.load()
    override fun loadCollections() = model.loadCollections()
    override fun search(query: String) = model.search(query)
    override fun filter(genre: Genre?, year: Int?, byRating: Boolean) = model.filter(genre, year, byRating)
    override fun sort(byRating: Boolean) = model.sort(byRating)
    override fun rate(movie: Movie) = model.rate(movie)
    override fun pick(title: String, options: List<String>, selected: String, onPick: (Int) -> Unit) {
        picker = PickerRequest(title, options, selected, onPick)
    }
}
