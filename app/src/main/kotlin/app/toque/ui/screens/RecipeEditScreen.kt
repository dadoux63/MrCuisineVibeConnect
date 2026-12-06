package app.toque.ui.screens

import app.toque.core.robot.RobotProfiles
import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.toque.core.i18n.tr
import app.toque.core.machine.JobKind
import app.toque.core.machine.Snapshot
import app.toque.core.recipes.Ingredient
import app.toque.core.recipes.IngredientGroup
import app.toque.core.recipes.Recipe
import app.toque.core.recipes.RecipeAdjustments
import app.toque.core.recipes.RecipeRules
import app.toque.core.recipes.Step
import app.toque.core.recipes.StepMachine
import app.toque.core.recipes.StepProgram
import app.toque.core.recipes.StepSettings
import app.toque.core.recipes.UserRecipes
import app.toque.core.recipes.Weigh
import app.toque.ui.Icon
import app.toque.ui.MachineBar
import app.toque.ui.MainActivity
import app.toque.ui.Screen
import app.toque.ui.Ui

/** Petits éléments communs aux deux écrans d'édition. */
private object Edit {
    fun field(c: Context, value: String, hint: String, lines: Int = 1, number: Boolean = false, size: Float = 21f): EditText =
        EditText(c).apply {
            setText(value)
            this.hint = hint
            setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.uf(size))
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.TEXT3)
            background = Ui.round(Ui.SURFACE, 16f, Ui.STROKE, 1f)
            setPadding(Ui.u(16), Ui.u(12), Ui.u(16), Ui.u(12))
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or (if (lines == 1) EditorInfo.IME_ACTION_DONE else 0)
            if (lines == 1) {
                setSingleLine()
                inputType = if (number) InputType.TYPE_CLASS_NUMBER
                else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            } else {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                minLines = lines
                maxLines = lines + 2
                gravity = Gravity.TOP
            }
        }

    fun onChange(e: EditText, f: (String) -> Unit) = e.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, st: Int, c1: Int, a1: Int) {}
        override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c1: Int) {}
        override fun afterTextChanged(s: Editable?) = f(s?.toString() ?: "")
    })

    fun label(c: Context, t: String): TextView =
        Ui.text(c, t.uppercase(), 14f, Ui.TEXT2, Ui.MEDIUM).apply { letterSpacing = 0.08f }

    /** « − valeur + », boutons ronds au doigt. */
    fun stepper(c: Context, value: String, minusOk: Boolean, plusOk: Boolean, onMinus: () -> Unit, onPlus: () -> Unit): LinearLayout {
        val box = Ui.horizontal(c)
        box.background = Ui.round(Ui.SURFACE2, 30f, Ui.STROKE, 1f)
        fun step(icon: Icon.Kind, ok: Boolean, action: () -> Unit): View {
            val b = FrameLayout(c)
            b.addView(Icon(c, icon, Ui.TEXT), Ui.flp(Ui.u(22), Ui.u(22), Gravity.CENTER))
            b.background = Ui.pressable(Ui.round(0, 26f), 26f)
            b.isClickable = true
            b.setOnClickListener { action() }
            Ui.setButtonEnabled(b, ok)
            return b
        }
        box.addView(step(Icon.Kind.MINUS, minusOk, onMinus), LinearLayout.LayoutParams(Ui.u(52), Ui.u(52)))
        box.addView(Ui.text(c, value, 18f, Ui.TEXT, Ui.MEDIUM).apply { gravity = Gravity.CENTER; minWidth = Ui.u(84) }, Ui.lp(Ui.WRAP, Ui.WRAP))
        box.addView(step(Icon.Kind.PLUS, plusOk, onPlus), LinearLayout.LayoutParams(Ui.u(52), Ui.u(52)))
        return box
    }

    /** Côté d'un bouton de ligne (flèches, croix) : assez grand pour un doigt mouillé ou fariné. */
    const val CONTROL = 56
    /** Écart entre deux boutons voisins. */
    const val GAP = 10

    fun iconButton(c: Context, icon: Icon.Kind, color: Int, description: String, rotation: Float = 0f, onClick: () -> Unit): View {
        val b = FrameLayout(c)
        val i = Icon(c, icon, color)
        i.rotation = rotation
        b.addView(i, Ui.flp(Ui.u(24), Ui.u(24), Gravity.CENTER))
        b.background = Ui.pressable(Ui.round(Ui.SURFACE2, 14f, Ui.STROKE, 1f), 14f)
        b.contentDescription = description
        b.isClickable = true
        b.setOnClickListener { onClick() }
        return b
    }

    /** Resserre la mise en page quand le clavier est ouvert et masque les actions si la barre machine s'ajoute. */
    class CompactLayout(
        private val root: LinearLayout,
        private val actions: LinearLayout,
        private val normalBtnH: Int,
        private val normalTop: Int,
        private val primary: View,
        private val secondary: View?,
    ) {
        private var lastKb = false
        private var lastHide = false

        fun updateBar(machineBarShown: Boolean) = update(lastKb, machineBarShown)

        fun update(kb: Boolean, machineBarShown: Boolean) {
            val hide = kb && machineBarShown
            if (kb != lastKb) {
                lastKb = kb
                root.setPadding(Ui.u(24), Ui.u(if (kb) 4 else 6), Ui.u(24), Ui.u(if (kb) 8 else 18))
                val h = Ui.u(if (kb) 50 else normalBtnH)
                primary.minimumHeight = h
                secondary?.minimumHeight = h
                (actions.layoutParams as LinearLayout.LayoutParams).topMargin = Ui.u(if (kb) 6 else normalTop)
                actions.requestLayout()
            }
            if (hide != lastHide) {
                lastHide = hide
                actions.visibility = if (hide) View.GONE else View.VISIBLE
            }
        }
    }
}

