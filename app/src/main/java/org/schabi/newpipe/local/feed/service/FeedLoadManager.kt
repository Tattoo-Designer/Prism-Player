package org.schabi.newpipe.local.feed.service

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.preference.PreferenceManager
import androidx.room3.withWriteTransaction
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.core.Notification
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.functions.Consumer
import io.reactivex.rxjava3.processors.PublishProcessor
import io.reactivex.rxjava3.schedulers.Schedulers
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.subscription.NotificationMode
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.Info
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.feed.FeedInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.ktx.getStringSafe
import org.schabi.newpipe.local.feed.FeedDatabaseManager
import org.schabi.newpipe.local.subscription.SubscriptionManager
import org.schabi.newpipe.util.ChannelTabHelper
import org.schabi.newpipe.util.ExtractorHelper.getChannelInfo
import org.schabi.newpipe.util.ExtractorHelper.getChannelTab
import org.schabi.newpipe.util.ExtractorHelper.getMoreChannelTabItems
import org.schabi.newpipe.util.StreamTypeUtil
import org.schabi.newpipe.util.UpcomingStreams

class FeedLoadManager(private val context: Context) {

    private val subscriptionManager = SubscriptionManager(context)
    private val feedDatabaseManager = FeedDatabaseManager(context)

    private val notificationUpdater = PublishProcessor.create<String>()
    private val currentProgress = AtomicInteger(-1)
    private val maxProgress = AtomicInteger(-1)
    private val cancelSignal = AtomicBoolean()
    private val feedResultsHolder = FeedResultsHolder()

    val notification: Flowable<FeedLoadState> = notificationUpdater.map { description ->
        FeedLoadState(description, maxProgress.get(), currentProgress.get())
    }

    /**
     * Start checking for new streams of a subscription group.
     * @param groupId The ID of the subscription group to load. When using
     * [FeedGroupEntity.GROUP_ALL_ID], all subscriptions are loaded. When using
     * [GROUP_NOTIFICATION_ENABLED], only subscriptions with enabled notifications for new streams
     * are loaded. Using an id of a group created by the user results in that specific group to be
     * loaded.
     * @param ignoreOutdatedThreshold When `false`, only subscriptions which have not been updated
     * within the `feed_update_threshold` are checked for updates. This threshold can be set by
     * the user in the app settings. When `true`, all subscriptions are checked for new streams.
     */
    fun startLoading(
        groupId: Long = FeedGroupEntity.GROUP_ALL_ID,
        ignoreOutdatedThreshold: Boolean = false
    ): Single<List<Notification<FeedUpdateInfo>>> {
        val defaultSharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
        val useFeedExtractor = defaultSharedPreferences.getBoolean(
            context.getString(R.string.feed_use_dedicated_fetch_method_key),
            // The channel's own feed is one small request per channel instead of two big ones.
            true
        )

        val outdatedThreshold = if (ignoreOutdatedThreshold) {
            OffsetDateTime.now(ZoneOffset.UTC)
        } else {
            val thresholdOutdatedSeconds = defaultSharedPreferences.getStringSafe(
                context.getString(R.string.feed_update_threshold_key),
                context.getString(R.string.feed_update_threshold_default_value)
            ).toInt()
            OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(thresholdOutdatedSeconds.toLong())
        }

        /**
         * subscriptions which have not been updated within the feed updated threshold
         */
        val outdatedSubscriptions = when (groupId) {
            FeedGroupEntity.GROUP_ALL_ID -> feedDatabaseManager.outdatedSubscriptions(
                outdatedThreshold
            )

            GROUP_NOTIFICATION_ENABLED -> feedDatabaseManager.outdatedSubscriptionsWithNotificationMode(
                outdatedThreshold,
                NotificationMode.ENABLED
            )

            else -> feedDatabaseManager.outdatedSubscriptionsForGroup(groupId, outdatedThreshold)
        }

        // like `currentProgress`, but counts the number of YouTube extractions that have begun, so
        // they can be properly throttled every once in a while (see doOnNext below)
        val youtubeExtractionCount = AtomicInteger()

        return outdatedSubscriptions
            .take(1)
            .doOnNext {
                currentProgress.set(0)
                maxProgress.set(it.size)
            }
            .filter { it.isNotEmpty() }
            .observeOn(AndroidSchedulers.mainThread())
            .doOnNext {
                notificationUpdater.onNext("")
                broadcastProgress()
            }
            .observeOn(Schedulers.io())
            // Randomize user subscription ordering to attempt to resist fingerprinting
            .flatMap { Flowable.fromIterable(it.shuffled()) }
            .takeWhile { !cancelSignal.get() }
            .doOnNext { subscriptionEntity ->
                // throttle YouTube extractions once every BATCH_SIZE to avoid being rate limited
                if (subscriptionEntity.serviceId == ServiceList.YouTube.serviceId) {
                    val previousCount = youtubeExtractionCount.getAndIncrement()
                    if (previousCount != 0 && previousCount % BATCH_SIZE == 0) {
                        Thread.sleep(DELAY_BETWEEN_BATCHES_MILLIS.random())
                    }
                }
            }
            .parallel(PARALLEL_EXTRACTIONS, PARALLEL_EXTRACTIONS * 2)
            .runOn(Schedulers.io(), PARALLEL_EXTRACTIONS * 2)
            .filter { !cancelSignal.get() }
            .map { subscriptionEntity ->
                loadStreams(subscriptionEntity, useFeedExtractor, defaultSharedPreferences)
            }
            .sequential()
            .observeOn(AndroidSchedulers.mainThread())
            .doOnNext(NotificationConsumer())
            .observeOn(Schedulers.io())
            .buffer(BUFFER_COUNT_BEFORE_INSERT)
            .doOnNext(DatabaseConsumer())
            .subscribeOn(Schedulers.io())
            .toList()
            .flatMap { x -> postProcessFeed().toSingleDefault(x.flatten()) }
    }

