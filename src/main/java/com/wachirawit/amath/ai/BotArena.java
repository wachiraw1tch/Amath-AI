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
 * Paired-Seed Fishtest-Style Benchmarking Arena for Taipan 2.0.
 * Runs identical bag seeds (swapping who plays first) across configurable matchups:
 *   - Match C: Taipan 2.0 (+Endgame +2PlySim) vs HeuristicBot (V1)
 *   - Match D: Taipan 2.0 (+Endgame +2PlySim) vs Taipan 2.0 (+Endgame, sim=false)
 * Pass "--all" to also run Phase 2.3A matches (Match A & Match B).
 */
public class BotArena {

    private static final int DEFAULT_NUM_PAIRS = 25;     // 25 pairs = 50 games per match
    private static final long BASE_SEED = 20261124L;
    private static final long TURN_TIME_BUDGET_MS = 200L;
    private static final int MIN_BAG_TO_SWAP = 5;
    private static final int MAX_CONSECUTIVE_PASSES = 6;
    private static final int MAX_TURNS_SAFETY = 120;

    private enum BotKind {
        V1_HEURISTIC("HeuristicBot (V1)", false, false, false),
        TAIPAN_BASE("Taipan 2.0 (Base)", true, false, false),
        TAIPAN_ENDGAME("Taipan 2.0 (+Endgame, sim=false)", true, true, false),
        TAIPAN_FULL_SIM("Taipan 2.0 (+Endgame +2PlySim)", true, true, true);

        final String displayName;
        final boolean isV2;
        final boolean enableEndgame;
        final boolean enableSim;

        BotKind(String displayName, boolean isV2, boolean enableEndgame, boolean enableSim) {
            this.displayName = displayName;
            this.isV2 = isV2;
            this.enableEndgame = enableEndgame;
            this.enableSim = enableSim;
        }
    }

    private static class GameResult {
        final int aScore, bScore;
        final int aBingos, bBingos;
        final int aSwaps, bSwaps;
        final int aTurns, bTurns;
        final double aThinkMs, bThinkMs;
        final double aMaxEndgameMs;
        final int aEndgameCalls;
        final int aMidgameTurns;
        final int aSimTriggeredTurns;
        final int aSimRolloutsSum;
        final double aMaxSimMs;
        final boolean aborted;

        GameResult(int aScore, int bScore, int aBingos, int bBingos,
                   int aSwaps, int bSwaps, int aTurns, int bTurns,
                   double aThinkMs, double bThinkMs,
                   double aMaxEndgameMs, int aEndgameCalls,
                   int aMidgameTurns, int aSimTriggeredTurns,
                   int aSimRolloutsSum, double aMaxSimMs, boolean aborted) {
            this.aScore = aScore;
            this.bScore = bScore;
            this.aBingos = aBingos;
            this.bBingos = bBingos;
            this.aSwaps = aSwaps;
            this.bSwaps = bSwaps;
            this.aTurns = aTurns;
            this.bTurns = bTurns;
            this.aThinkMs = aThinkMs;
            this.bThinkMs = bThinkMs;
            this.aMaxEndgameMs = aMaxEndgameMs;
            this.aEndgameCalls = aEndgameCalls;
            this.aMidgameTurns = aMidgameTurns;
            this.aSimTriggeredTurns = aSimTriggeredTurns;
            this.aSimRolloutsSum = aSimRolloutsSum;
            this.aMaxSimMs = aMaxSimMs;
            this.aborted = aborted;
        }
    }

    private static class PairResult {
        final GameResult g1; // Side B first, Side A second
        final GameResult g2; // Side A first, Side B second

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
        final boolean sideASimEnabled;
        final int validPairs;
        final int totalGames;
        final int wins, losses, draws;
        final double winRatePct;
        final double avgAScore, avgBScore;
        final double avgSpread;
        final double tStat;
        final double aAvgThinkMs, bAvgThinkMs;
        final double simTriggerRatePct;
        final double avgSimRollouts;
        final double maxSimMs;
        final int midgameTurns;
        final int simTriggeredTurns;
        final double maxEndgameMs;
        final int endgameCalls;
        final double aAvgSwaps, bAvgSwaps;

