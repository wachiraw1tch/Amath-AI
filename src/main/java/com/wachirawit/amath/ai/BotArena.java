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
 * Paired-Seed Benchmarking Arena for the A-Math Studio 3-Engine Roster:
 *   - Abacus 1.0 (HeuristicBot V1)
 *   - Orca 1.0   (OrcaBot — Defensive/Control + CVaR 2-Ply Sim + Endgame)
 *   - Taipan 2.0 (BotV2 — Balanced Pro + 2-Ply Sim + Endgame)
 *
 * Modes:
 *   - Default / --round-robin : 3-Way Round-Robin (15 paired seeds = 30 games/matchup)
 *   - --phase23b              : Match C & Match D (Taipan +2PlySim vs Abacus / no-sim)
 *   - --all                   : Match A, B, C, D + Orca round-robin matchups
 */
public class BotArena {

    private static final int DEFAULT_ROUND_ROBIN_PAIRS = 15; // 15 pairs = 30 games/matchup
    private static final long BASE_SEED = 20261124L;
    private static final long TURN_TIME_BUDGET_MS = 200L;
    private static final int MIN_BAG_TO_SWAP = 5;
    private static final int MAX_CONSECUTIVE_PASSES = 6;
    private static final int MAX_TURNS_SAFETY = 120;

    private enum BotKind {
        ABACUS(BotProfile.ABACUS.getDisplayName(), false, false, false, false),
        ORCA(BotProfile.ORCA.getDisplayName(), false, true, true, true),
        TAIPAN_BASE("Taipan 2.0 (Base)", true, false, false, false),
        TAIPAN_ENDGAME("Taipan 2.0 (+Endgame, sim=false)", true, false, true, false),
        TAIPAN(BotProfile.TAIPAN.getDisplayName(), true, false, true, true);

        final String displayName;
        final boolean isTaipan;
        final boolean isOrca;
        final boolean enableEndgame;
        final boolean enableSim;

