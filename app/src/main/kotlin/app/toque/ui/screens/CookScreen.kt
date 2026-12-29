package app.toque.ui.screens

import app.toque.ai.AiSettings
import app.toque.ai.StepSpeech
import app.toque.core.ai.AiRecipes

import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.toque.core.companion.CookSession
import app.toque.core.companion.WaitingFor
import app.toque.core.i18n.tr
import app.toque.core.machine.Accessory
import app.toque.core.machine.EventType
import app.toque.core.machine.JobKind
import app.toque.core.machine.JobSpec
import app.toque.core.machine.JobState
import app.toque.core.machine.MachineEvent
import app.toque.core.machine.SafetyPolicy
import app.toque.core.machine.Snapshot
import app.toque.core.protocol.Mcc
import app.toque.core.recipes.PermittedSetting
import app.toque.core.recipes.Portions
import app.toque.core.time.KitchenTimerList
import app.toque.core.recipes.Recipe
import app.toque.core.recipes.RecipeFinish
import app.toque.core.recipes.Step
import app.toque.core.recipes.StepDurations
import app.toque.core.recipes.StepIngredients
import app.toque.core.recipes.StepMachine
import app.toque.core.recipes.StepProgram
import app.toque.ui.HoldButton
import app.toque.ui.Icon
import app.toque.ui.IngredientsCard
import app.toque.ui.MainActivity
import app.toque.ui.ProgressLine
import app.toque.ui.Screen
import app.toque.ui.TimerPanel
import app.toque.ui.Timers
import app.toque.ui.Ui

/**
 * Cuisine pas à pas. Chaque étape « machine » se lance d'un appui ; à la fin du programme,
 * l'étape suivante s'affiche toute seule. Les réglages qui se suivent sans geste à faire entre
 * eux partent ensemble, en un seul programme : la machine passe de l'un à l'autre sans arrêter
 * la lame (sauf changement de sens). La progression est mémorisée (reprise après coupure).
 */
class CookScreen(a: MainActivity, private val recipe: Recipe, startStep: Int) : Screen(a) {
    companion object {
        /** Début des clés gardées pour l'étape [i] de la recette [id] (« J'ai vérifié ce réglage », « Utiliser … »). */
        fun stepKey(id: String, i: Int): String = "$id|$i|"

        /** Tare au couvercle enlevé : écart toléré autour de zéro, et poids du couvercle au moins (balance sous zéro). */
        private const val LID_TARE_SLACK_G = 15
        private const val LID_MIN_G = 100

        /** Sous ce poids, rien n'a été versé (ou presque) : une pesée passée en lisant la recette n'en est pas une. */
        private const val WEIGHED_G = 10

        /**
         * Un téléphone vient d'écrire la recette [id] : aux rangs [steps], un réglage a été tapé ou changé, ou une
         * étape à réglage est arrivée d'un autre rang. Oublie toute vérification ([Prefs.reviewedSteps]) et toute
         * adaptation adoptée ([Prefs.adaptedSteps]) gardées à ces rangs, quel que soit leur réglage, pour que la
         * carte « Réglage à vérifier » revienne avant le premier lancement, même pour un réglage au même résumé
         * qu'un réglage vérifié avant à ce rang. Les autres étapes gardent les leurs. Fil principal, dans le bloc
         * qui enregistre la recette.
         */
        fun forgetConfirmations(prefs: app.toque.Prefs, id: String, steps: Collection<Int>) {
            if (steps.isEmpty()) return
            val starts = steps.map { stepKey(id, it) }
            fun keep(keys: Set<String>): Set<String> = keys.filterNot { k -> starts.any { k.startsWith(it) } }.toSet()
            val reviewed = prefs.reviewedSteps
            val r = keep(reviewed)
            if (r.size != reviewed.size) prefs.reviewedSteps = r
            val adapted = prefs.adaptedSteps
            val ad = keep(adapted)
            if (ad.size != adapted.size) prefs.adaptedSteps = ad
        }
    }

    override val title = recipe.title
    private var index = startStep.coerceIn(0, maxOf(0, recipe.steps.size - 1))
    /** Ouverture de l'écran, pour la durée affichée à la fin (seulement si la recette a été suivie depuis le début). */
    private val openedAt = SystemClock.elapsedRealtime()
    private val fromStart = index == 0
    /** « Arrêter la recette » confirmé : plus rien ne part d'ici (étape enchaînée en attente comprise). */
    private var stopped = false
    /** Change à chaque étape choisie et à chaque lancement : le passage automatique en attente est alors abandonné. */
    private var moves = 0
    private val reviewed = HashSet<Int>().apply {
        // Réglages importés déjà vérifiés lors d'une cuisson précédente de cette recette.
        if (!recipe.aiAssisted) {
            val known = a.prefs.reviewedSteps
            recipe.steps.forEachIndexed { i, st -> if (st.needsReview && reviewKey(i) in known) add(i) }
        }
    }
    /**
     * Étapes dont le réglage refusé est remplacé par le réglage permis le plus proche, adopté d'un
     * appui (« Utiliser … ») : c'est lui qui part, qui s'enchaîne et qui est décrit aux téléphones.
     */
    private val adopted = HashMap<Int, StepMachine>().apply {
        // Adoptés lors d'une cuisson précédente : repris seulement si la proposition est toujours la même.
        val known = a.prefs.adaptedSteps
        if (!recipe.aiAssisted) recipe.steps.forEachIndexed { i, st ->
            val m = st.machine ?: return@forEachIndexed
            val p = PermittedSetting.of(m) ?: return@forEachIndexed
            if (adaptKey(i, m, p) in known) {
                put(i, p)
                reviewed += i
            }
        }
    }

    /** Réglage qui partira pour l'étape [i] : l'adopté s'il y en a un, sinon celui de la recette. */
    private fun machine(i: Int): StepMachine? = adopted[i] ?: recipe.steps.getOrNull(i)?.machine
    private val aiProblem by lazy { if (recipe.aiAssisted) AiRecipes.problem(recipe) else null }
    private var speech: StepSpeech? = null
    private var speechUnavailable = false
    private var lastSpoken = -1
    /** Étape affichée pendant qu'un programme tournait : lue dès que le bol est à l'arrêt (onSnapshot). */
    private var speechWaiting = false

    private fun speakStep(manual: Boolean = false) {
        if (!AiSettings(c).speech || a.current !== this) return
        if (!manual && (speechUnavailable || lastSpoken == index)) return
        if (a.snapshot.busy || a.snapshot.jobActive) {
            if (!manual) speechWaiting = true
            return
        }
        speechWaiting = false
        val step = recipe.steps.getOrNull(index) ?: return
        val speaker = speech ?: StepSpeech(c) {
            if (!speechUnavailable || manual) a.toast(tr("Aucune voix Android hors ligne disponible pour cette langue."), Ui.WARN)
            speechUnavailable = true
        }.also { speech = it }
        val language = AiSettings(c).language
        val locale = if (language != "auto") java.util.Locale(language) else if (recipe.language.isNotBlank())
            java.util.Locale.forLanguageTag(recipe.language) else app.toque.core.i18n.I18n.locale
        lastSpoken = index
        speaker.speak(step.text.ifBlank { step.machine?.summary.orEmpty() }, locale)
    }
    /** Bip de pesée : armé tant que le poids est sous la quantité, joué une fois en l'atteignant. */
    private var weighArmed = false
    /** Tare refaite en enlevant le couvercle (#175) : étape où c'est fait (une fois), attente du poids posé. */
    private var lidTareStep = -1
    private var lidTarePending = false
    private var lastLidOpen: Boolean? = null
    /** Dernier poids lu couvercle fermé : la tare n'est refaite que si rien n'avait été versé. */
    private var closedWeightG = 0
    /** Durée écrite dans le texte des étapes à la main (« laisser reposer 10 min »), lue une fois ; 0 sans. */
    private val handSeconds: IntArray by lazy {
        IntArray(recipe.steps.size) { i -> recipe.steps[i].let { st -> if (st.machine == null) StepDurations.find(st.text) ?: 0 else 0 } }
    }
    private val finishFormat by lazy { android.text.format.DateFormat.getTimeFormat(c) }
    /** Minute de fin estimée affichée (-1 : rien, -2 : pas encore calculée). */
    private var finishShownMin = -2L
    /** Cuisson déjà comptée (« Récentes », « Les plus cuisinées ») pendant cet écran. */
    private var counted = false

