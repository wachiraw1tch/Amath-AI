package com.wachirawit.amath.ai;

import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.util.*;

/**
 * Evaluates and re-ranks Top-K MoveCandidates (both PLAY and EXCHANGE) using WinProbEvaluator + FeatureExtractor:
 * - Fixes EXCHANGE WinProb inflation via lightweight Mini Monte Carlo (8 draws from unseen tiles to complete
 *   an 8-tile rack) using unbiased modal swap size (tiles_used >= 4) so sparse 1-tile swap selection bias
 *   in selfplay_dataset.csv never inflates weak swaps over strong PLAY moves.
 * - Enforces Endgame Rack-out Guardrail when tilesInBag == 0: highest-scoring rack-emptying PLAY always wins.
 * - Falls back cleanly to heuristicEquity if the LightGBM model is unavailable.
 */
public class MoveEvaluatorV2 {

    public static final int DEFAULT_TOP_K_PLAY = 25;
    public static final int DEFAULT_TOP_K_EXCHANGE = 6;
    private static final int EXCHANGE_MC_SAMPLES = 8;
    private static final int[] ZERO_EXPOSED = {0, 0};

    private static final List<Tile> FULL_TILE_POOL = buildStandardTilePool();

    private final WinProbEvaluator winProbEvaluator;
    private final int topKPlay;
    private final int topKExchange;

    public MoveEvaluatorV2() {
        this(WinProbEvaluator.loadDefault(), DEFAULT_TOP_K_PLAY, DEFAULT_TOP_K_EXCHANGE);
    }

    public MoveEvaluatorV2(int topKPlay, int topKExchange) {
        this(WinProbEvaluator.loadDefault(), topKPlay, topKExchange);
    }

    public MoveEvaluatorV2(WinProbEvaluator winProbEvaluator, int topKPlay, int topKExchange) {
        this.winProbEvaluator = winProbEvaluator;
        this.topKPlay = Math.max(1, topKPlay);
        this.topKExchange = Math.max(1, topKExchange);
    }

    public boolean isMlModelLoaded() {
        return winProbEvaluator != null;
    }

    public WinProbEvaluator getWinProbEvaluator() {
        return winProbEvaluator;
    }

    /**
     * Evaluates a single EXCHANGE action via lightweight Mini Monte Carlo (8 random draws from unseen tiles)
     * so MoveCoach and BotV2 share the exact same calibrated EXCHANGE win-probability scale.
     */
    public double evaluateExchangeWinProb(Board boardBefore,
                                          List<Tile> leaveRack,
                                          List<Tile> swappedTiles,
                                          int swapCount,
                                          boolean actorIsFirst,
                                          int turnNum,
                                          int bagRemBefore,
                                          int scoreDiff) {
        if (winProbEvaluator == null) {
            return 1.0 / (1.0 + Math.exp(-scoreDiff / 85.0));
        }

        List<Tile> currentRack = new ArrayList<>();
        if (leaveRack != null) currentRack.addAll(leaveRack);
        if (swappedTiles != null) currentRack.addAll(swappedTiles);

        List<Tile> unseenPool = buildUnseenTilePool(boardBefore, currentRack);
        int[] boardSummary = FeatureExtractor.scanBoardSummary(boardBefore);
        return runExchangeMiniMonteCarlo(
                leaveRack, swapCount, unseenPool, boardSummary,
                actorIsFirst, turnNum, bagRemBefore, scoreDiff
        );
    }

