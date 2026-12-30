/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.dailymotion

import com.grack.nanojson.JsonObject
import java.net.URI
import java.time.Instant
import kotlin.random.Random
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.linkhandler.LinkHandler
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItemsCollector
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream

/**
 * Details come from the public data API, the playlist from the website's player endpoint.
 *
 * Dailymotion answers 403 to a plain request for the master playlist, but serves it when the
 * request carries made-up extra headers (the same workaround yt-dlp uses). The per-quality
 * playlists inside need no special headers, so the player is given those directly.
 */
class DailymotionStreamExtractor(service: StreamingService, handler: LinkHandler) :
    StreamExtractor(service, handler) {
    private lateinit var video: JsonObject
    private lateinit var variants: List<Variant>
    private var live = false

    override fun onFetchPage(downloader: Downloader) {
        val player = DailymotionApi.get(
            "${DailymotionApi.WEB}/player/metadata/video/$id"
        )
        video = DailymotionApi.api(
            "/video/$id?fields=${DailymotionApi.LIST_FIELDS},description,likes_total,tags," +
                "owner.followers_total"
        )
        live = player.getString("mode") == "live"
        val master = player.getObject("qualities").getArray("auto").getObject(0).getString("url")
            ?: throw ContentNotAvailableException("Dailymotion does not offer this video here")
        variants = parseMaster(master, fetchMaster(master))
        if (variants.isEmpty()) {
            throw ExtractionException("Dailymotion sent no playable qualities")
        }
    }

    private fun fetchMaster(url: String): String {
        var status = 0
        repeat(MASTER_ATTEMPTS) {
            val headers = (1..3).associate { randomWord() to listOf(randomWord()) }
            val response = NewPipe.getDownloader().get(url, headers)
            status = response.responseCode()
            if (status == 200) {
                return response.responseBody()
            }
        }
        throw ExtractionException("Dailymotion refused the video playlist (HTTP $status)")
    }

    /** Consonants only, so that no real header name can come out. */
    private fun randomWord() = String(CharArray(Random.nextInt(10, 20)) { LETTERS.random() })

    override fun getName(): String = video.getString("title")
    override fun getThumbnails() = DailymotionApi.thumbnails(video)
    override fun getUploaderUrl() = "${DailymotionApi.WEB}/" + video.getString("owner.username", "")
    override fun getUploaderName(): String = video.getString("owner.screenname", "")
    override fun getUploaderAvatars() = DailymotionApi.images(video, "owner.avatar_80_url" to 80)
    override fun isUploaderVerified() = video.getBoolean("owner.verified")
    override fun getUploaderSubscriberCount() = video.getLong("owner.followers_total", -1)
    override fun getStreamType() = if (live) StreamType.LIVE_STREAM else StreamType.VIDEO_STREAM
    override fun getAudioStreams() = emptyList<AudioStream>()
    override fun getVideoOnlyStreams() = emptyList<VideoStream>()

    override fun getVideoStreams(): List<VideoStream> = variants.map {
        VideoStream.Builder()
            .setId("dailymotion-${it.name}")
            .setContent(it.url, true)
            .setMediaFormat(MediaFormat.MPEG_4)
            .setDeliveryMethod(DeliveryMethod.HLS)
            .setResolution("${it.name}p")
            .setIsVideoOnly(false)
            .build()
    }

    /** Only used for live streams; the best single quality, as the master playlist is refused. */
    override fun getHlsUrl() = if (live) variants.last().url else ""

    override fun getLength() = if (live) 0L else video.getLong("duration", 0)
    override fun getViewCount() = video.getLong("views_total", -1)
    override fun getLikeCount() = video.getLong("likes_total", -1)
    override fun getAgeLimit() = if (video.getBoolean("explicit")) 18 else NO_AGE_LIMIT
    override fun getTags() = video.getArray("tags").filterIsInstance<String>()

    override fun getDescription() = Description.of(video.getString("description", ""), Description.Type.HTML)

    override fun getUploadDate() = video.getLong("created_time", 0)
        .takeIf { it > 0 }
        ?.let { DateWrapper(Instant.ofEpochSecond(it)) }

    override fun getTextualUploadDate() = uploadDate?.instant?.toString()

    override fun getRelatedItems(): StreamInfoItemsCollector {
        val collector = StreamInfoItemsCollector(serviceId)
        // Related videos are optional: the video still plays when this request fails.
        runCatching {
            DailymotionApi.videos(serviceId, "/video/$id/related").items
                .filterIsInstance<org.schabi.newpipe.extractor.stream.StreamInfoItem>()
        }.getOrDefault(emptyList()).forEach { collector.commit(ReadyItem(it)) }
        return collector
    }

    data class Variant(val name: Int, val url: String)

    companion object {
        private const val MASTER_ATTEMPTS = 3
        private const val LETTERS = "bcdfghjklmnpqrstvwxz"
        private val NAME = Regex("NAME=\"(\\d+)")
        private val RESOLUTION = Regex("RESOLUTION=(\\d+)x(\\d+)")

        /** One entry per quality, lowest first. Extra entries of a quality are spare servers. */
        fun parseMaster(masterUrl: String, playlist: String): List<Variant> {
            val result = sortedMapOf<Int, String>()
            var quality: Int? = null
            for (line in playlist.lineSequence().map { it.trim() }) {
                if (line.startsWith("#EXT-X-STREAM-INF")) {
                    quality = NAME.find(line)?.groupValues?.get(1)?.toInt()
                        ?: RESOLUTION.find(line)?.destructured?.let { (w, h) ->
                            minOf(w.toInt(), h.toInt())
                        }
                } else if (line.isNotEmpty() && !line.startsWith("#")) {
                    quality?.let { result.putIfAbsent(it, URI(masterUrl).resolve(line).toString()) }
                    quality = null
                }
            }
            return result.map { Variant(it.key, it.value) }
        }
    }
}
