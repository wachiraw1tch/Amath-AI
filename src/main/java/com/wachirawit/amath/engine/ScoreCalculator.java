package com.wachirawit.amath.engine;

import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.CellType;
import com.wachirawit.amath.ui.GameController.PlacementRecord;
import java.util.List;

public class ScoreCalculator {

    public static int calculateScore(List<PlacementRecord> placements, Board board) {
        int totalScore = 0;
        int equationMultiplier = 1;

        for (PlacementRecord p : placements) {
            int tileScore = p.tile.getScore();
            CellType cellType = board.getCellType(p.row, p.col);

            // 1. คำนวณโบนัสรายชิ้น (Piece Bonus)
            int pieceMultiplier = 1;
            if (cellType == CellType.DOUBLE_PIECE) pieceMultiplier = 2;
            else if (cellType == CellType.TRIPLE_PIECE) pieceMultiplier = 3;

            totalScore += (tileScore * pieceMultiplier);

            // 2. เก็บข้อมูลโบนัสสมการ (Equation Bonus)
            if (cellType == CellType.DOUBLE_EQUATIONS) equationMultiplier *= 2;
            else if (cellType == CellType.TRIPLE_EQUATIONS) equationMultiplier *= 3;
        }

        // 3. คูณด้วยโบนัสสมการรวม
        return totalScore * equationMultiplier;
    }
}