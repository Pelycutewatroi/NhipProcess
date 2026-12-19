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
