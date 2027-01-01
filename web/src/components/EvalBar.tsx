interface EvalBarProps {
  playerWinProb: number;
  isGameOver: boolean;
  botAccent: string;
}

export function EvalBar({ playerWinProb, isGameOver, botAccent }: EvalBarProps) {
  const clamped = isGameOver
    ? Math.max(0, Math.min(1, playerWinProb))
    : Math.max(0.02, Math.min(0.98, playerWinProb));
  const playerPct = Math.round(Math.max(0, Math.min(1, playerWinProb)) * 100);
  const botPct = 100 - playerPct;

  const botHeightPct = (1 - clamped) * 100;
  const playerHeightPct = clamped * 100;

  return (
    <div className="flex flex-col items-center justify-center gap-1.5 w-9 shrink-0 select-none">
      <span className="font-num text-xs font-bold leading-none" style={{ color: botAccent }}>
        {botPct}%
      </span>

      <div className="relative w-3.5 h-[520px] sm:h-[550px] rounded-xs overflow-hidden shadow-inner bg-white/40 flex flex-col">
        <div
          className="w-full transition-all duration-300 ease-out"
          style={{ height: `${botHeightPct}%`, backgroundColor: botAccent }}
        />
        <div
          className="w-full transition-all duration-300 ease-out"
          style={{ height: `${playerHeightPct}%`, backgroundColor: '#1F4FB2' }}
        />
        {/* 50% equilibrium line */}
        <div className="pointer-events-none absolute left-1/2 top-1/2 -translate-x-1/2 -translate-y-1/2 w-5 h-[2px] bg-white shadow-xs" />
      </div>

      <span className="font-num text-xs font-bold leading-none text-[#1F4FB2]">
        {playerPct}%
      </span>
    </div>
  );
}
