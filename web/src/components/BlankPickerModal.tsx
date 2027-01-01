import { useEffect } from 'react';
import { X } from 'lucide-react';

interface BlankPickerModalProps {
  tileSymbol: string; // "BLANK", "+/-", "x/÷"
  row: number;
  col: number;
  onSelect: (chosenSymbol: string) => void;
  onCancel: () => void;
}

const BLANK_NUMBERS = Array.from({ length: 21 }, (_, i) => String(i));
const BLANK_OPS: Array<{ value: string; label: string }> = [
  { value: '+', label: '+' },
  { value: '-', label: '-' },
  { value: 'x', label: '×' },
  { value: '÷', label: '÷' },
  { value: '=', label: '=' },
];

export function BlankPickerModal({
  tileSymbol,
  row,
  col,
  onSelect,
  onCancel,
}: BlankPickerModalProps) {
  const isAddSub = tileSymbol === '+/-';
  const isMulDiv = tileSymbol === 'x/÷' || tileSymbol === '×/÷';

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onCancel();
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [onCancel]);

  const title = isAddSub
    ? 'Assign +/- Operator'
    : isMulDiv
      ? 'Assign ×/÷ Operator'
      : 'Assign Blank Tile Value';

  return (
    <div
      className="fixed inset-0 z-50 bg-black/45 backdrop-blur-[1px] flex items-center justify-center p-4"
      onClick={onCancel}
    >
      <div
        className="w-full max-w-md bg-[#F7F8F4] border border-[#C9CFC5] rounded-xl shadow-2xl overflow-hidden"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="bg-[#1F4D3A] px-5 py-3.5 flex items-center justify-between text-white">
          <div>
            <h3 className="font-num text-base font-bold">{title}</h3>
            <p className="text-[11px] text-[#C8DACD]">
              Placing on board square ({row}, {col})
            </p>
          </div>
          <button
            type="button"
            onClick={onCancel}
            className="p-1 rounded hover:bg-white/15 cursor-pointer transition"
            aria-label="Close"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="p-5 space-y-4">
          {isAddSub ? (
            <div className="grid grid-cols-2 gap-3">
              {[
                { value: '+', label: '+' },
                { value: '-', label: '−' },
              ].map((op) => (
                <button
                  key={op.value}
                  type="button"
                  onClick={() => onSelect(op.value)}
                  className="amath-tile h-16 rounded-lg bg-[#FBF5E1] hover:bg-[#FFE27A] text-[#A3271B] font-num text-3xl font-bold cursor-pointer transition active:scale-95"
                >
                  {op.label}
                </button>
              ))}
            </div>
          ) : isMulDiv ? (
            <div className="grid grid-cols-2 gap-3">
              {[
                { value: 'x', label: '×' },
                { value: '÷', label: '÷' },
              ].map((op) => (
                <button
                  key={op.value}
                  type="button"
                  onClick={() => onSelect(op.value)}
                  className="amath-tile h-16 rounded-lg bg-[#FBF5E1] hover:bg-[#FFE27A] text-[#A3271B] font-num text-3xl font-bold cursor-pointer transition active:scale-95"
                >
                  {op.label}
                </button>
              ))}
            </div>
          ) : (
            <>
              <div>
                <div className="text-[10px] font-bold uppercase tracking-wider text-[#576159] mb-2">
                  Numbers (0 – 20)
                </div>
                <div className="grid grid-cols-7 gap-1.5">
                  {BLANK_NUMBERS.map((num) => (
                    <button
                      key={num}
                      type="button"
                      onClick={() => onSelect(num)}
                      className="amath-tile h-10 rounded-md bg-[#FBF5E1] hover:bg-[#FFE27A] text-[#A3271B] font-num text-base font-bold cursor-pointer transition active:scale-95"
                    >
                      {num}
                    </button>
                  ))}
                </div>
              </div>

              <div>
                <div className="text-[10px] font-bold uppercase tracking-wider text-[#576159] mb-2">
                  Operators &amp; Equals
                </div>
                <div className="grid grid-cols-5 gap-2">
                  {BLANK_OPS.map((op) => (
                    <button
                      key={op.value}
                      type="button"
                      onClick={() => onSelect(op.value)}
                      className="amath-tile h-11 rounded-md bg-[#FBF5E1] hover:bg-[#FFE27A] text-[#A3271B] font-num text-xl font-bold cursor-pointer transition active:scale-95"
                    >
                      {op.label}
                    </button>
                  ))}
                </div>
              </div>
            </>
          )}

          <div className="pt-2 flex justify-end">
            <button
              type="button"
              onClick={onCancel}
              className="px-4 py-1.5 rounded border border-[#8E968C] bg-white hover:bg-[#F7F8F4] text-xs font-bold text-[#18211C] cursor-pointer"
            >
              Cancel
            </button>
          </div>
        </div>
      </div>
    </div>
  );
}
