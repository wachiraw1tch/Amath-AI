interface TileTrackerProps {
  unseenCounts: Record<string, number>;
  tilesInBag: number;
  botRackCount: number;
  botName: string;
  botAccent: string;
}

const SINGLE_DIGITS = ['0', '1', '2', '3', '4', '5', '6', '7', '8', '9'];
const DOUBLE_DIGITS = ['10', '11', '12', '13', '14', '15', '16', '17', '18', '19', '20'];
const OP_DEFS: Array<{ key: string; display: string }> = [
  { key: 'BLANK', display: 'BLK' },
  { key: '=', display: '=' },
  { key: '+', display: '+' },
  { key: '-', display: '-' },
  { key: 'x', display: '×' },
  { key: '÷', display: '÷' },
  { key: '+/-', display: '+/-' },
  { key: 'x/÷', display: '×/÷' },
];

const OP_KEYS = new Set(['+', '-', 'x', '÷', '+/-', 'x/÷']);

function TileCountChip({
  tileKey,
  display,
  remaining,
  botAccent,
}: {
  tileKey: string;
  display: string;
  remaining: number;
  botAccent: string;
}) {
  const empty = remaining === 0;
  const countColor = empty
    ? '#576159'
    : tileKey === 'BLANK'
      ? botAccent
      : tileKey === '='
        ? '#1F4D3A'
        : '#18211C';

  return (
    <div
      className={`flex items-center justify-between gap-1.5 bg-white border border-[#C9CFC5] rounded-[7px] px-1.5 py-[3px] ${
        empty ? 'opacity-40' : ''
      }`}
    >
      <span
        className="amath-tile inline-flex items-center justify-center min-w-[26px] h-[22px] rounded-[4px] bg-[#FBF5E1] text-[#18211C] font-extrabold leading-none select-none"
        style={{
          fontSize: display.length >= 3 ? '9px' : '11px',
        }}
      >
        {display}
      </span>
      <span className="font-num text-[13px] font-bold pr-0.5" style={{ color: countColor }}>
        {remaining}
      </span>
    </div>
  );
}

export function TileTracker({
  unseenCounts,
  tilesInBag,
  botRackCount,
  botName,
  botAccent,
}: TileTrackerProps) {
  let totalUnseen = 0;
  let numRem = 0;
  let opRem = 0;
  let eqRem = 0;
  let blankRem = 0;

  for (const [k, cnt] of Object.entries(unseenCounts)) {
    totalUnseen += cnt;
    if (k === 'BLANK') blankRem += cnt;
    else if (k === '=') eqRem += cnt;
    else if (OP_KEYS.has(k)) opRem += cnt;
    else numRem += cnt;
  }

  return (
    <aside className="w-full xl:w-[268px] shrink-0 bg-[#F7F8F4] border-b xl:border-b-0 xl:border-r border-[#C9CFC5] overflow-y-auto">
      <div className="p-3.5 space-y-2.5">
        {/* Header */}
        <div className="flex items-center justify-between gap-2">
          <h2 className="text-xs font-extrabold tracking-wide text-[#18211C]">TILE TRACKER</h2>
          <span className="px-2 py-0.5 rounded-md bg-[#1F4FB2] text-white text-[11px] font-bold font-num">
            {totalUnseen} / 100
          </span>
        </div>

        <p className="text-[11px] text-[#576159]">
          Unseen = Bag ({tilesInBag}) + {botName} ({botRackCount})
        </p>

        {/* Category Summary Pills */}
        <div className="grid grid-cols-4 gap-1.5">
          {[
            { label: 'NUM', count: numRem, color: '#18211C' },
            { label: 'OP', count: opRem, color: '#1F4FB2' },
            { label: '=', count: eqRem, color: '#1F4D3A' },
            { label: 'BLK', count: blankRem, color: botAccent },
          ].map((pill) => (
            <div
              key={pill.label}
              className="bg-white border border-[#C9CFC5] rounded-lg py-1.5 px-1 text-center"
            >
              <div className="text-[9px] font-bold text-[#576159]">{pill.label}</div>
              <div
                className="font-num text-[13px] font-bold leading-tight"
                style={{ color: pill.count === 0 ? '#576159' : pill.color }}
              >
                {pill.count}
              </div>
            </div>
          ))}
        </div>

        {/* Section 1: Single Digits 0-9 */}
        <div className="pt-1">
          <div className="text-[10px] font-bold uppercase tracking-wide text-[#576159] mb-1.5 pl-0.5">
            Single Digits (0 – 9)
          </div>
          <div className="grid grid-cols-2 gap-1.5">
            {SINGLE_DIGITS.map((k) => (
              <TileCountChip
                key={k}
                tileKey={k}
                display={k}
                remaining={unseenCounts[k] ?? 0}
                botAccent={botAccent}
              />
            ))}
          </div>
        </div>

        {/* Section 2: Double Digits 10-20 */}
        <div className="pt-1">
          <div className="text-[10px] font-bold uppercase tracking-wide text-[#576159] mb-1.5 pl-0.5">
            Double Digits (10 – 20)
          </div>
          <div className="grid grid-cols-3 gap-1.5">
            {DOUBLE_DIGITS.map((k) => (
              <TileCountChip
                key={k}
                tileKey={k}
                display={k}
                remaining={unseenCounts[k] ?? 0}
                botAccent={botAccent}
              />
            ))}
          </div>
        </div>

        {/* Section 3: Operators & Special */}
        <div className="pt-1">
          <div className="text-[10px] font-bold uppercase tracking-wide text-[#576159] mb-1.5 pl-0.5">
            Operators &amp; Special
          </div>
          <div className="grid grid-cols-2 gap-1.5">
            {OP_DEFS.map((d) => (
              <TileCountChip
                key={d.key}
                tileKey={d.key}
                display={d.display}
                remaining={unseenCounts[d.key] ?? 0}
                botAccent={botAccent}
              />
            ))}
          </div>
        </div>
      </div>
    </aside>
  );
}
