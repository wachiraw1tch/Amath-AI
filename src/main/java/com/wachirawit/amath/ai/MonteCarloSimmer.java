package com.wachirawit.amath.ai;

import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.util.*;

/**
 * 2-Ply Monte Carlo Simmer for Taipan 2.0 (opening/midgame when tilesInBag > 0).
 *
 * Uses Common Random Numbers (CRN) across Top-K candidates:
 * - Samples opponent racks (and disjoint replacement draws) from the exact unseen tile pool
 *   using a deterministic per-turn seed derived from board/rack/score state.
 * - For each candidate in Top-K, applies it onto a clean deep-copied board, computes the
 *   opponent's best fast 1-ply counter-move via MoveGeneratorV2, and evaluates the resulting
 *   2-ply Win Probability via WinProbEvaluator + FeatureExtractor.
 * - Enforces a strict time budget (default 300 ms), checking after complete rollouts so every
 *   candidate is averaged over the exact same number of rollouts.
 * - Never mutates the caller's live Board, live Rack, or MoveCandidate objects.
 */
public class MonteCarloSimmer {

    public static final int DEFAULT_TOP_K = 6;
    public static final int DEFAULT_NUM_ROLLOUTS = 12;
    public static final long DEFAULT_TIME_BUDGET_MS = 300L;
    public static final double EXCHANGE_INCLUDE_WIN_PROB_GAP = 0.05;

    private static final int AVG_OPP_TURN_PTS = 32;
    private static final double SELF_VIEW_WEIGHT = 0.65;
    private static final double OPP_VIEW_WEIGHT = 0.35;
    private static final int[] ZERO_EXPOSED = {0, 0};
    private static final long DEFAULT_OPP_GEN_BUDGET_MS = 10L;
    private static final long HARD_CEILING_EXTRA_MS = 60L;

    private static final List<Tile> STANDARD_TILE_POOL = buildStandardTilePool();

    public static class CandidateStat {
        public final MoveCandidate candidate;
        public final double onePlyWinProb;
        public final double twoPlyWinProb;
        public final int rollouts;

        public CandidateStat(MoveCandidate candidate, double onePlyWinProb, double twoPlyWinProb, int rollouts) {
            this.candidate = candidate;
            this.onePlyWinProb = onePlyWinProb;
            this.twoPlyWinProb = twoPlyWinProb;
            this.rollouts = rollouts;
        }
    }

    public static class Result {
        public final MoveCandidate bestMove;
        public final double bestOnePlyWinProb;
        public final double bestTwoPlyWinProb;
        public final int candidatesEvaluated;
        public final int rolloutsCompleted;
        public final double elapsedMs;
        public final boolean fellBackToOnePly;
        public final List<CandidateStat> stats;

        public Result(MoveCandidate bestMove, double bestOnePlyWinProb, double bestTwoPlyWinProb,
                      int candidatesEvaluated, int rolloutsCompleted, double elapsedMs,
                      boolean fellBackToOnePly, List<CandidateStat> stats) {
            this.bestMove = bestMove;
            this.bestOnePlyWinProb = bestOnePlyWinProb;
            this.bestTwoPlyWinProb = bestTwoPlyWinProb;
            this.candidatesEvaluated = candidatesEvaluated;
            this.rolloutsCompleted = rolloutsCompleted;
            this.elapsedMs = elapsedMs;
            this.fellBackToOnePly = fellBackToOnePly;
            this.stats = (stats == null) ? Collections.emptyList() : Collections.unmodifiableList(stats);
        }
    }

    private final MoveGeneratorV2 generator;
    private final WinProbEvaluator winProbEvaluator;
    private final int topK;
    private final int maxRollouts;
    private final long defaultTimeBudgetMs;
    private final long oppGenBudgetMs;

    public MonteCarloSimmer(MoveGeneratorV2 generator, WinProbEvaluator winProbEvaluator) {
        this(generator, winProbEvaluator, DEFAULT_TOP_K, DEFAULT_NUM_ROLLOUTS, DEFAULT_TIME_BUDGET_MS, DEFAULT_OPP_GEN_BUDGET_MS);
    }

