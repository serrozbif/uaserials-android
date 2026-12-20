package ua.serials.client

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import java.io.IOException

private val Context.library by preferencesDataStore("library")

class Favorites(context: Context) {
    private val store = context.applicationContext.library
    private val key = stringPreferencesKey("favorites")

    private fun decode(value: String?) = buildList {
        val data = JSONArray(value ?: "[]")
        for (i in 0 until data.length()) {
            val item = data.getJSONArray(i)
            add(Movie(item.getString(0), item.getString(1), item.getString(2), item.getString(3)))
        }
    }

    val movies = store.data.catch {
        if (it is IOException) emit(emptyPreferences()) else throw it
    }.map { decode(it[key]) }

    suspend fun toggle(movie: Movie) {
        store.edit { prefs ->
            val movies = decode(prefs[key]).toMutableList()
            if (!movies.removeAll { it.url == movie.url }) movies.add(0, movie)
            prefs[key] = JSONArray().apply {
                movies.forEach { put(JSONArray(listOf(it.url, it.title, it.poster, it.subtitle))) }
            }.toString()
        }
    }
}
