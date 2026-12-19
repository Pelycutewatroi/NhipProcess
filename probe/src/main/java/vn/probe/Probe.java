package vn.probe;
import android.app.*;
import android.app.job.*;
import android.content.*;
import android.os.*;
import android.widget.*;

public class Probe extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        setContentView(box);
        for (Class<?> type : new Class<?>[]{Remote.class,Isolated.class,Foreground.class,Job.class}) {
            Button b = new Button(this);
            b.setText(type.getSimpleName());
            b.setOnClickListener(v -> {
                Intent i = new Intent(this,type);
                if (type == Foreground.class) startForegroundService(i);
                else if (type == Job.class) getSystemService(JobScheduler.class).schedule(
                    new JobInfo.Builder(7,new ComponentName(this,Job.class)).setMinimumLatency(8000).build());
                else startService(i);
            });
            box.addView(b);
        }
        startService(new Intent(this, Remote.class));
    }
    public static class Remote extends Service {
        public IBinder onBind(Intent i) { return null; }
        public int onStartCommand(Intent i,int f,int id) { return START_STICKY; }
    }
    public static class Isolated extends Remote {}
    public static class Foreground extends Remote {
        public void onCreate() {
            super.onCreate();
            getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("p","Probe",NotificationManager.IMPORTANCE_LOW));
            startForeground(42,new Notification.Builder(this,"p").setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Probe").build());
            new Handler(getMainLooper()).postDelayed(this::stopSelf,60000);
        }
    }
    public static class Job extends JobService {
        public boolean onStartJob(JobParameters p) { return false; }
        public boolean onStopJob(JobParameters p) { return false; }
    }
}
