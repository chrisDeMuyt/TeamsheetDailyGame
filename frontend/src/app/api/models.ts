/** Mirrors the backend DTOs (com.teamsheet.api.Dtos). */

export type Role = 'starter' | 'sub_used';

export interface Slot {
  slot: number;
  pos: string;
  role: Role;
  x: number | null;
  y: number | null;
}

/** "match" = a real game; "all_time" = a club's/country's all-time XI (no opponent, result, date or subs). */
export type PuzzleKind = 'match' | 'all_time';

/** What the card, title and kick-off screen need (shared by Puzzle and Reveal). */
export interface MatchInfo {
  kind?: PuzzleKind;
  team: string;
  opponent: string | null;
  /** From the team's side, e.g. "1-1 aet, won 4-3 on penalties", "lost 0-2". Null for an all-time XI. */
  result: string | null;
  competition: string;
  date: string | null; // ISO date; null for an all-time XI
  /** All-time XI only: e.g. "Most Premier League appearances". */
  basis?: string | null;
}

export interface Puzzle extends MatchInfo {
  number: number;
  formation: string;
  slots: Slot[];
}

export type PickResult = 'hit' | 'miss' | 'timeout';

/** A guess that consumed one of the 3 attempts. */
export interface Pick {
  guessIndex: number;
  text: string;
  result: PickResult;
  slot?: number;
  name?: string;
  shortName?: string;
  sub?: boolean;
  tier?: string;
  points: number;
}

export interface PlayView {
  playId: string;
  puzzleNumber: number;
  guessesUsed: number;
  guessesLeft: number;
  finished: boolean;
  totalScore: number;
  deadline: string | null;
  guesses: Pick[];
}

/** "Did you mean" suggestion; exact = the typed text is this player's full name. */
export interface PlayerOption {
  id: number;
  name: string;
  exact: boolean;
}

/** Today's number, plus this device's play if Start was already pressed. */
export interface TodayStatus {
  puzzleNumber: number;
  play: PlayView | null;
}

export type GuessResultType = 'hit' | 'miss' | 'duplicate' | 'ambiguous' | 'timeout';

export interface GuessResult {
  result: GuessResultType;
  guessIndex?: number;
  guessesLeft: number;
  slot?: number;
  name?: string;
  shortName?: string;
  sub?: boolean;
  tier?: string;
  points: number;
  totalScore: number;
  finished: boolean;
  deadline?: string;
  message?: string;
}

export interface PoolEntry {
  slot: number;
  name: string;
  shortName: string;
  pos: string;
  role: Role;
  x: number | null;
  y: number | null;
  minuteOn: number | null;
  minuteOff: number | null;
  replacedSlot: number | null;
  pickPct: number;
  picked: boolean;
}

export interface Reveal extends MatchInfo {
  puzzleNumber: number;
  formation: string;
  pctSource: 'seed' | 'live';
  pool: PoolEntry[];
  picks: Pick[];
  totalScore: number;
  /** This device's history (all finished games, including this one). */
  stats?: PlayerStats;
}

export interface PlayerStats {
  played: number;
  currentStreak: number;
  maxStreak: number;
  bestScore: number;
}
