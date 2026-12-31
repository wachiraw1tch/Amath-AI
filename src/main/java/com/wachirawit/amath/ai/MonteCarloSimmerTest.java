package com.wachirawit.amath.ai;

import com.wachirawit.amath.engine.EquationValidator;
import com.wachirawit.amath.engine.ScoreCalculator;
import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.util.*;

/**
 * Unit tests for Taipan 2.0's 2-Ply MonteCarloSimmer (tilesInBag > 0):
 * 1. Immutability of live Board and Rack + latency <= 400 ms + valid candidate selection.
 * 2. Deterministic CRN reproducibility on the exact same board/rack/state.
 * 3. Top EXCHANGE candidate inclusion when within 5% WinProb of #1.
 * 4. BotV2 integration (enableSimming=true, getLastSimTimeMs(), [Taipan 2.0] 2-Ply Sim log).
 */
public class MonteCarloSimmerTest {

    private static final double MAX_ALLOWED_MS = 400.0;

    public static void main(String[] args) {
        System.out.println("=== Taipan 2.0 MonteCarloSimmer Test Suite ===");
        MoveGeneratorV2 generator = new MoveGeneratorV2();
        WinProbEvaluator ml = WinProbEvaluator.loadDefault();
        MoveEvaluatorV2 evaluator = new MoveEvaluatorV2(ml, MoveEvaluatorV2.DEFAULT_TOP_K_PLAY, MoveEvaluatorV2.DEFAULT_TOP_K_EXCHANGE);
        MonteCarloSimmer simmer = new MonteCarloSimmer(generator, ml);

        testImmutabilityLatencyAndValidSelection(generator, evaluator, simmer);
        testDeterministicCrnOutput(generator, evaluator, ml);
        testExchangeInclusionWithinFivePercent(generator, ml);
        testBotV2SimmingIntegration(generator, evaluator);

        System.out.println("\nALL MONTE CARLO SIMMER TESTS PASSED!");
    }

    /**
     * Test 1: Live Board and Rack remain completely untouched, latency <= 400 ms,
     * and the selected candidate is legal and valid.
     */
    private static void testImmutabilityLatencyAndValidSelection(MoveGeneratorV2 generator,
                                                                 MoveEvaluatorV2 evaluator,
                                                                 MonteCarloSimmer simmer) {
        System.out.println("\n--- Test 1: Immutability, Latency (<= 400ms), and Valid Selection ---");
        Board board = buildMidgameBoard();
        assertTrue(EquationValidator.isValid(board), "Test 1 initial board must be valid");

        List<Tile> rack = new ArrayList<>(Arrays.asList(
                num("2", 1), op("+", 2), num("5", 2), eq(),
                num("7", 2), num("1", 1), op("-", 2), num("9", 2)
        ));

        BoardSnapshot boardSnap = new BoardSnapshot(board);
        RackSnapshot rackSnap = new RackSnapshot(rack);

        List<MoveCandidate> generated = generator.generateCandidates(board, rack, 42, 200L);
        List<MoveCandidate> ranked = evaluator.evaluateAndRank(generated, board, true, 9, 42, 180, 175);
        assertTrue(ranked.size() >= 2, "Test 1 requires at least 2 ranked candidates");

        long t0 = System.nanoTime();
        MonteCarloSimmer.Result res = simmer.simulate(ranked, board, rack, 42, true, 9, 180, 175);
        double wallMs = (System.nanoTime() - t0) / 1_000_000.0;

        System.out.printf("Selected      : %s%n", BotV2.sanitizeConsole(String.valueOf(res.bestMove)));
        System.out.printf("Stats         : cands=%d, rollouts=%d, 1plyWP=%.2f%%, 2plyWP=%.2f%%, time=%.2fms (wall=%.2fms)%n",
                res.candidatesEvaluated, res.rolloutsCompleted,
                res.bestOnePlyWinProb * 100.0, res.bestTwoPlyWinProb * 100.0,
                res.elapsedMs, wallMs);

        boardSnap.assertUnchanged(board, "Test 1");
        rackSnap.assertUnchanged(rack, "Test 1");

        assertTrue(wallMs <= MAX_ALLOWED_MS,
                String.format("Test 1 exceeded %.0fms limit: wall=%.2fms, res=%.2fms", MAX_ALLOWED_MS, wallMs, res.elapsedMs));
        assertTrue(res.bestMove != null, "Test 1 must return a non-null candidate");
        assertTrue(res.candidatesEvaluated >= 2 && res.candidatesEvaluated <= MonteCarloSimmer.DEFAULT_TOP_K,
                "Test 1 evaluated candidate count out of range: " + res.candidatesEvaluated);
        assertTrue(res.rolloutsCompleted >= 1, "Test 1 must complete at least 1 full rollout");
        assertTrue(res.bestTwoPlyWinProb >= 0.0 && res.bestTwoPlyWinProb <= 1.0,
                "Test 1 2-ply WinProb out of [0,1]: " + res.bestTwoPlyWinProb);

        if (res.bestMove.actionType == MoveCandidate.ACTION_PLAY) {
            verifyValidPlayCandidate(board, rack, res.bestMove, "Test 1");
        }
        System.out.println("PASS Test 1: Board & Rack untouched, valid move selected within latency budget.");
    }

