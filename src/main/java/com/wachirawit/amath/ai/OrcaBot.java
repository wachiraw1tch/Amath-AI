package com.wachirawit.amath.ai;

import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.CellType;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.util.*;

/**
 * Orca 1.0 — Defensive / Board-Control & Lockdown A-Math AI.
 *
 * Reuses MoveGeneratorV2, MoveEvaluatorV2, EndgameSolver, and MonteCarloSimmer,
 * with a genuinely distinct control-oriented decision policy:
 * - Endgame (bag == 0): Exact Alpha-Beta EndgameSolver.
 * - Midgame (bag > 0):
 *   1. Orca Control Adjustment over 1-ply WinProb:
 *      - Heavy penalty on exposing 3E/2E lanes (scaled up further when leading, relaxed when trailing > 50).
 *      - Lockdown & denial bonus for claiming/closing 3E/2E squares and keeping board volatility low.
 *      - Conservative exchange threshold on open boards unless rack health is genuinely poor.
 *   2. Risk-Averse (CVaR-25%) 2-Ply CRN Simming:
 *      - Blends mean 2-ply WinProb with the worst-25% rollout tail to avoid counter-strike traps.
 */
public class OrcaBot extends BaseBot {

    public static final String DISPLAY_NAME = BotProfile.ORCA.getDisplayName();

    private static final double EXPOSED_3E_PENALTY = 0.028;
    private static final double EXPOSED_2E_PENALTY = 0.009;
    private static final double CLAIM_3E_BONUS = 0.016;
    private static final double CLAIM_2E_BONUS = 0.006;
    private static final double CLOSE_3E_BONUS = 0.014;
    private static final double CLOSE_2E_BONUS = 0.005;
    private static final double LOCKDOWN_TIGHT_BONUS = 0.006;
    private static final double EXCHANGE_CONSERVATIVE_PENALTY = 0.025;
    private static final double EXCHANGE_OPEN_3E_PENALTY = 0.015;

    private static final double CVAR_WEIGHT_LEADING = 0.40;
    private static final double CVAR_WEIGHT_NEUTRAL = 0.30;
    private static final double CVAR_WEIGHT_TRAILING = 0.12;
    private static final int TRAILING_RELAX_THRESHOLD = -50;
    private static final long MAX_TURN_TOTAL_TARGET_MS = 350L;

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

    public OrcaBot(String name) {
        this(name, 1500L, new MoveGeneratorV2(), new MoveEvaluatorV2(), true);
    }

    public OrcaBot(String name, long timeBudgetMs) {
        this(name, timeBudgetMs, new MoveGeneratorV2(), new MoveEvaluatorV2(), true);
    }

    public OrcaBot(String name, long timeBudgetMs, MoveGeneratorV2 generator, MoveEvaluatorV2 evaluator) {
        this(name, timeBudgetMs, generator, evaluator, true);
    }

    public OrcaBot(String name, long timeBudgetMs, MoveGeneratorV2 generator,
                   MoveEvaluatorV2 evaluator, boolean verboseLogging) {
        super(name);
        this.timeBudgetMs = Math.max(50L, timeBudgetMs);
        this.generator = (generator != null) ? generator : new MoveGeneratorV2();
        this.evaluator = (evaluator != null) ? evaluator : new MoveEvaluatorV2();
        this.endgameSolver = new EndgameSolver(this.generator);
        this.simmer = new MonteCarloSimmer(
                this.generator,
                this.evaluator.getWinProbEvaluator(),
                MonteCarloSimmer.DEFAULT_TOP_K,
                MonteCarloSimmer.DEFAULT_NUM_ROLLOUTS,
                MonteCarloSimmer.DEFAULT_TIME_BUDGET_MS,
                15L,
                MonteCarloSimmer.DEFAULT_PRIOR_WEIGHT,
                CVAR_WEIGHT_NEUTRAL,
                MonteCarloSimmer.DEFAULT_CVAR_TAIL_FRACTION
        );
        this.verboseLogging = verboseLogging;
    }

