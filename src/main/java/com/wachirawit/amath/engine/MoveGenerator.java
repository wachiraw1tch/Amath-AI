package com.wachirawit.amath.engine;

import com.wachirawit.amath.model.*;
import java.util.*;

public class MoveGenerator {

    public static List<Move> generateMoves(Board board, List<Tile> rack) {
        List<Move> moves = new ArrayList<>();

        for (int r = 0; r < 15 ; r++){
            for (int c = 0; c < 15 ; c++){

                if(board.isEmpty(r, c)) {
                    for (Tile tile : rack){

                        List<Move.TilePlacement> placements = new ArrayList<>();
                        placements.add(new Move.TilePlacement(r, c, tile));

                        int score = tile.getScore();

                        moves.add(new Move(placements, score));
                    }
                }
            }
        }
        return moves;
    }
}