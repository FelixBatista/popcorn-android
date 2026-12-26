#!/usr/bin/env bash
set -euo pipefail

: "${ADB_PORT:?Set ADB_PORT to the reserved ADB server port}"
: "${MOBILE_SERIAL:?Set MOBILE_SERIAL to the mobile emulator serial}"
: "${TV_SERIAL:?Set TV_SERIAL to the TV emulator serial}"
[[ "$ADB_PORT" =~ ^[0-9]+$ && "$ADB_PORT" != 5037 ]] || { echo "Use a dedicated ADB port." >&2; exit 1; }
[[ "$MOBILE_SERIAL" =~ ^emulator-[0-9]+$ && "$TV_SERIAL" =~ ^emulator-[0-9]+$ && "$MOBILE_SERIAL" != "$TV_SERIAL" ]] || {
    echo "Provide two distinct emulator serials." >&2
    exit 1
}
cd "$(dirname "$0")/.."
adb_command=("${ADB:-adb}" -H 127.0.0.1 -P "$ADB_PORT")
for serial in "$MOBILE_SERIAL" "$TV_SERIAL"; do
    [[ $("${adb_command[@]}" -s "$serial" shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]] || {
        echo "$serial is not an Android emulator." >&2
        exit 1
    }
done

if [[ " ${*} " != *" --skip-build "* ]]; then
    ./gradlew :base:assembleDebugAndroidTest --console=plain
fi
apk=base/build/outputs/apk/androidTest/debug/base-debug-androidTest.apk
runner=butter.droid.base.test/androidx.test.runner.AndroidJUnitRunner
test_class=butter.droid.base.pairing.PairingCrossDeviceTest
for serial in "$MOBILE_SERIAL" "$TV_SERIAL"; do
    "${adb_command[@]}" -s "$serial" install -r -t "$apk"
done

fingerprint() {
    local output value
    output=$("${adb_command[@]}" -s "$1" shell am instrument -w -r -e class "$test_class#reportIdentity" "$runner")
    value=$(tr -d '\r' <<<"$output" | sed -n 's/^INSTRUMENTATION_STATUS: fingerprint=//p')
    [[ "$value" =~ ^[0-9a-f]{64}$ ]] || { echo "Could not read device fingerprint." >&2; return 1; }
    printf '%s' "$value"
}
mobile_fingerprint=$(fingerprint "$MOBILE_SERIAL")
tv_fingerprint=$(fingerprint "$TV_SERIAL")
[[ "$mobile_fingerprint" != "$tv_fingerprint" ]] || { echo "Device identities must differ." >&2; exit 1; }

log=$(mktemp)
forwarded=0
reversed=0
server_pid=
cleanup() {
    if [[ -n "$server_pid" ]]; then wait "$server_pid" || true; fi
    if (( reversed )); then "${adb_command[@]}" -s "$MOBILE_SERIAL" reverse --remove tcp:39371 >/dev/null || true; fi
    if (( forwarded )); then "${adb_command[@]}" -s "$TV_SERIAL" forward --remove tcp:39372 >/dev/null || true; fi
    unlink "$log"
}
trap cleanup EXIT
"${adb_command[@]}" -s "$TV_SERIAL" forward --no-rebind tcp:39372 tcp:39371
forwarded=1
"${adb_command[@]}" -s "$MOBILE_SERIAL" reverse --no-rebind tcp:39371 tcp:39372
reversed=1
"${adb_command[@]}" -s "$TV_SERIAL" shell am instrument -w -r -e class "$test_class#exchangeBetweenDistinctDevices" \
    -e pairingRole server -e peerFingerprint "$mobile_fingerprint" "$runner" >"$log" 2>&1 &
server_pid=$!
for (( attempt=0; attempt<150; attempt++ )); do
    if grep -q 'PAIRING_SERVER_READY=true' "$log"; then break; fi
    if ! kill -0 "$server_pid" 2>/dev/null; then cat "$log"; exit 1; fi
    sleep 0.2
done
grep -q 'PAIRING_SERVER_READY=true' "$log" || { cat "$log"; exit 1; }
output=$("${adb_command[@]}" -s "$MOBILE_SERIAL" shell am instrument -w -r -e class "$test_class#exchangeBetweenDistinctDevices" \
    -e pairingRole client -e peerFingerprint "$tv_fingerprint" "$runner")
printf '%s\n' "$output"
wait "$server_pid"
server_pid=
cat "$log"
[[ "$output" == *"OK ("* && "$output" != *"FAILURES!!!"* && "$output" != *"INSTRUMENTATION_FAILED"* ]]
grep -q 'OK (' "$log"
! grep -qE 'FAILURES!!!|INSTRUMENTATION_FAILED' "$log"

# Run the additional library acceptance scenario only when requested.
if [[ " ${*} " == *" --library-acceptance "* ]]; then
    run_id=$(tr -d '-' </proc/sys/kernel/random/uuid)
    : >"$log"
    "${adb_command[@]}" -s "$TV_SERIAL" shell am instrument -w -r -e class "$test_class#libraryBetweenDistinctDevices" \
        -e pairingRole server -e pairingRunId "$run_id" -e peerFingerprint "$mobile_fingerprint" "$runner" >"$log" 2>&1 &
    server_pid=$!
    for (( attempt=0; attempt<150; attempt++ )); do
        if grep -q 'PAIRING_SERVER_READY=true' "$log"; then break; fi
        if ! kill -0 "$server_pid" 2>/dev/null; then cat "$log"; exit 1; fi
        sleep 0.2
    done
    grep -q 'PAIRING_SERVER_READY=true' "$log" || { cat "$log"; exit 1; }
    output=$("${adb_command[@]}" -s "$MOBILE_SERIAL" shell am instrument -w -r -e class "$test_class#libraryBetweenDistinctDevices" \
        -e pairingRole client -e pairingRunId "$run_id" -e peerFingerprint "$tv_fingerprint" "$runner")
    printf '%s\n' "$output"
    wait "$server_pid"
    server_pid=
    cat "$log"
    [[ "$output" == *"OK ("* && "$output" != *"FAILURES!!!"* && "$output" != *"INSTRUMENTATION_FAILED"* ]]
    grep -q 'OK (' "$log"
    ! grep -qE 'FAILURES!!!|INSTRUMENTATION_FAILED' "$log"
fi
