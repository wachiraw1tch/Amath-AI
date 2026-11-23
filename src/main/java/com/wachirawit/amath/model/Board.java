package com.wachirawit.amath.model;

public class Board {
    private Tile[][] grid;
    private CellType[][] layout;

    public Board() {
        grid = new Tile[15][15];
        layout = new CellType[15][15];

        initializeLayout();
    }

    private void initializeLayout() {
        for (int i = 0; i < 15; i++) {
            for (int j = 0; j < 15; j++){
                layout[i][j] = CellType.NORMAL;
            }
        }

        //START POINT
        layout[7][7] = CellType.START;

        //TRIPLE_EQUATIONS (3P)
        layout[0][0] = CellType.TRIPLE_EQUATIONS;
        layout[0][7] = CellType.TRIPLE_EQUATIONS;
        layout[0][14] = CellType.TRIPLE_EQUATIONS;
        layout[7][0] = CellType.TRIPLE_EQUATIONS;
        layout[7][14] = CellType.TRIPLE_EQUATIONS;
        layout[14][0] = CellType.TRIPLE_EQUATIONS;
        layout[14][7] = CellType.TRIPLE_EQUATIONS;
        layout[14][14] = CellType.TRIPLE_EQUATIONS;

        //DOUBLE_EQUATIONS
        layout[1][1] = CellType.DOUBLE_EQUATIONS;
        layout[1][13] = CellType.DOUBLE_EQUATIONS;
        layout[2][2] = CellType.DOUBLE_EQUATIONS;
        layout[2][12] = CellType.DOUBLE_EQUATIONS;
        layout[3][3] = CellType.DOUBLE_EQUATIONS;
        layout[3][11] = CellType.DOUBLE_EQUATIONS;
        layout[11][3] = CellType.DOUBLE_EQUATIONS;
        layout[11][11] = CellType.DOUBLE_EQUATIONS;
        layout[12][2] = CellType.DOUBLE_EQUATIONS;
        layout[12][12] = CellType.DOUBLE_EQUATIONS;
        layout[13][1] = CellType.DOUBLE_EQUATIONS;
        layout[13][13] = CellType.DOUBLE_EQUATIONS;

        //TRIPLE_PIECE
        layout[1][5] = CellType.TRIPLE_PIECE;
        layout[1][9] = CellType.TRIPLE_PIECE;
        layout[4][4] = CellType.TRIPLE_PIECE;
        layout[4][10] = CellType.TRIPLE_PIECE;
        layout[5][1] = CellType.TRIPLE_PIECE;
        layout[5][5] = CellType.TRIPLE_PIECE;
        layout[5][9] = CellType.TRIPLE_PIECE;
        layout[5][13] = CellType.TRIPLE_PIECE;
        layout[9][1] = CellType.TRIPLE_PIECE;
        layout[9][5] = CellType.TRIPLE_PIECE;
        layout[9][9] = CellType.TRIPLE_PIECE;
        layout[9][13] = CellType.TRIPLE_PIECE;
        layout[10][4] = CellType.TRIPLE_PIECE;
        layout[10][10] = CellType.TRIPLE_PIECE;
        layout[13][5] = CellType.TRIPLE_PIECE;
        layout[13][9] = CellType.TRIPLE_PIECE;

        //DOUBLE_PIECE
        layout[0][3] = CellType.DOUBLE_PIECE;
        layout[0][11] = CellType.DOUBLE_PIECE;
        layout[2][6] = CellType.DOUBLE_PIECE;
        layout[2][8] = CellType.DOUBLE_PIECE;
        layout[3][0] = CellType.DOUBLE_PIECE;
        layout[3][7] = CellType.DOUBLE_PIECE;
        layout[3][14] = CellType.DOUBLE_PIECE;
        layout[6][2] = CellType.DOUBLE_PIECE;
        layout[6][6] = CellType.DOUBLE_PIECE;
        layout[6][8] = CellType.DOUBLE_PIECE;
        layout[6][12] = CellType.DOUBLE_PIECE;
        layout[7][3] = CellType.DOUBLE_PIECE;
        layout[7][11] = CellType.DOUBLE_PIECE;
        layout[8][2] = CellType.DOUBLE_PIECE;
        layout[8][6] = CellType.DOUBLE_PIECE;
        layout[8][8] = CellType.DOUBLE_PIECE;
        layout[8][12] = CellType.DOUBLE_PIECE;
        layout[11][0] = CellType.DOUBLE_PIECE;
        layout[11][7] = CellType.DOUBLE_PIECE;
        layout[11][14] = CellType.DOUBLE_PIECE;
        layout[12][6] = CellType.DOUBLE_PIECE;
        layout[12][8] = CellType.DOUBLE_PIECE;
        layout[14][3] = CellType.DOUBLE_PIECE;
        layout[14][11] = CellType.DOUBLE_PIECE;
    }

    public Board copy() {
        Board newBoard = new Board();
        for (int r = 0; r < 15 ; r++){
            for (int c = 0; c < 15; c++) {
                if (this.grid[r][c] != null) {
                    newBoard.placeTile(r,c,this.grid[r][c]);
                }
            }
        }
        return newBoard;
    }

    public void placeTile(int row, int col, Tile tile){
        this.grid[row][col] = tile;
    }

    public CellType getCellType(int r, int c) {
        return layout[r][c];
    }

    // เมธอดสำหรับเช็กว่าช่องนั้นๆ ว่างหรือไม่
    public boolean isEmpty(int r, int c) {
        return grid[r][c] == null;
    }

    // method สำหรับเช็กว่า "กระดานว่างเปล่า (เป็นตาแรกของเกม)" หรือไม่
    public boolean isEmpty() {
        return grid[7][7] == null;
    }

    public Tile getTileAt(int r, int c) {
        return grid[r][c];
    }
}