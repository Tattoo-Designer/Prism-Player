package org.schabi.newpipe.util;

import android.content.Context;

import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;

import org.schabi.newpipe.R;

/** The 20 Prism theme packs (same looks as the launcher's .prismtheme packs). */
public final class PrismThemes {
    private PrismThemes() { }

    /** One theme: sky gradient, glass tint, optional drift and particles. */
    public static final class Spec {
        public final String id;
        public final String name;
        public final String pack;
        public final int[] sky;
        public final int glass;
        @Nullable public final int[] drift;
        public final int driftSeconds;
        public final float dim;
        @Nullable public final String particles;
        public final int particleCount;
        public final boolean light;
        public final int style;

        Spec(final String id, final String name, final String pack, final int[] sky,
             final int glass, @Nullable final int[] drift, final int driftSeconds,
             final float dim, @Nullable final String particles, final int particleCount,
             final boolean light, final int style) {
            this.id = id;
            this.name = name;
            this.pack = pack;
            this.sky = sky;
            this.glass = glass;
            this.drift = drift;
            this.driftSeconds = driftSeconds;
            this.dim = dim;
            this.particles = particles;
            this.particleCount = particleCount;
            this.light = light;
            this.style = style;
        }
    }

    @Nullable
    public static Spec find(@Nullable final String id) {
        if (id == null || !id.startsWith("p-")) {
            return null;
        }
        for (final Spec s : PrismThemeData.ALL) {
            if (s.id.equals(id)) {
                return s;
            }
        }
        return null;
    }

    /** The theme chosen in Settings, or null when a classic palette is selected. */
    @Nullable
    public static Spec selected(final Context context) {
        return find(PreferenceManager.getDefaultSharedPreferences(context)
                .getString(context.getString(R.string.vita_palette_key), null));
    }

    /** Whether the chosen theme is a light one (dark text on light glass). */
    public static boolean isLight(final Context context) {
        final Spec s = selected(context);
        return s != null && s.light;
    }
}
