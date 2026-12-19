package vn.nhip

import android.app.ActivityManager
import android.os.*
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper
import java.util.concurrent.atomic.AtomicLong

// API 35 only. Worker resolves signatures and IDs on the same device.
// Only two read methods, observer registration and the already guarded stop path.
class Direct(private val spec:Bundle,private val event:()->Unit) {
    private val am=ShizukuBinderWrapper(SystemServiceHelper.getSystemService("activity"))
    private val descriptor="android.app.IActivityManager"
    private val notifyCodes=spec.getIntArray("events")!!.toSet()
    private var listener:IBinder?=null
    private var targets=emptyList<Int>()
    private val previous=AtomicLong(-1000)
    init {
        check(Build.VERSION.SDK_INT==35 && am.interfaceDescriptor==descriptor && notifyCodes.size==4)
    }
    private fun <T> request(name:String,write:Parcel.()->Unit={},read:Parcel.()->T):T {
        val code=spec.getInt(name)
        require(code>0)
        val data=Parcel.obtain()
        val reply=Parcel.obtain()
        try {
            data.writeInterfaceToken(descriptor)
            write.invoke(data)
            check(am.transact(code,data,reply,0))
            reply.readException()
            return read.invoke(reply)
        } finally { reply.recycle();data.recycle() }
    }
    fun processes():List<Proc> {
        val running=request("getRunningAppProcesses") {
            createTypedArrayList(ActivityManager.RunningAppProcessInfo.CREATOR)!!
        }
        check(running.any { it.uid==android.os.Process.myUid() })
        val foreground=request("getServices",{ writeInt(1024);writeInt(0) }) {
            createTypedArrayList(ActivityManager.RunningServiceInfo.CREATOR)!!
        }
        check(foreground.size<1024)
        val fg=foreground.filter { it.foreground }.mapTo(hashSetOf()) { it.uid }
        return running.filter { it.uid/100000==currentUser }.map {
            Proc(it.pid,it.uid,it.processName,it.pkgList?.toList().orEmpty(),it.importance,fgs=it.uid in fg)
        }
    }
    fun stop(pkg:String) {
        validate(pkg,currentUser)
        request("forceStopPackage",{ writeString(pkg); writeInt(currentUser) }) { Unit }
    }
    fun observe(ids:List<Int>):Boolean {
        if(ids==targets)return listener!=null
        clear()
        if(ids.isEmpty())return false
        val allowed=ids.toSet()
        val binder=object:Binder() {
            override fun onTransact(code:Int,data:Parcel,reply:Parcel?,flags:Int):Boolean {
                if (code !in notifyCodes) return super.onTransact(code,data,reply,flags)
                if (Binder.getCallingUid()!=1000) return false
                data.enforceInterface("android.app.IUidObserver")
                val uid=data.readInt()
                val now=SystemClock.uptimeMillis()
                val then=previous.get()
                if(uid in allowed && now-then>200 && previous.compareAndSet(then,now))event()
                return true
            }
        }
        request("registerUidObserverForUids",{
            writeStrongBinder(binder);writeInt(15);writeInt(-1);writeString("com.android.shell");writeIntArray(ids.toIntArray())
        }) { checkNotNull(readStrongBinder()) }
        listener=binder
        targets=ids
        return true
    }
    fun clear() {
        listener?.let { b -> request("unregisterUidObserver",{ writeStrongBinder(b) }) { Unit } }
        listener=null
        targets=emptyList()
    }
}
