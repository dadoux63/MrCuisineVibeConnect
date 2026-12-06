package app.toque.core

import app.toque.core.machine.Accessory
import app.toque.core.machine.Clock
import app.toque.core.machine.ControllerConfig
import app.toque.core.machine.EventType
import app.toque.core.machine.FaultCode
import app.toque.core.machine.JobKind
import app.toque.core.machine.JobSpec
import app.toque.core.machine.JobState
import app.toque.core.machine.Limits
import app.toque.core.machine.LinkState
import app.toque.core.machine.MachineController
import app.toque.core.machine.MachineEvent
import app.toque.core.machine.Phase
import app.toque.core.machine.Programs
import app.toque.core.machine.SafetyPolicy
import app.toque.core.machine.Setting
import app.toque.core.machine.SimBoard
import app.toque.core.protocol.Direction
import app.toque.core.protocol.Mcc
import app.toque.core.protocol.Operation
import app.toque.core.protocol.SmartCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeClock(var now: Long = 1_000_000L) : Clock {
    override fun nowMs() = now
}

/** Banc d'essai : contrôleur + base simulée, cadencés à 100 ms, sans fil d'exécution. */
class Bench(config: ControllerConfig = ControllerConfig()) {
    val clock = FakeClock()
    val board = SimBoard(clock)
    val c = MachineController(clock, config)
    val events = ArrayList<MachineEvent>()
    /** Trames émises : (temps, opération, vitesse, temp, sens) */
    val tx = ArrayList<IntArray>()

    init {
        c.listener = { events += it }
        c.onTransportUp("banc")
    }

    fun step(ms: Long = 100) {
        var left = ms
        while (left > 0) {
            clock.now += 100
            left -= 100
            val frame = c.tick()
            tx += intArrayOf(
                (clock.now - 1_000_000L).toInt(), frame[3].toInt() and 0xFF, frame[5].toInt(),
                frame[6].toInt(), frame[11].toInt(),
            )
            for (r in board.feed(frame)) c.onBytes(r)
        }
    }

    fun ready(): Bench {
        step(600)
        assertEquals(LinkState.READY, c.link)
        return this
    }

    val snap get() = c.snapshot()
    fun lastOp() = tx.last()[1]
}

class ControllerTest {

    @Test fun armsThenAcceptsAManualJobAndFinishes() {
        val b = Bench()
        b.step(100)
        assertEquals(LinkState.ARMING, b.c.link)
        b.ready()
        val v = b.c.startJob(Programs.manual(5, 0, Direction.CLOCKWISE, 10_000))
        assertTrue(v.message, v.ok)
        b.step(300)
        assertEquals(JobState.RUNNING.name, b.snap.jobState)
        b.step(2_000)
        assertEquals(Operation.STANDARD.wire, b.lastOp())
        assertEquals(5, b.tx.last()[2])
        b.step(9_000)
        assertTrue(b.snap.jobState == JobState.STOPPING.name || b.snap.jobState == JobState.FINISHED.name)
        b.step(5_000)
        assertEquals(JobState.FINISHED.name, b.snap.jobState)
        assertEquals(Operation.STOP.wire, b.lastOp())
        assertTrue(b.events.any { it.type == EventType.JOB_FINISHED })
        // le temps de travail ne dépasse pas la consigne
        val running = b.tx.count { it[1] == Operation.STANDARD.wire }
        assertTrue("trames actives : $running", running in 95..102)
    }

    @Test fun coldGoesStraightToTheRequestedSpeed() {
        val b = Bench().ready()
        b.c.startJob(Programs.manual(10, 0, Direction.CLOCKWISE, 20_000))
        b.step(4_000)
        val speeds = b.tx.filter { it[1] == Operation.STANDARD.wire }.map { it[2] }
        assertTrue(speeds.isNotEmpty())
        assertTrue("vitesses : $speeds", speeds.all { it == 10 })
    }

    @Test fun refusesToStartWithLidOpen() {
        val b = Bench().ready()
        b.board.lidOpen = true
        b.step(200)
        val v = b.c.startJob(Programs.manual(3, 0, Direction.CLOCKWISE, 5_000))
        assertFalse(v.ok)
        assertTrue(v.has("lid"))
    }

    @Test fun requiredBowlRefusesToStartWithoutIt() {
        val b = Bench(ControllerConfig(requireBowl = true)).ready()
        assertTrue(b.snap.bowlDetected)
        b.board.bowlPresent = false
        b.step(200)
        assertFalse(b.snap.bowlDetected)
        val v = b.c.startJob(Programs.manual(3, 0, Direction.CLOCKWISE, 5_000))
        assertFalse(v.ok)
        assertTrue(v.has("bowl"))
    }

    /** Base qui signale le bol à l'envers : bit NTC à 1 quand le bol est retiré. */
    @Test fun invertedBowlSensorIsReadTheOtherWayRound() {
        val b = Bench(ControllerConfig(requireBowl = true, invertBowl = true)).ready()
        // Bit à 1 : sur cette base, le bol est retiré.
        assertFalse(b.snap.bowlDetected)
        val refused = b.c.startJob(Programs.manual(3, 0, Direction.CLOCKWISE, 5_000))
        assertFalse(refused.ok)
        assertTrue(refused.has("bowl"))
        // Bit à 0 : le bol est en place.
        b.board.bowlPresent = false
        b.step(200)
        assertTrue(b.snap.bowlDetected)
        val v = b.c.startJob(Programs.manual(3, 0, Direction.CLOCKWISE, 5_000))
        assertTrue(v.message, v.ok)
    }

