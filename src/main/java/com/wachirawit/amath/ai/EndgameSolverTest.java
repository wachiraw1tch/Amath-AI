package com.wachirawit.amath.ai;

import com.wachirawit.amath.engine.EquationValidator;
import com.wachirawit.amath.engine.ScoreCalculator;
import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.model.TilePool;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.util.*;

/**
 * Unit tests for Taipan 2.0's EndgameSolver (bag == 0):
 * 1. Blocking optimal line beats higher-raw-score greedy blunder.
 * 2. Optimal rack-out beats higher-raw-score non-rack-out move (2x opponent rack penalty).
 * 3. Live Board and Rack objects are strictly untouched after search.
 * 4. Search finishes strictly within 450 ms.
 * 5. BotV2 integration & exact opponent-rack derivation from unseen tiles.
 */
public class EndgameSolverTest {

    private static final double MAX_ALLOWED_MS = 450.0;

    public static void main(String[] args) {
        System.out.println("=== Taipan 2.0 EndgameSolver Test Suite ===");
        EndgameSolver solver = new EndgameSolver();

        testBlockingLineBeatsGreedyBlunder(solver);
        testRackOutBeatsHigherRawNonRackOut(solver);
        testBotV2EndgameDelegationAndLatency();
        testDeriveOpponentRackFromUnseenTiles();

        System.out.println("\nALL ENDGAME SOLVER TESTS PASSED!");
    }

    /**
     * Test 1: Blocking optimal line beats higher-raw-score greedy blunder.
     *
     * Board:
     * - Row 7 cols 7..11: 19 - 7 = 12 (base 15 pts; cells (7,12),(7,13),(7,14=3E) open)
     * - Col 7 rows 7..11: 19 - 6 = 13 (base 18 pts; cells (12,7),(13,7),(14,7=3E) open)
     *
     * Scores: myScore = 220, oppScore = 200 (ahead by +20).
     * My Rack : [ +(2), 0(1), 17(6) ] -> cannot rack out on turn 1.
     *   - Greedy move on Col 7: +@(12,7), 0@(13,7) -> +21 pts, but leaves Row 7 3E open!
     *     Opponent immediately plays =@(7,12), 1@(7,13), 2@(7,14[3E]) -> +54 pts & RACKS OUT (-12 penalty) => LOSS (-25)!
     *   - Blocking move on Row 7: +@(7,12), 0@(7,13) -> +18 pts (lower rawScore!), blocks Row 7 3E!
     *     Opponent can at most play 1@(7,4), 2@(7,5), =@(7,6) for ~22 pts & rack-out (-12) => WIN (+4)!
     */
    private static void testBlockingLineBeatsGreedyBlunder(EndgameSolver solver) {
        System.out.println("\n--- Test 1: Blocking Optimal Line vs Greedy Blunder ---");
        Board board = buildBlockingPuzzleBoard();
        assertTrue(EquationValidator.isValid(board), "Test 1 initial board must be valid");

        List<Tile> myRack = new ArrayList<>(Arrays.asList(
                op("+", 2), num("0", 1), num("17", 6)
        ));
        List<Tile> oppRack = new ArrayList<>(Arrays.asList(
                eq(), num("1", 1), num("2", 1)
        ));

        BoardSnapshot boardSnap = new BoardSnapshot(board);
        RackSnapshot myRackSnap = new RackSnapshot(myRack);
        RackSnapshot oppRackSnap = new RackSnapshot(oppRack);

        long t0 = System.nanoTime();
        EndgameSolver.Result res = solver.solve(board, myRack, oppRack, 220, 200, 0);
        double wallMs = (System.nanoTime() - t0) / 1_000_000.0;

        System.out.printf("Chosen Move   : %s%n", BotV2.sanitizeConsole(String.valueOf(res.bestMove)));
        System.out.printf("Stats         : depth=%d, nodes=%d, spread=%+.1f, exact=%s, time=%.2fms (wall=%.2fms)%n",
                res.depthReached, res.nodesVisited, res.bestSpread, res.exactSolved, res.elapsedMs, wallMs);

        // Verify immutability of live board and racks
        boardSnap.assertUnchanged(board, "Test 1");
        myRackSnap.assertUnchanged(myRack, "Test 1 myRack");
        oppRackSnap.assertUnchanged(oppRack, "Test 1 oppRack");

        // Verify latency bound
        assertTrue(wallMs <= MAX_ALLOWED_MS,
                String.format("Test 1 exceeded %.0fms limit: %.2fms", MAX_ALLOWED_MS, wallMs));

        // Verify solver chose the blocking move at (7,12) & (7,13), NOT the greedy +21 move on Col 7
        assertTrue(res.bestMove != null && res.bestMove.actionType == MoveCandidate.ACTION_PLAY,
                "Test 1 must return a PLAY move");
        assertTrue(placesOnCell(res.bestMove, 7, 12) && placesOnCell(res.bestMove, 7, 13),
                "Test 1 FAILED: expected blocking move on (7,12)-(7,13), got " + res.bestMove);
        assertTrue(res.bestSpread > 0.0,
                "Test 1 FAILED: blocking line should achieve winning spread > 0, got " + res.bestSpread);

        // Verify returned placements reference live myRack tiles and produce valid board
        verifyValidAppliedMove(board, myRack, res.bestMove, "Test 1");
        System.out.println("PASS Test 1: Solver blocked opponent's 3E rack-out instead of greedy +21 blunder.");
    }

