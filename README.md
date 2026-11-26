# A-Math AI Studio (v1.0)

An end-to-end **A-Math (mathematical crossword) game engine, heuristic AI bot, and real-time coaching studio** built with JavaFX and LightGBM. Designed as a competitive training platform inspired by Chess.com's Game Review, featuring live win-probability tracking, move grading, and statistical A/B testing.

![A-Math AI Studio](docs/studio-preview.png)

---

## Key Features

### 1. Game Engine & Competitive Bot (`HeuristicBot V1`)
* **Full A-Math Ruleset:** Validates multi-directional equations, handles special tiles (`BLANK`, `+/-`, `x/÷`), calculates board multipliers (`2P`, `3P`, `2E`, `3E`, 4x double-`2E`), Bingo bonuses (`+40`), tile exchange rules, and official endgame rack penalties.
* **Strategic 1-Ply Search:** Balances raw score against rack-leave synergy (operator/equals balance, duplicate penalties, blank conservation) and defensive board exposure (`3E`/`2E` adjacency penalties).
* **Benchmark Performance:** Averages **~427.5 pts/game** and **~2.74 Bingos/game** at a 200ms time budget (1,500ms in live play).

### 2. Machine Learning Win-Probability Engine (`WinProbEvaluator`)
* **Self-Play Dataset:** Trained a **LightGBM** binary classifier on **5,000 bot self-play games** using **24 engineered features** covering game phase, score differential, first-player tempo (~53.4% baseline win rate), rack-leave composition, and exposed multiplier cells (`ROC-AUC: 0.8910`).
* **Zero-Dependency Pure-Java Inference:** Directly parses `models/win_prob_lgbm.txt` (**293 decision trees**) in native Java without ONNX Runtime or Python bridge overhead, achieving **< 0.1 ms latency per evaluation**.

### 3. Real-Time AI Coach (`MoveCoach`)
* Evaluates every player turn (`PLAY`, `EXCHANGE`, `PASS`) asynchronously on a background thread against `HeuristicBot V1`.
* Assigns 6-tier move grades (`BEST`, `EXCELLENT`, `GOOD`, `INACCURACY`, `MISTAKE`, `BLUNDER`), computes **Win% delta**, and provides actionable feedback across 4 strategic axes: missed Bingos/raw score, premature Blank usage, defensive `3E`/`2E` exposure, and exchange timing.
* Includes an interactive **Show AI Best Move** ghost overlay directly on the 15×15 board.

### 4. Dark Slate Studio UI (JavaFX)
* **3-Zone Training Layout:**
  * **Left:** Real-time **Pro Tile Tracker** counting unseen tiles (`Bag + Bot Rack`) grouped by single digits, double digits, and operators/specials.
  * **Center:** Live **Vertical Eval Bar**, 15×15 board with coordinates, drag-and-drop rack, and ergonomic action dock.
  * **Right:** Scoreboard, interactive **Chess.com-style Advantage Graph** (hoverable turn-by-turn Win% with color-coded grade markers), AI Coach panel, and move log.

---

## Experimental Validation: Paired-Seed A/B Testing (`BotArena`)

To test whether TreeSHAP feature importances from the LightGBM model could improve the bot's hand-crafted rack-leave heuristic, I built a multi-threaded **Paired-Seed A/B Testing Arena** (150 tile-bag seeds × 2 swapped sides = **300 games per run**) to eliminate first-mover bias.

| Iteration | Changes Tested (vs. V1 Baseline) | V2 Avg Score | V1 Avg Score | Avg Spread | Paired t-stat | Outcome |
| :--- | :--- | :---: | :---: | :---: | :---: | :--- |
| **V2.0** | Full TreeSHAP-derived weights (7 parameters) | 420.25 | 428.20 | `-7.94 pts` | `-1.44` | V1 ahead (V2 over-penalized Blanks & hurt Bingo rate) |
| **V2.1** | Ablation: V1 base + Endgame mode + Double-Blank + Mul/Div fix | 425.33 | 427.39 | `-2.06 pts` | `-0.67` | Statistically tied (fixed-value endgame penalty too harsh) |
| **V2.2** | Proportional endgame dead-rack penalty + mild Mul/Div fix | 425.92 | 427.52 | `-1.60 pts` | `-0.54` | Statistically tied (`149 vs 151` wins) |

**Key Takeaway:** Offline TreeSHAP weights suffered from **selection bias** in the self-play logs (V1 only kept suboptimal leaves when the rest of the rack was exceptionally strong). Controlled ablation confirmed that **V1 is already near the 1-ply heuristic ceiling**, so V1 was locked as the v1.0 production engine.

---

## Project Structure

```text
Amath-AI/
├── models/
│   └── win_prob_lgbm.txt          # Trained LightGBM model (293 trees)
├── src/main/java/com/wachirawit/amath/
│   ├── model/                     # Board, Tile, TilePool, Player, CellType
│   ├── engine/                    # EquationValidator, ScoreCalculator
│   ├── ai/
│   │   ├── BaseBot.java
│   │   ├── HeuristicBot.java      # Core 1-ply search & rack-leave heuristic
│   │   ├── WinProbEvaluator.java  # Pure-Java LightGBM inference engine
│   │   ├── MoveCoach.java         # Turn grading, Win% delta & strategic feedback
│   │   └── BotArena.java          # Multi-threaded Paired-Seed A/B test harness
│   └── ui/
│       ├── GameController.java    # Game state, snapshots, eval history & tile tracker
│       └── MainView.java          # JavaFX Dark Slate Studio UI
└── build.gradle 
```