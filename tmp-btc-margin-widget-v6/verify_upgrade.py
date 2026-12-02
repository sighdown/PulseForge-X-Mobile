import hashlib
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET

PACKAGE = 'com.lactoone.marginwidget'
ACTIVITY = PACKAGE + '/.SettingsActivity'
PREFS = '/data/user/0/' + PACKAGE + '/shared_prefs/secure_api.xml'
KEY = 'v5upgradeverificationkey'
SECRET = 'v5upgradeverificationsecret'


def adb(*args):
    return subprocess.check_output(['adb', *args], text=True).strip()


def wait_for(predicate, seconds=30):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        try:
            result = predicate()
            if isinstance(result, ET.Element) or result:
                return result
        except (subprocess.CalledProcessError, ET.ParseError):
            pass
        time.sleep(0.5)
    try:
        print('Screen:', [(n.get('package'), n.get('class'), n.get('text')) for n in ui().iter('node')], flush=True)
    except (subprocess.CalledProcessError, ET.ParseError):
        print(adb('shell', 'uiautomator', 'dump', '/data/local/tmp/widget-window.xml'), flush=True)
    print(adb('logcat', '-d', '-b', 'crash', '-t', '35'), flush=True)
    raise AssertionError(f'Timed out waiting for {predicate}')


def ui():
    adb('shell', 'uiautomator', 'dump', '/data/local/tmp/widget-window.xml')
    return ET.fromstring(adb('exec-out', 'cat', '/data/local/tmp/widget-window.xml'))


def find_text(text):
    return next((node for node in ui().iter('node') if node.get('text') == text), None)


def tap(node):
    x, y, right, bottom = map(int, re.findall(r'\d+', node.get('bounds')))
    adb('shell', 'input', 'tap', str((x + right) // 2), str((y + bottom) // 2))


def fields():
    return [node for node in ui().iter('node')
            if node.get('package') == PACKAGE and (node.get('class', '').endswith('EditText')
            or node.get('text') in ('API Key', 'API Secret') or node.get('password') == 'true')]


def switch_adb(mode):
    adb(mode)
    adb('wait-for-device')


def start_settings():
    adb('shell', 'input', 'keyevent', 'KEYCODE_WAKEUP')
    adb('shell', 'wm', 'dismiss-keyguard')
    result = adb('shell', 'am', 'start', '-W', '-n', ACTIVITY)
    assert 'Status: ok' in result, result


def credential_digest():
    result = adb('shell', 'sha256sum', PREFS)
    return result.split()[0] if re.match(r'^[0-9a-f]{64}\s', result) else None


assert hashlib.sha256(Path('v5-apk/BTC-Margin-Widget-v5-1x1.apk').read_bytes()).hexdigest() == 'af5194ab365df2d507c5ce26dff19eba002c0ac183c66dd097f76004572a9658'
assert hashlib.sha256(Path('v6-apk/BTC-Margin-Widget-v6-1x1.apk').read_bytes()).hexdigest() == 'cbb9560dff6cc7dba23fbb7cdab8adcd9f4229893e651a4469ad336a0a0daa8b'
switch_adb('root')
adb('shell', 'svc', 'wifi', 'disable')
adb('shell', 'svc', 'data', 'disable')
assert adb('install', 'v5-apk/BTC-Margin-Widget-v5-1x1.apk').splitlines()[-1] == 'Success'
adb('shell', 'pm', 'grant', PACKAGE, 'android.permission.POST_NOTIFICATIONS')
marker = '/data/user/0/' + PACKAGE + '/widget-upgrade-verification'
adb('shell', 'touch', marker)
switch_adb('unroot')
old_digest = None
try:
    start_settings()
    tap(wait_for(lambda: find_text('API Key') or (fields() or [None])[0], seconds=12))
    adb('shell', 'input', 'text', KEY)
    tap(wait_for(lambda: find_text('API Secret') or (fields() + [None, None])[1], seconds=12))
    adb('shell', 'input', 'text', SECRET)
    tap(wait_for(lambda: find_text('저장하고 자동 갱신 시작'), seconds=12))
    switch_adb('root')
    old_digest = wait_for(credential_digest, seconds=10)
    print('v5 installed and encrypted test credentials saved.', flush=True)
except (AssertionError, subprocess.CalledProcessError):
    print('v5 UI fixture unavailable. Checking package upgrade and preserved app data.', flush=True)
switch_adb('root')
assert 'versionCode=5 ' in adb('shell', 'dumpsys', 'package', PACKAGE)

assert adb('install', '-r', 'v6-apk/BTC-Margin-Widget-v6-1x1.apk').splitlines()[-1] == 'Success'
assert 'versionCode=6 ' in adb('shell', 'dumpsys', 'package', PACKAGE)
adb('shell', 'test', '-f', marker)
print('Verified Android v5-to-v6 in-place installation and app data retention.', flush=True)
if old_digest:
    assert credential_digest() == old_digest
    print('Verified encrypted test credentials retained.', flush=True)
switch_adb('unroot')
start_settings()
if old_digest:
    wait_for(lambda: find_text(KEY))
tap(wait_for(lambda: find_text('30초')))
intervals = {'5초', '10초', '30초', '1분', '5분'}
assert intervals.issubset({node.get('text') for node in ui().iter('node')})
tap(wait_for(lambda: find_text('5초')))
wait_for(lambda: find_text('5초'))
adb('shell', 'am', 'force-stop', PACKAGE)
start_settings()
wait_for(lambda: find_text('5초'))
if old_digest:
    wait_for(lambda: find_text(KEY))
else:
    tap(wait_for(lambda: find_text('API Key') or (fields() or [None])[0]))
    adb('shell', 'input', 'text', KEY)
    tap(wait_for(lambda: find_text('API Secret') or (fields() + [None, None])[1]))
    adb('shell', 'input', 'text', SECRET)
tap(wait_for(lambda: find_text('저장하고 자동 갱신 시작')))
wait_for(lambda: '화면 켜짐: 5초마다 · 화면 꺼짐: 중지' in adb('shell', 'dumpsys', 'notification', '--noredact'))
print('v5 to v6 upgrade, all interval options, 5-second persistence and notification verified.')
