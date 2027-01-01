"""La copia delle preferite: il nostro file (JSON, lo stesso dell'app Android) e gli elenchi degli altri lettori (M3U, PLS, OPML)."""
import html
import json
import re
import urllib.parse
import uuid

import rete
from elenco import MINE

MOST = 2000
ID = re.compile(r"[A-Za-z0-9-]{1,80}")
TEXTS = ("logo", "country", "place", "codec", "tags", "site")


def clean(text, most=100):
    return " ".join(str(text or "").split())[:most]


def groups_of(value):
    """I gruppi scritti in un file o mandati dalla pagina, in ordine: [{name, ids}]."""
    out = {}
    for g in value if isinstance(value, list) else []:
        if isinstance(g, dict) and clean(g.get("name"), 40):
            out.setdefault(clean(g["name"], 40), list(dict.fromkeys(str(i) for i in g.get("ids") or [])))
    return [{"name": n, "ids": i} for n, i in out.items()]


def to_json(stations, groups):
    return json.dumps({"app": "OpenRadioTuner", "version": 1, "favorites": stations, "groups": groups}, ensure_ascii=False, indent=1)


def to_m3u(stations):
    line = lambda s: re.sub(r"[\r\n]+", " ", s)
    logo = lambda s: ' tvg-logo="%s"' % s["logo"].replace('"', "%22") if s.get("logo") else ""
    return "#EXTM3U\n" + "".join(f"#EXTINF:-1{logo(s)},{line(s['name'])}\n{line(s['url'])}\n" for s in stations)


def _host(url):
    try:
        return rete.playable(url) and urllib.parse.urlsplit(url).hostname or ""
    except ValueError:
        return ""


def _java_uuid(data):
    """UUID.nameUUIDFromBytes di Java: lo stesso elenco da' gli stessi id sul telefono."""
    import hashlib
    return uuid.UUID(bytes=hashlib.md5(data, usedforsecurity=False).digest(), version=3)


def _station(url, name, logo=""):
    if not _host(url):
        return None
    # L'id viene dall'indirizzo: riprendendo lo stesso file non si raddoppia.
    return dict(id=MINE + str(_java_uuid(url.encode())), name=clean(name) or _host(url), url=url, hls=url.split("?")[0].lower().endswith(".m3u8"),
                logo=logo if rete.playable(logo) else "", country="", place="", codec="", bitrate=0, tags="", site="")


def _ours(text):
    root = json.loads(text)
    if isinstance(root, list):
        root = {"favorites": root}
    out = []
    for o in root["favorites"]:
        if not isinstance(o, dict) or not ID.fullmatch(str(o.get("id") or "")) or not _host(str(o.get("url") or "")):
            continue
        s = {k: str(o.get(k) or "") for k in TEXTS}
        s["logo"] = s["logo"] if rete.playable(s["logo"]) else ""
        out.append(dict(id=o["id"], name=clean(o.get("name")) or _host(o["url"]), url=o["url"], hls=o.get("hls") is True,
                        bitrate=o["bitrate"] if isinstance(o.get("bitrate"), int) else 0) | s)
    return out, groups_of(root.get("groups"))


def _m3u(text):
    info = ""
    for line in map(str.strip, text.splitlines()):
        if line.upper().startswith("#EXTINF"):
            info = line
        elif line and not line.startswith("#"):
            logo = re.search(r'tvg-logo="([^"]*)"', info)
            yield _station(line, info.rpartition('",')[2] if '",' in info else info.partition(",")[2], logo[1] if logo else "")
            info = ""


def _pls(text):
    v = {k.strip().lower(): x.strip() for k, e, x in (line.partition("=") for line in text.splitlines()) if e}
    number = lambda k: int(k[4:]) if k[4:].isdigit() else 0
    for k in sorted((k for k in v if k.startswith("file")), key=number):
        yield _station(v[k], v.get("title" + k[4:], ""))


def _opml(text):
    for tag in re.findall(r"<outline\b[^>]*>", text, re.I):
        at = {k.lower(): html.unescape(a or b) for k, a, b in re.findall(r"""\b(\w+)\s*=\s*(?:"([^"]*)"|'([^']*)')""", tag)}
        yield _station(at.get("url") or at.get("xmlurl") or "", at.get("text") or at.get("title") or "", at.get("image", ""))


def read(text):
    """(stazioni, gruppi) di un file in uno di questi formati; ([], []) se non lo e'."""
    t = text.removeprefix("\ufeff").strip()
    groups = []
    try:
        if t[:10].lower() == "[playlist]":
            found = _pls(t)
        elif t[:1] in ("{", "["):
            found, groups = _ours(t)
        elif "<opml" in t.lower():
            found = _opml(t)
        else:
            found = [] if t.startswith("<") else _m3u(t)
        found = list({s["id"]: s for s in reversed(list(filter(None, found)))}.values())[::-1]
    except (ValueError, KeyError, TypeError):
        return [], []
    return found[:MOST], groups if found else []


def merge(have, groups, stations, new_groups):
    """Le preferite con in fondo quelle nuove: una gia' presente (stesso id o stesso indirizzo) resta com'e'. I gruppi la seguono."""
    ids, urls = {s["id"] for s in have}, {s["url"]: s["id"] for s in reversed(have)}
    new = list({s["url"]: s for s in reversed(stations) if s["id"] not in ids and s["url"] not in urls}.values())[::-1]
    urls |= {s["url"]: s["id"] for s in new}
    same = {s["id"]: s["id"] if s["id"] in ids else urls[s["url"]] for s in stations}
    out = {g["name"]: list(g["ids"]) for g in groups}
    for g in new_groups:
        mine = out.setdefault(g["name"], [])
        mine += [same[i] for i in g["ids"] if i in same and same[i] not in mine]
    return have + new, [{"name": n, "ids": i} for n, i in out.items()]
