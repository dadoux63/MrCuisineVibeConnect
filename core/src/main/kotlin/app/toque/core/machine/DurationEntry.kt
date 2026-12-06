package app.toque.core.machine

/**
 * Saisie d'une durée au pavé numérique, à la façon d'un four à micro-ondes : les chiffres entrent par
 * la droite et se lisent « minutes:secondes » (1, 3, 0 → 1:30 ; 4, 5 → 0:45). Quatre chiffres au plus
 * (99:59). Des secondes au-delà de 59 comptent comme des secondes (0:90 → 1 min 30) : la valeur lue
 * est toujours `minutes × 60 + secondes`. Rien n'est borné ici : [ManualSettings.withSeconds] s'en charge.
 */
data class DurationEntry(val digits: String = "") {
    init { require(digits.length <= MAX_DIGITS && digits.all { it in '0'..'9' }) }

    /** Ajoute le chiffre [d] (0 à 9) ; sans effet une fois quatre chiffres tapés, ou pour un 0 en tête. */
    fun type(d: Int): DurationEntry {
        require(d in 0..9)
        if (digits.length >= MAX_DIGITS || digits.isEmpty() && d == 0) return this
        return DurationEntry(digits + d)
    }

    /** Efface le dernier chiffre tapé. */
    fun back(): DurationEntry = DurationEntry(digits.dropLast(1))

    val isEmpty: Boolean get() = digits.isEmpty()

    private val padded: String get() = digits.padStart(MAX_DIGITS, '0')
    val minutes: Int get() = padded.substring(0, 2).toInt()
    val secondsPart: Int get() = padded.substring(2).toInt()

    /** La durée tapée, en secondes. */
    val totalSeconds: Int get() = minutes * 60 + secondsPart

    /** « 01:30 », tel que tapé (les secondes au-delà de 59 restent visibles : « 00:90 »). */
    val display: String get() = "%02d:%02d".format(minutes, secondsPart)

    companion object {
        const val MAX_DIGITS = 4
    }
}
