/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.dailymotion

import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItemExtractor

/** Hands an already built item back to a collector. */
internal class ReadyItem(private val item: StreamInfoItem) : StreamInfoItemExtractor {
    override fun getName(): String = item.name
    override fun getUrl(): String = item.url
    override fun getThumbnails() = item.thumbnails
    override fun getStreamType() = item.streamType
    override fun isAd() = false
    override fun getDuration() = item.duration
    override fun getViewCount() = item.viewCount
    override fun getUploaderName(): String? = item.uploaderName
    override fun getUploaderUrl(): String? = item.uploaderUrl
    override fun getUploaderAvatars() = item.uploaderAvatars
    override fun isUploaderVerified() = item.isUploaderVerified
    override fun getTextualUploadDate() = item.textualUploadDate
    override fun getUploadDate() = item.uploadDate
}
