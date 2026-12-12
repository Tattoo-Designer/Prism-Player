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
        assertEquals(13, count(picks, InterestModel.Kind.TOP));
        assertEquals(3, count(picks, InterestModel.Kind.RELATED));
        assertEquals(4, count(picks, InterestModel.Kind.EXPLORE));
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

    private static long count(final List<InterestModel.Pick> picks,
                              final InterestModel.Kind kind) {
        return picks.stream().filter(p -> p.kind == kind).count();
    }
}
