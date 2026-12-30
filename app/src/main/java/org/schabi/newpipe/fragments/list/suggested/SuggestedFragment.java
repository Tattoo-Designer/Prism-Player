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
import org.schabi.newpipe.dailymotion.DailymotionHome;
import org.schabi.newpipe.dailymotion.DailymotionService;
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
import org.schabi.newpipe.util.interest.InterestModel;
import org.schabi.newpipe.util.interest.InterestStore;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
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
    private static final long EXTRAS_MILLIS = 30 * 60 * 1000L;
    // A source gets this long to answer; Home is shown once about two thirds have.
    private static final long SOURCE_TIMEOUT_MILLIS = 8000L;
    private static final double EARLY_FRACTION = 0.65;

    private static final int TYPE_ALL = 0;
    private static final int TYPE_VIDEO = 1;
    private static final int TYPE_MUSIC = 2;
    private static final int TYPE_PODCAST = 3;
    private static final Set<String> PODCAST_URLS = Collections.synchronizedSet(new HashSet<>());
    // Live streams of subscribed channels: kept near the top of Home.
    private static final Set<String> PINNED_LIVE = Collections.synchronizedSet(new HashSet<>());
    private static int sourceFilter = -1;
    private static int typeFilter = TYPE_ALL;

    private SwipeRefreshLayout swipeRefresh;
    private HomeHeader header;
    // Whether the list was last built for Dailymotion, to rebuild when the source changes.
    private boolean showingDailymotion;
    // The big card at the top of Home and the "Continue watching" row; kept apart from the list.
    private static final int HOME_SHORTS = 6;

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
            rememberShown(requireContext().getApplicationContext());
            dropCache();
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
        current = new java.lang.ref.WeakReference<>(this);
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
    protected boolean keepItemsWhileLoading() {
        return true;
    }

    @Override
    protected void onSilentReloadStarted() {
        if (swipeRefresh != null) {
            swipeRefresh.setRefreshing(true);
        }
    }

    /**
     * The Home tab was tapped while Home is showing: the first tap goes back to the top, a
     * second one within 1.5 seconds (or one while already at the top) builds a new set of
     * suggestions. The list stays on screen until the new one is ready.
     */
    /** The Home tab was just opened from another tab; that tap must not refresh. */
    public static void onHomeSelected() {
        homeSelectedAt = System.currentTimeMillis();
    }

    private static volatile long homeSelectedAt;

    public static void onHomeReselected() {
        final SuggestedFragment fragment = current.get();
        if (fragment == null || !fragment.isAdded() || fragment.itemsList == null
                || fragment.getView() == null) {
            return;
        }
        final long now = System.currentTimeMillis();
        final boolean atTop = !fragment.itemsList.canScrollVertically(-1);
        final boolean second = now - fragment.lastHomeTap < 1500;
        fragment.lastHomeTap = now;
        if (now - homeSelectedAt < 1500) {
            // The tap that switched to Home may be followed by this one; only scroll up.
            fragment.itemsList.smoothScrollToPosition(0);
            return;
        }
        if (!atTop && !second) {
            final RecyclerView.LayoutManager manager = fragment.itemsList.getLayoutManager();
            if (manager instanceof androidx.recyclerview.widget.LinearLayoutManager
                    && ((androidx.recyclerview.widget.LinearLayoutManager) manager)
                    .findFirstVisibleItemPosition() > 12) {
                fragment.itemsList.scrollToPosition(0);
            } else {
                fragment.itemsList.smoothScrollToPosition(0);
            }
            return;
        }
        if (atTop || second) {
            fragment.lastHomeTap = 0;
            if (!fragment.isLoading.get()) {
                rememberShown(fragment.requireContext().getApplicationContext());
                dropCache();
                fragment.reloadContent();
            }
        }
    }

    private long lastHomeTap;

    @Override
    public void onResume() {
        super.onResume();
        if (showingDailymotion != DailymotionHome.isSelected(requireContext())) {
            reloadContent();
        }
        loadShorts();
    }

    /**
     * Fills the Shorts row of the header: the saved list at once, then a refreshed one. It is
     * shown only while Shorts are hidden from the video lists.
     */
    private void loadShorts() {
        if (header == null) {
            return;
        }
        final Context app = requireContext().getApplicationContext();
        if (!org.schabi.newpipe.util.ShortsFilter.isHidden(app)) {
            header.setShorts(Collections.emptyList(), this::openShorts);
            return;
        }
        final HomeHeader target = header;
        showShorts(target, org.schabi.newpipe.util.ShortsStore.loadSaved(app));
        Schedulers.io().scheduleDirect(() -> {
            final List<org.schabi.newpipe.util.ShortsStore.Item> found;
            try {
                found = org.schabi.newpipe.util.ShortsStore.refresh(app);
            } catch (final Exception e) {
                android.util.Log.w("PrismHome", "Could not load the Shorts", e);
                return;
            }
            AndroidSchedulers.mainThread().scheduleDirect(() -> {
                if (header == target && isAdded()) {
                    showShorts(target, found);
                    if (!found.isEmpty()) {
                        org.schabi.newpipe.fragments.ShortsFragment.warmUp(app);
                    }
                }
            });
        });
    }

    private void showShorts(final HomeHeader target,
                            final List<org.schabi.newpipe.util.ShortsStore.Item> shorts) {
        target.setShorts(shorts.subList(0, Math.min(HOME_SHORTS, shorts.size())),
                this::openShorts);
    }

    private void openShorts(final String url) {
        NavigationHelper.openShorts(getFM(), url);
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

    private static Plan plan(final Context context, final boolean full) {
        final int recentN = full ? 4 : 3;
        final int olderN = full ? 5 : 2;
        final int subN = full ? 5 : 3;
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
        final List<StreamStatisticsEntry> latest = new ArrayList<>(
                history.subList(0, Math.min(full ? 10 : recentN, history.size())));
        if (full) {
            // The newest watch always counts; the rest of the starting points change each time.
            if (latest.size() > 1) {
                Collections.shuffle(latest.subList(1, latest.size()));
            }
        }
        for (int i = 0; i < Math.min(recentN, latest.size()); i++) {
            final StreamStatisticsEntry entry = latest.get(i);
            if (startUrls.add(entry.getStreamEntity().getUrl())) {
                starts.add(new String[] {String.valueOf(entry.getStreamEntity().getServiceId()),
                        entry.getStreamEntity().getUrl()});
                startChannels.add(String.valueOf(entry.getStreamEntity().getUploaderUrl()));
            }
        }
        final java.util.Random random = new java.util.Random();
        final List<StreamStatisticsEntry> older = new ArrayList<>(history);
        older.removeIf(e -> startUrls.contains(e.getStreamEntity().getUrl()));
        // Random keys are drawn once per entry: a comparator that rolls dice on every call is
        // inconsistent and makes TimSort throw "Comparison method violates its general contract".
        final java.util.Map<StreamStatisticsEntry, Double> olderKey =
                new java.util.IdentityHashMap<>();
        for (final StreamStatisticsEntry entry : older) {
            olderKey.put(entry, -weight.getOrDefault(
                    String.valueOf(entry.getStreamEntity().getUploaderUrl()), 1)
                    * (0.4 + random.nextDouble()));
        }
        older.sort((x, y) -> Double.compare(olderKey.get(x), olderKey.get(y)));
        int olderPicked = 0;
        for (final StreamStatisticsEntry entry : older) {
            if (olderPicked >= olderN) {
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
            if (subPicked >= subN) {
                break;
            }
            if (startChannels.add(String.valueOf(entry.getStream().getUploaderUrl()))
                    && startUrls.add(entry.getStream().getUrl())) {
                starts.add(new String[] {String.valueOf(entry.getStream().getServiceId()),
                        entry.getStream().getUrl()});
                subPicked++;
            }
        }

        // Topics to search for: mostly top interests, some related ones, some older ones.
        final List<InterestModel.Pick> picks = InterestStore.get(context).pick(full ? 8 : 5);
        android.util.Log.d("Interests", "searching " + picks.stream()
                .map(p -> p.tag + ":" + p.kind)
                .collect(java.util.stream.Collectors.joining(", ")));

        return new Plan(watched, hiddenChannels, feed, starts, picks, full);
    }

    /** What a Home build starts from: the local history and feed, and the videos to expand. */
    private static final class Plan {
        final Set<String> watched;
        final Set<String> hiddenChannels;
        final List<org.schabi.newpipe.database.stream.StreamWithState> feed;
        final List<String[]> starts;
        final List<InterestModel.Pick> picks;
        // A manual refresh: shown videos are pushed down and the order gets some chance.
        final boolean full;

        Plan(final Set<String> watched, final Set<String> hiddenChannels,
             final List<org.schabi.newpipe.database.stream.StreamWithState> feed,
             final List<String[]> starts, final List<InterestModel.Pick> picks,
             final boolean full) {
            this.full = full;
            this.watched = watched;
            this.hiddenChannels = hiddenChannels;
            this.feed = feed;
            this.starts = starts;
            this.picks = picks;
        }
    }

    /** What one source answered. */
    private static final class Fetched {
        final int serviceId;
        final List<InfoItem> items;

        Fetched(final int serviceId, final List<InfoItem> items) {
            this.serviceId = serviceId;
            this.items = items;
        }
    }

    /** Videos found by searching YouTube for one topic. */
    private static Fetched searchTopic(final String topic) throws Exception {
        final StreamingService service = ServiceList.YouTube;
        final org.schabi.newpipe.extractor.search.SearchInfo search =
                org.schabi.newpipe.extractor.search.SearchInfo.getInfo(service,
                        service.getSearchQHFactory().fromQuery(topic,
                                Collections.singletonList("videos"), ""));
        final List<InfoItem> items = new ArrayList<>();
        for (final InfoItem item : search.getRelatedItems()) {
            if (item instanceof StreamInfoItem && items.size() < 20
                    && !org.schabi.newpipe.util.StreamTypeUtil
                    .isLiveStream(((StreamInfoItem) item).getStreamType())) {
                items.add(item);
            }
        }
        return new Fetched(service.getServiceId(), items);
    }

    /** Best matches first within one source; equal ones keep their order. */
    private static List<InfoItem> ranked(final List<InfoItem> source, final InterestStore store,
                                         final Set<String> subscribed) {
        final java.util.Map<InfoItem, Double> score = new java.util.IdentityHashMap<>();
        for (final InfoItem item : source) {
            score.put(item, item instanceof StreamInfoItem
                    ? store.rank((StreamInfoItem) item, subscribed) : 0.0);
        }
        final List<InfoItem> sorted = new ArrayList<>(source);
        sorted.sort((a, b) -> Double.compare(score.get(b), score.get(a)));
        return sorted;
    }

    /**
     * Builds the suggestions. Returns as soon as about two thirds of the sources answered (or
     * after a few seconds); sources that answer later are merged in and handed to onLate.
     * The result has no videos from the other services; those are mixed in by mixExtras.
     */
    private static SuggestedInfo buildSuggestions(final Context context, final boolean full,
                                                  final java.util.function.Consumer<SuggestedInfo>
                                                          onLate) {
        final Plan plan = plan(context, full);
        final int total = plan.starts.size() + plan.picks.size();
        final ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, total));
        final java.util.concurrent.CompletionService<Fetched> completion =
                new java.util.concurrent.ExecutorCompletionService<>(pool);
        for (final String[] start : plan.starts) {
            completion.submit(() -> {
                final StreamInfo info = ExtractorHelper.getStreamInfo(
                        Integer.parseInt(start[0]), start[1], false).blockingGet();
                return new Fetched(info.getServiceId(),
                        new ArrayList<>(info.getRelatedItems()));
            });
        }
        for (final InterestModel.Pick pick : plan.picks) {
            completion.submit(() -> searchTopic(pick.tag));
        }
        final long t0 = System.currentTimeMillis();
        final int needEarly = (int) Math.ceil(total * EARLY_FRACTION);
        final List<List<InfoItem>> sources = new ArrayList<>();
        int serviceId = ServiceList.YouTube.getServiceId();
        int finished = 0;
        while (finished < total && finished < needEarly) {
            final long left = SOURCE_TIMEOUT_MILLIS - (System.currentTimeMillis() - t0);
            if (left <= 0) {
                break;
            }
            final Future<Fetched> future = pollQuietly(completion, left);
            if (future == null) {
                break;
            }
            finished++;
            serviceId = collect(future, sources, serviceId);
        }
        final SuggestedInfo early = assemble(context, new ArrayList<>(sources), plan,
                serviceId, true);
        if (finished >= total || onLate == null) {
            pool.shutdownNow();
            return early;
        }
        // The slow sources get until the per-source timeout, then are merged in quietly.
        final int[] lateService = {serviceId};
        final int alreadyFinished = finished;
        new Thread(() -> {
            int done = alreadyFinished;
            boolean any = false;
            while (done < total) {
                final long left = SOURCE_TIMEOUT_MILLIS - (System.currentTimeMillis() - t0);
                if (left <= 0) {
                    break;
                }
                final Future<Fetched> future = pollQuietly(completion, left);
                if (future == null) {
                    break;
                }
                done++;
                final int before = sources.size();
                lateService[0] = collect(future, sources, lateService[0]);
                any |= sources.size() > before;
            }
            pool.shutdownNow();
            if (any) {
                onLate.accept(assemble(context, new ArrayList<>(sources), plan,
                        lateService[0], true));
            }
        }, "suggested-late").start();
        return early;
    }

    private static Future<Fetched> pollQuietly(
            final java.util.concurrent.CompletionService<Fetched> completion,
            final long millis) {
        try {
            return completion.poll(millis, TimeUnit.MILLISECONDS);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    private static int collect(final Future<Fetched> future, final List<List<InfoItem>> sources,
                               final int serviceId) {
        try {
            final Fetched fetched = future.get();
            sources.add(fetched.items);
            return fetched.serviceId;
        } catch (final Exception ignored) {
            // Skip a source that fails to load; the others still produce suggestions.
            return serviceId;
        }
    }

    /** Debug aid: the first 20 titles with their topic group and age. */
    private static void logTop(final String label, final List<InfoItem> list,
                               final java.util.Map<InfoItem, String> topicOf) {
        final StringBuilder sb = new StringBuilder(label).append(":");
        for (int i = 0; i < Math.min(20, list.size()); i++) {
            final InfoItem item = list.get(i);
            sb.append("\n ").append(i + 1).append(". [").append(topicOf.get(item)).append("] ")
                    .append(InterestStore.ageHours((StreamInfoItem) item)).append("h ")
                    .append(item.getName());
        }
        android.util.Log.d("HomeRank", sb.toString());
    }

    /** Merges the related videos of the sources with the stored feed into one Home list. */
    private static SuggestedInfo assemble(final Context context,
                                          final List<List<InfoItem>> sources, final Plan plan,
                                          final int startServiceId, final boolean allowNetwork) {
        final Set<String> watched = plan.watched;
        final Set<String> hiddenChannels = plan.hiddenChannels;
        final boolean hideShorts = org.schabi.newpipe.util.ShortsFilter.isHidden(context);
        final List<org.schabi.newpipe.database.stream.StreamWithState> feed = plan.feed;
        int serviceId = startServiceId;

        // Every candidate from every source competes on one score. At most two per channel go
        // up front, and no topic may take more than 3 of the first 10 places (about 30%
        // overall), so the feed is not one subject. Channels you pushed away go last or are
        // dropped.
        final List<InfoItem> merged = new ArrayList<>();
        final List<InfoItem> overflow = new ArrayList<>();
        final List<InfoItem> demoted = new ArrayList<>();
        final java.util.Map<String, Integer> perChannel = new java.util.HashMap<>();
        final Set<String> seen = new HashSet<>();
        final InterestStore store = InterestStore.get(context);
        final Set<String> subscribed = InterestStore.subscribedChannels(context);
        final Set<String> recent = plan.full ? recentShown(context) : Collections.emptySet();
        final java.util.Random jitter = new java.util.Random();
        final List<InfoItem> candidates = new ArrayList<>();
        final java.util.Map<InfoItem, Double> scoreOf = new java.util.IdentityHashMap<>();
        for (final List<InfoItem> source : sources) {
            for (final InfoItem item : source) {
                if (!(item instanceof StreamInfoItem) || watched.contains(item.getUrl())
                        || (hideShorts && org.schabi.newpipe.util.ShortsFilter
                        .isShort((StreamInfoItem) item))
                        || hiddenChannels.contains(((StreamInfoItem) item).getUploaderUrl())
                        || !seen.add(item.getUrl())
                        || org.schabi.newpipe.util.InterestProfile
                        .isDisliked(context, item.getUrl())
                        || store.isMuted((StreamInfoItem) item)) {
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
                double score = store.rank((StreamInfoItem) item, subscribed);
                if (InterestModel.tooOld(InterestStore.ageHours((StreamInfoItem) item), score)) {
                    continue;
                }
                if (plan.full) {
                    // A manual refresh shows something else: what was on screen lately goes
                    // down (it only comes back when little else is left) and ties get shaken.
                    if (recent.contains(item.getUrl())) {
                        score -= RECENT_PENALTY;
                    }
                    score += (jitter.nextDouble() - 0.5) * 1.6;
                }
                candidates.add(item);
                scoreOf.put(item, score);
            }
        }
        candidates.sort((a, b) -> Double.compare(scoreOf.get(b), scoreOf.get(a)));
        for (final InfoItem item : candidates) {
            final int taken = perChannel.merge(
                    String.valueOf(((StreamInfoItem) item).getUploaderUrl()), 1, Integer::sum);
            (taken > 2 ? overflow : merged).add(item);
        }
        final java.util.Map<InfoItem, String> topicOf = new java.util.IdentityHashMap<>();
        for (final InfoItem item : candidates) {
            final String topic = store.mainTopic((StreamInfoItem) item);
            if (topic != null) {
                topicOf.put(item, topic);
            }
        }
        final List<InfoItem> varied = InterestModel.diversify(merged, topicOf::get);
        if (android.util.Log.isLoggable("HomeRank", android.util.Log.DEBUG)) {
            logTop("by score only", merged, topicOf);
            logTop("after variety", varied, topicOf);
        }
        merged.clear();
        merged.addAll(varied);
        merged.addAll(InterestModel.diversify(overflow, topicOf::get));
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
            } else if (!hiddenChannels.contains(((StreamInfoItem) item).getUploaderUrl())) {
                subscriptionItems.add(item);
            }
        }
        final List<InfoItem> bestSubs = ranked(subscriptionItems, store, subscribed);
        if (plan.full) {
            // Older uploads of your channels that you were just shown wait at the back.
            final List<InfoItem> fresh = new ArrayList<>();
            final List<InfoItem> shownBefore = new ArrayList<>();
            for (final InfoItem item : bestSubs) {
                (recent.contains(item.getUrl()) ? shownBefore : fresh).add(item);
            }
            bestSubs.clear();
            bestSubs.addAll(fresh);
            bestSubs.addAll(shownBefore);
        }
        subscriptionItems.clear();
        subscriptionItems.addAll(bestSubs.subList(0, Math.min(40, bestSubs.size())));
        final List<InfoItem> bestToday = ranked(todayItems, store, subscribed);
        todayItems.clear();
        todayItems.addAll(bestToday);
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
        if (plan.full) {
            // Today's uploads you were just shown drop below the first suggestions, and no more
            // than six sit at the very top, so each refresh opens with something different.
            final List<InfoItem> top = new ArrayList<>();
            final List<InfoItem> later = new ArrayList<>();
            for (final InfoItem item : todayItems) {
                (recent.contains(item.getUrl()) || top.size() >= 6 ? later : top).add(item);
            }
            merged.addAll(0, top);
            merged.addAll(Math.min(12, merged.size()), later);
        } else {
            merged.addAll(0, todayItems);
        }

        if (merged.isEmpty() && allowNetwork) {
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
        if (merged.isEmpty() && allowNetwork) {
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
        PINNED_LIVE.clear();
        final List<InfoItem> liveFeed = new ArrayList<>();
        for (final org.schabi.newpipe.database.stream.StreamWithState entry : feed) {
            if (org.schabi.newpipe.util.StreamTypeUtil.isLiveStream(entry.getStream().getStreamType())
                    && !hiddenChannels.contains(entry.getStream().getUploaderUrl())) {
                final InfoItem liveItem = entry.getStream().toStreamInfoItem();
                merged.removeIf(m -> m.getUrl().equals(liveItem.getUrl()));
                liveFeed.add(liveItem);
                PINNED_LIVE.add(liveItem.getUrl());
            }
        }
        // mixExtras places them near the top, not glued to it.
        merged.addAll(liveFeed);
        return mixExtras(new SuggestedInfo(serviceId, merged), Collections.emptyList());
    }

    /** Videos from the other built-in services: trending music and podcast searches. */
    private static List<InfoItem> fetchExtras(final Context context) {
        final Set<String> watched = new HashSet<>();
        for (final StreamStatisticsEntry entry : new HistoryRecordManager(context)
                .getStreamStatistics().firstOrError().blockingGet()) {
            watched.add(entry.getStreamEntity().getUrl());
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
                future.get(12, TimeUnit.SECONDS);
            } catch (final Exception ignored) {
                // A slow source is dropped; the others still show.
            }
        }
        extraPool.shutdownNow();
        return new ArrayList<>(extras);
    }

    /** Sprinkles the extra videos into the list and moves livestreams to the back. */
    private static SuggestedInfo mixExtras(final SuggestedInfo base, final List<InfoItem> extrasIn) {
        final List<InfoItem> merged = base.getRelatedItems();
        final int serviceId = base.getServiceId();
        final List<InfoItem> extras = new ArrayList<>(extrasIn);
        if (org.schabi.newpipe.util.ShortsFilter.isHidden(org.schabi.newpipe.App.getInstance())) {
            extras.removeIf(e -> e instanceof StreamInfoItem
                    && org.schabi.newpipe.util.ShortsFilter.isShort((StreamInfoItem) e));
        }
        final List<InfoItem> pinned = new ArrayList<>();
        // Livestreams go to the back; the order within each group is kept.
        final List<InfoItem> ordered = new ArrayList<>();
        final List<InfoItem> live = new ArrayList<>();
        for (final InfoItem item : merged) {
            final boolean isLive = item instanceof StreamInfoItem
                    && ((StreamInfoItem) item).getStreamType().name().contains("LIVE");
            (isLive ? (PINNED_LIVE.contains(item.getUrl()) ? pinned : live) : ordered).add(item);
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
        // Live streams of subscribed channels: somewhere in ranks 2 to 8, spaced apart.
        int at = -1;
        for (final InfoItem item : pinned) {
            at = Math.max(at + 2, 1 + Math.floorMod(item.getUrl().hashCode(), 4));
            mixed.add(Math.min(at, mixed.size()), item);
        }
        return new SuggestedInfo(serviceId, mixed);
    }

    // ------------------------------------------------------------------------------------
    // Home loading: show something at once, then improve it quietly in the background.
    // ------------------------------------------------------------------------------------

    private static final java.util.concurrent.atomic.AtomicBoolean REBUILDING =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicBoolean FETCHING_EXTRAS =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static volatile SuggestedInfo lastBase;
    private static volatile List<InfoItem> extrasCache;
    private static volatile long extrasTime;
    // Set when the list was cleared on purpose (a channel was hidden, a video marked), so the
    // saved copy on disk must not be shown again.
    private static volatile boolean skipDisk;
    private static volatile java.lang.ref.WeakReference<SuggestedFragment> current =
            new java.lang.ref.WeakReference<>(null);

    private static final String RECENT_SHOWN_KEY = "home_recent_shown";
    private static final int RECENT_KEEP = 150;
    private static final int RECENT_REMEMBER = 40;
    private static final long RECENT_MAX_AGE_MILLIS = 3L * 24 * 60 * 60 * 1000;
    private static final double RECENT_PENALTY = 4.0;

    /** Videos shown on Home in the last few refreshes (a small list kept in the settings). */
    private static Set<String> recentShown(final Context context) {
        final Set<String> urls = new HashSet<>();
        final long oldest = System.currentTimeMillis() - RECENT_MAX_AGE_MILLIS;
        for (final String entry : PreferenceManager.getDefaultSharedPreferences(context)
                .getStringSet(RECENT_SHOWN_KEY, Collections.emptySet())) {
            final int bar = entry.lastIndexOf('|');
            try {
                if (bar > 0 && Long.parseLong(entry.substring(bar + 1)) >= oldest) {
                    urls.add(entry.substring(0, bar));
                }
            } catch (final NumberFormatException ignored) {
                // A damaged entry is skipped.
            }
        }
        return urls;
    }

    /** Remembers the top of the list on screen, just before a manual refresh replaces it. */
    private static void rememberShown(final Context context) {
        final SuggestedInfo shown = cache;
        if (shown == null || org.schabi.newpipe.util.interest.Incognito.isOn(context)) {
            return;
        }
        final long now = System.currentTimeMillis();
        final java.util.Map<String, Long> all = new java.util.HashMap<>();
        for (final String entry : PreferenceManager.getDefaultSharedPreferences(context)
                .getStringSet(RECENT_SHOWN_KEY, Collections.emptySet())) {
            final int bar = entry.lastIndexOf('|');
            try {
                if (bar > 0) {
                    all.put(entry.substring(0, bar), Long.parseLong(entry.substring(bar + 1)));
                }
            } catch (final NumberFormatException ignored) {
                // A damaged entry is skipped.
            }
        }
        int added = 0;
        for (final InfoItem item : shown.getRelatedItems()) {
            if (added >= RECENT_REMEMBER) {
                break;
            }
            all.put(item.getUrl(), now);
            added++;
        }
        final List<java.util.Map.Entry<String, Long>> sorted = new ArrayList<>(all.entrySet());
        sorted.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
        final Set<String> out = new HashSet<>();
        for (int i = 0; i < Math.min(RECENT_KEEP, sorted.size()); i++) {
            out.add(sorted.get(i).getKey() + "|" + sorted.get(i).getValue());
        }
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                .putStringSet(RECENT_SHOWN_KEY, out).apply();
    }

    private static void dropCache() {
        cache = (SuggestedInfo) null;
        skipDisk = true;
    }

    @Override
    protected Single<SuggestedInfo> loadResult(final boolean forceLoad) {
        final Context context = requireContext().getApplicationContext();
        showingDailymotion = DailymotionHome.isSelected(context);
        if (showingDailymotion) {
            // Kept apart from the usual list, its cache and its copy on disk.
            return Single.fromCallable(() -> takeHero(applyFilters(new SuggestedInfo(
                    DailymotionService.SERVICE_ID,
                    DailymotionHome.load(context, forceLoad))))).subscribeOn(Schedulers.io());
        }
        return Single.fromCallable(() -> {
            SuggestedInfo cached = cache;
            boolean fromDisk = false;
            if (!forceLoad && cached == null && !skipDisk) {
                cached = loadFromDisk(context);
                fromDisk = cached != null;
            }
            if (!forceLoad && cached != null) {
                if (fromDisk) {
                    // Only the Continue row is needed from the local database.
                    plan(context, false);
                }
                if (System.currentTimeMillis() - cacheTime >= CACHE_MILLIS) {
                    refreshInBackground(context, false);
                }
                return takeHero(applyFilters(cached));
            }
            if (!forceLoad) {
                // Nothing to show yet: start with the stored feed, build the rest behind it.
                final SuggestedInfo quick = assemble(context, new ArrayList<>(),
                        plan(context, false), ServiceList.YouTube.getServiceId(), false);
                if (!quick.getRelatedItems().isEmpty()) {
                    refreshInBackground(context, false);
                    return takeHero(applyFilters(quick));
                }
            }
            if (forceLoad) {
                extrasCache = null;
            }
            final SuggestedInfo base = buildSuggestions(context, forceLoad,
                    late -> publish(context, late));
            return takeHero(applyFilters(publishQuiet(context, base)));
        }).subscribeOn(Schedulers.io());
    }

    private static SuggestedInfo loadFromDisk(final Context context) {
        final SuggestedDisk.Saved saved = SuggestedDisk.load(context);
        if (saved == null) {
            return null;
        }
        PODCAST_URLS.addAll(saved.podcasts);
        final Set<String> hidden = PreferenceManager.getDefaultSharedPreferences(context)
                .getStringSet(HIDDEN_CHANNELS_KEY, Collections.emptySet());
        final List<InfoItem> kept = new ArrayList<>();
        for (final InfoItem item : saved.items) {
            if (item instanceof StreamInfoItem
                    && !hidden.contains(((StreamInfoItem) item).getUploaderUrl())
                    && !org.schabi.newpipe.util.InterestProfile
                    .isDisliked(context, item.getUrl())) {
                kept.add(item);
            }
        }
        if (kept.isEmpty()) {
            return null;
        }
        final SuggestedInfo info = new SuggestedInfo(ServiceList.YouTube.getServiceId(), kept);
        cache = info;
        cacheTime = saved.savedAt;
        if (!saved.extras.isEmpty()) {
            extrasCache = saved.extras;
            extrasTime = saved.savedAt;
        }
        return info;
    }

    /** Keeps the result, saves it for the next start and, if needed, fetches the extras. */
    private static SuggestedInfo publishQuiet(final Context context, final SuggestedInfo base) {
        lastBase = base;
        final List<InfoItem> extras = extrasCache;
        final SuggestedInfo mixed = extras == null ? base : mixExtras(base, extras);
        if (!mixed.getRelatedItems().isEmpty()) {
            cache = mixed;
            cacheTime = System.currentTimeMillis();
            skipDisk = false;
            SuggestedDisk.save(context, mixed.getRelatedItems(), extras, PODCAST_URLS);
            if (android.util.Log.isLoggable("HomeRank", android.util.Log.DEBUG)) {
                final StringBuilder sb = new StringBuilder("SHOWN");
                for (int k = 0; k < Math.min(10, mixed.getRelatedItems().size()); k++) {
                    sb.append("\n ").append(k + 1).append(". ")
                            .append(mixed.getRelatedItems().get(k).getName());
                }
                android.util.Log.d("HomeRank", sb.toString());
            }
        }
        fetchExtrasInBackground(context);
        return mixed;
    }

    private static void publish(final Context context, final SuggestedInfo base) {
        postSwap(publishQuiet(context, base));
    }

    private static void refreshInBackground(final Context context, final boolean full) {
        if (!REBUILDING.compareAndSet(false, true)) {
            return;
        }
        new Thread(() -> {
            try {
                publish(context, buildSuggestions(context, full, late -> publish(context, late)));
            } catch (final Exception ignored) {
                // The list on screen stays as it is.
            } finally {
                REBUILDING.set(false);
            }
        }, "suggested-refresh").start();
    }

    /** Trending music and podcast searches of the other services come after the main list. */
    private static void fetchExtrasInBackground(final Context context) {
        if (extrasCache != null && System.currentTimeMillis() - extrasTime < EXTRAS_MILLIS) {
            return;
        }
        if (!FETCHING_EXTRAS.compareAndSet(false, true)) {
            return;
        }
        new Thread(() -> {
            try {
                final List<InfoItem> extras = fetchExtras(context);
                extrasCache = extras;
                extrasTime = System.currentTimeMillis();
                final SuggestedInfo base = lastBase;
                if (base != null && !extras.isEmpty()) {
                    final SuggestedInfo mixed = mixExtras(base, extras);
                    cache = mixed;
                    SuggestedDisk.save(context, mixed.getRelatedItems(), extras, PODCAST_URLS);
                    postSwap(mixed);
                }
            } catch (final Exception ignored) {
                // The other services are optional.
            } finally {
                FETCHING_EXTRAS.set(false);
            }
        }, "suggested-extras").start();
    }

    private static void postSwap(final SuggestedInfo info) {
        final SuggestedFragment fragment = current.get();
        if (fragment != null) {
            fragment.swapResult(info);
        }
    }

    /** Replaces the list on screen without a spinner, unless the reader has scrolled down. */
    private void swapResult(final SuggestedInfo info) {
        final androidx.fragment.app.FragmentActivity activity = getActivity();
        if (activity == null) {
            return;
        }
        activity.runOnUiThread(() -> {
            if (!isAdded() || infoListAdapter == null || itemsList == null
                    || showingDailymotion) {
                return;
            }
            final RecyclerView.LayoutManager manager = itemsList.getLayoutManager();
            if (manager instanceof androidx.recyclerview.widget.LinearLayoutManager
                    && ((androidx.recyclerview.widget.LinearLayoutManager) manager)
                    .findFirstVisibleItemPosition() > 1) {
                return;
            }
            final SuggestedInfo shown = takeHero(applyFilters(info));
            if (shown.getRelatedItems().isEmpty()) {
                return;
            }
            infoListAdapter.clearStreamItemList();
            infoListAdapter.addInfoItemList(shown.getRelatedItems());
            currentInfo = shown;
            if (header != null) {
                header.setHero(hero);
                header.setResume(resumeEntries);
            }
        });
    }

    @Override
    public void onDestroyView() {
        if (current.get() == this) {
            current = new java.lang.ref.WeakReference<>(null);
        }
        super.onDestroyView();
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
        dropCache();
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
                    && item.getServiceId() != ServiceList.PeerTube.getServiceId()
                    && item.getServiceId() != DailymotionService.SERVICE_ID))) {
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
                    dropCache();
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
                                dropCache();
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
            dropCache();
            reloadContent();
            return true;
        } else if (item.getItemId() == MENU_UNHIDE) {
            PreferenceManager.getDefaultSharedPreferences(requireContext()).edit()
                    .remove(HIDDEN_CHANNELS_KEY).apply();
            dropCache();
            Toast.makeText(requireContext(), R.string.suggested_unhidden,
                    Toast.LENGTH_SHORT).show();
            reloadContent();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
