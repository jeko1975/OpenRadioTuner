import sys
import threading
import time
import unittest
from datetime import datetime, timedelta
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

HERE = Path(__file__).parent
sys.path[:0] = [str(HERE.parent), str(HERE)]
import flusso
import sveglia
import trasmetti as t
from elenco import Family
from finto_chromecast import Fake


def station(name, url, **more):
    return dict(id=name, name=name, url=url, hls=False, logo="", country="IT", place="", codec="MP3", bitrate=128, tags="", site="") | more


class Web(BaseHTTPRequestHandler):
    """Un sito di radio: il flusso sta nello script della pagina «ascolta», fra un podcast e un altro canale."""
    def do_GET(self):
        if self.path == "/radio":
            self.send_response(200)
            self.send_header("Content-Type", "audio/mpeg")
            self.end_headers()
            self.wfile.write((b"\xff\xfb\x90\x00" + b"\0" * 413) * 60)
            return
        body, kind = {"/": ('<title>Radio Prova</title><a href="/ascolta/">Ascolta</a><source src="/puntata.mp3">', "text/html"),
                      "/ascolta/": ('<script src="/js/player.js"></script>', "text/html"),
                      "/js/player.js": ("var u=`/radio`,v='/stream/rotto.mp3'".replace("`/radio`", f"`http://127.0.0.1:{self.server.server_port}/radio?stream`"), "application/javascript"),
                      "/puntata.mp3": ("\xff\xfb\x90\x00" + "\0" * 413, "audio/mpeg")}.get(self.path, ("", ""))
        if self.path == "/radio?stream":
            self.path = "/radio"
            return self.do_GET()
        body = body.encode("latin-1") * (60 if self.path.endswith("puntata.mp3") else 1)
        self.send_response(200 if kind else 404)
        self.send_header("Content-Type", kind or "text/plain")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *a):
        pass


class WithWeb(unittest.TestCase):
    def setUp(self):
        self.web = HTTPServer(("127.0.0.1", 0), Web)
        threading.Thread(target=self.web.serve_forever, daemon=True).start()
        self.url = f"http://127.0.0.1:{self.web.server_port}/"
        self.addCleanup(self.web.server_close)
        self.addCleanup(self.web.shutdown)


class Search(WithWeb):
    def test_follows_the_player(self):
        got = flusso.discover(self.url)
        self.assertEqual((self.url + "radio?stream", "Radio Prova"), (got["url"], got["name"]))  # non la puntata

    def test_the_list_first(self):
        known = station("Radio Prova Vera", self.url + "radio")
        self.assertEqual(known, flusso.discover(self.url, listed=lambda address, sure: [known] if sure else []))

    def test_places(self):
        page = """<iframe src="https://play.it/1"></iframe><a href="/ascolta-la-radio/">x</a><a href="/news/ascolta-chi-parla/articolo/">y</a>
            <script src="/js/menu.js"></script><script src="https://cdn.it/player.js"></script><script src="https://www.google.com/player.js"></script>"""
        self.assertEqual((["https://play.it/1", "https://www.r.it/ascolta-la-radio/"], ["https://cdn.it/player.js", "https://www.r.it/js/menu.js"]), flusso.places(page, "https://www.r.it/"))
        self.assertEqual(["zeta", "fip", "subasio", "radio"], [flusso.brand(u) for u in ("https://www.radiozeta.it", "https://r.fr/fip", "https://www.radiosubasio.it/player/", "https://radio.it/")])
        self.assertEqual("https://s.fr/fip/fip.m3u8", flusso.streams("'https://s.fr/inter/a.m3u8' `https://s.fr/fip/fip.m3u8`", "https://r.fr/fip")[0])

    def test_station_of_a_site(self):
        every = [station(n, "http://x/" + n, site=s) for n, s in (("RTL 102.5", "rtl.it"), ("Radio Zeta", "play.rtl.it"), ("Radio Zeta Due", "rtl.it"), ("Altra", "altra.it"))]
        at = lambda u, sure=True: [s["name"] for s in Family([]).at(u, every, sure)]
        self.assertEqual(["RTL 102.5", "Radio Zeta", "Radio Zeta Due"], at("https://www.rtl.it/"))
        self.assertEqual(["Radio Zeta", "Radio Zeta Due", "RTL 102.5"], at("https://radiozeta.rtl.it"))
        self.assertEqual([], at("https://rtl.it/notizie"))
        self.assertEqual(3, len(at("https://rtl.it/notizie", False)))
        self.assertEqual(["Radio Zeta", "Radio Zeta Due"], at("https://rtl.it/zeta"))


