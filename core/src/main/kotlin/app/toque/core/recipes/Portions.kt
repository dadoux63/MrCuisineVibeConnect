package app.toque.core.recipes

import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * Recette pour un autre nombre de personnes. Pour qu'elle reste bonne :
 *
 * - tout ce qui se pèse ou se mesure suit la même proportion (liste d'ingrédients, pesées des
 *   étapes, « 500 g d'eau » dans le texte), arrondi comme on l'écrirait à la main (2,5 g ; 65 g ;
 *   340 g ; 1 250 g), avec le même arrondi partout pour que la liste et les étapes concordent ;
 * - ce qui se compte (œufs, gousses, cuillères) s'arrondit au ½, ou au ¼ pour les petites
 *   cuillerées ; jamais moins d'un demi ;
 * - temps, vitesses et températures ne changent pas : la machine reste réglée comme la recette
 *   testée, et l'écran rappelle de surveiller la cuisson ;
 * - de moitié au double de la recette seulement : au-delà, la cuisson n'a plus grand-chose à voir.
 */
object Portions {
    /**
     * Liquide au maximum dans le bol à la vitesse 10 et en Turbo (notices SKMC 1200 B2 p. 12 et
     * SKMC 1100 A1 p. 15 : « il ne peut y avoir plus de 2,5 litres de liquide au maximum »).
     */
    const val BOWL_MAX_G = 2500

    /** Contenance maximale du bol, repère III (SKMC 1100 A1 p. 15 et 44 ; SKMC 1200 B2 p. 12) : 3 litres. */
    const val BOWL_CAPACITY_G = 3000

    /** Pétrissage : 500 g de farine au plus pour une pâte lourde, 600 g pour une pâte légère (mêmes notices). */
    const val KNEAD_MAX_FLOUR_G = 500

    /**
     * Nombre de personnes à appliquer à une recette importée pour [base] personnes quand on en veut
     * [wanted] : [wanted] ramené dans [range]. 0 : rien à changer.
     */
    fun importServings(base: Int, wanted: Int): Int {
        if (base <= 0 || wanted <= 0) return 0
        val r = range(base)
        val n = wanted.coerceIn(r.first, r.last)
        return if (n == base) 0 else n
    }

    /** Ce que la notice du robot interdit de mettre dans le bol, pour la recette telle qu'affichée. */
    class BowlLoad(val grams: Int, val flourKneaded: Int) {
        /** Plus que la contenance du bol (3 l) : à faire en deux fois. */
        val overCapacity: Boolean get() = grams > BOWL_CAPACITY_G
        /** Plus de 2,5 l : pas de vitesse 10 ni de Turbo. */
        val overFastLimit: Boolean get() = grams > BOWL_MAX_G
        /** Plus de 500 g de farine à pétrir. */
        val overKnead: Boolean get() = flourKneaded > KNEAD_MAX_FLOUR_G
    }

    /**
     * Estimation (ml comptés comme g, ce qui sous-estime le volume des farines et légumes en morceaux) :
     * le total pesé ou mesuré, et la farine quand une étape pétrit.
     */
    fun bowlLoad(r: Recipe): BowlLoad {
        val kneads = r.steps.any { it.machine?.program == StepProgram.KNEAD }
        val flour = if (!kneads) 0.0 else r.allIngredients.sumOf { i ->
            if (!QuantityLinks.norm(i.name).startsWith("farine")) return@sumOf 0.0
            val q = QuantityLinks.parse(i.qty) ?: return@sumOf 0.0
            METRIC[i.unit.trim().lowercase()]?.let { q * it } ?: 0.0
        }
        return BowlLoad(totalGrams(r), flour.roundToLong().toInt())
    }

    /** « 4 pers. », ou « 6 pots » quand la recette ne compte pas des personnes ([unit]). */
    fun label(n: Int, unit: String): String = if (unit.isBlank()) tr("%d pers.", n) else "$n $unit"

    /**
     * Bol peut-être trop rempli : la recette (pour [people] personnes, prévue pour [base]) est agrandie
     * et ses ingrédients pèsent plus que [BOWL_MAX_G]. [totalGrams] : voir [totalGrams].
     */
    fun bowlTooFull(people: Int, base: Int, totalGrams: Int): Boolean = people > base && totalGrams > BOWL_MAX_G

    /**
     * Nombres de personnes proposés pour une recette prévue pour [base] personnes :
     * de la moitié au double, et jusqu'au quart (au moins 3) pour les grandes fournées (> 6 :
     * crêpes, muffins, biscuits…) où la moitié reste souvent trop grande.
     */
    fun range(base: Int): IntRange {
        if (base <= 0) return IntRange.EMPTY
        val min = minOf(maxOf(1, ceil(base / 2.0).toInt()), maxOf(3, ceil(base / 4.0).toInt()))
        return min..base * 2
    }

    internal val METRIC = mapOf("g" to 1.0, "mg" to 0.001, "kg" to 1000.0, "ml" to 1.0, "cl" to 10.0, "dl" to 100.0, "l" to 1000.0)
    private val GLYPHS = listOf(0.25 to "¼", 0.5 to "½", 0.75 to "¾")

    /** Poids ou volume (g ou ml) arrondi comme dans une recette écrite à la main. */
    fun roundMass(v: Double): Double {
        val step = when {
            v < 5 -> 0.5
            v < 20 -> 1.0
            v < 250 -> 5.0
            v < 1000 -> 10.0
            else -> 25.0
        }
        return maxOf(step, Math.round(v / step) * step)
    }

    /** Pesée de la balance (grammes entiers). */
    fun roundGrams(g: Double): Int = roundMass(g).roundToLong().toInt().coerceIn(1, RecipeAdjustments.MAX_GRAMS)

    /** Œufs, gousses, cuillerées… : au ½ (au ¼ pour moins d'une cuillerée), au moins ½. */
    fun roundCount(v: Double, pieces: Boolean): Double {
        val step = when {
            v >= 3 -> if (pieces) 1.0 else 0.5
            v < 1 && !pieces -> 0.25
            else -> 0.5
        }
        val min = if (pieces) 0.5 else 0.25
        return maxOf(min, Math.round(v / step) * step)
    }

    /** « (60 g) » dans le nom d'un ingrédient ; un poids « de chacun » (« (de 100 g) ») ne change pas. */
    fun scaleName(name: String, f: Double): String =
        PAREN.replace(name) { m ->
            if (m.groupValues[1].isNotEmpty()) m.value
            else m.value.replace(m.groupValues[2], roundGrams(m.groupValues[2].filter(Char::isDigit).toInt() * f).toString())
        }

    private val PAREN = Regex("\\(\\s*(de\\s+)?(\\d{1,3}(?:[ \\u00A0\\u202F]\\d{3})+|\\d+)\\s*g\\s*\\)", RegexOption.IGNORE_CASE)

    /** La quantité [qty] de [unit] multipliée par [f], écrite comme la recette l'écrivait. Null : pas un nombre. */
    fun scaleQty(qty: String, unit: String, f: Double, language: String = ""): String? {
        RANGE.matchEntire(qty.trim())?.let { m ->
            val (low, dash, high) = m.destructured
            if (!ascending(low, high)) return null
            val from = if (QuantityLinks.parse(low) == 0.0) low else scaleQty(low, unit, f, language)
            return from + dash + scaleQty(high, unit, f, language)
        }
        val q = QuantityLinks.parse(qty) ?: return null
        val comma = separator(qty, language)
        val u = METRIC[unit.trim().lowercase()]
        if (u != null) {
            val scaled = roundMass(q * u * f) / u
            return decimal(scaled, comma)
        }
        return glyphs(roundCount(q * f, pieces = unit.isBlank()), comma)
    }

    /**
     * Toutes les quantités d'un texte d'étape, multipliées par [f], les deux bornes d'une fourchette comprises :
     * - poids et volumes métriques (« 500 g », « 1,5 l », « ½ l », « 150–200 g ») ;
     * - mesures culinaires sans ambiguïté (« 2 tbsp », « ½ tsp », « 2 c. à s. », « 1 cup », « 2 EL ») ;
     * - ingrédients comptés reconnus dans [ingredients] (« 4 eggs », « 2 large eggs », « 2 gousses d'ail »),
     *   avec le même arrondi que la liste d'ingrédients.
     */
    fun scaleText(text: String, f: Double, language: String = "", ingredients: List<Ingredient> = emptyList()): String {
        val afterMetric = AMOUNT.replace(text) { m ->
            val (low, dash, high, unit) = m.destructured
            val u = METRIC[unit.lowercase()] ?: return@replace m.value
            // « 150–200 g » : les deux bornes ; un nombre qui n'est pas plus petit (« n° 900-200 g ») n'en est pas une.
            val from = if (low.isEmpty()) "" else if (isRange(text, m, low, high)) scaleMass(low, u, f, language) + dash else low + dash
            from + scaleMass(high, u, f, language) + m.value.substring(low.length + dash.length + high.length)
        }
        val afterCulinary = scaleCulinaryText(afterMetric, f, language)
        return if (ingredients.isEmpty()) afterCulinary else scaleCountedText(afterCulinary, f, language, ingredients)
    }

    /** Le nombre écrit [written] d'une mesure comptée, multiplié par [f] avec le même arrondi que [scaleQty]. */
    private fun scaleCountNum(written: String, pieces: Boolean, f: Double, language: String): String {
        val n = QuantityLinks.parse(written)?.takeIf { it > 0 } ?: return written
        return glyphs(roundCount(n * f, pieces = pieces), separator(written, language))
    }

    /** [low] ouvre une fourchette : plus petit que [high], et pas un réglage ou un rang (« Stufe 4 bis 200 g »). */
    private fun isRange(text: String, m: MatchResult, low: String, high: String): Boolean =
        ascending(low, high) && !precededByNonIngredient(text, m.range.first)

    /** La borne basse d'une fourchette et ce qui la suit (« 2-3 œufs ») ; un nombre qui n'en ouvre pas une reste. */
    private fun scaleLow(text: String, m: MatchResult, low: String, dash: String, high: String, pieces: Boolean, f: Double, language: String): String =
        (if (low.isNotEmpty() && isRange(text, m, low, high)) scaleCountNum(low, pieces, f, language) else low) + dash

    /** « 1 y ½ cucharadas » : un nombre écrit en deux morceaux ; en changer un seul le fausserait, il reste tel quel. */
    private fun splitNumber(text: String, start: Int, qty: String): Boolean =
        qty.any { it == '/' || it in "½¼¾⅓⅔" } && SPLIT_NUMBER.containsMatchIn(text.substring(maxOf(0, start - 12), start))

    private fun scaleCulinaryText(source: String, f: Double, language: String): String {
        fun replaceMatch(text: String, m: MatchResult): String {
            val (low, dash, qtyStr, gap, unit) = m.destructured
            val fromVal = QuantityLinks.parse(qtyStr) ?: return m.value
            if (low.isEmpty() && splitNumber(text, m.range.first, qtyStr)) return m.value
            val scaled = scaleCountNum(qtyStr, false, f, language)
            val toVal = QuantityLinks.parse(scaled) ?: fromVal
            val agreedUnit = agreePhrase(unit, fromVal, toVal, language)
            return scaleLow(text, m, low, dash, qtyStr, false, f, language) + scaled + gap + agreedUnit
        }
        val step1 = CULINARY_CI.replace(source) { replaceMatch(source, it) }
        return CULINARY_CS.replace(step1) { replaceMatch(step1, it) }
    }

    /**
     * Met à l'échelle les ingrédients comptés écrits dans une étape (« Add 4 eggs », « 2 large eggs »,
     * « 2 cloves of garlic », « 2 gousses d'ail ») lorsqu'ils correspondent à un ingrédient compté
     * de la liste, sans toucher aux durées, températures, dimensions ni réglages machine.
     */
    private fun scaleCountedText(text: String, f: Double, language: String, ingredients: List<Ingredient>): String {
        val pl = text.any { it in POLISH_CHARS } || ingredients.any { it.name.any { c -> c in POLISH_CHARS } }
        data class CountedIng(val nouns: Set<String>, val unitForms: Set<String>, val maxQty: Double, val pieces: Boolean)
        val raw = ArrayList<CountedIng>()
        for (item in ingredients) {
            val i = QuantityLinks.split(item)
            if (i.qty.isBlank() || !isCount(i.unit)) continue
            val uNorm = i.unit.trim()
            if (uNorm.isNotEmpty() && isCulinaryUnit(uNorm)) continue
            // « 2-3 œufs » : la borne haute.
            val q = QuantityLinks.parse(i.qty) ?: RANGE.matchEntire(i.qty.trim())?.let { QuantityLinks.parse(it.groupValues[3]) } ?: continue
            if (q <= 0.0) continue
            val kw = StepIngredients.keywords(i.name)
            val nouns = HashSet<String>()
            StepIngredients.head(i.name, pl)?.let { addWordForms(it, nouns, pl) }
            // En anglais/allemand le nom principal est souvent le dernier mot (« large free-range eggs », « red onions »).
            kw.lastOrNull { it.length >= 3 && !isContainerWord(it) }?.let { addWordForms(it, nouns, pl) }
            if (nouns.isEmpty()) continue
            val unitForms = HashSet<String>()
            if (uNorm.isNotEmpty()) {
                for (w in QuantityLinks.norm(uNorm).split(' ')) if (w.length >= 2) addWordForms(w, unitForms, pl)
            }
            for (w in kw) if (isContainerWord(w)) addWordForms(w, unitForms, pl)
            raw += CountedIng(nouns, unitForms, q, pieces = uNorm.isEmpty())
        }
        if (raw.isEmpty()) return text

        // Regroupe les quantités d'un même ingrédient réparti dans plusieurs groupes (ex. 2 œufs + 2 œufs = 4).
        val merged = raw.map { entry ->
            val total = raw.filter { other -> other.nouns.any { it in entry.nouns } }.sumOf { it.maxQty }
            entry.copy(maxQty = total)
        }

        val out = StringBuilder(text.length + 16)
        var cursor = 0
        for (m in COUNT_CANDIDATE.findAll(text)) {
            if (m.range.first < cursor) continue
            val (low, dash, qtyStr) = m.destructured
            val qtyVal = QuantityLinks.parse(qtyStr) ?: continue
            if (qtyVal <= 0.0 || splitNumber(text, m.range.first, qtyStr)) continue

            // Ignore un nombre précédé de « step », « speed », « vitesse », « n° », etc.
            if (precededByNonIngredient(text, m.range.first)) continue

            // Scanne jusqu'à 4 mots après le nombre (en s'arrêtant à la ponctuation ou à une conjonction).
            val tailStart = m.range.last + 1
            if (tailStart >= text.length || !text[tailStart].isWhitespace()) continue
            val tokens = scanFollowingTokens(text, tailStart, maxWords = 4)
            if (tokens.isEmpty()) continue
            val firstNorm = QuantityLinks.norm(tokens[0].raw)
            if (firstNorm.isEmpty() || firstNorm in NON_INGREDIENT_UNITS || isCulinaryUnit(tokens[0].raw) ||
                METRIC.containsKey(firstNorm) || tokens[0].raw.startsWith("°")) continue

            // Cherche un ingrédient compté correspondant dans les 4 mots suivants.
            var matched: CountedIng? = null
            var nounTokenIdx = -1
            var unitTokenIdx = -1
            var prepBeforeNoun = false
            for (ing in merged) {
                if (qtyVal > ing.maxQty * 1.02) continue
                // Cas 1 : mot d'unité/contenant en position 0 (« 2 cloves of garlic », « 2 gousses d'ail »).
                val firstForms = wordForms(firstNorm, pl)
                if (ing.unitForms.isNotEmpty() && firstForms.any { it in ing.unitForms }) {
                    val hasNoun = tokens.drop(1).any { t -> wordForms(QuantityLinks.norm(t.raw), pl).any { it in ing.nouns } }
                    if (hasNoun || tokens.size == 1) {
                        matched = ing
                        unitTokenIdx = 0
                        break
                    }
                }
                // Cas 2 : nom principal dans les mots suivants (« 4 eggs », « 2 large free-range eggs », « 2 of the eggs »).
                var sawPrep = false
                for (ti in tokens.indices) {
                    val norm = QuantityLinks.norm(tokens[ti].raw)
                    if (norm in PREP_STOP) {
                        if (ti == 0 && norm in PARTITIVE_PREP) sawPrep = true
                        continue
                    }
                    if (wordForms(norm, pl).any { it in ing.nouns }) {
                        matched = ing
                        nounTokenIdx = ti
                        prepBeforeNoun = sawPrep
                        break
                    }
                }
                if (matched != null) break
            }
            if (matched == null) continue
            // « 2/3 de la pâte » : une part de ce qu'il y a, quelle que soit la quantité.
            if (qtyVal < 1 && firstNorm in PARTITIVE_PREP) continue
            if (AT_A_TIME.containsMatchIn(text.substring(tailStart))) continue

            val number = scaleCountNum(qtyStr, matched.pieces, f, language)
            val toVal = QuantityLinks.parse(number) ?: qtyVal
            val scaled = scaleLow(text, m, low, dash, qtyStr, matched.pieces, f, language) + number

            // Accorde le mot d'unité (ex. « cloves » → « clove ») ou le nom principal (ex. « eggs » → « egg »).
            val targetIdx = if (unitTokenIdx >= 0) unitTokenIdx else if (!prepBeforeNoun) nounTokenIdx else -1
            if (targetIdx >= 0) {
                val tok = tokens[targetIdx]
                val agreed = agreeWord(tok.raw, qtyVal, toVal, language)
                out.append(text, cursor, m.range.first)
                out.append(scaled)
                out.append(text, m.range.last + 1, tok.start)
                out.append(agreed)
                cursor = tok.end
            } else {
                out.append(text, cursor, m.range.first)
                out.append(scaled)
                cursor = m.range.last + 1
            }
        }
        if (cursor == 0) return text
        out.append(text, cursor, text.length)
        return out.toString()
    }

    private data class WordToken(val raw: String, val start: Int, val end: Int)

    private fun scanFollowingTokens(text: String, from: Int, maxWords: Int): List<WordToken> {
        val out = ArrayList<WordToken>(maxWords)
        var i = from
        val n = text.length
        while (i < n && out.size < maxWords) {
            while (i < n && text[i].isWhitespace()) i++
            if (i >= n) break
            val ch = text[i]
            if (ch in ",.;:!?()[]{}/") break
            val start = i
            while (i < n && !text[i].isWhitespace() && text[i] !in ",.;:!?()[]{}/") i++
            val raw = text.substring(start, i)
            val norm = QuantityLinks.norm(raw)
            if (out.isNotEmpty() && norm in CLAUSE_BREAK) break
            // Gère les élisions françaises après un contenant (« 2 gousses d'ail » → « ail »).
            val apos = raw.indexOfFirst { it == '\'' || it == '’' }
            if (out.isNotEmpty() && apos in 1 until raw.length - 1 && raw.substring(0, apos).lowercase() == "d") {
                out += WordToken(raw.substring(apos + 1), start + apos + 1, i)
            } else {
                out += WordToken(raw, start, i)
            }
        }
        return out
    }

    private fun precededByNonIngredient(text: String, start: Int): Boolean {
        var i = start - 1
        while (i >= 0 && (text[i].isWhitespace() || text[i] == ':' || text[i] == '=')) i--
        if (i < 0) return false
        if (text[i] == '#' || text[i] == '°') return true
        val end = i + 1
        while (i >= 0 && (text[i].isLetter() || text[i] == '.' || text[i] == '°')) i--
        val prev = QuantityLinks.norm(text.substring(i + 1, end))
        return prev in NON_INGREDIENT_PREFIX
    }

    private fun wordForms(w: String, pl: Boolean): Set<String> = HashSet<String>(6).also { addWordForms(w, it, pl) }

    private fun addWordForms(w: String, out: MutableSet<String>, pl: Boolean) {
        if (w.isEmpty()) return
        out += w
        if (w.length > 3) {
            if (w.endsWith("ies")) out += w.dropLast(3) + "y"
            if (w.endsWith("ves")) { out += w.dropLast(3) + "f"; out += w.dropLast(3) + "fe" }
            if (w.endsWith("es")) out += w.dropLast(2)
            if (w.endsWith("s") || w.endsWith("x") || w.endsWith("n")) out += w.dropLast(1)
            if (w.endsWith("en")) out += w.dropLast(2)
        }
        if (pl && w.length >= 5 && w.last() in "aeiyuo") out += w.dropLast(1)
    }

    private fun isContainerWord(w: String): Boolean {
        if (w in COUNT_CONTAINERS) return true
        if (w.length > 3 && (w.endsWith("s") || w.endsWith("x")) && w.dropLast(1) in COUNT_CONTAINERS) return true
        if (w.length > 4 && w.endsWith("es") && w.dropLast(2) in COUNT_CONTAINERS) return true
        return false
    }

    private fun isCulinaryUnit(u: String): Boolean {
        val t = u.trim()
        return CULINARY_UNIT_CI.matches(t) || t == "EL" || t == "TL"
    }

    private fun agreePhrase(phrase: String, from: Double, to: Double, language: String): String {
        val lang = (language.ifBlank { I18n.code }).lowercase()
        if (lang.startsWith("fr")) return agree(phrase, from, to, language)
        if (lang.startsWith("en")) {
            val sp = phrase.indexOf(' ')
            return if (sp < 0) agreeWordEn(phrase, from, to) else agreeWordEn(phrase.substring(0, sp), from, to) + phrase.substring(sp)
        }
        // Ailleurs, seulement les cuillerées et les pincées : « 1 cucharada » → « 2 cucharadas ».
        val word = phrase.substringBefore(' ')
        val (one, many) = SPOONS.firstOrNull { word.equals(it.first, true) || word.equals(it.second, true) } ?: return phrase
        val right = if (to > 1.0) many else one
        return if (right.equals(word, true)) phrase else (if (word[0].isUpperCase()) right.replaceFirstChar { it.uppercaseChar() } else right) + phrase.substring(word.length)
    }

    private fun agreeWord(word: String, from: Double, to: Double, language: String): String {
        val lang = (language.ifBlank { I18n.code }).lowercase()
        if (lang.startsWith("fr")) return agree(word, from, to, language)
        if (lang.startsWith("en")) return agreeWordEn(word, from, to)
        return word
    }

    private fun agreeWordEn(word: String, from: Double, to: Double): String {
        if (word.isEmpty() || !word.all { it.isLetter() }) return word
        val l = word.lowercase()
        if (l in EN_INVARIABLE) return word
        val plural = when {
            from <= 1.0 && to > 1.0 -> true
            from > 1.0 && to <= 1.0 -> false
            else -> return word
        }
        return if (plural) {
            when {
                l.endsWith("s") || l.endsWith("x") || l.endsWith("z") || l.endsWith("ch") || l.endsWith("sh") ->
                    if (l.endsWith("s")) word else word + "es"
                l in EN_OES -> word + "es"
                l.endsWith("y") && l.length > 2 && l[l.length - 2] !in "aeiou" -> word.dropLast(1) + "ies"
                l == "leaf" -> word.dropLast(1) + "ves"
                l == "loaf" -> word.dropLast(1) + "ves"
                l == "half" -> word.dropLast(1) + "ves"
                else -> word + "s"
            }
        } else {
            when {
                l == "leaves" -> word.dropLast(3) + "f"
                l == "loaves" -> word.dropLast(3) + "f"
                l == "halves" -> word.dropLast(3) + "f"
                l.endsWith("ies") && l.length > 4 -> word.dropLast(3) + "y"
                l.endsWith("oes") && l.dropLast(2) in EN_OES -> word.dropLast(2)
                l.endsWith("ches") || l.endsWith("shes") || l.endsWith("xes") || l.endsWith("zes") -> word.dropLast(2)
                l.endsWith("s") && !l.endsWith("ss") && l.length > 2 -> word.dropLast(1)
                else -> word
            }
        }
    }

    /** Le nombre écrit [written], en [u] g ou ml, multiplié par [f] et écrit de la même façon. */
    private fun scaleMass(written: String, u: Double, f: Double, language: String): String {
        val n = QuantityLinks.parse(written)?.takeIf { it > 0 } ?: return written
        val scaled = roundMass(n * u * f) / u
        val s = decimal(scaled, separator(written, language))
        return if (u == 1.0 && scaled >= 1000 && THOUSANDS.containsMatchIn(written))
            s.reversed().chunked(3).joinToString(written.first { !it.isDigit() }.toString()).reversed()
        else s
    }

    /** [low] et [high] sont les bornes d'une fourchette, dans l'ordre (« 0-100 g » : 0 reste 0). */
    private fun ascending(low: String, high: String): Boolean {
        val a = QuantityLinks.parse(low) ?: return false
        val b = QuantityLinks.parse(high) ?: return false
        return a < b
    }

    private val SPLIT_NUMBER = Regex("\\d\\s+(?:et|and|und|y|e|i|і|z)\\s+$", RegexOption.IGNORE_CASE)
    private val THOUSANDS = Regex("\\d[ \\u00A0\\u202F]\\d{3}")
    private const val NUMBER = "\\d{1,3}(?:[ \\u00A0\\u202F]\\d{3})+|\\d+(?:[.,]\\d+)?"
    private const val FRAC = "\\d+\\s*[½¼¾⅓⅔]|\\d+\\s*/\\s*\\d+|[½¼¾⅓⅔]"
    private const val QTY_PAT = "$FRAC|$NUMBER"
    /** Ce qui relie deux bornes : un tiret, ou un mot (« 80 à 100 g », « 2 bis 3 Eier », « 2 o 3 dientes »). */
    private const val DASH = "\\s?[-–]\\s?|\\s+(?:à|ou|bis|oder|to|or|a|o|u|do|lub|до|або|чи)\\s+"
    /** « 2–3 », « 150 - 200 ». */
    private val RANGE = Regex("([^-–]+?)($DASH)([^-–]+)")
    /** Une quantité, ou les deux bornes d'une fourchette (groupes : borne basse, tiret, quantité). */
    private const val AMOUNTS_PAT = "(?:(?<![\\p{L}\\d.,/½¼¾⅓⅔–-])($QTY_PAT)($DASH))?($QTY_PAT)"
    /** « 500 g », « 1,5 l », « 1 000 g », « ½ l », « 150–200 g » ; pas « 24 cm », « 2 gousses » ni « 3 l'oignon ». */
    private val AMOUNT = Regex("$AMOUNTS_PAT\\s?(kg|mg|ml|cl|dl|g|l)(?![\\p{L}'’])", RegexOption.IGNORE_CASE)
    private const val CULINARY_MOD = "(?:de\\s+)?(?:(?:big|small|large|heaped|heaping|level|generous|rounded|scant|flat|grosse?s?|petite?s?|große?n?|kleine?n?|gehäufte?n?|gestrichene?n?)\\s+)?"
    private const val CULINARY_UNITS_PAT =
        "tablespoons?|teaspoons?|tbsps?|tsps?|fl\\.?\\s*oz\\.?|ounces?|oz\\.?|pounds?|lbs?\\.?|cups?|pinches?|dashes?|" +
            "cuillères?\\s+à\\s+(?:soupe|café)|c\\.\\s?à\\s?(?:soupe|café|[sc]\\.)|c\\.\\s?[sc]\\.|pincées?|" +
            "esslöffel|teelöffel|prisen?|" +
            "cucharaditas?|cucharadas?|cdtas?\\.?|cdas?\\.?|pizcas?|culleradet(?:a|es)|cullerad(?:a|es)|pessics?|" +
            "colher(?:es)?\\s+de\\s+(?:sopa|chá|café)|pitadas?|" +
            "cucchiain[oi]|cucchiaio|cucchiai|pizzichi?|pizzico|" +
            "łyżeczk[ai]|łyżeczek|łyżk[ai]|łyżek|szczypt[ay]?|" +
            "ст\\.\\s?л\\.|ч\\.\\s?л\\.|столов(?:а|і|их)\\s+лож(?:ка|ки|ок)|чайн(?:а|і|их)\\s+лож(?:ка|ки|ок)|щіпк[аи]|щіпок"
    private val CULINARY_UNIT_CI = Regex("^(?:$CULINARY_UNITS_PAT)$", RegexOption.IGNORE_CASE)
    private val CULINARY_CI = Regex(
        "(?<![\\p{L}\\d.,/½¼¾⅓⅔])(?:($QTY_PAT)($DASH))?($QTY_PAT)(\\s*$CULINARY_MOD)($CULINARY_UNITS_PAT)(?![\\p{L}'’])",
        RegexOption.IGNORE_CASE,
    )
    /** Abréviations allemandes sensibles à la casse (« EL », « TL ») pour ne jamais toucher à l'article espagnol « el ». */
    private val CULINARY_CS = Regex(
        "(?<![\\p{L}\\d.,/½¼¾⅓⅔])(?:($QTY_PAT)($DASH))?($QTY_PAT)(\\s+$CULINARY_MOD)(EL|TL)(?![\\p{L}'’])",
    )
    private val COUNT_CANDIDATE = Regex(
        "(?<![\\p{L}\\d.,/½¼¾⅓⅔–-])(?:($QTY_PAT)($DASH))?($QTY_PAT)(?![\\p{L}\\d.,/½¼¾⅓⅔])",
    )
    private val SPOONS = listOf(
        "cucharada" to "cucharadas", "cucharadita" to "cucharaditas", "pizca" to "pizcas", "cullerada" to "cullerades",
        "culleradeta" to "culleradetes", "pessic" to "pessics", "colher" to "colheres", "pitada" to "pitadas",
        "cucchiaio" to "cucchiai", "cucchiaino" to "cucchiaini", "pizzico" to "pizzichi", "Prise" to "Prisen",
    )
    private const val POLISH_CHARS = "ąćęłńśźżĄĆĘŁŃŚŹŻ"
    private fun words(vararg lists: String): Set<String> =
        lists.flatMapTo(HashSet()) { l -> l.split(' ').map(QuantityLinks::norm) }.apply { remove("") }

    /**
     * Après un nombre, ce qui dit que ce n'est pas une quantité à changer : durée, température, taille, nombre de
     * fois, de parts ou de personnes, dans chaque langue de Toque écrite en lettres latines ([QuantityLinks.norm] ; ailleurs, seuls les poids et les
     * cuillerées suivent). Un temps ne doit jamais suivre les portions.
     */
    private val NON_INGREDIENT_UNITS = words(
        "min mins minute minutes sec secs second seconds seconde secondes s h hr hrs hour hours heure heures jour jours day days",
        "std stunde stunden minuten sek sekunde sekunden tag tage tagen uhr",
        "minuto minutos segundo segundos seg hora horas dia dias minut minuts segon segons hores minuti secondo secondi ora ore giorno giorni",
        "minuta minuty sekund sekunda sekundy godz godzin godzina godziny dni dzien",
        "cm mm m in inch inches centimetres centimètres centimetros centímetros centimetri zentimeter",
        "deg degree degrees degré degrés grad grado grados grau graus gradi stopni stopnie c f fl",
        "cuillère cuillères cuillerée cuillerées percent pourcent prozent",
        "time times fois mal x vez veces vegada vegades volta volte vezes raz razy tour tours vuelta vueltas",
        "speed vitesse stufe geschwindigkeit velocidad velocitat velocità velocidade prędkość step étape schritt paso pas passo krok",
        "portion portions portionen ración raciones porción porciones ració racions porció porcions porzione porzioni porção porções dose porcja porcje porcji",
        "serving servings person persons people personen pers personne personnes persona personas persones persone pessoa pessoas osób osoby osoba",
        "piece pieces morceau morceaux stück stücke trozo trozos tros trossos pezzo pezzi pedaço pedaços kawałek kawałki kawałków",
        "half halves quarter quarters part parts partie parties teil teile teilen parte partes parti część części mitades mitad batch batches",
    )
    /** Juste avant un nombre, ce qui dit que c'est un réglage ou un rang. */
    private val NON_INGREDIENT_PREFIX = words(
        "step étape schritt paso pas passo krok stage",
        "speed vitesse stufe geschwindigkeit velocidad velocitat velocità velocidade vel prędkość prędkości obroty turbo",
        "level niveau nivel nivell livello nível poziom no n nr number numero número número setting mode program programme programm programa programma",
        "temperature température temperatur temperatura",
    )
    /** « 1 œuf à la fois » : un geste, pas une quantité. */
    private val AT_A_TIME = Regex("^[^.;:!?\\n]{0,30}?(?:à la fois|at a time|auf einmal|a la vez|alla volta|de cada vez|cada vegada|na raz|за раз)", RegexOption.IGNORE_CASE)
    private val CLAUSE_BREAK = setOf(
        "and", "or", "then", "into", "onto", "with", "without", "for", "from", "until", "in", "on", "at", "to",
        "et", "ou", "puis", "dans", "sur", "avec", "sans", "pour", "jusqu", "und", "oder", "mit", "ohne", "bis", "y", "o", "con", "sin", "en", "a", "hasta", "e", "i", "senza", "amb", "sense", "com", "sem", "ou",
        "z", "bez", "oraz", "і", "та", "або", "без", "з",
    )
    private val PREP_STOP = setOf("of", "the", "a", "an", "more", "extra", "remaining", "other", "de", "du", "des", "la", "le", "les")
    private val PARTITIVE_PREP = setOf("of", "de", "des", "du", "d", "der", "vom", "von", "della", "del", "dell", "di", "da", "do")
    private val COUNT_CONTAINERS = setOf(
        "clove", "can", "tin", "stalk", "stick", "slice", "sprig", "leaf", "sheet", "bunch", "pack", "packet", "sachet",
        "jar", "bottle", "head", "bulb", "strip", "fillet", "rasher", "pod", "knob", "handful", "scoop",
        "gousse", "tranche", "brin", "branche", "feuille", "boite", "pot", "paquet", "botte", "cube", "filet",
        "zehe", "scheibe", "zweig", "blatt", "dose", "packung", "bund", "diente", "lata", "rama", "hoja",
    )
    private val EN_INVARIABLE = setOf("tbsp", "tsp", "oz", "lb", "lbs", "fl", "fish", "rice", "garlic", "bread", "butter", "milk", "water", "sugar", "flour", "salt", "oil")
    private val EN_OES = setOf("tomato", "potato", "mango", "jalapeno")

    internal fun separator(written: String, language: String): Boolean = when {
        written.contains(',') -> true
        written.contains('.') -> false
        else -> !(language.ifBlank { I18n.code }).lowercase().startsWith("en")
    }

    internal fun decimal(v: Double, comma: Boolean): String {
        val r = Math.round(v * 100) / 100.0
        val s = if (r == floor(r)) r.toLong().toString() else r.toString()
        return if (comma) s.replace('.', ',') else s
    }

    internal fun glyphs(v: Double, comma: Boolean): String {
        val whole = floor(v).toLong()
        val frac = v - whole
        if (frac < 1e-9) return whole.toString()
        val g = GLYPHS.firstOrNull { abs(it.first - frac) < 1e-6 }?.second ?: return decimal(v, comma)
        return if (whole == 0L) g else "$whole $g"
    }

    /**
     * Accord en nombre quand une quantité comptée passe le cap de 2 (en français, « 1,5 » reste au
     * singulier) : « 1 oignon » → « 2 oignons », « 2 gousses d'ail » → « 1 gousse d'ail ».
     * Seulement les mots du début, jusqu'au premier « de », « à », « en »… ou signe de ponctuation :
     * « 1 petit oignon rouge, émincé » → « 2 petits oignons rouges, émincé ». Français seulement.
     */
    fun agree(phrase: String, from: Double, to: Double, language: String = ""): String {
        if (!(language.ifBlank { I18n.code }).lowercase().startsWith("fr")) return phrase
        if (phrase.contains("(s)") || phrase.contains("(x)")) return phrase // « oignon(s) » : déjà neutre
        val plural = when {
            from < 2 && to >= 2 -> true
            from >= 2 && to < 2 -> false
            else -> return phrase
        }
        val cut = phrase.indexOfFirst { it in ",;:(" }.let { if (it < 0) phrase.length else it }
        var stop = false
        val head = phrase.substring(0, cut).split(' ').joinToString(" ") { w ->
            if (stop || w.isEmpty()) return@joinToString w
            if (w.lowercase() in STOP || w.any { it == '\'' || it == '’' || it == '.' || it.isDigit() }) {
                stop = true
                return@joinToString w
            }
            w.split('-').joinToString("-") { if (plural) pluralFr(it) else singularFr(it) }
        }
        return head + phrase.substring(cut)
    }

    /** Quantité comptée (pas un poids ni un volume) : l'accord s'applique. */
    fun isCount(unit: String): Boolean = METRIC[unit.trim().lowercase()] == null

    private val STOP = setOf("de", "du", "des", "à", "a", "au", "aux", "en", "pour", "ou", "et", "avec", "sans", "sur",
        "dans", "la", "le", "les", "un", "une", "par", "environ", "soit", "bien", "très")
    private val INVARIABLE = setOf("noix", "pois", "radis", "anchois", "ananas", "maïs", "riz", "jus", "os", "cassis",
        "brebis", "panais", "frais", "gros", "gras", "épais", "doux", "faux", "bio", "salsifis", "hachis", "couscous",
        "chinois", "tournedos", "lys")
    private val PLURAL_X = setOf("chou", "genou", "caillou", "bijou", "hibou", "joujou", "pou")

    private fun pluralFr(w: String): String {
        val l = w.lowercase()
        if (l.isEmpty() || !l.all { it.isLetter() } || l in INVARIABLE) return w
        return when {
            l.endsWith("s") || l.endsWith("x") || l.endsWith("z") -> w
            l in PLURAL_X || l.endsWith("au") || (l.endsWith("eu") && l != "bleu" && l != "pneu") -> w + "x"
            l.endsWith("al") -> w.dropLast(2) + "aux"
            else -> w + "s"
        }
    }

    private fun singularFr(w: String): String {
        val l = w.lowercase()
        if (l.isEmpty() || !l.all { it.isLetter() } || l in INVARIABLE) return w
        return when {
            l.endsWith("eux") -> w // crémeux, juteux : même forme au singulier
            l.endsWith("aux") && !l.endsWith("eaux") && !l.endsWith("yaux") -> w.dropLast(3) + "al"
            l.endsWith("aux") || l.endsWith("oux") -> w.dropLast(1)
            l.endsWith("s") && !l.endsWith("ss") && l.length > 2 -> w.dropLast(1)
            else -> w
        }
    }

    /** Poids estimé de tous les ingrédients pesés ou mesurés (ml comptés comme g), pesées hors liste comprises. */
    fun totalGrams(r: Recipe): Int {
        val listed = r.allIngredients.sumOf { i ->
            val q = QuantityLinks.parse(i.qty) ?: return@sumOf 0.0
            METRIC[i.unit.trim().lowercase()]?.let { q * it } ?: 0.0
        }
        // Pesées reliées d'après les quantités affichées, pas celles d'avant correction : une pesée corrigée
        // au-delà de la quantité d'origine compterait deux fois (et la fiche du téléphone, sans elles, différerait).
        val current = if (r.allIngredients.none { it.originalQty.isNotBlank() }) r
        else r.copy(ingredients = r.ingredients.map { g -> g.copy(items = g.items.map { it.copy(originalQty = "") }) })
        val unlisted = current.unlistedWeighings().sumOf { (si, _) -> r.steps.getOrNull(si)?.weigh?.grams ?: 0 }
        return (listed + unlisted).roundToLong().toInt()
    }
}

/**
 * La recette (déjà adaptée par l'utilisateur) pour [people] personnes. Les valeurs « de la recette »
 * (`originalQty`, `originalGrams`) suivent aussi, pour comparer à nombre de personnes égal.
 */
fun Recipe.forServings(people: Int): Recipe {
    if (servings <= 0 || people <= 0 || people == servings) return this
    val f = people.toDouble() / servings
    val groups = ingredients.map { g ->
        g.copy(items = g.items.map { i ->
            val q = Portions.scaleQty(i.qty, i.unit, f, language) ?: return@map i
            // « 1 oignon » → « 2 oignons » : sur l'unité si c'est un mot (« pincée »), sinon sur le nom.
            val from = QuantityLinks.parse(i.qty)
            val to = QuantityLinks.parse(q)
            val count = from != null && to != null && Portions.isCount(i.unit)
            val wordUnit = i.unit.isNotBlank() && i.unit.trim().all { it.isLetter() }
            i.copy(
                qty = q,
                originalQty = if (i.originalQty.isBlank()) "" else Portions.scaleQty(i.originalQty, i.unit, f, language) ?: i.originalQty,
                unit = if (count && wordUnit) Portions.agree(i.unit, from!!, to!!, language) else i.unit,
                name = Portions.scaleName(if (count && i.unit.isBlank()) Portions.agree(i.name, from!!, to!!, language) else i.name, f),
            )
        })
    }
    val origIngredients = allIngredients
    val newSteps = steps.map { s ->
        val w = s.weigh?.let { w ->
            val grams = Portions.roundGrams(w.grams * f)
            w.copy(
                grams = grams,
                label = Portions.scaleText(w.label, f, language, origIngredients),
                originalGrams = if (w.originalGrams > 0) Portions.roundGrams(w.originalGrams * f) else 0,
            )
        }
        s.copy(text = Portions.scaleText(s.text, f, language, origIngredients), weigh = w)
    }
    return copy(servings = people, ingredients = groups, steps = newSteps)
}
