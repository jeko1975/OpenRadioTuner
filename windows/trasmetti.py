"""La radio su un Chromecast della stessa rete: il PC gli dice che cosa suonare e lui si collega da solo alla stazione.

Il linguaggio (CASTv2) e' scritto qui, la libreria di Google non e' libera: messaggi in un piccolo protobuf col JSON dentro, lunghezza
davanti, su TLS. Le stesse regole di CastWire.kt e RadioCast.kt. I dispositivi si cercano con mDNS.
"""
import json
import socket
import ssl
import struct
import threading
import time

CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
RECEIVER = "urn:x-cast:com.google.cast.receiver"
MEDIA = "urn:x-cast:com.google.cast.media"
PLAYER = "CC1AD845"  # il lettore di Google che c'e' in ogni Chromecast: non serve registrare niente
ME, IT = "sender-0", "receiver-0"
MOST = 1_000_000
QUIET = 20  # secondi di silenzio dopo cui il collegamento e' caduto
GIVE_UP = 25


# ---- messaggi ----

def _number(n):
    out = bytearray()
    while n > 127:
        out.append(n & 127 | 128)
        n >>= 7
    return bytes(out) + bytes([n])


def write(source, to, space, text):
    """Coi quattro byte della lunghezza davanti."""
    field = lambda n, s: _number(n << 3 | 2) + _number(len(s.encode())) + s.encode()
    b = b"\x08\x00" + field(2, source) + field(3, to) + field(4, space) + b"\x28\x00" + field(6, text)
    return struct.pack(">I", len(b)) + b


def read(b):
    """(da, a, spazio, testo), senza la lunghezza; None se e' rotto."""
    i, found = 0, {}

    def number():
        nonlocal i
        v = by = 0
        while True:
            x = b[i]
            i += 1
            v |= (x & 127) << by
            if x < 128:
                return v
            by += 7
    try:
        while i < len(b):
            tag = number()
            if tag & 7 == 0:
                number()
            elif tag & 7 == 2:
                n = number()
                if i + n > len(b):
                    return None
                found[tag >> 3] = b[i:i + n]
                i += n
            else:
                return None
        return tuple(found.get(k, b"").decode("utf-8", "replace") for k in (2, 3, 4, 6))
    except IndexError:
        return None


def kind(s):
    """Il tipo del suono, che il Chromecast vuole sapere prima."""
    if s["hls"]:
        return "application/x-mpegurl"
    return {"AAC": "audio/aac", "OGG": "audio/ogg", "OPU": "audio/ogg", "FLA": "audio/flac", "FLC": "audio/flac"}.get(s["codec"].upper()[:3], "audio/mpeg")


def load(s, request, session):
    logo = s.get("logo") or ""
    images = [{"url": logo}] if logo.lower().startswith(("http://", "https://")) else []
    return {"type": "LOAD", "requestId": request, "sessionId": session, "autoplay": True,
            "media": {"contentId": s["url"], "streamType": "LIVE", "contentType": kind(s),
                      "metadata": {"metadataType": 0, "title": s["name"], "subtitle": s.get("place") or "", "images": images}}}


def now(status):
    """playing, connecting, paused, failed; None se non dice niente di nuovo (un'altra radio ha preso il posto)."""
    state, why = status.get("playerState"), status.get("idleReason")
    return {"PLAYING": "playing", "BUFFERING": "connecting", "LOADING": "connecting", "PAUSED": "paused",
            "IDLE": {"ERROR": "failed", "FINISHED": "failed", "CANCELLED": "paused"}.get(why)}.get(state)


# ---- collegamento ----