class Chromecast(WithWeb):
    def test_messages(self):
        b = t.write("sender-0", "receiver-0", "urn:x", '{"a":"è"}')
        self.assertEqual("0000002d0800120873656e6465722d301a0a72656365697665722d30220575726e3a782800320a7b2261223a22c3a8227d", b.hex())  # CastWireTest.kt
        self.assertEqual(("sender-0", "receiver-0", "urn:x", '{"a":"è"}'), t.read(b[4:]))
        self.assertIsNone(t.read(b"\x12\x7f\x01"))

    def test_plays_and_stops(self):
        fake = Fake()
        self.addCleanup(fake.close)
        c = t.Cast(fake.device())
        self.addCleanup(c.close)

        def until(want):
            end = time.monotonic() + 8
            while c.state != want and time.monotonic() < end:
                time.sleep(0.02)
            self.assertEqual(want, c.state, c.why)
        c.play(station("A", self.url + "radio"))
        until("playing")
        self.assertEqual((self.url + "radio", 0.5), (fake.playing, c.level))
        c.play(station("B", self.url + "niente"))
        until("failed")
        c.play(station("C", self.url + "radio"))
        until("playing")
        c.volume(0.8)
        c.stop()
        self.assertEqual("off", c.state)
        c.play(station("D", self.url + "radio"))
        until("playing")
        c.close()
        end = time.monotonic() + 3
        while fake.app and time.monotonic() < end:
            time.sleep(0.02)
        self.assertEqual((False, 0.8), (fake.app, fake.level))

    def test_lost(self):
        fake = Fake()
        c = t.Cast(fake.device())
        time.sleep(0.3)
        fake.close()
        end = time.monotonic() + 5
        while c.state != "lost" and time.monotonic() < end:
            time.sleep(0.02)
        self.assertEqual("lost", c.state)

    def test_found_in_the_network(self):
        fake = Fake("Salotto è qui")
        self.addCleanup(fake.close)
        self.assertEqual([fake.device() | {"host": "10.0.0.7"}], t.answers(fake.packet("10.0.0.7")))
        self.assertEqual([], t.answers(fake.packet("10.0.0.7")[:40]) + t.answers(t.question()))


class Alarm(unittest.TestCase):
    a = {"id": 1, "h": 7, "m": 0, "days": 0, "on": True, "date": "", "station": {"id": "a"}}

    def test_when(self):
        fri = datetime(2027, 1, 1, 8)
        once = sveglia.armed(self.a, fri)
        self.assertEqual(datetime(2027, 1, 2, 7), sveglia.following(once, fri))
        self.assertIsNone(sveglia.following(once, datetime(2027, 1, 2, 7)))
        self.assertEqual("2027-01-01", sveglia.armed(self.a | {"h": 9}, fri)["date"])
        self.assertEqual(datetime(2027, 1, 4, 7), sveglia.following(self.a | {"days": 0b11111}, fri))
        self.assertEqual(datetime(2027, 1, 8, 7), sveglia.following(self.a | {"days": 0b10000}, fri))
        self.assertIsNone(sveglia.following(self.a | {"days": 127, "on": False}, fri))
        late = sveglia.snoozed({"id": "a"}, datetime(2027, 1, 1, 23, 55, 40))
        self.assertEqual(datetime(2027, 1, 2, 0, 5), sveglia.following(late, datetime(2027, 1, 1, 23, 55, 40)))
        with self.assertRaises(ValueError):
            sveglia.clean(self.a | {"h": 24})

    def test_clock(self):
        time_now = [datetime(2027, 1, 4, 6, 59, 59)]
        c = sveglia.Clock.__new__(sveglia.Clock)
        c.alarms, c.clock, c.seen = lambda: [self.a | {"days": 127}], lambda: time_now[0], time_now[0]
        seen = []
        for add in (0, 1, 1, 1):
            time_now[0] += timedelta(seconds=add)
            seen.append(bool(c.look()))
        self.assertEqual([False, True, False, False], seen)
        time_now[0] = datetime(2027, 1, 5, 7, 3)  # il PC si e' risvegliato tre minuti dopo
        self.assertTrue(c.look())
        time_now[0] = datetime(2027, 1, 6, 9)     # due ore dopo: niente
        self.assertIsNone(c.look())


if __name__ == "__main__":
    unittest.main()
