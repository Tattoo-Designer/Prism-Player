package org.schabi.newpipe.fragments.list.suggested;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.StreamType;
import org.schabi.newpipe.util.image.ImageStrategy;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Keeps the last Home list on disk so the next cold start can show it at once while a fresh one
 * is built in the background. Only the fields the cards show are stored.
 */
final class SuggestedDisk {
    private static final String FILE_NAME = "suggested_home.json";

    private SuggestedDisk() {
    }

    /** The saved Home list, the other-service videos mixed into it and the podcast urls. */
    static final class Saved {
        final long savedAt;
        final List<InfoItem> items;
        final List<InfoItem> extras;
        final List<String> podcasts;

        Saved(final long savedAt, final List<InfoItem> items, final List<InfoItem> extras,
              final List<String> podcasts) {
            this.savedAt = savedAt;
            this.items = items;
            this.extras = extras;
            this.podcasts = podcasts;
        }
    }

    static void save(final Context context, final List<InfoItem> items,
                     final List<InfoItem> extras, final Collection<String> podcasts) {
        try {
            final JSONObject root = new JSONObject();
            root.put("savedAt", System.currentTimeMillis());
            root.put("items", toJson(items));
            root.put("extras", toJson(extras == null ? new ArrayList<>() : extras));
            root.put("podcasts", new JSONArray(new ArrayList<>(podcasts)));
            final File target = new File(context.getFilesDir(), FILE_NAME);
            final File temp = new File(context.getFilesDir(), FILE_NAME + ".tmp");
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(root.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (!temp.renameTo(target)) {
                temp.delete();
            }
        } catch (final Exception ignored) {
            // Saving is only a speed-up; the next start just builds the list the slow way.
        }
    }

    static Saved load(final Context context) {
        final File file = new File(context.getFilesDir(), FILE_NAME);
        if (!file.exists()) {
            return null;
        }
        try (FileInputStream in = new FileInputStream(file)) {
            final byte[] bytes = new byte[(int) file.length()];
            int read = 0;
            while (read < bytes.length) {
                final int n = in.read(bytes, read, bytes.length - read);
                if (n < 0) {
                    break;
                }
                read += n;
            }
            final JSONObject root = new JSONObject(new String(bytes, 0, read,
                    StandardCharsets.UTF_8));
            final List<String> podcasts = new ArrayList<>();
            final JSONArray podcastArray = root.optJSONArray("podcasts");
            for (int i = 0; podcastArray != null && i < podcastArray.length(); i++) {
                podcasts.add(podcastArray.getString(i));
            }
            return new Saved(root.optLong("savedAt", 0),
                    fromJson(root.optJSONArray("items")),
                    fromJson(root.optJSONArray("extras")), podcasts);
        } catch (final Exception e) {
            return null;
        }
    }

    private static JSONArray toJson(final List<InfoItem> items) throws Exception {
        final JSONArray array = new JSONArray();
        for (final InfoItem item : items) {
            if (!(item instanceof StreamInfoItem)) {
                continue;
            }
            final StreamInfoItem s = (StreamInfoItem) item;
            final JSONObject o = new JSONObject();
            o.put("s", s.getServiceId());
            o.put("u", s.getUrl());
            o.put("n", s.getName());
            o.put("un", s.getUploaderName());
            o.put("uu", s.getUploaderUrl());
            o.put("d", s.getDuration());
            o.put("t", ImageStrategy.imageListToDbUrl(s.getThumbnails()));
            o.put("st", s.getStreamType().name());
            o.put("vc", s.getViewCount());
            o.put("td", s.getTextualUploadDate());
            array.put(o);
        }
        return array;
    }

    private static List<InfoItem> fromJson(final JSONArray array) throws Exception {
        final List<InfoItem> items = new ArrayList<>();
        for (int i = 0; array != null && i < array.length(); i++) {
            final JSONObject o = array.getJSONObject(i);
            final StreamInfoItem s = new StreamInfoItem(o.getInt("s"), o.getString("u"),
                    o.getString("n"), StreamType.valueOf(o.getString("st")));
            s.setUploaderName(o.optString("un", null));
            s.setUploaderUrl(o.optString("uu", null));
            s.setDuration(o.optLong("d", -1));
            s.setThumbnails(ImageStrategy.dbUrlToImageList(
                    o.isNull("t") ? null : o.optString("t", null)));
            s.setViewCount(o.optLong("vc", -1));
            s.setTextualUploadDate(o.isNull("td") ? null : o.optString("td", null));
            items.add(s);
        }
        return items;
    }
}
