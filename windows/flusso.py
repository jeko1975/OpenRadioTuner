"""Il suono di una stazione, dalla rete alla pagina.

Un filo scarica (MP3, AAC, Ogg, FLAC o HLS), toglie i titoli dei brani e tiene in memoria gli ultimi minuti; la pagina lo legge da
un indirizzo locale. Cosi' se la connessione cade si riattacca sotto senza fermare niente, si torna indietro, e gli effetti possono
leggere il suono (da un altro sito il browser non lo permetterebbe). Niente file, niente registrazioni.
"""
import html
import http.client
import itertools
import re
import threading
import time
import urllib.error
import urllib.parse
from bisect import bisect_right
from collections import deque
from concurrent.futures import ThreadPoolExecutor

import rete

KEEP = 600        # secondi in memoria: cinque gia' sentiti e altrettanti in pausa
HOLD = 300        # in pausa si scarica ancora per tanto, poi basta
GIVE_UP = 300
GIVE_UP_START = 25  # se non e' mai partita e' quasi sempre lei che non trasmette


def retry(n):
    return min(1 << min(max(n - 1, 0), 4), 15)


def song(raw):
    """Il titolo come lo manda la radio, ripulito: certe mandano codici della regia o solo un trattino. Come RadioRules.song su Android."""
    m = re.search(r'text="([^"]*)"', raw)
    t = m[1] if m else raw
    parts = t.split("~") if t.count("~") > 1 else t.split("*")[1:] if t.count("*") > 2 else None
    if parts:
        t = " - ".join(p.strip() for p in parts[:2] if p.strip())
    t = re.sub(r"\s*\{[^}]*\}?\s*$", "", t)
    return re.sub(r"\s+", " ", t).strip().strip("-~*|").strip()[:200]


def icy_title(block):
    try:
        text = block.decode("utf-8")
    except UnicodeDecodeError:
        text = block.decode("latin-1")
    m = re.search(r"StreamTitle='(.*?)';", text, re.I | re.S)
    return m[1] if m else None


_RATES = {3: (44100, 48000, 32000), 2: (22050, 24000, 16000), 0: (11025, 12000, 8000)}
_KBIT1 = {3: (0, 32, 64, 96, 128, 160, 192, 224, 256, 288, 320, 352, 384, 416, 448), 2: (0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384),
          1: (0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)}
_KBIT2 = {3: (0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256), 2: (0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)}
_KBIT2[1] = _KBIT2[2]
_ADTS = (96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)


