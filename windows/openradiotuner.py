"""OpenRadioTuner per Windows: la finestra (WebView2, gia' dentro Windows) e il server locale che la serve."""
import ctypes
import json
import os
import sys
from pathlib import Path

import webview

import server
from elenco import read_json, write_json

NAME = "OpenRadioTuner"
HERE = Path(getattr(sys, "_MEIPASS", Path(__file__).parent))
DATA = Path(os.environ.get("OPENRADIOTUNER_DATI") or Path(os.environ["LOCALAPPDATA"]) / NAME)


def windows_language():
    """Lingua e paese impostati in Windows: ("it", "IT")."""
    k = ctypes.windll.kernel32
    b = ctypes.create_unicode_buffer(85)
    lang = b.value[:2] if k.GetUserDefaultLocaleName(b, 85) else "en"
    region = b.value.rpartition("-")[2]
    g = ctypes.create_unicode_buffer(8)
    if k.GetUserDefaultGeoName(g, 8):
        region = g.value
    return lang if lang in ("it", "fr", "de", "es") else "en", region if len(region) == 2 and region.isalpha() else ""


def already_open():
    """Una sola radio alla volta: la seconda porta davanti la prima."""
    ctypes.windll.kernel32.CreateMutexW(None, False, NAME)
    if ctypes.windll.kernel32.GetLastError() != 183:
        return False
    u = ctypes.windll.user32
    w = u.FindWindowW(None, NAME)
    if w:
        if u.IsIconic(w):
            u.ShowWindow(w, 9)
        u.SetForegroundWindow(w)
    return True


def main():
    if already_open():
        return
    ctypes.windll.shell32.SetCurrentProcessExplicitAppUserModelID(NAME)
    lang, home = windows_language()
    radio = server.Radio(DATA, HERE / "web", lang, home)
    local = server.start(radio)
    place = DATA / "finestra.json"
    size = read_json(place, {})
    if size.get("w", 0) < 400 or size.get("h", 0) < 400:
        size = {"max": size.get("max", False)}
    window = webview.create_window(NAME, local.url, width=size.get("w", 1240), height=size.get("h", 780), min_size=(420, 480),
                                   maximized=size.get("max", False), background_color="#0B0E12")

    def ask_file(name):
        got = window.create_file_dialog(webview.FileDialog.SAVE, save_filename=name, file_types=(f"OpenRadioTuner (*{Path(name).suffix})",))
        return got if isinstance(got, str) else got[0] if got else None

    radio.ask_file = ask_file

    def ring(alarm):
        """La finestra torna davanti e la pagina fa il resto."""
        window.show()
        window.restore()
        window.evaluate_js(f"ring({json.dumps(alarm)})")

    radio.ring = ring
    state = {"max": size.get("max", False), "w": size.get("w", 1240), "h": size.get("h", 780)}

    def resized(w, h):
        if not state["max"] and w >= 400 and h >= 400:  # ridotta a icona misura 160x28
            state.update(w=int(w), h=int(h))

    window.events.maximized += lambda: state.update(max=True)
    window.events.restored += lambda: state.update(max=False)
    window.events.resized += resized
    window.events.closing += lambda: write_json(place, state)
    # La sveglia suona senza che nessuno abbia toccato la pagina.
    os.environ["WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS"] = "--autoplay-policy=no-user-gesture-required"
    webview.start(private_mode=False, storage_path=str(DATA / "webview"), icon=str(HERE / "openradiotuner.ico"))
    radio.close()


if __name__ == "__main__":
    main()
