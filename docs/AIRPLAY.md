# LF-1 · AirPlay 2

Install **LF-1 AP** for the network output. It keeps the original package ID
`app.nogarbo.leflac` and upgrades prior releases with the same signature.
**LF-1 OFF** can stay installed alongside it without network permissions,
the native sender or OUT. Both use the phone's [local music library](EDITIONS.md).
AP uses Media3's network wake mode while casting.

The last published AP APK is [1.5.0](https://github.com/mandrigin/leflac/releases/tag/v1.5.0).
The source build also offers volume steps and a 1, 2, 4 or 8 second PCM
reserve in OUT. The default is 4 seconds. This lets the decoder run ahead
of the network worker. It cannot repair Wi-Fi outages or change the speaker's
own buffer. The panel counts short reads and retransmission requests locally.

## Listening

1. Use a trusted Wi-Fi network shared by the phone and speaker. Start a local
   track or prepare the queue. Open **OUT** next to the rail indicator.
2. Tap a speaker. The three dots indicate pairing. Playback stays local
   until the receiver accepts the connection. **OUT** lights up once active.
3. The sender requests **25% speaker volume** at connection. Adjust playback
   level on the HomePod. Allow about 1.5 seconds for audio to arrive.
4. Choose **LOCAL** to switch back or cancel pairing. Unexpected loss pauses
   playback before restoring local output. Press Play to listen locally or
   select the speaker again. No automatic reconnection on app restart.

This build targets one IPv4 AirPlay 2 receiver with transient pairing.
A discovered speaker may require a PIN, password or Home membership and
refuse this mode. These access modes and multiroom grouping are unsupported.
Keep existing speaker access controls in place. The sender checks the
receiver's pairing proof. Transient pairing does not establish a persistent
speaker identity. Use a trusted LAN.

## Audio path

- The selector uses Android 14+ NsdManager service callbacks for
  `_airplay._tcp`, including the advertised port. Closing it stops discovery.
  The app does not use audio capture, microphone access, a relay or telemetry.
- The same AudioService, ExoPlayer and MediaLibrarySession own the queue.
  A Media3 AudioOutputProvider replaces just the audio output after PCM
  conversion and gapless trimming. Local output still uses AudioTrack.
  Media3 media reads in the AirPlay flavor are restricted to local sources.
- Direct buffers feed a bounded single-producer ring over JNI. Partial writes
  let Media3 retry without blocking its renderer or discarding music to catch
  up. A worker runs the native poll loop, pairing, event replies, feedback,
  timing, sync, retransmission and encrypted RTP.
- The wire format is **lossless ALAC, 44.1 kHz, stereo, 16-bit**, 352 frames
  per packet. Higher-depth sources undergo Media3 PCM conversion. Other
  rates use the sender's linear resampler. Mono duplicates to both channels
  and extra channels fold into stereo. These conversions preclude bit-perfect
  playback of arbitrary high-resolution sources.
- The renderer reports consumed media frames delayed by the sender's
  66,150-frame RTP offset. Visualisations use the service clock to avoid
  controller extrapolation at startup. This is an estimate of audible time.
  A pause feeds silence, and a seek drops queued PCM and resampler state.
  Audio already on the speaker can finish during the latency interval.
  Compatible tracks share the output and session across boundaries.
  Rate or channel changes can drain and rebuffer.
- Loss of control TCP or five outstanding feedback requests ends the
  session. The last case can take roughly 12 seconds. A failed initial
  connection leaves the current local transport alone.

## Build and test

Use JDK 17, SDK 36, NDK 27.0.12077973 and CMake 3.22.1 for Android.

```sh
scripts/fetch_glyph_sdk.sh
git submodule update --init --recursive
./gradlew assembleOfflineDebug assembleAirplayDebug assembleAirplayDebugAndroidTest
./gradlew testOfflineDebugUnitTest testAirplayDebugUnitTest lintOfflineDebug lintAirplayDebug
cmake -S third_party/airplay -B build/receiver
cmake --build build/receiver -j 4
ctest --test-dir build/receiver --output-on-failure
```

For a full transport test, target a disposable Android 14+ emulator with
`ANDROID_SERIAL`. The POSIX fixture binds only host loopback. The emulator
reaches it via 10.0.2.2. The test bypasses discovery and never targets a
physical speaker. It uses a synthetic FLAC signal, seeks, checks a track
transition, and verifies that after a forced hang-up the queue survives
and playback pauses. The receiver decodes ALAC, checks for silent packets
across subsequent boundaries and sends events for 36 seconds.

```sh
adb install -r app/build/outputs/apk/airplay/debug/app-airplay-debug.apk
adb install -r app/build/outputs/apk/androidTest/airplay/debug/app-airplay-debug-androidTest.apk
ffmpeg -v error -f lavfi -i sine=frequency=321:duration=6:sample_rate=44100 -ac 2 -c:a flac build/test.flac
adb shell run-as app.nogarbo.leflac mkdir -p cache
adb shell -T 'run-as app.nogarbo.leflac sh -c "cat > cache/airplay-test.flac"' < build/test.flac
build/receiver/emulator_receiver &
receiver=$!
adb shell am instrument -w -e airplayFixture true -e class app.nogarbo.leflac.AirplayTest app.nogarbo.leflac.test/androidx.test.runner.AndroidJUnitRunner
wait "$receiver"
```

## First-generation HomePod field checks still required

- Record the installed HomePod software version and Android device. Verify
  discovery, pairing, initial level, stereo sound and operation at low volume.
- Compare a sharp transient with the visualiser and playhead. Check start,
  pause, resume, next, previous and scrubbing. Record the measured lag.
- Play a continuous album across a matched-format boundary, then a mixed-rate
  queue. Listen for clicks, gaps, speed changes or drift over 30 minutes,
  including with the screen locked. Check notification and headset controls.
- Test **LOCAL**, speaker takeover, Wi-Fi loss and reconnection. Verify
  silence on the phone after loss, retained queue and correct resume point.

## Provenance

[airplay2-sender-cpp](https://github.com/akustikrausch/airplay2-sender-cpp/tree/e16f8f757b34c19888f47bb9f14673d3ea96fa3b)
supplies the transport, codec, crypto integration, ed25519 and native tests.
The vendored subset omits Qt, browser and CLI code. LE FLAC changes are marked
in the sender, ring and tests. The transient event key fix comes from
[CastBridge](https://github.com/wesleydeland/castbridge/tree/2dc5417cde97380cd70ce87358911d1b859062e3).
Its capture, drift-splicing and Android service code are unused. Mbed TLS
3.6.7 and its framework are pinned submodules. The APK includes both projects'
notices, dependency credits and license texts in `assets/AirPlay-licenses.txt`.
