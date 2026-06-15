package com.wachirawit.amath.engine;

import com.wachirawit.amath.model.*;
import java.util.*;

public class MoveGenerator {
    public static List<Move> generateMoves(Board Board, int[] rack) {
        List<Move> moves = new ArrayList<>();

        for (int r = 0; r < 15 ; r++){
            for (int c = 0; c < 15 ; c++){

                if(Board.isEmpty(r,c)) {
                    for (int value : rack){
                        moves.add(new Move(r, c, value));
                    }
                }
            }
        }
        return moves;
    }
}
