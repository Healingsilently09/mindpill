# Nature sound sources

Every nature loop bundled in `app/src/main/res/raw/` is either a real field recording released
under **CC0 1.0 (public domain dedication)** or, for Brown Noise, synthesised. CC0 needs no
attribution; the authors are credited here anyway. Each licence was checked on the recording's
Freesound page when the loops were built.

| Slot (`res/raw/`) | Recording | Author | Freesound | Licence |
|---|---|---|---|---|
| `nature_heavy_rain.ogg` | *rain1.wav* (close patter), layered with *Rain Falling On The Greenhouse* (dense roar, high-passed, −5 dB) | sonitusetaudio · WhiteNoiseSleeper | [166917](https://freesound.org/people/sonitusetaudio/sounds/166917/) · [725603](https://freesound.org/people/WhiteNoiseSleeper/sounds/725603/) | CC0 |
| `nature_waterfall.ogg` | *Waterfall* (dual-mono; left and right are taken from different moments for a wide field) | Fabrizio84 | [458711](https://freesound.org/people/Fabrizio84/sounds/458711/) | CC0 |
| `nature_mountain_wind.ogg` | *Wind blowing in the bush on the top of Kitt Peak mountain* | felix.blume | [135193](https://freesound.org/people/felix.blume/sounds/135193/) | CC0 |
| `nature_morning_birds.ogg` | *Dawn Chorus Birdsong* | squashy555 | [573080](https://freesound.org/people/squashy555/sounds/573080/) | CC0 |
| `nature_ocean_waves.ogg` | *Beach Waves 04.wav* | DylanTheFish | [463250](https://freesound.org/people/DylanTheFish/sounds/463250/) | CC0 |
| `nature_night_crickets.ogg` | *Night Crickets Back Porch.aiff* | hdfreema | [333221](https://freesound.org/people/hdfreema/sounds/333221/) | CC0 |
| `nature_brown_noise.ogg` | Synthesised 1/f² noise (`generate.py`) | — | — | — |

## Rebuilding

```bash
python3 tools/soundscapes/field_recordings.py   # the six recorded slots (downloads once, then cached)
python3 tools/soundscapes/generate.py           # brown noise
```

`field_recordings.py` picks the steadiest stretch of each recording (110–120 s), removes
rumble with a gentle high-pass, cross-fades the tail into the head so the loop is seamless,
evens out loudness across slots and encodes 44.1 kHz stereo OGG Vorbis (q5, ~2.5 MB each).
If the recordings can't be fetched, `generate.py --synth-all` writes synthesised versions into
the Heavy Rain, Waterfall, Mountain Wind and Morning Birds slots.

## Swapping in your own recordings

Drop any seamless 44.1 kHz stereo OGG Vorbis loop (60–180 s, under 6 MB) into one of the slots
above under the same file name. The app code doesn't change; `NatureLoopsTest` checks the
format, length and size of every slot.
