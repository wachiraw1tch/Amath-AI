package com.wachirawit.amath.simulation;

import com.wachirawit.amath.ai.HeuristicBot;
import com.wachirawit.amath.engine.ScoreCalculator;
import com.wachirawit.amath.model.*;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;

public class HeadlessSimulator {

    private static class TurnRecord {
        int gameId, turnNumber, playerId;
        int turnScore, tilesPlaced, scoreDiff, myScore, oppScore;
        int tilesInBag, handSize, handNumCount, handOpCount, eqSignCount, blankCount, handTotalPts;
        int open3ECells, open2ECells, boardTileCount;

        String toCsvRow(int isWinner) {
            return String.format("%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d",
                    gameId, turnNumber, playerId,
                    turnScore, tilesPlaced, scoreDiff, myScore, oppScore,
                    tilesInBag, handSize, handNumCount, handOpCount, eqSignCount, blankCount, handTotalPts,
                    open3ECells, open2ECells, boardTileCount, isWinner);
        }
    }

    public static void main(String[] args) {
        int numGames = 500; // ลองเทส 500 เกมก่อน ถ้าไวค่อยเพิ่มเป็น 3,000 - 5,000 เกม
        String outputPath = "data/amath_sim_data.csv";

        new File("data").mkdirs();
        long startTime = System.currentTimeMillis();
        int savedGames = 0;
        int totalRows = 0;

        try (PrintWriter out = new PrintWriter(new FileWriter(outputPath, false))) {
            // เขียน Header ของ CSV
            out.println("game_id,turn_number,player_id,turn_score,tiles_placed,score_diff,my_score,opp_score," +
                    "tiles_in_bag,hand_size,hand_num_count,hand_op_count,eq_sign_count,blank_count,hand_total_pts," +
                    "open_3e_cells,open_2e_cells,board_tile_count,is_winner");

            for (int g = 1; g <= numGames; g++) {
                List<TurnRecord> records = simulateSingleGame(g);
                if (records != null) {
                    int winnerId = records.get(records.size() - 1).playerId; // ใช้ตัวสุดท้ายที่ฝากผลชนะไว้
                    // ดึง winnerId จริงจากตัวแปรพิเศษ (เก็บไว้ที่ turnNumber == -1)
                    TurnRecord meta = records.remove(records.size() - 1);
                    winnerId = meta.playerId;

                    for (TurnRecord rec : records) {
                        int isWinner = (rec.playerId == winnerId) ? 1 : 0;
                        out.println(rec.toCsvRow(isWinner));
                        totalRows++;
                    }
                    savedGames++;
                }

                if (g % 50 == 0) {
                    long elapsed = (System.currentTimeMillis() - startTime) / 1000;
                    System.out.printf("Simulated %d/%d games | Saved: %d | Rows: %d | Time: %ds%n",
                            g, numGames, savedGames, totalRows, elapsed);
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }

        System.out.println("Done! Saved " + totalRows + " rows to " + outputPath);
    }

    private static List<TurnRecord> simulateSingleGame(int gameId) {
        Board board = new Board();
        TilePool pool = new TilePool();
        Player[] players = { new Player("Bot_A"), new Player("Bot_B") };
        HeuristicBot[] brains = {
                new HeuristicBot("Bot_A", 0.15), // บอทเน้นแต้ม (สุ่ม 15%)
                new HeuristicBot("Bot_B", 0.30)  // บอทเน้นสำรวจ (สุ่ม 30%)
        };

        players[0].drawTiles(pool);
        players[1].drawTiles(pool);

        List<TurnRecord> gameRecords = new ArrayList<>();
        int turnNumber = 0;
        int currentIdx = 0;
        int consecutivePasses = 0;

        // วนลูปจนจบเกม (กันลูปค้างด้วย max 60 เทิร์น หรือผ่านตาติดกัน 4 ครั้ง)
        while (turnNumber < 60 && consecutivePasses < 4) {
            turnNumber++;
            Player me = players[currentIdx];
            Player opp = players[1 - currentIdx];

            List<PlacementRecord> placed = brains[currentIdx].makeHeuristicMove(board, me.getRack());
            int turnScore = 0;

            if (!placed.isEmpty()) {
                turnScore = ScoreCalculator.calculateScore(placed, board);
                me.addScore(turnScore);
                me.drawTiles(pool);
                consecutivePasses = 0;
            } else {
                consecutivePasses++;
                // ถ้าถุงยังมีเบี้ย ให้เปลี่ยนเบี้ยทั้งหมด
                if (!pool.isEmpty() && !me.getRack().isEmpty()) {
                    List<Tile> toReturn = new ArrayList<>(me.getRack());
                    me.getRack().clear();
                    for (Tile t : toReturn) t.setChosenValue(null);
                    me.drawTiles(pool);
                    pool.returnTiles(toReturn);
                }
            }

            // เก็บ Feature ของตานี้
            gameRecords.add(extractFeatures(gameId, turnNumber, currentIdx, turnScore, placed.size(), me, opp, board, pool));

            // เช็กจบเกมตามกติกา
            if (pool.isEmpty() && me.getRack().isEmpty()) {
                break;
            }
            currentIdx = 1 - currentIdx;
        }

        // คำนวณคะแนนสุทธิหลังหักเบี้ยที่เหลือในมือ (กติกา A-Math)
        int finalScore0 = players[0].getScore() - sumRackPoints(players[0].getRack());
        int finalScore1 = players[1].getScore() - sumRackPoints(players[1].getRack());

        // ข้ามเกมที่เสมอกันเพื่อให้ Label 0/1 ชัดเจน
        if (finalScore0 == finalScore1 || gameRecords.isEmpty()) {
            return null;
        }

        TurnRecord meta = new TurnRecord();
        meta.playerId = (finalScore0 > finalScore1) ? 0 : 1;
        gameRecords.add(meta);
        return gameRecords;
    }

    private static TurnRecord extractFeatures(int gameId, int turnNumber, int playerId,
                                              int turnScore, int tilesPlaced,
                                              Player me, Player opp, Board board, TilePool pool) {
        TurnRecord rec = new TurnRecord();
        rec.gameId = gameId;
        rec.turnNumber = turnNumber;
        rec.playerId = playerId;
        rec.turnScore = turnScore;
        rec.tilesPlaced = tilesPlaced;
        rec.myScore = me.getScore();
        rec.oppScore = opp.getScore();
        rec.scoreDiff = me.getScore() - opp.getScore();
        rec.tilesInBag = pool.getRemainingCount();
        rec.handSize = me.getRack().size();

        for (Tile t : me.getRack()) {
            rec.handTotalPts += t.getScore();
            if (t.getType() == Tile.Type.NUMBER) rec.handNumCount++;
            else if (t.getType() == Tile.Type.OPERATOR) rec.handOpCount++;
            else if (t.getType() == Tile.Type.EQUALS) rec.eqSignCount++;
            else if (t.getType() == Tile.Type.BLANK) rec.blankCount++;
        }

        for (int r = 0; r < 15; r++) {
            for (int c = 0; c < 15; c++) {
                if (!board.isEmpty(r, c)) {
                    rec.boardTileCount++;
                } else {
                    CellType ct = board.getCellType(r, c);
                    if (ct == CellType.TRIPLE_EQUATIONS) rec.open3ECells++;
                    else if (ct == CellType.DOUBLE_EQUATIONS) rec.open2ECells++;
                }
            }
        }
        return rec;
    }

    private static int sumRackPoints(List<Tile> rack) {
        int sum = 0;
        for (Tile t : rack) sum += t.getScore();
        return sum;
    }
}