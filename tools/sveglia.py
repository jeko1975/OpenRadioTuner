"""Disegna il tono di riserva della sveglia: android/app/src/main/res/raw/sveglia.wav (nessun suono di altri)."""
import math
import struct
import wave
from pathlib import Path

RATE = 16000
NOTES = [(0.0, 659.3), (0.25, 784.0), (0.5, 987.8), (1.0, 659.3), (1.25, 784.0), (1.5, 987.8)]  # mi sol si, due volte


def sample(t):
    return sum(math.exp(-5 * (t - at)) * min(1, (t - at) / 0.01) * (math.sin(2 * math.pi * f * t) + 0.3 * math.sin(4 * math.pi * f * t))
               for at, f in NOTES if t >= at) * 0.4


if __name__ == "__main__":
    out = Path(__file__).parent.parent / "android/app/src/main/res/raw/sveglia.wav"
    with wave.open(str(out), "wb") as w:
        w.setparams((1, 2, RATE, 0, "NONE", None))
        w.writeframes(b"".join(struct.pack("<h", int(max(-1, min(1, sample(i / RATE))) * 32000)) for i in range(3 * RATE)))
