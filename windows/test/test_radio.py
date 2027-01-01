"""Prove senza rete: regole dell'elenco, pezzi di suono, HLS, titoli, server."""
import json
import sys
import tempfile
import threading
import unittest
import urllib.error
import urllib.request
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

HERE = Path(__file__).parent.parent
sys.path.insert(0, str(HERE))
import copia  # noqa: E402
import elenco  # noqa: E402
import flusso  # noqa: E402
import server  # noqa: E402

COMMON = json.loads((HERE / "web/comuni.json").read_text(encoding="utf-8"))


def station(name, tags="", site="", **k):
    return dict(id=name, name=name, url="http://x/", hls=False, logo="", country="IT", place="", codec="MP3", bitrate=128, tags=tags, site=site) | k


def mp3(n, kbit=9):  # MPEG1 layer 3, 128 kbit/s, 44,1 kHz: 417 byte
    return (b"\xff\xfb" + bytes([kbit << 4, 0]) + b"\x11" * 413) * n


def adts(n, size=200):
    return (bytes([0xFF, 0xF1, 0x50, 0x80 | size >> 11, size >> 3 & 255, (size & 7) << 5 | 0x1F, 0xFC]) + b"\x22" * (size - 7)) * n


class Rules(unittest.TestCase):
    def test_doubles_are_merged(self):
        row = lambda i, n, **k: dict(stationuuid=i, name=n, url_resolved="http://a/" + i, countrycode="IT", **k)
        got = list(elenco.parse([row("1", "Radio  Uno", tags="pop"), row("2", "radio uno", tags="rock", favicon="https://l/x.png"), row("3", "x", url_resolved="") if 0 else dict(stationuuid="3", name="X", url="ftp://no")]).values())
        self.assertEqual([("Radio Uno", "pop,rock", "https://l/x.png")], [(s["name"], s["tags"], s["logo"]) for s in got])

    def test_plus_is_another_station(self):
        names = ["Radio Subasio", "Radio Subasio+", "RADIO SUBASIO", "Radio Subasio Plus", "???", "?????"]
        got = elenco.parse([dict(stationuuid=str(i), name=n, url="http://a/", countrycode="IT") for i, n in enumerate(names)])
        self.assertEqual(["Radio Subasio", "Radio Subasio+", "???", "?????"], [s["name"] for s in got.values()])

    def test_genres(self):
        g = elenco.Genres(COMMON)
        self.assertEqual({"POP"}, g.of(station("Radio Deejay")))
        self.assertEqual({"ROCK", "OLDIES"}, g.of(station("Rock 80s")))
        self.assertEqual(set(), g.of(station("Radio 90.5 FM")))
        got = g.sort([station("Norba", "jazz", "norba.it"), station("Altra", "", "norba.it"), station("Boh")])
        self.assertEqual({"JAZZ": [0, 1], "OTHER": [2]}, got)

    def test_search(self):
        l = [station("Megaradio Italia"), station("Radio Italia"), station("Radio Italia Anni 60"), station("Uno", place="Italia")]
        self.assertEqual(["Radio Italia", "Radio Italia Anni 60", "Megaradio Italia", "Uno"], [s["name"] for s in elenco.search(l, "italia")])

    def test_family(self):
        f = elenco.Family(COMMON["shared"])
        def names(s, l):
            return [x["name"] for x in f.of(s, l)]
        main, best = station("RTL 102.5", site="rtl.it", url="http://a/1"), station("RTL 102.5 Best", site="play.rtl.it", url="http://a/2")
        news = station("RTL 102.5 news", url="http://a/3")
        l = [main, best, station("RTL 102.5 Best [Mobile 48kbps]", site="rtl.it", url="http://a/4"), station("Radio Zeta", site="radiozeta.rtl.it", url="http://a/5"),
             news, station("RTL Sachsen", site="rtl.de", url="http://a/6"), station("RTL 102.5 fan", site="zeno.fm", url="http://a/7"), station("Altra", url="http://a/8")]
        same = ["RTL 102.5", "RTL 102.5 Best", "Radio Zeta", "RTL 102.5 news"]
        self.assertEqual(same, names(main, l))
        self.assertEqual(same, names(news, l))  # senza sito: dal nome
        self.assertEqual([], names(l[-1], l))
        self.assertEqual([], names(l[-2], l))
        # Un sito che ospita radio di tutti: solo quelle che cominciano come lei.
        host = [station(n, site="ospite.net", url="http://b/" + n) for n in ("Alfa", "Beta", "Gamma", "Delta Rock", "Delta Jazz", "Omega")]
        self.assertEqual([], names(host[0], host))
        self.assertEqual(["Delta Rock", "Delta Jazz"], names(host[3], host))

    def test_extra_channels(self):
        with tempfile.TemporaryDirectory() as d:
            k = elenco.Directory(Path(d), COMMON)
            rtl = station("RTL 102.5", site="rtl.it", url="http://a/1")
            k.keep("IT", [rtl], 9e9)
            self.assertEqual(["RTL 102.5 Caliente"], [s["name"] for s in k.search(["IT"], "rtl caliente")])
            self.assertIn("RTL 102.5 Caliente", [s["name"] for s in k.family(rtl)])
            self.assertEqual(1 + len(k.extra) - 1, len(k.complete("IT", [station("rtl 102.5 CALIENTE")])))  # ce l'ha gia' l'elenco
            self.assertEqual([rtl], k.complete("DE", [rtl]))
            self.assertEqual(k.extra[0], k.by_id(k.extra[0]["id"]))

    def test_icons_and_pictures(self):
        page = '<link rel="icon" href="/a.png" sizes="32x32"><LINK rel=apple-touch-icon href=b.png><link rel="mask-icon" href="c.svg">'
        self.assertEqual(["https://s.it/b.png", "https://s.it/a.png", "https://s.it/favicon.ico"], elenco.icons(page, "https://s.it/"))
        self.assertIsNone(elenco.picture(b"<!doctype html><html><svg>"))


