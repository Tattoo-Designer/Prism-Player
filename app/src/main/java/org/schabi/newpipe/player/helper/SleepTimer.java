package org.schabi.newpipe.player.helper;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Pauses video and music playback after a set time or at the end of the current video. One timer
 * at a time; starting a new one replaces the old one.
 */
public final class SleepTimer {
    /** Passed to {@link #start} to stop at the end of the video that is playing. */
    public static final long END_OF_VIDEO = -1;

    private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    private static final long TICK_MILLIS = 15_000;
    private static long endsAt;
    @Nullable private static Runnable listener;
    private static Context appContext;

    private static final Runnable TICK = new Runnable() {
        @Override
        public void run() {
            notifyListener();
            if (endsAt != 0) {
                HANDLER.postDelayed(this, TICK_MILLIS);
            }
        }
    };

    private static boolean untilEnd;

    /** While waiting for the end of a video, re-reads how much is left so pauses do not skew it. */
    private static final Runnable WATCH = new Runnable() {
        @Override
        public void run() {
            if (!untilEnd || endsAt == 0) {
                return;
            }
            final long left = PlayerHolder.getInstance().remainingMillis();
            if (left <= 1500) {
                HANDLER.removeCallbacks(FIRE);
                HANDLER.postDelayed(FIRE, Math.max(0, left - 100));
                return;
            }
            endsAt = System.currentTimeMillis() + left;
            HANDLER.postDelayed(this, 1000);
        }
    };

    private static final Runnable FIRE = () -> {
        endsAt = 0;
        untilEnd = false;
        HANDLER.removeCallbacks(WATCH);
        HANDLER.removeCallbacks(TICK);
        PlayerHolder.getInstance().pausePlayback();
        if (appContext != null) {
            Toast.makeText(appContext, "Sleep timer: playback paused", Toast.LENGTH_LONG).show();
        }
        notifyListener();
    };

    private SleepTimer() {
    }

    /** Called when the remaining time or the state changes; may be null. */
    public static void setListener(@Nullable final Runnable value) {
        listener = value;
    }

    private static void notifyListener() {
        if (listener != null) {
            listener.run();
        }
    }

    /**
     * Starts the timer.
     *
     * @param millis how long to wait, or {@link #END_OF_VIDEO}
     * @return false when "end of video" was asked but the length is not known
     */
    public static boolean start(@NonNull final Context context, final long millis) {
        long wait = millis;
        if (millis == END_OF_VIDEO) {
            wait = PlayerHolder.getInstance().remainingMillis();
            if (wait <= 0) {
                return false;
            }
        }
        cancel(context, false);
        appContext = context.getApplicationContext();
        endsAt = System.currentTimeMillis() + wait;
        untilEnd = millis == END_OF_VIDEO;
        if (untilEnd) {
            HANDLER.postDelayed(WATCH, 1000);
        } else {
            HANDLER.postDelayed(FIRE, wait);
        }
        HANDLER.postDelayed(TICK, TICK_MILLIS);
        Toast.makeText(appContext, "Sleep timer set: " + describe(wait), Toast.LENGTH_SHORT)
                .show();
        notifyListener();
        return true;
    }

    public static void cancel(@NonNull final Context context, final boolean tell) {
        HANDLER.removeCallbacks(FIRE);
        HANDLER.removeCallbacks(WATCH);
        untilEnd = false;
        HANDLER.removeCallbacks(TICK);
        final boolean was = endsAt != 0;
        endsAt = 0;
        if (tell && was) {
            Toast.makeText(context.getApplicationContext(), "Sleep timer cancelled",
                    Toast.LENGTH_SHORT).show();
        }
        notifyListener();
    }

    /** Milliseconds left, 0 when no timer runs. */
    public static long remaining() {
        return endsAt == 0 ? 0 : Math.max(1, endsAt - System.currentTimeMillis());
    }

    public static boolean isRunning() {
        return endsAt != 0;
    }

    @NonNull
    public static String describe(final long millis) {
        final long minutes = (millis + 59_999) / 60_000;
        if (minutes >= 60) {
            return (minutes / 60) + " h " + (minutes % 60) + " min";
        }
        return minutes + " min";
    }
}
