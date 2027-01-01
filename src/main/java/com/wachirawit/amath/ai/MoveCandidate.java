package com.wachirawit.amath.ai;

import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Unified DTO representing PLAY, EXCHANGE, and PASS move candidates.
 */
public class MoveCandidate {
    public static final int ACTION_PASS = 0;
    public static final int ACTION_EXCHANGE = 1;
    public static final int ACTION_PLAY = 2;

    public final int actionType; // 0=PASS, 1=EXCHANGE, 2=PLAY
    public final List<PlacementRecord> placements; // empty for EXCHANGE/PASS
    public final List<String> chosenValues;        // matching placements
    public final List<Integer> swappedIndices;     // for EXCHANGE
    public final List<Tile> swappedTiles;          // for EXCHANGE
    public final List<Tile> leaveRack;             // tiles remaining after move/swap
    public final int rawScore;
    public double heuristicEquity;
    public double winProb;                         // default -1.0 until evaluated
    public final String previewText;

    public MoveCandidate(int actionType,
                         List<PlacementRecord> placements,
                         List<String> chosenValues,
                         List<Integer> swappedIndices,
                         List<Tile> swappedTiles,
                         List<Tile> leaveRack,
                         int rawScore,
                         double heuristicEquity,
                         double winProb,
                         String previewText) {
        this.actionType = actionType;
        this.placements = (placements == null)
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(placements));
        this.chosenValues = (chosenValues == null)
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(chosenValues));
        this.swappedIndices = (swappedIndices == null)
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(swappedIndices));
        this.swappedTiles = (swappedTiles == null)
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(swappedTiles));
        this.leaveRack = (leaveRack == null)
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(leaveRack));
        this.rawScore = rawScore;
        this.heuristicEquity = heuristicEquity;
        this.winProb = winProb;
        this.previewText = (previewText != null) ? previewText : "";
    }

    public static MoveCandidate play(List<PlacementRecord> placements,
                                     List<String> chosenValues,
                                     List<Tile> leaveRack,
                                     int rawScore,
                                     double heuristicEquity,
                                     String previewText) {
        return new MoveCandidate(
                ACTION_PLAY,
                placements,
                chosenValues,
                Collections.emptyList(),
                Collections.emptyList(),
                leaveRack,
                rawScore,
                heuristicEquity,
                -1.0,
                previewText
        );
    }

    public static MoveCandidate exchange(List<Integer> swappedIndices,
                                         List<Tile> swappedTiles,
                                         List<Tile> leaveRack,
                                         double heuristicEquity,
                                         String previewText) {
        return new MoveCandidate(
                ACTION_EXCHANGE,
                Collections.emptyList(),
                Collections.emptyList(),
                swappedIndices,
                swappedTiles,
                leaveRack,
                0,
                heuristicEquity,
                -1.0,
                previewText
        );
    }

    public static MoveCandidate pass(List<Tile> leaveRack, double heuristicEquity) {
        return new MoveCandidate(
                ACTION_PASS,
                Collections.emptyList(),
                Collections.emptyList(),
                Collections.emptyList(),
                Collections.emptyList(),
                leaveRack,
                0,
                heuristicEquity,
                -1.0,
                "PASS"
        );
    }

    public boolean isBingo() {
        return actionType == ACTION_PLAY && placements.size() == 8;
    }

    public int getTilesUsed() {
        if (actionType == ACTION_PLAY) return placements.size();
        if (actionType == ACTION_EXCHANGE) return swappedTiles.size();
        return 0;
    }

    @Override
    public String toString() {
        if (actionType == ACTION_PLAY) {
            return String.format("PLAY %s (raw=%d, eq=%.2f, tiles=%d%s)",
                    previewText, rawScore, heuristicEquity, placements.size(),
                    isBingo() ? " BINGO" : "");
        }
        if (actionType == ACTION_EXCHANGE) {
            return String.format("EXCHANGE %s (eq=%.2f, swap=%d)",
                    previewText, heuristicEquity, swappedIndices.size());
        }
        return String.format("PASS (eq=%.2f)", heuristicEquity);
    }
}
