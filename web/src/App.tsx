import { useCallback, useEffect, useState } from 'react';
import { ApiError, createGame, fetchPuzzles } from './api/client';
import { GameStudio } from './components/GameStudio';
import { PuzzleTrainer } from './components/PuzzleTrainer';
import { StartScreen } from './components/StartScreen';
import type {
  GameStateResponse,
  MatchConfig,
  PuzzleFilterCategory,
  PuzzleSummaryDto,
} from './types/api';
import {
  loadSolvedPuzzleIds,
  matchesPuzzleCategory,
  saveSolvedPuzzleIds,
} from './utils/puzzleProgress';

const DEFAULT_CONFIG: MatchConfig = {
  botProfile: 'TAIPAN',
  firstMover: 'PLAYER',
  coachEnabled: true,
};

type StudioView = 'LOBBY' | 'GAME' | 'PUZZLE';

export default function App() {
  const [view, setView] = useState<StudioView>('LOBBY');
  const [matchConfig, setMatchConfig] = useState<MatchConfig>(DEFAULT_CONFIG);
  const [gameState, setGameState] = useState<GameStateResponse | null>(null);
  const [isStarting, setIsStarting] = useState(false);
  const [startError, setStartError] = useState<string | null>(null);

  const [puzzles, setPuzzles] = useState<PuzzleSummaryDto[]>([]);
  const [puzzlesLoading, setPuzzlesLoading] = useState(false);
  const [puzzleStartId, setPuzzleStartId] = useState<string | null>(null);
  const [puzzleStartCategory, setPuzzleStartCategory] = useState<PuzzleFilterCategory>('ALL');
  const [solvedIds, setSolvedIds] = useState<Set<string>>(() => new Set(loadSolvedPuzzleIds()));

  const loadPuzzles = useCallback(async () => {
    setPuzzlesLoading(true);
    try {
      const list = await fetchPuzzles();
      if (Array.isArray(list)) {
        setPuzzles(list);
      }
    } catch {
      // Offline state is surfaced by StartScreen health/bots banner
    } finally {
      setPuzzlesLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadPuzzles();
  }, [loadPuzzles]);

  const handleMarkSolved = useCallback((puzzleId: string) => {
    setSolvedIds((prev) => {
      if (prev.has(puzzleId)) return prev;
      const next = new Set(prev);
      next.add(puzzleId);
      saveSolvedPuzzleIds(next);
      return next;
    });
  }, []);

  const launchMatch = async (config: MatchConfig) => {
    setMatchConfig(config);
    setStartError(null);
    setIsStarting(true);
    try {
      const created = await createGame(config);
      setGameState(created);
      setView('GAME');
    } catch (err) {
      setStartError(
        err instanceof ApiError ? err.message : 'Failed to start match. Is the API running?'
      );
      setGameState(null);
      setView('LOBBY');
    } finally {
      setIsStarting(false);
    }
  };

  const openPuzzles = (category: PuzzleFilterCategory) => {
    const pool = puzzles.filter((p) => matchesPuzzleCategory(p, category));
    if (pool.length === 0) return;
    const firstUnsolved = pool.find((p) => !solvedIds.has(p.puzzleId)) ?? pool[0];
    setPuzzleStartCategory(category);
    setPuzzleStartId(firstUnsolved.puzzleId);
    setView('PUZZLE');
  };

  if (view === 'GAME' && gameState) {
    return (
      <GameStudio
        gameState={gameState}
        onGameStateChange={setGameState}
        onNewGame={() => {
          setStartError(null);
          setGameState(null);
          setView('LOBBY');
        }}
        onRematch={() => launchMatch(matchConfig)}
      />
    );
  }

  if (view === 'PUZZLE' && puzzleStartId && puzzles.length > 0) {
    return (
      <PuzzleTrainer
        puzzles={puzzles}
        initialPuzzleId={puzzleStartId}
        initialCategory={puzzleStartCategory}
        solvedIds={solvedIds}
        onMarkSolved={handleMarkSolved}
        onExitToLobby={() => {
          setStartError(null);
          setView('LOBBY');
        }}
      />
    );
  }

  return (
    <StartScreen
      initialConfig={matchConfig}
      isStarting={isStarting}
      startError={startError}
      puzzles={puzzles}
      puzzlesLoading={puzzlesLoading}
      solvedIds={solvedIds}
      onReloadPuzzles={() => void loadPuzzles()}
      onStartMatch={launchMatch}
      onOpenPuzzles={openPuzzles}
    />
  );
}
