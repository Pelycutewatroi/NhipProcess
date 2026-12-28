package vn.nhip

import android.app.*
import android.content.*
import android.os.*
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import rikka.shizuku.Shizuku

data class Screen(val rows:List<Row> = emptyList(),val ram:String="—",val error:String="",
                  val period:Int=0,val watching:Boolean=false,val locks:Int=0,val history:String="")

class Nhip:Application() {
    val prefs by lazy { getSharedPreferences("preferences",MODE_PRIVATE) }
    fun t(vi:String,en:String)=if (prefs.getBoolean("en",false)) en else vi
    val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    val mutex=Mutex()
    val screen=MutableStateFlow(Screen())
    private val events=Channel<Unit>(Channel.CONFLATED)
    fun wake() { events.trySend(Unit) }
    val remote by lazy { Remote(this,::wake) }
    val packages by lazy { Packages(this) }
    val processes by lazy { Processes(remote) }
    val db by lazy { Journal(this) }
    val recovery by lazy { Recovery(packages,processes,db) }
    @Volatile var visible=false
    @Volatile var monitoring=false
    @Volatile var history=false
    @Volatile var denied=false
    @Volatile var warning=""
    private var lastSet=emptySet<Int>()
    private var stable=0
    private var connected=false
    private val monitorIntent by lazy { Intent(this,Monitor::class.java) }
    override fun onCreate() {
        super.onCreate()
        Shizuku.addBinderReceivedListenerSticky { denied=false; wake() }
        Shizuku.addBinderDeadListener { remote.invalidate(); wake() }
        Shizuku.addRequestPermissionResultListener { _, result -> denied=result!=android.content.pm.PackageManager.PERMISSION_GRANTED; wake() }
        val filter=IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED); addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(this,object:BroadcastReceiver() {
            override fun onReceive(context:Context,intent:Intent) { packages.dirty=true; wake() }
        },filter,ContextCompat.RECEIVER_NOT_EXPORTED)
        scope.launch {
            // Refresh the existing channel name after an update even with monitoring off.
            val notifications=getSystemService(NotificationManager::class.java)
            val name=getString(R.string.app_name)
            notifications.getNotificationChannel("monitor")?.let { channel ->
                if (channel.name.toString()!=name) {
                    channel.name=name
                    notifications.createNotificationChannel(channel)
                }
            }
            recovery.paused=prefs.getBoolean("pause",false)
            remote.useRish=prefs.getBoolean("rish",false)
            for (signal in events) {
                delay(200)
                val seconds=try { mutex.withLock { refresh() } } catch(e:Exception) {
                    if(e is CancellationException) throw e
                    screen.value=screen.value.copy(error=e.message?:e.javaClass.simpleName,watching=false)
                    if(visible || monitoring) 15 else 0
                }
                if(seconds>0) {
                    withTimeoutOrNull(seconds*1000L) { events.receive() }
                    wake()
                }
            }
        }
    }
    // Called under mutex. Publish the post-action state before starting the next item.
    fun perform(pkg:String,action:Action,grace:Int=15,cooldown:Int=30,minutes:Int=10) {
        try {
            recovery.act(pkg,action,grace,cooldown,minutes)
        } finally {
            if(visible) refreshAfterChange()
        }
    }
    fun refreshAfterChange() {
        try { refresh(afterChange=true) }
        catch(e:Exception) {
            screen.value=screen.value.copy(rows=emptyList(),error=e.message?:e.javaClass.simpleName)
            wake()
        }
    }
    private fun refresh(afterChange:Boolean=false):Int {
        val records=db.records()
        val auto=records.filter { it.rule.mode.isNotEmpty() }
        val needed=auto.isNotEmpty() && !recovery.paused && !remote.useRish
        if (needed && visible && !monitoring) {
            runCatching { startForegroundService(monitorIntent) }.onFailure { warning=it.toString() }
        } else if (!needed && monitoring) stopService(monitorIntent)
        if (!visible && (!monitoring || !needed)) {
            connected=false
            packages.release()
            remote.close()
            screen.value=Screen()
            return 0
        }
        var error=""
        val items=runCatching {
            remote.connect(!visible && monitoring && needed)
            if (remote.link==Link.READY) {
                val ids=if (needed && !prefs.getBoolean("poll",false)) auto.map { it.data.getInt("uid") }.sorted() else emptyList()
                remote.watch(ids)
                processes.read(visible,forcePs=afterChange)
            } else emptyList()
        }.getOrElse { error=it.message?:it.javaClass.simpleName; emptyList() }
        val trusted=remote.link==Link.READY && error.isEmpty() && processes.reliable && !remote.useRish
        if(trusted && (!connected || packages.dirty) && records.isNotEmpty()) {
            recovery.reconcile()
            if (!visible) packages.dirty=false
            connected=true
            if (records.any { it.data.optString("result")=="PENDING" || it.rule.mode.isNotEmpty() && db.get(it.pkg)?.rule?.mode!=it.rule.mode }) {
                wake()
                return 1
            }
        }
        connected=trusted
        if(!afterChange && needed && monitoring && trusted) {
            val before=recovery.revision
            val alert=recovery.tick(auto,items)
            if (alert.isNotEmpty()) warning=alert
            if (before!=recovery.revision && visible) return refresh(afterChange=true)
        }
        val pids=items.mapTo(hashSetOf()) { it.pid }
        stable=if(lastSet==pids) stable+1 else 0
        lastSet=pids
        var interval=when {
            visible -> if (stable>=3) 5 else 3
            !trusted -> 30
            !getSystemService(PowerManager::class.java).isInteractive -> if(stable>=3) 90 else 30
            remote.observer && stable>2 -> 15
            stable>3 -> 12
            else -> 5
        }
        // Observer events can be missed; keep the fallback short while rules are being enforced.
        if (needed && trusted) interval=minOf(interval,if(getSystemService(PowerManager::class.java).isInteractive) 5 else 15)
        val locks=records.filter { it.locked }.associateBy { it.pkg }
        val rows=if(visible) processes.group(packages.all(),items,locks) else emptyList()
        val mem=ActivityManager.MemoryInfo()
        getSystemService(ActivityManager::class.java).getMemoryInfo(mem)
        screen.value=Screen(rows,"${mem.availMem/1048576} / ${mem.totalMem/1048576} MiB",
            error,interval,needed && monitoring && trusted,locks.size,if(visible && history)db.report() else "")
        return interval
    }
    fun pause(value:Boolean,disable:Boolean=false) {
        recovery.paused=value
        scope.launch {
            mutex.withLock {
                prefs.edit().putBoolean("pause",value).commit()
                if (disable) db.records().forEach { recovery.revoke(it.pkg) }
                if (visible) refreshAfterChange()
            }
            wake()
        }
    }
    fun status():String {
        val link=when(remote.link) {
            Link.MISSING -> t("Chưa cài Shizuku","Install Shizuku")
            Link.OFF -> t("Shizuku chưa chạy","Shizuku offline")
            Link.ACCESS,Link.DENIED -> if(denied)t("Đã từ chối","Denied") else t("Cấp quyền","Grant access")
            Link.READY -> "Shizuku ${remote.api} • UID ${remote.uid}"
            Link.LOST -> t("Mất kết nối","Disconnected")
            Link.CONNECTING -> t("Đang kết nối","Connecting")
            Link.INSUFFICIENT -> t("Thiếu quyền","Insufficient access")
        }
        return link+" • "+when {
            recovery.paused -> t("Tạm dừng, chạm để bật","Paused, tap to resume")
            screen.value.watching -> if(remote.observer) "Binder" else "Polling"
            monitoring -> t("Mất giám sát","Unprotected")
            else -> t("Không giám sát","Monitor off")
        }
    }
}