    private fun countCooked() {
        if (counted) return
        counted = true
        a.app.recipes.markCooked(recipe.id)
        a.app.plan.cooked(recipe.id)
    }
    private val done = HashSet<Int>()
    private var launchedStep = -1
    /** Nom du programme lancé : un autre (cuisson à la main, téléphone) n'est pas celui de la recette. */
    private var launchedLabel = ""
    /** Étapes couvertes par le programme lancé (plusieurs quand elles sont enchaînées). */
    private var launchedCount = 1
    /** Dernière phase de la série vue à l'écran (on ne suit que les changements de phase). */
    private var seenPhase = -1
    /** Lancement accepté, programme pas encore vu dans l'état de la machine. */
    private var launchPending = false
    /** « Mixer quand même » à chaud déjà accepté pendant cette recette : pas de nouvelle question. */
    private var hotBlendOk = false
    /** Message fixe de l'étape (vérification, refus), réaffiché hors cuisson. */
    private var panelInfo = ""
    /** Poids relevé en quittant (ou en lançant) chaque étape de pesée, pour le compagnon. */
    private val weighed = HashMap<Int, Int>()
    /** Étapes dont la question « mixer à chaud » est posée à l'écran. */
    private val hotAsked = HashSet<Int>()
    /** Dernière session envoyée au compagnon (rien n'est renvoyé tant qu'elle ne change pas). */
    private var sessionKey = ""
    private var sessionEnded = false

    private lateinit var segments: LinearLayout
    private lateinit var counter: TextView
    /** « fin estimée vers 20:10 », à côté du numéro d'étape (#175). */
    private lateinit var finish: TextView
    private lateinit var text: TextView
    private lateinit var weighBox: LinearLayout
    private lateinit var weighLabel: TextView
    private lateinit var weighValue: TextView
    private lateinit var weighBar: ProgressLine
    private lateinit var panel: LinearLayout
    private lateinit var prevBtn: LinearLayout
    private lateinit var nextBtn: LinearLayout
    private lateinit var nextLabel: TextView
    private lateinit var ingredientsBtn: View

