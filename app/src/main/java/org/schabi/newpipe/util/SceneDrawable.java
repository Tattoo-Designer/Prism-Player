package org.schabi.newpipe.util;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Random;

/**
 * An animated scene (city at night, grassy plain, moonlit garden) drawn in code, used as the
 * window background behind the glass panels.
 */
public final class SceneDrawable extends Drawable implements Runnable {
    public static final int CITY = 0;
    public static final int PLAIN = 1;
    public static final int GARDEN = 2;

    private static final long FRAME_MILLIS = 40;

    private final int scene;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Random random = new Random(7);
    private final long start = SystemClock.uptimeMillis();
    private boolean running;

    private float[] bx;
    private float[] bw;
    private float[] bh;
    private float[] phase;
    private float[] rainX;
    private float[] rainY;
    private float[] rainV;
    private float[] cloudX;
    private float[] cloudY;
    private float[] cloudR;
    private float[] flyX;
    private float[] flyY;
    private float[] flyP;
    private float[] starX;
    private float[] starY;
    private float[] starP;
    private int lastW;
    private int lastH;

    public SceneDrawable(final int scene) {
        this.scene = scene;
    }

    private float rnd() {
        return random.nextFloat();
    }

    private void init(final int w, final int h) {
        lastW = w;
        lastH = h;
        final int n = 14;
        bx = new float[n];
        bw = new float[n];
        bh = new float[n];
        phase = new float[n];
        float px = 0;
        for (int i = 0; i < n; i++) {
            bw[i] = w * (0.07f + rnd() * 0.1f);
            bh[i] = h * (0.22f + rnd() * 0.35f);
            bx[i] = px;
            phase[i] = rnd() * 9;
            px += bw[i] + 3;
        }
        rainX = new float[70];
        rainY = new float[70];
        rainV = new float[70];
        for (int i = 0; i < 70; i++) {
            rainX[i] = rnd() * w;
            rainY[i] = rnd() * h;
            rainV[i] = 6 + rnd() * 8;
        }
        cloudX = new float[4];
        cloudY = new float[4];
        cloudR = new float[4];
        for (int i = 0; i < 4; i++) {
            cloudX[i] = rnd() * w;
            cloudY[i] = h * (0.06f + rnd() * 0.2f);
            cloudR[i] = w * (0.05f + rnd() * 0.05f);
        }
        flyX = new float[26];
        flyY = new float[26];
        flyP = new float[26];
        for (int i = 0; i < 26; i++) {
            flyX[i] = rnd() * w;
            flyY[i] = h * (0.45f + rnd() * 0.5f);
            flyP[i] = rnd() * 9;
        }
        starX = new float[50];
        starY = new float[50];
        starP = new float[50];
        for (int i = 0; i < 50; i++) {
            starX[i] = rnd() * w;
            starY[i] = rnd() * h * 0.5f;
            starP[i] = rnd() * 9;
        }
    }

