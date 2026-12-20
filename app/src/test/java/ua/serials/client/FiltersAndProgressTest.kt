package ua.serials.client

import org.junit.Assert.*
import org.junit.Test

class FiltersAndProgressTest {
    @Test fun sectionComesFromShelfUrl() {
        assertEquals("films", Filters.section(SITE + "films/"))
        assertEquals("series", Filters.section(SITE + "series/"))
        assertNull(Filters.section(SITE + "anime/"))
        assertNull(Filters.section("https://evil.example/films/"))
    }

    @Test fun urlCombinesGenreAndYear() {
        val horror = Filters.genres("films").first { it.label == "Жахи" }
        assertEquals(SITE + "films/f-horror/best/2025/", Filters.url("films", horror, 2025))
        assertEquals(SITE + "films/f-horror/", Filters.url("films", horror, null))
        assertEquals(SITE + "series/best/2024/", Filters.url("series", null, 2024))
        assertEquals(SITE + "series/comedy/", Filters.url("series", Filters.genres("series").first { it.slug == "comedy" }, null))
        assertEquals(SITE + "cartoons/", Filters.url("cartoons", null, null))
    }

    @Test fun onlyFilmsAndSeriesHaveGenres() {
        assertTrue(Filters.genres("films").size > Filters.genres("series").size)
        assertTrue(Filters.genres("cartoons").isEmpty())
        assertEquals(2026, Filters.years(2026).first())
    }

    @Test fun resumePointKeepsOnlyMeaningfulPositions() {
        assertEquals(600_000L, resumePoint(600_000, 6_000_000, false))
        assertNull(resumePoint(5_000, 6_000_000, false))
        assertNull(resumePoint(5_900_000, 6_000_000, false))
        assertNull(resumePoint(600_000, 6_000_000, true))
        assertEquals(600_000L, resumePoint(600_000, 0, false))
    }

    @Test fun timeFormat() {
        assertEquals("42:10", formatTime(2_530_000))
        assertEquals("1:05:03", formatTime(3_903_000))
    }
}
