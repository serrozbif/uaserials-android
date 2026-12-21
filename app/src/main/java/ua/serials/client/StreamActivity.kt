package ua.serials.client

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.webkit.*
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

private enum class Phase { Loading, Picking, Starting }

/** What the site's series player offers right now; indexes point at the active entries. */
private class Lists(
    val seasons: List<String>, val episodes: List<String>, val voices: List<String>,
    val season: Int, val episode: Int, val voice: Int
)

/** Reads the player's season, episode and dubbing menus and clicks entries in them. */
private const val SETUP = """
(function () {
  if (window.__ua) return;
  function groups() {
    var m = new Map();
    document.querySelectorAll('pjsdiv[me]').forEach(function (e) {
      if (e.children.length !== 1) return;
      var p = e.parentElement;
      if (!m.has(p)) m.set(p, []);
      m.get(p).push(e);
    });
    var r = {seasons: null, episodes: null, voices: null};
    m.forEach(function (items) {
      var names = items.map(function (e) { return e.innerText.trim(); });
      var kind = names.every(function (n) { return /^Серія/.test(n); }) ? 'episodes'
        : names.every(function (n) { return /^Сезон/.test(n); }) ? 'seasons' : 'voices';
      if (!r[kind]) r[kind] = items;
    });
    return r;
  }
  function active(items) {
    return items ? items.findIndex(function (e) { return /active-pl/.test(e.getAttribute('class') || ''); }) : -1;
  }
  function names(items) {
    return items ? items.map(function (e) { return e.innerText.trim(); }) : [];
  }
  window.__ua = {
    state: function () {
      var p = window.pljssglobal && window.pljssglobal[0];
      if (!p) return null;
      var g = groups();
      return JSON.stringify({seasons: names(g.seasons), episodes: names(g.episodes), voices: names(g.voices),
        sa: active(g.seasons), ea: active(g.episodes), va: active(g.voices)});
    },
    pick: function (kind, i) {
      var g = groups()[kind];
      if (!g || !g[i]) return false;
      ['mousedown', 'mouseup', 'click'].forEach(function (t) {
        g[i].dispatchEvent(new MouseEvent(t, {bubbles: true, cancelable: true, view: window}));
      });
      return true;
    }
  };
})();
"""

private fun isEmbed(url: String): Boolean = runCatching {
    val uri = android.net.Uri.parse(url)
    uri.scheme == "https" && (uri.host == "tortuga.tw" || uri.host?.endsWith(".tortuga.tw") == true) &&
        uri.path.orEmpty().startsWith("/embed/")
}.getOrDefault(false)

/**
 * The site initializes its own playlist. Only the video URL goes to the selected app.
 * Series play through an embedded player with season, episode and dubbing menus; those are read
 * and clicked here so the choice can be made in the app.
 */
class StreamActivity : ComponentActivity() {
    private var failure by mutableStateOf<String?>(null)
    private lateinit var page: String
    private lateinit var player: VideoPlayer
    private var next: String? = null
    private var launched by mutableStateOf(false)
    private var web: WebView? = null

    private var embed by mutableStateOf<String?>(null)
    private var phase by mutableStateOf(Phase.Loading)
    private var lists by mutableStateOf<Lists?>(null)
    private var picked by mutableStateOf(0 to 0)
    private var refreshing by mutableStateOf(false)
    private var awaiting = false
    private var episode: String? = null
    private var startAt = 0L
    private var preparing: Job? = null

