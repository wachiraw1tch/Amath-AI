package com.wachirawit.amath.ai;

import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.util.*;

/**
 * Perfect-information Endgame Solver for Taipan 2.0 when tilesInBag == 0.
 *
 * Matches the exact endgame rules in GameController and BotArena:
 * - Rack-out (bag == 0, actor empties rack): opponent loses 2 * sumRackScore(oppRack).
 * - Deadlock (6 consecutive passes or mutual forced pass): each player loses 1 * sumRackScore(ownRack).
 *
 * Uses Iterative-Deepening Alpha-Beta Minimax maximizing final score spread (myScore - oppScore)
 * with strict win preference (proven win > non-terminal > draw > proven loss), Top-8 PLAY branching cap,
 * Rack-out -> rawScore -> PASS move ordering, and a strict time budget.
 * Never mutates the caller's live Board or Rack objects.
 */
public class EndgameSolver {

    public static final int DEFAULT_MAX_DEPTH = 6;
    public static final int DEFAULT_MAX_BRANCHING = 8;
    public static final long DEFAULT_TIME_BUDGET_MS = 350L;
    public static final int MAX_CONSECUTIVE_PASSES = 6;

    private static final double WIN_BONUS = 10_000.0;
    private static final double NON_TERMINAL_CAP = 5_000.0;
    private static final double NEG_INF = -1e9;
    private static final double POS_INF = 1e9;
    private static final long SOFT_CUTOFF_MARGIN_NS = 22_000_000L; // 22 ms safety buffer for MoveGeneratorV2
    private static final int MAX_CACHE_ENTRIES = 2048;

    private static final List<Tile> STANDARD_TILE_POOL = buildStandardTilePool();

    private static final SearchTimeoutException TIMEOUT_SIGNAL = new SearchTimeoutException();

    private static final class SearchTimeoutException extends RuntimeException {
        @Override
        public synchronized Throwable fillInStackTrace() {
            return this;
        }
    }

    public static class Result {
        public final MoveCandidate bestMove;
        public final int depthReached;
        public final int nodesVisited;
        public final double bestSpread;
        public final boolean exactSolved;
        public final boolean timedOut;
        public final double elapsedMs;

        public Result(MoveCandidate bestMove, int depthReached, int nodesVisited,
                      double bestSpread, boolean exactSolved, boolean timedOut, double elapsedMs) {
            this.bestMove = bestMove;
            this.depthReached = depthReached;
            this.nodesVisited = nodesVisited;
            this.bestSpread = bestSpread;
            this.exactSolved = exactSolved;
            this.timedOut = timedOut;
            this.elapsedMs = elapsedMs;
        }
    }

    private static final class SearchMove {
        final boolean isPass;
        final boolean isRackOut;
        final int count;
        final int[] rows;
        final int[] cols;
        final Tile.Type[] types;
        final String[] faces;
        final int[] scores;
        final String[] chosenValues;
        final int rawScore;
        final double heuristicEquity;
        final String previewText;

        private SearchMove(boolean isPass, boolean isRackOut, int count,
                           int[] rows, int[] cols, Tile.Type[] types, String[] faces,
                           int[] scores, String[] chosenValues, int rawScore,
                           double heuristicEquity, String previewText) {
            this.isPass = isPass;
            this.isRackOut = isRackOut;
            this.count = count;
            this.rows = rows;
            this.cols = cols;
            this.types = types;
            this.faces = faces;
            this.scores = scores;
            this.chosenValues = chosenValues;
            this.rawScore = rawScore;
            this.heuristicEquity = heuristicEquity;
            this.previewText = previewText;
        }

        static SearchMove pass() {
            return new SearchMove(true, false, 0,
                    null, null, null, null, null, null,
                    0, 0.0, "PASS");
        }

