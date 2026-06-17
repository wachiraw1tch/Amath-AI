package com.wachirawit.amath.main;

import com.wachirawit.amath.engine.EquationValidator;
import java.io.PrintStream;
import java.io.UnsupportedEncodingException;

public class Main {
    public static void main(String[] args) {
        // แก้ปัญหาการแสดงผลเครื่องหมาย ÷ ใน Console
        try {
            System.setOut(new PrintStream(System.out, true, "UTF-8"));
        } catch (UnsupportedEncodingException e) {
            System.out.println("Error setting UTF-8 encoding");
        }

        System.out.println("--- 🧪 เริ่มการทดสอบสมการที่มี '=' หลายตัว ---");

        // 🟢 เทสที่ 1: มี = 2 ตัว และถูกต้องทั้งหมด (15 = 15 = 15)
        String test1 = "10+5=15=30÷2";
        System.out.println("Test 1: " + test1 + " \nResult -> " + EquationValidator.isValidEquation(test1));
        System.out.println("Expected: true\n");

        // 🟢 เทสที่ 2: มี = 3 ตัว ขนาดยาวและถูกต้องทั้งหมด (6 = 6 = 6 = 6)
        String test2 = "2x3=6=12÷2=10-4";
        System.out.println("Test 2: " + test2 + " \nResult -> " + EquationValidator.isValidEquation(test2));
        System.out.println("Expected: true\n");

        // 🔴 เทสที่ 3: มี = 2 ตัว แต่มีก้อนนึงผิด (8 = 8 ≠ 9)
        String test3 = "8=4x2=9";
        System.out.println("Test 3: " + test3 + " \nResult -> " + EquationValidator.isValidEquation(test3));
        System.out.println("Expected: false\n");

        // 🟢 เทสที่ 4: มี = 2 ตัว ผสมกับการใช้เลขติดลบด้านหน้าสุด (5 = 5 = 5)
        String test4 = "-5+10=5=25÷5";
        System.out.println("Test 4: " + test4 + " \nResult -> " + EquationValidator.isValidEquation(test4));
        System.out.println("Expected: true\n");

        // 🔴 เทสที่ 5: มี = ติดกัน (ผิดหลักแกรมม่าคณิตศาสตร์ A-Math)
        String test5 = "10==10";
        System.out.println("Test 5: " + test5 + " \nResult -> " + EquationValidator.isValidEquation(test5));
        System.out.println("Expected: false\n");
    }
}