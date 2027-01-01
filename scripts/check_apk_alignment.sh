#!/usr/bin/env bash
# Check both APK storage offsets and ELF LOAD segments, including dependencies.
set -euo pipefail
if [[ $# -eq 0 ]]; then
    echo "Usage: $0 APK [APK ...]" >&2
    exit 2
fi
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:?Set ANDROID_HOME to the Android SDK}}
ndk="$sdk/ndk/27.0.12077973"
objdump=("$ndk"/toolchains/llvm/prebuilt/*/bin/llvm-objdump)
zipalign=${ZIPALIGN:-"$sdk/build-tools/35.0.0/zipalign"}
work=$(mktemp -d)
trap 'rm -f "$work/lib.so" "$work/list"; rmdir "$work"' EXIT

for apk in "$@"; do
    "$zipalign" -c -P 16 4 "$apk"
    unzip -Z1 "$apk" | grep -E '^lib/(arm64-v8a|x86_64)/[^/]+[.]so$' > "$work/list"
    while IFS= read -r lib; do
        unzip -p "$apk" "$lib" > "$work/lib.so"
        "${objdump[0]}" -p "$work/lib.so" | awk -v lib="$lib" '
            $1 == "LOAD" {
                count++
                if ($NF !~ /^2[*][*][0-9]+$/ || substr($NF, 4) + 0 < 14) {
                    print lib ": invalid LOAD alignment " $NF > "/dev/stderr"
                    failed = 1
                }
            }
            END { if (!count || failed) exit 1 }
        '
    done < "$work/list"
    echo "$apk passed ZIP and 64-bit ELF alignment checks"
done