    override fun build(): View {
        val root = Ui.vertical(c)
        root.setPadding(Ui.u(24), Ui.u(4), Ui.u(24), Ui.u(18))
        segments = Ui.horizontal(c)
        root.addView(segments, Ui.lp(Ui.MATCH, Ui.u(6), b = 14))

        val body = Ui.horizontal(c, Gravity.TOP)
        val left = Ui.vertical(c)
        counter = Ui.text(c, "", 17f, Ui.TEXT2, Ui.MEDIUM).apply { letterSpacing = 0.06f }
        // « Ingrédients » à côté du numéro d'étape, sur les étapes machine (le panneau d'une étape à la main a le sien).
        val counterRow = Ui.horizontal(c)
        counterRow.addView(counter, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        finish = Ui.text(c, "", 17f, Ui.TEXT2).apply { visibility = View.GONE }
        counterRow.addView(finish, Ui.lp(Ui.WRAP, Ui.WRAP, l = 12))
        ingredientsBtn = Ui.button(c, tr("Ingrédients"), Ui.Style.GHOST, Icon.Kind.BOOK, height = 56, textSize = 17f) {
            IngredientsCard.show(a, recipe)
        }
        counterRow.addView(ingredientsBtn, Ui.lp(Ui.WRAP, Ui.WRAP, l = 12))
        if (AiSettings(c).speech) counterRow.addView(Ui.button(c, "", Ui.Style.GHOST, Icon.Kind.BELL, height = 52) {
            speakStep(manual = true)
        }.apply { contentDescription = tr("Lire l’étape") }, Ui.lp(Ui.WRAP, Ui.WRAP, l = 8))
        counterRow.minimumHeight = Ui.u(56)
        left.addView(counterRow)
        text = Ui.text(c, "", 31f, Ui.TEXT, Ui.LIGHT).apply { setLineSpacing(0f, 1.18f) }
        left.addView(Ui.scroll(c, text), LinearLayout.LayoutParams(Ui.MATCH, 0, 1f).apply { topMargin = Ui.u(4) })

        weighBox = Ui.vertical(c)
        weighBox.background = Ui.round(Ui.SURFACE, 22f)
        weighBox.setPadding(Ui.u(20), Ui.u(14), Ui.u(16), Ui.u(14))
        weighBox.isClickable = true
        weighBox.setOnClickListener {
            val ing = recipe.steps.getOrNull(index)?.weigh?.label?.takeIf { it.isNotBlank() } ?: recipe.steps.getOrNull(index)?.text?.take(30)
            a.push(ScaleScreen(a, forcedIngredient = ing))
        }
        val wRow = Ui.horizontal(c)
        wRow.addView(Icon(c, Icon.Kind.SCALE, Ui.COOL), LinearLayout.LayoutParams(Ui.u(28), Ui.u(28)).apply { rightMargin = Ui.u(12) })
        weighLabel = Ui.ellipsize(Ui.text(c, "", 18f, Ui.TEXT, Ui.MEDIUM).apply { setLineSpacing(0f, 1.15f) }, lines = 3)
        wRow.addView(weighLabel, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = Ui.u(14) })
        weighValue = Ui.text(c, "", 30f, Ui.TEXT, Ui.LIGHT)
        wRow.addView(weighValue, Ui.lp(Ui.WRAP, Ui.WRAP, r = 14))
        wRow.addView(Ui.button(c, tr("Tare"), Ui.Style.SECONDARY, height = 52) {
            val curW = a.snapshot.weightG
            if (curW > 5) {
                val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
                val ing = recipe.steps.getOrNull(index)?.weigh?.label?.takeIf { it.isNotBlank() } ?: recipe.steps.getOrNull(index)?.text?.take(30)
                ScaleScreen.recordHistory(ScaleScreen.WeightEntry(time, curW, ing))
            }
            a.machine.tare()
        })
        weighBox.addView(wRow)
        weighBar = ProgressLine(c).apply { color = Ui.COOL }
        weighBox.addView(weighBar, Ui.lp(Ui.MATCH, Ui.u(8), t = 10))
        left.addView(weighBox, Ui.lp(t = 12))

        val nav = Ui.horizontal(c)
        prevBtn = Ui.button(c, tr("Précédent"), Ui.Style.GHOST, Icon.Kind.BACK, height = 64, textSize = 20f, padH = 16) { go(index - 1) }
        nav.addView(prevBtn)
        // Au milieu, loin de « Suivant » et du Stop de la barre machine (à droite) ; demande confirmation.
        nav.addView(Ui.spacer(c, weight = 1f), LinearLayout.LayoutParams(0, 1, 1f))
        nav.addView(Ui.button(c, tr("Arrêter la recette"), Ui.Style.GHOST, Icon.Kind.STOP, height = 64, textSize = 20f, padH = 16) { askStop() })
        nav.addView(Ui.spacer(c, weight = 1f), LinearLayout.LayoutParams(0, 1, 1f))
        nextBtn = Ui.button(c, tr("Suivant"), Ui.Style.SECONDARY, Icon.Kind.CHEVRON, height = 64, textSize = 20f, padH = 16) { next() }
        nextLabel = nextBtn.getChildAt(1) as TextView
        nav.addView(nextBtn)
        left.addView(nav, Ui.lp(t = 14))

        body.addView(left, LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { rightMargin = Ui.u(22) })

        panel = Ui.vertical(c)
        panel.background = Ui.round(Ui.SURFACE, 26f)
        panel.setPadding(Ui.u(22), Ui.u(18), Ui.u(22), Ui.u(16))
        body.addView(panel, LinearLayout.LayoutParams(Ui.u(340), Ui.MATCH))
        root.addView(body, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        render()
        return root
    }

    private fun next() {
        val (title, text) = skipWarning() ?: return advance()
        a.confirm(title, text, tr("Passer"), no = tr("Rester"), spareMachineBar = true) { advance() }
    }

    /**
     * Ce que « Suivant » laisserait en plan (titre et phrase de la question) ; null : rien, ou l'option est coupée.
     * Une recette qu'on feuillette ne demande rien : ni avant le premier geste, ni après une étape passée exprès.
     */
    private fun skipWarning(): Pair<String, String>? {
        if (!a.prefs.warnSkipIncomplete) return null
        val s = a.snapshot
        if (index == launchedStep && launchedActive(s))
            return tr("Étape en cours") to tr("Le programme est encore en cours. Passer quand même à l'étape suivante ?")
        val last = (done + weighed.filterValues { it >= WEIGHED_G }.keys).filter { it < index }.maxOrNull() ?: return null
        if ((last + 1 until index).any { notRun(it) }) return null
        if (notRun(index)) return tr("Étape non lancée") to tr("Vous n'avez pas encore lancé « %s ». Passer quand même ?", machine(index)!!.summary)
        val grams = recipe.steps[index].weigh?.grams ?: 0
        if (index in done || index in weighed || grams < WEIGHED_G || !s.weightValid || s.weightG * 2 >= grams) return null
        return tr("Pesée non effectuée") to tr("La balance indique %d g (attendu : %d g). Passer quand même ?", s.weightG, grams)
    }

    /** L'étape [i] a un programme qui n'a pas tourné (le Turbo, à l'appui, n'est jamais « fait »). */
    private fun notRun(i: Int): Boolean = i !in done && machine(i).let { it != null && it.program != StepProgram.TURBO }

    private fun advance() {
        if (index >= recipe.steps.size - 1) {
            countCooked()
            noteWeighed(index)
            endSession(completed = true)
            a.prefs.guidedRecipe = ""
            a.chime(1)
            // « Bon appétit ! » et la suite : nettoyage, note, Terminer.
            val seconds = if (fromStart) ((SystemClock.elapsedRealtime() - openedAt) / 1000).toInt() else 0
            a.replace(RecipeDoneScreen(a, recipe.id, recipe.title, seconds))
        } else go(index + 1)
    }

    /** « Arrêter la recette » : confirmation d'abord (rouge), « Continuer » ne change rien. */
    private fun askStop() {
        val running = launchedActive(a.snapshot)
        a.confirm(tr("Arrêter la recette ?"),
            if (running) tr("Le programme en cours s'arrête, et la recette ne sera plus proposée sur l'accueil.")
            else tr("La recette ne sera plus proposée sur l'accueil."),
            tr("Arrêter la recette"), no = tr("Continuer"), danger = true, icon = Icon.Kind.STOP, spareMachineBar = true) { stopRecipe() }
    }

    /**
     * Arrête la recette, sans confirmation (celle de l'écran est dans [askStop] ; un téléphone pourra
     * l'appeler après la sienne) : le programme lancé par cette recette s'arrête, la session se clôt
     * comme non terminée pour les téléphones, « Reprendre » disparaît de l'accueil et l'écran se ferme.
     * La recette n'est pas comptée comme cuisinée (sauf si un de ses programmes l'avait déjà été en démarrant).
     */
    fun stopRecipe() {
        if (stopped) return
        stopped = true
        // Accepté à l'instant, le programme n'est pas encore dans l'état affiché : arrêté aussi.
        if (launchedActive(a.snapshot) || launchPending && !a.snapshot.busy) a.machine.stop()
        launchedStep = -1
        launchedCount = 1
        endSession(completed = false)
        a.prefs.guidedRecipe = ""
        a.toast(tr("Recette arrêtée"), Ui.TEXT2)
        if (a.current === this) a.back() else if (a.isOnStack(this)) a.home()
    }

    private fun go(i: Int) {
        if (i < 0 || i >= recipe.steps.size) return
        if (i > index) noteWeighed(index)
        moves++
        hotAsked.clear()
        if (recipe.aiAssisted) hotBlendOk = false
        index = i
        weighArmed = false
        lidTarePending = false
        a.prefs.guidedRecipe = recipe.id
        a.prefs.guidedStep = index
        a.app.liveRecipe = cooked() to index
        autoTare()
        render()
        speakStep()
    }

    /**
     * En arrivant sur une étape de pesée, la balance repart de zéro : on pèse ce qu'on ajoute, pas
     * le contenu déjà dans le bol. Jamais pendant un programme, ni bol retiré quand le capteur est exigé
     * (pas à l'ouverture de l'écran : une pesée reprise après coup garderait son poids).
     */
    private fun autoTare() {
        val s = a.snapshot
        if (recipe.steps.getOrNull(index)?.weigh == null || !a.prefs.autoTareSteps) return
        if (!s.ready || s.busy || (a.prefs.requireBowl && !s.bowlDetected)) return
        a.machine.tare(auto = true)
    }

    /**
     * Étape de pesée commencée couvercle fermé : en l'enlevant, la balance affiche le poids du couvercle en négatif
     * (#175, spocky). La tare est refaite une fois par étape, quand le poids s'est posé sous zéro, et seulement si
     * rien n'avait été versé couvercle fermé ni depuis. Mêmes conditions que [autoTare].
     */
    private fun lidTare(s: Snapshot, weighStep: Boolean) {
        if (!s.hasSample) return
        val opened = lastLidOpen == false && s.lidOpen
        lastLidOpen = s.lidOpen
        if (!s.lidOpen) {
            lidTarePending = false
            closedWeightG = s.weightG
            return
        }
        if (opened) lidTarePending = weighStep && a.prefs.autoTareSteps && lidTareStep != index &&
            Math.abs(closedWeightG) <= LID_TARE_SLACK_G
        if (!lidTarePending) return
        // Quelque chose a été versé : la tare l'effacerait.
        if (s.weightG > LID_TARE_SLACK_G) {
            lidTarePending = false
            return
        }
        if (s.weightG > -LID_MIN_G || !s.scaleStable || !s.ready || s.busy || (a.prefs.requireBowl && !s.bowlDetected)) return
        lidTarePending = false
        lidTareStep = index
        a.machine.tare(auto = true)
    }

    /** « fin estimée vers 20:10 » : l'heure du robot plus le temps connu qui reste ([RecipeFinish]). */
    private fun showFinish(s: Snapshot) {
        if (!::finish.isInitialized) return
        val n = recipe.steps.size
        val running = launchedActive(s)
        val left = if (n == 0) 0L else RecipeFinish.remainingSeconds(index, n, { machine(it)?.seconds ?: 0 }, { handSeconds[it] }, done,
            if (running) launchedStep until launchedStep + launchedCount else null, if (running) s.remainingMs / 1000 else 0)
        val minute = if (left <= 0 || !app.toque.TimeSync.plausible()) -1L else (System.currentTimeMillis() + left * 1000) / 60_000L
        if (minute == finishShownMin) return
        finishShownMin = minute
        if (minute < 0) {
            finish.visibility = View.GONE
            return
        }
        finish.text = tr("fin estimée vers %s", finishFormat.format(java.util.Date(minute * 60_000L)))
        finish.visibility = View.VISIBLE
    }

    private fun render() {
        val n = recipe.steps.size
        segments.removeAllViews()
        for (i in 0 until n) {
            val v = View(c)
            v.background = Ui.round(if (i < index) Ui.ACCENT else if (i == index) Ui.TEXT else Ui.SURFACE3, 4f)
            segments.addView(v, LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { if (i < n - 1) rightMargin = Ui.u(6) })
        }
        if (n == 0) {
            counter.text = ""
            ingredientsBtn.visibility = View.INVISIBLE
            text.text = tr("Cette recette ne contient pas d'étapes.")
            weighBox.visibility = View.GONE
            panel.removeAllViews()
            return
        }
        val step = recipe.steps[index]
        counter.text = tr("ÉTAPE %d SUR %d", index + 1, n)
        showFinish(a.snapshot)
        text.text = step.text.ifBlank { step.machine?.summary ?: "" }
        val w = step.weigh
        if (w != null) {
            weighLabel.text = (if (w.originalGrams > 0) tr("Pesez %d g (recette : %d g)", w.grams, w.originalGrams) else tr("Pesez %d g", w.grams)) +
                if (w.label.isNotBlank()) " · ${w.label}" else ""
        } else weighLabel.text = tr("Balance")
        weighBar.visibility = if (w != null) View.VISIBLE else View.GONE
        showWeighBox(a.snapshot)
        ingredientsBtn.visibility = if (step.machine != null && IngredientsCard.has(recipe)) View.VISIBLE else View.INVISIBLE
        Ui.setButtonEnabled(prevBtn, index > 0)
        nextLabel.text = if (index == n - 1) tr("Terminer") else tr("Suivant")
        buildPanel()
        onSnapshot(a.snapshot)
        publish()
    }

    private lateinit var startBtn: View
    /** Valeurs du réglage affiché : celles de l'étape, ou celles de la cuisson lancée (réglable depuis un téléphone). */
    private var lineTime: TextView? = null
    private var lineTemp: TextView? = null
    private var lineSpeed: TextView? = null
    private var lineDir: View? = null
    private var turboBtn: HoldButton? = null
    private var reviewBtn: View? = null
    private var panelState: TextView? = null

    private fun buildPanel() {
        panel.removeAllViews()
        turboBtn = null
        reviewBtn = null
        offerBox = null
        val orig = recipe.steps[index].machine
        if (orig == null) {
            handPanel(recipe.steps[index])
            return
        }
        val m = machine(index)!!
        // Réglage refusé pour lequel un réglage permis existe, pas encore adopté.
        val proposal = if (recipe.aiAssisted || index in adopted) null else PermittedSetting.of(orig)
        val violations = m.violations()
        val step = recipe.steps[index]
        // Réglage importé, permis, pas encore vérifié ici : « J'ai vérifié ce réglage » avant « Lancer ».
        val mustReview = mustReview(step)
        val toReview = mustReview && index !in reviewed && violations.isEmpty() && aiProblem == null
        // En réglage manuel, le titre le dit, à la place de la pastille et de la phrase sous les réglages :
        // durée, température, vitesse et sens tiennent ainsi tous au-dessus des boutons, sans rien de coupé.
        val reviewTitle = toReview && m.program == StepProgram.MANUAL
        // Haut du panneau (titre, réglages, enchaînement, avertissement) : défile s'il manque de la
        // place (barre de programme en cours affichée), les boutons restent toujours visibles en bas.
        val info = Ui.vertical(c)
        val head = Ui.horizontal(c)
        val badge = FrameLayout(c)
        badge.background = Ui.round(Ui.ACCENT_DIM, 24f)
        val kindIcon = when (m.program) {
            StepProgram.KNEAD -> Icon.Kind.KNEAD
            StepProgram.STEAM -> Icon.Kind.STEAM
            StepProgram.TOAST -> Icon.Kind.FLAME
            StepProgram.TURBO -> Icon.Kind.BOLT
            StepProgram.MANUAL, StepProgram.SLOW_COOK -> Icon.Kind.POT
            StepProgram.MIXER -> Icon.Kind.SPEED
            StepProgram.SMOOTHIE -> Icon.Kind.DROP
            StepProgram.SOUS_VIDE -> Icon.Kind.THERMO
            StepProgram.FERMENT -> Icon.Kind.TIMER
        }
        badge.addView(Icon(c, kindIcon, Ui.ACCENT_INK), Ui.flp(Ui.u(28), Ui.u(28), Gravity.CENTER))
        head.addView(badge, LinearLayout.LayoutParams(Ui.u(48), Ui.u(48)).apply { rightMargin = Ui.u(12) })
        head.addView(Ui.text(c, when (m.program) {
            StepProgram.MANUAL -> tr("Réglage machine")
            StepProgram.KNEAD -> JobKind.KNEAD.label
            StepProgram.STEAM -> JobKind.STEAM.label
            StepProgram.TOAST -> JobKind.TOAST.label
            StepProgram.TURBO -> JobKind.TURBO.label
            StepProgram.MIXER, StepProgram.SMOOTHIE, StepProgram.SOUS_VIDE, StepProgram.SLOW_COOK, StepProgram.FERMENT -> m.program.label
        }, 22f, Ui.TEXT, Ui.MEDIUM))
        // À vérifier : le titre le dit. Proposition : sans titre, la place va à ce que demande la
        // recette, au refus et au bouton.
        if (reviewTitle) info.addView(Ui.text(c, tr("Réglage à vérifier"), 20f, Ui.WARN, Ui.MEDIUM))
        else if (proposal == null) info.addView(head)
        if (index in adopted) info.addView(adaptedRow(orig, m), Ui.lp(t = 12))

        val grid = Ui.vertical(c)
        fun line(icon: Icon.Kind, label: String, value: String, color: Int = Ui.TEXT): TextView {
            val r = Ui.horizontal(c)
            r.addView(Icon(c, icon, Ui.TEXT2), LinearLayout.LayoutParams(Ui.u(22), Ui.u(22)).apply { rightMargin = Ui.u(10) })
            r.addView(Ui.text(c, label, 17f, Ui.TEXT2), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            val v = Ui.text(c, value, 24f, color, Ui.LIGHT)
            r.addView(v)
            grid.addView(r, Ui.lp(t = 10))
            return v
        }
        lineTime = null
        lineTemp = null
        lineSpeed = null
        lineDir = null
        if (proposal != null) {
            // Ce que demande la recette, en une ligne : la place reste au motif du refus et à la proposition.
            grid.addView(Ui.text(c, tr("La recette demande :"), 16f, Ui.TEXT2))
            grid.addView(Ui.text(c, PermittedSetting.asked(orig), 22f, Ui.TEXT, Ui.LIGHT).apply { setLineSpacing(0f, 1.1f) }, Ui.lp(t = 2))
        } else if (m.program == StepProgram.TURBO) {
            line(Icon.Kind.BOLT, tr("Impulsions"), if (m.pulses > 0) "× ${m.pulses}" else tr("au besoin"))
        } else {
            lineTime = line(Icon.Kind.CLOCK, tr("Durée"), Ui.duration(m.seconds))
            if (m.program == StepProgram.MANUAL) {
                lineTemp = line(Icon.Kind.THERMO, tr("Température"), if (m.tempC > 0) "${Mcc.celsiusForLevel(m.temperatureLevel)} °C" else "—",
                    if (m.tempC > 0) Ui.tempColor(m.tempC) else Ui.TEXT2)
                lineSpeed = line(Icon.Kind.SPEED, tr("Vitesse"), "${m.speed}")
                // Toujours construite : un téléphone peut passer l'étape en cours en sens inverse.
                lineDir = (line(Icon.Kind.REVERSE, tr("Sens"), tr("Inverse"), Ui.COOL).parent as View).apply {
                    visibility = if (m.reverse) View.VISIBLE else View.GONE
                }
                if (m.accessory == Accessory.WHISK) line(Icon.Kind.WHISK, tr("Accessoire"), Accessory.WHISK.label, Ui.WARN)
            }
        }
        info.addView(grid, Ui.lp(t = 6))
        val chained = if (a.prefs.chainSteps) chainLength(index) else 0
        if (chained > 0) {
            val next = (index + 1..index + chained).map { machine(it)!!.summary + if (it in adopted) " · " + tr("adapté") else "" }
            val list = next.take(4).joinToString("\n") { "• $it" } +
                if (next.size > 4) "\n" + tr("… et %d autres", next.size - 4) else ""
            info.addView(Ui.text(c, tr("Puis, enchaînés automatiquement :") + "\n" + list, 15f, Ui.TEXT2)
                .apply { setLineSpacing(0f, 1.1f) }, Ui.lp(t = 10))
        }
        panelState = Ui.text(c, "", 16f, Ui.WARN).apply { setLineSpacing(0f, 1.1f) }
        info.addView(panelState, Ui.lp(t = 12))
        panel.addView(Ui.scroll(c, info), LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))

        panelInfo = ""
        if (violations.isNotEmpty()) {
            panelInfo = if (proposal != null) tr("Refusé par la sécurité : %s.", violations.first().message)
            else tr("Réglage refusé par la sécurité : %s. Utilisez la cuisson manuelle.", violations.first().message)
        }
        if (toReview) {
            val rb = Ui.button(c, tr("J'ai vérifié ce réglage"), Ui.Style.GHOST, Icon.Kind.CHECK, height = 56, textSize = 17f) {
                reviewed += index
                if (!recipe.aiAssisted) a.prefs.reviewedSteps = a.prefs.reviewedSteps + reviewKey(index)
                // Réglage du propriétaire venu d'un téléphone (recette Mealie) : vérifié ici, il devient le sien.
                if (step.reviewAlone && !recipe.aiAssisted) a.app.recipes.confirmStepSetting(recipe.id, index, step.machine)
                buildPanel()
                onSnapshot(a.snapshot)
            }
            reviewBtn = rb
            panel.addView(rb, Ui.lp(t = 8, b = 8))
            // Les programmes gardent leur nom en titre (c'est lui qu'on vérifie) et la phrase : leur seule ligne laisse la place.
            // Tapé sur un téléphone : il n'a pas été « importé », la carte dit d'où il vient.
            if (!reviewTitle) panelInfo = if (recipe.aiAssisted) tr("Réglage IA : vérifiez-le avant de lancer.")
                else if (step.reviewAlone) tr("Réglage saisi sur le téléphone : vérifiez-le avant de lancer.")
                else tr("Réglage importé : vérifiez-le avant de lancer.")
        }
        aiProblem?.let { panelInfo = it }
        panelState?.text = panelInfo
        if (proposal != null) {
            // Au-dessus de « Lancer », pas à sa place : un double appui n'adopte pas puis ne lance pas.
            val b = Ui.button(c, tr("Utiliser %s", proposal.summary), Ui.Style.COOL, Icon.Kind.CHECK, height = 64, textSize = 18f) {
                adopt(index, orig, proposal)
            }
            (b.getChildAt(b.childCount - 1) as TextView).apply {
                gravity = Gravity.CENTER
                setLineSpacing(0f, 1.05f)
            }
            b.setPadding(Ui.u(16), Ui.u(8), Ui.u(16), Ui.u(8))
            panel.addView(b, Ui.lp(t = 8, b = 8))
        }
        if (m.program == StepProgram.TURBO) {
            val t = HoldButton(c, tr("Maintenir pour Turbo"), onDown = {
                if (!recipe.aiAssisted) a.turboDown(m.accessory)
            }, onUp = { a.machine.turboUp() })
            turboBtn = t
            startBtn = t
            panel.addView(t, Ui.lp(Ui.MATCH, Ui.u(70)))
        } else {
            startBtn = Ui.button(c, tr("Lancer"), Ui.Style.PRIMARY, Icon.Kind.PLAY, height = 66, textSize = 23f) { launch() }
            panel.addView(startBtn)
        }
        if (m.program == StepProgram.MANUAL && aiProblem == null) {
            panel.addView(Ui.button(c, tr("Ajuster à la main"), Ui.Style.GHOST, height = 46, textSize = 16f) {
                // Réglage adopté : la cuisson manuelle part de lui (sinon celui de la recette, comme avant).
                a.push(ManualScreen(a, m))
            }, Ui.lp(t = 6))
        } else if (aiProblem == null) {
            panel.addView(manualButton(46, 16f), Ui.lp(t = 6))
        }
        val blocked = violations.isNotEmpty() || aiProblem != null || (mustReview && index !in reviewed)
        Ui.setButtonEnabled(startBtn, !blocked)
    }

    /**
     * « Utiliser … » : le réglage permis le plus proche remplace celui de la recette pour cette étape.
     * Le bouton nomme le réglage : l'appui vaut vérification (« J'ai vérifié ce réglage »). Rien ne part.
     */
    private fun adopt(i: Int, from: StepMachine, to: StepMachine) {
        if (i != index || stopped || i in adopted) return
        adopted[i] = to
        reviewed += i
        a.prefs.adaptedSteps = a.prefs.adaptedSteps + adaptKey(i, from, to)
        buildPanel()
        onSnapshot(a.snapshot)
    }

    /** « Réglage adapté : vitesse 3 au lieu de 4 » ; un appui montre le réglage de la recette. */
    private fun adaptedRow(from: StepMachine, to: StepMachine): View {
        val row = Ui.horizontal(c)
        row.minimumHeight = Ui.u(56)
        row.setPadding(Ui.u(14), Ui.u(8), Ui.u(10), Ui.u(8))
        row.background = Ui.pressable(Ui.round(Ui.SURFACE2, 16f), 16f)
        row.addView(Icon(c, Icon.Kind.INFO, Ui.COOL), LinearLayout.LayoutParams(Ui.u(22), Ui.u(22)).apply { rightMargin = Ui.u(10) })
        row.addView(Ui.text(c, tr("Réglage adapté : %s", PermittedSetting.changes(from, to)), 16f, Ui.COOL).apply { setLineSpacing(0f, 1.1f) },
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        row.addView(Icon(c, Icon.Kind.CHEVRON, Ui.TEXT2), LinearLayout.LayoutParams(Ui.u(18), Ui.u(18)).apply { leftMargin = Ui.u(6) })
        row.isClickable = true
        row.setOnClickListener { showRecipeSetting(from, to) }
        return row
    }

    /** Le réglage écrit dans la recette, pourquoi il est refusé et celui qui le remplace. */
    private fun showRecipeSetting(from: StepMachine, to: StepMachine) {
        val card = Ui.card(c, 28f, Ui.SURFACE2)
        card.setPadding(Ui.u(32), Ui.u(28), Ui.u(32), Ui.u(26))
        val head = Ui.horizontal(c)
        head.addView(Icon(c, Icon.Kind.INFO, Ui.COOL), LinearLayout.LayoutParams(Ui.u(34), Ui.u(34)).apply { rightMargin = Ui.u(14) })
        head.addView(Ui.text(c, tr("Réglage de la recette"), 26f, Ui.TEXT, Ui.MEDIUM))
        card.addView(head)
        card.addView(Ui.text(c, tr("La recette demande : %s", PermittedSetting.asked(from)), 20f, Ui.TEXT), Ui.lp(t = 18))
        from.violations().firstOrNull()?.let {
            card.addView(Ui.text(c, tr("Refusé par la sécurité : %s.", it.message), 18f, Ui.WARN), Ui.lp(t = 10))
        }
        card.addView(Ui.text(c, tr("Toque utilise : %s", to.summary), 20f, Ui.TEXT), Ui.lp(t = 10))
        if (from.program == StepProgram.MANUAL)
            card.addView(Ui.text(c, Ui.guillemets(tr("Pour un autre réglage : « Ajuster à la main ».")), 17f, Ui.TEXT2), Ui.lp(t = 14))
        val row = Ui.horizontal(c, Gravity.END or Gravity.CENTER_VERTICAL)
        row.addView(Ui.button(c, tr("Fermer"), Ui.Style.SECONDARY, height = 60) { a.closeOverlay() })
        card.addView(row, Ui.lp(t = 22))
        a.showOverlay(card, 680, spareMachineBar = true)
    }

    // ------------------------------------------------------------------ étape à la main

    /** Bouton du minuteur proposé, et l'état qu'il montre (« offer » ou l'identifiant du minuteur en cours). */
    private var offerBox: FrameLayout? = null
    private var offerState = ""
    private var offerTime: TextView? = null
    private var offerSeconds = 0
    private var unsubTimers: (() -> Unit)? = null

    /** Libellé du minuteur lancé depuis l'étape [i] (le nom de la recette et le numéro de l'étape). */
    private fun timerLabel(i: Int): String = tr("Étape %d · %s", i + 1, recipe.title)

    /**
     * Étape sans réglage machine : les ingrédients qu'elle nomme (quantités adaptées), le minuteur de la
     * durée qu'elle donne, et la liste complète. Rien de reconnu : la coche, comme avant.
     */
    private fun handPanel(step: Step) {
        val all = recipe.allIngredients
        val matched = StepIngredients.mentioned(all, step.text)
        val seconds = StepDurations.find(step.text) ?: 0
        offerSeconds = seconds
        val noMachine = tr("Pas de réglage machine pour cette étape")
        if (matched.isEmpty() && seconds == 0) {
            val box = Ui.vertical(c, Gravity.CENTER)
            box.addView(Icon(c, Icon.Kind.CHECK, Ui.TEXT3), LinearLayout.LayoutParams(Ui.u(48), Ui.u(48)))
            box.addView(Ui.text(c, noMachine, 18f, Ui.TEXT2).apply { gravity = Gravity.CENTER }, Ui.lp(t = 12))
            // Pas de bouton « Étape suivante » : « Suivant », juste en dessous, passe déjà à la suite (comme la molette).
            panel.addView(box, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        } else {
            val top = Ui.horizontal(c, Gravity.TOP)
            top.addView(Icon(c, Icon.Kind.CHECK, Ui.TEXT3), LinearLayout.LayoutParams(Ui.u(18), Ui.u(18)).apply { rightMargin = Ui.u(8) })
            top.addView(Ui.ellipsize(Ui.text(c, noMachine, 16f, Ui.TEXT2), 2), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            panel.addView(top)
            if (matched.isNotEmpty()) {
                panel.addView(Ui.text(c, tr("Pour cette étape"), 20f, Ui.TEXT, Ui.MEDIUM), Ui.lp(t = 14))
                val list = Ui.vertical(c)
                for (k in matched) {
                    val i = all[k]
                    list.addView(IngredientsCard.row(c, IngredientsCard.quantity(i), IngredientsCard.name(i), i.originalQty.isNotBlank(),
                        22f, 18f, Ui.TEXT2, qtyWidth = 92))
                }
                panel.addView(Ui.scroll(c, list).apply { isFillViewport = false }, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f).apply { topMargin = Ui.u(4) })
                if (recipe.servings > 0 && matched.any { all[it].qty.isNotBlank() }) {
                    panel.addView(Ui.text(c, tr("Quantités pour %s", Portions.label(recipe.servings, recipe.servingUnit)), 16f, Ui.TEXT2), Ui.lp(t = 4))
                }
            } else {
                // Une durée seulement : en grand, comme sur la maquette.
                val box = Ui.vertical(c, Gravity.CENTER)
                box.addView(Icon(c, Icon.Kind.TIMER, Ui.ACCENT_INK), LinearLayout.LayoutParams(Ui.u(56), Ui.u(56)))
                box.addView(Ui.text(c, Ui.clock(seconds * 1000L), 44f, Ui.TEXT, Ui.LIGHT), Ui.lp(Ui.WRAP, Ui.WRAP, t = 10))
                box.addView(Ui.text(c, tr("Durée lue dans l'étape"), 16f, Ui.TEXT2), Ui.lp(Ui.WRAP, Ui.WRAP, t = 6))
                panel.addView(box, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
            }
        }
        if (seconds > 0) {
            val box = FrameLayout(c)
            offerBox = box
            offerState = ""
            panel.addView(box, Ui.lp(t = 10))
            refreshOffer()
        }
        if (IngredientsCard.has(recipe)) {
            panel.addView(Ui.button(c, tr("Tous les ingrédients"), Ui.Style.GHOST, Icon.Kind.BOOK, height = 56, textSize = 17f) {
                IngredientsCard.show(a, recipe)
            }, Ui.lp(t = 8))
        }
        panel.addView(manualButton(56, 17f), Ui.lp(t = 8))
    }

    /**
     * Cuisson manuelle par-dessus la recette (#149, raffale31 : étapes Mealie sans réglage reconnu) : le
     * retour ramène à cette même étape, la recette reste ouverte.
     */
    private fun manualButton(height: Int, size: Float): View =
        Ui.button(c, tr("Cuisson manuelle"), Ui.Style.GHOST, Icon.Kind.KNOB, height = height, textSize = size) {
            a.push(ManualScreen(a))
        }

    /** « Minuteur 30 min » à lancer, ou celui de cette étape qui tourne (un appui ouvre les minuteurs). */
    private fun refreshOffer() {
        val box = offerBox ?: return
        val timers = Timers.of(a)
        val label = timerLabel(index)
        // Par sa clé : le minuteur de l'étape reste le sien quand on lui donne un autre nom.
        val mine = timers.running.firstOrNull { it.key == label }
        val state = mine?.id?.toString() ?: "offer"
        if (state != offerState) {
            offerState = state
            box.removeAllViews()
            offerTime = null
            if (mine == null) {
                box.addView(Ui.button(c, tr("Minuteur %s", StepDurations.label(offerSeconds)), Ui.Style.PRIMARY, Icon.Kind.TIMER, height = 60, textSize = 20f) {
                    if (!timers.canAdd()) a.toast(tr("%d minuteurs au plus en même temps", KitchenTimerList.MAX), Ui.WARN)
                    else timers.start(label, offerSeconds * 1000L, key = label)
                }, Ui.flp(Ui.MATCH, Ui.WRAP))
            } else {
                val b = Ui.button(c, "", Ui.Style.SECONDARY, Icon.Kind.TIMER, height = 60, textSize = 20f) { TimerPanel.open(a) }
                val t = Ui.text(c, "", 20f, Ui.ACCENT_INK, Ui.MEDIUM)
                b.addView(t)
                offerTime = t
                box.addView(b, Ui.flp(Ui.MATCH, Ui.WRAP))
            }
        }
        if (mine != null) offerTime?.text = tr("Minuteur · %s", Ui.clock(mine.remaining(timers.now())))
    }

    override fun onShow() {
        a.app.liveRecipe = cooked() to index
        unsubTimers?.invoke()
        unsubTimers = Timers.of(a).listen { refreshOffer() }
        refreshOffer()
        if (renderOnShow) {
            renderOnShow = false
            render()
        }
        speakStep()
    }

    private fun launch() {
        if (stopped) return
        if (recipe.aiAssisted && (aiProblem != null || index !in reviewed)) return
        val first = index
        val m = machine(first) ?: return
        val series = series(first)
        val job = series ?: m.toJob(tr("Étape %d · %s", first + 1, recipe.title), hotBlendConfirmed = hotBlendOk) ?: return
        val count = series?.phases?.size ?: 1
        a.prefs.guidedRecipe = recipe.id
        a.prefs.guidedStep = first
        noteWeighed(first)
        moves++
        a.startJob(job, onHotConfirmed = { hotBlendOk = true }, onHotAsked = { hotAsked += first; publish() }) { v ->
            if (v.ok && stopped) {
                // Recette arrêtée pendant que la commande partait.
                a.machine.stop()
                return@startJob
            }
            if (v.ok) {
                countCooked()
                launchedStep = first
                launchedLabel = job.label
                launchedCount = count
                seenPhase = 0
                launchPending = !a.snapshot.busy
                hotAsked.remove(first)
            }
            publish()
        }
    }

    /**
     * Réglages enchaînés à partir de [first], réunis en un seul programme (une phase par étape) :
     * la machine passe directement au réglage suivant, sans arrêt ni nouvel appui. Uniquement
     * des réglages manuels avec le même accessoire ; sinon les étapes s'enchaînent une à une.
     */
    private fun series(first: Int): JobSpec? {
        if (recipe.aiAssisted || !a.prefs.chainSteps) return null
        val n = chainLength(first)
        if (n == 0) return null
        val machines = (first..first + n).map { machine(it) ?: return null }
        if (machines.any { it.program != StepProgram.MANUAL || it.accessory != machines[0].accessory }) return null
        val phases = machines.map { it.toJob("", hotBlendOk)?.phases?.singleOrNull() ?: return null }
        val spec = JobSpec(
            kind = JobKind.MANUAL,
            label = tr("Étapes %d à %d · %s", first + 1, first + n + 1, recipe.title),
            phases = phases,
            totalMs = phases.sumOf { it.durationMs },
            cyclic = false,
            accessory = machines[0].accessory,
            hotBlendConfirmed = hotBlendOk,
        )
        return spec.takeIf { SafetyPolicy.checkJob(it, null).isEmpty() }
    }

    /**
     * L'étape [i] continue directement la précédente : un réglage machine seul (pas de texte
     * à suivre, pas de pesée), après une autre étape machine. Le Turbo reste toujours à l'appui.
     */
    private fun continues(i: Int): Boolean {
        if (recipe.aiAssisted) return false
        val s = recipe.steps.getOrNull(i) ?: return false
        val written = s.machine ?: return false
        // Réglage tapé sur un téléphone, encore à vérifier : jamais enchaîné, il a sa propre carte. (Un réglage
        // importé à vérifier s'enchaîne comme avant : la première étape de la série le liste et se vérifie.)
        if (s.reviewAlone && s.needsReview && i !in reviewed) return false
        // Réglage adopté à la place d'un réglage refusé : il s'enchaîne ; un refusé non adopté, jamais.
        val m = machine(i) ?: return false
        val prev = machine(i - 1) ?: return false
        return m.program != StepProgram.TURBO && prev.program != StepProgram.TURBO && s.weigh == null &&
            (s.text.isBlank() || s.text == written.summary) && m.violations().isEmpty()
    }

    /** Nombre d'étapes qui s'enchaîneront après l'étape [i]. */
    private fun chainLength(i: Int): Int {
        var n = 0
        while (continues(i + n + 1)) n++
        return n
    }

    override fun onSnapshot(s: Snapshot) {
        if (s.busy) launchPending = false
        if (s.busy || s.jobActive) speech?.stop() else if (speechWaiting) speakStep()
        showSnapshot(s)
        publish()
    }

    /**
     * Bloc balance : toujours sur une étape de pesée ; sur les autres étapes, en version compacte
     * (poids et Tare, sans cible) pour peser ce qu'on ajoute, mais pas pendant un programme.
     */
    private fun showWeighBox(s: Snapshot) {
        val step = recipe.steps.getOrNull(index)
        val show = step != null && (step.weigh != null || (a.prefs.scaleOnAllSteps && !s.busy))
        val v = if (show) View.VISIBLE else View.GONE
        if (weighBox.visibility != v) weighBox.visibility = v
    }

    private fun showSnapshot(s: Snapshot) {
        val w = recipe.steps.getOrNull(index)?.weigh
        showWeighBox(s)
        if (w == null && weighBox.visibility == View.VISIBLE) weighValue.text = if (s.hasSample && !s.weightMissing) "${s.weightG} g" else "—"
        lidTare(s, w != null)
        showFinish(s)
        if (w != null) {
            weighValue.text = if (s.hasSample && !s.weightMissing) "${s.weightG} g" else "—"
            weighBar.progress = if (w.grams > 0) s.weightG.toFloat() / w.grams else 0f
            weighBar.color = if (s.weightG > w.grams * 1.05f) Ui.WARN else Ui.COOL
            if (s.weightValid && w.grams > 0) {
                // Armé seulement après avoir vu un poids sous la quantité (pas de bip en arrivant
                // sur l'étape avec un bol déjà chargé), réarmé après une tare.
                if (s.weightG < w.grams * 0.9f) weighArmed = true
                else if (weighArmed && s.weightG >= w.grams) {
                    weighArmed = false
                    a.weighBeep()
                }
            }
        }
        val running = launchedShown(s)
        if (running && launchedCount > 1 && s.phaseIndex != seenPhase &&
            s.state != JobState.FINISHED && s.state != JobState.ABORTED) {
            // Série en cours : à chaque nouveau réglage, l'écran passe à l'étape correspondante.
            seenPhase = s.phaseIndex
            val current = launchedStep + s.phaseIndex.coerceIn(0, launchedCount - 1)
            for (k in launchedStep until current) done += k
            reviewed += current
            if (current != index) {
                go(current)
                return
            }
        }
        val m = machine(index) ?: return
        val mine = running && index >= launchedStep && index < launchedStep + launchedCount
        val ps = panelState
        if (m.program != StepProgram.TURBO && ::startBtn.isInitialized) {
            startBtn.visibility = if (mine && s.state != JobState.FINISHED && s.state != JobState.ABORTED) View.GONE else View.VISIBLE
            if (s.busy && !mine) Ui.setButtonEnabled(startBtn, false)
            else if (reviewBtn == null && m.violations().isEmpty()) Ui.setButtonEnabled(startBtn,
                !s.busy && aiProblem == null && (!recipe.aiAssisted || index in reviewed))
        }
        if (!mine && ps != null) {
            if (index in done) {
                ps.setTextColor(Ui.OK)
                ps.text = tr("Étape terminée")
            } else {
                ps.setTextColor(Ui.WARN)
                ps.text = panelInfo
            }
        }
        showSettings(m, if (mine && launchedCount == 1 && s.kind == JobKind.MANUAL && s.phaseCount == 1 &&
            m.program == StepProgram.MANUAL && s.state != JobState.FINISHED && s.state != JobState.ABORTED) s else null)
        if (mine && ps != null) {
            ps.setTextColor(Ui.TEXT2)
            ps.text = when (s.state) {
                JobState.RUNNING, JobState.STARTING ->
                    if (s.preheating) tr("Préchauffage jusqu'à l'ébullition, puis %s de cuisson", Ui.clock(s.remainingMs))
                    else tr("En cours… reste %s", Ui.clock(s.remainingMs))
                JobState.STOPPING -> tr("Arrêt du moteur…")
                JobState.PAUSED -> tr("En pause")
                JobState.FINISHED -> tr("Terminé")
                JobState.ABORTED -> s.endReason
                null -> ""
            }
        }
        turboBtn?.let { t ->
            t.isEnabled = !recipe.aiAssisted && (!s.busy || s.turboActive)
            t.alpha = if (t.isEnabled) 1f else 0.35f
        }
    }

    /** Réglage affiché dans le panneau : celui de l'étape, ou celui de la cuisson en cours [job] (changé depuis un téléphone). */
    private fun showSettings(m: StepMachine, job: Snapshot?) {
        val seconds = if (job != null) (job.totalMs / 1000).toInt() else m.seconds
        val level = job?.jobTempLevel ?: m.temperatureLevel
        val speed = job?.jobSpeed ?: m.speed
        val reverse = job?.jobReverse ?: m.reverse
        lineTime?.let { setIfChanged(it, Ui.duration(seconds)) }
        lineTemp?.let {
            val t = Mcc.celsiusForLevel(level)
            setIfChanged(it, if (level > 0) "$t °C" else "—")
            it.setTextColor(if (level > 0) Ui.tempColor(t) else Ui.TEXT2)
        }
        lineSpeed?.let { setIfChanged(it, "$speed") }
        lineDir?.visibility = if (reverse && speed > 0) View.VISIBLE else View.GONE
    }

    private fun setIfChanged(t: TextView, v: String) {
        if (t.text.toString() != v) t.text = v
    }

    // ------------------------------------------------------------------ compagnon

    private fun noteWeighed(i: Int) {
        val s = a.snapshot
        if (recipe.steps.getOrNull(i)?.weigh != null && s.weightValid) weighed[i] = s.weightG
    }

    /** Le programme affiché par la base est celui lancé depuis cette recette (terminé ou arrêté compris). */
    private fun launchedShown(s: Snapshot): Boolean = launchedStep >= 0 && s.jobActive && s.jobLabel == launchedLabel

    /** Le programme lancé depuis cette recette est en cours (ni terminé ni arrêté). */
    private fun launchedActive(s: Snapshot): Boolean =
        launchedShown(s) && s.state != JobState.FINISHED && s.state != JobState.ABORTED

    /** Ce que le robot attend de la personne en ce moment. */
    private fun waitingFor(s: Snapshot): WaitingFor {
        val step = recipe.steps[index]
        return when {
            launchedActive(s) -> if (s.state == JobState.PAUSED) WaitingFor.RESUME else WaitingFor.NOTHING
            index == recipe.steps.size - 1 && index in done -> WaitingFor.FINISH
            step.weigh != null && index !in weighed -> WaitingFor.WEIGH
            step.machine != null && index !in done -> if (index in hotAsked) WaitingFor.HOT_BLEND else WaitingFor.LAUNCH
            else -> WaitingFor.HAND
        }
    }

    /** Pesée, étape à la main, étape à lancer, mixage à chaud à confirmer ou fin de recette. */
    override val cookWaiting: Boolean
        get() = !sessionEnded && recipe.steps.isNotEmpty() &&
            waitingFor(a.snapshot).let { it != WaitingFor.NOTHING && it != WaitingFor.RESUME }

    /** Ce que le robot attend en ce moment, et les étapes couvertes par le programme lancé. */
    private fun publish() {
        val hub = a.app.companion?.hub ?: return
        if (sessionEnded || recipe.steps.isEmpty()) return
        val s = a.snapshot
        val active = launchedActive(s)
        val running = if (active) (launchedStep until launchedStep + launchedCount).toList() else emptyList()
        val waitingFor = waitingFor(s)
        val key = "$index|${done.sorted()}|$running|$waitingFor|${weighed.toSortedMap()}|${hotAsked.sorted()}|${adopted.keys.sorted()}|${reviewed.sorted()}"
        if (key == sessionKey) return
        sessionKey = key
        try {
            hub.updateSession(CookSession.of(cooked(), index, HashSet(done), running, waitingFor, HashMap(weighed), HashSet(hotAsked)))
        } catch (t: Throwable) {
            a.app.log.write("compagnon", "session : $t")
        }
    }

    /** [resumable] : la recette reste proposée sur l'accueil (« Reprendre ») ; les téléphones la voient en attente. */
    private fun endSession(completed: Boolean, resumable: Boolean = false) {
        if (sessionEnded) return
        sessionEnded = true
        a.app.liveRecipe = null
        try {
            a.app.companion?.hub?.endSession(completed, resumable)
        } catch (t: Throwable) {
            a.app.log.write("compagnon", "fin de session : $t")
        }
    }

    /**
     * Écran quitté (retour, accueil) : la recette n'est plus suivie à l'écran, la session se clôt
     * pour les téléphones. Recouvert par un autre écran (« Ajuster à la main »), elle continue.
     */
    override fun onHide() {
        speech?.close()
        speech = null
        unsubTimers?.invoke()
        unsubTimers = null
        view.post { if (!a.isOnStack(this)) endSession(completed = false, resumable = a.prefs.guidedRecipe == recipe.id) }
    }

    override fun onAppPause() { speech?.stop() }

    /**
     * La recette telle qu'elle cuit, pour les téléphones : les réglages adoptés à la place des
     * réglages refusés, et plus de « à vérifier » sur un réglage déjà vérifié ici (« J'ai vérifié ce
     * réglage », ou l'appui sur « Utiliser … » qui nomme le réglage).
     */
    private fun cooked(): Recipe = if (adopted.isEmpty() && reviewed.isEmpty() && a.prefs.confirmImportedSteps) recipe else recipe.copy(steps = recipe.steps.mapIndexed { i, st ->
        val m = adopted[i]
        when {
            m != null -> st.copy(machine = m, needsReview = false)
            st.needsReview && (i in reviewed || !mustReview(st)) -> st.copy(needsReview = false)
            else -> st
        }
    })

    /**
     * Le réglage de [st] se vérifie avant son lancement. Pour un réglage importé, c'est au choix (Réglages › Cuisson) ;
     * pour une recette de l'IA ou un réglage tapé sur un téléphone, toujours.
     */
    private fun mustReview(st: Step): Boolean = recipe.aiAssisted || st.needsReview && (st.reviewAlone || a.prefs.confirmImportedSteps)

    /** Réglage en clair, indépendant de la langue (la clé des réglages adoptés). */
    private fun code(m: StepMachine): String =
        "${m.program.key}/${m.seconds}/${m.speed}/${m.tempC}/${if (m.reverse) 1 else 0}/${m.accessory.name}/${m.pulses}"

    private fun adaptKey(i: Int, from: StepMachine, to: StepMachine): String = stepKey(recipe.id, i) + "${code(from)}>${code(to)}"

    private fun reviewKey(i: Int): String = stepKey(recipe.id, i) + (recipe.steps[i].machine?.summary ?: "")

    /** Fin du programme lancé depuis cette recette (l'évènement porte le nom du programme). */
    private fun finishesLaunched(e: MachineEvent): Boolean =
        e.type == EventType.JOB_FINISHED && launchedStep >= 0 && e.message == launchedLabel

    /** Le programme qui se termine est le dernier réglage machine de la recette. */
    private fun endsRecipe(e: MachineEvent): Boolean {
        if (!finishesLaunched(e)) return false
        if (index < launchedStep || index >= launchedStep + launchedCount) return false
        val finished = launchedStep + launchedCount - 1
        return (finished + 1 until recipe.steps.size).none { recipe.steps[it].machine != null }
    }

    override fun ownsFinishSound(e: MachineEvent): Boolean = endsRecipe(e)

    /** Étape finie sous un autre écran : à redessiner au retour. */
    private var renderOnShow = false

    /** Recouverte (balance, minuteurs…) : l'étape finie est notée faite, mais ni son, ni tare, ni voix, ni suite sous l'autre écran. */
    fun onCoveredEvent(e: MachineEvent) {
        if (!finishesLaunched(e) || index < launchedStep || index >= launchedStep + launchedCount) return
        val finished = launchedStep + launchedCount - 1
        for (k in launchedStep..finished) done += k
        launchedStep = -1
        launchedCount = 1
        if (index != finished) {
            index = finished
            a.prefs.guidedStep = index
            hotAsked.clear()
            weighArmed = false
            lidTarePending = false
        }
        moves++
        // Redessinée au retour seulement : le dessin peut tarer ou biper.
        renderOnShow = true
        publish()
    }

    override fun onEvent(e: MachineEvent) {
        if (endsRecipe(e)) a.recipeDoneSound()
        if (finishesLaunched(e) && index >= launchedStep && index < launchedStep + launchedCount) {
            val finished = launchedStep + launchedCount - 1
            for (k in launchedStep..finished) done += k
            launchedStep = -1
            launchedCount = 1
            if (index != finished) go(finished)
            // Étapes non réunissables en un programme (vapeur puis réglage…) : la suivante part seule.
            val chain = !recipe.aiAssisted && a.prefs.chainSteps && continues(finished + 1)
            val move = moves
            view.postDelayed({
                if (index == finished && !stopped) {
                    a.machine.clearFinished()
                    // Recette quittée, étape choisie ou relancée entre-temps : elle n'avance plus.
                    if (move == moves && a.isOnStack(this) && index < recipe.steps.size - 1) {
                        // Étape enchaînée : le réglage a été vu avec la première étape de la série.
                        if (chain) reviewed += finished + 1
                        go(finished + 1)
                        // Recouverte (écran, fenêtre, autre appli) : l'étape attend un appui.
                        if (chain && a.isUncovered(this)) launch()
                    }
                }
            }, if (chain) 400L else 1_500L)
        }
    }

    override fun onKnob(delta: Int): Boolean {
        go(index + delta)
        return true
    }

    override fun onKnobPress(): Boolean {
        val m = machine(index)
        if (m == null) next() else if (m.program != StepProgram.TURBO && startBtn.isEnabled && startBtn.visibility == View.VISIBLE) launch()
        return true
    }
}
