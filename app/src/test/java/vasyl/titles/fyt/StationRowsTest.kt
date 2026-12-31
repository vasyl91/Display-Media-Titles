package vasyl.titles.fyt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import vasyl.titles.fyt.StationRows.Row

class StationRowsTest {

    @Test
    fun theNameWithoutACityComesBeforeAFavourites() {
        val rows = listOf(Row(true, null, "Of a city", "Berlin"), Row(false, null, " Mine ", "DEF"))
        assertEquals("Mine", StationRows.titleOf(rows))
        assertEquals("Of a city", StationRows.titleOf(rows.take(1)))
    }

    @Test
    fun aNameFromSomeCityIsNotTheStations() {
        assertNull(StationRows.titleOf(listOf(Row(false, null, "Elsewhere", "Berlin"), Row(true, null, " ", "DEF"))))
        assertNull(StationRows.titleOf(emptyList()))
    }

    @Test
    fun aFavouritesCoverComesFirst() {
        val rows = listOf(Row(false, "/a.png", null, "Berlin"), Row(true, "/b.png", null, "Berlin"), Row(true, "", null, null))
        assertEquals("/b.png", StationRows.coverOf(rows))
        assertEquals("/a.png", StationRows.coverOf(rows.take(1)))
        assertNull(StationRows.coverOf(rows.takeLast(1)))
    }
}
