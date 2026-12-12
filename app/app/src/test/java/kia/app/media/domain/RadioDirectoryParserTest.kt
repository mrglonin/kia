package kia.app.media.domain

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioDirectoryParserTest {
    private val cities = RadioDirectoryParser.cities(File("src/main/assets/radio_cities.tsv").readText())

    @Test fun readsTheUsualTable() {
        val text = """
            {| class="wikitable sortable"
            |-
            ! width="10px" |Частота
            !Логотип
            ! width="200px" |Название
            !Место установки
            !Бывшие радиостанции
            |-
            |'''71,66'''
            |
            |Старая УКВ
            |
            |
            |-
            |'''91,5'''
            |
            |
            |
            |'''Радио Рекорд Астана'''
            |-
            |'''101,8'''
            |{{Таб-лого/Народное радио (Казахстан)}}
            |Народное радио (Казахстан)
            |1 кВт
            |'''Радио Рекорд'''
            |-
            |'''104,5'''
            |{{Таб-лого/Ретро FM}}
            |[[Ретро FM|Ретро FM Казахстан]]<ref>a|b</ref>
            |ОРТПЦ
            |-
            |'''105,9'''
            |
            |[[Радио России]] / ГТРК*
            |}
        """.trimIndent()
        assertEquals(mapOf("101.8" to "Народное радио", "104.5" to "Ретро FM", "105.9" to "Радио России"),
            RadioDirectoryParser.stations(text))
    }

    @Test fun findsColumnsByHeaderAndHonoursRowspan() {
        val text = "{|\n!Лого\n!Частота\n!название\n|-\n|\n| rowspan=\"2\" |88,0\n|Первая\n|-\n|\n|Вторая\n|-\n|\n|89,1\n|Третья\n|}"
        assertEquals(mapOf("88.0" to "Первая", "89.1" to "Третья"), RadioDirectoryParser.stations(text))
    }

    @Test fun tableWithoutNamesGivesNothing() =
        assertTrue(RadioDirectoryParser.stations("{|\n!87,7 МГц\n!88,1 МГц\n|-\n|a\n|b\n|}").isEmpty())

    @Test fun choosesTheNearestCityWithinRadioRange() {
        assertEquals("Астана", RadioDirectoryParser.nearest(cities, 51.128, 71.430, null)?.name)
        assertEquals("Алматы", RadioDirectoryParser.nearest(cities, 43.238, 76.945, null)?.name)
        assertNull(RadioDirectoryParser.nearest(cities, 48.0, 70.0, null))
    }

    @Test fun keepsTheCurrentCityNearTheBorder() {
        val a = RadioCity("А", 50.0, 70.0, "a")
        val b = RadioCity("Б", 50.0, 71.0, "b")
        assertEquals("a", RadioDirectoryParser.nearest(listOf(a, b), 50.0, 70.52, "a")?.page)
        assertEquals("b", RadioDirectoryParser.nearest(listOf(a, b), 50.0, 70.60, "a")?.page)
    }
}
