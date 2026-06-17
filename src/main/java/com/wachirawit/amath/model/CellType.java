package com.wachirawit.amath.model;

public enum CellType {
    NORMAL(""),
    START("★"),
    DOUBLE_EQUATIONS("2E"),
    TRIPLE_EQUATIONS("3E"),
    DOUBLE_PIECE("2P"),
    TRIPLE_PIECE("3P");

    private final String label;

    CellType(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
