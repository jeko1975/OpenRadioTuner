"""La sveglia su Windows: suona se il programma e' aperto e il computer acceso. Le stesse regole di RadioAlarm.kt."""
import threading
from datetime import date, datetime, timedelta

EVERY = 127
SNOOZE = 10   # minuti
LATE = 300    # il PC dormiva: se l'ora e' passata da poco suona lo stesso, se no aspetta la prossima


def following(a, now):
    """La prossima volta dopo [now]; None se e' spenta o gia' passata. days: un bit per giorno dal lunedi', 0 = solo il giorno date."""
    if not a["on"]:
        return None
    at = lambda d: datetime(d.year, d.month, d.day, a["h"], a["m"])
    if not a["days"]:
        try:
            t = at(date.fromisoformat(a["date"]))
        except ValueError:
            return None
        return t if t > now else None
    days = (now.date() + timedelta(i) for i in range(8))
    return next((t for d in days if a["days"] >> d.weekday() & 1 and (t := at(d)) > now), None)


def armed(a, now):
    """Accesa: una volta sola vale per oggi o, se l'ora e' passata, per domani."""
    if a["days"]:
        return a | {"on": True, "date": ""}
    today = a | {"on": True, "date": now.date().isoformat()}
    return today if following(today, now) else today | {"date": (now.date() + timedelta(1)).isoformat()}


def snoozed(station, now):
    t = now + timedelta(minutes=SNOOZE)
    return {"id": -1, "h": t.hour, "m": t.minute, "days": 0, "on": True, "date": t.date().isoformat(), "station": station}


def clean(a):
    """Quella che arriva dalla pagina, controllata; KeyError o ValueError se non va."""
    h, m = int(a["h"]), int(a["m"])
    if not (0 <= h < 24 and 0 <= m < 60):
        raise ValueError("ora")
    return {"id": int(a["id"]), "h": h, "m": m, "days": int(a["days"]) & EVERY, "on": bool(a["on"]), "date": "", "station": a["station"]}


class Clock:
    """Guarda l'ora e chiama [ring](sveglia). Non nella pagina: ridotta a icona i suoi timer rallentano."""

    def __init__(self, alarms, ring, clock=datetime.now):
        self.alarms, self.ring, self.clock = alarms, ring, clock
        self.seen, self.news, self.closed = clock(), threading.Event(), False
        threading.Thread(target=self.run, daemon=True).start()

    def look(self):
        """Quella da suonare adesso: la piu' vicina fra quelle scadute dall'ultima occhiata, se non troppo tempo fa."""
        now = self.clock()
        since, self.seen = max(min(self.seen, now), now - timedelta(seconds=LATE)), now
        due = [(t, a) for a in self.alarms() if (t := following(a, since)) and t <= now]
        return max(due, key=lambda x: x[0])[1] if due else None

    def run(self):
        while not self.closed:
            a = self.look()
            if a:
                self.ring(a)
            self.news.wait(1)
