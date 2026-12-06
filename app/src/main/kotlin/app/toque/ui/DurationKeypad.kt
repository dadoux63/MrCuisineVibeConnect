package app.toque.ui

import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.toque.core.i18n.tr
import app.toque.core.machine.DurationEntry
import app.toque.core.machine.SafetyPolicy

/**
 * Pavé numérique de la durée (cuisson manuelle), façon four à micro-ondes : les chiffres entrent par la
 * droite (1, 3, 0 → 01:30). En paysage : l'affichage et les boutons à gauche, les touches à droite.
 * La molette valide d'un appui ; la valeur est ramenée dans les bornes par l'écran qui l'a ouvert.
 */
class DurationKeypad private constructor(
    private val a: MainActivity,
    private val current: Int,
    private val minSeconds: Int,
    private val maxSeconds: Int,
    private val onDone: (Int) -> Unit,
) {
    private var entry = DurationEntry()
    private lateinit var value: TextView

    private fun show() {
        val card = Ui.card(a, 28f, Ui.SURFACE2)
        card.setPadding(Ui.u(28), Ui.u(22), Ui.u(28), Ui.u(22))
        val row = Ui.horizontal(a, Gravity.TOP)

        val left = Ui.vertical(a)
        val head = Ui.horizontal(a)
        val badge = FrameLayout(a)
        badge.background = Ui.round(Ui.ACCENT_DIM, 24f)
        badge.addView(Icon(a, Icon.Kind.CLOCK, Ui.ACCENT), Ui.flp(Ui.u(28), Ui.u(28), Gravity.CENTER))
        head.addView(badge, LinearLayout.LayoutParams(Ui.u(48), Ui.u(48)).apply { rightMargin = Ui.u(14) })
        head.addView(Ui.text(a, tr("Durée"), 26f, Ui.TEXT, Ui.MEDIUM))
        left.addView(head)
        value = Ui.fitText(a, 80f, 44f, Ui.TEXT, Ui.LIGHT).apply { gravity = Gravity.CENTER }
        left.addView(value, Ui.lp(t = 18))
        left.addView(Ui.text(a, tr("De %s à %s", SafetyPolicy.formatDuration(minSeconds * 1000L),
            SafetyPolicy.formatDuration(maxSeconds * 1000L)), 17f, Ui.TEXT2).apply { gravity = Gravity.CENTER }, Ui.lp(t = 6))
        left.addView(Ui.spacer(a, weight = 1f), LinearLayout.LayoutParams(1, 0, 1f))
        val buttons = Ui.horizontal(a)
        buttons.addView(Ui.button(a, tr("Annuler"), Ui.Style.GHOST, height = 60, textSize = 18f) { a.closeOverlay() },
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = Ui.u(10) })
        val okBtn = Ui.button(a, tr("Valider"), Ui.Style.PRIMARY, Icon.Kind.CHECK, height = 60, textSize = 19f) { done() }
        buttons.addView(okBtn, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        left.addView(buttons, Ui.lp(t = 18))
        row.addView(left, LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { rightMargin = Ui.u(24) })

        val grid = Ui.vertical(a)
        val keys = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("C", "0", "<"))
        for ((i, line) in keys.withIndex()) {
            val r = Ui.horizontal(a)
            for ((j, k) in line.withIndex()) {
                val b = when (k) {
                    "<" -> Ui.button(a, "", Ui.Style.SECONDARY, Icon.Kind.BACK, height = 64) { entry = entry.back(); refresh() }
                    "C" -> Ui.button(a, tr("Effacer"), Ui.Style.GHOST, height = 64, textSize = 17f, padH = 6) { entry = DurationEntry(); refresh() }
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
        // Rien de tapé : la durée actuelle, en gris, que Valider garde telle quelle.
        if (entry.isEmpty) {
            value.text = Ui.clock(current * 1000L)
            value.setTextColor(Ui.TEXT3)
        } else {
            value.text = entry.display
            value.setTextColor(Ui.TEXT)
        }
    }

    private fun done() {
        a.closeOverlay()
        if (!entry.isEmpty) onDone(entry.totalSeconds)
    }

    companion object {
        /** Ouvre le pavé sur la durée [current] (s) ; [onDone] reçoit la durée tapée, non bornée. */
        fun open(a: MainActivity, current: Int, minSeconds: Int, maxSeconds: Int, onDone: (Int) -> Unit) =
            DurationKeypad(a, current, minSeconds, maxSeconds, onDone).show()
    }
}