    /**
     * Test 2: Immediate Rack-out beats higher-raw-score non-rack-out play.
     *
     * Board:
     * - Row 7 cols 7..11: 1 + 1 = 2 (base 5 pts; (7,12),(7,13),(7,14=3E) open)
     * - Col 7 rows 7..12: 1 + 17 = 18 -> (7,7)=1(1), (8,7)=+(2), (9,7)=17(6), (10,7)==(1), (11,7)=1(1), (12,7)=8(2)
     *   (base 13 pts; (13,7) normal, (14,7)=3E open!)
     *
     * Scores: myScore = 200, oppScore = 200.
     * My Rack : [ +(2), 0(1), 19(7) ]? Wait -> let's use [ =(1), 2(1) ] (2 tiles!) vs [ +(2), 0(1) ]:
     *   Actually, with My Rack = [ +(2), 0(1), =(1), 2(1) ]? Let's make 1 move empty rack and another move score higher raw:
     *   My Rack = [ +(2), 0(1), =(1), 2(1) ]? No, simpler:
     *   Row 7 cols 7..11: 1 + 2 = 3 (base 5 pts)
     *   Col 7 rows 7..12: 1 + 18 = 19 -> (7,7)=1(1), (8,7)=+(2), (9,7)=18(4), (10,7)==(1), (11,7)=1(1), (12,7)=9(2) (base 11 pts; (13,7),(14,7=3E) open!)
     *   My Rack = [ +(2), 0(1), 2(1), -(2), 2(1) ]? Even cleaner:
     *   My Rack = [ =(1), 3(1) ] (2 tiles, can RACK OUT on Row 7: 1+2=3=3 for +7 pts + 2*oppRack(13)=+26 -> +33 spread!)
     *   Wait: can [ =(1), 3(1) ] also play a single tile for higher raw? No.
     *   What if My Rack = [ +(2), 0(1), =(1), 1(1), 9(2) ]? No, we want a 2-tile play scoring MORE raw than a 3-tile rack-out!
     *   YES!
     *   - Col 7 rows 7..12: 1(1) + 18(4) = 1 9 (base 11 pts; (13,7) normal, (14,7)=3E!)
     *     Playing +(2)@(13,7), 0(1)@(14,7[3E]) uses ONLY 2 tiles (leaving 1 tile in rack) and scores (11+2+1)*3 = +42 raw!
     *   - Row 7 cols 7..10: 2(1) - 2(1) = 0? No, Row 7 shares (7,7)=1(1):
     *     Row 7 cols 7..11: 1(1) + 4(2) = 5(2) (base 7 pts).
     *     My Rack (3 tiles): [ +(2), 0(1), 5(2)? ] -> wait: can 3 tiles [ +(2), 0(1), =(1)? ] rack out?
     *     What 3 tiles contain `+` and `0` (so 2-tile 3E on Col 7 scores +42!) AND ALL 3 tiles can rack out on Row 7?
     *     `0`, `+`, `0` -> wait `= 0`? No, `+ 0` is 2 tiles; `= 5` is 2 tiles; `+ 1 - 1` is 4 tiles.
     *     `+ 0` + `1`? On Row 7 `1 + 9 = 10` -> `1 + 9 = 10 + 0` (2 tiles).
     *     On Row 7 `1 + 0 = 1`: can we play `0 +` on left? 2 tiles.
     *     AHA! `10` = `1` `0`! Wait: if My Rack = [ `+(2)`, `0(1)`, `5(2)` ] -> can't form 3-tile extension unless...
     *     YES! `1(1) + 4(2) = 5(2)` on Row 7 (`7..11`) -> prepend `0`? No.
     *     What about **prefix + suffix balanced**? No, simplest:
     *     My Rack = [ `+(2)`, `0(1)`, `=(1)`, `5(2)` ] (4 tiles):
     *     - 2-tile Greedy on Col 7 (hits 3E at (14,7)): `+(2)@(13,7), 0(1)@(14,7)` -> `(11+2+1)*3 = +42` raw, LEAVES `[=(1), 5(2)]`!
     *     - 4-tile RACK-OUT on Row 7: `+(2)@(7,12), 0(1)@(7,13), =(1)@(7,14[3E])`? Wait, 4 tiles needs 4 cells!
     *     Even simpler: Row 7 cols `7..10`? Min valid eq is 5 cells (`1+4=5` at `5..9`, sharing `(7,7)` as `=`!).
     *     YES!! Put `1(1) + 4(2) = 5(2)` at `(7,5)..(7,9)` so `(7,7)` is `+`? Wait:
     *     - `(7,5)=1`, `(7,6)=+`, `(7,7)=4`, `(7,8)==`, `(7,9)=5`.
     *     - Col 7 rows `7..12`: `4(2) + 15(4) = 1(1) 9(2)` -> `(7,7)=4(2)`, `(8,7)=+(2)`, `(9,7)=15(4)`, `(10,7)==(1)`, `(11,7)=1(1)`, `(12,7)=9(2)`! Base = 12 pts!
     *       - 2-tile Greedy on Col 7: `+(2)@(13,7), 0(1)@(14,7[3E])` -> `(12+2+1)*3 = +45` raw! Leaves `[=(1), 5(2)]` (3 pts).
     *     - On Row 7 `(7,5)..(7,9)` = `1 + 4 = 5`:
     *       - 4-tile RACK-OUT at `(7,10)..(7,13)`: `+(2)@(7,10), 0(1)@(7,11[2P]), =(1)@(7,12), 5(2)@(7,13)` -> `1+4=5+0=5`!
     *         Raw score = `1+2+2+1+2 + 2 + (1*2) + 1 + 2 = 15` raw (MUCH LOWER than +45!),
     *         BUT Opponent holds `[ 19(7), 17(6), 13(6), 11(4) ]` (sum = 23 -> **2x penalty = +46**!!)!
     *         - RACK-OUT spread = `+15 + 46 = +61` (and game ends immediately!)
     *         - Greedy `+45` spread: leaves `[=, 5]`, opponent plays? Even if opponent passes, I might still have to spend a turn or opponent plays `19` / `17` / `13` (e.g. if opp has `[19(7), 17(6), 13(6), -(2), =(1), 6(2)]` opp drops huge tiles and scores!).
     */
    private static void testRackOutBeatsHigherRawNonRackOut(EndgameSolver solver) {
        System.out.println("\n--- Test 2: Rack-Out Optimal Line vs Higher-Raw Non-Rack-Out ---");
        Board board = new Board();

        // Row 7 cols 5..9: 1 + 4 = 5 (covers START (7,7) with 4(2))
        placeHorizontal(board, 7, 5, new Tile[]{
                num("1", 1), op("+", 2), num("4", 2), eq(), num("5", 2)
        });
        // Col 7 rows 7..12: 4 + 15 = 1 9 (shares 4(2) at (7,7); (13,7) normal, (14,7)=3E open)
        board.placeTile(8, 7, op("+", 2));
        board.placeTile(9, 7, num("15", 4));
        board.placeTile(10, 7, eq());
        board.placeTile(11, 7, num("1", 1));
        board.placeTile(12, 7, num("9", 2));

        assertTrue(EquationValidator.isValid(board), "Test 2 initial board must be valid");

        // My Rack: +(2), 0(1), =(1), 5(2)
        // - Non-rack-out greedy move on Col 7: +@(13,7), 0@(14,7[3E]) scores +45 raw,
        //   but Opponent immediately racks out on Row 7 with =17-12 (+26 raw + 2*3 penalty) => LOSS (-7)!
        // - Immediate rack-out on Row 7: +0=5 at (7,10)..(7,13) scores +15 raw + 2*oppRack(12)=+24 => WIN (+19)!
        List<Tile> myRack = new ArrayList<>(Arrays.asList(
                op("+", 2), num("0", 1), eq(), num("5", 2)
        ));
        List<Tile> oppRack = new ArrayList<>(Arrays.asList(
                eq(), num("17", 6), op("-", 2), num("12", 3)
        ));

        BoardSnapshot boardSnap = new BoardSnapshot(board);
        RackSnapshot myRackSnap = new RackSnapshot(myRack);

        long t0 = System.nanoTime();
        EndgameSolver.Result res = solver.solve(board, myRack, oppRack, 200, 220, 0);
        double wallMs = (System.nanoTime() - t0) / 1_000_000.0;

        System.out.printf("Chosen Move   : %s%n", BotV2.sanitizeConsole(String.valueOf(res.bestMove)));
        System.out.printf("Stats         : depth=%d, nodes=%d, spread=%+.1f, exact=%s, time=%.2fms (wall=%.2fms)%n",
                res.depthReached, res.nodesVisited, res.bestSpread, res.exactSolved, res.elapsedMs, wallMs);

        boardSnap.assertUnchanged(board, "Test 2");
        myRackSnap.assertUnchanged(myRack, "Test 2 myRack");
        assertTrue(wallMs <= MAX_ALLOWED_MS,
                String.format("Test 2 exceeded %.0fms limit: %.2fms", MAX_ALLOWED_MS, wallMs));

        assertTrue(res.bestMove != null && res.bestMove.actionType == MoveCandidate.ACTION_PLAY,
                "Test 2 must return a PLAY move");
        assertTrue(res.bestMove.leaveRack.isEmpty(),
                "Test 2 FAILED: expected immediate rack-out move, got " + res.bestMove);
        assertTrue(res.bestSpread > 0.0,
                "Test 2 FAILED: rack-out should swing -20 deficit into a winning spread > 0, got " + res.bestSpread);

        verifyValidAppliedMove(board, myRack, res.bestMove, "Test 2");
        System.out.println("PASS Test 2: Solver chose +15 rack-out (swinging to WIN via 2x opp penalty) over +45 non-rack-out.");
    }

