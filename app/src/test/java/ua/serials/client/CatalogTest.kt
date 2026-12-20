package ua.serials.client

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.jsoup.Jsoup
import org.junit.*
import org.junit.Assert.*
import java.io.IOException

class CatalogTest {
    private fun doc(markup: String) = Jsoup.parse(markup, SITE)

    @Test fun homeUsesTitlesAndLazyPosters() {
        val html = """<div class="sect"><h2 class="main-title"><a href="/series/">Серіали</a></h2>
            <a class="short-img" href="/123.html"><img data-src="/posters/123.jpg" alt="Дім">
            <div class="short-label">1 сезон</div><div class="short-label">2 серія</div></a>
            <a class="short-img" href="https://external.example"><img alt="Інше"></a></div>"""
        val shelf = CatalogParser.home(doc(html)).single()
        assertEquals(SITE + "series/", shelf.url)
        assertEquals(Movie(SITE + "123.html", "Дім", SITE + "posters/123.jpg", "1 сезон  ·  2 серія"), shelf.movies.single())
    }

    @Test fun searchAndNextPage() {
        val html = """<a class="uas-card" data-uas-type="post" href="/1.html">
            <img data-src="/1.jpg"><span class="uas-card__title"><mark>Ава</mark>тар</span></a>
            <div class="navigation"><a href="/prev">2</a><span>3</span><a href="/next">4</a></div>"""
        val page = CatalogParser.page(doc(html))
        assertEquals("Аватар", page.movies.single().title)
        assertEquals(SITE + "next", page.next)
        assertTrue(searchUrl("  Я & ти ").endsWith("%D0%AF+%26+%D1%82%D0%B8"))
    }

    @Test fun emptySearch() {
        assertTrue(CatalogParser.page(doc("<div class=uas-res></div>")).movies.isEmpty())
    }

    @Test(expected = IOException::class) fun unavailableSiteIsNotEmptySearch() {
        CatalogParser.page(doc("<html><body>Unavailable</body></html>"))
    }

    @Test fun urlPolicy() {
        assertTrue(isSite(SITE))
        listOf("http://uaserials.com", "https://uaserials.com.evil.example", "https://uaserials.com@evil.example/",
            "intent://example", "https://evil.example\\@uaserials.com").forEach { assertFalse(isSite(it)) }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ModelTest {
    private val dispatcher = StandardTestDispatcher()
    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun retryCancelAndAppend() = runTest(dispatcher) {
        val a = Movie(SITE + "a", "A", "")
        val b = Movie(SITE + "b", "B", "")
        var offline = true
        val model = CatalogModel(object : Catalog {
            override suspend fun home() = listOf(Shelf("TV", SITE, listOf(a)))
            override suspend fun info(movie: Movie) = Info("", "", "")
            override suspend fun page(url: String): Page {
                if (url == searchUrl("slow")) delay(500)
                if (offline) throw IOException()
                return if (url == SITE) Page(listOf(a, b)) else Page(listOf(a), SITE)
            }
        })
        model.open(Screen.Search)
        model.search("slow")
        runCurrent()
        assertTrue(model.ui.value.loading)
        model.search("new")
        runCurrent()
        assertTrue(model.ui.value.failed)
        offline = false
        model.load()
        advanceUntilIdle()
        assertEquals("new", model.ui.value.heading)
        assertEquals(listOf(a), model.ui.value.page.movies)
        model.load()
        advanceUntilIdle()
        assertEquals(listOf(a, b), model.ui.value.page.movies)
        assertFalse(model.ui.value.failed)
        model.open(Screen.Home)
        assertEquals(a, model.ui.value.home.single().movies.single())
    }

    @Test fun ratingSortAndLazyRatings() = runTest(dispatcher) {
        val a = Movie(SITE + "a", "A", "")
        val seen = mutableListOf<String>()
        val model = CatalogModel(object : Catalog {
            override suspend fun home() = listOf(Shelf("Фільми", SITE + "films/", listOf(a)))
            override suspend fun info(movie: Movie) = Info("7.5", "", "")
            override suspend fun page(url: String): Page { seen += url; return Page(listOf(a)) }
        })
        advanceUntilIdle()
        model.open(Screen.Category, model.ui.value.home.single())
        advanceUntilIdle()
        assertFalse(model.ui.value.sortedByRating)
        model.sort(true)
        advanceUntilIdle()
        assertTrue(model.ui.value.sortedByRating)
        assertNull(model.ui.value.year)
        assertTrue(model.ui.value.allYearsRanked)
        assertEquals(Filters.url("films", null, Filters.years().first()), seen.last())
        model.load()
        advanceUntilIdle()
        assertEquals(Filters.url("films", null, Filters.years().first() - 1), seen.last())
        model.filter(null, 2020, true)
        advanceUntilIdle()
        assertFalse(model.ui.value.allYearsRanked)
        assertEquals(Filters.url("films", null, 2020), seen.last())
        model.sort(false)
        advanceUntilIdle()
        assertNull(model.ui.value.year)
        assertEquals(SITE + "films/", seen.last())
        model.rate(a)
        model.rate(a)
        advanceUntilIdle()
        assertEquals("7.5", model.ratings.value[a.url])
        model.open(Screen.Search)
        model.sort(true)
        model.search("дім")
        advanceUntilIdle()
        assertEquals(searchUrl("дім", true), seen.last())
        assertTrue(searchUrl("дім", true).endsWith("&sort=rating"))
    }

    @Test fun searchCardsCarryRating() {
        val html = """<a class="uas-card" data-uas-type="post" href="/1.html"><img data-src="/1.jpg">
            <span class="uas-card__rating">8.1</span><span class="uas-card__title">Ава</span></a>"""
        assertEquals("8.1", CatalogParser.page(Jsoup.parse(html, SITE)).movies.single().rating)
    }

    @Test fun collectionsAreParsedAndOpenAsListings() = runTest(dispatcher) {
        val html = """<div class="uas-collection"><a href="/collections/65/"><img data-src="https://uaserials.com/media/collections/65.jpg">
            <div class="uas-col-title">Класичні комедії</div><div class="uas-col-count"><span>50</span></div></a></div>
            <div class="uas-collection"><a href="https://evil.example/x/"><div class="uas-col-title">Чужа</div></a></div>"""
        val parsed = CatalogParser.collections(Jsoup.parse(html, SITE)).single()
        assertEquals(Collection(SITE + "collections/65/", "Класичні комедії", SITE + "media/collections/65.jpg", "50"), parsed)

        val a = Movie(SITE + "a", "A", "")
        val model = CatalogModel(object : Catalog {
            override suspend fun home() = listOf(Shelf("TV", SITE, listOf(a)))
            override suspend fun info(movie: Movie) = Info("", "", "")
            override suspend fun collections() = listOf(parsed)
            override suspend fun page(url: String) = Page(listOf(a))
        })
        advanceUntilIdle()
        model.open(Screen.Collections)
        assertEquals(listOf(parsed), model.ui.value.collections)
        model.openCollection(parsed)
        advanceUntilIdle()
        assertEquals(Screen.Category, model.ui.value.screen)
        assertEquals("Класичні комедії", model.ui.value.heading)
        assertNull(model.ui.value.section)
        assertEquals(listOf(a), model.ui.value.page.movies)
        model.back()
        assertEquals(Screen.Collections, model.ui.value.screen)
        assertEquals(listOf(parsed), model.ui.value.collections)
        model.back()
        assertEquals(Screen.Home, model.ui.value.screen)
    }
}
