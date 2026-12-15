package app.toque.core.tandoor

import app.toque.core.i18n.tr
import app.toque.core.json.Json
import app.toque.core.json.bool
import app.toque.core.json.double
import app.toque.core.json.int
import app.toque.core.json.list
import app.toque.core.json.obj
import app.toque.core.json.str
import app.toque.core.mealie.MealieClient
import app.toque.core.mealie.MealieRecipes
import app.toque.core.recipes.Ingredient
import app.toque.core.recipes.IngredientGroup
import app.toque.core.recipes.Recipe
import app.toque.core.recipes.RecipeSource
import app.toque.core.recipes.Step
import app.toque.core.recipes.StepText
import app.toque.core.robot.RobotProfile
import app.toque.core.robot.RobotProfiles
import app.toque.core.site.ToqueSite
import java.io.IOException

/**
 * Recipes of a Tandoor Recipes server (self-hosted recipe manager), received read-only:
 * id « tandoor-<number> », photo « tandoor-<number>-<key>.webp ». Machine settings written in the
 * step text are proposed for review ([StepText]), never started without the user's approval.
 */
object TandoorRecipes {
    const val ID_PREFIX = "tandoor-"

    /** Photos of Tandoor recipes in the robot's photo folder. */
    val PHOTO_NAME = Regex("tandoor-[0-9]{1,12}(?:-[0-9a-f]{8})?\\.webp")
    private val ID = Regex("[0-9]{1,12}")

    fun isTandoor(id: String): Boolean = id.startsWith(ID_PREFIX)

    fun toqueId(id: Long): String = ID_PREFIX + id

    fun numberOf(id: String): Long? = id.removePrefix(ID_PREFIX).takeIf { isTandoor(id) && ID.matches(it) }?.toLongOrNull()

    /** Photo name: the key follows the image address, so a new photo in Tandoor is downloaded again. */
    fun photoName(id: Long, imageUrl: String): String =
        "tandoor-$id-" + String.format("%08x", imageUrl.hashCode()) + ".webp"

    /** The recipe number of a Tandoor photo ([PHOTO_NAME]), or null. */
    fun photoNumber(name: String): Long? =
        if (PHOTO_NAME.matches(name)) name.removePrefix(ID_PREFIX).substringBefore('-').substringBefore('.').toLongOrNull() else null

    /**
     * A Tandoor recipe (reply of /api/recipe/{id}/) as a Toque recipe, or null without id or name.
     * The proposed settings are those [robot] can run.
     */
    fun toRecipe(m: Map<String, Any?>, robot: RobotProfile = RobotProfiles.active): Recipe? {
        val id = (m["id"] as? Number)?.toLong() ?: return null
        val title = clean(m.str("name"))
        if (id <= 0 || title.isEmpty()) return null
        val prep = (m.int("working_time") ?: 0).coerceIn(0, MAX_MINUTES)
        val wait = (m.int("waiting_time") ?: 0).coerceIn(0, MAX_MINUTES)
        val image = clean(m.str("image"))
        val steps = m["steps"].list().map { it.obj() }.sortedBy { it.int("order") ?: 0 }
        return Recipe(
            id = toqueId(id),
            title = title.take(200),
            tags = m["keywords"].list().mapNotNull { k ->
                val o = k.obj()
                clean(o.str("name")).ifEmpty { clean(o.str("label")) }.ifEmpty { null }
            }.distinct().take(20),
            servings = (m.int("servings") ?: 0).coerceIn(0, MAX_SERVINGS),
            servingUnit = clean(m.str("servings_text")).take(24),
            prepMinutes = prep,
            totalMinutes = prep + wait,
            ingredients = ingredients(steps),
            steps = steps(steps, robot),
            source = RecipeSource.TANDOOR,
            image = if (image.isEmpty()) "" else photoName(id, image),
            notes = notes(m),
        )
    }

    /** Ingredients grouped by step (titled with the step name when there is more than one group); headers start a group. */
    private fun ingredients(steps: List<Map<String, Any?>>): List<IngredientGroup> {
        val groups = ArrayList<IngredientGroup>()
        for (s in steps) {
            var title = clean(s.str("name"))
            var items = ArrayList<Ingredient>()
            for (any in s["ingredients"].list()) {
                val i = any.obj()
                if (i.bool("is_header") == true) {
                    if (items.isNotEmpty()) groups += IngredientGroup(title, items)
                    title = clean(i.str("note")).ifEmpty { clean(i["food"].obj().str("name")) }
                    items = ArrayList()
                    continue
                }
                ingredient(i)?.let { items += it }
            }
            if (items.isNotEmpty()) groups += IngredientGroup(title, items)
        }
        // A single group needs no title.
        return if (groups.size == 1) listOf(groups[0].copy(title = "")) else groups
    }

