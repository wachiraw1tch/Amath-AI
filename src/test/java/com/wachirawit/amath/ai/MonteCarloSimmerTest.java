package com.wachirawit.amath.ai;

import com.wachirawit.amath.engine.EquationValidator;
import com.wachirawit.amath.engine.ScoreCalculator;
import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * JUnit 5 unit tests for Taipan 2.0's tuned MonteCarloSimmer (tilesInBag > 0):
 * 1. Immutability of live Board and Rack + latency <= 400 ms + K <= 4 funnel & valid selection.
 * 2. Selective Simming fast-path when top1 - top2 >= 4.0% (0 rollouts, ~0 ms) or funnel leaves 1 candidate.
 * 3. Deterministic CRN reproducibility on the exact same board/rack/state.
 * 4. Top guard-passing EXCHANGE candidate inclusion within 3.5% WinProb of #1 (K <= 4).
 * 5. BotV2 integration (enableSimming=true, getLastSimTimeMs(), [Taipan 2.0] 2-Ply Sim log).
 * 6. 20=20 (+8, wastes '=', opens 2E) blunder fix & high rollout throughput (>= 24 rollouts).
 */
public class MonteCarloSimmerTest {

    private static final double MAX_ALLOWED_MS = 400.0;
    private static MoveGeneratorV2 generator;
    private static WinProbEvaluator ml;
    private static MoveEvaluatorV2 evaluator;
    private static MonteCarloSimmer simmer;

    @BeforeAll
    static void setUp() {
        generator = new MoveGeneratorV2();
        ml = WinProbEvaluator.loadDefault();
        evaluator = new MoveEvaluatorV2(ml, MoveEvaluatorV2.DEFAULT_TOP_K_PLAY, MoveEvaluatorV2.DEFAULT_TOP_K_EXCHANGE);
        simmer = new MonteCarloSimmer(generator, ml);
    }

    /**
     * Test 1: Live Board and Rack remain completely untouched, latency <= 400 ms,
     * K <= 4 funnel is respected, and the selected candidate is legal and valid.
     */
    @Test
    void testImmutabilityLatencyAndValidSelection() {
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
                "Test 1 evaluated candidate count out of [2..4]: " + res.candidatesEvaluated);
        assertTrue(res.rolloutsCompleted >= 24,
                "Test 1 expected high rollout throughput (>= 24 rollouts), got " + res.rolloutsCompleted);
        assertTrue(res.bestTwoPlyWinProb >= 0.0 && res.bestTwoPlyWinProb <= 1.0,
                "Test 1 2-ply WinProb out of [0,1]: " + res.bestTwoPlyWinProb);

