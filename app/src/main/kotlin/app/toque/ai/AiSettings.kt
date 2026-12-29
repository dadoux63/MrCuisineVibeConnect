package app.toque.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import app.toque.core.ai.AiDiets
import app.toque.core.ai.AiKeyTransfer
import app.toque.core.ai.AiModels
import app.toque.core.ai.AiProvider
import app.toque.core.ai.AiProviders
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Réglages privés de l'interface, jamais transmis au compagnon. */
internal class AiSettings(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("toque-ai", Context.MODE_PRIVATE)
    var cloud: Boolean
        get() = p.getBoolean("cloud", false)
        set(value) { p.edit().putBoolean("cloud", value).apply() }
    init {
        // Ancien réglage « Fournisseur : désactivé » : c'est le traitement cloud coupé, rien d'autre.
        if (p.contains("provider")) {
            val off = p.getString("provider", null) == "off"
            p.edit().remove("provider").apply { if (off) putBoolean("cloud", false) }.apply()
        }
    }

    /** Un fournisseur par fonction : la voix et le texte se choisissent ; l'image n'existe que chez OpenAI. */
    var speechProvider: AiProvider
        get() = AiProviders.of(p.getString("speechProvider", null)).takeIf { it in AiProviders.forSpeech } ?: AiProviders.OPENAI
        set(value) { require(value in AiProviders.forSpeech); p.edit().putString("speechProvider", value.id).apply() }
    /**
     * Tant que rien n'a été choisi, une clé Anthropic sans clé OpenAI suffit à désigner Claude : il ne sert qu'au
     * texte, il n'y a donc rien d'autre à régler. Un choix fait dans les réglages est toujours respecté.
     */
    var textProvider: AiProvider
        get() {
            val chosen = p.getString("textProvider", null)
            if (chosen == null && !hasKey(AiProviders.OPENAI) && hasKey(AiProviders.ANTHROPIC)) return AiProviders.ANTHROPIC
            return AiProviders.of(chosen).takeIf { it in AiProviders.forText } ?: AiProviders.OPENAI
        }
        set(value) { require(value in AiProviders.forText); p.edit().putString("textProvider", value.id).apply() }
    val imageProvider: AiProvider get() = AiProviders.OPENAI

    /** Le choix de modèle est gardé pour chaque fournisseur (OpenAI sous le nom d'avant). */
    private fun slot(name: String, provider: AiProvider) = if (provider === AiProviders.OPENAI) name else "$name.${provider.id}"
    var transcriptionModel: String
        get() = speechProvider.let { pr -> p.getString(slot("transcription", pr), null)?.takeIf { it in pr.transcription } ?: pr.transcription.first() }
        set(value) { val pr = speechProvider; require(value in pr.transcription); p.edit().putString(slot("transcription", pr), value).apply() }
    /** Le modèle qui crée et modifie les recettes ; la recherche prend toujours [searchModel]. */
    var textModel: String
        get() = textProvider.let { pr -> p.getString(slot("text", pr), null)?.takeIf { it in pr.text } ?: pr.recipe }
        set(value) { val pr = textProvider; require(value in pr.text); p.edit().putString(slot("text", pr), value).apply() }
    /** Comprendre une recherche est une petite tâche : le petit modèle du fournisseur, rapide et peu coûteux. */
    val searchModel: String get() = textProvider.search
    var language: String
        get() = p.getString("language", "auto")?.takeIf { it in languages } ?: "auto"
        set(value) { require(value in languages); p.edit().putString("language", value).apply() }
    var automatic: Boolean
        get() = p.getBoolean("automatic", true)
        set(value) { p.edit().putBoolean("automatic", value).apply() }
    var offerRecipes: Boolean
        get() = p.getBoolean("offerRecipes", true)
        set(value) { p.edit().putBoolean("offerRecipes", value).apply() }
    var speech: Boolean
        get() = p.getBoolean("speech", false)
        set(value) { p.edit().putBoolean("speech", value).apply() }
    var sensitivity: Int
        get() = p.getInt("sensitivity", 16).takeIf { it in listOf(4, 8, 16, 32) } ?: 16
        set(value) { require(value in listOf(4, 8, 16, 32)); p.edit().putInt("sensitivity", value).apply() }

    /** Régimes et intolérances du foyer (identifiants d'[AiDiets]), joints à chaque création ou modification. */
    var diets: Set<String>
        get() = AiDiets.of(p.getString("diets", "").orEmpty().split(',')).mapTo(LinkedHashSet()) { it.id }
        set(value) { p.edit().putString("diets", AiDiets.of(value).joinToString(",") { it.id }).apply() }
    /**
     * Une image pour une recette IA enregistrée (titre et ingrédients envoyés au modèle d'image, demande payante) :
     * [IMAGE_ASK] la propose à chaque fois, [IMAGE_ALWAYS] la crée sans demander, [IMAGE_NEVER] ne propose rien
     * (la fiche de la recette permet toujours d'en créer une).
     */
    var images: String
        get() = p.getString("imageMode", null)?.takeIf { it in imageModes } ?: IMAGE_ASK
        set(value) { require(value in imageModes); p.edit().putString("imageMode", value).apply() }
    var imageModel: String
        get() = p.getString("imageModel", null)?.takeIf { it in AiModels.image } ?: AiModels.image.first()
        set(value) { require(value in AiModels.image); p.edit().putString("imageModel", value).apply() }
    var imageQuality: String
        get() = p.getString("imageQuality", null)?.takeIf { it in AiModels.imageQualities } ?: AiModels.imageQualities.first()
        set(value) { require(value in AiModels.imageQualities); p.edit().putString("imageQuality", value).apply() }
    /** Coût de la dernière image créée, d'après les jetons comptés par la réponse ; 0 tant qu'il n'y en a pas eu. */
    var lastImageCost: Double
        get() = p.getFloat("lastImageCost", 0f).toDouble()
        set(value) { p.edit().putFloat("lastImageCost", value.toFloat()).apply() }

    /** Durée de la dernière recette reçue, en secondes, dite pendant l'attente de la suivante ; 0 tant qu'il n'y en a pas eu. */
    var lastRecipeSeconds: Int
        get() = p.getInt("lastRecipeSeconds", 0).coerceIn(0, 3600)
        set(value) { p.edit().putInt("lastRecipeSeconds", value.coerceIn(0, 3600)).apply() }

    /** Chaque fournisseur a sa clé, chiffrée par la même clé du Keystore (celle d'OpenAI garde son nom d'avant). */
    private fun keySlot(provider: AiProvider) = slot("encryptedKey", provider)
    fun hasKey(provider: AiProvider): Boolean = p.contains(keySlot(provider))

    /** Ce qui manque pour utiliser [provider] : le cloud, sa clé, ou rien (null). */
    enum class Gap { CLOUD, KEY }
    fun gap(provider: AiProvider): Gap? = when {
        !cloud -> Gap.CLOUD
        !hasKey(provider) -> Gap.KEY
        else -> null
    }
    val speechReady: Boolean get() = gap(speechProvider) == null
    val textReady: Boolean get() = gap(textProvider) == null
    val imageReady: Boolean get() = gap(imageProvider) == null

    /**
     * La voix ou l'image ont-elles leur place à l'écran ? Oui sans aucune clé (rien n'est encore décidé, et le
     * bouton mène à la saisie de la clé), ou si une clé enregistrée est celle d'un fournisseur qui sait le faire.
     * Non quand les seules clés sont celles de fournisseurs qui ne le savent pas.
     */
    private fun offered(able: List<AiProvider>): Boolean = AiProviders.all.none { hasKey(it) } || able.any { hasKey(it) }
    val speechOffered: Boolean get() = offered(AiProviders.forSpeech)
    val imagesOffered: Boolean get() = offered(AiProviders.forImages)

    @Synchronized fun saveKey(provider: AiProvider, value: String): Boolean {
        // Un jeton fourni par la personne, jamais écrit en clair, même si le Keystore échoue.
        if (!AiKeyTransfer.plausible(value)) return false
        val bytes = value.toByteArray(Charsets.UTF_8)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey(create = true))
            val encrypted = cipher.doFinal(bytes)
            val iv = cipher.iv
            require(iv.size == 12)
            val encoded = Base64.encodeToString(iv + encrypted, Base64.NO_WRAP)
            p.edit().putString(keySlot(provider), encoded).commit()
        } catch (_: Exception) {
            false
        } finally { bytes.fill(0) }
    }

    @Synchronized fun key(provider: AiProvider): String? {
        val encoded = p.getString(keySlot(provider), null) ?: return null
        return try {
            val bytes = Base64.decode(encoded, Base64.NO_WRAP)
            require(bytes.size in 29..560)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(create = false), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            val plain = cipher.doFinal(bytes, 12, bytes.size - 12)
            try { String(plain, Charsets.UTF_8) } finally { plain.fill(0) }
        } catch (_: Exception) { null }
    }

    @Synchronized fun deleteKey(provider: AiProvider): Boolean = p.edit().remove(keySlot(provider)).commit()

    private fun secretKey(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        check(create)
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).setKeySize(256).build())
        return gen.generateKey()
    }

    companion object {
        private const val ALIAS = "toque.voice.openai.aes.v1"
        const val IMAGE_ASK = "ask"
        const val IMAGE_ALWAYS = "always"
        const val IMAGE_NEVER = "never"
        val imageModes = listOf(IMAGE_ASK, IMAGE_ALWAYS, IMAGE_NEVER)
        val languages = listOf("auto", "de", "en", "fr", "es", "it", "pl", "pt", "uk", "ca")
    }
}
