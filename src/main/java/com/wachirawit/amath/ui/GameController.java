package com.wachirawit.amath.ui;

import com.wachirawit.amath.ai.BaseBot;
import com.wachirawit.amath.ai.RandomBot;
import com.wachirawit.amath.engine.EquationValidator;
import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Player;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.model.TilePool;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class GameController {
    private BaseBot botBrain;
    private Board board;
    private TilePool tilePool;
    private Player player;
    private Player bot;

    // เพิ่มตัวแปรสำหรับเช็กตาเดิน (true = ตาผู้เล่น, false = ตาบอท)
    private boolean isPlayerTurn;

    private List<PlacementRecord> currentTurnPlacements;

    public static class PlacementRecord {
        public int row, col;
        public Tile tile;

        public PlacementRecord(int row, int col, Tile tile) {
            this.row = row;
            this.col = col;
            this.tile = tile;
        }
    }

    public GameController() {
        this.board = new Board();
        this.tilePool = new TilePool();
        this.currentTurnPlacements = new ArrayList<>();

        this.player = new Player("Player");
        this.bot = new Player("Bot");

        this.botBrain = new RandomBot("Bot");

        // ให้ผู้เล่นเป็นคนเริ่มก่อนเสมอเมื่อเริ่มเกม
        this.isPlayerTurn = true;

        this.player.drawTiles(tilePool);
        this.bot.drawTiles(tilePool);
    }


    // --- เพิ่ม Getters/Setters สำหรับระบบ Turn ---
    public boolean isPlayerTurn() { return isPlayerTurn; }

    public void switchTurn() {
        this.isPlayerTurn = !this.isPlayerTurn;
    }

    public TilePool getTilePool() { return tilePool; }
    public Board getBoard() { return board; }
    public Player getPlayer() { return player; }
    public Player getBot() { return bot; }
    public int getRemainingTilesCount() { return tilePool.getRemainingCount(); }
    public List<PlacementRecord> getCurrentTurnPlacements() { return currentTurnPlacements; }

    // --- Core Game Logic ---

    public void placeTileFromRack(int row, int col, int rackIdx) {
        // ป้องกันไม่ให้วางเบี้ยถ้าไม่ใช่ตาของผู้เล่น
        if (!isPlayerTurn) return;

        List<Tile> rack = player.getRack();
        if (rackIdx < 0 || rackIdx >= rack.size()) return;

        Tile tileToPlace = rack.get(rackIdx);
        board.placeTile(row, col, tileToPlace);
        currentTurnPlacements.add(new PlacementRecord(row, col, tileToPlace));
        rack.remove(rackIdx);
    }

    public void movePlacedTile(int fromRow, int fromCol, int toRow, int toCol) {
        if (!isPlayerTurn) return;

        for (PlacementRecord record : currentTurnPlacements) {
            if (record.row == fromRow && record.col == fromCol) {
                Tile tile = board.getTileAt(fromRow, fromCol);
                board.placeTile(fromRow, fromCol, null);
                board.placeTile(toRow, toCol, tile);

                record.row = toRow;
                record.col = toCol;
                break;
            }
        }
    }

    public void insertTileInRack(int fromIdx, int toIdx) {
        if (!isPlayerTurn) return;
        List<Tile> rack = player.getRack();
        Tile movingTile = rack.remove(fromIdx);
        rack.add(toIdx, movingTile);
    }

    public void pullTileBackToRack(int row, int col) {
        if (!isPlayerTurn) return;
        PlacementRecord toRemove = null;
        for (PlacementRecord record : currentTurnPlacements) {
            if (record.row == row && record.col == col) {
                toRemove = record;
                break;
            }
        }
        if (toRemove != null) {
            toRemove.tile.setChosenValue(null);
            board.placeTile(row, col, null);
            player.getRack().add(toRemove.tile);
            currentTurnPlacements.remove(toRemove);
        }
    }

    public void recallAllTiles() {
        if (!isPlayerTurn) return;
        List<Tile> rack = player.getRack();
        for (PlacementRecord record : currentTurnPlacements) {
            record.tile.setChosenValue(null);
            board.placeTile(record.row, record.col, null);
            rack.add(record.tile);
        }
        currentTurnPlacements.clear();
    }

    public void shufflePlayerRack() {
        if (!isPlayerTurn) return;
        Collections.shuffle(player.getRack());
    }

    public void passTurn() {
        if (!isPlayerTurn) return;
        recallAllTiles(); // ดึงเบี้ยคืนเข้ามือก่อนผ่าน
        switchTurn();    // สลับตาเดิน
    }

    public boolean isTilePlacedThisTurn(int row, int col) {
        for (PlacementRecord record : currentTurnPlacements) {
            if (record.row == row && record.col == col) return true;
        }
        return false;
    }

    public boolean isCurrentMoveValid() {
        if (currentTurnPlacements.isEmpty()) return false;
        return EquationValidator.isValid(board);
    }

    public void executeBotTurn() {
        System.out.println("🤖 " + bot.getName() + " กำลังคิด...");

        // ให้สมองบอทจัดการวางเบี้ยเอง
        botBrain.makeMove(board, bot.getRack());

        // หลังจากบอทวางเสร็จ (หรือทำอะไรก็ตาม) ให้จั่วเบี้ยเพิ่มให้เต็ม
        bot.drawTiles(tilePool);

        // สลับเทิร์นกลับมาที่ผู้เล่น
        switchTurn();
    }

    // ฟังก์ชันเช็กว่าเกมจบหรือยัง (ถุงเบี้ยหมด และมีคนเบี้ยในมือหมด)
    public boolean isGameOver() {
        return tilePool.isEmpty() && (player.getRack().isEmpty() || bot.getRack().isEmpty());
    }

    public void swapTiles(List<Integer> rackIndices) {
        if (!isPlayerTurn || rackIndices.isEmpty()) return;

        // 1. ดึงเบี้ยที่วางค้างบนกระดาน (ถ้ามี) กลับขึ้นมือก่อนทำการเปลี่ยน
        recallAllTiles();

        List<Tile> rack = player.getRack();
        List<Tile> tilesToReturn = new ArrayList<>();

        // 2. ดึงเบี้ยที่จะเปลี่ยนออกจาก Rack
        // (ต้องเรียง Index จากมากไปน้อย เพื่อเวลา remove() ลำดับจะได้ไม่เคลื่อน)
        rackIndices.sort(Collections.reverseOrder());
        for (int idx : rackIndices) {
            tilesToReturn.add(rack.remove(idx));
        }

        // 3. เอาเบี้ยคืนใส่ถุง
        tilePool.returnTiles(tilesToReturn);

        // 4. จั่วเบี้ยใหม่ให้เต็มมือ
        player.drawTiles(tilePool);

        // 5. สลับตาให้ Bot เล่น
        switchTurn();
    }

}