package app.toque.core

import app.toque.core.companion.ApiError
import app.toque.core.companion.Phone
import app.toque.core.companion.StartRequest
import app.toque.core.companion.StateWire
import app.toque.core.machine.LinkState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Le capteur du bol au lancement depuis un téléphone : la règle du robot (« Exiger la détection du bol »),
 * et pas plus. Le couvercle et la base restent toujours exigés.
 */
class CompanionStartBowlTest {
    private class Setup(requireBowl: Boolean) {
        val f = HubFixture(requireBowl = requireBowl)
        val token = f.pair()
        val phone: Phone = f.hub.pairing.authenticate(token)!!

        init {
            f.hub.setRemoteStart(true)
            f.hub.updateMachine(Snaps.idle())
            f.host.afterStart = { f.hub.updateMachine(Snaps.idle().copy(jobActive = true, jobKind = "MANUAL",
                jobLabel = "Cuisson manuelle", jobState = "STARTING", phaseCount = 1, totalMs = 120_000,
                remainingMs = 120_000, jobSpeed = 2)) }
        }

        fun start() = f.req("POST", "/api/machine/start", token, StartRequest(120, 0, 2, false, "BLADE").toMap())
        fun error(r: app.toque.core.companion.HttpResponse) = ApiError.fromMap(f.json(r))
        fun state() = StateWire.fromMap(f.json(f.req("GET", "/api/state", token)))
    }

    @Test fun withoutRequireBowlAnUndetectedBowlDoesNotRefuseThePhoneStart() {
        val t = Setup(requireBowl = false)
        t.f.hub.updateMachine(Snaps.idle().copy(bowlDetected = false))
        assertTrue(t.state().can.start.allowed)
        val r = t.start()
        assertEquals(200, r.status)
        assertEquals(listOf("start"), t.f.host.calls)
    }

    @Test fun withRequireBowlAnUndetectedBowlRefuses() {
        val t = Setup(requireBowl = true)
        t.f.hub.updateMachine(Snaps.idle().copy(bowlDetected = false))
        assertEquals("bowl", t.state().can.start.code)
        val r = t.start()
        assertEquals(409, r.status)
        assertEquals("bowl", t.error(r).code)
        assertTrue(t.f.host.calls.isEmpty())
    }

    @Test fun withRequireBowlARemovedBowlRefuses() {
        val t = Setup(requireBowl = true)
        t.f.hub.updateMachine(Snaps.idle().copy(bowlDetected = true, bowlRemoved = true))
        assertEquals("bowl", t.error(t.start()).code)
        assertTrue(t.f.host.calls.isEmpty())
    }

    @Test fun withoutRequireBowlARemovedBowlWithDetectedSensorIsNotTheBowlRule() {
        val t = Setup(requireBowl = false)
        t.f.hub.updateMachine(Snaps.idle().copy(bowlDetected = true, bowlRemoved = true))
        assertEquals(200, t.start().status)
    }

    @Test fun anOpenLidRefusesInBothConfigurations() {
        for (rb in listOf(false, true)) {
            val t = Setup(requireBowl = rb)
            t.f.hub.updateMachine(Snaps.idle().copy(lidOpen = true, bowlDetected = false))
            assertEquals("lid", t.state().can.start.code)
            assertEquals("lid", t.error(t.start()).code)
            assertTrue(t.f.host.calls.isEmpty())
        }
    }

    @Test fun aBaseNotReadyRefusesInBothConfigurations() {
        for (rb in listOf(false, true)) {
            val t = Setup(requireBowl = rb)
            t.f.hub.updateMachine(Snaps.idle().copy(link = LinkState.ARMING, bowlDetected = false))
            assertEquals("link", t.state().can.start.code)
            assertEquals("link", t.error(t.start()).code)
            assertTrue(t.f.host.calls.isEmpty())
        }
    }
}
