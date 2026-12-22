package io.github.sudoitir.rahdar.platform.governance;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * The names a rule's pattern matches, as an automaton, so that two patterns can be compared by what they match and not
 * by how they are written. It accepts exactly what {@link DestinationPattern} compiles the same pattern to.
 */
final class NameSet {

    /** Past this many combined positions a comparison gives up and answers that everything is possible. */
    static final int MAX_POSITIONS = 10_000;

    private enum On {
        CHARACTER,
        ANY,
        NOT_DOT
    }

    private record Step(int from, On on, char character, int to) {}

    private final List<Step> steps = new ArrayList<>();
    private final List<int[]> free = new ArrayList<>();
    private final boolean foldsCase;
    private int last;

    private NameSet(boolean foldsCase) {
        this.foldsCase = foldsCase;
    }

    /** What a header, property or body-path selector matches: {@code *} is any run of characters, ignoring case. */
    static NameSet ofSelector(String glob) {
        NameSet set = new NameSet(true);
        for (char c : glob.toCharArray()) {
            if (c == '*') {
                set.anything();
            } else {
                set.literal(fold(c));
            }
        }
        return set;
    }

    /** What a destination pattern matches; see {@link DestinationPattern}, whose rules for separators these are. */
    static NameSet ofDestinations(String pattern) {
        NameSet set = new NameSet(false);
        if (pattern == null || pattern.equals("#")) {
            set.anything();
            return set;
        }
        String[] words = pattern.split("\\.", -1);
        boolean separatorAbsorbed = false;
        for (int i = 0; i < words.length; i++) {
            if (words[i].equals("#")) {
                set.words(i == 0);
                separatorAbsorbed = i == 0;
                continue;
            }
            if (i > 0 && !separatorAbsorbed) {
                set.literal('.');
            }
            separatorAbsorbed = false;
            if (words[i].equals("*")) {
                set.word();
            } else {
                for (char c : words[i].toCharArray()) {
                    set.literal(c);
                }
            }
        }
        return set;
    }

    /** Matches no name. */
    static NameSet none() {
        NameSet set = new NameSet(false);
        set.last = 1;
        return set;
    }

    private void literal(char c) {
        steps.add(new Step(last, On.CHARACTER, c, ++last));
    }

    private void anything() {
        free.add(new int[] {last, ++last});
        steps.add(new Step(last, On.ANY, ' ', last));
    }

    private void word() {
        steps.add(new Step(last, On.NOT_DOT, ' ', ++last));
        steps.add(new Step(last, On.NOT_DOT, ' ', last));
    }

    /** Any number of words, each with the separator after it, or before it. */
    private void words(boolean separatorAfter) {
        int entry = last + 1;
        int inside = last + 2;
        free.add(new int[] {last, entry});
        steps.add(new Step(inside, On.NOT_DOT, ' ', inside));
        if (separatorAfter) {
            steps.add(new Step(entry, On.NOT_DOT, ' ', inside));
            steps.add(new Step(inside, On.CHARACTER, '.', entry));
        } else {
            int separator = last + 3;
            steps.add(new Step(entry, On.CHARACTER, '.', separator));
            steps.add(new Step(separator, On.NOT_DOT, ' ', inside));
            free.add(new int[] {inside, entry});
            last++;
        }
        last += 3;
        free.add(new int[] {entry, last});
    }

    private BitSet start() {
        BitSet at = new BitSet();
        at.set(0);
        return settle(at);
    }

    private BitSet step(BitSet at, char read) {
        char c = foldsCase ? fold(read) : read;
        BitSet next = new BitSet();
        for (Step step : steps) {
            if (at.get(step.from())
                    && switch (step.on()) {
                        case CHARACTER -> c == step.character();
                        case ANY -> true;
                        case NOT_DOT -> c != '.';
                    }) {
                next.set(step.to());
            }
        }
        return settle(next);
    }

    private BitSet settle(BitSet at) {
        int size;
        do {
            size = at.cardinality();
            for (int[] move : free) {
                if (at.get(move[0])) {
                    at.set(move[1]);
                }
            }
        } while (at.cardinality() > size);
        return at;
    }

    boolean matches(String name) {
        BitSet at = start();
        for (char c : name.toCharArray()) {
            at = step(at, c);
        }
        return at.get(last);
    }

    /**
     * Which of these can match one name together: a bit for each set, and one number for every combination some name
     * has. Exact, unless the patterns are so many-starred that the search is given up; then every combination is there.
     */
    static Set<Integer> together(List<NameSet> sets) {
        int all = 1 << sets.size();
        Set<Character> alphabet = sets.stream()
                .flatMap(set -> set.steps.stream())
                .filter(step -> step.on() == On.CHARACTER)
                .map(Step::character)
                .collect(Collectors.toCollection(HashSet::new));
        alphabet.add('.');
        char other = '\uE000';
        while (alphabet.contains(other)) {
            other++;
        }
        alphabet.add(other);

        Set<Integer> found = new HashSet<>();
        Set<List<BitSet>> seen = new HashSet<>();
        Deque<List<BitSet>> pending = new ArrayDeque<>();
        List<BitSet> start = sets.stream().map(NameSet::start).toList();
        seen.add(start);
        pending.add(start);
        while (!pending.isEmpty() && found.size() < all) {
            if (seen.size() > MAX_POSITIONS) {
                return IntStream.range(0, all).boxed().collect(Collectors.toSet());
            }
            List<BitSet> at = pending.poll();
            int matched = 0;
            for (int i = 0; i < sets.size(); i++) {
                matched |= at.get(i).get(sets.get(i).last) ? 1 << i : 0;
            }
            found.add(matched);
            for (char c : alphabet) {
                List<BitSet> next = new ArrayList<>(sets.size());
                for (int i = 0; i < sets.size(); i++) {
                    next.add(sets.get(i).step(at.get(i), c));
                }
                if (seen.add(next)) {
                    pending.add(next);
                }
            }
        }
        return found;
    }

    /** The case-insensitivity of the compiled selector, which is that of US-ASCII. */
    private static char fold(char c) {
        return c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c;
    }
}
