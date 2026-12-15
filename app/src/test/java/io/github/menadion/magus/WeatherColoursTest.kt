package io.github.menadion.magus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Meteosat over Libya (Eumetsat.kt, WeatherColours.kt, M 2026-12-15). The pure halves: reading the
// newest frame off the layer's list, where the 65E cut falls inside a tile, and what a pixel becomes.
class WeatherColoursTest {
    private val earth = 20037508.342789244

    @Test fun theNewestFrameIsTheTimeDimensionsDefault() {
        val xml = """<Layer><Dimension name="time" default="2026-12-15T12:30:00Z" units="ISO8601" nearestValue="1">2026-12-01T00:00:00.000Z/2026-12-15T12:30:00.000Z/PT15M</Dimension></Layer>"""
        assertEquals("2026-12-15T12:30:00Z", Eumetsat.frameFromCapabilities(xml))
    }

    @Test fun aListWithNoTimeGivesNoFrame() {
        assertNull(Eumetsat.frameFromCapabilities("<Layer><Name>ir108</Name></Layer>"))
    }

    @Test fun mercatorMetresTurnIntoLongitude() {
        assertEquals(180.0, WeatherColours.lonOf(earth), 1e-9)
        assertEquals(90.0, WeatherColours.lonOf(earth / 2), 1e-9)
    }

    @Test fun aTileWhollyWestOfTheFenceKeepsEveryColumn() {
        assertEquals(256, WeatherColours.cutColumn(256, 0.0, 45.0))
    }

    @Test fun aTileWhollyEastOfTheFenceKeepsNone() {
        assertEquals(0, WeatherColours.cutColumn(256, 67.5, 78.75))
    }

    @Test fun aTileAcrossTheFenceIsCutWhereColumnCentresPass65() {
        // Zoom 5 tile from 56.25E to 67.5E: 65E is 8.75 / 11.25 * 256 = 199.1 columns in. Column
        // 198's centre (198.5) is still west of it, column 199's (199.5) is east.
        assertEquals(199, WeatherColours.cutColumn(256, 56.25, 67.5))
    }

    @Test fun mercatorMetresTurnIntoLatitude() {
        assertEquals(0.0, WeatherColours.latOf(0.0), 1e-9)
        assertEquals(85.0511, WeatherColours.latOf(earth), 1e-4) // the top of a web map
    }

    @Test fun greyBecomesItsTableColourAndKeepsItsAlphaWestOfTheCut() {
        // Two columns, 0E to 90E: column 0 centre 22.5E (kept), column 1 centre 67.5E (cut).
        // Two rows near the equator, well inside the satellite's good view.
        val pixels = intArrayOf(0x80FFFFFF.toInt(), 0xFFFFFFFF.toInt(), 0x00000000, 0xFF000000.toInt())
        WeatherColours.recolourPixels(pixels, 2, WeatherColours.Box(0.0, -1.0, 90.0, 1.0))
        assertEquals(0x80, pixels[0] ushr 24)
        assertEquals(0x00AF0000, pixels[0] and 0xFFFFFF) // grey 255, the coldest: dark red
        assertEquals(0, pixels[1]) // east of 65E
        assertEquals(0, pixels[2]) // see-through stays see-through
        assertEquals(0, pixels[3]) // east of 65E
    }

    @Test fun eachRainStepBecomesItsRadarColour() {
        assertEquals(0x25A635, WeatherColours.rainColour(0xFFE3F4C0.toInt())) // 0.58 mm/h: light green
        assertEquals(0xFFFF00, WeatherColours.rainColour(0xFF60C2BF.toInt())) // 5.96 mm/h: yellow
        assertEquals(0xCD0000, WeatherColours.rainColour(0xFF0C2C85.toInt())) // 49.6 mm/h: red
    }

    @Test fun aSmoothedShadeTakesTheNearestStep() {
        // Seen in a live tile: C4E5B1 sits by the 1.47 mm/h step (C6E8B3).
        assertEquals(0x0F6016, WeatherColours.rainColour(0xFFC4E5B1.toInt()))
    }

