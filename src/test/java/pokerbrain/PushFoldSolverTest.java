package pokerbrain;

import org.junit.jupiter.api.Test;
import pokerbrain.lab.Agents;
import pokerbrain.lab.Arena;
import pokerbrain.simulator.LookupTableGenerator;
import pokerbrain.solver.HandClass;
import pokerbrain.solver.PreflopEquity;
import pokerbrain.solver.PushFoldSolver;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class PushFoldSolverTest {

    @Test
    void handClassesCoverAllCombos() {
        int total = 0;
        for (int i = 0; i < HandClass.COUNT; i++) {
            int n = HandClass.combos(i).length;
            assertEquals(HandClass.isPair(i) ? 6 : HandClass.isSuited(i) ? 4 : 12, n, HandClass.label(i));
            assertEquals(i, HandClass.fromLabel(HandClass.label(i)));
            total += n;
        }
        assertEquals(1326, total);
        assertEquals("AKs", HandClass.label(1));
        assertEquals("AKo", HandClass.label(13));
    }

    @Test
    void equityTableIsConsistent() {
        PreflopEquity pe = PreflopEquity.load();
        for (int i = 0; i < HandClass.COUNT; i++) {
            for (int j = 0; j < HandClass.COUNT; j++) {
                assertEquals(1.0, pe.equity(i, j) + pe.equity(j, i), 1e-3);
                assertEquals(pe.weight(i, j), pe.weight(j, i));
            }
        }
        int aa = HandClass.fromLabel("AA"), aks = HandClass.fromLabel("AKs");
        assertEquals(6, pe.weight(aa, aa));
        assertEquals(0.877, pe.equity(aa, aks), 0.006);   // valeur de référence : 87,7 %
        assertEquals(0.5, pe.equity(aa, aa), 1e-9);
    }

    @Test
    void solverReachesEquilibrium() {
        PushFoldSolver solver = new PushFoldSolver();
        PushFoldSolver.Strategy s = solver.solve(10, 2000);
        // Exploitabilité < 0,1 mBB par main
        assertTrue(s.exploitability() < 1e-4, "exploitabilité " + s.exploitability());
        // Fréquences publiées pour l'équilibre push/fold à 10 BB : environ 58 % / 37 %
        assertEquals(0.58, s.pushFrequency(), 0.02);
        assertEquals(0.37, s.callFrequency(), 0.02);
        assertEquals(1.0, s.push("AA"), 1e-6);
        assertEquals(1.0, s.call("AA"), 1e-6);
        assertEquals(0.0, s.push("72o"), 1e-6);
    }

    @Test
    void shorterStacksPushWider() {
        PushFoldSolver solver = new PushFoldSolver();
        double previous = 1.0;
        for (double stack : new double[]{2, 5, 10, 15, 20}) {
            double f = solver.solve(stack, 1000).pushFrequency();
            assertTrue(f <= previous + 1e-6, stack + " BB : " + f);
            previous = f;
        }
        assertTrue(solver.solve(1.5, 1000).pushFrequency() > 0.95);
    }

    @Test
    void nashAgentPlaysOnlyLegalActionsAndBeatsTag() {
        int[] table = LookupTableGenerator.generate();
        List<Arena.SeatResult> r = new Arena(List.of(
            Agents.byName("pushfold", table, 300), Agents.byName("tag", table, 300)), 5, 10, 10)
            .run(30_000, 3, 4);
        assertEquals(0, r.get(0).illegalActions() + r.get(1).illegalActions());
        assertTrue(r.get(0).bbPer100() - r.get(0).ci95() > 0, r.toString());
    }
}
