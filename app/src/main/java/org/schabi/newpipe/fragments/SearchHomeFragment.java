package org.schabi.newpipe.fragments;

import android.content.Context;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import org.schabi.newpipe.MainActivity;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.R;
import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.util.Feedback;
import org.schabi.newpipe.util.NavigationHelper;
import org.schabi.newpipe.util.ServiceHelper;
import org.schabi.newpipe.util.V2Ui;

/**
 * Search tab: a big search field that opens the search screen, plus a chip per service.
 */
public class SearchHomeFragment extends Fragment {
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

        root.addView(V2Ui.heading(context, "Search", 28), V2Ui.matchWrap());

        final TextView field = V2Ui.body(context, "Search videos, music, podcasts", 16,
                R.color.v2_text_dim);
        field.setGravity(Gravity.CENTER_VERTICAL);
        field.setMinHeight(V2Ui.dp(context, 56));
        field.setPadding(V2Ui.dp(context, 20), 0, V2Ui.dp(context, 20), 0);
        field.setBackgroundResource(R.drawable.v2_chip);
        field.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0);
        field.setCompoundDrawablePadding(V2Ui.dp(context, 12));
        field.getCompoundDrawablesRelative()[0]
                .setTint(V2Ui.color(context, R.color.v2_text_dim));
        field.setClickable(true);
        field.setFocusable(true);
        field.setOnClickListener(v -> {
            Feedback.tap(v);
            openSearch();
        });
        root.addView(field, V2Ui.matchWrap());
        V2Ui.margins(field, 0, 14, 0, 0);

        final TextView label = V2Ui.body(context, "Search in", 13, R.color.v2_text_dim);
        root.addView(label, V2Ui.matchWrap());
        V2Ui.margins(label, 4, 24, 0, 8);

        final LinearLayout chips = new LinearLayout(context);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        final HorizontalScrollView chipScroll = new HorizontalScrollView(context);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.addView(chips);
        root.addView(chipScroll, V2Ui.matchWrap());
        final int selected = ServiceHelper.getSelectedServiceId(context);
        for (final StreamingService service : NewPipe.getServices()) {
            final TextView chip = V2Ui.chip(context, service.getServiceInfo().getName(),
                    service.getServiceId() == selected);
            chip.setOnClickListener(v -> {
                Feedback.tap(v);
                ServiceHelper.setSelectedServiceId(requireContext(), service.getServiceId());
                openSearch();
            });
            final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMarginEnd(V2Ui.dp(context, 8));
            chips.addView(chip, params);
        }
        return scroll;
    }

    private void openSearch() {
        try {
            NavigationHelper.openSearchFragment(
                    requireActivity().getSupportFragmentManager(),
                    ServiceHelper.getSelectedServiceId(requireContext()), "");
        } catch (final Exception ignored) {
            // Search could not be opened; staying on this page is fine.
        }
    }
}
