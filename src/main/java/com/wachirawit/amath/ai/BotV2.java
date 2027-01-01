package com.wachirawit.amath.ai;

import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Taipan 2.0 (class name BotV2 kept for backward compatibility):
 * Orchestrates MoveGeneratorV2 -> MoveEvaluatorV2 (WinProb LightGBM) -> EndgameSolver (bag == 0).
 * Includes Endgame Rack-out Guardrail and Windows-safe console log sanitization.
 */
public class BotV2 extends BaseBot {

    public static final String DISPLAY_NAME = "Taipan 2.0";

    private final MoveGeneratorV2 generator;
    private final MoveEvaluatorV2 evaluator;
    private final EndgameSolver endgameSolver;
    private final MonteCarloSimmer simmer;
    private final long timeBudgetMs;
    private final boolean verboseLogging;

    private boolean enableEndgameSolver = true;
    private boolean enableSimming = true;

    private List<MoveCandidate> lastRankedCandidates = Collections.emptyList();
    private MoveCandidate lastChosenCandidate = null;
    private List<Integer> lastSwapIndices = Collections.emptyList();
    private double lastEndgameTimeMs = -1.0;
    private EndgameSolver.Result lastEndgameResult = null;
    private double lastSimTimeMs = -1.0;
    private int lastSimRollouts = 0;
    private MonteCarloSimmer.Result lastSimResult = null;

    public BotV2(String name) {
        this(name, 1500L, new MoveGeneratorV2(), new MoveEvaluatorV2(), true);
    }

    public BotV2(String name, long timeBudgetMs) {
        this(name, timeBudgetMs, new MoveGeneratorV2(), new MoveEvaluatorV2(), true);
    }

    public BotV2(String name, long timeBudgetMs, MoveGeneratorV2 generator, MoveEvaluatorV2 evaluator) {
        this(name, timeBudgetMs, generator, evaluator, true);
    }

    public BotV2(String name, long timeBudgetMs, MoveGeneratorV2 generator, MoveEvaluatorV2 evaluator, boolean verboseLogging) {
        super(name);
        this.timeBudgetMs = timeBudgetMs;
        this.generator = generator;
        this.evaluator = evaluator;
        this.endgameSolver = new EndgameSolver(this.generator);
        this.simmer = new MonteCarloSimmer(this.generator, this.evaluator.getWinProbEvaluator());
        this.verboseLogging = verboseLogging;
    }

    public boolean isEnableEndgameSolver() {
        return enableEndgameSolver;
    }

    public void setEnableEndgameSolver(boolean enableEndgameSolver) {
        this.enableEndgameSolver = enableEndgameSolver;
    }

    public boolean isEnableSimming() {
        return enableSimming;
    }

    public void setEnableSimming(boolean enableSimming) {
        this.enableSimming = enableSimming;
    }

    public double getLastEndgameTimeMs() {
        return lastEndgameTimeMs;
    }

    public EndgameSolver.Result getLastEndgameResult() {
        return lastEndgameResult;
    }

    public double getLastSimTimeMs() {
        return lastSimTimeMs;
    }

    public int getLastSimRollouts() {
        return lastSimRollouts;
    }

    public MonteCarloSimmer.Result getLastSimResult() {
        return lastSimResult;
    }

    @Override
    public void makeMove(Board board, List<Tile> rack) {
        makeMove(board, rack, 20, false, 1, 0, 0, 0, null);
    }

    /**
     * Backward-compatible entry point delegating to the full makeMove overload.
     */
    public List<PlacementRecord> makeMove(Board board, List<Tile> rack,
                                          int tilesInBag, boolean actorIsFirst,
                                          int turnNum, int myScore, int oppScore) {
        return makeMove(board, rack, tilesInBag, actorIsFirst, turnNum, myScore, oppScore, 0, null);
    }

