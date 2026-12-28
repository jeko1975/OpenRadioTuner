package dev.openradiotuner.ui

import android.app.Activity
import android.app.SearchManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import dev.openradiotuner.R
import dev.openradiotuner.radio.Genre
import dev.openradiotuner.radio.Radio
import dev.openradiotuner.radio.RadioCheck
import dev.openradiotuner.radio.RadioDirectory
import dev.openradiotuner.radio.RadioHealth
import dev.openradiotuner.radio.RadioPrefs
import dev.openradiotuner.radio.RadioShift
import dev.openradiotuner.radio.Station
import dev.openradiotuner.radio.StationList

/**
 * La pagina della radio via internet: a sinistra (in alto dove e' stretto) quella che suona coi comandi, accanto l'elenco:
 * con piu' nazioni la fila per passare dall'una all'altra, poi preferite, popolari, una scheda per categoria ([Genre]), tutte in ordine alfabetico, ricerca. Il paese si cambia da qui o dalle impostazioni ([RadioPrefs]).
 * Uscendo la radio continua. In auto non c'e': li' si sfoglia dall'app di musica di Android Auto ([dev.openradiotuner.radio.Browse]).
 */
class TunerActivity : Activity() {

    /** Una scheda: quelle fisse o una categoria. */
    private data class Tab(val label: Int, val genre: Genre? = null)

    private val density get() = resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var root: FrameLayout
    private val art by lazy { StationArt(this) }
    private val name by lazy { TextView(this).apply { RadioUi.line(this, 19f, Color.WHITE, true); maxLines = 2 } }
    private val song by lazy { TextView(this).apply { RadioUi.line(this, 15f, 0xFFC8D0DA.toInt()); maxLines = 2 } }
    private lateinit var play: ImageView
    private lateinit var rewind: ImageView
    private lateinit var toLive: TextView
    /** Con «Pausa e torna indietro» acceso ci sono due tasti in piu': cambiandolo si rifa' la pagina. */
    private var shifts = false
    /** Lo stile di adesso e il suo disegno: cambiandolo si rifa' la pagina. */
    private var style = RadioStyle.all.first()
    private lateinit var fx: RadioFxView
    private val chips = LinkedHashMap<Tab, TextView>()
    private lateinit var tabs: LinearLayout
    private lateinit var search: ImageView
    private lateinit var country: TextView
    /** Ricerca e categorie, e sopra, con piu' di una nazione, le nazioni. */
    private lateinit var genreRow: LinearLayout
    private lateinit var nationRow: LinearLayout
    private lateinit var nations: LinearLayout
    private val flags = LinkedHashMap<String, TextView>()
    private lateinit var field: EditText
    private lateinit var list: ListView
    private lateinit var note: TextView