    @Test fun removedBowlIsToldApartFromAnOpenLid() {
        // Le sens du capteur est constaté couvercle fermé (le bol y est forcément) : cela marche
        // aussi sur les robots où le bit se lit à l'envers. board.bowlPresent est ici la valeur brute du bit.
        for (seated in listOf(true, false)) {
            val b = Bench()
            b.board.bowlPresent = seated
            b.ready()
            b.step(1_000)
            assertFalse(b.snap.bowlRemoved)
            assertTrue(b.snap.bowlSenseKnown)
            assertEquals(!seated, b.snap.bowlSenseInverted)
            // Le bit « bol » bascule quelques trames avant celui du couvercle : ces trames-là ne changent
            // pas le sens retenu.
            b.board.bowlPresent = !seated
            b.step(300)
            b.board.lidOpen = true
            b.step(300)
            assertTrue(b.snap.bowlRemoved)
            assertEquals(!seated, b.snap.bowlSenseInverted)
            b.board.bowlPresent = seated
            b.step(300)
            assertTrue(b.snap.lidOpen)
            assertFalse(b.snap.bowlRemoved)
            assertEquals("Fermez et verrouillez le couvercle", b.c.startJob(Programs.manual(2, 0, Direction.CLOCKWISE, 10_000)).message)
            b.board.bowlPresent = !seated
            b.step(300)
            assertTrue(b.snap.bowlRemoved)
            assertEquals("Remettez le bol et fermez le couvercle", b.c.startJob(Programs.manual(2, 0, Direction.CLOCKWISE, 10_000)).message)
            b.board.bowlPresent = seated
            b.board.lidOpen = false
            b.step(300)
            assertFalse(b.snap.bowlRemoved)
            assertTrue(b.c.startJob(Programs.manual(2, 0, Direction.CLOCKWISE, 10_000)).ok)
        }
        // Couvercle jamais vu fermé : le sens est inconnu, on ne dit que « couvercle ouvert ».
        val b = Bench()
        b.board.lidOpen = true
        b.step(600)
        assertFalse(b.snap.bowlSenseKnown)
        assertFalse(b.snap.bowlRemoved)
        // Fermé depuis moins d'une seconde : pas encore retenu.
        b.board.lidOpen = false
        b.step(600)
        assertFalse(b.snap.bowlSenseKnown)
        b.step(600)
        assertTrue(b.snap.bowlSenseKnown)
        // Sens retenu d'une fois précédente (ici à l'envers) : le bol retiré est reconnu dès le démarrage.
        val known = Bench(ControllerConfig(bowlBitSeated = false))
        known.board.lidOpen = true
        known.step(600)
        assertTrue(known.snap.bowlSenseKnown)
        assertTrue(known.snap.bowlRemoved)
    }

    @Test fun lidOpeningPausesAndNothingRestartsAlone() {
        val b = Bench().ready()
        b.c.startJob(Programs.manual(3, 13, Direction.CLOCKWISE, 60_000))
        b.step(5_000)
        val before = b.snap.elapsedMs
        b.board.lidOpen = true
        b.step(300)
        assertEquals(JobState.PAUSED.name, b.snap.jobState)
        assertEquals("LID", b.snap.pauseReason)
        assertEquals(Operation.STOP.wire, b.lastOp())
        b.board.lidOpen = false
        b.step(3_000)
        assertEquals("ne doit pas repartir seul", JobState.PAUSED.name, b.snap.jobState)
        assertTrue(b.snap.elapsedMs - before < 600)
        assertTrue(b.c.resume().ok)
        b.step(3_000)
        assertEquals(JobState.RUNNING.name, b.snap.jobState)
        assertEquals(Operation.STANDARD.wire, b.lastOp())
    }

    @Test fun boardErrorAbortsAndLatches() {
        val b = Bench().ready()
        b.c.startJob(Programs.manual(4, 0, Direction.CLOCKWISE, 60_000))
        b.step(2_000)
        b.board.errorCode = 7
        b.step(300)
        assertEquals(FaultCode.BOARD_ERROR.name, b.snap.faultCode)
        assertEquals(JobState.ABORTED.name, b.snap.jobState)
        assertEquals(Operation.STOP.wire, b.lastOp())
        assertFalse(b.c.acknowledgeFault().ok)
        b.board.errorCode = 0
        b.step(300)
        assertTrue(b.c.acknowledgeFault().ok)
        assertEquals("", b.snap.faultCode)
        b.c.clearFinished()
        assertTrue(b.c.startJob(Programs.manual(4, 0, Direction.CLOCKWISE, 5_000)).ok)
    }

    @Test fun silentBoardStopsEverything() {
        val b = Bench().ready()
        b.c.startJob(Programs.manual(4, 0, Direction.CLOCKWISE, 60_000))
        b.step(2_000)
        b.board.silent = true
        b.step(2_000)
        assertEquals(LinkState.LOST, b.c.link)
        assertEquals(FaultCode.COMM_LOST.name, b.snap.faultCode)
        assertEquals(Operation.STOP.wire, b.lastOp())
        b.board.silent = false
        b.step(1_000)
        assertEquals(LinkState.READY, b.c.link)
        assertTrue(b.c.acknowledgeFault().ok)
    }

    @Test fun stopThenStartAlwaysEmitsStopAndWaitsForStoppedMotor() {
        val b = Bench().ready()
        b.c.startJob(Programs.manual(8, 0, Direction.CLOCKWISE, 60_000))
        b.step(3_000)
        b.c.stop()
        b.c.clearFinished()
        val mark = b.tx.size
        assertTrue(b.c.startJob(Programs.manual(8, 0, Direction.CLOCKWISE, 10_000)).ok)
        b.step(5_000)
        val after = b.tx.subList(mark, b.tx.size)
        val firstStart = after.indexOfFirst { it[1] == Operation.STANDARD.wire }
        assertTrue(firstStart > 0)
        assertTrue(after.take(firstStart).all { it[1] == Operation.STOP.wire })
        // la base simulée met plusieurs centaines de ms à s'arrêter depuis la vitesse 8
        assertTrue("redémarrage trop tôt : $firstStart trames", firstStart >= 5)
    }