        static SearchMove fromPlay(MoveCandidate cand) {
            int n = cand.placements.size();
            int[] rows = new int[n];
            int[] cols = new int[n];
            Tile.Type[] types = new Tile.Type[n];
            String[] faces = new String[n];
            int[] scores = new int[n];
            String[] chosen = new String[n];
            for (int i = 0; i < n; i++) {
                PlacementRecord p = cand.placements.get(i);
                rows[i] = p.row;
                cols[i] = p.col;
                types[i] = p.tile.getType();
                faces[i] = p.tile.getFaceValue();
                scores[i] = p.tile.getScore();
                chosen[i] = cand.chosenValues.get(i);
            }
            return new SearchMove(false, cand.leaveRack.isEmpty(), n,
                    rows, cols, types, faces, scores, chosen,
                    cand.rawScore, cand.heuristicEquity, cand.previewText);
        }
    }

    private static final class RootEntry {
        final MoveCandidate originalCandidate;
        final SearchMove searchMove;

        RootEntry(MoveCandidate originalCandidate, SearchMove searchMove) {
            this.originalCandidate = originalCandidate;
            this.searchMove = searchMove;
        }
    }

    private final MoveGeneratorV2 generator;
    private final int maxDepth;
    private final int maxBranching;
    private final long defaultTimeBudgetMs;

    // Per-search mutable state (confined to solve() via a fresh context)
    private static final class SearchContext {
        final long deadlineNs;
        final long softCutoffNs;
        final Map<String, List<SearchMove>> moveCache = new HashMap<>(256);
        int nodesVisited = 0;
        boolean hitDepthLimit = false;
        boolean timedOut = false;

        SearchContext(long startNs, long budgetMs) {
            long budgetNs = Math.max(20L, budgetMs) * 1_000_000L;
            this.deadlineNs = startNs + budgetNs;
            this.softCutoffNs = startNs + Math.max(10_000_000L, budgetNs - SOFT_CUTOFF_MARGIN_NS);
        }
    }

    public EndgameSolver() {
        this(new MoveGeneratorV2(), DEFAULT_MAX_DEPTH, DEFAULT_MAX_BRANCHING, DEFAULT_TIME_BUDGET_MS);
    }

    public EndgameSolver(MoveGeneratorV2 generator) {
        this(generator, DEFAULT_MAX_DEPTH, DEFAULT_MAX_BRANCHING, DEFAULT_TIME_BUDGET_MS);
    }

    public EndgameSolver(MoveGeneratorV2 generator, int maxDepth, int maxBranching, long defaultTimeBudgetMs) {
        this.generator = (generator != null) ? generator : new MoveGeneratorV2();
        this.maxDepth = Math.max(1, maxDepth);
        this.maxBranching = Math.max(1, maxBranching);
        this.defaultTimeBudgetMs = Math.max(30L, defaultTimeBudgetMs);
    }

    public Result solve(Board liveBoard, List<Tile> liveMyRack, List<Tile> liveOppRack,
                        int myScore, int oppScore, int consecutivePasses) {
        return solve(liveBoard, liveMyRack, liveOppRack, myScore, oppScore, consecutivePasses, defaultTimeBudgetMs);
    }

