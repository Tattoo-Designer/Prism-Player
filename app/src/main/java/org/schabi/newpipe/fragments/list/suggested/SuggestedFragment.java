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
        // Source and type chips above the list.
        final android.widget.LinearLayout root = new android.widget.LinearLayout(requireContext());
        root.setOrientation(android.widget.LinearLayout.VERTICAL);
        root.addView(chipScroller(
                new String[] {"Everything", "Video", "Music", "Podcasts"},
                new int[] {TYPE_ALL, TYPE_VIDEO, TYPE_MUSIC, TYPE_PODCAST}, false));
        final android.widget.TextView heading = new android.widget.TextView(requireContext());
        heading.setText("Tonight for you");
        heading.setTextColor(0xFFFFFFFF);
        heading.setTextSize(18);
        heading.setTypeface(null, android.graphics.Typeface.BOLD);
        final float dp = getResources().getDisplayMetrics().density;
        heading.setPadding((int) (20 * dp), (int) (6 * dp), (int) (20 * dp), (int) (2 * dp));
        root.addView(heading);
        root.addView(swipeRefresh, new android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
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
                return applyFilters(cached);
            }
            final SuggestedInfo fresh = buildSuggestions(context);
            if (!fresh.getRelatedItems().isEmpty()) {
                cache = fresh;
                cacheTime = System.currentTimeMillis();
            }
            return applyFilters(fresh);
        }).subscribeOn(Schedulers.io());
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
        final List<InfoItem> resume = new ArrayList<>();
        for (final StreamStatisticsEntry entry : history) {
            if (resume.size() >= MAX_RESUME) {
                break;
            }
            final long duration = entry.getStreamEntity().getDuration();
            final long progress = entry.getProgressMillis() / 1000;
            if (duration > 60 && progress > 30 && progress < duration * 95 / 100) {
                resume.add(entry.toStreamInfoItem());
            }
        }

        final List<List<InfoItem>> sources = new ArrayList<>();
        int serviceId = ServiceList.YouTube.getServiceId();
        // Fetch the related videos of the recent history in parallel.
        final int count = Math.min(HISTORY_SOURCES, history.size());
        final ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, count));
        final List<Future<StreamInfo>> futures = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            final StreamStatisticsEntry entry = history.get(i);
            futures.add(pool.submit(() -> ExtractorHelper.getStreamInfo(
                    entry.getStreamEntity().getServiceId(),
                    entry.getStreamEntity().getUrl(), false).blockingGet()));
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

        final List<InfoItem> merged = new ArrayList<>();
        final Set<String> seen = new HashSet<>();
        for (int round = 0; merged.size() < MAX_ITEMS; round++) {
            boolean any = false;
            for (final List<InfoItem> source : sources) {
                if (round >= source.size()) {
                    continue;
                }
                any = true;
                final InfoItem item = source.get(round);
                if (item instanceof StreamInfoItem && !watched.contains(item.getUrl())
                        && !hiddenChannels.contains(
                                ((StreamInfoItem) item).getUploaderUrl())
                        && seen.add(item.getUrl())) {
                    merged.add(item);
                }
            }
            if (!any) {
                break;
            }
        }

        // Latest videos from the channels you subscribe to: one after every two of the
        // suggestions based on what you watched.
        final List<InfoItem> subscriptionItems = new ArrayList<>();
        try {
            final List<org.schabi.newpipe.database.stream.StreamWithState> feed =
                    new org.schabi.newpipe.local.feed.FeedDatabaseManager(context)
                            .getStreams(org.schabi.newpipe.database.feed.model.FeedGroupEntity
                                    .GROUP_ALL_ID, false, true, false).blockingGet();
            for (final org.schabi.newpipe.database.stream.StreamWithState entry : feed) {
                final InfoItem item = entry.getStream().toStreamInfoItem();
                if (subscriptionItems.size() < 40 && !watched.contains(item.getUrl())
                        && !hiddenChannels.contains(((StreamInfoItem) item).getUploaderUrl())
                        && seen.add(item.getUrl())) {
                    subscriptionItems.add(item);
                }
            }
        } catch (final Exception ignored) {
            // No subscriptions or no feed yet; the other suggestions still show.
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
        final List<InfoItem> ordered = new ArrayList<>(resume);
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
            if (typeMatches(item)) {
                pool.add(item);
            }
        }
        final SuggestedInfo cached = cache;
        if (pool.isEmpty() && cached != null) {
            for (final InfoItem item : cached.getRelatedItems()) {
                if (typeMatches(item)) {
                    pool.add(item);
                }
            }
        }
        return pool;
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

    private View makeChip(final String label, final boolean selected,
                          final View.OnClickListener listener) {
        final android.widget.TextView chip = new android.widget.TextView(requireContext());
        chip.setText(label);
        chip.setTextSize(13);
        chip.setTextColor(0xFFFFFFFF);
        chip.setAlpha(selected ? 1f : 0.6f);
        chip.setGravity(android.view.Gravity.CENTER);
        if (selected) {
            chip.setBackgroundResource(R.drawable.vita_segment_on);
        }
        final float d = getResources().getDisplayMetrics().density;
        chip.setPadding((int) (6 * d), (int) (8 * d), (int) (6 * d), (int) (8 * d));
        final android.widget.LinearLayout.LayoutParams lp =
                new android.widget.LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins((int) (2 * d), (int) (2 * d), (int) (2 * d), (int) (2 * d));
        chip.setLayoutParams(lp);
        chip.setOnClickListener(listener);
        return chip;
    }

    private void fillChipRow(final android.widget.LinearLayout row, final String[] labels,
                             final int[] values, final boolean source) {
        row.removeAllViews();
        for (int i = 0; i < labels.length; i++) {
            final int value = values[i];
            final boolean selected = source ? sourceFilter == value : typeFilter == value;
            row.addView(makeChip(labels[i], selected, v -> {
                org.schabi.newpipe.util.Feedback.tap(v);
                if (source) {
                    sourceFilter = value;
                } else {
                    typeFilter = value;
                }
                fillChipRow(row, labels, values, source);
                // The filters apply to the cached result, so no new network round is needed.
                startLoading(false);
            }));
        }
    }

    private android.widget.LinearLayout chipScroller(final String[] labels,
                                                     final int[] values,
                                                     final boolean source) {
        final float d = getResources().getDisplayMetrics().density;
        final android.widget.LinearLayout row = new android.widget.LinearLayout(requireContext());
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        row.setBackgroundResource(R.drawable.vita_segment_bg);
        row.setElevation(0);
        row.setPadding((int) (3 * d), (int) (3 * d), (int) (3 * d), (int) (3 * d));
        final android.widget.LinearLayout.LayoutParams lp =
                new android.widget.LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins((int) (14 * d), (int) (6 * d), (int) (14 * d), (int) (4 * d));
        row.setLayoutParams(lp);
        fillChipRow(row, labels, values, source);
        return row;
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
            public boolean onMove(@NonNull final RecyclerView recyclerView,
                                  @NonNull final RecyclerView.ViewHolder viewHolder,
                                  @NonNull final RecyclerView.ViewHolder target) {
                return false;
            }

            @Override
            public void onSwiped(@NonNull final RecyclerView.ViewHolder viewHolder,
                                 final int direction) {
                final int position = viewHolder.getBindingAdapterPosition();
                final List<InfoItem> items = infoListAdapter.getItemsList();
                if (position < 0 || position >= items.size()
                        || !(items.get(position) instanceof StreamInfoItem)) {
                    infoListAdapter.notifyDataSetChanged();
                    return;
                }
                final StreamInfoItem item = (StreamInfoItem) items.get(position);
                if (direction == ItemTouchHelper.RIGHT) {
                    NavigationHelper.enqueueOnPlayer(requireContext(), new SinglePlayQueue(item));
                    Toast.makeText(requireContext(), R.string.suggested_queued,
                            Toast.LENGTH_SHORT).show();
                    infoListAdapter.notifyItemChanged(position);
                } else {
                    final SharedPreferences prefs = PreferenceManager
                            .getDefaultSharedPreferences(requireContext());
                    final Set<String> hidden = new HashSet<>(
                            prefs.getStringSet(HIDDEN_CHANNELS_KEY, Collections.emptySet()));
                    hidden.add(item.getUploaderUrl());
                    prefs.edit().putStringSet(HIDDEN_CHANNELS_KEY, hidden).apply();
                    cache = null;
                    items.remove(position);
                    infoListAdapter.notifyItemRemoved(position);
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
                                infoListAdapter.notifyItemInserted(at);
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