    /**
     * Selects Top-K PLAY and Top-K EXCHANGE candidates by heuristicEquity,
     * scores them with WinProbEvaluator via FeatureExtractor (with Mini Monte Carlo for EXCHANGE),
     * enforces the Endgame Rack-out Guardrail when tilesInBag == 0,
     * and returns the ranked list sorted by winProb descending (heuristicEquity tie-breaker).
     */
    public List<MoveCandidate> evaluateAndRank(List<MoveCandidate> candidates,
                                               Board board,
                                               boolean actorIsFirst,
                                               int turnNum,
                                               int tilesInBag,
                                               int myScoreBefore,
                                               int oppScoreBefore) {
        if (candidates == null || candidates.isEmpty()) {
            return Collections.emptyList();
        }

        List<MoveCandidate> plays = new ArrayList<>();
        List<MoveCandidate> exchanges = new ArrayList<>();
        List<MoveCandidate> passes = new ArrayList<>();

        for (MoveCandidate c : candidates) {
            if (c.actionType == MoveCandidate.ACTION_PLAY) {
                plays.add(c);
            } else if (c.actionType == MoveCandidate.ACTION_EXCHANGE) {
                exchanges.add(c);
            } else {
                passes.add(c);
            }
        }

        Comparator<MoveCandidate> byHeuristicDesc = (a, b) -> {
            int cmp = Double.compare(b.heuristicEquity, a.heuristicEquity);
            if (cmp != 0) return cmp;
            return Integer.compare(b.rawScore, a.rawScore);
        };
        plays.sort(byHeuristicDesc);
        exchanges.sort(byHeuristicDesc);
        passes.sort(byHeuristicDesc);

        List<MoveCandidate> shortlisted = new ArrayList<>();

        // Priority 5 Endgame Guardrail: ensure highest-scoring Rack-out PLAY(s) are always included when bag == 0
        List<MoveCandidate> rackOuts = new ArrayList<>();
        if (tilesInBag == 0) {
            for (MoveCandidate p : plays) {
                if (p.leaveRack.isEmpty()) {
                    rackOuts.add(p);
                }
            }
            rackOuts.sort((a, b) -> {
                int cmp = Integer.compare(b.rawScore, a.rawScore);
                return (cmp != 0) ? cmp : Double.compare(b.heuristicEquity, a.heuristicEquity);
            });
            if (!rackOuts.isEmpty()) {
                shortlisted.add(rackOuts.get(0));
            }
        }

        int playCount = Math.min(topKPlay, plays.size());
        for (int i = 0; i < playCount; i++) {
            MoveCandidate p = plays.get(i);
            if (!shortlisted.contains(p)) {
                shortlisted.add(p);
            }
        }

        // Also ensure highest raw-score PLAY is evaluated by ML
        if (plays.size() > playCount) {
            MoveCandidate highestRaw = plays.get(0);
            for (int i = 1; i < plays.size(); i++) {
                if (plays.get(i).rawScore > highestRaw.rawScore) {
                    highestRaw = plays.get(i);
                }
            }
            if (!shortlisted.contains(highestRaw)) {
                shortlisted.add(highestRaw);
            }
        }

        int exCount = Math.min(topKExchange, exchanges.size());
        for (int i = 0; i < exCount; i++) {
            shortlisted.add(exchanges.get(i));
        }

        if (!passes.isEmpty()) {
            shortlisted.add(passes.get(0));
        }

        // Score shortlisted candidates with WinProbEvaluator if loaded
        if (winProbEvaluator != null) {
            Board workBoard = board.copy();
            int[] preBoardSummary = FeatureExtractor.scanBoardSummary(workBoard);

            // Build unseen tile pool ONCE for EXCHANGE Mini Monte Carlo
            List<Tile> unseenPool = null;
            if (exCount > 0 && tilesInBag >= 5) {
                List<Tile> fullRack = reconstructRack(shortlisted);
                unseenPool = buildUnseenTilePool(workBoard, fullRack);
            }

            MoveCandidate bestNonBlankPlay = null;
            for (MoveCandidate cand : shortlisted) {
                if (cand.actionType == MoveCandidate.ACTION_PLAY) {
                    double[] feats = FeatureExtractor.buildFeaturesForCandidate(
                            cand, workBoard, actorIsFirst, turnNum, tilesInBag, myScoreBefore, oppScoreBefore
                    );
                    double rawWp = winProbEvaluator.predictWinProb(feats);
                    double blunderPenalty = computeTacticalBlunderPenalty(cand, feats, tilesInBag);
                    cand.winProb = Math.max(0.001, Math.min(0.999, rawWp - blunderPenalty));
                    if (!usesBlankTile(cand.placements)) {
                        if (bestNonBlankPlay == null
                                || cand.heuristicEquity > bestNonBlankPlay.heuristicEquity
                                || (cand.heuristicEquity == bestNonBlankPlay.heuristicEquity
                                    && cand.rawScore > bestNonBlankPlay.rawScore)) {
                            bestNonBlankPlay = cand;
                        }
                    }
                } else if (cand.actionType == MoveCandidate.ACTION_EXCHANGE && tilesInBag >= 5 && unseenPool != null) {
                    int scoreDiff = myScoreBefore - oppScoreBefore;
                    cand.winProb = runExchangeMiniMonteCarlo(
                            cand.leaveRack, cand.swappedTiles.size(), unseenPool, preBoardSummary,
                            actorIsFirst, turnNum, tilesInBag, scoreDiff
                    );
                } else {
                    double[] feats = FeatureExtractor.buildFeaturesForCandidate(
                            cand, workBoard, actorIsFirst, turnNum, tilesInBag, myScoreBefore, oppScoreBefore
                    );
                    cand.winProb = winProbEvaluator.predictWinProb(feats);
                }
            }

            // Guard against extreme-scoreDiff LightGBM boundary noise: a strictly inferior EXCHANGE
            // (passing up >= +20 pts and >= +8.0 heuristicEquity without saving a Blank) cannot outrank that PLAY.
            if (bestNonBlankPlay != null && bestNonBlankPlay.rawScore >= 20 && bestNonBlankPlay.winProb >= 0.0) {
                for (MoveCandidate cand : shortlisted) {
                    if (cand.actionType == MoveCandidate.ACTION_EXCHANGE
                            && (bestNonBlankPlay.heuristicEquity - cand.heuristicEquity) >= 8.0
                            && cand.winProb >= bestNonBlankPlay.winProb) {
                        cand.winProb = Math.max(0.0, bestNonBlankPlay.winProb - 0.015);
                    }
                }
            }

            shortlisted.sort((a, b) -> {
                int cmp = Double.compare(b.winProb, a.winProb);
                if (cmp != 0) return cmp;
                cmp = Double.compare(b.heuristicEquity, a.heuristicEquity);
                if (cmp != 0) return cmp;
                cmp = Integer.compare(b.rawScore, a.rawScore);
                if (cmp != 0) return cmp;
                return Integer.compare(b.actionType, a.actionType);
            });
        } else {
            // Fallback: rank strictly by heuristicEquity
            shortlisted.sort((a, b) -> {
                int cmp = Double.compare(b.heuristicEquity, a.heuristicEquity);
                if (cmp != 0) return cmp;
                cmp = Integer.compare(b.rawScore, a.rawScore);
                if (cmp != 0) return cmp;
                return Integer.compare(b.actionType, a.actionType);
            });
        }

        // Priority 5 Endgame Rack-out Guardrail: force-promote Rack-out PLAY moves (highest rawScore first)
        if (tilesInBag == 0 && !rackOuts.isEmpty()) {
            shortlisted.sort((a, b) -> {
                boolean aOut = (a.actionType == MoveCandidate.ACTION_PLAY && a.leaveRack.isEmpty());
                boolean bOut = (b.actionType == MoveCandidate.ACTION_PLAY && b.leaveRack.isEmpty());
                if (aOut != bOut) return Boolean.compare(bOut, aOut);
                if (aOut) {
                    int rawCmp = Integer.compare(b.rawScore, a.rawScore);
                    if (rawCmp != 0) return rawCmp;
                    return Double.compare(b.heuristicEquity, a.heuristicEquity);
                }
                int wpCmp = Double.compare(b.winProb, a.winProb);
                if (wpCmp != 0) return wpCmp;
                return Double.compare(b.heuristicEquity, a.heuristicEquity);
            });
        }

        return shortlisted;
    }

