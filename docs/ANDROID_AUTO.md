# LE FLAC Android Auto Operator Guide

Both LF-1 editions browse MediaStore on the phone. LF-1 OFF has no
network permissions. LF-1 AP adds local AirPlay output. Choose the desired
edition in Android Auto's launcher. Examples below use OFF.
The physical acceptance target is a Honda e.

## If the car shows only a notification

The generic media card can control a playing session even when Android Auto
has not admitted the app to its media launcher. To choose music from the
collection, open **LF-1 OFF** or **LF-1 AP** from the Android Auto app
drawer, then open **All songs**, **Mixes** or **Albums**. Set up the app
while parked using the [phone preparation steps](#one-time-phone-preparation).
The Android Auto developer setting for sideloads is separate from Android's
permission to install APKs. Each head unit controls which lists, search and
controls it allows while moving. Use voice or wheel controls when appropriate
and leave screen setup and extended browsing until parked.

## What the car gets

Each edition exposes one Media3 `MediaLibrarySession` backed by the same
ExoPlayer used by its phone UI. The car can start the service independently
of `MainActivity`.

- Browse All songs first, then Mixes, Albums and Hot now when available.
- Search by title, artist or folder.
- Resolve voice requests delivered by the host into local playable URIs.
- Play, pause, seek and use next/previous steering-wheel controls.
- Resume the last local item and position after session recreation.
- Show a phone setup message when Music and audio permission is missing.

Songs and mixes keep separate queues. Selecting a song by ID or URI loads
the song rail. Selecting a mix loads the mix rail. Connecting does not start
playback. **PREV** goes to the preceding track even after the first three
seconds. At the start of the rail it returns to the beginning of the current
item. **NEXT** requires another item. The session reserves the standard
transport slots and advertises absolute scrubbing, with the fixed-interval
rewind and fast-forward commands removed. Android Auto and System UI control
the final layout. See [Android's playback controls](https://developer.android.com/training/cars/media/enable-playback).

The phone's NEXT ledger shows this complete shared future, while tracks
scheduled with its long-press loader occupy the priority
segment immediately after the current item. Natural completion and car NEXT
consume that FIFO segment before returning to the selected ORDER/RNG rail. The
host may expose it through its standard queue page; LE FLAC does not duplicate
mutable queue state as a fifth browse destination.

LF-1 does not expose ExoPlayer's native shuffle toggle to car controllers. RNG
is a materialized smart rail, selected on the parked phone, and native shuffle
would reorder the shared timeline around explicit UP NEXT items.

## POCKET and FIELD in the car

Android Auto and the Honda head unit render the driving-safe chrome, typography,
and templates. A media app cannot place the phone's Compose faceplate on the
dashboard. The `AA ART` switch controls the app-owned surfaces that the host
allows: browse artwork, now-playing artwork, metadata, and grid/list hints.

- `POCKET` is the default: aged four-tone LCD glass and dark pixel ink.
- `FIELD` is optional: chassis beige, safety orange, cyan, and dark instrument
  ink.
- The phone's brightness-driven `SKIN` switch remains independent.
- Some hosts ignore content-style hints. That changes presentation, never the
  library or playback behavior.

To change it, open LE FLAC on the phone, tap the `LF-1` nameplate to flip to the
rear panel, then select `AA ART [POCKET] [FIELD]`. The active media session and
subscribed car browsers are refreshed immediately.

See Android's official notes on [content styles](https://developer.android.com/training/cars/media/create-media-browser/content-styles)
and [media artwork](https://developer.android.com/training/cars/media/create-media-browser/media-artwork).

## Build and install

The checked-in build uses:

| Component | Version |
|---|---:|
| App | 1.5.0 (version code 11) |
| Media3 | 1.10.1 |
| compile SDK | 36 |
| target SDK | 34 |
| Android Gradle Plugin | 8.10.1 |
| Gradle | 8.11.1 |
| Kotlin + Compose compiler | 2.2.21 |
| NDK | 27.0.12077973 |

Target SDK stays at 34 for the first sideloaded Honda e validation so this
feature does not opt the rest of the phone UI into unrelated platform behavior
changes. Before a Google Play update, raise and validate the target against the
current [Play target API requirement](https://developer.android.com/google/play/requirements/target-sdk).

```sh
scripts/fetch_glyph_sdk.sh
./gradlew testOfflineDebugUnitTest
./gradlew lintOfflineDebug
./gradlew assembleOfflineDebug
./gradlew connectedOfflineDebugAndroidTest
adb devices -l
adb install -r app/build/outputs/apk/offline/debug/app-offline-debug.apk
adb shell am start -n app.nogarbo.leflac.offline/app.nogarbo.leflac.MainActivity
```

On the current Gradle/Android runner, `connectedOfflineDebugAndroidTest` can uninstall
the target app during teardown even after a successful run. Treat that command
as destructive to app-local state: use a disposable device or confirm Android
backup first, then reinstall the release APK and verify permissions. To retain
the target install, assemble/install the test APK manually and invoke the
required class with `adb shell am instrument` instead of the aggregate task.

`adb install -r` upgrades in place and preserves the app's preferences, play
history, and analysis cache only when the installed and replacement APKs use
the same application ID and signing key. A different debug key produces
`INSTALL_FAILED_UPDATE_INCOMPATIBLE` and requires an uninstall, which clears
app data. The GitHub release APKs are non-debuggable and retain the original
sideload certificate for upgrades. The Glyph Matrix SDK is downloaded separately because
Nothing's license does not allow this repository to redistribute it.

## One-time phone preparation

Do this while parked:

1. Install and open LE FLAC once.
2. Grant **Music and audio** when Android asks. A car screen cannot grant phone
   runtime permissions.
3. Confirm at least one supported local file appears in the phone ledger.
4. For a GitHub sideload, open Android Auto settings on the phone. Expand
   **Version**, tap **Version and permission info** ten times and confirm
   developer mode. In the overflow menu open **Developer settings** and
   enable **Unknown sources** only if you trust the sideloaded apps on this
   phone. This affects other eligible sideloaded media apps too. A Google
   Play internal-test install does not need the sideload exception.
5. Under Android Auto **Customize launcher**, enable **LF-1 OFF** or
   **LF-1 AP** (or both). Disconnect and reconnect the projection session
   so the host refreshes its eligible media sources.
6. Open the desired edition from the Android Auto app drawer or media-source
   picker. Tapping a phone Activity shortcut on the generic media card can
   produce a parked-only prompt.
7. Leave battery optimization at its normal setting initially; Media3 owns the
   foreground media session while playback is active.

Android documents the sideload and test path in [Test Android apps for cars](https://developer.android.com/training/cars/testing).

## Honda e first live run

Honda's owner material describes projected Android Auto over the car's USB data
connection. Plan the initial run as wired, even if a phone also offers wireless
Android Auto.

1. Park the car and keep it parked for setup.
2. Use a short, USB-IF-certified USB 2.0-or-better **data** cable, not a
   charge-only cable.
3. Connect to the Honda e's Android Auto-capable front USB port.
4. Accept the phone and Honda CONNECT first-run prompts.
5. Open the Android Auto app launcher and select **LF-1 OFF** or **LF-1 AP**.
6. Confirm the root opens without first bringing the phone Activity to the
   foreground.
7. Confirm the default artwork is POCKET.
8. Browse Albums, start a song, and test play/pause, scrub, next, previous, and
   a steering-wheel command.
9. Start a long mix and confirm next/previous remains within the mixes queue.
10. While a song is playing, use the parked phone to hold one song row, tap a
    second row, press `[QUEUE]`, and confirm the host queue (when shown)
    lists them in that order. Steering-wheel NEXT must reach both before the
    normal rail resumes.
11. Switch ORDER/RNG on the phone and confirm the two explicit entries remain
    ahead of the rebuilt rail.
12. On the parked phone, move `AA ART` to FIELD and return to the car UI;
    confirm app-owned art refreshes. Put it back to the preferred setting.

Honda publishes owner manuals from its [official manuals and guides page](https://www.honda.co.uk/cars/owners/manuals-and-guides/honda-owners-manuals.html).
Android Auto intentionally abstracts OEM differences, so there is no Honda-only
code path in LE FLAC. Phone-side library integration is verified; Honda e head
unit, steering-wheel, voice, day/night, and rotary acceptance remain pending
until this live matrix is completed.

## Live acceptance matrix

Run every item while parked unless it explicitly tests an interruption:

- **Discovery:** One entry appears per enabled edition.
- **Cold start:** force-stop the phone app, then open it from Android Auto.
- **Permission denied:** after a clean-data test, the car shows the parked-safe
  phone setup instruction instead of crashing or showing an endless spinner.
- **Library:** root content loads promptly; no empty Hot now dead end; folders,
  mixes, and track metadata are correct.
- **Voice:** “Play _track_ on LE FLAC” and a broad “Play music on LE FLAC” both
  resolve locally.
- **Transport:** play/pause/seek/next/previous and steering-wheel controls track
  the phone UI.
- **Audio focus:** navigation guidance ducks or pauses cleanly; playback
  recovers afterward. An incoming call does not produce simultaneous audio.
- **Route loss:** unplugging USB or headphones triggers safe noisy-route
  handling; reconnecting does not autoplay unexpectedly.
- **Resume:** disconnect/reconnect and process recreation retain the last item
  and a sensible position without starting playback on connection; pending UP
  NEXT IDs retain order and missing files are discarded.
- **Priority queue:** phone long-press selection commits A then B as
  `CURRENT → A → B → ORDER/RNG`; rail changes preserve A/B, removal and clear
  update the car's standard queue, and a play-now selection clears the schedule.
- **Effective-future ledger:** before any manual hold, `NEXT nn` is pre-filled
  with `RAIL` rows. Remove one generated repeated occurrence with its `[X]` and
  verify only that occurrence disappears.
- **Held controls:** with A then B held, `[CLR HELD]` removes A/B while leaving
  the generated rail intact; switching ORDER/RNG rebuilds the rail without
  losing A/B or changing their priority.
- **Visuals:** POCKET is the fresh-install default; FIELD is selectable; text
  and host-tinted icons remain readable in day and night modes.
- **Existing app:** phone FIELD/POCKET behavior, smart queues, local analysis,
  mixes, and the Glyph Toy still work.

The official quality and safety gates live in the [car app quality guidelines](https://developer.android.com/docs/quality-guidelines/car-app-quality?category=media).

## Automated transport checks

On a disposable Android emulator with no personal media, install both debug
APKs and both instrumentation APKs as described in [Editions](EDITIONS.md).
The test script requires ffmpeg and creates two short sine-wave FLAC files.
It plays them and changes the saved queue.

```sh
ANDROID_SERIAL=emulator-5554 scripts/check_car_transport.sh
```

The tests resolve the manifest service, parse its automotive descriptor,
decode both public faceplate images, inspect Media3 commands and connect a
platform MediaBrowser to the exported service. They exercise the first tab,
play by ID, pause, next, absolute seek, previous beyond the usual restart
threshold and preparation by URI. These cover the controller bridge. They
cannot establish Android Auto launcher eligibility or moving-vehicle UI.

## Desktop Head Unit preflight

Use the current DHU from Android Studio's SDK Tools before the live-car run.
With DHU 2.x and a USB-connected phone, Android recommends accessory mode:

```sh
desktop-head-unit --usb
```

The legacy tunnel remains useful when accessory mode is unavailable:

```sh
adb forward tcp:5277 tcp:5277
desktop-head-unit
```

Exercise touch, rotary/controller input, day/night, narrow/wide profiles, phone
calls, navigation focus, USB disconnect, and a cold process. See the official
[DHU guide](https://developer.android.com/training/cars/testing/dhu).

## Diagnostics

```sh
# Discovery and service declaration
adb shell dumpsys package app.nogarbo.leflac.offline

# Active Media3/legacy session state
adb shell dumpsys media_session

# Focused service logs
adb logcat -s SessionLifecycleService MediaSessionService MediaLibraryService FLAC_DEBUG

# Confirm Android Auto can see sideloaded media apps only after developer setup
adb shell am force-stop app.nogarbo.leflac.offline
```

If the app does not appear, check Android Auto **Unknown sources**, reconnect
USB, and verify both `androidx.media3.session.MediaLibraryService` and
`android.media.browse.MediaBrowserService` appear in the package dump. If the
root says phone setup is required, unlock the phone and grant Music and audio.
If art does not change immediately, back out one browser level; the service
notifies subscribed nodes, but some OEM hosts cache artwork until navigation.

## Architecture notes

- `LocalAudioLibrary` owns the shared MediaStore query and an observer-backed
  service cache; `LibraryViewModel` uses the same query without changing the
  original phone sort order.
- `AndroidAutoLibrary` creates stable browse IDs, local artwork URIs,
  content hints, search results and playable queues. `CarArtworkProvider`
  serves only the two public PNG faceplates to bitmap-only readers. It is
  independent of the signature-protected companion data provider.
- `AudioService` remains the single playback owner and now hosts one
  `MediaLibrarySession`. ID-only and host-delivered voice-query requests are
  resolved before they reach ExoPlayer.
- Marked UP NEXT items live inside the ExoPlayer timeline, are published by
  `PlaybackBus`, and are persisted as ordered MediaStore IDs for resumption.
- Missing permission is a valid library state, not a service failure.
- The manifest declares projected Android Auto media support only. It does not
  claim a native Android Automotive OS activity or the beta templated-media
  category.

The implementation follows Android's production [MediaLibraryService guidance](https://developer.android.com/media/media3/session/serve-content)
and [Android Auto media manifest guidance](https://developer.android.com/training/cars/media/configure-manifest).
