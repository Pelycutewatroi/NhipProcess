package vn.nhip

const val MANAGER = "moe.shizuku.privileged.api"
const val SELF = "vn.nhip"
val ops = listOf("RUN_ANY_IN_BACKGROUND", "RUN_IN_BACKGROUND")
val modes = setOf("allow","ignore","deny","default","foreground")
val enableModes = listOf("default-state","enable","disable","disable-user","disable-until-used")
val validName = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
fun validate(pkg: String, user: Int) {
    require(user in 0..21473 && pkg.length <= 255 && validName.matches(pkg))
}

fun command(verb: String, pkg: String, user: Int, arg: String = ""): List<String> {
    validate(pkg,user)
    val u = user.toString()
    val words = when (verb) {
        "id" -> "id -u"
        "ps" -> "ps -A -o PID,UID,RSS,NAME"
        "stop" -> "am force-stop --user $u $pkg"
        "enabled" -> {
            require(arg in enableModes)
            "pm $arg --user $u $pkg"
        }
        in ops -> if (arg.isEmpty()) "cmd appops get --user $u $pkg $verb"
        else {
            require(arg in modes)
            "cmd appops set --user $u $pkg $verb $arg"
        }
        else -> error("Unsupported operation")
    }
    return words.split(' ')
}

fun parseMode(output: String, op: String): String {
    require(op in ops && output.isNotBlank())
    val rows = output.trim().lines().map { it.trim() }
    // A UID mode overrides package mode. Never change it or report a false success.
    require(rows.none { it.startsWith("Uid mode",true) || it.startsWith("Error",true) })
    val mode = rows.firstOrNull { it.startsWith("$op:") }
        ?.substringAfter(':')?.trim()?.substringBefore(';')?.substringBefore(' ')
    if (mode != null && mode in modes) return mode
    require(rows.any { it.startsWith("No operations") || it.startsWith("Default mode:") })
    return rows.firstOrNull { it.startsWith("Default mode:") }?.substringAfter(":")?.trim()?.also { require(it in modes) } ?: error("Unknown default")
}

enum class Origin { USER, UPDATED, SYSTEM, OTHER }
fun origin(flags: Int) = when {
    flags and 128 != 0 -> Origin.UPDATED
    flags and 1 != 0 -> Origin.SYSTEM
    else -> Origin.USER
}
enum class Link { MISSING, OFF, ACCESS, DENIED, READY, INSUFFICIENT, LOST, CONNECTING }
fun connection(installed:Boolean, live:Boolean, api:Int, granted:Boolean, uid:Int, lost:Boolean) = when {
    !installed -> Link.MISSING
    !live -> if (lost) Link.LOST else Link.OFF
    api < 13 -> Link.INSUFFICIENT
    !granted -> Link.ACCESS
    uid != 2000 -> Link.INSUFFICIENT
    else -> Link.READY
}
object Safety {
    fun sensitive(pkg:String, uid:Int, user:Int, origin:Origin, shared:Boolean, sensitive:Boolean):Boolean =
        origin != Origin.USER || uid / 100000 != user || uid % 100000 !in 10000..19999 ||
        pkg in setOf(MANAGER,SELF,"com.android.shell","com.android.systemui","com.android.settings",
            "com.android.phone","com.android.permissioncontroller","com.android.packageinstaller") ||
        !validName.matches(pkg) || shared || sensitive
}
data class Stat(val start:Long, val ticks:Long, val rss:Long, val time:Long)
fun stat(line:String, now:Long, pageKb:Long):Stat {
    val f = line.substringAfterLast(") ").split(' ')
    return Stat(f[19].toLong(), f[11].toLong()+f[12].toLong(), f[21].toLong()*pageKb,now)
}
fun cpu(a:Stat?, b:Stat, hz:Long):Double? {
    if (a == null || a.start != b.start || a.time >= b.time || b.ticks < a.ticks || hz <= 0) return null
    return 100000.0*(b.ticks-a.ticks)/hz/(b.time-a.time)
}
data class Proc(val pid:Int,val uid:Int,val name:String,val packages:List<String>,val importance:Int,
                val rss:Long=-1,val cpu:Double?=null, val fgs:Boolean=false) {
    val state get() = when (importance) {
        100 -> "TOP"
        125 -> "FGS"
        in 101..200 -> "Visible"
        in 201..399 -> "BG"
        in 400..999 -> "Cached"
        else -> "?"
    }
}
fun owner(p:Proc, byUid:Map<Int,List<String>>, uidByPkg:Map<String,Int>, user:Int):String? {
    if (p.uid / 100000 != user) return null
    val candidates = byUid[p.uid].orEmpty()
    val declared = p.packages.distinct()
    if (declared.size == 1) {
        val name = declared.single()
        if (name in candidates || (p.uid%100000 in 90000..99999 && name in uidByPkg)) return name
    }
    return if (declared.isEmpty()) candidates.singleOrNull() else null
}
private val spaces=Regex("\\s+")
fun parsePs(output:String):List<Proc> = output.lineSequence().mapNotNull { line ->
    val f=line.trim().split(spaces,limit=4)
    if(f.size!=4) return@mapNotNull null
    val pid=f[0].toIntOrNull()?:return@mapNotNull null
    val uid=f[1].toIntOrNull()?:return@mapNotNull null
    val rss=f[2].toLongOrNull()?.takeIf { it>0 }?:-1L
    Proc(pid,uid,f[3],emptyList(),0,rss)
}.toList()

