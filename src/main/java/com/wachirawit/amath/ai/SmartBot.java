package com.wachirawit.amath.ai;

import com.wachirawit.amath.engine.EquationValidator;
import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class SmartBot extends BaseBot {

    public SmartBot(String name) {
        super(name);
    }

    @Override
    public void makeMove(Board board, List<Tile> rack) {
        // ไม่ได้ใช้แล้ว เพราะ GameController เรียก makeSmartMove แทน
    }

    public List<PlacementRecord> makeSmartMove(Board board, List<Tile> rack) {
        if (rack.isEmpty()) return new ArrayList<>();
        boolean isFirstTurn = board.isEmpty();

        // 1. สร้างรูปแบบการนำเบี้ยในมือมาสลับตำแหน่งกัน (Permutations) ความยาว 1 ถึง 5 ตัว
        // (บอทจะคิดรูปแบบที่เป็นไปได้ทั้งหมดจากเบี้ยในมือ เช่น มี 1,2,= มันจะสร้างทั้ง 1=2, 2=1, =12 ฯลฯ)
        List<List<Tile>> allPerms = new ArrayList<>();
        boolean[] used = new boolean[rack.size()];
        generatePermutations(rack, used, new ArrayList<>(), allPerms, Math.min(rack.size(), 5));

        // สุ่มลำดับรูปแบบ เพื่อให้บอทไม่ลงรูปแบบเดิมๆ ซ้ำซากเกินไป
        Collections.shuffle(allPerms);

        // 2. หา "ช่องว่าง" บนกระดานที่อยู่ติดกับเบี้ยเก่า เพื่อเตรียมเอาสมการไปต่อ
        List<int[]> validStarts = new ArrayList<>();
        if (isFirstTurn) {
            validStarts.add(new int[]{7, 7}); // ตาแรกบังคับเริ่มที่ดาว
        } else {
            for (int r = 0; r < 15; r++) {
                for (int c = 0; c < 15; c++) {
                    if (board.isEmpty(r, c) && hasAdjacentTile(r, c, board)) {
                        validStarts.add(new int[]{r, c});
                    }
                }
            }
            Collections.shuffle(validStarts);
        }

        // 3. ทดลองเอารูปแบบเบี้ย ไปวางตามจุดที่หาไว้
        for (int[] start : validStarts) {
            int startRow = start[0];
            int startCol = start[1];

            for (List<Tile> perm : allPerms) {
                // ลองวางแนวนอน
                List<PlacementRecord> placedHoriz = tryPlace(board, startRow, startCol, true, perm);
                if (placedHoriz != null) {
                    for (PlacementRecord p : placedHoriz) rack.remove(p.tile); // เอาเบี้ยออกจากมือบอท
                    return placedHoriz;
                }

                // ลองวางแนวตั้ง
                List<PlacementRecord> placedVert = tryPlace(board, startRow, startCol, false, perm);
                if (placedVert != null) {
                    for (PlacementRecord p : placedVert) rack.remove(p.tile); // เอาเบี้ยออกจากมือบอท
                    return placedVert;
                }
            }
        }

        // ถ้าคิดทะลุปรุโปร่งทุกหมื่นวิธีแล้วยังลงไม่ได้จริงๆ ค่อยยอมแพ้ส่งค่าว่างกลับไปเพื่อขอเปลี่ยนเบี้ย
        return new ArrayList<>();
    }

    private List<PlacementRecord> tryPlace(Board board, int startRow, int startCol, boolean isHorizontal, List<Tile> perm) {
        List<PlacementRecord> placements = new ArrayList<>();
        int r = startRow;
        int c = startCol;

        for (Tile t : perm) {
            // เดินข้ามช่องที่มีเบี้ยเดิมวางอยู่แล้ว
            while (r < 15 && c < 15 && !board.isEmpty(r, c)) {
                if (isHorizontal) c++; else r++;
            }

            if (r >= 15 || c >= 15) {
                undoPlacements(board, placements); // ถ้ายาวล้นกระดาน ให้ยกเลิกที่วางมาทั้งหมด
                return null;
            }

            // เซตค่าให้เบี้ยพิเศษ (ถ้าบอทหยิบมาใช้)
            if (t.getFaceValue().equals("+/-")) t.setChosenValue("+");
            else if (t.getFaceValue().equals("x/÷") || t.getFaceValue().equals("×/÷")) t.setChosenValue("x");
            else if (t.getFaceValue().isEmpty()) t.setChosenValue("5");

            // วางลงบนกระดานจริงเพื่อเตรียมตรวจ
            board.placeTile(r, c, t);
            placements.add(new PlacementRecord(r, c, t));

            if (isHorizontal) c++; else r++;
        }

        // ตรวจสอบว่าเบี้ยที่วางไป ทำให้เกิดสมการความยาว 3 ตัวอักษรขึ้นไป และถูกต้องตามกฎคณิตศาสตร์หรือไม่?
        if (formsValidEquationLength(board, placements) && EquationValidator.isValid(board)) {
            return placements; // ถ้าถูกเป๊ะ ให้ยืนยันสมการนี้เลย!
        }

        // ถ้าสมการผิด หรือคิดเลขไม่ตรง ให้ยกเลิกเบี้ยออก (หยิบกลับขึ้นมือจำลอง)
        undoPlacements(board, placements);
        return null;
    }

    // ฟังก์ชันสำหรับเคลียร์เบี้ยที่วางทดสอบบนกระดานทิ้ง
    private void undoPlacements(Board board, List<PlacementRecord> placements) {
        for (PlacementRecord p : placements) {
            board.placeTile(p.row, p.col, null);
            p.tile.setChosenValue(null);
        }
    }

    // เช็กว่าเบี้ยที่เพิ่งวางไป มีส่วนช่วยทำให้เกิดสมการที่มีความยาว >= 3 หรือไม่
    private boolean formsValidEquationLength(Board board, List<PlacementRecord> placements) {
        for (PlacementRecord p : placements) {
            int countH = 1;
            int c = p.col - 1; while (c >= 0 && !board.isEmpty(p.row, c)) { countH++; c--; }
            c = p.col + 1; while (c < 15 && !board.isEmpty(p.row, c)) { countH++; c++; }
            if (countH >= 3) return true;

            int countV = 1;
            int r = p.row - 1; while (r >= 0 && !board.isEmpty(r, p.col)) { countV++; r--; }
            r = p.row + 1; while (r < 15 && !board.isEmpty(r, p.col)) { countV++; r++; }
            if (countV >= 3) return true;
        }
        return false;
    }

    private boolean hasAdjacentTile(int r, int c, Board board) {
        if (r > 0 && !board.isEmpty(r - 1, c)) return true;
        if (r < 14 && !board.isEmpty(r + 1, c)) return true;
        if (c > 0 && !board.isEmpty(r, c - 1)) return true;
        if (c < 14 && !board.isEmpty(r, c + 1)) return true;
        return false;
    }

    // ฟังก์ชันสร้างความน่าจะเป็นทั้งหมดจากเบี้ยในมือบอท
    private void generatePermutations(List<Tile> rack, boolean[] used, List<Tile> current, List<List<Tile>> results, int maxSize) {
        if (!current.isEmpty()) {
            results.add(new ArrayList<>(current));
        }
        if (current.size() == maxSize) return;

        for (int i = 0; i < rack.size(); i++) {
            if (!used[i]) {
                used[i] = true;
                current.add(rack.get(i));
                generatePermutations(rack, used, current, results, maxSize);
                current.remove(current.size() - 1);
                used[i] = false;
            }
        }
    }
}