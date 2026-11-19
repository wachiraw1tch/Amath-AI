package com.wachirawit.amath.ai;

import com.wachirawit.amath.engine.EquationValidator;
import com.wachirawit.amath.engine.ScoreCalculator;
import com.wachirawit.amath.model.Board;
import com.wachirawit.amath.model.CellType;
import com.wachirawit.amath.model.Tile;
import com.wachirawit.amath.ui.GameController.PlacementRecord;

import java.util.*;

public class HeuristicBot extends BaseBot {
    private final double epsilon;
    private final long timeBudgetMs;
    private final Random rnd = new Random();
    private boolean lastTurnSwapped = false;

    private static final String[] BLANK_SHORT_CHOICES = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "+", "-", "x", "÷"};
    private static final String[] BLANK_LONG_CHOICES  = {"+", "-", "x", "1", "2", "3", "4", "5", "6", "8", "0"};

    // เก็บนิพจน์ฝั่งเดียว (LHS หรือ RHS) พร้อม Bitmask ของเบี้ยที่ใช้และค่าเศษส่วนจริง
    private static class Expr {
        final String[] tokens;       // ค่าที่ใช้งานจริง เช่น ["18", "÷", "3"]
        final int[] tileIndices;     // ดัชนีใน array รวม (0..rackSize-1 = เบี้ยในมือ, rackSize = เบี้ยบนกระดาน)
        final String[] chosenVals;   // ค่าที่เลือกให้เบี้ยพิเศษ (null ถ้าไม่ใช่เบี้ยพิเศษ)
        final int mask;              // bitmask ของเบี้ยที่ใช้
        final int rackCount;         // จำนวนเบี้ยในมือที่ใช้
        final int baseScore;         // ผลรวมแต้มหน้าเบี้ย
        final int boardPos;          // ตำแหน่งของเบี้ยบนกระดานในนิพจน์นี้ (-1 ถ้าไม่ได้ใช้)
        final long rationalKey;      // ค่าผลลัพธ์แบบเศษส่วนอย่างต่ำ

        Expr(String[] tokens, int[] tileIndices, String[] chosenVals, int mask,
             int rackCount, int baseScore, int boardPos, long rationalKey) {
            this.tokens = tokens;
            this.tileIndices = tileIndices;
            this.chosenVals = chosenVals;
            this.mask = mask;
            this.rackCount = rackCount;
            this.baseScore = baseScore;
            this.boardPos = boardPos;
            this.rationalKey = rationalKey;
        }
    }

    // สมการเต็มที่สร้างเสร็จแล้ว (ยังไม่ลงกระดาน)
    private static class EquationPlan {
        final String[] tokens;
        final int[] tileIndices;
        final String[] chosenVals;
        final int anchorPos;     // index ใน tokens ที่ตรงกับเบี้ยบนกระดาน (-1 สำหรับตาแรก)
        final int rackTilesUsed;
        final int baseScore;
        final String text;

        EquationPlan(String[] tokens, int[] tileIndices, String[] chosenVals,
                     int anchorPos, int rackTilesUsed, int baseScore, String text) {
            this.tokens = tokens;
            this.tileIndices = tileIndices;
            this.chosenVals = chosenVals;
            this.anchorPos = anchorPos;
            this.rackTilesUsed = rackTilesUsed;
            this.baseScore = baseScore;
            this.text = text;
        }
    }

    private static class AnchorSpot {
        final int r, c;
        final boolean isHorizontal;
        final String effectiveVal;
        final Tile boardTile;
        final int bonusPotential;

        AnchorSpot(int r, int c, boolean isHorizontal, String effectiveVal, Tile boardTile, int bonusPotential) {
            this.r = r;
            this.c = c;
            this.isHorizontal = isHorizontal;
            this.effectiveVal = effectiveVal;
            this.boardTile = boardTile;
            this.bonusPotential = bonusPotential;
        }
    }

    private static class CandidateMove {
        final List<PlacementRecord> placements;
        final List<String> chosenValues;
        final int rawScore;
        final double equity;
        final String eqText;

        CandidateMove(List<PlacementRecord> placements, List<String> chosenValues,
                      int rawScore, double equity, String eqText) {
            this.placements = placements;
            this.chosenValues = chosenValues;
            this.rawScore = rawScore;
            this.equity = equity;
            this.eqText = eqText;
        }
    }

    public HeuristicBot(String name, double epsilon) {
        this(name, epsilon, 80); // โหมด HeadlessSimulator (ไวแต่ยังฉลาด)
    }

    public HeuristicBot(String name, double epsilon, long timeBudgetMs) {
        super(name);
        this.epsilon = epsilon;
        this.timeBudgetMs = timeBudgetMs;
    }

    @Override
    public void makeMove(Board board, List<Tile> rack) {
        // ใช้ makeHeuristicMove แทน
    }

    public List<PlacementRecord> makeHeuristicMove(Board board, List<Tile> rack) {
        return makeHeuristicMove(board, rack, 20);
    }

    public List<PlacementRecord> makeHeuristicMove(Board board, List<Tile> rack, int tilesInBag) {
        if (rack.isEmpty()) return new ArrayList<>();

        long startTime = System.currentTimeMillis();
        long deadline = startTime + timeBudgetMs;
        boolean isFirstTurn = board.isEmpty();

        List<CandidateMove> allValidMoves = new ArrayList<>();
        CandidateMove bestBingo = null;

        // 1. สร้างนิพจน์จากเบี้ยในมือล้วนๆ ก่อน (ใช้ได้ทั้งตาแรก, ต่อผ่าน '=' บนกระดาน, และต่อหางสมการเดิม)
        int maxRackExprs = (timeBudgetMs >= 500) ? 10000 : 2500;
        Map<Long, List<Expr>> rackOnlyExprs = generateExpressions(rack, null, maxRackExprs, deadline);

        if (isFirstTurn) {
            // ตาแรก: สร้างสมการจากมือล้วนๆ แล้วเลื่อนทับจุด START (7,7) + ล่าช่อง 2P (7,3 / 7,11)
            List<EquationPlan> plans = buildEquationsFromMap(rack, null, rackOnlyExprs, deadline);
            for (EquationPlan plan : plans) {
                if (System.currentTimeMillis() > deadline) break;
                for (int offset = 0; offset < plan.tokens.length; offset++) {
                    int startC = 7 - offset;
                    CandidateMove mv = tryPlacePlan(board, rack, plan, 7, startC, true, -1, tilesInBag);
                    if (mv != null) {
                        allValidMoves.add(mv);
                        if (mv.placements.size() == 8 && (bestBingo == null || mv.rawScore > bestBingo.rawScore)) {
                            bestBingo = mv;
                        }
                    }
                }
            }
        } else {
            // 2. หาจุด Anchor บนกระดานทั้งหมด แล้วจัดลำดับจุดที่พาดช่อง 3E -> 2E -> 3P -> 2P ขึ้นก่อน!
            List<AnchorSpot> anchors = findPrioritizedAnchors(board);

            // จัดกลุ่ม Anchor ตามหน้าเบี้ย (เช่น '=' ทั้งหมด, '2' ทั้งหมด) เพื่อคำนวณสมการแค่ครั้งเดียวต่อหน้าเบี้ย
            Map<String, List<AnchorSpot>> grouped = new LinkedHashMap<>();
            for (AnchorSpot a : anchors) {
                grouped.computeIfAbsent(a.effectiveVal, k -> new ArrayList<>()).add(a);
            }

            // 3. ล่าสมการผ่าน Anchor (เรียงตามความคุ้มค่าของช่องโบนัสสูงสุดก่อน)
            int maxAnchorExprs = (timeBudgetMs >= 500) ? 7000 : 1800;
            for (Map.Entry<String, List<AnchorSpot>> entry : grouped.entrySet()) {
                if (System.currentTimeMillis() > deadline) break;

                List<AnchorSpot> spots = entry.getValue();
                Tile sampleBoardTile = spots.get(0).boardTile;
                List<EquationPlan> plans;

                if (entry.getKey().equals("=")) {
                    // ถ้าเบี้ยบนกระดานคือ '=' ใช้ rackOnlyExprs จับคู่ได้เลย (เร็วมากและหา Bingo ได้ทันที!)
                    plans = buildEquationsThroughBoardEquals(rack, rackOnlyExprs, deadline);
                } else {
                    Map<Long, List<Expr>> exprsWithAnchor = generateExpressions(rack, sampleBoardTile, maxAnchorExprs, deadline);
                    plans = buildEquationsFromMap(rack, sampleBoardTile, exprsWithAnchor, deadline);
                }

                // ลองเอาสมการที่ได้ไปทาบลงทุก Anchor ที่มีหน้าเบี้ยนี้ (ช่อง 3E/2E จะถูกทดสอบก่อน)
                for (AnchorSpot spot : spots) {
                    if (System.currentTimeMillis() > deadline) break;
                    int testedForSpot = 0;
                    for (EquationPlan plan : plans) {
                        if (++testedForSpot > 220) break;
                        int startR = spot.isHorizontal ? spot.r : spot.r - plan.anchorPos;
                        int startC = spot.isHorizontal ? spot.c - plan.anchorPos : spot.c;

                        CandidateMove mv = tryPlacePlan(board, rack, plan, startR, startC, spot.isHorizontal, plan.anchorPos, tilesInBag);
                        if (mv != null) {
                            allValidMoves.add(mv);
                            if (mv.placements.size() == 8 && (bestBingo == null || mv.rawScore > bestBingo.rawScore)) {
                                bestBingo = mv;
                            }
                        }
                    }
                }
            }

            // 4. ต่อหาง/ต่อหัวสมการที่มีอยู่แล้วบนกระดาน (เช่น 9=9 -> 9=9=18÷2 เพื่อกินช่อง 3E/2E)
            if (System.currentTimeMillis() < deadline) {
                searchEquationExtensions(board, rack, rackOnlyExprs, tilesInBag, allValidMoves);
                for (CandidateMove mv : allValidMoves) {
                    if (mv.placements.size() == 8 && (bestBingo == null || mv.rawScore > bestBingo.rawScore)) {
                        bestBingo = mv;
                    }
                }
            }
        }

        // --- ขั้นตอนตัดสินใจขั้นสุดท้าย: Bingo -> High Score + Equity -> Smart Swap ---
        CandidateMove selected = null;

        if (bestBingo != null) {
            selected = bestBingo;
        } else if (!allValidMoves.isEmpty()) {
            allValidMoves.sort((a, b) -> {
                // ให้ความสำคัญกับคะแนนจริง + คุณภาพมือ (Equity)
                int cmp = Double.compare(b.equity, a.equity);
                return (cmp != 0) ? cmp : Integer.compare(b.rawScore, a.rawScore);
            });

            CandidateMove best = allValidMoves.get(0);

            // เงื่อนไขเปลี่ยนเบี้ยแบบมีวินัย: เปลี่ยนเฉพาะเมื่อตาดีที่สุดยังแย่มาก (< 12 แต้ม) + มือเสียสมดุลจริง + ไม่ได้เพิ่งเปลี่ยนมา
            boolean rackBroken = isRackBroken(rack);
            boolean shouldSwap = (best.rawScore < 12) && rackBroken && (tilesInBag >= 8) && !lastTurnSwapped && !isFirstTurn;

            if (shouldSwap) {
                lastTurnSwapped = true;
                return new ArrayList<>();
            }

            if (epsilon > 0 && rnd.nextDouble() < epsilon) {
                int pool = Math.min(4, allValidMoves.size());
                selected = allValidMoves.get(rnd.nextInt(pool));
            } else {
                selected = best;
            }
        }

        if (selected == null) {
            lastTurnSwapped = true;
            return new ArrayList<>();
        }

        // วางเบี้ยจริงลงบนกระดาน
        lastTurnSwapped = false;
        for (int i = 0; i < selected.placements.size(); i++) {
            PlacementRecord p = selected.placements.get(i);
            p.tile.setChosenValue(selected.chosenValues.get(i));
            board.placeTile(p.row, p.col, p.tile);
            rack.remove(p.tile);
        }

        if (timeBudgetMs >= 500) {
            System.out.printf("🤖 Bot เลือกสมการ: %s (แต้ม: %d | ลง %d ตัว%s)%n",
                    selected.eqText, selected.rawScore, selected.placements.size(),
                    selected.placements.size() == 8 ? " 🎉 BINGO!" : "");
        }

        return selected.placements;
    }

    // =========================================================================
    // 1. EXPRESSION GENERATOR (Iterative Deepening Length 1..6 + Exact Fraction)
    // =========================================================================
    private Map<Long, List<Expr>> generateExpressions(List<Tile> rack, Tile boardTile, int maxExprs, long deadline) {
        int rackSize = rack.size();
        int totalTiles = rackSize + (boardTile != null ? 1 : 0);
        Tile[] pool = new Tile[totalTiles];
        for (int i = 0; i < rackSize; i++) pool[i] = rack.get(i);
        if (boardTile != null) pool[rackSize] = boardTile;

        Map<Long, List<Expr>> byValue = new HashMap<>();
        int[] countHolder = {0};

        // ค้นหาไล่ความยาว 1 -> 2 -> 3 -> 4 -> 5 -> 6 เพื่อให้สมการสั้น-กลางครบก่อน แล้วค่อยขยายหา Bingo
        int maxLen = (timeBudgetMs >= 500) ? 6 : 5;
        boolean[] used = new boolean[totalTiles];
        String[] tokBuf = new String[maxLen];
        int[] idxBuf = new int[maxLen];
        String[] chosenBuf = new String[maxLen];

        for (int targetLen = 1; targetLen <= maxLen; targetLen++) {
            if (countHolder[0] >= maxExprs || System.currentTimeMillis() > deadline) break;
            genExprDfs(pool, rackSize, boardTile != null, used,
                    0, targetLen, tokBuf, idxBuf, chosenBuf,
                    0, 0, 0, -1,
                    true, true, 0, false, false, false, false,
                    byValue, countHolder, maxExprs, deadline);
        }

        // เรียงนิพจน์ในแต่ละกลุ่มค่า: ใช้เบี้ยเยอะสุด & แต้มหน้าเบี้ยสูงขึ้นก่อน (ช่วยหา Bingo และแต้มใหญ่)
        for (List<Expr> list : byValue.values()) {
            list.sort((a, b) -> {
                int c = Integer.compare(b.rackCount, a.rackCount);
                if (c != 0) return c;
                return Integer.compare(b.baseScore, a.baseScore);
            });
            if (list.size() > 45) {
                list.subList(45, list.size()).clear();
            }
        }
        return byValue;
    }

    private void genExprDfs(Tile[] pool, int rackSize, boolean hasBoardTile, boolean[] used,
                            int depth, int targetLen, String[] tokBuf, int[] idxBuf, String[] chosenBuf,
                            int mask, int rackCount, int baseScore, int boardPos,
                            boolean lastWasOp, boolean atStart, int digitStreak,
                            boolean curTwoDigit, boolean curIsZero, boolean lastUnaryMinus, boolean lastDiv,
                            Map<Long, List<Expr>> byValue, int[] countHolder, int maxExprs, long deadline) {

        if (countHolder[0] >= maxExprs) return;
        if ((countHolder[0] & 255) == 0 && System.currentTimeMillis() > deadline) return;

        if (depth == targetLen) {
            if (lastWasOp) return; // ห้ามจบด้วยเครื่องหมาย
            long key = evaluateRational(tokBuf, targetLen);
            if (key == Long.MIN_VALUE) return;

            Expr expr = new Expr(
                    Arrays.copyOf(tokBuf, targetLen),
                    Arrays.copyOf(idxBuf, targetLen),
                    Arrays.copyOf(chosenBuf, targetLen),
                    mask, rackCount, baseScore, boardPos, key
            );
            byValue.computeIfAbsent(key, k -> new ArrayList<>()).add(expr);
            countHolder[0]++;
            return;
        }

        Set<String> seenRackFaces = new HashSet<>();
        for (int i = 0; i < pool.length; i++) {
            if (used[i]) continue;
            Tile t = pool[i];
            boolean isBoard = hasBoardTile && (i == rackSize);

            // ไม่เอา '=' มาสร้างนิพจน์ฝั่งเดียว (ยกเว้น Blank ที่อาจแทนตัวเลข/เครื่องหมาย)
            if (!isBoard && t.getType() == Tile.Type.EQUALS) continue;
            if (isBoard && t.getEffectiveValue().equals("=")) continue;

            if (!isBoard) {
                String face = t.getFaceValue();
                if (seenRackFaces.contains(face)) continue;
                seenRackFaces.add(face);
            }

            String[] choices = isBoard
                    ? new String[]{t.getEffectiveValue()}
                    : getExprChoices(t, targetLen, lastWasOp);

            for (String val : choices) {
                int[] ns = transitionExprSyntax(val, lastWasOp, atStart, digitStreak, curTwoDigit, curIsZero, lastUnaryMinus, lastDiv);
                if (ns == null) continue;

                // ถ้าเหลือช่องสุดท้าย (depth == targetLen - 1) ต้องจบด้วยตัวเลขเท่านั้น!
                if (depth == targetLen - 1 && ns[0] == 1) continue;

                used[i] = true;
                tokBuf[depth] = val;
                idxBuf[depth] = i;
                boolean isSpecial = !isBoard && (t.getType() == Tile.Type.BLANK || t.getFaceValue().equals("+/-")
                        || t.getFaceValue().equals("x/÷") || t.getFaceValue().equals("×/÷"));
                chosenBuf[depth] = isSpecial ? val : null;

                genExprDfs(pool, rackSize, hasBoardTile, used,
                        depth + 1, targetLen, tokBuf, idxBuf, chosenBuf,
                        mask | (1 << i),
                        isBoard ? rackCount : rackCount + 1,
                        baseScore + t.getScore(),
                        isBoard ? depth : boardPos,
                        ns[0] == 1, false, ns[1], ns[2] == 1, ns[3] == 1, ns[4] == 1, ns[5] == 1,
                        byValue, countHolder, maxExprs, deadline);

                used[i] = false;
                if (countHolder[0] >= maxExprs) return;
            }
        }
    }

    private String[] getExprChoices(Tile t, int targetLen, boolean lastWasOp) {
        String face = t.getFaceValue();
        if (face.equals("+/-")) return new String[]{"+", "-"};
        if (face.equals("x/÷") || face.equals("×/÷")) return new String[]{"x", "÷"};
        if (t.getType() == Tile.Type.BLANK || face.isEmpty()) {
            return (targetLen <= 3) ? BLANK_SHORT_CHOICES : BLANK_LONG_CHOICES;
        }
        return new String[]{face};
    }

    private int[] transitionExprSyntax(String val, boolean lastWasOp, boolean atStart,
                                       int digitStreak, boolean curTwoDigit, boolean curIsZero,
                                       boolean lastUnaryMinus, boolean lastDiv) {
        boolean isOp = val.equals("+") || val.equals("-") || val.equals("x") || val.equals("*") || val.equals("÷") || val.equals("/");
        if (isOp) {
            if (val.equals("-") && atStart && !lastUnaryMinus) {
                return new int[]{1, 0, 0, 0, 1, 0};
            }
            if (lastWasOp) return null;
            int nextDiv = (val.equals("÷") || val.equals("/")) ? 1 : 0;
            return new int[]{1, 0, 0, 0, 0, nextDiv};
        }

        // เป็นตัวเลข
        boolean isTwoDigit = val.length() >= 2;
        if (val.equals("0") && (lastUnaryMinus || lastDiv)) return null;

        if (digitStreak > 0) {
            if (curTwoDigit || isTwoDigit) return null;
            if (curIsZero) return null;
            if (digitStreak >= 3) return null;
        }

        int nextZero = (digitStreak == 0 && val.equals("0")) ? 1 : 0;
        return new int[]{0, digitStreak + 1, (curTwoDigit || isTwoDigit) ? 1 : 0, nextZero, 0, 0};
    }

    // คำนวณค่าแบบเศษส่วนอย่างต่ำ (แม่นยำ 100% ไม่เพี้ยนจาก double)
    private long evaluateRational(String[] tokens, int len) {
        long[] nums = new long[len];
        long[] dens = new long[len];
        char[] ops = new char[len];
        int numCount = 0;
        int opCount = 0;

        int i = 0;
        boolean negFirst = false;
        if (tokens[0].equals("-")) {
            negFirst = true;
            i = 1;
        }

        long curVal = 0;
        boolean buildingNum = false;
        for (; i < len; i++) {
            String tok = tokens[i];
            if (tok.equals("+") || tok.equals("-") || tok.equals("x") || tok.equals("*") || tok.equals("÷") || tok.equals("/")) {
                if (!buildingNum) return Long.MIN_VALUE;
                nums[numCount] = negFirst ? -curVal : curVal;
                dens[numCount] = 1;
                numCount++;
                negFirst = false;
                curVal = 0;
                buildingNum = false;
                ops[opCount++] = tok.charAt(0);
            } else {
                long d = Long.parseLong(tok);
                curVal = buildingNum ? (curVal * 10 + d) : d;
                buildingNum = true;
            }
        }
        if (!buildingNum) return Long.MIN_VALUE;
        nums[numCount] = negFirst ? -curVal : curVal;
        dens[numCount] = 1;
        numCount++;

        // 1. คูณและหารก่อน (ซ้ายไปขวา)
        for (int k = 0; k < opCount; k++) {
            char op = ops[k];
            if (op == 'x' || op == '*' || op == '÷' || op == '/') {
                long n1 = nums[k], d1 = dens[k];
                long n2 = nums[k + 1], d2 = dens[k + 1];
                long rn, rd;
                if (op == 'x' || op == '*') {
                    rn = n1 * n2;
                    rd = d1 * d2;
                } else {
                    if (n2 == 0) return Long.MIN_VALUE;
                    rn = n1 * d2;
                    rd = d1 * n2;
                }
                if (rd < 0) { rn = -rn; rd = -rd; }
                long g = gcd(Math.abs(rn), rd);
                rn /= g; rd /= g;
                if (Math.abs(rn) > 100_000_000L || rd > 1_000_000L) return Long.MIN_VALUE;

                nums[k] = rn;
                dens[k] = rd;
                for (int m = k + 1; m < numCount - 1; m++) {
                    nums[m] = nums[m + 1];
                    dens[m] = dens[m + 1];
                }
                for (int m = k; m < opCount - 1; m++) ops[m] = ops[m + 1];
                numCount--;
                opCount--;
                k--;
            }
        }

        // 2. บวกและลบ
        long rn = nums[0], rd = dens[0];
        for (int k = 0; k < opCount; k++) {
            long n2 = nums[k + 1], d2 = dens[k + 1];
            rn = (ops[k] == '+') ? (rn * d2 + n2 * rd) : (rn * d2 - n2 * rd);
            rd = rd * d2;
            long g = gcd(Math.abs(rn), rd);
            rn /= g; rd /= g;
            if (Math.abs(rn) > 100_000_000L || rd > 1_000_000L) return Long.MIN_VALUE;
        }

        return ((rn + 100_000_000L) << 21) | rd;
    }

    private long gcd(long a, long b) {
        while (b != 0) {
            long t = a % b;
            a = b;
            b = t;
        }
        return a == 0 ? 1 : a;
    }

    // =========================================================================
    // 2. MEET-IN-THE-MIDDLE: จับคู่ LHS = RHS (และ A = B = C) เพื่อล่า Bingo & แต้มใหญ่
    // =========================================================================
    private List<EquationPlan> buildEquationsFromMap(List<Tile> rack, Tile boardTile,
                                                     Map<Long, List<Expr>> byValue, long deadline) {
        int rackSize = rack.size();
        boolean needBoard = (boardTile != null);
        int boardBit = 1 << rackSize;

        // หา index ของเบี้ยที่ทำหน้าที่ '=' ได้ (เบี้ย '=' และ Blank)
        List<Integer> eqIndices = new ArrayList<>();
        boolean addedNormalEq = false;
        boolean addedBlankEq = false;
        for (int i = 0; i < rackSize; i++) {
            if (rack.get(i).getType() == Tile.Type.EQUALS && !addedNormalEq) {
                eqIndices.add(i);
                addedNormalEq = true;
            } else if (rack.get(i).getType() == Tile.Type.BLANK && !addedBlankEq) {
                eqIndices.add(i);
                addedBlankEq = true;
            }
        }
        if (eqIndices.isEmpty()) return Collections.emptyList();

        // เก็บ index ของ '=' ตัวที่ 2 (เผื่อทำสมการ 3 ฝั่ง A = B = C เพื่อลง Bingo!)
        int secondEqIdx = -1;
        for (int i = 0; i < rackSize; i++) {
            if (!eqIndices.contains(i) && rack.get(i).getType() == Tile.Type.EQUALS) {
                secondEqIdx = i;
                break;
            }
        }

        List<EquationPlan> plans = new ArrayList<>();
        Set<String> seenEqText = new HashSet<>();

        for (List<Expr> bucket : byValue.values()) {
            if (bucket.size() < 2) continue;
            if (System.currentTimeMillis() > deadline) break;

            int lim = Math.min(bucket.size(), 30);
            for (int eqIdx : eqIndices) {
                int eqBit = 1 << eqIdx;
                int eqPts = rack.get(eqIdx).getScore();
                String eqChosen = (rack.get(eqIdx).getType() == Tile.Type.BLANK) ? "=" : null;

                for (int i = 0; i < lim; i++) {
                    Expr e1 = bucket.get(i);
                    if ((e1.mask & eqBit) != 0) continue;

                    for (int j = i + 1; j < lim; j++) {
                        Expr e2 = bucket.get(j);
                        if ((e2.mask & eqBit) != 0) continue;
                        if ((e1.mask & e2.mask) != 0) continue;

                        int combined = e1.mask | e2.mask | eqBit;
                        if (needBoard && (combined & boardBit) == 0) continue;

                        int usedRack = e1.rackCount + e2.rackCount + 1;
                        int totalBase = e1.baseScore + e2.baseScore + eqPts;

                        // สร้างทั้ง 2 ด้าน: e1 = e2 และ e2 = e1 (เพื่อกลับด้านทับช่อง 3E/2E!)
                        addPlanIfUnique(plans, seenEqText, concatTwo(e1, eqIdx, eqChosen, e2, usedRack, totalBase));
                        addPlanIfUnique(plans, seenEqText, concatTwo(e2, eqIdx, eqChosen, e1, usedRack, totalBase));

                        // ถ้ามี '=' ตัวที่ 2 ลองต่อเป็น A = B = C เผื่อลง Bingo 8 ตัว!
                        if (secondEqIdx != -1 && usedRack <= rackSize - 2) {
                            int eq2Bit = 1 << secondEqIdx;
                            if ((combined & eq2Bit) == 0) {
                                for (int k = j + 1; k < Math.min(lim, 15); k++) {
                                    Expr e3 = bucket.get(k);
                                    if ((e3.mask & (combined | eq2Bit)) != 0) continue;
                                    int totalUsed = usedRack + e3.rackCount + 1;
                                    int base3 = totalBase + e3.baseScore + rack.get(secondEqIdx).getScore();
                                    addPlanIfUnique(plans, seenEqText, concatThree(e1, eqIdx, eqChosen, e2, secondEqIdx, e3, totalUsed, base3));
                                }
                            }
                        }
                    }
                }
            }
        }

        // เรียงให้ Bingo (ลง 8 ตัว) ขึ้นบนสุด ตามด้วยแต้มหน้าเบี้ยสูงและจำนวนเบี้ยเยอะ
        plans.sort((a, b) -> {
            int bingoCmp = Boolean.compare(b.rackTilesUsed == 8, a.rackTilesUsed == 8);
            if (bingoCmp != 0) return bingoCmp;
            int scoreCmp = Integer.compare(b.baseScore + b.rackTilesUsed * 2, a.baseScore + a.rackTilesUsed * 2);
            return scoreCmp;
        });

        return plans;
    }

    // กรณีพิเศษ: เบี้ยบนกระดานคือ '=' (ใช้เบี้ยในมือทั้ง 2 ฝั่งได้เลย หา Bingo โคตรไว)
    private List<EquationPlan> buildEquationsThroughBoardEquals(List<Tile> rack, Map<Long, List<Expr>> rackExprs, long deadline) {
        int boardIdx = rack.size();
        List<EquationPlan> plans = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        for (List<Expr> bucket : rackExprs.values()) {
            if (bucket.size() < 2) continue;
            if (System.currentTimeMillis() > deadline) break;

            int lim = Math.min(bucket.size(), 30);
            for (int i = 0; i < lim; i++) {
                Expr e1 = bucket.get(i);
                for (int j = i + 1; j < lim; j++) {
                    Expr e2 = bucket.get(j);
                    if ((e1.mask & e2.mask) != 0) continue;

                    int usedRack = e1.rackCount + e2.rackCount;
                    int totalBase = e1.baseScore + e2.baseScore + 1;
                    addPlanIfUnique(plans, seen, concatTwoBoardEq(e1, boardIdx, e2, usedRack, totalBase));
                    addPlanIfUnique(plans, seen, concatTwoBoardEq(e2, boardIdx, e1, usedRack, totalBase));
                }
            }
        }

        plans.sort((a, b) -> {
            int bingoCmp = Boolean.compare(b.rackTilesUsed == 8, a.rackTilesUsed == 8);
            if (bingoCmp != 0) return bingoCmp;
            return Integer.compare(b.baseScore + b.rackTilesUsed * 2, a.baseScore + a.rackTilesUsed * 2);
        });
        return plans;
    }

    private EquationPlan concatTwo(Expr left, int eqIdx, String eqChosen, Expr right, int rackUsed, int baseScore) {
        int n1 = left.tokens.length, n2 = right.tokens.length;
        int len = n1 + 1 + n2;
        String[] toks = new String[len];
        int[] idxs = new int[len];
        String[] chs = new String[len];

        System.arraycopy(left.tokens, 0, toks, 0, n1);
        System.arraycopy(left.tileIndices, 0, idxs, 0, n1);
        System.arraycopy(left.chosenVals, 0, chs, 0, n1);

        toks[n1] = "=";
        idxs[n1] = eqIdx;
        chs[n1] = eqChosen;

        System.arraycopy(right.tokens, 0, toks, n1 + 1, n2);
        System.arraycopy(right.tileIndices, 0, idxs, n1 + 1, n2);
        System.arraycopy(right.chosenVals, 0, chs, n1 + 1, n2);

        int anchorPos = (left.boardPos >= 0) ? left.boardPos : (right.boardPos >= 0 ? n1 + 1 + right.boardPos : -1);
        StringBuilder sb = new StringBuilder();
        for (String s : toks) sb.append(s);
        return new EquationPlan(toks, idxs, chs, anchorPos, rackUsed, baseScore, sb.toString());
    }

    private EquationPlan concatTwoBoardEq(Expr left, int boardIdx, Expr right, int rackUsed, int baseScore) {
        int n1 = left.tokens.length, n2 = right.tokens.length;
        int len = n1 + 1 + n2;
        String[] toks = new String[len];
        int[] idxs = new int[len];
        String[] chs = new String[len];

        System.arraycopy(left.tokens, 0, toks, 0, n1);
        System.arraycopy(left.tileIndices, 0, idxs, 0, n1);
        System.arraycopy(left.chosenVals, 0, chs, 0, n1);

        toks[n1] = "=";
        idxs[n1] = boardIdx;
        chs[n1] = null;

        System.arraycopy(right.tokens, 0, toks, n1 + 1, n2);
        System.arraycopy(right.tileIndices, 0, idxs, n1 + 1, n2);
        System.arraycopy(right.chosenVals, 0, chs, n1 + 1, n2);

        StringBuilder sb = new StringBuilder();
        for (String s : toks) sb.append(s);
        return new EquationPlan(toks, idxs, chs, n1, rackUsed, baseScore, sb.toString());
    }

    private EquationPlan concatThree(Expr e1, int eq1Idx, String eq1Chosen, Expr e2, int eq2Idx, Expr e3, int rackUsed, int baseScore) {
        int n1 = e1.tokens.length, n2 = e2.tokens.length, n3 = e3.tokens.length;
        int len = n1 + 1 + n2 + 1 + n3;
        String[] toks = new String[len];
        int[] idxs = new int[len];
        String[] chs = new String[len];

        System.arraycopy(e1.tokens, 0, toks, 0, n1);
        System.arraycopy(e1.tileIndices, 0, idxs, 0, n1);
        System.arraycopy(e1.chosenVals, 0, chs, 0, n1);
        toks[n1] = "="; idxs[n1] = eq1Idx; chs[n1] = eq1Chosen;

        int off2 = n1 + 1;
        System.arraycopy(e2.tokens, 0, toks, off2, n2);
        System.arraycopy(e2.tileIndices, 0, idxs, off2, n2);
        System.arraycopy(e2.chosenVals, 0, chs, off2, n2);
        toks[off2 + n2] = "="; idxs[off2 + n2] = eq2Idx; chs[off2 + n2] = null;

        int off3 = off2 + n2 + 1;
        System.arraycopy(e3.tokens, 0, toks, off3, n3);
        System.arraycopy(e3.tileIndices, 0, idxs, off3, n3);
        System.arraycopy(e3.chosenVals, 0, chs, off3, n3);

        int anchorPos = (e1.boardPos >= 0) ? e1.boardPos
                : (e2.boardPos >= 0 ? off2 + e2.boardPos
                : (e3.boardPos >= 0 ? off3 + e3.boardPos : -1));
        StringBuilder sb = new StringBuilder();
        for (String s : toks) sb.append(s);
        return new EquationPlan(toks, idxs, chs, anchorPos, rackUsed, baseScore, sb.toString());
    }

    private void addPlanIfUnique(List<EquationPlan> plans, Set<String> seen, EquationPlan plan) {
        String key = plan.text + "@" + plan.anchorPos;
        if (seen.add(key)) plans.add(plan);
    }

    // =========================================================================
    // 3. BOARD ANCHOR FINDER (เรียงช่องโบนัส 3E -> 2E -> 3P -> 2P ก่อน!)
    // =========================================================================
    private List<AnchorSpot> findPrioritizedAnchors(Board board) {
        List<AnchorSpot> list = new ArrayList<>();
        for (int r = 0; r < 15; r++) {
            for (int c = 0; c < 15; c++) {
                if (board.isEmpty(r, c)) continue;
                Tile t = board.getTileAt(r, c);
                String val = t.getEffectiveValue();
                if (val == null || val.isEmpty()) continue;

                // แนวนอนผ่าน (r,c) ได้เมื่อซ้ายและขวาของมันยังว่าง (ไม่ได้อยู่ในเส้นแนวนอนเดิม)
                if ((c == 0 || board.isEmpty(r, c - 1)) && (c == 14 || board.isEmpty(r, c + 1))) {
                    int pot = calcLineBonusPotential(board, r, c, true);
                    if (pot > 0) list.add(new AnchorSpot(r, c, true, val, t, pot));
                }
                // แนวตั้งผ่าน (r,c) ได้เมื่อบนและล่างของมันยังว่าง
                if ((r == 0 || board.isEmpty(r - 1, c)) && (r == 14 || board.isEmpty(r + 1, c))) {
                    int pot = calcLineBonusPotential(board, r, c, false);
                    if (pot > 0) list.add(new AnchorSpot(r, c, false, val, t, pot));
                }
            }
        }
        list.sort((a, b) -> Integer.compare(b.bonusPotential, a.bonusPotential));
        return list;
    }

    // คำนวณว่าแนวของ Anchor นี้เอื้อมถึงช่อง 3E / 2E / 3P / 2P มากแค่ไหน
    private int calcLineBonusPotential(Board board, int ar, int ac, boolean isHoriz) {
        int score = 1;
        int openCells = 0;

        for (int dir : new int[]{-1, 1}) {
            for (int step = 1; step <= 7; step++) {
                int r = isHoriz ? ar : ar + dir * step;
                int c = isHoriz ? ac + dir * step : ac;
                if (r < 0 || r >= 15 || c < 0 || c >= 15) break;
                if (!board.isEmpty(r, c)) break;

                openCells++;
                CellType ct = board.getCellType(r, c);
                if (ct == CellType.TRIPLE_EQUATIONS) score += 120;
                else if (ct == CellType.DOUBLE_EQUATIONS) score += 55;
                else if (ct == CellType.TRIPLE_PIECE) score += 25;
                else if (ct == CellType.DOUBLE_PIECE) score += 12;
            }
        }
        return (openCells >= 2) ? score : 0;
    }

    // =========================================================================
    // 4. ทดลองวางสมการลงกระดาน + คำนวณแต้มจริงจาก ScoreCalculator
    // =========================================================================
    private CandidateMove tryPlacePlan(Board board, List<Tile> rack, EquationPlan plan,
                                       int startR, int startC, boolean isHoriz, int anchorPos, int tilesInBag) {
        int len = plan.tokens.length;
        int endR = isHoriz ? startR : startR + len - 1;
        int endC = isHoriz ? startC + len - 1 : startC;

        if (startR < 0 || startC < 0 || endR >= 15 || endC >= 15) return null;

        // ช่องก่อนเริ่มและช่องหลังจบสมการต้องว่าง (กันชนสมการอื่นจนเพี้ยน)
        int beforeR = isHoriz ? startR : startR - 1;
        int beforeC = isHoriz ? startC - 1 : startC;
        if (beforeR >= 0 && beforeC >= 0 && !board.isEmpty(beforeR, beforeC)) return null;

        int afterR = isHoriz ? endR : endR + 1;
        int afterC = isHoriz ? endC + 1 : endC;
        if (afterR < 15 && afterC < 15 && !board.isEmpty(afterR, afterC)) return null;

        // เช็กทุกช่องก่อนวางจริง (Fast Reject ในระดับนาโนวินาที)
        boolean needsCrossCheck = false;
        for (int k = 0; k < len; k++) {
            if (k == anchorPos) continue;
            int r = isHoriz ? startR : startR + k;
            int c = isHoriz ? startC + k : startC;
            if (!board.isEmpty(r, c)) return null;

            if (hasPerpNeighbor(board, r, c, isHoriz)) {
                needsCrossCheck = true;
            }
        }

        // วางจำลองลงกระดาน
        List<PlacementRecord> placements = new ArrayList<>(plan.rackTilesUsed);
        List<String> chosenVals = new ArrayList<>(plan.rackTilesUsed);
        for (int k = 0; k < len; k++) {
            if (k == anchorPos) continue;
            int r = isHoriz ? startR : startR + k;
            int c = isHoriz ? startC + k : startC;
            Tile t = rack.get(plan.tileIndices[k]);
            String ch = plan.chosenVals[k];

            t.setChosenValue(ch);
            board.placeTile(r, c, t);
            placements.add(new PlacementRecord(r, c, t));
            chosenVals.add(ch);
        }

        CandidateMove result = null;
        boolean valid = !needsCrossCheck || validatePerpLines(board, placements, isHoriz);
        if (valid && EquationValidator.isValid(board)) {
            int rawScore = ScoreCalculator.calculateScore(placements, board);
            double leave = evaluateRackLeave(rack, placements);
            double endgameBonus = (tilesInBag == 0 && placements.size() == rack.size()) ? 25.0 : 0.0;
            double equity = rawScore + leave + endgameBonus;
            result = new CandidateMove(placements, chosenVals, rawScore, equity, plan.text);
        }

        // ยกเลิกเบี้ยที่วางจำลอง
        for (PlacementRecord p : placements) {
            board.placeTile(p.row, p.col, null);
            p.tile.setChosenValue(null);
        }
        return result;
    }

    // ตรวจเฉพาะเส้นแนวตั้งฉากที่ถูกกระทบ
    private boolean validatePerpLines(Board board, List<PlacementRecord> placements, boolean mainIsHoriz) {
        for (PlacementRecord p : placements) {
            if (!hasPerpNeighbor(board, p.row, p.col, mainIsHoriz)) continue;
            StringBuilder sb = new StringBuilder();
            int count = 0;
            if (mainIsHoriz) {
                int r = p.row;
                while (r > 0 && !board.isEmpty(r - 1, p.col)) r--;
                while (r < 15 && !board.isEmpty(r, p.col)) {
                    sb.append(board.getTileAt(r, p.col).getEffectiveValue());
                    count++;
                    r++;
                }
            } else {
                int c = p.col;
                while (c > 0 && !board.isEmpty(p.row, c - 1)) c--;
                while (c < 15 && !board.isEmpty(p.row, c)) {
                    sb.append(board.getTileAt(p.row, c).getEffectiveValue());
                    count++;
                    c++;
                }
            }
            if (count > 1) {
                String eq = sb.toString();
                if (!eq.contains("=") || !EquationValidator.isValidEquation(eq)) return false;
            }
        }
        return true;
    }

    // =========================================================================
    // 5. ต่อหัว/ต่อท้ายสมการเดิมบนกระดาน (เช่น 9=9 -> 9=9=18÷2 เพื่อกิน 3E/2E)
    // =========================================================================
    private void searchEquationExtensions(Board board, List<Tile> rack, Map<Long, List<Expr>> rackExprs,
                                          int tilesInBag, List<CandidateMove> outMoves) {
        int eqIdx = -1;
        for (int i = 0; i < rack.size(); i++) {
            if (rack.get(i).getType() == Tile.Type.EQUALS) { eqIdx = i; break; }
        }
        if (eqIdx == -1) return;
        int eqBit = 1 << eqIdx;

        // สแกนหาเส้นสมการที่มีอยู่แล้วบนกระดานทั้งแนวนอนและแนวตั้ง
        for (boolean isHoriz : new boolean[]{true, false}) {
            for (int fixed = 0; fixed < 15; fixed++) {
                int i = 0;
                while (i < 15) {
                    int r = isHoriz ? fixed : i;
                    int c = isHoriz ? i : fixed;
                    if (board.isEmpty(r, c)) { i++; continue; }

                    int start = i;
                    List<String> firstSide = new ArrayList<>();
                    boolean foundEq = false;
                    while (i < 15 && !board.isEmpty(isHoriz ? fixed : i, isHoriz ? i : fixed)) {
                        String v = board.getTileAt(isHoriz ? fixed : i, isHoriz ? i : fixed).getEffectiveValue();
                        if (v.equals("=")) foundEq = true;
                        else if (!foundEq) firstSide.add(v);
                        i++;
                    }
                    int end = i - 1;
                    if (!foundEq || firstSide.isEmpty() || (end - start + 1) < 3) continue;

                    long targetKey = evaluateRational(firstSide.toArray(new String[0]), firstSide.size());
                    List<Expr> matches = rackExprs.get(targetKey);
                    if (matches == null) continue;

                    int tried = 0;
                    for (Expr expr : matches) {
                        if ((expr.mask & eqBit) != 0) continue;
                        if (++tried > 12) break;

                        // ลองต่อด้านท้าย: [สมการเดิม] + "=" + [expr]
                        tryExtend(board, rack, isHoriz, fixed, end + 1, true, eqIdx, expr, tilesInBag, outMoves);
                        // ลองต่อด้านหัว: [expr] + "=" + [สมการเดิม]
                        tryExtend(board, rack, isHoriz, fixed, start - expr.tokens.length - 1, false, eqIdx, expr, tilesInBag, outMoves);
                    }
                }
            }
        }
    }

    private void tryExtend(Board board, List<Tile> rack, boolean isHoriz, int fixed, int startPos,
                           boolean isSuffix, int eqIdx, Expr expr, int tilesInBag, List<CandidateMove> outMoves) {
        int len = expr.tokens.length + 1;
        if (startPos < 0 || startPos + len > 15) return;

        // ช่องที่ต่อต้องว่างทั้งหมด และปลายสุดด้านนอกต้องว่าง
        int outerCheck = isSuffix ? (startPos + len) : (startPos - 1);
        if (outerCheck >= 0 && outerCheck < 15) {
            int or = isHoriz ? fixed : outerCheck;
            int oc = isHoriz ? outerCheck : fixed;
            if (!board.isEmpty(or, oc)) return;
        }
        for (int k = 0; k < len; k++) {
            int r = isHoriz ? fixed : startPos + k;
            int c = isHoriz ? startPos + k : fixed;
            if (!board.isEmpty(r, c)) return;
        }

        List<PlacementRecord> placements = new ArrayList<>(len);
        List<String> chosenVals = new ArrayList<>(len);
        StringBuilder preview = new StringBuilder(isSuffix ? "...=" : "");

        for (int k = 0; k < len; k++) {
            int r = isHoriz ? fixed : startPos + k;
            int c = isHoriz ? startPos + k : fixed;
            Tile t;
            String ch;
            if ((isSuffix && k == 0) || (!isSuffix && k == len - 1)) {
                t = rack.get(eqIdx);
                ch = null;
            } else {
                int ek = isSuffix ? (k - 1) : k;
                t = rack.get(expr.tileIndices[ek]);
                ch = expr.chosenVals[ek];
                preview.append(expr.tokens[ek]);
            }
            t.setChosenValue(ch);
            board.placeTile(r, c, t);
            placements.add(new PlacementRecord(r, c, t));
            chosenVals.add(ch);
        }
        if (!isSuffix) preview.append("=...");

        if (EquationValidator.isValid(board)) {
            int rawScore = ScoreCalculator.calculateScore(placements, board);
            double leave = evaluateRackLeave(rack, placements);
            double endgameBonus = (tilesInBag == 0 && placements.size() == rack.size()) ? 25.0 : 0.0;
            outMoves.add(new CandidateMove(placements, chosenVals, rawScore, rawScore + leave + endgameBonus, preview.toString()));
        }

        for (PlacementRecord p : placements) {
            board.placeTile(p.row, p.col, null);
            p.tile.setChosenValue(null);
        }
    }

    // =========================================================================
    // 6. RACK EVALUATION & SMART SWAP
    // =========================================================================
    private boolean isRackBroken(List<Tile> rack) {
        int nums = 0, ops = 0, eqs = 0, blanks = 0;
        for (Tile t : rack) {
            if (t.getType() == Tile.Type.BLANK) blanks++;
            else if (t.getType() == Tile.Type.EQUALS) eqs++;
            else if (t.getType() == Tile.Type.OPERATOR) ops++;
            else nums++;
        }
        if (blanks > 0) return false; // มี Blank ถือว่ามือไม่พัง
        if (eqs == 0 && nums > 0) return true;
        if (nums == 0 || (ops == 0 && nums >= 5)) return true;
        return false;
    }

    private double evaluateRackLeave(List<Tile> rack, List<PlacementRecord> placed) {
        Set<Tile> placedSet = new HashSet<>();
        for (PlacementRecord p : placed) placedSet.add(p.tile);

        int nums = 0, ops = 0, eqs = 0, blanks = 0, heavy = 0;
        Map<String, Integer> counts = new HashMap<>();

        for (Tile t : rack) {
            if (placedSet.contains(t)) continue;
            counts.merge(t.getFaceValue(), 1, Integer::sum);

            if (t.getType() == Tile.Type.BLANK) blanks++;
            else if (t.getType() == Tile.Type.EQUALS) eqs++;
            else if (t.getType() == Tile.Type.OPERATOR) ops++;
            else {
                nums++;
                if (t.getScore() >= 5) heavy++;
            }
        }

        double score = blanks * 10.0;
        if (eqs == 1 || eqs == 2) score += 3.5;
        else if (eqs == 0 && (nums + ops > 0)) score -= 5.0;
        else if (eqs >= 3) score -= (eqs - 2) * 2.5;

        if (nums == 0 && ops > 0) score -= 6.0;
        if (ops == 0 && nums > 1) score -= 5.0;

        score -= heavy * 1.5;
        for (int c : counts.values()) {
            if (c > 1) score -= (c - 1) * 1.5;
        }
        return score;
    }

    public List<Integer> chooseTilesToSwap(List<Tile> rack) {
        boolean[] keep = new boolean[rack.size()];
        int keptEq = 0, keptOp = 0, keptNum = 0;
        Set<String> keptFaces = new HashSet<>();

        for (int i = 0; i < rack.size(); i++) {
            if (rack.get(i).getType() == Tile.Type.BLANK) keep[i] = true;
        }
        for (int i = 0; i < rack.size(); i++) {
            if (rack.get(i).getType() == Tile.Type.EQUALS && keptEq < 2) {
                keep[i] = true; keptEq++;
            }
        }
        for (int i = 0; i < rack.size(); i++) {
            String f = rack.get(i).getFaceValue();
            if ((f.equals("+/-") || f.equals("x/÷") || f.equals("×/÷")) && keptOp < 2) {
                keep[i] = true; keptOp++; keptFaces.add(f);
            }
        }
        for (int i = 0; i < rack.size(); i++) {
            Tile t = rack.get(i);
            if (!keep[i] && t.getType() == Tile.Type.OPERATOR && keptOp < 3 && !keptFaces.contains(t.getFaceValue())) {
                keep[i] = true; keptOp++; keptFaces.add(t.getFaceValue());
            }
        }
        for (int i = 0; i < rack.size(); i++) {
            Tile t = rack.get(i);
            String f = t.getFaceValue();
            if (!keep[i] && t.getType() == Tile.Type.NUMBER && keptNum < 3) {
                if (f.length() == 1 && !f.equals("0") && !keptFaces.contains(f)) {
                    keep[i] = true; keptNum++; keptFaces.add(f);
                }
            }
        }

        List<Integer> swapIndices = new ArrayList<>();
        for (int i = 0; i < rack.size(); i++) {
            if (!keep[i]) swapIndices.add(i);
        }
        if (swapIndices.isEmpty()) {
            for (int i = 0; i < rack.size() && swapIndices.size() < 3; i++) {
                if (rack.get(i).getType() != Tile.Type.BLANK && rack.get(i).getType() != Tile.Type.EQUALS) {
                    swapIndices.add(i);
                }
            }
            if (swapIndices.isEmpty() && !rack.isEmpty()) swapIndices.add(0);
        }
        return swapIndices;
    }

    private boolean hasPerpNeighbor(Board board, int r, int c, boolean mainIsHoriz) {
        if (mainIsHoriz) {
            return (r > 0 && !board.isEmpty(r - 1, c)) || (r < 14 && !board.isEmpty(r + 1, c));
        } else {
            return (c > 0 && !board.isEmpty(r, c - 1)) || (c < 14 && !board.isEmpty(r, c + 1));
        }
    }
}