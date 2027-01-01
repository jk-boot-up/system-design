package com.jkbootup.search.core.corpus;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Invents a small web: sites about a topic, pages with sentences, and links between them. The same seed gives the same web on every machine, so tests,
 * documents and measurements talk about the same pages.
 *
 * <p>It has the features of the real web that make search hard: a few words are in nearly every page and most words in very few; a few pages get most of the links;
 * some sites repeat their keywords to cheat; and some pages are copies of others.
 */
public final class CorpusGenerator {
    public static final long SEED = 20_270_101L;

    public record Page(String url, String title, String body, long crawledAt, List<String> links) { }

    /** Each line: the topic, then its nouns. */
    private static final String[] TOPICS = {
        "lantern wick glass flame oil brass handle shade glow wax globe burner reflector",
        "harbour pier crane tide anchor mooring ferry buoy breakwater quay tugboat signal",
        "beehive honey queen comb swarm frame smoker nectar drone pollen brood clover",
        "telescope mirror lens orbit nebula eclipse tripod comet eyepiece observatory crater star",
        "bakery oven dough crust yeast rye loaf flour tray proof butter kneading",
        "bicycle chain spoke pedal saddle brake gear wheel tyre pump fork derailleur",
        "garden soil seed trellis compost hedge pruning orchard rake tulip bulb greenhouse",
        "violin bow string bridge rosin varnish peg scroll luthier concerto tuning maple",
        "glacier moraine crevasse ice meltwater valley fjord snowfield ridge core tongue rockfall",
        "railway track sleeper signalbox locomotive platform carriage junction tunnel timetable viaduct whistle",
        "pottery clay kiln glaze wheelhead bowl slip firing porcelain sponge handleware studio",
        "chess pawn bishop rook knight opening endgame castling gambit tournament clock checkmate",
        "coffee bean roast grinder espresso filter crema plantation aroma kettle portafilter tasting",
        "volcano lava ash magma caldera vent basalt eruption tremor pumice geyser plume",
        "sailing mast jib rudder keel tack spinnaker regatta halyard hull windward compass",
        "library shelf catalogue manuscript archive binding reader lending folio index parchment librarian",
        "windmill sail gearbox millstone grain miller rotor cap tower breeze sack canal",
        "falcon talon feather perch hood glove prey nest wingspan falconer lure moult",
        "cheese rind curd rennet cellar brine wheelcheese ripening whey goat dairy mould",
        "clockwork spring escapement pendulum dial cog balance winding chime jeweller watchmaker movement",
        "mushroom spore cap gill mycelium forest log basket foraging stem truffle chanterelle",
        "submarine periscope ballast sonar hatch torpedo depth crew propeller pressure bulkhead reactor",
        "puppet marionette stage curtain wire costume carver audience booth ventriloquist script glovepuppet",
        "desert dune oasis camel caravan mirage sandstorm nomad wadi salt well palm" };
    private static final String[] VERBS = "holds turns cleans needs protects follows meets carries changes keeps repairs opens measures covers moves joins lifts shows".split(" ");
    private static final String[] ADJECTIVES = "old quiet small heavy bright simple early careful northern hidden modern broken steady warm narrow famous cheap rare".split(" ");
    private static final String[] PLACES = "morning village winter river market workshop hill coast evening city autumn school".split(" ");
    private static final String[] TITLES = {"Guide to the %s and the %s", "How to repair a %s %s", "The %s in the %s", "Choosing a %s for your %s", "History of the %s and its %s",
        "Common %s and %s mistakes", "Notes on the %s, the %s and the weather"};
    private static final String[] SITE_WORDS = {"guide", "notes", "museum", "forum", "workshop", "daily", "club", "wiki"};
    private static final String[] SYLLABLES = "ba ke lo mi ru ta ve so ni du fa gri plo sta mer ton lin dor vas kel".split(" ");

    private final SplittableRandom random;
    private final List<Page> pages;
    private final List<Integer>[] byTopic;                        // a page stands here once, and again for each link to it

    @SuppressWarnings("unchecked")
    private CorpusGenerator(int count, long seed) {

        this.random = new SplittableRandom(seed);
        this.pages = new ArrayList<>(count);
        this.byTopic = new List[TOPICS.length];
        for (int t = 0; t < TOPICS.length; t++) byTopic[t] = new ArrayList<>();
    }

    public static List<Page> generate(int count, long seed) {
        CorpusGenerator g = new CorpusGenerator(count, seed);
        for (int i = 0; i < count; i++) g.add(i);
        return g.pages;
    }