    public boolean isEnableEndgameSolver() { return enableEndgameSolver; }
    public void setEnableEndgameSolver(boolean enableEndgameSolver) { this.enableEndgameSolver = enableEndgameSolver; }
    public boolean isEnableSimming() { return enableSimming; }
    public void setEnableSimming(boolean enableSimming) { this.enableSimming = enableSimming; }
    public double getLastEndgameTimeMs() { return lastEndgameTimeMs; }
    public EndgameSolver.Result getLastEndgameResult() { return lastEndgameResult; }
    public double getLastSimTimeMs() { return lastSimTimeMs; }
    public int getLastSimRollouts() { return lastSimRollouts; }
    public MonteCarloSimmer.Result getLastSimResult() { return lastSimResult; }
    public List<Integer> getLastSwapIndices() { return lastSwapIndices; }
    public MoveCandidate getLastChosenCandidate() { return lastChosenCandidate; }
    public List<MoveCandidate> getLastRankedCandidates() { return lastRankedCandidates; }
    public boolean isMlModelLoaded() { return evaluator.isMlModelLoaded(); }

    @Override
    public void makeMove(Board board, List<Tile> rack) {
        makeMove(board, rack, 20, false, 1, 0, 0, 0, null);
    }

    public List<PlacementRecord> makeMove(Board board, List<Tile> rack,
                                          int tilesInBag, boolean actorIsFirst,
                                          int turnNum, int myScore, int oppScore) {
        return makeMove(board, rack, tilesInBag, actorIsFirst, turnNum, myScore, oppScore, 0, null);
    }

    /**
     * Selects a move using Orca 1.0's control/lockdown policy and applies it to live board & rack.
     */
    public List<PlacementRecord> makeMove(Board board, List<Tile> rack,
                                          int tilesInBag, boolean actorIsFirst,
                                          int turnNum, int myScore, int oppScore,
                                          int consecutivePasses, List<Tile> knownOppRack) {
        MoveCandidate chosen = chooseCandidate(
                board, rack, tilesInBag, actorIsFirst, turnNum, myScore, oppScore, consecutivePasses, knownOppRack
        );
        return applyChosenCandidate(board, rack, chosen);
    }

