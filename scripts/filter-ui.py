"""Exercise the signed release on the disposable API 35 emulator only."""
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

def adb(*args):
    return subprocess.check_output(['adb', *args], timeout=26)

assert adb('shell', 'getprop', 'ro.kernel.qemu').strip() == b'1'

def tap(node):
    x,y,x2,y2 = map(int,re.findall(r'\d+',node.get('bounds')))
    adb('shell','input','tap',str((x+x2)//2),str((y+y2)//2))
    time.sleep(.45)

def capture(name,required):
    for attempt in range(6):
        try:
            adb('shell','uiautomator','dump','/data/local/tmp/tm.xml')
            xml=adb('exec-out','cat','/data/local/tmp/tm.xml')
            entries=list(ET.fromstring(xml).iter('node'))
        except (subprocess.SubprocessError, ET.ParseError):
            time.sleep(1)
            continue
        labels={n.get('text'):n for n in entries if n.get('text')}
        if "Pixel Launcher isn't responding" in labels and 'Wait' in labels:
            tap(labels['Wait'])
            continue
        Path('evidence/'+name+'.xml').write_bytes(xml)
        if all(s in labels for s in required):
            Path('evidence/'+name+'.png').write_bytes(adb('exec-out','screencap','-p'))
            return labels
        time.sleep(1)
    raise AssertionError((name,required))

home=capture('release',['Task Manager','Lọc','vn.probe','Dừng'])
assert any('RSS ' in s and 'RSS —' not in s for s in home)
tap(home['Lọc'])
options=capture('filter',['Lọc tiến trình','Ứng dụng bên thứ ba','Ứng dụng hệ thống','Áp dụng','Mặc định'])
assert options['Ứng dụng bên thứ ba'].get('checked')=='true'
assert options['Ứng dụng hệ thống'].get('checked')=='false'
tap(options['Ứng dụng hệ thống'])
changed=capture('changed',['Ứng dụng hệ thống','Áp dụng'])
assert changed['Ứng dụng hệ thống'].get('checked')=='true'
tap(changed['Mặc định'])
reset=capture('reset',['Ứng dụng hệ thống','Áp dụng'])
assert reset['Ứng dụng hệ thống'].get('checked')=='false'
tap(reset['Áp dụng'])
home=capture('default',['vn.probe','Dừng'])
# Regression: a view switch must always lead back to the process list.
tap(home['Quy tắc'])
rules=capture('rules',['Chưa có quy tắc nào.','Đang chạy'])
tap(rules['Đang chạy'])
home=capture('bug-rules-back',['vn.probe','Dừng'])
tap(home['Đã dừng'])
stopped=capture('stopped-view',['Đang chạy'])
tap(stopped['Đang chạy'])
home=capture('running-again',['vn.probe','Dừng'])
# Regression: applying the defaults must not destroy a custom filter.
def open_filter(screen,name):
    tap(screen['Lọc'] if 'Lọc' in screen else screen['Lọc •'])
    return capture(name,['Lọc tiến trình','Ứng dụng hệ thống','Áp dụng','Mặc định'])
options=open_filter(home,'custom-open')
tap(options['Ứng dụng hệ thống'])
tap(options['Áp dụng'])
screen=capture('custom-applied',['Lọc •'])
options=open_filter(screen,'custom-reopen')
tap(options['Mặc định'])
tap(capture('custom-reset',['Áp dụng'])['Áp dụng'])
screen=capture('custom-defaulted',['Lọc','Cài đặt'])
time.sleep(9)
options=open_filter(screen,'custom-again')
tap(options['Cấu hình của tôi'])
back=capture('bug-filter-restore',['Ứng dụng hệ thống','Áp dụng'])
assert back['Ứng dụng hệ thống'].get('checked')=='true'
tap(back['Mặc định'])
tap(capture('restore-reset',['Áp dụng'])['Áp dụng'])
time.sleep(9)
# Android stops the probe's background service after about a minute, and resuming its old activity
# does not start it again. Restart it so there is a background app to look for.
adb('shell','am','force-stop','vn.probe')
adb('shell','am','start','-W','-n','vn.probe/.Probe')
time.sleep(1)
adb('shell','am','start','-W','-n','vn.nhip/.Main')
time.sleep(4)
home=capture('default-again',['vn.probe','Dừng'])
# Check the actual confirmation target before allowing a write.
tap(home['Task Manager Probe'])
detail=capture('detail',['Dừng một lần'])
tap(detail['Dừng một lần'])
confirm=capture('confirm',['Dừng một lần'])
assert any(s.endswith('\nvn.probe') and 'User 0 • 1' in s for s in confirm)
button=next(n for s,n in confirm.items() if s.casefold()=='dừng một lần' and n.get('clickable')=='true')
tap(button)
after=capture('after-stop',['Task Manager','Lọc'])
assert 'vn.probe' not in after

# Both themes and all three tabs, following the system setting.
for night,name in (('yes','dark'),('no','light')):
    adb('shell','cmd','uimode','night',night)
    adb('shell','am','force-stop','vn.probe')
    adb('shell','am','start','-W','-n','vn.probe/.Probe')
    time.sleep(1)
    adb('shell','am','start','-W','-n','vn.nhip/.Main')
    time.sleep(4)
    screen=capture(name+'-home',['Task Manager','Lọc','vn.probe'])
    tap(screen['Lọc'])
    capture(name+'-filter',['Lọc tiến trình','Áp dụng'])
    adb('shell','input','keyevent','KEYCODE_BACK')
    time.sleep(1)
    screen=capture(name+'-home',['Task Manager','Lọc','vn.probe'])
    tap(screen['Task Manager Probe'])
    capture(name+'-detail',['Dừng một lần'])
    adb('shell','input','keyevent','KEYCODE_BACK')
    time.sleep(1)
    screen=capture(name+'-home',['Lịch sử','Cài đặt'])
    tap(screen['Cài đặt'])
    screen=capture(name+'-settings',['Giao diện','Tiến trình'])
    tap(screen['Lịch sử'])
    screen=capture(name+'-history',['Lịch sử thao tác','Tiến trình'])
    tap(screen['Tiến trình'])
    capture(name+'-back',['Lọc','vn.probe'])
