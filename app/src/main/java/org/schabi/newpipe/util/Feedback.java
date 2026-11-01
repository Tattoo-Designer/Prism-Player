package org.schabi.newpipe.util;

import android.content.Context;
import android.os.Build;
import android.view.HapticFeedbackConstants;
import android.view.SoundEffectConstants;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.preference.PreferenceManager;

/**
 * Light haptics and the system's soft click sound for taps, so the app feels responsive.
 * Controlled by one switch in Settings, Appearance. The sound follows the phone's own
 * touch sounds setting.
 */
public final class Feedback {
    public static final String PREF_KEY = "prism_feedback";

    private Feedback() {
    }

    private static boolean enabled(final Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(PREF_KEY, true);
    }

    /**
     * A light tick and click for switching things.
     *
     * @param view the view that was tapped
     */
    public static void tap(@NonNull final View view) {
        if (!enabled(view.getContext())) {
            return;
        }
        view.performHapticFeedback(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                ? HapticFeedbackConstants.CONTEXT_CLICK : HapticFeedbackConstants.VIRTUAL_KEY);
        view.playSoundEffect(SoundEffectConstants.CLICK);
    }

    /**
     * A slightly firmer confirmation, for things like adding to favorites.
     *
     * @param view the view that was tapped
     */
    public static void confirm(@NonNull final View view) {
        if (!enabled(view.getContext())) {
            return;
        }
        view.performHapticFeedback(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                ? HapticFeedbackConstants.CONFIRM : HapticFeedbackConstants.LONG_PRESS);
        view.playSoundEffect(SoundEffectConstants.CLICK);
    }
}
