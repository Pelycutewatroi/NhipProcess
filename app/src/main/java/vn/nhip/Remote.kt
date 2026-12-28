package vn.nhip

import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.*
import rikka.shizuku.Shizuku
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.*
import java.util.zip.ZipFile

fun ByteArray.sha()=MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { "%02x".format(it) }
val currentUser get()=android.os.Process.myUid()/100000
interface Backend {
    fun run(verb:String,pkg:String=SELF,arg:String=""):ResultLine
}
class Rish(private val c:Context):Backend {
    private val root=File(c.noBackupFilesDir,"rish")
    private val dex=File(root,"rish_shizuku.dex")
    private fun assets():Map<String,ByteArray> {
        val pi=c.packageManager.getPackageInfo(MANAGER,PackageManager.GET_SIGNING_CERTIFICATES)
        check(pi.longVersionCode>=1086 && pi.versionName?.startsWith("13.")==true)
        check(pi.signingInfo!!.apkContentsSigners.single().toByteArray().sha()==
            "268b5590e868fb08bae7e0ac413564cd1ff88f5ccff74af9dbd0dc918e30db30")
        return ZipFile(pi.applicationInfo!!.sourceDir).use { zip ->
            listOf("rish",dex.name).associateWith { name ->
                val entry=zip.getEntry("assets/$name")!!
                require(entry.size in 1..2097152)
                zip.getInputStream(entry).use { it.readBytes() }
            }
        }
    }
    fun importPair(uris:List<Uri>) {
        require(uris.size==2)
        val official=assets()
        val hashes=uris.map { uri ->
            c.contentResolver.openInputStream(uri)!!.use { stream ->
                val buf=ByteArray(2097153)
                var n=0
                while (n<buf.size) {
                    val read=stream.read(buf,n,buf.size-n)
                    if (read<=0) break
                    n+=read
                }
                require(n<buf.size)
                buf.copyOf(n).sha()
            }
        }
        require(official.values.all { it.sha() in hashes })
        check(official.getValue(dex.name).take(4).toByteArray().contentEquals("dex\n".toByteArray()))
        root.mkdirs()
        official.forEach { (name,data) ->
            val tmp=File.createTempFile("pair",null,root)
            tmp.outputStream().use { out ->
                check(tmp.setReadOnly())
                out.write(data)
                out.fd.sync()
            }
            check(tmp.renameTo(File(root,name)))
        }
    }
    fun verify() {
        assets().forEach { (name,data) ->
            val f=File(root,name)
            check(f.isFile && !f.canWrite() && f.length()==data.size.toLong() && f.readBytes().contentEquals(data))
        }
        check(run("id").checked().trim()=="2000") { "Rish UID ≠ 2000" }
    }
    override fun run(verb:String,pkg:String,arg:String):ResultLine =
        Runner.execute(command(verb,pkg,currentUser,arg),dex.absolutePath)
}

