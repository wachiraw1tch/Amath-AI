package com.wachirawit.amath.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wachirawit.amath.ai.FeatureExtractor;
import com.wachirawit.amath.ai.MoveCandidate;
import com.wachirawit.amath.ai.WinProbEvaluator;
import com.wachirawit.amath.api.ApiDtos.*;
import com.wachirawit.amath.engine.EquationValidator;
import com.wachirawit.amath.engine.ScoreCalculator;
import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.CellType;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;

/**
 * Loads A-Math puzzles from data/puzzles.jsonl and serves playable puzzle snapshots,
 * 2-level hints, and strict A-Math attempt grading without mutating shared puzzle data.
 */
public class PuzzleService {

    public static final Path DEFAULT_PUZZLE_FILE = Paths.get("data", "puzzles.jsonl");
    public static final String VIRTUAL_CATEGORY_HARD_BINGO = "HARD_BINGO";
    public static final int HARD_BINGO_THRESHOLD = 5;

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Map<String, Integer> STANDARD_BAG_COUNTS = buildStandardBagCounts();

    public static class PuzzleNotFoundException extends RuntimeException {
        public final String messageTh;

        public PuzzleNotFoundException(String messageEn, String messageTh) {
            super(messageEn);
            this.messageTh = messageTh;
        }
    }

    // Internal JSONL schema bindings
    @JsonIgnoreProperties(ignoreUnknown = true)
    private static class RawPlacement {
        public int r;
        public int c;
        public String face;
        public String val;
        public int score;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private static class RawSolution {
        public String preview;
        public int raw_score;
        public double equity;
        public int tiles_used;
        public List<RawPlacement> placements;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private static class RawPuzzle {
        public String puzzle_id;
        public String category;
        public int source_game;
        public int turn_num;
        public int tiles_in_bag;
        public int my_score;
        public int opp_score;
        public List<String> rack;
        public List<RawPlacement> board_tiles;
        public RawSolution solution;
        public double second_best_equity;
        public String second_best_preview;
        public double equity_gap;
        public int highest_raw_score;
        public double highest_raw_equity;
        public String highest_raw_preview;
    }

    private static class HardBingoEval {
        final boolean isHardBingo;
        final int score;
        final List<String> hardTags;

        HardBingoEval(boolean isHardBingo, int score, List<String> hardTags) {
            this.isHardBingo = isHardBingo;
            this.score = score;
            this.hardTags = hardTags;
        }
    }

    private static class PuzzleEntry {
        final RawPuzzle raw;
        final boolean isHardBingo;
        final List<String> hardTags;
        final String difficulty;
        final String objectiveTagline;
        final String objectiveText;
        final PuzzleSummaryDto summaryDto;

        PuzzleEntry(RawPuzzle raw) {
            this.raw = raw;
            HardBingoEval hb = evaluateHardBingo(raw);
            this.isHardBingo = hb.isHardBingo;
            this.hardTags = hb.hardTags;
            this.difficulty = hb.isHardBingo
                    ? (hb.score >= 6 ? "Master" : "Hard")
                    : deriveDifficulty(raw);
            this.objectiveTagline = categoryTagline(raw.category);
            this.objectiveText = categoryObjectiveText(raw.category);
            this.summaryDto = new PuzzleSummaryDto(
                    raw.puzzle_id,
                    raw.category,
                    this.isHardBingo,
                    raw.source_game,
                    raw.turn_num,
                    raw.tiles_in_bag,
                    this.difficulty,
                    this.objectiveTagline,
                    raw.my_score,
                    raw.opp_score
            );
        }
    }

    private final Map<String, PuzzleEntry> puzzlesById = new LinkedHashMap<>();
    private final List<PuzzleSummaryDto> allSummaries = new ArrayList<>();
    private int hardBingoCount = 0;
    private final WinProbEvaluator winProbEvaluator;

    public PuzzleService() {
        this(resolveDefaultPuzzlePath());
    }

    public PuzzleService(Path puzzleFile) {
        this.winProbEvaluator = WinProbEvaluator.loadDefault();
        loadPuzzles(puzzleFile);
    }

    private static Path resolveDefaultPuzzlePath() {
        if (Files.exists(DEFAULT_PUZZLE_FILE)) {
            return DEFAULT_PUZZLE_FILE;
        }
        Path parentFallback = Paths.get("..", "data", "puzzles.jsonl");
        if (Files.exists(parentFallback)) {
            return parentFallback;
        }
        return DEFAULT_PUZZLE_FILE;
    }

    private void loadPuzzles(Path puzzleFile) {
        if (puzzleFile == null || !Files.exists(puzzleFile)) {
            System.err.println("[PuzzleService] Warning: puzzle file not found at " + puzzleFile);
            return;
        }

        int loaded = 0;
        int skipped = 0;
        try (BufferedReader br = Files.newBufferedReader(puzzleFile, StandardCharsets.UTF_8)) {
            String line;
            while ((line = br.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) continue;
                try {
                    RawPuzzle raw = MAPPER.readValue(trimmed, RawPuzzle.class);
                    if (raw.puzzle_id == null || raw.puzzle_id.isBlank()
                            || raw.rack == null || raw.solution == null || raw.solution.placements == null) {
                        skipped++;
                        continue;
                    }
                    if (!puzzlesById.containsKey(raw.puzzle_id)) {
                        PuzzleEntry entry = new PuzzleEntry(raw);
                        puzzlesById.put(raw.puzzle_id, entry);
                        allSummaries.add(entry.summaryDto);
                        if (entry.isHardBingo) {
                            hardBingoCount++;
                        }
                        loaded++;
                    }
                } catch (Exception parseEx) {
                    skipped++;
                }
            }
        } catch (IOException e) {
            System.err.println("[PuzzleService] Failed reading puzzle dataset: " + e.getMessage());
        }
        System.out.println("[PuzzleService] Loaded " + loaded + " puzzles from " + puzzleFile
                + " (HARD_BINGO curated: " + hardBingoCount + ")"
                + (skipped > 0 ? " (skipped " + skipped + " malformed lines)" : ""));
    }

    public int getPuzzleCount() {
        return allSummaries.size();
    }

    public int getHardBingoCount() {
        return hardBingoCount;
    }

    public Map<String, Integer> getCategoryCounts() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("ALL", allSummaries.size());
        counts.put("HIDDEN_BINGO", 0);
        counts.put(VIRTUAL_CATEGORY_HARD_BINGO, hardBingoCount);
        counts.put("TACTICAL_BEST", 0);
        counts.put("DOUBLE_BLANK", 0);
        counts.put("ANTI_TRAP", 0);
        for (PuzzleSummaryDto s : allSummaries) {
            counts.merge(s.category, 1, Integer::sum);
        }
        return counts;
    }

