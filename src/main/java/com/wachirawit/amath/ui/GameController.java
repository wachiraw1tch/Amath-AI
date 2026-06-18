package com.wachirawit.amath.ui;

import com.wachirawit.amath.engine.EquationValidator;
import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Player;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.model.TilePool;

import java.util.ArrayList;
import java.util.List;

public class GameController {
    private Board board;
    private TilePool tilePool;
    private Player player;
    private Player bot;

    // เก็บประวัติการวางเบี้ยในเทิร์นปัจจุบัน
    private List<PlacementRecord> currentTurnPlacements;

    // คลาสสำหรับเก็บข้อมูลการวางเบี้ย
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

        // กำหนดชื่อผู้เล่นและบอท
        this.player = new Player("BourBon");
        this.bot = new Player("Bot Lv.3");

        // จั่วเบี้ยเริ่มต้นให้ผู้เล่นทั้งสองฝั่ง (อัตโนมัติ)
        this.player.drawTiles(tilePool);
        this.bot.drawTiles(tilePool);
    }

    // --- Getters สำหรับให้ UI (MainView) ดึงข้อมูลไปแสดงผล ---
    public Board getBoard() { return board; }
    public Player getPlayer() { return player; }
    public Player getBot() { return bot; }
    public int getRemainingTilesCount() { return tilePool.getRemainingCount(); }
    public List<PlacementRecord> getCurrentTurnPlacements() { return currentTurnPlacements; }

    // --- Core Game Logic (ย้ายมาจาก MainView) ---

    public void placeTileFromRack(int row, int col, int rackIdx) {
        List<Tile> rack = player.getRack();
        if (rackIdx < 0 || rackIdx >= rack.size()) return;

        Tile tileToPlace = rack.get(rackIdx);
        board.placeTile(row, col, tileToPlace);
        currentTurnPlacements.add(new PlacementRecord(row, col, tileToPlace));
        rack.remove(rackIdx);
    }

    public void movePlacedTile(int fromRow, int fromCol, int toRow, int toCol) {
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
        List<Tile> rack = player.getRack();
        Tile movingTile = rack.remove(fromIdx);
        rack.add(toIdx, movingTile);
    }

    public void pullTileBackToRack(int row, int col) {
        PlacementRecord toRemove = null;
        for (PlacementRecord record : currentTurnPlacements) {
            if (record.row == row && record.col == col) {
                toRemove = record;
                break;
            }
        }
        if (toRemove != null) {
            board.placeTile(row, col, null);
            player.getRack().add(toRemove.tile);
            currentTurnPlacements.remove(toRemove);
        }
    }

    public void recallAllTiles() {
        List<Tile> rack = player.getRack();
        for (PlacementRecord record : currentTurnPlacements) {
            board.placeTile(record.row, record.col, null);
            rack.add(record.tile);
        }
        currentTurnPlacements.clear();
    }

    public boolean isTilePlacedThisTurn(int row, int col) {
        for (PlacementRecord record : currentTurnPlacements) {
            if (record.row == row && record.col == col) return true;
        }
        return false;
    }

    // ฟังก์ชันสำหรับปุ่ม Submit
    public boolean isCurrentMoveValid() {
        if (currentTurnPlacements.isEmpty()) return false;
        return EquationValidator.isValid(board);
    }

    public TilePool getTilePool() { return tilePool; }
}