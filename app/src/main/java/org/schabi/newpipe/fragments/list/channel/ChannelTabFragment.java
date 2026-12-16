package org.schabi.newpipe.fragments.list.channel;

import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.evernote.android.state.State;

import org.schabi.newpipe.R;
import org.schabi.newpipe.databinding.PlaylistControlBinding;
import org.schabi.newpipe.error.UserAction;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.ListExtractor;
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandlerFactory;
import org.schabi.newpipe.extractor.linkhandler.ReadyChannelTabListLinkHandler;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.fragments.list.BaseListInfoFragment;
import org.schabi.newpipe.fragments.list.playlist.PlaylistControlViewHolder;
import org.schabi.newpipe.player.playqueue.ChannelTabPlayQueue;
import org.schabi.newpipe.player.playqueue.PlayQueue;
import org.schabi.newpipe.util.ChannelTabHelper;
import org.schabi.newpipe.util.ExtractorHelper;
import org.schabi.newpipe.util.PlayButtonHelper;
import org.schabi.newpipe.util.V2Ui;

import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import io.reactivex.rxjava3.core.Single;

public class ChannelTabFragment extends BaseListInfoFragment<InfoItem, ChannelTabInfo>
        implements PlaylistControlViewHolder {

    // states must be protected and not private for State being able to access them
    @State
    protected ListLinkHandler tabHandler;
    @State
    protected String channelName;

    private PlaylistControlBinding playlistControlBinding;

    // Sort of the Videos list. The channel page is served newest first, so "oldest" reverses what
    // was loaded and "most viewed" sorts it; while a non-default sort is chosen more pages are
    // fetched automatically (up to MAX_SORT_PAGES) so the result covers more than the first page.
    private static final int SORT_NEWEST = 0;
    private static final int SORT_OLDEST = 1;
    private static final int SORT_MOST_VIEWED = 2;
    private static final int MAX_SORT_PAGES = 25;
    private int sortMode = SORT_NEWEST;
    private int sortPagesLoaded = 0;
    private final List<InfoItem> receivedItems = new java.util.ArrayList<>();

    @NonNull
    public static ChannelTabFragment getInstance(final int serviceId,
                                                 final ListLinkHandler tabHandler,
                                                 final String channelName) {
        final ChannelTabFragment instance = new ChannelTabFragment();
        instance.serviceId = serviceId;
        instance.tabHandler = tabHandler;
        instance.channelName = channelName;
        return instance;
    }

    public ChannelTabFragment() {
        super(UserAction.REQUESTED_CHANNEL);
    }

    /*//////////////////////////////////////////////////////////////////////////
    // LifeCycle
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setHasOptionsMenu(false);
    }

    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater,
                             @Nullable final ViewGroup container,
                             @Nullable final Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_channel_tab, container, false);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        playlistControlBinding = null;
    }

    @Override
    protected List<InfoItem> filterItems(final List<InfoItem> items) {
        final List<InfoItem> kept = filterShorts(items);
        receivedItems.addAll(kept);
        return kept;
    }

    private List<InfoItem> filterShorts(final List<InfoItem> items) {
        // Shorts live in the Feed shelf and Library > Shorts; the Videos tab leaves them out.
        if (tabHandler.getContentFilters().isEmpty()
                || !org.schabi.newpipe.extractor.channel.tabs.ChannelTabs.VIDEOS
                        .equals(tabHandler.getContentFilters().get(0))
                || !org.schabi.newpipe.util.ShortsFilter.isHidden(requireContext())) {
            return items;
        }
        return items.stream().filter(item -> !(item instanceof StreamInfoItem)
                        || !org.schabi.newpipe.util.ShortsFilter.isShort((StreamInfoItem) item))
                .collect(Collectors.toList());
    }

    @Override
    protected Supplier<View> getListHeaderSupplier() {
        if (ChannelTabHelper.isStreamsTab(tabHandler)) {
            playlistControlBinding = PlaylistControlBinding
                    .inflate(activity.getLayoutInflater(), itemsList, false);
            final android.widget.LinearLayout header =
                    new android.widget.LinearLayout(requireContext());
            header.setOrientation(android.widget.LinearLayout.VERTICAL);
            header.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            try {
                header.addView(createSortChips());
            } catch (final RuntimeException e) {
                // The sort row is an extra: never take the channel page down with it.
                android.util.Log.e(TAG, "Could not create the sort chips", e);
            }
            header.addView(playlistControlBinding.getRoot());
            return () -> header;
        }
        return null;
    }

    private View createSortChips() {
        final android.content.Context ctx = requireContext();
        // Prism chips: Material's Chip needs a MaterialComponents theme, which the app
        // does not use, so creating one here crashed every channel page.
        final android.widget.LinearLayout row = new android.widget.LinearLayout(ctx);
        row.setPadding(V2Ui.dp(ctx, 16), V2Ui.dp(ctx, 8), V2Ui.dp(ctx, 16), 0);
        final int[] labels = {R.string.sort_newest, R.string.sort_oldest,
                R.string.sort_most_viewed};
        final android.widget.TextView[] chips = new android.widget.TextView[labels.length];
        for (int mode = 0; mode < labels.length; mode++) {
            chips[mode] = V2Ui.chip(ctx, getString(labels[mode]), mode == sortMode);
            final int selected = mode;
            chips[mode].setOnClickListener(v -> {
                for (int i = 0; i < chips.length; i++) {
                    V2Ui.styleChip(chips[i], i == selected);
                }
                setSortMode(selected);
            });
            final android.widget.LinearLayout.LayoutParams params =
                    new android.widget.LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, V2Ui.dp(ctx, 40));
            params.setMarginEnd(V2Ui.dp(ctx, 8));
            row.addView(chips[mode], params);
        }
        final android.widget.HorizontalScrollView scroll =
                new android.widget.HorizontalScrollView(ctx);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(row);
        return scroll;
    }

    private void setSortMode(final int mode) {
        if (mode == sortMode) {
            return;
        }
        sortMode = mode;
        sortPagesLoaded = 0;
        applySort();
        if (sortMode != SORT_NEWEST && hasMoreItems()) {
            loadMoreItems();
        }
    }

    private void applySort() {
        if (infoListAdapter == null || receivedItems.isEmpty()) {
            return;
        }
        final List<InfoItem> sorted = new java.util.ArrayList<>(receivedItems);
        if (sortMode == SORT_OLDEST) {
            java.util.Collections.reverse(sorted);
        } else if (sortMode == SORT_MOST_VIEWED) {
            sorted.sort((a, b) -> Long.compare(viewsOf(b), viewsOf(a)));
        }
        infoListAdapter.clearStreamItemList();
        infoListAdapter.addInfoItemList(sorted);
    }

    private static long viewsOf(final InfoItem item) {
        return item instanceof StreamInfoItem ? ((StreamInfoItem) item).getViewCount() : -1;
    }

    @Override
    public void handleNextItems(final ListExtractor.InfoItemsPage<InfoItem> result) {
        super.handleNextItems(result);
        if (sortMode != SORT_NEWEST) {
            applySort();
            sortPagesLoaded++;
            if (sortPagesLoaded < MAX_SORT_PAGES && hasMoreItems()) {
                loadMoreItems();
            }
        }
    }

    @Override
    protected Single<ChannelTabInfo> loadResult(final boolean forceLoad) {
        return ExtractorHelper.getChannelTab(serviceId, tabHandler, forceLoad);
    }

    @Override
    protected Single<ListExtractor.InfoItemsPage<InfoItem>> loadMoreItemsLogic() {
        return ExtractorHelper.getMoreChannelTabItems(serviceId, tabHandler, currentNextPage);
    }

    @Override
    public void setTitle(final String title) {
        // The channel name is displayed as title in the toolbar.
        // The title is always a description of the content of the tab fragment.
        // It should be unique for each channel because multiple channel tabs
        // can be added to the main page. Therefore, the channel name is used.
        // Using the title variable would cause the title to be the same for all channel tabs.
        super.setTitle(channelName);
    }

    @Override
    public void handleResult(@NonNull final ChannelTabInfo result) {
        if (infoListAdapter.getItemsList().isEmpty()) {
            receivedItems.clear();
        }
        super.handleResult(result);

        // FIXME this is a really hacky workaround, to avoid storing useless data in the fragment
        //  state. The problem is, `ReadyChannelTabListLinkHandler` might contain raw JSON data that
        //  uses a lot of memory (e.g. ~800KB for YouTube). While 800KB doesn't seem much, if
        //  you combine just a couple of channel tab fragments you easily go over the 1MB
        //  save&restore transaction limit, and get `TransactionTooLargeException`s. A proper
        //  solution would require rethinking about `ReadyChannelTabListLinkHandler`s.
        if (tabHandler instanceof ReadyChannelTabListLinkHandler) {
            try {
                // once `handleResult` is called, the parsed data was already saved to cache, so
                // we can discard any raw data in ReadyChannelTabListLinkHandler and create a
                // link handler with identical properties, but without any raw data
                final ListLinkHandlerFactory channelTabLHFactory = result.getService()
                        .getChannelTabLHFactory();
                if (channelTabLHFactory != null) {
                    // some services do not not have a ChannelTabLHFactory
                    tabHandler = channelTabLHFactory.fromQuery(tabHandler.getId(),
                            tabHandler.getContentFilters(), tabHandler.getSortFilter());
                }
            } catch (final ParsingException e) {
                // silently ignore the error, as the app can continue to function normally
                Log.w(TAG, "Could not recreate channel tab handler", e);
            }
        }

        if (playlistControlBinding != null) {
            // PlaylistControls should be visible only if there is some item in
            // infoListAdapter other than header
            if (infoListAdapter.getItemCount() > 1) {
                playlistControlBinding.getRoot().setVisibility(View.VISIBLE);
            } else {
                playlistControlBinding.getRoot().setVisibility(View.GONE);
            }

            PlayButtonHelper.initPlaylistControlClickListener(
                    activity, playlistControlBinding, this);
        }
    }

    @Override
    public PlayQueue getPlayQueue() {
        final List<StreamInfoItem> streamItems = infoListAdapter.getItemsList().stream()
                .filter(StreamInfoItem.class::isInstance)
                .map(StreamInfoItem.class::cast)
                .collect(Collectors.toList());

        return new ChannelTabPlayQueue(currentInfo.getServiceId(), tabHandler,
                currentInfo.getNextPage(), streamItems, 0);
    }
}
