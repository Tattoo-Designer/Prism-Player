package org.schabi.newpipe.fragments.list.suggested;

import android.content.Context;
import android.graphics.Outline;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;

import org.schabi.newpipe.R;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.util.Feedback;
import org.schabi.newpipe.util.Localization;
import org.schabi.newpipe.util.NavigationHelper;
import org.schabi.newpipe.util.ShortsStore;
import org.schabi.newpipe.util.V2Ui;
import org.schabi.newpipe.util.image.CoilHelper;

import java.util.Calendar;
import java.util.List;

/**
 * The top of the Home list in the Prism v2 look: greeting, filter chips, a large hero card and
 * a "Continue watching" row.
 */
final class HomeHeader {
    /** A video that was left part-way. */
    static final class Resume {
        final StreamInfoItem item;
        final int percent;
        final long secondsLeft;

        Resume(final StreamInfoItem item, final int percent, final long secondsLeft) {
            this.item = item;
            this.percent = percent;
            this.secondsLeft = secondsLeft;
        }
    }

    interface OnFilterSelected {
        void onSelected(int type);
    }

    interface OnOpen {
        void open(StreamInfoItem item);
    }

    interface OnOpenShorts {
        /** @param url the tapped Short, or null to start at the beginning */
        void open(String url);
    }

    private final Context context;
    private final OnOpen onOpen;
    private final LinearLayout root;
    private final LinearLayout heroBox;
    private final LinearLayout continueBox;
    private final LinearLayout continueRow;
    private final LinearLayout shortsBox;
    private final LinearLayout shortsRow;
    private OnOpenShorts onOpenShorts;
    private final TextView[] chips;

