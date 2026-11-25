package com.wachirawit.amath.ai;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java LightGBM Binary Classifier Inference Engine.
 * โหลด models/win_prob_lgbm.txt โดยตรง (ไม่ต้องพึ่ง ONNX Runtime) ความเร็ว < 0.1 ms/call
 *
 * ลำดับ features 24 ตัว (ต้องตรงกับ FEATURE_COLS ใน train_amath_ml.py):
 *  0: is_first_player   1: turn_num          2: tiles_in_bag      3: score_diff
 *  4: action_type       5: raw_score         6: tiles_used        7: is_bingo
 *  8: used_blanks       9: leave_count      10: leave_blanks     11: leave_eq
 * 12: leave_add_sub    13: leave_mul_div    14: leave_nums       15: leave_heavy
 * 16: leave_zeros      17: leave_dups       18: leave_score_sum  19: occupied_cells
 * 20: open_3e_adj      21: open_2e_adj      22: exposed_3e       23: exposed_2e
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
        try (BufferedReader br = Files.newBufferedReader(path)) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;

                if (line.equals("end of trees") || line.startsWith("feature_importances:")) {
                    break;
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
    }

    /** คืนค่าโอกาสชนะของฝั่งที่เพิ่งเดิน (0.0 - 1.0) */
    public double predictWinProb(double[] features) {
        double rawSum = 0.0;
        for (Tree t : trees) {
            rawSum += t.predict(features);
        }
        return 1.0 / (1.0 + Math.exp(-rawSum));
    }

    public int getTreeCount() {
        return trees.size();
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

    // ทดสอบโหลดโมเดลและลองทาย 3 สถานการณ์จำลอง
    public static void main(String[] args) {
        WinProbEvaluator eval = loadDefault();
        if (eval == null) return;
        System.out.println("Loaded LightGBM model successfully! Trees = " + eval.getTreeCount());

        // เคส 1: ตาเปิดเกม เสมอกัน 0-0 (ฝั่งเริ่มก่อน)
        double[] opening = {1, 1, 84, 0, 1, 0, 4, 0, 0, 4, 0, 1, 0, 0, 3, 0, 0, 0, 7, 0, 0, 0, 0, 0};
        // เคส 2: กดบิงโกเปิดเกมนำ +139 แต้ม
        double[] bingoLead = {0, 6, 76, 139, 2, 139, 8, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 8, 0, 0, 0, 0, 0};
        // เคส 3: ตามหลัง -103 แต้มกลางเกม
        double[] behind = {1, 7, 69, -103, 2, 36, 7, 0, 1, 1, 0, 1, 0, 0, 0, 0, 0, 0, 1, 15, 0, 1, 0, 1};

        System.out.printf("Opening 0-0 (P1)   : %.1f%%%n", eval.predictWinProb(opening) * 100);
        System.out.printf("Bingo Lead (+139)  : %.1f%%%n", eval.predictWinProb(bingoLead) * 100);
        System.out.printf("Behind (-103)      : %.1f%%%n", eval.predictWinProb(behind) * 100);
    }
}