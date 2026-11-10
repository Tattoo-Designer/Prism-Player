package org.schabi.newpipe.listen;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Remembers the podcasts and audiobooks you added, where you stopped in each episode or chapter,
 * how far you are in each book and your bookmarks. Everything stays on the device.
 */
public final class ListenStore {
    public static final String KIND_BOOK = "book";
    public static final String KIND_PODCAST = "podcast";

    /** A saved show or book. */
    public static final class Show {
        public final String title;
        public final String rssUrl;
        public final String kind;

        public Show(final String title, final String rssUrl, final String kind) {
            this.title = title;
            this.rssUrl = rssUrl;
            this.kind = kind;
        }

        public boolean isBook() {
            return KIND_BOOK.equals(kind);
        }
    }

    /** Where you are in a saved show or book. */
    public static final class Progress {
        public String lastAudioUrl = "";
        public String lastTitle = "";
        public String author = "";
        public String coverUrl = "";
        public int chapterIndex;
        public int chapterCount;
        public float fraction;
        public long remainingSeconds;
        public long lastPlayed;
    }

    /** A saved spot in a book. */
    public static final class Bookmark {
        public final String rssUrl;
        public final String audioUrl;
        public final String chapterTitle;
        public final long positionMillis;
        public final long created;

        public Bookmark(final String rssUrl, final String audioUrl, final String chapterTitle,
                        final long positionMillis, final long created) {
            this.rssUrl = rssUrl;
            this.audioUrl = audioUrl;
            this.chapterTitle = chapterTitle;
            this.positionMillis = positionMillis;
            this.created = created;
        }
    }

    private static final String PREFS = "prism_listen";
    private static final String SHOWS = "shows";
    private static final String POSITIONS = "positions";
    private static final String PROGRESS = "progress";
    private static final String BOOKMARKS = "bookmarks";

    private final SharedPreferences prefs;

