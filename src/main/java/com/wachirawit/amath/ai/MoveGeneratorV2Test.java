package com.wachirawit.amath.ai;

import com.wachirawit.amath.engine.EquationValidator;
import com.wachirawit.amath.engine.ScoreCalculator;
import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.util.*;

/**
 * Regression test runner for MoveGeneratorV2.
 */
public class MoveGeneratorV2Test {

    private static final long TIME_BUDGET_MS = 550L;

    public static void main(String[] args) {
        System.out.println("=== MoveGeneratorV2 Regression Test Suite ===");
        MoveGeneratorV2 generator = new MoveGeneratorV2();

        testCase1NoEqualsBingo108(generator);
        testCase2MirrorFlipBingo112(generator);
        testNoExchangeWhenBagBelowFive(generator);

        System.out.println("\nALL TESTS PASSED SUCCESSFULLY!");
    }

    // =========================================================================
    // CASE 1: +108 x4 Bingo, NO '=' in rack (bridges '-' at (5,3) and '=' at (7,3))
    // Expected: 12÷6-1=-3+4 on col 3 (rows 2..11), rawScore = 108, within 550ms
    // =========================================================================
    private static void testCase1NoEqualsBingo108(MoveGeneratorV2 generator) {
        System.out.println("\n--- Case 1: +108 x4 Bingo (No '=' in Rack) ---");
        Board board = new Board();

        // Row 5: -12+22=1+9 starting at (5,3) -> '-' is at (5,3)
        placeHorizontal(board, 5, 3, new Tile[]{
                op("-", 2), num("12", 3), op("+", 2), num("2", 1), num("2", 1),
                eq(), num("1", 1), op("+", 2), num("9", 2)
        });

        // Row 7: 0÷5=-8+8+0x94x3 across (7,0)..(7,14) -> '=' is at (7,3), '8' covers START (7,7)
        placeHorizontal(board, 7, 0, new Tile[]{
                num("0", 1), op("÷", 2), num("5", 2), eq(),
                op("-", 2), num("8", 2), op("+", 2), num("8", 2),
                op("+", 2), num("0", 1), op("x", 2), num("9", 2), num("4", 2), op("x", 2), num("3", 1)
        });

        assertTrue(EquationValidator.isValid(board), "Case 1 initial board must be valid");

        // Rack: 12(3), ÷(2), 6(2), 1(1), -(2), 3(1), +/-(1), 4(2)
        List<Tile> rack = Arrays.asList(
                num("12", 3),
                op("÷", 2),
                num("6", 2),
                num("1", 1),
                op("-", 2),
                num("3", 1),
                op("+/-", 1),
                num("4", 2)
        );

        BoardSnapshot beforeBoard = new BoardSnapshot(board);
        RackSnapshot beforeRack = new RackSnapshot(rack);

        long t0 = System.nanoTime();
        List<MoveCandidate> candidates = generator.generateCandidates(board, rack, 20, TIME_BUDGET_MS);
        double elapsedMs = (System.nanoTime() - t0) / 1_000_000.0;

        System.out.printf("Elapsed Time  : %.2f ms (budget: %d ms)%n", elapsedMs, TIME_BUDGET_MS);
        System.out.printf("Total Cands   : %d%n", candidates.size());
        printTopCandidates(candidates, 5);

        assertTrue(elapsedMs <= TIME_BUDGET_MS,
                String.format("Case 1 exceeded %dms budget: %.2fms", TIME_BUDGET_MS, elapsedMs));
        beforeBoard.assertUnchanged(board, "Case 1");
        beforeRack.assertUnchanged(rack, "Case 1");

        MoveCandidate matched = findMatchingPlay(candidates, "12÷6-1=-3+4", 108, false, 3, 2, 11, 8);
        assertTrue(matched != null, "Case 1 FAILED: did not find 12÷6-1=-3+4 on col 3 (rows 2..11) scoring 108 pts");
        assertTrue(matched.leaveRack.isEmpty(), "Case 1 Bingo must have empty leaveRack");
        assertTrue(matched.winProb == -1.0, "Default winProb must be -1.0");
        verifyAppliedCandidate(board, matched, 108, "Case 1");

        verifyExchanges(candidates, rack, 20, "Case 1");
        System.out.printf("PASS Case 1   : Found %s | Raw=%d | Equity=%.2f | Time=%.2f ms%n",
                matched.previewText, matched.rawScore, matched.heuristicEquity, elapsedMs);
    }

