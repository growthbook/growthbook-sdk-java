package growthbook.codegen.util;

import java.util.ArrayList;
import java.util.List;

/**
 * Minimal unified-diff renderer (LCS-based, three lines of context).
 * Pure string computation without state, so safe to call from several threads. Used by the
 * {@code --check} output handler to report drift.
 */
public final class UnifiedDiff {

    private static final int CONTEXT_LINES = 3;

    /** Upper bound on the LCS matrix (~40 MB of int) — beyond it the diff degrades instead of exhausting the heap. */
    private static final long MAX_LCS_CELLS = 10_000_000L;

    private static final char MARKER_EQUAL = ' ';
    private static final char MARKER_DELETED = '-';
    private static final char MARKER_INSERTED = '+';

    private UnifiedDiff() {
    }

    /**
     * No argument may be null; the lists must not contain null and are not modified.
     *
     * @param fromLabel name of the old side in the {@code ---} header
     * @param toLabel   name of the new side in the {@code +++} header
     * @param from      lines of the old side, without line terminators
     * @param to        lines of the new side, without line terminators
     * @return unified diff lines including the {@code ---}/{@code +++} header;
     *         only the header when the inputs are equal
     */
    public static List<String> generate(String fromLabel, String toLabel, List<String> from, List<String> to) {
        List<Edit> edits = computeEdits(from, to);
        List<String> output = new ArrayList<>();
        output.add("--- " + fromLabel);
        output.add("+++ " + toLabel);
        int index = 0;
        while (index < edits.size()) {
            if (edits.get(index).isEqual()) {
                index++;
                continue;
            }
            int hunkEnd = findHunkEnd(edits, index);
            int hunkStart = Math.max(0, index - CONTEXT_LINES);
            appendHunk(output, edits, hunkStart, Math.min(edits.size(), hunkEnd + CONTEXT_LINES));
            index = hunkEnd + CONTEXT_LINES;
        }
        return output;
    }

    /**
     * @return the index just past the last change belonging to the hunk starting at {@code firstChange};
     *         changes separated by up to two contexts of equal lines share a hunk
     */
    private static int findHunkEnd(List<Edit> edits, int firstChange) {
        int lastChange = firstChange;
        int index = firstChange;
        int equalRun = 0;
        while (index < edits.size() && equalRun <= 2 * CONTEXT_LINES) {
            if (edits.get(index).isEqual()) {
                equalRun++;
            } else {
                equalRun = 0;
                lastChange = index;
            }
            index++;
        }
        return lastChange + 1;
    }

    private static void appendHunk(List<String> output, List<Edit> edits, int start, int end) {
        int fromStart = 1;
        int toStart = 1;
        for (int i = 0; i < start; i++) {
            if (edits.get(i).countsForFrom()) {
                fromStart++;
            }
            if (edits.get(i).countsForTo()) {
                toStart++;
            }
        }
        int fromCount = 0;
        int toCount = 0;
        for (int i = start; i < end; i++) {
            if (edits.get(i).countsForFrom()) {
                fromCount++;
            }
            if (edits.get(i).countsForTo()) {
                toCount++;
            }
        }
        output.add("@@ -" + (fromCount == 0 ? fromStart - 1 : fromStart) + "," + fromCount
                + " +" + (toCount == 0 ? toStart - 1 : toStart) + "," + toCount + " @@");
        for (int i = start; i < end; i++) {
            output.add(edits.get(i).render());
        }
    }

    /**
     * Trims the common prefix and suffix before running LCS, so the quadratic
     * matrix only covers the changed window — for generated-file drift that is
     * typically a handful of lines regardless of file size.
     */
    private static List<Edit> computeEdits(List<String> from, List<String> to) {
        int n = from.size();
        int m = to.size();
        int prefix = 0;
        while (prefix < n && prefix < m && from.get(prefix).equals(to.get(prefix))) {
            prefix++;
        }
        int suffix = 0;
        while (suffix < n - prefix && suffix < m - prefix
                && from.get(n - 1 - suffix).equals(to.get(m - 1 - suffix))) {
            suffix++;
        }
        List<Edit> edits = new ArrayList<>();
        for (int i = 0; i < prefix; i++) {
            edits.add(new Edit(MARKER_EQUAL, from.get(i)));
        }
        edits.addAll(windowEdits(from.subList(prefix, n - suffix), to.subList(prefix, m - suffix)));
        for (int i = n - suffix; i < n; i++) {
            edits.add(new Edit(MARKER_EQUAL, from.get(i)));
        }
        return edits;
    }

    private static List<Edit> windowEdits(List<String> from, List<String> to) {
        int n = from.size();
        int m = to.size();
        if ((long) (n + 1) * (m + 1) > MAX_LCS_CELLS) {
            return deleteAllInsertAll(from, to);
        }
        int[][] lcs = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) {
            for (int j = m - 1; j >= 0; j--) {
                lcs[i][j] = from.get(i).equals(to.get(j))
                        ? lcs[i + 1][j + 1] + 1
                        : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
            }
        }
        List<Edit> edits = new ArrayList<>();
        int i = 0;
        int j = 0;
        while (i < n && j < m) {
            if (from.get(i).equals(to.get(j))) {
                edits.add(new Edit(MARKER_EQUAL, from.get(i)));
                i++;
                j++;
            } else if (lcs[i + 1][j] >= lcs[i][j + 1]) {
                edits.add(new Edit(MARKER_DELETED, from.get(i)));
                i++;
            } else {
                edits.add(new Edit(MARKER_INSERTED, to.get(j)));
                j++;
            }
        }
        while (i < n) {
            edits.add(new Edit(MARKER_DELETED, from.get(i++)));
        }
        while (j < m) {
            edits.add(new Edit(MARKER_INSERTED, to.get(j++)));
        }
        return edits;
    }

    /** Degraded diff for windows too large for LCS: still a valid unified diff, just without common-line alignment. */
    private static List<Edit> deleteAllInsertAll(List<String> from, List<String> to) {
        List<Edit> edits = new ArrayList<>(from.size() + to.size());
        for (String line : from) {
            edits.add(new Edit(MARKER_DELETED, line));
        }
        for (String line : to) {
            edits.add(new Edit(MARKER_INSERTED, line));
        }
        return edits;
    }

    private static final class Edit {
        final char marker;
        final String line;

        Edit(char marker, String line) {
            this.marker = marker;
            this.line = line;
        }

        boolean isEqual() {
            return marker == MARKER_EQUAL;
        }

        boolean countsForFrom() {
            return marker != MARKER_INSERTED;
        }

        boolean countsForTo() {
            return marker != MARKER_DELETED;
        }

        String render() {
            return marker + line;
        }
    }
}
