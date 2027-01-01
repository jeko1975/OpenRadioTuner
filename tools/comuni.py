"""Porta alla versione Windows cio' che sta gia' nell'app Android: testi nelle cinque lingue e regole delle categorie.

Uso: python tools/comuni.py            riscrive windows/web/comuni.json
     python tools/comuni.py --controlla  esce con 1 se non e' aggiornato (lo fa la build)
"""
import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).parent.parent
APP = ROOT / "android/app/src/main"
OUT = ROOT / "windows/web/comuni.json"

# Solo su Windows, o diversi da Android.
EXTRA = {
    "en": {"cast_here": "This computer", "cast_none": "No Chromecast found: it must be on the same network as the computer", "cast_lost": "The connection with the Chromecast was lost",
           "snoozed": "Snoozed until %1$s: click to cancel",
           "alarm_note": "It plays only while this program is open and the computer is on and awake; the volume rises slowly. If the station does not answer, a tone plays instead.",
           "group_empty": "No stations in this group yet: right-click a station to add it",
           "country_auto": "Same as Windows (%1$s)", "volume": "Volume", "mute_audio": "Mute", "ok": "OK", "cancel": "Cancel", "close": "Close",
           "pick": "Click a station to listen", "no_list": "The station list cannot be reached: click to retry", "mute_since": "Not playing on %1$s · click to retry",
           "no_favorites": "No favourites yet: click the star next to a station"},
    "it": {"cast_here": "Questo computer", "cast_none": "Nessun Chromecast trovato: deve essere sulla stessa rete del computer", "cast_lost": "Il collegamento col Chromecast è caduto",
           "snoozed": "Rimandata alle %1$s: fai clic per annullare",
           "alarm_note": "Suona solo se questo programma è aperto e il computer è acceso, non in sospensione; il volume sale piano. Se la stazione non risponde suona un tono.",
           "group_empty": "In questo gruppo non c’è ancora nessuna radio: fai clic destro su una stazione per aggiungerla",
           "country_auto": "Come Windows (%1$s)", "volume": "Volume", "mute_audio": "Muto", "ok": "OK", "cancel": "Annulla", "close": "Chiudi",
           "pick": "Fai clic su una stazione per ascoltarla", "no_list": "L’elenco delle stazioni non è raggiungibile: fai clic per riprovare",
           "mute_since": "Non suonava il %1$s · fai clic per riprovare", "no_favorites": "Ancora nessun preferito: fai clic sulla stella accanto a una stazione"},
    "fr": {"cast_here": "Cet ordinateur", "cast_none": "Aucun Chromecast trouvé : il doit être sur le même réseau que l’ordinateur", "cast_lost": "La connexion avec le Chromecast est perdue",
           "snoozed": "Reportée à %1$s : cliquez pour annuler",
           "alarm_note": "Elle sonne seulement si ce programme est ouvert et l’ordinateur allumé, pas en veille ; le volume monte doucement. Si la station ne répond pas, une sonnerie la remplace.",
           "group_empty": "Aucune station dans ce groupe : clic droit sur une station pour l’ajouter",
           "country_auto": "Comme Windows (%1$s)", "volume": "Volume", "mute_audio": "Muet", "ok": "OK", "cancel": "Annuler", "close": "Fermer",
           "pick": "Cliquez sur une station pour l’écouter", "no_list": "La liste des stations est injoignable : cliquez pour réessayer",
           "mute_since": "Muette le %1$s · cliquez pour réessayer", "no_favorites": "Aucun favori : cliquez sur l’étoile à côté d’une station"},
    "de": {"cast_here": "Dieser Computer", "cast_none": "Kein Chromecast gefunden: Er muss im selben Netz wie der Computer sein", "cast_lost": "Die Verbindung zum Chromecast ist abgebrochen",
           "snoozed": "Verschoben auf %1$s: zum Abbrechen klicken",
           "alarm_note": "Er klingelt nur, wenn dieses Programm offen und der Computer an ist, nicht im Ruhezustand; die Lautstärke steigt langsam. Antwortet der Sender nicht, ertönt ein Ton.",
           "group_empty": "Noch kein Sender in dieser Gruppe: Rechtsklick auf einen Sender, um ihn hinzuzufügen",
           "country_auto": "Wie Windows (%1$s)", "volume": "Lautstärke", "mute_audio": "Stumm", "ok": "OK", "cancel": "Abbrechen", "close": "Schließen",
           "pick": "Zum Hören auf einen Sender klicken", "no_list": "Die Senderliste ist nicht erreichbar: zum Wiederholen klicken",
           "mute_since": "Am %1$s stumm · zum Wiederholen klicken", "no_favorites": "Noch keine Favoriten: auf den Stern neben einem Sender klicken"},
    "es": {"cast_here": "Este ordenador", "cast_none": "Ningún Chromecast encontrado: debe estar en la misma red que el ordenador", "cast_lost": "Se ha perdido la conexión con el Chromecast",
           "snoozed": "Aplazada a las %1$s: haz clic para cancelar",
           "alarm_note": "Suena solo si este programa está abierto y el ordenador encendido, no en suspensión; el volumen sube poco a poco. Si la emisora no responde, suena un tono.",
           "group_empty": "Aún no hay emisoras en este grupo: haz clic derecho en una para añadirla",
           "country_auto": "Como Windows (%1$s)", "volume": "Volumen", "mute_audio": "Silenciar", "ok": "Aceptar", "cancel": "Cancelar", "close": "Cerrar",
           "pick": "Haz clic en una emisora para escucharla", "no_list": "No se puede acceder a la lista de emisoras: haz clic para reintentar",
           "mute_since": "No sonaba el %1$s · haz clic para reintentar", "no_favorites": "Aún no hay favoritos: haz clic en la estrella junto a una emisora"},
}
COUNTRIES = """AD AE AF AG AI AL AM AO AQ AR AS AT AU AW AX AZ BA BB BD BE BF BG BH BI BJ BL BM BN BO BQ BR BS BT BV BW BY BZ CA CC CD CF CG CH CI CK CL CM CN
CO CR CU CV CW CX CY CZ DE DJ DK DM DO DZ EC EE EG EH ER ES ET FI FJ FK FM FO FR GA GB GD GE GF GG GH GI GL GM GN GP GQ GR GS GT GU GW GY HK HM HN HR HT HU ID IE
IL IM IN IO IQ IR IS IT JE JM JO JP KE KG KH KI KM KN KP KR KW KY KZ LA LB LC LI LK LR LS LT LU LV LY MA MC MD ME MF MG MH MK ML MM MN MO MP MQ MR MS MT MU MV MW
MX MY MZ NA NC NE NF NG NI NL NO NP NR NU NZ OM PA PE PF PG PH PK PL PM PN PR PS PT PW PY QA RE RO RS RU RW SA SB SC SD SE SG SH SI SJ SK SL SM SN SO SR SS ST SV
SX SY SZ TC TD TF TG TH TJ TK TL TM TN TO TR TT TV TW TZ UA UG UM US UY UZ VA VC VE VG VI VN VU WF WS YE YT ZA ZM ZW""".split()


