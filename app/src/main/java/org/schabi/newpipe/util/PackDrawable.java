package org.schabi.newpipe.util;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** Window background for a Prism theme pack: gradient sky, optional drift and particles. */
public final class PackDrawable extends Drawable implements Runnable {
    private static final long FRAME_MILLIS = 50;

    private final PrismThemes.Spec spec;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final long start = SystemClock.uptimeMillis();
    private final float[] stops;
    private final float density;
    private boolean running;

    public PackDrawable(final PrismThemes.Spec spec, final float density) {
        this.spec = spec;
        this.density = density;
        final int n = Math.max(spec.sky.length, 2);
        stops = new float[n];
        for (int i = 0; i < n; i++) {
            stops[i] = i / (float) (n - 1);
        }
    }

    private static int blend(final int a, final int b, final float t) {
        return Color.argb(
                (int) (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * t),
                (int) (Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    @Override
    public void draw(@NonNull final Canvas c) {
        final int w = getBounds().width();
        final int h = getBounds().height();
        if (w <= 0 || h <= 0) {
            return;
        }
        final float t = (SystemClock.uptimeMillis() - start) / 1000f;
        int[] colors = spec.sky;
        if (spec.drift != null) {
            // Slide a window through the drift colours, wrapping around.
            final int n = spec.drift.length;
            final float pos = (t / spec.driftSeconds) * n;
            colors = new int[3];
            for (int k = 0; k < 3; k++) {
                final float p = pos + k * 0.5f;
                final int a = ((int) p) % n;
                colors[k] = blend(spec.drift[a], spec.drift[(a + 1) % n], p - (int) p);
            }
        }
        float[] st = stops;
        if (colors.length != stops.length) {
            st = new float[colors.length];
            for (int i = 0; i < st.length; i++) {
                st[i] = i / (float) (st.length - 1);
            }
        }
        paint.setShader(new LinearGradient(0, 0, w * 0.35f, h, colors, st,
                Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, paint);
        paint.setShader(null);
        if (spec.drift != null && spec.dim > 0f) {
            paint.setColor(Color.argb((int) (spec.dim * 255), 0, 0, 0));
            c.drawRect(0, 0, w, h, paint);
        }
        if (spec.particles != null) {
            drawParticles(c, w, h, t);
        }
        if ((spec.drift != null || spec.particles != null) && !running) {
            running = true;
            scheduleSelf(this, SystemClock.uptimeMillis() + FRAME_MILLIS);
        }
    }

    private void drawParticles(final Canvas c, final int w, final int h, final float t) {
        final String kind = spec.particles;
        final boolean rain = "rain".equals(kind);
        final float phase = (t / (rain ? 3f : 20f)) % 1f;
        for (int i = 0; i < spec.particleCount; i++) {
            final float a = ((i * 7919 + 13) % 997) / 997f;
            final float b = ((i * 104729 + 7) % 991) / 991f;
            final float cc = (int) ((i * 15485863L + 3) % 983) / 983f;
            final int loops = rain ? 1 : 1 + (int) (cc * 2);
            final float f = (phase * loops + a) % 1f;
            final float x0 = b * w;
            switch (kind) {
                case "bubbles" -> {
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(1.5f * density);
                    paint.setColor(Color.argb(140, 255, 255, 255));
                    c.drawCircle(x0 + (float) Math.sin(f * 6.28f) * 12f * density,
                            h * (1.05f - f * 1.2f), (3f + cc * 9f) * density, paint);
                }
                case "snow" -> {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(Color.argb((int) ((0.4f + 0.5f * cc) * 255), 255, 255, 255));
                    c.drawCircle(x0 + (float) Math.sin(f * 6.28f) * 14f * density,
                            h * (f * 1.1f - 0.05f), (1.5f + cc * 3f) * density, paint);
                }
                case "rain" -> {
                    final float y = h * (f * 1.3f - 0.15f);
                    final float len = (18f + cc * 30f) * density;
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(1.5f * density);
                    paint.setColor(Color.argb(115, 255, 255, 255));
                    c.drawLine(x0, y, x0 - len * 0.1f, y + len, paint);
                }
                case "petals" -> {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(Color.argb(204, 255, 143, 182));
                    final float px = x0 + f * 40f * density;
                    final float py = h * (f * 1.1f - 0.05f);
                    oval.set(px, py, px + 8f * density, py + 11f * density);
                    c.drawOval(oval, paint);
                }
                default -> {
                    paint.setStyle(Paint.Style.FILL);
                    final float al = 0.15f + 0.85f * Math.abs((float) Math.sin((f + a) * 6.28f));
                    paint.setColor(Color.argb((int) (al * 255), 255, 255, 255));
                    c.drawCircle(x0, a * h, (0.8f + cc * 1.6f) * density, paint);
                }
            }
        }
        paint.setStyle(Paint.Style.FILL);
    }

    @Override
    public void run() {
        running = false;
        invalidateSelf();
    }

    @Override
    public boolean setVisible(final boolean visible, final boolean restart) {
        final boolean changed = super.setVisible(visible, restart);
        if (!visible) {
            unscheduleSelf(this);
            running = false;
        } else {
            invalidateSelf();
        }
        return changed;
    }

    @Override
    public void setAlpha(final int alpha) {
        paint.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(@Nullable final ColorFilter colorFilter) {
        paint.setColorFilter(colorFilter);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.OPAQUE;
    }
}
