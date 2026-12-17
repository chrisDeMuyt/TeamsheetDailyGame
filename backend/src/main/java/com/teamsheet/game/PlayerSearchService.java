package com.teamsheet.game;

import com.teamsheet.api.Dtos.PlayerOption;
import com.teamsheet.domain.MatchPlayer;
import com.teamsheet.domain.Play;
import com.teamsheet.domain.Puzzle;
import com.teamsheet.repo.PlayRepository;
import com.teamsheet.repo.PlayerRepository;
import com.teamsheet.repo.PlayerRepository.OptionRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * "Did you mean": up to {@link #OPTIONS} players for what the user has typed, searched across every player but
 * favouring the puzzle's line-up when the match is equally good (two players with the same name: the one in the
 * line-up comes first). A player whose full name is exactly the text comes first and is flagged exact.
 */
@Service
public class PlayerSearchService {

    public static final int MIN_CHARS = 2;
    public static final int OPTIONS = 3;
    private static final int CANDIDATES = 10;

    private final PlayerRepository players;
    private final PlayRepository plays;
    private final PuzzleService puzzles;

    public PlayerSearchService(PlayerRepository players, PlayRepository plays, PuzzleService puzzles) {
        this.players = players;
        this.plays = plays;
        this.puzzles = puzzles;
    }

    /** playId (optional) picks the line-up to favour; otherwise today's puzzle. */
    @Transactional(readOnly = true)
    public List<PlayerOption> suggest(String raw, UUID playId) {
        String q = NameNormalizer.normalize(raw);
        if (q.length() < MIN_CHARS) return List.of();
        List<Long> pool = puzzles.orderedPool(puzzleFor(playId)).stream().map(MatchPlayer::getPlayerId).toList();
        List<OptionRow> ranked = new ArrayList<>(players.search(q, pool, CANDIDATES));
        // exact full names first (stable sort, so the line-up player still wins a same-name tie)
        ranked.sort(Comparator.comparing((OptionRow r) -> !NameNormalizer.normalize(r.getName()).equals(q)));
        return ranked.stream().limit(OPTIONS)
                .map(r -> new PlayerOption(r.getId(), r.getName(), NameNormalizer.normalize(r.getName()).equals(q)))
                .toList();
    }

    private Puzzle puzzleFor(UUID playId) {
        if (playId != null) {
            Integer n = plays.findById(playId).map(Play::getPuzzleNumber).orElse(null);
            if (n != null) return puzzles.byNumber(n);
        }
        return puzzles.today();
    }
}