    fun cancel() {
        cancelSignal.set(true)
    }

    private fun broadcastProgress() {
        FeedEventManager.postEvent(
            FeedEventManager.Event.ProgressEvent(
                currentProgress.get(),
                maxProgress.get()
            )
        )
    }

    /**
     * The dedicated (RSS) feed has no live flag, and its published date for a live stream is when
     * the stream was created, not when it went live. So recent entries that are new, or that were
     * live last time, get a quick stream lookup: live ones are stored as live streams without an
     * upload date, which the feed shows with the LIVE badge and pinned at the top.
     */
    private fun markLiveStreams(items: List<StreamInfoItem>): List<StreamInfoItem> {
        val cutoff = OffsetDateTime.now(ZoneOffset.UTC).minusHours(LIVE_CHECK_WINDOW_HOURS)
        // A waiting room can be created days before it starts, so unwatched-by-anyone entries are
        // looked at for longer.
        val noViewsCutoff = OffsetDateTime.now(ZoneOffset.UTC).minusDays(NO_VIEWS_CHECK_WINDOW_DAYS)
        // Scheduled streams (waiting rooms) show up in the feed with no views, so look at those
        // first; they must not be listed as normal videos until they are live.
        val toCheck = items.filter { item ->
            val date = item.uploadDate?.offsetDateTime()
            date != null && item.streamType == StreamType.VIDEO_STREAM &&
                (!date.isBefore(cutoff) || item.viewCount == 0L && !date.isBefore(noViewsCutoff))
        }.sortedBy { if (it.viewCount <= 0) 0 else 1 }.take(LIVE_CHECKS_PER_CHANNEL)
        return items.mapNotNull { item ->
            if (toCheck.none { it === item }) {
                return@mapNotNull item
            }
            try {
                val info = StreamInfo.getInfo(NewPipe.getService(item.serviceId), item.url)
                if (isNotStartedYet(info, item)) {
                    Log.d(TAG, "Scheduled, hidden until it is live: ${item.name}")
                    feedDatabaseManager.unlinkStream(item.serviceId, item.url)
                    UpcomingStreams.add(context, item, startFromMessage(null))
                    return@mapNotNull null
                }
                UpcomingStreams.remove(context, item.url)
                if (!StreamTypeUtil.isLiveStream(info.streamType)) {
                    return@mapNotNull item
                }
                StreamInfoItem(item.serviceId, item.url, item.name, info.streamType).also {
                    it.thumbnails = item.thumbnails
                    it.uploaderName = item.uploaderName
                    it.uploaderUrl = item.uploaderUrl
                    it.uploaderAvatars = item.uploaderAvatars
                    it.isUploaderVerified = item.isUploaderVerified
                    it.viewCount = info.viewCount
                }
            } catch (e: ContentNotAvailableException) {
                if (looksScheduled(e, item)) {
                    Log.d(TAG, "Scheduled (${e.message}), hidden until it is live: ${item.name}")
                    feedDatabaseManager.unlinkStream(item.serviceId, item.url)
                    UpcomingStreams.add(context, item, startFromMessage(e.message))
                    null
                } else {
                    item
                }
            } catch (e: Exception) {
                item
            }
        }
    }

