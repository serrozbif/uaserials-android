package ua.serials.client

import android.animation.ArgbEvaluator
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.transform.RoundedCornersTransformation
import kotlin.math.abs
import kotlin.math.max

/**
 * Native views on purpose: the projector's own launcher is built this way and runs at a steady
 * frame rate on the same weak hardware where Compose lazy lists could not keep up.
 */
object Pal {
    val INK = 0xFF0B0D14.toInt()
    val PANEL = 0xFF1C202E.toInt()
    val GOLD = 0xFFFFDA53.toInt()
    val MUTED = 0xFFADB5CB.toInt()
    const val WHITE = Color.WHITE
}

interface Actions {
    fun open(screen: Screen)
    fun openShelf(shelf: Shelf)
    fun select(movie: Movie)
    fun openCollection(collection: Collection)
    fun back()
    fun refresh()
    fun loadMore()
    fun loadCollections()
    fun search(query: String)
    fun filter(genre: Genre?, year: Int?, byRating: Boolean)
    fun sort(byRating: Boolean)
    fun rate(movie: Movie)
    fun pick(title: String, options: List<String>, selected: String, onPick: (Int) -> Unit)
}

class UiEnv(val context: Context, val tv: Boolean, val actions: Actions) {
    private val density = context.resources.displayMetrics.density
    fun dp(v: Float) = v * density
    fun px(v: Float) = (v * density + .5f).toInt()
    val margin = px(if (tv) 42f else 18f)
    var ratings: Map<String, String> = emptyMap()
        set(value) {
            field = value
            tiles.forEach { it.showRating() }
        }
    val tiles = HashSet<TileView>()
    val pool = RecyclerView.RecycledViewPool()
    var onFocus: (FocusCard) -> Unit = {}
}

fun UiEnv.text(size: Float, color: Int = Pal.WHITE, bold: Boolean = false) = TextView(context).apply {
    setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
    setTextColor(color)
    if (bold) typeface = Typeface.DEFAULT_BOLD
    includeFontPadding = false
}

class Chip(private val env: UiEnv) : LinearLayout(env.context) {
    private val icon = ImageView(context)
    private val label = env.text(15f, bold = true).apply { maxLines = 1 }
    private val shape = GradientDrawable().apply { cornerRadius = env.dp(28f) }
    private var primary = false

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        isFocusable = true
        isClickable = true
        background = shape
        minimumHeight = env.px(48f)
        minimumWidth = env.px(48f)
        addView(icon, LayoutParams(env.px(23f), env.px(23f)))
        addView(label, LayoutParams(-2, -2).apply { marginStart = env.px(6f) })
    }

    fun bind(iconRes: Int, text: String, showText: Boolean = true, primary: Boolean = false): Chip {
        this.primary = primary
        icon.setImageResource(iconRes)
        label.text = text
        label.visibility = if (showText) VISIBLE else GONE
        contentDescription = text
        val h = env.px(if (showText) 16f else 10f)
        setPadding(h, env.px(8f), h, env.px(8f))
        paint()
        return this
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        paint()
    }

    private fun paint() {
        val focus = isFocused
        val bg = when {
            focus && primary -> Pal.GOLD
            focus -> Pal.WHITE
            primary && env.tv -> Pal.MUTED
            primary -> Pal.GOLD
            else -> Pal.PANEL
        }
        val fg = if (primary || focus) Pal.INK else Pal.WHITE
        shape.setColor(bg)
        icon.setColorFilter(fg)
        label.setTextColor(fg)
    }
}

class AspectFrame(context: Context, private val ratio: Float) : FrameLayout(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec((width / ratio).toInt(), MeasureSpec.EXACTLY)
        )
    }
}

/** A focusable card that behaves like the launcher's tiles: it grows with a slight overshoot and gets a thin light ring. */
open class FocusCard(protected val env: UiEnv, ratio: Float, radiusDp: Float) : LinearLayout(env.context) {
    protected val frame = AspectFrame(env.context, ratio)
    open var ambient = Pal.INK
    private val ring = LayerDrawable(arrayOf<Drawable>(
        GradientDrawable().apply { setStroke(env.px(6f), 0x30FFFFFF); cornerRadius = env.dp(radiusDp + 2f) },
        GradientDrawable().apply { setStroke(env.px(2.5f), 0xF5FFFFFF.toInt()); cornerRadius = env.dp(radiusDp) }
    )).apply {
        setLayerInset(1, env.px(2f), env.px(2f), env.px(2f), env.px(2f))
        alpha = 0
    }
    private var fade: ObjectAnimator? = null

