package com.wachirawit.amath.ui;

import com.wachirawit.amath.ai.BaseBot;
import com.wachirawit.amath.ai.SmartBot;
import com.wachirawit.amath.engine.EquationValidator;
import com.wachirawit.amath.engine.ScoreCalculator;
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
        this.player = new Player("Player 1");
        this.bot = new Player("Bot");
        this.isPlayerTurn = true;
        this.currentTurnPlacements = new ArrayList<>();

        this.botBrain = new SmartBot("Bot");

        player.drawTiles(tilePool);
        bot.drawTiles(tilePool);
    }

    public Board getBoard() { return board; }
    public TilePool getTilePool() { return tilePool; }
    public Player getPlayer() { return player; }
    public Player getBot() { return bot; }
    public boolean isPlayerTurn() { return isPlayerTurn; }
    public List<PlacementRecord> getCurrentTurnPlacements() { return currentTurnPlacements; }
    public int getRemainingTilesCount() { return tilePool.getRemainingCount(); }

    public void switchTurn() {
        this.isPlayerTurn = !this.isPlayerTurn;
    }

    public void passTurn() {
        if (!isPlayerTurn) return;
        recallAllTiles();
        System.out.println("➔ " + player.getName() + " ขอผ่านตา (Pass)");
        switchTurn();
    }

    public void placeTileFromRack(int row, int col, int rackIndex) {
        if (!isPlayerTurn) return;
        if (!board.isEmpty(row, col)) return;

        List<Tile> rack = player.getRack();
        if (rackIndex < 0 || rackIndex >= rack.size()) return;

        Tile tileToPlace = rack.remove(rackIndex);
        board.placeTile(row, col, tileToPlace);
        currentTurnPlacements.add(new PlacementRecord(row, col, tileToPlace));
    }

    public void movePlacedTile(int fromRow, int fromCol, int toRow, int toCol) {
        if (!isPlayerTurn) return;
        if (!board.isEmpty(toRow, toCol)) return;

        PlacementRecord targetRecord = null;
        for (PlacementRecord record : currentTurnPlacements) {
            if (record.row == fromRow && record.col == fromCol) {
                targetRecord = record;
                break;
            }
        }

        if (targetRecord != null) {
            board.placeTile(fromRow, fromCol, null);
            board.placeTile(toRow, toCol, targetRecord.tile);
            targetRecord.row = toRow;
            targetRecord.col = toCol;
        }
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

    public void insertTileInRack(int fromIndex, int toIndex) {
        if (!isPlayerTurn) return;
        List<Tile> rack = player.getRack();
        if (fromIndex < 0 || fromIndex >= rack.size() || toIndex < 0 || toIndex >= rack.size()) return;

        Tile tile = rack.remove(fromIndex);
        rack.add(toIndex, tile);
    }

    public void shufflePlayerRack() {
        if (!isPlayerTurn) return;
        Collections.shuffle(player.getRack());
    }

    public boolean isTilePlacedThisTurn(int row, int col) {
        for (PlacementRecord record : currentTurnPlacements) {
            if (record.row == row && record.col == col) return true;
        }
        return false;
    }

    public boolean validateCurrentTurn() {
        if (currentTurnPlacements.isEmpty()) return false;
        return EquationValidator.isValid(board);
    }

    public void executeBotTurn() {
        System.out.println("🤖 " + bot.getName() + " กำลังคิด...");

        if (botBrain instanceof SmartBot) {
            SmartBot smartBot = (SmartBot) botBrain;
            List<PlacementRecord> botPlacements = smartBot.makeSmartMove(board, bot.getRack());

            if (!botPlacements.isEmpty()) {
                int turnScore = ScoreCalculator.calculateScore(botPlacements, board);
                bot.addScore(turnScore);
                System.out.println("🤖 Bot วางสมการสำเร็จ! ได้รับ " + turnScore + " คะแนน");
                bot.drawTiles(tilePool); // บอทจั่วเบี้ยเพิ่มหลังจากวางเสร็จ
            } else {
                // 🔥 ลอจิกใหม่: บอทหาที่ลงไม่ได้ ให้ขอเปลี่ยนเบี้ยแทน
                if (tilePool.getRemainingCount() > 0) {
                    System.out.println("🤖 Bot หาจุดลงไม่ได้ ตัดสินใจขอเปลี่ยนเบี้ยทั้งหมดในมือ (Swap)");

                    List<Integer> toSwap = new ArrayList<>();
                    for (int i = 0; i < bot.getRack().size(); i++) {
                        toSwap.add(i);
                    }
                    swapTilesForBot(toSwap);
                } else {
                    System.out.println("🤖 Bot หาจุดลงไม่ได้และถุงเบี้ยหมด จึงขอผ่านตา (Pass)");
                }
            }
        } else {
            botBrain.makeMove(board, bot.getRack());
            bot.drawTiles(tilePool);
        }

        switchTurn();
    }

    // 🤖 เมธอดใหม่: สำหรับให้บอทสลับเบี้ยโดยเฉพาะ
    public void swapTilesForBot(List<Integer> rackIndices) {
        if (rackIndices.isEmpty()) return;

        List<Tile> rack = bot.getRack();
        List<Tile> tilesToReturn = new ArrayList<>();

        rackIndices.sort(Collections.reverseOrder());
        for (int index : rackIndices) {
            if (index >= 0 && index < rack.size()) {
                Tile t = rack.remove(index);
                t.setChosenValue(null); // เคลียร์ค่าที่บอทอาจจะจำลองไว้
                tilesToReturn.add(t);
            }
        }

        bot.drawTiles(tilePool); // จั่วเบี้ยใหม่ให้เต็มมือ
        tilePool.returnTiles(tilesToReturn); // เอาเบี้ยเก่าหย่อนกลับลงถุง
        tilePool.shuffle(); // สับถุงเบี้ยกันการจั่วได้ตัวเดิม
    }

    public boolean isGameOver() {
        return tilePool.isEmpty() && (player.getRack().isEmpty() || bot.getRack().isEmpty());
    }

    public void swapTiles(List<Integer> rackIndices) {
        if (!isPlayerTurn || rackIndices.isEmpty()) return;

        recallAllTiles();

        List<Tile> rack = player.getRack();
        List<Tile> tilesToReturn = new ArrayList<>();

        rackIndices.sort(Collections.reverseOrder());
        for (int index : rackIndices) {
            if (index >= 0 && index < rack.size()) {
                Tile t = rack.remove(index);
                t.setChosenValue(null); // เคลียร์ค่าเบี้ยพิเศษ
                tilesToReturn.add(t);
            }
        }

        player.drawTiles(tilePool);
        tilePool.returnTiles(tilesToReturn);
        tilePool.shuffle(); // สับถุงเบี้ยให้ผู้เล่นด้วย
        switchTurn();
    }
}