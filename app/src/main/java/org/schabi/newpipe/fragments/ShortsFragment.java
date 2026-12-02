package org.schabi.newpipe.fragments;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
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

import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.source.MediaSource;
import com.google.android.exoplayer2.source.MergingMediaSource;
import com.google.android.exoplayer2.ui.AspectRatioFrameLayout;
import com.google.android.exoplayer2.ui.StyledPlayerView;
import com.google.android.exoplayer2.upstream.DefaultBandwidthMeter;

import org.schabi.newpipe.NewPipeDatabase;
import org.schabi.newpipe.database.stream.model.StreamEntity;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.VideoStream;
import org.schabi.newpipe.player.helper.PlayerDataSource;
import org.schabi.newpipe.util.V2Ui;
import org.schabi.newpipe.util.image.CoilHelper;

import java.util.ArrayList;
import java.util.List;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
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

    private final CompositeDisposable disposables = new CompositeDisposable();
    private final List<StreamEntity> shorts = new ArrayList<>();
    private ViewPager2 pager;
    private ExoPlayer player;
    private PlayerDataSource dataSource;
    private ShortsAdapter adapter;
    private TextView emptyView;
    private int currentPos = -1;
    private Disposable loading;
    private StyledPlayerView attachedView;
    private View attachedThumb;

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
        final FrameLayout root = new FrameLayout(context);
        root.setBackgroundColor(Color.BLACK);

        pager = new ViewPager2(context);
        pager.setOrientation(ViewPager2.ORIENTATION_VERTICAL);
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

        player = new ExoPlayer.Builder(context).build();
        player.setRepeatMode(Player.REPEAT_MODE_ONE);
        player.setPlayWhenReady(true);
        player.addListener(new Player.Listener() {
            @Override
            public void onRenderedFirstFrame() {
                if (attachedThumb != null) {
                    attachedThumb.setVisibility(View.GONE);
                }
            }
        });
        dataSource = new PlayerDataSource(context,
                new DefaultBandwidthMeter.Builder(context).build());

        final String startUrl = getArguments() == null ? null
                : getArguments().getString(ARG_START_URL);
        final Context app = context.getApplicationContext();
        disposables.add(Single.fromCallable(() ->
                        NewPipeDatabase.getInstance(app).feedDAO().getShortCandidates())
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(list -> {
                    shorts.clear();
                    shorts.addAll(list);
                    adapter.notifyDataSetChanged();
                    emptyView.setVisibility(shorts.isEmpty() ? View.VISIBLE : View.GONE);
                    int start = 0;
                    for (int i = 0; i < shorts.size(); i++) {
                        if (shorts.get(i).getUrl().equals(startUrl)) {
                            start = i;
                            break;
                        }
                    }
                    if (!shorts.isEmpty()) {
                        pager.setCurrentItem(start, false);
                        select(start);
                    }
                }, e -> emptyView.setVisibility(View.VISIBLE)));
        return root;
    }

    @Override
    public void onPause() {
        super.onPause();
        if (player != null) {
            player.pause();
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (player != null && currentPos >= 0) {
            player.play();
        }
    }

    @Override
    public void onDestroyView() {
        disposables.clear();
        if (loading != null) {
            loading.dispose();
        }
        if (attachedView != null) {
            attachedView.setPlayer(null);
            attachedView = null;
        }
        if (player != null) {
            player.release();
            player = null;
        }
        super.onDestroyView();
    }

    private void select(final int position) {
        if (position == currentPos || position < 0 || position >= shorts.size()) {
            return;
        }
        currentPos = position;
        if (player != null) {
            player.stop();
        }
        attach(position);
        if (loading != null) {
            loading.dispose();
        }
        final StreamEntity item = shorts.get(position);
        loading = Single.fromCallable(() -> buildSource(item))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(source -> {
                    if (player != null && currentPos == position) {
                        player.setMediaSource(source);
                        player.prepare();
                        player.play();
                    }
                }, e -> { });
    }

    private void attach(final int position) {
        if (attachedView != null) {
            attachedView.setPlayer(null);
            attachedView = null;
        }
        final RecyclerView rv = (RecyclerView) pager.getChildAt(0);
        final RecyclerView.ViewHolder holder = rv.findViewHolderForAdapterPosition(position);
        if (holder instanceof ShortsAdapter.Holder && player != null) {
            attachedView = ((ShortsAdapter.Holder) holder).playerView;
            attachedThumb = ((ShortsAdapter.Holder) holder).thumb;
            attachedThumb.setVisibility(View.VISIBLE);
            attachedView.setPlayer(player);
        }
    }

    private MediaSource buildSource(final StreamEntity item) throws Exception {
        final StreamInfo info = StreamInfo.getInfo(NewPipe.getService(item.getServiceId()),
                item.getUrl());
        VideoStream muxed = null;
        for (final VideoStream s : info.getVideoStreams()) {
            if (!s.isVideoOnly() && s.getContent() != null
                    && (muxed == null || s.getHeight() > muxed.getHeight())) {
                muxed = s;
            }
        }
        if (muxed != null) {
            return dataSource.getYoutubeProgressiveMediaSourceFactory()
                    .createMediaSource(MediaItem.fromUri(muxed.getContent()));
        }
        VideoStream video = null;
        for (final VideoStream s : info.getVideoOnlyStreams()) {
            if (s.getContent() != null && s.getHeight() <= 1080
                    && (video == null || s.getHeight() > video.getHeight())) {
                video = s;
            }
        }
        AudioStream audio = null;
        for (final AudioStream s : info.getAudioStreams()) {
            if (s.getContent() != null && (audio == null || s.getAverageBitrate()
                    > audio.getAverageBitrate())) {
                audio = s;
            }
        }
        if (video == null) {
            throw new IllegalStateException("No playable stream");
        }
        final MediaSource v = dataSource.getYoutubeProgressiveMediaSourceFactory()
                .createMediaSource(MediaItem.fromUri(video.getContent()));
        if (audio == null) {
            return v;
        }
        final MediaSource a = dataSource.getYoutubeProgressiveMediaSourceFactory()
                .createMediaSource(MediaItem.fromUri(audio.getContent()));
        return new MergingMediaSource(v, a);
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
                    if (player == null) {
                        return;
                    }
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
            final StreamEntity item = shorts.get(position);
            holder.title.setText(item.getTitle());
            holder.channel.setText(item.getUploader());
            holder.pauseIcon.setVisibility(View.GONE);
            holder.thumb.setVisibility(View.VISIBLE);
            CoilHelper.INSTANCE.loadThumbnail(holder.thumb, item.getThumbnailUrl());
            if (position == currentPos) {
                holder.itemView.post(() -> attach(position));
            }
        }

        @Override
        public void onViewAttachedToWindow(@NonNull final Holder holder) {
            // Hide the still image once the player renders its first frame.
            if (holder.getBindingAdapterPosition() == currentPos) {
                holder.thumb.setVisibility(View.VISIBLE);
            }
        }

        @Override
        public void onViewRecycled(@NonNull final Holder holder) {
            if (holder.playerView == attachedView) {
                holder.playerView.setPlayer(null);
                attachedView = null;
            }
        }

        @Override
        public int getItemCount() {
            return shorts.size();
        }
    }
}