class Remote(private val c:Context,private val event:()->Unit):Backend {
    val rish=Rish(c)
    var useRish=false
    @Volatile var link=Link.CONNECTING
    @Volatile var api=0
    @Volatile var uid=-1
    @Volatile var lost=false
    @Volatile var observer=false
    @Volatile var capabilities=""
    @Volatile private var service:IWorker?=null
    @Volatile private var generation=0L
    @Volatile private var direct:Direct?=null
    private var triedDirect=false
    private var watched=emptyList<Int>()
    private var retryObserver=0L
    private val args=Shizuku.UserServiceArgs(ComponentName(c,Worker::class.java))
        .daemon(false).processNameSuffix("bridge").version(1).tag("nhip")
    private val pool=ThreadPoolExecutor(1,1,10,TimeUnit.SECONDS,ArrayBlockingQueue(2))
    @Volatile private var latch=CountDownLatch(1)
    private val connection=object:ServiceConnection {
        override fun onServiceConnected(n:ComponentName,b:IBinder) {
            retryObserver=0L
            service=IWorker.Stub.asInterface(b)
            latch.countDown()
        }
        override fun onServiceDisconnected(n:ComponentName) { service=null; observer=false; event() }
    }
    private val callback=object:IChange.Stub() {
        override fun changed(uid:Int) { if (Binder.getCallingUid()==2000) event() }
    }
    private fun <T> bounded(block:()->T):T {
        val g=generation
        val future=pool.submit(Callable { check(g==generation); block() })
        return try { future.get(9,TimeUnit.SECONDS).also { check(g==generation) } }
        catch (e:Exception) {
            future.cancel(true)
            if (e is TimeoutException) invalidate()
            throw e.cause?:e
        }
    }
    fun invalidate() {
        direct=null
        triedDirect=false
        generation++
        service=null
        observer=false
        lost=true
        link=Link.LOST
        Runner.cancel()
        latch.countDown()
    }
    private fun releaseDirect() {
        val d=direct?:return
        runCatching { bounded { d.clear() } }
        direct=null
        watched=emptyList()
        observer=false
    }
    fun directList():List<Proc>? {
        val d=direct?:return null
        return try { bounded { d.processes() } }
        catch(e:Exception) { releaseDirect(); throw e }
    }
    fun close() {
        releaseDirect()
        triedDirect=false
        if (service!=null) runCatching { bounded { Shizuku.unbindUserService(args,connection,true) } }
        service=null
        observer=false
        watched=emptyList()
    }
    fun connect(background:Boolean) {
        val installed=runCatching { c.packageManager.getPackageInfo(MANAGER,0) }.isSuccess
        val live=Shizuku.pingBinder()
        api=if (live) Shizuku.getVersion() else 0
        val grant=live && api>=13 && Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED &&
            c.checkSelfPermission("moe.shizuku.manager.permission.API_V23")==PackageManager.PERMISSION_GRANTED
        uid=if (grant) Shizuku.getUid() else -1
        link=vn.nhip.connection(installed,live,api,grant,uid,lost)
        if (link!=Link.READY) { close(); return }
        lost=false
        if(!background || useRish) {
            releaseDirect()
            triedDirect=false
        }
        if (direct!=null) return
        if (useRish) {
            if (service!=null) close()
            bounded { rish.verify() }
            capabilities="Rish • UID 2000"
        } else if (service==null) {
            link=Link.CONNECTING
            latch=CountDownLatch(1)
            bounded { Shizuku.bindUserService(args,connection); check(latch.await(6,TimeUnit.SECONDS)) }
            check(service!=null)
            check(run("id").checked().trim()=="2000")
            capabilities=listOf("PACKAGE_USAGE_STATS","SET_ACTIVITY_WATCHER","FORCE_STOP_PACKAGES",
                "CHANGE_COMPONENT_ENABLED_STATE","MANAGE_APP_OPS_MODES").joinToString("\n") {
                "$it = ${Shizuku.checkRemotePermission("android.permission.$it")==PackageManager.PERMISSION_GRANTED}"
            }
            link=Link.READY
        }
        if (background && !useRish && !triedDirect && Build.VERSION.SDK_INT==35) {
            triedDirect=true
            val trial=runCatching { bounded {
                val d=Direct(checkNotNull(service).call("spec",SELF,currentUser,""),event)
                val rows=d.processes()
                check(rows.size>1 && rows.any { it.uid==android.os.Process.myUid() && it.fgs })
                d
            } }.getOrNull()
            if (trial!=null) {
                bounded { Shizuku.unbindUserService(args,connection,true) }
                service=null
                watched=emptyList()
                observer=false
                direct=trial
            }
        }
    }
    // Direct monitoring drops the worker; shell commands bring it back. Only call inside bounded.
    private fun worker():IWorker {
        service?.let { return it }
        latch=CountDownLatch(1)
        Shizuku.bindUserService(args,connection)
        check(latch.await(6,TimeUnit.SECONDS)) { "Worker ?" }
        return checkNotNull(service) { "Worker ?" }
    }
    override fun run(verb:String,pkg:String,arg:String):ResultLine {
        check(Shizuku.pingBinder() && uid==2000 && c.checkSelfPermission("moe.shizuku.manager.permission.API_V23")==PackageManager.PERMISSION_GRANTED)
        return bounded {
            val d=direct
            if(d!=null && verb=="stop") { d.stop(pkg);ResultLine("","Direct") }
            else if (useRish) rish.run(verb,pkg,arg)
            else {
                val b=worker().call(verb,pkg,currentUser,arg)
                ResultLine(b.getString("o")!!,b.getString("e")!!,b.getInt("c"))
            }
        }
    }
    fun watch(ids:List<Int>) {
        val d=direct
        if(d!=null) {
            if (ids==watched && (observer || ids.isEmpty() || SystemClock.elapsedRealtime()<retryObserver)) return
            if(ids.isNotEmpty() && Shizuku.checkRemotePermission("android.permission.PACKAGE_USAGE_STATS")!=PackageManager.PERMISSION_GRANTED) return
            observer=runCatching { bounded { d.observe(ids) } }.getOrDefault(false)
            retryObserver=SystemClock.elapsedRealtime()+60000
            watched=ids
            return
        }
        if (useRish || service==null || (watched==ids && (observer || ids.isEmpty()))) return
        if (ids==watched && SystemClock.elapsedRealtime()<retryObserver) return
        retryObserver=SystemClock.elapsedRealtime()+60000
        if (ids.isNotEmpty() && Shizuku.checkRemotePermission("android.permission.PACKAGE_USAGE_STATS")!=PackageManager.PERMISSION_GRANTED) return
        observer=runCatching { bounded { service!!.observe(ids.toIntArray(),callback) } }.getOrDefault(false)
        watched=ids
    }
}
