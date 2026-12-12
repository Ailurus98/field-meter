package app.fieldmeter.tools;

final class Trip {
    final float[] speeds = new float[40];
    int index;
    double distance, seconds;
    float maximum, previous;
    long last;
    void breakSeries() { last = 0; }
    double average() { return seconds == 0 ? 0 : distance/seconds; }
    void add(long time, float speed) {
        if (time <= last) return;
        double elapsed = (time-last)/1e9;
        if (last > 0 && elapsed > 0 && elapsed <= 4) {
            distance += elapsed*(speed+previous)/2;
            seconds += elapsed;
        }
        previous = speed;
        last = time;
        maximum = Math.max(maximum,speed);
        speeds[index] = speed;
        index = (index+1)%speeds.length;
    }
}
