import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  AlertTriangle,
  ArrowLeft,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  Crown,
  Eye,
  EyeOff,
  Flame,
  Lightbulb,
  ListFilter,
  Puzzle,
  RotateCcw,
  Send,
  Shuffle,
  Sparkles,
  XCircle,
} from 'lucide-react';
import {
  ApiError,
  fetchPuzzle,
  requestPuzzleHint,
  submitPuzzleAttempt,
} from '../api/client';
import type {
  GhostTileDto,
  PuzzleAttemptResponse,
  PuzzleDetailResponse,
  PuzzleFilterCategory,
  PuzzleHintResponse,
  PuzzleSummaryDto,
} from '../types/api';
import {
  getFilterLabel,
  HARD_BINGO_META,
  loadPuzzleStreak,
  matchesPuzzleCategory,
  PUZZLE_CATEGORY_META,
  savePuzzleStreak,
  type PuzzleStreakState,
} from '../utils/puzzleProgress';
import { InteractiveBoardRack, type DraftPlacement } from './InteractiveBoardRack';
import { PuzzleBrowserDrawer } from './PuzzleBrowserDrawer';
import { TileTracker } from './TileTracker';

interface PuzzleTrainerProps {
  puzzles: PuzzleSummaryDto[];
  initialPuzzleId: string;
  initialCategory?: PuzzleFilterCategory;
  solvedIds: Set<string>;
  onMarkSolved: (puzzleId: string) => void;
  onExitToLobby: () => void;
}

