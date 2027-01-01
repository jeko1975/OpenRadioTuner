"""Un Chromecast finto, per provare senza averne uno: risponde come quelli veri e si collega davvero alla stazione.

Da solo si fa trovare nella rete di casa: python windows/test/finto_chromecast.py [nome]   (finisce con Ctrl+C)
Il certificato lo fa openssl, al momento.
"""
import json
import socket
import ssl
import struct
import subprocess
import sys
import tempfile
import threading
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent))
import rete
import trasmetti as t


class Fake:
    def __init__(self, name="Finto", address="127.0.0.1"):
        self.name, self.heard, self.playing, self.level, self.app, self.media = name, [], None, 0.5, False, 0
        with tempfile.TemporaryDirectory() as d:
            key, cert = Path(d) / "k.pem", Path(d) / "c.pem"
            subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-keyout", key, "-out", cert, "-subj", "//CN=finto" if sys.platform == "win32" else "/CN=finto", "-days", "2"],
                           check=True, capture_output=True)
            self.tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
            self.tls.load_cert_chain(cert, key)
        self.server = socket.create_server((address, 0))
        self.port = self.server.getsockname()[1]
        self.conns = []
        threading.Thread(target=self.serve, daemon=True).start()

    def device(self):
        return {"id": "finto", "name": self.name, "model": "Prova", "host": "127.0.0.1", "port": self.port}

    def serve(self):
        while True:
            try:
                c, who = self.server.accept()
                threading.Thread(target=self.talk, args=(self.tls.wrap_socket(c, server_side=True),), daemon=True).start()
            except OSError:
                if self.server.fileno() < 0:
                    return

    def close(self):
        self.server.close()
        for c in self.conns:
            c.close()

    def status(self):
        apps = [{"appId": t.PLAYER, "transportId": "web-1", "sessionId": "sess-1", "displayName": "Default Media Receiver"}] if self.app else []
        return {"type": "RECEIVER_STATUS", "status": {"applications": apps, "volume": {"level": self.level, "muted": False}}}

    def talk(self, c):
        self.conns.append(c)
        joined = set()

        def send(source, space, body, to="sender-0"):
            c.sendall(t.write(source, to, space, json.dumps(body)))

        def exactly(n):
            b = b""
            while len(b) < n:
                part = c.recv(n - len(b))
                if not part:
                    raise OSError
                b += part
            return b

        def media(state, request=0, **more):
            send("web-1", t.MEDIA, {"type": "MEDIA_STATUS", "requestId": request, "status": [{"mediaSessionId": self.media, "playerState": state} | more]}, "*" if not request else "sender-0")
        try:
            while True:
                m = t.read(exactly(struct.unpack(">I", exactly(4))[0]))
                source, to, space, j = *m[:3], json.loads(m[3])
                what, request = j["type"], j.get("requestId", 0)
                if what != "PING":
                    self.heard.append(what)
                    print(time.strftime("%H:%M:%S"), what, j.get("volume") or j.get("media", {}).get("contentId", ""), flush=True)
                # Come quelli veri: prima ci si presenta, se no non risponde.
                if what == "CONNECT":
                    joined.add(to)
                elif to not in joined:
                    continue
                elif what == "PING":
                    send(to, space, {"type": "PONG"})
                elif what == "LAUNCH":
                    self.app = j["appId"] == t.PLAYER
                    send(t.IT, space, self.status() | {"requestId": request})
                elif what == "SET_VOLUME":
                    self.level = j["volume"]["level"]
                    send(t.IT, space, self.status() | {"requestId": request})
                elif what == "STOP" and space == t.RECEIVER:
                    self.app, self.playing = False, None
                    send(t.IT, space, self.status() | {"requestId": request})
                elif what == "STOP":
                    self.playing = None
                    media("IDLE", request, idleReason="CANCELLED")
                elif what == "LOAD":
                    if self.playing:
                        media("IDLE", idleReason="INTERRUPTED")
                    self.media += 1
                    url = j["media"]["contentId"]
                    try:
                        with rete.get(url, 8) as r:
                            good = len(r.read(4000)) > 100 and "html" not in (r.headers.get("Content-Type") or "")
                    except (OSError, ValueError):
                        good = False
                    if good:
                        self.playing = url
                        media("BUFFERING", request)
                        media("PLAYING")
                    else:
                        send("web-1", t.MEDIA, {"type": "LOAD_FAILED", "requestId": request})
        except (OSError, struct.error, TypeError, ValueError):
            pass  # anche i telefoni di casa vengono a chiedere chi e', in binario

    def packet(self, address):
        """La risposta mDNS di uno vero: PTR, e in piu' SRV, TXT e A."""
        me, host = f"finto-1.{t.TYPE}", "finto-1.local"
        text = b"".join(bytes([len(x)]) + x for x in (b"id=finto", b"fn=" + self.name.encode(), b"md=Prova"))
        row = lambda name, what, data: t._name(name) + struct.pack(">2HIH", what, 1, 120, len(data)) + data
        return struct.pack(">6H", 0, 0x8400, 0, 1, 0, 3) + row(t.TYPE, 12, t._name(me)) + row(me, 33, struct.pack(">3H", 0, 0, self.port) + t._name(host)) \
            + row(me, 16, text) + row(host, 1, socket.inet_aton(address))

    def announce(self):
        """Si fa trovare nella rete vera."""
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as u:
            u.connect(("192.0.2.1", 9))  # non manda niente: dice solo da quale scheda si esce
            address = u.getsockname()[0]
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        s.bind(("", 5353))
        s.setsockopt(socket.IPPROTO_IP, socket.IP_ADD_MEMBERSHIP, socket.inet_aton("224.0.0.251") + socket.inet_aton(address))
        s.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_IF, socket.inet_aton(address))
        print(f"{self.name}: {address}:{self.port}", flush=True)
        while True:
            b, who = s.recvfrom(9000)
            if b"_googlecast" in b and not b[2] & 0x80:
                print("cercato da", who[1] == 5353 and "telefono" or "PC", flush=True)
                s.sendto(self.packet(address), t.GROUP if who[1] == 5353 else who)


if __name__ == "__main__":
    Fake(sys.argv[1] if len(sys.argv) > 1 else "Salotto finto", "0.0.0.0").announce()
