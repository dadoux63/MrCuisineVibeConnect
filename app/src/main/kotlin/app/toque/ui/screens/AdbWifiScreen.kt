package app.toque.ui.screens

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.toque.adb.AdbWifi
import app.toque.adb.AdbWifiJob
import app.toque.companion.LanAddress
import app.toque.core.i18n.tr
import app.toque.ui.KnobFocus
import app.toque.ui.MainActivity
import app.toque.ui.Screen
import app.toque.ui.TouchWatch
import app.toque.ui.Ui

/**
 * Réglages › Avancé › ADB par Wi-Fi (#63) : l'interrupteur, l'état réel d'`adbd`, et l'adresse à taper sur
 * l'ordinateur (`adb connect <IP>:5555`), lisible à bout de bras. Tient sur l'écran du robot sans défiler.
 */
class AdbWifiScreen(a: MainActivity) : Screen(a) {
    override val title = tr("ADB par Wi-Fi")
    private lateinit var row: LinearLayout
    private lateinit var sw: FrameLayout
    private lateinit var knob: View
    private lateinit var state: TextView
    private lateinit var error: TextView
    private lateinit var addrLabel: TextView
    private lateinit var addrHint: TextView
    private lateinit var addr: TextView
    private lateinit var focus: KnobFocus
    private val follow: () -> Unit = { render() }
    /** Le Wi-Fi change (coupé, autre réseau) : l'adresse affichée suit. */
    private var network: BroadcastReceiver? = null