    /**
     * Runs Iterative-Deepening Alpha-Beta Minimax from the current bag == 0 position.
     * Never mutates liveBoard, liveMyRack, or liveOppRack.
     * Returned MoveCandidate references the exact Tile instances from liveMyRack so BotV2 can apply it directly.
     */
    public Result solve(Board liveBoard, List<Tile> liveMyRack, List<Tile> liveOppRack,
                        int myScore, int oppScore, int consecutivePasses, long timeBudgetMs) {
        long startNs = System.nanoTime();
        long budgetMs = Math.max(30L, timeBudgetMs);

        if (liveBoard == null || liveMyRack == null || liveMyRack.isEmpty()) {
            double elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0;
            MoveCandidate pass = MoveCandidate.pass(Collections.emptyList(), 0.0);
            int oppSum = (liveOppRack != null) ? sumRackScore(liveOppRack) : 0;
            return new Result(pass, 0, 1, (myScore - oppScore) + 2.0 * oppSum, true, false, elapsedMs);
        }

        // Deep-copy board and racks so live objects are never mutated
        Board workBoard = deepCloneBoard(liveBoard);
        IdentityHashMap<Tile, Tile> copyToLiveMyTile = new IdentityHashMap<>(liveMyRack.size());
        List<Tile> myRackCopy = new ArrayList<>(liveMyRack.size());
        for (Tile liveTile : liveMyRack) {
            Tile copy = new Tile(liveTile.getType(), liveTile.getFaceValue(), liveTile.getScore());
            myRackCopy.add(copy);
            copyToLiveMyTile.put(copy, liveTile);
        }

        List<Tile> oppRackCopy;
        if (liveOppRack != null) {
            oppRackCopy = deepCloneRack(liveOppRack);
        } else {
            oppRackCopy = deriveOpponentRack(workBoard, myRackCopy);
        }

        // If opponent already racked out (edge guard)
        if (oppRackCopy.isEmpty()) {
            double elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0;
            MoveCandidate pass = MoveCandidate.pass(new ArrayList<>(liveMyRack), 0.0);
            return new Result(pass, 0, 1, (myScore - oppScore) - 2.0 * sumRackScore(myRackCopy), true, false, elapsedMs);
        }

        SearchContext ctx = new SearchContext(startNs, budgetMs);

        // Generate root candidates ONCE using a bounded share of the total budget
        long rootGenBudgetMs = Math.min(110L, Math.max(25L, budgetMs / 3));
        List<MoveCandidate> rawRootCands = generator.generateCandidates(workBoard, myRackCopy, 0, rootGenBudgetMs);
        List<MoveCandidate> orderedRootPlays = selectAndOrderPlayCandidates(rawRootCands, maxBranching);

        List<RootEntry> rootEntries = new ArrayList<>(orderedRootPlays.size() + 1);
        for (MoveCandidate c : orderedRootPlays) {
            rootEntries.add(new RootEntry(remapCandidateToLiveRack(c, copyToLiveMyTile), SearchMove.fromPlay(c)));
        }

        // Always include PASS at the end of root moves (mandatory if no PLAY, tactical option otherwise)
        MoveCandidate livePass = MoveCandidate.pass(new ArrayList<>(liveMyRack), 0.0);
        rootEntries.add(new RootEntry(livePass, SearchMove.pass()));

        boolean rootNoPlays = orderedRootPlays.isEmpty();

        // Fallback default before search: first ordered root move (rack-out -> highest raw -> PASS)
        MoveCandidate bestMove = rootEntries.get(0).originalCandidate;
        double bestUtility = NEG_INF;
        int completedDepth = 0;
        boolean exactSolved = false;

        // Iterative Deepening: depth 1 .. maxDepth
        for (int depth = 1; depth <= maxDepth; depth++) {
            if (depth > 1 && System.nanoTime() >= ctx.softCutoffNs) {
                ctx.timedOut = true;
                break;
            }

            ctx.hitDepthLimit = false;
            int iterBestIdx = 0;
            double iterBestVal = NEG_INF;
            double alpha = NEG_INF;
            double beta = POS_INF;

            try {
                ctx.nodesVisited++;
                for (int i = 0; i < rootEntries.size(); i++) {
                    if (depth > 1 && System.nanoTime() >= ctx.deadlineNs) {
                        throw TIMEOUT_SIGNAL;
                    }

                    RootEntry entry = rootEntries.get(i);
                    SearchMove mv = entry.searchMove;
                    double val;

                    if (mv.isPass) {
                        int nextPasses = consecutivePasses + 1;
                        if (nextPasses >= MAX_CONSECUTIVE_PASSES) {
                            val = terminalUtility(deadlockSpread(myScore, oppScore, myRackCopy, oppRackCopy));
                        } else if (depth == 1) {
                            ctx.hitDepthLimit = true;
                            val = nonTerminalEval(myScore, oppScore, myRackCopy, oppRackCopy, false);
                        } else {
                            val = alphaBeta(workBoard, myRackCopy, oppRackCopy,
                                    myScore, oppScore, nextPasses, rootNoPlays,
                                    depth - 1, 1, alpha, beta, false, ctx);
                        }
                    } else {
                        List<Tile> nextMyRack = removeTilesForMove(myRackCopy, mv);
                        int nextMyScore = myScore + mv.rawScore;

                        if (nextMyRack.isEmpty()) {
                            // Exact rack-out terminal state!
                            int finalSpread = (nextMyScore - oppScore) + 2 * sumRackScore(oppRackCopy);
                            val = terminalUtility(finalSpread);
                        } else if (depth == 1) {
                            ctx.hitDepthLimit = true;
                            val = nonTerminalEval(nextMyScore, oppScore, nextMyRack, oppRackCopy, false);
                        } else {
                            applyMove(workBoard, mv);
                            try {
                                val = alphaBeta(workBoard, nextMyRack, oppRackCopy,
                                        nextMyScore, oppScore, 0, false,
                                        depth - 1, 1, alpha, beta, false, ctx);
                            } finally {
                                undoMove(workBoard, mv);
                            }
                        }
                    }

                    if (val > iterBestVal) {
                        iterBestVal = val;
                        iterBestIdx = i;
                    }
                    if (val > alpha) {
                        alpha = val;
                    }
                }

                // Completed full iteration safely!
                bestUtility = iterBestVal;
                bestMove = rootEntries.get(iterBestIdx).originalCandidate;
                completedDepth = depth;

                // Promote PV move to front for next iteration
                if (iterBestIdx > 0) {
                    RootEntry pv = rootEntries.remove(iterBestIdx);
                    rootEntries.add(0, pv);
                }

                // If the entire tree reached terminal states without any depth cutoff, stop early!
                if (!ctx.hitDepthLimit) {
                    exactSolved = true;
                    break;
                }
            } catch (SearchTimeoutException e) {
                ctx.timedOut = true;
                break;
            }
        }

        double bestSpread = (bestUtility > NEG_INF / 2.0) ? extractDisplaySpread(bestUtility) : (myScore - oppScore);
        double elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0;
        return new Result(bestMove, completedDepth, ctx.nodesVisited, bestSpread, exactSolved, ctx.timedOut, elapsedMs);
    }

