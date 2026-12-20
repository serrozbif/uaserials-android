package ua.serials.client

import java.util.Calendar

data class Genre(val label: String, val slug: String)

/** Genre and year pages of uaserials.com: `/{section}/{genre}/best/{year}/`. */
object Filters {
    private val series = listOf(
        Genre("Драма", "drama"), Genre("Комедія", "comedy"), Genre("Мелодрама", "melodrama"),
        Genre("Фантастика", "fantastic"), Genre("Фентезі", "fantasy"), Genre("Жахи", "horror"),
        Genre("Трилер", "thriller"), Genre("Детектив", "detective"), Genre("Кримінал", "crime"),
        Genre("Бойовик", "action"), Genre("Вестерн", "western"), Genre("Сімейний", "family"),
        Genre("Пригоди", "adventure"), Genre("Історичний", "history"), Genre("Військовий", "war"),
        Genre("Біографічний", "biography"), Genre("Спортивний", "sport"), Genre("Музичний", "music"),
        Genre("Документальний", "documentary")
    )
    private val films = (series + listOf(Genre("Мюзикл", "musical"), Genre("Короткий метр", "short")))
        .map { it.copy(slug = "f-" + it.slug) }

    private val sections = mapOf("films" to films, "series" to series, "cartoons" to emptyList(), "fcartoon" to emptyList())

    /** The first path segment of a section URL such as `https://uaserials.com/films/`, or null if unsupported. */
    fun section(url: String): String? {
        if (!isSite(url)) return null
        val segment = url.substringAfter("://").substringAfter('/').substringBefore('?').trim('/')
        return segment.takeIf { it in sections }
    }

    fun genres(section: String): List<Genre> = sections[section].orEmpty()

    fun years(now: Int = Calendar.getInstance().get(Calendar.YEAR)): List<Int> = (now downTo 1980).toList()

    fun url(section: String, genre: Genre?, year: Int?): String = buildString {
        append(SITE).append(section).append('/')
        if (genre != null) append(genre.slug).append('/')
        if (year != null) append("best/").append(year).append('/')
    }
}
