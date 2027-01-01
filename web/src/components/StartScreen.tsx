import { useEffect, useMemo, useState } from 'react';
import {
  ArrowRight,
  CheckCircle2,
  Cpu,
  Crown,
  Flame,
  GraduationCap,
  Play,
  Puzzle,
  RefreshCw,
  Shield,
  Sparkles,
  Swords,
  Zap,
} from 'lucide-react';
import { API_BASE_URL, ApiError, fetchBots } from '../api/client';
import type {
  BotCatalogItem,
  BotProfileId,
  FirstMoverOption,
  MatchConfig,
  PuzzleCategory,
  PuzzleFilterCategory,
  PuzzleSummaryDto,
} from '../types/api';
import {
  ALL_PUZZLE_CATEGORIES,
  HARD_BINGO_META,
  PUZZLE_CATEGORY_META,
} from '../utils/puzzleProgress';

interface StartScreenProps {
  initialConfig: MatchConfig;
  isStarting: boolean;
  startError: string | null;
  puzzles: PuzzleSummaryDto[];
  puzzlesLoading: boolean;
  solvedIds: Set<string>;
  onReloadPuzzles: () => void;
  onStartMatch: (config: MatchConfig) => void;
  onOpenPuzzles: (category: PuzzleFilterCategory) => void;
}

const FALLBACK_BOTS: BotCatalogItem[] = [
  {
    id: 'ABACUS',
    name: 'Abacus 1.0',
    badge: 'Classic Fast',
    tagline: 'Fast classic heuristic sparring partner',
    description: '1-Ply Heuristic • ~15 ms/turn • Great for warm-up',
    accentColor: '#455A64',
    softTintColor: '#ECEFF1',
    difficulty: 'Intermediate',
  },
  {
    id: 'ORCA',
    name: 'Orca 1.0',
    badge: 'Defensive Control',
    tagline: 'Lockdown & multiplier denial specialist',
    description: 'Anti-3E Lockdown • Risk-Averse 2-Ply • Endgame Solver',
    accentColor: '#00695C',
    softTintColor: '#E0F2F1',
    difficulty: 'Master',
  },
  {
    id: 'TAIPAN',
    name: 'Taipan 2.0',
    badge: 'Balanced Pro',
    tagline: 'Balanced pro engine with 2-ply CRN sim',
    description: 'LightGBM + 2-Ply CRN Sim + Exact Endgame',
    accentColor: '#C62828',
    softTintColor: '#FFEBEE',
    difficulty: 'Grandmaster',
  },
];

const CATEGORY_BLURBS: Record<PuzzleCategory, string> = {
  HIDDEN_BINGO: 'Spot the full 8-tile rack-emptying Bingo for a massive +40 bonus.',
  TACTICAL_BEST: 'Calculate optimal 3E/2E multiplier strikes and board extensions.',
  DOUBLE_BLANK: 'Master two BLANK tiles simultaneously to construct crushing lines.',
  ANTI_TRAP: 'Resist high-raw-score traps that open lethal counter-play or ruin leaves.',
};

function BotIcon({ id, color }: { id: BotProfileId; color: string }) {
  if (id === 'ABACUS') return <Zap className="h-5 w-5" style={{ color }} />;
  if (id === 'ORCA') return <Shield className="h-5 w-5" style={{ color }} />;
  return <Sparkles className="h-5 w-5" style={{ color }} />;
}