    private double alphaBeta(Board workBoard,
                             List<Tile> myRack,
                             List<Tile> oppRack,
                             int myScore,
                             int oppScore,
                             int consecutivePasses,
                             boolean prevForcedPass,
                             int depthRemaining,
                             int ply,
                             double alpha,
                             double beta,
                             boolean isMaxTurn,
                             SearchContext ctx) {
        ctx.nodesVisited++;

        // Terminal checks
        if (myRack.isEmpty()) {
            return terminalUtility((myScore - oppScore) + 2 * sumRackScore(oppRack));
        }
        if (oppRack.isEmpty()) {
            return terminalUtility((myScore - oppScore) - 2 * sumRackScore(myRack));
        }
        if (consecutivePasses >= MAX_CONSECUTIVE_PASSES) {
            return terminalUtility(deadlockSpread(myScore, oppScore, myRack, oppRack));
        }
        if (depthRemaining <= 0) {
            ctx.hitDepthLimit = true;
            return nonTerminalEval(myScore, oppScore, myRack, oppRack, isMaxTurn);
        }

        if (System.nanoTime() >= ctx.deadlineNs) {
            throw TIMEOUT_SIGNAL;
        }

        List<Tile> activeRack = isMaxTurn ? myRack : oppRack;
        List<SearchMove> playMoves = getOrGeneratePlays(workBoard, activeRack, ctx);
        boolean noPlays = playMoves.isEmpty();

        // Mutual forced-pass deadlock: neither side has any legal move on an unchanged board
        if (noPlays && prevForcedPass) {
            return terminalUtility(deadlockSpread(myScore, oppScore, myRack, oppRack));
        }

        boolean allowPass = noPlays || ply <= 2 || consecutivePasses >= 1;

        if (isMaxTurn) {
            double best = NEG_INF;

            for (SearchMove mv : playMoves) {
                if (System.nanoTime() >= ctx.deadlineNs) {
                    throw TIMEOUT_SIGNAL;
                }
                List<Tile> nextMyRack = removeTilesForMove(myRack, mv);
                int nextMyScore = myScore + mv.rawScore;
                double val;

                if (nextMyRack.isEmpty()) {
                    val = terminalUtility((nextMyScore - oppScore) + 2 * sumRackScore(oppRack));
                } else {
                    applyMove(workBoard, mv);
                    try {
                        val = alphaBeta(workBoard, nextMyRack, oppRack,
                                nextMyScore, oppScore, 0, false,
                                depthRemaining - 1, ply + 1, alpha, beta, false, ctx);
                    } finally {
                        undoMove(workBoard, mv);
                    }
                }

                if (val > best) best = val;
                if (best > alpha) alpha = best;
                if (alpha >= beta) {
                    return best;
                }
            }

            if (allowPass) {
                double passVal = alphaBeta(workBoard, myRack, oppRack,
                        myScore, oppScore, consecutivePasses + 1, noPlays,
                        depthRemaining - 1, ply + 1, alpha, beta, false, ctx);
                if (passVal > best) best = passVal;
            }

            return best;
        } else {
            double best = POS_INF;

            for (SearchMove mv : playMoves) {
                if (System.nanoTime() >= ctx.deadlineNs) {
                    throw TIMEOUT_SIGNAL;
                }
                List<Tile> nextOppRack = removeTilesForMove(oppRack, mv);
                int nextOppScore = oppScore + mv.rawScore;
                double val;

                if (nextOppRack.isEmpty()) {
                    val = terminalUtility((myScore - nextOppScore) - 2 * sumRackScore(myRack));
                } else {
                    applyMove(workBoard, mv);
                    try {
                        val = alphaBeta(workBoard, myRack, nextOppRack,
                                myScore, nextOppScore, 0, false,
                                depthRemaining - 1, ply + 1, alpha, beta, true, ctx);
                    } finally {
                        undoMove(workBoard, mv);
                    }
                }

                if (val < best) best = val;
                if (best < beta) beta = best;
                if (alpha >= beta) {
                    return best;
                }
            }

            if (allowPass) {
                double passVal = alphaBeta(workBoard, myRack, oppRack,
                        myScore, oppScore, consecutivePasses + 1, noPlays,
                        depthRemaining - 1, ply + 1, alpha, beta, true, ctx);
                if (passVal < best) best = passVal;
            }

            return best;
        }
    }

