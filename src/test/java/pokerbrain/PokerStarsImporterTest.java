package pokerbrain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pokerbrain.analyser.statistics.PlayerStatisticsCalculator;
import pokerbrain.model.game.ActionType;
import pokerbrain.model.game.Position;
import pokerbrain.model.history.Hand;
import pokerbrain.model.history.HandReplay;
import pokerbrain.model.history.PlayerState;
import pokerbrain.parser.HistoryManager;
import pokerbrain.parser.PokerStarsImporter;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PokerStarsImporterTest {

    private static PokerStarsImporter.Result sample() throws Exception {
        try (InputStream in = PokerStarsImporterTest.class.getResourceAsStream("/pokerbrain/pokerstars_sample.txt")) {
            return PokerStarsImporter.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static PlayerState state(Hand h, String name) {
        return h.getInitialStates().stream().filter(p -> p.getName().equals(name)).findFirst().orElseThrow();
    }

    @Test
    void cashHandInCents() throws Exception {
        PokerStarsImporter.Result r = sample();
        assertEquals(2, r.hands().size(), r.errors().toString());
        assertEquals(2, r.skipped(), "blinde morte et main observée");

        Hand h = r.hands().get(0);
        assertEquals("ps-250000000001", h.getHandId());
        assertEquals("hero", h.getHeroId());
        assertEquals(5, h.getSmallBlind());
        assertEquals(10, h.getBigBlind());
        assertEquals(Instant.parse("2026-03-15T01:15:30Z"), h.getDate());
        assertEquals(Position.BB, state(h, "Hero Name").getPosition());
        assertEquals(Position.HJ, state(h, "Eve").getPosition());
        assertEquals(Position.BTN, state(h, "Alice").getPosition());
        assertEquals(1050, state(h, "Bob").getStack());
        assertEquals("[Ah, Kd]", state(h, "Hero Name").getHoleCards().toString());

        HandReplay replay = new HandReplay(h);
        assertEquals(68, replay.netResult("hero"));
        assertEquals(-70, replay.netResult(state(h, "Eve").getId()));
        assertEquals(3, h.getBoard().size());
        // Relance « to $1.20 » après un check : 120 centimes ajoutés
        assertEquals(120, h.getActions().stream().filter(a -> a.getType() == ActionType.RAISE
            && a.getPlayer().getId().equals("hero")).findFirst().orElseThrow().getAmount());
    }

    @Test
    void tournamentHandWithAntesAndShowdown() throws Exception {
        Hand h = sample().hands().get(1);
        assertEquals(25, h.getSmallBlind());
        assertEquals(Position.BTN, state(h, "Hero Name").getPosition());
        assertEquals(Position.BB, state(h, "Villain").getPosition());
        assertEquals("[Ac, Jd]", state(h, "Villain").getHoleCards().toString(), "cartes montrées au showdown");
        HandReplay replay = new HandReplay(h);
        assertEquals(1495, replay.netResult("hero"));
        assertTrue(replay.wentToShowdown());
        assertEquals(5, h.getBoard().size());
    }

    @Test
    void importedHandsGoThroughHistoryAndStatistics(@TempDir Path dir) throws Exception {
        List<Hand> hands = sample().hands();
        HistoryManager history = new HistoryManager(dir);
        hands.forEach(history::saveHand);
        List<Hand> loaded = history.loadAllHands();
        assertEquals(2, loaded.size());
        for (Hand h : loaded) {
            Hand original = hands.stream().filter(o -> o.getHandId().equals(h.getHandId())).findFirst().orElseThrow();
            assertEquals(new HandReplay(original).netResult("hero"), new HandReplay(h).netResult("hero"));
        }
        var stats = PlayerStatisticsCalculator.calculate(loaded, "hero", 10);
        assertEquals(2, stats.getHandsPlayed());
        assertEquals(100.0, stats.getVPIP(), 1e-9);
    }
}
