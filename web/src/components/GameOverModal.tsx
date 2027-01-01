import { Eye, RotateCcw, Sparkles, TrendingUp, Trophy, Users } from 'lucide-react';
import type { GameStateResponse, WinChancePointDto } from '../types/api';

interface GameOverModalProps {
  state: GameStateResponse;
  isRematching: boolean;
  onInspectBoard: () => void;
  onNewOpponent: () => void;
  onRematch: () => void;
}

const SPARK_W = 360;
const SPARK_H = 66;
const PAD_L = 26;
const PAD_R = 8;
const PAD_T = 7;
const PAD_B = 7;
const PLOT_W = SPARK_W - PAD_L - PAD_R;
const PLOT_H = SPARK_H - PAD_T - PAD_B;
const MID_Y = PAD_T + PLOT_H / 2;

function buildCoachTakeaway(
  state: GameStateResponse,
  peakWinProb: number,
  minWinProb: number
): string {
  const { player: playerScore, bot: botScore, spread } = state.scores;
  const botName = state.bot.name;
  const perf = state.playerStats;
  const hasCoach = perf.analyzedTurns > 0;
  const won = playerScore > botScore;
  const lost = botScore > playerScore;

  if (won && minWinProb <= 0.35) {
    return `Resilient comeback — rallied from a ${Math.round(minWinProb * 100)}% low to defeat ${botName}.`;
  }
  if (hasCoach && perf.blunders === 0 && won) {
    return `Clinical match — 0 blunders and ${perf.bestMoves} best move${perf.bestMoves === 1 ? '' : 's'} against ${botName}.`;
  }
  if (hasCoach && perf.blunders === 0) {
    return `Solid discipline — 0 blunders (${perf.avgWinLoss.toFixed(1)}% avg loss) in a tight battle.`;
  }
  if (Math.abs(spread) <= 25) {
    if (won) return `Razor-thin victory — held your nerve down the final stretch.`;
    if (lost) return `Down to the wire — just ${Math.abs(spread)} pts separated you from ${botName}.`;
    return `Dead even from start to finish — a balanced tactical duel.`;
  }
  if (lost && peakWinProb >= 0.65) {
    return `Strong pressure (peaked at ${Math.round(peakWinProb * 100)}%) before ${botName} swung it late.`;
  }
  if (hasCoach) {
    if (perf.bestMoves >= 3) {
      return `Found ${perf.bestMoves} top-engine moves — trimming ${perf.blunders} blunder${perf.blunders === 1 ? '' : 's'} can flip the match.`;
    }
    return `Cutting ${perf.blunders} costly blunder${perf.blunders === 1 ? '' : 's'} (${perf.avgWinLoss.toFixed(1)}% avg loss) is the biggest upside.`;
  }
  if (won) {
    return `Commanding control — outpaced ${botName} by ${spread} pts.`;
  }
  return `${botName} built steady momentum — inspect the board to spot key openings.`;
}