    // =========================================================================
    // CASE 2: +112 x4 Mirror-Flip Bingo on col 11 (rows 2..12)
    // Board: 9(2) at (7,11), 2(1) at (9,11), 0(1) at (12,11) as valid horizontal equations
    // Rack: 12(3), +/-(1), 4(2), +/-(1), -(2), 5(2), =(1), 9(2)
    // Expected: 9=12+49-2-50 on col 11 (rows 2..12), rawScore = 112 (hitting 2E at (3,11) & (11,11))
    // =========================================================================
    private static void testCase2MirrorFlipBingo112(MoveGeneratorV2 generator) {
        System.out.println("\n--- Case 2: +112 x4 Mirror-Flip Bingo ---");
        Board board = new Board();

        // Row 7: 4+5=9 on cols 7..11 -> covers START (7,7) and puts 9(2) at (7,11)
        placeHorizontal(board, 7, 7, new Tile[]{
                num("4", 2), op("+", 2), num("5", 2), eq(), num("9", 2)
        });

        // Row 9: 1+1=2 on cols 7..11 -> puts 2(1) at (9,11)
        placeHorizontal(board, 9, 7, new Tile[]{
                num("1", 1), op("+", 2), num("1", 1), eq(), num("2", 1)
        });

        // Row 12: 1-1=0 on cols 7..11 -> puts 0(1) at (12,11)
        placeHorizontal(board, 12, 7, new Tile[]{
                num("1", 1), op("-", 2), num("1", 1), eq(), num("0", 1)
        });

        assertTrue(EquationValidator.isValid(board), "Case 2 initial board must be valid");

        // Rack: 12(3), +/-(1), 4(2), +/-(1), -(2), 5(2), =(1), 9(2)
        List<Tile> rack = Arrays.asList(
                num("12", 3),
                op("+/-", 1),
                num("4", 2),
                op("+/-", 1),
                op("-", 2),
                num("5", 2),
                eq(),
                num("9", 2)
        );

        BoardSnapshot beforeBoard = new BoardSnapshot(board);
        RackSnapshot beforeRack = new RackSnapshot(rack);

        long t0 = System.nanoTime();
        List<MoveCandidate> candidates = generator.generateCandidates(board, rack, 20, TIME_BUDGET_MS);
        double elapsedMs = (System.nanoTime() - t0) / 1_000_000.0;

        System.out.printf("Elapsed Time  : %.2f ms (budget: %d ms)%n", elapsedMs, TIME_BUDGET_MS);
        System.out.printf("Total Cands   : %d%n", candidates.size());
        printTopCandidates(candidates, 5);

        assertTrue(elapsedMs <= TIME_BUDGET_MS,
                String.format("Case 2 exceeded %dms budget: %.2fms", TIME_BUDGET_MS, elapsedMs));
        beforeBoard.assertUnchanged(board, "Case 2");
        beforeRack.assertUnchanged(rack, "Case 2");

        MoveCandidate matched = findMatchingPlay(candidates, "9=12+49-2-50", 112, false, 11, 2, 12, 8);
        assertTrue(matched != null, "Case 2 FAILED: did not find 9=12+49-2-50 on col 11 (rows 2..12) scoring 112 pts");
        assertTrue(matched.leaveRack.isEmpty(), "Case 2 Bingo must have empty leaveRack");
        assertTrue(hitsCell(matched, 3, 11) && hitsCell(matched, 11, 11),
                "Case 2 move must place tiles on both 2E cells (3,11) and (11,11)");
        assertTrue(matched.winProb == -1.0, "Default winProb must be -1.0");
        verifyAppliedCandidate(board, matched, 112, "Case 2");

        verifyExchanges(candidates, rack, 20, "Case 2");
        System.out.printf("PASS Case 2   : Found %s | Raw=%d | Equity=%.2f | Time=%.2f ms%n",
                matched.previewText, matched.rawScore, matched.heuristicEquity, elapsedMs);
    }

