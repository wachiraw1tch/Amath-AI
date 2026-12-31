package com.wachirawit.amath.ai;

import com.wachirawit.amath.engine.EquationValidator;
import com.wachirawit.amath.engine.ScoreCalculator;
import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.util.*;

/**
 * Unit tests for Orca 1.0 (OrcaBot):
 * 1. Legal move generation, live Board/Rack immutability on chooseCandidate, and latency <= 400 ms.
 * 2. Behavioral check: prefers defensive non-3E-exposing move over risky 3E-exposing move of equal/similar 1-ply value.
 * 3. Endgame delegation: reuses EndgameSolver cleanly when tilesInBag == 0.
 */
public class OrcaBotTest {

    private static final double MAX_ALLOWED_MS = 400.0;

    public static void main(String[] args) {
        System.out.println("=== Orca 1.0 (OrcaBot) Test Suite ===");
        MoveGeneratorV2 generator = new MoveGeneratorV2();
        WinProbEvaluator ml = WinProbEvaluator.loadDefault();
        MoveEvaluatorV2 evaluator = new MoveEvaluatorV2(
                ml, MoveEvaluatorV2.DEFAULT_TOP_K_PLAY, MoveEvaluatorV2.DEFAULT_TOP_K_EXCHANGE
        );

        testLegalMoveImmutabilityAndLatency(generator, evaluator);
        testDefensivePreferenceOverRisky3EExposure(generator, evaluator);
        testEndgameDelegation(generator, evaluator);

        System.out.println("\nALL ORCA BOT TESTS PASSED!");
    }

    /**
     * Test 1: Legal move generation, zero mutation on chooseCandidate, clean makeMove application,
     * and total turn latency <= 400 ms.
     */
    private static void testLegalMoveImmutabilityAndLatency(MoveGeneratorV2 generator, MoveEvaluatorV2 evaluator) {
        System.out.println("\n--- Test 1: Legal Move, Board/Rack Immutability & Latency (<= 400ms) ---");
        Board board = buildMidgameBoard();
        assertTrue(EquationValidator.isValid(board), "Test 1 initial board must be valid");

        List<Tile> rack = new ArrayList<>(Arrays.asList(
                num("2", 1), op("+", 2), num("5", 2), eq(),
                num("7", 2), num("1", 1), op("-", 2), num("9", 2)
        ));

        BoardSnapshot boardSnap = new BoardSnapshot(board);
        RackSnapshot rackSnap = new RackSnapshot(rack);

        OrcaBot orca = new OrcaBot(OrcaBot.DISPLAY_NAME, 200L, generator, evaluator, true);

        long t0 = System.nanoTime();
        MoveCandidate chosen = orca.chooseCandidate(board, rack, 40, true, 9, 200, 180, 0, null);
        double wallMs = (System.nanoTime() - t0) / 1_000_000.0;

        boardSnap.assertUnchanged(board, "Test 1 chooseCandidate");
        rackSnap.assertUnchanged(rack, "Test 1 chooseCandidate");

        assertTrue(chosen != null, "Orca must return a non-null MoveCandidate");
        assertTrue(wallMs <= MAX_ALLOWED_MS,
                String.format("Test 1 exceeded %.0fms latency limit: %.2fms", MAX_ALLOWED_MS, wallMs));

        if (chosen.actionType == MoveCandidate.ACTION_PLAY) {
            verifyValidPlayCandidate(board, rack, chosen, "Test 1");
        }

        // Also verify makeMove mutates cleanly and leaves a valid board
        long t1 = System.nanoTime();
        List<PlacementRecord> applied = orca.makeMove(board, rack, 40, true, 9, 200, 180, 0, null);
        double applyMs = (System.nanoTime() - t1) / 1_000_000.0;
        assertTrue(applyMs <= MAX_ALLOWED_MS,
                String.format("Test 1 makeMove exceeded %.0fms limit: %.2fms", MAX_ALLOWED_MS, applyMs));
        assertTrue(EquationValidator.isValid(board), "Board after Orca makeMove must be valid");
        if (!applied.isEmpty()) {
            assertTrue(rack.size() == 8 - applied.size(), "Rack size must match placed tiles count");
        }
        System.out.printf("PASS Test 1: Board & Rack untouched in chooseCandidate (%.2fms), makeMove valid (%.2fms).%n",
                wallMs, applyMs);
    }

