package com.wachirawit.amath.ai;

import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.CellType;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.util.*;

/**
 * Extracts the exact 36-feature vector expected by WinProbEvaluator / models/win_prob_lgbm.txt,
 * matching SelfPlayRunner.java and train_amath_ml.py 1-to-1:
 *
 * Indices 0..23 (backward-compatible slots):
 *  0: is_first_player      1: turn_num              2: tiles_in_bag          3: score_diff
 *  4: action_type          5: raw_score             6: tiles_used            7: is_bingo
 *  8: used_blanks          9: leave_count          10: rack_blanks          11: rack_equals
 * 12: leave_add_sub       13: rack_mul_div         14: leave_nums           15: rack_heavy_tiles
 * 16: leave_zeros         17: rack_duplicate_count 18: leave_score_sum      19: occupied_cells
 * 20: open_3e_adj         21: open_2e_adj          22: exposed_3e           23: exposed_2e
 *
 * Indices 24..35 (Sprint 3 high-signal Early/Mid-game domain features):
 * 24: rack_leave_equity       25: rack_awkward_heavy       26: rack_num_op_imbalance
 * 27: rack_bingo_potential    28: open_3e_lanes            29: open_2e_lanes
 * 30: score_diff_scaled       31: unseen_blanks_ratio      32: unseen_equals_ratio
 * 33: net_key_tile_advantage  34: opp_lane_threat          35: expected_post_draw_equity
 *
 * Note on Feature 2 (tiles_in_bag):
 * Recorded AFTER drawing replacement tiles:
 *  - PLAY (action_type=2):     max(0, bagRemBefore - tilesUsed)
 *  - EXCHANGE (action_type=1): bagRemBefore (drawn tiles are replaced by returned tiles)
 *  - PASS (action_type=0):     bagRemBefore
 */
public final class FeatureExtractor {

    public static final int NUM_FEATURES = 36;

    public static final String[] FEATURE_NAMES = {
            "is_first_player", "turn_num", "tiles_in_bag", "score_diff",
            "action_type", "raw_score", "tiles_used", "is_bingo",
            "used_blanks", "leave_count", "rack_blanks", "rack_equals",
            "leave_add_sub", "rack_mul_div", "leave_nums", "rack_heavy_tiles",
            "leave_zeros", "rack_duplicate_count", "leave_score_sum", "occupied_cells",
            "open_3e_adj", "open_2e_adj", "exposed_3e", "exposed_2e",
            "rack_leave_equity", "rack_awkward_heavy", "rack_num_op_imbalance",
            "rack_bingo_potential", "open_3e_lanes", "open_2e_lanes",
            "score_diff_scaled", "unseen_blanks_ratio", "unseen_equals_ratio",
            "net_key_tile_advantage", "opp_lane_threat", "expected_post_draw_equity"
    };

    private static final int[][] CARDINAL_DIRS = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
    private static final int TOTAL_GAME_TILES = 100;
    private static final int TOTAL_GAME_BLANKS = 4;
    private static final int TOTAL_GAME_EQUALS = 11;

    private FeatureExtractor() {
    }

    /**
     * Computes post-turn tiles_in_bag matching SelfPlayRunner.java exactly.
     */
    public static int computeTilesInBagAfter(int actionType, int bagRemBefore, int tilesUsed) {
        if (actionType == MoveCandidate.ACTION_PLAY) {
            return Math.max(0, bagRemBefore - Math.max(0, tilesUsed));
        }
        return Math.max(0, bagRemBefore);
    }