    public MonteCarloSimmer(MoveGeneratorV2 generator, WinProbEvaluator winProbEvaluator,
                            int topK, int maxRollouts, long defaultTimeBudgetMs) {
        this(generator, winProbEvaluator, topK, maxRollouts, defaultTimeBudgetMs, DEFAULT_OPP_GEN_BUDGET_MS);
    }

    public MonteCarloSimmer(MoveGeneratorV2 generator, WinProbEvaluator winProbEvaluator,
                            int topK, int maxRollouts, long defaultTimeBudgetMs, long oppGenBudgetMs) {
        this.generator = (generator != null) ? generator : new MoveGeneratorV2();
        this.winProbEvaluator = winProbEvaluator;
        this.topK = Math.max(1, topK);
        this.maxRollouts = Math.max(1, maxRollouts);
        this.defaultTimeBudgetMs = Math.max(30L, defaultTimeBudgetMs);
        this.oppGenBudgetMs = Math.max(10L, oppGenBudgetMs);
    }

    public Result simulate(List<MoveCandidate> rankedCandidates,
                           Board liveBoard,
                           List<Tile> liveMyRack,
                           int tilesInBag,
                           boolean actorIsFirst,
                           int turnNum,
                           int myScore,
                           int oppScore) {
        return simulate(rankedCandidates, liveBoard, liveMyRack, tilesInBag,
                actorIsFirst, turnNum, myScore, oppScore, defaultTimeBudgetMs);
    }

