package vn.nhip

import android.content.Intent
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import org.junit.Test

class LoadTest {
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val app=ins.targetContext.applicationContext as Nhip
    private fun shell(s:String)=ParcelFileDescriptor.AutoCloseInputStream(ins.uiAutomation.executeShellCommand(s)).bufferedReader().use { it.readText().trim() }
    private fun waitFor(seconds:Int=45,fn:()->Boolean) {
        repeat(seconds) { if (fn()) return; Thread.sleep(1000) }
        error(app.status()+app.screen.value.error+app.warning)
    }
    private fun runAction(pkg:String,action:Action)=runBlocking {
        app.mutex.withLock { app.recovery.act(pkg,action,2,5) }
    }
    private fun show() {
        shell("am start -W -n vn.nhip/.Main")
        waitFor { app.visible && app.remote.link==Link.READY && app.processes.reliable }
    }
    private fun hold(tag:String) {
        shell("input keyevent KEYCODE_HOME")
        waitFor { !app.visible }
        Thread.sleep(1400)
        android.util.Log.i("NhipLoad","READY $tag • ${app.status()} • ${app.processes.diagnostics}")
        waitFor(180) { java.io.File(app.filesDir,"nhip-$tag").exists() }
    }
    @Test fun profiles() {
        check(shell("getprop ro.kernel.qemu")=="1")
        val pkg="vn.probe"
        ins.startActivitySync(Intent(app,Main::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitFor { app.remote.link==Link.READY && app.processes.reliable }
        check(app.packages.fresh("vn.probe.p31").canTarget(currentUser))
        runAction(pkg,Action.DISABLE)
        hold("E")
        check(!app.monitoring)
        show()
        runAction(pkg,Action.RESTORE)
        val names=listOf(pkg)+(2..30).map { "vn.probe.p$it" }
        for(i in names.indices) {
            runAction(names[i],Action.STRICT)
            if (i+1 in listOf(1,10,30)) {
                Thread.sleep(300)
                app.wake()
                waitFor { app.screen.value.watching && app.db.records().size==i+1 }
                hold("D${i+1}")
                show()
            }
        }
        app.prefs.edit().putBoolean("poll",true).commit()
        app.wake()
        waitFor { !app.remote.observer }
        hold("P30")
        app.prefs.edit().putBoolean("poll",false).commit()
        app.wake()
        hold("F")
        hold("G")
        val restarts=Thread {
            repeat(5) {
                val now=android.os.SystemClock.elapsedRealtime()
                shell("am start -n vn.probe/.Probe")
                Thread.sleep(1000)
                for (j in 1..12) {
                    if(app.packages.fresh(pkg).stopped)break
                    Thread.sleep(500)
                }
                android.util.Log.i("NhipLoad","H #$it stopped=${app.packages.fresh(pkg).stopped} ms=${android.os.SystemClock.elapsedRealtime()-now}")
                Thread.sleep(4500)
            }
        }
        restarts.start()
        hold("H")
        restarts.join()
        show()
        android.util.Log.i("NhipLoad",app.db.report().take(1400))
        app.pause(true,true)
        waitFor { !app.monitoring && app.db.records().isEmpty() }
    }
}
