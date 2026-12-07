package app.toque.ui

import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.toque.core.i18n.tr
import app.toque.core.machine.DurationEntry
import app.toque.core.machine.NumberEntry
import app.toque.core.machine.SafetyPolicy

/**
 * Pavé numérique d'un réglage de la cuisson manuelle : la durée (façon four à micro-ondes, les chiffres
 * entrent par la droite : 1, 3, 0 → 01:30), la température ou la vitesse (un nombre). En paysage :
 * l'affichage et les boutons à gauche, les touches à droite. Un appui sur la molette valide. La valeur
 * tapée n'est pas bornée ici : l'écran qui a ouvert le pavé la ramène dans ses règles et dit pourquoi.
 */
class ValueKeypad private constructor(
    private val a: MainActivity,
    private val title: String,
    private val icon: Icon.Kind,
    /** Ce que montre l'affichage tant que rien n'est tapé (la valeur actuelle, en gris). */
    private val currentText: String,
    /** La ligne des bornes sous l'affichage. */
    private val range: String,
    private val input: Input,
    private val onDone: (Int) -> Unit,
) {
    /** Ce que le pavé saisit : une durée (mm:ss) ou un nombre suivi de son unité. */
    private interface Input {
        val isEmpty: Boolean
        val text: String
        val value: Int?
        fun type(d: Int): Input
        fun back(): Input
        fun clear(): Input
    }

    private class Time(val e: DurationEntry = DurationEntry()) : Input {
        override val isEmpty get() = e.isEmpty
        override val text get() = e.display
        override val value get() = if (e.isEmpty) null else e.totalSeconds
        override fun type(d: Int) = Time(e.type(d))
        override fun back() = Time(e.back())
        override fun clear() = Time()
    }

    private class Number(val e: NumberEntry, val unit: String) : Input {
        override val isEmpty get() = e.isEmpty
        override val text get() = e.digits + unit
        override val value get() = e.value
        override fun type(d: Int) = Number(e.type(d), unit)
        override fun back() = Number(e.back(), unit)
        override fun clear() = Number(NumberEntry(e.maxDigits), unit)
    }

    private var entry = input
    private lateinit var value: TextView

    private fun show() {
        val card = Ui.card(a, 28f, Ui.SURFACE2)
        card.setPadding(Ui.u(28), Ui.u(22), Ui.u(28), Ui.u(22))
        val row = Ui.horizontal(a, Gravity.TOP)

        val left = Ui.vertical(a)
        val head = Ui.horizontal(a)
        val badge = FrameLayout(a)
        badge.background = Ui.round(Ui.ACCENT_DIM, 24f)
        badge.addView(Icon(a, icon, Ui.ACCENT), Ui.flp(Ui.u(28), Ui.u(28), Gravity.CENTER))
        head.addView(badge, LinearLayout.LayoutParams(Ui.u(48), Ui.u(48)).apply { rightMargin = Ui.u(14) })
        head.addView(Ui.text(a, title, 26f, Ui.TEXT, Ui.MEDIUM))
        left.addView(head)
        value = Ui.fitText(a, 80f, 44f, Ui.TEXT, Ui.LIGHT).apply { gravity = Gravity.CENTER }
        left.addView(value, Ui.lp(t = 18))
        left.addView(Ui.text(a, range, 17f, Ui.TEXT2).apply { gravity = Gravity.CENTER }, Ui.lp(t = 6))
        left.addView(Ui.spacer(a, weight = 1f), LinearLayout.LayoutParams(1, 0, 1f))
        val buttons = Ui.horizontal(a)
        buttons.addView(Ui.button(a, tr("Annuler"), Ui.Style.GHOST, height = 60, textSize = 18f) { a.closeOverlay() },
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = Ui.u(10) })
        buttons.addView(Ui.button(a, tr("Valider"), Ui.Style.PRIMARY, Icon.Kind.CHECK, height = 60, textSize = 19f) { done() },
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        left.addView(buttons, Ui.lp(t = 18))
        row.addView(left, LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { rightMargin = Ui.u(24) })

        val grid = Ui.vertical(a)
        val keys = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("C", "0", "<"))
        for ((i, line) in keys.withIndex()) {
            val r = Ui.horizontal(a)
            for ((j, k) in line.withIndex()) {
                val b = when (k) {
                    "<" -> Ui.button(a, "", Ui.Style.SECONDARY, Icon.Kind.BACK, height = 64) { entry = entry.back(); refresh() }
                    "C" -> Ui.button(a, tr("Effacer"), Ui.Style.GHOST, height = 64, textSize = 17f, padH = 6) { entry = entry.clear(); refresh() }
                    else -> Ui.button(a, k, Ui.Style.SECONDARY, height = 64, textSize = 28f) { entry = entry.type(k.toInt()); refresh() }
                }
                r.addView(b, LinearLayout.LayoutParams(Ui.u(96), Ui.WRAP).apply { if (j < 2) rightMargin = Ui.u(10) })
            }
            grid.addView(r, Ui.lp(Ui.WRAP, Ui.WRAP, t = if (i == 0) 0 else 10))
        }
        row.addView(grid, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP))
        card.addView(row)
        refresh()
        a.showOverlay(card, 760, spareMachineBar = true)
        // La molette : un appui valide, tourner ne change rien (la saisie se fait au pavé).
        a.overlayKnob = MainActivity.OverlayKnob({ }, { done() })
    }

    private fun refresh() {
        // Rien de tapé : la valeur actuelle, en gris, que Valider garde telle quelle.
        if (entry.isEmpty) {
            value.text = currentText
            value.setTextColor(Ui.TEXT3)
        } else {
            value.text = entry.text
            value.setTextColor(Ui.TEXT)
        }
    }

    private fun done() {
        a.closeOverlay()
        entry.value?.let(onDone)
    }

    companion object {
        /** La durée, actuellement [current] s ; [onDone] reçoit la durée tapée (s), non bornée. */
        fun time(a: MainActivity, current: Int, minSeconds: Int, maxSeconds: Int, onDone: (Int) -> Unit) =
            ValueKeypad(a, tr("Durée"), Icon.Kind.CLOCK, Ui.clock(current * 1000L),
                tr("De %s à %s", SafetyPolicy.formatDuration(minSeconds * 1000L), SafetyPolicy.formatDuration(maxSeconds * 1000L)),
                Time(), onDone).show()

        /** La température, actuellement [currentC] °C (0 : sans chauffe) ; [onDone] reçoit les °C tapés. */
        fun temperature(a: MainActivity, currentC: Int, lowestC: Int, highestC: Int, onDone: (Int) -> Unit) =
            ValueKeypad(a, tr("Température"), Icon.Kind.THERMO, if (currentC > 0) "$currentC °C" else "—",
                tr("De %d à %d °C, 0 : sans chauffe", lowestC, highestC),
                Number(NumberEntry(3), " °C"), onDone).show()

        /** La vitesse, actuellement [current] ; [range] : ce que la sécurité permet avec ce réglage. */
        fun speed(a: MainActivity, current: Int, range: IntRange, onDone: (Int) -> Unit) =
            ValueKeypad(a, tr("Vitesse"), Icon.Kind.SPEED, current.toString(),
                tr("De %d à %d avec ce réglage", range.first, range.last),
                Number(NumberEntry(2), ""), onDone).show()
    }
}