    /**
     * Runs 2-ply CRN Monte Carlo rollouts on Top-K legal candidates when tilesInBag > 0.
     * Never mutates liveBoard, liveMyRack, or rankedCandidates.
     */
    public Result simulate(List<MoveCandidate> rankedCandidates,
                           Board liveBoard,
                           List<Tile> liveMyRack,
                           int tilesInBag,
                           boolean actorIsFirst,
                           int turnNum,
                           int myScore,
                           int oppScore,
                           long timeBudgetMs) {
        long startNs = System.nanoTime();
        long budgetMs = Math.max(30L, timeBudgetMs);

        List<MoveCandidate> shortlist = buildShortlist(rankedCandidates, tilesInBag, topK);
        if (shortlist.isEmpty()) {
            double elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0;
            return new Result(null, 0.0, 0.0, 0, 0, elapsedMs, true, Collections.emptyList());
        }

        if (shortlist.size() == 1 || liveBoard == null || liveMyRack == null || tilesInBag <= 0) {
            MoveCandidate only = shortlist.get(0);
            double wp = safeOnePlyWinProb(only, myScore, oppScore);
            double elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0;
            List<CandidateStat> st = Collections.singletonList(new CandidateStat(only, wp, wp, 0));
            return new Result(only, wp, wp, shortlist.size(), 0, elapsedMs, true, st);
        }

        // Deep-copy board and compute exact unseen pool (live objects are never touched afterwards)
        Board workBoard = deepCloneBoard(liveBoard);
        List<Tile> unseenPool = buildUnseenPool(workBoard, liveMyRack);
        if (unseenPool.isEmpty()) {
            MoveCandidate fallback = shortlist.get(0);
            double wp = safeOnePlyWinProb(fallback, myScore, oppScore);
            double elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0;
            List<CandidateStat> st = Collections.singletonList(new CandidateStat(fallback, wp, wp, 0));
            return new Result(fallback, wp, wp, shortlist.size(), 0, elapsedMs, true, st);
        }

        int k = shortlist.size();
        double[] onePlyWps = new double[k];
        int[] usedBlanksArr = new int[k];
        for (int i = 0; i < k; i++) {
            MoveCandidate c = shortlist.get(i);
            onePlyWps[i] = safeOnePlyWinProb(c, myScore, oppScore);
            usedBlanksArr[i] = FeatureExtractor.countUsedBlanks(c.placements);
        }

        long softDeadlineNs = startNs + budgetMs * 1_000_000L;
        long hardDeadlineNs = startNs + (budgetMs + HARD_CEILING_EXTRA_MS) * 1_000_000L;

        // Deterministic CRN seed per position for reproducible rollouts
        long turnSeed = computeTurnSeed(workBoard, liveMyRack, tilesInBag, actorIsFirst, turnNum, myScore, oppScore);
        SplittableRandom rng = new SplittableRandom(turnSeed);

        int poolSize = unseenPool.size();
        int oppRackSize = Math.min(8, poolSize);
        Tile[] poolArr = unseenPool.toArray(new Tile[poolSize]);

        double[] wpSum = new double[k];
        double[] rolloutScratch = new double[k];
        int completedRollouts = 0;

        for (int s = 0; s < maxRollouts; s++) {
            long nowNs = System.nanoTime();
            if (completedRollouts > 0) {
                long elapsedNs = nowNs - startNs;
                long avgRolloutNs = elapsedNs / completedRollouts;
                // Stop before starting another rollout if it is likely to exceed the budget
                if (nowNs >= softDeadlineNs || (nowNs + (long) (avgRolloutNs * 0.85)) > softDeadlineNs) {
                    break;
                }
            }

            // Sample ONE opponent rack + disjoint bag draw order for this rollout (CRN)
            int drawsNeeded = Math.min(poolSize, oppRackSize + 8);
            for (int d = 0; d < drawsNeeded; d++) {
                int pick = d + rng.nextInt(poolSize - d);
                Tile tmp = poolArr[d];
                poolArr[d] = poolArr[pick];
                poolArr[pick] = tmp;
            }

            List<Tile> sampledOppRack = new ArrayList<>(oppRackSize);
            for (int i = 0; i < oppRackSize; i++) {
                Tile t = poolArr[i];
                sampledOppRack.add(new Tile(t.getType(), t.getFaceValue(), t.getScore()));
            }

            // Cache opponent reply for non-board-mutating moves (EXCHANGE / PASS) within the same rollout
            MoveCandidate cachedStaticOppReply = null;
            boolean hasCachedStaticOppReply = false;
            boolean rolloutAborted = false;

            for (int i = 0; i < k; i++) {
                if (System.nanoTime() >= hardDeadlineNs) {
                    rolloutAborted = true;
                    break;
                }

                MoveCandidate cand = shortlist.get(i);
                int bagAfterUs = FeatureExtractor.computeTilesInBagAfter(cand.actionType, tilesInBag, cand.getTilesUsed());
                int myScoreAfter = myScore + cand.rawScore;

                if (cand.actionType == MoveCandidate.ACTION_PLAY && !cand.placements.isEmpty()) {
                    applyCandidatePlay(workBoard, cand);
                    try {
                        MoveCandidate oppReply = findFastOpponentReply(workBoard, sampledOppRack, bagAfterUs);
                        rolloutScratch[i] = evaluateTwoPlyWinProb(
                                cand, usedBlanksArr[i], oppReply, sampledOppRack,
                                workBoard, poolArr, oppRackSize, poolSize,
                                tilesInBag, bagAfterUs, actorIsFirst, turnNum, myScoreAfter, oppScore
                        );
                    } finally {
                        undoCandidatePlay(workBoard, cand);
                    }
                } else {
                    // EXCHANGE or PASS leaves workBoard unchanged -> reuse opponent's reply in this rollout
                    if (!hasCachedStaticOppReply) {
                        cachedStaticOppReply = findFastOpponentReply(workBoard, sampledOppRack, bagAfterUs);
                        hasCachedStaticOppReply = true;
                    }
                    rolloutScratch[i] = evaluateTwoPlyWinProb(
                            cand, 0, cachedStaticOppReply, sampledOppRack,
                            workBoard, poolArr, oppRackSize, poolSize,
                            tilesInBag, bagAfterUs, actorIsFirst, turnNum, myScoreAfter, oppScore
                    );
                }
            }

            if (rolloutAborted) {
                break;
            }

            // Commit complete rollout atomically across all K candidates
            for (int i = 0; i < k; i++) {
                wpSum[i] += rolloutScratch[i];
            }
            completedRollouts++;

            if (System.nanoTime() >= softDeadlineNs) {
                break;
            }
        }

        double elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0;

        // Safe fallback if no full rollout completed before time budget expired
        if (completedRollouts == 0) {
            MoveCandidate fallback = shortlist.get(0);
            List<CandidateStat> stats = new ArrayList<>(k);
            for (int i = 0; i < k; i++) {
                stats.add(new CandidateStat(shortlist.get(i), onePlyWps[i], onePlyWps[i], 0));
            }
            return new Result(fallback, onePlyWps[0], onePlyWps[0], k, 0, elapsedMs, true, stats);
        }

        // Preserve MoveEvaluatorV2's non-blank PLAY sanity guard so extreme-scoreDiff
        // LightGBM boundary noise cannot promote an inferior EXCHANGE over a strong PLAY
        MoveCandidate bestNonBlankPlay = null;
        double bestNonBlankPlay2Ply = -1.0;
        double[] avgWps = new double[k];
        for (int i = 0; i < k; i++) {
            avgWps[i] = wpSum[i] / completedRollouts;
            MoveCandidate c = shortlist.get(i);
            if (c.actionType == MoveCandidate.ACTION_PLAY && usedBlanksArr[i] == 0) {
                if (bestNonBlankPlay == null
                        || c.heuristicEquity > bestNonBlankPlay.heuristicEquity
                        || (c.heuristicEquity == bestNonBlankPlay.heuristicEquity && c.rawScore > bestNonBlankPlay.rawScore)) {
                    bestNonBlankPlay = c;
                    bestNonBlankPlay2Ply = avgWps[i];
                }
            }
        }
        if (bestNonBlankPlay != null && bestNonBlankPlay.rawScore >= 20 && bestNonBlankPlay2Ply >= 0.0) {
            for (int i = 0; i < k; i++) {
                MoveCandidate c = shortlist.get(i);
                if (c.actionType == MoveCandidate.ACTION_EXCHANGE
                        && (bestNonBlankPlay.heuristicEquity - c.heuristicEquity) >= 8.0
                        && avgWps[i] >= bestNonBlankPlay2Ply) {
                    avgWps[i] = Math.max(0.0, bestNonBlankPlay2Ply - 0.015);
                }
            }
        }

        List<CandidateStat> stats = new ArrayList<>(k);
        int bestIdx = 0;
        double bestAvgWp = -1.0;

        for (int i = 0; i < k; i++) {
            double avgWp = avgWps[i];
            stats.add(new CandidateStat(shortlist.get(i), onePlyWps[i], avgWp, completedRollouts));

            if (i == 0 || isBetterCandidate(shortlist.get(i), avgWp, onePlyWps[i],
                    shortlist.get(bestIdx), bestAvgWp, onePlyWps[bestIdx])) {
                bestIdx = i;
                bestAvgWp = avgWp;
            }
        }

        return new Result(
                shortlist.get(bestIdx),
                onePlyWps[bestIdx],
                bestAvgWp,
                k,
                completedRollouts,
                elapsedMs,
                false,
                stats
        );
    }

