package app.toque

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Process
import app.toque.companion.RobotCompanion
import app.toque.core.i18n.I18n
import app.toque.core.robot.RobotProfiles
import app.toque.machine.MachineClient
import app.toque.recipes.RecipeRepo
import app.toque.ui.MainActivity
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

open class ToqueApp : Application() {
    lateinit var prefs: Prefs
        private set
    lateinit var log: Logbook
        private set
    val machine: MachineClient by lazy { MachineClient(this) }
    val recipes: RecipeRepo by lazy { RecipeRepo(this, log) }
    /** Planning de la semaine et liste de courses. */
    val plan: app.toque.plan.PlanStore by lazy { app.toque.plan.PlanStore(this) }
    /** toqueapp.org : compte relié, recettes de la communauté. */
    val site: app.toque.site.SiteAccount by lazy { app.toque.site.SiteAccount(this) }
    /** Serveur Mealie relié (recettes auto-hébergées, en lecture seule). */
    val mealie: app.toque.mealie.MealieAccount by lazy { app.toque.mealie.MealieAccount(this) }
    val tandoor: app.toque.tandoor.TandoorAccount by lazy { app.toque.tandoor.TandoorAccount(this) }
    /** Publication MQTT lecture seule vers Home Assistant. */
    val homeAssistant: HomeAssistant by lazy { HomeAssistant(this) }
    /** Recette guidée actuellement ouverte à l'écran (pour Home Assistant). */
    @Volatile var liveRecipe: Pair<app.toque.core.recipes.Recipe, Int>? = null
    /** Toque Compagnon (téléphones sur le Wi-Fi) ; processus de l'interface seulement, null s'il n'a pas pu démarrer. */
    var companion: RobotCompanion? = null
        private set

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        log = Logbook(this)
        LanguageFiles.install(this, log)
        I18n.select(I18n.resolve(prefs.language, Locale.getDefault().language).code)
        app.toque.ui.Ui.applyPreferences(prefs)
        // Robot choisi : lu par le cœur (recettes, réglages proposés), dans les deux processus.
        RobotProfiles.active = prefs.robot
        // Racines récentes absentes d'Android 6 (voir ExtraRoots), pour toutes les connexions HTTPS.
        try {
            HttpsURLConnection.setDefaultSSLSocketFactory(ExtraRoots.socketFactory(this))
        } catch (e: Exception) {
            log.write("tls", "racines supplémentaires non chargées : $e")
        }
        if (!isMainProcess()) return
        // Nouvelle langue d'interface (italien, portugais…) : le catalogue Lidl déjà téléchargé reste le même.
        app.toque.recipes.OnlineSync.keepCatalogueLanguage(this, prefs, log)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                log.crash("interface", error)
                val now = System.currentTimeMillis()
                val recent = now - prefs.lastCrashMs < 10_000
                prefs.lastCrashMs = now
                if (recent) throw error // évite une boucle de relances
                // Relance discrète de l'interface ; le processus machine, lui, continue.
                val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val pi = PendingIntent.getActivity(this, 1, intent, PendingIntent.FLAG_ONE_SHOT)
                (getSystemService(Context.ALARM_SERVICE) as AlarmManager).set(AlarmManager.RTC, System.currentTimeMillis() + 800, pi)
                Process.killProcess(Process.myPid())
                System.exit(10)
            } catch (_: Throwable) {
                previous?.uncaughtException(thread, error)
            }
        }
        log.write("interface", "démarrage")
        startBackground()
        companion = try {
            RobotCompanion(this).also {
                configureCompanion(it)
                it.start()
            }
        } catch (t: Throwable) {
            log.crash("compagnon", t)
            null
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        app.toque.ui.ImageLoader.trimMemory(level)
    }

    /** Tâches de fond réseau (heure, MQTT). Les essais d'interface (Robolectric) n'en lancent aucune. */
    protected open fun startBackground() {
        TimeSync.start(this, prefs, log)
        homeAssistant.restart()
        // Recettes Cookomix envoyées depuis le téléphone (si activé dans Réglages › Mes recettes).
        app.toque.recipes.CookomixInbox.apply(this)
    }

    /** Réglage du compagnon avant son démarrage (essais : port libre sur la boucle locale). */
    protected open fun configureCompanion(c: RobotCompanion) {}

    private fun isMainProcess(): Boolean {
        val pid = Process.myPid()
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val name = am.runningAppProcesses?.firstOrNull { it.pid == pid }?.processName ?: return true
        return name == packageName
    }

    companion object {
        fun of(c: Context): ToqueApp = c.applicationContext as ToqueApp
    }
}