    private fun ingredient(i: Map<String, Any?>): Ingredient? {
        val amount = (i.double("amount") ?: 0.0).takeIf { i.bool("no_amount") != true && it > 0 && it < 100_000 } ?: 0.0
        val food = i["food"].obj()
        val unit = i["unit"].obj()
        val plural = amount > 1
        val foodName = clean(if (plural || i.bool("always_use_plural_food") == true) food.str("plural_name") else null).ifEmpty { clean(food.str("name")) }
        val unitName = if (amount > 0) clean(if (plural || i.bool("always_use_plural_unit") == true) unit.str("plural_name") else null)
            .ifEmpty { clean(unit.str("name")) } else ""
        val note = clean(i.str("note"))
        if (foodName.isEmpty()) {
            val text = note.ifEmpty { clean(i.str("original_text")) }
            return if (text.isEmpty()) null else Ingredient(name = text)
        }
        return Ingredient(if (amount > 0) MealieRecipes.qtyText(amount) else "", unitName, foodName, note)
    }

    private fun steps(steps: List<Map<String, Any?>>, robot: RobotProfile): List<Step> = steps.mapNotNull { s ->
        val body = MealieRecipes.markdown(TEMPLATE.replace(s.str("instruction").orEmpty(), ""))
        val head = clean(s.str("name"))
        val text = if (head.isEmpty()) body else if (body.isEmpty()) head else "$head\n$body"
        if (text.isEmpty()) return@mapNotNull null
        val machine = StepText.propose(body, robot)
        val weigh = if (machine == null) StepText.weigh(body) else null
        Step(text.take(4000), machine, weigh = weigh, needsReview = machine != null)
    }

    private fun notes(m: Map<String, Any?>): String {
        val parts = ArrayList<String>()
        MealieRecipes.markdown(m.str("description")).takeIf { it.isNotEmpty() }?.let { parts += it }
        clean(m.str("source_url")).takeIf { it.startsWith("http") }?.let { parts += tr("Source : %s", it) }
        return parts.joinToString("\n\n").take(8000)
    }

    /** Tandoor step templates (« {{ ingredients[0] }} ») have no meaning outside Tandoor. */
    private val TEMPLATE = Regex("\\{\\{[^}]*\\}\\}")
    private const val MAX_SERVINGS = 50
    private const val MAX_MINUTES = 7 * 24 * 60

    private fun clean(s: String?): String = s?.replace(' ', ' ')?.trim().orEmpty()
}

/**
 * Client of a Tandoor Recipes server API, with an API token (Tandoor: Settings › API). The HTTP
 * transport is given (the robot's, or a fake one in tests). The token is never written in messages.
 */
class TandoorClient(val base: String, private val token: String, private val transport: ToqueSite.Transport) {

    /** Refusal or unreadable reply; [status]: HTTP code (0: not a Tandoor server). */
    class TandoorException(val status: Int, message: String) : IOException(message)

    /** A recipe of the list: [stamp] changes when the recipe or its photo change; [image] its photo address. */
    class Summary(val id: Long, val stamp: String, val image: String)

    class Page(val items: List<Summary>, val total: Int, val hasNext: Boolean)

    /** A page of the recipe list. */
    fun page(n: Int, perPage: Int = PER_PAGE): Page {
        val m = get("/api/recipe/?page=$n&page_size=$perPage")
        if (m["results"] !is List<*>) throw TandoorException(0, tr("Pas de serveur Tandoor à cette adresse"))
        val items = m["results"].list().mapNotNull { any ->
            val o = any.obj()
            val id = (o["id"] as? Number)?.toLong() ?: return@mapNotNull null
            val image = absolute(o.str("image").orEmpty().trim())
            Summary(id, (o.str("updated_at") ?: "") + "|" + image, image)
        }
        return Page(items, m.int("count") ?: items.size, m["next"] is String)
    }

    /** The detail of a recipe (Tandoor JSON, converted by [TandoorRecipes.toRecipe]). */
    fun recipe(id: Long): Map<String, Any?> = get("/api/recipe/$id/")

    /** Headers to download a photo (Tandoor may serve media only to signed-in clients). */
    val photoHeaders: Map<String, String> get() = mapOf("Authorization" to "Bearer $token")

    private fun absolute(url: String): String = if (url.startsWith("/")) base + url else url

    private fun get(path: String): Map<String, Any?> {
        val r = transport.send("GET", base + path, mapOf("Accept" to "application/json", "Authorization" to "Bearer $token"), null)
        if (r.code !in 200..299) throw error(r)
        return parse(r).ifEmpty { throw TandoorException(r.code, tr("Réponse illisible du serveur Tandoor")) }
    }