    /**
     * Test 3: Verify BotV2 delegates to EndgameSolver when bag == 0 & enableEndgameSolver == true,
     * logs [Taipan 2.0] EndgameSolver: ..., finishes under 450 ms, and applies the move cleanly.
     */
    private static void testBotV2EndgameDelegationAndLatency() {
        System.out.println("\n--- Test 3: BotV2 EndgameSolver Delegation & Latency ---");
        Board board = buildBlockingPuzzleBoard();
        List<Tile> myRack = new ArrayList<>(Arrays.asList(
                op("+", 2), num("0", 1), num("17", 6)
        ));
        List<Tile> oppRack = new ArrayList<>(Arrays.asList(
                eq(), num("1", 1), num("2", 1)
        ));

        BotV2 bot = new BotV2(BotV2.DISPLAY_NAME, 1500L, new MoveGeneratorV2(), new MoveEvaluatorV2(null, 25, 6), true);
        assertTrue(bot.isEnableEndgameSolver(), "BotV2.enableEndgameSolver must default to true");

        long t0 = System.nanoTime();
        List<PlacementRecord> applied = bot.makeMove(board, myRack, 0, false, 24, 220, 200, 0, oppRack);
        double wallMs = (System.nanoTime() - t0) / 1_000_000.0;

        assertTrue(bot.getLastEndgameResult() != null, "BotV2 must record lastEndgameResult when bag == 0");
        assertTrue(bot.getLastEndgameTimeMs() >= 0.0 && bot.getLastEndgameTimeMs() <= MAX_ALLOWED_MS,
                "BotV2 endgame time out of range: " + bot.getLastEndgameTimeMs());
        assertTrue(wallMs <= MAX_ALLOWED_MS,
                String.format("Test 3 exceeded %.0fms limit: %.2fms", MAX_ALLOWED_MS, wallMs));
        assertTrue(!applied.isEmpty(), "BotV2 must apply blocking move");
        assertTrue(EquationValidator.isValid(board), "Board after BotV2 move must be valid");
        assertTrue(myRack.size() == 1 && "17".equals(myRack.get(0).getFaceValue()),
                "BotV2 must remove exactly the 2 placed tiles from live rack, leaving [17]");
        System.out.printf("PASS Test 3: BotV2 delegated to EndgameSolver and applied blocking move in %.2f ms.%n", wallMs);
    }

