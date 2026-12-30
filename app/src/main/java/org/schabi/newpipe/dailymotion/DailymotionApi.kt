/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.dailymotion

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonParserException
import java.net.URLEncoder
import java.time.Instant
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.stream.StreamInfoItemExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItemsCollector
import org.schabi.newpipe.extractor.stream.StreamType

/** Calls to Dailymotion's public data API, which needs no key. */
object DailymotionApi {
    const val WEB = "https://www.dailymotion.com"
    private const val API = "https://api.dailymotion.com"
    private const val PAGE_SIZE = 20

    const val LIST_FIELDS = "id,title,duration,created_time,views_total,onair,mode,explicit," +
        "thumbnail_240_url,thumbnail_480_url,thumbnail_720_url," +
        "owner.username,owner.screenname,owner.avatar_80_url,owner.verified"

    /** Follows the Safe search switch (see SafeSearch); on until told otherwise. */
    @Volatile
    var familyFilter = true

    fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    fun get(url: String): JsonObject {
        val body = NewPipe.getDownloader().get(url).responseBody()
        val json = try {
            JsonParser.`object`().from(body)
        } catch (e: JsonParserException) {
            throw ParsingException("Dailymotion did not answer with JSON", e)
        }
        val error = json.getObject("error")
        if (error.has("message")) {
            throw ContentNotAvailableException("Dailymotion: " + error.getString("message"))
        }
        return json
    }

    fun api(path: String): JsonObject = get(API + path)

    /** One page of a video list; [path] already carries its own query parameters. */
    fun videos(serviceId: Int, path: String, page: Int = 1): InfoItemsPage<InfoItem> {
        val filter = familyFilter
        val separator = if (path.contains('?')) "&" else "?"
        // Dailymotion's family filter still lets some marked videos through, so both are used.
        val json = api(
            "$path${separator}family_filter=$filter&fields=$LIST_FIELDS&limit=$PAGE_SIZE&page=$page"
        )
        val collector = StreamInfoItemsCollector(serviceId)
        json.getArray("list").filterIsInstance<JsonObject>()
            .filterNot { filter && it.getBoolean("explicit") }
            .forEach { collector.commit(VideoItem(it)) }
        val next = if (json.getBoolean("has_more")) Page((page + 1).toString()) else null
        @Suppress("UNCHECKED_CAST")
        return InfoItemsPage(collector.items as List<InfoItem>, next, collector.errors)
    }

    fun images(json: JsonObject, vararg keys: Pair<String, Int>): List<Image> = keys.mapNotNull {
        val url = json.getString(it.first)
        if (url.isNullOrEmpty()) {
            null
        } else {
            Image(url, it.second, Image.WIDTH_UNKNOWN, Image.ResolutionLevel.fromHeight(it.second))
        }
    }

    fun thumbnails(video: JsonObject) = images(
        video,
        "thumbnail_240_url" to 240,
        "thumbnail_480_url" to 480,
        "thumbnail_720_url" to 720
    )

    private class VideoItem(private val video: JsonObject) : StreamInfoItemExtractor {
        override fun getName(): String = video.getString("title")
        override fun getUrl() = "$WEB/video/" + video.getString("id")
        override fun getThumbnails() = thumbnails(video)
        override fun getStreamType() = if (video.getString("mode") == "live") {
            StreamType.LIVE_STREAM
        } else {
            StreamType.VIDEO_STREAM
        }
        override fun isAd() = false
        override fun getDuration() = video.getLong("duration", -1)
        override fun getViewCount() = video.getLong("views_total", -1)
        override fun getUploaderName(): String = video.getString("owner.screenname", "")
        override fun getUploaderUrl() = "$WEB/" + video.getString("owner.username", "")
        override fun getUploaderAvatars() = images(video, "owner.avatar_80_url" to 80)
        override fun isUploaderVerified() = video.getBoolean("owner.verified")
        override fun getTextualUploadDate() = uploadDate?.instant?.toString()
        override fun getUploadDate() = video.getLong("created_time", 0)
            .takeIf { it > 0 }
            ?.let { DateWrapper(Instant.ofEpochSecond(it)) }
    }
}
