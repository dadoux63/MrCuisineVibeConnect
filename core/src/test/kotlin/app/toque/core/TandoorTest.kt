package app.toque.core

import app.toque.core.json.Json
import app.toque.core.json.obj
import app.toque.core.recipes.Recipe
import app.toque.core.recipes.RecipeSource
import app.toque.core.site.ToqueSite
import app.toque.core.tandoor.TandoorClient
import app.toque.core.tandoor.TandoorRecipes
import app.toque.core.tandoor.TandoorSync
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TandoorTest {
    private class Fake : ToqueSite.Transport {
        val urls = ArrayList<String>()
        val headers = ArrayList<Map<String, String>>()
        val replies = LinkedHashMap<String, String>()
        var code = 200
        override fun send(method: String, url: String, headers: Map<String, String>, body: String?): ToqueSite.Reply {
            urls += url
            this.headers += headers
            if (code != 200) return ToqueSite.Reply(code, "{}")
            val path = url.removePrefix(BASE)
            val key = replies.keys.firstOrNull { path == it || path.startsWith(it) } ?: return ToqueSite.Reply(404, "{}")
            return ToqueSite.Reply(200, replies.getValue(key))
        }
    }

    private class Store : TandoorSync.Store {
        override var index: Map<String, String> = emptyMap()
        val recipes = LinkedHashMap<String, Recipe>()
        override fun tandoorIds() = recipes.keys.toSet()
        override fun save(recipes: List<Recipe>) { for (r in recipes) this.recipes[r.id] = r }
        override fun removeTandoorExcept(keep: Set<String>) { recipes.keys.retainAll(keep) }
    }

    companion object {
        const val BASE = "https://ricette.casa.lan"
        const val TOKEN = "tda_test"
    }

    private val detail = """{
      "id": 7, "name": "Risotto alla milanese", "description": "Il **classico**.",
      "image": "$BASE/media/recipes/risotto.jpg",
      "keywords": [{"name": "primi", "label": "Primi"}, {"name": "riso"}],
      "working_time": 10, "waiting_time": 20, "servings": 4, "servings_text": "",
      "source_url": "https://www.example.org/risotto",
      "steps": [
        {"order": 1, "name": "Soffritto", "instruction": "Tritare la cipolla 5 sec/velocità 5. Aggiungere {{ ingredients[1] }}.",
         "ingredients": [
           {"food": {"name": "cipolla", "plural_name": "cipolle"}, "unit": null, "amount": 1, "note": "", "is_header": false, "no_amount": false},
           {"food": {"name": "burro"}, "unit": {"name": "g"}, "amount": 30, "note": "freddo", "is_header": false, "no_amount": false}
         ]},
        {"order": 2, "name": "", "instruction": "Cuocere 18 min/100 °C/velocità 1.",
         "ingredients": [
           {"food": null, "unit": null, "amount": 0, "note": "Per il brodo", "is_header": true},
           {"food": {"name": "brodo"}, "unit": {"name": "litro", "plural_name": "litri"}, "amount": 1.5, "note": "", "is_header": false},
           {"food": {"name": "sale"}, "unit": null, "amount": 0, "note": "", "is_header": false, "no_amount": true}
         ]}
      ]
    }"""

    @Test fun convertsARecipe() {
        val r = TandoorRecipes.toRecipe(Json.parse(detail).obj())!!
        assertEquals("tandoor-7", r.id)
        assertEquals("Risotto alla milanese", r.title)
        assertEquals(RecipeSource.TANDOOR, r.source)
        assertEquals(listOf("primi", "riso"), r.tags)
        assertEquals(4, r.servings)
        assertEquals(10, r.prepMinutes)
        assertEquals(30, r.totalMinutes)
        assertTrue(TandoorRecipes.PHOTO_NAME.matches(r.image))
        assertEquals(7L, TandoorRecipes.photoNumber(r.image))
        assertTrue(r.notes.contains("classico") && r.notes.contains("https://www.example.org/risotto"))
        // Groups: the step « Soffritto », then the header « Per il brodo ».
        assertEquals(listOf("Soffritto", "Per il brodo"), r.ingredients.map { it.title })
        assertEquals("30 g burro, freddo", r.ingredients[0].items[1].display)
        assertEquals("1 ½ litri brodo", r.ingredients[1].items[0].display)
        assertEquals("sale", r.ingredients[1].items[1].display)
        // Templates are dropped; settings are proposed, to review.
        assertFalse(r.steps[0].text.contains("{{"))
        assertTrue(r.steps.all { it.machine == null || it.needsReview })
    }

    @Test fun refusesARecipeWithoutNameOrId() {
        assertNull(TandoorRecipes.toRecipe(Json.parse("""{"id": 3, "name": " "}""").obj()))
        assertNull(TandoorRecipes.toRecipe(Json.parse("""{"name": "x"}""").obj()))
    }

    @Test fun normalizesAddresses() {
        assertEquals("http://ricette.lan", TandoorClient.normalize("ricette.lan/"))
        assertEquals("https://ricette.casa.lan", TandoorClient.normalize("https://ricette.casa.lan/view/recipe/7"))
        assertEquals("https://ricette.casa.lan", TandoorClient.normalize("https://ricette.casa.lan/search/"))
        assertNull(TandoorClient.normalize("not an address"))
    }

    @Test fun syncsAddsUpdatesAndRemoves() {
        val f = Fake()
        f.replies["/api/recipe/?"] = """{"count": 1, "next": null, "results": [{"id": 7, "updated_at": "2026-12-01", "image": "/media/recipes/risotto.jpg"}]}"""
        f.replies["/api/recipe/7/"] = detail
        val store = Store()
        store.recipes["tandoor-99"] = Recipe("tandoor-99", "Gone")
        val r = TandoorSync(TandoorClient(BASE, TOKEN, f), store).run()
        assertTrue(r.ok)
        assertEquals(1, r.added)
        assertEquals(1, r.removed)
        assertEquals(setOf("tandoor-7"), store.recipes.keys)
        // The token travels only as a header, never in the address.
        assertTrue(f.headers.all { it["Authorization"] == "Bearer $TOKEN" })
        assertFalse(f.urls.any { it.contains(TOKEN) })
        // The stamp keeps the absolute photo address.
        assertEquals("2026-12-01|$BASE/media/recipes/risotto.jpg", store.index["7"])
        // Nothing changed: no detail asked again.
        f.urls.clear()
        assertEquals("Déjà à jour", TandoorSync(TandoorClient(BASE, TOKEN, f), store).run().message)
        assertFalse(f.urls.any { it.endsWith("/api/recipe/7/") })
    }

    @Test fun refusedTokenStopsWithAMessage() {
        val f = Fake().apply { code = 403 }
        val store = Store()
        store.recipes["tandoor-1"] = Recipe("tandoor-1", "Keep")
        val r = TandoorSync(TandoorClient(BASE, TOKEN, f), store).run()
        assertFalse(r.ok)
        assertTrue(r.message.contains("Tandoor"))
        // A failed list removes nothing.
        assertEquals(setOf("tandoor-1"), store.recipes.keys)
    }
}
