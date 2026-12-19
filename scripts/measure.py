"""Collect read-only ADB samples. Start the desired scenario before running."""
import json, re, statistics, subprocess, sys, time
def shell(*args):
    return subprocess.run(['adb','shell',*args],text=True,capture_output=True,timeout=18).stdout
def sample():
    rows={}
    for line in shell('ps','-A','-o','PID,UID,RSS,NAME').splitlines():
        col=line.split(None,3)
        if len(col)!=4 or not col[0].isdigit(): continue
        pid,uid,rss,name=col
        if name not in ('shizuku_server','moe.shizuku.privileged.api','vn.nhip','vn.nhip:bridge','rish'): continue
        raw=shell('cat','/proc/'+pid+'/stat')
        data=raw.rsplit(') ',1)[-1].split()
        rows[pid]={'name':name,'rssKiB':int(rss),'time':time.monotonic()}
        if len(data)>21:
            rows[pid].update(start=data[19],ticks=int(data[11])+int(data[12]),threads=int(data[17]))
    return rows
def memory(rows):
    for pid,row in rows.items():
        raw=shell('dumpsys','meminfo',pid)
        pss=re.search(r'TOTAL PSS:\s*([0-9]+)',raw)
        if pss: row['pssKiB']=int(pss[1])
scenario=sys.argv[1]
duration=int(sys.argv[2])
hz=int(shell('getconf','CLK_TCK').strip() or '0')
first=sample()
memory(first)
start=time.monotonic()
prev=sample()
samples=[]
while time.monotonic()-start<duration:
    time.sleep(2)
    rows=sample()
    for pid,row in rows.items():
        old=prev.get(pid,{})
        if hz and 'start' in row and old.get('start')==row['start']:
            row['oneCorePct']=100*(row['ticks']-old['ticks'])/(hz*(row['time']-old['time']))
    samples.append(rows)
    prev=rows
last=sample()
memory(last)
values=[sum(p['oneCorePct'] for p in group) for rows in samples
        if (group:=[p for p in rows.values() if p['name'].startswith('vn.nhip')])
        and all('oneCorePct' in p for p in group)]
print(json.dumps(dict(scenario=scenario,first=first,last=last,samples=samples,
      avg=statistics.mean(values) if values else None,peak=max(values,default=None)),indent=2))
