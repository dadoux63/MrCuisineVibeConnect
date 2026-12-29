package app.toque.core

import app.toque.core.recipes.Ingredient
import app.toque.core.recipes.IngredientGroup
import app.toque.core.recipes.Portions
import app.toque.core.recipes.Recipe
import app.toque.core.recipes.RecipeAdjustments
import app.toque.core.recipes.Step
import app.toque.core.recipes.StepMachine
import app.toque.core.recipes.StepProgram
import app.toque.core.recipes.Weigh
import app.toque.core.recipes.adjusted
import app.toque.core.recipes.corrected
import app.toque.core.recipes.forServings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PortionsTest {
    private val flour = Ingredient("500", "g", "farine")
    private val milk = Ingredient("0,5", "l", "lait")
    private val eggs = Ingredient("3", "", "œufs")
    private val oil = Ingredient("1", "c. à s.", "huile")
    private val salt = Ingredient(name = "sel")
    private val shallots = Ingredient("2", "", "échalotes (60 g)")
    private val yeast = Ingredient("7", "g", "levure boulangère")
    private val cook = StepMachine(seconds = 1200, speed = 1, tempC = 100)
    private val recipe = Recipe(
        id = "web-9", title = "Pâte", servings = 4,
        ingredients = listOf(IngredientGroup("", listOf(flour, milk, eggs, oil, salt, shallots, yeast))),
        steps = listOf(
            Step("Mettre 300 g de farine et 7 g de levure dans le bol.", weigh = Weigh("farine", 300)),
            Step("Ajouter 200 g de farine, 500 ml de lait et 1 000 g d'eau.", weigh = Weigh("eau", 1000)),
            Step("Cuire dans un moule de 24 cm, 2 gousses d'ail, 3 l'oignon.", machine = cook),
        ),
    )

    @Test fun rangeGoesFromHalfToDouble() {
        assertEquals(2..8, Portions.range(4))
        assertEquals(1..2, Portions.range(1))
        assertEquals(3..10, Portions.range(5))
        assertEquals(3..12, Portions.range(6))
        assertEquals(3..16, Portions.range(8))
        assertEquals(3..20, Portions.range(10))
        assertEquals(3..24, Portions.range(12))
        assertEquals(4..32, Portions.range(16))
        assertEquals(5..40, Portions.range(20))
        assertTrue(Portions.range(0).isEmpty())
    }

    @Test fun everythingFollowsWithHandWrittenRounding() {
        val r = recipe.adjusted(RecipeAdjustments().withServings(6, 4))
        assertEquals(6, r.servings)
        val i = r.allIngredients
        assertEquals("750", i[0].qty)
        assertEquals("0,75", i[1].qty)
        assertEquals("5", i[2].qty) // 4,5 œufs → 5 (au-delà de 3, à l’unité)
        assertEquals("1 ½", i[3].qty)
        assertEquals("", i[4].qty) // « sel » sans quantité : inchangé
        assertEquals("3", i[5].qty)
        assertEquals("échalotes (90 g)", i[5].name)
        assertEquals("11", i[6].qty) // 10,5 g → 11 g (au gramme sous 20 g)
        // Les étapes disent la même chose que la liste.
        assertEquals("Mettre 450 g de farine et 11 g de levure dans le bol.", r.steps[0].text)
        assertEquals(450, r.steps[0].weigh!!.grams)
        assertEquals("Ajouter 300 g de farine, 750 ml de lait et 1 500 g d'eau.", r.steps[1].text)
        assertEquals(1500, r.steps[1].weigh!!.grams)
        // Ni les dimensions, ni ce qui se compte dans le texte, ni la machine.
        assertEquals(recipe.steps[2].text, r.steps[2].text)
        assertEquals(cook, r.steps[2].machine)
    }

    @Test fun halfARecipeNeverGoesToZero() {
        val r = recipe.adjusted(RecipeAdjustments().withServings(2, 4))
        val i = r.allIngredients
        assertEquals("250", i[0].qty)
        assertEquals("0,25", i[1].qty)
        assertEquals("1 ½", i[2].qty)
        assertEquals("½", i[3].qty)
        assertEquals("1", i[5].qty)
        assertEquals("3,5", i[6].qty)
        assertEquals("Mettre 150 g de farine et 3,5 g de levure dans le bol.", r.steps[0].text)
    }

    @Test fun personalCorrectionsAreScaledToo() {
        val a = RecipeAdjustments().withQty(flour.copy(), "600").withServings(8, 4)
        val r = recipe.adjusted(a)
        assertEquals("1200", r.allIngredients[0].qty)
        assertEquals("1000", r.allIngredients[0].originalQty) // la recette, pour 8
    }

    @Test fun servingsSurviveEncodingAndInvalidValuesAreDropped() {
        val a = RecipeAdjustments().withServings(6, 4)
        assertEquals(6, RecipeAdjustments.decode(a.encode()).servings)
        assertEquals(0, RecipeAdjustments().withServings(4, 4).servings)
        assertEquals(0, RecipeAdjustments().withServings(20, 4).servings)
        assertTrue(RecipeAdjustments().withServings(4, 4).isEmpty)
        // Recette sans nombre de personnes : rien ne change.
        assertEquals(recipe.copy(servings = 0).adjusted(RecipeAdjustments(servings = 6)).allIngredients[0].qty, "500")
    }

    @Test fun totalWeightForTheBowlWarning() {
        // 500 + 500 + 7 g de la liste (le reste ne se pèse pas) + 1 000 g d'eau hors liste.
        assertEquals(2007, Portions.totalGrams(recipe))
    }
    /** Pesée suivie d'une correction au-delà de la quantité d'origine : comptée une fois (liste), pas deux. */
    @Test fun correctedWeighingsAreNotCountedTwice() {
        val r = Recipe(id = "p", title = "Pesto", servings = 4,
            ingredients = listOf(IngredientGroup("", listOf(Ingredient("50", "g", "basilic"), Ingredient("100", "g", "huile")))),
            steps = listOf(Step("Ajouter le basilic.", weigh = Weigh("basilic", 50))))
        val c = r.corrected(RecipeAdjustments().withQty(r.allIngredients[0], "130"))
        assertEquals(130, c.steps[0].weigh!!.grams)
        assertEquals(230, Portions.totalGrams(c))
        assertEquals(460, Portions.totalGrams(c.forServings(8)))
    }

    @Test fun countedNamesAgreeInNumber() {
        assertEquals("oignons", Portions.agree("oignon", 1.0, 2.0, "fr"))
        assertEquals("petits oignons rouges, émincé", Portions.agree("petit oignon rouge, émincé", 1.0, 2.0, "fr"))
        assertEquals("gousse d'ail", Portions.agree("gousses d'ail", 2.0, 1.0, "fr"))
        assertEquals("pincées de sel", Portions.agree("pincée de sel", 1.0, 2.0, "fr"))
        assertEquals("œufs", Portions.agree("œuf", 1.0, 3.0, "fr"))
        assertEquals("œuf", Portions.agree("œufs", 3.0, 1.5, "fr"))
        assertEquals("poireaux", Portions.agree("poireau", 1.0, 2.0, "fr"))
        assertEquals("poireau", Portions.agree("poireaux", 2.0, 1.0, "fr"))
        assertEquals("bocal", Portions.agree("bocaux", 2.0, 1.0, "fr"))
        assertEquals("choux-fleurs", Portions.agree("chou-fleur", 1.0, 2.0, "fr"))
        assertEquals("noix de muscade", Portions.agree("noix de muscade", 1.0, 2.0, "fr"))
        assertEquals("radis", Portions.agree("radis", 2.0, 1.0, "fr"))
        assertEquals("gros oignon", Portions.agree("gros oignons", 2.0, 1.0, "fr"))
        assertEquals("citrons (jus)", Portions.agree("citron (jus)", 1.0, 2.0, "fr"))
        assertEquals("c. à s. d'huile", Portions.agree("c. à s. d'huile", 1.0, 2.0, "fr"))
        assertEquals("oignon(s)", Portions.agree("oignon(s)", 1.0, 2.0, "fr"))
        // 1 ½ reste au singulier ; pas de changement de nombre, pas de changement de mot.
        assertEquals("oignon", Portions.agree("oignon", 1.0, 1.5, "fr"))
        assertEquals("tomates", Portions.agree("tomates", 3.0, 6.0, "fr"))
        // Autres langues : inchangé.
        assertEquals("onion", Portions.agree("onion", 1.0, 2.0, "en"))
    }

    @Test fun scaledRecipeAgreesInNumber() {
        val r = Recipe(
            id = "perso-x", title = "Soupe", servings = 4, language = "fr",
            ingredients = listOf(IngredientGroup("", listOf(
                Ingredient("1", "", "oignon"), Ingredient("2", "", "gousses d'ail"),
                Ingredient("500", "g", "carottes"), Ingredient("1", "pincée", "sel"),
            ))),
        )
        assertEquals(listOf("2 oignons", "4 gousses d'ail", "1000 g carottes", "2 pincées sel"),
            r.forServings(8).allIngredients.map { it.display })
        assertEquals(listOf("½ oignon", "1 gousse d'ail", "250 g carottes", "½ pincée sel"),
            r.forServings(2).allIngredients.map { it.display })
    }

    /** « 150–200 g » : les deux bornes suivent, dans le texte comme dans la liste. */
    @Test fun bothEndsOfARangeAreScaled() {
        assertEquals("Ajouter 300–400 g d'eau.", Portions.scaleText("Ajouter 150–200 g d'eau.", 2.0, "fr"))
        assertEquals("Ajouter 75 - 100 ml de lait.", Portions.scaleText("Ajouter 150 - 200 ml de lait.", 0.5, "fr"))
        assertEquals("1800-2 000 g", Portions.scaleText("900-1 000 g", 2.0, "fr"))
        assertEquals("1–1,5 l", Portions.scaleText("0,5–0,75 l", 2.0, "fr"))
        assertEquals("300–400", Portions.scaleQty("150–200", "g", 2.0, "fr"))
        assertEquals("4-6", Portions.scaleQty("2-3", "", 2.0, "fr"))
        assertEquals("0-200 g", Portions.scaleText("0-100 g", 2.0, "fr"))
        assertEquals("0-200", Portions.scaleQty("0-100", "g", 2.0, "fr"))
        assertEquals("2 000–3 000 g", Portions.scaleText("1 000–1 500 g", 2.0, "fr"))
    }

    /** Un tiret qui n'est pas une fourchette : seul le poids change. */
    @Test fun aDashThatIsNotARangeIsLeftAlone() {
        assertEquals("Farine T65-1000 g", Portions.scaleText("Farine T65-500 g", 2.0, "fr"))
        assertEquals("Sachet n° 900-400 g", Portions.scaleText("Sachet n° 900-200 g", 2.0, "fr"))
        assertEquals("10-15 min avec 400 g", Portions.scaleText("10-15 min avec 200 g", 2.0, "fr"))
        assertEquals(null, Portions.scaleQty("env. - 200", "g", 2.0, "fr"))
    }

    @Test fun stepTextScalesEggsCulinaryUnitsAndFractionsAcrossRecipes() {
        val pancakes = Recipe(
            id = "pancakes", title = "Pancakes", servings = 10, language = "en",
            ingredients = listOf(IngredientGroup("", listOf(
                Ingredient("400", "g", "plain flour"),
                Ingredient("4", "", "large free-range eggs"),
                Ingredient("600", "ml", "milk"),
                Ingredient("2", "tbsp", "caster sugar"),
                Ingredient("1", "tsp", "baking powder"),
                Ingredient("1", "pinch", "salt"),
            ))),
            steps = listOf(
                Step("Add 400 g flour, 4 eggs, 2 tbsp sugar, 1 tsp baking powder and 1 pinch salt.", weigh = Weigh("flour", 400)),
                Step("Pour in 600 ml milk and beat on speed 4 for 20 sec. Cook 2-3 minutes in a 24 cm pan."),
            ),
        )
        val half = pancakes.forServings(5)
        assertEquals("2", half.allIngredients[1].qty)
        assertEquals("Add 200 g flour, 2 eggs, 1 tbsp sugar, ½ tsp baking powder and ½ pinch salt.", half.steps[0].text)
        assertEquals("Pour in 300 ml milk and beat on speed 4 for 20 sec. Cook 2-3 minutes in a 24 cm pan.", half.steps[1].text)
    }

    @Test fun countedIngredientsInStepsRespectSafetyGuardsAndLanguages() {
        val curry = Recipe(
            id = "curry", title = "Curry", servings = 4, language = "en",
            ingredients = listOf(IngredientGroup("", listOf(
                Ingredient("2", "", "red onions"),
                Ingredient("2", "cloves", "garlic"),
                Ingredient("1", "tin", "chopped tomatoes"),
                Ingredient("1/2", "l", "vegetable stock"),
            ))),
            steps = listOf(
                Step("Step 2: cut the 2 onions into 4 pieces and crush 2 cloves of garlic."),
                Step("Add 1 tin tomatoes and 1/2 l stock. Simmer 20 min at 100 °C."),
            ),
        )
        val half = curry.forServings(2)
        assertEquals("Step 2: cut the 1 onion into 4 pieces and crush 1 clove of garlic.", half.steps[0].text)
        assertEquals("Add ½ tin tomatoes and 0.25 l stock. Simmer 20 min at 100 °C.", half.steps[1].text)

        val fr = Recipe(
            id = "fr-test", title = "Quiche", servings = 4, language = "fr",
            ingredients = listOf(IngredientGroup("", listOf(
                Ingredient("4", "", "œufs"),
                Ingredient("2", "", "gousses d'ail"),
                Ingredient("2", "c. à s.", "crème"),
            ))),
            steps = listOf(
                Step("Ajouter 4 œufs, 2 gousses d'ail et 2 c. à s. de crème. Cuire 20 min à 180 °C."),
            ),
        )
        assertEquals(
            "Ajouter 2 œufs, 1 gousse d'ail et 1 c. à s. de crème. Cuire 20 min à 180 °C.",
            fr.forServings(2).steps[0].text,
        )
        // German EL / TL are case-sensitive so Spanish 'el' is never touched.
        assertEquals("1 EL Öl, 2 el tomate", Portions.scaleText("2 EL Öl, 2 el tomate", 0.5, "de"))
        // Compact mixed fractions (2½ tbsp) and modified culinary units (2 big pinches, 2 heaped tbsp).
        assertEquals("Melt 1 ½ tbsp butter and add 1 big pinch of vanilla and 1 heaped tbsp sugar.",
            Portions.scaleText("Melt 2½ tbsp butter and add 2 big pinches of vanilla and 2 heaped tbsp sugar.", 0.5, "en"))
    }

    /** Une fourchette de cuillerées ou d'ingrédients comptés : les deux bornes suivent, comme pour les poids. */
    @Test fun rangesOfSpoonsAndCountedIngredientsAreScaled() {
        assertEquals("Ajouter 2-4 c. à s. d'huile.", Portions.scaleText("Ajouter 1-2 c. à s. d'huile.", 2.0, "fr"))
        assertEquals("2–4 EL Öl", Portions.scaleText("1–2 EL Öl", 2.0, "de"))
        val eggs = listOf(Ingredient("2-3", "", "œufs"))
        assertEquals("Ajouter 4-6 œufs et mixer 10-15 min.", Portions.scaleText("Ajouter 2-3 œufs et mixer 10-15 min.", 2.0, "fr", eggs))
        assertEquals("Cuire 2-3 min les 4 œufs.", Portions.scaleText("Cuire 2-3 min les 2 œufs.", 2.0, "fr", eggs))
        // Un mot à la place du tiret.
        assertEquals("Garder 160 à 200 g d'eau, 15 à 20 minutes.", Portions.scaleText("Garder 80 à 100 g d'eau, 15 à 20 minutes.", 2.0, "fr", eggs))
        assertEquals("Ajouter 4 ou 6 œufs.", Portions.scaleText("Ajouter 2 ou 3 œufs.", 2.0, "fr", eggs))
        assertEquals("4 bis 6 Eier und 2 bis 4 EL Öl, 5 bis 10 Minuten", Portions.scaleText("2 bis 3 Eier und 1 bis 2 EL Öl, 5 bis 10 Minuten", 2.0, "de", listOf(Ingredient("3", "", "Eier"))))
        assertEquals("Añadir 4 o 6 dientes de ajo y pulsar 3 o 4 veces.", Portions.scaleText("Añadir 2 o 3 dientes de ajo y pulsar 3 o 4 veces.", 2.0, "es", listOf(Ingredient("3", "", "dientes de ajo"))))
        assertEquals("Add 4 to 6 eggs.", Portions.scaleText("Add 2 to 3 eggs.", 2.0, "en", listOf(Ingredient("3", "", "eggs"))))
        // « 1 et demi » écrit en deux morceaux : tout ou rien.
        assertEquals("Añadir 1 y ½ cucharadas de sal.", Portions.scaleText("Añadir 1 y ½ cucharadas de sal.", 2.0, "es"))
        assertEquals("Ajouter 3 cuillères à soupe d'huile.", Portions.scaleText("Ajouter 1 ½ cuillère à soupe d'huile.", 2.0, "fr"))
        // Un réglage n'ouvre pas de fourchette.
        assertEquals("Auf Stufe 4 bis 400 g Mehl zugeben.", Portions.scaleText("Auf Stufe 4 bis 200 g Mehl zugeben.", 2.0, "de"))
        assertEquals("Cortar en 4 o 6 trozos las 12 alcachofas.", Portions.scaleText("Cortar en 4 o 6 trozos las 6 alcachofas.", 2.0, "es", listOf(Ingredient("6", "", "alcachofas"))))
    }

    /** Un temps, une vitesse, un nombre de fois ou de parts ne suit jamais les portions, même à côté de l'ingrédient. */
    @Test fun timesSpeedsAndSharesAreNeverScaled() {
        fun left(language: String, item: Ingredient, vararg texts: String) {
            for (text in texts) assertEquals(text, Portions.scaleText(text, 2.0, language, listOf(item)))
        }
        left("es", Ingredient("4", "", "huevos"), "Batir 3 minutos los huevos.", "Batir los huevos 3 minutos a velocidad 4.", "A velocidad 4 los huevos.",
            "Pulsar 3 veces los huevos.", "Turbo 2 los huevos", "Cortar en 4 trozos los huevos.", "Velocidad: 3 huevos")
        left("it", Ingredient("4", "", "uova"), "Montare 3 minuti le uova.", "Velocità 4 uova", "Cuocere 2 ore le uova.")
        left("de", Ingredient("4", "", "Eier"), "3 Minuten die Eier schlagen.", "Stufe 4 Eier", "2 Mal Eier wenden", "Geschwindigkeit 3 Eier")
        left("ca", Ingredient("4", "", "ous"), "Batre 3 minuts els ous.", "Velocitat 4 ous")
        left("pt-PT", Ingredient("4", "", "ovos"), "Bater 3 minutos os ovos.", "Velocidade 4 ovos")
        left("pl", Ingredient("4", "", "jajka"), "Ubijać 3 minuty jajka.", "Prędkość 4 jajka")
        left("uk", Ingredient("4", "", "яйця"), "Збивати 3 хвилини яйця.", "Швидкість 4 яйця")
        left("fr", Ingredient("4", "", "œufs"), "Battre 3 minutes les œufs.", "Vitesse 4 œufs", "Ajouter 1 œuf à la fois.", "Couper en 4 parts les œufs.")
        left("fr", Ingredient("1", "", "pâte feuilletée"), "Étaler 2/3 de la pâte.", "Garder ½ de la pâte.")
        left("en", Ingredient("4", "", "eggs"), "Add 1 egg at a time.", "Beat for 3 minutes the eggs.")
    }

    /** Ce que disent de vraies recettes : la quantité suit, le reste non. */
    @Test fun ordinarySentencesAreScaled() {
        fun check(language: String, items: List<Ingredient>, from: String, to: String) =
            assertEquals(to, Portions.scaleText(from, 2.0, language, items))
        check("es", listOf(Ingredient("4", "", "huevos talla L"), Ingredient("1", "", "pizca de sal")),
            "Pon en el vaso los 4 huevos, los 180 g de azúcar y 1 pizca de sal, y programa 3 minutos a velocidad 4.",
            "Pon en el vaso los 8 huevos, los 360 g de azúcar y 2 pizcas de sal, y programa 3 minutos a velocidad 4.")
        check("fr", listOf(Ingredient("2", "", "tomates"), Ingredient("2", "gousses", "ail"), Ingredient("¼", "c. à café", "cannelle")),
            "Couper 2 tomates en 4, ajouter 2 gousses d'ail et ¼ de c. à café de cannelle.",
            "Couper 4 tomates en 4, ajouter 4 gousses d'ail et ½ de c. à café de cannelle.")
        check("pt-PT", emptyList(), "Junte 1 colher de sopa de azeite e 2 colheres de chá de sal.", "Junte 2 colheres de sopa de azeite e 4 colheres de chá de sal.")
        check("uk", emptyList(), "Додайте 2 ст. л. олії та 1 ч. л. солі, 3 хвилини.", "Додайте 4 ст. л. олії та 2 ч. л. солі, 3 хвилини.")
        check("it", emptyList(), "Metti 1 cucchiaio d'olio e ½ cucchiaino di sale.", "Metti 2 cucchiai d'olio e 1 cucchiaino di sale.")
        check("es", emptyList(), "Añade 1 cda. de aceite y ½ cdta. de sal.", "Añade 2 cda. de aceite y 1 cdta. de sal.")
        check("fr", listOf(Ingredient("300", "", "grammes de carottes")), "Mettre 300 grammes de carottes.", "Mettre 600 grammes de carottes.")
    }

    @Test fun importedRecipesFollowTheHousehold() {
        assertEquals(3, Portions.importServings(4, 3))
        assertEquals(3, Portions.importServings(6, 3))
        assertEquals(0, Portions.importServings(3, 3)) // déjà pour 3 : rien à changer
        assertEquals(3, Portions.importServings(8, 3)) // grande fournée (> 6) : jusqu'au quart, au moins 3
        assertEquals(3, Portions.importServings(5, 1)) // pas moins de la moitié d'une recette ordinaire
        assertEquals(4, Portions.importServings(2, 6)) // pas plus du double
        assertEquals(0, Portions.importServings(0, 3)) // nombre inconnu : quantités de la source
        // Réglage appliqué comme le − / + : quantités et pesées pour 3, machine inchangée.
        val r = recipe.adjusted(RecipeAdjustments().withServings(Portions.importServings(4, 3), 4))
        assertEquals(3, r.servings)
        assertEquals("380", r.allIngredients[0].qty) // 375 g, arrondi aux 10 g au-delà de 250 g
        assertEquals(cook, r.steps[2].machine)
    }

    @Test fun bowlLimitsComeFromTheManual() {
        val soup = Recipe(id = "s", title = "Soupe", servings = 4, ingredients = listOf(IngredientGroup("", listOf(
            Ingredient("1,5", "l", "eau"), Ingredient("800", "g", "légumes")))))
        assertEquals(2300, Portions.bowlLoad(soup).grams)
        assertTrue(!Portions.bowlLoad(soup).overFastLimit)
        val six = soup.adjusted(RecipeAdjustments().withServings(6, 4))
        assertTrue(Portions.bowlLoad(six).overCapacity) // 3,45 kg > 3 l
        val five = soup.adjusted(RecipeAdjustments().withServings(5, 4))
        assertTrue(Portions.bowlLoad(five).overFastLimit)
        assertTrue(!Portions.bowlLoad(five).overCapacity) // 2,9 kg : sous le repère III
        val bread = Recipe(id = "b", title = "Pain", servings = 6,
            ingredients = listOf(IngredientGroup("", listOf(Ingredient("400", "g", "farine de blé T65"), Ingredient("250", "ml", "eau")))),
            steps = listOf(Step("Pétrir.", machine = StepMachine(program = StepProgram.KNEAD, seconds = 180))))
        assertEquals(400, Portions.bowlLoad(bread).flourKneaded)
        assertTrue(Portions.bowlLoad(bread.adjusted(RecipeAdjustments().withServings(9, 6))).overKnead) // 600 g
        // Sans pétrissage, la farine ne compte pas comme pâte.
        assertEquals(0, Portions.bowlLoad(bread.copy(steps = emptyList())).flourKneaded)
    }
}
