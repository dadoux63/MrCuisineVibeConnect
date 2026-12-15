package app.toque.core.recipes

/**
 * Fin estimée d'une recette guidée (#175, spocky) : ce qui reste de temps connu, en secondes. Le temps des gestes
 * (éplucher, peser, verser) n'est pas connu : l'heure qu'on en tire est dite « estimée ».
 */
object RecipeFinish {
    /**
     * De l'étape [from] à la dernière ([count] étapes) : la durée du réglage machine ([machineSeconds], 0 sans) ou,
     * pour une étape à la main, celle écrite dans son texte ([handSeconds], « laisser reposer 10 min »). Les étapes
     * de [done] ne comptent plus ; celles couvertes par la cuisson en cours ([running]) comptent pour ce qu'il lui
     * reste ([runningLeftS]).
     */
    fun remainingSeconds(
        from: Int,
        count: Int,
        machineSeconds: (Int) -> Int,
        handSeconds: (Int) -> Int,
        done: Set<Int>,
        running: IntRange? = null,
        runningLeftS: Long = 0,
    ): Long {
        var left = if (running != null) runningLeftS.coerceAtLeast(0) else 0L
        for (i in from.coerceAtLeast(0) until count) {
            if (i in done || (running != null && i in running)) continue
            val m = machineSeconds(i)
            left += (if (m > 0) m else handSeconds(i)).coerceAtLeast(0)
        }
        return left
    }
}