    /**
     * Precomputes board summary stats for fast reuse:
     *   [0] = occupiedCells
     *   [1] = open3eAdj    (empty 3E cells cardinally adjacent to an occupied cell)
     *   [2] = open2eAdj    (empty 2E cells cardinally adjacent to an occupied cell)
     *   [3] = open3eLanes  (immediately reachable horizontal/vertical lanes through empty 3E cells, dist <= 7)
     *   [4] = open2eLanes  (immediately reachable horizontal/vertical lanes through empty 2E cells, dist <= 6)
     *   [5] = boardBlanks  (BLANK tiles currently placed on the board)
     *   [6] = boardEquals  ('=' tiles currently placed on the board, excluding BLANKs)
     */
    public static int[] scanBoardSummary(Board boardAfter) {
        int occupiedCells = 0, open3eAdj = 0, open2eAdj = 0;
        int open3eLanes = 0, open2eLanes = 0;
        int boardBlanks = 0, boardEquals = 0;

        for (int r = 0; r < 15; r++) {
            for (int c = 0; c < 15; c++) {
                Tile t = boardAfter.getTileAt(r, c);
                if (t != null) {
                    occupiedCells++;
                    if (isBlankTile(t)) {
                        boardBlanks++;
                    } else if (isEqualsTile(t)) {
                        boardEquals++;
                    }
                } else {
                    CellType ct = boardAfter.getCellType(r, c);
                    if (ct == CellType.TRIPLE_EQUATIONS || ct == CellType.DOUBLE_EQUATIONS) {
                        boolean adj = false;
                        for (int[] d : CARDINAL_DIRS) {
                            int nr = r + d[0], nc = c + d[1];
                            if (nr >= 0 && nr < 15 && nc >= 0 && nc < 15 && !boardAfter.isEmpty(nr, nc)) {
                                adj = true;
                                break;
                            }
                        }
                        if (adj) {
                            if (ct == CellType.TRIPLE_EQUATIONS) open3eAdj++;
                            else open2eAdj++;
                        }

                        int reach = (ct == CellType.TRIPLE_EQUATIONS) ? 7 : 6;
                        int lanes = 0;
                        if (hasHorizontalAnchorWithin(boardAfter, r, c, reach)) lanes++;
                        if (hasVerticalAnchorWithin(boardAfter, r, c, reach)) lanes++;
                        if (ct == CellType.TRIPLE_EQUATIONS) open3eLanes += lanes;
                        else open2eLanes += lanes;
                    }
                }
            }
        }
        return new int[]{
                occupiedCells, open3eAdj, open2eAdj,
                open3eLanes, open2eLanes, boardBlanks, boardEquals
        };
    }

    private static boolean hasHorizontalAnchorWithin(Board board, int r, int c, int maxDist) {
        int cMin = Math.max(0, c - maxDist);
        int cMax = Math.min(14, c + maxDist);
        for (int nc = cMin; nc <= cMax; nc++) {
            if (nc != c && !board.isEmpty(r, nc)) return true;
        }
        return false;
    }

    private static boolean hasVerticalAnchorWithin(Board board, int r, int c, int maxDist) {
        int rMin = Math.max(0, r - maxDist);
        int rMax = Math.min(14, r + maxDist);
        for (int nr = rMin; nr <= rMax; nr++) {
            if (nr != r && !board.isEmpty(nr, c)) return true;
        }
        return false;
    }

    /**
     * Exact 36-feature vector builder matching SelfPlayRunner.java & train_amath_ml.py.
     * Automatically converts bagRemBefore -> tiles_in_bag (after draw for PLAY) for exact parity.
     */
    public static double[] buildFeatures(boolean actorIsFirst, int turnNum, int bagRemBefore,
                                         int scoreDiff, int actionType, int rawScore, int tilesUsed,
                                         List<PlacementRecord> placements, List<Tile> leaveRack,
                                         Board boardAfter) {
        int[] boardSummary = scanBoardSummary(boardAfter);
        int[] exposed = countExposedMultipliers(boardAfter, placements);
        int tilesInBagAfter = computeTilesInBagAfter(actionType, bagRemBefore, tilesUsed);
        return buildFeaturesFast(
                actorIsFirst, turnNum, tilesInBagAfter, scoreDiff,
                actionType, rawScore, tilesUsed, countUsedBlanks(placements),
                leaveRack, boardSummary, exposed
        );
    }

