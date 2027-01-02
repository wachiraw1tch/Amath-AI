package com.wachirawit.amath.ai;

import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.CellType;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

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
        // Taipan 2.0 searches Top-6 close candidates across up to 48 CRN 3-ply rollouts
        this.simmer = new MonteCarloSimmer(
                this.generator,
                this.evaluator.getWinProbEvaluator(),
                6,
                48,
                MonteCarloSimmer.DEFAULT_TIME_BUDGET_MS,
                15L,
                3.0,
                0.0,
                MonteCarloSimmer.DEFAULT_CVAR_TAIL_FRACTION,
                true
        );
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
        List<MoveCandidate> generated = new ArrayList<>(generator.generateCandidates(board, rack, tilesInBag, timeBudgetMs));
        if (tilesInBag >= 8) {
            ensureSmartExchangeCandidates(generated, rack, tilesInBag);
        }
        List<MoveCandidate> ranked = evaluator.evaluateAndRank(
                generated, board, actorIsFirst, turnNum, tilesInBag, myScore, oppScore
        );
        double elapsedMs = (System.nanoTime() - t0) / 1_000_000.0;

        // Taipan 2.0 Hybrid Prior: blends LightGBM WinProb with smooth continuous heuristicEquity
        // and tactical 3E/2E board control (eliminates LightGBM tree-bin quantization noise)
        IdentityHashMap<MoveCandidate, Double> taipanPriors = computeTaipanHybridPriors(
                ranked, board, tilesInBag, myScore - oppScore
        );
        if (tilesInBag > 0 && !taipanPriors.isEmpty()) {
            ranked = new ArrayList<>(ranked);
            ranked.sort((a, b) -> {
                double pa = taipanPriors.getOrDefault(a, a.winProb);
                double pb = taipanPriors.getOrDefault(b, b.winProb);
                int cmp = Double.compare(pb, pa);
                if (cmp != 0) return cmp;
                cmp = Double.compare(b.heuristicEquity, a.heuristicEquity);
                if (cmp != 0) return cmp;
                return Integer.compare(b.rawScore, a.rawScore);
            });
        }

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

        // 2-Ply / 3-Ply CRN Monte Carlo Simming refinement when tilesInBag > 0 and enabled
        if (tilesInBag > 0 && enableSimming && ranked.size() > 1) {
            int scoreDiffNow = myScore - oppScore;
            double cvarW = (scoreDiffNow >= 30) ? 0.18 : ((scoreDiffNow >= 15) ? 0.10 : 0.0);
            MonteCarloSimmer.Result sim = simmer.simulate(
                    ranked, board, rack, tilesInBag, actorIsFirst, turnNum, myScore, oppScore,
                    MonteCarloSimmer.DEFAULT_TIME_BUDGET_MS, cvarW, taipanPriors, true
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

    /**
     * Computes Taipan 2.0's hybrid 1-ply prior WinProb by blending LightGBM WinProb with
     * smooth continuous heuristicEquity + balanced 3E/2E tactical awareness (claim/close/expose).
     * Never mutates liveBoard or MoveCandidate.winProb.
     */
    private static IdentityHashMap<MoveCandidate, Double> computeTaipanHybridPriors(
            List<MoveCandidate> ranked, Board liveBoard, int tilesInBag, int scoreDiff) {
        IdentityHashMap<MoveCandidate, Double> priors = new IdentityHashMap<>(ranked.size() * 2);
        if (ranked.isEmpty() || liveBoard == null || tilesInBag <= 0) {
            return priors;
        }

        Board work = liveBoard.copy();
        int[] baseSummary = FeatureExtractor.scanBoardSummary(work);
        double phaseScale = 44.0 + 0.58 * Math.max(0, tilesInBag);
        double leadDefenseScale = (scoreDiff >= 45) ? 1.25 : ((scoreDiff <= -45) ? 0.65 : 1.0);

        int bestPlayRaw = 0;
        double bestPlayEq = -999.0;
        for (MoveCandidate c : ranked) {
            if (c.actionType == MoveCandidate.ACTION_PLAY) {
                if (c.rawScore > bestPlayRaw) bestPlayRaw = c.rawScore;
                if (c.heuristicEquity > bestPlayEq) bestPlayEq = c.heuristicEquity;
            }
        }

        for (MoveCandidate c : ranked) {
            double mlWp = (c.winProb >= 0.0)
                    ? c.winProb
                    : (1.0 / (1.0 + Math.exp(-(scoreDiff + c.rawScore) / 85.0)));

            // Smooth continuous equity probability (removes LightGBM step-bin quantization noise)
            double eqSpread = scoreDiff + c.heuristicEquity;
            double eqWp = 1.0 / (1.0 + Math.exp(-eqSpread / phaseScale));
            double hybrid = 0.25 * mlWp + 0.75 * eqWp;

            if (c.actionType == MoveCandidate.ACTION_PLAY && !c.placements.isEmpty()) {
                int claimed3e = 0, claimed2e = 0;
                for (PlacementRecord p : c.placements) {
                    CellType ct = work.getCellType(p.row, p.col);
                    if (ct == CellType.TRIPLE_EQUATIONS) claimed3e++;
                    else if (ct == CellType.DOUBLE_EQUATIONS) claimed2e++;
                }

                // Temporarily place to measure exact 3E/2E delta
                for (int i = 0; i < c.placements.size(); i++) {
                    PlacementRecord p = c.placements.get(i);
                    Tile clone = new Tile(p.tile.getType(), p.tile.getFaceValue(), p.tile.getScore());
                    clone.setChosenValue(c.chosenValues.get(i));
                    work.placeTile(p.row, p.col, clone);
                }
                int[] exposed;
                int[] afterSummary;
                try {
                    exposed = FeatureExtractor.countExposedMultipliers(work, c.placements);
                    afterSummary = FeatureExtractor.scanBoardSummary(work);
                } finally {
                    for (PlacementRecord p : c.placements) {
                        work.placeTile(p.row, p.col, null);
                    }
                }

                int closed3e = Math.max(0, baseSummary[1] - afterSummary[1]);
                int closed2e = Math.max(0, baseSummary[2] - afterSummary[2]);

                // Reward claiming/closing 3E & 2E multipliers; convert leads cleanly without
                // sacrificing firepower when tied or trailing
                double delta = 0.0;
                delta += claimed3e * 0.010 + claimed2e * 0.003;
                delta += closed3e * 0.008 + closed2e * 0.002;
                if (scoreDiff >= 35) {
                    delta -= (exposed[0] * 0.020 + exposed[1] * 0.005);
                } else if (scoreDiff >= 15) {
                    delta -= (exposed[0] * 0.012 + exposed[1] * 0.003);
                }

                // Pre-endgame (1 <= bag <= 14): shed high-point dead tiles to avoid 2x rack-out penalty
                // and prefer racing into an exact EndgameSolver win when ahead
                if (tilesInBag <= 14) {
                    int leavePts = 0;
                    for (Tile lt : c.leaveRack) leavePts += lt.getScore();
                    double preEndgameWeight = (15.0 - tilesInBag) / 14.0;
                    delta -= (leavePts * 0.0014) * preEndgameWeight;
                    if (scoreDiff >= 0 && c.placements.size() >= 4 && exposed[0] == 0) {
                        delta += 0.006 * preEndgameWeight;
                    }
                }

                hybrid += delta;
            } else if (c.actionType == MoveCandidate.ACTION_EXCHANGE) {
                // Only penalize exchanging when a 3E lane is already open on the board
                if (baseSummary[1] > 0) {
                    hybrid -= baseSummary[1] * 0.015 * leadDefenseScale;
                }
            }

            priors.put(c, Math.max(0.001, Math.min(0.999, hybrid)));
        }

        return priors;
    }

    /**
     * When tilesInBag >= 8, guarantees at least the top 1-2 smart EXCHANGE candidates
     * (preserving synergy core: BLANK, '=', balanced flexible digits/ops) are available
     * to compete head-to-head inside MoveEvaluatorV2 and MonteCarloSimmer.
     */
    private static void ensureSmartExchangeCandidates(List<MoveCandidate> generated, List<Tile> rack, int tilesInBag) {
        if (rack == null || rack.isEmpty() || tilesInBag < 8) return;

        int existingExchanges = 0;
        Set<Integer> seenMasks = new HashSet<>();
        for (MoveCandidate c : generated) {
            if (c.actionType == MoveCandidate.ACTION_EXCHANGE && !c.swappedIndices.isEmpty()) {
                existingExchanges++;
                int mask = 0;
                for (int idx : c.swappedIndices) mask |= (1 << idx);
                seenMasks.add(mask);
            }
        }
        if (existingExchanges >= 2) return;

        // Smart Exchange A: keep BLANK + up to 1 '=' + up to 1 balanced op (+/-, +, -) + up to 1 small digit (0..4)
        boolean[] keepA = new boolean[rack.size()];
        int eqKept = 0, opKept = 0, digKept = 0;
        for (int i = 0; i < rack.size(); i++) {
            Tile t = rack.get(i);
            String f = t.getFaceValue();
            if (t.getType() == Tile.Type.BLANK || f.isEmpty()) {
                keepA[i] = true;
            } else if (t.getType() == Tile.Type.EQUALS && eqKept < 1) {
                keepA[i] = true; eqKept++;
            } else if (("+/-".equals(f) || "+".equals(f) || "-".equals(f)) && opKept < 1) {
                keepA[i] = true; opKept++;
            } else if (t.getType() == Tile.Type.NUMBER && f.length() == 1 && f.charAt(0) <= '4' && digKept < 1) {
                keepA[i] = true; digKept++;
            }
        }
        addSyntheticExchange(generated, rack, keepA, "SMART-SYNERGY", seenMasks);

        // Smart Exchange B: keep BLANK + up to 1 '=' only (aggressive redraw)
        boolean[] keepB = new boolean[rack.size()];
        int eqKeptB = 0;
        for (int i = 0; i < rack.size(); i++) {
            Tile t = rack.get(i);
            String f = t.getFaceValue();
            if (t.getType() == Tile.Type.BLANK || f.isEmpty()) {
                keepB[i] = true;
            } else if (t.getType() == Tile.Type.EQUALS && eqKeptB < 1) {
                keepB[i] = true; eqKeptB++;
            }
        }
        addSyntheticExchange(generated, rack, keepB, "SMART-DIG", seenMasks);
    }

    private static void addSyntheticExchange(List<MoveCandidate> generated, List<Tile> rack,
                                             boolean[] keepMask, String tag, Set<Integer> seenMasks) {
        List<Integer> swapIdxs = new ArrayList<>();
        List<Tile> swapped = new ArrayList<>();
        List<Tile> leave = new ArrayList<>();
        int mask = 0;
        for (int i = 0; i < rack.size(); i++) {
            if (!keepMask[i]) {
                swapIdxs.add(i);
                swapped.add(rack.get(i));
                mask |= (1 << i);
            } else {
                leave.add(rack.get(i));
            }
        }
        if (swapIdxs.isEmpty() || !seenMasks.add(mask)) return;

        double eq = Math.min(10.0, swapIdxs.size() * 1.25);
        for (Tile t : leave) {
            if (t.getType() == Tile.Type.BLANK || t.getFaceValue().isEmpty()) eq += 18.0;
            else if (t.getType() == Tile.Type.EQUALS) eq += 6.0;
            else eq += 2.0;
        }
        generated.add(MoveCandidate.exchange(swapIdxs, swapped, leave, eq, "EXCHANGE(" + tag + ") " + swapIdxs.size()));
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
