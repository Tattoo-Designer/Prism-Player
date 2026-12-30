package org.schabi.newpipe.util.interest;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.preference.PreferenceManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.schabi.newpipe.NewPipeDatabase;
import org.schabi.newpipe.database.stream.StreamStatisticsEntry;
import org.schabi.newpipe.database.subscription.SubscriptionEntity;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.local.history.HistoryRecordManager;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The on-device interest store: what was watched (see {@link InterestModel}), what was marked
 * "not interested" and which Shorts were already seen. One JSON file; nothing leaves the device.
 */
public final class InterestStore {
    private static final String TAG = "InterestStore";
    private static final String FILE = "interests.json";
    private static final String OLD_PREFS_KEY = "vita_interest_profile";
    private static final double STARTED_FRACTION = 0.10;
    private static final long UNKNOWN_LENGTH_MILLIS = 60_000;
    private static final int MAX_URLS = 500;
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor();

    private static InterestStore instance;

    private final Context app;
    private final InterestModel model = new InterestModel();
    private final LinkedHashSet<String> disliked = new LinkedHashSet<>();
    private final LinkedHashSet<String> removedTopics = new LinkedHashSet<>();
    private final LinkedHashSet<String> seenShorts = new LinkedHashSet<>();
    private final Map<String, Integer> badChannels = new LinkedHashMap<>();
    private final Map<String, Integer> badTerms = new LinkedHashMap<>();
    /** Topics the user added by hand, in the order added. */
    private final LinkedHashSet<String> addedTopics = new LinkedHashSet<>();
    /** More / Less / Mute chosen by hand for a topic (learned or added). */
    private final Map<String, InterestModel.Level> levels = new LinkedHashMap<>();
    private InterestModel.Novelty novelty = InterestModel.Novelty.MEDIUM;
    private int addedCursor;
    private static final int ADDED_PER_ROUND = 6;
    /** Highest weight already counted for a video in this process: avoids repeated work. */
    private final Map<String, Integer> counted = new ConcurrentHashMap<>();
    private boolean seeded;

    private InterestStore(final Context context) {
        app = context.getApplicationContext();
        load();
    }

    @NonNull
    public static synchronized InterestStore get(@NonNull final Context context) {
        if (instance == null) {
            instance = new InterestStore(context);
            if (!instance.seeded) {
                WRITER.execute(instance::seedFromHistory);
            }
        }
        return instance;
    }

    // region Watching

    /**
     * Called with the playback position. 10% watched counts as one watch, more than half counts
     * double; streams of unknown length count after a minute.
     */
    public void onProgress(@NonNull final StreamInfo info, final long progressMillis) {
        if (Incognito.isOn(app)) {
            return;
        }
        final long length = info.getDuration() * 1000;
        final int level;
        if (length <= 0) {
            level = progressMillis >= UNKNOWN_LENGTH_MILLIS ? 1 : 0;
        } else if (progressMillis * 2 > length) {
            level = 2;
        } else {
            level = progressMillis >= length * STARTED_FRACTION ? 1 : 0;
        }
        final String url = info.getUrl();
        if (level == 0 || counted.getOrDefault(url, 0) >= level) {
            return;
        }
        counted.put(url, level);
        WRITER.execute(() -> {
            final boolean subscribed = subscribedChannels(app).contains(info.getUploaderUrl());
            final List<String> tags = InterestModel.tags(info.getName(),
                    info.getDescription() == null ? null : info.getDescription().content(),
                    info.getTags(), info.getCategory());
            synchronized (this) {
                model.record(url, info.getUploaderUrl(), tags, level + (subscribed ? 0.5 : 0));
                save();
            }
            Log.d(TAG, "watch weight=" + (level + (subscribed ? 0.5 : 0)) + " tags=" + tags);
        });
    }

