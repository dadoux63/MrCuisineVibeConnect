package app.toque.core.recipes

import app.toque.core.i18n.tr

/**
 * Ordre de la liste de recettes du robot. [TITLE] : l'ordre habituel (favoris puis titre, ou
 * pertinence quand un texte est tapé). Pas d'ordre « les plus récentes » : le catalogue ne donne pas
 * de date de publication fiable (seulement la date de dernière modification de la fiche).
 */
enum class RecipeSort(val key: String) {
    TITLE("title"), AUTHOR("author"), RATING("rating"), DURATION("duration");

    /** Texte du choix ; [searching] : un texte est tapé, l'ordre habituel est alors la pertinence. */
    fun label(searching: Boolean): String = when (this) {
        TITLE -> if (searching) tr("Pertinence") else tr("A à Z")
        AUTHOR -> tr("Par auteur")
        RATING -> tr("Les mieux notées")
        DURATION -> tr("Les plus rapides")
    }

    companion object {
        /** Les mieux notées : note, puis nombre de notes ; sans note à la fin ; à égalité, par titre. */
        val byRating: Comparator<SearchIndex.Hit> = Comparator { x, y ->
            val a = x.entry
            val b = y.entry
            val ra = a.ratingCount > 0
            val rb = b.ratingCount > 0
            when {
                ra != rb -> if (ra) -1 else 1
                ra && a.rating != b.rating -> b.rating.compareTo(a.rating)
                ra && a.ratingCount != b.ratingCount -> b.ratingCount.compareTo(a.ratingCount)
                else -> a.normTitle.compareTo(b.normTitle)
            }
        }

        /** Les plus rapides : durée croissante ; durée inconnue à la fin ; à égalité, par titre. */
        val byDuration: Comparator<SearchIndex.Hit> = Comparator { x, y ->
            val a = x.entry.totalMinutes
            val b = y.entry.totalMinutes
            when {
                (a > 0) != (b > 0) -> if (a > 0) -1 else 1
                a > 0 && a != b -> a.compareTo(b)
                else -> x.entry.normTitle.compareTo(y.entry.normTitle)
            }
        }

        /** Par auteur, de A à Z (sans auteur à la fin), puis par titre. Chaque nom n'est normalisé qu'une fois. */
        private fun sortedByAuthor(hits: List<SearchIndex.Hit>): List<SearchIndex.Hit> {
            val names = HashMap<String, String>()
            fun key(h: SearchIndex.Hit): String {
                val a = h.entry.author
                return names[a] ?: TextNorm.normalize(a).also { names[a] = it }
            }
            return hits.sortedWith { x, y ->
                val a = key(x)
                val b = key(y)
                when {
                    a == b -> x.entry.normTitle.compareTo(y.entry.normTitle)
                    a.isEmpty() -> 1
                    b.isEmpty() -> -1
                    else -> a.compareTo(b)
                }
            }
        }

        /** [hits] dans l'ordre [sort] ([TITLE] : tels quels). */
        fun apply(hits: List<SearchIndex.Hit>, sort: RecipeSort): List<SearchIndex.Hit> = when (sort) {
            TITLE -> hits
            AUTHOR -> sortedByAuthor(hits)
            RATING -> hits.sortedWith(byRating)
            DURATION -> hits.sortedWith(byDuration)
        }
    }
}

/**
 * Pastilles choisies dans la liste de recettes du robot : plusieurs filtres à la fois (une catégorie,
 * « 30 min max », Favoris, Mes recettes ou Communauté), ou une vue par les cuissons (Récentes, Fréquentes),
 * qui est un ordre et reste seule. Aucune pastille : « Toutes ». Le téléphone, lui, envoie une seule pastille
 * ([RecipeChip.select]) ; [of] donne la sélection équivalente.
 */
