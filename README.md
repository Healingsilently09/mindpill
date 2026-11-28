# MindPill

**Scroll on purpose.** MindPill is a 100% offline, zero-ads, privacy-first Android app that counts your Instagram Reels and YouTube Shorts, locks the feeds when you ask it to, and shields you from 18+ content.

- **No INTERNET permission.** The manifest strips every network permission, so nothing can leave the device.
- **On-device only.** Counts, schedules and Shield lists live in Room and DataStore. They're excluded from cloud backups and device transfer.
- **No ads, no account, no analytics.**

## Built By

<!-- ALL-CONTRIBUTORS-LIST:START - Do not remove or modify this section -->
<!-- prettier-ignore-start -->
<!-- markdownlint-disable -->
<table>
  <tbody>
    <tr>
      <td align="center" valign="top" width="14.28%"><a href="https://github.com/Healingsilently09"><img src="https://avatars.githubusercontent.com/u/350434248?v=4&s=100" width="100px;" alt="Healingsilently09"/><br /><sub><b>Healingsilently09</b></sub></a></td>
      <td align="center" valign="top" width="14.28%"><a href="https://claude.com/claude-code"><img src="https://www.google.com/s2/favicons?domain=claude.ai&sz=128" width="100px;" alt="Claude"/><br /><sub><b>Claude</b></sub></a></td>
      <td align="center" valign="top" width="14.28%"><a href="https://antigravity.google"><img src="https://www.google.com/s2/favicons?domain=antigravity.google&sz=128" width="100px;" alt="Antigravity"/><br /><sub><b>Antigravity</b></sub></a></td>
    </tr>
  </tbody>
</table>

<!-- markdownlint-restore -->
<!-- prettier-ignore-end -->

<!-- ALL-CONTRIBUTORS-LIST:END -->

## Features

| Tab | What it does |
| --- | --- |
| **Today** | Progress ring (count and "X left of limit"), animated Brain Mascot, streak badge, quick *Lock Reels & Shorts* toggle |
| **Blocks** | 24h "Your day" timeline with a **Now** marker; Night Lock (custom curfew), At My Limit, Cooldown ("X reels every Y hours"), custom focus schedules, Strict Lock (30-second breathing countdown before anything can be switched off) |
| **Battle** | Offline solo discipline challenges, milestone badges, a daily-goal streak tracker |
| **Progress** | Daily/Weekly toggle, date switcher, hourly or daily bar chart, Total Reels and Time Spent, Instagram vs YouTube breakdown, 7-day streak circles |
| **Clock** | Smart Alarms (gentle volume, dismiss challenges), one-tap habit timers, world clock, all offline |
| **Calm** | Two-layer mixer: 10 Solfeggio tones (174–963 Hz) and 4 binaural beats (40 Hz gamma, 10 Hz alpha, 6 Hz theta, 2 Hz delta) over 7 nature loops (Heavy Rain, Waterfall, Mountain Wind, Morning Birds, Ocean Waves, Night Crickets: real CC0 field recordings, plus Brown Noise), with a sleep timer. Sources: [`tools/soundscapes/SOURCES.md`](tools/soundscapes/SOURCES.md) |
| **Settings** | Daily limit, floating pill size, mood preview, permission wizard, 18+ Shield (custom keywords and domains, strict countdown lock) |

The **Brain Mascot** changes mood with the share of your daily limit you've used: Happy (under 50%), Focused (50–79%), Worried (80–99%), Dizzy (100% and over).

### Services

- **`MindPillAccessibilityService`** finds the Reels/Shorts pagers by view id and counts one reel each time the pager settles on a new item, with a debounce fallback. It also measures watch time, enforces active Block locks (presses Back and shows a full-screen overlay), and runs the 18+ Shield. The Shield checks browser address bars (Chrome, Edge, Brave, Samsung Internet, Firefox, Opera, DuckDuckGo, Vivaldi, Kiwi and others), window titles and in-app WebViews against a built-in offline blocklist, then shows a **Breathe & Refocus** overlay.
- **`FloatingOverlayService`** shows a draggable Brain pill with a live count while Reels/Shorts are on screen. Tap it to open the app. It runs as a `specialUse` foreground service with a silent, minimum-importance notification.
- **`MindPillWidgetProvider`** is a 2×2 home-screen widget showing count / limit, what's left today, and the streak. The card colour and mascot follow the current mood.

## Permissions

| Permission | Why |
| --- | --- |
| Accessibility service | Count swipes and watch time, enforce locks, power the 18+ Shield |
| Display over other apps | Floating pill |
| Usage access (optional) | Show how long Instagram/YouTube were open, from Android's own usage stats |
| Notifications / foreground service | Silent notification that keeps the pill alive |

## Build

Requirements: JDK 17 and the Android SDK (platform 35).

```bash
./gradlew test assembleRelease
```

The optimised APK (R8-shrunk, unused resources removed, baseline profile included, signed with the standard debug signing config) is written to `app/build/outputs/apk/release/app-release.apk`; `assembleDebug` still builds an unoptimised debug APK for development. CI (`.github/workflows/build-apk.yml`) runs `test assembleRelease` on every push to `main`, checks the merged manifest for `INTERNET`, uploads `app-release.apk` as an artifact and publishes it as **MindPill.apk** on the rolling `latest` release.

## Project layout

```
app/src/main/java/com/mindpill/app/
├── domain/      Pure Kotlin: mood, schedules, block engine, streaks, challenges, swipe counting, Shield matcher (unit tested)
├── data/        Room entities/DAOs, DataStore settings, repositories
├── service/     Accessibility service, overlays, floating pill, boot receiver
├── widget/      Home-screen widget
└── ui/          Jetpack Compose (Material 3) screens, components, theme
```

Stack: Kotlin 2.0, Jetpack Compose (Material 3), Room, DataStore, AGP 8.7, Gradle 8.10. minSdk 26, target/compile SDK 35.

## Notes

Instagram and YouTube change their view ids from time to time. The ids MindPill looks for are listed in one place, `service/SurfaceIds.kt`, so they're easy to update.
