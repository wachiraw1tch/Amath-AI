package com.wachirawit.amath.ui;

import com.wachirawit.amath.ai.BaseBot;
import com.wachirawit.amath.ai.HeuristicBot;
import com.wachirawit.amath.ai.MoveCoach;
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
    private MoveCoach moveCoach;
    private Board board;
    private TilePool tilePool;
    private Player player;
    private Player bot;

    private boolean isPlayerTurn;
    private List<PlacementRecord> currentTurnPlacements;
    private List<PlacementRecord> lastBotPlacements;

    private int consecutivePasses = 0;
    private int turnNumber = 0;
    private boolean gameOver = false;
    private String gameOverSummary = "";

    // AI Coach & Eval Bar state
    private boolean coachEnabled = true;
    private double playerWinProb = 0.534; // ค่าเริ่มต้นฝั่งเริ่มก่อนจากสถิติ 5,000 เกม
    private MoveCoach.CoachReport lastCoachReport = null;
    private MoveCoach.TurnSnapshot pendingCoachSnapshot = null;
    private String lastBotSummary = "พร้อมเริ่มเกม — ตาของคุณก่อน";
    private final List<String> moveHistory = new ArrayList<>();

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

        this.botBrain = new HeuristicBot("Bot", 0.0, 1500);
        this.moveCoach = new MoveCoach();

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

    public boolean isCoachEnabled() { return coachEnabled; }
    public void setCoachEnabled(boolean enabled) { this.coachEnabled = enabled; }
    public double getPlayerWinProb() { return playerWinProb; }
    public MoveCoach.CoachReport getLastCoachReport() { return lastCoachReport; }
    public void setLastCoachReport(MoveCoach.CoachReport report) { this.lastCoachReport = report; }
    public String getLastBotSummary() { return lastBotSummary; }
    public List<String> getMoveHistory() { return moveHistory; }
    public boolean isMlModelLoaded() { return moveCoach.isMlModelLoaded(); }

    public MoveCoach.TurnSnapshot consumePendingCoachSnapshot() {
        MoveCoach.TurnSnapshot s = this.pendingCoachSnapshot;
        this.pendingCoachSnapshot = null;
        return s;
    }

    public MoveCoach.CoachReport analyzeSnapshot(MoveCoach.TurnSnapshot snapshot) {
        if (snapshot == null) return null;
        return moveCoach.analyzePlayerTurn(snapshot);
    }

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

        turnNumber++;
        int bagBefore = tilePool.getRemainingCount();
        Board boardSnap = MoveCoach.cloneBoard(board);
        List<Tile> rackSnap = MoveCoach.cloneRack(player.getRack(), true);

        pendingCoachSnapshot = new MoveCoach.TurnSnapshot(
                boardSnap, MoveCoach.cloneBoard(boardSnap),
                rackSnap, MoveCoach.cloneRack(rackSnap, true),
                new ArrayList<>(), new ArrayList<>(),
                0, 0, bagBefore, player.getScore(), bot.getScore(), turnNumber
        );
        playerWinProb = moveCoach.quickPredictPlayerWinProb(pendingCoachSnapshot);

        consecutivePasses++;
        addLog("T" + turnNumber + " You: PASS");
        System.out.println("-> " + player.getName() + " Pass (" + consecutivePasses + "/" + MAX_CONSECUTIVE_PASSES + ")");

        if (!checkAndFinalizeGameOver()) {
            switchTurn();
        }
    }

    public int submitPlayerMove() {
        if (!isPlayerTurn || gameOver || currentTurnPlacements.isEmpty()) return -1;
        if (!EquationValidator.isValid(board)) return -1;

        int turnScore = ScoreCalculator.calculateScore(currentTurnPlacements, board);
        int bagBefore = tilePool.getRemainingCount();
        int scoreBefore = player.getScore();
        turnNumber++;

        // สร้าง Snapshot ก่อนและหลังลงเพื่อส่งให้ MoveCoach วิเคราะห์บน Background Thread
        Board postBoardSnap = MoveCoach.cloneBoard(board);
        Board preBoardSnap = MoveCoach.cloneBoard(board);
        for (PlacementRecord r : currentTurnPlacements) {
            preBoardSnap.placeTile(r.row, r.col, null);
        }

        List<Tile> postRackSnap = MoveCoach.cloneRack(player.getRack(), true);
        List<Tile> preRackSnap = MoveCoach.cloneRack(player.getRack(), true);
        for (PlacementRecord r : currentTurnPlacements) {
            preRackSnap.add(MoveCoach.cloneTile(r.tile, true));
        }

        pendingCoachSnapshot = new MoveCoach.TurnSnapshot(
                preBoardSnap, postBoardSnap, preRackSnap, postRackSnap,
                MoveCoach.clonePlacements(currentTurnPlacements), new ArrayList<>(),
                2, turnScore, bagBefore, scoreBefore, bot.getScore(), turnNumber
        );
        playerWinProb = moveCoach.quickPredictPlayerWinProb(pendingCoachSnapshot);

        int tilesPlaced = currentTurnPlacements.size();
        player.addScore(turnScore);
        player.drawTiles(tilePool);
        currentTurnPlacements.clear();
        consecutivePasses = 0;

        addLog(String.format("T%d You: PLAY +%d (%d ตัว)%s",
                turnNumber, turnScore, tilesPlaced, tilesPlaced == 8 ? " [BINGO]" : ""));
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
        int bagBefore = tilePool.getRemainingCount();
        System.out.println("\n================ BOT TURN ================");
        System.out.println("Bag Remaining : " + bagBefore);
        System.out.println("Rack BEFORE   : " + formatRack(bot.getRack()));

        if (botBrain instanceof HeuristicBot) {
            HeuristicBot hBot = (HeuristicBot) botBrain;
            List<PlacementRecord> botPlacements = hBot.makeHeuristicMove(board, bot.getRack(), bagBefore);
            turnNumber++;

            if (!botPlacements.isEmpty()) {
                int turnScore = ScoreCalculator.calculateScore(botPlacements, board);
                bot.addScore(turnScore);
                lastBotPlacements.addAll(botPlacements);
                consecutivePasses = 0;

                playerWinProb = moveCoach.predictPlayerWinProbAfterBotMove(
                        board, bot.getRack(), botPlacements, 2, turnScore, botPlacements.size(),
                        bagBefore, bot.getScore(), player.getScore(), turnNumber
                );

                lastBotSummary = String.format("Bot ลง +%d pts (%d ตัว)%s",
                        turnScore, botPlacements.size(), botPlacements.size() == 8 ? " [BINGO!]" : "");
                addLog(String.format("T%d Bot: PLAY +%d (%d ตัว)%s",
                        turnNumber, turnScore, botPlacements.size(), botPlacements.size() == 8 ? " [BINGO]" : ""));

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
                if (bagBefore >= MIN_BAG_TO_SWAP) {
                    List<Integer> toSwap = new ArrayList<>(hBot.chooseTilesToSwap(bot.getRack()));
                    if (toSwap.size() > bagBefore) {
                        toSwap = new ArrayList<>(toSwap.subList(0, bagBefore));
                    }

                    List<Tile> swappedTiles = new ArrayList<>();
                    List<Tile> keptTiles = new ArrayList<>();
                    for (int i = 0; i < bot.getRack().size(); i++) {
                        if (toSwap.contains(i)) swappedTiles.add(bot.getRack().get(i));
                        else keptTiles.add(bot.getRack().get(i));
                    }

                    playerWinProb = moveCoach.predictPlayerWinProbAfterBotMove(
                            board, keptTiles, new ArrayList<>(), 1, 0, toSwap.size(),
                            bagBefore, bot.getScore(), player.getScore(), turnNumber
                    );

                    System.out.println("Action        : SWAP (" + toSwap.size() + " tiles)");
                    System.out.println("Swapped OUT   : " + formatRack(swappedTiles));

                    swapTilesForBot(toSwap);
                    consecutivePasses = 0;
                    lastBotSummary = String.format("Bot เปลี่ยนเบี้ย (%d ตัว)", toSwap.size());
                    addLog("T" + turnNumber + " Bot: EXCHANGE (" + toSwap.size() + " ตัว)");
                    System.out.println("Rack AFTER    : " + formatRack(bot.getRack()));
                } else {
                    consecutivePasses++;
                    playerWinProb = moveCoach.predictPlayerWinProbAfterBotMove(
                            board, bot.getRack(), new ArrayList<>(), 0, 0, 0,
                            bagBefore, bot.getScore(), player.getScore(), turnNumber
                    );
                    lastBotSummary = "Bot ผ่าน (" + consecutivePasses + "/" + MAX_CONSECUTIVE_PASSES + ")";
                    addLog("T" + turnNumber + " Bot: PASS");
                    System.out.println("Action        : PASS (Bag: " + bagBefore + " | Consecutive Passes: "
                            + consecutivePasses + "/" + MAX_CONSECUTIVE_PASSES + ")");
                }
            }
        }
        System.out.println("==========================================\n");

        if (!checkAndFinalizeGameOver()) {
            switchTurn();
        }
    }

    private void addLog(String entry) {
        moveHistory.add(0, entry);
        if (moveHistory.size() > 40) {
            moveHistory.remove(moveHistory.size() - 1);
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
        for (Tile t : rack) sum += t.getScore();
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
            int botPenalty = botRackSum * 2;
            bot.addScore(-botPenalty);
            sb.append("Reason: Player emptied rack (Bag empty)\n\n");
            sb.append(String.format("Player : %d pts (No penalty)\n", player.getScore()));
            sb.append(String.format("Bot    : %d - (%d x 2) = %d pts\n", botBefore, botRackSum, bot.getScore()));
            sb.append("Bot Remaining Rack: ").append(formatRack(bot.getRack()));
        } else if (botOut) {
            int playerPenalty = playerRackSum * 2;
            player.addScore(-playerPenalty);
            sb.append("Reason: Bot emptied rack (Bag empty)\n\n");
            sb.append(String.format("Player : %d - (%d x 2) = %d pts\n", playerBefore, playerRackSum, player.getScore()));
            sb.append(String.format("Bot    : %d pts (No penalty)\n", bot.getScore()));
            sb.append("Player Remaining Rack: ").append(formatRack(player.getRack()));
        } else {
            player.addScore(-playerRackSum);
            bot.addScore(-botRackSum);
            sb.append("Reason: 6 consecutive passes (Deadlock)\n\n");
            sb.append(String.format("Player : %d - %d = %d pts  | Left: %s\n",
                    playerBefore, playerRackSum, player.getScore(), formatRack(player.getRack())));
            sb.append(String.format("Bot    : %d - %d = %d pts  | Left: %s",
                    botBefore, botRackSum, bot.getScore(), formatRack(bot.getRack())));
        }

        // ล็อก Eval Bar ตามผลแพ้ชนะจริงเมื่อจบเกม
        if (player.getScore() > bot.getScore()) playerWinProb = 1.0;
        else if (bot.getScore() > player.getScore()) playerWinProb = 0.0;
        else playerWinProb = 0.5;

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

        turnNumber++;
        List<Tile> rack = player.getRack();
        Board boardSnap = MoveCoach.cloneBoard(board);
        List<Tile> preRackSnap = MoveCoach.cloneRack(rack, true);
        List<Tile> swappedSnap = new ArrayList<>();
        List<Tile> keptSnap = new ArrayList<>();
        for (int i = 0; i < rack.size(); i++) {
            if (rackIndices.contains(i)) swappedSnap.add(MoveCoach.cloneTile(rack.get(i), true));
            else keptSnap.add(MoveCoach.cloneTile(rack.get(i), true));
        }

        pendingCoachSnapshot = new MoveCoach.TurnSnapshot(
                boardSnap, MoveCoach.cloneBoard(boardSnap),
                preRackSnap, keptSnap,
                new ArrayList<>(), swappedSnap,
                1, 0, bagRem, player.getScore(), bot.getScore(), turnNumber
        );
        playerWinProb = moveCoach.quickPredictPlayerWinProb(pendingCoachSnapshot);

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

        for (int i = 0; i < tilesToReturn.size(); i++) {
            Tile drawn = tilePool.drawTile();
            if (drawn != null) rack.add(drawn);
        }
        tilePool.returnTiles(tilesToReturn);
        consecutivePasses = 0;
        addLog("T" + turnNumber + " You: EXCHANGE (" + tilesToReturn.size() + " ตัว)");
        switchTurn();
        return true;
    }
}