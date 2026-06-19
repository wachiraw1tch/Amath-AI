package com.wachirawit.amath.engine;

import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.CellType;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.util.List;
import java.util.HashSet;
import java.util.Set;

public class ScoreCalculator {

    public static int calculateScore(List<PlacementRecord> placements, Board board) {
        if (placements == null || placements.isEmpty()) return 0;

        // 1. เก็บพิกัดเบี้ยใหม่ของเทิร์นนี้ ไว้เช็กสิทธิ์ช่องคะแนนพิเศษ
        Set<String> newPlacementsKeys = new HashSet<>();
        for (PlacementRecord p : placements) {
            newPlacementsKeys.add(p.row + "," + p.col);
        }

        int totalTurnScore = 0;
        Set<String> calculatedEquations = new HashSet<>(); // ป้องกันการคำนวณซ้ำเส้นเดิม

        // 2. วนลูปหาเส้นสมการรอบๆ เบี้ยทุกตัวที่เพิ่งวางลงไป (รองรับการวางตัดกันหลายเส้น)
        for (PlacementRecord p : placements) {
            // --- เช็กแนวแนวนอน (Horizontal) ---
            String horizKey = findHorizontalEquationRange(p.row, p.col, board);
            if (horizKey != null && !calculatedEquations.contains(horizKey)) {
                totalTurnScore += calculateSingleLineScore(horizKey, true, newPlacementsKeys, board);
                calculatedEquations.add(horizKey);
            }

            // --- เช็กแนวตั้ง (Vertical) ---
            String vertKey = findVerticalEquationRange(p.row, p.col, board);
            if (vertKey != null && !calculatedEquations.contains(vertKey)) {
                totalTurnScore += calculateSingleLineScore(vertKey, false, newPlacementsKeys, board);
                calculatedEquations.add(vertKey);
            }
        }

        // 3. กติกาพิเศษ: BINGO (+40 คะแนน) เมื่อลงเบี้ยพร้อมกัน 8 ตัวในตาเดียว
        if (placements.size() == 8) {
            totalTurnScore += 40;
            System.out.println("🎉 BINGO! ได้รับคะแนนโบนัสพิเศษ +40 คะแนน");
        }

        return totalTurnScore;
    }

    private static String findHorizontalEquationRange(int row, int col, Board board) {
        int startCol = col;
        while (startCol > 0 && board.getTileAt(row, startCol - 1) != null) {
            startCol--;
        }
        int endCol = col;
        while (endCol < 14 && board.getTileAt(row, endCol + 1) != null) {
            endCol++;
        }
        if (startCol == endCol) return null; // มีตัวเดียวโดดๆ ไม่นับเป็นเส้นสมการแนวนอน
        return row + ":" + startCol + "-" + endCol;
    }

    private static String findVerticalEquationRange(int row, int col, Board board) {
        int startRow = row;
        while (startRow > 0 && board.getTileAt(startRow - 1, col) != null) {
            startRow--;
        }
        int endRow = row;
        while (endRow < 14 && board.getTileAt(endRow + 1, col) != null) {
            endRow++;
        }
        if (startRow == endRow) return null; // มีตัวเดียวโดดๆ ไม่นับเป็นเส้นสมการแนวตั้ง
        return col + ":" + startRow + "-" + endRow;
    }

    private static int calculateSingleLineScore(String key, boolean isHorizontal, Set<String> newPlacementsKeys, Board board) {
        int lineScore = 0;
        int equationMultiplier = 1;

        // ถอดรหัสตำแหน่งช่วงของสมการ
        String[] parts = key.split(":");
        int fixedIdx = Integer.parseInt(parts[0]);
        String[] range = parts[1].split("-");
        int start = Integer.parseInt(range[0]);
        int end = Integer.parseInt(range[1]);

        // วนลูปอ่านค่าเบี้ยทุกตัวในเส้นสมการ (รวมเบี้ยเก่าและเบี้ยใหม่)
        for (int i = start; i <= end; i++) {
            int r = isHorizontal ? fixedIdx : i;
            int c = isHorizontal ? i : fixedIdx;

            Tile tile = board.getTileAt(r, c);
            if (tile == null) continue;

            int baseTileScore = tile.getScore();
            CellType type = board.getCellType(r, c); // แก้ไขตรงนี้แล้ว
            String posKey = r + "," + c;

            // กติกาสำคัญ: ช่องพิเศษจะคำนวณ "เฉพาะเมื่อเป็นเบี้ยที่เพิ่งวางใหม่ในเทิร์นนี้" เท่านั้น!
            if (newPlacementsKeys.contains(posKey)) {
                switch (type) {
                    case DOUBLE_PIECE:   baseTileScore *= 2; break;
                    case TRIPLE_PIECE:   baseTileScore *= 3; break;
                    case DOUBLE_EQUATIONS:  equationMultiplier *= 2; break;
                    case TRIPLE_EQUATIONS:  equationMultiplier *= 3; break;
                    case START:             baseTileScore *= 3; break;
                    default: break;
                }
            }
            lineScore += baseTileScore;
        }

        // นำผลรวมคะแนนทั้งหมด คูณด้วยตัวคูณสมการ
        return lineScore * equationMultiplier;
    }
}