package dev.openradiotuner.radio

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import dev.openradiotuner.Diag
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.util.UUID
import kotlin.concurrent.thread

/** Il file delle preferite: il nostro (JSON, uguale su Windows), e gli elenchi degli altri lettori. Senza Android (test: RadioBackupTest). */
internal object BackupRules {
    const val MAX_BYTES = 2_000_000
    private const val MOST = 2000
    private val ID = Regex("[A-Za-z0-9-]{1,80}")

    class Content(val stations: List<Station>, val groups: List<Group> = emptyList())

    fun json(l: List<Station>, groups: List<Group>): String = JSONObject().put("app", "OpenRadioTuner").put("version", 1)
        .put("favorites", JSONArray(Station.write(l))).put("groups", Group.write(groups)).toString(1)

    /** M3U, per gli altri lettori. */
    fun m3u(l: List<Station>): String = l.joinToString("", "#EXTM3U\n") { s ->
        val logo = if (s.logo.isEmpty()) "" else " tvg-logo=\"${s.logo.replace("\"", "%22")}\""
        "#EXTINF:-1$logo,${line(s.name)}\n${line(s.url)}\n"
    }

    private fun line(s: String) = s.replace(Regex("[\\r\\n]+"), " ")

    /** Le stazioni di un file, di qualunque di questi formati; null se non e' uno di loro. */
    fun read(text: String): Content? {
        val t = text.removePrefix("\uFEFF").trim()
        return when {
            t.startsWith("[playlist]", true) -> Content(pls(t))
            t.startsWith("{") || t.startsWith("[") -> fromJson(t)
            t.contains("<opml", true) -> Content(opml(t))
            t.startsWith("<") -> null
            else -> Content(m3u(t))
        }?.let { c -> Content(c.stations.distinctBy { it.id }.take(MOST), c.groups) }?.takeIf { it.stations.isNotEmpty() }
    }

    private fun fromJson(t: String): Content? = runCatching {
        val root = if (t.startsWith("[")) JSONObject().put("favorites", JSONArray(t)) else JSONObject(t)
        val a = root.getJSONArray("favorites")
        Content((0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(Station::fromJson) }
            .filter { ID.matches(it.id) }.map { it.copy(name = name(it.name, it.url), logo = it.logo.takeIf(RadioRules::playable) ?: "") }, Group.read(root.optJSONArray("groups")))
    }.getOrNull()

    private fun m3u(t: String): List<Station> {
        var info = ""
        return t.lines().mapNotNull { raw ->
            val l = raw.trim()
            if (l.startsWith("#EXTINF", true)) { info = l; null }
            else if (l.startsWith("#") || l.isEmpty()) null
            else station(l, info.substringAfterLast("\",", info.substringAfter(',', "")).trim(), Regex("""tvg-logo="([^"]*)"""").find(info)?.groupValues?.get(1).orEmpty()).also { info = "" }
        }
    }

    private fun pls(t: String): List<Station> {
        val v = t.lines().mapNotNull { l -> l.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim().lowercase() to it[1].trim() } }.toMap()
        return v.keys.filter { it.startsWith("file") }.sortedBy { it.drop(4).toIntOrNull() ?: 0 }.mapNotNull { k -> station(v.getValue(k), v["title" + k.drop(4)].orEmpty(), "") }
    }

    private fun opml(t: String): List<Station> = Regex("""<outline\b[^>]*>""", RegexOption.IGNORE_CASE).findAll(t).mapNotNull { m ->
        fun at(n: String) = Regex("""\b$n\s*=\s*(?:"([^"]*)"|'([^']*)')""", RegexOption.IGNORE_CASE).find(m.value)?.let { it.groupValues[1] + it.groupValues[2] }.orEmpty()
            .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
        station(at("URL").ifEmpty { at("xmlUrl") }, at("text").ifEmpty { at("title") }, at("image"))
    }.toList()

    /** Da un elenco qualunque: l'id viene dall'indirizzo, cosi' riprendendo lo stesso file non si raddoppia. */
    private fun station(url: String, name: String, logo: String): Station? {
        if (!RadioRules.playable(url) || runCatching { URL(url).host }.getOrNull().isNullOrEmpty()) return null
        return Station(AddRules.MINE + UUID.nameUUIDFromBytes(url.toByteArray()), name(name, url), url,
            url.substringBefore('?').endsWith(".m3u8", true), logo.takeIf(RadioRules::playable) ?: "")
    }

    private fun name(n: String, url: String) = n.trim().replace(Regex("\\s+"), " ").take(100).ifEmpty { runCatching { URL(url).host }.getOrDefault(url) }

    /** Le preferite con in fondo quelle nuove: una gia' presente (stesso id o stesso indirizzo) resta com'e'. E i gruppi, coi loro id. */
    fun merge(have: List<Station>, groups: List<Group>, c: Content): Pair<List<Station>, List<Group>> {
        val ids = have.associateBy { it.id }
        val urls = have.associateBy { it.url }
        val same = c.stations.associate { it.id to (ids[it.id] ?: urls[it.url] ?: it).id }
        val new = c.stations.filter { it.id !in ids && it.url !in urls }.distinctBy { it.url }
        return have + new to Group.merge(groups, c.groups.map { g -> g.copy(ids = g.ids.mapNotNull(same::get).toSet()) })
    }
}

/** Salva e riprende le preferite, in un file scelto con la finestra di Android: nessun permesso. */
internal object RadioBackup {
    /** [done]: quante, null se non ci riesce. */
    fun write(c: Context, to: Uri, m3u: Boolean, done: (Int?) -> Unit) {
        val l = RadioPrefs.favorites(c)
        val text = if (m3u) BackupRules.m3u(l) else BackupRules.json(l, RadioGroups.all(c))
        work(done) { (c.contentResolver.openOutputStream(to, "wt") ?: error("non si apre")).use { it.write(text.toByteArray()) }; l.size }
    }

    /** [done]: quante nuove e quante c'erano gia'. */
    fun read(c: Context, from: Uri, done: (Pair<Int, Int>?) -> Unit) = work<BackupRules.Content>({ got ->
        done(got?.let {
            val have = RadioPrefs.favorites(c)
            val (all, groups) = BackupRules.merge(have, RadioGroups.all(c), it)
            RadioPrefs.replace(c, all)
            RadioGroups.save(c, groups)
            (all.size - have.size) to (it.stations.size - (all.size - have.size))
        })
    }) {
        val bytes = c.contentResolver.openInputStream(from)!!.use { i ->
            val out = java.io.ByteArrayOutputStream()
            val b = ByteArray(8192)
            while (true) { val n = i.read(b); if (n < 0) break; out.write(b, 0, n); require(out.size() <= BackupRules.MAX_BYTES) { "troppo grande" } }
            out.toByteArray()
        }
        BackupRules.read(String(bytes)) ?: error("formato non riconosciuto")
    }

    private fun <T : Any> work(done: (T?) -> Unit, block: () -> T) {
        thread(name = "radio-copia") {
            val r = runCatching(block).onFailure { Diag.error("copia delle preferite", it) }.getOrNull()
            Handler(Looper.getMainLooper()).post { done(r) }
        }
    }
}
