package com.wachirawit.amath.model;

public class Board {

    public static final int EMPTY = -1;
    private int[][] grid;

    public Board(){
        grid = new int[15][15];

        for (int i = 0; i < 15; i++) {
            for (int j = 0; j < 15; j++) {
                grid[i][j] = EMPTY;
            }
        }
    }

    public boolean isEmpty(int r , int c){
        return grid[r][c] == EMPTY;
    }

    public int getTileAt(int r, int c) {
        return grid[r][c];
    }
}