package com.wachirawit.amath.ai;

import com.wachirawit.amath.engine.ScoreCalculator;
import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.CellType;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.util.*;

public class MoveCoach {

    private static final long COACH_TIME_BUDGET_MS = 550;
    private final WinProbEvaluator winProbEvaluator;

    public enum Grade {
        BEST("★ BEST MOVE", "#10B981", "#064E3B"),
        EXCELLENT("✓ EXCELLENT", "#22C55E", "#14532D"),
        GOOD("✓ GOOD", "#38BDF8", "#0C4A6E"),
        INACCURACY("?! INACCURACY", "#F59E0B", "#78350F"),
        MISTAKE("? MISTAKE", "#F97316", "#7C2D12"),
        BLUNDER("?? BLUNDER", "#EF4444", "#7F1D1D");

        public final String label;
        public final String colorHex;
        public final String bgHex;

        Grade(String label, String colorHex, String bgHex) {
            this.label = label;
            this.colorHex = colorHex;
            this.bgHex = bgHex;
        }
    }

    public static class MoveGhost {
        public final int row, col;
        public final String displayValue;
        public final boolean isBlank;

        public MoveGhost(int row, int col, String displayValue, boolean isBlank) {
            this.row = row;
            this.col = col;
            this.displayValue = displayValue;
            this.isBlank = isBlank;
        }
    }

    public static class TurnSnapshot {
        public final Board preBoard;
        public final Board postBoard;
        public final List<Tile> preRack;
        public final List<Tile> postRackBeforeDraw;
        public final List<PlacementRecord> playerPlacements;
        public final List<Tile> swappedTiles;
        public final int actionType; // 0=PASS, 1=SWAP, 2=PLAY
        public final int rawScore;
        public final int bagRemBefore;
        public final int playerScoreBefore;
        public final int botScoreBefore;
        public final int turnNum;

        public TurnSnapshot(Board preBoard, Board postBoard, List<Tile> preRack,
                            List<Tile> postRackBeforeDraw, List<PlacementRecord> playerPlacements,
                            List<Tile> swappedTiles, int actionType, int rawScore,
                            int bagRemBefore, int playerScoreBefore, int botScoreBefore, int turnNum) {
            this.preBoard = preBoard;
            this.postBoard = postBoard;
            this.preRack = preRack;
            this.postRackBeforeDraw = postRackBeforeDraw;
            this.playerPlacements = playerPlacements;
            this.swappedTiles = swappedTiles;
            this.actionType = actionType;
            this.rawScore = rawScore;
            this.bagRemBefore = bagRemBefore;
            this.playerScoreBefore = playerScoreBefore;
            this.botScoreBefore = botScoreBefore;
            this.turnNum = turnNum;
        }
    }

    public static class CoachReport {
        public final Grade grade;
        public final String playerSummary;
        public final String bestSummary;
        public final double playerWinProb;
        public final double bestWinProb;
        public final double winProbDeltaPct; // player - best (ค่าลบ = เสียโอกาสชนะ)
        public final List<String> reasons;
        public final List<MoveGhost> bestMoveGhosts;

        public CoachReport(Grade grade, String playerSummary, String bestSummary,
                           double playerWinProb, double bestWinProb, double winProbDeltaPct,
                           List<String> reasons, List<MoveGhost> bestMoveGhosts) {
            this.grade = grade;
            this.playerSummary = playerSummary;
            this.bestSummary = bestSummary;
            this.playerWinProb = playerWinProb;
            this.bestWinProb = bestWinProb;
            this.winProbDeltaPct = winProbDeltaPct;
            this.reasons = reasons;
            this.bestMoveGhosts = bestMoveGhosts;
        }
    }

    public MoveCoach() {
        this.winProbEvaluator = WinProbEvaluator.loadDefault();
    }

    public boolean isMlModelLoaded() {
        return winProbEvaluator != null;
    }

