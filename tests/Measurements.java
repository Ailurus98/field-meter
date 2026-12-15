package app.fieldmeter.tools;

public final class Measurements {
    static void near(double value, double expected, double tolerance) {
        if (!(Math.abs(value-expected) <= tolerance)) throw new AssertionError(value+" vs "+expected);
    }
    public static void main(String[] args) throws java.io.IOException {
        short[] tone = new short[4096];
        for (int i=0;i<tone.length;i++) tone[i]=(short)(16384*Math.sin(2*Math.PI*i/32));
        Spectrum frame=Spectrum.analyze(tone,tone.length,32000);
        near(frame.frequency,1000,0);
        near(frame.weighted,.125,.001);
        for (int i=0;i<tone.length;i++) tone[i]=(short)(16384*Math.sin(2*Math.PI*i/320));
        near(10*Math.log10(Spectrum.analyze(tone,tone.length,32000).weighted/.125),-19.1,.3);
        float[][] axes=new float[3][128];
        for (int i=0;i<128;i++) axes[2][i]=(float)Math.sin(2*Math.PI*i/8);
        near(Spectrum.axisPeak(axes,96),12,0);
        GpsAcceleration gps=new GpsAcceleration();
        gps.accept(1000000000L,10);
        gps.accept(2000000000L,13);
        near(gps.acceleration(),3,0);
        gps.accept(3000000000L,9);
        near(gps.acceleration(),-4,0);
        near(gps.peak(),4,0);
        gps.accept(9000000000L,0);
        if (!Float.isNaN(gps.acceleration())) throw new AssertionError("stale speed");
        Trip trip=new Trip();
        trip.add(1000000000L,10);
        trip.add(2000000000L,14);
        trip.add(2000000000L,14);
        trip.add(1500000000L,30);
        trip.add(3000000000L,10);
        trip.add(9000000000L,0);
        near(trip.distance,24,0);
        near(trip.average(),12,0);
        near(trip.maximum,14,0);
        Series graph = new Series();
        graph.add(1000, Float.NaN);
        graph.add(1200, Float.POSITIVE_INFINITY);
        near(graph.size, 0, 0);
        graph.add(2000, -10);
        graph.add(2100, -3);
        graph.add(2150, -8);
        near(graph.size, 1, 0);
        near(graph.values[0], -3, 0);
        for (int i=0; i<Series.LIMIT; i++) graph.add(3000+i*1000, -20-i);
        Series restored = Series.decode(graph.encode());
        near(restored.size, Series.LIMIT, 0);
        near(restored.high, -3, 0);
        near(restored.highTime, 2100, 0);
        near(restored.values[0], -20, 0);
        near(restored.times[0], 3000, 0);
        restored.add(999000, 0);
        near(restored.high, 0, 0);
        System.out.println("Signal, trip and record tests passed");
    }
}
