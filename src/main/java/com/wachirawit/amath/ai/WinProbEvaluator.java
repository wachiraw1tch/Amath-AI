package com.wachirawit.amath.ai;

import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Tile;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Pure-Java LightGBM Binary Classifier Inference Engine.
 * Loads models/win_prob_lgbm.txt directly with zero external ML runtime dependencies (< 0.1 ms/call).
 *
 * Expects the 36-feature vector defined by FeatureExtractor.FEATURE_NAMES (1-to-1 with train_amath_ml.py).
 */
public class WinProbEvaluator {

    private static class Tree {
        int[] splitFeature;
        double[] threshold;
        int[] leftChild;
        int[] rightChild;
        double[] leafValue;

        double predict(double[] features) {
            if (splitFeature == null || splitFeature.length == 0) {
                return leafValue[0];
            }
            int node = 0;
            while (node >= 0) {
                if (features[splitFeature[node]] <= threshold[node]) {
                    node = leftChild[node];
                } else {
                    node = rightChild[node];
                }
            }
            return leafValue[~node];
        }
    }

    private final List<Tree> trees = new ArrayList<>();
    private int expectedFeatureCount = FeatureExtractor.NUM_FEATURES;
    private List<String> featureNames = Collections.emptyList();

    public WinProbEvaluator(Path modelPath) throws IOException {
        loadModel(modelPath);
    }

    public static WinProbEvaluator loadDefault() {
        try {
            Path p = Paths.get("models/win_prob_lgbm.txt");
            if (!Files.exists(p)) {
                System.err.println("[WinProbEvaluator] Model file not found: " + p.toAbsolutePath());
                return null;
            }
            return new WinProbEvaluator(p);
        } catch (IOException e) {
            System.err.println("[WinProbEvaluator] Failed to load model: " + e.getMessage());
            return null;
        }
    }