    public ListenStore(final Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String guessKind(final String rssUrl) {
        return rssUrl.contains("librivox.org") ? KIND_BOOK : KIND_PODCAST;
    }

    public List<Show> shows() {
        final List<Show> out = new ArrayList<>();
        try {
            final JSONArray array = new JSONArray(prefs.getString(SHOWS, "[]"));
            for (int i = 0; i < array.length(); i++) {
                final JSONObject o = array.getJSONObject(i);
                final String rss = o.getString("rss");
                out.add(new Show(o.getString("title"), rss, o.optString("kind", guessKind(rss))));
            }
        } catch (final Exception ignored) {
            // A damaged list is treated as empty.
        }
        return out;
    }

    public boolean hasShow(final String rssUrl) {
        for (final Show s : shows()) {
            if (s.rssUrl.equals(rssUrl)) {
                return true;
            }
        }
        return false;
    }

    public void addShow(final String title, final String rssUrl) {
        addShow(title, rssUrl, guessKind(rssUrl));
    }

    public void addShow(final String title, final String rssUrl, final String kind) {
        if (hasShow(rssUrl)) {
            return;
        }
        try {
            final JSONArray array = new JSONArray(prefs.getString(SHOWS, "[]"));
            array.put(new JSONObject().put("title", title).put("rss", rssUrl).put("kind", kind));
            prefs.edit().putString(SHOWS, array.toString()).apply();
        } catch (final Exception ignored) {
            // Nothing saved.
        }
    }

    public void removeShow(final String rssUrl) {
        try {
            final JSONArray array = new JSONArray(prefs.getString(SHOWS, "[]"));
            final JSONArray kept = new JSONArray();
            for (int i = 0; i < array.length(); i++) {
                if (!array.getJSONObject(i).getString("rss").equals(rssUrl)) {
                    kept.put(array.getJSONObject(i));
                }
            }
            prefs.edit().putString(SHOWS, kept.toString()).apply();
        } catch (final Exception ignored) {
            // Nothing removed.
        }
    }

    public long position(final String audioUrl) {
        try {
            return new JSONObject(prefs.getString(POSITIONS, "{}")).optLong(audioUrl, 0L);
        } catch (final Exception e) {
            return 0L;
        }
    }

    /**
     * All saved positions parsed once, so a long episode list needs one read, not one per row.
     *
     * @return saved positions in milliseconds, keyed by audio link
     */
    public Map<String, Long> positions() {
        final Map<String, Long> out = new HashMap<>();
        try {
            final JSONObject all = new JSONObject(prefs.getString(POSITIONS, "{}"));
            final Iterator<String> keys = all.keys();
            while (keys.hasNext()) {
                final String key = keys.next();
                out.put(key, all.optLong(key, 0L));
            }
        } catch (final Exception ignored) {
            // A damaged list is treated as empty.
        }
        return out;
    }

    public void savePosition(final String audioUrl, final long millis) {
        try {
            final JSONObject all = new JSONObject(prefs.getString(POSITIONS, "{}"));
            all.put(audioUrl, millis);
            prefs.edit().putString(POSITIONS, all.toString()).apply();
        } catch (final Exception ignored) {
            // Position not saved.
        }
    }

    /**
     * Progress of every saved show or book, read once.
     *
     * @return progress keyed by feed link
     */
    public Map<String, Progress> allProgress() {
        final Map<String, Progress> out = new HashMap<>();
        try {
            final JSONObject all = new JSONObject(prefs.getString(PROGRESS, "{}"));
            final Iterator<String> keys = all.keys();
            while (keys.hasNext()) {
                final String key = keys.next();
                final JSONObject o = all.getJSONObject(key);
                final Progress p = new Progress();
                p.lastAudioUrl = o.optString("audio");
                p.lastTitle = o.optString("title");
                p.author = o.optString("author");
                p.coverUrl = o.optString("cover");
                p.chapterIndex = o.optInt("index");
                p.chapterCount = o.optInt("count");
                p.fraction = (float) o.optDouble("fraction", 0);
                p.remainingSeconds = o.optLong("remaining");
                p.lastPlayed = o.optLong("played");
                out.put(key, p);
            }
        } catch (final Exception ignored) {
            // A damaged list is treated as empty.
        }
        return out;
    }

    public void saveProgress(final String rssUrl, final Progress p) {
        try {
            final JSONObject all = new JSONObject(prefs.getString(PROGRESS, "{}"));
            all.put(rssUrl, new JSONObject()
                    .put("audio", p.lastAudioUrl).put("title", p.lastTitle)
                    .put("author", p.author).put("cover", p.coverUrl)
                    .put("index", p.chapterIndex).put("count", p.chapterCount)
                    .put("fraction", p.fraction).put("remaining", p.remainingSeconds)
                    .put("played", p.lastPlayed));
            prefs.edit().putString(PROGRESS, all.toString()).apply();
        } catch (final Exception ignored) {
            // Progress not saved.
        }
    }

    /**
     * Remembers who wrote a book and its cover, found while browsing, without touching progress.
     *
     * @param rssUrl the feed link
     * @param author the author, or empty
     * @param coverUrl the cover image link, or empty
     */
    public void saveDetails(final String rssUrl, final String author, final String coverUrl) {
        final Progress p = allProgress().get(rssUrl);
        final Progress updated = p == null ? new Progress() : p;
        if (!author.isEmpty()) {
            updated.author = author;
        }
        if (!coverUrl.isEmpty()) {
            updated.coverUrl = coverUrl;
        }
        saveProgress(rssUrl, updated);
    }

    public List<Bookmark> bookmarks(final String rssUrl) {
        final List<Bookmark> out = new ArrayList<>();
        try {
            final JSONArray array = new JSONArray(prefs.getString(BOOKMARKS, "[]"));
            for (int i = 0; i < array.length(); i++) {
                final JSONObject o = array.getJSONObject(i);
                if (o.getString("rss").equals(rssUrl)) {
                    out.add(new Bookmark(rssUrl, o.getString("audio"), o.optString("title"),
                            o.optLong("pos"), o.optLong("created")));
                }
            }
        } catch (final Exception ignored) {
            // A damaged list is treated as empty.
        }
        return out;
    }

    public void addBookmark(final Bookmark b) {
        try {
            final JSONArray array = new JSONArray(prefs.getString(BOOKMARKS, "[]"));
            array.put(new JSONObject().put("rss", b.rssUrl).put("audio", b.audioUrl)
                    .put("title", b.chapterTitle).put("pos", b.positionMillis)
                    .put("created", b.created));
            prefs.edit().putString(BOOKMARKS, array.toString()).apply();
        } catch (final Exception ignored) {
            // Bookmark not saved.
        }
    }

    public void removeBookmark(final long created) {
        try {
            final JSONArray array = new JSONArray(prefs.getString(BOOKMARKS, "[]"));
            final JSONArray kept = new JSONArray();
            for (int i = 0; i < array.length(); i++) {
                if (array.getJSONObject(i).optLong("created") != created) {
                    kept.put(array.getJSONObject(i));
                }
            }
            prefs.edit().putString(BOOKMARKS, kept.toString()).apply();
        } catch (final Exception ignored) {
            // Nothing removed.
        }
    }
}
