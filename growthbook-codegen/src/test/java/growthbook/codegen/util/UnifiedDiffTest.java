package growthbook.codegen.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UnifiedDiffTest {

    @Test
    @DisplayName("Verify: a single changed line renders with surrounding context and a hunk header")
    void rendersSingleChangedLineWithContextAndHunkHeader() {
        // Given
        List<String> from = Arrays.asList("a", "b", "c", "d", "e", "f", "g");
        List<String> to = Arrays.asList("a", "b", "c", "D", "e", "f", "g");

        // When
        List<String> diff = UnifiedDiff.generate("current", "generated", from, to);

        // Then
        assertEquals(Arrays.asList(
                "--- current",
                "+++ generated",
                "@@ -1,7 +1,7 @@",
                " a",
                " b",
                " c",
                "-d",
                "+D",
                " e",
                " f",
                " g"), diff);
    }

    @Test
    @DisplayName("Verify: context around a change is limited to three lines on each side")
    void limitsContextToThreeLines() {
        // Given
        List<String> from = Arrays.asList("1", "2", "3", "4", "5", "x", "7", "8", "9", "10");
        List<String> to = Arrays.asList("1", "2", "3", "4", "5", "y", "7", "8", "9", "10");

        // When
        List<String> diff = UnifiedDiff.generate("current", "generated", from, to);

        // Then
        assertEquals(Arrays.asList(
                "--- current",
                "+++ generated",
                "@@ -3,7 +3,7 @@",
                " 3",
                " 4",
                " 5",
                "-x",
                "+y",
                " 7",
                " 8",
                " 9"), diff);
    }

    @Test
    @DisplayName("Verify: a pure addition at the end of the file renders as a + line")
    void rendersPureAdditionAtEnd() {
        // Given
        List<String> from = Arrays.asList("a", "b");
        List<String> to = Arrays.asList("a", "b", "c");

        // When
        List<String> diff = UnifiedDiff.generate("current", "generated", from, to);

        // Then
        assertEquals(Arrays.asList(
                "--- current",
                "+++ generated",
                "@@ -1,2 +1,3 @@",
                " a",
                " b",
                "+c"), diff);
    }

    @Test
    @DisplayName("Verify: a pure deletion renders as a - line with correct hunk counts")
    void rendersPureDeletion() {
        // Given
        List<String> from = Arrays.asList("a", "b", "c");
        List<String> to = Arrays.asList("a", "c");

        // When
        List<String> diff = UnifiedDiff.generate("current", "generated", from, to);

        // Then
        assertEquals(Arrays.asList(
                "--- current",
                "+++ generated",
                "@@ -1,3 +1,2 @@",
                " a",
                "-b",
                " c"), diff);
    }

    @Test
    @DisplayName("Verify: one changed line in a very large file diffs without a quadratic memory blow-up")
    void diffsLargeFilesWithoutQuadraticMemory() {
        // Given: two 200k-line files differing in one line — a full LCS matrix would need ~160 GB
        List<String> from = new ArrayList<>();
        for (int i = 0; i < 200_000; i++) {
            from.add("line-" + i);
        }
        List<String> to = new ArrayList<>(from);
        to.set(100_000, "changed");

        // When
        List<String> diff = UnifiedDiff.generate("current", "generated", from, to);

        // Then
        assertEquals(Arrays.asList(
                "--- current",
                "+++ generated",
                "@@ -99998,7 +99998,7 @@",
                " line-99997",
                " line-99998",
                " line-99999",
                "-line-100000",
                "+changed",
                " line-100001",
                " line-100002",
                " line-100003"), diff);
    }

    @Test
    @DisplayName("Verify: a changed window too large for LCS degrades to a delete/insert diff instead of exhausting memory")
    void degradesToDeleteInsertDiffWhenWindowExceedsMemoryBound() {
        // Given: no common prefix/suffix and a window above the LCS cell bound (4000 x 4000 = 16M cells)
        List<String> from = new ArrayList<>();
        List<String> to = new ArrayList<>();
        for (int i = 0; i < 4_000; i++) {
            from.add("old-" + i);
            to.add("new-" + i);
        }

        // When
        List<String> diff = UnifiedDiff.generate("current", "generated", from, to);

        // Then
        assertTrue(diff.contains("-old-0") && diff.contains("+new-3999"), "all lines must still be reported");
        assertEquals(2 + 1 + 8_000, diff.size(), "header + one hunk + every deleted and inserted line");
    }

    @Test
    @DisplayName("Verify: changes farther apart than the shared context split into separate hunks")
    void splitsDistantChangesIntoSeparateHunks() {
        // Given
        List<String> from = Arrays.asList("x", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "y");
        List<String> to = Arrays.asList("X", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "Y");

        // When
        List<String> diff = UnifiedDiff.generate("current", "generated", from, to);

        // Then
        assertEquals(Arrays.asList(
                "--- current",
                "+++ generated",
                "@@ -1,4 +1,4 @@",
                "-x",
                "+X",
                " 1",
                " 2",
                " 3",
                "@@ -9,4 +9,4 @@",
                " 8",
                " 9",
                " 10",
                "-y",
                "+Y"), diff);
    }
}
