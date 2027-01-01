# LF-1 TX · Experimental AirPlay 2 transmitter

Android 14+ · `app.nogarbo.tx` · [Download TX 0.1.5 and optional OFF 1.5.2](https://github.com/mandrigin/leflac/releases/tag/tx-v0.1.5)

Install **LF-1-TX-0.1.5.apk** for the transmitter. For Direct, also install **LF-1-OFF-1.5.2.apk** from the same prerelease. Direct, multiroom and Bluetooth are experimental.

<p>
  <img src="tx-preview.png" width="245" alt="Preview with the source, output and buffer keys accessible">
  <img src="tx.png" width="245" alt="Orbital mixer with the routing cover down during transmission">
</p>

TX can run beside [LF-1 OFF](EDITIONS.md) or independently. OFF retains its
zero-network build. TX does not read the deck's queue, settings or files.

## Operation

1. Allow TX notifications so STOP stays available. Start LF-1 OFF and
   select **LF-1 Direct** on **A**. Other apps need Android recording
   permission and a fresh screen-sharing grant. Declining leaves OUT off.
2. **PREVIEW** shows local input levels. Select **B** for a
   second source. Tap a bay to replace or eject it. The picker sorts apps
   by selection count stored privately on this phone. No usage access needed.
3. Open **OUT** on trusted Wi-Fi, select one to four outputs and choose
   **APPLY**. Check every selected room before starting. Set input gains
   and master volume in 5% steps. The master starts at 25%. Changing rooms
   caps it at 25% without raising a quieter master. Two inputs share equal
   headroom. Eject an unused input for full solo level.
4. Choose 80, 160 or 240 ms of pre-roll. A higher setting gives the sender
   more tolerance for scheduling jitter. It adds to the roughly 1.5 s
   receiver delay. Hold **TRANSMIT** for one second. An ordinary tap only
   demonstrates the gesture. Keyboard and screen reader users confirm in a dialog.
5. **ON AIR** covers the routing keys. Input gains, master volume and
   **MIX** stay available above the cover. Adjust individual trims in MIX.
   Press **STOP** to edit routing. This ends sharing and releases the inputs.
   Select inputs again before holding TRANSMIT for the next session.
   Stop from TX or its notification. Removing TX from recents, losing any
   output, revoking sharing, a stalled stream or 60 seconds of silence also
   ends the whole session.

## LF-1 Direct

Install OFF 1.5.2 and TX 0.1.5 with the same signing certificate. A signature
permission, package and UID checks protect a local Unix socket. OFF accepts
a connection only from TX. No network, library access or recording permission
is needed for the link. In preview the phone plays as usual. TX reads copies
of accepted Media3 frames. After the receivers connect, OFF switches to a
paced virtual output with 150 ms of headroom. Closing TX pauses the live
deck. Press Play to resume locally. The deck clock leads audible output by
the transport and speaker buffers.

The input legend reports the PCM that Media3 supplies, which can be float
or 16-bit and can differ from the source file. TX converts to stereo PCM16
at the mixer boundary, using a windowed sinc filter when rates differ.
AirPlay remains 44.1 kHz, 16-bit ALAC. Bluetooth uses Android's negotiated
codec. Neither output promises the original high-resolution file format.

Direct alone allows screen lock. A CPU wake lock lasts for that session.
Adding another app uses Android playback sharing for its UID only. OFF
yields audio focus while mixed. Try starting the other app first and then
playing OFF. Check both meters. The app may refuse capture or pause, even
when its local sound is audible. There is no guaranteed YouTube audio path.
TX keeps the window awake for Android sharing and dims after 30 seconds.
Locking the phone ends any session with a captured input.

## Bluetooth

Connect one A2DP or LE Audio media device in Android first. Select it alone
or alongside up to three AirPlay rooms. TX confirms the actual route with
silent audio before raising gain. If Android already routes captured apps
to that Bluetooth output, TX rejects the duplicate. Use Direct alone for
the combined Bluetooth and AirPlay route in that case. The TX fader leaves
the phone's media volume unchanged.

For mixed outputs TX delays Bluetooth against the AirPlay target. In the
live room mixer, trim Bluetooth timing by ±500 ms in 25 ms steps. A change
may briefly skip or pause Bluetooth audio. Hardware timestamps and device
latencies vary. Check for drift. TX stops on route loss, but Android may
reroute previously buffered sound before it reports the change.

## Orbital display

Lettered planets are inputs. Their rings respond to the measured signal
after gain. Numbered planets are destinations in MIX order, with the
requested volume beside each name. Each planet has its own orbit. The
display separates markers during close passes. Rockets are decorative.
Tap the orange planet to switch off motion or hide the rockets.

## Night shift

The dim display is available only during Android playback sharing. It
opens after 30 seconds without interaction in preview or live mode, or
immediately from **Show standby**. For LF-1 Direct alone, TX leaves the
phone’s brightness and normal lock timeout alone.

- **Shuffle** chooses Orbit or Tape and revisits that choice every minute.
  It allows at most two consecutive minutes on the same illustration.
  Choose a fixed illustration or the smaller Relay diagram instead.
- **RGB** draws red, green and blue marks on black. Three individual
  primaries and three alternative palettes are available. Brightness
  defaults to 4% for this window only. Screen power has not been measured.
- The display shifts among 17 positions. A brief registration glitch plays
  on each shift unless you select Clean or disable system animations.
- Input numbers show gain. The bars show peak amplitude after gain on a
  square-root scale. The center shows master volume. Room numbers and bars
  show the requested receiver levels after trimming. TX receives no acoustic
  measurements from the speakers. Tap to see full names and adjust levels.
- The timer counts elapsed time in the current transmission or preview. **OUT OFF** means no audio is sent.

## Multiroom timing and controls

The master and each relative **TRIM** set receiver volume. For example,
a 40% master and 50% trim request 20% on that speaker. The room's dark
nameplate shows the requested result, rounded to the nearest percent.
Physical loudness depends on the receiver. TX has no return volume meter.
**Mute still sends audio to that receiver.** To end sharing, use **STOP ALL**
or the notification. Room changes require stopping and starting again.

TX opens one authenticated AirPlay 2 session per endpoint and waits for all
to accept before restarting capture. A room that requires a PIN, declines,
or misses the 20-second setup window stops the group. All rooms share one
bounded PCM ring, pre-roll, 44.1 kHz resampler when needed and ALAC encoder.
One monotonic pacer sends 352-frame packets from a common RTP timeline
with one NTP anchor and matching periodic syncs. Each room has its own
encrypted packets, volume commands, feedback and retransmission history.
The four-room limit bounds memory, encryption and network load. Allow
roughly 1.5 Mbit/s per receiver before Wi-Fi overhead and retransmissions.

The target presentation time includes the same 66,150-frame delay in every
room. Matching timestamps cannot guarantee acoustic alignment. This is
sender-side coordination over NTP. TX does not create an Apple Home group
or use PTP. Receiver DSP, clock recovery, Wi-Fi loss and room acoustics
can each affect alignment. A broken TCP connection stops the group when
detected. A silent network failure may take roughly 12 seconds to detect
through feedback. Missing UDP audio alone may go undetected. TX never
reconnects, substitutes a room or starts local playback on failure.

## Privacy and limitations

- For inputs other than Direct, Android calls this screen sharing. TX uses the grant for
  [playback capture](https://developer.android.com/media/platform/av-capture)
  with a separate AudioRecord per selected UID. It creates no virtual display,
  captures no screen pixels, has no microphone path and saves no recording.
  Even with **Entire screen**, only selected media, game or unknown playback
  usages can enter the mix. Apps sharing a UID are rejected. Multiple tabs
  inside one browser can share that browser's audio identity.
- An external app must allow capture and run in the same profile. Blocked audio
  stays silent. Android audio focus can prevent simultaneous playback.
  TX cannot independently mute another app on the phone. Changes to local
  playback may affect the captured signal. Android can
  [end projection on lock](https://developer.android.com/media/grow/media-projection).
- Preview opens no sender. Its samples are discarded. The worker rebuilds
  the recorders after pairing, mixes stereo PCM16 at 44.1 or 48 kHz and
  drives the [shared native sender](AIRPLAY.md). Wire audio is 16-bit
  stereo ALAC at 44.1 kHz. The receiver may still play already-buffered
  audio briefly after Stop. All receivers must support IPv4 and transient
  pairing. PIN entry and password-protected receivers are unsupported.
  Transient pairing does not persist a verified speaker identity.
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
./gradlew :tx:assembleRelease -Psideload=true
scripts/check_apk_alignment.sh tx/build/outputs/apk/release/tx-release.apk
adb install -r tx/build/outputs/apk/debug/tx-debug.apk
adb install -r tx/build/outputs/apk/androidTest/debug/tx-debug-androidTest.apk
adb shell am instrument -w app.nogarbo.tx.test/androidx.test.runner.AndroidJUnitRunner
cmake -S third_party/airplay -B build/receiver
cmake --build build/receiver --target emulator_receiver -j 4
build/receiver/emulator_receiver &
receiver=$!
adb shell am instrument -w -e airplayFixture true -e class app.nogarbo.tx.RelayTest app.nogarbo.tx.test/androidx.test.runner.AndroidJUnitRunner
wait "$receiver"
scripts/check_tx_multiroom.sh
```

The multiroom fixture uses two local encrypted receivers and synthetic
stereo PCM. One receiver delays setup. The fixture compares decoded ALAC,
RTP/NTP timing, volume, mute and group teardown. A separate failure case
checks that one declined pairing prevents capture. The fixture measures
sender timing, not physical sound. The release command uses this project's
existing local sideload signing configuration.

A separate Android 15 emulator check used the signed release, Android's
Entire screen grant and synthetic playback in OFF. Moving OFF between A,
unselected and B moved the meter to A, silence and B respectively. Lock
released the foreground service. The screenshots above use simulated session data in an Android emulator.

For the opt-in Direct tests, install both debug apps and their test APKs.
Prepare the synthetic OFF queue using the OFF step of
`scripts/check_car_transport.sh` on a disposable emulator. Then run

```sh
adb shell am instrument -w -e directFixture true -e class app.nogarbo.tx.DirectDeviceTest app.nogarbo.tx.test/androidx.test.runner.AndroidJUnitRunner
```

For a high-rate end-to-end run, use the same disposable emulator and
generate a local tone. Start **Direct 96 Test** in OFF before launching
the host receiver and the test. The test follows the native path for
36 seconds, changes volume, then expects a receiver disconnect.

```sh
ffmpeg -f lavfi -i 'sine=frequency=411:duration=180:sample_rate=96000' -ac 2 -sample_fmt s32 -c:a flac -metadata title='Direct 96 Test' build/lf-96.flac
adb push build/lf-96.flac /sdcard/Music/lf-96.flac
adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Music/lf-96.flac
# Start playback in OFF here.
build/receiver/emulator_receiver &
receiver=$!
adb shell am instrument -w -e directReceiver true -e class app.nogarbo.tx.DirectDeviceTest#highRateDeckThroughNativeSender app.nogarbo.tx.test/androidx.test.runner.AndroidJUnitRunner
wait "$receiver"
```

## Hardware checks

- With TX recording permission denied, play OFF through Direct, lock for
  five minutes, seek, skip, stop and check for a paused deck. Repeat with
  a second capture-enabled app in either bay and verify lock ends sharing.
- Test Bluetooth alone and with a HomePod using isolated clicks. Listen
  for double audio, change trim, disconnect the headset and check for
  buffered tails or any unintended output on the phone.

- Fairphone 6 on Android 17 — deny and retry consent, verify signal isolation
  with unrelated playback, disconnect and Stop, wake and dim, and compare
  battery use over an hour with consistent brightness, source and Wi-Fi.
- HomePod 2018 — start at low volume, verify OUT changes on the speaker,
  try both inputs, switch pre-roll between sessions, check sustained playback,
  phone lock and router loss. Confirm no automatic restart.
- Multiroom — try two first-generation HomePods, then mixed receivers and
  three or four rooms. Record firmware versions. Place a separate recorder
  equally far from the two speakers. Compare isolated clicks at startup
  and after 30 and 60 minutes. Repeat after Wi-Fi contention, verify
  master and individual mute, drop one room and confirm every room stops
  without switching the phone's own output. Verify no music starts if one
  room rejects pairing. Check buffered tails after STOP and phone lock.
- Nothing Phone (3) — repeat capture and idle checks, check that OFF's Glyph
  cassette and headset transport still work. Verify [Android Auto](ANDROID_AUTO.md)
  from the parked vehicle. TX has no driving controls.