    /**
     * Lightweight Mini Monte Carlo (8 draws from unseen tiles to complete an 8-tile rack) for EXCHANGE.
     * Uses unbiased modal swap count (tiles_used = max(4, swapCount)) to eliminate the sparse
     * tiles_used == 1 (+0.57 log-odds) selection-bias spike in models/win_prob_lgbm.txt.
     */
    private double runExchangeMiniMonteCarlo(List<Tile> leaveRack,
                                             int swapCount,
                                             List<Tile> unseenPool,
                                             int[] boardSummary,
                                             boolean actorIsFirst,
                                             int turnNum,
                                             int tilesInBag,
                                             int scoreDiff) {
        int safeSwap = Math.max(1, swapCount);
        int unbiasedTilesUsed = Math.max(4, safeSwap);
        int baseLeaveSize = (leaveRack == null) ? 0 : leaveRack.size();
        int targetDraws = Math.min(Math.max(0, 8 - baseLeaveSize), Math.min(safeSwap, unseenPool.size()));

        if (targetDraws <= 0 || unseenPool.isEmpty()) {
            double[] feats = FeatureExtractor.buildFeaturesFast(
                    actorIsFirst, turnNum, tilesInBag, scoreDiff,
                    MoveCandidate.ACTION_EXCHANGE, 0, unbiasedTilesUsed, 0,
                    leaveRack, boardSummary, ZERO_EXPOSED
            );
            return winProbEvaluator.predictWinProb(feats);
        }

        int poolSize = unseenPool.size();
        Tile[] poolArr = unseenPool.toArray(new Tile[poolSize]);
        List<Tile> mcRack = new ArrayList<>(baseLeaveSize + targetDraws);

        // Deterministic seed per state for reproducible, jitter-free evaluations
        long seed = 0x9E3779B97F4A7C15L
                ^ (turnNum * 31L)
                ^ ((long) tilesInBag << 12)
                ^ ((long) scoreDiff << 24)
                ^ ((long) safeSwap << 40);
        SplittableRandom rng = new SplittableRandom(seed);

        double sumProb = 0.0;
        for (int s = 0; s < EXCHANGE_MC_SAMPLES; s++) {
            mcRack.clear();
            if (leaveRack != null) mcRack.addAll(leaveRack);

            // Partial Fisher-Yates draw of targetDraws tiles without replacement
            for (int d = 0; d < targetDraws; d++) {
                int pick = d + rng.nextInt(poolSize - d);
                Tile tmp = poolArr[d];
                poolArr[d] = poolArr[pick];
                poolArr[pick] = tmp;
                mcRack.add(poolArr[d]);
            }

            double[] feats = FeatureExtractor.buildFeaturesFast(
                    actorIsFirst, turnNum, tilesInBag, scoreDiff,
                    MoveCandidate.ACTION_EXCHANGE, 0, unbiasedTilesUsed, 0,
                    mcRack, boardSummary, ZERO_EXPOSED
            );
            sumProb += winProbEvaluator.predictWinProb(feats);
        }

        return sumProb / EXCHANGE_MC_SAMPLES;
    }