export function GameOverModal({
  state,
  isRematching,
  onInspectBoard,
  onNewOpponent,
  onRematch,
}: GameOverModalProps) {
  const { player: playerScore, bot: botScore, spread } = state.scores;
  const botName = state.bot.name;
  const botAccent = state.bot.accentColor;

  let bannerTitle: string;
  let bannerHex: string;
  if (playerScore > botScore) {
    bannerTitle = 'Victory!';
    bannerHex = '#1F4FB2';
  } else if (botScore > playerScore) {
    bannerTitle = 'Defeat';
    bannerHex = botAccent;
  } else {
    bannerTitle = 'Draw';
    bannerHex = '#455A64';
  }

  const perf = state.playerStats;
  const hasCoachData = perf.analyzedTurns > 0;
  const spreadLabel = spread === 0 ? 'EVEN' : `${spread > 0 ? '+' : ''}${spread} pts`;

  const history: WinChancePointDto[] =
    state.winChanceHistory.length > 0
      ? state.winChanceHistory
      : [{ turn: 0, winProb: 0.5, isPlayerMove: true, summary: 'Start', grade: null }];

  let peakWinProb = history[0].winProb;
  let minWinProb = history[0].winProb;
  let peakIdx = 0;
  for (let i = 0; i < history.length; i++) {
    const wp = Math.max(0, Math.min(1, history[i].winProb));
    if (wp > peakWinProb) {
      peakWinProb = wp;
      peakIdx = i;
    }
    if (wp < minWinProb) {
      minWinProb = wp;
    }
  }

  const n = history.length;
  const coords =
    n === 1
      ? [
          { x: PAD_L, y: PAD_T + (1 - Math.max(0, Math.min(1, history[0].winProb))) * PLOT_H },
          {
            x: PAD_L + PLOT_W,
            y: PAD_T + (1 - Math.max(0, Math.min(1, history[0].winProb))) * PLOT_H,
          },
        ]
      : history.map((pt, i) => ({
          x: PAD_L + (PLOT_W * i) / (n - 1),
          y: PAD_T + (1 - Math.max(0, Math.min(1, pt.winProb))) * PLOT_H,
        }));

  const polylinePts = coords.map((p) => `${p.x.toFixed(1)},${p.y.toFixed(1)}`).join(' ');
  const areaPolygon = [
    `${coords[0].x.toFixed(1)},${MID_Y.toFixed(1)}`,
    ...coords.map((p) => `${p.x.toFixed(1)},${p.y.toFixed(1)}`),
    `${coords[coords.length - 1].x.toFixed(1)},${MID_Y.toFixed(1)}`,
  ].join(' ');

  const totalTurns =
    history[history.length - 1]?.turn || state.moveHistory.length || perf.turns;
  const lastCoord = coords[coords.length - 1];
  const finalWinProb = history[history.length - 1].winProb;
  const finalDotColor =
    finalWinProb > 0.505 ? '#1F4FB2' : finalWinProb < 0.495 ? botAccent : '#576159';
  const coachTakeaway = buildCoachTakeaway(state, peakWinProb, minWinProb);

  return (
    <div className="fixed inset-0 z-50 bg-black/50 backdrop-blur-[1px] flex items-center justify-center p-4 sm:p-6 overflow-y-auto">
      <div className="w-full max-w-lg max-h-[92vh] overflow-y-auto bg-[#F7F8F4] border border-[#C9CFC5] rounded-xl shadow-2xl">
        {/* Top Result Banner */}
        <div className="px-6 py-5 text-white" style={{ backgroundColor: bannerHex }}>
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-center gap-2.5">
              <Trophy className="h-6 w-6 text-white/90" />
              <h2 className="font-num text-3xl font-bold tracking-tight">{bannerTitle}</h2>
            </div>
            <span className="text-[11px] font-bold bg-black/25 px-2.5 py-1 rounded">
              vs {botName} • {state.bot.tagline}
            </span>
          </div>
          <p className="mt-1.5 text-sm text-white/90">
            {state.endReason || 'Match completed'}
          </p>
        </div>

        <div className="p-6 space-y-4">
          {/* Score Comparison + Match Momentum */}
          <div className="bg-white border border-[#C9CFC5] rounded-lg p-4 space-y-3">
            <div className="grid grid-cols-[1fr_auto_1fr] items-center gap-3">
              <div className="text-center rounded-md py-2.5 px-3 bg-[#FAFBFA] border-b-[3px] border-[#1F4FB2]">
                <div className="text-xs font-bold text-[#1F4FB2]">You</div>
                <div className="font-num text-4xl font-bold text-[#18211C]">{playerScore}</div>
              </div>

              <span
                className="font-num text-sm font-bold px-3 py-1 rounded-full bg-[#F7F8F4] border border-[#C9CFC5]"
                style={{
                  color: spread > 0 ? '#1F4FB2' : spread < 0 ? botAccent : '#576159',
                }}
              >
                {spreadLabel}
              </span>

              <div
                className="text-center rounded-md py-2.5 px-3 bg-[#FAFBFA] border-b-[3px]"
                style={{ borderBottomColor: botAccent }}
              >
                <div className="text-xs font-bold" style={{ color: botAccent }}>
                  {botName}
                </div>
                <div className="font-num text-4xl font-bold text-[#18211C]">{botScore}</div>
              </div>
            </div>

            {/* Match Momentum Sparkline & Coach Takeaway */}
            <div className="rounded-lg bg-[#F7F8F4] border border-[#E3E7E0] p-3 space-y-2.5">
              <div className="flex items-center justify-between gap-2">
                <div className="inline-flex items-center gap-1.5 text-[10px] font-bold uppercase tracking-wider text-[#576159]">
                  <TrendingUp className="h-3.5 w-3.5 text-[#1F4FB2]" />
                  Match Momentum
                </div>
                <div className="flex items-center gap-2.5 text-[10px] font-semibold text-[#576159]">
                  <span className="inline-flex items-center gap-1">
                    <span className="w-2 h-2 rounded-full bg-[#1F4FB2]" />
                    You
                  </span>
                  <span className="inline-flex items-center gap-1">
                    <span
                      className="w-2 h-2 rounded-full"
                      style={{ backgroundColor: botAccent }}
                    />
                    {botName}
                  </span>
                </div>
              </div>

              <div className="space-y-1">
                <svg
                  viewBox={`0 0 ${SPARK_W} ${SPARK_H}`}
                  className="w-full h-[66px] block select-none"
                  role="img"
                  aria-label="Match win chance momentum sparkline"
                >
                  <defs>
                    <clipPath id="gameover-clip-player">
                      <rect x={PAD_L} y={PAD_T} width={PLOT_W} height={PLOT_H / 2} />
                    </clipPath>
                    <clipPath id="gameover-clip-bot">
                      <rect x={PAD_L} y={MID_Y} width={PLOT_W} height={PLOT_H / 2} />
                    </clipPath>
                  </defs>

                  {/* Plot backdrop */}
                  <rect
                    x={PAD_L}
                    y={PAD_T}
                    width={PLOT_W}
                    height={PLOT_H}
                    rx={3}
                    fill="#FFFFFF"
                    stroke="#DCE1D9"
                    strokeWidth={1}
                  />

                  {/* Player & Bot advantage areas */}
                  <polygon
                    points={areaPolygon}
                    fill="#1F4FB2"
                    fillOpacity={0.25}
                    clipPath="url(#gameover-clip-player)"
                  />
                  <polygon
                    points={areaPolygon}
                    fill={botAccent}
                    fillOpacity={0.25}
                    clipPath="url(#gameover-clip-bot)"
                  />

                  {/* 50% midpoint dashed line */}
                  <line
                    x1={PAD_L}
                    y1={MID_Y}
                    x2={PAD_L + PLOT_W}
                    y2={MID_Y}
                    stroke="#9AA398"
                    strokeWidth={1}
                    strokeDasharray="4 3"
                  />
                  <text
                    x={PAD_L - 4}
                    y={MID_Y + 3}
                    textAnchor="end"
                    fontSize="8.5"
                    fontWeight="600"
                    fill="#576159"
                  >
                    50%
                  </text>

                  {/* Win-chance trajectory line */}
                  <polyline
                    points={polylinePts}
                    fill="none"
                    stroke="#18211C"
                    strokeWidth={2}
                    strokeLinejoin="round"
                    strokeLinecap="round"
                  />

                  {/* Peak highlight dot (if distinct from start/finish) */}
                  {n > 2 && peakIdx > 0 && peakIdx < n - 1 && (
                    <circle
                      cx={coords[peakIdx].x}
                      cy={coords[peakIdx].y}
                      r={2.8}
                      fill="#1F4FB2"
                      stroke="#FFFFFF"
                      strokeWidth={1.2}
                    />
                  )}

                  {/* Finish dot */}
                  <circle
                    cx={lastCoord.x}
                    cy={lastCoord.y}
                    r={3.6}
                    fill={finalDotColor}
                    stroke="#FFFFFF"
                    strokeWidth={1.4}
                  />
                </svg>

                <div className="flex items-center justify-between pl-[26px] pr-1 text-[10px] font-medium text-[#576159]">
                  <span>Start</span>
                  <span>Finish</span>
                </div>
              </div>

              {/* Compact Highlight Pills */}
              <div className="flex flex-wrap items-center gap-2">
                <span className="inline-flex items-center gap-1.5 rounded-full bg-white border border-[#C9CFC5] px-2.5 py-0.5 text-[11px] font-semibold text-[#576159]">
                  Peak Win Chance
                  <strong
                    className="font-num font-bold"
                    style={{ color: peakWinProb >= 0.5 ? '#1F4FB2' : botAccent }}
                  >
                    {(peakWinProb * 100).toFixed(1)}%
                  </strong>
                </span>

                <span className="inline-flex items-center gap-1.5 rounded-full bg-white border border-[#C9CFC5] px-2.5 py-0.5 text-[11px] font-semibold text-[#576159]">
                  Total Turns
                  <strong className="font-num font-bold text-[#18211C]">{totalTurns}</strong>
                </span>
              </div>

              {/* 1-Line Dynamic Coach Takeaway */}
              <div className="flex items-start gap-1.5 pt-0.5 text-xs text-[#2D3832] leading-snug">
                <Sparkles className="h-3.5 w-3.5 shrink-0 mt-0.5 text-[#1F4FB2]" />
                <span>{coachTakeaway}</span>
              </div>
            </div>
          </div>

          {/* Your Performance Stats */}
          <div className="bg-white border border-[#C9CFC5] rounded-lg p-4 space-y-2.5">
            <div className="text-[10px] font-bold uppercase tracking-wider text-[#576159]">
              Your Performance
            </div>
            <div className="grid grid-cols-2 sm:grid-cols-4 gap-2">
              {[
                { label: 'Turns', value: String(perf.turns), color: '#18211C' },
                {
                  label: 'Best Moves',
                  value: hasCoachData ? String(perf.bestMoves) : '—',
                  color: '#1D6B45',
                },
                {
                  label: 'Blunders',
                  value: hasCoachData ? String(perf.blunders) : '—',
                  color: hasCoachData && perf.blunders > 0 ? '#C62828' : '#18211C',
                },
                {
                  label: 'Avg Win Loss',
                  value: hasCoachData ? `${perf.avgWinLoss.toFixed(1)}%` : '—',
                  color: '#1F4FB2',
                },
              ].map((stat) => (
                <div
                  key={stat.label}
                  className="bg-[#F7F8F4] border border-[#C9CFC5] rounded-md py-2 px-2 text-center"
                >
                  <div className="font-num text-xl font-bold" style={{ color: stat.color }}>
                    {stat.value}
                  </div>
                  <div className="text-[10px] font-bold text-[#576159]">{stat.label}</div>
                </div>
              ))}
            </div>
            {!hasCoachData && (
              <p className="text-[11px] text-[#576159]">
                Enable Coach Mode on the Start Screen to track Best Moves, Blunders, and Avg Win Loss.
              </p>
            )}
          </div>

          {/* Action Footer */}
          <div className="pt-1 flex flex-wrap items-center justify-between gap-2.5">
            <button
              type="button"
              onClick={onInspectBoard}
              className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-md border border-[#8E968C] bg-white hover:bg-[#F7F8F4] text-xs font-bold text-[#18211C] cursor-pointer transition"
            >
              <Eye className="h-3.5 w-3.5" />
              Inspect Board
            </button>

            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={onNewOpponent}
                className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-md border border-[#8E968C] bg-white hover:bg-[#F7F8F4] text-xs font-bold text-[#18211C] cursor-pointer transition"
              >
                <Users className="h-3.5 w-3.5" />
                New Opponent
              </button>
              <button
                type="button"
                disabled={isRematching}
                onClick={onRematch}
                style={{ backgroundColor: botAccent }}
                className="inline-flex items-center gap-1.5 px-4 py-2 rounded-md text-xs font-bold text-white shadow-xs hover:opacity-90 cursor-pointer transition disabled:opacity-60"
              >
                <RotateCcw className="h-3.5 w-3.5" />
                {isRematching ? 'Starting...' : 'Rematch'}
              </button>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
