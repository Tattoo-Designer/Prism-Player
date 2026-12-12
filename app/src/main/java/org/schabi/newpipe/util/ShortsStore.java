package org.schabi.newpipe.util;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;
import org.schabi.newpipe.NewPipeDatabase;
import org.schabi.newpipe.database.stream.StreamStatisticsEntry;
import org.schabi.newpipe.database.stream.model.StreamEntity;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.search.SearchInfo;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.VideoStream;
import org.schabi.newpipe.local.history.HistoryRecordManager;
import org.schabi.newpipe.util.image.ImageStrategy;
import org.schabi.newpipe.util.interest.InterestStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;

/**
 * Keeps the Shorts pager instant: the recent Shorts list is kept on disk, and the stream URLs
 * of the ones about to be shown are resolved ahead of time (and shared between callers).
 */
public final class ShortsStore {
    private static final String TAG = "ShortsStore";
    private static final String FILE = "shorts_recent.json";
    private static final String INTEREST_FILE = "shorts_interest.json";
    private static final long INTEREST_LIFETIME_MS = 3L * 60 * 60 * 1000;
    private static final int INTEREST_TOPICS = 5;
    private static final int PER_TOPIC = 10;
    private static final ExecutorService SEARCHER = Executors.newSingleThreadExecutor();
    private static final long URL_LIFETIME_MS = 2L * 60 * 60 * 1000;
    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(3);
    private static final Map<String, FutureTask<Source>> SOURCES = new ConcurrentHashMap<>();

    private ShortsStore() { }

    /** One Short as shown by the pager. */
    public static final class Item {
        public final int serviceId;
        public final String url;
        public final String title;
        public final String uploader;
        public final String thumbnailUrl;

        public Item(final int serviceId, final String url, final String title,
                    final String uploader, final String thumbnailUrl) {
            this.serviceId = serviceId;
            this.url = url;
            this.title = title;
            this.uploader = uploader;
            this.thumbnailUrl = thumbnailUrl;
        }
    }

    /** The resolved media URLs of a Short; audioUrl is null for muxed streams. */
    public static final class Source {
        public final String videoUrl;
        public final String audioUrl;
        private final long resolvedAt = System.currentTimeMillis();

        Source(final String videoUrl, final String audioUrl) {
            this.videoUrl = videoUrl;
            this.audioUrl = audioUrl;
        }
    }

    /** The list saved the last time, possibly empty. Small enough to read on the main thread. */
    @NonNull
    public static List<Item> loadSaved(@NonNull final Context context) {
        final List<Item> all = read(context, FILE);
        final InterestStore store = InterestStore.get(context);
        final List<Item> unseen = new ArrayList<>();
        for (final Item item : all) {
            if (!store.isShortSeen(item.url) && !store.isDisliked(item.url)) {
                unseen.add(item);
            }
        }
        return unseen.isEmpty() ? all : unseen;
    }

