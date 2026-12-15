package app.fieldmeter.tools;

import android.app.*;
import android.content.Intent;
import android.location.*;
import android.os.*;

public class TripService extends Service implements LocationListener {
    static boolean running;
    private LocationManager manager;
    private final GpsAcceleration motion = new GpsAcceleration();
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if ("stop".equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        Records.open(this);
        ResultReceiver feedback = intent.getParcelableExtra("feedback");
        String channel = "trip";
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(channel,"Trips",NotificationManager.IMPORTANCE_LOW));
            builder = new Notification.Builder(this,channel);
        } else builder = new Notification.Builder(this);
        PendingIntent stop = PendingIntent.getService(this,0,new Intent(this,TripService.class)
            .setAction("stop"),PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open = PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class)
            .putExtra("tool","speed"),PendingIntent.FLAG_IMMUTABLE);
        try {
            startForeground(8,builder.setSmallIcon(getApplicationInfo().icon).setContentTitle("Field Meter · GPS")
                .setContentText("Measuring trip distance and speed").setOngoing(true).setContentIntent(open)
                .addAction(0,"Stop background tracking",stop).build());
            manager = getSystemService(LocationManager.class);
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER,500,0,this);
            running = true;
        } catch (RuntimeException failure) {
            if (feedback != null) feedback.send(Activity.RESULT_CANCELED,null);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (feedback != null) feedback.send(Activity.RESULT_OK,null);
        return START_NOT_STICKY;
    }
    @Override public void onLocationChanged(Location fix) {
        if (!fix.hasSpeed() || !(fix.getSpeed() >= 0) || Float.isInfinite(fix.getSpeed())) return;
        if (Build.VERSION.SDK_INT >= 26 && fix.hasSpeedAccuracy() && fix.getSpeedAccuracyMetersPerSecond() > 2) return;
        if (SystemClock.elapsedRealtimeNanos() - fix.getElapsedRealtimeNanos() < 4000000000L
                && motion.accept(fix.getElapsedRealtimeNanos(), fix.getSpeed())) {
            MainActivity.trip.add(fix.getElapsedRealtimeNanos(),fix.getSpeed());
            Records.trip(MainActivity.trip, motion.acceleration());
            if (fix.hasAltitude()) Records.add(Metric.ALTITUDE, fix.getAltitude());
            if (fix.hasAccuracy()) Records.add(Metric.ACCURACY, fix.getAccuracy());
        }
    }
    @Override public void onProviderDisabled(String name) { stopSelf(); }
    @Override public void onProviderEnabled(String name) {}
    @Override public void onStatusChanged(String name,int status,Bundle data) {}
    @Override public void onDestroy() {
        running = false;
        if (manager != null) manager.removeUpdates(this);
        Records.flush();
        super.onDestroy();
    }
}
