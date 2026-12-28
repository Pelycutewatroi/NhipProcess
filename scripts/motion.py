"""Run the release with animations on: record the motion, grab the glass lens mid drag, fail on any crash."""
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

def adb(*args):
    return subprocess.check_output(['adb', *args], timeout=40)

assert adb('shell', 'getprop', 'ro.kernel.qemu').strip() == b'1'
SCALES = ('window_animation_scale', 'transition_animation_scale', 'animator_duration_scale')

def scales(value):
    for name in SCALES:
        adb('shell', 'settings', 'put', 'global', name, value)

def find(*labels):
    for _ in range(8):
        try:
            adb('shell', 'uiautomator', 'dump', '/data/local/tmp/motion.xml')
            nodes = ET.fromstring(adb('exec-out', 'cat', '/data/local/tmp/motion.xml')).iter('node')
        except (subprocess.SubprocessError, ET.ParseError):
            time.sleep(1)
            continue
        found = {}
        for node in nodes:
            if node.get('text'):
                x, y, x2, y2 = map(int, re.findall(r'\d+', node.get('bounds')))
                found[node.get('text')] = (str((x + x2) // 2), str((y + y2) // 2))
        if all(label in found for label in labels):
            return found
        time.sleep(1)
    raise AssertionError(labels)

def tap(at, wait=1.4):
    adb('shell', 'input', 'tap', *at)
    time.sleep(wait)

def back():
    adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
    time.sleep(1.4)

def shot(name):
    Path('evidence/' + name + '.png').write_bytes(adb('exec-out', 'screencap', '-p'))

def held(name, start, end):
    finger = subprocess.Popen(['adb', 'shell', 'input', 'swipe', *start, *end, '3500'])
    time.sleep(1.6)
    shot(name)
    finger.wait(timeout=30)
    time.sleep(1.4)

adb('logcat', '-b', 'crash', '-c')
scales('1')
try:
    for night, theme in (('no', 'light'), ('yes', 'dark')):
        adb('shell', 'cmd', 'uimode', 'night', night)
        adb('shell', 'am', 'force-stop', 'vn.nhip')
        adb('shell', 'am', 'force-stop', 'vn.probe')
        adb('shell', 'am', 'start', '-W', '-n', 'vn.probe/.Probe')
        time.sleep(1)
        adb('shell', 'am', 'start', '-W', '-n', 'vn.nhip/.Main')
        time.sleep(6)
        at = find('Tiến trình', 'Lịch sử', 'Cài đặt', 'Đang chạy', 'Đã dừng', 'Lọc', 'Xếp', 'Task Manager Probe')
        video = '/sdcard/motion-' + theme + '.mp4'
        recorder = subprocess.Popen(['adb', 'shell', 'screenrecord', '--time-limit', '90', video])
        time.sleep(1.5)
        tap(at['Task Manager Probe'], 2)
        shot('open-' + theme + '-detail')
        back()
        tap(at['Lịch sử'])
        tap(at['Cài đặt'])
        held('lens-' + theme + '-drag', at['Cài đặt'], at['Tiến trình'])
        held('lens-' + theme + '-press', at['Tiến trình'], at['Tiến trình'])
        tap(at['Đã dừng'])
        tap(at['Đang chạy'])
        tap(at['Lọc'], 2)
        shot('open-' + theme + '-filter')
        back()
        tap(at['Xếp'], 2)
        back()
        # Stopping from the list: the row crumbles into dust while the animations are on.
        tap(find('Dừng')['Dừng'], 2)
        tap(find('Dừng một lần')['Dừng một lần'], 0.3)
        shot('dust-' + theme)
        time.sleep(3)
        # After all that travelling the app must still be on the running list.
        find('Lọc', 'Đang chạy', 'Tiến trình')
        adb('shell', 'pkill', '-INT', 'screenrecord')
        recorder.wait(timeout=40)
        time.sleep(1)
        adb('pull', video, 'evidence/motion-' + theme + '.mp4')
    crashes = adb('logcat', '-b', 'crash', '-d').decode(errors='replace')
    Path('evidence/crash.txt').write_text(crashes)
    assert 'vn.nhip' not in crashes, crashes[-3000:]
finally:
    scales('0')
    adb('shell', 'cmd', 'uimode', 'night', 'no')
