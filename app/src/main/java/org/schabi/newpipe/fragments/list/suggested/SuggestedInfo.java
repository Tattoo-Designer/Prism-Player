package org.schabi.newpipe.fragments.list.suggested;

import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.ListInfo;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Wraps the locally computed suggestions into a ListInfo so the usual list fragment can show them.
 */
public final class SuggestedInfo extends ListInfo<InfoItem> {
    public SuggestedInfo(final int serviceId, final List<InfoItem> items) {
        super(serviceId, new ListLinkHandler("suggested", "suggested", "suggested",
                Collections.emptyList(), null), "Suggested");
        setRelatedItems(new ArrayList<>(items));
    }
}