    /** First run: take the last watched videos of the history. Titles only; no extra network. */
    private void seedFromHistory() {
        try {
            final List<StreamStatisticsEntry> history = new ArrayList<>(
                    new HistoryRecordManager(app).getStreamStatistics().firstOrError()
                            .blockingGet());
            history.sort((a, b) -> b.getLatestAccessDate().compareTo(a.getLatestAccessDate()));
            final Set<String> subscribed = subscribedChannels(app);
            final List<StreamStatisticsEntry> watched = new ArrayList<>();
            for (final StreamStatisticsEntry entry : history) {
                final long length = entry.getStreamEntity().getDuration() * 1000;
                if (length <= 0 || entry.getProgressMillis() >= length * STARTED_FRACTION) {
                    watched.add(entry);
                    if (watched.size() == InterestModel.WINDOW) {
                        break;
                    }
                }
            }
            synchronized (this) {
                // Anything watched while this ran is newer than the history rows.
                final List<InterestModel.Watch> recent = model.window();
                model.clear();
                for (int i = watched.size() - 1; i >= 0; i--) {
                    final StreamStatisticsEntry entry = watched.get(i);
                    final String channel = entry.getStreamEntity().getUploaderUrl();
                    final long length = entry.getStreamEntity().getDuration() * 1000;
                    final double weight = (length > 0 && entry.getProgressMillis() * 2 > length
                            ? 2 : 1) + (subscribed.contains(channel) ? 0.5 : 0);
                    model.record(entry.getStreamEntity().getUrl(), channel,
                            InterestModel.tags(entry.getStreamEntity().getTitle(), null, null,
                                    null), weight);
                }
                for (final InterestModel.Watch w : recent) {
                    model.record(w.url, w.channel, w.tags, w.weight);
                }
                seeded = true;
                save();
                Log.d(TAG, "seeded from history: " + watched.size() + " videos, top="
                        + model.topTags(15));
            }
        } catch (final Exception e) {
            Log.w(TAG, "Could not seed from the history", e);
        }
    }

    /** Urls of the subscribed channels. Call off the main thread. */
    @NonNull
    public static Set<String> subscribedChannels(@NonNull final Context context) {
        final Set<String> result = new HashSet<>();
        try {
            for (final SubscriptionEntity s : NewPipeDatabase.getInstance(context)
                    .subscriptionDAO().getAll().blockingFirst()) {
                result.add(s.getUrl());
            }
        } catch (final Exception e) {
            Log.w(TAG, "Could not read the subscriptions", e);
        }
        return result;
    }

    // endregion
    // region Not interested

    public synchronized void dislike(@NonNull final StreamInfoItem item) {
        remember(disliked, item.getUrl());
        bump(badChannels, item.getUploaderUrl());
        for (final String word : InterestModel.words(item.getName())) {
            bump(badTerms, word);
        }
        save();
    }

    public synchronized boolean isDisliked(final String url) {
        return url != null && disliked.contains(url);
    }

    /** 0 for nothing; more for each "not interested" on the channel, a little for words. */
    public synchronized int penalty(@NonNull final StreamInfoItem item) {
        int penalty = item.getUploaderUrl() == null
                ? 0 : badChannels.getOrDefault(item.getUploaderUrl(), 0) * 2;
        for (final String word : InterestModel.words(item.getName())) {
            if (badTerms.getOrDefault(word, 0) >= 2) {
                penalty++;
            }
        }
        return penalty;
    }

    /** Topics marked "not interested" at least twice. */
    private Set<String> blockedTags() {
        final Set<String> result = new HashSet<>();
        for (final Map.Entry<String, Integer> e : badTerms.entrySet()) {
            if (e.getValue() >= 2) {
                result.add(e.getKey());
            }
        }
        result.addAll(removedTopics);
        result.addAll(mutedTopics());
        return result;
    }

    /** Muted topics, as single words (a muted phrase contributes each of its words). */
    private Set<String> mutedTopics() {
        final Set<String> result = new HashSet<>();
        for (final Map.Entry<String, InterestModel.Level> e : levels.entrySet()) {
            if (e.getValue() == InterestModel.Level.MUTE) {
                result.add(e.getKey());
            }
        }
        return result;
    }

    /** Takes a topic off "Your interests"; it is not suggested again until a reset. */
    public synchronized void removeTopic(final String topic) {
        remember(removedTopics, topic);
        save();
    }

    // endregion
    // region Suggestions

