package org.schabi.newpipe.fragments.list.suggested;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.snackbar.Snackbar;

import org.schabi.newpipe.R;
import org.schabi.newpipe.database.stream.StreamStatisticsEntry;
import org.schabi.newpipe.error.UserAction;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.ListExtractor;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.kiosk.KioskInfo;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.fragments.list.BaseListInfoFragment;
import org.schabi.newpipe.info_list.ItemViewMode;
import org.schabi.newpipe.local.history.HistoryRecordManager;
import org.schabi.newpipe.player.playqueue.SinglePlayQueue;
import org.schabi.newpipe.util.ExtractorHelper;
import org.schabi.newpipe.util.NavigationHelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * Home tab with videos suggested from the watch history: the related videos of the most
 * recently watched streams, merged, without anything already watched. Falls back to the
 * default trending page when there is no history yet. Everything stays on the device.
 */
public class SuggestedFragment extends BaseListInfoFragment<InfoItem, SuggestedInfo> {
    private static final int HISTORY_SOURCES = 10;
    private static final int MAX_ITEMS = 80;
    private static final int MAX_RESUME = 5;
    private static final String HIDDEN_CHANNELS_KEY = "vita_suggested_hidden_channels";
    private static final long CACHE_MILLIS = 10 * 60 * 1000L;

    private static final int TYPE_ALL = 0;
    private static final int TYPE_VIDEO = 1;
    private static final int TYPE_MUSIC = 2;
    private static final int TYPE_PODCAST = 3;
    private static final Set<String> PODCAST_URLS = Collections.synchronizedSet(new HashSet<>());
    private static int sourceFilter = -1;
    private static int typeFilter = TYPE_ALL;

    private SwipeRefreshLayout swipeRefresh;
    private HomeHeader header;
    // The big card at the top of Home and the "Continue watching" row; kept apart from the list.
    private static volatile StreamInfoItem hero;
    private static volatile List<HomeHeader.Resume> resumeEntries = new ArrayList<>();
    private static volatile SuggestedInfo cache;
    private static volatile long cacheTime;

    public SuggestedFragment() {
        super(UserAction.REQUESTED_STREAM);
    }

