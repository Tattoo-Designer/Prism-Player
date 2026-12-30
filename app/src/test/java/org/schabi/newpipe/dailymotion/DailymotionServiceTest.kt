package org.schabi.newpipe.dailymotion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DailymotionServiceTest {
    @Test
    fun readsVideoIdsFromTheLinkForms() {
        listOf(
            "https://www.dailymotion.com/video/x7tgad0",
            "https://dailymotion.com/video/x7tgad0_some-title",
            "https://www.dailymotion.com/embed/video/x7tgad0",
            "https://geo.dailymotion.com/player.html?video=x7tgad0",
            "https://dai.ly/x7tgad0"
        ).forEach { assertEquals(it, "x7tgad0", DailymotionService.videoId(it)) }
        assertNull(DailymotionService.videoId("https://example.com/video/x7tgad0"))
    }

    @Test
    fun tellsChannelsFromOtherPages() {
        assertEquals("BFMTV", DailymotionService.channelName("https://www.dailymotion.com/BFMTV"))
        assertNull(DailymotionService.channelName("https://www.dailymotion.com/trending"))
        assertNull(DailymotionService.channelName("https://www.dailymotion.com/video/x7tgad0"))
    }

    @Test
    fun keepsOnePlaylistPerQualityLowestFirst() {
        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=836000,RESOLUTION=848x480,NAME="480"
            https://a.example/480.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=460000,RESOLUTION=512x288,NAME="380"
            https://a.example/380.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=836000,RESOLUTION=848x480,NAME="480"
            https://spare.example/480.m3u8
        """.trimIndent()
        val variants = DailymotionStreamExtractor.parseMaster("https://a.example/m.m3u8", master)
        assertEquals(listOf(380, 480), variants.map { it.name })
        assertEquals("https://a.example/480.m3u8", variants.last().url)
    }
}
