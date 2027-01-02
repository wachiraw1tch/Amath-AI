package com.wachirawit.amath.ai;

import com.wachirawit.amath.engine.EquationValidator;
import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.CellType;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.util.*;

/**
 * 2-Ply Monte Carlo Simmer for Taipan 2.0 (opening/midgame when tilesInBag > 0).
 *
 * High-throughput CRN architecture:
 * 1. Shared-Rack Fast Opponent Reply Engine: precomputes the sampled opponent rack's
 *    expression/equation table and base-board top replies ONCE per CRN rollout (instead of
 *    cloning the board and invoking full MoveGeneratorV2 K times per rollout), then scans
 *    only the dirty zone / newly opened 3E & 2E lanes per PLAY candidate in-place.
 *    Achieves 24-32 CRN rollouts within ~100-280 ms.
 * 2. Selective Simming + Competitive EXCHANGE: skips clear dominators (gap >= 4.0%),
 *    except when tilesInBag >= 8 and the best PLAY has low score/equity (< 20 pts or < 14 eq)
 *    with a smart EXCHANGE available — forcing head-to-head 2-ply CRN comparison of top PLAY
 *    vs top 1-2 smart EXCHANGE candidates.
 * 3. Prior-Anchored Bayesian Shrinkage: finalScore = (R * eff2PlyWP + PRIOR * onePlyWP) / (R + PRIOR).
 *
 * Never mutates the caller's live Board, live Rack, or MoveCandidate objects.
 */
public class MonteCarloSimmer {

    public static final int DEFAULT_TOP_K = 4;
    public static final int DEFAULT_NUM_ROLLOUTS = 40;
    public static final long DEFAULT_TIME_BUDGET_MS = 280L;
    public static final double DOMINANCE_SKIP_GAP = 0.04;
    public static final double CANDIDATE_FUNNEL_GAP = 0.035;
    public static final double EXCHANGE_INCLUDE_WIN_PROB_GAP = CANDIDATE_FUNNEL_GAP;
    public static final double DEFAULT_PRIOR_WEIGHT = 4.0;
    public static final double DEFAULT_CVAR_TAIL_FRACTION = 0.25;

    private static final int LOW_PLAY_RAW_THRESHOLD = 16;
    private static final double LOW_PLAY_EQUITY_THRESHOLD = 10.0;
    private static final int COMPETITIVE_EXCHANGE_MIN_BAG = 8;