    private static boolean isBetterCandidate(MoveCandidate a, double a2Ply, double a1Ply,
                                             MoveCandidate b, double b2Ply, double b1Ply) {
        if (Math.abs(a2Ply - b2Ply) > 1e-9) {
            return a2Ply > b2Ply;
        }
        if (Math.abs(a1Ply - b1Ply) > 1e-9) {
            return a1Ply > b1Ply;
        }
        if (Math.abs(a.heuristicEquity - b.heuristicEquity) > 1e-9) {
            return a.heuristicEquity > b.heuristicEquity;
        }
        return a.rawScore > b.rawScore;
    }

    /**
     * Selects Top-K legal candidates by 1-ply WinProb, ensuring the top EXCHANGE candidate
     * is included whenever it is within 5% WinProb of #1.
     */
    private static List<MoveCandidate> buildShortlist(List<MoveCandidate> ranked, int tilesInBag, int k) {
        if (ranked == null || ranked.isEmpty()) {
            return Collections.emptyList();
        }

        List<MoveCandidate> legal = new ArrayList<>(ranked.size());
        for (MoveCandidate c : ranked) {
            if (c == null) continue;
            if (c.actionType == MoveCandidate.ACTION_EXCHANGE
                    && (tilesInBag < 5 || c.swappedIndices.isEmpty())) {
                continue;
            }
            legal.add(c);
        }
        if (legal.isEmpty()) {
            return Collections.emptyList();
        }

        int limit = Math.min(k, legal.size());
        List<MoveCandidate> shortlist = new ArrayList<>(limit);
        boolean hasExchange = false;
        for (int i = 0; i < limit; i++) {
            MoveCandidate c = legal.get(i);
            shortlist.add(c);
            if (c.actionType == MoveCandidate.ACTION_EXCHANGE) {
                hasExchange = true;
            }
        }

        // Ensure top EXCHANGE candidate is included if within 5% WinProb of #1
        if (!hasExchange && tilesInBag >= 5 && legal.size() > limit) {
            MoveCandidate top1 = shortlist.get(0);
            MoveCandidate bestExchange = null;
            for (int i = limit; i < legal.size(); i++) {
                MoveCandidate c = legal.get(i);
                if (c.actionType == MoveCandidate.ACTION_EXCHANGE) {
                    bestExchange = c;
                    break;
                }
            }
            if (bestExchange != null && top1.winProb >= 0.0 && bestExchange.winProb >= 0.0
                    && (top1.winProb - bestExchange.winProb) <= EXCHANGE_INCLUDE_WIN_PROB_GAP) {
                shortlist.set(limit - 1, bestExchange);
            }
        }

        return shortlist;
    }

