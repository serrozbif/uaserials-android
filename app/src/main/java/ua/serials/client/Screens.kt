package ua.serials.client

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** Top bar: brand and shortcuts on the home screen, a back button and a title elsewhere. */
class HeaderView(private val env: UiEnv) : LinearLayout(env.context) {
    init {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(env.margin, env.px(10f), env.margin, env.px(10f))
    }

    private fun gap() = LayoutParams(-2, -2).apply { marginStart = env.px(8f) }

    fun bindHome() {
        removeAllViews()
        addView(brand(env), LayoutParams(0, -2, 1f))
        val tv = env.tv
        addView(Chip(env).bind(R.drawable.ic_search, "Пошук", tv).apply { setOnClickListener { env.actions.open(Screen.Search) } }, gap())
        addView(Chip(env).bind(R.drawable.ic_favorite, "Обране", tv).apply { setOnClickListener { env.actions.open(Screen.Saved) } }, gap())
        addView(Chip(env).bind(R.drawable.ic_star, "Добірки", tv).apply { setOnClickListener { env.actions.open(Screen.Collections) } }, gap())
    }

    fun bindBack(title: String) {
        removeAllViews()
        addView(Chip(env).bind(R.drawable.ic_back, "Назад", false).apply { setOnClickListener { env.actions.back() } })
        addView(env.text(23f, bold = true).apply { text = title }, gap().apply { marginStart = env.px(12f) })
    }

    fun focusBack() {
        getChildAt(0)?.requestFocus()
    }
}

private fun spanFor(env: UiEnv, width: Int, tileDp: Float, gapDp: Float): Int {
    val gap = env.px(gapDp)
    val cell = env.px(tileDp)
    return ((width - env.margin * 2 + gap) / (cell + gap)).coerceAtLeast(2)
}

class HomeScreen(private val env: UiEnv) : FrameLayout(env.context) {
    private val list = RecyclerView(context).apply {
        layoutManager = SnapLinearManager(context, .3f)
        clipToPadding = false
        clipChildren = false
        overScrollMode = OVER_SCROLL_NEVER
        setItemViewCacheSize(3)
        setPadding(0, env.px(8f), 0, env.px(36f))
    }
    private val adapter = HomeAdapter(env)
    private val busy = progress(env)
    private val failed = failure(env) { env.actions.refresh() }
    private var shelves: List<Shelf>? = null
    private var collections: List<Collection>? = null
    private var recent: List<Movie>? = null

    init {
        list.itemAnimator = null
        list.adapter = adapter
        addView(list, LayoutParams(-1, -1))
        addView(busy, LayoutParams(env.px(40f), env.px(40f), Gravity.CENTER))
        addView(failed, LayoutParams(-2, -2, Gravity.CENTER))
    }

    fun bind(state: CatalogState, history: List<Movie>) {
        failed.visibility = if (state.homeError) VISIBLE else GONE
        busy.visibility = if (state.home.isEmpty() && !state.homeError) VISIBLE else GONE
        list.visibility = if (state.home.isEmpty()) INVISIBLE else VISIBLE
        if (state.home === shelves && state.collections === collections && history == recent) return
        val first = shelves.isNullOrEmpty()
        shelves = state.home
        collections = state.collections
        recent = history
        if (state.home.isEmpty()) return
        val rows = buildList {
            // What the user watched last comes first; the site's news only fill the spot until there is a history.
            if (history.isNotEmpty()) add(HomeItem.Recent(history)) else add(HomeItem.Hero(state.home.first().movies))
            state.home.forEachIndexed { index, shelf ->
                if (index == 2 && state.collections.isNotEmpty()) add(HomeItem.Collections(state.collections))
                add(HomeItem.Row(shelf))
            }
        }
        adapter.submit(rows)
        if (first) post { focusDefault() }
    }

    fun focusDefault() {
        // The rows are laid out on the next frame, so wait for them before moving focus there.
        list.viewTreeObserver.addOnGlobalLayoutListener(object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                val top = list.findViewHolderForAdapterPosition(0)?.itemView
                val target = when (top) {
                    is HeroView -> top.button
                    is RowView -> top.list.getChildAt(0)
                    else -> null
                } ?: return
                list.viewTreeObserver.removeOnGlobalLayoutListener(this)
                if (!list.hasFocus()) target.requestFocus()
            }
        })
    }

    var header: View? = null
}

