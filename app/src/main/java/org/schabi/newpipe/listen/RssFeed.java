package org.schabi.newpipe.listen;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * A podcast or audiobook feed: a title, a cover and a list of playable episodes or chapters.
 */
public final class RssFeed {
    /** One playable item of a feed. */
    public static final class Episode {
        public final String title;
        public final String audioUrl;
        public final long durationSeconds;

        public Episode(final String title, final String audioUrl, final long durationSeconds) {
            this.title = title;
            this.audioUrl = audioUrl;
            this.durationSeconds = durationSeconds;
        }
    }

    private static final int MAX_BYTES = 8 * 1024 * 1024;

    public final String title;
    public final String imageUrl;
    public final String author;
    public final List<Episode> episodes;

    public RssFeed(final String title, final String imageUrl, final String author,
                   final List<Episode> episodes) {
        this.title = title;
        this.imageUrl = imageUrl;
        this.author = author;
        this.episodes = episodes;
    }

    /**
     * Reads an RSS 2.0 feed with audio enclosures.
     *
     * @param in the feed XML
     * @return the parsed feed; episodes without an audio link are skipped
     * @throws Exception when the XML cannot be read
     */
    public static RssFeed parse(final InputStream in) throws Exception {
        // Feeds come from the internet. A DOCTYPE is the way to smuggle in external entities, and
        // no real podcast feed needs one, so any feed that has one is refused. This check works
        // on Android too, whose XML parser does not support the usual security switches.
        final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        final byte[] chunk = new byte[8192];
        int read;
        while ((read = in.read(chunk)) != -1) {
            buffer.write(chunk, 0, read);
            if (buffer.size() > MAX_BYTES) {
                throw new IOException("Feed is too large");
            }
        }
        final byte[] bytes = buffer.toByteArray();
        final String text = new String(bytes, StandardCharsets.UTF_8);
        if (text.contains("<!DOCTYPE") || text.contains("<!ENTITY")) {
            throw new IOException("Feeds with a DOCTYPE are not accepted");
        }
        final Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new ByteArrayInputStream(bytes));
        final Node channelNode = doc.getElementsByTagName("channel").item(0);
        if (!(channelNode instanceof Element)) {
            throw new IOException("Not a podcast feed");
        }
        final Element channel = (Element) channelNode;
        final String title = childText(channel, "title");
        String image = null;
        final NodeList images = channel.getElementsByTagName("itunes:image");
        if (images.getLength() > 0) {
            image = ((Element) images.item(0)).getAttribute("href");
        }
        if (image == null || image.isEmpty()) {
            final NodeList plain = channel.getElementsByTagName("image");
            if (plain.getLength() > 0) {
                image = childText((Element) plain.item(0), "url");
            }
        }
        final List<Episode> episodes = new ArrayList<>();
        final NodeList items = channel.getElementsByTagName("item");
        for (int i = 0; i < items.getLength(); i++) {
            final Element item = (Element) items.item(i);
            final NodeList enclosures = item.getElementsByTagName("enclosure");
            if (enclosures.getLength() == 0) {
                continue;
            }
            final String url = ((Element) enclosures.item(0)).getAttribute("url");
            if (url == null || url.isEmpty()) {
                continue;
            }
            episodes.add(new Episode(childText(item, "title"), url,
                    parseDuration(childText(item, "itunes:duration"))));
        }
        String author = childText(channel, "itunes:author");
        if (author.isEmpty()) {
            author = childText(channel, "managingEditor");
        }
        return new RssFeed(title, image, author, episodes);
    }

    private static String childText(final Element parent, final String tag) {
        final NodeList list = parent.getElementsByTagName(tag);
        for (int i = 0; i < list.getLength(); i++) {
            final Node node = list.item(i);
            if (node.getParentNode() == parent) {
                return node.getTextContent().trim();
            }
        }
        return "";
    }

    /**
     * Reads "1:02:03", "12:30" or plain seconds.
     *
     * @param text the duration text
     * @return seconds, or 0 when it cannot be read
     */
    static long parseDuration(final String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        try {
            long total = 0;
            for (final String part : text.split(":")) {
                total = total * 60 + Long.parseLong(part.trim());
            }
            return total;
        } catch (final NumberFormatException e) {
            return 0;
        }
    }
}