    /**
     * Generates candidates via MoveGeneratorV2, ranks Top-K via MoveEvaluatorV2 (or delegates
     * to EndgameSolver when tilesInBag == 0 and enableEndgameSolver == true), applies the
     * chosen PLAY move (mutating board & rack and setting chosenValues), or stores swap
     * indices and returns an empty list for EXCHANGE / PASS.
     */
    public List<PlacementRecord> makeMove(Board board, List<Tile> rack,
                                          int tilesInBag, boolean actorIsFirst,
                                          int turnNum, int myScore, int oppScore,
                                          int consecutivePasses, List<Tile> knownOppRack) {
        this.lastRankedCandidates = Collections.emptyList();
        this.lastChosenCandidate = null;
        this.lastSwapIndices = Collections.emptyList();
        this.lastEndgameTimeMs = -1.0;
        this.lastEndgameResult = null;
        this.lastSimTimeMs = -1.0;
        this.lastSimRollouts = 0;
        this.lastSimResult = null;

        if (board == null || rack == null || rack.isEmpty()) {
            return new ArrayList<>();
        }

        // Exact EndgameSolver path when bag == 0 and enabled
        if (tilesInBag == 0 && enableEndgameSolver) {
            List<Tile> oppRack = (knownOppRack != null)
                    ? knownOppRack
                    : EndgameSolver.deriveOpponentRack(board, rack);

            if (oppRack != null && !oppRack.isEmpty() && oppRack.size() <= 8) {
                EndgameSolver.Result eg = endgameSolver.solve(
                        board, rack, oppRack, myScore, oppScore, consecutivePasses
                );
                this.lastEndgameResult = eg;
                this.lastEndgameTimeMs = eg.elapsedMs;

                if (eg.bestMove != null) {
                    this.lastChosenCandidate = eg.bestMove;
                    this.lastRankedCandidates = Collections.singletonList(eg.bestMove);

                    if (verboseLogging) {
                        System.out.printf("[%s] EndgameSolver: %s (depth=%d, nodes=%d, spread=%+.1f, time=%.1fms)%n",
                                DISPLAY_NAME,
                                sanitizeConsole(eg.bestMove.toString()),
                                eg.depthReached, eg.nodesVisited, eg.bestSpread, eg.elapsedMs);
                    }

                    return applyChosenCandidate(board, rack, eg.bestMove);
                }
            }
        }

        long t0 = System.nanoTime();
        List<MoveCandidate> generated = generator.generateCandidates(board, rack, tilesInBag, timeBudgetMs);
        List<MoveCandidate> ranked = evaluator.evaluateAndRank(
                generated, board, actorIsFirst, turnNum, tilesInBag, myScore, oppScore
        );
        double elapsedMs = (System.nanoTime() - t0) / 1_000_000.0;

        this.lastRankedCandidates = Collections.unmodifiableList(new ArrayList<>(ranked));

        // Priority 5 Endgame Guardrail: when tilesInBag == 0, force-select highest-scoring Rack-out PLAY
        MoveCandidate chosen = null;
        if (tilesInBag == 0) {
            for (MoveCandidate cand : ranked) {
                if (cand.actionType == MoveCandidate.ACTION_PLAY && cand.leaveRack.isEmpty()) {
                    if (chosen == null
                            || cand.rawScore > chosen.rawScore
                            || (cand.rawScore == chosen.rawScore && cand.heuristicEquity > chosen.heuristicEquity)) {
                        chosen = cand;
                    }
                }
            }
        }

        // Otherwise pick highest-ranked legal candidate (guard EXCHANGE if bag < 5)
        if (chosen == null) {
            for (MoveCandidate cand : ranked) {
                if (cand.actionType == MoveCandidate.ACTION_EXCHANGE
                        && (tilesInBag < 5 || cand.swappedIndices.isEmpty())) {
                    continue;
                }
                chosen = cand;
                break;
            }
        }

        // 2-Ply Monte Carlo Simming refinement when tilesInBag > 0 and enabled
        if (tilesInBag > 0 && enableSimming && ranked.size() > 1) {
            MonteCarloSimmer.Result sim = simmer.simulate(
                    ranked, board, rack, tilesInBag, actorIsFirst, turnNum, myScore, oppScore
            );
            this.lastSimResult = sim;
            this.lastSimTimeMs = sim.elapsedMs;
            this.lastSimRollouts = sim.rolloutsCompleted;

            if (sim.bestMove != null) {
                chosen = sim.bestMove;
            }
        }

        this.lastChosenCandidate = chosen;

        if (verboseLogging) {
            logTopCandidates(ranked, chosen, generated.size(), elapsedMs, tilesInBag == 0);
            if (this.lastSimResult != null && this.lastSimResult.bestMove != null) {
                MonteCarloSimmer.Result sim = this.lastSimResult;
                System.out.printf("[%s] 2-Ply Sim: %s (cands=%d, rollouts=%d, 1plyWP=%.2f%%, 2plyWP=%.2f%%, time=%.1fms)%n",
                        DISPLAY_NAME,
                        sanitizeConsole(sim.bestMove.toString()),
                        sim.candidatesEvaluated,
                        sim.rolloutsCompleted,
                        sim.bestOnePlyWinProb * 100.0,
                        sim.bestTwoPlyWinProb * 100.0,
                        sim.elapsedMs);
            }
        }

        return applyChosenCandidate(board, rack, chosen);
    }

