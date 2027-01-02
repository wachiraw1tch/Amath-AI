package com.wachirawit.amath.api;

import com.wachirawit.amath.ai.BotProfile;
import com.wachirawit.amath.ai.MoveCoach;
import com.wachirawit.amath.api.ApiDtos.*;
import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.CellType;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Thread-safe manager for active A-Math web sessions.
 * Each session owns an isolated GameController instance guarded by per-session synchronization
 * so concurrent HTTP requests never corrupt board or rack state.
 * Sessions expire automatically after inactivity (default: 60 minutes) and are bounded by a max cap.
 */
public class GameSessionManager {

    public static final long DEFAULT_SESSION_TTL_MS = TimeUnit.MINUTES.toMillis(60);
    public static final long DEFAULT_CLEANUP_INTERVAL_MS = TimeUnit.MINUTES.toMillis(5);
    public static final int DEFAULT_MAX_SESSIONS = 1_000;

    private static final Set<String> VALID_BLANK_SYMBOLS = buildValidBlankSymbols();

    public static class SessionNotFoundException extends RuntimeException {
        public final String messageTh;

        public SessionNotFoundException(String messageEn, String messageTh) {
            super(messageEn);
            this.messageTh = messageTh;
        }
    }

    public static class InvalidMoveException extends RuntimeException {
        public final String messageTh;

        public InvalidMoveException(String messageEn, String messageTh) {
            super(messageEn);
            this.messageTh = messageTh;
        }
    }

    public static class GameSession {
        public final String gameId;
        public final GameController controller;
        public final long createdAtMs;
        public volatile long lastAccessedAtMs;

        GameSession(String gameId, GameController controller, long nowMs) {
            this.gameId = gameId;
            this.controller = controller;
            this.createdAtMs = nowMs;
            this.lastAccessedAtMs = nowMs;
        }

        void touch(long nowMs) {
            this.lastAccessedAtMs = nowMs;
        }
    }

    private final ConcurrentHashMap<String, GameSession> sessions = new ConcurrentHashMap<>();
    private final long sessionTtlMs;
    private final int maxSessions;
    private final LongSupplier clockMs;
    private final ScheduledExecutorService cleanupExecutor;

    public GameSessionManager() {
        this(DEFAULT_SESSION_TTL_MS, DEFAULT_MAX_SESSIONS, System::currentTimeMillis, DEFAULT_CLEANUP_INTERVAL_MS);
    }

