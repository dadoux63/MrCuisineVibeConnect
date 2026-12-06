package app.toque.ui

import app.toque.core.i18n.tr
import app.toque.core.i18n.trKey
import app.toque.core.ring.RingLook

/** Complete built-in palette. IDs are persisted; names are translated only when displayed. */
data class ThemePalette(
    val id: String,
    val nameKey: String,
    val light: Boolean,
    val bg: Int,
    val surface: Int,
    val surface2: Int,
    val surface3: Int,
    val stroke: Int,
    val text: Int,
    val text2: Int,
    val text3: Int,
    val scrim: Int,
    val bgGradient: List<Int>,
    val rippleColor: Int,
    val placeholders: List<Int>,
    val cool: Int,
    val ok: Int,
    val warn: Int,
    val danger: Int,
    val onCool: Int,
    val onWarn: Int,
    val accent: Int = 0xFFFF8A3D.toInt(),
    val onAccent: Int = 0xFF1E1007.toInt(),
    val backgroundDirection: Direction = Direction.DIAGONAL,
    val surfaceGradient: List<Int> = emptyList(),
    val cardElevation: Float = 0f,
    val cardHighlight: Int = 0,
    val raisedControls: Boolean = false,
    val faultBackground: Int = 0xFF3A1416.toInt(),
    // Decorative defaults only; RingLook keeps the status-colour contract authoritative.
    val ringTint: RingLook.Tint = RingLook.Tint.WHITE,
    val ringStandbyTint: RingLook.Tint = RingLook.Tint.WHITE,
    val faultBorder: Int = 0xFF6B2529.toInt(),
) {
    enum class Direction { DIAGONAL, VERTICAL }
    /** Resolve on every read so changing language does not leave a cached label. */
    val displayName: String get() = tr(nameKey)
    init {
        require(bgGradient.size in 2..3 && placeholders.isNotEmpty())
        require(surfaceGradient.isEmpty() || surfaceGradient.size in 2..3)
        require(cardElevation in 0f..4f)
    }
}

/** Static definitions only: no preferences, drawables, hardware writes or Android dependencies. */
internal object ThemePalettes {
    val original = ThemePalette(
        id = "original", nameKey = trKey("Toque original"), light = false,
        bg = 0xFF0A1322.toInt(),
        surface = 0xFF131D2E.toInt(),
        surface2 = 0xFF1A2639.toInt(),
        surface3 = 0xFF223048.toInt(),
        stroke = 0xFF2A3A55.toInt(),
        text = 0xFFF3F5F9.toInt(),
        text2 = 0xFF9CA8BC.toInt(),
        text3 = 0xFF66738A.toInt(),
        scrim = 0xCC000000.toInt(),
        bgGradient = listOf(0xFF16294A.toInt(), 0xFF0D1A31.toInt(), 0xFF070E1B.toInt()),
        rippleColor = 0x33FFFFFF,
        placeholders = listOf(
            0xFF3A2416.toInt(), 0xFF16302A.toInt(), 0xFF2B2140.toInt(), 0xFF3B1E26.toInt(),
            0xFF1C2B3E.toInt(), 0xFF35301A.toInt(), 0xFF1E3320.toInt(), 0xFF3A2A1C.toInt(),
        ),
        cool = 0xFF5CC8FF.toInt(),
        ok = 0xFF3DDC97.toInt(),
        warn = 0xFFFFC14D.toInt(),
        danger = 0xFFFF5A5F.toInt(),
        onCool = 0xFF04131C.toInt(),
        onWarn = 0xFF1A1405.toInt(),
    )
    val light = ThemePalette(
        id = "light", nameKey = trKey("Clair"), light = true,
        bg = 0xFFF3F5F8.toInt(),
        surface = 0xFFFFFFFF.toInt(),
        surface2 = 0xFFEBEEF3.toInt(),
        surface3 = 0xFFDEE3EB.toInt(),
        stroke = 0xFFC5CDD9.toInt(),
        text = 0xFF1A2332.toInt(),
        text2 = 0xFF5A6578.toInt(),
        text3 = 0xFF8B95A8.toInt(),
        scrim = 0x99000000.toInt(),
        bgGradient = listOf(0xFFF7F8FB.toInt(), 0xFFEEF1F6.toInt(), 0xFFE4E9F1.toInt()),
        rippleColor = 0x22000000,
        placeholders = listOf(
            0xFFE8D5C4.toInt(), 0xFFC5DDD4.toInt(), 0xFFD4CDE4.toInt(), 0xFFE4CCD2.toInt(),
            0xFFC8D5E4.toInt(), 0xFFE0DBC4.toInt(), 0xFFC9DEC9.toInt(), 0xFFE4D4C4.toInt(),
        ),
        cool = 0xFF0B6FA8.toInt(),
        ok = 0xFF10794D.toInt(),
        warn = 0xFF9A5B00.toInt(),
        danger = 0xFFC62828.toInt(),
        onCool = 0xFFFFFFFF.toInt(),
        onWarn = 0xFFFFFFFF.toInt(),
        faultBackground = 0xFFFDE7E7.toInt(), faultBorder = 0xFFEFAFAF.toInt(),
    )

