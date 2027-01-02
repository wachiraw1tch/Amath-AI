package com.wachirawit.amath.ai;

import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController.PlacementRecord;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * JUnit 5 parity, domain-feature sanity, and inference latency test suite for the 36-feature
 * WinProbEvaluator + FeatureExtractor pipeline.
 */
public class WinProbEvaluatorParityTest {

    private static WinProbEvaluator evaluator;

    @BeforeAll
    static void setUp() {
        evaluator = WinProbEvaluator.loadDefault();
        assertNotNull(evaluator, "models/win_prob_lgbm.txt must load cleanly");
    }

    @Test
    void testFeatureSchemaAndModelHeaderParity() {
        assertEquals(36, FeatureExtractor.NUM_FEATURES, "Expected 36 features in FeatureExtractor");
        assertEquals(36, FeatureExtractor.FEATURE_NAMES.length, "FEATURE_NAMES length must match NUM_FEATURES");
        assertEquals(36, evaluator.getExpectedFeatureCount(), "Exported LightGBM model must expect 36 features");
        assertEquals(Arrays.asList(FeatureExtractor.FEATURE_NAMES), evaluator.getFeatureNames(),
                "LightGBM feature_names must match FeatureExtractor.FEATURE_NAMES index-by-index");
        assertTrue(evaluator.getTreeCount() > 0, "Loaded model must contain trees");

        assertThrows(IllegalArgumentException.class,
                () -> evaluator.predictWinProb(new double[24]),
                "Short 24-feature vector must be rejected loudly");
    }

    @Test
    void testPythonToJavaExactPredictionParity() throws Exception {
        Path parityCsv = Paths.get("src/test/resources/win_prob_parity_vectors.csv");
        assertTrue(Files.exists(parityCsv), "Missing parity vector file: " + parityCsv.toAbsolutePath());

        int rowsChecked = 0;
        double maxAbsDiff = 0.0;

        try (BufferedReader br = Files.newBufferedReader(parityCsv)) {
            String header = br.readLine();
            assertNotNull(header, "Parity CSV must have header");
            String[] cols = header.split(",");
            assertEquals(FeatureExtractor.NUM_FEATURES + 1, cols.length,
                    "Parity CSV must have 36 feature columns + expected_prob");
            for (int i = 0; i < FeatureExtractor.NUM_FEATURES; i++) {
                assertEquals(FeatureExtractor.FEATURE_NAMES[i], cols[i].trim(),
                        "Header mismatch at feature index " + i);
            }
            assertEquals("expected_prob", cols[FeatureExtractor.NUM_FEATURES].trim());

            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;
                String[] parts = line.split(",");
                assertEquals(FeatureExtractor.NUM_FEATURES + 1, parts.length);

                double[] feats = new double[FeatureExtractor.NUM_FEATURES];
                for (int i = 0; i < FeatureExtractor.NUM_FEATURES; i++) {
                    feats[i] = Double.parseDouble(parts[i]);
                }
                double expectedProb = Double.parseDouble(parts[FeatureExtractor.NUM_FEATURES]);
                double actualProb = evaluator.predictWinProb(feats);
                double diff = Math.abs(actualProb - expectedProb);
                if (diff > maxAbsDiff) maxAbsDiff = diff;

                assertTrue(diff < 1e-9,
                        String.format("Row %d Python/Java parity drift: expected=%.12f, actual=%.12f, diff=%.3e",
                                rowsChecked, expectedProb, actualProb, diff));
                rowsChecked++;
            }
        }

