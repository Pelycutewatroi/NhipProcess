"""Collect concurrently with a waiting instrumented process, on emulator only."""
import subprocess, time, pathlib, sys
root=pathlib.Path("evidence")
def adb(*args):
    return subprocess.check_output(['adb',*args],text=True).strip()
assert adb('shell','getprop','ro.kernel.qemu')=='1'
adb('logcat','-c')
with (root/'load-test.txt').open('w') as fp:
    test=subprocess.Popen(['adb','shell','am','instrument','-w','-e','class','vn.nhip.LoadTest',
                            'vn.nhip.test/androidx.test.runner.AndroidJUnitRunner'],stdout=fp)
    for name in ['E','D1','D10','D30','P30','F','G','H']:
        until=time.monotonic()+180
        while 'READY '+name not in adb('logcat','-d','-s','NhipLoad:I'):
            if time.monotonic()>until or test.poll() is not None:
                sys.exit((root/'load-test.txt').read_text()+' waiting for '+name)
            time.sleep(1)
        time.sleep(3)
        if name=='F': adb('shell','input','keyevent','KEYCODE_SLEEP')
        if name=='G':
            load=subprocess.Popen(['adb','shell','timeout 32 sh -c "while :; do sha256sum /system/framework/framework.jar >/dev/null; done"'])
        try:
            with (root/(name+'.json')).open('w') as out:
                subprocess.run(['python3','scripts/measure.py',name,'100' if name=='F' else '24'],stdout=out,check=True)
            (root/(name+'-power.txt')).write_text(adb('shell','dumpsys','power'))
        finally:
            if name=='F':
                adb('shell','input','keyevent','KEYCODE_WAKEUP')
                adb('shell','wm','dismiss-keyguard')
            if name=='G': load.wait(timeout=20)
            adb('shell','run-as','vn.nhip','touch','files/nhip-'+name)
    test.wait(timeout=120)
log=(root/'load-test.txt').read_text()
print(log)
assert 'OK (' in log
