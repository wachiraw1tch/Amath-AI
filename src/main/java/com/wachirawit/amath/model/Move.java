package com.wachirawit.amath.model;

import java.util.List;

public class Move {

    public static class TilePlacement {
        public int row;
        public int col;
        public int value;

        public TilePlacement(int row, int col, int value) {
            this.row = row;
            this.col = col;
            this.value = value;
        }
    }

    private List<TilePlacement> placements;
    private int score;

    public Move(List<TilePlacement> placements, int score) {
        this.placements = placements;
        this.score = score;
    }

    public List<TilePlacement> getPlacements() { return placements; }
    public int getScore() { return score; }
}
