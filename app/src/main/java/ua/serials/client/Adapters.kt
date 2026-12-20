package ua.serials.client

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.transform.RoundedCornersTransformation

private class Holder(view: View) : RecyclerView.ViewHolder(view)

private val MovieDiff = object : DiffUtil.ItemCallback<Movie>() {
    override fun areItemsTheSame(a: Movie, b: Movie) = a.url == b.url
    override fun areContentsTheSame(a: Movie, b: Movie) = a == b
}

private val CollectionDiff = object : DiffUtil.ItemCallback<Collection>() {
    override fun areItemsTheSame(a: Collection, b: Collection) = a.url == b.url
    override fun areContentsTheSame(a: Collection, b: Collection) = a == b
}

/** Posters. With [more], the row ends with an "all" card, marked by an empty URL. */
class TileAdapter(private val env: UiEnv, private val grid: Boolean, private val more: Boolean = false) :
    ListAdapter<Movie, RecyclerView.ViewHolder>(MovieDiff) {
    var onMore: () -> Unit = {}

    fun submitMovies(movies: List<Movie>) = submitList(if (more) movies + Movie("", "Усі", "") else movies)

    override fun getItemViewType(position: Int) = if (getItem(position).url.isEmpty()) 1 else 0

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val view = if (viewType == 1) MoreCard(env, .71f, 10f) { onMore() } else TileView(env)
        view.layoutParams = RecyclerView.LayoutParams(if (grid) -1 else env.px(if (env.tv) 134f else 128f), -2)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        (holder.itemView as? TileView)?.bind(getItem(position))
    }
}

class CollectionAdapter(private val env: UiEnv, private val grid: Boolean, private val more: Boolean = false) :
    ListAdapter<Collection, RecyclerView.ViewHolder>(CollectionDiff) {
    var onMore: () -> Unit = {}

    fun submitCollections(list: List<Collection>) = submitList(if (more) list + Collection("", "Усі", "", "") else list)

    override fun getItemViewType(position: Int) = if (getItem(position).url.isEmpty()) 11 else 10

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val view = if (viewType == 11) MoreCard(env, 2f, 12f) { onMore() } else CollectionTile(env)
        view.layoutParams = RecyclerView.LayoutParams(if (grid) -1 else env.px(if (env.tv) 250f else 220f), -2)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        (holder.itemView as? CollectionTile)?.bind(getItem(position))
    }
}

/** Spinner, failure with retry, or a plain message, shown after the last item of a list. */
class FooterAdapter(private val env: UiEnv, private val retry: () -> Unit) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    sealed interface Mode {
        data object None : Mode
        data object Loading : Mode
        data object Failed : Mode
        data class Message(val text: String) : Mode
    }

    var mode: Mode = Mode.None
        set(value) {
            if (field == value) return
            val had = field != Mode.None
            field = value
            when {
                value == Mode.None && had -> notifyItemRemoved(0)
                value != Mode.None && !had -> notifyItemInserted(0)
                else -> notifyItemChanged(0)
            }
        }

    override fun getItemCount() = if (mode == Mode.None) 0 else 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val box = FrameLayout(env.context).apply {
            layoutParams = RecyclerView.LayoutParams(-1, -2)
            setPadding(0, env.px(14f), 0, env.px(14f))
        }
        return Holder(box)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val box = holder.itemView as FrameLayout
        box.removeAllViews()
        when (val m = mode) {
            Mode.Loading -> box.addView(progress(env), FrameLayout.LayoutParams(env.px(36f), env.px(36f), Gravity.CENTER))
            Mode.Failed -> box.addView(failure(env, retry), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            is Mode.Message -> box.addView(env.text(15f, Pal.MUTED).apply { text = m.text; gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            Mode.None -> {}
        }
    }
}

fun progress(env: UiEnv) = ProgressBar(env.context).apply { indeterminateTintList = ColorStateList.valueOf(Pal.GOLD) }

fun failure(env: UiEnv, retry: () -> Unit) = LinearLayout(env.context).apply {
    orientation = LinearLayout.VERTICAL
    gravity = Gravity.CENTER_HORIZONTAL
    addView(env.text(15f, Pal.MUTED).apply { text = "Не вдалося завантажити дані. Перевірте інтернет." })
    addView(Chip(env).bind(R.drawable.ic_refresh, "Повторити", primary = true).apply { setOnClickListener { retry() } },
        LinearLayout.LayoutParams(-2, -2).apply { topMargin = env.px(12f) })
}

sealed interface HomeItem {
    data class Hero(val movies: List<Movie>) : HomeItem
    data class Recent(val movies: List<Movie>) : HomeItem
    data class Row(val shelf: Shelf) : HomeItem
    data class Collections(val list: List<Collection>) : HomeItem
}

/** The spotlight card at the top of the home screen. */
class HeroView(private val env: UiEnv) : FrameLayout(env.context) {
    private val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
    private val overline = env.text(11f, Pal.GOLD, bold = true).apply { text = "НОВЕ НА САЙТІ"; letterSpacing = .14f }
    private val title = env.text(23f, bold = true).apply {
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val subtitle = env.text(13f, 0xFFD5DEF7.toInt())
    val button = Chip(env).bind(R.drawable.ic_play, "Деталі", primary = true)
    private val posters = FrameLayout(context)
    private var share = .6f
    private var wide = false

    init {
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF1C2135.toInt(), 0xFF24335C.toInt(), 0xFF4665B0.toInt()))
            .apply { cornerRadius = env.dp(22f) }
        val dm = resources.displayMetrics
        wide = dm.widthPixels / dm.density - env.margin * 2 / dm.density >= 560f
        share = if (wide) .53f else .6f
        minimumHeight = env.px(if (wide) 238f else 204f)
        addView(posters, LayoutParams(-1, -1))
        val pad = env.px(if (wide) 30f else 16f)
        texts.setPadding(pad, env.px(18f), 0, env.px(18f))
        texts.addView(overline)
        texts.addView(title, LinearLayout.LayoutParams(-1, -2).apply { topMargin = env.px(8f) })
        texts.addView(subtitle, LinearLayout.LayoutParams(-2, -2).apply { topMargin = env.px(6f) })
        texts.addView(button, LinearLayout.LayoutParams(-2, -2).apply { topMargin = env.px(16f) })
        addView(texts, LayoutParams(-2, -1))
        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, if (wide) 34f else 23f)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        texts.layoutParams = (texts.layoutParams as LayoutParams).also { it.width = (w * share).toInt() }
    }

    fun bind(movies: List<Movie>) {
        val first = movies.firstOrNull() ?: return
        title.text = first.title
        subtitle.text = first.subtitle
        subtitle.visibility = if (first.subtitle.isEmpty()) GONE else VISIBLE
        button.setOnClickListener { env.actions.select(first) }
        posters.removeAllViews()
        val dm = resources.displayMetrics
        val widthDp = (dm.widthPixels - env.margin * 2) / dm.density
        val art = env.px(if (wide) 148f else minOf(widthDp * .36f, 128f))
        val count = if (wide) 3 else 1
        for (i in count - 1 downTo 0) {
            val view = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                rotation = if (wide) i * 6f - 4f else 5f
                scaleX = 1f - i * .08f
                scaleY = scaleX
                load(movies[i.coerceAtMost(movies.lastIndex)].poster) {
                    transformations(RoundedCornersTransformation(env.dp(10f)))
                    error(R.drawable.mark)
                }
            }
            val end = env.px(if (wide) 30f + (2 - i) * 86f else 16f)
            posters.addView(view, LayoutParams(art, (art / .72f).toInt(), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = end })
        }
    }
}

