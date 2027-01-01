# LF-1 TX · Experimental AirPlay 2 transmitter

Android 14+ · `app.nogarbo.tx` · [Download TX](https://github.com/mandrigin/leflac/releases/tag/tx-v0.1.1)

<p>
  <img src="tx.png" width="245" alt="Idle transmitter with locked transmit key">
  <img src="tx-preview.png" width="245" alt="Local test tone on input B only, with output locked">
</p>

TX can run beside [LF-1 OFF](EDITIONS.md) or independently. OFF retains its
zero-network build. TX does not read the deck's queue, settings or files.

## Operation

1. Play something in an app that permits playback capture. Open TX and
   select **A**. Allow notifications and Android's recording permission,
   then approve the system sharing prompt. Declining leaves TX off.
2. **PREVIEW** shows local signal history and peak levels. Select **B** for a
   second source. Tap a bay to replace or eject it. The picker sorts apps
   by selection count stored privately on this phone. No usage access needed.
3. Choose a receiver with **OUT** on trusted Wi-Fi. Set input gains and speaker
   volume independently in 5% steps. The initial receiver setting is 25%.
   Two inputs share equal headroom. Eject an unused input for full solo level.
4. Choose 80, 160 or 240 ms of pre-roll. A higher setting gives the sender
   more tolerance for scheduling jitter. It adds to the roughly 1.5 s
   receiver delay. Hold **TRANSMIT** for one second. An ordinary tap only
   demonstrates the gesture. Keyboard and screen reader users confirm in a dialog.
5. **ON AIR** locks the route while leaving all three faders accessible.
   Stop from TX or its notification. A stopped session needs fresh consent.
   Removing TX from recents, locking the phone, revoking sharing, losing the
   speaker, a stalled stream or 60 seconds of silence also ends the session.

TX keeps its own visible window awake while monitoring or transmitting.
After 30 seconds idle, the OLED panel switches to black with a dim status
display, one-second signal updates and a working Stop key. It shifts position
each minute. Tap elsewhere to return. Android may still sleep when another
app covers TX. The system timeout, lock settings and brightness preferences
are unchanged. Battery savings have not been measured.

## Privacy and limitations

- Android calls this screen sharing. TX uses the grant for
  [playback capture](https://developer.android.com/media/platform/av-capture)
  with a separate AudioRecord per selected UID. It creates no virtual display,
  captures no screen pixels, has no microphone path and saves no recording.
  Even with **Entire screen**, only selected media, game or unknown playback
  usages can enter the mix. Apps sharing a UID are rejected. Multiple tabs
  inside one browser can share that browser's audio identity.
- The source must allow capture and run in the same profile. Blocked audio
  stays silent. Android audio focus can prevent simultaneous playback.
  TX cannot mute playback on the phone independently. Changes to local
  playback may affect the captured signal. Android can
  [end projection on lock](https://developer.android.com/media/grow/media-projection).
- Preview opens no sender. Its samples are discarded. The worker rebuilds
  the recorders after pairing, mixes stereo PCM16 at 44.1 or 48 kHz and
  drives the [shared native sender](AIRPLAY.md). Wire audio is 16-bit
  stereo ALAC at 44.1 kHz. The receiver may still play already-buffered
  audio briefly after Stop. One IPv4 receiver with transient pairing is
  supported. PIN entry and multiroom are unsupported.
- TX and AP share JNI, discovery and packaged third-party licenses through
  `sender/src/main`. No cloud service, analytics or boot receiver.

## Reproducing the tests

Use the Android and native toolchains in [AIRPLAY.md](AIRPLAY.md).
Set ANDROID_SERIAL to a disposable 16 KB Android emulator. The optional
receiver test uses generated pulses in place of the platform AudioRecord.
It exercises the actual mixer, sender, mute/gain changes and disconnect path.

```sh
git submodule update --init --recursive
./gradlew :tx:testDebugUnitTest :tx:lintRelease :tx:assembleDebug :tx:assembleDebugAndroidTest
adb install -r tx/build/outputs/apk/debug/tx-debug.apk
adb install -r tx/build/outputs/apk/androidTest/debug/tx-debug-androidTest.apk
adb shell am instrument -w app.nogarbo.tx.test/androidx.test.runner.AndroidJUnitRunner
cmake -S third_party/airplay -B build/receiver
cmake --build build/receiver --target emulator_receiver -j 4
build/receiver/emulator_receiver &
receiver=$!
adb shell am instrument -w -e airplayFixture true -e class app.nogarbo.tx.RelayTest app.nogarbo.tx.test/androidx.test.runner.AndroidJUnitRunner
wait "$receiver"
```

A separate Android 15 emulator check used the signed release, Android's
Entire screen grant and synthetic playback in OFF. Moving OFF between A,
unselected and B moved the meter to A, silence and B respectively. Lock
released the foreground service. The two screenshots above are from the emulator.

## Hardware checks

- Fairphone 6 on Android 17 — deny and retry consent, verify signal isolation
  with unrelated playback, disconnect and Stop, wake and dim, and compare
  battery use over an hour with consistent brightness, source and Wi-Fi.
- HomePod 2018 — start at low volume, verify OUT changes on the speaker,
  try both inputs, switch pre-roll between sessions, check sustained playback,
  phone lock and router loss. Confirm no automatic restart.
- Nothing Phone (3) — repeat capture and idle checks, check that OFF's Glyph
  cassette and headset transport still work. Verify [Android Auto](ANDROID_AUTO.md)
  from the parked vehicle. TX has no driving controls.
