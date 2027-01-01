"""L'elenco delle stazioni (Radio Browser), le categorie, le radio mute, i loghi. Le stesse regole dell'app Android."""
import html
import json
import re
import threading
import time
import unicodedata
import urllib.error
import urllib.parse
from bisect import bisect_left
from collections import Counter, defaultdict
from concurrent.futures import ThreadPoolExecutor

import rete

DAY = 86400
FRESH = 7 * DAY
PAGE, MOST = 1000, 5000
POPULAR = 50
MINE = "mia-"  # comincia cosi' l'id delle stazioni aggiunte a mano: Radio Browser non le conosce


def plain(s):
    """Senza accenti, maiuscole e segni: per confrontare i nomi."""
    return "".join(c for c in unicodedata.normalize("NFD", s).lower() if c.isalnum())


def same(name):
    """Due voci con questo in comune sono la stessa radio. Il «+» conta: NRJ+ e Radio Subasio+ sono altri canali."""
    return plain(name.replace("+", " plus ")) or name


def site(page):
    p = page.strip().partition("://")[2]
    return re.split(r"[/?:]", p, maxsplit=1)[0].lower().removeprefix("www.")


def query(country, text="", offset=0):
    q = f"/json/stations/search?hidebroken=true&order=clickcount&reverse=true&limit={100 if text.strip() else PAGE if country else 500}"
    if offset:
        q += f"&offset={offset}"
    if country:
        q += f"&countrycode={country}"
    if text.strip():
        q += "&name=" + urllib.parse.quote_plus(text.strip())
    return q


def parse(rows, seen=None, ids=None):
    """Le radio ripetute con lo stesso nome restano una volta, la piu' ascoltata, con le etichette di tutte."""
    seen = {} if seen is None else seen
    for o in rows:
        text = lambda k: str(o.get(k) or "").strip()
        url = text("url_resolved") if rete.playable(text("url_resolved")) else text("url")
        name = re.sub(r"\s+", " ", text("name")).removeprefix("name ").strip()
        sid = text("stationuuid")
        if ids is not None:
            ids.add(sid)
        if not sid or not name or not rete.playable(url):
            continue
        logo = text("favicon") if rete.playable(text("favicon")) else ""
        s = dict(id=sid, name=name, url=url, hls=o.get("hls") == 1 or url.split("?")[0].lower().endswith(".m3u8"), logo=logo, country=text("countrycode"),
                 place=text("state"), codec=text("codec"), bitrate=int(o.get("bitrate") or 0), tags=text("tags"), site=site(text("homepage")))
        key = same(name) + "/" + s["country"]
        old = seen.get(key)
        if old:
            old["tags"] = ",".join(t for t in (old["tags"], s["tags"]) if t)
            old["logo"] = old["logo"] or logo
            old["site"] = old["site"] or s["site"]
        else:
            seen[key] = s
    return seen


class Genres:
    """Ogni stazione nella sua categoria: cio' che dichiara, se no cio' che fanno quelle dello stesso sito, se no dello stesso nome."""

    def __init__(self, common):
        self.order = [g["id"] for g in common["genres"]]
        self.match = [(g["id"], re.compile(rf"(?<![a-z0-9])(?:{g['words']})(?![a-z0-9])")) for g in common["genres"] if g["words"]]
        self.known = common["known"]
        self.shared = common["shared"]

    @staticmethod
    def words(s):
        s = "".join(c for c in unicodedata.normalize("NFD", s) if unicodedata.category(c) != "Mn").lower()
        return re.sub(r"[^a-z0-9]+", " ", re.sub(r"\d+[.,]\d+", " ", s)).strip()

    def of(self, s):
        text = " , ".join(self.words(w) for w in [s["name"], *s["tags"].split(",")])
        found = {i for i, r in self.match if r.search(text)}
        if plain(s["name"]) in self.known:
            found.add(self.known[plain(s["name"])])
        return found

    def is_shared(self, where):
        return any(where == h or where.endswith("." + h) for h in self.shared)

    def sort(self, stations):
        own = [self.of(s) for s in stations]
        cores = [plain(s["name"]).replace("radio", "") for s in stations]
        sites, names = defaultdict(list), defaultdict(list)
        for i, s in enumerate(stations):
            if s["site"] and not self.is_shared(s["site"]):
                sites[s["site"]].append(i)
            if own[i] and len(cores[i]) >= 4:
                names[cores[i]].append(i)
        keys = sorted(names)

        def kin(core):
            if len(core) < 4:
                return []
            out, k = [], bisect_left(keys, core)
            while k < len(keys) and keys[k].startswith(core):
                out += names[keys[k]]
                k += 1
            return out + [i for n in range(4, len(core)) for i in names.get(core[:n], ())]

        def most(others):
            known = [own[i] for i in others if own[i]]
            return {g for g, n in Counter(g for k in known for g in k).items() if n * 2 > len(known)}

        groups = defaultdict(list)
        for i, s in enumerate(stations):
            group = sites.get(s["site"], [])
            for g in own[i] or most(group if len(group) <= 40 else []) or most(kin(cores[i])) or {"OTHER"}:
                groups[g].append(i)
        return {g: groups[g] for g in self.order if g in groups}


