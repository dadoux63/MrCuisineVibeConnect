package app.toque.ui.screens

import android.text.InputType
import android.util.TypedValue
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.toque.core.i18n.tr
import app.toque.ui.Icon
import app.toque.ui.MainActivity
import app.toque.ui.Screen
import app.toque.ui.Ui

/** Link this robot to a Tandoor Recipes server: its address and an API token created in Tandoor (Settings › API). */
class TandoorLinkScreen(a: MainActivity) : Screen(a) {
    override val title = "Tandoor"
    private lateinit var scroll: ScrollView
    private lateinit var col: LinearLayout
    private lateinit var intro: TextView
    private lateinit var urlLabel: TextView
    private lateinit var url: EditText
    private lateinit var token: EditText
    private lateinit var linkBtn: View
    private lateinit var msg: TextView
    private var working = false

    override fun build(): View {
        col = Ui.vertical(c)
        col.setPadding(Ui.u(24), Ui.u(6), Ui.u(24), Ui.u(24))
        intro = Ui.text(c, tr("Toutes les recettes de votre serveur Tandoor arrivent sur le robot, en lecture seule. Le robot et le serveur doivent être sur le même réseau, ou le serveur joignable depuis Internet."),
            17f, Ui.TEXT2).apply { setLineSpacing(0f, 1.15f) }
        col.addView(intro, Ui.lp(b = 12))
        urlLabel = Ui.text(c, tr("Adresse du serveur"), 18f, Ui.TEXT, Ui.MEDIUM)
        col.addView(urlLabel)
        url = field(a.prefs.tandoorUrl, "https://ricette.maison.lan", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI).apply {
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_NEXT
            setOnFocusChangeListener { _, has -> if (has && a.keyboardHeight > 0) Ui.revealInScroll(scroll, urlLabel, this) }
        }
        col.addView(url, Ui.lp(Ui.MATCH, Ui.u(54), t = 8, b = 14))

        val card = Ui.card(c, 24f)
        col.addView(card, Ui.lp())
        card.addView(Ui.text(c, tr("Avec un jeton d'API"), 21f, Ui.TEXT, Ui.MEDIUM))
        card.addView(Ui.text(c, tr("Dans Tandoor : Paramètres › API › Nouveau jeton, avec la portée « read ». Le jeton reste sur le robot."),
            16f, Ui.TEXT2).apply { setLineSpacing(0f, 1.15f) }, Ui.lp(t = 8))
        token = field("", tr("Jeton"), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD).apply {
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_GO
            setOnEditorActionListener { _, _, _ -> link(); true }
            setOnFocusChangeListener { _, has -> if (has && a.keyboardHeight > 0) Ui.revealInScroll(scroll, this, linkBtn) }
        }
        card.addView(token, Ui.lp(Ui.MATCH, Ui.u(54), t = 12))
        linkBtn = Ui.button(c, tr("Relier"), Ui.Style.PRIMARY, Icon.Kind.LINK, height = 54) { link() }
        card.addView(linkBtn, Ui.lp(Ui.WRAP, Ui.WRAP, t = 10))
        msg = Ui.text(c, "", 16f, Ui.WARN).apply { visibility = View.GONE }
        card.addView(msg, Ui.lp(t = 10))
        scroll = Ui.scroll(c, col).apply { isVerticalScrollBarEnabled = true }
        return scroll
    }

    override fun onKeyboard(visible: Boolean) {
        intro.visibility = if (visible) View.GONE else View.VISIBLE
        col.setPadding(Ui.u(24), Ui.u(if (visible) 4 else 6), Ui.u(24), Ui.u(if (visible) 8 else 24))
        if (!visible) return
        when {
            token.hasFocus() -> Ui.revealInScroll(scroll, token, linkBtn)
            url.hasFocus() -> Ui.revealInScroll(scroll, urlLabel, url)
        }
    }

    private fun field(value: String, hint: String, type: Int) = EditText(c).apply {
        setText(value)
        this.hint = hint
        setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.uf(19f))
        setTextColor(Ui.TEXT)
        setHintTextColor(Ui.TEXT3)
        setSingleLine()
        inputType = type
        typeface = Ui.REGULAR
        background = Ui.round(Ui.SURFACE2, 16f, Ui.STROKE, 1f)
        setPadding(Ui.u(14), 0, Ui.u(14), 0)
    }

    private fun show(message: String) {
        msg.text = message
        msg.visibility = View.VISIBLE
    }

    private fun link() {
        if (working) return
        val u = url.text.toString().trim()
        if (u.isEmpty()) { show(tr("Tapez l'adresse du serveur.")); a.showKeyboard(url) { Ui.revealInScroll(scroll, urlLabel, url) }; return }
        a.hideKeyboard()
        val t = token.text.toString().trim()
        if (t.isEmpty()) { show(tr("Collez le jeton créé dans Tandoor.")); return }
        working = true
        Ui.setButtonEnabled(linkBtn, false)
        msg.visibility = View.GONE
        a.app.tandoor.link(u, t) { error ->
            working = false
            Ui.setButtonEnabled(linkBtn, true)
            if (error != null) { show(error); return@link }
            token.setText("")
            a.toast(tr("Serveur Tandoor relié : réception des recettes…"), Ui.OK)
            a.back()
        }
    }

    override fun onHide() {
        // The token does not stay in the screen once left.
        if (::token.isInitialized) token.setText("")
    }
}
