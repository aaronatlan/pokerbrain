package pokerbrain;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import pokerbrain.lab.Agents;
import pokerbrain.lab.Arena;
import pokerbrain.simulator.LookupTableGenerator;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class ArenaTest {

    private static int[] table;

    @BeforeAll
    static void setup() {
        table = LookupTableGenerator.generate();
    }

    private static List<Arena.AgentFactory> seats(String... kinds) {
        return java.util.Arrays.stream(kinds).map(k -> Agents.byName(k, table, 300)).toList();
    }

    @Test
    void zeroSumAndNoIllegalAction() {
        for (boolean dup : new boolean[]{true, false}) {
            List<Arena.SeatResult> r = new Arena(seats("tag", "fish", "lag", "tag"), 5, 10, 100)
                .duplicate(dup).run(2000, 11, 2);
            double sum = r.stream().mapToDouble(Arena.SeatResult::bbPer100).sum();
            assertEquals(0.0, sum, 1e-6, "les jetons gagnés par les uns sont perdus par les autres");
            assertTrue(r.stream().allMatch(s -> s.illegalActions() == 0), r.toString());
            assertTrue(r.stream().allMatch(s -> s.ci95() > 0));
        }
    }

    @Test
    void duplicateCancelsLuckBetweenIdenticalAgents() {
        // Deux copies du même agent en heads-up duplicate : chaque donne est jouée des deux côtés
        List<Arena.SeatResult> r = new Arena(seats("tag", "tag"), 5, 10, 100).run(4000, 5, 2);
        assertEquals(0.0, r.get(0).bbPer100(), 3 * r.get(0).ci95() + 1e-9);
    }

    @Test
    void unknownAgentIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> Agents.byName("gto", table, 100));
    }
}