    /** ทำนายโอกาสชนะของผู้เล่นทันทีหลังเดิน (ใช้เวลา < 0.1ms สำหรับอัปเดต Eval Bar) */
    public double quickPredictPlayerWinProb(TurnSnapshot snap) {
        int tilesUsed = (snap.actionType == 2) ? snap.playerPlacements.size()
                : (snap.actionType == 1 ? snap.swappedTiles.size() : 0);
        int scoreAfter = snap.playerScoreBefore + snap.rawScore;
        double[] feats = buildFeatures(
                true, snap.turnNum, snap.bagRemBefore,
                scoreAfter - snap.botScoreBefore,
                snap.actionType, snap.rawScore, tilesUsed,
                snap.playerPlacements, snap.postRackBeforeDraw, snap.postBoard
        );
        return predictSafe(feats, scoreAfter - snap.botScoreBefore);
    }

    /** ทำนายโอกาสชนะของ "ผู้เล่น" หลังบอทเดินเสร็จ */
    public double predictPlayerWinProbAfterBotMove(Board boardAfterBot, List<Tile> botRackBeforeDraw,
                                                   List<PlacementRecord> botPlacements, int botActionType,
                                                   int botRawScore, int botTilesUsed, int bagRemBefore,
                                                   int botScoreAfter, int playerScore, int turnNum) {
        double[] botFeats = buildFeatures(
                false, turnNum, bagRemBefore,
                botScoreAfter - playerScore,
                botActionType, botRawScore, botTilesUsed,
                botPlacements, botRackBeforeDraw, boardAfterBot
        );
        double botWinProb = predictSafe(botFeats, botScoreAfter - playerScore);
        return 1.0 - botWinProb;
    }

