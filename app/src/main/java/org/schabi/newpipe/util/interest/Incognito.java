package org.schabi.newpipe.util.interest;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.preference.PreferenceManager;

/**
 * Incognito mode: while it is on, nothing new is remembered about what you watch or search.
 * Everything that records something asks {@link #isOn} first; data that already exists stays as
 * it is.
 */
public final class Incognito {
    public static final String KEY = "incognito_mode";
    public static final String AUTO_OFF_KEY = "incognito_auto_off";

    private Incognito() {
    }

    private static SharedPreferences prefs(@NonNull final Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
    }

    public static boolean isOn(@NonNull final Context context) {
        return prefs(context).getBoolean(KEY, false);
    }

    public static void set(@NonNull final Context context, final boolean on) {
        prefs(context).edit().putBoolean(KEY, on).apply();
    }

    /** Called when the app closes: turns incognito off if the user asked for that. */
    public static void onAppClosed(@NonNull final Context context) {
        if (isOn(context) && prefs(context).getBoolean(AUTO_OFF_KEY, false)) {
            set(context, false);
        }
    }
}
