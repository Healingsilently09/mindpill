#!/usr/bin/env python3
"""
Synthesises nature loops for app/src/main/res/raw. Brown Noise is always built here (it is noise
by definition). The other loops ship as real CC0 field recordings (see field_recordings.py and
SOURCES.md); the synthetic versions below are a fallback that can be written into the same slots
when the recordings can't be fetched.

Each loop is 90 s of 44.1 kHz stereo built from several independent layers (beds, droplets,
turbulence, gusts, individual birds at different distances), placed in a shared outdoor reverb.
Everything is generated *circularly* (FFT-shaped noise, wrap-around event placement and circular
convolution), so the last sample flows straight into the first: the loop has no seam to hide.

Deterministic (fixed seeds). Needs numpy and ffmpeg with libvorbis:

    python3 tools/soundscapes/generate.py              # brown_noise only
    python3 tools/soundscapes/generate.py --synth-all  # also overwrite the recorded slots
    python3 tools/soundscapes/generate.py heavy_rain   # one slot
"""

import os
import subprocess
import sys
import tempfile
import wave

import numpy as np

SR = 44_100
SECONDS = 90
N = SR * SECONDS
HOP = 1_000  # divides N exactly, so frame-based layers wrap cleanly
FRAME = 4 * HOP
FREQS = np.fft.rfftfreq(N, 1 / SR)

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
OUT_DIR = os.path.join(ROOT, "app", "src", "main", "res", "raw")


# ---- Building blocks --------------------------------------------------------------------------

def gauss_oct(f, centre, width_oct):
    """A bump centred on [centre] Hz, [width_oct] octaves wide (log-frequency Gaussian)."""
    with np.errstate(divide="ignore"):
        d = np.log2(np.maximum(f, 1e-3) / centre)
    return np.exp(-0.5 * (d / width_oct) ** 2)


def highpass(f, fc, order=2):
    with np.errstate(divide="ignore"):
        r = np.where(f > 0, fc / np.maximum(f, 1e-3), np.inf)
    return 1 / np.sqrt(1 + r ** (2 * order))


def lowpass(f, fc, order=2):
    return 1 / np.sqrt(1 + (f / fc) ** (2 * order))


def shaped_noise(rng, mag, n=N):
    """Gaussian noise with spectrum |mag|, periodic over n samples (a perfect loop)."""
    spec = (rng.normal(size=len(mag)) + 1j * rng.normal(size=len(mag))) * mag
    spec[0] = 0
    x = np.fft.irfft(spec, n)
    return x / (x.std() + 1e-12)


def filt(x, mag_fn):
    """Circular frequency-domain filter for whole-loop buffers."""
    f = np.fft.rfftfreq(len(x), 1 / SR)
    return np.fft.irfft(np.fft.rfft(x) * mag_fn(f), len(x))


def filt_event(x, mag_fn, pad=2_048):
    """Linear (zero-padded) frequency-domain filter for short one-off sounds."""
    y = np.concatenate([x, np.zeros(pad)])
    f = np.fft.rfftfreq(len(y), 1 / SR)
    return np.fft.irfft(np.fft.rfft(y) * mag_fn(f), len(y))


def slow_env(rng, lo_hz, hi_hz, n=N):
    """Smooth, random, zero-mean unit-std modulation that loops seamlessly."""
    band = ((FREQS >= lo_hz) & (FREQS <= hi_hz)).astype(float) if n == N else None
    if band is None:
        f = np.fft.rfftfreq(n, 1 / SR)
        band = ((f >= lo_hz) & (f <= hi_hz)).astype(float)
    return shaped_noise(rng, band, n)


def place(buf, start, sig):
    """Adds sig into buf at start, wrapping around the loop boundary."""
    idx = (start + np.arange(len(sig))) % buf.shape[-1]
    np.add.at(buf, idx, sig)


def place_stereo(bus, start, mono, pan, gain=1.0):
    """Constant-power pan in [-1, 1] plus a tiny interaural delay for a natural image."""
    theta = (pan + 1) * np.pi / 4
    delay = int(abs(pan) * 0.00035 * SR)
    left, right = np.cos(theta) * gain, np.sin(theta) * gain
    place(bus[0], start + (delay if pan > 0 else 0), mono * left)
    place(bus[1], start + (delay if pan < 0 else 0), mono * right)


