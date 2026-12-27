package dev.phone.agent

import org.junit.Assert.*
import org.junit.Test

class PlanetBoundsTest {
    private val portrait = PlanetBounds(1080, 2400, 152, 14, 80, 64)

    @Test
    fun staysInsideUsableArea() {
        assertEquals(PlanetPosition(14, 94), portrait.clamp(-90, -300))
        assertEquals(PlanetPosition(914, 2170), portrait.clamp(1250, 2500))
        assertEquals(PlanetPosition(414, 1050), portrait.clamp(414, 1050))
    }

    @Test
    fun releasedAtEitherEdgeWithoutChangingHeight() {
        for (height in listOf(94, 321, 710, 1542, 2170)) {
            assertEquals(PlanetPosition(14, height), portrait.at(portrait.snap(100, height)))
            assertEquals(PlanetPosition(914, height), portrait.at(portrait.snap(810, height)))
        }
    }

    @Test
    fun restoresRelativeHeightOnRotation() {
        val landscape = PlanetBounds(2400, 1080, 152, 14, 80, 64)
        val middle = portrait.snap(800, 1132)
        assertEquals(PlanetAnchor(true, .5f), middle)
        assertEquals(PlanetPosition(2234, 472), landscape.at(middle))
        assertEquals(PlanetPosition(14, 94), landscape.at(PlanetAnchor(false, -1f)))
    }

    @Test
    fun tinyDisplayDoesNotProduceNegativeOffsets() {
        val bounds = PlanetBounds(60, 40, 120, 12, 16, 16)
        assertEquals(PlanetPosition(0, 0), bounds.at(bounds.snap(12, 900)))
    }
}
