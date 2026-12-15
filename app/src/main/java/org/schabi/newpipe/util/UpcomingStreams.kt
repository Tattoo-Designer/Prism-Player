package org.schabi.newpipe.util

import android.content.Context
import org.json.JSONObject
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/**
 * Scheduled streams of followed channels. They are kept out of the feed until they are live, and
 * listed under "Upcoming" on the Subscriptions screen meanwhile.
 */
object UpcomingStreams {
    private const val PREFS = "upcoming_streams"

    /** A stream stays listed this long after its start time, in case it begins late. */
    private const val LATE_MILLIS = 60 * 60 * 1000L

    /** A stream whose start time is unknown is dropped after this long without being seen. */
    private const val UNKNOWN_MILLIS = 36 * 60 * 60 * 1000L

    private const val SHOWN_AHEAD_MILLIS = 7 * 24 * 60 * 60 * 1000L

    data class Upcoming(
        val serviceId: Int,
        val url: String,
        val title: String,
        val channel: String,
        /** Start time in epoch milliseconds, or 0 when unknown. */
        val start: Long
    )

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** [start] is 0 when unknown; an already known start time is kept then. */
    @Synchronized
    fun add(context: Context, item: StreamInfoItem, start: Long) {
        val old = prefs(context).getString(item.url, null)?.let { JSONObject(it) }
        val known = old?.optLong("start") ?: 0L
        // A time read from the Live tab is exact; one worked out from "in N hours" is not.
        val exact = start % 60_000L == 0L && start != 0L
        val keep = if (start == 0L || (old?.optBoolean("exact") == true && !exact)) known else start
        val json = JSONObject()
            .put("service", item.serviceId)
            .put("title", item.name)
            .put("channel", item.uploaderName.orEmpty())
            .put("start", keep)
            .put("exact", exact || old?.optBoolean("exact") == true)
            .put("seen", System.currentTimeMillis())
        prefs(context).edit().putString(item.url, json.toString()).apply()
    }

    @Synchronized
    fun remove(context: Context, url: String) {
        prefs(context).edit().remove(url).apply()
    }

    /** The streams still to come, soonest first; old entries are forgotten. */
    @Synchronized
    fun list(context: Context): List<Upcoming> {
        val now = System.currentTimeMillis()
        val editor = prefs(context).edit()
        val result = prefs(context).all.mapNotNull { (url, value) ->
            val json = JSONObject(value as String)
            val start = json.optLong("start")
            val expired = if (start > 0) {
                now > start + LATE_MILLIS
            } else {
                now > json.optLong("seen") + UNKNOWN_MILLIS
            }
            if (expired) {
                editor.remove(url)
                null
            } else {
                Upcoming(
                    json.optInt("service"),
                    url,
                    json.optString("title"),
                    json.optString("channel"),
                    start
                )
            }
        }
        editor.apply()
        // Only the next week: channels often schedule things far ahead.
        return result.filter { it.start < now + SHOWN_AHEAD_MILLIS }
            .sortedBy { if (it.start > 0) it.start else Long.MAX_VALUE }
    }
}
