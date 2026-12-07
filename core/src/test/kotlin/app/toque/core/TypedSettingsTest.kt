package app.toque.core

import app.toque.core.machine.Accessory
import app.toque.core.machine.ManualLimits
import app.toque.core.machine.ManualSettings
import app.toque.core.machine.NumberEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Température et vitesse tapées au pavé : mêmes bornes et mêmes corrections qu'à la molette, toujours dites. */
class TypedSettingsTest {
    private val m = ManualSettings(seconds = 60, speed = 2)

    @Test fun numberEntry() {
        val e = NumberEntry(3)
        assertNull(e.value)
        assertEquals(100, e.type(1).type(0).type(0).type(5).value)
        assertEquals(7, e.type(0).type(7).value)
        assertEquals(0, e.type(0).type(0).value)
        assertEquals(1, e.type(1).type(2).back().value)
    }

    @Test fun temperatureGoesToTheRobotStepBelow() {
        assertEquals(100, m.withTypedCelsius(100).settings.tempC)
        assertTrue(m.withTypedCelsius(100).messages.isEmpty())
        val e = m.withTypedCelsius(73)
        assertEquals(70, e.settings.tempC)
        assertEquals(1, e.messages.size)
        // Sous 37 °C : pas de chauffe.
        assertEquals(0, m.withTypedCelsius(20).settings.tempC)
        assertEquals(1, m.withTypedCelsius(20).messages.size)
        // Au-dessus du plus haut cran : le plus haut, avec un message.
        val hot = m.withTypedCelsius(180)
        assertEquals(ManualLimits.CONNECT_TEMPERATURES.last(), hot.settings.tempC)
        assertEquals(1, hot.messages.size)
    }

    @Test fun heatingLowersTheSpeed() {
        val fast = ManualSettings(speed = 8, seconds = 60)
        val e = fast.withTypedCelsius(100)
        assertEquals(ManualLimits().maxSpeedHeated, e.settings.speed)
        assertTrue(e.messages.isNotEmpty())
    }

    @Test fun noHeatNeedsSpeedOne() {
        val stillHot = ManualSettings(speed = 0, tempLevel = 13, seconds = 60)
        val e = stillHot.withTypedCelsius(0)
        assertEquals(0, e.settings.tempC)
        assertEquals(1, e.settings.speed)
        assertEquals(1, e.messages.size)
    }

    @Test fun speedIsClampedWithItsReason() {
        assertEquals(5, m.withTypedSpeed(5).settings.speed)
        assertTrue(m.withTypedSpeed(5).messages.isEmpty())
        assertEquals(10, m.withTypedSpeed(15).settings.speed)
        assertEquals(1, m.withTypedSpeed(0).settings.speed)
        assertEquals(1, m.withTypedSpeed(0).messages.size)
        val heated = m.withTypedCelsius(100).settings
        assertEquals(heated.limits.maxSpeedHeated, heated.withTypedSpeed(9).settings.speed)
        assertEquals(1, heated.withTypedSpeed(9).messages.size)
        // En chauffe, lame à l'arrêt permise sur le Connect.
        assertEquals(0, heated.withTypedSpeed(0).settings.speed)
        val whisk = ManualSettings(speed = 2, accessory = Accessory.WHISK)
        assertEquals(ManualLimits().whiskMaxSpeed, whisk.withTypedSpeed(9).settings.speed)
        assertEquals(1..10, m.speedRange)
    }

    @Test fun aFastSpeedShortensTheTime() {
        val long = ManualSettings(seconds = 30 * 60, speed = 2)
        val e = long.withTypedSpeed(8)
        assertEquals(8, e.settings.speed)
        assertEquals(15 * 60, e.settings.seconds)
        assertEquals(1, e.messages.size)
    }
}
