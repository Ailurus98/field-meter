package app.fieldmeter.tools;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import java.io.IOException;
import java.util.EnumMap;
import java.util.EnumSet;

/** Activity and foreground service both deliver samples on the main thread. */
final class Records {
    private static final EnumMap<Metric,Series> data = new EnumMap<>(Metric.class);
    private static final EnumSet<Metric> dirty = EnumSet.noneOf(Metric.class);
    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static final Runnable save = Records::flush;
    private static SharedPreferences storage;

    static void open(Context context) {
        if (storage != null) return;
        storage = context.getSharedPreferences("records_v1", Context.MODE_PRIVATE);
        for (Metric metric : Metric.values()) {
            String encoded = storage.getString(metric.name(), null);
            if (encoded == null) continue;
            try {
                data.put(metric, Series.decode(Base64.decode(encoded, Base64.NO_WRAP)));
            } catch (IOException | IllegalArgumentException e) {
                // A damaged series should not prevent other meters from opening.
                storage.edit().remove(metric.name()).apply();
            }
        }
    }

    static Series get(Metric metric) { return data.get(metric); }

    static void add(Metric metric, double reading) {
        Series series = data.get(metric);
        if (series == null) data.put(metric, series = new Series());
        if (!series.add(System.currentTimeMillis(), (float)reading)) return;
        if (dirty.isEmpty()) handler.postDelayed(save, 5000);
        dirty.add(metric);
    }

    static void trip(Trip trip, float acceleration) {
        add(Metric.SPEED, trip.previous);
        add(Metric.ACCEL, acceleration);
        add(Metric.MAGNITUDE, Math.abs(acceleration));
        if (trip.seconds > 0) {
            add(Metric.DISTANCE, trip.distance/1000);
            add(Metric.TIME, trip.seconds);
            add(Metric.AVERAGE, trip.average());
        }
    }

    static void flush() {
        if (dirty.isEmpty()) return;
        handler.removeCallbacks(save);
        SharedPreferences.Editor changes = storage.edit();
        for (Metric metric : dirty)
            changes.putString(metric.name(), Base64.encodeToString(data.get(metric).encode(), Base64.NO_WRAP));
        changes.apply();
        dirty.clear();
    }

    static void clear() {
        handler.removeCallbacks(save);
        dirty.clear();
        data.clear();
        storage.edit().clear().apply();
    }
}