    @Test fun aLoadWhereEveryTileFailsWarnsOnceUntilOneGetsThrough() {
        val t = WeatherTraffic
        fun load(vararg outcomes: WeatherTraffic.Outcome) {
            outcomes.forEach { t.started() }
            outcomes.forEach { t.finished(it) }
        }
        load(WeatherTraffic.Outcome.ANSWERED) // a clean start, whatever ran before
        val before = t.allFailed.value
        load(WeatherTraffic.Outcome.FAILED, WeatherTraffic.Outcome.FAILED)
        assertEquals(before + 1, t.allFailed.value)
        assertEquals(0, t.inFlight.value)
        load(WeatherTraffic.Outcome.FAILED) // still offline: no second message
        assertEquals(before + 1, t.allFailed.value)
        load(WeatherTraffic.Outcome.ANSWERED, WeatherTraffic.Outcome.FAILED) // one got through
        load(WeatherTraffic.Outcome.FAILED)
        assertEquals(before + 2, t.allFailed.value)
    }

    @Test fun cancelledTilesAreNotFailures() {
        val t = WeatherTraffic
        t.started(); t.finished(WeatherTraffic.Outcome.ANSWERED)
        val before = t.allFailed.value
        t.started(); t.started()
        t.finished(WeatherTraffic.Outcome.CANCELLED); t.finished(WeatherTraffic.Outcome.CANCELLED)
        assertEquals(before, t.allFailed.value)
    }

    @Test fun aTilesBoxGivesItsAddress() {
        // Edges in metres worked out separately (Python, from the tile numbers).
        // Tripoli (13.2E, 32.9N) sits in 6/34/25: 11.25E to 16.875E, 31.95N to 36.6N.
        assertEquals("6/34/25", WeatherColours.tileAddress(1252344.271424327, 1878516.4071364924, 4383204.9499851465))
        assertEquals("3/4/2", WeatherColours.tileAddress(0.0, 5009377.085697312, 10018754.171394622))
        assertEquals("0/0/0", WeatherColours.tileAddress(-20037508.342789244, 20037508.342789244, 20037508.342789244))
        // The same Greece-and-Turkey tile with a little float noise on every edge.
        assertEquals("5/18/12", WeatherColours.tileAddress(2504688.9, 3757032.4, 5009377.3))
        assertNull(WeatherColours.tileAddress(5.0, 5.0, 0.0))
    }

    @Test fun rainGoesSeeThroughWhereTheRadarReaches() {
        // Two columns near Libya, well inside the fence and the edge; radar covers the right half.
        val coverage = WeatherColours.Coverage(2, booleanArrayOf(false, true, false, true))
        val pixels = IntArray(4) { 0xFFE3F4C0.toInt() }
        WeatherColours.recolourRainPixels(pixels, 2, WeatherColours.Box(10.0, 25.0, 20.0, 30.0), coverage)
        assertEquals(0xFF25A635.toInt(), pixels[0])
        assertEquals(0, pixels[1])
        assertEquals(0xFF25A635.toInt(), pixels[2])
        assertEquals(0, pixels[3])
    }

    @Test fun pastTheEdgeOfTheSatellitesGoodViewGoesSeeThrough() {
        // One column at 10E. Row centres at about 72N (73 degrees out: kept) and 66N (67: kept)
        // in the first tile; at 80N (80 degrees out: cut) in the second.
        val near = intArrayOf(0xFF000000.toInt(), 0xFF000000.toInt())
        WeatherColours.recolourPixels(near, 1, WeatherColours.Box(9.0, 60.0, 11.0, 75.0))
        assertEquals(0xFF, near[0] ushr 24)
        assertEquals(0xFF, near[1] ushr 24)
        val far = intArrayOf(0xFF000000.toInt())
        WeatherColours.recolourPixels(far, 1, WeatherColours.Box(9.0, 79.0, 11.0, 81.0))
        assertEquals(0, far[0])
    }
}
