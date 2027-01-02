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

/**
 * Multi-threaded V2 Self-Play Dataset Generator for A-Math Studio.
 *
 * Uses upgraded V2 engines (MoveGeneratorV2 + Balanced/Control policies + exact EndgameSolver at bag == 0,
 * mixed with Abacus 1.0) and calls FeatureExtractor.buildFeatures(...) directly on every turn so training
 * features match Java runtime inference 1-to-1 with zero train/serve skew:
 * - PLAY: logs features on pre-draw leaveRack (matching MoveEvaluatorV2 / MoveCoach / PuzzleService).
 * - EXCHANGE: logs features on 8-tile post-draw rack (matching MoveEvaluatorV2.runExchangeMiniMonteCarlo).
 * - PASS: logs features on current rack.
 *
 * Protects data/puzzles.jsonl by default (only mines puzzles if --mine-puzzles is explicitly passed).
 */
public class SelfPlayRunner {

    private static final int DEFAULT_TOTAL_GAMES = 5500;
    private static final long V2_GEN_BUDGET_MS = 35L;
    private static final long ENDGAME_BUDGET_MS = 80L;
    private static final long ABACUS_BUDGET_MS = 60L;
    private static final double ABACUS_EPSILON = 0.08;
    private static final double EARLY_MID_EXPLORE_PROB = 0.18;

    private static final int MIN_BAG_TO_SWAP = 5;
    private static final int MAX_CONSECUTIVE_PASSES = 6;
    private static final int MAX_TURNS_SAFETY = 120;

    private static final String OUTPUT_CSV = "data/selfplay_dataset.csv";

    private enum SeatStyle {
        V2_BALANCED,
        V2_CONTROL,
        ABACUS
    }

    private static final String CSV_HEADER = buildCsvHeader();

    private static String buildCsvHeader() {
        StringBuilder sb = new StringBuilder(512);
        sb.append("game_id");
        for (String name : FeatureExtractor.FEATURE_NAMES) {
            sb.append(',').append(name);
        }
        sb.append(",my_score,opp_score,next_opp_score,final_my_score,final_opp_score,final_spread,future_spread,final_win");
        return sb.toString();
    }

    private static class TurnRecord {
        int gameId;
        int isFirstPlayer;
        int rawScore;
        int scoreDiff;
        int myScore;
        int oppScore;
        int nextOppScore;
        int finalMyScore;
        int finalOppScore;
        int finalSpread;
        int futureSpread;
        double finalWin;
        double[] features;

        String toCsvRow() {
            StringBuilder sb = new StringBuilder(256);
            sb.append(gameId);
            for (int i = 0; i < FeatureExtractor.NUM_FEATURES; i++) {
                sb.append(',');
                double v = features[i];
                if (i < 24) {
                    sb.append(Math.round(v));
                } else {
                    sb.append(String.format(Locale.US, "%.6f", v));
                }
            }
            sb.append(',').append(myScore)
              .append(',').append(oppScore)
              .append(',').append(nextOppScore)
              .append(',').append(finalMyScore)
              .append(',').append(finalOppScore)
              .append(',').append(finalSpread)
              .append(',').append(futureSpread)
              .append(',').append(String.format(Locale.US, "%.1f", finalWin));
            return sb.toString();
        }
    }

    private static class GameResult {
        final List<TurnRecord> records;
        final int p0Final, p1Final, endReason;

        GameResult(List<TurnRecord> records, int p0Final, int p1Final, int endReason) {
            this.records = records;
            this.p0Final = p0Final;
            this.p1Final = p1Final;
            this.endReason = endReason;
        }
    }

    private static final class WorkerEngines {
        final MoveGeneratorV2 generator = new MoveGeneratorV2();
        final EndgameSolver endgameSolver = new EndgameSolver(generator, 5, 6, ENDGAME_BUDGET_MS);
    }

