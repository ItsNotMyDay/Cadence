package com.itsnotmyday.cade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapQueryParserTest {
    @Test
    fun extractsPlaceFromShowOnMapCommand() {
        assertEquals("Эйфелеву башню", MapQueryParser.extractQuery("Покажи на карте Эйфелеву башню"))
    }

    @Test
    fun extractsPlaceFromWhereIsQuestion() {
        assertEquals("Эйфелева башня", MapQueryParser.extractQuery("Где находится Эйфелева башня?"))
    }

    @Test
    fun extractsPlaceFromDirectionsQuestion() {
        assertEquals("аэропорта Шереметьево", MapQueryParser.extractQuery("Как добраться до аэропорта Шереметьево"))
    }

    @Test
    fun handlesNestedNavigationPhrasing() {
        assertEquals(
            "Музей Ван Гога",
            MapQueryParser.extractQuery("Покажи мне, где находится Музей Ван Гога")
        )
    }

    @Test
    fun extractsNearestPlaceWithoutDroppingUsefulContext() {
        assertEquals(
            "аптеку рядом со мной",
            MapQueryParser.extractQuery("Найди ближайшую аптеку рядом со мной")
        )
    }

    @Test
    fun detectsMapIntentButNotCurrentLocationQuestion() {
        assertTrue(MapQueryParser.isMapIntent("Где находится музей?"))
        assertTrue(MapQueryParser.isMapIntent("Покажи на карте музей"))
        assertFalse(MapQueryParser.isMapIntent("Где я сейчас?"))
    }

    @Test
    fun returnsNullWhenNoDestinationWasProvided() {
        assertEquals(null, MapQueryParser.extractQuery("Открой карту"))
    }
}