class Sound(unittest.TestCase):
    def test_mp3_time(self):
        f = flusso.Frames()
        data = b"\xff\xfbrumore" + mp3(100)
        for i in range(0, len(data), 333):
            f.feed(data[i:i + 333])
        self.assertEqual("audio/mpeg", f.kind)
        self.assertAlmostEqual(100 * 1152 / 44100, f.time, delta=0.06)
        self.assertEqual(8, f.index[0][1])

    def test_aac_time(self):
        f = flusso.Frames()
        f.feed(adts(100))
        self.assertEqual("audio/aac", f.kind)
        self.assertAlmostEqual(100 * 1024 / 44100, f.time, delta=0.05)

    def test_titles(self):
        self.assertEqual("L'estate", flusso.icy_title(b"StreamTitle='L'estate';StreamUrl='';\0\0"))
        self.assertEqual("Perch\u00e9", flusso.icy_title("StreamTitle='Perch\u00e9';".encode("latin-1")))
        self.assertEqual("A - B", flusso.song(' x text="A  -  B" y '))
        self.assertEqual("", flusso.song(" - "))
        self.assertEqual("Via - Claudio Baglioni", flusso.song("Via~Claudio Baglioni~~1981~~311~2026-12-28T07:45:38~Radio~225.96~318a5c87"))
        self.assertEqual("Radio Disco", flusso.song("Radio Disco~~~~~6~2026"))
        self.assertEqual("BETTE DAVIS EYES - KIM CARNES", flusso.song("Song*BETTE DAVIS EYES*KIM CARNES*1981*8cbb75bd-1a5c"))
        self.assertEqual("Salieri - Sinfonia", flusso.song("Salieri - Sinfonia  { info: sito.it }"))

    def test_playlists(self):
        master = '#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=64000\na.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=128000,CODECS="mp4a,x"\nb.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=3000000\nv.m3u8'
        self.assertEqual("http://h/d/b.m3u8", flusso.Playlist(master, "http://h/d/m.m3u8").variant)
        p = flusso.Playlist("#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:7\n#EXTINF:4,\ns7.aac\n#EXTINF:4,\ns8.aac", "http://h/d/b.m3u8")
        self.assertEqual([(7, "http://h/d/s7.aac"), (8, "http://h/d/s8.aac")], p.parts)
        self.assertIsNone(p.variant)

    def test_transport(self):
        def packet(pid, first, d):
            head = bytes([0x47, (0x40 if first else 0) | pid >> 8, pid & 255])
            pad = 184 - len(d)
            return head + (b"\x10" + d if not pad else b"\x30" + bytes([pad - 1]) + (b"\0" + b"\xff" * (pad - 2) if pad > 1 else b"") + d)
        pat = b"\0\0\xb0\x0d\0\1\xc1\0\0" + b"\0\1\xe1\0" + b"crc!"
        pmt = b"\0\2\xb0\x12\0\1\xc1\0\0\xe1\1\xf0\0" + b"\x0f\xe1\1\xf0\0" + b"crc!"
        sound = adts(1, 300)
        ts = packet(0, True, pat) + packet(256, True, pmt) + packet(257, True, b"\0\0\1\xc0\0\0\x80\x80\5" + b"t" * 5 + sound[:170]) + packet(257, False, sound[170:])
        self.assertEqual(sound, flusso.Transport().audio_of(ts))


