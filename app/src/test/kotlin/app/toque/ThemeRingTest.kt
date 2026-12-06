package app.toque

import android.app.Application
import android.content.Context
import app.toque.core.ring.KnobRing
import app.toque.core.ring.Rgb
import app.toque.core.ring.RingColour
import app.toque.core.ring.RingLeds
import app.toque.core.ring.RingLook
import app.toque.ui.ThemePalettes
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Real preference resolution feeding the existing ring driver, with fake LEDs only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ThemeRingTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val raw get() = context.getSharedPreferences("toque", Context.MODE_PRIVATE)
    @Before fun clear() { raw.edit().clear().commit() }
    @After fun reset() { clear() }

    @Test fun unsetTintsFollowTheThemeButStatusColoursKeepTheirWhiteIdle() {
        val prefs = Prefs(context)
        for (theme in ThemePalettes.all) {
            prefs.selectTheme(theme.id)
            assertEquals(null, prefs.ring.on)
            assertEquals(Rgb(0, 0, 3), prefs.ring.sleep)
            prefs.knobColours = false
            assertEquals(theme.ringTint, prefs.ring.tint)
            assertEquals(theme.ringStandbyTint, prefs.ring.standbyTint)
            val expected = if (theme.id == "christmas") RingLook.rgb(RingLook.Tint.YELLOW, 4) else null
            assertEquals(expected, prefs.ring.on)
            assertEquals(RingLook.rgb(theme.ringStandbyTint, 1), prefs.ring.sleep)
            assertFalse(raw.contains("ringTint"))
            assertFalse(raw.contains("ringStandbyTint"))
            prefs.knobColours = true
        }
    }

    @Test fun explicitWhiteAndCustomOverridesSurviveThemeChangesAndReopening() {
        val prefs = Prefs(context)
        prefs.knobColours = false
        prefs.ringTint = "white"
        prefs.ringStandbyTint = "custom"
        prefs.ringStandbyCustom = Rgb(12, 34, 56)
        prefs.ringLevel = 2
        prefs.ringStandbyLevel = 1
        val before = prefs.ring
        for (theme in ThemePalettes.all) {
            prefs.selectTheme(theme.id)
            assertEquals(before, Prefs(context).ring)
        }
    }

    @Test fun separateResetKeepsMixesBrightnessStatusAndScreenAccent() {
        val prefs = Prefs(context)
        prefs.selectTheme("christmas")
        prefs.ringTint = "custom"
        prefs.ringCustom = Rgb(20, 30, 40)
        prefs.ringStandbyTint = "green"
        prefs.ringLevel = 2
        prefs.ringStandbyLevel = 0
        prefs.knobColours = false
        prefs.accentColor = 0xFF4FC3F7.toInt()
        val before = raw.all
        prefs.resetRingThemeColours()
        assertEquals(before.filterKeys { it !in setOf("ringTint", "ringStandbyTint") }, raw.all)
        assertEquals("yellow", prefs.ringTint)
        assertEquals(Rgb(0, 0, 0), prefs.ring.sleep)
        prefs.ringTint = "custom"
        assertEquals(Rgb(20, 30, 40), prefs.ring.onMix)
        val ring = prefs.ring
        prefs.resetThemeColours()
        assertEquals(ring, prefs.ring)
    }

    @Test fun oneExplicitTintDoesNotPinTheOtherAndLegacyStandbyIsPreserved() {
        val prefs = Prefs(context)
        prefs.ringTint = "pink"
        prefs.standbyKnob = "off"
        prefs.selectTheme("christmas")
        assertEquals("pink", prefs.ringTint)
        assertEquals("yellow", prefs.ringStandbyTint)
        assertEquals(Rgb(0, 0, 0), prefs.ring.sleep)
        prefs.ringStandbyLevel = 5
        prefs.ringLevel = 1
        assertEquals(1, prefs.ring.sleepLevel)
    }

    @Test fun decorativeDefaultsNeverReplaceStatusSignalsOrCauseRepeatedWrites() {
        val prefs = Prefs(context)
        prefs.selectTheme("christmas")
        prefs.knobColours = false
        val writes = mutableListOf<Rgb>()
        val driver = KnobRing(object : RingLeds {
            override fun read() = Rgb.USUAL_WHITE
            override fun write(colour: Rgb, restore: Rgb?): Boolean { writes += colour; return true }
        })
        driver.idle(prefs.ring.on)
        driver.show(null)
        assertEquals(prefs.ring.on, writes.last())
        val count = writes.size
        driver.idle(prefs.ring.on)
        driver.show(null)
        assertEquals(count, writes.size)
        for (status in listOf(RingColour.RED, RingColour.YELLOW, RingColour.GREEN, RingColour.CYAN)) {
            driver.show(status)
            assertEquals(status.rgb, writes.last())
        }
        // Turning status colours back on restores the existing white idle contract.
        prefs.knobColours = true
        driver.idle(prefs.ring.on)
        driver.show(RingColour.WHITE)
        assertEquals(Rgb.USUAL_WHITE, writes.last())
    }
}
