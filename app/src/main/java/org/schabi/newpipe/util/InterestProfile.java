package org.schabi.newpipe.util;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.preference.PreferenceManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.schabi.newpipe.App;
import org.schabi.newpipe.database.stream.StreamStatisticsEntry;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.local.history.HistoryRecordManager;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executors;

/**
 * Small on-device record of what the user does not want, and of what was already started.
 * <ul>
 *   <li>"Not interested" marks: the video is hidden for good, and its channel and its title
 *   words count against later suggestions.</li>
 *   <li>Started videos: anything watched to at least 10%, plus the last few autoplayed ones,
 *   so autoplay never bounces between two videos.</li>
 * </ul>
 * Everything stays on the device.
 */
public final class InterestProfile {
    private static final String PREFS_KEY = "vita_interest_profile";
    private static final double STARTED_FRACTION = 0.10;
    private static final long REFRESH_MILLIS = 60_000L;
    private static final int RECENT_LIMIT = 40;
    private static final Set<String> STOP_WORDS = new HashSet<>(java.util.Arrays.asList(
            "the", "and", "for", "with", "this", "that", "from", "your", "you", "are", "was",
            "how", "what", "why", "when", "who", "all", "not", "but", "can", "will", "have",
            "has", "new", "full", "official", "video", "episode", "part", "best", "top"));

    private static final Object LOCK = new Object();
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
        synchronized (LOCK) {
            final JSONObject state = load(context);
            try {
                add(state.getJSONArray("videos"), item.getUrl());
                bump(state.getJSONObject("channels"), item.getUploaderUrl());
                for (final String word : words(item.getName())) {
                    bump(state.getJSONObject("terms"), word);
                }
            } catch (final JSONException ignored) {
                // The state object is always created with all three parts.
            }
            save(context, state);
        }
    }

    /** @return true if this exact video was marked "not interested" */
    public static boolean isDisliked(@NonNull final Context context, final String url) {
        if (url == null) {
            return false;
        }
        synchronized (LOCK) {
            final JSONArray videos = load(context).optJSONArray("videos");
            for (int i = 0; videos != null && i < videos.length(); i++) {
                if (url.equals(videos.optString(i))) {
                    return true;
                }
            }
        }
        return false;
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
        synchronized (LOCK) {
            final JSONObject state = load(context);
            int penalty = 0;
            final String channel = item.getUploaderUrl();
            if (channel != null) {
                penalty += state.optJSONObject("channels").optInt(channel, 0) * 2;
            }
            int termHits = 0;
            final JSONObject terms = state.optJSONObject("terms");
            for (final String word : words(item.getName())) {
                if (terms.optInt(word, 0) >= 2) {
                    termHits++;
                }
            }
            return penalty + termHits;
        }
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
    // region Storage

    private static JSONObject load(final Context context) {
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        JSONObject state;
        try {
            state = new JSONObject(prefs.getString(PREFS_KEY, "{}"));
        } catch (final JSONException e) {
            state = new JSONObject();
        }
        try {
            if (!state.has("videos")) {
                state.put("videos", new JSONArray());
            }
            if (!state.has("channels")) {
                state.put("channels", new JSONObject());
            }
            if (!state.has("terms")) {
                state.put("terms", new JSONObject());
            }
        } catch (final JSONException ignored) {
            // Cannot fail for plain keys.
        }
        return state;
    }

    private static void save(final Context context, final JSONObject state) {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                .putString(PREFS_KEY, state.toString()).apply();
    }

    private static void add(final JSONArray array, final String value) {
        for (int i = 0; i < array.length(); i++) {
            if (value.equals(array.optString(i))) {
                return;
            }
        }
        array.put(value);
        // Keep the list from growing without end: drop the oldest entries.
        while (array.length() > 500) {
            array.remove(0);
        }
    }

    private static void bump(final JSONObject counts, final String key) throws JSONException {
        if (key == null || key.isEmpty()) {
            return;
        }
        counts.put(key, counts.optInt(key, 0) + 1);
        if (counts.length() > 600) {
            final Iterator<String> keys = counts.keys();
            if (keys.hasNext()) {
                counts.remove(keys.next());
            }
        }
    }

    private static Set<String> words(final String title) {
        final Set<String> result = new HashSet<>();
        if (title == null) {
            return result;
        }
        for (final String raw : title.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (raw.length() >= 4 && !STOP_WORDS.contains(raw)) {
                result.add(raw);
            }
        }
        return result;
    }

    // endregion
}
