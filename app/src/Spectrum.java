package app.fieldmeter.tools;

final class Spectrum {
    final float[] bands = new float[48];
    float frequency = Float.NaN;
    double weighted;

    static Spectrum analyze(short[] samples, int count, int rate) {
        Spectrum result = new Spectrum();
        int n = Integer.highestOneBit(count);
        if (n < 2) {
            result.weighted = 1e-10;
            return result;
        }
        double[] real = new double[n];
        for (int i = 0; i < n; i++) real[i] = samples[count-n+i] / 32768.0;
        double[] powers = transform(real);
        int strongest = 0;
        for (int k = 1; k <= n/2; k++) {
            double hz = (double)rate*k/n;
            result.weighted += powers[k]*weight(hz);
            if (hz < 20 || hz > 20000) continue;
            int band = Math.min(47, (int)(16*Math.log10(hz/20)));
            result.bands[band] += powers[k];
            if (powers[k] > powers[strongest]) strongest = k;
        }
        for (int i = 0; i < result.bands.length; i++)
            result.bands[i] = (float)Math.max(0, 90 + 10*Math.log10(result.bands[i]));
        result.weighted = Math.max(1e-10, result.weighted);
        if (powers[strongest] > 1e-9) result.frequency = (float)rate*strongest/n;
        return result;
    }

    private static double weight(double hz) {
        double f = hz*hz;
        double top = 12194.0*12194;
        double ratio = top*f*f/((f+20.6*20.6)*Math.sqrt((f+107.7*107.7)*(f+737.9*737.9))*(f+top));
        return ratio*ratio*Math.pow(10,.2);
    }

    static float axisPeak(float[][] axes, double rate) {
        int n = axes[0].length;
        double[] total = new double[n/2+1];
        for (float[] axis : axes) {
            double[] input = new double[n];
            for (int i = 0; i < n; i++) input[i] = axis[i];
            double[] power = transform(input);
            for (int i = 1; i < total.length; i++) total[i] += power[i];
        }
        int best = 0;
        for (int i = 1; i < total.length; i++) if (total[i] > total[best]) best = i;
        return total[best] > 1e-5 ? (float)(best*rate/n) : Float.NaN;
    }

    // Hann window followed by a radix-2 FFT. Normalize for single-sided mean-square power.
    private static double[] transform(double[] real) {
        int n = real.length;
        double[] imag = new double[n];
        double mean = 0;
        for (double value : real) mean += value/n;
        for (int i = 0; i < n; i++)
            real[i] = (real[i]-mean)*(.5-.5*Math.cos(2*Math.PI*i/n));
        for (int i = 0; i < n; i++) {
            int j = Integer.reverse(i) >>> (32-Integer.numberOfTrailingZeros(n));
            if (i < j) {
                double temp = real[j];
                real[j] = real[i];
                real[i] = temp;
            }
        }
        for (int width = 2; width <= n; width *= 2) {
            for (int k = 0; k < width/2; k++) {
                double angle = -2*Math.PI*k/width;
                double c = Math.cos(angle), s = Math.sin(angle);
                for (int i = k; i < n; i += width) {
                    int j = i+width/2;
                    double a = c*real[j]-s*imag[j], b = s*real[j]+c*imag[j];
                    real[j] = real[i]-a;
                    imag[j] = imag[i]-b;
                    real[i] += a;
                    imag[i] += b;
                }
            }
        }
        double[] power = new double[n/2+1];
        for (int k = 1; k <= n/2; k++)
            power[k] = (real[k]*real[k]+imag[k]*imag[k])*(k == n/2 ? 1 : 2)/(.375*n*n);
        return power;
    }
}