def stereo_noise(rng, mag, correlation):
    common = shaped_noise(rng, mag)
    a = np.sqrt(correlation)
    b = np.sqrt(1 - correlation)
    return np.stack([a * common + b * shaped_noise(rng, mag), a * common + b * shaped_noise(rng, mag)])


def reverb(rng, bus, rt60, predelay=0.012, brightness=4_000):
    """Diffuse outdoor tail: decorrelated decaying noise per ear, darker as it fades, circular."""
    length = int(SR * min(rt60 * 1.3, 4.0))
    t = np.arange(length) / SR
    out = np.zeros_like(bus)
    for ch in range(2):
        n = rng.normal(size=length)
        dark = filt_event(n, lambda f: lowpass(f, brightness), pad=0)[:length]
        ir = 0.35 * n * 10 ** (-3 * t / (rt60 * 0.35)) + dark * 10 ** (-3 * t / rt60)
        ir[: int(predelay * SR)] = 0
        ir /= np.sqrt(np.sum(ir ** 2)) + 1e-12
        ir_full = np.zeros(bus.shape[-1])
        ir_full[:length] = ir
        out[ch] = np.fft.irfft(np.fft.rfft(bus[ch]) * np.fft.rfft(ir_full), bus.shape[-1])
    return out


def sparse_impulses(rng, rate_per_s, density_env=None, alpha=2.6):
    """Poisson clicks with a heavy-tailed size distribution: many tiny, a few big."""
    count = rng.poisson(rate_per_s * SECONDS)
    pos = rng.integers(0, N, size=count)
    amp = (np.minimum(rng.pareto(alpha, size=count), 3.0) + 0.05) * rng.choice([-1, 1], size=count)
    if density_env is not None:
        keep = rng.random(count) < density_env[pos]
        pos, amp = pos[keep], amp[keep]
    out = np.zeros(N)
    np.add.at(out, pos, amp)
    return out


def circ_conv(x, kernel):
    k = np.zeros(len(x))
    k[: len(kernel)] = kernel
    return np.fft.irfft(np.fft.rfft(x) * np.fft.rfft(k), len(x))


def noise_burst(rng, ms, lo, hi, decay_ms):
    n = max(8, int(SR * ms / 1000))
    t = np.arange(n) / SR
    burst = rng.normal(size=n) * np.exp(-t / (decay_ms / 1000))
    burst[: min(16, n)] *= np.linspace(0, 1, min(16, n))
    return filt_event(burst, lambda f: highpass(f, lo) * lowpass(f, hi), pad=256)


# ---- Sounds -----------------------------------------------------------------------------------

def brown_noise(rng):
    """Deep, soft 1/f^2 noise with no sub-sonic rumble or hiss; wide but stable stereo."""
    f = FREQS
    mag = highpass(f, 36, order=2) / np.maximum(f, 1.0) * lowpass(f, 3_200, order=2)
    x = stereo_noise(rng, mag, correlation=0.55)
    breathe = 1 + 0.035 * slow_env(rng, 0.02, 0.09)
    return x * breathe, 0.0, None