    /** Topics to search for, in the 50% top / 20% related / 30% older mix. */
    @NonNull
    public synchronized List<InterestModel.Pick> pick(final int count) {
        final Random random = new Random();
        final Set<String> blocked = blockedTags();
        // Topics added by hand always get a search; with many, a few at a time take turns.
        final List<String> added = new ArrayList<>();
        for (final String topic : addedTopics) {
            if (!blocked.contains(topic)) {
                added.add(topic);
            }
        }
        final List<InterestModel.Pick> picks = new ArrayList<>();
        final Set<String> taken = new HashSet<>();
        final int turn = Math.min(ADDED_PER_ROUND, added.size());
        for (int i = 0; i < turn; i++) {
            final String topic = added.get((addedCursor + i) % added.size());
            picks.add(new InterestModel.Pick(topic, InterestModel.Kind.ADDED));
            taken.add(topic);
        }
        if (!added.isEmpty()) {
            addedCursor = (addedCursor + turn) % added.size();
        }
        // A related topic or two next to the added ones widens the search.
        int relatedAdded = 0;
        for (final InterestModel.Pick pick : new ArrayList<>(picks)) {
            if (relatedAdded >= 2) {
                break;
            }
            final List<String> near = new ArrayList<>();
            for (final String word : InterestModel.words(pick.tag)) {
                near.addAll(model.related(InterestModel.normalize(word)));
            }
            near.removeAll(blocked);
            near.removeAll(taken);
            if (!near.isEmpty()) {
                final String topic = near.get(random.nextInt(near.size()));
                picks.add(new InterestModel.Pick(topic, InterestModel.Kind.RELATED));
                taken.add(topic);
                relatedAdded++;
            }
        }
        for (final InterestModel.Pick pick : model.pick(count, blocked, random)) {
            if (taken.add(pick.tag)) {
                picks.add(pick);
            }
        }
        return picks;
    }

    /** True when the title matches a topic the user muted. */
    public synchronized boolean isMuted(@NonNull final StreamInfoItem item) {
        final Set<String> muted = mutedTopics();
        if (muted.isEmpty()) {
            return false;
        }
        final List<String> tags = InterestModel.tags(item.getName(), null, null, null);
        final Set<String> words = new HashSet<>(tags);
        for (final String topic : muted) {
            boolean all = true;
            boolean any = false;
            for (final String word : InterestModel.words(topic)) {
                any = true;
                all &= words.contains(InterestModel.normalize(word));
            }
            if (any && all) {
                return true;
            }
        }
        return false;
    }

    /** How well a video matches; higher is better. */
    public synchronized double rank(@NonNull final StreamInfoItem item,
                                    @NonNull final Set<String> subscribed) {
        final long age = item.getUploadDate() == null ? -1 : Duration.between(
                item.getUploadDate().offsetDateTime(), OffsetDateTime.now()).toHours();
        return model.rank(InterestModel.tags(item.getName(), null, null, null),
                item.getUploaderUrl(), subscribed.contains(item.getUploaderUrl()), age);
    }

    /** The topic group a video mostly belongs to; null when none of its words is known. */
    public synchronized String mainTopic(@NonNull final StreamInfoItem item) {
        return model.mainTopic(InterestModel.tags(item.getName(), null, null, null));
    }

    /** Hours since upload, negative when unknown. */
    public static long ageHours(@NonNull final StreamInfoItem item) {
        return item.getUploadDate() == null ? -1 : Duration.between(
                item.getUploadDate().offsetDateTime(), OffsetDateTime.now()).toHours();
    }

    /** Top topics with their score, best first; blocked ones are left out. */
    @NonNull
    public synchronized Map<String, Double> topInterests(final int count) {
        final Map<String, Double> result = new LinkedHashMap<>();
        final Set<String> blocked = blockedTags();
        for (final String tag : model.topTags(count + blocked.size())) {
            if (!blocked.contains(tag) && result.size() < count) {
                result.put(tag, model.scores().get(tag));
            }
        }
        return result;
    }

    // region Your topics

    @NonNull
    public synchronized List<String> addedTopics() {
        return new ArrayList<>(addedTopics);
    }

