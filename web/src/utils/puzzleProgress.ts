import type { PuzzleCategory, PuzzleFilterCategory, PuzzleSummaryDto } from '../types/api';

const SOLVED_KEY = 'amath_solved_puzzles_v1';
const STREAK_KEY = 'amath_puzzle_streak_v1';

export interface PuzzleStreakState {
  current: number;
  best: number;
}

export function loadSolvedPuzzleIds(): string[] {
  try {
    const raw = window.localStorage.getItem(SOLVED_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    if (!Array.isArray(parsed)) return [];
    return parsed.filter((x): x is string => typeof x === 'string');
  } catch {
    return [];
  }
}

export function saveSolvedPuzzleIds(ids: Iterable<string>): void {
  try {
    window.localStorage.setItem(SOLVED_KEY, JSON.stringify(Array.from(new Set(ids))));
  } catch {
    // Ignore storage quota errors
  }
}

export function loadPuzzleStreak(): PuzzleStreakState {
  try {
    const raw = window.localStorage.getItem(STREAK_KEY);
    if (!raw) return { current: 0, best: 0 };
    const parsed = JSON.parse(raw) as Partial<PuzzleStreakState>;
    return {
      current: typeof parsed.current === 'number' && parsed.current >= 0 ? parsed.current : 0,
      best: typeof parsed.best === 'number' && parsed.best >= 0 ? parsed.best : 0,
    };
  } catch {
    return { current: 0, best: 0 };
  }
}

export function savePuzzleStreak(streak: PuzzleStreakState): void {
  try {
    window.localStorage.setItem(STREAK_KEY, JSON.stringify(streak));
  } catch {
    // Ignore storage quota errors
  }
}

export interface CategoryMeta {
  id: PuzzleCategory | 'HARD_BINGO';
  label: string;
  shortLabel: string;
  accent: string;
  softBg: string;
  border: string;
}

export const HARD_BINGO_META: CategoryMeta = {
  id: 'HARD_BINGO',
  label: 'Hard Bingo',
  shortLabel: 'HARD BINGO',
  accent: '#9F1239',
  softBg: '#FFF1F2',
  border: '#F59E0B',
};

export const PUZZLE_CATEGORY_META: Record<PuzzleCategory, CategoryMeta> = {
  HIDDEN_BINGO: {
    id: 'HIDDEN_BINGO',
    label: 'Hidden Bingo',
    shortLabel: 'BINGO',
    accent: '#7C3AED',
    softBg: '#F3E8FF',
    border: '#D8B4FE',
  },
  TACTICAL_BEST: {
    id: 'TACTICAL_BEST',
    label: 'Tactical Best',
    shortLabel: 'TACTICAL',
    accent: '#1F4FB2',
    softBg: '#EFF6FF',
    border: '#BFDBFE',
  },
  DOUBLE_BLANK: {
    id: 'DOUBLE_BLANK',
    label: 'Double Blank',
    shortLabel: '2× BLANK',
    accent: '#B45309',
    softBg: '#FEF3C7',
    border: '#FCD34D',
  },
  ANTI_TRAP: {
    id: 'ANTI_TRAP',
    label: 'Anti-Trap',
    shortLabel: 'ANTI-TRAP',
    accent: '#C62828',
    softBg: '#FFEBEE',
    border: '#EF9A9A',
  },
};

export const ALL_PUZZLE_CATEGORIES: PuzzleCategory[] = [
  'HIDDEN_BINGO',
  'TACTICAL_BEST',
  'DOUBLE_BLANK',
  'ANTI_TRAP',
];

export function matchesPuzzleCategory(
  puzzle: PuzzleSummaryDto,
  filter: PuzzleFilterCategory
): boolean {
  if (filter === 'ALL') return true;
  if (filter === 'HARD_BINGO') return puzzle.isHardBingo;
  return puzzle.category === filter;
}

export function getFilterLabel(filter: PuzzleFilterCategory): string {
  if (filter === 'ALL') return 'All Categories';
  if (filter === 'HARD_BINGO') return HARD_BINGO_META.label;
  return PUZZLE_CATEGORY_META[filter].label;
}
