import { useEffect, useState } from 'react';
import {
  ArrowLeftRight,
  Eye,
  EyeOff,
  GraduationCap,
  Plus,
  RotateCcw,
  Send,
  Shuffle,
  SkipForward,
  Trophy,
} from 'lucide-react';
import { ApiError, exchangeTiles, passTurn, playMove } from '../api/client';
import type { GameStateResponse } from '../types/api';
import { EvalBar } from './EvalBar';
import { GameOverModal } from './GameOverModal';
import { InteractiveBoardRack, type DraftPlacement } from './InteractiveBoardRack';
import { TileTracker } from './TileTracker';
import { WinChanceChart } from './WinChanceChart';

interface GameStudioProps {
  gameState: GameStateResponse;
  onGameStateChange: (next: GameStateResponse) => void;
  onNewGame: () => void;
  onRematch: () => Promise<void>;
}

function softTintForBot(botId: string): string {
  if (botId === 'ORCA') return '#E0F2F1';
  if (botId === 'ABACUS') return '#ECEFF1';
  return '#FFEBEE';
}

export function GameStudio({
  gameState,
  onGameStateChange,
  onNewGame,
  onRematch,
}: GameStudioProps) {
  const [drafts, setDrafts] = useState<DraftPlacement[]>([]);
  const [isExchangeMode, setIsExchangeMode] = useState(false);
  const [exchangeIndices, setExchangeIndices] = useState<number[]>([]);

  const [coachVisible, setCoachVisible] = useState<boolean>(gameState.coachEnabled);
  const [showBestMoveOverlay, setShowBestMoveOverlay] = useState(false);

  const [isSubmitting, setIsSubmitting] = useState(false);
  const [isRematching, setIsRematching] = useState(false);
  const [errorToast, setErrorToast] = useState<{ en: string; th?: string } | null>(null);
  const [showGameOverModal, setShowGameOverModal] = useState(false);

  const isGameOver = gameState.status === 'GAME_OVER';
  const botAccent = gameState.bot.accentColor;
  const botTint = softTintForBot(gameState.bot.id);
  const canInteract = gameState.isPlayerTurn && !isGameOver && !isSubmitting;

  const turnResetKey = `${gameState.gameId}:${gameState.moveHistory.length}`;

  // Reset turn interaction state whenever the server delivers a new game or turn
  useEffect(() => {
    setDrafts([]);
    setIsExchangeMode(false);
    setExchangeIndices([]);
    setShowBestMoveOverlay(false);
  }, [gameState.gameId, gameState.playerRack, gameState.moveHistory.length]);

  useEffect(() => {
    setCoachVisible(gameState.coachEnabled);
  }, [gameState.gameId, gameState.coachEnabled]);

  useEffect(() => {
    setShowGameOverModal(isGameOver);
  }, [isGameOver, gameState.gameId]);

  const currentWinProb =
    gameState.winChanceHistory.length > 0
      ? gameState.winChanceHistory[gameState.winChanceHistory.length - 1].winProb
      : 0.5;

  const handleToggleExchangeIndex = (rackIndex: number) => {
    setExchangeIndices((prev) =>
      prev.includes(rackIndex)
        ? prev.filter((i) => i !== rackIndex)
        : prev.length < gameState.maxSwappableTiles
          ? [...prev, rackIndex]
          : prev
    );
  };

  const handleSubmitPlay = async () => {
    if (!canInteract || drafts.length === 0) return;
    setErrorToast(null);
    setIsSubmitting(true);
    try {
      const nextState = await playMove(gameState.gameId, {
        placements: drafts.map((d) => ({
          row: d.row,
          col: d.col,
          rackIndex: d.rackIndex,
          ...(d.blankSymbol ? { blankSymbol: d.blankSymbol } : {}),
        })),
      });
      onGameStateChange(nextState);
    } catch (err) {
      if (err instanceof ApiError) {
        setErrorToast({ en: err.message, th: err.errorTh });
      } else {
        setErrorToast({ en: 'Failed to submit move.' });
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  const handleExchangeButton = async () => {
    if (!canInteract) return;
    if (!isExchangeMode) {
      if (!gameState.canSwap) {
        setErrorToast({
          en: 'Exchange requires at least 5 tiles remaining in the bag.',
          th: 'เปลี่ยนเบี้ยได้เมื่อมีเบี้ยเหลือในถุงอย่างน้อย 5 ตัว',
        });
        return;
      }
      setDrafts([]);
      setExchangeIndices([]);
      setErrorToast(null);
      setIsExchangeMode(true);
      return;
    }

    if (exchangeIndices.length === 0) {
      setIsExchangeMode(false);
      return;
    }

    setErrorToast(null);
    setIsSubmitting(true);
    try {
      const nextState = await exchangeTiles(gameState.gameId, {
        rackIndices: exchangeIndices,
      });
      onGameStateChange(nextState);
    } catch (err) {
      if (err instanceof ApiError) {
        setErrorToast({ en: err.message, th: err.errorTh });
      } else {
        setErrorToast({ en: 'Tile exchange failed.' });
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  const handlePassTurn = async () => {
    if (!canInteract) return;
    setErrorToast(null);
    setDrafts([]);
    setIsExchangeMode(false);
    setIsSubmitting(true);
    try {
      const nextState = await passTurn(gameState.gameId);
      onGameStateChange(nextState);
    } catch (err) {
      if (err instanceof ApiError) {
        setErrorToast({ en: err.message, th: err.errorTh });
      } else {
        setErrorToast({ en: 'Pass turn failed.' });
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  const handleRematchClick = async () => {
    setIsRematching(true);
    try {
      await onRematch();
    } finally {
      setIsRematching(false);
    }
  };

  const statusText = isGameOver
    ? 'Game over'
    : isSubmitting
      ? `${gameState.bot.name} is thinking...`
      : isExchangeMode
        ? 'Exchanging tiles'
        : 'Your turn';

  const statusColor = isGameOver
    ? '#18211C'
    : isSubmitting
      ? botAccent
      : isExchangeMode
        ? '#8A6A12'
        : '#1F4FB2';

  const spread = gameState.scores.spread;
  const diffText =
    spread === 0
      ? 'Scores are level'
      : spread > 0
        ? `You lead by ${spread}`
        : `${gameState.bot.name} leads by ${-spread}`;

  const coachEval = gameState.lastCoachEval;

  return (
    <div className="min-h-screen flex flex-col bg-[#DDE1D9] text-[#18211C]">
      {/* TOP HEADER BAR */}
      <header className="bg-[#F7F8F4] border-b-2 border-[#18211C] px-4 sm:px-5 py-2.5 flex flex-wrap items-center justify-between gap-3 sticky top-0 z-30">
        <div className="flex flex-wrap items-center gap-4">
          <div className="flex items-center gap-2">
            <span className="w-7 h-7 rounded bg-[#1F4D3A] text-[#FBF5E1] font-num font-bold text-sm inline-flex items-center justify-center">
              =
            </span>
            <span className="font-num text-xl font-bold text-[#18211C]">A-Math Studio</span>
          </div>

          <span
            className="text-[13px] font-bold inline-flex items-center gap-1.5 min-w-[130px]"
            style={{ color: statusColor }}
          >
            {isSubmitting && (
              <span
                className="w-2 h-2 rounded-full animate-ping"
                style={{ backgroundColor: botAccent }}
              />
            )}
            {statusText}
          </span>

          <span className="text-[13px] text-[#576159]">
            Tiles in bag: <strong className="text-[#18211C] font-num">{gameState.tilesInBag}</strong>
          </span>
        </div>

        <div className="flex items-center gap-2">
          {isGameOver && !showGameOverModal && (
            <button
              type="button"
              onClick={() => setShowGameOverModal(true)}
              style={{ backgroundColor: botAccent }}
              className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded text-xs font-bold text-white cursor-pointer hover:opacity-90 transition"
            >
              <Trophy className="h-3.5 w-3.5" />
              Match Summary
            </button>
          )}

          <button
            type="button"
            onClick={() => {
              const next = !coachVisible;
              setCoachVisible(next);
              if (!next) setShowBestMoveOverlay(false);
            }}
            className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded text-xs font-bold border cursor-pointer transition ${
              coachVisible
                ? 'bg-[#18211C] border-[#18211C] text-white'
                : 'bg-[#F7F8F4] border-[#8E968C] text-[#18211C] hover:bg-white'
            }`}
          >
            <GraduationCap className="h-3.5 w-3.5" />
            {coachVisible ? 'Coach ON' : 'Coach OFF'}
          </button>

          <button
            type="button"
            onClick={onNewGame}
            className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded text-xs font-bold border border-[#8E968C] bg-[#F7F8F4] hover:bg-white text-[#18211C] cursor-pointer transition"
          >
            <Plus className="h-3.5 w-3.5" />
            New Game
          </button>
        </div>
      </header>

      {/* 3-COLUMN WORKSPACE */}
      <div className="flex-1 flex flex-col xl:flex-row min-h-0">
        {/* LEFT PANEL: TILE TRACKER */}
        <TileTracker
          unseenCounts={gameState.unseenCounts}
          tilesInBag={gameState.tilesInBag}
          botRackCount={gameState.botRackCount}
          botName={gameState.bot.name}
          botAccent={botAccent}
        />

        {/* CENTER PANEL: EVAL BAR + 15x15 BOARD + PLAYER RACK */}
        <InteractiveBoardRack
          board={gameState.board}
          playerRack={gameState.playerRack}
          resetKey={turnResetKey}
          canInteract={canInteract}
          isExchangeMode={isExchangeMode}
          exchangeIndices={exchangeIndices}
          maxSwappableTiles={gameState.maxSwappableTiles}
          onToggleExchangeIndex={handleToggleExchangeIndex}
          drafts={drafts}
          onDraftsChange={setDrafts}
          ghostTiles={
            showBestMoveOverlay && coachVisible ? gameState.lastCoachEval?.bestMoveTiles : null
          }
          lastMoveTint={botTint}
          lastMoveAccent={botAccent}
          errorToast={errorToast}
          onDismissError={() => setErrorToast(null)}
          onInteraction={() => setErrorToast(null)}
          leftRail={
            <EvalBar
              playerWinProb={currentWinProb}
              isGameOver={isGameOver}
              botAccent={botAccent}
            />
          }
          renderActions={({ shuffleRack, recallAll }) => (
            <>
              <button
                type="button"
                disabled={!canInteract || isExchangeMode || drafts.length === 0}
                onClick={handleSubmitPlay}
                className="inline-flex items-center gap-1.5 px-4 py-2 rounded text-[13px] font-bold text-white bg-[#1F4FB2] hover:opacity-90 transition cursor-pointer disabled:opacity-45 disabled:cursor-not-allowed"
              >
                <Send className="h-3.5 w-3.5" />
                Play Equation
              </button>

              <button
                type="button"
                disabled={!canInteract || (!isExchangeMode && !gameState.canSwap)}
                onClick={handleExchangeButton}
                className={`inline-flex items-center gap-1.5 px-3.5 py-2 rounded text-[13px] font-bold border transition cursor-pointer disabled:opacity-45 disabled:cursor-not-allowed ${
                  isExchangeMode
                    ? 'bg-[#18211C] border-[#18211C] text-white'
                    : 'bg-[#F7F8F4] border-[#8E968C] text-[#18211C] hover:bg-white'
                }`}
              >
                <ArrowLeftRight className="h-3.5 w-3.5" />
                {isExchangeMode
                  ? exchangeIndices.length === 0
                    ? 'Cancel Exchange'
                    : `Confirm Exchange (${exchangeIndices.length})`
                  : 'Exchange'}
              </button>

              <button
                type="button"
                disabled={!canInteract || isExchangeMode}
                onClick={shuffleRack}
                className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded text-[13px] font-bold border border-[#8E968C] bg-[#F7F8F4] hover:bg-white text-[#18211C] transition cursor-pointer disabled:opacity-45 disabled:cursor-not-allowed"
              >
                <Shuffle className="h-3.5 w-3.5" />
                Shuffle
              </button>

              <button
                type="button"
                disabled={!canInteract || isExchangeMode || drafts.length === 0}
                onClick={recallAll}
                className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded text-[13px] font-bold border border-[#8E968C] bg-[#F7F8F4] hover:bg-white text-[#18211C] transition cursor-pointer disabled:opacity-45 disabled:cursor-not-allowed"
              >
                <RotateCcw className="h-3.5 w-3.5" />
                Recall Tiles
              </button>

              <button
                type="button"
                disabled={!canInteract || isExchangeMode}
                onClick={handlePassTurn}
                className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded text-[13px] font-bold border border-[#8E968C] bg-[#F7F8F4] hover:bg-white text-[#18211C] transition cursor-pointer disabled:opacity-45 disabled:cursor-not-allowed"
              >
                <SkipForward className="h-3.5 w-3.5" />
                Pass Turn
              </button>
            </>
          )}
        />

        {/* RIGHT PANEL: SCOREBOARD + TELEMETRY + WIN CHART + COACH + MOVE HISTORY */}
        <aside className="w-full xl:w-[356px] shrink-0 bg-[#F7F8F4] border-t xl:border-t-0 xl:border-l border-[#C9CFC5] overflow-y-auto">
          <div className="p-4 space-y-3.5">
            {/* 1. Scoreboard + Live Engine Telemetry Strip */}
            <section className="space-y-2">
              <div className="grid grid-cols-2 gap-2">
                {/* Player Column */}
                {(() => {
                  const playerActive = gameState.isPlayerTurn && !isGameOver && !isSubmitting;
                  return (
                    <div
                      className="px-3 py-2 border-b-[3px] transition-colors"
                      style={{
                        backgroundColor: playerActive ? '#1F4FB2' : 'transparent',
                        borderBottomColor: '#1F4FB2',
                      }}
                    >
                      <div
                        className="text-xs font-bold"
                        style={{ color: playerActive ? '#FFFFFF' : '#1F4FB2' }}
                      >
                        You
                      </div>
                      <div
                        className="font-num text-4xl font-bold leading-tight"
                        style={{ color: playerActive ? '#FFFFFF' : '#18211C' }}
                      >
                        {gameState.scores.player}
                      </div>
                    </div>
                  );
                })()}

                {/* Bot Column */}
                {(() => {
                  const botActive = (!gameState.isPlayerTurn || isSubmitting) && !isGameOver;
                  return (
                    <div
                      className="px-3 py-2 border-b-[3px] transition-colors"
                      style={{
                        backgroundColor: botActive ? botAccent : 'transparent',
                        borderBottomColor: botAccent,
                      }}
                    >
                      <div className="flex items-center gap-1.5 flex-wrap">
                        <span
                          className="text-xs font-bold"
                          style={{ color: botActive ? '#FFFFFF' : botAccent }}
                        >
                          {gameState.bot.name}
                        </span>
                        <span
                          className="text-[9px] font-bold px-1.5 py-0.5 rounded leading-none"
                          style={{
                            backgroundColor: botActive ? 'rgba(0,0,0,0.22)' : botTint,
                            color: botActive ? '#FFFFFF' : botAccent,
                          }}
                        >
                          {gameState.bot.tagline}
                        </span>
                      </div>
                      <div
                        className="font-num text-4xl font-bold leading-tight"
                        style={{ color: botActive ? '#FFFFFF' : '#18211C' }}
                      >
                        {gameState.scores.bot}
                      </div>
                    </div>
                  );
                })()}
              </div>

              <div className="text-[13px] font-bold text-[#18211C]">{diffText}</div>
              <p className="text-xs text-[#576159] leading-snug">
                {gameState.lastBotTelemetry.summary}
              </p>

              {/* Live Engine Telemetry Strip */}
              <div
                className="flex items-center gap-2 px-2.5 py-1.5 rounded border text-[11px] font-mono-tech transition-colors"
                style={{
                  backgroundColor: isSubmitting ? botTint : '#FFFFFF',
                  borderColor: isSubmitting ? botAccent : '#C9CFC5',
                  color: isSubmitting ? botAccent : '#576159',
                }}
              >
                <span
                  className={`w-2 h-2 rounded-full shrink-0 ${isSubmitting ? 'animate-pulse' : ''}`}
                  style={{ backgroundColor: isSubmitting ? botAccent : '#576159' }}
                />
                <span className={`truncate ${isSubmitting ? 'font-bold' : ''}`}>
                  {isSubmitting
                    ? `${gameState.bot.name} Thinking...`
                    : gameState.lastBotTelemetry.label}
                </span>
              </div>
            </section>

            <hr className="border-[#C9CFC5]" />

            {/* 2. Your Win Chance Chart */}
            <WinChanceChart
              history={gameState.winChanceHistory}
              botAccent={botAccent}
              botName={gameState.bot.name}
            />

            <hr className="border-[#C9CFC5]" />

            {/* 3. Coach Card */}
            <section className="space-y-2">
              <div className="flex items-baseline justify-between">
                <h3 className="text-sm font-bold text-[#18211C]">Coach</h3>
                <span className="text-[11px] text-[#576159]">LightGBM + Taipan 2.0</span>
              </div>

              {!coachVisible ? (
                <p className="text-xs text-[#576159] leading-relaxed">
                  Coach is hidden. Toggle &ldquo;Coach OFF&rdquo; in the top bar to show move grades
                  and best-move hints.
                </p>
              ) : !coachEval ? (
                <p className="text-xs text-[#576159] leading-relaxed">
                  Play, exchange, or pass. After each turn, the coach grades your move, shows how
                  your win chance changed, and highlights the AI&apos;s best move.
                </p>
              ) : (
                <div className="space-y-2.5">
                  <div className="flex items-center justify-between gap-2">
                    <span
                      className="text-xs font-bold px-2.5 py-1 rounded text-white"
                      style={{ backgroundColor: coachEval.colorHex }}
                    >
                      {coachEval.verdict}
                    </span>
                    <span
                      className="text-xs font-bold font-num"
                      style={{
                        color:
                          coachEval.winProbDelta >= -1.5
                            ? '#1D6B45'
                            : coachEval.winProbDelta >= -7
                              ? '#8A5A00'
                              : '#A3271B',
                      }}
                    >
                      {coachEval.winProbDelta >= 0 ? '+' : ''}
                      {coachEval.winProbDelta.toFixed(1)}% win chance
                    </span>
                  </div>

                  <div className="grid grid-cols-[54px_1fr] gap-x-2 gap-y-1 text-xs">
                    <span className="font-bold text-[#1F4FB2]">You</span>
                    <span className="text-[#18211C]">{coachEval.playerMoveSummary}</span>
                    <span className="font-bold text-[#18211C]">AI best</span>
                    <span className="text-[#18211C]">{coachEval.bestMoveSummary}</span>
                  </div>

                  {coachEval.reasons.length > 0 && (
                    <div className="space-y-1">
                      {coachEval.reasons.map((r, idx) => (
                        <p key={idx} className="text-xs text-[#576159] leading-snug">
                          {r}
                        </p>
                      ))}
                    </div>
                  )}

                  {coachEval.bestMoveTiles.length > 0 && (
                    <button
                      type="button"
                      disabled={isSubmitting}
                      onClick={() => setShowBestMoveOverlay((v) => !v)}
                      className={`w-full inline-flex items-center justify-center gap-1.5 px-3 py-1.5 rounded text-xs font-bold border transition cursor-pointer ${
                        showBestMoveOverlay
                          ? 'bg-[#18211C] border-[#18211C] text-white'
                          : 'bg-white border-[#8E968C] text-[#18211C] hover:bg-[#F7F8F4]'
                      }`}
                    >
                      {showBestMoveOverlay ? (
                        <>
                          <EyeOff className="h-3.5 w-3.5" />
                          Hide best move
                        </>
                      ) : (
                        <>
                          <Eye className="h-3.5 w-3.5" />
                          Show best move on board
                        </>
                      )}
                    </button>
                  )}
                </div>
              )}
            </section>

            <hr className="border-[#C9CFC5]" />

            {/* 4. Move History */}
            <section className="space-y-2">
              <h3 className="text-sm font-bold text-[#18211C]">Move history</h3>
              <div className="max-h-[168px] overflow-y-auto space-y-0.5 pr-1">
                {gameState.moveHistory.length === 0 ? (
                  <p className="text-xs text-[#576159]">
                    No moves yet. Your first move will appear here.
                  </p>
                ) : (
                  gameState.moveHistory.map((line, i) => {
                    const isPlayerLine = line.includes('You:');
                    return (
                      <div
                        key={`${i}-${line}`}
                        className="text-xs text-[#18211C] py-1 pl-2 border-b border-[#C9CFC5] border-l-[3px]"
                        style={{
                          borderLeftColor: isPlayerLine ? '#1F4FB2' : botAccent,
                        }}
                      >
                        {line}
                      </div>
                    );
                  })
                )}
              </div>
            </section>
          </div>
        </aside>
      </div>

      {/* Post-Game Summary Modal */}
      {isGameOver && showGameOverModal && (
        <GameOverModal
          state={gameState}
          isRematching={isRematching}
          onInspectBoard={() => setShowGameOverModal(false)}
          onNewOpponent={onNewGame}
          onRematch={handleRematchClick}
        />
      )}
    </div>
  );
}