    /** Adds a topic by hand; returns false when it is empty or already there. */
    public synchronized boolean addTopic(final String raw) {
        final String topic = raw == null ? "" : raw.trim().toLowerCase(java.util.Locale.ROOT)
                .replaceAll("\\s+", " ");
        if (topic.length() < 2 || topic.length() > 40 || addedTopics.contains(topic)) {
            return false;
        }
        addedTopics.add(topic);
        removedTopics.remove(topic);
        levels.remove(topic);
        applyUserState();
        save();
        return true;
    }

    public synchronized void removeAddedTopic(final String topic) {
        addedTopics.remove(topic);
        levels.remove(topic);
        applyUserState();
        save();
    }

    @NonNull
    public synchronized InterestModel.Level level(final String topic) {
        return levels.getOrDefault(topic, InterestModel.Level.NORMAL);
    }

    public synchronized void setLevel(final String topic, final InterestModel.Level level) {
        if (level == InterestModel.Level.NORMAL) {
            levels.remove(topic);
        } else {
            levels.put(topic, level);
        }
        applyUserState();
        save();
    }

    @NonNull
    public synchronized InterestModel.Novelty novelty() {
        return novelty;
    }

    public synchronized void setNovelty(@NonNull final InterestModel.Novelty value) {
        novelty = value;
        applyUserState();
        save();
    }

    /** Muted topics by hand, for the settings screen. */
    @NonNull
    public synchronized Map<String, InterestModel.Level> levels() {
        return new LinkedHashMap<>(levels);
    }

    private void applyUserState() {
        final Map<String, Double> factors = new HashMap<>();
        final List<String> mutedWords = new ArrayList<>();
        for (final Map.Entry<String, InterestModel.Level> e : levels.entrySet()) {
            final List<String> words = new ArrayList<>();
            for (final String w : InterestModel.words(e.getKey())) {
                words.add(InterestModel.normalize(w));
            }
            for (final String w : words) {
                if (e.getValue() == InterestModel.Level.MUTE) {
                    mutedWords.add(w);
                } else {
                    factors.put(w, e.getValue().factor);
                }
            }
        }
        final List<String> addedWords = new ArrayList<>();
        for (final String topic : addedTopics) {
            for (final String w : InterestModel.words(topic)) {
                addedWords.add(InterestModel.normalize(w));
            }
        }
        model.configure(factors, addedWords, mutedWords, novelty);
    }

    // endregion

    /** Forgets the learned interests. Videos marked "not interested" stay hidden. */
    public synchronized void reset() {
        model.clear();
        badChannels.clear();
        badTerms.clear();
        removedTopics.clear();
        counted.clear();
        seeded = true;
        save();
    }

    public synchronized void markShortSeen(final String url) {
        if (url != null && !Incognito.isOn(app) && !seenShorts.contains(url)) {
            remember(seenShorts, url);
            save();
        }
    }

    public synchronized boolean isShortSeen(final String url) {
        return seenShorts.contains(url);
    }

    // endregion
    // region Storage

    private static void remember(final LinkedHashSet<String> set, final String url) {
        set.remove(url);
        set.add(url);
        final Iterator<String> oldest = set.iterator();
        while (set.size() > MAX_URLS) {
            oldest.next();
            oldest.remove();
        }
    }

    private static void bump(final Map<String, Integer> counts, final String key) {
        if (key == null || key.isEmpty()) {
            return;
        }
        counts.merge(key, 1, Integer::sum);
        final Iterator<String> oldest = counts.keySet().iterator();
        while (counts.size() > 600) {
            oldest.next();
            oldest.remove();
        }
    }