    /**
     * Test 2: Behavioral control check.
     * Board: Row 7 cols 7..11 has 4 + 15 = 19 (base 16 pts).
     *   - Risky right extension +0 at (7,12)-(7,13) scores +19 raw AND exposes (7,14) 3E!
     *   - Safe left extension 0+ at (7,5)-(7,6) scores +19 raw with ZERO exposed 3E/2E!
     * Leading 240 vs 200 with bag = 25, Orca must choose a move with 0 exposed 3E squares.
     */
    private static void testDefensivePreferenceOverRisky3EExposure(MoveGeneratorV2 generator, MoveEvaluatorV2 evaluator) {
        System.out.println("\n--- Test 2: Behavioral Check (Avoids Risky 3E Exposure When Leading) ---");
        Board board = new Board();
        placeHorizontal(board, 7, 7, new Tile[]{
                num("4", 2), op("+", 2), num("15", 4), eq(), num("19", 7)
        });
        assertTrue(EquationValidator.isValid(board), "Test 2 initial board must be valid");

        List<Tile> rack = new ArrayList<>(Arrays.asList(
                op("+", 2), num("0", 1), num("11", 4)
        ));

        BoardSnapshot boardSnap = new BoardSnapshot(board);
        RackSnapshot rackSnap = new RackSnapshot(rack);

        OrcaBot orca = new OrcaBot(OrcaBot.DISPLAY_NAME, 200L, generator, evaluator, true);

        long t0 = System.nanoTime();
        MoveCandidate chosen = orca.chooseCandidate(board, rack, 25, false, 14, 240, 200, 0, null);
        double wallMs = (System.nanoTime() - t0) / 1_000_000.0;

        boardSnap.assertUnchanged(board, "Test 2");
        rackSnap.assertUnchanged(rack, "Test 2");

        assertTrue(wallMs <= MAX_ALLOWED_MS,
                String.format("Test 2 exceeded %.0fms limit: %.2fms", MAX_ALLOWED_MS, wallMs));
        assertTrue(chosen != null && chosen.actionType == MoveCandidate.ACTION_PLAY,
                "Test 2 must select a PLAY move, got " + chosen);

        // Verify the chosen play does NOT expose (7,14) 3E
        Board sim = board.copy();
        for (int i = 0; i < chosen.placements.size(); i++) {
            PlacementRecord p = chosen.placements.get(i);
            Tile t = new Tile(p.tile.getType(), p.tile.getFaceValue(), p.tile.getScore());
            t.setChosenValue(chosen.chosenValues.get(i));
            sim.placeTile(p.row, p.col, t);
        }
        assertTrue(EquationValidator.isValid(sim), "Test 2 chosen move must be valid");
        int[] exposed = FeatureExtractor.countExposedMultipliers(sim, chosen.placements);
        assertTrue(exposed[0] == 0,
                "Test 2 FAILED: Orca exposed " + exposed[0] + " 3E square(s) with " + chosen);

        System.out.printf("PASS Test 2: Orca avoided risky 3E exposure, chose %s (exposed3E=%d, time=%.2fms).%n",
                BotV2.sanitizeConsole(chosen.toString()), exposed[0], wallMs);
    }

