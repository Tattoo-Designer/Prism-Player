package org.schabi.newpipe.fragments;

import android.content.Context;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import org.schabi.newpipe.MainActivity;
import org.schabi.newpipe.R;
import org.schabi.newpipe.database.stream.StreamStatisticsEntry;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.services.peertube.PeertubeInstance;
import org.schabi.newpipe.util.PeertubeHelper;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.local.history.HistoryRecordManager;
import org.schabi.newpipe.util.ExtractorHelper;
import org.schabi.newpipe.util.Feedback;
import org.schabi.newpipe.util.NavigationHelper;
import org.schabi.newpipe.util.ServiceHelper;
import org.schabi.newpipe.util.V2Ui;
import org.schabi.newpipe.util.image.CoilHelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * Search tab: a real search field, a chip per service, recent searches as chips, live
 * suggestions while typing, and recently watched videos with thumbnails.
 */
public class SearchHomeFragment extends Fragment {
    private final CompositeDisposable disposables = new CompositeDisposable();
    private EditText field;
    private TextView instanceChip;
    private LinearLayout content;

    @Nullable
    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater,
                             @Nullable final ViewGroup container,
                             @Nullable final Bundle savedInstanceState) {
        final Context context = requireContext();
        final ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setBackgroundColor(V2Ui.color(context, R.color.v2_ground));

        final LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(V2Ui.dp(context, 16), V2Ui.dp(context, 12), V2Ui.dp(context, 16),
                V2Ui.dp(context, 110) + MainActivity.getNavigationBarInset());
        scroll.addView(root, V2Ui.matchWrap());

        root.addView(V2Ui.heading(context, "Search", 28), V2Ui.matchWrap());

        field = new EditText(context);
        field.setHint("Search videos, music, podcasts");
        field.setHintTextColor(V2Ui.color(context, R.color.v2_text_dim));
        field.setTextColor(V2Ui.color(context, R.color.v2_text));
        field.setTypeface(V2Ui.bodyFace(context));
        field.setTextSize(16);
        field.setSingleLine(true);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        field.setInputType(InputType.TYPE_CLASS_TEXT);
        field.setBackgroundResource(R.drawable.v2_chip);
        field.setMinHeight(V2Ui.dp(context, 56));
        field.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0);
        field.setCompoundDrawablePadding(V2Ui.dp(context, 12));
        field.getCompoundDrawablesRelative()[0]
                .setTint(V2Ui.color(context, R.color.v2_accent));
        field.setPadding(V2Ui.dp(context, 20), 0, V2Ui.dp(context, 20), 0);
        field.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                openSearch(field.getText().toString().trim());
                return true;
            }
            return false;
        });
        field.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(final CharSequence s, final int a, final int b,
                                          final int c) { }

            @Override
            public void onTextChanged(final CharSequence s, final int a, final int b,
                                      final int c) { }

            @Override
            public void afterTextChanged(final Editable s) {
                refresh();
            }
        });
        root.addView(field, V2Ui.matchWrap());
        V2Ui.margins(field, 0, 14, 0, 0);

        final LinearLayout chips = new LinearLayout(context);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        final HorizontalScrollView chipScroll = new HorizontalScrollView(context);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.addView(chips);
        root.addView(chipScroll, V2Ui.matchWrap());
        V2Ui.margins(chipScroll, 0, 12, 0, 0);
        final int selected = ServiceHelper.getSelectedServiceId(context);
        final List<TextView> serviceChips = new ArrayList<>();
        final List<StreamingService> services = new ArrayList<>(NewPipe.getServices());
        for (int i = 0; i < services.size(); i++) {
            final StreamingService service = services.get(i);
            final TextView chip = V2Ui.chip(context, service.getServiceInfo().getName(),
                    service.getServiceId() == selected);
            serviceChips.add(chip);
            chip.setOnClickListener(v -> {
                Feedback.tap(v);
                ServiceHelper.setSelectedServiceId(requireContext(), service.getServiceId());
                for (int j = 0; j < serviceChips.size(); j++) {
                    V2Ui.styleChip(serviceChips.get(j), services.get(j) == service);
                }
                updateInstanceChip();
                refresh();
            });
            final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, V2Ui.dp(context, 44));
            params.setMarginEnd(V2Ui.dp(context, 8));
            chips.addView(chip, params);
        }

        // Which PeerTube server is searched; shown only while PeerTube is the source.
        instanceChip = V2Ui.chip(context, "", false);
        instanceChip.setOnClickListener(v -> {
            Feedback.tap(v);
            pickInstance();
        });
        root.addView(instanceChip, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, V2Ui.dp(context, 44)));
        V2Ui.margins(instanceChip, 0, 8, 0, 0);
        updateInstanceChip();

        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        root.addView(content, V2Ui.matchWrap());
        return scroll;
    }

    private void updateInstanceChip() {
        final boolean peertube = ServiceHelper.getSelectedServiceId(requireContext())
                == ServiceList.PeerTube.getServiceId();
        instanceChip.setVisibility(peertube ? View.VISIBLE : View.GONE);
        if (peertube) {
            instanceChip.setText("Instance: " + PeertubeHelper.getCurrentInstance().getName()
                    + "  \u25be");
        }
    }

    private void pickInstance() {
        final List<PeertubeInstance> instances =
                PeertubeHelper.getInstanceList(requireContext());
        final String[] names = new String[instances.size()];
        int current = 0;
        for (int i = 0; i < names.length; i++) {
            names[i] = instances.get(i).getName();
            if (instances.get(i).getUrl()
                    .equals(PeertubeHelper.getCurrentInstance().getUrl())) {
                current = i;
            }
        }
        new androidx.appcompat.app.AlertDialog.Builder(requireContext())
                .setTitle("PeerTube instance")
                .setSingleChoiceItems(names, current, (dialog, which) -> {
                    PeertubeHelper.selectInstance(instances.get(which), requireContext());
                    dialog.dismiss();
                    updateInstanceChip();
                    refresh();
                })
                .setNeutralButton("Add or remove", (dialog, which) ->
                        NavigationHelper.openSettings(requireContext()))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    @Override
    public void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    public void onDestroyView() {
        disposables.clear();
        super.onDestroyView();
    }

    private void openSearch(final String query) {
        try {
            final InputMethodManager imm = (InputMethodManager) requireContext()
                    .getSystemService(Context.INPUT_METHOD_SERVICE);
            imm.hideSoftInputFromWindow(field.getWindowToken(), 0);
            NavigationHelper.openSearchFragment(
                    requireActivity().getSupportFragmentManager(),
                    ServiceHelper.getSelectedServiceId(requireContext()), query);
        } catch (final Exception ignored) {
            // Search could not be opened; staying on this page is fine.
        }
    }

    /** Rebuilds the part under the chips: suggestions while typing, otherwise recents. */
    private void refresh() {
        if (content == null || !isAdded()) {
            return;
        }
        disposables.clear();
        final String typed = field.getText().toString().trim();
        if (typed.isEmpty()) {
            showRecents();
        } else {
            showSuggestions(typed);
        }
    }

    private void showSuggestions(final String typed) {
        final int serviceId = ServiceHelper.getSelectedServiceId(requireContext());
        disposables.add(ExtractorHelper.suggestionsFor(serviceId, typed)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(list -> {
                    if (!typed.equals(field.getText().toString().trim())) {
                        return;
                    }
                    content.removeAllViews();
                    final List<String> shown = new ArrayList<>();
                    shown.add(typed);
                    for (final String suggestion : list) {
                        if (shown.size() < 8 && !shown.contains(suggestion)) {
                            shown.add(suggestion);
                        }
                    }
                    for (final String text : shown) {
                        content.addView(suggestionRow(text), V2Ui.matchWrap());
                    }
                    loadMatches(typed);
                }, error -> {
                    content.removeAllViews();
                    content.addView(suggestionRow(typed), V2Ui.matchWrap());
                }));
    }

    /**
     * Adds rows with thumbnails under the text suggestions: videos from the history that match
     * what is typed, then the top results of a quick search. It waits for a short pause in
     * typing and runs off the main thread, so typing is never held up, and it is dropped as
     * soon as the text changes.
     */
    private void loadMatches(final String typed) {
        final Context context = requireContext().getApplicationContext();
        final int serviceId = ServiceHelper.getSelectedServiceId(context);
        disposables.add(io.reactivex.rxjava3.core.Single
                .timer(450, java.util.concurrent.TimeUnit.MILLISECONDS, Schedulers.io())
                .map(tick -> {
                    final List<StreamInfoItem> found = new ArrayList<>();
                    final java.util.Set<String> seen = new java.util.HashSet<>();
                    final String needle = typed.toLowerCase(java.util.Locale.ROOT);
                    for (final StreamStatisticsEntry entry : new HistoryRecordManager(context)
                            .getStreamStatistics().firstOrError().blockingGet()) {
                        final StreamInfoItem item = entry.toStreamInfoItem();
                        if (found.size() < 2 && item.getName() != null
                                && item.getName().toLowerCase(java.util.Locale.ROOT)
                                .contains(needle) && seen.add(item.getUrl())) {
                            found.add(item);
                        }
                    }
                    try {
                        final StreamingService service = NewPipe.getService(serviceId);
                        final org.schabi.newpipe.extractor.search.SearchInfo info =
                                org.schabi.newpipe.extractor.search.SearchInfo.getInfo(service,
                                        service.getSearchQHFactory().fromQuery(typed));
                        int taken = 0;
                        for (final org.schabi.newpipe.extractor.InfoItem item
                                : info.getRelatedItems()) {
                            if (item instanceof StreamInfoItem && taken < 3
                                    && seen.add(item.getUrl())) {
                                found.add((StreamInfoItem) item);
                                taken++;
                            }
                        }
                    } catch (final Exception ignored) {
                        // No quick results; the history matches and the text rows remain.
                    }
                    return found;
                })
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(found -> {
                    if (!isAdded() || found.isEmpty()
                            || !typed.equals(field.getText().toString().trim())) {
                        return;
                    }
                    final TextView title = V2Ui.heading(requireContext(), "Matches", 16);
                    content.addView(title, V2Ui.matchWrap());
                    V2Ui.margins(title, 0, 14, 0, 4);
                    for (final StreamInfoItem item : found) {
                        content.addView(videoRow(item), V2Ui.matchWrap());
                    }
                }, error -> { }));
    }

    private View suggestionRow(final String text) {
        final Context context = requireContext();
        final TextView row = V2Ui.body(context, text, 16, R.color.v2_text);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinHeight(V2Ui.dp(context, 52));
        row.setSingleLine(true);
        row.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0);
        row.setCompoundDrawablePadding(V2Ui.dp(context, 14));
        row.getCompoundDrawablesRelative()[0].setTint(V2Ui.color(context, R.color.v2_text_dim));
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(v -> {
            Feedback.tap(v);
            openSearch(text);
        });
        return row;
    }

    private void showRecents() {
        final Context context = requireContext();
        final HistoryRecordManager history = new HistoryRecordManager(context);
        disposables.add(history.getRelatedSearches("", 0, 12).firstOrError()
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(recent -> disposables.add(
                        history.getStreamStatistics().firstOrError()
                                .subscribeOn(Schedulers.io())
                                .observeOn(AndroidSchedulers.mainThread())
                                .subscribe(watched -> showRecentsContent(recent, watched,
                                        history),
                                        e -> showRecentsContent(recent,
                                                Collections.emptyList(), history))),
                        e -> showRecentsContent(Collections.emptyList(),
                                Collections.emptyList(), history)));
    }

    private void showRecentsContent(final List<String> recent,
                                    final List<StreamStatisticsEntry> watched,
                                    final HistoryRecordManager history) {
        if (!isAdded() || !field.getText().toString().trim().isEmpty()) {
            return;
        }
        final Context context = requireContext();
        content.removeAllViews();

        if (recent.isEmpty() && watched.isEmpty()) {
            final LinearLayout empty = new LinearLayout(context);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.setPadding(0, V2Ui.dp(context, 56), 0, 0);
            final ImageView icon = new ImageView(context);
            icon.setImageResource(R.drawable.ic_search);
            icon.setColorFilter(V2Ui.color(context, R.color.v2_accent));
            empty.addView(icon, new LinearLayout.LayoutParams(V2Ui.dp(context, 40),
                    V2Ui.dp(context, 40)));
            final TextView title = V2Ui.heading(context, "Nothing searched yet", 20);
            title.setGravity(Gravity.CENTER);
            empty.addView(title, V2Ui.matchWrap());
            V2Ui.margins(title, 0, 16, 0, 0);
            final TextView hint = V2Ui.body(context,
                    "Try a topic, a channel or a podcast. Your searches show up here, and they"
                            + " never leave this phone.", 14, R.color.v2_text_dim);
            hint.setGravity(Gravity.CENTER);
            empty.addView(hint, V2Ui.matchWrap());
            V2Ui.margins(hint, 24, 8, 24, 0);
            content.addView(empty, V2Ui.matchWrap());
            return;
        }

        if (!recent.isEmpty()) {
            final LinearLayout header = new LinearLayout(context);
            header.setGravity(Gravity.CENTER_VERTICAL);
            final TextView title = V2Ui.heading(context, "Recent searches", 18);
            header.addView(title, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            final TextView clear = V2Ui.body(context, "Clear", 13, R.color.v2_accent);
            clear.setMinHeight(V2Ui.dp(context, 44));
            clear.setGravity(Gravity.CENTER_VERTICAL);
            clear.setOnClickListener(v -> {
                Feedback.tap(v);
                disposables.add(history.deleteCompleteSearchHistory()
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe(n -> refresh(), e -> { }));
            });
            header.addView(clear);
            content.addView(header, V2Ui.matchWrap());
            V2Ui.margins(header, 0, 20, 0, 4);

            final LinearLayout rowA = new LinearLayout(context);
            final HorizontalScrollView scrollA = new HorizontalScrollView(context);
            scrollA.setHorizontalScrollBarEnabled(false);
            rowA.setOrientation(LinearLayout.HORIZONTAL);
            final LinearLayout rowB = new LinearLayout(context);
            rowB.setOrientation(LinearLayout.HORIZONTAL);
            final LinearLayout stack = new LinearLayout(context);
            stack.setOrientation(LinearLayout.VERTICAL);
            stack.addView(rowA);
            stack.addView(rowB);
            scrollA.addView(stack);
            for (int i = 0; i < recent.size(); i++) {
                final String query = recent.get(i);
                final TextView chip = V2Ui.chip(context, query, false);
                chip.setSingleLine(true);
                chip.setOnClickListener(v -> {
                    Feedback.tap(v);
                    openSearch(query);
                });
                final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, V2Ui.dp(context, 44));
                params.setMargins(0, V2Ui.dp(context, 4), V2Ui.dp(context, 8),
                        V2Ui.dp(context, 4));
                (i % 2 == 0 ? rowA : rowB).addView(chip, params);
            }
            content.addView(scrollA, V2Ui.matchWrap());
        }

        if (!watched.isEmpty()) {
            final List<StreamStatisticsEntry> sorted = new ArrayList<>(watched);
            sorted.sort((a, b) -> b.getLatestAccessDate().compareTo(a.getLatestAccessDate()));
            final TextView title = V2Ui.heading(context, "Jump back in", 18);
            content.addView(title, V2Ui.matchWrap());
            V2Ui.margins(title, 0, 22, 0, 8);
            for (int i = 0; i < Math.min(4, sorted.size()); i++) {
                final StreamInfoItem item = sorted.get(i).toStreamInfoItem();
                content.addView(videoRow(item), V2Ui.matchWrap());
            }
        }
    }

    private View videoRow(final StreamInfoItem item) {
        final Context context = requireContext();
        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, V2Ui.dp(context, 6), 0, V2Ui.dp(context, 6));
        row.setClickable(true);
        row.setFocusable(true);

        final FrameLayout frame = new FrameLayout(context);
        frame.setBackgroundColor(V2Ui.color(context, R.color.v2_surface_high));
        V2Ui.round(frame, 14);
        final ImageView image = new ImageView(context);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setContentDescription(item.getName());
        CoilHelper.INSTANCE.loadThumbnail(image, item.getThumbnails());
        frame.addView(image, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        row.addView(frame, new LinearLayout.LayoutParams(V2Ui.dp(context, 144),
                V2Ui.dp(context, 81)));

        final LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        final TextView name = V2Ui.heading(context, item.getName(), 14);
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(name, V2Ui.matchWrap());
        final String uploader = item.getUploaderName() == null ? "" : item.getUploaderName();
        final TextView meta = V2Ui.body(context, uploader, 12, R.color.v2_text_dim);
        meta.setSingleLine(true);
        texts.addView(meta, V2Ui.matchWrap());
        V2Ui.margins(meta, 0, 4, 0, 0);
        final LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textParams.setMarginStart(V2Ui.dp(context, 12));
        row.addView(texts, textParams);

        row.setOnClickListener(v -> {
            Feedback.tap(v);
            NavigationHelper.openVideoDetailFragment(requireContext(),
                    requireActivity().getSupportFragmentManager(), item.getServiceId(),
                    item.getUrl(), item.getName(), null, false);
        });
        return row;
    }
}
