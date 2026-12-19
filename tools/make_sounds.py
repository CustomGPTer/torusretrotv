#!/usr/bin/env python3
"""Makes the app's original sounds (opening sting, menu sounds and the optional menu music).

Everything is synthesised here from sine, saw and noise, so the app ships no third-party audio.
Usage: make_sounds.py <res/raw folder>
"""
import os, subprocess, sys, tempfile
import numpy as np
from scipy.signal import fftconvolve, butter, sosfilt
from scipy.io import wavfile

SR = 44100
rng = np.random.default_rng(7)

def t(sec): return np.arange(int(sec * SR)) / SR
def note(n): return 440.0 * 2 ** ((n - 69) / 12)
def env(n, a, d, s=0.0, r=0.0, hold=0.0):
    a_, d_, h_, r_ = int(a * SR), int(d * SR), int(hold * SR), int(r * SR)
    e = np.concatenate([np.linspace(0, 1, max(a_, 1)), np.linspace(1, s, max(d_, 1)), np.full(h_, s), np.linspace(s, 0, max(r_, 1))])
    return np.pad(e, (0, max(0, n - len(e))))[:n]
def lp(x, f, order=2): return sosfilt(butter(order, f, 'low', fs=SR, output='sos'), x)
def hp(x, f, order=2): return sosfilt(butter(order, f, 'high', fs=SR, output='sos'), x)
def saw(f, n, detune=0.0):
    ph = np.cumsum(np.full(n, f * (1 + detune)) / SR)
    return 2 * (ph % 1.0) - 1
def reverb(x, sec=2.2, mix=0.35, damp=5000):
    n = int(sec * SR)
    ir = rng.standard_normal(n) * np.exp(-np.linspace(0, 7, n))
    ir = lp(ir, damp)
    wet = fftconvolve(x, ir)[:len(x) + n]
    wet = np.pad(wet, (0, len(x) + n - len(wet)))
    wet /= (np.max(np.abs(wet)) + 1e-9)
    dry = np.pad(x, (0, n))
    return dry * (1 - mix) + wet * mix * np.max(np.abs(x))
def place(buf, sig, at):
    i = int(at * SR); e = min(len(buf), i + len(sig)); buf[i:e] += sig[:e - i]
def norm(x, peak=0.89): return x / (np.max(np.abs(x)) + 1e-9) * peak
def save(path, x, stereo=None):
    x = np.clip(x, -1, 1)
    data = np.stack([x, stereo if stereo is not None else x], axis=1) if stereo is not None else x
    with tempfile.NamedTemporaryFile(suffix=".wav", delete=False) as f: tmp = f.name
    wavfile.write(tmp, SR, (data * 32767).astype(np.int16))
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", tmp, "-map_metadata", "-1", "-c:a", "libvorbis", "-q:a", "6", path], check=True)
    os.remove(tmp)

def bell(f, dur, amp=1.0):
    x = t(dur)
    mod = np.sin(2 * np.pi * f * 3.5 * x) * 2.2 * np.exp(-x * 6)
    return amp * np.sin(2 * np.pi * f * x + mod) * np.exp(-x * 3.2)

def sting():
    total = 3.6; out = np.zeros(int(total * SR))
    # rising whoosh as the line of light opens
    n = int(1.7 * SR); x = np.linspace(0, 1, n)
    noise = rng.standard_normal(n)
    sweep = np.concatenate([lp(noise[i:i + 2048], 300 + 6000 * x[i] ** 2) for i in range(0, n, 2048)])[:n]
    out[:n] += sweep * (x ** 2.2) * 0.22
    # sub swell
    place(out, np.sin(2 * np.pi * 41.2 * t(1.8)) * np.linspace(0, 0.5, int(1.8 * SR)), 0.0)
    # shimmering arpeggio while the ring forms (C E G B D E G)
    for i, m in enumerate([60, 64, 67, 71, 74, 76, 79, 83]):
        place(out, bell(note(m + 12), 1.4, 0.16 - i * 0.008), 0.42 + i * 0.12)
    # the hit when light floods the ring
    hit = 1.72; dur = 1.9; n2 = int(dur * SR)
    chord = np.zeros(n2)
    for m in [48, 55, 60, 64, 67, 71, 74]:
        for d in (-0.004, 0.0, 0.005):
            chord += saw(note(m), n2, d)
    chord = lp(chord, 2600) * env(n2, 0.005, 0.25, 0.45, 1.4, 0.2) * 0.06
    place(out, chord, hit)
    boom = np.sin(2 * np.pi * (55 * np.exp(-t(1.2) * 2.5) + 30) * t(1.2)) * np.exp(-t(1.2) * 3.2) * 0.75
    place(out, boom, hit)
    sparkle = hp(rng.standard_normal(int(0.6 * SR)), 7000) * np.exp(-t(0.6) * 7) * 0.12
    place(out, sparkle, hit)
    for i, m in enumerate([84, 88, 91, 96]):
        place(out, bell(note(m), 1.2, 0.09), hit + 0.42 + i * 0.07)
    out = reverb(out, 2.4, 0.38)[:int(total * SR)]
    fade = int(0.35 * SR); out[-fade:] *= np.linspace(1, 0, fade)
    # gentle stereo width from a slightly delayed copy
    right = np.roll(out, int(0.011 * SR))
    save(os.path.join(OUT, "sting.ogg"), norm(out), norm(right))

