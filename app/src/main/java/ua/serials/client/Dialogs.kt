package ua.serials.client

import android.content.Intent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.transform.RoundedCornersTransformation
import kotlinx.coroutines.launch
import java.io.IOException

// Compose is kept only for the dialogs: they are short-lived and not scrolled at frame rate.
private val Ink = Color(0xFF0B0D14)
private val Panel = Color(0xFF1C202E)
private val Gold = Color(0xFFFFDA53)
private val Muted = Color(0xFFADB5CB)
private val White = Color.White
private val LocalTv = staticCompositionLocalOf { false }

enum class Play { Resume, Fresh, Pick }

private fun isSeries(movie: Movie, info: Info?) =
    info?.meta?.contains("серіал", ignoreCase = true) == true || movie.subtitle.contains("сезон", ignoreCase = true)

class PickerRequest(val title: String, val options: List<String>, val selected: String, val onPick: (Int) -> Unit)

@Composable
fun DialogHost(
    activity: ComponentActivity, model: CatalogModel, favorites: Favorites, players: VideoPlayers, progress: Progress, history: History,
    tv: Boolean, picker: PickerRequest?, closePicker: () -> Unit, site: (String) -> Unit
) {
    val state by model.ui.collectAsStateWithLifecycle()
    val saved by favorites.movies.collectAsStateWithLifecycle(emptyList())
    MaterialTheme(colorScheme = darkColorScheme(primary = Gold, background = Ink, surface = Panel)) {
        CompositionLocalProvider(LocalTv provides tv) {
            picker?.let { request ->
                OptionPicker(request.title, request.options, request.selected, closePicker) { index ->
                    closePicker()
                    request.onPick(index)
                }
            }
            state.selected?.let { movie ->
                val id by players.selected.collectAsStateWithLifecycle(initialValue = null)
                var options by remember { mutableStateOf(players.available()) }
                val selected = preferred(options, id)
                var choose by rememberSaveable { mutableStateOf(false) }
                var playAfterChoice by rememberSaveable { mutableStateOf(false) }
                var mode by rememberSaveable { mutableStateOf(Play.Resume) }
                val resume by remember(movie.url) { progress.resume(movie.url) }
                    .collectAsStateWithLifecycle(initialValue = null)
                val series = isSeries(movie, state.info)
                val start: (VideoPlayer) -> Unit = { player ->
                    activity.lifecycleScope.launch { try { history.add(movie) } catch (_: IOException) {} }
                    activity.startActivity(Intent(activity, StreamActivity::class.java)
                        .putExtra("url", movie.url).putExtra("title", movie.title).putExtra("player", player.id)
                        .putExtra("position", if (mode == Play.Fresh) 0L else resume?.position ?: 0L)
                        .apply {
                            if (series) {
                                putExtra("pick", mode != Play.Resume)
                                if (mode == Play.Resume && resume?.episode != null) {
                                    putExtra("episode", resume?.episode).putExtra("voice", resume?.voice)
                                }
                            }
                        })
                }
                val chooser: (Boolean) -> Unit = { play ->
                    options = players.available()
                    playAfterChoice = play
                    choose = true
                }
                Details(movie, state.info, saved.any { it.url == movie.url }, series,
                    player = selected?.label, resume = resume, change = { chooser(false) },
                    close = { model.select(null) }, play = { how ->
                        mode = how
                        if (selected != null && players.available().any { it.id == selected.id }) start(selected)
                        else chooser(true)
                    },
                    toggle = {
                        activity.lifecycleScope.launch {
                            try { favorites.toggle(movie) } catch (_: IOException) {
                                Toast.makeText(activity, "Не вдалося оновити обране", Toast.LENGTH_SHORT).show()
                            }
                        }
                    })
                if (choose) PlayerPicker(options, selected, { choose = false }, {
                    choose = false
                    site(movie.url)
                }) { player ->
                    choose = false
                    activity.lifecycleScope.launch {
                        try {
                            players.save(player)
                        } catch (_: IOException) {
                            Toast.makeText(activity, "Не вдалося зберегти вибір", Toast.LENGTH_SHORT).show()
                        }
                    }
                    if (playAfterChoice) start(player)
                }
            }
        }
    }
}


@Composable
private fun Modifier.initialFocus(active: Boolean): Modifier {
    if (!active) return this
    val requester = remember { FocusRequester() }
    LaunchedEffect(requester) { requester.requestFocus() }
    return focusRequester(requester)
}