    /** วิเคราะห์ตาเดินผู้เล่นเทียบกับ HeuristicBot V1 แบบเต็มรูปแบบ */
    public CoachReport analyzePlayerTurn(TurnSnapshot snap) {
        double playerWinProb = quickPredictPlayerWinProb(snap);

        // 1. จำลองให้ Coach Bot (V1) คิดหาท่าที่ดีที่สุดจากสถานะก่อนผู้เล่นเดิน
        Board simBoard = cloneBoard(snap.preBoard);
        List<Tile> simRack = cloneRack(snap.preRack, true);
        HeuristicBot coachBot = new HeuristicBot("Coach", 0.0, COACH_TIME_BUDGET_MS);

        List<PlacementRecord> bestPlacements = coachBot.makeHeuristicMove(simBoard, simRack, snap.bagRemBefore);

        int bestActionType;
        int bestRawScore = 0;
        int bestTilesUsed = 0;
        List<Tile> bestLeaveRack;
        List<Tile> bestSwappedTiles = new ArrayList<>();
        List<MoveGhost> ghosts = new ArrayList<>();

        if (!bestPlacements.isEmpty()) {
            bestActionType = 2;
            bestRawScore = ScoreCalculator.calculateScore(bestPlacements, simBoard);
            bestTilesUsed = bestPlacements.size();
            bestLeaveRack = simRack; // makeHeuristicMove ดึงเบี้ยที่วางออกจาก simRack แล้ว
            for (PlacementRecord p : bestPlacements) {
                boolean isBlank = (p.tile.getType() == Tile.Type.BLANK || p.tile.getFaceValue().isEmpty());
                ghosts.add(new MoveGhost(p.row, p.col, p.tile.getEffectiveValue(), isBlank));
            }
        } else if (snap.bagRemBefore >= GameController.MIN_BAG_TO_SWAP) {
            bestActionType = 1;
            List<Integer> swapIdx = new ArrayList<>(coachBot.chooseTilesToSwap(simRack));
            if (swapIdx.size() > snap.bagRemBefore) {
                swapIdx = new ArrayList<>(swapIdx.subList(0, snap.bagRemBefore));
            }
            Set<Integer> swapSet = new HashSet<>(swapIdx);
            bestLeaveRack = new ArrayList<>();
            for (int i = 0; i < simRack.size(); i++) {
                if (swapSet.contains(i)) bestSwappedTiles.add(simRack.get(i));
                else bestLeaveRack.add(simRack.get(i));
            }
            bestTilesUsed = bestSwappedTiles.size();
        } else {
            bestActionType = 0;
            bestLeaveRack = simRack;
        }

        // 2. คำนวณ Win% ของท่าที่ดีที่สุดจาก AI
        int bestScoreAfter = snap.playerScoreBefore + bestRawScore;
        double[] bestFeats = buildFeatures(
                true, snap.turnNum, snap.bagRemBefore,
                bestScoreAfter - snap.botScoreBefore,
                bestActionType, bestRawScore, bestTilesUsed,
                bestPlacements, bestLeaveRack, simBoard
        );
        double bestWinProb = predictSafe(bestFeats, bestScoreAfter - snap.botScoreBefore);
        double winProbDeltaPct = (playerWinProb - bestWinProb) * 100.0;

        // 3. คำนวณองค์ประกอบเชิงกลยุทธ์เพื่อแจกแจงเหตุผลและให้เกรด
        int playerBlanks = countUsedBlanks(snap.playerPlacements);
        int bestBlanks = countUsedBlanks(bestPlacements);
        int[] playerExp = countExposedMultipliers(snap.postBoard, snap.playerPlacements);
        int[] bestExp = countExposedMultipliers(simBoard, bestPlacements);

        double playerLeave = evalLeaveScore(snap.postRackBeforeDraw, playerBlanks, snap.bagRemBefore);
        double bestLeave = evalLeaveScore(bestLeaveRack, bestBlanks, snap.bagRemBefore);

        double playerEquity = (snap.actionType == 2)
                ? (snap.rawScore + playerLeave - playerExp[0] * 22.0 - playerExp[1] * 6.0)
                : (playerLeave + (snap.actionType == 1 ? 10.0 : 0.0));
        double bestEquity = (bestActionType == 2)
                ? (bestRawScore + bestLeave - bestExp[0] * 22.0 - bestExp[1] * 6.0)
                : (bestLeave + (bestActionType == 1 ? 10.0 : 0.0));

        double equityLoss = Math.max(0.0, bestEquity - playerEquity);
        double winDrop = Math.max(0.0, (bestWinProb - playerWinProb) * 100.0);
        boolean missedBingo = (bestActionType == 2 && bestTilesUsed == 8)
                && !(snap.actionType == 2 && snap.playerPlacements.size() == 8);

        // 4. ตัดสินเกรด
        Grade grade = determineGrade(snap.actionType, bestActionType, snap.rawScore, bestRawScore,
                equityLoss, winDrop, missedBingo, playerLeave, playerBlanks);

        // ถ้าผู้เล่นเดินได้เกรด BEST หรือชนะท่าโค้ช ไม่ต้องแสดงค่าลบหลอกตา
        if (grade == Grade.BEST && winProbDeltaPct > -1.0 && winProbDeltaPct < 0.0) {
            winProbDeltaPct = 0.0;
        }

        // 5. สร้างคำอธิบายภาษาไทยแบบเจาะจง 4 แกน
        List<String> reasons = buildReasons(
                grade, snap, bestActionType, bestRawScore, bestTilesUsed,
                bestPlacements, bestSwappedTiles, bestLeaveRack,
                playerBlanks, bestBlanks, playerExp, bestExp,
                playerLeave, bestLeave, missedBingo
        );

        String playerSum = formatActionSummary(snap.actionType, snap.rawScore,
                snap.actionType == 2 ? snap.playerPlacements.size() : snap.swappedTiles.size());
        String bestSum = formatActionSummary(bestActionType, bestRawScore, bestTilesUsed);

        return new CoachReport(grade, playerSum, bestSum, playerWinProb, bestWinProb,
                winProbDeltaPct, reasons, ghosts);
    }

    private Grade determineGrade(int pAct, int bAct, int pScore, int bScore,
                                 double eqLoss, double winDrop, boolean missedBingo,
                                 double pLeave, int pBlanks) {
        if (missedBingo && (bScore - pScore) >= 40) return Grade.BLUNDER;
        if (missedBingo && (bScore - pScore) >= 22) return Grade.MISTAKE;

        if (pAct == bAct) {
            if (pAct == 1 || pAct == 0) {
                return (winDrop <= 2.5) ? Grade.BEST : Grade.GOOD;
            }
            if (eqLoss <= 3.0 && winDrop < 2.0) return Grade.BEST;
            if (eqLoss <= 8.5 && winDrop < 4.0) return Grade.EXCELLENT;
            if (eqLoss <= 15.0 && winDrop < 7.0) return Grade.GOOD;
            if (eqLoss <= 24.0 && winDrop < 11.5) return Grade.INACCURACY;
            if (eqLoss <= 36.0 && winDrop < 17.0) return Grade.MISTAKE;
            return Grade.BLUNDER;
        }

        // ต่าง Action (เช่น เล่น vs เปลี่ยนเบี้ย)
        if (pAct == 2 && bAct == 1) {
            if (pBlanks > 0 && pScore < 42) return Grade.MISTAKE;
            if (pScore >= 24 && pLeave >= -4.0) return Grade.GOOD;
            if (pScore >= 16 && winDrop < 5.0) return Grade.INACCURACY;
            return (winDrop >= 10.0) ? Grade.MISTAKE : Grade.INACCURACY;
        }
        if ((pAct == 1 || pAct == 0) && bAct == 2) {
            if (bScore >= 75 || winDrop >= 14.0) return Grade.BLUNDER;
            if (bScore >= 42 || winDrop >= 7.5) return Grade.MISTAKE;
            if (bScore >= 26) return Grade.INACCURACY;
            return Grade.GOOD;
        }
        return Grade.INACCURACY;
    }