    private static void testNoExchangeWhenBagBelowFive(MoveGeneratorV2 generator) {
        System.out.println("\n--- Case 3: No EXCHANGE when tilesInBag < 5 ---");
        Board board = new Board();
        List<Tile> rack = Arrays.asList(
                num("1", 1), op("+", 2), num("2", 1), eq(),
                num("3", 1), num("4", 2), num("5", 2), op("-", 2)
        );
        BoardSnapshot beforeBoard = new BoardSnapshot(board);
        RackSnapshot beforeRack = new RackSnapshot(rack);

        long t0 = System.nanoTime();
        List<MoveCandidate> candidates = generator.generateCandidates(board, rack, 4, 200);
        double elapsedMs = (System.nanoTime() - t0) / 1_000_000.0;

        beforeBoard.assertUnchanged(board, "Case 3");
        beforeRack.assertUnchanged(rack, "Case 3");

        long exCount = candidates.stream().filter(c -> c.actionType == MoveCandidate.ACTION_EXCHANGE).count();
        long passCount = candidates.stream().filter(c -> c.actionType == MoveCandidate.ACTION_PASS).count();
        assertTrue(exCount == 0, "No EXCHANGE candidates should be generated when tilesInBag < 5");
        assertTrue(passCount >= 1, "PASS candidate should be available when tilesInBag < 5");
        System.out.printf("PASS Case 3   : Exchanges=%d, Pass=%d, Total=%d | Time=%.2f ms%n",
                exCount, passCount, candidates.size(), elapsedMs);
    }

    // =========================================================================
    // ASSERTION & VERIFICATION HELPERS
    // =========================================================================
    private static MoveCandidate findMatchingPlay(List<MoveCandidate> candidates,
                                                  String expectedPreview,
                                                  int expectedScore,
                                                  boolean isHoriz,
                                                  int fixed,
                                                  int startPos,
                                                  int endPos,
                                                  int expectedPlacedCount) {
        for (MoveCandidate c : candidates) {
            if (c.actionType != MoveCandidate.ACTION_PLAY) continue;
            if (c.rawScore != expectedScore) continue;
            if (c.placements.size() != expectedPlacedCount) continue;
            if (!expectedPreview.equals(c.previewText)) continue;

            boolean allOnLine = true;
            for (PlacementRecord p : c.placements) {
                int f = isHoriz ? p.row : p.col;
                int pos = isHoriz ? p.col : p.row;
                if (f != fixed || pos < startPos || pos > endPos) {
                    allOnLine = false;
                    break;
                }
            }
            if (allOnLine) return c;
        }
        return null;
    }

    private static boolean hitsCell(MoveCandidate cand, int row, int col) {
        for (PlacementRecord p : cand.placements) {
            if (p.row == row && p.col == col) return true;
        }
        return false;
    }

    private static void verifyAppliedCandidate(Board origBoard, MoveCandidate cand, int expectedScore, String label) {
        Board sim = origBoard.copy();
        List<PlacementRecord> simPlacements = new ArrayList<>();
        for (int i = 0; i < cand.placements.size(); i++) {
            PlacementRecord p = cand.placements.get(i);
            Tile clone = new Tile(p.tile.getType(), p.tile.getFaceValue(), p.tile.getScore());
            clone.setChosenValue(cand.chosenValues.get(i));
            sim.placeTile(p.row, p.col, clone);
            simPlacements.add(new PlacementRecord(p.row, p.col, clone));
        }
        assertTrue(EquationValidator.isValid(sim), label + ": applied candidate must pass EquationValidator.isValid");
        int recalculated = ScoreCalculator.calculateScore(simPlacements, sim);
        assertTrue(recalculated == expectedScore,
                label + ": recalculated score=" + recalculated + ", expected=" + expectedScore);
    }

