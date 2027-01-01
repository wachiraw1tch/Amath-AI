import { useEffect, useMemo, useRef, useState } from 'react';
import { AlertCircle, X } from 'lucide-react';
import type {
  BoardCellDto,
  CellMultiplier,
  GhostTileDto,
  RackTileDto,
} from '../types/api';
import { BlankPickerModal } from './BlankPickerModal';

export interface DraftPlacement {
  row: number;
  col: number;
  rackIndex: number;
  tile: RackTileDto;
  blankSymbol?: string;
}

interface PendingSpecialPicker {
  row: number;
  col: number;
  rackIndex: number;
  tile: RackTileDto;
}

interface PointerDragState {
  source: 'RACK' | 'DRAFT';
  rackIndex: number;
  tile: RackTileDto;
  fromRow?: number;
  fromCol?: number;
  blankSymbol?: string;
  startX: number;
  startY: number;
  currentX: number;
  currentY: number;
  isDragging: boolean;
}

export interface InteractiveBoardRackProps {
  board: BoardCellDto[][];
  playerRack: RackTileDto[];
  resetKey: string;
  canInteract: boolean;
  isExchangeMode?: boolean;
  exchangeIndices?: number[];
  maxSwappableTiles?: number;
  onToggleExchangeIndex?: (rackIndex: number) => void;
  drafts: DraftPlacement[];
  onDraftsChange: React.Dispatch<React.SetStateAction<DraftPlacement[]>>;
  ghostTiles?: GhostTileDto[] | null;
  lastMoveTint?: string;
  lastMoveAccent?: string;
  leftRail?: React.ReactNode;
  errorToast?: { en: string; th?: string } | null;
  onDismissError?: () => void;
  onInteraction?: () => void;
  renderActions: (helpers: {
    shuffleRack: () => void;
    recallAll: () => void;
  }) => React.ReactNode;
}

const DRAG_THRESHOLD_PX = 5;

function isSpecialTile(tile: RackTileDto): boolean {
  return (
    tile.isBlank ||
    tile.symbol === 'BLANK' ||
    tile.symbol === '+/-' ||
    tile.symbol === 'x/÷' ||
    tile.symbol === '×/÷'
  );
}

export function displaySymbol(sym: string): string {
  if (sym === 'BLANK') return '';
  if (sym === 'x') return '×';
  if (sym === 'x/÷') return '×/÷';
  return sym;
}

function cellEmptyStyle(mult: CellMultiplier): { bg: string; text: string; label: string } {
  switch (mult) {
    case 'START':
      return { bg: '#E9E4D2', text: '#1F4D3A', label: '★' };
    case '3E':
      return { bg: '#C0392B', text: '#FFFFFF', label: '3E' };
    case '2E':
      return { bg: '#EDC14A', text: '#18211C', label: '2E' };
    case '3P':
      return { bg: '#2C6AA8', text: '#FFFFFF', label: '3P' };
    case '2P':
      return { bg: '#EE9552', text: '#18211C', label: '2P' };
    default:
      return { bg: '#3A6B54', text: '#FFFFFF', label: '' };
  }
}

function reorderRackByVisibleSlot(
  prevOrder: number[],
  placedSet: Set<number>,
  rackIndex: number,
  targetVisiblePos: number
): number[] {
  const without = prevOrder.filter((idx) => idx !== rackIndex);
  let insertAt = without.length;

  if (targetVisiblePos <= 0) {
    const firstVisibleIdx = without.findIndex((idx) => !placedSet.has(idx));
    insertAt = firstVisibleIdx === -1 ? 0 : firstVisibleIdx;
  } else {
    let seenVisible = 0;
    for (let i = 0; i < without.length; i++) {
      if (!placedSet.has(without[i])) {
        seenVisible++;
        if (seenVisible === targetVisiblePos) {
          insertAt = i + 1;
          break;
        }
      }
    }
  }

  const next = [...without.slice(0, insertAt), rackIndex, ...without.slice(insertAt)];
  if (next.length === prevOrder.length && next.every((v, i) => v === prevOrder[i])) {
    return prevOrder;
  }
  return next;
}