class Extras(unittest.TestCase):
    """Copia delle preferite, gruppi, cronologia, flussi dentro una pagina."""
    one = dict(station("A", url="http://a/1"), id="a")
    two = dict(station("B", url="http://b/2"), id="b")

    def test_copy_and_back(self):
        have, groups = [self.one, self.two], [{"name": "Viaggio", "ids": ["a"]}]
        got = copia.read(copia.to_json(have, groups))
        self.assertEqual((have, groups), got)
        self.assertEqual((have, groups), copia.merge(have, groups, *got))
        same, new = self.two | {"id": "x"}, self.one | {"id": "n", "url": "http://n/"}
        favorites, g = copia.merge(have, groups, [same, new], [{"name": "Viaggio", "ids": ["x"]}, {"name": "Casa", "ids": ["n", "tolta"]}])
        self.assertEqual(["a", "b", "n"], [s["id"] for s in favorites])
        self.assertEqual([{"name": "Viaggio", "ids": ["a", "b"]}, {"name": "Casa", "ids": ["n"]}], g)
        self.assertEqual(([], []), copia.read('{"favorites":[{"id":"../x","url":"http://x/"},{"id":"y","url":"file:///x"},3]}'))
        # Dal telefono etichette e sito vuoti non ci sono.
        phone = '{"app":"OpenRadioTuner","version":1,"favorites":[{"id":"p","name":"P","url":"http://p/","hls":false,"logo":"","country":"IT","place":"","codec":"MP3","bitrate":96}],"groups":[]}'
        self.assertEqual(("", "", 96), tuple(copia.read(phone)[0][0][k] for k in ("tags", "site", "bitrate")))

    def test_lists_of_others(self):
        names = lambda t: [(s["name"], s["url"]) for s in copia.read(t)[0]]
        self.assertEqual([("Uno, due", "http://a/1")], names('#EXTM3U\n#EXTINF:-1 tvg-logo="http://l/x,y.png",Uno, due\nhttp://a/1\nfile:///c'))
        self.assertEqual([("A", "http://a/1"), ("b.it", "https://b.it/2")], names("[playlist]\nFile1=http://a/1\nTitle1=A\nFile2=https://b.it/2"))
        self.assertEqual([("R&B", "http://a/?x=1&y=2")], names('<opml><body><outline text="R&amp;B" URL="http://a/?x=1&amp;y=2"/></body></opml>'))
        self.assertEqual([], names("<html></html>") + names("appunti") + names("{rotto"))
        # Lo stesso id che da' Java (UUID.nameUUIDFromBytes) sul telefono.
        self.assertEqual("mia-5d41402a-bc4b-3a76-b971-9d911017c592", copia.MINE + str(copia._java_uuid(b"hello")))

    def test_streams_of_a_page(self):
        page = """<script src="/player.js"></script><img src="https://r.it/live/logo.png"><a href="/news">x</a>
            <script>var o={"url":"https:\\/\\/cdn.it\\/r\\/stream.m3u8?x=1&amp;y=2"}</script><audio src='//ice.it:8000/r.mp3'></audio><a data-s="http://s.it:8000/live">"""
        self.assertEqual(["https://ice.it:8000/r.mp3", "https://cdn.it/r/stream.m3u8?x=1&y=2", "http://s.it:8000/live"], flusso.streams(page, "https://r.it/ascolta"))

    def test_server(self):
        with tempfile.TemporaryDirectory() as d:
            r = server.Radio(d, HERE / "web", "it", "IT")
            r.save(favorites=[station(n) for n in "ABCD"])
            self.assertEqual(list("CBAD"), [f["name"] for f in r.api_order({"ids": ["C", "A"]})])  # un gruppo: le altre non si muovono
            self.assertEqual([{"name": "Casa", "ids": ["A"]}], r.api_save({"groups": [{"name": " Casa ", "ids": ["A", "A"]}, {"name": ""}]})["prefs"]["groups"])
            r.heard("Radio Uno", "A - B")
            r.heard("Radio Uno", "A - B")
            r.heard("Radio Uno", "RADIO UNO")
            self.assertEqual(["A - B"], [x["s"] for x in server.Radio(d, HERE / "web", "it", "IT").api_songs({})])
            self.assertEqual({}, r.api_export({}))
            file = Path(d) / "x.json"
            r.ask_file = lambda name: file
            self.assertEqual({"saved": 4}, r.api_export({"kind": "json"}))
            r.save(favorites=[], groups=[])
            got = r.api_import({"text": file.read_text(encoding="utf-8")})
            self.assertEqual((1, 3), (got["new"], got["old"]))  # qui hanno tutte lo stesso indirizzo
            self.assertEqual([{"name": "Casa", "ids": ["C"]}], got["prefs"]["groups"])
            self.assertEqual([], r.api_forget({})["prefs"]["recent"])
            self.assertEqual([], r.api_songs({}))