    public List<PuzzleSummaryDto> listPuzzles(String categoryFilter, String searchQuery, Integer offset, Integer limit) {
        String catNorm = (categoryFilter != null && !categoryFilter.isBlank()
                && !"ALL".equalsIgnoreCase(categoryFilter.trim()))
                ? categoryFilter.trim().toUpperCase(Locale.ROOT)
                : null;
        String qNorm = (searchQuery != null && !searchQuery.isBlank())
                ? searchQuery.trim().toUpperCase(Locale.ROOT)
                : null;

        List<PuzzleSummaryDto> source;
        if (catNorm == null && qNorm == null) {
            source = allSummaries;
        } else {
            source = new ArrayList<>();
            for (PuzzleSummaryDto s : allSummaries) {
                if (catNorm != null) {
                    if (VIRTUAL_CATEGORY_HARD_BINGO.equals(catNorm)) {
                        if (!s.isHardBingo) continue;
                    } else if (!catNorm.equals(s.category)) {
                        continue;
                    }
                }
                if (qNorm != null && !s.puzzleId.toUpperCase(Locale.ROOT).contains(qNorm)) continue;
                source.add(s);
            }
        }

        int start = (offset != null && offset > 0) ? Math.min(offset, source.size()) : 0;
        int end = (limit != null && limit > 0) ? Math.min(start + limit, source.size()) : source.size();
        if (start == 0 && end == source.size()) {
            return Collections.unmodifiableList(source);
        }
        return new ArrayList<>(source.subList(start, end));
    }

    public PuzzleDetailResponse getPuzzle(String puzzleId) {
        PuzzleEntry entry = requirePuzzle(puzzleId);
        RawPuzzle p = entry.raw;

        Board board = reconstructBoard(p);
        List<Tile> rack = reconstructRack(p);

        // 15x15 board grid matching GameStateResponse format
        List<List<BoardCellDto>> grid = new ArrayList<>(15);
        for (int r = 0; r < 15; r++) {
            List<BoardCellDto> rowList = new ArrayList<>(15);
            for (int c = 0; c < 15; c++) {
                String mult = GameSessionManager.mapCellType(board.getCellType(r, c));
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
                            false
                    );
                }
                rowList.add(new BoardCellDto(r, c, mult, tileDto));
            }
            grid.add(rowList);
        }

        // Player rack with stable indices
        List<RackTileDto> rackDtos = new ArrayList<>(rack.size());
        for (int i = 0; i < rack.size(); i++) {
            Tile t = rack.get(i);
            boolean isBlank = (t.getType() == Tile.Type.BLANK || t.getFaceValue() == null || t.getFaceValue().isEmpty());
            rackDtos.add(new RackTileDto(i, isBlank ? "BLANK" : t.getFaceValue(), t.getScore(), isBlank));
        }

        Map<String, Integer> unseenCounts = computeUnseenCounts(p);
        int totalUnseen = 0;
        for (int cnt : unseenCounts.values()) totalUnseen += cnt;
        int oppRackCount = Math.max(0, Math.min(8, totalUnseen - p.tiles_in_bag));

        ScoresDto scores = new ScoresDto(p.my_score, p.opp_score, p.my_score - p.opp_score, null);

