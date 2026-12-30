/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.dailymotion

import android.content.Context
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Locale
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.local.history.HistoryRecordManager
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.interest.InterestStore

/** Home suggestions while Dailymotion is the selected source; otherwise Home has none of it. */
object DailymotionHome {
    private const val TOPICS = 6
    private const val PER_TOPIC = 8
    private const val TOTAL = 40
    private const val FRESH_DAYS = 30L
    private const val CACHE_MILLIS = 15 * 60 * 1000L

    @Volatile
    private var cache: List<InfoItem> = emptyList()

    @Volatile
    private var cacheTime = 0L

    @Volatile
    private var cacheFiltered = true

    @JvmStatic
    fun isSelected(context: Context) = ServiceHelper.getSelectedServiceId(context) == DailymotionService.SERVICE_ID

    /**
     * Recent, much-watched videos about the viewer's top interests, filled up with trending
     * ones. Blocks on the network. [refresh] asks Dailymotion again.
     */
    @JvmStatic
    fun load(context: Context, refresh: Boolean): List<InfoItem> {
        val store = InterestStore.get(context)
        val filtered = DailymotionApi.familyFilter
        val isFresh = filtered == cacheFiltered &&
            System.currentTimeMillis() - cacheTime < CACHE_MILLIS
        if (!refresh && isFresh && cache.isNotEmpty()) {
            return cache.filterNot { store.isDisliked(it.url) }
        }
        val watched = HistoryRecordManager(context).getStreamStatistics().firstOrError()
            .blockingGet().map { it.streamEntity.url }.toSet()
        val since = Instant.now().minus(FRESH_DAYS, ChronoUnit.DAYS).epochSecond
        val language = "&languages=" + Locale.getDefault().language
        val seen = HashSet<String>()
        var failure: Throwable? = null

        fun search(query: String, count: Int) = runCatching {
            DailymotionApi.videos(DailymotionService.SERVICE_ID, query).items
                .filterIsInstance<StreamInfoItem>()
                .filter { it.url !in watched && !store.isDisliked(it.url) && seen.add(it.url) }
                .take(count)
        }.onFailure { failure = it }.getOrDefault(emptyList())

        val byTopic = store.topInterests(TOPICS).keys.map {
            search(
                "/videos?sort=visited&created_after=$since&longer_than=1$language" +
                    "&search=" + DailymotionApi.encode(it),
                PER_TOPIC
            )
        }
        // One topic after the other, so no single topic fills the top of the list.
        val mixed = (0 until PER_TOPIC).flatMap { i -> byTopic.mapNotNull { it.getOrNull(i) } }
        val filled = if (mixed.size >= TOTAL) {
            mixed
        } else {
            mixed + search("/videos?sort=trending$language", TOTAL - mixed.size)
        }
        if (filled.isEmpty()) {
            // Home shows its error page rather than an empty list when nothing could be loaded.
            failure?.let { throw it }
        }
        cache = filled.take(TOTAL)
        cacheTime = System.currentTimeMillis()
        cacheFiltered = filtered
        return cache
    }
}
