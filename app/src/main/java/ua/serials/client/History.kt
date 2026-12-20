package ua.serials.client

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import java.io.IOException

private val Context.historyStore by preferencesDataStore("history")

private const val LIMIT = 15

/** Titles the user started watching, newest first. */
class History(context: Context) {
    private val store = context.applicationContext.historyStore
    private val key = stringPreferencesKey("recent")

    private fun decode(value: String?) = buildList {
        val data = JSONArray(value ?: "[]")
        for (i in 0 until data.length()) {
            val item = data.getJSONArray(i)
            add(Movie(item.getString(0), item.getString(1), item.getString(2), item.getString(3)))
        }
    }

    val movies = store.data.catch {
        if (it is IOException) emit(emptyPreferences()) else throw it
    }.map { decode(it[key]) }.distinctUntilChanged()

    suspend fun add(movie: Movie) {
        store.edit { prefs ->
            val list = decode(prefs[key]).filter { it.url != movie.url }
            val next = (listOf(movie.copy(rating = "")) + list).take(LIMIT)
            prefs[key] = JSONArray().apply {
                next.forEach { put(JSONArray(listOf(it.url, it.title, it.poster, it.subtitle))) }
            }.toString()
        }
    }
}
