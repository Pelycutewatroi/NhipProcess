package vn.nhip

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

// Brings monitoring back after a reboot or an update; it waits for Shizuku on its own.
class Boot:BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {
        if (intent.action!=Intent.ACTION_BOOT_COMPLETED && intent.action!=Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app=context.applicationContext as Nhip
        if (app.prefs.getBoolean("pause",false) || app.prefs.getBoolean("rish",false) ||
            app.db.records().none { it.rule.mode.isNotEmpty() }) return
        runCatching { context.startForegroundService(Intent(context,Monitor::class.java)) }
    }
}