    @Test fun boardWithoutRpmWaitsBeforeRestarting() {
        // SKMC 1100 A1 / carte spm188a : régime toujours à 0, et (pire cas) bit moteur effacé dès le STOP.
        val b = Bench()
        b.board.reportsRpm = false
        b.board.motorBitDropsOnStop = true
        b.ready()
        b.c.startJob(Programs.manual(8, 0, Direction.CLOCKWISE, 60_000))
        b.step(3_000)
        b.c.stop()
        b.c.clearFinished()
        val mark = b.tx.size
        assertTrue(b.c.startJob(Programs.manual(8, 0, Direction.CLOCKWISE, 10_000)).ok)
        b.step(5_000)
        val after = b.tx.subList(mark, b.tx.size)
        val firstStart = after.indexOfFirst { it[1] == Operation.STANDARD.wire }
        assertTrue(firstStart > 0)
        assertTrue(after.take(firstStart).all { it[1] == Operation.STOP.wire })
        val waitedMs = (firstStart + 1) * 100L
        assertTrue("redémarrage après $waitedMs ms", waitedMs >= 2_000)
    }

    @Test fun turboRightAfterStoppingWaitsOnABoardWithoutRpm() {
        val b = Bench()
        b.board.reportsRpm = false
        b.board.motorBitDropsOnStop = true
        b.ready()
        b.c.startJob(Programs.manual(3, 0, Direction.CLOCKWISE, 60_000))
        b.step(2_000)
        b.c.stop()
        b.step(300)
        b.c.clearFinished()
        val early = b.c.turboPress()
        assertFalse(early.ok)
        assertTrue(early.has("moving"))
        b.step(2_000)
        assertTrue(b.c.turboPress().ok)
    }

    @Test fun kneadChangesDirectionOnlyAfterConfirmedStop() {
        val b = Bench().ready()
        assertTrue(b.c.startJob(Programs.knead(45_000)).ok)
        b.step(50_000)
        val knead = b.tx.filter { it[1] == Operation.KNEAD.wire }
        assertTrue(knead.any { it[4] == Direction.COUNTER_CLOCKWISE.wire })
        assertTrue(knead.any { it[4] == Direction.CLOCKWISE.wire })
        assertTrue(knead.all { it[2] <= 4 })
        for (i in 1 until b.tx.size) {
            val a = b.tx[i - 1]
            val c = b.tx[i]
            if (a[1] == Operation.KNEAD.wire && c[1] == Operation.KNEAD.wire) assertEquals("sens changé sans arrêt", a[4], c[4])
        }
        assertEquals(JobState.FINISHED.name, b.snap.jobState)
    }

    @Test fun toastAlternatesWithoutStopping() {
        val b = Bench().ready()
        assertTrue(b.c.startJob(Programs.toast(70_000)).ok)
        b.step(40_000)
        val toast = b.tx.filter { it[1] == Operation.TOAST.wire }
        assertTrue(toast.any { it[2] == 1 })
        assertTrue(toast.any { it[2] == 0 })
        assertTrue(toast.all { it[3] == 19 && it[4] == Direction.COUNTER_CLOCKWISE.wire })
    }

    @Test fun steppedReadingJustBelowSixtyAlreadyAsksForConfirmation() {
        // #100 : une base qui mesure en paliers affiche 55 °C jusqu'à 59 °C ; mixer vite demande confirmation.
        val b = Bench().ready()
        b.c.startJob(Programs.manual(1, 5, Direction.CLOCKWISE, 300_000))
        while (b.snap.actualTempC < 56) b.step(1_000)
        b.c.stop()
        b.step(3_000)
        b.c.clearFinished()
        assertTrue(b.snap.actualTempC in Limits.HOT_BLEND_C until Limits.HOT_C)
        val v = b.c.startJob(Programs.manual(7, 0, Direction.CLOCKWISE, 30_000))
        assertFalse(v.ok)
        assertTrue(v.has(SafetyPolicy.HOT_BLEND))
        assertTrue(b.c.startJob(Programs.manual(7, 0, Direction.CLOCKWISE, 30_000, hotBlendConfirmed = true)).ok)
        // Le palier d'en dessous (50 °C) : pas de question ; vitesse 3 : jamais.
        val fast = Programs.manual(7, 0, Direction.CLOCKWISE, 30_000)
        assertTrue(SafetyPolicy.checkJob(fast, 55).any { it.code == SafetyPolicy.HOT_BLEND })
        assertFalse(SafetyPolicy.checkJob(fast, 54).any { it.code == SafetyPolicy.HOT_BLEND })
        assertFalse(SafetyPolicy.checkJob(Programs.manual(3, 0, Direction.CLOCKWISE, 30_000), 59).any { it.code == SafetyPolicy.HOT_BLEND })
    }

    @Test fun hotContentNeedsConfirmationAndRampsSlowly() {
        val b = Bench().ready()
        b.c.startJob(Programs.manual(1, 13, Direction.CLOCKWISE, 300_000))
        b.step(200_000)
        assertTrue(b.snap.actualTempC >= 60)
        b.c.stop()
        b.step(3_000)
        b.c.clearFinished()
        val v = b.c.startJob(Programs.manual(7, 0, Direction.CLOCKWISE, 30_000))
        assertFalse(v.ok)
        assertTrue(v.has(SafetyPolicy.HOT_BLEND))
        assertTrue(b.c.startJob(Programs.manual(7, 0, Direction.CLOCKWISE, 30_000, hotBlendConfirmed = true)).ok)
        val mark = b.tx.size
        b.step(10_000)
        val speeds = b.tx.subList(mark, b.tx.size).filter { it[1] == Operation.STANDARD.wire }.map { it[2] }
        val firstTop = speeds.indexOf(7)
        assertEquals(1, speeds.first())
        for (i in 1 until speeds.size) assertTrue(speeds[i] - speeds[i - 1] <= 1)
        assertTrue("montée à chaud : $firstTop", firstTop in 12..20)
    }