    public static void main(String[] args) throws Exception {
        int totalGames = DEFAULT_TOTAL_GAMES;
        int threads = Math.max(1, Runtime.getRuntime().availableProcessors() - 1);
        boolean minePuzzles = false;

        List<String> posArgs = new ArrayList<>();
        for (String arg : args) {
            if ("--mine-puzzles".equalsIgnoreCase(arg)) {
                minePuzzles = true;
            } else {
                posArgs.add(arg);
            }
        }
        if (posArgs.size() >= 1) {
            totalGames = Math.max(1, Integer.parseInt(posArgs.get(0)));
        }
        if (posArgs.size() >= 2) {
            threads = Math.max(1, Integer.parseInt(posArgs.get(1)));
        }

        if (minePuzzles) {
            System.out.println("[SelfPlayRunner] Note: puzzle mining is disabled in V2 ML mode to protect curated data/puzzles.jsonl.");
        }

        Path csvPath = Paths.get(OUTPUT_CSV);
        if (csvPath.getParent() != null) Files.createDirectories(csvPath.getParent());

        System.out.printf("Starting V2 Self-Play Dataset Generator: %d games | Threads: %d | Features: %d | Explore(bag>=15): %.2f%n",
                totalGames, threads, FeatureExtractor.NUM_FEATURES, EARLY_MID_EXPLORE_PROB);

        long startMs = System.currentTimeMillis();
        ThreadLocal<WorkerEngines> threadEngines = ThreadLocal.withInitial(WorkerEngines::new);
        ExecutorService pool = Executors.newFixedThreadPool(threads);

        AtomicInteger completed = new AtomicInteger(0);
        AtomicInteger aborted = new AtomicInteger(0);
        AtomicInteger p0Wins = new AtomicInteger(0);
        AtomicInteger p1Wins = new AtomicInteger(0);
        AtomicInteger draws = new AtomicInteger(0);
        AtomicLong totalRows = new AtomicLong(0);
        AtomicLong totalScoreSum = new AtomicLong(0);

        Object writeLock = new Object();
        final int targetGames = totalGames;

        try (BufferedWriter csvWriter = Files.newBufferedWriter(csvPath)) {
            csvWriter.write(CSV_HEADER);
            csvWriter.newLine();

            List<Future<?>> futures = new ArrayList<>(totalGames);
            for (int g = 1; g <= totalGames; g++) {
                final int gameId = g;
                futures.add(pool.submit(() -> {
                    WorkerEngines eng = threadEngines.get();
                    GameResult res = simulateSingleGame(gameId, eng);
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
                    if (done % 500 == 0 || done == targetGames) {
                        double sec = (System.currentTimeMillis() - startMs) / 1000.0;
                        double avgScore = totalScoreSum.get() / (2.0 * done);
                        System.out.printf("[Progress %4d/%d] %.1fs (%.2f g/s) | Rows: %d | AvgScore: %.1f | P1/P2/D: %d/%d/%d%n",
                                done, targetGames, sec, done / Math.max(sec, 0.1),
                                totalRows.get(), avgScore, p0Wins.get(), p1Wins.get(), draws.get());
                    }
                }));
            }

            for (Future<?> f : futures) f.get();
        } finally {
            pool.shutdown();
        }

        double totalSec = (System.currentTimeMillis() - startMs) / 1000.0;
        System.out.printf("%nDONE! %d games (aborted: %d) in %.1fs%n", completed.get(), aborted.get(), totalSec);
        System.out.printf(" -> ML Dataset (%d features): %d rows -> %s%n",
                FeatureExtractor.NUM_FEATURES, totalRows.get(), csvPath.toAbsolutePath());
    }

    private static SeatStyle[] assignSeatStyles(int gameId) {
        int bucket = Math.floorMod(gameId, 10);
        if (bucket < 5) {
            return new SeatStyle[]{SeatStyle.V2_BALANCED, SeatStyle.V2_BALANCED};
        } else if (bucket == 5 || bucket == 6) {
            return new SeatStyle[]{SeatStyle.V2_BALANCED, SeatStyle.V2_CONTROL};
        } else if (bucket == 7) {
            return new SeatStyle[]{SeatStyle.V2_CONTROL, SeatStyle.V2_BALANCED};
        } else if (bucket == 8) {
            return new SeatStyle[]{SeatStyle.V2_BALANCED, SeatStyle.ABACUS};
        } else {
            return new SeatStyle[]{SeatStyle.ABACUS, SeatStyle.V2_CONTROL};
        }
    }

