import { useMemo, useState } from 'react';
import { CheckCircle2, Circle, Filter, Puzzle, Search, X } from 'lucide-react';
import type { PuzzleCategory, PuzzleSummaryDto } from '../types/api';
import { ALL_PUZZLE_CATEGORIES, PUZZLE_CATEGORY_META } from '../utils/puzzleProgress';

interface PuzzleBrowserDrawerProps {
  isOpen: boolean;
  puzzles: PuzzleSummaryDto[];
  activePuzzleId: string | null;
  selectedCategory: 'ALL' | PuzzleCategory;
  onSelectCategory: (cat: 'ALL' | PuzzleCategory) => void;
  solvedIds: Set<string>;
  onSelectPuzzle: (puzzleId: string) => void;
  onClose: () => void;
}

const PAGE_SIZE = 60;

export function PuzzleBrowserDrawer({
  isOpen,
  puzzles,
  activePuzzleId,
  selectedCategory,
  onSelectCategory,
  solvedIds,
  onSelectPuzzle,
  onClose,
}: PuzzleBrowserDrawerProps) {
  const [search, setSearch] = useState('');
  const [unsolvedOnly, setUnsolvedOnly] = useState(false);
  const [visibleLimit, setVisibleLimit] = useState(PAGE_SIZE);

  const categoryCounts = useMemo(() => {
    const counts: Record<string, number> = { ALL: puzzles.length };
    for (const c of ALL_PUZZLE_CATEGORIES) counts[c] = 0;
    for (const p of puzzles) {
      counts[p.category] = (counts[p.category] ?? 0) + 1;
    }
    return counts;
  }, [puzzles]);

  const filtered = useMemo(() => {
    const q = search.trim().toUpperCase();
    return puzzles.filter((p) => {
      if (selectedCategory !== 'ALL' && p.category !== selectedCategory) return false;
      if (unsolvedOnly && solvedIds.has(p.puzzleId)) return false;
      if (q && !p.puzzleId.toUpperCase().includes(q) && !`GAME ${p.sourceGame}`.includes(q)) {
        return false;
      }
      return true;
    });
  }, [puzzles, selectedCategory, unsolvedOnly, solvedIds, search]);

  if (!isOpen) return null;

  const visibleItems = filtered.slice(0, visibleLimit);
  const hasMore = filtered.length > visibleLimit;

  const handleNextUnsolved = () => {
    const next = filtered.find((p) => !solvedIds.has(p.puzzleId) && p.puzzleId !== activePuzzleId)
      ?? filtered.find((p) => !solvedIds.has(p.puzzleId));
    if (next) {
      onSelectPuzzle(next.puzzleId);
      onClose();
    }
  };

  return (
    <div className="fixed inset-0 z-50 flex justify-end bg-black/45 backdrop-blur-[1px]">
      <div className="absolute inset-0" onClick={onClose} />

      <aside className="relative w-full max-w-md bg-[#F7F8F4] border-l-2 border-[#18211C] h-full flex flex-col shadow-2xl">
        {/* Header */}
        <div className="px-4 py-3.5 bg-[#1F4D3A] text-white flex items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <Puzzle className="h-4 w-4 text-[#EDC14A]" />
            <div>
              <h2 className="font-num text-base font-bold leading-tight">Puzzle Browser</h2>
              <p className="text-[11px] text-[#D6E4DA]">
                Solved <strong className="text-white">{solvedIds.size}</strong> /{' '}
                {puzzles.length.toLocaleString()} puzzles
              </p>
            </div>
          </div>

          <button
            type="button"
            onClick={onClose}
            className="p-1.5 rounded hover:bg-white/15 cursor-pointer transition"
            aria-label="Close puzzle browser"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        {/* Filter Controls */}
        <div className="p-3.5 border-b border-[#C9CFC5] space-y-2.5 bg-white">
          {/* Search + Unsolved Toggle */}
          <div className="flex items-center gap-2">
            <div className="relative flex-1">
              <Search className="h-3.5 w-3.5 text-[#576159] absolute left-2.5 top-1/2 -translate-y-1/2" />
              <input
                type="text"
                value={search}
                onChange={(e) => {
                  setSearch(e.target.value);
                  setVisibleLimit(PAGE_SIZE);
                }}
                placeholder="Search ID (e.g. PZ-00013)..."
                className="w-full pl-8 pr-2.5 py-1.5 text-xs rounded-md border border-[#C9CFC5] bg-[#F7F8F4] focus:bg-white focus:outline-none focus:border-[#1F4FB2]"
              />
            </div>

            <button
              type="button"
              onClick={() => {
                setUnsolvedOnly((v) => !v);
                setVisibleLimit(PAGE_SIZE);
              }}
              className={`inline-flex items-center gap-1 px-2.5 py-1.5 rounded-md text-[11px] font-bold border cursor-pointer transition shrink-0 ${
                unsolvedOnly
                  ? 'bg-[#18211C] border-[#18211C] text-white'
                  : 'bg-[#F7F8F4] border-[#C9CFC5] text-[#18211C] hover:bg-white'
              }`}
            >
              <Filter className="h-3 w-3" />
              Unsolved
            </button>
          </div>

          {/* Category Filter Chips */}
          <div className="flex flex-wrap gap-1.5">
            <button
              type="button"
              onClick={() => {
                onSelectCategory('ALL');
                setVisibleLimit(PAGE_SIZE);
              }}
              className={`px-2.5 py-1 rounded-full text-[11px] font-bold border cursor-pointer transition ${
                selectedCategory === 'ALL'
                  ? 'bg-[#18211C] border-[#18211C] text-white'
                  : 'bg-[#F7F8F4] border-[#C9CFC5] text-[#18211C] hover:bg-white'
              }`}
            >
              ALL ({categoryCounts.ALL.toLocaleString()})
            </button>

            {ALL_PUZZLE_CATEGORIES.map((cat) => {
              const meta = PUZZLE_CATEGORY_META[cat];
              const active = selectedCategory === cat;
              return (
                <button
                  key={cat}
                  type="button"
                  onClick={() => {
                    onSelectCategory(cat);
                    setVisibleLimit(PAGE_SIZE);
                  }}
                  style={{
                    backgroundColor: active ? meta.accent : meta.softBg,
                    borderColor: active ? meta.accent : meta.border,
                    color: active ? '#FFFFFF' : meta.accent,
                  }}
                  className="px-2.5 py-1 rounded-full text-[11px] font-bold border cursor-pointer transition"
                >
                  {meta.shortLabel} ({(categoryCounts[cat] ?? 0).toLocaleString()})
                </button>
              );
            })}
          </div>

          <div className="flex items-center justify-between text-[11px] text-[#576159]">
            <span>
              Showing <strong className="text-[#18211C]">{visibleItems.length}</strong> of{' '}
              <strong className="text-[#18211C]">{filtered.length.toLocaleString()}</strong> matching
            </span>
            <button
              type="button"
              onClick={handleNextUnsolved}
              className="font-bold text-[#1F4FB2] hover:underline cursor-pointer"
            >
              Jump to next unsolved →
            </button>
          </div>
        </div>

        {/* Scrollable Puzzle List */}
        <div className="flex-1 overflow-y-auto p-3 space-y-2">
          {visibleItems.length === 0 ? (
            <div className="text-center py-10 text-xs text-[#576159]">
              No puzzles match the current filters.
            </div>
          ) : (
            visibleItems.map((p) => {
              const meta = PUZZLE_CATEGORY_META[p.category];
              const isSolved = solvedIds.has(p.puzzleId);
              const isActive = activePuzzleId === p.puzzleId;

              return (
                <button
                  key={p.puzzleId}
                  type="button"
                  onClick={() => {
                    onSelectPuzzle(p.puzzleId);
                    onClose();
                  }}
                  style={{
                    borderColor: isActive ? meta.accent : '#C9CFC5',
                    backgroundColor: isActive ? meta.softBg : '#FFFFFF',
                  }}
                  className="w-full text-left rounded-lg border p-3 transition hover:shadow-xs cursor-pointer flex items-start gap-2.5"
                >
                  <div className="mt-0.5 shrink-0">
                    {isSolved ? (
                      <CheckCircle2 className="h-4 w-4 text-[#1D6B45]" />
                    ) : (
                      <Circle className="h-4 w-4 text-[#B7BFB5]" />
                    )}
                  </div>

                  <div className="min-w-0 flex-1 space-y-1">
                    <div className="flex items-center justify-between gap-2 flex-wrap">
                      <div className="flex items-center gap-1.5">
                        <span className="font-num text-sm font-bold text-[#18211C]">
                          {p.puzzleId}
                        </span>
                        <span
                          className="text-[10px] font-bold px-1.5 py-0.5 rounded text-white leading-none"
                          style={{ backgroundColor: meta.accent }}
                        >
                          {meta.shortLabel}
                        </span>
                      </div>
                      <span className="text-[10px] font-bold uppercase tracking-wide px-1.5 py-0.5 rounded bg-[#F7F8F4] border border-[#C9CFC5] text-[#576159]">
                        {p.difficulty}
                      </span>
                    </div>

                    <p className="text-xs text-[#2D3832] leading-snug truncate">
                      {p.objectiveTagline}
                    </p>

                    <div className="text-[11px] text-[#576159]">
                      Game #{p.sourceGame} • Turn {p.turnNum} • Bag: {p.tilesInBag}
                    </div>
                  </div>
                </button>
              );
            })
          )}

          {hasMore && (
            <button
              type="button"
              onClick={() => setVisibleLimit((v) => v + PAGE_SIZE)}
              className="w-full py-2.5 rounded-lg border border-[#8E968C] bg-white hover:bg-[#F7F8F4] text-xs font-bold text-[#18211C] cursor-pointer transition"
            >
              Load more ({Math.min(PAGE_SIZE, filtered.length - visibleLimit)} more of{' '}
              {(filtered.length - visibleLimit).toLocaleString()} remaining)
            </button>
          )}
        </div>
      </aside>
    </div>
  );
}
