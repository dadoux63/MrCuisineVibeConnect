package app.toque

import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.machine.MachineService
import app.toque.ui.MainActivity
import app.toque.ui.Ui
import app.toque.ui.screens.KnobLightScreen
import app.toque.ui.screens.ManualScreen
import app.toque.ui.screens.HomeScreen
import app.toque.ui.screens.SettingsScreen
import org.junit.After
import org.junit.Assert.*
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

/** Drives the real selector and reset button, including the activity recreation they trigger. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-rFR-w1024dp-h600dp-land-mdpi", application = ScreenshotApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemeSettingsTest {
    private var controller: ActivityController<MainActivity>? = null
    private var service: ServiceController<MachineService>? = null
    private val app get() = RuntimeEnvironment.getApplication() as ScreenshotApp
    private val activity get() = controller!!.get()
    private val settings get() = activity.current as SettingsScreen

    @After fun cleanup() {
        controller?.pause()?.stop()?.destroy()
        service?.destroy()
        I18n.select("fr")
        Ui.setTheme("original")
        idle()
    }

    private fun idle() { shadowOf(Looper.getMainLooper()).idle() }

    private fun start() {
        val machine = Robolectric.buildService(MachineService::class.java).create().also { service = it }.get()
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, MachineService::class.java),
            machine.onBind(Intent(app, MachineService::class.java)))
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        activity.push(SettingsScreen(activity, SettingsScreen.Family.SCREEN))
        layout()
    }

    private fun layout() {
        idle()
        val root = activity.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(1024, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1024, 600)
        idle()
    }

    private fun texts(view: View): List<TextView> = when (view) {
        is TextView -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun click(view: View, label: String) {
        var target: View = texts(view).single { it.text.toString() == label }
        while (!target.isClickable) target = target.parent as View
        assertTrue(target.performClick())
        layout()
    }

    private fun choose(id: String) {
        click(settings.view, Ui.theme.displayName)
        val popup = shadowOf(app).latestPopupWindow
        assertTrue(popup.isShowing)
        assertEquals(Ui.themes.map { it.displayName }, texts(popup.contentView).map { it.text.toString() })
        click(popup.contentView, Ui.themes.single { it.id == id }.displayName)
        assertFalse(popup.isShowing)
    }

    @Test fun selectorPersistsEachThemeAndKeepsSettingsOpen() {
        start()
        for (id in listOf("christmas", "flat-dark", "light", "soft-classic", "original")) {
            val before = activity
            choose(id)
            assertNotSame(before, activity)
            assertEquals(id, app.prefs.themeId)
            assertEquals(id, Ui.theme.id)
            assertEquals(SettingsScreen.Family.SCREEN, settings.family)
            assertEquals(Ui.theme.accent, Ui.ACCENT)
            assertTrue(texts(settings.view).any { it.text.toString() == Ui.theme.displayName })
        }
    }

    @Test fun reselectingKeepsOverrideAndResetPreservesThemeAndKnob() {
        start()
        choose("christmas")
        app.prefs.ringLevel = 2
        app.prefs.ringStandbyLevel = 1
        activity.applyAccent(0xFF4FC3F7.toInt())
        layout()
        val before = activity
        choose("christmas")
        assertSame(before, activity)
        assertEquals(0xFF4FC3F7.toInt(), Ui.ACCENT)
        click(settings.view, tr("Réinitialiser les couleurs"))
        assertEquals("christmas", app.prefs.themeId)
        assertEquals(0, app.prefs.accentColor)
        assertEquals(Ui.theme.accent, Ui.ACCENT)
        assertEquals(2, app.prefs.ringLevel)
        assertEquals(1, app.prefs.ringStandbyLevel)
        assertEquals(SettingsScreen.Family.SCREEN, settings.family)
        val reset = activity
        click(settings.view, tr("Réinitialiser les couleurs"))
        assertSame(reset, activity)
    }

    @Test fun knobThemeResetUsesExistingScreenAndKeepsBrightness() {
        start()
        choose("christmas")
        app.prefs.knobColours = false
        app.prefs.ringTint = "pink"
        app.prefs.ringStandbyTint = "green"
        app.prefs.ringLevel = 2
        app.prefs.ringStandbyLevel = 1
        for (language in listOf("fr", "en", "es")) {
            app.prefs.language = language
            activity.applyLanguage()
            layout()
            activity.push(KnobLightScreen(activity))
            layout()
            click(activity.current!!.view, tr("Couleurs du thème"))
            assertEquals("yellow", app.prefs.ringTint)
            assertEquals("yellow", app.prefs.ringStandbyTint)
            assertEquals(2, app.prefs.ringLevel)
            assertEquals(1, app.prefs.ringStandbyLevel)
            assertFalse(app.prefs.knobColours)
            val bitmap = Bitmap.createBitmap(1024, 600, Bitmap.Config.ARGB_8888)
            activity.window.decorView.draw(Canvas(bitmap))
            val out = File("build/screenshots/theme-knob-$language.png")
            out.parentFile!!.mkdirs()
            out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            activity.back()
            layout()
        }
    }

    @Test fun softClassicRendersHomeManualAndSettingsInThreeLanguages() = renderThemeScreens("soft-classic")

    @Test fun christmasRendersHomeManualAndSettingsInThreeLanguages() = renderThemeScreens("christmas")

    // Exercise the same navigation and localized screens for both raised themes.
    private fun renderThemeScreens(themeId: String) {
        start()
        choose(themeId)
        val deadline = System.currentTimeMillis() + 10000
        while (!app.machine.snapshot.ready && System.currentTimeMillis() < deadline) {
            idle()
            Thread.sleep(30)
        }
        assertTrue(app.machine.snapshot.ready)
        fun render(name: String) {
            layout()
            val bitmap = Bitmap.createBitmap(1024, 600, Bitmap.Config.ARGB_8888)
            activity.window.decorView.draw(Canvas(bitmap))
            val out = File("build/screenshots/$themeId-$name.png")
            out.parentFile!!.mkdirs()
            out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        for (language in listOf("fr", "en", "es")) {
            app.prefs.language = language
            activity.applyLanguage()
            layout()
            choose(themeId)
            render("settings-$language")
            activity.home()
            assertTrue(activity.current is HomeScreen)
            render("home-$language")
            activity.push(ManualScreen(activity))
            render("manual-$language")
            assertEquals(themeId, app.prefs.themeId)
            assertEquals(Ui.theme.accent, Ui.ACCENT)
        }
    }

    @Test fun namesAndResetAreTranslatedWithoutChangingThemeIdentity() {
        start()
        choose("christmas")
        val labels = mapOf("fr" to "Réinitialiser les couleurs", "en" to "Reset colours", "es" to "Restablecer colores")
        for ((language, reset) in labels) {
            app.prefs.language = language
            activity.applyLanguage()
            layout()
            assertEquals("christmas", app.prefs.themeId)
            assertTrue(texts(settings.view).any { it.text.toString() == reset })
            choose("christmas")
            // Save native renders for review at the robot's screen dimensions.
            val bitmap = Bitmap.createBitmap(1024, 600, Bitmap.Config.ARGB_8888)
            activity.window.decorView.draw(Canvas(bitmap))
            val out = File("build/screenshots/theme-settings-$language.png")
            out.parentFile!!.mkdirs()
            out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }
}
