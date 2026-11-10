package org.schabi.newpipe.fragments.detail;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.TransitionDrawable;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;

import org.schabi.newpipe.R;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.util.V2Ui;
import org.schabi.newpipe.util.image.CoilHelper;
import org.schabi.newpipe.util.image.ImageStrategy;

import java.util.function.Consumer;

/**
 * A soft glow behind the video page in the main colour of the cover. The colour is found on a
 * background thread, so the page draws first and the glow fades in after.
 */
final class AmbientGlow {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private AmbientGlow() { }

    /**
     * Finds the glow colour of the cover and reports it on the main thread.
     *
     * @param context any context
     * @param info the stream whose cover to use
     * @param onColor receives the colour, the lilac accent when no colour stands out
     */
    static void findColor(@NonNull final Context context, @NonNull final StreamInfo info,
                          @NonNull final Consumer<Integer> onColor) {
        final Context app = context.getApplicationContext();
        final String url = ImageStrategy.choosePreferredImage(info.getThumbnails());
        new Thread(() -> {
            int color = V2Ui.color(app, R.color.v2_accent);
            try {
                final Bitmap bitmap = url == null ? null
                        : CoilHelper.INSTANCE.loadBitmapBlocking(app, url);
                if (bitmap != null) {
                    color = dominant(bitmap, color);
                }
            } catch (final Exception ignored) {
                // Keep the accent colour.
            }
            final int result = color;
            MAIN.post(() -> onColor.accept(result));
        }, "ambient-glow").start();
    }

    /** The average of the colourful, not too dark pixels; the fallback when there are none. */
    private static int dominant(final Bitmap original, final int fallback) {
        // Images from the loader can be hardware bitmaps, whose pixels cannot be read.
        final Bitmap source = original.getConfig() == Bitmap.Config.HARDWARE
                ? original.copy(Bitmap.Config.ARGB_8888, false) : original;
        if (source == null) {
            return fallback;
        }
        final Bitmap small = Bitmap.createScaledBitmap(source, 24, 24, true);
        final float[] hsv = new float[3];
        double r = 0;
        double g = 0;
        double b = 0;
        double total = 0;
        for (int y = 0; y < small.getHeight(); y++) {
            for (int x = 0; x < small.getWidth(); x++) {
                final int pixel = small.getPixel(x, y);
                Color.colorToHSV(pixel, hsv);
                if (hsv[1] < 0.25f || hsv[2] < 0.3f) {
                    continue;
                }
                final double weight = hsv[1] * hsv[2];
                r += Color.red(pixel) * weight;
                g += Color.green(pixel) * weight;
                b += Color.blue(pixel) * weight;
                total += weight;
            }
        }
        if (small != source && !small.isRecycled()) {
            small.recycle();
        }
        if (total < 0.5) {
            return fallback;
        }
        return Color.rgb((int) (r / total), (int) (g / total), (int) (b / total));
    }

    /**
     * Builds the glow background for a colour.
     *
     * @param context any context
     * @param color the glow colour
     * @return a drawable that is the glow over the v2 ground
     */
    static Drawable glow(@NonNull final Context context, final int color) {
        final int ground = V2Ui.color(context, R.color.v2_ground);
        // Blended over the ground here, so the glow stays fully opaque and nothing behind it
        // shows through.
        final float mix = 0.42f;
        final int centre = Color.rgb(
                Math.round(Color.red(ground) * (1 - mix) + Color.red(color) * mix),
                Math.round(Color.green(ground) * (1 - mix) + Color.green(color) * mix),
                Math.round(Color.blue(ground) * (1 - mix) + Color.blue(color) * mix));
        final GradientDrawable shape = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[] {centre, ground});
        shape.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        shape.setGradientCenter(0.5f, 0.12f);
        shape.setGradientRadius(context.getResources().getDisplayMetrics().widthPixels * 1.2f);
        return shape;
    }

    /** Cross-fades from the flat ground to the glow. */
    static Drawable fadeIn(@NonNull final Context context, final Drawable glow) {
        final TransitionDrawable fade = new TransitionDrawable(new Drawable[] {
                new ColorDrawable(V2Ui.color(context, R.color.v2_ground)), glow});
        fade.setCrossFadeEnabled(true);
        fade.startTransition(700);
        return fade;
    }
}
