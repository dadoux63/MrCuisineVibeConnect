package app.toque.ui.screens

import android.content.Context
import android.graphics.Outline
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.toque.Prefs
import app.toque.ai.AiSettings
import app.toque.core.ai.AiSearch
import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.core.recipes.ChipSelection
import app.toque.core.recipes.RecipeChip
import app.toque.core.recipes.RecipeSort
import app.toque.core.recipes.RecipeSource
import app.toque.core.recipes.SearchIndex
import app.toque.core.recipes.UserRecipes
import app.toque.ui.Icon
import app.toque.ui.ImageLoader
import app.toque.ui.KnobFocus
import app.toque.ui.MainActivity
import app.toque.ui.PlanCard
import app.toque.ui.Screen
import app.toque.ui.TouchWatch
import app.toque.ui.Ui
import java.lang.ref.WeakReference
import java.util.concurrent.Executors

/**
 * Catalogue des recettes Lidl : recherche instantanée tolérante (accents, pluriels, fautes de
 * frappe), filtres combinables, tri, et recherche par ingrédients (séparés par des virgules).
 * Molette : un cadre orange parcourt les recettes (la grille suit) ; avant la première, le tri puis
 * les pastilles ; l'appui ouvre la recette, allume la pastille ou ouvre le choix du tri.
 */
