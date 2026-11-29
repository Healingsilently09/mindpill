# MindPill

**Scroll on purpose.** MindPill is a 100% offline, zero-ads, privacy-first Android app that counts your Instagram Reels and YouTube Shorts (each against its own daily limit), times long YouTube videos separately, locks the feeds when you ask it to, and shields you from 18+ content.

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
| **Today** | Animated Brain Mascot and streak badge on top; below, a swipeable pager with one card per feed (Instagram Reels, YouTube Shorts), each with its own ring, "X left" and a −/+ limit adjuster, and tabs showing both counts; long-video (deep-dive) time against its own limit; quick *Lock Reels & Shorts* toggle |
| **Study Mode** | Every focus tool in one place: start a study session (Pomodoro 25, Study 45, Deep Study 60, Marathon 90 or any length) that locks Instagram Reels and YouTube Shorts and pauses counting until it ends, so nothing is miscounted while you study (long YouTube lessons stay open and don't use the deep-dive limit); one-tap focus sounds; minutes studied today, this week and your study streak; recurring focus schedules. Sessions survive restarts, show in the Dynamic Island, and can only be ended early from this tab (through Strict Lock when it's on) |
| **Block** | 24h "Your day" timeline with a **Now** marker and each feed's lock status; Night Lock (custom curfew), At My Limit (each feed locks at its own limit), Cooldown ("X reels every Y hours"), Strict Lock (30-second breathing countdown before anything can be switched off) |
| **Clock** | Smart Alarms (gentle volume, dismiss challenges), one-tap everyday timers (study timers moved to Study Mode), world clock, all offline |
| **Calm** | Two-layer mixer: 10 Solfeggio tones (174–963 Hz) and 4 binaural beats (40 Hz gamma, 10 Hz alpha, 6 Hz theta, 2 Hz delta) over 7 nature loops (Heavy Rain, Waterfall, Mountain Wind, Morning Birds, Ocean Waves, Night Crickets: real CC0 field recordings, plus Brown Noise), with a sleep timer. Previous/Next steps through the sounds, and the 2-minute loop can be scrubbed from the system media controls or the Dynamic Island. Sources: [`tools/soundscapes/SOURCES.md`](tools/soundscapes/SOURCES.md) |
| **Battle** | Offline solo discipline challenges, milestone badges, a daily-goal streak tracker |
| **Progress** | Daily/Weekly toggle, date switcher, hourly or daily bar chart, Instagram Reels and YouTube Shorts counts against their own limits, short-video and long-video time, Instagram vs YouTube breakdown, 7-day streak circles |
| **Settings** | Appearance (System/Day/Night, Glass translucency slider from Clear to Frosted), separate Instagram Reels and YouTube Shorts limits, deep-dive limit, floating pill size, Dynamic Island mode (Native / Overlay / Off), mood preview, permission wizard, Uninstall Protection, optional PIN, 18+ Shield (custom keywords and domains, strict countdown lock) |

The tabs sit in one swipeable pager: swipe the content, tap a tab, or drag along the tab bar, whose sage pill follows your finger. Each tab keeps its scroll position and state while you're away. The look is a calm Soft Beige and Sage Green palette (an olive-charcoal night in Night mode) on Liquid Glass surfaces.

The **Brain Mascot** changes mood with the share of a daily limit you've used, following whichever feed is closer to its own limit: Happy (under 50%), Focused (50–79%), Worried (80–99%), Dizzy (100% and over). Streaks and challenges use both limits combined as the daily goal.

**Counting is rewatch-proof.** Only reels and shorts you newly watch count:

- Each feed tracks your position in both directions, so scrolling back to rewatch (5 → 6 → 5 → 6) never adds to the count. Going back never lowers it either, so a limit can't be scrolled away.
- The pagers' recycled positions can't freeze the count. Where the reel's creator and caption can be read, they confirm new vs. already-seen reels (kept only as one-way hashes).
- **Ads** ("Sponsored", "Ad", advertiser buttons) keep their place in the feed but never count. Creator posts marked "Paid partnership" are still reels and do count.
- Only the full-screen Reels/Shorts pager counts, and only cards with a video player. Comment sheets, share rows, profile grids, home feeds, sideways carousels and photo posts don't count, and notifications are never read. A missing player only counts as "not a video" once that app has recently shown players on most cards, so an app update can't freeze counting.
- A heads-up notification or the notification shade over the feed doesn't stall counting: the feed is checked in Instagram's or YouTube's own window, not whichever window is on top.
- Memory survives comment and share sheets and a restart of MindPill's service (it's saved to app storage), and resets when you leave Instagram or YouTube.

**Dynamic Island** (Settings → Dynamic Island) shows running habit timers and Calm audio as a live activity, in exactly one place:

