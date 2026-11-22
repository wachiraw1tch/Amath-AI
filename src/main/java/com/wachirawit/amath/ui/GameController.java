package com.wachirawit.amath.ui;

import com.wachirawit.amath.ai.BaseBot;
import com.wachirawit.amath.engine.EquationValidator;
import com.wachirawit.amath.engine.ScoreCalculator;
import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Player;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.model.TilePool;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import com.wachirawit.amath.ai.HeuristicBot;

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
        this.player = new Player("Player");
        this.bot = new Player("Bot");
        this.isPlayerTurn = true;
        this.currentTurnPlacements = new ArrayList<>();

        this.botBrain = new HeuristicBot("Bot", 0.0, 1800);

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
        System.out.println("➔ " + player.getName() + " Pass");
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
        System.out.println("\n================ BOT TURN ================");
        System.out.println("Bag Remaining : " + tilePool.getRemainingCount());
        System.out.println("Rack BEFORE   : " + formatRack(bot.getRack()));

        if (botBrain instanceof HeuristicBot) {
            HeuristicBot hBot = (HeuristicBot) botBrain;
            List<PlacementRecord> botPlacements = hBot.makeHeuristicMove(board, bot.getRack(), tilePool.getRemainingCount());

            if (!botPlacements.isEmpty()) {
                int turnScore = ScoreCalculator.calculateScore(botPlacements, board);
                bot.addScore(turnScore);

                // แสดงรายการเบี้ยที่วางพร้อมพิกัด (row, col)
                StringBuilder placedStr = new StringBuilder();
                for (PlacementRecord p : botPlacements) {
                    String val = p.tile.getFaceValue().isEmpty() ? "BLANK(" + p.tile.getEffectiveValue() + ")" : p.tile.getEffectiveValue();
                    placedStr.append(String.format("%s@(%d,%d) ", val, p.row, p.col));
                }

                System.out.println("Action        : PLAY (" + botPlacements.size() + " tiles)" + (botPlacements.size() == 8 ? " [BINGO!]" : ""));
                System.out.println("Placed        : " + placedStr.toString().trim());
                System.out.println("Turn Score    : +" + turnScore + " (Total: " + bot.getScore() + ")");
                System.out.println("Rack LEAVE    : " + formatRack(bot.getRack()));

                bot.drawTiles(tilePool);
            } else {
                if (tilePool.getRemainingCount() > 0) {
                    List<Integer> toSwap = hBot.chooseTilesToSwap(bot.getRack());
                    List<Tile> swappedTiles = new ArrayList<>();
                    for (int idx : toSwap) swappedTiles.add(bot.getRack().get(idx));

                    System.out.println("Action        : SWAP (" + toSwap.size() + " tiles)");
                    System.out.println("Swapped OUT   : " + formatRack(swappedTiles));

                    swapTilesForBot(toSwap);
                    System.out.println("Rack AFTER    : " + formatRack(bot.getRack()));
                } else {
                    System.out.println("Action        : PASS (Bag empty)");
                }
            }
        }
        System.out.println("==========================================\n");
        switchTurn();
    }

    // Helper แปลงเบี้ยในมือให้อ่านง่าย (แสดง Blank ชัดเจน)
    private String formatRack(List<Tile> rack) {
        if (rack.isEmpty()) return "(empty)";
        StringBuilder sb = new StringBuilder();
        for (Tile t : rack) {
            String f = t.getFaceValue().isEmpty() ? "BLANK" : t.getFaceValue().replace("÷", "/");
            sb.append("[").append(f).append("] ");
        }
        return sb.toString().trim();
    }

    public void swapTilesForBot(List<Integer> rackIndices) {
        if (rackIndices.isEmpty()) return;

        List<Tile> rack = bot.getRack();
        List<Tile> tilesToReturn = new ArrayList<>();

        rackIndices.sort(Collections.reverseOrder());
        for (int index : rackIndices) {
            if (index >= 0 && index < rack.size()) {
                Tile t = rack.remove(index);
                t.setChosenValue(null);
                tilesToReturn.add(t);
            }
        }

        bot.drawTiles(tilePool); 
        tilePool.returnTiles(tilesToReturn); 
        tilePool.shuffle(); 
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
                t.setChosenValue(null);
                tilesToReturn.add(t);
            }
        }

        player.drawTiles(tilePool);
        tilePool.returnTiles(tilesToReturn);
        tilePool.shuffle(); 
        switchTurn();
    }
}