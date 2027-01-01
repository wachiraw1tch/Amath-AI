package com.wachirawit.amath.ui;

import com.wachirawit.amath.ai.BaseBot;
import com.wachirawit.amath.ai.BotProfile;
import com.wachirawit.amath.ai.BotV2;
import com.wachirawit.amath.ai.EndgameSolver;
import com.wachirawit.amath.ai.HeuristicBot;
import com.wachirawit.amath.ai.MonteCarloSimmer;
import com.wachirawit.amath.ai.MoveCoach;
import com.wachirawit.amath.ai.OrcaBot;
import com.wachirawit.amath.engine.EquationValidator;
import com.wachirawit.amath.engine.ScoreCalculator;
import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Player;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.model.TilePool;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

public class GameController {
    public static final int MIN_BAG_TO_SWAP = 5;
    public static final int MAX_CONSECUTIVE_PASSES = 6;

    public enum FirstMover {
        YOU("You"),
        BOT("Bot"),
        RANDOM("Random");

        private final String label;
        FirstMover(String label) { this.label = label; }
        public String getLabel() { return label; }
        @Override public String toString() { return label; }
    }

    public static class PerformanceStats {
        public final int turnsPlayed;
        public final int analyzedTurns;
        public final int bestMovesCount;
        public final int blundersCount;
        public final double avgWinChanceLossPct;

        public PerformanceStats(int turnsPlayed, int analyzedTurns,
                                int bestMovesCount, int blundersCount, double avgWinChanceLossPct) {
            this.turnsPlayed = turnsPlayed;
            this.analyzedTurns = analyzedTurns;
            this.bestMovesCount = bestMovesCount;
            this.blundersCount = blundersCount;
            this.avgWinChanceLossPct = avgWinChanceLossPct;
        }
    }

    private final BotProfile botProfile;
    private final FirstMover firstMoverOption;
    private final boolean playerMovesFirst;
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
    private int playerTurnsPlayed = 0;
    private boolean gameOver = false;
    private String gameOverSummary = "";
    private String gameOverReason = "";
    private int playerPrePenaltyScore = 0;
    private int botPrePenaltyScore = 0;
    private int playerPenaltyApplied = 0;
    private int botPenaltyApplied = 0;
    private String playerRemainingRackText = "(empty)";
    private String botRemainingRackText = "(empty)";

    // AI Coach, Telemetry & Eval Bar state
    private boolean coachEnabled = true;
    private double playerWinProb = 0.534; // Initial value for the side moving first, based on 5,000 games
    private String lastEngineTelemetry = "";
    private String lastBotPhase = "READY";
    private String lastBotMode = "Ready";
    private int lastBotRollouts = 0;
    private int lastBotDepth = 0;
    private double lastBotThinkMs = 0.0;
    
    public static class EvalPoint {
        public final int turn;
        public final double playerWinProb;
        public final boolean isPlayerMove;
        public final String summary;
        public MoveCoach.Grade grade;

        public EvalPoint(int turn, double playerWinProb, boolean isPlayerMove, String summary) {
            this.turn = turn;
            this.playerWinProb = playerWinProb;
            this.isPlayerMove = isPlayerMove;
            this.summary = summary;
        }
    }