// Keep AMS ownership and importance. Never add a second process for an RSS sample.
fun mergeRss(ams:List<Proc>,ps:List<Proc>):List<Proc> {
    val byPid=ps.associateBy { it.pid }
    return ams.map { p ->
        val fallback=byPid[p.pid]
        if(p.rss>0 || fallback==null || fallback.rss<=0 || fallback.uid!=p.uid || fallback.name!=p.name) p
        else p.copy(rss=fallback.rss)
    }
}

// An explicit AMS package list takes precedence over a shared numeric UID.
fun Proc.belongsTo(pkg:String,appUid:Int):Boolean {
    if(uid/100000!=appUid/100000) return false
    if(packages.isEmpty()) return uid==appUid && (name==pkg || name.startsWith("$pkg:"))
    return pkg in packages && (uid==appUid || uid%100000 in 90000..99999)
}

enum class Action { STOP, LIMIT, BACKGROUND, STRICT, DISABLE, UNLOCK, RESTORE }
data class Rule(val mode:String="",val grace:Int=15,val cooldown:Int=30,val until:Long=0,
                val last:Long=0,val count:Int=0,val burst:Int=0,val left:Long=0)
object Policy {
    // Shortest pause between two stops, so a respawning app cannot spin the monitor.
    const val GAP=2000L
    fun evaluate(r:Rule, now:Long, running:Boolean, foreground:Boolean, unsafe:Boolean):Pair<Rule,Boolean> {
        // burst counts stops since the person last had the app open; opening it brings the grace period back.
        val seen = if (foreground && r.mode == "BACKGROUND") r.copy(burst=0) else r
        if (!running || seen.mode.isEmpty() || unsafe || now < seen.until ||
            (seen.mode == "BACKGROUND" && foreground)) return seen.copy(left=0) to false
        val s = if (seen.left == 0L) seen.copy(left=now) else seen
        // Coming back by itself after a stop earns no second grace period.
        val delay = if (s.mode=="STRICT" || s.burst>0) 0L else s.grace*1000L
        return s to (now-s.left >= delay && now-s.last >= GAP)
    }
    fun attempt(r:Rule, now:Long) = r.copy(last=now, count=r.count+1, left=0, burst=(r.burst+1).coerceAtMost(8))
}
fun conflict(before:String, after:String, actual:String) = actual != before && actual != after