    private List<SearchMove> getOrGeneratePlays(Board workBoard, List<Tile> activeRack, SearchContext ctx) {
        String key = buildStateKey(workBoard, activeRack);
        List<SearchMove> cached = ctx.moveCache.get(key);
        if (cached != null) {
            return cached;
        }

        long nowNs = System.nanoTime();
        if (nowNs >= ctx.softCutoffNs) {
            throw TIMEOUT_SIGNAL;
        }

        long remMs = Math.max(10L, (ctx.softCutoffNs - nowNs) / 1_000_000L);
        long nodeBudgetMs = Math.min(20L, Math.max(10L, remMs / 2));

        List<MoveCandidate> raw = generator.generateCandidates(workBoard, activeRack, 0, nodeBudgetMs);
        List<MoveCandidate> ordered = selectAndOrderPlayCandidates(raw, maxBranching);

        List<SearchMove> moves = new ArrayList<>(ordered.size());
        for (MoveCandidate c : ordered) {
            moves.add(SearchMove.fromPlay(c));
        }

        if (ctx.moveCache.size() < MAX_CACHE_ENTRIES) {
            ctx.moveCache.put(key, moves);
        }
        return moves;
    }

    /**
     * Caps PLAY branching at maxBranching while preserving:
     * 1. Rack-out moves (highest rawScore first)
     * 2. Top rawScore PLAY moves + top heuristicEquity defensive/blocking PLAY moves
     * Final move order: Rack-out first -> highest rawScore -> highest heuristicEquity.
     */
    private static List<MoveCandidate> selectAndOrderPlayCandidates(List<MoveCandidate> raw, int cap) {
        List<MoveCandidate> plays = new ArrayList<>();
        for (MoveCandidate c : raw) {
            if (c.actionType == MoveCandidate.ACTION_PLAY && !c.placements.isEmpty()) {
                plays.add(c);
            }
        }
        if (plays.isEmpty()) {
            return Collections.emptyList();
        }

        Comparator<MoveCandidate> byRackOutThenRaw = (a, b) -> {
            boolean aOut = a.leaveRack.isEmpty();
            boolean bOut = b.leaveRack.isEmpty();
            if (aOut != bOut) return Boolean.compare(bOut, aOut);
            int rawCmp = Integer.compare(b.rawScore, a.rawScore);
            if (rawCmp != 0) return rawCmp;
            int eqCmp = Double.compare(b.heuristicEquity, a.heuristicEquity);
            if (eqCmp != 0) return eqCmp;
            return Integer.compare(b.placements.size(), a.placements.size());
        };

        plays.sort(byRackOutThenRaw);

        if (plays.size() <= cap) {
            return plays;
        }

        // Keep top (cap - 2) by Rack-out/rawScore plus up to 2 top heuristicEquity moves (for defensive/blocking plays)
        int primarySlots = Math.max(1, cap - 2);
        List<MoveCandidate> selected = new ArrayList<>(cap);
        Set<MoveCandidate> added = Collections.newSetFromMap(new IdentityHashMap<>());

        for (int i = 0; i < Math.min(primarySlots, plays.size()); i++) {
            MoveCandidate c = plays.get(i);
            if (added.add(c)) {
                selected.add(c);
            }
        }

        List<MoveCandidate> byEquity = new ArrayList<>(plays);
        byEquity.sort((a, b) -> {
            int eqCmp = Double.compare(b.heuristicEquity, a.heuristicEquity);
            return (eqCmp != 0) ? eqCmp : Integer.compare(b.rawScore, a.rawScore);
        });
        for (MoveCandidate c : byEquity) {
            if (selected.size() >= cap) break;
            if (added.add(c)) {
                selected.add(c);
            }
        }

        for (MoveCandidate c : plays) {
            if (selected.size() >= cap) break;
            if (added.add(c)) {
                selected.add(c);
            }
        }

        // Final ordering: Rack-out first, then highest rawScore
        selected.sort(byRackOutThenRaw);
        return selected;
    }

