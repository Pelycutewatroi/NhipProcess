package vn.nhip

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class CoreTest {
    private val a=App("vn.probe","Mẫu",10123,Origin.USER,false,true,false,1,"id")
    private val proc=Proc(42,10123,"custom",listOf("vn.probe"),100)
    @Test fun names() {
        for(p in listOf("","a.b;id","a.b\n","--user all","a.b/","a.b\$(id)","a..b","a.b|id"))
            assertTrue(runCatching { command("stop",p,0) }.isFailure)
        assertTrue(runCatching { command("enabled","a.b",0,"disable;id") }.isFailure)
        assertTrue(runCatching { command("stop","a.b",-1) }.isFailure)
        assertEquals("am force-stop --user 10 a.b",command("stop","a.b",10).joinToString(" "))
    }
    @Test fun sources() {
        assertEquals(Origin.UPDATED,origin(129))
        assertEquals(Origin.SYSTEM,origin(1))
        assertEquals(Origin.USER,origin(0))
    }
    @Test fun backgroundOnly() {
        val service=proc.copy(importance=300)
        fun shown(vararg processes:Proc)=Row(a,processes.toList()).shown(Facet.defaults)
        assertFalse(shown())
        assertFalse(shown(proc))
        assertFalse(shown(proc.copy(importance=200)))
        assertFalse(shown(proc.copy(importance=400)))
        assertFalse(shown(proc.copy(importance=0)))
        assertFalse(shown(service,proc.copy(pid=43)))
        assertTrue(shown(service))
        assertTrue(shown(proc.copy(importance=125)))
        assertTrue(shown(service,proc.copy(pid=43,importance=400)))
        assertFalse(Row(a.copy(origin=Origin.SYSTEM),listOf(service)).shown(Facet.defaults))
        assertFalse(Row(a.copy(origin=Origin.OTHER),listOf(service)).shown(Facet.defaults))
        assertFalse(Row(a.copy(pkg=SELF),listOf(service)).shown(Facet.defaults))
        assertFalse(Row(a,emptyList(),"STRICT").shown(Facet.defaults))
        assertTrue(Row(a,emptyList(),"STRICT").shown(Facet.rules))
        assertFalse(Row(a,emptyList()).shown(Facet.defaults))
    }
    @Test fun filterCombinations() {
        val row=Row(a.copy(origin=Origin.SYSTEM),listOf(proc.copy(importance=125,rss=10240)))
        val options=Facet.defaults+Facet.SYSTEM
        assertTrue(row.shown(options))
        assertFalse(row.shown(options-Facet.FGS))
        assertFalse(row.shown(options-Facet.RAM_SMALL))
        assertFalse(row.shown(options-Facet.ONE))
        assertFalse(row.shown(options-Facet.NO_RULE))
        assertTrue(row.shown(Facet.all))
        assertFalse(row.shown(emptySet()))
        assertTrue(Row(a,emptyList()).shown(Facet.defaults+Facet.INACTIVE))
        assertTrue(Row(a,listOf(proc.copy(importance=400))).shown(Facet.defaults+Facet.CACHED))
        assertFalse(row.shown(Facet.rules))
        assertTrue(row.copy(lock="STRICT",tags=setOf(Facet.STRICT)).shown(Facet.rules))
        assertFalse(row.copy(lock="STRICT",tags=setOf(Facet.STRICT)).shown(Facet.rules-Facet.STRICT))
        assertEquals(options,Facet.load(options.map { it.name }.toSet()))
        assertEquals(Facet.defaults,Facet.load(null))
    }
    @Test fun fallbackMemory() {
        val partial=Row(a,listOf(proc.copy(rss=2048),proc.copy(pid=48,name="other")))
        assertEquals(2048L,partial.rss)
        assertTrue(partial.partialRss)
        assertNull(Row(a,listOf(proc)).rss)
        val samples=parsePs("PID UID RSS NAME\n42 10123 32000 custom\n48 10123 1234 other\n49 10123 - other")
        val result=mergeRss(partial.processes,samples)
        assertEquals(2048L,result.first().rss)
        assertEquals(1234L,result.last().rss)
        assertFalse(Row(a,result).partialRss)
        assertEquals(3282L,Row(a,result).rss)
        assertEquals(-1L,mergeRss(listOf(proc.copy(uid=10124)),samples).first().rss)
        assertEquals(-1L,mergeRss(listOf(proc.copy(name="reused")),samples).first().rss)
        assertEquals(32000L,mergeRss(listOf(proc),samples).first().rss)
    }
    @Test fun currentPackageActions() {
        for (pkg in listOf(a.pkg,SELF,MANAGER,"com.android.settings")) {
            assertTrue(a.copy(pkg=pkg,sensitive=true).canTarget(0))
        }
        assertTrue(a.copy(origin=Origin.SYSTEM,uid=1000,sensitive=true).canTarget(0))
        assertFalse(a.copy(origin=Origin.OTHER).canTarget(0))
        assertFalse(a.copy(uid=1010123).canTarget(0))
        assertFalse(a.copy(pkg="bad;id").canTarget(0))
        assertFalse(proc.copy(packages=listOf("other.app")).belongsTo(a.pkg,a.uid))
        assertTrue(proc.copy(uid=99001).belongsTo(a.pkg,a.uid))
    }
    @Test fun ownership() {
        val owners=mapOf(10123 to listOf(a.pkg,"x.y"))
        val pkgs=mapOf(a.pkg to a.uid)
        assertNull(owner(proc.copy(packages=emptyList()),owners,pkgs,0))
        assertNull(owner(proc.copy(packages=listOf(a.pkg,"x.y")),owners,pkgs,0))
        assertEquals(a.pkg,owner(proc,owners,pkgs,0))
        assertEquals(a.pkg,owner(proc.copy(uid=99001),owners,pkgs,0))
        assertNull(owner(proc.copy(uid=199001),owners,pkgs,0))
    }
    @Test fun query() {
        val row=Row(a,listOf(proc,proc.copy(pid=60)))
        listOf("Mẫu","vn.pro","42","10123","60").forEach { assertTrue(row.matches(it)) }
        assertTrue(row.shown(Facet.defaults + Facet.TOP)); assertFalse(row.shown(Facet.defaults))
    }
    @Test fun appOps() {
        val op=ops.first()
        assertEquals("ignore",parseMode("$op: ignore; time=1",op))
        assertEquals("allow",parseMode("No operations.\nDefault mode: allow",op))
        assertTrue(runCatching { parseMode("Uid mode: $op: ignore",op) }.isFailure)
        assertTrue(runCatching { parseMode("Error: unknown op",op) }.isFailure)
    }
    @Test fun journalCrash() {
        val r=Record.create(a,0)
        r.plan("enabled","default-state","disable-user")
        r.rule=Rule("STRICT")
        val recovered=Record(JSONObject(r.data.toString()))
        assertTrue(recovered.locked)
        assertEquals("STRICT",recovered.rule.mode)
        assertEquals("default-state",recovered.before("enabled"))
        assertTrue(conflict(recovered.before("enabled"),recovered.after("enabled"),"enable"))
        assertFalse(conflict("a","b","a"))
        assertFalse(conflict("a","b","b"))
        assertTrue(runCatching { recovered.plan("enabled","enable","disable-user") }.isFailure)
    }
    @Test fun partial() {
        val r=Record.create(a,0)
        r.plan(ops[0],"foreground","ignore")
        r.plan(ops[1],"ignore","ignore")
        assertEquals(1,r.changes.length())
        assertEquals("foreground",r.before(ops[0]))
        r.changes.remove(ops[0]); assertFalse(r.locked)
    }
    @Test fun policy() {
        val r=Rule("BACKGROUND",10)
        val now=9999999L
        val s=Policy.evaluate(r,now,true,false,false)
        assertFalse(s.second)
        assertTrue(Policy.evaluate(s.first,now+10000,true,false,false).second)
        assertFalse(Policy.evaluate(s.first,now+10000,true,true,false).second)
        val strict=r.copy(mode="STRICT")
        assertTrue(Policy.evaluate(strict,now,true,true,false).second)
        assertFalse(Policy.evaluate(strict,now,true,true,true).second)
        assertFalse(Policy.evaluate(strict.copy(until=now+1),now,true,false,false).second)
        assertFalse(Policy.evaluate(Rule(),now,true,false,false).second)
        // A respawn is stopped without waiting again, however often it happened.
        assertTrue(Policy.evaluate(strict.copy(last=now,burst=8),now+Policy.GAP,true,false,false).second)
        assertFalse(Policy.evaluate(strict.copy(last=now),now+Policy.GAP-1,true,false,false).second)
        assertTrue(Policy.evaluate(r.copy(last=now,burst=1),now+Policy.GAP,true,false,false).second)
        // Opening it again restores the grace period.
        val opened=Policy.evaluate(r.copy(burst=3),now,true,true,false).first
        assertEquals(0,opened.burst)
        assertFalse(Policy.evaluate(opened,now+1000,true,false,false).second)
    }
    @Test fun state() {
        assertEquals(Link.READY,connection(true,true,13,true,2000,false))
        assertEquals(Link.ACCESS,connection(true,true,13,false,-1,false))
        assertEquals(Link.INSUFFICIENT,connection(true,true,13,true,0,false))
        assertEquals(Link.LOST,connection(true,false,0,false,-1,true))
        assertEquals(Link.MISSING,connection(false,false,0,false,-1,false))
    }
    @Test fun samples() {
        val s=stat("2 (a ) b) S 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 20 21",1000,4)
        assertEquals(19L,s.start); assertEquals(84L,s.rss)
        assertNull(cpu(s,s.copy(start=20,time=2000),100))
        assertEquals(50.0,cpu(s,s.copy(ticks=s.ticks+50,time=2000),100)!!,0.01)
    }
}
