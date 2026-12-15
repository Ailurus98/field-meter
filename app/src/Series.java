package app.fieldmeter.tools;

import java.io.*;

/** One maximum per active second, ordered by arrival. The lifetime high never rolls off. */
final class Series {
    static final int LIMIT = 120;
    final long[] times = new long[LIMIT];
    final float[] values = new float[LIMIT];
    int size;
    float high = Float.NaN;
    long highTime;

    boolean add(long time, float value) {
        if (Float.isNaN(value) || Float.isInfinite(value)) return false;
        if (size == 0 || value > high) {
            high = value;
            highTime = time;
        }
        if (size > 0 && times[size-1]/1000 == time/1000) {
            if (value <= values[size-1]) return false;
            size--;
        }
        if (size == LIMIT) {
            System.arraycopy(times, 1, times, 0, LIMIT-1);
            System.arraycopy(values, 1, values, 0, LIMIT-1);
            size--;
        }
        times[size] = time;
        values[size++] = value;
        return true;
    }

    byte[] encode() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeFloat(high);
            out.writeLong(highTime);
            out.writeInt(size);
            for (int i = 0; i < size; i++) {
                out.writeLong(times[i]);
                out.writeFloat(values[i]);
            }
        } catch (IOException impossible) { throw new AssertionError(impossible); }
        return bytes.toByteArray();
    }

    static Series decode(byte[] data) throws IOException {
        Series series = new Series();
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            series.high = in.readFloat();
            series.highTime = in.readLong();
            series.size = in.readInt();
            if (series.size < 0 || series.size > LIMIT) throw new IOException();
            for (int i = 0; i < series.size; i++) {
                series.times[i] = in.readLong();
                series.values[i] = in.readFloat();
            }
        }
        return series;
    }
}