# Nel nome: cio' che dice la qualita' e non la radio. Un numero da solo no: e' una frequenza o un decennio.
QUALITY = re.compile(r"[\[(][^\])]*\b\d{2,3}\s*k[^\])]*[\])]|(?<![^\W_])(?:\d{2,3}\s*(?:kbit/s|kbits?|kbps|kbs|kb/s|kb|k)|mp3|aac\+?|aacp|he-?aac|ogg|opus|flac|hls|hq|lq|hd|hi-?fi)(?![^\W_])\+?", re.I)


class Family:
    """I canali della stessa emittente: quelle col sito nello stesso dominio, e quelle senza sito che cominciano col nome di una di loro."""
    MOST = 100  # un sito con piu' radio di cosi' e' un catalogo, non un'emittente

    def __init__(self, shared):
        self.shared = set(shared)

    def home(self, s):
        """"rtl.it" per play.rtl.it; "" se non c'e' o se ospita radio di tutti."""
        p = s["site"].split(".")
        if len(p) < 2 or p[-1].isdigit():
            return ""
        n = 3 if len(p) > 2 and len(p[-1]) == 2 and p[-2] in ("co", "com", "org", "net", "gov", "edu", "ac") else 2
        return "" if any(".".join(p[i:]) in self.shared for i in range(len(p) - 1)) else ".".join(p[-n:])

    @staticmethod
    def words(s):
        w = [plain(x) for x in re.split(r"[^\w+]+", s["name"].replace("+", " plus "))]
        return [x for x in w if x and x != "radio"]

    def at(self, address, stations, sure):
        """Le radio di [stations] che hanno quel sito, prima quella che si chiama come l'indirizzo. [sure]: se l'indirizzo e' di una
        pagina interna, solo quelle che si chiamano come la pagina (RadioFamily.at)."""
        u = urllib.parse.urlsplit(address)
        where = self.home({"site": site(address)})
        some = [x for x in stations if self.home(x) == where] if where else []
        if not some or len(some) > self.MOST:
            return []
        last = [x for x in u.path.split("/") if len(x) > 2]
        called = []
        for n in [re.sub(r"\.\w+$", "", last[-1])] if last else [site(address).split(".")[0], where.split(".")[0]]:
            n = plain(n).replace("radio", "", 1)
            like = [(plain(x["name"]).replace("radio", "", 1), x) for x in some]
            called += [x for p, x in like if p == n] + [x for p, x in like if len(n) > 1 and n in p and p != n]
        called = list({x["id"]: x for x in called}.values())
        return called if last and sure else called + [x for x in some if x not in called]

    def of(self, s, stations):
        """Con lei compresa se e' nell'elenco, prima le piu' ascoltate; vuoto se e' sola."""
        def starts(w, m):
            return len("".join(m)) >= 3 and len(m) < len(w) and w[:len(m)] == m
        homes = [self.home(x) for x in stations]
        where = self.home(s)
        if not where and not s["site"]:
            mine = self.words(s)
            near = [(len(w), h) for x, h in zip(stations, homes) if h for w in [self.words(x)] if starts(mine, w)]
            where = max(near, key=lambda x: x[0])[1] if near else ""
        if not where:
            return []
        names = [self.words(x) for x, h in zip(stations, homes) if h == where]
        if len(names) > self.MOST:
            return []
        # Nomi che cominciano quasi tutti diversi: il sito ospita radio di tutti. Restano quelle che cominciano come lei.
        firsts = {n[0] for n in names if n}
        if len(firsts) > 1 and len(firsts) > len(names) * 0.6:
            first = (self.words(s) or [""])[0]
            homes = [h if h != where or self.words(x)[:1] == [first] and len(first) >= 3 else "" for x, h in zip(stations, homes)]
            names = [n for n in names if n[:1] == [first]] if len(first) >= 3 else []
        found = {}
        for x, h in zip(stations, homes):
            if h == where or not x["site"] and any(starts(self.words(x), m) for m in names):
                # Le versioni leggere e lo stesso flusso con un altro nome sono un canale solo.
                name, url = same(QUALITY.sub(" ", x["name"])), re.sub(r"^https?://|\?.*$|/$", "", x["url"]).lower()
                twin = next((k for k in found if k[0] == name or k[1] == url), None)
                if twin is None:
                    found[name, url] = x
                elif x["id"] == s["id"]:
                    found[twin] = x
        out = list(found.values())
        return out if len(out) > 1 else []