/**
 * Écrire ou modifier une recette perso : titre, personnes, durée, difficulté, ingrédients (une
 * ligne chacun, « 500 g de farine ») et étapes, chacune avec son réglage du robot et sa pesée si
 * besoin. Les réglages passent par les mêmes limites de sécurité que la cuisson manuelle.
 */
class RecipeEditScreen(a: MainActivity, private val start: Recipe, private val isNew: Boolean) : Screen(a) {
    companion object {
        /** Durée du message « Ingrédient supprimé · Rétablir ». */
        const val UNDO_MS = 6000L

        /** Éditeurs créés (clés faibles), fil principal seulement. */
        private val opened = java.util.WeakHashMap<RecipeEditScreen, Boolean>()

        /**
         * La recette [id] est ouverte dans l'éditeur du robot (écran encore dans la pile, même
         * recouvert par une étape) : le téléphone ne l'enregistre pas pendant ce temps. Fil principal.
         */
        fun isEditing(id: String): Boolean = opened.keys.any {
            it.draft.id == id && !it.a.isFinishing && !it.a.isDestroyed && it.a.isOnStack(it)
        }
    }

    init {
        opened[this] = true
    }

    override val title = if (isNew) tr("Nouvelle recette") else tr("Modifier la recette")
    private var draft = start
    /** Une copie d'une recette Lidl est déjà une nouveauté à enregistrer. */
    private var dirty = isNew && start.title.isNotBlank()
    private val metaBox by lazy { Ui.vertical(c) }
    private val ingredientsBox by lazy { Ui.vertical(c) }
    private val stepsBox by lazy { Ui.vertical(c) }
    private var compact: Edit.CompactLayout? = null

    /**
     * Dernière ligne retirée, que « Rétablir » remet en place pendant quelques secondes : la liste des
     * ingrédients d'avant (groupes et titres compris), ou l'étape et son rang. Toute autre modification
     * des lignes l'oublie, pour que l'annulation remette exactement ce qui a été retiré.
     */
    private class Removed(val step: Step?, val index: Int, val ingredientsBefore: List<IngredientGroup>,
                          val group: Int, val groupKept: Boolean)
    private var removed: Removed? = null
    private val forget = Runnable { if (removed != null) { removed = null; renderIngredients(); renderSteps() } }

    override fun build(): View {
        val root = Ui.horizontal(c, Gravity.TOP)
        root.setPadding(Ui.u(24), Ui.u(6), Ui.u(24), Ui.u(18))

        // ---- gauche : la recette et ses ingrédients
        val left = Ui.vertical(c)
        val form = Ui.vertical(c)
        form.addView(Edit.label(c, tr("Titre")))
        val titleInput = Edit.field(c, draft.title, tr("Ex. : Soupe de potiron"))
        Edit.onChange(titleInput) { t -> if (t != draft.title) { draft = draft.copy(title = t); dirty = true } }
        titleInput.setOnEditorActionListener { _, _, _ -> a.hideKeyboard(); true }
        form.addView(titleInput, Ui.lp(Ui.MATCH, Ui.WRAP, t = 6))
        renderMeta()
        form.addView(metaBox, Ui.lp(t = 14))
        form.addView(Edit.label(c, tr("Ingrédients")), Ui.lp(t = 18))
        form.addView(Ui.text(c, Ui.guillemets(tr("Une ligne chacun, la quantité d'abord : « 500 g de farine ». Les quantités suivent le nombre de personnes.")),
            16f, Ui.TEXT2).apply { setLineSpacing(0f, 1.15f) }, Ui.lp(t = 4))
        renderIngredients()
        form.addView(ingredientsBox, Ui.lp(t = 6))
        form.addView(Ui.button(c, tr("Ajouter un ingrédient"), Ui.Style.GHOST, Icon.Kind.PLUS, height = 50, textSize = 16f) { editIngredient(null) },
            Ui.lp(Ui.WRAP, Ui.WRAP, t = 8, b = 8))
        left.addView(Ui.scroll(c, form), LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))

        val actions = Ui.horizontal(c)
        val saveBtn = Ui.button(c, tr("Enregistrer"), Ui.Style.PRIMARY, Icon.Kind.CHECK, height = 62, textSize = 20f) { save() }
        actions.addView(saveBtn, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        val deleteBtn = if (isNew) null else Ui.button(c, "", Ui.Style.GHOST, Icon.Kind.TRASH, height = 62) { delete() }.apply {
            contentDescription = tr("Supprimer la recette")
        }.also { actions.addView(it, Ui.lp(Ui.WRAP, Ui.WRAP, l = 12)) }
        left.addView(actions, Ui.lp(t = 10))
        compact = Edit.CompactLayout(root, actions, 62, 10, saveBtn, deleteBtn)
        root.addView(left, LinearLayout.LayoutParams(0, Ui.MATCH, 0.42f).apply { rightMargin = Ui.u(24) })

        // ---- droite : les étapes
        val steps = Ui.vertical(c)
        steps.addView(Edit.label(c, tr("Étapes")), Ui.lp(t = 10))
        renderSteps()
        steps.addView(stepsBox)
        steps.addView(Ui.button(c, tr("Ajouter une étape"), Ui.Style.GHOST, Icon.Kind.PLUS, height = 50, textSize = 16f) { editStep(-1) },
            Ui.lp(Ui.WRAP, Ui.WRAP, t = 14))
        val box = Ui.vertical(c)
        box.background = Ui.round(Ui.SURFACE, 24f)
        box.setPadding(Ui.u(22), Ui.u(8), Ui.u(22), Ui.u(18))
        box.addView(Ui.scroll(c, steps), Ui.lp(Ui.MATCH, Ui.MATCH))
        root.addView(box, LinearLayout.LayoutParams(0, Ui.MATCH, 0.58f))
        return root
    }

