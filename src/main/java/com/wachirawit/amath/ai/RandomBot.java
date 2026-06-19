package com.wachirawit.amath.ai;

import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Tile;
import java.util.List;
import java.util.Random;

public class RandomBot extends BaseBot {
    public RandomBot(String name) { super(name); }

    @Override
    public void makeMove(Board board, List<Tile> rack) {
        // ลอจิก: สุ่มเลือกเบี้ยจาก Rack แล้วสุ่มวางบนกระดานที่ว่างอยู่
        Random rnd = new Random();
        if (!rack.isEmpty()) {
            Tile t = rack.get(rnd.nextInt(rack.size()));
            board.placeTile(rnd.nextInt(15), rnd.nextInt(15), t);
            rack.remove(t);
        }
    }
}