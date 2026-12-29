package app.toque.core

import app.toque.core.ai.*
import app.toque.core.json.Json
import app.toque.core.machine.Limits
import app.toque.core.recipes.*
import app.toque.core.robot.RobotProfiles
import app.toque.core.voice.VoicePcm
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AiProtocolTest {
    private val good = """{
      "title":"Soupe","servings":4,"totalMinutes":25,"difficulty":1,"language":"fr",
      "ingredients":[{"name":"carotte","qty":"300","unit":"g"}],
      "steps":[{"text":"Ajouter de l'eau.","machine":null,"weigh":null},
        {"text":"Cuire.","machine":{"seconds":600,"speed":1,"tempC":100,"reverse":false,"accessory":"blade"},"weigh":null}]
    }"""

    @After fun resetRobot() { RobotProfiles.active = RobotProfiles.MC_CONNECT }

    @Test fun aiRecipeIsMarkedAndEveryPoweredStepMustBeReviewed() {
        RobotProfiles.active = RobotProfiles.MC_CONNECT
        val recipe = AiProtocol.parseRecipe(good)
        assertTrue(recipe.aiAssisted)
        assertTrue(UserRecipes.isAi(recipe.id))
        assertEquals(RecipeSource.USER, recipe.source)
        assertTrue(recipe.steps[1].needsReview)
        assertTrue(recipe.steps[1].reviewAlone)
        assertNull(AiRecipes.problem(recipe))
        assertTrue(RecipeCodec.decode(RecipeCodec.encode(recipe))!!.aiAssisted)
        val legacy = recipe.copy(aiGenerated = false)
        assertTrue(legacy.aiAssisted)
        assertTrue(UserRecipes.copyOf(legacy).aiAssisted)
        assertTrue(UserRecipes.isAi(UserRecipes.copyOf(legacy).id))
        assertFalse(RecipeCodec.toMap(UserRecipes.blank()).containsKey("aiGenerated"))
    }

    @Test fun dangerousAndMalformedGeneratedParametersAreRejected() {
        RobotProfiles.active = RobotProfiles.MC_CONNECT
        for (invalid in listOf(
            good.replace("\"speed\":1", "\"speed\":8"),
            good.replace("\"tempC\":100", "\"tempC\":999"),
            good.replace("\"tempC\":100", "\"tempC\":41"),
            good.replace("\"seconds\":600", "\"seconds\":0"),
            good.replace("\"seconds\":600", "\"seconds\":999999999999"),
            good.replace("\"seconds\":600", "\"seconds\":6.5"),
            good.replace("\"speed\":1", "\"speed\":\"1\""),
            good.replace("\"accessory\":\"blade\"", "\"accessory\":\"unknown\""),
            good.replace("\"accessory\":\"blade\"", "\"accessory\":\"blade\",\"program\":\"turbo\""),
            good.replace("\"reverse\":false", "\"reverse\":\"false\""),
            good.replace("\"tempC\":100", "\"tempC\":0").replace("\"speed\":1", "\"speed\":0"),
        )) assertTrue(runCatching { AiProtocol.parseRecipe(invalid) }.isFailure)
        val recipe = AiProtocol.parseRecipe(good)
        val edited = recipe.copy(steps = listOf(Step("Bad", StepMachine(seconds = 6, speed = 10, tempC = 100))))
        assertNotNull(AiRecipes.problem(edited))
    }

    @Test fun localSearchAppliesIngredientsTimeAndExclusions() {
        fun dish(id: String, names: List<String>, minutes: Int, tags: List<String> = listOf("vegetarisch")) =
            Recipe(id, "Eintopf", tags = tags, totalMinutes = minutes,
                ingredients = listOf(IngredientGroup(items = names.map { Ingredient(name = it) })))
        val index = SearchIndex(listOf(
            dish("yes", listOf("Kartoffeln", "Zucchini"), 25),
            dish("cream", listOf("Kartoffeln", "Zucchini", "Sahne"), 25),
            dish("slow", listOf("Kartoffeln", "Zucchini"), 50),
            dish("one", listOf("Zucchini"), 15),
            dish("meat", listOf("Kartoffeln", "Zucchini", "Speck"), 25, emptyList()),
        ))
        val search = AiProtocol.parseSearch("""{"query":"Eintopf","ingredients":["Kartoffeln","Zucchini"],"exclude":["Sahne"],"maxMinutes":30,"diet":"vegetarian","servings":4}""")
        assertEquals(listOf("yes"), search.select(index, RecipeFilter()).map { it.entry.id })
    }

    @Test fun uploadWavHasCorrectLittleEndianPcmAndLength() {
        val clip = VoicePcm.normalize(shortArrayOf(-100, 0, 100), 3, 16000)
        val out = ByteArrayOutputStream()
        VoiceWav.write(clip, out)
        val bytes = out.toByteArray()
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(VoiceWav.size(clip), bytes.size)
        assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
        assertEquals(42, b.getInt(4))
        assertEquals(16000, b.getInt(24))
        assertEquals(6, b.getInt(40))
        assertEquals(-100, b.getShort(44).toInt())
        assertEquals(100, b.getShort(48).toInt())
    }

    @Test fun responseMustBeCompleteAndContainOnlyText() {
        assertEquals("{}", AiProtocol.responseText("""{"status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"{}"}]}]}"""))
        assertTrue(runCatching { AiProtocol.responseText("""{"status":"incomplete","output":[]}""") }.isFailure)
        assertTrue(runCatching { AiProtocol.responseText("""{"status":"completed","output":[{"type":"message","content":[{"type":"refusal","refusal":"no"}]}]}""") }.isFailure)
        val req = Json.parse(AiProtocol.responseRequest("gpt-6-luna", "instructions", "request", true)) as Map<*, *>
        assertEquals(false, req["store"])
        assertEquals(AiProtocol.RECIPE_TOKENS.toLong(), req["max_output_tokens"])
    }

    @Test fun sensitivityIsBoundedAndCostsAreEstimates() {
        val clip = VoicePcm.normalize(shortArrayOf(200), 1, 16000, 4.0)
        assertEquals(4.0, clip.gain, 0.0)
        assertEquals(0.001125, AiModels.audioCost("gpt-transcribe", 15.0)!!, 0.0000001)
        assertEquals(0.0017, AiModels.textCost("gpt-6-luna", 2000, 3000)!!, 0.0000001)
        assertEquals(0.0017, AiModels.recipeCost("gpt-6-luna")!!, 0.0000001)
        assertEquals(0.0077, AiModels.recipeCost("mistral-large-4-0")!!, 0.0000001)
        assertEquals(0.000255, AiModels.searchCost("mistral-small-latest")!!, 0.0000001)
        assertEquals(0.0035, AiModels.audioCost("voxtral-mini-transcribe-3-1", 60.0)!!, 0.0000001)
        // Pas de tarif dans la documentation : pas d'estimation, plutôt qu'un chiffre inventé.
        assertNull(AiModels.audioCost("voxtral-mini-transcribe-3", 60.0))
        assertNull(AiModels.textCost("modele-inconnu", 1, 1))
    }

    /** Chaque fournisseur a son hôte, ses modèles, et un petit modèle pour la recherche. */
    @Test fun providersKeepTheirOwnHostAndModels() {
        assertEquals(listOf("openai", "mistral", "anthropic"), AiProviders.all.map { it.id })
        assertEquals(3, AiProviders.all.map { it.host }.toSet().size)
        for (p in AiProviders.all) {
            assertTrue(p.id, Regex("api\\.[a-z]+\\.(com|ai)").matches(p.host))
            assertTrue(p.recipe in p.text)
            // La recherche part au modèle le moins cher du fournisseur, même quand il n'est pas proposé pour les recettes.
            assertEquals((p.text + p.search).minByOrNull { AiModels.searchCost(it)!! }, p.search)
            for (m in p.text) assertNotNull(m, AiModels.textRates(m))
        }
        assertSame(AiProviders.MISTRAL, AiProviders.of("mistral"))
        assertSame(AiProviders.OPENAI, AiProviders.of("inconnu"))
        assertSame(AiProviders.OPENAI, AiProviders.of(null))
        // L'image n'est proposée que là où elle existe.
        assertEquals(listOf(AiProviders.OPENAI), AiProviders.forImages)
        assertEquals(AiProviders.all, AiProviders.forText)
        // Claude ne transcrit pas la voix : il n'est proposé que pour le texte.
        assertEquals(listOf(AiProviders.OPENAI, AiProviders.MISTRAL), AiProviders.forSpeech)
    }

    /** Anthropic : schéma imposé, effort toujours écrit, rien de ce que l'API refuse ; seule une réponse terminée est lue. */
    @Test fun anthropicRequestsCarryTheSchemaAndAnswersAreReadStrictly() {
        val schemas = mapOf(AiProtocol.Ask.SEARCH to AiProtocol.searchSchema, AiProtocol.Ask.RECIPE to AiProtocol.recipeSchema,
            AiProtocol.Ask.TIDY to AiProtocol.tidySchema)
        val caps = mapOf(AiProtocol.Ask.SEARCH to AiProtocol.SEARCH_REASONING_TOKENS, AiProtocol.Ask.RECIPE to AiProtocol.RECIPE_TOKENS,
            AiProtocol.Ask.TIDY to AiProtocol.TIDY_TOKENS)
        for (ask in AiProtocol.Ask.values()) {
            val body = Json.parse(AiProtocol.anthropicRequest("claude-sonnet-5-6", "consignes", "demande", ask)) as Map<*, *>
            // Ni « temperature » ni « thinking » : l'API refuse la première, et la seconde ne se coupe pas.
            assertEquals(setOf("model", "max_tokens", "system", "messages", "output_config"), body.keys)
            assertEquals("claude-sonnet-5-6", body["model"])
            assertEquals(caps[ask]!!.toLong(), body["max_tokens"])
            assertEquals("consignes", body["system"])
            assertEquals(listOf(mapOf("role" to "user", "content" to "demande")), body["messages"])
            assertEquals(mapOf("effort" to "low", "format" to mapOf("type" to "json_schema",
                "schema" to Json.parse(Json.write(schemas[ask])))), body["output_config"])
        }

        fun answer(reason: String, vararg blocks: Map<String, String>) =
            Json.write(mapOf("type" to "message", "content" to blocks.toList(), "stop_reason" to reason))
        val thinking = mapOf("type" to "thinking", "thinking" to "", "signature" to "x")
        val search = """{"query":"soupe","ingredients":["courge"],"exclude":[],"maxMinutes":0,"diet":"any","servings":0}"""
        val text = AiProtocol.anthropicText(answer("end_turn", thinking, mapOf("type" to "text", "text" to search)))
        assertEquals(listOf("courge"), AiProtocol.parseSearch(text).ingredients)
        // Coupée, refusée ou hors du schéma : jamais lue, même si le JSON a l'air entier.
        for (reason in listOf("max_tokens", "refusal", "schema_enforcement_failed", "pause_turn"))
            assertTrue(reason, runCatching { AiProtocol.anthropicText(answer(reason, mapOf("type" to "text", "text" to search))) }.isFailure)
        assertTrue(runCatching { AiProtocol.anthropicText(answer("end_turn", thinking)) }.isFailure)
        assertTrue(runCatching { AiProtocol.anthropicText("<html>") }.isFailure)

        // Une recette de Claude passe par la même relecture que les autres ; les tarifs donnent une estimation.
        assertEquals("claude-sonnet-5-6", AiProviders.ANTHROPIC.recipe)
        assertTrue("claude-haiku-5-5" in AiProviders.ANTHROPIC.text)
        assertEquals(0.0017, AiModels.recipeCost("claude-haiku-5-5")!!, 1e-9)
        assertEquals(0.034, AiModels.recipeCost(AiProviders.ANTHROPIC.recipe)!!, 1e-9)
        val credit = """{"type":"error","error":{"type":"invalid_request_error","message":"Your credit balance is too low to access the Anthropic API."},"request_id":"req_1"}"""
        assertEquals("Erreur du service IA (400).\ninvalid_request_error · Your credit balance is too low to access the Anthropic API.",
            AiProtocol.refusalText(400, "Anthropic (Claude)", credit))
        assertEquals("Anthropic (Claude) a refusé la clé API.", AiProtocol.refusalText(401, "Anthropic (Claude)", credit))
        assertFalse("api03" in AiProtocol.errorSummary("""{"type":"error","error":{"type":"x","message":"key sk-ant-api03-abc_DEF-123 invalid"}}"""))
        val models = """{"data":[{"type":"model","id":"claude-sonnet-5-6"},{"type":"model","id":"claude-haiku-5-5"}],"has_more":false}"""
        assertEquals(listOf("claude-opus-5-6"), AiProtocol.missingModels(AiProviders.ANTHROPIC, models))
    }

    /** Mistral : même schéma, mêmes plafonds ; un effort que chaque modèle accepte ; réponse en chaîne ou en morceaux. */
    @Test fun mistralRequestsCarryTheSchemaAndAnswersAreReadStrictly() {
        fun body(model: String, recipe: Boolean, strict: Boolean) =
            Json.parse(AiProtocol.mistralChatRequest(model, "consignes", "demande", recipe, strict)) as Map<*, *>
        val search = body("mistral-small-latest", recipe = false, strict = true)
        assertEquals("mistral-small-latest", search["model"])
        assertEquals("none", search["reasoning_effort"])
        assertEquals(AiProtocol.SEARCH_TOKENS.toLong(), search["max_tokens"])
        val messages = search["messages"] as List<*>
        assertEquals(mapOf("role" to "system", "content" to "consignes"), messages[0])
        assertEquals(mapOf("role" to "user", "content" to "demande"), messages[1])
        val format = search["response_format"] as Map<*, *>
        assertEquals("json_schema", format["type"])
        val schema = format["json_schema"] as Map<*, *>
        assertEquals("search", schema["name"])
        assertEquals(true, schema["strict"])
        assertEquals(Json.parse(Json.write(AiProtocol.searchSchema)), schema["schema"])

        val recipe = body("mistral-large-4-0", recipe = true, strict = true)
        assertEquals("low", recipe["reasoning_effort"])
        assertEquals(AiProtocol.RECIPE_TOKENS.toLong(), recipe["max_tokens"])
        assertEquals("recipe", ((recipe["response_format"] as Map<*, *>)["json_schema"] as Map<*, *>)["name"])
        // Une recherche avec réflexion garde de la marge ; un modèle inconnu ne reçoit aucun effort.
        assertEquals(AiProtocol.SEARCH_REASONING_TOKENS.toLong(), body("mistral-large-4-0", false, true)["max_tokens"])
        assertFalse(body("modele-inconnu", false, true).containsKey("reasoning_effort"))
        // Pour les recettes : Large 4 seul, avec l'effort « low ». Le petit modèle reste celui de la recherche, sans y être proposé.
        assertEquals(listOf("mistral-large-4-0"), AiProviders.MISTRAL.text)
        assertEquals("mistral-large-4-0", AiProviders.MISTRAL.recipe)
        assertEquals("mistral-small-latest", AiProviders.MISTRAL.search)
        assertEquals(listOf("low"), AiProviders.MISTRAL.text.map { AiProtocol.mistralEffort(it) })
        assertEquals("none", AiProtocol.mistralEffort(AiProviders.MISTRAL.search))
        // Mistral 5 Flash, retiré du choix : ni effort connu, ni tarif.
        assertEquals(null, AiProtocol.mistralEffort("mistral-5-flash"))
        assertEquals(null, AiModels.recipeCost("mistral-5-flash"))

        // La même demande sans effort de réflexion : le champ n'est pas envoyé, le reste est identique.
        val plain = Json.parse(AiProtocol.mistralChatRequest("mistral-small-latest", "consignes", "demande", false, true, withEffort = false)) as Map<*, *>
        assertFalse(plain.containsKey("reasoning_effort"))
        assertEquals(AiProtocol.SEARCH_REASONING_TOKENS.toLong(), plain["max_tokens"])
        assertEquals(search - "reasoning_effort" - "max_tokens", plain - "max_tokens")
        // Les formes essayées tour à tour : schéma et effort, schéma sans effort, JSON libre. Sans effort prévu, deux.
        assertEquals(listOf(true to true, true to false, false to false), AiProtocol.mistralVariants("mistral-small-latest"))
        assertEquals(listOf(true to true, true to false, false to false), AiProtocol.mistralVariants("mistral-large-4-0"))
        assertEquals(listOf(true to false, false to false), AiProtocol.mistralVariants("mistral-5-flash"))
        // Seuls les refus de forme font essayer la suivante : pas une clé refusée, un compte sans crédit ou un quota.
        assertEquals(listOf(400, 404, 422), (400..599).filter { AiProtocol.mistralRetryable(it) })

        // Schéma refusé par le service : JSON libre, le schéma passe dans les consignes.
        val loose = body("mistral-small-latest", recipe = true, strict = false)
        assertEquals(mapOf("type" to "json_object"), loose["response_format"])
        val system = ((loose["messages"] as List<*>)[0] as Map<*, *>)["content"] as String
        assertTrue(system.startsWith("consignes\n") && system.contains("\"additionalProperties\":false") && system.contains("\"tempC\""))

        val json = """{"query":"soupe","ingredients":[],"exclude":[],"maxMinutes":0,"diet":"any","servings":0}"""
        fun answer(content: String, finish: String = "stop") =
            """{"choices":[{"index":0,"finish_reason":"$finish","message":{"role":"assistant","content":$content}}],"usage":{"prompt_tokens":1}}"""
        assertEquals(json, AiProtocol.mistralChatText(answer(Json.write(json))))
        // Réponse en morceaux (réflexion) : seul le texte compte.
        val chunks = Json.write(listOf(mapOf("type" to "thinking", "thinking" to listOf(mapOf("type" to "text", "text" to "…"))),
            mapOf("type" to "text", "text" to json)))
        assertEquals(json, AiProtocol.mistralChatText(answer(chunks)))
        assertEquals("soupe", AiProtocol.parseSearch(AiProtocol.mistralChatText(answer(chunks))).query)
        // JSON libre entouré de ``` : l'objet seul.
        assertEquals(json, AiProtocol.mistralChatText(answer(Json.write("```json\n$json\n```"))))
        // Réponse coupée, vide ou sans choix : jamais lue à moitié.
        assertTrue(runCatching { AiProtocol.mistralChatText(answer(Json.write(json), "length")) }.isFailure)
        assertTrue(runCatching { AiProtocol.mistralChatText(answer("\"  \"")) }.isFailure)
        assertTrue(runCatching { AiProtocol.mistralChatText("""{"choices":[]}""") }.isFailure)
        // Une recette venue de Mistral passe par la même relecture de sécurité.
        assertTrue(AiProtocol.parseRecipe(AiProtocol.mistralChatText(answer(Json.write(good)))).aiAssisted)
        assertTrue(runCatching {
            AiProtocol.parseRecipe(AiProtocol.mistralChatText(answer(Json.write(good.replace("\"speed\":1", "\"speed\":8")))))
        }.isFailure)
    }

    /** Chaque limite de sécurité de la machine refuse une recette IA ; juste en dessous, elle passe. */
    @Test fun everyMachineLimitRejectsAnAiRecipe() {
        RobotProfiles.active = RobotProfiles.MC_CONNECT
        fun recipe(seconds: Int, speed: Int, tempC: Int, reverse: Boolean = false, accessory: String = "blade") =
            good.replace("\"seconds\":600,\"speed\":1,\"tempC\":100,\"reverse\":false,\"accessory\":\"blade\"",
                "\"seconds\":$seconds,\"speed\":$speed,\"tempC\":$tempC,\"reverse\":$reverse,\"accessory\":\"$accessory\"")
        fun accepted(json: String) = runCatching { AiProtocol.parseRecipe(json) }.isSuccess
        // En chauffe : vitesse 3 au plus.
        assertTrue(accepted(recipe(600, Limits.MAX_SPEED_HEATED, 100)))
        assertFalse(accepted(recipe(600, Limits.MAX_SPEED_HEATED + 1, 100)))
        // En sens inverse : vitesse 3 au plus.
        assertTrue(accepted(recipe(60, Limits.MAX_SPEED_REVERSE, 0, reverse = true)))
        assertFalse(accepted(recipe(60, Limits.MAX_SPEED_REVERSE + 1, 0, reverse = true)))
        // Au fouet : vitesse 4 au plus.
        assertTrue(accepted(recipe(60, 4, 0, accessory = "whisk")))
        assertFalse(accepted(recipe(60, 5, 0, accessory = "whisk")))
        // Au-dessus de la vitesse 6 : 15 minutes au plus.
        assertTrue(accepted(recipe(900, 7, 0)))
        assertFalse(accepted(recipe(901, 7, 0)))
        // Durée : 99 minutes au plus, une seconde au moins.
        assertTrue(accepted(recipe(5940, 1, 100)))
        assertFalse(accepted(recipe(5941, 1, 100)))
        assertFalse(accepted(recipe(0, 1, 100)))
        // Température : seulement celles de la table de la machine, 130 °C au plus.
        val table = RobotProfiles.active.capabilities.temperaturesC
        assertTrue(accepted(recipe(600, 1, table.maxOrNull()!!)))
        assertFalse(accepted(recipe(600, 1, table.maxOrNull()!! + 5)))
        assertFalse(accepted(recipe(600, 1, (37..130).first { it !in table })))
        // Vitesse : 10 au plus ; à l'arrêt sans chauffe, il n'y a rien à lancer.
        assertTrue(accepted(recipe(60, 10, 0)))
        assertFalse(accepted(recipe(60, 11, 0)))
        assertFalse(accepted(recipe(60, 0, 0)))
        // Sans mélange : 120 °C au plus.
        assertFalse(accepted(recipe(600, 0, 130)))
    }

    @Test fun chosenDietsBecomeMandatoryInstructions() {
        assertEquals("", AiDiets.instructions(emptySet()))
        assertEquals("", AiDiets.instructions(setOf("inconnu")))
        val text = AiDiets.instructions(setOf("lactose_free", "vegan", "inconnu"))
        assertTrue(text.contains("mandatory"))
        assertTrue(text.contains("- Vegan:"))
        assertTrue(text.contains("- Lactose intolerance:"))
        assertFalse(text.contains("Kosher"))
        // L'ordre est celui de la liste, pas celui du réglage : la même demande donne les mêmes consignes.
        assertTrue(text.indexOf("Vegan") < text.indexOf("Lactose"))
        assertEquals(listOf("vegan", "lactose_free"), AiDiets.of(listOf("lactose_free", "vegan")).map { it.id })
        assertEquals(AiDiets.all.size, AiDiets.all.map { it.id }.toSet().size)
        assertEquals(AiDiets.all.size, AiDiets.all.map { it.label }.toSet().size)
        for (wanted in listOf("vegetarian", "vegan", "keto", "paleo", "dash", "lactose_free", "gluten_free"))
            assertTrue(wanted, AiDiets.all.any { it.id == wanted })
        // Un identifiant ne contient ni virgule ni espace : le réglage les enregistre séparés par des virgules.
        assertTrue(AiDiets.all.all { Regex("[a-z_]+").matches(it.id) && it.rule.endsWith(".") })
    }

    @Test fun theImageRequestSendsOnlyTitleAndIngredients() {
        val recipe = AiProtocol.parseRecipe(good).copy(notes = "note privée")
        val prompt = AiProtocol.imagePrompt(recipe)
        assertTrue(prompt.contains("\"Soupe\""))
        assertTrue(prompt.contains("carotte"))
        assertFalse(prompt.contains("Cuire"))
        assertFalse(prompt.contains("note privée"))
        assertTrue(prompt.contains("No text"))
        val req = Json.parse(AiProtocol.imageRequest("gpt-image-2.6-flare", prompt, "low")) as Map<*, *>
        assertEquals("gpt-image-2.6-flare", req["model"])
        assertEquals(1L, req["n"])
        assertEquals("1536x1024", req["size"])
        assertEquals("low", req["quality"])
        assertEquals("jpeg", req["output_format"])
        assertEquals(prompt, req["prompt"])
        assertFalse(req.containsKey("response_format"))
        assertTrue(AiModels.image.contains(AiModels.image.first()) && AiModels.imageQualities.first() == "low")
    }

    @Test fun theImageAnswerMustCarryAnImage() {
        val b64 = "A".repeat(1200)
        val answer = AiProtocol.imageResponse("""{"data":[{"b64_json":"$b64"}],"usage":{"input_tokens":60,"output_tokens":1500}}""")
        assertEquals(b64, answer.base64)
        assertEquals(60, answer.inputTokens)
        assertEquals(1500, answer.outputTokens)
        assertEquals(0.0453, AiModels.imageCost(answer.inputTokens, answer.outputTokens), 0.0000001)
        val bare = AiProtocol.imageResponse("""{"data":[{"b64_json":"$b64"}]}""")
        assertEquals(0, bare.inputTokens + bare.outputTokens)
        assertTrue(runCatching { AiProtocol.imageResponse("""{"data":[]}""") }.isFailure)
        assertTrue(runCatching { AiProtocol.imageResponse("""{"data":[{"b64_json":"court"}]}""") }.isFailure)
        assertTrue(runCatching { AiProtocol.imageResponse("""{"error":{"code":"moderation_blocked"}}""") }.isFailure)
    }

    @Test fun onlyOwnImageNamesAreRecognised() {
        val name = AiRecipes.newImageName()
        assertTrue(name, AiRecipes.isImage(name))
        assertNotEquals(name, AiRecipes.newImageName())
        assertFalse(AiRecipes.isImage("mealie-12.jpg"))
        assertFalse(AiRecipes.isImage("ai-../../secret.jpg"))
        assertFalse(AiRecipes.isImage("ai-12345678-1234-1234-1234-123456789abc.jpg.part"))
        assertFalse(AiRecipes.isImage(""))
    }

    /** gpt-6.2-sol refuse « reasoning.effort = none » (HTTP 400 vu sur le robot) : chaque modèle reçoit un effort qu'il accepte. */
    @Test fun everyModelGetsAReasoningEffortItAccepts() {
        fun body(model: String, recipe: Boolean) = Json.parse(AiProtocol.responseRequest(model, "i", "r", recipe)) as Map<*, *>
        fun effort(model: String, recipe: Boolean) = (body(model, recipe)["reasoning"] as Map<*, *>)["effort"]
        assertEquals("none", effort("gpt-6-luna", false))
        assertEquals("none", effort("gpt-6.1-terra", false))
        assertEquals("low", effort("gpt-6.2-sol", false))
        assertEquals("low", effort("modele-inconnu", false))
        for (model in AiProviders.OPENAI.text) assertEquals(model, "low", effort(model, true))
        // La réflexion compte dans le plafond de sortie : une recherche avec réflexion a de la marge.
        assertEquals(AiProtocol.SEARCH_TOKENS.toLong(), body("gpt-6-luna", false)["max_output_tokens"])
        assertEquals(AiProtocol.SEARCH_REASONING_TOKENS.toLong(), body("gpt-6.2-sol", false)["max_output_tokens"])
        assertTrue(AiProtocol.SEARCH_REASONING_TOKENS > AiProtocol.SEARCH_TOKENS && AiProtocol.RECIPE_TOKENS >= 10000)
        assertTrue(AiProviders.OPENAI.text.containsAll(AiModels.withoutReasoning))
    }

    @Test fun aRefusalIsSummarisedWithoutAnyKey() {
        val raw = """{"error":{"message":"Unsupported value: 'none' is not supported with this model.\n See sk-proj-AbC_123-xyz*** docs.",
            "type":"invalid_request_error","param":"reasoning.effort","code":"unsupported_value"}}"""
        val summary = AiProtocol.errorSummary(raw)
        assertTrue(summary, summary.startsWith("unsupported_value · reasoning.effort · Unsupported value"))
        assertFalse(summary, summary.contains("AbC_123"))
        assertFalse(summary.contains("\n"))
        assertEquals("unsupported_value : reasoning.effort", AiProtocol.errorCode(raw))
        assertEquals("", AiProtocol.errorSummary("<html>Bad gateway</html>"))
        assertEquals("", AiProtocol.errorSummary(""))
        assertEquals("", AiProtocol.errorCode("""{"error":"texte"}"""))
        assertTrue(AiProtocol.errorSummary("""{"error":{"message":"${"x y ".repeat(300)}"}}""").length == 300)
    }

    /** Les refus de Mistral ont d'autres formes : même résumé, et une clé (32 lettres et chiffres) n'y reste jamais. */
    @Test fun mistralRefusalsAreSummarisedToo() {
        assertEquals("Invalid API Key", AiProtocol.errorSummary("""{"detail":"Invalid API Key"}"""))
        assertEquals("", AiProtocol.errorCode("""{"detail":"Invalid API Key"}"""))
        val validation = """{"detail":[{"type":"extra_forbidden","loc":["body","response_format","json_schema","schema","anyOf"],"msg":"Extra inputs are not permitted"}]}"""
        assertEquals("extra_forbidden · body.response_format.json_schema.schema.anyOf · Extra inputs are not permitted", AiProtocol.errorSummary(validation))
        assertEquals("extra_forbidden : body.response_format.json_schema.schema.anyOf", AiProtocol.errorCode(validation))
        val flat = """{"object":"error","message":"Invalid model: voxtral-mini-transcribe-3-1 for key 0123456789abcdefABCDEF0123456789","type":"invalid_model","param":null,"code":"1500"}"""
        val summary = AiProtocol.errorSummary(flat)
        // Le nom du modèle reste lisible, la clé non.
        assertEquals("1500 · Invalid model: voxtral-mini-transcribe-3-1 for key …", summary)
        assertEquals("1500", AiProtocol.errorCode(flat))
        assertEquals("invalid_request_error", AiProtocol.errorCode("""{"message":"x","type":"invalid_request_error"}"""))
        assertEquals("", AiProtocol.errorSummary("""{"detail":[]}"""))
    }

    /** L'écran dit qui refuse et pourquoi : une clé refusée, un compte sans crédit et un modèle interdit ne se ressemblent pas. */
    @Test fun aRefusalNamesTheProviderAndTheReason() {
        app.toque.core.i18n.I18n.select("fr")
        // Mistral, compte « Free mode » : vu sur le robot le 22/12/2026 (transcription, HTTP 402, code 2314).
        val free = """{"object":"error","message":"You need a subscription to access this API.","type":"billing_no_api_budget_configured","param":null,"code":"2314","raw_status_code":402}"""
        assertEquals("Mistral refuse la demande : l'usage de l'API n'est pas activé ou payé pour ce compte.\n" +
            "2314 · You need a subscription to access this API.", AiProtocol.refusalText(402, "Mistral", free))
        // Clé valable, modèle hors de l'offre.
        val tier = """{"object":"error","message":"Model not available on your subscription tier.","type":"forbidden","param":null,"code":"2306"}"""
        assertEquals("Mistral refuse l'accès : modèle ou compte non autorisé.\n2306 · Model not available on your subscription tier.",
            AiProtocol.refusalText(403, "Mistral", tier))
        // Clé refusée : le fournisseur est nommé, et rien du corps n'est repris, même s'il cite un morceau de clé.
        assertEquals("OpenAI a refusé la clé API.", AiProtocol.refusalText(401, "OpenAI",
            """{"error":{"message":"Incorrect API key provided: sk-proj-AbCd.","code":"invalid_api_key"}}"""))
        assertEquals("Mistral a refusé la clé API.", AiProtocol.refusalText(401, "Mistral", """{"detail":"Invalid API Key"}"""))
        assertTrue(AiProtocol.refusalText(429, "Mistral", """{"message":"Rate limit exceeded","type":"rate_limited","code":"1300"}""")
            .startsWith("Quota IA atteint. Vérifiez votre crédit Mistral.\n1300 · Rate limit exceeded"))
        // Autre refus : le code HTTP, puis ce que le service en dit ; rien de plus si le corps n'est pas une erreur connue.
        assertEquals("Erreur du service IA (400).\n1500 · Invalid model: voxtral-inconnu",
            AiProtocol.refusalText(400, "Mistral", """{"object":"error","message":"Invalid model: voxtral-inconnu","type":"invalid_model","code":"1500"}"""))
        assertEquals("Erreur du service IA (503).", AiProtocol.refusalText(503, "OpenAI", "<html>Bad gateway</html>"))
        // Le message du service reste court et sans clé.
        val long = AiProtocol.refusalText(500, "OpenAI", """{"error":{"message":"${"mot ".repeat(200)} 0123456789abcdefABCDEF0123456789"}}""")
        assertTrue(long.substringAfter('\n').length <= 140 && !long.contains("0123456789abcdef"))
    }

    /** La liste des modèles du compte dit lesquels de ceux que Toque propose seront refusés. */
    @Test fun theModelListTellsWhichModelsTheAccountLacks() {
        val mistral = """{"object":"list","data":[
            {"id":"mistral-small-2603","object":"model","aliases":["mistral-small-latest","mistral-small-4-0-26-03"]},
            {"id":"mistral-large-4-0","aliases":["mistral-large"]},{"id":"mistral-5-flash","aliases":[]},
            {"id":"voxtral-mini-transcribe-3-1"},{"oops":true},"texte"]}"""
        assertTrue(AiProtocol.modelIds(mistral).containsAll(listOf("mistral-small-latest", "mistral-small-2603", "mistral-large", "mistral-5-flash")))
        assertEquals(listOf("voxtral-mini-transcribe-3"), AiProtocol.missingModels(AiProviders.MISTRAL, mistral))
        // Le modèle de la recherche compte aussi, bien qu'il ne soit pas proposé pour les recettes.
        assertEquals(listOf("voxtral-mini-transcribe-3", "mistral-small-latest"),
            AiProtocol.missingModels(AiProviders.MISTRAL, mistral.replace("mistral-small-latest", "autre")))
        // Les jetons comptés par le service, pour le journal : des nombres seulement, un niveau de détail au plus.
        assertEquals("prompt_tokens=812 completion_tokens=2950 completion_tokens_details.reasoning_tokens=1400",
            AiProtocol.usageSummary("""{"choices":[],"usage":{"prompt_tokens":812,"completion_tokens":2950,"note":"texte",
                "completion_tokens_details":{"reasoning_tokens":1400,"plus":{"profond":1}}}}"""))
        assertEquals("input_tokens=5 output_tokens=7", AiProtocol.usageSummary("""{"usage":{"input_tokens":5,"output_tokens":7}}"""))
        assertEquals("", AiProtocol.usageSummary("""{"usage":"x"}"""))
        assertEquals("", AiProtocol.usageSummary("<html>"))
        val openai = """{"object":"list","data":[{"id":"gpt-6-luna"},{"id":"gpt-6.1-terra"},{"id":"gpt-6.2-sol"},{"id":"gpt-transcribe"},
            {"id":"whisper-1"},{"id":"gpt-image-2.6-flare"},{"id":"gpt-image-2.6-sunburst"},{"id":"autre"}]}"""
        assertEquals(emptyList<String>(), AiProtocol.missingModels(AiProviders.OPENAI, openai))
        // Une liste illisible ou vide ne dit rien : aucun modèle n'est déclaré absent.
        for (raw in listOf("", "<html>", """{"data":[]}""", """{"data":"x"}""", """{"error":{"message":"x"}}"""))
            assertEquals(raw, emptyList<String>(), AiProtocol.missingModels(AiProviders.MISTRAL, raw))
        assertEquals(setOf("a"), AiProtocol.modelIds("""[{"id":"a"}]"""))
    }

    /** « Sans édulcorants » : ni édulcorants ni polyols, le sucre reste permis ; « riche en protéines » existe. */
    @Test fun sweetenersCanBeExcludedAndProteinAskedFor() {
        val rules = AiDiets.instructions(setOf("no_sweeteners", "high_protein"))
        assertTrue(rules, rules.contains("aspartame") && rules.contains("stevia") && rules.contains("erythritol"))
        assertTrue(rules.contains("Sugar, honey and syrups remain allowed."))
        assertTrue(rules.contains("High protein"))
        // « Sans alcool » : ni pour cuisiner, ni dans un ingrédient.
        val sober = AiDiets.instructions(setOf("no_alcohol"))
        assertTrue(sober, sober.contains("- No alcohol:") && sober.contains("not even for cooking") && sober.contains("alcohol-free alternatives"))
        assertEquals(23, AiDiets.all.size)
        assertEquals(AiDiets.all.size, AiDiets.all.map { it.id }.toSet().size)
    }

    /** Une demande dictée arrive sans le point final que le modèle de transcription ajoute. */
    @Test fun aDictatedRequestHasNoFinalFullStop() {
        assertEquals("Kürbissuppe ohne Sahne", AiProtocol.transcript("""{"text":"Kürbissuppe ohne Sahne."}"""))
        assertEquals("Mach das für sechs Personen", AiProtocol.transcript("""{"text":" Mach das für sechs Personen. "}"""))
        assertEquals("Etwas mit Nudeln", AiProtocol.transcript("""{"text":"Etwas mit Nudeln…"}"""))
        assertEquals("Etwas mit Nudeln", AiProtocol.spoken("Etwas mit Nudeln..."))
        // Ce qui porte du sens reste : question, exclamation, points à l'intérieur.
        assertEquals("Was kann ich mit 1.5 kg Kürbis kochen?", AiProtocol.transcript("""{"text":"Was kann ich mit 1.5 kg Kürbis kochen?"}"""))
        assertEquals("Schnell, bitte!", AiProtocol.spoken("Schnell, bitte!"))
        assertTrue(runCatching { AiProtocol.transcript("""{"text":"..."}""") }.isFailure)
    }

    /** Les consignes d'une recette : le robot fait le travail, les étapes sont courtes, les limites sont celles de la sécurité. */
    @Test fun theRecipeInstructionsLetTheRobotChopAndKeepTheStepsShort() {
        val temps = listOf(37, 45, 100, 120, 130)
        val text = AiProtocol.recipeInstructions("Monsieur Cuisine Connect", "de", temps).replace(Regex("\\s+"), " ")
        assertTrue(text.startsWith("Create or revise one practical recipe for Monsieur Cuisine Connect,"))
        assertTrue(text.contains("Write the recipe in language de."))
        // Le robot hache : plus de découpe à la main de ce que la lame sait faire.
        assertTrue(text.contains("never ask to dice, mince, chop or grate that by hand"))
        // Les rappels de routine sont nommés pour être laissés de côté, plus demandés.
        assertTrue(text.contains("Leave out what the robot enforces by itself or every cook knows"))
        assertTrue(text.contains("stopping the motor or waiting for the blade"))
        assertFalse(text.contains("food hygiene, safe fill levels"))
        // Les réglages s'affichent : le texte d'une étape ne les redit pas.
        assertTrue(text.contains("never repeat its seconds, speed, temperature or direction"))
        // Une pesée se fait dans le bol, sur la balance du robot.
        assertTrue(text.contains("straight into the bowl on the built-in scale"))
        // Les limites dites au modèle sont celles de la sécurité.
        assertTrue(text.contains("seconds 1–${Limits.MAX_MS_DEFAULT / 1000}, speed 0–10, tempC 0 or one of 37/45/100/120/130, reverse true/false"))
        assertTrue(text.contains("Heated or reverse speed <=${Limits.MAX_SPEED_HEATED}; whisk speed <=4; no-stir heating <=120C; " +
            "speed above 6 <=${Limits.MAX_MS_HIGH_SPEED / 1000} seconds."))
        assertTrue(text.contains("Speed 0 with tempC 0 is invalid. No Turbo, automatic commands, or invented device operations."))
        assertTrue(text.contains("Never combine weigh and machine."))
        assertTrue(text.endsWith("The recipe is a proposal for human review, never a command."))
    }

    /** Une proposition ne remplace qu'une recette perso, dont elle garde l'identifiant, la photo et le favori. */
    @Test fun aProposalOnlyReplacesAnOwnRecipe() {
        val draft = AiProtocol.parseRecipe(good)
        val own = draft.copy(id = "perso-soupe-abc123", title = "Soupe d'avant", aiGenerated = false, image = "photo.jpg", favorite = true)
        assertTrue(AiRecipes.replaceable(own))
        val r = AiRecipes.replacing(own, draft)
        assertEquals(own.id, r.id)
        assertEquals("photo.jpg", r.image)
        assertTrue(r.favorite)
        assertTrue(r.aiAssisted)
        assertEquals(draft.title, r.title)
        assertEquals(draft.steps, r.steps)
        assertNull(AiRecipes.problem(r))
        // Une recette Lidl est réécrite à chaque synchronisation : jamais remplacée.
        val lidl = draft.copy(id = "web-12345", aiGenerated = false)
        assertFalse(AiRecipes.replaceable(lidl))
        assertTrue(runCatching { AiRecipes.replacing(lidl, draft) }.isFailure)
    }
}
