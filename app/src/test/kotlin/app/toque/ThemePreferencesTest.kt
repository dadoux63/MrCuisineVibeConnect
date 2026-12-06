package app.toque

import android.app.Application
import android.content.Context
import app.toque.ui.ThemePalettes
import app.toque.ui.Ui
import org.junit.After
import org.junit.Before
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Exercises persisted identity and override ownership independently of the future selector. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ThemePreferencesTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val raw get() = context.getSharedPreferences("toque", Context.MODE_PRIVATE)
    private val accent = 0xFF4FC3F7.toInt()

    @Before fun clear() { raw.edit().clear().commit() }
    @After fun reset() { clear(); Ui.setTheme("original") }

    private fun seedOverrides() {
        raw.edit().putInt("accentColor", accent).putInt("ringLevel", 2)
            .putString("ringTint", "custom").putString("ringCustom", "1,2,3")
            .putInt("ringStandbyLevel", 1).putString("language", "es").commit()
    }

    @Test fun legacyMigrationPreservesEveryOtherPreferenceAndRunsOnce() {
        for (light in listOf(false, true)) {
            clear()
            seedOverrides()
            raw.edit().putBoolean("lightTheme", light).commit()
            val before = raw.all
            val prefs = Prefs(context)
            assertEquals(if (light) "light" else "original", prefs.themeId)
            assertEquals(before, raw.all.filterKeys { it != "themeId" })
            // Once migrated the stable ID wins, even if a stale legacy value remains.
            raw.edit().putBoolean("lightTheme", !light).commit()
            assertEquals(if (light) "light" else "original", Prefs(context).themeId)
        }
    }

    @Test fun freshAndUnknownPreferencesFallBackToOriginal() {
        assertEquals("original", Prefs(context).themeId)
        seedOverrides()
        raw.edit().putString("themeId", "removed-theme").putBoolean("lightTheme", true).commit()
        Ui.applyPreferences(Prefs(context))
        assertEquals("original", Ui.theme.id)
        assertEquals("original", raw.getString("themeId", null))
        assertEquals(accent, Ui.ACCENT)
        assertFalse(Prefs(context).lightTheme)
    }

    @Test fun changingThemeResetsOnlyAccentAndReselectingKeepsIt() {
        seedOverrides()
        val prefs = Prefs(context)
        val unrelated = raw.all.filterKeys { it != "accentColor" }
        prefs.selectTheme("christmas")
        assertEquals(0, prefs.accentColor)
        assertEquals(unrelated, raw.all.filterKeys { it !in setOf("accentColor", "themeId", "lightTheme") })
        prefs.accentColor = accent
        prefs.selectTheme("christmas")
        assertEquals(accent, prefs.accentColor)
        Ui.applyPreferences(prefs)
        assertEquals("christmas", Ui.theme.id)
        assertEquals(accent, Ui.ACCENT)
    }

    @Test fun restoringSavedThemeAndResettingColoursKeepRingAndLanguage() {
        seedOverrides()
        val prefs = Prefs(context)
        prefs.selectTheme("christmas")
        prefs.accentColor = accent
        // A commit barrier waits for pending preference writes before reopening the wrapper.
        assertTrue(raw.edit().commit())
        Ui.setTheme("light")
        Ui.applyPreferences(Prefs(context))
        assertEquals("christmas", Ui.theme.id)
        assertEquals(accent, Ui.ACCENT)
        val before = raw.all
        prefs.resetThemeColours()
        Ui.applyPreferences(prefs)
        assertEquals(ThemePalettes.christmas.accent, Ui.ACCENT)
        assertEquals(before.filterKeys { it != "accentColor" }, raw.all.filterKeys { it != "accentColor" })
    }

    @Test fun legacyThemeChangesPreserveCustomAccent() {
        val prefs = Prefs(context)
        prefs.selectTheme("christmas")
        prefs.accentColor = accent
        for (light in listOf(true, false)) {
            prefs.lightTheme = light
            Ui.applyPreferences(prefs)
            assertEquals(if (light) "light" else "original", Ui.theme.id)
            assertEquals(accent, Ui.ACCENT)
        }
    }
}
