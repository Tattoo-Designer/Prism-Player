package org.schabi.newpipe.util;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Window backgrounds for the Prism look: a few rich solid colors and one that drifts slowly
 * through the spectrum.
 */
public final class SceneDrawable extends Drawable implements Runnable {
    public static final int INK = 0;
    public static final int ROSE = 1;
    public static final int MINT = 2;
    public static final int AURORA = 3;

    private static final long FRAME_MILLIS = 100;
    /** Seconds for the aurora to go once around the color wheel. */
    private static final float AURORA_CYCLE_SECONDS = 90f;

    private final int style;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final long start = SystemClock.uptimeMillis();
    private final float[] hsv = new float[3];
    private boolean running;

    public SceneDrawable(final int style) {
        this.style = style;
    }

    private int hsv(final float hue, final float sat, final float value) {
        hsv[0] = ((hue % 360f) + 360f) % 360f;
        hsv[1] = sat;
        hsv[2] = value;
        return Color.HSVToColor(hsv);
    }

    private void vertical(final Canvas c, final int w, final int h, final int top,
                          final int bottom) {
        paint.setShader(new LinearGradient(0, 0, 0, h, top, bottom, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, paint);
        paint.setShader(null);
    }

    @Override
    public void draw(@NonNull final Canvas c) {
        final int w = getBounds().width();
        final int h = getBounds().height();
        if (w <= 0 || h <= 0) {
            return;
        }
        switch (style) {
            case INK -> {
                vertical(c, w, h, 0xFF0C0D1A, 0xFF0A0B16);
                paint.setShader(new RadialGradient(w * 0.2f, h * 0.15f, w * 0.9f,
                        0xFF2B2A5A, 0x000C0D1A, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, w, h, paint);
                paint.setShader(null);
            }
            case ROSE -> vertical(c, w, h, 0xFF4A1238, 0xFFB65A74);
            case MINT -> vertical(c, w, h, 0xFF07302F, 0xFF3FB89B);
            default -> {
                final float t = (SystemClock.uptimeMillis() - start) / 1000f;
                final float hue = t / AURORA_CYCLE_SECONDS * 360f;
                vertical(c, w, h, hsv(hue, 0.65f, 0.38f), hsv(hue + 70f, 0.6f, 0.5f));
                paint.setShader(new RadialGradient(w * (0.5f + 0.35f
                        * (float) Math.sin(t / 25f)), h * 0.25f, w * 0.9f,
                        (0x55 << 24) | (hsv(hue + 140f, 0.5f, 0.9f) & 0xFFFFFF),
                        0x00000000, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, w, h, paint);
                paint.setShader(null);
                if (!running) {
                    running = true;
                    scheduleSelf(this, SystemClock.uptimeMillis() + FRAME_MILLIS);
                }
            }
        }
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
