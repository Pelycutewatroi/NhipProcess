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
    @Test fun protectedPackages() {
        for (p in listOf(SELF,MANAGER,"com.android.systemui","android","com.android.phone"))
            assertTrue(Safety.protected(p,10123,0,Origin.USER,false,false))
        assertTrue(Safety.protected(a.pkg,a.uid,0,Origin.USER,true,false))
        assertTrue(Safety.protected(a.pkg,a.uid,0,Origin.USER,false,true))
        assertTrue(Safety.protected(a.pkg,2000,0,Origin.USER,false,false))
        assertTrue(Safety.protected(a.pkg,10123,10,Origin.USER,false,false))
        assertTrue(Safety.protected(a.pkg,10123,0,Origin.UPDATED,false,false))
        assertFalse(Safety.protected(a.pkg,a.uid,0,Origin.USER,false,false))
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
        assertTrue(row.filter(3)); assertTrue(row.filter(7)); assertFalse(row.filter(4))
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
        assertFalse(Policy.evaluate(strict.copy(last=now,burst=5),now+31000,true,false,false).second)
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
