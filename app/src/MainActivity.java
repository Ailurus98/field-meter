package app.fieldmeter.tools;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.hardware.*;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.*;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity implements SensorEventListener {
    private static final int BLACK = 0xff111111, CARD = 0xff1c1c1c, LINE = 0xff383838;
    private static final int WHITE = 0xfff5f4ee, MUTED = 0xffb8b8b3, RED = 0xffff4954;
    private static final float FLOOR_DB = -100f;
    // Generic estimate until the user calibrates with a reference meter.
    private static final float DEFAULT_SPL_OFFSET = 100f;
    private static final String SOUND_UNITS = "dB SPL";
    private static final int MIC_PERMISSION = 10;
    private static final int GPS_PERMISSION = 11;
    private static final String ACCEL_UNITS = "m/s²";
    private enum Mode { SOUND, LEVEL, MOTION, COMPASS }
    private static final String[] CARDINALS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
    private final ExecutorService audioWorker = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final GpsAcceleration motion = new GpsAcceleration();
    private final Runnable expireGpsFix = () -> {
        clearGpsFix();
        refreshGps();
    };
    private final Typeface mono = Typeface.create("monospace", Typeface.NORMAL);
    private final float[] history = new float[40];
    private final float[] gravity = new float[3];
    private LinearLayout root, body;
    private TextView soundTab, levelTab, motionTab, compassTab, status, metricOne, metricTwo, note, mainButton, auxButton;
    private InstrumentView instrument;
    private LocationManager locations;
    private Mode mode;
    private SensorManager sensors;
    private Sensor gravitySensor;
    private Sensor magneticSensor, linearSensor, accelerometer, vibrationSensor;
    private final float[] compassGravity = new float[3], magnetic = new float[3];
    private final float[] rotation = new float[9], screenRotation = new float[9], orientation = new float[3];
    private final float[] vibrationGravity = new float[3];
    private boolean vibrationMode, compassListening, vibrationListening, haveCompassGravity, haveMagnetic;
    private int magneticAccuracy = SensorManager.SENSOR_STATUS_ACCURACY_HIGH;
    private float heading = Float.NaN, vibration = Float.NaN, vibrationPeak = Float.NaN;
    private long lastVibrationSample, lastSensorRefresh;
    private SharedPreferences prefs;
    private boolean edgeMode, haveGravity, haveLevel, foreground, micActive, startAfterPermission;
    private boolean gpsAvailable, gpsActive, gpsManuallyPaused;
    private float displayedSpeed = Float.NaN;
    private long speedFixTime;
    private boolean speedFromGps, preliminarySpeed;
    private float rawX, rawY, angleX, angleY, zeroX, zeroY, zeroEdge;
    private int historyAt, samples;
    private float current = Float.NaN, peak = Float.NaN, offset = Float.NaN;
    private double energy;
    private volatile int captureGeneration;
    private final LocationListener gpsListener = new LocationListener() {
        @Override public void onLocationChanged(Location fix) { receiveGpsFix(fix); }
        @Override public void onProviderDisabled(String provider) {
            if (LocationManager.GPS_PROVIDER.equals(provider)) stopGps();
        }
        @Override public void onProviderEnabled(String provider) { }
        @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        if (Build.VERSION.SDK_INT >= 29) getWindow().setNavigationBarContrastEnforced(false);
        getWindow().setStatusBarColor(BLACK);
        getWindow().setNavigationBarColor(BLACK);
        prefs = getSharedPreferences("meter", MODE_PRIVATE);
        offset = prefs.getFloat("offset", Float.NaN);
        zeroX = prefs.getFloat("zeroX", 0);
        zeroY = prefs.getFloat("zeroY", 0);
        zeroEdge = prefs.getFloat("zeroEdge", 0);
        mode = state == null ? Mode.SOUND : Mode.valueOf(state.getString("mode",
            state.getBoolean("level") ? Mode.LEVEL.name() : Mode.SOUND.name()));
        vibrationMode = state != null && state.getBoolean("vibration");
        gpsManuallyPaused = state != null && state.getBoolean("gpsManuallyPaused");
        locations = getSystemService(LocationManager.class);
        gpsAvailable = locations != null && locations.getAllProviders().contains(LocationManager.GPS_PROVIDER);
        sensors = getSystemService(SensorManager.class);
        gravitySensor = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY);
        accelerometer = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (gravitySensor == null) gravitySensor = accelerometer;
        magneticSensor = sensors.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
        linearSensor = sensors.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION);
        Arrays.fill(history, Float.NaN);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BLACK);
        scroll.setFillViewport(true);
        root = column();
        root.setPadding(dp(22), dp(14), dp(22), dp(20));
        scroll.addView(root);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets safe = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            }
            return insets;
        });
        setContentView(scroll);
        scroll.requestApplyInsets();

        LinearLayout header = row();
        TextView title = label("field meter", 35, WHITE, false);
        title.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        TextView mark = label("· ·\n· ·", 14, RED, true);
        mark.setLineSpacing(0, .75f);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(mark);
        root.addView(header);
        gap(root, 20);

        LinearLayout tabs = row();
        soundTab = button("Sound", () -> selectMode(Mode.SOUND));
        levelTab = button("Level", () -> selectMode(Mode.LEVEL));
        motionTab = button("Motion", () -> selectMode(Mode.MOTION));
        compassTab = button("Compass", () -> selectMode(Mode.COMPASS));
        addTab(tabs, soundTab, dp(6));
        addTab(tabs, levelTab, dp(6));
        addTab(tabs, motionTab, dp(6));
        addTab(tabs, compassTab, 0);
        root.addView(tabs);
        gap(root, 16);
        body = column();
        root.addView(body);
        showMode();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putString("mode", mode.name());
        out.putBoolean("vibration", vibrationMode);
        out.putBoolean("gpsManuallyPaused", gpsManuallyPaused);
        super.onSaveInstanceState(out);
    }

    @Override protected void onResume() {
        super.onResume();
        foreground = true;
        if (startAfterPermission && mode == Mode.SOUND) startMic();
        startAfterPermission = false;
        startGpsIfViewing();
        watchSensors();
        if (mode == Mode.MOTION) refresh();
    }

    @Override protected void onPause() {
        foreground = false;
        stopMic();
        stopGps();
        stopSensors();
        refresh();
        super.onPause();
    }

    @Override protected void onDestroy() {
        audioWorker.shutdown();
        super.onDestroy();
    }

    private int dp(float value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    private LinearLayout column() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }

    private LinearLayout row() {
        return new LinearLayout(this);
    }

    private TextView label(String value, int size, int color, boolean monospace) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        if (monospace) view.setTypeface(mono);
        return view;
    }

    private GradientDrawable shape(int color, int radius, int stroke) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        if (stroke != 0) bg.setStroke(dp(1), stroke);
        return bg;
    }

    private void gap(LinearLayout parent, int amount) {
        parent.addView(new Space(this), new LinearLayout.LayoutParams(1, dp(amount)));
    }

    private TextView button(String name, Runnable action) {
        TextView view = new Button(this);
        view.setAllCaps(false);
        view.setText(name);
        view.setTextSize(13);
        view.setLetterSpacing(0);
        view.setTypeface(mono);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(7), dp(4), dp(7), dp(4));
        view.setStateListAnimator(null);
        view.setOnClickListener(ignored -> action.run());
        styleButton(view, false);
        return view;
    }

    private void styleButton(TextView view, boolean selected) {
        view.setTextColor(selected ? BLACK : WHITE);
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x38777777),
                shape(selected ? WHITE : CARD, 24, selected ? 0 : LINE), null));
    }

    private void addPair(LinearLayout row, View left, View right, int height) {
        LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, height, 1);
        a.rightMargin = dp(8);
        row.addView(left, a);
        row.addView(right, new LinearLayout.LayoutParams(0, height, 1));
    }

    private void addTab(LinearLayout tabs, TextView tab, int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(48), 1);
        tab.setTextSize(12);
        tab.setPadding(dp(2), dp(4), dp(2), dp(4));
        params.rightMargin = margin;
        tabs.addView(tab, params);
    }

    private void selectMode(Mode selected) {
        if (selected == mode) return;
        stopMic();
        stopSensors();
        mode = selected;
        showMode();
        watchSensors();
        startGpsOnEntry();
    }

    private void selectMotionMode(boolean selected) {
        if (selected == vibrationMode) return;
        stopSensors();
        vibrationMode = selected;
        showMode();
        watchSensors();
        startGpsOnEntry();
    }

    private void startGpsOnEntry() {
        if (mode != Mode.MOTION || vibrationMode) return;
        gpsManuallyPaused = false;
        startGpsIfViewing();
    }

    private void startGpsIfViewing() {
        if (mode == Mode.MOTION && !vibrationMode && !gpsManuallyPaused) startGps();
    }

    private void stopSensors() {
        sensors.unregisterListener(this);
        haveGravity = haveLevel = haveCompassGravity = haveMagnetic = false;
        heading = vibration = Float.NaN;
        compassListening = vibrationListening = false;
        lastVibrationSample = lastSensorRefresh = 0;
        magneticAccuracy = SensorManager.SENSOR_STATUS_ACCURACY_HIGH;
    }

    private void watchSensors() {
        if (!foreground) return;
        if (mode == Mode.LEVEL && gravitySensor != null) {
            if (!sensors.registerListener(this, gravitySensor, SensorManager.SENSOR_DELAY_UI)) {
                gravitySensor = null;
                refresh();
            }
        } else if (mode == Mode.COMPASS) {
            compassListening = gravitySensor != null && magneticSensor != null
                && sensors.registerListener(this, gravitySensor, SensorManager.SENSOR_DELAY_UI)
                && sensors.registerListener(this, magneticSensor, SensorManager.SENSOR_DELAY_UI);
            if (!compassListening) sensors.unregisterListener(this);
            refresh();
        } else if (mode == Mode.MOTION && vibrationMode) {
            vibrationSensor = linearSensor;
            vibrationListening = vibrationSensor != null
                && sensors.registerListener(this, vibrationSensor, SensorManager.SENSOR_DELAY_GAME);
            if (!vibrationListening && accelerometer != null) {
                vibrationSensor = accelerometer;
                vibrationListening = sensors.registerListener(this, vibrationSensor, SensorManager.SENSOR_DELAY_GAME);
            }
            refresh();
        }
    }

    private void showMode() {
        styleTab(soundTab, Mode.SOUND);
        styleTab(levelTab, Mode.LEVEL);
        styleTab(motionTab, Mode.MOTION);
        styleTab(compassTab, Mode.COMPASS);
        body.removeAllViews();
        if (mode == Mode.MOTION) {
            LinearLayout choices = row();
            TextView gps = button("GPS", () -> selectMotionMode(false));
            TextView vibrationChoice = button("Vibration", () -> selectMotionMode(true));
            gps.setSelected(!vibrationMode);
            vibrationChoice.setSelected(vibrationMode);
            styleButton(gps, !vibrationMode);
            styleButton(vibrationChoice, vibrationMode);
            addPair(choices, gps, vibrationChoice, dp(48));
            body.addView(choices);
            gap(body, 10);
        }

        LinearLayout panel = column();
        panel.setPadding(dp(16), dp(16), dp(16), dp(12));
        panel.setBackground(shape(CARD, 27, LINE));
        status = label("", 12, MUTED, true);
        panel.addView(status);
        gap(panel, 8);
        instrument = new InstrumentView();
        int height = Math.max(210, Math.min(310, getResources().getConfiguration().screenHeightDp - 370));
        panel.addView(instrument, new LinearLayout.LayoutParams(-1, dp(height)));
        body.addView(panel);
        gap(body, 10);
        if (mode == Mode.COMPASS) {
            addNote();
            refresh();
            return;
        }
        if (mode == Mode.MOTION && vibrationMode) {
            metricTwo = label("", 14, WHITE, true);
            body.addView(metricCard(metricTwo, "PEAK MAGNITUDE"));
            gap(body, 14);
            auxButton = button("Reset peak", this::handleAuxAction);
            body.addView(auxButton, new LinearLayout.LayoutParams(-1, dp(49)));
            gap(body, 8);
            addNote();
            refresh();
            return;
        }

        LinearLayout metrics = row();
        metricOne = label("", 14, WHITE, true);
        metricTwo = label("", 14, WHITE, true);
        switch (mode) {
            case SOUND:
                addPair(metrics, metricCard(metricOne, "AVERAGE"), metricCard(metricTwo, "PEAK"), -2);
                break;
            case LEVEL:
                addPair(metrics, metricCard(metricOne, "X TILT"), metricCard(metricTwo, "Y / EDGE TILT"), -2);
                break;
            case MOTION:
                addPair(metrics, metricCard(metricOne, "ACCELERATION"), metricCard(metricTwo, "PEAK MAGNITUDE"), -2);
                break;
        }
        body.addView(metrics);
        gap(body, 14);
        LinearLayout actions = row();
        mainButton = button("", this::handleMainAction);
        auxButton = button("", this::handleAuxAction);
        styleButton(mainButton, true);
        addPair(actions, mainButton, auxButton, dp(49));
        body.addView(actions);
        gap(body, 8);
        if (mode == Mode.SOUND) {
            TextView reset = button("Reset readings", () -> {
                resetSound();
                refresh();
            });
            body.addView(reset, new LinearLayout.LayoutParams(-1, dp(46)));
            gap(body, 9);
        }
        addNote();
        refresh();
    }

    private void addNote() {
        note = label("", 12, MUTED, false);
        note.setPadding(dp(2), dp(1), dp(2), dp(2));
        note.setLineSpacing(dp(2), 1);
        body.addView(note);
    }

    private void styleTab(TextView tab, Mode tabMode) {
        styleButton(tab, mode == tabMode);
        tab.setSelected(mode == tabMode);
    }

    private void handleMainAction() {
        switch (mode) {
            case SOUND:
                if (micActive) stopMic(); else requestMic();
                break;
            case LEVEL:
                zeroLevel();
                break;
            case MOTION:
                if (gpsActive) {
                    gpsManuallyPaused = true;
                    stopGps();
                } else {
                    gpsManuallyPaused = false;
                    requestGps();
                }
                break;
        }
    }

    private void handleAuxAction() {
        switch (mode) {
            case SOUND:
                calibrateSound();
                break;
            case LEVEL:
                clearZero();
                break;
            case MOTION:
                if (vibrationMode) vibrationPeak = Float.NaN; else motion.resetPeak();
                refresh();
                break;
        }
    }

    private LinearLayout metricCard(TextView value, String caption) {
        LinearLayout card = column();
        card.setPadding(dp(13), dp(12), dp(13), dp(12));
        card.setBackground(shape(CARD, 17, LINE));
        card.addView(label(caption, 10, MUTED, true));
        gap(card, 7);
        card.addView(value);
        return card;
    }

    private void setText(TextView view, String next) {
        if (!next.contentEquals(view.getText())) view.setText(next);
    }

    private void refresh() {
        if (status == null) return;
        if (mode == Mode.COMPASS) {
            refreshCompass();
        } else if (mode == Mode.MOTION && vibrationMode) {
            refreshVibration();
        } else if (mode == Mode.MOTION) {
            refreshMotion();
        } else if (mode == Mode.LEVEL) {
            boolean leveled = haveLevel && (edgeMode ? Math.abs(angleY) : Math.hypot(angleX, angleY)) <= .5;
            setText(status, gravitySensor == null ? "SENSOR UNAVAILABLE" : !haveLevel ? "READING SENSOR"
                : (edgeMode ? "EDGE" : "SURFACE") + (leveled ? "  /  LEVEL" : "  /  TILTED"));
            status.setTextColor(leveled ? RED : MUTED);
            setText(metricOne, haveLevel && !edgeMode ? degrees(angleX) : "—");
            setText(metricTwo, haveLevel ? degrees(angleY) : "—");
            setText(mainButton, "Set zero");
            setText(auxButton, "Clear zero");
            mainButton.setEnabled(haveLevel);
            mainButton.setAlpha(haveLevel ? 1 : .5f);
            setText(note, "Lay the phone flat to check a surface, or stand it on an edge to check alignment.");
            instrument.setContentDescription(!haveLevel ? "Waiting for tilt sensor" :
                (edgeMode ? "Edge tilt " + degrees(angleY) : "Surface tilt X " + degrees(angleX) + ", Y " + degrees(angleY)));
        } else {
            setText(status, micActive ? "●  MICROPHONE LIVE" : Float.isNaN(current) ? "○  MICROPHONE OFF" : "○  READING HELD");
            status.setTextColor(micActive ? RED : MUTED);
            setText(metricOne, samples == 0 ? "—" : reading((float) (10 * Math.log10(energy / samples))) + " " + SOUND_UNITS);
            setText(metricTwo, Float.isNaN(peak) ? "—" : reading(peak) + " " + SOUND_UNITS);
            setText(mainButton, micActive ? "Pause meter" : "Start meter");
            setText(auxButton, "Calibrate");
            setText(note, Float.isNaN(offset)
                ? "Estimated dB SPL using a generic microphone setting. Calibrate against a reference sound meter for your phone."
                : "Estimated dB SPL using your reference calibration.");
            instrument.setContentDescription(Float.isNaN(current) ? "No sound reading" : reading(current) + " " + SOUND_UNITS);
        }
        instrument.invalidate();
    }

    private float soundPressureLevel(float db) {
        return db + (Float.isNaN(offset) ? DEFAULT_SPL_OFFSET : offset);
    }

    private String reading(float db) {
        return String.format(Locale.getDefault(), "%.1f", soundPressureLevel(db));
    }

    private String degrees(float angle) {
        return String.format(Locale.getDefault(), "%+.1f°", Math.abs(angle) < .05f ? 0 : angle);
    }

    private void refreshCompass() {
        boolean hasHeading = !Float.isNaN(heading);
        setText(status, !foreground ? "COMPASS PAUSED" : !compassListening ? "COMPASS UNAVAILABLE"
            : magneticAccuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW ? "CHECK MAGNETIC ACCURACY"
            : hasHeading ? "●  COMPASS LIVE" : "READING SENSORS");
        status.setTextColor(hasHeading ? RED : MUTED);
        setText(note, "Hold the phone flat and keep it away from magnets and large metal objects.");
        instrument.setContentDescription(hasHeading
            ? "Magnetic heading " + Math.round(heading) % 360 + " degrees " + cardinal()
            : "No compass heading");
    }

    private String cardinal() {
        return CARDINALS[Math.round(heading / 45f) % CARDINALS.length];
    }

    private void refreshVibration() {
        boolean hasReading = !Float.isNaN(vibration);
        setText(status, !foreground ? "VIBRATION PAUSED" : !vibrationListening ? "MOTION SENSOR UNAVAILABLE"
            : hasReading ? "●  VIBRATION LIVE" : "READING SENSOR");
        status.setTextColor(hasReading ? RED : MUTED);
        setText(metricTwo, Float.isNaN(vibrationPeak) ? "—"
            : String.format(Locale.getDefault(), "%.2f %s", vibrationPeak, ACCEL_UNITS));
        setText(note, "Shows acceleration across all three axes with gravity removed. Place the phone on a surface to measure its vibration.");
        instrument.setContentDescription(hasReading
            ? String.format(Locale.getDefault(), "Vibration %.2f meters per second squared", vibration)
            : "No vibration reading");
    }

    private void refreshMotion() {
        float acceleration = motion.acceleration();
        boolean hasSpeed = !Float.isNaN(displayedSpeed);
        boolean hasAcceleration = !Float.isNaN(acceleration);
        boolean gpsEnabled = isGpsEnabled();
        setText(status, !gpsAvailable ? "GPS UNAVAILABLE" : !gpsEnabled ? "GPS DISABLED"
            : !gpsActive ? "○  GPS METER OFF" : !hasSpeed ? "SEARCHING FOR GPS"
            : !speedFromGps ? "●  LOCATION ESTIMATE" : preliminarySpeed ? "●  GPS  /  LOW ACCURACY" : "●  GPS LIVE");
        status.setTextColor(gpsActive && hasSpeed ? RED : MUTED);
        setText(metricOne, hasAcceleration ? accelerationText(acceleration, Locale.getDefault()) + " " + ACCEL_UNITS : "—");
        setText(metricTwo, Float.isNaN(motion.peak()) ? "—"
            : String.format(Locale.getDefault(), "%.1f %s", motion.peak(), ACCEL_UNITS));
        setText(mainButton, gpsActive ? "Pause GPS" : gpsAvailable && !gpsEnabled ? "Enable location" : "Start GPS");
        mainButton.setEnabled(gpsAvailable);
        mainButton.setAlpha(gpsAvailable ? 1 : .5f);
        setText(auxButton, "Reset peak");
        setText(note, "GPS keeps running while you use other tools in Field Meter. Tap Pause GPS to stop it.");
        instrument.setContentDescription(hasSpeed
            ? String.format(Locale.getDefault(), "Speed %.1f kilometers per hour", displayedSpeed * 3.6f)
            : "No speed reading");
    }

    private String accelerationText(float value, Locale locale) {
        if (Math.abs(value) < .05f) return String.format(locale, "%.1f", 0f);
        return String.format(locale, "%+.1f", value);
    }

    private boolean hasPreciseLocation() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean isGpsEnabled() {
        return gpsAvailable && locations.isProviderEnabled(LocationManager.GPS_PROVIDER);
    }

    private void requestGps() {
        if (!isGpsEnabled()) {
            startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
        } else if (hasPreciseLocation()) {
            startGps();
        } else if (prefs.getBoolean("askedGps", false) &&
                !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) {
            new AlertDialog.Builder(this).setTitle("Allow precise location")
                .setMessage("Enable precise location for Field Meter to measure GPS speed.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Open settings", (dialog, which) ->
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null))))
                .show();
        } else {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION}, GPS_PERMISSION);
        }
    }

    private void startGps() {
        if (!foreground || gpsActive || !isGpsEnabled() || !hasPreciseLocation()) return;
        clearGpsFix();
        try {
            locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500, 0, gpsListener,
                Looper.getMainLooper());
            gpsActive = true;
        } catch (SecurityException | IllegalArgumentException unavailable) {
            Toast.makeText(this, "GPS unavailable. Check location settings and try again.", Toast.LENGTH_LONG).show();
        }
        if (gpsActive) {
            // Give the display a fresh cached speed while the satellite receiver acquires a fix.
            try {
                receiveGpsFix(locations.getLastKnownLocation(LocationManager.GPS_PROVIDER));
                if (Build.VERSION.SDK_INT >= 31 && locations.isProviderEnabled(LocationManager.FUSED_PROVIDER)) {
                    locations.requestLocationUpdates(LocationManager.FUSED_PROVIDER, 1000, 0, gpsListener,
                        Looper.getMainLooper());
                    receiveGpsFix(locations.getLastKnownLocation(LocationManager.FUSED_PROVIDER));
                }
            } catch (SecurityException | IllegalArgumentException unavailable) {
                // GPS updates are already registered. The faster startup path is optional.
            }
        }
        refreshGps();
    }

    private void stopGps() {
        if (!gpsActive) return;
        gpsActive = false;
        locations.removeUpdates(gpsListener);
        handler.removeCallbacks(expireGpsFix);
        clearGpsFix();
        refreshGps();
    }

    private void clearGpsFix() {
        motion.clearFix();
        displayedSpeed = Float.NaN;
        speedFixTime = 0;
        speedFromGps = preliminarySpeed = false;
    }

    private void refreshGps() {
        if (mode == Mode.MOTION && !vibrationMode) refresh();
    }

    private void receiveGpsFix(Location fix) {
        if (!gpsActive || !foreground || fix == null || !fix.hasSpeed()) return;
        float speed = fix.getSpeed();
        if (!(speed >= 0) || Float.isInfinite(speed)) return;
        boolean satellite = LocationManager.GPS_PROVIDER.equals(fix.getProvider());
        long fixTime = fix.getElapsedRealtimeNanos();
        long now = SystemClock.elapsedRealtimeNanos();
        long ageMs = Math.max(0, (now - fixTime) / 1_000_000L);
        if (fixTime <= 0 || ageMs >= GpsAcceleration.FIX_TIMEOUT_MS) return;
        float uncertainty = Build.VERSION.SDK_INT >= 26 && fix.hasSpeedAccuracy()
            ? fix.getSpeedAccuracyMetersPerSecond() : 0f;
        if (uncertainty > 5f) return;
        boolean freshSpeed = now - speedFixTime < GpsAcceleration.FIX_TIMEOUT_MS * 1_000_000L;
        if (!satellite && speedFromGps && freshSpeed) return;
        if (satellite == speedFromGps && fixTime <= speedFixTime) return;
        displayedSpeed = speed;
        speedFixTime = fixTime;
        speedFromGps = satellite;
        preliminarySpeed = uncertainty > 2f;
        if (satellite && !preliminarySpeed) {
            motion.accept(fixTime, speed);
        } else {
            motion.clearFix();
        }
        handler.removeCallbacks(expireGpsFix);
        handler.postDelayed(expireGpsFix, GpsAcceleration.FIX_TIMEOUT_MS - ageMs);
        refreshGps();
    }

    private void requestMic() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startMic();
        } else if (prefs.getBoolean("askedMic", false) &&
                !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            new AlertDialog.Builder(this).setTitle("Allow microphone access")
                .setMessage("Enable microphone access for Field Meter in Android Settings.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Open settings", (dialog, which) ->
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null))))
                .show();
        } else {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MIC_PERMISSION);
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == MIC_PERMISSION && grants.length != 0) {
            prefs.edit().putBoolean("askedMic", true).apply();
            if (grants[0] == PackageManager.PERMISSION_GRANTED && mode == Mode.SOUND) {
                if (foreground) startMic(); else startAfterPermission = true;
            }
        } else if (request == GPS_PERMISSION && grants.length != 0 && mode == Mode.MOTION && !vibrationMode) {
            prefs.edit().putBoolean("askedGps", true).apply();
            if (hasPreciseLocation()) {
                startGpsIfViewing();
            } else if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Choose precise location for GPS speed.", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void startMic() {
        if (micActive) return;
        micActive = true;
        int generation = ++captureGeneration;
        refresh();
        audioWorker.execute(() -> capture(generation));
    }

    private void stopMic() {
        if (!micActive) return;
        micActive = false;
        ++captureGeneration;
        refresh();
    }

    private AudioRecord openMic() {
        AudioManager manager = getSystemService(AudioManager.class);
        boolean raw = "true".equals(manager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED));
        int[] sources = raw ? new int[]{MediaRecorder.AudioSource.UNPROCESSED, MediaRecorder.AudioSource.MIC}
            : new int[]{MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC};
        for (int source : sources) {
            for (int rate : new int[]{48000, 44100}) {
                int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                if (min <= 0) continue;
                AudioRecord recorder;
                try {
                    recorder = new AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, Math.max(min * 2, rate / 5 * 2));
                } catch (IllegalArgumentException ignored) {
                    continue;
                }
                if (recorder.getState() == AudioRecord.STATE_INITIALIZED) return recorder;
                recorder.release();
            }
        }
        throw new IllegalStateException("No usable microphone");
    }

    private void capture(int generation) {
        if (captureGeneration != generation) return;
        AudioRecord recorder = null;
        try {
            recorder = openMic();
            if (captureGeneration != generation) return;
            recorder.startRecording();
            if (recorder.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                throw new IllegalStateException("Microphone failed to start");
            }
            short[] buffer = new short[recorder.getSampleRate() / 10];
            while (captureGeneration == generation) {
                int count = recorder.read(buffer, 0, buffer.length, AudioRecord.READ_BLOCKING);
                if (count <= 0) throw new IllegalStateException("Microphone read failed");
                double sum = 0;
                double squares = 0;
                for (int i = 0; i < count; i++) {
                    double sample = buffer[i] / 32768.0;
                    sum += sample;
                    squares += sample * sample;
                }
                double mean = sum / count;
                double power = Math.max(1e-10, squares / count - mean * mean);
                runOnUiThread(() -> {
                    if (generation != captureGeneration) return;
                    current = (float) (10 * Math.log10(power));
                    peak = Float.isNaN(peak) ? current : Math.max(peak, current);
                    energy += power;
                    samples++;
                    history[historyAt] = current;
                    historyAt = (historyAt + 1) % history.length;
                    refresh();
                });
            }
        } catch (RuntimeException failure) {
            runOnUiThread(() -> {
                if (generation != captureGeneration) return;
                stopMic();
                Toast.makeText(this, "Microphone unavailable. Check permission and try again.",
                    Toast.LENGTH_LONG).show();
            });
        } finally {
            if (recorder != null) recorder.release();
        }
    }

    private void resetSound() {
        current = Float.NaN;
        peak = Float.NaN;
        samples = 0;
        energy = 0;
        historyAt = 0;
        Arrays.fill(history, Float.NaN);
    }

    private void calibrateSound() {
        if (Float.isNaN(current) || current <= FLOOR_DB + 1) {
            if (!Float.isNaN(offset)) {
                new AlertDialog.Builder(this).setTitle("Calibrate sound")
                    .setMessage("Measure a steady sound before setting a reference.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Reset calibration", (d, w) -> clearSoundCalibration())
                    .show();
                return;
            }
            Toast.makeText(this, "Measure a steady sound first.", Toast.LENGTH_SHORT).show();
            return;
        }
        float captured = current;
        EditText reference = new EditText(this);
        reference.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        reference.setHint("Reference level in dB SPL");
        reference.setSingleLine();
        LinearLayout inset = column();
        inset.setPadding(dp(22), 0, dp(22), 0);
        inset.addView(reference);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Calibrate sound")
            .setMessage("Use the reference meter’s reading for the same steady sound.")
            .setView(inset).setPositiveButton("Apply", null)
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Reset calibration", (d, w) -> clearSoundCalibration()).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                float db = Float.parseFloat(reference.getText().toString().trim().replace(',', '.'));
                if (Float.isNaN(db) || Float.isInfinite(db) || db < 0 || db > 160) throw new NumberFormatException();
                offset = db - captured;
                prefs.edit().putFloat("offset", offset).apply();
                refresh();
                dialog.dismiss();
            } catch (NumberFormatException invalid) {
                reference.setError("Enter a reading from 0 to 160");
            }
        }));
        dialog.show();
    }

    private void clearSoundCalibration() {
        offset = Float.NaN;
        prefs.edit().remove("offset").apply();
        refresh();
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (!foreground) return;
        if (mode == Mode.COMPASS && compassListening) {
            measureCompass(event);
        } else if (mode == Mode.MOTION && vibrationMode && vibrationListening && event.sensor == vibrationSensor) {
            measureVibration(event);
        } else if (mode == Mode.LEVEL && event.sensor == gravitySensor) {
            measureLevel(event);
        }
    }

    private void measureCompass(SensorEvent event) {
        if (event.sensor == gravitySensor) {
            System.arraycopy(event.values, 0, compassGravity, 0, 3);
            haveCompassGravity = true;
        } else if (event.sensor == magneticSensor) {
            System.arraycopy(event.values, 0, magnetic, 0, 3);
            haveMagnetic = true;
        }
        if (!haveCompassGravity || !haveMagnetic) return;
        heading = Float.NaN;
        if (SensorManager.getRotationMatrix(rotation, null, compassGravity, magnetic)) {
            float[] matrix = rotation;
            int screen = getWindowManager().getDefaultDisplay().getRotation();
            if (screen != Surface.ROTATION_0) {
                int[] x = {SensorManager.AXIS_X, SensorManager.AXIS_Y, SensorManager.AXIS_MINUS_X, SensorManager.AXIS_MINUS_Y};
                int[] y = {SensorManager.AXIS_Y, SensorManager.AXIS_MINUS_X, SensorManager.AXIS_MINUS_Y, SensorManager.AXIS_X};
                if (SensorManager.remapCoordinateSystem(rotation, x[screen], y[screen], screenRotation)) matrix = screenRotation;
            }
            float angle = (float) Math.toDegrees(SensorManager.getOrientation(matrix, orientation)[0]);
            heading = (angle + 360f) % 360f;
        }
        refreshSensorReading();
    }

    private void measureVibration(SensorEvent event) {
        float energy = 0;
        long previousSample = lastVibrationSample;
        lastVibrationSample = event.timestamp;
        if (vibrationSensor == accelerometer && previousSample == 0) {
            System.arraycopy(event.values, 0, vibrationGravity, 0, 3);
            return;
        }
        float seconds = Math.max(0, (event.timestamp - previousSample) / 1_000_000_000f);
        float mix = seconds / (.8f + seconds);
        for (int i = 0; i < 3; i++) {
            float axis = event.values[i];
            if (vibrationSensor == accelerometer) {
                vibrationGravity[i] += mix * (axis - vibrationGravity[i]);
                axis -= vibrationGravity[i];
            }
            energy += axis * axis;
        }
        vibration = (float) Math.sqrt(energy);
        vibrationPeak = Float.isNaN(vibrationPeak) ? vibration : Math.max(vibrationPeak, vibration);
        refreshSensorReading();
    }

    private void refreshSensorReading() {
        long now = SystemClock.uptimeMillis();
        if (now - lastSensorRefresh < 100) return;
        lastSensorRefresh = now;
        refresh();
    }

    private void measureLevel(SensorEvent event) {
        float mix = haveGravity ? .2f : 1f;
        for (int i = 0; i < gravity.length; i++) {
            gravity[i] += mix * (event.values[i] - gravity[i]);
        }
        haveGravity = true;
        float x = gravity[0], y = gravity[1], z = gravity[2];
        double magnitude = Math.sqrt(x * x + y * y + z * z);
        if (magnitude < 2) return;
        edgeMode = Math.abs(z) / magnitude < (edgeMode && haveLevel ? .78 : .65);
        haveLevel = true;
        if (edgeMode) {
            float bearing = (float) Math.toDegrees(Math.atan2(x, y));
            rawY = nearestEdge(bearing);
            angleX = 0;
            angleY = nearestEdge(rawY - zeroEdge);
        } else {
            rawX = (float) Math.toDegrees(Math.atan2(x, Math.hypot(y, z)));
            rawY = (float) Math.toDegrees(Math.atan2(y, Math.hypot(x, z)));
            angleX = rawX - zeroX;
            angleY = rawY - zeroY;
        }
        refresh();
    }

    private float nearestEdge(float bearing) {
        return bearing - 90 * Math.round(bearing / 90);
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {
        if (mode == Mode.COMPASS && sensor == magneticSensor) {
            magneticAccuracy = accuracy;
            refresh();
        }
    }

    private void zeroLevel() {
        if (!haveLevel) return;
        if (edgeMode) {
            zeroEdge = rawY;
            angleY = 0;
        } else {
            zeroX = rawX;
            zeroY = rawY;
            angleX = 0;
            angleY = 0;
        }
        saveZero();
    }

    private void clearZero() {
        zeroEdge = 0;
        zeroX = 0;
        zeroY = 0;
        angleX = edgeMode ? 0 : rawX;
        angleY = rawY;
        saveZero();
    }

    private void saveZero() {
        prefs.edit().putFloat("zeroEdge", zeroEdge).putFloat("zeroX", zeroX).putFloat("zeroY", zeroY).apply();
        refresh();
    }

    private final class InstrumentView extends View {
        private static final int LCD = 0xffd5d9cf;
        private static final int LCD_INK = 0xff171c16;
        private static final int LCD_GHOST = 0xffc8cec2;
        // Bits A through G run clockwise from the top, with the middle segment last.
        private final int[] digitSegments = {0x3f, 0x06, 0x5b, 0x4f, 0x66, 0x6d, 0x7d, 0x07, 0x7f, 0x6f};
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path segment = new Path();
        InstrumentView() { super(MainActivity.this); }

        @Override protected void onDraw(Canvas canvas) {
            float width = getWidth();
            float height = getHeight();
            switch (mode) {
                case SOUND: drawSound(canvas, width, height); break;
                case LEVEL: drawLevel(canvas, width, height); break;
                case MOTION:
                    if (vibrationMode) drawVibration(canvas, width, height); else drawMotion(canvas, width, height);
                    break;
                case COMPASS: drawCompass(canvas, width, height); break;
            }
        }

        private void dot(Canvas canvas, float x, float y, float radius, int color) {
            paint.setColor(color);
            canvas.drawCircle(x, y, radius, paint);
        }

        private void text(Canvas canvas, String text, float x, float y, int color, Paint.Align align) {
            paint.setColor(color);
            paint.setTypeface(mono);
            paint.setTextSize(dp(12));
            paint.setTextAlign(align);
            canvas.drawText(text, x, y, paint);
        }

        private float advance(char glyph) {
            if (glyph == '.') return .22f;
            if (glyph == '-' || glyph == '+') return .52f;
            if (glyph == '°') return .38f;
            return .72f;
        }

        private void watchDisplay(Canvas canvas, String value, float left, float top, float width,
                                  float height, String caption) {
            paint.setColor(LCD);
            canvas.drawRoundRect(left, top, left + width, top + height, dp(14), dp(14), paint);
            float total = 0;
            for (int i = 0; i < value.length(); i++) total += advance(value.charAt(i));
            float digitsHeight = height * (caption == null ? .71f : .61f);
            float scale = Math.min(digitsHeight, (width - dp(28)) / total);
            float x = left + (width - total * scale) / 2;
            float y = top + (digitsHeight - scale) / 2 + height * .13f;
            for (int i = 0; i < value.length(); i++) {
                char glyph = value.charAt(i);
                canvas.save();
                canvas.translate(x, y);
                canvas.scale(scale, scale);
                drawWatchGlyph(canvas, glyph);
                canvas.restore();
                x += advance(glyph) * scale;
            }
            if (caption != null) {
                text(canvas, caption, left + width / 2, top + height * .91f, LCD_INK, Paint.Align.CENTER);
            }
        }

        private void drawWatchGlyph(Canvas canvas, char glyph) {
            paint.setColor(LCD_INK);
            if (glyph == '.') {
                canvas.drawRect(.055f, .87f, .16f, .975f, paint);
            } else if (glyph == '-' || glyph == '+') {
                drawSegment(canvas, .04f, .50f, .41f, false, true);
                if (glyph == '+') drawSegment(canvas, .245f, .295f, .41f, true, true);
            } else if (glyph == '°') {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(.075f);
                canvas.drawCircle(.14f, .16f, .10f, paint);
                paint.setStyle(Paint.Style.FILL);
            } else {
                int mask = digitSegments[glyph - '0'];
                drawSegment(canvas, .09f, .048f, .43f, false, (mask & 0x01) != 0);
                drawSegment(canvas, .56f, .09f, .37f, true, (mask & 0x02) != 0);
                drawSegment(canvas, .56f, .54f, .37f, true, (mask & 0x04) != 0);
                drawSegment(canvas, .09f, .952f, .43f, false, (mask & 0x08) != 0);
                drawSegment(canvas, .049f, .54f, .37f, true, (mask & 0x10) != 0);
                drawSegment(canvas, .049f, .09f, .37f, true, (mask & 0x20) != 0);
                drawSegment(canvas, .09f, .50f, .43f, false, (mask & 0x40) != 0);
            }
        }

        private void drawSegment(Canvas canvas, float x, float y, float length, boolean vertical, boolean lit) {
            float bevel = .044f;
            segment.rewind();
            segment.moveTo(0, 0);
            segment.lineTo(bevel, -bevel);
            segment.lineTo(length - bevel, -bevel);
            segment.lineTo(length, 0);
            segment.lineTo(length - bevel, bevel);
            segment.lineTo(bevel, bevel);
            segment.close();
            paint.setColor(lit ? LCD_INK : LCD_GHOST);
            canvas.save();
            canvas.translate(x, y);
            if (vertical) canvas.rotate(90);
            canvas.drawPath(segment, paint);
            canvas.restore();
        }
        private void drawSound(Canvas canvas, float w, float h) {
            String value = Float.isNaN(current) ? "--.-" :
                String.format(Locale.US, "%.1f", soundPressureLevel(current));
            watchDisplay(canvas, value, dp(3), h * .035f, w - dp(6), h * .45f, "EST. " + SOUND_UNITS);
            float left = dp(30), right = w - dp(4);
            float top = h * .56f, base = h * .86f;
            text(canvas, "120", dp(22), top + dp(4), MUTED, Paint.Align.RIGHT);
            text(canvas, "60", dp(22), (top + base) / 2 + dp(4), MUTED, Paint.Align.RIGHT);
            text(canvas, "0", dp(22), base + dp(4), MUTED, Paint.Align.RIGHT);
            for (int r = 0; r <= 6; r++) {
                for (int c = 0; c < 40; c++) {
                    float x = left + c * (right - left) / 39;
                    float y = top + r * (base - top) / 6;
                    dot(canvas, x, y, dp(1), LINE);
                }
            }
            float spacing = (right - left) / 39;
            paint.setStrokeWidth(Math.min(dp(4), spacing * .64f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            for (int i = 0; i < history.length; i++) {
                float db = history[(historyAt + i) % history.length];
                if (Float.isNaN(db)) continue;
                float x = left + i * spacing;
                float fraction = Math.max(0, Math.min(1, soundPressureLevel(db) / 120f));
                paint.setColor(i >= 38 ? RED : WHITE);
                canvas.drawLine(x, base, x, base - Math.max(dp(1), fraction * (base - top)), paint);
            }
            paint.setStrokeCap(Paint.Cap.BUTT);
            text(canvas, "4 s ago", left, h * .97f, MUTED, Paint.Align.LEFT);
            text(canvas, "Now", right, h * .97f, MUTED, Paint.Align.RIGHT);
        }

        private void drawCompass(Canvas canvas, float w, float h) {
            boolean live = !Float.isNaN(heading);
            float x = w / 2, y = h * .33f, radius = Math.min(w * .32f, h * .25f);
            float angle = live ? heading : 0;
            for (int i = 0; i < 60; i++) {
                double radians = Math.toRadians(i * 6 - angle);
                float tickX = x + (float) Math.sin(radians) * radius;
                float tickY = y - (float) Math.cos(radians) * radius;
                dot(canvas, tickX, tickY, dp(i == 0 ? 4 : i % 5 == 0 ? 3 : 1.5f),
                    i == 0 && live ? RED : i % 5 == 0 ? MUTED : LINE);
            }
            for (int i = 0; i < 4; i++) {
                double radians = Math.toRadians(i * 90 - angle);
                float labelRadius = radius * .67f;
                text(canvas, CARDINALS[i * 2], x + (float) Math.sin(radians) * labelRadius,
                    y - (float) Math.cos(radians) * labelRadius + dp(4),
                    i == 0 && live ? RED : WHITE, Paint.Align.CENTER);
            }
            dot(canvas, x, y - radius - dp(9), dp(2), WHITE);
            String value = live ? String.format(Locale.US, "%03d°", Math.round(heading) % 360) : "---°";
            watchDisplay(canvas, value, w * .08f, h * .65f, w * .84f, h * .34f,
                live ? "MAGNETIC  " + cardinal() : "MAGNETIC HEADING");
        }

        private void drawVibration(Canvas canvas, float w, float h) {
            boolean live = !Float.isNaN(vibration);
            String value = live ? String.format(Locale.US, "%.2f", vibration) : "--.--";
            watchDisplay(canvas, value, dp(3), h * .035f, w - dp(6), h * .45f, ACCEL_UNITS);
            float left = dp(9), right = w - left;
            int lit = live ? Math.round(Math.min(20, vibration)) : 0;
            for (int i = 0; i <= 20; i++) {
                dot(canvas, left + i * (right - left) / 20, h * .67f, dp(3),
                    live && i <= lit ? (i >= 15 ? RED : WHITE) : LINE);
            }
            text(canvas, "0", left, h * .85f, MUTED, Paint.Align.LEFT);
            text(canvas, "20 " + ACCEL_UNITS, right, h * .85f, MUTED, Paint.Align.RIGHT);
        }

        private void drawMotion(Canvas canvas, float w, float h) {
            float acceleration = motion.acceleration();
            boolean hasReading = !Float.isNaN(acceleration);
            String value = Float.isNaN(displayedSpeed) ? "--.-" : String.format(Locale.US, "%.1f", displayedSpeed * 3.6f);
            watchDisplay(canvas, value, dp(3), h * .035f, w - dp(6), h * .45f, "km/h");
            float left = dp(9), right = w - left;
            int lastLit = hasReading ? Math.round(Math.max(-1f, Math.min(1f, acceleration / 8f)) * 12) : 0;
            for (int tick = -12; tick <= 12; tick++) {
                float x = left + (tick + 12) * (right - left) / 24;
                boolean lit = hasReading && tick >= Math.min(0, lastLit) && tick <= Math.max(0, lastLit);
                dot(canvas, x, h * .67f, dp(tick == 0 ? 4 : 3), lit ? (tick < 0 ? RED : WHITE) : LINE);
            }
            text(canvas, "Slowing down", left, h * .85f, MUTED, Paint.Align.LEFT);
            text(canvas, "Speeding up", right, h * .85f, MUTED, Paint.Align.RIGHT);
        }

        private void drawLevel(Canvas canvas, float w, float h) {
            float x = w * .5f, y = h * .34f;
            float radius = Math.min(w * .35f, h * .28f);
            int lights = edgeMode ? 1 : 2;
            for (int row = -5; row <= 5; row++) {
                for (int col = -8; col <= 8; col++) {
                    if (edgeMode ? Math.abs(row) > lights : row * row + col * col > 32) continue;
                    int tone = (row == 0 || col == 0) ? 0xff646464 : LINE;
                    dot(canvas, x + col * radius / 8, y + row * radius / 5, dp(1.5f), tone);
                }
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(0xff747474);
            if (edgeMode) {
                canvas.drawRoundRect(x - radius * 1.25f, y - radius * .42f, x + radius * 1.25f,
                    y + radius * .42f, dp(22), dp(22), paint);
            } else {
                canvas.drawCircle(x, y, radius, paint);
            }
            canvas.drawCircle(x, y, dp(15), paint);
            paint.setStyle(Paint.Style.FILL);
            float bx = edgeMode ? angleY : angleX;
            float by = edgeMode ? 0 : -angleY;
            float tilt = (float) Math.hypot(bx, by);
            if (haveLevel) {
                float factor = (radius - dp(15)) / Math.max(20, tilt);
                dot(canvas, x + bx * factor, y + by * factor, dp(10), tilt <= .5f ? RED : WHITE);
            }
            String value = !haveLevel ? "--.-°" : String.format(Locale.US, "%.1f°", tilt);
            watchDisplay(canvas, value, w * .15f, h * .69f, w * .70f, h * .29f, null);
        }
    }
}
