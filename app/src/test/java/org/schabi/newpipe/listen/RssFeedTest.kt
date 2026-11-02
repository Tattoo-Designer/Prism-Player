package org.schabi.newpipe.listen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RssFeedTest {
    private val xml = """<?xml version="1.0"?>
        <rss xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd" version="2.0"><channel>
          <title>Show</title><itunes:image href="https://x/y.jpg"/>
          <item><title>One</title><enclosure url="https://x/1.mp3" type="audio/mpeg"/>
            <itunes:duration>1:02:03</itunes:duration></item>
          <item><title>No audio</title></item>
          <item><title>Two</title><enclosure url="https://x/2.mp3"/><itunes:duration>90</itunes:duration></item>
        </channel></rss>"""

    @Test
    fun readsTitleCoverAndEpisodes() {
        val feed = RssFeed.parse(xml.byteInputStream())
        assertEquals("Show", feed.title)
        assertEquals("https://x/y.jpg", feed.imageUrl)
        assertEquals(2, feed.episodes.size)
        assertEquals("One", feed.episodes[0].title)
        assertEquals(3723L, feed.episodes[0].durationSeconds)
        assertEquals(90L, feed.episodes[1].durationSeconds)
    }

    @Test
    fun rejectsDoctypeToBlockExternalEntities() {
        val evil = """<?xml version="1.0"?><!DOCTYPE a [<!ENTITY x SYSTEM "file:///etc/passwd">]><rss><channel><title>&x;</title></channel></rss>"""
        var failed = false
        try {
            RssFeed.parse(evil.byteInputStream())
        } catch (e: Exception) {
            failed = true
        }
        assertTrue(failed)
    }
}
