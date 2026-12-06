package app.toque.machine

import android.content.Context
import app.toque.core.machine.RootShell
import java.io.File

/**
 * Le script de démarrage de Magisk, `tools/robot/toque-su.sh`, copié dans l'APK (assets/robot/) : à chaque
 * démarrage du robot il redonne le root à Toque (pendant 2 min, #152) et ouvre Toque en premier.
 *
 * Un robot mis à jour par l'appli garde celui de son installation (parfois aucun, parfois une version sans
 * la boucle) : Toque remet le sien s'il manque ou diffère. Seul ce fichier est touché, une fois par processus,
 * et seulement si Magisk est là ([MachineService], machine réelle).
 */
object BootScript {
    const val PATH = "/data/adb/service.d/toque-su.sh"
    const val ASSET = "robot/toque-su.sh"

    enum class Result { CURRENT, WRITTEN, NO_MAGISK, NO_ROOT, FAILED }

    /** Code de sortie du shell root quand Magisk n'est pas là (pas de dossier service.d à remplir). */
    private const val NO_MAGISK = 3

    fun ensure(c: Context): Result {
        val want = try {
            c.assets.open(ASSET).use { String(it.readBytes(), Charsets.UTF_8) }
        } catch (_: Exception) {
            return Result.FAILED
        }
        // Un seul appel à su pour lire : Magisk présent, puis le script en place (vide s'il manque).
        val read = RootShell.run("command -v magisk >/dev/null 2>&1 || exit $NO_MAGISK; cat $PATH 2>/dev/null; true", 10_000)
        if (read.code == NO_MAGISK) return Result.NO_MAGISK
        if (!read.ok) return Result.NO_ROOT
        if (read.out == want) return Result.CURRENT
        // Copie dans le cache de l'appli (lisible par root), puis remplacement en une fois (mv) : Magisk ne
        // trouve jamais un script à moitié écrit.
        val tmp = File(c.cacheDir, "toque-su.sh")
        return try {
            tmp.writeText(want, Charsets.UTF_8)
            val q = "'" + tmp.absolutePath.replace("'", "'\\''") + "'"
            val w = RootShell.run("mkdir -p /data/adb/service.d && cat $q > $PATH.new && chmod 755 $PATH.new && mv -f $PATH.new $PATH", 10_000)
            if (w.ok) Result.WRITTEN else Result.FAILED
        } catch (_: Exception) {
            Result.FAILED
        } finally {
            tmp.delete()
        }
    }
}
