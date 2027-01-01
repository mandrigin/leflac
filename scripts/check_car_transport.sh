#!/usr/bin/env bash
# Disposable emulator only. Plays synthetic test audio and changes the saved queue.
set -euo pipefail
serial=${ANDROID_SERIAL:?Set ANDROID_SERIAL to a disposable emulator}
[[ $serial == emulator-* ]] || exit 2
device() { adb -s "$serial" "$@"; }
[[ $(device shell getprop ro.kernel.qemu) == 1 ]] || exit 2
mkdir -p build
for freq in 321 512; do
    name="lf-car-$freq.flac"
    ffmpeg -v error -y -f lavfi -i "sine=frequency=$freq:duration=8:sample_rate=44100" \
        -ac 2 -c:a flac "build/$name"
    device push "build/$name" "/sdcard/Music/$name"
    device shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file:///sdcard/Music/$name"
done
for pkg in app.nogarbo.leflac.offline app.nogarbo.leflac; do
    device shell pm grant "$pkg" android.permission.READ_MEDIA_AUDIO
    result=$(device shell am instrument -w -e carFixture true \
        -e class app.nogarbo.leflac.service.AndroidAutoTransportTest \
        "$pkg.test/androidx.test.runner.AndroidJUnitRunner")
    echo "$result"
    [[ "$result" == *"OK (3 tests)"* ]]
done