    /**
     * Test 2: Deterministic CRN reproducibility — running two identical fixed-rollout simulations
     * on the exact same position produces bit-for-bit identical 2-ply WinProbs and move choice.
     */
    private static void testDeterministicCrnOutput(MoveGeneratorV2 generator,
                                                   MoveEvaluatorV2 evaluator,
                                                   WinProbEvaluator ml) {
        System.out.println("\n--- Test 2: Deterministic CRN Reproducibility ---");
        Board board = buildMidgameBoard();
        List<Tile> rack = new ArrayList<>(Arrays.asList(
                num("2", 1), op("+", 2), num("5", 2), eq(),
                num("7", 2), num("1", 1), op("-", 2), num("9", 2)
        ));

        List<MoveCandidate> generated = generator.generateCandidates(board, rack, 42, 200L);
        List<MoveCandidate> ranked = evaluator.evaluateAndRank(generated, board, false, 10, 42, 210, 190);

        // Use a dedicated simmer with fixed 4 rollouts and ample per-node budget so MoveGeneratorV2
        // completes deterministically without wall-clock cutoff jitter between cold/warm runs
        Board simpleBoard = new Board();
        placeHorizontal(simpleBoard, 7, 5, new Tile[]{
                num("12", 3), op("-", 2), num("4", 2), eq(), num("8", 2)
        });
        List<MoveCandidate> genSimple = generator.generateCandidates(simpleBoard, rack, 42, 300L);
        List<MoveCandidate> rankedSimple = evaluator.evaluateAndRank(genSimple, simpleBoard, false, 4, 42, 210, 190);
        MonteCarloSimmer detSimmer = new MonteCarloSimmer(generator, ml, 4, 4, 15000L, 250L);

        MonteCarloSimmer.Result r1 = detSimmer.simulate(rankedSimple, simpleBoard, rack, 42, false, 4, 210, 190);
        MonteCarloSimmer.Result r2 = detSimmer.simulate(rankedSimple, simpleBoard, rack, 42, false, 4, 210, 190);

        assertTrue(r1.rolloutsCompleted == 4 && r2.rolloutsCompleted == 4,
                "Both runs must complete 4 rollouts: r1=" + r1.rolloutsCompleted + ", r2=" + r2.rolloutsCompleted);
        assertTrue(r1.bestMove == r2.bestMove,
                "Deterministic CRN runs must select the exact same MoveCandidate");
        assertTrue(Double.compare(r1.bestTwoPlyWinProb, r2.bestTwoPlyWinProb) == 0,
                "Deterministic CRN best 2-ply WinProb mismatch: " + r1.bestTwoPlyWinProb + " vs " + r2.bestTwoPlyWinProb);
        assertTrue(r1.stats.size() == r2.stats.size(), "Stats list sizes must match");
        for (int i = 0; i < r1.stats.size(); i++) {
            double wp1 = r1.stats.get(i).twoPlyWinProb;
            double wp2 = r2.stats.get(i).twoPlyWinProb;
            assertTrue(Double.compare(wp1, wp2) == 0,
                    "Candidate #" + i + " 2-ply WinProb mismatch: " + wp1 + " vs " + wp2);
        }

        System.out.printf("PASS Test 2: Identical CRN results across 2 runs -> %s (2plyWP=%.4f%%, rollouts=%d)%n",
                BotV2.sanitizeConsole(String.valueOf(r1.bestMove)), r1.bestTwoPlyWinProb * 100.0, r1.rolloutsCompleted);
    }

