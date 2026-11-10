package org.schabi.newpipe.fragments.detail;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.fragment.app.FragmentManager;

import org.schabi.newpipe.R;
import org.schabi.newpipe.database.subscription.SubscriptionEntity;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.local.subscription.SubscriptionManager;
import org.schabi.newpipe.util.Feedback;
import org.schabi.newpipe.util.Localization;
import org.schabi.newpipe.util.NavigationHelper;
import org.schabi.newpipe.util.V2Ui;
import org.schabi.newpipe.util.image.CoilHelper;
import org.schabi.newpipe.util.image.ImageStrategy;

import java.util.List;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * Prism v2 additions under the video: a Subscribe button for the uploader and an "Up next"
 * list built from the related videos.
 */
final class WatchExtras {
    private final Context context;
    private final FragmentManager fragmentManager;
    private final SubscriptionManager subscriptions;
    private final CompositeDisposable disposables = new CompositeDisposable();
    private final LinearLayout subscribeRow;
    private final TextView subscribeButton;
    private final LinearLayout upNext;

    WatchExtras(@NonNull final Context context, @NonNull final FragmentManager fragmentManager) {
        this.context = context;
        this.fragmentManager = fragmentManager;
        this.subscriptions = new SubscriptionManager(context);

        subscribeRow = new LinearLayout(context);
        subscribeRow.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        subscribeRow.setPadding(V2Ui.dp(context, 12), 0, V2Ui.dp(context, 12), 0);
        subscribeRow.setVisibility(View.GONE);
        subscribeButton = V2Ui.chip(context, "Subscribe", true);
        subscribeRow.addView(subscribeButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, V2Ui.dp(context, 44)));

        upNext = new LinearLayout(context);
        upNext.setOrientation(LinearLayout.VERTICAL);
        upNext.setPadding(V2Ui.dp(context, 12), 0, V2Ui.dp(context, 12), 0);
        upNext.setVisibility(View.GONE);
    }

    View subscribeRow() {
        return subscribeRow;
    }

    View upNext() {
        return upNext;
    }

    void dispose() {
        disposables.clear();
    }

    /** Shows the current subscription state for the uploader and wires the button. */
    void bind(@NonNull final StreamInfo info) {
        disposables.clear();
        bindSubscribe(info);
        bindUpNext(info);
    }

    private void bindSubscribe(final StreamInfo info) {
        final String url = info.getUploaderUrl();
        if (url == null || url.isEmpty()) {
            subscribeRow.setVisibility(View.GONE);
            return;
        }
        subscribeRow.setVisibility(View.VISIBLE);
        disposables.add(subscriptions.subscriptionTable()
                .getSubscriptionFlowable(info.getServiceId(), url)
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(list -> {
                    final boolean subscribed = !list.isEmpty();
                    subscribeButton.setText(subscribed ? "Subscribed" : "Subscribe");
                    V2Ui.styleChip(subscribeButton, !subscribed);
                    subscribeButton.setOnClickListener(v -> {
                        Feedback.confirm(v);
                        toggle(info, list);
                    });
                }, error -> subscribeRow.setVisibility(View.GONE)));
    }

    private void toggle(final StreamInfo info, final List<SubscriptionEntity> current) {
        final Completable work;
        if (current.isEmpty()) {
            final SubscriptionEntity channel = new SubscriptionEntity();
            channel.setServiceId(info.getServiceId());
            channel.setUrl(info.getUploaderUrl());
            channel.setName(info.getUploaderName());
            channel.setAvatarUrl(ImageStrategy.imageListToDbUrl(info.getUploaderAvatars()));
            work = Completable.fromAction(() -> subscriptions.insertSubscription(channel));
        } else {
            final SubscriptionEntity existing = current.get(0);
            work = Completable.fromAction(() -> subscriptions.deleteSubscription(existing));
        }
        disposables.add(work.subscribeOn(Schedulers.io()).subscribe(() -> { }, e -> { }));
    }

    private void bindUpNext(final StreamInfo info) {
        upNext.removeAllViews();
        int shown = 0;
        for (final InfoItem item : info.getRelatedItems()) {
            if (!(item instanceof StreamInfoItem) || shown >= 3) {
                continue;
            }
            if (shown == 0) {
                final TextView title = V2Ui.heading(context, "Up next", 18);
                upNext.addView(title, V2Ui.matchWrap());
                V2Ui.margins(title, 0, 14, 0, 6);
            }
            upNext.addView(row((StreamInfoItem) item), V2Ui.matchWrap());
            shown++;
        }
        upNext.setVisibility(shown == 0 ? View.GONE : View.VISIBLE);
    }

    private View row(final StreamInfoItem item) {
        final LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, V2Ui.dp(context, 6), 0, V2Ui.dp(context, 6));
        row.setClickable(true);
        row.setFocusable(true);

        final FrameLayout frame = new FrameLayout(context);
        frame.setBackgroundColor(V2Ui.color(context, R.color.v2_surface_high));
        V2Ui.round(frame, 12);
        final ImageView image = new ImageView(context);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setContentDescription(item.getName());
        CoilHelper.INSTANCE.loadThumbnail(image, item.getThumbnails());
        frame.addView(image, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        if (item.getDuration() > 0) {
            final TextView badge = V2Ui.body(context,
                    Localization.getDurationString(item.getDuration()), 11, R.color.v2_text);
            badge.setBackgroundColor(0xCC0B0B10);
            badge.setPadding(V2Ui.dp(context, 6), V2Ui.dp(context, 2), V2Ui.dp(context, 6),
                    V2Ui.dp(context, 2));
            final FrameLayout.LayoutParams badgeParams = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.END | Gravity.BOTTOM);
            badgeParams.setMargins(0, 0, V2Ui.dp(context, 6), V2Ui.dp(context, 6));
            frame.addView(badge, badgeParams);
        }
        row.addView(frame, new LinearLayout.LayoutParams(V2Ui.dp(context, 148),
                V2Ui.dp(context, 83)));

        final LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        final TextView name = V2Ui.heading(context, item.getName(), 14);
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(name, V2Ui.matchWrap());
        final String who = item.getUploaderName() == null ? "" : item.getUploaderName();
        final TextView meta = V2Ui.body(context, who, 12, R.color.v2_text_dim);
        meta.setSingleLine(true);
        texts.addView(meta, V2Ui.matchWrap());
        V2Ui.margins(meta, 0, 4, 0, 0);
        final LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textParams.setMarginStart(V2Ui.dp(context, 12));
        row.addView(texts, textParams);

        row.setOnClickListener(v -> {
            Feedback.tap(v);
            NavigationHelper.openVideoDetailFragment(context, fragmentManager,
                    item.getServiceId(), item.getUrl(), item.getName(), null, false);
        });
        return row;
    }

}
