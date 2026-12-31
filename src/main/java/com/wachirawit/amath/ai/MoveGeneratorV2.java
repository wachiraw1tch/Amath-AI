package com.wachirawit.amath.ai;

import com.wachirawit.amath.engine.EquationValidator;
import com.wachirawit.amath.engine.ScoreCalculator;
import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.CellType;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.util.*;

/**
 * High-speed V2 move candidate generator for A-Math.
 * Reuses HeuristicBot's 6-bit multiset RackProfile, rational arithmetic evaluator,
 * anchor/extension searches, commutative multiplier optimizer, V2 rack leave, and defensive penalty,
 * while fixing multi-anchor bridge bugs and generating rich EXCHANGE candidates alongside PLAY moves.
 */
public class MoveGeneratorV2 {

    private static final long RAT_OFFSET = 100_000_000L;
    private static final long DEN_MASK = (1L << 21) - 1L;
    private static final long ZERO_KEY = encodeRational(0, 1);
    private static final long ONE_KEY = encodeRational(1, 1);

    private static final String[] BLANK_ALL_CHOICES = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "+", "-", "x", "÷"};
    private static final String[] BLANK_NUM_CHOICES = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "0"};

    // =========================================================================
    // INTERNAL DATA STRUCTURES
    // =========================================================================
    private static class RackProfile {
        final int numRackTypes;
        final int boardTypeId;
        final Tile[] sampleTile;
        final int[][] indicesByType;
        final int[] countByType;
        final long rackPadMask;
        final long rackCheckMask;
        final long anchorPadMask;
        final long anchorCheckMask;
        final long boardBitMask;

        RackProfile(List<Tile> rack) {
            Map<String, List<Integer>> map = new LinkedHashMap<>();
            for (int i = 0; i < rack.size(); i++) {
                if (rack.get(i).getType() != Tile.Type.BLANK) {
                    map.computeIfAbsent(rack.get(i).getFaceValue(), k -> new ArrayList<>()).add(i);
                }
            }
            for (int i = 0; i < rack.size(); i++) {
                if (rack.get(i).getType() == Tile.Type.BLANK) {
                    map.computeIfAbsent(rack.get(i).getFaceValue(), k -> new ArrayList<>()).add(i);
                }
            }

            this.numRackTypes = map.size();
            this.boardTypeId = numRackTypes;
            this.sampleTile = new Tile[numRackTypes];
            this.indicesByType = new int[numRackTypes][];
            this.countByType = new int[numRackTypes];

            long rPad = 0L, rChk = 0L;
            int tId = 0;
            for (List<Integer> idxs : map.values()) {
                sampleTile[tId] = rack.get(idxs.get(0));
                countByType[tId] = idxs.size();
                indicesByType[tId] = new int[idxs.size()];
                for (int k = 0; k < idxs.size(); k++) indicesByType[tId][k] = idxs.get(k);

                int shift = tId * 6;
                rChk |= (32L << shift);
                rPad |= ((31L - idxs.size()) << shift);
                tId++;
            }

            this.rackPadMask = rPad;
            this.rackCheckMask = rChk;
            int bShift = boardTypeId * 6;
            this.boardBitMask = 1L << bShift;
            this.anchorCheckMask = rChk | (32L << bShift);
            this.anchorPadMask = rPad | (30L << bShift);
        }

        boolean fitsRack(long combinedFreq) {
            return ((combinedFreq + rackPadMask) & rackCheckMask) == 0L;
        }

        boolean fitsWithAnchor(long combinedFreq) {
            return ((combinedFreq + anchorPadMask) & anchorCheckMask) == 0L;
        }

        long unitMask(int typeId) {
            return 1L << (typeId * 6);
        }
    }

    private static class Expr {
        final String[] tokens;
        final int[] typeIds;
        final String[] chosenVals;
        final long freqMask;
        final int rackCount;
        final int baseScore;
        final int boardPos;
        final long rationalKey;

        Expr(String[] tokens, int[] typeIds, String[] chosenVals, long freqMask,
             int rackCount, int baseScore, int boardPos, long rationalKey) {
            this.tokens = tokens;
            this.typeIds = typeIds;
            this.chosenVals = chosenVals;
            this.freqMask = freqMask;
            this.rackCount = rackCount;
            this.baseScore = baseScore;
            this.boardPos = boardPos;
            this.rationalKey = rationalKey;
        }
    }

    private static class EquationPlan {
        final String[] tokens;
        final int[] typeIds;
        final String[] chosenVals;
        final int anchorPos;
        final int rackTilesUsed;
        final int baseScore;
        final String text;

        EquationPlan(String[] tokens, int[] typeIds, String[] chosenVals,
                     int anchorPos, int rackTilesUsed, int baseScore, String text) {
            this.tokens = tokens;
            this.typeIds = typeIds;
            this.chosenVals = chosenVals;
            this.anchorPos = anchorPos;
            this.rackTilesUsed = rackTilesUsed;
            this.baseScore = baseScore;
            this.text = text;
        }
    }

    private static class AnchorSpot {
        final int r, c;
        final boolean isHorizontal;
        final String effectiveVal;
        final Tile boardTile;
        final int bonusPotential;

        AnchorSpot(int r, int c, boolean isHorizontal, String effectiveVal, Tile boardTile, int bonusPotential) {
            this.r = r;
            this.c = c;
            this.isHorizontal = isHorizontal;
            this.effectiveVal = effectiveVal;
            this.boardTile = boardTile;
            this.bonusPotential = bonusPotential;
        }
    }

    private static class BoardEqLine {
        final boolean isHoriz;
        final int fixed;
        final int start;
        final int end;
        final List<String> allTokens;
        final List<String> leftTokens;
        final List<String> rightTokens;
        final int eqCount;
        final long valueKey;

        BoardEqLine(boolean isHoriz, int fixed, int start, int end,
                    List<String> allTokens, List<String> leftTokens, List<String> rightTokens,
                    int eqCount, long valueKey) {
            this.isHoriz = isHoriz;
            this.fixed = fixed;
            this.start = start;
            this.end = end;
            this.allTokens = allTokens;
            this.leftTokens = leftTokens;
            this.rightTokens = rightTokens;
            this.eqCount = eqCount;
            this.valueKey = valueKey;
        }
    }

    private static class BridgeLineTask {
        final boolean isHoriz;
        final int fixed;
        final List<Integer> occupied;
        final int[] emptyPrefix; // emptyPrefix[i] = count of empty cells in [0..i-1]
        final boolean hasBoardEquals;
        final int open3E;
        final int open2E;
        final int priority;

        BridgeLineTask(boolean isHoriz, int fixed, List<Integer> occupied, int[] emptyPrefix,
                       boolean hasBoardEquals, int open3E, int open2E, int priority) {
            this.isHoriz = isHoriz;
            this.fixed = fixed;
            this.occupied = occupied;
            this.emptyPrefix = emptyPrefix;
            this.hasBoardEquals = hasBoardEquals;
            this.open3E = open3E;
            this.open2E = open2E;
            this.priority = priority;
        }

        int emptyCountInRange(int fromInclusive, int toInclusive) {
            if (fromInclusive > toInclusive) return 0;
            return emptyPrefix[toInclusive + 1] - emptyPrefix[fromInclusive];
        }
    }

    private static class RawPlayMove {
        final List<PlacementRecord> placements;
        final List<String> chosenValues;
        final int rawScore;
        final double equity;
        final String eqText;

        RawPlayMove(List<PlacementRecord> placements, List<String> chosenValues,
                    int rawScore, double equity, String eqText) {
            this.placements = placements;
            this.chosenValues = chosenValues;
            this.rawScore = rawScore;
            this.equity = equity;
            this.eqText = eqText;
        }
    }

    private static class PlacedSlot {
        final int row, col;
        final Tile tile;
        final String chosenVal;
        final String effVal;

        PlacedSlot(int row, int col, Tile tile, String chosenVal) {
            this.row = row;
            this.col = col;
            this.tile = tile;
            this.chosenVal = chosenVal;
            this.effVal = (chosenVal != null) ? chosenVal : tile.getFaceValue();
        }
    }

    // =========================================================================
    // PUBLIC ENTRY POINT
    // =========================================================================
    public List<MoveCandidate> generateCandidates(Board board, List<Tile> rack, int tilesInBag, long timeBudgetMs) {
        if (board == null || rack == null) {
            return Collections.emptyList();
        }
        if (rack.isEmpty()) {
            List<MoveCandidate> passOnly = new ArrayList<>();
            passOnly.add(MoveCandidate.pass(Collections.emptyList(), 0.0));
            return passOnly;
        }

        // Preserve original chosenValues on rack tiles and operate on a working copy of board
        // so neither board nor rack is mutated when generateCandidates returns.
        String[] origRackChosen = new String[rack.size()];
        for (int i = 0; i < rack.size(); i++) {
            origRackChosen[i] = rack.get(i).getChosenValue();
        }
        Board workBoard = board.copy();

        try {
            long startTime = System.currentTimeMillis();
            long budget = Math.max(10L, timeBudgetMs);
            long deadline = startTime + budget;
            boolean isFirstTurn = workBoard.isEmpty();

            RackProfile profile = new RackProfile(rack);
            List<RawPlayMove> rawPlayMoves = new ArrayList<>();

            int maxRackExprs = (budget >= 400) ? 18000 : 3500;
            Map<Long, List<Expr>> rackOnlyExprs = generateExpressions(profile, null, maxRackExprs, deadline, budget);

            if (isFirstTurn) {
                List<EquationPlan> plans = buildEquationsFromMap(profile, null, rackOnlyExprs, rackOnlyExprs, deadline);
                int tested = 0;
                for (EquationPlan plan : plans) {
                    if (System.currentTimeMillis() > deadline || ++tested > 600) break;
                    for (int offset = 0; offset < plan.tokens.length; offset++) {
                        RawPlayMove mv = tryPlacePlan(workBoard, rack, profile, plan, 7, 7 - offset, true, -1, tilesInBag);
                        if (mv != null) {
                            rawPlayMoves.add(mv);
                        }
                    }
                }
            } else {
                // 1. Single-anchor search prioritized by line multiplier potential
                List<AnchorSpot> anchors = findPrioritizedAnchors(workBoard);
                Map<String, List<AnchorSpot>> grouped = new LinkedHashMap<>();
                for (AnchorSpot a : anchors) {
                    grouped.computeIfAbsent(a.effectiveVal, k -> new ArrayList<>()).add(a);
                }

                List<Integer> eqTypes = getEqualsTypeIds(profile);
                long anchorDeadline = startTime + (long) (budget * 0.55);
                int maxAnchorExprs = (budget >= 400) ? 6500 : 1500;

                for (Map.Entry<String, List<AnchorSpot>> entry : grouped.entrySet()) {
                    if (System.currentTimeMillis() > anchorDeadline) break;

                    String face = entry.getKey();
                    List<AnchorSpot> spots = entry.getValue();
                    Tile sampleBoardTile = spots.get(0).boardTile;
                    List<EquationPlan> plans;

                    if (face.equals("=")) {
                        plans = buildEquationsThroughBoardEquals(profile, rackOnlyExprs, anchorDeadline);
                    } else if (eqTypes.isEmpty()) {
                        // Cannot form a new single-anchor equation without '=' or BLANK in rack
                        continue;
                    } else if (isOperatorStr(face)) {
                        plans = buildEquationsThroughBoardOperator(profile, sampleBoardTile, rackOnlyExprs, anchorDeadline);
                    } else {
                        Map<Long, List<Expr>> exprsUsingBoard = generateExpressions(profile, sampleBoardTile, maxAnchorExprs, anchorDeadline, budget);
                        plans = buildEquationsFromMap(profile, sampleBoardTile, exprsUsingBoard, rackOnlyExprs, anchorDeadline);
                    }

                    for (AnchorSpot spot : spots) {
                        if (System.currentTimeMillis() > anchorDeadline) break;
                        int testedForSpot = 0;
                        for (EquationPlan plan : plans) {
                            if (++testedForSpot > 280) break;
                            int startR = spot.isHorizontal ? spot.r : spot.r - plan.anchorPos;
                            int startC = spot.isHorizontal ? spot.c - plan.anchorPos : spot.c;

                            RawPlayMove mv = tryPlacePlan(workBoard, rack, profile, plan, startR, startC, spot.isHorizontal, plan.anchorPos, tilesInBag);
                            if (mv != null) {
                                rawPlayMoves.add(mv);
                            }
                        }
                    }
                }

                // 2. Existing board equation extensions & transformations
                List<BoardEqLine> existingLines = scanBoardEquations(workBoard);
                if (!existingLines.isEmpty()) {
                    searchEqualsExtensions(workBoard, rack, profile, existingLines, rackOnlyExprs, tilesInBag, rawPlayMoves);
                    searchArithmeticExtensions(workBoard, rack, profile, existingLines, rackOnlyExprs, tilesInBag, deadline, budget, rawPlayMoves);
                    searchMultiplicativeIdentityExtensions(workBoard, rack, profile, existingLines, rackOnlyExprs, tilesInBag, deadline, rawPlayMoves);
                    searchBalancedTwoEndedExtensions(workBoard, rack, profile, existingLines, rackOnlyExprs, tilesInBag, deadline, rawPlayMoves);
                    searchLeftPrefixAndBridgeExtensions(workBoard, rack, profile, existingLines, rackOnlyExprs, tilesInBag, deadline, rawPlayMoves);
                    searchEquationTransformations(workBoard, rack, profile, existingLines, rackOnlyExprs, tilesInBag, deadline, rawPlayMoves);
                }

                // 3. Fixed Multi-Anchor Bridge Search (runs even without '=' in rack!)
                searchMultiAnchorBridges(workBoard, rack, profile, rackOnlyExprs, tilesInBag, deadline, budget, rawPlayMoves);
            }

            // 4. Priority 4: Deduplicate BEFORE sorting/slicing Top-K for commutative optimizer
            if (!rawPlayMoves.isEmpty()) {
                rawPlayMoves = deduplicateRawPlayMoves(rack, rawPlayMoves);
                rawPlayMoves.sort((a, b) -> {
                    int cmp = Double.compare(b.equity, a.equity);
                    return (cmp != 0) ? cmp : Integer.compare(b.rawScore, a.rawScore);
                });
                optimizeTopCandidateMoves(workBoard, rack, rawPlayMoves, tilesInBag);
            }

            // 5. Final canonical deduplication of PLAY moves -> MoveCandidate DTOs
            Map<String, MoveCandidate> dedupedPlays = new LinkedHashMap<>();
            for (RawPlayMove mv : rawPlayMoves) {
                MoveCandidate cand = toPlayCandidate(rack, mv);
                String sig = buildCanonicalPlaySignature(cand.placements, cand.chosenValues, cand.leaveRack);
                MoveCandidate existing = dedupedPlays.get(sig);
                if (existing == null
                        || cand.heuristicEquity > existing.heuristicEquity
                        || (cand.heuristicEquity == existing.heuristicEquity && cand.rawScore > existing.rawScore)) {
                    dedupedPlays.put(sig, cand);
                }
            }

            List<MoveCandidate> allCandidates = new ArrayList<>(dedupedPlays.values());

            // 6. Generate multiple EXCHANGE candidates when tilesInBag >= 5
            if (tilesInBag >= 5) {
                allCandidates.addAll(generateExchangeCandidates(rack, tilesInBag, isFirstTurn));
            } else {
                // Include PASS fallback when exchange is unavailable
                double passEq = evaluateKeptCoreEquity(rack, 0, tilesInBag) - 10.0;
                allCandidates.add(MoveCandidate.pass(new ArrayList<>(rack), passEq));
            }

            if (allCandidates.isEmpty()) {
                allCandidates.add(MoveCandidate.pass(new ArrayList<>(rack), -20.0));
            }

            // 7. Sort all candidates descending by heuristicEquity, then rawScore, then actionType
            allCandidates.sort((a, b) -> {
                int cmp = Double.compare(b.heuristicEquity, a.heuristicEquity);
                if (cmp != 0) return cmp;
                cmp = Integer.compare(b.rawScore, a.rawScore);
                if (cmp != 0) return cmp;
                return Integer.compare(b.actionType, a.actionType);
            });

            return allCandidates;
        } finally {
            for (int i = 0; i < rack.size(); i++) {
                rack.get(i).setChosenValue(origRackChosen[i]);
            }
        }
    }

    private MoveCandidate toPlayCandidate(List<Tile> rack, RawPlayMove mv) {
        // Order placements and matching chosenValues in reading order (row, then col)
        int n = mv.placements.size();
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) order[i] = i;
        Arrays.sort(order, (i, j) -> {
            PlacementRecord a = mv.placements.get(i);
            PlacementRecord b = mv.placements.get(j);
            int rCmp = Integer.compare(a.row, b.row);
            return (rCmp != 0) ? rCmp : Integer.compare(a.col, b.col);
        });

        List<PlacementRecord> sortedPlacements = new ArrayList<>(n);
        List<String> sortedChosen = new ArrayList<>(n);
        Set<Tile> usedIdentity = Collections.newSetFromMap(new IdentityHashMap<>());

        for (int idx : order) {
            PlacementRecord p = mv.placements.get(idx);
            sortedPlacements.add(p);
            sortedChosen.add(mv.chosenValues.get(idx));
            usedIdentity.add(p.tile);
        }

        List<Tile> leaveRack = new ArrayList<>(Math.max(0, rack.size() - n));
        for (Tile t : rack) {
            if (!usedIdentity.contains(t)) {
                leaveRack.add(t);
            }
        }

        return MoveCandidate.play(sortedPlacements, sortedChosen, leaveRack, mv.rawScore, mv.equity, mv.eqText);
    }

    private List<RawPlayMove> deduplicateRawPlayMoves(List<Tile> rack, List<RawPlayMove> rawMoves) {
        Map<String, RawPlayMove> bestBySig = new LinkedHashMap<>(rawMoves.size());
        for (RawPlayMove mv : rawMoves) {
            MoveCandidate tmp = toPlayCandidate(rack, mv);
            String sig = buildCanonicalPlaySignature(tmp.placements, tmp.chosenValues, tmp.leaveRack);
            RawPlayMove existing = bestBySig.get(sig);
            if (existing == null
                    || mv.equity > existing.equity
                    || (mv.equity == existing.equity && mv.rawScore > existing.rawScore)) {
                bestBySig.put(sig, mv);
            }
        }
        return new ArrayList<>(bestBySig.values());
    }

    /**
     * Canonical placement signature: sorted (row, col, effectiveVal) + sorted leaveRack (face, score).
     * Collapses exact duplicates as well as redundant same-effectiveVal tile swaps on normal cells,
     * ensuring strictly unique (row, col, tileFace, chosenValue, tileScore) and (row, col, effectiveVal, tileScore)
     * signatures while keeping the highest-equity / highest-rawScore tile assignment.
     */
    private String buildCanonicalPlaySignature(List<PlacementRecord> sortedPlacements,
                                               List<String> sortedChosen,
                                               List<Tile> leaveRack) {
        StringBuilder sb = new StringBuilder(sortedPlacements.size() * 12 + 24);
        for (int i = 0; i < sortedPlacements.size(); i++) {
            PlacementRecord p = sortedPlacements.get(i);
            String ch = sortedChosen.get(i);
            String eff = (ch != null) ? ch : p.tile.getFaceValue();
            sb.append(p.row).append(',').append(p.col).append(':').append(eff).append(';');
        }
        if (leaveRack != null && !leaveRack.isEmpty()) {
            String[] leaveKeys = new String[leaveRack.size()];
            for (int i = 0; i < leaveRack.size(); i++) {
                Tile t = leaveRack.get(i);
                leaveKeys[i] = t.getFaceValue() + "#" + t.getScore();
            }
            Arrays.sort(leaveKeys);
            sb.append('|');
            for (String lk : leaveKeys) sb.append(lk).append(',');
        }
        return sb.toString();
    }

    // =========================================================================
    // 1. MULTISET EXPRESSION GENERATOR
    // =========================================================================
    private Map<Long, List<Expr>> generateExpressions(RackProfile profile, Tile boardTile,
                                                      int maxExprs, long deadline, long timeBudgetMs) {
        boolean requireBoard = (boardTile != null);
        int totalTypes = profile.numRackTypes + (requireBoard ? 1 : 0);
        int[] remCount = new int[totalTypes];
        for (int i = 0; i < profile.numRackTypes; i++) remCount[i] = profile.countByType[i];
        if (requireBoard) remCount[profile.boardTypeId] = 1;

        Map<Long, List<Expr>> rawByValue = new HashMap<>();
        int[] countHolder = {0};

        int maxLen = (timeBudgetMs >= 400 || boardTile == null) ? 6 : 5;
        String[] tokBuf = new String[maxLen];
        int[] typeBuf = new int[maxLen];
        String[] chosenBuf = new String[maxLen];

        int[] lenBudget = (timeBudgetMs >= 400)
                ? new int[]{0, 200, 800, 2000, 3500, 4500, 5000}
                : new int[]{0, 100, 300, 700, 1000, 1200, 1200};

        for (int targetLen = 1; targetLen <= maxLen; targetLen++) {
            if (System.currentTimeMillis() > deadline) break;
            countHolder[0] = 0;
            int budgetForLen = Math.min(maxExprs, lenBudget[targetLen]);
            genExprDfs(profile, boardTile, requireBoard, remCount,
                    0, targetLen, tokBuf, typeBuf, chosenBuf,
                    0L, 0, 0, -1,
                    true, true, 0, false, false, false, false,
                    rawByValue, countHolder, budgetForLen, deadline);
        }

        int[] perLenCap = {0, 14, 16, 22, 24, 28, 22};
        Map<Long, List<Expr>> pruned = new HashMap<>();

        for (Map.Entry<Long, List<Expr>> entry : rawByValue.entrySet()) {
            List<Expr> all = entry.getValue();
            @SuppressWarnings("unchecked")
            List<Expr>[] byLen = new List[maxLen + 1];
            for (int l = 1; l <= maxLen; l++) byLen[l] = new ArrayList<>();
            for (Expr e : all) if (e.tokens.length <= maxLen) byLen[e.tokens.length].add(e);

            List<Expr> kept = new ArrayList<>();
            for (int l = maxLen; l >= 1; l--) {
                List<Expr> bl = byLen[l];
                if (bl.isEmpty()) continue;
                bl.sort((a, b) -> Integer.compare(b.baseScore, a.baseScore));
                Set<Long> seenMasks = new HashSet<>();
                int added = 0, cap = perLenCap[l];
                for (Expr e : bl) {
                    int maxS = -1, minS = 99, maxPos = 0, minPos = 0;
                    for (int k = 0; k < e.typeIds.length; k++) {
                        int tId = e.typeIds[k];
                        int sc = (requireBoard && tId == profile.boardTypeId)
                                ? boardTile.getScore()
                                : profile.sampleTile[tId].getScore();
                        if (sc > maxS) { maxS = sc; maxPos = k; }
                        if (sc < minS) { minS = sc; minPos = k; }
                    }
                    long posSig = (maxS >= 3 || minS == 0) ? (((long) maxPos << 3) | minPos) : 0L;
                    long uniqueKey = e.freqMask ^ (posSig * 0x9E3779B97F4A7C15L);
                    if (e.tokens[0].equals("-")) uniqueKey ^= 0x517CC1B727220A95L;
                    if (requireBoard) uniqueKey ^= ((long) (e.boardPos + 1) * 0xBF58476D1CE4E5B9L);

                    if (seenMasks.add(uniqueKey)) {
                        kept.add(e);
                        if (++added >= cap) break;
                    }
                }
            }
            if (!kept.isEmpty()) pruned.put(entry.getKey(), kept);
        }
        return pruned;
    }

    private void genExprDfs(RackProfile profile, Tile boardTile, boolean requireBoard, int[] remCount,
                            int depth, int targetLen, String[] tokBuf, int[] typeBuf, String[] chosenBuf,
                            long freqMask, int rackCount, int baseScore, int boardPos,
                            boolean lastWasOp, boolean atStart, int digitStreak,
                            boolean curTwoDigit, boolean curIsZero, boolean lastUnaryMinus, boolean lastDiv,
                            Map<Long, List<Expr>> byValue, int[] countHolder, int maxExprs, long deadline) {

        if (countHolder[0] >= maxExprs) return;
        if ((countHolder[0] & 255) == 0 && System.currentTimeMillis() > deadline) return;

        if (depth == targetLen) {
            if (lastWasOp || (requireBoard && boardPos == -1)) return;
            long key = evaluateRational(tokBuf, targetLen);
            if (key == Long.MIN_VALUE) return;

            byValue.computeIfAbsent(key, k -> new ArrayList<>()).add(new Expr(
                    Arrays.copyOf(tokBuf, targetLen),
                    Arrays.copyOf(typeBuf, targetLen),
                    Arrays.copyOf(chosenBuf, targetLen),
                    freqMask, rackCount, baseScore, boardPos, key
            ));
            countHolder[0]++;
            return;
        }

        int startType = (requireBoard && boardPos == -1 && depth == targetLen - 1) ? profile.boardTypeId : 0;
        int endType = requireBoard ? profile.boardTypeId : (profile.numRackTypes - 1);

        for (int tId = startType; tId <= endType; tId++) {
            if (remCount[tId] <= 0) continue;

            boolean isBoard = requireBoard && (tId == profile.boardTypeId);
            Tile t = isBoard ? boardTile : profile.sampleTile[tId];

            if (!isBoard && t.getType() == Tile.Type.EQUALS) continue;
            if (isBoard && t.getEffectiveValue().equals("=")) continue;

            String[] choices = isBoard
                    ? new String[]{t.getEffectiveValue()}
                    : getExprChoices(t, lastWasOp);

            for (String val : choices) {
                int[] ns = transitionExprSyntax(val, lastWasOp, atStart, digitStreak, curTwoDigit, curIsZero, lastUnaryMinus, lastDiv);
                if (ns == null) continue;
                if (depth == targetLen - 1 && ns[0] == 1) continue;

                remCount[tId]--;
                tokBuf[depth] = val;
                typeBuf[depth] = tId;
                chosenBuf[depth] = (!isBoard && isSpecialTile(t)) ? val : null;

                genExprDfs(profile, boardTile, requireBoard, remCount,
                        depth + 1, targetLen, tokBuf, typeBuf, chosenBuf,
                        freqMask + profile.unitMask(tId),
                        isBoard ? rackCount : rackCount + 1,
                        baseScore + t.getScore(),
                        isBoard ? depth : boardPos,
                        ns[0] == 1, false, ns[1], ns[2] == 1, ns[3] == 1, ns[4] == 1, ns[5] == 1,
                        byValue, countHolder, maxExprs, deadline);

                remCount[tId]++;
                if (countHolder[0] >= maxExprs) return;
            }
        }
    }

    private String[] getExprChoices(Tile t, boolean lastWasOp) {
        String face = t.getFaceValue();
        if (face.equals("+/-")) return new String[]{"+", "-"};
        if (face.equals("x/÷") || face.equals("×/÷")) return new String[]{"x", "÷"};
        if (t.getType() == Tile.Type.BLANK || face.isEmpty()) {
            return lastWasOp ? BLANK_NUM_CHOICES : BLANK_ALL_CHOICES;
        }
        return new String[]{face};
    }

    private boolean isSpecialTile(Tile t) {
        String f = t.getFaceValue();
        return t.getType() == Tile.Type.BLANK || f.isEmpty() || f.equals("+/-") || f.equals("x/÷") || f.equals("×/÷");
    }

    private int[] transitionExprSyntax(String val, boolean lastWasOp, boolean atStart,
                                       int digitStreak, boolean curTwoDigit, boolean curIsZero,
                                       boolean lastUnaryMinus, boolean lastDiv) {
        if (isOperatorStr(val)) {
            if (val.equals("-") && atStart && !lastUnaryMinus) return new int[]{1, 0, 0, 0, 1, 0};
            if (lastWasOp) return null;
            return new int[]{1, 0, 0, 0, 0, (val.equals("÷") || val.equals("/")) ? 1 : 0};
        }
        boolean isTwoDigit = val.length() >= 2;
        if (val.equals("0") && (lastUnaryMinus || lastDiv)) return null;
        if (digitStreak > 0 && (curTwoDigit || isTwoDigit || curIsZero || digitStreak >= 3)) return null;

        int nextZero = (digitStreak == 0 && val.equals("0")) ? 1 : 0;
        return new int[]{0, digitStreak + 1, (curTwoDigit || isTwoDigit) ? 1 : 0, nextZero, 0, 0};
    }

    private boolean isOperatorStr(String val) {
        return val.equals("+") || val.equals("-") || val.equals("x") || val.equals("*") || val.equals("÷") || val.equals("/");
    }

    // =========================================================================
    // 2. OPERATOR-ANCHOR & MEET-IN-THE-MIDDLE EQUATION BUILDERS
    // =========================================================================
    private List<EquationPlan> buildEquationsThroughBoardOperator(RackProfile profile, Tile boardTile,
                                                                  Map<Long, List<Expr>> rackExprs, long deadline) {
        String boardOp = boardTile.getEffectiveValue();
        List<Integer> eqTypes = getEqualsTypeIds(profile);
        if (eqTypes.isEmpty()) return Collections.emptyList();

        Map<Long, List<Expr>> negTailMap = null;
        if (boardOp.equals("-")) {
            negTailMap = new HashMap<>();
            for (List<Expr> bucket : rackExprs.values()) {
                for (Expr e : bucket) {
                    if (e.tokens[0].equals("-")) continue;
                    String[] pref = new String[e.tokens.length + 2];
                    pref[0] = "0";
                    pref[1] = "-";
                    System.arraycopy(e.tokens, 0, pref, 2, e.tokens.length);
                    long negKey = evaluateRational(pref, pref.length);
                    if (negKey != Long.MIN_VALUE) {
                        negTailMap.computeIfAbsent(negKey, k -> new ArrayList<>()).add(e);
                    }
                }
            }
            for (List<Expr> list : negTailMap.values()) {
                list.sort((a, b) -> {
                    int c = Integer.compare(b.rackCount, a.rackCount);
                    return (c != 0) ? c : Integer.compare(b.baseScore, a.baseScore);
                });
            }
        }

        List<Expr> shortExprs = new ArrayList<>();
        List<Expr> targetExprs = new ArrayList<>();
        for (List<Expr> bucket : rackExprs.values()) {
            for (Expr e : bucket) {
                if (e.tokens.length <= 2) shortExprs.add(e);
                if (e.tokens.length <= 3) targetExprs.add(e);
            }
        }
        shortExprs.sort((a, b) -> Integer.compare(b.baseScore, a.baseScore));
        targetExprs.sort((a, b) -> Integer.compare(b.baseScore, a.baseScore));
        if (shortExprs.size() > 120) shortExprs.subList(120, shortExprs.size()).clear();
        if (targetExprs.size() > 200) targetExprs.subList(200, targetExprs.size()).clear();

        List<EquationPlan> plans = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        for (int eqType : eqTypes) {
            long eqMask = profile.unitMask(eqType);
            int eqPts = profile.sampleTile[eqType].getScore();
            String eqChosen = (profile.sampleTile[eqType].getType() == Tile.Type.BLANK) ? "=" : null;

            for (Expr target : targetExprs) {
                if (System.currentTimeMillis() > deadline) break;
                long baseMask = target.freqMask + eqMask;
                if (!profile.fitsRack(baseMask)) continue;

                for (Expr side : shortExprs) {
                    long baseWithSide = baseMask + side.freqMask;
                    if (!profile.fitsRack(baseWithSide)) continue;

                    long[] neededKeys = computeNeededOperandKeys(boardOp, target.rationalKey, side.rationalKey);
                    for (int mode = 0; mode < 2; mode++) {
                        List<Expr> matches;
                        if (boardOp.equals("-") && mode == 1) {
                            long needNegKey = subRational(target.rationalKey, side.rationalKey);
                            if (needNegKey == Long.MIN_VALUE) continue;
                            matches = negTailMap.get(needNegKey);
                        } else {
                            long needKey = neededKeys[mode];
                            if (needKey == Long.MIN_VALUE) continue;
                            matches = rackExprs.get(needKey);
                        }
                        if (matches == null) continue;

                        int tried = 0;
                        for (Expr other : matches) {
                            if (!profile.fitsRack(baseWithSide + other.freqMask)) continue;
                            if (++tried > 16) break;

                            Expr left = (mode == 0) ? other : side;
                            Expr right = (mode == 0) ? side : other;

                            Expr combined = combineWithBoardOp(left, profile.boardTypeId, boardOp, boardTile.getScore(), right);
                            if (combined == null || combined.rationalKey != target.rationalKey) continue;

                            int usedRack = combined.rackCount + target.rackCount + 1;
                            int totalBase = combined.baseScore + target.baseScore + eqPts;

                            addPlanIfUnique(plans, seen, concatTwo(combined, eqType, eqChosen, target, usedRack, totalBase));
                            addPlanIfUnique(plans, seen, concatTwo(target, eqType, eqChosen, combined, usedRack, totalBase));
                        }
                    }
                }
            }
        }

        plans.sort((a, b) -> {
            int bingoCmp = Boolean.compare(b.rackTilesUsed == 8, a.rackTilesUsed == 8);
            if (bingoCmp != 0) return bingoCmp;
            return Integer.compare(b.baseScore + b.rackTilesUsed * 2, a.baseScore + a.rackTilesUsed * 2);
        });
        return plans;
    }

    private long[] computeNeededOperandKeys(String op, long target, long side) {
        long[] res = {Long.MIN_VALUE, Long.MIN_VALUE};
        if (op.equals("+")) {
            res[0] = subRational(target, side);
        } else if (op.equals("-")) {
            res[0] = addRational(target, side);
            res[1] = subRational(side, target);
        } else if (op.equals("x") || op.equals("*")) {
            res[0] = divRational(target, side);
        } else if (op.equals("÷") || op.equals("/")) {
            res[0] = mulRational(target, side);
            res[1] = divRational(side, target);
        }
        return res;
    }

    private Expr combineWithBoardOp(Expr left, int boardTypeId, String boardOp, int boardScore, Expr right) {
        if (right.tokens[0].equals("-")) return null;
        int n1 = left.tokens.length, n2 = right.tokens.length;
        int len = n1 + 1 + n2;
        if (len > 10) return null;

        String[] toks = new String[len];
        int[] tids = new int[len];
        String[] chs = new String[len];

        System.arraycopy(left.tokens, 0, toks, 0, n1);
        System.arraycopy(left.typeIds, 0, tids, 0, n1);
        System.arraycopy(left.chosenVals, 0, chs, 0, n1);

        toks[n1] = boardOp; tids[n1] = boardTypeId; chs[n1] = null;

        System.arraycopy(right.tokens, 0, toks, n1 + 1, n2);
        System.arraycopy(right.typeIds, 0, tids, n1 + 1, n2);
        System.arraycopy(right.chosenVals, 0, chs, n1 + 1, n2);

        long val = evaluateRational(toks, len);
        if (val == Long.MIN_VALUE) return null;

        return new Expr(toks, tids, chs, left.freqMask + right.freqMask,
                left.rackCount + right.rackCount, left.baseScore + right.baseScore + boardScore, n1, val);
    }

    private List<EquationPlan> buildEquationsFromMap(RackProfile profile, Tile boardTile,
                                                     Map<Long, List<Expr>> primaryMap,
                                                     Map<Long, List<Expr>> secondaryMap, long deadline) {
        boolean needBoard = (boardTile != null);
        List<Integer> eqTypes = getEqualsTypeIds(profile);
        if (eqTypes.isEmpty()) return Collections.emptyList();

        List<EquationPlan> plans = new ArrayList<>();
        Set<String> seenEqText = new HashSet<>();

        for (Map.Entry<Long, List<Expr>> entry : primaryMap.entrySet()) {
            if (System.currentTimeMillis() > deadline) break;
            List<Expr> list1 = entry.getValue();
            List<Expr> list2 = secondaryMap.get(entry.getKey());
            if (list2 == null || list2.isEmpty()) continue;

            boolean sameMap = (primaryMap == secondaryMap);
            int lim1 = Math.min(list1.size(), 80);
            int lim2 = Math.min(list2.size(), 80);

            for (int eqType : eqTypes) {
                long eqMask = profile.unitMask(eqType);
                int eqPts = profile.sampleTile[eqType].getScore();
                String eqChosen = (profile.sampleTile[eqType].getType() == Tile.Type.BLANK) ? "=" : null;

                for (int i = 0; i < lim1; i++) {
                    Expr e1 = list1.get(i);
                    long m1 = e1.freqMask + eqMask;
                    if (needBoard ? !profile.fitsWithAnchor(m1) : !profile.fitsRack(m1)) continue;

                    int jStart = sameMap ? i : 0;
                    for (int j = jStart; j < lim2; j++) {
                        Expr e2 = list2.get(j);
                        long combined = m1 + e2.freqMask;
                        if (needBoard ? !profile.fitsWithAnchor(combined) : !profile.fitsRack(combined)) continue;

                        int usedRack = e1.rackCount + e2.rackCount + 1;
                        int totalBase = e1.baseScore + e2.baseScore + eqPts;

                        addPlanIfUnique(plans, seenEqText, concatTwo(e1, eqType, eqChosen, e2, usedRack, totalBase));
                        if (!(sameMap && i == j)) {
                            addPlanIfUnique(plans, seenEqText, concatTwo(e2, eqType, eqChosen, e1, usedRack, totalBase));
                        }

                        if (usedRack <= 6) {
                            for (int eq2Type : eqTypes) {
                                long mWithEq2 = combined + profile.unitMask(eq2Type);
                                if (needBoard ? !profile.fitsWithAnchor(mWithEq2) : !profile.fitsRack(mWithEq2)) continue;
                                String eq2Chosen = (profile.sampleTile[eq2Type].getType() == Tile.Type.BLANK) ? "=" : null;
                                for (int k = 0; k < Math.min(lim2, 20); k++) {
                                    Expr e3 = list2.get(k);
                                    if (needBoard ? !profile.fitsWithAnchor(mWithEq2 + e3.freqMask) : !profile.fitsRack(mWithEq2 + e3.freqMask)) continue;
                                    int u3 = usedRack + e3.rackCount + 1;
                                    int b3 = totalBase + e3.baseScore + profile.sampleTile[eq2Type].getScore();
                                    addPlanIfUnique(plans, seenEqText, concatThree(e1, eqType, eqChosen, e2, eq2Type, eq2Chosen, e3, u3, b3));
                                }
                            }
                        }
                    }
                }
            }
        }

        plans.sort((a, b) -> {
            int bingoCmp = Boolean.compare(b.rackTilesUsed == 8, a.rackTilesUsed == 8);
            if (bingoCmp != 0) return bingoCmp;
            return Integer.compare(b.baseScore + b.rackTilesUsed * 2, a.baseScore + a.rackTilesUsed * 2);
        });
        return plans;
    }

    private List<EquationPlan> buildEquationsThroughBoardEquals(RackProfile profile, Map<Long, List<Expr>> rackExprs, long deadline) {
        List<EquationPlan> plans = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        for (List<Expr> bucket : rackExprs.values()) {
            if (System.currentTimeMillis() > deadline) break;
            int lim = Math.min(bucket.size(), 85);
            for (int i = 0; i < lim; i++) {
                Expr e1 = bucket.get(i);
                for (int j = i; j < lim; j++) {
                    Expr e2 = bucket.get(j);
                    if (!profile.fitsRack(e1.freqMask + e2.freqMask)) continue;

                    int usedRack = e1.rackCount + e2.rackCount;
                    int totalBase = e1.baseScore + e2.baseScore + 1;
                    addPlanIfUnique(plans, seen, concatTwoBoardEq(e1, profile.boardTypeId, e2, usedRack, totalBase));
                    if (i != j) {
                        addPlanIfUnique(plans, seen, concatTwoBoardEq(e2, profile.boardTypeId, e1, usedRack, totalBase));
                    }
                }
            }
        }

        plans.sort((a, b) -> {
            int bingoCmp = Boolean.compare(b.rackTilesUsed == 8, a.rackTilesUsed == 8);
            if (bingoCmp != 0) return bingoCmp;
            return Integer.compare(b.baseScore + b.rackTilesUsed * 2, a.baseScore + a.rackTilesUsed * 2);
        });
        return plans;
    }

    private List<Integer> getEqualsTypeIds(RackProfile profile) {
        List<Integer> eqTypes = new ArrayList<>();
        for (int t = 0; t < profile.numRackTypes; t++) {
            Tile.Type type = profile.sampleTile[t].getType();
            if (type == Tile.Type.EQUALS || type == Tile.Type.BLANK) eqTypes.add(t);
        }
        return eqTypes;
    }

    // =========================================================================
    // 3. EXISTING BOARD EQUATION EXTENSIONS & TRANSFORMATIONS
    // =========================================================================
    private List<BoardEqLine> scanBoardEquations(Board board) {
        List<BoardEqLine> lines = new ArrayList<>();
        for (boolean isHoriz : new boolean[]{true, false}) {
            for (int fixed = 0; fixed < 15; fixed++) {
                int i = 0;
                while (i < 15) {
                    if (isEmptyAt(board, isHoriz, fixed, i)) { i++; continue; }
                    int start = i;
                    List<String> all = new ArrayList<>(), left = new ArrayList<>(), right = new ArrayList<>();
                    int eqCount = 0;
                    while (i < 15 && !isEmptyAt(board, isHoriz, fixed, i)) {
                        String v = getTileAt(board, isHoriz, fixed, i).getEffectiveValue();
                        all.add(v);
                        if (v.equals("=")) { eqCount++; right.clear(); }
                        else if (eqCount == 0) left.add(v);
                        else right.add(v);
                        i++;
                    }
                    int end = i - 1;
                    if (eqCount >= 1 && !left.isEmpty() && !right.isEmpty() && (end - start + 1) >= 3) {
                        long valKey = evaluateRational(left.toArray(new String[0]), left.size());
                        if (valKey != Long.MIN_VALUE) {
                            lines.add(new BoardEqLine(isHoriz, fixed, start, end, all, left, right, eqCount, valKey));
                        }
                    }
                }
            }
        }
        return lines;
    }

    private void searchLeftPrefixAndBridgeExtensions(Board board, List<Tile> rack, RackProfile profile,
                                                     List<BoardEqLine> lines, Map<Long, List<Expr>> rackExprs,
                                                     int tilesInBag, long deadline, List<RawPlayMove> outMoves) {
        List<int[]> addSubOps = getAddSubTypeChoices(profile);
        List<int[]> mulDivOps = getMulDivTypeChoices(profile);

        List<Expr> factorExprs = new ArrayList<>();
        for (List<Expr> bucket : rackExprs.values()) {
            for (Expr e : bucket) {
                if (e.tokens.length <= 3 && !containsAddSub(e.tokens)) {
                    factorExprs.add(e);
                }
            }
        }
        if (factorExprs.size() > 80) factorExprs.subList(80, factorExprs.size()).clear();

        for (BoardEqLine line : lines) {
            if (System.currentTimeMillis() > deadline) break;
            if (line.eqCount != 1) continue;

            int leftEmpty = countEmptyRun(board, line.isHoriz, line.fixed, line.start - 1, -1);
            if (leftEmpty < 2) continue;

            List<long[]> scenarios = new ArrayList<>();
            scenarios.add(new long[]{line.valueKey, -1, 0, 0L});

            int gapPos = line.end + 1;
            if (gapPos + 1 < 15 && isEmptyAt(board, line.isHoriz, line.fixed, gapPos)
                    && !isEmptyAt(board, line.isHoriz, line.fixed, gapPos + 1)) {
                List<String> extraRight = new ArrayList<>();
                int p = gapPos + 1;
                while (p < 15 && !isEmptyAt(board, line.isHoriz, line.fixed, p)) {
                    extraRight.add(getTileAt(board, line.isHoriz, line.fixed, p).getEffectiveValue());
                    p++;
                }
                if (!extraRight.contains("=")) {
                    List<int[]> allOps = new ArrayList<>();
                    allOps.addAll(addSubOps);
                    allOps.addAll(mulDivOps);
                    for (int[] opC : allOps) {
                        String opStr = opCodeToStr(opC[1]);
                        List<String> merged = new ArrayList<>(line.rightTokens);
                        merged.add(opStr);
                        merged.addAll(extraRight);
                        long newTarget = evaluateRational(merged.toArray(new String[0]), merged.size());
                        if (newTarget != Long.MIN_VALUE) {
                            scenarios.add(new long[]{newTarget, opC[0], opC[1], profile.unitMask(opC[0])});
                        }
                    }
                }
            }

            long leftVal = evaluateRational(line.leftTokens.toArray(new String[0]), line.leftTokens.size());
            if (leftVal == Long.MIN_VALUE) continue;
            boolean leftIsSingleTerm = !containsAddSub(line.leftTokens.toArray(new String[0]));

            for (long[] sc : scenarios) {
                if (System.currentTimeMillis() > deadline) break;
                long targetKey = sc[0];
                int bridgeType = (int) sc[1];
                String bridgeOpStr = (bridgeType >= 0) ? opCodeToStr((int) sc[2]) : null;
                String bridgeChosen = (bridgeType >= 0 && isSpecialTile(profile.sampleTile[bridgeType])) ? bridgeOpStr : null;
                long bridgeMask = sc[3];

                List<int[]> allOps = new ArrayList<>();
                allOps.addAll(addSubOps);
                if (leftIsSingleTerm) allOps.addAll(mulDivOps);

                for (int[] opC : allOps) {
                    int opType = opC[0];
                    String opStr = opCodeToStr(opC[1]);
                    String opChosen = isSpecialTile(profile.sampleTile[opType]) ? opStr : null;
                    long opMask = profile.unitMask(opType);
                    if (!profile.fitsRack(bridgeMask + opMask)) continue;

                    long needKey = computeNeededOperandKeys(opStr, targetKey, leftVal)[0];
                    if (needKey == Long.MIN_VALUE) continue;
                    List<Expr> matches = rackExprs.get(needKey);
                    if (matches == null) continue;

                    int tried = 0;
                    for (Expr e1 : matches) {
                        if (e1.tokens.length + 1 > leftEmpty) continue;
                        if (!profile.fitsRack(bridgeMask + opMask + e1.freqMask)) continue;
                        if (++tried > 12) break;

                        int preLen = e1.tokens.length + 1;
                        int[] tids = new int[preLen]; String[] chs = new String[preLen]; String[] toks = new String[preLen];
                        System.arraycopy(e1.typeIds, 0, tids, 0, e1.tokens.length);
                        System.arraycopy(e1.chosenVals, 0, chs, 0, e1.tokens.length);
                        System.arraycopy(e1.tokens, 0, toks, 0, e1.tokens.length);
                        tids[preLen - 1] = opType; chs[preLen - 1] = opChosen; toks[preLen - 1] = opStr;

                        tryPlacePrefixAndBridge(board, rack, profile, line, tids, chs,
                                bridgeType, bridgeChosen, tilesInBag, outMoves);
                    }
                }

                if (leftIsSingleTerm && leftEmpty >= 4) {
                    for (Expr e2 : factorExprs) {
                        if (!profile.fitsRack(bridgeMask + e2.freqMask)) continue;
                        for (int[] mdOp : mulDivOps) {
                            int mdType = mdOp[0];
                            String mdStr = opCodeToStr(mdOp[1]);
                            String mdChosen = isSpecialTile(profile.sampleTile[mdType]) ? mdStr : null;
                            long m2 = bridgeMask + e2.freqMask + profile.unitMask(mdType);
                            if (!profile.fitsRack(m2)) continue;

                            long tailVal = mdStr.equals("x")
                                    ? mulRational(e2.rationalKey, leftVal)
                                    : divRational(e2.rationalKey, leftVal);
                            if (tailVal == Long.MIN_VALUE) continue;

                            for (int[] asOp : addSubOps) {
                                int asType = asOp[0];
                                String asStr = opCodeToStr(asOp[1]);
                                String asChosen = isSpecialTile(profile.sampleTile[asType]) ? asStr : null;
                                long m3 = m2 + profile.unitMask(asType);
                                if (!profile.fitsRack(m3)) continue;

                                long needE1 = asStr.equals("+")
                                        ? subRational(targetKey, tailVal)
                                        : addRational(targetKey, tailVal);
                                if (needE1 == Long.MIN_VALUE) continue;
                                List<Expr> e1Matches = rackExprs.get(needE1);
                                if (e1Matches == null) continue;

                                int tried = 0;
                                for (Expr e1 : e1Matches) {
                                    int preLen = e1.tokens.length + 1 + e2.tokens.length + 1;
                                    if (preLen > leftEmpty) continue;
                                    if (!profile.fitsRack(m3 + e1.freqMask)) continue;
                                    if (++tried > 8) break;

                                    int[] tids = new int[preLen]; String[] chs = new String[preLen];
                                    int pos = 0;
                                    for (int k = 0; k < e1.tokens.length; k++, pos++) {
                                        tids[pos] = e1.typeIds[k]; chs[pos] = e1.chosenVals[k];
                                    }
                                    tids[pos] = asType; chs[pos] = asChosen; pos++;
                                    for (int k = 0; k < e2.tokens.length; k++, pos++) {
                                        tids[pos] = e2.typeIds[k]; chs[pos] = e2.chosenVals[k];
                                    }
                                    tids[pos] = mdType; chs[pos] = mdChosen;

                                    tryPlacePrefixAndBridge(board, rack, profile, line, tids, chs,
                                            bridgeType, bridgeChosen, tilesInBag, outMoves);
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private void tryPlacePrefixAndBridge(Board board, List<Tile> rack, RackProfile profile, BoardEqLine line,
                                         int[] preTids, String[] preChs,
                                         int bridgeType, String bridgeChosen,
                                         int tilesInBag, List<RawPlayMove> outMoves) {
        int preStart = line.start - preTids.length;
        if (preStart < 0) return;
        if (preStart > 0 && !isEmptyAt(board, line.isHoriz, line.fixed, preStart - 1)) return;
        for (int k = 0; k < preTids.length; k++) {
            if (!isEmptyAt(board, line.isHoriz, line.fixed, preStart + k)) return;
        }

        int[] usedSlots = new int[profile.numRackTypes];
        List<PlacementRecord> placements = new ArrayList<>(preTids.length + (bridgeType >= 0 ? 1 : 0));
        List<String> chosenVals = new ArrayList<>(preTids.length + (bridgeType >= 0 ? 1 : 0));

        for (int k = 0; k < preTids.length; k++) {
            int pos = preStart + k;
            int r = line.isHoriz ? line.fixed : pos;
            int c = line.isHoriz ? pos : line.fixed;
            int tId = preTids[k];
            Tile t = rack.get(profile.indicesByType[tId][usedSlots[tId]++]);
            t.setChosenValue(preChs[k]);
            board.placeTile(r, c, t);
            placements.add(new PlacementRecord(r, c, t));
            chosenVals.add(preChs[k]);
        }

        if (bridgeType >= 0) {
            int bPos = line.end + 1;
            int br = line.isHoriz ? line.fixed : bPos;
            int bc = line.isHoriz ? bPos : line.fixed;
            Tile bt = rack.get(profile.indicesByType[bridgeType][usedSlots[bridgeType]++]);
            bt.setChosenValue(bridgeChosen);
            board.placeTile(br, bc, bt);
            placements.add(new PlacementRecord(br, bc, bt));
            chosenVals.add(bridgeChosen);
        }

        if (validatePerpLines(board, placements, line.isHoriz) && EquationValidator.isValid(board)) {
            int rawScore = ScoreCalculator.calculateScore(placements, board);
            double leave = evaluateRackLeaveV2(rack, placements, tilesInBag);
            double endgameBonus = (tilesInBag == 0 && placements.size() == rack.size()) ? 25.0 : 0.0;
            double defPenalty = calculateDefensivePenalty(board, placements);
            double equity = rawScore + leave + endgameBonus - defPenalty;
            String preview = readMainLineEquation(board, line.isHoriz, line.fixed, line.start);
            outMoves.add(new RawPlayMove(placements, chosenVals, rawScore, equity, preview));
        }

        for (PlacementRecord p : placements) {
            board.placeTile(p.row, p.col, null);
            p.tile.setChosenValue(null);
        }
    }

    private void searchEqualsExtensions(Board board, List<Tile> rack, RackProfile profile, List<BoardEqLine> lines,
                                        Map<Long, List<Expr>> rackExprs, int tilesInBag, List<RawPlayMove> outMoves) {
        List<Integer> eqTypes = getEqualsTypeIds(profile);
        if (eqTypes.isEmpty()) return;
        int eqType = eqTypes.get(0);
        long eqMask = profile.unitMask(eqType);
        String eqCh = (profile.sampleTile[eqType].getType() == Tile.Type.BLANK) ? "=" : null;

        for (BoardEqLine line : lines) {
            List<Expr> matches = rackExprs.get(line.valueKey);
            if (matches == null) continue;
            int tried = 0;
            for (Expr expr : matches) {
                if (!profile.fitsRack(expr.freqMask + eqMask)) continue;
                if (++tried > 15) break;

                int len = expr.tokens.length + 1;
                int[] tids = new int[len]; String[] chs = new String[len];
                tids[0] = eqType; chs[0] = eqCh;
                System.arraycopy(expr.typeIds, 0, tids, 1, expr.tokens.length);
                System.arraycopy(expr.chosenVals, 0, chs, 1, expr.tokens.length);
                tryPlaceRawByTypes(board, rack, profile, line.isHoriz, line.fixed, line.end + 1, tids, chs, tilesInBag, outMoves);

                int[] pTids = new int[len]; String[] pChs = new String[len];
                System.arraycopy(expr.typeIds, 0, pTids, 0, expr.tokens.length);
                System.arraycopy(expr.chosenVals, 0, pChs, 0, expr.tokens.length);
                pTids[len - 1] = eqType; pChs[len - 1] = eqCh;
                tryPlaceRawByTypes(board, rack, profile, line.isHoriz, line.fixed, line.start - len, pTids, pChs, tilesInBag, outMoves);
            }
        }
    }

    private void searchArithmeticExtensions(Board board, List<Tile> rack, RackProfile profile, List<BoardEqLine> lines,
                                            Map<Long, List<Expr>> rackExprs, int tilesInBag,
                                            long deadline, long timeBudgetMs, List<RawPlayMove> outMoves) {
        List<int[]> addSubOps = getAddSubTypeChoices(profile);
        List<Expr> zeroExprs = rackExprs.getOrDefault(ZERO_KEY, Collections.emptyList());
        List<Expr> zeroProducts = generateZeroProductChains(profile, deadline, timeBudgetMs);

        for (BoardEqLine line : lines) {
            if (System.currentTimeMillis() > deadline) break;

            for (int[] opC : addSubOps) {
                int opType = opC[0];
                long opMask = profile.unitMask(opType);
                String opStr = opCodeToStr(opC[1]);
                String opCh = isSpecialTile(profile.sampleTile[opType]) ? opStr : null;

                int tried = 0;
                for (Expr ze : zeroExprs) {
                    if (!profile.fitsRack(ze.freqMask + opMask)) continue;
                    if (++tried > 35) break;

                    int len = 1 + ze.tokens.length;
                    int[] tids = new int[len]; String[] chs = new String[len];
                    tids[0] = opType; chs[0] = opCh;
                    System.arraycopy(ze.typeIds, 0, tids, 1, ze.tokens.length);
                    System.arraycopy(ze.chosenVals, 0, chs, 1, ze.tokens.length);
                    tryPlaceRawByTypes(board, rack, profile, line.isHoriz, line.fixed, line.end + 1, tids, chs, tilesInBag, outMoves);

                    if (opStr.equals("+")) {
                        int[] pTids = new int[len]; String[] pChs = new String[len];
                        System.arraycopy(ze.typeIds, 0, pTids, 0, ze.tokens.length);
                        System.arraycopy(ze.chosenVals, 0, pChs, 0, ze.tokens.length);
                        pTids[len - 1] = opType; pChs[len - 1] = opCh;
                        tryPlaceRawByTypes(board, rack, profile, line.isHoriz, line.fixed, line.start - len, pTids, pChs, tilesInBag, outMoves);
                    }
                }

                int maxRightSpace = countEmptyRun(board, line.isHoriz, line.fixed, line.end + 1, 1);
                if (maxRightSpace >= 3) {
                    int zpTried = 0;
                    for (Expr zp : zeroProducts) {
                        if (1 + zp.tokens.length > maxRightSpace || !profile.fitsRack(zp.freqMask + opMask)) continue;
                        if (++zpTried > 100) break;

                        int len = 1 + zp.tokens.length;
                        int[] tids = new int[len]; String[] chs = new String[len];
                        tids[0] = opType; chs[0] = opCh;
                        System.arraycopy(zp.typeIds, 0, tids, 1, zp.tokens.length);
                        System.arraycopy(zp.chosenVals, 0, chs, 1, zp.tokens.length);
                        tryPlaceRawByTypes(board, rack, profile, line.isHoriz, line.fixed, line.end + 1, tids, chs, tilesInBag, outMoves);
                    }
                }
            }
        }
    }

    private List<Expr> generateZeroProductChains(RackProfile profile, long deadline, long timeBudgetMs) {
        boolean hasZero = false, hasMulOrDiv = false;
        for (int t = 0; t < profile.numRackTypes; t++) {
            String f = profile.sampleTile[t].getFaceValue();
            if (f.equals("0")) hasZero = true;
            if (f.equals("x") || f.equals("÷") || f.equals("x/÷") || f.equals("×/÷")) hasMulOrDiv = true;
        }
        if (!hasZero || !hasMulOrDiv) return Collections.emptyList();

        List<Expr> results = new ArrayList<>();
        int[] rem = Arrays.copyOf(profile.countByType, profile.numRackTypes);
        int maxLen = 7;
        int perLenLimit = (timeBudgetMs >= 400) ? 80 : 30;
        String[] tokBuf = new String[maxLen];
        int[] typeBuf = new int[maxLen];
        String[] chosenBuf = new String[maxLen];

        for (int targetLen = maxLen; targetLen >= 3; targetLen--) {
            if (System.currentTimeMillis() > deadline) break;
            List<Expr> lenResults = new ArrayList<>();
            genZeroProdDfs(profile, rem, 0, targetLen, tokBuf, typeBuf, chosenBuf,
                    0L, 0, true, 0, false, false, false, false, lenResults, perLenLimit, deadline);
            lenResults.sort((a, b) -> Integer.compare(b.baseScore, a.baseScore));
            results.addAll(lenResults);
        }
        return results;
    }

    private void genZeroProdDfs(RackProfile profile, int[] rem, int depth, int targetLen,
                                String[] tokBuf, int[] typeBuf, String[] chosenBuf,
                                long freqMask, int baseScore, boolean lastWasOp, int digitStreak,
                                boolean curTwoDigit, boolean curIsZero, boolean lastDiv, boolean hasZeroFactor,
                                List<Expr> results, int limit, long deadline) {
        if (results.size() >= limit) return;
        if ((results.size() & 31) == 0 && System.currentTimeMillis() > deadline) return;

        if (depth == targetLen) {
            if (lastWasOp || !hasZeroFactor) return;
            if (evaluateRational(tokBuf, targetLen) == ZERO_KEY) {
                results.add(new Expr(Arrays.copyOf(tokBuf, targetLen), Arrays.copyOf(typeBuf, targetLen),
                        Arrays.copyOf(chosenBuf, targetLen), freqMask, targetLen, baseScore, -1, ZERO_KEY));
            }
            return;
        }

        for (int tId = 0; tId < profile.numRackTypes; tId++) {
            if (rem[tId] <= 0) continue;
            Tile t = profile.sampleTile[tId];
            String f = t.getFaceValue();
            boolean isNum = t.getType() == Tile.Type.NUMBER;
            boolean isMul = f.equals("x") || f.equals("x/÷") || f.equals("×/÷");
            boolean isDiv = f.equals("÷");
            if (!isNum && !isMul && !isDiv) continue;

            String val = isMul ? "x" : f;
            boolean isOp = val.equals("x") || val.equals("÷");
            if (isOp) {
                if (lastWasOp || depth == targetLen - 1) continue;
                rem[tId]--;
                tokBuf[depth] = val; typeBuf[depth] = tId; chosenBuf[depth] = isSpecialTile(t) ? val : null;
                genZeroProdDfs(profile, rem, depth + 1, targetLen, tokBuf, typeBuf, chosenBuf,
                        freqMask + profile.unitMask(tId), baseScore + t.getScore(), true, 0, false, false,
                        val.equals("÷"), hasZeroFactor || curIsZero, results, limit, deadline);
                rem[tId]++;
            } else {
                if (val.equals("0") && lastDiv) continue;
                boolean twoDig = val.length() >= 2;
                if (digitStreak > 0 && (curTwoDigit || twoDig || curIsZero || digitStreak >= 3)) continue;
                boolean nextZero = (digitStreak == 0 && val.equals("0"));
                rem[tId]--;
                tokBuf[depth] = val; typeBuf[depth] = tId; chosenBuf[depth] = null;
                genZeroProdDfs(profile, rem, depth + 1, targetLen, tokBuf, typeBuf, chosenBuf,
                        freqMask + profile.unitMask(tId), baseScore + t.getScore(), false, digitStreak + 1,
                        curTwoDigit || twoDig, nextZero, false, hasZeroFactor || (depth == targetLen - 1 && nextZero),
                        results, limit, deadline);
                rem[tId]++;
            }
        }
    }

    private void searchEquationTransformations(Board board, List<Tile> rack, RackProfile profile,
                                               List<BoardEqLine> lines, Map<Long, List<Expr>> rackExprs,
                                               int tilesInBag, long deadline, List<RawPlayMove> outMoves) {
        List<int[]> addSubOps = getAddSubTypeChoices(profile);
        List<int[]> mulDivOps = getMulDivTypeChoices(profile);

        for (BoardEqLine line : lines) {
            if (System.currentTimeMillis() > deadline) break;
            if (line.eqCount != 1) continue;

            int leftEmpty = countEmptyRun(board, line.isHoriz, line.fixed, line.start - 1, -1);
            int rightEmpty = countEmptyRun(board, line.isHoriz, line.fixed, line.end + 1, 1);
            if (leftEmpty < 1 || rightEmpty < 2) continue;

            String firstLeft = line.leftTokens.get(0);
            if (!firstLeft.matches("[0-9]")) continue;
            int leadingDigits = 0;
            for (String tok : line.leftTokens) { if (tok.matches("[0-9]")) leadingDigits++; else break; }
            if (leadingDigits >= 3) continue;

            for (int pType = 0; pType < profile.numRackTypes; pType++) {
                String pf = profile.sampleTile[pType].getFaceValue();
                if (!pf.matches("[1-9]")) continue;

                String[] newLeft = new String[line.leftTokens.size() + 1];
                newLeft[0] = pf;
                for (int k = 0; k < line.leftTokens.size(); k++) newLeft[k + 1] = line.leftTokens.get(k);
                long newLeftKey = evaluateRational(newLeft, newLeft.length);
                if (newLeftKey == Long.MIN_VALUE) continue;

                long diffKey = subRational(newLeftKey, line.valueKey);
                if (diffKey == Long.MIN_VALUE || diffKey == ZERO_KEY) continue;

                long diffNum = decodeNum(diffKey), diffDen = decodeDen(diffKey);
                boolean needAdd = diffNum > 0;
                long absDeltaKey = encodeRational(Math.abs(diffNum), diffDen);
                List<Expr> deltaExprs = rackExprs.get(absDeltaKey);
                if (deltaExprs == null || deltaExprs.isEmpty()) continue;

                long pMask = profile.unitMask(pType);

                for (int[] opC : addSubOps) {
                    boolean isPlus = (opC[1] == 1);
                    if (isPlus != needAdd) continue;
                    int opType = opC[0];
                    String opStr = isPlus ? "+" : "-";
                    String opCh = isSpecialTile(profile.sampleTile[opType]) ? opStr : null;
                    long baseMask = pMask + profile.unitMask(opType);
                    if (!profile.fitsRack(baseMask)) continue;

                    int tried = 0;
                    for (Expr de : deltaExprs) {
                        if (!profile.fitsRack(baseMask + de.freqMask)) continue;
                        if (++tried > 10) break;

                        tryPlaceTwoEnded(board, rack, profile, line, pType, null,
                                new int[]{opType}, new String[]{opCh}, de, tilesInBag, outMoves);

                        if (rightEmpty >= 3 + de.tokens.length) {
                            for (int[] md : mulDivOps) {
                                if (md[1] != 2) continue;
                                long mMul = baseMask + de.freqMask + profile.unitMask(md[0]);
                                if (!profile.fitsRack(mMul)) continue;
                                String mulCh = isSpecialTile(profile.sampleTile[md[0]]) ? "x" : null;
                                for (int nType = 0; nType < profile.numRackTypes; nType++) {
                                    if (profile.sampleTile[nType].getType() != Tile.Type.NUMBER) continue;
                                    if (!profile.fitsRack(mMul + profile.unitMask(nType))) continue;
                                    tryPlaceTwoEnded(board, rack, profile, line, pType, null,
                                            new int[]{md[0], nType, opType},
                                            new String[]{mulCh, null, opCh},
                                            de, tilesInBag, outMoves);
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private void tryPlaceTwoEnded(Board board, List<Tile> rack, RackProfile profile, BoardEqLine line,
                                  int preType, String preCh,
                                  int[] midTypes, String[] midChs,
                                  Expr tailExpr, int tilesInBag, List<RawPlayMove> outMoves) {
        int prePos = line.start - 1;
        int sufStart = line.end + 1;
        int sufLen = midTypes.length + tailExpr.tokens.length;
        if (prePos < 0 || sufStart + sufLen > 15) return;
        if (prePos > 0 && !isEmptyAt(board, line.isHoriz, line.fixed, prePos - 1)) return;
        if (sufStart + sufLen < 15 && !isEmptyAt(board, line.isHoriz, line.fixed, sufStart + sufLen)) return;
        if (!isEmptyAt(board, line.isHoriz, line.fixed, prePos)) return;
        for (int k = 0; k < sufLen; k++) if (!isEmptyAt(board, line.isHoriz, line.fixed, sufStart + k)) return;

        int[] usedSlots = new int[profile.numRackTypes];
        List<PlacementRecord> placements = new ArrayList<>(1 + sufLen);
        List<String> chosenVals = new ArrayList<>(1 + sufLen);

        Tile pt = rack.get(profile.indicesByType[preType][usedSlots[preType]++]);
        pt.setChosenValue(preCh);
        int pr = line.isHoriz ? line.fixed : prePos, pc = line.isHoriz ? prePos : line.fixed;
        board.placeTile(pr, pc, pt);
        placements.add(new PlacementRecord(pr, pc, pt));
        chosenVals.add(preCh);

        for (int k = 0; k < midTypes.length; k++) {
            int pos = sufStart + k;
            int r = line.isHoriz ? line.fixed : pos, c = line.isHoriz ? pos : line.fixed;
            int tId = midTypes[k];
            Tile t = rack.get(profile.indicesByType[tId][usedSlots[tId]++]);
            t.setChosenValue(midChs[k]);
            board.placeTile(r, c, t);
            placements.add(new PlacementRecord(r, c, t));
            chosenVals.add(midChs[k]);
        }
        for (int k = 0; k < tailExpr.tokens.length; k++) {
            int pos = sufStart + midTypes.length + k;
            int r = line.isHoriz ? line.fixed : pos, c = line.isHoriz ? pos : line.fixed;
            int tId = tailExpr.typeIds[k];
            Tile t = rack.get(profile.indicesByType[tId][usedSlots[tId]++]);
            t.setChosenValue(tailExpr.chosenVals[k]);
            board.placeTile(r, c, t);
            placements.add(new PlacementRecord(r, c, t));
            chosenVals.add(tailExpr.chosenVals[k]);
        }

        if (validatePerpLines(board, placements, line.isHoriz) && EquationValidator.isValid(board)) {
            int rawScore = ScoreCalculator.calculateScore(placements, board);
            double leave = evaluateRackLeaveV2(rack, placements, tilesInBag);
            double endgameBonus = (tilesInBag == 0 && placements.size() == rack.size()) ? 25.0 : 0.0;
            double defPenalty = calculateDefensivePenalty(board, placements);
            double equity = rawScore + leave + endgameBonus - defPenalty;
            String preview = readMainLineEquation(board, line.isHoriz, line.fixed, prePos);
            outMoves.add(new RawPlayMove(placements, chosenVals, rawScore, equity, preview));
        }

        for (PlacementRecord p : placements) {
            board.placeTile(p.row, p.col, null);
            p.tile.setChosenValue(null);
        }
    }

    // =========================================================================
    // 3A. MULTIPLICATIVE IDENTITY EXTENSIONS (1x prefix, x1 / ÷1 suffix)
    // =========================================================================
    private void searchMultiplicativeIdentityExtensions(Board board, List<Tile> rack, RackProfile profile,
                                                        List<BoardEqLine> lines, Map<Long, List<Expr>> rackExprs,
                                                        int tilesInBag, long deadline, List<RawPlayMove> outMoves) {
        List<int[]> mulDivOps = getMulDivTypeChoices(profile);
        if (mulDivOps.isEmpty()) return;

        List<Expr> rawOnes = rackExprs.get(ONE_KEY);
        if (rawOnes == null || rawOnes.isEmpty()) return;

        // Only pure multiplicative expressions equal to 1 (no + or - inside, no unary '-')
        // so operator precedence preserves the target term identically (e.g. 1x15+14 == 15+14).
        List<Expr> oneFactors = new ArrayList<>();
        for (Expr e : rawOnes) {
            if (!e.tokens[0].equals("-") && !containsAddSub(e.tokens)) {
                oneFactors.add(e);
            }
        }
        if (oneFactors.isEmpty()) return;

        List<int[]> mulOnlyOps = new ArrayList<>();
        for (int[] opC : mulDivOps) {
            if (opC[1] == 2) mulOnlyOps.add(opC); // 'x'
        }

        for (BoardEqLine line : lines) {
            if (System.currentTimeMillis() > deadline) break;

            int leftEmpty = countEmptyRun(board, line.isHoriz, line.fixed, line.start - 1, -1);
            int rightEmpty = countEmptyRun(board, line.isHoriz, line.fixed, line.end + 1, 1);

            boolean canPrefix = leftEmpty >= 2
                    && !mulOnlyOps.isEmpty()
                    && !line.leftTokens.isEmpty()
                    && !isOperatorStr(line.leftTokens.get(0));
            boolean canSuffix = rightEmpty >= 2
                    && !line.rightTokens.isEmpty()
                    && !isOperatorStr(line.rightTokens.get(line.rightTokens.size() - 1));

            if (!canPrefix && !canSuffix) continue;

            // Prefix: [e1] [x] before line.start (NOT gated on leftIsSingleTerm)
            if (canPrefix) {
                for (int[] mulOp : mulOnlyOps) {
                    int opType = mulOp[0];
                    String opCh = isSpecialTile(profile.sampleTile[opType]) ? "x" : null;
                    long opMask = profile.unitMask(opType);

                    int tried = 0;
                    for (Expr e1 : oneFactors) {
                        int preLen = e1.tokens.length + 1;
                        if (preLen > leftEmpty) continue;
                        if (!profile.fitsRack(e1.freqMask + opMask)) continue;
                        if (++tried > 12) break;

                        int[] pTids = new int[preLen];
                        String[] pChs = new String[preLen];
                        System.arraycopy(e1.typeIds, 0, pTids, 0, e1.tokens.length);
                        System.arraycopy(e1.chosenVals, 0, pChs, 0, e1.tokens.length);
                        pTids[preLen - 1] = opType;
                        pChs[preLen - 1] = opCh;

                        int preStart = line.start - preLen;
                        if (preStart == 0 || isEmptyAt(board, line.isHoriz, line.fixed, preStart - 1)) {
                            tryPlaceRawByTypes(board, rack, profile, line.isHoriz, line.fixed, preStart, pTids, pChs, tilesInBag, outMoves);
                        }

                        // Optional two-ended multiplicative identity: [e1][x] [line] [x/÷][e2]
                        if (canSuffix && tried <= 4) {
                            long leftMask = e1.freqMask + opMask;
                            for (int[] rOp : mulDivOps) {
                                int rOpType = rOp[0];
                                String rOpStr = opCodeToStr(rOp[1]);
                                String rOpCh = isSpecialTile(profile.sampleTile[rOpType]) ? rOpStr : null;
                                long mWithROp = leftMask + profile.unitMask(rOpType);
                                if (!profile.fitsRack(mWithROp)) continue;

                                int rTried = 0;
                                for (Expr e2 : oneFactors) {
                                    int sufLen = 1 + e2.tokens.length;
                                    if (sufLen > rightEmpty) continue;
                                    if (!profile.fitsRack(mWithROp + e2.freqMask)) continue;
                                    if (++rTried > 4) break;

                                    int[] sTids = new int[sufLen];
                                    String[] sChs = new String[sufLen];
                                    sTids[0] = rOpType;
                                    sChs[0] = rOpCh;
                                    System.arraycopy(e2.typeIds, 0, sTids, 1, e2.tokens.length);
                                    System.arraycopy(e2.chosenVals, 0, sChs, 1, e2.tokens.length);
                                    tryPlaceGeneralTwoEnded(board, rack, profile, line, pTids, pChs, sTids, sChs, tilesInBag, outMoves);
                                }
                            }
                        }
                    }
                }
            }

            // Suffix: [x or ÷] [e1] after line.end
            if (canSuffix) {
                for (int[] rOp : mulDivOps) {
                    int opType = rOp[0];
                    String opStr = opCodeToStr(rOp[1]);
                    String opCh = isSpecialTile(profile.sampleTile[opType]) ? opStr : null;
                    long opMask = profile.unitMask(opType);

                    int tried = 0;
                    for (Expr e1 : oneFactors) {
                        int sufLen = 1 + e1.tokens.length;
                        if (sufLen > rightEmpty) continue;
                        if (!profile.fitsRack(e1.freqMask + opMask)) continue;
                        if (++tried > 12) break;

                        int[] sTids = new int[sufLen];
                        String[] sChs = new String[sufLen];
                        sTids[0] = opType;
                        sChs[0] = opCh;
                        System.arraycopy(e1.typeIds, 0, sTids, 1, e1.tokens.length);
                        System.arraycopy(e1.chosenVals, 0, sChs, 1, e1.tokens.length);

                        int sufEnd = line.end + sufLen;
                        if (sufEnd < 15 && (sufEnd + 1 == 15 || isEmptyAt(board, line.isHoriz, line.fixed, sufEnd + 1))) {
                            tryPlaceRawByTypes(board, rack, profile, line.isHoriz, line.fixed, line.end + 1, sTids, sChs, tilesInBag, outMoves);
                        }
                    }
                }
            }
        }
    }

    // =========================================================================
    // 3B. BALANCED TWO-ENDED ARITHMETIC EXTENSIONS (e.g. [15+][14=6+8][-16+31])
    // =========================================================================
    private void searchBalancedTwoEndedExtensions(Board board, List<Tile> rack, RackProfile profile,
                                                  List<BoardEqLine> lines, Map<Long, List<Expr>> rackExprs,
                                                  int tilesInBag, long deadline, List<RawPlayMove> outMoves) {
        if (rack.size() < 4) return;
        List<int[]> addSubOps = getAddSubTypeChoices(profile);
        if (addSubOps.isEmpty()) return;

        // Filter and prioritize lines by open 3E/2E multiplier potential on their extension runs
        List<BoardEqLine> eligible = new ArrayList<>();
        Map<BoardEqLine, Integer> priorityMap = new IdentityHashMap<>();
        for (BoardEqLine line : lines) {
            if (line.eqCount != 1) continue;
            if (line.leftTokens.isEmpty() || isOperatorStr(line.leftTokens.get(0))) continue;
            int leftEmpty = countEmptyRun(board, line.isHoriz, line.fixed, line.start - 1, -1);
            int rightEmpty = countEmptyRun(board, line.isHoriz, line.fixed, line.end + 1, 1);
            if (leftEmpty < 2 || rightEmpty < 2) continue;
            eligible.add(line);
            priorityMap.put(line, calcTwoEndedBonusPotential(board, line, leftEmpty, rightEmpty));
        }
        if (eligible.isEmpty()) return;
        eligible.sort((a, b) -> Integer.compare(priorityMap.get(b), priorityMap.get(a)));

        // Collect non-zero rack expressions for left prefix across ALL lengths (1..rack.size()-3).
        // Never truncate short 1-2 tile prefixes (like "15"), which pair with long 5-6 tile suffixes for Bingos!
        int maxAllowedLeftLen = Math.max(1, rack.size() - 3);
        @SuppressWarnings("unchecked")
        List<Expr>[] leftByLen = new List[maxAllowedLeftLen + 1];
        for (int l = 1; l <= maxAllowedLeftLen; l++) leftByLen[l] = new ArrayList<>();
        for (Map.Entry<Long, List<Expr>> entry : rackExprs.entrySet()) {
            if (entry.getKey() == ZERO_KEY) continue;
            for (Expr e : entry.getValue()) {
                if (e.tokens.length <= maxAllowedLeftLen) {
                    leftByLen[e.tokens.length].add(e);
                }
            }
        }
        int[] perLenCap = {0, 80, 160, 200, 180, 150, 100};
        List<Expr> leftCandidates = new ArrayList<>();
        for (int l = 1; l <= maxAllowedLeftLen; l++) {
            List<Expr> bucket = leftByLen[l];
            bucket.sort((a, b) -> Integer.compare(b.baseScore, a.baseScore));
            int cap = (l < perLenCap.length) ? perLenCap[l] : 100;
            if (bucket.size() > cap) bucket.subList(cap, bucket.size()).clear();
            leftCandidates.addAll(bucket);
        }

        List<int[]> plusOps = new ArrayList<>();
        List<int[]> minusOps = new ArrayList<>();
        for (int[] opC : addSubOps) {
            if (opC[1] == 1) plusOps.add(opC);
            else minusOps.add(opC);
        }

        for (BoardEqLine line : eligible) {
            if (System.currentTimeMillis() > deadline) break;

            int leftEmpty = countEmptyRun(board, line.isHoriz, line.fixed, line.start - 1, -1);
            int rightEmpty = countEmptyRun(board, line.isHoriz, line.fixed, line.end + 1, 1);
            int maxLeftExprLen = Math.min(leftEmpty - 1, rack.size() - 3);
            if (maxLeftExprLen < 1) continue;

            boolean leftIsSingleTerm = !containsAddSub(line.leftTokens.toArray(new String[0]));

            for (Expr eLeft : leftCandidates) {
                if (System.currentTimeMillis() > deadline) break;
                if (eLeft.tokens.length > maxLeftExprLen) continue;

                for (int[] opL : addSubOps) {
                    boolean isPlusL = (opL[1] == 1);
                    if (!isPlusL && !leftIsSingleTerm) continue;

                    int opLType = opL[0];
                    String opLStr = isPlusL ? "+" : "-";
                    String opLCh = isSpecialTile(profile.sampleTile[opLType]) ? opLStr : null;
                    long leftMask = eLeft.freqMask + profile.unitMask(opLType);
                    if (!profile.fitsRack(leftMask)) continue;

                    long deltaKey;
                    if (isPlusL) {
                        deltaKey = eLeft.rationalKey;
                    } else {
                        long newLhs = subRational(eLeft.rationalKey, line.valueKey);
                        deltaKey = subRational(newLhs, line.valueKey);
                    }
                    if (deltaKey == Long.MIN_VALUE || deltaKey == ZERO_KEY) continue;

                    int preLen = eLeft.tokens.length + 1;
                    int[] preTids = new int[preLen];
                    String[] preChs = new String[preLen];
                    System.arraycopy(eLeft.typeIds, 0, preTids, 0, eLeft.tokens.length);
                    System.arraycopy(eLeft.chosenVals, 0, preChs, 0, eLeft.tokens.length);
                    preTids[preLen - 1] = opLType;
                    preChs[preLen - 1] = opLCh;

                    // Way 1 & Way 2: Lookup eRight with val(eRight) == deltaKey
                    List<Expr> sameDelta = rackExprs.get(deltaKey);
                    if (sameDelta != null && !sameDelta.isEmpty()) {
                        int directTried = 0;
                        int plusTried = 0;
                        for (Expr eRight : sameDelta) {
                            if (eRight.tokens[0].equals("-")) {
                                // Direct negative-first suffix (e.g. "-16+31" placed directly at line.end + 1)
                                if (directTried >= 10) continue;
                                if (eRight.tokens.length > rightEmpty) continue;
                                if (!profile.fitsRack(leftMask + eRight.freqMask)) continue;
                                directTried++;
                                tryPlaceGeneralTwoEnded(board, rack, profile, line,
                                        preTids, preChs, eRight.typeIds, eRight.chosenVals, tilesInBag, outMoves);
                            } else {
                                // Explicit [+] [eRight] suffix
                                if (plusTried >= 10) continue;
                                if (1 + eRight.tokens.length > rightEmpty) continue;
                                for (int[] opR : plusOps) {
                                    long totalMask = leftMask + profile.unitMask(opR[0]) + eRight.freqMask;
                                    if (!profile.fitsRack(totalMask)) continue;
                                    plusTried++;
                                    int sufLen = 1 + eRight.tokens.length;
                                    int[] sufTids = new int[sufLen];
                                    String[] sufChs = new String[sufLen];
                                    sufTids[0] = opR[0];
                                    sufChs[0] = isSpecialTile(profile.sampleTile[opR[0]]) ? "+" : null;
                                    System.arraycopy(eRight.typeIds, 0, sufTids, 1, eRight.tokens.length);
                                    System.arraycopy(eRight.chosenVals, 0, sufChs, 1, eRight.tokens.length);
                                    tryPlaceGeneralTwoEnded(board, rack, profile, line,
                                            preTids, preChs, sufTids, sufChs, tilesInBag, outMoves);
                                    if (plusTried >= 10) break;
                                }
                            }
                            if (directTried >= 10 && plusTried >= 10) break;
                        }
                    }

                    // Way 3: Explicit [-] [eRight] suffix for single-term eRight with val(eRight) == -deltaKey
                    long negDeltaKey = subRational(ZERO_KEY, deltaKey);
                    if (negDeltaKey != Long.MIN_VALUE && !minusOps.isEmpty()) {
                        List<Expr> negDelta = rackExprs.get(negDeltaKey);
                        if (negDelta != null && !negDelta.isEmpty()) {
                            int minusTried = 0;
                            for (Expr eRight : negDelta) {
                                if (minusTried >= 10) break;
                                if (eRight.tokens[0].equals("-") || containsAddSub(eRight.tokens)) continue;
                                if (1 + eRight.tokens.length > rightEmpty) continue;
                                for (int[] opR : minusOps) {
                                    long totalMask = leftMask + profile.unitMask(opR[0]) + eRight.freqMask;
                                    if (!profile.fitsRack(totalMask)) continue;
                                    minusTried++;
                                    int sufLen = 1 + eRight.tokens.length;
                                    int[] sufTids = new int[sufLen];
                                    String[] sufChs = new String[sufLen];
                                    sufTids[0] = opR[0];
                                    sufChs[0] = isSpecialTile(profile.sampleTile[opR[0]]) ? "-" : null;
                                    System.arraycopy(eRight.typeIds, 0, sufTids, 1, eRight.tokens.length);
                                    System.arraycopy(eRight.chosenVals, 0, sufChs, 1, eRight.tokens.length);
                                    tryPlaceGeneralTwoEnded(board, rack, profile, line,
                                            preTids, preChs, sufTids, sufChs, tilesInBag, outMoves);
                                    if (minusTried >= 10) break;
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private int calcTwoEndedBonusPotential(Board board, BoardEqLine line, int leftEmpty, int rightEmpty) {
        int score = 0;
        for (int step = 1; step <= leftEmpty; step++) {
            int pos = line.start - step;
            int r = line.isHoriz ? line.fixed : pos;
            int c = line.isHoriz ? pos : line.fixed;
            CellType ct = board.getCellType(r, c);
            if (ct == CellType.TRIPLE_EQUATIONS) score += 500;
            else if (ct == CellType.DOUBLE_EQUATIONS) score += 200;
            else if (ct == CellType.TRIPLE_PIECE) score += 40;
            else if (ct == CellType.DOUBLE_PIECE) score += 15;
        }
        for (int step = 1; step <= rightEmpty; step++) {
            int pos = line.end + step;
            int r = line.isHoriz ? line.fixed : pos;
            int c = line.isHoriz ? pos : line.fixed;
            CellType ct = board.getCellType(r, c);
            if (ct == CellType.TRIPLE_EQUATIONS) score += 500;
            else if (ct == CellType.DOUBLE_EQUATIONS) score += 200;
            else if (ct == CellType.TRIPLE_PIECE) score += 40;
            else if (ct == CellType.DOUBLE_PIECE) score += 15;
        }
        return score;
    }

    private void tryPlaceGeneralTwoEnded(Board board, List<Tile> rack, RackProfile profile, BoardEqLine line,
                                         int[] preTids, String[] preChs,
                                         int[] sufTids, String[] sufChs,
                                         int tilesInBag, List<RawPlayMove> outMoves) {
        int preLen = preTids.length;
        int sufLen = sufTids.length;
        int preStart = line.start - preLen;
        int sufStart = line.end + 1;
        int sufEnd = sufStart + sufLen - 1;

        if (preStart < 0 || sufEnd >= 15) return;
        if (preStart > 0 && !isEmptyAt(board, line.isHoriz, line.fixed, preStart - 1)) return;
        if (sufEnd + 1 < 15 && !isEmptyAt(board, line.isHoriz, line.fixed, sufEnd + 1)) return;
        for (int k = 0; k < preLen; k++) {
            if (!isEmptyAt(board, line.isHoriz, line.fixed, preStart + k)) return;
        }
        for (int k = 0; k < sufLen; k++) {
            if (!isEmptyAt(board, line.isHoriz, line.fixed, sufStart + k)) return;
        }

        int[] usedSlots = new int[profile.numRackTypes];
        List<PlacementRecord> placements = new ArrayList<>(preLen + sufLen);
        List<String> chosenVals = new ArrayList<>(preLen + sufLen);

        for (int k = 0; k < preLen; k++) {
            int pos = preStart + k;
            int r = line.isHoriz ? line.fixed : pos, c = line.isHoriz ? pos : line.fixed;
            int tId = preTids[k];
            Tile t = rack.get(profile.indicesByType[tId][usedSlots[tId]++]);
            t.setChosenValue(preChs[k]);
            board.placeTile(r, c, t);
            placements.add(new PlacementRecord(r, c, t));
            chosenVals.add(preChs[k]);
        }
        for (int k = 0; k < sufLen; k++) {
            int pos = sufStart + k;
            int r = line.isHoriz ? line.fixed : pos, c = line.isHoriz ? pos : line.fixed;
            int tId = sufTids[k];
            Tile t = rack.get(profile.indicesByType[tId][usedSlots[tId]++]);
            t.setChosenValue(sufChs[k]);
            board.placeTile(r, c, t);
            placements.add(new PlacementRecord(r, c, t));
            chosenVals.add(sufChs[k]);
        }

        if (validatePerpLines(board, placements, line.isHoriz) && EquationValidator.isValid(board)) {
            int rawScore = ScoreCalculator.calculateScore(placements, board);
            double leave = evaluateRackLeaveV2(rack, placements, tilesInBag);
            double endgameBonus = (tilesInBag == 0 && placements.size() == rack.size()) ? 25.0 : 0.0;
            double defPenalty = calculateDefensivePenalty(board, placements);
            double equity = rawScore + leave + endgameBonus - defPenalty;
            String preview = readMainLineEquation(board, line.isHoriz, line.fixed, preStart);
            outMoves.add(new RawPlayMove(placements, chosenVals, rawScore, equity, preview));
        }

        for (PlacementRecord p : placements) {
            board.placeTile(p.row, p.col, null);
            p.tile.setChosenValue(null);
        }
    }

    private void tryPlaceRawByTypes(Board board, List<Tile> rack, RackProfile profile, boolean isHoriz, int fixed, int startPos,
                                    int[] tids, String[] chs, int tilesInBag, List<RawPlayMove> outMoves) {
        int len = tids.length;
        if (startPos < 0 || startPos + len > 15) return;
        for (int k = 0; k < len; k++) if (!isEmptyAt(board, isHoriz, fixed, startPos + k)) return;

        int[] usedSlots = new int[profile.numRackTypes];
        List<PlacementRecord> placements = new ArrayList<>(len);
        List<String> chosenVals = new ArrayList<>(len);

        for (int k = 0; k < len; k++) {
            int pos = startPos + k;
            int r = isHoriz ? fixed : pos, c = isHoriz ? pos : fixed;
            int tId = tids[k];
            Tile t = rack.get(profile.indicesByType[tId][usedSlots[tId]++]);
            t.setChosenValue(chs[k]);
            board.placeTile(r, c, t);
            placements.add(new PlacementRecord(r, c, t));
            chosenVals.add(chs[k]);
        }

        if (validatePerpLines(board, placements, isHoriz) && EquationValidator.isValid(board)) {
            int rawScore = ScoreCalculator.calculateScore(placements, board);
            double leave = evaluateRackLeaveV2(rack, placements, tilesInBag);
            double endgameBonus = (tilesInBag == 0 && placements.size() == rack.size()) ? 25.0 : 0.0;
            double defPenalty = calculateDefensivePenalty(board, placements);
            double equity = rawScore + leave + endgameBonus - defPenalty;
            String preview = readMainLineEquation(board, isHoriz, fixed, startPos);
            outMoves.add(new RawPlayMove(placements, chosenVals, rawScore, equity, preview));
        }

        for (PlacementRecord p : placements) {
            board.placeTile(p.row, p.col, null);
            p.tile.setChosenValue(null);
        }
    }

    // =========================================================================
    // 4. MULTI-ANCHOR BRIDGE SEARCH (V2 - ALL 4 BUGS FIXED)
    //    (a) Do not return early when rack has no '=' or BLANK
    //    (b) Properly handle pos == p1 / pos == p2 when existing board tile is '='
    //    (c) Prioritize high-multiplier lines (3E/2E pairs), relax minStart=p1-5 & gap<=6
    //    (d) Mirror Flip [RHS_from_rack]=[LHS_bridge] before startPos in tryPlaceBridgeMove
    // =========================================================================
    private void searchMultiAnchorBridges(Board board, List<Tile> rack, RackProfile profile,
                                          Map<Long, List<Expr>> rackExprs, int tilesInBag,
                                          long deadline, long timeBudgetMs, List<RawPlayMove> outMoves) {
        List<Integer> eqTypes = getEqualsTypeIds(profile);

        // Build and prioritize candidate bridge lines by open 3E/2E multiplier potential
        List<BridgeLineTask> tasks = new ArrayList<>();
        for (boolean isHoriz : new boolean[]{true, false}) {
            for (int fixed = 0; fixed < 15; fixed++) {
                List<Integer> occupied = new ArrayList<>();
                int[] emptyPrefix = new int[16];
                boolean hasBoardEquals = false;
                int open3E = 0, open2E = 0, open3P = 0, open2P = 0;

                for (int p = 0; p < 15; p++) {
                    emptyPrefix[p + 1] = emptyPrefix[p];
                    if (!isEmptyAt(board, isHoriz, fixed, p)) {
                        occupied.add(p);
                        if (getTileAt(board, isHoriz, fixed, p).getEffectiveValue().equals("=")) {
                            hasBoardEquals = true;
                        }
                    } else {
                        emptyPrefix[p + 1]++;
                        int r = isHoriz ? fixed : p;
                        int c = isHoriz ? p : fixed;
                        CellType ct = board.getCellType(r, c);
                        if (ct == CellType.TRIPLE_EQUATIONS) open3E++;
                        else if (ct == CellType.DOUBLE_EQUATIONS) open2E++;
                        else if (ct == CellType.TRIPLE_PIECE) open3P++;
                        else if (ct == CellType.DOUBLE_PIECE) open2P++;
                    }
                }

                if (occupied.size() < 2) continue;
                // Fix (a): Only skip this line if NEITHER the rack NOR this board line has '='
                if (eqTypes.isEmpty() && !hasBoardEquals) continue;

                boolean hasValidGap = false;
                for (int i = 0; i < occupied.size() - 1; i++) {
                    int gap = occupied.get(i + 1) - occupied.get(i);
                    if (gap >= 2 && gap <= 6) {
                        hasValidGap = true;
                        break;
                    }
                }
                if (!hasValidGap) continue;

                // Fix (c): Prioritize lines with high multiplier potential (3E/2E pairs first)
                int pairBonus = (open3E >= 2) ? 5000
                        : (open3E >= 1 && open2E >= 1) ? 3500
                        : (open2E >= 2) ? 2500
                        : 0;
                int priority = pairBonus + open3E * 600 + open2E * 300 + open3P * 40 + open2P * 15;

                tasks.add(new BridgeLineTask(isHoriz, fixed, occupied, emptyPrefix, hasBoardEquals, open3E, open2E, priority));
            }
        }

        tasks.sort((a, b) -> Integer.compare(b.priority, a.priority));

        int[] remCount = Arrays.copyOf(profile.countByType, profile.numRackTypes);
        String[] tokBuf = new String[16];
        int[] typeBuf = new int[16];
        String[] chosenBuf = new String[16];

        for (BridgeLineTask task : tasks) {
            if (System.currentTimeMillis() > deadline) return;

            boolean isHighMultLine = (task.open3E >= 1 || task.open2E >= 2);
            int baseBudget = (timeBudgetMs >= 400)
                    ? (isHighMultLine ? 15000 : 5000)
                    : (isHighMultLine ? 4000 : 1200);

            List<Integer> occupied = task.occupied;
            for (int i = 0; i < occupied.size() - 1; i++) {
                int p1 = occupied.get(i);
                int p2 = occupied.get(i + 1);
                // Fix (c): Allow bridging gaps up to 6 cells
                if (p2 - p1 < 2 || p2 - p1 > 6) continue;

                // Fix (c): Allow starting up to 5 cells before p1
                int minStart = Math.max(0, p1 - 5);
                for (int start = minStart; start <= p1; start++) {
                    if (System.currentTimeMillis() > deadline) return;
                    if (start > 0 && !isEmptyAt(board, task.isHoriz, task.fixed, start - 1)) continue;
                    // Lossless pruning: must have enough rack tiles to cover all empty cells in [start..p2]
                    if (task.emptyCountInRange(start, p2) > rack.size()) continue;

                    int[] nodeBudget = {baseBudget};
                    bridgeLhsDfs(board, rack, profile, rackExprs, eqTypes, task,
                            start, start, p1, p2,
                            remCount, tokBuf, typeBuf, chosenBuf, 0L, 0,
                            true, true, 0, false, false, false, false,
                            tilesInBag, nodeBudget, deadline, outMoves);
                }
            }
        }
    }

    private void bridgeLhsDfs(Board board, List<Tile> rack, RackProfile profile,
                              Map<Long, List<Expr>> rackExprs, List<Integer> eqTypes,
                              BridgeLineTask task, int startPos, int pos, int p1, int p2,
                              int[] remCount, String[] tokBuf, int[] typeBuf, String[] chosenBuf,
                              long freqMask, int rackUsed,
                              boolean lastWasOp, boolean atStart, int digitStreak,
                              boolean curTwoDigit, boolean curIsZero, boolean lastUnaryMinus, boolean lastDiv,
                              int tilesInBag, int[] nodeBudget, long deadline, List<RawPlayMove> outMoves) {

        if (nodeBudget[0] <= 0 || pos > 15) return;
        if ((--nodeBudget[0] & 63) == 0 && System.currentTimeMillis() > deadline) return;

        int depth = pos - startPos;
        if (depth >= 14) return;

        boolean isHoriz = task.isHoriz;
        int fixed = task.fixed;

        // Branch 1: Current cell is occupied on the board
        if (pos < 15 && !isEmptyAt(board, isHoriz, fixed, pos)) {
            String val = getTileAt(board, isHoriz, fixed, pos).getEffectiveValue();

            // Fix (b): Properly handle existing '=' on the board (including pos == p1 and pos == p2!)
            if (val.equals("=")) {
                if (depth >= 1 && !lastWasOp) {
                    long lhsVal = evaluateRational(tokBuf, depth);
                    if (lhsVal != Long.MIN_VALUE) {
                        // When pos >= p2 (e.g. pos == p2 is '=' in Case 1), also do fast O(1) lookup in rackExprs
                        if (pos >= p2) {
                            List<Expr> rhsMatches = rackExprs.get(lhsVal);
                            if (rhsMatches != null && !rhsMatches.isEmpty()) {
                                tryPlaceBridgeMove(board, rack, profile, isHoriz, fixed, startPos,
                                        tokBuf, typeBuf, chosenBuf, depth, -1, null, freqMask,
                                        rhsMatches, tilesInBag, outMoves);
                            }
                        }
                        // Transition directly into bridgeRhsDfs (handles pos == p1, p1 < pos < p2, pos == p2, pos > p2)
                        int mustPass = Math.max(p2, pos);
                        tokBuf[depth] = "=";
                        typeBuf[depth] = -1;
                        chosenBuf[depth] = null;
                        bridgeRhsDfs(board, rack, profile, isHoriz, fixed, startPos, depth + 1, pos + 1,
                                mustPass, lhsVal, remCount, tokBuf, typeBuf, chosenBuf, rackUsed,
                                true, true, 0, false, false, false, false,
                                tilesInBag, nodeBudget, deadline, outMoves);
                    }
                }
                return;
            }

            // Non-'=' existing board tile: continue building LHS
            int[] ns = transitionExprSyntax(val, lastWasOp, atStart, digitStreak, curTwoDigit, curIsZero, lastUnaryMinus, lastDiv);
            if (ns == null) return;

            tokBuf[depth] = val;
            typeBuf[depth] = -1;
            chosenBuf[depth] = null;
            bridgeLhsDfs(board, rack, profile, rackExprs, eqTypes, task,
                    startPos, pos + 1, p1, p2,
                    remCount, tokBuf, typeBuf, chosenBuf, freqMask, rackUsed,
                    ns[0] == 1, false, ns[1], ns[2] == 1, ns[3] == 1, ns[4] == 1, ns[5] == 1,
                    tilesInBag, nodeBudget, deadline, outMoves);
            return;
        }

        // Branch 2: Current cell is empty (or pos == 15 right after board edge)
        // Case 1: Passed both p1 and p2 -> try placing rack '=' + rack RHS (both forward & mirror flip)
        if (pos > p2 && !lastWasOp && depth >= 3 && !eqTypes.isEmpty()) {
            long lhsVal = evaluateRational(tokBuf, depth);
            if (lhsVal != Long.MIN_VALUE) {
                List<Expr> rhsMatches = rackExprs.get(lhsVal);
                if (rhsMatches != null && !rhsMatches.isEmpty()) {
                    for (int eqType : eqTypes) {
                        if (remCount[eqType] <= 0) continue;
                        String eqCh = (profile.sampleTile[eqType].getType() == Tile.Type.BLANK) ? "=" : null;
                        tryPlaceBridgeMove(board, rack, profile, isHoriz, fixed, startPos,
                                tokBuf, typeBuf, chosenBuf, depth, eqType, eqCh,
                                freqMask + profile.unitMask(eqType), rhsMatches, tilesInBag, outMoves);
                    }
                }
            }
        }

        if (pos == 15) return;

        // Case 2 (Split-Side Bridge): Between p1 and p2 -> try placing rack '=' here and bridging p2 on RHS
        if (pos > p1 && pos < p2 && !lastWasOp && depth >= 3 && !eqTypes.isEmpty()) {
            long lhsVal = evaluateRational(tokBuf, depth);
            if (lhsVal != Long.MIN_VALUE) {
                for (int eqType : eqTypes) {
                    if (remCount[eqType] <= 0) continue;
                    String eqCh = (profile.sampleTile[eqType].getType() == Tile.Type.BLANK) ? "=" : null;
                    remCount[eqType]--;
                    tokBuf[depth] = "=";
                    typeBuf[depth] = eqType;
                    chosenBuf[depth] = eqCh;
                    bridgeRhsDfs(board, rack, profile, isHoriz, fixed, startPos, depth + 1, pos + 1, p2, lhsVal,
                            remCount, tokBuf, typeBuf, chosenBuf, rackUsed + 1,
                            true, true, 0, false, false, false, false,
                            tilesInBag, nodeBudget, deadline, outMoves);
                    remCount[eqType]++;
                }
            }
        }

        // Lossless rack capacity pruning before placing another non-'=' tile on LHS
        if (pos <= p2 && (rack.size() - rackUsed) < task.emptyCountInRange(pos, p2)) return;
        if (rackUsed >= rack.size()) return;
        if (!task.hasBoardEquals && rackUsed >= rack.size() - 1) return;

        for (int tId = 0; tId < profile.numRackTypes; tId++) {
            if (remCount[tId] <= 0) continue;
            Tile t = profile.sampleTile[tId];
            if (t.getType() == Tile.Type.EQUALS) continue;

            String[] choices = getExprChoices(t, lastWasOp);
            for (String val : choices) {
                int[] ns = transitionExprSyntax(val, lastWasOp, atStart, digitStreak, curTwoDigit, curIsZero, lastUnaryMinus, lastDiv);
                if (ns == null) continue;

                remCount[tId]--;
                tokBuf[depth] = val;
                typeBuf[depth] = tId;
                chosenBuf[depth] = isSpecialTile(t) ? val : null;

                bridgeLhsDfs(board, rack, profile, rackExprs, eqTypes, task,
                        startPos, pos + 1, p1, p2,
                        remCount, tokBuf, typeBuf, chosenBuf,
                        freqMask + profile.unitMask(tId), rackUsed + 1,
                        ns[0] == 1, false, ns[1], ns[2] == 1, ns[3] == 1, ns[4] == 1, ns[5] == 1,
                        tilesInBag, nodeBudget, deadline, outMoves);

                remCount[tId]++;
                if (nodeBudget[0] <= 0) return;
            }
        }
    }

    private void bridgeRhsDfs(Board board, List<Tile> rack, RackProfile profile,
                              boolean isHoriz, int fixed, int startPos, int rhsStartDepth, int pos,
                              int mustPassPos, long targetVal,
                              int[] remCount, String[] tokBuf, int[] typeBuf, String[] chosenBuf, int rackUsed,
                              boolean lastWasOp, boolean atStart, int digitStreak,
                              boolean curTwoDigit, boolean curIsZero, boolean lastUnaryMinus, boolean lastDiv,
                              int tilesInBag, int[] nodeBudget, long deadline, List<RawPlayMove> outMoves) {

        int totalLen = pos - startPos;
        if (pos > mustPassPos && !lastWasOp && (pos == 15 || isEmptyAt(board, isHoriz, fixed, pos))) {
            int rhsLen = totalLen - rhsStartDepth;
            if (rhsLen >= 1) {
                long rhsVal = evaluateRational(Arrays.copyOfRange(tokBuf, rhsStartDepth, totalLen), rhsLen);
                if (rhsVal == targetVal) {
                    tryPlaceFullBridge(board, rack, profile, isHoriz, fixed, startPos,
                            tokBuf, typeBuf, chosenBuf, totalLen, tilesInBag, outMoves);
                }
            }
        }

        if (nodeBudget[0] <= 0 || pos >= 15 || totalLen >= 14) return;
        if ((--nodeBudget[0] & 63) == 0 && System.currentTimeMillis() > deadline) return;

        if (!isEmptyAt(board, isHoriz, fixed, pos)) {
            String val = getTileAt(board, isHoriz, fixed, pos).getEffectiveValue();
            if (val.equals("=")) return;
            int[] ns = transitionExprSyntax(val, lastWasOp, atStart, digitStreak, curTwoDigit, curIsZero, lastUnaryMinus, lastDiv);
            if (ns == null) return;

            tokBuf[totalLen] = val;
            typeBuf[totalLen] = -1;
            chosenBuf[totalLen] = null;
            bridgeRhsDfs(board, rack, profile, isHoriz, fixed, startPos, rhsStartDepth, pos + 1, mustPassPos, targetVal,
                    remCount, tokBuf, typeBuf, chosenBuf, rackUsed,
                    ns[0] == 1, false, ns[1], ns[2] == 1, ns[3] == 1, ns[4] == 1, ns[5] == 1,
                    tilesInBag, nodeBudget, deadline, outMoves);
        } else {
            if (rackUsed >= rack.size()) return;
            for (int tId = 0; tId < profile.numRackTypes; tId++) {
                if (remCount[tId] <= 0) continue;
                Tile t = profile.sampleTile[tId];
                if (t.getType() == Tile.Type.EQUALS) continue;

                String[] choices = getExprChoices(t, lastWasOp);
                for (String val : choices) {
                    int[] ns = transitionExprSyntax(val, lastWasOp, atStart, digitStreak, curTwoDigit, curIsZero, lastUnaryMinus, lastDiv);
                    if (ns == null) continue;

                    remCount[tId]--;
                    tokBuf[totalLen] = val;
                    typeBuf[totalLen] = tId;
                    chosenBuf[totalLen] = isSpecialTile(t) ? val : null;

                    bridgeRhsDfs(board, rack, profile, isHoriz, fixed, startPos, rhsStartDepth, pos + 1, mustPassPos, targetVal,
                            remCount, tokBuf, typeBuf, chosenBuf, rackUsed + 1,
                            ns[0] == 1, false, ns[1], ns[2] == 1, ns[3] == 1, ns[4] == 1, ns[5] == 1,
                            tilesInBag, nodeBudget, deadline, outMoves);

                    remCount[tId]++;
                    if (nodeBudget[0] <= 0) return;
                }
            }
        }
    }

    private void tryPlaceBridgeMove(Board board, List<Tile> rack, RackProfile profile,
                                    boolean isHoriz, int fixed, int startPos,
                                    String[] lhsToks, int[] lhsTypes, String[] lhsChs, int lhsLen,
                                    int eqType, String eqCh, long usedMaskWithEq,
                                    List<Expr> rhsMatches, int tilesInBag, List<RawPlayMove> outMoves) {
        int eqPos = startPos + lhsLen;
        int forwardTried = 0;
        int mirrorTried = 0;

        for (Expr rhs : rhsMatches) {
            if (!profile.fitsRack(usedMaskWithEq + rhs.freqMask)) continue;

            // (1) Forward placement: [LHS_bridge] = [RHS_from_rack]
            if (forwardTried < 16 && eqPos < 14) {
                int rhsStart = eqPos + 1;
                int rhsEnd = rhsStart + rhs.tokens.length - 1;
                if (rhsEnd < 15 && (rhsEnd + 1 == 15 || isEmptyAt(board, isHoriz, fixed, rhsEnd + 1))) {
                    boolean allRhsEmpty = true;
                    for (int k = 0; k < rhs.tokens.length; k++) {
                        if (!isEmptyAt(board, isHoriz, fixed, rhsStart + k)) {
                            allRhsEmpty = false;
                            break;
                        }
                    }
                    if (allRhsEmpty) {
                        forwardTried++;
                        int[] usedSlots = new int[profile.numRackTypes];
                        List<PlacementRecord> placements = new ArrayList<>();
                        List<String> chosenVals = new ArrayList<>();

                        for (int k = 0; k < lhsLen; k++) {
                            int tId = lhsTypes[k];
                            if (tId == -1) continue;
                            int p = startPos + k;
                            int r = isHoriz ? fixed : p, c = isHoriz ? p : fixed;
                            Tile t = rack.get(profile.indicesByType[tId][usedSlots[tId]++]);
                            t.setChosenValue(lhsChs[k]);
                            board.placeTile(r, c, t);
                            placements.add(new PlacementRecord(r, c, t));
                            chosenVals.add(lhsChs[k]);
                        }

                        if (eqType >= 0) {
                            int r = isHoriz ? fixed : eqPos, c = isHoriz ? eqPos : fixed;
                            Tile t = rack.get(profile.indicesByType[eqType][usedSlots[eqType]++]);
                            t.setChosenValue(eqCh);
                            board.placeTile(r, c, t);
                            placements.add(new PlacementRecord(r, c, t));
                            chosenVals.add(eqCh);
                        }

                        for (int k = 0; k < rhs.tokens.length; k++) {
                            int p = rhsStart + k;
                            int r = isHoriz ? fixed : p, c = isHoriz ? p : fixed;
                            int tId = rhs.typeIds[k];
                            Tile t = rack.get(profile.indicesByType[tId][usedSlots[tId]++]);
                            t.setChosenValue(rhs.chosenVals[k]);
                            board.placeTile(r, c, t);
                            placements.add(new PlacementRecord(r, c, t));
                            chosenVals.add(rhs.chosenVals[k]);
                        }

                        if (!placements.isEmpty() && validatePerpLines(board, placements, isHoriz) && EquationValidator.isValid(board)) {
                            int rawScore = ScoreCalculator.calculateScore(placements, board);
                            double leave = evaluateRackLeaveV2(rack, placements, tilesInBag);
                            double endgameBonus = (tilesInBag == 0 && placements.size() == rack.size()) ? 25.0 : 0.0;
                            double defPenalty = calculateDefensivePenalty(board, placements);
                            double equity = rawScore + leave + endgameBonus - defPenalty;
                            String preview = readMainLineEquation(board, isHoriz, fixed, startPos);
                            outMoves.add(new RawPlayMove(placements, chosenVals, rawScore, equity, preview));
                        }

                        for (PlacementRecord p : placements) {
                            board.placeTile(p.row, p.col, null);
                            p.tile.setChosenValue(null);
                        }
                    }
                }
            }

            // (2) Fix (d) Mirror Flip: [RHS_from_rack] = [LHS_bridge] immediately BEFORE startPos
            // Only when '=' (eqType >= 0) and all RHS tiles come from the rack.
            if (eqType >= 0 && mirrorTried < 16) {
                int mirrorPrefixLen = rhs.tokens.length + 1; // RHS tokens + '='
                int mirrorStart = startPos - mirrorPrefixLen;
                if (mirrorStart >= 0
                        && (mirrorStart == 0 || isEmptyAt(board, isHoriz, fixed, mirrorStart - 1))
                        && (eqPos == 15 || isEmptyAt(board, isHoriz, fixed, eqPos))) {
                    boolean allPrefixEmpty = true;
                    for (int p = mirrorStart; p < startPos; p++) {
                        if (!isEmptyAt(board, isHoriz, fixed, p)) {
                            allPrefixEmpty = false;
                            break;
                        }
                    }
                    if (allPrefixEmpty) {
                        mirrorTried++;
                        int[] usedSlots = new int[profile.numRackTypes];
                        List<PlacementRecord> placements = new ArrayList<>();
                        List<String> chosenVals = new ArrayList<>();

                        // Place [RHS_from_rack] at mirrorStart .. startPos - 2
                        for (int k = 0; k < rhs.tokens.length; k++) {
                            int p = mirrorStart + k;
                            int r = isHoriz ? fixed : p, c = isHoriz ? p : fixed;
                            int tId = rhs.typeIds[k];
                            Tile t = rack.get(profile.indicesByType[tId][usedSlots[tId]++]);
                            t.setChosenValue(rhs.chosenVals[k]);
                            board.placeTile(r, c, t);
                            placements.add(new PlacementRecord(r, c, t));
                            chosenVals.add(rhs.chosenVals[k]);
                        }

                        // Place '=' at startPos - 1
                        {
                            int eqMirrorPos = startPos - 1;
                            int r = isHoriz ? fixed : eqMirrorPos, c = isHoriz ? eqMirrorPos : fixed;
                            Tile t = rack.get(profile.indicesByType[eqType][usedSlots[eqType]++]);
                            t.setChosenValue(eqCh);
                            board.placeTile(r, c, t);
                            placements.add(new PlacementRecord(r, c, t));
                            chosenVals.add(eqCh);
                        }

                        // Place [LHS_bridge] rack tiles at startPos .. startPos + lhsLen - 1
                        for (int k = 0; k < lhsLen; k++) {
                            int tId = lhsTypes[k];
                            if (tId == -1) continue;
                            int p = startPos + k;
                            int r = isHoriz ? fixed : p, c = isHoriz ? p : fixed;
                            Tile t = rack.get(profile.indicesByType[tId][usedSlots[tId]++]);
                            t.setChosenValue(lhsChs[k]);
                            board.placeTile(r, c, t);
                            placements.add(new PlacementRecord(r, c, t));
                            chosenVals.add(lhsChs[k]);
                        }

                        if (!placements.isEmpty() && validatePerpLines(board, placements, isHoriz) && EquationValidator.isValid(board)) {
                            int rawScore = ScoreCalculator.calculateScore(placements, board);
                            double leave = evaluateRackLeaveV2(rack, placements, tilesInBag);
                            double endgameBonus = (tilesInBag == 0 && placements.size() == rack.size()) ? 25.0 : 0.0;
                            double defPenalty = calculateDefensivePenalty(board, placements);
                            double equity = rawScore + leave + endgameBonus - defPenalty;
                            String preview = readMainLineEquation(board, isHoriz, fixed, mirrorStart);
                            outMoves.add(new RawPlayMove(placements, chosenVals, rawScore, equity, preview));
                        }

                        for (PlacementRecord p : placements) {
                            board.placeTile(p.row, p.col, null);
                            p.tile.setChosenValue(null);
                        }
                    }
                }
            }

            if (forwardTried >= 16 && (eqType < 0 || mirrorTried >= 16)) break;
        }
    }

    private void tryPlaceFullBridge(Board board, List<Tile> rack, RackProfile profile,
                                    boolean isHoriz, int fixed, int startPos,
                                    String[] toks, int[] tids, String[] chs, int totalLen,
                                    int tilesInBag, List<RawPlayMove> outMoves) {
        int[] usedSlots = new int[profile.numRackTypes];
        List<PlacementRecord> placements = new ArrayList<>();
        List<String> chosenVals = new ArrayList<>();

        for (int k = 0; k < totalLen; k++) {
            int tId = tids[k];
            if (tId == -1) continue;
            int p = startPos + k;
            int r = isHoriz ? fixed : p, c = isHoriz ? p : fixed;
            Tile t = rack.get(profile.indicesByType[tId][usedSlots[tId]++]);
            t.setChosenValue(chs[k]);
            board.placeTile(r, c, t);
            placements.add(new PlacementRecord(r, c, t));
            chosenVals.add(chs[k]);
        }

        if (!placements.isEmpty() && validatePerpLines(board, placements, isHoriz) && EquationValidator.isValid(board)) {
            int rawScore = ScoreCalculator.calculateScore(placements, board);
            double leave = evaluateRackLeaveV2(rack, placements, tilesInBag);
            double endgameBonus = (tilesInBag == 0 && placements.size() == rack.size()) ? 25.0 : 0.0;
            double defPenalty = calculateDefensivePenalty(board, placements);
            double equity = rawScore + leave + endgameBonus - defPenalty;
            String preview = readMainLineEquation(board, isHoriz, fixed, startPos);
            outMoves.add(new RawPlayMove(placements, chosenVals, rawScore, equity, preview));
        }

        for (PlacementRecord p : placements) {
            board.placeTile(p.row, p.col, null);
            p.tile.setChosenValue(null);
        }
    }

    // =========================================================================
    // 5. ANCHOR FINDER & PLACEMENT VALIDATOR
    // =========================================================================
    private List<AnchorSpot> findPrioritizedAnchors(Board board) {
        List<AnchorSpot> list = new ArrayList<>();
        for (int r = 0; r < 15; r++) {
            for (int c = 0; c < 15; c++) {
                if (board.isEmpty(r, c)) continue;
                Tile t = board.getTileAt(r, c);
                String val = t.getEffectiveValue();
                if (val == null || val.isEmpty()) continue;

                if ((c == 0 || board.isEmpty(r, c - 1)) && (c == 14 || board.isEmpty(r, c + 1))) {
                    int pot = calcLineBonusPotential(board, r, c, true);
                    if (pot > 0) list.add(new AnchorSpot(r, c, true, val, t, pot));
                }
                if ((r == 0 || board.isEmpty(r - 1, c)) && (r == 14 || board.isEmpty(r + 1, c))) {
                    int pot = calcLineBonusPotential(board, r, c, false);
                    if (pot > 0) list.add(new AnchorSpot(r, c, false, val, t, pot));
                }
            }
        }
        list.sort((a, b) -> Integer.compare(b.bonusPotential, a.bonusPotential));
        return list;
    }

    private int calcLineBonusPotential(Board board, int ar, int ac, boolean isHoriz) {
        int score = 1, openCells = 0;
        for (int dir : new int[]{-1, 1}) {
            for (int step = 1; step <= 7; step++) {
                int r = isHoriz ? ar : ar + dir * step;
                int c = isHoriz ? ac + dir * step : ac;
                if (r < 0 || r >= 15 || c < 0 || c >= 15 || !board.isEmpty(r, c)) break;
                openCells++;
                CellType ct = board.getCellType(r, c);
                if (ct == CellType.TRIPLE_EQUATIONS) score += 120;
                else if (ct == CellType.DOUBLE_EQUATIONS) score += 60;
                else if (ct == CellType.TRIPLE_PIECE) score += 28;
                else if (ct == CellType.DOUBLE_PIECE) score += 14;
            }
        }
        return (openCells >= 2) ? score : 0;
    }

    private RawPlayMove tryPlacePlan(Board board, List<Tile> rack, RackProfile profile, EquationPlan plan,
                                     int startR, int startC, boolean isHoriz, int anchorPos, int tilesInBag) {
        int len = plan.tokens.length;
        int endR = isHoriz ? startR : startR + len - 1;
        int endC = isHoriz ? startC + len - 1 : startC;
        if (startR < 0 || startC < 0 || endR >= 15 || endC >= 15) return null;

        int beforeR = isHoriz ? startR : startR - 1, beforeC = isHoriz ? startC - 1 : startC;
        if (beforeR >= 0 && beforeC >= 0 && !board.isEmpty(beforeR, beforeC)) return null;

        int afterR = isHoriz ? endR : endR + 1, afterC = isHoriz ? endC + 1 : endC;
        if (afterR < 15 && afterC < 15 && !board.isEmpty(afterR, afterC)) return null;

        boolean needsCrossCheck = false;
        for (int k = 0; k < len; k++) {
            if (k == anchorPos) continue;
            int r = isHoriz ? startR : startR + k, c = isHoriz ? startC + k : startC;
            if (!board.isEmpty(r, c)) return null;
            if (hasPerpNeighbor(board, r, c, isHoriz)) needsCrossCheck = true;
        }

        int[] usedSlots = new int[profile.numRackTypes];
        List<PlacementRecord> placements = new ArrayList<>(plan.rackTilesUsed);
        List<String> chosenVals = new ArrayList<>(plan.rackTilesUsed);

        for (int k = 0; k < len; k++) {
            if (k == anchorPos) continue;
            int r = isHoriz ? startR : startR + k, c = isHoriz ? startC + k : startC;
            int tId = plan.typeIds[k];
            Tile t = rack.get(profile.indicesByType[tId][usedSlots[tId]++]);
            String ch = plan.chosenVals[k];

            t.setChosenValue(ch);
            board.placeTile(r, c, t);
            placements.add(new PlacementRecord(r, c, t));
            chosenVals.add(ch);
        }

        RawPlayMove result = null;
        boolean valid = !needsCrossCheck || validatePerpLines(board, placements, isHoriz);
        if (valid && EquationValidator.isValid(board)) {
            int rawScore = ScoreCalculator.calculateScore(placements, board);
            double leave = evaluateRackLeaveV2(rack, placements, tilesInBag);
            double endgameBonus = (tilesInBag == 0 && placements.size() == rack.size()) ? 25.0 : 0.0;
            double defPenalty = calculateDefensivePenalty(board, placements);
            double equity = rawScore + leave + endgameBonus - defPenalty;
            String preview = readMainLineEquation(board, isHoriz, isHoriz ? startR : startC, isHoriz ? startC : startR);
            result = new RawPlayMove(placements, chosenVals, rawScore, equity, preview);
        }

        for (PlacementRecord p : placements) {
            board.placeTile(p.row, p.col, null);
            p.tile.setChosenValue(null);
        }
        return result;
    }

    private boolean validatePerpLines(Board board, List<PlacementRecord> placements, boolean mainIsHoriz) {
        for (PlacementRecord p : placements) {
            if (!hasPerpNeighbor(board, p.row, p.col, mainIsHoriz)) continue;
            StringBuilder sb = new StringBuilder();
            int count = 0;
            if (mainIsHoriz) {
                int r = p.row;
                while (r > 0 && !board.isEmpty(r - 1, p.col)) r--;
                while (r < 15 && !board.isEmpty(r, p.col)) { sb.append(board.getTileAt(r, p.col).getEffectiveValue()); count++; r++; }
            } else {
                int c = p.col;
                while (c > 0 && !board.isEmpty(p.row, c - 1)) c--;
                while (c < 15 && !board.isEmpty(p.row, c)) { sb.append(board.getTileAt(p.row, c).getEffectiveValue()); count++; c++; }
            }
            if (count > 1 && (!sb.toString().contains("=") || !EquationValidator.isValidEquation(sb.toString()))) return false;
        }
        return true;
    }

    private String readMainLineEquation(Board board, boolean isHoriz, int fixed, int anyPos) {
        int start = anyPos;
        while (start > 0 && !isEmptyAt(board, isHoriz, fixed, start - 1)) start--;
        int end = anyPos;
        while (end < 14 && !isEmptyAt(board, isHoriz, fixed, end + 1)) end++;
        StringBuilder sb = new StringBuilder();
        for (int p = start; p <= end; p++) {
            Tile t = getTileAt(board, isHoriz, fixed, p);
            if (t != null) sb.append(t.getEffectiveValue());
        }
        return sb.toString();
    }

    // =========================================================================
    // 6. V2.2 RACK LEAVE, DEFENSIVE PENALTY & EXCHANGE CANDIDATE GENERATOR
    // =========================================================================
    private double evaluateRackLeaveV2(List<Tile> rack, List<PlacementRecord> placed, int tilesInBag) {
        Set<Tile> placedSet = Collections.newSetFromMap(new IdentityHashMap<>());
        int usedBlanks = 0;
        for (PlacementRecord p : placed) {
            placedSet.add(p.tile);
            if (p.tile.getType() == Tile.Type.BLANK || p.tile.getFaceValue().isEmpty()) {
                usedBlanks++;
            }
        }

        List<Tile> leaveRack = new ArrayList<>(Math.max(0, rack.size() - placed.size()));
        for (Tile t : rack) {
            if (!placedSet.contains(t)) leaveRack.add(t);
        }

        return evaluateLeaveRackScoreV2(leaveRack, usedBlanks, tilesInBag);
    }

    private double evaluateLeaveRackScoreV2(List<Tile> leaveRack, int usedBlanks, int tilesInBag) {
        int nums = 0, ops = 0, addSubOps = 0, mulDivOps = 0;
        int eqs = 0, keptBlanks = 0, heavy = 0, zeros = 0, remScoreSum = 0;
        double opQuality = 0.0;
        Map<String, Integer> counts = new HashMap<>();

        for (Tile t : leaveRack) {
            String f = t.getFaceValue();
            remScoreSum += t.getScore();
            counts.merge(f, 1, Integer::sum);

            if (t.getType() == Tile.Type.BLANK || f.isEmpty()) {
                keptBlanks++;
            } else if (t.getType() == Tile.Type.EQUALS) {
                eqs++;
            } else if (t.getType() == Tile.Type.OPERATOR) {
                ops++;
                if (f.equals("+/-")) { addSubOps++; opQuality += 3.5; }
                else if (f.equals("+") || f.equals("-")) { addSubOps++; opQuality += 2.5; }
                else if (f.equals("x/÷") || f.equals("×/÷")) { mulDivOps++; opQuality += 1.2; }
                else { mulDivOps++; opQuality += 0.5; }
            } else {
                nums++;
                if (f.length() >= 2) heavy++;
                if (f.equals("0")) zeros++;
            }
        }

        int remCount = nums + ops + eqs + keptBlanks;

        if (tilesInBag == 0) {
            if (remCount == 0) return 0.0;
            double endScore = -(remScoreSum * 1.2);
            if (keptBlanks > 0) endScore += 5.0 * keptBlanks;
            if (eqs == 0 && ops == 0 && keptBlanks == 0) {
                endScore -= (remScoreSum * 0.8 + Math.max(0, remCount - 1) * 2.5);
            } else if (eqs >= 1 && (ops >= 1 || keptBlanks >= 1) && nums >= 1) {
                endScore += 3.0;
            }
            return endScore;
        }

        double blankPenalty = (usedBlanks == 1 && keptBlanks >= 1) ? 18.0 : (usedBlanks * 24.0);
        double score = opQuality - blankPenalty;
        if (remCount == 0) return score;

        if (addSubOps >= 1) {
            if (ops == 2) score += 5.0;
            else if (ops == 3) score += 3.0;
            else if (ops == 1) score += 1.0;
            else if (ops == 4) score -= 2.5;
            else if (ops >= 5) score -= 8.0 * (ops - 4);

            if (mulDivOps == 2) score -= 1.5;
            else if (mulDivOps >= 3) score -= 4.0;
        } else {
            if (ops == 1) score -= 1.5;
            else if (ops == 2) score -= 2.5;
            else if (ops == 3) score -= 4.5;
            else if (ops >= 4) score -= 7.5;
            else if (remCount >= 3 && nums >= 2) score -= 6.0;
            else if (remCount == 2 && nums == 2) score -= 2.0;
        }

        if (eqs == 1) score += 4.5;
        else if (eqs == 2) {
            if (addSubOps >= 2) score += 1.5;
            else if (nums == 0 && ops == 0) score -= 9.5;
            else score -= 5.0;
        } else if (eqs >= 3) score -= (eqs - 1) * 6.0;
        else if (remCount >= 3) score -= 3.0;
        else if (remCount == 2) score -= 1.0;

        if (heavy > 0) {
            score -= (addSubOps >= 2 && heavy <= 2) ? (heavy * 0.8) : (heavy * 3.2);
            if (addSubOps == 0) score -= 3.5;
        }

        if (zeros > 0) {
            score += Math.min(zeros, 2) * 0.5;
        }

        if (nums == 0 && ops > 0) score -= 6.0;

        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            int c = e.getValue();
            if (c > 1) {
                boolean isOpDup = isOperatorStr(e.getKey()) || e.getKey().equals("x/÷") || e.getKey().equals("×/÷");
                score -= (c - 1) * (isOpDup ? 2.8 : 1.5);
            }
        }

        return score;
    }

    private double evaluateKeptCoreEquity(List<Tile> leaveRack, int swappedCount, int tilesInBag) {
        double baseLeave = evaluateLeaveRackScoreV2(leaveRack, 0, tilesInBag);
        int keptBlanks = 0;
        for (Tile t : leaveRack) {
            if (t.getType() == Tile.Type.BLANK || t.getFaceValue().isEmpty()) keptBlanks++;
        }
        double drawBonus = Math.min(10.0, swappedCount * 1.25);
        return baseLeave + drawBonus + keptBlanks * 6.0;
    }

    private List<MoveCandidate> generateExchangeCandidates(List<Tile> rack, int tilesInBag, boolean isFirstTurn) {
        int maxSwap = Math.min(rack.size(), tilesInBag);
        if (maxSwap <= 0) return Collections.emptyList();

        List<MoveCandidate> exchanges = new ArrayList<>();
        Set<Integer> seenMasks = new HashSet<>();

        // Strategy 1: Pro Core swap (proven HeuristicBot strategy)
        addExchangeOption(rack, chooseProSwapIndices(rack, isFirstTurn), maxSwap, tilesInBag, "PRO-CORE", seenMasks, exchanges);

        // Strategy 2: Dump All (up to maxSwap worst tiles / all 8 when bag >= 8)
        List<Integer> dumpAll = new ArrayList<>(rack.size());
        for (int i = 0; i < rack.size(); i++) dumpAll.add(i);
        addExchangeOption(rack, dumpAll, maxSwap, tilesInBag, "DUMP-ALL", seenMasks, exchanges);

        // Strategy 3: Keep Blanks + 1 '=' only (pure bingo dig)
        addExchangeOption(rack, buildKeepBlanksAndEqSwap(rack), maxSwap, tilesInBag, "KEEP-BLANK-EQ", seenMasks, exchanges);

        // Strategy 4: Keep Blanks + 1 '=' + 1 best flexible digit (0, 1, 2, 3, 4, 6, 8...)
        addExchangeOption(rack, buildKeepEqAndBestDigitSwap(rack), maxSwap, tilesInBag, "KEEP-EQ-DIGIT", seenMasks, exchanges);

        // Strategy 5: Keep Blanks + 1 '=' + up to 2 best operators (+/-, +, -, x/÷)
        addExchangeOption(rack, buildKeepEqAndOpsSwap(rack), maxSwap, tilesInBag, "KEEP-EQ-OPS", seenMasks, exchanges);

        // Strategy 6: Conservative trim (dump heavy unsupported numbers & duplicates)
        addExchangeOption(rack, buildConservativeTrimSwap(rack), maxSwap, tilesInBag, "TRIM-HEAVY-DUPS", seenMasks, exchanges);

        return exchanges;
    }

    private void addExchangeOption(List<Tile> rack, List<Integer> rawIndices, int maxSwap, int tilesInBag,
                                   String tag, Set<Integer> seenMasks, List<MoveCandidate> out) {
        if (rawIndices == null || rawIndices.isEmpty()) return;

        // Deduplicate & sort indices; if exceeding maxSwap, drop the highest-utility tiles from swap list first
        Set<Integer> unique = new LinkedHashSet<>(rawIndices);
        List<Integer> indices = new ArrayList<>();
        for (int idx : unique) {
            if (idx >= 0 && idx < rack.size()) indices.add(idx);
        }
        if (indices.isEmpty()) return;

        if (indices.size() > maxSwap) {
            indices.sort(Comparator.comparingInt(i -> tileKeepPriority(rack.get(i))));
            indices = new ArrayList<>(indices.subList(0, maxSwap));
        }
        Collections.sort(indices);

        int mask = 0;
        for (int idx : indices) mask |= (1 << idx);
        if (!seenMasks.add(mask)) return;

        List<Tile> swappedTiles = new ArrayList<>(indices.size());
        List<Tile> leaveRack = new ArrayList<>(rack.size() - indices.size());
        for (int i = 0; i < rack.size(); i++) {
            if ((mask & (1 << i)) != 0) swappedTiles.add(rack.get(i));
            else leaveRack.add(rack.get(i));
        }

        double equity = evaluateKeptCoreEquity(leaveRack, swappedTiles.size(), tilesInBag);
        String preview = String.format("EXCHANGE(%s) %d %s | keep %s",
                tag, swappedTiles.size(), formatTileList(swappedTiles), formatTileList(leaveRack));

        out.add(MoveCandidate.exchange(indices, swappedTiles, leaveRack, equity, preview));
    }

    private int tileKeepPriority(Tile t) {
        String f = t.getFaceValue();
        if (t.getType() == Tile.Type.BLANK || f.isEmpty()) return 100;
        if (t.getType() == Tile.Type.EQUALS) return 85;
        if (f.equals("+/-")) return 75;
        if (f.equals("+") || f.equals("-")) return 65;
        if (f.equals("x/÷") || f.equals("×/÷")) return 55;
        if (f.equals("0") || f.equals("1") || f.equals("2") || f.equals("3") || f.equals("4")) return 45;
        if (t.getType() == Tile.Type.NUMBER && f.length() == 1) return 35;
        if (f.equals("x")) return 25;
        if (f.equals("÷")) return 15;
        return 10; // heavy 2-digit numbers swapped first when trimming to maxSwap
    }

    private List<Integer> buildKeepBlanksAndEqSwap(List<Tile> rack) {
        boolean[] keep = new boolean[rack.size()];
        int keptEq = 0;
        for (int i = 0; i < rack.size(); i++) {
            Tile t = rack.get(i);
            if (t.getType() == Tile.Type.BLANK || t.getFaceValue().isEmpty()) {
                keep[i] = true;
            } else if (t.getType() == Tile.Type.EQUALS && keptEq < 1) {
                keep[i] = true;
                keptEq++;
            }
        }
        return toSwapIndices(keep);
    }

    private List<Integer> buildKeepEqAndBestDigitSwap(List<Tile> rack) {
        boolean[] keep = new boolean[rack.size()];
        int keptEq = 0;
        for (int i = 0; i < rack.size(); i++) {
            Tile t = rack.get(i);
            if (t.getType() == Tile.Type.BLANK || t.getFaceValue().isEmpty()) {
                keep[i] = true;
            } else if (t.getType() == Tile.Type.EQUALS && keptEq < 1) {
                keep[i] = true;
                keptEq++;
            }
        }
        String[] digitPref = {"0", "1", "2", "3", "4", "6", "8", "5", "9", "7"};
        outer:
        for (String d : digitPref) {
            for (int i = 0; i < rack.size(); i++) {
                if (!keep[i] && rack.get(i).getFaceValue().equals(d)) {
                    keep[i] = true;
                    break outer;
                }
            }
        }
        return toSwapIndices(keep);
    }

    private List<Integer> buildKeepEqAndOpsSwap(List<Tile> rack) {
        boolean[] keep = new boolean[rack.size()];
        int keptEq = 0, keptOps = 0;
        Set<String> keptOpFaces = new HashSet<>();

        for (int i = 0; i < rack.size(); i++) {
            Tile t = rack.get(i);
            if (t.getType() == Tile.Type.BLANK || t.getFaceValue().isEmpty()) {
                keep[i] = true;
            } else if (t.getType() == Tile.Type.EQUALS && keptEq < 1) {
                keep[i] = true;
                keptEq++;
            }
        }
        String[] opPref = {"+/-", "+", "-", "x/÷", "×/÷", "x"};
        for (String op : opPref) {
            for (int i = 0; i < rack.size(); i++) {
                if (keptOps >= 2) break;
                if (!keep[i] && rack.get(i).getFaceValue().equals(op) && !keptOpFaces.contains(op)) {
                    keep[i] = true;
                    keptOps++;
                    keptOpFaces.add(op);
                }
            }
        }
        return toSwapIndices(keep);
    }

    private List<Integer> buildConservativeTrimSwap(List<Tile> rack) {
        boolean[] keep = new boolean[rack.size()];
        int keptEq = 0, keptOps = 0, keptHeavy = 0;
        Set<String> seenFaces = new HashSet<>();

        for (int i = 0; i < rack.size(); i++) {
            Tile t = rack.get(i);
            String f = t.getFaceValue();
            if (t.getType() == Tile.Type.BLANK || f.isEmpty()) {
                keep[i] = true;
            } else if (t.getType() == Tile.Type.EQUALS) {
                if (keptEq < 1) { keep[i] = true; keptEq++; }
            } else if (t.getType() == Tile.Type.OPERATOR) {
                if (!f.equals("÷") && keptOps < 2 && seenFaces.add(f)) {
                    keep[i] = true;
                    keptOps++;
                }
            } else if (t.getType() == Tile.Type.NUMBER) {
                if (f.length() == 1 && seenFaces.add(f)) {
                    keep[i] = true;
                } else if (f.length() >= 2 && keptHeavy < 1 && seenFaces.add(f)) {
                    keep[i] = true;
                    keptHeavy++;
                }
            }
        }
        return toSwapIndices(keep);
    }

    private List<Integer> chooseProSwapIndices(List<Tile> rack, boolean isOpeningTurn) {
        boolean[] keep = new boolean[rack.size()];
        int keptEq = 0, keptOps = 0, keptAddSub = 0, keptNums = 0, keptHeavy = 0;
        boolean hasBlank = false;
        Set<String> keptFaces = new HashSet<>();

        for (int i = 0; i < rack.size(); i++) {
            if (rack.get(i).getType() == Tile.Type.BLANK) {
                keep[i] = true;
                hasBlank = true;
            }
        }
        for (int i = 0; i < rack.size(); i++) {
            if (rack.get(i).getType() == Tile.Type.EQUALS && keptEq < 1) {
                keep[i] = true; keptEq++;
            }
        }
        for (int i = 0; i < rack.size(); i++) {
            if (!keep[i] && rack.get(i).getFaceValue().equals("+/-") && keptOps < 2) {
                keep[i] = true; keptOps++; keptAddSub++; keptFaces.add("+/-");
            }
        }
        for (int i = 0; i < rack.size(); i++) {
            String f = rack.get(i).getFaceValue();
            if (!keep[i] && (f.equals("+") || f.equals("-")) && keptOps < 2 && !keptFaces.contains(f)) {
                keep[i] = true; keptOps++; keptAddSub++; keptFaces.add(f);
            }
        }

        boolean openingDig = isOpeningTurn && !hasBlank && (keptEq == 0);
        if (isOpeningTurn) {
            int maxPremiumHeavy = (keptAddSub >= 2) ? 2 : 1;
            for (String targetHeavy : new String[]{"19", "17", "13"}) {
                if (keptHeavy >= maxPremiumHeavy) break;
                for (int i = 0; i < rack.size(); i++) {
                    if (!keep[i] && rack.get(i).getFaceValue().equals(targetHeavy)) {
                        keep[i] = true; keptNums++; keptHeavy++; keptFaces.add(targetHeavy);
                        break;
                    }
                }
            }
        }
        if (keptHeavy == 0 && (keptAddSub >= 2 || (hasBlank && keptAddSub >= 1))) {
            for (String goodHeavy : new String[]{"20", "18", "16", "15", "14", "12", "11", "10"}) {
                boolean picked = false;
                for (int i = 0; i < rack.size(); i++) {
                    if (!keep[i] && rack.get(i).getFaceValue().equals(goodHeavy)) {
                        keep[i] = true; keptNums++; keptHeavy++; keptFaces.add(goodHeavy);
                        picked = true;
                        break;
                    }
                }
                if (picked) break;
            }
        }

        boolean allowDualMulDiv = !openingDig || (keptAddSub == 0);
        if (allowDualMulDiv) {
            for (int i = 0; i < rack.size(); i++) {
                String f = rack.get(i).getFaceValue();
                if (!keep[i] && (f.equals("x/÷") || f.equals("×/÷")) && keptOps < 2 && !keptFaces.contains(f)) {
                    keep[i] = true; keptOps++; keptFaces.add(f);
                }
            }
        }
        boolean readyOpeningWithBlank = isOpeningTurn && hasBlank && keptEq >= 1 && keptAddSub == 1 && keptHeavy >= 1;
        if ((!isOpeningTurn && keptOps == 0) || (readyOpeningWithBlank && keptOps < 2)) {
            for (int i = 0; i < rack.size(); i++) {
                if (!keep[i] && rack.get(i).getFaceValue().equals("x") && keptOps < 2) {
                    keep[i] = true; keptOps++; keptFaces.add("x");
                    break;
                }
            }
        }

        int maxKeepNums;
        if (openingDig) maxKeepNums = 0;
        else if (hasBlank && (keptEq == 0 || keptAddSub == 0)) maxKeepNums = 1;
        else maxKeepNums = 3;

        for (int i = 0; i < rack.size(); i++) {
            Tile t = rack.get(i);
            String f = t.getFaceValue();
            if (!keep[i] && t.getType() == Tile.Type.NUMBER && keptNums < maxKeepNums) {
                if (f.length() == 1 && !f.equals("0") && !keptFaces.contains(f)) {
                    keep[i] = true; keptNums++; keptFaces.add(f);
                }
            }
        }

        List<Integer> swapIndices = toSwapIndices(keep);
        if (swapIndices.isEmpty()) {
            for (int i = 0; i < rack.size() && swapIndices.size() < 3; i++) {
                if (rack.get(i).getType() != Tile.Type.BLANK && rack.get(i).getType() != Tile.Type.EQUALS) {
                    swapIndices.add(i);
                }
            }
            if (swapIndices.isEmpty() && !rack.isEmpty()) swapIndices.add(0);
        }
        return swapIndices;
    }

    private List<Integer> toSwapIndices(boolean[] keep) {
        List<Integer> swap = new ArrayList<>();
        for (int i = 0; i < keep.length; i++) {
            if (!keep[i]) swap.add(i);
        }
        return swap;
    }

    private String formatTileList(List<Tile> tiles) {
        if (tiles.isEmpty()) return "[]";
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < tiles.size(); i++) {
            if (i > 0) sb.append(",");
            String f = tiles.get(i).getFaceValue();
            sb.append(f.isEmpty() ? "BLANK" : f);
        }
        sb.append("]");
        return sb.toString();
    }

    private double calculateDefensivePenalty(Board board, List<PlacementRecord> placements) {
        if (placements.isEmpty()) return 0.0;

        Set<Integer> placedSet = new HashSet<>();
        for (PlacementRecord p : placements) placedSet.add(p.row * 15 + p.col);

        boolean isHoriz;
        if (placements.size() > 1) {
            isHoriz = (placements.get(0).row == placements.get(1).row);
        } else {
            int r = placements.get(0).row, c = placements.get(0).col;
            isHoriz = (c > 0 && !board.isEmpty(r, c - 1)) || (c < 14 && !board.isEmpty(r, c + 1));
        }

        int fixed = isHoriz ? placements.get(0).row : placements.get(0).col;
        int anyPos = isHoriz ? placements.get(0).col : placements.get(0).row;

        int lineStart = anyPos;
        while (lineStart > 0 && !isEmptyAt(board, isHoriz, fixed, lineStart - 1)) lineStart--;
        int lineEnd = anyPos;
        while (lineEnd < 14 && !isEmptyAt(board, isHoriz, fixed, lineEnd + 1)) lineEnd++;

        double penalty = 0.0;
        Set<Integer> checkedEmpty = new HashSet<>();

        int lineLen = lineEnd - lineStart + 1;
        boolean headOpenedBonus = false;
        boolean tailOpenedBonus = false;

        for (boolean checkTail : new boolean[]{false, true}) {
            int boundaryPos = checkTail ? lineEnd : lineStart;
            if (!placedSet.contains(isHoriz ? fixed * 15 + boundaryPos : boundaryPos * 15 + fixed)) continue;

            int dir = checkTail ? 1 : -1;
            boolean isZeroTerm = isZeroTermAtBoundary(board, isHoriz, fixed, lineStart, lineEnd, checkTail);
            int maxScan = isZeroTerm ? 8 : 3;

            double bestLineThreat = 0.0;
            int emptyCount = 0;

            for (int step = 1; step <= maxScan; step++) {
                int pos = boundaryPos + dir * step;
                if (pos < 0 || pos >= 15 || !isEmptyAt(board, isHoriz, fixed, pos)) break;
                emptyCount++;

                int r = isHoriz ? fixed : pos, c = isHoriz ? pos : fixed;
                CellType ct = board.getCellType(r, c);
                if (ct != CellType.TRIPLE_EQUATIONS && ct != CellType.DOUBLE_EQUATIONS) continue;

                double threat = 0.0;
                if (step == 1) {
                    checkedEmpty.add(r * 15 + c);
                    if (checkTail) tailOpenedBonus = true;
                    else headOpenedBonus = true;
                    if (ct == CellType.TRIPLE_EQUATIONS) threat = isZeroTerm ? 40.0 : 24.0;
                    else threat = isZeroTerm ? 20.0 : 12.0;
                } else if (isZeroTerm) {
                    if (ct == CellType.TRIPLE_EQUATIONS) {
                        threat = (step <= 4) ? 38.0 : (step <= 6 ? 34.0 : 28.0);
                    } else {
                        threat = (step <= 4) ? 18.0 : (step <= 6 ? 14.0 : 10.0);
                    }
                } else if (step == 2) {
                    threat = (ct == CellType.TRIPLE_EQUATIONS) ? 18.0 : 8.0;
                } else if (step == 3 && lineLen >= 6) {
                    threat = (ct == CellType.TRIPLE_EQUATIONS) ? 12.0 : 5.0;
                }

                if (threat > bestLineThreat) bestLineThreat = threat;
            }

            if (isZeroTerm && emptyCount >= 2 && bestLineThreat == 0.0) {
                bestLineThreat = 5.0;
            }
            penalty += bestLineThreat;
        }

        if (headOpenedBonus && tailOpenedBonus) {
            penalty += 22.0;
        }

        int[][] dirs = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
        for (PlacementRecord p : placements) {
            for (int[] d : dirs) {
                int nr = p.row + d[0], nc = p.col + d[1];
                if (nr < 0 || nr >= 15 || nc < 0 || nc >= 15 || !board.isEmpty(nr, nc)) continue;

                int key = nr * 15 + nc;
                if (!checkedEmpty.add(key)) continue;

                CellType ct = board.getCellType(nr, nc);
                if (ct != CellType.TRIPLE_EQUATIONS && ct != CellType.DOUBLE_EQUATIONS) continue;

                boolean alreadyOpenBefore = false;
                for (int[] d2 : dirs) {
                    int ar = nr + d2[0], ac = nc + d2[1];
                    if (ar >= 0 && ar < 15 && ac >= 0 && ac < 15 && !board.isEmpty(ar, ac)) {
                        if (!placedSet.contains(ar * 15 + ac)) {
                            alreadyOpenBefore = true;
                            break;
                        }
                    }
                }
                if (!alreadyOpenBefore) {
                    if (ct == CellType.TRIPLE_EQUATIONS) penalty += 18.0;
                    else if (ct == CellType.DOUBLE_EQUATIONS) penalty += 5.0;
                }
            }
        }
        return penalty;
    }

    private boolean isZeroTermAtBoundary(Board board, boolean isHoriz, int fixed,
                                         int lineStart, int lineEnd, boolean checkTail) {
        int pos = checkTail ? lineEnd : lineStart;
        int dir = checkTail ? -1 : 1;

        while (pos >= lineStart && pos <= lineEnd) {
            String v = getTileAt(board, isHoriz, fixed, pos).getEffectiveValue();
            if (v.equals("+") || v.equals("-") || v.equals("=")) break;

            if (v.equals("0")) {
                boolean prevIsDigit = (pos - 1 >= lineStart)
                        && getTileAt(board, isHoriz, fixed, pos - 1).getEffectiveValue().matches("[0-9]");
                boolean nextIsDigit = (pos + 1 <= lineEnd)
                        && getTileAt(board, isHoriz, fixed, pos + 1).getEffectiveValue().matches("[0-9]");
                if (!prevIsDigit && !nextIsDigit) return true;
            }
            pos += dir;
        }
        return false;
    }

    // =========================================================================
    // 7. COMMUTATIVE MULTIPLIER OPTIMIZER
    // =========================================================================
    private void optimizeTopCandidateMoves(Board board, List<Tile> rack,
                                           List<RawPlayMove> allValidMoves, int tilesInBag) {
        int limit = Math.min(25, allValidMoves.size());
        List<RawPlayMove> extras = new ArrayList<>();
        Set<String> seenLayouts = new HashSet<>();

        for (int i = 0; i < limit; i++) {
            RawPlayMove mv = allValidMoves.get(i);
            if (mv.placements.size() < 2) continue;

            boolean isHoriz = (mv.placements.get(0).row == mv.placements.get(1).row);
            List<PlacedSlot> slots = new ArrayList<>(mv.placements.size());
            for (int k = 0; k < mv.placements.size(); k++) {
                PlacementRecord p = mv.placements.get(k);
                slots.add(new PlacedSlot(p.row, p.col, p.tile, mv.chosenValues.get(k)));
            }
            slots.sort(Comparator.comparingInt(s -> isHoriz ? s.col : s.row));

            for (int a = 0; a < slots.size(); a++) {
                for (int b = a + 1; b < slots.size(); b++) {
                    if (slots.get(a).effVal.equals(slots.get(b).effVal)
                            && slots.get(a).tile.getScore() != slots.get(b).tile.getScore()) {
                        List<PlacedSlot> swapped = new ArrayList<>(slots);
                        Collections.swap(swapped, a, b);
                        tryEvaluateReordered(board, rack, slots, swapped, isHoriz, tilesInBag, seenLayouts, extras);
                    }
                }
            }

            int runStart = 0;
            while (runStart < slots.size()) {
                int runEnd = runStart;
                while (runEnd + 1 < slots.size()) {
                    int pCur = isHoriz ? slots.get(runEnd).col : slots.get(runEnd).row;
                    int pNxt = isHoriz ? slots.get(runEnd + 1).col : slots.get(runEnd + 1).row;
                    if (pNxt == pCur + 1) runEnd++;
                    else break;
                }

                if (runEnd - runStart + 1 >= 3) {
                    trySwapMulFactors(board, rack, slots, slots, runStart, runEnd, isHoriz, tilesInBag, seenLayouts, extras);

                    List<List<PlacedSlot>> termVariants = generateAdditiveTermSwaps(slots, runStart, runEnd);
                    for (List<PlacedSlot> tv : termVariants) {
                        tryEvaluateReordered(board, rack, slots, tv, isHoriz, tilesInBag, seenLayouts, extras);
                        trySwapMulFactors(board, rack, slots, tv, runStart, runEnd, isHoriz, tilesInBag, seenLayouts, extras);
                    }
                }
                runStart = runEnd + 1;
            }
        }

        allValidMoves.addAll(extras);
    }

    private void trySwapMulFactors(Board board, List<Tile> rack, List<PlacedSlot> coords,
                                   List<PlacedSlot> current, int runStart, int runEnd,
                                   boolean isHoriz, int tilesInBag,
                                   Set<String> seenLayouts, List<RawPlayMove> outMoves) {
        for (int i = runStart + 1; i < runEnd; i++) {
            String op = current.get(i).effVal;
            if (!op.equals("x") && !op.equals("*")) continue;

            int lStart = i - 1;
            while (lStart >= runStart && !isOpOrEq(current.get(lStart).effVal)) lStart--;
            lStart++;
            if (lStart > i - 1) continue;

            if (lStart > runStart) {
                String prevOp = current.get(lStart - 1).effVal;
                if (prevOp.equals("÷") || prevOp.equals("/")) continue;
            }

            int rEnd = i + 1;
            while (rEnd <= runEnd && !isOpOrEq(current.get(rEnd).effVal)) rEnd++;
            rEnd--;
            if (rEnd < i + 1) continue;

            List<PlacedSlot> reordered = new ArrayList<>(current.size());
            for (int k = 0; k < lStart; k++) reordered.add(current.get(k));
            for (int k = i + 1; k <= rEnd; k++) reordered.add(current.get(k));
            reordered.add(current.get(i));
            for (int k = lStart; k <= i - 1; k++) reordered.add(current.get(k));
            for (int k = rEnd + 1; k < current.size(); k++) reordered.add(current.get(k));

            tryEvaluateReordered(board, rack, coords, reordered, isHoriz, tilesInBag, seenLayouts, outMoves);
        }
    }

    private List<List<PlacedSlot>> generateAdditiveTermSwaps(List<PlacedSlot> slots, int runStart, int runEnd) {
        List<List<PlacedSlot>> variants = new ArrayList<>();
        int segStart = runStart;
        while (segStart <= runEnd) {
            int segEnd = segStart;
            while (segEnd <= runEnd && !slots.get(segEnd).effVal.equals("=")) segEnd++;
            segEnd--;

            if (segEnd - segStart + 1 >= 3) {
                List<int[]> terms = new ArrayList<>();
                int tStart = segStart;
                boolean firstSigned = slots.get(segStart).effVal.equals("+") || slots.get(segStart).effVal.equals("-");
                for (int k = segStart + 1; k <= segEnd; k++) {
                    String v = slots.get(k).effVal;
                    if ((v.equals("+") || v.equals("-")) && !isOpOrEq(slots.get(k - 1).effVal)) {
                        terms.add(new int[]{tStart, k - 1, (tStart == segStart && !firstSigned) ? 0 : 1});
                        tStart = k;
                    }
                }
                terms.add(new int[]{tStart, segEnd, (tStart == segStart && !firstSigned) ? 0 : 1});

                if (terms.size() >= 2) {
                    for (int a = 0; a < terms.size(); a++) {
                        for (int b = a + 1; b < terms.size(); b++) {
                            int[] ta = terms.get(a);
                            int[] tb = terms.get(b);
                            List<PlacedSlot> reordered = new ArrayList<>(slots.size());
                            for (int k = 0; k < segStart; k++) reordered.add(slots.get(k));

                            if (ta[2] == 1 && tb[2] == 1) {
                                for (int idx = 0; idx < terms.size(); idx++) {
                                    int[] src = (idx == a) ? tb : (idx == b ? ta : terms.get(idx));
                                    for (int k = src[0]; k <= src[1]; k++) reordered.add(slots.get(k));
                                }
                            } else if (a == 0 && ta[2] == 0 && slots.get(tb[0]).effVal.equals("+")) {
                                for (int k = tb[0] + 1; k <= tb[1]; k++) reordered.add(slots.get(k));
                                for (int idx = 1; idx < terms.size(); idx++) {
                                    if (idx == b) {
                                        reordered.add(slots.get(tb[0]));
                                        for (int k = ta[0]; k <= ta[1]; k++) reordered.add(slots.get(k));
                                    } else {
                                        int[] src = terms.get(idx);
                                        for (int k = src[0]; k <= src[1]; k++) reordered.add(slots.get(k));
                                    }
                                }
                            } else {
                                continue;
                            }

                            for (int k = segEnd + 1; k < slots.size(); k++) reordered.add(slots.get(k));
                            variants.add(reordered);
                        }
                    }
                }
            }
            segStart = segEnd + 2;
        }
        return variants;
    }

    private void tryEvaluateReordered(Board board, List<Tile> rack,
                                      List<PlacedSlot> coords, List<PlacedSlot> items,
                                      boolean isHoriz, int tilesInBag,
                                      Set<String> seenLayouts, List<RawPlayMove> outMoves) {
        int n = coords.size();
        StringBuilder keySb = new StringBuilder();
        for (int k = 0; k < n; k++) {
            PlacedSlot c = coords.get(k);
            PlacedSlot it = items.get(k);
            keySb.append(c.row).append(',').append(c.col).append(':')
                 .append(it.effVal).append('#').append(it.tile.getScore()).append(';');
        }
        if (!seenLayouts.add(keySb.toString())) return;

        List<PlacementRecord> placements = new ArrayList<>(n);
        List<String> chosenVals = new ArrayList<>(n);

        for (int k = 0; k < n; k++) {
            PlacedSlot c = coords.get(k);
            PlacedSlot it = items.get(k);
            it.tile.setChosenValue(it.chosenVal);
            board.placeTile(c.row, c.col, it.tile);
            placements.add(new PlacementRecord(c.row, c.col, it.tile));
            chosenVals.add(it.chosenVal);
        }

        if (validatePerpLines(board, placements, isHoriz) && EquationValidator.isValid(board)) {
            int rawScore = ScoreCalculator.calculateScore(placements, board);
            double leave = evaluateRackLeaveV2(rack, placements, tilesInBag);
            double endgameBonus = (tilesInBag == 0 && placements.size() == rack.size()) ? 25.0 : 0.0;
            double defPenalty = calculateDefensivePenalty(board, placements);
            double equity = rawScore + leave + endgameBonus - defPenalty;
            int fixed = isHoriz ? coords.get(0).row : coords.get(0).col;
            int anyPos = isHoriz ? coords.get(0).col : coords.get(0).row;
            String preview = readMainLineEquation(board, isHoriz, fixed, anyPos);
            outMoves.add(new RawPlayMove(placements, chosenVals, rawScore, equity, preview));
        }

        for (PlacementRecord p : placements) {
            board.placeTile(p.row, p.col, null);
            p.tile.setChosenValue(null);
        }
    }

    // =========================================================================
    // 8. EXACT RATIONAL ARITHMETIC & LOW-LEVEL HELPERS
    // =========================================================================
    private static long encodeRational(long rn, long rd) {
        if (rd == 0) return Long.MIN_VALUE;
        if (rd < 0) { rn = -rn; rd = -rd; }
        long g = gcdStatic(Math.abs(rn), rd);
        rn /= g; rd /= g;
        if (Math.abs(rn) > RAT_OFFSET || rd > 1_000_000L) return Long.MIN_VALUE;
        return ((rn + RAT_OFFSET) << 21) | rd;
    }

    private static long decodeNum(long key) { return (key >>> 21) - RAT_OFFSET; }
    private static long decodeDen(long key) { return key & DEN_MASK; }

    private static long addRational(long k1, long k2) {
        if (k1 == Long.MIN_VALUE || k2 == Long.MIN_VALUE) return Long.MIN_VALUE;
        long n1 = decodeNum(k1), d1 = decodeDen(k1), n2 = decodeNum(k2), d2 = decodeDen(k2);
        return encodeRational(n1 * d2 + n2 * d1, d1 * d2);
    }

    private static long subRational(long k1, long k2) {
        if (k1 == Long.MIN_VALUE || k2 == Long.MIN_VALUE) return Long.MIN_VALUE;
        long n1 = decodeNum(k1), d1 = decodeDen(k1), n2 = decodeNum(k2), d2 = decodeDen(k2);
        return encodeRational(n1 * d2 - n2 * d1, d1 * d2);
    }

    private static long mulRational(long k1, long k2) {
        if (k1 == Long.MIN_VALUE || k2 == Long.MIN_VALUE) return Long.MIN_VALUE;
        return encodeRational(decodeNum(k1) * decodeNum(k2), decodeDen(k1) * decodeDen(k2));
    }

    private static long divRational(long k1, long k2) {
        if (k1 == Long.MIN_VALUE || k2 == Long.MIN_VALUE) return Long.MIN_VALUE;
        long n2 = decodeNum(k2);
        if (n2 == 0) return Long.MIN_VALUE;
        return encodeRational(decodeNum(k1) * decodeDen(k2), decodeDen(k1) * n2);
    }

    private static long gcdStatic(long a, long b) {
        while (b != 0) { long t = a % b; a = b; b = t; }
        return a == 0 ? 1 : a;
    }

    private long evaluateRational(String[] tokens, int len) {
        if (len <= 0) return Long.MIN_VALUE;
        long[] nums = new long[len], dens = new long[len];
        char[] ops = new char[len];
        int numCount = 0, opCount = 0, i = 0;
        boolean negFirst = false;
        if (tokens[0].equals("-")) { negFirst = true; i = 1; }

        long curVal = 0;
        boolean buildingNum = false;
        for (; i < len; i++) {
            String tok = tokens[i];
            if (isOperatorStr(tok)) {
                if (!buildingNum) return Long.MIN_VALUE;
                nums[numCount] = negFirst ? -curVal : curVal; dens[numCount] = 1; numCount++;
                negFirst = false; curVal = 0; buildingNum = false;
                ops[opCount++] = tok.charAt(0);
            } else {
                long d = Long.parseLong(tok);
                curVal = buildingNum ? (curVal * 10 + d) : d;
                buildingNum = true;
            }
        }
        if (!buildingNum) return Long.MIN_VALUE;
        nums[numCount] = negFirst ? -curVal : curVal; dens[numCount] = 1; numCount++;

        for (int k = 0; k < opCount; k++) {
            char op = ops[k];
            if (op == 'x' || op == '*' || op == '÷' || op == '/') {
                long n1 = nums[k], d1 = dens[k], n2 = nums[k + 1], d2 = dens[k + 1], rn, rd;
                if (op == 'x' || op == '*') { rn = n1 * n2; rd = d1 * d2; }
                else { if (n2 == 0) return Long.MIN_VALUE; rn = n1 * d2; rd = d1 * n2; }
                if (rd < 0) { rn = -rn; rd = -rd; }
                long g = gcdStatic(Math.abs(rn), rd); rn /= g; rd /= g;
                if (Math.abs(rn) > RAT_OFFSET || rd > 1_000_000L) return Long.MIN_VALUE;
                nums[k] = rn; dens[k] = rd;
                for (int m = k + 1; m < numCount - 1; m++) { nums[m] = nums[m + 1]; dens[m] = dens[m + 1]; }
                for (int m = k; m < opCount - 1; m++) ops[m] = ops[m + 1];
                numCount--; opCount--; k--;
            }
        }

        long rn = nums[0], rd = dens[0];
        for (int k = 0; k < opCount; k++) {
            long n2 = nums[k + 1], d2 = dens[k + 1];
            rn = (ops[k] == '+') ? (rn * d2 + n2 * rd) : (rn * d2 - n2 * rd);
            rd = rd * d2;
            long g = gcdStatic(Math.abs(rn), rd); rn /= g; rd /= g;
            if (Math.abs(rn) > RAT_OFFSET || rd > 1_000_000L) return Long.MIN_VALUE;
        }
        return encodeRational(rn, rd);
    }

    private List<int[]> getAddSubTypeChoices(RackProfile profile) {
        List<int[]> res = new ArrayList<>();
        for (int t = 0; t < profile.numRackTypes; t++) {
            Tile tile = profile.sampleTile[t];
            String f = tile.getFaceValue();
            if (f.equals("+")) res.add(new int[]{t, 1});
            else if (f.equals("-")) res.add(new int[]{t, 0});
            else if (f.equals("+/-") || tile.getType() == Tile.Type.BLANK || f.isEmpty()) {
                res.add(new int[]{t, 1});
                res.add(new int[]{t, 0});
            }
        }
        return res;
    }

    private List<int[]> getMulDivTypeChoices(RackProfile profile) {
        List<int[]> res = new ArrayList<>();
        for (int t = 0; t < profile.numRackTypes; t++) {
            Tile tile = profile.sampleTile[t];
            String f = tile.getFaceValue();
            if (f.equals("x")) res.add(new int[]{t, 2});
            else if (f.equals("÷")) res.add(new int[]{t, 3});
            else if (f.equals("x/÷") || f.equals("×/÷") || tile.getType() == Tile.Type.BLANK || f.isEmpty()) {
                res.add(new int[]{t, 2});
                res.add(new int[]{t, 3});
            }
        }
        return res;
    }

    private String opCodeToStr(int code) {
        switch (code) {
            case 1: return "+";
            case 0: return "-";
            case 2: return "x";
            default: return "÷";
        }
    }

    private boolean containsAddSub(String[] tokens) {
        for (int i = 0; i < tokens.length; i++) {
            if (tokens[i].equals("+") || (tokens[i].equals("-") && i > 0)) return true;
        }
        return false;
    }

    private boolean isEmptyAt(Board board, boolean isHoriz, int fixed, int pos) {
        return board.isEmpty(isHoriz ? fixed : pos, isHoriz ? pos : fixed);
    }

    private Tile getTileAt(Board board, boolean isHoriz, int fixed, int pos) {
        return board.getTileAt(isHoriz ? fixed : pos, isHoriz ? pos : fixed);
    }

    private int countEmptyRun(Board board, boolean isHoriz, int fixed, int startPos, int dir) {
        int count = 0, pos = startPos;
        while (pos >= 0 && pos < 15 && count < 8) {
            if (!isEmptyAt(board, isHoriz, fixed, pos)) break;
            count++; pos += dir;
        }
        return count;
    }

    private EquationPlan concatTwo(Expr left, int eqType, String eqChosen, Expr right, int rackUsed, int baseScore) {
        int n1 = left.tokens.length, n2 = right.tokens.length, len = n1 + 1 + n2;
        String[] toks = new String[len]; int[] tids = new int[len]; String[] chs = new String[len];
        System.arraycopy(left.tokens, 0, toks, 0, n1);
        System.arraycopy(left.typeIds, 0, tids, 0, n1);
        System.arraycopy(left.chosenVals, 0, chs, 0, n1);
        toks[n1] = "="; tids[n1] = eqType; chs[n1] = eqChosen;
        System.arraycopy(right.tokens, 0, toks, n1 + 1, n2);
        System.arraycopy(right.typeIds, 0, tids, n1 + 1, n2);
        System.arraycopy(right.chosenVals, 0, chs, n1 + 1, n2);

        int anchorPos = (left.boardPos >= 0) ? left.boardPos : (right.boardPos >= 0 ? n1 + 1 + right.boardPos : -1);
        StringBuilder sb = new StringBuilder(); for (String s : toks) sb.append(s);
        return new EquationPlan(toks, tids, chs, anchorPos, rackUsed, baseScore, sb.toString());
    }

    private EquationPlan concatTwoBoardEq(Expr left, int boardType, Expr right, int rackUsed, int baseScore) {
        int n1 = left.tokens.length, n2 = right.tokens.length, len = n1 + 1 + n2;
        String[] toks = new String[len]; int[] tids = new int[len]; String[] chs = new String[len];
        System.arraycopy(left.tokens, 0, toks, 0, n1);
        System.arraycopy(left.typeIds, 0, tids, 0, n1);
        System.arraycopy(left.chosenVals, 0, chs, 0, n1);
        toks[n1] = "="; tids[n1] = boardType; chs[n1] = null;
        System.arraycopy(right.tokens, 0, toks, n1 + 1, n2);
        System.arraycopy(right.typeIds, 0, tids, n1 + 1, n2);
        System.arraycopy(right.chosenVals, 0, chs, n1 + 1, n2);

        StringBuilder sb = new StringBuilder(); for (String s : toks) sb.append(s);
        return new EquationPlan(toks, tids, chs, n1, rackUsed, baseScore, sb.toString());
    }

    private EquationPlan concatThree(Expr e1, int eq1Type, String eq1Ch, Expr e2, int eq2Type, String eq2Ch, Expr e3, int rackUsed, int baseScore) {
        int n1 = e1.tokens.length, n2 = e2.tokens.length, n3 = e3.tokens.length;
        int len = n1 + 1 + n2 + 1 + n3;
        String[] toks = new String[len]; int[] tids = new int[len]; String[] chs = new String[len];
        System.arraycopy(e1.tokens, 0, toks, 0, n1);
        System.arraycopy(e1.typeIds, 0, tids, 0, n1);
        System.arraycopy(e1.chosenVals, 0, chs, 0, n1);
        toks[n1] = "="; tids[n1] = eq1Type; chs[n1] = eq1Ch;

        int off2 = n1 + 1;
        System.arraycopy(e2.tokens, 0, toks, off2, n2);
        System.arraycopy(e2.typeIds, 0, tids, off2, n2);
        System.arraycopy(e2.chosenVals, 0, chs, off2, n2);
        toks[off2 + n2] = "="; tids[off2 + n2] = eq2Type; chs[off2 + n2] = eq2Ch;

        int off3 = off2 + n2 + 1;
        System.arraycopy(e3.tokens, 0, toks, off3, n3);
        System.arraycopy(e3.typeIds, 0, tids, off3, n3);
        System.arraycopy(e3.chosenVals, 0, chs, off3, n3);

        int anchorPos = (e1.boardPos >= 0) ? e1.boardPos : (e2.boardPos >= 0 ? off2 + e2.boardPos : (e3.boardPos >= 0 ? off3 + e3.boardPos : -1));
        StringBuilder sb = new StringBuilder(); for (String s : toks) sb.append(s);
        return new EquationPlan(toks, tids, chs, anchorPos, rackUsed, baseScore, sb.toString());
    }

    private void addPlanIfUnique(List<EquationPlan> plans, Set<String> seen, EquationPlan plan) {
        if (seen.add(plan.text + "@" + plan.anchorPos)) plans.add(plan);
    }

    private boolean hasPerpNeighbor(Board board, int r, int c, boolean mainIsHoriz) {
        if (mainIsHoriz) return (r > 0 && !board.isEmpty(r - 1, c)) || (r < 14 && !board.isEmpty(r + 1, c));
        return (c > 0 && !board.isEmpty(r, c - 1)) || (c < 14 && !board.isEmpty(r, c + 1));
    }

    private boolean isOpOrEq(String val) {
        return val.equals("=") || isOperatorStr(val);
    }
}