    private List<PlacementRecord> applyChosenCandidate(Board board, List<Tile> rack, MoveCandidate chosen) {
        if (chosen == null || chosen.actionType == MoveCandidate.ACTION_PASS) {
            return new ArrayList<>();
        }

        if (chosen.actionType == MoveCandidate.ACTION_EXCHANGE) {
            this.lastSwapIndices = Collections.unmodifiableList(new ArrayList<>(chosen.swappedIndices));
            return new ArrayList<>();
        }

        List<PlacementRecord> applied = new ArrayList<>(chosen.placements.size());
        for (int i = 0; i < chosen.placements.size(); i++) {
            PlacementRecord p = chosen.placements.get(i);
            p.tile.setChosenValue(chosen.chosenValues.get(i));
            board.placeTile(p.row, p.col, p.tile);
            rack.remove(p.tile);
            applied.add(p);
        }
        return applied;
    }

    public List<Integer> getLastSwapIndices() {
        return lastSwapIndices;
    }

    public MoveCandidate getLastChosenCandidate() {
        return lastChosenCandidate;
    }

    public List<MoveCandidate> getLastRankedCandidates() {
        return lastRankedCandidates;
    }

    public boolean isMlModelLoaded() {
        return evaluator.isMlModelLoaded();
    }

    /**
     * Sanitizes Unicode math symbols (÷, ×) for garble-free Windows console output
     * without affecting UI display strings.
     */
    public static String sanitizeConsole(String text) {
        if (text == null) return "";
        return text.replace("÷", "/").replace("×", "x");
    }

    private void logTopCandidates(List<MoveCandidate> ranked, MoveCandidate chosen,
                                  int totalGenerated, double elapsedMs, boolean isEndgame) {
        System.out.printf("[%s] Generated: %d | Evaluated Top-%d | ML=%s | Time: %.1f ms%n",
                DISPLAY_NAME, totalGenerated, ranked.size(),
                evaluator.isMlModelLoaded() ? "ON" : "OFF", elapsedMs);
        int limit = Math.min(5, ranked.size());
        for (int i = 0; i < limit; i++) {
            MoveCandidate c = ranked.get(i);
            String marker = (c == chosen) ? ">>" : "  ";
            String winStr = (c.winProb >= 0.0) ? String.format("%.2f%%", c.winProb * 100.0) : "N/A";
            String preview = sanitizeConsole(c.previewText);
            if (c.actionType == MoveCandidate.ACTION_PLAY) {
                String tag = c.isBingo() ? " BINGO" : ((isEndgame && c.leaveRack.isEmpty()) ? " RACK-OUT" : "");
                System.out.printf("%s #%d PLAY     %-24s | Win: %7s | Eq: %6.2f | Raw: +%d (%dt%s)%n",
                        marker, i + 1, preview, winStr, c.heuristicEquity, c.rawScore,
                        c.placements.size(), tag);
            } else if (c.actionType == MoveCandidate.ACTION_EXCHANGE) {
                System.out.printf("%s #%d EXCHANGE %-24s | Win: %7s | Eq: %6.2f%n",
                        marker, i + 1, preview, winStr, c.heuristicEquity);
            } else {
                System.out.printf("%s #%d PASS     %-24s | Win: %7s | Eq: %6.2f%n",
                        marker, i + 1, preview, winStr, c.heuristicEquity);
            }
        }
    }
}
