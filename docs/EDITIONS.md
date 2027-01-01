# LF-1 · two editions, one collection

| Edition | Android package | Output |
| --- | --- | --- |
| LF-1 OFF | `app.nogarbo.leflac.offline` | Android audio and optional private PCM link to [TX](TX.md) from 1.5.2. No network permissions. |
| LF-1 AP | `app.nogarbo.leflac` | Android audio plus optional [AirPlay 2](AIRPLAY.md). |

Install either edition on Android 14 or later. Each works on its own.
For both, grant **Music and audio** separately. Both read the same MediaStore
files on the same Android user profile. Large music files need only one copy.

## Moving between editions

Pause the first deck and open the second. The second reads the latest saved
queue, UP NEXT, playhead, mix positions, plays, skips, segment heat, workout
profiles, runtime and settings. Playback remains paused. The output route,
first-run prompts and hardware serial remain local to each installation.
An active session stays under its own controls. This is a handoff of saved
state, not a live remote control. If both write the same record before the
next handoff, the newest record wins. There is no simultaneous counter merge.

The original app through 1.4.3 and both 1.5.0 betas use the package ID now
assigned to AP. Install AP over the original with the same signing key to
preserve its private data. Installing AP adds network permission to a
previously offline installation. OFF is a separate install. If you want to
move your saved data to OFF, open the updated AP first, then OFF, and
check your queue and settings before removing AP. OFF can use the music
files without AP, but it cannot import private history from pre-1.5.0 APKs.

## Local data boundary

Each edition keeps its own private preferences. A read-only Android content
provider exposes only the LF-1 records to its companion. Access requires a
signature permission, the expected package and signing identity, and music
access in both apps. The reader checks the peer before connecting. Queue
fields travel as one record. Reads use a pipe to avoid Binder size limits.
A missing analysis cache entry can be read from the other edition by its
versioned hash. Neither deck exposes arbitrary paths. Removing an app removes
its own private storage. Allow the other deck to import changes first.

OFF 1.5.2 also exposes a separate, signature-protected PCM provider to
the same-signed TX package. The link carries decoded audio while Direct
is selected. TX gets no music file paths, library or saved deck state.

## Release checks

Use a disposable Android 14+ emulator. Install both debug APKs and both
matching instrumentation APKs. The fixture writes test settings, changes
the emulator's music grants and checks read isolation and two-way handoff.

```sh
./gradlew assembleOfflineDebug assembleAirplayDebug assembleOfflineDebugAndroidTest assembleAirplayDebugAndroidTest
ANDROID_SERIAL=emulator-5554 scripts/check_deck_link.sh
```

On Fairphone 6, verify the two launchers, Android Auto entries, permissions,
settings and a paused mix handoff in each direction. Try with Airplane Mode.
On Nothing Phone (3), test each Glyph Toy separately, including lock-screen
transport and long press. Verify physical speaker behaviour with the
[HomePod checklist](AIRPLAY.md#first-generation-homepod-field-checks-still-required).
