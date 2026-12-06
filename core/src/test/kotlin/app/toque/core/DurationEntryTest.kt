package app.toque.core

import app.toque.core.machine.DurationEntry
import app.toque.core.machine.ManualLimits
import app.toque.core.machine.ManualSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pavé numérique de la durée (cuisson manuelle) : saisie par la droite, puis bornes de l'écran. */
class DurationEntryTest {
    private fun typed(vararg d: Int) = d.fold(DurationEntry()) { e, x -> e.type(x) }

    @Test fun digitsEnterFromTheRight() {
        assertEquals("00:00", DurationEntry().display)
        assertEquals("00:04", typed(4).display)
        assertEquals("00:45", typed(4, 5).display)
        assertEquals(45, typed(4, 5).totalSeconds)
        assertEquals("01:30", typed(1, 3, 0).display)
        assertEquals(90, typed(1, 3, 0).totalSeconds)
        assertEquals("12:05", typed(1, 2, 0, 5).display)
        assertEquals(725, typed(1, 2, 0, 5).totalSeconds)
    }

    @Test fun fourDigitsAtMostAndNoLeadingZero() {
        assertEquals("99:59", typed(9, 9, 5, 9, 7).display)
        assertTrue(typed(0, 0).isEmpty)
        assertEquals("00:07", typed(0, 7).display)
    }

    @Test fun backspaceRemovesTheLastDigit() {
        assertEquals("00:13", typed(1, 3, 0).back().display)
        assertTrue(DurationEntry().back().isEmpty)
    }

    @Test fun secondsAboveFiftyNineStillCount() {
        assertEquals("00:90", typed(9, 0).display)
        assertEquals(90, typed(9, 0).totalSeconds)
        assertEquals(99 * 60 + 99, typed(9, 9, 9, 9).totalSeconds)
    }

    @Test fun theScreenLimitsApply() {
        val m = ManualSettings(speed = 2)
        assertEquals(90, m.withSeconds(90).settings.seconds)
        assertTrue(m.withSeconds(90).messages.isEmpty())
        // Pas de grille pour une valeur tapée : 37 s reste 37 s.
        assertEquals(37, m.withSeconds(37).settings.seconds)
        assertEquals(ManualLimits.MIN_SECONDS, m.withSeconds(2).settings.seconds)
        assertEquals(1, m.withSeconds(2).messages.size)
        assertEquals(99 * 60, m.withSeconds(99 * 60 + 99).settings.seconds)
        // Au-dessus de la vitesse 6 : 15 min au plus.
        val fast = ManualSettings(speed = 8)
        assertEquals(15 * 60, fast.withSeconds(20 * 60).settings.seconds)
        assertEquals(1, fast.withSeconds(20 * 60).messages.size)
    }
}