class CollectionsScreen(private val env: UiEnv) : FrameLayout(env.context) {
    private val grid = RecyclerView(context).apply {
        layoutManager = SnapGridManager(context, 3, .12f)
        clipToPadding = false
        clipChildren = false
        overScrollMode = OVER_SCROLL_NEVER
        val side = env.px(7f)
        setPadding(env.margin - side, env.px(16f), env.margin - side, env.px(38f))
        addItemDecoration(Gap(side, 0, side, env.px(14f)))
        setItemViewCacheSize(4)
    }
    private val adapter = CollectionAdapter(env, true)
    private val busy = progress(env)
    private val failed = failure(env) { env.actions.loadCollections() }
    private var shown: List<Collection>? = null

    init {
        grid.adapter = adapter
        addView(grid, LayoutParams(-1, -1))
        addView(busy, LayoutParams(env.px(40f), env.px(40f), Gravity.CENTER))
        addView(failed, LayoutParams(-2, -2, Gravity.CENTER))
        grid.addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ ->
            val span = spanFor(env, r - l + env.margin * 2 - (grid.paddingLeft + grid.paddingRight), if (env.tv) 250f else 170f, 14f)
            (grid.layoutManager as GridLayoutManager).spanCount = span
        }
    }

    fun bind(state: CatalogState) {
        failed.visibility = if (state.collectionsFailed && state.collections.isEmpty()) VISIBLE else GONE
        busy.visibility = if (!state.collectionsFailed && state.collections.isEmpty()) VISIBLE else GONE
        if (state.collections !== shown) {
            shown = state.collections
            adapter.submitCollections(state.collections)
            if (state.collections.isNotEmpty()) post { if (!grid.hasFocus()) grid.requestFocus() }
        }
    }
}

