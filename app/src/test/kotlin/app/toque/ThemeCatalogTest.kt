package app.toque

import app.toque.core.i18n.I18n
import app.toque.core.look.ColourWheel
import app.toque.ui.ThemePalettes
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Pure JVM checks also runnable without Android SDK; use app/ as the working directory. */
class ThemeCatalogTest {
    @After fun resetLanguage() { I18n.current = I18n.FRENCH }

    @Test fun stableIdsAndFallback() {
        assertEquals(listOf("original", "light", "flat-dark", "christmas", "soft-classic"), ThemePalettes.all.map { it.id })
        assertSame(ThemePalettes.original, ThemePalettes.resolve("missing"))
    }

    @Test fun translatedNamesAreResolvedAtDisplayTime() {
        val expected = mapOf(
            "fr" to listOf("Toque original", "Clair", "Sombre uni", "Noël", "Classique doux"),
            "en" to listOf("Toque Original", "Light", "Flat Dark", "Christmas", "Soft Classic"),
            "es" to listOf("Toque original", "Claro", "Oscuro plano", "Navidad", "Clásico suave"),
        )
        for ((code, names) in expected) {
            I18n.current = if (code == "fr") I18n.FRENCH else
                I18n.parse(code, File("src/main/assets/lang/$code.json").readText())
            assertEquals(names, ThemePalettes.all.map { it.displayName })
        }
        for (file in File("src/main/assets/lang").listFiles()!!.filter { it.extension == "json" }) {
            val language = I18n.parse(file.nameWithoutExtension, file.readText())
            for (theme in ThemePalettes.all) assertTrue(language.texts.containsKey(theme.nameKey))
        }
    }

    @Test fun newThemesHaveReadableTextThroughoutGradients() {
        for (t in listOf(ThemePalettes.flatDark, ThemePalettes.christmas)) {
            val backs = listOf(t.bg, t.surface, t.surface2, t.surface3).toMutableList()
            // Sample the actual sRGB interpolation, not just the gradient endpoints.
            for (stops in listOf(t.bgGradient, t.surfaceGradient)) {
                for ((a, b) in stops.zipWithNext()) for (step in 0..100) {
                    var color = 0xFF000000.toInt()
                    for (shift in listOf(16, 8, 0)) {
                        val start = (a shr shift) and 255
                        val end = (b shr shift) and 255
                        color = color or ((start + (end-start)*step/100) shl shift)
                    }
                    backs += color
                }
            }
            for (back in backs) for (text in listOf(t.text, t.text2, t.text3, t.accent))
                assertTrue("${t.id}: contrast", ColourWheel.contrast(text, back) >= 4.5)
            assertTrue(ColourWheel.contrast(t.accent, t.onAccent) >= 4.5)
            assertNotEquals(t.danger, t.warn)
            assertNotEquals(t.danger, t.ok)
        }
    }

    @Test fun originalDefaultsRetainExistingRenderingRules() {
        val t = ThemePalettes.original
        assertEquals(ColourWheel.onAccent(t.accent), t.onAccent)
        assertEquals(ColourWheel.onAccent(ThemePalettes.light.accent), ThemePalettes.light.onAccent)
        assertEquals(listOf(0xFF16294A.toInt(), 0xFF0D1A31.toInt(), 0xFF070E1B.toInt()), t.bgGradient)
        assertEquals(8, t.placeholders.size)
        for (legacy in listOf(t, ThemePalettes.light)) {
            assertEquals(0f, legacy.cardElevation, 0.001f)
            assertTrue(legacy.surfaceGradient.isEmpty())
        }
    }
}