    /**
     * A 24/7 stream was published long ago, and may not be in the RSS feed at all, so ask the
     * channel's Live tab for what is on air. A channel with nothing live is asked again only after
     * [LIVE_TAB_INTERVAL_MILLIS], to keep the number of requests low.
     */
    private fun addLiveTabStreams(
        subscription: SubscriptionEntity,
        items: List<StreamInfoItem>
    ): List<StreamInfoItem> {
        val url = subscription.url
        if (subscription.serviceId != ServiceList.YouTube.serviceId || url == null) {
            return items
        }
        // The saved value is the time of the last check, negated when something was live.
        val prefs = context.getSharedPreferences(LIVE_TAB_PREFS, Context.MODE_PRIVATE)
        val last = prefs.getLong(url, 0L)
        val now = System.currentTimeMillis()
        if (last > 0 && now - last < LIVE_TAB_INTERVAL_MILLIS) {
            return items
        }
        val now2 = OffsetDateTime.now(ZoneOffset.UTC)
        val live = try {
            val service = ServiceList.YouTube
            val id = service.channelLHFactory.fromUrl(url).id
            val tab = service.channelTabLHFactory
                .fromQuery(id, listOf(ChannelTabs.LIVESTREAMS), "")
            val entries = ChannelTabInfo.getInfo(service, tab).relatedItems
                .filterIsInstance<StreamInfoItem>()
            // Entries dated in the future are scheduled: they carry the exact start time.
            entries.forEach {
                val start = it.uploadDate?.offsetDateTime()
                if (start != null && start.isAfter(now2)) {
                    if (it.uploaderName.isNullOrEmpty()) it.uploaderName = subscription.name
                    UpcomingStreams.add(context, it, start.toInstant().toEpochMilli())
                }
            }
            entries
                .filter { StreamTypeUtil.isLiveStream(it.streamType) }
        } catch (e: Exception) {
            Log.d(TAG, "No Live tab for ${subscription.name}: ${e.message}")
            prefs.edit().putLong(url, now).apply()
            return items
        }
        prefs.edit().putLong(url, if (live.isEmpty()) now else -now).apply()
        live.forEach {
            Log.d(TAG, "Live now: ${it.name}")
            UpcomingStreams.remove(context, it.url)
            if (it.uploaderName.isNullOrEmpty()) it.uploaderName = subscription.name
            if (it.uploaderUrl.isNullOrEmpty()) it.uploaderUrl = url
        }
        val liveUrls = live.map { it.url }.toSet()
        return items.filterNot { it.url in liveUrls } + live
    }

    /** "This live event will begin in 13 hours." as a time, or 0 when it can not be told. */
    private fun startFromMessage(message: String?): Long {
        val match = Regex("in (\\d+) (minute|hour|day)").find(message.orEmpty()) ?: return 0L
        val unit = when (match.groupValues[2]) {
            "minute" -> 60_000L
            "hour" -> 3_600_000L
            else -> 86_400_000L
        }
        return System.currentTimeMillis() + match.groupValues[1].toLong() * unit
    }

    /** A lookup that worked but has nothing to play and no views yet: a scheduled stream. */
    private fun isNotStartedYet(info: StreamInfo, item: StreamInfoItem): Boolean {
        return item.viewCount == 0L && !StreamTypeUtil.isLiveStream(info.streamType) &&
            info.videoStreams.isEmpty() && info.videoOnlyStreams.isEmpty() &&
            info.audioStreams.isEmpty() && info.hlsUrl.isNullOrEmpty() &&
            info.dashMpdUrl.isNullOrEmpty()
    }