    HomeHeader(@NonNull final Context context, final String[] filterLabels,
               final int[] filterValues, final int selectedFilter, final Runnable onLive,
               final OnFilterSelected onFilter, final OnOpen onOpen) {
        this.context = context;
        this.onOpen = onOpen;

        root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.setPadding(V2Ui.dp(context, 16), V2Ui.dp(context, 8), V2Ui.dp(context, 16), 0);

        root.addView(greetingRow(), V2Ui.matchWrap());

        // Filter chips
        final HorizontalScrollView chipScroll = new HorizontalScrollView(context);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.setClipToPadding(false);
        final LinearLayout chipRow = new LinearLayout(context);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipScroll.addView(chipRow);
        chips = new TextView[filterLabels.length];
        for (int i = 0; i < filterLabels.length; i++) {
            final int value = filterValues[i];
            final TextView chip = V2Ui.chip(context, filterLabels[i],
                    value == selectedFilter);
            chips[i] = chip;
            chip.setOnClickListener(v -> {
                Feedback.tap(v);
                for (int j = 0; j < chips.length; j++) {
                    V2Ui.styleChip(chips[j], filterValues[j] == value);
                }
                onFilter.onSelected(value);
            });
            final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, V2Ui.dp(context, 44));
            params.setMarginEnd(V2Ui.dp(context, 8));
            chipRow.addView(chip, params);
        }
        // Live is a screen of its own rather than a filter, so it never shows as selected.
        final TextView liveChip = V2Ui.chip(context, "Live", false);
        liveChip.setOnClickListener(v -> {
            Feedback.tap(v);
            onLive.run();
        });
        final LinearLayout.LayoutParams liveParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, V2Ui.dp(context, 44));
        liveParams.setMarginEnd(V2Ui.dp(context, 8));
        chipRow.addView(liveChip, liveParams);
        root.addView(chipScroll, V2Ui.matchWrap());
        V2Ui.margins(chipScroll, 0, 12, 0, 0);

        heroBox = new LinearLayout(context);
        heroBox.setOrientation(LinearLayout.VERTICAL);
        heroBox.setVisibility(View.GONE);
        root.addView(heroBox, V2Ui.matchWrap());
        V2Ui.margins(heroBox, 0, 16, 0, 0);

        continueBox = new LinearLayout(context);
        continueBox.setOrientation(LinearLayout.VERTICAL);
        continueBox.setVisibility(View.GONE);
        final TextView continueTitle = V2Ui.heading(context, "Continue watching", 18);
        continueBox.addView(continueTitle, V2Ui.matchWrap());
        V2Ui.margins(continueTitle, 0, 22, 0, 10);
        final HorizontalScrollView continueScroll = new HorizontalScrollView(context);
        continueScroll.setHorizontalScrollBarEnabled(false);
        continueRow = new LinearLayout(context);
        continueRow.setOrientation(LinearLayout.HORIZONTAL);
        continueScroll.addView(continueRow);
        continueBox.addView(continueScroll, V2Ui.matchWrap());
        root.addView(continueBox, V2Ui.matchWrap());

        shortsBox = new LinearLayout(context);
        shortsBox.setOrientation(LinearLayout.VERTICAL);
        shortsBox.setVisibility(View.GONE);
        final LinearLayout shortsHeader = new LinearLayout(context);
        shortsHeader.setOrientation(LinearLayout.HORIZONTAL);
        shortsHeader.setGravity(Gravity.CENTER_VERTICAL);
        shortsHeader.addView(V2Ui.heading(context, "Shorts", 18), new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        shortsHeader.addView(V2Ui.body(context, "See all", 13, R.color.v2_accent));
        shortsHeader.setOnClickListener(v -> {
            Feedback.tap(v);
            onOpenShorts.open(null);
        });
        shortsBox.addView(shortsHeader, V2Ui.matchWrap());
        V2Ui.margins(shortsHeader, 0, 22, 0, 10);
        final HorizontalScrollView shortsScroll = new HorizontalScrollView(context);
        shortsScroll.setHorizontalScrollBarEnabled(false);
        shortsRow = new LinearLayout(context);
        shortsRow.setOrientation(LinearLayout.HORIZONTAL);
        shortsScroll.addView(shortsRow);
        shortsBox.addView(shortsScroll, V2Ui.matchWrap());
        root.addView(shortsBox, V2Ui.matchWrap());

        final TextView feedTitle = V2Ui.heading(context, "Fresh for you", 18);
        root.addView(feedTitle, V2Ui.matchWrap());
        V2Ui.margins(feedTitle, 0, 22, 0, 6);
    }

    View view() {
        return root;
    }

    private View greetingRow() {
        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        final LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        final TextView small = V2Ui.body(context, "Prism", 13, R.color.v2_accent);
        texts.addView(small, V2Ui.matchWrap());
        final TextView greeting = V2Ui.heading(context, greetingText(), 26);
        texts.addView(greeting, V2Ui.matchWrap());
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final ImageView settings = new ImageView(context);
        settings.setBackgroundResource(R.drawable.v2_round_button);
        settings.setImageResource(R.drawable.ic_settings);
        settings.setColorFilter(V2Ui.color(context, R.color.v2_text));
        settings.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        settings.setPadding(V2Ui.dp(context, 12), V2Ui.dp(context, 12), V2Ui.dp(context, 12),
                V2Ui.dp(context, 12));
        settings.setContentDescription("Settings");
        settings.setOnClickListener(v -> {
            Feedback.tap(v);
            NavigationHelper.openSettings(context);
        });
        row.addView(settings, new LinearLayout.LayoutParams(V2Ui.dp(context, 48),
                V2Ui.dp(context, 48)));
        return row;
    }

    private static String greetingText() {
        final int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (hour < 5) {
            return "Late night";
        } else if (hour < 12) {
            return "Good morning";
        } else if (hour < 18) {
            return "Good afternoon";
        }
        return "Good evening";
    }

    private static void round(final View view, final float radiusDp) {
        final float radius = radiusDp * view.getResources().getDisplayMetrics().density;
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(final View v, final Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
            }
        });
        view.setClipToOutline(true);
    }

    void setHero(final StreamInfoItem item) {
        heroBox.removeAllViews();
        if (item == null) {
            heroBox.setVisibility(View.GONE);
            return;
        }
        heroBox.setVisibility(View.VISIBLE);

        final FrameLayout frame = new FrameLayout(context);
        frame.setBackgroundColor(V2Ui.color(context, R.color.v2_surface_high));
        round(frame, 22);
        final ImageView image = new ImageView(context);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setContentDescription(item.getName());
        CoilHelper.INSTANCE.loadThumbnail(image, item.getThumbnails());
        frame.addView(image, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        if (V2Ui.isLive(item)) {
            final FrameLayout.LayoutParams liveParams = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.START | Gravity.BOTTOM);
            liveParams.setMargins(V2Ui.dp(context, 12), 0, 0, V2Ui.dp(context, 12));
            frame.addView(V2Ui.liveBadge(context), liveParams);
        } else if (item.getDuration() > 0) {
            final TextView badge = V2Ui.body(context,
                    Localization.getDurationString(item.getDuration()), 12, R.color.v2_text);
            badge.setBackgroundColor(0xCC0B0B10);
            badge.setPadding(V2Ui.dp(context, 8), V2Ui.dp(context, 4), V2Ui.dp(context, 8),
                    V2Ui.dp(context, 4));
            final FrameLayout.LayoutParams badgeParams = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.END | Gravity.BOTTOM);
            badgeParams.setMargins(0, 0, V2Ui.dp(context, 12), V2Ui.dp(context, 12));
            frame.addView(badge, badgeParams);
        }
        heroBox.addView(frame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, V2Ui.dp(context, 210)));

        final TextView title = V2Ui.heading(context, item.getName(), 17);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heroBox.addView(title, V2Ui.matchWrap());
        V2Ui.margins(title, 4, 12, 4, 0);
        final String uploader = item.getUploaderName() == null ? "" : item.getUploaderName();
        final TextView meta = V2Ui.body(context, uploader, 13, R.color.v2_text_dim);
        meta.setSingleLine(true);
        meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heroBox.addView(meta, V2Ui.matchWrap());
        V2Ui.margins(meta, 4, 3, 4, 0);

        heroBox.setClickable(true);
        heroBox.setFocusable(true);
        heroBox.setOnClickListener(v -> {
            Feedback.tap(v);
            onOpen.open(item);
        });
    }

    /** The Shorts row; an empty list hides it. */
    void setShorts(final List<ShortsStore.Item> shorts, final OnOpenShorts open) {
        onOpenShorts = open;
        shortsRow.removeAllViews();
        shortsBox.setVisibility(shorts.isEmpty() ? View.GONE : View.VISIBLE);
        for (final ShortsStore.Item item : shorts) {
            final ImageView image = new ImageView(context);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setBackgroundColor(V2Ui.color(context, R.color.v2_surface_high));
            image.setContentDescription(item.title);
            round(image, 14);
            CoilHelper.INSTANCE.loadThumbnail(image, item.thumbnailUrl);
            image.setOnClickListener(v -> {
                Feedback.tap(v);
                open.open(item.url);
            });
            final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    V2Ui.dp(context, 108), V2Ui.dp(context, 192));
            params.setMarginEnd(V2Ui.dp(context, 10));
            shortsRow.addView(image, params);
        }
    }

    void setResume(final List<Resume> entries) {
        continueRow.removeAllViews();
        if (entries == null || entries.isEmpty()) {
            continueBox.setVisibility(View.GONE);
            return;
        }
        continueBox.setVisibility(View.VISIBLE);
        final int cardWidth = V2Ui.dp(context, 172);
        for (final Resume entry : entries) {
            final LinearLayout card = new LinearLayout(context);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setClickable(true);
            card.setFocusable(true);
            card.setOnClickListener(v -> {
                Feedback.tap(v);
                onOpen.open(entry.item);
            });

            final FrameLayout thumbFrame = new FrameLayout(context);
            thumbFrame.setBackgroundColor(V2Ui.color(context, R.color.v2_surface_high));
            round(thumbFrame, 14);
            final ImageView image = new ImageView(context);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setContentDescription(entry.item.getName());
            CoilHelper.INSTANCE.loadThumbnail(image, entry.item.getThumbnails());
            thumbFrame.addView(image, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            final FrameLayout track = new FrameLayout(context);
            track.setBackgroundColor(0x33FFFFFF);
            final View fill = new View(context);
            fill.setBackgroundResource(R.drawable.v2_spectrum);
            track.addView(fill, new FrameLayout.LayoutParams(
                    Math.max(1, cardWidth * entry.percent / 100), V2Ui.dp(context, 4)));
            thumbFrame.addView(track, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, V2Ui.dp(context, 4), Gravity.BOTTOM));
            card.addView(thumbFrame, new LinearLayout.LayoutParams(cardWidth,
                    V2Ui.dp(context, 97)));

            final TextView name = V2Ui.heading(context, entry.item.getName(), 13);
            name.setMaxLines(2);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            card.addView(name, new LinearLayout.LayoutParams(cardWidth,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            V2Ui.margins(name, 0, 8, 0, 0);
            final long minutes = Math.max(1, (entry.secondsLeft + 30) / 60);
            final TextView left = V2Ui.body(context, minutes + " min left", 12,
                    R.color.v2_text_dim);
            card.addView(left, V2Ui.matchWrap());
            V2Ui.margins(left, 0, 2, 0, 0);

            final LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                    cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
            cardParams.setMarginEnd(V2Ui.dp(context, 12));
            continueRow.addView(card, cardParams);
        }
    }
}
