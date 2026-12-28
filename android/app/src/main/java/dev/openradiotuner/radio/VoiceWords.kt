package dev.openradiotuner.radio

import java.text.Normalizer

/** Minuscole, senza accenti, ß -> ss, apostrofi/trattini/punteggiatura come spazi. */
internal fun voiceWords(s: String): String =
    Normalizer.normalize(s.lowercase().replace("ß", "ss").replace("œ", "oe").replace("æ", "ae"), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}"), "")
        .replace(Regex("[^a-z0-9 ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

/** Quanto si somigliano due nomi: 1 uguali, 0 niente in comune. */
internal fun likeness(a: String, b: String): Double {
    val prev = IntArray(b.length + 1) { it }
    val cur = IntArray(b.length + 1)
    for (i in 1..a.length) {
        cur[0] = i
        for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
        }
        cur.copyInto(prev)
    }
    return 1.0 - prev[b.length].toDouble() / maxOf(a.length, b.length, 1)
}