    /** YouTube refuses a scheduled stream with a "will begin in ..." or "Premieres in ..." text. */
    private fun looksScheduled(e: ContentNotAvailableException, item: StreamInfoItem): Boolean {
        val text = e.message.orEmpty().lowercase()
        return SCHEDULED_HINTS.any { text.contains(it) } || item.viewCount == 0L
    }

    private fun loadStreams(
        subscriptionEntity: SubscriptionEntity,
        useFeedExtractor: Boolean,
        defaultSharedPreferences: SharedPreferences
    ): Notification<FeedUpdateInfo> {
        var error: Throwable? = null
        val storeOriginalErrorAndRethrow = { e: Throwable ->
            // keep original to prevent blockingGet() from wrapping it into RuntimeException
            error = e
            throw e
        }

        try {
            // check for and load new streams
            // either by using the dedicated feed method or by getting the channel info
            var originalInfo: Info? = null
            var streams: List<StreamInfoItem>? = null
            val errors = ArrayList<Throwable>()

            if (useFeedExtractor) {
                NewPipe.getService(subscriptionEntity.serviceId)
                    .getFeedExtractor(subscriptionEntity.url)
                    ?.also { feedExtractor ->
                        // the user wants to use a feed extractor and there is one, use it
                        val feedInfo = FeedInfo.getInfo(feedExtractor)
                        errors.addAll(feedInfo.errors)
                        originalInfo = feedInfo
                        val listed = markLiveStreams(feedInfo.relatedItems)
                        if (listed.size < feedInfo.relatedItems.size) {
                            // something is scheduled: ask the Live tab for its start time
                            subscriptionEntity.url?.let {
                                context.getSharedPreferences(LIVE_TAB_PREFS, Context.MODE_PRIVATE)
                                    .edit().remove(it).apply()
                            }
                        }
                        streams = addLiveTabStreams(subscriptionEntity, listed)
                    }
            }

            if (originalInfo == null) {
                // use the normal channel tabs extractor if either the user wants it, or
                // the current service does not have a dedicated feed extractor

                val channelInfo = getChannelInfo(
                    subscriptionEntity.serviceId,
                    subscriptionEntity.url,
                    true
                )
                    .onErrorReturn(storeOriginalErrorAndRethrow)
                    .blockingGet()
                errors.addAll(channelInfo.errors)
                originalInfo = channelInfo

                streams = channelInfo.tabs
                    .filter { tab ->
                        ChannelTabHelper.fetchFeedChannelTab(
                            context,
                            defaultSharedPreferences,
                            tab
                        )
                    }
                    .map {
                        Pair(
                            getChannelTab(subscriptionEntity.serviceId, it, true)
                                .onErrorReturn(storeOriginalErrorAndRethrow)
                                .blockingGet(),
                            it
                        )
                    }
                    .flatMap { (channelTabInfo, linkHandler) ->
                        errors.addAll(channelTabInfo.errors)
                        if (channelTabInfo.relatedItems.isEmpty() &&
                            channelTabInfo.nextPage != null
                        ) {
                            val infoItemsPage = getMoreChannelTabItems(
                                subscriptionEntity.serviceId,
                                linkHandler,
                                channelTabInfo.nextPage
                            )
                                .blockingGet()

                            errors.addAll(infoItemsPage.errors)
                            return@flatMap infoItemsPage.items
                        } else {
                            return@flatMap channelTabInfo.relatedItems
                        }
                    }
                    .filterIsInstance<StreamInfoItem>()
            }

            return Notification.createOnNext(
                FeedUpdateInfo(
                    subscriptionEntity,
                    originalInfo!!,
                    streams!!,
                    errors
                )
            )
        } catch (e: Throwable) {
            val request = "${subscriptionEntity.serviceId}:${subscriptionEntity.url}"
            val wrapper = FeedLoadService.RequestException(
                subscriptionEntity.uid,
                request,
                // do this to prevent blockingGet() from wrapping into RuntimeException
                error ?: e
            )
            return Notification.createOnError(wrapper)
        }
    }