def search(stations, text):
    """Tutte le parole nel nome, nella provincia o nel genere: prima chi comincia cosi'."""
    words = [w for w in map(plain, re.split(r"[ \-,]", text)) if w]
    if not words:
        return stations
    whole, found = "".join(words), []
    for s in stations:
        n, p, t = plain(s["name"]), plain(s["place"]), plain(s["tags"])
        if all(w in n or w in p or w in t for w in words):
            rank = 0 if n in (whole, "radio" + whole) else 1 if n.startswith((whole, "radio" + whole)) else 2 if all(w in n or w in p for w in words) else 3
            found.append((rank, s))
    return [s for _, s in sorted(found, key=lambda x: x[0])]


def icons(page, address):
    """Le icone dichiarate da una pagina, la piu' grande prima; in fondo quella di sempre."""
    found = []
    for tag in re.findall(r"<link\b[^>]*>", page, re.I):
        def attr(name):
            m = re.search(rf"\b{name}\s*=\s*(?:\"([^\"]*)\"|'([^']*)'|([^\s>]+))", tag, re.I)
            return html.unescape(next((g for g in m.groups() if g), "")).strip() if m else ""
        rel, href = attr("rel").lower(), attr("href")
        if "icon" in rel and "mask" not in rel and href:
            side = re.search(r"(\d+)x\d+", attr("sizes"))
            found.append((int(side[1]) if side else 180 if "apple" in rel else 16, href))
    links = [h for _, h in sorted(found, key=lambda x: -x[0])[:3]] + ["/favicon.ico"]
    return [u for u in dict.fromkeys(urllib.parse.urljoin(address, h) for h in links) if rete.playable(u)]


def picture(b):
    """Il tipo di un'immagine dai suoi primi byte; None se non lo e' (spesso e' una pagina di errore)."""
    if b[:8] == b"\x89PNG\r\n\x1a\n":
        return "image/png"
    if b[:3] == b"\xff\xd8\xff":
        return "image/jpeg"
    if b[:4] == b"GIF8":
        return "image/gif"
    if b[:4] == b"RIFF" and b[8:12] == b"WEBP":
        return "image/webp"
    if b[:4] == b"\0\0\1\0":
        return "image/x-icon"
    if b"<svg" in b[:600].lower() and b"<html" not in b[:600].lower():
        return "image/svg+xml"
    return None


def write_json(path, value):
    """Mai un file a meta': prima accanto, poi al suo posto."""
    new = path.with_name(path.name + ".nuovo")
    new.write_text(json.dumps(value, ensure_ascii=False), encoding="utf-8")
    new.replace(path)


def read_json(path, default):
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return default