    private List<Tile> reconstructRack(List<MoveCandidate> shortlisted) {
        for (MoveCandidate c : shortlisted) {
            if (c.actionType == MoveCandidate.ACTION_EXCHANGE) {
                List<Tile> full = new ArrayList<>(c.leaveRack.size() + c.swappedTiles.size());
                full.addAll(c.leaveRack);
                full.addAll(c.swappedTiles);
                return full;
            }
            if (c.actionType == MoveCandidate.ACTION_PLAY) {
                List<Tile> full = new ArrayList<>(c.leaveRack.size() + c.placements.size());
                full.addAll(c.leaveRack);
                for (PlacementRecord p : c.placements) full.add(p.tile);
                return full;
            }
            if (c.actionType == MoveCandidate.ACTION_PASS && !c.leaveRack.isEmpty()) {
                return new ArrayList<>(c.leaveRack);
            }
        }
        return Collections.emptyList();
    }

    private List<Tile> buildUnseenTilePool(Board board, List<Tile> actorRack) {
        Map<String, Integer> seenCounts = new HashMap<>();
        for (int r = 0; r < 15; r++) {
            for (int c = 0; c < 15; c++) {
                Tile t = board.getTileAt(r, c);
                if (t != null) {
                    seenCounts.merge(tileKey(t), 1, Integer::sum);
                }
            }
        }
        if (actorRack != null) {
            for (Tile t : actorRack) {
                seenCounts.merge(tileKey(t), 1, Integer::sum);
            }
        }

        List<Tile> unseen = new ArrayList<>(100);
        for (Tile sample : FULL_TILE_POOL) {
            String key = tileKey(sample);
            int seen = seenCounts.getOrDefault(key, 0);
            if (seen > 0) {
                seenCounts.put(key, seen - 1);
            } else {
                unseen.add(sample);
            }
        }
        return unseen;
    }

    private static String tileKey(Tile t) {
        if (t.getType() == Tile.Type.BLANK || t.getFaceValue() == null || t.getFaceValue().isEmpty()) {
            return "BLANK";
        }
        return t.getFaceValue().replace("×", "x");
    }

