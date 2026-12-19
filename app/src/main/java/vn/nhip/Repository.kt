package vn.nhip

import android.app.admin.DevicePolicyManager
import android.content.*
import android.content.pm.*
import android.provider.Settings
import android.telecom.TelecomManager
import android.media.AudioManager

data class App(val pkg:String,val label:String,val uid:Int,val origin:Origin,val blocked:Boolean,
               val enabled:Boolean,val stopped:Boolean,val stamp:Long,val identity:String="")
data class Row(val app:App,val processes:List<Proc>,val lock:String="",val stale:Boolean=false) {
    val rss get()=processes.takeIf { it.isNotEmpty() && it.all { p->p.rss>=0 } }?.sumOf { it.rss }
    val cpu get()=processes.takeIf { it.isNotEmpty() && it.all { p->p.cpu!=null } }?.sumOf { it.cpu!! }
    fun matches(q:String) = q.isBlank() || app.label.contains(q,true) || app.pkg.contains(q,true) ||
        app.uid.toString().contains(q) || processes.any { it.pid.toString().contains(q) || it.name.contains(q,true) }
    fun filter(i:Int)=when(i) {
        1 -> processes.isNotEmpty()
        2 -> processes.any { it.state=="Cached" }
        3 -> processes.any { it.state in listOf("TOP","Visible","FGS") }
        4 -> processes.any { it.state=="BG" }
        5 -> lock.isNotEmpty()
        6 -> app.blocked
        7 -> app.origin==Origin.USER
        8 -> app.origin in listOf(Origin.SYSTEM,Origin.UPDATED)
        9 -> app.origin==Origin.OTHER
        else -> true
    }
}
class Packages(private val c:Context) {
    private val pm=c.packageManager
    private val flags=PackageManager.MATCH_DISABLED_COMPONENTS
    private val extra=flags or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS
    @Volatile var dirty=true
    private var cache=emptyList<App>()
    private val special=setOf("BIND_ACCESSIBILITY_SERVICE","BIND_VPN_SERVICE","BIND_INPUT_METHOD",
        "BIND_DEVICE_ADMIN","BIND_TELECOM_CONNECTION_SERVICE","BIND_INCALL_SERVICE","BIND_AUTOFILL_SERVICE",
        "BIND_ACCOUNT_AUTHENTICATOR","BIND_CREDENTIAL_PROVIDER_SERVICE","BIND_NOTIFICATION_LISTENER_SERVICE",
        "BIND_CARRIER_SERVICES","BIND_QUICK_ACCESS_WALLET_SERVICE","BIND_VOICE_INTERACTION")
    private fun roles():Set<String> {
        val home=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val targets=pm.queryIntentActivities(home,PackageManager.MATCH_DEFAULT_ONLY).map { it.activityInfo.packageName }
        val ime=Settings.Secure.getString(c.contentResolver,Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/')
        val admins=c.getSystemService(DevicePolicyManager::class.java).activeAdmins.orEmpty().map { it.packageName }
        val telecom=c.getSystemService(TelecomManager::class.java)
        val installer=Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(android.net.Uri.parse("content://local/sample"),
            "application/vnd.android.package-archive")
        val install=pm.queryIntentActivities(installer,0).map { it.activityInfo.packageName }
        return (targets+admins+install+listOfNotNull(ime,telecom?.defaultDialerPackage,pm.resolveActivity(Intent("android.intent.action.MANAGE_PERMISSIONS"),PackageManager.MATCH_SYSTEM_ONLY)?.activityInfo?.packageName)).toSet()
    }
    private fun describe(pi:PackageInfo, protected:Set<String>, shared:Boolean, identity:String=""):App {
        val info=pi.applicationInfo!!
        val name=pi.packageName
        val origin=origin(info.flags)
        val sensitive=name in protected || pi.sharedUserId!=null ||
            pi.services.orEmpty().any { it.permission?.substringAfterLast('.') in special } ||
            pi.receivers.orEmpty().any { it.permission=="android.permission.BIND_DEVICE_ADMIN" }
        val blocked=Safety.protected(name,info.uid,currentUser,origin,shared,sensitive)
        return App(name,pm.getApplicationLabel(info).toString().take(100),info.uid,origin,blocked,
            info.enabled,info.flags and ApplicationInfo.FLAG_STOPPED!=0,pi.lastUpdateTime,identity)
    }
    fun release() { cache=emptyList(); dirty=true }
    fun all():List<App> {
        if (dirty || cache.isEmpty()) {
            dirty=false
            val roles=roles()
            val list=pm.getInstalledPackages(flags)
            val counts=list.groupingBy { it.applicationInfo?.uid }.eachCount()
            cache=list.mapNotNull { it.applicationInfo?.let { ai ->
                val pi=if (origin(ai.flags)==Origin.USER) runCatching { pm.getPackageInfo(it.packageName,extra) }.getOrNull() else it
                pi?.let { p -> describe(p,roles,counts[ai.uid]!=1) }
            } }
        }
        return cache
    }
    fun fresh(name:String):App {
        validate(name,currentUser)
        val pi=pm.getPackageInfo(name,extra or PackageManager.GET_SIGNING_CERTIFICATES)
        val uid=pi.applicationInfo!!.uid
        val signer=pi.signingInfo!!.apkContentsSigners.map { it.toByteArray().sha() }.sorted().joinToString()
        val identity="$currentUser:$uid:${pi.firstInstallTime}:${pi.lastUpdateTime}:${pi.longVersionCode}:$signer"
        val admin=c.getSystemService(DevicePolicyManager::class.java)
        val extraProtection=admin.isDeviceOwnerApp(name) || admin.isProfileOwnerApp(name)
        return describe(pi,roles(),extraProtection || pm.getPackagesForUid(uid)?.singleOrNull()!=name,identity)
    }
    fun enabled(pkg:String)=enableModes[pm.getApplicationEnabledSetting(pkg)]
    fun checkActivity(app:App, processes:List<Proc>, automatic:Boolean, trusted:Boolean) {
        check(!app.blocked) { "Protected • ${app.pkg}" }
        val audio=c.getSystemService(AudioManager::class.java)
        val active=processes.filter { it.uid==app.uid || app.pkg in it.packages }
        check(active.none { it.fgs || it.importance==125 } && audio.mode==AudioManager.MODE_NORMAL &&
            !audio.isMusicActive) { "FGS / audio / call" }
        check(active.none { it.packages.size>1 }) { "Shared process" }
        if (automatic) check(trusted && active.isNotEmpty() && active.all { it.importance>0 }) { "Unknown process" }
    }
}

class Processes(val remote:Remote) {
    var reliable=false
    var diagnostics=""
    fun read(details:Boolean):List<Proc> {
        reliable=false
        if(!details) remote.directList()?.let {
            reliable=true
            diagnostics="Direct Binder • FGS=true"
            return it
        }
        val binder=if (remote.useRish) null else runCatching { remote.run("snapshot",SELF,if(details)"ui" else "") }.getOrNull()
        val rows=binder?.checked()?.lineSequence()?.filter { it.isNotBlank() }?.map { line ->
            val f=line.split('|',limit=8)
            Proc(f[0].toInt(),f[1].toInt(),f[7],f[6].split(',').filter { it.isNotEmpty() },f[2].toInt(),
                f[3].toLong(),f[4].toDoubleOrNull(),f[5]=="1")
        }?.toList()
        reliable=rows!=null && rows.isNotEmpty() && binder.err.contains("FGS=true")
        diagnostics=binder?.err?:"ps • FGS ?"
        if (rows!=null && !details) return rows
        val ps=runCatching { remote.run("ps",SELF,if(details)"ui" else "fresh").checked().lines().mapNotNull { line ->
            val f=line.trim().split(Regex("\\s+"),limit=4)
            if(f.size<4) null else f[0].toIntOrNull()?.let { pid ->
                Proc(pid,f[1].toInt(),f[3],emptyList(),0,f[2].toLongOrNull()?:-1)
            }
        } }.getOrElse { if (rows==null) throw it else emptyList() }
        if(rows==null) return ps
        val ids=rows.mapTo(hashSetOf()) { it.pid }
        return rows+ps.filter { it.pid !in ids && it.uid%100000<10000 }
    }
    fun group(apps:List<App>, processes:List<Proc>, locks:Map<String,String>):List<Row> {
        val uid=apps.associate { it.pkg to it.uid }
        val owners=apps.groupBy({it.uid},{it.pkg})
        val grouped=processes.groupBy { owner(it,owners,uid,currentUser) }
        val missing=locks.keys-uid.keys
        return apps.map { Row(it,grouped[it.pkg].orEmpty(),locks[it.pkg].orEmpty()) }+
            grouped[null].orEmpty().map { p ->
                Row(App("#${p.pid}",p.name,p.uid,Origin.OTHER,true,true,false,0),listOf(p))
            }+missing.map { Row(App(it,it,-1,Origin.OTHER,true,false,false,0),emptyList(),locks.getValue(it),true) }
    }
}