class Directory:
    def __init__(self, folder, common):
        self.folder = folder
        self.logos = folder / "loghi"
        self.logos.mkdir(parents=True, exist_ok=True)
        self.genres = Genres(common)
        self.family_of = Family(common["shared"])
        self.extra = common["extra"]  # RadioExtra.kt: i canali che Radio Browser non ha
        self.hosts = ["de1.api.radio-browser.info", "fi1.api.radio-browser.info", "all.api.radio-browser.info"]
        self.asked = False
        self.loaded = {}
        self.known = {}
        self.remember(self.extra)
        self.locks = defaultdict(threading.Lock)
        self.guard = threading.Lock()
        self.mutes = read_json(folder / "mute.json", {})

    # ---- elenco ----

    def get(self, path):
        last = None
        for h in list(self.hosts):
            try:
                with rete.get(f"https://{h}{path}", 20) as r:
                    data = json.load(r)
                self.hosts = [h] + [x for x in self.hosts if x != h]
                if not self.asked:
                    self.asked = True
                    self.more_hosts(h)
                return data
            except (OSError, ValueError) as e:
                last = e
        raise last or OSError("nessun server")

    def more_hosts(self, h):
        try:
            with rete.get(f"https://{h}/json/servers") as r:
                names = [str(s.get("name")) for s in json.load(r)]
            # Solo nomi di quel dominio: e' una risposta di rete.
            self.hosts = list(dict.fromkeys(self.hosts + [n for n in names if re.fullmatch(r"[a-z0-9.-]+\.radio-browser\.info", n)]))
        except (OSError, ValueError):
            pass

    def list(self, country, update=False):
        """{stations, genres, date} di una nazione ("" = tutto il mondo). Vale una settimana, senza rete anche di piu'."""
        with self.guard:
            lock = self.locks[country]
        with lock:
            file = self.folder / f"elenco_{country or 'mondo'}.json"
            now = time.time()
            have = self.loaded.get(country)
            if not have:
                old = read_json(file, None)
                if old and old.get("stations"):
                    have = self.keep(country, old["stations"], old["date"])
            if have and not update and now - have["date"] < FRESH:
                return have
            try:
                seen, ids, offset = {}, set(), 0
                while True:
                    rows = self.get(query(country, offset=offset))
                    parse(rows, seen, ids)
                    offset += len(rows)
                    if not country or len(rows) < PAGE or offset >= MOST:
                        break
                if not seen:
                    raise OSError("elenco vuoto")
            except OSError:
                if have and not update:
                    return have
                raise
            stations = list(seen.values())
            write_json(file, {"date": now, "stations": stations})
            with self.guard:
                gone = [i for i, m in self.mutes.items() if country and m["c"] == country and i not in ids]
                for i in gone:
                    del self.mutes[i]
            return self.keep(country, stations, now)

    def complete(self, country, stations):
        """L'elenco di una nazione coi canali che gli mancano in fondo; se Radio Browser li ha gia', restano i suoi."""
        names, urls = {same(s["name"]) for s in stations}, {s["url"] for s in stations}
        return stations + [e for e in self.extra if e["country"] == country and same(e["name"]) not in names and e["url"] not in urls]

    def keep(self, country, stations, date):
        stations = self.complete(country, stations)
        self.remember(stations)
        self.loaded[country] = {"stations": stations, "genres": self.genres.sort(stations), "date": date}
        return self.loaded[country]

    def remember(self, stations):
        self.known.update((s["id"], s) for s in stations)

    def search(self, countries, text, mine=()):
        here = [*mine, *(s for c in countries if c for s in self.list(c)["stations"])]
        found = search(here, text)[:500]
        if not found:
            found = search(self.extra, text) + list(parse(self.get(query("", text))).values())
            self.remember(found)
        return found

    def at(self, countries, address, sure):
        """Le radio con quel sito, dagli elenchi gia' scaricati: alla rete non si chiede niente."""
        have = [self.loaded.get(c) or read_json(self.folder / f"elenco_{c or 'mondo'}.json", None) for c in countries]
        return self.family_of.at(address, [s for h in have if h for s in h["stations"] if s["id"] not in self.mutes], sure)

    def family(self, s, mine=()):
        """Gli altri canali della stessa emittente, dagli elenchi gia' scaricati: non si chiede niente alla rete."""
        for c in dict.fromkeys((s["country"], "")):
            have = self.loaded.get(c) or read_json(self.folder / f"elenco_{c or 'mondo'}.json", None)
            if have:
                stations = self.complete(c, have["stations"])
                self.remember(stations)
                return self.family_of.of(s, [x for x in [*stations, *mine] if x["country"] == s["country"]])
        return []

    def by_id(self, sid):
        """I dati di adesso di una radio salvata tempo fa; None se non c'e' piu'."""
        if sid.startswith(MINE):
            raise OSError("aggiunta a mano")
        if sid.startswith("app-"):  # l'indirizzo di questa versione dell'app
            return next((e for e in self.extra if e["id"] == sid), None)
        return next(iter(parse(self.get("/json/stations/byuuid/" + urllib.parse.quote(sid, safe=""))).values()), None)

    # ---- mute ----

    def mark(self, s, plays):
        with self.guard:
            if plays:
                if self.mutes.pop(s["id"], None) is None:
                    return
            else:
                self.mutes[s["id"]] = {"c": s["country"], "t": time.time()}
            write_json(self.folder / "mute.json", self.mutes)

    # ---- loghi ----

    def logo(self, sid):
        """(tipo, byte) del logo, dalla copia o dalla rete; None se non c'e'."""
        s = self.known.get(sid)
        if not s:
            return None
        name = "".join(c for c in sid if c.isalnum() or c == "-")[:80]
        file, none = self.logos / name, self.logos / (name + ".no")
        if file.exists():
            b = file.read_bytes()
            return picture(b), b
        if none.exists() and time.time() - none.stat().st_mtime < 14 * DAY:
            return None
        b = (self.fetch(s["logo"]) if s["logo"] else None) or self.from_site(s["site"])
        if not b:
            none.touch()
            return None
        file.write_bytes(b)
        return picture(b), b

    def from_site(self, where):
        # Di una pagina su Facebook verrebbe il logo di Facebook.
        if not where or self.genres.is_shared(where):
            return None
        with self.guard:
            lock = self.locks["sito " + where]
        with lock:
            file = self.logos / ("sito_" + "".join(c for c in where if c.isalnum() or c in "-.")[:80])
            if file.exists():
                return file.read_bytes()
            for page in (f"https://{where}/", f"https://www.{where}/", f"http://{where}/"):
                try:
                    with rete.get(page, 5) as r:
                        text, at = r.read(250_000).decode("utf-8", "replace"), r.url
                except (OSError, ValueError):
                    continue
                for u in icons(text, at):
                    b = self.fetch(u)
                    if b:
                        file.write_bytes(b)
                        return b
                return None
        return None

    @staticmethod
    def fetch(url):
        try:
            with rete.get(url, 5) as r:
                b = r.read(1_500_001)
            return b if len(b) <= 1_500_000 and picture(b) else None
        except (OSError, ValueError):
            return None