    /**
     * Finds the opponent's best fast 1-ply counter-move on workBoard using MoveGeneratorV2:
     * highest heuristicEquity PLAY move (tie-break by rawScore), or PASS if none exists.
     */
    private MoveCandidate findFastOpponentReply(Board workBoard, List<Tile> oppRack, int bagAfterUs) {
        if (oppRack == null || oppRack.isEmpty()) {
            return MoveCandidate.pass(Collections.emptyList(), 0.0);
        }
        List<MoveCandidate> oppCands = generator.generateCandidates(workBoard, oppRack, bagAfterUs, oppGenBudgetMs);
        MoveCandidate bestPlay = null;
        for (MoveCandidate c : oppCands) {
            if (c.actionType != MoveCandidate.ACTION_PLAY || c.placements.isEmpty()) {
                continue;
            }
            if (bestPlay == null
                    || c.heuristicEquity > bestPlay.heuristicEquity
                    || (c.heuristicEquity == bestPlay.heuristicEquity && c.rawScore > bestPlay.rawScore)) {
                bestPlay = c;
            }
        }
        return (bestPlay != null) ? bestPlay : MoveCandidate.pass(oppRack, 0.0);
    }

    /**
     * Evaluates our 2-ply Win Probability after candidate `cand` and opponent's reply `oppReply`.
     * Combines our calibrated self-view WinProb (preserving leave/exchange quality + 2-ply score swing)
     * with the inverted opponent-view WinProb (capturing opponent leave & counter-exposed multipliers).
     */
    private double evaluateTwoPlyWinProb(MoveCandidate cand,
                                         int myUsedBlanks,
                                         MoveCandidate oppReply,
                                         List<Tile> sampledOppRack,
                                         Board boardAfterUs,
                                         Tile[] poolArr,
                                         int oppRackSize,
                                         int poolSize,
                                         int bagBeforeUs,
                                         int bagAfterUs,
                                         boolean actorIsFirst,
                                         int turnNum,
                                         int myScoreAfter,
                                         int oppScoreBefore) {
        int oppScoreAfter = oppScoreBefore + oppReply.rawScore;
        int bagAfterOpp = FeatureExtractor.computeTilesInBagAfter(oppReply.actionType, bagAfterUs, oppReply.getTilesUsed());

        // Exact terminal check if bag emptied on our move and opponent immediately racked out
        if (bagAfterUs == 0 && oppReply.actionType == MoveCandidate.ACTION_PLAY && oppReply.leaveRack.isEmpty()) {
            List<Tile> myRackAfterDraw = buildPostDrawRack(cand, poolArr, oppRackSize, poolSize, bagBeforeUs);
            int myFinal = myScoreAfter - 2 * sumRackScore(myRackAfterDraw);
            if (myFinal > oppScoreAfter) return 1.0;
            if (myFinal < oppScoreAfter) return 0.0;
            return 0.5;
        }

        int[] boardAfterOppSummary;
        int[] oppExposed;
        if (oppReply.actionType == MoveCandidate.ACTION_PLAY && !oppReply.placements.isEmpty()) {
            applyCandidatePlay(boardAfterUs, oppReply);
            try {
                boardAfterOppSummary = FeatureExtractor.scanBoardSummary(boardAfterUs);
                oppExposed = FeatureExtractor.countExposedMultipliers(boardAfterUs, oppReply.placements);
            } finally {
                undoCandidatePlay(boardAfterUs, oppReply);
            }
        } else {
            boardAfterOppSummary = FeatureExtractor.scanBoardSummary(boardAfterUs);
            oppExposed = ZERO_EXPOSED;
        }

        int netScoreDiff2Ply = myScoreAfter - oppScoreAfter;
        if (winProbEvaluator == null) {
            return sigmoidFallback(netScoreDiff2Ply);
        }

        // 1. Opponent's perspective right after opponent's reply (exact model timing for opp turn).
        //    When opponent has no PLAY and bag >= 5, real players EXCHANGE rather than PASS;
        //    mapping out-of-distribution (PASS, bag>=5) to EXCHANGE keeps LightGBM well-calibrated.
        int oppUsedBlanks = FeatureExtractor.countUsedBlanks(oppReply.placements);
        List<Tile> oppLeave = (oppReply.actionType == MoveCandidate.ACTION_PLAY) ? oppReply.leaveRack : sampledOppRack;
        int oppEvalAction = (oppReply.actionType == MoveCandidate.ACTION_PASS && bagAfterUs >= 5)
                ? MoveCandidate.ACTION_EXCHANGE
                : oppReply.actionType;
        int oppEvalTilesUsed = (oppEvalAction == MoveCandidate.ACTION_EXCHANGE) ? 4 : oppReply.getTilesUsed();
        double[] oppFeats = FeatureExtractor.buildFeaturesFast(
                !actorIsFirst,
                turnNum + 1,
                bagAfterOpp,
                oppScoreAfter - myScoreAfter,
                oppEvalAction,
                oppReply.rawScore,
                oppEvalTilesUsed,
                oppUsedBlanks,
                oppLeave,
                boardAfterOppSummary,
                oppExposed
        );
        double myWpFromOpp = 1.0 - winProbEvaluator.predictWinProb(oppFeats);

        // 2. Our perspective with 2-ply score adjustment (aligned to pre-opp-turn model scale;
        //    ZERO_EXPOSED avoids double-counting since opponent already responded in this rollout)
        int calibratedMyScoreDiff = netScoreDiff2Ply + AVG_OPP_TURN_PTS;
        double myWpFromSelf;
        if (cand.actionType == MoveCandidate.ACTION_EXCHANGE) {
            List<Tile> postSwapRack = buildPostDrawRack(cand, poolArr, oppRackSize, poolSize, bagBeforeUs);
            int unbiasedTilesUsed = Math.max(4, Math.max(1, cand.swappedTiles.size()));
            double[] selfFeats = FeatureExtractor.buildFeaturesFast(
                    actorIsFirst,
                    turnNum + 1,
                    bagAfterOpp,
                    calibratedMyScoreDiff,
                    MoveCandidate.ACTION_EXCHANGE,
                    0,
                    unbiasedTilesUsed,
                    0,
                    postSwapRack,
                    boardAfterOppSummary,
                    ZERO_EXPOSED
            );
            myWpFromSelf = winProbEvaluator.predictWinProb(selfFeats);
        } else {
            double[] selfFeats = FeatureExtractor.buildFeaturesFast(
                    actorIsFirst,
                    turnNum + 1,
                    bagAfterOpp,
                    calibratedMyScoreDiff,
                    cand.actionType,
                    cand.rawScore,
                    cand.getTilesUsed(),
                    myUsedBlanks,
                    cand.leaveRack,
                    boardAfterOppSummary,
                    ZERO_EXPOSED
            );
            myWpFromSelf = winProbEvaluator.predictWinProb(selfFeats);
        }

        return SELF_VIEW_WEIGHT * myWpFromSelf + OPP_VIEW_WEIGHT * myWpFromOpp;
    }