    /**
     * Explicit WinProb penalty for low-value plays that hand over direct 3E/2E multiplier
     * access or burn critical '=' / BLANK tiles for minimal points (addressing sparse regions
     * in V1 self-play LightGBM training data).
     */
    static double computeTacticalBlunderPenalty(MoveCandidate cand, double[] feats, int tilesInBag) {
        if (cand == null || cand.actionType != MoveCandidate.ACTION_PLAY || tilesInBag <= 0) {
            return 0.0;
        }
        if (cand.isBingo() || cand.leaveRack.isEmpty()) {
            return 0.0;
        }

        int raw = cand.rawScore;
        int exposed3e = (int) feats[22];
        int exposed2e = (int) feats[23];
        int leaveEq = (int) feats[11];
        int usedBlanks = (int) feats[8];
        int usedEquals = countUsedEquals(cand.placements);

        double penalty = 0.0;

        // 1. Direct multiplier exposure penalty (steep on low-point plays)
        if (exposed3e > 0) {
            double per3e = 0.006;
            if (raw < 28) {
                per3e += 0.044 * ((28.0 - raw) / 28.0);
            }
            penalty += exposed3e * per3e;
        }
        if (exposed2e > 0) {
            double per2e = 0.002;
            if (raw < 20) {
                per2e += 0.028 * ((20.0 - raw) / 20.0);
            }
            penalty += exposed2e * per2e;
        }

        // 2. '=' preservation penalty — burning '=' (especially your last '=') for minimal points
        if (tilesInBag >= 5 && usedEquals > 0) {
            if (leaveEq == 0 && raw < 18) {
                penalty += 0.032 * ((18.0 - raw) / 18.0);
            } else if (raw < 12) {
                penalty += 0.012 * ((12.0 - raw) / 12.0);
            }
        }

        // 3. Blank preservation penalty — burning BLANK on a minimal-point play
        if (tilesInBag >= 5 && usedBlanks > 0 && raw < 22) {
            penalty += usedBlanks * 0.026 * ((22.0 - raw) / 22.0);
        }

        return penalty;
    }

    static int countUsedEquals(List<PlacementRecord> placements) {
        if (placements == null) return 0;
        int count = 0;
        for (PlacementRecord p : placements) {
            if (p.tile.getType() == Tile.Type.EQUALS || "=".equals(p.tile.getFaceValue())) {
                count++;
            }
        }
        return count;
    }

    private static boolean usesBlankTile(List<PlacementRecord> placements) {
        if (placements == null) return false;
        for (PlacementRecord p : placements) {
            if (p.tile.getType() == Tile.Type.BLANK || p.tile.getFaceValue().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static List<Tile> buildStandardTilePool() {
        List<Tile> list = new ArrayList<>(100);
        addPool(list, Tile.Type.NUMBER, "0", 1, 5);
        addPool(list, Tile.Type.NUMBER, "1", 1, 6);
        addPool(list, Tile.Type.NUMBER, "2", 1, 6);
        addPool(list, Tile.Type.NUMBER, "3", 1, 5);
        addPool(list, Tile.Type.NUMBER, "4", 2, 5);
        addPool(list, Tile.Type.NUMBER, "5", 2, 4);
        addPool(list, Tile.Type.NUMBER, "6", 2, 4);
        addPool(list, Tile.Type.NUMBER, "7", 2, 4);
        addPool(list, Tile.Type.NUMBER, "8", 2, 4);
        addPool(list, Tile.Type.NUMBER, "9", 2, 4);
        addPool(list, Tile.Type.NUMBER, "10", 3, 2);
        addPool(list, Tile.Type.NUMBER, "11", 4, 1);
        addPool(list, Tile.Type.NUMBER, "12", 3, 2);
        addPool(list, Tile.Type.NUMBER, "13", 6, 1);
        addPool(list, Tile.Type.NUMBER, "14", 4, 1);
        addPool(list, Tile.Type.NUMBER, "15", 4, 1);
        addPool(list, Tile.Type.NUMBER, "16", 4, 1);
        addPool(list, Tile.Type.NUMBER, "17", 6, 1);
        addPool(list, Tile.Type.NUMBER, "18", 4, 1);
        addPool(list, Tile.Type.NUMBER, "19", 7, 1);
        addPool(list, Tile.Type.NUMBER, "20", 5, 1);
        addPool(list, Tile.Type.OPERATOR, "+", 2, 4);
        addPool(list, Tile.Type.OPERATOR, "-", 2, 4);
        addPool(list, Tile.Type.OPERATOR, "x", 2, 4);
        addPool(list, Tile.Type.OPERATOR, "÷", 2, 4);
        addPool(list, Tile.Type.OPERATOR, "+/-", 1, 5);
        addPool(list, Tile.Type.OPERATOR, "x/÷", 1, 4);
        addPool(list, Tile.Type.EQUALS, "=", 1, 11);
        addPool(list, Tile.Type.BLANK, "", 0, 4);
        return Collections.unmodifiableList(list);
    }

    private static void addPool(List<Tile> list, Tile.Type type, String face, int score, int count) {
        for (int i = 0; i < count; i++) {
            list.add(new Tile(type, face, score));
        }
    }
}
