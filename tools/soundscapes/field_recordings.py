#!/usr/bin/env python3
"""
Builds MindPill's nature loops from real field recordings released under CC0 (public domain) on
Freesound, and writes them to app/src/main/res/raw/nature_<slot>.ogg. See SOURCES.md for each
recording's author, page and licence.

This is a developer tool: it downloads the recordings' high-quality previews once into a cache
folder (the app itself has no INTERNET permission and only ever plays the bundled files).

For every slot it:
  1. decodes the recording(s) to 44.1 kHz stereo,
  2. removes sub-sonic rumble and hum with a gentle high-pass,
  3. picks the steadiest stretch of the recording (no sudden events),
  4. turns it into a seamless loop by cross-fading the tail into the head (equal power),
  5. evens out loudness across slots (RMS target, soft peak limit at -1.5 dBFS),
  6. encodes OGG Vorbis q5 (~160 kbit/s), which Android decodes in its media framework.

    python3 tools/soundscapes/field_recordings.py [slot ...]

Brown Noise is synthesised (it is noise by definition): see generate.py.
"""

import os
import subprocess
import sys
import tempfile
import urllib.request
import wave

import numpy as np

SR = 44_100
ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
OUT_DIR = os.path.join(ROOT, "app", "src", "main", "res", "raw")
CACHE = os.environ.get("MINDPILL_SOUND_CACHE", os.path.join(tempfile.gettempdir(), "mindpill-field-recordings"))

# Freesound sound id -> preview URL (the full-length high-quality preview of each CC0 recording).
RECORDINGS = {
    166917: "https://cdn.freesound.org/previews/166/166917_2365318-hq.ogg",   # rain1.wav · sonitusetaudio
    725603: "https://cdn.freesound.org/previews/725/725603_15753134-hq.ogg",  # Rain Falling On The Greenhouse · WhiteNoiseSleeper
    458711: "https://cdn.freesound.org/previews/458/458711_2841496-hq.ogg",   # Waterfall · Fabrizio84
    135193: "https://cdn.freesound.org/previews/135/135193_1661766-hq.ogg",   # Wind in the bush, top of Kitt Peak · felix.blume
    573080: "https://cdn.freesound.org/previews/573/573080_1149179-hq.ogg",   # Dawn Chorus Birdsong · squashy555
    463250: "https://cdn.freesound.org/previews/463/463250_7482766-hq.ogg",   # Beach Waves 04 · DylanTheFish
    333221: "https://cdn.freesound.org/previews/333/333221_2098408-hq.ogg",   # Night Crickets Back Porch · hdfreema
}

# slot: dict(layers=[(sound id, gain dB, high-pass Hz)], seconds, fade, rms dBFS, wide)
SLOTS = {
    # A close, bright patter layered over a dense roar of rain on a roof: heavy, but not harsh.
    "heavy_rain": dict(layers=[(166917, 0.0, 45), (725603, -5.0, 150)], seconds=120, fade=4, rms=-21.0),
    # Dual-mono recording: left and right come from different moments, which makes a wide,
    # natural stereo field without the comb filtering of delay tricks.
    "waterfall": dict(layers=[(458711, 0.0, 30)], seconds=120, fade=4, rms=-21.0, wide=True),
    "mountain_wind": dict(layers=[(135193, 0.0, 30)], seconds=110, fade=5, rms=-23.0),
    "morning_birds": dict(layers=[(573080, 0.0, 120)], seconds=120, fade=4, rms=-25.0),
    "ocean_waves": dict(layers=[(463250, 0.0, 35)], seconds=120, fade=6, rms=-21.0),
    "night_crickets": dict(layers=[(333221, 0.0, 220)], seconds=120, fade=4, rms=-25.0),
}
PEAK_DBFS = -1.5


def fetch(sound_id):
    os.makedirs(CACHE, exist_ok=True)
    path = os.path.join(CACHE, f"{sound_id}.ogg")
    if not os.path.exists(path):
        req = urllib.request.Request(RECORDINGS[sound_id], headers={"User-Agent": "Mozilla/5.0"})
        with urllib.request.urlopen(req, timeout=300) as r, open(path + ".part", "wb") as f:
            f.write(r.read())
        os.replace(path + ".part", path)
    return path


def decode(path):
    raw = subprocess.run(
        ["ffmpeg", "-loglevel", "error", "-i", path, "-f", "s16le", "-ac", "2", "-ar", str(SR), "-"],
        capture_output=True, check=True,
    ).stdout
    return np.frombuffer(raw, "<i2").reshape(-1, 2).T.astype(np.float64) / 32768.0