    /**
     * Test 3: Verify top EXCHANGE candidate is injected into Top-K when within 5% WinProb of #1.
     */
    private static void testExchangeInclusionWithinFivePercent(MoveGeneratorV2 generator, WinProbEvaluator ml) {
        System.out.println("\n--- Test 3: Top EXCHANGE Inclusion Within 5% WinProb Gap ---");
        Board board = buildMidgameBoard();
        List<Tile> rack = new ArrayList<>(Arrays.asList(
                num("1", 1), op("+", 2), num("2", 1), eq(),
                num("3", 1), num("4", 2), num("5", 2), num("6", 2)
        ));

        List<MoveCandidate> generated = generator.generateCandidates(board, rack, 40, 200L);
        List<MoveCandidate> plays = new ArrayList<>();
        MoveCandidate exchangeCand = null;
        for (MoveCandidate c : generated) {
            if (c.actionType == MoveCandidate.ACTION_PLAY && plays.size() < 6) {
                plays.add(c);
            } else if (c.actionType == MoveCandidate.ACTION_EXCHANGE && exchangeCand == null) {
                exchangeCand = c;
            }
        }
        assertTrue(plays.size() == 6 && exchangeCand != null, "Test 3 setup requires 6 PLAY moves + 1 EXCHANGE");

        // Rank 6 PLAY moves at 0.55..0.52 and place EXCHANGE at index 6 with 0.525 (within 5% of 0.55)
        List<MoveCandidate> syntheticRanked = new ArrayList<>(7);
        for (int i = 0; i < 6; i++) {
            plays.get(i).winProb = 0.55 - i * 0.004;
            syntheticRanked.add(plays.get(i));
        }
        exchangeCand.winProb = 0.525; // gap = 0.025 <= 0.05
        syntheticRanked.add(exchangeCand);

        MonteCarloSimmer simmer = new MonteCarloSimmer(generator, ml, 6, 3, 300L);
        MonteCarloSimmer.Result res = simmer.simulate(syntheticRanked, board, rack, 40, true, 8, 160, 160);

        boolean foundExchangeInShortlist = false;
        for (MonteCarloSimmer.CandidateStat st : res.stats) {
            if (st.candidate == exchangeCand) {
                foundExchangeInShortlist = true;
                break;
            }
        }
        assertTrue(res.candidatesEvaluated == 6, "Shortlist size must remain capped at K=6");
        assertTrue(foundExchangeInShortlist, "Top EXCHANGE within 5% of #1 must be included in Top-6");
        assertTrue(res.elapsedMs <= MAX_ALLOWED_MS, "Test 3 exceeded 400ms budget: " + res.elapsedMs);
        System.out.printf("PASS Test 3: EXCHANGE candidate included in Top-6 (rollouts=%d, time=%.2fms)%n",
                res.rolloutsCompleted, res.elapsedMs);
    }

    /**
     * Test 4: Verify BotV2 runs MonteCarloSimmer when tilesInBag > 0 and enableSimming == true,
     * logs [Taipan 2.0] 2-Ply Sim: ..., stays within latency bounds, and applies the chosen move cleanly.
     */
    private static void testBotV2SimmingIntegration(MoveGeneratorV2 generator, MoveEvaluatorV2 evaluator) {
        System.out.println("\n--- Test 4: BotV2 2-Ply Simming Integration ---");
        Board board = buildMidgameBoard();
        List<Tile> rack = new ArrayList<>(Arrays.asList(
                num("2", 1), op("+", 2), num("5", 2), eq(),
                num("7", 2), num("1", 1), op("-", 2), num("9", 2)
        ));

        BotV2 bot = new BotV2(BotV2.DISPLAY_NAME, 200L, generator, evaluator, true);
        assertTrue(bot.isEnableSimming(), "BotV2.enableSimming must default to true");

        List<PlacementRecord> applied = bot.makeMove(board, rack, 40, true, 9, 180, 175);
        assertTrue(bot.getLastSimResult() != null, "BotV2 must record lastSimResult when bag > 0 & enableSimming=true");
        assertTrue(bot.getLastSimTimeMs() >= 0.0 && bot.getLastSimTimeMs() <= MAX_ALLOWED_MS,
                "BotV2 sim time exceeded 400ms: " + bot.getLastSimTimeMs());
        assertTrue(bot.getLastSimRollouts() >= 1, "BotV2 must execute >= 1 sim rollout");
        assertTrue(EquationValidator.isValid(board), "Board after BotV2 move must remain valid");
        if (!applied.isEmpty()) {
            assertTrue(rack.size() == 8 - applied.size(), "Rack size must match placed tiles count");
        }
        System.out.printf("PASS Test 4: BotV2 integrated 2-Ply Sim cleanly (rollouts=%d, simTime=%.2fms)%n",
                bot.getLastSimRollouts(), bot.getLastSimTimeMs());
    }

    private static Board buildMidgameBoard() {
        Board board = new Board();
        // Row 7 cols 5..11: 12 - 4 = 8 (covers START (7,7))
        placeHorizontal(board, 7, 5, new Tile[]{
                num("12", 3), op("-", 2), num("4", 2), eq(), num("8", 2)
        });
        // Col 7 rows 5..9: 10 - 4 = 6 (shares 4 at (7,7))
        board.placeTile(5, 7, num("10", 3));
        board.placeTile(6, 7, op("-", 2));
        board.placeTile(8, 7, eq());
        board.placeTile(9, 7, num("6", 2));
        // Row 9 cols 7..11: 6 + 3 = 9 (shares 6 at (9,7), opens area near 2E/3E)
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