    private final List<EvalPoint> evalHistory = new ArrayList<>();
    private final List<MoveCoach.CoachReport> playerCoachReports = new ArrayList<>();
    private MoveCoach.CoachReport lastCoachReport = null;
    private MoveCoach.TurnSnapshot pendingCoachSnapshot = null;
    private String lastBotSummary = "Ready to start. You move first.";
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
        this(BotProfile.TAIPAN, FirstMover.YOU, true);
    }

    public GameController(BotProfile profile) {
        this(profile, FirstMover.YOU, true);
    }

    public GameController(BotProfile profile, FirstMover firstMover, boolean coachEnabled) {
        this.botProfile = (profile != null) ? profile : BotProfile.TAIPAN;
        this.firstMoverOption = (firstMover != null) ? firstMover : FirstMover.YOU;
        if (this.firstMoverOption == FirstMover.YOU) {
            this.playerMovesFirst = true;
        } else if (this.firstMoverOption == FirstMover.BOT) {
            this.playerMovesFirst = false;
        } else {
            this.playerMovesFirst = new Random().nextBoolean();
        }

        this.board = new Board();
        this.tilePool = new TilePool();
        this.player = new Player("Player");
        this.bot = new Player(this.botProfile.getDisplayName());
        this.isPlayerTurn = this.playerMovesFirst;
        this.coachEnabled = coachEnabled;
        this.playerWinProb = this.playerMovesFirst ? 0.534 : 0.466;
        this.currentTurnPlacements = new ArrayList<>();
        this.lastBotPlacements = new ArrayList<>();

        switch (this.botProfile) {
            case ABACUS:
                this.botBrain = new HeuristicBot(BotProfile.ABACUS.getDisplayName(), 0.0, 1500L, false);
                break;
            case ORCA:
                this.botBrain = new OrcaBot(BotProfile.ORCA.getDisplayName(), 1500L);
                break;
            case TAIPAN:
            default:
                this.botBrain = new BotV2(BotProfile.TAIPAN.getDisplayName(), 1500L);
                break;
        }
        this.moveCoach = new MoveCoach();
        this.lastEngineTelemetry = this.botProfile.getBadge() + " • Ready";
        this.lastBotSummary = this.playerMovesFirst
                ? ("Ready vs " + this.botProfile.getDisplayName() + ". You move first.")
                : (this.botProfile.getDisplayName() + " moves first...");

        player.drawTiles(tilePool);
        bot.drawTiles(tilePool);
        this.evalHistory.add(new EvalPoint(0, this.playerWinProb, this.playerMovesFirst, "Start"));
    }

    public BotProfile getBotProfile() { return botProfile; }
    public FirstMover getFirstMoverOption() { return firstMoverOption; }
    public boolean didPlayerMoveFirst() { return playerMovesFirst; }
    public String getLastEngineTelemetry() { return lastEngineTelemetry; }
    public String getLastBotPhase() { return lastBotPhase; }
    public String getLastBotMode() { return lastBotMode; }
    public int getLastBotRollouts() { return lastBotRollouts; }
    public int getLastBotDepth() { return lastBotDepth; }
    public double getLastBotThinkMs() { return lastBotThinkMs; }
    public String getGameOverReason() { return gameOverReason; }
    public int getPlayerPrePenaltyScore() { return playerPrePenaltyScore; }
    public int getBotPrePenaltyScore() { return botPrePenaltyScore; }
    public int getPlayerPenaltyApplied() { return playerPenaltyApplied; }
    public int getBotPenaltyApplied() { return botPenaltyApplied; }
    public String getPlayerRemainingRackText() { return playerRemainingRackText; }
    public String getBotRemainingRackText() { return botRemainingRackText; }

    public PerformanceStats computePlayerPerformanceStats() {
        int analyzed = playerCoachReports.size();
        int bestCount = 0;
        int blunders = 0;
        double lossSum = 0.0;
        for (MoveCoach.CoachReport r : playerCoachReports) {
            if (r.grade == MoveCoach.Grade.BEST || r.grade == MoveCoach.Grade.BRILLIANT) {
                bestCount++;
            } else if (r.grade == MoveCoach.Grade.BLUNDER) {
                blunders++;
            }
            lossSum += Math.max(0.0, -r.winProbDeltaPct);
        }
        double avgLoss = (analyzed > 0) ? (lossSum / analyzed) : 0.0;
        return new PerformanceStats(playerTurnsPlayed, analyzed, bestCount, blunders, avgLoss);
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
    public List<EvalPoint> getEvalHistory() { return evalHistory; }

    private void recordEvalPoint(int turn, double prob, boolean isPlayer, String summary) {
        evalHistory.add(new EvalPoint(turn, prob, isPlayer, summary));
    }
    public void setLastCoachReport(MoveCoach.CoachReport report) {
        this.lastCoachReport = report;
        if (report != null) {
            this.playerCoachReports.add(report);
            for (int i = evalHistory.size() - 1; i >= 0; i--) {
                if (evalHistory.get(i).isPlayerMove && evalHistory.get(i).turn > 0) {
                    evalHistory.get(i).grade = report.grade;
                    break;
                }
            }
        }
    }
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
        playerTurnsPlayed++;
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
        recordEvalPoint(turnNumber, playerWinProb, true, "T" + turnNumber + " You: PASS");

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
        playerTurnsPlayed++;

        // Snapshot the state before and after the move for MoveCoach to analyze on a background thread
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
        recordEvalPoint(turnNumber, playerWinProb, true,
        String.format("T%d You: +%d%s", turnNumber, turnScore, tilesPlaced == 8 ? " [BINGO]" : ""));
        player.addScore(turnScore);
        player.drawTiles(tilePool);
        currentTurnPlacements.clear();
        consecutivePasses = 0;

        addLog(String.format("T%d You: PLAY +%d (%s)%s",
                turnNumber, turnScore, tileCount(tilesPlaced), tilesPlaced == 8 ? " [BINGO]" : ""));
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
        String botName = bot.getName();
        System.out.println("\n================ " + botName.toUpperCase() + " TURN ================");
        System.out.println("Bag Remaining : " + bagBefore);
        System.out.println("Rack BEFORE   : " + formatRack(bot.getRack()));

        List<PlacementRecord> botPlacements = Collections.emptyList();
        List<Integer> toSwap = Collections.emptyList();
        boolean botIsFirst = !playerMovesFirst;

        long turnStartNs = System.nanoTime();
        if (botBrain instanceof BotV2) {
            BotV2 v2Bot = (BotV2) botBrain;
            botPlacements = v2Bot.makeMove(
                    board, bot.getRack(), bagBefore, botIsFirst,
                    turnNumber + 1, bot.getScore(), player.getScore(),
                    consecutivePasses, null
            );
            double totalTurnMs = (System.nanoTime() - turnStartNs) / 1_000_000.0;
            if (botPlacements.isEmpty()) {
                toSwap = new ArrayList<>(v2Bot.getLastSwapIndices());
            }
            EndgameSolver.Result eg = v2Bot.getLastEndgameResult();
            MonteCarloSimmer.Result sim = v2Bot.getLastSimResult();
            if (eg != null) {
                lastBotPhase = "ENDGAME";
                lastBotMode = "EndgameSolver";
                lastBotRollouts = 0;
                lastBotDepth = eg.depthReached;
                lastBotThinkMs = eg.elapsedMs;
                lastEngineTelemetry = String.format("EndgameSolver • depth %d • %.0f ms", eg.depthReached, eg.elapsedMs);
            } else if (sim != null && v2Bot.getLastSimRollouts() > 0) {
                lastBotPhase = "2-PLY-SIM";
                lastBotMode = "2-Ply Sim";
                lastBotRollouts = v2Bot.getLastSimRollouts();
                lastBotDepth = 2;
                lastBotThinkMs = totalTurnMs;
                lastEngineTelemetry = String.format("2-Ply Sim • %d rollouts • %.0f ms", v2Bot.getLastSimRollouts(), totalTurnMs);
            } else {
                lastBotPhase = "1-PLY";
                lastBotMode = "1-Ply Fast-Path";
                lastBotRollouts = 0;
                lastBotDepth = 1;
                lastBotThinkMs = totalTurnMs;
                lastEngineTelemetry = String.format("1-Ply Fast-Path • %.0f ms", totalTurnMs);
            }
        } else if (botBrain instanceof OrcaBot) {
            OrcaBot orcaBot = (OrcaBot) botBrain;
            botPlacements = orcaBot.makeMove(
                    board, bot.getRack(), bagBefore, botIsFirst,
                    turnNumber + 1, bot.getScore(), player.getScore(),
                    consecutivePasses, null
            );
            double totalTurnMs = (System.nanoTime() - turnStartNs) / 1_000_000.0;
            if (botPlacements.isEmpty()) {
                toSwap = new ArrayList<>(orcaBot.getLastSwapIndices());
            }
            EndgameSolver.Result eg = orcaBot.getLastEndgameResult();
            MonteCarloSimmer.Result sim = orcaBot.getLastSimResult();
            if (eg != null) {
                lastBotPhase = "ENDGAME";
                lastBotMode = "EndgameSolver";
                lastBotRollouts = 0;
                lastBotDepth = eg.depthReached;
                lastBotThinkMs = eg.elapsedMs;
                lastEngineTelemetry = String.format("EndgameSolver • depth %d • %.0f ms", eg.depthReached, eg.elapsedMs);
            } else if (sim != null && orcaBot.getLastSimRollouts() > 0) {
                lastBotPhase = "2-PLY-CVAR";
                lastBotMode = "2-Ply CVaR Sim";
                lastBotRollouts = orcaBot.getLastSimRollouts();
                lastBotDepth = 2;
                lastBotThinkMs = totalTurnMs;
                lastEngineTelemetry = String.format("2-Ply CVaR Sim • %d rollouts • %.0f ms", orcaBot.getLastSimRollouts(), totalTurnMs);
            } else {
                lastBotPhase = "1-PLY";
                lastBotMode = "1-Ply Fast-Path";
                lastBotRollouts = 0;
                lastBotDepth = 1;
                lastBotThinkMs = totalTurnMs;
                lastEngineTelemetry = String.format("1-Ply Fast-Path • %.0f ms", totalTurnMs);
            }
        } else if (botBrain instanceof HeuristicBot) {
            HeuristicBot hBot = (HeuristicBot) botBrain;
            botPlacements = hBot.makeHeuristicMove(board, bot.getRack(), bagBefore);
            double totalTurnMs = (System.nanoTime() - turnStartNs) / 1_000_000.0;
            if (botPlacements.isEmpty() && bagBefore >= MIN_BAG_TO_SWAP) {
                toSwap = new ArrayList<>(hBot.chooseTilesToSwap(bot.getRack()));
            }
            lastBotPhase = "1-PLY";
            lastBotMode = "1-Ply Heuristic";
            lastBotRollouts = 0;
            lastBotDepth = 1;
            lastBotThinkMs = totalTurnMs;
            lastEngineTelemetry = String.format("1-Ply Heuristic • %.0f ms", totalTurnMs);
        }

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
            recordEvalPoint(turnNumber, playerWinProb, false,
                    String.format("T%d %s: +%d%s", turnNumber, botName, turnScore, botPlacements.size() == 8 ? " [BINGO]" : ""));
            lastBotSummary = String.format("%s played %s for +%d points%s",
                    botName, tileCount(botPlacements.size()), turnScore, botPlacements.size() == 8 ? " [BINGO!]" : "");
            addLog(String.format("T%d %s: PLAY +%d (%s)%s",
                    turnNumber, botName, turnScore, tileCount(botPlacements.size()), botPlacements.size() == 8 ? " [BINGO]" : ""));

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
        } else if (bagBefore >= MIN_BAG_TO_SWAP && !toSwap.isEmpty()) {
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
            recordEvalPoint(turnNumber, playerWinProb, false, "T" + turnNumber + " " + botName + ": SWAP (" + toSwap.size() + ")");
            System.out.println("Action        : SWAP (" + toSwap.size() + " tiles)");
            System.out.println("Swapped OUT   : " + formatRack(swappedTiles));

            swapTilesForBot(toSwap);
            consecutivePasses = 0;
            lastBotSummary = botName + " exchanged " + tileCount(toSwap.size());
            addLog("T" + turnNumber + " " + botName + ": EXCHANGE (" + tileCount(toSwap.size()) + ")");
            System.out.println("Rack AFTER    : " + formatRack(bot.getRack()));
        } else {
            consecutivePasses++;
            playerWinProb = moveCoach.predictPlayerWinProbAfterBotMove(
                    board, bot.getRack(), new ArrayList<>(), 0, 0, 0,
                    bagBefore, bot.getScore(), player.getScore(), turnNumber
            );
            recordEvalPoint(turnNumber, playerWinProb, false, "T" + turnNumber + " " + botName + ": PASS");
            lastBotSummary = botName + " passed (" + consecutivePasses + " of " + MAX_CONSECUTIVE_PASSES + " passes in a row)";
            addLog("T" + turnNumber + " " + botName + ": PASS");
            System.out.println("Action        : PASS (Bag: " + bagBefore + " | Consecutive Passes: "
                    + consecutivePasses + "/" + MAX_CONSECUTIVE_PASSES + ")");
        }
        System.out.println("==========================================\n");

        if (!checkAndFinalizeGameOver()) {
            switchTurn();
        }
    }

    private static String tileCount(int n) {
        return n + (n == 1 ? " tile" : " tiles");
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

        this.playerPrePenaltyScore = playerBefore;
        this.botPrePenaltyScore = botBefore;
        this.playerRemainingRackText = formatRack(player.getRack());
        this.botRemainingRackText = formatRack(bot.getRack());

        StringBuilder sb = new StringBuilder();
        String botName = bot.getName();

        if (playerOut) {
            int botPenalty = botRackSum * 2;
            bot.addScore(-botPenalty);
            this.playerPenaltyApplied = 0;
            this.botPenaltyApplied = botPenalty;
            this.gameOverReason = "Player emptied rack (Bag empty)";
            sb.append("Reason: ").append(this.gameOverReason).append("\n\n");
            sb.append(String.format("Player     : %d pts (No penalty)\n", player.getScore()));
            sb.append(String.format("%-10s : %d - (%d x 2) = %d pts\n", botName, botBefore, botRackSum, bot.getScore()));
            sb.append(botName).append(" Remaining Rack: ").append(this.botRemainingRackText);
        } else if (botOut) {
            int playerPenalty = playerRackSum * 2;
            player.addScore(-playerPenalty);
            this.playerPenaltyApplied = playerPenalty;
            this.botPenaltyApplied = 0;
            this.gameOverReason = botName + " emptied rack (Bag empty)";
            sb.append("Reason: ").append(this.gameOverReason).append("\n\n");
            sb.append(String.format("Player     : %d - (%d x 2) = %d pts\n", playerBefore, playerRackSum, player.getScore()));
            sb.append(String.format("%-10s : %d pts (No penalty)\n", botName, bot.getScore()));
            sb.append("Player Remaining Rack: ").append(this.playerRemainingRackText);
        } else {
            player.addScore(-playerRackSum);
            bot.addScore(-botRackSum);
            this.playerPenaltyApplied = playerRackSum;
            this.botPenaltyApplied = botRackSum;
            this.gameOverReason = "6 consecutive passes (Deadlock)";
            sb.append("Reason: ").append(this.gameOverReason).append("\n\n");
            sb.append(String.format("Player     : %d - %d = %d pts  | Left: %s\n",
                    playerBefore, playerRackSum, player.getScore(), this.playerRemainingRackText));
            sb.append(String.format("%-10s : %d - %d = %d pts  | Left: %s",
                    botName, botBefore, botRackSum, bot.getScore(), this.botRemainingRackText));
        }

        // Lock the eval bar to the actual result when the game ends
        if (player.getScore() > bot.getScore()) playerWinProb = 1.0;
        else if (bot.getScore() > player.getScore()) playerWinProb = 0.0;
        else playerWinProb = 0.5;
        recordEvalPoint(turnNumber, playerWinProb, false, "GAME OVER");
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
        playerTurnsPlayed++;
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
        recordEvalPoint(turnNumber, playerWinProb, true, "T" + turnNumber + " You: SWAP (" + swappedSnap.size() + ")");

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
        addLog("T" + turnNumber + " You: EXCHANGE (" + tileCount(tilesToReturn.size()) + ")");
        switchTurn();
        return true;
    }

    public static Map<String, Integer> getTotalTileDistribution() {
        Map<String, Integer> map = new LinkedHashMap<>();
        map.put("0", 5);  map.put("1", 6);  map.put("2", 6);  map.put("3", 5);  map.put("4", 5);
        map.put("5", 4);  map.put("6", 4);  map.put("7", 4);  map.put("8", 4);  map.put("9", 4);
        map.put("10", 2); map.put("11", 1); map.put("12", 2); map.put("13", 1); map.put("14", 1);
        map.put("15", 1); map.put("16", 1); map.put("17", 1); map.put("18", 1); map.put("19", 1);
        map.put("20", 1);
        map.put("=", 11);
        map.put("BLANK", 4);
        map.put("+", 4);  map.put("-", 4);  map.put("x", 4);  map.put("÷", 4);
        map.put("+/-", 5); map.put("x/÷", 4);
        return map;
    }

    /** Returns the unseen tile counts (bag + bot rack) by removing tiles on the board and on the player's rack. */
    public Map<String, Integer> getUnseenTileCounts() {
        Map<String, Integer> counts = getTotalTileDistribution();

        // 1. Remove every tile on the board (counted by real faceValue, so blanks are not miscounted)
        for (int r = 0; r < 15; r++) {
            for (int c = 0; c < 15; c++) {
                Tile t = board.getTileAt(r, c);
                if (t != null) {
                    decrementTileCount(counts, t);
                }
            }
        }

        // 2. Remove the tiles currently on the player's rack
        for (Tile t : player.getRack()) {
            decrementTileCount(counts, t);
        }

        return counts;
    }

    private void decrementTileCount(Map<String, Integer> counts, Tile t) {
        String key;
        if (t.getType() == Tile.Type.BLANK || t.getFaceValue() == null || t.getFaceValue().isEmpty()) {
            key = "BLANK";
        } else {
            key = t.getFaceValue().replace("×", "x");
        }
        counts.computeIfPresent(key, (k, v) -> Math.max(0, v - 1));
    }
}