def blip(freqs, dur, amp, shape=8.0, noise=0.0):
    x = t(dur); f = np.interp(x, np.linspace(0, dur, len(freqs)), freqs)
    ph = np.cumsum(f) / SR
    s = (np.sin(2 * np.pi * ph) + 0.25 * np.sin(4 * np.pi * ph)) * np.exp(-x * shape)
    if noise: s += hp(rng.standard_normal(len(x)), 4000) * np.exp(-x * 60) * noise
    a = int(0.002 * SR); s[:a] *= np.linspace(0, 1, a)
    return s * amp

def ui():
    save(os.path.join(OUT, "ui_move.ogg"), norm(reverb(blip([1750, 1650], 0.05, 1, 70, 0.15), 0.25, 0.12), 0.35))
    save(os.path.join(OUT, "ui_select.ogg"), norm(reverb(np.concatenate([blip([880], 0.06, 1, 25), blip([1318], 0.12, 1, 18)]), 0.5, 0.2), 0.55))
    save(os.path.join(OUT, "ui_back.ogg"), norm(reverb(np.concatenate([blip([784], 0.05, 1, 30), blip([523], 0.1, 1, 22)]), 0.4, 0.18), 0.45))
    # launching a game: a short rising swoosh into a bright chord
    n = int(0.9 * SR); x = np.linspace(0, 1, n)
    sw = np.concatenate([lp(rng.standard_normal(2048), 400 + 5000 * x[i] ** 1.5) for i in range(0, n, 2048)])[:n] * x ** 1.5 * 0.3
    ch = np.zeros(int(0.9 * SR))
    for m in [60, 64, 67, 72, 76]: ch += bell(note(m + 12), 0.9, 0.12)
    out = np.zeros(int(1.6 * SR)); place(out, sw, 0); place(out, ch, 0.5)
    save(os.path.join(OUT, "ui_launch.ogg"), norm(reverb(out, 1.2, 0.3)[:int(1.8 * SR)], 0.7))

def music():
    """A calm, original synth loop (about 46 s) for the menus; off unless turned on."""
    bpm = 84; beat = 60 / bpm; bar = beat * 4
    prog = [(57, [57, 60, 64, 67]), (53, [53, 57, 60, 64]), (48, [48, 52, 55, 59]), (55, [55, 59, 62, 66]),
            (57, [57, 60, 64, 69]), (53, [53, 57, 62, 65]), (50, [50, 53, 57, 60]), (52, [52, 56, 59, 64])]
    bars = 16; total = bars * bar
    L = np.zeros(int(total * SR) + SR * 4); R = np.zeros_like(L)
    for b in range(bars):
        root, ch = prog[b % len(prog)]
        n = int(bar * SR) + int(0.6 * SR)
        pad = np.zeros(n)
        for m in ch:
            for d in (-0.006, 0.0, 0.007): pad += saw(note(m), n, d)
        pad = lp(pad, 900 + 500 * np.sin(b / bars * np.pi)) * env(n, 0.6, 0.4, 0.8, 0.6, bar - 1.0) * 0.022
        place(L, pad, b * bar); place(R, np.roll(pad, 180), b * bar)
        # soft bass on beats 1 and 3
        for k in (0, 2):
            nb = int(beat * 1.6 * SR)
            bass = np.sin(2 * np.pi * note(root - 12) * t(beat * 1.6)) * env(nb, 0.01, 0.3, 0.5, 0.5, 0.2) * 0.16
            place(L, bass, b * bar + k * beat); place(R, bass, b * bar + k * beat)
        # plucked arpeggio, sixteenth notes in the second half of the loop
        if b >= 4:
            seq = ch + [ch[2] + 12, ch[1] + 12]
            for s in range(8):
                m = seq[(s * 3 + b) % len(seq)] + 12
                pl = bell(note(m), 0.5, 0.05)
                pan = 0.35 + 0.3 * ((s % 2) * 2 - 1) * 0.5
                place(L, pl * (1 - pan), b * bar + s * beat / 2); place(R, pl * pan, b * bar + s * beat / 2)
    # wrap the tail round to the start so it loops without a seam
    n = int(total * SR)
    L[:L.size - n] += L[n:]; R[:R.size - n] += R[n:]
    L, R = L[:n], R[:n]
    L = reverb(L, 2.0, 0.3)[:n]; R = reverb(R, 2.1, 0.3)[:n]
    peak = max(np.max(np.abs(L)), np.max(np.abs(R)))
    save(os.path.join(OUT, "music.ogg"), L / peak * 0.8, R / peak * 0.8)

if __name__ == "__main__":
    OUT = sys.argv[1]; os.makedirs(OUT, exist_ok=True)
    sting(); ui(); music()
    for f in sorted(os.listdir(OUT)): print(f, os.path.getsize(os.path.join(OUT, f)))