    /**
     * Non-mutating decision entry point: computes and returns Orca 1.0's chosen MoveCandidate
     * without mutating liveBoard or liveRack.
     */
    public MoveCandidate chooseCandidate(Board liveBoard, List<Tile> liveRack,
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

        if (liveBoard == null || liveRack == null || liveRack.isEmpty()) {
            return null;
        }

        // 1. Exact EndgameSolver when bag == 0
        if (tilesInBag == 0 && enableEndgameSolver) {
            List<Tile> oppRack = (knownOppRack != null)
                    ? knownOppRack
                    : EndgameSolver.deriveOpponentRack(liveBoard, liveRack);

            if (oppRack != null && !oppRack.isEmpty() && oppRack.size() <= 8) {
                EndgameSolver.Result eg = endgameSolver.solve(
                        liveBoard, liveRack, oppRack, myScore, oppScore, consecutivePasses
                );
                this.lastEndgameResult = eg;
                this.lastEndgameTimeMs = eg.elapsedMs;

                if (eg.bestMove != null) {
                    this.lastChosenCandidate = eg.bestMove;
                    this.lastRankedCandidates = Collections.singletonList(eg.bestMove);

                    if (verboseLogging) {
                        System.out.printf("[%s] EndgameSolver: %s (depth=%d, nodes=%d, spread=%+.1f, time=%.1fms)%n",
                                DISPLAY_NAME,
                                BotV2.sanitizeConsole(eg.bestMove.toString()),
                                eg.depthReached, eg.nodesVisited, eg.bestSpread, eg.elapsedMs);
                    }
                    return eg.bestMove;
                }
            }
        }

        // 2. Midgame/Opening candidate generation + 1-ply LightGBM evaluation
        long turnStartNs = System.nanoTime();
        long genBudgetMs = enableSimming ? Math.min(180L, timeBudgetMs) : timeBudgetMs;
        List<MoveCandidate> generated = generator.generateCandidates(liveBoard, liveRack, tilesInBag, genBudgetMs);
        List<MoveCandidate> baseRanked = evaluator.evaluateAndRank(
                generated, liveBoard, actorIsFirst, turnNum, tilesInBag, myScore, oppScore
        );
        double genEvalMs = (System.nanoTime() - turnStartNs) / 1_000_000.0;

        if (baseRanked.isEmpty()) {
            return null;
        }

        // 3. Apply Orca Control Adjustment on a clean board clone (never mutating liveBoard/liveRack)
        int scoreDiff = myScore - oppScore;
        IdentityHashMap<MoveCandidate, Double> controlPriors = computeOrcaControlPriors(
                baseRanked, liveBoard, liveRack, tilesInBag, scoreDiff
        );

        List<MoveCandidate> orcaRanked = new ArrayList<>(baseRanked);
        orcaRanked.sort((a, b) -> {
            double pa = controlPriors.getOrDefault(a, a.winProb);
            double pb = controlPriors.getOrDefault(b, b.winProb);
            int cmp = Double.compare(pb, pa);
            if (cmp != 0) return cmp;
            cmp = Double.compare(b.heuristicEquity, a.heuristicEquity);
            if (cmp != 0) return cmp;
            return Integer.compare(b.rawScore, a.rawScore);
        });
        this.lastRankedCandidates = Collections.unmodifiableList(new ArrayList<>(orcaRanked));

        // Endgame guardrail if tilesInBag == 0 and EndgameSolver was disabled/skipped
        MoveCandidate chosen = null;
        if (tilesInBag == 0) {
            for (MoveCandidate cand : orcaRanked) {
                if (cand.actionType == MoveCandidate.ACTION_PLAY && cand.leaveRack.isEmpty()) {
                    if (chosen == null
                            || cand.rawScore > chosen.rawScore
                            || (cand.rawScore == chosen.rawScore && cand.heuristicEquity > chosen.heuristicEquity)) {
                        chosen = cand;
                    }
                }
            }
        }

        if (chosen == null) {
            for (MoveCandidate cand : orcaRanked) {
                if (cand.actionType == MoveCandidate.ACTION_EXCHANGE
                        && (tilesInBag < 5 || cand.swappedIndices.isEmpty())) {
                    continue;
                }
                chosen = cand;
                break;
            }
        }

        // 4. Risk-Averse (CVaR-25%) 2-Ply Simming when tilesInBag > 0 and enabled
        if (tilesInBag > 0 && enableSimming && orcaRanked.size() > 1) {
            double cvarWeight = selectCvarWeight(scoreDiff);
            long remainingForSimMs = Math.max(80L,
                    Math.min(MonteCarloSimmer.DEFAULT_TIME_BUDGET_MS, MAX_TURN_TOTAL_TARGET_MS - (long) genEvalMs));

            MonteCarloSimmer.Result sim = simmer.simulate(
                    orcaRanked, liveBoard, liveRack, tilesInBag, actorIsFirst,
                    turnNum, myScore, oppScore, remainingForSimMs,
                    cvarWeight, controlPriors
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
            logTopCandidates(orcaRanked, controlPriors, chosen, generated.size(), genEvalMs, tilesInBag == 0);
            if (this.lastSimResult != null && this.lastSimResult.bestMove != null) {
                MonteCarloSimmer.Result sim = this.lastSimResult;
                System.out.printf("[%s] 2-Ply CVaR Sim: %s (cands=%d, rollouts=%d, ctrlPrior=%.2f%%, cvar2ply=%.2f%%, cvarW=%.2f, time=%.1fms)%n",
                        DISPLAY_NAME,
                        BotV2.sanitizeConsole(sim.bestMove.toString()),
                        sim.candidatesEvaluated,
                        sim.rolloutsCompleted,
                        sim.bestOnePlyWinProb * 100.0,
                        sim.bestTwoPlyWinProb * 100.0,
                        selectCvarWeight(scoreDiff),
                        sim.elapsedMs);
            }
        }

        return chosen;
    }

    /**
     * Computes Orca 1.0's control-adjusted 1-ply prior WinProb for each candidate:
     * - Heavy multiplier-exposure penalty on newly exposed 3E/2E lanes (amplified when leading,
     *   relaxed when trailing by > 50 pts).
     * - Lockdown/denial bonus for claiming or neutralizing 3E/2E squares and maintaining a tight board.
     * - Conservative exchange penalty on open boards unless rack health is genuinely poor.
     */
    private IdentityHashMap<MoveCandidate, Double> computeOrcaControlPriors(List<MoveCandidate> candidates,
                                                                           Board liveBoard,
                                                                           List<Tile> liveRack,
                                                                           int tilesInBag,
                                                                           int scoreDiff) {
        IdentityHashMap<MoveCandidate, Double> priors = new IdentityHashMap<>(candidates.size());
        Board workBoard = deepCloneBoard(liveBoard);
        int[] preSummary = FeatureExtractor.scanBoardSummary(workBoard);
        int preOpen3E = preSummary[1];
        int preOpen2E = preSummary[2];

        double leadScale = computeLeadLockdownScale(scoreDiff);
        boolean rackPoor = isRackGenuinelyPoor(liveRack, candidates);

        int bestNonBlankRaw = 0;
        for (MoveCandidate c : candidates) {
            if (c.actionType == MoveCandidate.ACTION_PLAY
                    && FeatureExtractor.countUsedBlanks(c.placements) == 0
                    && c.rawScore > bestNonBlankRaw) {
                bestNonBlankRaw = c.rawScore;
            }
        }

        for (MoveCandidate cand : candidates) {
            double baseWp = (cand.winProb >= 0.0)
                    ? cand.winProb
                    : (1.0 / (1.0 + Math.exp(-(scoreDiff + cand.rawScore) / 85.0)));

            double delta = 0.0;

            if (cand.actionType == MoveCandidate.ACTION_PLAY && !cand.placements.isEmpty()) {
                int claimed3E = 0;
                int claimed2E = 0;
                for (int i = 0; i < cand.placements.size(); i++) {
                    PlacementRecord p = cand.placements.get(i);
                    CellType ct = workBoard.getCellType(p.row, p.col);
                    if (ct == CellType.TRIPLE_EQUATIONS) claimed3E++;
                    else if (ct == CellType.DOUBLE_EQUATIONS) claimed2E++;

                    Tile clone = new Tile(p.tile.getType(), p.tile.getFaceValue(), p.tile.getScore());
                    clone.setChosenValue(cand.chosenValues.get(i));
                    workBoard.placeTile(p.row, p.col, clone);
                }

                int[] exposed;
                int[] postSummary;
                try {
                    exposed = FeatureExtractor.countExposedMultipliers(workBoard, cand.placements);
                    postSummary = FeatureExtractor.scanBoardSummary(workBoard);
                } finally {
                    for (PlacementRecord p : cand.placements) {
                        workBoard.placeTile(p.row, p.col, null);
                    }
                }

                int deltaOpen3E = postSummary[1] - preOpen3E;
                int deltaOpen2E = postSummary[2] - preOpen2E;
                int closed3E = Math.max(0, -deltaOpen3E);
                int closed2E = Math.max(0, -deltaOpen2E);

                // Heavy exposure penalty (scaled by lead/deficit regime)
                delta -= exposed[0] * EXPOSED_3E_PENALTY * leadScale;
                delta -= exposed[1] * EXPOSED_2E_PENALTY * leadScale;

                // Multiplier denial & lane lockdown bonus
                delta += claimed3E * CLAIM_3E_BONUS * leadScale;
                delta += claimed2E * CLAIM_2E_BONUS * leadScale;
                delta += closed3E * CLOSE_3E_BONUS * leadScale;
                delta += closed2E * CLOSE_2E_BONUS * leadScale;

                // Low-volatility tight-board preference when ahead (and tile burn into endgame)
                if (scoreDiff > 0 && exposed[0] == 0 && exposed[1] == 0 && deltaOpen3E <= 0 && deltaOpen2E <= 0) {
                    delta += LOCKDOWN_TIGHT_BONUS * Math.min(1.5, leadScale);
                }
                if (scoreDiff >= 20 && tilesInBag > 0 && tilesInBag <= 25 && cand.placements.size() >= 4 && exposed[0] == 0) {
                    delta += 0.004;
                }
            } else if (cand.actionType == MoveCandidate.ACTION_EXCHANGE) {
                // Conservative exchange policy: penalize giving up tempo unless rack is genuinely poor
                if (!rackPoor && bestNonBlankRaw >= 18) {
                    delta -= EXCHANGE_CONSERVATIVE_PENALTY;
                }
                if (preOpen3E > 0) {
                    delta -= preOpen3E * EXCHANGE_OPEN_3E_PENALTY * leadScale;
                } else if (preOpen2E >= 2 && !rackPoor) {
                    delta -= 0.008 * leadScale;
                }
            }

            double adjusted = Math.max(0.001, Math.min(0.999, baseWp + delta));
            priors.put(cand, adjusted);
        }

        return priors;
    }

    private static double computeLeadLockdownScale(int scoreDiff) {
        if (scoreDiff > 0) {
            return 1.0 + Math.min(0.60, scoreDiff / 150.0);
        }
        if (scoreDiff < TRAILING_RELAX_THRESHOLD) {
            return 0.45;
        }
        return 1.0;
    }

    private static double selectCvarWeight(int scoreDiff) {
        if (scoreDiff > 0) return CVAR_WEIGHT_LEADING;
        if (scoreDiff < TRAILING_RELAX_THRESHOLD) return CVAR_WEIGHT_TRAILING;
        return CVAR_WEIGHT_NEUTRAL;
    }

    private static boolean isRackGenuinelyPoor(List<Tile> rack, List<MoveCandidate> candidates) {
        int eqs = 0, blanks = 0, addSub = 0, heavy = 0, nums = 0;
        for (Tile t : rack) {
            String f = t.getFaceValue();
            if (t.getType() == Tile.Type.BLANK || f.isEmpty()) blanks++;
            else if (t.getType() == Tile.Type.EQUALS) eqs++;
            else if (t.getType() == Tile.Type.OPERATOR) {
                if ("+".equals(f) || "-".equals(f) || "+/-".equals(f)) addSub++;
            } else {
                nums++;
                if (f.length() >= 2) heavy++;
            }
        }
        if (blanks > 0) return false; // Rack with a blank is never genuinely poor
        if (eqs == 0 || (addSub == 0 && heavy >= 2) || heavy >= 3 || nums == 0) return true;

        int bestPlayRaw = 0;
        for (MoveCandidate c : candidates) {
            if (c.actionType == MoveCandidate.ACTION_PLAY && c.rawScore > bestPlayRaw) {
                bestPlayRaw = c.rawScore;
            }
        }
        return bestPlayRaw < 16;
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

    private static Board deepCloneBoard(Board src) {
        Board copy = new Board();
        for (int r = 0; r < 15; r++) {
            for (int c = 0; c < 15; c++) {
                Tile t = src.getTileAt(r, c);
                if (t != null) {
                    Tile cloned = new Tile(t.getType(), t.getFaceValue(), t.getScore());
                    if (t.getChosenValue() != null) {
                        cloned.setChosenValue(t.getChosenValue());
                    }
                    copy.placeTile(r, c, cloned);
                }
            }
        }
        return copy;
    }

    private void logTopCandidates(List<MoveCandidate> ranked,
                                  Map<MoveCandidate, Double> controlPriors,
                                  MoveCandidate chosen,
                                  int totalGenerated,
                                  double elapsedMs,
                                  boolean isEndgame) {
        System.out.printf("[%s] Generated: %d | Control-Ranked Top-%d | ML=%s | Time: %.1f ms%n",
                DISPLAY_NAME, totalGenerated, ranked.size(),
                evaluator.isMlModelLoaded() ? "ON" : "OFF", elapsedMs);
        int limit = Math.min(5, ranked.size());
        for (int i = 0; i < limit; i++) {
            MoveCandidate c = ranked.get(i);
            String marker = (c == chosen) ? ">>" : "  ";
            double ctrlWp = controlPriors.getOrDefault(c, c.winProb);
            String ctrlStr = (ctrlWp >= 0.0) ? String.format("%.2f%%", ctrlWp * 100.0) : "N/A";
            String baseStr = (c.winProb >= 0.0) ? String.format("%.2f%%", c.winProb * 100.0) : "N/A";
            String preview = BotV2.sanitizeConsole(c.previewText);
            if (c.actionType == MoveCandidate.ACTION_PLAY) {
                String tag = c.isBingo() ? " BINGO" : ((isEndgame && c.leaveRack.isEmpty()) ? " RACK-OUT" : "");
                System.out.printf("%s #%d PLAY     %-24s | Ctrl: %7s (Base: %7s) | Raw: +%d (%dt%s)%n",
                        marker, i + 1, preview, ctrlStr, baseStr, c.rawScore,
                        c.placements.size(), tag);
            } else if (c.actionType == MoveCandidate.ACTION_EXCHANGE) {
                System.out.printf("%s #%d EXCHANGE %-24s | Ctrl: %7s (Base: %7s)%n",
                        marker, i + 1, preview, ctrlStr, baseStr);
            } else {
                System.out.printf("%s #%d PASS     %-24s | Ctrl: %7s (Base: %7s)%n",
                        marker, i + 1, preview, ctrlStr, baseStr);
            }
        }
    }
}
