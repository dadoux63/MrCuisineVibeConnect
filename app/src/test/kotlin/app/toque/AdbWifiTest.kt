package app.toque

import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.ConnectivityManager
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.TextView
import app.toque.adb.AdbWifi
import app.toque.adb.AdbWifiJob
import app.toque.core.i18n.I18n
import app.toque.core.machine.RootShell
import app.toque.machine.MachineService
import app.toque.recipes.BootReceiver
import app.toque.ui.MainActivity
import app.toque.ui.Ui
import app.toque.ui.screens.AdbWifiScreen
import app.toque.ui.screens.SettingsScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * ADB par Wi-Fi (#63) : le parseur des tables TCP du noyau, la case de Réglages › Avancé, l'écran sur celui du robot
 * (1024×600) dans les 7 langues, et la remise à zéro du démarrage. Les essais n'ont pas root : un faux robot répond
 * aux commandes ([AdbWifi.shell]) comme le ferait Android (propriétés, `adbd`, `/proc/net/tcp*`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-rFR-w1024dp-h600dp-land-mdpi", application = ScreenshotApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AdbWifiTest {
    private val outDir = File(System.getProperty("toque.screenshots") ?: "build/screenshots").apply { mkdirs() }
    private lateinit var activity: MainActivity
    private var activityController: ActivityController<MainActivity>? = null
    private var serviceController: ServiceController<MachineService>? = null
    private val robot = FakeRobot()
    private val app get() = RuntimeEnvironment.getApplication() as ScreenshotApp

    /** Le robot vu par les commandes root : deux propriétés, `adbd` qui écoute ou non sur 5555. */
    private class FakeRobot {
        @Volatile var root = true
        /** `setprop` sans effet sur `adbd` (une activation qui échoue). */
        @Volatile var stuck = false
        @Volatile var service = ""
        @Volatile var persist = ""
        @Volatile var listening = false
        @Volatile var restarts = 0
        /** Retient la commande tant qu'il n'est pas ouvert : l'écran se voit pendant qu'elle tourne. */
        @Volatile var hold: CountDownLatch? = null
        val commands: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())

        fun run(command: String): RootShell.Result {
            commands += command
            if (!root) return RootShell.Result(1, "", "su: permission denied")
            hold?.await(10, TimeUnit.SECONDS)
            when {
                command.contains("echo RESET") -> {
                    if ((persist.isEmpty() || persist == "-1") && (service.isEmpty() || service == "-1")) return RootShell.Result(0, "", "")
                    persist = "-1"; service = "-1"; listening = false; restarts++
                    return RootShell.Result(0, "RESET\n", "")
                }
                command.contains("setprop service.adb.tcp.port 5555") -> {
                    persist = "-1"; service = "5555"; restarts++
                    if (!stuck) listening = true
                }
                command.contains("setprop service.adb.tcp.port -1") -> {
                    persist = "-1"; service = "-1"; restarts++
                    if (!stuck) listening = false
                }
            }
            return RootShell.Result(0, "U=0\nS=$service\nP=$persist\nA=running\n${AdbWifi.TCP_MARK}\n" + table(listening), "")
        }
    }

    @Before fun fakes() {
        AdbWifi.shell = { command, _ -> robot.run(command) }
    }

    @After fun tearDown() {
        val end = System.currentTimeMillis() + 10_000
        while ((AdbWifiJob.running || AdbWifiJob.checking) && System.currentTimeMillis() < end) idle()
        AdbWifiJob.reset()
        AdbWifi.forget()
        ScreenshotApp.wifi = "192.168.0.12"
        I18n.select("fr")
        try { activityController?.pause()?.stop()?.destroy() } catch (_: Throwable) {}
        try { serviceController?.destroy() } catch (_: Throwable) {}
        activityController = null
        serviceController = null
        idle(2)
    }

    // ------------------------------------------------------------------ outils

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
            idle()
            Thread.sleep(30)
        }
    }

    private fun shot(name: String) {
        idle(3)
        val root = activity.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(1024, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1024, 600)
        val bmp = Bitmap.createBitmap(1024, 600, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File(outDir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun start() {
        val service = Robolectric.buildService(MachineService::class.java).create().also { serviceController = it }.get()
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, MachineService::class.java),
            service.onBind(Intent(app, MachineService::class.java)))
        activity = Robolectric.buildActivity(MainActivity::class.java).setup().also { activityController = it }.get()
        waitFor("base simulée prête") { app.machine.snapshot.ready }
    }

    private fun findText(v: View, text: String): TextView? {
        if (v is TextView && v.text.toString() == text) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) findText(v.getChildAt(i), text)?.let { return it }
        return null
    }

    private fun texts(v: View, out: MutableList<TextView> = ArrayList()): List<TextView> {
        if (v is TextView) out += v
        if (v is ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), out)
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

    private fun onScreen(root: View, text: String) = texts(root).any { it.text.toString() == text && shown(it) }

    private fun clickable(root: View, text: String): View {
        var v: View = findText(root, text) ?: throw AssertionError("texte absent : $text")
        while (!v.isClickable) v = v.parent as View
        return v
    }

    private fun click(root: View, text: String) {
        clickable(root, text).performClick()
        idle(3)
    }

    /** L'interrupteur de l'écran : la piste dit « Oui » ou « Non ». */
    private fun switch(root: View): View {
        fun find(v: View): View? {
            if (v !is TextView && (v.contentDescription == "Oui" || v.contentDescription == "Non") && v.isClickable) return v
            if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
            return null
        }
        return find(root) ?: throw AssertionError("interrupteur absent")
    }

    private fun assertNothingCut(v: View, where: String) {
        if (v.visibility != View.VISIBLE) return
        val parent = v.parent as? View
        if (parent != null && parent !is ScrollView && parent !is HorizontalScrollView) {
            assertTrue("$where : ${describe(v)} dépasse à droite (${v.right} > ${parent.width})", v.right <= parent.width)
            assertTrue("$where : ${describe(v)} dépasse en bas (${v.bottom} > ${parent.height})", v.bottom <= parent.height)
        }
        if (v is TextView && v !is EditText && v.text.isNotEmpty()) {
            val l = v.layout
            assertNotNull("$where : ${describe(v)} sans mise en page", l)
            assertTrue("$where : ${describe(v)} coupé (${l.height} > ${v.height - v.paddingTop - v.paddingBottom})",
                l.height <= v.height - v.paddingTop - v.paddingBottom)
            for (line in 0 until l.lineCount) assertEquals("$where : ${describe(v)} abrégé", 0, l.getEllipsisCount(line))
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) assertNothingCut(v.getChildAt(i), where)
    }

    private fun describe(v: View) = if (v is TextView) "« ${v.text} »" else v.javaClass.simpleName

    /** Réglages › Avancé ouvert. */
    private fun advanced(): SettingsScreen {
        val settings = SettingsScreen(activity)
        activity.push(settings)
        idle(3)
        click(settings.view, "Avancé")
        return settings
    }

    /** Réglages › Avancé › ADB par Wi-Fi, état lu. */
    private fun openAdb(settings: SettingsScreen = advanced()): View {
        click(settings.pane, "ADB par Wi-Fi")
        val window = activity.window.decorView
        waitFor("état lu") { !AdbWifiJob.checking && AdbWifiJob.status != null }
        idle(2)
        return window
    }

    @Suppress("DEPRECATION")
    private fun connectivityReceivers() =
        shadowOf(app).registeredReceivers.count { it.intentFilter.hasAction(ConnectivityManager.CONNECTIVITY_ACTION) }

    // ------------------------------------------------------------------ le parseur

    @Test fun parserReadsListeningSocketsOnly() {
        val v4 = "  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode\n" +
            "   0: 00000000:15B3 00000000:0000 0A 00000000:00000000 00:00000000 00000000  2000        0 1 1 0 100 0 0 10 0\n"
        val v6 = "  sl  local_address                         remote_address                        st\n" +
            "   0: 00000000000000000000000000000000:15B3 00000000000000000000000000000000:0000 0A 00000000:00000000\n"
        val timeWait = "   3: 0100007F:15B3 0100007F:9C40 06 00000000:00000000\n"
        val remote = "   4: 0B00A8C0:9C40 0C00A8C0:15B3 01 00000000:00000000\n"
        val otherPort = "   5: 00000000:1F90 00000000:0000 0A 00000000:00000000\n"
        assertTrue("IPv4", AdbWifi.hasListeningTcpPort(v4, 0, 5555))
        assertTrue("IPv6 (double pile)", AdbWifi.hasListeningTcpPort(v6, 0, 5555))
        assertTrue("minuscules", AdbWifi.hasListeningTcpPort(v4.lowercase(), 0, 5555))
        assertFalse("TIME_WAIT", AdbWifi.hasListeningTcpPort(timeWait, 0, 5555))
        assertFalse("port distant", AdbWifi.hasListeningTcpPort(remote, 0, 5555))
        assertFalse("autre port", AdbWifi.hasListeningTcpPort(otherPort, 0, 5555))
        assertTrue("autre port demandé", AdbWifi.hasListeningTcpPort(otherPort, 0, 8080))
        assertFalse("vide", AdbWifi.hasListeningTcpPort("", 0, 5555))
        assertFalse("tronqué", AdbWifi.hasListeningTcpPort("   0: 00000000:15B", 0, 5555))
        assertFalse("déchets", AdbWifi.hasListeningTcpPort("::::\n 0A 15B3\n:15B3 0A\n", 0, 5555))
        // La recherche commence où on le demande.
        val both = v4 + timeWait
        assertFalse("après la ligne en écoute", AdbWifi.hasListeningTcpPort(both, v4.length, 5555))
    }

    @Test fun parserReadsPropertiesRootAndFallback() {
        val m = AdbWifi.TCP_MARK
        assertEquals(AdbWifi.Status(true, 5555, true), AdbWifi.parseStatus("U=0\nS=5555\nP=\nA=running\n$m\n" + table(true)))
        // service.adb.tcp.port = -1 l'emporte sur persist : coupé, même si persist dit 5555.
        assertEquals(AdbWifi.Status(false, 5555, true), AdbWifi.parseStatus("U=0\nS=-1\nP=5555\nA=running\n$m\n" + table(false)))
        // persist seul (ancienne installation) : adbd écoute sur son port.
        assertEquals(AdbWifi.Status(true, 5555, true), AdbWifi.parseStatus("U=0\nS=\nP=5555\nA=running\n$m\n" + table(true)))
        // Tables illisibles : le service lancé avec un port réglé.
        assertEquals(AdbWifi.Status(true, 5555, true), AdbWifi.parseStatus("U=0\r\nS=5555\r\nP=\r\nA=running\r\n$m\r\n"))
        assertEquals(AdbWifi.Status(false, 5555, true), AdbWifi.parseStatus("U=0\nS=5555\nP=\nA=stopped\n$m\n"))
        // Sans root.
        assertEquals(AdbWifi.Status(false, 5555, false), AdbWifi.parseStatus("U=2000\nS=\nP=\nA=\n$m\n"))
        assertEquals(AdbWifi.Status(false, 5555, false), AdbWifi.parseStatus(""))
    }

    // ------------------------------------------------------------------ Réglages › Avancé

    /** La 6ᵉ case, à côté de « Revenir à l'appli d'origine » : la page ne grandit pas, et l'ouvrir ne lance pas `su`. */
    @Test fun advancedHasTheTileWithoutGrowingOrRunningSu() {
        start()
        val settings = advanced()
        val tile = clickable(settings.pane, "ADB par Wi-Fi")
        val restore = clickable(settings.pane, "Revenir à l'appli d'origine")
        assertTrue("sur la même ligne", tile.parent === restore.parent)
        assertTrue("case de ${tile.height} px", tile.height >= Ui.u(48))
        assertFalse("la page tient à l'écran", settings.pane.canScrollVertically(1))
        assertNothingCut(settings.view, "Avancé")
        assertEquals("aucune commande root à l'ouverture des Réglages", 0, robot.commands.size)
        val dot = (tile as ViewGroup).let { t -> (0 until t.childCount).map { t.getChildAt(it) }.first { it.contentDescription == "Activé" } }
        assertFalse("pas de point : coupé", shown(dot))
        shot("58d-reglages-avance-adb-wifi")

        // Activé depuis son écran, et on revient sur Avancé avant la fin de la commande root : le point s'allume dès qu'elle finit.
        val window = openAdb(settings)
        val hold = CountDownLatch(1)
        robot.hold = hold
        click(window, "Activer ADB par Wi-Fi")
        activity.back()
        idle(2)
        assertFalse("pas encore allumé tant que su tourne", shown(dot))
        hold.countDown()
        robot.hold = null
        waitFor("point allumé en direct") { shown(dot) }
    }

    // ------------------------------------------------------------------ l'écran

    @Test fun switchingOnAndOffUsesOneSuCallEach() {
        start()
        val window = openAdb()
        assertEquals("une lecture", 1, robot.commands.size)
        assertTrue(onScreen(window, "Désactivé"))
        assertTrue(onScreen(window, "192.168.0.12:5555"))
        assertTrue(onScreen(window, "adb connect 192.168.0.12:5555"))
        assertEquals("Non", switch(window).contentDescription)
        assertNothingCut(window, "ADB par Wi-Fi, coupé")
        shot("58e-adb-wifi-coupe")

        // Activation : l'écran le dit et l'interrupteur attend pendant la commande root.
        val hold = CountDownLatch(1)
        robot.hold = hold
        click(window, "Activer ADB par Wi-Fi")
        assertTrue(onScreen(window, "Activation en cours…"))
        assertFalse("interrupteur grisé", switch(window).isEnabled)
        click(window, "Activer ADB par Wi-Fi")   // un second appui pendant la commande ne relance rien
        hold.countDown()
        robot.hold = null
        waitFor("activé") { onScreen(window, "Activé · port 5555") }
        assertEquals("un seul appel su pour activer", 2, robot.commands.size)
        val on = robot.commands[1]
        assertTrue(on.contains("setprop persist.adb.tcp.port -1"))
        assertTrue(on.contains("setprop service.adb.tcp.port 5555"))
        assertEquals("-1", robot.persist)
        assertEquals("Oui", switch(window).contentDescription)
        assertTrue(switch(window).isEnabled)
        assertTrue(AdbWifi.active)
        assertEquals(Ui.OK, findText(window, "192.168.0.12:5555")!!.currentTextColor)
        assertNothingCut(window, "ADB par Wi-Fi, activé")
        shot("58f-adb-wifi-active")

        // Coupure à la molette : 1er appui encadre l'interrupteur sans lancer su, 2e appui bascule.
        val screen = activity.current!!
        assertTrue(screen.onKnobPress())
        assertEquals("le 1er appui ne fait qu'encadrer", 2, robot.commands.size)
        assertTrue(screen.onKnobPress())
        waitFor("coupé") { onScreen(window, "Désactivé") && !AdbWifiJob.running }
        assertEquals(3, robot.commands.size)
        assertEquals("-1", robot.service)
        assertFalse(robot.listening)
        assertFalse(AdbWifi.active)
        assertEquals("Non", switch(window).contentDescription)
    }

    /** Sans root : l'interrupteur reste coupé, la cause s'affiche, et s'efface quand on rouvre l'écran. */
    @Test fun refusedRootSaysSoAndForgetsOnReopen() {
        start()
        robot.root = false
        val settings = advanced()
        val window = openAdb(settings)
        assertTrue(onScreen(window, "Désactivé"))
        click(window, "Activer ADB par Wi-Fi")
        waitFor("refus") { AdbWifiJob.failed }
        idle(2)
        val said = findText(window, "Cette action demande l'accès root (Magisk).")
        assertTrue("message affiché", shown(said))
        assertEquals(Ui.WARN, said!!.currentTextColor)
        assertEquals("Non", switch(window).contentDescription)
        assertTrue(onScreen(window, "Désactivé"))
        assertNothingCut(window, "ADB par Wi-Fi, refusé")
        activity.back()
        idle(3)
        val again = openAdb(settings)
        assertFalse("message effacé", onScreen(again, "Cette action demande l'accès root (Magisk)."))
    }

    /** Sans Wi-Fi, l'écran le dit ; le Wi-Fi revenu (diffusion d'Android), l'adresse apparaît. Rien ne reste abonné. */
    @Test fun noWifiThenWifiBackFollowsTheNetwork() {
        start()
        ScreenshotApp.wifi = null
        val before = connectivityReceivers()
        val window = openAdb()
        assertEquals("abonné au réseau", before + 1, connectivityReceivers())
        assertTrue(onScreen(window, "Pas de Wi-Fi"))
        assertTrue(onScreen(window, "Connectez le robot au Wi-Fi de la maison dans les Paramètres Android."))
        assertFalse(texts(window).any { shown(it) && it.text.contains("5555") && it.text.contains(".") })
        assertNothingCut(window, "ADB par Wi-Fi, sans Wi-Fi")
        shot("58g-adb-wifi-sans-wifi")
        ScreenshotApp.wifi = "192.168.1.30"
        @Suppress("DEPRECATION")
        app.sendBroadcast(Intent(ConnectivityManager.CONNECTIVITY_ACTION))
        idle(3)
        assertFalse(onScreen(window, "Pas de Wi-Fi"))
        assertTrue(onScreen(window, "192.168.1.30:5555"))
        assertTrue(onScreen(window, "adb connect 192.168.1.30:5555"))
        activity.back()
        idle(3)
        assertEquals("désabonné en quittant l'écran", before, connectivityReceivers())
        activity.back()
        idle(2)
        assertEquals("plus d'abonné hors des Réglages", null, AdbWifiJob.onChange)
    }

    /** Dans chaque langue, avec la ligne d'erreur en plus (activation sans effet) : rien de coupé, rien ne déborde. */
    @Test fun fitsInEveryLanguage() {
        start()
        robot.stuck = true
        for (code in listOf("fr", "de", "uk", "es", "ca", "en", "pl")) {
            I18n.select(code)
            val screen = AdbWifiScreen(activity)
            activity.push(screen)
            idle(3)
            waitFor("état lu ($code)") { !AdbWifiJob.checking && AdbWifiJob.status != null }
            screen.view.let { v -> clickable(v, findText(v, I18n.find(code)?.texts?.get("Activer ADB par Wi-Fi") ?: "Activer ADB par Wi-Fi")!!.text.toString()).performClick() }
            waitFor("échec affiché ($code)") { AdbWifiJob.failed }
            idle(3)
            val window = activity.window.decorView
            val scroll = (screen.view as ViewGroup).getChildAt(0) as ScrollView
            assertFalse("($code) tient à l'écran sans défiler", scroll.canScrollVertically(1))
            assertNothingCut(window, "ADB par Wi-Fi ($code)")
            assertTrue("($code) l'adresse", onScreen(window, "192.168.0.12:5555"))
            if (code == "de") shot("58h-adb-wifi-de")
            activity.back()
            idle(2)
        }
    }

    // ------------------------------------------------------------------ le démarrage

    /** Ancienne installation (persist.adb.tcp.port=5555) : coupé au démarrage ; robot déjà propre : adbd n'est pas relancé. */
    @Test fun bootTurnsItOffOnlyWhenNeeded() {
        robot.persist = "5555"
        robot.listening = true
        BootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        waitFor("remise à zéro") { robot.restarts == 1 }
        Thread.sleep(100)
        assertEquals("-1", robot.persist)
        assertEquals("-1", robot.service)
        assertFalse(robot.listening)

        // Démarrage suivant (persist = -1, service vide) : rien à faire, adbd n'est pas relancé (une session USB n'est pas coupée).
        robot.service = ""
        val sent = robot.commands.size
        BootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        waitFor("vérification") { robot.commands.size == sent + 1 }
        Thread.sleep(100)
        assertEquals(1, robot.restarts)

        // Activé depuis Toque avant que le démarrage n'arrive à Toque : le choix tient.
        AdbWifi.setEnabled(true)
        BootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        Thread.sleep(200)
        assertTrue(robot.listening)
        assertEquals("5555", robot.service)

        // Une autre diffusion que le démarrage ne touche à rien.
        AdbWifi.forget()
        val n = robot.commands.size
        BootReceiver().onReceive(app, Intent("app.toque.AUTRE"))
        Thread.sleep(200)
        assertEquals(n, robot.commands.size)
    }

    // ------------------------------------------------------------------ mesure

    /** `-Dtoque.bench=true` : le parseur par indices face à une lecture naïve (Regex, split) sur 60 sockets. */
    @Test fun benchmarkParser() {
        assumeTrue("Pass -Dtoque.bench=true to run benchmarks", System.getProperty("toque.bench") == "true")
        val sb = StringBuilder(table(false).substringBefore('\n') + "\n")
        for (i in 0 until 29) sb.append(String.format("  %2d: 0B00A8C0:%04X 0C00A8C0:%04X 01 00000000:00000000 00:00000000 00000000 10000 0 %d 1 0\n", i, 40000 + i, 443, 1000 + i))
        sb.append("  sl  local_address                         remote_address                        st\n")
        for (i in 0 until 30) sb.append(String.format("  %2d: 0000000000000000FFFF00000B00A8C0:%04X 0000000000000000FFFF00000C00A8C0:%04X 06 00000000:00000000\n", i, 41000 + i, 80))
        sb.append("  30: 00000000000000000000000000000000:15B3 00000000000000000000000000000000:0000 0A 00000000:00000000\n")
        val procNet = sb.toString()
        val naive = Regex(":([0-9A-Fa-f]{4})$")
        fun naiveListens(text: String, port: Int): Boolean = text.lines().any { line ->
            val f = line.trim().split(Regex("\\s+"))
            f.size > 3 && naive.find(f[1])?.groupValues?.get(1)?.toInt(16) == port && f[3] == "0A"
        }
        assertTrue(AdbWifi.hasListeningTcpPort(procNet, 0, 5555))
        assertTrue(naiveListens(procNet, 5555))
        fun measure(name: String, op: () -> Boolean): Double {
            repeat(20_000) { op() }
            val runs = 50_000
            val t0 = System.nanoTime()
            var hits = 0
            repeat(runs) { if (op()) hits++ }
            val us = (System.nanoTime() - t0) / 1000.0 / runs
            assertEquals(runs, hits)
            println(String.format("AdbWifi bench %-8s %8.3f µs/op  %,12.0f ops/s", name, us, 1_000_000 / us))
            return us
        }
        val fast = measure("indices") { AdbWifi.hasListeningTcpPort(procNet, 0, 5555) }
        val slow = measure("naïf") { naiveListens(procNet, 5555) }
        println(String.format("AdbWifi bench gain ×%.1f", slow / fast))
        assertTrue("le parseur par indices est plus rapide", fast < slow)
    }

    companion object {
        /** Une table `/proc/net/tcp` réaliste ; [listening] : adbd en écoute sur 5555. */
        fun table(listening: Boolean): String =
            "  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode\n" +
                "   0: 0100007F:13AD 00000000:0000 0A 00000000:00000000 00:00000000 00000000  1000        0 9001 1 0\n" +
                (if (listening) "   1: 00000000:15B3 00000000:0000 0A 00000000:00000000 00:00000000 00000000  2000        0 12345 1 0\n" else "") +
                "   2: 0B00A8C0:9C40 0C00A8C0:15B3 01 00000000:00000000 00:00000000 00000000 10000        0 1 1 0\n" +
                "   3: 0100007F:15B3 0100007F:9C41 06 00000000:00000000 00:00000000 00000000     0        0 0 3 0\n"
    }
}
