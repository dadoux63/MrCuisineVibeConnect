package app.toque

import app.toque.machine.BootScript
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Le script de démarrage de Magisk voyage dans l'APK (#152) : c'est exactement `tools/robot/toque-su.sh`,
 * celui que l'installation par PC écrit. Toque le compare octet par octet à celui du robot.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BootScriptTest {
    @Test fun theApkCarriesTheRepositoryBootScript() {
        val inApk = RuntimeEnvironment.getApplication().assets.open(BootScript.ASSET).use { String(it.readBytes(), Charsets.UTF_8) }
        val repo = File("../tools/robot/toque-su.sh").readText(Charsets.UTF_8)
        assertEquals(repo, inApk)
        assertTrue(inApk.startsWith("#!/system/bin/sh\n"))
        assertFalse("fins de ligne Unix seulement", inApk.contains('\r'))
        // La règle est réécrite en boucle (2 min) et l'uid relu à chaque démarrage.
        assertTrue(inApk.contains("while [ \$n -lt 25 ]"))
        assertTrue(inApk.contains("stat -c %u /data/data/app.toque"))
    }
}
