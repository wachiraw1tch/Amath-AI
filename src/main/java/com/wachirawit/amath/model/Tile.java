package com.wachirawit.amath.model;

public class Tile {
    public enum Type {
        NUMBER,
        OPERATOR,
        EQUALS,
        BLANK
    }

    private final Type type;
    private final String faceValue;
    private final int score;

    public Tile(Type type, String faceValue, int score) {
        this.type = type;
        this.faceValue = faceValue;
        this.score = score;
    }

    public Type getType() {return type;}
    public String getFaceValue() {return faceValue;}
    public int getScore() {return score;}

    @Override
    public String toString() {
        return faceValue;
    }

}