        SeriesStats(String label, boolean sideASimEnabled, int validPairs, int totalGames,
                    int wins, int losses, int draws,
                    double winRatePct, double avgAScore, double avgBScore, double avgSpread, double tStat,
                    double aAvgThinkMs, double bAvgThinkMs, double simTriggerRatePct,
                    double avgSimRollouts, double maxSimMs, int midgameTurns, int simTriggeredTurns,
                    double maxEndgameMs, int endgameCalls, double aAvgSwaps, double bAvgSwaps) {
            this.label = label;
            this.sideASimEnabled = sideASimEnabled;
            this.validPairs = validPairs;
            this.totalGames = totalGames;
            this.wins = wins;
            this.losses = losses;
            this.draws = draws;
            this.winRatePct = winRatePct;
            this.avgAScore = avgAScore;
            this.avgBScore = avgBScore;
            this.avgSpread = avgSpread;
            this.tStat = tStat;
            this.aAvgThinkMs = aAvgThinkMs;
            this.bAvgThinkMs = bAvgThinkMs;
            this.simTriggerRatePct = simTriggerRatePct;
            this.avgSimRollouts = avgSimRollouts;
            this.maxSimMs = maxSimMs;
            this.midgameTurns = midgameTurns;
            this.simTriggeredTurns = simTriggeredTurns;
            this.maxEndgameMs = maxEndgameMs;
            this.endgameCalls = endgameCalls;
            this.aAvgSwaps = aAvgSwaps;
            this.bAvgSwaps = bAvgSwaps;
        }
    }

    public static void main(String[] args) throws Exception {
        int numPairs = DEFAULT_NUM_PAIRS;
        int defaultThreads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
        int threads = defaultThreads;
        boolean runAll = false;

        List<String> posArgs = new ArrayList<>();
        for (String arg : args) {
            if ("--all".equalsIgnoreCase(arg)) {
                runAll = true;
            } else {
                posArgs.add(arg);
            }
        }
        if (posArgs.size() >= 1) {
            numPairs = Math.max(1, Integer.parseInt(posArgs.get(0)));
        }
        if (posArgs.size() >= 2) {
            threads = Math.max(1, Integer.parseInt(posArgs.get(1)));
        }

        WinProbEvaluator sharedMl = WinProbEvaluator.loadDefault();

        System.out.println("==============================================================================================================");
        System.out.println("  TAIPAN 2.0 BENCHMARK ARENA (Paired-Seed Fishtest Evaluation - Tuned Phase 2.3B)");
        System.out.println("==============================================================================================================");
        System.out.printf("Pairs/Match: %d (%d games/match) | Threads: %d | 1-Ply Budget: %dms | Sim Budget: %dms | K<=%d | MaxN=%d | Prior=%.1f | ML: %s%n%n",
                numPairs, numPairs * 2, threads, TURN_TIME_BUDGET_MS,
                MonteCarloSimmer.DEFAULT_TIME_BUDGET_MS,
                MonteCarloSimmer.DEFAULT_TOP_K,
                MonteCarloSimmer.DEFAULT_NUM_ROLLOUTS,
                MonteCarloSimmer.DEFAULT_PRIOR_WEIGHT,
                (sharedMl != null) ? ("LOADED (" + sharedMl.getTreeCount() + " trees)") : "OFF");

        List<SeriesStats> results = new ArrayList<>();

        if (runAll) {
            results.add(runSeries("Match A: Base vs V1", BotKind.TAIPAN_BASE, BotKind.V1_HEURISTIC, numPairs, threads, sharedMl));
            results.add(runSeries("Match B: +Endgame vs V1", BotKind.TAIPAN_ENDGAME, BotKind.V1_HEURISTIC, numPairs, threads, sharedMl));
        }

        results.add(runSeries(
                "Match C: +Endgame +2PlySim vs V1",
                BotKind.TAIPAN_FULL_SIM, BotKind.V1_HEURISTIC,
                numPairs, threads, sharedMl
        ));
        results.add(runSeries(
                "Match D: +Endgame +2PlySim vs +Endgame (no sim)",
                BotKind.TAIPAN_FULL_SIM, BotKind.TAIPAN_ENDGAME,
                numPairs, threads, sharedMl
        ));

        printSummaryTable(results);
    }

