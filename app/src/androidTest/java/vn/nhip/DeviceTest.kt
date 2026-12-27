package vn.nhip

import android.app.Instrumentation
import android.content.Intent
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.*
import org.junit.Test

class DeviceTest {
    private val ins:Instrumentation=InstrumentationRegistry.getInstrumentation()
    private val app=ins.targetContext.applicationContext as Nhip
    private val pkg="vn.probe"
    private fun shell(cmd:String)=ParcelFileDescriptor.AutoCloseInputStream(ins.uiAutomation.executeShellCommand(cmd)).bufferedReader().use { it.readText() }
    private fun start() {
        check(shell("am start -W -n vn.probe/.Probe").contains("Status: ok"))
        Thread.sleep(1500)
    }
    private fun trace(msg:String) { android.util.Log.i("NhipTest",msg) }
    private fun waitUntil(max:Int=30,test:()->Boolean) {
        repeat(max) { if(test()) return; Thread.sleep(1000) }
        error("timeout ${app.status()} ${app.screen.value.error} ${app.warning} ${app.processes.diagnostics}")
    }
    private fun act(a:Action) = runBlocking {
        app.mutex.withLock { app.recovery.act(pkg,a,2,5) }
        trace("verified $a")
    }
    @Test fun lifecycle() {
        check(shell("getprop ro.kernel.qemu").trim()=="1")
        val main=ins.startActivitySync(Intent(app,Main::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as Main
        waitUntil { app.remote.link==Link.READY && app.processes.reliable }
        trace(app.remote.capabilities)
        fun spinning():Boolean {
            var value=false
            ins.runOnMainSync { value=main.pull.isRefreshing }
            return value
        }
        // Hold the reader so the spinner must remain visible until the scan can finish.
        runBlocking {
            app.mutex.withLock {
                val xy=IntArray(2)
                var height=0
                ins.runOnMainSync {
                    main.pull.getLocationOnScreen(xy)
                    xy[0]+=main.pull.width/2
                    height=main.pull.height
                }
                shell("input swipe ${xy[0]} ${xy[1]+height/8} ${xy[0]} ${xy[1]+height*7/8} 480")
                Thread.sleep(750)
                assertTrue("pull must keep spinning during scan",spinning())
            }
        }
        waitUntil { !spinning() && app.screen.value.rows.isNotEmpty() }
        trace("pull to refresh gesture and spinner OK")
        runBlocking {
            app.mutex.withLock {
                start()
                val list=app.processes.read(true)
                assertTrue(list.count { it.uid==app.packages.fresh(pkg).uid }>=2)
                // Only inspect other packages. All writes target our test fixture.
                assertTrue(app.packages.fresh(SELF).canTarget(currentUser))
                assertTrue(app.packages.fresh(MANAGER).canTarget(currentUser))
                assertTrue(app.packages.fresh("com.android.settings").canTarget(currentUser))
                shell("am start -W -n vn.nhip/.Main")
                waitUntil { app.visible }
                app.refreshAfterChange()
                // Android needs a moment to demote the probe after another activity takes the screen.
                for(attempt in 1..10) {
                    if(app.screen.value.rows.single { it.app.pkg==pkg }.shown(Facet.defaults)) break
                    Thread.sleep(1000)
                    app.refreshAfterChange()
                }
                val before=app.screen.value.rows.single { it.app.pkg==pkg }
                assertTrue(before.shown(Facet.defaults))
                assertTrue((before.rss?:0)>0)
                trace("background visible before stop • RSS ${before.rss} KiB")
                app.perform(pkg,Action.STOP)
                val after=app.screen.value.rows.single { it.app.pkg==pkg }
                assertTrue(after.processes.isEmpty())
                assertFalse(after.shown(Facet.defaults))
                trace("stop immediately removed Probe before mutex release")
                assertTrue(app.packages.fresh(pkg).stopped)
                val original=app.packages.enabled(pkg)
                val modes=ops.map { parseMode(app.remote.run(it,pkg).checked(),it) }
                app.perform(pkg,Action.LIMIT)
                assertTrue(app.screen.value.rows.single { it.app.pkg==pkg }.shown(Facet.rules))
                assertTrue(ops.all { parseMode(app.remote.run(it,pkg).checked(),it)=="ignore" })
                app.perform(pkg,Action.DISABLE)
                assertFalse(app.screen.value.rows.single { it.app.pkg==pkg }.app.enabled)
                assertEquals("disable-user",app.packages.enabled(pkg))
                app.perform(pkg,Action.RESTORE)
                assertFalse(app.screen.value.rows.single { it.app.pkg==pkg }.shown(Facet.rules))
                assertEquals(original,app.packages.enabled(pkg))
                assertEquals(modes,ops.map { parseMode(app.remote.run(it,pkg).checked(),it) })
                trace("multi-process, safety, stop, AppOps, disable and exact restore OK")
            }
        }
        shell("am start -W -n vn.nhip/.Main")
        waitUntil { app.visible && app.remote.link==Link.READY && app.processes.reliable }
        act(Action.STRICT); app.wake()
        waitUntil { app.monitoring && app.screen.value.watching }
        trace("observer=${app.remote.observer}")
        start()
        waitUntil { app.packages.fresh(pkg).stopped && app.db.get(pkg)!!.rule.count>=1 }
        trace(app.db.report())
        act(Action.UNLOCK)
        start(); Thread.sleep(6500)
        assertFalse(app.packages.fresh(pkg).stopped)
        act(Action.RESTORE)
        shell("am start -W -n vn.nhip/.Main")
        waitUntil { app.visible && app.remote.link==Link.READY }
        act(Action.BACKGROUND);app.wake()
        waitUntil { app.monitoring && app.screen.value.watching }
        start();Thread.sleep(6000)
        assertFalse(app.packages.fresh(pkg).stopped)
        shell("am start -W -n vn.nhip/.Main")
        waitUntil { app.packages.fresh(pkg).stopped }
        act(Action.RESTORE)
        app.wake()
        waitUntil { !app.monitoring }
        start(); Thread.sleep(5000)
        assertFalse(app.packages.fresh(pkg).stopped)
        trace("foreground grace and cancellation OK")
    }
}
