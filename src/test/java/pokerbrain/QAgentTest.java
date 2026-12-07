package pokerbrain;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import pokerbrain.engine.PokerGame;
import pokerbrain.lab.*;
import pokerbrain.learn.*;
import pokerbrain.model.core.Deck;
import pokerbrain.model.game.Player;
import pokerbrain.simulator.LookupTableGenerator;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

public class QAgentTest {

    private static int[] table;

    @BeforeAll
    static void setup() {
        table = LookupTableGenerator.generate();
    }

    // Réseau au hasard + exploration forte : toutes les actions discrètes sont essayées,
    // aucune ne doit être refusée par le moteur.
    @Test
    void randomPolicyOnlyPlaysLegalActions() {
        Mlp net = new Mlp(1, Features.SIZE, 16, DiscreteAction.COUNT);
        Arena.AgentFactory q = (id, s) -> new QAgent(id, net, table, s, 0.5, null, "Q");
        List<Arena.SeatResult> r = new Arena(List.of(q, Agents.byName("tag", table, 200),
            Agents.byName("lag", table, 200)), 5, 10, 100).duplicate(false).run(3000, 2, 2);
        assertEquals(0, r.stream().mapToLong(Arena.SeatResult::illegalActions).sum(), r.toString());
    }

    @Test
    void samplesCarryTheHandResult() {
        Mlp net = new Mlp(1, Features.SIZE, 16, DiscreteAction.COUNT);
        List<QAgent.Sample> samples = new ArrayList<>();
        Player me = new Player("me", "Q", 1000), v = new Player("v", "V", 1000);
        Map<Player, Agent> agents = new HashMap<>();
        agents.put(me, new QAgent("me", net, table, 3, 0.3, samples::add, "Q"));
        agents.put(v, Agents.byName("fish", table, 200).apply("v", 4L));
        PokerGame game = new PokerGame(List.of(me, v), 5, 10, new Deck(5));
        for (int h = 0; h < 200; h++) {
            me.setStack(1000); v.setStack(1000);
            int before = samples.size();
            game.startNewHand();
            HandRunner.finishHand(game, agents, null);
            double expected = Math.max(-10, Math.min(10, (me.getStack() - 1000) / 10.0 / QAgent.RETURN_SCALE));
            for (int i = before; i < samples.size(); i++) {
                assertEquals(expected, samples.get(i).target(), 1e-9);
                for (double f : samples.get(i).features()) assertTrue(Double.isFinite(f) && f >= 0 && f <= 2);
            }
        }
        assertFalse(samples.isEmpty());
    }

    // Le réseau livré avec l'application se charge, joue légalement et bat la calling station
    @Test
    void bundledNetworkPlaysLegallyAndBeatsTheFish() {
        Mlp net = QAgent.bundledNetwork();
        assertEquals(DiscreteAction.COUNT, net.predict(new double[Features.SIZE]).length);
        List<Arena.SeatResult> r = new Arena(List.of(Agents.byName("qbot", table, 200),
            Agents.byName("fish", table, 200)), 5, 10, 100).run(4000, 11, 4);
        assertEquals(0, r.get(0).illegalActions());
        assertTrue(r.get(0).bbPer100() - r.get(0).ci95() > 0, r.toString());
    }

    @Test
    void maniacOnlyPlaysLegalActions() {
        List<Arena.SeatResult> r = new Arena(List.of(Agents.byName("maniac", table, 200),
            Agents.byName("tag", table, 200), Agents.byName("fish", table, 200)), 5, 10, 100)
            .duplicate(false).run(2000, 12, 2);
        assertEquals(0, r.stream().mapToLong(Arena.SeatResult::illegalActions).sum(), r.toString());
    }
}
