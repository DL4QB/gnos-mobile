#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DW_TOOLS="${DW_TOOLS:-$HOME/.cache/gnos-mobile-tools/direwolf}"
GEN_PACKETS="$DW_TOOLS/gen_packets"
ATEST="$DW_TOOLS/atest"
NDK="${ANDROID_NDK_HOME:-$HOME/Android/Sdk/ndk/29.0.14206865}"
TOOLCHAIN="$NDK/build/cmake/android.toolchain.cmake"
JOBS="$(nproc)"

TMPDIR="$(mktemp -d)"
trap 'rm -rf "$TMPDIR"' EXIT

echo "=== 1. Host-Build ==="
cmake -S "$SCRIPT_DIR" -B "$TMPDIR/build-host" -DCMAKE_BUILD_TYPE=Release >/dev/null
cmake --build "$TMPDIR/build-host" -j"$JOBS" >/dev/null
HOST_TEST="$TMPDIR/build-host/host_test"
echo "Host-Build OK"

echo "=== 2. NDK-Builds (arm64-v8a, armeabi-v7a, x86_64) ==="
for abi in arm64-v8a armeabi-v7a x86_64; do
    cmake -S "$SCRIPT_DIR" -B "$TMPDIR/build-$abi" \
        -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" \
        -DANDROID_ABI="$abi" \
        -DANDROID_PLATFORM=android-26 \
        -DCMAKE_BUILD_TYPE=Release >/dev/null &
done
wait

for abi in arm64-v8a armeabi-v7a x86_64; do
    cmake --build "$TMPDIR/build-$abi" -j"$JOBS" >/dev/null &
done
wait

for abi in arm64-v8a armeabi-v7a x86_64; do
    SO="$TMPDIR/build-$abi/libgnosmodem.so"
    if [ ! -f "$SO" ]; then
        echo "FEHLER: $SO fehlt"
        exit 1
    fi
    echo "NDK-Build $abi OK: $(basename "$SO")"
done

echo "=== 3. Akzeptanztest RX (gen_packets -B 2400 -J -n 100) ==="
for sr in 44100 48000; do
    for fx in 0 16; do
        wav="$TMPDIR/rx_${sr}_${fx}.wav"
        if [ "$fx" -eq 0 ]; then
            "$GEN_PACKETS" -B 2400 -J -n 100 -r "$sr" -o "$wav" >/dev/null 2>&1
        else
            "$GEN_PACKETS" -B 2400 -J -n 100 -r "$sr" -X 16 -o "$wav" >/dev/null 2>&1
        fi

        atest_out="$("$ATEST" -B 2400 -J "$wav" 2>&1 || true)"
        atest_cnt="$(echo "$atest_out" | grep -oE '[0-9]+ packets decoded' | grep -oE '^[0-9]+' || echo 0)"

        host_out="$("$HOST_TEST" rx "$wav")"
        host_cnt="$(echo "$host_out" | sed -n 's/^RX_COUNT=//p')"

        min_req=$((atest_cnt - 2))
        echo "RX sr=$sr fx25=$fx: host=$host_cnt atest=$atest_cnt (min=$min_req)"
        if [ "$host_cnt" -lt "$min_req" ]; then
            echo "FEHLER: host_cnt ($host_cnt) < atest_cnt - 2 ($min_req)"
            exit 1
        fi
    done
done

echo "=== 4. Akzeptanztest TX + Loopback + DCD ==="
for sr in 44100 48000; do
    for fx in 0 16; do
        wav="$TMPDIR/tx_${sr}_${fx}.wav"
        "$HOST_TEST" tx "$sr" "$fx" "$wav"

        atest_out="$("$ATEST" -B 2400 -J "$wav" 2>&1 || true)"
        atest_cnt="$(echo "$atest_out" | grep -oE '[0-9]+ packets decoded' | grep -oE '^[0-9]+' || echo 0)"
        echo "TX atest sr=$sr fx25=$fx: decoded=$atest_cnt (erwartet 4)"
        if [ "$atest_cnt" -ne 4 ]; then
            echo "FEHLER: atest dekodierte $atest_cnt statt 4 Rahmen"
            exit 1
        fi
    done
done

echo "=== ALLE TESTS BESTANDEN ==="