    override fun onKeyboard(visible: Boolean) {
        compact?.update(visible, MachineBar.shownFor(a.snapshot))
    }

    override fun onSnapshot(s: Snapshot) {
        compact?.updateBar(MachineBar.shownFor(s))
    }

    // ------------------------------------------------------------------ personnes, durée, difficulté

    private fun renderMeta() {
        metaBox.removeAllViews()
        val row = Ui.horizontal(c, Gravity.TOP)
        val people = Ui.vertical(c)
        people.addView(Edit.label(c, tr("Personnes")))
        val n = draft.servings
        people.addView(Edit.stepper(c, if (n > 0) n.toString() else "—", n > 1, n < 20,
            { setMeta(draft.copy(servings = (n - 1).coerceAtLeast(1))) }, { setMeta(draft.copy(servings = (n + 1).coerceIn(1, 20))) }),
            Ui.lp(Ui.WRAP, Ui.WRAP, t = 6))
        row.addView(people, Ui.lp(Ui.WRAP, Ui.WRAP, r = 18))
        val time = Ui.vertical(c)
        time.addView(Edit.label(c, tr("Durée totale")))
        val m = draft.totalMinutes
        val step = if (m < 60) 5 else 15
        time.addView(Edit.stepper(c, "$m min", m > 0, m < 600,
            { setMeta(draft.copy(totalMinutes = (m - (if (m <= 60) 5 else 15)).coerceAtLeast(0))) },
            { setMeta(draft.copy(totalMinutes = (m + step).coerceAtMost(600))) }), Ui.lp(Ui.WRAP, Ui.WRAP, t = 6))
        row.addView(time)
        metaBox.addView(row)
        val levels = Ui.horizontal(c)
        for ((level, label) in listOf(1 to tr("Facile"), 2 to tr("Moyen"), 3 to tr("Difficile"))) {
            levels.addView(Ui.toggleChip(c, label, draft.difficulty == level) { setMeta(draft.copy(difficulty = level)) }, Ui.lp(Ui.WRAP, Ui.WRAP, r = 8))
        }
        metaBox.addView(levels, Ui.lp(t = 12))
    }

    private fun setMeta(r: Recipe) {
        a.hideKeyboard()
        draft = r
        dirty = true
        renderMeta()
    }

    // ------------------------------------------------------------------ ingrédients

    /** Ingrédients à plat : (groupe, rang dans le groupe). */
    private fun positions(): List<Pair<Int, Int>> = draft.ingredients.flatMapIndexed { g, group -> group.items.indices.map { g to it } }