        BotKind(String displayName, boolean isTaipan, boolean isOrca, boolean enableEndgame, boolean enableSim) {
            this.displayName = displayName;
            this.isTaipan = isTaipan;
            this.isOrca = isOrca;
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
        final BotKind sideA;
        final BotKind sideB;
        final int validPairs;
        final int totalGames;
        final int wins, losses, draws;
        final double winRatePct;
        final long aScoreSum, bScoreSum;
        final double avgAScore, avgBScore;
        final double avgSpread;
        final double tStat;
        final double aThinkSum, bThinkSum;
        final long aTurnsSum, bTurnsSum;
        final double aAvgThinkMs, bAvgThinkMs;
        final double simTriggerRatePct;
        final double avgSimRollouts;
        final double maxSimMs;
        final int midgameTurns;
        final int simTriggeredTurns;
        final double maxEndgameMs;
        final int endgameCalls;
        final double aAvgSwaps, bAvgSwaps;

        SeriesStats(String label, BotKind sideA, BotKind sideB, int validPairs, int totalGames,
                    int wins, int losses, int draws, double winRatePct,
                    long aScoreSum, long bScoreSum, double avgAScore, double avgBScore,
                    double avgSpread, double tStat,
                    double aThinkSum, double bThinkSum, long aTurnsSum, long bTurnsSum,
                    double aAvgThinkMs, double bAvgThinkMs,
                    double simTriggerRatePct, double avgSimRollouts, double maxSimMs,
                    int midgameTurns, int simTriggeredTurns,
                    double maxEndgameMs, int endgameCalls, double aAvgSwaps, double bAvgSwaps) {
            this.label = label;
            this.sideA = sideA;
            this.sideB = sideB;
            this.validPairs = validPairs;
            this.totalGames = totalGames;
            this.wins = wins;
            this.losses = losses;
            this.draws = draws;
            this.winRatePct = winRatePct;
            this.aScoreSum = aScoreSum;
            this.bScoreSum = bScoreSum;
            this.avgAScore = avgAScore;
            this.avgBScore = avgBScore;
            this.avgSpread = avgSpread;
            this.tStat = tStat;
            this.aThinkSum = aThinkSum;
            this.bThinkSum = bThinkSum;
            this.aTurnsSum = aTurnsSum;
            this.bTurnsSum = bTurnsSum;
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

    private static class EngineAggregate {
        final BotKind kind;
        int games = 0, wins = 0, losses = 0, draws = 0;
        long scoreFor = 0, scoreAgainst = 0;
        double thinkMs = 0.0;
        long turns = 0;

        EngineAggregate(BotKind kind) {
            this.kind = kind;
        }
    }

    public static void main(String[] args) throws Exception {
        int numPairs = DEFAULT_ROUND_ROBIN_PAIRS;
        int defaultThreads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
        int threads = defaultThreads;
        boolean roundRobinMode = true;
        boolean phase23bOnly = false;
        boolean taipanOnly = false;
        boolean runAll = false;

        List<String> posArgs = new ArrayList<>();
        for (String arg : args) {
            if ("--round-robin".equalsIgnoreCase(arg)) {
                roundRobinMode = true;
                phase23bOnly = false;
                taipanOnly = false;
            } else if ("--phase23b".equalsIgnoreCase(arg)) {
                phase23bOnly = true;
                roundRobinMode = false;
                taipanOnly = false;
            } else if ("--taipan".equalsIgnoreCase(arg)) {
                taipanOnly = true;
                roundRobinMode = false;
                phase23bOnly = false;
            } else if ("--all".equalsIgnoreCase(arg)) {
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

        System.out.println("==================================================================================================================");
        System.out.println("  A-MATH STUDIO BOT ARENA (Paired-Seed Multi-Engine Evaluation: Abacus 1.0 | Orca 1.0 | Taipan 2.0)");
        System.out.println("==================================================================================================================");
        System.out.printf("Pairs/Match: %d (%d games/match) | Threads: %d | 1-Ply Budget: %dms | Sim Budget: %dms | ML: %s%n%n",
                numPairs, numPairs * 2, threads, TURN_TIME_BUDGET_MS,
                MonteCarloSimmer.DEFAULT_TIME_BUDGET_MS,
                (sharedMl != null) ? ("LOADED (" + sharedMl.getTreeCount() + " trees)") : "OFF");

        List<SeriesStats> results = new ArrayList<>();

        if (phase23bOnly) {
            results.add(runSeries("Match C: Taipan 2.0 vs Abacus 1.0", BotKind.TAIPAN, BotKind.ABACUS, numPairs, threads, sharedMl));
            results.add(runSeries("Match D: Taipan 2.0 vs Taipan (no sim)", BotKind.TAIPAN, BotKind.TAIPAN_ENDGAME, numPairs, threads, sharedMl));
            printSummaryTable(results);
        } else if (taipanOnly) {
            results.add(runSeries("Taipan 2.0 vs Abacus 1.0", BotKind.TAIPAN, BotKind.ABACUS, numPairs, threads, sharedMl));
            results.add(runSeries("Taipan 2.0 vs Orca 1.0", BotKind.TAIPAN, BotKind.ORCA, numPairs, threads, sharedMl));
            printSummaryTable(results);
        } else {
            if (runAll) {
                results.add(runSeries("Taipan (Base) vs Abacus 1.0", BotKind.TAIPAN_BASE, BotKind.ABACUS, numPairs, threads, sharedMl));
                results.add(runSeries("Taipan (+Endgame) vs Abacus 1.0", BotKind.TAIPAN_ENDGAME, BotKind.ABACUS, numPairs, threads, sharedMl));
            }
            if (roundRobinMode || runAll) {
                SeriesStats s1 = runSeries("Taipan 2.0 vs Abacus 1.0", BotKind.TAIPAN, BotKind.ABACUS, numPairs, threads, sharedMl);
                SeriesStats s2 = runSeries("Orca 1.0 vs Abacus 1.0", BotKind.ORCA, BotKind.ABACUS, numPairs, threads, sharedMl);
                SeriesStats s3 = runSeries("Taipan 2.0 vs Orca 1.0", BotKind.TAIPAN, BotKind.ORCA, numPairs, threads, sharedMl);
                results.add(s1);
                results.add(s2);
                results.add(s3);
                printSummaryTable(results);
                printRoundRobinStandings(Arrays.asList(s1, s2, s3));
            }
        }
    }

    private static SeriesStats runSeries(String label, BotKind sideA, BotKind sideB,
                                         int numPairs, int threads, WinProbEvaluator sharedMl) throws Exception {
        System.out.printf(">>> Running %s ...%n", label);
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
                label, sideA, sideB, validPairs, totalGames, wins, losses, draws, winRatePct,
                aScoreSum, bScoreSum, avgAScore, avgBScore, meanSpread, tStat,
                aThinkSum, bThinkSum, aTurnsSum, bTurnsSum, aAvgThinkMs, bAvgThinkMs,
                simTriggerRatePct, avgSimRollouts, maxSimMs, midgameTurns, simTriggeredTurns,
                maxEndgameMs, endgameCalls,
                aSwapsSum / (double) totalGames, bSwapsSum / (double) totalGames
        );
    }

    private static BaseBot createBot(BotKind kind, WinProbEvaluator sharedMl) {
        if (kind.isTaipan) {
            MoveGeneratorV2 gen = new MoveGeneratorV2();
            MoveEvaluatorV2 eval = new MoveEvaluatorV2(
                    sharedMl, MoveEvaluatorV2.DEFAULT_TOP_K_PLAY, MoveEvaluatorV2.DEFAULT_TOP_K_EXCHANGE
            );
            BotV2 bot = new BotV2(kind.displayName, TURN_TIME_BUDGET_MS, gen, eval, false);
            bot.setEnableEndgameSolver(kind.enableEndgame);
            bot.setEnableSimming(kind.enableSim);
            return bot;
        }
        if (kind.isOrca) {
            MoveGeneratorV2 gen = new MoveGeneratorV2();
            MoveEvaluatorV2 eval = new MoveEvaluatorV2(
                    sharedMl, MoveEvaluatorV2.DEFAULT_TOP_K_PLAY, MoveEvaluatorV2.DEFAULT_TOP_K_EXCHANGE
            );
            OrcaBot orca = new OrcaBot(kind.displayName, TURN_TIME_BUDGET_MS, gen, eval, false);
            orca.setEnableEndgameSolver(kind.enableEndgame);
            orca.setEnableSimming(kind.enableSim);
            return orca;
        }
        return new HeuristicBot(kind.displayName, 0.0, TURN_TIME_BUDGET_MS, false);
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
                    if (bagBefore > 0) aMidgameTurns++;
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
            } else if (brains[cur] instanceof OrcaBot) {
                OrcaBot orca = (OrcaBot) brains[cur];
                placements = orca.makeMove(
                        board, curPlayer.getRack(), bagBefore, cur == 0,
                        turnNum, curPlayer.getScore(), oppPlayer.getScore(),
                        consecutivePasses, null
                );
                if (placements.isEmpty()) {
                    swapIndices = orca.getLastSwapIndices();
                }
                if (cur == aIdx) {
                    if (bagBefore > 0) aMidgameTurns++;
                    double egMs = orca.getLastEndgameTimeMs();
                    if (egMs >= 0.0) {
                        aEndgameCalls++;
                        if (egMs > aMaxEndgameMs) aMaxEndgameMs = egMs;
                    }
                    int rollouts = orca.getLastSimRollouts();
                    if (rollouts > 0) {
                        aSimTriggeredTurns++;
                        aSimRolloutsSum += rollouts;
                        double simMs = orca.getLastSimTimeMs();
                        if (simMs > aMaxSimMs) aMaxSimMs = simMs;
                    }
                }
            } else {
                HeuristicBot abacus = (HeuristicBot) brains[cur];
                placements = abacus.makeHeuristicMove(board, curPlayer.getRack(), bagBefore);
                if (placements.isEmpty() && bagBefore >= MIN_BAG_TO_SWAP) {
                    swapIndices = abacus.chooseTilesToSwap(curPlayer.getRack());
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
        String sep = "+-----------------------------------------+-----------+----------+-------------------+------------+--------+-------------------+--------------+";
        System.out.println("=========================================================== MATCHUP SUMMARY TABLE ===========================================================");
        System.out.println(sep);
        System.out.printf("| %-39s | %-9s | %-8s | %-17s | %-10s | %-6s | %-17s | %-12s |%n",
                "Matchup (Side A vs Side B)", "W / L / D", "Win Rate", "Avg For / Against", "Avg Spread", "t-stat", "Avg Think (A/B)", "Swaps (A/B)");
        System.out.println(sep);
        for (SeriesStats s : seriesList) {
            String wld = String.format("%d/%d/%d", s.wins, s.losses, s.draws);
            String wr = String.format("%.2f%%", s.winRatePct);
            String score = String.format("%.1f / %.1f", s.avgAScore, s.avgBScore);
            String spread = String.format("%+.2f", s.avgSpread);
            String tStr = String.format("%+.2f", s.tStat);
            String think = String.format("%.1f / %.1f ms", s.aAvgThinkMs, s.bAvgThinkMs);
            String swp = String.format("%.2f / %.2f", s.aAvgSwaps, s.bAvgSwaps);
            System.out.printf("| %-39s | %-9s | %8s | %17s | %10s | %6s | %17s | %12s |%n",
                    s.label, wld, wr, score, spread, tStr, think, swp);
        }
        System.out.println(sep);
        for (SeriesStats s : seriesList) {
            String simStr = s.sideA.enableSim
                    ? String.format("Sim Trigger=%.1f%% (%d/%d), AvgRollouts=%.2f, MaxSim=%.1fms",
                    s.simTriggerRatePct, s.simTriggeredTurns, s.midgameTurns, s.avgSimRollouts, s.maxSimMs)
                    : "Sim OFF";
            String egStr = (s.endgameCalls > 0)
                    ? String.format("MaxEndgame=%.1fms (%d calls)", s.maxEndgameMs, s.endgameCalls)
                    : "Endgame OFF";
            System.out.printf("  %-30s -> %s | %s%n", s.label, simStr, egStr);
        }
    }

    private static void printRoundRobinStandings(List<SeriesStats> rrSeries) {
        Map<BotKind, EngineAggregate> map = new LinkedHashMap<>();
        map.put(BotKind.TAIPAN, new EngineAggregate(BotKind.TAIPAN));
        map.put(BotKind.ORCA, new EngineAggregate(BotKind.ORCA));
        map.put(BotKind.ABACUS, new EngineAggregate(BotKind.ABACUS));

        for (SeriesStats s : rrSeries) {
            EngineAggregate a = map.get(s.sideA);
            EngineAggregate b = map.get(s.sideB);
            if (a != null) {
                a.games += s.totalGames;
                a.wins += s.wins;
                a.losses += s.losses;
                a.draws += s.draws;
                a.scoreFor += s.aScoreSum;
                a.scoreAgainst += s.bScoreSum;
                a.thinkMs += s.aThinkSum;
                a.turns += s.aTurnsSum;
            }
            if (b != null) {
                b.games += s.totalGames;
                b.wins += s.losses;
                b.losses += s.wins;
                b.draws += s.draws;
                b.scoreFor += s.bScoreSum;
                b.scoreAgainst += s.aScoreSum;
                b.thinkMs += s.bThinkSum;
                b.turns += s.bTurnsSum;
            }
        }

        List<EngineAggregate> standings = new ArrayList<>(map.values());
        standings.sort((x, y) -> {
            double wx = (x.games > 0) ? (x.wins + 0.5 * x.draws) / x.games : 0.0;
            double wy = (y.games > 0) ? (y.wins + 0.5 * y.draws) / y.games : 0.0;
            int cmp = Double.compare(wy, wx);
            if (cmp != 0) return cmp;
            double sx = (x.games > 0) ? (x.scoreFor - x.scoreAgainst) / (double) x.games : 0.0;
            double sy = (y.games > 0) ? (y.scoreFor - y.scoreAgainst) / (double) y.games : 0.0;
            return Double.compare(sy, sx);
        });

        String sep = "+--------------+-----------+----------+------------+-------------+------------+--------------+";
        System.out.println("\n========================= 3-WAY ROUND-ROBIN STANDINGS =========================");
        System.out.println(sep);
        System.out.printf("| %-12s | %-9s | %-8s | %-10s | %-11s | %-10s | %-12s |%n",
                "Engine", "W / L / D", "Win Rate", "Avg For", "Avg Against", "Net Spread", "Avg Think");
        System.out.println(sep);
        for (EngineAggregate e : standings) {
            int g = Math.max(1, e.games);
            double wr = (e.wins + 0.5 * e.draws) * 100.0 / g;
            double avgFor = e.scoreFor / (double) g;
            double avgAgainst = e.scoreAgainst / (double) g;
            double netSpread = avgFor - avgAgainst;
            double avgThink = (e.turns > 0) ? (e.thinkMs / e.turns) : 0.0;
            System.out.printf("| %-12s | %-9s | %7.2f%% | %10.1f | %11.1f | %+10.2f | %9.1f ms |%n",
                    e.kind.displayName,
                    String.format("%d/%d/%d", e.wins, e.losses, e.draws),
                    wr, avgFor, avgAgainst, netSpread, avgThink);
        }
        System.out.println(sep);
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