def highpass(x, fc, order=2):
    n = x.shape[-1]
    pad = SR  # zero padding keeps the filter from wrapping around
    f = np.fft.rfftfreq(n + pad, 1 / SR)
    with np.errstate(divide="ignore"):
        g = 1 / np.sqrt(1 + (fc / np.maximum(f, 1e-3)) ** (2 * order))
    g[0] = 0
    y = np.fft.irfft(np.fft.rfft(np.pad(x, ((0, 0), (0, pad))), axis=-1) * g, n + pad, axis=-1)
    return y[:, :n]


def steadiest_start(x, length):
    """Start (samples) of the [length]-sample window whose 1 s loudness varies least."""
    mono = x.mean(axis=0)
    secs = len(mono) // SR
    db = 20 * np.log10(np.sqrt(np.mean(mono[: secs * SR].reshape(secs, SR) ** 2, axis=1)) + 1e-9)
    span = length // SR + 1
    if secs <= span:
        return 0
    starts = range(0, secs - span)
    # Skip the first and last seconds of the file (handling noise, fades).
    best = min((s for s in starts if s >= 2 and s + span <= secs - 2), key=lambda s: db[s:s + span].std(), default=0)
    return best * SR


def make_loop(seg, length, fade):
    """seg has length + fade samples; the tail is cross-faded into the head, equal power."""
    out = seg[:, :length].copy()
    t = np.linspace(0, 1, fade, endpoint=False)
    out[:, :fade] = seg[:, :fade] * np.sqrt(t) + seg[:, length:length + fade] * np.sqrt(1 - t)
    return out


def soft_limit(x, ceiling):
    """Leaves everything below 70% of the ceiling untouched and rounds off rare peaks above it."""
    knee = 0.7 * ceiling
    a = np.abs(x)
    over = a > knee
    y = x.copy()
    y[over] = np.sign(x[over]) * (knee + (ceiling - knee) * np.tanh((a[over] - knee) / (ceiling - knee)))
    return y


def build(slot, cfg):
    length = cfg["seconds"] * SR
    fade = cfg["fade"] * SR
    mix = np.zeros((2, length))
    for sound_id, gain_db, hp in cfg["layers"]:
        x = highpass(decode(fetch(sound_id)), hp)
        need = length + fade
        if cfg.get("wide"):
            mono = x.mean(axis=0)
            half = len(mono) // 2
            if half < need:
                raise SystemExit(f"{slot}: recording too short for a wide loop")
            # Two independent stretches of the same steady recording, one per ear.
            left = mono[:half]
            right = mono[half:half * 2]
            s_l = steadiest_start(np.stack([left, left]), need)
            s_r = steadiest_start(np.stack([right, right]), need)
            seg = np.stack([left[s_l:s_l + need], right[s_r:s_r + need]])
        else:
            if x.shape[1] < need:
                raise SystemExit(f"{slot}: recording {sound_id} is shorter than {need / SR:.0f} s")
            s = steadiest_start(x, need)
            seg = x[:, s:s + need]
        mix += 10 ** (gain_db / 20) * make_loop(seg, length, fade)
    mix -= mix.mean(axis=1, keepdims=True)
    ceiling = 10 ** (PEAK_DBFS / 20)
    mix *= 10 ** (cfg["rms"] / 20) / (np.sqrt(np.mean(mix ** 2)) + 1e-12)
    mix = soft_limit(mix, ceiling)
    return mix


def write_ogg(slot, stereo):
    os.makedirs(OUT_DIR, exist_ok=True)
    pcm = (np.clip(stereo.T, -1, 1) * 32767).astype("<i2")
    out = os.path.join(OUT_DIR, f"nature_{slot}.ogg")
    with tempfile.TemporaryDirectory() as tmp:
        wav_path = os.path.join(tmp, f"{slot}.wav")
        with wave.open(wav_path, "wb") as w:
            w.setnchannels(2)
            w.setsampwidth(2)
            w.setframerate(SR)
            w.writeframes(pcm.tobytes())
        subprocess.run(
            ["ffmpeg", "-loglevel", "error", "-y", "-i", wav_path, "-map_metadata", "-1", "-fflags", "+bitexact",
             "-c:a", "libvorbis", "-q:a", "5", out],
            check=True,
        )
    return out


def main(slots):
    for slot, cfg in SLOTS.items():
        if slots and slot not in slots:
            continue
        mix = build(slot, cfg)
        path = write_ogg(slot, mix)
        rms = 20 * np.log10(np.sqrt(np.mean(mix ** 2)))
        print(f"{slot:15s} {os.path.getsize(path) / 1e6:5.2f} MB  {mix.shape[1] / SR:.0f} s  rms {rms:6.1f} dBFS  "
              f"peak {20 * np.log10(np.abs(mix).max()):5.1f} dBFS")


if __name__ == "__main__":
    main(set(sys.argv[1:]))
