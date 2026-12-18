#!/usr/bin/env bash
set -euo pipefail
package=com.pulseforge.xmobile
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
# The test uses only seeded fixtures and Android lifecycle events.
adb shell svc wifi disable
adb shell svc data disable
adb install v113-apk/PulseForge-X-Mobile-V11.3.apk
adb install verification/WatchVerification.apk
run_phase() {
  adb shell am instrument -w -r -e phase "$1" "$package.test/$package.WatchVerification" | tee "$RUNNER_TEMP/pfx-watch-$1.txt"
  grep -Fx "PFX_WATCH_OK $1" "$RUNNER_TEMP/pfx-watch-$1.txt"
  grep -Fx 'INSTRUMENTATION_CODE: -1' "$RUNNER_TEMP/pfx-watch-$1.txt"
}
run_phase seed
adb install -r signed/PulseForge-X-Mobile-V11.4.apk
run_phase verify

adb shell am start -W -n "$package/.MainActivity"
adb shell pm grant "$package" android.permission.POST_NOTIFICATIONS
adb shell am start -W -n "$package/.MainActivity"
wait_state() {
  for attempt in $(seq 1 35); do
    if adb shell run-as "$package" cat shared_prefs/runtime.xml | grep -F "$1" >/dev/null; then return; fi
    sleep 1
  done
  echo "State absent: $1"
  adb logcat -d -s PfxWatch AndroidRuntime | tail -100
  return 1
}
tap_button() {
  adb shell uiautomator dump /sdcard/pfx-ui.xml >/dev/null
  adb pull /sdcard/pfx-ui.xml "$RUNNER_TEMP/pfx-ui.xml" >/dev/null
  read -r x y < <(python3 - "$RUNNER_TEMP/pfx-ui.xml" "$package:id/$1" <<'PY'
import re,sys,xml.etree.ElementTree as ET
for node in ET.parse(sys.argv[1]).iter('node'):
    if node.get('resource-id') == sys.argv[2]:
        a,b,c,d = map(int,re.findall(r'\d+',node.attrib['bounds']))
        print((a+c)//2,(b+d)//2)
        break
else:
    raise SystemExit("Button not found")
PY
)
  adb shell input tap "$x" "$y"
}
tap_button start
wait_state 'name="service_running" value="true"'
echo PFX_WATCH_OK user_start
adb shell input keyevent KEYCODE_SLEEP
sleep 6
wait_state 'name="service_running" value="true"'
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
echo PFX_WATCH_OK screen_off
adb shell input keyevent KEYCODE_HOME
pid=$(adb shell pidof "$package" | tr -d '\r')
adb shell run-as "$package" kill -9 "$pid"
wait_state 'STICKY_RESTART_RUNNING'
echo PFX_WATCH_OK sticky_restart
adb shell am start -W -n "$package/.MainActivity"
tap_button stop
wait_state 'name="watch_requested_v114" value="false"'
wait_state 'name="service_running" value="false"'
adb shell input keyevent KEYCODE_HOME
adb shell am start -W -n "$package/.MainActivity"
sleep 3
wait_state 'name="service_running" value="false"'
echo PFX_WATCH_OK user_stop_persists
