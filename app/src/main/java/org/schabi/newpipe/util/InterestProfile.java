package org.schabi.newpipe.util;

import android.content.Context;

import androidx.annotation.NonNull;

import org.schabi.newpipe.App;
import org.schabi.newpipe.database.stream.StreamStatisticsEntry;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.local.history.HistoryRecordManager;
import org.schabi.newpipe.util.interest.InterestStore;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;

/**
 * What must not be suggested again: "not interested" marks (kept in {@link InterestStore}) and
 * what was already started, so autoplay never bounces between two videos.
 * Everything stays on the device.
 */
public final class InterestProfile {
    private static final double STARTED_FRACTION = 0.10;
    private static final long REFRESH_MILLIS = 60_000L;
    private static final int RECENT_LIMIT = 40;

    private static final ArrayDeque<String> RECENT = new ArrayDeque<>();
    private static volatile Set<String> started = Collections.emptySet();
    private static volatile long startedTime;
    private static volatile boolean refreshing;

    private InterestProfile() { }

    // region Not interested

    /**
     * Records "I don't like this" for a video.
     *
     * @param context any context
     * @param item    the video
     */
    public static void dislike(@NonNull final Context context, @NonNull final StreamInfoItem item) {
        InterestStore.get(context).dislike(item);
    }

    /** @return true if this exact video was marked "not interested" */
    public static boolean isDisliked(@NonNull final Context context, final String url) {
        return InterestStore.get(context).isDisliked(url);
    }

    /**
     * How strongly the user pushed this item away: 0 for nothing, more for each earlier
     * "not interested" on the same channel, and a little for shared title words.
     *
     * @param context any context
     * @param item    the video
     * @return a penalty of zero or more
     */
    public static int penalty(@NonNull final Context context,
                              @NonNull final StreamInfoItem item) {
        return InterestStore.get(context).penalty(item);
    }

    // endregion
    // region Started and recently autoplayed

    /**
     * Remembers a video that has just been played or queued by autoplay.
     *
     * @param url address of the video
     */
    public static void rememberPlayed(final String url) {
        if (url == null) {
            return;
        }
        synchronized (RECENT) {
            RECENT.remove(url);
            RECENT.addLast(url);
            while (RECENT.size() > RECENT_LIMIT) {
                RECENT.removeFirst();
            }
        }
    }

    /**
     * Whether autoplay must skip this video: it was played just now, it was watched for at
     * least 10%, or it was marked "not interested".
     *
     * @param url address of the video
     * @return true if it must not be suggested again by autoplay
     */
    public static boolean skipForAutoplay(final String url) {
        if (url == null) {
            return false;
        }
        synchronized (RECENT) {
            if (RECENT.contains(url)) {
                return true;
            }
        }
        refreshStartedAsync();
        return started.contains(url) || isDisliked(App.getInstance(), url);
    }

    /** Reads the watch history on a background thread, at most once a minute. */
    public static void refreshStartedAsync() {
        if (refreshing || System.currentTimeMillis() - startedTime < REFRESH_MILLIS) {
            return;
        }
        refreshing = true;
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                final List<StreamStatisticsEntry> history = new HistoryRecordManager(
                        App.getInstance()).getStreamStatistics().firstOrError().blockingGet();
                final Set<String> result = new HashSet<>();
                for (final StreamStatisticsEntry entry : history) {
                    final long duration = entry.getStreamEntity().getDuration() * 1000L;
                    if (duration > 0 && entry.getProgressMillis()
                            >= (long) (duration * STARTED_FRACTION)) {
                        result.add(entry.getStreamEntity().getUrl());
                    }
                }
                started = result;
            } catch (final Exception ignored) {
                // Keep the previous snapshot; the recently played list still protects autoplay.
            } finally {
                startedTime = System.currentTimeMillis();
                refreshing = false;
            }
        });
    }

    // endregion
}