class Check:
    """Prova le stazioni una dopo l'altra: chi non da' suono si riprova con calma, e solo al secondo no e' muta."""
    WORKERS = 8

    def __init__(self, directory, plays):
        self.directory, self.plays = directory, plays
        self.running, self.total, self.done, self.mute, self.ended = False, 0, 0, 0, None

    def start(self, stations):
        if self.running or not stations:
            return
        self.running, self.total, self.done, self.mute, self.ended = True, len(stations), 0, 0, None
        threading.Thread(target=self.work, args=(stations,), daemon=True).start()

    def stop(self):
        self.running = False

    def work(self, stations):
        def turn(batch, seconds, last):
            def one(s):
                if not self.running:
                    return None
                ok = self.plays(s, seconds)
                if ok or last:
                    self.directory.mark(s, ok)
                    self.done += 1
                    self.mute += not ok
                return s if not ok else None
            with ThreadPoolExecutor(self.WORKERS) as pool:
                return [s for s in pool.map(one, batch) if s]
        again = turn(stations, 9, False)
        # Quasi tutte mute insieme non esiste: e' la rete.
        if self.running and not (len(stations) > 20 and len(again) > len(stations) * 0.7):
            turn(again, 15, True)
            self.ended = {"total": self.total, "mute": self.mute} if self.running else None
        self.running = False