class FakeRadio(BaseHTTPRequestHandler):
    """Una radio finta alla vecchia maniera (ICY), che cade a ogni collegamento."""
    calls = 0

    def do_GET(self):
        if self.path == "/sito":
            body = b'<!doctype html><title>Radio Finta</title><audio src="/live.mp3"></audio>'
            self.send_response(200)
            self.send_header("Content-Type", "text/html")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        FakeRadio.calls += 1
        self.wfile.write(b"ICY 200 OK\r\nContent-Type: audio/mpeg\r\nicy-metaint: 4170\r\n\r\n")
        title = b"StreamTitle='Brano %d';" % FakeRadio.calls
        title += b"\0" * (-len(title) % 16)
        for _ in range(10):
            self.wfile.write(mp3(10) + bytes([len(title) // 16]) + title)

    def log_message(self, *a):
        pass


class Live(unittest.TestCase):
    def setUp(self):
        FakeRadio.calls = 0
        self.radio = HTTPServer(("127.0.0.1", 0), FakeRadio)
        threading.Thread(target=self.radio.serve_forever, daemon=True).start()
        self.url = f"http://127.0.0.1:{self.radio.server_port}/"

    def tearDown(self):
        self.radio.shutdown()
        self.radio.server_close()

    def test_falls_and_goes_on(self):
        s = flusso.Stream(station("Finta", url=self.url))
        got = b""
        for part in s.read(0):
            got += part
            if len(got) >= 150 * 417:  # piu' di un collegamento
                break
        s.close()
        self.assertEqual(mp3(150), got[:150 * 417])  # niente titoli in mezzo al suono
        self.assertEqual("Brano 1", s.titles[0][1])
        self.assertEqual("playing", s.state)

    def test_add_by_address(self):
        with tempfile.TemporaryDirectory() as d:
            r = server.Radio(d, HERE / "web", "it", "IT")
            got = r.api_add({"url": self.url[7:], "name": "  RTL  102.5 Napule' ", "country": "IT"})["station"]  # senza http://
            self.assertEqual(("RTL 102.5 Napule'", self.url, False, "MP3", "IT"), tuple(got[k] for k in ("name", "url", "hls", "codec", "country")))
            self.assertEqual(got["id"], r.api_add({"url": self.url, "name": "Altro nome"})["station"]["id"])
            self.assertEqual(["Altro nome"], [f["name"] for f in r.prefs["favorites"]])
            r.directory.loaded["IT"] = {"stations": [station("Altro", site="altro.it", url="http://a/1")], "genres": {}, "date": 9e9}
            self.assertEqual(["Altro nome"], [s["name"] for s in r.api_search({"text": "altro nome"})])
            page = r.api_add({"url": self.url + "sito"})["station"]
            self.assertEqual(("Radio Finta", self.url + "live.mp3", "127.0.0.1"), (page["name"], page["url"], page["site"]))
            self.assertEqual({}, r.api_add({"url": "file:///c:/x"}))
            self.assertEqual({}, r.api_add({"url": "http://127.0.0.1:1/"}))
            with self.assertRaises(OSError):
                r.directory.by_id(got["id"])  # a Radio Browser non si chiede

    def test_server_needs_the_key(self):
        with tempfile.TemporaryDirectory() as d:
            r = server.Radio(d, HERE / "web", "it", "IT")
            r.directory.remember([station("Finta", url=self.url)])
            s = server.start(r)

            def call(path, body=None, **headers):
                q = urllib.request.Request(path, data=body and json.dumps(body).encode(), headers=headers)
                with urllib.request.urlopen(q, timeout=10) as a:
                    return a.headers["Content-Type"], a.read(2000)
            try:
                self.assertIn(b"OpenRadioTuner", call(s.url)[1])
                for bad in (f"http://{s.host}/", f"http://{s.host}/no/", s.url + "..%2fserver.py", s.url + "logo/niente"):
                    with self.assertRaises(urllib.error.HTTPError) as e:
                        call(bad)
                    e.exception.close()
                with self.assertRaises(urllib.error.HTTPError) as e:
                    call(s.url, Host="sito.cattivo")
                e.exception.close()
                sid = json.loads(call(s.url + "api/play", {"id": "Finta"})[1])["id"]
                kind, sound = call(f"{s.url}stream?id={sid}&t=0")
                self.assertEqual(("audio/mpeg", mp3(10)[:2000]), (kind, sound))
                self.assertEqual(["Finta"], [f["name"] for f in json.loads(call(s.url + "api/favorite", {"id": "Finta"})[1])])
                r.save(favorites=[station(n) for n in "ABC"])
                self.assertEqual(["C", "B", "A"], [f["name"] for f in json.loads(call(s.url + "api/order", {"ids": ["C", "A", "tolta"]})[1])])
                self.assertEqual("Finta", json.loads((Path(d) / "preferenze.json").read_text(encoding="utf-8"))["last"]["name"])
            finally:
                r.api_stop({})
                s.shutdown()
                s.server_close()


if __name__ == "__main__":
    unittest.main()
