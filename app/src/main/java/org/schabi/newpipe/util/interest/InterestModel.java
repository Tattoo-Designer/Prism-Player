package org.schabi.newpipe.util.interest;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the user likes, worked out from the last {@link #WINDOW} watched videos. Newer watches
 * count more ({@code weight * DECAY^age}, age counted in watches, not in time) and a topic that
 * was ever watched keeps a small floor, so it can still come up. Plain Java, no Android.
 */
public final class InterestModel {
    public static final int WINDOW = 100;
    public static final double DECAY = 0.97;
    public static final double FLOOR = 0.05;
    public static final int MAX_TAGS = 300;
    /** How many of the latest watches count as "recent" for the cool-down. */
    public static final int RECENT = 30;
    public static final double COOL = 0.15;
    public static final double RELATED_SHARE = 0.20;
    public static final double EXPLORE_SHARE = 0.30;
    /** Older than about two years: dropped unless the video is a very good match. */
    public static final long STALE_HOURS = 24L * 365 * 2;
    public static final double STALE_KEEP_SCORE = 5;
    private static final int MAX_TAGS_PER_VIDEO = 24;

    /** How much a topic should count for the user. */
    public enum Level {
        MORE(2.0), NORMAL(1.0), LESS(0.4), MUTE(0.0);

        public final double factor;

        Level(final double factor) {
            this.factor = factor;
        }
    }

    /** "Something new": how much of Home comes from outside the usual topics. */
    public enum Novelty {
        LOW(0.20, 0.20, 0.5), MEDIUM(RELATED_SHARE, EXPLORE_SHARE, 1.0),
        HIGH(0.25, 0.45, 1.75);

        public final double related;
        public final double explore;
        /** Bonus for a channel you have not watched on a topic you like. */
        public final double newChannelBonus;

        Novelty(final double related, final double explore, final double newChannelBonus) {
            this.related = related;
            this.explore = explore;
            this.newChannelBonus = newChannelBonus;
        }
    }

    private static final Set<String> STOP_WORDS = set("the and for with this that from your you are"
            + " was how what why when who all not but can will have has new full official video"
            + " episode part best top short shorts youtube subscribe watch like just more here"
            + " about after before into over they them their than then there these those some"
            + " only most every make made first live stream ever day time one two get got our out"
            + " his her him she its now way use see say did does been were being also much many"
            + " very well even back off too any own why people blog http https www com its let"
            + " going really thing things don can't won didn isn please follow channel link check"
            + " amp feat vs of to in on is it at by an or be as we my me so do if up no he");

    // Words that end in "s" but are not plurals.
    private static final Set<String> KEEP_S = set("news physics mathematics chess gymnastics"
            + " fitness tennis series species analysis bus gas plus yes this his its is paris"
            + " texas christmas politics electronics robotics athletics diabetes");

    /** Topics that belong together; one line per cluster. */
    private static final String[] CLUSTERS = {
        "minecraft roblox terraria fortnite gaming",
        "fortnite valorant apex warzone overwatch gaming",
        "pokemon nintendo zelda mario switch",
        "playstation xbox console gaming",
        "elden souls rpg skyrim witcher",
        "speedrun retro emulation emulator arcade",
        "simulator racing f1 forza motorsport",
        "strategy civilization starcraft chess",
        "anime manga cosplay japan",
        "music song remix cover album",
        "hiphop rap beat producer",
        "rock metal guitar band drum",
        "piano classical orchestra violin",
        "edm techno house dj synth",
        "lofi chill ambient study sleep",
        "tech gadget review unboxing smartphone",
        "android iphone apple samsung pixel",
        "pc gpu cpu hardware build",
        "programming coding software developer linux",
        "ai robot robotics machine",
        "electronics arduino raspberry soldering",
        "car engine restoration motorcycle drive",
        "news politics world economy election",
        "finance investing stock money business",
        "cooking recipe food kitchen chef",
        "baking bread cake dessert",
        "bbq grill smoker meat",
        "coffee tea cocktail drink",
        "fitness workout gym bodybuilding muscle",
        "running marathon cycling triathlon",
        "yoga meditation stretching health",
        "science physics chemistry biology experiment",
        "space nasa rocket astronomy spacex",
        "history war ancient archaeology documentary",
        "math engineering invention education",
        "nature animal wildlife ocean",
        "diy woodworking craft handmade project",
        "home renovation garden house decor",
        "art drawing painting design animation",
        "tattoo piercing ink illustration",
        "photography camera filmmaking editing drone",
        "sports football nfl highlight",
        "basketball nba dunk",
        "soccer fifa league goal",
        "boxing mma ufc wrestling",
        "skateboarding snowboard surfing bmx",
        "comedy funny meme prank sketch",
        "movie film trailer marvel cinema",
        "podcast interview talk",
        "travel city adventure camping hiking",
        "fashion makeup beauty style",
    };

    private static final Map<String, Set<String>> RELATED = buildRelated();
    private static final Set<String> SHORT_TERMS = shortTerms();
    private static final Pattern HASHTAG = Pattern.compile("#([\\p{L}\\p{N}_]{3,30})");
    private static final Pattern NOT_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");

    /** One watched video as the model remembers it. */
    public static final class Watch {
        public final String url;
        public final String channel;
        public final List<String> tags;
        public final double weight;

        public Watch(final String url, final String channel, final List<String> tags,
                     final double weight) {
            this.url = url;
            this.channel = channel;
            this.tags = tags;
            this.weight = weight;
        }
    }

    /** Oldest first. */
    private final List<Watch> window = new ArrayList<>();
    /** Every remembered tag and in how many videos it showed up. */
    private final Map<String, Integer> lifetime = new LinkedHashMap<>();

    // What the user set by hand: topic factors, topics added on purpose, muted topics.
    private final Map<String, Double> factors = new HashMap<>();
    private final Set<String> addedWords = new HashSet<>();
    private final Set<String> mutedTags = new HashSet<>();
    private Novelty novelty = Novelty.MEDIUM;

    private Map<String, Double> cachedScores;
    private Map<String, Double> cachedCooled;

    /**
     * The user's own settings. { factors} multiplies a topic's score (More / Less),
     * { added} are the words of topics added by hand (they count as liked even with no
     * history) and { muted} topics have no score at all.
     */
    public void configure(final Map<String, Double> factors, final Collection<String> added,
                          final Collection<String> muted, final Novelty novelty) {
        this.factors.clear();
        this.factors.putAll(factors);
        addedWords.clear();
        addedWords.addAll(added);
        mutedTags.clear();
        mutedTags.addAll(muted);
        this.novelty = novelty == null ? Novelty.MEDIUM : novelty;
        cachedScores = null;
        cachedCooled = null;
    }

    public Novelty novelty() {
        return novelty;
    }

    public List<Watch> window() {
        return new ArrayList<>(window);
    }

    public Map<String, Integer> lifetime() {
        return new LinkedHashMap<>(lifetime);
    }

    /** Puts saved state back. */
    public void restore(final List<Watch> watches, final Map<String, Integer> tags) {
        window.clear();
        window.addAll(watches);
        lifetime.clear();
        lifetime.putAll(tags);
        cachedScores = null;
        cachedCooled = null;
    }

    public void clear() {
        window.clear();
        lifetime.clear();
        cachedScores = null;
        cachedCooled = null;
    }

    public boolean contains(final String url) {
        return window.stream().anyMatch(w -> w.url.equals(url));
    }

    /**
     * Records a watch. A video that is already in the window moves to the newest place and keeps
     * the higher of the two weights, so progress updates never count it twice.
     */
    public void record(final String url, final String channel, final Collection<String> tags,
                       final double weight) {
        final Set<String> merged = new LinkedHashSet<>(tags);
        double best = weight;
        boolean known = false;
        for (int i = window.size() - 1; i >= 0; i--) {
            final Watch old = window.get(i);
            if (old.url.equals(url)) {
                for (final String tag : merged) {
                    if (!old.tags.contains(tag)) {
                        lifetime.merge(tag, 1, Integer::sum);
                    }
                }
                merged.addAll(old.tags);
                best = Math.max(best, old.weight);
                window.remove(i);
                known = true;
            }
        }
        window.add(new Watch(url, channel, new ArrayList<>(merged), best));
        while (window.size() > WINDOW) {
            window.remove(0);
        }
        if (!known) {
            for (final String tag : merged) {
                lifetime.merge(tag, 1, Integer::sum);
            }
        }
        cachedScores = null;
        cachedCooled = null;
        prune();
    }

    /** Every remembered tag with its current score; never below {@link #FLOOR}. */
    public Map<String, Double> scores() {
        if (cachedScores == null) {
            final Map<String, Double> result = new HashMap<>();
            for (int age = 0; age < window.size(); age++) {
                final Watch watch = window.get(window.size() - 1 - age);
                final double value = watch.weight * Math.pow(DECAY, age);
                for (final String tag : watch.tags) {
                    result.merge(tag, value, Double::sum);
                }
            }
            for (final String tag : lifetime.keySet()) {
                result.merge(tag, FLOOR, Math::max);
            }
            if (!addedWords.isEmpty()) {
                // A topic added by hand counts as a solid interest from the start.
                double top = 1;
                for (final double value : result.values()) {
                    top = Math.max(top, value);
                }
                for (final String word : addedWords) {
                    result.merge(word, 0.6 * top, Math::max);
                }
            }
            for (final Map.Entry<String, Double> e : factors.entrySet()) {
                result.computeIfPresent(e.getKey(), (k, v) -> v * e.getValue());
            }
            result.keySet().removeAll(mutedTags);
            cachedScores = result;
        }
        return cachedScores;
    }

    /**
     * Scores divided by 1 + COOL * (times the topic showed up in the last RECENT watches), so
     * the topic you keep watching stops crowding out everything else.
     */
    public Map<String, Double> cooledScores() {
        if (cachedCooled == null) {
            final Map<String, Integer> recent = new HashMap<>();
            for (int i = Math.max(0, window.size() - RECENT); i < window.size(); i++) {
                for (final String tag : new HashSet<>(window.get(i).tags)) {
                    recent.merge(tag, 1, Integer::sum);
                }
            }
            final Map<String, Double> result = new HashMap<>();
            for (final Map.Entry<String, Double> e : scores().entrySet()) {
                result.put(e.getKey(),
                        e.getValue() / (1 + COOL * recent.getOrDefault(e.getKey(), 0)));
            }
            cachedCooled = result;
        }
        return cachedCooled;
    }

    /** Topic group of a tag: its cluster when it has one, otherwise the tag itself. */
    public static String topicKey(final String tag) {
        for (int i = 0; i < CLUSTERS.length; i++) {
            for (final String word : CLUSTERS[i].split(" ")) {
                if (normalize(word).equals(tag)) {
                    return "#" + i;
                }
            }
        }
        return tag;
    }

    /** The topic group a video mostly belongs to, or null when none of its tags is known. */
    public String mainTopic(final Collection<String> tags) {
        final Map<String, Double> scores = scores();
        String best = null;
        double bestScore = 0;
        for (final String tag : tags) {
            final double value = scores.getOrDefault(tag, 0.0);
            if (value > bestScore) {
                best = tag;
                bestScore = value;
            }
        }
        return best == null ? null : topicKey(best);
    }

    /**
     * Reorders a list that is already sorted best first so that no topic takes more than 3 of
     * the first 10 places, nor more than about 30% of the first n places for any n. Items
     * without a topic are never held back. Nothing is dropped; what does not fit yet waits.
     */
    public static <T> List<T> diversify(final List<T> sorted,
                                        final java.util.function.Function<T, String> topic) {
        final List<T> left = new ArrayList<>(sorted);
        final List<T> result = new ArrayList<>(sorted.size());
        final Map<String, Integer> used = new HashMap<>();
        while (!left.isEmpty()) {
            final int allowed = Math.max(3, (int) Math.ceil(0.3 * (result.size() + 1)));
            int chosen = 0;
            for (int i = 0; i < left.size(); i++) {
                final String key = topic.apply(left.get(i));
                if (key == null || used.getOrDefault(key, 0) < allowed) {
                    chosen = i;
                    break;
                }
            }
            final T item = left.remove(chosen);
            final String key = topic.apply(item);
            if (key != null) {
                used.merge(key, 1, Integer::sum);
            }
            result.add(item);
        }
        return result;
    }

    /** True for a video too old to suggest, unless it matches very well. */
    public static boolean tooOld(final long ageHours, final double score) {
        return ageHours > STALE_HOURS && score < STALE_KEEP_SCORE;
    }

    /** Tags by score, best first. */
    public List<String> topTags(final int count) {
        final Map<String, Double> scores = scores();
        final List<String> tags = new ArrayList<>(scores.keySet());
        tags.sort(Comparator.<String>comparingDouble(scores::get).reversed()
                .thenComparing(Comparator.naturalOrder()));
        return new ArrayList<>(tags.subList(0, Math.min(count, tags.size())));
    }

    /** Decayed amount of watching per channel. */
    public double channelScore(final String channel) {
        double sum = 0;
        for (int age = 0; channel != null && age < window.size(); age++) {
            final Watch watch = window.get(window.size() - 1 - age);
            if (channel.equals(watch.channel)) {
                sum += watch.weight * Math.pow(DECAY, age);
            }
        }
        return sum;
    }

    /** Topics next to this one: from the built-in clusters and from what was watched together. */
    public Set<String> related(final String tag) {
        final Set<String> result = new LinkedHashSet<>(
                RELATED.getOrDefault(tag, java.util.Collections.emptySet()));
        final Map<String, Integer> together = new HashMap<>();
        for (final Watch watch : window) {
            if (watch.tags.contains(tag)) {
                for (final String other : watch.tags) {
                    together.merge(other, 1, Integer::sum);
                }
            }
        }
        together.entrySet().stream().filter(e -> e.getValue() >= 2)
                .sorted((a, b) -> b.getValue() - a.getValue()).limit(5)
                .forEach(e -> result.add(e.getKey()));
        result.remove(tag);
        return result;
    }

    /** Where a topic pick came from. */
    public enum Kind { TOP, RELATED, EXPLORE, ADDED }

    /** A topic chosen for suggestions. */
    public static final class Pick {
        public final String tag;
        public final Kind kind;

        public Pick(final String tag, final Kind kind) {
            this.tag = tag;
            this.kind = kind;
        }
    }

    /**
     * Chooses topics to look for: about half of them from the top interests (weighted by a cooled-down score,
     * so a topic watched all the time cannot take every slot), 20% related to those, and 30%
     * from older interests.
     *
     * @param count   how many topics are wanted
     * @param blocked topics the user pushed away
     * @param random  source of chance
     * @return up to {@code count} different topics
     */
    public List<Pick> pick(final int count, final Set<String> blockedByCaller,
                           final Random random) {
        final Set<String> blocked = new HashSet<>(blockedByCaller);
        blocked.addAll(mutedTags);
        final Map<String, Double> scores = cooledScores();
        final List<String> ranked = topTags(scores.size());
        ranked.removeAll(blocked);
        // One-off words are mostly noise; use them only while there is little else.
        final List<String> solid = new ArrayList<>();
        for (final String tag : ranked) {
            if (lifetime.getOrDefault(tag, 0) >= 2 || RELATED.containsKey(tag)) {
                solid.add(tag);
            }
        }
        final List<String> usable = solid.size() >= count ? solid : ranked;
        final int relatedCount = (int) Math.round(count * novelty.related);
        final int exploreCount = (int) Math.round(count * novelty.explore);
        final List<String> top = usable.subList(0, Math.min(
                Math.max(12, count - relatedCount - exploreCount), usable.size()));

        final Map<String, Double> topWeights = new LinkedHashMap<>();
        for (final String tag : top) {
            topWeights.put(tag, scores.get(tag));
        }
        final Map<String, Double> relatedWeights = new LinkedHashMap<>();
        for (final String tag : top.subList(0, Math.min(6, top.size()))) {
            for (final String other : related(tag)) {
                if (!top.contains(other) && !blocked.contains(other)) {
                    relatedWeights.merge(other, scores.get(tag), Double::sum);
                }
            }
        }
        final Map<String, Double> exploreWeights = new LinkedHashMap<>();
        for (final String tag : usable.subList(top.size(), usable.size())) {
            exploreWeights.put(tag, (double) lifetime.getOrDefault(tag, 1));
        }

        final List<Pick> picks = new ArrayList<>();
        final Set<String> taken = new HashSet<>();
        sample(topWeights, count - relatedCount - exploreCount, Kind.TOP, taken, picks, random);
        sample(relatedWeights, relatedCount, Kind.RELATED, taken, picks, random);
        sample(exploreWeights, exploreCount, Kind.EXPLORE, taken, picks, random);
        sample(topWeights, count - picks.size(), Kind.TOP, taken, picks, random);
        return picks;
    }

    private static void sample(final Map<String, Double> weights, final int count,
                               final Kind kind, final Set<String> taken, final List<Pick> out,
                               final Random random) {
        final Map<String, Double> left = new LinkedHashMap<>(weights);
        left.keySet().removeAll(taken);
        for (int n = 0; n < count && !left.isEmpty(); n++) {
            double total = 0;
            for (final double w : left.values()) {
                total += w;
            }
            double at = random.nextDouble() * total;
            String chosen = null;
            for (final Map.Entry<String, Double> e : left.entrySet()) {
                chosen = e.getKey();
                at -= e.getValue();
                if (at <= 0) {
                    break;
                }
            }
            left.remove(chosen);
            taken.add(chosen);
            out.add(new Pick(chosen, kind));
        }
    }

    /**
     * Ranking score of a suggestion: interest in its topics (cooled down for topics watched a lot
     * lately), plus bonuses for subscribed and often-watched channels, new channels on a liked
     * topic, and fresh uploads.
     *
     * @param ageHours hours since upload, negative when unknown
     */
    public double rank(final Collection<String> tags, final String channel,
                       final boolean subscribed, final long ageHours) {
        final Map<String, Double> scores = cooledScores();
        double max = 1;
        for (final double value : scores.values()) {
            max = Math.max(max, value);
        }
        double interest = 0;
        for (final String tag : tags) {
            interest += scores.getOrDefault(tag, 0.0) / max;
        }
        double result = 2 * Math.min(interest, 2);
        if (subscribed) {
            result += 1.5;
        }
        final double channelWatching = channelScore(channel);
        result += Math.min(channelWatching / 3, 1);
        // A channel you have not watched yet, on a topic you like, is worth discovering.
        if (!subscribed && channelWatching == 0 && interest > 0.15) {
            result += novelty.newChannelBonus;
        }
        if (ageHours >= 0) {
            if (ageHours < 24) {
                result += 2;
            } else if (ageHours < 72) {
                result += 1.25;
            } else if (ageHours < 168) {
                result += 0.75;
            }
        }
        return result;
    }

    private void prune() {
        if (lifetime.size() <= MAX_TAGS) {
            return;
        }
        final Map<String, Double> scores = scores();
        final List<String> tags = new ArrayList<>(lifetime.keySet());
        // Weakest first: lowest score, then seen in the fewest videos, then the oldest.
        tags.sort(Comparator.<String>comparingDouble(scores::get)
                .thenComparingInt(lifetime::get));
        final Set<String> gone = new HashSet<>(tags.subList(0, tags.size() - MAX_TAGS));
        lifetime.keySet().removeAll(gone);
        for (int i = 0; i < window.size(); i++) {
            final Watch w = window.get(i);
            final List<String> kept = new ArrayList<>(w.tags);
            if (kept.removeAll(gone)) {
                window.set(i, new Watch(w.url, w.channel, kept, w.weight));
            }
        }
        cachedScores = null;
        cachedCooled = null;
    }

    // region Tags

    /** Lower case, with simple plurals merged. */
    public static String normalize(final String word) {
        final String w = word.toLowerCase(Locale.ROOT).trim();
        if (w.length() > 4 && (w.endsWith("sses") || w.endsWith("xes") || w.endsWith("ches")
                || w.endsWith("shes"))) {
            return w.substring(0, w.length() - 2);
        }
        if (w.length() > 3 && w.endsWith("s") && !w.endsWith("ss") && !w.endsWith("us")
                && !w.endsWith("is") && !KEEP_S.contains(w)) {
            return w.substring(0, w.length() - 1);
        }
        return w;
    }

    private static String usable(final String raw) {
        final String lower = raw.toLowerCase(Locale.ROOT);
        if (STOP_WORDS.contains(lower)) {
            return null;
        }
        final String word = normalize(lower);
        if (STOP_WORDS.contains(word) || word.length() > 30
                || word.chars().allMatch(Character::isDigit)
                || word.length() < 4 && !SHORT_TERMS.contains(word)) {
            return null;
        }
        return word;
    }

    /** The single words of a title that say something about its topic. */
    public static Set<String> words(final String title) {
        final Set<String> result = new LinkedHashSet<>();
        if (title != null) {
            for (final String raw : NOT_WORD.split(title)) {
                final String word = usable(raw);
                if (word != null) {
                    result.add(word);
                }
            }
        }
        return result;
    }

    /** Two capitalised words in a row, usually a name such as "elden ring". */
    private static List<String> names(final String title) {
        final List<String> result = new ArrayList<>();
        if (title == null) {
            return result;
        }
        final String[] parts = title.split(" +");
        for (int i = 0; i + 1 < parts.length && result.size() < 3; i++) {
            if (isName(parts[i]) && isName(parts[i + 1])) {
                result.add((parts[i] + " " + parts[i + 1]).toLowerCase(Locale.ROOT));
                i++;
            }
        }
        return result;
    }

    private static boolean isName(final String part) {
        // Mixed case only: titles written in capitals would make every pair a "name".
        return part.length() > 2 && Character.isUpperCase(part.charAt(0))
                && part.chars().allMatch(Character::isLetter)
                && part.chars().anyMatch(Character::isLowerCase)
                && usable(part) != null;
    }

    /**
     * The tags of a video: title words and names, hashtags of title and description, the tags
     * the uploader set and the category.
     */
    public static List<String> tags(final String title, final String description,
                                    final Collection<String> uploaderTags,
                                    final String category) {
        final Set<String> result = new LinkedHashSet<>();
        addHashtags(result, title);
        addHashtags(result, description);
        result.addAll(words(title));
        result.addAll(names(title));
        if (category != null) {
            result.addAll(words(category));
        }
        if (uploaderTags != null) {
            for (final String tag : uploaderTags) {
                if (result.size() >= MAX_TAGS_PER_VIDEO) {
                    break;
                }
                if (tag != null && tag.trim().indexOf(' ') < 0) {
                    final String word = usable(tag.trim());
                    if (word != null) {
                        result.add(word);
                    }
                } else if (tag != null && tag.trim().split(" +").length == 2) {
                    result.add(tag.trim().toLowerCase(Locale.ROOT));
                }
            }
        }
        final List<String> list = new ArrayList<>(result);
        return new ArrayList<>(list.subList(0, Math.min(MAX_TAGS_PER_VIDEO, list.size())));
    }

    private static void addHashtags(final Set<String> into, final String text) {
        if (text == null) {
            return;
        }
        final Matcher matcher = HASHTAG.matcher(text);
        for (int n = 0; n < 8 && matcher.find(); n++) {
            final String word = usable(matcher.group(1));
            if (word != null) {
                into.add(word);
            }
        }
    }

    // endregion

    private static Set<String> set(final String words) {
        return new HashSet<>(java.util.Arrays.asList(words.split(" +")));
    }

    private static Map<String, Set<String>> buildRelated() {
        final Map<String, Set<String>> result = new HashMap<>();
        for (final String cluster : CLUSTERS) {
            final String[] words = cluster.split(" ");
            for (final String word : words) {
                final Set<String> others = result.computeIfAbsent(normalize(word),
                        k -> new LinkedHashSet<>());
                for (final String other : words) {
                    if (!other.equals(word)) {
                        others.add(normalize(other));
                    }
                }
            }
        }
        return result;
    }

    private static Set<String> shortTerms() {
        final Set<String> result = new HashSet<>();
        for (final String word : RELATED.keySet()) {
            if (word.length() < 4) {
                result.add(word);
            }
        }
        return result;
    }
}
