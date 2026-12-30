/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.dailymotion

import java.net.URI
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.comments.CommentsExtractor
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.kiosk.KioskList
import org.schabi.newpipe.extractor.linkhandler.LinkHandler
import org.schabi.newpipe.extractor.linkhandler.LinkHandlerFactory
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandlerFactory
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandlerFactory
import org.schabi.newpipe.extractor.playlist.PlaylistExtractor
import org.schabi.newpipe.extractor.suggestion.SuggestionExtractor

/**
 * Dailymotion, which NewPipeExtractor does not support. It is added to the extractor's list of
 * services when the app is built (see DailymotionRegistrationPlugin in buildSrc).
 *
 * Supported: search, videos, channels and trending. Not supported: comments, playlists and
 * downloads.
 */
class DailymotionService :
    StreamingService(SERVICE_ID, "Dailymotion", setOf(ServiceInfo.MediaCapability.VIDEO)) {

    override fun getBaseUrl() = DailymotionApi.WEB
    override fun getStreamLHFactory(): LinkHandlerFactory = StreamLinks
    override fun getChannelLHFactory(): ListLinkHandlerFactory = ChannelLinks
    override fun getChannelTabLHFactory(): ListLinkHandlerFactory = ChannelTabLinks
    override fun getPlaylistLHFactory(): ListLinkHandlerFactory? = null
    override fun getSearchQHFactory(): SearchQueryHandlerFactory = SearchLinks
    override fun getCommentsLHFactory(): ListLinkHandlerFactory? = null

    override fun getSearchExtractor(queryHandler: SearchQueryHandler) = DailymotionSearchExtractor(this, queryHandler)

    override fun getSuggestionExtractor() = object : SuggestionExtractor(this) {
        override fun suggestionList(query: String) = emptyList<String>()
    }

    override fun getSubscriptionExtractor() = null

    override fun getKioskList(): KioskList {
        val list = KioskList(this)
        list.addKioskEntry(
            { _, _, id -> DailymotionTrendingExtractor(this, TrendingLinks.fromId(id), id) },
            TrendingLinks,
            KIOSK_TRENDING
        )
        list.setDefaultKiosk(KIOSK_TRENDING)
        return list
    }

    override fun getChannelExtractor(linkHandler: ListLinkHandler) = DailymotionChannelExtractor(this, linkHandler)

    override fun getChannelTabExtractor(linkHandler: ListLinkHandler) = DailymotionChannelTabExtractor(this, linkHandler)

    override fun getPlaylistExtractor(linkHandler: ListLinkHandler): PlaylistExtractor = throw ParsingException("Dailymotion playlists are not supported")

    override fun getStreamExtractor(linkHandler: LinkHandler) = DailymotionStreamExtractor(this, linkHandler)

    override fun getCommentsExtractor(linkHandler: ListLinkHandler): CommentsExtractor? = null

    companion object {
        /** Far above the extractor's own ids, so a future upstream service cannot clash. */
        const val SERVICE_ID = 100
        private const val KIOSK_TRENDING = "Trending"
        private val HOSTS = setOf("dailymotion.com", "www.dailymotion.com", "m.dailymotion.com")

        /** Paths of the website that are not channel names. */
        private val RESERVED = setOf(
            "video", "embed", "player", "playlist", "search", "signin", "signup", "feed",
            "library", "trending", "partner", "legal", "settings", "notifications"
        )
        private val VIDEO_ID = Regex("[a-zA-Z0-9]+")

        private fun parts(url: String): Pair<URI, List<String>>? {
            val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
            if (uri.scheme != "https" && uri.scheme != "http") {
                return null
            }
            return uri to uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
        }

        fun videoId(url: String): String? {
            val (uri, path) = parts(url) ?: return null
            val host = uri.host?.lowercase()
            val id = when {
                host == "dai.ly" -> path.singleOrNull()

                host == "geo.dailymotion.com" -> uri.query?.split('&')
                    ?.firstOrNull { it.startsWith("video=") }?.substringAfter('=')

                host !in HOSTS -> null

                path.size == 2 && path[0] == "video" -> path[1]

                path.size == 3 && path[0] == "embed" && path[1] == "video" -> path[2]

                else -> null
            }
            // Old links carry the title after the id: x7tgad0_some-title
            return id?.substringBefore('_')?.takeIf { VIDEO_ID.matches(it) }
        }

        fun channelName(url: String): String? {
            val (uri, path) = parts(url) ?: return null
            if (uri.host?.lowercase() !in HOSTS) {
                return null
            }
            val name = path.firstOrNull() ?: return null
            val isChannelPage = path.size == 1 || path.size == 2 && path[1] == "videos"
            return name.takeIf { isChannelPage && it.lowercase() !in RESERVED }
        }

        private object StreamLinks : LinkHandlerFactory() {
            override fun getId(url: String) = videoId(url) ?: throw ParsingException("Not a Dailymotion video: $url")
            override fun getUrl(id: String) = "${DailymotionApi.WEB}/video/$id"
            override fun onAcceptUrl(url: String) = videoId(url) != null
        }

        private object ChannelLinks : ListLinkHandlerFactory() {
            override fun getId(url: String) = channelName(url) ?: throw ParsingException("Not a Dailymotion channel: $url")
            override fun getUrl(id: String, contentFilter: List<String>, sortFilter: String) = "${DailymotionApi.WEB}/$id"
            override fun onAcceptUrl(url: String) = channelName(url) != null
        }

        private object ChannelTabLinks : ListLinkHandlerFactory() {
            override fun getId(url: String) = ChannelLinks.getId(url)
            override fun getUrl(id: String, contentFilter: List<String>, sortFilter: String) = "${DailymotionApi.WEB}/$id/${contentFilter.firstOrNull() ?: ChannelTabs.VIDEOS}"
            override fun onAcceptUrl(url: String) = channelName(url) != null
        }

        private object SearchLinks : SearchQueryHandlerFactory() {
            override fun getUrl(query: String, contentFilter: List<String>, sortFilter: String) = "${DailymotionApi.WEB}/search/${DailymotionApi.encode(query)}"
        }

        private object TrendingLinks : ListLinkHandlerFactory() {
            private const val URL = "${DailymotionApi.WEB}/trending"
            override fun getId(url: String) = KIOSK_TRENDING
            override fun getUrl(id: String, contentFilter: List<String>, sortFilter: String) = URL
            override fun onAcceptUrl(url: String) = url.trimEnd('/') == URL
        }
    }
}
