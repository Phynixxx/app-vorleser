#!/usr/bin/env python3
"""Erzeugt die vier Gong-Töne der App selbst (keine fremden Samples, keine Lizenzfragen).

Aufruf im Projektordner:  python3 tools/toene.py
Braucht numpy und ffmpeg (mit libvorbis). Schreibt nach app/src/main/res/raw/gong_*.ogg.
Alle Töne: mono, 44,1 kHz, 5 ms Einblendung, Spitze bei -6 dBFS.
"""
import subprocess
import sys
from pathlib import Path

import numpy as np

SR = 44100
SPITZE = 10 ** (-6 / 20)
ZIEL = Path(__file__).resolve().parent.parent / "app" / "src" / "main" / "res" / "raw"


def zeit(sekunden):
    return np.arange(int(SR * sekunden)) / SR


def glocke(t, grund, teiltoene, start=0.0):
    """Summe gedämpfter Sinus-Teiltöne: (Faktor, Pegel, Abklingzeit in s) je Teilton."""
    sig = np.zeros_like(t)
    s = np.clip(t - start, 0, None)
    an = np.clip((t - start) / 0.003, 0, 1)  # 3 ms Einblendung, auch für später einsetzende Töne
    for faktor, pegel, tau in teiltoene:
        sig += pegel * np.sin(2 * np.pi * grund * faktor * s) * np.exp(-s / tau)
    return sig * an


def weich():
    t = zeit(1.2)
    return glocke(t, 247, [(1.0, 1.0, 0.45), (2.0, 0.35, 0.30), (2.76, 0.15, 0.20), (4.1, 0.05, 0.12)])


def zwei():
    t = zeit(1.2)
    ton = [(1.0, 1.0, 0.28), (2.0, 0.2, 0.18)]
    return glocke(t, 659, ton) + glocke(t, 523, ton, start=0.38)


def gloeckchen():
    t = zeit(0.8)
    return glocke(t, 1175, [(1.0, 1.0, 0.16), (2.76, 0.18, 0.08), (5.4, 0.04, 0.04)])


def tropfen():
    t = zeit(0.4)
    # Tonhöhe steigt schnell von 450 auf ca. 900 Hz, danach kurzes Ausklingen
    freq = 450 + 450 * (1 - np.exp(-t / 0.05))
    phase = 2 * np.pi * np.cumsum(freq) / SR
    return np.sin(phase) * np.exp(-t / 0.07)


def fertig(sig):
    n = len(sig)
    einblende = int(SR * 0.005)
    sig = sig.copy()
    sig[:einblende] *= np.linspace(0, 1, einblende)
    ausblende = int(SR * 0.03)  # kurze Ausblendung, damit das Ende sicher bei 0 liegt
    sig[n - ausblende:] *= np.linspace(1, 0, ausblende)
    return sig / np.max(np.abs(sig)) * SPITZE


def speichern(name, sig):
    ZIEL.mkdir(parents=True, exist_ok=True)
    pcm = (fertig(sig) * 32767).astype("<i2").tobytes()
    ziel = ZIEL / f"gong_{name}.ogg"
    subprocess.run(
        ["ffmpeg", "-y", "-loglevel", "error", "-f", "s16le", "-ar", str(SR), "-ac", "1", "-i", "-",
         "-c:a", "libvorbis", "-q:a", "4", str(ziel)],
        input=pcm, check=True,
    )
    print(ziel)


if __name__ == "__main__":
    for name, erzeuger in [("weich", weich), ("zwei", zwei), ("gloeckchen", gloeckchen), ("tropfen", tropfen)]:
        speichern(name, erzeuger())
    sys.exit(0)
