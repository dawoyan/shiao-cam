"""Drives the optimized APK on an emulator: opens it, takes photos in two modes and checks that they were saved."""
import re, subprocess, sys, time
P = 'com.dawoyan.shiaocam'
LOGS = 'AnimalBeauty,PortraitStack,UltraMerge,SmartCamStack,SmartCamEdit,AndroidRuntime,ActivityTaskManager'
def sh(*a, **k): return subprocess.run(['adb', 'shell', *a], capture_output=True, text=True, **k).stdout
def shot(name): open(f'shots/{name}.png', 'wb').write(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout)
def ui():
    for _ in range(5):
        sh('uiautomator', 'dump', '/sdcard/ui.xml'); x = sh('cat', '/sdcard/ui.xml')
        if '<node' in x: return x
        time.sleep(1)
    return ''
def tap(pattern):
    for _ in range(8):
        m = re.search(r'<node[^>]*(?:text|content-desc)="' + pattern + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', ui())
        if m: a, b, c, d = map(int, m.groups()); sh('input', 'tap', str((a + c) // 2), str((b + d) // 2)); time.sleep(2); return
        time.sleep(1)
    fail('not on screen: ' + pattern)
def photos(): return [f for f in sh('ls', '/sdcard/Pictures/Smart\\ Cam/').split() if f.endswith('.jpg') and not f.startswith('.')]
def fail(why):
    shot('failed'); print('SCREEN', [t for t in re.findall(r'(?:text|content-desc)="([^"]+)"', ui())]); print(subprocess.run(['adb', 'logcat', '-d', '-b', 'crash'], capture_output=True, text=True).stdout[-9000:]); pid = sh('pidof', P).strip(); print('\n'.join([l[:260] for l in subprocess.run(['adb', 'logcat', '-d', '--pid', pid], capture_output=True, text=True).stdout.splitlines() if ' V ' not in l][-170:]) if pid else 'no process', flush=True); sys.exit('SMOKE FAILED: ' + why)
def alive():
    if not sh('pidof', P).strip(): fail('app is not running')
    crash = subprocess.run(['adb', 'logcat', '-d', '-b', 'crash'], capture_output=True, text=True).stdout
    if P in crash: print(crash[-6000:]); fail('app crashed')
def take(name, prefix, wait):
    if 'responding' in ui(): tap('Wait')
    before = set(photos()); sh('input', 'keyevent', 'KEYCODE_VOLUME_UP')
    for _ in range(wait):
        time.sleep(1); new = [f for f in set(photos()) - before if f.startswith(prefix)]
        if new: print('saved', name, new); time.sleep(4); alive(); shot(name); return
    alive(); fail(f'{name}: no photo saved, have {photos()}')
for p in ('CAMERA', 'RECORD_AUDIO', 'ACCESS_FINE_LOCATION', 'ACCESS_COARSE_LOCATION'): sh('pm', 'grant', P, 'android.permission.' + p)
# The emulator's own home screen may freeze; its dialog would cover the app.
sh('settings', 'put', 'global', 'hide_error_dialogs', '1'); sh('am', 'broadcast', '-a', 'android.intent.action.CLOSE_SYSTEM_DIALOGS'); time.sleep(20)
subprocess.run(['adb', 'logcat', '-c']); sh('am', 'start', '-W', '-n', P + '/.MainActivity'); time.sleep(12); alive(); shot('start')
take('normal photo', 'SmartCam_', 40)
tap('Choose photo mode'); shot('modes'); tap('Portrait stack'); time.sleep(5); shot('portrait-stack')
for n in (1, 2, 3): take(f'portrait stack {n}', 'SmartCam_portrait_', 120)
tap('Choose photo mode'); tap('Ultra'); time.sleep(5)
take('ultra', 'SmartCam_ultra_', 120)
log = subprocess.run(['adb', 'logcat', '-d', '-s', LOGS], capture_output=True, text=True).stdout; print(log[-4000:])
if 'AnimalBeauty' in log: fail('animal step failed')
print('SMOKE OK')
