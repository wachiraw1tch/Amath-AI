package com.wachirawit.amath.ai;

import com.wachirawit.amath.engine.EquationValidator;
import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Tile;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class SmartBot extends BaseBot {
    private Random rnd = new Random();

    public SmartBot(String name) {
        super(name);
    }

    @Override
    public void makeMove(Board board, List<Tile> rack) {
        if (rack.isEmpty()) return;

        boolean isFirstTurn = board.isEmpty();

        // จำกัดรอบการสุ่มจำลองเพื่อป้องกันไม่ให้ลูปค้าง
        for (int attempt = 0; attempt < 800; attempt++) {
            // ตาแรกบังคับเริ่มที่จุดกึ่งกลาง (7,7) ตาต่อไปสุ่มหาจุดเชื่อมรอบๆ เบี้ยเดิม
            int startRow = isFirstTurn ? 7 : rnd.nextInt(15);
            int startCol = isFirstTurn ? 7 : rnd.nextInt(15);
            boolean isHorizontal = rnd.nextBoolean();

            // กฎเหล็ก: ถ้าไม่ใช่ตาแรก จุดที่ลงต้องสัมผัสหรือเชื่อมกับเบี้ยที่มีอยู่แล้วบนกระดาน
            if (!isFirstTurn && !hasAdjacentTile(startRow, startCol, board)) {
                continue;
            }

            // สุ่มจำนวนเบี้ยในมือที่จะลองส่งไปวาง
            int tilesToPlaceCount = rnd.nextInt(Math.min(rack.size(), 4)) + 2;

            Board sandboxBoard = board.copy(); // สร้างกระดานจำลองขึ้นมาทดสอบ (ใช้เมธอด copy ที่คุณมี)
            List<Tile> rackCopy = new ArrayList<>(rack);
            List<Tile> successfullyPlacedTiles = new ArrayList<>();
            List<Integer> rowsPlaced = new ArrayList<>();
            List<Integer> colsPlaced = new ArrayList<>();

            int r = startRow;
            int c = startCol;
            boolean canBuildLine = true;

            for (int i = 0; i < tilesToPlaceCount; i++) {
                if (r >= 15 || c >= 15) { canBuildLine = false; break; }

                // ถ้าช่องนี้มีเบี้ยเดิมวางอยู่แล้ว ให้ข้ามไปช่องถัดไปเพื่อใช้เบี้ยนั้นร่วมในสมการ
                if (sandboxBoard.getTileAt(r, c) != null) {
                    i--; // ไม่นับเบี้ยจากมือ
                    if (isHorizontal) c++; else r++;
                    continue;
                }

                if (rackCopy.isEmpty()) { canBuildLine = false; break; }

                Tile t = rackCopy.remove(rnd.nextInt(rackCopy.size()));

                // จำลองการกำหนดค่าเบี้ยพิเศษเพื่อให้บอทส่งตรวจผ่านง่ายขึ้น
                if (t.getFaceValue().equals("+/-")) t.setChosenValue("+");
                else if (t.getFaceValue().equals("×/÷")) t.setChosenValue("×");
                else if (t.getFaceValue().equalsIgnoreCase("BLANK")) t.setChosenValue("5");

                sandboxBoard.placeTile(r, c, t);
                successfullyPlacedTiles.add(t);
                rowsPlaced.add(r);
                colsPlaced.add(c);

                if (isHorizontal) c++; else r++;
            }

            // นำกระดานจำลองส่งเข้า Validator ตรวจสอบกฎความถูกต้องของสมการแนวเส้นตรง
            if (canBuildLine && !successfullyPlacedTiles.isEmpty() && EquationValidator.isValid(sandboxBoard)) {
                // ถ้าสมการถูกต้องตามหลักคณิตศาสตร์และกฎการต่อคำ -> วางลงกระดานจริงทันที
                for (int i = 0; i < successfullyPlacedTiles.size(); i++) {
                    board.placeTile(rowsPlaced.get(i), colsPlaced.get(i), successfullyPlacedTiles.get(i));
                    rack.remove(successfullyPlacedTiles.get(i)); // นำออกจากมือกองจริงของบอท
                }
                System.out.println("🤖 [SmartBot] วางสมการสำเร็จถูกต้องตามกติกา!");
                return;
            }
        }

        // กรณีสุ่มจนหมดโควต้าแล้วไม่มีชุดไหนผ่านกฎเลย ให้บอทผ่านตา
        System.out.println("🤖 [SmartBot] หาจุดลงที่ถูกต้องไม่ได้ในตานี้ จึงขอผ่านตา (Pass)");
    }

    private boolean hasAdjacentTile(int r, int c, Board board) {
        if (board.getTileAt(r, c) != null) return true;
        if (r > 0 && board.getTileAt(r - 1, c) != null) return true;
        if (r < 14 && board.getTileAt(r + 1, c) != null) return true;
        if (c > 0 && board.getTileAt(r, c - 1) != null) return true;
        if (c < 14 && board.getTileAt(r, c + 1) != null) return true;
        return false;
    }
}