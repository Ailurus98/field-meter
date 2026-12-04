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
import android.media.*;
import android.net.Uri;
import android.os.Bundle;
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
    private final ExecutorService audioWorker = Executors.newSingleThreadExecutor();
    private final Typeface mono = Typeface.create("monospace", Typeface.NORMAL);
    private final float[] history = new float[40];
    private final float[] gravity = new float[3];
    private LinearLayout root, body;
    private TextView soundTab, levelTab, status, metricOne, metricTwo, note, mainButton, auxButton;
    private InstrumentView instrument;
    private SensorManager sensors;
    private Sensor gravitySensor;
    private SharedPreferences prefs;
    private boolean levelMode, edgeMode, haveGravity, haveLevel, foreground, micActive, startAfterPermission;
    private float rawX, rawY, angleX, angleY, zeroX, zeroY, zeroEdge;
    private int historyAt, samples;
    private float current = Float.NaN, peak = Float.NaN, offset = Float.NaN;
    private double energy;
    private volatile int captureGeneration;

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
        levelMode = state != null && state.getBoolean("level");
        sensors = getSystemService(SensorManager.class);
        gravitySensor = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY);
        if (gravitySensor == null) gravitySensor = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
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
        soundTab = button("Sound", () -> selectMode(false));
        levelTab = button("Level", () -> selectMode(true));
        addPair(tabs, soundTab, levelTab, dp(48));
        root.addView(tabs);
        gap(root, 16);
        body = column();
        root.addView(body);
        showMode();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putBoolean("level", levelMode);
        super.onSaveInstanceState(out);
    }

    @Override protected void onResume() {
        super.onResume();
        foreground = true;
        if (startAfterPermission && !levelMode) startMic();
        startAfterPermission = false;
        watchLevel();
    }

    @Override protected void onPause() {
        foreground = false;
        stopMic();
        sensors.unregisterListener(this);
        if (levelMode) {
            haveLevel = false;
            haveGravity = false;
            refresh();
        }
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

    private void selectMode(boolean level) {
        if (level == levelMode) return;
        stopMic();
        sensors.unregisterListener(this);
        haveGravity = false;
        haveLevel = false;
        levelMode = level;
        showMode();
        watchLevel();
    }

    private void watchLevel() {
        if (foreground && levelMode && gravitySensor != null) {
            if (!sensors.registerListener(this, gravitySensor, SensorManager.SENSOR_DELAY_UI)) {
                gravitySensor = null;
                refresh();
            }
        }
    }

    private void showMode() {
        styleButton(soundTab, !levelMode);
        styleButton(levelTab, levelMode);
        soundTab.setSelected(!levelMode);
        levelTab.setSelected(levelMode);
        body.removeAllViews();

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

        LinearLayout metrics = row();
        metricOne = label("", 14, WHITE, true);
        metricTwo = label("", 14, WHITE, true);
        addPair(metrics, metricCard(metricOne, levelMode ? "X TILT" : "AVERAGE"),
            metricCard(metricTwo, levelMode ? "Y / EDGE TILT" : "PEAK"), -2);
        body.addView(metrics);
        gap(body, 14);
        LinearLayout actions = row();
        mainButton = button("", () -> {
            if (levelMode) zeroLevel(); else if (micActive) stopMic(); else requestMic();
        });
        auxButton = button("", () -> {
            if (levelMode) clearZero(); else calibrateSound();
        });
        styleButton(mainButton, true);
        addPair(actions, mainButton, auxButton, dp(49));
        body.addView(actions);
        gap(body, 8);
        if (!levelMode) {
            TextView reset = button("Reset readings", () -> {
                resetSound();
                refresh();
            });
            body.addView(reset, new LinearLayout.LayoutParams(-1, dp(46)));
            gap(body, 9);
        }
        note = label("", 12, MUTED, false);
        note.setPadding(dp(2), dp(1), dp(2), dp(2));
        note.setLineSpacing(dp(2), 1);
        body.addView(note);
        refresh();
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
        if (levelMode) {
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
            if (grants[0] == PackageManager.PERMISSION_GRANTED && !levelMode) {
                if (foreground) startMic(); else startAfterPermission = true;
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
        if (!levelMode || !foreground) return;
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

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }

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
            if (levelMode) drawLevel(canvas, width, height);
            else drawSound(canvas, width, height);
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
            if (glyph == '-') return .52f;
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
            } else if (glyph == '-') {
                drawSegment(canvas, .04f, .50f, .41f, false, true);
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