    /**
     * Test 4: Verify deriveOpponentRack recovers exact unseen tiles when tilesInBag == 0.
     */
    private static void testDeriveOpponentRackFromUnseenTiles() {
        System.out.println("\n--- Test 4: Exact Opponent Rack Derivation (bag == 0) ---");
        TilePool pool = new TilePool(42L);
        List<Tile> myRack = new ArrayList<>();
        List<Tile> trueOppRack = new ArrayList<>();
        for (int i = 0; i < 5; i++) myRack.add(pool.drawTile());
        for (int i = 0; i < 6; i++) trueOppRack.add(pool.drawTile());

        // Place all remaining 89 tiles onto a board (assigning chosenValues to blanks/specials)
        Board board = new Board();
        int idx = 0;
        while (!pool.isEmpty()) {
            Tile t = pool.drawTile();
            if (t.getType() == Tile.Type.BLANK) t.setChosenValue("5");
            else if ("+/-".equals(t.getFaceValue())) t.setChosenValue("+");
            else if ("x/÷".equals(t.getFaceValue())) t.setChosenValue("x");
            board.placeTile(idx / 15, idx % 15, t);
            idx++;
        }

        List<Tile> derived = EndgameSolver.deriveOpponentRack(board, myRack);
        assertTrue(derived.size() == trueOppRack.size(),
                "Derived oppRack size mismatch: " + derived.size() + " vs " + trueOppRack.size());

        List<String> expectedKeys = rackKeys(trueOppRack);
        List<String> actualKeys = rackKeys(derived);
        assertTrue(expectedKeys.equals(actualKeys),
                "Derived oppRack tiles mismatch: expected " + expectedKeys + " got " + actualKeys);
        System.out.println("PASS Test 4: deriveOpponentRack matched exact 6 opponent tiles: " + actualKeys);
    }

