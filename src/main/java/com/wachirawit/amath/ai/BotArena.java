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

/**
 * Paired-Seed Benchmarking Arena for Taipan 2.0 vs HeuristicBot (V1).
 * Runs identical bag seeds (swapping who plays first) across:
 *   - Match A: Taipan 2.0 (Base, endgame=false) vs HeuristicBot (V1)
 *   - Match B: Taipan 2.0 (+Endgame, endgame=true) vs HeuristicBot (V1)
 */
public class BotArena {

    private static final int DEFAULT_NUM_PAIRS = 10;     // 10 pairs = 20 games per match
    private static final long BASE_SEED = 20261124L;
    private static final long TURN_TIME_BUDGET_MS = 200L;
    private static final int MIN_BAG_TO_SWAP = 5;
    private static final int MAX_CONSECUTIVE_PASSES = 6;
    private static final int MAX_TURNS_SAFETY = 120;

    private static class GameResult {
        final int taipanScore;
        final int v1Score;
        final int taipanBingos;
        final int v1Bingos;
        final int taipanTurns;
        final int v1Turns;
        final double taipanThinkMs;
        final double v1ThinkMs;
        final double maxEndgameMs;
        final int endgameCalls;
        final boolean aborted;

        GameResult(int taipanScore, int v1Score, int taipanBingos, int v1Bingos,
                   int taipanTurns, int v1Turns, double taipanThinkMs, double v1ThinkMs,
                   double maxEndgameMs, int endgameCalls, boolean aborted) {
            this.taipanScore = taipanScore;
            this.v1Score = v1Score;
            this.taipanBingos = taipanBingos;
            this.v1Bingos = v1Bingos;
            this.taipanTurns = taipanTurns;
            this.v1Turns = v1Turns;
            this.taipanThinkMs = taipanThinkMs;
            this.v1ThinkMs = v1ThinkMs;
            this.maxEndgameMs = maxEndgameMs;
            this.endgameCalls = endgameCalls;
            this.aborted = aborted;
        }
    }

    private static class PairResult {
        final GameResult g1; // V1 first, Taipan second
        final GameResult g2; // Taipan first, V1 second

        PairResult(GameResult g1, GameResult g2) {
            this.g1 = g1;
            this.g2 = g2;
        }

        boolean isValid() {
            return !g1.aborted && !g2.aborted;
        }
    }

    private static class SeriesStats {
        final String label;
        final int validPairs;
        final int totalGames;
        final int wins;
        final int losses;
        final int draws;
        final double winRatePct;
        final double avgTaipanScore;
        final double avgV1Score;
        final double avgSpread;
        final double tStat;
        final double avgThinkMs;
        final double v1AvgThinkMs;
        final double maxEndgameMs;
        final int endgameCalls;

        SeriesStats(String label, int validPairs, int totalGames, int wins, int losses, int draws,
                    double winRatePct, double avgTaipanScore, double avgV1Score,
                    double avgSpread, double tStat, double avgThinkMs, double v1AvgThinkMs,
                    double maxEndgameMs, int endgameCalls) {
            this.label = label;
            this.validPairs = validPairs;
            this.totalGames = totalGames;
            this.wins = wins;
            this.losses = losses;
            this.draws = draws;
            this.winRatePct = winRatePct;
            this.avgTaipanScore = avgTaipanScore;
            this.avgV1Score = avgV1Score;
            this.avgSpread = avgSpread;
            this.tStat = tStat;
            this.avgThinkMs = avgThinkMs;
            this.v1AvgThinkMs = v1AvgThinkMs;
            this.maxEndgameMs = maxEndgameMs;
            this.endgameCalls = endgameCalls;
        }
    }

