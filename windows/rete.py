"""Connessioni: come urllib, ma capisce anche i vecchi server Shoutcast, che rispondono «ICY 200 OK»."""
import http.client
import ssl
import urllib.parse
import urllib.request

VERSION = "0.1.0"
AGENT = f"OpenRadioTuner/{VERSION}"


class _Answer(http.client.HTTPResponse):
    def _read_status(self):
        if self.fp.peek(4)[:4] == b"ICY ":
            line = self.fp.readline(1000).decode("latin-1").split(None, 2)
            return "HTTP/1.0", int(line[1]), line[2].strip() if len(line) > 2 else ""
        return super()._read_status()


class _Http(http.client.HTTPConnection):
    response_class = _Answer


class _Https(http.client.HTTPSConnection):
    response_class = _Answer


class _HttpHandler(urllib.request.HTTPHandler):
    def http_open(self, req):
        return self.do_open(_Http, req)


class _HttpsHandler(urllib.request.HTTPSHandler):
    def https_open(self, req):
        return self.do_open(_Https, req, context=_TLS)


_TLS = ssl.create_default_context()


class _Redirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        if not playable(newurl):
            return None
        return super().redirect_request(req, fp, code, msg, headers, newurl)


# Niente file:// ne' ftp://: gli indirizzi vengono da un elenco pubblico.
_opener = urllib.request.OpenerDirector()
for _h in (urllib.request.ProxyHandler, _HttpHandler, _HttpsHandler, _Redirect, urllib.request.HTTPErrorProcessor, urllib.request.HTTPDefaultErrorHandler):
    _opener.add_handler(_h())


def playable(url):
    return url.lower().startswith(("http://", "https://"))


def get(url, timeout=10, headers=None):
    if not playable(url):
        raise ValueError("indirizzo non valido")
    # Spazi e lettere accentate negli indirizzi: capita.
    url = urllib.parse.quote(url, safe="%/:=&?~#+!$,;'@()*[]")
    return _opener.open(urllib.request.Request(url, headers={"User-Agent": AGENT, "Accept": "*/*", **(headers or {})}), timeout=timeout)
