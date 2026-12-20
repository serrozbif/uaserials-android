package ua.serials.client

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

const val SITE = "https://uaserials.com/"

fun isSite(url: String): Boolean = runCatching {
    val uri = URI(url)
    uri.scheme == "https" && uri.rawAuthority in setOf("uaserials.com", "www.uaserials.com")
}.getOrDefault(false)

data class Movie(val url: String, val title: String, val poster: String, val subtitle: String = "", val rating: String = "")
data class Shelf(val title: String, val url: String, val movies: List<Movie>)
data class Collection(val url: String, val title: String, val cover: String, val count: String)
data class Page(val movies: List<Movie>, val next: String? = null)
data class Info(val rating: String, val meta: String, val plot: String)

fun searchUrl(query: String, byRating: Boolean = false) = SITE + "index.php?do=search&subaction=search&story=" +
    URLEncoder.encode(query.trim(), "UTF-8") + if (byRating) "&sort=rating" else ""

object CatalogParser {
    private fun cards(root: Element) = root.select("a.short-img, a.uas-card[data-uas-type=post]").mapNotNull { a ->
        val url = a.absUrl("href")
        val img = a.selectFirst("img") ?: return@mapNotNull null
        val title = a.selectFirst(".uas-card__title")?.text() ?: img.attr("alt")
        val poster = img.absUrl("data-src").ifBlank { img.absUrl("src") }
        if (!isSite(url) || title.isBlank()) return@mapNotNull null
        val labels = a.select(".short-label, .uas-card__year").eachText().joinToString("  ·  ")
        val rating = a.selectFirst(".uas-card__rating")?.text().orEmpty()
        Movie(url, title, poster.takeIf(::isSite).orEmpty(), labels, rating)
    }.distinctBy(Movie::url)

    fun home(doc: Document): List<Shelf> = doc.select(".sect").mapNotNull { section ->
        val link = section.selectFirst(".main-title a") ?: return@mapNotNull null
        val url = link.absUrl("href")
        val items = cards(section)
        if (items.isEmpty() || !isSite(url)) null else Shelf(link.text(), url, items)
    }.ifEmpty { throw IOException("Missing sections") }

    fun page(doc: Document): Page {
        val items = cards(doc)
        if (items.isEmpty() && doc.selectFirst(".uas-res") == null) throw IOException("Missing cards")
        val current = doc.select(".navigation span").firstNotNullOfOrNull { it.text().toIntOrNull() } ?: 1
        val next = doc.select(".navigation a").firstOrNull { it.text().toIntOrNull() == current + 1 }
        return Page(items, next?.absUrl("href")?.takeIf(::isSite))
    }

    fun collections(doc: Document): List<Collection> = doc.select(".uas-collection a").mapNotNull { a ->
        val url = a.absUrl("href")
        val img = a.selectFirst("img")
        val cover = img?.absUrl("data-src")?.ifBlank { img.absUrl("src") }.orEmpty()
        val title = a.selectFirst(".uas-col-title")?.text().orEmpty()
        if (!isSite(url) || title.isBlank()) null
        else Collection(url, title, cover.takeIf(::isSite).orEmpty(), a.selectFirst(".uas-col-count")?.text().orEmpty())
    }.distinctBy(Collection::url).ifEmpty { throw IOException("Missing collections") }

    fun info(doc: Document): Info {
        val year = doc.selectFirst(".short-list a[href*=/year/]")?.text()
        val genres = doc.select(".short-list li").firstOrNull { it.text().startsWith("Жанр:") }
            ?.select("a")?.eachText()?.take(3)?.joinToString(", ")
        val age = doc.selectFirst(".short-agerating")?.text()
        return Info(
            doc.selectFirst(".short-rate-imdb span")?.text().orEmpty(),
            listOfNotNull(year, age, genres).joinToString("   •   "),
            doc.selectFirst(".ftext")?.text().orEmpty()
        )
    }
}

interface Catalog {
    suspend fun home(): List<Shelf>
    suspend fun page(url: String): Page
    suspend fun info(movie: Movie): Info
    suspend fun collections(): List<Collection> = emptyList()
    suspend fun rating(movie: Movie): String = info(movie).rating
}

class SiteCatalog : Catalog {
    private suspend fun <T> read(url: String, parse: (Document) -> T) = withContext(Dispatchers.IO) {
        require(isSite(url))
        val doc = Jsoup.connect(url).timeout(15000).maxBodySize(4_000_000)
            .userAgent(AGENT)
            .header("Accept-Language", "uk").get()
        if (!isSite(doc.location())) throw IOException("Unexpected redirect")
        parse(doc)
    }
    override suspend fun home() = read(SITE, CatalogParser::home)
    override suspend fun page(url: String) = read(url, CatalogParser::page)
    override suspend fun info(movie: Movie) = read(movie.url, CatalogParser::info)
    override suspend fun collections() = read(SITE + "collections/", CatalogParser::collections)

    /**
     * Only the rating is needed for a tile, and it sits near the top of the page: read the first
     * chunks and stop, instead of downloading and parsing the whole document.
     */
    override suspend fun rating(movie: Movie): String = withContext(Dispatchers.IO) {
        require(isSite(movie.url))
        val background = runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
        val connection = URL(movie.url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15000
            connection.readTimeout = 15000
            connection.setRequestProperty("User-Agent", AGENT)
            connection.setRequestProperty("Accept-Language", "uk")
            if (connection.responseCode != 200) throw IOException("HTTP " + connection.responseCode)
            if (!isSite(connection.url.toString())) throw IOException("Unexpected redirect")
            val text = StringBuilder()
            val chunk = CharArray(8192)
            connection.inputStream.bufferedReader(Charsets.ISO_8859_1).use { reader ->
                while (text.length < 120_000) {
                    val n = reader.read(chunk)
                    if (n < 0) break
                    text.append(chunk, 0, n)
                    ratingPattern.find(text, maxOf(0, text.length - n - 160))?.let { return@withContext it.groupValues[1] }
                }
            }
            ""
        } finally {
            connection.disconnect()
            if (background.isSuccess) runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT) }
        }
    }
}

private const val AGENT = "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 Chrome/130.0 Mobile Safari/537.36"
private val ratingPattern = Regex("short-rate-imdb[^>]*><span>([0-9]+(?:[.][0-9]+)?)</span>")