    private void loadModel(Path path) throws IOException {
        Tree current = null;
        int maxFeatureIdx = -1;
        try (BufferedReader br = Files.newBufferedReader(path)) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;

                if (line.equals("end of trees") || line.startsWith("feature_importances:")) {
                    break;
                }
                if (current == null && line.startsWith("max_feature_idx=")) {
                    maxFeatureIdx = Integer.parseInt(line.substring("max_feature_idx=".length()).trim());
                    continue;
                }
                if (current == null && line.startsWith("feature_names=")) {
                    String rawNames = line.substring("feature_names=".length()).trim();
                    if (!rawNames.isEmpty()) {
                        this.featureNames = Collections.unmodifiableList(Arrays.asList(rawNames.split("\\s+")));
                    }
                    continue;
                }
                if (line.startsWith("Tree=")) {
                    if (current != null) trees.add(current);
                    current = new Tree();
                    continue;
                }
                if (current == null) continue;

                if (line.startsWith("split_feature=")) {
                    current.splitFeature = parseIntArray(line.substring("split_feature=".length()));
                } else if (line.startsWith("threshold=")) {
                    current.threshold = parseDoubleArray(line.substring("threshold=".length()));
                } else if (line.startsWith("left_child=")) {
                    current.leftChild = parseIntArray(line.substring("left_child=".length()));
                } else if (line.startsWith("right_child=")) {
                    current.rightChild = parseIntArray(line.substring("right_child=".length()));
                } else if (line.startsWith("leaf_value=")) {
                    current.leafValue = parseDoubleArray(line.substring("leaf_value=".length()));
                }
            }
            if (current != null) trees.add(current);
        }

        if (maxFeatureIdx >= 0) {
            this.expectedFeatureCount = maxFeatureIdx + 1;
        } else if (!this.featureNames.isEmpty()) {
            this.expectedFeatureCount = this.featureNames.size();
        } else {
            this.expectedFeatureCount = FeatureExtractor.NUM_FEATURES;
        }
    }

    /** Returns the win probability of the side that just moved (0.0 - 1.0). */
    public double predictWinProb(double[] features) {
        if (features == null || features.length < expectedFeatureCount) {
            int actual = (features == null) ? 0 : features.length;
            throw new IllegalArgumentException(
                    "Feature vector length mismatch: expected at least " + expectedFeatureCount + ", got " + actual
            );
        }
        double rawSum = 0.0;
        for (int i = 0, n = trees.size(); i < n; i++) {
            rawSum += trees.get(i).predict(features);
        }
        return 1.0 / (1.0 + Math.exp(-rawSum));
    }

    public int getTreeCount() {
        return trees.size();
    }

    public int getExpectedFeatureCount() {
        return expectedFeatureCount;
    }

    public List<String> getFeatureNames() {
        return featureNames;
    }

    private static int[] parseIntArray(String s) {
        s = s.trim();
        if (s.isEmpty()) return new int[0];
        String[] parts = s.split("\\s+");
        int[] arr = new int[parts.length];
        for (int i = 0; i < parts.length; i++) arr[i] = Integer.parseInt(parts[i]);
        return arr;
    }

    private static double[] parseDoubleArray(String s) {
        s = s.trim();
        if (s.isEmpty()) return new double[0];
        String[] parts = s.split("\\s+");
        double[] arr = new double[parts.length];
        for (int i = 0; i < parts.length; i++) arr[i] = Double.parseDouble(parts[i]);
        return arr;
    }

    public static void main(String[] args) {
        WinProbEvaluator eval = loadDefault();
        if (eval == null) return;
        System.out.printf("Loaded LightGBM model successfully! Trees=%d, ExpectedFeatures=%d%n",
                eval.getTreeCount(), eval.getExpectedFeatureCount());

        Board emptyBoard = new Board();
        List<Tile> strongLeave = Arrays.asList(
                new Tile(Tile.Type.BLANK, "", 0),
                new Tile(Tile.Type.EQUALS, "=", 1),
                new Tile(Tile.Type.OPERATOR, "+/-", 1),
                new Tile(Tile.Type.NUMBER, "2", 1)
        );
        List<Tile> heavyLeave = Arrays.asList(
                new Tile(Tile.Type.NUMBER, "19", 7),
                new Tile(Tile.Type.NUMBER, "17", 6),
                new Tile(Tile.Type.NUMBER, "13", 6),
                new Tile(Tile.Type.NUMBER, "11", 4)
        );

        double[] openingStrong = FeatureExtractor.buildFeatures(
                true, 1, 84, 0, MoveCandidate.ACTION_EXCHANGE, 0, 4,
                Collections.emptyList(), strongLeave, emptyBoard
        );
        double[] openingHeavy = FeatureExtractor.buildFeatures(
                true, 1, 84, 0, MoveCandidate.ACTION_EXCHANGE, 0, 4,
                Collections.emptyList(), heavyLeave, emptyBoard
        );
        double[] bingoLead = FeatureExtractor.buildFeatures(
                false, 6, 76, 139, MoveCandidate.ACTION_PLAY, 139, 8,
                Collections.emptyList(), Collections.emptyList(), emptyBoard
        );

        System.out.printf("Opening Strong Leave (0-0) : %.2f%%%n", eval.predictWinProb(openingStrong) * 100.0);
        System.out.printf("Opening Heavy Leave  (0-0) : %.2f%%%n", eval.predictWinProb(openingHeavy) * 100.0);
        System.out.printf("Bingo Lead (+139)          : %.2f%%%n", eval.predictWinProb(bingoLead) * 100.0);

        for (int i = 0; i < 2000; i++) {
            eval.predictWinProb(openingStrong);
        }
        int iters = 10_000;
        long t0 = System.nanoTime();
        double sink = 0.0;
        for (int i = 0; i < iters; i++) {
            sink += eval.predictWinProb(openingStrong);
        }
        double avgMs = (System.nanoTime() - t0) / (iters * 1_000_000.0);
        System.out.printf("Avg pure-Java inference latency (%d runs): %.5f ms (sink=%.2f)%n", iters, avgMs, sink);
    }
}