def frame(b, i=0):
    """(byte, secondi, tipo) del pezzo di suono che comincia in [i]; None se li' non ne comincia uno. Servono 7 byte."""
    if b[i] != 0xFF or b[i + 1] & 0xE0 != 0xE0:
        return None
    layer = b[i + 1] >> 1 & 3
    if layer == 0:  # AAC (ADTS)
        rate = b[i + 2] >> 2 & 15
        size = (b[i + 3] & 3) << 11 | b[i + 4] << 3 | b[i + 5] >> 5
        if b[i + 1] & 0xF0 != 0xF0 or rate > 12 or size < 8:
            return None
        return size, 1024 * ((b[i + 6] & 3) + 1) / _ADTS[rate], "audio/aac"
    version, kbit, rate = b[i + 1] >> 3 & 3, b[i + 2] >> 4, b[i + 2] >> 2 & 3
    if version == 1 or kbit in (0, 15) or rate == 3:
        return None
    hz = _RATES[version][rate]
    kbps = (_KBIT1 if version == 3 else _KBIT2)[layer][kbit]
    pad = b[i + 2] >> 1 & 1
    if layer == 3:
        return (12000 * kbps // hz + pad) * 4, 384 / hz, "audio/mpeg"
    samples = 576 if layer == 1 and version != 3 else 1152
    return samples // 8 * 1000 * kbps // hz + pad, samples / hz, "audio/mpeg"


class Frames:
    """Conta il tempo del suono che passa: a ogni quarto di secondo segna a che byte si e'."""

    def __init__(self):
        self.rest, self.at, self.time, self.synced, self.kind = b"", 0, 0.0, False, None
        self.index = deque()

    def feed(self, data):
        b, i = self.rest + data, 0
        while i + 7 <= len(b):
            f = frame(b, i)
            if f and self.kind and f[2] != self.kind:
                f = None
            if f and not self.synced:
                # Un inizio vero ha un altro inizio dove finisce.
                if i + f[0] + 7 > len(b):
                    break
                n = frame(b, i + f[0])
                if not n or n[2] != f[2]:
                    f = None
            if not f:
                self.synced = False
                i += 1
                continue
            if i + f[0] > len(b):
                break
            if not self.index or self.time - self.index[-1][0] >= 0.25:
                self.index.append((self.time, self.at + i))
            self.synced, self.kind = True, f[2]
            i += f[0]
            self.time += f[1]
        self.at += i
        self.rest = b[i:]
        # Un falso inizio lungo non deve far crescere la memoria.
        if len(self.rest) > 20_000:
            self.at += len(self.rest) - 7
            self.rest, self.synced = self.rest[-7:], False


class Transport:
    """Dai pacchetti MPEG-TS delle HLS al suono che contengono."""

    def __init__(self):
        self.pmt = self.audio = None

    def audio_of(self, b):
        out, start = bytearray(), b.find(b"\x47")
        for i in range(max(start, 0), len(b) - 187, 188):
            p = b[i:i + 188]
            if p[0] != 0x47:
                continue
            pid, first, at = (p[1] & 31) << 8 | p[2], p[1] & 0x40, 4
            if p[3] & 0x20:
                at += 1 + p[4]
            if not p[3] & 0x10 or at >= 188:
                continue
            d = p[at:]
            if pid == 0 and first:
                d = d[1 + d[0]:]
                for k in range(8, min(len(d), 3 + ((d[1] & 15) << 8 | d[2])) - 7, 4):
                    if d[k] << 8 | d[k + 1]:
                        self.pmt = (d[k + 2] & 31) << 8 | d[k + 3]
                        break
            elif pid == self.pmt and first:
                d = d[1 + d[0]:]
                k, end = 12 + ((d[10] & 15) << 8 | d[11]), min(len(d), 3 + ((d[1] & 15) << 8 | d[2]) - 4)
                while k + 5 <= end:
                    if d[k] in (3, 4, 15):
                        self.audio = (d[k + 1] & 31) << 8 | d[k + 2]
                        break
                    k += 5 + ((d[k + 3] & 15) << 8 | d[k + 4])
            elif pid == self.audio:
                out += d[9 + d[8]:] if first and d[:3] == b"\0\0\1" and len(d) > 8 else d
        return bytes(out)


def skip_id3(b):
    while b[:3] == b"ID3" and len(b) > 10:
        b = b[10 + (b[6] << 21 | b[7] << 14 | b[8] << 7 | b[9]):]
    return b


def attributes(line):
    return {k: v.strip('"') for k, v in re.findall(r'([A-Z0-9-]+)=("[^"]*"|[^,]*)', line.partition(":")[2])}


class Playlist:
    """Un .m3u8: o rimanda a un altro ([variant]), o elenca i pezzi ([parts]: numero, indirizzo)."""

    def __init__(self, text, base):
        self.variant, self.init, self.parts, self.target, self.ended, self.crypted = None, None, [], 6.0, False, False
        lines = [l.strip() for l in text.splitlines() if l.strip()]
        best, number, sound = -1, 0, {}
        for i, l in enumerate(lines):
            if l.startswith("#EXT-X-MEDIA:"):
                a = attributes(l)
                if a.get("TYPE") == "AUDIO" and a.get("URI") and (a["GROUP-ID"] not in sound or a.get("DEFAULT") == "YES"):
                    sound[a["GROUP-ID"]] = a["URI"]
        for i, l in enumerate(lines):
            if l.startswith("#EXT-X-STREAM-INF"):
                a, uri = attributes(l), next((x for x in lines[i + 1:] if x[0] != "#"), None)
                # Oltre 400 kbit/s c'e' dentro un video: si prende la versione piu' piccola fra quelle.
                rate = int(a.get("BANDWIDTH") or 0)
                score = rate if rate <= 400_000 else 1 / rate
                if uri and score > best:
                    best, self.variant = score, urllib.parse.urljoin(base, sound.get(a.get("AUDIO"), uri))
            elif l.startswith("#EXT-X-MEDIA-SEQUENCE"):
                number = int(re.sub(r"\D", "", l) or 0)
            elif l.startswith("#EXT-X-TARGETDURATION"):
                self.target = float(l.partition(":")[2] or 6)
            elif l.startswith("#EXT-X-MAP"):
                self.init = urllib.parse.urljoin(base, attributes(l).get("URI", ""))
            elif l.startswith("#EXT-X-KEY"):
                self.crypted = attributes(l).get("METHOD") != "NONE"
            elif l.startswith("#EXT-X-ENDLIST"):
                self.ended = True
            elif l[0] != "#" and best < 0:
                self.parts.append((number, urllib.parse.urljoin(base, l)))
                number += 1


class Useless(OSError):
    """Non e' la rete: quella stazione cosi' non si puo' suonare."""


_ids = itertools.count(1)


class Stream:
    """Una stazione che suona. Tempi in secondi di suono dall'inizio del collegamento."""

    def __init__(self, station, directory=None, once=False, live=False):
        self.must_be_live = live
        self.id, self.station, self.directory, self.once = next(_ids), station, directory, once
        self.ready = threading.Condition()
        self.frames, self.chunks, self.head, self.start = Frames(), deque(), 0, 0
        self.mime, self.titles, self.state, self.closed = None, deque(maxlen=300), "connecting", False
        self.paused_at, self.full, self.last = None, False, 0.0
        self.response = None
        self.thread = threading.Thread(target=self.run, daemon=True)
        self.thread.start()

    # ---- per la pagina ----

    @property
    def indexed(self):
        """MP3 e AAC si possono cominciare da qualunque punto; gli altri solo dall'inizio."""
        return self.mime in ("audio/mpeg", "audio/aac")

    def first(self):
        return self.frames.index[0][0] if self.frames.index else 0.0

    def info(self, t):
        with self.ready:
            now = [x for at, x in self.titles if at <= t] or [x for _, x in list(self.titles)[:1]]
            return {"id": self.id, "state": self.state, "song": now[-1] if now else "", "first": self.first(), "head": self.frames.time,
                    "shift": self.indexed, "full": self.full, "station": self.station}

    def pause(self, on):
        with self.ready:
            self.paused_at = time.monotonic() if on else None

    def close(self):
        with self.ready:
            self.closed = True
            self.ready.notify_all()
        self.drop()

    def read(self, t):
        """I byte dal secondo [t] in poi, e poi quelli che arrivano; finisce quando si chiude."""
        with self.ready:
            self.ready.wait_for(lambda: self.closed or self.state == "failed" or self.head > self.start and (self.frames.index or not self.indexed), 40)
            index = self.frames.index
            at = index[max(0, bisect_right(index, t, key=lambda x: x[0]) - 1)][1] if self.indexed and index else self.start
        while True:
            with self.ready:
                self.ready.wait_for(lambda: self.closed or self.state == "failed" or self.head > at)
                if self.closed or self.head <= at:
                    return
                at = max(at, self.start)
                part = b"".join(b[max(0, at - o):] for o, b in self.chunks if o + len(b) > at)
            at += len(part)
            yield part

    # ---- dalla rete ----

    def add(self, data):
        if not data:
            return
        with self.ready:
            if self.closed:
                raise EOFError
            self.chunks.append((self.head, data))
            self.head += len(data)
            if self.indexed:
                self.frames.feed(data)
                index = self.frames.index
                while len(index) > 1 and self.frames.time - index[0][0] > KEEP:
                    index.popleft()
                while len(self.chunks) > 1 and index and self.chunks[1][0] <= index[0][1]:
                    self.chunks.popleft()
            else:
                while self.head - self.chunks[0][0] > 4_000_000:
                    self.chunks.popleft()
            self.start = self.chunks[0][0]
            self.last = time.monotonic()
            if self.state != "playing" and (self.frames.time > 0.3 or not self.indexed and self.head > 8000):
                self.state = "playing"
                self.played = True
            self.ready.notify_all()

    played = False

    def run(self):
        silent, tries, refreshed, works = time.monotonic(), 0, False, False
        while not self.closed:
            before = self.head
            try:
                self.connect(self.station["url"], self.station["hls"])
                raise OSError("flusso finito")
            except EOFError:
                return
            except Exception as e:  # una radio puo' rispondere qualunque cosa
                self.why = f"{type(e).__name__}: {e}"
                useless = isinstance(e, Useless)
            finally:
                self.drop()
            if self.closed or self.full:
                return
            if self.head > before:
                silent, tries = self.last, 0
            tries += 1
            if self.once or time.monotonic() - silent > (GIVE_UP if self.played else GIVE_UP_START) or useless and tries > 1:
                break
            if not self.played and not refreshed and self.directory:
                # L'indirizzo salvato puo' essere vecchio: una volta sola si chiede quello di adesso.
                refreshed = True
                try:
                    new = self.directory.by_id(self.station["id"])
                    works = True
                    if new and new["url"] != self.station["url"]:
                        self.station = {**self.station, "url": new["url"], "hls": new["hls"]}
                except (OSError, ValueError):
                    pass
            with self.ready:
                self.ready.wait_for(lambda: self.closed, retry(tries))
        # Mai partita, e internet c'era: ce lo si ricorda.
        if self.directory and not self.played and works and not self.closed:
            self.directory.mark(self.station, False)
        with self.ready:
            self.state = "failed"
            self.ready.notify_all()

    why = ""
    says = {}  # nome e bitrate come li dichiara la radio

    def drop(self):
        r, self.response = self.response, None
        if r:
            try:
                r.close()
            except OSError:
                pass

    def alive(self):
        """Va ancora scaricato? In pausa solo per un po'."""
        if self.closed:
            raise EOFError
        if self.paused_at and time.monotonic() - self.paused_at > HOLD:
            self.full = True
            raise EOFError

    def connect(self, url, hls, hops=0):
        if hls:
            return self.hls(url)
        r = self.response = rete.get(url, 8, {"Icy-MetaData": "1"})
        kind = (r.headers.get("Content-Type") or "").split(";")[0].strip().lower()
        self.says = {k: (r.headers.get(k) or "").strip() for k in ("icy-name", "icy-br")}
        if self.must_be_live and r.headers.get("Content-Length") and not any(k.lower().startswith("icy-") for k in r.headers) and "url" not in kind and "scpls" not in kind:
            raise Useless("un file, non una diretta")
        every = int(r.headers.get("icy-metaint") or 0) if (r.headers.get("icy-metaint") or "0").isdigit() else 0
        begin = b""
        while len(begin) < 1024:
            part = r.read1(1024 - len(begin)) if not every else self.exactly(r, min(1024, every))
            if not part:
                break
            begin += part
        if begin.lstrip()[:7] == b"#EXTM3U" and b"#EXT-X-" in begin or "vnd.apple.mpegurl" in kind:
            self.drop()
            return self.hls(r.url)
        if "mpegurl" in kind or "scpls" in kind or begin.lstrip()[:10].lower() == b"[playlist]":
            m = re.search(rb"https?://[^\s\"'<>]+", begin)
            self.drop()
            if not m or hops > 2:
                raise Useless("elenco senza indirizzi")
            return self.connect(m[0].decode("latin-1"), False, hops + 1)
        self.recognize(begin, kind)
        self.add(begin)
        left = every - len(begin) if every else 0
        while True:
            self.alive()
            if every and left == 0:
                size = self.exactly(r, 1)[0] * 16
                if size:
                    t = icy_title(self.exactly(r, size))
                    if t is not None:
                        self.title(song(t))
                left = every
            part = r.read1(min(16384, left) if every else 16384)
            if not part:
                return
            left -= len(part)
            self.add(part)

    @staticmethod
    def exactly(r, n):
        b = b""
        while len(b) < n:
            part = r.read1(n - len(b))
            if not part:
                raise OSError("flusso finito")
            b += part
        return b

    def title(self, text):
        with self.ready:
            if not self.titles or self.titles[-1][1] != text:
                self.titles.append((self.frames.time, text))

    def recognize(self, begin, kind):
        """Che suono e': lo dicono i byte, che l'intestazione spesso sbaglia."""
        probe = Frames()
        probe.feed(skip_id3(begin))
        if begin[:4] == b"OggS":
            mime = "audio/ogg"
        elif begin[:4] == b"fLaC":
            mime = "audio/flac"
        elif begin[4:8] in (b"ftyp", b"styp", b"moof"):
            mime = "audio/mp4"
        elif probe.kind:
            mime = probe.kind
        elif "html" in kind or begin.lstrip()[:1] == b"<":
            raise Useless("risponde una pagina, non una radio")
        elif "aac" in kind:
            mime = "audio/aac"
        elif "mpeg" in kind or "mp3" in kind:
            mime = "audio/mpeg"
        else:
            raise Useless(f"formato sconosciuto ({kind})")
        if self.mime and mime != self.mime:
            raise Useless("formato cambiato")
        self.mime = mime

    live_list = False  # e' una HLS

    def hls(self, url):
        self.live_list = True

        def text(u):
            with rete.get(u, 10) as r:
                return r.read(2_000_000).decode("utf-8", "replace"), r.url
        for _ in range(3):
            p = Playlist(*text(url))
            if not p.variant:
                break
            url = p.variant
        if self.must_be_live and p.ended:
            raise Useless("un file, non una diretta")
        done, sent, transport, still = None, self.mime == "audio/mp4", Transport(), 0
        while True:
            self.alive()
            if p.crypted:
                raise Useless("HLS cifrata")
            new = [x for x in p.parts if done is None or x[0] > done] or ([] if done is None or not p.parts or p.parts[-1][0] >= done else p.parts)
            if done is None and not p.ended:
                new = new[-4:]  # i pezzi gia' pronti: si parte subito, con la scorta
            for number, address in new:
                self.alive()
                with rete.get(address, 15) as r:
                    b = r.read(20_000_000)
                if p.init:
                    if not sent:
                        with rete.get(p.init, 15) as r:
                            self.recognize(b"\0\0\0\0ftyp", "")
                            self.add(r.read(2_000_000))
                        sent = True
                elif b[:1] == b"\x47" and b[188:189] in (b"\x47", b""):
                    b = transport.audio_of(b)
                    if not b:
                        raise Useless("HLS senza suono riconoscibile")
                    self.recognize(b[:4096], "")
                else:
                    b = skip_id3(b)
                    self.recognize(b[:4096], "")
                self.add(b)
                done = number
            if p.ended:
                return
            still = 0 if new else still + 1
            if still > 8:
                raise OSError("HLS ferma")
            with self.ready:
                self.ready.wait_for(lambda: self.closed, max(1.0, p.target / (2 if not new else 1.5)))
            p = Playlist(*text(url))


def plays(station, seconds):
    """Da' davvero suono, entro [seconds]? Per la prova delle stazioni."""
    s = Stream(station, once=True)
    with s.ready:
        s.ready.wait_for(lambda: s.state != "connecting", seconds)
    ok = s.state == "playing" or s.played
    s.close()
    return ok


PAGE_BYTES = 900_000
_QUOTED = re.compile(r"""["'`](https?://[^"'`\s<>{}]+|//[^"'`\s<>{}]+|/[^"'`\s<>{}]+)["'`]""")
_SOUND = re.compile(r"""<(?:audio|source)\b[^>]*?\bsrc\s*=\s*["']([^"']+)["']""", re.I)
_FILE = re.compile(r"\.(?:mp3|aac|m3u8?|pls|ogg|opus|flac)(?:[?;#]|$)", re.I)
_PLACE = re.compile(r"(?:stream|/live|/listen|icecast|shoutcast|/;|:\d{4,5}/)", re.I)
_NO = re.compile(r"\.(?:js|css|png|jpe?g|gif|svg|webp|ico|woff2?|html?|php|json|xml|mp4)(?:[?#]|$)", re.I)
# Dove un sito tiene il lettore: una cornice, una pagina «ascolta», uno script.
_FRAME = re.compile(r"""<iframe\b[^>]*?\bsrc\s*=\s*["']([^"']+)["']""", re.I)
_LINK = re.compile(r"""<a\b[^>]*?\bhref\s*=\s*["']([^"'#]+)["']""", re.I)
_SCRIPT = re.compile(r"""<script\b[^>]*?\bsrc\s*=\s*["']([^"']+)["']""", re.I)
_LISTEN = re.compile(r"(?:player|streaming|livestream|ascolta\w*|on-?air|web-?radio|listen|diretta|[eé]couter|directo|h[oö]ren)[^/]*/?(?:index\.html)?$", re.I)
_PLAYER = re.compile(r"player|radio|stream|config|main|bundle|chunks?/", re.I)
_OTHERS = re.compile(r"google|youtube|facebook|instagram|twitter|apple\.com|cookie|iubenda|jquery|bootstrap|doubleclick|wp-includes|recaptcha", re.I)


def _whole(url, some):
    """Indirizzi interi, senza doppioni ne' i siti che non c'entrano."""
    out = []
    for u in some:
        try:
            u = urllib.parse.urljoin(url, u.strip())
        except ValueError:
            continue
        if rete.playable(u) and u != url and not _OTHERS.search(u):
            out.append(u)
    return list(dict.fromkeys(out))


def _plain(page):
    return page.replace("\\/", "/").replace("&amp;", "&").replace("\\u0026", "&").replace("\\u002F", "/")


def streams(page, url, name=None):
    """Gli indirizzi scritti nella pagina di una radio che possono essere il suo flusso, i piu' probabili prima (AddRules.streams)."""
    t = _plain(page)
    every = [u for u in _QUOTED.findall(t) if not _NO.search(u)]
    some = _whole(url, _SOUND.findall(t) + [u for u in every if _FILE.search(u)] + [u for u in every if u.startswith("http") and _PLACE.search(u)])
    # Un sito con piu' canali li nomina tutti: prima quello che si chiama come la pagina.
    name = brand(url) if name is None else name
    return sorted(some, key=lambda u: name not in urllib.parse.urlsplit(u).path.lower())[:8] if name else some[:8]


def brand(url):
    """Come si chiama la radio, dall'indirizzo: l'ultima parte della pagina o il dominio, senza «radio»."""
    u = urllib.parse.urlsplit(url)
    last = [x for x in u.path.lower().split("/") if len(x) > 2]
    name = re.sub(r"\.\w+$", "", last[-1]) if last and not _LISTEN.search(last[-1]) else (u.hostname or "").removeprefix("www.").split(".")[0]
    return re.sub(r"[^a-z0-9]", "", name.replace("radio", "", 1)) or name


def places(page, url):
    """(pagine, script) dove puo' stare il lettore (AddRules.places)."""
    t = _plain(page)
    here = ".".join((urllib.parse.urlsplit(url).hostname or "").split(".")[-2:])
    ours = lambda u: (urllib.parse.urlsplit(u).hostname or "").endswith(here)
    pages = _whole(url, _FRAME.findall(t) + [u for u in _LINK.findall(t) if _LISTEN.search(u)])
    scripts = [u for u in _whole(url, _SCRIPT.findall(t)) if ours(u) or _PLAYER.search(u)]
    return pages[:4], sorted(scripts, key=lambda u: not _PLAYER.search(u))[:10]


def read_page(address, kinds=("html",)):
    """(testo, indirizzo); ("", "") se non risponde o se e' altro."""
    try:
        with rete.get(address, 7) as r:
            kind = (r.headers.get("Content-Type") or "").lower()
            return (r.read(PAGE_BYTES).decode("utf-8", "replace"), r.url) if any(k in kind for k in kinds) else ("", "")
    except (OSError, ValueError, http.client.HTTPException):
        return "", ""


def discover(address, seconds=12, listed=None):
    """La stazione che risponde a un indirizzo scritto a mano, o quella del sito che c'e' li': {url, hls, name, codec, bitrate}; None se non da' suono.
    [listed](sito, pagina, certo): quelle dell'elenco con quel sito, che si guardano prima di frugare nella pagina."""
    address = address.strip()
    found = answers(address, seconds)
    if found:
        return found
    for first in [address] if "://" in address else ["https://" + address, "http://" + address]:
        page, url = read_page(first)
        if page:
            return in_site(first, page, url, seconds / 2, listed or (lambda *a: []))
    return None


def in_site(typed, page, url, seconds, listed):
    title = re.search(r"<title[^>]*>([^<]*)", page, re.I)
    title = html.unescape(title[1]).strip() if title else ""
    site = (urllib.parse.urlsplit(url).hostname or "").removeprefix("www.")
    tried, name = set(), brand(typed)
    with ThreadPoolExecutor(8) as pool:
        def first(some):
            """Si provano tutti insieme, vale il primo nell'ordine."""
            some = [u for u in some if not (u in tried or tried.add(u))][:10]
            tests = [pool.submit(answers, u, seconds, True) for u in some]
            return next((f for f in (t.result() for t in tests) if f), None)

        def known(sure):
            some = {s["url"]: s for u in (typed, url) for s in listed(u, sure)}
            f = first(list(some)[:4])
            return some[f["url"]] if f else None

        found = known(True)
        if found:
            return found
        found = first(streams(page, url, name))
        if not found:
            pages, scripts = places(page, url)
            read = [x for x in pool.map(read_page, pages) if x[0]]
            for p, u in read:
                scripts += places(p, u)[1]
            code = pool.map(lambda u: read_page(u, ("javascript", "ecmascript", "text/plain", "json")), list(dict.fromkeys(scripts))[:14])
            # In uno script gli indirizzi partono dalla pagina che lo usa.
            found = first([s for p, u in read for s in streams(p, u, name)]) or first([s for p, u in code if p for s in streams(p, url, name)])
        if not found:
            return known(False)
        # Certe radio lasciano il nome di fabbrica, o quello del punto del server.
        named = not re.match(r"/|(?:no|stream|station) ?name$|unspecified", found["name"], re.I) and found["name"]
        return found | {"name": named or title or found["name"], "site": site}


def answers(address, seconds, live=False):
    """[live]: solo una diretta, non un file che finisce (i podcast di un sito)."""
    for url in [address] if "://" in address else ["https://" + address, "http://" + address]:
        if not rete.playable(url) or not urllib.parse.urlsplit(url).hostname:
            continue
        s = Stream(dict(url=url, hls=False), once=True, live=live)
        with s.ready:
            s.ready.wait_for(lambda: s.state != "connecting", seconds)
        s.close()
        if s.played:
            rate = re.match(r"\d{1,4}", s.says.get("icy-br", ""))
            codec = {"audio/mpeg": "MP3", "audio/aac": "AAC", "audio/ogg": "OGG", "audio/flac": "FLAC", "audio/mp4": "AAC"}
            return dict(url=url, hls=s.live_list, name=s.says.get("icy-name", ""), codec=codec.get(s.mime, ""), bitrate=int(rate[0]) if rate else 0)
    return None