        assertTrue(rowsChecked >= 30, "Expected at least 30 parity vectors, checked " + rowsChecked);
        System.out.printf("PASS Python<->Java Parity: %d vectors checked, maxAbsDiff=%.3e%n", rowsChecked, maxAbsDiff);
    }

    @Test
    void testEarlyGameDomainFeaturesAndBoardImmutability() {
        Board board = new Board();
        // Row 7 cols 5..9: 12 - 4 = 8 (covers START (7,7), reaches both (7,0) and (7,14) 3E lanes!)
        board.placeTile(7, 5, num("12", 3));
        board.placeTile(7, 6, op("-", 2));
        board.placeTile(7, 7, num("4", 2));
        board.placeTile(7, 8, eq());
        board.placeTile(7, 9, num("8", 2));

        Tile[][] snapshot = new Tile[15][15];
        for (int r = 0; r < 15; r++) {
            for (int c = 0; c < 15; c++) snapshot[r][c] = board.getTileAt(r, c);
        }

        int[] summary = FeatureExtractor.scanBoardSummary(board);
        assertEquals(7, summary.length, "scanBoardSummary must return int[7]");
        assertEquals(5, summary[0], "occupiedCells should be 5");
        assertTrue(summary[3] >= 2, "Row 7 placement should open reachable 3E lanes (7,0)/(7,14)/(0,7)/(14,7)");
        assertEquals(0, summary[5], "boardBlanks should be 0");
        assertEquals(1, summary[6], "boardEquals should be 1");

        List<Tile> strongLeave = Arrays.asList(
                blank(), eq(), op("+/-", 1), num("2", 1),
                num("4", 2), op("+", 2), num("6", 2), num("8", 2)
        );
        List<Tile> weakLeave = Arrays.asList(
                num("19", 7), num("17", 6), num("13", 6), num("11", 4),
                num("15", 4), num("20", 5), num("19", 7), num("17", 6)
        );

        MoveCandidate strongEx = MoveCandidate.exchange(
                Collections.emptyList(), Collections.emptyList(), strongLeave, 15.0, "STRONG"
        );
        MoveCandidate weakEx = MoveCandidate.exchange(
                Collections.emptyList(), Collections.emptyList(), weakLeave, -15.0, "WEAK"
        );

        double[] strongFeats = FeatureExtractor.buildFeaturesForCandidate(
                strongEx, board, true, 3, 68, 40, 40
        );
        double[] weakFeats = FeatureExtractor.buildFeaturesForCandidate(
                weakEx, board, true, 3, 68, 40, 40
        );

        for (int r = 0; r < 15; r++) {
            for (int c = 0; c < 15; c++) {
                assertSame(snapshot[r][c], board.getTileAt(r, c), "Board mutated at (" + r + "," + c + ")");
            }
        }

        assertTrue(strongFeats[24] > weakFeats[24], "Strong leave must have higher rack_leave_equity");
        assertTrue(strongFeats[25] < weakFeats[25], "Strong leave must have lower rack_awkward_heavy");
        assertTrue(strongFeats[27] > weakFeats[27], "Strong leave must have higher rack_bingo_potential");
        assertTrue(strongFeats[33] > weakFeats[33], "Strong leave must have higher net_key_tile_advantage");

        double strongWp = evaluator.predictWinProb(strongFeats);
        double weakWp = evaluator.predictWinProb(weakFeats);
        assertTrue(strongWp > weakWp,
                String.format("Model must prefer balanced BLANK/= leave (%.4f) over heavy prime leave (%.4f)",
                        strongWp, weakWp));
        System.out.printf("PASS Early-Game Domain Sanity: strongLeave WP=%.2f%% vs weakLeave WP=%.2f%% (delta=+%.2f%%)%n",
                strongWp * 100.0, weakWp * 100.0, (strongWp - weakWp) * 100.0);
    }

    @Test
    void testPureJavaInferenceLatencyUnderPointOneMs() {
        Board board = new Board();
        board.placeTile(7, 5, num("12", 3));
        board.placeTile(7, 6, op("-", 2));
        board.placeTile(7, 7, num("4", 2));
        board.placeTile(7, 8, eq());
        board.placeTile(7, 9, num("8", 2));

        int[] summary = FeatureExtractor.scanBoardSummary(board);
        int[] exposed = new int[]{0, 1};
        List<Tile> leave = Arrays.asList(blank(), eq(), op("+", 2), num("3", 1));

        // Warm up JIT
        double sink = 0.0;
        for (int i = 0; i < 2000; i++) {
            double[] f = FeatureExtractor.buildFeaturesFast(
                    true, 6, 52, 18, MoveCandidate.ACTION_PLAY, 32, 4, 0, leave, summary, exposed
            );
            sink += evaluator.predictWinProb(f);
        }

        int iterations = 20_000;
        long t0 = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            double[] f = FeatureExtractor.buildFeaturesFast(
                    true, 6, 52, 18, MoveCandidate.ACTION_PLAY, 32, 4, 0, leave, summary, exposed
            );
            sink += evaluator.predictWinProb(f);
        }
        double avgMs = (System.nanoTime() - t0) / (iterations * 1_000_000.0);
        assertTrue(sink > 0.0);
        assertTrue(avgMs < 0.1,
                String.format("Pure-Java feature extraction + LightGBM inference exceeded 0.1 ms: %.5f ms", avgMs));
        System.out.printf("PASS Pure-Java Latency: %.5f ms/eval (%d trees, %d runs)%n",
                avgMs, evaluator.getTreeCount(), iterations);
    }

    private static Tile num(String face, int score) { return new Tile(Tile.Type.NUMBER, face, score); }
    private static Tile op(String face, int score) { return new Tile(Tile.Type.OPERATOR, face, score); }
    private static Tile eq() { return new Tile(Tile.Type.EQUALS, "=", 1); }
    private static Tile blank() { return new Tile(Tile.Type.BLANK, "", 0); }
}
