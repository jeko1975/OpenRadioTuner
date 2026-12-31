"""Il server locale della finestra: pagina, elenchi, loghi e suono. Risponde solo a questo computer e solo a chi conosce la chiave."""
import json
import secrets
import threading
import urllib.parse
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from elenco import MINE, Check, Directory, read_json, write_json
from flusso import Stream, discover, plays

TYPES = {".html": "text/html; charset=utf-8", ".js": "text/javascript; charset=utf-8", ".css": "text/css; charset=utf-8",
         ".json": "application/json; charset=utf-8", ".svg": "image/svg+xml", ".woff2": "font/woff2"}
BASIC = {"countries": [""], "country": None, "favorites": [], "last": None, "style": "classic", "volume": 0.8, "tab": None, "eq": [0] * 7}


class Radio:
    """Lo stato dell'app: preferenze, elenchi e la stazione che suona."""

    def __init__(self, data, web, lang, home):
        self.web, self.lang, self.home = Path(web), lang, home
        self.file = Path(data) / "preferenze.json"
        Path(data).mkdir(parents=True, exist_ok=True)
        self.prefs = BASIC | read_json(self.file, {})
        self.directory = Directory(Path(data), json.loads((self.web / "comuni.json").read_text(encoding="utf-8")))
        self.directory.remember([s for s in [*self.prefs["favorites"], self.prefs["last"]] if s])
        self.check = Check(self.directory, plays)
        self.stream, self.lock = None, threading.Lock()

    def countries(self):
        """Le nazioni scelte; "" nelle preferenze = come Windows, "*" = tutto il mondo, che per l'elenco e' ""."""
        return list(dict.fromkeys(self.home if c == "" else "" if c == "*" else c for c in self.prefs["countries"] or [""]))

    def save(self, **what):
        with self.lock:
            self.prefs.update(what)
            write_json(self.file, self.prefs)

    # ---- chiamate della pagina: api_<nome>(richiesta) ----

    def api_state(self, q):
        return {"prefs": self.prefs, "lang": self.lang, "home": self.home, "countries": self.countries(), "mutes": self.mutes()}

    def mutes(self):
        with self.directory.guard:
            return {i: m["t"] for i, m in self.directory.mutes.items()}

    def api_save(self, q):
        self.save(**{k: v for k, v in q.items() if k in BASIC and k not in ("favorites", "last")})
        return self.api_state(q)

    def api_favorite(self, q):
        s = self.directory.known[q["id"]]
        have = self.prefs["favorites"]
        self.save(favorites=[f for f in have if f["id"] != s["id"]] if any(f["id"] == s["id"] for f in have) else have + [s])
        return self.prefs["favorites"]

    def api_order(self, q):
        """Le preferite nell'ordine nuovo."""
        by = {f["id"]: f for f in self.prefs["favorites"]}
        self.save(favorites=[by.pop(i) for i in q["ids"] if i in by] + list(by.values()))
        return self.prefs["favorites"]

    def api_list(self, q):
        return self.directory.list(q["country"], bool(q.get("update")))

    def api_search(self, q):
        return self.directory.search(self.countries(), q["text"], self.mine())

    def api_family(self, q):
        return self.directory.family(self.directory.known[q["id"]], self.mine())

    def mine(self):
        """Le stazioni aggiunte a mano: stanno fra le preferite."""
        return [f for f in self.prefs["favorites"] if f["id"].startswith(MINE)]

    def api_add(self, q):
        """Aggiunge alle preferite la radio che risponde a quell'indirizzo; {} se non risponde. Lo stesso indirizzo cambia solo nome."""
        found = discover(str(q["url"]))
        if not found:
            return {}
        old = next((f for f in self.mine() if f["url"] == found["url"]), None)
        name = " ".join((str(q.get("name") or "") or found["name"] or urllib.parse.urlsplit(found["url"]).hostname).split())[:100]
        s = dict(id=old["id"] if old else MINE + str(uuid.uuid4()), logo="", country=str(q.get("country") or ""), place="", tags="", site="") | found | {"name": name}
        have = self.prefs["favorites"]
        self.save(favorites=[s if f is old else f for f in have] if old else have + [s])
        self.directory.remember([s])
        return {"station": s, "favorites": self.prefs["favorites"]}

    def api_play(self, q):
        s = self.directory.known[q["id"]]
        with self.lock:
            old, self.stream = self.stream, Stream(s, self.directory)
            new = self.stream
        if old:
            old.close()
        self.save(last=s)
        return {"id": new.id}

    def api_now(self, q):
        s, c = self.stream, self.check
        out = {"check": {"running": c.running, "total": c.total, "done": c.done, "mute": c.mute, "ended": c.ended}, "stream": None}
        if s:
            out["stream"] = s.info(float(q.get("t") or 0))
            if s.played and s.station["id"] in self.directory.mutes:
                self.directory.mark(s.station, True)
            new = s.station
            # Indirizzo cambiato: si tiene quello buono anche nelle preferite.
            if s.played and any(f["id"] == new["id"] and f["url"] != new["url"] for f in self.prefs["favorites"]):
                self.save(favorites=[new if f["id"] == new["id"] else f for f in self.prefs["favorites"]])
        return out

    def api_pause(self, q):
        if self.stream:
            self.stream.pause(bool(q["on"]))
        return {}

    def api_stop(self, q):
        with self.lock:
            old, self.stream = self.stream, None
        if old:
            old.close()
        return {}

    def api_check(self, q):
        if self.check.running:
            self.check.stop()
            return {}
        stations = list({s["id"]: s for c in self.countries() for s in self.directory.list(c)["stations"]}.values())
        mutes = self.mutes()
        some = [s for s in stations if s["id"] in mutes]
        if q.get("start"):
            self.check.start(some if q["start"] == "mute" else stations)
        return {"all": len(stations), "mute": len(some)}