    private static SeriesStats runSeries(String label, BotKind sideA, BotKind sideB,
                                         int numPairs, int threads, WinProbEvaluator sharedMl) throws Exception {
        System.out.printf(">>> Running %s  [%s vs %s] ...%n", label, sideA.displayName, sideB.displayName);
        long startMs = System.currentTimeMillis();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger completed = new AtomicInteger(0);

        List<Future<PairResult>> futures = new ArrayList<>(numPairs);
        for (int i = 0; i < numPairs; i++) {
            final long seed = BASE_SEED + i * 7919L;
            futures.add(pool.submit(() -> {
                GameResult g1 = playSingleGame(seed, sideA, sideB, false, sharedMl); // Side B first
                GameResult g2 = playSingleGame(seed, sideA, sideB, true, sharedMl);  // Side A first
                int done = completed.incrementAndGet();
                if (done % Math.max(1, numPairs / 5) == 0 || done == numPairs) {
                    System.out.printf("    [%s] Progress: %d/%d pairs (%d games) in %.1fs%n",
                            label, done, numPairs, done * 2, (System.currentTimeMillis() - startMs) / 1000.0);
                }
                return new PairResult(g1, g2);
            }));
        }

        List<Double> pairSpreads = new ArrayList<>(numPairs);
        int wins = 0, losses = 0, draws = 0;
        long aScoreSum = 0, bScoreSum = 0;
        double aThinkSum = 0.0, bThinkSum = 0.0;
        long aTurnsSum = 0, bTurnsSum = 0;
        double maxEndgameMs = 0.0;
        int endgameCalls = 0;
        int midgameTurns = 0;
        int simTriggeredTurns = 0;
        long simRolloutsSum = 0;
        double maxSimMs = 0.0;
        int aSwapsSum = 0, bSwapsSum = 0;
        int abortedPairs = 0;

        for (Future<PairResult> f : futures) {
            PairResult pr = f.get();
            if (!pr.isValid()) {
                abortedPairs++;
                continue;
            }

            GameResult[] games = {pr.g1, pr.g2};
            double pairSpreadSum = 0.0;
            for (GameResult g : games) {
                if (g.aScore > g.bScore) wins++;
                else if (g.bScore > g.aScore) losses++;
                else draws++;

                aScoreSum += g.aScore;
                bScoreSum += g.bScore;
                pairSpreadSum += (g.aScore - g.bScore);

                aThinkSum += g.aThinkMs;
                bThinkSum += g.bThinkMs;
                aTurnsSum += g.aTurns;
                bTurnsSum += g.bTurns;
                aSwapsSum += g.aSwaps;
                bSwapsSum += g.bSwaps;

                if (g.aMaxEndgameMs > maxEndgameMs) maxEndgameMs = g.aMaxEndgameMs;
                endgameCalls += g.aEndgameCalls;
                midgameTurns += g.aMidgameTurns;
                simTriggeredTurns += g.aSimTriggeredTurns;
                simRolloutsSum += g.aSimRolloutsSum;
                if (g.aMaxSimMs > maxSimMs) maxSimMs = g.aMaxSimMs;
            }
            pairSpreads.add(pairSpreadSum / 2.0);
        }
        pool.shutdown();
        if (abortedPairs > 0) {
            System.out.printf("    [%s] WARNING: %d pair(s) aborted at MAX_TURNS_SAFETY=%d%n", label, abortedPairs, MAX_TURNS_SAFETY);
        }

        int validPairs = pairSpreads.size();
        int totalGames = Math.max(1, validPairs * 2);
        double winRatePct = (wins + 0.5 * draws) * 100.0 / totalGames;
        double avgAScore = aScoreSum / (double) totalGames;
        double avgBScore = bScoreSum / (double) totalGames;

        double meanSpread = 0.0;
        for (double d : pairSpreads) meanSpread += d;
        meanSpread = (validPairs > 0) ? (meanSpread / validPairs) : 0.0;

        double varSum = 0.0;
        for (double d : pairSpreads) varSum += (d - meanSpread) * (d - meanSpread);
        double sd = (validPairs > 1) ? Math.sqrt(varSum / (validPairs - 1)) : 0.0;
        double se = (validPairs > 0) ? (sd / Math.sqrt(validPairs)) : 0.0;
        double tStat = (se > 0.0) ? (meanSpread / se) : 0.0;

        double aAvgThinkMs = (aTurnsSum > 0) ? (aThinkSum / aTurnsSum) : 0.0;
        double bAvgThinkMs = (bTurnsSum > 0) ? (bThinkSum / bTurnsSum) : 0.0;
        double simTriggerRatePct = (midgameTurns > 0) ? (100.0 * simTriggeredTurns / midgameTurns) : 0.0;
        double avgSimRollouts = (simTriggeredTurns > 0) ? (simRolloutsSum / (double) simTriggeredTurns) : 0.0;

        System.out.println();
        return new SeriesStats(
                label, sideA.enableSim, validPairs, totalGames, wins, losses, draws,
                winRatePct, avgAScore, avgBScore, meanSpread, tStat,
                aAvgThinkMs, bAvgThinkMs, simTriggerRatePct, avgSimRollouts, maxSimMs,
                midgameTurns, simTriggeredTurns, maxEndgameMs, endgameCalls,
                aSwapsSum / (double) totalGames, bSwapsSum / (double) totalGames
        );
    }