| Mode | What you get |
| --- | --- |
| **System** (default on Android 16+) | The phone's own surfaces: Android 16 Live Updates for timers, and for Calm a full media session with MediaStyle (title, MindPill artwork, playing/paused state, a seekable progress bar, Play/Pause, Previous/Next, Stop), drawn natively by system media controls and OEM islands such as Samsung's Now Bar, Xiaomi's HyperIsland, OPPO/OnePlus/Realme Fluid Cloud and vivo's Origin Island |
| **Overlay** (default before Android 16) | MindPill's own capsule at the top centre, placed below the status bar and any camera cutout (with extra padding, and the cutout read from several sources because OEMs report it differently) and clear of the Brain Pill; tap to expand Play/Pause/Stop, and for Calm also Previous/Next and a scrub bar. Notifications stay plain so the phone's own island never shows the same thing twice |
| **Off** | Plain notifications only |

### Services

- **`MindPillAccessibilityService`** finds the Reels/Shorts pagers by view id and counts one reel each time the pager settles on a new item, with a debounce fallback. It also measures watch time, enforces active Block locks (presses Back and shows a full-screen overlay), and runs the 18+ Shield. The Shield checks browser address bars (Chrome, Edge, Brave, Samsung Internet, Firefox, Opera, DuckDuckGo, Vivaldi, Kiwi and others), window titles and in-app WebViews against a built-in offline blocklist, then shows a **Breathe & Refocus** overlay.
- **`FloatingOverlayService`** shows a draggable Brain pill while Reels/Shorts are on screen, with the count and limit of the feed on screen only (Instagram on Reels, YouTube on Shorts). Tap it to open the app. It runs as a `specialUse` foreground service with a silent, minimum-importance notification.
- **`DynamicIsland`** drives the Overlay-mode capsule from live timer and Calm state (no polling; a 1-second tick only while a countdown is visible), and tells the timer and Calm notifications which island mode is active.
- **`TimerService`** / **`CalmAudioService`** are foreground services that exist only while a timer runs or Calm audio plays. Calm streams bundled OGG loops through the platform decoder.
- **`MindPillWidgetProvider`** is a 2×2 home-screen widget showing both feeds' counts and limits, what's left today, and the streak. The card colour and mascot follow the current mood.

**Across restarts** MindPill keeps your counts, limits and settings (Room, DataStore), your running and paused habit timers (their end times keep counting while the app is closed), the last Focus & Calm mix and volumes, and the recent swipe memory.

## Permissions

| Permission | Why |
| --- | --- |
| Accessibility service | Count swipes and watch time, enforce locks, power the 18+ Shield |
| Display over other apps | Floating pill, Overlay-mode Dynamic Island |
| Usage access (optional) | Show how long Instagram/YouTube were open, from Android's own usage stats |
| Notifications / foreground service | Silent notification that keeps the pill alive; timer and Calm notifications |
| Promoted notifications (Android 16) | Live Updates for running timers in Native island mode |
| Exact alarms, full-screen intent | Smart Alarms that ring on time over the lock screen |

## Build

Requirements: JDK 17 and the Android SDK (platform 35).

```bash
./gradlew test assembleRelease
```

The optimised APK (R8-shrunk, unused resources removed, baseline profile included, signed with the standard debug signing config) is written to `app/build/outputs/apk/release/app-release.apk`; `assembleDebug` still builds an unoptimised debug APK for development. CI (`.github/workflows/build-apk.yml`) runs `test assembleRelease` on every push to `main`, checks the merged manifest for `INTERNET`, uploads `app-release.apk` as an artifact and publishes it as **MindPill.apk** on the rolling `latest` release.

## Project layout

```
app/src/main/java/com/mindpill/app/
├── domain/      Pure Kotlin: mood, schedules, block engine, streaks, challenges, swipe counting, Shield matcher,
│                clock and audio math, Dynamic Island policy and placement (unit tested)
├── data/        Room entities/DAOs, DataStore settings, repositories
├── service/     Accessibility service, overlays, floating pill, Dynamic Island, boot receiver
├── clock/       Alarms, ring screen, habit timers
├── audio/       Focus & Calm playback (tones on AudioTrack, nature loops on MediaPlayer, media session)
├── widget/      Home-screen widget
└── ui/          Jetpack Compose (Material 3) screens, components, Liquid Glass material, theme
tools/soundscapes/  Scripts that build the bundled nature loops (CC0 field recordings + synthesised brown noise)
```

Stack: Kotlin 2.0, Jetpack Compose (Material 3), Haze (live blur), Room, DataStore, AndroidX Media, AGP 8.7, Gradle 8.10. minSdk 26, target/compile SDK 35. The version is derived from git (`versionCode` = commit count, `versionName` = `1.0.<count>`).

## Notes

Instagram and YouTube change their view ids from time to time. The ids MindPill looks for are listed in one place, `service/SurfaceIds.kt`, so they're easy to update.
