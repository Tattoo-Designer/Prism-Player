package org.schabi.newpipe.util;

import android.content.Context;

import androidx.preference.PreferenceManager;

import org.schabi.newpipe.R;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;

/**
 * Detects YouTube Shorts so the feed and Home suggestions can leave them out.
 */
public final class ShortsFilter {
    private static final long MAX_SHORT_SECONDS = 60;

    private ShortsFilter() { }

    public static boolean isHidden(final Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(context.getString(R.string.hide_shorts_key), true);
    }

    /**
     * @param serviceId the service of the stream
     * @param url       the stream url
     * @param duration  the duration in seconds, 0 or less when unknown (live streams, feeds)
     * @return true for a YouTube Short: a /shorts/ link, or a video of 60 seconds or less
     */
    public static boolean isShort(final int serviceId, final String url, final long duration) {
        if (serviceId != ServiceList.YouTube.getServiceId() || url == null) {
            return false;
        }
        return url.contains("/shorts/") || (duration > 0 && duration <= MAX_SHORT_SECONDS);
    }

    public static boolean isShort(final StreamInfoItem item) {
        return isShort(item.getServiceId(), item.getUrl(), item.getDuration());
    }
}
