package com.wachirawit.amath.ai;

import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Tile;
import java.util.List;

public abstract class BaseBot {
    protected String name;

    public BaseBot(String name) { this.name = name; }

    // บังคับให้บอททุกตัวต้องมีเมธอด makeMove
    public abstract void makeMove(Board board, List<Tile> rack);
}