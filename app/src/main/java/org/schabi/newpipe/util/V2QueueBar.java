package org.schabi.newpipe.util;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;

import org.schabi.newpipe.MainActivity;
import org.schabi.newpipe.R;

/**
 * A snackbar-style bar with two choices for something that is being queued: play it next, or
 * add it to the end. If neither is tapped the item is added to the end when the bar times out,
 * so a swipe never loses anything.
 */
public final class V2QueueBar {
    private static final long TIMEOUT_MS = 6000;
    private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    private static View current;
    private static Runnable timeout;
    private static Runnable addToEndPending;

    private V2QueueBar() { }

    public static void show(@NonNull final Activity activity, @NonNull final String title,
                            @NonNull final Runnable playNext, @NonNull final Runnable addToEnd) {
        final ViewGroup content = activity.findViewById(android.R.id.content);
        if (content == null) {
            addToEnd.run();
            return;
        }
        // A new bar settles the one before it by its default: added to the end.
        final Runnable previous = addToEndPending;
        remove();
        if (previous != null) {
            previous.run();
        }

        final LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundResource(R.drawable.v2_card);
        bar.setBackgroundTintList(ColorStateList.valueOf(
                V2Ui.color(activity, R.color.v2_surface_high)));
        bar.setPadding(V2Ui.dp(activity, 16), V2Ui.dp(activity, 8), V2Ui.dp(activity, 8),
                V2Ui.dp(activity, 8));
        bar.setElevation(V2Ui.dp(activity, 12));

        final TextView label = V2Ui.body(activity, title, 14, R.color.v2_text);
        label.setMaxLines(2);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        bar.addView(label, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView next = V2Ui.chip(activity, "Play next", true);
        final TextView end = V2Ui.chip(activity, "Add to end", false);
        next.setOnClickListener(v -> {
            Feedback.tap(v);
            forgetPending();
            playNext.run();
            confirm(bar, label, next, end, "Playing next");
        });
        end.setOnClickListener(v -> {
            Feedback.tap(v);
            forgetPending();
            addToEnd.run();
            confirm(bar, label, next, end, "Added to the end of the queue");
        });
        final LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, V2Ui.dp(activity, 44));
        chipParams.setMarginStart(V2Ui.dp(activity, 8));
        bar.addView(next, chipParams);
        bar.addView(end, chipParams);

        final FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        // Above the dock, and above the mini player when one sits on the dock.
        final boolean miniPlayerShown =
                org.schabi.newpipe.fragments.detail.VideoDetailFragment.getCapSlotHeight() > 0;
        final int miniPlayer = miniPlayerShown
                ? activity.getResources().getDimensionPixelSize(R.dimen.mini_player_height) : 0;
        params.setMargins(V2Ui.dp(activity, 16), 0, V2Ui.dp(activity, 16),
                V2Ui.dp(activity, 96) + MainActivity.getNavigationBarInset() + miniPlayer);
        content.addView(bar, params);
        current = bar;
        addToEndPending = addToEnd;
        timeout = () -> {
            final Runnable fallback = addToEndPending;
            remove();
            if (fallback != null) {
                fallback.run();
            }
        };
        HANDLER.postDelayed(timeout, TIMEOUT_MS);
    }

    /** Stops the timeout so the chosen action is not followed by the default one. */
    private static void forgetPending() {
        if (timeout != null) {
            HANDLER.removeCallbacks(timeout);
        }
        timeout = null;
        addToEndPending = null;
    }

    /** Shows what happened for a moment, in place of the choices, then takes the bar down. */
    private static void confirm(final View bar, final TextView label, final TextView next,
                                final TextView end, final String text) {
        label.setText(text);
        next.setVisibility(View.GONE);
        end.setVisibility(View.GONE);
        HANDLER.postDelayed(() -> {
            if (current == bar) {
                remove();
            }
        }, 1400);
    }

    /** Takes the bar down and forgets its pending default. */
    private static void remove() {
        if (timeout != null) {
            HANDLER.removeCallbacks(timeout);
        }
        timeout = null;
        addToEndPending = null;
        if (current != null && current.getParent() instanceof ViewGroup) {
            ((ViewGroup) current.getParent()).removeView(current);
        }
        current = null;
    }
}
