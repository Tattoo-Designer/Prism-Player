package org.schabi.newpipe.fragments;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;

import org.schabi.newpipe.MainActivity;
import org.schabi.newpipe.R;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.util.Feedback;
import org.schabi.newpipe.util.NavigationHelper;
import org.schabi.newpipe.util.ServiceHelper;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.util.V2Ui;
import org.schabi.newpipe.util.image.CoilHelper;

/**
 * Library tab: Feed, Subscriptions, Live, Playlists, Downloads and History in one place.
 */
public class LibraryFragment extends Fragment {
    private final io.reactivex.rxjava3.disposables.CompositeDisposable disposables =
            new io.reactivex.rxjava3.disposables.CompositeDisposable();
    private LinearLayout content;
    private TextView subscriptionsHint;
    private TextView playlistsHint;
    private TextView downloadsHint;
    @Nullable
    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater,
                             @Nullable final ViewGroup container,
                             @Nullable final Bundle savedInstanceState) {
        final Context context = requireContext();
        final ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(V2Ui.color(context, R.color.v2_ground));

        final LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(V2Ui.dp(context, 16), V2Ui.dp(context, 12), V2Ui.dp(context, 16),
                V2Ui.dp(context, 110) + MainActivity.getNavigationBarInset());
        scroll.addView(root, V2Ui.matchWrap());

        root.addView(V2Ui.heading(context, "Library", 28), V2Ui.matchWrap());
        final TextView sub = V2Ui.body(context,
                "Everything you follow, saved and watched", 14, R.color.v2_text_dim);
        root.addView(sub, V2Ui.matchWrap());
        V2Ui.margins(sub, 0, 2, 0, 16);

        final GridLayout grid = new GridLayout(context);
        grid.setColumnCount(2);
        root.addView(grid, V2Ui.matchWrap());

        addCard(grid, R.drawable.ic_subscriptions, "Feed", "Latest from your channels",
                () -> NavigationHelper.openFeedFragment(fm()));
        subscriptionsHint = addCard(grid, R.drawable.ic_tv, "Subscriptions",
                "Channels you follow",
                () -> NavigationHelper.openSubscriptionFragment(fm()));
        addCard(grid, R.drawable.ic_whatshot, "Live", "Streams happening now", this::openLive);
        addCard(grid, R.drawable.ic_play_arrow, "Shorts", "Quick vertical videos",
                () -> NavigationHelper.openShorts(fm(), null));
        playlistsHint = addCard(grid, R.drawable.ic_bookmark, "Playlists", "Your saved lists",
                () -> NavigationHelper.openBookmarksFragment(fm()));
        downloadsHint = addCard(grid, R.drawable.ic_file_download, "Downloads",
                "Saved on this phone",
                () -> NavigationHelper.openDownloads(requireActivity()));
        addCard(grid, R.drawable.ic_history, "History", "Pick up where you left off",
                () -> NavigationHelper.openStatisticFragment(fm()));
        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        root.addView(content, V2Ui.matchWrap());
        return scroll;
    }

    @Override
    public void onResume() {
        super.onResume();
        loadContent();
        ShortsFragment.warmUp(requireContext());
    }

    @Override
    public void onDestroyView() {
        disposables.clear();
        super.onDestroyView();
    }

    /** Fills the lower part: new videos from subscriptions and the last watched videos. */
    private void loadContent() {
        if (content == null) {
            return;
        }
        final Context context = requireContext().getApplicationContext();
        disposables.clear();
        disposables.add(io.reactivex.rxjava3.core.Single.fromCallable(() -> {
            final java.util.List<StreamInfoItem> fresh = new java.util.ArrayList<>();
            try {
                final java.util.List<org.schabi.newpipe.database.stream.StreamWithState> feed =
                        new org.schabi.newpipe.local.feed.FeedDatabaseManager(context)
                                .getStreams(org.schabi.newpipe.database.feed.model
                                        .FeedGroupEntity.GROUP_ALL_ID, false, true, false)
                                .blockingGet();
                for (final org.schabi.newpipe.database.stream.StreamWithState entry : feed) {
                    if (fresh.size() < 8) {
                        fresh.add(entry.getStream().toStreamInfoItem());
                    }
                }
            } catch (final Exception ignored) {
                // No subscriptions yet; that section stays empty.
            }
            final java.util.List<org.schabi.newpipe.database.stream.StreamStatisticsEntry>
                    history = new java.util.ArrayList<>(
                    new org.schabi.newpipe.local.history.HistoryRecordManager(context)
                            .getStreamStatistics().firstOrError().blockingGet());
            history.sort((a, b) -> b.getLatestAccessDate().compareTo(a.getLatestAccessDate()));
            final java.util.List<StreamInfoItem> recent = new java.util.ArrayList<>();
            for (int i = 0; i < Math.min(4, history.size()); i++) {
                recent.add(history.get(i).toStreamInfoItem());
            }
            final long[] counts = counts(context);
            return new Object[] {fresh, recent, counts};
        }).subscribeOn(io.reactivex.rxjava3.schedulers.Schedulers.io())
                .observeOn(io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
                        .mainThread())
                .subscribe(lists -> {
                    if (!isAdded()) {
                        return;
                    }
                    @SuppressWarnings("unchecked")
                    final java.util.List<StreamInfoItem> fresh =
                            (java.util.List<StreamInfoItem>) lists[0];
                    @SuppressWarnings("unchecked")
                    final java.util.List<StreamInfoItem> recent =
                            (java.util.List<StreamInfoItem>) lists[1];
                    showCounts((long[]) lists[2]);
                    showContent(fresh, recent);
                }, error -> { }));
    }

    /** Subscriptions, saved playlists and finished downloads, read from the existing stores. */
    private static long[] counts(final Context context) {
        long subscriptions = -1;
        long playlists = -1;
        long downloads = -1;
        try {
            final org.schabi.newpipe.database.AppDatabase database =
                    org.schabi.newpipe.NewPipeDatabase.getInstance(context);
            subscriptions = database.subscriptionDAO().rowCount().blockingFirst();
            playlists = database.playlistDAO().getCount().blockingFirst();
        } catch (final Exception ignored) {
            // A count that cannot be read keeps the card's plain description.
        }
        try {
            downloads = new us.shandian.giga.get.sqlite.FinishedMissionStore(context)
                    .loadFinishedMissions().size();
        } catch (final Exception ignored) {
            // Same for downloads.
        }
        return new long[] {subscriptions, playlists, downloads};
    }

    private void showCounts(final long[] counts) {
        if (counts[0] >= 0) {
            subscriptionsHint.setText(counts[0] + (counts[0] == 1 ? " channel" : " channels"));
        }
        if (counts[1] >= 0) {
            playlistsHint.setText(counts[1] + " saved");
        }
        if (counts[2] >= 0) {
            downloadsHint.setText(counts[2] + (counts[2] == 1 ? " file" : " files"));
        }
    }

    private void showContent(final java.util.List<StreamInfoItem> fresh,
                             final java.util.List<StreamInfoItem> recent) {
        final Context context = requireContext();
        content.removeAllViews();

        if (!fresh.isEmpty()) {
            content.addView(sectionHeader("New from subscriptions", "See all",
                    () -> NavigationHelper.openFeedFragment(fm())), V2Ui.matchWrap());
            final android.widget.HorizontalScrollView scroller =
                    new android.widget.HorizontalScrollView(context);
            scroller.setHorizontalScrollBarEnabled(false);
            final LinearLayout row = new LinearLayout(context);
            scroller.addView(row);
            for (final StreamInfoItem item : fresh) {
                final LinearLayout card = new LinearLayout(context);
                card.setOrientation(LinearLayout.VERTICAL);
                final FrameLayout frame = new FrameLayout(context);
                frame.setBackgroundColor(V2Ui.color(context, R.color.v2_surface_high));
                V2Ui.round(frame, 14);
                final ImageView image = new ImageView(context);
                image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                image.setContentDescription(item.getName());
                CoilHelper.INSTANCE.loadThumbnail(image, item.getThumbnails());
                frame.addView(image, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
                card.addView(frame, new LinearLayout.LayoutParams(V2Ui.dp(context, 200),
                        V2Ui.dp(context, 112)));
                final TextView name = V2Ui.heading(context, item.getName(), 13);
                name.setMaxLines(2);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                card.addView(name, new LinearLayout.LayoutParams(V2Ui.dp(context, 200),
                        ViewGroup.LayoutParams.WRAP_CONTENT));
                V2Ui.margins(name, 0, 8, 0, 0);
                final String who = item.getUploaderName() == null ? "" : item.getUploaderName();
                final TextView meta = V2Ui.body(context, who, 12, R.color.v2_text_dim);
                meta.setSingleLine(true);
                card.addView(meta, V2Ui.matchWrap());
                card.setOnClickListener(v -> openVideo(v, item));
                final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                params.setMarginEnd(V2Ui.dp(context, 12));
                row.addView(card, params);
            }
            content.addView(scroller, V2Ui.matchWrap());
        }

        if (!recent.isEmpty()) {
            content.addView(sectionHeader("History", "See all",
                    () -> NavigationHelper.openStatisticFragment(fm())), V2Ui.matchWrap());
            for (final StreamInfoItem item : recent) {
                final LinearLayout row = new LinearLayout(context);
                row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                row.setPadding(0, V2Ui.dp(context, 6), 0, V2Ui.dp(context, 6));
                final FrameLayout frame = new FrameLayout(context);
                frame.setBackgroundColor(V2Ui.color(context, R.color.v2_surface_high));
                V2Ui.round(frame, 10);
                final ImageView image = new ImageView(context);
                image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                image.setContentDescription(item.getName());
                CoilHelper.INSTANCE.loadThumbnail(image, item.getThumbnails());
                frame.addView(image, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
                row.addView(frame, new LinearLayout.LayoutParams(V2Ui.dp(context, 96),
                        V2Ui.dp(context, 54)));
                final LinearLayout texts = new LinearLayout(context);
                texts.setOrientation(LinearLayout.VERTICAL);
                final TextView name = V2Ui.heading(context, item.getName(), 14);
                name.setMaxLines(2);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                texts.addView(name, V2Ui.matchWrap());
                final String who = item.getUploaderName() == null ? "" : item.getUploaderName();
                texts.addView(V2Ui.body(context, who, 12, R.color.v2_text_dim),
                        V2Ui.matchWrap());
                final LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                textParams.setMarginStart(V2Ui.dp(context, 12));
                row.addView(texts, textParams);
                row.setOnClickListener(v -> openVideo(v, item));
                content.addView(row, V2Ui.matchWrap());
            }
        }
    }

    private View sectionHeader(final String title, final String action,
                               final Runnable onAction) {
        final Context context = requireContext();
        final LinearLayout header = new LinearLayout(context);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        header.setPadding(0, V2Ui.dp(context, 22), 0, V2Ui.dp(context, 8));
        header.addView(V2Ui.heading(context, title, 18), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView link = V2Ui.body(context, action, 13, R.color.v2_accent);
        link.setMinHeight(V2Ui.dp(context, 44));
        link.setGravity(android.view.Gravity.CENTER_VERTICAL);
        link.setOnClickListener(v -> {
            Feedback.tap(v);
            onAction.run();
        });
        header.addView(link);
        return header;
    }

    private void openVideo(final View view, final StreamInfoItem item) {
        Feedback.tap(view);
        NavigationHelper.openVideoDetailFragment(requireContext(), fm(), item.getServiceId(),
                item.getUrl(), item.getName(), null, false);
    }

    private FragmentManager fm() {
        return requireActivity().getSupportFragmentManager();
    }

    private void openLive() {
        try {
            final int serviceId = ServiceHelper.getSelectedServiceId(requireContext());
            final org.schabi.newpipe.extractor.kiosk.KioskList kiosks =
                    NewPipe.getService(serviceId).getKioskList();
            // The "Live" kiosk, not the default one (which is Trending on YouTube).
            String kioskId = null;
            for (final String id : kiosks.getAvailableKiosks()) {
                if (id.toLowerCase(java.util.Locale.ROOT).contains("live")) {
                    kioskId = id;
                    break;
                }
            }
            if (kioskId == null) {
                kioskId = kiosks.getDefaultKioskId();
            }
            NavigationHelper.openKioskFragment(fm(), serviceId, kioskId);
        } catch (final Exception ignored) {
            // No live page for this service; the card simply does nothing.
        }
    }

    private TextView addCard(final GridLayout grid, @DrawableRes final int icon, final String name,
                         final String hint, final Runnable action) {
        final Context context = grid.getContext();
        final LinearLayout card = V2Ui.card(context);
        final ImageView image = new ImageView(context);
        image.setImageResource(icon);
        image.setColorFilter(V2Ui.color(context, R.color.v2_accent));
        card.addView(image, new LinearLayout.LayoutParams(V2Ui.dp(context, 28),
                V2Ui.dp(context, 28)));
        final TextView label = V2Ui.heading(context, name, 17);
        card.addView(label, V2Ui.matchWrap());
        V2Ui.margins(label, 0, 14, 0, 0);
        final TextView desc = V2Ui.body(context, hint, 13, R.color.v2_text_dim);
        card.addView(desc, V2Ui.matchWrap());
        V2Ui.margins(desc, 0, 2, 0, 0);
        card.setMinimumHeight(V2Ui.dp(context, 120));
        card.setOnClickListener(v -> {
            Feedback.tap(v);
            action.run();
        });
        final GridLayout.LayoutParams params = new GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED, 1f),
                GridLayout.spec(GridLayout.UNDEFINED, 1f));
        params.width = 0;
        params.setMargins(V2Ui.dp(context, 5), V2Ui.dp(context, 5), V2Ui.dp(context, 5),
                V2Ui.dp(context, 5));
        grid.addView(card, params);
        return desc;
    }
}