    /**
     * Fast 36-feature builder using pre-scanned board summary
     * {occupiedCells, open3eAdj, open2eAdj, open3eLanes, open2eLanes, boardBlanks, boardEquals}
     * and exposed multipliers {exposed3e, exposed2e}. Ideal for Monte Carlo loops.
     */
    public static double[] buildFeaturesFast(boolean actorIsFirst, int turnNum, int tilesInBagAfter,
                                             int scoreDiff, int actionType, int rawScore, int tilesUsed,
                                             int usedBlanks, List<Tile> leaveRack,
                                             int[] boardSummary, int[] exposed) {
        int leaveCount = (leaveRack == null) ? 0 : leaveRack.size();
        int rackBlanks = 0, rackEquals = 0, leaveAddSub = 0, rackMulDiv = 0;
        int leaveNums = 0, rackHeavy = 0, leaveZeros = 0, leaveScoreSum = 0;
        int multiOpCount = 0, primeHeavyCount = 0;
        double rackAwkwardHeavy = 0.0;
        double tileValueSum = 0.0;
        Map<String, Integer> dupCounts = null;

        if (leaveRack != null && leaveCount > 0) {
            dupCounts = new HashMap<>(leaveCount * 2);
            for (int i = 0; i < leaveCount; i++) {
                Tile t = leaveRack.get(i);
                String rawFace = t.getFaceValue();
                String f = (rawFace == null) ? "" : rawFace;
                leaveScoreSum += t.getScore();

                if (isBlankTile(t)) {
                    rackBlanks++;
                    tileValueSum += 15.5;
                } else if (isEqualsTile(t)) {
                    rackEquals++;
                    dupCounts.merge("=", 1, Integer::sum);
                } else if (t.getType() == Tile.Type.OPERATOR) {
                    String norm = f.replace("×", "x");
                    dupCounts.merge(norm, 1, Integer::sum);
                    if (norm.equals("+/-")) {
                        leaveAddSub++;
                        multiOpCount++;
                        tileValueSum += 3.5;
                    } else if (norm.equals("+") || norm.equals("-")) {
                        leaveAddSub++;
                        tileValueSum += 2.2;
                    } else if (norm.equals("x/÷")) {
                        rackMulDiv++;
                        multiOpCount++;
                        tileValueSum += 2.4;
                    } else if (norm.equals("x")) {
                        rackMulDiv++;
                        tileValueSum += 0.8;
                    } else {
                        rackMulDiv++;
                        tileValueSum -= 0.8;
                    }
                } else {
                    leaveNums++;
                    dupCounts.merge(f, 1, Integer::sum);
                    if (f.length() >= 2) {
                        rackHeavy++;
                        if (isPrimeTwoDigit(f)) {
                            primeHeavyCount++;
                            rackAwkwardHeavy += 2.0;
                            tileValueSum -= 4.2;
                        } else if ("10".equals(f) || "12".equals(f)) {
                            rackAwkwardHeavy += 0.5;
                            tileValueSum -= 2.2;
                        } else {
                            rackAwkwardHeavy += 1.25;
                            tileValueSum -= 2.2;
                        }
                    } else if ("0".equals(f)) {
                        leaveZeros++;
                        tileValueSum += (leaveZeros <= 2) ? 0.5 : -1.5;
                    } else if (isFlexibleSingleDigit(f)) {
                        tileValueSum += 1.0;
                    } else {
                        tileValueSum += 0.4;
                    }
                }
            }
        }

        // Count duplicates across non-blank tiles only (two BLANKs are firepower, not bad duplicates)
        int rackDups = 0;
        if (dupCounts != null) {
            for (int c : dupCounts.values()) {
                if (c > 1) rackDups += (c - 1);
            }
        }

        int leaveOps = leaveAddSub + rackMulDiv;

        // Feature 24: Continuous tuned rack_leave_equity
        double rackLeaveEquity = 0.0;
        if (leaveCount > 0) {
            if (tilesInBagAfter <= 0) {
                rackLeaveEquity = -1.5 * leaveScoreSum + 4.0 * rackBlanks
                        + ((rackEquals >= 1 && (leaveOps + rackBlanks) >= 1 && leaveNums >= 1) ? 3.0 : -3.0);
            } else {
                double eqVal = 0.0;
                if (rackEquals == 1) eqVal = 7.5;
                else if (rackEquals == 2) eqVal = 7.5 + (leaveAddSub >= 2 ? 1.5 : -4.5);
                else if (rackEquals >= 3) eqVal = 7.5 + (leaveAddSub >= 2 ? 1.5 : -4.5) - 6.0 * (rackEquals - 2);

                double rawEq = tileValueSum + eqVal;
                if (leaveAddSub >= 1 && leaveOps == 2) rawEq += 3.5;
                if (leaveCount >= 4 && rackEquals == 0 && rackBlanks == 0) rawEq -= 7.5;
                if (leaveCount >= 4 && leaveOps == 0 && rackBlanks == 0) rawEq -= 6.0;
                if (leaveOps >= 4) rawEq -= 2.5 * (leaveOps - 3);
                if (rackHeavy >= 2 && leaveAddSub == 0) rawEq -= 3.5;
                rawEq -= 2.0 * rackDups;

                double bagScale = Math.min(1.0, Math.max(0.25, tilesInBagAfter / 16.0));
                rackLeaveEquity = rawEq * bagScale;
            }
        }

        // Feature 26: rack_num_op_imbalance
        double rawImb = Math.abs(leaveNums - 2.0 * leaveOps)
                + Math.max(0, rackEquals - 1) * 1.5
                + ((leaveCount >= 4 && rackEquals == 0) ? 2.0 : 0.0);
        double rackNumOpImbalance = Math.max(0.0, rawImb - 1.75 * rackBlanks);

        // Feature 27: rack_bingo_potential
        double rackBingoPotential = 0.0;
        if (tilesInBagAfter > 0 || leaveCount >= 8) {
            double bp = ((rackEquals >= 1 || rackBlanks >= 1) ? 0.35 : 0.0)
                    + 0.30 * Math.min(2, rackBlanks)
                    + 0.12 * Math.min(2, multiOpCount)
                    + ((leaveCount >= 2 && rackNumOpImbalance <= 1.75) ? 0.20 : 0.0)
                    + ((leaveNums >= 2 && leaveOps >= 1) ? 0.12 : 0.0)
                    - 0.18 * primeHeavyCount
                    - 0.10 * rackDups;
            rackBingoPotential = Math.max(0.0, Math.min(1.25, bp));
        }

        // Safe unpack of boardSummary (supports both new int[7] and legacy int[3])
        int occupiedCells = (boardSummary != null && boardSummary.length > 0) ? boardSummary[0] : 0;
        int open3eAdj = (boardSummary != null && boardSummary.length > 1) ? boardSummary[1] : 0;
        int open2eAdj = (boardSummary != null && boardSummary.length > 2) ? boardSummary[2] : 0;
        int open3eLanes = (boardSummary != null && boardSummary.length > 3) ? boardSummary[3] : 0;
        int open2eLanes = (boardSummary != null && boardSummary.length > 4) ? boardSummary[4] : 0;
        int boardBlanks = (boardSummary != null && boardSummary.length > 5) ? boardSummary[5] : 0;
        int boardEquals = (boardSummary != null && boardSummary.length > 6) ? boardSummary[6] : 0;

        int exp3e = (exposed != null && exposed.length > 0) ? exposed[0] : 0;
        int exp2e = (exposed != null && exposed.length > 1) ? exposed[1] : 0;

        // Feature 30: score_diff_scaled
        double scoreDiffScaled = scoreDiff / (tilesInBagAfter + 10.0);

        // Features 31-32: Unseen key tile ratios (causal conservation of 100 A-Math tiles)
        int unseenTotal = Math.max(1, TOTAL_GAME_TILES - occupiedCells - leaveCount);
        int unseenBlanks = Math.max(0, TOTAL_GAME_BLANKS - boardBlanks - rackBlanks);
        int unseenEquals = Math.max(0, TOTAL_GAME_EQUALS - boardEquals - rackEquals);
        double unseenBlanksRatio = unseenBlanks / (double) unseenTotal;
        double unseenEqualsRatio = unseenEquals / (double) unseenTotal;

        // Feature 33: net_key_tile_advantage
        int bagBeforeEst = Math.max(tilesInBagAfter, Math.max(0, unseenTotal - 8));
        int estDraws = (actionType == MoveCandidate.ACTION_PLAY)
                ? Math.max(0, Math.min(8 - leaveCount, bagBeforeEst))
                : 0;
        int estOppRack = Math.max(0, Math.min(8, unseenTotal - estDraws));
        double myExpBlanks = rackBlanks + estDraws * unseenBlanksRatio;
        double oppExpBlanks = estOppRack * unseenBlanksRatio;
        double myExpEq = rackEquals + estDraws * unseenEqualsRatio;
        double oppExpEq = estOppRack * unseenEqualsRatio;
        double netKeyTileAdvantage = 2.0 * (myExpBlanks - oppExpBlanks) + 1.0 * (myExpEq - oppExpEq);

        // Feature 34: opp_lane_threat
        double oppLaneThreat = (open3eLanes * 1.6 + exp3e * 3.5 + open2eLanes * 0.55 + exp2e * 1.4)
                * (0.5 + 4.0 * unseenBlanksRatio + 1.2 * unseenEqualsRatio);

        // Feature 35: expected_post_draw_equity (calibrated to match 8-tile post-draw rack mean ~ +13.5..+15.0)
        double expectedPostDrawEquity = rackLeaveEquity
                + estDraws * (15.5 * unseenBlanksRatio + 6.5 * unseenEqualsRatio + 0.35);

        return new double[]{
                actorIsFirst ? 1.0 : 0.0,
                turnNum,
                tilesInBagAfter,
                scoreDiff,
                actionType,
                rawScore,
                tilesUsed,
                (actionType == MoveCandidate.ACTION_PLAY && tilesUsed == 8) ? 1.0 : 0.0,
                usedBlanks,
                leaveCount,
                rackBlanks,
                rackEquals,
                leaveAddSub,
                rackMulDiv,
                leaveNums,
                rackHeavy,
                leaveZeros,
                rackDups,
                leaveScoreSum,
                occupiedCells,
                open3eAdj,
                open2eAdj,
                exp3e,
                exp2e,
                rackLeaveEquity,
                rackAwkwardHeavy,
                rackNumOpImbalance,
                rackBingoPotential,
                open3eLanes,
                open2eLanes,
                scoreDiffScaled,
                unseenBlanksRatio,
                unseenEqualsRatio,
                netKeyTileAdvantage,
                oppLaneThreat,
                expectedPostDrawEquity
        };
    }

