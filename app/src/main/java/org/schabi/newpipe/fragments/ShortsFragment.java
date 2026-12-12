package org.schabi.newpipe.fragments;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.exoplayer2.DefaultLoadControl;
import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.PlaybackException;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.source.MediaSource;
import com.google.android.exoplayer2.source.MergingMediaSource;
import com.google.android.exoplayer2.ui.AspectRatioFrameLayout;
import com.google.android.exoplayer2.ui.StyledPlayerView;
import com.google.android.exoplayer2.upstream.DefaultBandwidthMeter;

import org.schabi.newpipe.util.ShortsStore;
import org.schabi.newpipe.util.interest.InterestStore;
import org.schabi.newpipe.player.helper.PlayerDataSource;
import org.schabi.newpipe.util.V2Ui;
import org.schabi.newpipe.util.image.CoilHelper;

import java.util.ArrayList;
import java.util.List;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Maybe;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * Full-screen vertical pager for YouTube Shorts: swipe up for the next one, down for the
 * previous one, auto-plays and loops, tap to pause.
 */
public class ShortsFragment extends Fragment {
    private static final String ARG_START_URL = "start_url";

    private static final int POOL_SIZE = 3;
    private static final int PREFETCH_AHEAD = 3;

    private final CompositeDisposable disposables = new CompositeDisposable();
    private final List<ShortsStore.Item> shorts = new ArrayList<>();
    private final List<Slot> pool = new ArrayList<>();
    private ViewPager2 pager;
    private PlayerDataSource dataSource;
    private ShortsAdapter adapter;
    private TextView emptyView;
    private int currentPos = -1;
    private long selectedAt;

    /** One pooled player and the page it is preparing or playing. */
    private final class Slot {
        ExoPlayer player;
        int position = -1;
        boolean rendered;
        Disposable loading;

        Slot(final Context context) {
            use(newPlayer(context));
        }

        /** Takes a player into this slot and listens to it. */
        void use(final ExoPlayer newPlayer) {
            player = newPlayer;
            player.addListener(new Player.Listener() {
                @Override
                public void onRenderedFirstFrame() {
                    onFirstFrame(Slot.this);
                }

                @Override
                public void onPlayerError(@NonNull final PlaybackException error) {
                    if (position >= 0 && position < shorts.size()) {
                        ShortsStore.invalidate(shorts.get(position).url);
                    }
                }
            });
        }

        void clear() {
            if (loading != null) {
                loading.dispose();
                loading = null;
            }
            final ShortsAdapter.Holder holder = holderAt(position);
            if (holder != null) {
                holder.playerView.setPlayer(null);
                holder.thumb.setVisibility(View.VISIBLE);
            }
            player.stop();
            player.clearMediaItems();
            position = -1;
            rendered = false;
        }
    }

    private static final long WARM_LIFETIME_MS = 120_000;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static ExoPlayer warmPlayer;
    private static String warmUrl;
    private static final Runnable RELEASE_WARM = () -> {
        if (warmPlayer != null) {
            warmPlayer.release();
            warmPlayer = null;
            warmUrl = null;
        }
    };

    private static ExoPlayer newPlayer(final Context context) {
        final ExoPlayer player = new ExoPlayer.Builder(context)
                .setLoadControl(new DefaultLoadControl.Builder()
                        .setBufferDurationsMs(2_000, 15_000, 250, 500)
                        .build())
                .build();
        player.setRepeatMode(Player.REPEAT_MODE_ONE);
        return player;
    }

    private static MediaSource mediaSource(final PlayerDataSource dataSource,
                                           final ShortsStore.Source source) {
        final MediaSource video = dataSource.getYoutubeProgressiveMediaSourceFactory()
                .createMediaSource(MediaItem.fromUri(source.videoUrl));
        if (source.audioUrl == null) {
            return video;
        }
        return new MergingMediaSource(video, dataSource.getYoutubeProgressiveMediaSourceFactory()
                .createMediaSource(MediaItem.fromUri(source.audioUrl)));
    }

