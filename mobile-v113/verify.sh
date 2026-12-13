#!/usr/bin/env bash
set -euo pipefail
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell svc wifi disable
adb shell svc data disable
adb install v112-apk/PulseForge-X.apk
adb install verification/TradeResetVerification.apk
run_phase() {
    adb shell am instrument -w -r -e phase "$1" com.pulseforge.xmobile.test/com.pulseforge.xmobile.TradeResetVerification | tee "$RUNNER_TEMP/pfx-$1.txt"
    grep -Fx "PFX_VERIFY_OK $1" "$RUNNER_TEMP/pfx-$1.txt"
    grep -Fx 'INSTRUMENTATION_CODE: -1' "$RUNNER_TEMP/pfx-$1.txt"
}
run_phase seed
adb install -r signed/PulseForge-X-Mobile-V11.3.apk
run_phase verify
