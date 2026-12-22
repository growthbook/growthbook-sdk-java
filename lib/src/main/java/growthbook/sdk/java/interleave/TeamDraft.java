package growthbook.sdk.java.interleave;

import lombok.Value;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntUnaryOperator;

/**
 * Merges two rankers' lists with team-draft interleaving. Each round, both rankers pick their
 * highest item that isn't placed yet, in the order a coin flip gives for the round.
 *
 * <p>One instance runs one draft. Not thread-safe.
 */
final class TeamDraft {

    /**
     * One item of the merged list: the ranker it came from (0 or 1) and its index in that ranker's list.
     */
    @Value
    static class Pick {
        int ranker;
        int index;
        boolean competitive;
    }

    private static final int NONE = -1;

    private final List<List<String>> ids;
    private final int maxItems;
    private final int[] cursors = new int[2];
    private final Set<String> taken = new HashSet<>();
    private final List<Pick> picks = new ArrayList<>();

    private TeamDraft(List<String> firstIds, List<String> secondIds, int maxItems) {
        this.ids = Arrays.asList(firstIds, secondIds);
        this.maxItems = maxItems;
    }

    /**
     * @param firstIds    the first ranker's item ids, best first; random access
     * @param secondIds   the second ranker's item ids, best first; random access
     * @param firstPicker the ranker (0 or 1) that picks first in a 0-based round
     * @param maxItems    caps the result; {@link Integer#MAX_VALUE} for no cap
     * @return the merged list
     */
    static List<Pick> draft(List<String> firstIds, List<String> secondIds, IntUnaryOperator firstPicker, int maxItems) {
        return new TeamDraft(firstIds, secondIds, maxItems).run(firstPicker);
    }

    private List<Pick> run(IntUnaryOperator firstPicker) {
        for (int round = 0; ; round++) {
            int[] next = {nextIndex(0), nextIndex(1)};
            if (next[0] == NONE || next[1] == NONE) {
                placeLeftovers(next[0] == NONE ? 1 : 0);
                return picks;
            }
            int first = firstPicker.applyAsInt(round);
            int second = 1 - first;

            // A shared top is placed once and credited to neither ranker, so the two items placed
            // below are always distinct
            if (idAt(0, next[0]).equals(idAt(1, next[1]))) {
                if (!hasRoomFor(1)) {
                    return picks;
                }
                place(first, next[first], false);
                continue;
            }
            if (!hasRoomFor(2)) {
                // An earlier tie can leave a single slot. Filling it beats returning a short list,
                // and non-competitive keeps the fill out of the analysis.
                if (hasRoomFor(1)) {
                    place(first, next[first], false);
                }
                return picks;
            }
            place(first, next[first], true);
            place(second, next[second], true);
        }
    }

    private void placeLeftovers(int ranker) {
        for (int index = nextIndex(ranker); index != NONE && hasRoomFor(1); index = nextIndex(ranker)) {
            place(ranker, index, false);
        }
    }

    private int nextIndex(int ranker) {
        int size = ids.get(ranker).size();
        int cursor = cursors[ranker];
        while (cursor < size && taken.contains(idAt(ranker, cursor))) {
            cursor++;
        }
        cursors[ranker] = cursor;
        return cursor < size ? cursor : NONE;
    }

    private void place(int ranker, int index, boolean competitive) {
        taken.add(idAt(ranker, index));
        picks.add(new Pick(ranker, index, competitive));
    }

    private boolean hasRoomFor(int count) {
        return maxItems - picks.size() >= count;
    }

    private String idAt(int ranker, int index) {
        return ids.get(ranker).get(index);
    }
}