    private static Board buildBlockingPuzzleBoard() {
        Board board = new Board();
        // Row 7 cols 7..11: 19 - 7 = 12 (base 15 pts; (7,12),(7,13),(7,14=3E) open)
        placeHorizontal(board, 7, 7, new Tile[]{
                num("19", 7), op("-", 2), num("7", 2), eq(), num("12", 3)
        });
        // Col 7 rows 8..11: - 6 = 13 (with 19 at (7,7) -> 19 - 6 = 13, base 18 pts)
        board.placeTile(8, 7, op("-", 2));
        board.placeTile(9, 7, num("6", 2));
        board.placeTile(10, 7, eq());
        board.placeTile(11, 7, num("13", 6));
        return board;
    }

    private static boolean placesOnCell(MoveCandidate cand, int row, int col) {
        for (PlacementRecord p : cand.placements) {
            if (p.row == row && p.col == col) return true;
        }
        return false;
    }

    private static void verifyValidAppliedMove(Board origBoard, List<Tile> liveRack, MoveCandidate cand, String label) {
        Board sim = origBoard.copy();
        List<PlacementRecord> placed = new ArrayList<>();
        Set<Tile> liveSet = Collections.newSetFromMap(new IdentityHashMap<>());
        liveSet.addAll(liveRack);

        for (int i = 0; i < cand.placements.size(); i++) {
            PlacementRecord p = cand.placements.get(i);
            assertTrue(liveSet.contains(p.tile), label + ": returned placement tile must reference live myRack tile");
            Tile copy = new Tile(p.tile.getType(), p.tile.getFaceValue(), p.tile.getScore());
            copy.setChosenValue(cand.chosenValues.get(i));
            sim.placeTile(p.row, p.col, copy);
            placed.add(new PlacementRecord(p.row, p.col, copy));
        }
        assertTrue(EquationValidator.isValid(sim), label + ": applied bestMove must be valid");
        int score = ScoreCalculator.calculateScore(placed, sim);
        assertTrue(score == cand.rawScore, label + ": score mismatch " + score + " vs " + cand.rawScore);
    }

    private static List<String> rackKeys(List<Tile> rack) {
        List<String> keys = new ArrayList<>(rack.size());
        for (Tile t : rack) {
            String f = (t.getType() == Tile.Type.BLANK || t.getFaceValue().isEmpty()) ? "BLANK" : t.getFaceValue();
            keys.add(f + "#" + t.getScore());
        }
        Collections.sort(keys);
        return keys;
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