    private static BaseBot createBot(BotKind kind, WinProbEvaluator sharedMl) {
        if (!kind.isV2) {
            return new HeuristicBot(kind.displayName, 0.0, TURN_TIME_BUDGET_MS, false);
        }
        MoveGeneratorV2 gen = new MoveGeneratorV2();
        MoveEvaluatorV2 eval = new MoveEvaluatorV2(
                sharedMl, MoveEvaluatorV2.DEFAULT_TOP_K_PLAY, MoveEvaluatorV2.DEFAULT_TOP_K_EXCHANGE
        );
        BotV2 bot = new BotV2(kind.displayName, TURN_TIME_BUDGET_MS, gen, eval, false);
        bot.setEnableEndgameSolver(kind.enableEndgame);
        bot.setEnableSimming(kind.enableSim);
        return bot;
    }

    private static GameResult playSingleGame(long seed, BotKind sideA, BotKind sideB,
                                             boolean sideAFirst, WinProbEvaluator sharedMl) {
        Board board = new Board();
        TilePool tilePool = new TilePool(seed);
        Player[] players = { new Player("P0"), new Player("P1") };

        int aIdx = sideAFirst ? 0 : 1;
        int bIdx = 1 - aIdx;

        BaseBot[] brains = new BaseBot[2];
        brains[aIdx] = createBot(sideA, sharedMl);
        brains[bIdx] = createBot(sideB, sharedMl);

        players[0].drawTiles(tilePool);
        players[1].drawTiles(tilePool);

        int[] bingos = {0, 0};
        int[] swaps = {0, 0};
        int[] turns = {0, 0};
        double[] thinkMs = {0.0, 0.0};

        double aMaxEndgameMs = 0.0;
        int aEndgameCalls = 0;
        int aMidgameTurns = 0;
        int aSimTriggeredTurns = 0;
        int aSimRolloutsSum = 0;
        double aMaxSimMs = 0.0;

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

            if (brains[cur] instanceof BotV2) {
                BotV2 v2 = (BotV2) brains[cur];
                placements = v2.makeMove(
                        board, curPlayer.getRack(), bagBefore, cur == 0,
                        turnNum, curPlayer.getScore(), oppPlayer.getScore(),
                        consecutivePasses, null
                );
                if (placements.isEmpty()) {
                    swapIndices = v2.getLastSwapIndices();
                }
                if (cur == aIdx) {
                    if (bagBefore > 0) {
                        aMidgameTurns++;
                    }
                    double egMs = v2.getLastEndgameTimeMs();
                    if (egMs >= 0.0) {
                        aEndgameCalls++;
                        if (egMs > aMaxEndgameMs) aMaxEndgameMs = egMs;
                    }
                    int rollouts = v2.getLastSimRollouts();
                    if (rollouts > 0) {
                        aSimTriggeredTurns++;
                        aSimRolloutsSum += rollouts;
                        double simMs = v2.getLastSimTimeMs();
                        if (simMs > aMaxSimMs) aMaxSimMs = simMs;
                    }
                }
            } else {
                HeuristicBot v1 = (HeuristicBot) brains[cur];
                placements = v1.makeHeuristicMove(board, curPlayer.getRack(), bagBefore);
                if (placements.isEmpty() && bagBefore >= MIN_BAG_TO_SWAP) {
                    swapIndices = v1.chooseTilesToSwap(curPlayer.getRack());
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
                swaps[cur]++;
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
                players[aIdx].getScore(), players[bIdx].getScore(),
                bingos[aIdx], bingos[bIdx],
                swaps[aIdx], swaps[bIdx],
                turns[aIdx], turns[bIdx],
                thinkMs[aIdx], thinkMs[bIdx],
                aMaxEndgameMs, aEndgameCalls,
                aMidgameTurns, aSimTriggeredTurns,
                aSimRolloutsSum, aMaxSimMs, !ended
        );
    }

    private static void printSummaryTable(List<SeriesStats> seriesList) {
        String sep = "+---------------------------------------------------+-----------+----------+----------------+------------+--------+-------------+--------------+--------------+--------------+";
        System.out.println("================================================================= BENCHMARK SUMMARY TABLE =================================================================");
        System.out.println(sep);
        System.out.printf("| %-49s | %-9s | %-8s | %-14s | %-10s | %-6s | %-11s | %-12s | %-12s | %-12s |%n",
                "Matchup (Side A vs Side B)", "W / L / D", "Win Rate", "Avg Score", "Avg Spread", "t-stat", "Sim Trigger", "Avg Rollouts", "Avg Think", "Swaps/G");
        System.out.println(sep);
        for (SeriesStats s : seriesList) {
            String wld = String.format("%d/%d/%d", s.wins, s.losses, s.draws);
            String wr = String.format("%.2f%%", s.winRatePct);
            String score = String.format("%.1f vs %.1f", s.avgAScore, s.avgBScore);
            String spread = String.format("%+.2f", s.avgSpread);
            String tStr = String.format("%+.2f", s.tStat);
            String trig = s.sideASimEnabled ? String.format("%.1f%%", s.simTriggerRatePct) : "N/A";
            String rollouts = (s.simTriggeredTurns > 0) ? String.format("%.2f", s.avgSimRollouts) : "N/A";
            String think = String.format("%.1f ms/t", s.aAvgThinkMs);
            String swp = String.format("%.2f vs %.2f", s.aAvgSwaps, s.bAvgSwaps);
            System.out.printf("| %-49s | %-9s | %8s | %14s | %10s | %6s | %11s | %12s | %12s | %12s |%n",
                    s.label, wld, wr, score, spread, tStr, trig, rollouts, think, swp);
        }
        System.out.println(sep);
        for (SeriesStats s : seriesList) {
            String simStr = s.sideASimEnabled
                    ? String.format("Sim Triggered = %d/%d midgame turns | Max Sim = %.1f ms", s.simTriggeredTurns, s.midgameTurns, s.maxSimMs)
                    : "Sim OFF";
            String egStr = (s.endgameCalls > 0)
                    ? String.format("Max Endgame = %.1f ms (%d calls)", s.maxEndgameMs, s.endgameCalls)
                    : "Endgame OFF";
            System.out.printf("  %s -> Side B Avg Think = %.1f ms/t | %s | %s%n",
                    s.label, s.bAvgThinkMs, simStr, egStr);
        }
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