    companion object {
        const val PER_PAGE = 100

        /** Server address as typed (« ricette.casa.lan », « https://…/view/recipe/3 »), or null. Same rules as Mealie. */
        fun normalize(url: String): String? {
            var raw = url.trim()
            // A page of the web interface pasted as is: keep only the installation path.
            val start = raw.indexOf("://").let { if (it < 0) 0 else it + 3 }
            for (cut in listOf("/view/", "/search", "/settings", "/accounts/", "/list/", "/edit/")) {
                val i = raw.indexOf(cut, start)
                if (i >= 0) raw = raw.substring(0, i)
            }
            return MealieClient.normalize(raw)
        }

        private fun parse(r: ToqueSite.Reply): Map<String, Any?> = try {
            Json.parse(r.body).obj()
        } catch (_: Exception) {
            emptyMap()
        }

        private fun error(r: ToqueSite.Reply): TandoorException = when (r.code) {
            401, 403 -> TandoorException(r.code, tr("Jeton refusé par Tandoor : vérifiez le jeton et sa portée (read)"))
            404 -> TandoorException(0, tr("Pas de serveur Tandoor à cette adresse"))
            in 300..399 -> TandoorException(r.code, tr("Le serveur redirige ailleurs : essayez l'adresse en https://"))
            else -> TandoorException(r.code, tr("Réponse %d du serveur Tandoor", r.code))
        }
    }
}

/**
 * Read-only sync with Tandoor: every recipe of the server reaches the robot; only the changed ones
 * (date or photo) are asked again; those removed from Tandoor leave the robot, but only after a
 * complete list (a cut list removes nothing).
 */
class TandoorSync(private val client: TandoorClient, private val store: Store, private val robot: () -> RobotProfile = { RobotProfiles.active }) {

    interface Store {
        /** Recipe number → stamp ([TandoorClient.Summary.stamp]) of the recipes already received. */
        var index: Map<String, String>
        fun tandoorIds(): Set<String>
        fun save(recipes: List<Recipe>)
        fun removeTandoorExcept(keep: Set<String>)
        fun listed(keep: Set<String>) {}
    }

    class Result(val ok: Boolean, val added: Int, val updated: Int, val removed: Int, val message: String)

    class Stopped : Exception()

    fun run(stop: () -> Boolean = { false }): Result {
        val present = store.tandoorIds()
        val index = HashMap(store.index)
        val listed = LinkedHashMap<Long, TandoorClient.Summary>()
        var added = 0
        var updated = 0
        var removed = 0
        var skipped = 0
        try {
            var total: Int
            var n = 1
            while (true) {
                if (stop()) throw Stopped()
                val p = client.page(n)
                for (s in p.items) listed[s.id] = s
                total = p.total
                if (p.items.isEmpty() || !p.hasNext || n >= MAX_PAGES) break
                n++
            }
            val todo = listed.values.filter { s -> TandoorRecipes.toqueId(s.id) !in present || index[s.id.toString()] != s.stamp }
            val batch = ArrayList<Recipe>(BATCH)
            fun flush() {
                if (batch.isEmpty()) return
                store.save(batch)
                store.index = HashMap(index)
                batch.clear()
            }
            for (s in todo) {
                if (stop()) {
                    flush()
                    throw Stopped()
                }
                val r = try {
                    TandoorRecipes.toRecipe(client.recipe(s.id), robot())
                } catch (e: TandoorClient.TandoorException) {
                    if (e.status == 401 || e.status == 403) throw e
                    null
                }
                if (r == null) {
                    skipped++
                    continue
                }
                if (r.id in present) updated++ else added++
                index[s.id.toString()] = s.stamp
                batch += r
                if (batch.size >= BATCH) flush()
            }
            flush()
            if (listed.size >= total) {
                val keep = listed.keys.mapTo(HashSet()) { TandoorRecipes.toqueId(it) }
                removed = present.count { it !in keep }
                if (removed > 0) store.removeTandoorExcept(keep)
                store.listed(keep)
                index.keys.retainAll(listed.keys.map { it.toString() }.toSet())
                store.index = HashMap(index)
            }
        } catch (e: Stopped) {
            return Result(false, added, updated, removed, tr("Synchro arrêtée"))
        } catch (e: TandoorClient.TandoorException) {
            return Result(false, added, updated, removed, e.message.orEmpty())
        } catch (e: javax.net.ssl.SSLException) {
            return Result(false, added, updated, removed, tr("Certificat du serveur Tandoor non reconnu"))
        } catch (e: IOException) {
            return Result(false, added, updated, removed, tr("Serveur Tandoor injoignable"))
        }
        val parts = ArrayList<String>()
        if (added > 0) parts += tr("%d ajoutée(s)", added)
        if (updated > 0) parts += tr("%d mise(s) à jour", updated)
        if (removed > 0) parts += tr("%d retirée(s)", removed)
        if (skipped > 0) parts += tr("%d illisible(s)", skipped)
        return Result(true, added, updated, removed, if (parts.isEmpty()) tr("Déjà à jour") else parts.joinToString(", "))
    }

    companion object {
        private const val BATCH = 20
        private const val MAX_PAGES = 50
    }
}
