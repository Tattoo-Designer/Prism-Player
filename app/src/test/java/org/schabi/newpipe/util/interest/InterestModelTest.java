package org.schabi.newpipe.util.interest;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

public class InterestModelTest {
    private static void watch(final InterestModel model, final int n, final String... tags) {
        model.record("url" + n, "channel", Arrays.asList(tags), 1);
    }

    @Test
    public void newerWatchesCountMore() {
        final InterestModel model = new InterestModel();
        watch(model, 1, "cooking");
        watch(model, 2, "minecraft");
        assertEquals(1.0, model.scores().get("minecraft"), 1e-9);
        assertEquals(0.97, model.scores().get("cooking"), 1e-9);
    }

    @Test
    public void oldTopicsFadeButKeepAFloor() {
        final InterestModel model = new InterestModel();
        watch(model, 0, "cooking");
        for (int i = 1; i <= InterestModel.WINDOW; i++) {
            watch(model, i, "minecraft");
        }
        assertEquals(InterestModel.FLOOR, model.scores().get("cooking"), 1e-9);
        assertEquals(InterestModel.WINDOW, model.window().size());
    }

    @Test
    public void sameVideoCountsOnceWithTheHigherWeight() {
        final InterestModel model = new InterestModel();
        model.record("a", "c", Collections.singletonList("minecraft"), 1);
        model.record("a", "c", Collections.singletonList("minecraft"), 2);
        assertEquals(1, model.window().size());
        assertEquals(2.0, model.scores().get("minecraft"), 1e-9);
        assertEquals(Integer.valueOf(1), model.lifetime().get("minecraft"));
    }

    @Test
    public void tagsAreNormalisedAndFiltered() {
        final List<String> tags = InterestModel.tags("The Best Elden Ring Bosses #diy",
                "more #Recipes here", Collections.singletonList("Games"), "Gaming");
        assertTrue(tags.containsAll(Arrays.asList("diy", "recipe", "elden", "ring", "boss",
                "elden ring", "game", "gaming")));
        assertTrue(!tags.contains("the") && !tags.contains("best"));
        assertEquals("news", InterestModel.normalize("News"));
    }

    @Test
    public void picksMixTopRelatedAndOlder() {
        final InterestModel model = new InterestModel();
        int n = 0;
        for (int i = 0; i < 24; i++) {
            watch(model, n++, "old" + (i % 12));
        }
        for (int i = 0; i < 60; i++) {
            watch(model, n++, "minecraft", "fresh" + (i % 11));
        }
        final List<InterestModel.Pick> picks =
                model.pick(20, Collections.emptySet(), new Random(1));
        assertEquals(20, picks.size());
        assertEquals(10, count(picks, InterestModel.Kind.TOP));
        assertEquals(4, count(picks, InterestModel.Kind.RELATED));
        assertEquals(6, count(picks, InterestModel.Kind.EXPLORE));
        assertTrue(model.related("minecraft").contains("roblox"));
    }

    @Test
    public void rankPrefersInterestsAndSubscriptions() {
        final InterestModel model = new InterestModel();
        watch(model, 1, "minecraft");
        final double liked = model.rank(Collections.singletonList("minecraft"), "x", false, -1);
        final double other = model.rank(Collections.singletonList("golf"), "x", false, -1);
        final double subscribed = model.rank(Collections.singletonList("golf"), "x", true, 2);
        assertTrue(liked > other);
        assertTrue(subscribed > other);
    }

    @Test
    public void freshUploadsRankAboveOldOnes() {
        final InterestModel model = new InterestModel();
        watch(model, 1, "minecraft");
        final List<String> tags = Collections.singletonList("minecraft");
        final double today = model.rank(tags, "x", false, 5);
        final double twoDays = model.rank(tags, "x", false, 48);
        final double fiveDays = model.rank(tags, "x", false, 120);
        final double old = model.rank(tags, "x", false, 24 * 30);
        assertTrue(today > twoDays && twoDays > fiveDays && fiveDays > old);
        assertEquals(2.0, today - old, 1e-9);
    }

    @Test
    public void newChannelOnALikedTopicGetsABonus() {
        final InterestModel model = new InterestModel();
        model.record("a", "known", Collections.singletonList("minecraft"), 1);
        final List<String> tags = Collections.singletonList("minecraft");
        final double known = model.rank(tags, "known", false, -1);
        final double unknown = model.rank(tags, "new", false, -1);
        // The new channel gets +1; the known one gets a third from having been watched once.
        assertEquals(1 - 1.0 / 3, unknown - known, 1e-9);
    }

    @Test
    public void aTopicWatchedAllTheTimeIsCooledDown() {
        final InterestModel model = new InterestModel();
        for (int i = 0; i < 30; i++) {
            watch(model, i, "minecraft");
        }
        watch(model, 99, "cooking");
        final double raw = model.scores().get("minecraft");
        final double cooled = model.cooledScores().get("minecraft");
        assertTrue(cooled < raw / 4);
        assertTrue(model.cooledScores().get("cooking") > 0.5);
    }

    @Test
    public void diversifyKeepsOneTopicToThreeOfTheFirstTen() {
        final List<String> sorted = new java.util.ArrayList<>();
        for (int i = 0; i < 12; i++) {
            sorted.add("a" + i);
        }
        for (int i = 0; i < 12; i++) {
            sorted.add("b" + i);
        }
        for (int i = 0; i < 6; i++) {
            sorted.add("c" + i);
        }
        for (int i = 0; i < 6; i++) {
            sorted.add("d" + i);
        }
        final List<String> varied = InterestModel.diversify(sorted, s -> s.substring(0, 1));
        assertEquals(sorted.size(), varied.size());
        assertTrue(varied.subList(0, 10).stream().filter(s -> s.startsWith("a")).count() <= 3);
        assertTrue(varied.subList(0, 10).stream().filter(s -> s.startsWith("b")).count() <= 3);
        assertEquals("a0", varied.get(0));
        // Nothing is lost and each topic keeps its own order.
        assertTrue(varied.containsAll(sorted));
        assertTrue(varied.indexOf("a1") < varied.indexOf("a2"));
    }