    private void fillGradient(final Canvas c, final int w, final int h, final int top,
                              final int mid, final int bottom) {
        paint.setShader(new LinearGradient(0, 0, 0, h, new int[] {top, mid, bottom},
                new float[] {0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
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
        if (bx == null || w != lastW || h != lastH) {
            init(w, h);
        }
        final float t = (SystemClock.uptimeMillis() - start) / 1000f;
        paint.setStyle(Paint.Style.FILL);
        switch (scene) {
            case CITY -> drawCity(c, w, h, t);
            case PLAIN -> drawPlain(c, w, h, t);
            default -> drawGarden(c, w, h, t);
        }
        // Slight dimming keeps text on the glass readable.
        paint.setColor(0x4D000000);
        c.drawRect(0, 0, w, h, paint);
        if (!running) {
            running = true;
            scheduleSelf(this, SystemClock.uptimeMillis() + FRAME_MILLIS);
        }
    }

    @Override
    public void run() {
        running = false;
        invalidateSelf();
    }

    private void drawCity(final Canvas c, final int w, final int h, final float t) {
        fillGradient(c, w, h, 0xFF1A0B4D, 0xFF6A1B8C, 0xFFFF5A8A);
        for (int i = 0; i < bx.length; i++) {
            paint.setColor(0xFF0A0720);
            c.drawRect(bx[i], h - bh[i], bx[i] + bw[i], h, paint);
            for (float yy = h - bh[i] + 12; yy < h - 12; yy += 26) {
                for (float xx = bx[i] + 8; xx < bx[i] + bw[i] - 12; xx += 20) {
                    final boolean on = Math.sin(t * 0.8 + xx * 7.3 + yy * 3.1 + phase[i]) > 0.1;
                    if (on) {
                        paint.setColor(((int) (xx * 3 + yy)) % 5 != 0 ? 0xFFFFD27A : 0xFF6FE3FF);
                    } else {
                        paint.setColor(0xFF1B1440);
                    }
                    c.drawRect(xx, yy, xx + 8, yy + 13, paint);
                }
            }
        }
        paint.setColor(0x59B4C8FF);
        paint.setStrokeWidth(2f);
        for (int i = 0; i < rainX.length; i++) {
            rainY[i] += rainV[i];
            rainX[i] -= 1.5f;
            if (rainY[i] > h) {
                rainY[i] = -20;
                rainX[i] = rnd() * w;
            }
            c.drawLine(rainX[i], rainY[i], rainX[i] + 1.5f, rainY[i] - 18, paint);
        }
        paint.setShader(new LinearGradient(0, h * 0.6f, 0, h, 0x00FF5AAA, 0x59FF5AAA,
                Shader.TileMode.CLAMP));
        c.drawRect(0, h * 0.6f, w, h, paint);
        paint.setShader(null);
    }

    private void drawPlain(final Canvas c, final int w, final int h, final float t) {
        fillGradient(c, w, h, 0xFF58B8FF, 0xFFBFE8FF, 0xFFE6F6FF);
        paint.setColor(0xFFFFF7B0);
        c.drawCircle(w * 0.8f, h * 0.1f, w * 0.09f, paint);
        paint.setColor(0xE6FFFFFF);
        for (int i = 0; i < cloudX.length; i++) {
            cloudX[i] += 0.6f;
            if (cloudX[i] > w + cloudR[i] * 4) {
                cloudX[i] = -cloudR[i] * 4;
            }
            for (int k = 0; k < 4; k++) {
                c.drawCircle(cloudX[i] + k * cloudR[i] * 0.8f, cloudY[i] + (k % 2) * 8,
                        cloudR[i], paint);
            }
        }
        paint.setColor(0xFF4FA84A);
        path.reset();
        path.moveTo(0, h * 0.62f);
        path.quadTo(w * 0.3f, h * 0.5f, w * 0.6f, h * 0.62f);
        path.quadTo(w * 0.85f, h * 0.7f, w, h * 0.58f);
        path.lineTo(w, h);
        path.lineTo(0, h);
        path.close();
        c.drawPath(path, paint);
        paint.setColor(0xFF2F8A3A);
        path.reset();
        path.moveTo(0, h * 0.74f);
        path.quadTo(w * 0.5f, h * 0.62f, w, h * 0.76f);
        path.lineTo(w, h);
        path.lineTo(0, h);
        path.close();
        c.drawPath(path, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(4f);
        paint.setColor(0xFF1F7A35);
        for (int i = 0; i < 70; i++) {
            final float x = i / 70f * w;
            final float bladeH = h * (0.03f + 0.025f * ((i * 37) % 10) / 10f);
            final float sway = (float) Math.sin(t * 1.6 + i * 0.7 + x * 0.02) * 18;
            path.reset();
            path.moveTo(x, h);
            path.quadTo(x + sway * 0.4f, h - bladeH * 0.6f, x + sway, h - bladeH);
            c.drawPath(path, paint);
        }
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawGarden(final Canvas c, final int w, final int h, final float t) {
        fillGradient(c, w, h, 0xFF050A2A, 0xFF142A5C, 0xFF0A2A3A);
        for (int i = 0; i < starX.length; i++) {
            final int a = (int) (255 * (0.4 + 0.6 * Math.abs(Math.sin(t + starP[i]))));
            paint.setColor((a << 24) | 0xFFFFFF);
            c.drawRect(starX[i], starY[i], starX[i] + 3, starY[i] + 3, paint);
        }
        final float mx = w * 0.72f;
        final float my = h * 0.13f;
        paint.setShader(new RadialGradient(mx, my, w * 0.4f,
                new int[] {0xE6DCEBFF, 0x59BED2FF, 0x00BED2FF}, new float[] {0f, 0.25f, 1f},
                Shader.TileMode.CLAMP));
        c.drawCircle(mx, my, w * 0.4f, paint);
        paint.setShader(null);
        paint.setColor(0xFFF4F8FF);
        c.drawCircle(mx, my, w * 0.1f, paint);
        paint.setColor(0x59788CBE);
        c.drawCircle(mx - w * 0.03f, my - h * 0.004f, w * 0.022f, paint);
        c.drawCircle(mx + w * 0.03f, my + h * 0.01f, w * 0.016f, paint);
        paint.setColor(0xFF0A1D2C);
        path.reset();
        path.moveTo(0, h * 0.8f);
        path.quadTo(w * 0.5f, h * 0.7f, w, h * 0.82f);
        path.lineTo(w, h);
        path.lineTo(0, h);
        path.close();
        c.drawPath(path, paint);
        final int[] colors = {0xFFFF9AD5, 0xFF9AD8FF, 0xFFFFE29A};
        for (int i = 0; i < 14; i++) {
            final float x = i / 14f * w + 10;
            final float stem = h * (0.05f + 0.05f * ((i * 53) % 10) / 10f);
            final float sway = (float) Math.sin(t * 1.2 + i) * 10;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(4f);
            paint.setColor(0xFF1E5A3A);
            path.reset();
            path.moveTo(x, h);
            path.quadTo(x + sway, h - stem * 0.5f, x + sway * 1.5f, h - stem);
            c.drawPath(path, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(colors[i % 3]);
            c.drawCircle(x + sway * 1.5f, h - stem, 11, paint);
        }
        for (int i = 0; i < flyX.length; i++) {
            flyX[i] += (float) Math.sin(t * 0.5 + flyP[i]) * 0.8f;
            flyY[i] += (float) Math.cos(t * 0.6 + flyP[i]) * 0.6f;
            final int a = (int) (255 * (0.4 + 0.6 * Math.abs(Math.sin(t * 1.4 + flyP[i]))));
            paint.setShader(new RadialGradient(flyX[i], flyY[i], 20,
                    (a << 24) | 0xFFFA96, 0x00FFFA96, Shader.TileMode.CLAMP));
            c.drawCircle(flyX[i], flyY[i], 20, paint);
            paint.setShader(null);
        }
        paint.setShader(new LinearGradient(0, h * 0.72f, 0, h, 0x00B4C8FF,
                (int) (0x2E + 0x0E * Math.sin(t * 0.5)) << 24 | 0xB4C8FF, Shader.TileMode.CLAMP));
        c.drawRect(0, h * 0.72f, w, h, paint);
        paint.setShader(null);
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
