#!/usr/bin/env bash
set -euo pipefail

if [[ $# -ne 3 || ! $1 =~ ^[0-9]+$ || ! $2 =~ ^emulator-[0-9]+$ || ! $3 =~ ^emulator-[0-9]+$ || $2 == "$3" ]]; then
    echo "Uso: $0 <porta-adb-privada> <emulator-mobile> <emulator-tv>" >&2
    exit 2
fi
adb_port=$1
phone_serial=$2
tv_serial=$3
if (( adb_port < 1024 || adb_port > 65535 || adb_port == 5037 )); then
    echo "Informe uma porta ADB privada, diferente de 5037." >&2
    exit 2
fi

cd "$(dirname "$0")/.."
unset ADB_SERVER_SOCKET ANDROID_SERIAL
adb_command=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}/platform-tools/adb
if [[ ! -x $adb_command ]]; then adb_command=$(command -v adb); fi

emulator_adb() { "$adb_command" -H 127.0.0.1 -P "$adb_port" -s "$1" "${@:2}"; }
for serial in "$phone_serial" "$tv_serial"; do
    if [[ $(emulator_adb "$serial" shell getprop ro.kernel.qemu | tr -d '\r') != 1 ]]; then
        echo "O destino $serial não foi confirmado como emulador." >&2
        exit 1
    fi
done

./gradlew :mobile:assembleDebug :mobile:assembleDebugAndroidTest :tv:assembleDebug :tv:assembleDebugAndroidTest
results=$(mktemp)
trap 'rm -f "$results"' EXIT
run_settings_tests() {
    local serial=$1 module=$2 package=$3 test_class=$4
    emulator_adb "$serial" install -r -t "$module/build/outputs/apk/debug/$module-debug.apk"
    emulator_adb "$serial" install -r -t "$module/build/outputs/apk/androidTest/debug/$module-debug-androidTest.apk"
    emulator_adb "$serial" shell am instrument -w -r -e class "$test_class" \
        "$package.test/androidx.test.runner.AndroidJUnitRunner" | tee "$results"
    if ! grep -q 'OK (' "$results" || ! grep -q 'INSTRUMENTATION_CODE: -1' "$results"; then
        echo "Falha nos testes de $module." >&2
        exit 1
    fi
}
run_settings_tests "$phone_serial" mobile org.popcorntime.android.modern.dev org.popcorntime.android.PreferencesTest
run_settings_tests "$tv_serial" tv org.popcorntime.android.modern.tv.dev org.popcorntime.android.tv.TVPreferencesTest