    override fun build(): View {
        val watch = TouchWatch(c) { focus.hide() }
        val root = Ui.vertical(c)
        root.setPadding(Ui.u(24), Ui.u(6), Ui.u(24), Ui.u(20))
        val card = Ui.card(c, 24f)
        card.setPadding(Ui.u(24), Ui.u(18), Ui.u(24), Ui.u(18))

        // L'interrupteur : son état suit celui d'adbd, jamais l'inverse (une commande refusée ne le laisse pas basculé).
        row = Ui.horizontal(c)
        row.minimumHeight = Ui.u(60)
        val names = Ui.vertical(c)
        names.addView(Ui.text(c, tr("Activer ADB par Wi-Fi"), 20f, Ui.TEXT, Ui.MEDIUM))
        state = Ui.text(c, "", 17f, Ui.TEXT2)
        names.addView(state, Ui.lp(t = 4))
        error = Ui.text(c, "", 16f, Ui.WARN).apply { setLineSpacing(0f, 1.15f) }
        names.addView(error, Ui.lp(t = 4))
        row.addView(names, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        sw = FrameLayout(c)
        knob = View(c)
        sw.addView(knob, Ui.flp(Ui.u(34), Ui.u(34), Gravity.CENTER_VERTICAL))
        sw.setPadding(Ui.u(5), 0, Ui.u(5), 0)
        val flip = { _: View -> toggle() }
        sw.setOnClickListener(flip)
        row.setOnClickListener(flip)
        row.addView(sw, LinearLayout.LayoutParams(Ui.u(76), Ui.u(44)).apply { leftMargin = Ui.u(14) })
        card.addView(row)

        card.addView(Ui.divider(c), LinearLayout.LayoutParams(Ui.MATCH, maxOf(1, Ui.u(1))).apply { topMargin = Ui.u(14); bottomMargin = Ui.u(14) })

        // L'adresse du robot : à gauche ce qu'elle est et la commande à taper, à droite l'adresse en grand.
        val where = Ui.horizontal(c)
        val words = Ui.vertical(c)
        addrLabel = Ui.text(c, "", 18f, Ui.TEXT)
        words.addView(addrLabel)
        addrHint = Ui.text(c, "", 16f, Ui.TEXT2).apply { setLineSpacing(0f, 1.15f) }
        words.addView(addrHint, Ui.lp(t = 6))
        where.addView(words, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = Ui.u(16) })
        addr = Ui.text(c, "", 30f, Ui.TEXT, Ui.MEDIUM).apply { typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) }
        where.addView(addr, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP))
        card.addView(where)
        root.addView(card, Ui.lp())

        root.addView(Ui.text(c, Ui.guillemets(tr("Coupé par défaut et après chaque redémarrage du robot. À activer seulement sur le Wi-Fi de la maison : un ordinateur dont la clé ADB est enregistrée peut tout faire sur le robot, et un ordinateur inconnu fait apparaître « Autoriser le débogage USB ? » sur l'écran. Refusez si ce n'est pas le vôtre.")),
            16f, Ui.TEXT2).apply { setLineSpacing(0f, 1.15f) }, Ui.lp(l = 8, t = 14, r = 8))

        focus = KnobFocus(watch, object : KnobFocus.Slots {
            override val size = 1
            override fun start() = 0
            override fun usable(i: Int) = sw.isEnabled
            override fun mark(i: Int, on: Boolean) = KnobFocus.frame(sw, on, 22f)
            override fun activate(i: Int) = toggle()
        })
        watch.addView(Ui.scroll(c, root), Ui.flp())
        return watch
    }

    override fun onShow() {
        AdbWifiJob.forget()
        AdbWifiJob.onChange = follow
        AdbWifiJob.refresh()
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = render()
        }
        @Suppress("DEPRECATION")
        a.registerReceiver(r, IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION))
        network = r
        render()
    }

    override fun onHide() {
        focus.hide()
        if (AdbWifiJob.onChange === follow) AdbWifiJob.onChange = null
        network?.let { try { a.unregisterReceiver(it) } catch (_: IllegalArgumentException) {} }
        network = null
    }

    override fun onKnob(delta: Int): Boolean {
        focus.turn(delta)
        return true
    }

    override fun onKnobPress(): Boolean {
        focus.press()
        return true
    }

    private fun toggle() {
        if (AdbWifiJob.running || AdbWifiJob.checking) return
        AdbWifiJob.set(!(AdbWifiJob.status?.enabled ?: false), a.app.log)
    }

    /** L'adresse IPv4 du robot sur le Wi-Fi de la maison, comme la voit le compagnon (les essais la remplacent). */
    private fun address(): String? {
        val comp = a.app.companion
        return if (comp != null) comp.addressProvider() else LanAddress.ipv4()
    }

    private fun render() {
        val job = AdbWifiJob
        val s = job.status
        val on = if (job.running) job.wanted else s?.enabled == true
        val port = s?.port ?: AdbWifi.DEFAULT_PORT
        paintSwitch(on, enabled = !job.running && !job.checking)
        when {
            job.running -> setState(if (job.wanted) tr("Activation en cours…") else tr("Désactivation en cours…"), Ui.ACCENT_INK)
            s == null -> setState(tr("Vérification…"), Ui.TEXT2)
            s.enabled -> setState(tr("Activé · port %d", port), Ui.OK)
            else -> setState(tr("Désactivé"), Ui.TEXT2)
        }
        val said = job.message.takeIf { job.failed }
        error.visibility = if (said != null) View.VISIBLE else View.GONE
        Ui.setText(error, said.orEmpty())

        val ip = address()
        if (ip == null) {
            Ui.setText(addrLabel, tr("Pas de Wi-Fi"))
            addrLabel.setTextColor(Ui.WARN)
            Ui.setText(addrHint, tr("Connectez le robot au Wi-Fi de la maison dans les Paramètres Android."))
            addrHint.typeface = Ui.REGULAR
            addr.visibility = View.GONE
        } else {
            Ui.setText(addrLabel, tr("Adresse du robot"))
            addrLabel.setTextColor(Ui.TEXT)
            Ui.setText(addrHint, "adb connect $ip:$port")
            addrHint.typeface = Typeface.MONOSPACE
            Ui.setText(addr, "$ip:$port")
            addr.setTextColor(if (s?.enabled == true && !job.running) Ui.OK else Ui.TEXT)
            addr.visibility = View.VISIBLE
        }
    }

    private fun setState(text: String, color: Int) {
        Ui.setText(state, text)
        state.setTextColor(color)
    }

    /** La piste et la pastille de [Ui.switchRow], réglées de l'extérieur ; grisées pendant une commande root. */
    private fun paintSwitch(on: Boolean, enabled: Boolean) {
        sw.background = Ui.round(if (on) Ui.ACCENT else Ui.SURFACE3, 22f, if (on) Ui.ACCENT else Ui.STROKE, 1f)
        knob.background = Ui.round(if (on) Ui.ON_ACCENT else Ui.TEXT2, 17f)
        val lp = knob.layoutParams as FrameLayout.LayoutParams
        val gravity = Gravity.CENTER_VERTICAL or (if (on) Gravity.END else Gravity.START)
        if (lp.gravity != gravity) {
            lp.gravity = gravity
            knob.requestLayout()
        }
        sw.contentDescription = if (on) tr("Oui") else tr("Non")
        sw.alpha = if (enabled) 1f else 0.35f
        sw.isEnabled = enabled
        row.isEnabled = enabled
    }
}
