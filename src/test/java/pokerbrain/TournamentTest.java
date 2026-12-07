package pokerbrain;

import org.junit.jupiter.api.Test;
import pokerbrain.engine.PokerGame;
import pokerbrain.engine.Tournament;
import pokerbrain.lab.Agent;
import pokerbrain.lab.Agents;
import pokerbrain.lab.HandRunner;
import pokerbrain.model.game.Player;
import pokerbrain.simulator.LookupTableGenerator;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

public class TournamentTest {

    @Test
    void blindScheduleRises() {
        Tournament t = new Tournament(6, 20, 10);
        assertEquals(1, t.level(1));
        assertEquals(1, t.level(10));
        assertEquals(2, t.level(11));
        assertEquals(20, t.bigBlind(1));
        assertEquals(10, t.smallBlind(1));
        assertEquals(30, t.bigBlind(11));
        assertEquals(40, t.bigBlind(21));
        assertEquals(10, t.handsLeftInLevel(1));
        assertEquals(1, t.handsLeftInLevel(10));
        int previous = 0;
        for (int h = 1; h < 1000; h++) {
            assertTrue(t.bigBlind(h) >= previous);
            assertEquals(0, t.bigBlind(h) % 2);
            previous = t.bigBlind(h);
        }
        assertArrayEquals(new double[] {0.65, 0.35}, t.payouts(), 1e-12);
        assertEquals(0.0, t.prize(3));
    }

    @Test
    void sitAndGoPlaysToTheEndWithConsistentPlaces() {
        int[] table = LookupTableGenerator.generate();
        String[] kinds = {"tag", "fish", "lag", "tag", "fish", "lag"};
        List<Player> players = new ArrayList<>();
        Map<Player, Agent> agents = new HashMap<>();
        for (int i = 0; i < kinds.length; i++) {
            Player p = new Player("p" + i, kinds[i] + " " + i, 1000);
            players.add(p);
            agents.put(p, Agents.byName(kinds[i], table, 100).apply(p.getId(), 1000L + i));
        }
        Tournament t = new Tournament(players.size(), 20, 5);
        PokerGame game = new PokerGame(players, t.smallBlind(1), t.bigBlind(1));
        Map<Player, Integer> illegal = new HashMap<>();

        int hand = 0;
        while (!t.isOver()) {
            hand++;
            assertTrue(hand < 2000, "le tournoi doit finir");
            game.setBlinds(t.smallBlind(hand), t.bigBlind(hand));
            game.startNewHand();
            assertEquals(t.bigBlind(hand), game.getBigBlind());
            Map<Player, Integer> start = new HashMap<>(game.getStartingStacks());
            HandRunner.finishHand(game, agents, illegal);
            t.recordHand(start);
            assertEquals(6000, players.stream().mapToInt(Player::getStack).sum(), "jetons conservés");
            double[] eq = t.icmEquities(players);
            assertEquals(1.0, Arrays.stream(eq).sum(), 1e-9, "le prize pool est entièrement réparti");
        }
        assertTrue(illegal.values().stream().allMatch(v -> v == 0), illegal.toString());

        Set<Integer> places = new HashSet<>();
        for (Player p : players) places.add(t.place(p));
        assertEquals(Set.of(1, 2, 3, 4, 5, 6), places);
        Player winner = players.stream().filter(p -> t.place(p) == 1).findFirst().orElseThrow();
        assertEquals(6000, winner.getStack());
        assertEquals(0.65, t.icmEquities(players)[players.indexOf(winner)], 1e-12);
    }
}