    init {
        orientation = VERTICAL
        isFocusable = true
        isClickable = true
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        clipChildren = false
        addView(frame, LayoutParams(-1, -2))
        frame.foreground = ring
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        animate().cancel()
        fade?.cancel()
        if (gainFocus) {
            // Z only changes the drawing order, so the grown card is not covered by its neighbours.
            translationZ = 1f
            animate().scaleX(SCALE).scaleY(SCALE).setDuration(190).setInterpolator(OvershootInterpolator(1.4f)).start()
            fade = ObjectAnimator.ofInt(ring, "alpha", ring.alpha, 255).setDuration(140).apply { start() }
            env.onFocus(this)
        } else {
            translationZ = 0f
            animate().scaleX(1f).scaleY(1f).setDuration(130).setInterpolator(DecelerateInterpolator()).start()
            fade = ObjectAnimator.ofInt(ring, "alpha", ring.alpha, 0).setDuration(110).apply { start() }
        }
    }

    private companion object { const val SCALE = 1.1f }
}

class TileView(env: UiEnv) : FocusCard(env, .71f, 10f) {
    private val poster = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val badge = env.text(12f, bold = true).apply {
        compoundDrawablePadding = env.px(3f)
        setPadding(env.px(6f), env.px(3f), env.px(6f), env.px(3f))
        background = GradientDrawable().apply { setColor(0xCC0B0D14.toInt()); cornerRadius = env.dp(8f) }
        val star = context.getDrawable(R.drawable.ic_star)!!.mutate()
        star.setTint(Pal.GOLD)
        star.setBounds(0, 0, env.px(12f), env.px(12f))
        setCompoundDrawables(star, null, null, null)
        visibility = GONE
    }
    private val title = env.text(15f).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        minLines = 2
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
        setLineSpacing(0f, 1.1f)
        setPadding(env.px(3f), env.px(7f), env.px(3f), 0)
    }
    private var movie: Movie? = null
    private val rate = Runnable { movie?.let(env.actions::rate) }

    init {
        frame.addView(poster, FrameLayout.LayoutParams(-1, -1))
        frame.addView(badge, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(env.px(6f), env.px(6f), 0, 0) })
        addView(title, LayoutParams(-1, -2))
        setOnClickListener { movie?.let(env.actions::select) }
    }

    fun bind(m: Movie) {
        movie = m
        title.text = m.title
        poster.load(m.poster) {
            transformations(RoundedCornersTransformation(env.dp(10f)))
            placeholder(ColorDrawable(Pal.PANEL))
            error(R.drawable.mark)
            listener(onSuccess = { _, result -> ambient = averageColor(result.drawable) })
        }
        showRating()
        removeCallbacks(rate)
        if (isAttachedToWindow) postDelayed(rate, RATE_DELAY)
    }

    fun showRating() {
        val m = movie ?: return
        val value = m.rating.ifBlank { env.ratings[m.url].orEmpty() }
        badge.text = value
        badge.visibility = if (value.isBlank()) GONE else VISIBLE
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        title.setTextColor(if (gainFocus) Pal.GOLD else Pal.WHITE)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        env.tiles += this
        showRating()
        // Fetch the rating only for tiles that stay on screen, not for ones flung past.
        postDelayed(rate, RATE_DELAY)
    }

    override fun onDetachedFromWindow() {
        env.tiles -= this
        removeCallbacks(rate)
        super.onDetachedFromWindow()
    }

    private companion object { const val RATE_DELAY = 450L }
}

class CollectionTile(env: UiEnv) : FocusCard(env, 2f, 12f) {
    private val cover = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val title = env.text(15f, bold = true).apply {
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
        setLineSpacing(0f, 1.1f)
    }
    private val count = env.text(12f, Pal.MUTED)
    private var item: Collection? = null

