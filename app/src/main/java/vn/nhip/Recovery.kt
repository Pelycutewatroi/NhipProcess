package vn.nhip

import java.util.concurrent.ConcurrentHashMap

class Recovery(val packages:Packages,val processes:Processes,val db:Journal) {
    private val backend=processes.remote
    val cancelling=ConcurrentHashMap.newKeySet<String>()
    @Volatile var paused=false
    private fun read(pkg:String,field:String)=if (field=="enabled") packages.enabled(pkg)
        else parseMode(backend.run(field,pkg).checked(),field)
    private fun guard(r:Record,automatic:Boolean=false,restore:Boolean=false):App {
        val a=packages.fresh(r.pkg)
        check(a.identity==r.identity && !a.blocked) { "Protected / identity changed" }
        if (!restore) {
            val list=processes.read(false)
            packages.checkActivity(a,list,automatic,processes.reliable)
            val active=list.filter { it.uid==a.uid || a.pkg in it.packages }
            if (automatic) {
                check(!paused && a.pkg !in cancelling && r.rule.mode.isNotEmpty())
                if (r.rule.mode=="BACKGROUND") check(active.none { it.importance<=200 })
            }
            check(processes.reliable || active.isEmpty()) { "FGS ? • Binder required" }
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
    private fun stop(r:Record,automatic:Boolean) {
        val a=guard(r,automatic)
        backend.run("stop",a.pkg).checked()
        for (delay in listOf(100L,250L,500L)) {
            Thread.sleep(delay)
            val after=packages.fresh(a.pkg)
            val list=processes.read(false)
            if (after.identity==a.identity && after.stopped && list.none { it.uid==a.uid || a.pkg in it.packages }) return
        }
        error("FLAG_STOPPED / PID ?")
    }
    fun revoke(pkg:String) {
        val r=db.get(pkg)?:return
        if(r.rule.mode.isNotEmpty()) {
            r.data.put("previousRule",r.rule.mode)
            r.rule=Rule()
            db.log(r,"AUTO OFF","OK")
        }
    }
    fun act(pkg:String,action:Action,grace:Int=15,cooldown:Int=30,minutes:Int=10,automatic:Boolean=false) {
        validate(pkg,currentUser)
        if (action==Action.RESTORE) {
            revoke(pkg)
            if(db.get(pkg)==null) return
        }
        val app=packages.fresh(pkg)
        check(!app.blocked) { "Protected" }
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
                Action.LIMIT -> for (op in ops) change(r,op,"ignore")
                Action.DISABLE -> {
                    change(r,"enabled","disable-user")
                    r.rule=Rule()
                }
                Action.BACKGROUND,Action.STRICT -> {
                    check(app.enabled && !backend.useRish && processes.reliable) { "Binder / FGS ?" }
                    r.rule=Rule(action.name,grace.coerceIn(0,3600),cooldown.coerceIn(5,3600))
                    db.save(r)
                    stop(r,false)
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
        } finally { packages.dirty=true }
    }
    // On reconnect or process restart reconcile interrupted writes without replaying them.
    fun reconcile() {
        for (r in db.records()) {
            val a=runCatching { packages.fresh(r.pkg) }.getOrNull()
            if (a==null || a.identity!=r.identity || a.blocked) {
                if (r.rule.mode.isNotEmpty()) {
                    r.rule=Rule()
                    db.log(r,"CONFLICT","Identity / protection changed • auto off")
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
            val active=list.filter { it.uid==r.data.getInt("uid") || r.pkg in it.packages }
            val (next,stop)=Policy.evaluate(r.rule,now,active.isNotEmpty(),active.any { it.importance<=200 },
                active.any { it.fgs || it.importance<=0 || it.packages.size>1 })
            if (next!=r.rule) { r.rule=next; db.save(r) }
            if (stop) runCatching { act(r.pkg,Action.STOP,automatic=true) }.onFailure {
                warning="${r.pkg} • ${it.message}"
                if (db.get(r.pkg)?.rule?.last==next.last) revoke(r.pkg)
            }
            if (next.burst>=3) warning="${r.pkg} • Backoff • disable-user?"
        }
        return warning
    }
}
