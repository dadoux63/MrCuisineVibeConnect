package app.toque.adb

import android.os.Handler
import android.os.Looper
import app.toque.Logbook
import app.toque.core.i18n.tr
import app.toque.core.machine.RootShell
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * ADB par Wi-Fi (#63) : `adbd` écoute aussi en TCP, sur le port 5555, tant qu'on ne l'a pas coupé ou que le robot
 * n'a pas redémarré. Coupé par défaut, et à chaque démarrage ([disableOnBoot], et `toque-su.sh` côté Magisk).
 *
 * `adbd` lit `service.adb.tcp.port` d'abord, et `persist.adb.tcp.port` seulement si le premier est vide ; dans les
 * deux, toute valeur `<= 0` coupe le TCP. On met toujours `persist.adb.tcp.port` à `-1` (`toolbox setprop` d'Android 6
 * refuse une valeur vide, et `-1` écrase un ancien `5555` sur le disque : une coupure de courant ne rouvre jamais le
 * port au démarrage suivant) et `service.adb.tcp.port` à `5555` ou `-1`, avant de relancer `adbd`.
 *
 * Chaque action tient en un seul appel à `su` (un processus et trois fils de plus sur une tablette de 1 Go) : le
 * script règle, relance, attend que la socket apparaisse ou disparaisse, puis rend l'état complet ([REPORT]).
 * Tout est bloquant : à appeler hors du fil de l'interface (voir [AdbWifiJob]).
 */
object AdbWifi {
    const val DEFAULT_PORT = 5555

    class Failure(message: String) : Exception(message)

    /** L'état d'`adbd` : [enabled] quand il écoute en TCP sur [port] ; [root] : su a répondu en root. */
    data class Status(val enabled: Boolean, val port: Int = DEFAULT_PORT, val root: Boolean = false)

    /** Le dernier état lu, pour le point de la case « ADB par Wi-Fi » des Réglages : le lire ne lance pas `su`. */
    @Volatile var active = false
        private set
    @Volatile var activePort = DEFAULT_PORT
        private set

    /**
     * Activé ou coupé depuis Toque depuis que ce processus tourne (il ne survit pas à un redémarrage) : la remise à zéro
     * du démarrage, qui arrive parfois après que Toque s'est ouvert, ne défait pas un choix qu'on vient de faire.
     */
    @Volatile var chosenThisBoot = false
        internal set

    /** Les commandes root (les essais, sans root, la remplacent). */
    @Volatile var shell: (String, Long) -> RootShell.Result = { command, timeoutMs -> RootShell.run(command, timeoutMs) }

    internal const val TCP_MARK = "--tcp--"

    /** Ce que le script rend : root, les deux propriétés, l'état du service, puis les tables TCP du noyau. */
    private const val REPORT = "echo \"U=\$(id -u)\"; echo \"S=\$(getprop service.adb.tcp.port)\"; " +
        "echo \"P=\$(getprop persist.adb.tcp.port)\"; echo \"A=\$(getprop init.svc.adbd)\"; echo '$TCP_MARK'; " +
        "cat /proc/net/tcp /proc/net/tcp6 2>/dev/null"

    /** Lit l'état réel d'`adbd`. Sans root, « coupé » : on ne peut pas le savoir, et rien n'est ouvert par Toque. */
    fun query(): Status = remember(parseStatus(shell(REPORT, 10_000).out))

    /** Active ou coupe ADB par Wi-Fi et vérifie que c'est fait ; sinon [Failure], avec la cause. */
    fun setEnabled(enable: Boolean, log: Logbook? = null): Status {
        val port = DEFAULT_PORT
        val hex = String.format("%04X", port)
        // Attente d'au plus 5 s que la socket soit (ou ne soit plus) en écoute (état 0A) ; l'état est relu après coup.
        val script = "[ \"\$(id -u)\" = 0 ] || { echo \"U=\$(id -u)\"; exit 0; }\n" +
            "setprop persist.adb.tcp.port -1\n" +
            "setprop service.adb.tcp.port ${if (enable) port else -1}\n" +
            "stop adbd; start adbd\n" +
            "n=0\n" +
            "while [ \$n -lt 25 ]; do\n" +
            "  if cat /proc/net/tcp /proc/net/tcp6 2>/dev/null | grep -q ':$hex [0-9A-Fa-f]*:[0-9A-Fa-f]* 0A '; then L=1; else L=0; fi\n" +
            "  [ \$L = ${if (enable) 1 else 0} ] && break\n" +
            "  if sleep 0.2 2>/dev/null; then n=\$((n + 1)); else sleep 1; n=\$((n + 5)); fi\n" +
            "done\n" +
            REPORT
        val r = shell(script, 20_000)
        val s = remember(parseStatus(r.out))
        if (!s.root) {
            log?.write("adb", "ADB par Wi-Fi : pas de root (${last(r)})")
            throw Failure(tr("Cette action demande l'accès root (Magisk)."))
        }
        chosenThisBoot = true
        if (s.enabled != enable) {
            log?.write("adb", "ADB par Wi-Fi : ${if (enable) "activation" else "coupure"} sans effet (${last(r)})")
            throw Failure(if (enable) tr("ADB par Wi-Fi n'a pas pu être activé.") else tr("ADB par Wi-Fi n'a pas pu être coupé."))
        }
        log?.write("adb", if (enable) "ADB par Wi-Fi activé, port ${s.port}" else "ADB par Wi-Fi coupé")
        return s
    }

    /**
     * Au démarrage : coupe ADB par Wi-Fi s'il est resté réglé (installation plus ancienne qui écrivait
     * `persist.adb.tcp.port`). Robot déjà propre (cas normal) : `adbd` n'est pas relancé, une session USB n'est pas coupée.
     */
    fun disableOnBoot(log: Logbook? = null) {
        if (chosenThisBoot) return
        val r = shell("S=\$(getprop service.adb.tcp.port); P=\$(getprop persist.adb.tcp.port)\n" +
            "if { [ -n \"\$P\" ] && [ \"\$P\" != -1 ]; } || { [ -n \"\$S\" ] && [ \"\$S\" != -1 ]; }; then\n" +
            "  setprop persist.adb.tcp.port -1; setprop service.adb.tcp.port -1; stop adbd; start adbd; echo RESET\n" +
            "fi", 8_000)
        if (r.out.contains("RESET")) {
            active = false
            log?.write("adb", "ADB par Wi-Fi coupé au démarrage")
        }
    }

    private fun remember(s: Status): Status {
        active = s.enabled
        activePort = s.port
        return s
    }

    /** Pour le journal : la dernière ligne d'erreur de `su`, sinon son code (la sortie, elle, est l'état). */
    private fun last(r: RootShell.Result): String =
        r.err.lines().lastOrNull { it.isNotBlank() }?.trim()?.take(120) ?: "code ${r.code}"

    /**
     * L'état rendu par [REPORT]. Le port est celui qu'`adbd` lit (service, sinon persist). La socket en écoute dans
     * les tables du noyau fait foi ; sans elles (illisibles), le service lancé avec un port réglé.
     */
    internal fun parseStatus(out: String): Status {
        var uid: String? = null
        var service = ""
        var persist = ""
        var adbd = ""
        var tcpStart = -1
        var i = 0
        val n = out.length
        while (i < n) {
            var end = out.indexOf('\n', i)
            if (end < 0) end = n
            val lineEnd = if (end > i && out[end - 1] == '\r') end - 1 else end
            if (out.startsWith(TCP_MARK, i)) { tcpStart = end + 1; break }
            if (lineEnd - i >= 2 && out[i + 1] == '=') {
                val v = out.substring(i + 2, lineEnd).trim()
                when (out[i]) {
                    'U' -> uid = v
                    'S' -> service = v
                    'P' -> persist = v
                    'A' -> adbd = v
                }
            }
            i = end + 1
        }
        if (uid != "0") return Status(enabled = false, root = false)
        val wanted = (if (service.isEmpty()) persist else service).toIntOrNull() ?: -1
        val port = if (wanted in 1..65535) wanted else DEFAULT_PORT
        val tablesRead = tcpStart in 0 until n
        val enabled = if (tablesRead) hasListeningTcpPort(out, tcpStart, port) else adbd == "running" && wanted > 0
        return Status(enabled, port, root = true)
    }

    /**
     * Une socket en écoute (état `0A`) sur le port local [port] dans `/proc/net/tcp` ou `/proc/net/tcp6`, lus depuis
     * [startIndex]. Lecture par indices : ni expression régulière, ni découpage, ni liste de lignes.
     * Une ligne : `  0: 00000000:15B3 00000000:0000 0A …` (adresse IPv6 de 32 chiffres pour tcp6).
     */
    internal fun hasListeningTcpPort(procNet: CharSequence, startIndex: Int, port: Int): Boolean {
        val n = procNet.length
        var i = startIndex
        while (i < n) {
            // Le numéro de ligne (« 12: »), puis l'adresse locale « hex:PORT ».
            var j = i
            while (j < n && procNet[j] == ' ') j++
            while (j < n && procNet[j] != ':' && procNet[j] != '\n') j++
            if (j < n && procNet[j] == ':') {
                j++
                while (j < n && procNet[j] == ' ') j++
                while (j < n && procNet[j] != ':' && procNet[j] != ' ' && procNet[j] != '\n') j++
                if (j + 5 < n && procNet[j] == ':' && procNet[j + 5] == ' ') {
                    val local = hex(procNet[j + 1]) shl 12 or (hex(procNet[j + 2]) shl 8) or
                        (hex(procNet[j + 3]) shl 4) or hex(procNet[j + 4])
                    if (local == port) {
                        // L'adresse distante, puis l'état.
                        var k = j + 5
                        while (k < n && procNet[k] == ' ') k++
                        while (k < n && procNet[k] != ' ' && procNet[k] != '\n') k++
                        while (k < n && procNet[k] == ' ') k++
                        if (k + 1 < n && procNet[k] == '0' && (procNet[k + 1] == 'A' || procNet[k + 1] == 'a') &&
                            (k + 2 == n || procNet[k + 2] == ' ' || procNet[k + 2] == '\n' || procNet[k + 2] == '\r')) return true
                    }
                }
            }
            while (j < n && procNet[j] != '\n') j++
            i = j + 1
        }
        return false
    }

    /** Un chiffre hexadécimal ; un nombre négatif pour un autre caractère, ce qui ne donne jamais un port valide. */
    private fun hex(ch: Char): Int = when (ch) {
        in '0'..'9' -> ch - '0'
        in 'A'..'F' -> ch - 'A' + 10
        in 'a'..'f' -> ch - 'a' + 10
        else -> -0x10000
    }

    /** Remet l'état à zéro (essais : chaque essai part d'un robot neuf). */
    internal fun forget() {
        active = false
        activePort = DEFAULT_PORT
        chosenThisBoot = false
    }
}

/**
 * Les opérations sur ADB par Wi-Fi, une à la fois et dans l'ordre (lecture, activation, coupure, remise à zéro du
 * démarrage) sur un seul fil : elles vont au bout même si on quitte l'écran, que l'écran rouvert suit par [onChange].
 * Tout se lit et s'écrit sur le fil de l'interface, sauf [running].
 */
object AdbWifiJob {
    private val main = Handler(Looper.getMainLooper())
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "toque-adb").apply { isDaemon = true } }

    /** Une activation ou une coupure est en cours ; [wanted] : ce qu'on a demandé. */
    @Volatile var running = false
        private set
    var wanted = false
        private set
    /** La première lecture est en cours (rien n'est encore connu). */
    var checking = false
        private set
    /** Le dernier état lu ; null tant qu'on ne l'a pas lu. */
    var status: AdbWifi.Status? = null
        private set
    /** La cause du dernier échec, ou null. */
    var message: String? = null
        private set
    var failed = false
        private set
    /** L'écran affiché, prévenu à chaque changement. */
    var onChange: (() -> Unit)? = null

    /** Relit l'état (à l'ouverture de l'écran), sauf pendant une activation ou une coupure. */
    fun refresh() {
        if (running || checking) return
        checking = true
        onChange?.invoke()
        worker.execute {
            val s = try { AdbWifi.query() } catch (_: Exception) { AdbWifi.Status(false) }
            main.post {
                checking = false
                status = s
                onChange?.invoke()
            }
        }
    }

    /** Active ou coupe, sauf si une opération est déjà en cours (false). */
    fun set(enable: Boolean, log: Logbook?): Boolean {
        if (running) return false
        running = true
        wanted = enable
        failed = false
        message = null
        onChange?.invoke()
        worker.execute {
            var s: AdbWifi.Status? = null
            var error: String? = null
            try {
                s = AdbWifi.setEnabled(enable, log)
            } catch (e: AdbWifi.Failure) {
                error = e.message
            } catch (e: Exception) {
                error = e.toString()
            }
            main.post {
                running = false
                failed = error != null
                message = error
                status = s ?: AdbWifi.Status(AdbWifi.active, AdbWifi.activePort, status?.root ?: false)
                onChange?.invoke()
            }
        }
        return true
    }

    /** Au démarrage du robot (BootReceiver) : coupe ADB par Wi-Fi si besoin, puis [done], sur le fil de travail. */
    fun resetOnBoot(log: Logbook?, done: () -> Unit) {
        worker.execute {
            try { AdbWifi.disableOnBoot(log) } catch (_: Exception) {} finally { done() }
        }
    }

    /** Un écran rouvert après un échec repart sans son message. */
    fun forget() {
        if (running) return
        message = null
        failed = false
    }

    /** Essais : tout oublier, y compris l'état lu. */
    internal fun reset() {
        running = false
        checking = false
        status = null
        message = null
        failed = false
        onChange = null
    }
}
