package app.toque.core

import app.toque.core.recipes.McOnline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Une langue d'interface ajoutée par une mise à jour ne remplace pas seule le catalogue Lidl déjà téléchargé. */
class CatalogueLanguageTest {
    @Test fun italianRobotKeepsItsEnglishCatalogue() {
        assertEquals("en-US", McOnline.keptCatalogueLanguage("auto", "it", "auto", "en-US", hasRecipes = true))
        assertEquals("en-US", McOnline.keptCatalogueLanguage("", "pt-PT", "", "en-US|MC2", hasRecipes = true))
    }

    @Test fun nothingToKeepWhenTheLanguageDoesNotChange() {
        assertNull(McOnline.keptCatalogueLanguage("auto", "fr", "auto", "fr-FR", hasRecipes = true))
        assertNull(McOnline.keptCatalogueLanguage("auto", "ca", "auto", "es-ES", hasRecipes = true))
    }

    @Test fun newRobotGetsTheRightCatalogueAtOnce() {
        assertNull(McOnline.keptCatalogueLanguage("auto", "it", "auto", "", hasRecipes = false))
        assertNull(McOnline.keptCatalogueLanguage("auto", "it", "auto", "en-US", hasRecipes = false))
    }

    @Test fun choicesMadeByHandAreLeftAlone() {
        // Interface choisie à la main : le catalogue la suit, comme avant.
        assertNull(McOnline.keptCatalogueLanguage("it", "it", "auto", "en-US", hasRecipes = true))
        // Langue des recettes choisie à la main : rien à figer.
        assertNull(McOnline.keptCatalogueLanguage("auto", "it", "de-DE", "en-US", hasRecipes = true))
    }

    @Test fun unknownIndexLanguageIsIgnored() {
        assertNull(McOnline.keptCatalogueLanguage("auto", "it", "auto", "xx-XX", hasRecipes = true))
        assertNull(McOnline.keptCatalogueLanguage("auto", "it", "auto", "auto", hasRecipes = true))
    }
}
