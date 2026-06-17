package com.wachirawit.amath.model;

import java.util.ArrayList;
import java.util.List;

public class Move {
    public static class TilePlacement {
        public int row, col;
        public Tile tile;

        public TilePlacement(int row, int col, Tile tile) {
            this.row = row;
            this.col = col;
            this.tile = tile;
        }
    }

    private List<TilePlacement> placements = new ArrayList<>();
    private int score;

    // Constructor ที่ใช้เรียกใน MoveGenerator
    public Move(List<TilePlacement> placements, int score) {
        this.placements = placements;
        this.score = score;
    }

    // เมธอดสำหรับเพิ่ม Placement ทีละตัว (ใช้ตอนผู้เล่นค่อยๆ วางเบี้ย)
    public void addPlacement(int row, int col, Tile tile) {
        placements.add(new TilePlacement(row, col, tile));
    }

    public List<TilePlacement> getPlacements() {
        return placements;
    }

    public int getScore() {
        return score;
    }

    public void setScore(int score) {
        this.score = score;
    }
}