    private fun renderIngredients() {
        ingredientsBox.removeAllViews()
        if (draft.allIngredients.isEmpty()) {
            ingredientsBox.addView(Ui.text(c, tr("Aucun ingrédient pour l'instant."), 17f, Ui.TEXT3), Ui.lp(t = 4))
            removed?.takeIf { it.step == null }?.let { ingredientsBox.addView(undoBar(it), undoLp()) }
            return
        }
        val gone = removed?.takeIf { it.step == null }
        var placed = gone == null
        var k = 0
        for ((g, group) in draft.ingredients.withIndex()) {
            // Ligne retirée en fin de groupe, ou groupe vidé : le message passe avant le titre suivant.
            if (!placed && gone!!.index == k && (!gone.groupKept || g != gone.group)) { ingredientsBox.addView(undoBar(gone), undoLp()); placed = true }
            if (group.title.isNotBlank()) ingredientsBox.addView(Ui.text(c, group.title, 16f, Ui.ACCENT_INK, Ui.MEDIUM), Ui.lp(t = 10, b = 2))
            for (i in group.items) {
                if (!placed && gone!!.index == k) { ingredientsBox.addView(undoBar(gone), undoLp()); placed = true }
                val index = k++
                val row = Ui.horizontal(c)
                row.addView(Ui.text(c, "•", 18f, Ui.TEXT3), Ui.lp(Ui.WRAP, Ui.WRAP, r = 10))
                row.addView(Ui.text(c, i.display, 18f, Ui.TEXT).apply { setLineSpacing(0f, 1.1f) }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
                row.addView(Edit.iconButton(c, Icon.Kind.CLOSE, Ui.DANGER, tr("Retirer")) { removeIngredient(index) },
                    LinearLayout.LayoutParams(Ui.u(Edit.CONTROL), Ui.u(Edit.CONTROL)).apply { leftMargin = Ui.u(Edit.GAP) })
                row.background = Ui.pressable(Ui.round(0, 12f), 12f)
                row.isClickable = true
                row.setOnClickListener { editIngredient(index) }
                ingredientsBox.addView(row, Ui.lp(t = 4))
            }
        }
        if (!placed) ingredientsBox.addView(undoBar(gone!!), undoLp())
    }

    private fun setIngredient(index: Int?, item: Ingredient?) {
        forgetRemoval()
        val before = draft.ingredients
        val groups = draft.ingredients.map { it.items.toMutableList() }.toMutableList()
        val titles = draft.ingredients.map { it.title }.toMutableList()
        if (index == null) {
            if (item == null) return
            if (groups.isEmpty()) { groups.add(mutableListOf()); titles.add("") }
            groups.last().add(item)
        } else {
            val (g, k) = positions().getOrNull(index) ?: return
            if (item == null) {
                groups[g].removeAt(k)
                remember(Removed(null, index, before, g, groups[g].isNotEmpty()))
            } else groups[g][k] = item
        }
        draft = draft.copy(ingredients = groups.indices.filter { groups[it].isNotEmpty() }.map { IngredientGroup(titles[it], groups[it]) })
        dirty = true
        renderIngredients()
    }

    private fun removeIngredient(index: Int) = setIngredient(index, null)

    /** Carte de saisie d'un ingrédient ; « Suivant » enchaîne sur le suivant sans fermer. */
    private fun editIngredient(index: Int?) {
        val current = index?.let { draft.allIngredients.getOrNull(it) }
        val input = Edit.field(c, current?.display.orEmpty(), tr("Ex. : 500 g de farine"))
        input.setSelection(input.text.length)
        if (current == null) input.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_NEXT
        fun commit(): Boolean {
            val item = UserRecipes.ingredient(input.text.toString())
            if (current == null) {
                if (item == null) return false
                setIngredient(null, item)
            } else {
                // Une ligne vidée retire l'ingrédient.
                setIngredient(index, item)
            }
            return true
        }
        input.setOnEditorActionListener { _, action, _ ->
            when (action) {
                EditorInfo.IME_ACTION_NEXT -> { if (commit()) input.setText(""); true }
                EditorInfo.IME_ACTION_DONE -> { commit(); a.closeOverlay(); true }
                else -> false
            }
        }
        val row = Ui.horizontal(c, Gravity.END or Gravity.CENTER_VERTICAL)
        row.addView(Ui.button(c, tr("Annuler"), Ui.Style.GHOST, height = 52, textSize = 17f) { a.closeOverlay() })
        if (current == null) {
            row.addView(Ui.spacer(c, w = 12))
            row.addView(Ui.button(c, tr("Suivant"), Ui.Style.SECONDARY, Icon.Kind.PLUS, height = 52, textSize = 17f) {
                if (commit()) input.setText("")
                a.showKeyboard(input)
            })
        }
        row.addView(Ui.spacer(c, w = 12))
        row.addView(Ui.button(c, tr("OK"), Ui.Style.PRIMARY, Icon.Kind.CHECK, height = 52, textSize = 17f) { commit(); a.closeOverlay() })
        Ui.showInputOverlay(a, if (current == null) tr("Ajouter un ingrédient") else tr("Modifier l'ingrédient"), input) {
            addView(input, Ui.lp(t = 10, b = 14))
            addView(row)
        }
    }

    // ------------------------------------------------------------------ étapes

    private fun renderSteps() {
        stepsBox.removeAllViews()
        val gone = removed?.takeIf { it.step != null }
        if (draft.steps.isEmpty()) {
            stepsBox.addView(Ui.text(c, tr("Aucune étape pour l'instant."), 17f, Ui.TEXT3), Ui.lp(t = 10))
            gone?.let { stepsBox.addView(undoBar(it), undoLp()) }
            return
        }
        val last = draft.steps.size - 1
        for ((i, s) in draft.steps.withIndex()) {
            if (gone != null && gone.index == i) stepsBox.addView(undoBar(gone), undoLp())
            val row = Ui.horizontal(c, Gravity.TOP)
            val num = Ui.text(c, "${i + 1}", 17f, Ui.ACCENT_INK, Ui.MEDIUM).apply { gravity = Gravity.CENTER }
            num.background = Ui.round(Ui.ACCENT_DIM, 18f)
            row.addView(num, LinearLayout.LayoutParams(Ui.u(36), Ui.u(36)).apply { rightMargin = Ui.u(14); topMargin = Ui.u(4) })
            val col = Ui.vertical(c)
            col.addView(Ui.ellipsize(Ui.text(c, s.text.ifBlank { "—" }, 18f, if (s.text.isBlank()) Ui.TEXT3 else Ui.TEXT), 3)
                .apply { setLineSpacing(0f, 1.12f) })
            val chips = Ui.horizontal(c)
            s.weigh?.let { w -> chips.addView(Ui.chip(c, tr("Peser %d g", w.grams), Icon.Kind.SCALE, Ui.TEXT2, Ui.SURFACE2, 15f), Ui.lp(Ui.WRAP, Ui.WRAP, r = 8)) }
            s.machine?.let { m ->
                val ok = m.valid
                chips.addView(Ui.chip(c, m.summary, if (ok) Icon.Kind.POT else Icon.Kind.WARNING,
                    if (ok) Ui.ACCENT_INK else Ui.WARN, if (ok) Ui.ACCENT_DIM else Ui.WARN_DIM, 15f))
            }
            if (chips.childCount > 0) col.addView(chips, Ui.lp(t = 6))
            col.background = Ui.pressable(Ui.round(0, 12f), 12f)
            col.isClickable = true
            col.setOnClickListener { editStep(i) }
            row.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            // Côte à côte et espacées : une étape d'une ligne n'est pas plus haute que les flèches.
            val move = Ui.horizontal(c)
            move.addView(Edit.iconButton(c, Icon.Kind.CHEVRON, Ui.TEXT, tr("Monter"), -90f) { moveStep(i, -1) }.also { Ui.setButtonEnabled(it, i > 0) },
                LinearLayout.LayoutParams(Ui.u(Edit.CONTROL), Ui.u(Edit.CONTROL)))
            move.addView(Edit.iconButton(c, Icon.Kind.CHEVRON, Ui.TEXT, tr("Descendre"), 90f) { moveStep(i, 1) }.also { Ui.setButtonEnabled(it, i < last) },
                LinearLayout.LayoutParams(Ui.u(Edit.CONTROL), Ui.u(Edit.CONTROL)).apply { leftMargin = Ui.u(Edit.GAP) })
            row.addView(move, Ui.lp(Ui.WRAP, Ui.WRAP, l = 10))
            stepsBox.addView(row, Ui.lp(t = 12))
        }
        if (gone != null && gone.index > last) stepsBox.addView(undoBar(gone), undoLp())
    }

    // ------------------------------------------------------------------ annuler une suppression

    private fun remember(r: Removed) {
        removed = r
        view.removeCallbacks(forget)
        view.postDelayed(forget, UNDO_MS)
    }

    /** Une autre modification des lignes : la suppression précédente devient définitive. */
    private fun forgetRemoval() {
        if (removed == null) return
        removed = null
        view.removeCallbacks(forget)
        renderIngredients()
        renderSteps()
    }

    /** Remet la ligne retirée à sa place, avec son contenu ; la recette reste à enregistrer. */
    private fun undo(r: Removed) {
        if (removed !== r) return
        removed = null
        view.removeCallbacks(forget)
        val step = r.step
        if (step == null) {
            draft = draft.copy(ingredients = r.ingredientsBefore)
            renderIngredients()
        } else {
            val list = draft.steps.toMutableList()
            list.add(r.index.coerceIn(0, list.size), step)
            draft = draft.copy(steps = list)
            renderSteps()
        }
        dirty = true
    }

    /** « Ingrédient supprimé · Rétablir », à la place de la ligne retirée. */
    private fun undoBar(r: Removed): View {
        val bar = Ui.horizontal(c)
        bar.background = Ui.round(Ui.SURFACE3, 28f, Ui.STROKE, 1f)
        bar.setPadding(Ui.u(22), 0, Ui.u(4), 0)
        bar.minimumHeight = Ui.u(Edit.CONTROL)
        bar.addView(Ui.text(c, if (r.step == null) tr("Ingrédient supprimé") else tr("Étape supprimée"), 17f, Ui.TEXT),
            Ui.lp(Ui.WRAP, Ui.WRAP, r = 8))
        // « Rétablir » et non « Annuler » : ce dernier est déjà traduit par « Cancel », « Abbrechen »…
        val undo = Ui.text(c, tr("Rétablir"), 18f, Ui.ACCENT_INK, Ui.MEDIUM).apply {
            gravity = Gravity.CENTER
            setPadding(Ui.u(18), 0, Ui.u(18), 0)
            background = Ui.pressable(Ui.round(0, 24f), 24f)
            isClickable = true
            setOnClickListener { undo(r) }
        }
        bar.addView(undo, LinearLayout.LayoutParams(Ui.WRAP, Ui.u(Edit.CONTROL)))
        return bar
    }

    private fun undoLp() = Ui.lp(Ui.WRAP, Ui.WRAP, t = 8, b = 4).apply { gravity = Gravity.CENTER_HORIZONTAL }

    private fun moveStep(i: Int, dir: Int) {
        val j = i + dir
        if (j !in draft.steps.indices) return
        forgetRemoval()
        val list = draft.steps.toMutableList()
        val s = list.removeAt(i)
        list.add(j, s)
        draft = draft.copy(steps = list)
        dirty = true
        renderSteps()
    }

    /** [index] -1 : nouvelle étape, ajoutée à la fin. */
    private fun editStep(index: Int) {
        a.hideKeyboard()
        val step = draft.steps.getOrNull(index) ?: Step("")
        a.push(StepEditScreen(a, step, if (index < 0) draft.steps.size + 1 else index + 1, isNew = index < 0) { result ->
            forgetRemoval()
            val list = draft.steps.toMutableList()
            when {
                result == null -> if (index >= 0) remember(Removed(list.removeAt(index), index, draft.ingredients, -1, false))
                index < 0 -> list += result
                else -> list[index] = result
            }
            draft = draft.copy(steps = list)
            dirty = true
            renderSteps()
        })
    }

    // ------------------------------------------------------------------ enregistrer, supprimer, quitter

    private fun save() {
        a.hideKeyboard()
        val r = draft.copy(title = draft.title.trim().replace(Regex("\\s+"), " "))
        // Les limites de l'éditeur (communes avec le téléphone) ; ce qui n'a pas changé n'est pas rejugé.
        RecipeRules.check(r, start)?.let { a.toast(it.message, Ui.WARN); return }
        // Le nombre de personnes vient d'être choisi ici : la fiche s'ouvre à ce nombre.
        val adj = a.app.recipes.adjustmentsOf(r.id)
        if (adj.servings != 0) a.app.recipes.setAdjustments(r.id, adj.copy(servings = 0))
        a.app.recipes.saveUser(r)
        dirty = false
        a.toast(tr("Recette enregistrée dans Mes recettes"), Ui.OK)
        a.back()
        val saved = a.app.recipes.get(r.id) ?: r
        // Retour sur la fiche de cette recette : elle est remplacée par la nouvelle version.
        val page = a.current as? RecipeScreen
        if (page != null && page.recipe.id == r.id) a.replace(RecipeScreen(a, saved)) else a.push(RecipeScreen(a, saved))
        // Compte toqueapp.org relié : mise à jour en ligne, ou proposer de la publier.
        SitePublish.afterSave(a, saved)
    }

    private fun delete() {
        val name = draft.title.ifBlank { tr("Sans titre") }
        a.confirm(tr("Supprimer la recette"), if (a.app.site.isOnline(draft.id))
            tr("« %s » sera supprimée de ce robot, avec sa note et ses corrections. Elle reste sur toqueapp.org : supprimez-la depuis le site si besoin.", name)
            else tr("« %s » sera supprimée de ce robot, avec sa note et ses corrections.", name),
            tr("Supprimer"), danger = true, icon = Icon.Kind.TRASH) {
            a.app.recipes.deleteUser(draft.id)
            dirty = false
            a.toast(tr("Recette supprimée"))
            a.back()
            if ((a.current as? RecipeScreen)?.recipe?.id == draft.id) a.back()
        }
    }

    override fun canLeave(proceed: () -> Unit): Boolean {
        if (!dirty) return true
        a.confirm(tr("Quitter sans enregistrer ?"), tr("Les modifications de cette recette seront perdues."), tr("Quitter"), tr("Rester"), danger = true) {
            dirty = false
            proceed()
        }
        return false
    }
}

/**
 * Une étape : le texte, la quantité à peser et le réglage du robot (aucun, manuel, pétrir,
 * vapeur, rissoler, turbo). [onDone] reçoit l'étape, ou null pour la supprimer.
 *
 * [settingOnly] : seul le réglage du robot se change, le texte se lit (réglage du propriétaire sur une
 * recette reçue, voir OwnStepSettings) ; [onReset], s'il est donné, ramène l'étape au réglage de la recette.
 */
class StepEditScreen(
    a: MainActivity,
    private val start: Step,
    number: Int,
    private val isNew: Boolean,
    private val settingOnly: Boolean = false,
    private val onReset: (() -> Unit)? = null,
    private val onDone: (Step?) -> Unit,
) : Screen(a) {
    override val title = tr("Étape %d", number)
    private var text = start.text
    private var grams = start.weigh?.grams ?: 0
    private var machine: StepMachine? = start.machine
    private var finished = false
    private val settingBox by lazy { Ui.vertical(c) }
    private var compact: Edit.CompactLayout? = null

    override fun build(): View {
        val root = Ui.horizontal(c, Gravity.TOP)
        root.setPadding(Ui.u(24), Ui.u(6), Ui.u(24), Ui.u(18))

        val left = if (settingOnly) settingOnlyLeft() else editLeft(root)
        root.addView(left, LinearLayout.LayoutParams(0, Ui.MATCH, 0.5f).apply { rightMargin = Ui.u(24) })

        val right = Ui.vertical(c)
        right.background = Ui.round(Ui.SURFACE, 24f)
        right.setPadding(Ui.u(22), Ui.u(16), Ui.u(22), Ui.u(18))
        right.addView(Edit.label(c, tr("Réglage du robot")))
        renderSetting()
        val scroll = Ui.scroll(c, settingBox)
        settingScroll = scroll
        right.addView(scroll, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f).apply { topMargin = Ui.u(10) })
        root.addView(right, LinearLayout.LayoutParams(0, Ui.MATCH, 0.5f))
        return root
    }

