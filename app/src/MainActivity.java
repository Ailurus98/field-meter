package app.fieldmeter.tools;

import android.Manifest;
import android.content.res.Configuration;
import android.location.GnssStatus;
import java.io.*;
import java.nio.charset.StandardCharsets;
import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Drawable;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity implements SensorEventListener {
    private int BLACK = 0xff000000, LINE = 0xff383838;
    private int WHITE = 0xfff5f4ee, MUTED = 0xffb8b8b3;
    private int primary;
    private static final float FLOOR_DB = -100f;
    // Generic estimate until the user calibrates with a reference meter.
    private static final float DEFAULT_SPL_OFFSET = 100f;
    private String SOUND_UNITS = "dB SPL";
    private static final int MIC_PERMISSION = 10;
    private static final int GPS_PERMISSION = 11;
    private static final String ACCEL_UNITS = "m/s²";
    enum Mode {
        HOME, SOUND, LEVEL, MOTION, COMPASS, LIGHT, FIELD, ANGLE, SATELLITES, SENSORS, LOG;

        boolean allowsHaptics(boolean micActive, boolean vibrationMode) {
            // The motor can disturb the microphone, motion sensors and magnetometer.
            if (micActive || vibrationMode) return false;
            return this != LEVEL && this != ANGLE && this != COMPASS && this != FIELD;
        }
    }
    private static final String[] CARDINALS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
    private final ExecutorService audioWorker = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final GpsAcceleration motion = new GpsAcceleration();
    private final Runnable expireGpsFix = () -> {
        clearGpsFix();
        refreshGps();
    };
    private final Typeface uiFont = Typeface.create("sans-serif", Typeface.NORMAL);
    private final float[] history = new float[40];
    private final float[] gravity = new float[3];
    private LinearLayout root, body;
    private TextView status, metricOne, metricTwo, note, mainButton, auxButton;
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
        Records.open(this);
        prefs = getSharedPreferences("meter", MODE_PRIVATE);
        offset = prefs.getFloat("offset", Float.NaN);
        zeroX = prefs.getFloat("zeroX", 0);
        zeroY = prefs.getFloat("zeroY", 0);
        zeroEdge = prefs.getFloat("zeroEdge", 0);
        mode = state == null ? Mode.HOME : Mode.valueOf(state.getString("mode",
            state.getBoolean("level") ? Mode.LEVEL.name() : Mode.SOUND.name()));
        vibrationMode = state != null && state.getBoolean("vibration");
        altitudeView = state != null && state.getBoolean("altitude");
        spectrum = state != null && state.getBoolean("spectrum");
        gForce = state != null && state.getBoolean("gForce");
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

        haptics = prefs.getBoolean("haptics", true);
        light = prefs.getBoolean("light", false);
        awake = prefs.getBoolean("awake", false);
        speedUnit = prefs.getInt("unit", 0);
        darkDigits = prefs.getBoolean("contrast", false);
        findLightSensors();
        applyTheme();
        if (state == null) readShortcut(getIntent());
        scroll = new ScrollView(this);
        scroll.setOnScrollChangeListener((v,x,y,oldX,oldY) -> Glass.scroll(scroll));
        scroll.setFillViewport(true);
        viewport = column();
        viewport.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets safe = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            }
            return insets;
        });
        setContentView(viewport);
        viewport.requestApplyInsets();

        showMode();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putString("mode", mode.name());
        out.putBoolean("vibration", vibrationMode);
        out.putBoolean("altitude", altitudeView);
        out.putBoolean("spectrum", spectrum);
        out.putBoolean("gForce", gForce);
        out.putBoolean("gpsManuallyPaused", gpsManuallyPaused);
        super.onSaveInstanceState(out);
    }

    @Override protected void onResume() {
        super.onResume();
        foreground = true;
        if (startAfterPermission && mode == Mode.SOUND) startMic();
        startAfterPermission = false;
        startGpsIfViewing();
        if (TripService.running) startGps();
        if (pendingBackground) {
            pendingBackground = false;
            toggleBackground();
        }
        watchSensors();
        if (usesGps()) refresh();
    }

    @Override protected void onPause() {
        foreground = false;
        stopMic();
        detachGps();
        stopSensors();
        refresh();
        Records.flush();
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

    private TextView label(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(Math.max(13, size));
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        view.setTypeface(uiFont);
        return view;
    }

    private GradientDrawable shape(int color, int radius, int stroke) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        if (stroke != 0) bg.setStroke(dp(1), stroke);
        return bg;
    }

    private Glass backdrop;

    private void applyGlass() {
        if (backdrop == null || !backdrop.matches(light, primary)) {
            backdrop = new Glass(viewport, light, primary);
            viewport.setBackground(backdrop);
        }
        backdrop.setQuiet(settingsOpen || mode != Mode.HOME);
    }

    private Drawable glass(int radius) {
        return backdrop.pane(radius, false);
    }

    private void enter(View view) {
        view.setAlpha(0f);
        view.setTranslationY(dp(10));
        view.setScaleX(.985f);
        view.setScaleY(.985f);
        view.animate().alpha(1).translationY(0).scaleX(1).scaleY(1).setDuration(260)
            .setInterpolator(new android.view.animation.PathInterpolator(.2f, 0, 0, 1)).start();
    }

    private void gap(LinearLayout parent, int amount) {
        parent.addView(new Space(this), new LinearLayout.LayoutParams(1, dp(amount)));
    }

    // Check after the action. It may have started a sensitive meter, stopped it,
    // or rebuilt the screen. Settings and dialogs can leave that meter running.
    private void feedback(Haptic cue) {
        if (cue == Haptic.NONE || !foreground || !haptics || !mode.allowsHaptics(micActive, vibrationMode)) return;
        viewport.performHapticFeedback(cue.effect(Build.VERSION.SDK_INT));
    }

    private interface ControlAction {
        Haptic run();
    }

    private ControlAction tap(Runnable action) {
        return () -> {
            action.run();
            return Haptic.TAP;
        };
    }

    private TextView button(String name, Runnable action) {
        return button(name, tap(action));
    }

    private TextView button(String name, ControlAction action) {
        TextView view = new Button(this);
        view.setAllCaps(false);
        view.setText(name);
        view.setTextSize(15);
        view.setLetterSpacing(0);
        view.setMinWidth(0);
        view.setTypeface(uiFont);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(7), dp(4), dp(7), dp(4));
        pressMotion(view);
        view.setOnClickListener(v -> feedback(action.run()));
        styleButton(view, false);
        return view;
    }

    private void pressMotion(View view) {
        android.animation.StateListAnimator motion = new android.animation.StateListAnimator();
        for (boolean pressed : new boolean[]{true, false}) {
            float scale = pressed ? .981f : 1f;
            android.animation.ObjectAnimator animation = android.animation.ObjectAnimator.ofPropertyValuesHolder(view,
                    android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, scale),
                    android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, scale))
                    .setDuration(pressed ? 100 : 320);
            animation.setInterpolator(pressed ? new android.view.animation.DecelerateInterpolator()
                : new android.view.animation.OvershootInterpolator(1.45f));
            motion.addState(pressed ? new int[]{android.R.attr.state_pressed} : new int[0], animation);
        }
        view.setStateListAnimator(motion);
    }

    private void styleButton(TextView view, boolean selected) {
        view.setTextColor(selected ? BLACK : WHITE);
        view.setBackground(backdrop.pane(26, selected));
    }

    private void addPair(LinearLayout row, View left, View right, int height) {
        LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, height, 1);
        a.rightMargin = dp(12);
        row.addView(left, a);
        row.addView(right, new LinearLayout.LayoutParams(0, height, 1));
    }

    private void selectMode(Mode selected) {
        if (selected == mode) return;
        if (selected == Mode.LOG) preferredRecord = currentMetric();
        stopMic();
        stopSensors();
        focusMode = false;
        spectrum = selected == Mode.SOUND && vibrationMode;
        vibrationMode = false;
        altitudeView = selected == Mode.SATELLITES && (mode == Mode.LEVEL || mode == Mode.ANGLE);
        gForce = savedTab = false;
        mode = selected;
        showMode();
        watchSensors();
        startGpsOnEntry();
    }

    private TextView tab(String title, boolean selected, Runnable run) {
        TextView view = button(title, () -> {
            run.run();
            return selected ? Haptic.NONE : Haptic.SELECT;
        });
        styleButton(view, selected);
        view.setSelected(selected);
        return view;
    }

    private void soundTab(boolean showSpectrum) {
        if (vibrationMode) {
            stopSensors();
            mode = Mode.SOUND;
            vibrationMode = gForce = false;
        } else if (spectrum == showSpectrum) return;
        spectrum = showSpectrum;
        showMode();
    }

    private void accelerationTab(boolean inG) {
        if (vibrationMode && gForce == inG) return;
        stopMic();
        stopSensors();
        mode = Mode.MOTION;
        spectrum = false;
        vibrationMode = true;
        gForce = inG;
        showMode();
        if (!vibrationListening) watchSensors();
    }

    private void speedTab() {
        if (mode == Mode.MOTION && !vibrationMode) return;
        stopSensors();
        mode = Mode.MOTION;
        vibrationMode = gForce = false;
        showMode();
        startGpsIfViewing();
    }

    private void instrumentTabs() {
        LinearLayout choices = row();
        if (mode == Mode.LIGHT) {
            addPair(choices, lightTab(frontLabel, frontLight), lightTab("Back", backLight), dp(48));
        } else if (mode == Mode.LEVEL || mode == Mode.ANGLE || altitudeView) {
            choices.addView(tab("Level", mode == Mode.LEVEL, () -> selectMode(Mode.LEVEL)), new LinearLayout.LayoutParams(0,dp(48),1));
            choices.addView(new Space(this),dp(6),1);
            choices.addView(tab("Angle", mode == Mode.ANGLE, () -> selectMode(Mode.ANGLE)), new LinearLayout.LayoutParams(0,dp(48),1));
            choices.addView(new Space(this),dp(6),1);
            choices.addView(tab("Altitude", altitudeView, () -> selectMode(Mode.SATELLITES)), new LinearLayout.LayoutParams(0,dp(48),1.2f));
        } else if (mode == Mode.SATELLITES || (mode == Mode.MOTION && (!vibrationMode || gForce))) {
            boolean advanced = gForce || mode == Mode.SATELLITES;
            addPair(choices, tab("Speed", !advanced, this::speedTab),
                tab("Advanced", advanced, () -> { if (!advanced) accelerationTab(true); }), dp(48));
            body.addView(choices);
            gap(body,10);
            if (!advanced) return;
            choices = row();
            addPair(choices, tab("G-force", gForce, () -> accelerationTab(true)),
                tab("Satellites", !gForce, () -> selectMode(Mode.SATELLITES)), dp(48));
        } else if (mode == Mode.SOUND || vibrationMode) {
            addPair(choices, tab("Sound", !spectrum && !vibrationMode, () -> soundTab(false)),
                tab("Advanced", spectrum || vibrationMode, () -> {
                    if (!vibrationMode) soundTab(true);
                }), dp(48));
            body.addView(choices);
            gap(body, 10);
            if (!spectrum && !vibrationMode) return;
            choices = row();
            addPair(choices, tab("Spectrum", spectrum, () -> soundTab(true)),
                tab("Vibration", vibrationMode, () -> accelerationTab(false)), dp(48));
        } else return;
        body.addView(choices);
        gap(body, 14);
    }

    private void startGpsOnEntry() {
        if (!usesGps()) return;
        gpsManuallyPaused = false;
        startGpsIfViewing();
    }

    private void startGpsIfViewing() {
        if (usesGps() && !gpsManuallyPaused) startGps();
    }

    private void stopSensors() {
        sensors.unregisterListener(this);
        extra = Float.NaN;
        haveAngle = false;
        vibrationCount = 0;
        dominantVibration = Float.NaN;
        Arrays.fill(wave,0);
        haveGravity = haveLevel = haveCompassGravity = haveMagnetic = false;
        heading = vibration = Float.NaN;
        compassListening = vibrationListening = false;
        lastVibrationSample = lastSensorRefresh = 0;
        magneticAccuracy = SensorManager.SENSOR_STATUS_ACCURACY_HIGH;
    }

    private void watchSensors() {
        if (!foreground) return;
        if (mode == Mode.LIGHT || mode == Mode.FIELD || mode == Mode.ANGLE) {
            Sensor input = mode == Mode.LIGHT ? lightSensor : mode == Mode.FIELD ? magneticSensor : gravitySensor;
            available = input != null && sensors.registerListener(this, input, SensorManager.SENSOR_DELAY_GAME);
            refresh();
        } else if (mode == Mode.LEVEL && gravitySensor != null) {
            if (!sensors.registerListener(this, gravitySensor, SensorManager.SENSOR_DELAY_GAME)) {
                gravitySensor = null;
                refresh();
            }
        } else if (mode == Mode.COMPASS) {
            compassListening = gravitySensor != null && magneticSensor != null
                && sensors.registerListener(this, gravitySensor, SensorManager.SENSOR_DELAY_GAME)
                && sensors.registerListener(this, magneticSensor, SensorManager.SENSOR_DELAY_GAME);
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
        buildHeader();
        if (mode == Mode.HOME || mode == Mode.LOG || mode == Mode.SENSORS) {
            showDirectory();
            return;
        }
        if (!focusMode) instrumentTabs();

        LinearLayout panel = column();
        panel.setPadding(dp(16), dp(16), dp(16), dp(12));
        panel.setBackground(glass(27));
        status = label("", 12, MUTED);
        panel.addView(status);
        gap(panel, 8);
        instrument = new InstrumentView();
        int height = Math.max(210, Math.min(310, getResources().getConfiguration().screenHeightDp - 370));
        boolean liveGraph = mode == Mode.FIELD || mode == Mode.LIGHT || gForce;
        if (mode == Mode.COMPASS && !landscape())
            height = Math.min(420, getResources().getConfiguration().screenWidthDp - 48);
        if (liveGraph) height = gForce ? 210 : 180;
        panel.addView(instrument, focusMode ? new LinearLayout.LayoutParams(-1, 0, 1)
            : new LinearLayout.LayoutParams(-1, dp(height)));
        if (liveGraph) addLiveGraph(panel);
        if (focusMode) {
            body.addView(panel, new LinearLayout.LayoutParams(-1, -1));
            // Keep the normal controls off the view hierarchy while sensor callbacks update them.
            body = column();
        } else if (landscape()) {
            LinearLayout split = row();
            body.addView(split);
            split.addView(panel, new LinearLayout.LayoutParams(0, -2, 1.2f));
            body = column();
            LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(0, -2, 1);
            right.leftMargin = dp(14);
            split.addView(body, right);
        } else body.addView(panel);
        gap(body, 16);
        details = label("", 13, WHITE);
        if (mode == Mode.LIGHT || mode == Mode.FIELD || mode == Mode.ANGLE || mode == Mode.SATELLITES) {
            body.addView(details);
            if (mode == Mode.ANGLE) action("Set reference", () -> { if (haveAngle) { reference = angle; extra = 0; } refresh(); });
            if (mode == Mode.SATELLITES) {
                mainButton = button("", this::toggleGps);
                body.addView(mainButton, new LinearLayout.LayoutParams(-1, dp(48)));
            }
            addNote();
            refresh();
            return;
        }
        if (mode == Mode.COMPASS) {
            LinearLayout north = row();
            addPair(north, tab("Magnetic north", !trueNorth, () -> chooseNorth(false)),
                tab("True north", trueNorth, () -> chooseNorth(true)), dp(50));
            body.addView(north);
            gap(body, 14);
            LinearLayout readings = row();
            metricOne = label("", 19, WHITE);
            metricTwo = label("", 19, WHITE);
            addPair(readings, metricCard(metricOne, "FIELD"), metricCard(metricTwo, "ACCURACY"), -2);
            body.addView(readings);
            gap(body, 10);
            if (trueNorth) body.addView(details);
            addNote();
            refresh();
            return;
        }
        if (mode == Mode.MOTION && vibrationMode) {
            metricTwo = label("", 14, WHITE);
            body.addView(metricCard(metricTwo, "PEAK MAGNITUDE"));
            gap(body, 20);
            auxButton = button("Reset peak", this::handleAuxAction);
            body.addView(auxButton, new LinearLayout.LayoutParams(-1, dp(49)));
            gap(body, 12);
            body.addView(details);
            action("Display gain ×" + gain, () -> { gain = gain == 10 ? 1 : gain == 1 ? 5 : 10; showMode(); });
            addNote();
            refresh();
            return;
        }

        LinearLayout metrics = row();
        metricOne = label("", 14, WHITE);
        metricTwo = label("", 14, WHITE);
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
        gap(body, 20);
        LinearLayout actions = row();
        mainButton = button("", this::handleMainAction);
        auxButton = button("", this::handleAuxAction);
        styleButton(mainButton, true);
        addPair(actions, mainButton, auxButton, dp(49));
        body.addView(actions);
        gap(body, 12);
        if (mode == Mode.SOUND) {
            TextView reset = button("Reset readings", () -> {
                resetSound();
                refresh();
                return Haptic.CONFIRM;
            });
            body.addView(reset, new LinearLayout.LayoutParams(-1, dp(46)));
            gap(body, 9);
        }
        body.addView(details);
        if (mode == Mode.SOUND) {
            action(weighted ? "Weighting · A" : "Weighting · flat", () -> {
                stopMic();
                weighted = !weighted;
                SOUND_UNITS = weighted ? "dBA" : "dB SPL";
                resetSound();
                showMode();
                return weighted ? Haptic.ON : Haptic.OFF;
            });
            action("Duration · " + (duration == 0 ? "continuous" : duration + " s"), () -> {
                duration = duration == 0 ? 10 : duration == 10 ? 30 : duration == 30 ? 60 : 0;
                scheduleStop();
                showMode();
                return Haptic.SELECT;
            });
        } else if (mode == Mode.MOTION) {
            action("Units · " + units[speedUnit], () -> {
                speedUnit = (speedUnit + 1) % units.length;
                prefs.edit().putInt("unit", speedUnit).apply();
                showMode();
                return Haptic.SELECT;
            });
            action("Reset trip", () -> { trip = new Trip(); refresh(); return Haptic.CONFIRM; });
            backgroundButton = button("", this::toggleBackground);
            gap(body, 12);
            body.addView(backgroundButton, new LinearLayout.LayoutParams(-1, dp(49)));
        }
        addNote();
        refresh();
    }

    private void addNote() {
        note = label("", 12, MUTED);
        note.setPadding(dp(2), dp(6), dp(2), dp(6));
        note.setLineSpacing(dp(2), 1);
        body.addView(note);
    }

    private Haptic toggleGps() {
        gpsManuallyPaused = gpsActive;
        if (gpsActive) {
            stopGps();
            return Haptic.OFF;
        }
        requestGps();
        return gpsActive ? Haptic.ON : Haptic.TAP;
    }

    private Haptic handleMainAction() {
        switch (mode) {
            case SOUND:
                if (micActive) {
                    stopMic();
                    return Haptic.OFF;
                }
                requestMic();
                return Haptic.NONE;
            case LEVEL:
                zeroLevel();
                return Haptic.NONE;
            case MOTION:
                return toggleGps();
            default:
                return Haptic.NONE;
        }
    }

    private Haptic handleAuxAction() {
        switch (mode) {
            case SOUND:
                return calibrateSound();
            case LEVEL:
                clearZero();
                return Haptic.NONE;
            case MOTION:
                if (vibrationMode) vibrationPeak = Float.NaN; else motion.resetPeak();
                refresh();
                return Haptic.CONFIRM;
            default:
                return Haptic.NONE;
        }
    }

    private LinearLayout metricCard(TextView value, String caption) {
        LinearLayout card = column();
        card.setPadding(dp(13), dp(12), dp(13), dp(12));
        card.setBackground(glass(17));
        card.addView(label(caption, 10, MUTED));
        gap(card, 7);
        card.addView(value);
        return card;
    }

    private void setText(TextView view, String next) {
        if (!next.contentEquals(view.getText())) view.setText(next);
    }

    private void refresh() {
        if (status == null) return;
        if (mode == Mode.LIGHT || mode == Mode.FIELD || mode == Mode.ANGLE || mode == Mode.SATELLITES) {
            refreshExtra();
            instrument.invalidate();
            return;
        }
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
            status.setTextColor(leveled ? primary : MUTED);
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
            status.setTextColor(micActive ? primary : MUTED);
            setText(metricOne, samples == 0 ? "—" : reading((float) (10 * Math.log10(energy / samples))) + " " + SOUND_UNITS);
            setText(metricTwo, Float.isNaN(peak) ? "—" : reading(peak) + " " + SOUND_UNITS);
            setText(mainButton, micActive ? "Pause meter" : "Start meter");
            setText(auxButton, "Calibrate");
            setText(note, Float.isNaN(offset)
                ? "Estimated dB SPL using a generic microphone setting. Calibrate against a reference sound meter for your phone."
                : "Estimated dB SPL using your reference calibration.");
            instrument.setContentDescription(Float.isNaN(current) ? "No sound reading" : reading(current) + " " + SOUND_UNITS);
        }
        updateDetails();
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

    private void chooseNorth(boolean useTrue) {
        if (trueNorth != useTrue) {
            trueNorth = useTrue;
            heading = Float.NaN;
            showMode();
        }
        if (useTrue && position == null) {
            gpsManuallyPaused = false;
            requestGps();
        }
    }

    private void refreshCompass() {
        boolean hasHeading = !Float.isNaN(heading);
        setText(status, !foreground ? "COMPASS PAUSED" : !compassListening ? "COMPASS UNAVAILABLE"
            : magneticAccuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW ? "CHECK MAGNETIC ACCURACY"
            : hasHeading ? "●  COMPASS LIVE" : "READING SENSORS");
        status.setTextColor(hasHeading ? primary : MUTED);
        setText(metricOne, haveMagnetic ? format("%.1f µT", magnitude(magnetic)) : "—");
        setText(metricTwo, !haveMagnetic ? "—" : magneticAccuracy >= SensorManager.SENSOR_STATUS_ACCURACY_HIGH
            ? "High" : magneticAccuracy == SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM ? "Medium"
            : magneticAccuracy == SensorManager.SENSOR_STATUS_ACCURACY_LOW ? "Low" : "Unreliable");
        setText(note, haveMagnetic && magneticAccuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW
            ? "Move away from magnets and trace a figure eight with your phone to recalibrate."
            : "Hold your phone flat. The top marker shows where you’re facing.");
        instrument.setContentDescription(hasHeading
            ? northLabel() + " heading " + Math.round(heading) % 360 + " degrees " + cardinal()
            : "No compass heading");
    }

    private String cardinal() {
        return CARDINALS[Math.round(heading / 45f) % CARDINALS.length];
    }

    private void refreshVibration() {
        boolean hasReading = !Float.isNaN(vibration);
        setText(status, !foreground ? "VIBRATION PAUSED" : !vibrationListening ? "MOTION SENSOR UNAVAILABLE"
            : hasReading ? (gForce ? "●  G-FORCE LIVE" : "●  VIBRATION LIVE") : "READING SENSOR");
        status.setTextColor(hasReading ? primary : MUTED);
        setText(metricTwo, Float.isNaN(vibrationPeak) ? "—"
            : gForce ? format("%.3f g", vibrationPeak / 9.80665) : format("%.2f %s", vibrationPeak, ACCEL_UNITS));
        setText(note, "Shows acceleration across all three axes with gravity removed. Place the phone on a surface to measure its vibration.");
        instrument.setContentDescription(hasReading
            ? String.format(Locale.getDefault(), "Vibration %.2f meters per second squared", vibration)
            : "No vibration reading");
    }

    private void refreshMotion() {
        setText(backgroundButton, TripService.running ? "Stop background GPS" : "Continue GPS in background");
        float acceleration = motion.acceleration();
        boolean hasSpeed = !Float.isNaN(displayedSpeed);
        boolean hasAcceleration = !Float.isNaN(acceleration);
        boolean gpsEnabled = isGpsEnabled();
        setText(status, !gpsAvailable ? "GPS UNAVAILABLE" : !gpsEnabled ? "GPS DISABLED"
            : !gpsActive ? "○  GPS METER OFF" : !hasSpeed ? "SEARCHING FOR GPS"
            : !speedFromGps ? "●  LOCATION ESTIMATE" : preliminarySpeed ? "●  GPS  /  LOW ACCURACY" : "●  GPS LIVE");
        status.setTextColor(gpsActive && hasSpeed ? primary : MUTED);
        setText(metricOne, hasAcceleration ? accelerationText(acceleration, Locale.getDefault()) + " " + ACCEL_UNITS : "—");
        setText(metricTwo, Float.isNaN(motion.peak()) ? "—"
            : String.format(Locale.getDefault(), "%.1f %s", motion.peak(), ACCEL_UNITS));
        setText(mainButton, gpsActive ? "Pause GPS" : gpsAvailable && !gpsEnabled ? "Enable location" : "Start GPS");
        mainButton.setEnabled(gpsAvailable);
        mainButton.setAlpha(gpsAvailable ? 1 : .5f);
        setText(auxButton, "Reset peak");
        setText(note, "GPS keeps running while you use other tools in Field Meter. Tap Pause GPS to stop it.");
        instrument.setContentDescription(hasSpeed
            ? String.format(Locale.getDefault(), "Speed %.1f %s", displayedSpeed * factors[speedUnit], units[speedUnit])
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
            prompt("Allow precise location", "Enable precise location for GPS readings and true north.", "Open settings", () ->
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null))));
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
            if (Build.VERSION.SDK_INT >= 24) listenSatellites();
        } catch (SecurityException | IllegalArgumentException unavailable) {
            notice("GPS unavailable. Check location settings and try again.");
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
        stopService(new Intent(this,TripService.class));
        detachGps();
    }

    private void detachGps() {
        if (!gpsActive) return;
        gpsActive = false;
        locations.removeUpdates(gpsListener);
        if (Build.VERSION.SDK_INT >= 24 && satelliteCallback != null) {
            locations.unregisterGnssStatusCallback(satelliteCallback);
            satelliteCallback = null;
        }
        if (!TripService.running) trip.breakSeries();
        position = null;
        handler.removeCallbacks(expirePosition);
        satellites = "";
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
        if (usesGps()) refresh();
    }

    private final Runnable expirePosition = () -> {
        position = null;
        refreshGps();
    };

    private void receiveGpsFix(Location fix) {
        if (!gpsActive || !foreground || fix == null) return;
        if (Math.abs(SystemClock.elapsedRealtimeNanos() - fix.getElapsedRealtimeNanos()) < 4000000000L
                && (position == null || position.getElapsedRealtimeNanos() < fix.getElapsedRealtimeNanos())) {
            position = fix;
            if (fix.hasAltitude()) Records.add(Metric.ALTITUDE, fix.getAltitude());
            if (fix.hasAccuracy()) Records.add(Metric.ACCURACY, fix.getAccuracy());
            handler.removeCallbacks(expirePosition);
            handler.postDelayed(expirePosition, Math.max(1L, 4000L -
                (SystemClock.elapsedRealtimeNanos()-fix.getElapsedRealtimeNanos())/1000000L));
            if (!fix.hasSpeed()) refreshGps();
        }
        if (!fix.hasSpeed()) return;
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
            if (motion.accept(fixTime, speed) && !TripService.running) {
                trip.add(fixTime, speed);
                Records.trip(trip, motion.acceleration());
            }
        } else {
            motion.clearFix();
            if (!TripService.running) trip.breakSeries();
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
            prompt("Allow microphone access", "Enable microphone access for Field Meter in Android Settings.", "Open settings", () ->
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null))));
        } else {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MIC_PERMISSION);
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == 81 && grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) {
            if (foreground) toggleBackground(); else pendingBackground = true;
        }
        if (request == MIC_PERMISSION && grants.length != 0) {
            prefs.edit().putBoolean("askedMic", true).apply();
            if (grants[0] == PackageManager.PERMISSION_GRANTED && mode == Mode.SOUND) {
                if (foreground) startMic(); else startAfterPermission = true;
            }
        } else if (request == GPS_PERMISSION && grants.length != 0 && usesGps()) {
            prefs.edit().putBoolean("askedGps", true).apply();
            if (hasPreciseLocation()) {
                startGpsIfViewing();
            } else if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                notice("Choose precise location for GPS speed.");
            }
        }
    }

    private void startMic() {
        if (micActive) return;
        micActive = true;
        scheduleStop();
        int generation = ++captureGeneration;
        refresh();
        audioWorker.execute(() -> capture(generation));
    }

    private void stopMic() {
        if (!micActive) return;
        micActive = false;
        handler.removeCallbacks(stopTimer);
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
            int sampleRate = recorder.getSampleRate();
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
                Spectrum frame = Spectrum.analyze(buffer, count, sampleRate);
                runOnUiThread(() -> {
                    if (generation != captureGeneration) return;
                    audioFrame = frame;
                    double measuredPower = weighted ? frame.weighted : power;
                    current = (float) (10 * Math.log10(measuredPower));
                    minimum = Math.min(minimum, current);
                    peak = Float.isNaN(peak) ? current : Math.max(peak, current);
                    energy += measuredPower;
                    samples++;
                    Records.add(weighted ? Metric.DBA : Metric.SPL, soundPressureLevel(current));
                    Records.add(weighted ? Metric.A_MEAN : Metric.MEAN, soundPressureLevel((float)(10*Math.log10(energy/samples))));
                    Records.add(weighted ? Metric.A_MIN : Metric.MIN, soundPressureLevel(minimum));
                    Records.add(Metric.TONE, frame.frequency);
                    history[historyAt] = current;
                    historyAt = (historyAt + 1) % history.length;
                    refresh();
                });
            }
        } catch (RuntimeException failure) {
            runOnUiThread(() -> {
                if (generation != captureGeneration) return;
                stopMic();
                notice("Microphone unavailable. Check permission and try again.");
            });
        } finally {
            if (recorder != null) recorder.release();
        }
    }

    private void resetSound() {
        minimum = Float.POSITIVE_INFINITY;
        audioFrame = null;
        current = Float.NaN;
        peak = Float.NaN;
        samples = 0;
        energy = 0;
        historyAt = 0;
        Arrays.fill(history, Float.NaN);
    }

    private TextView banner;
    private void notice(String text) {
        if (isFinishing() || isDestroyed()) return;
        FrameLayout content = (FrameLayout) findViewById(android.R.id.content);
        if (banner != null) content.removeView(banner);
        TextView message = label(text,15,BLACK);
        banner = message;
        message.setPadding(dp(20),dp(14),dp(20),dp(14));
        message.setBackground(shape(WHITE,22,0));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        params.setMargins(dp(20),0,dp(20),dp(28)+viewport.getPaddingBottom());
        content.addView(message,params);
        message.announceForAccessibility(text);
        handler.postDelayed(() -> {
            content.removeView(message);
            if (banner == message) banner = null;
        },3000);
    }

    private LinearLayout promptPanel(String title, String help) {
        LinearLayout panel=column();
        panel.setPadding(dp(22),dp(24),dp(22),dp(22));
        panel.addView(label(title,22,WHITE));
        gap(panel,12);
        TextView copy=label(help,15,MUTED);
        copy.setLineSpacing(dp(3),1);
        panel.addView(copy);
        gap(panel,20);
        return panel;
    }

    private Dialog panelDialog(LinearLayout panel) {
        Dialog dialog=new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView page=new ScrollView(this);
        page.addView(panel);
        dialog.setContentView(page);
        Window window=dialog.getWindow();
        Drawable surface = backdrop.dialog(28);
        window.setBackgroundDrawable(surface);
        if (Build.VERSION.SDK_INT >= 31 && getWindowManager().isCrossWindowBlurEnabled()) {
            window.setBackgroundBlurRadius(dp(32));
            surface.setAlpha(210);
            window.setDimAmount(.32f);
        }
        window.setLayout(Math.min(dp(440),getResources().getDisplayMetrics().widthPixels-dp(36)),-2);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        return dialog;
    }

    private void promptActions(LinearLayout panel,Dialog dialog,String title,ControlAction confirm) {
        gap(panel,12);
        LinearLayout actions=row();
        TextView primary=button(title,confirm);
        styleButton(primary,true);
        addPair(actions,button("Cancel",dialog::dismiss),primary,dp(54));
        panel.addView(actions);
    }

    private void prompt(String title,String help,String action,Runnable confirm) {
        LinearLayout panel=promptPanel(title,help);
        Dialog dialog=panelDialog(panel);
        promptActions(panel,dialog,action,() -> {
            dialog.dismiss();
            confirm.run();
            return Haptic.CONFIRM;
        });
        dialog.show();
    }

    private Haptic calibrateSound() {
        if (Float.isNaN(current) || current <= FLOOR_DB + 1) {
            if (!Float.isNaN(offset)) {
                prompt("Calibrate sound", "Measure a steady sound before setting a reference.",
                    "Reset calibration", this::clearSoundCalibration);
                return Haptic.TAP;
            }
            notice("Measure a steady sound first.");
            return Haptic.REJECT;
        }
        float captured = samples > 0 && micActive ? recentAverage() : current;
        EditText reference = new EditText(this);
        reference.setHapticFeedbackEnabled(haptics && !micActive);
        reference.setTextColor(WHITE);
        reference.setHintTextColor(MUTED);
        reference.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        reference.setHint("Reference level in dB SPL");
        reference.setSingleLine();
        reference.setTypeface(uiFont);
        reference.setTextSize(17);
        reference.setPadding(dp(16),dp(14),dp(16),dp(14));
        reference.setBackground(shape(BLACK,16,LINE));
        LinearLayout panel = promptPanel("Calibrate sound","Enter the reference meter reading for the same steady sound.");
        panel.addView(reference);
        TextView error = label("",14,primary);
        error.setVisibility(View.GONE);
        panel.addView(error);
        Dialog dialog = panelDialog(panel);
        promptActions(panel,dialog,"Apply",() -> {
            try {
                float db = Float.parseFloat(reference.getText().toString().trim().replace(',', '.'));
                if (Float.isNaN(db) || Float.isInfinite(db) || db < 0 || db > 160) throw new NumberFormatException();
                offset = db - captured;
                prefs.edit().putFloat("offset", offset).apply();
                refresh();
                dialog.dismiss();
                return Haptic.CONFIRM;
            } catch (NumberFormatException invalid) {
                error.setText("Enter a reading from 0 to 160.");
                error.setVisibility(View.VISIBLE);
                return Haptic.REJECT;
            }
        });
        gap(panel,12);
        panel.addView(button("Reset calibration",() -> {
            clearSoundCalibration();
            dialog.dismiss();
            return Haptic.CONFIRM;
        }),-1,dp(50));
        dialog.show();
        return Haptic.TAP;
    }

    private void clearSoundCalibration() {
        offset = Float.NaN;
        prefs.edit().remove("offset").apply();
        refresh();
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (!foreground) return;
        if (mode == Mode.LIGHT || mode == Mode.FIELD || mode == Mode.ANGLE) {
            measureExtra(event);
        } else if (mode == Mode.COMPASS && compassListening) {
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
            recordField(magnetic);
        }
        if (!haveCompassGravity || !haveMagnetic) return;
        float previousHeading = heading;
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
            if (trueNorth && position != null) {
                angle += new GeomagneticField((float) position.getLatitude(), (float) position.getLongitude(),
                    (float) position.getAltitude(), System.currentTimeMillis()).getDeclination();
            }
            heading = (angle + 360f) % 360f;
            if (!Float.isNaN(previousHeading)) {
                float delta = (heading - previousHeading + 540) % 360 - 180;
                heading = (previousHeading + .38f * delta + 360) % 360;
            }
            Records.add(trueNorth && position != null ? Metric.TRUE : Metric.NORTH, heading);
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
            axes[i] = axis;
            energy += axis * axis;
        }
        vibration = (float) Math.sqrt(energy);
        captureAxes(event.timestamp);
        Records.add(Metric.SHAKE, vibration);
        Records.add(Metric.G, vibration/9.80665);
        Records.add(Metric.VX, axes[0]);
        Records.add(Metric.VY, axes[1]);
        Records.add(Metric.VZ, axes[2]);
        vibrationPeak = Float.isNaN(vibrationPeak) ? vibration : Math.max(vibrationPeak, vibration);
        refreshSensorReading();
    }

    private void refreshSensorReading() {
        long now = SystemClock.uptimeMillis();
        if (now - lastSensorRefresh < 40) return;
        lastSensorRefresh = now;
        refresh();
    }

    private void measureLevel(SensorEvent event) {
        float mix = haveGravity ? .32f : 1f;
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
            float original = angleX;
            switch (getWindowManager().getDefaultDisplay().getRotation()) {
                case Surface.ROTATION_90: angleX = -angleY; angleY = original; break;
                case Surface.ROTATION_180: angleX = -original; angleY = -angleY; break;
                case Surface.ROTATION_270: angleX = angleY; angleY = -original; break;
            }
        }
        if (edgeMode) Records.add(Metric.EDGE, angleY);
        else {
            Records.add(Metric.TILT, Math.hypot(angleX, angleY));
            Records.add(Metric.X, angleX);
            Records.add(Metric.Y, angleY);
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


    private ScrollView scroll;
    private LinearLayout viewport;
    private TextView details;
    private boolean light, awake, darkDigits, focusMode, weighted, spectrum, gForce, trueNorth;
    private boolean available, haveAngle;
    private Sensor lightSensor, frontLight, backLight;
    private String frontLabel = "Front";

    private void findLightSensors() {
        Sensor fallback = sensors.getDefaultSensor(Sensor.TYPE_LIGHT);
        for (Sensor sensor : sensors.getSensorList(Sensor.TYPE_LIGHT)) {
            String name = sensor.getName().toLowerCase(Locale.ROOT);
            boolean rear = name.contains("rear")
                || name.matches(".*(?:^|[^a-z]|als|light)back(?:$|[^a-z]|als|light).*");
            boolean front = name.contains("front");
            if (front && !rear && frontLight == null) frontLight = sensor;
            if (rear && !front && backLight == null) backLight = sensor;
        }
        if (frontLight == null && fallback != backLight) {
            frontLight = fallback;
            frontLabel = "Default";
        }
        lightSensor = frontLight == null || (backLight != null && prefs.getBoolean("rearLight", false))
            ? backLight : frontLight;
    }

    private boolean usingBackLight() {
        return lightSensor != null && lightSensor == backLight;
    }

    private TextView lightTab(String title, Sensor sensor) {
        TextView choice = tab(title, sensor != null && sensor == lightSensor, () -> {
            if (sensor == null || sensor == lightSensor) return;
            stopSensors();
            lightSensor = sensor;
            prefs.edit().putBoolean("rearLight", usingBackLight()).apply();
            showMode();
            watchSensors();
        });
        choice.setEnabled(sensor != null);
        if (sensor == null) choice.setAlpha(.45f);
        return choice;
    }

    private String lightHint() {
        if (lightSensor == null) return "No ambient light sensor available.";
        String hint = usingBackLight() ? "Keep the back light sensor uncovered."
            : "Keep the ambient light sensor uncovered.";
        if (backLight == null) hint += " No separate back sensor detected.";
        if (frontLight == null) hint += " No separate front sensor detected.";
        return hint;
    }
    private float extra = Float.NaN, angle, reference, minimum = Float.POSITIVE_INFINITY;
    private int speedUnit, duration, gain = 1, waveAt, vibrationCount;
    private final String[] units = {"km/h", "mph", "kn"};
    private final float[] factors = {3.6f, 2.2369363f, 1.9438445f};
    private final float[] axes = new float[3], wave = new float[96];
    private final float[][] axisWindow = new float[3][128];
    private long windowStart;
    private float dominantVibration = Float.NaN;
    private Spectrum audioFrame;
    static Trip trip = new Trip();
    private TextView backgroundButton;
    private boolean pendingBackground;

    private Haptic toggleBackground() {
        Intent intent = new Intent(this, TripService.class);
        Haptic cue = Haptic.TAP;
        if (TripService.running) {
            stopService(intent);
            cue = Haptic.OFF;
        } else {
            if (!gpsActive) {
                notice("Start GPS first");
                return Haptic.REJECT;
            }
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 81);
                return Haptic.TAP;
            }
            intent.putExtra("feedback", new android.os.ResultReceiver(handler) {
                @Override protected void onReceiveResult(int code, Bundle data) {
                    if (code != RESULT_OK) notice("Background GPS unavailable");
                    refreshGps();
                }
            });
            try {
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
                else startService(intent);
            } catch (SecurityException | IllegalStateException denied) {
                notice("Background GPS unavailable");
                cue = Haptic.REJECT;
            }
        }
        handler.postDelayed(this::refreshGps, 350);
        return cue;
    }
    private Location position;
    private GnssStatus.Callback satelliteCallback;
    private String satellites = "";
    private int used, visible;
    private final Runnable stopTimer = () -> {
        stopMic();
        if (samples > 0) feedback(Haptic.CONFIRM);
    };

    private String format(String pattern, Object... values) {
        return String.format(Locale.US, pattern, values);
    }

    private boolean landscape() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (settingsOpen) showSettings(); else showMode();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (!intent.hasExtra("tool")) return;
        settingsOpen = false;
        stopMic();
        stopSensors();
        altitudeView = vibrationMode = focusMode = spectrum = gForce = false;
        readShortcut(intent);
        gpsManuallyPaused = false;
        showMode();
        watchSensors();
        startGpsIfViewing();
    }

    private void readShortcut(Intent intent) {
        String tool = intent.getStringExtra("tool");
        if ("speed".equals(tool)) mode = Mode.MOTION;
        if ("level".equals(tool)) mode = Mode.LEVEL;
        if ("sound".equals(tool)) mode = Mode.SOUND;
    }

    private void applyTheme() {
        BLACK = light ? 0xfff2f2ef : Color.BLACK;
        WHITE = light ? 0xff101729 : 0xfffafbff;
        MUTED = light ? 0xff36445c : 0xffd0d9ed;
        LINE = light ? 0xffdadad6 : 0xff373737;
        primary = Build.VERSION.SDK_INT >= 31
            ? getColor(light ? android.R.color.system_accent1_600 : android.R.color.system_accent1_200)
            : light ? 0xff415f91 : 0xffaac7ff;
        getWindow().setStatusBarColor(BLACK);
        getWindow().setNavigationBarColor(BLACK);
        int flags = light ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : 0;
        if (light && Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        if (focusMode) flags |= View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        getWindow().getDecorView().setSystemUiVisibility(flags);
        if (Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController bars = getWindow().getInsetsController();
            if (bars != null) {
                bars.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                if (focusMode) bars.hide(WindowInsets.Type.systemBars());
                else bars.show(WindowInsets.Type.systemBars());
            }
        }
        applyAwake();
    }

    private void applyAwake() {
        if (awake) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private boolean settingsOpen, haptics;
    private int previousScroll;

    private void settings() {
        previousScroll = scroll.getScrollY();
        settingsOpen = true;
        showSettings();
    }

    private void closeSettings() {
        settingsOpen = false;
        showMode();
        scroll.post(() -> scroll.scrollTo(0, previousScroll));
    }

    private static final String[] TILE_NAMES = {"Sound", "Level", "Speed", "Compass", "Light", "Magnetic", "Satellites", "Sensors"};
    // IDs are the original tile indices. Append new tiles to preserve saved orders.
    private static final String ORDER_KEY = "dashboard_order";
    static final class TileOrder {
        final int[] ids;

        TileOrder(int count, String saved) {
            ids = new int[count];
            boolean[] seen = new boolean[count];
            int next = 0;
            for (String token : saved.split(",")) {
                try {
                    int id = Integer.parseInt(token);
                    if (id >= 0 && id < count && !seen[id]) {
                        ids[next++] = id;
                        seen[id] = true;
                    }
                } catch (NumberFormatException ignored) { }
            }
            for (int i = 0; i < count; i++) if (!seen[i]) ids[next++] = i;
        }

        void move(int from, int to) {
            int id = ids[from];
            if (from < to) System.arraycopy(ids, from + 1, ids, from, to - from);
            if (from > to) System.arraycopy(ids, to, ids, to + 1, from - to);
            ids[to] = id;
        }

        String encode() {
            StringBuilder result = new StringBuilder();
            for (int id : ids) {
                if (result.length() > 0) result.append(',');
                result.append(id);
            }
            return result.toString();
        }
    }

    private TileOrder dashboardOrder() {
        return new TileOrder(TILE_NAMES.length, prefs.getString(ORDER_KEY, ""));
    }

    private void editTiles() {
        LinearLayout panel = promptPanel("Arrange tiles",
            "Hold and drag a tile to its new position, or tap a tile and then its destination.");
        Dialog dialog = panelDialog(panel);
        TileEditor editor = new TileEditor();
        editor.populate(panel);
        TextView reset = button("Reset to default", () -> {
            editor.order = new TileOrder(TILE_NAMES.length, "");
            editor.select(-1);
        });
        gap(panel, 14);
        panel.addView(reset, -1, dp(48));
        promptActions(panel, dialog, "Save", () -> {
            prefs.edit().putString(ORDER_KEY, editor.order.encode()).apply();
            dialog.dismiss();
            return Haptic.CONFIRM;
        });
        dialog.show();
    }

    private final class TileEditor {
        TileOrder order = dashboardOrder();
        final TextView[] slots = new TextView[TILE_NAMES.length];
        int selected = -1;

        void populate(LinearLayout panel) {
            LinearLayout line = null;
            for (int i = 0; i < slots.length; i++) {
                if (i % 2 == 0) {
                    line = row();
                    if (i > 0) gap(panel, 10);
                    panel.addView(line, -1, -2);
                }
                int position = i;
                TextView tile = button("", () -> {
                    if (selected < 0) select(position);
                    else moveTo(position);
                });
                slots[i] = tile;
                tile.setMinHeight(dp(58));
                tile.setOnLongClickListener(v -> beginDrag(v, position));
                tile.setOnDragListener((v, event) -> handleDrag(event, position));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1);
                if (i % 2 != 0) params.leftMargin = dp(10);
                line.addView(tile, params);
            }
            select(-1);
        }

        void select(int position) {
            selected = position;
            for (int i = 0; i < slots.length; i++) {
                TextView tile = slots[i];
                String name = TILE_NAMES[order.ids[i]];
                tile.setText(name);
                tile.setContentDescription(name + ", position " + (i + 1) + " of " + slots.length);
                tile.setSelected(i == position);
                styleButton(tile, i == position);
            }
        }

        void moveTo(int position) {
            if (selected >= 0) order.move(selected, position);
            select(-1);
        }

        boolean beginDrag(View view, int position) {
            select(position);
            View.DragShadowBuilder shadow = new View.DragShadowBuilder(view);
            android.content.ClipData data = android.content.ClipData.newPlainText("Tile", "");
            boolean started = Build.VERSION.SDK_INT >= 24
                ? view.startDragAndDrop(data, shadow, this, 0)
                : view.startDrag(data, shadow, this, 0);
            if (!started) select(-1);
            return started;
        }

        boolean handleDrag(DragEvent event, int position) {
            if (event.getLocalState() != this) return false;
            switch (event.getAction()) {
                case DragEvent.ACTION_DRAG_ENTERED:
                    styleButton(slots[position], true);
                    break;
                case DragEvent.ACTION_DRAG_EXITED:
                    styleButton(slots[position], position == selected);
                    break;
                case DragEvent.ACTION_DROP:
                    moveTo(position);
                    feedback(Haptic.SELECT);
                    break;
                case DragEvent.ACTION_DRAG_ENDED:
                    if (selected >= 0) select(-1);
                    break;
            }
            return true;
        }
    }

    private void showSettings() {
        ArrayList<Runnable> restyle = new ArrayList<>();
        applyTheme();
        viewport.removeAllViews();
        applyGlass();
        LinearLayout header = row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20),dp(12),dp(20),dp(12));
        TextView title = label("Settings",30,WHITE);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setLetterSpacing(-0.025f);
        restyle.add(() -> title.setTextColor(WHITE));
        header.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        TextView done = button("Done",this::closeSettings);
        restyle.add(() -> {
            applyGlass();
            styleButton(done,false);
        });
        header.addView(done,dp(86),dp(48));
        viewport.addView(header);
        ScrollView page = new ScrollView(this);
        page.setOnScrollChangeListener((v,x,y,oldX,oldY) -> Glass.scroll(page));
        viewport.addView(page,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout list = column();
        list.setPadding(dp(20),dp(12),dp(20),dp(28));
        page.addView(list);
        enter(list);
        TextView appearance = label("Appearance",19,WHITE);
        restyle.add(() -> appearance.setTextColor(WHITE));
        list.addView(appearance);
        gap(list,14);
        Runnable update = () -> {
            prefs.edit().putBoolean("light",light).putBoolean("awake",awake)
                .putBoolean("contrast",darkDigits).putBoolean("haptics",haptics)
                .putInt("unit",speedUnit).apply();
        };
        Runnable changeTheme = () -> {
            light = !light;
            applyTheme();
            for (Runnable style : restyle) style.run();
            update.run();
        };
        LinearLayout themes = row();
        TextView dark = settingTab("Dark",() -> !light,changeTheme,restyle);
        TextView bright = settingTab("Light",() -> light,changeTheme,restyle);
        addPair(themes,dark,bright,dp(52));
        list.addView(themes);
        gap(list,16);
        TextView arrange = button("Arrange tiles", this::editTiles);
        restyle.add(() -> styleButton(arrange, false));
        list.addView(arrange, -1, dp(52));
        gap(list,16);
        setting(list,restyle,"High contrast digits","Increase meter contrast and hide inactive segments.",
            () -> darkDigits,() -> { darkDigits=!darkDigits; update.run(); });
        gap(list,26);
        TextView measurements = label("Measurements",19,WHITE);
        restyle.add(() -> measurements.setTextColor(WHITE));
        list.addView(measurements);
        gap(list,14);
        setting(list,restyle,"Keep screen awake","Prevent sleep while Field Meter is open.",
            () -> awake,() -> { awake=!awake; applyAwake(); update.run(); });
        setting(list,restyle,"Touch feedback","Vibrate on taps and when a sound timer ends. Stays off when vibration could affect a reading.",
            () -> haptics,() -> { haptics=!haptics; update.run(); });
        gap(list,12);
        TextView speed = label("Speed units",17,WHITE);
        restyle.add(() -> speed.setTextColor(WHITE));
        list.addView(speed);
        gap(list,12);
        LinearLayout choices = row();
        ArrayList<Runnable> unitStyles = new ArrayList<>();
        for (int i=0;i<units.length;i++) {
            int index=i;
            TextView choice=settingTab(units[i],() -> index==speedUnit,() -> {
                speedUnit=index;
                for (Runnable style : unitStyles) style.run();
                update.run();
            },unitStyles);
            if(i>0) choices.addView(new Space(this),dp(12),1);
            choices.addView(choice,new LinearLayout.LayoutParams(0,dp(50),1));
        }
        list.addView(choices);
        restyle.addAll(unitStyles);
    }

    private interface Selection {
        boolean selected();
    }

    private TextView settingTab(String title, Selection state, Runnable change, ArrayList<Runnable> styles) {
        TextView choice = button(title, () -> {
            if (state.selected()) return Haptic.NONE;
            change.run();
            return Haptic.SELECT;
        });
        Runnable style = () -> {
            choice.setSelected(state.selected());
            styleButton(choice,choice.isSelected());
        };
        styles.add(style);
        style.run();
        return choice;
    }

    private void setting(LinearLayout list, ArrayList<Runnable> restyle, String title, String hint, Selection state, Runnable change) {
        LinearLayout item=row();
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setPadding(dp(18),dp(18),dp(18),dp(18));
        Runnable background = () -> item.setBackground(glass(22));
        background.run();
        restyle.add(background);
        LinearLayout copy=column();
        TextView name = label(title,17,WHITE);
        restyle.add(() -> name.setTextColor(WHITE));
        copy.addView(name);
        gap(copy,6);
        TextView help=label(hint,14,MUTED);
        restyle.add(() -> help.setTextColor(MUTED));
        help.setLineSpacing(dp(2),1);
        copy.addView(help);
        item.addView(copy,new LinearLayout.LayoutParams(0,-2,1));
        item.addView(new Space(this),dp(16),1);
        View toggle=new View(this) {
            final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas) {
                float r=getHeight()/2f;
                boolean enabled = state.selected();
                p.setColor(enabled?primary:LINE);
                canvas.drawRoundRect(0,0,getWidth(),getHeight(),r,r,p);
                p.setColor(enabled?BLACK:WHITE);
                canvas.drawCircle(enabled?getWidth()-r:r,r,r-dp(4),p);
            }
        };
        item.addView(toggle,dp(48),dp(28));
        restyle.add(toggle::invalidate);
        Runnable describe = () -> item.setContentDescription(title+", "+(state.selected()?"On":"Off")+". "+hint);
        describe.run();
        item.setOnClickListener(v -> {
            change.run();
            toggle.invalidate();
            describe.run();
            feedback(state.selected() ? Haptic.ON : Haptic.OFF);
        });
        list.addView(item);
        gap(list,14);
    }

    private void action(String name, Runnable run) {
        action(name, tap(run));
    }

    private void action(String name, ControlAction run) {
        gap(body, 12);
        body.addView(button(name, run), new LinearLayout.LayoutParams(-1, dp(48)));
    }

    private enum HeaderIcon { BACK, HISTORY, SETTINGS, FULL, EXIT }

    private View headerButton(HeaderIcon icon, String description, ControlAction action) {
        View button = new View(this) {
            final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override public CharSequence getAccessibilityClassName() { return Button.class.getName(); }
            @Override protected void onDraw(Canvas c) {
                c.save();
                float scale = getWidth() / 48f;
                c.scale(scale, scale);
                pen.setColor(WHITE);
                pen.setStyle(Paint.Style.STROKE);
                pen.setStrokeWidth(2f);
                pen.setStrokeCap(Paint.Cap.ROUND);
                switch (icon) {
                    case BACK:
                        c.drawLine(27, 15, 18, 24, pen);
                        c.drawLine(18, 24, 27, 33, pen);
                        break;
                    case HISTORY:
                        c.drawArc(14, 14, 34, 34, 207, 310, false, pen);
                        c.drawLine(14, 14, 14, 20, pen);
                        c.drawLine(14, 20, 20, 20, pen);
                        c.drawLine(24, 18, 24, 24, pen);
                        c.drawLine(24, 24, 28, 26.5f, pen);
                        break;
                    case SETTINGS:
                        for (int i = 0; i < 3; i++) {
                            float y = 16 + i * 8, x = i == 1 ? 20 : 28;
                            c.drawLine(14, y, x - 2.6f, y, pen);
                            c.drawCircle(x, y, 2.6f, pen);
                            c.drawLine(x + 2.6f, y, 34, y, pen);
                        }
                        break;
                    case FULL:
                    case EXIT:
                        float a = icon == HeaderIcon.FULL ? 15 : 21;
                        float b = 36 - a;
                        for (int i = 0; i < 4; i++) {
                            c.drawLine(a, a, b, a, pen);
                            c.drawLine(a, a, a, b, pen);
                            c.rotate(90, 24, 24);
                        }
                        break;
                }
                c.restore();
            }
        };
        button.setContentDescription(description);
        if (Build.VERSION.SDK_INT >= 26) button.setTooltipText(description);
        button.setFocusable(true);
        button.setBackground(glass(24));
        button.setElevation(dp(2));
        pressMotion(button);
        button.setOnClickListener(v -> feedback(action.run()));
        return button;
    }

    private void buildHeader() {
        applyTheme();
        applyGlass();
        viewport.removeAllViews();
        scroll.removeAllViews();
        root = column();
        if (focusMode) {
            viewport.addView(root, new LinearLayout.LayoutParams(-1, -1));
        } else {
            scroll.addView(root);
            scroll.scrollTo(0, 0);
            viewport.addView(scroll, new LinearLayout.LayoutParams(-1, -1));
        }
        int side = dp(getResources().getConfiguration().screenWidthDp < 360 ? 14 : 20);
        root.setPadding(side, dp(landscape() ? 8 : 16), side, dp(focusMode ? 14 : 28));
        status = null;
        details = null;
        LinearLayout header = row();
        header.setClipChildren(false);
        header.setGravity(Gravity.CENTER_VERTICAL);
        boolean home = mode == Mode.HOME;
        if (!home && !focusMode)
            header.addView(headerButton(HeaderIcon.BACK, "Back", tap(this::onBackPressed)), dp(48), dp(48));
        String title = home ? "Field Meter" : mode == Mode.LOG ? "history" :
            mode == Mode.FIELD ? "magnetic" : mode == Mode.SATELLITES && altitudeView ? "altitude" :
            mode == Mode.SOUND && spectrum ? "spectrum" : mode == Mode.MOTION ? (vibrationMode ? (gForce ? "g-force" : "vibration") : "speed") :
            mode.name().toLowerCase(Locale.US);
        title = Character.toUpperCase(title.charAt(0)) + title.substring(1);
        TextView name = label(title, home ? 30 : 19, WHITE);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setLetterSpacing(-0.025f);
        name.setSingleLine();
        if (Build.VERSION.SDK_INT >= 26) name.setAutoSizeTextTypeUniformWithConfiguration(11,home ? 30 : 19,1,2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setPadding(dp(home || focusMode ? 0 : 12), 0, dp(6), 0);
        header.addView(name, new LinearLayout.LayoutParams(0, dp(48), 1));
        name.setGravity(Gravity.CENTER_VERTICAL);
        if (home) {
            header.addView(headerButton(HeaderIcon.HISTORY, "History", tap(() -> selectMode(Mode.LOG))), dp(48), dp(48));
        }
        if (!home && mode != Mode.SENSORS && mode != Mode.LOG) {
            header.addView(headerButton(focusMode ? HeaderIcon.EXIT : HeaderIcon.FULL,
                focusMode ? "Exit full screen" : "Full screen", () -> {
                focusMode = !focusMode;
                showMode();
                return focusMode ? Haptic.ON : Haptic.OFF;
            }), dp(48), dp(48));
        }
        if (!focusMode) {
            header.addView(new Space(this), dp(12), 1);
            header.addView(headerButton(HeaderIcon.SETTINGS, "Settings", tap(this::settings)), dp(48), dp(48));
        }
        root.addView(header);
        gap(root, landscape() ? 12 : 20);
        body = column();
        root.addView(body, focusMode ? new LinearLayout.LayoutParams(-1, 0, 1)
            : new LinearLayout.LayoutParams(-1, -2));
        enter(body);
        if (!home && mode != Mode.SENSORS && mode != Mode.LOG && !focusMode) {
            LinearLayout bar = row();
            addPair(bar, button("Save reading", this::saveReading), button("History", () -> selectMode(Mode.LOG)), dp(48));
            gap(root, 20);
            root.addView(bar);
        }
    }

    @Override public void onBackPressed() {
        if (settingsOpen) { closeSettings(); return; }
        if (focusMode) {
            focusMode = false;
            showMode();
        } else if (gForce || (mode == Mode.SATELLITES && !altitudeView)) speedTab();
        else if (vibrationMode) selectMode(Mode.SOUND);
        else if (mode == Mode.SOUND && spectrum) {
            spectrum = false;
            showMode();
        } else if (altitudeView || mode == Mode.ANGLE) selectMode(Mode.LEVEL);
        else if (mode != Mode.HOME) selectMode(Mode.HOME);
        else super.onBackPressed();
    }

    private void showDirectory() {
        if (mode == Mode.SENSORS) {
            for (Sensor sensor : sensors.getSensorList(Sensor.TYPE_ALL)) {
                TextView info = label(sensor.getName() + "\n" + sensor.getVendor() + " · resolution "
                    + sensor.getResolution() + "\nRange " + sensor.getMaximumRange()
                    + " · min interval " + sensor.getMinDelay() + " µs", 13, WHITE);
                info.setPadding(dp(14), dp(12), dp(14), dp(12));
                info.setBackground(glass(18));
                body.addView(info);
                gap(body, 12);
            }
            return;
        }
        if (mode == Mode.LOG) {
            LinearLayout tabs = row();
            addPair(tabs, tab("Records", !savedTab, () -> { savedTab = false; showMode(); }),
                tab("Saved", savedTab, () -> { savedTab = true; showMode(); }), dp(48));
            body.addView(tabs);
            gap(body, 20);
            if (!savedTab) {
                showRecords();
                return;
            }
            String log = prefs.getString("history", "");
            if (log.isEmpty()) body.addView(label("Tap Save reading in a meter to keep a measurement here.", 15, MUTED));
            else {
                action("Export CSV", () -> startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("text/csv")
                    .putExtra(Intent.EXTRA_TITLE, "Field-Meter.csv"), 70));
                for (String entry : log.split("\n")) {
                    gap(body, 12);
                    body.addView(label(entry.replace(",", "   "), 13, WHITE));
                }
            }
            return;
        }
        String[] names = TILE_NAMES;
        String[] captions = {"Spectrum · Vibration", "Angle · Altitude", "GPS · G-force", "N · E · S · W",
            "lux", "µT", "GNSS", "Hardware"};
        Mode[] pages = {Mode.SOUND, Mode.LEVEL, Mode.MOTION, Mode.COMPASS, Mode.LIGHT,
            Mode.FIELD, Mode.SATELLITES, Mode.SENSORS};
        int width = getResources().getConfiguration().screenWidthDp;
        int columns = Math.max(1, Math.min(4, (width - 24) / Math.round(158 * Math.max(1f, getResources().getConfiguration().fontScale))));
        LinearLayout tiles = null;
        int[] order = dashboardOrder().ids;
        body.setClipChildren(false);
        for (int i = 0; i < names.length; i++) {
            if (i % columns == 0) {
                tiles = row();
                tiles.setClipChildren(false);
                body.addView(tiles);
                gap(body, 16);
            }
            int index = order[i];
            LinearLayout tile = column();
            tile.setBackground(glass(29));
            tile.setElevation(dp(2));
            pressMotion(tile);
            tile.setPadding(dp(19), dp(19), dp(15), dp(19));
            tile.addView(new Symbol(index), new LinearLayout.LayoutParams(-1, dp(42)));
            gap(tile, 24);
            TextView title = label(names[index], 20, WHITE);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            title.setLetterSpacing(-0.02f);
            tile.addView(title);
            gap(tile, 6);
            tile.addView(label(captions[index], 14, MUTED));
            tile.setContentDescription(names[index] + ", " + captions[index]);
            tile.setOnClickListener(v -> {
                selectMode(pages[index]);
                feedback(Haptic.TAP);
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1);
            if (i % columns != 0) params.leftMargin = dp(16);
            tiles.addView(tile, params);
        }
        for (int i = names.length % columns; i > 0 && i < columns; i++) {
            LinearLayout.LayoutParams spacer = new LinearLayout.LayoutParams(0, 1, 1);
            spacer.leftMargin = dp(16);
            tiles.addView(new Space(this), spacer);
        }
        if (gpsActive) action("Pause GPS", () -> {
            gpsManuallyPaused = true;
            stopGps();
            showMode();
            return Haptic.OFF;
        });
    }

    // Draw every dashboard icon inside the same padded 40-unit square.
    private final class Symbol extends View {
        final int id;
        final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path = new Path();
        Symbol(int index) {
            super(MainActivity.this);
            id = index;
            pen.setStrokeWidth(2.2f);
            pen.setStrokeCap(Paint.Cap.ROUND);
            pen.setStrokeJoin(Paint.Join.ROUND);
            pen.setStyle(Paint.Style.STROKE);
        }
        private void line(Canvas c, float... points) {
            path.reset();
            path.moveTo(points[0],points[1]);
            for (int i=2;i<points.length;i+=2) path.lineTo(points[i],points[i+1]);
            c.drawPath(path,pen);
        }
        private void arc(Canvas c, float x,float y,float r,float start,float sweep) {
            c.drawArc(x-r,y-r,x+r,y+r,start,sweep,false,pen);
        }
        @Override protected void onDraw(Canvas c) {
            c.save();
            float scale = Math.min(getHeight(),getWidth())/40f;
            c.scale(scale,scale);
            pen.setColor(WHITE);
            switch (id) {
                case 0: // Speaker and radiating sound waves
                    line(c,4,15,10,15,19,8,19,32,10,25,4,25,4,15);
                    arc(c,18,20,10,-42,84);
                    pen.setColor(primary); arc(c,18,20,17,-43,86); break;
                case 1:
                    c.drawCircle(20,20,15,pen);
                    line(c,20,5,20,10); line(c,20,30,20,35);
                    line(c,5,20,10,20); line(c,30,20,35,20);
                    pen.setColor(primary); c.drawCircle(20,20,5,pen); break;
                case 2:
                    arc(c,20,23,15,153,234);
                    line(c,8,15,11,17); line(c,20,8,20,12);
                    pen.setColor(primary); line(c,20,23,29,15); break;
                case 3:
                    c.drawCircle(20,20,16,pen);
                    line(c,16,18,14,31,24,22);
                    pen.setColor(primary); line(c,16,18,26,9,24,22,16,18); break;
                case 4:
                    c.drawCircle(20,20,8,pen);
                    for(int i=0;i<8;i++){line(c,20,4,20,8);c.rotate(45,20,20);} break;
                case 5:
                    line(c,6,21,6,6,14,6,14,21); line(c,26,21,26,6,34,6,34,21);
                    arc(c,20,21,14,0,180); arc(c,20,21,6,0,180);
                    pen.setColor(primary); line(c,6,13,14,13); line(c,26,13,34,13); break;
                case 6:
                    c.rotate(-45,20,20);
                    c.drawRect(14,12,26,28,pen); c.drawRect(3,15,14,25,pen); c.drawRect(26,15,37,25,pen);
                    line(c,20,28,20,35); pen.setColor(primary); line(c,16,6,24,6); break;
                case 7:
                    c.drawRoundRect(9,9,31,31,4,4,pen);
                    for(int i=0;i<4;i++){line(c,16,5,16,9);line(c,24,5,24,9);c.rotate(90,20,20);}
                    c.drawCircle(20,20,4,pen); break;
            }
            c.restore();
        }
    }

    private Metric preferredRecord;

    private Metric currentMetric() {
        switch (mode) {
            case SOUND: return spectrum ? Metric.TONE : weighted ? Metric.DBA : Metric.SPL;
            case LEVEL: return edgeMode ? Metric.EDGE : Metric.TILT;
            case MOTION: return vibrationMode ? (gForce ? Metric.G : Metric.SHAKE) : Metric.SPEED;
            case SATELLITES: return altitudeView ? Metric.ALTITUDE : Metric.VISIBLE;
            case COMPASS: return trueNorth && position != null ? Metric.TRUE : Metric.NORTH;
            case LIGHT: return usingBackLight() ? Metric.BACK_LIGHT : Metric.LIGHT;
            case ANGLE: return Metric.ANGLE;
            case FIELD: return Metric.FIELD;
            default: return null;
        }
    }

    private void showRecords() {
        body.addView(label("All-time highs · Last 120 active seconds per metric. Each point is the highest reading in that second.", 14, MUTED));
        boolean any = addRecord(preferredRecord);
        for (Metric metric : Metric.values()) {
            if (metric != preferredRecord) any |= addRecord(metric);
        }
        gap(body, 16);
        if (!any) body.addView(label("Open a meter to start recording automatically.", 17, WHITE));
        else action("Clear records", () -> prompt("Clear records?", "This removes all highs and graphs. Saved readings stay on this device.",
            "Clear", () -> { Records.clear(); showMode(); }));
    }

    private String recordTime(long time) {
        return new java.text.SimpleDateFormat("dd MMM · HH:mm:ss", Locale.getDefault()).format(new java.util.Date(time));
    }

    private boolean addRecord(Metric metric) {
        if (metric == null) return false;
        Series series = Records.get(metric);
        if (series == null || series.size == 0) return false;
        boolean speed = metric == Metric.SPEED || metric == Metric.AVERAGE;
        String unit = speed ? units[speedUnit] : metric.unit;
        float factor = speed ? factors[speedUnit] : 1;
        String precision = unit.equals("satellites") ? "%.0f" : metric == Metric.G || metric == Metric.DISTANCE ? "%.3f" : "%.2f";
        gap(body, 16);
        LinearLayout panel = column();
        panel.setBackground(glass(24));
        panel.setPadding(dp(18), dp(18), dp(18), dp(16));
        panel.addView(label(metric.title, 18, WHITE));
        gap(panel, 8);
        TextView high = label(format(precision, series.high * factor) + " " + unit, 25, primary);
        high.setTypeface(Typeface.MONOSPACE);
        panel.addView(high);
        panel.addView(label("Highest · " + recordTime(series.highTime), 13, MUTED));
        gap(panel, 12);
        // Snapshot the graph and its labels together while GPS may still be running.
        float[] samples = Arrays.copyOf(series.values, series.size);
        panel.addView(new Trend(samples), new LinearLayout.LayoutParams(-1,dp(82)));
        float low = samples[0], top = low;
        for (float value : samples) {
            low = Math.min(low, value);
            top = Math.max(top, value);
        }
        panel.addView(label("Range  " + format(precision, low*factor) + " – " + format(precision, top*factor) + " " + unit, 13, WHITE));
        gap(panel, 4);
        panel.addView(label(recordTime(series.times[0]) + (series.size == 1 ? "" : "  →  " + recordTime(series.times[series.size-1])), 13, MUTED));
        body.addView(panel);
        return true;
    }

    private void addLiveGraph(LinearLayout panel) {
        Metric metric = currentMetric();
        TextView maximum = label("", 16, primary);
        TextView range = label("", 13, MUTED);
        String pattern = metric == Metric.G ? "%.3f g" : "%.1f " + metric.unit;
        Trend graph = new Trend(new float[101]) {
            int count;
            final Runnable sample = new Runnable() {
                @Override public void run() {
                    if (!isAttachedToWindow()) return;
                    Series series = Records.get(metric);
                    setText(maximum, "All-time max   " + (series == null || series.size == 0
                        ? "—" : format(pattern, series.high)));
                    float value = metric == Metric.G ? vibration / 9.80665f : extra;
                    if (foreground && !Float.isNaN(value) && !Float.isInfinite(value)) {
                        System.arraycopy(points, 1, points, 0, points.length-1);
                        points[points.length-1] = value;
                        count = Math.min(count+1, points.length);
                        float low = value, high = value;
                        for (int i=points.length-count; i<points.length; i++) {
                            low = Math.min(low,points[i]);
                            high = Math.max(high,points[i]);
                        }
                        setText(range, "10 s   ·   " + format(pattern,low) + " – " + format(pattern,high));
                        invalidate();
                    }
                    postDelayed(this,100);
                }
            };
            @Override protected void onAttachedToWindow() {
                super.onAttachedToWindow();
                post(sample);
            }
            @Override protected void onDetachedFromWindow() {
                removeCallbacks(sample);
                super.onDetachedFromWindow();
            }
            @Override int firstPoint() { return points.length-count; }
        };
        panel.addView(maximum);
        gap(panel,6);
        panel.addView(graph,new LinearLayout.LayoutParams(-1,dp(88)));
        panel.addView(range);
    }

    private class Trend extends View {
        int firstPoint() { return 0; }
        final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path line = new Path();
        final float[] points;

        Trend(float[] values) {
            super(MainActivity.this);
            points = values;
        }

        @Override protected void onDraw(Canvas canvas) {
            float pad = dp(6), w = getWidth()-2*pad, h = getHeight()-2*pad;
            ink.setColor(LINE);
            ink.setStyle(Paint.Style.FILL);
            for (int i=0; i<=24; i++) for (int j=0; j<=4; j++)
                canvas.drawCircle(pad+w*i/24, pad+h*j/4, dp(1), ink);
            int first = firstPoint();
            if (first == points.length) return;
            float min = points[first], max = min;
            for (int i=first; i<points.length; i++) {
                float v = points[i];
                min = Math.min(min, v);
                max = Math.max(max, v);
            }
            line.rewind();
            float x = pad, y = pad;
            for (int i=first; i<points.length; i++) {
                x = pad + (points.length == 1 ? w/2 : w*i/(points.length-1));
                y = pad + (min == max ? h/2 : h*(max-points[i])/(max-min));
                if (i == first) line.moveTo(x,y); else line.lineTo(x,y);
            }
            ink.setStyle(Paint.Style.STROKE);
            ink.setStrokeJoin(Paint.Join.ROUND);
            ink.setStrokeWidth(dp(2));
            ink.setColor(primary);
            canvas.drawPath(line, ink);
            ink.setStyle(Paint.Style.FILL);
            canvas.drawCircle(x,y,dp(4),ink);
        }
    }

    private Haptic saveReading() {
        String value = (String) instrument.getContentDescription();
        if (value == null || value.startsWith("No ") || value.startsWith("Waiting") || value.contains("unavailable")) {
            notice("Wait for a reading first.");
            return Haptic.REJECT;
        }
        String time = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new java.util.Date());
        String log = time + "," + value.replace(',', '.') + "\n" + prefs.getString("history", "");
        prefs.edit().putString("history", log).apply();
        notice("Reading saved");
        return Haptic.CONFIRM;
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != 70 || result != RESULT_OK || data == null || data.getData() == null) return;
        try (OutputStream output = getContentResolver().openOutputStream(data.getData())) {
            if (output == null) throw new IOException();
            output.write(("Time,Reading\n" + prefs.getString("history", "")).getBytes(StandardCharsets.UTF_8));
        } catch (IOException | SecurityException failure) {
            notice("Could not export readings.");
        }
    }

    private boolean altitudeView, savedTab;
    private boolean usesGps() {
        return (mode == Mode.MOTION && !vibrationMode) || mode == Mode.SATELLITES
            || (mode == Mode.COMPASS && trueNorth);
    }

    private String northLabel() {
        return trueNorth && position != null ? "TRUE" : "MAGNETIC";
    }

    private void listenSatellites() {
        satelliteCallback = new GnssStatus.Callback() {
            @Override public void onSatelliteStatusChanged(GnssStatus data) {
                if (!gpsActive) return;
                StringBuilder rows = new StringBuilder();
                visible = data.getSatelliteCount();
                used = 0;
                float strongest = Float.NEGATIVE_INFINITY;
                for (int i = 0; i < visible; i++) {
                    if (data.usedInFix(i)) used++;
                    strongest = Math.max(strongest, data.getCn0DbHz(i));
                    rows.append(format("%s  %03d   %4.1f dB-Hz  %s\n", constellation(data.getConstellationType(i)),
                        data.getSvid(i), data.getCn0DbHz(i), data.usedInFix(i) ? "●" : "○"));
                }
                Records.add(Metric.VISIBLE, visible);
                Records.add(Metric.USED, used);
                Records.add(Metric.SIGNAL, strongest);
                satellites = rows.toString();
                if (mode == Mode.SATELLITES) refresh();
            }
        };
        locations.registerGnssStatusCallback(satelliteCallback, handler);
    }

    private String constellation(int type) {
        String[] names = {"GNSS","GPS ","SBAS","GLO ","QZSS","BDS ","GAL ","IRN "};
        return type >= 0 && type < names.length ? names[type] : names[0];
    }

    private String coordinates() {
        if (position == null) return "Waiting for location";
        return format("%.5f, %.5f\n", position.getLatitude(), position.getLongitude())
            + (position.hasAltitude() ? format("GPS altitude  %.1f m\n", position.getAltitude()) : "")
            + (position.hasAccuracy() ? format("Horizontal accuracy  ±%.0f m", position.getAccuracy()) : "");
    }

    private void refreshExtra() {
        if (mode == Mode.SATELLITES) {
            available = gpsActive;
            setText(mainButton, gpsActive ? "Pause GPS" : "Start GPS");
            extra = altitudeView ? (position != null && position.hasAltitude() ? (float)position.getAltitude() : Float.NaN)
                : gpsActive && !satellites.isEmpty() ? visible : Float.NaN;
            setText(status, !gpsActive ? "LOCATION OFF" : "●  GPS  /  " + used + " USED");
            setText(details, coordinates() + "\n\n" + (Build.VERSION.SDK_INT < 24 ? "Satellite list requires Android 7+" : satellites));
            setText(note, "GPS altitude is relative to the WGS84 ellipsoid. Filled dots mark satellites used in the fix.");
        } else {
            setText(status, !available ? "SENSOR UNAVAILABLE" : Float.isNaN(extra) ? "READING SENSOR" : "●  SENSOR LIVE");
            setText(note, mode == Mode.ANGLE ? "Hold the phone upright. Set a reference, then rotate to the second edge."
                : mode == Mode.LIGHT ? lightHint() : "Field strength across all three axes.");
        }
        status.setTextColor(available ? primary : MUTED);
        instrument.setContentDescription(Float.isNaN(extra) ? "No reading" : (altitudeView ? "Altitude" : mode == Mode.LIGHT ? (usingBackLight() ? "Back" : frontLabel) + " light" : mode.name()) + " " + extraValue() + " " + extraUnit());
    }

    private String extraUnit() {
        if (mode == Mode.SATELLITES) return altitudeView ? "m" : "satellites";
        if (mode == Mode.LIGHT) return "lux";
        if (mode == Mode.ANGLE) return "degrees";
        return "µT";
    }

    private String extraValue() {
        if (Float.isNaN(extra)) return "--";
        return format(mode == Mode.SATELLITES && !altitudeView || Math.abs(extra) > 999 ? "%.0f" : "%.1f", extra);
    }

    private void recordField(float[] v) {
        Records.add(Metric.FIELD, magnitude(v));
        Records.add(Metric.MX, v[0]);
        Records.add(Metric.MY, v[1]);
        Records.add(Metric.MZ, v[2]);
    }

    private void measureExtra(SensorEvent event) {
        float[] v = event.values;
        if (mode == Mode.LIGHT && event.sensor == lightSensor) {
            extra = v[0];
            Records.add(currentMetric(), extra);
        }
        else if (mode == Mode.FIELD && event.sensor == magneticSensor) {
            extra = magnitude(v);
            recordField(v);
            setText(details, format("X %.1f   Y %.1f   Z %.1f µT", v[0], v[1], v[2]));
        } else if (mode == Mode.ANGLE && event.sensor == gravitySensor) {
            haveAngle = Math.hypot(v[0], v[1]) > 2;
            angle = (float)Math.toDegrees(Math.atan2(v[0], v[1]));
            extra = haveAngle ? (angle - reference + 540) % 360 - 180 : Float.NaN;
            Records.add(Metric.ANGLE, extra);
        }
        refreshSensorReading();
    }

    private float magnitude(float[] v) {
        return (float)Math.sqrt(v[0]*v[0] + v[1]*v[1] + v[2]*v[2]);
    }

    private void scheduleStop() {
        handler.removeCallbacks(stopTimer);
        if (duration > 0 && micActive) handler.postDelayed(stopTimer, duration * 1000L);
    }

    private float recentAverage() {
        double total = 0;
        int count = 0;
        for (int i = 1; i <= 20; i++) {
            float value = history[(historyAt + history.length - i) % history.length];
            if (Float.isNaN(value)) break;
            total += Math.pow(10, value/10.0);
            count++;
        }
        return count == 0 ? current : (float)(10*Math.log10(total/count));
    }

    private void captureAxes(long timestamp) {
        wave[waveAt] = vibration;
        waveAt = (waveAt + 1) % wave.length;
        if (vibrationCount == 0) windowStart = timestamp;
        for (int i = 0; i < 3; i++) axisWindow[i][vibrationCount] = axes[i];
        if (++vibrationCount == 128) {
            vibrationCount = 0;
            double elapsed = (timestamp - windowStart) / 1e9;
            dominantVibration = elapsed > 0 ? Spectrum.axisPeak(axisWindow,127/elapsed) : Float.NaN;
            Records.add(Metric.FREQUENCY, dominantVibration);
        }
    }

    private void updateDetails() {
        if (details == null) return;
        if (mode == Mode.MOTION && vibrationMode) {
            setText(details, (gForce ? format("X %+.3f   Y %+.3f   Z %+.3f g\n", axes[0]/9.80665, axes[1]/9.80665, axes[2]/9.80665)
                : format("X %+.2f   Y %+.2f   Z %+.2f\n", axes[0], axes[1], axes[2]))
                + (Float.isNaN(dominantVibration) ? "Sampling frequency…" : format("Dominant  %.1f Hz",dominantVibration)));
            if (gForce && !Float.isNaN(vibration)) instrument.setContentDescription(format("Linear acceleration %.3f g",vibration/9.80665));
        } else if (mode == Mode.MOTION) {
            setText(details, format("Distance  %.2f km     Time  %02d:%02d\n", trip.distance/1000, (int)trip.seconds/60, (int)trip.seconds%60)
                + format("Average  %.1f   Max  %.1f %s\n", trip.average()*factors[speedUnit],trip.maximum*factors[speedUnit],units[speedUnit])
                + coordinates());
        } else if (mode == Mode.SOUND) {
            String pitch = audioFrame == null || Float.isNaN(audioFrame.frequency) ? "—" : format("%.0f Hz",audioFrame.frequency);
            setText(details, "Minimum  " + (samples == 0 ? "—" : reading(minimum) + " " + SOUND_UNITS) + "\nDominant  " + pitch);
            if (spectrum && audioFrame != null && !Float.isNaN(audioFrame.frequency)) instrument.setContentDescription("Dominant tone " + pitch);
        } else if (mode == Mode.COMPASS) {
            if (trueNorth) setText(details, position == null
                ? "Showing magnetic north until a GPS fix is available." : coordinates());
        }
    }

    private final class InstrumentView extends View {
        private final int LCD = light ? (darkDigits ? Color.WHITE : 0xffe1e3de) : darkDigits ? 0xff000000 : 0xffd5d9cf;
        private final int LCD_INK = !light && darkDigits ? 0xffffffff : 0xff111311;
        private final int LCD_GHOST = darkDigits ? LCD : 0xffc8cec2;
        // Bits A through G run clockwise from the top, with the middle segment last.
        private final int[] digitSegments = {0x3f, 0x06, 0x5b, 0x4f, 0x66, 0x6d, 0x7d, 0x07, 0x7f, 0x6f};
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path segment = new Path();
        InstrumentView() { super(MainActivity.this); }

        @Override protected void onDraw(Canvas canvas) {
            float width = getWidth();
            float height = getHeight();
            switch (mode) {
                case ANGLE: case FIELD: case LIGHT: case SATELLITES:
                    drawExtra(canvas, width, height); break;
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
            paint.setTypeface(uiFont);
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
            if (spectrum) {
                if (audioFrame != null) trace(canvas, audioFrame.bands, 0, w, h * .54f, h * .88f, 1);
                text(canvas, "20 Hz", dp(4), h * .97f, MUTED, Paint.Align.LEFT);
                text(canvas, "20 kHz", w - dp(4), h * .97f, MUTED, Paint.Align.RIGHT);
                return;
            }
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
                paint.setColor(i >= 38 ? primary : WHITE);
                canvas.drawLine(x, base, x, base - Math.max(dp(1), fraction * (base - top)), paint);
            }
            paint.setStrokeCap(Paint.Cap.BUTT);
            text(canvas, "4 s ago", left, h * .97f, MUTED, Paint.Align.LEFT);
            text(canvas, "Now", right, h * .97f, MUTED, Paint.Align.RIGHT);
        }

        private void dialText(Canvas canvas, String value, float x, float y, float size, int color) {
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(size);
            paint.setColor(color);
            canvas.drawText(value, x, y - (paint.ascent() + paint.descent()) / 2, paint);
        }

        private void drawCompass(Canvas canvas, float w, float h) {
            boolean live = !Float.isNaN(heading);
            float radius = Math.min(w, h) * .46f;
            if (radius <= 0) return;
            canvas.save();
            canvas.translate(w/2, h/2);
            canvas.scale(radius/150, radius/150);
            paint.setStyle(Paint.Style.FILL);
            dot(canvas, 0, 0, 150, BLACK);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1);
            paint.setColor(LINE);
            canvas.drawCircle(0, 0, 150, paint);
            canvas.drawCircle(0, 0, 85, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            canvas.save();
            canvas.rotate(live ? -heading : 0);
            for (int i=0; i<72; i++) {
                boolean cardinalTick = i%9 == 0;
                if (cardinalTick || i%3 == 0) {
                    paint.setColor(i == 0 && live ? primary : cardinalTick ? WHITE : MUTED);
                    paint.setStrokeWidth(cardinalTick ? 3 : 1.5f);
                    canvas.drawLine(0,-141,0,cardinalTick ? -123 : -131,paint);
                } else dot(canvas,0,-137,1.6f,MUTED);
                canvas.rotate(5);
            }
            canvas.restore();
            if (live) {
                for (int i=0; i<8; i++) {
                    double angle = Math.toRadians(i*45 - heading);
                    float x = (float)Math.sin(angle), y = -(float)Math.cos(angle);
                    dialText(canvas,CARDINALS[i],x*106,y*106,i%2==0 ? 19 : 12,
                        i==0 ? primary : i%2==0 ? WHITE : MUTED);
                }
                canvas.save();
                canvas.rotate(-heading);
                segment.rewind();
                segment.moveTo(0,-92);
                segment.lineTo(-7,-76);
                segment.lineTo(7,-76);
                segment.close();
                paint.setColor(primary);
                canvas.drawPath(segment,paint);
                canvas.restore();
            }
            segment.rewind();
            segment.moveTo(-8,-161);
            segment.lineTo(8,-161);
            segment.lineTo(0,-145);
            segment.close();
            paint.setColor(live ? primary : MUTED);
            canvas.drawPath(segment,paint);
            dialText(canvas,live ? cardinal() : "—",0,-47,20,live ? primary : MUTED);
            paint.setTypeface(Typeface.MONOSPACE);
            dialText(canvas,live ? format("%03d°",Math.round(heading)%360) : "---°",0,0,49,WHITE);
            dialText(canvas,live ? northLabel() : "NO HEADING",0,46,12,MUTED);
            canvas.restore();
        }

        private void drawVibration(Canvas canvas, float w, float h) {
            boolean live = !Float.isNaN(vibration);
            String value = live ? String.format(Locale.US, gForce ? "%.3f" : "%.2f", gForce ? vibration / 9.80665f : vibration) : "--.--";
            watchDisplay(canvas, value, dp(3), h * .035f, w - dp(6), h * .45f, gForce ? "g" : ACCEL_UNITS);
            if (gForce) {
                float r = h * .135f;
                for (int i = 0; i < 32; i++) {
                    double a = i * Math.PI / 16;
                    dot(canvas,w/2+r*(float)Math.cos(a),h*.68f+r*(float)Math.sin(a),dp(1.5f),MUTED);
                }
                if (live) {
                    float scale = gain / Math.max(9.80665f, gain * vibration);
                    dot(canvas,w/2+r*axes[0]*scale,h*.68f-r*axes[1]*scale,dp(4),primary);
                }
                text(canvas,format("±%.2f g",1f/gain),w/2,h*.97f,MUTED,Paint.Align.CENTER);
                return;
            }
            trace(canvas, wave, waveAt, w, h * .49f, h * .61f, .01f);
            float left = dp(9), right = w - left;
            int lit = live ? Math.round(Math.min(20, vibration * gain)) : 0;
            for (int i = 0; i <= 20; i++) {
                dot(canvas, left + i * (right - left) / 20, h * .67f, dp(3),
                    live && i <= lit ? (i >= 15 ? primary : WHITE) : LINE);
            }
            text(canvas, "0", left, h * .85f, MUTED, Paint.Align.LEFT);
            text(canvas, gForce ? format("%.2f g", 20 / (gain * 9.80665)) : format("%.0f m/s²", 20f / gain), right, h * .85f, MUTED, Paint.Align.RIGHT);
        }

        private void drawExtra(Canvas canvas, float w, float h) {
            watchDisplay(canvas, extraValue(), dp(3), h*.15f, w-dp(6), h*.62f, extraUnit());
        }

        private void trace(Canvas c, float[] series, int start, float w, float top, float bottom, float floor) {
            float max = floor;
            for (float sample : series) max = Math.max(max, Math.abs(sample));
            paint.setStrokeWidth(dp(2));
            paint.setColor(WHITE);
            float previous = bottom;
            for (int i = 0; i < series.length; i++) {
                float y = bottom - (bottom-top)*series[(start+i)%series.length]/max;
                float step = (w-dp(8))/(series.length-1);
                if (i > 0) c.drawLine(dp(4)+(i-1)*step,previous,dp(4)+i*step,y,paint);
                previous = y;
            }
        }

        private void drawMotion(Canvas canvas, float w, float h) {
            float acceleration = motion.acceleration();
            boolean hasReading = !Float.isNaN(acceleration);
            String value = Float.isNaN(displayedSpeed) ? "--.-" : String.format(Locale.US, "%.1f", displayedSpeed * factors[speedUnit]);
            watchDisplay(canvas, value, dp(3), h * .035f, w - dp(6), h * .45f, units[speedUnit]);
            trace(canvas, trip.speeds, trip.index, w, h * .51f, h * .61f, 1);
            float left = dp(9), right = w - left;
            int lastLit = hasReading ? Math.round(Math.max(-1f, Math.min(1f, acceleration / 8f)) * 12) : 0;
            for (int tick = -12; tick <= 12; tick++) {
                float x = left + (tick + 12) * (right - left) / 24;
                boolean lit = hasReading && tick >= Math.min(0, lastLit) && tick <= Math.max(0, lastLit);
                dot(canvas, x, h * .67f, dp(tick == 0 ? 4 : 3), lit ? (tick < 0 ? primary : WHITE) : LINE);
            }
            text(canvas, "Slowing down", left, h * .85f, MUTED, Paint.Align.LEFT);
            text(canvas, "Speeding up", right, h * .85f, MUTED, Paint.Align.RIGHT);
        }

        private void drawLevel(Canvas canvas, float w, float h) {
            float x = w * .5f, y = h * .34f;
            float radius = Math.min(w * .35f, h * .28f);
            int count = Math.max(5, Math.round(radius / dp(12)));
            float step = radius / (count + .5f);
            int rows = edgeMode ? 1 : count;
            int cols = edgeMode ? 8 : count;
            for (int row = -rows; row <= rows; row++) {
                for (int col = -cols; col <= cols; col++) {
                    float dx = col * (edgeMode ? radius / 8 : step);
                    float dy = row * (edgeMode ? radius / 5 : step);
                    if (!edgeMode && Math.hypot(dx, dy) > radius - dp(4)) continue;
                    int tone = (row == 0 || col == 0) ? 0xff777777 : LINE;
                    dot(canvas, x + dx, y + dy, dp(1.5f), tone);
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
                dot(canvas, x + bx * factor, y + by * factor, dp(10), tilt <= .5f ? primary : WHITE);
            }
            String value = !haveLevel ? "--.-°" : String.format(Locale.US, "%.1f°", tilt);
            watchDisplay(canvas, value, w * .15f, h * .69f, w * .70f, h * .29f, null);
        }
    }
}
