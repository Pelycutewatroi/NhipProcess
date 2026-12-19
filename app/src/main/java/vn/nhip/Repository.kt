package vn.nhip

import android.app.admin.DevicePolicyManager
import android.content.*
import android.content.pm.*
import android.provider.Settings
import android.telecom.TelecomManager

data class App(val pkg:String,val label:String,val uid:Int,val origin:Origin,val sensitive:Boolean,
               val enabled:Boolean,val stopped:Boolean,val stamp:Long,val identity:String="",val shared:Boolean=false) {
    fun canTarget(user:Int)=origin!=Origin.OTHER && uid>=0 && uid/100000==user && validName.matches(pkg)
}
data class Row(val app:App,val processes:List<Proc>,val lock:String="",val stale:Boolean=false,val tags:Set<Facet> = emptySet()) {
    private val measured=processes.count { it.rss>0 }
    val rss=if(measured==0) null else processes.sumOf { it.rss.coerceAtLeast(0L) }
    val partialRss=measured in 1 until processes.size
    val cpu get()=processes.takeIf { it.isNotEmpty() && it.all { p->p.cpu!=null } }?.sumOf { it.cpu!! }
    // One classification per package. A helper never makes a visible app background.
    val activity=when {
        processes.isEmpty() -> Facet.INACTIVE
        processes.any { it.importance in 1..100 } -> Facet.TOP
        processes.any { it.importance in 101..200 && it.importance!=125 } -> Facet.VISIBLE
        processes.any { it.importance==125 || it.fgs } -> Facet.FGS
        processes.any { it.importance in 201..399 } -> Facet.BG
        processes.all { it.importance in 400..999 } -> Facet.CACHED
        else -> Facet.UNKNOWN
    }
    fun matches(q:String) = q.isBlank() || app.label.contains(q,true) || app.pkg.contains(q,true) ||
        app.uid.toString().contains(q) || processes.any { it.pid.toString().contains(q) || it.name.contains(q,true) }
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
        val risk=Safety.sensitive(name,info.uid,currentUser,origin,shared,sensitive)
        return App(name,pm.getApplicationLabel(info).toString().take(100),info.uid,origin,risk,
            info.enabled,info.flags and ApplicationInfo.FLAG_STOPPED!=0,pi.lastUpdateTime,identity,shared || pi.sharedUserId!=null)
    }
    private val changes=mutableSetOf<String>()
    fun invalidate(pkg:String) { changes.add(pkg) }
    fun release() { cache=emptyList(); dirty=true;changes.clear() }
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
        if(changes.isNotEmpty()) {
            cache=cache.mapNotNull { a ->
                if(a.pkg !in changes) a else runCatching { fresh(a.pkg) }.getOrNull()
            }
            changes.clear()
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
}

class Processes(val remote:Remote) {
    var reliable=false
    var diagnostics=""
    fun read(details:Boolean,forcePs:Boolean=false):List<Proc> {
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
        val needRss=rows==null || rows.any { it.rss<=0 }
        val ps=runCatching {
            val mode=if(!details || needRss || forcePs) "fresh" else "ui"
            parsePs(remote.run("ps",SELF,mode).checked())
        }.getOrElse { if (rows==null) throw it else emptyList() }
        if(rows==null) return ps
        val ids=rows.mapTo(hashSetOf()) { it.pid }
        val measured=if(needRss) mergeRss(rows,ps) else rows
        return measured+ps.filter { it.pid !in ids && it.uid%100000<10000 }
    }
    fun group(apps:List<App>, processes:List<Proc>, locks:Map<String,Record>):List<Row> {
        val uid=apps.associate { it.pkg to it.uid }
        val owners=apps.groupBy({it.uid},{it.pkg})
        val grouped=processes.groupBy { owner(it,owners,uid,currentUser) }
        val missing=locks.keys-uid.keys
        return apps.map { Row(it,grouped[it.pkg].orEmpty(),locks[it.pkg]?.summary().orEmpty(),tags=locks[it.pkg]?.tags().orEmpty()) }+
            grouped[null].orEmpty().map { p ->
                Row(App("#${p.pid}",p.name,p.uid,Origin.OTHER,true,true,false,0),listOf(p))
            }+missing.map { Row(App(it,it,-1,Origin.OTHER,true,false,false,0),emptyList(),locks.getValue(it).summary(),true,locks.getValue(it).tags()) }
    }
}
