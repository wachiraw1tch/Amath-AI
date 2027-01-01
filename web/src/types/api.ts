export type BotProfileId = 'ABACUS' | 'ORCA' | 'TAIPAN';
export type FirstMoverOption = 'PLAYER' | 'BOT' | 'RANDOM';

export interface HealthResponse {
  status: string;
  engines: string[];
}

export interface BotCatalogItem {
  id: BotProfileId;
  name: string;
  badge: string;
  tagline: string;
  description: string;
  accentColor: string;
  softTintColor: string;
  difficulty: string;
}

export interface CreateGameRequest {
  botProfile: BotProfileId;
  firstMover: FirstMoverOption;
  coachEnabled: boolean;
}

export interface PlacementInput {
  row: number;
  col: number;
  rackIndex: number;
  blankSymbol?: string;
}

export interface PlayMoveRequest {
  placements: PlacementInput[];
}

export interface ExchangeRequest {
  rackIndices: number[];
}

export interface BotInfoDto {
  id: BotProfileId;
  name: string;
  tagline: string;
  accentColor: string;
}

export type CellMultiplier = '3E' | '2E' | '3P' | '2P' | 'START' | 'NONE';

export interface BoardTileDto {
  symbol: string;
  points: number;
  isBlank: boolean;
  assignedSymbol: string | null;
  placedByLastMove: boolean;
}

export interface BoardCellDto {
  row: number;
  col: number;
  multiplier: CellMultiplier;
  tile: BoardTileDto | null;
}

export interface RackTileDto {
  index: number;
  symbol: string;
  points: number;
  isBlank: boolean;
}

export interface FinalPenaltyBreakdownDto {
  playerPrePenalty: number;
  playerPenalty: number;
  playerFinal: number;
  playerRemainingRack: string;
  botPrePenalty: number;
  botPenalty: number;
  botFinal: number;
  botRemainingRack: string;
}

export interface ScoresDto {
  player: number;
  bot: number;
  spread: number;
  finalPenaltyBreakdown: FinalPenaltyBreakdownDto | null;
}

export interface WinChancePointDto {
  turn: number;
  winProb: number;
  isPlayerMove: boolean;
  summary: string;
  grade: string | null;
}

export interface GhostTileDto {
  row: number;
  col: number;
  symbol: string;
  isBlank: boolean;
}

export interface CoachEvalDto {
  verdict: string;
  gradeKey: string;
  colorHex: string;
  winProbDelta: number;
  playerWinProb: number;
  bestWinProb: number;
  playerMoveSummary: string;
  bestMoveSummary: string;
  reasons: string[];
  bestMoveTiles: GhostTileDto[];
}

export interface BotTelemetryDto {
  phase: string;
  mode: string;
  rollouts: number;
  depth: number;
  thinkMs: number;
  label: string;
  summary: string;
}

export interface PlayerStatsDto {
  turns: number;
  analyzedTurns: number;
  bestMoves: number;
  blunders: number;
  avgWinLoss: number;
}

export interface GameStateResponse {
  gameId: string;
  bot: BotInfoDto;
  status: 'PLAYING' | 'GAME_OVER';
  endReason: string | null;
  isPlayerTurn: boolean;
  coachEnabled: boolean;
  canSwap: boolean;
  maxSwappableTiles: number;
  consecutivePasses: number;
  board: BoardCellDto[][];
  playerRack: RackTileDto[];
  tilesInBag: number;
  botRackCount: number;
  unseenCounts: Record<string, number>;
  scores: ScoresDto;
  winChanceHistory: WinChancePointDto[];
  lastCoachEval: CoachEvalDto | null;
  lastBotTelemetry: BotTelemetryDto;
  moveHistory: string[];
  playerStats: PlayerStatsDto;
}

export interface MatchConfig {
  botProfile: BotProfileId;
  firstMover: FirstMoverOption;
  coachEnabled: boolean;
}

export type PuzzleCategory = 'HIDDEN_BINGO' | 'TACTICAL_BEST' | 'DOUBLE_BLANK' | 'ANTI_TRAP';
export type PuzzleFilterCategory = 'ALL' | PuzzleCategory | 'HARD_BINGO';
export type PuzzleVerdict = 'SOLVED' | 'CLOSE' | 'WRONG' | 'TRAP';

export interface PuzzleSummaryDto {
  puzzleId: string;
  category: PuzzleCategory;
  isHardBingo: boolean;
  sourceGame: number;
  turnNum: number;
  tilesInBag: number;
  difficulty: string;
  objectiveTagline: string;
  myScore: number;
  oppScore: number;
}

export interface PuzzleDetailResponse {
  puzzleId: string;
  category: PuzzleCategory;
  isHardBingo: boolean;
  sourceGame: number;
  turnNum: number;
  tilesInBag: number;
  botRackCount: number;
  difficulty: string;
  objectiveTagline: string;
  objectiveText: string;
  board: BoardCellDto[][];
  playerRack: RackTileDto[];
  scores: ScoresDto;
  unseenCounts: Record<string, number>;
}

export interface PuzzleAttemptResponse {
  puzzleId: string;
  verdict: PuzzleVerdict;
  solved: boolean;
  playerEquation: string;
  playerScore: number;
  tilesUsed: number;
  scoreDelta: number;
  feedback: string;
  bestMoveSummary: string | null;
  bestMoveScore: number | null;
  bestMoveTiles: GhostTileDto[] | null;
  hardTags: string[] | null;
}

export interface PuzzleHintResponse {
  puzzleId: string;
  level: 1 | 2;
  hintText: string;
  direction: string;
  anchorLine: string;
  tilesUsed: number;
  bestMoveSummary: string | null;
  bestMoveScore: number | null;
  bestMoveTiles: GhostTileDto[] | null;
  hardTags: string[] | null;
}
