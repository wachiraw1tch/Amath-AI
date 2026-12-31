package com.wachirawit.amath.ai;

import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * V2 A-Math AI orchestrating MoveGeneratorV2 -> MoveEvaluatorV2 (WinProb LightGBM).
 * Includes Endgame Rack-out Guardrail (bag == 0) and Windows-safe console log sanitization.
 */
public class BotV2 extends BaseBot {

    private final MoveGeneratorV2 generator;
    private final MoveEvaluatorV2 evaluator;
    private final long timeBudgetMs;
    private final boolean verboseLogging;

    private List<MoveCandidate> lastRankedCandidates = Collections.emptyList();
    private MoveCandidate lastChosenCandidate = null;
    private List<Integer> lastSwapIndices = Collections.emptyList();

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
        this.verboseLogging = verboseLogging;
    }

    @Override
    public void makeMove(Board board, List<Tile> rack) {
        makeMove(board, rack, 20, false, 1, 0, 0);
    }

    /**
     * Generates candidates via MoveGeneratorV2, ranks Top-K via MoveEvaluatorV2,
     * applies the chosen PLAY move (mutating board & rack and setting chosenValues),
     * or stores swap indices and returns an empty list for EXCHANGE / PASS.
     */
    public List<PlacementRecord> makeMove(Board board, List<Tile> rack,
                                          int tilesInBag, boolean actorIsFirst,
                                          int turnNum, int myScore, int oppScore) {
        this.lastRankedCandidates = Collections.emptyList();
        this.lastChosenCandidate = null;
        this.lastSwapIndices = Collections.emptyList();

        if (board == null || rack == null || rack.isEmpty()) {
            return new ArrayList<>();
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
        this.lastChosenCandidate = chosen;

        if (verboseLogging) {
            logTopCandidates(ranked, chosen, generated.size(), elapsedMs, tilesInBag == 0);
        }

        if (chosen == null || chosen.actionType == MoveCandidate.ACTION_PASS) {
            return new ArrayList<>();
        }

        if (chosen.actionType == MoveCandidate.ACTION_EXCHANGE) {
            this.lastSwapIndices = Collections.unmodifiableList(new ArrayList<>(chosen.swappedIndices));
            return new ArrayList<>();
        }

        // Apply PLAY move to board & rack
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
                sanitizeConsole(name), totalGenerated, ranked.size(),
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
