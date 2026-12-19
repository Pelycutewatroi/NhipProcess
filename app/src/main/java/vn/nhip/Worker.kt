package vn.nhip

import android.app.ActivityManager
import android.content.Context
import android.os.*
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicLong
import kotlin.system.exitProcess

// Only Shizuku creates this Binder. No Android component exposes this class.
class Worker(private val context:Context) : IWorker.Stub() {
    private val caller = context.applicationInfo.uid
    private val user = caller / 100000
    private val amClass by lazy { Class.forName("android.app.IActivityManager") }
    private val am by lazy { ActivityManager::class.java.getMethod("getService").invoke(null)!! }
    private val samples=HashMap<Int,Stat>()
    private val page=Os.sysconf(OsConstants._SC_PAGESIZE)/1024
    private val hz=Os.sysconf(OsConstants._SC_CLK_TCK)
    private var observer:Any?=null
    private var shells=0L
    private var lastNative=0L
    private var native=""
    private fun verify() {
        check(android.os.Process.myUid()==2000 && Binder.getCallingUid()==caller &&
            caller%100000>=10000 && context.packageName==SELF)
    }
    override fun destroy() {
        check(Binder.getCallingUid() in intArrayOf(2000,caller))
        Runner.cancel()
        exitProcess(0)
    }
    // Some OEM builds mask stat or change the owner of /proc/PID. Validate the
    // real UID in status before accepting VmRSS from the fallback.
    private fun statusRss(pid:Int,uid:Int):Long=runCatching {
        var owner=-1
        var rss=-1L
        File("/proc/$pid/status").bufferedReader().useLines { lines ->
            for(line in lines) {
                if(line.startsWith("Uid:")) owner=line.substringAfter(':').trim().takeWhile { it.isDigit() }.toInt()
                if(line.startsWith("VmRSS:")) {
                    rss=line.substringAfter(':').trim().takeWhile { it.isDigit() }.toLong()
                    break
                }
            }
        }
        if(owner==uid && rss>0L) rss else -1L
    }.getOrDefault(-1L)
    private fun snapshot(details:Boolean):ResultLine {
        @Suppress("UNCHECKED_CAST")
        val list=amClass.getMethod("getRunningAppProcesses").invoke(am) as List<ActivityManager.RunningAppProcessInfo>
        @Suppress("UNCHECKED_CAST")
        val fg=runCatching {
            (amClass.getMethod("getServices",Int::class.javaPrimitiveType,Int::class.javaPrimitiveType)
                .invoke(am,1024,0) as List<ActivityManager.RunningServiceInfo>).filter { it.foreground }.map { it.uid }.toSet()
        }.getOrNull()
        val now=SystemClock.elapsedRealtime()
        val sb=StringBuilder()
        val seen=HashSet<Int>()
        for (p in list) {
            if (p.uid/100000!=user) continue
            seen.add(p.pid)
            val s=if (!details) null else runCatching {
                val dir=File("/proc/${p.pid}")
                if (Os.stat(dir.path).st_uid!=p.uid) null
                else stat(File(dir,"stat").readText(),now,page)
            }.getOrNull()
            val rss=s?.rss?.takeIf { it>0 }?:if(details) statusRss(p.pid,p.uid) else -1L
            val percent=if (s==null) null else cpu(samples.put(p.pid,s),s,hz)
            sb.append("${p.pid}|${p.uid}|${p.importance}|$rss|${percent?:"-"}|")
            sb.append(if (fg==null) "?" else if (p.uid in fg) "1" else "0")
            sb.append("|${p.pkgList?.joinToString(",").orEmpty()}|${p.processName.replace(Regex("[|\\r\\n]"),"_")}\n")
        }
        samples.keys.retainAll(seen)
        check(sb.length<180000)
        return ResultLine(sb.toString(),"Binder • shell=$shells • FGS=${fg!=null}")
    }
    private fun spec():Bundle {
        check(Build.VERSION.SDK_INT==35)
        val result=Bundle()
        val stub=Class.forName("android.app.IActivityManager\$Stub")
        fun id(type:Class<*>,name:String)=type.getDeclaredField("TRANSACTION_$name").apply { isAccessible=true }.getInt(null)
        fun resolve(name:String,vararg args:Class<*>) {
            amClass.getMethod(name,*args)
            result.putInt(name,id(stub,name))
        }
        resolve("getRunningAppProcesses")
        resolve("getServices",Integer.TYPE,Integer.TYPE)
        resolve("forceStopPackage",String::class.java,Integer.TYPE)
        val observerType=Class.forName("android.app.IUidObserver")
        resolve("registerUidObserverForUids",observerType,Integer.TYPE,Integer.TYPE,String::class.java,IntArray::class.java)
        resolve("unregisterUidObserver",observerType)
        val obs=Class.forName("android.app.IUidObserver\$Stub")
        result.putIntArray("events",listOf("onUidStateChanged","onUidGone","onUidActive","onUidIdle").map { id(obs,it) }.toIntArray())
        return result
    }
    @Synchronized override fun call(verb:String,pkg:String,user:Int,value:String):Bundle {
        verify()
        require(user==this.user)
        validate(pkg,user)
        val token=Binder.clearCallingIdentity()
        try {
            if (verb=="spec") return spec()
            if (verb=="snapshot") return snapshot(value=="ui").pack()
            val words=command(verb,pkg,user,value)
            if (verb=="enabled") {
                val pair=runCatching {
                    val pm=Class.forName("android.app.AppGlobals").getMethod("getPackageManager").invoke(null)
                    val method=Class.forName("android.content.pm.IPackageManager").getMethod(
                        "setApplicationEnabledSetting",String::class.java,Integer.TYPE,Integer.TYPE,Integer.TYPE,String::class.java)
                    method to pm
                }.getOrNull()
                if (pair!=null) {
                    pair.first.invoke(pair.second,pkg,enableModes.indexOf(value),0,user,"com.android.shell")
                    return ResultLine("","Binder").pack()
                }
            }
            if (verb=="stop") {
                val method=runCatching { amClass.getMethod("forceStopPackage",String::class.java,Int::class.javaPrimitiveType) }.getOrNull()
                if (method!=null) {
                    method.invoke(am,pkg,user)
                    return ResultLine("","Binder").pack()
                }
            }
            if (verb=="ps" && value!="fresh" && native.isNotEmpty() && SystemClock.elapsedRealtime()-lastNative<15000)
                return ResultLine(native).pack()
            shells++
            val r=Runner.execute(words)
            if (verb=="ps" && r.code==0) { lastNative=SystemClock.elapsedRealtime(); native=r.out }
            return r.pack()
        } finally { Binder.restoreCallingIdentity(token) }
    }