class RecipesScreen(
    a: MainActivity,
    private val focusSearch: Boolean = false,
    private val favorites: Boolean = false,
    initialUsage: Usage = Usage.NONE,
    /** Ouverte par le « + » d'un jour du planning : toucher une recette propose de la poser ce jour-là. */
    private val planDay: Int? = null,
) : Screen(a) {
    /** Listes ordonnées : dernières recettes cuisinées, les plus cuisinées, ou celles prévues cette semaine. */
    enum class Usage { NONE, RECENT, MOST, WEEK }

    private var recipeCount = -1
    override val title = when {
        planDay != null -> tr("Recette pour : %s", PlanCard.day(planDay, a.app.plan.today))
        favorites -> tr("Favoris")
        initialUsage == Usage.RECENT -> tr("Récentes")
        initialUsage == Usage.MOST -> tr("Fréquentes")
        initialUsage == Usage.WEEK -> tr("Cette semaine")
        else -> tr("Recettes")
    }
    override val titleCounter: String?
        get() = if (recipeCount > 0) {
            java.text.NumberFormat.getIntegerInstance(app.toque.core.i18n.I18n.locale).format(recipeCount)
        } else null

    /**
     * Liste ouverte depuis « Recettes » ou la recherche : elle reprend les pastilles et le tri de la
     * dernière fois. Les raccourcis (Favoris, Récentes, Fréquentes) partent de leur pastille.
     */
    private val remembers = !favorites && initialUsage == Usage.NONE
    private val kept = keptState(a)

    /** Pastilles allumées (plusieurs filtres, ou une vue par les cuissons), voir ChipSelection. */
    private var selection = when {
        initialUsage == Usage.RECENT -> ChipSelection.of(RecipeChip.RECENT)
        initialUsage == Usage.MOST -> ChipSelection.of(RecipeChip.FREQUENT)
        initialUsage == Usage.WEEK -> ChipSelection.of(RecipeChip.WEEK)
        favorites -> ChipSelection.of(RecipeChip.FAVORITES)
        else -> kept.selection
    }
    private var sort = kept.sort
    private var query = ""
    private var voiceSpec: AiSearch? = null
    private var applyingVoice = false
    private var results: List<SearchIndex.Hit> = emptyList()
    /** Les résultats affichés correspondent au catalogue chargé (sinon : rien n'est encore connu). */
    private var resultsLoaded = false
    private var generation = 0
    private var focusedOnce = false
    private var compactCards = false
    private lateinit var rootBox: LinearLayout
    private lateinit var searchBar: LinearLayout
    private lateinit var searchField: LinearLayout
    private lateinit var clearBtn: View
    private lateinit var input: EditText
    private lateinit var chipScroller: HorizontalScrollView
    private lateinit var chips: LinearLayout
    private var filtersRow: View? = null
    private lateinit var grid: GridView
    private lateinit var microphoneBtn: Icon
    private lateinit var sourceBtn: Icon
    private lateinit var sortButton: Icon
    private lateinit var empty: LinearLayout
    private lateinit var emptyIcon: View
    private lateinit var emptyText: TextView
    private lateinit var generateBtn: View
    private lateinit var changeSearchBtn: View
    private var refreshBtn: View? = null
    /** « Vider la semaine » : visible sur la pastille « Cette semaine » quand des recettes y sont prévues. */
    private lateinit var clearWeekBtn: View
    private lateinit var newRecipeBtn: Icon
    private val chipViews = ArrayList<View>()
    private val visibleChipList = ArrayList<RecipeChip>()
    private val adapter = Adapter()
    private var unsub: (() -> Unit)? = null
    private val runSearch = Runnable { search() }
    private val focusInput = Runnable { a.showKeyboard(input) }
    private val knob by lazy { KnobFocus(view, ListKnob()) }
    /** Recette encadrée par la molette (position dans [results]), -1 : aucune. */
    private var framedCard = -1
    private var browsing = true
    private var entryCard = 0

    override fun build(): View {
        val root = Ui.vertical(c)
        rootBox = root
        root.setPadding(Ui.u(24), Ui.u(6), Ui.u(24), 0)
        // La page prend le focus que le champ de recherche rend : la molette revient alors à la liste
        // (un champ qui a le focus garde les touches de la molette pour lui).
        root.isFocusableInTouchMode = true
        root.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS

        val bar = Ui.horizontal(c)
        searchBar = bar
        val field = Ui.horizontal(c)
        searchField = field
        field.setPadding(Ui.u(20), 0, Ui.u(10), 0)
        field.background = Ui.round(Ui.SURFACE, 32f, Ui.STROKE, 1f)
        field.addView(Icon(c, Icon.Kind.SEARCH, Ui.TEXT2), LinearLayout.LayoutParams(Ui.u(26), Ui.u(26)).apply { rightMargin = Ui.u(12) })
        val clear = Icon(c, Icon.Kind.CLOSE, Ui.TEXT2).apply {
            setPadding(Ui.u(12), Ui.u(12), Ui.u(12), Ui.u(12))
            visibility = View.GONE
            setOnClickListener { input.setText("") }
        }
        clearBtn = clear
        input = EditText(c).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.uf(21f))
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.TEXT3)
            hint = tr("Recette, ingrédient… (ex. : poulet, curry)")
            background = null
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c1: Int, a1: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c1: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (!applyingVoice) voiceSpec = null
                    query = s?.toString() ?: ""
                    clearBtn.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
                    refreshSort()
                    view.removeCallbacks(runSearch)
                    view.postDelayed(runSearch, 120)
                }
            })
            setOnEditorActionListener { _, _, _ -> leaveField(); true }
        }
        field.addView(input, LinearLayout.LayoutParams(0, Ui.MATCH, 1f))
        field.addView(clear, LinearLayout.LayoutParams(Ui.u(52), Ui.u(52)))
        bar.addView(field, LinearLayout.LayoutParams(0, Ui.u(64), 1f))
        microphoneBtn = roundActionBtn(Icon.Kind.MIC) { openVoiceSearch() }.also {
            it.contentDescription = tr("Recherche vocale")
            it.color = Ui.ON_ACCENT
            it.background = Ui.pressable(Ui.round(Ui.ACCENT, 32f), 32f)
            bar.addView(it, Ui.lp(Ui.u(64), Ui.u(64), l = 12))
        }
        if (favorites) {
            // Favoris : reprendre tout de suite ceux du compte toqueapp.org (et les recettes du site).
            refreshBtn = Ui.button(c, tr("Actualiser"), Ui.Style.SECONDARY, Icon.Kind.SYNC, height = 64, textSize = 18f) { refreshFavorites() }
                .also { bar.addView(it, Ui.lp(Ui.WRAP, Ui.WRAP, l = 12)) }
        }
        clearWeekBtn = Ui.button(c, tr("Vider la semaine"), Ui.Style.SECONDARY, Icon.Kind.TRASH, height = 64, textSize = 18f) { askClearWeek() }
        clearWeekBtn.visibility = View.GONE
        bar.addView(clearWeekBtn, Ui.lp(Ui.WRAP, Ui.WRAP, l = 12))
        sourceBtn = roundActionBtn(Icon.Kind.FILTER) { openSource(byKnob = false) }.also {
            bar.addView(it, LinearLayout.LayoutParams(Ui.u(64), Ui.u(64)).apply { leftMargin = Ui.u(12) })
        }
        sortButton = roundActionBtn(Icon.Kind.SORT) { openSort(byKnob = false) }.also {
            bar.addView(it, LinearLayout.LayoutParams(Ui.u(64), Ui.u(64)).apply { leftMargin = Ui.u(10) })
        }
        newRecipeBtn = roundActionBtn(Icon.Kind.PLUS) { openNewRecipe() }.also {
            bar.addView(it, LinearLayout.LayoutParams(Ui.u(64), Ui.u(64)).apply { leftMargin = Ui.u(10) })
        }
        refreshSourceBtn()
        root.addView(bar)

        // Pastilles (elles défilent) sur toute la largeur.
        val filters = Ui.horizontal(c, Gravity.CENTER_VERTICAL)
        filtersRow = filters
        chipScroller = HorizontalScrollView(c).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            // Les pastilles s'estompent au bord au lieu d'être coupées net : on voit qu'il y en a d'autres.
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength(Ui.u(36))
        }
        chips = Ui.horizontal(c, Gravity.CENTER_VERTICAL)
        chipScroller.addView(chips)
        filters.addView(chipScroller, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        root.addView(filters, Ui.lp(t = 10, b = 10))

        val body = FrameLayout(c)
        grid = GridView(c).apply {
            numColumns = 4
            horizontalSpacing = Ui.u(14)
            verticalSpacing = Ui.u(14)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            selector = ColorDrawable(0)
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, 0, 0, Ui.u(20))
            clipToPadding = false
            adapter = this@RecipesScreen.adapter
            setOnItemClickListener { _, _, pos, _ -> open(pos) }
            setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(v: AbsListView?, state: Int) {
                    // Au doigt seulement : la grille qui suit le cadre de la molette ne touche pas au champ.
                    if (state == AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) leaveField()
                }
                override fun onScroll(v: AbsListView?, first: Int, visible: Int, total: Int) {}
            })
        }
        body.addView(grid, Ui.flp())
        empty = Ui.vertical(c, Gravity.CENTER)
        emptyIcon = Icon(c, Icon.Kind.BOOK, Ui.TEXT3).also {
            empty.addView(it, LinearLayout.LayoutParams(Ui.u(64), Ui.u(64)))
        }
        emptyText = Ui.text(c, "", 21f, Ui.TEXT2).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.2f) }
        empty.addView(emptyText, Ui.lp(Ui.u(640), Ui.WRAP, t = 16))
        generateBtn = Ui.button(c, tr("Créer une recette IA"), Ui.Style.PRIMARY, Icon.Kind.BOLT, height = 60) { generate() }
            .apply { visibility = View.GONE }
        changeSearchBtn = Ui.button(c, tr("Modifier la recherche"), Ui.Style.GHOST, Icon.Kind.SEARCH, height = 52) {
            a.showKeyboard(input)
        }.apply { visibility = View.GONE }
        empty.addView(generateBtn, Ui.lp(Ui.WRAP, Ui.WRAP, t = 16))
        empty.addView(changeSearchBtn, Ui.lp(Ui.WRAP, Ui.WRAP, t = 8))
        body.addView(empty, Ui.flp())
        root.addView(body, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        // Un toucher de l'écran efface le cadre de la molette.
        val watch = TouchWatch(c) { enterScroll() }
        watch.addView(root, Ui.flp())
        return watch
    }

    /** Fin de la saisie (touche Rechercher, grille défilée au doigt) : clavier rangé, la molette revient à la liste. */
    private fun leaveField() {
        a.hideKeyboard()
        if (input.hasFocus()) input.clearFocus()
    }

    override fun onKeyboard(visible: Boolean) {
        filtersRow?.visibility = if (visible) View.GONE else View.VISIBLE
        if (visible == compactCards) return
        compactCards = visible
        rootBox.setPadding(Ui.u(24), Ui.u(if (visible) 2 else 6), Ui.u(24), 0)
        val barH = Ui.u(if (visible) 54 else 64)
        (searchField.layoutParams as LinearLayout.LayoutParams).height = barH
        refreshBtn?.minimumHeight = barH
        clearWeekBtn.minimumHeight = barH
        val btnPad = Ui.u(if (visible) 14 else 18)
        for (btn in listOf(microphoneBtn, sourceBtn, sortButton, newRecipeBtn)) {
            (btn.layoutParams as LinearLayout.LayoutParams).apply { width = barH; height = barH }
            btn.setPadding(btnPad, btnPad, btnPad, btnPad)
        }
        searchBar.requestLayout()
        emptyIcon.visibility = if (visible) View.GONE else View.VISIBLE
        emptyText.setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.uf(if (visible) 18f else 21f))
        (emptyText.layoutParams as LinearLayout.LayoutParams).topMargin = Ui.u(if (visible) 0 else 16)
        grid.numColumns = if (visible) 2 else 4
        grid.horizontalSpacing = Ui.u(if (visible) 12 else 14)
        grid.verticalSpacing = Ui.u(if (visible) 8 else 14)
        grid.setPadding(0, Ui.u(if (visible) 4 else 0), 0, Ui.u(if (visible) 8 else 20))
        adapter.notifyDataSetChanged()
        if (visible && knob.shown && knob.index < CHIPS_START + chipViews.size) knob.hide()
        if (knob.shown && framedCard >= 0) grid.post { follow(framedCard) }
        refreshEmpty()
    }

    private fun refreshSort() {
        // Récentes et Fréquentes ont leur propre ordre (les cuissons).
        sortButton.isEnabled = !selection.byUsage
        sortButton.alpha = if (selection.byUsage) 0.35f else 1f
    }

    private fun roundActionBtn(kind: Icon.Kind, onClick: () -> Unit): Icon =
        Icon(c, kind, Ui.TEXT).apply {
            val r = 32f
            background = Ui.pressable(Ui.round(Ui.SURFACE2, r, Ui.STROKE, 1f), r)
            setPadding(Ui.u(18), Ui.u(18), Ui.u(18), Ui.u(18))
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun openNewRecipe() {
        a.hideKeyboard()
        if (!AiSettings(c).textReady) {
            a.push(RecipeEditScreen(a, UserRecipes.blank(), isNew = true))
            return
        }
        val card = Ui.card(c)
        card.addView(Ui.button(c, tr("Nouvelle recette"), Ui.Style.SECONDARY, Icon.Kind.PLUS) {
            a.closeOverlay()
            a.push(RecipeEditScreen(a, UserRecipes.blank(), isNew = true))
        })
        card.addView(Ui.button(c, tr("Créer une recette IA"), Ui.Style.PRIMARY, Icon.Kind.BOLT) {
            a.closeOverlay()
            generate()
        }, Ui.lp(t = 12))
        a.showOverlay(card)
    }

    private fun openVoiceSearch() {
        leaveField()
        a.push(VoiceSearchScreen(a) { transcript ->
            a.replace(AiRequestScreen(a, transcript, onSearch = { text, spec -> applyVoice(text, spec) },
                automaticSearch = AiSettings(c).automatic))
        })
    }

    private fun applyVoice(text: String, spec: AiSearch?) {
        if (a.current !== this) return
        selection = ChipSelection()
        sort = RecipeSort.TITLE
        keep()
        applyingVoice = true
        voiceSpec = spec
        input.setText(text)
        applyingVoice = false
        leaveField()
        buildChips()
        search()
    }

    private fun generate() {
        leaveField()
        a.push(AiRequestScreen(a, query))
    }

    /** Ce qui est choisi dans la fenêtre « Source » : un auteur, ou une ou plusieurs origines ; vide : rien. */
    private fun sourceLabel(): String = selection.author.ifEmpty { selection.origins.joinToString(", ") { it.label } }

    private fun refreshSourceBtn() {
        val label = sourceLabel()
        sourceBtn.contentDescription = label.ifEmpty { tr("Source") }
        val active = label.isNotEmpty()
        val r = 32f
        sourceBtn.background = if (active) Ui.pressable(Ui.round(Ui.ACCENT, r), r)
        else Ui.pressable(Ui.round(Ui.SURFACE2, r, Ui.STROKE, 1f), r)
        sourceBtn.color = if (active) Ui.ON_ACCENT else Ui.TEXT
    }

    /** Une ligne de la fenêtre « Source » : son texte, si elle est cochée, et la sélection qu'un appui donne. */
    private class SourceRow(val label: String, val isOn: () -> Boolean, val next: () -> ChipSelection)

    /**
     * Fenêtre « Source » (#190) : des coches tout de suite. Chaque appui sur une origine l'allume ou l'éteint
     * et la liste suit ; « Terminé » ferme ; « Toutes » éteint tout et ferme. Dessous, les auteurs de plusieurs
     * recettes, un seul à la fois et sans origine.
     */
    private fun openSource(byKnob: Boolean) {
        a.hideKeyboard()
        val index = a.app.recipes.index
        val card = Ui.card(c, 28f, Ui.SURFACE2)
        card.setPadding(Ui.u(28), Ui.u(24), Ui.u(28), Ui.u(24))
        val head = Ui.horizontal(c, Gravity.CENTER_VERTICAL)
        head.addView(Ui.text(c, tr("Source"), 24f, Ui.TEXT, Ui.MEDIUM), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        val done = Ui.button(c, tr("Terminé"), Ui.Style.PRIMARY, Icon.Kind.CHECK, height = 56, textSize = 19f) { a.closeOverlay() }
        head.addView(done)
        card.addView(head, Ui.lp(b = 14))
        // Lignes : « Toutes », les origines dans l'ordre des pastilles, puis les auteurs (celui déjà choisi compris).
        val options = ArrayList<SourceRow>()
        options += SourceRow(RecipeChip.ALL.label, { sourceLabel().isEmpty() }) { selection.withOrigin(null) }
        for (o in selection.sourceChoices(index)) options += SourceRow(o.label, { o in selection.origins }) { selection.toggleOrigin(o) }
        val firstAuthor = options.size
        val authors = index.authors(selection.category)
        val chosen = selection.author.takeIf { it.isNotEmpty() && authors.none { a -> a.first == it } }
        for ((name, n) in listOfNotNull(chosen?.let { it to 0 }) + authors)
            options += SourceRow(if (n > 0) "$name ($n)" else name, { name == selection.author }) { selection.withAuthor(if (name == selection.author) "" else name) }
        val list = Ui.vertical(c)
        val scroll = ScrollView(c).apply { addView(list) }
        card.addView(scroll)
        val rows = ArrayList<View>()
        val paints = ArrayList<() -> Unit>()
        fun choose(i: Int) {
            if (i == 0) a.closeOverlay()
            applySelection(options[i].next())
            if (i > 0) for (p in paints) p()
        }
        for ((i, opt) in options.withIndex()) {
            if (i == firstAuthor) list.addView(Ui.text(c, tr("Auteurs"), 17f, Ui.TEXT2, Ui.MEDIUM), Ui.lp(t = 6, b = 10))
            val row = Ui.horizontal(c, Gravity.CENTER_VERTICAL)
            row.minimumHeight = Ui.u(64)
            row.setPadding(Ui.u(20), 0, Ui.u(20), 0)
            val label = Ui.ellipsize(Ui.text(c, opt.label, 20f, Ui.TEXT, Ui.MEDIUM))
            row.addView(label, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            val check = Icon(c, Icon.Kind.CHECK, Ui.ACCENT_INK)
            row.addView(check, LinearLayout.LayoutParams(Ui.u(26), Ui.u(26)))
            val paint = {
                val on = opt.isOn()
                row.background = Ui.pressable(Ui.round(if (on) Ui.ACCENT_DIM else Ui.SURFACE3, 32f), 32f)
                label.setTextColor(if (on) Ui.ACCENT_INK else Ui.TEXT)
                check.visibility = if (on) View.VISIBLE else View.INVISIBLE
            }
            paint()
            paints += paint
            row.isClickable = true
            row.setOnClickListener { choose(i) }
            list.addView(row, Ui.lp(b = 10))
            rows += row
        }
        a.showOverlay(card, 480, spareMachineBar = true)
        fun reveal(i: Int) {
            val row = rows[i]
            row.post { row.requestRectangleOnScreen(android.graphics.Rect(0, 0, row.width, row.height), true) }
        }
        val active = options.indexOfFirst { it.isOn() }.coerceAtLeast(0)
        reveal(active)
        // Molette : les lignes, puis « Terminé ».
        val focus = KnobFocus(card, object : KnobFocus.Slots {
            override val size: Int get() = rows.size + 1
            override fun start(): Int = active
            override fun usable(i: Int): Boolean = i in 0 until size
            override fun mark(i: Int, on: Boolean) {
                if (i < rows.size) {
                    KnobFocus.frame(rows[i], on, 32f)
                    if (on) reveal(i)
                } else KnobFocus.frame(done, on, 28f, lit = true)
            }
            override fun activate(i: Int) = if (i < rows.size) choose(i) else a.closeOverlay()
        })
        a.overlayKnob = MainActivity.OverlayKnob({ focus.turn(it) }, { focus.press() })
        if (byKnob) focus.turn(0)
    }

    private fun applySelection(next: ChipSelection) {
        selection = next
        keep()
        refreshSourceBtn()
        buildChips()
        enterScroll()
        search()
    }

    /** Fenêtre du choix de l'ordre ; à la molette, le cadre y est tout de suite sur l'ordre actuel. */
    private fun openSort(byKnob: Boolean) {
        a.hideKeyboard()
        val card = Ui.card(c, 28f, Ui.SURFACE2)
        card.setPadding(Ui.u(28), Ui.u(24), Ui.u(28), Ui.u(24))
        card.addView(Ui.text(c, tr("Trier les recettes"), 24f, Ui.TEXT, Ui.MEDIUM), Ui.lp(b = 14))
        val options = RecipeSort.values()
        val rows = ArrayList<View>()
        for (o in options) {
            val row = Ui.horizontal(c, Gravity.CENTER_VERTICAL)
            row.minimumHeight = Ui.u(64)
            row.setPadding(Ui.u(20), 0, Ui.u(20), 0)
            val on = o == sort
            row.background = Ui.pressable(Ui.round(if (on) Ui.ACCENT_DIM else Ui.SURFACE3, 32f), 32f)
            row.addView(Ui.text(c, o.label(query.isNotBlank()), 20f, if (on) Ui.ACCENT_INK else Ui.TEXT, Ui.MEDIUM), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            if (on) row.addView(Icon(c, Icon.Kind.CHECK, Ui.ACCENT_INK), LinearLayout.LayoutParams(Ui.u(26), Ui.u(26)))
            row.isClickable = true
            row.setOnClickListener { chooseSort(o) }
            card.addView(row, Ui.lp(b = 10))
            rows += row
        }
        // Le bouton Stop de la barre machine reste à portée pendant un programme.
        a.showOverlay(card, 480, spareMachineBar = true)
        val focus = KnobFocus(card, object : KnobFocus.Slots {
            override val size: Int get() = rows.size
            override fun start(): Int = options.indexOf(sort)
            override fun usable(i: Int): Boolean = i in rows.indices
            override fun mark(i: Int, on: Boolean) = KnobFocus.frame(rows[i], on, 32f)
            override fun activate(i: Int) = chooseSort(options[i])
        })
        a.overlayKnob = MainActivity.OverlayKnob({ focus.turn(it) }, { focus.press() })
        if (byKnob) focus.turn(0)
    }

    private fun chooseSort(o: RecipeSort) {
        a.closeOverlay()
        if (o == sort) return
        sort = o
        keep()
        refreshSort()
        enterScroll()
        search()
    }

    /** Garde les pastilles et le tri pour la prochaine ouverture de la liste (tant que l'appli tourne). */
    private fun keep() {
        kept.sort = sort
        if (remembers) kept.selection = selection
    }

    private fun visibleChips(): List<RecipeChip> =
        selection.chips(a.app.recipes.index, a.app.recipes.weekCount > 0).filter { it.filter.source == null }

    private fun buildChips() {
        val before = chipViews.size
        chips.removeAllViews()
        chipViews.clear()
        visibleChipList.clear()
        // Ce qui est choisi dans « Source », visible d'un coup d'œil et effaçable d'un appui (à la molette : par le bouton).
        val source = sourceLabel()
        if (source.isNotEmpty()) {
            val clear = Ui.toggleChip(c, "$source ✕", true) { applySelection(selection.withOrigin(null)) }
            chips.addView(clear, Ui.lp(Ui.WRAP, Ui.WRAP, r = 10))
        }
        for (ch in visibleChips()) {
            val v = Ui.toggleChip(c, ch.label, selection.isOn(ch)) { tapChip(ch) }
            chips.addView(v, Ui.lp(Ui.WRAP, Ui.WRAP, r = 10))
            chipViews += v
            visibleChipList += ch
        }
        // Pastilles ajoutées ou retirées (catalogue chargé) : le cadre repart de zéro ; sinon il reste sur la sienne.
        if (chipViews.size != before && knob.index >= 0) knob.reset()
        else if (knob.shown && knob.index in CHIPS_START until (CHIPS_START + chipViews.size)) {
            KnobFocus.frame(chipViews[knob.index - CHIPS_START], true, 40f, chipLit(knob.index - CHIPS_START))
        }
        val repo = a.app.recipes
        clearWeekBtn.visibility = if (selection.usage == RecipeChip.Kind.WEEK && repo.weekCount > 0) View.VISIBLE else View.GONE
        refreshSourceBtn()
        refreshSort()
    }

    /** Vide « Cette semaine » après confirmation (les recettes restent dans Mes recettes). */
    private fun askClearWeek() {
        a.hideKeyboard()
        a.confirm(tr("Vider la semaine"),
            tr("Retirer toutes les recettes de « Cette semaine » ? Elles restent dans Mes recettes."),
            tr("Vider"), icon = Icon.Kind.TRASH) {
            a.app.recipes.clearWeek()
            a.toast(tr("Semaine vidée"))
        }
    }

    /** La pastille n° [i] est allumée (fond de la couleur d'accent). */
    private fun chipLit(i: Int): Boolean =
        visibleChipList.getOrNull(i)?.let { selection.isOn(it) } == true

    /** Une pastille allumée hors de vue (catégorie gardée de la dernière fois) est amenée à l'écran. */
    private fun showLitChip() {
        chipScroller.post {
            val lit = visibleChipList.indexOfLast { selection.isOn(it) }
            val chip = chipViews.getOrNull(lit) ?: return@post
            val right = chip.right + Ui.u(24) - chipScroller.width
            if (right > chipScroller.scrollX) chipScroller.scrollTo(right, 0)
        }
    }

    private fun tapChip(ch: RecipeChip) {
        selection = selection.tap(ch)
        keep()
        buildChips()
        enterScroll()
        search()
    }

    private fun search() {
        val gen = ++generation
        val q = query
        val sel = selection
        val order = sort
        val spec = voiceSpec
        val repo = a.app.recipes
        val index = repo.index
        val loaded = repo.loaded
        refreshSort()
        searchExec.execute {
            val hits = if (spec == null) sel.select(index, q, order, { repo.recentIds() }, { repo.mostCookedIds() }, { repo.weekIds() })
                else if (!index.full) emptyList()
                else {
                    val found = spec.select(index, sel.filter)
                    if (sel.byUsage) {
                        val byId = found.associateBy { it.entry.id }
                        sel.select(index, "", order, { repo.recentIds() }, { repo.mostCookedIds() }, { repo.weekIds() }).mapNotNull { byId[it.entry.id] }
                    } else RecipeSort.apply(found, order)
                }
            view.post {
                if (gen != generation) return@post
                // Autre liste : un cadre posé sur une recette repart de la première visible. La même
                // (retour d'une recette) : il revient sur celle qu'on vient de quitter.
                if (knob.index >= CHIPS_START + chipViews.size && !sameRecipes(results, hits)) {
                    knob.reset()
                    framedCard = -1
                }
                results = hits
                resultsLoaded = loaded
                adapter.notifyDataSetChanged()
                refreshEmpty()
            }
        }
    }

    private fun sameRecipes(x: List<SearchIndex.Hit>, y: List<SearchIndex.Hit>): Boolean {
        if (x.size != y.size) return false
        for (i in x.indices) if (x[i].entry.id != y[i].entry.id) return false
        return true
    }

    private fun refreshEmpty() {
        val repo = a.app.recipes
        val none = resultsLoaded && repo.count == 0
        recipeCount = results.size
        a.refreshTitle()
        empty.visibility = if (results.isEmpty()) View.VISIBLE else View.GONE
        // Ingrédients et étapes pas encore dans l'index (les deux secondes après le démarrage) : on attend sa réponse.
        val waitingFull = query.isNotBlank() && !repo.index.full
        val settings = AiSettings(c)
        val offer = results.isEmpty() && resultsLoaded && !waitingFull && query.isNotBlank() &&
            settings.textReady && settings.offerRecipes && !compactCards
        generateBtn.visibility = if (offer) View.VISIBLE else View.GONE
        changeSearchBtn.visibility = if (offer) View.VISIBLE else View.GONE
        if (!offer && knob.index == GENERATE_SLOT) knob.reset()
        emptyText.text = when {
            !resultsLoaded -> tr("Chargement…")
            offer -> tr("Aucune recette adaptée")
            none && a.prefs.mode == Prefs.Mode.HARDWARE ->
                tr("Les recettes Lidl apparaîtront après la première synchronisation.\nRéglages › Recettes › Lidl › Synchroniser.")
            none -> tr("Les recettes Lidl apparaîtront après la première synchronisation, une fois Toque installé sur le robot.")
            waitingFull -> tr("Recherche dans les ingrédients…")
            selection.usage == RecipeChip.Kind.WEEK && query.isBlank() ->
                tr("Aucune recette prévue cette semaine.\nPartagez une recette Jow vers Toque depuis le téléphone, ou collez plusieurs liens sur la page d'import du robot.")
            selection.byUsage && query.isBlank() -> tr("Aucune recette cuisinée pour l'instant.\nLes recettes apparaissent ici dès leur première cuisson.")
            selection == ChipSelection.of(RecipeChip.FAVORITES) && query.isBlank() -> tr("Aucun favori pour l'instant.\nTouchez l'étoile d'une recette pour l'ajouter.")
            selection == ChipSelection.of(RecipeChip.COMMUNITY) && query.isBlank() ->
                tr("Aucune recette de la communauté pour l'instant.\nRéglages › Recettes › toqueapp.org › Synchroniser.")
            selection == ChipSelection.of(RecipeChip.USER) && query.isBlank() ->
                tr("Aucune recette perso pour l'instant.\nTouchez « Nouvelle recette », ou le crayon d'une recette Lidl pour en faire votre version.")
            selection.hasFilters -> Ui.guillemets(tr("Aucune recette avec ces filtres.\nTouchez « Toutes » pour les retirer."))
            else -> tr("Aucune recette ne correspond.\nAstuce : séparez plusieurs ingrédients par des virgules.")
        }
    }

    /** Bouton Actualiser des favoris : synchro avec toqueapp.org (compte relié ou recettes de la communauté). */
    private fun refreshFavorites() {
        val site = a.app.site
        if (!a.prefs.siteLinked && !a.prefs.siteCommunity) {
            a.toast(tr("Reliez un compte Toque (Réglages › Recettes › toqueapp.org) pour retrouver ici vos favoris du site."), Ui.WARN)
            return
        }
        if (site.busy) {
            a.toast(tr("Actualisation…"))
            return
        }
        refreshBtn?.apply { isEnabled = false; alpha = 0.5f }
        a.toast(tr("Actualisation…"))
        site.sync { r ->
            refreshBtn?.apply { isEnabled = true; alpha = 1f }
            if (r != null) a.toast(r.message, if (r.ok) Ui.OK else Ui.WARN)
        }
    }

    private fun canScrollGrid(): Boolean =
        results.isNotEmpty() && (grid.canScrollVertically(1) || grid.canScrollVertically(-1))

    private fun enterScroll() {
        browsing = true
        entryCard = 0
        knob.hide()
        framedCard = -1
        refreshFrames()
    }

    private fun firstVisibleCard(): Int {
        val first = grid.firstVisiblePosition
        val minVisible = Ui.u(if (compactCards) 40 else 146)
        for (i in 0 until grid.childCount) {
            val child = grid.getChildAt(i) ?: continue
            if (child.bottom >= minVisible) return (first + i).coerceIn(0, results.size - 1)
        }
        return first.coerceIn(0, results.size - 1)
    }

    override fun onShow() {
        // Une clé a pu être saisie ou effacée depuis : sans fournisseur pour la voix, pas de micro.
        microphoneBtn.visibility = if (AiSettings(c).speechOffered) View.VISIBLE else View.GONE
        enterScroll()
        buildChips()
        showLitChip()
        search()
        unsub = a.app.recipes.onChange { buildChips(); search() }
        if (focusSearch && !focusedOnce) {
            focusedOnce = true
            view.postDelayed(focusInput, 150)
        }
    }

    override fun onHide() {
        view.removeCallbacks(focusInput)
        view.removeCallbacks(runSearch)
        enterScroll()
        unsub?.invoke()
    }

    override fun onKnob(delta: Int): Boolean {
        if (browsing && canScrollGrid()) {
            leaveField()
            grid.smoothScrollBy(delta * Ui.u(180), 120)
            return true
        }
        browsing = false
        knob.turn(delta)
        return true
    }

    override fun onKnobPress(): Boolean {
        if (browsing && canScrollGrid()) {
            leaveField()
            browsing = false
            entryCard = firstVisibleCard()
            knob.reset()
            knob.turn(0)
            return true
        }
        knob.press()
        return true
    }

    override val wantsKnobLongPress: Boolean get() = true

    override fun onKnobLongPress(): Boolean {
        if (!browsing && canScrollGrid()) {
            enterScroll()
            return true
        }
        return false
    }

    /**
     * Level 1: rotary scrolls the list. Press enters Level 2 at [entryCard] (first visible card).
     * Level 2: forward walks through recipes; backward walks to [entryCard], then jumps into sort/chips.
     */
    private inner class ListKnob : KnobFocus.Slots {
        private val microphoneSlot = 0
        private val sourceSlot = 1
        private val sortSlot = 2
        private val newSlot = 3
        private val generateSlot = GENERATE_SLOT
        private val chipsStart = CHIPS_START
        private val chipCount: Int get() = chipViews.size
        private val cardsStart: Int get() = chipsStart + chipCount
        private val filtersShown: Boolean get() = filtersRow?.visibility == View.VISIBLE
        override val size: Int get() = cardsStart + results.size
        override fun start(): Int = when {
            results.isNotEmpty() -> cardsStart + entryCard.coerceIn(0, results.size - 1)
            filtersShown && chipCount > 0 -> chipsStart
            else -> sourceSlot
        }
        override fun usable(i: Int): Boolean = when {
            i < 0 -> false
            i == microphoneSlot -> microphoneBtn.visibility == View.VISIBLE
            i == sourceSlot || i == newSlot -> true
            i == sortSlot -> sortButton.isEnabled
            i == generateSlot -> generateBtn.visibility == View.VISIBLE && empty.visibility == View.VISIBLE
            i < cardsStart -> filtersShown
            else -> (i - cardsStart) in entryCard until results.size
        }
        override fun mark(i: Int, on: Boolean) {
            when {
                i == microphoneSlot -> KnobFocus.frame(microphoneBtn, on, 32f)
                i == sourceSlot -> KnobFocus.frame(sourceBtn, on, 32f)
                i == sortSlot -> KnobFocus.frame(sortButton, on, 32f)
                i == newSlot -> KnobFocus.frame(newRecipeBtn, on, 32f)
                i == generateSlot -> KnobFocus.frame(generateBtn, on, 30f)
                i < cardsStart -> {
                    val chip = chipViews[i - chipsStart]
                    KnobFocus.frame(chip, on, 40f, chipLit(i - chipsStart))
                    if (on) showChip(chip)
                }
                else -> {
                    val pos = i - cardsStart
                    framedCard = if (on) pos else -1
                    refreshFrames()
                    if (on) follow(pos)
                }
            }
        }
        override fun activate(i: Int) {
            when {
                i == microphoneSlot -> openVoiceSearch()
                i == sourceSlot -> openSource(byKnob = true)
                i == sortSlot -> openSort(byKnob = true)
                i == newSlot -> openNewRecipe()
                i == generateSlot -> generate()
                i < cardsStart -> visibleChipList.getOrNull(i - chipsStart)?.let { tapChip(it) }
                else -> open(i - cardsStart)
            }
        }
    }

    /** Fait défiler les pastilles pour que [chip] soit entière à l'écran. */
    private fun showChip(chip: View) {
        val left = chip.left - Ui.u(24)
        val right = chip.right + Ui.u(24) - chipScroller.width
        val x = chipScroller.scrollX
        if (left < x) chipScroller.smoothScrollTo(maxOf(0, left), 0)
        else if (right > x) chipScroller.smoothScrollTo(right, 0)
    }

    /**
     * La grille suit le cadre : la case [pos] entière à l'écran, par le plus court chemin (une rangée
     * à la fois au fil des crans, sans animation : rien ne traîne derrière la molette).
     */
    private fun follow(pos: Int) {
        var lastTop = Int.MIN_VALUE
        for (guard in 0 until 400) {
            val first = grid.firstVisiblePosition
            val child = grid.getChildAt(pos - first)
            val limit = grid.height - grid.paddingBottom
            if (child == null) {
                val row = (grid.getChildAt(0)?.height ?: Ui.u(if (compactCards) 60 else 232)) + grid.verticalSpacing
                val top = grid.getChildAt(0)?.top ?: 0
                if (top == lastTop) return
                lastTop = top
                grid.scrollListBy(if (pos < first) -row else row)
                continue
            }
            if (child.top < 0) grid.scrollListBy(child.top)
            else if (child.bottom > limit) grid.scrollListBy(child.bottom - limit)
            return
        }
    }

    /** Cadre sur la case affichée de la recette encadrée (la grille recycle ses cases). */
    private fun refreshFrames() {
        val radius = if (compactCards) 18f else 22f
        for (i in 0 until grid.childCount) {
            val child = grid.getChildAt(i) ?: continue
            KnobFocus.frame(child, grid.firstVisiblePosition + i == framedCard, radius)
        }
    }

    private fun open(pos: Int) {
        val hit = results.getOrNull(pos) ?: return
        val r = a.app.recipes.get(hit.entry.id) ?: return
        // Depuis le planning : la carte « Planifier » sur ce jour, puis retour au planning.
        if (planDay != null) PlanCard.show(a, r, planDay) { a.back() }
        else a.push(RecipeScreen(a, r, requestedServings = voiceSpec?.servings ?: 0))
    }

    /** « Aujourd'hui », « Hier », « Il y a 3 jours », puis la date. */
    private fun ago(ms: Long): String {
        val day = 86_400_000L
        val cal = java.util.Calendar.getInstance()
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0); cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0); cal.set(java.util.Calendar.MILLISECOND, 0)
        val midnight = cal.timeInMillis
        return when {
            ms >= midnight -> tr("Aujourd'hui")
            ms >= midnight - day -> tr("Hier")
            ms >= midnight - 6 * day -> tr("Il y a %d jours", ((midnight - ms) / day + 1).toInt())
            else -> java.text.SimpleDateFormat(tr("d MMM"), I18n.locale).format(java.util.Date(ms))
        }
    }

    /** Pastilles et tri gardés tant que l'appli tourne (pas d'un démarrage à l'autre). */
    private class Kept(app: Any) {
        val app = WeakReference(app)
        var selection = ChipSelection()
        var sort = RecipeSort.TITLE
    }

    private companion object {
        const val GENERATE_SLOT = 4
        const val CHIPS_START = 5
        /** Un seul fil de recherche partagé par tous les écrans Recettes. */
        val searchExec = Executors.newSingleThreadExecutor()
        private var kept: Kept? = null

        fun keptState(a: MainActivity): Kept {
            val k = kept
            if (k != null && k.app.get() === a.app) return k
            return Kept(a.app).also { kept = it }
        }
    }

    private val metaSb = StringBuilder(48)

    private fun metaOf(e: SearchIndex.Entry): String {
        val sb = metaSb
        sb.setLength(0)
        fun add(s: String) {
            if (sb.isNotEmpty()) sb.append(" · ")
            sb.append(s)
        }
        val u = a.app.recipes.usage(e.id)
        val usage = selection.usage
        if (u != null && usage == RecipeChip.Kind.FREQUENT) add(if (u.count == 1) tr("1 fois") else tr("%d fois", u.count))
        if (u != null && usage == RecipeChip.Kind.RECENT) add(ago(u.lastMs))
        // Le critère du tri en tête : la note (avec le nombre de notes), ou la durée.
        val byRating = sort == RecipeSort.RATING && usage == null
        val byTime = sort == RecipeSort.DURATION && usage == null
        if (byTime && e.totalMinutes > 0) {
            if (sb.isNotEmpty()) sb.append(" · ")
            sb.append(e.totalMinutes).append(" min")
        }
        if (e.ratingCount > 0) {
            if (sb.isNotEmpty()) sb.append(" · ")
            sb.append("★ ").append(String.format(I18n.locale, "%.1f", e.rating))
            if (byRating) sb.append(" (").append(e.ratingCount).append(')')
        }
        if (!byTime && e.totalMinutes > 0) {
            if (sb.isNotEmpty()) sb.append(" · ")
            sb.append(e.totalMinutes).append(" min")
        }
        if (e.category.isNotBlank()) add(e.category)
        return sb.toString()
    }

    /** « Perso » (ou l'auteur d'une recette à soi qui en porte un), « Mealie », ou la langue (« DE ») d'une recette venue d'une autre langue. */
    private fun badgeOf(e: SearchIndex.Entry): String {
        val lang = e.language.substringBefore('-')
        return if (e.source == RecipeSource.USER) e.author.trim().let { if (it.length > 14) it.take(13).trim() + "…" else it }.ifEmpty { tr("Perso") }
        else if (e.source == RecipeSource.MEALIE) "Mealie"
        else if (e.source == RecipeSource.TANDOOR) "Tandoor"
        else if (e.source == RecipeSource.COMMUNITY && lang == I18n.code.substringBefore('-')) ""
        else lang.uppercase()
    }

    private inner class Adapter : BaseAdapter() {
        override fun getCount() = results.size
        override fun getItem(position: Int) = results[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (compactCards) 1 else 0

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val holder = (convertView?.tag as? CardHolder)?.takeIf { it.compact == compactCards }
                ?: if (compactCards) CompactHolder(c) else Holder(c)
            holder.bind(results[position].entry)
            KnobFocus.frame(holder.root, position == framedCard, holder.frameRadius)
            return holder.root
        }
    }

    private abstract inner class CardHolder(c: Context, val compact: Boolean) {
        val root = if (compact) Ui.horizontal(c, Gravity.CENTER_VERTICAL) else Ui.vertical(c)
        val imageBox = FrameLayout(c)
        val image = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val initials = Ui.text(
            c, "", if (compact) 16f else 44f,
            if (compact) (if (Ui.light) 0x661A2332 else 0x77FFFFFF) else (if (Ui.light) 0x551A2332 else 0x55FFFFFF),
            if (compact) Ui.MEDIUM else Ui.THIN,
        )
        val title = Ui.ellipsize(Ui.text(c, "", if (compact) 17f else 18f, Ui.TEXT, Ui.MEDIUM), if (compact) 1 else 2)
        val meta = Ui.ellipsize(Ui.text(c, "", if (compact) 14f else 15f, Ui.TEXT2))
        val star = Icon(c, Icon.Kind.STAR_FILLED, if (compact) Ui.ACCENT_INK else Ui.ACCENT)
        val badge = Ui.text(c, "", if (compact) 12f else 13f, if (compact) Ui.ACCENT_INK else Ui.ON_PHOTO, Ui.MEDIUM)
        val frameRadius = if (compact) 18f else 22f
        private val imgSize = Ui.u(if (compact) 96 else 260)
        private val placeholderBg = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0, 0)).apply {
            if (compact) setCornerRadius(Ui.uf(12f))
        }
        private var lastBucket = -1

        init {
            root.tag = this
            root.background = Ui.round(Ui.SURFACE, frameRadius)
            root.layoutParams = AbsListView.LayoutParams(AbsListView.LayoutParams.MATCH_PARENT, Ui.u(if (compact) 60 else 232))
            imageBox.addView(initials, Ui.flp(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
            imageBox.addView(image, Ui.flp())
            imageBox.clipToOutline = true
            imageBox.background = placeholderBg
        }

        fun bind(e: SearchIndex.Entry) {
            title.text = e.title
            meta.text = metaOf(e)
            star.visibility = if (a.app.recipes.isFavorite(e.id)) View.VISIBLE else View.GONE
            val tag = badgeOf(e)
            badge.text = tag
            badge.visibility = if (tag.isEmpty()) View.GONE else View.VISIBLE
            val bucket = Ui.placeholderBucket(e.title)
            if (bucket != lastBucket) {
                lastBucket = bucket
                placeholderBg.colors = Ui.placeholderPair(bucket)
            }
            initials.text = Ui.initials(e.title)
            ImageLoader.load(image, a.app.recipes.imageFile(e.image), imgSize)
        }
    }

    /** Ligne compacte affichée au-dessus du clavier pendant la saisie : vignette, titre lisible et durée. */
    private inner class CompactHolder(c: Context) : CardHolder(c, compact = true) {
        init {
            root.setPadding(Ui.u(8), 0, Ui.u(12), 0)
            badge.setPadding(Ui.u(8), Ui.u(2), Ui.u(8), Ui.u(2))
            badge.background = Ui.round(Ui.ACCENT_DIM, 12f)
            imageBox.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) =
                    outline.setRoundRect(0, 0, view.width, view.height, Ui.uf(12f))
            }
            root.addView(imageBox, LinearLayout.LayoutParams(Ui.u(44), Ui.u(44)))
            val texts = Ui.vertical(c)
            texts.addView(title)
            texts.addView(meta, Ui.lp(t = 2))
            root.addView(texts, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = Ui.u(12); rightMargin = Ui.u(8) })
            root.addView(badge, Ui.lp(Ui.WRAP, Ui.WRAP, r = 6))
            root.addView(star, LinearLayout.LayoutParams(Ui.u(20), Ui.u(20)))
        }
    }

    private inner class Holder(c: Context) : CardHolder(c, compact = false) {
        init {
            badge.setPadding(Ui.u(10), Ui.u(3), Ui.u(10), Ui.u(3))
            badge.background = Ui.round(0xB3000000.toInt(), 20f)
            imageBox.addView(star, Ui.flp(Ui.u(26), Ui.u(26), Gravity.TOP or Gravity.END).apply { setMargins(0, Ui.u(10), Ui.u(10), 0) })
            imageBox.addView(badge, Ui.flp(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.START).apply { setMargins(Ui.u(10), Ui.u(10), 0, 0) })
            imageBox.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) =
                    outline.setRoundRect(0, 0, view.width, view.height + Ui.u(22), Ui.uf(22f))
            }
            root.addView(imageBox, LinearLayout.LayoutParams(Ui.MATCH, Ui.u(128)))
            root.addView(title, Ui.lp(l = 14, t = 10, r = 12))
            root.addView(meta, Ui.lp(l = 14, t = 4, r = 12))
        }
    }
}