    private void add(int i) {
        int topic = i % TOPICS.length;
        String[] words = TOPICS[topic].split(" ");
        int kind = i < TOPICS.length * SITE_WORDS.length ? 0 : random.nextInt(100);
        String site = words[0] + "-" + SITE_WORDS[i / TOPICS.length % SITE_WORDS.length] + ".test";
        boolean home = i < TOPICS.length * SITE_WORDS.length;
        String url, title, body;
        long crawledAt = 1_790_000_000_000L + i * 1000L;
        if (kind >= 97 && pages.size() > 500) {                   // a copy on a mirror, with a few words added
            Page original = pages.get(byTopic[topic].get(random.nextInt(byTopic[topic].size())));
            pages.add(new Page("https://mirror-" + words[0] + ".test/copy/" + i, original.title(), original.body() + " Copied page.", crawledAt, List.of()));
            return;                                               // nobody links to it
        }
        if (kind >= 94) {                                         // a page made for search engines, not for people
            String a = pick(words), b = pick(words);
            StringBuilder s = new StringBuilder();
            for (int n = 0; n < 40; n++) s.append(words[0]).append(' ').append(a).append(' ').append(b).append(n % 8 == 7 ? ". " : " ");
            url = "https://best-" + words[0] + "-deals.test/offer/" + i;
            pages.add(new Page(url, "Best " + words[0] + " " + a + " " + b + " " + words[0], s.toString().strip(), crawledAt, List.of()));
            return;
        }
        if (home) {
            url = "https://" + site + "/";
            title = capital(words[0]) + " " + SITE_WORDS[i / TOPICS.length % SITE_WORDS.length];
        } else {
            url = "https://" + site + "/" + pick(words) + "/" + i;
            title = pick(TITLES).formatted(random.nextInt(3) == 0 ? words[0] : pick(words), pick(words));
        }
        body = body(topic, words, 4 + random.nextInt(14));
        List<String> links = new ArrayList<>();
        if (!home) links.add("https://" + site + "/");
        List<Integer> known = byTopic[topic];
        for (int n = 1 + random.nextInt(6); n > 0 && !known.isEmpty(); n--) {
            // Drawing from a list in which a page stands once per link gives famous pages even more links.
            int target = random.nextInt(8) == 0 ? random.nextInt(pages.size()) : known.get(random.nextInt(known.size()));
            links.add(pages.get(target).url());
            known.add(target);
        }
        known.add(i);
        pages.add(new Page(url, title, body, crawledAt, links.stream().distinct().toList()));
    }

    private String body(int topic, String[] words, int sentences) {
        StringBuilder b = new StringBuilder();
        for (int s = 0; s < sentences; s++) {
            String[] w = random.nextInt(12) == 0 ? TOPICS[random.nextInt(TOPICS.length)].split(" ") : words;
            switch (random.nextInt(6)) {
                case 0 -> b.append("The ").append(pick(ADJECTIVES)).append(' ').append(pick(w)).append(' ').append(pick(VERBS)).append(" the ").append(pick(w)).append(" in the ").append(pick(PLACES));
                case 1 -> b.append("A ").append(pick(w)).append(" without a ").append(pick(w)).append(" is like a ").append(pick(PLACES)).append(" without a ").append(rare());
                case 2 -> b.append("In the ").append(pick(PLACES)).append(" every ").append(pick(w)).append(' ').append(pick(VERBS)).append(" its ").append(pick(ADJECTIVES)).append(' ').append(pick(w));
                case 3 -> b.append("Ask in ").append(capital(rare())).append(" about the ").append(pick(w)).append(" and the ").append(pick(w));
                case 4 -> b.append("The ").append(words[0]).append(' ').append(pick(w)).append(' ').append(pick(VERBS)).append(" what the ").append(pick(ADJECTIVES)).append(' ').append(pick(w)).append(" leaves behind");
                default -> b.append("It is the ").append(pick(w)).append(" that ").append(pick(VERBS)).append(" the ").append(rare()).append(' ').append(pick(w));
            }
            b.append(". ");
        }
        return b.toString().strip();
    }

    /** A made-up word. A few are common, most are seen once or twice, as in a real language. */
    private String rare() {
        double u = random.nextDouble();
        int n = (int) Math.min(200_000, Math.pow(1 - u, -3));   // many small numbers, some very large ones
        StringBuilder b = new StringBuilder();
        for (int v = n + 20; v > 0; v /= SYLLABLES.length) b.append(SYLLABLES[v % SYLLABLES.length]);
        return b.toString();
    }

    private String pick(String[] from) { return from[random.nextInt(from.length)]; }

    private static String capital(String s) { return Character.toUpperCase(s.charAt(0)) + s.substring(1); }

}
