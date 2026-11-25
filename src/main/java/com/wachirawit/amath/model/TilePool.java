package com.wachirawit.amath.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

public class TilePool {
    private List<Tile> pool;
    private final Random rng;

    public TilePool() {
        this(System.nanoTime());
    }

    public TilePool(long seed) {
        this.rng = new Random(seed);
        this.pool = new ArrayList<>();
        initializePool();
        shuffle();
    }

    private void initializePool() {
        // Number
        addTiles(Tile.Type.NUMBER, "0", 1, 5);
        addTiles(Tile.Type.NUMBER, "1", 1, 6);
        addTiles(Tile.Type.NUMBER, "2", 1, 6);
        addTiles(Tile.Type.NUMBER, "3", 1, 5);
        addTiles(Tile.Type.NUMBER, "4", 2, 5);
        addTiles(Tile.Type.NUMBER, "5", 2, 4);
        addTiles(Tile.Type.NUMBER, "6", 2, 4);
        addTiles(Tile.Type.NUMBER, "7", 2, 4);
        addTiles(Tile.Type.NUMBER, "8", 2, 4);
        addTiles(Tile.Type.NUMBER, "9", 2, 4);
        addTiles(Tile.Type.NUMBER, "10", 3, 2);
        addTiles(Tile.Type.NUMBER, "11", 4, 1);
        addTiles(Tile.Type.NUMBER, "12", 3, 2);
        addTiles(Tile.Type.NUMBER, "13", 6, 1);
        addTiles(Tile.Type.NUMBER, "14", 4, 1);
        addTiles(Tile.Type.NUMBER, "15", 4, 1);
        addTiles(Tile.Type.NUMBER, "16", 4, 1);
        addTiles(Tile.Type.NUMBER, "17", 6, 1);
        addTiles(Tile.Type.NUMBER, "18", 4, 1);
        addTiles(Tile.Type.NUMBER, "19", 7, 1);
        addTiles(Tile.Type.NUMBER, "20", 5, 1);

        // Operator
        addTiles(Tile.Type.OPERATOR, "+", 2, 4);
        addTiles(Tile.Type.OPERATOR, "-", 2, 4);
        addTiles(Tile.Type.OPERATOR, "x", 2, 4);
        addTiles(Tile.Type.OPERATOR, "÷", 2, 4);
        addTiles(Tile.Type.OPERATOR, "+/-", 1, 5);
        addTiles(Tile.Type.OPERATOR, "x/÷", 1, 4);

        // Equals
        addTiles(Tile.Type.EQUALS, "=", 1, 11);

        // Blank
        addTiles(Tile.Type.BLANK, "", 0, 4);
    }

    private void addTiles(Tile.Type type, String faceValue, int score, int count) {
        for (int i = 0; i < count; i++) {
            pool.add(new Tile(type, faceValue, score));
        }
    }

    public void shuffle() {
        Collections.shuffle(pool, this.rng);
    }

    public Tile drawTile() {
        if (pool.isEmpty()) {
            return null;
        }
        return pool.remove(pool.size() - 1);
    }

    public int getRemainingCount() {
        return pool.size();
    }

    public boolean isEmpty() {
        return getRemainingCount() == 0;
    }

    public void returnTiles(List<Tile> returnedTiles) {
        pool.addAll(returnedTiles);
        shuffle();
    }
}