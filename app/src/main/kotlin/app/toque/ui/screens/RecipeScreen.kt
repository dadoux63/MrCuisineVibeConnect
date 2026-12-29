package app.toque.ui.screens

import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.toque.ai.AiImages
import app.toque.ai.AiSettings
import app.toque.companion.RobotCompanion
import app.toque.core.ai.AiRecipes
import app.toque.core.companion.WaitingEnd
import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.core.recipes.McOnline
import app.toque.core.recipes.QuantityLinks
import app.toque.core.recipes.Ingredient
import app.toque.core.recipes.OwnStepSetting
import app.toque.core.recipes.OwnStepSettings
import app.toque.core.recipes.Portions
import app.toque.core.recipes.Recipe
import app.toque.core.recipes.RecipeAdjustments
import app.toque.core.recipes.RecipeSource
import app.toque.core.recipes.UserRecipes
import app.toque.core.recipes.Step
import app.toque.core.recipes.Weigh
import app.toque.core.recipes.adjusted
import app.toque.core.recipes.corrected
import app.toque.core.recipes.unlistedWeighings
import app.toque.recipes.Reviews
import app.toque.ui.Icon
import app.toque.ui.ImageLoader
import app.toque.ui.MainActivity
import app.toque.ui.PlanCard
import app.toque.ui.Screen
import app.toque.ui.Ui

/**
 * Fiche recette : photo, nombre de personnes, note et « Cuisiner » à gauche (sans défilement) ;
 * à droite, les onglets Ingrédients, Étapes et Avis.
 * Une quantité se corrige en la touchant dans la liste d'ingrédients et les étapes qui
 * l'utilisent suivent ; la note et les corrections sont à l'utilisateur et restent en place quand le catalogue est synchronisé.
 */
class RecipeScreen(a: MainActivity, val recipe: Recipe, private var requestedServings: Int = 0) : Screen(a) {
    override val title = recipe.title
    private lateinit var favIcon: Icon
    private lateinit var favLabel: TextView
    private var adjustments = a.app.recipes.adjustmentsOf(recipe.id)
    /** La recette telle qu'elle est affichée et cuisinée : celle de la source + les corrections + le nombre de personnes. */
    private var shown = recipe.adjusted(adjustments)
    /** Les corrections seules, au nombre de personnes de la recette : c'est là qu'elles s'enregistrent. */
    private var base = recipe.corrected(adjustments)
    /** Quantités affichées / quantités de la recette (1 : nombre de personnes de la recette). */
    private val factor: Double get() = if (recipe.servings > 0 && shown.servings > 0) shown.servings.toDouble() / recipe.servings else 1.0
    private val ingredientsBox by lazy { Ui.vertical(c) }
    private val stepsList by lazy { Ui.vertical(c) }

    override fun build(): View {
        val root = Ui.horizontal(c, Gravity.TOP)
        root.setPadding(Ui.u(24), Ui.u(6), Ui.u(24), Ui.u(18))

        // ---- colonne gauche : rien n'y défile, la photo prend la hauteur qui reste.
        val left = Ui.vertical(c)
        val header = FrameLayout(c)
        header.background = Ui.gradient(Ui.placeholderColors(recipe.title), 24f)
        header.addView(Ui.text(c, Ui.initials(recipe.title), 70f, 0x44FFFFFF, Ui.THIN), Ui.flp(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
        val img = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        header.addView(img, Ui.flp())
        header.clipToOutline = true
        header.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) =
                outline.setRoundRect(0, 0, view.width, view.height, Ui.uf(24f))
        }
        ImageLoader.load(img, a.app.recipes.imageFile(recipe.image), Ui.u(420))
        // Toucher la photo l'affiche en grand ; toucher n'importe où la referme.
        val photoFile = a.app.recipes.imageFile(recipe.image)
        if (photoFile != null && photoFile.exists()) header.setOnClickListener { showPhoto(photoFile) }
        // Recette IA : toucher la case sans photo en demande une ; un appui long sur la photo en demande une autre.
        if (recipe.aiAssisted && UserRecipes.isUser(recipe.id)) {
            if (photoFile == null) header.setOnClickListener { askImage(replace = false) }
            else header.setOnLongClickListener { askImage(replace = true); true }
            header.addView(imageBadge, Ui.flp(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = Ui.u(10) })
            refreshImageBadge()
        }
        header.addView(receivedBadge, Ui.flp(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.START).apply {
            leftMargin = Ui.u(10); topMargin = Ui.u(10)
        })
        refreshReceived()
        left.addView(header, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))

        val meta = Ui.horizontal(c)
        if (recipe.totalMinutes > 0) meta.addView(Ui.chip(c, "${recipe.totalMinutes} min", Icon.Kind.CLOCK), Ui.lp(Ui.WRAP, Ui.WRAP, r = 8))
        // Le nombre de personnes se règle sur la ligne « Pour », plus bas.
        if (recipe.servings > 0) servingsChip = Ui.chip(c, "", Icon.Kind.PEOPLE).also { meta.addView(it, Ui.lp(Ui.WRAP, Ui.WRAP, r = 8)) }
        meta.addView(Ui.chip(c, when (recipe.difficulty) { 1 -> tr("Facile"); 2 -> tr("Moyen"); else -> tr("Difficile") }, Icon.Kind.STAR))
        left.addView(meta, Ui.lp(t = 12))