    public static void main(String[] args) throws Exception {
        int numPairs = DEFAULT_NUM_PAIRS;
        if (args.length >= 1) {
            numPairs = Math.max(1, Integer.parseInt(args[0]));
        }
        int defaultThreads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
        int threads = (args.length >= 2) ? Math.max(1, Integer.parseInt(args[1])) : defaultThreads;

        WinProbEvaluator sharedMl = WinProbEvaluator.loadDefault();

        System.out.println("==============================================================================================");
        System.out.println("  TAIPAN 2.0 BENCHMARK ARENA (Paired-Seed A/B Evaluation vs HeuristicBot V1)");
        System.out.println("==============================================================================================");
        System.out.printf("Pairs/Match: %d (%d games/match) | Threads: %d | Turn Budget: %dms | ML Model: %s%n%n",
                numPairs, numPairs * 2, threads, TURN_TIME_BUDGET_MS,
                (sharedMl != null) ? ("LOADED (" + sharedMl.getTreeCount() + " trees)") : "OFF");

        SeriesStats matchA = runSeries(
                "Match A: Taipan 2.0 (Base, endgame=false)",
                false, numPairs, threads, sharedMl
        );

        SeriesStats matchB = runSeries(
                "Match B: Taipan 2.0 (+Endgame, endgame=true)",
                true, numPairs, threads, sharedMl
        );

        printSummaryTable(matchA, matchB);
    }

    private static SeriesStats runSeries(String label, boolean enableEndgame,
                                         int numPairs, int threads, WinProbEvaluator sharedMl) throws Exception {
        System.out.println(">>> Running " + label + " vs HeuristicBot (V1) ...");
        long startMs = System.currentTimeMillis();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger completed = new AtomicInteger(0);

        List<Future<PairResult>> futures = new ArrayList<>(numPairs);
        for (int i = 0; i < numPairs; i++) {
            final long seed = BASE_SEED + i * 7919L;
            futures.add(pool.submit(() -> {
                GameResult g1 = playSingleGame(seed, false, enableEndgame, sharedMl); // V1 first
                GameResult g2 = playSingleGame(seed, true, enableEndgame, sharedMl);  // Taipan first
                int done = completed.incrementAndGet();
                if (done % Math.max(1, numPairs / 5) == 0 || done == numPairs) {
                    System.out.printf("    [%s] Progress: %d/%d pairs (%d games) in %.1fs%n",
                            enableEndgame ? "+Endgame" : "Base",
                            done, numPairs, done * 2, (System.currentTimeMillis() - startMs) / 1000.0);
                }
                return new PairResult(g1, g2);
            }));
        }

        List<Double> pairSpreads = new ArrayList<>(numPairs);
        int wins = 0, losses = 0, draws = 0;
        long taipanScoreSum = 0, v1ScoreSum = 0;
        double taipanThinkSum = 0.0, v1ThinkSum = 0.0;
        long taipanTurnsSum = 0, v1TurnsSum = 0;
        double maxEndgameMs = 0.0;
        int endgameCalls = 0;

        for (Future<PairResult> f : futures) {
            PairResult pr = f.get();
            if (!pr.isValid()) continue;

            GameResult[] games = {pr.g1, pr.g2};
            double pairSpreadSum = 0.0;
            for (GameResult g : games) {
                if (g.taipanScore > g.v1Score) wins++;
                else if (g.v1Score > g.taipanScore) losses++;
                else draws++;

                taipanScoreSum += g.taipanScore;
                v1ScoreSum += g.v1Score;
                pairSpreadSum += (g.taipanScore - g.v1Score);

                taipanThinkSum += g.taipanThinkMs;
                v1ThinkSum += g.v1ThinkMs;
                taipanTurnsSum += g.taipanTurns;
                v1TurnsSum += g.v1Turns;
                if (g.maxEndgameMs > maxEndgameMs) maxEndgameMs = g.maxEndgameMs;
                endgameCalls += g.endgameCalls;
            }
            pairSpreads.add(pairSpreadSum / 2.0);
        }
        pool.shutdown();

        int validPairs = pairSpreads.size();
        int totalGames = Math.max(1, validPairs * 2);
        double winRatePct = (wins + 0.5 * draws) * 100.0 / totalGames;
        double avgTaipanScore = taipanScoreSum / (double) totalGames;
        double avgV1Score = v1ScoreSum / (double) totalGames;

        double meanSpread = 0.0;
        for (double d : pairSpreads) meanSpread += d;
        meanSpread = (validPairs > 0) ? (meanSpread / validPairs) : 0.0;

        double varSum = 0.0;
        for (double d : pairSpreads) varSum += (d - meanSpread) * (d - meanSpread);
        double sd = (validPairs > 1) ? Math.sqrt(varSum / (validPairs - 1)) : 0.0;
        double se = (validPairs > 0) ? (sd / Math.sqrt(validPairs)) : 0.0;
        double tStat = (se > 0.0) ? (meanSpread / se) : 0.0;

        double avgThinkMs = (taipanTurnsSum > 0) ? (taipanThinkSum / taipanTurnsSum) : 0.0;
        double v1AvgThinkMs = (v1TurnsSum > 0) ? (v1ThinkSum / v1TurnsSum) : 0.0;

        System.out.println();
        return new SeriesStats(
                label, validPairs, totalGames, wins, losses, draws,
                winRatePct, avgTaipanScore, avgV1Score, meanSpread, tStat,
                avgThinkMs, v1AvgThinkMs, maxEndgameMs, endgameCalls
        );
    }

