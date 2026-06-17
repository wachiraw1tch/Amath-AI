package com.wachirawit.amath.ui;

import com.wachirawit.amath.engine.EquationValidator;
import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.Move;
import com.wachirawit.amath.model.Tile;
import java.util.ArrayList;
import java.util.List;

public class GameController {
    private List<Move> pendingMoves = new ArrayList<>();
    private Board board;

    public GameController(Board board) {
        this.board = board;
    }

    public boolean isCurrentMoveValid() {
        if (pendingMoves.isEmpty()) return false;

        Board tempBoard = this.board.copy();
        applyMoves(tempBoard, pendingMoves);

        return EquationValidator.isValid(tempBoard);
    }

    private void applyMoves(Board targetBoard, List<Move> moves) {
        for (Move move : moves) {
            for (Move.TilePlacement p : move.getPlacements()) {
                targetBoard.placeTile(p.row, p.col, p.tile);
            }
        }
    }

    public void addPendingMove(Move move) {
        pendingMoves.add(move);
    }
}