package org.schabi.newpipe.player;

import android.content.Context;
import android.net.Uri;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.preference.PreferenceManager;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;

import org.schabi.newpipe.R;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * Optional skipping of sponsor, self-promotion and intro/outro segments of YouTube videos,
 * using the community SponsorBlock database. Off by default, since it sends the video id to
 * sponsor.ajay.app.
 */
public class SponsorSkipper {
    private static final String TAG = "SponsorSkipper";
    private static final String API = "https://sponsor.ajay.app/api/skipSegments?videoID=";
    private static final String CATEGORIES =
            "[\"sponsor\",\"selfpromo\",\"interaction\",\"intro\",\"outro\"]";

    private final Context context;
    private volatile List<long[]> segments = Collections.emptyList();
    private volatile String loadedFor = "";
    private long lastSkipTarget = -1;

    public SponsorSkipper(@NonNull final Context context) {
        this.context = context.getApplicationContext();
    }

    private boolean isEnabled() {
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(context.getString(R.string.sponsor_skip_key), false);
    }

    /**
     * Fetches the skip segments of the video that just started.
     *
     * @param info the stream that is now playing
     */
    public void onMetadata(@NonNull final StreamInfo info) {
        segments = Collections.emptyList();
        lastSkipTarget = -1;
        if (!isEnabled() || info.getServiceId() != ServiceList.YouTube.getServiceId()
                || info.getStreamType() != StreamType.VIDEO_STREAM) {
            loadedFor = "";
            return;
        }
        final String id = info.getId();
        loadedFor = id;
        Schedulers.io().scheduleDirect(() -> {
            try {
                final String url = API + id + "&categories=" + Uri.encode(CATEGORIES);
                final String body = NewPipe.getDownloader().get(url).responseBody();
                final JsonArray array = JsonParser.array().from(body);
                final List<long[]> found = new ArrayList<>();
                for (final Object entry : array) {
                    final JsonObject object = (JsonObject) entry;
                    final JsonArray segment = object.getArray("segment");
                    if (segment != null && segment.size() == 2
                            && "skip".equals(object.getString("actionType", "skip"))) {
                        found.add(new long[]{(long) (segment.getDouble(0) * 1000),
                                (long) (segment.getDouble(1) * 1000)});
                    }
                }
                if (id.equals(loadedFor)) {
                    segments = found;
                }
            } catch (final Exception e) {
                // No segments (404 means none are known) or the service is unreachable.
                Log.d(TAG, "No skip segments for " + id + ": " + e.getMessage());
            }
        });
    }

    /**
     * Called with the playback position; seeks past a segment when inside one.
     *
     * @param positionMillis the current playback position
     * @param player         the player to seek
     */
    public void onProgress(final long positionMillis, @NonNull final Player player) {
        for (final long[] segment : segments) {
            if (positionMillis >= segment[0] && positionMillis < segment[1] - 500
                    && segment[1] != lastSkipTarget) {
                lastSkipTarget = segment[1];
                player.seekTo(segment[1]);
                Toast.makeText(context, R.string.sponsor_skipped, Toast.LENGTH_SHORT).show();
                return;
            }
        }
    }
}
