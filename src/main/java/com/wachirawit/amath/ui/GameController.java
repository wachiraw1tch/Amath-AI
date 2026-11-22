package com.wachirawit.amath.ui;

import com.wachirawit.amath.ai.BaseBot;
import com.wachirawit.amath.ai.HeuristicBot;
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
    public static final int MIN_BAG_TO_SWAP = 5;
    public static final int MAX_CONSECUTIVE_PASSES = 6;

    private BaseBot botBrain;
    private Board board;
    private TilePool tilePool;
    private Player player;
    private Player bot;

    private boolean isPlayerTurn;
    private List<PlacementRecord> currentTurnPlacements;
    private List<PlacementRecord> lastBotPlacements;

    private int consecutivePasses = 0;
    private boolean gameOver = false;
    private String gameOverSummary = "";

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
        this.lastBotPlacements = new ArrayList<>();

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
    public int getConsecutivePasses() { return consecutivePasses; }
    public boolean isGameOver() { return gameOver; }
    public String getGameOverSummary() { return gameOverSummary; }

    public boolean canSwap() {
        return !gameOver && tilePool.getRemainingCount() >= MIN_BAG_TO_SWAP;
    }

    public int getMaxSwappableTiles() {
        int bagRem = tilePool.getRemainingCount();
        if (bagRem < MIN_BAG_TO_SWAP) return 0;
        return Math.min(player.getRack().size(), bagRem);
    }

    public boolean isLastBotPlacement(int row, int col) {
        for (PlacementRecord record : lastBotPlacements) {
            if (record.row == row && record.col == col) return true;
        }
        return false;
    }

    public void switchTurn() {
        if (!gameOver) {
            this.isPlayerTurn = !this.isPlayerTurn;
        }
    }

    public void passTurn() {
        if (!isPlayerTurn || gameOver) return;
        recallAllTiles();
        consecutivePasses++;
        System.out.println("-> " + player.getName() + " Pass (" + consecutivePasses + "/" + MAX_CONSECUTIVE_PASSES + ")");

        if (!checkAndFinalizeGameOver()) {
            switchTurn();
        }
    }

    public int submitPlayerMove() {
        if (!isPlayerTurn || gameOver || currentTurnPlacements.isEmpty()) return -1;
        if (!EquationValidator.isValid(board)) return -1;

        int turnScore = ScoreCalculator.calculateScore(currentTurnPlacements, board);
        player.addScore(turnScore);
        player.drawTiles(tilePool);
        currentTurnPlacements.clear();
        consecutivePasses = 0;

        System.out.println("[OK] Valid equation! Earned +" + turnScore + " points.");

        if (!checkAndFinalizeGameOver()) {
            switchTurn();
        }
        return turnScore;
    }

    public void placeTileFromRack(int row, int col, int rackIndex) {
        if (!isPlayerTurn || gameOver) return;
        if (!board.isEmpty(row, col)) return;

        List<Tile> rack = player.getRack();
        if (rackIndex < 0 || rackIndex >= rack.size()) return;

        Tile tileToPlace = rack.remove(rackIndex);
        board.placeTile(row, col, tileToPlace);
        currentTurnPlacements.add(new PlacementRecord(row, col, tileToPlace));
    }

    public void movePlacedTile(int fromRow, int fromCol, int toRow, int toCol) {
        if (!isPlayerTurn || gameOver) return;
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
        if (!isPlayerTurn || gameOver) return;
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
        if (!isPlayerTurn || gameOver) return;
        List<Tile> rack = player.getRack();
        for (PlacementRecord record : currentTurnPlacements) {
            record.tile.setChosenValue(null);
            board.placeTile(record.row, record.col, null);
            rack.add(record.tile);
        }
        currentTurnPlacements.clear();
    }

    public void insertTileInRack(int fromIndex, int toIndex) {
        if (!isPlayerTurn || gameOver) return;
        List<Tile> rack = player.getRack();
        if (fromIndex < 0 || fromIndex >= rack.size() || toIndex < 0 || toIndex >= rack.size()) return;

        Tile tile = rack.remove(fromIndex);
        rack.add(toIndex, tile);
    }

    public void shufflePlayerRack() {
        if (!isPlayerTurn || gameOver) return;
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
        if (gameOver) return;

        lastBotPlacements.clear();
        System.out.println("\n================ BOT TURN ================");
        System.out.println("Bag Remaining : " + tilePool.getRemainingCount());
        System.out.println("Rack BEFORE   : " + formatRack(bot.getRack()));

        if (botBrain instanceof HeuristicBot) {
            HeuristicBot hBot = (HeuristicBot) botBrain;
            List<PlacementRecord> botPlacements = hBot.makeHeuristicMove(board, bot.getRack(), tilePool.getRemainingCount());

            if (!botPlacements.isEmpty()) {
                int turnScore = ScoreCalculator.calculateScore(botPlacements, board);
                bot.addScore(turnScore);
                lastBotPlacements.addAll(botPlacements);
                consecutivePasses = 0;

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
                int bagRem = tilePool.getRemainingCount();
                if (bagRem >= MIN_BAG_TO_SWAP) {
                    List<Integer> toSwap = new ArrayList<>(hBot.chooseTilesToSwap(bot.getRack()));
                    // จำกัดจำนวนเบี้ยที่บอทเปลี่ยนไม่ให้เกินจำนวนที่เหลือในถุง
                    if (toSwap.size() > bagRem) {
                        toSwap = new ArrayList<>(toSwap.subList(0, bagRem));
                    }

                    List<Tile> swappedTiles = new ArrayList<>();
                    for (int idx : toSwap) {
                        if (idx >= 0 && idx < bot.getRack().size()) {
                            swappedTiles.add(bot.getRack().get(idx));
                        }
                    }

                    System.out.println("Action        : SWAP (" + toSwap.size() + " tiles)");
                    System.out.println("Swapped OUT   : " + formatRack(swappedTiles));

                    swapTilesForBot(toSwap);
                    consecutivePasses = 0;
                    System.out.println("Rack AFTER    : " + formatRack(bot.getRack()));
                } else {
                    consecutivePasses++;
                    System.out.println("Action        : PASS (Bag: " + bagRem + " | Consecutive Passes: "
                            + consecutivePasses + "/" + MAX_CONSECUTIVE_PASSES + ")");
                }
            }
        }
        System.out.println("==========================================\n");

        if (!checkAndFinalizeGameOver()) {
            switchTurn();
        }
    }

    private String formatRack(List<Tile> rack) {
        if (rack.isEmpty()) return "(empty)";
        StringBuilder sb = new StringBuilder();
        for (Tile t : rack) {
            String f = t.getFaceValue().isEmpty() ? "BLANK" : t.getFaceValue().replace("÷", "/");
            sb.append("[").append(f).append("] ");
        }
        return sb.toString().trim();
    }

    private int sumRackScore(List<Tile> rack) {
        int sum = 0;
        for (Tile t : rack) {
            sum += t.getScore();
        }
        return sum;
    }

    private boolean checkAndFinalizeGameOver() {
        if (gameOver) return true;

        boolean playerOut = tilePool.isEmpty() && player.getRack().isEmpty();
        boolean botOut = tilePool.isEmpty() && bot.getRack().isEmpty();
        boolean sixPasses = (consecutivePasses >= MAX_CONSECUTIVE_PASSES);

        if (!playerOut && !botOut && !sixPasses) {
            return false;
        }

        gameOver = true;
        int playerBefore = player.getScore();
        int botBefore = bot.getScore();
        int playerRackSum = sumRackScore(player.getRack());
        int botRackSum = sumRackScore(bot.getRack());

        StringBuilder sb = new StringBuilder();

        if (playerOut) {
            // กติกาข้อ 4: ผู้เล่นลงหมดมือตอนถุงว่าง -> หักแต้มเบี้ยค้างมือบอท x 2 ออกจากคะแนนบอท
            int botPenalty = botRackSum * 2;
            bot.addScore(-botPenalty);
            sb.append("Reason: Player emptied rack (Bag empty)\n\n");
            sb.append(String.format("Player : %d pts (No penalty)\n", player.getScore()));
            sb.append(String.format("Bot    : %d - (%d x 2) = %d pts\n", botBefore, botRackSum, bot.getScore()));
            sb.append("Bot Remaining Rack: ").append(formatRack(bot.getRack()));
        } else if (botOut) {
            // กติกาข้อ 4: บอทลงหมดมือตอนถุงว่าง -> หักแต้มเบี้ยค้างมือผู้เล่น x 2 ออกจากคะแนนผู้เล่น
            int playerPenalty = playerRackSum * 2;
            player.addScore(-playerPenalty);
            sb.append("Reason: Bot emptied rack (Bag empty)\n\n");
            sb.append(String.format("Player : %d - (%d x 2) = %d pts\n", playerBefore, playerRackSum, player.getScore()));
            sb.append(String.format("Bot    : %d pts (No penalty)\n", bot.getScore()));
            sb.append("Player Remaining Rack: ").append(formatRack(player.getRack()));
        } else {
            // กติกาข้อ 2 & 3: ผ่านครบ 6 ครั้งติดกัน -> ต่างฝ่ายต่างหักแต้มเบี้ยที่เหลือในมือตัวเอง (x1)
            player.addScore(-playerRackSum);
            bot.addScore(-botRackSum);
            sb.append("Reason: 6 consecutive passes (Deadlock)\n\n");
            sb.append(String.format("Player : %d - %d = %d pts  | Left: %s\n",
                    playerBefore, playerRackSum, player.getScore(), formatRack(player.getRack())));
            sb.append(String.format("Bot    : %d - %d = %d pts  | Left: %s",
                    botBefore, botRackSum, bot.getScore(), formatRack(bot.getRack())));
        }

        gameOverSummary = sb.toString();
        System.out.println("\n================ GAME OVER ================");
        System.out.println(gameOverSummary);
        System.out.println("===========================================\n");
        return true;
    }

    public boolean swapTilesForBot(List<Integer> rackIndices) {
        int bagRem = tilePool.getRemainingCount();
        if (gameOver || rackIndices == null || rackIndices.isEmpty()) return false;
        if (bagRem < MIN_BAG_TO_SWAP || rackIndices.size() > bagRem) return false;

        List<Tile> rack = bot.getRack();
        List<Tile> tilesToReturn = new ArrayList<>();

        List<Integer> sortedIndices = new ArrayList<>(rackIndices);
        sortedIndices.sort(Collections.reverseOrder());
        for (int index : sortedIndices) {
            if (index >= 0 && index < rack.size()) {
                Tile t = rack.remove(index);
                t.setChosenValue(null);
                tilesToReturn.add(t);
            }
        }

        // จั่วเบี้ยใหม่เท่าจำนวนที่เปลี่ยนก่อน แล้วค่อยคืนเบี้ยเก่าเข้าถุงพร้อมสับ
        for (int i = 0; i < tilesToReturn.size(); i++) {
            Tile drawn = tilePool.drawTile();
            if (drawn != null) rack.add(drawn);
        }
        tilePool.returnTiles(tilesToReturn);
        return true;
    }

    public boolean swapTiles(List<Integer> rackIndices) {
        int bagRem = tilePool.getRemainingCount();
        if (!isPlayerTurn || gameOver || rackIndices == null || rackIndices.isEmpty()) return false;
        if (bagRem < MIN_BAG_TO_SWAP || rackIndices.size() > bagRem) return false;

        recallAllTiles();

        List<Tile> rack = player.getRack();
        List<Tile> tilesToReturn = new ArrayList<>();

        List<Integer> sortedIndices = new ArrayList<>(rackIndices);
        sortedIndices.sort(Collections.reverseOrder());
        for (int index : sortedIndices) {
            if (index >= 0 && index < rack.size()) {
                Tile t = rack.remove(index);
                t.setChosenValue(null);
                tilesToReturn.add(t);
            }
        }

        // จั่วเบี้ยใหม่เท่าจำนวนที่เปลี่ยนก่อน แล้วค่อยคืนเบี้ยเก่าเข้าถุงพร้อมสับ (กันเบี้ยหายและกันจั่วได้ตัวเดิม)
        for (int i = 0; i < tilesToReturn.size(); i++) {
            Tile drawn = tilePool.drawTile();
            if (drawn != null) rack.add(drawn);
        }
        tilePool.returnTiles(tilesToReturn);
        consecutivePasses = 0;
        switchTurn();
        return true;
    }
}