    private static void applyMove(Board board, SearchMove mv) {
        for (int i = 0; i < mv.count; i++) {
            Tile placed = new Tile(mv.types[i], mv.faces[i], mv.scores[i]);
            placed.setChosenValue(mv.chosenValues[i]);
            board.placeTile(mv.rows[i], mv.cols[i], placed);
        }
    }

    private static void undoMove(Board board, SearchMove mv) {
        for (int i = 0; i < mv.count; i++) {
            board.placeTile(mv.rows[i], mv.cols[i], null);
        }
    }

    private static List<Tile> removeTilesForMove(List<Tile> rack, SearchMove mv) {
        int n = rack.size();
        boolean[] used = new boolean[n];
        for (int i = 0; i < mv.count; i++) {
            Tile.Type targetType = mv.types[i];
            String targetFace = mv.faces[i];
            int targetScore = mv.scores[i];
            for (int j = 0; j < n; j++) {
                if (used[j]) continue;
                Tile t = rack.get(j);
                if (t.getType() == targetType
                        && t.getScore() == targetScore
                        && Objects.equals(t.getFaceValue(), targetFace)) {
                    used[j] = true;
                    break;
                }
            }
        }
        List<Tile> next = new ArrayList<>(Math.max(0, n - mv.count));
        for (int j = 0; j < n; j++) {
            if (!used[j]) {
                next.add(rack.get(j));
            }
        }
        return next;
    }

