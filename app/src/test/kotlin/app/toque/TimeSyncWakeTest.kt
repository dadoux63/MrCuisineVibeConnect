package app.toque

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #59 (Etienne-T) : sur un réseau qui bloque la géolocalisation, chaque changement de réseau relançait la
 * recherche du fuseau depuis 3 s, environ 370 essais en 20 min. Le réseau ne réveille plus le réglage
 * qu'une fois toutes les 5 min au plus.
 */
class TimeSyncWakeTest {
    @Test fun theNetworkWakesTheClockAtMostOnceEveryFiveMinutes() {
        val gate = WakeGate()
        assertTrue("le premier retour du réseau relance tout de suite", gate.allow(1_000))
        assertFalse(gate.allow(2_000))
        assertFalse(gate.allow(1_000 + 5 * 60_000 - 1))
        assertTrue(gate.allow(1_000 + 5 * 60_000))
    }

    @Test fun aFlappingNetworkGivesAHandfulOfWakesIn20Minutes() {
        val gate = WakeGate()
        // Un changement de réseau toutes les 3 s pendant 20 min.
        val wakes = (0 until 20 * 60_000 step 3_000).count { gate.allow(it.toLong()) }
        assertEquals(4, wakes)
    }
}
