# LE FLAC

**LF-1** · a FLAC instrument for Android — built on a Nothing Phone (3)

> Most software is built outside-in — features wearing a skin.
> This unit was built inside-out. The skin *is* the feature set.

LE FLAC is a local-library music player that behaves like a piece of field
equipment: it analyses every track it touches, knows where the drops are
before they arrive, keeps a clock on its sleep screen, prints its manual
and its own circuit diagram on the back of the chassis, and runs a 25×25
LED cassette deck on the Glyph Matrix. You can browse the library in Android
Auto, inspect the queue and see which parts of a mix you play most often.

<p align="center">
  <img src="docs/faceplate-song.png" width="300" alt="FIELD skin — a song on the deck">
  <img src="docs/faceplate-mix.png" width="300" alt="FIELD skin — a mix: cue ladder and cassette">
</p>
<p align="center">
  <img src="docs/pocket.png" width="300" alt="POCKET skin — 2-bit LCD, Bayer dithered">
  <img src="docs/rear-panel.png" width="300" alt="The back of the unit — manual over the real circuit">
</p>

## NO GARBO

**No accounts, telemetry, analytics, tracking, ads or cloud.** Library files,
analysis, preferences and listening history stay on the phone.

- **LF-1 OFF** is the default Makefile build. It has no network permissions.
- **[LF-1 TX](docs/TX.md)** is a separate [experimental transmitter](https://github.com/mandrigin/leflac/releases/tag/tx-v0.1.5).
  TX 0.1.5 takes PCM directly from OFF 1.5.2. Mix in a
  capture-enabled app with Android's consent. Send to up to four outputs,
  including one connected Bluetooth device alongside AirPlay 2.
- **MIXES** reads publication dates from local FLAC tags, with MediaStore
  year fallback. Search by date or browse newest first under each artist.
  The date replaces the folder legend on a dated mix's playback plate.
- **LF-1 AP** adds an **OUT** button to the LF-1 strip. Tap it to discover
  speakers on your Wi-Fi and select one for playback. It sends only LE FLAC
  audio. See [AirPlay setup, limits and field checks](docs/AIRPLAY.md).

## LF-1 TX · Orbital mixer

<p align="center">
  <img src="docs/tx-preview.png" width="245" alt="TX preview with editable inputs, outputs and buffer">
  <img src="docs/tx.png" width="245" alt="TX transmitting with the routing cover down and live faders above it">
</p>

[Download TX 0.1.5 and optional OFF 1.5.2](https://github.com/mandrigin/leflac/releases/tag/tx-v0.1.5)
· [Operating guide](docs/TX.md)

The screenshots show simulated sessions in the Android emulator. **A** and
**B** are inputs. Numbers identify outputs. Hold **TRANSMIT** for one second
to send. On air, use **MIX** to adjust room levels or **STOP** to edit the
route. Direct alone works with the screen locked. Other apps must allow
Android playback sharing, which ends on lock.

---

## SPECIFICATIONS

| | |
|---|---|
| MODEL | LF-1 "LE FLAC" |
| FORMATS | FLAC · MP3 · AAC · OGG · WAV (16-44 → 24-192) |
| SKINS | FIELD (chassis beige · safety orange · cyan) · POCKET (2-bit 1989-handheld LCD, Bayer-dithered, no alpha anywhere) |
| MATRIX | 25×25 Glyph: turntable, cassette, sleeping ampelmann, punch-in shutter, plate clock |
| ANALYSIS | full-track FFT at import · epic segments · cue extraction · tempo confidence · four workout profiles |
| MEMORY | 45-day play/skip heat · persistent effective queue · cue-level mix heat · mix resume · lifetime runtime |
| CAR DECK | Android Auto browse · host voice requests · resume · steering-wheel transport · POCKET artwork by default, FIELD selectable |
| DISPLAY DRIVER | AGSL CRT raster: scanline tear, phosphor lines, periodic magnet pass with degauss snap-back |
| REQUIRES | Android 14+ · a Nothing Phone (3) for the Matrix · a compatible Android Auto host for the car deck |

---

## FOUR PLATES

The face of the unit is a strict vertical stack, registered to the
chassis grid — every seam lands on a printed line.

```
┌──────────────────────────────────┐
│ LF-1  ● FIELD · SONG   RAIL · ⏱ │  SYSTEM STRIP   mode, rail, glyph state
├──────────────────────────────────┤
│  CHOKEHOLD                       │  FACEPLATE      the music is the hero
│  SLEEP TOKEN · TAKE ME BACK…     │
│  K:4 B:7 S:2 …        [ANALYZED] │
├──────────────────────────────────┤
│  ───────▮────────────  02:14     │  TRANSPORT      one hardware baseline
│  PREV  PLAY  NEXT  RNG [ORDER|RNG]│
├──────────────────────────────────┤
│  SCAN > _                        │  LEDGER         choosing, calm
│  HOT │ MIXES │ ALBUMS │ NEXT 02  │
│  295 CHOKEHOLD ········· 05:04   │
└──────────────────────────────────┘
```

One thing is loud at a time. The current track may glitch, bow, and tear
like type on a mistreated CRT; the library below it stays a readable
ledger. Orange means current/action/hot. Cyan means RNG/analysis/deck.
Ink means ORDER. Dim means engraved.

## THE UNIT KNOWS THE FUTURE

Every track is decoded once and analysed offline. From that single pass:

- **Epic segments** — judged *song-relative*: a section qualifies only if
  the song itself has dynamics (P90−P25 energy contrast). A loudness-war
  master gets zero drama, a Sleep Token climax gets exactly its climaxes.
  Ten seconds before a drop the UI holds its breath: grid dims, telemetry
  fades — then the punch.
- **Cue points** — track boundaries inside DJ mixes, found as novelty
  peaks. While a mix plays, the faceplate prints a cue ladder (tap a row
  to jump the tape), the transport buttons become CUE−/CUE+, and the
  system strip counts cues instead of advertising the Glyph.
- **Training profiles** — pulse, tempo confidence, low-end impact, transients,
  sustained drive, stability, and aggression. RUN, WEIGHTS, GRIT, and
  STATIC use different evidence instead of pretending one gym score fits all.
- **Mix heat** — cue-bounded listening exposure. Playing a mix through once is
  neutral; segments you replay or deliberately revisit become HOT jump targets
  and light up on the tape rail.

## TWO RAILS

`NEXT` follows one of two futures. The **ORDER** rail is deterministic —
the album, in order. The **RNG** rail is a smart generated future —
favourites re-injected every 5–20 tracks, never the same artist
back-to-back, never a mix invading a song queue. A small slide switch
above NEXT and RNG shows which rail owns the future; holding PREV/NEXT
forces the ORDER rail no matter what. `RNG` itself is a one-shot random
jump — a real button, never a mode.

**UP NEXT outranks both rails.** Hold a track to open the loader, tap more
tracks in the order you want them, then press `[QUEUE]`. The `NEXT nn` ledger
tab shows the complete effective future: HELD priority first, then the generated
ORDER/RNG rail. Every occurrence can be removed; `[CLR HELD]` removes only your
explicit picks and leaves the rail intact.
Normal track taps still mean play now. A play-now selection starts a new
context and clears the previous explicit schedule; changing ORDER/RNG preserves
it. Song and mix pools remain separate. The exact behavior and edge cases are
in [`docs/UP_NEXT.md`](docs/UP_NEXT.md).

## HOT NOW

Plays are credited scrobble-style (≥50% or 4 minutes). Skips count
against. Everything decays with a 45-day half-life, so the unit follows
your taste instead of your history. Hot tracks wear a flame; albums
holding one wear it on the tile.

## DECK PROMPT

The ledger's SCAN line is a prompt. It filters as you type, and it takes
verbs (`.` or `>` — the dot needs no keyboard switch):

```
.hot     your current heat
.gym     training selector — RUN · WEIGHTS · GRIT · STATIC
.run     zone-4 intervals, stride-locked near 170 (.cardio still works)
.weights impact, transients, and contrast for lifting
.grit    aggressive sustained drive (.grift is accepted too)
.static  stable, lower-jolt focus for holds and mobility
.mix     every cassette
.rng     ten at random
```

Type `.` to open the command layer; it narrows as you continue (`.g` shows
`.gym` and `.grit`). While the keyboard is open, both command suggestions and
song/mix matches rise above SCAN instead of being hidden below it. Tap a
suggestion to run it. Accepted aliases still resolve to their canonical command
without cluttering the list.

Playing from a training result starts a named **workout session**: the queue
locks to that qualified profile until you tap its `[RUN/WEIGHTS/GRIT/STATIC
· END]` engraving in the system strip. Playing from HOT (the shelf or `.hot`)
fences the rail the same way under `[HOT · END]`, and also ends when you start
a track from any other shelf. Inside a fence the rail latch still decides the
walk: ORDER goes row by row from the tapped track, RNG shuffles within it. Personal heat breaks close ranking ties
but can no longer turn an unsuitable track into a workout match.

## THE GLYPH TOY

The matrix is the second screen, and arguably the first:

- **Playing** — a spinning turntable with live instrument zones; a
  cassette whose reels trade tape as a mix progresses.
- **Paused** — the ampelmann sleeps, Zs drift, a quiet 24-hour clock
  keeps watch. Same scene on the always-on display.
- **The button** — press and hold: shutter plates close over the live
  animation with the time printed on them. Release early — you just
  checked your watch. Hold on — the plates meet, the punch-in fires,
  playback toggles, and the shutter reopens on the new state. The punch
  keys off the *real* player state, so it can never reveal a lie.

## THE BACK OF THE UNIT

Tap the LF-1 nameplate in the system strip and the whole device flips
over. On the back: the operator's manual, silkscreened over the unit's
*actual* circuit — every IC package is a real source file, every trace a
real call path.

```
   J3·MEDIASTORE ─┐                         J4·ANDROID AUTO
   ┌U1────────┐  ┌U2────────┐  ┌U3────────┐
   │LOCAL.LIB ├──┤ANLYS.REPO├──┤TRK.ANLYZR│      analysis deck
   └──────────┘  └──────────┘  └─┬──┬──┬──┘
   ┌U4──────┐  ┌X1─────┐  ┌U5────┴┐ ┌┴U6───────┐
   │FLAC.DEC│  │FASTFFT│  │PROFILE│ │PLAYSTATS │
   └────────┘  └───────┘  └───────┘ └──────────┘
        ·  ·  ·  [ operator's manual here ]  ·  ·  ·
   J1·AUDIOFLINGER ─┐
   ┌U7───────┐  ┌U8───────┐  ┌U9──────┐  ┌U10────┐
   │AUDIO.SVC├──┤EXOPLAYER├──┤PLYB.BUS├──┤PLYB.VM│  playback deck
   │    └──── MEDIA.LIBRARY SESSION ──────────── J4│
   └─────────┘  └─────────┘  └───┬────┘  └───────┘
   ┌U11──────┐  ┌U12─────┐  ┌U13─┴─────┐
   │GLYPH.SVC├──┤PHOSPHOR├──┤P3.ENGINE ├── J2·GLYPH 25×25
   └─────────┘  └────────┘  └──────────┘
```

DIP switches for phone skin override, Android Auto artwork, and machine
voice. Car artwork defaults independently to POCKET so phone brightness can
never change it. A serial number is minted on first
run. Your lifetime listening hours are etched. First launch opens on the
back, because unboxing means reading the manual.

## FIELD / POCKET

Dim the screen below 25% (or flip the DIP) and the unit becomes a
different device: 1989-handheld LCD glass, pixel font, two-bit tone
ramp, Bayer dithering where alpha used to be. The CRT effects stay on
the FIELD skin — a passive matrix doesn't bend near a magnet, so
POCKET's title ghosts like slow pixels instead. Hardware conditions,
not styles.

## ANDROID AUTO / HONDA e

Android Auto sees LF-1 as an offline Media3 library with up to four parked-safe
destinations: **Hot now**, **Albums**, **Mixes**, and **All songs**. Selecting
a song builds a songs-only queue; selecting a mix builds a mixes-only queue,
preserving the unit's existing separation. Voice requests delivered by the host
are resolved against local media; the first Honda e voice run remains a live
acceptance check.

Phone-scheduled UP NEXT items live in that same Media3 timeline, so automatic
transitions and steering-wheel NEXT consume them before returning to ORDER/RNG.
Hosts decide whether to expose their standard queue page; no extra car browse
destination is required.

The head unit owns its typography, chrome, transport buttons, and final layout.
`AA ART` on the rear panel therefore controls the parts LE FLAC is allowed to own:
browse/now-playing artwork and content-style hints. It defaults to **POCKET**;
**FIELD** uses the beige/orange/cyan instrument palette. Hosts may override
layout hints, but playback and browsing do not depend on them. Because Android
shares one media session between the car and system controls, this artwork can
also appear in the phone's notification/lock-screen media card; the Compose
faceplate itself remains on its independent `SKIN` setting.

For the first Honda e test, install and open LE FLAC once, grant **Music and
audio**, then connect while parked using the Android Auto data USB port and
a certified data cable. Sideloaded builds require Android Auto developer mode
and **Unknown sources**. Enable **LF-1 OFF** or **LF-1 AP** under Customize launcher, then
disconnect and reconnect. Open LE FLAC from the app drawer/media-source picker,
not from the generic active-media card. The complete live-car checklist is
in [`docs/ANDROID_AUTO.md`](docs/ANDROID_AUTO.md).

## OPERATING

```sh
scripts/fetch_glyph_sdk.sh  # one-time: pull the Glyph Matrix SDK from
                            # Nothing's official developer kit (their
                            # license forbids us bundling it)
make run                    # build, install, launch on a connected phone
make install-phone          # same-key upgrade; preserves library/settings
make build                  # assemble the APK
git submodule update --init --recursive  # once before building AirPlay
make build FLAVOR=airplay   # opt-in APK
./gradlew :tx:assembleDebug # standalone experimental transmitter
./gradlew testOfflineDebugUnitTest testAirplayDebugUnitTest
scripts/push_music.sh DIR   # push a folder of music to the device
```

Download [stable LF-1 OFF](https://github.com/mandrigin/leflac/releases/latest) or the [Direct-compatible OFF and TX prerelease](https://github.com/mandrigin/leflac/releases/tag/tx-v0.1.5).
The AP edition is parked at [1.5.0](https://github.com/mandrigin/leflac/releases/tag/v1.5.0).
**LF-1 AP** keeps `app.nogarbo.leflac` and upgrades the original player, including
the AirPlay betas. **LF-1 OFF** installs separately as `app.nogarbo.leflac.offline`.
On 1.4.x, installing AP adds network permission. For a completely offline
installation use OFF alone. Read [how local handoff works](docs/EDITIONS.md)
before removing a previous installation.

GitHub ships non-debuggable builds with the existing sideload certificate.
A local build signed with a different key cannot update a published APK.

For a local sideload build, install the prerequisites above and use
`-Psideload=true` to sign with your local Android debug key. Without that
flag, release builds remain unsigned. Verify APK alignment with Android
Build Tools 35.0.0 and the pinned NDK before distributing either flavor.

```sh
./gradlew -Psideload=true assembleOfflineRelease assembleAirplayRelease
scripts/check_apk_alignment.sh app/build/outputs/apk/*/release/*.apk
```

LE FLAC requires Android 14 or later and a local music library.
It scans MediaStore. For the Glyph Matrix on a Nothing Phone (3),
add LE FLAC as a Glyph Toy in settings. The design spec lives in `docs/`.

Issues are welcome. PRs that add garbo will be politely declined —
read NO GARBO first; it is load-bearing.

## OPERATOR'S NOTES

- The boot self-test runs once a day. Surprise has a half-life.
- When the unit rests, everything rests. Stillness is what makes the
  active state feel alive.
- The flame means heat. The barbell means drive. The inversion means now.
- Analysis caches are gzipped and disposable; profiles and stats are not.
- If the glyph button goes quiet after an update, re-add the toy. The
  system holds grudges against rebinding.

## LICENSE

Apache License 2.0 — see [LICENSE](LICENSE) and [NOTICE](NOTICE).

Third-party parts on the board:

| PART | ORIGIN | TERMS |
|---|---|---|
| Glyph Matrix SDK | © Nothing Technology Limited | Nothing's developer terms — no redistribution, so it is **not** in this repo; `scripts/fetch_glyph_sdk.sh` pulls it from [the official developer kit](https://github.com/Nothing-Developer-Programme/GlyphMatrix-Developer-Kit) |
| Media3 1.10.1 · AndroidX · Gson | Google | Apache-2.0 |
| AirPlay 2 sender and CastBridge changes | Andreas Wendorf, Wesley DeLand | Apache-2.0 and [third-party notices](third_party/airplay/licenses/THIRD-PARTY-NOTICES.txt) |
| JTransforms | Piotr Wendykier | BSD-2 |
| VT323 (`lcd_font`) | Peter Hull | SIL OFL 1.1 |
| Press Start 2P (`pixel_font`) | CodeMan38 | SIL OFL 1.1 |

---

SN-XXXXXXX · MADE ON EARTH · WITH LOVE AND LOTS OF AI · NO USER SERVICEABLE PARTS INSIDE
*(there are, in fact, only user serviceable parts inside — it's source code)*