    /**
     * Builds the 36-feature vector for a MoveCandidate against a working pre-move board.
     * Temporarily places PLAY tiles on workBoard and removes them in finally so workBoard is not mutated.
     */
    public static double[] buildFeaturesForCandidate(MoveCandidate candidate, Board workBoard,
                                                     boolean actorIsFirst, int turnNum, int bagRemBefore,
                                                     int myScoreBefore, int oppScoreBefore) {
        int scoreAfter = myScoreBefore + candidate.rawScore;
        int scoreDiff = scoreAfter - oppScoreBefore;
        int tilesUsed = candidate.getTilesUsed();

        if (candidate.actionType != MoveCandidate.ACTION_PLAY || candidate.placements.isEmpty()) {
            return buildFeatures(
                    actorIsFirst, turnNum, bagRemBefore, scoreDiff,
                    candidate.actionType, candidate.rawScore, tilesUsed,
                    Collections.emptyList(), candidate.leaveRack, workBoard
            );
        }

        List<PlacementRecord> placed = new ArrayList<>(candidate.placements.size());
        try {
            for (PlacementRecord p : candidate.placements) {
                workBoard.placeTile(p.row, p.col, p.tile);
                placed.add(p);
            }
            return buildFeatures(
                    actorIsFirst, turnNum, bagRemBefore, scoreDiff,
                    candidate.actionType, candidate.rawScore, tilesUsed,
                    candidate.placements, candidate.leaveRack, workBoard
            );
        } finally {
            for (PlacementRecord p : placed) {
                workBoard.placeTile(p.row, p.col, null);
            }
        }
    }

