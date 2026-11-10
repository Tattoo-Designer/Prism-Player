package org.schabi.newpipe.fragments.detail;

import android.content.Context;
import android.content.res.ColorStateList;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;

import com.google.android.exoplayer2.ExoPlayer;

import org.schabi.newpipe.R;
import org.schabi.newpipe.player.Player;
import org.schabi.newpipe.util.Feedback;
import org.schabi.newpipe.util.Localization;
import org.schabi.newpipe.util.V2Ui;

import java.util.function.Supplier;

/**
 * Prism v2 music controls under the artwork: a seek bar with times, shuffle, previous,
 * play and pause, next and repeat, all driving the existing player queue.
 */
final class MusicControls {
    private final Context context;
    private final Supplier<Player> playerSupplier;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final LinearLayout root;
    private final SeekBar seek;
    private final TextView elapsed;
    private final TextView remaining;
    private final ImageView playPause;
    private final ImageView shuffle;
    private final ImageView repeat;
    private boolean dragging;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            update();
            handler.postDelayed(this, 500);
        }
    };

    MusicControls(@NonNull final Context context, @NonNull final Supplier<Player> supplier) {
        this.context = context;
        this.playerSupplier = supplier;

        root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(V2Ui.dp(context, 20), V2Ui.dp(context, 8), V2Ui.dp(context, 20), 0);
        root.setVisibility(View.GONE);

        seek = new SeekBar(context);
        final ColorStateList accent = ColorStateList.valueOf(
                V2Ui.color(context, R.color.v2_accent));
        seek.setProgressTintList(accent);
        seek.setThumbTintList(accent);
        seek.setPadding(V2Ui.dp(context, 4), 0, V2Ui.dp(context, 4), 0);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(final SeekBar bar, final int progress,
                                          final boolean fromUser) {
                final ExoPlayer exo = exo();
                if (fromUser && exo != null) {
                    exo.seekTo(progress);
                }
            }

            @Override
            public void onStartTrackingTouch(final SeekBar bar) {
                dragging = true;
            }

            @Override
            public void onStopTrackingTouch(final SeekBar bar) {
                dragging = false;
            }
        });
        root.addView(seek, V2Ui.matchWrap());

        final LinearLayout times = new LinearLayout(context);
        elapsed = V2Ui.body(context, "0:00", 12, R.color.v2_text_dim);
        remaining = V2Ui.body(context, "-0:00", 12, R.color.v2_text_dim);
        remaining.setGravity(Gravity.END);
        times.addView(elapsed, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        times.addView(remaining, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        times.setPadding(V2Ui.dp(context, 4), 0, V2Ui.dp(context, 4), 0);
        root.addView(times, V2Ui.matchWrap());

        final LinearLayout buttons = new LinearLayout(context);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        shuffle = button(R.drawable.ic_shuffle, 48, "Shuffle", v -> {
            final Player p = playerSupplier.get();
            if (p != null) {
                p.toggleShuffleModeEnabled();
            }
            update();
        });
        final ImageView previous = button(R.drawable.v2_ic_prev, 56, "Previous", v -> {
            final Player p = playerSupplier.get();
            if (p != null) {
                p.playPrevious();
            }
        });
        playPause = button(R.drawable.ic_play_arrow, 72, "Play or pause", v -> {
            final Player p = playerSupplier.get();
            if (p != null) {
                p.playPause();
            }
            update();
        });
        playPause.setBackgroundResource(R.drawable.v2_chip_on);
        playPause.setBackground(roundFill());
        playPause.setColorFilter(V2Ui.color(context, R.color.v2_ground));
        final ImageView next = button(R.drawable.v2_ic_next, 56, "Next", v -> {
            final Player p = playerSupplier.get();
            if (p != null) {
                p.playNext();
            }
        });
        repeat = button(R.drawable.ic_repeat, 48, "Repeat", v -> {
            final Player p = playerSupplier.get();
            if (p != null) {
                p.cycleNextRepeatMode();
            }
            update();
        });
        for (final ImageView view : new ImageView[] {shuffle, previous, playPause, next,
                repeat}) {
            final int size = view == playPause ? 72 : view == previous || view == next ? 56 : 48;
            buttons.addView(view, new LinearLayout.LayoutParams(0, V2Ui.dp(context, size), 1f));
        }
        root.addView(buttons, V2Ui.matchWrap());
        V2Ui.margins(buttons, 0, 8, 0, 8);
    }

    private android.graphics.drawable.Drawable roundFill() {
        final android.graphics.drawable.GradientDrawable shape =
                new android.graphics.drawable.GradientDrawable();
        shape.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        shape.setColor(V2Ui.color(context, R.color.v2_text));
        return shape;
    }

    private ImageView button(@DrawableRes final int icon, final int sizeDp,
                             final String description, final View.OnClickListener click) {
        final ImageView view = new ImageView(context);
        view.setImageResource(icon);
        view.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        final int pad = V2Ui.dp(context, sizeDp >= 72 ? 22 : sizeDp >= 56 ? 14 : 12);
        view.setPadding(pad, pad, pad, pad);
        view.setColorFilter(V2Ui.color(context, R.color.v2_text));
        view.setContentDescription(description);
        view.setClickable(true);
        view.setFocusable(true);
        view.setOnClickListener(v -> {
            Feedback.tap(v);
            click.onClick(v);
        });
        return view;
    }

    View view() {
        return root;
    }

    void setVisible(final boolean visible) {
        root.setVisibility(visible ? View.VISIBLE : View.GONE);
        handler.removeCallbacks(tick);
        if (visible) {
            handler.post(tick);
        }
    }

    void dispose() {
        handler.removeCallbacks(tick);
    }

    private ExoPlayer exo() {
        final Player p = playerSupplier.get();
        return p == null ? null : p.getExoPlayer();
    }

    private void update() {
        final ExoPlayer exo = exo();
        final Player p = playerSupplier.get();
        if (exo == null || p == null) {
            return;
        }
        final long duration = Math.max(0, exo.getDuration());
        final long position = Math.max(0, exo.getCurrentPosition());
        if (!dragging) {
            seek.setMax((int) duration);
            seek.setProgress((int) position);
        }
        elapsed.setText(Localization.getDurationString(position / 1000));
        remaining.setText("-" + Localization.getDurationString(
                Math.max(0, duration - position) / 1000));
        playPause.setImageResource(exo.isPlaying() ? R.drawable.ic_pause
                : R.drawable.ic_play_arrow);
        final int accent = V2Ui.color(context, R.color.v2_accent);
        final int dim = V2Ui.color(context, R.color.v2_text_dim);
        shuffle.setColorFilter(exo.getShuffleModeEnabled() ? accent : dim);
        repeat.setColorFilter(p.getRepeatMode() == com.google.android.exoplayer2.Player
                .REPEAT_MODE_OFF ? dim : accent);
        repeat.setAlpha(p.getRepeatMode() == com.google.android.exoplayer2.Player
                .REPEAT_MODE_ONE ? 0.65f : 1f);
        repeat.setContentDescription(p.getRepeatMode() == com.google.android.exoplayer2.Player
                .REPEAT_MODE_ONE ? "Repeat one" : p.getRepeatMode()
                == com.google.android.exoplayer2.Player.REPEAT_MODE_ALL ? "Repeat all"
                : "Repeat off");
    }
}
