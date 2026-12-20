package ua.serials.client

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.progressStore by preferencesDataStore("progress")

private const val MIN_RESUME_MS = 15_000L
private const val FINISHED = .95

/** What to remember after a player closes: a position worth resuming from, or null to forget it. */
fun resumePoint(position: Long, duration: Long, completed: Boolean): Long? = when {
    completed || position < MIN_RESUME_MS -> null
    duration > 0 && position >= duration * FINISHED -> null
    else -> position
}

fun formatTime(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = total / 60 % 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** Season and episode ("2-3" is season 2, episode 3), as the site's player numbers them. */
fun episodeLabel(id: String): String {
    val parts = id.split('-')
    return if (parts.size < 2) "серія $id" else "сезон ${parts[0]} · серія ${parts[1]}"
}

/** Where to continue: for a series also the episode and dubbing that were watched last. */
data class Resume(val episode: String?, val voice: String, val position: Long?)

/** Playback position per page URL (and episode), for players that report it back (Just Player). */
class Progress(context: Context) {
    private val store = context.applicationContext.progressStore

    private fun key(url: String, episode: String? = null) =
        stringPreferencesKey(if (episode == null) "p:$url" else "p:$url#$episode")

    private fun last(url: String) = stringPreferencesKey("l:$url")

    private val safe = store.data
        .catch { if (it is IOException) emit(androidx.datastore.preferences.core.emptyPreferences()) else throw it }

    fun position(url: String, episode: String? = null): Flow<Long?> = safe
        .map { it[key(url, episode)]?.toLongOrNull() }
        .distinctUntilChanged()

    suspend fun positionOnce(url: String, episode: String?): Long? = position(url, episode).first()

    fun resume(url: String): Flow<Resume?> = safe.map { prefs ->
        val last = prefs[last(url)]
        val episode = last?.substringBefore('|')
        val position = prefs[key(url, episode)]?.toLongOrNull()
        if (last == null && position == null) null else Resume(episode, last?.substringAfter('|', "").orEmpty(), position)
    }.distinctUntilChanged()

    suspend fun lastOnce(url: String): Resume? = resume(url).first()

    suspend fun remember(url: String, episode: String, voice: String) {
        store.edit { it[last(url)] = "$episode|$voice" }
    }

    suspend fun save(url: String, position: Long?, episode: String? = null) {
        store.edit { if (position == null) it.remove(key(url, episode)) else it[key(url, episode)] = position.toString() }
    }
}