    public static int countUsedBlanks(List<PlacementRecord> placements) {
        if (placements == null) return 0;
        int c = 0;
        for (PlacementRecord p : placements) {
            if (isBlankTile(p.tile)) {
                c++;
            }
        }
        return c;
    }

    public static int[] countExposedMultipliers(Board boardAfter, List<PlacementRecord> placements) {
        if (placements == null || placements.isEmpty()) return new int[]{0, 0};
        Set<Integer> seen3e = new HashSet<>();
        Set<Integer> seen2e = new HashSet<>();
        for (PlacementRecord p : placements) {
            for (int[] d : CARDINAL_DIRS) {
                int nr = p.row + d[0], nc = p.col + d[1];
                if (nr >= 0 && nr < 15 && nc >= 0 && nc < 15 && boardAfter.isEmpty(nr, nc)) {
                    CellType ct = boardAfter.getCellType(nr, nc);
                    int key = nr * 15 + nc;
                    if (ct == CellType.TRIPLE_EQUATIONS) seen3e.add(key);
                    else if (ct == CellType.DOUBLE_EQUATIONS) seen2e.add(key);
                }
            }
        }
        return new int[]{seen3e.size(), seen2e.size()};
    }

    private static boolean isBlankTile(Tile t) {
        if (t == null) return false;
        String f = t.getFaceValue();
        return t.getType() == Tile.Type.BLANK
                || t.getScore() == 0
                || f == null
                || f.isEmpty()
                || "BLANK".equals(f);
    }

    private static boolean isEqualsTile(Tile t) {
        if (t == null) return false;
        return t.getType() == Tile.Type.EQUALS || "=".equals(t.getFaceValue());
    }

    private static boolean isPrimeTwoDigit(String f) {
        return "11".equals(f) || "13".equals(f) || "17".equals(f) || "19".equals(f);
    }

    private static boolean isFlexibleSingleDigit(String f) {
        if (f.length() != 1) return false;
        char ch = f.charAt(0);
        return ch == '1' || ch == '2' || ch == '3' || ch == '4' || ch == '6' || ch == '8';
    }
}
