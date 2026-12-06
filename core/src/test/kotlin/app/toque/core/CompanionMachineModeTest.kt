package app.toque.core

import app.toque.core.companion.CompanionApi
import app.toque.core.companion.CompanionHost
import app.toque.core.companion.CompanionHub
import app.toque.core.companion.HttpRequest
import app.toque.core.companion.MachineWire
import app.toque.core.companion.MemoryStore
import app.toque.core.companion.StateWire
import app.toque.core.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * Toque2MQTT (#59, Etienne-T) lit l'état en lecture seule : il lui manquait le mode de la machine (vraie base
 * ou démo) et la vitesse que la base renvoie (la vitesse demandée est déjà `job.speed`). Deux champs en plus,
 * rien de changé pour l'existant.
 */
class CompanionMachineModeTest {

    private class Api(mode: String) {
        val host = object : CompanionHost by FakeHost() {
            override val machineMode: String = mode
        }
        val clock = FakeCompanionClock()
        val hub = CompanionHub(host, clock, MemoryStore(), Random(7))
        val api = CompanionApi(hub)
        val token = hub.pairing.pairWithCode(hub.pairing.open().code).token!!

        @Suppress("UNCHECKED_CAST")
        fun json(): Map<String, Any?> = Json.parse(String(api.handle(HttpRequest("GET", "/api/state", emptyMap(),
            mapOf("authorization" to "Bearer $token"), ByteArray(0), "192.168.0.20")).body, Charsets.UTF_8)) as Map<String, Any?>
    }

    @Test fun theStateSaysTheModeAndTheSpeedTheBaseReports() {
        val a = Api("HARDWARE")
        a.hub.updateMachine(Snaps.running().copy(speedLevel = 4, rpm = 2350))
        val m = StateWire.fromMap(a.json()).machine
        assertEquals("HARDWARE", m.mode)
        assertEquals(4, m.speedLevel)
        assertEquals(2350, m.rpm)

        val demo = Api("DEMO")
        demo.hub.updateMachine(Snaps.idle())
        assertEquals("DEMO", StateWire.fromMap(demo.json()).machine.mode)
    }

    @Test fun anOlderHostWritesNoModeAndAnOlderRobotReadsAsZero() {
        val a = Api("")
        a.hub.updateMachine(Snaps.idle())
        @Suppress("UNCHECKED_CAST")
        val machine = a.json()["machine"] as Map<String, Any?>
        assertFalse(machine.containsKey("mode"))
        assertTrue(machine.containsKey("speedLevel"))
        // Le JSON d'un robot plus ancien : ni l'un ni l'autre.
        val old = MachineWire.fromMap(mapOf("link" to "READY"))
        assertEquals(0, old.speedLevel)
        assertEquals(0, old.rpm)
        assertEquals("", old.mode)
        assertEquals(MachineWire(link = "READY", speedLevel = 3, rpm = 1200, mode = "TWIN"),
            MachineWire.fromMap(MachineWire(link = "READY", speedLevel = 3, rpm = 1200, mode = "TWIN").toMap()))
    }

    @Test fun aSpeedChangeMakesATelemetryRevisionButTheRpmAloneDoesNot() {
        val a = Api("HARDWARE")
        var s = Snaps.running().copy(speedLevel = 3, rpm = 1200)
        // Le temps s'écoule normalement (le téléphone l'extrapole : pas de révision pour lui).
        fun tick() {
            a.clock.advance(400)
            s = s.copy(remainingMs = s.remainingMs - 400, elapsedMs = s.elapsedMs + 400)
        }
        a.hub.updateMachine(s)
        tick()
        a.hub.updateMachine(s)
        val r0 = a.hub.currentRevision
        // Le régime bouge sans cesse : pas de révision pour lui seul.
        repeat(5) {
            tick()
            s = s.copy(rpm = s.rpm + 37)
            a.hub.updateMachine(s)
        }
        assertEquals(r0, a.hub.currentRevision)
        tick()
        a.hub.updateMachine(s.copy(speedLevel = 5))
        assertEquals(r0 + 1, a.hub.currentRevision)
    }
}
