package ua.serials.client

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.net.URI

// Only the provider's HTTPS HLS master, never a banner, trailer MP4 or a segment.
fun isMaster(url: String): Boolean = runCatching {
    val uri = URI(url)
    val host = uri.host ?: return false
    uri.scheme == "https" && uri.rawAuthority == host &&
        (host == "tortuga.tw" || host.endsWith(".tortuga.tw")) &&
        uri.rawPath.matches(Regex("/t/[^/]+/[^/]+/index[.]m3u8")) && uri.rawFragment == null
}.getOrDefault(false)

private val Context.playerStore by preferencesDataStore("video_player")
private val choice = stringPreferencesKey("component")

data class VideoPlayer(val id: String, val label: String, val mime: String, val builtIn: Boolean) {
    fun intent(stream: String, title: String, position: Long = 0): Intent {
        require(isMaster(stream))
        return Intent(Intent.ACTION_VIEW).apply {
            component = requireNotNull(ComponentName.unflattenFromString(id))
            setDataAndType(Uri.parse(stream), mime)
            putExtra(Intent.EXTRA_TITLE, title)
            putExtra("title", title)
            // MX Player style API, understood by Just Player: start offset and a result with the end position.
            putExtra("return_result", true)
            if (position > 0) putExtra("position", position.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        }
    }
}

class VideoPlayers(context: Context) {
    private val app = context.applicationContext
    private val pm = app.packageManager
    val selected = app.playerStore.data.map { it[choice] }.catch {
        if (it is IOException) emit(null) else throw it
    }

    suspend fun save(player: VideoPlayer) {
        app.playerStore.edit { it[choice] = player.id }
    }

    fun available(): List<VideoPlayer> {
        val sample = Uri.parse("https://example.org/index.m3u8")
        return listOf("application/vnd.apple.mpegurl", "application/x-mpegURL", "video/*").flatMap { mime ->
            val request = Intent(Intent.ACTION_VIEW).setDataAndType(sample, mime)
            pm.queryIntentActivities(request, PackageManager.MATCH_DEFAULT_ONLY).mapNotNull { result ->
                val activity = result.activityInfo
                if (!activity.exported || !activity.enabled ||
                    activity.packageName == "com.google.android.tv.frameworkpackagestubs") return@mapNotNull null
                val system = activity.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0
                val builtIn = system && activity.packageName == "com.android.gallery3d"
                val label = if (builtIn) "Системний плеєр" else result.loadLabel(pm).toString()
                VideoPlayer(ComponentName(activity.packageName, activity.name).flattenToString(), label, mime, builtIn)
            }
        }.distinctBy { it.id.substringBefore('/') }
            .sortedWith(compareByDescending<VideoPlayer> { it.builtIn }
                .thenByDescending { it.id.startsWith("com.brouken.player/") }.thenBy { it.label })
    }
}

fun preferred(players: List<VideoPlayer>, id: String?): VideoPlayer? =
    if (id == null) players.firstOrNull { it.builtIn } else players.find { it.id == id }