    private static List<Tile> buildPostDrawRack(MoveCandidate cand, Tile[] poolArr,
                                                int oppRackSize, int poolSize, int bagBeforeUs) {
        List<Tile> result = new ArrayList<>(8);
        if (cand.leaveRack != null) {
            result.addAll(cand.leaveRack);
        }
        int needed = Math.max(0, 8 - result.size());
        int availableFromBag = Math.max(0, Math.min(bagBeforeUs, poolSize - oppRackSize));
        int drawCount = Math.min(needed, Math.min(cand.getTilesUsed(), availableFromBag));
        for (int i = 0; i < drawCount; i++) {
            result.add(poolArr[oppRackSize + i]);
        }
        return result;
    }

    private double safeOnePlyWinProb(MoveCandidate c, int myScore, int oppScore) {
        if (c.winProb >= 0.0) {
            return c.winProb;
        }
        return sigmoidFallback((myScore + c.rawScore) - oppScore);
    }

    private static double sigmoidFallback(double scoreDiff) {
        return 1.0 / (1.0 + Math.exp(-scoreDiff / 85.0));
    }

    private static void applyCandidatePlay(Board board, MoveCandidate cand) {
        for (int i = 0; i < cand.placements.size(); i++) {
            PlacementRecord p = cand.placements.get(i);
            Tile placed = new Tile(p.tile.getType(), p.tile.getFaceValue(), p.tile.getScore());
            placed.setChosenValue(cand.chosenValues.get(i));
            board.placeTile(p.row, p.col, placed);
        }
    }