    /** Étapes de recette enchaînées en un seul programme : pas d'arrêt entre deux réglages de même sens. */
    @Test fun chainedSettingsFollowEachOtherWithoutStopping() {
        val b = Bench().ready()
        val phases = listOf(
            Phase(Setting(Operation.STANDARD, 5, 0, Direction.CLOCKWISE), 3_000),
            Phase(Setting(Operation.STANDARD, 8, 0, Direction.CLOCKWISE), 3_000),
            Phase(Setting(Operation.STANDARD, 2, 0, Direction.CLOCKWISE), 2_000),
        )
        assertTrue(b.c.startJob(JobSpec(JobKind.MANUAL, "série", phases, 8_000, cyclic = false)).ok)
        b.step(9_500)
        val ops = b.tx.map { it[1] }
        val first = ops.indexOf(Operation.STANDARD.wire)
        val last = ops.lastIndexOf(Operation.STANDARD.wire)
        assertTrue(first >= 0)
        assertTrue("arrêt entre deux réglages", ops.subList(first, last + 1).all { it == Operation.STANDARD.wire })
        val speeds = b.tx.subList(first, last + 1).map { it[2] }
        assertEquals(listOf(5, 8, 2), speeds.distinct())
        assertEquals(JobState.FINISHED.name, b.snap.jobState)
    }

    /** Un réglage rapide qui suit une chauffe dans la même série redemande la confirmation « contenu chaud ». */
    @Test fun chainPausesBeforeBlendingHotContents() {
        val b = Bench().ready()
        val phases = listOf(
            Phase(Setting(Operation.STANDARD, 1, 13, Direction.CLOCKWISE), 250_000),
            Phase(Setting(Operation.STANDARD, 7, 0, Direction.CLOCKWISE), 10_000),
        )
        assertTrue(b.c.startJob(JobSpec(JobKind.MANUAL, "série", phases, 260_000, cyclic = false)).ok)
        b.step(252_000)
        assertEquals(JobState.PAUSED.name, b.snap.jobState)
        assertTrue(b.events.any { it.type == EventType.JOB_PAUSED })
        assertTrue(b.tx.takeLast(5).all { it[2] == 0 })
        assertFalse(b.c.resume().ok)
        assertTrue(b.c.resume(hotBlendConfirmed = true).ok)
        b.step(3_000)
        assertEquals(JobState.RUNNING.name, b.snap.jobState)
        assertEquals(7, b.tx.last()[2])
    }

    @Test fun hotRampCanBeTurnedOff() {
        val b = Bench(ControllerConfig(hotRamp = false)).ready()
        b.c.startJob(Programs.manual(1, 13, Direction.CLOCKWISE, 300_000))
        b.step(200_000)
        b.c.stop(); b.step(3_000); b.c.clearFinished()
        assertTrue(b.c.startJob(Programs.manual(7, 0, Direction.CLOCKWISE, 30_000, hotBlendConfirmed = true)).ok)
        val mark = b.tx.size
        b.step(3_000)
        val speeds = b.tx.subList(mark, b.tx.size).filter { it[1] == Operation.STANDARD.wire }.map { it[2] }
        assertTrue("vitesses : $speeds", speeds.isNotEmpty() && speeds.all { it == 7 })
    }

    @Test fun turboRules() {
        val b = Bench().ready()
        assertEquals(0L, b.c.snapshot().turboRemainingMs)
        assertTrue(b.c.turboPress().ok)
        // Ce qu'il reste de l'appui se lit dans l'état : de 3 s à 0, pour le décompte affiché.
        assertEquals(Limits.MAX_MS_TURBO_PRESS, b.c.snapshot().turboRemainingMs)
        b.step(1_000)
        assertTrue(b.c.snapshot().turboActive)
        assertEquals(2_000L, b.c.snapshot().turboRemainingMs)
        b.step(4_000)
        assertFalse(b.c.snapshot().turboActive)
        assertEquals(0L, b.c.snapshot().turboRemainingMs)
        val turbo = b.tx.count { it[1] == Operation.TURBO.wire }
        assertTrue("turbo limité à 3 s : $turbo", turbo in 28..31)
        assertTrue(b.events.any { it.type == EventType.TURBO_END })
        assertFalse(b.c.turboPress(Accessory.WHISK).ok)
        b.c.startJob(Programs.manual(1, 13, Direction.CLOCKWISE, 300_000))
        b.step(200_000)
        b.c.stop(); b.step(3_000); b.c.clearFinished()
        val v = b.c.turboPress()
        assertFalse(v.ok)
        assertTrue(v.has("turbo_hot"))
    }

    @Test fun policyLimits() {
        fun refused(speed: Int, temp: Int, dir: Direction) =
            !SafetyPolicy.checkJob(Programs.manual(speed, temp, dir, 60_000), null).isEmpty()
        assertTrue(refused(4, 13, Direction.CLOCKWISE))
        assertFalse(refused(3, 13, Direction.CLOCKWISE))
        assertTrue(refused(4, 0, Direction.COUNTER_CLOCKWISE))
        assertFalse(refused(10, 0, Direction.CLOCKWISE))
        assertTrue(refused(0, 0, Direction.CLOCKWISE))
        assertTrue(SafetyPolicy.checkJob(Programs.manual(7, 0, Direction.CLOCKWISE, 16 * 60_000), null).isNotEmpty())
        assertTrue(SafetyPolicy.checkJob(Programs.manual(5, 0, Direction.CLOCKWISE, 60_000, Accessory.WHISK), null).isNotEmpty())
        assertTrue(SafetyPolicy.checkJob(Programs.knead(121_000), null).isNotEmpty())
        assertTrue(SafetyPolicy.checkJob(Programs.toast(841_000), null).isNotEmpty())
        assertTrue(SafetyPolicy.checkJob(Programs.steam(), null).isEmpty())
    }

    @Test fun adjustDirectionGoesThroughStop() {
        val b = Bench().ready()
        b.c.startJob(Programs.manual(3, 0, Direction.CLOCKWISE, 60_000))
        b.step(3_000)
        assertTrue(b.c.adjust(direction = Direction.COUNTER_CLOCKWISE).ok)
        b.step(5_000)
        for (i in 1 until b.tx.size) {
            val a = b.tx[i - 1]
            val c = b.tx[i]
            if (a[1] == Operation.STANDARD.wire && c[1] == Operation.STANDARD.wire) assertEquals(a[4], c[4])
        }
        assertEquals(Direction.COUNTER_CLOCKWISE.wire, b.tx.last()[4])
        assertFalse(b.c.adjust(speed = 6).ok)
    }

