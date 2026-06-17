package com.wachirawit.amath.model;

import java.util.ArrayList;
import java.util.List;

public class Player {
    private String name;
    private int score;
    private List<Tile> rack;

    public Player(String name) {
        this.name = name;
        this.score = score;
        this.rack = new ArrayList<>();
    }

    public void drawTiles(TilePool pool) {
        while(rack.size() < 8) {
            Tile drawnTile = pool.drawTile();
            if(drawnTile != null) {
                rack.add(drawnTile);
            }
            else {
                break;
            }
        }
    }

    public void printRack() {
        System.out.print(name +"'s Rack: ");
        for(Tile t:rack) {
            System.out.print("[" + t.getFaceValue() + "] ");
        }
        System.out.println();
    }

    public String getName() {return name;}
    public int getScore() {return score;}
    public void addScore(int points) {this.score += points;}
    public List<Tile> getRack() {return rack;}
}