data class ChipSelection(
    val category: String = "",
    val quick: Boolean = false,
    val favorites: Boolean = false,
    val user: Boolean = false,
    /**
     * [RecipeChip.Kind.RECENT], [RecipeChip.Kind.FREQUENT] ou [RecipeChip.Kind.WEEK] (liste ordonnée,
     * seule) ; null : pas de telle vue.
     */
    val usage: RecipeChip.Kind? = null,
    /** Recettes de la communauté (toqueapp.org) ; jamais avec [user] : une recette n'a qu'une origine. */
    val community: Boolean = false,
    /** Recettes d'un serveur Mealie ; jamais avec [user] ni [community]. */
    val mealie: Boolean = false,
    /** Recipes of a Tandoor server; never with another origin. */
    val tandoor: Boolean = false,
    val lidlCommunity: Boolean = false,
    val official: Boolean = false,
    val vegetarian: Boolean = false,
    val author: String = "",
) {
    /** Aucun filtre ni vue : « Toutes ». */
    val isAll: Boolean get() = usage == null && !hasFilters

    /** Origines allumées, dans l'ordre de [ORIGINS] ; plusieurs seulement par la fenêtre « Source » du robot (#190). */
    val origins: Set<RecipeChip> get() = ORIGINS.filterTo(LinkedHashSet()) { isOrigin(it) }

    /** L'origine allumée quand il n'y en a qu'une ; null : aucune, ou plusieurs ([origins]). */
    val origin: RecipeChip? get() = origins.singleOrNull()

    private fun isOrigin(chip: RecipeChip): Boolean = when (chip.kind) {
        RecipeChip.Kind.USER -> user
        RecipeChip.Kind.COMMUNITY -> community
        RecipeChip.Kind.LIDL_COMMUNITY -> lidlCommunity
        RecipeChip.Kind.IMPORTED -> official
        RecipeChip.Kind.MEALIE -> mealie
        RecipeChip.Kind.TANDOOR -> tandoor
        else -> false
    }

    val hasFilters: Boolean get() = category.isNotEmpty() || quick || favorites || vegetarian || origins.isNotEmpty() || author.isNotEmpty()

    /** Changer de source conserve la catégorie, les favoris, végétarien et la durée ; un auteur choisi s'efface. */
    fun withOrigin(chip: RecipeChip?) = withOrigins(listOfNotNull(chip))

    /** Exactement ces origines (aucune : toutes les recettes) ; catégorie, favoris et durée restent. */
    fun withOrigins(chips: Collection<RecipeChip>) = copy(
        user = RecipeChip.USER in chips, community = RecipeChip.COMMUNITY in chips,
        lidlCommunity = RecipeChip.LIDL_COMMUNITY in chips, official = RecipeChip.IMPORTED in chips,
        mealie = RecipeChip.MEALIE in chips, tandoor = RecipeChip.TANDOOR in chips,
        author = "",
    )

    /** Les recettes d'un auteur (vide : aucun) ; les origines s'éteignent, le reste ne change pas. */
    fun withAuthor(name: String) = (if (usage != null) ChipSelection() else this).withOrigins(emptyList()).copy(author = name)

    /** Allume ou éteint une origine en gardant les autres (choix de plusieurs sources) ; quitte une vue par les cuissons. */
    fun toggleOrigin(chip: RecipeChip): ChipSelection {
        val filters = if (usage != null) ChipSelection() else this
        val now = filters.origins
        return filters.withOrigins(if (chip in now) now - chip else now + chip)
    }

    /**
     * Les origines que la fenêtre « Source » propose, dans l'ordre des pastilles : celles du catalogue et
     * celles allumées (pour pouvoir les éteindre). Les recettes Lidl officielles dès qu'une autre origine
     * existe, pour pouvoir les combiner ; seules, elles ne sont pas un choix.
     */
    fun sourceChoices(index: SearchIndex): List<RecipeChip> {
        val present = index.entries.mapTo(HashSet()) { it.source }
        val inCatalog = ORIGINS.filter { it.filter.source in present }
        val lidlUseful = inCatalog.any { it != RecipeChip.IMPORTED }
        return ORIGINS.filter { (it in inCatalog && (it != RecipeChip.IMPORTED || lidlUseful)) || isOrigin(it) }
    }

    val byUsage: Boolean get() = usage != null

    /** La pastille [chip] est allumée. */
    fun isOn(chip: RecipeChip): Boolean = when (chip.kind) {
        RecipeChip.Kind.ALL -> isAll
        RecipeChip.Kind.RECENT, RecipeChip.Kind.FREQUENT, RecipeChip.Kind.WEEK -> usage == chip.kind
        RecipeChip.Kind.FAVORITES -> favorites
        RecipeChip.Kind.USER, RecipeChip.Kind.COMMUNITY, RecipeChip.Kind.IMPORTED,
        RecipeChip.Kind.LIDL_COMMUNITY, RecipeChip.Kind.MEALIE, RecipeChip.Kind.TANDOOR -> isOrigin(chip)
        RecipeChip.Kind.QUICK -> quick
        RecipeChip.Kind.VEGETARIAN -> vegetarian
        RecipeChip.Kind.CATEGORY -> category.isNotEmpty() && category == chip.category
    }

    /**
     * Ce que fait un appui sur [chip] : « Toutes » efface tout ; Récentes et Fréquentes remplacent tout
     * (un second appui revient à « Toutes ») ; un filtre s'allume ou s'éteint, en quittant une vue par les
     * cuissons ; une seule catégorie et une seule origine à la fois.
     */
    fun tap(chip: RecipeChip): ChipSelection {
        val filters = if (usage != null) ChipSelection() else this
        return when (chip.kind) {
            RecipeChip.Kind.ALL -> ChipSelection()
            RecipeChip.Kind.RECENT, RecipeChip.Kind.FREQUENT, RecipeChip.Kind.WEEK -> if (usage == chip.kind) ChipSelection() else ChipSelection(usage = chip.kind)
            RecipeChip.Kind.FAVORITES -> filters.copy(favorites = !filters.favorites)
            RecipeChip.Kind.USER, RecipeChip.Kind.COMMUNITY, RecipeChip.Kind.IMPORTED,
            RecipeChip.Kind.LIDL_COMMUNITY, RecipeChip.Kind.MEALIE, RecipeChip.Kind.TANDOOR -> filters.withOrigin(if (filters.origin == chip) null else chip)
            RecipeChip.Kind.QUICK -> filters.copy(quick = !filters.quick)
            RecipeChip.Kind.VEGETARIAN -> filters.copy(vegetarian = !filters.vegetarian)
            RecipeChip.Kind.CATEGORY -> filters.copy(category = if (filters.category == chip.category) "" else chip.category)
        }
    }

    /** Filtre de recherche : tous les filtres allumés à la fois. */
    val filter: RecipeFilter get() = RecipeFilter(
        category = category,
        favoritesOnly = favorites,
        source = origin?.filter?.source,
        maxMinutes = if (quick) RecipeChip.QUICK_MINUTES else 0,
        sources = if (origins.size > 1) origins.mapNotNullTo(LinkedHashSet()) { it.filter.source } else emptySet(),
        author = author,
        vegetarianOnly = vegetarian,
    )

    /** Les pastilles à montrer (celles de [RecipeChip.list]), la pastille d'origine allumée gardée. */
    fun chips(index: SearchIndex, week: Boolean = false): List<RecipeChip> {
        val out = ArrayList(RecipeChip.list(index, origin, week || usage == RecipeChip.Kind.WEEK))
        // Catégorie choisie disparue du catalogue (ou au-delà des premières) : reste visible pour l'éteindre.
        if (category.isNotEmpty() && out.none { it.kind == RecipeChip.Kind.CATEGORY && it.category == category }) out += RecipeChip.category(category)
        return out
    }

    /**
     * Les recettes montrées avec le texte [query], dans l'ordre [sort]. Récentes et Fréquentes gardent
     * l'ordre des cuissons (le tri ne s'y applique pas), comme [RecipeChip.select].
     */
    fun select(
        index: SearchIndex,
        query: String,
        sort: RecipeSort = RecipeSort.TITLE,
        recentIds: () -> List<String> = { emptyList() },
        frequentIds: () -> List<String> = { emptyList() },
        weekIds: () -> List<String> = { emptyList() },
    ): List<SearchIndex.Hit> {
        val u = usage
        if (u != null) return RecipeChip.select(index, RecipeChip(u), query, recentIds, frequentIds, weekIds = weekIds)
        val f = filter
        val found = if (query.contains(',')) index.withIngredients(query.split(','), f) else index.search(query, f, Int.MAX_VALUE)
        return RecipeSort.apply(found, sort)
    }

    companion object {
        /** Les origines, dans l'ordre des pastilles et de la fenêtre « Source » ([RecipeChip.list]). */
        val ORIGINS: List<RecipeChip> = listOf(RecipeChip.USER, RecipeChip.COMMUNITY, RecipeChip.LIDL_COMMUNITY,
            RecipeChip.IMPORTED, RecipeChip.MEALIE, RecipeChip.TANDOOR)

        /** La sélection d'une seule pastille (celle du téléphone, ou d'un raccourci de l'accueil). */
        fun of(chip: RecipeChip): ChipSelection = ChipSelection().tap(chip)
    }
}