    val flatDark = original.copy(
        id = "flat-dark", nameKey = trKey("Sombre uni"),
        bg = 0xFF101214.toInt(), surface = 0xFF191C20.toInt(),
        surface2 = 0xFF202428.toInt(), surface3 = 0xFF292D32.toInt(),
        stroke = 0xFF414850.toInt(), text2 = 0xFFBBC2CC.toInt(), text3 = 0xFFAAB3BF.toInt(),
        bgGradient = listOf(0xFF101214.toInt(), 0xFF101214.toInt()),
        accent = 0xFF4FC3F7.toInt(), onAccent = 0xFF09171D.toInt(),
    )
    val christmas = original.copy(
        id = "christmas", nameKey = trKey("Noël"),
        bg = 0xFF091B16.toInt(), surface = 0xFF401820.toInt(),
        surface2 = 0xFF4C2029.toInt(), surface3 = 0xFF552530.toInt(),
        stroke = 0xFF986D3D.toInt(), text = 0xFFFFF8EB.toInt(),
        text2 = 0xFFF0DDC5.toInt(), text3 = 0xFFDEC8AF.toInt(),
        bgGradient = listOf(0xFF15352A.toInt(), 0xFF0E251D.toInt(), 0xFF091B16.toInt()),
        backgroundDirection = ThemePalette.Direction.VERTICAL,
        // Cranberry controls sit above the evergreen background, with warm gold bevels.
        surfaceGradient = listOf(0xFF622632.toInt(), 0xFF35131B.toInt()),
        cardElevation = 4f, cardHighlight = 0xFFD6A859.toInt(), raisedControls = true,
        ringTint = RingLook.Tint.YELLOW, ringStandbyTint = RingLook.Tint.YELLOW,
        accent = 0xFFFFB547.toInt(), onAccent = 0xFF1E1508.toInt(),
    )
    val softClassic = light.copy(
        id = "soft-classic", nameKey = trKey("Classique doux"),
        bg = 0xFFF0F3F6.toInt(), surface = 0xFFF4F6F8.toInt(),
        surface2 = 0xFFECF0F3.toInt(), surface3 = 0xFFE7ECF0.toInt(),
        stroke = 0xFFC4CCD5.toInt(), text = 0xFF343C45.toInt(),
        text2 = 0xFF525D68.toInt(), text3 = 0xFF606B76.toInt(),
        bgGradient = listOf(0xFFF8FAFC.toInt(), 0xFFEDF1F5.toInt()),
        surfaceGradient = listOf(0xFFFCFDFE.toInt(), 0xFFEDF1F5.toInt()),
        cardHighlight = 0xFFFFFFFF.toInt(), cardElevation = 4f, raisedControls = true,
        accent = 0xFFFFB018.toInt(), onAccent = 0xFF30220C.toInt(),
    )
    val all: List<ThemePalette> = listOf(original, light, flatDark, christmas, softClassic)
    fun resolve(id: String): ThemePalette = all.firstOrNull { it.id == id } ?: original
}