    private List<String> buildReasons(Grade grade, TurnSnapshot snap, int bestAct, int bestScore,
                                      int bestTilesUsed, List<PlacementRecord> bestPlacements,
                                      List<Tile> bestSwapped, List<Tile> bestLeaveRack,
                                      int pBlanks, int bBlanks, int[] pExp, int[] bExp,
                                      double pLeave, double bLeave, boolean missedBingo) {
        List<String> list = new ArrayList<>();

        if (grade == Grade.BEST) {
            if (snap.actionType == 2 && snap.playerPlacements.size() == 8) {
                list.add("สุดยอด! คุณหา BINGO เจอ (+40 โบนัส) กดแต้มเต็มศักยภาพ");
            } else if (snap.actionType == 1) {
                list.add("ตัดสินใจเปลี่ยนเบี้ยได้เฉียบขาด จังหวะนี้ปั้นมือใหม่คุ้มกว่าฝืนลง");
            } else if (snap.actionType == 0) {
                list.add("เลือก Pass ได้ถูกต้องตามสถานการณ์");
            } else {
                list.add("เดินได้แม่นยำเทียบเท่าท่าอันดับ 1 ของ AI ทั้งแต้มและรูปมือที่เหลือ");
            }
            return list;
        }

        if (missedBingo) {
            list.add(String.format("พลาด BINGO! มีสมการ 8 ตัวซ่อนอยู่ทำได้ถึง +%d แต้ม (กดปุ่ม Show AI Move เพื่อดูตำแหน่ง)", bestScore));
        } else if (bestAct == 2 && snap.actionType == 2 && (bestScore - snap.rawScore) >= 12) {
            list.add(String.format("พลาดจังหวะทำแต้มดิบ: ท่าของคุณได้ +%d แต่ AI หาท่าที่ได้ถึง +%d แต้ม (+%d)",
                    snap.rawScore, bestScore, bestScore - snap.rawScore));
        } else if (bestAct == 2 && snap.actionType != 2) {
            list.add(String.format("ไม่จำเป็นต้อง %s: ตานี้มีท่าลงที่ได้ถึง +%d แต้มบนกระดาน",
                    snap.actionType == 1 ? "Exchange" : "Pass", bestScore));
        }

        if (bestAct == 1 && snap.actionType == 2) {
            list.add("จังหวะนี้ควรยอมเสียเทิร์น Exchange: แต้มที่ได้น้อยเกินไปเมื่อเทียบกับมือที่เสียรูป");
            if (!bestSwapped.isEmpty()) {
                list.add("AI แนะนำเปลี่ยนออก " + formatTiles(bestSwapped) + " เพื่อเก็บแกน " + formatTiles(bestLeaveRack));
            }
        }

        if (pBlanks > bBlanks && snap.actionType == 2 && snap.rawScore < 48 && snap.bagRemBefore > 0) {
            list.add(String.format("เผา BLANK เร็วไป: AI ตีมูลค่า Blank ~24–30 แต้ม การใช้แลก +%d แต้มยังไม่ค่อยคุ้ม", snap.rawScore));
        }

        if (pExp[0] > bExp[0] && snap.actionType == 2) {
            list.add("ระวังเกมรับ! การวางตานี้เปิดช่องคูณ 3E ให้คู่แข่งสวนกลับได้ง่าย");
        } else if (pExp[1] > bExp[1] && pExp[1] >= 2 && snap.actionType == 2) {
            list.add("เปิดช่องคูณ 2E หลายจุดพร้อมกัน เสี่ยงโดนคู่แข่งทำแต้มใหญ่โต้กลับ");
        }

        if (snap.actionType == 2 && bestAct == 2 && (bLeave - pLeave) >= 7.0) {
            list.add("รูปเบี้ยที่เหลือ (Rack Leave) เสียเปรียบกว่า: ท่าของ AI เก็บแกน " + formatTiles(bestLeaveRack) + " ไว้เล่นตาหน้าสวยกว่า");
        }

        if (list.isEmpty()) {
            if (grade == Grade.EXCELLENT || grade == Grade.GOOD) {
                list.add("เป็นท่าที่ดีและปลอดภัย ต่างจากท่าอันดับ 1 ของ AI เพียงเล็กน้อย");
            } else {
                list.add("ยังมีตัวเลือกที่ให้สมดุลระหว่างแต้มกับเบี้ยคงเหลือดีกว่านี้ ลองกดดูตำแหน่งที่ AI แนะนำ");
            }
        }
        return list;
    }