    /**
     * Called when a Shorts entry point shows up: refreshes the list, resolves the first Shorts
     * and starts buffering the first one in a spare player that the pager takes over.
     */
    public static void warmUp(@NonNull final Context context) {
        final Context app = context.getApplicationContext();
        ShortsStore.prewarm(app);
        Schedulers.io().scheduleDirect(() -> {
            final List<ShortsStore.Item> saved = ShortsStore.loadSaved(app);
            if (saved.isEmpty()) {
                return;
            }
            final ShortsStore.Item first = saved.get(0);
            final ShortsStore.Source source = ShortsStore.resolve(first);
            if (source == null) {
                return;
            }
            MAIN.post(() -> {
                MAIN.removeCallbacks(RELEASE_WARM);
                if (!first.url.equals(warmUrl)) {
                    RELEASE_WARM.run();
                    warmPlayer = newPlayer(app);
                    warmUrl = first.url;
                    warmPlayer.setMediaSource(mediaSource(new PlayerDataSource(app,
                            new DefaultBandwidthMeter.Builder(app).build()), source));
                    warmPlayer.prepare();
                }
                MAIN.postDelayed(RELEASE_WARM, WARM_LIFETIME_MS);
            });
        });
    }

    public static ShortsFragment newInstance(@Nullable final String startUrl) {
        final ShortsFragment fragment = new ShortsFragment();
        final Bundle args = new Bundle();
        args.putString(ARG_START_URL, startUrl);
        fragment.setArguments(args);
        return fragment;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater,
                             @Nullable final ViewGroup container,
                             @Nullable final Bundle savedInstanceState) {
        final Context context = requireContext();
        selectedAt = SystemClock.elapsedRealtime();
        currentPos = -1;
        shorts.clear();
        pool.clear();
        dataSource = new PlayerDataSource(context,
                new DefaultBandwidthMeter.Builder(context).build());
        for (int i = 0; i < POOL_SIZE; i++) {
            pool.add(new Slot(context));
        }

        final FrameLayout root = new FrameLayout(context);
        root.setBackgroundColor(Color.BLACK);
        pager = new ViewPager2(context);
        pager.setOrientation(ViewPager2.ORIENTATION_VERTICAL);
        pager.setOffscreenPageLimit(1);
        adapter = new ShortsAdapter();
        pager.setAdapter(adapter);
        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(final int position) {
                select(position);
            }
        });
        root.addView(pager, new FrameLayout.LayoutParams(-1, -1));

        emptyView = V2Ui.body(context, "No Shorts yet.\nPull to refresh your feed first.", 16,
                org.schabi.newpipe.R.color.v2_text_dim);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setVisibility(View.GONE);
        root.addView(emptyView, new FrameLayout.LayoutParams(-1, -1));

        final String startUrl = getArguments() == null ? null
                : getArguments().getString(ARG_START_URL);
        final Context app = context.getApplicationContext();
        // Show what was saved last time straight away, then refresh behind it.
        show(ShortsStore.loadSaved(app), startUrl);
        disposables.add(Single.fromCallable(() -> ShortsStore.refresh(app))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(fresh -> {
                    if (shorts.isEmpty() || startUrl != null && indexOf(startUrl) < 0) {
                        show(fresh, startUrl);
                    } else {
                        appendNew(fresh);
                    }
                    emptyView.setVisibility(shorts.isEmpty() ? View.VISIBLE : View.GONE);
                }, e -> emptyView.setVisibility(shorts.isEmpty() ? View.VISIBLE : View.GONE)));
        return root;
    }

    private final Runnable markSeen = () -> {
        if (isResumed() && currentPos >= 0 && currentPos < shorts.size()) {
            InterestStore.get(requireContext()).markShortSeen(shorts.get(currentPos).url);
        }
    };

    private int indexOf(final String url) {
        for (int i = 0; i < shorts.size(); i++) {
            if (shorts.get(i).url.equals(url)) {
                return i;
            }
        }
        return -1;
    }

    private void show(final List<ShortsStore.Item> list, @Nullable final String startUrl) {
        if (list.isEmpty()) {
            return;
        }
        for (final Slot slot : pool) {
            slot.clear();
        }
        currentPos = -1;
        shorts.clear();
        shorts.addAll(list);
        adapter.notifyDataSetChanged();
        final int start = Math.max(0, startUrl == null ? 0 : indexOf(startUrl));
        pager.setCurrentItem(start, false);
        select(start);
    }

    /** Adds Shorts that arrived since the saved list, at the end so nothing on screen moves. */
    private void appendNew(final List<ShortsStore.Item> fresh) {
        final int before = shorts.size();
        for (final ShortsStore.Item item : fresh) {
            if (indexOf(item.url) < 0) {
                shorts.add(item);
            }
        }
        if (shorts.size() > before) {
            adapter.notifyItemRangeInserted(before, shorts.size() - before);
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        for (final Slot slot : pool) {
            slot.player.setPlayWhenReady(false);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        final Slot slot = slotFor(currentPos);
        if (slot != null) {
            slot.player.setPlayWhenReady(true);
        }
    }

    @Override
    public void onDestroyView() {
        disposables.clear();
        MAIN.removeCallbacks(markSeen);
        for (final Slot slot : pool) {
            slot.clear();
            slot.player.release();
        }
        pool.clear();
        super.onDestroyView();
    }

    @Nullable
    private Slot slotFor(final int position) {
        if (position < 0) {
            return null;
        }
        for (final Slot slot : pool) {
            if (slot.position == position) {
                return slot;
            }
        }
        return null;
    }

    @Nullable
    private ShortsAdapter.Holder holderAt(final int position) {
        if (pager == null || position < 0) {
            return null;
        }
        final RecyclerView.ViewHolder holder = ((RecyclerView) pager.getChildAt(0))
                .findViewHolderForAdapterPosition(position);
        return holder instanceof ShortsAdapter.Holder ? (ShortsAdapter.Holder) holder : null;
    }

    private void select(final int position) {
        if (position == currentPos || position < 0 || position >= shorts.size()) {
            return;
        }
        if (currentPos >= 0) {
            selectedAt = SystemClock.elapsedRealtime();
        }
        currentPos = position;
        // Two seconds on screen counts as watched, so it is not offered again.
        MAIN.removeCallbacks(markSeen);
        MAIN.postDelayed(markSeen, 2_000);
        // Players outside the window (one behind, current, one ahead) are freed first.
        for (final Slot slot : pool) {
            if (slot.position >= 0 && Math.abs(slot.position - position) > 1) {
                slot.clear();
            }
        }
        prepare(position);
        prepare(position + 1);
        prepare(position - 1);
        for (int i = 2; i <= PREFETCH_AHEAD; i++) {
            if (position + i < shorts.size()) {
                ShortsStore.prefetch(shorts.get(position + i));
            }
        }
        for (final Slot slot : pool) {
            final boolean current = slot.position == position;
            if (!current && slot.position >= 0) {
                slot.player.seekTo(0);
            }
            slot.player.setPlayWhenReady(current && isResumed());
        }
        final Slot slot = slotFor(position);
        if (slot != null && slot.rendered) {
            Log.d("ShortsTTFF", "first frame pos=" + position + " ms=0 (ready ahead)");
        }
        pager.post(this::attachAll);
    }

    private void prepare(final int position) {
        if (position < 0 || position >= shorts.size() || slotFor(position) != null) {
            return;
        }
        final Slot slot = slotFor(-1) != null ? slotFor(-1) : freeSlot();
        if (slot == null) {
            return;
        }
        slot.position = position;
        final ShortsStore.Item item = shorts.get(position);
        if (warmPlayer != null && item.url.equals(warmUrl)) {
            // Already buffering: take the spare player instead of starting over.
            MAIN.removeCallbacks(RELEASE_WARM);
            slot.player.release();
            slot.use(warmPlayer);
            warmPlayer = null;
            warmUrl = null;
            slot.player.setPlayWhenReady(position == currentPos && isResumed());
            return;
        }
        slot.loading = Maybe.fromCallable(() -> ShortsStore.resolve(item))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(source -> {
                    if (slot.position == position) {
                        slot.player.setMediaSource(mediaSource(dataSource, source));
                        slot.player.prepare();
                        slot.player.setPlayWhenReady(position == currentPos && isResumed());
                        attachAll();
                    }
                }, e -> Log.w("ShortsFragment", "Could not load " + item.url, e));
    }

    @Nullable
    private Slot freeSlot() {
        for (final Slot slot : pool) {
            if (slot.position < 0) {
                return slot;
            }
        }
        return null;
    }

    private void attachAll() {
        for (final Slot slot : pool) {
            final ShortsAdapter.Holder holder = holderAt(slot.position);
            if (holder != null && holder.playerView.getPlayer() != slot.player) {
                holder.playerView.setPlayer(slot.player);
            }
        }
    }

    private void onFirstFrame(final Slot slot) {
        slot.rendered = true;
        final ShortsAdapter.Holder holder = holderAt(slot.position);
        if (holder != null && holder.playerView.getPlayer() == slot.player) {
            holder.thumb.setVisibility(View.GONE);
        }
        if (slot.position == currentPos) {
            Log.d("ShortsTTFF", "first frame pos=" + currentPos + " ms="
                    + (SystemClock.elapsedRealtime() - selectedAt));
        }
    }

    private final class ShortsAdapter extends RecyclerView.Adapter<ShortsAdapter.Holder> {
        final class Holder extends RecyclerView.ViewHolder {
            final StyledPlayerView playerView;
            final ImageView thumb;
            final TextView title;
            final TextView channel;
            final ImageView pauseIcon;

            Holder(final FrameLayout page) {
                super(page);
                final Context c = page.getContext();
                playerView = new StyledPlayerView(c);
                playerView.setUseController(false);
                playerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
                playerView.setKeepContentOnPlayerReset(false);
                page.addView(playerView, new FrameLayout.LayoutParams(-1, -1));
                thumb = new ImageView(c);
                thumb.setScaleType(ImageView.ScaleType.FIT_CENTER);
                page.addView(thumb, new FrameLayout.LayoutParams(-1, -1));
                pauseIcon = new ImageView(c);
                pauseIcon.setImageResource(org.schabi.newpipe.R.drawable.ic_play_arrow);
                pauseIcon.setColorFilter(Color.WHITE);
                pauseIcon.setAlpha(0.85f);
                pauseIcon.setVisibility(View.GONE);
                final FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(
                        V2Ui.dp(c, 72), V2Ui.dp(c, 72), Gravity.CENTER);
                page.addView(pauseIcon, pp);

                final LinearLayout info = new LinearLayout(c);
                info.setOrientation(LinearLayout.VERTICAL);
                info.setBackgroundResource(android.R.color.transparent);
                final int pad = V2Ui.dp(c, 16);
                info.setPadding(pad, pad, pad, V2Ui.dp(c, 40));
                channel = new TextView(c);
                channel.setTextColor(Color.WHITE);
                channel.setTextSize(15);
                channel.setTypeface(Typeface.DEFAULT_BOLD);
                channel.setShadowLayer(6, 0, 0, Color.BLACK);
                title = new TextView(c);
                title.setTextColor(Color.WHITE);
                title.setTextSize(14);
                title.setMaxLines(3);
                title.setShadowLayer(6, 0, 0, Color.BLACK);
                info.addView(channel);
                info.addView(title);
                page.addView(info, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

                page.setOnClickListener(v -> {
                    final Slot slot = slotFor(getBindingAdapterPosition());
                    if (slot == null) {
                        return;
                    }
                    final ExoPlayer player = slot.player;
                    if (player.isPlaying()) {
                        player.pause();
                        pauseIcon.setVisibility(View.VISIBLE);
                    } else {
                        player.play();
                        pauseIcon.setVisibility(View.GONE);
                    }
                });
            }
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType) {
            final FrameLayout page = new FrameLayout(parent.getContext());
            page.setLayoutParams(new ViewGroup.LayoutParams(-1, -1));
            return new Holder(page);
        }

        @Override
        public void onBindViewHolder(@NonNull final Holder holder, final int position) {
            final ShortsStore.Item item = shorts.get(position);
            holder.title.setText(item.title);
            holder.channel.setText(item.uploader);
            holder.pauseIcon.setVisibility(View.GONE);
            holder.thumb.setVisibility(View.VISIBLE);
            CoilHelper.INSTANCE.loadThumbnail(holder.thumb, item.thumbnailUrl);
            holder.itemView.post(ShortsFragment.this::attachAll);
        }

        @Override
        public void onViewAttachedToWindow(@NonNull final Holder holder) {
            holder.itemView.post(ShortsFragment.this::attachAll);
        }

        @Override
        public void onViewRecycled(@NonNull final Holder holder) {
            holder.playerView.setPlayer(null);
            holder.thumb.setVisibility(View.VISIBLE);
        }

        @Override
        public int getItemCount() {
            return shorts.size();
        }
    }
}
