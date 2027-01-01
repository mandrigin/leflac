#!/usr/bin/env bash
# Run after installing TX debug + debugAndroidTest on a disposable emulator.
# No playback capture consent or speaker hardware required.
set -euo pipefail
serial=${ANDROID_SERIAL:?Set ANDROID_SERIAL to a disposable emulator}
[[ $serial == emulator-* ]] || exit 2
device() { adb -s "$serial" "$@"; }
[[ $(device shell getprop ro.kernel.qemu) == 1 ]] || exit 2
build=${1:-build/receiver}
cmake -S third_party/airplay -B "$build"
cmake --build "$build" --target emulator_receiver -j 4

check_relay() {
    "$build/emulator_receiver" "$1" &
    receiver=$!
    trap 'kill "$receiver" 2>/dev/null || true' EXIT
    result=$(device shell am instrument -w -e groupFixture true \
        -e class "app.nogarbo.tx.RelayTest#$2" \
        app.nogarbo.tx.test/androidx.test.runner.AndroidJUnitRunner)
    echo "$result"
    [[ "$result" == *"OK (1 test)"* ]]
    wait "$receiver"
    trap - EXIT
}
check_relay --decline failedRoomPairingNeverStartsCapture
check_relay --group delayedRoomJoinsAtFrameZeroAndLossStopsTheGroup