    public static SuggestedFragment getInstance() {
        final SuggestedFragment instance = new SuggestedFragment();
        instance.setInitialData(0, "suggested", "Suggested");
        return instance;
    }

    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater,
                             @Nullable final ViewGroup container,
                             @Nullable final Bundle savedInstanceState) {
        final View content = inflater.inflate(R.layout.fragment_related_items, container, false);
        // Pull down to rebuild the suggestions.
        swipeRefresh = new SwipeRefreshLayout(requireContext());
        swipeRefresh.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        swipeRefresh.setOnRefreshListener(() -> {
            cache = null;
            reloadContent();
        });
        // Greeting, filter chips, hero card and the Continue row scroll with the list as its
        // header (see getListHeaderSupplier).
        header = new HomeHeader(requireContext(),
                new String[] {"For you", "Video", "Music", "Podcasts"},
                new int[] {TYPE_ALL, TYPE_VIDEO, TYPE_MUSIC, TYPE_PODCAST}, typeFilter,
                this::openLive,
                type -> {
                    typeFilter = type;
                    // The filters apply to the cached result, so no new network round is needed.
                    startLoading(false);
                },
                item -> NavigationHelper.openVideoDetailFragment(requireContext(),
                        getFM(), item.getServiceId(), item.getUrl(), item.getName(), null,
                        false));
        header.setHero(hero);
        header.setResume(resumeEntries);
        swipeRefresh.setBackgroundColor(
                org.schabi.newpipe.util.V2Ui.color(requireContext(), R.color.v2_ground));
        return swipeRefresh;
    }

    /** The Live chip opens the default kiosk page of the selected service. */
    private void openLive() {
        try {
            final int service = org.schabi.newpipe.util.ServiceHelper
                    .getSelectedServiceId(requireContext());
            NavigationHelper.openKioskFragment(getFM(), service,
                    org.schabi.newpipe.extractor.NewPipe.getService(service).getKioskList()
                            .getDefaultKioskId());
        } catch (final Exception ignored) {
            // This service has no live page; the chip does nothing.
        }
    }

    @Override
    protected java.util.function.Supplier<View> getListHeaderSupplier() {
        return () -> {
            final View view = header.view();
            if (view.getParent() instanceof ViewGroup) {
                ((ViewGroup) view.getParent()).removeView(view);
            }
            return view;
        };
    }

    @Override
    public void handleResult(@NonNull final SuggestedInfo result) {
        super.handleResult(result);
        if (header != null) {
            header.setHero(hero);
            header.setResume(resumeEntries);
        }
    }

    @Override
    public void hideLoading() {
        super.hideLoading();
        stopRefreshing();
    }

    @Override
    public void showEmptyState() {
        super.showEmptyState();
        stopRefreshing();
    }

    @Override
    public void handleError() {
        super.handleError();
        stopRefreshing();
    }

    private void stopRefreshing() {
        if (swipeRefresh != null) {
            swipeRefresh.setRefreshing(false);
        }
    }

    @Override
    protected Single<SuggestedInfo> loadResult(final boolean forceLoad) {
        final Context context = requireContext().getApplicationContext();
        return Single.fromCallable(() -> {
            // Reopening the tab within a few minutes reuses the last result; pull to refresh
            // or a restart builds a fresh one.
            final SuggestedInfo cached = cache;
            if (!forceLoad && cached != null
                    && System.currentTimeMillis() - cacheTime < CACHE_MILLIS) {
                return takeHero(applyFilters(cached));
            }
            final SuggestedInfo fresh = buildSuggestions(context);
            if (!fresh.getRelatedItems().isEmpty()) {
                cache = fresh;
                cacheTime = System.currentTimeMillis();
            }
            return takeHero(applyFilters(fresh));
        }).subscribeOn(Schedulers.io());
    }

    /** Pulls the first video out of the list; Home shows it as the big card on top. */
    private static SuggestedInfo takeHero(final SuggestedInfo info) {
        final List<InfoItem> items = new ArrayList<>(info.getRelatedItems());
        StreamInfoItem first = null;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i) instanceof StreamInfoItem) {
                first = (StreamInfoItem) items.remove(i);
                break;
            }
        }
        hero = first;
        return new SuggestedInfo(info.getServiceId(), items);
    }

    private static SuggestedInfo buildSuggestions(final Context context) {
        final List<StreamStatisticsEntry> history = new ArrayList<>(
                new HistoryRecordManager(context).getStreamStatistics().firstOrError()
                        .blockingGet());
        history.sort((a, b) -> b.getLatestAccessDate().compareTo(a.getLatestAccessDate()));

        final Set<String> watched = new HashSet<>();
        for (final StreamStatisticsEntry entry : history) {
            watched.add(entry.getStreamEntity().getUrl());
        }
        final Set<String> hiddenChannels = new HashSet<>(PreferenceManager
                .getDefaultSharedPreferences(context)
                .getStringSet(HIDDEN_CHANNELS_KEY, Collections.emptySet()));

        // Videos that were left part-way go first, so they are easy to pick up again.
        final List<HomeHeader.Resume> resume = new ArrayList<>();
        for (final StreamStatisticsEntry entry : history) {
            if (resume.size() >= MAX_RESUME) {
                break;
            }
            final long duration = entry.getStreamEntity().getDuration();
            final long progress = entry.getProgressMillis() / 1000;
            if (duration > 60 && progress > 30 && progress < duration * 95 / 100) {
                resume.add(new HomeHeader.Resume(entry.toStreamInfoItem(),
                        (int) (progress * 100 / duration), duration - progress));
            }
        }
        resumeEntries = resume;

        // Latest uploads of the channels you subscribe to. They are also used below as starting
        // points, so what you follow shapes the suggestions, not only what you watched last.
        final List<org.schabi.newpipe.database.stream.StreamWithState> feed = new ArrayList<>();
        try {
            feed.addAll(new org.schabi.newpipe.local.feed.FeedDatabaseManager(context)
                    .getStreams(org.schabi.newpipe.database.feed.model.FeedGroupEntity
                            .GROUP_ALL_ID, false, true, false).blockingGet());
        } catch (final Exception ignored) {
            // No subscriptions or no feed yet.
        }

        // How much each channel interests you: watched often or to the end counts more.
        final java.util.Map<String, Integer> weight = new java.util.HashMap<>();
        for (final StreamStatisticsEntry entry : history) {
            final String channel = entry.getStreamEntity().getUploaderUrl();
            if (channel == null) {
                continue;
            }
            final long duration = entry.getStreamEntity().getDuration() * 1000L;
            final int w = 1 + (int) Math.min(entry.getWatchCount(), 3)
                    + (duration > 0 && entry.getProgressMillis() * 2 >= duration ? 2 : 0);
            weight.merge(channel, w, Integer::sum);
        }

        // Starting points: the latest watched, a weighted random pick from older history so
        // long-term interests come back, and the newest video of some subscribed channels.
        final List<String[]> starts = new ArrayList<>();
        final Set<String> startChannels = new HashSet<>();
        final Set<String> startUrls = new HashSet<>();
        for (int i = 0; i < Math.min(4, history.size()); i++) {
            final StreamStatisticsEntry entry = history.get(i);
            if (startUrls.add(entry.getStreamEntity().getUrl())) {
                starts.add(new String[] {String.valueOf(entry.getStreamEntity().getServiceId()),
                        entry.getStreamEntity().getUrl()});
                startChannels.add(String.valueOf(entry.getStreamEntity().getUploaderUrl()));
            }
        }
        final java.util.Random random = new java.util.Random();
        final List<StreamStatisticsEntry> older = new ArrayList<>(
                history.subList(Math.min(4, history.size()), history.size()));
        older.sort((x, y) -> Double.compare(
                -weight.getOrDefault(String.valueOf(x.getStreamEntity().getUploaderUrl()), 1)
                        * (0.4 + random.nextDouble()),
                -weight.getOrDefault(String.valueOf(y.getStreamEntity().getUploaderUrl()), 1)
                        * (0.4 + random.nextDouble())));
        int olderPicked = 0;
        for (final StreamStatisticsEntry entry : older) {
            if (olderPicked >= 5) {
                break;
            }
            if (startChannels.add(String.valueOf(entry.getStreamEntity().getUploaderUrl()))
                    && startUrls.add(entry.getStreamEntity().getUrl())) {
                starts.add(new String[] {String.valueOf(entry.getStreamEntity().getServiceId()),
                        entry.getStreamEntity().getUrl()});
                olderPicked++;
            }
        }
        final List<org.schabi.newpipe.database.stream.StreamWithState> shuffledFeed =
                new ArrayList<>(feed);
        Collections.shuffle(shuffledFeed);
        int subPicked = 0;
        for (final org.schabi.newpipe.database.stream.StreamWithState entry : shuffledFeed) {
            if (subPicked >= 5) {
                break;
            }
            if (startChannels.add(String.valueOf(entry.getStream().getUploaderUrl()))
                    && startUrls.add(entry.getStream().getUrl())) {
                starts.add(new String[] {String.valueOf(entry.getStream().getServiceId()),
                        entry.getStream().getUrl()});
                subPicked++;
            }
        }

        final List<List<InfoItem>> sources = new ArrayList<>();
        int serviceId = ServiceList.YouTube.getServiceId();
        // Fetch the related videos of all starting points in parallel.
        final ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, starts.size()));
        final List<Future<StreamInfo>> futures = new ArrayList<>();
        for (final String[] start : starts) {
            futures.add(pool.submit(() -> ExtractorHelper.getStreamInfo(
                    Integer.parseInt(start[0]), start[1], false).blockingGet()));
        }
        for (final Future<StreamInfo> future : futures) {
            try {
                final StreamInfo info = future.get(25, TimeUnit.SECONDS);
                serviceId = info.getServiceId();
                sources.add(new ArrayList<>(info.getRelatedItems()));
            } catch (final Exception ignored) {
                // Skip a source that fails to load; the others still produce suggestions.
            }
        }
        pool.shutdownNow();

        // Round-robin over the sources so no single video dominates. At most two videos per
        // channel up front, anything from channels you pushed away goes last or is dropped.
        final List<InfoItem> merged = new ArrayList<>();
        final List<InfoItem> overflow = new ArrayList<>();
        final List<InfoItem> demoted = new ArrayList<>();
        final java.util.Map<String, Integer> perChannel = new java.util.HashMap<>();
        final Set<String> seen = new HashSet<>();
        for (int round = 0; merged.size() < MAX_ITEMS; round++) {
            boolean any = false;
            for (final List<InfoItem> source : sources) {
                if (round >= source.size()) {
                    continue;
                }
                any = true;
                final InfoItem item = source.get(round);
                if (!(item instanceof StreamInfoItem) || watched.contains(item.getUrl())
                        || hiddenChannels.contains(((StreamInfoItem) item).getUploaderUrl())
                        || !seen.add(item.getUrl())
                        || org.schabi.newpipe.util.InterestProfile
                        .isDisliked(context, item.getUrl())) {
                    continue;
                }
                final int penalty = org.schabi.newpipe.util.InterestProfile
                        .penalty(context, (StreamInfoItem) item);
                if (penalty >= 6) {
                    continue;
                }
                if (penalty > 0) {
                    demoted.add(item);
                    continue;
                }
                final int taken = perChannel.merge(
                        String.valueOf(((StreamInfoItem) item).getUploaderUrl()), 1,
                        Integer::sum);
                (taken > 2 ? overflow : merged).add(item);
            }
            if (!any) {
                break;
            }
        }
        merged.addAll(overflow);
        merged.addAll(demoted);

        // Videos uploaded today by your channels go to the very top; older uploads from them
        // are mixed in, one after every two suggestions.
        final java.time.OffsetDateTime dayAgo = java.time.OffsetDateTime.now().minusHours(24);
        final List<InfoItem> todayItems = new ArrayList<>();
        final List<InfoItem> subscriptionItems = new ArrayList<>();
        for (final org.schabi.newpipe.database.stream.StreamWithState entry : feed) {
            final InfoItem item = entry.getStream().toStreamInfoItem();
            if (watched.contains(item.getUrl())
                    || org.schabi.newpipe.util.InterestProfile.isDisliked(context, item.getUrl())
                    || !seen.add(item.getUrl())) {
                // A suggestion may already hold it; today's uploads still move up below.
                if (!watched.contains(item.getUrl()) && entry.getStream().getUploadDate() != null
                        && entry.getStream().getUploadDate().isAfter(dayAgo)
                        && !org.schabi.newpipe.util.InterestProfile
                        .isDisliked(context, item.getUrl())) {
                    merged.remove(item);
                    merged.removeIf(m -> m.getUrl().equals(item.getUrl()));
                    todayItems.add(item);
                }
                continue;
            }
            if (entry.getStream().getUploadDate() != null
                    && entry.getStream().getUploadDate().isAfter(dayAgo)) {
                todayItems.add(item);
            } else if (subscriptionItems.size() < 40
                    && !hiddenChannels.contains(((StreamInfoItem) item).getUploaderUrl())) {
                subscriptionItems.add(item);
            }
        }
        if (!subscriptionItems.isEmpty()) {
            final List<InfoItem> withSubs = new ArrayList<>();
            int subIndex = 0;
            for (int i = 0; i < merged.size(); i++) {
                withSubs.add(merged.get(i));
                if (i % 2 == 1 && subIndex < subscriptionItems.size()) {
                    withSubs.add(subscriptionItems.get(subIndex++));
                }
            }
            while (subIndex < subscriptionItems.size()) {
                withSubs.add(subscriptionItems.get(subIndex++));
            }
            merged.clear();
            merged.addAll(withSubs);
        }
        merged.addAll(0, todayItems);

        if (merged.isEmpty()) {
            try {
                final StreamingService service = ServiceList.YouTube;
                final KioskInfo trending = KioskInfo.getInfo(service,
                        service.getKioskList().getDefaultKioskExtractor().getUrl());
                serviceId = service.getServiceId();
                for (final InfoItem item : trending.getRelatedItems()) {
                    if (!watched.contains(item.getUrl()) && seen.add(item.getUrl())) {
                        merged.add(item);
                    }
                }
            } catch (final Exception ignored) {
                // Trending is unavailable; the search fallback below fills the feed.
            }
        }
        if (merged.isEmpty()) {
            // YouTube's Trending page is often unavailable. Fill a fresh install with popular
            // searches so the feed is never empty.
            for (final String query : new String[] {"popular music", "funny videos",
                    "gaming highlights", "documentary"}) {
                try {
                    final StreamingService service = ServiceList.YouTube;
                    final org.schabi.newpipe.extractor.search.SearchInfo search =
                            org.schabi.newpipe.extractor.search.SearchInfo.getInfo(service,
                                    service.getSearchQHFactory().fromQuery(query));
                    serviceId = service.getServiceId();
                    int taken = 0;
                    for (final InfoItem item : search.getRelatedItems()) {
                        if (item instanceof StreamInfoItem && taken++ < 8
                                && !watched.contains(item.getUrl()) && seen.add(item.getUrl())) {
                            merged.add(item);
                        }
                    }
                } catch (final Exception ignored) {
                    // That query failed; the others may still work.
                }
            }
        }
        // Trending music from the other built-in services, mixed in below.
        // The five requests are independent, so they run side by side instead of one after the
        // other.
        final List<InfoItem> extras = Collections.synchronizedList(new ArrayList<>());
        final List<Runnable> extraTasks = new ArrayList<>();
        for (final StreamingService service : new StreamingService[] {
                ServiceList.SoundCloud, ServiceList.Bandcamp, ServiceList.PeerTube}) {
            extraTasks.add(() -> {
                try {
                    final KioskInfo kiosk = KioskInfo.getInfo(service,
                            service.getKioskList().getDefaultKioskExtractor().getUrl());
                    for (final InfoItem item : kiosk.getRelatedItems()) {
                        if (item instanceof StreamInfoItem) {
                            extras.add(item);
                        }
                    }
                } catch (final Exception ignored) {
                    // That service is unavailable right now; the rest still shows.
                }
            });
        }
        // Podcast episodes found by searching, tagged so the Podcasts chip can pick them out.
        for (final StreamingService service : new StreamingService[] {
                ServiceList.YouTube, ServiceList.SoundCloud}) {
            extraTasks.add(() -> {
                try {
                    final org.schabi.newpipe.extractor.search.SearchInfo search =
                            org.schabi.newpipe.extractor.search.SearchInfo.getInfo(service,
                                    service.getSearchQHFactory()
                                            .fromQuery("podcast full episode"));
                    int taken = 0;
                    for (final InfoItem item : search.getRelatedItems()) {
                        if (item instanceof StreamInfoItem && !watched.contains(item.getUrl())
                                && taken++ < 12) {
                            PODCAST_URLS.add(item.getUrl());
                            extras.add(item);
                        }
                    }
                } catch (final Exception ignored) {
                    // Search is unavailable; the Podcasts chip stays empty.
                }
            });
        }
        final ExecutorService extraPool = Executors.newFixedThreadPool(extraTasks.size());
        final List<Future<?>> extraFutures = new ArrayList<>();
        for (final Runnable task : extraTasks) {
            extraFutures.add(extraPool.submit(task));
        }
        for (final Future<?> future : extraFutures) {
            try {
                future.get(25, TimeUnit.SECONDS);
            } catch (final Exception ignored) {
                // A slow source is dropped; the others still show.
            }
        }
        extraPool.shutdownNow();
        // Livestreams go to the back; the order within each group is kept.
        final List<InfoItem> ordered = new ArrayList<>();
        final List<InfoItem> live = new ArrayList<>();
        for (final InfoItem item : merged) {
            final boolean isLive = item instanceof StreamInfoItem
                    && ((StreamInfoItem) item).getStreamType().name().contains("LIVE");
            (isLive ? live : ordered).add(item);
        }
        // A light sprinkle of the other services: one after every twelve YouTube items. The rest
        // follow at the end, so the Music and Podcasts filters still have their full lists.
        Collections.shuffle(extras);
        final List<InfoItem> mixed = new ArrayList<>();
        int extraIndex = 0;
        for (int i = 0; i < ordered.size(); i++) {
            mixed.add(ordered.get(i));
            if (i % 12 == 11 && extraIndex < extras.size()) {
                mixed.add(extras.get(extraIndex++));
            }
        }
        while (extraIndex < extras.size()) {
            mixed.add(extras.get(extraIndex++));
        }
        mixed.addAll(live);
        return new SuggestedInfo(serviceId, mixed);
    }

    /**
     * Autoplay candidates that match the type chosen on the Suggested tab.
     *
     * @param related related items of the current stream
     * @return matching items, or all of them when Everything is selected
     */
    public static List<InfoItem> autoplayCandidates(final List<InfoItem> related) {
        final List<InfoItem> pool = new ArrayList<>();
        for (final InfoItem item : related) {
            if (typeMatches(item) && !org.schabi.newpipe.util.InterestProfile
                    .skipForAutoplay(item.getUrl())) {
                pool.add(item);
            }
        }
        final SuggestedInfo cached = cache;
        if (pool.isEmpty() && cached != null) {
            for (final InfoItem item : cached.getRelatedItems()) {
                if (typeMatches(item) && !org.schabi.newpipe.util.InterestProfile
                        .skipForAutoplay(item.getUrl())) {
                    pool.add(item);
                }
            }
        }
        return pool;
    }

    /** Drops the cached suggestions so the next Home load is rebuilt. */
    public static void invalidate() {
        cache = null;
    }

    private static boolean typeMatches(final InfoItem item) {
        if (typeFilter == TYPE_PODCAST) {
            return PODCAST_URLS.contains(item.getUrl());
        }
        return typeFilter == TYPE_ALL || (typeFilter == TYPE_MUSIC) == isMusic(item);
    }

    private static boolean isMusic(final InfoItem item) {
        return item.getServiceId() == ServiceList.SoundCloud.getServiceId()
                || item.getServiceId() == ServiceList.Bandcamp.getServiceId()
                || (item instanceof StreamInfoItem && ((StreamInfoItem) item).getStreamType()
                        == org.schabi.newpipe.extractor.stream.StreamType.AUDIO_STREAM);
    }

    private static SuggestedInfo applyFilters(final SuggestedInfo info) {
        final List<InfoItem> kept = new ArrayList<>();
        for (final InfoItem item : info.getRelatedItems()) {
            // Podcast search results only appear under the Podcasts filter.
            if (typeFilter != TYPE_PODCAST && PODCAST_URLS.contains(item.getUrl())) {
                continue;
            }
            if (sourceFilter >= 0 && item.getServiceId() != sourceFilter) {
                continue;
            }
            if (typeFilter == TYPE_PODCAST && !PODCAST_URLS.contains(item.getUrl())) {
                continue;
            }
            if (typeFilter == TYPE_MUSIC && !isMusic(item)) {
                continue;
            }
            if (typeFilter == TYPE_VIDEO
                    && (isMusic(item)
                    || (item.getServiceId() != ServiceList.YouTube.getServiceId()
                    && item.getServiceId() != ServiceList.PeerTube.getServiceId()))) {
                continue;
            }
            kept.add(item);
        }
        return new SuggestedInfo(info.getServiceId(), kept);
    }

    @Override
    protected Single<ListExtractor.InfoItemsPage<InfoItem>> loadMoreItemsLogic() {
        return Single.fromCallable(ListExtractor.InfoItemsPage::emptyPage);
    }

    @Override
    protected void initViews(final View rootView, final Bundle savedInstanceState) {
        super.initViews(rootView, savedInstanceState);
        // Swipe right to add to the queue, swipe left to hide the channel from Suggested.
        new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(0,
                ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT) {
            @Override
            public int getSwipeDirs(@NonNull final RecyclerView recyclerView,
                                    @NonNull final RecyclerView.ViewHolder viewHolder) {
                // The Home header (position 0) is not a video.
                return viewHolder.getBindingAdapterPosition() == 0
                        ? 0 : super.getSwipeDirs(recyclerView, viewHolder);
            }

            @Override
            public boolean onMove(@NonNull final RecyclerView recyclerView,
                                  @NonNull final RecyclerView.ViewHolder viewHolder,
                                  @NonNull final RecyclerView.ViewHolder target) {
                return false;
            }

            @Override
            public void onSwiped(@NonNull final RecyclerView.ViewHolder viewHolder,
                                 final int direction) {
                final int position = viewHolder.getBindingAdapterPosition() - 1;
                final List<InfoItem> items = infoListAdapter.getItemsList();
                if (position < 0 || position >= items.size()
                        || !(items.get(position) instanceof StreamInfoItem)) {
                    infoListAdapter.notifyDataSetChanged();
                    return;
                }
                final StreamInfoItem item = (StreamInfoItem) items.get(position);
                if (direction == ItemTouchHelper.RIGHT) {
                    final Context appContext = requireContext().getApplicationContext();
                    org.schabi.newpipe.util.V2QueueBar.show(requireActivity(),
                            "Queue \"" + item.getName() + "\"",
                            () -> NavigationHelper.enqueueNextOnPlayer(appContext,
                                    new SinglePlayQueue(item), false),
                            () -> NavigationHelper.enqueueOnPlayer(appContext,
                                    new SinglePlayQueue(item), false));
                    infoListAdapter.notifyItemChanged(position + 1);
                } else {
                    final SharedPreferences prefs = PreferenceManager
                            .getDefaultSharedPreferences(requireContext());
                    final Set<String> hidden = new HashSet<>(
                            prefs.getStringSet(HIDDEN_CHANNELS_KEY, Collections.emptySet()));
                    hidden.add(item.getUploaderUrl());
                    prefs.edit().putStringSet(HIDDEN_CHANNELS_KEY, hidden).apply();
                    cache = null;
                    items.remove(position);
                    infoListAdapter.notifyItemRemoved(position + 1);
                    Snackbar.make(itemsList,
                            getString(R.string.suggested_hidden, item.getUploaderName()),
                            Snackbar.LENGTH_LONG)
                            .setAction(R.string.suggested_undo, v -> {
                                final Set<String> restored = new HashSet<>(prefs.getStringSet(
                                        HIDDEN_CHANNELS_KEY, Collections.emptySet()));
                                restored.remove(item.getUploaderUrl());
                                prefs.edit().putStringSet(HIDDEN_CHANNELS_KEY, restored).apply();
                                cache = null;
                                final int at = Math.min(position, items.size());
                                items.add(at, item);
                                infoListAdapter.notifyItemInserted(at + 1);
                            })
                            .show();
                }
            }
        }).attachToRecyclerView(itemsList);
    }

    @Override
    protected ItemViewMode getItemViewMode() {
        // Big full-width cards suit a browsing feed.
        return ItemViewMode.CARD;
    }

    @Override
    public void setTitle(final String title) {
        // Nothing to do - keep the host's title
    }

    private static final int MENU_REFRESH = 9101;
    private static final int MENU_UNHIDE = 9102;

    @Override
    public void onCreateOptionsMenu(@NonNull final Menu menu,
                                    @NonNull final MenuInflater inflater) {
        menu.add(Menu.NONE, MENU_REFRESH, Menu.NONE, R.string.suggested_refresh)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        menu.add(Menu.NONE, MENU_UNHIDE, Menu.NONE, R.string.suggested_unhide)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull final MenuItem item) {
        if (item.getItemId() == MENU_REFRESH) {
            cache = null;
            reloadContent();
            return true;
        } else if (item.getItemId() == MENU_UNHIDE) {
            PreferenceManager.getDefaultSharedPreferences(requireContext()).edit()
                    .remove(HIDDEN_CHANNELS_KEY).apply();
            cache = null;
            Toast.makeText(requireContext(), R.string.suggested_unhidden,
                    Toast.LENGTH_SHORT).show();
            reloadContent();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
