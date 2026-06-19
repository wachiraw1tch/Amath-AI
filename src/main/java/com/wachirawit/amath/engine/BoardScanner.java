package com.wachirawit.amath.engine;

import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Tile;
import java.util.ArrayList;
import java.util.List;

public class BoardScanner {
    public static List<String> getAllEquations(Board board) {
        List<String> equations = new ArrayList<>();

        // 1. สแกนทุกแถว (แนวนอน)
        for (int r = 0; r < 15; r++) {
            equations.addAll(scanLine(board, r, true));
        }

        // 2. สแกนทุกคอลัมน์ (แนวตั้ง)
        for (int c = 0; c < 15; c++) {
            equations.addAll(scanLine(board, c, false));
        }
        return equations;
    }

    private static List<String> scanLine(Board board, int index, boolean isHorizontal) {
        List<String> found = new ArrayList<>();
        StringBuilder currentEquation = new StringBuilder();
        int tileCount = 0; // 🔥 นับจำนวนเบี้ยแทนความยาว String เช่นกัน

        for (int i = 0; i<15; i++){
            int r = isHorizontal ? index : i;
            int c = isHorizontal ? i : index;

            if(!board.isEmpty(r,c)) {
                currentEquation.append(board.getTileAt(r,c).getFaceValue());
                tileCount++;
            }
            else {
                // ต้องมีความยาวตั้งแต่ 3 เบี้ยขึ้นไป (เช่น 1=1) ถึงจะจับมาเป็น String
                if(tileCount >= 3) {
                    found.add(currentEquation.toString());
                }
                currentEquation = new StringBuilder();
                tileCount = 0;
            }
        }
        if (tileCount >= 3) {
            found.add(currentEquation.toString());
        }
        return found;
    }
}
