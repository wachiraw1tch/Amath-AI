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

    // รอบแรกแนะนำเทส 100 เกมก่อน (ใช้เวลา ~20-40 วิ) ถ้าไฟล์สวยค่อยปรับเป็น 2000-3000 เกม
    private static final int TOTAL_GAMES = 100;
    private static final double BOT_EPSILON = 0.15;
    private static final long BOT_TIME_BUDGET_MS = 200;

    private static final int MIN_BAG_TO_SWAP = 5;
    private static final int MAX_CONSECUTIVE_PASSES = 6;
    private static final int MAX_TURNS_SAFETY = 120;

    private static final String OUTPUT_CSV = "data/selfplay_dataset.csv";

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
        int gameId;
        int turnNum;
        int isFirstPlayer; // 1 = เริ่มก่อน, 0 = เริ่มหลัง
        int tilesInBag;
        int myScore;
        int oppScore;
        int scoreDiff;

        int actionType; // 0 = PASS, 1 = SWAP, 2 = PLAY
        int rawScore;
        int tilesUsed;
        int isBingo;
        int usedBlanks;

        // Rack Leave (สภาพเบี้ยที่เหลือในมือหลังตัดสินใจ ก่อนจั่วใหม่)
        int leaveCount;
        int leaveBlanks;
        int leaveEq;
        int leaveAddSub;
        int leaveMulDiv;
        int leaveNums;
        int leaveHeavy;
        int leaveZeros;
        int leaveDups;
        int leaveScoreSum;

        // Board & Defense
        int occupiedCells;
        int open3eAdj;
        int open2eAdj;
        int exposed3e;
        int exposed2e;

        // Targets (เติมตอนจบเกม)
        int nextOppScore;
        int finalMyScore;
        int finalOppScore;
        int finalSpread;
        int futureSpread;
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

    private static class GameResult {
        final List<TurnRecord> records;
        final int p0Final;
        final int p1Final;
        final int endReason; // 0 = normal out, 1 = 6 passes, 2 = safety aborted

        GameResult(List<TurnRecord> records, int p0Final, int p1Final, int endReason) {
            this.records = records;
            this.p0Final = p0Final;
            this.p1Final = p1Final;
            this.endReason = endReason;
        }
    }

    public static void main(String[] args) throws Exception {
        int threads = Math.max(1, Runtime.getRuntime().availableProcessors() - 1);
        Path outPath = Paths.get(OUTPUT_CSV);
        if (outPath.getParent() != null) {
            Files.createDirectories(outPath.getParent());
        }

        System.out.printf("Starting Self-Play: %d games | Threads: %d | Epsilon: %.2f | Budget: %dms%n",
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

        Object writeLock = new Object();

        try (BufferedWriter writer = Files.newBufferedWriter(outPath)) {
            writer.write(CSV_HEADER);
            writer.newLine();

            List<Future<?>> futures = new ArrayList<>();
            for (int g = 1; g <= TOTAL_GAMES; g++) {
                final int gameId = g;
                futures.add(pool.submit(() -> {
                    GameResult res = simulateSingleGame(gameId);
                    if (res.endReason == 2 || res.records.isEmpty()) {
                        aborted.incrementAndGet();
                        return;
                    }

                    synchronized (writeLock) {
                        try {
                            for (TurnRecord tr : res.records) {
                                writer.write(tr.toCsvRow());
                                writer.newLine();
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
                    if (done % 20 == 0 || done == TOTAL_GAMES) {
                        double sec = (System.currentTimeMillis() - startMs) / 1000.0;
                        double avgScore = totalScoreSum.get() / (2.0 * done);
                        System.out.printf("[Progress %4d/%d] %.1fs (%.2f games/s) | Rows: %d | AvgScore: %.1f | P1/P2/Draw: %d/%d/%d%n",
                                done, TOTAL_GAMES, sec, done / Math.max(sec, 0.1),
                                totalRows.get(), avgScore, p0Wins.get(), p1Wins.get(), draws.get());
                    }
                }));
            }

            for (Future<?> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdown();
        }

        double totalSec = (System.currentTimeMillis() - startMs) / 1000.0;
        System.out.printf("%nDONE! Saved %d rows from %d games (aborted: %d) in %.1fs -> %s%n",
                totalRows.get(), completed.get(), aborted.get(), totalSec, outPath.toAbsolutePath());
    }

    private static GameResult simulateSingleGame(int gameId) {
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
        int turnIdx = 0; // 0 = P1, 1 = P2
        int turnNum = 0;
        int consecutivePasses = 0;
        int endReason = -1;

        while (turnNum < MAX_TURNS_SAFETY) {
            turnNum++;
            int cur = turnIdx;
            int opp = 1 - turnIdx;
            Player curPlayer = players[cur];
            Player oppPlayer = players[opp];

            int bagBefore = tilePool.getRemainingCount();
            List<PlacementRecord> placements = brains[cur].makeHeuristicMove(board, curPlayer.getRack(), bagBefore);

            TurnRecord tr = new TurnRecord();
            tr.gameId = gameId;
            tr.turnNum = turnNum;
            tr.isFirstPlayer = (cur == 0) ? 1 : 0;

            if (!placements.isEmpty()) {
                int turnScore = ScoreCalculator.calculateScore(placements, board);
                curPlayer.addScore(turnScore);
                consecutivePasses = 0;

                tr.actionType = 2; // PLAY
                tr.rawScore = turnScore;
                tr.tilesUsed = placements.size();
                tr.isBingo = (placements.size() == 8) ? 1 : 0;
                tr.usedBlanks = countBlanks(placements);

                // เก็บ Rack Leave ก่อนจั่วเบี้ยใหม่
                fillRackLeaveFeatures(tr, curPlayer.getRack());
                fillExposedFeatures(tr, board, placements);

                curPlayer.drawTiles(tilePool);
            } else if (bagBefore >= MIN_BAG_TO_SWAP) {
                List<Integer> toSwap = new ArrayList<>(brains[cur].chooseTilesToSwap(curPlayer.getRack()));
                int maxSwap = Math.min(toSwap.size(), bagBefore);
                if (toSwap.size() > maxSwap) {
                    toSwap = new ArrayList<>(toSwap.subList(0, maxSwap));
                }

                List<Tile> swappedOut = removeTilesByIndices(curPlayer.getRack(), toSwap);

                tr.actionType = 1; // SWAP
                tr.rawScore = 0;
                tr.tilesUsed = swappedOut.size();
                tr.isBingo = 0;
                tr.usedBlanks = 0;

                // เก็บ Rack Leave (เบี้ยที่เก็บไว้ก่อนจั่วชุดใหม่)
                fillRackLeaveFeatures(tr, curPlayer.getRack());

                for (int i = 0; i < swappedOut.size(); i++) {
                    Tile drawn = tilePool.drawTile();
                    if (drawn != null) curPlayer.getRack().add(drawn);
                }
                tilePool.returnTiles(swappedOut);
                consecutivePasses = 0;
            } else {
                consecutivePasses++;
                tr.actionType = 0; // PASS
                tr.rawScore = 0;
                tr.tilesUsed = 0;
                tr.isBingo = 0;
                tr.usedBlanks = 0;
                fillRackLeaveFeatures(tr, curPlayer.getRack());
            }

            tr.tilesInBag = tilePool.getRemainingCount();
            tr.myScore = curPlayer.getScore();
            tr.oppScore = oppPlayer.getScore();
            tr.scoreDiff = tr.myScore - tr.oppScore;
            fillBoardSummaryFeatures(tr, board);

            records.add(tr);

            // เช็กเงื่อนไขจบเกมตามกติกาจริง
            if (tilePool.isEmpty() && curPlayer.getRack().isEmpty()) {
                int oppPenalty = sumRackScore(oppPlayer.getRack()) * 2;
                oppPlayer.addScore(-oppPenalty);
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

        if (endReason == -1) {
            return new GameResult(Collections.emptyList(), 0, 0, 2);
        }

        int p0Final = players[0].getScore();
        int p1Final = players[1].getScore();

        // Backfill Target Labels ให้ทุกเทิร์นในเกม
        for (int i = 0; i < records.size(); i++) {
            TurnRecord tr = records.get(i);
            tr.nextOppScore = (i + 1 < records.size()) ? records.get(i + 1).rawScore : 0;

            boolean isP0 = (tr.isFirstPlayer == 1);
            tr.finalMyScore = isP0 ? p0Final : p1Final;
            tr.finalOppScore = isP0 ? p1Final : p0Final;
            tr.finalSpread = tr.finalMyScore - tr.finalOppScore;
            tr.futureSpread = tr.finalSpread - tr.scoreDiff;

            if (tr.finalSpread > 0) tr.finalWin = 1.0;
            else if (tr.finalSpread < 0) tr.finalWin = 0.0;
            else tr.finalWin = 0.5;
        }

        return new GameResult(records, p0Final, p1Final, endReason);
    }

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

            if (t.getType() == Tile.Type.BLANK || f.isEmpty()) {
                tr.leaveBlanks++;
            } else if (t.getType() == Tile.Type.EQUALS) {
                tr.leaveEq++;
            } else if (t.getType() == Tile.Type.OPERATOR) {
                if (f.equals("+") || f.equals("-") || f.equals("+/-")) tr.leaveAddSub++;
                else tr.leaveMulDiv++;
            } else {
                tr.leaveNums++;
                if (f.length() >= 2) tr.leaveHeavy++;
                if (f.equals("0")) tr.leaveZeros++;
            }
        }

        int dups = 0;
        for (int c : counts.values()) {
            if (c > 1) dups += (c - 1);
        }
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