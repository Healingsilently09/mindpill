# MindPill

**Scroll on purpose.** MindPill is an offline-first, zero-ads, privacy-first Android app that counts your Instagram Reels and YouTube Shorts (each against its own daily limit), times long YouTube videos separately, locks the feeds when you ask it to, and shields you from 18+ content.

- **Works fully offline.** Counting, locks, the 18+ Shield, Study Mode, Calm audio and alarms never need a network. Screen content (including browser addresses) is processed on the device and never sent anywhere.
- **Encrypted on the phone.** The database (SQLCipher, AES-256), settings and every saved state file are encrypted with keys held by the Android Keystore's secure hardware; see [Security](#security).
- **Account optional.** Without one, everything lives only on the phone (excluded from Android's own cloud backups and device transfer). Sign in with Google to back up and restore your progress, end-to-end encrypted; see [Accounts & cloud backup](#accounts--cloud-backup).
- **No microphone, camera or location.** MindPill never records audio, uses a camera or reads your location: those permissions are stripped from the app (even if a library asks for them) and CI fails the build if one ever appears. Its only sensor is the accelerometer, used just while an alarm rings for the optional flip/shake to snooze or dismiss.
- **No ads, no analytics.**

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
| **Calm** | Two-layer mixer: 10 Solfeggio tones (174–963 Hz) and 4 binaural beats (40 Hz gamma, 10 Hz alpha, 6 Hz theta, 2 Hz delta) over 7 nature loops (Heavy Rain, Waterfall, Mountain Wind, Morning Birds, Ocean Waves, Night Crickets: real CC0 field recordings, plus Brown Noise), with a sleep timer. Previous/Next steps through the sounds. The timeline in the system media controls, notification and Dynamic Island is the sleep timer when one is set (its length, time played; scrub to change when it stops; it pauses with the sound), otherwise the 2-minute nature loop. Sources: [`tools/soundscapes/SOURCES.md`](tools/soundscapes/SOURCES.md) |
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

## Accounts & cloud backup

Optional: offered as the first step of setup on first launch (**Continue with Google**, or **Continue offline** to skip), and any time later in **Settings → Account & cloud backup**:

- **Sign in with Google**, the only sign-in method: Android's Credential Manager, pick an account from the system sheet, no password and no phone number. An account made with an SMS code in an older version stays signed in and asks you to **Link Google**, which keeps the same account and backup.
- **Backup and restore by merging.** On every sign-in, on app start and when you leave the app (at most every 15 minutes), this phone's progress is merged with the account's backup, both ways. Records merge by identity, so nothing is lost or counted twice: reels and watch time are unions, finished challenge results beat in-progress ones, study days keep the fuller record, and the most recent settings edit wins. Signing out keeps everything on the phone.
- **End-to-end encrypted.** The first time you back up you choose a **backup passphrase** (or let MindPill suggest a 120-bit recovery code). The backup is compressed and sealed with AES-256-GCM on the phone, under a key derived from the passphrase (PBKDF2-HMAC-SHA256, 600,000 iterations, random salt). Firestore only ever receives ciphertext, in chunks bound to your account and to the backup version, so nobody with the database (including us) can read it, and a tampered or swapped chunk is rejected. Each new phone asks for the passphrase once; signing out forgets it. A lost passphrase can't be recovered: **Forgot it? Start a new backup** replaces the old one with this phone's data under a new passphrase.
- **What's backed up:** Reels/Shorts counts, watch time, limits and locks, focus schedules, challenges, study minutes and appearance. **Never uploaded:** the Settings & Lock PIN, your name or email (they stay with Firebase Authentication, which needs them to sign you in), and anything read from the screen.
- **Where:** Firebase Authentication and Cloud Firestore, under `users/{uid}`: a profile with only the linked sign-in methods, `backup/meta` (salt, iterations, key check, version) and `backup_chunks/*` (ciphertext). Only that user can read or write them ([`firebase/firestore.rules`](firebase/firestore.rules)). The rules enforce the exact schema: fixed field names, types and sizes (16-byte salt, at least 100,000 PBKDF2 iterations, chunks of binary data up to 700 KiB and at most 64 per backup). The backup version can only move forward, so an old backup can't be rolled back in. Chunks are write-once, and any other path is denied. `cd firebase && npm install && npm test` checks all of this against the local Firestore emulator; CI runs it too.

### Setting up the Firebase project

Accounts need a Firebase project; without one the app builds and runs with accounts switched off.

1. Create a Firebase project and add an Android app with package `com.mindpill.app`.
2. Register the signing certificate's SHA-1 and SHA-256 fingerprints (needed for Google Sign-In and App Check).
3. Enable **Authentication → Sign-in method → Google**, and make sure **Phone** is disabled: the app no longer uses SMS sign-in, and leaving it on would let anyone holding the project's public API key send SMS codes billed to your project.
4. Create a **Cloud Firestore** database and publish `firebase/firestore.rules`.
5. **App Check:** in App Check, register the Android app with **Play Integrity**, then turn on **Enforce** for Authentication and Cloud Firestore. From then on only the genuine app on a real device is served; a script holding the project's public API key is refused. Play Integrity only vouches for copies installed from Google Play, so enforce once MindPill is distributed there. Until then leave App Check in monitoring mode, or sideloaded copies (like the GitHub APK) can't sign in. Debug builds print an App Check debug token to logcat; add it under **Manage debug tokens**.
6. Download `google-services.json` and commit it as `app/google-services.json` (this repository is private, and its values ship inside every APK anyway). A base64-encoded `GOOGLE_SERVICES_JSON` repository secret, if set, overrides it in CI.
7. Under **Project settings → Your apps → Android**, add the release key's fingerprints (SHA-1 and SHA-256 of `app/mindpill-release.jks`, printed by `keytool -list -v -keystore app/mindpill-release.jks`).

## Security

MindPill runs with no server of its own. Protection on the phone:

| What | How |
| --- | --- |
| Master key | AES-256-GCM key generated inside the **Android Keystore**, in the StrongBox secure element when the phone has one, otherwise in the TEE. It can't be exported or read, even by MindPill, and is destroyed on uninstall. It wraps one random 256-bit data key, unwrapped once per launch, which seals everything below (envelope encryption: one slow hardware operation per launch, not one per file). |
| Database | **SQLCipher 4** (AES-256 on every page, HMAC-SHA512 per page). Its random 256-bit key is stored only sealed under the Keystore-wrapped data key. A database from an older version is converted in place, keeping all data. |
| Settings | Both DataStore files are sealed as a whole with AES-256-GCM (keys and values unreadable), migrated from the old plain files. |
| Saved state | Swipe memory, running timers, study log, Calm mix and the unlocked backup key: each file sealed with AES-256-GCM, bound to its own name so files can't be swapped. |
| Backups | Android cloud backup and device-to-device transfer are disabled; the account backup is end-to-end encrypted (above). Firestore keeps no disk cache. |
| Network | HTTPS only (`network_security_config.xml`): cleartext is refused for every host, and only system certificate authorities are trusted, so a user-installed certificate can't intercept sign-in or backup traffic. Firebase **App Check** (Play Integrity) attests every request comes from the genuine app. |
| Release code | **R8** full mode: shrunk and optimised, every MindPill class renamed and flattened into one package (`-repackageclasses`), access modifiers relaxed for deeper inlining, source file names and Kotlin's parameter-name null checks stripped, logging removed. The de-obfuscation map is kept only as a private CI artifact. |

What this does and doesn't protect against, honestly: copying the app's files (a backup, `adb`, a forensic image, another app, a stolen phone with the files pulled off) yields only ciphertext, because the keys never leave the secure hardware. Nothing can make extraction impossible on a fully compromised phone, though: malware with root running *as MindPill* can ask the Keystore to decrypt, exactly as the app does, and can read what's on screen. Obfuscation slows reverse engineering; it can't prevent it. Firebase Authentication keeps its own sign-in token in its private storage.

## Permissions

| Permission | Why |
| --- | --- |
| Accessibility service | Count swipes and watch time, enforce locks, power the 18+ Shield |
| Display over other apps | Floating pill, Overlay-mode Dynamic Island |
| Usage access (optional) | Show how long Instagram/YouTube were open, from Android's own usage stats |
| Internet, network state | Only for the optional account (sign-in and cloud backup) |
| Notifications / foreground service | Silent notification that keeps the pill alive; timer and Calm notifications |
| Promoted notifications (Android 16) | Live Updates for running timers in Native island mode |
| Exact alarms, full-screen intent | Smart Alarms that ring on time over the lock screen |

## Build

Requirements: JDK 17 and the Android SDK (platform 35).

```bash
./gradlew test assembleRelease
```

The optimised APK (R8-shrunk, unused resources removed, baseline profile included, signed with MindPill's permanent release key from `app/keystore.properties`, so every build installs as an update) is written to `app/build/outputs/apk/release/app-release.apk`; `assembleDebug` still builds an unoptimised debug APK for development. CI (`.github/workflows/build-apk.yml`) runs `test assembleRelease` on every push to `main`, lists the merged manifest's permissions, uploads `app-release.apk` (and R8's `mapping.txt`, privately) as artifacts and publishes it as **MindPill.apk** on the rolling `latest` release.

## Project layout

```
app/src/main/java/com/mindpill/app/
├── domain/      Pure Kotlin: mood, schedules, block engine, streaks, challenges, swipe counting, Shield matcher,
│                clock and audio math, Dynamic Island policy and placement (unit tested)
├── data/        Room entities/DAOs, DataStore settings, repositories
├── service/     Accessibility service, overlays, floating pill, Dynamic Island, boot receiver
├── clock/       Alarms, ring screen, habit timers
├── account/     Optional account: Google sign-in, profiles, end-to-end encrypted cloud sync (merge)
├── security/    Keystore master key, sealed files and settings, SQLCipher key, AES-GCM / PBKDF2
├── audio/       Focus & Calm playback (tones on AudioTrack, nature loops on MediaPlayer, media session)
├── widget/      Home-screen widget
└── ui/          Jetpack Compose (Material 3) screens, components, Liquid Glass material, theme
tools/soundscapes/  Scripts that build the bundled nature loops (CC0 field recordings + synthesised brown noise)
```

Stack: Kotlin 2.0, Jetpack Compose (Material 3), Room + SQLCipher, DataStore, AndroidX Media, Firebase Auth + Firestore, Credential Manager, AGP 8.7, Gradle 8.10. minSdk 26, target/compile SDK 35. The version is derived from git (`versionCode` = commit count, `versionName` = `1.0.<count>`).

## Notes

Instagram and YouTube change their view ids from time to time. The ids MindPill looks for are listed in one place, `service/SurfaceIds.kt`, so they're easy to update.