    /**
     * Keep the feed and the stream tables small
     * to reduce loading times when trying to display the feed.
     * <br>
     * Remove streams from the feed which are older than [FeedDatabaseManager.FEED_OLDEST_ALLOWED_DATE].
     * Remove streams from the database which are not linked / used by any table.
     */
    private fun postProcessFeed() = Completable.fromRunnable {
        FeedEventManager.postEvent(FeedEventManager.Event.ProgressEvent(R.string.feed_processing_message))
        feedDatabaseManager.removeOrphansOrOlderStreams()
        org.schabi.newpipe.fragments.list.suggested.SuggestedFragment.invalidate()

        FeedEventManager.postEvent(FeedEventManager.Event.SuccessResultEvent(feedResultsHolder.itemsErrors))
    }.doOnSubscribe {
        currentProgress.set(-1)
        maxProgress.set(-1)

        notificationUpdater.onNext(context.getString(R.string.feed_processing_message))
        FeedEventManager.postEvent(FeedEventManager.Event.ProgressEvent(R.string.feed_processing_message))
    }.subscribeOn(Schedulers.io())

    private inner class NotificationConsumer : Consumer<Notification<FeedUpdateInfo>> {
        override fun accept(item: Notification<FeedUpdateInfo>) {
            currentProgress.incrementAndGet()
            notificationUpdater.onNext(item.value?.name.orEmpty())

            broadcastProgress()
        }
    }

    private inner class DatabaseConsumer : Consumer<List<Notification<FeedUpdateInfo>>> {

        override fun accept(list: List<Notification<FeedUpdateInfo>>) {
            runBlocking {
                feedDatabaseManager.database().withWriteTransaction {
                    for (notification in list) {
                        when {
                            notification.isOnNext -> {
                                val info = notification.value!!

                                notification.value!!.newStreams = filterNewStreams(info.streams)

                                feedDatabaseManager.upsertAll(info.uid, info.streams)
                                subscriptionManager.updateFromInfo(info)

                                if (info.errors.isNotEmpty()) {
                                    feedResultsHolder.addErrors(
                                        info.errors.map {
                                            FeedLoadService.RequestException(
                                                info.uid,
                                                "${info.serviceId}:${info.url}",
                                                it
                                            )
                                        }
                                    )
                                    feedDatabaseManager.markAsOutdated(info.uid)
                                }
                            }

                            notification.isOnError -> {
                                val error = notification.error
                                feedResultsHolder.addError(error!!)

                                if (error is FeedLoadService.RequestException) {
                                    feedDatabaseManager.markAsOutdated(error.subscriptionId)
                                }
                            }
                        }
                    }
                }
            }
        }

        private fun filterNewStreams(list: List<StreamInfoItem>): List<StreamInfoItem> {
            return list.filter {
                !feedDatabaseManager.doesStreamExist(it) &&
                    it.uploadDate != null &&
                    // Streams older than this date are automatically removed from the feed.
                    // Therefore, streams which are not in the database,
                    // but older than this date, are considered old.
                    it.uploadDate!!.offsetDateTime().isAfter(
                        FeedDatabaseManager.FEED_OLDEST_ALLOWED_DATE
                    )
            }
        }
    }

    companion object {
        private const val TAG = "PrismFeed"

        private val SCHEDULED_HINTS =
            listOf("will begin", "premiere", "scheduled", "upcoming", "waiting")

        /**
         * Constant used to check for updates of subscriptions with [NotificationMode.ENABLED].
         */
        const val GROUP_NOTIFICATION_ENABLED = -2L

        /**
         * How many extractions will be running in parallel.
         */
        private const val PARALLEL_EXTRACTIONS = 6

        /**
         * How many YouTube extractions to perform before waiting [DELAY_BETWEEN_BATCHES_MILLIS]
         * to avoid being rate limited
         */
        private const val BATCH_SIZE = 50
        private const val LIVE_CHECK_WINDOW_HOURS = 36L
        private const val LIVE_CHECKS_PER_CHANNEL = 3
        private const val NO_VIEWS_CHECK_WINDOW_DAYS = 14L
        private const val LIVE_TAB_PREFS = "live_tab_checks"
        private const val LIVE_TAB_INTERVAL_MILLIS = 2 * 60 * 60 * 1000L

        /**
         * Wait a random delay in this range once every [BATCH_SIZE] YouTube extractions to avoid
         * being rate limited
         */
        private val DELAY_BETWEEN_BATCHES_MILLIS = (6000L..12000L)

        /**
         * Number of items to buffer to mass-insert in the database.
         */
        private const val BUFFER_COUNT_BEFORE_INSERT = 20
    }
}