class Server(ThreadingHTTPServer):
    daemon_threads = True

    def __init__(self, radio):
        super().__init__(("127.0.0.1", 0), Handler)
        self.radio = radio
        # Un altro sito aperto nel browser puo' chiamare 127.0.0.1: senza la chiave non ottiene niente.
        self.key = secrets.token_urlsafe(24)
        self.host = f"127.0.0.1:{self.server_port}"
        self.url = f"http://{self.host}/{self.key}/"

    def handle_error(self, request, client_address):
        pass  # la pagina ha chiuso il collegamento: cambia stazione


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *a):
        pass

    def answer(self, code, kind="text/plain", body=b"", cache="no-store"):
        self.send_response(code)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", cache)
        self.send_header("X-Content-Type-Options", "nosniff")
        # I loghi vengono da siti qualunque: aperti da soli non possono fare niente.
        policy = "default-src 'none'; style-src 'unsafe-inline'; sandbox" if kind.startswith("image/") else \
            "default-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; media-src 'self' blob:"
        self.send_header("Content-Security-Policy", policy)
        self.end_headers()
        self.wfile.write(body)

    def path_of(self):
        u = urllib.parse.urlsplit(self.path)
        key, _, rest = u.path.lstrip("/").partition("/")
        if self.headers.get("Host") != self.server.host or not secrets.compare_digest(key.encode(), self.server.key.encode()):
            return None, {}
        return urllib.parse.unquote(rest), dict(urllib.parse.parse_qsl(u.query))

    def do_GET(self):
        path, q = self.path_of()
        radio = self.server.radio
        if path is None:
            return self.answer(404)
        if path == "stream":
            return self.sound(q)
        if path.startswith("logo/"):
            logo = radio.directory.logo(path[5:])
            return self.answer(200, logo[0], logo[1], "max-age=86400") if logo and logo[0] else self.answer(404)
        file = (radio.web / (path or "index.html")).resolve()
        if file.parent != radio.web.resolve() or file.suffix not in TYPES or not file.is_file():
            return self.answer(404)
        self.answer(200, TYPES[file.suffix], file.read_bytes())

    def do_POST(self):
        path, _ = self.path_of()
        call = getattr(self.server.radio, "api_" + path[4:], None) if path and path.startswith("api/") else None
        body = self.rfile.read(min(int(self.headers.get("Content-Length") or 0), 1_000_000))
        if not call:
            return self.answer(404)
        try:
            out, code = call(json.loads(body or b"{}")), 200
        except (OSError, KeyError, ValueError, TypeError) as e:
            out, code = {"error": f"{type(e).__name__}: {e}"}, 502
        self.answer(code, TYPES[".json"], json.dumps(out, ensure_ascii=False).encode())

    def sound(self, q):
        s = self.server.radio.stream
        if not s or str(s.id) != q.get("id"):
            return self.answer(404)
        parts = s.read(float(q.get("t") or 0))
        first = next(parts, None)
        if first is None:
            return self.answer(502)
        self.send_response(200)
        self.send_header("Content-Type", s.mime)
        self.send_header("Cache-Control", "no-store")
        self.send_header("Connection", "close")
        self.end_headers()
        self.close_connection = True
        self.wfile.write(first)
        for p in parts:
            self.wfile.write(p)


def start(radio):
    s = Server(radio)
    threading.Thread(target=s.serve_forever, daemon=True).start()
    return s
