import { Pick, PoolEntry, Reveal, Slot, MatchInfo } from '../api/models';

/** One circle on the pitch or the subs strip. */
export interface Spot {
  slot: number;
  pos: string;
  sub: boolean;
  x: number | null;
  y: number | null;
  /** empty = not guessed yet; hit = your pick during play; revealed / picked = after the game. */
  state: 'empty' | 'hit' | 'revealed' | 'picked';
  label: string;        // position (empty) or short name
  detail?: string;      // pick % after reveal
  points?: number;      // shown inside the circle on a hit
}

export function playSpots(slots: Slot[], picks: Pick[]): Spot[] {
  const hits = new Map(picks.filter((p) => p.result === 'hit' && p.slot).map((p) => [p.slot!, p]));
  return slots.map((s) => {
    const hit = hits.get(s.slot);
    return {
      slot: s.slot,
      pos: s.pos,
      sub: s.role === 'sub_used',
      x: s.x,
      y: s.y,
      state: hit ? 'hit' : 'empty',
      label: hit ? (hit.shortName ?? hit.name ?? '') : s.pos,   // pitch keeps the short name
      points: hit?.points,
    };
  });
}

export function revealSpots(pool: PoolEntry[]): Spot[] {
  return pool.map((p) => ({
    slot: p.slot,
    pos: p.pos,
    sub: p.role === 'sub_used',
    x: p.x,
    y: p.y,
    state: p.picked ? 'picked' : 'revealed',
    label: p.shortName,
    detail: formatPct(p.pickPct),
  }));
}

/** 58 -> "58%", 3.1 -> "3.1%", 8.0 -> "8%". */
export function formatPct(pct: number): string {
  const rounded = Math.round(pct * 10) / 10;
  return `${Number.isInteger(rounded) ? rounded : rounded.toFixed(1)}%`;
}

/** "UEFA Champions League Final" -> "Champions League Final". */
export function competitionLong(c: string): string {
  return c.replace(/^(UEFA|FIFA)\s+/, '');
}

/** "UEFA Champions League Final" -> "CL Final" (header subtitle). */
export function competitionShort(c: string): string {
  return competitionLong(c).replace('Champions League', 'CL').replace('World Cup', 'WC');
}

export function isAllTime(m: MatchInfo): boolean {
  return m.kind === 'all_time';
}

/** Line under the title: "World Cup Final · 18 Dec 2022", or "All-time XI". */
export function matchLine(m: MatchInfo): string {
  return isAllTime(m) || !m.date
    ? competitionLong(m.competition)
    : `${competitionLong(m.competition)} · ${formatMatchDate(m.date)}`;
}

/** The card's headline: the scoreline split into main + note ("aet, 4–3 pens"), or an all-time XI's basis. */
export function headline(m: MatchInfo): { main: string; note: string } {
  if (isAllTime(m) || m.opponent == null || m.result == null) return { main: m.basis ?? m.team, note: '' };
  const s = scoreline(m.team, m.opponent, m.result);
  const i = s.indexOf(' (');
  return i < 0 ? { main: s, note: '' } : { main: s.slice(0, i), note: s.slice(i + 2, -1) };
}

export function formatMatchDate(iso: string): string {
  const [y, m, d] = iso.split('-').map(Number);
  const months = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
  return `${d} ${months[m - 1]} ${y}`;
}

/**
 * "Chelsea 1–1 Bayern Munich (aet, 4–3 pens)" from the stored result, which is always from the team's side:
 * "1-1 aet, won 4-3 on penalties", "lost 0-2", "2-1 aet (golden goal)", "4-0 (lost first leg 1-4)".
 */
export function scoreline(team: string, opponent: string, result: string): string {
  const m = /^(?:lost |won )?(\d+)-(\d+)\s*(.*)$/.exec(result.trim());
  if (!m) return `${team} v ${opponent}`;
  const [, a, b, rest] = m;
  const note = rest
    .replace(/\s*\(([^)]*)\)/g, ', $1')                                 // "aet (golden goal)" -> "aet, golden goal"
    .replace(/^,\s*/, '')
    .replace(/(?:won|lost) (\d+)-(\d+) on penalties/, '$1-$2 pens')
    .replace(/(\d+)-(\d+)/g, '$1–$2')
    .trim();
  return `${team} ${a}–${b} ${opponent}${note ? ` (${note})` : ''}`;
}

