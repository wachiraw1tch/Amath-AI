package com.wachirawit.amath.model;

import java.util.List;

public class Move {
    public static class TilePlacement {
        public int row;
        public int col;
        public Tile tile;

        public TilePlacement(int row, int col, Tile tile) {
            this.row = row;
            this.col = col;
            this.tile = tile;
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