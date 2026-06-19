package com.wachirawit.amath.engine;

import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Tile;

import java.util.ArrayList;
import java.util.List;

public class EquationValidator {

    public static boolean isValidEquation(String equation) {
        String[] parts = equation.split("=");

        if (parts.length < 2) {
            return false;
        }

        try {
            double targetValue = evaluateExpression(parts[0]);

            for (int i = 1; i < parts.length; i++) {
                double currentValue = evaluateExpression(parts[i]);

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

        StringBuilder currentNumber = new StringBuilder();
        for (int i = 0; i < expr.length(); i++) {
            char c = expr.charAt(i);

            if (Character.isDigit(c) || (i == 0 && c == '-')) {
                currentNumber.append(c);
            } else {
                numbers.add(Double.parseDouble(currentNumber.toString()));
                operators.add(c);
                currentNumber = new StringBuilder();
            }
        }
        numbers.add(Double.parseDouble(currentNumber.toString()));

        for (int i = 0; i < operators.size(); i++) {
            char op = operators.get(i);
            if (op == 'x' || op == '*' || op == '÷' || op == '/') {
                double left = numbers.get(i);
                double right = numbers.get(i + 1);
                double result = (op == 'x' || op == '*') ? (left * right) : (left / right);

                numbers.set(i, result);
                numbers.remove(i + 1);
                operators.remove(i);
                i--;
            }
        }

        double finalResult = numbers.get(0);
        for (int i = 0; i < operators.size(); i++) {
            char op = operators.get(i);
            double nextNum = numbers.get(i + 1);
            if (op == '+') {
                finalResult += nextNum;
            } else if (op == '-') {
                finalResult -= nextNum;
            }
        }
        return finalResult;
    }

    public static boolean isValid(Board board) {
        // 1. สแกนตรวจสอบแนวนอน (Rows)
        for (int r = 0; r < 15; r++) {
            StringBuilder currentEq = new StringBuilder();
            int tileCount = 0; // 🔥 เปลี่ยนมานับจำนวนเบี้ยแทน

            for (int c = 0; c < 15; c++) {
                if (!board.isEmpty(r, c)) {
                    Tile tile = board.getTileAt(r, c);
                    currentEq.append(tile.getEffectiveValue());
                    tileCount++; // เพิ่มจำนวนเบี้ยที่วางติดกัน
                } else {
                    // ใช้ tileCount > 1 (ต้องมีเบี้ยเรียงกัน 2 ตัวขึ้นไป ถึงจะนับว่าเป็นสมการเส้นนึง)
                    if (tileCount > 1) {
                        if (!currentEq.toString().contains("=") || !isValidEquation(currentEq.toString())) {
                            return false;
                        }
                    }
                    currentEq.setLength(0);
                    tileCount = 0; // รีเซ็ตตัวนับ
                }
            }
            if (tileCount > 1) {
                if (!currentEq.toString().contains("=") || !isValidEquation(currentEq.toString())) {
                    return false;
                }
            }
        }

        // 2. สแกนตรวจสอบแนวตั้ง (Columns)
        for (int c = 0; c < 15; c++) {
            StringBuilder currentEq = new StringBuilder();
            int tileCount = 0; // 🔥 เปลี่ยนมานับจำนวนเบี้ยแทน

            for (int r = 0; r < 15; r++) {
                if (!board.isEmpty(r, c)) {
                    Tile tile = board.getTileAt(r, c);
                    currentEq.append(tile.getEffectiveValue());
                    tileCount++;
                } else {
                    if (tileCount > 1) {
                        if (!currentEq.toString().contains("=") || !isValidEquation(currentEq.toString())) {
                            return false;
                        }
                    }
                    currentEq.setLength(0);
                    tileCount = 0;
                }
            }
            if (tileCount > 1) {
                if (!currentEq.toString().contains("=") || !isValidEquation(currentEq.toString())) {
                    return false;
                }
            }
        }

        return true;
    }
}