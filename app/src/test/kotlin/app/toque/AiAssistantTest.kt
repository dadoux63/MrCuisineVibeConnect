package app.toque

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Looper
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import app.toque.ai.AiClient
import app.toque.ai.AiImages
import app.toque.ai.AiSettings
import app.toque.core.ai.AiDiets
import app.toque.core.ai.AiProtocol
import app.toque.core.ai.AiProviders
import app.toque.core.ai.AiRecipes
import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.core.recipes.RecipeAdjustments
import app.toque.core.recipes.Recipe
import app.toque.core.recipes.UserRecipes
import app.toque.machine.MachineService
import app.toque.ui.MainActivity
import app.toque.ui.Ui
import app.toque.ui.screens.AiDietScreen
import app.toque.ui.screens.AiKeyScreen
import app.toque.ui.screens.AiProposalScreen
import app.toque.ui.screens.AiRequestScreen
import app.toque.ui.screens.CookScreen
import app.toque.ui.screens.MicOrb
import app.toque.ui.screens.RecipeEditScreen
import app.toque.ui.screens.RecipeScreen
import app.toque.ui.screens.RecipesScreen
import app.toque.ui.screens.SettingsScreen
import app.toque.ui.screens.VoiceSearchScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration

/**
 * Assistant IA, vu du robot, sans réseau : une recette IA ne part jamais seule (chaque réglage se
 * vérifie à chaque cuisson, rien ne s'enchaîne), la proposition passe par l'éditeur avant d'être
 * enregistrée, et les écrans de l'assistant tiennent à l'écran (captures en allemand). Les régimes choisis
 * sont annoncés avant l'envoi ; l'image d'une recette IA est réduite, rangée, et part avec la recette.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-rFR-w1024dp-h600dp-land-mdpi", application = ScreenshotApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AiAssistantTest {
    private val outDir = File(System.getProperty("toque.screenshots") ?: "build/screenshots").apply { mkdirs() }
    private lateinit var activity: MainActivity
    private var activityController: ActivityController<MainActivity>? = null
    private var serviceController: ServiceController<MachineService>? = null

    /** Ce que le modèle renvoie (schéma strict) : une soupe, deux réglages qui se suivent. */
    private val answer = """{
      "title":"Kürbissuppe ohne Sahne","servings":4,"totalMinutes":35,"difficulty":1,"language":"de",
      "ingredients":[{"name":"Hokkaido-Kürbis","qty":"600","unit":"g"},{"name":"Zwiebel","qty":"1","unit":""},
        {"name":"Gemüsebrühe","qty":"700","unit":"ml"},{"name":"Hafermilch","qty":"100","unit":"ml"}],
      "steps":[
        {"text":"Kürbis und Zwiebel in Stücke schneiden und in den Mixbehälter geben.","machine":null,"weigh":null},
        {"text":"Zerkleinern.","machine":{"seconds":10,"speed":5,"tempC":0,"reverse":false,"accessory":"blade"},"weigh":null},
        {"text":"Brühe zugeben und kochen.","machine":{"seconds":1200,"speed":1,"tempC":100,"reverse":false,"accessory":"blade"},"weigh":null},
        {"text":"Hafermilch zugeben und pürieren.","machine":{"seconds":60,"speed":5,"tempC":0,"reverse":false,"accessory":"blade"},"weigh":null}]
    }"""

    @After fun tearDown() {
        I18n.select("fr")
        try { activityController?.pause()?.stop()?.destroy() } catch (_: Throwable) {}
        try { serviceController?.destroy() } catch (_: Throwable) {}
        activityController = null
        serviceController = null
        idle(2)
    }

    private fun app(): ScreenshotApp = org.robolectric.RuntimeEnvironment.getApplication() as ScreenshotApp

    private fun idle(rounds: Int = 1) {
        repeat(rounds) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun waitFor(what: String, timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            assertTrue("attente trop longue : $what", System.currentTimeMillis() < end)
            // La recherche part après un délai (horloge de l'essai), puis répond depuis son fil.
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
            idle()
            Thread.sleep(30)
        }
    }

    private fun start(): ScreenshotApp {
        // Les essais n'ouvrent aucun port sur la machine qui les exécute : l'écran de la clé reçoit son adresse de l'essai.
        app.toque.ai.AiKeyReceiver.enabled = false
        val app = app()
        val service = Robolectric.buildService(MachineService::class.java).create().also { serviceController = it }.get()
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, MachineService::class.java),
            service.onBind(Intent(app, MachineService::class.java)))
        activity = Robolectric.buildActivity(MainActivity::class.java).setup().also { activityController = it }.get()
        waitFor("base simulée prête") { app.machine.snapshot.ready }
        return app
    }

    private fun save(app: ScreenshotApp, r: Recipe) {
        app.recipes.saveUser(r)
        waitFor("recette enregistrée") { app.recipes.index.entries.any { it.id == r.id } }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1_000))
    }

    /** Cloud activé et une clé enregistrée (son chiffre seulement : le Keystore n'existe pas dans les essais). */
    private fun assistantReady() {
        app().getSharedPreferences("toque-ai", Context.MODE_PRIVATE).edit()
            .putBoolean("cloud", true).putString("encryptedKey", "essai").commit()
        AiSettings(app()).let { assertTrue(it.speechReady && it.textReady && it.imageReady) }
    }

    /** La demande d'autorisation du micro reste sans réponse dans l'essai : Android refuserait d'office la suivante. */
    private fun forgetPermissionRequest() =
        org.robolectric.util.ReflectionHelpers.setField(android.app.Activity::class.java, activity, "mHasCurrentPermissionsRequest", false)

    /** Ce que fait la transcription quand elle revient : la suite donnée à l'écran de la voix reçoit [text]. */
    private fun transcribed(screen: VoiceSearchScreen, text: String) {
        val f = VoiceSearchScreen::class.java.getDeclaredField("onTranscript").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (f.get(screen) as (String) -> Unit)(text)
    }

    /** Un texte affiché commence par [text]. */
    private fun starting(text: String) = all(decor, TextView::class.java).any { shown(it) && it.text.startsWith(text) }

    private fun field(): EditText = all(activity.current!!.view, EditText::class.java).single()

    private val decor: View get() = activity.window.decorView

    private fun shot(name: String) {
        idle(3)
        decor.measure(View.MeasureSpec.makeMeasureSpec(1024, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY))
        decor.layout(0, 0, 1024, 600)
        val bmp = Bitmap.createBitmap(1024, 600, Bitmap.Config.ARGB_8888)
        decor.draw(Canvas(bmp))
        File(outDir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun findAll(v: View, text: String, out: MutableList<TextView> = ArrayList()): MutableList<TextView> {
        if (v is TextView && v.text.toString() == text) out += v
        if (v is ViewGroup) for (i in 0 until v.childCount) findAll(v.getChildAt(i), text, out)
        return out
    }

    private fun described(v: View, description: String, out: MutableList<View> = ArrayList()): List<View> {
        if (v.contentDescription?.toString() == description) out += v
        if (v is ViewGroup) for (i in 0 until v.childCount) described(v.getChildAt(i), description, out)
        return out
    }

    private fun <T : View> all(v: View, type: Class<T>, out: MutableList<T> = ArrayList()): List<T> {
        if (type.isInstance(v)) out += type.cast(v)!!
        if (v is ViewGroup) for (i in 0 until v.childCount) all(v.getChildAt(i), type, out)
        return out
    }

    private fun shown(v: View?): Boolean {
        var x: View? = v ?: return false
        while (x != null) {
            if (x.visibility != View.VISIBLE) return false
            x = x.parent as? View
        }
        return true
    }

    private fun findShown(text: String): TextView? = findAll(decor, text).lastOrNull { shown(it) }

    private fun buttonOf(text: String): View {
        var x: View = findShown(text) ?: throw AssertionError("texte absent : $text")
        while (!x.isClickable) x = x.parent as View
        return x
    }

    private fun cook(id: String, step: Int): CookScreen {
        activity.push(RecipeScreen(activity, activity.app.recipes.get(id)!!))
        idle()
        val cook = CookScreen(activity, activity.app.recipes.getAdjusted(id)!!, step)
        activity.push(cook)
        idle(3)
        return cook
    }

    private fun leaveCooking() {
        activity.home()
        idle(3)
    }

    /** « Aucune activation automatique du moteur ou du chauffage » : vérification à chaque cuisson, aucun enchaînement. */
    @Test fun anAiRecipeIsCheckedAtEveryCookingAndNeverChains() {
        val app = start()
        assertTrue(app.prefs.chainSteps)
        val parsed = AiProtocol.parseRecipe(answer)
        val cuire = parsed.steps[2].machine!!
        val mixer = parsed.steps[3].machine!!
        // La dernière étape n'a que son réglage pour texte : dans une recette ordinaire, elle s'enchaîne à la cuisson.
        val ai = AiRecipes.reviewedDraft(parsed.copy(steps = parsed.steps.dropLast(1) + parsed.steps[3].copy(text = mixer.summary)))
        assertNull(AiRecipes.problem(ai))
        assertTrue(ai.aiAssisted)
        val plain = ai.copy(id = "perso-soupe-ordinaire", aiGenerated = false, steps = ai.steps.map { it.copy(reviewAlone = false) })
        assertFalse(plain.aiAssisted)
        save(app, ai)
        save(app, plain)
        assertTrue("la marque IA est enregistrée avec la recette", app.recipes.get(ai.id)!!.aiAssisted)
        val chained = "Puis, enchaînés automatiquement :\n• " + mixer.summary

        // La même recette sans la marque IA : la cuisson annonce l'enchaînement.
        cook(plain.id, 2)
        assertNotNull(findShown(chained))
        leaveCooking()

        // Des vérifications gardées d'une cuisson précédente ne comptent pas pour une recette IA.
        val kept = setOf(CookScreen.stepKey(ai.id, 2) + cuire.summary, CookScreen.stepKey(ai.id, 3) + mixer.summary)
        app.prefs.reviewedSteps = kept
        val c = cook(ai.id, 2)
        assertNull(findShown(chained))
        assertNotNull(findShown("J'ai vérifié ce réglage"))
        assertFalse(buttonOf("Lancer").isEnabled)
        // La molette ne lance pas un réglage non vérifié.
        c.onKnobPress()
        idle(3)
        assertFalse(app.machine.snapshot.jobActive)

        // Vérifier ne lance rien ; « Lancer » s'ouvre pour cette étape seulement, sans enchaînement.
        buttonOf("J'ai vérifié ce réglage").performClick()
        idle(3)
        assertFalse(app.machine.snapshot.jobActive)
        assertTrue(buttonOf("Lancer").isEnabled)
        assertNull(findShown(chained))
        c.onKnob(1)
        idle(3)
        assertNotNull(findShown("J'ai vérifié ce réglage"))
        assertFalse(buttonOf("Lancer").isEnabled)
        // Rien n'est gardé : à la cuisson suivante, tout se vérifie de nouveau.
        assertEquals(kept, app.prefs.reviewedSteps)
        assertTrue(app.recipes.get(ai.id)!!.steps[2].needsReview)
        leaveCooking()
        cook(ai.id, 2)
        assertNotNull(findShown("J'ai vérifié ce réglage"))
        assertFalse(buttonOf("Lancer").isEnabled)
    }

    /** De la recherche à la recette enregistrée, en allemand ; une capture par écran de l'assistant. */
    @Test fun fromTheSearchToTheSavedRecipe() {
        val app = start()
        I18n.select("de")

        // Sans cloud ni clé : le micro est là, la création par IA n'est proposée nulle part.
        val recipes = RecipesScreen(activity)
        activity.push(recipes)
        idle(3)
        assertEquals(1, described(recipes.view, "Sprachsuche").count { shown(it) })
        all(recipes.view, EditText::class.java).single().setText("Kürbissuppe ohne Sahne")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1_000))
        idle(5)
        assertNull(findShown("KI-Rezept erstellen"))
        assertNull(findShown("Keine passenden Rezepte"))
        activity.home()
        idle(3)

        activity.push(SettingsScreen(activity, SettingsScreen.Family.AI))
        assertNotNull(findShown("Cloud-Verarbeitung"))
        // Les clés en tête de page : une ligne par fournisseur, son état, et un vrai bouton.
        assertNotNull(findShown("OpenAI"))
        assertNotNull(findShown("Mistral"))
        assertEquals(3, findAll(decor, "Kein Key").count { shown(it) })
        assertEquals(3, findAll(decor, "API-Key eingeben").count { shown(it) })
        assertNull(findShown("Key gespeichert"))
        shot("90-ki-einstellungen")
        // Le bouton ouvre la clé de ce fournisseur (ici le premier, OpenAI) : QR code pour le téléphone, ou saisie sur le robot.
        findAll(decor, "API-Key eingeben").first { shown(it) }.let { t ->
            var x: View = t
            while (!x.isClickable) x = x.parent as View
            x.performClick()
        }
        idle(3)
        val keyScreen = activity.current as AiKeyScreen
        assertEquals("API-Key OpenAI", keyScreen.title)
        assertNotNull(findShown("Kein API-Key hinterlegt."))
        assertNotNull(findShown("Sende ihn vom Handy oder gib ihn unten ein."))
        waitFor("écran de la clé sans réseau") { starting("Kein WLAN") }
        keyScreen.showCode("http://192.168.1.50:41234/k/AbCdEfGhIjKl#" + "A".repeat(43))
        idle(3)
        assertFalse(starting("Kein WLAN"))
        assertTrue(findAll(decor, "Noch gültig 5:00").any { shown(it) } || findAll(decor, "Noch gültig 4:59").any { shown(it) })
        // Rien à effacer ni à vérifier tant qu'aucune clé n'est enregistrée ; « Speichern » attend une saisie.
        assertNull(findShown("Key prüfen"))
        assertNull(findShown("API-Key löschen"))
        assertFalse(buttonOf("Speichern").isEnabled)
        field().setText("TEST-KEY-0123456789-abcdefghijklmnopqrstuvwxyz")
        assertNotNull(findShown("46 Zeichen"))
        assertTrue(buttonOf("Speichern").isEnabled)
        shot("90a-ki-api-key")
        activity.home()
        idle(3)

        // Assistant prêt : sans résultat, la recherche propose la création par IA.
        assistantReady()
        val search = RecipesScreen(activity)
        activity.push(search)
        idle(3)
        all(search.view, EditText::class.java).single().setText("Kürbissuppe ohne Sahne")
        waitFor("offre de création") { findShown("KI-Rezept erstellen") != null }
        assertNotNull(findShown("Keine passenden Rezepte"))
        shot("91-ki-suche-ohne-treffer")

        // La demande reprend la recherche, modifiable avant l'envoi ; rien ne part sans appui.
        buttonOf("KI-Rezept erstellen").performClick()
        idle(3)
        assertTrue(activity.current is AiRequestScreen)
        assertEquals("Kürbissuppe ohne Sahne", field().text.toString())
        shot("92-ki-anfrage")

        // Taper ou dicter : le micro à côté du champ ouvre la prise de voix, et la dictée s'ajoute au texte.
        val request = activity.current
        described(request!!.view, "Diktieren").single { shown(it) }.performClick()
        idle(3)
        val dictation = activity.current as VoiceSearchScreen
        assertNotNull(findShown("Sag, was du zu deiner Anfrage ergänzen möchtest."))
        transcribed(dictation, "für sechs Personen")
        idle(3)
        assertTrue(activity.current === request)
        assertEquals("Kürbissuppe ohne Sahne für sechs Personen", field().text.toString())
        forgetPermissionRequest()

        // La prise de voix : un micro, une ligne d'état, une phrase d'aide ; ni mesures, ni boutons sans usage.
        activity.push(VoiceSearchScreen(activity) { })
        idle(3)
        assertEquals(1, described(activity.current!!.view, "Aufnahme starten").count { shown(it) })
        assertNotNull(findShown("Sag, was du kochen möchtest."))
        for (gone in listOf("Anhören", "Sprache erkennen", "KI-Assistent", "Senden", "Keine Aufnahme"))
            assertNull(gone, findShown(gone))
        assertTrue(all(activity.current!!.view, TextView::class.java).none { shown(it) && (it.text.contains("dBFS") || it.text.contains("USD")) })
        shot("93-ki-sprachaufnahme")
        activity.back()
        idle(3)
        // Le même écran pour modifier une recette : son titre et sa phrase d'aide. (La demande d'autorisation
        // de l'écran précédent est restée sans réponse dans l'essai : Android refuserait d'office la suivante.)
        forgetPermissionRequest()
        activity.push(VoiceSearchScreen(activity, tr("Modifier par la voix"), tr("Dites ce qu'il faut changer dans la recette.")) { })
        idle(3)
        assertNotNull(findShown("Sag, was am Rezept geändert werden soll."))
        shot("93a-ki-per-sprache-aendern")
        activity.back()
        idle(3)

        // Micro autorisé : la prise démarre à l'ouverture. Le micro simulé ne donne que du silence : la prise
        // n'est pas envoyée, l'écran le dit et le micro propose un nouvel essai.
        shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        activity.push(VoiceSearchScreen(activity) { })
        waitFor("fin de la prise simulée", 25_000) {
            findShown("Sehr leises Signal. Geh näher ans Mikrofon.") != null || findShown("Mikrofonaufnahme fehlgeschlagen.") != null
        }
        assertNotNull(findShown("Tippe auf das Mikrofon für einen neuen Versuch."))
        assertNull(findShown("Senden"))
        shot("93b-ki-sprachaufnahme-zu-leise")
        activity.back()
        idle(3)

        // Le micro pendant la prise (halo de la voix, anneau du temps) et pendant le traitement.
        val orbs = android.widget.LinearLayout(activity).apply { setBackgroundColor(Ui.SURFACE) }
        for ((mode, level) in listOf(MicOrb.Mode.IDLE to 0f, MicOrb.Mode.LISTENING to 0.2f,
            MicOrb.Mode.LISTENING to 0.9f, MicOrb.Mode.WORKING to 0f)) {
            orbs.addView(MicOrb(activity).apply {
                this.mode = mode
                this.level = level
                elapsed = 0.4f
            }, android.widget.LinearLayout.LayoutParams(210, 210))
        }
        orbs.measure(View.MeasureSpec.makeMeasureSpec(840, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(210, View.MeasureSpec.EXACTLY))
        orbs.layout(0, 0, 840, 210)
        val strip = Bitmap.createBitmap(840, 210, Bitmap.Config.ARGB_8888)
        orbs.draw(Canvas(strip))
        File(outDir, "93d-ki-mikrofon-zustaende.png").outputStream().use { strip.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // Le halo grandit avec la voix : au bord du disque, rien à voix basse, de la couleur à voix forte.
        assertEquals(strip.getPixel(105, 20), strip.getPixel(210 + 105, 20))
        assertTrue(strip.getPixel(210 + 105, 20) != strip.getPixel(420 + 105, 20))

        // La réponse du modèle devient une proposition ; l'éditeur est le seul chemin vers l'enregistrement.
        val draft = AiProtocol.parseRecipe(answer)
        activity.replace(AiProposalScreen(activity, draft))
        assertNotNull(findShown("KI-generiert"))
        assertNotNull(findShown("Per Sprache ändern"))
        assertNotNull(findShown("Per Text ändern"))
        shot("94-ki-vorschlag")
        // Changer la proposition en l'écrivant : la demande s'ouvre vide, pour cette recette.
        buttonOf("Per Text ändern").performClick()
        idle(3)
        assertTrue(activity.current is AiRequestScreen)
        assertEquals("Mit KI ändern", activity.current!!.title)
        assertEquals("", field().text.toString())
        assertNotNull(findShown(draft.title))
        activity.back()
        idle(3)
        assertTrue(activity.current is AiProposalScreen)
        assertNull(app.recipes.get(draft.id))
        buttonOf("Prüfen und speichern").performClick()
        idle(3)
        assertTrue(activity.current is RecipeEditScreen)
        assertNull(app.recipes.get(draft.id))
        shot("95-ki-entwurf-im-editor")
        assertEquals(AiSettings.IMAGE_ASK, AiSettings(app).images)
        var imageEvents = 0
        val unsubscribe = AiImages.listen { imageEvents++ }
        buttonOf("Speichern").performClick()
        idle(3)
        // Une confirmation avant d'enregistrer.
        assertNotNull(findShown("KI-Rezept prüfen"))
        assertNull(app.recipes.get(draft.id))
        assertEquals(0, imageEvents)
        shot("96-ki-pruefen-vor-dem-speichern")
        findAll(decor, "Speichern").filter { shown(it) }.last().let { t ->
            var x: View = t
            while (!x.isClickable) x = x.parent as View
            x.performClick()
        }
        waitFor("recette IA enregistrée") { app.recipes.get(draft.id) != null }
        idle(3)
        val saved = app.recipes.get(draft.id)!!
        // Réglage par défaut : l'image, payante, est proposée après l'enregistrement ; rien ne part sans un oui.
        assertNotNull(findShown("Rezeptbild erstellen?"))
        assertNotNull(findShown("Diesmal nicht"))
        assertEquals(0, imageEvents)
        shot("96b-ki-bild-anbieten")
        buttonOf("Bild erstellen").performClick()
        idle(3)
        // La clé de l'essai est illisible : la demande s'arrête avant le réseau, la recette reste sans image et la
        // fiche propose d'en créer une.
        waitFor("demande d'image terminée") { imageEvents >= 2 && !AiImages.running(saved.id) }
        unsubscribe()
        assertTrue(app.recipes.get(draft.id)!!.image.isBlank())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(8))
        idle(3)
        assertNotNull(findShown("Tippen, um ein Bild zu erstellen"))
        assertTrue(saved.aiAssisted)
        assertTrue(UserRecipes.isAi(saved.id))
        assertEquals(listOf(false, true, true, true), saved.steps.map { it.needsReview })

        // La fiche le dit, et propose la modification par la voix.
        assertTrue(activity.current is RecipeScreen)
        assertNotNull(findShown("Per Sprache ändern"))
        shot("97-ki-rezept-gespeichert")

        // L'image à la demande : ce qui part, et à qui, avant toute demande payante.
        buttonOf("Tippen, um ein Bild zu erstellen").performClick()
        idle(3)
        assertNotNull(findShown("Rezeptbild erstellen?"))
        shot("97b-ki-bild-erstellen")
        activity.closeOverlay()
        idle(3)

        // La modification par la voix s'ouvre depuis la fiche.
        buttonOf("Per Sprache ändern").performClick()
        idle(3)
        assertTrue(activity.current is VoiceSearchScreen)
        activity.back()
        idle(3)
        forgetPermissionRequest()
        // Et par le texte : la demande vide, la recette nommée, le micro pour dicter si on préfère.
        buttonOf("Per Text ändern").performClick()
        idle(3)
        assertTrue(activity.current is AiRequestScreen)
        assertEquals("", field().text.toString())
        assertNotNull(findShown(saved.title))
        assertEquals(1, described(activity.current!!.view, "Diktieren").count { shown(it) })
        field().setText("Bitte für sechs Personen und ohne Zwiebeln")
        shot("97c-ki-per-text-aendern")
        activity.back()
        idle(3)

        // Cuisiner : la confirmation d'abord, puis l'étape à réglage demande sa vérification.
        buttonOf("Kochen").performClick()
        idle(3)
        assertNotNull(findShown("KI-Rezept prüfen"))
        assertFalse(activity.current is CookScreen)
        shot("98-ki-pruefen-vor-dem-kochen")
        activity.closeOverlay()
        activity.home()
        idle(3)
        cook(saved.id, 1)
        assertNotNull(findShown("Einstellung geprüft"))
        assertFalse(buttonOf("Starten").isEnabled)
        shot("98b-ki-kochen-einstellung-pruefen")
    }

    /**
     * Les écrans de l'assistant en anglais, pour décrire la contribution : les mêmes écrans que les essais de
     * cette classe, capturés sans rien vérifier de plus que leur présence. Les textes se cherchent par leur clé.
     */
    @Test fun theAssistantScreensInEnglish() {
        val app = start()
        I18n.select("en")
        val recipeJson = """{
          "title":"Pumpkin soup without cream","servings":4,"totalMinutes":35,"difficulty":1,"language":"en",
          "ingredients":[{"name":"Hokkaido pumpkin","qty":"600","unit":"g"},{"name":"onion","qty":"1","unit":""},
            {"name":"vegetable stock","qty":"700","unit":"ml"},{"name":"oat milk","qty":"100","unit":"ml"}],
          "steps":[
            {"text":"Cut the pumpkin and the onion into pieces and put them in the bowl.","machine":null,"weigh":null},
            {"text":"Chop.","machine":{"seconds":10,"speed":5,"tempC":0,"reverse":false,"accessory":"blade"},"weigh":null},
            {"text":"Add the stock and cook.","machine":{"seconds":1200,"speed":1,"tempC":100,"reverse":false,"accessory":"blade"},"weigh":null},
            {"text":"Add the oat milk and blend.","machine":{"seconds":60,"speed":5,"tempC":0,"reverse":false,"accessory":"blade"},"weigh":null}]
        }"""
        fun click(key: String) { buttonOf(tr(key)).performClick(); idle(3) }
        fun home() { activity.home(); idle(3) }
        val prefs = app.getSharedPreferences("toque-ai", Context.MODE_PRIVATE)

        // Les réglages sans clé, puis la clé d'un fournisseur : QR code pour le téléphone ou saisie sur le robot.
        activity.push(SettingsScreen(activity, SettingsScreen.Family.AI))
        idle(3)
        shot("en-01-settings")
        home()
        val keyScreen = AiKeyScreen(activity, AiProviders.MISTRAL)
        activity.push(keyScreen)
        idle(3)
        waitFor("écran de la clé sans réseau") { starting(tr("Pas de Wi-Fi")) }
        keyScreen.showCode("http://192.168.1.50:41234/k/AbCdEfGhIjKl#" + "A".repeat(43))
        idle(3)
        shot("en-02-api-key")
        home()

        // Deux clés, Mistral pour la voix et le texte : l'état des clés, les fournisseurs et modèles, les recettes.
        assistantReady()
        prefs.edit().putString("encryptedKey.mistral", "essai").commit()
        AiSettings(app).let { it.speechProvider = AiProviders.MISTRAL; it.textProvider = AiProviders.MISTRAL }
        activity.push(SettingsScreen(activity, SettingsScreen.Family.AI))
        idle(3)
        shot("en-03-settings-keys")
        scrollTo(tr("Modèles"))
        shot("en-04-settings-models")
        scrollTo(tr("Recettes IA"))
        shot("en-05-settings-recipes")
        home()
        AiSettings(app).let { it.speechProvider = AiProviders.OPENAI; it.textProvider = AiProviders.OPENAI }

        // Régimes et intolérances.
        activity.push(AiDietScreen(activity))
        idle(3)
        click("Végan")
        click("Sans lactose")
        click("Sans alcool")
        shot("en-06-diets")
        home()

        // La recherche sans résultat propose la création ; la demande se tape ou se dicte.
        val search = RecipesScreen(activity)
        activity.push(search)
        idle(3)
        all(search.view, EditText::class.java).single().setText("Pumpkin soup without cream")
        waitFor("offre de création") { findShown(tr("Créer une recette IA")) != null }
        shot("en-07-search-no-result")
        click("Créer une recette IA")
        assertTrue(activity.current is AiRequestScreen)
        shot("en-08-request")
        home()
        activity.push(VoiceSearchScreen(activity) { })
        idle(3)
        shot("en-09-voice")
        home()
        forgetPermissionRequest()

        // La proposition, sa relecture dans l'éditeur, la confirmation, la fiche enregistrée.
        val draft = AiProtocol.parseRecipe(recipeJson)
        activity.push(AiProposalScreen(activity, draft))
        idle(3)
        shot("en-10-proposal")
        click("Vérifier et enregistrer")
        assertTrue(activity.current is RecipeEditScreen)
        shot("en-11-editor")
        var imageEvents = 0
        val unsubscribe = AiImages.listen { imageEvents++ }
        click("Enregistrer")
        shot("en-12-confirm-before-saving")
        findAll(decor, tr("Enregistrer")).filter { shown(it) }.last().let { t ->
            var x: View = t
            while (!x.isClickable) x = x.parent as View
            x.performClick()
        }
        waitFor("recette IA enregistrée") { app.recipes.get(draft.id) != null }
        idle(3)
        // L'image, payante, est proposée : acceptée ici.
        shot("en-12b-offer-image")
        click("Créer l'image")
        waitFor("demande d'image terminée") { imageEvents >= 2 && !AiImages.running(draft.id) }
        unsubscribe()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(8))
        idle(3)
        assertTrue(activity.current is RecipeScreen)
        shot("en-13-saved-recipe")
        click("Toucher pour créer une image")
        shot("en-14-create-image")
        activity.closeOverlay()
        idle(3)
        click("Modifier par le texte")
        field().setText("For six people and without onions, please")
        shot("en-15-change-by-text")
        activity.back()
        idle(3)

        // Cuisiner : la confirmation, puis l'étape à réglage qui attend sa vérification.
        click("Cuisiner")
        shot("en-16-confirm-before-cooking")
        activity.closeOverlay()
        home()
        cook(draft.id, 1)
        shot("en-17-cooking-confirm-setting")
    }

    /**
     * La fiche d'une recette IA avec son image, en anglais. Aucune image n'est créée dans les essais : celle-ci
     * vient d'un fichier donné par TOQUE_AI_IMAGE (une image réellement créée sur un robot), et l'essai est
     * sauté sans lui. Elle passe par le même rangement que la réponse du service (réduite, puis notée dans la recette).
     */
    @Test fun anAiRecipeWithItsImageInEnglish() {
        val source = System.getenv("TOQUE_AI_IMAGE")?.let { File(it) }
        org.junit.Assume.assumeTrue("TOQUE_AI_IMAGE absent : pas de capture avec une image IA", source?.isFile == true)
        val app = start()
        I18n.select("en")
        assistantReady()
        val name = AiClient.storeImage(Base64.encodeToString(source!!.readBytes(), Base64.NO_WRAP), app.recipes.imagesDir)
        val recipe = AiRecipes.reviewedDraft(AiProtocol.parseRecipe("""{
          "title":"Transylvanian goulash","servings":4,"totalMinutes":80,"difficulty":2,"language":"en",
          "ingredients":[{"name":"onions","qty":"2","unit":""},{"name":"oil","qty":"20","unit":"g"},
            {"name":"beef, diced","qty":"600","unit":"g"},{"name":"sweet paprika","qty":"2","unit":"tbsp"},
            {"name":"tomato paste","qty":"1","unit":"tbsp"},{"name":"red pepper, in strips","qty":"1","unit":""},
            {"name":"carrots, sliced","qty":"2","unit":""},{"name":"beef stock","qty":"400","unit":"ml"}],
          "steps":[
            {"text":"Peel and quarter the onions and put them in the bowl.","machine":null,"weigh":null},
            {"text":"Chop.","machine":{"seconds":8,"speed":5,"tempC":0,"reverse":false,"accessory":"blade"},"weigh":null},
            {"text":"Add the oil and sauté.","machine":{"seconds":180,"speed":1,"tempC":100,"reverse":false,"accessory":"blade"},"weigh":null},
            {"text":"Add the beef, paprika, tomato paste, pepper, carrots and stock, then simmer.","machine":{"seconds":3600,"speed":1,"tempC":100,"reverse":true,"accessory":"blade"},"weigh":null},
            {"text":"Season with salt and pepper and serve with boiled potatoes.","machine":null,"weigh":null}]
        }"""))
        save(app, recipe)
        app.recipes.photoSaved(name)
        app.recipes.saveUser(app.recipes.get(recipe.id)!!.copy(image = name))
        waitFor("image notée dans la recette") { app.recipes.get(recipe.id)?.image == name }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1_000))
        activity.push(RecipeScreen(activity, app.recipes.get(recipe.id)!!))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
        idle(5)
        assertNull(findShown(tr("Toucher pour créer une image")))
        shot("en-18-recipe-with-ai-image")
    }

    private fun scrollTo(text: String) {
        val target = findShown(text) ?: throw AssertionError("texte absent : $text")
        var x: View? = target.parent as? View
        while (x != null && x !is ScrollView) x = x.parent as? View
        val scroll = x as ScrollView
        val r = Rect(0, 0, target.width, target.height)
        scroll.offsetDescendantRectToMyCoords(target, r)
        scroll.scrollTo(0, r.top - 20)
        idle(2)
    }

    /** Régimes et intolérances : choisis dans les réglages IA, résumés sur la page, annoncés avant chaque envoi. */
    /** Un fournisseur par fonction, une clé par fournisseur : ce qui manque est dit, avec le bouton qui y mène. */
    @Test fun providersAreChosenPerFunctionAndEachHasItsKey() {
        val app = start()
        I18n.select("de")
        val prefs = app.getSharedPreferences("toque-ai", Context.MODE_PRIVATE)
        val openai = AiProviders.OPENAI
        val mistral = AiProviders.MISTRAL

        // Ancien réglage « fournisseur désactivé » : c'est le cloud coupé, et le réglage disparaît.
        prefs.edit().putBoolean("cloud", true).putString("provider", "off").commit()
        assertFalse(AiSettings(app).cloud)
        assertFalse(prefs.contains("provider"))
        prefs.edit().putBoolean("cloud", true).putString("provider", "openai").commit()
        assertTrue(AiSettings(app).cloud)

        // Une clé Mistral seulement : rien n'est prêt tant qu'OpenAI reste le fournisseur de chaque fonction.
        prefs.edit().putString("encryptedKey.mistral", "essai").commit()
        val s = AiSettings(app)
        assertTrue(s.hasKey(mistral) && !s.hasKey(openai))
        assertSame(openai, s.speechProvider)
        assertSame(openai, s.textProvider)
        assertFalse(s.speechReady || s.textReady || s.imageReady)
        assertEquals(AiSettings.Gap.KEY, s.gap(openai))
        assertNull(s.gap(mistral))
        // La clé illisible d'un fournisseur ne sert jamais pour l'autre.
        assertNull(s.key(openai))

        // La voix chez Mistral, le texte encore chez OpenAI.
        s.speechProvider = mistral
        assertTrue(s.speechReady && !s.textReady)
        assertEquals("voxtral-mini-transcribe-3", s.transcriptionModel)
        s.transcriptionModel = "voxtral-mini-transcribe-3-1"
        // Le texte manque : l'écran de la demande le dit et mène tout droit à la clé d'OpenAI.
        activity.push(AiRequestScreen(activity, "Kürbissuppe"))
        idle(3)
        assertNotNull(findShown("Hinterlege in den KI-Einstellungen einen API-Key für OpenAI."))
        assertFalse(buttonOf("KI-Rezept erstellen").isEnabled)
        assertEquals(1, described(activity.current!!.view, "Diktieren").count { shown(it) })
        buttonOf("API-Key eingeben").performClick()
        idle(3)
        assertEquals("API-Key OpenAI", (activity.current as AiKeyScreen).title)
        activity.home()
        idle(3)

        // Le texte chez Mistral aussi : prêt, avec ses modèles ; le choix d'OpenAI est gardé à part.
        assertEquals("gpt-6.1-terra", s.textModel)
        s.textModel = "gpt-6.2-sol"
        s.textProvider = mistral
        assertTrue(s.textReady)
        assertEquals("mistral-large-4-0", s.textModel)
        assertEquals("mistral-small-latest", s.searchModel)
        s.textProvider = openai
        assertEquals("gpt-6.2-sol", s.textModel)
        assertEquals("gpt-6-luna", s.searchModel)
        s.textProvider = mistral
        assertEquals("mistral-large-4-0", s.textModel)
        // Un réglage d'une version précédente (le petit modèle ou Mistral 5 Flash, retirés du choix) revient au modèle par défaut.
        for (old in listOf("mistral-small-latest", "mistral-5-flash")) {
            prefs.edit().putString("text.mistral", old).commit()
            assertEquals("mistral-large-4-0", s.textModel)
        }
        s.textModel = "mistral-large-4-0"
        s.speechProvider = openai
        assertEquals("gpt-transcribe", s.transcriptionModel)
        s.speechProvider = mistral
        assertEquals("voxtral-mini-transcribe-3-1", s.transcriptionModel)
        // L'image reste chez OpenAI : sans sa clé, pas d'image.
        assertSame(openai, s.imageProvider)
        assertFalse(s.imageReady)

        activity.push(AiRequestScreen(activity, "Kürbissuppe"))
        idle(3)
        assertNull(findShown("API-Key eingeben"))
        assertTrue(buttonOf("KI-Rezept erstellen").isEnabled)
        assertTrue(findAll(decor, "Geschätzte Kosten: 0,0077 USD").any { shown(it) })
        activity.home()
        idle(3)

        // Les réglages : l'état de chaque clé, le fournisseur et le modèle de chaque fonction, les coûts.
        activity.push(SettingsScreen(activity, SettingsScreen.Family.AI))
        idle(3)
        assertEquals(1, findAll(decor, "Key gespeichert").count { shown(it) })
        assertEquals(2, findAll(decor, "Kein Key").count { shown(it) })
        assertNotNull(findShown("Key ändern"))
        assertNotNull(findShown("API-Key eingeben"))
        scrollTo("Modelle")
        assertNotNull(findShown("Anbieter für Sprache"))
        assertNotNull(findShown("Anbieter für Text"))
        assertNotNull(findShown("voxtral-mini-transcribe-3-1"))
        assertNotNull(findShown("mistral-large-4-0"))
        assertNotNull(findShown("Die Suche nutzt immer das kleine Modell des Anbieters (mistral-small-latest)."))
        shot("90b-ki-einstellungen-mistral")
        buttonOf("Key ändern").performClick()
        idle(3)
        assertEquals("API-Key Mistral", (activity.current as AiKeyScreen).title)
        assertNotNull(findShown("API-Key gespeichert."))
        assertNotNull(findShown("Key prüfen"))
        assertNotNull(findShown("API-Key löschen"))
        activity.home()
        idle(3)

        // Cloud coupé : c'est ce qui manque, et le bouton mène aux réglages IA.
        s.cloud = false
        assertEquals(AiSettings.Gap.CLOUD, s.gap(mistral))
        activity.push(VoiceSearchScreen(activity) { })
        idle(3)
        assertNotNull(findShown("Schalte die Cloud-Verarbeitung in den KI-Einstellungen ein."))
        assertNotNull(findShown("KI-Assistent"))
        assertNull(findShown("API-Key eingeben"))
        activity.home()
        idle(3)
        // Cloud actif mais la voix chez OpenAI sans clé : le bouton mène à cette clé.
        s.cloud = true
        s.speechProvider = openai
        activity.push(VoiceSearchScreen(activity) { })
        idle(3)
        assertNotNull(findShown("Hinterlege in den KI-Einstellungen einen API-Key für OpenAI."))
        buttonOf("API-Key eingeben").performClick()
        idle(3)
        assertEquals("API-Key OpenAI", (activity.current as AiKeyScreen).title)
        activity.home()
        idle(3)

        // Texte prêt, voix non : la fiche d'une recette IA ne propose que la modification par le texte.
        val ai = AiProtocol.parseRecipe(answer)
        save(app, ai)
        activity.push(RecipeScreen(activity, app.recipes.get(ai.id)!!))
        idle(3)
        assertNotNull(findShown("Per Text ändern"))
        assertNull(findShown("Per Sprache ändern"))
        assertNull(findShown("Tippen, um ein Bild zu erstellen"))
    }

    /** Une clé Anthropic seule : Claude est pris pour le texte sans réglage, et ce qu'il ne sait pas faire disparaît. */
    @Test fun aClaudeKeyAloneIsEnoughForTheTextAndHidesVoiceAndImages() {
        val app = start()
        I18n.select("de")
        val prefs = app.getSharedPreferences("toque-ai", android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().putBoolean("cloud", true).commit()
        val s = AiSettings(app)
        val claude = AiProviders.ANTHROPIC
        // Aucune clé : rien n'est décidé, tout reste proposé.
        assertSame(AiProviders.OPENAI, s.textProvider)
        assertTrue(s.speechOffered && s.imagesOffered)

        val recipes = RecipesScreen(activity)
        activity.push(recipes)
        idle(3)
        assertEquals(1, described(recipes.view, "Sprachsuche").count { shown(it) })

        // La clé d'Anthropic est saisie : au retour sur la recherche, le micro n'y est plus.
        val settings = SettingsScreen(activity, SettingsScreen.Family.AI)
        activity.push(settings)
        idle(3)
        prefs.edit().putString("encryptedKey.anthropic", "essai").commit()
        activity.back()
        idle(3)
        assertSame(recipes, activity.current)
        assertEquals(0, described(recipes.view, "Sprachsuche").count { shown(it) })
        assertSame(claude, s.textProvider)
        assertEquals("claude-sonnet-5-6", s.textModel)
        assertEquals("claude-haiku-5-5", s.searchModel)
        assertTrue(s.textReady)
        assertFalse(s.speechReady || s.imageReady || s.speechOffered || s.imagesOffered)
        activity.home()
        idle(3)

        // Les réglages : Claude et ses modèles, ni voix ni image.
        activity.push(SettingsScreen(activity, SettingsScreen.Family.AI))
        idle(3)
        assertNotNull(findShown("Anthropic (Claude)"))
        scrollTo("Modelle")
        assertNotNull(findShown("Anbieter für Text"))
        assertNotNull(findShown("claude-sonnet-5-6"))
        for (hidden in listOf("Anbieter für Sprache", "Sprachsuche", "Mikrofonsensitivität", "Bildmodell"))
            assertNull(hidden, findShown(hidden))
        shot("90c-ki-einstellungen-claude")
        activity.home()
        idle(3)

        // Haiku peut aussi écrire les recettes, sur choix ; le choix est gardé quand on change de fournisseur.
        s.textProvider = claude
        s.textModel = "claude-haiku-5-5"
        s.textProvider = AiProviders.OPENAI
        s.textProvider = claude
        assertEquals("claude-haiku-5-5", s.textModel)

        // Un choix fait dans les réglages passe avant la clé trouvée ; une clé OpenAI rend la voix et les images.
        s.textProvider = AiProviders.OPENAI
        assertSame(AiProviders.OPENAI, s.textProvider)
        s.textProvider = claude
        prefs.edit().putString("encryptedKey", "essai").commit()
        assertSame(claude, s.textProvider)
        assertTrue(s.speechOffered && s.imagesOffered)
        // Sans choix, la clé OpenAI d'une installation existante garde le comportement d'avant.
        prefs.edit().remove("textProvider").commit()
        assertSame(AiProviders.OPENAI, s.textProvider)
    }

    @Test fun dietsAreChosenInTheSettingsAndAnnouncedBeforeSending() {
        val app = start()
        I18n.select("de")
        assistantReady()
        assertTrue(AiSettings(app).diets.isEmpty())

        // Sans choix : la demande ne dit rien d'un régime.
        activity.push(AiRequestScreen(activity, "Kürbissuppe"))
        idle(3)
        assertNull(findAll(decor, "Berücksichtigte Ernährung: Vegan, Laktosefrei").firstOrNull { shown(it) })
        activity.home()
        idle(3)

        activity.push(SettingsScreen(activity, SettingsScreen.Family.AI))
        idle(3)
        assertNotNull(findShown("Keine Vorgaben: KI-Rezepte folgen keiner bestimmten Ernährungsweise."))
        assertNotNull(findShown("Rezeptbild erstellen"))
        assertNotNull(findShown("Bildmodell"))
        assertNotNull(findShown("Bildqualität"))
        buttonOf("Ernährung und Unverträglichkeiten").performClick()
        idle(3)
        assertTrue(activity.current is AiDietScreen)
        for (diet in AiDiets.all) assertNotNull(diet.id, findShown(diet.label))
        buttonOf("Vegan").performClick()
        buttonOf("Laktosefrei").performClick()
        buttonOf("Koscher").performClick()
        buttonOf("Koscher").performClick()
        idle(3)
        assertEquals(setOf("vegan", "lactose_free"), AiSettings(app).diets)
        shot("99-ki-ernaehrung")

        // De retour dans les réglages : le résumé suit.
        activity.back()
        idle(3)
        assertTrue(activity.current is SettingsScreen)
        assertNotNull(findShown("Vegan · Laktosefrei"))
        scrollTo("KI-Rezepte")
        shot("99b-ki-einstellungen-rezepte")
        activity.home()
        idle(3)

        // La page des régimes rouverte montre les choix enregistrés.
        activity.push(AiDietScreen(activity))
        idle(3)
        assertEquals(2, described(activity.current!!.view, "Ja").count { shown(it) })
        activity.home()
        idle(3)

        // Création comme modification : les régimes sont annoncés avant l'envoi.
        activity.push(AiRequestScreen(activity, "Kürbissuppe"))
        idle(3)
        assertNotNull(findShown("Berücksichtigte Ernährung: Vegan, Laktosefrei"))
        shot("99c-ki-anfrage-mit-ernaehrung")
        activity.home()
        idle(3)
        activity.push(AiRequestScreen(activity, "Für sechs Personen", AiProtocol.parseRecipe(answer)))
        idle(3)
        assertNotNull(findShown("Berücksichtigte Ernährung: Vegan, Laktosefrei"))
        // Ce qui part au modèle : les consignes des deux régimes, rien des autres.
        val sent = AiDiets.instructions(AiSettings(app).diets)
        assertTrue(sent.contains("- Vegan:") && sent.contains("- Lactose intolerance:") && !sent.contains("Kosher"))
    }

    /** Une recette perso enregistrée, puis la proposition IA faite à partir d'elle, jusqu'à la question « nouvelle ou remplacer ». */
    private fun proposalForAnOwnRecipe(app: ScreenshotApp): Pair<Recipe, Recipe> {
        I18n.select("de")
        assistantReady()
        val draft = AiProtocol.parseRecipe(answer)
        val own = draft.copy(id = "perso-alte-suppe", title = "Alte Suppe", aiGenerated = false, image = "alt.jpg")
        save(app, own)
        app.recipes.setAdjustments(own.id, RecipeAdjustments(note = "Notiz", servings = 6))
        activity.push(RecipeScreen(activity, app.recipes.get(own.id)!!))
        idle(3)
        activity.push(AiProposalScreen(activity, draft, app.recipes.get(own.id)))
        idle(3)
        buttonOf("Prüfen und speichern").performClick()
        idle(3)
        // Rien n'est décidé : la proposition est toujours là, avec la question.
        assertTrue(activity.current is AiProposalScreen)
        assertNotNull(findShown("Vorschlag speichern"))
        assertNotNull(findShown("Er kann ein neues Rezept werden oder „Alte Suppe“ ersetzen: Die alte Fassung ist dann weg."))
        assertNotNull(findShown("Rezept ersetzen"))
        return own to draft
    }

    /** Par défaut (le bouton mis en avant, la molette), la proposition devient une nouvelle recette : l'ancienne ne change pas. */
    @Test fun aChangedOwnRecipeIsSavedAsANewRecipeByDefault() {
        val app = start()
        val (own, draft) = proposalForAnOwnRecipe(app)
        shot("99f-ki-ersetzen-oder-neu")
        activity.overlayKnob!!.press()
        idle(3)
        val editor = activity.current
        assertTrue(editor is RecipeEditScreen)
        assertEquals(tr("Nouvelle recette"), editor!!.title)
        assertEquals("Alte Suppe", app.recipes.get(own.id)!!.title)
        assertNull(app.recipes.get(draft.id))
    }

    /** Sur demande, la proposition prend la place de la recette : même identifiant, même photo, relue et confirmée comme toute recette IA. */
    @Test fun aProposalCanReplaceTheOwnRecipeItChanges() {
        val app = start()
        val (own, draft) = proposalForAnOwnRecipe(app)
        buttonOf("Rezept ersetzen").performClick()
        idle(3)
        assertTrue(activity.current is RecipeEditScreen)
        assertEquals("Rezept ersetzen", activity.current!!.title)
        // L'éditeur seulement : la recette enregistrée n'a pas encore changé.
        assertEquals("Alte Suppe", app.recipes.get(own.id)!!.title)
        buttonOf("Speichern").performClick()
        idle(3)
        assertNotNull(findShown("KI-Rezept prüfen"))
        assertEquals("Alte Suppe", app.recipes.get(own.id)!!.title)
        findAll(decor, "Speichern").filter { shown(it) }.last().let { t ->
            var x: View = t
            while (!x.isClickable) x = x.parent as View
            x.performClick()
        }
        waitFor("recette remplacée") { app.recipes.get(own.id)?.title == draft.title }
        idle(3)
        val saved = app.recipes.get(own.id)!!
        assertEquals("alt.jpg", saved.image)
        assertTrue(saved.aiAssisted)
        assertEquals(draft.steps.map { it.text }, saved.steps.map { it.text })
        assertNull(app.recipes.get(draft.id))
        // La note reste ; le nombre de personnes retouché valait pour l'ancienne version.
        assertEquals(RecipeAdjustments(note = "Notiz"), app.recipes.adjustmentsOf(own.id))
        val page = activity.current
        assertTrue(page is RecipeScreen)
        assertEquals(own.id, (page as RecipeScreen).recipe.id)
    }

    /** Pendant qu'une recette s'écrit, l'écran compte le temps et dit à quoi s'attendre : une minute d'attente n'est pas une panne. */
    @Test fun theRequestScreenCountsTheTimeWhileARecipeIsWritten() {
        val app = start()
        I18n.select("de")
        assistantReady()
        val usual = "Das dauert oft eine Minute oder länger. Bleib auf diesem Bildschirm."
        // Le temps écoulé d'abord ; le temps de la dernière recette dès qu'il y en a eu une.
        assertEquals("Die KI schreibt das Rezept … 0:00\n$usual", AiRequestScreen.waiting(0, 0))
        assertEquals("Die KI schreibt das Rezept … 0:23\n$usual Letztes Mal: 1:07.", AiRequestScreen.waiting(23, 67))
        // Au-delà d'une minute : la demande vit toujours, et Toque dit combien il attend au plus.
        assertEquals("Die KI schreibt das Rezept … 1:05\nDas dauert länger, die Anfrage läuft aber noch. Toque wartet höchstens 3 Minuten.",
            AiRequestScreen.waiting(AiRequestScreen.LONG_SECONDS + 5, 67))
        assertEquals(180_000, AiClient.RECIPE_WAIT_MS)

        // À l'écran, à la place du coût : les deux lignes tiennent au-dessus des boutons.
        AiSettings(app).lastRecipeSeconds = 67
        assertEquals(67, AiSettings(app).lastRecipeSeconds)
        activity.push(AiRequestScreen(activity, "Kürbissuppe ohne Sahne für vier Personen"))
        idle(3)
        (activity.current as AiRequestScreen).waitingAt(23)
        idle(2)
        val shown = findShown("Die KI schreibt das Rezept … 0:23\n$usual Letztes Mal: 1:07.")
        assertNotNull(shown)
        val at = IntArray(2)
        shown!!.getLocationOnScreen(at)
        val button = buttonOf("KI-Rezept erstellen")
        val below = IntArray(2)
        button.getLocationOnScreen(below)
        assertTrue("texte au-dessus des boutons", at[1] + shown.height <= below[1])
        assertTrue("boutons à l'écran", below[1] + button.height <= 600)
        shot("99d-ki-anfrage-wartet")
        (activity.current as AiRequestScreen).waitingAt(65)
        idle(2)
        assertNotNull(findShown("Die KI schreibt das Rezept … 1:05\nDas dauert länger, die Anfrage läuft aber noch. Toque wartet höchstens 3 Minuten."))
        shot("99e-ki-anfrage-wartet-lange")
    }

    /** L'image reçue est décodée, réduite et rangée sous un nom à elle ; la fiche propose la création ; l'image part avec la recette. */
    @Test fun theRecipeImageIsReducedStoredAndLeavesWithTheRecipe() {
        val app = start()
        val dir = app.recipes.imagesDir
        fun aiImages() = dir.listFiles()!!.filter { AiRecipes.isImage(it.name) }

        // Ce que renvoie le modèle : un JPEG plus large que l'écran, en base64.
        val big = Bitmap.createBitmap(2048, 1366, Bitmap.Config.ARGB_8888)
        Canvas(big).drawColor(0xFFCC6622.toInt())
        val jpeg = ByteArrayOutputStream().also { big.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        val name = AiClient.storeImage(Base64.encodeToString(jpeg, Base64.NO_WRAP), dir)
        assertTrue(name, AiRecipes.isImage(name))
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(File(dir, name).path, bounds)
        assertEquals(1024, bounds.outWidth)
        assertEquals(683, bounds.outHeight)
        // Des octets qui ne sont pas une image : une erreur, et rien ne reste dans le dossier.
        assertTrue(runCatching { AiClient.storeImage(Base64.encodeToString(ByteArray(4000) { 7 }, Base64.NO_WRAP), dir) }.isFailure)
        assertTrue(runCatching { AiClient.storeImage("pas du base64 !", dir) }.isFailure)
        assertEquals(listOf(name), aiImages().map { it.name })
        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".part") })

        val ai = AiRecipes.reviewedDraft(AiProtocol.parseRecipe(answer))
        save(app, ai)

        // Assistant pas prêt : la fiche ne propose rien. Prêt : elle propose, et rien ne part sans confirmation.
        activity.push(RecipeScreen(activity, app.recipes.get(ai.id)!!))
        idle(3)
        assertNull(findShown("Toucher pour créer une image"))
        activity.home()
        idle(3)
        assistantReady()
        activity.push(RecipeScreen(activity, app.recipes.get(ai.id)!!))
        idle(3)
        assertNotNull(findShown("Toucher pour créer une image"))
        buttonOf("Toucher pour créer une image").performClick()
        idle(3)
        assertNotNull(findShown("Créer une image de la recette ?"))
        assertNotNull(findShown("Le titre et les ingrédients de la recette seront envoyés à OpenAI. Des frais API s'appliquent."))
        assertFalse(AiImages.running(ai.id))
        activity.home()
        idle(3)

        // La recette avec son image : plus de proposition sur la fiche.
        app.recipes.photoSaved(name)
        app.recipes.saveUser(app.recipes.get(ai.id)!!.copy(image = name))
        waitFor("image notée dans la recette") { app.recipes.get(ai.id)?.image == name }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1_000))
        assertNotNull(app.recipes.imageFile(name))
        activity.push(RecipeScreen(activity, app.recipes.get(ai.id)!!))
        idle(3)
        assertNull(findShown("Toucher pour créer une image"))
        activity.home()
        idle(3)

        // Une recette ordinaire n'est pas concernée ; la recette IA supprimée emporte son image.
        app.recipes.deleteUser(ai.id)
        waitFor("image supprimée avec la recette") { aiImages().isEmpty() }
        assertNull(app.recipes.imageFile(name))
    }
}