    init {
        frame.addView(cover, FrameLayout.LayoutParams(-1, -1))
        frame.addView(View(context).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.TRANSPARENT, 0xDD0B0D14.toInt()))
                .apply { cornerRadius = env.dp(12f) }
        }, FrameLayout.LayoutParams(-1, -1))
        val texts = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(env.px(12f), env.px(10f), env.px(12f), env.px(10f))
            addView(title)
            addView(count)
        }
        frame.addView(texts, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setOnClickListener { item?.let(env.actions::openCollection) }
    }

    fun bind(c: Collection) {
        item = c
        title.text = c.title
        count.text = if (c.count.isBlank()) "" else "Назв: ${c.count}"
        count.visibility = if (c.count.isBlank()) GONE else VISIBLE
        cover.load(c.cover) {
            transformations(RoundedCornersTransformation(env.dp(12f)))
            placeholder(ColorDrawable(Pal.PANEL))
            error(R.drawable.mark)
            listener(onSuccess = { _, result -> ambient = averageColor(result.drawable) })
        }
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        title.setTextColor(if (gainFocus) Pal.GOLD else Pal.WHITE)
    }
}

/** The last card of a row: opens the full list. */
class MoreCard(env: UiEnv, ratio: Float, radiusDp: Float, private val onClick: () -> Unit) : FocusCard(env, ratio, radiusDp) {
    init {
        frame.background = GradientDrawable().apply { setColor(Pal.PANEL); cornerRadius = env.dp(radiusDp) }
        val content = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_forward)
                setColorFilter(Pal.WHITE)
            }, LayoutParams(env.px(30f), env.px(30f)))
            addView(env.text(15f, bold = true).apply { text = "Усі"; gravity = Gravity.CENTER; setPadding(0, env.px(6f), 0, 0) })
        }
        frame.addView(content, FrameLayout.LayoutParams(-1, -1))
        setOnClickListener { onClick() }
    }
}

fun averageColor(d: Drawable?): Int {
    val bitmap = (d as? BitmapDrawable)?.bitmap ?: return Pal.INK
    if (android.os.Build.VERSION.SDK_INT >= 26 && bitmap.config == Bitmap.Config.HARDWARE) return Pal.INK
    return Bitmap.createScaledBitmap(bitmap, 1, 1, true).getPixel(0, 0)
}

/** The soft glow behind the content, tinted by whatever is focused, like on the launcher. */
class AmbientView(context: Context) : View(context) {
    private val gradient = GradientDrawable().apply {
        gradientType = GradientDrawable.RADIAL_GRADIENT
        colors = intArrayOf(Pal.INK, Pal.INK)
        setGradientCenter(.3f, .38f)
    }
    private var color = Pal.INK
    private var anim: ValueAnimator? = null

    init { background = gradient }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        gradient.gradientRadius = max(w, h) * .8f
    }

    fun tint(target: Int) {
        val end = if (target == Pal.INK) Pal.INK else ColorUtils.blendARGB(Pal.INK, target, .3f)
        anim?.cancel()
        anim = ValueAnimator.ofObject(ArgbEvaluator(), color, end).apply {
            duration = 380
            addUpdateListener {
                color = it.animatedValue as Int
                gradient.colors = intArrayOf(color, Pal.INK)
            }
            start()
        }
    }
}

private fun pivotScroll(parent: RecyclerView, child: View, rect: Rect, immediate: Boolean, pivot: Float): Boolean {
    val area = parent.height - parent.paddingTop - parent.paddingBottom
    val dy = child.top + rect.top - (parent.paddingTop + area * pivot).toInt()
    if (dy == 0) return false
    if (immediate) parent.scrollBy(0, dy)
    else parent.smoothScrollBy(0, dy, DecelerateInterpolator(1.6f), (150 + abs(dy) / 3).coerceAtMost(320))
    return true
}

/** The focused row is brought to a fixed height, so each step down feels the same. */
class SnapLinearManager(context: Context, private val pivot: Float) : LinearLayoutManager(context) {
    override fun requestChildRectangleOnScreen(
        parent: RecyclerView, child: View, rect: Rect, immediate: Boolean, focusedChildVisible: Boolean
    ) = pivotScroll(parent, child, rect, immediate, pivot)
}

class SnapGridManager(context: Context, span: Int, private val pivot: Float) : GridLayoutManager(context, span) {
    override fun requestChildRectangleOnScreen(
        parent: RecyclerView, child: View, rect: Rect, immediate: Boolean, focusedChildVisible: Boolean
    ) = pivotScroll(parent, child, rect, immediate, pivot)
}

class Gap(private val left: Int, private val top: Int, private val right: Int, private val bottom: Int) : RecyclerView.ItemDecoration() {
    override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) =
        outRect.set(left, top, right, bottom)
}

fun ViewGroup.MarginLayoutParams.margins(l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) = apply { setMargins(l, t, r, b) }