    @Test fun longPauseCancels() {
        val b = Bench().ready()
        b.c.startJob(Programs.manual(2, 0, Direction.CLOCKWISE, 60_000))
        b.step(2_000)
        b.c.pause()
        b.step(10 * 60_000 + 1_000)
        assertEquals(JobState.ABORTED.name, b.snap.jobState)
    }

    @Test fun steamDoesNotSpinTheBlade() {
        val b = Bench().ready()
        assertTrue(b.c.startJob(Programs.steam(60_000)).ok)
        b.step(10_000)
        val steam = b.tx.filter { it[1] == Operation.STEAM.wire }
        assertTrue(steam.isNotEmpty())
        assertTrue(steam.all { it[2] == 0 && it[3] == 17 })
        assertEquals(0, b.snap.rpm)
    }

    @Test fun yogurtHeatsGentlyWithoutStirringForHours() {
        // Yaourt : chauffe sans mélange (opération vapeur, vitesse 0) à 37 °C, 6 à 12 h.
        val h = 3600_000L
        val y = Programs.yogurt(8 * h)
        assertTrue(y.ferment)
        assertTrue(SafetyPolicy.checkJob(y, null).toString(), SafetyPolicy.checkJob(y, null).isEmpty())
        val s = y.phases.single().setting
        assertEquals(Operation.STEAM, s.operation)
        assertEquals(0, s.speed)
        assertEquals(37, s.temperatureC)
        assertTrue(SafetyPolicy.checkJob(Programs.yogurt(12 * h), null).isEmpty())
        assertTrue(SafetyPolicy.checkJob(Programs.yogurt(12 * h + 15 * 60_000), null).any { it.code == "too_long" })
        // Sans le drapeau, une chauffe sans mélange reste limitée à 99 min.
        assertTrue(SafetyPolicy.checkJob(Programs.manual(0, 1, Direction.CLOCKWISE, 8 * h), null).any { it.code == "too_long" })
        // Le drapeau ne rallonge que la chauffe douce lame à l'arrêt : 45 °C au plus, jamais de mélange.
        fun ferment(speed: Int, level: Int) = Programs.manual(speed, level, Direction.CLOCKWISE, 8 * h).copy(ferment = true)
        assertTrue(SafetyPolicy.checkJob(ferment(0, Mcc.levelForCelsius(45)), null).isEmpty())
        assertTrue(SafetyPolicy.checkJob(ferment(0, Mcc.levelForCelsius(50)), null).any { it.code == "ferment" })
        assertTrue(SafetyPolicy.checkJob(ferment(1, 1), null).any { it.code == "ferment" })
        assertTrue(SafetyPolicy.checkJob(ferment(1, 0), null).any { it.code == "ferment" })
        assertTrue(SafetyPolicy.checkJob(Programs.knead(45_000).copy(ferment = true), null).any { it.code == "ferment" })

        // Sur la base simulée : la lame ne tourne jamais, et les réglages en cours restent gardés.
        val b = Bench().ready()
        assertTrue(b.c.startJob(Programs.yogurt(6 * h)).ok)
        b.step(10_000)
        assertEquals(JobState.RUNNING.name, b.snap.jobState)
        // L'interface le sait (écran manuel : limite de 12 h pendant un yaourt, pas 99 min).
        assertTrue(b.snap.jobFerment)
        assertEquals(b.snap, app.toque.core.machine.Snapshot.fromMap(b.snap.toMap()))
        assertFalse(b.c.adjust(speed = 1).ok)
        assertFalse(b.c.adjust(temperatureLevel = Mcc.levelForCelsius(50)).ok)
        assertFalse(b.c.adjust(totalMs = 12 * h + 15 * 60_000).ok)
        assertTrue(b.c.adjust(totalMs = 6 * h + 15 * 60_000).ok)
        b.step(6 * h)
        assertEquals(JobState.RUNNING.name, b.snap.jobState)
        assertFalse(b.snap.motorOn)
        b.step(20 * 60_000)
        assertEquals(JobState.FINISHED.name, b.snap.jobState)
        assertEquals(Operation.STOP.wire, b.lastOp())
        val active = b.tx.filter { it[1] != Operation.STOP.wire }
        assertTrue(active.isNotEmpty())
        assertTrue(active.all { it[1] == Operation.STEAM.wire && it[2] == 0 && it[3] == Mcc.levelForCelsius(37) })
    }

