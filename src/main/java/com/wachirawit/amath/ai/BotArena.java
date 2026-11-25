package com.wachirawit.amath.ai;

import com.wachirawit.amath.engine.ScoreCalculator;
import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Player;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.model.TilePool;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public class BotArena {

    private static final int NUM_SEEDS = 150;          // 150 คู่ = 300 เกม (ใช้เวลา ~15-20 วินาที)
    private static final long BASE_SEED = 20261124L;
    private static final long TIME_BUDGET_MS = 200;    // ปิด epsilon = 0.0 ทั้งคู่เพื่อวัดฝีมือล้วนๆ
    private static final int MIN_BAG_TO_SWAP = 5;
    private static final int MAX_CONSECUTIVE_PASSES = 6;
    private static final int MAX_TURNS_SAFETY = 120;

    private static class MatchResult {
        final int p0Score, p1Score;
        final int p0Bingos, p1Bingos;
        final int p0Swaps, p1Swaps;
        final boolean aborted;

        MatchResult(int p0Score, int p1Score, int p0Bingos, int p1Bingos, int p0Swaps, int p1Swaps, boolean aborted) {
            this.p0Score = p0Score;
            this.p1Score = p1Score;
            this.p0Bingos = p0Bingos;
            this.p1Bingos = p1Bingos;
            this.p0Swaps = p0Swaps;
            this.p1Swaps = p1Swaps;
            this.aborted = aborted;
        }
    }

    private static class PairSummary {
        final double avgV2MinusV1; // ผลต่างเฉลี่ยต่อเกมใน seed นี้ (V2 - V1)
        final int v2Wins, v1Wins, draws;
        final int v2ScoreSum, v1ScoreSum;
        final int v2Bingos, v1Bingos, v2Swaps, v1Swaps;
        final boolean valid;

        PairSummary(double avgV2MinusV1, int v2Wins, int v1Wins, int draws,
                    int v2ScoreSum, int v1ScoreSum,
                    int v2Bingos, int v1Bingos, int v2Swaps, int v1Swaps, boolean valid) {
            this.avgV2MinusV1 = avgV2MinusV1;
            this.v2Wins = v2Wins;
            this.v1Wins = v1Wins;
            this.draws = draws;
            this.v2ScoreSum = v2ScoreSum;
            this.v1ScoreSum = v1ScoreSum;
            this.v2Bingos = v2Bingos;
            this.v1Bingos = v1Bingos;
            this.v2Swaps = v2Swaps;
            this.v1Swaps = v1Swaps;
            this.valid = valid;
        }
    }

    public static void main(String[] args) throws Exception {
        int threads = Math.max(1, Runtime.getRuntime().availableProcessors() - 1);
        System.out.printf("=== BOT ARENA (Paired-Seed A/B Test): V2 (TreeSHAP) vs V1 (Baseline) ===%n");
        System.out.printf("Pairs: %d (%d games) | Threads: %d | Budget: %dms | Epsilon: 0.00%n%n",
                NUM_SEEDS, NUM_SEEDS * 2, threads, TIME_BUDGET_MS);

        long startMs = System.currentTimeMillis();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger donePairs = new AtomicInteger(0);

        List<Future<PairSummary>> futures = new ArrayList<>();
        for (int i = 0; i < NUM_SEEDS; i++) {
            final long seed = BASE_SEED + i * 7919L;
            futures.add(pool.submit(() -> {
                // เกม A: V1 เริ่มก่อน (P0), V2 เริ่มหลัง (P1)
                MatchResult gA = playMatch(seed, false, true);
                // เกม B: V2 เริ่มก่อน (P0), V1 เริ่มหลัง (P1) — ใช้ถุงเบี้ย Seed เดียวกันเป๊ะ!
                MatchResult gB = playMatch(seed, true, false);

                int done = donePairs.incrementAndGet();
                if (done % 25 == 0 || done == NUM_SEEDS) {
                    System.out.printf("[Progress %3d/%d pairs (%d games)] %.1fs%n",
                            done, NUM_SEEDS, done * 2, (System.currentTimeMillis() - startMs) / 1000.0);
                }

                if (gA.aborted || gB.aborted) {
                    return new PairSummary(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false);
                }

                int v2Wins = 0, v1Wins = 0, draws = 0;
                // ผลเกม A (V1=P0, V2=P1)
                if (gA.p1Score > gA.p0Score) v2Wins++;
                else if (gA.p0Score > gA.p1Score) v1Wins++;
                else draws++;
                // ผลเกม B (V2=P0, V1=P1)
                if (gB.p0Score > gB.p1Score) v2Wins++;
                else if (gB.p1Score > gB.p0Score) v1Wins++;
                else draws++;

                int v2ScoreSum = gA.p1Score + gB.p0Score;
                int v1ScoreSum = gA.p0Score + gB.p1Score;
                double avgSpread = (v2ScoreSum - v1ScoreSum) / 2.0;

                return new PairSummary(
                        avgSpread, v2Wins, v1Wins, draws,
                        v2ScoreSum, v1ScoreSum,
                        gA.p1Bingos + gB.p0Bingos, gA.p0Bingos + gB.p1Bingos,
                        gA.p1Swaps + gB.p0Swaps, gA.p0Swaps + gB.p1Swaps,
                        true
                );
            }));
        }

        List<Double> pairSpreads = new ArrayList<>();
        int totalV2Wins = 0, totalV1Wins = 0, totalDraws = 0;
        int pairV2Wins = 0, pairV1Wins = 0, pairTies = 0;
        long totalV2Score = 0, totalV1Score = 0;
        int totalV2Bingos = 0, totalV1Bingos = 0;
        int totalV2Swaps = 0, totalV1Swaps = 0;

        for (Future<PairSummary> f : futures) {
            PairSummary ps = f.get();
            if (!ps.valid) continue;
            pairSpreads.add(ps.avgV2MinusV1);
            totalV2Wins += ps.v2Wins;
            totalV1Wins += ps.v1Wins;
            totalDraws += ps.draws;
            if (ps.avgV2MinusV1 > 0) pairV2Wins++;
            else if (ps.avgV2MinusV1 < 0) pairV1Wins++;
            else pairTies++;

            totalV2Score += ps.v2ScoreSum;
            totalV1Score += ps.v1ScoreSum;
            totalV2Bingos += ps.v2Bingos;
            totalV1Bingos += ps.v1Bingos;
            totalV2Swaps += ps.v2Swaps;
            totalV1Swaps += ps.v1Swaps;
        }
        pool.shutdown();

        int validPairs = pairSpreads.size();
        int totalGames = validPairs * 2;
        double winRateV2 = (totalV2Wins + 0.5 * totalDraws) * 100.0 / totalGames;

        // คำนวณ Mean Spread และ Paired t-statistic (วัดความน่าเชื่อถือทางสถิติ)
        double meanSpread = 0.0;
        for (double d : pairSpreads) meanSpread += d;
        meanSpread /= validPairs;

        double varSum = 0.0;
        for (double d : pairSpreads) varSum += (d - meanSpread) * (d - meanSpread);
        double sd = Math.sqrt(varSum / Math.max(1, validPairs - 1));
        double se = sd / Math.sqrt(validPairs);
        double tStat = (se > 0) ? (meanSpread / se) : 0.0;

        System.out.printf("%n================ ARENA SUMMARY (%d games / %d valid pairs) ================%n",
                totalGames, validPairs);
        System.out.printf("Game Results  : V2 Wins = %d | V1 Wins = %d | Draws = %d  -> V2 Win Rate = %.2f%%%n",
                totalV2Wins, totalV1Wins, totalDraws, winRateV2);
        System.out.printf("Paired Seeds  : V2 Ahead = %d | V1 Ahead = %d | Tied = %d%n",
                pairV2Wins, pairV1Wins, pairTies);
        System.out.printf("Avg Score     : V2 = %.2f  vs  V1 = %.2f%n",
                totalV2Score / (double) totalGames, totalV1Score / (double) totalGames);
        System.out.printf("Avg Spread    : %+.2f pts/game  (SE = %.2f, Paired t-stat = %+.2f)%n",
                meanSpread, se, tStat);
        System.out.printf("Bingos / Game : V2 = %.2f  vs  V1 = %.2f%n",
                totalV2Bingos / (double) totalGames, totalV1Bingos / (double) totalGames);
        System.out.printf("Swaps  / Game : V2 = %.2f  vs  V1 = %.2f%n",
                totalV2Swaps / (double) totalGames, totalV1Swaps / (double) totalGames);

        if (tStat >= 1.96) {
            System.out.println("VERDICT       : V2 ชนะ V1 อย่างมีนัยสำคัญทางสถิติ (p < 0.05) -> อัปเกรดได้เลย!");
        } else if (tStat <= -1.96) {
            System.out.println("VERDICT       : V2 แพ้ V1 อย่างมีนัยสำคัญ (p < 0.05) -> ต้องเช็กจุดที่จูนเกินพอดี!");
        } else {
            System.out.println("VERDICT       : ผลต่างยังไม่ชัดเจนพอ (|t| < 1.96) -> ลองเพิ่ม NUM_SEEDS หรือจูนทีละตัวแปร");
        }
    }

    private static MatchResult playMatch(long seed, boolean p0IsV2, boolean p1IsV2) {
        Board board = new Board();
        TilePool tilePool = new TilePool(seed);
        Player[] players = { new Player("P0"), new Player("P1") };
        HeuristicBot[] brains = {
                new HeuristicBot("P0", 0.0, TIME_BUDGET_MS, p0IsV2),
                new HeuristicBot("P1", 0.0, TIME_BUDGET_MS, p1IsV2)
        };

        players[0].drawTiles(tilePool);
        players[1].drawTiles(tilePool);

        int[] bingos = {0, 0};
        int[] swaps = {0, 0};
        int turnIdx = 0, turnNum = 0, consecutivePasses = 0;
        boolean ended = false;

        while (turnNum < MAX_TURNS_SAFETY) {
            turnNum++;
            int cur = turnIdx;
            int opp = 1 - turnIdx;
            Player curPlayer = players[cur];
            Player oppPlayer = players[opp];
            int bagBefore = tilePool.getRemainingCount();

            List<PlacementRecord> placements = brains[cur].makeHeuristicMove(board, curPlayer.getRack(), bagBefore);

            if (!placements.isEmpty()) {
                int turnScore = ScoreCalculator.calculateScore(placements, board);
                curPlayer.addScore(turnScore);
                if (placements.size() == 8) bingos[cur]++;
                consecutivePasses = 0;
                curPlayer.drawTiles(tilePool);
            } else if (bagBefore >= MIN_BAG_TO_SWAP) {
                List<Integer> toSwap = new ArrayList<>(brains[cur].chooseTilesToSwap(curPlayer.getRack()));
                int maxSwap = Math.min(toSwap.size(), bagBefore);
                if (toSwap.size() > maxSwap) toSwap = new ArrayList<>(toSwap.subList(0, maxSwap));

                List<Tile> swappedOut = removeTilesByIndices(curPlayer.getRack(), toSwap);
                for (int i = 0; i < swappedOut.size(); i++) {
                    Tile drawn = tilePool.drawTile();
                    if (drawn != null) curPlayer.getRack().add(drawn);
                }
                tilePool.returnTiles(swappedOut);
                swaps[cur]++;
                consecutivePasses = 0;
            } else {
                consecutivePasses++;
            }

            if (tilePool.isEmpty() && curPlayer.getRack().isEmpty()) {
                oppPlayer.addScore(-sumRackScore(oppPlayer.getRack()) * 2);
                ended = true;
                break;
            }
            if (consecutivePasses >= MAX_CONSECUTIVE_PASSES) {
                players[0].addScore(-sumRackScore(players[0].getRack()));
                players[1].addScore(-sumRackScore(players[1].getRack()));
                ended = true;
                break;
            }
            turnIdx = opp;
        }

        return new MatchResult(
                players[0].getScore(), players[1].getScore(),
                bingos[0], bingos[1], swaps[0], swaps[1], !ended
        );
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

    private static int sumRackScore(List<Tile> rack) {
        int sum = 0;
        for (Tile t : rack) sum += t.getScore();
        return sum;
    }
}