export function StartScreen({
  initialConfig,
  isStarting,
  startError,
  puzzles,
  puzzlesLoading,
  solvedIds,
  onReloadPuzzles,
  onStartMatch,
  onOpenPuzzles,
}: StartScreenProps) {
  const [modeTab, setModeTab] = useState<'AI' | 'PUZZLE'>('AI');
  const [bots, setBots] = useState<BotCatalogItem[]>(FALLBACK_BOTS);
  const [apiOnline, setApiOnline] = useState<boolean | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);

  const [selectedBot, setSelectedBot] = useState<BotProfileId>(initialConfig.botProfile);
  const [firstMover, setFirstMover] = useState<FirstMoverOption>(initialConfig.firstMover);
  const [coachEnabled, setCoachEnabled] = useState<boolean>(initialConfig.coachEnabled);

  const loadRoster = async () => {
    setLoadError(null);
    try {
      const data = await fetchBots();
      if (Array.isArray(data) && data.length > 0) {
        setBots(data);
      }
      setApiOnline(true);
      onReloadPuzzles();
    } catch (err) {
      setApiOnline(false);
      setLoadError(err instanceof ApiError ? err.message : 'Unable to reach API server.');
    }
  };

  useEffect(() => {
    void loadRoster();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const categoryStats = useMemo(() => {
    const map: Record<PuzzleCategory | 'HARD_BINGO', { total: number; solved: number }> = {
      HIDDEN_BINGO: { total: 0, solved: 0 },
      HARD_BINGO: { total: 0, solved: 0 },
      TACTICAL_BEST: { total: 0, solved: 0 },
      DOUBLE_BLANK: { total: 0, solved: 0 },
      ANTI_TRAP: { total: 0, solved: 0 },
    };
    for (const p of puzzles) {
      const isSolved = solvedIds.has(p.puzzleId);
      if (map[p.category]) {
        map[p.category].total++;
        if (isSolved) map[p.category].solved++;
      }
      if (p.isHardBingo) {
        map.HARD_BINGO.total++;
        if (isSolved) map.HARD_BINGO.solved++;
      }
    }
    return map;
  }, [puzzles, solvedIds]);

  const activeBot = bots.find((b) => b.id === selectedBot) ?? bots[bots.length - 1];
  const totalPuzzles = puzzles.length;
  const totalSolved = solvedIds.size;

  return (
    <div className="min-h-screen bg-[#DDE1D9] flex flex-col">
      {/* Top Studio Strip */}
      <header className="bg-[#F7F8F4] border-b-2 border-[#18211C] px-6 py-3 flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-3">
          <div className="w-8 h-8 rounded bg-[#1F4D3A] flex items-center justify-center text-[#FBF5E1] font-num font-bold text-base shadow-sm">
            =
          </div>
          <div>
            <span className="font-num text-xl font-bold tracking-tight text-[#18211C]">
              A-Math Studio
            </span>
            <span className="ml-2.5 text-xs font-semibold uppercase tracking-wider text-[#576159]">
              Tournament AI Arena
            </span>
          </div>
        </div>

        {/* Mode Switcher in Header */}
        <div className="inline-flex rounded-lg border border-[#C9CFC5] bg-[#ECEFE9] p-1">
          <button
            type="button"
            onClick={() => setModeTab('AI')}
            className={`inline-flex items-center gap-1.5 px-3.5 py-1.5 rounded-md text-xs font-bold transition cursor-pointer ${
              modeTab === 'AI'
                ? 'bg-[#18211C] text-white shadow-xs'
                : 'text-[#18211C] hover:bg-white/70'
            }`}
          >
            <Swords className="h-3.5 w-3.5" />
            Play vs AI
          </button>
          <button
            type="button"
            onClick={() => setModeTab('PUZZLE')}
            className={`inline-flex items-center gap-1.5 px-3.5 py-1.5 rounded-md text-xs font-bold transition cursor-pointer ${
              modeTab === 'PUZZLE'
                ? 'bg-[#1F4D3A] text-white shadow-xs'
                : 'text-[#18211C] hover:bg-white/70'
            }`}
          >
            <Puzzle className="h-3.5 w-3.5" />
            Puzzle Trainer
            {totalPuzzles > 0 && (
              <span
                className={`ml-0.5 px-1.5 py-0.5 rounded-full text-[10px] font-num font-bold leading-none ${
                  modeTab === 'PUZZLE'
                    ? 'bg-white/20 text-white'
                    : 'bg-[#1F4D3A]/15 text-[#1F4D3A]'
                }`}
              >
                {totalPuzzles.toLocaleString()}
              </span>
            )}
          </button>
        </div>

        <div className="flex items-center gap-2 text-xs">
          <span
            className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full border font-medium ${
              apiOnline === true
                ? 'bg-[#E8F5E9] border-[#A5D6A7] text-[#1D6B45]'
                : apiOnline === false
                  ? 'bg-[#FFEBEE] border-[#EF9A9A] text-[#B71C1C]'
                  : 'bg-white border-[#C9CFC5] text-[#576159]'
            }`}
          >
            <span
              className={`w-2 h-2 rounded-full ${
                apiOnline === true
                  ? 'bg-[#1D6B45]'
                  : apiOnline === false
                    ? 'bg-[#C62828]'
                    : 'bg-[#8E968C] animate-pulse'
              }`}
            />
            {apiOnline === true
              ? 'Engine API Connected'
              : apiOnline === false
                ? 'API Offline'
                : 'Connecting...'}
          </span>
          {apiOnline === false && (
            <button
              type="button"
              onClick={loadRoster}
              className="inline-flex items-center gap-1 px-2.5 py-1 rounded border border-[#8E968C] bg-white hover:bg-[#F7F8F4] text-[#18211C] font-semibold cursor-pointer transition"
            >
              <RefreshCw className="h-3.5 w-3.5" />
              Retry
            </button>
          )}
        </div>
      </header>

      {/* Main Centered Lobby */}
      <main className="flex-1 flex items-center justify-center p-6">
        <div className="w-full max-w-5xl bg-[#F7F8F4] border border-[#C9CFC5] rounded-xl shadow-md overflow-hidden">
          {/* Hero Header */}
          <div className="bg-[#1F4D3A] px-8 py-6 text-[#F7F8F4] border-b border-[#16382A]">
            <div className="flex flex-wrap items-end justify-between gap-4">
              <div>
                <p className="text-[11px] font-bold uppercase tracking-[0.18em] text-[#B9CCBF] mb-1">
                  {modeTab === 'AI'
                    ? 'Mathematical Equation Board Game • Live ML Coach'
                    : 'Tactical Calculation & Pattern Training • Real Self-Play Positions'}
                </p>
                <h1 className="font-num text-3xl sm:text-4xl font-bold tracking-tight text-white">
                  {modeTab === 'AI' ? 'A-Math Studio' : 'A-Math Puzzle Trainer'}
                </h1>
                <p className="mt-1.5 text-sm text-[#D6E4DA] max-w-xl">
                  {modeTab === 'AI'
                    ? 'Challenge three distinct A-Math AI engines — from fast classic heuristics to anti-3E board lockdown and LightGBM + 2-Ply CRN Monte Carlo search.'
                    : 'Sharpen your tournament instincts across hidden 8-tile Bingos, high-equity multiplier tactics, double-blank combinations, and anti-trap positions.'}
                </p>
              </div>
              <div className="flex items-center gap-2 text-xs text-[#D6E4DA] bg-black/20 px-3 py-1.5 rounded-md border border-white/10">
                {modeTab === 'AI' ? (
                  <>
                    <Cpu className="h-4 w-4 text-[#EDC14A]" />
                    <span>3 Engines • Exact Endgame Solver • LightGBM Eval</span>
                  </>
                ) : (
                  <>
                    <Puzzle className="h-4 w-4 text-[#EDC14A]" />
                    <span>
                      {totalPuzzles.toLocaleString()} Puzzles • {totalSolved.toLocaleString()} Solved
                    </span>
                  </>
                )}
              </div>
            </div>
          </div>

          <div className="p-7 sm:p-8 space-y-6">
            {/* API Connection Warning (if offline) */}
            {(loadError || startError) && (
              <div className="rounded-lg border border-[#EF9A9A] bg-[#FFEBEE] px-4 py-3 text-sm text-[#991B1B] flex items-start justify-between gap-4">
                <div>
                  <p className="font-semibold">{startError ?? loadError}</p>
                  <p className="text-xs mt-0.5 text-[#7F1D1D]">
                    Backend target: <code className="font-mono-tech">{API_BASE_URL}</code>
                  </p>
                </div>
                {apiOnline === false && (
                  <button
                    type="button"
                    onClick={loadRoster}
                    className="shrink-0 px-3 py-1 rounded bg-white border border-[#EF9A9A] text-xs font-bold hover:bg-[#FFF5F5] cursor-pointer"
                  >
                    Reconnect
                  </button>
                )}
              </div>
            )}

            {modeTab === 'AI' ? (
              <>
                {/* 3 Selectable Bot Cards */}
                <section>
                  <div className="flex items-center justify-between mb-3">
                    <h2 className="text-xs font-bold uppercase tracking-wider text-[#576159]">
                      Select Opponent Engine
                    </h2>
                    <span className="text-xs text-[#576159]">
                      Click a card to preview its playstyle
                    </span>
                  </div>

                  <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
                    {bots.map((bot) => {
                      const isSelected = bot.id === selectedBot;
                      return (
                        <button
                          key={bot.id}
                          type="button"
                          onClick={() => setSelectedBot(bot.id)}
                          style={{
                            borderColor: isSelected ? bot.accentColor : '#C9CFC5',
                            backgroundColor: isSelected ? bot.softTintColor : '#FFFFFF',
                            boxShadow: isSelected
                              ? `0 0 0 1px ${bot.accentColor}, 0 6px 18px -6px rgba(0,0,0,0.14)`
                              : undefined,
                          }}
                          className="group relative text-left rounded-lg border-2 p-5 transition-all duration-150 cursor-pointer hover:shadow-md flex flex-col justify-between min-h-[196px]"
                        >
                          {/* Top Accent Strip */}
                          <div
                            className="absolute inset-x-0 top-0 h-1.5 rounded-t-[5px]"
                            style={{ backgroundColor: bot.accentColor }}
                          />

                          <div>
                            <div className="flex items-start justify-between gap-2 mt-1">
                              <div className="flex items-center gap-2.5">
                                <div
                                  className="w-9 h-9 rounded-lg flex items-center justify-center border"
                                  style={{
                                    backgroundColor: isSelected ? '#FFFFFF' : bot.softTintColor,
                                    borderColor: `${bot.accentColor}33`,
                                  }}
                                >
                                  <BotIcon id={bot.id} color={bot.accentColor} />
                                </div>
                                <div>
                                  <h3 className="font-num text-lg font-bold text-[#18211C] leading-tight">
                                    {bot.name}
                                  </h3>
                                  <span
                                    className="inline-block mt-0.5 text-[10px] font-bold uppercase tracking-wide px-2 py-0.5 rounded text-white"
                                    style={{ backgroundColor: bot.accentColor }}
                                  >
                                    {bot.badge}
                                  </span>
                                </div>
                              </div>

                              {isSelected && (
                                <CheckCircle2
                                  className="h-5 w-5 shrink-0"
                                  style={{ color: bot.accentColor }}
                                />
                              )}
                            </div>

                            <p className="mt-3.5 text-sm font-semibold text-[#18211C]">
                              {bot.tagline}
                            </p>
                            <p className="mt-1.5 text-xs leading-relaxed text-[#576159]">
                              {bot.description}
                            </p>
                          </div>

                          <div className="mt-4 pt-3 border-t border-black/10 flex items-center justify-between text-[11px]">
                            <span className="font-semibold text-[#576159]">
                              Level: <strong className="text-[#18211C]">{bot.difficulty}</strong>
                            </span>
                            <span
                              className="font-bold uppercase tracking-wider"
                              style={{ color: isSelected ? bot.accentColor : '#8E968C' }}
                            >
                              {isSelected ? 'Selected' : 'Choose'}
                            </span>
                          </div>
                        </button>
                      );
                    })}
                  </div>
                </section>

                {/* Match Settings Bar + Start Match CTA */}
                <section className="rounded-lg bg-white border border-[#C9CFC5] p-5 flex flex-col lg:flex-row lg:items-center lg:justify-between gap-5">
                  <div className="flex flex-wrap items-center gap-6">
                    {/* First Mover */}
                    <div>
                      <label className="block text-[11px] font-bold uppercase tracking-wider text-[#576159] mb-2">
                        First Mover
                      </label>
                      <div className="inline-flex rounded-md border border-[#C9CFC5] bg-[#F7F8F4] p-0.5">
                        {(
                          [
                            { id: 'PLAYER', label: 'You' },
                            { id: 'BOT', label: 'Bot' },
                            { id: 'RANDOM', label: 'Random' },
                          ] as const
                        ).map((opt) => {
                          const active = firstMover === opt.id;
                          return (
                            <button
                              key={opt.id}
                              type="button"
                              onClick={() => setFirstMover(opt.id)}
                              className={`px-3.5 py-1.5 text-xs font-bold rounded transition cursor-pointer ${
                                active
                                  ? 'bg-[#1F4FB2] text-white shadow-xs'
                                  : 'text-[#18211C] hover:bg-white'
                              }`}
                            >
                              {opt.label}
                            </button>
                          );
                        })}
                      </div>
                    </div>

                    {/* Coach Mode */}
                    <div>
                      <label className="block text-[11px] font-bold uppercase tracking-wider text-[#576159] mb-2">
                        <span className="inline-flex items-center gap-1">
                          <GraduationCap className="h-3.5 w-3.5" />
                          Coach Mode
                        </span>
                      </label>
                      <div className="inline-flex rounded-md border border-[#C9CFC5] bg-[#F7F8F4] p-0.5">
                        {(
                          [
                            { val: true, label: 'ON' },
                            { val: false, label: 'OFF' },
                          ] as const
                        ).map((opt) => {
                          const active = coachEnabled === opt.val;
                          return (
                            <button
                              key={opt.label}
                              type="button"
                              onClick={() => setCoachEnabled(opt.val)}
                              className={`px-4 py-1.5 text-xs font-bold rounded transition cursor-pointer ${
                                active
                                  ? 'bg-[#18211C] text-white shadow-xs'
                                  : 'text-[#18211C] hover:bg-white'
                              }`}
                            >
                              {opt.label}
                            </button>
                          );
                        })}
                      </div>
                    </div>
                  </div>

                  {/* Start Match Button */}
                  <button
                    type="button"
                    disabled={isStarting}
                    onClick={() =>
                      onStartMatch({
                        botProfile: selectedBot,
                        firstMover,
                        coachEnabled,
                      })
                    }
                    style={{
                      backgroundColor: activeBot.accentColor,
                    }}
                    className="inline-flex items-center justify-center gap-2.5 px-7 py-3.5 rounded-lg text-white font-bold text-sm shadow-sm hover:opacity-90 active:scale-[0.99] transition cursor-pointer disabled:opacity-60 disabled:cursor-wait"
                  >
                    <Play className="h-4 w-4 fill-current" />
                    {isStarting
                      ? `Starting vs ${activeBot.name}...`
                      : `Start Match vs ${activeBot.name}`}
                  </button>
                </section>

                {/* Secondary Puzzle Trainer Callout Card */}
                <section className="rounded-lg border border-[#C9CFC5] bg-white px-5 py-4 flex flex-col sm:flex-row sm:items-center sm:justify-between gap-4">
                  <div className="flex items-start gap-3">
                    <div className="w-10 h-10 rounded-lg bg-[#1F4D3A] text-[#EDC14A] flex items-center justify-center shrink-0">
                      <Puzzle className="h-5 w-5" />
                    </div>
                    <div>
                      <div className="flex items-center gap-2 flex-wrap">
                        <h3 className="font-num text-base font-bold text-[#18211C]">
                          Puzzle Trainer
                        </h3>
                        <span className="text-[11px] font-bold px-2 py-0.5 rounded-full bg-[#E8F5E9] text-[#1D6B45] border border-[#A5D6A7]">
                          {puzzlesLoading
                            ? 'Loading...'
                            : `${totalPuzzles.toLocaleString()} Puzzles • ${totalSolved.toLocaleString()} Solved`}
                        </span>
                      </div>
                      <p className="text-xs text-[#576159] mt-0.5">
                        Train Hidden Bingos, Tactical Best moves, Double Blanks, and Anti-Trap
                        positions with instant engine grading &amp; 2-level hints.
                      </p>
                    </div>
                  </div>

                  <button
                    type="button"
                    disabled={totalPuzzles === 0}
                    onClick={() => onOpenPuzzles('ALL')}
                    className="shrink-0 inline-flex items-center justify-center gap-1.5 px-4 py-2.5 rounded-lg bg-[#1F4D3A] text-white text-xs font-bold hover:opacity-90 transition cursor-pointer disabled:opacity-50"
                  >
                    Open Puzzle Trainer
                    <ArrowRight className="h-3.5 w-3.5" />
                  </button>
                </section>
              </>
            ) : (
              /* PUZZLE TRAINER LOBBY VIEW */
              <div className="space-y-6">
                <section className="space-y-4">
                  <div className="flex items-center justify-between">
                    <h2 className="text-xs font-bold uppercase tracking-wider text-[#576159]">
                      Choose a Training Category
                    </h2>
                    <span className="text-xs font-semibold text-[#1D6B45]">
                      Progress: {totalSolved.toLocaleString()} / {totalPuzzles.toLocaleString()}{' '}
                      Solved
                    </span>
                  </div>

                  {/* Elite HARD BINGO Featured Card */}
                  {(() => {
                    const hb = categoryStats.HARD_BINGO;
                    return (
                      <button
                        type="button"
                        disabled={hb.total === 0}
                        onClick={() => onOpenPuzzles('HARD_BINGO')}
                        style={{
                          borderColor: HARD_BINGO_META.border,
                          background: 'linear-gradient(135deg, #FFF1F2 0%, #FFFBEB 100%)',
                        }}
                        className="group relative w-full text-left rounded-xl border-2 p-5 transition-all hover:shadow-md cursor-pointer disabled:opacity-50 overflow-hidden"
                      >
                        <div
                          className="absolute inset-x-0 top-0 h-1.5"
                          style={{
                            background: 'linear-gradient(90deg, #9F1239 0%, #D97706 100%)',
                          }}
                        />

                        <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-4 pt-0.5">
                          <div className="flex items-start gap-3.5">
                            <div
                              className="w-11 h-11 rounded-lg flex items-center justify-center shrink-0 text-[#FDE68A] shadow-xs"
                              style={{
                                background: 'linear-gradient(135deg, #9F1239 0%, #B45309 100%)',
                              }}
                            >
                              <Crown className="h-5 w-5" />
                            </div>
                            <div className="space-y-1">
                              <div className="flex items-center gap-2 flex-wrap">
                                <span
                                  className="inline-flex items-center gap-1 text-[10px] font-extrabold uppercase tracking-wider px-2 py-0.5 rounded text-white"
                                  style={{ backgroundColor: HARD_BINGO_META.accent }}
                                >
                                  <Flame className="h-3 w-3 text-[#FDE68A]" />
                                  HARD BINGO
                                </span>
                                <span className="text-[10px] font-bold uppercase tracking-wider px-2 py-0.5 rounded bg-[#FEF3C7] text-[#92400E] border border-[#FCD34D]">
                                  Elite Curated • 0 Blanks
                                </span>
                              </div>
                              <p className="text-xs text-[#2D3832] leading-relaxed max-w-2xl">
                                The toughest no-blank 8-tile Bingos curated from real self-play:
                                multi-anchor bridges, cross-equations, tricky division, double
                                equals, and heavy tiles.
                              </p>
                            </div>
                          </div>

                          <div className="sm:text-right shrink-0 flex sm:flex-col items-center sm:items-end justify-between gap-1.5 border-t sm:border-t-0 pt-2.5 sm:pt-0 border-[#F59E0B]/25">
                            <span className="font-num text-sm font-bold text-[#9F1239]">
                              {hb.solved.toLocaleString()} / {hb.total.toLocaleString()} solved
                            </span>
                            <span className="inline-flex items-center gap-1 text-xs font-bold text-[#92400E] group-hover:translate-x-0.5 transition-transform">
                              Challenge Hard Bingos <ArrowRight className="h-3.5 w-3.5" />
                            </span>
                          </div>
                        </div>
                      </button>
                    );
                  })()}

                  <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
                    {ALL_PUZZLE_CATEGORIES.map((cat) => {
                      const meta = PUZZLE_CATEGORY_META[cat];
                      const st = categoryStats[cat];
                      return (
                        <button
                          key={cat}
                          type="button"
                          disabled={st.total === 0}
                          onClick={() => onOpenPuzzles(cat)}
                          style={{
                            borderColor: meta.border,
                            backgroundColor: '#FFFFFF',
                          }}
                          className="group relative text-left rounded-lg border-2 p-5 transition-all hover:shadow-md cursor-pointer disabled:opacity-50 flex flex-col justify-between gap-3"
                        >
                          <div
                            className="absolute inset-x-0 top-0 h-1.5 rounded-t-[5px]"
                            style={{ backgroundColor: meta.accent }}
                          />

                          <div className="space-y-1.5 pt-0.5">
                            <div className="flex items-center justify-between gap-2">
                              <span
                                className="text-[10px] font-bold uppercase tracking-wider px-2 py-0.5 rounded text-white"
                                style={{ backgroundColor: meta.accent }}
                              >
                                {meta.label}
                              </span>
                              <span className="font-num text-xs font-bold text-[#576159]">
                                {st.solved.toLocaleString()} / {st.total.toLocaleString()} solved
                              </span>
                            </div>

                            <p className="text-xs text-[#2D3832] leading-relaxed">
                              {CATEGORY_BLURBS[cat]}
                            </p>
                          </div>

                          <div className="flex items-center justify-between pt-2 border-t border-black/5 text-xs font-bold">
                            <span style={{ color: meta.accent }}>
                              {st.total.toLocaleString()} puzzles available
                            </span>
                            <span className="inline-flex items-center gap-1 text-[#18211C] group-hover:translate-x-0.5 transition-transform">
                              Train <ArrowRight className="h-3.5 w-3.5" />
                            </span>
                          </div>
                        </button>
                      );
                    })}
                  </div>
                </section>

                <section className="rounded-lg bg-white border border-[#C9CFC5] p-5 flex flex-col sm:flex-row sm:items-center sm:justify-between gap-4">
                  <div>
                    <div className="text-sm font-bold text-[#18211C]">
                      Mixed Tactical Training (All Categories)
                    </div>
                    <p className="text-xs text-[#576159] mt-0.5">
                      Jump straight into the next unsolved puzzle across all{' '}
                      {totalPuzzles.toLocaleString()} real A-Math positions.
                    </p>
                  </div>

                  <button
                    type="button"
                    disabled={totalPuzzles === 0}
                    onClick={() => onOpenPuzzles('ALL')}
                    className="inline-flex items-center justify-center gap-2 px-7 py-3 rounded-lg bg-[#1F4D3A] text-white font-bold text-sm shadow-sm hover:opacity-90 transition cursor-pointer disabled:opacity-50"
                  >
                    <Puzzle className="h-4 w-4 text-[#EDC14A]" />
                    {totalSolved > 0 ? 'Continue Training' : 'Start Puzzle Trainer'}
                  </button>
                </section>
              </div>
            )}
          </div>
        </div>
      </main>
    </div>
  );
}