    @Synchronized override fun observe(uids:IntArray, callback:IChange?):Boolean {
        verify()
        require(uids.size<=512 && uids.all { it/100000==user })
        val token=Binder.clearCallingIdentity()
        try {
            val type=Class.forName("android.app.IUidObserver")
            observer?.let { amClass.getMethod("unregisterUidObserver",type).invoke(am,it) }
            observer=null
            if (uids.isEmpty() || callback==null) return false
            val stub=Class.forName("android.app.IUidObserver\$Stub")
            val codes=listOf("onUidStateChanged","onUidGone","onUidActive","onUidIdle").mapNotNull {
                runCatching { stub.getDeclaredField("TRANSACTION_$it").apply { isAccessible=true }.getInt(null) }.getOrNull()
            }.toSet()
            check(codes.size==4)
            val allowed=uids.toSet()
            val previous=AtomicLong(-1000)
            val binder=object:Binder() {
                override fun onTransact(code:Int,data:Parcel,reply:Parcel?,flags:Int):Boolean {
                    if (code !in codes) return super.onTransact(code,data,reply,flags)
                    if (getCallingUid()!=1000) return false
                    data.enforceInterface(type.name)
                    val uid=data.readInt()
                    val now=SystemClock.uptimeMillis()
                    val then=previous.get()
                    if (uid in allowed && now-then>200 && previous.compareAndSet(then,now))
                        runCatching { callback.changed(uid) }
                    return true
                }
            }
            val proxy=Proxy.newProxyInstance(context.classLoader,arrayOf(type)) { _,method,_ ->
                if (method.name=="asBinder") binder else null
            }
            val method=amClass.methods.firstOrNull { it.name=="registerUidObserverForUids" && it.parameterCount==5 }
            if (method!=null) method.invoke(am,proxy,15,-1,"com.android.shell",uids)
            else amClass.getMethod("registerUidObserver",type,Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,String::class.java).invoke(am,proxy,15,-1,"com.android.shell")
            observer=proxy
            return true
        } catch (_:Exception) { return false }
        finally { Binder.restoreCallingIdentity(token) }
    }
}