        return new PuzzleDetailResponse(
                p.puzzle_id,
                p.category,
                entry.isHardBingo,
                p.source_game,
                p.turn_num,
                p.tiles_in_bag,
                oppRackCount,
                entry.difficulty,
                entry.objectiveTagline,
                entry.objectiveText,
                grid,
                rackDtos,
                scores,
                unseenCounts
        );
    }

    public PuzzleHintResponse getHint(String puzzleId, PuzzleHintRequest req) {
        PuzzleEntry entry = requirePuzzle(puzzleId);
        RawPuzzle p = entry.raw;

        int level = (req == null || req.level == null) ? 1 : req.level;
        if (level != 1 && level != 2) {
            throw new IllegalArgumentException("Hint level must be 1 or 2, got " + level);
        }

        List<RawPlacement> solPlacements = p.solution.placements;
        boolean isHorizontal = isHorizontalPlacements(solPlacements);
        String direction = isHorizontal ? "Horizontal (Across)" : "Vertical (Down)";
        String anchorLine = isHorizontal
                ? ("Row " + solPlacements.get(0).r)
                : ("Column " + solPlacements.get(0).c);
        int tilesUsed = p.solution.tiles_used;

        Board baseBoard = reconstructBoard(p);
        List<String> multipliersHit = detectMultipliersHit(baseBoard, solPlacements);

        if (level == 1) {
            StringBuilder hint = new StringBuilder();
            if ("ANTI_TRAP".equals(p.category)) {
                hint.append("Avoid the tempting ")
                        .append(p.highest_raw_score)
                        .append("-pt greedy play! Look for a controlled ")
                        .append(tilesUsed).append("-tile ")
                        .append(direction.toLowerCase(Locale.ROOT))
                        .append(" move along ").append(anchorLine).append(".");
            } else {
                hint.append("Look ").append(direction.toLowerCase(Locale.ROOT))
                        .append(" along ").append(anchorLine)
                        .append(" using ").append(tilesUsed)
                        .append(tilesUsed == 8 ? " tiles (all 8 — BINGO!)" : " tiles");
                if (!multipliersHit.isEmpty()) {
                    hint.append(", targeting ").append(String.join(" & ", multipliersHit));
                }
                hint.append(".");
            }

            return new PuzzleHintResponse(
                    p.puzzle_id,
                    1,
                    hint.toString(),
                    direction,
                    anchorLine,
                    tilesUsed,
                    null,
                    null,
                    null,
                    null
            );
        }

        // Level 2: Full solution reveal
        Board solBoard = reconstructBoard(p);
        List<PlacementRecord> solRecs = applySolutionToBoard(solBoard, solPlacements);
        String cleanSolutionEq = extractMainEquationSummary(solBoard, solRecs, p.solution.preview);
        List<GhostTileDto> ghosts = buildSolutionGhosts(solPlacements);

        String revealText = String.format("Solution: %s (+%d pts, %d tiles on %s)",
                cleanSolutionEq, p.solution.raw_score, tilesUsed, anchorLine);

        return new PuzzleHintResponse(
                p.puzzle_id,
                2,
                revealText,
                direction,
                anchorLine,
                tilesUsed,
                cleanSolutionEq,
                p.solution.raw_score,
                ghosts,
                entry.isHardBingo ? entry.hardTags : null
        );
    }

    public PuzzleAttemptResponse evaluateAttempt(String puzzleId, PlayMoveRequest req) {
        PuzzleEntry entry = requirePuzzle(puzzleId);
        RawPuzzle p = entry.raw;

        if (req == null || req.placements == null || req.placements.isEmpty()) {
            throw new GameSessionManager.InvalidMoveException(
                    "At least one tile placement is required.",
                    "กรุณาวางเบี้ยอย่างน้อย 1 ตัวบนกระดาน"
            );
        }

        Board board = reconstructBoard(p);
        List<Tile> rack = reconstructRack(p);
        boolean wasEmptyBoard = board.isEmpty();

        // Strict geometry & special-tile symbol checks matching live gameplay
        GameSessionManager.validatePlacementGeometryAndTiles(req.placements, board, rack, wasEmptyBoard);

        // Apply placements onto fresh board copy & track leave rack
        Set<Integer> usedRackSet = new HashSet<>();
        List<PlacementRecord> playerPlacements = new ArrayList<>(req.placements.size());
        for (PlacementInput pi : req.placements) {
            usedRackSet.add(pi.rackIndex);
            Tile tile = rack.get(pi.rackIndex);
            String chosen = GameSessionManager.resolveSpecialSymbol(tile, pi.blankSymbol);
            if (chosen != null) {
                tile.setChosenValue(chosen);
            }
            board.placeTile(pi.row, pi.col, tile);
            playerPlacements.add(new PlacementRecord(pi.row, pi.col, tile));
        }

        if (!EquationValidator.isValid(board)) {
            throw new GameSessionManager.InvalidMoveException(
                    "Invalid equation or illegal A-Math tile sequence. Check math equality and connecting lines.",
                    "สมการไม่ถูกต้องหรือรูปแบบการวางเบี้ยผิดกติกา A-Math กรุณาตรวจสอบเครื่องหมายและเส้นสมการที่ตัดกัน"
            );
        }

        int playerScore = ScoreCalculator.calculateScore(playerPlacements, board);
        int tilesUsed = playerPlacements.size();
        String playerEquation = extractMainEquationSummary(board, playerPlacements, "");

        List<Tile> playerLeave = new ArrayList<>();
        for (int i = 0; i < rack.size(); i++) {
            if (!usedRackSet.contains(i)) {
                playerLeave.add(rack.get(i));
            }
        }

        // Reconstruct reference solution on a separate board for exact comparison & WinProb scoring
        Board solBoard = reconstructBoard(p);
        List<PlacementRecord> solPlacements = applySolutionToBoard(solBoard, p.solution.placements);
        List<Tile> solLeave = buildSolutionLeaveRack(p);
        String solEquation = extractMainEquationSummary(solBoard, solPlacements, p.solution.preview);
        int solScore = p.solution.raw_score;
        int scoreDelta = playerScore - solScore;

        boolean exactMatch = isExactPlacementMatch(playerPlacements, p.solution.placements);

        boolean mlLoaded = (winProbEvaluator != null);
        double playerWinProb = 0.5;
        double solWinProb = 0.5;
        if (mlLoaded) {
            boolean actorIsFirst = (p.turn_num % 2 == 1);
            double[] pFeats = FeatureExtractor.buildFeatures(
                    actorIsFirst, p.turn_num, p.tiles_in_bag,
                    (p.my_score + playerScore) - p.opp_score,
                    MoveCandidate.ACTION_PLAY, playerScore, tilesUsed,
                    playerPlacements, playerLeave, board
            );
            double[] sFeats = FeatureExtractor.buildFeatures(
                    actorIsFirst, p.turn_num, p.tiles_in_bag,
                    (p.my_score + solScore) - p.opp_score,
                    MoveCandidate.ACTION_PLAY, solScore, p.solution.tiles_used,
                    solPlacements, solLeave, solBoard
            );
            playerWinProb = winProbEvaluator.predictWinProb(pFeats);
            solWinProb = winProbEvaluator.predictWinProb(sFeats);
        }

        int[] playerExposed = FeatureExtractor.countExposedMultipliers(board, playerPlacements);
        int[] solExposed = FeatureExtractor.countExposedMultipliers(solBoard, solPlacements);
        int playerUsedBlanks = FeatureExtractor.countUsedBlanks(playerPlacements);
        int solUsedBlanks = FeatureExtractor.countUsedBlanks(solPlacements);

        String verdict;
        String feedback;

        if ("ANTI_TRAP".equals(p.category)) {
            boolean isTrap = !exactMatch && (
                    (playerScore > solScore && (
                            (mlLoaded && playerWinProb < solWinProb - 0.015)
                                    || playerExposed[0] > solExposed[0]
                                    || playerUsedBlanks > solUsedBlanks
                                    || matchesPreview(playerEquation, p.highest_raw_preview)
                    ))
                            || (p.highest_raw_score > solScore
                            && playerScore >= p.highest_raw_score - 3
                            && (!mlLoaded || playerWinProb < solWinProb - 0.01))
            );

            boolean isSolvedAntiTrap = exactMatch
                    || (!isTrap && mlLoaded
                    && playerWinProb >= solWinProb - 0.012
                    && playerExposed[0] <= solExposed[0]
                    && playerUsedBlanks <= solUsedBlanks
                    && playerScore >= solScore - 4)
                    || (!isTrap && !mlLoaded
                    && playerScore >= solScore - 2
                    && playerScore <= solScore + 4
                    && playerExposed[0] <= solExposed[0]
                    && playerUsedBlanks <= solUsedBlanks);

            if (isSolvedAntiTrap) {
                verdict = "SOLVED";
                feedback = exactMatch
                        ? String.format("Trap dodged! %s (+%d pts) avoids the greedy %d-pt trap and keeps winning control.",
                        playerEquation, playerScore, p.highest_raw_score)
                        : String.format("Solved! %s (+%d pts) matches the winning anti-trap line without surrendering equity.",
                        playerEquation, playerScore);
            } else if (isTrap) {
                verdict = "TRAP";
                if (playerExposed[0] > solExposed[0] || playerExposed[1] > solExposed[1]) {
                    feedback = String.format("Trap! %s scores +%d pts, but opens dangerous 3E/2E multiplier counter-play. Look for a safer line!",
                            playerEquation, playerScore);
                } else if (playerUsedBlanks > solUsedBlanks) {
                    feedback = String.format("Trap! %s scores +%d pts, but burns precious BLANK tile(s) for poor equity. Save your blanks and try again!",
                            playerEquation, playerScore);
                } else {
                    feedback = String.format("Trap! %s (+%d pts) looks tempting, but wrecks your rack balance/equity. Look for a cleaner, sounder move!",
                            playerEquation, playerScore);
                }
            } else if (mlLoaded && playerWinProb >= solWinProb - 0.045) {
                verdict = "CLOSE";
                feedback = String.format("Safe idea (%s, +%d pts), and you avoided the trap — an even stronger controlled line exists!",
                        playerEquation, playerScore);
            } else {
                verdict = "WRONG";
                feedback = String.format("Legal move (%s, +%d pts), but it falls short of the winning positional line. Try again or use a hint!",
                        playerEquation, playerScore);
            }
        } else if ("HIDDEN_BINGO".equals(p.category)) {
            boolean isSolvedBingo = exactMatch
                    || (tilesUsed == 8 && (
                    playerScore >= Math.floor(solScore * 0.98)
                            || (mlLoaded && playerWinProb >= solWinProb - 0.01)
            ));

            if (isSolvedBingo) {
                verdict = "SOLVED";
                feedback = String.format("BINGO! %s scores +%d pts using all 8 tiles (+40 bonus)!",
                        playerEquation, playerScore);
            } else if (tilesUsed == 8) {
                verdict = "CLOSE";
                feedback = String.format("Nice 8-tile BINGO (%s, +%d pts), but an even higher-scoring Bingo beats it by %d pts!",
                        playerEquation, playerScore, Math.max(1, solScore - playerScore));
            } else if (playerScore >= Math.floor(solScore * 0.65)) {
                verdict = "CLOSE";
                feedback = String.format("Strong play (%s, +%d pts using %d/8 tiles), but a hidden 8-tile BINGO (+40 bonus) is on the board!",
                        playerEquation, playerScore, tilesUsed);
            } else {
                verdict = "WRONG";
                feedback = String.format("Legal move (%s, +%d pts), but you missed the hidden 8-tile BINGO. Try using all 8 tiles!",
                        playerEquation, playerScore);
            }
        } else {
            // TACTICAL_BEST and DOUBLE_BLANK
            boolean isSolvedTactical = exactMatch
                    || (playerScore >= Math.floor(solScore * 0.98)
                    && (!mlLoaded || playerWinProb >= solWinProb - 0.015))
                    || (mlLoaded && playerWinProb >= solWinProb - 0.006
                    && playerScore >= Math.floor(solScore * 0.90));

            if (isSolvedTactical) {
                verdict = "SOLVED";
                feedback = exactMatch
                        ? String.format("Brilliant! %s (+%d pts) nails the exact best engine line.",
                        playerEquation, playerScore)
                        : String.format("Solved! %s (+%d pts) matches top-engine value on this position.",
                        playerEquation, playerScore);
            } else if (playerScore >= Math.floor(solScore * 0.72)
                    || (mlLoaded && playerWinProb >= solWinProb - 0.04)) {
                verdict = "CLOSE";
                feedback = String.format("Close! %s scores +%d pts, trailing the best tactical play by %d pts. Look for a bigger multiplier or longer line!",
                        playerEquation, playerScore, Math.max(1, solScore - playerScore));
            } else {
                verdict = "WRONG";
                feedback = String.format("Legal move (%s, +%d pts), but you left %d pts on the table. Scan the 3E/2E lanes and extensions!",
                        playerEquation, playerScore, Math.max(1, solScore - playerScore));
            }
        }

        boolean solved = "SOLVED".equals(verdict);
        return new PuzzleAttemptResponse(
                p.puzzle_id,
                verdict,
                solved,
                playerEquation,
                playerScore,
                tilesUsed,
                scoreDelta,
                feedback,
                solved ? solEquation : null,
                solved ? solScore : null,
                solved ? buildSolutionGhosts(p.solution.placements) : null,
                (solved && entry.isHardBingo) ? entry.hardTags : null
        );
    }

    private PuzzleEntry requirePuzzle(String puzzleId) {
        if (puzzleId == null || puzzleId.isBlank()) {
            throw new PuzzleNotFoundException("Puzzle ID is required.", "กรุณาระบุรหัสพัซเซิล");
        }
        PuzzleEntry entry = puzzlesById.get(puzzleId.trim());
        if (entry == null) {
            throw new PuzzleNotFoundException("Puzzle not found: " + puzzleId, "ไม่พบพัซเซิล: " + puzzleId);
        }
        return entry;
    }

    private static Board reconstructBoard(RawPuzzle p) {
        Board board = new Board();
        if (p.board_tiles != null) {
            for (RawPlacement bt : p.board_tiles) {
                Tile t = createTile(bt.face, bt.val);
                board.placeTile(bt.r, bt.c, t);
            }
        }
        return board;
    }

    private static List<Tile> reconstructRack(RawPuzzle p) {
        List<Tile> rack = new ArrayList<>();
        if (p.rack != null) {
            for (String face : p.rack) {
                rack.add(createTile(face, null));
            }
        }
        return rack;
    }

    private static List<PlacementRecord> applySolutionToBoard(Board board, List<RawPlacement> solPlacements) {
        List<PlacementRecord> recs = new ArrayList<>(solPlacements.size());
        for (RawPlacement sp : solPlacements) {
            Tile t = createTile(sp.face, sp.val);
            board.placeTile(sp.r, sp.c, t);
            recs.add(new PlacementRecord(sp.r, sp.c, t));
        }
        return recs;
    }

    private static List<Tile> buildSolutionLeaveRack(RawPuzzle p) {
        List<String> remaining = new ArrayList<>(p.rack);
        for (RawPlacement sp : p.solution.placements) {
            remaining.remove(sp.face);
        }
        List<Tile> leave = new ArrayList<>(remaining.size());
        for (String face : remaining) {
            leave.add(createTile(face, null));
        }
        return leave;
    }

    private static List<GhostTileDto> buildSolutionGhosts(List<RawPlacement> solPlacements) {
        List<GhostTileDto> ghosts = new ArrayList<>(solPlacements.size());
        for (RawPlacement sp : solPlacements) {
            boolean isSpecial = "BLANK".equals(sp.face) || "+/-".equals(sp.face) || "x/÷".equals(sp.face);
            String sym = (sp.val != null && !sp.val.isBlank()) ? sp.val : sp.face;
            ghosts.add(new GhostTileDto(sp.r, sp.c, sym, isSpecial));
        }
        return ghosts;
    }

    private static boolean isExactPlacementMatch(List<PlacementRecord> playerPlacements,
                                                 List<RawPlacement> solPlacements) {
        if (playerPlacements.size() != solPlacements.size()) return false;
        Map<String, String> playerMap = new HashMap<>();
        for (PlacementRecord pr : playerPlacements) {
            playerMap.put(pr.row + "," + pr.col, normalizeVal(pr.tile.getEffectiveValue()));
        }
        for (RawPlacement sp : solPlacements) {
            String key = sp.r + "," + sp.c;
            String expected = normalizeVal(sp.val != null ? sp.val : sp.face);
            if (!expected.equals(playerMap.get(key))) {
                return false;
            }
        }
        return true;
    }

    private static String normalizeVal(String s) {
        if (s == null) return "";
        return s.trim().replace("×", "x").replace("*", "x").replace("/", "÷");
    }

    private static boolean matchesPreview(String equation, String preview) {
        if (equation == null || preview == null || preview.isBlank()) return false;
        String cleanEq = normalizeVal(equation);
        String cleanPrev = normalizeVal(preview)
                .replace("EXT:", "")
                .replace("OPT:", "")
                .replace("[BOARD]", "");
        return !cleanPrev.isEmpty() && (cleanEq.equals(cleanPrev) || cleanEq.contains(cleanPrev));
    }

    private static boolean isHorizontalPlacements(List<RawPlacement> placements) {
        if (placements == null || placements.size() <= 1) return true;
        int r0 = placements.get(0).r;
        for (int i = 1; i < placements.size(); i++) {
            if (placements.get(i).r != r0) return false;
        }
        return true;
    }

    private static List<String> detectMultipliersHit(Board baseBoard, List<RawPlacement> placements) {
        Set<String> mults = new LinkedHashSet<>();
        for (RawPlacement sp : placements) {
            CellType ct = baseBoard.getCellType(sp.r, sp.c);
            if (ct == CellType.TRIPLE_EQUATIONS) mults.add("3E");
            else if (ct == CellType.DOUBLE_EQUATIONS) mults.add("2E");
            else if (ct == CellType.TRIPLE_PIECE) mults.add("3P");
            else if (ct == CellType.DOUBLE_PIECE) mults.add("2P");
        }
        return new ArrayList<>(mults);
    }

    private static String extractMainEquationSummary(Board boardAfter, List<PlacementRecord> placements, String fallback) {
        if (placements == null || placements.isEmpty()) {
            return (fallback != null) ? fallback : "";
        }

        boolean sameRow = true;
        int r0 = placements.get(0).row;
        int c0 = placements.get(0).col;
        for (int i = 1; i < placements.size(); i++) {
            if (placements.get(i).row != r0) {
                sameRow = false;
                break;
            }
        }

        String primary = sameRow
                ? readLine(boardAfter, r0, c0, true)
                : readLine(boardAfter, r0, c0, false);

        if (primary.length() <= 1) {
            String alt = sameRow
                    ? readLine(boardAfter, r0, c0, false)
                    : readLine(boardAfter, r0, c0, true);
            if (alt.length() > primary.length()) {
                primary = alt;
            }
        }

        if (primary.isEmpty()) {
            return (fallback != null) ? fallback.replace("x", "×") : "";
        }
        return primary.replace("x", "×");
    }

    private static String readLine(Board board, int row, int col, boolean horizontal) {
        if (horizontal) {
            int start = col;
            while (start > 0 && !board.isEmpty(row, start - 1)) start--;
            int end = col;
            while (end < 14 && !board.isEmpty(row, end + 1)) end++;
            StringBuilder sb = new StringBuilder();
            for (int c = start; c <= end; c++) {
                Tile t = board.getTileAt(row, c);
                if (t != null) sb.append(t.getEffectiveValue());
            }
            return sb.toString();
        } else {
            int start = row;
            while (start > 0 && !board.isEmpty(start - 1, col)) start--;
            int end = row;
            while (end < 14 && !board.isEmpty(end + 1, col)) end++;
            StringBuilder sb = new StringBuilder();
            for (int r = start; r <= end; r++) {
                Tile t = board.getTileAt(r, col);
                if (t != null) sb.append(t.getEffectiveValue());
            }
            return sb.toString();
        }
    }

    private static Map<String, Integer> computeUnseenCounts(RawPuzzle p) {
        Map<String, Integer> counts = new LinkedHashMap<>(STANDARD_BAG_COUNTS);
        if (p.board_tiles != null) {
            for (RawPlacement bt : p.board_tiles) {
                String k = normalizeTileKey(bt.face);
                counts.computeIfPresent(k, (key, v) -> Math.max(0, v - 1));
            }
        }
        if (p.rack != null) {
            for (String face : p.rack) {
                String k = normalizeTileKey(face);
                counts.computeIfPresent(k, (key, v) -> Math.max(0, v - 1));
            }
        }
        return counts;
    }

    private static String normalizeTileKey(String face) {
        if (face == null || face.isEmpty() || "BLANK".equalsIgnoreCase(face)) return "BLANK";
        if ("×/÷".equals(face)) return "x/÷";
        if ("×".equals(face)) return "x";
        return face;
    }

    static Tile createTile(String face, String chosenVal) {
        String key = normalizeTileKey(face);
        Tile tile;
        if ("BLANK".equals(key)) {
            tile = new Tile(Tile.Type.BLANK, "", 0);
        } else if ("=".equals(key)) {
            tile = new Tile(Tile.Type.EQUALS, "=", 1);
        } else if ("+".equals(key) || "-".equals(key) || "x".equals(key) || "÷".equals(key)) {
            tile = new Tile(Tile.Type.OPERATOR, key, 2);
        } else if ("+/-".equals(key) || "x/÷".equals(key)) {
            tile = new Tile(Tile.Type.OPERATOR, key, 1);
        } else {
            tile = new Tile(Tile.Type.NUMBER, key, standardScoreForNumber(key));
        }

        boolean isSpecial = (tile.getType() == Tile.Type.BLANK || "+/-".equals(key) || "x/÷".equals(key));
        if (isSpecial && chosenVal != null && !chosenVal.isBlank()) {
            tile.setChosenValue(normalizeVal(chosenVal));
        }
        return tile;
    }

    private static int standardScoreForNumber(String num) {
        switch (num) {
            case "0": case "1": case "2": case "3": return 1;
            case "4": case "5": case "6": case "7": case "8": case "9": return 2;
            case "10": case "12": return 3;
            case "11": case "14": case "15": case "16": case "18": return 4;
            case "20": return 5;
            case "13": case "17": return 6;
            case "19": return 7;
            default: return 1;
        }
    }

    private static HardBingoEval evaluateHardBingo(RawPuzzle p) {
        if (p == null || !"HIDDEN_BINGO".equals(p.category)
                || p.rack == null || p.solution == null
                || p.solution.placements == null || p.solution.placements.isEmpty()) {
            return new HardBingoEval(false, 0, Collections.emptyList());
        }

        int blanksInRack = 0;
        int twoDigitsInRack = 0;
        for (String face : p.rack) {
            if (face == null || face.isEmpty() || "BLANK".equalsIgnoreCase(face)) {
                blanksInRack++;
            } else if (face.length() == 2 && Character.isDigit(face.charAt(0)) && Character.isDigit(face.charAt(1))) {
                twoDigitsInRack++;
            }
        }
        // Mandatory rule: HARD_BINGO requires 0 BLANK tiles in rack
        if (blanksInRack > 0) {
            return new HardBingoEval(false, 0, Collections.emptyList());
        }

        String[][] grid = new String[15][15];
        boolean[][] orig = new boolean[15][15];
        if (p.board_tiles != null) {
            for (RawPlacement bt : p.board_tiles) {
                if (bt.r >= 0 && bt.r < 15 && bt.c >= 0 && bt.c < 15) {
                    grid[bt.r][bt.c] = (bt.val != null && !bt.val.isBlank()) ? bt.val : bt.face;
                    orig[bt.r][bt.c] = true;
                }
            }
        }

        List<RawPlacement> pls = p.solution.placements;
        boolean isHoriz = isHorizontalPlacements(pls);
        int minR = 14, maxR = 0, minC = 14, maxC = 0;
        for (RawPlacement sp : pls) {
            if (sp.r >= 0 && sp.r < 15 && sp.c >= 0 && sp.c < 15) {
                grid[sp.r][sp.c] = (sp.val != null && !sp.val.isBlank()) ? sp.val : sp.face;
                if (sp.r < minR) minR = sp.r;
                if (sp.r > maxR) maxR = sp.r;
                if (sp.c < minC) minC = sp.c;
                if (sp.c > maxC) maxC = sp.c;
            }
        }

        List<String> mainLine = new ArrayList<>();
        int existingInMain = 0;
        if (isHoriz) {
            int r = pls.get(0).r;
            int s = minC;
            while (s > 0 && grid[r][s - 1] != null) s--;
            int e = maxC;
            while (e < 14 && grid[r][e + 1] != null) e++;
            for (int c = s; c <= e; c++) {
                if (grid[r][c] != null) {
                    mainLine.add(grid[r][c]);
                    if (orig[r][c]) existingInMain++;
                }
            }
        } else {
            int c = pls.get(0).c;
            int s = minR;
            while (s > 0 && grid[s - 1][c] != null) s--;
            int e = maxR;
            while (e < 14 && grid[e + 1][c] != null) e++;
            for (int r = s; r <= e; r++) {
                if (grid[r][c] != null) {
                    mainLine.add(grid[r][c]);
                    if (orig[r][c]) existingInMain++;
                }
            }
        }

        int crossCount = 0;
        for (RawPlacement sp : pls) {
            if (isHoriz) {
                boolean hasUp = sp.r > 0 && grid[sp.r - 1][sp.c] != null;
                boolean hasDn = sp.r < 14 && grid[sp.r + 1][sp.c] != null;
                if (hasUp || hasDn) crossCount++;
            } else {
                boolean hasL = sp.c > 0 && grid[sp.r][sp.c - 1] != null;
                boolean hasR = sp.c < 14 && grid[sp.r][sp.c + 1] != null;
                if (hasL || hasR) crossCount++;
            }
        }

        int eqCount = 0;
        boolean hasDiv = false;
        boolean hasZeroCancel = false;
        for (int i = 0; i < mainLine.size(); i++) {
            String tok = normalizeVal(mainLine.get(i));
            if ("=".equals(tok)) eqCount++;
            if ("÷".equals(tok)) hasDiv = true;
            if ("0".equals(tok)) {
                boolean prevDigit = (i > 0) && isNumericToken(mainLine.get(i - 1));
                boolean nextDigit = (i + 1 < mainLine.size()) && isNumericToken(mainLine.get(i + 1));
                if (!prevDigit && !nextDigit) {
                    boolean prevMul = (i > 0) && "x".equals(normalizeVal(mainLine.get(i - 1)));
                    boolean nextMul = (i + 1 < mainLine.size()) && "x".equals(normalizeVal(mainLine.get(i + 1)));
                    if (prevMul || nextMul) {
                        hasZeroCancel = true;
                    }
                }
            }
        }

        int score = 2; // No Blank (+2)
        List<String> tags = new ArrayList<>();
        tags.add("No Blank");

        if (existingInMain >= 2 || crossCount >= 1) {
            score += 2;
            tags.add(crossCount >= 1 ? "Cross-Equation" : "Multi-Anchor");
        }
        if (eqCount >= 2) {
            score += 1;
            tags.add("Double =");
        }
        if (hasDiv) {
            score += 1;
            tags.add("Division");
        } else if (hasZeroCancel) {
            score += 1;
            tags.add("Zero-Cancel");
        }
        if (twoDigitsInRack >= 2) {
            score += 1;
            tags.add("Heavy Tiles");
        }
        if (mainLine.size() >= 10 || p.equity_gap >= 50.0) {
            score += 1;
            tags.add(mainLine.size() >= 10 ? "Long Line" : "Sharp Margin");
        }

        boolean isHard = (score >= HARD_BINGO_THRESHOLD);
        return new HardBingoEval(isHard, score, isHard ? Collections.unmodifiableList(tags) : Collections.emptyList());
    }

    private static boolean isNumericToken(String tok) {
        if (tok == null || tok.isEmpty()) return false;
        for (int i = 0; i < tok.length(); i++) {
            if (!Character.isDigit(tok.charAt(i))) return false;
        }
        return true;
    }

    private static String deriveDifficulty(RawPuzzle p) {
        String cat = (p.category != null) ? p.category : "";
        int used = (p.solution != null) ? p.solution.tiles_used : 0;
        boolean usesBlank = false;
        if (p.solution != null && p.solution.placements != null) {
            for (RawPlacement rp : p.solution.placements) {
                if ("BLANK".equals(rp.face)) {
                    usesBlank = true;
                    break;
                }
            }
        }
        switch (cat) {
            case "DOUBLE_BLANK":
                return (used >= 8 || p.equity_gap >= 50.0) ? "Master" : "Hard";
            case "HIDDEN_BINGO":
                return (usesBlank || p.equity_gap >= 55.0) ? "Master" : "Hard";
            case "ANTI_TRAP":
                return (p.equity_gap < 15.0) ? "Hard" : "Medium";
            case "TACTICAL_BEST":
            default:
                if (used <= 4) return "Easy";
                if (used <= 6) return "Medium";
                return "Hard";
        }
    }

    private static String categoryTagline(String category) {
        if (category == null) return "Find the strongest A-Math play";
        switch (category) {
            case "HIDDEN_BINGO":  return "Find the hidden 8-tile Bingo (+40 bonus)";
            case "TACTICAL_BEST": return "Spot the highest-value tactical line";
            case "DOUBLE_BLANK":  return "Unleash double blanks for a massive play";
            case "ANTI_TRAP":     return "Avoid the greedy trap — find the sound win";
            default:              return "Find the strongest A-Math play";
        }
    }

    private static String categoryObjectiveText(String category) {
        if (category == null) return "Find the highest-value valid A-Math equation on the board.";
        switch (category) {
            case "HIDDEN_BINGO":
                return "Use all 8 tiles from your rack in a single valid equation to claim the +40 Bingo bonus and maximize your score.";
            case "TACTICAL_BEST":
                return "Find the strongest high-impact equation on this board. Scan open 3E/2E multiplier lanes and extensions carefully.";
            case "DOUBLE_BLANK":
                return "You hold two BLANK tiles — combine their full flexibility to construct the winning high-scoring equation.";
            case "ANTI_TRAP":
                return "Careful! The highest raw-score move here is a trap that surrenders dangerous multipliers or weakens your leave. Find the sound, winning play instead.";
            default:
                return "Find the highest-value valid A-Math equation on the board.";
        }
    }

    private static Map<String, Integer> buildStandardBagCounts() {
        Map<String, Integer> m = new LinkedHashMap<>();
        m.put("0", 5);  m.put("1", 6);  m.put("2", 6);  m.put("3", 5);  m.put("4", 5);
        m.put("5", 4);  m.put("6", 4);  m.put("7", 4);  m.put("8", 4);  m.put("9", 4);
        m.put("10", 2); m.put("11", 1); m.put("12", 2); m.put("13", 1); m.put("14", 1);
        m.put("15", 1); m.put("16", 1); m.put("17", 1); m.put("18", 1); m.put("19", 1);
        m.put("20", 1);
        m.put("+", 4);  m.put("-", 4);  m.put("x", 4);  m.put("÷", 4);
        m.put("+/-", 5); m.put("x/÷", 4);
        m.put("=", 11);
        m.put("BLANK", 4);
        return Collections.unmodifiableMap(m);
    }
}
