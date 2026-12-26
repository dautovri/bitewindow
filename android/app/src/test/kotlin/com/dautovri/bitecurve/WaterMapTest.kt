package com.dautovri.bitecurve

import com.dautovri.bitecurve.core.FishRanges
import com.dautovri.bitecurve.core.Species
import com.dautovri.bitecurve.map.MapRect
import com.dautovri.bitecurve.map.ScoreField
import com.dautovri.bitecurve.map.WaterAtlas
import com.dautovri.bitecurve.map.WaterLook
import com.dautovri.bitecurve.map.WaterPainter
import com.dautovri.bitecurve.map.WaterTiles
import com.dautovri.bitecurve.map.wrappedLongitude
import kotlinx.coroutines.runBlocking
import com.dautovri.bitecurve.map.WaterMapModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

/** The same cases as WaterMapTests.swift, on the same water files, and the painted picture. */
class WaterMapTest {
    private companion object {
        fun tiles(name: String) = WaterTiles(ByteBuffer.wrap(File("src/main/assets/water/$name.pack").readBytes()))
        val atlas by lazy { WaterAtlas(tiles("water750"), tiles("water75")) }
    }

    @Test fun longitudesWrap() {
        assertEquals(-179.0, 181.0.wrappedLongitude, 1e-9)
        assertEquals(179.0, (-181.0).wrappedLongitude, 1e-9)
        assertEquals(-180.0, 540.0.wrappedLongitude, 1e-9)
        assertEquals(27.9, 27.9.wrappedLongitude, 0.0)
    }

    @Test fun waterAcrossTheDateLine() {
        val reader = atlas.reader(atlas.coarse)
        for (longitude in listOf(179.5, 180.5, -179.5, -180.5)) assertEquals("$longitude", WaterTiles.Kind.SALT, reader.kind(-20.0, longitude))
    }

    /** Off Louisiana the fine tiles have gaps: the coarse ones answer there. */
    @Test fun coarseTilesFillGaps() {
        assertEquals(WaterTiles.Kind.SALT, atlas.reader(atlas.coarse).kind(29.05, -90.5))
        assertEquals(WaterTiles.Kind.SALT, atlas.reader(atlas.fine).kind(29.05, -90.5))
    }

    @Test fun aTapOnWaterKeepsItsExactPlace() {
        val found = atlas.nearestWater(-0.6123, 33.0456, 1.0)!!
        assertEquals(-0.6123, found.latitude, 0.0)
        assertEquals(33.0456, found.longitude, 0.0)
        assertFalse(found.isSalt)
    }

    @Test fun landHasNoWaterNearbyButTheCoastDoes() {
        // The Sahara, and Varna a few kilometres from the sea.
        assertNull(atlas.nearestWater(23.0, 10.0, 60.0))
        assertNotNull(atlas.nearestWater(43.21, 27.80, 60.0))
    }

    @Test fun theFieldKnowsNothingFarOutsideItsGrid() {
        val field = ScoreField(-20.0, 179.0, 1.0, 2, 3, listOf(40f, 50f, 60f, 40f, 50f, 60f), emptyList())
        assertEquals(50f, field.value(-19.5, 180.0, true)!!, 0.01f)
        assertEquals(55f, field.value(-19.5, -179.5, true)!!, 0.01f)
        assertNull(field.value(-19.5, 10.0, true))
        assertNull(field.value(40.0, 180.0, true))
    }

    @Test fun mapPlacesGoThereAndBack() {
        for (latitude in listOf(-60.0, 0.0, 43.2, 70.0)) assertEquals(latitude, MapRect.latitude(MapRect.y(latitude)), 1e-9)
        assertEquals(27.9, MapRect.longitude(MapRect.x(27.9)), 1e-9)
    }

    @Test fun theBlackSeaHasNoArcticFish() {
        val sea = FishRanges.water(43.0, 29.0, true)
        assertEquals("Black Sea", sea.sea)
        assertTrue(sea.species.isNotEmpty())
        assertFalse(sea.species.any { it.label().contains("ARCTIC") })
        assertTrue(sea.species.all { FishRanges.lives(it, true, 43.0, 29.0) })
    }

    private fun Species.label() = name

    /** Sea off Varna is green when the bite is strong and grey for a fish that is not there; land stays clear. */
    @Test fun paintsWaterOnly() = runBlocking {
        val rect = MapRect(MapRect.x(27.0), MapRect.y(43.6), MapRect.x(29.0), MapRect.y(42.6))
        val field = ScoreField(42.0, 27.0, 1.0, 3, 3, List(9) { 80f }, List(9) { 80f })
        val painter = WaterPainter(atlas)
        val strong = painter.paint(rect, 200, 140, WaterLook(field))
        assertEquals((204 shl 24) or 0x14A05C, strong.pixels[70 * 200 + 190])
        assertEquals(0, strong.pixels[70 * 200 + 5])
        val absent = Species.entries.first { it != Species.GENERAL && !FishRanges.lives(it, true, 43.1, 28.9) }
        val grey = painter.paint(rect, 200, 140, WaterLook(field, absent))
        assertEquals((158 shl 24) or 0x788291, grey.pixels[70 * 200 + 190])
    }

    @Test fun aFreshAreaForecastBeatsAnOldSavedOne() {
        val now = 1_800_000_000.0
        val old = now - 86400
        assertTrue(WaterMapModel.isAreaBetter(true, old, true, now))
        assertFalse(WaterMapModel.isAreaBetter(true, now - 3600, true, now))
        assertFalse("the area's forecast is a saved one too", WaterMapModel.isAreaBetter(true, old, true, null))
        assertTrue("only the area knows this hour", WaterMapModel.isAreaBetter(false, now, true, null))
        assertFalse(WaterMapModel.isAreaBetter(false, old, false, now))
    }
}
