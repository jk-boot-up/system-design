package com.jkbootup.judge.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds programs that were copied and then disguised. The source becomes a row of tokens in which every name is "v" and every number is "n", so new names,
 * new spacing and new comments change nothing. Every run of {@link #GRAM} tokens gets a hash, and of every {@link #WINDOW} neighbouring hashes the smallest is kept
 * ("winnowing"). Two programs that share a run of GRAM + WINDOW - 1 tokens therefore always share a kept hash, while only about 2 / (WINDOW + 1) of them are stored.
 */
public final class Fingerprints {
    static final int GRAM = 12, WINDOW = 8;
    private static final Pattern NOISE_JAVA = Pattern.compile("//[^\\n]*|/\\*.*?\\*/", Pattern.DOTALL), NOISE_PYTHON = Pattern.compile("#[^\\n]*");
    private static final Pattern TOKEN = Pattern.compile("\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'|[A-Za-z_$][A-Za-z0-9_$]*|[0-9][0-9A-Za-z_.]*|[^\\sA-Za-z0-9_$]");
    private static final Set<String> KEPT = Set.of("if", "else", "elif", "for", "while", "do", "return", "break", "continue", "switch", "case", "def", "class", "new",
            "in", "range", "try", "catch", "except", "import", "from", "and", "or", "not", "lambda", "yield", "static", "void", "record", "int", "long", "double");

    public record Pair(String userA, String userB, long submissionA, long submissionB, int shared, double similarity) { }
    public record Print(long submission, String user, long[] hashes) { }

    private Fingerprints() { }

    static List<String> tokens(Language language, String source) {
        String clean = (language == Language.JAVA ? NOISE_JAVA : NOISE_PYTHON).matcher(source).replaceAll(" ");
        List<String> tokens = new ArrayList<>();
        Matcher m = TOKEN.matcher(clean);
        while (m.find()) {
            String t = m.group();
            char c = t.charAt(0);
            tokens.add(c == '"' || c == '\'' ? "s" : Character.isDigit(c) ? "n" : Character.isJavaIdentifierStart(c) && !KEPT.contains(t) ? "v" : t);
        }
        return tokens;
    }

    public static long[] of(Language language, String source) {
        List<String> t = tokens(language, source);
        int grams = t.size() - GRAM + 1;
        if (grams < 1) return new long[0];
        long[] hash = new long[grams];
        for (int i = 0; i < grams; i++) {
            long h = 1125899906842597L;
            for (int j = 0; j < GRAM; j++) h = 31 * h + t.get(i + j).hashCode();
            hash[i] = mix(h);
        }
        Set<Long> kept = new HashSet<>();
        for (int from = 0; from == 0 || from + WINDOW <= grams; from++) {
            int smallest = from;
            for (int i = from; i < Math.min(grams, from + WINDOW); i++) if (hash[i] <= hash[smallest]) smallest = i;
            kept.add(hash[smallest]);
        }
        return kept.stream().mapToLong(Long::longValue).sorted().toArray();
    }

    /**
     * Pairs above the threshold, the most alike first. An index from hash to programs avoids comparing everybody with everybody. A hash that more than a third
     * of the people share (when there are enough to judge) is the usual way to write it, such as reading the input, and proves nothing.
     */
    public static List<Pair> similar(List<Print> prints, double threshold) {
        Map<Long, List<Integer>> index = new HashMap<>();
        for (int i = 0; i < prints.size(); i++) for (long h : prints.get(i).hashes()) index.computeIfAbsent(h, k -> new ArrayList<>()).add(i);
        int people = (int) prints.stream().map(Print::user).distinct().count();
        int common = people < 9 ? Integer.MAX_VALUE : people / 3;
        int[] rare = new int[prints.size()];
        Map<Long, Integer> shared = new HashMap<>();
        for (List<Integer> holders : index.values()) {
            if (holders.stream().map(i -> prints.get(i).user()).distinct().count() > common) continue;
            for (int a : holders) {
                rare[a]++;
                for (int b : holders) if (a < b && !prints.get(a).user().equals(prints.get(b).user())) shared.merge((long) a << 32 | b, 1, Integer::sum);
            }
        }
        List<Pair> pairs = new ArrayList<>();
        shared.forEach((key, n) -> {
            Print a = prints.get((int) (key >> 32)), b = prints.get(key.intValue());
            double similarity = (double) n / Math.min(rare[(int) (key >> 32)], rare[key.intValue()]);
            if (n >= 4 && similarity >= threshold) pairs.add(new Pair(a.user(), b.user(), a.submission(), b.submission(), n, Math.round(similarity * 1000) / 1000.0));
        });
        pairs.sort((x, y) -> x.similarity() != y.similarity() ? Double.compare(y.similarity(), x.similarity()) : Arrays.compare(
                new long[] {x.submissionA(), x.submissionB()}, new long[] {y.submissionA(), y.submissionB()}));
        return pairs;
    }

    private static long mix(long h) {
        h = (h ^ h >>> 33) * 0xff51afd7ed558ccdL;
        h = (h ^ h >>> 33) * 0xc4ceb9fe1a85ec53L;
        return h ^ h >>> 33;
    }
}