    private static final int AVG_OPP_TURN_PTS = 32;
    private static final double SELF_VIEW_WEIGHT = 0.65;
    private static final double OPP_VIEW_WEIGHT = 0.35;
    private static final int[] ZERO_EXPOSED = {0, 0};
    private static final long DEFAULT_OPP_GEN_BUDGET_MS = 15L;
    private static final long HARD_CEILING_EXTRA_MS = 60L;
    private static final int[][] CARDINAL_DIRS = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};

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
    private final double priorWeight;
    private final double defaultCvarWeight;
    private final double cvarTailFraction;
    private final boolean enableThirdPly;

    public MonteCarloSimmer(MoveGeneratorV2 generator, WinProbEvaluator winProbEvaluator) {
        this(generator, winProbEvaluator, DEFAULT_TOP_K, DEFAULT_NUM_ROLLOUTS,
                DEFAULT_TIME_BUDGET_MS, DEFAULT_OPP_GEN_BUDGET_MS, DEFAULT_PRIOR_WEIGHT,
                0.0, DEFAULT_CVAR_TAIL_FRACTION, false);
    }

    public MonteCarloSimmer(MoveGeneratorV2 generator, WinProbEvaluator winProbEvaluator,
                            int topK, int maxRollouts, long defaultTimeBudgetMs) {
        this(generator, winProbEvaluator, topK, maxRollouts,
                defaultTimeBudgetMs, DEFAULT_OPP_GEN_BUDGET_MS, DEFAULT_PRIOR_WEIGHT,
                0.0, DEFAULT_CVAR_TAIL_FRACTION, false);
    }

    public MonteCarloSimmer(MoveGeneratorV2 generator, WinProbEvaluator winProbEvaluator,
                            int topK, int maxRollouts, long defaultTimeBudgetMs, long oppGenBudgetMs) {
        this(generator, winProbEvaluator, topK, maxRollouts,
                defaultTimeBudgetMs, oppGenBudgetMs, DEFAULT_PRIOR_WEIGHT,
                0.0, DEFAULT_CVAR_TAIL_FRACTION, false);
    }

    public MonteCarloSimmer(MoveGeneratorV2 generator, WinProbEvaluator winProbEvaluator,
                            int topK, int maxRollouts, long defaultTimeBudgetMs,
                            long oppGenBudgetMs, double priorWeight) {
        this(generator, winProbEvaluator, topK, maxRollouts,
                defaultTimeBudgetMs, oppGenBudgetMs, priorWeight,
                0.0, DEFAULT_CVAR_TAIL_FRACTION, false);
    }

    public MonteCarloSimmer(MoveGeneratorV2 generator, WinProbEvaluator winProbEvaluator,
                            int topK, int maxRollouts, long defaultTimeBudgetMs,
                            long oppGenBudgetMs, double priorWeight,
                            double defaultCvarWeight, double cvarTailFraction) {
        this(generator, winProbEvaluator, topK, maxRollouts,
                defaultTimeBudgetMs, oppGenBudgetMs, priorWeight,
                defaultCvarWeight, cvarTailFraction, false);
    }

    public MonteCarloSimmer(MoveGeneratorV2 generator, WinProbEvaluator winProbEvaluator,
                            int topK, int maxRollouts, long defaultTimeBudgetMs,
                            long oppGenBudgetMs, double priorWeight,
                            double defaultCvarWeight, double cvarTailFraction,
                            boolean enableThirdPly) {
        this.generator = (generator != null) ? generator : new MoveGeneratorV2();
        this.winProbEvaluator = winProbEvaluator;
        this.topK = Math.max(1, topK);
        this.maxRollouts = Math.max(1, maxRollouts);
        this.defaultTimeBudgetMs = Math.max(30L, defaultTimeBudgetMs);
        this.oppGenBudgetMs = Math.max(10L, oppGenBudgetMs);
        this.priorWeight = Math.max(0.0, priorWeight);
        this.defaultCvarWeight = Math.max(0.0, Math.min(1.0, defaultCvarWeight));
        this.cvarTailFraction = Math.max(0.05, Math.min(1.0, cvarTailFraction));
        this.enableThirdPly = enableThirdPly;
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

    public Result simulate(List<MoveCandidate> rankedCandidates,
                           Board liveBoard,
                           List<Tile> liveMyRack,
                           int tilesInBag,
                           boolean actorIsFirst,
                           int turnNum,
                           int myScore,
                           int oppScore,
                           long timeBudgetMs) {
        return simulate(rankedCandidates, liveBoard, liveMyRack, tilesInBag,
                actorIsFirst, turnNum, myScore, oppScore, timeBudgetMs,
                defaultCvarWeight, null);
    }

    /**
     * Policy-aware overload supporting downside-aware CVaR-25% scoring (when cvarWeight > 0)
     * and optional pre-computed candidate prior WinProbs (keyed by candidate identity, leaving
     * MoveCandidate.winProb untouched).
     */
    public Result simulate(List<MoveCandidate> rankedCandidates,
                           Board liveBoard,
                           List<Tile> liveMyRack,
                           int tilesInBag,
                           boolean actorIsFirst,
                           int turnNum,
                           int myScore,
                           int oppScore,
                           long timeBudgetMs,
                           double cvarWeight,
                           Map<MoveCandidate, Double> priorOverrides) {
        return simulate(rankedCandidates, liveBoard, liveMyRack, tilesInBag,
                actorIsFirst, turnNum, myScore, oppScore, timeBudgetMs,
                cvarWeight, priorOverrides, priorOverrides == null);
    }

    /**
     * Full policy-aware overload with explicit competitiveExchange toggle so Taipan 2.0
     * can supply hybrid priors while still enforcing head-to-head EXCHANGE simming on weak plays.
     */
    public Result simulate(List<MoveCandidate> rankedCandidates,
                           Board liveBoard,
                           List<Tile> liveMyRack,
                           int tilesInBag,
                           boolean actorIsFirst,
                           int turnNum,
                           int myScore,
                           int oppScore,
                           long timeBudgetMs,
                           double cvarWeight,
                           Map<MoveCandidate, Double> priorOverrides,
                           boolean allowCompetitiveExchange) {
        long startNs = System.nanoTime();
        long budgetMs = Math.max(30L, timeBudgetMs);
        double clampedCvarWeight = Math.max(0.0, Math.min(1.0, cvarWeight));

        List<MoveCandidate> legal = filterLegalCandidates(rankedCandidates, tilesInBag);
        if (legal.isEmpty()) {
            double elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0;
            return new Result(null, 0.0, 0.0, 0, 0, elapsedMs, true, Collections.emptyList());
        }

        MoveCandidate top1 = legal.get(0);
        double top1RawPrior = lookupPrior(top1, priorOverrides);
        double top1Wp = safePriorWinProb(top1, top1RawPrior, myScore, oppScore);
        if (legal.size() == 1 || liveBoard == null || liveMyRack == null || tilesInBag <= 0) {
            return fastSkipResult(top1, top1Wp, startNs);
        }

        // Check whether this is a low-value PLAY situation where smart EXCHANGE must compete head-to-head
        boolean forceCompetitiveExchange = allowCompetitiveExchange
                && shouldForceCompetitiveExchange(legal, tilesInBag);

        // Selective Simming fast-path (skipped when competitive exchange is forced)
        MoveCandidate top2 = legal.get(1);
        double top2RawPrior = lookupPrior(top2, priorOverrides);
        if (!forceCompetitiveExchange
                && top1RawPrior >= 0.0 && top2RawPrior >= 0.0
                && (top1RawPrior - top2RawPrior) >= DOMINANCE_SKIP_GAP) {
            return fastSkipResult(top1, top1Wp, startNs);
        }

        // Candidate funnel (K <= topK, ensuring top 1-2 smart EXCHANGEs when best play is weak)
        List<MoveCandidate> shortlist = buildShortlist(legal, tilesInBag, topK, priorOverrides, forceCompetitiveExchange);
        if (shortlist.size() <= 1) {
            return fastSkipResult(top1, top1Wp, startNs);
        }

        // Deep-copy board ONCE and compute exact unseen pool (live objects are never touched afterwards)
        Board workBoard = deepCloneBoard(liveBoard);
        List<Tile> unseenPool = buildUnseenPool(workBoard, liveMyRack);
        if (unseenPool.isEmpty()) {
            return fastSkipResult(top1, top1Wp, startNs);
        }

        int k = shortlist.size();
        double[] onePlyWps = new double[k];
        int[] usedBlanksArr = new int[k];
        double[] preservePenaltyArr = new double[k];
        Tile[][] prebuiltPlacedTiles = new Tile[k][];
        int[][] boardSummaryAfterCand = new int[k][];
        int[][] candExposed = new int[k][];
        boolean[][] candCellMask = new boolean[k][];
        List<FastOppReplyEngine.DirtyZone> dirtyZones = new ArrayList<>(k);

        int[] baseBoardSummary = FeatureExtractor.scanBoardSummary(workBoard);

        for (int i = 0; i < k; i++) {
            MoveCandidate c = shortlist.get(i);
            onePlyWps[i] = safePriorWinProb(c, lookupPrior(c, priorOverrides), myScore, oppScore);
            usedBlanksArr[i] = FeatureExtractor.countUsedBlanks(c.placements);

            if (c.actionType == MoveCandidate.ACTION_PLAY && !c.placements.isEmpty()) {
                int n = c.placements.size();
                Tile[] placed = new Tile[n];
                boolean[] mask = new boolean[225];
                for (int j = 0; j < n; j++) {
                    PlacementRecord p = c.placements.get(j);
                    Tile cloned = new Tile(p.tile.getType(), p.tile.getFaceValue(), p.tile.getScore());
                    cloned.setChosenValue(c.chosenValues.get(j));
                    placed[j] = cloned;
                    mask[p.row * 15 + p.col] = true;
                }
                prebuiltPlacedTiles[i] = placed;
                candCellMask[i] = mask;

                applyPrebuiltPlay(workBoard, c, placed);
                try {
                    boardSummaryAfterCand[i] = FeatureExtractor.scanBoardSummary(workBoard);
                    candExposed[i] = FeatureExtractor.countExposedMultipliers(workBoard, c.placements);
                    dirtyZones.add(FastOppReplyEngine.buildDirtyZone(workBoard, c));
                } finally {
                    undoCandidatePlay(workBoard, c);
                }
                preservePenaltyArr[i] = computeResourceWastePenalty(c, usedBlanksArr[i], tilesInBag);
            } else {
                prebuiltPlacedTiles[i] = null;
                candCellMask[i] = null;
                boardSummaryAfterCand[i] = baseBoardSummary;
                candExposed[i] = ZERO_EXPOSED;
                dirtyZones.add(null);
                preservePenaltyArr[i] = 0.0;
            }
        }

        // Pre-scan base board anchors & existing equation lines ONCE before the rollout loop
        FastOppReplyEngine.BaseBoardIndex baseBoardIndex = FastOppReplyEngine.indexBaseBoard(workBoard);

        long softDeadlineNs = startNs + budgetMs * 1_000_000L;
        long hardDeadlineNs = startNs + (budgetMs + HARD_CEILING_EXTRA_MS) * 1_000_000L;

        // Deterministic CRN seed per position for reproducible rollouts
        long turnSeed = computeTurnSeed(workBoard, liveMyRack, tilesInBag, actorIsFirst, turnNum, myScore, oppScore);
        SplittableRandom rng = new SplittableRandom(turnSeed);

        int poolSize = unseenPool.size();
        int oppRackSize = Math.min(8, poolSize);
        Tile[] poolArr = unseenPool.toArray(new Tile[poolSize]);
        Tile[] sampledOppTiles = new Tile[oppRackSize];

        double[] wpSum = new double[k];
        double[] rolloutScratch = new double[k];
        double[][] rolloutHistory = (clampedCvarWeight > 0.0) ? new double[k][maxRollouts] : null;
        int completedRollouts = 0;

        for (int s = 0; s < maxRollouts; s++) {
            long nowNs = System.nanoTime();
            if (completedRollouts > 0) {
                long elapsedNs = nowNs - startNs;
                long avgRolloutNs = elapsedNs / completedRollouts;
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

            for (int i = 0; i < oppRackSize; i++) {
                sampledOppTiles[i] = poolArr[i];
            }

            // Build opponent rack expressions ONCE and find Top-6 base-board opponent replies ONCE
            FastOppReplyEngine.OppRackCache rackCache = FastOppReplyEngine.buildRackCache(sampledOppTiles, oppRackSize);
            List<FastOppReplyEngine.FastReply> baseTopReplies = FastOppReplyEngine.findBaseReplies(
                    workBoard, baseBoardIndex, rackCache
            );
            FastOppReplyEngine.FastReply bestBaseReply = baseTopReplies.isEmpty()
                    ? FastOppReplyEngine.PASS_REPLY
                    : baseTopReplies.get(0);

            boolean rolloutAborted = false;

            for (int i = 0; i < k; i++) {
                if (System.nanoTime() >= hardDeadlineNs) {
                    rolloutAborted = true;
                    break;
                }

                MoveCandidate cand = shortlist.get(i);
                int bagAfterUs = FeatureExtractor.computeTilesInBagAfter(cand.actionType, tilesInBag, cand.getTilesUsed());
                int myScoreAfter = myScore + cand.rawScore;

                if (cand.actionType == MoveCandidate.ACTION_PLAY && prebuiltPlacedTiles[i] != null) {
                    applyPrebuiltPlay(workBoard, cand, prebuiltPlacedTiles[i]);
                    try {
                        FastOppReplyEngine.FastReply oppReply = FastOppReplyEngine.findReplyAfterPlay(
                                workBoard, rackCache, baseTopReplies, candCellMask[i], dirtyZones.get(i)
                        );
                        rolloutScratch[i] = evaluateTwoPlyWinProbFast(
                                cand, usedBlanksArr[i], preservePenaltyArr[i], candExposed[i],
                                oppReply, sampledOppTiles, oppRackSize,
                                workBoard, boardSummaryAfterCand[i], poolArr, oppRackSize, poolSize,
                                tilesInBag, bagAfterUs, actorIsFirst, turnNum, myScoreAfter, oppScore
                        );
                    } finally {
                        undoCandidatePlay(workBoard, cand);
                    }
                } else {
                    // EXCHANGE or PASS leaves workBoard unchanged -> O(1) reuse of bestBaseReply
                    rolloutScratch[i] = evaluateTwoPlyWinProbFast(
                            cand, 0, 0.0, ZERO_EXPOSED,
                            bestBaseReply, sampledOppTiles, oppRackSize,
                            workBoard, baseBoardSummary, poolArr, oppRackSize, poolSize,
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
                if (rolloutHistory != null) {
                    rolloutHistory[i][completedRollouts] = rolloutScratch[i];
                }
            }
            completedRollouts++;

            if (System.nanoTime() >= softDeadlineNs) {
                break;
            }
        }

        double elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0;

        if (completedRollouts == 0) {
            MoveCandidate fallback = shortlist.get(0);
            List<CandidateStat> stats = new ArrayList<>(k);
            for (int i = 0; i < k; i++) {
                stats.add(new CandidateStat(shortlist.get(i), onePlyWps[i], onePlyWps[i], 0));
            }
            return new Result(fallback, onePlyWps[0], onePlyWps[0], k, 0, elapsedMs, true, stats);
        }

        // Prior-Anchored Bayesian Shrinkage
        double[] finalScores = new double[k];
        MoveCandidate bestNonBlankPlay = null;
        double bestNonBlankPlayScore = -1.0;

        for (int i = 0; i < k; i++) {
            double avg2PlyWp = wpSum[i] / completedRollouts;
            double effective2PlyWp = avg2PlyWp;
            if (rolloutHistory != null && clampedCvarWeight > 0.0) {
                double cvarWp = computeLowerTailMean(rolloutHistory[i], completedRollouts, cvarTailFraction);
                effective2PlyWp = (1.0 - clampedCvarWeight) * avg2PlyWp + clampedCvarWeight * cvarWp;
            }
            finalScores[i] = (completedRollouts * effective2PlyWp + priorWeight * onePlyWps[i])
                    / (completedRollouts + priorWeight);

            MoveCandidate c = shortlist.get(i);
            if (c.actionType == MoveCandidate.ACTION_PLAY && usedBlanksArr[i] == 0) {
                if (bestNonBlankPlay == null
                        || c.heuristicEquity > bestNonBlankPlay.heuristicEquity
                        || (c.heuristicEquity == bestNonBlankPlay.heuristicEquity && c.rawScore > bestNonBlankPlay.rawScore)) {
                    bestNonBlankPlay = c;
                    bestNonBlankPlayScore = finalScores[i];
                }
            }
        }

        // Guard matching MoveEvaluatorV2 so inferior EXCHANGE never outranks a strong (>= 20 pts) PLAY
        if (bestNonBlankPlay != null && bestNonBlankPlay.rawScore >= 20 && bestNonBlankPlayScore >= 0.0) {
            for (int i = 0; i < k; i++) {
                MoveCandidate c = shortlist.get(i);
                if (c.actionType == MoveCandidate.ACTION_EXCHANGE
                        && (bestNonBlankPlay.heuristicEquity - c.heuristicEquity) >= 8.0
                        && finalScores[i] >= bestNonBlankPlayScore) {
                    finalScores[i] = Math.max(0.0, bestNonBlankPlayScore - 0.015);
                }
            }
        }

        List<CandidateStat> stats = new ArrayList<>(k);
        int bestIdx = 0;
        double bestScore = -1.0;

        for (int i = 0; i < k; i++) {
            double score = finalScores[i];
            stats.add(new CandidateStat(shortlist.get(i), onePlyWps[i], score, completedRollouts));

            if (i == 0 || isBetterCandidate(shortlist.get(i), score, onePlyWps[i],
                    shortlist.get(bestIdx), bestScore, onePlyWps[bestIdx])) {
                bestIdx = i;
                bestScore = score;
            }
        }

        return new Result(
                shortlist.get(bestIdx),
                onePlyWps[bestIdx],
                bestScore,
                k,
                completedRollouts,
                elapsedMs,
                false,
                stats
        );
    }

    private static boolean shouldForceCompetitiveExchange(List<MoveCandidate> legal, int tilesInBag) {
        if (tilesInBag < COMPETITIVE_EXCHANGE_MIN_BAG) return false;
        boolean hasExchange = false;
        MoveCandidate bestPlay = null;
        for (MoveCandidate c : legal) {
            if (c.actionType == MoveCandidate.ACTION_EXCHANGE) {
                hasExchange = true;
            } else if (c.actionType == MoveCandidate.ACTION_PLAY && bestPlay == null) {
                bestPlay = c;
            }
        }
        if (!hasExchange) return false;
        if (bestPlay == null) return true;
        return bestPlay.rawScore < LOW_PLAY_RAW_THRESHOLD || bestPlay.heuristicEquity < LOW_PLAY_EQUITY_THRESHOLD;
    }

    private static double computeResourceWastePenalty(MoveCandidate cand, int usedBlanks, int tilesInBag) {
        if (cand == null || cand.actionType != MoveCandidate.ACTION_PLAY || tilesInBag < 5) {
            return 0.0;
        }
        if (cand.isBingo() || cand.leaveRack.isEmpty()) {
            return 0.0;
        }
        int raw = cand.rawScore;
        int usedEquals = MoveEvaluatorV2.countUsedEquals(cand.placements);
        int leaveEq = 0;
        for (Tile t : cand.leaveRack) {
            if (t.getType() == Tile.Type.EQUALS || "=".equals(t.getFaceValue())) {
                leaveEq++;
            }
        }
        double penalty = 0.0;
        if (usedEquals > 0) {
            if (leaveEq == 0 && raw < 18) {
                penalty += 0.022 * ((18.0 - raw) / 18.0);
            } else if (raw < 12) {
                penalty += 0.008 * ((12.0 - raw) / 12.0);
            }
        }
        if (usedBlanks > 0 && raw < 22) {
            penalty += usedBlanks * 0.018 * ((22.0 - raw) / 22.0);
        }
        return penalty;
    }

    private static Result fastSkipResult(MoveCandidate top1, double top1Wp, long startNs) {
        double elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0;
        List<CandidateStat> st = Collections.singletonList(new CandidateStat(top1, top1Wp, top1Wp, 0));
        return new Result(top1, top1Wp, top1Wp, 1, 0, elapsedMs, true, st);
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

    private static List<MoveCandidate> filterLegalCandidates(List<MoveCandidate> ranked, int tilesInBag) {
        if (ranked == null || ranked.isEmpty()) {
            return Collections.emptyList();
        }

        MoveCandidate bestNonBlankPlay = null;
        for (MoveCandidate c : ranked) {
            if (c == null || c.actionType != MoveCandidate.ACTION_PLAY || c.placements.isEmpty()) {
                continue;
            }
            if (FeatureExtractor.countUsedBlanks(c.placements) == 0) {
                if (bestNonBlankPlay == null
                        || c.heuristicEquity > bestNonBlankPlay.heuristicEquity
                        || (c.heuristicEquity == bestNonBlankPlay.heuristicEquity && c.rawScore > bestNonBlankPlay.rawScore)) {
                    bestNonBlankPlay = c;
                }
            }
        }

        List<MoveCandidate> legal = new ArrayList<>(ranked.size());
        for (MoveCandidate c : ranked) {
            if (c == null) continue;
            if (c.actionType == MoveCandidate.ACTION_EXCHANGE) {
                if (tilesInBag < 5 || c.swappedIndices.isEmpty()) {
                    continue;
                }
                if (bestNonBlankPlay != null
                        && bestNonBlankPlay.rawScore >= 20
                        && (bestNonBlankPlay.heuristicEquity - c.heuristicEquity) >= 8.0) {
                    continue;
                }
            }
            legal.add(c);
        }
        return legal;
    }

    /**
     * Tight funnel: keeps at most K (default 4) legal candidates within 3.5% WinProb of #1.
     * When forceCompetitiveExchange is true (bag >= 8 and weak best PLAY), guarantees up to
     * top 2 smart EXCHANGE candidates compete head-to-head against top PLAY candidates.
     */
    private static List<MoveCandidate> buildShortlist(List<MoveCandidate> legal, int tilesInBag, int k,
                                                      Map<MoveCandidate, Double> priorOverrides,
                                                      boolean forceCompetitiveExchange) {
        if (legal.isEmpty()) {
            return Collections.emptyList();
        }

        MoveCandidate top1 = legal.get(0);
        double top1Prior = lookupPrior(top1, priorOverrides);
        boolean hasWp = (top1Prior >= 0.0);

        List<MoveCandidate> shortlist = new ArrayList<>(Math.min(k, legal.size()));

        if (forceCompetitiveExchange && k >= 2) {
            // Collect top 2 PLAYs and top 2 smart EXCHANGEs for balanced head-to-head CRN comparison
            List<MoveCandidate> topPlays = new ArrayList<>(k);
            List<MoveCandidate> topExchanges = new ArrayList<>(2);
            for (MoveCandidate c : legal) {
                if (c.actionType == MoveCandidate.ACTION_PLAY && topPlays.size() < k) {
                    topPlays.add(c);
                } else if (c.actionType == MoveCandidate.ACTION_EXCHANGE && topExchanges.size() < 2) {
                    topExchanges.add(c);
                }
            }
            int exTarget = Math.min(topExchanges.size(), (k >= 4) ? 2 : 1);
            int playTarget = Math.min(topPlays.size(), k - exTarget);

            // Preserve top1 first, then fill up to playTarget plays + exTarget exchanges
            shortlist.add(top1);
            int playsAdded = (top1.actionType == MoveCandidate.ACTION_PLAY) ? 1 : 0;
            int exAdded = (top1.actionType == MoveCandidate.ACTION_EXCHANGE) ? 1 : 0;

            for (MoveCandidate p : topPlays) {
                if (playsAdded >= playTarget || shortlist.size() >= k) break;
                if (!shortlist.contains(p)) {
                    shortlist.add(p);
                    playsAdded++;
                }
            }
            for (MoveCandidate ex : topExchanges) {
                if (exAdded >= exTarget || shortlist.size() >= k) break;
                if (!shortlist.contains(ex)) {
                    shortlist.add(ex);
                    exAdded++;
                }
            }
            for (MoveCandidate p : topPlays) {
                if (shortlist.size() >= k) break;
                if (!shortlist.contains(p)) shortlist.add(p);
            }
            return shortlist;
        }

        shortlist.add(top1);
        boolean hasExchange = (top1.actionType == MoveCandidate.ACTION_EXCHANGE);

        for (int i = 1; i < legal.size() && shortlist.size() < k; i++) {
            MoveCandidate c = legal.get(i);
            double cPrior = lookupPrior(c, priorOverrides);
            if (hasWp && (cPrior < 0.0 || (top1Prior - cPrior) > CANDIDATE_FUNNEL_GAP)) {
                continue;
            }
            shortlist.add(c);
            if (c.actionType == MoveCandidate.ACTION_EXCHANGE) {
                hasExchange = true;
            }
        }

        // Ensure top guard-passing EXCHANGE within 3.5% of #1 is included
        if (!hasExchange && tilesInBag >= 5) {
            MoveCandidate bestExchange = null;
            for (int i = 1; i < legal.size(); i++) {
                MoveCandidate c = legal.get(i);
                if (c.actionType == MoveCandidate.ACTION_EXCHANGE) {
                    double cPrior = lookupPrior(c, priorOverrides);
                    if (!hasWp || (cPrior >= 0.0 && (top1Prior - cPrior) <= EXCHANGE_INCLUDE_WIN_PROB_GAP)) {
                        bestExchange = c;
                    }
                    break;
                }
            }
            if (bestExchange != null) {
                if (shortlist.size() < k) {
                    shortlist.add(bestExchange);
                } else if (k >= 2) {
                    shortlist.set(k - 1, bestExchange);
                }
            }
        }

        return shortlist;
    }

    private static double lookupPrior(MoveCandidate c, Map<MoveCandidate, Double> priorOverrides) {
        if (priorOverrides != null) {
            Double ov = priorOverrides.get(c);
            if (ov != null) return ov;
        }
        return c.winProb;
    }

    private static double computeLowerTailMean(double[] values, int count, double tailFraction) {
        if (count <= 0) return 0.0;
        double[] sorted = Arrays.copyOf(values, count);
        Arrays.sort(sorted);
        int tailCount = Math.max(1, (int) Math.ceil(count * tailFraction));
        double sum = 0.0;
        for (int i = 0; i < tailCount; i++) {
            sum += sorted[i];
        }
        return sum / tailCount;
    }

    /**
     * Evaluates our 2-ply Win Probability after candidate `cand` and fast opponent reply `oppReply`.
     * Uses precomputed board summaries when opponent passes, and avoids allocating Board copies.
     */
    private double evaluateTwoPlyWinProbFast(MoveCandidate cand,
                                             int myUsedBlanks,
                                             double myResourceWastePenalty,
                                             int[] myCandExposed,
                                             FastOppReplyEngine.FastReply oppReply,
                                             Tile[] sampledOppTiles,
                                             int oppRackSize,
                                             Board boardAfterUs,
                                             int[] summaryAfterUs,
                                             Tile[] poolArr,
                                             int oppCountInPool,
                                             int poolSize,
                                             int bagBeforeUs,
                                             int bagAfterUs,
                                             boolean actorIsFirst,
                                             int turnNum,
                                             int myScoreAfter,
                                             int oppScoreBefore) {
        int oppScoreAfter = oppScoreBefore + oppReply.rawScore;
        int oppAction = (oppReply.tilesUsed > 0) ? MoveCandidate.ACTION_PLAY : MoveCandidate.ACTION_PASS;
        int bagAfterOpp = FeatureExtractor.computeTilesInBagAfter(oppAction, bagAfterUs, oppReply.tilesUsed);

        // Exact terminal check if bag emptied on our move and opponent immediately racked out
        if (bagAfterUs == 0 && oppReply.tilesUsed > 0 && oppReply.tilesUsed >= oppRackSize) {
            List<Tile> myRackAfterDraw = buildPostDrawRack(cand, poolArr, oppCountInPool, poolSize, bagBeforeUs);
            int myFinal = myScoreAfter - 2 * sumRackScore(myRackAfterDraw);
            if (myFinal > oppScoreAfter) return 1.0;
            if (myFinal < oppScoreAfter) return 0.0;
            return 0.5;
        }

        int[] boardAfterOppSummary;
        int[] oppExposed;
        int myThirdPlyRaw = 0;
        double myThirdPlyLeave = 0.0;
        boolean hasThirdPly = false;
        List<Tile> myNextRack = null;

        if (enableThirdPly) {
            myNextRack = buildPostDrawRack(cand, poolArr, oppCountInPool, poolSize, bagBeforeUs);
        }

        if (oppReply.tilesUsed > 0) {
            oppReply.apply(boardAfterUs);
            try {
                boardAfterOppSummary = FeatureExtractor.scanBoardSummary(boardAfterUs);
                oppExposed = oppReply.countExposed(boardAfterUs);
                if (enableThirdPly && myNextRack != null && !myNextRack.isEmpty()) {
                    Tile[] nextArr = myNextRack.toArray(new Tile[0]);
                    FastOppReplyEngine.FastReply myRep3 = FastOppReplyEngine.findBestQuickReply(
                            boardAfterUs, nextArr, nextArr.length
                    );
                    myThirdPlyRaw = myRep3.rawScore;
                    if (myRep3.tilesUsed > 0) {
                        myThirdPlyLeave = evalPartialLeaveStrength(
                                myRep3.buildLeaveRack(nextArr, nextArr.length),
                                Math.max(0, bagAfterOpp - myRep3.tilesUsed)
                        );
                        // Exact rack-out bonus if bag is empty and our 3rd ply empties our rack
                        if (bagAfterOpp == 0 && myRep3.tilesUsed >= nextArr.length) {
                            List<Tile> oppRem = oppReply.buildLeaveRack(sampledOppTiles, oppRackSize);
                            myThirdPlyRaw += 2 * sumRackScore(oppRem);
                        }
                    } else {
                        myThirdPlyLeave = evalPartialLeaveStrength(myNextRack, bagAfterOpp) - 4.0;
                    }
                    hasThirdPly = true;
                }
            } finally {
                oppReply.undo(boardAfterUs);
            }
        } else {
            boardAfterOppSummary = summaryAfterUs;
            oppExposed = ZERO_EXPOSED;
            if (enableThirdPly && myNextRack != null && !myNextRack.isEmpty()) {
                Tile[] nextArr = myNextRack.toArray(new Tile[0]);
                FastOppReplyEngine.FastReply myRep3 = FastOppReplyEngine.findBestQuickReply(
                        boardAfterUs, nextArr, nextArr.length
                );
                myThirdPlyRaw = myRep3.rawScore;
                if (myRep3.tilesUsed > 0) {
                    myThirdPlyLeave = evalPartialLeaveStrength(
                            myRep3.buildLeaveRack(nextArr, nextArr.length),
                            Math.max(0, bagAfterOpp - myRep3.tilesUsed)
                    );
                    if (bagAfterOpp == 0 && myRep3.tilesUsed >= nextArr.length) {
                        myThirdPlyRaw += 2 * sumRackScore(Arrays.asList(sampledOppTiles));
                    }
                } else {
                    myThirdPlyLeave = evalPartialLeaveStrength(myNextRack, bagAfterOpp) - 4.0;
                }
                hasThirdPly = true;
            }
        }

        int netScoreDiff2Ply = myScoreAfter - oppScoreAfter;
        if (winProbEvaluator == null) {
            return sigmoidFallback(netScoreDiff2Ply);
        }

        // 1. Opponent's perspective right after opponent's reply
        List<Tile> oppLeave = oppReply.buildLeaveRack(sampledOppTiles, oppRackSize);
        int oppEvalAction = (oppAction == MoveCandidate.ACTION_PASS && bagAfterUs >= 5)
                ? MoveCandidate.ACTION_EXCHANGE
                : oppAction;
        int oppEvalTilesUsed = (oppEvalAction == MoveCandidate.ACTION_EXCHANGE) ? 4 : oppReply.tilesUsed;
        double[] oppFeats = FeatureExtractor.buildFeaturesFast(
                !actorIsFirst,
                turnNum + 1,
                bagAfterOpp,
                oppScoreAfter - myScoreAfter,
                oppEvalAction,
                oppReply.rawScore,
                oppEvalTilesUsed,
                oppReply.usedBlanks,
                oppLeave,
                boardAfterOppSummary,
                oppExposed
        );
        double myWpFromOpp = 1.0 - winProbEvaluator.predictWinProb(oppFeats);

        // 2. Our perspective with 2-ply score adjustment
        int calibratedMyScoreDiff = netScoreDiff2Ply + AVG_OPP_TURN_PTS;
        double myWpFromSelf;
        if (cand.actionType == MoveCandidate.ACTION_EXCHANGE) {
            List<Tile> postSwapRack = buildPostDrawRack(cand, poolArr, oppCountInPool, poolSize, bagBeforeUs);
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

        double mlCombined = SELF_VIEW_WEIGHT * myWpFromSelf + OPP_VIEW_WEIGHT * myWpFromOpp;

        // 3. Quackle-style 2-ply / 3-ply CRN expected-sigmoid WinProb:
        //    When enableThirdPly is true (Taipan 2.0), measures actual 3-ply point swing:
        //      cand.rawScore - oppReply.rawScore + myThirdPlyRaw + residualLeaveDiff
        //    putting PLAY and EXCHANGE on an exact, bias-free physical point scale!
        double oppLeaveVal = evalPartialLeaveStrength(oppLeave, bagAfterOpp);
        double myScoreBefore = myScoreAfter - cand.rawScore;
        double smoothWp;

        if (hasThirdPly) {
            // Blend realized 3-ply playability (0.28) with exact V2 static-leave 2-ply anchor (0.72)
            // so Ply-3 catches dead racks & smart exchanges without undervaluing kept BLANKs/Bingo leaves
            double realized3PlyPts = cand.rawScore - oppReply.rawScore + myThirdPlyRaw
                    + 0.55 * myThirdPlyLeave - 0.55 * oppLeaveVal;
            double static2PlyPts = cand.heuristicEquity - oppReply.rawScore - 0.35 * oppLeaveVal;
            double expectedNetPts = 0.28 * realized3PlyPts + 0.72 * static2PlyPts;
            double projectedSpread = (myScoreBefore - oppScoreBefore) + expectedNetPts;
            double phaseScale = 42.0 + 0.60 * Math.max(0, bagAfterOpp);
            smoothWp = 1.0 / (1.0 + Math.exp(-projectedSpread / phaseScale));
        } else {
            double myExpectedNet2Ply = cand.heuristicEquity - oppReply.rawScore - 0.35 * oppLeaveVal;
            if (cand.actionType == MoveCandidate.ACTION_EXCHANGE) {
                myExpectedNet2Ply -= 4.5;
            }
            double projectedSpread2Ply = (myScoreBefore - oppScoreBefore) + myExpectedNet2Ply;
            double phaseScale = 42.0 + 0.62 * Math.max(0, bagAfterOpp);
            smoothWp = 1.0 / (1.0 + Math.exp(-projectedSpread2Ply / phaseScale));
        }

        double combined = (hasThirdPly ? 0.20 : 0.25) * mlCombined + (hasThirdPly ? 0.80 : 0.75) * smoothWp;

        // Carry fractional resource-waste penalty into rollout score
        if (myResourceWastePenalty > 0.0) {
            combined -= myResourceWastePenalty;
        }

        return Math.max(0.001, Math.min(0.999, combined));
    }

    /**
     * Evaluates expected next-turn equity of an 8-tile rack (shared apples-to-apples metric
     * for both PLAY and EXCHANGE after drawing replacement tiles from the CRN bag).
     */
    private static double evalFullRackStrength(List<Tile> rack, int tilesInBag) {
        if (rack == null || rack.isEmpty()) return 0.0;
        double bagScale = Math.min(1.0, Math.max(0.15, tilesInBag / 15.0));
        int blanks = 0, eqs = 0, ops = 0, nums = 0, heavy = 0, primes = 0;
        double score = 0.0;
        Map<String, Integer> dupMap = null;

        for (int i = 0; i < rack.size(); i++) {
            Tile t = rack.get(i);
            String f = t.getFaceValue();
            if (t.getType() == Tile.Type.BLANK || f == null || f.isEmpty()) {
                blanks++;
                score += 15.5;
            } else if (t.getType() == Tile.Type.EQUALS) {
                eqs++;
                score += (eqs == 1) ? 8.0 : ((eqs == 2) ? 1.5 : -3.5);
            } else if (t.getType() == Tile.Type.OPERATOR) {
                ops++;
                if ("+/-".equals(f)) score += 3.5;
                else if ("x/÷".equals(f) || "×/÷".equals(f)) score += 2.5;
                else if ("+".equals(f) || "-".equals(f)) score += 2.0;
                else if ("x".equals(f)) score += 1.0;
                else score -= 1.0;
            } else {
                nums++;
                if (f.length() >= 2) {
                    heavy++;
                    if ("13".equals(f) || "17".equals(f) || "19".equals(f)) {
                        primes++;
                        score -= 4.0;
                    } else {
                        score -= 2.2;
                    }
                } else {
                    char ch = f.charAt(0);
                    if (ch == '1' || ch == '2' || ch == '3' || ch == '4' || ch == '6' || ch == '8') {
                        score += 1.0;
                    } else {
                        score += 0.3;
                    }
                }
            }
            if (t.getType() != Tile.Type.BLANK && f != null && !f.isEmpty()) {
                if (dupMap == null) dupMap = new HashMap<>(12);
                int prev = dupMap.getOrDefault(f, 0);
                if (prev >= 1) {
                    boolean smallDup = ("0".equals(f) || "1".equals(f) || "2".equals(f)) && prev == 1;
                    score -= smallDup ? 0.5 : 2.2;
                }
                dupMap.put(f, prev + 1);
            }
        }

        if (eqs == 0 && blanks == 0) score -= 9.5;
        if (ops == 0 && blanks == 0) score -= 6.5;
        if (ops >= 4) score -= 2.8 * (ops - 3);
        if (nums < 2 && blanks == 0) score -= 7.0;
        if (nums >= 6) score -= 2.8 * (nums - 5);
        if (heavy >= 3) score -= 2.5 * (heavy - 2);
        if (primes >= 2) score -= 2.0;
        return score * bagScale;
    }

    private static double evalPartialLeaveStrength(List<Tile> leave, int tilesInBag) {
        if (leave == null || leave.isEmpty()) return 0.0;
        double bagScale = Math.min(1.0, Math.max(0.15, tilesInBag / 15.0));
        double score = 0.0;
        int eqs = 0;
        for (Tile t : leave) {
            String f = t.getFaceValue();
            if (t.getType() == Tile.Type.BLANK || f == null || f.isEmpty()) score += 14.0;
            else if (t.getType() == Tile.Type.EQUALS) { eqs++; score += (eqs == 1 ? 6.0 : -1.5); }
            else if (t.getType() == Tile.Type.OPERATOR) score += ("+/-".equals(f) ? 2.5 : 1.0);
            else if (f.length() >= 2) score -= 2.5;
            else score += 0.5;
        }
        return score * bagScale;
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

    private double safePriorWinProb(MoveCandidate c, double rawPrior, int myScore, int oppScore) {
        if (rawPrior >= 0.0) {
            return rawPrior;
        }
        return sigmoidFallback((myScore + c.rawScore) - oppScore);
    }

    private static double sigmoidFallback(double scoreDiff) {
        return 1.0 / (1.0 + Math.exp(-scoreDiff / 85.0));
    }

    private static void applyPrebuiltPlay(Board board, MoveCandidate cand, Tile[] placedTiles) {
        for (int i = 0; i < placedTiles.length; i++) {
            PlacementRecord p = cand.placements.get(i);
            board.placeTile(p.row, p.col, placedTiles[i]);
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

    // =========================================================================
    // ULTRA-FAST CRN SHARED-RACK OPPONENT REPLY ENGINE
    // Zero Board.copy(), zero LightGBM per reply, strict local equation validation.
    // =========================================================================
    private static final class FastOppReplyEngine {

        private static final int MAX_EXPR_PER_VALUE = 3;
        private static final int MAX_BASE_REPLIES = 6;
        private static final int MAX_BASE_ANCHORS = 18;
        private static final String[] BLANK_FAST_DIGITS = {"1", "2", "3", "4", "6", "8", "0"};

        static final FastReply PASS_REPLY = new FastReply(0, 0, 0, 0, -100.0, null, null, null);

        static final class FastReply {
            final int rawScore;
            final int tilesUsed;
            final int usedMask;
            final int usedBlanks;
            final double equity;
            final int[] rows;
            final int[] cols;
            final Tile[] tiles;

            FastReply(int rawScore, int tilesUsed, int usedMask, int usedBlanks, double equity,
                      int[] rows, int[] cols, Tile[] tiles) {
                this.rawScore = rawScore;
                this.tilesUsed = tilesUsed;
                this.usedMask = usedMask;
                this.usedBlanks = usedBlanks;
                this.equity = equity;
                this.rows = rows;
                this.cols = cols;
                this.tiles = tiles;
            }

            void apply(Board b) {
                if (rows == null) return;
                for (int i = 0; i < rows.length; i++) {
                    b.placeTile(rows[i], cols[i], tiles[i]);
                }
            }

            void undo(Board b) {
                if (rows == null) return;
                for (int i = 0; i < rows.length; i++) {
                    b.placeTile(rows[i], cols[i], null);
                }
            }

            int[] countExposed(Board b) {
                if (rows == null || rows.length == 0) return ZERO_EXPOSED;
                int e3 = 0, e2 = 0;
                long seenLo = 0L, seenMid = 0L, seenHi = 0L, seenTop = 0L;
                for (int i = 0; i < rows.length; i++) {
                    int r = rows[i], c = cols[i];
                    for (int[] d : CARDINAL_DIRS) {
                        int nr = r + d[0], nc = c + d[1];
                        if (nr < 0 || nr >= 15 || nc < 0 || nc >= 15 || !b.isEmpty(nr, nc)) continue;
                        CellType ct = b.getCellType(nr, nc);
                        if (ct != CellType.TRIPLE_EQUATIONS && ct != CellType.DOUBLE_EQUATIONS) continue;
                        int bit = nr * 15 + nc;
                        boolean already;
                        if (bit < 64) { already = (seenLo & (1L << bit)) != 0; seenLo |= (1L << bit); }
                        else if (bit < 128) { already = (seenMid & (1L << (bit - 64))) != 0; seenMid |= (1L << (bit - 64)); }
                        else if (bit < 192) { already = (seenHi & (1L << (bit - 128))) != 0; seenHi |= (1L << (bit - 128)); }
                        else { already = (seenTop & (1L << (bit - 192))) != 0; seenTop |= (1L << (bit - 192)); }
                        if (!already) {
                            if (ct == CellType.TRIPLE_EQUATIONS) e3++;
                            else e2++;
                        }
                    }
                }
                return (e3 == 0 && e2 == 0) ? ZERO_EXPOSED : new int[]{e3, e2};
            }

            List<Tile> buildLeaveRack(Tile[] fullRack, int rackSize) {
                List<Tile> leave = new ArrayList<>(Math.max(0, rackSize - tilesUsed));
                for (int i = 0; i < rackSize; i++) {
                    if ((usedMask & (1 << i)) == 0) {
                        leave.add(fullRack[i]);
                    }
                }
                return leave;
            }

            boolean collidesWith(boolean[] candMask, Board boardAfterCand) {
                if (rows == null || candMask == null) return false;
                for (int i = 0; i < rows.length; i++) {
                    int idx = rows[i] * 15 + cols[i];
                    if (candMask[idx]) return true;
                    // Also reject if any cardinal neighbor was placed by cand (could invalidate cross-line)
                    int r = rows[i], c = cols[i];
                    if (r > 0 && candMask[(r - 1) * 15 + c]) return true;
                    if (r < 14 && candMask[(r + 1) * 15 + c]) return true;
                    if (c > 0 && candMask[r * 15 + (c - 1)]) return true;
                    if (c < 14 && candMask[r * 15 + (c + 1)]) return true;
                }
                return false;
            }
        }

        static final class Anchor {
            final int r, c;
            final boolean isHoriz;
            final String effVal;
            final int priority;

            Anchor(int r, int c, boolean isHoriz, String effVal, int priority) {
                this.r = r;
                this.c = c;
                this.isHoriz = isHoriz;
                this.effVal = effVal;
                this.priority = priority;
            }
        }

        static final class EqLine {
            final boolean isHoriz;
            final int fixed, start, end;
            final int intValue; // Integer.MIN_VALUE if non-integer

            EqLine(boolean isHoriz, int fixed, int start, int end, int intValue) {
                this.isHoriz = isHoriz;
                this.fixed = fixed;
                this.start = start;
                this.end = end;
                this.intValue = intValue;
            }
        }

        static final class BaseBoardIndex {
            final boolean isEmpty;
            final List<Anchor> anchors;
            final List<EqLine> eqLines;

            BaseBoardIndex(boolean isEmpty, List<Anchor> anchors, List<EqLine> eqLines) {
                this.isEmpty = isEmpty;
                this.anchors = anchors;
                this.eqLines = eqLines;
            }
        }

        static final class DirtyZone {
            final List<Anchor> anchors;
            final List<EqLine> eqLines;

            DirtyZone(List<Anchor> anchors, List<EqLine> eqLines) {
                this.anchors = anchors;
                this.eqLines = eqLines;
            }
        }

        static final class RackExpr {
            final int[] rackIdxs;
            final String[] chosenVals;
            final int mask;
            final int value;
            final int baseScore;

            RackExpr(int[] rackIdxs, String[] chosenVals, int mask, int value, int baseScore) {
                this.rackIdxs = rackIdxs;
                this.chosenVals = chosenVals;
                this.mask = mask;
                this.value = value;
                this.baseScore = baseScore;
            }
        }

        static final class RackEq {
            final int[] rackIdxs;     // -1 means anchor placeholder if any (here pure rack equations)
            final String[] chosenVals;
            final int mask;
            final int baseScore;

            RackEq(int[] rackIdxs, String[] chosenVals, int mask, int baseScore) {
                this.rackIdxs = rackIdxs;
                this.chosenVals = chosenVals;
                this.mask = mask;
                this.baseScore = baseScore;
            }
        }

        static final class OppRackCache {
            final Tile[] tiles;
            final int size;
            final int[] eqIndices;      // indices of '=' or BLANK usable as '='
            final String[] eqChosen;    // "=" for BLANK, null for '='
            final Map<Integer, List<RackExpr>> exprsByVal;
            final List<RackExpr> numExprs;
            final List<RackEq> selfEquations;
            // Unique operator table for fast [board N] op <num> = <expr> hooks on 3E/2E lanes
            final int[] opIdx;
            final char[] opChar;
            final String[] opChosen;
            final int opCount;
            // Fast identity suffix pairs: (+0, -0, x1, ÷1)
            final int[] idOpIdx;
            final String[] idOpChosen;
            final int[] idNumIdx;
            final String[] idNumChosen;
            final int idPairCount;

            OppRackCache(Tile[] tiles, int size, int[] eqIndices, String[] eqChosen,
                         Map<Integer, List<RackExpr>> exprsByVal, List<RackExpr> numExprs,
                         List<RackEq> selfEquations,
                         int[] opIdx, char[] opChar, String[] opChosen, int opCount,
                         int[] idOpIdx, String[] idOpChosen, int[] idNumIdx, String[] idNumChosen, int idPairCount) {
                this.tiles = tiles;
                this.size = size;
                this.eqIndices = eqIndices;
                this.eqChosen = eqChosen;
                this.exprsByVal = exprsByVal;
                this.numExprs = numExprs;
                this.selfEquations = selfEquations;
                this.opIdx = opIdx;
                this.opChar = opChar;
                this.opChosen = opChosen;
                this.opCount = opCount;
                this.idOpIdx = idOpIdx;
                this.idOpChosen = idOpChosen;
                this.idNumIdx = idNumIdx;
                this.idNumChosen = idNumChosen;
                this.idPairCount = idPairCount;
            }
        }

        static BaseBoardIndex indexBaseBoard(Board board) {
            if (board.isEmpty()) {
                return new BaseBoardIndex(true, Collections.emptyList(), Collections.emptyList());
            }
            List<Anchor> anchors = collectAnchors(board, MAX_BASE_ANCHORS);
            List<EqLine> lines = collectEqLines(board);
            return new BaseBoardIndex(false, anchors, lines);
        }

        static DirtyZone buildDirtyZone(Board boardAfterCand, MoveCandidate cand) {
            List<Anchor> anchors = new ArrayList<>(12);
            List<EqLine> lines = new ArrayList<>(4);
            Set<Integer> seenAnchorKeys = new HashSet<>(24);

            // Check orientation of candidate
            boolean sameRow = true;
            int r0 = cand.placements.get(0).row;
            int c0 = cand.placements.get(0).col;
            for (int i = 1; i < cand.placements.size(); i++) {
                if (cand.placements.get(i).row != r0) {
                    sameRow = false;
                    break;
                }
            }

            // 1. Existing equation line formed by candidate itself (for extensions onto 3E/2E!)
            EqLine mainLine = extractEqLineAt(boardAfterCand, r0, c0, sameRow);
            if (mainLine != null) lines.add(mainLine);

            // 2. Perpendicular anchors through every tile placed by candidate
            for (PlacementRecord p : cand.placements) {
                Tile t = boardAfterCand.getTileAt(p.row, p.col);
                if (t == null) continue;
                String eff = t.getEffectiveValue();

                // Perpendicular line through (p.row, p.col)
                boolean perpHoriz = !sameRow;
                if (hasLineSpace(boardAfterCand, p.row, p.col, perpHoriz)) {
                    int key = ((p.row * 15 + p.col) << 1) | (perpHoriz ? 1 : 0);
                    if (seenAnchorKeys.add(key)) {
                        int prio = lineMultiplierPriority(boardAfterCand, p.row, p.col, perpHoriz);
                        anchors.add(new Anchor(p.row, p.col, perpHoriz, eff, prio));
                    }
                }

                // Also check cross-line formed by this placement
                EqLine crossLine = extractEqLineAt(boardAfterCand, p.row, p.col, perpHoriz);
                if (crossLine != null) lines.add(crossLine);

                // Parallel anchors if adjacent to an open 3E or 2E square
                for (int[] d : CARDINAL_DIRS) {
                    int nr = p.row + d[0], nc = p.col + d[1];
                    if (nr < 0 || nr >= 15 || nc < 0 || nc >= 15 || !boardAfterCand.isEmpty(nr, nc)) continue;
                    CellType ct = boardAfterCand.getCellType(nr, nc);
                    if (ct == CellType.TRIPLE_EQUATIONS || ct == CellType.DOUBLE_EQUATIONS) {
                        int key = ((p.row * 15 + p.col) << 1) | (sameRow ? 1 : 0);
                        if (seenAnchorKeys.add(key)) {
                            int bonus = (ct == CellType.TRIPLE_EQUATIONS) ? 120 : 60;
                            anchors.add(new Anchor(p.row, p.col, sameRow, eff, bonus));
                        }
                    }
                }
            }

            anchors.sort((a, b) -> Integer.compare(b.priority, a.priority));
            return new DirtyZone(anchors, lines);
        }

        static OppRackCache buildRackCache(Tile[] tiles, int size) {
            // Collect '=' indices (plus at most 1 BLANK usable as '=')
            int[] eqIdxs = new int[3];
            String[] eqCh = new String[3];
            int eqCount = 0;
            boolean hasRealEq = false;
            int firstBlankIdx = -1;

            for (int i = 0; i < size; i++) {
                Tile t = tiles[i];
                if (t.getType() == Tile.Type.EQUALS) {
                    if (!hasRealEq && eqCount < 3) {
                        eqIdxs[eqCount] = i;
                        eqCh[eqCount] = null;
                        eqCount++;
                        hasRealEq = true;
                    }
                } else if (t.getType() == Tile.Type.BLANK && firstBlankIdx == -1) {
                    firstBlankIdx = i;
                }
            }
            if (firstBlankIdx != -1 && eqCount < 2) {
                eqIdxs[eqCount] = firstBlankIdx;
                eqCh[eqCount] = "=";
                eqCount++;
            }
            eqIdxs = Arrays.copyOf(eqIdxs, eqCount);
            eqCh = Arrays.copyOf(eqCh, eqCount);

            Map<Integer, List<RackExpr>> exprsByVal = new HashMap<>(64);
            List<RackExpr> numExprs = new ArrayList<>(32);

            // 1. Single-tile numbers (deduplicate identical faces to keep table compact)
            Set<String> seenSingleFace = new HashSet<>(16);
            int[] singleDigitIdxs = new int[size];
            int singleDigitCount = 0;

            for (int i = 0; i < size; i++) {
                Tile t = tiles[i];
                if (t.getType() == Tile.Type.NUMBER) {
                    String f = t.getFaceValue();
                    if (f.length() == 1) {
                        singleDigitIdxs[singleDigitCount++] = i;
                    }
                    if (seenSingleFace.add(f)) {
                        int val = Integer.parseInt(f);
                        RackExpr re = new RackExpr(new int[]{i}, new String[]{null}, 1 << i, val, t.getScore());
                        numExprs.add(re);
                        addExpr(exprsByVal, re);
                    }
                } else if (t.getType() == Tile.Type.BLANK && i == firstBlankIdx) {
                    for (String d : BLANK_FAST_DIGITS) {
                        int val = Integer.parseInt(d);
                        RackExpr re = new RackExpr(new int[]{i}, new String[]{d}, 1 << i, val, 0);
                        numExprs.add(re);
                        addExpr(exprsByVal, re);
                    }
                }
            }

            // 2. Two-tile multi-digit numbers (d1d2, d1 != '0')
            Set<Integer> seenTwoDigit = new HashSet<>(24);
            for (int a = 0; a < singleDigitCount; a++) {
                int i = singleDigitIdxs[a];
                int d1 = tiles[i].getFaceValue().charAt(0) - '0';
                if (d1 == 0) continue;
                for (int b = 0; b < singleDigitCount; b++) {
                    if (a == b) continue;
                    int j = singleDigitIdxs[b];
                    int d2 = tiles[j].getFaceValue().charAt(0) - '0';
                    int val = d1 * 10 + d2;
                    if (seenTwoDigit.add(val)) {
                        int sc = tiles[i].getScore() + tiles[j].getScore();
                        RackExpr re = new RackExpr(new int[]{i, j}, new String[]{null, null}, (1 << i) | (1 << j), val, sc);
                        numExprs.add(re);
                        addExpr(exprsByVal, re);
                    }
                }
            }

            // 3. Collect unique operator instances
            int[] opIdx = new int[12];
            char[] opChar = new char[12];
            String[] opCh = new String[12];
            int opCount = 0;
            Set<Character> seenOpChars = new HashSet<>(8);

            for (int i = 0; i < size && opCount < 10; i++) {
                Tile t = tiles[i];
                if (t.getType() == Tile.Type.OPERATOR) {
                    String f = t.getFaceValue();
                    if ("+".equals(f) && seenOpChars.add('+')) {
                        opIdx[opCount] = i; opChar[opCount] = '+'; opCh[opCount] = null; opCount++;
                    } else if ("-".equals(f) && seenOpChars.add('-')) {
                        opIdx[opCount] = i; opChar[opCount] = '-'; opCh[opCount] = null; opCount++;
                    } else if ("x".equals(f) && seenOpChars.add('x')) {
                        opIdx[opCount] = i; opChar[opCount] = 'x'; opCh[opCount] = null; opCount++;
                    } else if ("÷".equals(f) && seenOpChars.add('÷')) {
                        opIdx[opCount] = i; opChar[opCount] = '÷'; opCh[opCount] = null; opCount++;
                    } else if ("+/-".equals(f)) {
                        if (seenOpChars.add('+')) { opIdx[opCount] = i; opChar[opCount] = '+'; opCh[opCount] = "+"; opCount++; }
                        if (seenOpChars.add('-') && opCount < 10) { opIdx[opCount] = i; opChar[opCount] = '-'; opCh[opCount] = "-"; opCount++; }
                    } else if ("x/÷".equals(f)) {
                        if (seenOpChars.add('x')) { opIdx[opCount] = i; opChar[opCount] = 'x'; opCh[opCount] = "x"; opCount++; }
                        if (seenOpChars.add('÷') && opCount < 10) { opIdx[opCount] = i; opChar[opCount] = '÷'; opCh[opCount] = "÷"; opCount++; }
                    }
                }
            }
            if (firstBlankIdx != -1 && opCount < 6) {
                for (char oc : new char[]{'+', '-', 'x'}) {
                    if (seenOpChars.add(oc) && opCount < 10) {
                        opIdx[opCount] = firstBlankIdx;
                        opChar[opCount] = oc;
                        opCh[opCount] = String.valueOf(oc);
                        opCount++;
                    }
                }
            }

            // 4. Binary expressions (A op B) from single-tile and 2-tile numbers
            int numCap = Math.min(numExprs.size(), 18);
            for (int a = 0; a < numCap; a++) {
                RackExpr ea = numExprs.get(a);
                for (int o = 0; o < opCount; o++) {
                    int oi = opIdx[o];
                    if ((ea.mask & (1 << oi)) != 0) continue;
                    char oc = opChar[o];
                    for (int b = 0; b < numCap; b++) {
                        RackExpr eb = numExprs.get(b);
                        if (((ea.mask | (1 << oi)) & eb.mask) != 0) continue;
                        if (ea.rackIdxs.length + 1 + eb.rackIdxs.length > 5) continue;

                        int val;
                        if (oc == '+') {
                            if (b < a) continue; // commutative dedup
                            val = ea.value + eb.value;
                        } else if (oc == '-') {
                            val = ea.value - eb.value;
                        } else if (oc == 'x') {
                            if (b < a) continue;
                            val = ea.value * eb.value;
                        } else {
                            if (eb.value == 0 || ea.value % eb.value != 0) continue;
                            val = ea.value / eb.value;
                        }

                        if (val < -100 || val > 300) continue;
                        int len = ea.rackIdxs.length + 1 + eb.rackIdxs.length;
                        int[] rIdxs = new int[len];
                        String[] cVals = new String[len];
                        int pos = 0;
                        for (int p = 0; p < ea.rackIdxs.length; p++) { rIdxs[pos] = ea.rackIdxs[p]; cVals[pos++] = ea.chosenVals[p]; }
                        rIdxs[pos] = oi; cVals[pos++] = opCh[o];
                        for (int p = 0; p < eb.rackIdxs.length; p++) { rIdxs[pos] = eb.rackIdxs[p]; cVals[pos++] = eb.chosenVals[p]; }
                        int combinedMask = ea.mask | (1 << oi) | eb.mask;
                        int combinedScore = ea.baseScore + tiles[oi].getScore() + eb.baseScore;
                        addExpr(exprsByVal, new RackExpr(rIdxs, cVals, combinedMask, val, combinedScore));
                    }
                }
            }

            // 5. Fast identity suffix pairs (+0, -0, x1, ÷1) for 3E/2E extensions
            int[] idOpIdx = new int[4];
            String[] idOpChosen = new String[4];
            int[] idNumIdx = new int[4];
            String[] idNumChosen = new String[4];
            int idPairCount = 0;
            int zeroIdx = findTileFace(tiles, size, "0");
            int oneIdx = findTileFace(tiles, size, "1");
            for (int o = 0; o < opCount && idPairCount < 4; o++) {
                char oc = opChar[o];
                if ((oc == '+' || oc == '-') && zeroIdx != -1 && opIdx[o] != zeroIdx) {
                    idOpIdx[idPairCount] = opIdx[o];
                    idOpChosen[idPairCount] = opCh[o];
                    idNumIdx[idPairCount] = zeroIdx;
                    idNumChosen[idPairCount] = null;
                    idPairCount++;
                } else if ((oc == 'x' || oc == '÷') && oneIdx != -1 && opIdx[o] != oneIdx) {
                    idOpIdx[idPairCount] = opIdx[o];
                    idOpChosen[idPairCount] = opCh[o];
                    idNumIdx[idPairCount] = oneIdx;
                    idNumChosen[idPairCount] = null;
                    idPairCount++;
                }
            }

            // 6. Build top self-contained rack equations (for empty board / hooking)
            List<RackEq> selfEqs = new ArrayList<>(24);
            if (eqCount > 0) {
                int eqI = eqIdxs[0];
                String eqC = eqCh[0];
                for (List<RackExpr> group : exprsByVal.values()) {
                    if (group.size() < 2) continue;
                    int gLen = group.size();
                    for (int a = 0; a < gLen && selfEqs.size() < 32; a++) {
                        RackExpr lhs = group.get(a);
                        if ((lhs.mask & (1 << eqI)) != 0) continue;
                        for (int b = a + 1; b < gLen && selfEqs.size() < 32; b++) {
                            RackExpr rhs = group.get(b);
                            if (((lhs.mask | (1 << eqI)) & rhs.mask) != 0) continue;
                            int totalLen = lhs.rackIdxs.length + 1 + rhs.rackIdxs.length;
                            if (totalLen > size) continue;
                            int[] idxs = new int[totalLen];
                            String[] cvs = new String[totalLen];
                            int pos = 0;
                            for (int p = 0; p < lhs.rackIdxs.length; p++) { idxs[pos] = lhs.rackIdxs[p]; cvs[pos++] = lhs.chosenVals[p]; }
                            idxs[pos] = eqI; cvs[pos++] = eqC;
                            for (int p = 0; p < rhs.rackIdxs.length; p++) { idxs[pos] = rhs.rackIdxs[p]; cvs[pos++] = rhs.chosenVals[p]; }
                            int sc = lhs.baseScore + tiles[eqI].getScore() + rhs.baseScore + (totalLen == 8 ? 40 : 0);
                            selfEqs.add(new RackEq(idxs, cvs, lhs.mask | (1 << eqI) | rhs.mask, sc));
                        }
                    }
                }
                selfEqs.sort((a, b) -> Integer.compare(b.baseScore, a.baseScore));
            }

            return new OppRackCache(tiles, size, eqIdxs, eqCh, exprsByVal, numExprs, selfEqs,
                    opIdx, opChar, opCh, opCount,
                    idOpIdx, idOpChosen, idNumIdx, idNumChosen, idPairCount);
        }

        private static void addExpr(Map<Integer, List<RackExpr>> map, RackExpr re) {
            List<RackExpr> list = map.computeIfAbsent(re.value, k -> new ArrayList<>(MAX_EXPR_PER_VALUE));
            if (list.size() < MAX_EXPR_PER_VALUE) {
                list.add(re);
            } else {
                // Keep higher-scoring expression if it beats the lowest in bucket
                int minIdx = 0;
                for (int i = 1; i < list.size(); i++) {
                    if (list.get(i).baseScore < list.get(minIdx).baseScore) minIdx = i;
                }
                if (re.baseScore > list.get(minIdx).baseScore) {
                    list.set(minIdx, re);
                }
            }
        }

        static List<FastReply> findBaseReplies(Board board, BaseBoardIndex idx, OppRackCache cache) {
            List<FastReply> top = new ArrayList<>(MAX_BASE_REPLIES);
            if (idx.isEmpty) {
                // Opening move on row 7 covering (7,7)
                int limit = Math.min(12, cache.selfEquations.size());
                for (int i = 0; i < limit; i++) {
                    RackEq eq = cache.selfEquations.get(i);
                    int len = eq.rackIdxs.length;
                    for (int offset = 0; offset < len; offset++) {
                        int startC = 7 - offset;
                        if (startC < 0 || startC + len > 15) continue;
                        FastReply rep = tryScoreSequence(board, cache, 7, startC, true, eq.rackIdxs, eq.chosenVals, -1);
                        if (rep != null) insertTopReply(top, rep);
                    }
                }
                return top;
            }

            searchAnchorsAndLines(board, cache, idx.anchors, idx.eqLines, top);
            return top;
        }

        static FastReply findReplyAfterPlay(Board boardAfterCand,
                                            OppRackCache cache,
                                            List<FastReply> baseTopReplies,
                                            boolean[] candCellMask,
                                            DirtyZone dirtyZone) {
            FastReply best = PASS_REPLY;
            // 1. Reuse highest unblocked base reply in O(1)
            for (FastReply base : baseTopReplies) {
                if (!base.collidesWith(candCellMask, boardAfterCand)) {
                    best = base;
                    break;
                }
            }
            // 2. Scan dirty zone (newly created anchors + newly opened 3E/2E lanes + extended line)
            if (dirtyZone != null) {
                List<FastReply> dirtyBest = new ArrayList<>(2);
                if (best != PASS_REPLY) dirtyBest.add(best);
                searchAnchorsAndLines(boardAfterCand, cache, dirtyZone.anchors, dirtyZone.eqLines, dirtyBest);
                if (!dirtyBest.isEmpty() && dirtyBest.get(0).equity > best.equity) {
                    best = dirtyBest.get(0);
                }
            }
            return best;
        }

        /**
         * Fast 3rd-ply reply scanner for our CRN post-draw rack on the post-opponent board.
         * Uses compact anchor limit (top 10 anchors + existing eq lines) to stay < 0.6 ms/call.
         */
        static FastReply findBestQuickReply(Board board, Tile[] rackTiles, int rackSize) {
            if (rackSize <= 0) return PASS_REPLY;
            OppRackCache cache = buildRackCache(rackTiles, rackSize);
            if (board.isEmpty()) {
                List<FastReply> top = findBaseReplies(board, new BaseBoardIndex(true, Collections.emptyList(), Collections.emptyList()), cache);
                return top.isEmpty() ? PASS_REPLY : top.get(0);
            }
            List<Anchor> anchors = collectAnchors(board, 10);
            List<EqLine> eqLines = collectEqLines(board);
            List<FastReply> top = new ArrayList<>(2);
            searchAnchorsAndLines(board, cache, anchors, eqLines, top);
            return top.isEmpty() ? PASS_REPLY : top.get(0);
        }

        private static void searchAnchorsAndLines(Board board, OppRackCache cache,
                                                  List<Anchor> anchors, List<EqLine> eqLines,
                                                  List<FastReply> topOut) {
            // A. Existing equation extensions (=expr and +0/-0/x1/÷1)
            for (EqLine line : eqLines) {
                if (line.intValue != Integer.MIN_VALUE && cache.eqIndices.length > 0) {
                    List<RackExpr> matches = cache.exprsByVal.get(line.intValue);
                    if (matches != null) {
                        int eqI = cache.eqIndices[0];
                        String eqC = cache.eqChosen[0];
                        for (RackExpr expr : matches) {
                            if ((expr.mask & (1 << eqI)) != 0) continue;
                            int len = 1 + expr.rackIdxs.length;
                            // Right/Down extension: ... = expr
                            int startAfter = line.end + 1;
                            if (startAfter + len <= 15) {
                                int[] idxs = new int[len];
                                String[] cvs = new String[len];
                                idxs[0] = eqI; cvs[0] = eqC;
                                System.arraycopy(expr.rackIdxs, 0, idxs, 1, expr.rackIdxs.length);
                                System.arraycopy(expr.chosenVals, 0, cvs, 1, expr.chosenVals.length);
                                int sr = line.isHoriz ? line.fixed : startAfter;
                                int sc = line.isHoriz ? startAfter : line.fixed;
                                FastReply rep = tryScoreSequence(board, cache, sr, sc, line.isHoriz, idxs, cvs, -1);
                                if (rep != null) insertTopReply(topOut, rep);
                            }
                            // Left/Up extension: expr = ...
                            int startBefore = line.start - len;
                            if (startBefore >= 0) {
                                int[] idxs = new int[len];
                                String[] cvs = new String[len];
                                System.arraycopy(expr.rackIdxs, 0, idxs, 0, expr.rackIdxs.length);
                                System.arraycopy(expr.chosenVals, 0, cvs, 0, expr.chosenVals.length);
                                idxs[len - 1] = eqI; cvs[len - 1] = eqC;
                                int sr = line.isHoriz ? line.fixed : startBefore;
                                int sc = line.isHoriz ? startBefore : line.fixed;
                                FastReply rep = tryScoreSequence(board, cache, sr, sc, line.isHoriz, idxs, cvs, -1);
                                if (rep != null) insertTopReply(topOut, rep);
                            }
                        }
                    }
                }

                // Identity suffix extensions (+0, -0, x1, ÷1) on the right/bottom end
                if (cache.idPairCount > 0 && line.end + 2 < 15) {
                    int sr = line.isHoriz ? line.fixed : (line.end + 1);
                    int sc = line.isHoriz ? (line.end + 1) : line.fixed;
                    for (int p = 0; p < cache.idPairCount; p++) {
                        int[] idxs = {cache.idOpIdx[p], cache.idNumIdx[p]};
                        String[] cvs = {cache.idOpChosen[p], cache.idNumChosen[p]};
                        FastReply rep = tryScoreSequence(board, cache, sr, sc, line.isHoriz, idxs, cvs, -1);
                        if (rep != null) insertTopReply(topOut, rep);
                    }
                }
            }

            // B. Single-anchor hooks through prioritized board tiles
            for (Anchor a : anchors) {
                if ("=".equals(a.effVal)) {
                    // Place <lhs> [board '='] <rhs>
                    int tried = 0;
                    for (List<RackExpr> group : cache.exprsByVal.values()) {
                        if (group.size() < 2 || tried >= 18) continue;
                        for (int i = 0; i < group.size() && tried < 18; i++) {
                            RackExpr lhs = group.get(i);
                            for (int j = 0; j < group.size() && tried < 18; j++) {
                                if (i == j) continue;
                                RackExpr rhs = group.get(j);
                                if ((lhs.mask & rhs.mask) != 0) continue;
                                tried++;
                                int anchorPos = lhs.rackIdxs.length;
                                int len = anchorPos + 1 + rhs.rackIdxs.length;
                                int[] idxs = new int[len];
                                String[] cvs = new String[len];
                                System.arraycopy(lhs.rackIdxs, 0, idxs, 0, anchorPos);
                                System.arraycopy(lhs.chosenVals, 0, cvs, 0, anchorPos);
                                idxs[anchorPos] = -1; cvs[anchorPos] = null;
                                System.arraycopy(rhs.rackIdxs, 0, idxs, anchorPos + 1, rhs.rackIdxs.length);
                                System.arraycopy(rhs.chosenVals, 0, cvs, anchorPos + 1, rhs.chosenVals.length);
                                int sr = a.isHoriz ? a.r : (a.r - anchorPos);
                                int sc = a.isHoriz ? (a.c - anchorPos) : a.c;
                                FastReply rep = tryScoreSequence(board, cache, sr, sc, a.isHoriz, idxs, cvs, anchorPos);
                                if (rep != null) insertTopReply(topOut, rep);
                            }
                        }
                    }
                } else if (isDigits(a.effVal) && cache.eqIndices.length > 0) {
                    int boardVal = Integer.parseInt(a.effVal);
                    List<RackExpr> eqMatches = cache.exprsByVal.get(boardVal);
                    if (eqMatches != null) {
                        int eqI = cache.eqIndices[0];
                        String eqC = cache.eqChosen[0];
                        for (RackExpr expr : eqMatches) {
                            if ((expr.mask & (1 << eqI)) != 0) continue;
                            // [board N] = <expr>
                            int len = 2 + expr.rackIdxs.length;
                            int[] idxsR = new int[len];
                            String[] cvsR = new String[len];
                            idxsR[0] = -1; cvsR[0] = null;
                            idxsR[1] = eqI; cvsR[1] = eqC;
                            System.arraycopy(expr.rackIdxs, 0, idxsR, 2, expr.rackIdxs.length);
                            System.arraycopy(expr.chosenVals, 0, cvsR, 2, expr.chosenVals.length);
                            FastReply repR = tryScoreSequence(board, cache, a.r, a.c, a.isHoriz, idxsR, cvsR, 0);
                            if (repR != null) insertTopReply(topOut, repR);

                            // <expr> = [board N]
                            int anchorPos = expr.rackIdxs.length + 1;
                            int[] idxsL = new int[len];
                            String[] cvsL = new String[len];
                            System.arraycopy(expr.rackIdxs, 0, idxsL, 0, expr.rackIdxs.length);
                            System.arraycopy(expr.chosenVals, 0, cvsL, 0, expr.chosenVals.length);
                            idxsL[anchorPos - 1] = eqI; cvsL[anchorPos - 1] = eqC;
                            idxsL[anchorPos] = -1; cvsL[anchorPos] = null;
                            int srL = a.isHoriz ? a.r : (a.r - anchorPos);
                            int scL = a.isHoriz ? (a.c - anchorPos) : a.c;
                            FastReply repL = tryScoreSequence(board, cache, srL, scL, a.isHoriz, idxsL, cvsL, anchorPos);
                            if (repL != null) insertTopReply(topOut, repL);
                        }
                    }

                    // Binary hooks through board number on high-priority / 3E-2E lanes:
                    // [board N] op <num> = <expr>  and  <num> op [board N] = <expr>
                    if (a.priority >= 20 && cache.opCount > 0) {
                        int eqI = cache.eqIndices[0];
                        String eqC = cache.eqChosen[0];
                        int bNumCap = Math.min(cache.numExprs.size(), 8);
                        int binaryTried = 0;
                        for (int bi = 0; bi < bNumCap && binaryTried < 24; bi++) {
                            RackExpr bNum = cache.numExprs.get(bi);
                            if (bNum.rackIdxs.length > 2 || (bNum.mask & (1 << eqI)) != 0) continue;
                            for (int oi = 0; oi < cache.opCount && binaryTried < 24; oi++) {
                                int opTileIdx = cache.opIdx[oi];
                                if ((bNum.mask & (1 << opTileIdx)) != 0 || opTileIdx == eqI) continue;
                                char oc = cache.opChar[oi];
                                int usedBase = bNum.mask | (1 << opTileIdx) | (1 << eqI);

                                // 1) [boardVal] op bNum = rhs
                                int val1 = evalBinaryInt(boardVal, oc, bNum.value);
                                if (val1 != Integer.MIN_VALUE) {
                                    List<RackExpr> rhsList = cache.exprsByVal.get(val1);
                                    if (rhsList != null) {
                                        for (RackExpr rhs : rhsList) {
                                            if ((usedBase & rhs.mask) != 0) continue;
                                            binaryTried++;
                                            int len = 1 + 1 + bNum.rackIdxs.length + 1 + rhs.rackIdxs.length;
                                            int[] idxs = new int[len];
                                            String[] cvs = new String[len];
                                            int pos = 0;
                                            idxs[pos] = -1; cvs[pos++] = null;
                                            idxs[pos] = opTileIdx; cvs[pos++] = cache.opChosen[oi];
                                            for (int k = 0; k < bNum.rackIdxs.length; k++) { idxs[pos] = bNum.rackIdxs[k]; cvs[pos++] = bNum.chosenVals[k]; }
                                            idxs[pos] = eqI; cvs[pos++] = eqC;
                                            for (int k = 0; k < rhs.rackIdxs.length; k++) { idxs[pos] = rhs.rackIdxs[k]; cvs[pos++] = rhs.chosenVals[k]; }
                                            FastReply rep = tryScoreSequence(board, cache, a.r, a.c, a.isHoriz, idxs, cvs, 0);
                                            if (rep != null) insertTopReply(topOut, rep);
                                            break;
                                        }
                                    }
                                }

                                // 2) bNum op [boardVal] = rhs (for non-commutative - / ÷ or reversed placement)
                                if (oc == '-' || oc == '÷' || a.priority >= 40) {
                                    int val2 = evalBinaryInt(bNum.value, oc, boardVal);
                                    if (val2 != Integer.MIN_VALUE) {
                                        List<RackExpr> rhsList = cache.exprsByVal.get(val2);
                                        if (rhsList != null) {
                                            for (RackExpr rhs : rhsList) {
                                                if ((usedBase & rhs.mask) != 0) continue;
                                                binaryTried++;
                                                int anchorPos2 = bNum.rackIdxs.length + 1;
                                                int len = anchorPos2 + 1 + 1 + rhs.rackIdxs.length;
                                                int[] idxs = new int[len];
                                                String[] cvs = new String[len];
                                                int pos = 0;
                                                for (int k = 0; k < bNum.rackIdxs.length; k++) { idxs[pos] = bNum.rackIdxs[k]; cvs[pos++] = bNum.chosenVals[k]; }
                                                idxs[pos] = opTileIdx; cvs[pos++] = cache.opChosen[oi];
                                                idxs[pos] = -1; cvs[pos++] = null;
                                                idxs[pos] = eqI; cvs[pos++] = eqC;
                                                for (int k = 0; k < rhs.rackIdxs.length; k++) { idxs[pos] = rhs.rackIdxs[k]; cvs[pos++] = rhs.chosenVals[k]; }
                                                int sr2 = a.isHoriz ? a.r : (a.r - anchorPos2);
                                                int sc2 = a.isHoriz ? (a.c - anchorPos2) : a.c;
                                                FastReply rep = tryScoreSequence(board, cache, sr2, sc2, a.isHoriz, idxs, cvs, anchorPos2);
                                                if (rep != null) insertTopReply(topOut, rep);
                                                break;
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        private static int evalBinaryInt(int a, char op, int b) {
            if (op == '+') return a + b;
            if (op == '-') return a - b;
            if (op == 'x') return a * b;
            if (op == '÷') return (b != 0 && a % b == 0) ? (a / b) : Integer.MIN_VALUE;
            return Integer.MIN_VALUE;
        }

        /**
         * Places sequence on board in-place, validates ONLY affected main line + cross lines,
         * computes exact A-Math multiplier score + fast leave equity, and undoes cleanly.
         */
        private static FastReply tryScoreSequence(Board board, OppRackCache cache,
                                                  int startR, int startC, boolean isHoriz,
                                                  int[] rackIdxs, String[] chosenVals, int anchorPos) {
            int len = rackIdxs.length;
            if (startR < 0 || startC < 0) return null;
            int endR = isHoriz ? startR : (startR + len - 1);
            int endC = isHoriz ? (startC + len - 1) : startC;
            if (endR >= 15 || endC >= 15) return null;

            int newCount = 0;
            for (int i = 0; i < len; i++) {
                int r = isHoriz ? startR : (startR + i);
                int c = isHoriz ? (startC + i) : startC;
                if (i == anchorPos) {
                    if (board.isEmpty(r, c)) return null;
                } else {
                    if (!board.isEmpty(r, c)) return null;
                    newCount++;
                }
            }
            if (newCount == 0) return null;

            int[] pRows = new int[newCount];
            int[] pCols = new int[newCount];
            Tile[] pTiles = new Tile[newCount];
            int usedMask = 0;
            int usedBlanks = 0;
            int idx = 0;

            for (int i = 0; i < len; i++) {
                if (i == anchorPos) continue;
                int r = isHoriz ? startR : (startR + i);
                int c = isHoriz ? (startC + i) : startC;
                int ri = rackIdxs[i];
                Tile src = cache.tiles[ri];
                Tile placed = new Tile(src.getType(), src.getFaceValue(), src.getScore());
                if (chosenVals[i] != null) placed.setChosenValue(chosenVals[i]);
                pRows[idx] = r;
                pCols[idx] = c;
                pTiles[idx] = placed;
                usedMask |= (1 << ri);
                if (src.getType() == Tile.Type.BLANK || src.getFaceValue().isEmpty()) usedBlanks++;
                idx++;
            }

            // Apply in-place
            for (int i = 0; i < newCount; i++) {
                board.placeTile(pRows[i], pCols[i], pTiles[i]);
            }

            try {
                // Validate primary line
                int mainStart = isHoriz ? startC : startR;
                int mainEnd = isHoriz ? endC : endR;
                int fixed = isHoriz ? startR : startC;
                while (mainStart > 0 && !board.isEmpty(isHoriz ? fixed : mainStart - 1, isHoriz ? mainStart - 1 : fixed)) {
                    mainStart--;
                }
                while (mainEnd < 14 && !board.isEmpty(isHoriz ? fixed : mainEnd + 1, isHoriz ? mainEnd + 1 : fixed)) {
                    mainEnd++;
                }
                if (mainEnd - mainStart + 1 < 3) return null;
                if (!validateBoardLine(board, fixed, mainStart, mainEnd, isHoriz)) return null;

                int totalScore = scoreBoardLine(board, fixed, mainStart, mainEnd, isHoriz, pRows, pCols);

                // Validate & score any perpendicular cross-lines formed by placed tiles
                for (int i = 0; i < newCount; i++) {
                    int r = pRows[i], c = pCols[i];
                    int cs = isHoriz ? r : c;
                    int ce = cs;
                    while (cs > 0 && !board.isEmpty(isHoriz ? cs - 1 : r, isHoriz ? c : cs - 1)) cs--;
                    while (ce < 14 && !board.isEmpty(isHoriz ? ce + 1 : r, isHoriz ? c : ce + 1)) ce++;
                    if (ce > cs) {
                        int cFixed = isHoriz ? c : r;
                        if (!validateBoardLine(board, cFixed, cs, ce, !isHoriz)) return null;
                        totalScore += scoreBoardLine(board, cFixed, cs, ce, !isHoriz, pRows, pCols);
                    }
                }

                if (newCount == 8) totalScore += 40;
                double leaveBonus = estimateFastLeave(cache.tiles, cache.size, usedMask);
                return new FastReply(totalScore, newCount, usedMask, usedBlanks, totalScore + leaveBonus, pRows, pCols, pTiles);
            } finally {
                for (int i = 0; i < newCount; i++) {
                    board.placeTile(pRows[i], pCols[i], null);
                }
            }
        }

        private static boolean validateBoardLine(Board board, int fixed, int start, int end, boolean isHoriz) {
            int consecutiveDigits = 0;
            boolean hasTwoDigit = false;
            boolean hasEq = false;
            StringBuilder sb = new StringBuilder((end - start + 1) * 2);

            for (int i = start; i <= end; i++) {
                Tile t = board.getTileAt(isHoriz ? fixed : i, isHoriz ? i : fixed);
                if (t == null) return false;
                String val = t.getEffectiveValue();
                if ("=".equals(val)) hasEq = true;
                if (isDigits(val)) {
                    consecutiveDigits++;
                    if (val.length() >= 2) hasTwoDigit = true;
                    if ((hasTwoDigit && consecutiveDigits > 1) || consecutiveDigits > 3) return false;
                } else {
                    consecutiveDigits = 0;
                    hasTwoDigit = false;
                }
                sb.append(val);
            }
            return hasEq && EquationValidator.isValidEquation(sb.toString());
        }

        private static int scoreBoardLine(Board board, int fixed, int start, int end, boolean isHoriz,
                                          int[] newRows, int[] newCols) {
            int lineScore = 0;
            int eqMult = 1;
            for (int i = start; i <= end; i++) {
                int r = isHoriz ? fixed : i;
                int c = isHoriz ? i : fixed;
                Tile t = board.getTileAt(r, c);
                if (t == null) continue;
                int base = t.getScore();
                boolean isNew = false;
                for (int j = 0; j < newRows.length; j++) {
                    if (newRows[j] == r && newCols[j] == c) {
                        isNew = true;
                        break;
                    }
                }
                if (isNew) {
                    CellType ct = board.getCellType(r, c);
                    switch (ct) {
                        case DOUBLE_PIECE: base *= 2; break;
                        case TRIPLE_PIECE: base *= 3; break;
                        case DOUBLE_EQUATIONS: eqMult *= 2; break;
                        case TRIPLE_EQUATIONS: eqMult *= 3; break;
                        case START: base *= 3; break;
                        default: break;
                    }
                }
                lineScore += base;
            }
            return lineScore * eqMult;
        }

        private static double estimateFastLeave(Tile[] rack, int size, int usedMask) {
            double eq = 0.0;
            int blanks = 0, eqs = 0, ops = 0, nums = 0;
            for (int i = 0; i < size; i++) {
                if ((usedMask & (1 << i)) != 0) continue;
                Tile t = rack[i];
                if (t.getType() == Tile.Type.BLANK || t.getFaceValue().isEmpty()) { blanks++; eq += 14.0; }
                else if (t.getType() == Tile.Type.EQUALS) { eqs++; eq += (eqs == 1 ? 5.0 : -2.0); }
                else if (t.getType() == Tile.Type.OPERATOR) { ops++; }
                else {
                    nums++;
                    if (t.getFaceValue().length() >= 2) eq -= 2.5;
                }
            }
            if (nums > 0 && ops > 0) eq += 2.0;
            return eq;
        }

        private static void insertTopReply(List<FastReply> top, FastReply cand) {
            if (top.size() < MAX_BASE_REPLIES) {
                top.add(cand);
                top.sort((a, b) -> {
                    int cmp = Double.compare(b.equity, a.equity);
                    return (cmp != 0) ? cmp : Integer.compare(b.rawScore, a.rawScore);
                });
            } else if (cand.equity > top.get(top.size() - 1).equity) {
                top.set(top.size() - 1, cand);
                top.sort((a, b) -> {
                    int cmp = Double.compare(b.equity, a.equity);
                    return (cmp != 0) ? cmp : Integer.compare(b.rawScore, a.rawScore);
                });
            }
        }

        private static List<Anchor> collectAnchors(Board board, int limit) {
            List<Anchor> list = new ArrayList<>(32);
            for (int r = 0; r < 15; r++) {
                for (int c = 0; c < 15; c++) {
                    Tile t = board.getTileAt(r, c);
                    if (t == null) continue;
                    String eff = t.getEffectiveValue();
                    if (!"=".equals(eff) && !isDigits(eff)) continue;

                    // Horizontal anchor if empty above/below? No: horizontal line needs left/right empty
                    if (hasLineSpace(board, r, c, true)) {
                        int prio = lineMultiplierPriority(board, r, c, true) + ("=".equals(eff) ? 25 : 0);
                        list.add(new Anchor(r, c, true, eff, prio));
                    }
                    if (hasLineSpace(board, r, c, false)) {
                        int prio = lineMultiplierPriority(board, r, c, false) + ("=".equals(eff) ? 25 : 0);
                        list.add(new Anchor(r, c, false, eff, prio));
                    }
                }
            }
            list.sort((a, b) -> Integer.compare(b.priority, a.priority));
            return (list.size() > limit) ? list.subList(0, limit) : list;
        }

        private static boolean hasLineSpace(Board board, int r, int c, boolean isHoriz) {
            if (isHoriz) {
                boolean leftEmpty = (c > 0 && board.isEmpty(r, c - 1));
                boolean rightEmpty = (c < 14 && board.isEmpty(r, c + 1));
                return leftEmpty || rightEmpty;
            } else {
                boolean upEmpty = (r > 0 && board.isEmpty(r - 1, c));
                boolean dnEmpty = (r < 14 && board.isEmpty(r + 1, c));
                return upEmpty || dnEmpty;
            }
        }

        private static int lineMultiplierPriority(Board board, int r, int c, boolean isHoriz) {
            int prio = 0;
            for (int delta = -4; delta <= 4; delta++) {
                if (delta == 0) continue;
                int nr = isHoriz ? r : (r + delta);
                int nc = isHoriz ? (c + delta) : c;
                if (nr < 0 || nr >= 15 || nc < 0 || nc >= 15 || !board.isEmpty(nr, nc)) continue;
                CellType ct = board.getCellType(nr, nc);
                int distWeight = 5 - Math.abs(delta);
                if (ct == CellType.TRIPLE_EQUATIONS) prio += 30 * distWeight;
                else if (ct == CellType.DOUBLE_EQUATIONS) prio += 14 * distWeight;
                else if (ct == CellType.TRIPLE_PIECE) prio += 6 * distWeight;
                else if (ct == CellType.DOUBLE_PIECE) prio += 3 * distWeight;
            }
            return prio;
        }

        private static List<EqLine> collectEqLines(Board board) {
            List<EqLine> out = new ArrayList<>(12);
            // Horizontal lines
            for (int r = 0; r < 15; r++) {
                int c = 0;
                while (c < 15) {
                    if (board.isEmpty(r, c)) { c++; continue; }
                    int s = c;
                    while (c < 15 && !board.isEmpty(r, c)) c++;
                    int e = c - 1;
                    if (e - s + 1 >= 3) {
                        EqLine line = buildEqLine(board, r, s, e, true);
                        if (line != null) out.add(line);
                    }
                }
            }
            // Vertical lines
            for (int c = 0; c < 15; c++) {
                int r = 0;
                while (r < 15) {
                    if (board.isEmpty(r, c)) { r++; continue; }
                    int s = r;
                    while (r < 15 && !board.isEmpty(r, c)) r++;
                    int e = r - 1;
                    if (e - s + 1 >= 3) {
                        EqLine line = buildEqLine(board, c, s, e, false);
                        if (line != null) out.add(line);
                    }
                }
            }
            return out;
        }

        private static EqLine extractEqLineAt(Board board, int r, int c, boolean isHoriz) {
            int fixed = isHoriz ? r : c;
            int s = isHoriz ? c : r;
            int e = s;
            while (s > 0 && !board.isEmpty(isHoriz ? fixed : s - 1, isHoriz ? s - 1 : fixed)) s--;
            while (e < 14 && !board.isEmpty(isHoriz ? fixed : e + 1, isHoriz ? e + 1 : fixed)) e++;
            if (e - s + 1 < 3) return null;
            return buildEqLine(board, fixed, s, e, isHoriz);
        }

        private static EqLine buildEqLine(Board board, int fixed, int start, int end, boolean isHoriz) {
            StringBuilder sb = new StringBuilder((end - start + 1) * 2);
            boolean hasEq = false;
            for (int i = start; i <= end; i++) {
                Tile t = board.getTileAt(isHoriz ? fixed : i, isHoriz ? i : fixed);
                if (t == null) return null;
                String v = t.getEffectiveValue();
                if ("=".equals(v)) hasEq = true;
                sb.append(v);
            }
            if (!hasEq) return null;
            String eq = sb.toString();
            int eqPos = eq.indexOf('=');
            int intVal = Integer.MIN_VALUE;
            if (eqPos > 0) {
                try {
                    double dv = EquationValidator.evaluateExpression(eq.substring(0, eqPos));
                    if (!Double.isNaN(dv) && !Double.isInfinite(dv) && Math.abs(dv - Math.rint(dv)) < 1e-6) {
                        intVal = (int) Math.rint(dv);
                    }
                } catch (Exception ignored) {
                    intVal = Integer.MIN_VALUE;
                }
            }
            return new EqLine(isHoriz, fixed, start, end, intVal);
        }

        private static int findTileFace(Tile[] tiles, int size, String face) {
            for (int i = 0; i < size; i++) {
                if (face.equals(tiles[i].getFaceValue())) return i;
            }
            return -1;
        }

        private static boolean isDigits(String s) {
            if (s == null || s.isEmpty()) return false;
            for (int i = 0; i < s.length(); i++) {
                if (!Character.isDigit(s.charAt(i))) return false;
            }
            return true;
        }
    }
}