    private static void undoCandidatePlay(Board board, MoveCandidate cand) {
        for (PlacementRecord p : cand.placements) {
            board.placeTile(p.row, p.col, null);
        }
    }

    private static long computeTurnSeed(Board board, List<Tile> myRack, int tilesInBag,
                                        boolean actorIsFirst, int turnNum, int myScore, int oppScore) {
        long h = 0x9E3779B97F4A7C15L;
        h = mix64(h ^ (actorIsFirst ? 1L : 0L));
        h = mix64(h ^ turnNum);
        h = mix64(h ^ tilesInBag);
        h = mix64(h ^ myScore);
        h = mix64(h ^ oppScore);

        for (int r = 0; r < 15; r++) {
            for (int c = 0; c < 15; c++) {
                Tile t = board.getTileAt(r, c);
                if (t != null) {
                    long cellHash = ((long) r << 16) ^ ((long) c << 8) ^ t.getScore();
                    cellHash ^= t.getEffectiveValue().hashCode();
                    h = mix64(h ^ cellHash);
                }
            }
        }

        String[] rackKeys = new String[myRack.size()];
        for (int i = 0; i < myRack.size(); i++) {
            Tile t = myRack.get(i);
            rackKeys[i] = tileKey(t) + "#" + t.getScore();
        }
        Arrays.sort(rackKeys);
        for (String rk : rackKeys) {
            h = mix64(h ^ rk.hashCode());
        }
        return h;
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static int sumRackScore(List<Tile> rack) {
        int sum = 0;
        if (rack != null) {
            for (Tile t : rack) sum += t.getScore();
        }
        return sum;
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

    public static List<Tile> buildUnseenPool(Board board, List<Tile> myRack) {
        Map<String, Integer> seen = new HashMap<>(64);
        if (board != null) {
            for (int r = 0; r < 15; r++) {
                for (int c = 0; c < 15; c++) {
                    Tile t = board.getTileAt(r, c);
                    if (t != null) {
                        seen.merge(tileKey(t), 1, Integer::sum);
                    }
                }
            }
        }
        if (myRack != null) {
            for (Tile t : myRack) {
                seen.merge(tileKey(t), 1, Integer::sum);
            }
        }

        List<Tile> unseen = new ArrayList<>(100);
        for (Tile sample : STANDARD_TILE_POOL) {
            String key = tileKey(sample);
            int cnt = seen.getOrDefault(key, 0);
            if (cnt > 0) {
                seen.put(key, cnt - 1);
            } else {
                unseen.add(new Tile(sample.getType(), sample.getFaceValue(), sample.getScore()));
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