    private static void verifyExchanges(List<MoveCandidate> candidates, List<Tile> rack, int tilesInBag, String label) {
        List<MoveCandidate> exchanges = new ArrayList<>();
        Set<List<Integer>> uniqueSwaps = new HashSet<>();
        for (MoveCandidate c : candidates) {
            if (c.actionType != MoveCandidate.ACTION_EXCHANGE) continue;
            exchanges.add(c);
            assertTrue(c.placements.isEmpty(), label + ": EXCHANGE must have empty placements");
            assertTrue(c.chosenValues.isEmpty(), label + ": EXCHANGE must have empty chosenValues");
            assertTrue(c.rawScore == 0, label + ": EXCHANGE must have rawScore 0");
            assertTrue(c.winProb == -1.0, label + ": EXCHANGE default winProb must be -1.0");
            assertTrue(!c.swappedIndices.isEmpty() && c.swappedIndices.size() <= Math.min(rack.size(), tilesInBag),
                    label + ": EXCHANGE swappedIndices count out of range");
            assertTrue(c.swappedIndices.size() == c.swappedTiles.size(),
                    label + ": EXCHANGE swappedIndices/swappedTiles mismatch");
            assertTrue(c.swappedTiles.size() + c.leaveRack.size() == rack.size(),
                    label + ": EXCHANGE swapped + leave must equal rack size");
            for (int k = 0; k < c.swappedIndices.size(); k++) {
                int idx = c.swappedIndices.get(k);
                assertTrue(rack.get(idx) == c.swappedTiles.get(k),
                        label + ": EXCHANGE swappedTiles must match rack index");
            }
            assertTrue(uniqueSwaps.add(new ArrayList<>(c.swappedIndices)),
                    label + ": duplicate EXCHANGE swappedIndices detected");
        }
        assertTrue(exchanges.size() >= 3, label + ": expected at least 3 distinct EXCHANGE candidates, got " + exchanges.size());
        System.out.printf("Exchanges (%d) :%n", exchanges.size());
        for (MoveCandidate ex : exchanges) {
            System.out.printf("  - %s (eq=%.2f)%n", ex.previewText, ex.heuristicEquity);
        }
    }

    private static void printTopCandidates(List<MoveCandidate> candidates, int maxCount) {
        System.out.println("Top PLAY Candidates:");
        int shown = 0;
        for (MoveCandidate c : candidates) {
            if (c.actionType != MoveCandidate.ACTION_PLAY) continue;
            System.out.printf("  #%d: %s | raw=%d | eq=%.2f | tiles=%d%s%n",
                    ++shown, c.previewText, c.rawScore, c.heuristicEquity, c.placements.size(),
                    c.isBingo() ? " [BINGO]" : "");
            if (shown >= maxCount) break;
        }
    }

    private static void placeHorizontal(Board board, int row, int startCol, Tile[] tiles) {
        for (int i = 0; i < tiles.length; i++) {
            board.placeTile(row, startCol + i, tiles[i]);
        }
    }

    private static Tile num(String face, int score) { return new Tile(Tile.Type.NUMBER, face, score); }
    private static Tile op(String face, int score) { return new Tile(Tile.Type.OPERATOR, face, score); }
    private static Tile eq() { return new Tile(Tile.Type.EQUALS, "=", 1); }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static class BoardSnapshot {
        final Tile[][] tiles = new Tile[15][15];
        final String[][] chosen = new String[15][15];

        BoardSnapshot(Board b) {
            for (int r = 0; r < 15; r++) {
                for (int c = 0; c < 15; c++) {
                    Tile t = b.getTileAt(r, c);
                    tiles[r][c] = t;
                    chosen[r][c] = (t != null) ? t.getChosenValue() : null;
                }
            }
        }

        void assertUnchanged(Board b, String label) {
            for (int r = 0; r < 15; r++) {
                for (int c = 0; c < 15; c++) {
                    Tile cur = b.getTileAt(r, c);
                    assertTrue(cur == tiles[r][c], label + ": Board tile mutated at (" + r + "," + c + ")");
                    if (cur != null) {
                        assertTrue(Objects.equals(cur.getChosenValue(), chosen[r][c]),
                                label + ": Board tile chosenValue mutated at (" + r + "," + c + ")");
                    }
                }
            }
        }
    }

    private static class RackSnapshot {
        final List<Tile> tiles;
        final List<String> chosen;

        RackSnapshot(List<Tile> rack) {
            this.tiles = new ArrayList<>(rack);
            this.chosen = new ArrayList<>(rack.size());
            for (Tile t : rack) this.chosen.add(t.getChosenValue());
        }

        void assertUnchanged(List<Tile> rack, String label) {
            assertTrue(rack.size() == tiles.size(), label + ": Rack size mutated");
            for (int i = 0; i < tiles.size(); i++) {
                assertTrue(rack.get(i) == tiles.get(i), label + ": Rack tile reference mutated at index " + i);
                assertTrue(Objects.equals(rack.get(i).getChosenValue(), chosen.get(i)),
                        label + ": Rack tile chosenValue mutated at index " + i);
            }
        }
    }
}
