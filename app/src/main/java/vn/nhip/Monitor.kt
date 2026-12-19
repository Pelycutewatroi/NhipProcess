package vn.nhip

import android.app.*
import android.content.Intent
import android.os.IBinder
import kotlinx.coroutines.*

class Monitor:Service() {
    private val app get()=application as Nhip
    private var job:Job?=null
    private fun notice():Notification {
        fun action(name:String)=PendingIntent.getService(this,0,Intent(this,Monitor::class.java).setAction(name),PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this,"monitor")
            .setContentTitle(getString(R.string.app_name)+" • "+app.status())
            .setContentText(app.warning.ifBlank { app.t("Đang kiểm tra quy tắc","Checking rules") })
            .setSmallIcon(R.drawable.nhip).setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(this,0,Intent(this,Main::class.java),PendingIntent.FLAG_IMMUTABLE))
            .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?,app.t("Tạm dừng","Pause"),action("pause")).build())
            .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?,app.t("Tắt quy tắc","Stop rules"),action("off")).build())
            .build()
    }
    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("monitor",getString(R.string.app_name),NotificationManager.IMPORTANCE_LOW))
        startForeground(7,notice())
        app.monitoring=true
        job=app.scope.launch { app.screen.collect { if (app.monitoring) startForeground(7,notice()) } }
        app.wake()
    }
    override fun onStartCommand(intent:Intent?,flags:Int,id:Int):Int {
        if(intent?.action!=null) app.pause(true,intent.action=="off")
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        job?.cancel(); app.monitoring=false; app.wake(); super.onDestroy()
    }
    override fun onBind(i:Intent):IBinder?=null
}