@Composable
private fun Action(
    icon: ImageVector, label: String, modifier: Modifier = Modifier,
    text: Boolean = false, primary: Boolean = false, onClick: () -> Unit
) {
    var focus by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(28.dp)
    val fg = if (primary || focus) Ink else White
    Row(modifier.heightIn(min = 48.dp).widthIn(min = 48.dp)
        .onFocusChanged { focus = it.isFocused }
        .background(when { focus && primary -> Gold; focus -> White; primary && LocalTv.current -> Muted; primary -> Gold; else -> Panel }, shape)
        .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClick)
        .padding(horizontal = if (text) 16.dp else 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, if (text) null else label, Modifier.size(23.dp), tint = fg)
        if (text) Text(label, Modifier.padding(start = 6.dp), color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Poster(movie: Movie, modifier: Modifier, radius: Dp = 10.dp) = RoundedImage(movie.poster, modifier, radius)


/** Corners are baked into the bitmap once, so scrolling does not pay for a rounded clip on every frame. */
@Composable
private fun RoundedImage(url: String, modifier: Modifier, radius: Dp) {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { radius.toPx() }
    val request = remember(url, px) {
        ImageRequest.Builder(context).data(url).transformations(RoundedCornersTransformation(px)).build()
    }
    AsyncImage(request, null, modifier, placeholder = remember { ColorPainter(Panel) },
        contentScale = ContentScale.Crop, error = painterResource(R.drawable.mark))
}

@Composable
private fun OptionPicker(title: String, options: List<String>, selected: String, close: () -> Unit, pick: (Int) -> Unit) {
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(16.dp).widthIn(max = 640.dp), shape = RoundedCornerShape(20.dp), color = Panel, contentColor = White) {
            Column(Modifier.padding(20.dp)) {
                Text(title, fontWeight = FontWeight.Bold, fontSize = 21.sp, modifier = Modifier.padding(bottom = 12.dp))
                val start = options.indexOf(selected).coerceAtLeast(0)
                val grid = rememberLazyGridState(initialFirstVisibleItemIndex = start)
                LazyVerticalGrid(GridCells.Adaptive(if (options.any { it.length > 14 }) 260.dp else if (LocalTv.current) 150.dp else 120.dp), state = grid,
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(options) { index, label ->
                        Action(if (label == selected) Icons.Default.Check else Icons.Default.PlayArrow, label,
                            Modifier.fillMaxWidth().initialFocus(index == start), text = true, primary = label == selected) { pick(index) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Details(
    movie: Movie, info: Info?, saved: Boolean, series: Boolean, player: String?, resume: Resume?,
    change: () -> Unit, close: () -> Unit, play: (Play) -> Unit, toggle: () -> Unit
) {
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(16.dp).widthIn(max = 680.dp), shape = RoundedCornerShape(22.dp), color = Panel, contentColor = White) {
            Column(Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(movie.title, Modifier.weight(1f), fontSize = 23.sp, lineHeight = 27.sp, fontWeight = FontWeight.Black,
                        maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Action(Icons.Default.Close, "Закрити", onClick = close)
                }
                Row(Modifier.weight(1f, fill = false).padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Poster(movie, Modifier.width(if (LocalTv.current) 160.dp else 98.dp).aspectRatio(.71f))
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        if (movie.subtitle.isNotBlank()) Text(movie.subtitle, color = Muted, fontSize = 14.sp)
                        if (info == null) CircularProgressIndicator(Modifier.size(24.dp))
                        else {
                            if (info.rating.isNotBlank()) Text("IMDb  " + info.rating, color = Gold, fontWeight = FontWeight.Bold)
                            if (info.meta.isNotBlank()) Text(info.meta, color = Muted, fontSize = 14.sp)
                            Text(info.plot.ifBlank { "Докладніше на сторінці перегляду" }, Modifier.padding(top = 8.dp), lineHeight = 21.sp, fontSize = 15.sp)
                        }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val position = resume?.position
                    if (series) {
                        if (position != null && resume.episode != null) {
                            Action(Icons.Default.PlayArrow, "Продовжити: ${episodeLabel(resume.episode)} з ${formatTime(position)}",
                                Modifier.initialFocus(LocalTv.current), true, true) { play(Play.Resume) }
                            Action(Icons.Default.Menu, "Вибрати серію", text = true) { play(Play.Pick) }
                        } else {
                            Action(Icons.Default.Menu, "Вибрати серію", Modifier.initialFocus(LocalTv.current), true, true) { play(Play.Pick) }
                        }
                    } else if (position != null) {
                        Action(Icons.Default.PlayArrow, "Продовжити з ${formatTime(position)}", Modifier.initialFocus(LocalTv.current), true, true) { play(Play.Resume) }
                        Action(Icons.Default.Refresh, "Спочатку", text = true) { play(Play.Fresh) }
                    } else {
                        Action(Icons.Default.PlayArrow, "Дивитися", Modifier.initialFocus(LocalTv.current), true, true) { play(Play.Fresh) }
                    }
                    Action(Icons.Default.Settings, player ?: "Плеєр", text = LocalTv.current, onClick = change)
                    Action(if (saved) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        if (saved) "Вилучити з обраного" else "До обраного", onClick = toggle)
                }
            }
        }
    }
}

@Composable
private fun PlayerPicker(
    options: List<VideoPlayer>, selected: VideoPlayer?, close: () -> Unit,
    site: () -> Unit, choose: (VideoPlayer) -> Unit
) {
    Dialog(close) {
        Surface(shape = RoundedCornerShape(20.dp), color = Panel, contentColor = White) {
            Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Виберіть плеєр", fontWeight = FontWeight.Bold, fontSize = 21.sp)
                Text(if (options.isEmpty()) "Немає плеєрів для мережевого відео. Встановіть плеєр із підтримкою HLS."
                    else "Застосунок запам’ятає вибір для всіх відео.", color = Muted)
                options.forEachIndexed { index, player ->
                    Action(if (player == selected) Icons.Default.Check else Icons.Default.PlayArrow,
                        player.label, Modifier.fillMaxWidth().initialFocus(LocalTv.current && index == 0),
                        text = true, primary = player == selected) { choose(player) }
                }
                HorizontalDivider()
                Action(Icons.Default.Menu, "Серії й озвучення на сайті",
                    Modifier.fillMaxWidth().initialFocus(LocalTv.current && options.isEmpty()), text = true, onClick = site)
                Action(Icons.AutoMirrored.Filled.ArrowBack, "Назад", Modifier.fillMaxWidth(), text = true, onClick = close)
            }
        }
    }
}