    public GameSessionManager(long sessionTtlMs, int maxSessions, LongSupplier clockMs, long cleanupIntervalMs) {
        if (sessionTtlMs <= 0) {
            throw new IllegalArgumentException("sessionTtlMs must be positive");
        }
        if (maxSessions <= 0) {
            throw new IllegalArgumentException("maxSessions must be positive");
        }
        this.sessionTtlMs = sessionTtlMs;
        this.maxSessions = maxSessions;
        this.clockMs = (clockMs != null) ? clockMs : System::currentTimeMillis;

        if (cleanupIntervalMs > 0) {
            this.cleanupExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "amath-session-reaper");
                t.setDaemon(true);
                return t;
            });
            this.cleanupExecutor.scheduleAtFixedRate(
                    this::evictExpiredSessions,
                    cleanupIntervalMs,
                    cleanupIntervalMs,
                    TimeUnit.MILLISECONDS
            );
        } else {
            this.cleanupExecutor = null;
        }
    }

    public GameStateResponse createGame(CreateGameRequest req) {
        BotProfile profile = parseBotProfile(req != null ? req.botProfile : null);
        GameController.FirstMover firstMover = parseFirstMover(req != null ? req.firstMover : null);
        boolean coachEnabled = (req == null || req.coachEnabled == null) ? true : req.coachEnabled;

        evictExpiredSessions();
        enforceMaxSessionCap();

        long nowMs = clockMs.getAsLong();
        String gameId = UUID.randomUUID().toString();
        GameController controller = new GameController(profile, firstMover, coachEnabled);
        GameSession session = new GameSession(gameId, controller, nowMs);

        synchronized (session) {
            // If firstMover resolves to BOT, immediately execute the bot's opening turn
            if (!controller.isPlayerTurn() && !controller.isGameOver()) {
                controller.executeBotTurn();
            }
            session.touch(clockMs.getAsLong());
            sessions.put(gameId, session);
            return buildStateResponse(session);
        }
    }

    public GameStateResponse getGameState(String gameId) {
        GameSession session = requireSession(gameId);
        synchronized (session) {
            return buildStateResponse(session);
        }
    }

    public GameStateResponse playMove(String gameId, PlayMoveRequest req) {
        GameSession session = requireSession(gameId);
        synchronized (session) {
            GameController controller = session.controller;
            ensurePlayerCanAct(controller);

            if (req == null || req.placements == null || req.placements.isEmpty()) {
                throw new InvalidMoveException(
                        "At least one tile placement is required.",
                        "กรุณาวางเบี้ยอย่างน้อย 1 ตัวบนกระดาน"
                );
            }

            List<Tile> rack = controller.getPlayer().getRack();
            Board board = controller.getBoard();
            boolean wasEmptyBoard = board.isEmpty();

            validatePlacementGeometryAndTiles(req.placements, board, rack, wasEmptyBoard);

            // Preserve original rack ordering in case equation validation fails
            List<Tile> originalRackOrder = new ArrayList<>(rack);

            // Place tiles in descending rackIndex order so list removals do not shift remaining indices
            List<PlacementInput> sortedByRackDesc = new ArrayList<>(req.placements);
            sortedByRackDesc.sort((a, b) -> Integer.compare(b.rackIndex, a.rackIndex));

            Map<String, String> normalizedSymbolsByCoord = new HashMap<>();
            for (PlacementInput p : req.placements) {
                Tile t = rack.get(p.rackIndex);
                String chosen = resolveSpecialSymbol(t, p.blankSymbol);
                if (chosen != null) {
                    normalizedSymbolsByCoord.put(p.row + "," + p.col, chosen);
                }
            }

            for (PlacementInput p : sortedByRackDesc) {
                controller.placeTileFromRack(p.row, p.col, p.rackIndex);
            }
            for (GameController.PlacementRecord rec : controller.getCurrentTurnPlacements()) {
                String sym = normalizedSymbolsByCoord.get(rec.row + "," + rec.col);
                if (sym != null) {
                    rec.tile.setChosenValue(sym);
                }
            }

            int score = controller.submitPlayerMove();
            if (score < 0) {
                controller.recallAllTiles();
                restoreRackOrder(rack, originalRackOrder);
                throw new InvalidMoveException(
                        "Invalid equation or illegal A-Math tile sequence. Check math equality and connecting lines.",
                        "สมการไม่ถูกต้องหรือรูปแบบการวางเบี้ยผิดกติกา A-Math กรุณาตรวจสอบเครื่องหมายและเส้นสมการที่ตัดกัน"
                );
            }

            runCoachAndBotReply(controller);
            return buildStateResponse(session);
        }
    }

    public GameStateResponse exchangeTiles(String gameId, ExchangeRequest req) {
        GameSession session = requireSession(gameId);
        synchronized (session) {
            GameController controller = session.controller;
            ensurePlayerCanAct(controller);

            if (!controller.canSwap()) {
                throw new InvalidMoveException(
                        "Cannot exchange tiles when fewer than " + GameController.MIN_BAG_TO_SWAP + " tiles remain in the bag.",
                        "ไม่สามารถเปลี่ยนเบี้ยได้เมื่อเบี้ยในถุงเหลือน้อยกว่า " + GameController.MIN_BAG_TO_SWAP + " ตัว"
                );
            }
            if (req == null || req.rackIndices == null || req.rackIndices.isEmpty()) {
                throw new InvalidMoveException(
                        "Select at least one tile index to exchange.",
                        "กรุณาเลือกเบี้ยอย่างน้อย 1 ตัวเพื่อเปลี่ยน"
                );
            }

            int rackSize = controller.getPlayer().getRack().size();
            int maxSwappable = controller.getMaxSwappableTiles();
            Set<Integer> unique = new LinkedHashSet<>();
            for (Integer idx : req.rackIndices) {
                if (idx == null || idx < 0 || idx >= rackSize) {
                    throw new InvalidMoveException(
                            "Invalid rackIndex for exchange: " + idx,
                            "ตำแหน่งเบี้ยในมือไม่ถูกต้อง: " + idx
                    );
                }
                if (!unique.add(idx)) {
                    throw new InvalidMoveException(
                            "Duplicate rackIndex in exchange request: " + idx,
                            "มีการระบุตำแหน่งเบี้ยซ้ำในการเปลี่ยนเบี้ย: " + idx
                    );
                }
            }
            if (unique.size() > maxSwappable) {
                throw new InvalidMoveException(
                        "Requested " + unique.size() + " tiles to exchange, but maximum allowed is " + maxSwappable + ".",
                        "เลือกเปลี่ยนเบี้ย " + unique.size() + " ตัว เกินจำนวนสูงสุดที่อนุญาต (" + maxSwappable + " ตัว)"
                );
            }

            boolean ok = controller.swapTiles(new ArrayList<>(unique));
            if (!ok) {
                throw new InvalidMoveException(
                        "Tile exchange could not be completed.",
                        "ไม่สามารถเปลี่ยนเบี้ยในเทิร์นนี้ได้"
                );
            }

            runCoachAndBotReply(controller);
            return buildStateResponse(session);
        }
    }

    public GameStateResponse passTurn(String gameId) {
        GameSession session = requireSession(gameId);
        synchronized (session) {
            GameController controller = session.controller;
            ensurePlayerCanAct(controller);

            controller.passTurn();
            runCoachAndBotReply(controller);
            return buildStateResponse(session);
        }
    }

    public int getActiveSessionCount() {
        return sessions.size();
    }

    public int evictExpiredSessions() {
        long nowMs = clockMs.getAsLong();
        int removed = 0;
        for (Map.Entry<String, GameSession> entry : sessions.entrySet()) {
            GameSession s = entry.getValue();
            if (isExpired(s, nowMs)) {
                if (sessions.remove(entry.getKey(), s)) {
                    removed++;
                }
            }
        }
        return removed;
    }

    public void shutdown() {
        if (cleanupExecutor != null) {
            cleanupExecutor.shutdownNow();
        }
    }

    private void enforceMaxSessionCap() {
        while (sessions.size() >= maxSessions) {
            String oldestKey = null;
            GameSession oldestSession = null;
            long oldestAccess = Long.MAX_VALUE;
            for (Map.Entry<String, GameSession> entry : sessions.entrySet()) {
                long accessed = entry.getValue().lastAccessedAtMs;
                if (accessed < oldestAccess) {
                    oldestAccess = accessed;
                    oldestKey = entry.getKey();
                    oldestSession = entry.getValue();
                }
            }
            if (oldestKey == null) {
                break;
            }
            sessions.remove(oldestKey, oldestSession);
        }
    }

    private boolean isExpired(GameSession session, long nowMs) {
        return (nowMs - session.lastAccessedAtMs) >= sessionTtlMs;
    }

    private void runCoachAndBotReply(GameController controller) {
        MoveCoach.TurnSnapshot snap = controller.consumePendingCoachSnapshot();
        if (controller.isCoachEnabled() && snap != null) {
            MoveCoach.CoachReport report = controller.analyzeSnapshot(snap);
            controller.setLastCoachReport(report);
        }
        if (!controller.isGameOver() && !controller.isPlayerTurn()) {
            controller.executeBotTurn();
        }
    }

    private GameSession requireSession(String gameId) {
        if (gameId == null || gameId.isBlank()) {
            throw new SessionNotFoundException("Game ID is required.", "กรุณาระบุรหัสเกม");
        }
        GameSession s = sessions.get(gameId);
        if (s == null) {
            throw new SessionNotFoundException("Game session not found: " + gameId, "ไม่พบห้องเกม: " + gameId);
        }
        long nowMs = clockMs.getAsLong();
        if (isExpired(s, nowMs)) {
            sessions.remove(gameId, s);
            throw new SessionNotFoundException(
                    "Game session expired due to inactivity: " + gameId,
                    "ห้องเกมหมดอายุเนื่องจากไม่มีการใช้งาน: " + gameId
            );
        }
        s.touch(nowMs);
        return s;
    }

    private static void ensurePlayerCanAct(GameController controller) {
        if (controller.isGameOver()) {
            throw new InvalidMoveException("Game is already over.", "เกมจบลงแล้ว ไม่สามารถเดินต่อได้");
        }
        if (!controller.isPlayerTurn()) {
            throw new InvalidMoveException("It is not the player's turn.", "ยังไม่ถึงตาของผู้เล่น");
        }
    }

    static void validatePlacementGeometryAndTiles(List<PlacementInput> placements,
                                                  Board board, List<Tile> rack,
                                                  boolean wasEmptyBoard) {
        int rackSize = rack.size();
        if (placements.size() > rackSize) {
            throw new InvalidMoveException(
                    "Too many placements for current rack size (" + rackSize + ").",
                    "จำนวนเบี้ยที่วางเกินจำนวนเบี้ยในมือ (" + rackSize + " ตัว)"
            );
        }

        Set<Integer> usedRackIndices = new HashSet<>();
        Set<String> usedCoords = new HashSet<>();
        boolean sameRow = true;
        boolean sameCol = true;
        int firstRow = placements.get(0).row;
        int firstCol = placements.get(0).col;
        int minRow = Integer.MAX_VALUE, maxRow = Integer.MIN_VALUE;
        int minCol = Integer.MAX_VALUE, maxCol = Integer.MIN_VALUE;

        for (PlacementInput p : placements) {
            if (p == null) {
                throw new InvalidMoveException("Null placement entry.", "พบข้อมูลตำแหน่งวางเบี้ยว่างเปล่า");
            }
            if (p.row < 0 || p.row >= 15 || p.col < 0 || p.col >= 15) {
                throw new InvalidMoveException(
                        "Placement out of 15x15 board bounds: (" + p.row + "," + p.col + ").",
                        "ตำแหน่งวางเบี้ยออกนอกกระดาน 15x15: (" + p.row + "," + p.col + ")"
                );
            }
            if (p.rackIndex < 0 || p.rackIndex >= rackSize) {
                throw new InvalidMoveException(
                        "Invalid rackIndex: " + p.rackIndex,
                        "ตำแหน่งเบี้ยในมือไม่ถูกต้อง: " + p.rackIndex
                );
            }
            if (!usedRackIndices.add(p.rackIndex)) {
                throw new InvalidMoveException(
                        "Duplicate rackIndex used in move: " + p.rackIndex,
                        "ใช้เบี้ยตำแหน่งซ้ำในเทิร์นเดียว: " + p.rackIndex
                );
            }
            String coordKey = p.row + "," + p.col;
            if (!usedCoords.add(coordKey)) {
                throw new InvalidMoveException(
                        "Multiple tiles placed on the same square: (" + p.row + "," + p.col + ").",
                        "วางเบี้ยหลายตัวซ้อนกันในช่องเดียว: (" + p.row + "," + p.col + ")"
                );
            }
            if (!board.isEmpty(p.row, p.col)) {
                throw new InvalidMoveException(
                        "Target square is already occupied: (" + p.row + "," + p.col + ").",
                        "ช่อง (" + p.row + "," + p.col + ") มีเบี้ยวางอยู่แล้ว"
                );
            }

            // Validate required special tile assignment (BLANK, +/-, x/÷)
            resolveSpecialSymbol(rack.get(p.rackIndex), p.blankSymbol);

            if (p.row != firstRow) sameRow = false;
            if (p.col != firstCol) sameCol = false;
            if (p.row < minRow) minRow = p.row;
            if (p.row > maxRow) maxRow = p.row;
            if (p.col < minCol) minCol = p.col;
            if (p.col > maxCol) maxCol = p.col;
        }

        if (!sameRow && !sameCol) {
            throw new InvalidMoveException(
                    "All placed tiles must lie in a single row or a single column.",
                    "เบี้ยที่วางในเทิร์นเดียวกันต้องอยู่ในแถวเดียวกันหรือคอลัมน์เดียวกันเท่านั้น"
            );
        }

        // Verify contiguous span (no gaps between min and max along the line)
        if (sameRow) {
            for (int c = minCol; c <= maxCol; c++) {
                if (board.isEmpty(firstRow, c) && !usedCoords.contains(firstRow + "," + c)) {
                    throw new InvalidMoveException(
                            "Tiles must form a continuous line with no empty gaps.",
                            "เบี้ยที่วางต้องเรียงต่อกันโดยไม่มีช่องว่างคั่น"
                    );
                }
            }
        } else {
            for (int r = minRow; r <= maxRow; r++) {
                if (board.isEmpty(r, firstCol) && !usedCoords.contains(r + "," + firstCol)) {
                    throw new InvalidMoveException(
                            "Tiles must form a continuous line with no empty gaps.",
                            "เบี้ยที่วางต้องเรียงต่อกันโดยไม่มีช่องว่างคั่น"
                    );
                }
            }
        }

        // First move must cover START (7,7); subsequent moves must touch an existing tile
        if (wasEmptyBoard) {
            if (!usedCoords.contains("7,7")) {
                throw new InvalidMoveException(
                        "The opening equation must cover the center START square (7,7).",
                        "สมการเปิดเกมต้องวางทับช่องดาวกลางกระดาน (7,7)"
                );
            }
            if (placements.size() < 3) {
                throw new InvalidMoveException(
                        "The opening equation must contain at least 3 tiles.",
                        "สมการเปิดเกมต้องมีเบี้ยอย่างน้อย 3 ตัว"
                );
            }
        } else {
            boolean touchesExisting = false;
            int[][] dirs = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
            for (PlacementInput p : placements) {
                for (int[] d : dirs) {
                    int nr = p.row + d[0];
                    int nc = p.col + d[1];
                    if (nr >= 0 && nr < 15 && nc >= 0 && nc < 15 && !board.isEmpty(nr, nc)) {
                        touchesExisting = true;
                        break;
                    }
                }
                if (touchesExisting) break;
            }
            if (!touchesExisting) {
                throw new InvalidMoveException(
                        "Placed tiles must connect to at least one existing tile on the board.",
                        "เบี้ยที่วางต้องเชื่อมต่อกับเบี้ยที่มีอยู่แล้วบนกระดานอย่างน้อย 1 จุด"
                );
            }
        }
    }

    static String resolveSpecialSymbol(Tile tile, String rawSymbol) {
        String face = tile.getFaceValue();
        boolean isBlank = (tile.getType() == Tile.Type.BLANK || face == null || face.isEmpty());
        boolean isAddSub = "+/-".equals(face);
        boolean isMulDiv = "x/÷".equals(face) || "×/÷".equals(face);

        if (!isBlank && !isAddSub && !isMulDiv) {
            return null;
        }
        if (rawSymbol == null || rawSymbol.isBlank()) {
            String tileLabel = isBlank ? "BLANK" : face;
            throw new InvalidMoveException(
                    "Special tile '" + tileLabel + "' requires a blankSymbol value.",
                    "เบี้ยพิเศษ '" + tileLabel + "' จำเป็นต้องระบุค่าที่ต้องการใช้ (blankSymbol)"
            );
        }

        String normalized = rawSymbol.trim()
                .replace("×", "x")
                .replace("*", "x")
                .replace("/", "÷");

        if (isAddSub) {
            if (!"+".equals(normalized) && !"-".equals(normalized)) {
                throw new InvalidMoveException(
                        "Tile '+/-' must be assigned '+' or '-', got '" + rawSymbol + "'.",
                        "เบี้ย '+/-' ต้องเลือกเป็น '+' หรือ '-' เท่านั้น"
                );
            }
            return normalized;
        }
        if (isMulDiv) {
            if (!"x".equals(normalized) && !"÷".equals(normalized)) {
                throw new InvalidMoveException(
                        "Tile 'x/÷' must be assigned 'x' or '÷', got '" + rawSymbol + "'.",
                        "เบี้ย 'x/÷' ต้องเลือกเป็น 'x' หรือ '÷' เท่านั้น"
                );
            }
            return normalized;
        }
        if (!VALID_BLANK_SYMBOLS.contains(normalized)) {
            throw new InvalidMoveException(
                    "Invalid blankSymbol '" + rawSymbol + "'. Must be 0-20 or +, -, x, ÷, =.",
                    "ค่าเบี้ย BLANK ไม่ถูกต้อง ('" + rawSymbol + "') ต้องเป็น 0-20 หรือ +, -, x, ÷, ="
            );
        }
        return normalized;
    }

    private static void restoreRackOrder(List<Tile> rack, List<Tile> originalOrder) {
        if (rack.size() == originalOrder.size()) {
            rack.clear();
            rack.addAll(originalOrder);
        }
    }

    private static GameStateResponse buildStateResponse(GameSession session) {
        GameController gc = session.controller;
        BotProfile profile = gc.getBotProfile();
        Board board = gc.getBoard();

        BotInfoDto botInfo = new BotInfoDto(
                profile.name(),
                profile.getDisplayName(),
                profile.getBadge(),
                profile.getAccentHex()
        );

        // 15x15 Board Grid
        List<List<BoardCellDto>> grid = new ArrayList<>(15);
        for (int r = 0; r < 15; r++) {
            List<BoardCellDto> rowList = new ArrayList<>(15);
            for (int c = 0; c < 15; c++) {
                String mult = mapCellType(board.getCellType(r, c));
                Tile t = board.getTileAt(r, c);
                BoardTileDto tileDto = null;
                if (t != null) {
                    boolean isBlank = (t.getType() == Tile.Type.BLANK || t.getFaceValue() == null || t.getFaceValue().isEmpty());
                    String symbol = isBlank ? "BLANK" : t.getFaceValue();
                    tileDto = new BoardTileDto(
                            symbol,
                            t.getScore(),
                            isBlank,
                            t.getChosenValue(),
                            gc.isLastBotPlacement(r, c)
                    );
                }
                rowList.add(new BoardCellDto(r, c, mult, tileDto));
            }
            grid.add(rowList);
        }

        // Player Rack
        List<Tile> rawRack = gc.getPlayer().getRack();
        List<RackTileDto> rackDtos = new ArrayList<>(rawRack.size());
        for (int i = 0; i < rawRack.size(); i++) {
            Tile t = rawRack.get(i);
            boolean isBlank = (t.getType() == Tile.Type.BLANK || t.getFaceValue() == null || t.getFaceValue().isEmpty());
            rackDtos.add(new RackTileDto(i, isBlank ? "BLANK" : t.getFaceValue(), t.getScore(), isBlank));
        }

        // Scores & Penalty Breakdown
        int pScore = gc.getPlayer().getScore();
        int bScore = gc.getBot().getScore();
        FinalPenaltyBreakdownDto breakdown = null;
        if (gc.isGameOver()) {
            breakdown = new FinalPenaltyBreakdownDto(
                    gc.getPlayerPrePenaltyScore(),
                    gc.getPlayerPenaltyApplied(),
                    pScore,
                    gc.getPlayerRemainingRackText(),
                    gc.getBotPrePenaltyScore(),
                    gc.getBotPenaltyApplied(),
                    bScore,
                    gc.getBotRemainingRackText()
            );
        }
        ScoresDto scores = new ScoresDto(pScore, bScore, pScore - bScore, breakdown);

        // Win Chance History
        List<WinChancePointDto> historyDtos = new ArrayList<>();
        for (GameController.EvalPoint ep : gc.getEvalHistory()) {
            historyDtos.add(new WinChancePointDto(
                    ep.turn,
                    ep.playerWinProb,
                    ep.isPlayerMove,
                    ep.summary,
                    (ep.grade != null) ? ep.grade.label : null
            ));
        }

        // Last Coach Eval
        CoachEvalDto coachDto = null;
        MoveCoach.CoachReport rep = gc.getLastCoachReport();
        if (rep != null) {
            List<GhostTileDto> ghosts = new ArrayList<>(rep.bestMoveGhosts.size());
            for (MoveCoach.MoveGhost g : rep.bestMoveGhosts) {
                ghosts.add(new GhostTileDto(g.row, g.col, g.displayValue, g.isBlank));
            }
            coachDto = new CoachEvalDto(
                    rep.grade.label,
                    rep.grade.name(),
                    rep.grade.colorHex,
                    rep.winProbDeltaPct,
                    rep.playerWinProb,
                    rep.bestWinProb,
                    rep.playerSummary,
                    rep.bestSummary,
                    new ArrayList<>(rep.reasons),
                    ghosts
            );
        }

        // Bot Telemetry
        BotTelemetryDto telemetry = new BotTelemetryDto(
                gc.getLastBotPhase(),
                gc.getLastBotMode(),
                gc.getLastBotRollouts(),
                gc.getLastBotDepth(),
                Math.round(gc.getLastBotThinkMs() * 10.0) / 10.0,
                gc.getLastEngineTelemetry(),
                gc.getLastBotSummary()
        );

        // Player Stats
        GameController.PerformanceStats perf = gc.computePlayerPerformanceStats();
        PlayerStatsDto playerStats = new PlayerStatsDto(
                perf.turnsPlayed,
                perf.analyzedTurns,
                perf.bestMovesCount,
                perf.blundersCount,
                Math.round(perf.avgWinChanceLossPct * 100.0) / 100.0
        );

        return new GameStateResponse(
                session.gameId,
                botInfo,
                gc.isGameOver() ? "GAME_OVER" : "PLAYING",
                gc.isGameOver() ? gc.getGameOverReason() : null,
                gc.isPlayerTurn(),
                gc.isCoachEnabled(),
                gc.canSwap(),
                gc.getMaxSwappableTiles(),
                gc.getConsecutivePasses(),
                grid,
                rackDtos,
                gc.getRemainingTilesCount(),
                gc.getBot().getRack().size(),
                gc.getUnseenTileCounts(),
                scores,
                historyDtos,
                coachDto,
                telemetry,
                new ArrayList<>(gc.getMoveHistory()),
                playerStats
        );
    }

    static String mapCellType(CellType ct) {
        if (ct == null) return "NONE";
        switch (ct) {
            case TRIPLE_EQUATIONS: return "3E";
            case DOUBLE_EQUATIONS: return "2E";
            case TRIPLE_PIECE:     return "3P";
            case DOUBLE_PIECE:     return "2P";
            case START:            return "START";
            default:               return "NONE";
        }
    }

    private static BotProfile parseBotProfile(String raw) {
        if (raw == null || raw.isBlank()) return BotProfile.TAIPAN;
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (upper.startsWith("ABACUS")) return BotProfile.ABACUS;
        if (upper.startsWith("ORCA")) return BotProfile.ORCA;
        if (upper.startsWith("TAIPAN")) return BotProfile.TAIPAN;
        throw new InvalidMoveException(
                "Unknown botProfile: '" + raw + "'. Allowed: ABACUS, ORCA, TAIPAN.",
                "ไม่พบโปรไฟล์บอท '" + raw + "' (รองรับ: ABACUS, ORCA, TAIPAN)"
        );
    }

    private static GameController.FirstMover parseFirstMover(String raw) {
        if (raw == null || raw.isBlank()) return GameController.FirstMover.YOU;
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if ("PLAYER".equals(upper) || "YOU".equals(upper)) return GameController.FirstMover.YOU;
        if ("BOT".equals(upper)) return GameController.FirstMover.BOT;
        if ("RANDOM".equals(upper)) return GameController.FirstMover.RANDOM;
        throw new InvalidMoveException(
                "Unknown firstMover: '" + raw + "'. Allowed: PLAYER, BOT, RANDOM.",
                "ค่า firstMover ไม่ถูกต้อง: '" + raw + "' (รองรับ: PLAYER, BOT, RANDOM)"
        );
    }

    private static Set<String> buildValidBlankSymbols() {
        Set<String> set = new HashSet<>();
        for (int i = 0; i <= 20; i++) set.add(String.valueOf(i));
        set.add("+");
        set.add("-");
        set.add("x");
        set.add("÷");
        set.add("=");
        return Collections.unmodifiableSet(set);
    }
}
