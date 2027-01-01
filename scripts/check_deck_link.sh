#!/usr/bin/env bash
# Only use with a disposable emulator. Seeds LF-1 settings, stats and queue.
set -euo pipefail
serial=${ANDROID_SERIAL:?Set ANDROID_SERIAL to a disposable emulator}
[[ $serial == emulator-* ]] || exit 2
device() { adb -s "$serial" "$@"; }
[[ $(device shell getprop ro.kernel.qemu) == 1 ]] || exit 2
if ! device shell test -f /sdcard/Music/signal.flac; then
    mkdir -p build
    ffmpeg -v error -y -f lavfi -i sine=frequency=321:duration=6:sample_rate=44100 \
        -ac 2 -c:a flac build/deck-signal.flac
    device push build/deck-signal.flac /sdcard/Music/signal.flac
    device shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE \
        -d file:///sdcard/Music/signal.flac
fi
ap=app.nogarbo.leflac
off=$ap.offline
permission=android.permission.READ_MEDIA_AUDIO
stage() {
    local result
    result=$(device shell am instrument -w -e deckStage "$2" -e class "$ap.data.DeckLinkDeviceTest" \
        "$1.test/androidx.test.runner.AndroidJUnitRunner")
    echo "$result"
    [[ "$result" == *"OK (1 test)"* ]]
}
for pkg in "$ap" "$off"; do
    device shell pm grant "$pkg" "$permission"
    device shell content read --uri "content://$pkg.deck/v1" 2>&1 | grep 'SecurityException'
done
stage "$ap" seed
device shell pm revoke "$ap" "$permission"
trap 'device shell pm grant "$ap" "$permission"' EXIT
stage "$off" denied
device shell pm grant "$ap" "$permission"
stage "$off" receive
stage "$ap" return