    @Test fun manualHeatsWithoutStirring() {
        // Vitesse 0 : acceptée en chauffe seulement.
        assertTrue(SafetyPolicy.checkJob(Programs.manual(0, 13, Direction.CLOCKWISE, 60_000), null).isEmpty())
        assertTrue(SafetyPolicy.checkJob(Programs.manual(0, 0, Direction.CLOCKWISE, 60_000), null).any { it.code == "speed_min" })
        val step = app.toque.core.recipes.StepMachine(seconds = 600, speed = 0, tempC = 90)
        assertTrue(step.violations().toString(), step.valid)
        assertEquals("10 min · 90 °C · sans mélange", step.summary)
        assertFalse(app.toque.core.recipes.StepMachine(seconds = 600, speed = 0).valid)

        // Sans mélange, la base ne chauffe pas en STANDARD : la trame part en opération vapeur.
        // 120 °C au plus (le niveau du programme Vapeur), et toujours le sens normal.
        assertEquals(120, Mcc.celsiusForLevel(Limits.MAX_TEMP_LEVEL_NO_STIR))
        assertEquals(Programs.steam().phases[0].setting.temperatureLevel, Limits.MAX_TEMP_LEVEL_NO_STIR)
        assertTrue(SafetyPolicy.checkJob(Programs.manual(0, 17, Direction.CLOCKWISE, 60_000), null).isEmpty())
        assertTrue(SafetyPolicy.checkJob(Programs.manual(0, 18, Direction.CLOCKWISE, 60_000), null).any { it.code == "no_stir_temp" })
        assertFalse(SafetyPolicy.checkJob(Programs.manual(1, 18, Direction.CLOCKWISE, 60_000), null).any { it.code == "no_stir_temp" })
        assertEquals(Direction.CLOCKWISE, Programs.manual(0, 5, Direction.COUNTER_CLOCKWISE, 60_000).phases[0].setting.direction)
        assertEquals(Direction.COUNTER_CLOCKWISE, Programs.manual(2, 5, Direction.COUNTER_CLOCKWISE, 60_000).phases[0].setting.direction)
        assertTrue(SafetyPolicy.checkSetting(Setting(Operation.STEAM, 0, 5, Direction.COUNTER_CLOCKWISE), JobKind.MANUAL, Accessory.BLADE, null, false)
            .any { it.code == "no_stir_dir" })
        assertEquals(Operation.STEAM, Programs.manualOperation(0, 5))
        assertEquals(Operation.STANDARD, Programs.manualOperation(1, 5))
        assertEquals(Operation.STANDARD, Programs.manualOperation(0, 0))
        val b = Bench().ready()
        assertTrue(b.c.startJob(Programs.manual(0, 5, Direction.CLOCKWISE, 60_000)).ok)
        b.step(10_000)
        assertTrue(b.tx.none { it[1] == Operation.STANDARD.wire })
        val heat = b.tx.filter { it[1] == Operation.STEAM.wire }
        assertTrue(heat.isNotEmpty())
        assertTrue(heat.all { it[2] == 0 && it[3] == 5 })
        assertEquals(0, b.snap.rpm)
        assertTrue(b.snap.heaterOn)
        assertFalse(b.snap.motorOn)
        // En cours de route : lancer le mélange puis l'arrêter, chaque fois par un arrêt confirmé ;
        // couper la chauffe à vitesse 0 est refusé.
        var mark = b.tx.size
        assertTrue(b.c.adjust(speed = 2).ok)
        b.step(3_000)
        assertTrue(b.snap.rpm > 0)
        assertEquals(Operation.STOP.wire, b.tx[mark][1])
        assertEquals(Operation.STANDARD.wire, b.lastOp())
        assertEquals(5, b.tx.last()[3])
        mark = b.tx.size
        assertTrue(b.c.adjust(speed = 0).ok)
        b.step(3_000)
        assertEquals(0, b.snap.rpm)
        assertEquals(Operation.STOP.wire, b.tx[mark][1])
        assertEquals(Operation.STEAM.wire, b.lastOp())
        assertTrue(b.snap.heaterOn)
        assertEquals(JobState.RUNNING.name, b.snap.jobState)
        assertFalse(b.c.adjust(temperatureLevel = 0).ok)
        assertFalse(b.c.adjust(temperatureLevel = 18).ok)
        assertEquals(5, b.snap.jobTempLevel)
        // Mélange en sens inverse, puis arrêt du mélange : la trame repasse en sens normal.
        assertTrue(b.c.adjust(speed = 2, direction = Direction.COUNTER_CLOCKWISE).ok)
        b.step(3_000)
        assertEquals(Direction.COUNTER_CLOCKWISE.wire, b.tx.last()[4])
        assertTrue(b.c.adjust(speed = 0).ok)
        b.step(3_000)
        assertEquals(Operation.STEAM.wire, b.lastOp())
        assertEquals(Direction.CLOCKWISE.wire, b.tx.last()[4])
        assertFalse(b.snap.jobReverse)
    }

    @Test fun tareIsAOneFramePulse() {
        val b = Bench().ready()
        b.board.contentWeightG = 600
        b.step(3_000)
        assertTrue(b.snap.weightG in 590..610)
        b.c.tare()
        val frame = b.c.tick()
        assertEquals(0xA9, frame[4].toInt() and 0xFF)
        assertEquals(0, b.c.tick()[4].toInt())
        assertEquals(Mcc.TX_SIZE, frame.size)
    }

    @Test fun scaleStabilityIsComputedFromJitter() {
        val b = Bench().ready()
        b.board.contentWeightG = 0
        b.step(1_000)
        assertTrue(b.snap.scaleStable)

        b.board.contentWeightG = 500
        b.step(100)
        assertFalse(b.snap.scaleStable)

        b.step(2_000)
        assertTrue(b.snap.scaleStable)
        // La balance simulée tend vers 500 g sans forcément l'atteindre (troncature) : à 2 g près.
        assertTrue("poids ${b.snap.weightG}", kotlin.math.abs(b.snap.weightG - 500) <= 2)
    }

    @Test fun standbyRefusedWhileJobRunsAndLinkLossStillTriggers() {
        val b = Bench().ready()
        assertTrue(b.c.startJob(Programs.manual(2, 0, Direction.CLOCKWISE, 30_000)).ok)
        b.step(1_000)
        b.c.setStandby(true)
        val frame = b.c.tick()
        assertTrue((frame[3].toInt() and 0xFF) != Operation.SLEEP.wire)
        b.clock.now += ControllerConfig().staleMs + 100
        b.c.tick()
        assertEquals(LinkState.LOST, b.c.snapshot().link)
        assertEquals(FaultCode.COMM_LOST.name, b.c.snapshot().faultCode)
    }

    @Test fun standbySilencesLinkLossWhenIdleAndRestoresOnWake() {
        val b = Bench().ready()
        b.c.setStandby(true)
        val sleepFrame = b.c.tick()
        assertEquals(Operation.SLEEP.wire, sleepFrame[3].toInt() and 0xFF)
        b.clock.now += ControllerConfig().staleMs + 5_000
        b.c.tick()
        assertEquals(LinkState.READY, b.c.snapshot().link)
        assertFalse(b.c.snapshot().hasFault)
        // L'instantané le dit (le Compagnon le répète aux téléphones), et le garde d'un processus à l'autre.
        val asleep = b.c.snapshot()
        assertTrue(asleep.standby)
        assertEquals(asleep, app.toque.core.machine.Snapshot.fromMap(asleep.toMap()))
        b.c.setStandby(false)
        val wakeFrame = b.c.tick()
        assertEquals(Operation.STOP.wire, wakeFrame[3].toInt() and 0xFF)
        assertFalse(b.c.snapshot().standby)
    }

