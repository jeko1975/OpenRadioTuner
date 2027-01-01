package dev.openradiotuner.radio

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat.MediaItem
import android.support.v4.media.MediaDescriptionCompat
import dev.openradiotuner.R

/** I nomi dei rami dell'elenco e le lettere, senza Android (test: BrowseTest). */
internal object BrowseRules {
    const val ROOT = "radio"
    const val FAVORITES = "fav"
    /** Un gruppo di preferite: "fav/Viaggio". */
    const val GROUP = "$FAVORITES/"
    const val COUNTRIES = "nazioni"
    const val SEARCH = "cerca"
    /** Un ramo passa intero da un'app all'altra, che ha un limite: oltre, in auto non si scorre comunque. */
    const val MOST = 300

    /** Un ramo di una nazione: [code] ("" = tutto il mondo), [part] pop, generi, tutte; [item] il genere o la lettera. */
    data class Node(val code: String, val part: String = "", val item: String = "") {
        override fun toString() = listOf("n", code.ifEmpty { "*" }, part, item).joinToString("/").trimEnd('/')

        companion object {
            fun of(id: String): Node? {
                val p = id.split('/')
                if (p.size < 2 || p[0] != "n") return null
                return Node(if (p[1] == "*") "" else p[1], p.getOrElse(2) { "" }, p.getOrElse(3) { "" })
            }
        }
    }

    /** Una stazione dentro un ramo: avanti e indietro girano li'. */
    fun play(node: String, id: String) = "$node|$id"
    fun split(id: String): Pair<String, String> = id.substringBeforeLast('|', "") to id.substringAfterLast('|')

    /** Sotto che lettera sta: "Radio Deejay" sotto la D, che se no meta' elenco sarebbe alla R. */
    fun letter(name: String): String {
        val n = RadioRules.plain(name)
        val c = (n.removePrefix("radio").ifEmpty { n }).firstOrNull() ?: return "#"
        return if (c in 'a'..'z') c.uppercase() else "#"
    }

    fun letters(list: List<Station>): Map<String, List<Station>> = list.groupBy { letter(it.name) }.toSortedMap()
        .mapValues { (_, l) -> l.sortedBy { RadioRules.plain(it.name).removePrefix("radio") } }
}

/**
 * Cio' che si sfoglia in Android Auto: quattro schede (preferite, popolari, categorie, e tutte in ordine alfabetico o, se le
 * nazioni sono piu' d'una, le nazioni) con sotto le stazioni e i loro loghi ([LogoProvider]). Si usa dal thread principale.
 */