class Cast:
    """Un collegamento a un Chromecast. [state]: off, connecting, playing, paused, failed, lost."""

    def __init__(self, device):
        self.device, self.state, self.station, self.level = device, "off", None, None
        self.lock, self.requests = threading.RLock(), 0
        self.socket, self.transport, self.session, self.media, self.loading = None, "", "", 0, 0
        self.closed, self.since = False, 0.0
        self.why = ""
        threading.Thread(target=self.run, daemon=True).start()

    def run(self):
        try:
            # Ogni Chromecast si fa da solo il certificato e nessuna autorita' lo firma: ci passano l'indirizzo della radio e il volume.
            tls = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
            tls.check_hostname, tls.verify_mode = False, ssl.CERT_NONE
            self.socket = tls.wrap_socket(socket.create_connection((self.device["host"], self.device["port"]), 6))
            self.socket.settimeout(QUIET)
            self.send(IT, CONNECTION, {"type": "CONNECT"})
            self.ask(IT, RECEIVER, {"type": "LAUNCH", "appId": PLAYER})
            threading.Thread(target=self.beat, daemon=True).start()
            while not self.closed:
                n = struct.unpack(">I", self.exactly(4))[0]
                if not 0 < n <= MOST:
                    raise OSError(f"lunghezza {n}")
                m = read(self.exactly(n))
                if m:
                    self.heard(*m)
        except (OSError, ValueError, KeyError, TypeError, AttributeError) as e:  # di la' puo' rispondere qualunque cosa
            self.why = f"{type(e).__name__}: {e}"
        if not self.closed:
            self.state = "lost"
            self.close(False)

    def exactly(self, n):
        b = b""
        while len(b) < n:
            part = self.socket.recv(n - len(b))
            if not part:
                raise OSError("chiuso")
            b += part
        return b

    def beat(self):
        while not self.closed:
            self.send(IT, HEARTBEAT, {"type": "PING"})
            time.sleep(5)

    def send(self, to, space, body):
        with self.lock:
            try:
                self.socket.sendall(write(ME, to, space, json.dumps(body)))
            except (OSError, AttributeError):
                pass  # se ne accorge chi legge

    def ask(self, to, space, body):
        with self.lock:
            self.requests += 1
            self.send(to, space, body | {"requestId": self.requests})
            return self.requests

    def heard(self, source, to, space, text):
        try:
            j = json.loads(text)
        except ValueError:
            return  # byte, non testo: non e' per noi
        what, request = j.get("type"), j.get("requestId")
        if what == "PING":
            self.send(source, HEARTBEAT, {"type": "PONG"})
        elif what == "CLOSE" and source in (self.transport, IT) or what == "LAUNCH_ERROR":
            raise OSError(what)
        elif what == "RECEIVER_STATUS":
            status = j["status"]
            self.level = status.get("volume", {}).get("level", self.level)
            app = next((a for a in status.get("applications", []) if a.get("appId") == PLAYER), None)
            if not app:
                if self.transport:
                    raise OSError("un'altra app")
            elif app["transportId"] != self.transport:
                with self.lock:
                    self.transport, self.session = app["transportId"], app["sessionId"]
                    self.send(self.transport, CONNECTION, {"type": "CONNECT"})
                    if self.station:
                        self.play(self.station)
        elif what == "MEDIA_STATUS" and j.get("status"):
            s = j["status"][0]
            with self.lock:
                # La risposta al caricamento dice quale: quelle di prima non contano piu'.
                if self.loading and request == self.loading:
                    self.media, self.loading = s["mediaSessionId"], 0
                if not self.loading and s.get("mediaSessionId") == self.media and self.station:
                    self.state = now(s) or self.state
        elif what in ("LOAD_FAILED", "LOAD_CANCELLED", "INVALID_REQUEST", "INVALID_PLAYER_STATE") and self.loading and request == self.loading:
            self.loading, self.state = 0, "failed"

    # ---- comandi ----

    def play(self, station):
        with self.lock:
            self.station, self.state, self.since = station, "connecting", time.monotonic()
            if self.transport:  # se no appena il lettore e' aperto
                self.media = 0
                self.requests += 1
                self.loading = self.requests
                self.send(self.transport, MEDIA, load(station, self.loading, self.session))

    def stop(self):
        with self.lock:
            self.station, self.state = None, "off"
            if self.media:
                self.ask(self.transport, MEDIA, {"type": "STOP", "mediaSessionId": self.media})

    def volume(self, v):
        self.level = min(1.0, max(0.0, float(v)))
        self.ask(IT, RECEIVER, {"type": "SET_VOLUME", "volume": {"level": self.level}})

    def close(self, end=True):
        """[end]: chiude anche il lettore sul Chromecast, se no continuerebbe a suonare."""
        with self.lock:
            if self.closed:
                return
            if end and self.session:
                self.ask(IT, RECEIVER, {"type": "STOP", "sessionId": self.session})
            self.closed = True
        if self.socket:
            try:
                self.socket.close()
            except OSError:
                pass

    def info(self):
        """Come Stream.info, per la pagina: niente titoli e niente indietro."""
        if self.state == "connecting" and time.monotonic() - self.since > GIVE_UP:
            self.state = "failed"
        return {"id": 0, "state": self.state, "song": "", "first": 0, "head": 0, "shift": False, "full": False, "station": self.station}