/** A titled row with a horizontal list. */
class RowView(private val env: UiEnv) : LinearLayout(env.context) {
    val title = env.text(21f, bold = true).apply { setPadding(env.margin, env.px(16f), env.margin, env.px(4f)) }
    val list = RecyclerView(context).apply {
        layoutManager = LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false).apply { initialPrefetchItemCount = 5 }
        clipToPadding = false
        clipChildren = false
        overScrollMode = OVER_SCROLL_NEVER
        setPadding(env.margin, env.px(12f), env.margin, env.px(12f))
        addItemDecoration(Gap(0, 0, env.px(14f), 0))
        setItemViewCacheSize(3)
        setRecycledViewPool(env.pool)
    }

    init {
        orientation = VERTICAL
        clipChildren = false
        addView(title, LayoutParams(-1, -2))
        addView(list, LayoutParams(-1, -2))
    }
}

class HomeAdapter(private val env: UiEnv) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private var items = emptyList<HomeItem>()

    @android.annotation.SuppressLint("NotifyDataSetChanged")
    fun submit(list: List<HomeItem>) {
        val old = items
        items = list
        if (old.size != list.size) notifyDataSetChanged()
        else list.forEachIndexed { i, item -> if (item != old[i]) notifyItemChanged(i) }
    }

    override fun getItemCount() = items.size

    override fun getItemViewType(position: Int) = when (items[position]) {
        is HomeItem.Hero -> 0
        is HomeItem.Row -> 1
        is HomeItem.Collections -> 2
        is HomeItem.Recent -> 3
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val view: View = when (viewType) {
            0 -> HeroView(env).apply {
                layoutParams = RecyclerView.LayoutParams(-1, -2).also { it.setMargins(env.margin, 0, env.margin, 0) }
            }
            else -> RowView(env).apply {
                layoutParams = RecyclerView.LayoutParams(-1, -2)
                list.adapter = when (viewType) {
                    1 -> TileAdapter(env, false, true)
                    3 -> TileAdapter(env, false, false)
                    else -> CollectionAdapter(env, false, true)
                }
            }
        }
        return Holder(view)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is HomeItem.Hero -> (holder.itemView as HeroView).bind(item.movies)
            is HomeItem.Row -> (holder.itemView as RowView).apply {
                title.text = item.shelf.title
                (list.adapter as TileAdapter).apply {
                    onMore = { env.actions.openShelf(item.shelf) }
                    submitMovies(item.shelf.movies)
                }
            }
            is HomeItem.Recent -> (holder.itemView as RowView).apply {
                title.text = "Ви дивились"
                (list.adapter as TileAdapter).submitMovies(item.movies)
            }
            is HomeItem.Collections -> (holder.itemView as RowView).apply {
                title.text = "Добірки"
                (list.adapter as CollectionAdapter).apply {
                    onMore = { env.actions.open(Screen.Collections) }
                    submitCollections(item.list.take(12))
                }
            }
        }
    }
}

fun brand(env: UiEnv) = LinearLayout(env.context).apply {
    gravity = Gravity.CENTER_VERTICAL
    addView(ImageView(env.context).apply { setImageResource(R.drawable.mark) }, LinearLayout.LayoutParams(env.px(34f), env.px(34f)))
    addView(env.text(if (env.tv) 26f else 23f, bold = true).apply {
        text = SpannableString("UASerials").apply { setSpan(ForegroundColorSpan(Pal.GOLD), 0, 2, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE) }
        letterSpacing = -.04f
        typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.NORMAL)
        setPadding(env.px(6f), 0, 0, 0)
    })
}

