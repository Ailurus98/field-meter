package app.fieldmeter.tools;

final class GpsAcceleration {
    static final long FIX_TIMEOUT_MS = 4000;
    private static final long MIN_INTERVAL_NS = 500_000_000L;
    private static final long MAX_INTERVAL_NS = FIX_TIMEOUT_MS * 1_000_000L;
    private long lastFix;
    private float speed = Float.NaN;
    private float acceleration = Float.NaN;
    private float peak = Float.NaN;

    boolean accept(long fixTime, float metersPerSecond) {
        if (fixTime <= 0 || !(metersPerSecond >= 0) || Float.isInfinite(metersPerSecond)) return false;
        long interval = fixTime - lastFix;
        if (lastFix != 0 && interval < MIN_INTERVAL_NS) return false;
        acceleration = lastFix != 0 && interval <= MAX_INTERVAL_NS
            ? (metersPerSecond - speed) / (interval / 1_000_000_000f)
            : Float.NaN;
        speed = metersPerSecond;
        lastFix = fixTime;
        if (!Float.isNaN(acceleration)) {
            peak = Float.isNaN(peak) ? Math.abs(acceleration) : Math.max(peak, Math.abs(acceleration));
        }
        return true;
    }

    void clearFix() {
        lastFix = 0;
        speed = Float.NaN;
        acceleration = Float.NaN;
    }

    void resetPeak() {
        peak = Float.NaN;
    }

    float speed() { return speed; }
    float acceleration() { return acceleration; }
    float peak() { return peak; }
}
