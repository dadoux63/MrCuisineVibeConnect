package app.toque.core.machine

/**
 * Saisie d'un nombre entier au pavé numérique (température, vitesse) : [maxDigits] chiffres au plus,
 * sans zéro en tête (un « 0 » seul reste possible : sans chauffe, lame à l'arrêt). Rien n'est borné ici :
 * [ManualSettings.withTypedCelsius] et [ManualSettings.withTypedSpeed] s'en chargent.
 */
data class NumberEntry(val maxDigits: Int, val digits: String = "") {
    init { require(maxDigits in 1..4 && digits.length <= maxDigits && digits.all { it in '0'..'9' }) }

    /** Ajoute le chiffre [d] ; après un « 0 » seul, le remplace (0 puis 7 donne 7). */
    fun type(d: Int): NumberEntry {
        require(d in 0..9)
        if (digits == "0") return copy(digits = d.toString())
        if (digits.length >= maxDigits) return this
        return copy(digits = digits + d)
    }

    fun back(): NumberEntry = copy(digits = digits.dropLast(1))

    val isEmpty: Boolean get() = digits.isEmpty()

    /** La valeur tapée ; null tant que rien n'est tapé. */
    val value: Int? get() = digits.toIntOrNull()
}