def texts(folder):
    root = ET.parse(APP / f"res/{folder}/strings_radio.xml").getroot()
    clean = lambda s: re.sub(r"\\u([0-9a-fA-F]{4})", lambda m: chr(int(m[1], 16)), s).replace("\\'", "'").replace('\\"', '"').replace("\\n", "\n")
    return {e.get("name").removeprefix("radio_"): clean(e.text or "") for e in root.iter("string")}


def join(kotlin):
    """"a" + "b" di Kotlin, in una stringa sola."""
    return "".join(json.loads(f'"{p}"') for p in re.findall(r'"((?:[^"\\]|\\.)*)"', kotlin))


def build():
    code = (APP / "java/dev/openradiotuner/radio/RadioGenres.kt").read_text(encoding="utf-8")
    enum = code[code.index("enum class Genre"):code.index("private val match")]
    genres = [{"id": i, "label": label, "words": join(words)} for i, label, words in
              re.findall(r'^    ([A-Z]+)\(R\.string\.radio_(\w+), ((?:"(?:[^"\\]|\\.)*"(?:\s*\+\s*)?)+)\)', enum, re.M)]
    assert len(genres) == 15 and genres[-1]["id"] == "OTHER", [g["id"] for g in genres]
    known = dict(re.findall(r'"(\w+)" to ([A-Z]+)', code[code.index("val KNOWN"):code.index("/** Minuscole")]))
    shared = re.findall(r'"([^"]+)"', code[code.index("val SHARED"):code.index("/** Un sito con piu'")])
    style = (APP / "java/dev/openradiotuner/ui/RadioStyle.kt").read_text(encoding="utf-8")
    css = lambda v: "#FF7FA8" if v == "RadioUi.ACCENT" else "#" + v[4:10]
    styles = [{"id": i, "accent": css(a), "back": css(b), "logo": bool(l)} for i, a, b, l in
              re.findall(r'Style\("(\w+)", R\.string\.\w+, R\.string\.\w+, ([\w.]+?)(?:\.toInt\(\))?, (0x\w+)\.toInt\(\)(, true)?\)', style)]
    assert len(styles) == 22 and len(known) > 5 and len(shared) > 10
    eq = (APP / "java/dev/openradiotuner/radio/RadioEq.kt").read_text(encoding="utf-8")
    numbers = lambda t: [int(n) for n in re.findall(r"-?\d+", t)]
    bands = numbers(re.search(r"val BANDS = intArrayOf\(([^)]*)\)", eq)[1])
    presets = [{"id": i, "label": label, "gains": numbers(g)} for i, label, g in re.findall(r'Preset\("(\w+)", R\.string\.radio_(\w+), ([^)]*)\)', eq)]
    assert len(presets) == 9 and all(len(x["gains"]) == len(bands) == 7 for x in presets)
    code = (APP / "java/dev/openradiotuner/radio/RadioExtra.kt").read_text(encoding="utf-8")
    text = r'"([^"]*)",\s*'
    extra = [{"id": "app-" + i, "name": n, "url": u, "hls": True, "logo": logo, "country": c, "place": "", "codec": "AAC", "bitrate": int(b), "tags": t, "site": s}
             for i, n, c, b, t, s, u, logo in re.findall(rf'extra\({text * 3}(\d+), {text * 3}"([^"]*)"\)', code)]
    assert len(extra) == code.count(" extra(\""), extra
    langs = {"en": texts("values")} | {l: texts(f"values-{l}") for l in ("it", "fr", "de", "es")}
    for l, t in langs.items():
        assert t.keys() == langs["en"].keys(), l
    for l, t in langs.items():
        t.update(EXTRA[l])
    return json.dumps({"texts": langs, "genres": genres, "known": known, "shared": shared, "styles": styles, "bands": bands, "presets": presets, "extra": extra, "countries": COUNTRIES},
                      ensure_ascii=False, indent=1) + "\n"


if __name__ == "__main__":
    new = build()
    if "--controlla" in sys.argv:
        sys.exit(0 if OUT.exists() and OUT.read_text(encoding="utf-8") == new else "windows/web/comuni.json non e' aggiornato: python tools/comuni.py")
    OUT.write_text(new, encoding="utf-8", newline="\n")