    // Players that support the MX Player API report where playback stopped; remember it to resume later.
    private val playerResult = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        val point = if (data == null || !data.hasExtra("position")) null else resumePoint(
            data.getIntExtra("position", 0).toLong(), data.getIntExtra("duration", 0).toLong(),
            data.getStringExtra("end_by") == "playback_completion"
        )
        if (data == null || !data.hasExtra("position")) return@registerForActivityResult playbackEnded()
        lifecycleScope.launch {
            try { Progress(this@StreamActivity).save(page, point, episode) } catch (_: IOException) {}
            playbackEnded()
        }
    }

    private fun playbackEnded() {
        if (embed == null) return finish()
        // A series goes back to its episode list, so the next episode is one click away.
        launched = false
        next = null
        awaiting = false
        web?.onResume()
        phase = Phase.Picking
        lifecycleScope.launch { readLists()?.let { lists = it } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = intent.getStringExtra("url")?.takeIf(::isSite) ?: return finish()
        val id = intent.getStringExtra("player")
        player = VideoPlayers(this).available().find { it.id == id } ?: return finish()
        startAt = intent.getLongExtra("position", 0)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                dispatchIfReady()
                delay(25000)
                if (phase == Phase.Loading && embed == null) fail("Сайт не надав сумісного відеопотоку")
            }
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Gold)) {
                Box(Modifier.fillMaxSize()) {
                    if (failure == null && (embed != null || !launched)) {
                        AndroidView(factory = { createLoader() }, modifier = Modifier.fillMaxSize(),
                            onRelease = { it.stopLoading(); it.destroy(); web = null })
                    }
                    Surface(Modifier.fillMaxSize(), color = Ink, contentColor = Color.White) {
                        val current = lists
                        BackHandler(phase == Phase.Starting && current != null) { phase = Phase.Picking }
                        if (phase == Phase.Picking && current != null && failure == null) {
                            EpisodePicker(
                                intent.getStringExtra("title").orEmpty(), current, picked, refreshing,
                                onVoice = ::chooseVoice, onSeason = ::chooseSeason, onEpisode = ::commit,
                                back = { finish() }
                            )
                        } else {
                            Column(Modifier.safeDrawingPadding().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
                                if (failure == null) CircularProgressIndicator()
                                Text(intent.getStringExtra("title").orEmpty(), fontSize = 23.sp)
                                Text(failure ?: "Готуємо відео для «${player.label}»…")
                                if (failure != null) {
                                    Button(onClick = { recreate() }) { Text("Повторити") }
                                    OutlinedButton(onClick = {
                                        startActivity(Intent(this@StreamActivity, PlayerActivity::class.java).putExtra("url", page))
                                        finish()
                                    }) { Text("Відкрити на сайті") }
                                }
                                OutlinedButton(onClick = { if (phase == Phase.Starting && current != null) phase = Phase.Picking else finish() }) {
                                    Text("Назад")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun fail(message: String) {
        if (!launched && failure == null && !isFinishing) failure = message
    }

    private fun dispatchIfReady() {
        val stream = next ?: return
        if (failure != null || launched || isFinishing || isDestroyed ||
            !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        try {
            playerResult.launch(player.intent(stream, intent.getStringExtra("title").orEmpty(), startAt))
            launched = true
            if (embed != null) web?.onPause()
        } catch (_: ActivityNotFoundException) {
            fail("Плеєр недоступний. Виберіть інший у картці фільму.")
        } catch (_: SecurityException) {
            fail("Плеєр відхилив запит. Виберіть інший у картці фільму.")
        }
    }

    // --- series ---

    private fun openSeries(url: String) {
        if (embed != null) return
        embed = url
        web?.loadUrl(url, mapOf("Referer" to SITE))
    }

    private suspend fun readLists(): Lists? = suspendCoroutine { cont ->
        val view = web
        if (view == null) cont.resume(null)
        else view.evaluateJavascript("(window.__ua && window.__ua.state()) || null") { raw ->
            cont.resume(runCatching {
                val text = JSONTokener(raw).nextValue() as? String ?: return@runCatching null
                val o = JSONObject(text)
                fun names(key: String) = o.getJSONArray(key).let { a -> List(a.length()) { a.getString(it) } }
                Lists(names("seasons"), names("episodes"), names("voices"),
                    o.getInt("sa").coerceAtLeast(0), o.getInt("ea").coerceAtLeast(0), o.getInt("va").coerceAtLeast(0))
            }.getOrNull())
        }
    }

    private fun select(kind: String, index: Int) {
        web?.evaluateJavascript("window.__ua && window.__ua.pick('$kind', $index)", null)
    }

    /** Menu clicks take effect asynchronously: poll until the player shows the change. */
    private suspend fun settle(done: (Lists) -> Boolean): Lists? {
        var state: Lists? = null
        repeat(20) {
            delay(300)
            state = readLists()
            if (state?.let(done) == true) return state
        }
        return state
    }

    private fun prepareSeries() {
        preparing?.cancel()
        preparing = lifecycleScope.launch {
            var state = readLists()
            var waited = 0
            while ((state == null || state.episodes.isEmpty()) && waited < 15000) {
                delay(500)
                waited += 500
                state = readLists()
            }
            if (state == null || state.episodes.isEmpty()) return@launch playEmbedDirectly()

            val progress = Progress(this@StreamActivity)
            val direct = intent.getStringExtra("episode")
            val last = progress.lastOnce(page)
            val target = (direct ?: last?.episode)?.split('-')?.mapNotNull { it.toIntOrNull() }
            val voice = (intent.getStringExtra("voice")?.takeIf { direct != null } ?: last?.voice).orEmpty()

            val voiceIndex = state.voices.indexOf(voice)
            if (voiceIndex >= 0 && voiceIndex != state.voice) {
                select("voices", voiceIndex)
                state = settle { it.voice == voiceIndex } ?: state
            }
            val season = target?.getOrNull(0)?.minus(1)?.takeIf { it in state!!.seasons.indices } ?: state!!.season
            if (season != state!!.season) {
                select("seasons", season)
                state = settle { it.season == season } ?: state
            }
            val episode = target?.getOrNull(1)?.minus(1)?.takeIf { it in state!!.episodes.indices } ?: 0
            lists = state
            picked = season to episode
            if (direct != null && !intent.getBooleanExtra("pick", false)) commit(episode) else phase = Phase.Picking
        }
    }

    /** An embed without menus is a single film: start it like the site page does. */
    private suspend fun playEmbedDirectly() {
        awaiting = true
        repeat(4) {
            val view = web ?: return
            if (next != null || failure != null || launched) return
            tap(view, view.width / 2f, view.height / 2f)
            delay(4000)
        }
        if (next == null) fail("Сайт не надав сумісного відеопотоку")
    }

    private fun chooseVoice(index: Int) {
        lifecycleScope.launch {
            refreshing = true
            val season = picked.first
            select("voices", index)
            var state = settle { it.voice == index }
            if (state != null && state.season != season && season in state.seasons.indices) {
                select("seasons", season)
                state = settle { it.season == season } ?: state
            }
            state?.let { lists = it }
            refreshing = false
        }
    }

    private fun chooseSeason(index: Int) {
        lifecycleScope.launch {
            refreshing = true
            select("seasons", index)
            settle { it.season == index }?.let { lists = it }
            picked = index to 0
            refreshing = false
        }
    }

    private fun commit(episodeIndex: Int) {
        lifecycleScope.launch {
            val state = readLists() ?: lists ?: return@launch
            val season = picked.first
            phase = Phase.Starting
            next = null
            val id = "${season + 1}-${episodeIndex + 1}"
            val voice = state.voices.getOrNull(state.voice).orEmpty()
            val progress = Progress(this@StreamActivity)
            try { progress.remember(page, id, voice) } catch (_: IOException) {}
            episode = id
            startAt = progress.positionOnce(page, id) ?: 0L
            picked = season to episodeIndex
            if (state.season == season && state.episode == episodeIndex && state.episodes.size > 1) {
                // The player does not reload the episode that is already selected: step away and back.
                select("episodes", if (episodeIndex == 0) 1 else 0)
                delay(1200)
            }
            awaiting = true
            select("episodes", episodeIndex)
            var waited = 0
            while (next == null && phase == Phase.Starting && waited < 25000) {
                delay(300)
                waited += 300
            }
            if (next == null && phase == Phase.Starting) {
                awaiting = false
                phase = Phase.Picking
                Toast.makeText(this@StreamActivity, "Сайт не надав відео для цієї серії", Toast.LENGTH_LONG).show()
            }
        }
    }

    /**
     * The embedded player mounts lazily, below the fold, and only requests the HLS master after a
     * user gesture. Scroll it into view, then tap its centre like a viewer would.
     */
    private fun startPlayback(view: WebView) {
        val script = """
            (() => {
                const p = document.querySelector('player-control') || document.getElementById('player');
                if (!p) return null;
                p.scrollIntoView({block:'center'});
                const r = p.getBoundingClientRect();
                return r.height < 180 ? null : [r.left + r.width / 2, r.top + r.height / 2].join(',');
            })()
        """.trimIndent()
        lifecycleScope.launch {
            var taps = 0
            while (next == null && embed == null && failure == null && !launched && taps < 4) {
                delay(if (taps == 0) 1500 else 5000)
                if (web !== view) return@launch
                view.evaluateJavascript(script) { raw ->
                    val point = raw?.trim('"')?.split(',')?.mapNotNull { it.toFloatOrNull() }
                    if (point?.size == 2 && web === view && next == null) {
                        val density = resources.displayMetrics.density
                        tap(view, point[0] * density, point[1] * density)
                        taps++
                    }
                }
                delay(500)
            }
        }
    }

    private fun tap(view: WebView, x: Float, y: Float) {
        val now = android.os.SystemClock.uptimeMillis()
        for ((i, action) in intArrayOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP).withIndex()) {
            val event = android.view.MotionEvent.obtain(now, now + i * 60L, action, x, y, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createLoader() = WebView(this).apply {
        web = this
        isFocusable = false
        importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(true)
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.isForMainFrame

            @Deprecated("Android 6")
            override fun shouldOverrideUrlLoading(view: WebView, url: String) = !isSite(url) && !isEmbed(url)

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url.toString()
                if (request.method != "GET" || request.isForMainFrame) return null
                if (isMaster(url)) {
                    runOnUiThread {
                        // On a series page the first stream is just the default episode: wait for the chosen one.
                        if (web === view && next == null && (embed == null || awaiting)) {
                            next = url
                            dispatchIfReady()
                        }
                    }
                } else if (embed == null && isEmbed(url)) {
                    runOnUiThread { if (web === view) openSeries(url) }
                }
                return null
            }

            override fun onPageFinished(view: WebView, url: String) {
                val series = embed
                if (series != null) {
                    if (url.substringBefore('#') == series.substringBefore('#')) {
                        view.evaluateJavascript(SETUP, null)
                        prepareSeries()
                    }
                } else if (isSite(url) && url == page) startPlayback(view)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) fail("Перевірте з’єднання з інтернетом")
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame) fail("Сторінка відео недоступна")
            }
        }
        loadUrl(embed ?: page, if (embed != null) mapOf("Referer" to SITE) else emptyMap())
    }
}

private val Ink = Color(0xFF0B0D14)
private val Panel = Color(0xFF1C202E)
private val Gold = Color(0xFFFFDA53)
private val Muted = Color(0xFFADB5CB)

@Composable
private fun PickChip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focus by remember { mutableStateOf(false) }
    val fg = if (selected || focus) Ink else Color.White
    Box(modifier.heightIn(min = 44.dp)
        .onFocusChanged { focus = it.isFocused }
        .background(when { focus && selected -> Gold; focus -> Color.White; selected -> Color(0xFFE6C84B); else -> Panel }, RoundedCornerShape(24.dp))
        .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
        Text(label, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun EpisodePicker(
    title: String, lists: Lists, picked: Pair<Int, Int>, refreshing: Boolean,
    onVoice: (Int) -> Unit, onSeason: (Int) -> Unit, onEpisode: (Int) -> Unit, back: () -> Unit
) {
    Column(Modifier.safeDrawingPadding().padding(horizontal = 28.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), fontSize = 24.sp, fontWeight = FontWeight.Black, maxLines = 2)
            PickChip("Назад", false, onClick = back)
        }
        if (lists.voices.size > 1) {
            Text("Озвучення", color = Muted, fontSize = 13.sp)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(lists.voices) { i, name -> PickChip(name, i == lists.voice) { onVoice(i) } }
            }
        }
        if (lists.seasons.size > 1) {
            Text("Сезон", color = Muted, fontSize = 13.sp)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(lists.seasons) { i, name -> PickChip(name, i == picked.first) { onSeason(i) } }
            }
        }
        Text(if (refreshing) "Оновлюємо список…" else "Серія", color = Muted, fontSize = 13.sp)
        key(lists.season, lists.episodes.size) {
            val grid = rememberLazyGridState(initialFirstVisibleItemIndex = if (picked.first == lists.season) picked.second else 0)
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { try { focus.requestFocus() } catch (_: IllegalStateException) {} }
            LazyVerticalGrid(GridCells.Adaptive(124.dp), state = grid,
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(lists.episodes) { i, name ->
                    val mark = picked.first == lists.season && i == picked.second
                    PickChip(name, mark, Modifier.fillMaxWidth().then(if (mark || (i == 0 && picked.first != lists.season)) Modifier.focusRequester(focus) else Modifier)) {
                        onEpisode(i)
                    }
                }
            }
        }
    }
}
