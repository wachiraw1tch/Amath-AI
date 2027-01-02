# A-Math Studio (v2.0)

An end-to-end **A-Math (mathematical crossword) AI engine, real-time ML coaching studio, and tactical puzzle trainer** built with Java 24, Javalin 6, LightGBM, and React + TypeScript. Features three distinct AI opponents, live win-probability evaluation, 8,208 self-play tactical puzzles, and both a modern full-stack Web Studio and an offline JavaFX desktop client sharing the same core engine.

![CI](https://github.com/wachiraw1tch/Amath-AI/actions/workflows/ci.yml/badge.svg)
![Java 24](https://img.shields.io/badge/Java-24-ED8B00?logo=openjdk&logoColor=white)
![Javalin 6](https://img.shields.io/badge/Javalin-6.6-009688)
![LightGBM](https://img.shields.io/badge/LightGBM-Pure--Java%20Inference-1D6B45)
![React 19](https://img.shields.io/badge/React-19-61DAFB?logo=react&logoColor=black)
![TypeScript](https://img.shields.io/badge/TypeScript-5.7-3178C6?logo=typescript&logoColor=white)
![Vite 6](https://img.shields.io/badge/Vite-6-646CFF?logo=vite&logoColor=white)
![Tailwind CSS 4](https://img.shields.io/badge/Tailwind%20CSS-4-06B6D4?logo=tailwindcss&logoColor=white)

---
## Live Demo
**Play online:** [amath-ai.vercel.app](https://amath-ai.vercel.app/)
> *Note: The Java 24 + LightGBM backend is hosted on Render's free tier — the first request after inactivity may take ~30–50 seconds to wake up.*


## Screenshots


### Game Studio (Board, Eval Bar & Live AI Coach)
![Game Studio](docs/screenshot-game-studio.png)

### Start Screen & Engine Roster
![Start Screen](docs/screenshot-start.png)

### Puzzle Trainer (8,208 Positions)
![Puzzle Trainer](docs/screenshot-puzzle-trainer.png)


---

## Core Features

### 1. Three Distinct AI Engines

| Engine | Class | Accent | Playstyle & Search Architecture |
| :--- | :--- | :---: | :--- |
| **Abacus 1.0** | `HeuristicBot` | Slate (`#455A64`) | **Classic Fast** — 1-ply heuristic search balancing raw score, rack-leave synergy, and multiplier exposure (~15 ms/turn). Frozen V1 baseline. |
| **Orca 1.0** | `OrcaBot` | Ocean Teal (`#00695C`) | **Defensive Control** — Anti-`3E`/`2E` board lockdown with score-lead scaling, downside-aware **2-Ply CVaR Monte Carlo** simming, and exact endgame solving. |
| **Taipan 2.0** | `BotV2` | Crimson (`#C62828`) | **Balanced Pro** — `MoveGeneratorV2` + `MoveEvaluatorV2` (**LightGBM** 36-feature win-probability model + low-score `3E`/`2E` & `=` blunder guards) + **48-rollout CRN 3-Ply Monte Carlo Sim** + **Exact Alpha-Beta `EndgameSolver`** (`bag == 0`). |

- **Zero-Dependency ML Inference (`WinProbEvaluator`):** Loads `models/win_prob_lgbm.txt` (**544 decision trees** trained on **5,497 V2 self-play games / 147,702 turns**, **36 domain features**, 5-fold `GroupKFold` OOF ROC-AUC **`0.9202`**) directly in pure Java at **`0.029 ms` (`< 0.1 ms`)** per evaluation, verified to `< 1e-15` Python-to-Java parity.
- **Exact Endgame Solver (`EndgameSolver`):** Activates when `tilesInBag == 0` (perfect information: unseen tiles = exact opponent rack), running depth-limited Alpha-Beta minimax with rack-out bonuses and remaining-tile penalties within a strict `350–400 ms` budget.

#### Paired-Seed Arena Benchmarks (`BotArena` — 100 Paired Seeds / 200 Games per Matchup)

| Matchup (Side A vs Side B) | W / L / D | Win Rate | Avg For / Against | Avg Spread | Paired t-stat | Avg Think (A / B) | Avg Rollouts |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **Taipan 2.0 vs Abacus 1.0** | **124 / 74 / 0** | **62.63%** | 441.9 / 410.3 | **+31.62 pts** | **`+4.15`** | 67.1 / 21.4 ms | 48.0 |
| **Taipan 2.0 vs Orca 1.0** | **102 / 98 / 0** | **51.00%** | 425.5 / 407.7 | **+17.75 pts** | **`+2.24`** | 53.3 / 37.4 ms | 48.0 |

### 2. Live AI Coach & Match Telemetry
- **Real-Time Win-Chance Eval Bar & Momentum Chart:** Tracks turn-by-turn player win probability across the match and renders a post-game **Match Momentum** sparkline with Peak Win Chance and dynamic Coach Takeaway.
- **Turn-by-Turn Move Grading (`MoveCoach`):** Evaluates `PLAY`, `EXCHANGE`, and `PASS` moves asynchronously, assigning move verdicts (`BEST`, `EXCELLENT`, `GOOD`, `INACCURACY`, `MISTAKE`, `BLUNDER`), Win% delta, strategic reasons, and an interactive **Show Best Move on Board** ghost overlay.
- **Live Engine Telemetry Strip:** Displays each bot's last search phase, rollout count, depth, and latency (e.g., `2-Ply CRN Sim • 14 rollouts • 184 ms` or `EndgameSolver • depth 6 • 112 ms`).

### 3. A-Math Puzzle Trainer (`8,208` Self-Play Puzzles)
Powered by [`data/puzzles.jsonl`](data/puzzles.jsonl) and served via `PuzzleService` with strict equation validation, win-probability / trap grading, 2-level hints, and `localStorage` progress & streak tracking:

| Category | Count | Objective |
| :--- | :---: | :--- |
| **`HARD_BINGO`** *(curated elite)* | **492** | Toughest **13.0%** of `HIDDEN_BINGO` positions — strictly **0 `BLANK` tiles** in rack, multi-anchor/cross-equations, division/zero-cancellation, double `=`, or heavy tiles. Displays trait tags after solving. |
| **`HIDDEN_BINGO`** | **3,773** | Use all 8 rack tiles in one legal equation to score the `+40` Bingo bonus. |
| **`TACTICAL_BEST`** | **3,090** | Spot the highest-value multiplier (`3E`/`2E`) strike or board extension. |
| **`ANTI_TRAP`** | **995** | Resist a tempting high-raw-score trap that surrenders dangerous multipliers or ruins rack equity. |
| **`DOUBLE_BLANK`** | **350** | Combine two `BLANK` tiles simultaneously to construct a winning line. |

- **2-Level Hint System:** Level 1 reveals direction, anchor row/column, tile count, and targeted multipliers without spoiling the equation; Level 2 toggles the full solution ghost overlay on the board.
- **Puzzle Browser Drawer:** Filter by category (`ALL`, `HARD_BINGO`, `HIDDEN_BINGO`, `TACTICAL_BEST`, `DOUBLE_BLANK`, `ANTI_TRAP`), search by Puzzle ID, filter unsolved only, and jump to the next unsolved puzzle.

### 4. Dual Interface (Web Studio + JavaFX Desktop)
- **Modern Web Studio (`web/`):** Deep-green 15×15 board, left-panel **Pro Tile Tracker**, full-opacity Pointer-Event drag-and-drop, live drag-to-reorder & click-to-insert rack reordering (preserving exact server `rackIndex`), 2-step board draft tile selection (move, swap, or click rack to return), and `BlankPickerModal` for `BLANK`, `+/-`, and `x/÷`.
- **Offline Desktop Client (`MainView`):** Preserved JavaFX 17 desktop application with New Game modal, per-bot accent themes, live telemetry strip, and post-game summary dialog.

---

## Win-Probability Model vs. Baseline

To verify that domain-specific A-Math features genuinely improve win-probability calibration beyond raw scoreboard state, [`train_amath_ml.py`](train_amath_ml.py) evaluates our **36-feature LightGBM (`WinProbEvaluator`)** against a **2-feature Logistic Regression baseline** (`StandardScaler + LogisticRegression` trained strictly on `score_diff` and `tiles_in_bag`) using **5-fold `GroupKFold` grouped by `game_id`** across **5,497 V2 self-play games (`147,305` decisive turns)** with zero game leakage.

### 4-Phase Out-of-Fold Benchmark (`GroupKFold`, 5 Folds by `game_id`)

| Game Phase | Turns (`N`) | Baseline LR ROC-AUC | LightGBM (36f) ROC-AUC | `Δ ROC-AUC` | Baseline LR LogLoss | LightGBM (36f) LogLoss | `Δ LogLoss` |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **Overall** | `147,305` | `0.8958` | **`0.9202`** | **`+0.0244`** | `0.4051` | **`0.3412`** | **`-0.0639`** (`-15.8%`) |
| **Early Game (`tiles_in_bag >= 50`)** | `41,599` | `0.6825` | **`0.6966`** | **`+0.0141`** | `0.6649` | **`0.6267`** | **`-0.0382`** |
| **Mid Game (`15 <= tiles_in_bag < 50`)** | `36,772` | `0.8607` | **`0.8641`** | **`+0.0034`** | `0.4741` | **`0.4565`** | **`-0.0176`** |
| **Late Game (`tiles_in_bag < 15`)** | `68,934` | `0.9836` | **`0.9930`** | **`+0.0094`** | `0.2115` | **`0.1075`** | **`-0.1040`** |

- **Contested Early-Game Decision Lift (Held-Out 20% Games):** In close early positions where `score_diff` alone approaches a coin flip (`tiles_in_bag >= 50`, `|score_diff| <= 30`, `N = 4,240`), domain rack, lane, and unseen-tile features lift ROC-AUC by **`+0.0571`** (`0.5273 -> 0.5844`, LogLoss `0.7002 -> 0.6782`), and on early `EXCHANGE` decisions (`N = 2,890`) lift ROC-AUC by **`+0.0605`** (`0.5833 -> 0.6438`, LogLoss `0.6927 -> 0.6512`).
- **Pure-Java Runtime Parity:** `WinProbEvaluatorParityTest` verifies exact index-by-index schema parity (`36` features), `< 1e-15` max prediction drift (`4.44e-16`) against Python LightGBM across 36 stratified Early/Mid/Late validation vectors, and **`0.029 ms/eval`** pure-Java inference latency (`544` trees, 20,000 runs).

### Top Feature Importances (Exported `models/win_prob_lgbm.txt`)

| Rank | Feature | Category | Win-Prob Gain % | Splits | Early/Mid Mean \|SHAP\| (Log-Odds) |
| :---: | :--- | :--- | :---: | :---: | :---: |
| 1 | `score_diff_scaled` | Score × Phase (`score_diff / (bag + 10)`) | `63.87%` | `1,755` | `0.8205` |
| 2 | `score_diff` | Scoreboard | `23.55%` | `1,575` | `0.5474` |
| 3 | `occupied_cells` | Board Progression | `3.12%` | `1,077` | `0.0953` |
| 4 | `tiles_in_bag` | Game Phase | `1.71%` | `770` | `0.0329` |
| 5 | `unseen_equals_ratio` | Unseen Tile Conservation (`=` left) | `0.95%` | `1,052` | `0.1030` |
| 6 | `rack_leave_equity` | Tuned Heuristic Leave Valuation | `0.76%` | `944` | `0.0618` |
| 7 | `expected_post_draw_equity` | Post-Draw Expected Rack Power | `0.76%` | `996` | `0.0576` |
| 8 | `raw_score` | Turn Scoring | `0.54%` | `668` | — |
| 9 | `tiles_used` | Turn Turnover / Tempo | `0.52%` | `445` | `0.0374` |
| 10 | `net_key_tile_advantage` | Expected `BLANK`/`=` Edge vs. Opponent | `0.51%` | `822` | — |
| 11 | `opp_lane_threat` | Reachable `3E`/`2E` Lanes × Unseen Power | `0.43%` | `873` | `0.0319` |
| 12 | `unseen_blanks_ratio` | Unseen Tile Conservation (`BLK` left) | `0.38%` | `696` | — |

---

## System Architecture

```mermaid
flowchart LR
    subgraph Core["Core A-Math Engine & AI (Java 24)"]
        M["Model & Rules<br/>Board, Tile, EquationValidator, ScoreCalculator"]
        AI["AI Roster & ML<br/>Abacus 1.0 • Orca 1.0 • Taipan 2.0<br/>WinProbEvaluator (LightGBM) • EndgameSolver • MoveCoach"]
        M --> AI
    end

    subgraph API["Embedded REST API (Javalin 6 • :8080)"]
        GSM["GameSessionManager<br/>(Thread-safe UUID sessions)"]
        PS["PuzzleService<br/>(8,208 JSONL puzzles + Hard Bingo classifier)"]
    end

    subgraph Clients["Clients"]
        WEB["React + TypeScript Web Studio<br/>(Vite • :5173)"]
        FX["Offline JavaFX Desktop App<br/>(MainView)"]
    end

    AI --> GSM
    AI --> PS
    M --> PS
    GSM --> WEB
    PS --> WEB
    AI --> FX
```

### Directory Structure

```text
Amath-AI/
├── build.gradle                         # JDK 24, Javalin 6.6, Jackson, JavaFX 17, runApi task
├── data/
│   └── puzzles.jsonl                    # 8,208 self-play puzzles (4 categories + 492 HARD_BINGO)
├── models/
│   ├── win_prob_lgbm.txt                # LightGBM win-probability model (544 trees, 36 features)
│   └── future_spread_lgbm.txt           # Auxiliary spread regressor (161 trees, 36 features)
├── train_amath_ml.py                    # 5-fold GroupKFold baseline benchmark, tuning & model export
├── analyze_amath_ml.py                  # Phase-bucket evaluation & TreeSHAP feature diagnostics
├── src/
│   ├── main/java/com/wachirawit/amath/
│   │   ├── model/                       # Board, Tile, TilePool, Player, Move, CellType
│   │   ├── engine/                      # EquationValidator, ScoreCalculator, BoardScanner
│   │   ├── ai/                          # HeuristicBot, OrcaBot, BotV2, MoveGeneratorV2,
│   │   │                                # MoveEvaluatorV2, MonteCarloSimmer, EndgameSolver,
│   │   │                                # MoveCoach, WinProbEvaluator, FeatureExtractor,
│   │   │                                # SelfPlayRunner, BotArena
│   │   ├── api/                         # ApiServer, ApiDtos, GameSessionManager, PuzzleService
│   │   └── ui/                          # GameController, MainView, NewGameDialog, GameOverDialog
│   └── test/
│       ├── java/com/wachirawit/amath/   # 7 JUnit 5 suites (41 tests: AI, Parity, API & Puzzles)
│       └── resources/                   # win_prob_parity_vectors.csv (Python<->Java parity checks)
└── web/
    ├── package.json                     # React 19, TypeScript 5.7, Vite 6, Tailwind CSS 4
    └── src/
        ├── api/client.ts                # Typed REST client (Games + Puzzles)
        ├── types/api.ts                 # Shared DTO TypeScript interfaces
        ├── utils/puzzleProgress.ts      # localStorage progress/streak & category metadata
        └── components/                  # StartScreen, GameStudio, PuzzleTrainer,
                                         # InteractiveBoardRack, PuzzleBrowserDrawer,
                                         # TileTracker, EvalBar, WinChanceChart,
                                         # BlankPickerModal, GameOverModal
```

---

## Quick Start (Local Development)

### Prerequisites
- **JDK 24+** (`JAVA_HOME` pointing to JDK 24)
- **Node.js 18+** and `npm`

### 1. Full-Stack Web Mode (Recommended)

**Terminal 1 — Start the Javalin REST API Server (`http://localhost:8080`):**
```powershell
.\gradlew.bat runApi
```
*(Optional: set `PORT` environment variable to change the port.)*

**Terminal 2 — Start the React Web Studio (`http://localhost:5173`):**
```powershell
cd web
npm install
npm run dev
```
Open **`http://localhost:5173`** in your browser.

### 2. Offline JavaFX Desktop Mode
```powershell
.\gradlew.bat run
```

### 3. Build & Automated Tests

**Run all 7 JUnit 5 test suites (`41` tests) on JDK 24:**
```powershell
.\gradlew.bat test --info
```
Covers:
- `WinProbEvaluatorParityTest` — 36-feature schema parity, Python-to-Java `< 1e-15` prediction parity, early-game domain sanity, and `< 0.1 ms` pure-Java inference latency.
- `MoveGeneratorV2Test`, `EndgameSolverTest`, `MonteCarloSimmerTest`, `OrcaBotTest` — Engine regression, immutability, tactical behavior, and latency tests.
- `ApiServerTest` — Health, bot roster, `ALLOWED_ORIGINS` CORS, session TTL/LRU eviction, game lifecycle, invalid play (`400`), Coach + Orca reply, and exchange.
- `PuzzleApiTest` — `data/puzzles.jsonl` load (`8,208` puzzles, `492` `HARD_BINGO`), category filtering, spoiler checks, Level 1/2 hints, and `SOLVED`/`WRONG`/`TRAP` grading.

**Type-check & build the Web Frontend:**
```powershell
cd web
npm run build
```

---

## REST API Reference

Base URL: `http://localhost:8080` (CORS enabled for `http://localhost:5173` and `http://localhost:3000`).

| Method | Endpoint | Description |
| :---: | :--- | :--- |
| `GET` | `/api/health` | Server health check & active engine list (`Abacus 1.0`, `Orca 1.0`, `Taipan 2.0`). |
| `GET` | `/api/bots` | Metadata cards for the 3 selectable AI engines (name, badge, accent color, difficulty). |
| `POST` | `/api/games` | Create a new game session (`botProfile`, `firstMover`, `coachEnabled`); executes bot opening turn if `BOT` moves first. |
| `GET` | `/api/games/{id}` | Fetch complete stateless `GameStateResponse` (board, rack, scores, unseen counts, eval history, coach report, telemetry). |
| `POST` | `/api/games/{id}/play` | Submit player placements (`[{ row, col, rackIndex, blankSymbol? }]`). Validates rules (`400` on invalid), runs Coach, and executes bot reply. |
| `POST` | `/api/games/{id}/exchange` | Exchange selected tiles (`{ rackIndices: [...] }`), run Coach, and execute bot reply. |
| `POST` | `/api/games/{id}/pass` | Pass the turn, run Coach, and execute bot reply. |
| `GET` | `/api/puzzles` | List puzzle summaries. Supports `?category=HARD_BINGO\|HIDDEN_BINGO\|TACTICAL_BEST\|DOUBLE_BLANK\|ANTI_TRAP`, `?search=`, `?offset=`, `?limit=`. |
| `GET` | `/api/puzzles/counts` | Return exact puzzle counts per category (including `ALL` and curated `HARD_BINGO`). |
| `GET` | `/api/puzzles/{id}` | Fetch playable puzzle board, rack, scores, objective, and `unseenCounts` without leaking the solution or `hardTags`. |
| `POST` | `/api/puzzles/{id}/attempt` | Validate & grade a puzzle attempt (`SOLVED`, `CLOSE`, `WRONG`, or `TRAP`); reveals reference solution & `hardTags` only when solved. |
| `POST` | `/api/puzzles/{id}/hint` | Request a hint (`{ level: 1 }` for tactical direction/anchor/tile count; `{ level: 2 }` for full solution overlay & `hardTags`). |

---

## License

Copyright © 2026 Wachirawit Pattha. All rights reserved.  
This repository is publicly available for viewing and portfolio evaluation purposes only. See [`LICENSE`](LICENSE) for details.
