package com.wachirawit.amath.engine;

import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Tile; // อย่าลืม Import คลาส Tile นะครับ

import java.util.ArrayList;
import java.util.List;

public class EquationValidator {

    public static boolean isValidEquation(String equation) {
        String[] parts = equation.split("=");

        if (parts.length < 2) {
            return false;
        }

        try {
            // คำนวณก้อนแรกสุด เพื่อตั้งเป็น "ค่าเป้าหมาย" (Target Value)
            double targetValue = evaluateExpression(parts[0]);

            // วนลูปตรวจสอบก้อนที่เหลือทั้งหมด ว่ามีค่าเท่ากับ target มั้ย
            for (int i = 1; i < parts.length; i++) {
                double currentValue = evaluateExpression(parts[i]);

                //ถ้าเจอว่าก้อนไหนไม่เหมือนถือว่าสมการผิด
                if (Math.abs(targetValue - currentValue) > 0.0001) {
                    return false;
                }
            }
            // ถ้าวนลูปจนจบแล้วไม่มีก้อนไหนผิดเลย แสดงว่าสมการถูกต้องทั้งหมด
            return true;
        } catch (Exception e) {
            // ดักจับ Error กรณีสมการผิดฟอร์ม เช่น 8++2=10
            return false;
        }
    }

    // 2. ฟังก์ชันคำนวณคณิตศาสตร์ (รองรับ PEMDAS แบบไม่มีวงเล็บ)
    public static double evaluateExpression(String expr) {
        List<Double> numbers = new ArrayList<>();
        List<Character> operators = new ArrayList<>();

        // กรองเอาช่องว่างออกก่อน (ถ้ามี)
        expr = expr.replaceAll("\\s+", "");

        // --- ขั้นตอน A: แยกตัวเลขและเครื่องหมายออกจากกัน ---
        StringBuilder currentNumber = new StringBuilder();
        for (int i = 0; i < expr.length(); i++) {
            char c = expr.charAt(i);

            // ถ้าเป็นตัวเลข (หรือเครื่องหมายติดลบตัวแรกสุด)
            if (Character.isDigit(c) || (i == 0 && c == '-')) {
                currentNumber.append(c);
            } else {
                numbers.add(Double.parseDouble(currentNumber.toString()));
                operators.add(c);
                currentNumber = new StringBuilder();
            }
        }
        numbers.add(Double.parseDouble(currentNumber.toString()));// เติมตัวเลขตัวสุดท้าย

        // --- ขั้นตอน B: คำนวณรอบที่ 1 (คูณ 'x' และ หาร '÷') ---
        for (int i = 0; i < operators.size(); i++) {
            char op = operators.get(i);
            // รองรับทั้ง x, *, ÷, / เผื่อไว้
            if (op == 'x' || op == '*' || op == '÷' || op == '/') {
                double left = numbers.get(i);
                double right = numbers.get(i + 1);
                double result = (op == 'x' || op == '*') ? (left * right) : (left / right);

                numbers.set(i, result); // เอาผลลัพธ์ไปทับตัวเลขตัวหน้า
                numbers.remove(i + 1); // ลบตัวเลขตัวหลังออก
                operators.remove(i);  // ลบเครื่องหมายนี้ออก
                i--; // ถอย index กลับมา 1 สเต็ปเพราะของใน List หดลง
            }
        }
        // --- ขั้นตอน C: คำนวณรอบที่ 2 (บวก '+' และ ลบ '-') ---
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

    // --- ส่วนที่เพิ่มใหม่: ตรวจสอบกระดานทั้งใบ ---
    public static boolean isValid(Board board) {
        // 1. สแกนตรวจสอบแนวนอน (Rows)
        for (int r = 0; r < 15; r++) {
            StringBuilder currentEq = new StringBuilder();
            for (int c = 0; c < 15; c++) {
                if (!board.isEmpty(r, c)) {
                    Tile tile = board.getTileAt(r, c);
                    // หมายเหตุ: สมมติว่าคลาส Tile ของคุณมีเมธอด getValue() ถ้าชื่ออื่นให้แก้ตรงนี้นะครับ
                    currentEq.append(tile.getFaceValue());
                } else {
                    // ถ้าเจอช่องว่าง ให้ตรวจสอบสมการที่สะสมมา (ถ้ามีความยาว > 1)
                    if (currentEq.length() > 1) {
                        if (!currentEq.toString().contains("=") || !isValidEquation(currentEq.toString())) {
                            return false;
                        }
                    }
                    currentEq.setLength(0); // รีเซ็ตเพื่อเตรียมเก็บก้อนต่อไป
                }
            }
            // ตรวจสอบก้อนสุดท้ายที่อาจจะติดขอบกระดานขวา
            if (currentEq.length() > 1) {
                if (!currentEq.toString().contains("=") || !isValidEquation(currentEq.toString())) {
                    return false;
                }
            }
        }

        // 2. สแกนตรวจสอบแนวตั้ง (Columns)
        for (int c = 0; c < 15; c++) {
            StringBuilder currentEq = new StringBuilder();
            for (int r = 0; r < 15; r++) {
                if (!board.isEmpty(r, c)) {
                    Tile tile = board.getTileAt(r, c);
                    currentEq.append(tile.getFaceValue());
                } else {
                    // ถ้าเจอช่องว่าง ให้ตรวจสอบสมการที่สะสมมา
                    if (currentEq.length() > 1) {
                        if (!currentEq.toString().contains("=") || !isValidEquation(currentEq.toString())) {
                            return false;
                        }
                    }
                    currentEq.setLength(0); // รีเซ็ต
                }
            }
            // ตรวจสอบก้อนสุดท้ายที่อาจจะติดขอบกระดานล่าง
            if (currentEq.length() > 1) {
                if (!currentEq.toString().contains("=") || !isValidEquation(currentEq.toString())) {
                    return false;
                }
            }
        }

        // ถ้าสแกนผ่านทั้งกระดานแล้วไม่มีสมการไหนผิดเลย คืนค่า true
        return true;
    }
}