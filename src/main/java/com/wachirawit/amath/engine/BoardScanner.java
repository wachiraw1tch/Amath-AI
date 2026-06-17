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

        for (int i = 0; i<15; i++){
            int r = isHorizontal ? index : i;
            int c = isHorizontal ? i : index;

            if(!board.isEmpty(r,c)) {
                // ดึงค่าหน้าเบี้ย (เช่น '8', '+', 'x', '=', '4')
                currentEquation.append(board.getTileAt(r,c).getFaceValue());
            }
            else {
                // ถ้าเจอช่องว่าง ให้เช็กว่าที่ผ่านมาได้สมการไหม (ต้องยาวอย่างน้อย 3 ตัวถึงจะเป็นสมการ)
                if(currentEquation.length() >= 3) {
                    found.add(currentEquation.toString());
                }
                currentEquation = new StringBuilder();
            }
        }
        // เก็บสมการตัวสุดท้ายถ้าจบแถวแล้ว
        if (currentEquation.length() > 3) {
            found.add(currentEquation.toString());
        }
        return found;
    }
}