    // =========================================================================
    // FEATURE EXTRACTION (24 Features ตรงกับ train_amath_ml.py 100%)
    // =========================================================================
    private double[] buildFeatures(boolean actorIsFirst, int turnNum, int bagRemBefore,
                                   int scoreDiff, int actionType, int rawScore, int tilesUsed,
                                   List<PlacementRecord> placements, List<Tile> leaveRack, Board boardAfter) {
        int usedBlanks = countUsedBlanks(placements);

        int leaveCount = leaveRack.size();
        int leaveBlanks = 0, leaveEq = 0, leaveAddSub = 0, leaveMulDiv = 0;
        int leaveNums = 0, leaveHeavy = 0, leaveZeros = 0, leaveScoreSum = 0;
        Map<String, Integer> dupCounts = new HashMap<>();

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

        int leaveDups = 0;
        for (int c : dupCounts.values()) {
            if (c > 1) leaveDups += (c - 1);
        }

        int occupiedCells = 0, open3eAdj = 0, open2eAdj = 0;
        int[][] dirs = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
        for (int r = 0; r < 15; r++) {
            for (int c = 0; c < 15; c++) {
                if (!boardAfter.isEmpty(r, c)) {
                    occupiedCells++;
                } else {
                    CellType ct = boardAfter.getCellType(r, c);
                    if (ct == CellType.TRIPLE_EQUATIONS || ct == CellType.DOUBLE_EQUATIONS) {
                        boolean adj = false;
                        for (int[] d : dirs) {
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

        int[] exposed = countExposedMultipliers(boardAfter, placements);

        return new double[]{
                actorIsFirst ? 1.0 : 0.0,
                turnNum,
                bagRemBefore,
                scoreDiff,
                actionType,
                rawScore,
                tilesUsed,
                (actionType == 2 && tilesUsed == 8) ? 1.0 : 0.0,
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
                occupiedCells,
                open3eAdj,
                open2eAdj,
                exposed[0],
                exposed[1]
        };
    }

    private double predictSafe(double[] feats, int scoreDiff) {
        if (winProbEvaluator != null) {
            return winProbEvaluator.predictWinProb(feats);
        }
        return 1.0 / (1.0 + Math.exp(-scoreDiff / 85.0));
    }

    private int[] countExposedMultipliers(Board boardAfter, List<PlacementRecord> placements) {
        if (placements == null || placements.isEmpty()) return new int[]{0, 0};
        Set<Integer> seen3e = new HashSet<>();
        Set<Integer> seen2e = new HashSet<>();
        int[][] dirs = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
        for (PlacementRecord p : placements) {
            for (int[] d : dirs) {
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

    private int countUsedBlanks(List<PlacementRecord> placements) {
        if (placements == null) return 0;
        int c = 0;
        for (PlacementRecord p : placements) {
            if (p.tile.getType() == Tile.Type.BLANK || p.tile.getFaceValue().isEmpty()) c++;
        }
        return c;
    }

    private double evalLeaveScore(List<Tile> leaveRack, int usedBlanks, int bagRem) {
        if (bagRem == 0) {
            if (leaveRack.isEmpty()) return 25.0;
            int sum = 0;
            for (Tile t : leaveRack) sum += t.getScore();
            return -sum * 1.2;
        }

        int nums = 0, ops = 0, addSubOps = 0, eqs = 0, heavy = 0;
        double opQuality = 0.0;
        Map<String, Integer> counts = new HashMap<>();

        for (Tile t : leaveRack) {
            String f = t.getFaceValue();
            counts.merge(f, 1, Integer::sum);
            if (t.getType() == Tile.Type.BLANK || f.isEmpty()) {
                // Blank kept is valued implicitly by not paying penalty
            } else if (t.getType() == Tile.Type.EQUALS) {
                eqs++;
            } else if (t.getType() == Tile.Type.OPERATOR) {
                ops++;
                if (f.equals("+/-")) { addSubOps++; opQuality += 3.5; }
                else if (f.equals("+") || f.equals("-")) { addSubOps++; opQuality += 2.5; }
                else if (f.equals("x/÷") || f.equals("×/÷")) opQuality += 1.2;
                else opQuality += 0.5;
            } else {
                nums++;
                if (f.length() >= 2) heavy++;
            }
        }

        double score = opQuality - (usedBlanks * 24.0);
        int remCount = leaveRack.size();
        if (remCount == 0) return score;

        if (addSubOps >= 1) {
            if (ops == 2) score += 5.0;
            else if (ops == 3) score += 3.0;
            else if (ops == 1) score += 1.0;
            else if (ops >= 4) score -= 2.5 * (ops - 3);
        } else {
            if (ops >= 1) score -= ops * 1.8;
            else if (remCount >= 3 && nums >= 2) score -= 6.0;
        }

        if (eqs == 1) score += 4.5;
        else if (eqs == 2) score += (addSubOps >= 2 ? 1.5 : -5.0);
        else if (eqs >= 3) score -= (eqs - 1) * 6.0;
        else if (remCount >= 3) score -= 3.0;

        if (heavy > 0) {
            score -= (addSubOps >= 2 && heavy <= 2) ? (heavy * 0.8) : (heavy * 3.2);
            if (addSubOps == 0) score -= 3.5;
        }
        if (nums == 0 && ops > 0) score -= 6.0;

        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (e.getValue() > 1) score -= (e.getValue() - 1) * 2.0;
        }
        return score;
    }

    // =========================================================================
    // DEEP CLONE HELPERS (ป้องกันการแก้ทับกระดาน/แร็คจริง)
    // =========================================================================
    public static Board cloneBoard(Board src) {
        Board copy = new Board();
        for (int r = 0; r < 15; r++) {
            for (int c = 0; c < 15; c++) {
                Tile t = src.getTileAt(r, c);
                if (t != null) {
                    copy.placeTile(r, c, cloneTile(t, false));
                }
            }
        }
        return copy;
    }

    public static Tile cloneTile(Tile src, boolean resetChosenValue) {
        Tile copy = new Tile(src.getType(), src.getFaceValue(), src.getScore());
        if (!resetChosenValue && src.getChosenValue() != null) {
            copy.setChosenValue(src.getChosenValue());
        }
        return copy;
    }

    public static List<Tile> cloneRack(List<Tile> src, boolean resetChosenValue) {
        List<Tile> copy = new ArrayList<>();
        for (Tile t : src) copy.add(cloneTile(t, resetChosenValue));
        return copy;
    }

    public static List<PlacementRecord> clonePlacements(List<PlacementRecord> src) {
        List<PlacementRecord> copy = new ArrayList<>();
        for (PlacementRecord p : src) {
            copy.add(new PlacementRecord(p.row, p.col, cloneTile(p.tile, false)));
        }
        return copy;
    }

    private static String formatActionSummary(int actionType, int rawScore, int tilesUsed) {
        if (actionType == 2) {
            return String.format("PLAY +%d pts (%d ตัว)%s", rawScore, tilesUsed, tilesUsed == 8 ? " [BINGO!]" : "");
        } else if (actionType == 1) {
            return String.format("EXCHANGE (%d ตัว)", tilesUsed);
        }
        return "PASS";
    }

    private static String formatTiles(List<Tile> tiles) {
        if (tiles == null || tiles.isEmpty()) return "(ว่าง)";
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < tiles.size(); i++) {
            if (i > 0) sb.append(", ");
            String f = tiles.get(i).getFaceValue();
            sb.append(f.isEmpty() ? "BLANK" : f);
        }
        sb.append("]");
        return sb.toString();
    }
}