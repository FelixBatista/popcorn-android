#!/usr/bin/env bash
set -euo pipefail

# Reserve a separate ADB server and pass explicit emulator serials.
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
    qemu=$("${adb_command[@]}" -s "$serial" shell getprop ro.kernel.qemu | tr -d '\r')
    [[ "$qemu" == 1 ]] || { echo "$serial is not an Android emulator." >&2; exit 1; }
    "${adb_command[@]}" -s "$serial" shell getprop ro.build.version.sdk
    "${adb_command[@]}" -s "$serial" shell getprop ro.product.cpu.abi
done

if [[ "${1:-}" != --skip-build ]]; then
    ./gradlew :base:assembleDebugAndroidTest :mobile:assembleDebug :mobile:assembleDebugAndroidTest \
        :tv:assembleDebug :tv:assembleDebugAndroidTest --console=plain
fi

install_apk() {
    "${adb_command[@]}" -s "$1" install -r -t "$2"
}
run_tests() {
    local serial="$1" runner="$2" classes="$3" output
    output=$("${adb_command[@]}" -s "$serial" shell am instrument -w -r -e class "$classes" "$runner" 2>&1)
    printf '%s\n' "$output"
    [[ "$output" == *"OK ("* && "$output" != *"FAILURES!!!"* && "$output" != *"INSTRUMENTATION_FAILED"* && "$output" != *"Process crashed"* ]]
}

install_apk "$MOBILE_SERIAL" base/build/outputs/apk/androidTest/debug/base-debug-androidTest.apk
install_apk "$MOBILE_SERIAL" mobile/build/outputs/apk/debug/mobile-debug.apk
install_apk "$MOBILE_SERIAL" mobile/build/outputs/apk/androidTest/debug/mobile-debug-androidTest.apk
install_apk "$TV_SERIAL" tv/build/outputs/apk/debug/tv-debug.apk
install_apk "$TV_SERIAL" tv/build/outputs/apk/androidTest/debug/tv-debug-androidTest.apk

run_tests "$MOBILE_SERIAL" butter.droid.base.test/androidx.test.runner.AndroidJUnitRunner \
    butter.droid.base.pairing.PairingTransportTest,butter.droid.base.pairing.PairingAuthorizationTest,butter.droid.base.pairing.ProfilePlaybackProtectionTest,butter.droid.base.utils.SourceSwitchTest
run_tests "$MOBILE_SERIAL" org.popcorntime.android.modern.dev.test/androidx.test.runner.AndroidJUnitRunner \
    org.popcorntime.android.LibraryStoreTest,org.popcorntime.android.PlaybackResumeStoreTest,org.popcorntime.android.PlayerFeaturesTest,org.popcorntime.android.PausedHandoffPlaybackTest,org.popcorntime.android.MobilePipRecreationTest,org.popcorntime.android.DownloadItemTest,org.popcorntime.android.CatalogFragmentTest,org.popcorntime.android.DetailStreamsTest,org.popcorntime.android.ShowDetailTest,org.popcorntime.android.LocalPlaybackTest,org.popcorntime.android.ProfileEntryProtectionTest,org.popcorntime.android.StoragePathsTest,org.popcorntime.android.TorrentPlaybackTest
run_tests "$TV_SERIAL" org.popcorntime.android.modern.tv.dev.test/androidx.test.runner.AndroidJUnitRunner \
    org.popcorntime.android.tv.TVPreferencesTest,org.popcorntime.android.tv.WatchNextLibraryTest,org.popcorntime.android.tv.WatchNextProviderTest