class ListingScreen(private val env: UiEnv) : LinearLayout(env.context) {
    private val query = EditText(context).apply {
        hint = "Назва фільму або серіалу"
        setHintTextColor(Pal.MUTED)
        setTextColor(Pal.WHITE)
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16f)
        inputType = InputType.TYPE_CLASS_TEXT
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        setSingleLine()
        setPadding(env.px(16f), env.px(10f), env.px(16f), env.px(10f))
        background = GradientDrawable().apply { setColor(Pal.PANEL); cornerRadius = env.dp(14f) }
        onFocusChangeListener = View.OnFocusChangeListener { v, focus ->
            (v.background as GradientDrawable).setStroke(if (focus) env.px(2f) else 0, Pal.GOLD)
        }
    }
    private val searchRow = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(env.margin, 0, env.margin, env.px(4f))
    }
    private val chips = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private val chipScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
        setPadding(env.margin, env.px(4f), env.margin, env.px(8f))
        addView(chips)
    }
    private val grid = RecyclerView(context).apply {
        clipToPadding = false
        clipChildren = false
        overScrollMode = OVER_SCROLL_NEVER
        val side = env.px(7f)
        setPadding(env.margin - side, env.px(10f), env.margin - side, env.px(38f))
        addItemDecoration(Gap(side, 0, side, env.px(20f)))
        setItemViewCacheSize(6)
        setRecycledViewPool(env.pool)
    }
    private val tiles = TileAdapter(env, true)
    private val footer = FooterAdapter(env) { env.actions.loadMore() }
    private var state = CatalogState()
    private var saved = emptyList<Movie>()
    private var chipKey: Any? = null
    private var resetKey: Any? = null

    init {
        orientation = VERTICAL
        val manager = SnapGridManager(context, 3, .1f)
        manager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int) = if (position >= tiles.itemCount) manager.spanCount else 1
        }
        grid.layoutManager = manager
        grid.adapter = ConcatAdapter(tiles, footer)
        grid.addOnLayoutChangeListener { _, l, _, r, _, _, _, _, _ ->
            manager.spanCount = spanFor(env, r - l + env.margin * 2 - (grid.paddingLeft + grid.paddingRight), if (env.tv) 128f else 104f, 14f)
        }
        grid.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) = nearEnd()
        })
        searchRow.addView(query, LayoutParams(0, -2, 1f))
        searchRow.addView(Chip(env).bind(R.drawable.ic_search, "Знайти", env.tv, primary = true).apply {
            setOnClickListener { submit() }
        }, LayoutParams(-2, -2).apply { marginStart = env.px(10f) })
        query.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEARCH) { submit(); true } else false
        }
        addView(searchRow, LayoutParams(-1, -2))
        addView(chipScroll, LayoutParams(-1, -2))
        addView(grid, LayoutParams(-1, 0, 1f))
    }

    private fun submit() {
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(windowToken, 0)
        env.actions.search(query.text.toString())
    }

    private fun nearEnd() {
        val manager = grid.layoutManager as GridLayoutManager
        if (state.screen != Screen.Saved && !state.failed && manager.findLastVisibleItemPosition() >= tiles.itemCount - 8) {
            // Scroll callbacks may run inside a layout pass, where the adapter must not change.
            grid.post { env.actions.loadMore() }
        }
    }

    fun bind(next: CatalogState, favorites: List<Movie>) {
        val previous = state
        state = next
        saved = favorites
        val search = next.screen == Screen.Search
        val filters = next.screen == Screen.Category && next.section != null
        if (search && previous.screen != Screen.Search && query.text.isEmpty()) query.setText(next.heading)
        searchRow.visibility = if (search) VISIBLE else GONE
        chipScroll.visibility = if (search || filters) VISIBLE else GONE

        val key = listOf(next.screen, next.section, next.genre, next.year, next.byRating)
        if (key != chipKey) {
            chipKey = key
            buildChips(next, search, filters)
        }
        val reset = listOf(next.screen, next.heading, next.genre, next.year, next.byRating)
        if (reset != resetKey) {
            resetKey = reset
            grid.scrollToPosition(0)
        }

        val movies = if (next.screen == Screen.Saved) favorites else next.page.movies
        tiles.submitMovies(movies)
        footer.mode = when {
            next.screen != Screen.Saved && next.loading -> FooterAdapter.Mode.Loading
            next.screen != Screen.Saved && next.failed -> FooterAdapter.Mode.Failed
            movies.isNotEmpty() -> FooterAdapter.Mode.None
            next.screen == Screen.Saved -> FooterAdapter.Mode.Message("Додайте фільм або серіал до обраного на сторінці опису.")
            filters -> FooterAdapter.Mode.Message("За вибраними фільтрами нічого не знайдено")
            search && next.heading.isNotEmpty() -> FooterAdapter.Mode.Message("За запитом «${next.heading}» нічого не знайдено")
            else -> FooterAdapter.Mode.None
        }
        grid.post { nearEnd() }
    }

    private fun buildChips(s: CatalogState, search: Boolean, filters: Boolean) {
        chips.removeAllViews()
        fun add(chip: Chip) = chips.addView(chip, LayoutParams(-2, -2).apply { marginEnd = env.px(8f) })
        val byRating = s.sortedByRating
        if (filters) {
            val genres = Filters.genres(s.section!!)
            val years = Filters.years()
            if (genres.isNotEmpty()) {
                add(Chip(env).bind(R.drawable.ic_menu, "Жанр: ${s.genre?.label ?: "усі"}", primary = s.genre != null).apply {
                    setOnClickListener {
                        env.actions.pick("Жанр", listOf("Усі") + genres.map { it.label }, s.genre?.label ?: "Усі") { i ->
                            env.actions.filter(genres.getOrNull(i - 1), state.year, state.sortedByRating)
                        }
                    }
                })
            }
            add(Chip(env).bind(R.drawable.ic_calendar, "Рік: ${s.year ?: "усі"}", primary = s.year != null).apply {
                setOnClickListener {
                    env.actions.pick("Рік", listOf("Усі") + years.map { it.toString() }, s.year?.toString() ?: "Усі") { i ->
                        env.actions.filter(state.genre, years.getOrNull(i - 1), state.sortedByRating)
                    }
                }
            })
        }
        if (search || filters) {
            val default = if (search) "За релевантністю" else "Останні оновлення"
            add(Chip(env).bind(R.drawable.ic_star, "Сортування: ${if (byRating) "за рейтингом" else default.lowercase()}", primary = byRating).apply {
                setOnClickListener {
                    val options = listOf(default, "За рейтингом")
                    env.actions.pick("Сортування", options, options[if (byRating) 1 else 0]) { i -> env.actions.sort(i == 1) }
                }
            })
        }
        if (filters && (s.genre != null || s.year != null)) {
            add(Chip(env).bind(R.drawable.ic_close, "Скинути").apply { setOnClickListener { env.actions.filter(null, null, false) } })
        }
    }

    fun focusSearch() {
        if (searchRow.visibility == VISIBLE) query.requestFocus()
    }
}
