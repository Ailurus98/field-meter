package app.fieldmeter.tools;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.util.StateSet;
import android.view.View;
import android.view.ViewGroup;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;

/** One stationary background shared by every lens in the activity. */
final class Glass extends Drawable {
    private final View viewport;
    private final float dp;
    private final boolean light;
    private final int accent;
    private boolean quiet;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private Bitmap image;
    private static String program;

    Glass(View viewport, boolean light, int accent) {
        this.viewport = viewport;
        this.light = light;
        this.accent = accent;
        dp = viewport.getResources().getDisplayMetrics().density;
        if (Build.VERSION.SDK_INT >= 33 && program == null) program = readShader(viewport.getContext());
    }

    boolean matches(boolean light, int accent) {
        return this.light == light && this.accent == accent;
    }

    // Outside the dashboard, keep the crests from competing with labels and graph lines.
    void setQuiet(boolean quiet) {
        if (this.quiet == quiet) return;
        this.quiet = quiet;
        invalidateSelf();
    }

    private static String readShader(Context context) {
        int id = context.getResources().getIdentifier("glass", "raw", context.getPackageName());
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                context.getResources().openRawResource(id)))) {
            StringBuilder source = new StringBuilder();
            String line;
            while ((line = in.readLine()) != null) source.append(line).append('\n');
            return source.toString();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    // Broad, overlapping bands with a narrow illuminated crest. Generate once at
    // low resolution so even a long list of panes only needs one small texture.
    @Override protected void onBoundsChange(Rect bounds) {
        if (bounds.isEmpty()) return;
        if (!light) {
            // A single black texel supplies both the viewport and all lens samples.
            if (image == null) image = Bitmap.createBitmap(new int[]{Color.BLACK}, 1, 1, Bitmap.Config.ARGB_8888);
            return;
        }
        int w = Math.max(1, Math.round(bounds.width() / (1.6f * dp)));
        int h = Math.max(1, Math.round(bounds.height() / (1.6f * dp)));
        int[] pixels = new int[w * h];
        int base = 0xffdce8fc;
        int blue = 0xff7198ef;
        int aqua = 0xff80edea;
        int violet = 0xffb39af4;
        int crest = 0xfff9ffff;
        for (int i = 0; i < w; i++) {
            float x = (i + 0.5f) / w;
            float a = 0.42f - 0.32f * x + 0.087f * (float)Math.sin(5.4f * x);
            float b = 0.58f + 0.26f * x - 0.12f * (float)Math.sin(4.6f * x);
            float c = 1.09f - 0.47f * x - 0.13f * (float)Math.sin(5.3f * x);
            for (int j = 0; j < h; j++) {
                float y = (j + 0.5f) / h;
                int color = mix(base, blue, band(y - a, 0.19f, 0.02f) * 0.82f);
                color = mix(color, aqua, band(y - a, 0.047f, 0.005f) * (0.35f + 0.61f * x));
                color = mix(color, crest, band(y - a, 0.008f, 0.002f) * (0.16f + 0.36f * x));
                color = mix(color, violet, band(y - b, 0.009f, 0.15f) * (0.97f - 0.64f * x));
                color = mix(color, blue, band(y - c, 0.008f, 0.13f) * (0.36f + 0.62f * x));
                color = mix(color, crest, band(y - c, 0.003f, 0.014f) * (0.09f + 0.29f * x));
                pixels[j * w + i] = color;
            }
        }
        image = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888);
    }

    private static float band(float offset, float above, float below) {
        float z = offset / (offset < 0 ? above : below);
        return 1f / (1f + z * z);
    }

    private static int mix(int a, int b, float t) {
        return Color.rgb(Math.round(Color.red(a) + t * (Color.red(b) - Color.red(a))),
            Math.round(Color.green(a) + t * (Color.green(b) - Color.green(a))),
            Math.round(Color.blue(a) + t * (Color.blue(b) - Color.blue(a))));
    }

    @Override public void draw(Canvas canvas) {
        if (image != null) canvas.drawBitmap(image, null, getBounds(), paint);
        if (light && quiet) canvas.drawColor(0x55f8faff);
    }
    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return paint.getAlpha() == 255 ? PixelFormat.OPAQUE : PixelFormat.TRANSLUCENT; }

    Drawable pane(int radius, boolean selected) {
        return new Pane(radius * dp, selected, false);
    }

    Drawable dialog(int radius) {
        return new Pane(radius * dp, false, true);
    }

    // Scrolling normally reuses display lists. Only the lenses need a new sampling origin.
    static void scroll(ViewGroup group) {
        if (Build.VERSION.SDK_INT < 33) return;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getBackground() instanceof Pane) child.invalidate();
            if (child instanceof ViewGroup) scroll((ViewGroup)child);
        }
    }

    private final class Pane extends Drawable {
        private final Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final RectF rect = new RectF();
        private final float radius;
        private final boolean selected;
        private final boolean dialog;
        private Shader fill, rim;
        private Lens lens;
        private ValueAnimator animator;
        private float x, y, pressure;
        private int opacity = 255;
        private boolean active;

        Pane(float radius, boolean selected, boolean dialog) {
            this.radius = radius;
            this.selected = selected;
            this.dialog = dialog;
        }

        @Override public void getOutline(Outline outline) {
            outline.setRoundRect(getBounds(), radius);
            outline.setAlpha(0.8f);
        }

        @Override public boolean isStateful() { return true; }
        @Override public void setHotspot(float x, float y) {
            this.x = x;
            this.y = y;
            if (active) invalidateSelf();
        }
        @Override protected boolean onStateChange(int[] state) {
            boolean down = StateSet.stateSetMatches(PRESSED, state)
                || StateSet.stateSetMatches(FOCUSED, state);
            if (active == down) return false;
            active = down;
            if (animator != null) animator.cancel();
            animator = ValueAnimator.ofFloat(pressure, active ? 1f : 0f);
            animator.setDuration(active ? 100 : 240);
            animator.addUpdateListener(a -> {
                pressure = (float)a.getAnimatedValue();
                invalidateSelf();
            });
            animator.start();
            return true;
        }

        @Override protected void onBoundsChange(Rect bounds) {
            rect.set(bounds);
            x = rect.centerX();
            y = rect.centerY();
            fill = rim = null;
        }

        @Override public void draw(Canvas canvas) {
            if (rect.isEmpty()) return;
            brush.setStyle(Paint.Style.FILL);
            brush.setAlpha(opacity);
            // Dialogs live in another window. Let the system blur show through there.
            if (Build.VERSION.SDK_INT >= 33 && image != null && canvas.isHardwareAccelerated()
                    && getCallback() instanceof View) {
                View host = (View)getCallback();
                if (host.getRootView() == viewport.getRootView()) {
                    // Ignore temporary entry/press transforms in the cached display list.
                    int left = 0, top = 0;
                    while (host != viewport && host.getParent() instanceof View) {
                        left += host.getLeft();
                        top += host.getTop();
                        host = (View)host.getParent();
                        left -= host.getScrollX();
                        top -= host.getScrollY();
                    }
                    if (lens == null || lens.texture != image) lens = new Lens();
                    brush.setShader(lens.shader(rect, radius, selected, left, top, x, y, pressure));
                    canvas.drawRoundRect(rect, radius, radius, brush);
                    return;
                }
            }
            drawTranslucent(canvas);
        }

        private void drawTranslucent(Canvas canvas) {
            if (fill == null) {
                int base = selected ? accent : light ? 0xfff7fbff : 0xff212124;
                int top = mix(base, Color.WHITE, light ? 0.03f : 0.075f);
                int alpha = dialog ? 255 : selected ? 246 : light ? 187 : 172;
                fill = new LinearGradient(0, 0, rect.width() * 0.5f, rect.height(),
                    new int[]{(top & 0xffffff) | (alpha << 24), (base & 0xffffff) | (alpha << 24),
                        (mix(base, Color.BLACK, 0.05f) & 0xffffff) | (alpha << 24)},
                    new float[]{0, 0.58f, 1}, Shader.TileMode.CLAMP);
                rim = new LinearGradient(0, 0, rect.width(), rect.height(),
                    new int[]{0x60ffffff, 0x1cffffff, 0x18a2b6de, 0x48ffffff}, null, Shader.TileMode.CLAMP);
            }
            brush.setShader(fill);
            canvas.drawRoundRect(rect, radius, radius, brush);
            brush.setStyle(Paint.Style.STROKE);
            brush.setStrokeWidth(dp);
            brush.setShader(rim);
            rect.inset(dp / 2, dp / 2);
            canvas.drawRoundRect(rect, radius - dp / 2, radius - dp / 2, brush);
            rect.inset(-dp / 2, -dp / 2);
            if (pressure > 0) {
                brush.setShader(null);
                brush.setStyle(Paint.Style.FILL);
                brush.setColor(light ? Color.BLACK : Color.WHITE);
                brush.setAlpha(Math.round(pressure * 20));
                canvas.drawRoundRect(rect, radius, radius, brush);
            }
        }

        @Override public void setAlpha(int alpha) { opacity = alpha; invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { brush.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static final int[] PRESSED = {android.R.attr.state_pressed};
    private static final int[] FOCUSED = {android.R.attr.state_focused};

    // Keep RuntimeShader references out of the classes loaded on Android 6-12.
    private final class Lens {
        final Bitmap texture = image;
        final RuntimeShader shader = new RuntimeShader(program);

        Lens() {
            BitmapShader sample = new BitmapShader(texture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            sample.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
            shader.setInputShader("scene", sample);
            shader.setFloatUniform("dp", dp);
            shader.setFloatUniform("light", light ? 1f : 0f);
            shader.setFloatUniform("quiet", quiet ? 1f : 0f);
            shader.setFloatUniform("scale", texture.getWidth() / (float)viewport.getWidth(),
                texture.getHeight() / (float)viewport.getHeight());
            shader.setFloatUniform("accent", Color.red(accent) / 255f, Color.green(accent) / 255f,
                Color.blue(accent) / 255f);
        }

        Shader shader(RectF rect, float radius, boolean selected, float left, float top,
                      float x, float y, float pressure) {
            shader.setFloatUniform("size", rect.width(), rect.height());
            shader.setFloatUniform("radius", Math.min(radius, Math.min(rect.width(), rect.height()) / 2));
            shader.setFloatUniform("selected", selected ? 1f : 0f);
            shader.setFloatUniform("origin", left, top);
            shader.setFloatUniform("touch", x, y);
            shader.setFloatUniform("pressure", pressure);
            return shader;
        }
    }
}