def rain(rng):
    f = FREQS
    intensity = 1 + 0.13 * slow_env(rng, 0.012, 0.08) + 0.04 * slow_env(rng, 0.2, 0.8)

    # 1. Distant wash: countless drops far away merge into a soft, airy hiss with some body.
    wash_mag = (
        gauss_oct(f, 3_400, 1.1) * 0.8
        + gauss_oct(f, 1_300, 1.2) * 0.75
        + gauss_oct(f, 380, 1.1) * 0.3
    ) * highpass(f, 70) * lowpass(f, 9_500, 2)
    wash = stereo_noise(rng, wash_mag, correlation=0.25) * intensity * 0.55

    # 2. Patter: thousands of individual drops on leaves, ground and puddles (three drop sizes).
    patter = np.zeros((2, N))
    kinds = [
        (520, 1.4, 2_500, 8_500, 0.6),  # tiny ticks on leaves
        (180, 4.0, 1_000, 6_000, 1.4),  # splats on ground
        (40, 9.0, 450, 3_200, 1.6),  # heavier drops into puddles
    ]
    density = np.clip(0.75 + 0.6 * (intensity - 1), 0.2, 1.0)
    variants = 8  # every drop shape differs, so the patter never takes on a pitch
    for rate, decay, lo, hi, gain in kinds:
        for ch in range(2):
            spec = np.zeros(N // 2 + 1, complex)
            for _ in range(variants):
                kernel = noise_burst(rng, decay * 6, lo * rng.uniform(0.8, 1.25), hi * rng.uniform(0.8, 1.2), decay * rng.uniform(0.7, 1.4))
                kernel /= np.sqrt(np.sum(kernel ** 2)) + 1e-12
                k = np.zeros(N)
                k[: len(kernel)] = kernel
                spec += np.fft.rfft(sparse_impulses(rng, rate / variants, density)) * np.fft.rfft(k)
            patter[ch] += gain * np.fft.irfft(spec, N)
    patter *= 0.9 / (patter.std() + 1e-12)

    # 3. Close drips: a few nearby drops with the tiny rising "plip" of an air bubble.
    drips = np.zeros((2, N))
    for _ in range(int(2.5 * SECONDS)):
        dur = rng.uniform(0.012, 0.035)
        n = int(dur * SR)
        t = np.arange(n) / SR
        f0 = rng.uniform(1_400, 3_800)
        freq = f0 * (1 + rng.uniform(0.3, 1.1) * t / dur)
        phase = 2 * np.pi * np.cumsum(freq) / SR
        env = np.exp(-t / (dur * 0.3)) * np.minimum(1, t * SR / 24)
        plip = np.sin(phase) * env * 0.35 + noise_burst(rng, dur * 1000, 900, 9_000, 2.5)[:n] * 0.9
        place_stereo(drips, int(rng.integers(0, N)), plip, rng.uniform(-0.9, 0.9), rng.uniform(0.05, 0.4))
    drips *= 0.5 / (np.abs(drips).max() + 1e-12)

    # 4. Body: a low, soft roar of rain on the wider landscape.
    body = stereo_noise(rng, gauss_oct(f, 160, 1.0) * highpass(f, 40), correlation=0.5) * 0.12 * intensity

    dry = wash + patter * 0.55 + drips + body
    wet = reverb(rng, patter * 0.55 + drips, rt60=0.9, brightness=5_000)
    return dry, 0.22, wet


def waterfall(rng):
    f = FREQS
    surge = 1 + 0.08 * slow_env(rng, 0.015, 0.12)

    # Deep plunge-pool roar, a broad mid-range rush, and bright spray, each churning on its own.
    low = stereo_noise(rng, gauss_oct(f, 110, 1.3) * highpass(f, 28), correlation=0.6)
    mid = stereo_noise(rng, gauss_oct(f, 850, 1.5) * highpass(f, 60), correlation=0.35)
    spray = stereo_noise(rng, gauss_oct(f, 5_000, 1.0) * lowpass(f, 12_000, 3), correlation=0.15)
    churn_mid = 1 + 0.16 * slow_env(rng, 1.5, 7.0)
    churn_spray = 1 + 0.28 * slow_env(rng, 3.0, 14.0)
    churn_low = 1 + 0.06 * slow_env(rng, 0.3, 1.5)
    rush = (low * 1.0 * churn_low + mid * 0.8 * churn_mid + spray * 0.32 * churn_spray) * surge

    # Gurgles: bubbles in the pool below, each a short rising "bloop" (Minnaert resonance).
    gurgle = np.zeros((2, N))
    for _ in range(int(22 * SECONDS)):
        dur = rng.uniform(0.02, 0.07)
        n = int(dur * SR)
        t = np.arange(n) / SR
        f0 = rng.uniform(240, 1_300)
        freq = f0 * (1 + rng.uniform(0.15, 0.6) * t / dur)
        env = np.sin(np.pi * np.minimum(1, t / (dur * 0.15)) / 2) * np.exp(-t / (dur * 0.35))
        bloop = np.sin(2 * np.pi * np.cumsum(freq) / SR) * env
        place_stereo(gurgle, int(rng.integers(0, N)), bloop, rng.uniform(-0.8, 0.8), rng.uniform(0.1, 1.0))
    gurgle *= 0.12 / (gurgle.std() + 1e-12)

    dry = rush + gurgle
    wet = reverb(rng, dry, rt60=1.8, brightness=3_000)
    return dry, 0.28, wet


def stft_noise(rng, mag_for_frame):
    """Noise whose spectrum changes over time (overlap-added random-phase frames, circular)."""
    win = np.hanning(FRAME + 1)[:-1]
    freqs = np.fft.rfftfreq(FRAME, 1 / SR)
    out = np.zeros(N)
    for k in range(N // HOP):
        mag = mag_for_frame(k, freqs)
        spec = (rng.normal(size=len(freqs)) + 1j * rng.normal(size=len(freqs))) * mag
        seg = np.fft.irfft(spec, FRAME) * win
        idx = (k * HOP + np.arange(FRAME)) % N
        out[idx] += seg
    return out


def wind(rng):
    frames = N // HOP
    # Gust strength 0..1: slow swells with a faster flutter on top.
    g = slow_env(rng, 0.012, 0.09) * 0.9 + slow_env(rng, 0.25, 1.2) * 0.22
    g = 1 / (1 + np.exp(-1.6 * g))
    g = 0.12 + 0.88 * (g - g.min()) / (g.max() - g.min())  # never fully still
    g_frames = g[::HOP][:frames]
    lag = int(0.45 * SR / HOP)  # the gust reaches the right ear a moment later

    def layer(gf):
        def mag(k, fr):
            s = gf[k]
            fc = 170 + 560 * s ** 1.2
            body = gauss_oct(fr, fc, 0.95) * (0.18 + s ** 1.4)
            air = gauss_oct(fr, fc * 2.6, 0.7) * 0.28 * (0.1 + s)
            rumble = gauss_oct(fr, 55, 0.9) * 0.45 * (0.25 + s)
            whistle = gauss_oct(fr, 820 + 640 * s, 0.035) * 0.05 * max(0.0, s - 0.55)
            return (body + air + rumble + whistle) * highpass(fr, 25)
        return mag

    left, right, shared = (stft_noise(rng, layer(gf)) for gf in (g_frames, np.roll(g_frames, lag), np.roll(g_frames, lag // 2)))
    core = np.stack([0.8 * left + 0.6 * shared, 0.8 * right + 0.6 * shared])
    core /= core.std() + 1e-12

    # Leaves: a crackly high rustle that rises with each gust.
    f = FREQS
    rustle = np.zeros((2, N))
    for ch, gg in enumerate([g, np.roll(g, lag * HOP)]):
        crackle = circ_conv(np.abs(sparse_impulses(rng, 220)), np.exp(-np.arange(400) / 90.0))
        crackle /= crackle.std() + 1e-12
        hiss = shaped_noise(rng, gauss_oct(f, 4_500, 0.9) * lowpass(f, 11_000, 3))
        rustle[ch] = hiss * (0.35 + 0.65 * np.clip(crackle, 0, 4) / 4) * gg ** 2.2
    rustle *= 0.32 / (rustle.std() + 1e-12)

    dry = core + rustle
    wet = reverb(rng, rustle + core * 0.3, rt60=0.7, brightness=4_000)
    return dry, 0.12, wet


# ---- Birds ------------------------------------------------------------------------------------

def tone_glide(rng, freq_curve, amp_curve, harmonics=(1.0, 0.12, 0.035), breath=0.02):
    """A natural whistle: jittered pitch, soft harmonics and a breath of noise."""
    n = len(freq_curve)
    jitter = 1 + 0.006 * np.interp(np.arange(n), np.linspace(0, n, 6), rng.normal(size=6))
    phase = 2 * np.pi * np.cumsum(freq_curve * jitter) / SR
    out = np.zeros(n)
    for h, a in enumerate(harmonics, start=1):
        out += a * np.sin(h * phase)
    out += breath * rng.normal(size=n)
    return out * amp_curve


def envelope(n, attack=0.25, decay=1.3):
    u = np.linspace(0, 1, n, endpoint=False) + 0.5 / n
    e = u ** attack * (1 - u) ** decay
    return e / (e.max() + 1e-12)


def song_robin(rng, base):
    """3-6 caroling syllables, each its own rising/falling whistle."""
    parts = []
    for _ in range(rng.integers(3, 7)):
        dur = rng.uniform(0.09, 0.22)
        n = int(dur * SR)
        u = np.linspace(0, 1, n)
        fc = base * rng.uniform(0.85, 1.25)
        curve = fc * (1 + rng.uniform(-0.25, 0.3) * np.sin(np.pi * u) + rng.uniform(-0.2, 0.2) * (u - 0.5))
        curve *= 1 + 0.015 * np.sin(2 * np.pi * rng.uniform(25, 45) * u * dur)
        parts.append(tone_glide(rng, curve, envelope(n, 0.3, 1.1)))
        parts.append(np.zeros(int(rng.uniform(0.04, 0.09) * SR)))
    return np.concatenate(parts)


def song_trill(rng, base):
    """A fast run of 10-24 down-swept notes, swelling then fading."""
    notes = rng.integers(10, 25)
    rate = rng.uniform(13, 21)
    step = int(SR / rate)
    note_n = int(step * 0.72)
    out = np.zeros(step * notes + note_n)
    drift = np.linspace(1.0, rng.uniform(0.9, 1.0), notes)
    swell = envelope(notes, 0.6, 0.9) * 0.85 + 0.15
    for i in range(notes):
        u = np.linspace(0, 1, note_n)
        curve = base * drift[i] * (1.25 - 0.4 * u)
        out[i * step: i * step + note_n] += swell[i] * tone_glide(rng, curve, envelope(note_n, 0.2, 1.6))
    return out


def song_two_note(rng, base):
    """The clear, falling "fee-bee" whistle."""
    def note(f0, f1, dur, dip):
        n = int(dur * SR)
        u = np.linspace(0, 1, n)
        amp = envelope(n, 0.35, 0.8) * (1 - dip * np.exp(-((u - 0.5) / 0.08) ** 2))
        return tone_glide(rng, np.linspace(f0, f1, n), amp, harmonics=(1.0, 0.05), breath=0.01)
    hi = base * rng.uniform(0.98, 1.02)
    return np.concatenate([
        note(hi, hi * 0.975, rng.uniform(0.3, 0.38), 0.0),
        np.zeros(int(0.05 * SR)),
        note(hi * 0.86, hi * 0.84, rng.uniform(0.28, 0.34), 0.45),
    ])


def song_chips(rng, base):
    """A few short, bright chips."""
    parts = []
    for _ in range(rng.integers(2, 7)):
        n = int(rng.uniform(0.012, 0.025) * SR)
        u = np.linspace(0, 1, n)
        parts.append(tone_glide(rng, base * (1.5 - 0.6 * u), envelope(n, 0.15, 2.0), harmonics=(1.0, 0.3, 0.1), breath=0.05))
        parts.append(np.zeros(int(rng.uniform(0.06, 0.16) * SR)))
    return np.concatenate(parts)


def song_warble(rng, base):
    """A finch-like tumbling warble: quick, smooth jumps between pitches."""
    dur = rng.uniform(1.2, 2.2)
    n = int(dur * SR)
    knots = int(dur * rng.uniform(18, 30))
    pitches = base * rng.uniform(0.75, 1.5, size=knots)
    x = np.linspace(0, n, knots)
    curve = np.interp(np.arange(n), x, pitches)
    curve = filt_event(curve - curve.mean(), lambda f: lowpass(f, 60, 2), pad=0)[:n] + curve.mean()
    am = np.interp(np.arange(n), x, rng.uniform(0.35, 1.0, size=knots))
    return tone_glide(rng, np.maximum(curve, 800), am * envelope(n, 0.15, 0.4), harmonics=(1.0, 0.18, 0.05))


def song_coo(rng, base):
    """A distant dove: soft, low, hollow coos."""
    parts = []
    for i, (d, rel) in enumerate([(0.32, 1.0), (0.55, 1.12), (0.3, 0.97), (0.3, 0.95)]):
        n = int(d * rng.uniform(0.9, 1.1) * SR)
        u = np.linspace(0, 1, n)
        curve = base * rel * (1 + 0.05 * np.sin(np.pi * u))
        parts.append(tone_glide(rng, curve, envelope(n, 0.5, 0.9), harmonics=(1.0, 0.3, 0.12), breath=0.03))
        parts.append(np.zeros(int(rng.uniform(0.08, 0.18) * SR)))
    return np.concatenate(parts)


SPECIES = [
    # (song, base pitch range Hz, songs per minute, distance range 0=near..1=far)
    (song_robin, (2_100, 3_000), 6, (0.2, 0.6)),
    (song_robin, (2_400, 3_300), 4, (0.5, 0.9)),
    (song_trill, (3_600, 4_800), 4, (0.3, 0.8)),
    (song_two_note, (3_700, 4_100), 3, (0.3, 0.7)),
    (song_chips, (4_500, 6_000), 5, (0.1, 0.5)),
    (song_warble, (2_800, 3_800), 3, (0.4, 0.85)),
    (song_coo, (480, 620), 2, (0.75, 1.0)),
]


def birds(rng):
    f = FREQS
    # A quiet morning bed: leaves in a light breeze and the open air of the forest.
    air = stereo_noise(rng, (gauss_oct(f, 600, 1.3) * 0.6 + gauss_oct(f, 3_500, 1.0) * 0.25) * highpass(f, 60), 0.3)
    air *= (1 + 0.25 * slow_env(rng, 0.02, 0.12)) * 0.05

    dry = np.zeros((2, N))
    send = np.zeros((2, N))
    for song, (lo, hi), per_min, (dmin, dmax) in SPECIES:
        base = rng.uniform(lo, hi)
        pan = rng.uniform(-0.85, 0.85)
        dist = rng.uniform(dmin, dmax)
        # Each bird sings at irregular intervals, never on a grid.
        t = rng.uniform(0, 8) * SR
        while t < N:
            call = song(rng, base * rng.uniform(0.985, 1.015))
            near = 1 - dist
            cutoff = 4_000 + 9_000 * near
            call = filt_event(call, lambda fr: lowpass(fr, cutoff, 2) * highpass(fr, 250), pad=1_024)
            gain = (0.35 + 0.9 * near) * rng.uniform(0.75, 1.0)
            p = float(np.clip(pan + rng.normal(0, 0.05), -1, 1))
            place_stereo(dry, int(t), call, p, gain * (0.4 + 0.6 * near))
            place_stereo(send, int(t), call, p, gain * (0.25 + 0.6 * dist))
            t += rng.exponential(60 / per_min) * SR + len(call)
    wet = reverb(rng, send, rt60=1.5, brightness=3_500)
    return dry + air, 0.45, wet


# ---- Output -----------------------------------------------------------------------------------

SOUNDS = {
    # name: (builder, target RMS dBFS)
    # Order fixes each sound's random seed; keep it stable so rebuilds are byte-identical.
    "heavy_rain": (rain, -22.0),
    "waterfall": (waterfall, -21.0),
    "mountain_wind": (wind, -23.0),
    "morning_birds": (birds, -27.0),
    "brown_noise": (brown_noise, -21.0),
}
PEAK_DBFS = -1.5


def master(dry, wet_gain, wet):
    mix = dry if wet is None else dry + wet_gain * wet / (wet.std() + 1e-12) * dry.std()
    mix -= mix.mean(axis=1, keepdims=True)
    return mix


def finish(mix, rms_db):
    rms = np.sqrt(np.mean(mix ** 2))
    peak = np.abs(mix).max()
    gain = min(10 ** (rms_db / 20) / rms, 10 ** (PEAK_DBFS / 20) / peak)
    return mix * gain


def write_ogg(name, stereo):
    os.makedirs(OUT_DIR, exist_ok=True)
    pcm = (np.clip(stereo.T, -1, 1) * 32767).astype("<i2")
    with tempfile.TemporaryDirectory() as tmp:
        wav_path = os.path.join(tmp, f"{name}.wav")
        with wave.open(wav_path, "wb") as w:
            w.setnchannels(2)
            w.setsampwidth(2)
            w.setframerate(SR)
            w.writeframes(pcm.tobytes())
        out = os.path.join(OUT_DIR, f"nature_{name}.ogg")
        subprocess.run(
            ["ffmpeg", "-loglevel", "error", "-y", "-i", wav_path, "-map_metadata", "-1", "-fflags", "+bitexact",
             "-c:a", "libvorbis", "-q:a", "5", "-metadata", "ANDROID_LOOP=true", out],
            check=True,
        )
    return out


def main(args):
    names = set(SOUNDS) if "--synth-all" in args else (set(args) or {"brown_noise"})
    for i, (name, (build, rms_db)) in enumerate(SOUNDS.items()):
        if name not in names:
            continue
        rng = np.random.default_rng(20_261_128 + 97 * i)
        dry, wet_gain, wet = build(rng)
        mix = finish(master(dry, wet_gain, wet), rms_db)
        path = write_ogg(name, mix)
        seam = np.abs(mix[:, 0] - mix[:, -1]).max() / (np.abs(np.diff(mix, axis=1)).mean() + 1e-12)
        print(f"{name:12s} {os.path.getsize(path) / 1e6:5.2f} MB  peak {20 * np.log10(np.abs(mix).max()):6.1f} dBFS  seam/step {seam:4.1f}")


if __name__ == "__main__":
    main(sys.argv[1:])