    @Test
    public void diversifyLeavesTopiclessItemsAlone() {
        final List<String> sorted = Arrays.asList("x1", "x2", "x3", "x4", "n1", "n2");
        final List<String> varied = InterestModel.diversify(sorted,
                s -> s.startsWith("x") ? "x" : null);
        assertEquals(Arrays.asList("x1", "x2", "x3", "n1", "n2", "x4"), varied);
    }

    @Test
    public void veryOldVideosAreDroppedUnlessTheyMatchWell() {
        assertTrue(InterestModel.tooOld(24 * 800, 2));
        assertTrue(!InterestModel.tooOld(24 * 800, 6));
        assertTrue(!InterestModel.tooOld(24 * 30, 0));
        assertTrue(!InterestModel.tooOld(-1, 0));
    }

    @Test
    public void relatedTopicsShareAGroup() {
        assertEquals(InterestModel.topicKey("roblox"), InterestModel.topicKey("minecraft"));
        assertEquals("golf", InterestModel.topicKey("golf"));
    }

    private static long count(
final List<InterestModel.Pick> picks,
                              final InterestModel.Kind kind) {
        return picks.stream().filter(p -> p.kind == kind).count();
    }

    private InterestModel busyModel() {
        final InterestModel model = new InterestModel();
        int n = 0;
        for (int i = 0; i < 24; i++) {
            watch(model, n++, "old" + (i % 12));
        }
        for (int i = 0; i < 60; i++) {
            watch(model, n++, "minecraft", "fresh" + (i % 11));
        }
        return model;
    }

    @Test
    public void noveltyPresetsChangeTheShareFromOutsideUsualTopics() {
        final InterestModel low = busyModel();
        low.configure(Collections.emptyMap(), Collections.emptyList(), Collections.emptyList(),
                InterestModel.Novelty.LOW);
        final List<InterestModel.Pick> lowPicks =
                low.pick(20, Collections.emptySet(), new Random(1));
        assertEquals(12, count(lowPicks, InterestModel.Kind.TOP));
        assertEquals(4, count(lowPicks, InterestModel.Kind.RELATED));
        assertEquals(4, count(lowPicks, InterestModel.Kind.EXPLORE));

        final InterestModel high = busyModel();
        high.configure(Collections.emptyMap(), Collections.emptyList(), Collections.emptyList(),
                InterestModel.Novelty.HIGH);
        final List<InterestModel.Pick> highPicks =
                high.pick(20, Collections.emptySet(), new Random(1));
        assertEquals(20, highPicks.size());
        assertEquals(9, count(highPicks, InterestModel.Kind.EXPLORE));
        // Fewer from the top than at Medium (10) and Low (12).
        assertTrue(count(highPicks, InterestModel.Kind.TOP) <= 7);
    }

    @Test
    public void highNoveltyPaysMoreForANewChannelOnALikedTopic() {
        final InterestModel medium = busyModel();
        final InterestModel high = busyModel();
        high.configure(Collections.emptyMap(), Collections.emptyList(), Collections.emptyList(),
                InterestModel.Novelty.HIGH);
        final List<String> tags = Collections.singletonList("minecraft");
        final double gain = high.rank(tags, "https://new", false, -1)
                - medium.rank(tags, "https://new", false, -1);
        assertEquals(0.75, gain, 1e-9);
    }

    @Test
    public void moreAndLessScaleATopic() {
        final InterestModel plain = busyModel();
        final InterestModel tuned = busyModel();
        tuned.configure(Collections.singletonMap("minecraft", 2.0), Collections.emptyList(),
                Collections.emptyList(), InterestModel.Novelty.MEDIUM);
        assertEquals(2 * plain.scores().get("minecraft"), tuned.scores().get("minecraft"),
                1e-9);
        final InterestModel less = busyModel();
        less.configure(Collections.singletonMap("minecraft", InterestModel.Level.LESS.factor),
                Collections.emptyList(), Collections.emptyList(), InterestModel.Novelty.MEDIUM);
        assertEquals(0.4 * plain.scores().get("minecraft"), less.scores().get("minecraft"),
                1e-9);
    }

    @Test
    public void aMutedTopicHasNoScoreAndIsNeverPicked() {
        final InterestModel model = busyModel();
        model.configure(Collections.emptyMap(), Collections.emptyList(),
                Collections.singletonList("minecraft"), InterestModel.Novelty.MEDIUM);
        assertTrue(!model.scores().containsKey("minecraft"));
        for (int seed = 0; seed < 20; seed++) {
            for (final InterestModel.Pick pick
                    : model.pick(12, Collections.emptySet(), new Random(seed))) {
                assertTrue(!"minecraft".equals(pick.tag));
            }
        }
    }

    @Test
    public void aTopicAddedByHandCountsWithoutAnyHistory() {
        final InterestModel model = new InterestModel();
        assertTrue(model.scores().isEmpty());
        model.configure(Collections.emptyMap(), java.util.Arrays.asList("woodworking", "lathe"),
                Collections.emptyList(), InterestModel.Novelty.MEDIUM);
        assertTrue(model.scores().get("woodworking") > 0);
        assertTrue(model.scores().get("lathe") > 0);
        assertTrue(model.rank(Collections.singletonList("woodworking"), "c", false, -1)
                > model.rank(Collections.singletonList("other"), "c", false, -1));
    }
}