        // Auteur et note du site.
        val byline = ArrayList<String>()
        val community = recipe.source == RecipeSource.COMMUNITY
        if (recipe.source == RecipeSource.USER) byline += tr("Ma recette")
        else if (recipe.source == RecipeSource.MEALIE) byline += tr("Depuis Mealie")
        else if (recipe.source == RecipeSource.TANDOOR) byline += tr("Depuis Tandoor")
        else if (recipe.source == RecipeSource.LIDL_COMMUNITY) {
            byline += tr("Communauté Lidl")
            if (recipe.author.isNotBlank()) byline += tr("Par %s", authorName(recipe.author))
        }
        else if (community) byline += if (recipe.author.isNotBlank()) tr("Communauté toqueapp.org · par %s", recipe.author) else tr("Communauté toqueapp.org")
        else if (recipe.author.isNotBlank()) byline += tr("Par %s", authorName(recipe.author))
        if (recipe.aiAssisted) byline += tr("Générée par IA")
        // Recette de la communauté : sa langue seulement si ce n'est pas celle de l'interface.
        if (recipe.language.isNotBlank() && !(community && recipe.language.substringBefore('-') == I18n.code.substringBefore('-')))
            byline += tr("Recette en %s", java.util.Locale.forLanguageTag(recipe.language).getDisplayLanguage(I18n.locale))
        if (recipe.ratingCount > 0) byline += "★ " + tr("%s/5 · %d notes", rating(recipe.rating), recipe.ratingCount)
        // Une ligne chacun : sur une seule, la note était coupée (« 124… ») dès que l'auteur est long.
        byline.forEachIndexed { i, line ->
            left.addView(Ui.ellipsize(Ui.text(c, line, 16f, Ui.TEXT2)), Ui.lp(t = if (i == 0) 10 else 2))
        }
        // Recette perso, compte toqueapp.org relié : où elle en est sur le site ; toucher pour choisir.
        if (recipe.source == RecipeSource.USER && !recipe.aiAssisted) SitePublish.status(a, recipe)?.let { line ->
            val t = Ui.ellipsize(Ui.text(c, line, 16f, Ui.ACCENT_INK))
            t.setPadding(0, Ui.u(6), 0, Ui.u(6))
            t.isClickable = true
            t.setOnClickListener { SitePublish.ask(a, recipe) { t.text = SitePublish.status(a, recipe) ?: "" } }
            left.addView(t, Ui.lp(t = 2))
        }

