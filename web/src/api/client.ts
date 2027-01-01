import type {
  BotCatalogItem,
  CreateGameRequest,
  ExchangeRequest,
  GameStateResponse,
  HealthResponse,
  PlayMoveRequest,
  PuzzleAttemptResponse,
  PuzzleDetailResponse,
  PuzzleHintResponse,
  PuzzleSummaryDto,
} from '../types/api';

export const API_BASE_URL =
  (import.meta.env.VITE_API_URL as string | undefined)?.replace(/\/+$/, '') ||
  'http://localhost:8080';

export class ApiError extends Error {
  public readonly status: number;
  public readonly errorTh?: string;

  constructor(status: number, message: string, errorTh?: string) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.errorTh = errorTh;
  }
}

async function requestJson<T>(path: string, init?: RequestInit): Promise<T> {
  let resp: Response;
  try {
    resp = await fetch(`${API_BASE_URL}${path}`, {
      ...init,
      headers: {
        'Content-Type': 'application/json',
        ...(init?.headers ?? {}),
      },
    });
  } catch {
    throw new ApiError(
      0,
      `Cannot connect to A-Math API at ${API_BASE_URL}. Ensure './gradlew.bat runApi' is running.`,
      `ไม่สามารถเชื่อมต่อเซิร์ฟเวอร์ A-Math API (${API_BASE_URL}) กรุณาตรวจสอบว่าเปิด runApi แล้ว`
    );
  }

  const text = await resp.text();
  let data: unknown = null;
  if (text) {
    try {
      data = JSON.parse(text);
    } catch {
      data = null;
    }
  }

  if (!resp.ok) {
    const errObj = data as { error?: string; errorTh?: string } | null;
    throw new ApiError(
      resp.status,
      errObj?.error || `Request failed with HTTP ${resp.status}`,
      errObj?.errorTh
    );
  }

  return data as T;
}

export function checkHealth(): Promise<HealthResponse> {
  return requestJson<HealthResponse>('/api/health');
}

export function fetchBots(): Promise<BotCatalogItem[]> {
  return requestJson<BotCatalogItem[]>('/api/bots');
}

export function createGame(req: CreateGameRequest): Promise<GameStateResponse> {
  return requestJson<GameStateResponse>('/api/games', {
    method: 'POST',
    body: JSON.stringify(req),
  });
}

export function fetchGame(gameId: string): Promise<GameStateResponse> {
  return requestJson<GameStateResponse>(`/api/games/${encodeURIComponent(gameId)}`);
}

export function playMove(gameId: string, req: PlayMoveRequest): Promise<GameStateResponse> {
  return requestJson<GameStateResponse>(`/api/games/${encodeURIComponent(gameId)}/play`, {
    method: 'POST',
    body: JSON.stringify(req),
  });
}

export function exchangeTiles(gameId: string, req: ExchangeRequest): Promise<GameStateResponse> {
  return requestJson<GameStateResponse>(`/api/games/${encodeURIComponent(gameId)}/exchange`, {
    method: 'POST',
    body: JSON.stringify(req),
  });
}

export function passTurn(gameId: string): Promise<GameStateResponse> {
  return requestJson<GameStateResponse>(`/api/games/${encodeURIComponent(gameId)}/pass`, {
    method: 'POST',
    body: '{}',
  });
}

// =========================================================================
// PUZZLE TRAINER API
// =========================================================================

export function fetchPuzzles(params?: {
  category?: string;
  search?: string;
  offset?: number;
  limit?: number;
}): Promise<PuzzleSummaryDto[]> {
  const qs = new URLSearchParams();
  if (params?.category && params.category !== 'ALL') qs.set('category', params.category);
  if (params?.search) qs.set('search', params.search);
  if (params?.offset !== undefined) qs.set('offset', String(params.offset));
  if (params?.limit !== undefined) qs.set('limit', String(params.limit));
  const suffix = qs.toString() ? `?${qs.toString()}` : '';
  return requestJson<PuzzleSummaryDto[]>(`/api/puzzles${suffix}`);
}

export function fetchPuzzle(puzzleId: string): Promise<PuzzleDetailResponse> {
  return requestJson<PuzzleDetailResponse>(`/api/puzzles/${encodeURIComponent(puzzleId)}`);
}

export function submitPuzzleAttempt(
  puzzleId: string,
  req: PlayMoveRequest
): Promise<PuzzleAttemptResponse> {
  return requestJson<PuzzleAttemptResponse>(
    `/api/puzzles/${encodeURIComponent(puzzleId)}/attempt`,
    {
      method: 'POST',
      body: JSON.stringify(req),
    }
  );
}

export function requestPuzzleHint(
  puzzleId: string,
  level: 1 | 2
): Promise<PuzzleHintResponse> {
  return requestJson<PuzzleHintResponse>(`/api/puzzles/${encodeURIComponent(puzzleId)}/hint`, {
    method: 'POST',
    body: JSON.stringify({ level }),
  });
}