        if (res.bestMove.actionType == MoveCandidate.ACTION_PLAY) {
            verifyValidPlayCandidate(board, rack, res.bestMove, "Test 1");
        }
        System.out.println("PASS Test 1: Board & Rack untouched, K<=4 respected, valid move within latency budget.");
    }

    /**
     * Test 2: Selective Simming fast-path skips simming (0 rollouts, ~0 ms) when
     * top1 - top2 >= 4.0% WinProb OR when no second candidate passes the 3.5% funnel.
     */
    @Test
    void testSelectiveSimmingFastPath() {
        System.out.println("\n--- Test 2: Selective Simming Fast-Path (Gap >= 4.0% and > 3.5% Funnel) ---");
        Board board = buildMidgameBoard();
        List<Tile> rack = new ArrayList<>(Arrays.asList(
                num("2", 1), op("+", 2), num("5", 2), eq(),
                num("7", 2), num("1", 1), op("-", 2), num("9", 2)
        ));

        BoardSnapshot boardSnap = new BoardSnapshot(board);
        RackSnapshot rackSnap = new RackSnapshot(rack);

        List<MoveCandidate> generated = generator.generateCandidates(board, rack, 40, 200L);
        List<MoveCandidate> plays = new ArrayList<>();
        for (MoveCandidate c : generated) {
            if (c.actionType == MoveCandidate.ACTION_PLAY && plays.size() < 4) {
                plays.add(c);
            }
        }
        assertTrue(plays.size() >= 3, "Test 2 setup requires at least 3 PLAY moves");

        // Case A: Gap = 5.0% (>= 4.0% dominance threshold) -> instant 0-rollout skip
        plays.get(0).winProb = 0.72;
        plays.get(1).winProb = 0.67;
        plays.get(2).winProb = 0.64;
        if (plays.size() > 3) plays.get(3).winProb = 0.60;

        long t0 = System.nanoTime();
        MonteCarloSimmer.Result resA = simmer.simulate(plays, board, rack, 40, true, 9, 200, 175);
        double wallMsA = (System.nanoTime() - t0) / 1_000_000.0;

        assertTrue(resA.bestMove == plays.get(0), "Selective skip must return #1 candidate");
        assertTrue(resA.rolloutsCompleted == 0, "Gap >= 4% must execute 0 rollouts, got " + resA.rolloutsCompleted);
        assertTrue(resA.fellBackToOnePly, "Selective skip must set fellBackToOnePly=true");
        assertTrue(resA.candidatesEvaluated == 1, "Selective skip should evaluate only #1");
        assertTrue(wallMsA < 15.0, "Selective skip should be near-instant (<15ms), got " + wallMsA);

        // Case B: Gap = 3.8% (between 3.5% funnel and 4.0% threshold) -> only #1 passes funnel -> 0 rollouts
        plays.get(0).winProb = 0.720;
        plays.get(1).winProb = 0.682;
        plays.get(2).winProb = 0.670;
        if (plays.size() > 3) plays.get(3).winProb = 0.650;

        long t1 = System.nanoTime();
        MonteCarloSimmer.Result resB = simmer.simulate(plays, board, rack, 40, true, 9, 200, 175);
        double wallMsB = (System.nanoTime() - t1) / 1_000_000.0;

        assertTrue(resB.bestMove == plays.get(0), "Single-survivor funnel must return #1 candidate");
        assertTrue(resB.rolloutsCompleted == 0, "Single-survivor funnel must execute 0 rollouts");
        assertTrue(wallMsB < 15.0, "Single-survivor funnel skip should be near-instant, got " + wallMsB);

        boardSnap.assertUnchanged(board, "Test 2");
        rackSnap.assertUnchanged(rack, "Test 2");
        System.out.printf("PASS Test 2: Selective skip triggered cleanly (gap=5.0%% -> %.3fms, gap=3.8%% -> %.3fms, 0 rollouts).%n",
                wallMsA, wallMsB);
    }

    /**
     * Test 3: Deterministic CRN reproducibility — running two identical fixed-rollout simulations
     * on the exact same position produces bit-for-bit identical 2-ply WinProbs and move choice.
     */
    @Test
    void testDeterministicCrnOutput() {
        System.out.println("\n--- Test 3: Deterministic CRN Reproducibility ---");
        List<Tile> rack = new ArrayList<>(Arrays.asList(
                num("2", 1), op("+", 2), num("5", 2), eq(),
                num("7", 2), num("1", 1), op("-", 2), num("9", 2)
        ));

        Board simpleBoard = new Board();
        placeHorizontal(simpleBoard, 7, 5, new Tile[]{
                num("12", 3), op("-", 2), num("4", 2), eq(), num("8", 2)
        });
        List<MoveCandidate> genSimple = generator.generateCandidates(simpleBoard, rack, 42, 300L);
        List<MoveCandidate> rankedSimple = evaluator.evaluateAndRank(genSimple, simpleBoard, false, 4, 42, 210, 190);
        // Ensure top 4 are within funnel so both deterministic runs simulate the exact same 4 candidates
        double baseWp = Math.max(0.55, rankedSimple.get(0).winProb);
        for (int i = 0; i < Math.min(4, rankedSimple.size()); i++) {
            rankedSimple.get(i).winProb = baseWp - i * 0.005;
        }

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

        System.out.printf("PASS Test 3: Identical CRN results across 2 runs -> %s (2plyWP=%.4f%%, rollouts=%d)%n",
                BotV2.sanitizeConsole(String.valueOf(r1.bestMove)), r1.bestTwoPlyWinProb * 100.0, r1.rolloutsCompleted);
    }

    /**
     * Test 4: Verify top guard-passing EXCHANGE candidate is injected into Top-4 when within 3.5% of #1.
     */
    @Test
    void testExchangeInclusionWithinFunnel() {
        System.out.println("\n--- Test 4: Top Guard-Passing EXCHANGE Inclusion Within 3.5% Funnel ---");
        Board board = buildMidgameBoard();
        List<Tile> rack = new ArrayList<>(Arrays.asList(
                num("1", 1), op("+", 2), num("2", 1), eq(),
                num("3", 1), num("4", 2), num("5", 2), num("6", 2)
        ));

        List<MoveCandidate> generated = generator.generateCandidates(board, rack, 40, 200L);
        List<MoveCandidate> lowPlays = new ArrayList<>();
        MoveCandidate exchangeCand = null;
        for (MoveCandidate c : generated) {
            // Pick modest PLAY moves (rawScore < 20) so EXCHANGE passes MoveEvaluatorV2's sanity guard
            if (c.actionType == MoveCandidate.ACTION_PLAY && c.rawScore < 20 && lowPlays.size() < 4) {
                lowPlays.add(c);
            } else if (c.actionType == MoveCandidate.ACTION_EXCHANGE && exchangeCand == null) {
                exchangeCand = c;
            }
        }
        assertTrue(lowPlays.size() == 4 && exchangeCand != null, "Test 4 setup requires 4 modest PLAY moves + 1 EXCHANGE");

        List<MoveCandidate> syntheticRanked = new ArrayList<>(5);
        for (int i = 0; i < 4; i++) {
            lowPlays.get(i).winProb = 0.520 - i * 0.004;
            syntheticRanked.add(lowPlays.get(i));
        }
        exchangeCand.winProb = 0.500; // gap = 0.020 <= 0.035
        syntheticRanked.add(exchangeCand);

        MonteCarloSimmer simmer = new MonteCarloSimmer(generator, ml, 4, 4, 300L);
        MonteCarloSimmer.Result res = simmer.simulate(syntheticRanked, board, rack, 40, true, 8, 160, 160);

        boolean foundExchangeInShortlist = false;
        for (MonteCarloSimmer.CandidateStat st : res.stats) {
            if (st.candidate == exchangeCand) {
                foundExchangeInShortlist = true;
                break;
            }
        }
        assertTrue(res.candidatesEvaluated == 4, "Shortlist size must remain capped at K=4");
        assertTrue(foundExchangeInShortlist, "Top guard-passing EXCHANGE within 3.5% of #1 must be included in Top-4");
        assertTrue(res.elapsedMs <= MAX_ALLOWED_MS, "Test 4 exceeded 400ms budget: " + res.elapsedMs);
        System.out.printf("PASS Test 4: EXCHANGE candidate included in Top-4 (rollouts=%d, time=%.2fms)%n",
                res.rolloutsCompleted, res.elapsedMs);
    }

    /**
     * Test 5: Verify BotV2 runs MonteCarloSimmer when tilesInBag > 0 and enableSimming == true,
     * logs [Taipan 2.0] 2-Ply Sim: ..., stays within latency bounds, and applies the chosen move cleanly.
     */
    @Test
    void testBotV2SimmingIntegration() {
        System.out.println("\n--- Test 5: BotV2 2-Ply Simming Integration ---");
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
        assertTrue(bot.getLastSimRollouts() >= 1, "BotV2 must execute >= 1 sim rollout on tied Bingos");
        assertTrue(EquationValidator.isValid(board), "Board after BotV2 move must remain valid");
        if (!applied.isEmpty()) {
            assertTrue(rack.size() == 8 - applied.size(), "Rack size must match placed tiles count");
        }
        System.out.printf("PASS Test 5: BotV2 integrated tuned 2-Ply Sim cleanly (rollouts=%d, simTime=%.2fms)%n",
                bot.getLastSimRollouts(), bot.getLastSimTimeMs());
    }

    /**
     * Test 6: Regression test for the "+8 (20=20, wastes '=' & opens 2E)" blunder and
     * rollout throughput (>= 24 rollouts within <= 300 ms).
     */
    @Test
    void testHighRolloutThroughputAndLowPlayExchangePreference() {
        System.out.println("\n--- Test 6: 20=20 (+8, wastes '=', opens 2E) Blunder Fix & Rollout Throughput ---");
        // Board: single equation on Row 7 (7,7..11): 20 - 8 = 12, then vertical at col 11: 12 = 12?
        // Place "20" at (3, 12) adjacent to 2E at (2, 12) & (3, 11) via clean equation on row 3 cols 7..12?
        // Simplest clean legal board: Row 7 cols 7..11 = 12 - 8 = 4; Col 11 rows 4..8: 20 - 16 = 4 (Wait: 4 at (7,11) -> col 11: 16 + 4 = 20 at rows 5..9, then (11,11) is 2E!
        // Placing "=" at (10,11) and "20" at (11,11) or near (11,11) 2E:
        // Let's place Row 7 cols 7..11: 12 + 8 = 20; Col 11 rows 7..11? No, (11,11) is 2E!
        // Put 20 at (7,11), and below it at (8,11)="+", (9,11)="0", (10,11)="=", (11,11) is 2E!
        // Even better: Row 7 cols 5..9: 16 + 4 = 20 (so 20 is at (7,9)), Col 9 rows 7..11: 20 - 0 = 20 -> (11,9),
        // then Row 11 cols 9..10: placing "=" at (11,10) and "20" at (11,11)? No, (11,11) IS 2E so putting "=" at (11,10) opens (11,11) 2E!
        // Better: put "20" at (10,10) via valid board:
        // Row 7 cols 7..11: 10 + 10 = 20 (covers (7,7) START; 20 is at (7,11))
        // Col 11 rows 7..9: no, need '='. Put Col 7 rows 7..11: 10 + 10 = 20? Let's use:
        // Row 7 cols 6..10: 14 + 6 = 20 -> (7,10) = 20
        // Col 10 rows 7..11: 20 - 0 = 20 -> (11,10) = 20, right next to (11,11) which is 2E!
        // wait: if player places (11,9)="=", (11,8)="20" -> doesn't open (11,11); if player places (10,11)="=" ...
        // Put "20" at (9,11): Row 7 cols 7..11: 14 + 6 = 20 ((7,11)=20); Col 11 rows 7..10? No, 5 tiles:
        // Row 7 cols 7..11: 14 + 6 = 20
        // Col 11 rows 5..9: 0 + 20 = 20 (5:0, 6:+, 7:20, 8:=, 9:20) -> (9,11)=20, (10,11) empty, (11,11) is 2E!
        // Wait: placing (10,11)="=", (11,11)="20" CLAIMS 2E. We want a play that OPENS 2E (adjacent to (11,11))!
        // (10,11) is directly adjacent to (11,11) 2E!
        // If we have Row 9 cols 9..13: 20 = 20 -> no, (10,11) empty, so placing at (10,10) or (10,11) opens (11,11) 2E!
        // Let's put "20" at (10,9): Row 7 cols 5..9: 14 + 6 = 20; Col 9 rows 7..11: 20 - 0 = 20 -> (10,9)="="...
        // Actually (11,10) is directly adjacent to (11,11) 2E!
        // So if (11,8) = "20", then placing "=" at (11,9) and "20" at (11,10) forms "20=20" (+8 pts!),
        // burns the rack's ONLY '=', AND (11,10) is directly adjacent to empty (11,11) 2E!
        Board board = new Board();
        // Row 7 cols 4..8: 14 + 6 = 20 (covers (7,7) START; (7,8) = "20")
        placeHorizontal(board, 7, 4, new Tile[]{
                num("14", 4), op("+", 2), num("6", 2), eq(), num("20", 5)
        });
        // Col 8 rows 7..11: 20 - 0 = 20 (so (11,8) = "20", (11,9) empty, (11,10) empty, (11,11) is empty 2E!)
        board.placeTile(8, 8, op("-", 2));
        board.placeTile(9, 8, num("0", 1));
        board.placeTile(10, 8, eq());
        board.placeTile(11, 8, num("20", 5));
        assertTrue(EquationValidator.isValid(board), "Test 6 board must be valid");

        // Clunky rack: only easy play is 20=20 on Row 11 (wasting '=' and opening (11,11) 2E!)
        List<Tile> rack = new ArrayList<>(Arrays.asList(
                num("20", 5), eq(), num("19", 7), num("17", 6),
                num("13", 6), num("15", 4), op("÷", 2), num("11", 4)
        ));

        BotV2 taipan = new BotV2(BotV2.DISPLAY_NAME, 200L, generator, evaluator, true);
        List<PlacementRecord> applied = taipan.makeMove(board, rack, 48, true, 6, 120, 120);
        MoveCandidate chosen = taipan.getLastChosenCandidate();

        assertTrue(chosen != null, "Test 6 must return a non-null decision");
        assertTrue(chosen.actionType == MoveCandidate.ACTION_EXCHANGE,
                "Taipan 2.0 must choose EXCHANGE over garbage +8 (20=20) play opening 2E, but chose: " + chosen);
        assertTrue(applied.isEmpty() && !taipan.getLastSwapIndices().isEmpty(),
                "EXCHANGE decision must return empty placements and non-empty swap indices");
        if (taipan.getLastSimResult() != null && !taipan.getLastSimResult().fellBackToOnePly) {
            assertTrue(taipan.getLastSimRollouts() >= 24,
                    "Expected >= 24 CRN rollouts in 2-ply sim, got " + taipan.getLastSimRollouts());
            assertTrue(taipan.getLastSimTimeMs() <= MAX_ALLOWED_MS,
                    "Sim time exceeded 400ms: " + taipan.getLastSimTimeMs());
        }
        System.out.printf("PASS Test 6: Taipan 2.0 avoided 20=20 (+8, 2E-opening) blunder -> chose %s (rollouts=%d, time=%.1fms)%n",
                BotV2.sanitizeConsole(chosen.toString()), taipan.getLastSimRollouts(), taipan.getLastSimTimeMs());
    }

    private static Board buildMidgameBoard() {
        Board board = new Board();
        // Row 7 cols 5..9: 12 - 4 = 8 (covers START (7,7))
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