    private static GameResult simulateSingleGame(int gameId, WorkerEngines eng) {
        Board board = new Board();
        TilePool tilePool = new TilePool();
        Random rng = new Random(gameId * 0x9E3779B97F4A7C15L ^ 0xBF58476D1CE4E5B9L);

        SeatStyle[] styles = assignSeatStyles(gameId);
        Player[] players = {new Player("P1"), new Player("P2")};
        HeuristicBot[] abacusBots = {
                (styles[0] == SeatStyle.ABACUS) ? new HeuristicBot("Abacus_P1", ABACUS_EPSILON, ABACUS_BUDGET_MS) : null,
                (styles[1] == SeatStyle.ABACUS) ? new HeuristicBot("Abacus_P2", ABACUS_EPSILON, ABACUS_BUDGET_MS) : null
        };

        players[0].drawTiles(tilePool);
        players[1].drawTiles(tilePool);

        List<TurnRecord> records = new ArrayList<>(24);
        int turnIdx = 0, turnNum = 0, consecutivePasses = 0, endReason = -1;

        while (turnNum < MAX_TURNS_SAFETY) {
            turnNum++;
            int cur = turnIdx;
            int opp = 1 - turnIdx;
            Player curPlayer = players[cur];
            Player oppPlayer = players[opp];
            SeatStyle style = styles[cur];

            int bagBefore = tilePool.getRemainingCount();
            int myScoreBefore = curPlayer.getScore();
            int oppScoreBefore = oppPlayer.getScore();
            boolean isFirst = (cur == 0);

            int actionType;
            int rawScore = 0;
            int tilesUsed = 0;
            List<PlacementRecord> appliedPlacements = Collections.emptyList();

            if (style == SeatStyle.ABACUS) {
                List<PlacementRecord> placements = abacusBots[cur].makeHeuristicMove(board, curPlayer.getRack(), bagBefore);
                if (!placements.isEmpty()) {
                    actionType = MoveCandidate.ACTION_PLAY;
                    rawScore = ScoreCalculator.calculateScore(placements, board);
                    tilesUsed = placements.size();
                    appliedPlacements = placements;
                    curPlayer.addScore(rawScore);
                    consecutivePasses = 0;
                } else if (bagBefore >= MIN_BAG_TO_SWAP) {
                    List<Integer> toSwap = new ArrayList<>(abacusBots[cur].chooseTilesToSwap(curPlayer.getRack()));
                    int maxSwap = Math.min(toSwap.size(), bagBefore);
                    if (toSwap.size() > maxSwap) toSwap = new ArrayList<>(toSwap.subList(0, maxSwap));
                    List<Tile> swappedOut = removeTilesByIndices(curPlayer.getRack(), toSwap);
                    for (int i = 0; i < swappedOut.size(); i++) {
                        Tile drawn = tilePool.drawTile();
                        if (drawn != null) curPlayer.getRack().add(drawn);
                    }
                    tilePool.returnTiles(swappedOut);
                    actionType = MoveCandidate.ACTION_EXCHANGE;
                    tilesUsed = swappedOut.size();
                    consecutivePasses = 0;
                } else {
                    actionType = MoveCandidate.ACTION_PASS;
                    consecutivePasses++;
                }
            } else {
                MoveCandidate chosen = chooseV2Candidate(
                        eng, style, board, curPlayer.getRack(), oppPlayer.getRack(),
                        bagBefore, myScoreBefore, oppScoreBefore, consecutivePasses, rng
                );

                if (chosen != null && chosen.actionType == MoveCandidate.ACTION_PLAY && !chosen.placements.isEmpty()) {
                    appliedPlacements = applyPlayToLiveState(board, curPlayer.getRack(), chosen);
                    rawScore = ScoreCalculator.calculateScore(appliedPlacements, board);
                    tilesUsed = appliedPlacements.size();
                    actionType = MoveCandidate.ACTION_PLAY;
                    curPlayer.addScore(rawScore);
                    consecutivePasses = 0;
                } else if (chosen != null && chosen.actionType == MoveCandidate.ACTION_EXCHANGE
                        && bagBefore >= MIN_BAG_TO_SWAP && !chosen.swappedIndices.isEmpty()) {
                    List<Integer> toSwap = new ArrayList<>(chosen.swappedIndices);
                    int maxSwap = Math.min(toSwap.size(), bagBefore);
                    if (toSwap.size() > maxSwap) toSwap = new ArrayList<>(toSwap.subList(0, maxSwap));
                    List<Tile> swappedOut = removeTilesByIndices(curPlayer.getRack(), toSwap);
                    for (int i = 0; i < swappedOut.size(); i++) {
                        Tile drawn = tilePool.drawTile();
                        if (drawn != null) curPlayer.getRack().add(drawn);
                    }
                    tilePool.returnTiles(swappedOut);
                    actionType = MoveCandidate.ACTION_EXCHANGE;
                    tilesUsed = swappedOut.size();
                    consecutivePasses = 0;
                } else {
                    actionType = MoveCandidate.ACTION_PASS;
                    consecutivePasses++;
                }
            }

            int myScoreAfter = curPlayer.getScore();
            int scoreDiff = myScoreAfter - oppScoreBefore;

            // Extract exact 36-feature vector via FeatureExtractor (zero train/serve skew):
            // - PLAY: pre-draw leaveRack (before drawTiles)
            // - EXCHANGE: 8-tile post-draw rack (already refilled above)
            // - PASS: current rack
            double[] features = FeatureExtractor.buildFeatures(
                    isFirst, turnNum, bagBefore, scoreDiff,
                    actionType, rawScore, tilesUsed,
                    appliedPlacements, curPlayer.getRack(), board
            );

            if (actionType == MoveCandidate.ACTION_PLAY) {
                curPlayer.drawTiles(tilePool);
            }

            TurnRecord tr = new TurnRecord();
            tr.gameId = gameId;
            tr.isFirstPlayer = isFirst ? 1 : 0;
            tr.rawScore = rawScore;
            tr.myScore = myScoreAfter;
            tr.oppScore = oppScoreBefore;
            tr.scoreDiff = scoreDiff;
            tr.features = features;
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

        if (endReason == -1) return new GameResult(Collections.emptyList(), 0, 0, 2);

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

        return new GameResult(records, p0Final, p1Final, endReason);
    }

    private static MoveCandidate chooseV2Candidate(WorkerEngines eng,
                                                   SeatStyle style,
                                                   Board board,
                                                   List<Tile> myRack,
                                                   List<Tile> oppRack,
                                                   int bagBefore,
                                                   int myScoreBefore,
                                                   int oppScoreBefore,
                                                   int consecutivePasses,
                                                   Random rng) {
        // Exact EndgameSolver at bag == 0 (zero noise -> clean outcome signal)
        if (bagBefore == 0) {
            EndgameSolver.Result res = eng.endgameSolver.solve(
                    board, myRack, oppRack, myScoreBefore, oppScoreBefore, consecutivePasses, ENDGAME_BUDGET_MS
            );
            if (res != null && res.bestMove != null) {
                return res.bestMove;
            }
        }

        List<MoveCandidate> candidates = eng.generator.generateCandidates(board, myRack, bagBefore, V2_GEN_BUDGET_MS);
        if (candidates == null || candidates.isEmpty()) {
            return MoveCandidate.pass(new ArrayList<>(myRack), -100.0);
        }

        int scoreDiff = myScoreBefore - oppScoreBefore;
        List<MoveCandidate> ordered = new ArrayList<>(rankCandidatesByStyle(candidates, board, style, bagBefore, scoreDiff));

        // Realistic V2 play-over-swap guard: prevent BLANK-hoarding bots from swapping 6x/game
        // when solid PLAY moves are available (matches MoveEvaluatorV2's real-game policy)
        MoveCandidate bestNonBlankPlay = null;
        MoveCandidate maxRawPlay = null;
        int playCount = 0;
        for (MoveCandidate c : ordered) {
            if (c.actionType == MoveCandidate.ACTION_PLAY) {
                playCount++;
                if (maxRawPlay == null || c.rawScore > maxRawPlay.rawScore) {
                    maxRawPlay = c;
                }
                if (FeatureExtractor.countUsedBlanks(c.placements) == 0) {
                    if (bestNonBlankPlay == null || c.heuristicEquity > bestNonBlankPlay.heuristicEquity) {
                        bestNonBlankPlay = c;
                    }
                }
            }
        }
        boolean preferPlayOverExchange = playCount > 0 && (
                (bestNonBlankPlay != null && bestNonBlankPlay.rawScore >= 18 && bestNonBlankPlay.heuristicEquity >= 8.0)
                        || (maxRawPlay != null && maxRawPlay.rawScore >= 24)
        );
        if (preferPlayOverExchange) {
            ordered.removeIf(c -> c.actionType == MoveCandidate.ACTION_EXCHANGE);
        }

        // Controlled exploration ONLY in Early/Mid game (bag >= 15) across diverse PLAY lines;
        // only sample EXCHANGE during exploration on genuinely stalled racks (maxRawPlay < 16).
        if (bagBefore >= 15 && ordered.size() >= 2 && rng.nextDouble() < EARLY_MID_EXPLORE_PROB) {
            List<MoveCandidate> playCands = new ArrayList<>();
            for (MoveCandidate c : ordered) {
                if (c.actionType == MoveCandidate.ACTION_PLAY) playCands.add(c);
            }
            if ((maxRawPlay == null || maxRawPlay.rawScore < 16) && bagBefore >= 8) {
                for (MoveCandidate c : ordered) {
                    if (c.actionType == MoveCandidate.ACTION_EXCHANGE) {
                        return c;
                    }
                }
            }
            if (!playCands.isEmpty()) {
                if (rng.nextDouble() < 0.50 && maxRawPlay != null) {
                    return maxRawPlay;
                }
                if (playCands.size() >= 2) {
                    int upper = Math.min(5, playCands.size());
                    return playCands.get(1 + rng.nextInt(upper - 1));
                }
                return playCands.get(0);
            }
            int upper = Math.min(5, ordered.size());
            return ordered.get(1 + rng.nextInt(upper - 1));
        }

        return ordered.get(0);
    }

    private static List<MoveCandidate> rankCandidatesByStyle(List<MoveCandidate> candidates,
                                                             Board board,
                                                             SeatStyle style,
                                                             int bagBefore,
                                                             int scoreDiff) {
        if (style != SeatStyle.V2_CONTROL || candidates.size() <= 1) {
            return candidates;
        }

        // Apply Orca-style defensive lockdown adjustment to top-15 candidates
        int limit = Math.min(15, candidates.size());
        Board work = board.copy();
        double leadScale = (scoreDiff >= 35) ? 1.35 : ((scoreDiff <= -45) ? 0.60 : 1.0);
        IdentityHashMap<MoveCandidate, Double> scores = new IdentityHashMap<>(limit * 2);

        List<MoveCandidate> subset = new ArrayList<>(candidates.subList(0, limit));
        for (MoveCandidate c : subset) {
            double val = c.heuristicEquity;
            if (c.actionType == MoveCandidate.ACTION_PLAY && !c.placements.isEmpty()) {
                int claimed3e = 0, claimed2e = 0;
                for (PlacementRecord p : c.placements) {
                    CellType ct = work.getCellType(p.row, p.col);
                    if (ct == CellType.TRIPLE_EQUATIONS) claimed3e++;
                    else if (ct == CellType.DOUBLE_EQUATIONS) claimed2e++;
                    work.placeTile(p.row, p.col, p.tile);
                }
                int[] exposed;
                try {
                    exposed = FeatureExtractor.countExposedMultipliers(work, c.placements);
                } finally {
                    for (PlacementRecord p : c.placements) {
                        work.placeTile(p.row, p.col, null);
                    }
                }
                val += (claimed3e * 9.0 + claimed2e * 3.0) * leadScale;
                val -= (exposed[0] * 16.0 + exposed[1] * 4.5) * leadScale;
            } else if (c.actionType == MoveCandidate.ACTION_EXCHANGE && bagBefore >= 8) {
                val -= 2.5;
            }
            scores.put(c, val);
        }

        subset.sort((a, b) -> Double.compare(scores.getOrDefault(b, b.heuristicEquity),
                scores.getOrDefault(a, a.heuristicEquity)));
        return subset;
    }

    private static List<PlacementRecord> applyPlayToLiveState(Board board, List<Tile> rack, MoveCandidate cand) {
        List<PlacementRecord> applied = new ArrayList<>(cand.placements.size());
        Set<Tile> toRemove = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int i = 0; i < cand.placements.size(); i++) {
            PlacementRecord p = cand.placements.get(i);
            String chosen = (i < cand.chosenValues.size()) ? cand.chosenValues.get(i) : null;
            p.tile.setChosenValue(chosen);
            board.placeTile(p.row, p.col, p.tile);
            applied.add(new PlacementRecord(p.row, p.col, p.tile));
            toRemove.add(p.tile);
        }
        rack.removeIf(toRemove::contains);
        return applied;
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