    @Test fun nothingStartsDuringStandbyAndWakingTwiceKeepsLinkLossDetection() {
        val b = Bench().ready()
        b.c.setStandby(true)
        val refused = b.c.startJob(Programs.manual(2, 0, Direction.CLOCKWISE, 30_000))
        assertFalse(refused.ok)
        assertTrue(refused.has("standby"))
        assertTrue(b.c.turboPress().has("standby"))
        b.c.setStandby(false)
        b.step(1_000)
        assertTrue(b.c.startJob(Programs.manual(2, 0, Direction.CLOCKWISE, 30_000)).ok)
        b.c.stop()
        b.step(3_000)
        // Un écran qui se connecte redit « éveillé » : la liaison perdue reste détectée à temps.
        val before = b.c.snapshot().link
        b.clock.now += ControllerConfig().staleMs + 100
        b.c.setStandby(false)
        b.c.tick()
        assertEquals(LinkState.READY, before)
        assertEquals(LinkState.LOST, b.c.snapshot().link)
    }

    @Test fun standbyIgnoredOnSmartCodec() {
        val clock = FakeClock()
        val c = MachineController(clock, ControllerConfig())
        c.onTransportUp("banc", SmartCodec())
        c.setStandby(true)
        val frame = c.tick()
        assertFalse(c.snapshot().hasFault)
        assertEquals(SmartCodec().stopFrame(Direction.CLOCKWISE).toList(), frame.toList())
    }

    // ------------------------------------------------------------------ préchauffage de la vapeur (Connect)

    /** Lance une vapeur de [steamMs] avec préchauffage, la base mesurant [startC] °C. */
    private fun preheatBench(steamMs: Long, startC: Int = 30): Bench {
        val b = Bench().ready()
        b.board.measuredC = startC
        val spec = Programs.steam(steamMs, preheat = true)
        assertTrue(SafetyPolicy.checkJob(spec, null).toString(), SafetyPolicy.checkJob(spec, null).isEmpty())
        val v = b.c.startJob(spec)
        assertTrue(v.message, v.ok)
        b.step(3_000)
        return b
    }

    @Test fun steamPreheatEndsAtBoilingThenRunsTheWholeSteamingTime() {
        val b = preheatBench(5 * 60_000L)
        assertTrue(b.snap.preheating)
        assertEquals(JobState.RUNNING.name, b.snap.jobState)
        assertEquals(2, b.snap.phaseCount)
        // Pendant le préchauffage : la durée de cuisson entière, qui ne décompte pas.
        assertEquals(5 * 60_000L, b.snap.remainingMs)
        assertEquals(0L, b.snap.elapsedMs)
        b.step(60_000)
        assertTrue(b.snap.preheating)
        assertEquals(5 * 60_000L, b.snap.remainingMs)
        assertTrue(b.snap.preheatElapsedMs >= 60_000)
        // 90 °C : pas encore l'ébullition.
        b.board.measuredC = 90
        b.step(1_000)
        assertTrue(b.snap.preheating)
        b.board.measuredC = 95
        b.step(300)
        assertFalse(b.snap.preheating)
        assertEquals(1, b.snap.phaseIndex)
        val endedAt = b.clock.now
        assertTrue(b.snap.remainingMs >= 5 * 60_000L - 300)
        // Le même réglage vapeur d'un bout à l'autre, sans arrêt entre préchauffage et cuisson.
        val firstSteam = b.tx.indexOfFirst { it[1] == Operation.STEAM.wire }
        b.step(5 * 60_000L - 1_000)
        assertEquals(JobState.RUNNING.name, b.snap.jobState)
        assertTrue(b.tx.drop(firstSteam).all { it[1] == Operation.STEAM.wire && it[2] == 0 && it[3] == 17 })
        b.step(4_000)
        assertEquals(JobState.FINISHED.name, b.snap.jobState)
        assertTrue(b.clock.now - endedAt >= 5 * 60_000L)
    }

    @Test fun steamPreheatStopsAfterTenMinutesWhenBoilingIsNeverMeasured() {
        val b = preheatBench(60_000, startC = 60)
        b.step(Limits.MAX_MS_STEAM_PREHEAT - 4_000)
        assertTrue(b.snap.preheating)
        assertEquals(60_000L, b.snap.remainingMs)
        b.step(2_000)
        assertFalse(b.snap.preheating)
        assertEquals(JobState.RUNNING.name, b.snap.jobState)
        assertTrue(b.snap.remainingMs >= 58_000)
        b.step(57_000)
        assertEquals(JobState.RUNNING.name, b.snap.jobState)
        b.step(4_000)
        assertEquals(JobState.FINISHED.name, b.snap.jobState)
    }

    @Test fun skipPreheatOnlyDuringThePreheatAndKeepsTheWholeSteamingTime() {
        val idle = Bench().ready()
        assertTrue(idle.c.skipPreheat().has("idle"))
        // Vapeur sans préchauffage : rien à passer.
        assertTrue(idle.c.startJob(Programs.steam(60_000)).ok)
        idle.step(2_000)
        assertTrue(idle.c.skipPreheat().has("no_preheat"))

        val b = preheatBench(2 * 60_000L)
        b.step(20_000)
        assertTrue(b.snap.preheating)
        assertTrue(b.c.skipPreheat().ok)
        assertFalse(b.snap.preheating)
        assertEquals(2 * 60_000L, b.snap.remainingMs)
        assertTrue(b.events.any { it.type == EventType.PHASE_CHANGED })
        assertTrue(b.c.skipPreheat().has("no_preheat"))
        b.step(1_000)
        assertEquals(Operation.STEAM.wire, b.lastOp())
        assertTrue(b.snap.remainingMs < 2 * 60_000L)
        b.step(2 * 60_000L + 3_000)
        assertEquals(JobState.FINISHED.name, b.snap.jobState)
        assertTrue(b.c.skipPreheat().has("no_preheat"))
    }