    private var tab = POPULAR
    /** L'elenco del paese [countryShown], gia' diviso; null finche' non arriva. */
    private var lists: StationList? = null
    private var shown: List<Station> = emptyList()
    /** La richiesta in corso: una risposta arrivata tardi non copre quella dopo. */
    private var asked = 0
    private var countryShown = ""
    private var wide: Boolean? = null
    private val changed: () -> Unit = { refresh() }
    private val typed = Runnable { load() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = FrameLayout(this).apply {
            setBackgroundColor(0xFF0B0E12.toInt())
            isFocusableInTouchMode = true // la tastiera non si apre da sola
            addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or_, ob -> if (r - l != or_ - ol || b - t != ob - ot) post { build() } }
        }
        setContentView(root)
        // Il sistema disegna sotto le barre (Android 15): la pagina sta fra le barre, la fotocamera e la tastiera.
        root.setOnApplyWindowInsetsListener { v, i ->
            if (android.os.Build.VERSION.SDK_INT >= 30) i.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout() or android.view.WindowInsets.Type.ime())
                .let { v.setPadding(it.left, it.top, it.right, it.bottom) }
            else @Suppress("DEPRECATION") v.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom)
            i
        }
        tab = if (RadioPrefs.favorites(this).isEmpty()) POPULAR else FAVORITES
        if (savedInstanceState == null) asked(intent)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); asked(intent) }

    /** «Metti Radio Deejay su OpenRadioTuner», dall'assistente. */
    private fun asked(i: Intent?) { if (i?.action == MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) Radio.playNamed(i.getStringExtra(SearchManager.QUERY).orEmpty()) }

    override fun onStart() {
        super.onStart()
        Radio.addListener(changed)
        if (wide != null) { lists = null; refresh(); load() } // dalla cache, o di nuovo se e' vecchio
    }

    override fun onStop() {
        Radio.removeListener(changed)
        super.onStop()
    }

    // ---- costruzione ----

    private fun build() {
        if (root.width == 0) return
        val w = root.width / density
        val now = w >= WIDE_DP && w > root.height / density
        if (now == wide) return
        wide = now
        style = RadioStyle.get(this)
        fx = RadioFxView(this, style)
        play = RadioUi.button(this, R.drawable.ic_radio_play, R.string.radio_play, true, style.accent) { Radio.toggle() }
        shifts = RadioShift.enabled(this)
        rewind = RadioUi.button(this, R.drawable.ic_radio_back30, R.string.radio_back30) { Radio.rewind() }
        toLive = RadioUi.live(this, getString(R.string.radio_live), 15f) { Radio.goLive() }
        val text = if (::field.isInitialized) field.text.toString() else ""
        for (v in listOf(art, name, song)) (v.parent as? ViewGroup)?.removeView(v)
        root.removeAllViews()
        root.addView(LinearLayout(this).apply {
            orientation = if (now) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), 0)
            if (now) addView(playerTall(), LinearLayout.LayoutParams(dp((w * 0.32f).toInt().coerceIn(190, 300)), MATCH).apply { marginEnd = dp(14); bottomMargin = dp(10) })
            else addView(playerFlat(), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) })
            addView(stations(text), if (now) LinearLayout.LayoutParams(0, MATCH, 1f) else LinearLayout.LayoutParams(MATCH, 0, 1f))
        }, FrameLayout.LayoutParams(MATCH, MATCH))
        refresh()
        load()
    }

    private fun panel() = LinearLayout(this).apply {
        background = if (style.id == "classic") GradientDrawable().apply { setColor(style.back); cornerRadius = dp(18).toFloat() }
            else RadioUi.back(context, style)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        if (style.spreads) { clipChildren = false; clipToPadding = false }
    }

    /** [side] in dp: larghi uguale quanto lo spazio (0) o quadrati di quella misura. [row]: con indietro e diretta, se ci sono. */
    private fun controls(side: Int = 0, row: Boolean = false) = LinearLayout(this).apply {
        gravity = Gravity.CENTER
        fun add(v: View) = addView(v, (if (side == 0) LinearLayout.LayoutParams(0, dp(48), 1f) else LinearLayout.LayoutParams(dp(side), dp(side)))
            .apply { marginStart = dp(3); marginEnd = dp(3) })
        add(RadioUi.button(context, R.drawable.ic_radio_previous, R.string.radio_previous) { Radio.step(-1) })
        add(play)
        add(RadioUi.button(context, R.drawable.ic_radio_next, R.string.radio_next) { Radio.step(1) })
        if (shifts && row) { add(rewind); addView(toLive, LinearLayout.LayoutParams(0, dp(if (side == 0) 48 else side), 1.9f).apply { marginStart = dp(3); marginEnd = dp(3) }) }
    }

    /** Dove i comandi sono stretti, indietro e diretta hanno la loro riga. */
    private fun shiftRow() = LinearLayout(this).apply {
        for ((v, much) in listOf(rewind to 1f, toLive to 2f)) addView(v, LinearLayout.LayoutParams(0, dp(44), much).apply { marginStart = dp(3); marginEnd = dp(3) })
    }

    private fun playerTall() = panel().apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        val side = minOf((root.height / density - if (shifts) 242 else 190).toInt(), 150).coerceAtLeast(56)
        addView(fx, LinearLayout.LayoutParams(MATCH, dp(side)))
        if (style.logo) {
            name.gravity = Gravity.CENTER
            song.gravity = Gravity.CENTER
            addView(name, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) })
            addView(song, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(2) })
        } else addView(titled(44), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) })
        addView(controls(), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(if (shifts) 10 else 12) })
        if (shifts) addView(shiftRow(), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
    }

    /** Logo piccolo, nome e brano su una riga. */
    private fun titled(side: Int) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        name.gravity = Gravity.START
        song.gravity = Gravity.START
        addView(art, LinearLayout.LayoutParams(dp(side), dp(side)))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
            addView(name)
            addView(song)
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
    }

    private fun playerFlat() = panel().apply {
        orientation = LinearLayout.VERTICAL
        // Mezzo schermo dell'auto e' basso: tutto su una riga, il resto serve all'elenco.
        val low = root.height / density < 500
        val classic = style.id == "classic"
        if (!low && !classic) addView(fx, LinearLayout.LayoutParams(MATCH, dp(120)).apply { bottomMargin = dp(10) })
        addView(titled(52).apply {
            // Mezzo schermo: il disegno al posto del logo, che si vede gia' nell'elenco; il resto e' per il nome.
            if (low && !classic) { removeView(art); addView(fx, 0, LinearLayout.LayoutParams(dp(if (root.width / density < 480) 70 else 110), dp(52))) }
            if (low && !shifts) addView(controls(44))
        })
        // Coi tasti in piu' i comandi hanno la loro riga, e nome e brano tutta la larghezza.
        if (!low || shifts) addView(controls(row = true), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
    }

    private fun stations(text: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        fun chip(label: String, onClick: () -> Unit) = TextView(context).apply {
            RadioUi.line(this, 15f, Color.WHITE)
            this.text = label
            gravity = Gravity.CENTER
            minWidth = dp(48)
            setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener { onClick() }
        }
        // Impostazioni, ricerca e paese restano fermi a sinistra, le schede scorrono.
        search = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageResource(R.drawable.ic_search)
            contentDescription = getString(R.string.radio_search)
            setOnClickListener { choose(SEARCH) }
        }
        row.addView(ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageResource(R.drawable.ic_settings)
            contentDescription = getString(R.string.radio_settings)
            background = chipShape(0xFF1C222B.toInt())
            setOnClickListener { SettingsUi.open(this@TunerActivity) { lists = null; load() } }
        }, LinearLayout.LayoutParams(dp(46), dp(42)).apply { marginEnd = dp(6) })
        row.addView(search, LinearLayout.LayoutParams(dp(46), dp(42)).apply { marginEnd = dp(6) })
        genreRow = row
        country = chip("") { SettingsUi.chooseCountries(this@TunerActivity) { lists = null; load() } }
        country.background = chipShape(0xFF1C222B.toInt())
        fun strip() = LinearLayout(context).apply { setPadding(0, 0, dp(12), 0) }
        fun scroll(inside: View) = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(24))
            addView(inside)
        }
        tabs = strip()
        nations = strip()
        nationRow = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            addView(scroll(nations), LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        flags.clear()
        addView(nationRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(6) })
        row.addView(country, LinearLayout.LayoutParams(WRAP, dp(42)).apply { marginEnd = dp(6) })
        row.addView(scroll(tabs), LinearLayout.LayoutParams(0, WRAP, 1f))
        newFlag = { label, c -> chip(label) { RadioPrefs.show(this@TunerActivity, c); load() } }
        newChip = { label, t -> chip(label) { choose(t) } }
        fillTabs()
        addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) })
        field = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setSingleLine()
            setText(text)
            textSize = 17f
            setTextColor(Color.WHITE)
            setHintTextColor(RadioUi.MUTED)
            background = GradientDrawable().apply { setColor(0xFF1C222B.toInt()); cornerRadius = dp(14).toFloat() }
            setPadding(dp(14), 0, dp(14), 0)
            setOnEditorActionListener { v, _, _ -> hideKeyboard(v); load(); true }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: Editable?) { handler.removeCallbacks(typed); handler.postDelayed(typed, 350) }
            })
        }
        addView(field, LinearLayout.LayoutParams(MATCH, dp(48)).apply { bottomMargin = dp(6) })
        note = TextView(context).apply {
            textSize = 16f
            setTextColor(RadioUi.MUTED)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(24), dp(16), dp(24))
        }
        addView(note, LinearLayout.LayoutParams(MATCH, WRAP))
        list = ListView(context).apply {
            divider = ColorDrawable(0x14FFFFFF)
            dividerHeight = maxOf(1, dp(1))
            clipToPadding = false
            setPadding(0, 0, 0, dp(10))
            adapter = this@TunerActivity.adapter
            setOnItemClickListener { _, _, i, _ -> shown.getOrNull(i)?.let { hideKeyboard(this); Radio.play(it, shown) } }
        }
        addView(list, LinearLayout.LayoutParams(MATCH, 0, 1f))
    }

    private var newFlag: (String, String) -> TextView = { _, _ -> TextView(this) }
    private var newChip: (String, Tab) -> TextView = { _, _ -> TextView(this) }

    /** Con piu' di una nazione, la fila sopra: ognuna ha le sue categorie. Con una sola resta il codice accanto alla ricerca. */
    private fun fillNations() {
        val codes = RadioPrefs.countries(this)
        val many = codes.size > 1
        nationRow.visibility = if (many) View.VISIBLE else View.GONE
        val home = if (many) nationRow else genreRow
        if (country.parent !== home) {
            (country.parent as? ViewGroup)?.removeView(country)
            home.addView(country, if (many) 0 else 2)
        }
        if (codes != flags.keys.toList()) {
            flags.clear()
            nations.removeAllViews()
            for (c in codes) newFlag(listOf(RadioUi.flag(c), RadioPrefs.countryName(c)).filter { it.isNotEmpty() }.joinToString(" "), c).let {
                flags[c] = it
                nations.addView(it, LinearLayout.LayoutParams(WRAP, dp(42)).apply { marginEnd = dp(6) })
            }
        }
        for ((c, v) in flags) {
            v.background = chipShape(if (c == countryShown) 0xFFE6EBF2.toInt() else 0xFF1C222B.toInt())
            v.setTextColor(if (c == countryShown) INK else Color.WHITE)
        }
        flags[countryShown]?.let { c -> c.post { c.requestRectangleOnScreen(android.graphics.Rect(-dp(40), 0, c.width + dp(40), c.height)) } }
    }

    /** Le schede fisse e, con l'elenco, le categorie che hanno qualcosa. */
    private fun fillTabs() {
        val wanted = listOf(FAVORITES, POPULAR) + lists?.byGenre?.keys.orEmpty().map { Tab(it.label, it) } + ALL +
            listOf(MUTE).filter { lists?.all?.any(RadioHealth::muted) == true }
        if (tabs.childCount > 0 && wanted == chips.keys.toList()) return
        chips.clear()
        tabs.removeAllViews()
        for (t in wanted) newChip(getString(t.label), t).let {
            chips[t] = it
            tabs.addView(it, LinearLayout.LayoutParams(WRAP, dp(42)).apply { marginEnd = dp(6) })
        }
    }

    private fun paintTabs() {
        for ((t, c) in chips) {
            c.background = chipShape(if (t == tab) style.accent else 0xFF262E39.toInt())
            c.setTextColor(if (t == tab) INK else Color.WHITE)
        }
        search.background = chipShape(if (tab == SEARCH) style.accent else 0xFF262E39.toInt())
        search.setColorFilter(if (tab == SEARCH) INK else Color.WHITE)
        chips[tab]?.let { c -> c.post { c.requestRectangleOnScreen(android.graphics.Rect(-dp(40), 0, c.width + dp(40), c.height)) } }
    }

    private fun chipShape(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(21).toFloat() }

    // ---- contenuto ----

    private fun choose(t: Tab) {
        tab = t
        shown = emptyList()
        load()
        if (t == SEARCH) {
            field.requestFocus()
            getSystemService(InputMethodManager::class.java).showSoftInput(field, 0)
        } else hideKeyboard(field)
    }

    private fun hideKeyboard(v: View) {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(v.windowToken, 0)
        root.requestFocus()
    }

    private fun load() {
        if (wide == null) return
        val code = RadioPrefs.country(this)
        if (code != countryShown) { lists = null; shown = emptyList() }
        countryShown = code
        fillNations()
        paintCountry()
        country.contentDescription = RadioPrefs.countryName(code)
        field.visibility = if (tab == SEARCH) View.VISIBLE else View.GONE
        val n = ++asked
        lists?.let { fill(it, n); return }
        paintTabs()
        if (tab == FAVORITES) favorites() else if (shown.isEmpty()) show(emptyList(), R.string.radio_loading)
        RadioDirectory.lists(this, code) { l ->
            if (n != asked || isDestroyed) return@lists
            lists = l
            if (l != null) fill(l, n) else if (tab != FAVORITES) show(emptyList(), R.string.radio_no_list)
        }
    }

    private fun paintCountry() { country.text = (if (flags.size > 1) "" else countryShown).ifEmpty { "\uD83C\uDF10" } + (if (RadioCheck.running) " ${RadioCheck.percent}%" else if (RadioDirectory.downloading) " \u21BB" else "") }

    private fun favorites() = RadioPrefs.favorites(this).let { show(it, if (it.isEmpty()) R.string.radio_no_favorites else null) }

    private fun fill(l: StationList, n: Int) {
        // Cambiando paese la categoria puo' non esserci piu'.
        if (tab.genre != null && tab.genre !in l.byGenre || tab == MUTE && l.all.none(RadioHealth::muted)) tab = POPULAR
        fillTabs()
        paintTabs()
        field.hint = getString(R.string.radio_search_hint, l.all.size)
        val text = field.text.toString().trim()
        when {
            tab == FAVORITES -> favorites()
            tab == POPULAR -> show(l.popular, null)
            tab == ALL -> show(l.byName, null)
            tab == MUTE -> show(l.all.filter(RadioHealth::muted), null)
            tab.genre != null -> show(l.byGenre[tab.genre].orEmpty(), null)
            text.isEmpty() -> show(l.all, null)
            else -> RadioDirectory.search(this, RadioPrefs.countries(this), text) { found ->
                if (n == asked && !isDestroyed) show(found.orEmpty(),
                    if (found == null) R.string.radio_no_list else if (found.isEmpty()) R.string.radio_none else null)
            }
        }
    }

    private fun show(l: List<Station>, message: Int?) {
        val top = l.firstOrNull()?.id != shown.firstOrNull()?.id
        shown = l
        note.visibility = if (message == null) View.GONE else View.VISIBLE
        message?.let { note.setText(it) }
        note.setOnClickListener(if (message == R.string.radio_no_list) View.OnClickListener { load() } else null)
        note.isClickable = message == R.string.radio_no_list
        list.visibility = if (message == null) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
        if (top) list.setSelection(0)
    }

    /** La radio, i preferiti o il paese sono cambiati. */
    private fun refresh() {
        if (wide == null) return
        if (RadioStyle.get(this).id != style.id || RadioShift.enabled(this) != shifts) { wide = null; return build() }
        val s = Radio.station ?: RadioPrefs.last(this)
        art.set(s)
        fx.set(s, Radio.state == Radio.State.PLAYING, if (s == null) "" else RadioUi.status(this))
        name.text = s?.name ?: getString(R.string.app_name)
        song.text = if (s == null) getString(R.string.radio_pick) else RadioUi.status(this)
        song.setTextColor(if (Radio.state == Radio.State.FAILED) 0xFFFFC45C.toInt() else 0xFFC8D0DA.toInt())
        RadioUi.playing(play)
        rewind.isEnabled = Radio.canRewind
        rewind.alpha = if (Radio.canRewind) 1f else 0.4f
        RadioUi.live(toLive, Radio.lag() > 0, style.accent)
        paintCountry()
        if (tab == FAVORITES || countryShown != RadioPrefs.country(this) || flags.keys.toList() != RadioPrefs.countries(this)) load() else { fillTabs(); paintTabs(); adapter.notifyDataSetChanged() }
    }

    private inner class Row {
        val art = StationArt(this@TunerActivity)
        val name = TextView(this@TunerActivity).apply { RadioUi.line(this, 17f, Color.WHITE) }
        val sub = TextView(this@TunerActivity).apply { RadioUi.line(this, 13f, RadioUi.MUTED) }
        val star = ImageView(this@TunerActivity).apply { scaleType = ImageView.ScaleType.CENTER; contentDescription = getString(R.string.radio_star) }
        val view = LinearLayout(this@TunerActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(62)
            // Senza, la stella si prenderebbe il tocco su tutta la riga.
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            addView(art, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginStart = dp(4) })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(name)
                addView(sub)
            }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) })
            addView(star, LinearLayout.LayoutParams(dp(60), dp(60)))
        }
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(i: Int) = shown[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup?): View {
            val row = old?.tag as? Row ?: Row().also { it.view.tag = it }
            val s = shown[i]
            val now = Radio.station?.id == s.id && Radio.state != Radio.State.OFF
            row.art.set(s)
            row.name.text = s.name
            row.name.setTextColor(if (now) style.accent else Color.WHITE)
            row.name.typeface = if (now) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            // Fuori dal paese scelto si dice da dove viene.
            val from = s.country.takeIf { it.isNotEmpty() && it != countryShown }?.let { RadioPrefs.countryName(it) }
            // L'ultima volta non ha suonato: resta, spenta; toccandola si riprova.
            val mute = if (now) null else RadioHealth.mutedAt(s)
            for (v in listOf(row.art, row.name, row.sub)) v.alpha = if (mute == null) 1f else 0.45f
            row.sub.text = if (now) RadioUi.status(this@TunerActivity) else if (mute != null) getString(R.string.radio_mute_since, RadioHealth.day(this@TunerActivity, mute)) else listOfNotNull(from, s.place.ifEmpty { null }, s.quality.ifEmpty { null }).joinToString(" · ")
            val fav = RadioPrefs.isFavorite(this@TunerActivity, s)
            row.star.setImageResource(if (fav) R.drawable.ic_star else R.drawable.ic_star_border)
            row.star.setColorFilter(if (fav) style.accent else RadioUi.MUTED)
            row.star.setOnClickListener { RadioPrefs.toggleFavorite(this@TunerActivity, s) }
            return row.view
        }
    }

    companion object {
        /** Da questa larghezza i comandi stanno accanto all'elenco. */
        private const val WIDE_DP = 520
        private const val INK = 0xFF1A1016.toInt()
        private val FAVORITES = Tab(R.string.radio_favorites)
        private val POPULAR = Tab(R.string.radio_popular)
        private val ALL = Tab(R.string.radio_all)
        private val MUTE = Tab(R.string.radio_mute)
        private val SEARCH = Tab(R.string.radio_search)
        private const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
        private const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
    }
}
