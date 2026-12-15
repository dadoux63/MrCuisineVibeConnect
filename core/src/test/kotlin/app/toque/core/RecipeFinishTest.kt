package app.toque.core

import app.toque.core.recipes.RecipeFinish
import org.junit.Assert.assertEquals
import org.junit.Test

class RecipeFinishTest {
    // Étapes : 0 à la main (« reposer 10 min »), 1 machine 5 min, 2 à la main sans durée, 3 machine 20 min.
    private val machine = intArrayOf(0, 300, 0, 1200)
    private val hand = intArrayOf(600, 0, 0, 0)

    private fun left(from: Int, done: Set<Int> = emptySet(), running: IntRange? = null, runningLeftS: Long = 0) =
        RecipeFinish.remainingSeconds(from, 4, { machine[it] }, { hand[it] }, done, running, runningLeftS)

    @Test fun addsMachineAndWrittenDurations() {
        assertEquals(600L + 300 + 1200, left(0))
        assertEquals(300L + 1200, left(1))
    }

    @Test fun runningStepCountsForWhatIsLeft() {
        assertEquals(90L + 1200, left(1, running = 1..1, runningLeftS = 90))
        // Deux étapes enchaînées en un programme : seulement son reste.
        assertEquals(400L, left(1, running = 1..3, runningLeftS = 400))
    }

    @Test fun doneStepsAndNothingKnown() {
        assertEquals(1200L, left(1, done = setOf(1)))
        assertEquals(0L, left(4))
        assertEquals(0L, RecipeFinish.remainingSeconds(0, 2, { 0 }, { 0 }, emptySet()))
    }
}