    @Test fun lidOpenDuringPreheatPausesAndResumingContinuesThePreheat() {
        val b = preheatBench(60_000)
        b.step(30_000)
        b.board.lidOpen = true
        b.step(500)
        assertEquals(JobState.PAUSED.name, b.snap.jobState)
        assertTrue(b.snap.preheating)
        val heated = b.snap.preheatElapsedMs
        assertTrue(heated >= 30_000)
        b.step(5_000)
        assertEquals(heated, b.snap.preheatElapsedMs)
        b.board.lidOpen = false
        b.step(500)
        assertTrue(b.c.resume().ok)
        b.step(3_000)
        assertEquals(JobState.RUNNING.name, b.snap.jobState)
        assertTrue(b.snap.preheating)
        assertEquals(0, b.snap.phaseIndex)
        assertTrue(b.snap.preheatElapsedMs > heated)
        assertEquals(60_000L, b.snap.remainingMs)
        // Passer pendant une pause : la cuisson partira à la reprise, entière.
        b.c.pause()
        assertTrue(b.c.skipPreheat().ok)
        assertFalse(b.snap.preheating)
        assertTrue(b.c.resume().ok)
        b.step(3_000)
        assertEquals(1, b.snap.phaseIndex)
        assertTrue(b.snap.remainingMs > 56_000)
        // Arrêt : comme toute vapeur.
        b.c.stop()
        assertEquals(JobState.ABORTED.name, b.snap.jobState)
    }

    @Test fun stopDuringPreheatAbortsLikeAnyJob() {
        val b = preheatBench(60_000)
        b.c.stop()
        assertEquals(JobState.ABORTED.name, b.snap.jobState)
        assertFalse(b.snap.preheating)
        b.step(1_000)
        assertEquals(Operation.STOP.wire, b.lastOp())
    }

    @Test fun preheatIgnoresATemperatureMeasuredBeforeItStarted() {
        // Bol déjà bouillant juste avant le démarrage : seule une mesure reçue après le début de la
        // phase compte ; une mesure plus ancienne (même très chaude) ne la termine pas.
        val b = Bench().ready()
        b.board.measuredC = 100
        b.step(500)
        assertTrue(b.c.startJob(Programs.steam(60_000, preheat = true)).ok)
        // Le préchauffage commence pendant un tick : la réponse à cette trame n'est pas livrée.
        var n = 0
        while (n++ < 100) {
            b.clock.now += 100
            val frame = b.c.tick()
            if (b.c.snapshot().jobState == JobState.RUNNING.name) break
            for (r in b.board.feed(frame)) b.c.onBytes(r)
        }
        assertTrue(b.snap.preheating)
        // Plus aucune réponse (moins longtemps que la perte de liaison) : la mesure à 100 °C est antérieure.
        repeat(5) { b.clock.now += 100; b.c.tick() }
        assertTrue(b.snap.preheating)
        assertEquals(60_000L, b.snap.remainingMs)
        // Une mesure reçue après le début du préchauffage, elle, le termine.
        b.step(200)
        assertFalse(b.snap.preheating)
        assertFalse(b.snap.hasFault)
    }

    @Test fun steamPreheatDisabledIsTheSinglePhaseOfBefore() {
        val plain = Programs.steam(60_000)
        assertEquals(1, plain.phases.size)
        assertFalse(plain.phases.single().preheat)
        assertEquals(plain, Programs.steam(60_000, preheat = false))
        // Seule une vapeur prend un préchauffage, une seule fois.
        val manual = Programs.manual(0, 17, Direction.CLOCKWISE, 60_000)
        assertEquals(manual, Programs.withSteamPreheat(manual))
        val pre = Programs.steam(60_000, preheat = true)
        assertEquals(pre, Programs.withSteamPreheat(pre))
        assertEquals(60_000L, pre.totalMs)
        // Un préchauffage ailleurs qu'en tête d'une vapeur, ou plus long que 10 min, est refusé.
        val p0 = pre.phases[0]
        assertTrue(SafetyPolicy.checkJob(pre.copy(phases = listOf(pre.phases[1], p0)), null).any { it.code == "program" })
        assertTrue(SafetyPolicy.checkJob(pre.copy(phases = listOf(p0.copy(durationMs = Limits.MAX_MS_STEAM_PREHEAT + 1), pre.phases[1])), null)
            .any { it.code == "program" })
        assertTrue(SafetyPolicy.checkJob(pre.copy(kind = JobKind.MANUAL), null).any { it.code == "program" })
        assertTrue(SafetyPolicy.checkJob(Programs.manual(0, 17, Direction.CLOCKWISE, 60_000).let {
            it.copy(phases = listOf(it.phases[0].copy(untilMeasuredC = 95))) }, null).any { it.code == "program" })

        val b = Bench().ready()
        b.board.measuredC = 30
        assertTrue(b.c.startJob(plain).ok)
        b.step(3_000)
        assertFalse(b.snap.preheating)
        assertEquals(1, b.snap.phaseCount)
        assertTrue(b.snap.remainingMs < 60_000L)
        b.step(60_000)
        assertEquals(JobState.FINISHED.name, b.snap.jobState)
    }

    @Test fun smartSteamIgnoresThePreheat() {
        // Smart : forSmart garde une seule trame, le programme vapeur de la base, durée inchangée.
        val pre = Programs.steam(60_000, preheat = true)
        assertEquals(Programs.forSmart(Programs.steam(60_000)), Programs.forSmart(pre))
        fun frames(spec: JobSpec): List<List<Byte>> {
            val b = SmartBench().ready()
            assertTrue(b.c.startJob(spec).ok)
            b.step(3_000)
            assertFalse(b.snap.preheating)
            assertEquals(1, b.snap.phaseCount)
            b.step(60_000)
            assertEquals(JobState.FINISHED.name, b.snap.jobState)
            return b.raw.map { it.toList() }
        }
        assertEquals(frames(Programs.steam(60_000)), frames(pre))
    }
}