    /**
     * Test 3: Endgame (bag == 0) delegates cleanly to EndgameSolver and finds the optimal blocking line.
     */
    private static void testEndgameDelegation(MoveGeneratorV2 generator, MoveEvaluatorV2 evaluator) {
        System.out.println("\n--- Test 3: Orca EndgameSolver Delegation (bag == 0) ---");
        Board board = new Board();
        placeHorizontal(board, 7, 7, new Tile[]{
                num("19", 7), op("-", 2), num("7", 2), eq(), num("12", 3)
        });
        board.placeTile(8, 7, op("-", 2));
        board.placeTile(9, 7, num("6", 2));
        board.placeTile(10, 7, eq());
        board.placeTile(11, 7, num("13", 6));

        List<Tile> myRack = new ArrayList<>(Arrays.asList(op("+", 2), num("0", 1), num("17", 6)));
        List<Tile> oppRack = new ArrayList<>(Arrays.asList(eq(), num("1", 1), num("2", 1)));

        OrcaBot orca = new OrcaBot(OrcaBot.DISPLAY_NAME, 200L, generator, evaluator, true);
        long t0 = System.nanoTime();
        MoveCandidate chosen = orca.chooseCandidate(board, myRack, 0, false, 24, 220, 200, 0, oppRack);
        double wallMs = (System.nanoTime() - t0) / 1_000_000.0;

        assertTrue(orca.getLastEndgameResult() != null, "Orca must delegate to EndgameSolver when bag == 0");
        assertTrue(chosen != null && chosen.actionType == MoveCandidate.ACTION_PLAY, "Endgame move must be PLAY");
        assertTrue(wallMs <= 450.0, "Orca endgame exceeded 450ms: " + wallMs);
        boolean blocksRow7 = false;
        for (PlacementRecord p : chosen.placements) {
            if (p.row == 7 && p.col == 12) blocksRow7 = true;
        }
        assertTrue(blocksRow7, "Orca endgame should block opponent's 3E rack-out on Row 7");
        System.out.printf("PASS Test 3: Orca delegated endgame cleanly in %.2f ms.%n", wallMs);
    }

    private static Board buildMidgameBoard() {
        Board board = new Board();
        placeHorizontal(board, 7, 5, new Tile[]{
                num("12", 3), op("-", 2), num("4", 2), eq(), num("8", 2)
        });
        board.placeTile(5, 7, num("10", 3));
        board.placeTile(6, 7, op("-", 2));
        board.placeTile(8, 7, eq());
        board.placeTile(9, 7, num("6", 2));
        board.placeTile(9, 8, op("+", 2));
        board.placeTile(9, 9, num("3", 1));
        board.placeTile(9, 10, eq());
        board.placeTile(9, 11, num("9", 2));
        return board;
    }

    private static void verifyValidPlayCandidate(Board origBoard, List<Tile> liveRack, MoveCandidate cand, String label) {
        Board sim = origBoard.copy();
        List<PlacementRecord> placed = new ArrayList<>();
        Set<Tile> liveSet = Collections.newSetFromMap(new IdentityHashMap<>());
        liveSet.addAll(liveRack);

        for (int i = 0; i < cand.placements.size(); i++) {
            PlacementRecord p = cand.placements.get(i);
            assertTrue(liveSet.contains(p.tile), label + ": placement tile must reference live rack tile");
            Tile copy = new Tile(p.tile.getType(), p.tile.getFaceValue(), p.tile.getScore());
            copy.setChosenValue(cand.chosenValues.get(i));
            sim.placeTile(p.row, p.col, copy);
            placed.add(new PlacementRecord(p.row, p.col, copy));
        }
        assertTrue(EquationValidator.isValid(sim), label + ": applied candidate must be valid");
        int score = ScoreCalculator.calculateScore(placed, sim);
        assertTrue(score == cand.rawScore, label + ": score mismatch " + score + " vs " + cand.rawScore);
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
                    assertTrue(cur == tiles[r][c], label + ": Board mutated at (" + r + "," + c + ")");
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
                assertTrue(rack.get(i) == tiles.get(i), label + ": Rack tile mutated at index " + i);
                assertTrue(Objects.equals(rack.get(i).getChosenValue(), chosen.get(i)),
                        label + ": Rack tile chosenValue mutated at index " + i);
            }
        }
    }
}