    private void load() {
        final File file = new File(app.getFilesDir(), FILE);
        if (!file.exists()) {
            migrateDislikes();
            return;
        }
        try {
            final JSONObject root = new JSONObject(
                    new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            seeded = root.optBoolean("seeded");
            final List<InterestModel.Watch> watches = new ArrayList<>();
            final JSONArray window = root.getJSONArray("window");
            for (int i = 0; i < window.length(); i++) {
                final JSONObject o = window.getJSONObject(i);
                watches.add(new InterestModel.Watch(o.getString("u"), o.optString("c", null),
                        strings(o.getJSONArray("t")), o.getDouble("w")));
            }
            model.restore(watches, counts(root.optJSONObject("tags")));
            disliked.addAll(strings(root.optJSONArray("disliked")));
            removedTopics.addAll(strings(root.optJSONArray("removed")));
            seenShorts.addAll(strings(root.optJSONArray("shorts")));
            badChannels.putAll(counts(root.optJSONObject("badChannels")));
            badTerms.putAll(counts(root.optJSONObject("badTerms")));
            addedTopics.addAll(strings(root.optJSONArray("added")));
            final JSONObject saved = root.optJSONObject("levels");
            if (saved != null) {
                for (final Iterator<String> keys = saved.keys(); keys.hasNext();) {
                    final String key = keys.next();
                    try {
                        levels.put(key, InterestModel.Level.valueOf(saved.optString(key)));
                    } catch (final IllegalArgumentException ignored) {
                        // An unknown level is skipped.
                    }
                }
            }
            try {
                novelty = InterestModel.Novelty.valueOf(root.optString("novelty", "MEDIUM"));
            } catch (final IllegalArgumentException ignored) {
                novelty = InterestModel.Novelty.MEDIUM;
            }
            applyUserState();
        } catch (final Exception e) {
            Log.w(TAG, "Could not read the interests", e);
        }
    }

    /** Takes over the "not interested" data of earlier versions. */
    private void migrateDislikes() {
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(app);
        final String old = prefs.getString(OLD_PREFS_KEY, null);
        if (old == null) {
            return;
        }
        try {
            final JSONObject state = new JSONObject(old);
            disliked.addAll(strings(state.optJSONArray("videos")));
            badChannels.putAll(counts(state.optJSONObject("channels")));
            for (final Map.Entry<String, Integer> e
                    : counts(state.optJSONObject("terms")).entrySet()) {
                badTerms.merge(InterestModel.normalize(e.getKey()), e.getValue(), Integer::sum);
            }
            save();
            prefs.edit().remove(OLD_PREFS_KEY).apply();
            Log.d(TAG, "migrated " + disliked.size() + " not-interested videos");
        } catch (final JSONException e) {
            Log.w(TAG, "Could not migrate the not-interested data", e);
        }
    }

    private static List<String> strings(final JSONArray array) {
        final List<String> result = new ArrayList<>();
        for (int i = 0; array != null && i < array.length(); i++) {
            result.add(array.optString(i));
        }
        return result;
    }

    private static Map<String, Integer> counts(final JSONObject object) {
        final Map<String, Integer> result = new HashMap<>();
        if (object != null) {
            for (final Iterator<String> keys = object.keys(); keys.hasNext();) {
                final String key = keys.next();
                result.put(key, object.optInt(key));
            }
        }
        return result;
    }

    /** Takes a snapshot now and writes it on the writer thread. */
    private synchronized void save() {
        try {
            final JSONArray window = new JSONArray();
            for (final InterestModel.Watch w : model.window()) {
                window.put(new JSONObject().put("u", w.url).put("c", w.channel)
                        .put("t", new JSONArray(w.tags)).put("w", w.weight));
            }
            final String json = new JSONObject()
                    .put("seeded", seeded)
                    .put("window", window)
                    .put("tags", new JSONObject(model.lifetime()))
                    .put("disliked", new JSONArray(disliked))
                    .put("removed", new JSONArray(removedTopics))
                    .put("shorts", new JSONArray(seenShorts))
                    .put("badChannels", new JSONObject(badChannels))
                    .put("badTerms", new JSONObject(badTerms))
                    .put("added", new JSONArray(addedTopics))
                    .put("levels", levelsJson())
                    .put("novelty", novelty.name())
                    .toString();
            WRITER.execute(() -> write(json));
        } catch (final JSONException e) {
            Log.w(TAG, "Could not save the interests", e);
        }
    }

    private JSONObject levelsJson() throws JSONException {
        final JSONObject o = new JSONObject();
        for (final Map.Entry<String, InterestModel.Level> e : levels.entrySet()) {
            o.put(e.getKey(), e.getValue().name());
        }
        return o;
    }

    private void write(final String json) {
        try {
            final File tmp = new File(app.getFilesDir(), FILE + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(json.getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(new File(app.getFilesDir(), FILE))) {
                Log.w(TAG, "Could not replace the interests file");
            }
        } catch (final java.io.IOException e) {
            Log.w(TAG, "Could not write the interests", e);
        }
    }

    // endregion
}