    private static GameResult playSingleGame(long seed, boolean taipanFirst,
                                             boolean enableEndgame, WinProbEvaluator sharedMl) {
        Board board = new Board();
        TilePool tilePool = new TilePool(seed);
        Player[] players = { new Player("P0"), new Player("P1") };

        int taipanIdx = taipanFirst ? 0 : 1;
        int v1Idx = 1 - taipanIdx;

        MoveGeneratorV2 genV2 = new MoveGeneratorV2();
        MoveEvaluatorV2 evalV2 = new MoveEvaluatorV2(
                sharedMl, MoveEvaluatorV2.DEFAULT_TOP_K_PLAY, MoveEvaluatorV2.DEFAULT_TOP_K_EXCHANGE
        );
        BotV2 taipanBot = new BotV2(BotV2.DISPLAY_NAME, TURN_TIME_BUDGET_MS, genV2, evalV2, false);
        taipanBot.setEnableEndgameSolver(enableEndgame);

        HeuristicBot v1Bot = new HeuristicBot("HeuristicBot (V1)", 0.0, TURN_TIME_BUDGET_MS, false);

        players[0].drawTiles(tilePool);
        players[1].drawTiles(tilePool);

        int[] bingos = {0, 0};
        int[] turns = {0, 0};
        double[] thinkMs = {0.0, 0.0};
        double maxEndgameMs = 0.0;
        int endgameCalls = 0;

        int turnIdx = 0;
        int turnNum = 0;
        int consecutivePasses = 0;
        boolean ended = false;

        while (turnNum < MAX_TURNS_SAFETY) {
            turnNum++;
            int cur = turnIdx;
            int opp = 1 - turnIdx;
            Player curPlayer = players[cur];
            Player oppPlayer = players[opp];
            int bagBefore = tilePool.getRemainingCount();

            long t0 = System.nanoTime();
            List<PlacementRecord> placements;
            List<Integer> swapIndices = Collections.emptyList();

            if (cur == taipanIdx) {
                placements = taipanBot.makeMove(
                        board, curPlayer.getRack(), bagBefore, cur == 0,
                        turnNum, curPlayer.getScore(), oppPlayer.getScore(),
                        consecutivePasses, null
                );
                if (placements.isEmpty()) {
                    swapIndices = taipanBot.getLastSwapIndices();
                }
                double egMs = taipanBot.getLastEndgameTimeMs();
                if (egMs >= 0.0) {
                    endgameCalls++;
                    if (egMs > maxEndgameMs) maxEndgameMs = egMs;
                }
            } else {
                placements = v1Bot.makeHeuristicMove(board, curPlayer.getRack(), bagBefore);
                if (placements.isEmpty() && bagBefore >= MIN_BAG_TO_SWAP) {
                    swapIndices = v1Bot.chooseTilesToSwap(curPlayer.getRack());
                }
            }

            thinkMs[cur] += (System.nanoTime() - t0) / 1_000_000.0;
            turns[cur]++;

            if (!placements.isEmpty()) {
                int turnScore = ScoreCalculator.calculateScore(placements, board);
                curPlayer.addScore(turnScore);
                if (placements.size() == 8) bingos[cur]++;
                consecutivePasses = 0;
                curPlayer.drawTiles(tilePool);
            } else if (bagBefore >= MIN_BAG_TO_SWAP && swapIndices != null && !swapIndices.isEmpty()) {
                List<Integer> toSwap = new ArrayList<>(swapIndices);
                int maxSwap = Math.min(toSwap.size(), bagBefore);
                if (toSwap.size() > maxSwap) toSwap = new ArrayList<>(toSwap.subList(0, maxSwap));

                List<Tile> swappedOut = removeTilesByIndices(curPlayer.getRack(), toSwap);
                for (int i = 0; i < swappedOut.size(); i++) {
                    Tile drawn = tilePool.drawTile();
                    if (drawn != null) curPlayer.getRack().add(drawn);
                }
                tilePool.returnTiles(swappedOut);
                consecutivePasses = 0;
            } else {
                consecutivePasses++;
            }

            // Exact endgame termination & scoring (matches GameController.java)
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

        return new GameResult(
                players[taipanIdx].getScore(), players[v1Idx].getScore(),
                bingos[taipanIdx], bingos[v1Idx],
                turns[taipanIdx], turns[v1Idx],
                thinkMs[taipanIdx], thinkMs[v1Idx],
                maxEndgameMs, endgameCalls, !ended
        );
    }

    private static void printSummaryTable(SeriesStats a, SeriesStats b) {
        String sep = "+----------------------------------------------+-----------+----------+----------------+------------+--------------+----------------+";
        System.out.println("==================================================== BENCHMARK SUMMARY TABLE ====================================================");
        System.out.println(sep);
        System.out.printf("| %-44s | %-9s | %-8s | %-14s | %-10s | %-12s | %-14s |%n",
                "Match (vs HeuristicBot V1)", "W / L / D", "Win Rate", "Avg Score", "Avg Spread", "Avg Think", "Max Endgame");
        System.out.println(sep);
        printRow(a);
        printRow(b);
        System.out.println(sep);

        double wrDelta = b.winRatePct - a.winRatePct;
        double spreadDelta = b.avgSpread - a.avgSpread;
        System.out.printf("EndgameSolver Delta (Match B - Match A): Win Rate %+.2f%% | Avg Spread %+.2f pts/game | Endgame Calls = %d%n",
                wrDelta, spreadDelta, b.endgameCalls);
        System.out.printf("Paired t-stat vs V1 -> Match A: %+.2f | Match B: %+.2f | HeuristicBot (V1) Avg Think: %.1f ms/turn%n",
                a.tStat, b.tStat, (a.v1AvgThinkMs + b.v1AvgThinkMs) / 2.0);
    }

    private static void printRow(SeriesStats s) {
        String wld = String.format("%d/%d/%d", s.wins, s.losses, s.draws);
        String wr = String.format("%.2f%%", s.winRatePct);
        String score = String.format("%.1f vs %.1f", s.avgTaipanScore, s.avgV1Score);
        String spread = String.format("%+.2f", s.avgSpread);
        String think = String.format("%.1f ms/t", s.avgThinkMs);
        String maxEg = (s.endgameCalls > 0) ? String.format("%.1f ms", s.maxEndgameMs) : "N/A";
        System.out.printf("| %-44s | %-9s | %8s | %14s | %10s | %12s | %14s |%n",
                s.label, wld, wr, score, spread, think, maxEg);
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
