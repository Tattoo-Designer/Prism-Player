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
 * Remembers the podcasts and audiobooks you added and where you stopped in each episode.
 * Everything stays on the device.
 */
public final class ListenStore {
    /** A saved show or book. */
    public static final class Show {
        public final String title;
        public final String rssUrl;

        public Show(final String title, final String rssUrl) {
            this.title = title;
            this.rssUrl = rssUrl;
        }
    }

    private static final String PREFS = "prism_listen";
    private static final String SHOWS = "shows";
    private static final String POSITIONS = "positions";

    private final SharedPreferences prefs;

    public ListenStore(final Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public List<Show> shows() {
        final List<Show> out = new ArrayList<>();
        try {
            final JSONArray array = new JSONArray(prefs.getString(SHOWS, "[]"));
            for (int i = 0; i < array.length(); i++) {
                final JSONObject o = array.getJSONObject(i);
                out.add(new Show(o.getString("title"), o.getString("rss")));
            }
        } catch (final Exception ignored) {
            // A damaged list is treated as empty.
        }
        return out;
    }

    public void addShow(final String title, final String rssUrl) {
        for (final Show s : shows()) {
            if (s.rssUrl.equals(rssUrl)) {
                return;
            }
        }
        try {
            final JSONArray array = new JSONArray(prefs.getString(SHOWS, "[]"));
            array.put(new JSONObject().put("title", title).put("rss", rssUrl));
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
}