export function InteractiveBoardRack({
  board,
  playerRack,
  resetKey,
  canInteract,
  isExchangeMode = false,
  exchangeIndices = [],
  maxSwappableTiles = 0,
  onToggleExchangeIndex,
  drafts,
  onDraftsChange,
  ghostTiles,
  lastMoveTint = '#FFEBEE',
  lastMoveAccent = '#C62828',
  leftRail,
  errorToast,
  onDismissError,
  onInteraction,
  renderActions,
}: InteractiveBoardRackProps) {
  const [rackOrder, setRackOrder] = useState<number[]>(() => playerRack.map((t) => t.index));
  const [selectedRackIndex, setSelectedRackIndex] = useState<number | null>(null);
  const [selectedDraftCoord, setSelectedDraftCoord] = useState<{ row: number; col: number } | null>(
    null
  );
  const [pendingSpecial, setPendingSpecial] = useState<PendingSpecialPicker | null>(null);

  const [pointerDrag, setPointerDrag] = useState<PointerDragState | null>(null);
  const [hoverBoardCell, setHoverBoardCell] = useState<{ row: number; col: number } | null>(null);
  const [isHoveringRack, setIsHoveringRack] = useState(false);

  const rackTrayRef = useRef<HTMLDivElement | null>(null);
  const pointerDragRef = useRef<PointerDragState | null>(null);
  const suppressNextClickRef = useRef(false);

  // Reset rack order and interaction state when turn or puzzle changes
  useEffect(() => {
    setRackOrder(playerRack.map((t) => t.index));
    setSelectedRackIndex(null);
    setSelectedDraftCoord(null);
    setPendingSpecial(null);
    pointerDragRef.current = null;
    setPointerDrag(null);
    setHoverBoardCell(null);
    setIsHoveringRack(false);
  }, [resetKey, playerRack]);

  useEffect(() => {
    if (isExchangeMode) {
      setSelectedRackIndex(null);
      setSelectedDraftCoord(null);
      pointerDragRef.current = null;
      setPointerDrag(null);
    }
  }, [isExchangeMode]);

  const draftByCoord = useMemo(() => {
    const map = new Map<string, DraftPlacement>();
    for (const d of drafts) {
      map.set(`${d.row},${d.col}`, d);
    }
    return map;
  }, [drafts]);

  const placedRackIndices = useMemo(() => {
    return new Set(drafts.map((d) => d.rackIndex));
  }, [drafts]);

  const ghostByCoord = useMemo(() => {
    const map = new Map<string, GhostTileDto>();
    if (ghostTiles) {
      for (const g of ghostTiles) {
        map.set(`${g.row},${g.col}`, g);
      }
    }
    return map;
  }, [ghostTiles]);

  const rackByIndex = useMemo(() => {
    const map = new Map<number, RackTileDto>();
    for (const t of playerRack) map.set(t.index, t);
    return map;
  }, [playerRack]);

  const visibleRackTiles = useMemo(() => {
    return rackOrder
      .filter((idx) => !placedRackIndices.has(idx))
      .map((idx) => rackByIndex.get(idx))
      .filter((t): t is RackTileDto => Boolean(t));
  }, [rackOrder, placedRackIndices, rackByIndex]);

  const tryPlaceRackTile = (row: number, col: number, rackIndex: number) => {
    if (!canInteract || isExchangeMode) return;
    if (board[row][col].tile !== null) return;
    if (draftByCoord.has(`${row},${col}`)) return;
    if (placedRackIndices.has(rackIndex)) return;

    const tile = rackByIndex.get(rackIndex);
    if (!tile) return;

    onInteraction?.();
    setSelectedRackIndex(null);
    setSelectedDraftCoord(null);

    if (isSpecialTile(tile)) {
      setPendingSpecial({ row, col, rackIndex, tile });
    } else {
      onDraftsChange((prev) => [...prev, { row, col, rackIndex, tile }]);
    }
  };

  const moveDraftTile = (fromRow: number, fromCol: number, toRow: number, toCol: number) => {
    if (!canInteract || isExchangeMode) return;
    if (fromRow === toRow && fromCol === toCol) return;
    if (board[toRow][toCol].tile !== null) return;
    if (draftByCoord.has(`${toRow},${toCol}`)) return;

    onDraftsChange((prev) =>
      prev.map((d) =>
        d.row === fromRow && d.col === fromCol ? { ...d, row: toRow, col: toCol } : d
      )
    );
  };

  const swapDraftTiles = (r1: number, c1: number, r2: number, c2: number) => {
    if (!canInteract || isExchangeMode) return;
    if (r1 === r2 && c1 === c2) return;

    onDraftsChange((prev) =>
      prev.map((d) => {
        if (d.row === r1 && d.col === c1) return { ...d, row: r2, col: c2 };
        if (d.row === r2 && d.col === c2) return { ...d, row: r1, col: c1 };
        return d;
      })
    );
  };

  const recallDraftAt = (row: number, col: number) => {
    if (!canInteract) return;
    onDraftsChange((prev) => prev.filter((d) => !(d.row === row && d.col === col)));
    setSelectedDraftCoord((prev) => (prev && prev.row === row && prev.col === col ? null : prev));
  };

  const recallAll = () => {
    onDraftsChange([]);
    setSelectedRackIndex(null);
    setSelectedDraftCoord(null);
    onInteraction?.();
  };

  const shuffleRack = () => {
    setRackOrder((prev) => {
      const next = [...prev];
      for (let i = next.length - 1; i > 0; i--) {
        const j = Math.floor(Math.random() * (i + 1));
        [next[i], next[j]] = [next[j], next[i]];
      }
      return next;
    });
    setSelectedRackIndex(null);
    setSelectedDraftCoord(null);
  };

  const computeRackInsertSlot = (clientX: number, excludeRackIndex?: number): number => {
    const tray = rackTrayRef.current;
    if (!tray) return 0;
    const tileEls = Array.from(tray.querySelectorAll<HTMLElement>('[data-rack-tile]'));
    let slot = 0;
    for (const el of tileEls) {
      const idx = Number(el.dataset.rackTile);
      if (excludeRackIndex !== undefined && idx === excludeRackIndex) continue;
      const rect = el.getBoundingClientRect();
      const midpoint = rect.left + rect.width / 2;
      if (clientX > midpoint) {
        slot++;
      }
    }
    return slot;
  };

  const isPointInRackTray = (clientX: number, clientY: number, padY = 18): boolean => {
    const tray = rackTrayRef.current;
    if (!tray) return false;
    const rect = tray.getBoundingClientRect();
    return (
      clientX >= rect.left - 12 &&
      clientX <= rect.right + 12 &&
      clientY >= rect.top - padY &&
      clientY <= rect.bottom + padY
    );
  };

  const startRackPointerDown = (e: React.PointerEvent, tile: RackTileDto) => {
    if (!canInteract || isExchangeMode) return;
    if (e.pointerType === 'mouse' && e.button !== 0) return;
    e.preventDefault();
    const next: PointerDragState = {
      source: 'RACK',
      rackIndex: tile.index,
      tile,
      startX: e.clientX,
      startY: e.clientY,
      currentX: e.clientX,
      currentY: e.clientY,
      isDragging: false,
    };
    pointerDragRef.current = next;
    setPointerDrag(next);
  };

  const startDraftPointerDown = (e: React.PointerEvent, draft: DraftPlacement) => {
    if (!canInteract || isExchangeMode) return;
    if (e.pointerType === 'mouse' && e.button !== 0) return;
    e.preventDefault();
    const next: PointerDragState = {
      source: 'DRAFT',
      rackIndex: draft.rackIndex,
      tile: draft.tile,
      fromRow: draft.row,
      fromCol: draft.col,
      blankSymbol: draft.blankSymbol,
      startX: e.clientX,
      startY: e.clientY,
      currentX: e.clientX,
      currentY: e.clientY,
      isDragging: false,
    };
    pointerDragRef.current = next;
    setPointerDrag(next);
  };

  const handleBoardCellClick = (row: number, col: number) => {
    if (!canInteract || isExchangeMode) return;
    const existingDraft = draftByCoord.get(`${row},${col}`);
    if (existingDraft) {
      if (selectedDraftCoord) {
        if (selectedDraftCoord.row === row && selectedDraftCoord.col === col) {
          setSelectedDraftCoord(null);
        } else {
          swapDraftTiles(selectedDraftCoord.row, selectedDraftCoord.col, row, col);
          setSelectedDraftCoord(null);
        }
      } else {
        setSelectedRackIndex(null);
        setSelectedDraftCoord({ row, col });
      }
      return;
    }

    if (board[row][col].tile !== null) return;

    if (selectedDraftCoord !== null) {
      moveDraftTile(selectedDraftCoord.row, selectedDraftCoord.col, row, col);
      setSelectedDraftCoord(null);
      return;
    }

    if (selectedRackIndex !== null) {
      tryPlaceRackTile(row, col, selectedRackIndex);
    }
  };

  const handleRackTileClick = (rackIndex: number) => {
    if (!canInteract) return;
    if (isExchangeMode) {
      onToggleExchangeIndex?.(rackIndex);
      return;
    }

    // If a board draft tile is selected, clicking a rack slot returns it to the rack
    if (selectedDraftCoord !== null) {
      const draft = draftByCoord.get(`${selectedDraftCoord.row},${selectedDraftCoord.col}`);
      if (draft) {
        const targetVisiblePos = visibleRackTiles.findIndex((t) => t.index === rackIndex);
        recallDraftAt(selectedDraftCoord.row, selectedDraftCoord.col);
        if (targetVisiblePos !== -1) {
          setRackOrder((prev) =>
            reorderRackByVisibleSlot(prev, placedRackIndices, draft.rackIndex, targetVisiblePos)
          );
        }
      }
      setSelectedDraftCoord(null);
      return;
    }

    // Click-to-reorder inside rack: if Tile A is selected, clicking Tile B inserts A at B's position
    if (selectedRackIndex !== null) {
      if (selectedRackIndex === rackIndex) {
        setSelectedRackIndex(null);
        return;
      }
      const targetVisiblePos = visibleRackTiles.findIndex((t) => t.index === rackIndex);
      if (targetVisiblePos !== -1) {
        const movingRackIndex = selectedRackIndex;
        setRackOrder((prev) =>
          reorderRackByVisibleSlot(prev, placedRackIndices, movingRackIndex, targetVisiblePos)
        );
      }
      setSelectedRackIndex(null);
      return;
    }

    setSelectedRackIndex(rackIndex);
  };

  const handleRackTrayClick = (e: React.MouseEvent<HTMLDivElement>) => {
    if (!canInteract || isExchangeMode || selectedDraftCoord === null) return;
    if ((e.target as HTMLElement).closest('[data-rack-tile]')) return;
    recallDraftAt(selectedDraftCoord.row, selectedDraftCoord.col);
    setSelectedDraftCoord(null);
  };

  const pointerHandlersRef = useRef({
    board,
    draftByCoord,
    placedRackIndices,
    tryPlaceRackTile,
    moveDraftTile,
    recallDraftAt,
    handleBoardCellClick,
    handleRackTileClick,
  });

  pointerHandlersRef.current = {
    board,
    draftByCoord,
    placedRackIndices,
    tryPlaceRackTile,
    moveDraftTile,
    recallDraftAt,
    handleBoardCellClick,
    handleRackTileClick,
  };

  const hasActivePointer = pointerDrag !== null;
  const isActivelyDragging = Boolean(pointerDrag?.isDragging);

  useEffect(() => {
    if (!isActivelyDragging) return;
    const prevCursor = document.body.style.cursor;
    document.body.style.cursor = 'grabbing';
    return () => {
      document.body.style.cursor = prevCursor;
    };
  }, [isActivelyDragging]);

  useEffect(() => {
    if (!hasActivePointer) return;

    const getBoardCellUnderPoint = (
      clientX: number,
      clientY: number
    ): { row: number; col: number } | null => {
      const el = document.elementFromPoint(clientX, clientY);
      const cellEl = el?.closest<HTMLElement>('[data-board-cell]');
      if (!cellEl?.dataset.boardCell) return null;
      const [rStr, cStr] = cellEl.dataset.boardCell.split(',');
      const row = Number(rStr);
      const col = Number(cStr);
      if (Number.isNaN(row) || Number.isNaN(col)) return null;
      return { row, col };
    };

    const handlePointerMove = (e: PointerEvent) => {
      const curr = pointerDragRef.current;
      if (!curr) return;

      const dist = Math.hypot(e.clientX - curr.startX, e.clientY - curr.startY);
      const isDragging = curr.isDragging || dist >= DRAG_THRESHOLD_PX;
      if (!isDragging) return;

      if (!curr.isDragging) {
        setSelectedRackIndex(null);
        setSelectedDraftCoord(null);
      }

      const updated: PointerDragState = {
        ...curr,
        currentX: e.clientX,
        currentY: e.clientY,
        isDragging: true,
      };
      pointerDragRef.current = updated;
      setPointerDrag(updated);

      const {
        board: liveBoard,
        draftByCoord: draftsMap,
        placedRackIndices: placedSet,
      } = pointerHandlersRef.current;

      const cellCoord = getBoardCellUnderPoint(e.clientX, e.clientY);
      if (
        cellCoord &&
        liveBoard[cellCoord.row][cellCoord.col].tile === null &&
        !draftsMap.has(`${cellCoord.row},${cellCoord.col}`)
      ) {
        setHoverBoardCell((prev) =>
          prev && prev.row === cellCoord.row && prev.col === cellCoord.col ? prev : cellCoord
        );
      } else {
        setHoverBoardCell((prev) => (prev === null ? null : null));
      }

      const overRack = isPointInRackTray(e.clientX, e.clientY, 18);
      setIsHoveringRack(overRack);

      if (overRack && updated.source === 'RACK') {
        const targetSlot = computeRackInsertSlot(e.clientX, updated.rackIndex);
        setRackOrder((prev) =>
          reorderRackByVisibleSlot(prev, placedSet, updated.rackIndex, targetSlot)
        );
      }
    };

    const finishDrag = (e: PointerEvent | null) => {
      const curr = pointerDragRef.current;
      pointerDragRef.current = null;
      setPointerDrag(null);
      setHoverBoardCell(null);
      setIsHoveringRack(false);

      if (!curr || !e) return;

      suppressNextClickRef.current = true;
      window.setTimeout(() => {
        suppressNextClickRef.current = false;
      }, 0);

      const h = pointerHandlersRef.current;

      // Short press (< 5px movement): treat as click
      if (!curr.isDragging) {
        if (curr.source === 'RACK') {
          h.handleRackTileClick(curr.rackIndex);
        } else if (
          curr.source === 'DRAFT' &&
          curr.fromRow !== undefined &&
          curr.fromCol !== undefined
        ) {
          h.handleBoardCellClick(curr.fromRow, curr.fromCol);
        }
        return;
      }

      // Drag release: check board cell drop first
      const cellCoord = getBoardCellUnderPoint(e.clientX, e.clientY);
      if (cellCoord) {
        const isTargetEmpty =
          h.board[cellCoord.row][cellCoord.col].tile === null &&
          !h.draftByCoord.has(`${cellCoord.row},${cellCoord.col}`);
        if (isTargetEmpty) {
          if (curr.source === 'RACK') {
            h.tryPlaceRackTile(cellCoord.row, cellCoord.col, curr.rackIndex);
          } else if (
            curr.source === 'DRAFT' &&
            curr.fromRow !== undefined &&
            curr.fromCol !== undefined
          ) {
            h.moveDraftTile(curr.fromRow, curr.fromCol, cellCoord.row, cellCoord.col);
          }
          return;
        }
      }

      // Check rack tray drop
      if (isPointInRackTray(e.clientX, e.clientY, 24)) {
        if (curr.source === 'RACK') {
          const targetSlot = computeRackInsertSlot(e.clientX, curr.rackIndex);
          setRackOrder((prev) =>
            reorderRackByVisibleSlot(prev, h.placedRackIndices, curr.rackIndex, targetSlot)
          );
        } else if (
          curr.source === 'DRAFT' &&
          curr.fromRow !== undefined &&
          curr.fromCol !== undefined
        ) {
          const targetSlot = computeRackInsertSlot(e.clientX);
          h.recallDraftAt(curr.fromRow, curr.fromCol);
          setRackOrder((prev) =>
            reorderRackByVisibleSlot(prev, h.placedRackIndices, curr.rackIndex, targetSlot)
          );
        }
      }
    };

    const handlePointerUp = (e: PointerEvent) => finishDrag(e);
    const handlePointerCancel = () => finishDrag(null);

    window.addEventListener('pointermove', handlePointerMove);
    window.addEventListener('pointerup', handlePointerUp);
    window.addEventListener('pointercancel', handlePointerCancel);

    return () => {
      window.removeEventListener('pointermove', handlePointerMove);
      window.removeEventListener('pointerup', handlePointerUp);
      window.removeEventListener('pointercancel', handlePointerCancel);
    };
  }, [hasActivePointer]);

  return (
    <main className="flex-1 flex flex-col items-center justify-center px-3 py-3 sm:py-4 overflow-x-auto">
      <div className="flex items-center justify-center gap-2.5">
        {leftRail}

        {/* Deep Green 15x15 Board Frame */}
        <div className="bg-[#1F4D3A] p-2 sm:p-2.5 rounded-md shadow-md">
          {/* Column Coordinates 0-14 */}
          <div className="grid grid-cols-[18px_repeat(15,34px)] sm:grid-cols-[18px_repeat(15,36px)] gap-[2px] mb-[2px]">
            <div />
            {Array.from({ length: 15 }, (_, c) => (
              <div
                key={c}
                className="text-[10px] text-[#B9CCBF] text-center leading-none pb-0.5 select-none"
              >
                {c}
              </div>
            ))}
          </div>

          {/* 15 Rows */}
          <div className="space-y-[2px]">
            {board.map((rowCells, r) => (
              <div
                key={r}
                className="grid grid-cols-[18px_repeat(15,34px)] sm:grid-cols-[18px_repeat(15,36px)] gap-[2px] items-center"
              >
                <div className="text-[10px] text-[#B9CCBF] text-right pr-1 select-none">{r}</div>

                {rowCells.map((cell, c) => {
                  const coordKey = `${r},${c}`;
                  const draft = draftByCoord.get(coordKey);
                  const ghost = ghostByCoord.get(coordKey);
                  const boardTile = cell.tile;
                  const emptyInfo = cellEmptyStyle(cell.multiplier);

                  const isEmpty = !boardTile && !draft;
                  const isSelectedDraft = Boolean(
                    draft &&
                      selectedDraftCoord &&
                      selectedDraftCoord.row === r &&
                      selectedDraftCoord.col === c
                  );
                  const hasAnySelection =
                    selectedRackIndex !== null || selectedDraftCoord !== null;
                  const isBeingDraggedDraft = Boolean(
                    pointerDrag?.isDragging &&
                      pointerDrag.source === 'DRAFT' &&
                      pointerDrag.fromRow === r &&
                      pointerDrag.fromCol === c
                  );
                  const isDragHoverTarget = Boolean(
                    pointerDrag?.isDragging &&
                      isEmpty &&
                      hoverBoardCell?.row === r &&
                      hoverBoardCell?.col === c
                  );

                  return (
                    <div
                      key={coordKey}
                      data-board-cell={coordKey}
                      onPointerDown={(e) => {
                        if (draft && canInteract && !isExchangeMode) {
                          startDraftPointerDown(e, draft);
                        }
                      }}
                      onClick={() => {
                        if (suppressNextClickRef.current) {
                          suppressNextClickRef.current = false;
                          return;
                        }
                        handleBoardCellClick(r, c);
                      }}
                      className={`relative w-[34px] h-[34px] sm:w-[36px] sm:h-[36px] rounded-[2px] flex items-center justify-center select-none transition-transform ${
                        draft && !isBeingDraggedDraft
                          ? `cursor-grab active:cursor-grabbing touch-none ${
                              isSelectedDraft
                                ? '-translate-y-0.5 scale-[1.04] z-10'
                                : 'hover:scale-[1.03]'
                            }`
                          : isEmpty && hasAnySelection && canInteract
                            ? 'cursor-pointer hover:ring-2 hover:ring-inset hover:ring-[#FFE27A]/85'
                            : isDragHoverTarget
                              ? 'ring-2 ring-inset ring-[#FFE27A]'
                              : ''
                      }`}
                      style={{
                        backgroundColor:
                          isEmpty || isBeingDraggedDraft ? emptyInfo.bg : undefined,
                      }}
                      title={
                        draft
                          ? isSelectedDraft
                            ? 'Selected — click an empty cell to move, another draft tile to swap, or the rack to return'
                            : 'Click to select (move/swap/return), or drag to move'
                          : `(${r}, ${c})${cell.multiplier !== 'NONE' ? ` • ${cell.multiplier}` : ''}`
                      }
                    >
                      {/* Empty Multiplier Square */}
                      {(isEmpty || isBeingDraggedDraft) && emptyInfo.label && (
                        <span
                          className="font-num font-bold leading-none"
                          style={{
                            color: emptyInfo.text,
                            fontSize: cell.multiplier === 'START' ? '16px' : '11px',
                          }}
                        >
                          {emptyInfo.label}
                        </span>
                      )}

                      {/* Committed Board Tile */}
                      {boardTile && (
                        <div
                          className="amath-tile w-full h-full rounded-[3px] flex items-center justify-center relative"
                          style={
                            {
                              backgroundColor: boardTile.placedByLastMove
                                ? lastMoveTint
                                : '#FBF5E1',
                              '--tile-edge': boardTile.placedByLastMove
                                ? lastMoveAccent
                                : '#B7A77C',
                            } as React.CSSProperties
                          }
                        >
                          {(() => {
                            const text = displaySymbol(
                              boardTile.assignedSymbol ?? boardTile.symbol
                            );
                            const isAssigned = Boolean(boardTile.assignedSymbol);
                            return (
                              <span
                                className="font-num font-bold leading-none -mt-1 -ml-0.5"
                                style={{
                                  color: isAssigned ? '#A3271B' : '#18211C',
                                  fontSize: text.length >= 3 ? '11px' : '17px',
                                }}
                              >
                                {text}
                              </span>
                            );
                          })()}
                          <span className="absolute right-[3px] bottom-[3px] text-[8px] font-bold leading-none text-[#5E5640]">
                            {boardTile.points}
                          </span>
                        </div>
                      )}

                      {/* Player Draft Tile (Placed This Turn) */}
                      {draft && !isBeingDraggedDraft && (
                        <div
                          className={`amath-tile w-full h-full rounded-[3px] flex items-center justify-center relative ${
                            isSelectedDraft ? 'ring-2 ring-[#FFE27A]' : ''
                          }`}
                          style={
                            {
                              backgroundColor: isSelectedDraft ? '#FFE27A' : '#D5E4FF',
                              '--tile-edge': isSelectedDraft ? '#9A7400' : '#1F4FB2',
                            } as React.CSSProperties
                          }
                        >
                          {(() => {
                            const text = displaySymbol(draft.blankSymbol ?? draft.tile.symbol);
                            const isAssigned = Boolean(draft.blankSymbol);
                            return (
                              <span
                                className="font-num font-bold leading-none -mt-1 -ml-0.5"
                                style={{
                                  color: isAssigned ? '#A3271B' : '#18211C',
                                  fontSize: text.length >= 3 ? '11px' : '17px',
                                }}
                              >
                                {text}
                              </span>
                            );
                          })()}
                          <span
                            className="absolute right-[3px] bottom-[3px] text-[8px] font-bold leading-none"
                            style={{ color: isSelectedDraft ? '#5E5640' : '#1F4FB2' }}
                          >
                            {draft.tile.points}
                          </span>
                        </div>
                      )}

                      {/* Coach / Puzzle Solution Ghost Overlay */}
                      {ghost && (
                        <div className="pointer-events-none absolute inset-0 rounded-[3px] bg-white/92 border-2 border-dashed border-[#1F4FB2] flex items-center justify-center z-10">
                          <span
                            className="font-num font-bold leading-none"
                            style={{
                              color: ghost.isBlank ? '#A3271B' : '#1F4FB2',
                              fontSize: ghost.symbol.length >= 3 ? '10px' : '16px',
                            }}
                          >
                            {displaySymbol(ghost.symbol)}
                          </span>
                        </div>
                      )}
                    </div>
                  );
                })}
              </div>
            ))}
          </div>

          {/* Board Legend */}
          <div className="mt-2 pt-1 flex flex-wrap items-center justify-center gap-4 text-[11px] text-[#E4EDE6]">
            {[
              { color: '#C0392B', text: '3E  equation ×3' },
              { color: '#EDC14A', text: '2E  equation ×2' },
              { color: '#2C6AA8', text: '3P  tile ×3' },
              { color: '#EE9552', text: '2P  tile ×2' },
            ].map((leg) => (
              <span key={leg.text} className="inline-flex items-center gap-1.5">
                <span
                  className="w-2.5 h-2.5 inline-block rounded-[1px]"
                  style={{ backgroundColor: leg.color }}
                />
                {leg.text}
              </span>
            ))}
          </div>
        </div>
      </div>

      {/* Inline Error Toast */}
      {errorToast && (
        <div className="mt-2.5 w-full max-w-[540px] rounded-md border border-[#EF9A9A] bg-[#FFEBEE] px-3.5 py-2 text-xs text-[#991B1B] flex items-start justify-between gap-2 shadow-xs">
          <div className="flex items-start gap-2">
            <AlertCircle className="h-4 w-4 shrink-0 mt-0.5 text-[#C62828]" />
            <div>
              <div className="font-bold">{errorToast.en}</div>
              {errorToast.th && <div className="text-[11px] text-[#7F1D1D]">{errorToast.th}</div>}
            </div>
          </div>
          {onDismissError && (
            <button
              type="button"
              onClick={onDismissError}
              className="p-0.5 rounded hover:bg-black/5 cursor-pointer"
              aria-label="Dismiss error"
            >
              <X className="h-3.5 w-3.5" />
            </button>
          )}
        </div>
      )}

      {/* Exchange Mode Hint */}
      {isExchangeMode && (
        <div className="mt-2 text-xs font-bold text-[#18211C]">
          Select the tiles to exchange ({exchangeIndices.length} selected, up to {maxSwappableTiles}
          )
        </div>
      )}

      {/* Wooden Rack Tray */}
      <div
        ref={rackTrayRef}
        data-rack-tray="true"
        onClick={handleRackTrayClick}
        title={
          selectedDraftCoord
            ? 'Click anywhere on the rack to return the selected board tile'
            : undefined
        }
        className={`mt-2.5 px-4 py-2.5 rounded-md min-h-[64px] min-w-[390px] sm:min-w-[430px] flex items-center justify-center gap-1.5 shadow-md transition-all ${
          pointerDrag?.isDragging && pointerDrag.source === 'DRAFT' && isHoveringRack
            ? 'ring-2 ring-[#FFE27A]'
            : selectedDraftCoord && canInteract && !isExchangeMode
              ? 'cursor-pointer hover:ring-2 hover:ring-[#FFE27A]/80'
              : ''
        }`}
        style={{
          backgroundColor: isExchangeMode ? '#8A6A12' : '#7A5C3E',
          boxShadow: 'inset 0 -6px 0 0 #513B26, 0 2px 6px rgba(0,0,0,0.2)',
        }}
      >
        {visibleRackTiles.length === 0 ? (
          <span className="text-xs text-[#FBF5E1]/75 italic select-none">
            {drafts.length > 0 ? 'All tiles placed on board (BINGO!)' : 'Rack empty'}
          </span>
        ) : (
          visibleRackTiles.map((tile) => {
            const isSelected = selectedRackIndex === tile.index;
            const isSwapSelected = isExchangeMode && exchangeIndices.includes(tile.index);
            const highlighted = isSelected || isSwapSelected;
            const isBeingDragged = Boolean(
              pointerDrag?.isDragging &&
                pointerDrag.source === 'RACK' &&
                pointerDrag.rackIndex === tile.index
            );
            const sym = displaySymbol(tile.symbol);

            return (
              <button
                key={tile.index}
                type="button"
                data-rack-tile={tile.index}
                onPointerDown={(e) => startRackPointerDown(e, tile)}
                onClick={() => {
                  if (suppressNextClickRef.current) {
                    suppressNextClickRef.current = false;
                    return;
                  }
                  handleRackTileClick(tile.index);
                }}
                disabled={!canInteract}
                className={`relative w-[44px] h-[44px] rounded-[4px] flex items-center justify-center select-none touch-none transition-transform disabled:cursor-default ${
                  isBeingDragged
                    ? 'bg-black/20 border border-dashed border-[#FBF5E1]/40 cursor-grabbing'
                    : `amath-tile-rack ${
                        isExchangeMode ? 'cursor-pointer' : canInteract ? 'cursor-grab' : ''
                      } ${
                        highlighted ? '-translate-y-1.5' : canInteract ? 'hover:-translate-y-1' : ''
                      }`
                }`}
                style={
                  isBeingDragged
                    ? undefined
                    : ({
                        backgroundColor: highlighted ? '#FFE27A' : '#FBF5E1',
                        '--tile-edge': highlighted ? '#9A7400' : '#B7A77C',
                      } as React.CSSProperties)
                }
                title={
                  tile.isBlank
                    ? 'Blank tile (0 pts) — click or drag to board/rack'
                    : `${tile.symbol} (${tile.points} pts) — drag or click to reorder or place`
                }
              >
                {!isBeingDragged && (
                  <>
                    <span
                      className="font-num font-bold leading-none -mt-1 -ml-0.5 text-[#18211C]"
                      style={{
                        fontSize: sym.length >= 3 ? '12px' : '19px',
                      }}
                    >
                      {tile.isBlank ? '' : sym}
                    </span>
                    {tile.isBlank && (
                      <span className="text-[9px] font-extrabold text-[#9A7400] -mt-1">BLK</span>
                    )}
                    <span className="absolute right-[4px] bottom-[4px] text-[9px] font-bold leading-none text-[#5E5640]">
                      {tile.points}
                    </span>
                  </>
                )}
              </button>
            );
          })
        )}
      </div>

      {/* Action Bar */}
      <div className="mt-3 flex flex-wrap items-center justify-center gap-2">
        {renderActions({ shuffleRack, recallAll })}
      </div>

      {/* Blank / Special Operator Picker Modal */}
      {pendingSpecial && (
        <BlankPickerModal
          tileSymbol={pendingSpecial.tile.symbol}
          row={pendingSpecial.row}
          col={pendingSpecial.col}
          onSelect={(chosenSymbol) => {
            onDraftsChange((prev) => [
              ...prev,
              {
                row: pendingSpecial.row,
                col: pendingSpecial.col,
                rackIndex: pendingSpecial.rackIndex,
                tile: pendingSpecial.tile,
                blankSymbol: chosenSymbol,
              },
            ]);
            setPendingSpecial(null);
          }}
          onCancel={() => setPendingSpecial(null)}
        />
      )}

      {/* Full-Opacity Floating Dragged Tile Preview (Pointer Events) */}
      {pointerDrag?.isDragging &&
        (() => {
          const effectiveSym = displaySymbol(pointerDrag.blankSymbol ?? pointerDrag.tile.symbol);
          const isAssignedBlank = Boolean(pointerDrag.blankSymbol);
          const showUnassignedBlank = pointerDrag.tile.isBlank && !isAssignedBlank;

          return (
            <div
              aria-hidden="true"
              className="fixed pointer-events-none z-50 opacity-100 w-[44px] h-[44px] rounded-[4px] flex items-center justify-center select-none"
              style={{
                left: pointerDrag.currentX,
                top: pointerDrag.currentY,
                transform: 'translate(-50%, -50%)',
                backgroundColor: '#FBF5E1',
                boxShadow: 'inset 0 -4px 0 0 #B7A77C, 0 10px 22px rgba(0, 0, 0, 0.34)',
              }}
            >
              {!showUnassignedBlank ? (
                <span
                  className="font-num font-bold leading-none -mt-1 -ml-0.5"
                  style={{
                    color: isAssignedBlank ? '#A3271B' : '#18211C',
                    fontSize: effectiveSym.length >= 3 ? '12px' : '19px',
                  }}
                >
                  {effectiveSym}
                </span>
              ) : (
                <span className="text-[9px] font-extrabold text-[#9A7400] -mt-1">BLK</span>
              )}
              <span className="absolute right-[4px] bottom-[4px] text-[9px] font-bold leading-none text-[#5E5640]">
                {pointerDrag.tile.points}
              </span>
            </div>
          );
        })()}
    </main>
  );
}
