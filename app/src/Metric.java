package app.fieldmeter.tools;

enum Metric {
    SPL("Sound", "dB SPL"), MEAN("Sound average", "dB SPL"), MIN("Sound minimum", "dB SPL"),
    DBA("A-weighted sound", "dBA"), A_MEAN("Weighted average", "dBA"), A_MIN("Weighted minimum", "dBA"),
    TONE("Dominant tone", "Hz"),
    SHAKE("Vibration", "m/s²"), G("G-force", "g"), FREQUENCY("Vibration frequency", "Hz"),
    VX("Vibration X", "m/s²"), VY("Vibration Y", "m/s²"), VZ("Vibration Z", "m/s²"),
    TILT("Surface tilt", "°"), X("Tilt X", "°"), Y("Tilt Y", "°"), EDGE("Edge tilt", "°"),
    ANGLE("Relative angle", "°"), ALTITUDE("GPS altitude", "m"),
    SPEED("GPS speed", "m/s"), AVERAGE("Trip average", "m/s"), ACCEL("Acceleration", "m/s²"),
    MAGNITUDE("Acceleration magnitude", "m/s²"), DISTANCE("Trip distance", "km"), TIME("Trip time", "s"),
    NORTH("Magnetic heading", "°"), TRUE("True heading", "°"), LIGHT("Light", "lux"), BACK_LIGHT("Back light", "lux"),
    FIELD("Magnetic field", "µT"), MX("Field X", "µT"), MY("Field Y", "µT"), MZ("Field Z", "µT"),
    VISIBLE("Visible satellites", "satellites"), USED("Used in fix", "satellites"),
    SIGNAL("Strongest signal", "dB-Hz"), ACCURACY("Horizontal uncertainty", "m");

    final String title, unit;
    Metric(String title, String unit) {
        this.title = title;
        this.unit = unit;
    }
}
