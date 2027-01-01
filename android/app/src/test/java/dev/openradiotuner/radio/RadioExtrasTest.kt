package dev.openradiotuner.radio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime

/** Timer, sveglia, cronologia, gruppi, copia delle preferite, flussi dentro una pagina. */
class RadioExtrasTest {
    private fun s(id: String, url: String = "http://$id.it/") = Station(id, id.uppercase(), url)
    private fun at(t: String) = ZonedDateTime.parse("$t[Europe/Rome]")

    @Test fun timer() {
        assertEquals(listOf(0, 1, 1, 2, 30), listOf(0L, 1L, 60_000L, 60_001L, 1_800_000L).map(SleepRules::minutes))
        assertEquals(1f, SleepRules.volume(60_000), 0f)
        assertEquals(0.5f, SleepRules.volume(SleepRules.FADE_MS / 2), 0f)
        // Ci si sveglia al cambio del minuto e all'inizio della sfumata, mai dopo.
        assertEquals(60_000L, SleepRules.wait(1_800_000))
        assertEquals(45_000L, SleepRules.wait(60_000))
        assertEquals(250L, SleepRules.wait(SleepRules.FADE_MS))
    }

    @Test fun `quando suona la sveglia`() {
        val fri = at("2027-01-01T08:00:00+01:00") // venerdi'
        val a = Alarm(1, 7, 0, 0, s("a"))
        assertEquals("2027-01-02T07:00+01:00[Europe/Rome]", AlarmRules.next(AlarmRules.armed(a, fri), fri).toString())
        assertEquals("2027-01-01", AlarmRules.armed(a.copy(hour = 9), fri).date)
        assertNull("una volta sola, gia' suonata", AlarmRules.next(AlarmRules.armed(a, fri), at("2027-01-02T07:00:00+01:00")))
        val work = a.copy(days = 0b0011111)
        assertEquals("2027-01-04T07:00+01:00[Europe/Rome]", AlarmRules.next(work, fri).toString())
        assertEquals("2027-01-08T07:00+01:00[Europe/Rome]", AlarmRules.next(a.copy(days = 0b0010000), fri).toString())
        assertNull(AlarmRules.next(work.copy(on = false), fri))
        // Il 28 marzo le 2:30 non esistono: suona alle 3:30, non salta.
        assertEquals("2027-03-28T03:30+02:00[Europe/Rome]", AlarmRules.next(Alarm(2, 2, 30, 127, s("a")), at("2027-03-27T12:00:00+01:00")).toString())
        assertEquals(1, AlarmRules.next(listOf(Alarm(2, 7, 0, 127, s("b")).copy(hour = 9), work.copy(days = 127, hour = 8, minute = 30)), fri)?.first?.id)
        assertEquals(listOf(work), AlarmRules.read(AlarmRules.write(listOf(work))))
        assertEquals(emptyList<Alarm>(), AlarmRules.read("rotto"))
    }

    @Test fun cronologia() {
        assertEquals(listOf("b", "a", "c"), HistoryRules.stations(listOf(s("a"), s("b"), s("c")), s("b")).map { it.id })
        val one = HistoryRules.songs(emptyList(), Heard(1, "Radio Uno", "A - B"))
        assertEquals(one, HistoryRules.songs(one, Heard(2, "Radio Uno", "A - B")))
        assertEquals(one, HistoryRules.songs(one, Heard(2, "Radio Uno", "RADIO UNO")))
        assertEquals(2, HistoryRules.songs(one, Heard(2, "Radio Due", "A - B")).size)
        assertEquals(one, HistoryRules.read(HistoryRules.write(one)))
    }

    @Test fun `ordinare un gruppo non sposta le altre`() =
        assertEquals(listOf("c", "b", "a", "d"), Station.placed(listOf("a", "b", "c", "d").map(::s), listOf("c", "a", "tolta")).map { it.id })

    @Test fun `copia e ripresa`() {
        val have = listOf(s("a"), s("b"))
        val groups = listOf(Group("Viaggio", setOf("a")))
        val c = BackupRules.read(BackupRules.json(have, groups))!!
        assertEquals(have, c.stations)
        assertEquals(have to groups, BackupRules.merge(have, groups, c))
        // La stessa radio con un altro id: resta quella di qui, e il gruppo la segue.
        val (all, g) = BackupRules.merge(have, groups, BackupRules.Content(listOf(s("x", "http://b.it/"), s("n")), listOf(Group("Viaggio", setOf("x")), Group("Casa", setOf("n")))))
        assertEquals(listOf("a", "b", "n"), all.map { it.id })
        assertEquals(listOf(Group("Viaggio", setOf("a", "b")), Group("Casa", setOf("n"))), g)
        assertNull(BackupRules.read("""{"favorites":[{"id":"../x","name":"x","url":"http://x/"},{"id":"y","url":"file:///x"}]}"""))
    }

    @Test fun `elenchi di altri lettori`() {
        fun names(t: String) = BackupRules.read(t)?.stations?.map { it.name to it.url }
        assertEquals(listOf("Uno, due" to "http://a/1"), names("#EXTM3U\n#EXTINF:-1 tvg-logo=\"http://l/x,y.png\",Uno, due\nhttp://a/1\nfile:///c"))
        assertEquals(listOf("A" to "http://a/1", "b.it" to "https://b.it/2"), names("[playlist]\nFile1=http://a/1\nTitle1=A\nFile2=https://b.it/2\n"))
        assertEquals(listOf("R&B" to "http://a/?x=1&y=2"), names("""<?xml version="1.0"?><opml><body><outline text="R&amp;B" URL="http://a/?x=1&amp;y=2"/></body></opml>"""))
        assertNull(names("<html></html>"))
        assertNull(names("appunti miei"))
        val m3u = BackupRules.m3u(listOf(s("a")))
        assertEquals("due volte lo stesso file, gli stessi id", BackupRules.read(m3u)!!.stations, BackupRules.read(m3u)!!.stations)
    }

    @Test fun `i flussi di una pagina`() {
        val page = """<script src="/player.js"></script><img src="https://r.it/live/logo.png"><a href="/news">x</a>
            <script>var o={"url":"https:\/\/cdn.it\/r\/stream.m3u8?x=1&amp;y=2"}</script><audio src='//ice.it:8000/r.mp3'></audio><a data-s="http://s.it:8000/live">"""
        assertEquals(listOf("https://ice.it:8000/r.mp3", "https://cdn.it/r/stream.m3u8?x=1&y=2", "http://s.it:8000/live"), AddRules.streams(page, "https://r.it/ascolta"))
        assertTrue(AddRules.streams("<html>", "https://r.it").isEmpty())
        assertEquals("https://r.it/a" to "Radio X", AddRules.shared("Radio X - https://r.it/a"))
        assertNull(AddRules.shared("ciao"))
    }
}
