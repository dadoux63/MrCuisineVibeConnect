package app.toque.tandoor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import app.toque.Http
import app.toque.ToqueApp
import app.toque.core.i18n.I18n
import app.toque.core.i18n.tr
import app.toque.core.recipes.Recipe
import app.toque.core.site.ToqueSite
import app.toque.core.tandoor.TandoorClient
import app.toque.core.tandoor.TandoorRecipes
import app.toque.core.tandoor.TandoorSync
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A Tandoor Recipes server linked to the robot: all its recipes arrive read-only, at night and on
 * demand, with an API token created in Tandoor (Settings › API, read scope). The token stays on the robot.
 * All network work runs on one background thread; replies come back on the UI thread.
 */
class TandoorAccount(private val app: ToqueApp) {
    private val prefs get() = app.prefs
    private val repo get() = app.recipes
    private val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "toque-tandoor").apply { priority = Thread.NORM_PRIORITY - 1 } }
    private val main = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val listeners = ArrayList<() -> Unit>()
    /** Stamps of the received recipes (number=stamp), in a separate file. */
    private val indexFile = File(app.filesDir, "tandoor-index.txt")

    private val transport = ToqueSite.Transport { method, url, headers, body ->
        val (code, text) = Http.send(method, url, headers, body)
        ToqueSite.Reply(code, text)
    }

    /** Sync in progress (button disabled in the settings). */
    val busy: Boolean get() = running.get()

    private val store = object : TandoorSync.Store {
        override var index: Map<String, String>
            get() = readIndex()
            set(v) = writeIndex(v)
        override fun tandoorIds() = repo.tandoorIds()
        override fun save(recipes: List<Recipe>) { if (recipes.isNotEmpty() && prefs.tandoorLinked) repo.upsertAll(recipes, rebuild = false) }
        override fun removeTandoorExcept(keep: Set<String>) = repo.removeTandoorExcept(keep)
        override fun listed(keep: Set<String>) { if (prefs.tandoorLinked) repo.forgetStepSettingsExcept(keep) { TandoorRecipes.isTandoor(it) } }
    }

    fun onChange(l: () -> Unit): () -> Unit {
        listeners += l
        return { listeners -= l }
    }

    private fun changed() = main.post { for (l in ArrayList(listeners)) l() }

    /** Links with an API token; [done] gets null (linked) or the error message. */
    fun link(url: String, token: String, done: (String?) -> Unit) {
        exec.execute {
            val base = TandoorClient.normalize(url)
            val t = token.trim()
            val error = if (base == null) tr("Adresse illisible : par exemple https://ricette.maison.lan") else try {
                // The token must open the recipe list before it is kept.
                TandoorClient(base, t, transport).page(1, 1)
                if (base != prefs.tandoorUrl) writeIndex(emptyMap())
                prefs.tandoorUrl = base
                prefs.tandoorToken = t
                app.log.write("tandoor", "robot relié à $base")
                null
            } catch (e: TandoorClient.TandoorException) {
                e.message ?: tr("Erreur")
            } catch (e: javax.net.ssl.SSLException) {
                tr("Certificat du serveur Tandoor non reconnu : installez sur le robot l'autorité (CA) qui l'a signé.")
            } catch (e: IOException) {
                tr("Serveur Tandoor injoignable : vérifiez l'adresse et le Wi-Fi.")
            }
            main.post { done(error) }
            changed()
            if (error == null) syncNow()
        }
    }

    /** Unlinks: the Tandoor recipes and their photos leave the robot (they stay on the server). */
    fun unlink() {
        prefs.forgetTandoor()
        app.log.write("tandoor", "robot délié de Tandoor")
        changed()
        exec.execute {
            writeIndex(emptyMap())
            repo.removeTandoorExcept(emptySet())
            try {
                photos(download = false)
            } catch (_: Exception) {
            }
            changed()
        }
    }

    /** Sync (background thread, blocking): called at night and by the settings button. */
    fun syncNow(): TandoorSync.Result? {
        if (!prefs.tandoorLinked) return null
        if (!running.compareAndSet(false, true)) return null
        changed()
        try {
            val base = prefs.tandoorUrl
            val r = try {
                TandoorSync(TandoorClient(base, prefs.tandoorToken, transport), store).run { !prefs.tandoorLinked || prefs.tandoorUrl != base }
            } catch (e: Exception) {
                app.log.crash("tandoor", e)
                TandoorSync.Result(false, 0, 0, 0, tr("Tandoor : erreur (%s)", e.message ?: e.toString()))
            }
            if (!prefs.tandoorLinked) return r
            if (r.added + r.updated + r.removed > 0) repo.refresh()
            val photos = try {
                photos()
            } catch (e: Exception) {
                app.log.crash("tandoor", e)
                0
            }
            if (photos > 0) repo.photosChanged()
            prefs.tandoorLastMs = System.currentTimeMillis()
            prefs.tandoorLastResult = SimpleDateFormat(tr("dd/MM à HH:mm"), I18n.locale).format(Date()) + " : " + r.message
            app.log.write("tandoor", r.message)
            return r
        } finally {
            running.set(false)
            changed()
        }
    }

    fun sync(done: (TandoorSync.Result?) -> Unit = {}) {
        exec.execute {
            val r = syncNow()
            main.post { done(r) }
        }
    }

    /**
     * Photos of the Tandoor recipes, reduced to 800 px wide at most and saved as WebP, once (a photo
     * changed in Tandoor changes name). Those of recipes gone are deleted. [download] false: only cleanup.
     */
    private fun photos(download: Boolean = true): Int {
        if (!repo.loaded) return 0
        val dir = repo.imagesDir
        // Photo address of each recipe, kept in the index stamp (« updated|address »).
        val urls = readIndex().mapValues { it.value.substringAfter('|', "") }
        val wanted = HashMap<String, String>()
        if (prefs.tandoorLinked) for (e in repo.index.entries) {
            if (!TandoorRecipes.isTandoor(e.id) || TandoorRecipes.photoNumber(e.image) == null) continue
            val url = urls[TandoorRecipes.numberOf(e.id).toString()].orEmpty()
            if (url.startsWith("http")) wanted[e.image] = url
        }
        var got = 0
        var failed = 0
        if (download && wanted.isNotEmpty()) {
            val headers = TandoorClient(prefs.tandoorUrl, prefs.tandoorToken, transport).photoHeaders
            for ((name, url) in wanted) {
                if (!prefs.tandoorLinked) break
                if (File(dir, name).length() > 0) continue
                if (!savePhoto(url, headers, File(dir, name))) {
                    if (++failed >= 3) break
                    continue
                }
                got++
                repo.photoSaved(name)
            }
        }
        dir.listFiles()?.forEach { f ->
            if (TandoorRecipes.PHOTO_NAME.matches(f.name) && f.name !in wanted) {
                f.delete()
                repo.photoRemoved(f.name)
            }
        }
        if (got > 0) app.log.write("tandoor", "$got photo(s) de recettes reçue(s)")
        return got
    }

    /** Photo saved to [dest] as WebP, 800 px wide at most. False if unreadable or unreachable. */
    private fun savePhoto(url: String, headers: Map<String, String>, dest: File): Boolean {
        // The token goes only to the linked server, never to a photo hosted elsewhere.
        val sameServer = url.startsWith(prefs.tandoorUrl + "/")
        val bytes = try {
            Http.bytes(url, maxBytes = 6 * 1024 * 1024, headers = if (sameServer) headers else emptyMap())
        } catch (e: IOException) {
            return false
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return false
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= MAX_WIDTH) sample *= 2
        var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return false
        if (bmp.width > MAX_WIDTH) {
            val scaled = Bitmap.createScaledBitmap(bmp, MAX_WIDTH, bmp.height * MAX_WIDTH / bmp.width, true)
            if (scaled !== bmp) bmp.recycle()
            bmp = scaled
        }
        val tmp = File(dest.parentFile, dest.name + ".part")
        @Suppress("DEPRECATION")
        FileOutputStream(tmp).use { bmp.compress(Bitmap.CompressFormat.WEBP, 82, it) }
        bmp.recycle()
        if (tmp.renameTo(dest)) return true
        tmp.delete()
        return false
    }

    private fun readIndex(): Map<String, String> = try {
        if (!indexFile.exists()) emptyMap() else indexFile.readLines().mapNotNull { line ->
            val k = line.substringBefore('=', "")
            if (k.isEmpty()) null else k to line.substringAfter('=')
        }.toMap()
    } catch (e: IOException) {
        emptyMap()
    }

    private fun writeIndex(v: Map<String, String>) {
        try {
            val tmp = File(indexFile.parentFile, indexFile.name + ".part")
            tmp.writeText(v.entries.joinToString("\n") { "${it.key}=${it.value.replace('\n', ' ')}" })
            if (!tmp.renameTo(indexFile)) {
                indexFile.delete()
                tmp.renameTo(indexFile)
            }
        } catch (e: IOException) {
            app.log.write("tandoor", "index non écrit : ${e.message}")
        }
    }

    companion object {
        private const val MAX_WIDTH = 800
    }
}
