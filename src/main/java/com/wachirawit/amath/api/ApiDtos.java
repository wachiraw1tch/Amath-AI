package com.wachirawit.amath.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;
import java.util.Map;

/**
 * Clean JSON Request & Response DTOs for the A-Math Studio REST API.
 */
public final class ApiDtos {

    private ApiDtos() {
    }

    // =========================================================================
    // REQUEST DTOs
    // =========================================================================

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class CreateGameRequest {
        public String botProfile;    // "ABACUS", "ORCA", "TAIPAN" (default "TAIPAN")
        public String firstMover;    // "PLAYER", "BOT", "RANDOM" (default "PLAYER")
        public Boolean coachEnabled; // default true
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class PlacementInput {
        public int row;
        public int col;
        public int rackIndex;
        public String blankSymbol; // required for BLANK, "+/-", "x/÷"
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class PlayMoveRequest {
        public List<PlacementInput> placements;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ExchangeRequest {
        public List<Integer> rackIndices;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class PuzzleHintRequest {
        public Integer level; // 1 = subtle tactical hint, 2 = full solution reveal
    }

    // =========================================================================
    // RESPONSE DTOs
    // =========================================================================

    public static class HealthResponse {
        public final String status;
        public final List<String> engines;

        public HealthResponse(String status, List<String> engines) {
            this.status = status;
            this.engines = engines;
        }
    }

    public static class ErrorResponse {
        public final String error;
        public final String errorTh;

        public ErrorResponse(String error, String errorTh) {
            this.error = error;
            this.errorTh = errorTh;
        }
    }

    public static class BotCatalogItem {
        public final String id;
        public final String name;
        public final String badge;
        public final String tagline;
        public final String description;
        public final String accentColor;
        public final String softTintColor;
        public final String difficulty;

        public BotCatalogItem(String id, String name, String badge, String tagline,
                              String description, String accentColor, String softTintColor, String difficulty) {
            this.id = id;
            this.name = name;
            this.badge = badge;
            this.tagline = tagline;
            this.description = description;
            this.accentColor = accentColor;
            this.softTintColor = softTintColor;
            this.difficulty = difficulty;
        }
    }

    public static class BotInfoDto {
        public final String id;
        public final String name;
        public final String tagline;
        public final String accentColor;

        public BotInfoDto(String id, String name, String tagline, String accentColor) {
            this.id = id;
            this.name = name;
            this.tagline = tagline;
            this.accentColor = accentColor;
        }
    }

    public static class BoardTileDto {
        public final String symbol;
        public final int points;
        public final boolean isBlank;
        public final String assignedSymbol;
        public final boolean placedByLastMove;

        public BoardTileDto(String symbol, int points, boolean isBlank,
                            String assignedSymbol, boolean placedByLastMove) {
            this.symbol = symbol;
            this.points = points;
            this.isBlank = isBlank;
            this.assignedSymbol = assignedSymbol;
            this.placedByLastMove = placedByLastMove;
        }
    }

    public static class BoardCellDto {
        public final int row;
        public final int col;
        public final String multiplier; // "3E", "2E", "3P", "2P", "START", "NONE"
        public final BoardTileDto tile; // null if empty

        public BoardCellDto(int row, int col, String multiplier, BoardTileDto tile) {
            this.row = row;
            this.col = col;
            this.multiplier = multiplier;
            this.tile = tile;
        }
    }

    public static class RackTileDto {
        public final int index;
        public final String symbol;
        public final int points;
        public final boolean isBlank;

        public RackTileDto(int index, String symbol, int points, boolean isBlank) {
            this.index = index;
            this.symbol = symbol;
            this.points = points;
            this.isBlank = isBlank;
        }
    }

    public static class FinalPenaltyBreakdownDto {
        public final int playerPrePenalty;
        public final int playerPenalty;
        public final int playerFinal;
        public final String playerRemainingRack;
        public final int botPrePenalty;
        public final int botPenalty;
        public final int botFinal;
        public final String botRemainingRack;

        public FinalPenaltyBreakdownDto(int playerPrePenalty, int playerPenalty, int playerFinal,
                                        String playerRemainingRack, int botPrePenalty, int botPenalty,
                                        int botFinal, String botRemainingRack) {
            this.playerPrePenalty = playerPrePenalty;
            this.playerPenalty = playerPenalty;
            this.playerFinal = playerFinal;
            this.playerRemainingRack = playerRemainingRack;
            this.botPrePenalty = botPrePenalty;
            this.botPenalty = botPenalty;
            this.botFinal = botFinal;
            this.botRemainingRack = botRemainingRack;
        }
    }

    public static class ScoresDto {
        public final int player;
        public final int bot;
        public final int spread;
        public final FinalPenaltyBreakdownDto finalPenaltyBreakdown;

        public ScoresDto(int player, int bot, int spread, FinalPenaltyBreakdownDto finalPenaltyBreakdown) {
            this.player = player;
            this.bot = bot;
            this.spread = spread;
            this.finalPenaltyBreakdown = finalPenaltyBreakdown;
        }
    }

    public static class WinChancePointDto {
        public final int turn;
        public final double winProb;
        public final boolean isPlayerMove;
        public final String summary;
        public final String grade;

        public WinChancePointDto(int turn, double winProb, boolean isPlayerMove, String summary, String grade) {
            this.turn = turn;
            this.winProb = winProb;
            this.isPlayerMove = isPlayerMove;
            this.summary = summary;
            this.grade = grade;
        }
    }

    public static class GhostTileDto {
        public final int row;
        public final int col;
        public final String symbol;
        public final boolean isBlank;

        public GhostTileDto(int row, int col, String symbol, boolean isBlank) {
            this.row = row;
            this.col = col;
            this.symbol = symbol;
            this.isBlank = isBlank;
        }
    }

    public static class CoachEvalDto {
        public final String verdict;
        public final String gradeKey;
        public final String colorHex;
        public final double winProbDelta;
        public final double playerWinProb;
        public final double bestWinProb;
        public final String playerMoveSummary;
        public final String bestMoveSummary;
        public final List<String> reasons;
        public final List<GhostTileDto> bestMoveTiles;

        public CoachEvalDto(String verdict, String gradeKey, String colorHex, double winProbDelta,
                            double playerWinProb, double bestWinProb, String playerMoveSummary,
                            String bestMoveSummary, List<String> reasons, List<GhostTileDto> bestMoveTiles) {
            this.verdict = verdict;
            this.gradeKey = gradeKey;
            this.colorHex = colorHex;
            this.winProbDelta = winProbDelta;
            this.playerWinProb = playerWinProb;
            this.bestWinProb = bestWinProb;
            this.playerMoveSummary = playerMoveSummary;
            this.bestMoveSummary = bestMoveSummary;
            this.reasons = reasons;
            this.bestMoveTiles = bestMoveTiles;
        }
    }

    public static class BotTelemetryDto {
        public final String phase;
        public final String mode;
        public final int rollouts;
        public final int depth;
        public final double thinkMs;
        public final String label;
        public final String summary;

        public BotTelemetryDto(String phase, String mode, int rollouts, int depth,
                               double thinkMs, String label, String summary) {
            this.phase = phase;
            this.mode = mode;
            this.rollouts = rollouts;
            this.depth = depth;
            this.thinkMs = thinkMs;
            this.label = label;
            this.summary = summary;
        }
    }

    public static class PlayerStatsDto {
        public final int turns;
        public final int analyzedTurns;
        public final int bestMoves;
        public final int blunders;
        public final double avgWinLoss;

        public PlayerStatsDto(int turns, int analyzedTurns, int bestMoves, int blunders, double avgWinLoss) {
            this.turns = turns;
            this.analyzedTurns = analyzedTurns;
            this.bestMoves = bestMoves;
            this.blunders = blunders;
            this.avgWinLoss = avgWinLoss;
        }
    }

    public static class GameStateResponse {
        public final String gameId;
        public final BotInfoDto bot;
        public final String status; // "PLAYING" | "GAME_OVER"
        public final String endReason;
        public final boolean isPlayerTurn;
        public final boolean coachEnabled;
        public final boolean canSwap;
        public final int maxSwappableTiles;
        public final int consecutivePasses;
        public final List<List<BoardCellDto>> board;
        public final List<RackTileDto> playerRack;
        public final int tilesInBag;
        public final int botRackCount;
        public final Map<String, Integer> unseenCounts;
        public final ScoresDto scores;
        public final List<WinChancePointDto> winChanceHistory;
        public final CoachEvalDto lastCoachEval;
        public final BotTelemetryDto lastBotTelemetry;
        public final List<String> moveHistory;
        public final PlayerStatsDto playerStats;

        public GameStateResponse(String gameId, BotInfoDto bot, String status, String endReason,
                                 boolean isPlayerTurn, boolean coachEnabled, boolean canSwap,
                                 int maxSwappableTiles, int consecutivePasses,
                                 List<List<BoardCellDto>> board, List<RackTileDto> playerRack,
                                 int tilesInBag, int botRackCount, Map<String, Integer> unseenCounts,
                                 ScoresDto scores, List<WinChancePointDto> winChanceHistory,
                                 CoachEvalDto lastCoachEval, BotTelemetryDto lastBotTelemetry,
                                 List<String> moveHistory, PlayerStatsDto playerStats) {
            this.gameId = gameId;
            this.bot = bot;
            this.status = status;
            this.endReason = endReason;
            this.isPlayerTurn = isPlayerTurn;
            this.coachEnabled = coachEnabled;
            this.canSwap = canSwap;
            this.maxSwappableTiles = maxSwappableTiles;
            this.consecutivePasses = consecutivePasses;
            this.board = board;
            this.playerRack = playerRack;
            this.tilesInBag = tilesInBag;
            this.botRackCount = botRackCount;
            this.unseenCounts = unseenCounts;
            this.scores = scores;
            this.winChanceHistory = winChanceHistory;
            this.lastCoachEval = lastCoachEval;
            this.lastBotTelemetry = lastBotTelemetry;
            this.moveHistory = moveHistory;
            this.playerStats = playerStats;
        }
    }

    // =========================================================================
    // PUZZLE TRAINER DTOs
    // =========================================================================

    public static class PuzzleSummaryDto {
        public final String puzzleId;
        public final String category;
        public final boolean isHardBingo;
        public final int sourceGame;
        public final int turnNum;
        public final int tilesInBag;
        public final String difficulty;
        public final String objectiveTagline;
        public final int myScore;
        public final int oppScore;

        public PuzzleSummaryDto(String puzzleId, String category, boolean isHardBingo,
                                int sourceGame, int turnNum, int tilesInBag, String difficulty,
                                String objectiveTagline, int myScore, int oppScore) {
            this.puzzleId = puzzleId;
            this.category = category;
            this.isHardBingo = isHardBingo;
            this.sourceGame = sourceGame;
            this.turnNum = turnNum;
            this.tilesInBag = tilesInBag;
            this.difficulty = difficulty;
            this.objectiveTagline = objectiveTagline;
            this.myScore = myScore;
            this.oppScore = oppScore;
        }
    }

    public static class PuzzleDetailResponse {
        public final String puzzleId;
        public final String category;
        public final boolean isHardBingo;
        public final int sourceGame;
        public final int turnNum;
        public final int tilesInBag;
        public final int botRackCount;
        public final String difficulty;
        public final String objectiveTagline;
        public final String objectiveText;
        public final List<List<BoardCellDto>> board;
        public final List<RackTileDto> playerRack;
        public final ScoresDto scores;
        public final Map<String, Integer> unseenCounts;

        public PuzzleDetailResponse(String puzzleId, String category, boolean isHardBingo,
                                    int sourceGame, int turnNum, int tilesInBag, int botRackCount,
                                    String difficulty, String objectiveTagline, String objectiveText,
                                    List<List<BoardCellDto>> board, List<RackTileDto> playerRack,
                                    ScoresDto scores, Map<String, Integer> unseenCounts) {
            this.puzzleId = puzzleId;
            this.category = category;
            this.isHardBingo = isHardBingo;
            this.sourceGame = sourceGame;
            this.turnNum = turnNum;
            this.tilesInBag = tilesInBag;
            this.botRackCount = botRackCount;
            this.difficulty = difficulty;
            this.objectiveTagline = objectiveTagline;
            this.objectiveText = objectiveText;
            this.board = board;
            this.playerRack = playerRack;
            this.scores = scores;
            this.unseenCounts = unseenCounts;
        }
    }

    public static class PuzzleAttemptResponse {
        public final String puzzleId;
        public final String verdict; // "SOLVED" | "CLOSE" | "WRONG" | "TRAP"
        public final boolean solved;
        public final String playerEquation;
        public final int playerScore;
        public final int tilesUsed;
        public final int scoreDelta; // playerScore - targetScore (only informational; negative if below target)
        public final String feedback;
        public final String bestMoveSummary; // populated when solved
        public final Integer bestMoveScore;  // populated when solved
        public final List<GhostTileDto> bestMoveTiles; // populated when solved
        public final List<String> hardTags; // populated when solved & isHardBingo

        public PuzzleAttemptResponse(String puzzleId, String verdict, boolean solved,
                                     String playerEquation, int playerScore, int tilesUsed,
                                     int scoreDelta, String feedback,
                                     String bestMoveSummary, Integer bestMoveScore,
                                     List<GhostTileDto> bestMoveTiles, List<String> hardTags) {
            this.puzzleId = puzzleId;
            this.verdict = verdict;
            this.solved = solved;
            this.playerEquation = playerEquation;
            this.playerScore = playerScore;
            this.tilesUsed = tilesUsed;
            this.scoreDelta = scoreDelta;
            this.feedback = feedback;
            this.bestMoveSummary = bestMoveSummary;
            this.bestMoveScore = bestMoveScore;
            this.bestMoveTiles = bestMoveTiles;
            this.hardTags = hardTags;
        }
    }

    public static class PuzzleHintResponse {
        public final String puzzleId;
        public final int level;
        public final String hintText;
        public final String direction;
        public final String anchorLine;
        public final int tilesUsed;
        public final String bestMoveSummary; // populated for level 2
        public final Integer bestMoveScore;  // populated for level 2
        public final List<GhostTileDto> bestMoveTiles; // populated for level 2
        public final List<String> hardTags; // populated for level 2 & isHardBingo

        public PuzzleHintResponse(String puzzleId, int level, String hintText,
                                  String direction, String anchorLine, int tilesUsed,
                                  String bestMoveSummary, Integer bestMoveScore,
                                  List<GhostTileDto> bestMoveTiles, List<String> hardTags) {
            this.puzzleId = puzzleId;
            this.level = level;
            this.hintText = hintText;
            this.direction = direction;
            this.anchorLine = anchorLine;
            this.tilesUsed = tilesUsed;
            this.bestMoveSummary = bestMoveSummary;
            this.bestMoveScore = bestMoveScore;
            this.bestMoveTiles = bestMoveTiles;
            this.hardTags = hardTags;
        }
    }
}
