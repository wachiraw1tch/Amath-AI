package com.wachirawit.amath.model;

public class Board {
    private int[][] grid;

    public Board(){
        grid = new int[15][15];
    }

    public boolean isEmpty(int r , int c){
        return grid[r][c] == 0;
    }

    public void printBoard() {
        for(int i = 0; i < 15 ; ++i) {
            for (int j = 0; j < 15; j++){
                System.out.print(grid[i][j] + " ");
            }
            System.out.println();
        }
    }
}