/** "0:18" */
export function formatClock(ms: number): string {
  const s = Math.max(0, Math.ceil(ms / 1000));
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
}

/** Points split for display: a sub's +15 bonus shown separately ("Proper Fan 60 + 15"). */
export const SUB_BONUS = 15;

/** Guess list below the pitch: the full name of a correct guess ("John Terry"), or what was typed. */
export function pickLabel(p: Pick): string {
  if (p.result === 'hit') return p.name ?? p.shortName ?? p.text;
  return p.text.trim() || '—';
}

export function pickOutcome(p: Pick): string {
  if (p.result === 'miss') return 'Not in squad';
  if (p.result === 'timeout') return "Time's up";
  return p.tier ?? '';
}

// ---------------------------------------------------------------- share text

/** One emoji per tier for the share text, so it never spells out tier names. */
export const TIER_EMOJI: Record<string, string> = {
  'Tap-in': '🥅',
  'Solid Shout': '📣',
  'Proper Fan': '🪭',
  'Hidden Gem': '💎',
  'Cult Hero': '🐐',
};
const MISS = '❌';
const TIMEOUT = '⏱️';

const GRASS = '🟩';
const PLAYER = '⚪';
const LIT = '🟡';
const COLS = 5;

/**
 * Pitch x (0-100) -> one of 5 columns, rounding away from the centre so pairs mirror each other:
 * CMs at 40/60 -> columns 1 and 3 (⚪⚪🟩⚪⚪), not 2 and 3.
 */
export function columnFor(x: number): number {
  const offset = (x - 50) / 20;
  const rounded = Math.sign(offset) * Math.round(Math.abs(offset));
  return Math.min(COLS - 1, Math.max(0, 2 + rounded));
}

/**
 * Mini pitch with your picks lit, attack at the top:
 *   Teamsheet #1 · 185 pts
 *   🟩🟩⚪🟩🟩
 *   ...
 *   Subs ⚪🟡⚪
 */
export function buildShareText(reveal: Reveal, streak: number, link?: string): string {
  const starters = reveal.pool.filter((p) => p.role === 'starter' && p.x != null && p.y != null);
  const subs = reveal.pool.filter((p) => p.role === 'sub_used');

  // Group starters into rows: sort by y (attack first) and merge players within 6 units of a row's first y.
  const sorted = [...starters].sort((a, b) => b.y! - a.y!);
  const rows: PoolEntry[][] = [];
  for (const p of sorted) {
    const row = rows[rows.length - 1];
    if (row && row[0].y! - p.y! <= 6) row.push(p);
    else rows.push([p]);
  }

  const lines = rows.map((row) => {
    const cells: string[] = Array(COLS).fill(GRASS);
    for (const p of [...row].sort((a, b) => a.x! - b.x!)) {
      let col = columnFor(p.x!);
      if (cells[col] !== GRASS) {
        // Collision: move outward from the centre first, so mirrored players stay mirrored.
        const away = p.x! >= 50 ? 1 : -1;
        const tries = [col + away, col - away, col + 2 * away, col - 2 * away];
        col = tries.find((c) => c >= 0 && c < COLS && cells[c] === GRASS) ?? col;
      }
      cells[col] = p.picked ? LIT : PLAYER;
    }
    return cells.join('');
  });

  const subLine = subs.length ? `Subs ${subs.map((s) => (s.picked ? LIT : PLAYER)).join('')}` : '';
  const results = reveal.picks
    .map((p) => (p.result === 'hit' ? (TIER_EMOJI[p.tier ?? ''] ?? '✅') : p.result === 'timeout' ? TIMEOUT : MISS))
    .join(' ');

  return [
    `Teamsheet #${reveal.puzzleNumber} · ${reveal.totalScore} pts`,
    ...lines,
    subLine,
    results,
    streak > 1 ? `🔥 ${streak}-day streak` : '',
    link ?? '',
  ]
    .filter(Boolean)
    .join('\n');
}
