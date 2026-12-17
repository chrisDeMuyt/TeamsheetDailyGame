-- All-time XI puzzles (user decision 2026-12-17): a club's or country's most-used players by position, e.g.
-- "Liverpool · All-time XI · most Premier League appearances". No date, opponent, score or subs.
-- kind = 'match' (every existing row) | 'all_time'; basis = the one-line rule shown instead of the scoreline.

ALTER TABLE match ADD COLUMN kind TEXT NOT NULL DEFAULT 'match' CHECK (kind IN ('match', 'all_time'));
ALTER TABLE match ADD COLUMN basis TEXT;
ALTER TABLE match ALTER COLUMN match_date DROP NOT NULL;
ALTER TABLE match ALTER COLUMN opponent DROP NOT NULL;
ALTER TABLE match ALTER COLUMN result DROP NOT NULL;
ALTER TABLE match ADD CONSTRAINT match_fields_by_kind CHECK (
    (kind = 'match' AND match_date IS NOT NULL AND opponent IS NOT NULL AND result IS NOT NULL)
    OR (kind = 'all_time' AND basis IS NOT NULL));
