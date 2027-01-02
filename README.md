# A-Math Studio (v2.0)

An end-to-end **A-Math (mathematical crossword) AI engine, real-time ML coaching studio, and tactical puzzle trainer** built with Java 24, Javalin 6, LightGBM, and React + TypeScript. Features three distinct AI opponents, live win-probability evaluation, 8,208 self-play tactical puzzles, and both a modern full-stack Web Studio and an offline JavaFX desktop client sharing the same core engine.

![Java 24](https://img.shields.io/badge/Java-24-ED8B00?logo=openjdk&logoColor=white)
![Javalin 6](https://img.shields.io/badge/Javalin-6.6-009688)
![LightGBM](https://img.shields.io/badge/LightGBM-Pure--Java%20Inference-1D6B45)
![React 19](https://img.shields.io/badge/React-19-61DAFB?logo=react&logoColor=black)
![TypeScript](https://img.shields.io/badge/TypeScript-5.7-3178C6?logo=typescript&logoColor=white)
![Vite 6](https://img.shields.io/badge/Vite-6-646CFF?logo=vite&logoColor=white)
![Tailwind CSS 4](https://img.shields.io/badge/Tailwind%20CSS-4-06B6D4?logo=tailwindcss&logoColor=white)

---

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
| **Taipan 2.0** | `BotV2` | Crimson (`#C62828`) | **Balanced Pro** — `MoveGeneratorV2` + `MoveEvaluatorV2` (**LightGBM** 24-feature win-probability model + low-score `3E`/`2E` & `=` blunder guards) + **48-rollout CRN 3-Ply Monte Carlo Sim** + **Exact Alpha-Beta `EndgameSolver`** (`bag == 0`). |

- **Zero-Dependency ML Inference (`WinProbEvaluator`):** Loads `models/win_prob_lgbm.txt` (293 decision trees trained on 5,000 self-play games, 24 features, ROC-AUC `0.8910`) directly in pure Java with `< 0.1 ms` per evaluation.
- **Exact Endgame Solver (`EndgameSolver`):** Activates when `tilesInBag == 0` (perfect information: unseen tiles = exact opponent rack), running depth-limited Alpha-Beta minimax with rack-out bonuses and remaining-tile penalties within a strict `350–400 ms` budget.

#### Paired-Seed Arena Benchmarks (`BotArena` — 100 Paired Seeds / 200 Games per Matchup)

| Matchup (Side A vs Side B) | W / L / D | Win Rate | Avg For / Against | Avg Spread | Paired t-stat | Avg Think (A / B) | Avg Rollouts |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **Taipan 2.0 vs Abacus 1.0** | **129 / 71 / 0** | **64.50%** | 448.5 / 394.2 | **+54.21 pts** | **`+6.08`** | 41.1 / 14.2 ms | 48.0 |
| **Taipan 2.0 vs Orca 1.0** | **107 / 93 / 0** | **53.50%** | 421.6 / 403.9 | **+17.65 pts** | **`+2.34`** | 38.8 / 25.6 ms | 48.0 |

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
│   ├── win_prob_lgbm.txt                # LightGBM win-probability model (293 trees, 24 features)
│   └── future_spread_lgbm.txt           # Auxiliary spread model
├── src/main/java/com/wachirawit/amath/
│   ├── model/                           # Board, Tile, TilePool, Player, Move, CellType
│   ├── engine/                          # EquationValidator, ScoreCalculator, BoardScanner
│   ├── ai/                              # HeuristicBot, OrcaBot, BotV2, MoveGeneratorV2,
│   │                                    # MoveEvaluatorV2, MonteCarloSimmer, EndgameSolver,
│   │                                    # MoveCoach, WinProbEvaluator, FeatureExtractor, BotArena
│   ├── api/                             # ApiServer, ApiDtos, GameSessionManager, PuzzleService,
│   │                                    # ApiServerTest, PuzzleApiTest
│   └── ui/                              # GameController, MainView, NewGameDialog, GameOverDialog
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

**Compile & run Gradle tests:**
```powershell
.\gradlew.bat compileJava test
```

**Run the embedded API & AI test suites on JDK 24** (after `compileJava`, with runtime classpath):
- `com.wachirawit.amath.api.ApiServerTest` — Health, bot roster, CORS, game lifecycle, invalid play (`400`), Coach + Orca reply, exchange.
- `com.wachirawit.amath.api.PuzzleApiTest` — `data/puzzles.jsonl` load (`8,208` puzzles, `492` `HARD_BINGO`), category filtering, spoiler checks, Level 1/2 hints, `SOLVED`/`WRONG`/`TRAP` grading.
- `com.wachirawit.amath.ai.MoveGeneratorV2Test` / `EndgameSolverTest` / `MonteCarloSimmerTest` / `OrcaBotTest` — Engine unit & latency tests.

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