export function PuzzleTrainer({
  puzzles,
  initialPuzzleId,
  initialCategory = 'ALL',
  solvedIds,
  onMarkSolved,
  onExitToLobby,
}: PuzzleTrainerProps) {
  const [selectedCategory, setSelectedCategory] = useState<PuzzleFilterCategory>(initialCategory);
  const [currentPuzzleId, setCurrentPuzzleId] = useState<string>(initialPuzzleId);
  const [puzzle, setPuzzle] = useState<PuzzleDetailResponse | null>(null);
  const [isLoadingPuzzle, setIsLoadingPuzzle] = useState<boolean>(true);
  const [loadError, setLoadError] = useState<string | null>(null);

  const [drafts, setDrafts] = useState<DraftPlacement[]>([]);
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [isFetchingHint, setIsFetchingHint] = useState(false);
  const [errorToast, setErrorToast] = useState<{ en: string; th?: string } | null>(null);

  const [attemptResult, setAttemptResult] = useState<PuzzleAttemptResponse | null>(null);
  const [level1Hint, setLevel1Hint] = useState<PuzzleHintResponse | null>(null);
  const [revealedSolution, setRevealedSolution] = useState<{
    summary: string;
    score: number;
    tiles: GhostTileDto[];
    hardTags: string[] | null;
    fromRevealButton: boolean;
  } | null>(null);
  const [showSolutionOverlay, setShowSolutionOverlay] = useState(false);

  const [drawerOpen, setDrawerOpen] = useState(false);
  const [streak, setStreak] = useState<PuzzleStreakState>(() => loadPuzzleStreak());

  // Active navigation list respects the chosen category filter (including HARD_BINGO)
  const activeList = useMemo(() => {
    return puzzles.filter((p) => matchesPuzzleCategory(p, selectedCategory));
  }, [puzzles, selectedCategory]);

  const currentIdxInList = useMemo(() => {
    return activeList.findIndex((p) => p.puzzleId === currentPuzzleId);
  }, [activeList, currentPuzzleId]);

  const loadPuzzleById = useCallback(async (puzzleId: string) => {
    setIsLoadingPuzzle(true);
    setLoadError(null);
    setErrorToast(null);
    setDrafts([]);
    setAttemptResult(null);
    setLevel1Hint(null);
    setRevealedSolution(null);
    setShowSolutionOverlay(false);

    try {
      const detail = await fetchPuzzle(puzzleId);
      setPuzzle(detail);
    } catch (err) {
      setLoadError(
        err instanceof ApiError ? err.message : `Failed to load puzzle ${puzzleId}.`
      );
      setPuzzle(null);
    } finally {
      setIsLoadingPuzzle(false);
    }
  }, []);

  useEffect(() => {
    void loadPuzzleById(currentPuzzleId);
  }, [currentPuzzleId, loadPuzzleById]);

  const updateStreak = (next: PuzzleStreakState) => {
    setStreak(next);
    savePuzzleStreak(next);
  };

  const handleSubmitSolution = async () => {
    if (!puzzle || isSubmitting || drafts.length === 0) return;
    setErrorToast(null);
    setIsSubmitting(true);
    try {
      const res = await submitPuzzleAttempt(puzzle.puzzleId, {
        placements: drafts.map((d) => ({
          row: d.row,
          col: d.col,
          rackIndex: d.rackIndex,
          ...(d.blankSymbol ? { blankSymbol: d.blankSymbol } : {}),
        })),
      });
      setAttemptResult(res);

      if (res.solved) {
        const wasAlreadySolved = solvedIds.has(puzzle.puzzleId);
        onMarkSolved(puzzle.puzzleId);

        if (res.bestMoveTiles && res.bestMoveSummary && res.bestMoveScore !== null) {
          setRevealedSolution({
            summary: res.bestMoveSummary,
            score: res.bestMoveScore,
            tiles: res.bestMoveTiles,
            hardTags: res.hardTags,
            fromRevealButton: false,
          });
        }

        if (!wasAlreadySolved && !revealedSolution?.fromRevealButton) {
          const nextCurr = streak.current + 1;
          updateStreak({ current: nextCurr, best: Math.max(streak.best, nextCurr) });
        }
      } else if (res.verdict === 'TRAP' || res.verdict === 'WRONG') {
        if (streak.current > 0) {
          updateStreak({ ...streak, current: 0 });
        }
      }
    } catch (err) {
      if (err instanceof ApiError) {
        setErrorToast({ en: err.message, th: err.errorTh });
      } else {
        setErrorToast({ en: 'Failed to submit puzzle attempt.' });
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  const handleRequestHint = async (level: 1 | 2) => {
    if (!puzzle || isFetchingHint) return;
    setErrorToast(null);
    setIsFetchingHint(true);
    try {
      const hint = await requestPuzzleHint(puzzle.puzzleId, level);
      if (level === 1) {
        setLevel1Hint(hint);
      } else if (hint.bestMoveTiles && hint.bestMoveSummary && hint.bestMoveScore !== null) {
        setRevealedSolution({
          summary: hint.bestMoveSummary,
          score: hint.bestMoveScore,
          tiles: hint.bestMoveTiles,
          hardTags: hint.hardTags,
          fromRevealButton: true,
        });
        setShowSolutionOverlay(true);
        if (!solvedIds.has(puzzle.puzzleId) && streak.current > 0) {
          updateStreak({ ...streak, current: 0 });
        }
      }
    } catch (err) {
      setErrorToast({
        en: err instanceof ApiError ? err.message : 'Unable to fetch puzzle hint.',
      });
    } finally {
      setIsFetchingHint(false);
    }
  };

  const handleNavigate = (delta: -1 | 1) => {
    if (activeList.length === 0) return;
    if (currentIdxInList === -1) {
      setCurrentPuzzleId(activeList[0].puzzleId);
      return;
    }
    const nextIdx = (currentIdxInList + delta + activeList.length) % activeList.length;
    setCurrentPuzzleId(activeList[nextIdx].puzzleId);
  };

  const handleCategoryChange = (cat: PuzzleFilterCategory) => {
    setSelectedCategory(cat);
    const nextList = puzzles.filter((p) => matchesPuzzleCategory(p, cat));
    if (nextList.length > 0 && !nextList.some((p) => p.puzzleId === currentPuzzleId)) {
      const firstUnsolved = nextList.find((p) => !solvedIds.has(p.puzzleId)) ?? nextList[0];
      setCurrentPuzzleId(firstUnsolved.puzzleId);
    }
  };

  const totalCount = puzzles.length;
  const solvedCount = solvedIds.size;
  const progressPct = totalCount > 0 ? Math.min(100, (solvedCount / totalCount) * 100) : 0;

  const catMeta = puzzle
    ? puzzle.isHardBingo
      ? HARD_BINGO_META
      : PUZZLE_CATEGORY_META[puzzle.category]
    : PUZZLE_CATEGORY_META.HIDDEN_BINGO;
  const isCurrentSolved = puzzle ? solvedIds.has(puzzle.puzzleId) : false;

  const spread = puzzle ? puzzle.scores.spread : 0;
  const diffText =
    spread === 0
      ? 'Scores are level'
      : spread > 0
        ? `You lead by ${spread}`
        : `Opponent leads by ${-spread}`;

  return (
    <div className="min-h-screen flex flex-col bg-[#DDE1D9] text-[#18211C]">
      {/* TOP HEADER BAR */}
      <header className="bg-[#F7F8F4] border-b-2 border-[#18211C] px-4 sm:px-5 py-2.5 flex flex-wrap items-center justify-between gap-3 sticky top-0 z-30">
        <div className="flex flex-wrap items-center gap-3">
          <div className="flex items-center gap-2">
            <span className="w-7 h-7 rounded bg-[#1F4D3A] text-[#FBF5E1] font-num font-bold text-sm inline-flex items-center justify-center">
              =
            </span>
            <span className="font-num text-xl font-bold text-[#18211C]">A-Math Studio</span>
          </div>

          <span className="inline-flex items-center gap-1.5 px-2.5 py-0.5 rounded-full bg-[#1F4D3A] text-[#FBF5E1] text-[11px] font-bold">
            <Puzzle className="h-3 w-3 text-[#EDC14A]" />
            Puzzle Trainer
          </span>

          {puzzle && (
            <span className="text-[13px] text-[#576159] hidden sm:inline">
              <strong className="text-[#18211C] font-num">{puzzle.puzzleId}</strong> • Game #
              {puzzle.sourceGame} • Turn {puzzle.turnNum} • Bag:{' '}
              <strong className="text-[#18211C] font-num">{puzzle.tilesInBag}</strong>
            </span>
          )}
        </div>

        <div className="flex items-center gap-2">
          <span className="hidden md:inline-flex items-center gap-1.5 px-2.5 py-1 rounded bg-white border border-[#C9CFC5] text-xs font-bold text-[#18211C]">
            <Flame className="h-3.5 w-3.5 text-[#D97706]" />
            Streak: {streak.current}
          </span>

          <button
            type="button"
            onClick={() => setDrawerOpen(true)}
            className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded text-xs font-bold bg-[#18211C] text-white hover:opacity-90 cursor-pointer transition"
          >
            <ListFilter className="h-3.5 w-3.5" />
            Browse Puzzles ({totalCount.toLocaleString()})
          </button>

          <button
            type="button"
            onClick={onExitToLobby}
            className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded text-xs font-bold border border-[#8E968C] bg-[#F7F8F4] hover:bg-white text-[#18211C] cursor-pointer transition"
          >
            <ArrowLeft className="h-3.5 w-3.5" />
            Play vs AI
          </button>
        </div>
      </header>

      {/* BODY */}
      {isLoadingPuzzle && !puzzle ? (
        <div className="flex-1 flex items-center justify-center p-8 text-sm font-semibold text-[#576159]">
          Loading puzzle {currentPuzzleId}...
        </div>
      ) : loadError || !puzzle ? (
        <div className="flex-1 flex flex-col items-center justify-center p-8 gap-3">
          <p className="text-sm font-bold text-[#B71C1C]">
            {loadError ?? 'Unable to load puzzle.'}
          </p>
          <div className="flex gap-2">
            <button
              type="button"
              onClick={() => void loadPuzzleById(currentPuzzleId)}
              className="px-4 py-2 rounded bg-[#1F4FB2] text-white text-xs font-bold cursor-pointer"
            >
              Retry
            </button>
            <button
              type="button"
              onClick={onExitToLobby}
              className="px-4 py-2 rounded border border-[#8E968C] bg-white text-xs font-bold cursor-pointer"
            >
              Back to Lobby
            </button>
          </div>
        </div>
      ) : (
        <div className="flex-1 flex flex-col xl:flex-row min-h-0">
          {/* LEFT PANEL: TILE TRACKER */}
          <TileTracker
            unseenCounts={puzzle.unseenCounts}
            tilesInBag={puzzle.tilesInBag}
            botRackCount={puzzle.botRackCount}
            botName="Opponent"
            botAccent={catMeta.accent}
          />

          {/* CENTER PANEL: INTERACTIVE BOARD + WOODEN RACK */}
          <InteractiveBoardRack
            board={puzzle.board}
            playerRack={puzzle.playerRack}
            resetKey={puzzle.puzzleId}
            canInteract={!isSubmitting && !isLoadingPuzzle}
            drafts={drafts}
            onDraftsChange={setDrafts}
            ghostTiles={showSolutionOverlay ? revealedSolution?.tiles : null}
            lastMoveTint={catMeta.softBg}
            lastMoveAccent={catMeta.accent}
            errorToast={errorToast}
            onDismissError={() => setErrorToast(null)}
            onInteraction={() => setErrorToast(null)}
            renderActions={({ shuffleRack, recallAll }) => (
              <>
                <button
                  type="button"
                  disabled={isSubmitting || drafts.length === 0}
                  onClick={handleSubmitSolution}
                  style={{ backgroundColor: catMeta.accent }}
                  className="inline-flex items-center gap-1.5 px-4 py-2 rounded text-[13px] font-bold text-white hover:opacity-90 transition cursor-pointer disabled:opacity-45 disabled:cursor-not-allowed"
                >
                  <Send className="h-3.5 w-3.5" />
                  {isSubmitting ? 'Checking...' : 'Submit Solution'}
                </button>

                <button
                  type="button"
                  disabled={isSubmitting}
                  onClick={shuffleRack}
                  className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded text-[13px] font-bold border border-[#8E968C] bg-[#F7F8F4] hover:bg-white text-[#18211C] transition cursor-pointer disabled:opacity-45 disabled:cursor-not-allowed"
                >
                  <Shuffle className="h-3.5 w-3.5" />
                  Shuffle
                </button>

                <button
                  type="button"
                  disabled={isSubmitting || drafts.length === 0}
                  onClick={recallAll}
                  className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded text-[13px] font-bold border border-[#8E968C] bg-[#F7F8F4] hover:bg-white text-[#18211C] transition cursor-pointer disabled:opacity-45 disabled:cursor-not-allowed"
                >
                  <RotateCcw className="h-3.5 w-3.5" />
                  Recall Tiles
                </button>
              </>
            )}
          />

          {/* RIGHT PANEL: PUZZLE HUD */}
          <aside className="w-full xl:w-[364px] shrink-0 bg-[#F7F8F4] border-t xl:border-t-0 xl:border-l border-[#C9CFC5] overflow-y-auto">
            <div className="p-4 space-y-3.5">
              {/* 1. Puzzle Identity & Objective Card */}
              <section
                className="rounded-lg border p-3.5 space-y-2 bg-white"
                style={{ borderColor: catMeta.border }}
              >
                <div className="flex items-start justify-between gap-2">
                  <div>
                    <div className="flex items-center gap-2 flex-wrap">
                      <h2 className="font-num text-xl font-bold text-[#18211C] leading-none">
                        {puzzle.puzzleId}
                      </h2>
                      {puzzle.isHardBingo ? (
                        <span
                          className="inline-flex items-center gap-1 text-[10px] font-extrabold uppercase tracking-wide px-2 py-0.5 rounded text-white"
                          style={{
                            background: 'linear-gradient(90deg, #9F1239 0%, #D97706 100%)',
                          }}
                        >
                          <Crown className="h-3 w-3 text-[#FDE68A]" />
                          Hard Bingo
                        </span>
                      ) : (
                        <span
                          className="text-[10px] font-bold uppercase tracking-wide px-2 py-0.5 rounded text-white"
                          style={{ backgroundColor: catMeta.accent }}
                        >
                          {catMeta.label}
                        </span>
                      )}
                    </div>
                    <p className="mt-1 text-[11px] text-[#576159]">
                      Game #{puzzle.sourceGame} • Turn {puzzle.turnNum} • Bag: {puzzle.tilesInBag} •{' '}
                      <strong className="text-[#18211C]">{puzzle.difficulty}</strong>
                    </p>
                  </div>

                  {isCurrentSolved && (
                    <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full bg-[#E8F5E9] border border-[#A5D6A7] text-[#1D6B45] text-[10px] font-bold shrink-0">
                      <CheckCircle2 className="h-3 w-3" />
                      Solved
                    </span>
                  )}
                </div>

                <div
                  className="rounded-md px-3 py-2 text-xs leading-relaxed border"
                  style={{
                    backgroundColor: catMeta.softBg,
                    borderColor: catMeta.border,
                    color: '#18211C',
                  }}
                >
                  <div className="text-[10px] font-bold uppercase tracking-wider mb-0.5" style={{ color: catMeta.accent }}>
                    Objective
                  </div>
                  {puzzle.objectiveText}
                </div>
              </section>

              {/* 2. Scoreboard Snapshot */}
              <section className="space-y-1.5">
                <div className="grid grid-cols-2 gap-2">
                  <div className="px-3 py-2 bg-[#1F4FB2] border-b-[3px] border-[#1F4FB2] rounded-t-sm">
                    <div className="text-xs font-bold text-white">You</div>
                    <div className="font-num text-3xl font-bold leading-tight text-white">
                      {puzzle.scores.player}
                    </div>
                  </div>
                  <div
                    className="px-3 py-2 bg-white border-b-[3px] rounded-t-sm"
                    style={{ borderBottomColor: catMeta.accent }}
                  >
                    <div className="text-xs font-bold" style={{ color: catMeta.accent }}>
                      Opponent
                    </div>
                    <div className="font-num text-3xl font-bold leading-tight text-[#18211C]">
                      {puzzle.scores.bot}
                    </div>
                  </div>
                </div>
                <div className="text-xs font-bold text-[#18211C]">{diffText}</div>
              </section>

              <hr className="border-[#C9CFC5]" />

              {/* 3. Action Controls (Submit, Hint, Show Solution, Prev/Next) */}
              <section className="space-y-2">
                <button
                  type="button"
                  disabled={isSubmitting || drafts.length === 0}
                  onClick={handleSubmitSolution}
                  style={{ backgroundColor: catMeta.accent }}
                  className="w-full inline-flex items-center justify-center gap-2 px-4 py-2.5 rounded-md text-xs font-bold text-white shadow-xs hover:opacity-90 transition cursor-pointer disabled:opacity-45 disabled:cursor-not-allowed"
                >
                  <Send className="h-3.5 w-3.5" />
                  {isSubmitting
                    ? 'Evaluating Move...'
                    : drafts.length === 0
                      ? 'Place Tiles to Submit Solution'
                      : `Submit Solution (${drafts.length} tile${drafts.length === 1 ? '' : 's'})`}
                </button>

                <div className="grid grid-cols-2 gap-2">
                  <button
                    type="button"
                    disabled={isFetchingHint}
                    onClick={() => void handleRequestHint(1)}
                    className="inline-flex items-center justify-center gap-1.5 px-3 py-2 rounded-md text-xs font-bold border border-[#C9CFC5] bg-white hover:bg-[#FFFBEB] hover:border-[#F59E0B] text-[#18211C] transition cursor-pointer disabled:opacity-50"
                  >
                    <Lightbulb className="h-3.5 w-3.5 text-[#D97706]" />
                    Hint
                  </button>

                  <button
                    type="button"
                    disabled={isFetchingHint}
                    onClick={() => {
                      if (revealedSolution) {
                        setShowSolutionOverlay((v) => !v);
                      } else {
                        void handleRequestHint(2);
                      }
                    }}
                    className={`inline-flex items-center justify-center gap-1.5 px-3 py-2 rounded-md text-xs font-bold border transition cursor-pointer disabled:opacity-50 ${
                      showSolutionOverlay
                        ? 'bg-[#18211C] border-[#18211C] text-white'
                        : 'border-[#C9CFC5] bg-white hover:bg-[#F7F8F4] text-[#18211C]'
                    }`}
                  >
                    {showSolutionOverlay ? (
                      <>
                        <EyeOff className="h-3.5 w-3.5" />
                        Hide Solution
                      </>
                    ) : (
                      <>
                        <Eye className="h-3.5 w-3.5 text-[#1F4FB2]" />
                        Show Solution
                      </>
                    )}
                  </button>
                </div>

                <div className="grid grid-cols-2 gap-2">
                  <button
                    type="button"
                    onClick={() => handleNavigate(-1)}
                    className="inline-flex items-center justify-center gap-1 px-3 py-1.5 rounded-md text-xs font-bold border border-[#8E968C] bg-[#F7F8F4] hover:bg-white text-[#18211C] transition cursor-pointer"
                  >
                    <ChevronLeft className="h-3.5 w-3.5" />
                    Previous Puzzle
                  </button>

                  <button
                    type="button"
                    onClick={() => handleNavigate(1)}
                    className="inline-flex items-center justify-center gap-1 px-3 py-1.5 rounded-md text-xs font-bold border border-[#8E968C] bg-[#F7F8F4] hover:bg-white text-[#18211C] transition cursor-pointer"
                  >
                    Next Puzzle
                    <ChevronRight className="h-3.5 w-3.5" />
                  </button>
                </div>
              </section>

              {/* 4. Level 1 Tactical Hint Card */}
              {level1Hint && (
                <section className="rounded-lg border border-[#FCD34D] bg-[#FFFBEB] p-3 space-y-1">
                  <div className="flex items-center justify-between gap-2">
                    <span className="inline-flex items-center gap-1 text-[11px] font-bold uppercase tracking-wider text-[#B45309]">
                      <Lightbulb className="h-3.5 w-3.5" />
                      Tactical Hint
                    </span>
                    <span className="text-[10px] font-bold text-[#92400E] bg-[#FEF3C7] px-2 py-0.5 rounded">
                      {level1Hint.anchorLine} • {level1Hint.tilesUsed} tiles
                    </span>
                  </div>
                  <p className="text-xs text-[#78350F] leading-snug">{level1Hint.hintText}</p>
                </section>
              )}

              {/* 5. Verdict Feedback Card */}
              {attemptResult && (
                <section
                  className={`rounded-lg border p-3.5 space-y-2.5 ${
                    attemptResult.verdict === 'SOLVED'
                      ? 'bg-[#E8F5E9] border-[#81C784]'
                      : attemptResult.verdict === 'CLOSE'
                        ? 'bg-[#FFF8E1] border-[#FFD54F]'
                        : 'bg-[#FFEBEE] border-[#EF9A9A]'
                  }`}
                >
                  <div className="flex items-center justify-between gap-2">
                    <span
                      className={`inline-flex items-center gap-1.5 text-xs font-extrabold uppercase tracking-wide px-2.5 py-1 rounded text-white ${
                        attemptResult.verdict === 'SOLVED'
                          ? 'bg-[#1D6B45]'
                          : attemptResult.verdict === 'CLOSE'
                            ? 'bg-[#B45309]'
                            : 'bg-[#C62828]'
                      }`}
                    >
                      {attemptResult.verdict === 'SOLVED' ? (
                        <CheckCircle2 className="h-3.5 w-3.5" />
                      ) : attemptResult.verdict === 'CLOSE' ? (
                        <AlertTriangle className="h-3.5 w-3.5" />
                      ) : (
                        <XCircle className="h-3.5 w-3.5" />
                      )}
                      {attemptResult.verdict === 'SOLVED'
                        ? 'SOLVED!'
                        : attemptResult.verdict === 'CLOSE'
                          ? 'CLOSE — Try again'
                          : attemptResult.verdict === 'TRAP'
                            ? 'TRAP — Try again'
                            : 'MISSED — Try again'}
                    </span>

                    <span className="font-num text-sm font-bold text-[#18211C]">
                      +{attemptResult.playerScore} pts
                    </span>
                  </div>

                  <div className="text-xs space-y-1">
                    <div>
                      <span className="font-bold text-[#1F4FB2]">Your move: </span>
                      <span className="font-mono-tech font-bold text-[#18211C]">
                        {attemptResult.playerEquation}
                      </span>{' '}
                      <span className="text-[#576159]">({attemptResult.tilesUsed} tiles)</span>
                    </div>

                    {attemptResult.solved && attemptResult.bestMoveSummary && (
                      <div>
                        <span className="font-bold text-[#1D6B45]">Engine best: </span>
                        <span className="font-mono-tech font-bold text-[#18211C]">
                          {attemptResult.bestMoveSummary}
                        </span>{' '}
                        <span className="text-[#576159]">(+{attemptResult.bestMoveScore} pts)</span>
                      </div>
                    )}
                  </div>

                  <p className="text-xs text-[#2D3832] leading-snug">{attemptResult.feedback}</p>

                  {attemptResult.solved &&
                    attemptResult.hardTags &&
                    attemptResult.hardTags.length > 0 && (
                      <div className="pt-1 space-y-1">
                        <div className="inline-flex items-center gap-1 text-[10px] font-extrabold uppercase tracking-wider text-[#9F1239]">
                          <Crown className="h-3 w-3 text-[#D97706]" />
                          Hard Bingo Traits
                        </div>
                        <div className="flex flex-wrap gap-1.5">
                          {attemptResult.hardTags.map((tag) => (
                            <span
                              key={tag}
                              className="px-2 py-0.5 rounded-full text-[10px] font-bold bg-[#FFF1F2] text-[#9F1239] border border-[#FDA4AF]"
                            >
                              {tag}
                            </span>
                          ))}
                        </div>
                      </div>
                    )}

                  {attemptResult.solved && (
                    <div className="flex flex-wrap gap-2 pt-1">
                      {revealedSolution && (
                        <button
                          type="button"
                          onClick={() => setShowSolutionOverlay((v) => !v)}
                          className="flex-1 inline-flex items-center justify-center gap-1.5 px-2.5 py-1.5 rounded text-xs font-bold border border-[#1D6B45] bg-white text-[#1D6B45] hover:bg-[#F1F8E9] cursor-pointer transition"
                        >
                          {showSolutionOverlay ? (
                            <>
                              <EyeOff className="h-3.5 w-3.5" />
                              Hide Solution
                            </>
                          ) : (
                            <>
                              <Eye className="h-3.5 w-3.5" />
                              Toggle Solution on Board
                            </>
                          )}
                        </button>
                      )}
                      <button
                        type="button"
                        onClick={() => handleNavigate(1)}
                        className="inline-flex items-center justify-center gap-1 px-3 py-1.5 rounded text-xs font-bold bg-[#1D6B45] text-white hover:opacity-90 cursor-pointer transition"
                      >
                        Next Puzzle
                        <ChevronRight className="h-3.5 w-3.5" />
                      </button>
                    </div>
                  )}
                </section>
              )}

              {/* Revealed Solution Summary (when Level 2 clicked before solving) */}
              {revealedSolution && !attemptResult?.solved && (
                <section className="rounded-lg border border-[#BFDBFE] bg-[#EFF6FF] p-3 space-y-2">
                  <div className="flex items-center justify-between gap-2">
                    <span className="inline-flex items-center gap-1 text-[11px] font-bold uppercase tracking-wider text-[#1F4FB2]">
                      <Sparkles className="h-3.5 w-3.5" />
                      Solution Revealed
                    </span>
                    <span className="font-num text-xs font-bold text-[#1F4FB2]">
                      +{revealedSolution.score} pts
                    </span>
                  </div>
                  <div className="font-mono-tech text-sm font-bold text-[#18211C]">
                    {revealedSolution.summary}
                  </div>
                  {revealedSolution.hardTags && revealedSolution.hardTags.length > 0 && (
                    <div className="space-y-1">
                      <div className="inline-flex items-center gap-1 text-[10px] font-extrabold uppercase tracking-wider text-[#9F1239]">
                        <Crown className="h-3 w-3 text-[#D97706]" />
                        Hard Bingo Traits
                      </div>
                      <div className="flex flex-wrap gap-1.5">
                        {revealedSolution.hardTags.map((tag) => (
                          <span
                            key={tag}
                            className="px-2 py-0.5 rounded-full text-[10px] font-bold bg-[#FFF1F2] text-[#9F1239] border border-[#FDA4AF]"
                          >
                            {tag}
                          </span>
                        ))}
                      </div>
                    </div>
                  )}
                  <button
                    type="button"
                    onClick={() => setShowSolutionOverlay((v) => !v)}
                    className="w-full inline-flex items-center justify-center gap-1.5 px-3 py-1.5 rounded text-xs font-bold border border-[#1F4FB2] bg-white text-[#1F4FB2] hover:bg-[#DBEAFE]/40 cursor-pointer transition"
                  >
                    {showSolutionOverlay ? (
                      <>
                        <EyeOff className="h-3.5 w-3.5" />
                        Hide Solution on Board
                      </>
                    ) : (
                      <>
                        <Eye className="h-3.5 w-3.5" />
                        Toggle Solution on Board
                      </>
                    )}
                  </button>
                </section>
              )}

              <hr className="border-[#C9CFC5]" />

              {/* 6. Progress Bar & Streak Counter */}
              <section className="rounded-lg bg-white border border-[#C9CFC5] p-3 space-y-2">
                <div className="flex items-center justify-between text-xs">
                  <span className="font-bold text-[#18211C]">
                    Solved {solvedCount.toLocaleString()} / {totalCount.toLocaleString()}
                  </span>
                  <span className="inline-flex items-center gap-1 font-bold text-[#B45309]">
                    <Flame className="h-3.5 w-3.5" />
                    Streak {streak.current}
                    {streak.best > 0 && (
                      <span className="text-[10px] font-semibold text-[#576159]">
                        (Best {streak.best})
                      </span>
                    )}
                  </span>
                </div>

                <div className="h-2 w-full rounded-full bg-[#E3E7E0] overflow-hidden">
                  <div
                    className="h-full rounded-full transition-all duration-300"
                    style={{
                      width: `${Math.max(solvedCount > 0 ? 2 : 0, progressPct)}%`,
                      backgroundColor: '#1D6B45',
                    }}
                  />
                </div>

                <div className="flex items-center justify-between text-[11px] text-[#576159]">
                  <span>
                    Filter:{' '}
                    <strong className="text-[#18211C]">{getFilterLabel(selectedCategory)}</strong>
                    {currentIdxInList >= 0 && (
                      <>
                        {' '}
                        ({currentIdxInList + 1} / {activeList.length.toLocaleString()})
                      </>
                    )}
                  </span>
                  <button
                    type="button"
                    onClick={() => setDrawerOpen(true)}
                    className="font-bold text-[#1F4FB2] hover:underline cursor-pointer"
                  >
                    Filter / Browse
                  </button>
                </div>
              </section>
            </div>
          </aside>
        </div>
      )}

      {/* Puzzle Browser Drawer */}
      <PuzzleBrowserDrawer
        isOpen={drawerOpen}
        puzzles={puzzles}
        activePuzzleId={currentPuzzleId}
        selectedCategory={selectedCategory}
        onSelectCategory={handleCategoryChange}
        solvedIds={solvedIds}
        onSelectPuzzle={(id) => setCurrentPuzzleId(id)}
        onClose={() => setDrawerOpen(false)}
      />
    </div>
  );
}