        val actions = Ui.horizontal(c)
        actions.addView(Ui.button(c, tr("Cuisiner"), Ui.Style.PRIMARY, Icon.Kind.PLAY, height = 66, textSize = 22f) {
            cook()
        }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = Ui.u(12) })
        val fav = Ui.button(c, "", Ui.Style.SECONDARY, Icon.Kind.STAR, height = 66) { toggleFavorite() }
        favIcon = fav.getChildAt(0) as Icon
        favLabel = Ui.text(c, "", 18f, Ui.TEXT, Ui.MEDIUM)
        fav.addView(favLabel, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = Ui.u(8) })
        // Recette perso : la modifier. Recette Lidl : en faire sa version, modifiable.
        val mine = recipe.source == RecipeSource.USER
        val edit = Ui.button(c, "", Ui.Style.SECONDARY, Icon.Kind.EDIT, height = 66) { if (mine) editMine() else makeMyVersion() }
        edit.contentDescription = if (mine) tr("Modifier la recette") else tr("Ma version")
        actions.addView(edit, Ui.lp(Ui.WRAP, Ui.WRAP, r = 12))
        actions.addView(fav)
        left.addView(actions, Ui.lp(t = 14))

        // « Pour » et le nombre de personnes, puis la note : remplis par renderIngredients().
        if (recipe.servings > 0) left.addView(servingsRow, Ui.lp(t = 12))
        left.addView(noteBox)
        root.addView(left, LinearLayout.LayoutParams(0, Ui.MATCH, 0.42f).apply { rightMargin = Ui.u(24) })

        // ---- colonne droite : onglets Ingrédients, Étapes, Avis ; seul le contenu de l'onglet défile.
        val card = Ui.vertical(c)
        card.background = Ui.round(Ui.SURFACE, 24f)
        card.setPadding(Ui.u(22), Ui.u(10), Ui.u(22), Ui.u(18))
        val tabsRow = Ui.horizontal(c)
        tabsRow.setPadding(0, Ui.u(8), 0, Ui.u(12))
        val paneBox = FrameLayout(c)
        fun addTab(t: Tab, label: String, count: Int, content: View) {
            val pane = Ui.scroll(c, content)
            paneBox.addView(pane, Ui.flp())
            val v = tabView(label, count) { selectTab(t) }
            tabsRow.addView(v.row, Ui.lp(Ui.WRAP, Ui.WRAP, l = if (tabsRow.childCount > 0) 10 else 0))
            tabs[t] = v
            panes[t] = pane
        }
        renderIngredients()
        renderSteps()
        addTab(Tab.INGREDIENTS, tr("Ingrédients"), recipe.allIngredients.size, ingredientsBox)
        addTab(Tab.STEPS, tr("Étapes"), recipe.steps.size, stepsList)
        reviewsApiId = McOnline.apiIdOf(recipe.id)
        if (reviewsApiId != null) {
            reviewsBox.addView(section(if (recipe.ratingCount > 0)
                tr("Avis · %s/5 (%d notes)", rating(recipe.rating), recipe.ratingCount) else tr("Avis")))
            reviewsBox.addView(reviewsState, Ui.lp(t = 10))
            addTab(Tab.REVIEWS, tr("Avis"), recipe.ratingCount, reviewsBox)
        }
        // Au bout de la ligne des onglets : poser la recette sur un jour, ou prendre ses ingrédients dans la liste de courses.
        tabsRow.addView(Ui.spacer(c, weight = 1f), LinearLayout.LayoutParams(0, 1, 1f))
        val plan = FrameLayout(c)
        plan.addView(Icon(c, Icon.Kind.CALENDAR, Ui.TEXT), Ui.flp(Ui.u(24), Ui.u(24), Gravity.CENTER))
        plan.background = Ui.pressable(Ui.round(Ui.SURFACE2, 24f, Ui.STROKE, 1f), 24f)
        plan.contentDescription = tr("Planifier")
        plan.isClickable = true
        plan.setOnClickListener { PlanCard.show(a, recipe) }
        tabsRow.addView(plan, LinearLayout.LayoutParams(Ui.u(48), Ui.u(48)))
        card.addView(tabsRow)
        card.addView(paneBox, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        // Assistant IA prêt (cloud activé, clé enregistrée) seulement : sinon la fiche reste celle d'avant.
        // Changer la recette en le disant (si la voix est prête aussi) ou en l'écrivant.
        val ai = AiSettings(c)
        if (ai.textReady) {
            val change = Ui.horizontal(c)
            if (ai.speechReady) change.addView(Ui.button(c, tr("Modifier par la voix"), Ui.Style.GHOST, Icon.Kind.MIC, height = 52, textSize = 17f, padH = 12) {
                val original = shown
                a.push(VoiceSearchScreen(a, tr("Modifier par la voix"), tr("Dites ce qu'il faut changer dans la recette.")) { text -> a.replace(AiRequestScreen(a, text, original = original, target = aiTarget())) })
            }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = Ui.u(8) })
            change.addView(Ui.button(c, tr("Modifier par le texte"), Ui.Style.GHOST, Icon.Kind.EDIT, height = 52, textSize = 17f, padH = 12) {
                a.push(AiRequestScreen(a, "", original = shown, target = aiTarget()))
            }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            card.addView(change, Ui.lp(t = 8))
        }
        root.addView(card, LinearLayout.LayoutParams(0, Ui.MATCH, 0.58f))
        // Sans liste d'ingrédients (ni pesée hors liste), la fiche s'ouvre sur les étapes.
        selectTab(if (recipe.ingredients.isEmpty() && recipe.unlistedWeighings().isEmpty()) Tab.STEPS else tab)
        refreshFavorite()
        return root
    }

    // ------------------------------------------------------------------ onglets

    private enum class Tab { INGREDIENTS, STEPS, REVIEWS }
    private class TabView(val row: LinearLayout, val label: TextView, val count: TextView?)

    /** Onglet ouvert ; il reste le même tant que l'écran vit (chaque onglet garde aussi sa position). */
    private var tab = Tab.INGREDIENTS
    private val tabs = LinkedHashMap<Tab, TabView>()
    private val panes = LinkedHashMap<Tab, android.widget.ScrollView>()
    private var reviewsApiId: Long? = null
    private var reviewsStarted = false
    /** Texte sur fond accent, comme les boutons et puces choisis (Ui.button, Ui.toggleChip). */
    private val onAccent get() = Ui.ON_ACCENT

    /** Onglet à la façon des puces de choix, en 48 de haut ; [count] en plus clair (0 : rien). */
    private fun tabView(label: String, count: Int, onClick: () -> Unit): TabView {
        val row = Ui.horizontal(c, Gravity.CENTER)
        row.minimumHeight = Ui.u(48)
        row.setPadding(Ui.u(22), 0, Ui.u(22), 0)
        val l = Ui.text(c, label, 17f, Ui.TEXT, Ui.MEDIUM).apply { setSingleLine() }
        row.addView(l)
        val n = if (count > 0) Ui.text(c, count.toString(), 15f, Ui.TEXT2).apply { setSingleLine() } else null
        if (n != null) row.addView(n, Ui.lp(Ui.WRAP, Ui.WRAP, l = 8))
        row.isClickable = true
        row.setOnClickListener { onClick() }
        return TabView(row, l, n)
    }

    private fun selectTab(t: Tab) {
        if (t !in tabs) return
        tab = t
        for ((k, v) in tabs) {
            val on = k == t
            v.row.background = Ui.pressable(if (on) Ui.round(Ui.ACCENT, 24f) else Ui.round(Ui.SURFACE2, 24f, Ui.STROKE, 1f), 24f)
            v.label.setTextColor(if (on) onAccent else Ui.TEXT)
            v.count?.setTextColor(if (on) (onAccent and 0x00FFFFFF) or (0xB3 shl 24) else Ui.TEXT2)
            v.row.isSelected = on
        }
        for ((k, p) in panes) p.visibility = if (k == t) View.VISIBLE else View.GONE
        // Avis : lus à la première ouverture de l'onglet.
        if (t == Tab.REVIEWS && !reviewsStarted) {
            reviewsStarted = true
            reviewsApiId?.let { loadReviews(it, 1) }
        }
    }

    // ------------------------------------------------------------------ note et quantités adaptées

    private var servingsChip: LinearLayout? = null
    /** « Pour » et le réglage du nombre de personnes, à gauche. */
    private val servingsRow by lazy { Ui.horizontal(c) }
    /** « Ma note » : le bouton d'ajout ou la note coupée à deux lignes, à gauche. */
    private val noteBox by lazy { Ui.vertical(c) }

    private fun renderIngredients() {
        val ing = ingredientsBox
        ing.removeAllViews()
        servingsChip?.let { chip ->
            val changed = shown.servings != recipe.servings
            Ui.chipText(chip).text = people(shown.servings)
            Ui.chipText(chip).setTextColor(if (changed) Ui.ACCENT_INK else Ui.TEXT2)
            (chip.getChildAt(0) as Icon).color = if (changed) Ui.ACCENT_INK else Ui.TEXT2
            chip.background = Ui.round(if (changed) Ui.ACCENT_DIM else Ui.SURFACE2, 40f)
        }
        renderServings()
        renderNote()
        if (recipe.servings > 0 && shown.servings != recipe.servings) ing.addView(servingsNotice(), Ui.lp(b = 8))
        if (shown.allIngredients.any { it.qty.isNotBlank() } || shown.steps.any { it.weigh != null }) {
            ing.addView(Ui.text(c, tr("Touchez une quantité pour l'adapter : les étapes suivent."), 16f, Ui.TEXT2), Ui.lp(t = 4))
        }
        var index = 0
        for (g in shown.ingredients) {
            if (g.title.isNotBlank()) ing.addView(Ui.text(c, g.title, 17f, Ui.ACCENT_INK, Ui.MEDIUM), Ui.lp(t = 12, b = 2))
            for (i in g.items) {
                val k = index++
                val original = if (i.originalQty.isNotBlank()) quantity(i.originalQty, i.unit) else null
                ing.addView(ingredientRow(i.display, original, if (i.qty.isNotBlank()) ({ editQuantity(i, k) }) else null), Ui.lp(t = 4))
            }
        }
        if (shown.ingredients.isEmpty()) ing.addView(Ui.text(c, tr("Pas de liste d'ingrédients."), 17f, Ui.TEXT3), Ui.lp(t = 8))
        // Quantités pesées dans les étapes mais absentes de la liste (souvent l'eau).
        val unlisted = recipe.unlistedWeighings().mapNotNull { (si, name) -> shown.steps.getOrNull(si)?.weigh?.let { Triple(si, name, it) } }
        if (unlisted.isNotEmpty()) {
            ing.addView(Ui.text(c, tr("Aussi dans les étapes"), 17f, Ui.ACCENT_INK, Ui.MEDIUM), Ui.lp(t = 14, b = 2))
            for ((si, name, w) in unlisted) {
                val original = if (w.originalGrams > 0) "${w.originalGrams} g" else null
                ing.addView(ingredientRow("${w.grams} g $name", original) { editWeigh(si, name, w) }, Ui.lp(t = 4))
            }
        }
    }

    private fun renderServings() {
        if (recipe.servings <= 0) return
        servingsRow.removeAllViews()
        servingsRow.addView(section(tr("Pour")).apply { setPadding(0, 0, 0, 0) }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        servingsRow.addView(servingsStepper())
    }

    private fun renderNote() {
        noteBox.removeAllViews()
        noteBox.addView(section(tr("Ma note")))
        if (adjustments.note.isBlank()) {
            noteBox.addView(Ui.button(c, tr("Ajouter une note"), Ui.Style.GHOST, Icon.Kind.PLUS, height = 46, textSize = 16f) { editNote() },
                Ui.lp(Ui.WRAP, Ui.WRAP, t = 8))
        } else {
            // Deux lignes au plus : un appui ouvre la note entière dans l'éditeur.
            val note = Ui.ellipsize(Ui.text(c, adjustments.note, 16f, Ui.TEXT).apply { setLineSpacing(0f, 1.15f) }, 2)
            note.background = Ui.pressable(Ui.round(Ui.ACCENT_DIM, 16f), 16f)
            note.setPadding(Ui.u(14), Ui.u(9), Ui.u(14), Ui.u(9))
            note.setOnClickListener { editNote() }
            noteBox.addView(note, Ui.lp(t = 8))
        }
    }

    /** Ligne d'ingrédient ; [original] : valeur de la recette quand elle a été adaptée. */
    private fun ingredientRow(label: String, original: String?, onClick: (() -> Unit)?): View {
        val row = Ui.horizontal(c, Gravity.TOP)
        val changed = original != null
        row.addView(Ui.text(c, "•", 18f, if (changed) Ui.ACCENT_INK else Ui.TEXT3), Ui.lp(Ui.WRAP, Ui.WRAP, r = 10))
        val col = Ui.vertical(c)
        col.addView(Ui.text(c, label, 18f, if (changed) Ui.ACCENT_INK else Ui.TEXT).apply { setLineSpacing(0f, 1.1f) })
        if (original != null) col.addView(Ui.text(c, tr("Recette : %s", original), 14f, Ui.TEXT3), Ui.lp(t = 2))
        row.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        if (onClick != null) {
            row.background = Ui.pressable(Ui.round(0, 12f), 12f)
            row.setOnClickListener { onClick() }
        }
        row.setPadding(0, Ui.u(4), 0, Ui.u(4))
        return row
    }

    /** La recette accepte un réglage du propriétaire par étape (Mealie) : une étape touchée l'ouvre. */
    private val ownSettings = OwnStepSettings.appliesTo(recipe)

    private fun renderSteps() {
        stepsList.removeAllViews()
        if (ownSettings && shown.steps.isNotEmpty())
            stepsList.addView(Ui.text(c, tr("Touchez une étape pour lui donner votre réglage du robot, sans copier la recette."), 16f, Ui.TEXT2)
                .apply { setLineSpacing(0f, 1.12f) }, Ui.lp(t = 4))
        val owned = OwnStepSettings.owned(recipe, adjustments)
        for ((i, s) in shown.steps.withIndex()) stepsList.addView(stepRow(i, s, owned[i]), Ui.lp(t = if (ownSettings) 6 else 12))
    }

    /**
     * Réglage du robot de l'étape [i], gardé à côté de la recette (elle reste une seule recette, mise à jour
     * par la synchro). Le réglage passe par la règle des étapes perso ; tapé ici, il n'est plus « à vérifier ».
     */
    private fun editStepSetting(i: Int) {
        val s = shown.steps.getOrNull(i) ?: return
        val own = OwnStepSettings.owned(recipe, adjustments)[i]
        val mine = own != null
        val reset: (() -> Unit)? = if (!mine) null else ({
            save(adjustments.withoutStep(recipe, i))
            a.toast(tr("Étape %d : réglage de la recette", i + 1))
        })
        a.push(StepEditScreen(a, s, i + 1, isNew = false, settingOnly = true, onReset = reset) { result ->
            val m = result?.machine
            val src = recipe.steps.getOrNull(i)
            // OK sans rien changer à une étape sans réglage à vérifier : rien à garder.
            if (!mine && src != null && m == src.machine && !src.needsReview) return@StepEditScreen
            val problem = OwnStepSettings.problem(recipe, i, m)
            if (problem != null) {
                a.toast(problem.detail, Ui.WARN)
                return@StepEditScreen
            }
            save(adjustments.withStep(recipe, i, m))
            // Réglage venu d'un téléphone, gardé tel quel d'un appui sur OK : c'est la vérification sur le robot.
            a.toast(if (own != null && !own.trusted && own.machine == m) tr("Étape %d : réglage du téléphone vérifié", i + 1)
                else tr("Étape %d : mon réglage enregistré", i + 1), Ui.OK)
        })
    }

    private fun quantity(qty: String, unit: String): String = listOf(qty.trim(), unit.trim()).filter { it.isNotEmpty() }.joinToString(" ")

    /** « 4 pers. », ou « 6 pots » quand la recette ne compte pas des personnes. */
    private fun people(n: Int): String = if (recipe.servingUnit.isBlank()) tr("%d pers.", n) else "$n ${recipe.servingUnit}"

    /** − 4 pers. + : de la moitié au double de la recette. */
    private fun servingsStepper(): View {
        val range = Portions.range(recipe.servings)
        val n = shown.servings
        val box = Ui.horizontal(c)
        box.background = Ui.round(Ui.SURFACE2, 30f, Ui.STROKE, 1f)
        fun step(icon: Icon.Kind, to: Int, label: String): View {
            val b = FrameLayout(c)
            b.addView(Icon(c, icon, Ui.TEXT), Ui.flp(Ui.u(22), Ui.u(22), Gravity.CENTER))
            b.background = Ui.pressable(Ui.round(0, 26f), 26f)
            b.contentDescription = label
            b.isClickable = true
            b.setOnClickListener { changeServings(to) }
            Ui.setButtonEnabled(b, to in range)
            return b
        }
        box.addView(step(Icon.Kind.MINUS, n - 1, tr("Moins de personnes")), LinearLayout.LayoutParams(Ui.u(52), Ui.u(52)))
        val count = Ui.text(c, people(n), 18f, if (n != recipe.servings) Ui.ACCENT_INK else Ui.TEXT, Ui.MEDIUM)
        count.gravity = Gravity.CENTER
        count.minWidth = Ui.u(76)
        box.addView(count, Ui.lp(Ui.WRAP, Ui.WRAP))
        box.addView(step(Icon.Kind.PLUS, n + 1, tr("Plus de personnes")), LinearLayout.LayoutParams(Ui.u(52), Ui.u(52)))
        return box
    }

    /** Quitter le nombre de personnes de la recette : prévenir d'abord que l'adaptation a ses limites. */
    private fun changeServings(to: Int) {
        val apply = { save(adjustments.withServings(to, recipe.servings)) }
        if (shown.servings != recipe.servings || to == recipe.servings) { apply(); return }
        a.confirm(tr("Changer le nombre de personnes ?"),
            tr("Toque recalcule les quantités et les pesées, mais pas les temps, les vitesses ni les températures. Dans le texte des étapes, fiez-vous à la liste des ingrédients en cas de doute. Certaines recettes s'adaptent mal : vapeur (gardez au moins 500 g d'eau dans le bol), pâtes à pétrir, pâtisserie, cuissons longues. Surveillez la cuisson et le remplissage du bol."),
            tr("Adapter")) { apply() }
    }

    /** Ce qui change (et ce qui ne change pas) quand la recette est pour plus ou moins de personnes. */
    private fun servingsNotice(): View {
        val box = Ui.vertical(c)
        box.background = Ui.round(Ui.ACCENT_DIM, 16f)
        box.setPadding(Ui.u(14), Ui.u(10), Ui.u(14), Ui.u(8))
        box.addView(Ui.text(c, tr("Quantités et pesées recalculées pour %s (recette : %s). Temps et températures ne changent pas : surveillez la cuisson et goûtez l'assaisonnement.",
            people(shown.servings), people(recipe.servings)), 15f, Ui.TEXT).apply { setLineSpacing(0f, 1.12f) })
        box.addView(Ui.text(c, tr("Certaines recettes s'adaptent mal (vapeur, pâtes à pétrir, pâtisserie)."), 15f, Ui.WARN)
            .apply { setLineSpacing(0f, 1.12f) }, Ui.lp(t = 6))
        // Limites de la notice (SKMC 1100 A1 et 1200) : 3 l au repère III, 2,5 l de liquide à la vitesse 10
        // et en Turbo, 500 g de farine pour une pâte lourde.
        val load = Portions.bowlLoad(shown)
        val kg = String.format(I18n.locale, "%.1f", load.grams / 1000.0)
        val warn = when {
            load.overCapacity -> tr("Environ %s kg d'ingrédients : plus que la contenance du bol (3 L, repère III). Cuisinez en deux fois.", kg)
            load.overFastLimit -> tr("Environ %s kg d'ingrédients : vérifiez que le bol n'est pas trop rempli (2,5 L de liquide au maximum) ou cuisinez en deux fois.", kg)
            else -> null
        }
        if (warn != null) box.addView(Ui.text(c, warn, 15f, Ui.WARN).apply { setLineSpacing(0f, 1.12f) }, Ui.lp(t = 6))
        if (load.overKnead) box.addView(Ui.text(c, tr("%d g de farine à pétrir : le robot en pétrit 500 g au plus pour une pâte lourde, 600 g pour une pâte légère.", load.flourKneaded),
            15f, Ui.WARN).apply { setLineSpacing(0f, 1.12f) }, Ui.lp(t = 6))
        box.addView(Ui.button(c, tr("Revenir à %s", people(recipe.servings)), Ui.Style.GHOST, height = 44, textSize = 15f) {
            save(adjustments.withServings(recipe.servings, recipe.servings))
        }, Ui.lp(Ui.WRAP, Ui.WRAP, t = 8))
        return box
    }

    private fun save(next: RecipeAdjustments) {
        adjustments = next
        base = recipe.corrected(next)
        shown = recipe.adjusted(next)
        a.app.recipes.setAdjustments(recipe.id, next)
        renderIngredients()
        renderSteps()
    }

    /** Ouvre l'éditeur de la note (aussi depuis la fin d'une recette guidée). */
    fun editNote() = editor(
        title = tr("Ma note sur cette recette"),
        detail = tr("Elle reste sur ce robot, même après une synchronisation des recettes."),
        value = adjustments.note,
        hint = tr("Ex. : moins d'eau la prochaine fois"),
        lines = 2,
        reset = if (adjustments.note.isBlank()) null else tr("Effacer"),
    ) { text -> save(adjustments.withNote(text.orEmpty())); true }

    /** [i] : l'ingrédient affiché (n° [k] de la liste) ; la correction s'enregistre pour le nombre de personnes de la recette. */
    private fun editQuantity(i: Ingredient, k: Int) {
        val b = base.allIngredients.getOrNull(k) ?: return
        val f = factor
        val original = i.originalQty.ifBlank { i.qty }
        // Pavé numérique dès que la quantité de la recette est un nombre, fractions comprises
        // (« 1/2 », « ½ », « 1 000 ») : la valeur proposée est alors écrite en décimal (« 0,5 »),
        // tapable sur le pavé.
        val number = QuantityLinks.parse(original) != null
        val current = if (number) QuantityLinks.parse(i.qty)?.let(::decimal) ?: i.qty else i.qty
        editor(
            title = tr("Adapter la quantité"),
            detail = listOf(i.unit.trim(), i.name.trim()).filter { it.isNotEmpty() }.joinToString(" ") + "\n" +
                tr("Recette : %s", quantity(original, i.unit)),
            value = current,
            hint = original,
            number = number,
            reset = if (i.originalQty.isBlank()) null else tr("Valeur de la recette"),
        ) { text ->
            val v = text?.let { QuantityLinks.parse(it) }
            when {
                text == null -> save(adjustments.withQty(b, ""))
                f == 1.0 || v == null -> save(adjustments.withQty(b, text))
                // Même quantité qu'affichée : rien à corriger.
                v == QuantityLinks.parse(i.qty) -> {}
                else -> save(adjustments.withQty(b, decimal(v / f)))
            }
            true
        }
    }

    /** 0.5 → « 0,5 », 2.0 → « 2 », 0.333… → « 0,33 ». */
    private fun decimal(v: Double): String {
        val r = Math.round(v * 100) / 100.0
        return if (r == Math.floor(r)) r.toLong().toString() else r.toString().replace('.', ',')
    }

    private fun editWeigh(index: Int, name: String, w: Weigh) {
        val bw = base.steps.getOrNull(index)?.weigh ?: return
        val f = factor
        val original = if (w.originalGrams > 0) w.originalGrams else w.grams
        editor(
            title = tr("Adapter la quantité"),
            detail = tr("%s · étape %d", name, index + 1) + "\n" + tr("Recette : %s", "$original g"),
            value = w.grams.toString(),
            hint = original.toString(),
            number = true,
            reset = if (w.originalGrams > 0) tr("Valeur de la recette") else null,
        ) { text ->
            val grams = if (text == null) 0 else text.trim().toIntOrNull() ?: -1
            if (grams < 0 || grams > RecipeAdjustments.MAX_GRAMS || (text != null && grams == 0)) {
                a.toast(tr("Entrez un poids entre 1 et %d g", RecipeAdjustments.MAX_GRAMS), Ui.WARN)
                false
            } else {
                if (text == null) save(adjustments.withWeigh(index, bw, 0))
                else if (grams != w.grams) save(adjustments.withWeigh(index, bw, if (f == 1.0) grams else Math.round(grams / f).toInt().coerceAtLeast(1)))
                true
            }
        }
    }

    /**
     * Carte de saisie. [onDone] reçoit le texte saisi, ou null pour « revenir à la valeur de la
     * recette » ; il renvoie false pour garder la carte ouverte (saisie refusée).
     */
    private fun editor(title: String, detail: String, value: String, hint: String, lines: Int = 1, number: Boolean = false,
                       reset: String?, onDone: (String?) -> Boolean) {
        val input = EditText(c).apply {
            setText(value)
            setSelection(text.length)
            this.hint = hint
            setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.uf(20f))
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.TEXT3)
            background = Ui.round(Ui.SURFACE, 16f, Ui.STROKE, 1f)
            setPadding(Ui.u(16), Ui.u(10), Ui.u(16), Ui.u(10))
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or (if (lines == 1) EditorInfo.IME_ACTION_DONE else 0)
            if (lines == 1) {
                setSingleLine()
                inputType = if (number) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                // Pavé numérique, mais la virgule décimale française reste acceptée.
                // (setRawInputType après coup : le clavier reste le pavé décimal sans remplacer ce filtre.)
                if (number) {
                    keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789.,")
                    setRawInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
                }
            } else {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                minLines = lines
                maxLines = lines
                gravity = Gravity.TOP
            }
        }
        fun finish(text: String?) {
            if (onDone(text)) a.closeOverlay()
        }
        input.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) { finish(input.text.toString()); true } else false
        }
        val row = Ui.horizontal(c, Gravity.END or Gravity.CENTER_VERTICAL)
        if (reset != null) {
            row.addView(Ui.button(c, reset, Ui.Style.GHOST, height = 50, textSize = 17f) { finish(null) })
            row.addView(Ui.spacer(c, weight = 1f), LinearLayout.LayoutParams(0, 1, 1f))
        }
        row.addView(Ui.button(c, tr("Annuler"), Ui.Style.GHOST, height = 50, textSize = 17f) { a.closeOverlay() })
        row.addView(Ui.spacer(c, w = 12))
        row.addView(Ui.button(c, tr("Enregistrer"), Ui.Style.PRIMARY, Icon.Kind.CHECK, height = 50, textSize = 17f) { finish(input.text.toString()) })
        Ui.showInputOverlay(a, title, input) {
            if (detail.isNotBlank()) addView(Ui.text(c, detail, 16f, Ui.TEXT2).apply { setLineSpacing(0f, 1.12f) }, Ui.lp(t = 4))
            addView(input, Ui.lp(t = 8, b = 10))
            addView(row)
        }
    }

    // ------------------------------------------------------------------ avis

    private val reviewsBox by lazy { Ui.vertical(c) }
    private val reviewsState by lazy { Ui.text(c, "", 16f, Ui.TEXT3) }
    private var moreButton: View? = null
    private var loading = false

    private fun loadReviews(apiId: Long, page: Int) {
        if (loading) return
        loading = true
        reviewsState.visibility = View.VISIBLE
        reviewsState.text = tr("Chargement des avis…")
        Thread {
            val result = try {
                Reviews.load(apiId, page, recipe.language)
            } catch (e: Exception) {
                null
            }
            reviewsBox.post {
                loading = false
                if (result == null) {
                    reviewsState.text = tr("Avis indisponibles (pas de connexion ?)")
                    return@post
                }
                showReviews(apiId, result)
            }
        }.start()
    }

    private fun showReviews(apiId: Long, p: McOnline.ReviewPage) {
        moreButton?.let { reviewsBox.removeView(it) }
        moreButton = null
        if (p.page == 1 && p.reviews.isEmpty()) {
            reviewsState.text = tr("Pas encore de commentaire sur cette recette.")
            return
        }
        reviewsState.visibility = View.GONE
        for (r in p.reviews) reviewsBox.addView(reviewRow(r), Ui.lp(t = 14))
        if (p.page < p.totalPages) {
            val shown = reviewsBox.childCount - 2
            val more = Ui.button(c, tr("Voir plus d'avis (%d sur %d)", shown, p.total), Ui.Style.GHOST, height = 50, textSize = 16f) {
                loadReviews(apiId, p.page + 1)
            }
            moreButton = more
            reviewsBox.addView(more, Ui.lp(Ui.WRAP, Ui.WRAP, t = 12))
        }
    }

    private fun reviewRow(r: McOnline.Review): View {
        val box = Ui.vertical(c)
        box.background = Ui.round(Ui.SURFACE2, 16f)
        box.setPadding(Ui.u(16), Ui.u(12), Ui.u(16), Ui.u(12))
        val head = Ui.horizontal(c)
        head.addView(Ui.text(c, "★".repeat(r.rating) + "☆".repeat(5 - r.rating), 17f, Ui.ACCENT_INK), Ui.lp(Ui.WRAP, Ui.WRAP, r = 12))
        val who = listOf(r.author.ifBlank { tr("Anonyme") }, r.date).filter { it.isNotBlank() }.joinToString(" · ")
        head.addView(Ui.ellipsize(Ui.text(c, who, 15f, Ui.TEXT3)), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        box.addView(head)
        if (r.message.isNotBlank()) {
            box.addView(Ui.text(c, r.message, 17f, Ui.TEXT).apply { setLineSpacing(0f, 1.12f) }, Ui.lp(t = 6))
        }
        if (r.reply.isNotBlank()) {
            box.addView(Ui.text(c, tr("Réponse de Monsieur Cuisine : %s", r.reply), 15f, Ui.TEXT2)
                .apply { setLineSpacing(0f, 1.1f) }, Ui.lp(t = 8))
        }
        return box
    }

    private fun rating(v: Double): String = String.format(I18n.locale, "%.1f", v)

    private fun authorName(name: String): String =
        if (name.equals("Monsieur Cuisine Official", ignoreCase = true)) tr("Monsieur Cuisine (recette officielle)") else name

    private fun section(t: String): TextView =
        Ui.text(c, t.uppercase(), 15f, Ui.TEXT2, Ui.MEDIUM).apply { letterSpacing = 0.08f; setPadding(0, Ui.u(10), 0, 0) }

    /**
     * [own] : le réglage du propriétaire de l'étape, ou null. Tapé sur le robot : « Mon réglage » ; venu d'un
     * téléphone : « Du téléphone : à vérifier », jusqu'à ce qu'il soit vérifié ici (OK sur l'étape) ou à la cuisson.
     */
    private fun stepRow(i: Int, s: Step, own: OwnStepSetting? = null): View {
        val row = Ui.horizontal(c, Gravity.TOP)
        val num = Ui.text(c, "${i + 1}", 17f, Ui.ACCENT_INK, Ui.MEDIUM).apply { gravity = Gravity.CENTER }
        num.background = Ui.round(Ui.ACCENT_DIM, 18f)
        row.addView(num, LinearLayout.LayoutParams(Ui.u(36), Ui.u(36)).apply { rightMargin = Ui.u(14) })
        val col = Ui.vertical(c)
        if (s.text.isNotBlank()) col.addView(Ui.text(c, s.text, 18f, Ui.TEXT).apply { setLineSpacing(0f, 1.15f) })
        val chips = Ui.horizontal(c)
        s.weigh?.let { w ->
            val changed = w.originalGrams > 0
            val chip = Ui.chip(c, if (changed) tr("Peser %d g (recette : %d g)", w.grams, w.originalGrams) else tr("Peser %d g", w.grams),
                Icon.Kind.SCALE, if (changed) Ui.ACCENT_INK else Ui.TEXT2, if (changed) Ui.ACCENT_DIM else Ui.SURFACE2, 15f)
            chips.addView(chip, Ui.lp(Ui.WRAP, Ui.WRAP, r = 8))
        }
        s.machine?.let { m ->
            val ok = m.valid
            chips.addView(Ui.chip(c, m.summary, if (ok) Icon.Kind.POT else Icon.Kind.WARNING,
                if (ok) Ui.ACCENT_INK else Ui.WARN, if (ok) Ui.ACCENT_DIM else Ui.WARN_DIM, 15f), Ui.lp(Ui.WRAP, Ui.WRAP, r = 8))
        }
        if (own != null && !own.trusted && s.machine != null) {
            chips.addView(Ui.chip(c, tr("Du téléphone : à vérifier"), Icon.Kind.PHONE, Ui.WARN, Ui.WARN_DIM, 15f))
        } else if (own != null) {
            chips.addView(Ui.chip(c, if (s.machine == null) tr("Mon réglage : sans le robot") else tr("Mon réglage"), Icon.Kind.EDIT,
                Ui.ACCENT_INK, Ui.SURFACE2, 15f))
        } else if (ownSettings && s.machine != null && s.needsReview) {
            // Réglage lu dans le texte : le propriétaire voit lesquels il n'a pas encore faits siens.
            chips.addView(Ui.chip(c, tr("À vérifier"), null, Ui.TEXT2, Ui.SURFACE2, 15f))
        }
        if (chips.childCount > 0) col.addView(chips, Ui.lp(t = 8))
        row.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        if (ownSettings) {
            row.minimumHeight = Ui.u(52)
            row.setPadding(Ui.u(6), Ui.u(6), Ui.u(6), Ui.u(6))
            row.background = Ui.pressable(Ui.round(0, 14f), 14f)
            row.isClickable = true
            row.contentDescription = tr("Mon réglage pour l'étape %d", i + 1)
            row.setOnClickListener { editStepSetting(i) }
        }
        return row
    }

    /** Photo de la recette en grand (entière, sans recadrage) dans une fenêtre qui se referme d'un toucher. */
    private fun showPhoto(file: java.io.File) {
        val big = ImageView(c).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            maxHeight = (a.overlayRoom() - Ui.u(48)).coerceAtLeast(Ui.u(200))
        }
        ImageLoader.load(big, file, Ui.u(900))
        val card = FrameLayout(c)
        card.addView(big, Ui.flp(Ui.MATCH, Ui.WRAP, Gravity.CENTER))
        a.showOverlay(card, width = 900)
        card.setOnClickListener { a.closeOverlay() }
    }

    private fun editMine() = a.push(RecipeEditScreen(a, recipe, isNew = false))

    private fun makeMyVersion() {
        a.confirm(tr("Ma version"), if (recipe.source == RecipeSource.COMMUNITY)
            tr("Toque crée une copie de cette recette dans Mes recettes, telle qu'elle est affichée, pour que vous la modifiiez. La recette de la communauté reste telle quelle.")
            else if (recipe.source == RecipeSource.MEALIE)
            tr("Toque crée une copie de cette recette dans Mes recettes, telle qu'elle est affichée, pour que vous la modifiiez. La recette reste telle quelle dans Mealie.")
            else if (recipe.source == RecipeSource.TANDOOR)
            tr("Toque crée une copie de cette recette dans Mes recettes, telle qu'elle est affichée, pour que vous la modifiiez. La recette reste telle quelle dans Tandoor.")
            else tr("Toque crée une copie de cette recette dans Mes recettes, telle qu'elle est affichée, pour que vous la modifiiez. La recette Lidl reste telle quelle."),
            tr("Créer ma version"), icon = Icon.Kind.EDIT) {
            a.push(RecipeEditScreen(a, UserRecipes.copyOf(shown), isNew = true))
        }
    }

    private fun toggleFavorite() {
        val now = !a.app.recipes.isFavorite(recipe.id)
        a.app.recipes.setFavorite(recipe.id, now)
        // Recette de la communauté, compte relié : l'étoile part aussi sur le site.
        a.app.site.favoriteChanged(recipe.id, now)
        refreshFavorite()
        a.toast(if (now) tr("Ajoutée aux favoris") else tr("Retirée des favoris"))
    }

    private fun refreshFavorite() {
        val f = a.app.recipes.isFavorite(recipe.id)
        favIcon.set(if (f) Icon.Kind.STAR_FILLED else Icon.Kind.STAR)
        favIcon.color = if (f) Ui.ACCENT_INK else Ui.TEXT
        favLabel.text = tr("Favori")
    }

    /** Molette : fait défiler l'onglet ouvert ; l'appui lance « Cuisiner ». */
    override fun onKnob(delta: Int): Boolean {
        panes[tab]?.smoothScrollBy(0, delta * Ui.u(160))
        return true
    }

    override fun onKnobPress(): Boolean {
        cook()
        return true
    }

    /** Pastille au bas de la case photo d'une recette IA : création en cours, ou comment en demander une. */
    private val imageBadge: LinearLayout by lazy {
        Ui.horizontal(c, Gravity.CENTER_VERTICAL).apply {
            setPadding(Ui.u(12), Ui.u(6), Ui.u(12), Ui.u(6))
            background = Ui.round(0xCC000000.toInt(), 16f)
            addView(imageBadgeText)
        }
    }
    private val imageBadgeText: TextView by lazy { Ui.text(c, "", 14f, Ui.ON_PHOTO, Ui.MEDIUM) }
    private var unsubImages: (() -> Unit)? = null

    private fun refreshImageBadge() {
        if (!recipe.aiAssisted || !UserRecipes.isUser(recipe.id)) return
        val running = AiImages.running(recipe.id)
        val missing = a.app.recipes.imageFile(recipe.image) == null
        imageBadgeText.text = if (running) tr("Création de l'image…") else tr("Toucher pour créer une image")
        imageBadge.visibility = if (running || (missing && AiSettings(c).imageReady)) View.VISIBLE else View.GONE
    }

    /** Une demande payante ne part qu'après confirmation : ce qui est envoyé, et à qui. */
    private fun askImage(replace: Boolean) {
        if (AiImages.running(recipe.id)) return
        AiAccess.of(a, AiSettings(c).imageProvider)?.let {
            a.toast(it.message, Ui.WARN)
            return
        }
        a.confirm(if (replace) tr("Créer une nouvelle image ?") else tr("Créer une image de la recette ?"),
            tr("Le titre et les ingrédients de la recette seront envoyés à %s. Des frais API s'appliquent.", AiSettings(c).imageProvider.label),
            tr("Créer l'image"), icon = Icon.Kind.BOLT) {
            a.app.recipes.get(recipe.id)?.let { AiImages.generate(a, it) }
        }
    }

    /** La recette enregistrée que la proposition IA pourra remplacer : une recette perso seulement. */
    private fun aiTarget(): Recipe? = a.app.recipes.get(recipe.id)?.takeIf { AiRecipes.replaceable(it) }

    private fun cook() {
        if (recipe.aiAssisted) {
            val problem = AiRecipes.problem(shown)
            if (problem != null) { a.toast(problem, Ui.WARN); return }
            a.confirm(tr("Vérifier la recette IA"),
                tr("Vérifiez les ingrédients, les quantités, le remplissage du bol et chaque réglage. Chaque étape machine demandera un départ manuel."),
                tr("Cuisiner"), icon = Icon.Kind.CHECK) { openCook() }
        } else openCook()
    }

    private fun openCook() {
        // La recette reçue du téléphone est lancée : elle quitte l'accueil.
        val hub = a.app.companion?.hub
        if (hub != null && isReceived()) hub.clearWaiting(WaitingEnd.LAUNCHED)
        a.push(CookScreen(a, shown, 0))
    }

    // ------------------------------------------------------------------ recette reçue du téléphone

    /** Pastille « Reçue du téléphone » sur la photo, tant que cette recette attend sur l'accueil. */
    private val receivedBadge: LinearLayout by lazy {
        val b = Ui.horizontal(c)
        b.setPadding(Ui.u(10), Ui.u(5), Ui.u(12), Ui.u(5))
        b.background = Ui.round(0xB3000000.toInt(), 16f)
        b.addView(Icon(c, Icon.Kind.PHONE, Ui.ACCENT), LinearLayout.LayoutParams(Ui.u(16), Ui.u(16)).apply { rightMargin = Ui.u(6) })
        b.addView(Ui.text(c, tr("Reçue du téléphone"), 14f, Ui.ON_PHOTO, Ui.MEDIUM))
        b
    }
    private var unsubCompanion: (() -> Unit)? = null
    private var unsubAdjusted: (() -> Unit)? = null

    private fun isReceived(): Boolean = a.app.companion?.hub?.waitingRecipe?.recipeId == recipe.id

    private fun refreshReceived() {
        receivedBadge.visibility = if (isReceived()) View.VISIBLE else View.GONE
    }

    override fun onShow() {
        refreshReceived()
        unsubCompanion = a.app.companion?.onChange { ch -> if (ch == RobotCompanion.Change.WAITING) refreshReceived() }
        // Nombre de personnes (ou autre adaptation) changé ailleurs, depuis un téléphone : la page suit.
        unsubAdjusted = a.app.recipes.onAdjusted { id -> if (id == recipe.id) reloadAdjustments() }
        unsubImages?.invoke()
        unsubImages = AiImages.listen { refreshImageBadge() }
        refreshImageBadge()
        reloadAdjustments()
        val requested = requestedServings
        requestedServings = 0
        if (requested != 0 && requested != shown.servings) {
            if (requested in Portions.range(recipe.servings)) {
                view.post { if (a.current === this) changeServings(requested) }
            } else a.toast(tr("Le nombre de personnes demandé dépasse les limites de cette recette."), Ui.WARN)
        }
    }

    override fun onHide() {
        unsubCompanion?.invoke()
        unsubCompanion = null
        unsubAdjusted?.invoke()
        unsubAdjusted = null
        unsubImages?.invoke()
        unsubImages = null
    }

    /** Reprend les adaptations enregistrées si elles ont changé hors de cette page. */
    private fun reloadAdjustments() {
        val saved = a.app.recipes.adjustmentsOf(recipe.id)
        if (saved == adjustments) return
        adjustments = saved
        base = recipe.corrected(saved)
        shown = recipe.adjusted(saved)
        renderIngredients()
        renderSteps()
    }
}
