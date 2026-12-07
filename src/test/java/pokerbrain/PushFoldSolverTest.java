package pokerbrain;

import org.junit.jupiter.api.Test;
import pokerbrain.lab.Agents;
import pokerbrain.lab.Arena;
import pokerbrain.simulator.LookupTableGenerator;
import pokerbrain.solver.HandClass;
import pokerbrain.solver.PreflopEquity;
import pokerbrain.solver.PushFoldSolver;
import pokerbrain.solver.PushFoldQuiz;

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

    // Les espérances par main sont cohérentes avec l'équilibre : on pousse (paie) ce qui rapporte plus
    // que se coucher, et la moyenne pondérée redonne la valeur du jeu pour la SB.
    @Test
    void actionValuesAgreeWithTheEquilibrium() {
        PushFoldSolver solver = new PushFoldSolver();
        PushFoldSolver.Strategy s = solver.solve(10, 3000);
        double value = 0;
        for (int h = 0; h < HandClass.COUNT; h++) {
            double[] sb = solver.actionValues(s, true, h);
            double[] bb = solver.actionValues(s, false, h);
            if (s.push()[h] > 0.99) assertTrue(sb[0] >= sb[1] - 1e-3, HandClass.label(h));
            if (s.push()[h] < 0.01) assertTrue(sb[0] <= sb[1] + 1e-3, HandClass.label(h));
            if (s.call()[h] > 0.99) assertTrue(bb[0] >= bb[1] - 1e-3, HandClass.label(h));
            if (s.call()[h] < 0.01) assertTrue(bb[0] <= bb[1] + 1e-3, HandClass.label(h));
            double p = HandClass.combos(h).length / 1326.0;
            value += p * (s.push()[h] * sb[0] + (1 - s.push()[h]) * sb[1]);
        }
        assertEquals(s.sbValue(), value, 1e-3);
    }

    @Test
    void quizScoresTheBestAnswerAsZeroLoss() {
        PushFoldQuiz quiz = new PushFoldQuiz(new PushFoldSolver(), 4, 5, 15);
        for (int k = 0; k < 40; k++) {
            PushFoldQuiz.Question q = quiz.next();
            PushFoldQuiz.Answer push = quiz.answer(q, true), fold = quiz.answer(q, false);
            assertEquals(0, Math.min(push.loss(), fold.loss()), 1e-12);
            assertEquals(Math.abs(push.evAct() - push.evFold()), Math.max(push.loss(), fold.loss()), 1e-12);
            assertTrue(q.stackBB() >= 5 && q.stackBB() <= 15);
        }
        assertEquals(80, quiz.answered());
    }
}
