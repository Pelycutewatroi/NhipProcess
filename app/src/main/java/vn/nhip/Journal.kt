package vn.nhip

import android.content.Context
import org.json.JSONObject
import org.json.JSONArray
import java.util.Date

class Record(val data:JSONObject) {
    val pkg get()=data.getString("pkg")
    val identity get()=data.getString("identity")
    val changes get()=data.getJSONObject("changes")
    var rule:Rule
        get()=with(data) { Rule(optString("rule",""),optInt("grace",15),optInt("cooldown",30),
            optLong("until"),optLong("last"),optInt("count"),optInt("burst"),optLong("left")) }
        set(r) { data.put("rule",r.mode).put("grace",r.grace).put("cooldown",r.cooldown)
            .put("until",r.until).put("last",r.last).put("count",r.count).put("burst",r.burst).put("left",r.left) }
    val locked get()=changes.length()>0 || rule.mode.isNotEmpty()
    fun before(field:String)=changes.getJSONObject(field).getString("before")
    fun after(field:String)=changes.getJSONObject(field).getString("after")
    fun plan(field:String, from:String, to:String) {
        if (changes.has(field)) check(after(field)==from) { "Conflict • $field" }
        if(from!=to) changes.put(field,JSONObject().put("before",from).put("after",to).put("verified",false))
    }
    fun tags()=buildSet {
        if(changes.has("enabled")) add(Facet.DISABLE)
        if(ops.any { changes.has(it) }) add(Facet.LIMIT)
        if(rule.mode=="STRICT") add(Facet.STRICT)
        if(rule.mode=="BACKGROUND") add(Facet.AUTO)
        if(rule.until>System.currentTimeMillis()) add(Facet.PAUSED)
    }
    fun summary()=listOfNotNull(if (changes.has("enabled")) "⛔" else null,
        if (ops.any { changes.has(it) }) "AppOps" else null,
        rule.mode.takeIf { it.isNotEmpty() }?.let { "$it ×${rule.count}" },
        if (rule.until>System.currentTimeMillis()) "⏸" else null).joinToString(" ")
    companion object {
        fun create(app:App,user:Int)=Record(JSONObject().put("pkg",app.pkg).put("uid",app.uid)
            .put("user",user).put("identity",app.identity).put("changes",JSONObject()))
    }
}

class Journal(c:Context) {
    private val appName=c.getString(R.string.app_name)
    private val db=c.getSharedPreferences("journal-v1",Context.MODE_PRIVATE)
    fun get(pkg:String)=db.getString("p:$pkg",null)?.let { Record(JSONObject(it)) }
    fun records()=db.all.keys.filter { it.startsWith("p:") }.mapNotNull { get(it.drop(2)) }
    fun save(r:Record) {
        val edit=db.edit()
        if(r.locked || r.data.optString("result")=="PENDING") edit.putString("p:${r.pkg}",r.data.toString())
        else edit.remove("p:${r.pkg}")
        check(edit.commit()) { "Journal I/O" }
    }
    fun log(r:Record,action:String,result:String) {
        val now=System.currentTimeMillis()
        r.data.put("time",now).put("action",action).put("result",result.take(256))
        val old=history()
        val next=JSONArray().put(JSONObject(r.data.toString()))
        for(i in 0 until minOf(149,old.length())) {
            val e=old.getJSONObject(i)
            if (now-e.getLong("time")<30L*86400000) next.put(e)
        }
        check(db.edit().putString("history",next.toString()).commit())
        save(r)
    }
    private fun history()=JSONArray(db.getString("history","[]")!!)
    fun report():String {
        val h=history()
        return (0 until h.length()).joinToString("\n\n") { i ->
            val e=h.getJSONObject(i)
            "${Date(e.getLong("time"))}  •  ${e.getString("action")}\n${e.getString("pkg")}\n${e.getString("result")}"
        }
    }
    fun export():String=buildString {
        appendLine("# $appName • Kiểm tra UID, chữ ký và trạng thái trước khi chạy từng lệnh.")
        appendLine("# Verify identity and current state. Stop monitoring first. No PendingIntent recovery.")
        appendLine("# adb shell am force-stop --user $currentUser $SELF")
        for (r in records()) {
            appendLine("# "+r.data.toString().replace("\n"," "))
            for(field in r.changes.keys()) {
                val cmd=command(field,r.pkg,r.data.getInt("user"),r.before(field)).joinToString(" ")
                appendLine("# Expected: ${r.after(field)}")
                appendLine("adb shell $cmd")
                appendLine("# sh ~/rish -c '$cmd'")
            }
        }
    }
}
