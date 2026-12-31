package com.wachirawit.amath.ai;

import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.CellType;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.util.*;

/**
 * Extracts the exact 24-feature vector expected by WinProbEvaluator / models/win_prob_lgbm.txt,
 * matching SelfPlayRunner.java and train_amath_ml.py 1-to-1:
 *
 *  0: is_first_player   1: turn_num          2: tiles_in_bag      3: score_diff
 *  4: action_type       5: raw_score         6: tiles_used        7: is_bingo
 *  8: used_blanks       9: leave_count      10: leave_blanks     11: leave_eq
 * 12: leave_add_sub    13: leave_mul_div    14: leave_nums       15: leave_heavy
 * 16: leave_zeros      17: leave_dups       18: leave_score_sum  19: occupied_cells
 * 20: open_3e_adj      21: open_2e_adj      22: exposed_3e       23: exposed_2e
 *
 * Note on Feature 2 (tiles_in_bag):
 * In SelfPlayRunner.java, tiles_in_bag is recorded AFTER drawing replacement tiles:
 *  - PLAY (action_type=2):     max(0, bagRemBefore - tilesUsed)
 *  - EXCHANGE (action_type=1): bagRemBefore (drawn tiles are replaced by returned tiles)
 *  - PASS (action_type=0):     bagRemBefore
 */
public final class FeatureExtractor {

    public static final int NUM_FEATURES = 24;
    private static final int[][] CARDINAL_DIRS = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};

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
     * Precomputes board summary stats {occupiedCells, open3eAdj, open2eAdj} once for fast reuse.
     */
    public static int[] scanBoardSummary(Board boardAfter) {
        int occupiedCells = 0, open3eAdj = 0, open2eAdj = 0;
        for (int r = 0; r < 15; r++) {
            for (int c = 0; c < 15; c++) {
                if (!boardAfter.isEmpty(r, c)) {
                    occupiedCells++;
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
                    }
                }
            }
        }
        return new int[]{occupiedCells, open3eAdj, open2eAdj};
    }

    /**
     * Exact 24-feature vector builder matching SelfPlayRunner.java & train_amath_ml.py.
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
     * Fast 24-feature builder using pre-scanned board summary {occupiedCells, open3eAdj, open2eAdj}
     * and exposed multipliers {exposed3e, exposed2e}. Ideal for Mini Monte Carlo loops.
     */
    public static double[] buildFeaturesFast(boolean actorIsFirst, int turnNum, int tilesInBagAfter,
                                             int scoreDiff, int actionType, int rawScore, int tilesUsed,
                                             int usedBlanks, List<Tile> leaveRack,
                                             int[] boardSummary, int[] exposed) {
        int leaveCount = (leaveRack == null) ? 0 : leaveRack.size();
        int leaveBlanks = 0, leaveEq = 0, leaveAddSub = 0, leaveMulDiv = 0;
        int leaveNums = 0, leaveHeavy = 0, leaveZeros = 0, leaveScoreSum = 0;
        Map<String, Integer> dupCounts = new HashMap<>();

        if (leaveRack != null) {
            for (Tile t : leaveRack) {
                String f = t.getFaceValue();
                leaveScoreSum += t.getScore();
                dupCounts.merge(f, 1, Integer::sum);

                if (t.getType() == Tile.Type.BLANK || f.isEmpty()) {
                    leaveBlanks++;
                } else if (t.getType() == Tile.Type.EQUALS) {
                    leaveEq++;
                } else if (t.getType() == Tile.Type.OPERATOR) {
                    if (f.equals("+") || f.equals("-") || f.equals("+/-")) leaveAddSub++;
                    else leaveMulDiv++;
                } else {
                    leaveNums++;
                    if (f.length() >= 2) leaveHeavy++;
                    if (f.equals("0")) leaveZeros++;
                }
            }
        }

        int leaveDups = 0;
        for (int c : dupCounts.values()) {
            if (c > 1) leaveDups += (c - 1);
        }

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
                leaveBlanks,
                leaveEq,
                leaveAddSub,
                leaveMulDiv,
                leaveNums,
                leaveHeavy,
                leaveZeros,
                leaveDups,
                leaveScoreSum,
                boardSummary[0],
                boardSummary[1],
                boardSummary[2],
                exposed[0],
                exposed[1]
        };
    }

    /**
     * Builds the 24-feature vector for a MoveCandidate against a working pre-move board.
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
            if (p.tile.getType() == Tile.Type.BLANK || p.tile.getFaceValue().isEmpty()) {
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
}
