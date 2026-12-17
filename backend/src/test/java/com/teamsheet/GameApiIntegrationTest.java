package com.teamsheet;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.teamsheet.TestcontainersConfig.MutableClock;
import com.teamsheet.web.RateLimiter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Full API against real Postgres 16 (pg_trgm + unaccent) with V1 + V2 migrations applied. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class GameApiIntegrationTest {

    // Puzzle #1 = Liverpool 2005 (2026-11-11), #4 = Spain 2010 (2026-11-14)
    static final Instant DAY1 = Instant.parse("2026-11-11T12:00:00Z");
    static final Instant SPAIN_DAY = Instant.parse("2026-11-14T12:00:00Z");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MutableClock clock;
    @Autowired JdbcTemplate jdbc;
    @Autowired RateLimiter limiter;

    @BeforeEach
    void resetClock() {
        clock.set(DAY1);
        limiter.clear();   // the test clock doesn't move, so per-IP windows would carry across tests
    }

    // ---------------------------------------------------------------- required cases

    @Test
    void hit() throws Exception {
        String play = newPlay();
        JsonNode r = guess(play, "Gerrard");
        assertThat(r.get("result").asText()).isEqualTo("hit");
        assertThat(r.get("name").asText()).isEqualTo("Steven Gerrard");
        assertThat(r.get("guessIndex").asInt()).isEqualTo(1);
        assertThat(r.get("guessesLeft").asInt()).isEqualTo(2);
        assertThat(r.get("tier").asText()).isEqualTo("Tap-in");   // seed 70% -> 10 pts
        assertThat(r.get("points").asInt()).isEqualTo(10);
        assertThat(r.get("slot").asInt()).isBetween(1, 14);
    }

    @Test
    void fuzzyTypoStillHits() throws Exception {
        JsonNode r = guess(newPlay(), "Steven Gerard");
        assertThat(r.get("result").asText()).isEqualTo("hit");
        assertThat(r.get("name").asText()).isEqualTo("Steven Gerrard");
    }

    @Test
    void miss() throws Exception {
        String play = newPlay();
        JsonNode r = guess(play, "Thierry Henry");
        assertThat(r.get("result").asText()).isEqualTo("miss");
        assertThat(r.get("guessIndex").asInt()).isEqualTo(1);
        assertThat(r.get("guessesLeft").asInt()).isEqualTo(2);
        assertThat(r.get("points").asInt()).isZero();
        assertThat(r.has("name")).isFalse();
    }

    @Test
    void scopedToThisMatchOnly() throws Exception {
        // Xavi is in the DB (Spain 2010) but not in Liverpool 2005's pool
        assertThat(guess(newPlay(), "Xavi").get("result").asText()).isEqualTo("miss");
    }

    @Test
    void accentInsensitiveHit() throws Exception {
        String play = newPlay();
        JsonNode r = guess(play, "SMICER");
        assertThat(r.get("result").asText()).isEqualTo("hit");
        assertThat(r.get("name").asText()).isEqualTo("Vladimír Šmicer");
        // 13th-best-known of 14 in Liverpool 2005 -> Hidden Gem 85, +15 sub bonus
        assertThat(r.get("tier").asText()).isEqualTo("Hidden Gem");
        assertThat(r.get("points").asInt()).isEqualTo(100);

        JsonNode r2 = guess(play, "sami hyypia");
        assertThat(r2.get("result").asText()).isEqualTo("hit");
        assertThat(r2.get("name").asText()).isEqualTo("Sami Hyypiä");
    }

    @Test
    void duplicateIsBlockedAndDoesNotBurnGuess() throws Exception {
        String play = newPlay();
        guess(play, "Gerrard");
        JsonNode dupe = guess(play, "Steven Gerrard");
        assertThat(dupe.get("result").asText()).isEqualTo("duplicate");
        assertThat(dupe.has("guessIndex")).isFalse();
        assertThat(dupe.get("guessesLeft").asInt()).isEqualTo(2);
        assertThat(dupe.get("points").asInt()).isZero();
        assertThat(dupe.get("totalScore").asInt()).isEqualTo(10);

        JsonNode next = guess(play, "Carragher");
        assertThat(next.get("guessIndex").asInt()).isEqualTo(2);
    }

    @Test
    void ambiguousDoesNotBurnGuessOrLeakNames() throws Exception {
        clock.set(SPAIN_DAY);
        String play = newPlay();
        JsonNode r = guess(play, "Sergio");       // Ramos and Busquets
        assertThat(r.get("result").asText()).isEqualTo("ambiguous");
        assertThat(r.get("guessesLeft").asInt()).isEqualTo(3);
        assertThat(r.has("guessIndex")).isFalse();
        assertThat(r.has("name")).isFalse();
        assertThat(r.toString().toLowerCase(Locale.ROOT)).doesNotContain("ramos", "busquets");

        JsonNode next = guess(play, "Sergio Ramos");
        assertThat(next.get("result").asText()).isEqualTo("hit");
        assertThat(next.get("guessIndex").asInt()).isEqualTo(1);
    }

    @Test
    void timeoutBurnsGuessEvenWithCorrectName() throws Exception {
        String play = newPlay();
        clock.advanceSeconds(63);                  // > 60s + 2s grace
        JsonNode r = guess(play, "Gerrard");
        assertThat(r.get("result").asText()).isEqualTo("timeout");
        assertThat(r.get("guessIndex").asInt()).isEqualTo(1);
        assertThat(r.get("points").asInt()).isZero();
        assertThat(r.has("name")).isFalse();

        // timer restarted: an immediate second guess is on time
        JsonNode next = guess(play, "Gerrard");
        assertThat(next.get("result").asText()).isEqualTo("hit");
        assertThat(next.get("guessIndex").asInt()).isEqualTo(2);
    }

    @Test
    void emptyTextIsTheClientsTimeout() throws Exception {
        JsonNode r = guess(newPlay(), "");
        assertThat(r.get("result").asText()).isEqualTo("timeout");
        assertThat(r.get("guessIndex").asInt()).isEqualTo(1);
        assertThat(r.get("guessesLeft").asInt()).isEqualTo(2);
    }

    @Test
    void withinGraceIsNotATimeout() throws Exception {
        String play = newPlay();
        clock.advanceSeconds(61);                  // past 60s but inside the 2s grace
        assertThat(guess(play, "Gerrard").get("result").asText()).isEqualTo("hit");
    }

    @Test
    void revealBlockedBeforeThirdGuess() throws Exception {
        String play = newPlay();
        mvc.perform(get("/api/plays/{id}/reveal", play)).andExpect(status().isConflict());
        guess(play, "Gerrard");
        guess(play, "Henry");
        mvc.perform(get("/api/plays/{id}/reveal", play)).andExpect(status().isConflict());
        guess(play, "Smicer");
        mvc.perform(get("/api/plays/{id}/reveal", play)).andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- extras

    @Test
    void todayNeverLeaksPlayerNames() throws Exception {
        JsonNode today = body(mvc.perform(get("/api/puzzle/today")), status().isOk());
        assertThat(today.get("number").asInt()).isEqualTo(1);
        assertThat(today.get("team").asText()).isEqualTo("Liverpool");
        assertThat(today.get("opponent").asText()).isEqualTo("AC Milan");
        assertThat(today.get("result").asText()).isEqualTo("3-3 aet, won 3-2 on penalties");
        assertThat(today.get("slots")).hasSize(14);

        String raw = today.toString().toLowerCase(Locale.ROOT);
        List<String> names = jdbc.queryForList("""
                SELECT lower(p.short_name) FROM match_player mp JOIN player p ON p.id = mp.player_id
                WHERE mp.match_id = '2005-ucl-final-liverpool'""", String.class);
        assertThat(names).hasSize(14).allSatisfy(n -> assertThat(raw).doesNotContain(n));
        assertThat(raw).doesNotContain("player");
    }

    @Test
    void createPlayIsIdempotentPerDevicePerDay() throws Exception {
        String anon = UUID.randomUUID().toString();
        String first = createPlay(anon).get("playId").asText();
        clock.advanceSeconds(5);
        JsonNode again = createPlay(anon);
        assertThat(again.get("playId").asText()).isEqualTo(first);
        assertThat(again.get("deadline").asText()).isEqualTo("2026-11-11T12:01:00Z");  // timer not reset
    }

    @Test
    void fullGameRevealHasPoolPctAndTotal() throws Exception {
        String play = newPlay();
        int a = guess(play, "Gerrard").get("points").asInt();
        int b = guess(play, "Djimi Traore").get("points").asInt();
        JsonNode last = guess(play, "Nobody");
        assertThat(last.get("finished").asBoolean()).isTrue();
        assertThat(last.has("deadline")).isFalse();

        mvc.perform(post("/api/plays/{id}/guesses", play).contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"Gerrard\"}")).andExpect(status().isConflict());

        JsonNode reveal = body(mvc.perform(get("/api/plays/{id}/reveal", play)), status().isOk());
        // Gerrard = Tap-in 10; Traoré = Liverpool 2005's least-known player -> Cult Hero 100
        assertThat(reveal.get("totalScore").asInt()).isEqualTo(a + b).isEqualTo(10 + 100);
        assertThat(reveal.get("pool")).hasSize(14);
        assertThat(reveal.get("pctSource").asText()).isEqualTo("seed");
        assertThat(reveal.get("picks")).hasSize(3);
        assertThat(reveal.toString()).contains("Vladimír Šmicer");
        long pickedCount = 0;
        for (JsonNode p : reveal.get("pool")) if (p.get("picked").asBoolean()) pickedCount++;
        assertThat(pickedCount).isEqualTo(2);
    }

    @Test
    void resumeReturnsHistoryAndKeepsTimeoutDistinctFromMiss() throws Exception {
        String anon = UUID.randomUUID().toString();
        String play = createPlay(anon).get("playId").asText();
        guess(play, "Smicer");                     // hit (sub)
        guess(play, "Thierry Henry");              // miss

        JsonNode resumed = createPlay(anon);       // simulates a page refresh
        assertThat(resumed.get("playId").asText()).isEqualTo(play);
        assertThat(resumed.get("guessesUsed").asInt()).isEqualTo(2);
        JsonNode h = resumed.get("guesses");
        assertThat(h).hasSize(2);
        assertThat(h.get(0).get("result").asText()).isEqualTo("hit");
        assertThat(h.get(0).get("shortName").asText()).isEqualTo("Šmicer");
        assertThat(h.get(0).get("sub").asBoolean()).isTrue();
        assertThat(h.get(0).get("slot").asInt()).isPositive();
        assertThat(h.get(0).get("points").asInt()).isEqualTo(100);   // Hidden Gem 85 + sub 15
        assertThat(h.get(1).get("result").asText()).isEqualTo("miss");
        assertThat(h.get(1).has("name")).isFalse();
        // only the player's own hit is named; nobody else from the pool leaks
        assertThat(resumed.toString()).doesNotContain("Gerrard", "Carragher");

        clock.advanceSeconds(70);
        assertThat(guess(play, "Gerrard").get("result").asText()).isEqualTo("timeout");
        JsonNode reveal = body(mvc.perform(get("/api/plays/{id}/reveal", play)), status().isOk());
        assertThat(reveal.get("picks").get(2).get("result").asText()).isEqualTo("timeout");
        assertThat(createPlay(anon).get("guesses").get(2).get("result").asText()).isEqualTo("timeout");
    }

    @Test
    void hitCarriesShortNameAndSubFlag() throws Exception {
        JsonNode r = guess(newPlay(), "Cisse");
        assertThat(r.get("shortName").asText()).isEqualTo("Cissé");
        assertThat(r.get("sub").asBoolean()).isTrue();
    }

    @Test
    void dailyResetIsMidnightUsCentral() throws Exception {
        // 2026-11-11 23:59:59 CST (UTC-6) is still puzzle #1 even though UTC is already Nov 12
        clock.set(Instant.parse("2026-11-12T05:59:59Z"));
        assertThat(body(mvc.perform(get("/api/puzzle/today")), status().isOk()).get("number").asInt()).isEqualTo(1);
        // midnight CST flips to #2
        clock.set(Instant.parse("2026-11-12T06:00:00Z"));
        assertThat(body(mvc.perform(get("/api/puzzle/today")), status().isOk()).get("number").asInt()).isEqualTo(2);
    }

    @Test
    void promotedPuzzlePlaysWithNewAliases() throws Exception {
        clock.set(Instant.parse("2026-11-13T12:00:00Z"));            // puzzle #3, Argentina 2022 (V6 reschedule)
        JsonNode today = body(mvc.perform(get("/api/puzzle/today")), status().isOk());
        assertThat(today.get("number").asInt()).isEqualTo(3);
        assertThat(today.get("team").asText()).isEqualTo("Argentina");

        String play = newPlay();
        JsonNode amb = guess(play, "Martinez");                         // Emiliano or Lautaro
        assertThat(amb.get("result").asText()).isEqualTo("ambiguous");
        JsonNode dibu = guess(play, "Dibu");
        assertThat(dibu.get("result").asText()).isEqualTo("hit");
        assertThat(dibu.get("name").asText()).isEqualTo("Emiliano Martínez");
        JsonNode lautaro = guess(play, "Lautaro");
        assertThat(lautaro.get("name").asText()).isEqualTo("Lautaro Martínez");
        assertThat(lautaro.get("sub").asBoolean()).isTrue();
        assertThat(guess(play, "messi").get("name").asText()).isEqualTo("Lionel Messi");
    }

    // ---------------------------------------------------------------- "Did you mean" + Start screen

    /** The top "Did you mean" option, or null on 204. */
    private JsonNode suggest(String q) throws Exception {
        JsonNode all = suggestAll(q, null);
        return all == null ? null : all.get(0);
    }

    private JsonNode suggestAll(String q, String playId) throws Exception {
        var req = get("/api/players/suggest").param("q", q);
        if (playId != null) req = req.param("playId", playId);
        var res = mvc.perform(req).andReturn().getResponse();
        return res.getStatus() == 204 ? null : json.readTree(res.getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static List<String> names(JsonNode options) {
        List<String> out = new java.util.ArrayList<>();
        options.forEach(o -> out.add(o.get("name").asText()));
        return out;
    }

    @Test
    void lineupPlayersComeFirstOnAnEqualMatch() throws Exception {
        // "Navas": Keylor (more famous, not in a puzzle that day) vs Jesús (Spain 2010 sub, puzzle #4)
        assertThat(names(suggestAll("navas", null)).get(0)).as("day 1 (Liverpool 2005): fame decides").isEqualTo("Keylor Navas");
        String day1Play = newPlay();
        clock.set(SPAIN_DAY);
        JsonNode spain = suggestAll("navas", null);
        assertThat(names(spain)).as("Spain 2010 day: the line-up's Navas first").startsWith("Jesús Navas")
                .contains("Keylor Navas");
        assertThat(names(suggestAll("navas", day1Play)).get(0)).as("playId picks the line-up").isEqualTo("Keylor Navas");
        // a weak typo match from the line-up doesn't beat a real name match
        assertThat(names(suggestAll("messi", null)).get(0)).isEqualTo("Lionel Messi");
    }

    @Test
    void upToThreeOptions() throws Exception {
        JsonNode john = suggestAll("John", null);
        assertThat(john.size()).isEqualTo(3);
        // day 1 = Liverpool 2005: the line-up's John first, then the best-known John (not the shortest name)
        assertThat(names(john).subList(0, 2)).containsExactly("John Arne Riise", "John Terry");
        assertThat(names(john)).doesNotHaveDuplicates();
        JsonNode mikel = suggestAll("john obi mikel", null);
        assertThat(mikel.get(0).get("name").asText()).isEqualTo("John Obi Mikel");
        assertThat(mikel.get(0).get("exact").asBoolean()).isTrue();
        for (int i = 1; i < mikel.size(); i++) assertThat(mikel.get(i).get("exact").asBoolean()).isFalse();
    }

    @Test
    void suggestionIsOneGlobalPlayerAndOnlyExactForFullNames() throws Exception {
        JsonNode john = suggest("John");
        assertThat(john.get("name").asText()).as("a well-known John from anywhere").startsWith("Joh");
        assertThat(john.get("exact").asBoolean()).isFalse();

        JsonNode mikel = suggest("john obi mikel");
        assertThat(mikel.get("name").asText()).isEqualTo("John Obi Mikel");
        assertThat(mikel.get("exact").asBoolean()).isTrue();

        assertThat(suggest("XAVI").get("exact").asBoolean()).as("mononym = full name").isTrue();
        JsonNode gerrard = suggest("Gerrard");
        assertThat(gerrard.get("name").asText()).isEqualTo("Steven Gerrard");
        assertThat(gerrard.get("exact").asBoolean()).as("surname alone is not the full name").isFalse();
        assertThat(suggest("smicer").get("name").asText()).isEqualTo("Vladimír Šmicer");
        assertThat(suggest("Steven Gerard").get("name").asText()).as("typo").isEqualTo("Steven Gerrard");

        assertThat(suggest("j")).as("too short").isNull();
        assertThat(suggest("qqqqzzzz")).as("no match").isNull();
    }

    @Test
    void suggestionsCoverFamousPlayersOutsideThePuzzles() throws Exception {
        assertThat(suggest("Salah").get("name").asText()).isEqualTo("Mohamed Salah");
        assertThat(suggest("ronaldinho").get("exact").asBoolean()).isTrue();
        assertThat(suggest("Messi").get("name").asText()).isEqualTo("Lionel Messi");
        assertThat(suggest("Xavi Hernandez").get("name").asText()).as("merged into the puzzle's Xavi").isEqualTo("Xavi");
        JsonNode orban = suggest("Viktor Orban");
        assertThat(orban == null ? "" : orban.get("name").asText()).as("non-footballers filtered out")
                .isNotEqualTo("Viktor Orbán");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM (SELECT lower(display_name) FROM player GROUP BY 1 HAVING count(*) > 1) d",
                Integer.class)).as("no duplicate player names").isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM player WHERE seed_rarity IS NULL", Integer.class))
                .as("extra players loaded").isGreaterThan(4000);
    }

    @Test
    void pickingADuplicateRowOfALineupPlayerStillCounts() throws Exception {
        // A stray second row for Gerrard (named like one of his aliases) must not turn a right answer into a miss.
        Long id = jdbc.queryForObject(
                "INSERT INTO player (display_name, short_name) VALUES ('Stevie G', 'Stevie G') RETURNING id", Long.class);
        try {
            JsonNode r = guessId(newPlay(), id);
            assertThat(r.get("result").asText()).isEqualTo("hit");
            assertThat(r.get("name").asText()).isEqualTo("Steven Gerrard");
        } finally {
            jdbc.update("DELETE FROM player WHERE id = ?", id);   // the hit was recorded against Gerrard's real row
        }
    }

    @Test
    void guessingAPickedPlayerIsHitMissOrDuplicateNeverAmbiguous() throws Exception {
        long gerrard = suggest("steven gerrard").get("id").asLong();
        long terry = suggest("john terry").get("id").asLong();
        String play = newPlay();

        JsonNode hit = guessId(play, gerrard);
        assertThat(hit.get("result").asText()).isEqualTo("hit");
        assertThat(hit.get("name").asText()).isEqualTo("Steven Gerrard");
        assertThat(guessId(play, gerrard).get("result").asText()).isEqualTo("duplicate");
        JsonNode miss = guessId(play, terry);                          // in the DB, not in Liverpool 2005
        assertThat(miss.get("result").asText()).isEqualTo("miss");
        assertThat(miss.get("guessIndex").asInt()).isEqualTo(2);

        mvc.perform(post("/api/plays/{id}/guesses", play).contentType(MediaType.APPLICATION_JSON)
                .content("{\"playerId\":999999}")).andExpect(status().isNotFound());
    }

    @Test
    void todayStatusNeverStartsTheClock() throws Exception {
        String anon = UUID.randomUUID().toString();
        JsonNode before = body(mvc.perform(get("/api/plays/today").param("anonId", anon)), status().isOk());
        assertThat(before.get("puzzleNumber").asInt()).isEqualTo(1);
        assertThat(before.get("play").isNull()).as("no play until Start").isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM play WHERE anon_id = ?::uuid", Integer.class, anon)).isZero();

        clock.advanceSeconds(120);                                      // sat on the start screen for 2 minutes
        String play = createPlay(anon).get("playId").asText();          // presses Start
        assertThat(guess(play, "Gerrard").get("result").asText()).as("full minute from Start").isEqualTo("hit");

        JsonNode after = body(mvc.perform(get("/api/plays/today").param("anonId", anon)), status().isOk());
        assertThat(after.get("play").get("playId").asText()).isEqualTo(play);
        assertThat(after.get("play").get("guessesUsed").asInt()).isEqualTo(1);
    }

    @Autowired com.teamsheet.game.ScoringService scoring;
    @Autowired com.teamsheet.game.PuzzleService puzzleService;

    @Test
    void everyScheduledPuzzleHasAtLeastOnePlayerInEveryTier() {
        Integer max = jdbc.queryForObject("SELECT max(number) FROM puzzle", Integer.class);
        for (int n = 1; n <= max; n++) {
            var rarity = scoring.rarityFor(n);
            var pool = puzzleService.orderedPool(puzzleService.byNumber(n));
            java.util.Map<com.teamsheet.game.Tier, Long> counts = pool.stream().collect(java.util.stream.Collectors.groupingBy(
                    mp -> com.teamsheet.game.Tier.forPct(rarity.of(mp).pct()), java.util.stream.Collectors.counting()));
            assertThat(counts.keySet()).as("puzzle #" + n + " " + counts).containsExactlyInAnyOrder(com.teamsheet.game.Tier.values());
        }
    }

    @Test
    void unknownPlayIs404() throws Exception {
        mvc.perform(post("/api/plays/{id}/guesses", UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"x\"}")).andExpect(status().isNotFound());
    }

    // ---------------------------------------------------------------- helpers

    @Test
    void revealCarriesThisDevicesStatsAcrossDays() throws Exception {
        String anon = UUID.randomUUID().toString();
        String day1 = createPlay(anon).get("playId").asText();               // #1 Liverpool 2005
        guess(day1, "Gerrard");
        guess(day1, "Nobody");
        guess(day1, "Nobody");
        JsonNode s1 = body(mvc.perform(get("/api/plays/{id}/reveal", day1)), status().isOk()).get("stats");
        assertThat(s1.get("played").asInt()).isEqualTo(1);
        assertThat(s1.get("currentStreak").asInt()).isEqualTo(1);
        assertThat(s1.get("bestScore").asInt()).isEqualTo(10);

        clock.advanceSeconds(86_400);                                         // next day: #2 Chelsea 2012
        String day2 = createPlay(anon).get("playId").asText();
        guess(day2, "Didier Drogba");
        guess(day2, "Nobody");
        guess(day2, "Nobody");
        JsonNode s2 = body(mvc.perform(get("/api/plays/{id}/reveal", day2)), status().isOk()).get("stats");
        assertThat(s2.get("played").asInt()).isEqualTo(2);
        assertThat(s2.get("currentStreak").asInt()).isEqualTo(2);
        assertThat(s2.get("maxStreak").asInt()).isEqualTo(2);
        assertThat(s2.get("bestScore").asInt()).isGreaterThanOrEqualTo(10);

        // the earlier reveal now shows the updated history too
        assertThat(body(mvc.perform(get("/api/plays/{id}/reveal", day1)), status().isOk())
                .get("stats").get("played").asInt()).isEqualTo(2);
    }

    @Test
    void allTimeXiServesNoDateOpponentOrSubsAndPlaysNormally() throws Exception {
        clock.set(Instant.parse("2026-12-22T18:00:00Z"));                // #42 = Inter's all-time XI
        JsonNode p = body(mvc.perform(get("/api/puzzle/today")), status().isOk());
        assertThat(p.get("kind").asText()).isEqualTo("all_time");
        assertThat(p.get("team").asText()).isEqualTo("Inter");
        assertThat(p.get("basis").asText()).startsWith("Most appearances");
        assertThat(p.get("opponent").isNull() && p.get("result").isNull() && p.get("date").isNull()).isTrue();
        assertThat(p.get("slots")).hasSize(11);
        for (JsonNode slot : p.get("slots")) assertThat(slot.get("role").asText()).isEqualTo("starter");

        String play = newPlay();
        JsonNode hit = guess(play, "Javier Zanetti");
        assertThat(hit.get("result").asText()).isEqualTo("hit");
        assertThat(hit.get("sub").asBoolean()).isFalse();
        guess(play, "Nobody");
        guess(play, "Nobody");
        JsonNode reveal = body(mvc.perform(get("/api/plays/{id}/reveal", play)), status().isOk());
        assertThat(reveal.get("kind").asText()).isEqualTo("all_time");
        assertThat(reveal.get("pool")).hasSize(11);
    }

    // ---------------------------------------------------------------- rate limits (per IP)

    @Test
    void guessesAreRateLimitedPerIp() throws Exception {
        String play = newPlay();
        for (int i = 0; i < 30; i++)                       // limit 30/min; after 3 guesses these are 409s, still counted
            mvc.perform(post("/api/plays/{id}/guesses", play).header("Fly-Client-IP", "203.0.113.5")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"Nobody\"}"));
        mvc.perform(post("/api/plays/{id}/guesses", play).header("Fly-Client-IP", "203.0.113.5")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"Nobody\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().exists("Retry-After"));
        // another IP is unaffected; a minute later the window resets
        String other = newPlay();
        mvc.perform(post("/api/plays/{id}/guesses", other).header("Fly-Client-IP", "198.51.100.9")
                .contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"Gerrard\"}")).andExpect(status().isOk());
        clock.advanceSeconds(60);
        mvc.perform(post("/api/plays/{id}/guesses", other).header("Fly-Client-IP", "203.0.113.5")
                .contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"Carragher\"}")).andExpect(status().isOk());
    }

    @Test
    void newPlaysPerIpAreCappedPerDayButResumingIsNot() throws Exception {
        String first = UUID.randomUUID().toString();
        for (int i = 0; i < 20; i++)
            createPlayFrom(i == 0 ? first : UUID.randomUUID().toString(), "203.0.113.6").andExpect(status().isOk());
        createPlayFrom(UUID.randomUUID().toString(), "203.0.113.6").andExpect(status().isTooManyRequests());
        createPlayFrom(first, "203.0.113.6").andExpect(status().isOk());                     // resume still works
        createPlayFrom(UUID.randomUUID().toString(), "198.51.100.10").andExpect(status().isOk()); // other network
        clock.advanceSeconds(86_400);                                                        // next puzzle: new quota
        createPlayFrom(UUID.randomUUID().toString(), "203.0.113.6").andExpect(status().isOk());
    }

    @Test
    void suggestIsRateLimitedPerIp() throws Exception {
        for (int i = 0; i < 60; i++)
            mvc.perform(get("/api/players/suggest").param("q", "gerr").header("Fly-Client-IP", "203.0.113.7"))
                    .andExpect(status().isOk());
        mvc.perform(get("/api/players/suggest").param("q", "gerr").header("Fly-Client-IP", "203.0.113.7"))
                .andExpect(status().isTooManyRequests());
    }

    private org.springframework.test.web.servlet.ResultActions createPlayFrom(String anonId, String ip) throws Exception {
        return mvc.perform(post("/api/plays").header("Fly-Client-IP", ip).contentType(MediaType.APPLICATION_JSON)
                .content("{\"anonId\":\"" + anonId + "\"}"));
    }

    private String newPlay() throws Exception {
        return createPlay(UUID.randomUUID().toString()).get("playId").asText();
    }

    private JsonNode createPlay(String anonId) throws Exception {
        return body(mvc.perform(post("/api/plays").contentType(MediaType.APPLICATION_JSON)
                .content("{\"anonId\":\"" + anonId + "\"}")), status().isOk());
    }

    private JsonNode guess(String playId, String text) throws Exception {
        return body(mvc.perform(post("/api/plays/{id}/guesses", playId).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(java.util.Map.of("text", text)))), status().isOk());
    }

    private JsonNode guessId(String playId, long playerId) throws Exception {
        return body(mvc.perform(post("/api/plays/{id}/guesses", playId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"playerId\":" + playerId + "}")), status().isOk());
    }

    private JsonNode body(org.springframework.test.web.servlet.ResultActions actions, ResultMatcher expected) throws Exception {
        String s = actions.andExpect(expected).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        return json.readTree(s);
    }
}