internal object Browse {
    private const val POPULAR = "pop"
    private const val GENRES = "generi"
    private const val ALL = "tutte"
    /** Gli id gia' dati, per i loghi chiesti dopo. */
    private val given = object : LinkedHashMap<String, Station>(256, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Station>) = size > 3000
    }
    private var found: List<Station> = emptyList()

    fun known(id: String): Station? = synchronized(given) { given[id] }

    /** Loghi a griglia, cartelle a elenco; e la lente per cercare. */
    fun hints() = Bundle().apply {
        putBoolean("android.media.browse.SEARCH_SUPPORTED", true)
        putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true)
        putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 2)
        putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 1)
    }

    fun children(c: Context, id: String, done: (List<MediaItem>) -> Unit) {
        when (id) {
            BrowseRules.ROOT -> done(root(c))
            BrowseRules.FAVORITES -> done(RadioGroups.all(c).map { folder(BrowseRules.GROUP + it.name, it.name) } + RadioPrefs.favorites(c).take(BrowseRules.MOST).map { station(c, id, it) })
            BrowseRules.COUNTRIES -> done(RadioPrefs.countries(c).map { folder(BrowseRules.Node(it).toString(), RadioPrefs.countryName(it)) })
            else -> {
                val n = BrowseRules.Node.of(id)
                if (n != null && n.part.isEmpty()) return done(listOf(
                    folder(n.copy(part = POPULAR).toString(), c.getString(R.string.radio_popular), "ic_trending"),
                    folder(n.copy(part = GENRES).toString(), c.getString(R.string.radio_genres), "ic_category"),
                    folder(n.copy(part = ALL).toString(), c.getString(R.string.radio_all), "ic_list")))
                if (n == null || !(n.part == GENRES || n.part == ALL) || n.item.isNotEmpty())
                    return stations(c, id) { l -> done(l.take(BrowseRules.MOST).map { station(c, id, it) }) }
                RadioDirectory.lists(c, n.code) { l ->
                    val sizes = if (l == null) emptyList() else if (n.part == GENRES) l.byGenre.map { (g, s) -> Triple(g.name, c.getString(g.label), s.size) }
                        else BrowseRules.letters(l.all).map { (k, s) -> Triple(k, k, s.size) }
                    done(sizes.map { (key, name, size) -> folder(n.copy(item = key).toString(), name, sub = c.getString(R.string.radio_count, size)) })
                }
            }
        }
    }

    private fun root(c: Context): List<MediaItem> {
        val here = BrowseRules.Node(RadioPrefs.country(c))
        val fav = folder(BrowseRules.FAVORITES, c.getString(R.string.radio_favorites), "ic_star")
        val pop = folder(here.copy(part = POPULAR).toString(), c.getString(R.string.radio_popular), "ic_trending")
        return (if (RadioPrefs.favorites(c).isEmpty()) listOf(pop, fav) else listOf(fav, pop)) + // senza preferite si comincia da qualcosa
            folder(here.copy(part = GENRES).toString(), c.getString(R.string.radio_genres), "ic_category") +
            if (RadioPrefs.countries(c).size > 1) folder(BrowseRules.COUNTRIES, c.getString(R.string.radio_country), "ic_public")
            else folder(here.copy(part = ALL).toString(), c.getString(R.string.radio_all), "ic_list")
    }

    /** Le stazioni di un ramo, vuoto se non si riesce. */
    private fun stations(c: Context, id: String, done: (List<Station>) -> Unit) {
        if (id == BrowseRules.FAVORITES) return done(RadioPrefs.favorites(c))
        if (id.startsWith(BrowseRules.GROUP)) return done(RadioGroups.stations(c, id.removePrefix(BrowseRules.GROUP)))
        if (id == BrowseRules.SEARCH) return done(found)
        val n = BrowseRules.Node.of(id) ?: return done(emptyList())
        RadioDirectory.lists(c, n.code) { l ->
            done(if (l == null) emptyList() else when (n.part) {
                POPULAR -> l.popular
                GENRES -> l.byGenre.entries.firstOrNull { it.key.name == n.item }?.value.orEmpty()
                ALL -> BrowseRules.letters(l.all)[n.item].orEmpty()
                else -> emptyList()
            })
        }
    }

    /** Toccata una stazione: lei, l'elenco in cui sta e, se e' un gruppo di preferite, quale. */
    fun find(c: Context, mediaId: String, done: (Station, List<Station>, String?) -> Unit) {
        val (node, id) = BrowseRules.split(mediaId)
        stations(c, node) { l ->
            val list = l.take(BrowseRules.MOST)
            val s = list.firstOrNull { it.id == id } ?: known(id)
            if (s != null) done(s, list, node.takeIf { it.startsWith(BrowseRules.GROUP) }?.removePrefix(BrowseRules.GROUP)) else dev.openradiotuner.Diag.log("Radio: $mediaId non c'e' piu'")
        }
    }

    fun search(c: Context, text: String, done: (List<MediaItem>) -> Unit) = RadioDirectory.search(c, RadioPrefs.countries(c), text) { l ->
        found = l.orEmpty().take(50)
        done(found.map { station(c, BrowseRules.SEARCH, it) })
    }

    private fun folder(id: String, title: String, icon: String? = null, sub: String? = null) = MediaItem(MediaDescriptionCompat.Builder().setMediaId(id).setTitle(title)
        .setSubtitle(sub).setIconUri(icon?.let { Uri.parse("android.resource://dev.openradiotuner/drawable/$it") }).build(), MediaItem.FLAG_BROWSABLE)

    private fun station(c: Context, node: String, s: Station): MediaItem {
        synchronized(given) { given[s.id] = s }
        val mute = RadioHealth.mutedAt(s)?.let { c.getString(R.string.radio_mute_since, RadioHealth.day(c, it)) }
        return MediaItem(MediaDescriptionCompat.Builder().setMediaId(BrowseRules.play(node, s.id)).setTitle(s.name)
            .setSubtitle(mute ?: s.place.ifEmpty { s.quality }).setIconUri(LogoProvider.uri(s.id)).build(), MediaItem.FLAG_PLAYABLE)
    }
}
