/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.dailymotion

import com.grack.nanojson.JsonObject
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.MetaInfo
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.channel.ChannelExtractor
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabExtractor
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.kiosk.KioskExtractor
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.search.SearchExtractor

class DailymotionSearchExtractor(service: StreamingService, handler: SearchQueryHandler) :
    SearchExtractor(service, handler) {
    private fun load(page: Int) = DailymotionApi.videos(
        serviceId,
        "/videos?sort=relevance&search=" + DailymotionApi.encode(searchString),
        page
    )

    override fun onFetchPage(downloader: Downloader) = Unit
    override fun getInitialPage(): InfoItemsPage<InfoItem> = load(1)
    override fun getPage(page: Page): InfoItemsPage<InfoItem> = load(page.url.toInt())
    override fun getSearchSuggestion() = ""
    override fun isCorrectedSearch() = false
    override fun getMetaInfo() = emptyList<MetaInfo>()
}

class DailymotionTrendingExtractor(
    service: StreamingService,
    handler: ListLinkHandler,
    kioskId: String
) : KioskExtractor<InfoItem>(service, handler, kioskId) {
    private fun load(page: Int) = DailymotionApi.videos(serviceId, "/videos?sort=trending", page)

    override fun onFetchPage(downloader: Downloader) = Unit
    override fun getName() = id
    override fun getInitialPage(): InfoItemsPage<InfoItem> = load(1)
    override fun getPage(page: Page): InfoItemsPage<InfoItem> = load(page.url.toInt())
}

class DailymotionChannelExtractor(service: StreamingService, handler: ListLinkHandler) :
    ChannelExtractor(service, handler) {
    private lateinit var user: JsonObject

    override fun onFetchPage(downloader: Downloader) {
        user = DailymotionApi.api(
            "/user/" + DailymotionApi.encode(linkHandler.id) +
                "?fields=screenname,description,avatar_80_url,avatar_240_url,cover_url," +
                "followers_total,verified"
        )
    }

    override fun getName(): String = user.getString("screenname")
    override fun getAvatars() = DailymotionApi.images(user, "avatar_80_url" to 80, "avatar_240_url" to 240)
    override fun getBanners() = DailymotionApi.images(user, "cover_url" to 320)
    override fun getFeedUrl(): String? = null
    override fun getSubscriberCount() = user.getLong("followers_total", UNKNOWN_SUBSCRIBER_COUNT)
    override fun getDescription(): String = user.getString("description", "")
    override fun getParentChannelName() = ""
    override fun getParentChannelUrl() = ""
    override fun getParentChannelAvatars() = DailymotionApi.images(JsonObject())
    override fun isVerified() = user.getBoolean("verified")
    override fun getTabs() = listOf(
        ListLinkHandler(
            "$url/${ChannelTabs.VIDEOS}",
            "$url/${ChannelTabs.VIDEOS}",
            linkHandler.id,
            listOf(ChannelTabs.VIDEOS),
            ""
        )
    )
}

class DailymotionChannelTabExtractor(service: StreamingService, handler: ListLinkHandler) :
    ChannelTabExtractor(service, handler) {
    private fun load(page: Int) = DailymotionApi.videos(
        serviceId,
        "/user/" + DailymotionApi.encode(linkHandler.id) + "/videos?sort=recent",
        page
    )

    override fun onFetchPage(downloader: Downloader) = Unit
    override fun getInitialPage(): InfoItemsPage<InfoItem> = load(1)
    override fun getPage(page: Page): InfoItemsPage<InfoItem> = load(page.url.toInt())
}