# ---- ricerca (mDNS) ----

TYPE = "_googlecast._tcp.local"
GROUP = ("224.0.0.251", 5353)


def _name(name):
    return b"".join(bytes([len(p)]) + p.encode() for p in name.split(".")) + b"\0"


def question():
    return struct.pack(">6H", 0, 0, 1, 0, 0, 0) + _name(TYPE) + struct.pack(">2H", 12, 0x8001)  # PTR, rispondi a me


def _read_name(b, i):
    parts, back, hops = [], None, 0
    while True:
        n = b[i]
        if n & 0xC0 == 0xC0:
            back = back or i + 2
            i, hops = (n & 63) << 8 | b[i + 1], hops + 1
            if hops > 20:
                raise ValueError("giro di nomi")
        elif n == 0:
            return ".".join(parts), back or i + 1
        else:
            parts.append(b[i + 1:i + 1 + n].decode("utf-8", "replace"))
            i += 1 + n


def answers(b):
    """I Chromecast descritti in una risposta mDNS: [{id, name, model, host, port}]."""
    try:
        _, _, asked, a, ns, more = struct.unpack(">6H", b[:12])
        i, names, ports, texts, hosts = 12, [], {}, {}, {}
        for _ in range(asked):
            i = _read_name(b, i)[1] + 4
        for _ in range(a + ns + more):
            name, i = _read_name(b, i)
            what, _, _, n = struct.unpack(">2HIH", b[i:i + 10])
            i += 10
            if what == 12 and name.lower() == TYPE:
                names.append(_read_name(b, i)[0])
            elif what == 33:
                ports[name] = struct.unpack(">H", b[i + 4:i + 6])[0], _read_name(b, i + 6)[0]
            elif what == 16:
                k, t = i, {}
                while k < i + n:
                    key, _, value = b[k + 1:k + 1 + b[k]].partition(b"=")
                    t[key.decode("latin-1")] = value.decode("utf-8", "replace")
                    k += 1 + b[k]
                texts[name] = t
            elif what == 1 and n == 4:
                hosts[name] = ".".join(map(str, b[i:i + 4]))
            i += n
        return [{"id": t.get("id") or x, "name": t.get("fn") or x.split(".")[0], "model": t.get("md", ""), "host": hosts[ports[x][1]], "port": ports[x][0]}
                for x in names if x in ports and ports[x][1] in hosts for t in [texts.get(x, {})]]
    except (struct.error, IndexError, ValueError):
        return []


def look(seconds=3.0):
    """Chi c'e' in rete, da tutte le schede del PC."""
    found, lock = {}, threading.Lock()
    try:
        here = {a[4][0] for a in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET)}
    except OSError:
        here = {""}

    def ask(address):
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            try:
                s.bind((address, 0))
                if address:
                    s.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_IF, socket.inet_aton(address))
                s.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_TTL, 255)
                end, again = time.monotonic() + seconds, 0
                while (left := end - time.monotonic()) > 0:
                    if time.monotonic() >= again:
                        s.sendto(question(), GROUP)
                        again = time.monotonic() + 1
                    s.settimeout(min(left, 0.5))
                    try:
                        b = s.recv(9000)
                    except TimeoutError:
                        continue
                    with lock:
                        found.update((d["id"], d) for d in answers(b))
            except OSError:
                pass  # una scheda senza rete
    threads = [threading.Thread(target=ask, args=(a,), daemon=True) for a in here]
    for t in threads:
        t.start()
    for t in threads:
        t.join(seconds + 1)
    return sorted(found.values(), key=lambda d: d["name"].lower())