    private static List<Item> read(final Context context, final String name) {
        final List<Item> items = new ArrayList<>();
        final File file = new File(context.getFilesDir(), name);
        if (!file.exists()) {
            return items;
        }
        try {
            final JSONArray array = new JSONArray(
                    new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            for (int i = 0; i < array.length(); i++) {
                final JSONObject o = array.getJSONObject(i);
                items.add(new Item(o.getInt("s"), o.getString("u"), o.optString("t"),
                        o.optString("c"), o.optString("i", null)));
            }
        } catch (final Exception e) {
            Log.w(TAG, "Could not read the saved Shorts", e);
        }
        return items;
    }

    private static void save(final Context context, final String name, final List<Item> items) {
        try {
            final JSONArray array = new JSONArray();
            for (final Item item : items) {
                array.put(new JSONObject().put("s", item.serviceId).put("u", item.url)
                        .put("t", item.title).put("c", item.uploader)
                        .put("i", item.thumbnailUrl));
            }
            final File tmp = new File(context.getFilesDir(), name + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(array.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(new File(context.getFilesDir(), name))) {
                Log.w(TAG, "Could not replace the saved Shorts");
            }
        } catch (final IOException | org.json.JSONException e) {
            Log.w(TAG, "Could not save the Shorts", e);
        }
    }

    /**
     * Builds the current list and saves it: about 60% Shorts found for your interests and 40%
     * from your subscriptions, without watched or "not interested" ones. Uses the last search
     * results; a new search runs in the background when they are old. Call off the main thread.
     */
    @NonNull
    public static synchronized List<Item> refresh(@NonNull final Context context) {
        final InterestStore store = InterestStore.get(context);
        final Set<String> watched = new HashSet<>();
        for (final StreamStatisticsEntry entry : new HistoryRecordManager(context)
                .getStreamStatistics().firstOrError().blockingGet()) {
            watched.add(entry.getStreamEntity().getUrl());
        }

        final List<Item> all = new ArrayList<>();
        final List<Item> subscriptions = new ArrayList<>();
        final Set<String> urls = new HashSet<>();
        for (final StreamEntity e
                : NewPipeDatabase.getInstance(context).feedDAO().getShortCandidates()) {
            final Item item = new Item(e.getServiceId(), e.getUrl(), e.getTitle(),
                    e.getUploader(), e.getThumbnailUrl());
            all.add(item);
            if (isFresh(item, store, watched) && urls.add(item.url)) {
                subscriptions.add(item);
            }
        }
        final List<Item> interests = new ArrayList<>();
        for (final Item item : read(context, INTEREST_FILE)) {
            if (isFresh(item, store, watched) && urls.add(item.url)) {
                interests.add(item);
            }
        }

        // Three from interests, then two from subscriptions, until both run out.
        final List<Item> mixed = new ArrayList<>();
        int i = 0;
        int s = 0;
        while (i < interests.size() || s < subscriptions.size()) {
            for (int n = 0; n < 3 && i < interests.size(); n++) {
                mixed.add(interests.get(i++));
            }
            for (int n = 0; n < 2 && s < subscriptions.size(); n++) {
                mixed.add(subscriptions.get(s++));
            }
        }
        Log.d(TAG, "Shorts: " + interests.size() + " from interests, " + subscriptions.size()
                + " from subscriptions");
        final List<Item> result = mixed.isEmpty() ? all : mixed;
        save(context, FILE, result);
        searchInterestsIfOld(context.getApplicationContext());
        return result;
    }

    private static boolean isFresh(final Item item, final InterestStore store,
                                   final Set<String> watched) {
        return !watched.contains(item.url) && !store.isShortSeen(item.url)
                && !store.isDisliked(item.url);
    }

    private static boolean searching;

    private static synchronized void searchInterestsIfOld(final Context app) {
        final File file = new File(app.getFilesDir(), INTEREST_FILE);
        if (searching || file.exists()
                && System.currentTimeMillis() - file.lastModified() < INTEREST_LIFETIME_MS) {
            return;
        }
        searching = true;
        SEARCHER.execute(() -> {
            try {
                searchInterests(app);
            } finally {
                synchronized (ShortsStore.class) {
                    searching = false;
                }
            }
        });
    }

    /** Searches YouTube Shorts for the top topics and keeps them on disk. */
    private static void searchInterests(final Context app) {
        final InterestStore store = InterestStore.get(app);
        final List<List<Item>> found = new ArrayList<>();
        for (final String topic : store.topInterests(INTEREST_TOPICS).keySet()) {
            try {
                final SearchInfo search = SearchInfo.getInfo(ServiceList.YouTube,
                        ServiceList.YouTube.getSearchQHFactory()
                                .fromQuery(topic + " shorts",
                                        Collections.singletonList("videos"), ""));
                final List<Item> items = new ArrayList<>();
                for (final InfoItem info : search.getRelatedItems()) {
                    if (items.size() < PER_TOPIC && info instanceof StreamInfoItem
                            && (((StreamInfoItem) info).isShortFormContent()
                            || ShortsFilter.isShort((StreamInfoItem) info))) {
                        final StreamInfoItem s = (StreamInfoItem) info;
                        if (store.penalty(s) == 0) {
                            items.add(new Item(s.getServiceId(), s.getUrl(), s.getName(),
                                    s.getUploaderName(),
                                    ImageStrategy.imageListToDbUrl(s.getThumbnails())));
                        }
                    }
                }
                Log.d(TAG, "search '" + topic + "': " + items.size() + " Shorts of "
                        + search.getRelatedItems().size() + " results, durations="
                        + search.getRelatedItems().stream().filter(StreamInfoItem.class::isInstance)
                        .map(x -> String.valueOf(((StreamInfoItem) x).getDuration()))
                        .collect(java.util.stream.Collectors.joining(",")));
                found.add(items);
            } catch (final Exception e) {
                Log.w(TAG, "Shorts search failed for " + topic, e);
            }
        }
        // One from each topic in turn, so no single topic fills the list.
        final List<Item> merged = new ArrayList<>();
        final Set<String> urls = new HashSet<>();
        for (int round = 0; round < PER_TOPIC; round++) {
            for (final List<Item> items : found) {
                if (round < items.size() && urls.add(items.get(round).url)) {
                    merged.add(items.get(round));
                }
            }
        }
        if (!merged.isEmpty()) {
            save(app, INTEREST_FILE, merged);
            refresh(app);
        }
    }

    /** Called when a Shorts entry point shows up: refresh the list and resolve the first ones. */
    public static void prewarm(@NonNull final Context context) {
        final Context app = context.getApplicationContext();
        EXECUTOR.execute(() -> {
            try {
                final List<Item> items = refresh(app);
                for (int i = 0; i < Math.min(4, items.size()); i++) {
                    prefetch(items.get(i));
                }
            } catch (final Exception e) {
                Log.w(TAG, "Prewarm failed", e);
            }
        });
    }

    /** Starts resolving a Short in the background if that has not happened yet. */
    public static void prefetch(@NonNull final Item item) {
        final FutureTask<Source> task = task(item);
        if (!task.isDone()) {
            EXECUTOR.execute(task);
        }
    }

    /** The media URLs of a Short, resolving them now when needed. Call off the main thread. */
    @Nullable
    public static Source resolve(@NonNull final Item item) {
        final FutureTask<Source> task = task(item);
        task.run(); // does nothing when another thread already started it
        try {
            return task.get();
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (final ExecutionException e) {
            SOURCES.remove(item.url, task);
            Log.w(TAG, "Could not resolve " + item.url, e);
            return null;
        }
    }

    /** Forgets a resolved URL, for example after a playback error. */
    public static void invalidate(@NonNull final String url) {
        SOURCES.remove(url);
    }

    private static FutureTask<Source> task(final Item item) {
        final FutureTask<Source> existing = SOURCES.get(item.url);
        if (existing != null && !isExpired(existing)) {
            return existing;
        }
        SOURCES.remove(item.url);
        final FutureTask<Source> created = new FutureTask<>(() -> extract(item));
        final FutureTask<Source> raced = SOURCES.putIfAbsent(item.url, created);
        return raced == null ? created : raced;
    }

    private static boolean isExpired(final FutureTask<Source> task) {
        if (!task.isDone()) {
            return false;
        }
        try {
            return System.currentTimeMillis() - task.get().resolvedAt > URL_LIFETIME_MS;
        } catch (final InterruptedException | ExecutionException e) {
            return true;
        }
    }

    /** Picks a modest quality (at most 480p) so playback starts quickly. */
    private static Source extract(final Item item) throws Exception {
        final StreamInfo info = StreamInfo.getInfo(NewPipe.getService(item.serviceId), item.url);
        final VideoStream muxed = pick(info.getVideoStreams(), false);
        if (muxed != null) {
            return new Source(muxed.getContent(), null);
        }
        final VideoStream video = pick(info.getVideoOnlyStreams(), true);
        if (video == null) {
            throw new IllegalStateException("No playable stream");
        }
        AudioStream audio = null;
        for (final AudioStream s : info.getAudioStreams()) {
            if (s.isUrl() && (audio == null
                    || s.getAverageBitrate() > audio.getAverageBitrate())) {
                audio = s;
            }
        }
        return new Source(video.getContent(), audio == null ? null : audio.getContent());
    }

    /** The best stream up to 480p, else the smallest one above it. */
    private static VideoStream pick(final List<VideoStream> streams, final boolean videoOnly) {
        VideoStream best = null;
        for (final VideoStream s : streams) {
            if (!s.isUrl() || s.isVideoOnly() != videoOnly) {
                continue;
            }
            if (best == null) {
                best = s;
                continue;
            }
            final boolean fits = shortSide(s) <= 480;
            final boolean bestFits = shortSide(best) <= 480;
            if (fits && (!bestFits || shortSide(s) > shortSide(best))
                    || !fits && !bestFits && shortSide(s) < shortSide(best)) {
                best = s;
            }
        }
        return best;
    }

    private static int shortSide(final VideoStream s) {
        // Shorts are vertical: the "480p" label is the width.
        return s.getWidth() > 0 && s.getHeight() > 0
                ? Math.min(s.getWidth(), s.getHeight()) : s.getHeight();
    }
}
