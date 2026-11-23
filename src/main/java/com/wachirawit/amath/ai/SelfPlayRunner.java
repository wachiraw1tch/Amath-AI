package com.wachirawit.amath.ai;

import com.wachirawit.amath.engine.ScoreCalculator;
import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.CellType;
import com.wachirawit.amath.model.Player;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.model.TilePool;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public class SelfPlayRunner {


    private static final int TOTAL_GAMES = 5000;
    private static final double BOT_EPSILON = 0.15;
    private static final long BOT_TIME_BUDGET_MS = 200;

    private static final int MIN_BAG_TO_SWAP = 5;
    private static final int MAX_CONSECUTIVE_PASSES = 6;
    private static final int MAX_TURNS_SAFETY = 120;
    private static final int MAX_PUZZLES_PER_GAME = 2;

    private static final String OUTPUT_CSV = "data/selfplay_dataset.csv";
    private static final String OUTPUT_PUZZLES = "data/puzzles.jsonl";

    private static final String CSV_HEADER = String.join(",",
            "game_id", "turn_num", "is_first_player",
            "tiles_in_bag", "my_score", "opp_score", "score_diff",
            "action_type", "raw_score", "tiles_used", "is_bingo", "used_blanks",
            "leave_count", "leave_blanks", "leave_eq", "leave_add_sub", "leave_mul_div",
            "leave_nums", "leave_heavy", "leave_zeros", "leave_dups", "leave_score_sum",
            "occupied_cells", "open_3e_adj", "open_2e_adj", "exposed_3e", "exposed_2e",
            "next_opp_score", "final_my_score", "final_opp_score",
            "final_spread", "future_spread", "final_win"
    );

    private static class TurnRecord {
        int gameId, turnNum, isFirstPlayer;
        int tilesInBag, myScore, oppScore, scoreDiff;
        int actionType, rawScore, tilesUsed, isBingo, usedBlanks;
        int leaveCount, leaveBlanks, leaveEq, leaveAddSub, leaveMulDiv;
        int leaveNums, leaveHeavy, leaveZeros, leaveDups, leaveScoreSum;
        int occupiedCells, open3eAdj, open2eAdj, exposed3e, exposed2e;
        int nextOppScore, finalMyScore, finalOppScore, finalSpread, futureSpread;
        double finalWin;

        String toCsvRow() {
            return String.format(Locale.US,
                    "%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%.1f",
                    gameId, turnNum, isFirstPlayer,
                    tilesInBag, myScore, oppScore, scoreDiff,
                    actionType, rawScore, tilesUsed, isBingo, usedBlanks,
                    leaveCount, leaveBlanks, leaveEq, leaveAddSub, leaveMulDiv,
                    leaveNums, leaveHeavy, leaveZeros, leaveDups, leaveScoreSum,
                    occupiedCells, open3eAdj, open2eAdj, exposed3e, exposed2e,
                    nextOppScore, finalMyScore, finalOppScore,
                    finalSpread, futureSpread, finalWin
            );
        }
    }

    private static class BoardSnapshot {
        final List<HeuristicBot.PlacedTileInfo> tiles;
        BoardSnapshot(Board board) {
            this.tiles = new ArrayList<>();
            for (int r = 0; r < 15; r++) {
                for (int c = 0; c < 15; c++) {
                    Tile t = board.getTileAt(r, c);
                    if (t != null) {
                        tiles.add(new HeuristicBot.PlacedTileInfo(r, c, t.getFaceValue(), t.getEffectiveValue(), t.getScore()));
                    }
                }
            }
        }
    }

    private static class PuzzleEntry {
        final String category;
        final String jsonLine;
        PuzzleEntry(String category, String jsonLine) {
            this.category = category;
            this.jsonLine = jsonLine;
        }
    }

    private static class GameResult {
        final List<TurnRecord> records;
        final List<PuzzleEntry> puzzles;
        final int p0Final, p1Final, endReason;

        GameResult(List<TurnRecord> records, List<PuzzleEntry> puzzles, int p0Final, int p1Final, int endReason) {
            this.records = records;
            this.puzzles = puzzles;
            this.p0Final = p0Final;
            this.p1Final = p1Final;
            this.endReason = endReason;
        }
    }

    public static void main(String[] args) throws Exception {
        int threads = Math.max(1, Runtime.getRuntime().availableProcessors() - 1);
        Path csvPath = Paths.get(OUTPUT_CSV);
        Path puzzlePath = Paths.get(OUTPUT_PUZZLES);
        if (csvPath.getParent() != null) Files.createDirectories(csvPath.getParent());

        System.out.printf("Starting Self-Play + Puzzle Miner: %d games | Threads: %d | Epsilon: %.2f | Budget: %dms%n",
                TOTAL_GAMES, threads, BOT_EPSILON, BOT_TIME_BUDGET_MS);

        long startMs = System.currentTimeMillis();
        ExecutorService pool = Executors.newFixedThreadPool(threads);

        AtomicInteger completed = new AtomicInteger(0);
        AtomicInteger aborted = new AtomicInteger(0);
        AtomicInteger p0Wins = new AtomicInteger(0);
        AtomicInteger p1Wins = new AtomicInteger(0);
        AtomicInteger draws = new AtomicInteger(0);
        AtomicLong totalRows = new AtomicLong(0);
        AtomicLong totalScoreSum = new AtomicLong(0);

        AtomicInteger puzzleIdSeq = new AtomicInteger(0);
        ConcurrentHashMap<String, AtomicInteger> puzzleStats = new ConcurrentHashMap<>();

        Object writeLock = new Object();

        try (BufferedWriter csvWriter = Files.newBufferedWriter(csvPath);
             BufferedWriter puzzleWriter = Files.newBufferedWriter(puzzlePath)) {

            csvWriter.write(CSV_HEADER);
            csvWriter.newLine();

            List<Future<?>> futures = new ArrayList<>();
            for (int g = 1; g <= TOTAL_GAMES; g++) {
                final int gameId = g;
                futures.add(pool.submit(() -> {
                    GameResult res = simulateSingleGame(gameId, puzzleIdSeq);
                    if (res.endReason == 2 || res.records.isEmpty()) {
                        aborted.incrementAndGet();
                        return;
                    }

                    synchronized (writeLock) {
                        try {
                            for (TurnRecord tr : res.records) {
                                csvWriter.write(tr.toCsvRow());
                                csvWriter.newLine();
                            }
                            for (PuzzleEntry pz : res.puzzles) {
                                puzzleWriter.write(pz.jsonLine);
                                puzzleWriter.newLine();
                                puzzleStats.computeIfAbsent(pz.category, k -> new AtomicInteger()).incrementAndGet();
                            }
                        } catch (IOException e) {
                            throw new RuntimeException(e);
                        }
                    }

                    totalRows.addAndGet(res.records.size());
                    totalScoreSum.addAndGet(res.p0Final + res.p1Final);
                    if (res.p0Final > res.p1Final) p0Wins.incrementAndGet();
                    else if (res.p1Final > res.p0Final) p1Wins.incrementAndGet();
                    else draws.incrementAndGet();

                    int done = completed.incrementAndGet();
                    if (done % 250 == 0 || done == TOTAL_GAMES) {
                        double sec = (System.currentTimeMillis() - startMs) / 1000.0;
                        double avgScore = totalScoreSum.get() / (2.0 * done);
                        System.out.printf("[Progress %4d/%d] %.1fs (%.2f g/s) | Rows: %d | AvgScore: %.1f | P1/P2/D: %d/%d/%d | Puzzles: %d%n",
                                done, TOTAL_GAMES, sec, done / Math.max(sec, 0.1),
                                totalRows.get(), avgScore, p0Wins.get(), p1Wins.get(), draws.get(), puzzleIdSeq.get());
                    }
                }));
            }

            for (Future<?> f : futures) f.get();
        } finally {
            pool.shutdown();
        }

        double totalSec = (System.currentTimeMillis() - startMs) / 1000.0;
        System.out.printf("%nDONE! %d games (aborted: %d) in %.1fs%n", completed.get(), aborted.get(), totalSec);
        System.out.printf(" -> ML Dataset : %d rows -> %s%n", totalRows.get(), csvPath.toAbsolutePath());
        System.out.printf(" -> Puzzles    : %d puzzles %s -> %s%n", puzzleIdSeq.get(), puzzleStats, puzzlePath.toAbsolutePath());
    }

    private static GameResult simulateSingleGame(int gameId, AtomicInteger puzzleIdSeq) {
        Board board = new Board();
        TilePool tilePool = new TilePool();

        Player[] players = { new Player("Bot_P1"), new Player("Bot_P2") };
        HeuristicBot[] brains = {
                new HeuristicBot("Bot_P1", BOT_EPSILON, BOT_TIME_BUDGET_MS),
                new HeuristicBot("Bot_P2", BOT_EPSILON, BOT_TIME_BUDGET_MS)
        };

        players[0].drawTiles(tilePool);
        players[1].drawTiles(tilePool);

        List<TurnRecord> records = new ArrayList<>();
        List<PuzzleEntry> puzzles = new ArrayList<>();
        int turnIdx = 0, turnNum = 0, consecutivePasses = 0, endReason = -1;

        while (turnNum < MAX_TURNS_SAFETY) {
            turnNum++;
            int cur = turnIdx;
            int opp = 1 - turnIdx;
            Player curPlayer = players[cur];
            Player oppPlayer = players[opp];

            int bagBefore = tilePool.getRemainingCount();
            int myScoreBefore = curPlayer.getScore();
            int oppScoreBefore = oppPlayer.getScore();

            // Snapshot สภาพกระดานและเบี้ยก่อนบอทเดิน (สำหรับขุด Puzzle)
            BoardSnapshot boardSnap = (puzzles.size() < MAX_PUZZLES_PER_GAME) ? new BoardSnapshot(board) : null;
            List<String> rackBefore = new ArrayList<>(curPlayer.getRack().size());
            int blanksInRack = 0;
            for (Tile t : curPlayer.getRack()) {
                boolean isBlank = (t.getType() == Tile.Type.BLANK || t.getFaceValue().isEmpty());
                if (isBlank) blanksInRack++;
                rackBefore.add(isBlank ? "BLANK" : t.getFaceValue());
            }

            List<PlacementRecord> placements = brains[cur].makeHeuristicMove(board, curPlayer.getRack(), bagBefore);

            // คัดกรอง Puzzle จาก TurnAnalysis (เฉพาะตาที่บอทลงเบี้ยและกระดานไม่ว่างเปล่า)
            if (boardSnap != null && !boardSnap.tiles.isEmpty() && !placements.isEmpty()) {
                HeuristicBot.TurnAnalysis analysis = brains[cur].getLastTurnAnalysis();
                PuzzleEntry mined = tryMinePuzzle(analysis, boardSnap, rackBefore, blanksInRack,
                        gameId, turnNum, bagBefore, myScoreBefore, oppScoreBefore, puzzleIdSeq);
                if (mined != null) {
                    puzzles.add(mined);
                }
            }

            TurnRecord tr = new TurnRecord();
            tr.gameId = gameId;
            tr.turnNum = turnNum;
            tr.isFirstPlayer = (cur == 0) ? 1 : 0;

            if (!placements.isEmpty()) {
                int turnScore = ScoreCalculator.calculateScore(placements, board);
                curPlayer.addScore(turnScore);
                consecutivePasses = 0;

                tr.actionType = 2;
                tr.rawScore = turnScore;
                tr.tilesUsed = placements.size();
                tr.isBingo = (placements.size() == 8) ? 1 : 0;
                tr.usedBlanks = countBlanks(placements);

                fillRackLeaveFeatures(tr, curPlayer.getRack());
                fillExposedFeatures(tr, board, placements);
                curPlayer.drawTiles(tilePool);
            } else if (bagBefore >= MIN_BAG_TO_SWAP) {
                List<Integer> toSwap = new ArrayList<>(brains[cur].chooseTilesToSwap(curPlayer.getRack()));
                int maxSwap = Math.min(toSwap.size(), bagBefore);
                if (toSwap.size() > maxSwap) toSwap = new ArrayList<>(toSwap.subList(0, maxSwap));

                List<Tile> swappedOut = removeTilesByIndices(curPlayer.getRack(), toSwap);

                tr.actionType = 1;
                tr.tilesUsed = swappedOut.size();
                fillRackLeaveFeatures(tr, curPlayer.getRack());

                for (int i = 0; i < swappedOut.size(); i++) {
                    Tile drawn = tilePool.drawTile();
                    if (drawn != null) curPlayer.getRack().add(drawn);
                }
                tilePool.returnTiles(swappedOut);
                consecutivePasses = 0;
            } else {
                consecutivePasses++;
                tr.actionType = 0;
                fillRackLeaveFeatures(tr, curPlayer.getRack());
            }

            tr.tilesInBag = tilePool.getRemainingCount();
            tr.myScore = curPlayer.getScore();
            tr.oppScore = oppPlayer.getScore();
            tr.scoreDiff = tr.myScore - tr.oppScore;
            fillBoardSummaryFeatures(tr, board);
            records.add(tr);

            if (tilePool.isEmpty() && curPlayer.getRack().isEmpty()) {
                oppPlayer.addScore(-sumRackScore(oppPlayer.getRack()) * 2);
                endReason = 0;
                break;
            }
            if (consecutivePasses >= MAX_CONSECUTIVE_PASSES) {
                players[0].addScore(-sumRackScore(players[0].getRack()));
                players[1].addScore(-sumRackScore(players[1].getRack()));
                endReason = 1;
                break;
            }

            turnIdx = opp;
        }

        if (endReason == -1) return new GameResult(Collections.emptyList(), Collections.emptyList(), 0, 0, 2);

        int p0Final = players[0].getScore();
        int p1Final = players[1].getScore();

        for (int i = 0; i < records.size(); i++) {
            TurnRecord tr = records.get(i);
            tr.nextOppScore = (i + 1 < records.size()) ? records.get(i + 1).rawScore : 0;
            boolean isP0 = (tr.isFirstPlayer == 1);
            tr.finalMyScore = isP0 ? p0Final : p1Final;
            tr.finalOppScore = isP0 ? p1Final : p0Final;
            tr.finalSpread = tr.finalMyScore - tr.finalOppScore;
            tr.futureSpread = tr.finalSpread - tr.scoreDiff;
            tr.finalWin = (tr.finalSpread > 0) ? 1.0 : (tr.finalSpread < 0 ? 0.0 : 0.5);
        }

        return new GameResult(records, puzzles, p0Final, p1Final, endReason);
    }

    // =========================================================================
    // AUTO PUZZLE MINER (คัดกระดานเด็ดลง puzzles.jsonl)
    // =========================================================================
    private static PuzzleEntry tryMinePuzzle(HeuristicBot.TurnAnalysis an, BoardSnapshot boardSnap,
                                             List<String> rackBefore, int blanksInRack,
                                             int gameId, int turnNum, int bagBefore,
                                             int myScoreBefore, int oppScoreBefore,
                                             AtomicInteger puzzleIdSeq) {
        if (an == null || an.secondBestEquity == Double.NEGATIVE_INFINITY) return null;

        double gap = an.bestEquity - an.secondBestEquity;
        String category = null;

        // 1. เคสถือ Blank 2 ตัวขึ้นไป (หายาก เก็บไว้ศึกษาและทำโจทย์)
        if (blanksInRack >= 2 && gap >= 15.0) {
            category = "DOUBLE_BLANK";
        }
        // 2. เคสกับดัก (Anti-Trap): ท่าแต้มดิบสูงสุดดูหลอกตา แต่ Equity โดนทิ้งขาด (เช่น เปิด 3E หรือพังมือ)
        else if (an.highestRawScore >= an.bestRawScore + 8 && (an.bestEquity - an.highestRawEquity) >= 18.0) {
            category = "ANTI_TRAP";
        }
        // 3. เคสบิงโกซ่อน (Hidden Bingo): ลง 8 ตัวและทิ้งห่างอันดับ 2 ชัดเจน
        else if (an.bestTilesUsed == 8 && gap >= 22.0) {
            category = "HIDDEN_BINGO";
        }
        // 4. เคสท่าคมไม่บิงโก (Tactical Best): ท่าเชื่อมสะพาน/ทับตัวคูณที่ทิ้งขาด >= 28 แต้ม
        else if (an.bestRawScore >= 50 && gap >= 28.0) {
            category = "TACTICAL_BEST";
        }

        if (category == null) return null;

        int pzNum = puzzleIdSeq.incrementAndGet();
        String pzId = String.format("PZ-%05d", pzNum);

        StringBuilder sb = new StringBuilder(512);
        sb.append("{");
        sb.append("\"puzzle_id\":\"").append(pzId).append("\",");
        sb.append("\"category\":\"").append(category).append("\",");
        sb.append("\"source_game\":").append(gameId).append(",");
        sb.append("\"turn_num\":").append(turnNum).append(",");
        sb.append("\"tiles_in_bag\":").append(bagBefore).append(",");
        sb.append("\"my_score\":").append(myScoreBefore).append(",");
        sb.append("\"opp_score\":").append(oppScoreBefore).append(",");

        // Rack
        sb.append("\"rack\":[");
        for (int i = 0; i < rackBefore.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append("\"").append(escJson(rackBefore.get(i))).append("\"");
        }
        sb.append("],");

        // Board tiles before move
        sb.append("\"board_tiles\":[");
        for (int i = 0; i < boardSnap.tiles.size(); i++) {
            if (i > 0) sb.append(",");
            appendTileJson(sb, boardSnap.tiles.get(i));
        }
        sb.append("],");

        // Solution (Best Move)
        sb.append("\"solution\":{");
        sb.append("\"preview\":\"").append(escJson(an.bestPreview)).append("\",");
        sb.append("\"raw_score\":").append(an.bestRawScore).append(",");
        sb.append("\"equity\":").append(String.format(Locale.US, "%.2f", an.bestEquity)).append(",");
        sb.append("\"tiles_used\":").append(an.bestTilesUsed).append(",");
        sb.append("\"placements\":[");
        for (int i = 0; i < an.bestPlacements.size(); i++) {
            if (i > 0) sb.append(",");
            appendTileJson(sb, an.bestPlacements.get(i));
        }
        sb.append("]},");

        sb.append("\"second_best_equity\":").append(String.format(Locale.US, "%.2f", an.secondBestEquity)).append(",");
        sb.append("\"second_best_preview\":\"").append(escJson(an.secondBestPreview)).append("\",");
        sb.append("\"equity_gap\":").append(String.format(Locale.US, "%.2f", gap)).append(",");
        sb.append("\"highest_raw_score\":").append(an.highestRawScore).append(",");
        sb.append("\"highest_raw_equity\":").append(String.format(Locale.US, "%.2f", an.highestRawEquity)).append(",");
        sb.append("\"highest_raw_preview\":\"").append(escJson(an.highestRawPreview)).append("\"");
        sb.append("}");

        return new PuzzleEntry(category, sb.toString());
    }

    private static void appendTileJson(StringBuilder sb, HeuristicBot.PlacedTileInfo t) {
        sb.append("{\"r\":").append(t.row)
          .append(",\"c\":").append(t.col)
          .append(",\"face\":\"").append(escJson(t.face.isEmpty() ? "BLANK" : t.face))
          .append("\",\"val\":\"").append(escJson(t.val))
          .append("\",\"score\":").append(t.score).append("}");
    }

    private static String escJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    // =========================================================================
    // HELPERS
    // =========================================================================
    private static List<Tile> removeTilesByIndices(List<Tile> rack, List<Integer> indices) {
        Set<Integer> unique = new HashSet<>(indices);
        List<Integer> sorted = new ArrayList<>(unique);
        sorted.sort(Collections.reverseOrder());
        List<Tile> removed = new ArrayList<>();
        for (int idx : sorted) {
            if (idx >= 0 && idx < rack.size()) {
                Tile t = rack.remove(idx);
                t.setChosenValue(null);
                removed.add(t);
            }
        }
        return removed;
    }

    private static int countBlanks(List<PlacementRecord> placements) {
        int c = 0;
        for (PlacementRecord p : placements) {
            if (p.tile.getType() == Tile.Type.BLANK || p.tile.getFaceValue().isEmpty()) c++;
        }
        return c;
    }

    private static int sumRackScore(List<Tile> rack) {
        int sum = 0;
        for (Tile t : rack) sum += t.getScore();
        return sum;
    }

    private static void fillRackLeaveFeatures(TurnRecord tr, List<Tile> rack) {
        Map<String, Integer> counts = new HashMap<>();
        tr.leaveCount = rack.size();
        for (Tile t : rack) {
            String f = t.getFaceValue();
            tr.leaveScoreSum += t.getScore();
            counts.merge(f, 1, Integer::sum);

            if (t.getType() == Tile.Type.BLANK || f.isEmpty()) tr.leaveBlanks++;
            else if (t.getType() == Tile.Type.EQUALS) tr.leaveEq++;
            else if (t.getType() == Tile.Type.OPERATOR) {
                if (f.equals("+") || f.equals("-") || f.equals("+/-")) tr.leaveAddSub++;
                else tr.leaveMulDiv++;
            } else {
                tr.leaveNums++;
                if (f.length() >= 2) tr.leaveHeavy++;
                if (f.equals("0")) tr.leaveZeros++;
            }
        }
        int dups = 0;
        for (int c : counts.values()) if (c > 1) dups += (c - 1);
        tr.leaveDups = dups;
    }

    private static void fillBoardSummaryFeatures(TurnRecord tr, Board board) {
        int occupied = 0, open3e = 0, open2e = 0;
        int[][] dirs = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
        for (int r = 0; r < 15; r++) {
            for (int c = 0; c < 15; c++) {
                if (!board.isEmpty(r, c)) {
                    occupied++;
                } else {
                    CellType ct = board.getCellType(r, c);
                    if (ct != CellType.TRIPLE_EQUATIONS && ct != CellType.DOUBLE_EQUATIONS) continue;
                    boolean adj = false;
                    for (int[] d : dirs) {
                        int nr = r + d[0], nc = c + d[1];
                        if (nr >= 0 && nr < 15 && nc >= 0 && nc < 15 && !board.isEmpty(nr, nc)) {
                            adj = true;
                            break;
                        }
                    }
                    if (adj) {
                        if (ct == CellType.TRIPLE_EQUATIONS) open3e++;
                        else open2e++;
                    }
                }
            }
        }
        tr.occupiedCells = occupied;
        tr.open3eAdj = open3e;
        tr.open2eAdj = open2e;
    }

    private static void fillExposedFeatures(TurnRecord tr, Board board, List<PlacementRecord> placements) {
        Set<Integer> seen = new HashSet<>();
        int[][] dirs = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
        int exp3e = 0, exp2e = 0;
        for (PlacementRecord p : placements) {
            for (int[] d : dirs) {
                int nr = p.row + d[0], nc = p.col + d[1];
                if (nr < 0 || nr >= 15 || nc < 0 || nc >= 15 || !board.isEmpty(nr, nc)) continue;
                if (!seen.add(nr * 15 + nc)) continue;
                CellType ct = board.getCellType(nr, nc);
                if (ct == CellType.TRIPLE_EQUATIONS) exp3e++;
                else if (ct == CellType.DOUBLE_EQUATIONS) exp2e++;
            }
        }
        tr.exposed3e = exp3e;
        tr.exposed2e = exp2e;
    }
}