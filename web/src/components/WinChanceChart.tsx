import { useState } from 'react';
import type { WinChancePointDto } from '../types/api';

interface WinChanceChartProps {
  history: WinChancePointDto[];
  botAccent: string;
  botName: string;
}

const W = 304;
const H = 142;
const PAD_L = 28;
const PAD_R = 12;
const PAD_T = 10;
const PAD_B = 20;
const PLOT_W = W - PAD_L - PAD_R;
const PLOT_H = H - PAD_T - PAD_B;
const MID_Y = PAD_T + PLOT_H / 2;

function gradeDotColor(grade: string | null): string | null {
  if (!grade) return null;
  if (grade.includes('BRILLIANT')) return '#06B6D4';
  if (grade.includes('BEST')) return '#10B981';
  if (grade.includes('EXCELLENT')) return '#22C55E';
  if (grade.includes('GOOD')) return '#38BDF8';
  if (grade.includes('INACCURACY')) return '#F59E0B';
  if (grade.includes('MISTAKE')) return '#F97316';
  if (grade.includes('BLUNDER')) return '#EF4444';
  return null;
}

export function WinChanceChart({ history, botAccent, botName }: WinChanceChartProps) {
  const [hoverIdx, setHoverIdx] = useState<number | null>(null);

  const safeHistory: WinChancePointDto[] =
    history.length > 0
      ? history
      : [{ turn: 0, winProb: 0.5, isPlayerMove: true, summary: 'Start', grade: null }];

  const n = safeHistory.length;
  const activeIdx = hoverIdx !== null && hoverIdx < n ? hoverIdx : n - 1;
  const activePt = safeHistory[activeIdx];

  const coords =
    n === 1
      ? [
          {
            x: PAD_L,
            y: PAD_T + (1 - Math.max(0, Math.min(1, safeHistory[0].winProb))) * PLOT_H,
          },
          {
            x: PAD_L + PLOT_W,
            y: PAD_T + (1 - Math.max(0, Math.min(1, safeHistory[0].winProb))) * PLOT_H,
          },
        ]
      : safeHistory.map((pt, i) => ({
          x: PAD_L + (PLOT_W * i) / (n - 1),
          y: PAD_T + (1 - Math.max(0, Math.min(1, pt.winProb))) * PLOT_H,
        }));

  const polylinePts = coords.map((p) => `${p.x.toFixed(1)},${p.y.toFixed(1)}`).join(' ');
  const areaPolygon = [
    `${coords[0].x.toFixed(1)},${MID_Y.toFixed(1)}`,
    ...coords.map((p) => `${p.x.toFixed(1)},${p.y.toFixed(1)}`),
    `${coords[coords.length - 1].x.toFixed(1)},${MID_Y.toFixed(1)}`,
  ].join(' ');

  const pctColor =
    activePt.winProb > 0.505 ? '#1F4FB2' : activePt.winProb < 0.495 ? botAccent : '#576159';

  const formatHoverInfo = () => {
    if (activePt.turn === 0) {
      return activePt.isPlayerMove
        ? 'Opening advantage (You move first)'
        : `Opening advantage (${botName} moves first)`;
    }
    let text = activePt.summary;
    if (activeIdx > 0) {
      const delta = (activePt.winProb - safeHistory[activeIdx - 1].winProb) * 100;
      text += ` (${delta >= 0 ? '+' : ''}${delta.toFixed(1)}%)`;
    }
    if (activePt.grade) {
      text += ` • ${activePt.grade}`;
    }
    return text;
  };

  const handleMouseMove = (e: React.MouseEvent<SVGSVGElement>) => {
    if (n <= 1) return;
    const rect = e.currentTarget.getBoundingClientRect();
    const relX = ((e.clientX - rect.left) / rect.width) * W;
    const ratio = Math.max(0, Math.min(1, (relX - PAD_L) / PLOT_W));
    setHoverIdx(Math.round(ratio * (n - 1)));
  };

  const y75 = PAD_T + PLOT_H * 0.25;
  const y25 = PAD_T + PLOT_H * 0.75;

  return (
    <div className="space-y-1.5">
      <div className="flex items-baseline justify-between gap-2">
        <h3 className="text-sm font-bold text-[#18211C]">Your win chance</h3>
        <span className="font-num text-sm font-bold" style={{ color: pctColor }}>
          {(activePt.winProb * 100).toFixed(1)}%
        </span>
      </div>

      <p className="text-[11px] text-[#576159] min-h-[16px] leading-snug truncate" title={formatHoverInfo()}>
        {formatHoverInfo()}
      </p>

      <svg
        viewBox={`0 0 ${W} ${H}`}
        className="w-full h-auto block cursor-crosshair select-none"
        onMouseMove={handleMouseMove}
        onMouseLeave={() => setHoverIdx(null)}
      >
        <defs>
          <clipPath id="amath-clip-player">
            <rect x={PAD_L} y={PAD_T} width={PLOT_W} height={PLOT_H / 2} />
          </clipPath>
          <clipPath id="amath-clip-bot">
            <rect x={PAD_L} y={MID_Y} width={PLOT_W} height={PLOT_H / 2} />
          </clipPath>
        </defs>

        {/* Plot background */}
        <rect x={PAD_L} y={PAD_T} width={PLOT_W} height={PLOT_H} fill="#FFFFFF" />

        {/* Dashed gridlines */}
        <line
          x1={PAD_L}
          y1={y75}
          x2={PAD_L + PLOT_W}
          y2={y75}
          stroke="#E3E7E0"
          strokeWidth={1}
          strokeDasharray="3 3"
        />
        <line
          x1={PAD_L}
          y1={y25}
          x2={PAD_L + PLOT_W}
          y2={y25}
          stroke="#E3E7E0"
          strokeWidth={1}
          strokeDasharray="3 3"
        />

        {/* Advantage shading */}
        <polygon points={areaPolygon} fill="#1F4FB2" fillOpacity={0.24} clipPath="url(#amath-clip-player)" />
        <polygon points={areaPolygon} fill={botAccent} fillOpacity={0.24} clipPath="url(#amath-clip-bot)" />

        {/* 50% equilibrium line */}
        <line x1={PAD_L} y1={MID_Y} x2={PAD_L + PLOT_W} y2={MID_Y} stroke="#9AA398" strokeWidth={1} />

        {/* Hover guide line */}
        {hoverIdx !== null && n > 1 && (
          <line
            x1={coords[hoverIdx].x}
            y1={PAD_T}
            x2={coords[hoverIdx].x}
            y2={PAD_T + PLOT_H}
            stroke="#576159"
            strokeWidth={1}
            strokeDasharray="3 2"
          />
        )}

        {/* Win chance curve */}
        <polyline
          points={polylinePts}
          fill="none"
          stroke="#18211C"
          strokeWidth={2}
          strokeLinejoin="round"
          strokeLinecap="round"
        />

        {/* Markers */}
        {n > 1 &&
          safeHistory.map((pt, i) => {
            const { x, y } = coords[i];
            const isHovered = hoverIdx === i;
            const isLatest = i === n - 1;
            const sideColor = pt.isPlayerMove ? '#1F4FB2' : botAccent;
            const gColor = gradeDotColor(pt.grade);

            return (
              <g key={`${pt.turn}-${i}`}>
                {(isHovered || (hoverIdx === null && isLatest)) && (
                  <circle cx={x} cy={y} r={isHovered ? 6.5 : 5.2} fill={sideColor} fillOpacity={0.22} />
                )}
                {gColor ? (
                  <circle
                    cx={x}
                    cy={y}
                    r={isHovered ? 4.8 : 3.5}
                    fill={gColor}
                    stroke="#18211C"
                    strokeWidth={isHovered ? 1.5 : 1}
                  />
                ) : i > 0 ? (
                  <circle
                    cx={x}
                    cy={y}
                    r={isHovered ? 4 : isLatest ? 3.1 : 2.4}
                    fill="#FFFFFF"
                    stroke={sideColor}
                    strokeWidth={isHovered ? 1.8 : 1.3}
                  />
                ) : null}
              </g>
            );
          })}

        {/* Y-Axis Labels */}
        {[
          { text: '100', y: PAD_T + 3 },
          { text: '75', y: y75 + 3 },
          { text: '50', y: MID_Y + 3 },
          { text: '25', y: y25 + 3 },
          { text: '0', y: PAD_T + PLOT_H + 2 },
        ].map((lbl) => (
          <text
            key={lbl.text}
            x={PAD_L - 4}
            y={lbl.y}
            textAnchor="end"
            fontSize="9"
            fill="#576159"
          >
            {lbl.text}
          </text>
        ))}

        {/* X-Axis Labels */}
        {n > 1 && (
          <>
            <text x={PAD_L + 8} y={PAD_T + PLOT_H + 13} textAnchor="middle" fontSize="9" fill="#576159">
              Start
            </text>
            {n > 4 && (
              <text
                x={PAD_L + PLOT_W / 2}
                y={PAD_T + PLOT_H + 13}
                textAnchor="middle"
                fontSize="9"
                fill="#576159"
              >
                T{safeHistory[Math.floor((n - 1) / 2)].turn}
              </text>
            )}
            <text
              x={PAD_L + PLOT_W - 6}
              y={PAD_T + PLOT_H + 13}
              textAnchor="middle"
              fontSize="9"
              fill="#576159"
            >
              T{safeHistory[n - 1].turn}
            </text>
          </>
        )}

        {/* Outer Plot Border */}
        <rect x={PAD_L} y={PAD_T} width={PLOT_W} height={PLOT_H} fill="none" stroke="#C9CFC5" strokeWidth={1} />
      </svg>
    </div>
  );
}