    private static MoveCandidate remapCandidateToLiveRack(MoveCandidate copyCand,
                                                          IdentityHashMap<Tile, Tile> copyToLive) {
        if (copyCand.actionType != MoveCandidate.ACTION_PLAY) {
            List<Tile> liveLeave = new ArrayList<>(copyCand.leaveRack.size());
            for (Tile t : copyCand.leaveRack) {
                liveLeave.add(copyToLive.getOrDefault(t, t));
            }
            return MoveCandidate.pass(liveLeave, copyCand.heuristicEquity);
        }

        List<PlacementRecord> livePlacements = new ArrayList<>(copyCand.placements.size());
        for (PlacementRecord p : copyCand.placements) {
            Tile liveTile = copyToLive.get(p.tile);
            livePlacements.add(new PlacementRecord(p.row, p.col, (liveTile != null) ? liveTile : p.tile));
        }

        List<Tile> liveLeave = new ArrayList<>(copyCand.leaveRack.size());
        for (Tile t : copyCand.leaveRack) {
            liveLeave.add(copyToLive.getOrDefault(t, t));
        }

        return MoveCandidate.play(
                livePlacements,
                new ArrayList<>(copyCand.chosenValues),
                liveLeave,
                copyCand.rawScore,
                copyCand.heuristicEquity,
                copyCand.previewText
        );
    }

    private static int deadlockSpread(int myScore, int oppScore, List<Tile> myRack, List<Tile> oppRack) {
        return (myScore - oppScore) - sumRackScore(myRack) + sumRackScore(oppRack);
    }

    private static double terminalUtility(int finalSpread) {
        if (finalSpread > 0) return WIN_BONUS + finalSpread;
        if (finalSpread < 0) return -WIN_BONUS + finalSpread;
        return 0.0;
    }

    private static double nonTerminalEval(int myScore, int oppScore,
                                          List<Tile> myRack, List<Tile> oppRack,
                                          boolean isMaxTurn) {
        double estSpread = (myScore - oppScore) - sumRackScore(myRack) + sumRackScore(oppRack);
        double tempo = (oppRack.size() - myRack.size()) * 1.5 + (isMaxTurn ? 1.5 : -1.5);
        double raw = estSpread + tempo;
        if (raw > NON_TERMINAL_CAP) return NON_TERMINAL_CAP;
        if (raw < -NON_TERMINAL_CAP) return -NON_TERMINAL_CAP;
        return raw;
    }

    private static double extractDisplaySpread(double utility) {
        if (utility > NON_TERMINAL_CAP) return utility - WIN_BONUS;
        if (utility < -NON_TERMINAL_CAP) return utility + WIN_BONUS;
        return utility;
    }

    public static int sumRackScore(List<Tile> rack) {
        int sum = 0;
        if (rack != null) {
            for (Tile t : rack) sum += t.getScore();
        }
        return sum;
    }

    private static String buildStateKey(Board board, List<Tile> activeRack) {
        StringBuilder sb = new StringBuilder(192);
        for (int r = 0; r < 15; r++) {
            for (int c = 0; c < 15; c++) {
                Tile t = board.getTileAt(r, c);
                if (t != null) {
                    sb.append(r).append(',').append(c).append(':')
                            .append(t.getEffectiveValue()).append('#').append(t.getScore()).append(';');
                }
            }
        }
        sb.append('|');
        String[] rackKeys = new String[activeRack.size()];
        for (int i = 0; i < activeRack.size(); i++) {
            Tile t = activeRack.get(i);
            rackKeys[i] = t.getFaceValue() + "#" + t.getScore();
        }
        Arrays.sort(rackKeys);
        for (String rk : rackKeys) {
            sb.append(rk).append(',');
        }
        return sb.toString();
    }

    /**
     * Derives the exact opponent rack when tilesInBag == 0 by subtracting all board tiles
     * and myRack tiles from the standard 100-tile A-Math distribution.
     */
    public static List<Tile> deriveOpponentRack(Board board, List<Tile> myRack) {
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

        List<Tile> unseen = new ArrayList<>(8);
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

    private static List<Tile> deepCloneRack(List<Tile> src) {
        List<Tile> copy = new ArrayList<>(src.size());
        for (Tile t : src) {
            copy.add(new Tile(t.getType(), t.getFaceValue(), t.getScore()));
        }
        return copy;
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
