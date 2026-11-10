package org.schabi.newpipe.fragments;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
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
import org.schabi.newpipe.util.V2Ui;

/**
 * Library tab: Feed, Subscriptions, Live, Playlists, Downloads and History in one place.
 */
public class LibraryFragment extends Fragment {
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
        addCard(grid, R.drawable.ic_tv, "Subscriptions", "Channels you follow",
                () -> NavigationHelper.openSubscriptionFragment(fm()));
        addCard(grid, R.drawable.ic_whatshot, "Live", "Streams happening now", this::openLive);
        addCard(grid, R.drawable.ic_bookmark, "Playlists", "Your saved lists",
                () -> NavigationHelper.openBookmarksFragment(fm()));
        addCard(grid, R.drawable.ic_file_download, "Downloads", "Saved on this phone",
                () -> NavigationHelper.openDownloads(requireActivity()));
        addCard(grid, R.drawable.ic_history, "History", "Pick up where you left off",
                () -> NavigationHelper.openStatisticFragment(fm()));
        return scroll;
    }

    private FragmentManager fm() {
        return requireActivity().getSupportFragmentManager();
    }

    private void openLive() {
        try {
            final int serviceId = ServiceHelper.getSelectedServiceId(requireContext());
            final String kioskId = NewPipe.getService(serviceId).getKioskList()
                    .getDefaultKioskId();
            NavigationHelper.openKioskFragment(fm(), serviceId, kioskId);
        } catch (final Exception ignored) {
            // No live page for this service; the card simply does nothing.
        }
    }

    private void addCard(final GridLayout grid, @DrawableRes final int icon, final String name,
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
    }
}
