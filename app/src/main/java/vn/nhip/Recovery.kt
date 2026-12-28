package vn.nhip

import java.util.concurrent.ConcurrentHashMap

class Recovery(val packages:Packages,val processes:Processes,val db:Journal) {
    private val backend=processes.remote
    var revision=0L
        private set
    val cancelling=ConcurrentHashMap.newKeySet<String>()
    @Volatile var paused=false
    private fun read(pkg:String,field:String)=if (field=="enabled") packages.enabled(pkg)
        else parseMode(backend.run(field,pkg).checked(),field)
    private fun guard(r:Record,automatic:Boolean=false,restore:Boolean=false):App {
        val a=packages.fresh(r.pkg)
        check(a.identity==r.identity && a.canTarget(currentUser)) { "Identity changed" }
        if (automatic && !restore) {
            val list=processes.read(false)
            val active=list.filter { it.belongsTo(a.pkg,a.uid) }
            check(active.isNotEmpty() && !paused && a.pkg !in cancelling && r.rule.mode.isNotEmpty())
            if (r.rule.mode=="BACKGROUND") check(active.none { it.importance<=200 && it.importance!=125 })
        }
        return a
    }
    private fun snapshot(r:Record) {
        val o=org.json.JSONObject()
        for (f in listOf("enabled")+ops) o.put(f,runCatching { read(r.pkg,f) }.getOrDefault("?"))
        r.data.put("previousRule",r.rule.mode).put("snapshot",o)
    }
    private fun change(r:Record,field:String,target:String) {
        val current=read(r.pkg,field)
        r.plan(field,current,target)
        if (current==target) return
        db.save(r)
        guard(r)
        check(current==read(r.pkg,field)) { "Conflict" }
        backend.run(field,r.pkg,target).checked()
        check(read(r.pkg,field)==target) { "Verify • $field" }
        r.changes.getJSONObject(field).put("verified",true)
        db.save(r)
    }
    private fun rollback(r:Record,fields:List<String>) {
        val failed=mutableListOf<String>()
        for (f in fields) {
            runCatching {
                guard(r,restore=true)
                val actual=read(r.pkg,f)
                val before=r.before(f)
                check(!conflict(before,r.after(f),actual)) { "Conflict" }
                if (actual!=before) {
                    backend.run(f,r.pkg,before).checked()
                    check(read(r.pkg,f)==before)
                }
                r.changes.remove(f)
                db.save(r)
            }.onFailure { failed.add("$f ${it.message}") }
        }
        check(failed.isEmpty()) { failed.joinToString() }
    }
    // AppOps keep the app from starting work on its own between stops. Best effort: some ROMs pin a UID mode.
    private fun harden(r:Record) {
        for (op in ops) {
            val had=r.changes.has(op)
            runCatching { change(r,op,"ignore") }.onFailure {
                if (runCatching { read(r.pkg,op)==r.before(op) }.getOrDefault(false)) r.changes.remove(op)
                db.save(r)
            }
            // Remember what the rule itself took away, so switching the rule off gives it back.
            if (!had && r.changes.has(op)) {
                r.data.put("ruleOps",(ruleOps(r)+op).distinct().joinToString(","))
                db.save(r)
            }
        }
    }
    private fun ruleOps(r:Record)=r.data.optString("ruleOps").split(',').filter { it.isNotEmpty() }
    private val hardened=ConcurrentHashMap.newKeySet<String>()
    private fun stop(r:Record,automatic:Boolean,verify:Boolean=true) {
        val a=guard(r,automatic)
        backend.run("stop",a.pkg).checked()
        for (delay in listOf(100L,250L,500L)) {
            Thread.sleep(delay)
            val after=packages.fresh(a.pkg)
            val list=processes.read(false)
            if (after.identity==a.identity && after.stopped && list.none { it.belongsTo(a.pkg,a.uid) }) return
        }
        // A rule being switched on stays on even if the app respawns at once; the monitor stops it again.
        if (verify) error("FLAG_STOPPED / PID ?")
    }
    fun revoke(pkg:String) {
        val r=db.get(pkg)?:return
        if(r.rule.mode.isNotEmpty()) {
            r.data.put("previousRule",r.rule.mode)
            r.rule=Rule()
            db.log(r,"AUTO OFF","OK")
            val mine=ruleOps(r).filter { r.changes.has(it) }
            if(mine.isNotEmpty()) runCatching { rollback(r,mine) }.onFailure { db.log(r,"AUTO OFF",it.message.orEmpty()) }
        }
    }
    fun act(pkg:String,action:Action,grace:Int=15,cooldown:Int=30,minutes:Int=10,automatic:Boolean=false) {
        validate(pkg,currentUser)
        if (action==Action.RESTORE) {
            revoke(pkg)
            if(db.get(pkg)==null) return
        }
        val app=packages.fresh(pkg)
        check(app.canTarget(currentUser)) { "Invalid package or user" }
        val r=db.get(pkg)?:Record.create(app,currentUser)
        check(r.identity==app.identity) { "Identity changed" }
        if (action==Action.UNLOCK) {
            check(r.rule.mode.isNotEmpty())
            r.rule=r.rule.copy(until=System.currentTimeMillis()+minutes.coerceIn(1,1440)*60000L,left=0)
            db.log(r,action.name,"OK")
            return
        }
        check(backend.link==Link.READY) { "Shizuku ?" }
        val label=if (automatic) "AUTO" else action.name
        val oldFields=r.changes.keys().asSequence().toSet()
        val oldRule=r.rule
        if (!automatic) snapshot(r)
        if (automatic) r.rule=Policy.attempt(r.rule,System.currentTimeMillis())
        r.data.put("action",label).put("result","PENDING").put("time",System.currentTimeMillis())
        db.save(r)
        val start=android.os.SystemClock.elapsedRealtime()
        try {
            when(action) {
                Action.RESTORE -> rollback(r,oldFields.toList())
                Action.LIMIT -> {
                    // Asked for by hand: it now outlives any automatic rule.
                    r.data.remove("ruleOps")
                    for (op in ops) change(r,op,"ignore")
                }
                Action.DISABLE -> {
                    change(r,"enabled","disable-user")
                    r.rule=Rule()
                }
                Action.BACKGROUND,Action.STRICT -> {
                    check(app.enabled && !backend.useRish && processes.reliable) { "Binder / FGS ?" }
                    r.rule=Rule(action.name,grace.coerceIn(0,3600),cooldown.coerceIn(5,3600))
                    db.save(r)
                    harden(r)
                    stop(r,false,verify=false)
                }
                Action.STOP -> stop(r,automatic)
                else -> error("Invalid action")
            }
            db.log(r,label,"OK • ${android.os.SystemClock.elapsedRealtime()-start} ms")
        } catch(e:Exception) {
            if (!automatic && action!=Action.RESTORE) r.rule=oldRule
            val added=r.changes.keys().asSequence().filter { it !in oldFields }.toList().reversed()
            val failure=runCatching { if (added.isNotEmpty()) rollback(r,added) }.exceptionOrNull()
            db.log(r,label,"${e.message} ${failure?.message.orEmpty()}")
            throw e
        } finally {
            revision++
            packages.invalidate(pkg)
        }
    }
    // On reconnect or process restart reconcile interrupted writes without replaying them.
    fun reconcile() {
        for (r in db.records()) {
            val a=runCatching { packages.fresh(r.pkg) }.getOrNull()
            if (a==null || a.identity!=r.identity || !a.canTarget(currentUser)) {
                if (r.rule.mode.isNotEmpty()) {
                    r.rule=Rule()
                    db.log(r,"CONFLICT","Package identity changed • auto off")
                }
                continue
            }
            if (r.data.optString("result")!="PENDING") continue
            val fields=r.changes.keys().asSequence().toList()
            val unresolved=mutableListOf<String>()
            for (field in fields) {
                val actual=runCatching { read(r.pkg,field) }.getOrNull()
                when(actual) {
                    r.before(field) -> r.changes.remove(field)
                    r.after(field) -> r.changes.getJSONObject(field).put("verified",true)
                    else -> unresolved.add(field)
                }
            }
            if (r.data.optString("action") in listOf("STRICT","BACKGROUND","RESTORE","DISABLE")) r.rule=Rule()
            db.log(r,"RECOVERY","Interrupted • verify ${unresolved.joinToString()}")
        }
    }
    fun tick(records:List<Record>, list:List<Proc>):String {
        if (paused || !processes.reliable) return ""
        val now=System.currentTimeMillis()
        var warning=""
        for (r in records) {
            if (r.pkg in cancelling || r.rule.mode.isEmpty() || paused) continue
            val active=list.filter { it.belongsTo(r.pkg,r.data.getInt("uid")) }
            // Rules saved by older versions get the AppOps once.
            if (hardened.add(r.pkg)) runCatching { harden(r) }
            val (next,stop)=Policy.evaluate(r.rule,now,active.isNotEmpty(),active.any { it.importance<=200 && it.importance!=125 },
                active.any { it.importance<=0 })
            if (next!=r.rule) { r.rule=next; db.save(r) }
            if (stop) runCatching { act(r.pkg,Action.STOP,automatic=true) }.onFailure {
                warning="${r.pkg} • ${it.message}"
                // A passing failure must not silently switch the rule off; only a replaced package does.
                if (runCatching { packages.fresh(r.pkg).identity!=r.identity }.getOrDefault(false)) revoke(r.pkg)
            }
        }
        return warning
    }
}
