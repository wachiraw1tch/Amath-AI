package com.wachirawit.amath.engine;

import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Tile;

import java.util.ArrayList;
import java.util.List;

public class EquationValidator {

    public static boolean isValidEquation(String equation) {
        if (equation == null || equation.isEmpty()) return false;

        // ใช้ limit = -1 เพื่อไม่ให้ตัดช่องว่างท้ายสุด (ป้องกันสมการอย่าง "5=5=")
        String[] parts = equation.split("=", -1);
        if (parts.length < 2) return false;

        try {
            if (parts[0].isEmpty()) return false;
            double targetValue = evaluateExpression(parts[0]);
            if (Double.isNaN(targetValue) || Double.isInfinite(targetValue)) return false;

            for (int i = 1; i < parts.length; i++) {
                if (parts[i].isEmpty()) return false;
                double currentValue = evaluateExpression(parts[i]);
                if (Double.isNaN(currentValue) || Double.isInfinite(currentValue)) return false;

                if (Math.abs(targetValue - currentValue) > 0.0001) {
                    return false;
                }
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static double evaluateExpression(String expr) {
        List<Double> numbers = new ArrayList<>();
        List<Character> operators = new ArrayList<>();

        expr = expr.replaceAll("\\s+", "");
        if (expr.isEmpty()) throw new IllegalArgumentException("Empty expression");

        StringBuilder currentNumber = new StringBuilder();
        for (int i = 0; i < expr.length(); i++) {
            char c = expr.charAt(i);

            if (Character.isDigit(c) || (i == 0 && c == '-')) {
                currentNumber.append(c);
            } else if (c == '+' || c == '-' || c == 'x' || c == '*' || c == '÷' || c == '/') {
                validateNumberToken(currentNumber.toString());
                numbers.add(Double.parseDouble(currentNumber.toString()));
                operators.add(c);
                currentNumber = new StringBuilder();
            } else {
                throw new IllegalArgumentException("Invalid character: " + c);
            }
        }
        validateNumberToken(currentNumber.toString());
        numbers.add(Double.parseDouble(currentNumber.toString()));

        // คูณและหารก่อน (ซ้ายไปขวา)
        for (int i = 0; i < operators.size(); i++) {
            char op = operators.get(i);
            if (op == 'x' || op == '*' || op == '÷' || op == '/') {
                double left = numbers.get(i);
                double right = numbers.get(i + 1);
                if ((op == '÷' || op == '/') && Math.abs(right) < 1e-9) {
                    throw new ArithmeticException("Division by zero");
                }
                double result = (op == 'x' || op == '*') ? (left * right) : (left / right);

                numbers.set(i, result);
                numbers.remove(i + 1);
                operators.remove(i);
                i--;
            }
        }

        // บวกและลบ
        double finalResult = numbers.get(0);
        for (int i = 0; i < operators.size(); i++) {
            char op = operators.get(i);
            double nextNum = numbers.get(i + 1);
            if (op == '+') finalResult += nextNum;
            else if (op == '-') finalResult -= nextNum;
        }
        return finalResult;
    }

    // เช็กกติกาตัวเลข A-Math: ห้ามมี 0 นำหน้า (เช่น 05, 00), ห้าม -0, ห้ามเกิน 3 หลัก
    private static void validateNumberToken(String token) {
        if (token.isEmpty() || token.equals("-")) {
            throw new IllegalArgumentException("Invalid number token");
        }
        String digits = token.startsWith("-") ? token.substring(1) : token;
        if (digits.isEmpty() || digits.length() > 3) {
            throw new IllegalArgumentException("Number exceeds 3 digits");
        }
        if (digits.length() > 1 && digits.startsWith("0")) {
            throw new IllegalArgumentException("Leading zero not allowed: " + token);
        }
        if (token.equals("-0")) {
            throw new IllegalArgumentException("Negative zero not allowed");
        }
    }

    // เช็กกติการะดับเบี้ย: ห้ามนำเบี้ยเลข 2 หลัก (10-20) มาวางติดกับเบี้ยตัวเลขอื่น
    private static boolean isValidTileSequence(List<Tile> tiles) {
        int consecutiveDigitTiles = 0;
        boolean hasTwoDigitTileInCurrentNum = false;

        for (Tile t : tiles) {
            String val = t.getEffectiveValue();
            boolean isNum = val.matches("\\d+");

            if (isNum) {
                consecutiveDigitTiles++;
                if (val.length() >= 2) {
                    hasTwoDigitTileInCurrentNum = true;
                }
                // ถ้ามีเบี้ย 2 หลักอยู่ในก้อนตัวเลขนี้ ห้ามมีเบี้ยตัวเลขอื่นมาต่อเด็ดขาด
                if (hasTwoDigitTileInCurrentNum && consecutiveDigitTiles > 1) {
                    return false;
                }
                // ห้ามวางเบี้ยเลขโดดติดกันเกิน 3 ตัว
                if (consecutiveDigitTiles > 3) {
                    return false;
                }
            } else {
                consecutiveDigitTiles = 0;
                hasTwoDigitTileInCurrentNum = false;
            }
        }
        return true;
    }

    public static boolean isValid(Board board) {
        // 1. สแกนแนวนอน (Rows)
        for (int r = 0; r < 15; r++) {
            List<Tile> seq = new ArrayList<>();
            for (int c = 0; c < 15; c++) {
                if (!board.isEmpty(r, c)) {
                    seq.add(board.getTileAt(r, c));
                } else {
                    if (seq.size() > 1 && !validateSequence(seq)) return false;
                    seq.clear();
                }
            }
            if (seq.size() > 1 && !validateSequence(seq)) return false;
        }

        // 2. สแกนแนวตั้ง (Columns)
        for (int c = 0; c < 15; c++) {
            List<Tile> seq = new ArrayList<>();
            for (int r = 0; r < 15; r++) {
                if (!board.isEmpty(r, c)) {
                    seq.add(board.getTileAt(r, c));
                } else {
                    if (seq.size() > 1 && !validateSequence(seq)) return false;
                    seq.clear();
                }
            }
            if (seq.size() > 1 && !validateSequence(seq)) return false;
        }

        return true;
    }

    private static boolean validateSequence(List<Tile> seq) {
        if (!isValidTileSequence(seq)) return false;
        StringBuilder eq = new StringBuilder();
        for (Tile t : seq) eq.append(t.getEffectiveValue());
        String eqStr = eq.toString();
        return eqStr.contains("=") && isValidEquation(eqStr);
    }
}