    private var settingScroll: android.widget.ScrollView? = null

    /** Le texte à lire (il vient de la recette et ne se change pas ici), puis « réglage de la recette » et OK. */
    private fun settingOnlyLeft(): LinearLayout {
        val left = Ui.vertical(c)
        left.addView(Edit.label(c, tr("Ce qu'il faut faire")))
        val body = Ui.vertical(c)
        body.addView(Ui.text(c, start.text.ifBlank { "—" }, 19f, Ui.TEXT).apply { setLineSpacing(0f, 1.15f) })
        // Un réglage lu dans le texte, ou venu d'un téléphone, arrive pré-rempli : l'enregistrer, c'est l'avoir vérifié.
        if (start.needsReview && start.machine != null)
            body.addView(Ui.text(c, if (start.reviewAlone) tr("Réglage saisi sur le téléphone : vérifiez-le avant de l'enregistrer.")
                else tr("Réglage lu dans le texte de l'étape : vérifiez-le avant de l'enregistrer."), 16f, Ui.WARN)
                .apply { setLineSpacing(0f, 1.15f) }, Ui.lp(t = 12))
        body.addView(Ui.text(c, tr("Votre réglage reste sur ce robot, même après une synchronisation. Si le texte de cette étape change à la source, il ne s'applique plus."),
            16f, Ui.TEXT2).apply { setLineSpacing(0f, 1.15f) }, Ui.lp(t = 12))
        left.addView(Ui.scroll(c, body), LinearLayout.LayoutParams(Ui.MATCH, 0, 1f).apply { topMargin = Ui.u(8) })
        val actions = Ui.horizontal(c)
        onReset?.let { reset ->
            actions.addView(Ui.button(c, tr("Réglage de la recette"), Ui.Style.GHOST, Icon.Kind.CLOSE, height = 58, textSize = 17f) {
                finished = true
                a.back()
                reset()
            }, Ui.lp(Ui.WRAP, Ui.WRAP, r = 12))
        }
        actions.addView(Ui.button(c, tr("OK"), Ui.Style.PRIMARY, Icon.Kind.CHECK, height = 58, textSize = 19f) { done() },
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        left.addView(actions, Ui.lp(t = 10))
        return left
    }

    /**
     * Le texte de l'étape, la pesée et les boutons. [root] : l'écran entier, que [Edit.CompactLayout] resserre
     * au-dessus du clavier (#116) ; la colonne défile, ses boutons restent en bas.
     */
    private fun editLeft(root: LinearLayout): LinearLayout {
        val left = Ui.vertical(c)
        val form = Ui.vertical(c)
        form.addView(Edit.label(c, tr("Ce qu'il faut faire")))
        val input = Edit.field(c, text, tr("Ex. : Ajouter les oignons et mixer."), lines = 3, size = 20f).apply {
            setPadding(Ui.u(16), Ui.u(10), Ui.u(16), Ui.u(10))
        }
        Edit.onChange(input) { text = it }
        form.addView(input, Ui.lp(Ui.MATCH, Ui.WRAP, t = 6))
        form.addView(Edit.label(c, tr("À peser (facultatif)")), Ui.lp(t = 18))
        val weighRow = Ui.horizontal(c)
        val weigh = Edit.field(c, if (grams > 0) grams.toString() else "", "0", number = true)
        Edit.onChange(weigh) { grams = it.trim().toIntOrNull() ?: 0 }
        weigh.setOnEditorActionListener { _, _, _ -> a.hideKeyboard(); true }
        weighRow.addView(weigh, LinearLayout.LayoutParams(Ui.u(150), Ui.WRAP))
        weighRow.addView(Ui.text(c, "g", 20f, Ui.TEXT2), Ui.lp(Ui.WRAP, Ui.WRAP, l = 10))
        form.addView(weighRow, Ui.lp(t = 6))
        form.addView(Ui.text(c, tr("La balance s'affiche à cette étape et sonne une fois le poids atteint."), 16f, Ui.TEXT2)
            .apply { setLineSpacing(0f, 1.15f) }, Ui.lp(t = 6, b = 6))
        left.addView(Ui.scroll(c, form), LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        val actions = Ui.horizontal(c)
        val deleteBtn = if (isNew) null else Ui.button(c, tr("Supprimer l'étape"), Ui.Style.GHOST, Icon.Kind.TRASH, height = 58, textSize = 17f) {
            finished = true
            a.back()
            onDone(null)
        }.also { actions.addView(it, Ui.lp(Ui.WRAP, Ui.WRAP, r = 12)) }
        val okBtn = Ui.button(c, tr("OK"), Ui.Style.PRIMARY, Icon.Kind.CHECK, height = 58, textSize = 19f) { done() }
        actions.addView(okBtn, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        left.addView(actions, Ui.lp(t = 8))
        compact = Edit.CompactLayout(root, actions, 58, 8, okBtn, deleteBtn)
        return left
    }

    override fun onKeyboard(visible: Boolean) {
        compact?.update(visible, MachineBar.shownFor(a.snapshot))
    }

    override fun onSnapshot(s: Snapshot) {
        compact?.updateBar(MachineBar.shownFor(s))
    }

    private fun program(p: StepProgram?) {
        a.hideKeyboard()
        val m = machine
        // Réglage de départ de chaque genre : le même que le robot annonce au téléphone (StepSettings).
        machine = when (p) {
            null -> null
            m?.program -> m
            else -> StepSettings.default(p)
        }
        renderSetting()
        if (p == StepProgram.MANUAL && m?.program != StepProgram.MANUAL) openManual()
    }

    private fun openManual() {
        a.push(ManualScreen(a, machine) { picked -> machine = picked; renderSetting() })
    }

    private fun renderSetting() {
        val box = settingBox
        box.removeAllViews()
        val m = machine
        // Seulement ce que le robot choisi sait faire (le Smart a ses programmes en plus).
        val caps = RobotProfiles.active.capabilities
        val choices = listOf<Pair<StepProgram?, String>>(null to tr("Aucun")) +
            StepProgram.values().filter { caps.has(it.feature) || it == m?.program }.map { it to it.label }
        for (row in choices.chunked(3)) {
            val line = Ui.horizontal(c)
            // 48 de haut au moins : au doigt (la puce commune en fait 40).
            for ((p, label) in row) line.addView(Ui.toggleChip(c, label, m?.program == p) { program(p) }.apply {
                minHeight = Ui.u(48)
                gravity = Gravity.CENTER
            }, Ui.lp(Ui.WRAP, Ui.WRAP, r = 8))
            box.addView(line, Ui.lp(b = 8))
        }
        if (m == null) {
            box.addView(Ui.text(c, tr("Étape sans le robot : couper, verser, réserver…"), 17f, Ui.TEXT3).apply { setLineSpacing(0f, 1.1f) },
                Ui.lp(t = 10))
        } else when (m.program) {
            StepProgram.MANUAL -> {
                box.addView(Ui.text(c, m.summary, 22f, Ui.ACCENT_INK, Ui.MEDIUM), Ui.lp(t = 10))
                box.addView(Ui.button(c, tr("Régler durée, température et vitesse"), Ui.Style.SECONDARY, Icon.Kind.POT, height = 56, textSize = 17f) {
                    openManual()
                }, Ui.lp(Ui.WRAP, Ui.WRAP, t = 12))
            }
            StepProgram.TURBO -> {
                box.addView(Edit.label(c, tr("Impulsions")), Ui.lp(t = 10))
                box.addView(Edit.stepper(c, "× ${m.pulses}", m.pulses > 1, m.pulses < 10,
                    { set(m.copy(pulses = m.pulses - 1)) }, { set(m.copy(pulses = m.pulses + 1)) }), Ui.lp(Ui.WRAP, Ui.WRAP, t = 6))
            }
            StepProgram.KNEAD, StepProgram.STEAM, StepProgram.TOAST -> {
                // Bornes et pas de l'éditeur, les mêmes que le robot annonce au téléphone (StepSettings).
                val kind = StepSettings.kind(m.program)
                val max = kind.maxSeconds
                val step = kind.secondsStep
                box.addView(Edit.label(c, tr("Durée")), Ui.lp(t = 10))
                box.addView(Edit.stepper(c, Ui.clock(m.seconds * 1000L), m.seconds > step, m.seconds < max,
                    { set(m.copy(seconds = (m.seconds - step).coerceAtLeast(step))) },
                    { set(m.copy(seconds = (m.seconds + step).coerceAtMost(max))) }), Ui.lp(Ui.WRAP, Ui.WRAP, t = 6))
                box.addView(Ui.text(c, StepSettings.hint(m.program), 16f, Ui.TEXT2).apply { setLineSpacing(0f, 1.15f) }, Ui.lp(t = 10))
            }
            StepProgram.MIXER, StepProgram.SMOOTHIE, StepProgram.SOUS_VIDE, StepProgram.SLOW_COOK, StepProgram.FERMENT -> {
                // Bornes de l'appli d'origine du Smart pour ce programme.
                val sp = StepSettings.smartProgram(m.program)!!
                val step = StepSettings.kind(m.program).secondsStep
                box.addView(Edit.label(c, tr("Durée")), Ui.lp(t = 10))
                box.addView(Edit.stepper(c, Ui.clock(m.seconds * 1000L), m.seconds - step >= sp.minS, m.seconds + step <= sp.maxS,
                    { set(m.copy(seconds = (m.seconds - step).coerceAtLeast(sp.minS))) },
                    { set(m.copy(seconds = (m.seconds + step).coerceAtMost(sp.maxS))) }), Ui.lp(Ui.WRAP, Ui.WRAP, t = 6))
                if (m.program.heated) {
                    box.addView(Edit.label(c, tr("Température")), Ui.lp(t = 10))
                    box.addView(Edit.stepper(c, "${m.tempC} °C", m.tempC > sp.minCelsius, m.tempC < sp.maxCelsius,
                        { set(m.copy(tempC = (m.tempC - 1).coerceAtLeast(sp.minCelsius))) },
                        { set(m.copy(tempC = (m.tempC + 1).coerceAtMost(sp.maxCelsius))) }), Ui.lp(Ui.WRAP, Ui.WRAP, t = 6))
                }
                box.addView(Ui.text(c, StepSettings.hint(m.program), 16f, Ui.TEXT2)
                    .apply { setLineSpacing(0f, 1.15f) }, Ui.lp(t = 10))
            }
        }
        m?.violations()?.firstOrNull()?.let { v -> box.addView(Ui.text(c, v.message, 16f, Ui.WARN), Ui.lp(t = 10)) }
    }

    private fun set(m: StepMachine) {
        machine = m
        renderSetting()
    }

    private fun result(): Step {
        val g = grams.coerceIn(0, RecipeAdjustments.MAX_GRAMS)
        return Step(text.trim(), machine, if (g > 0) Weigh("", g) else null, needsReview = false)
    }

    private fun done() {
        a.hideKeyboard()
        if (settingOnly) {
            // Texte et pesée de la recette, tels quels ; le réglage passe par la même règle qu'une étape perso.
            val s = start.copy(machine = machine, needsReview = false, reviewAlone = false)
            RecipeRules.step(s)?.let { a.toast(it.message, Ui.WARN); return }
            finished = true
            a.back()
            onDone(s)
            return
        }
        // L'étape telle que saisie (poids non borné), jugée par les limites communes avec le téléphone.
        RecipeRules.step(Step(text.trim(), machine, if (grams > 0) Weigh("", grams) else null))?.let { a.toast(it.message, Ui.WARN); return }
        val s = result()
        finished = true
        a.back()
        onDone(s)
    }

    /**
     * Réglage seul : la molette fait défiler les réglages (la liste des programmes du Smart peut dépasser).
     * Ailleurs, rien ne change : dans le texte de l'étape, ses crans déplacent le curseur.
     */
    override fun onKnob(delta: Int): Boolean {
        if (!settingOnly) return false
        val sc = settingScroll ?: return false
        sc.smoothScrollBy(0, delta * Ui.u(120))
        return true
    }

    override fun canLeave(proceed: () -> Unit): Boolean {
        if (finished) return true
        val unchanged = text.trim() == start.text.trim() && machine == start.machine && grams == (start.weigh?.grams ?: 0)
        if (unchanged) return true
        a.confirm(tr("Abandonner l'étape ?"), tr("Les modifications de cette étape seront perdues."), tr("Abandonner"), tr("Rester"), danger = true) {
            finished = true
            proceed()
        }
        return false
    }
}
