package pokerbrain;

import org.junit.jupiter.api.Test;
import pokerbrain.solver.Icm;
import pokerbrain.solver.PushFoldSolver;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class IcmTest {

    @Test
    void equitiesSumToPrizePoolAndRespectSymmetry() {
        double[] eq = Icm.equities(new double[] {1000, 1000, 1000}, new double[] {50, 30, 20});
        for (double e : eq) assertEquals(100 / 3.0, e, 1e-9);

        eq = Icm.equities(new double[] {4000, 2500, 0, 1500, 2000}, new double[] {0.5, 0.3, 0.2});
        assertEquals(1.0, eq[0] + eq[1] + eq[2] + eq[3] + eq[4], 1e-12);
        assertEquals(0.0, eq[2], 0.0);
        assertTrue(eq[0] > eq[1] && eq[1] > eq[4] && eq[4] > eq[3]);
    }

    @Test
    void headsUpWinnerTakeAllIsProportionalToChips() {
        double[] eq = Icm.equities(new double[] {300, 700}, new double[] {1});
        assertEquals(0.3, eq[0], 1e-12);
        assertEquals(0.7, eq[1], 1e-12);
    }

    @Test
    void matchesBruteForceOverFinishingOrders() {
        double[] stacks = {5000, 3000, 2000, 1200};
        double[] payouts = {0.5, 0.3, 0.2};
        double[] expected = new double[stacks.length];
        for (List<Integer> order : permutations(stacks.length)) {
            double p = 1, left = 0;
            for (double s : stacks) left += s;
            for (int i : order) { p *= stacks[i] / left; left -= stacks[i]; }
            for (int place = 0; place < payouts.length; place++) expected[order.get(place)] += p * payouts[place];
        }
        double[] eq = Icm.equities(stacks, payouts);
        for (int i = 0; i < stacks.length; i++) assertEquals(expected[i], eq[i], 1e-12);
        // Le plus gros tapis vaut moins que sa part de jetons, le plus petit vaut plus
        assertTrue(eq[0] < 5000 / 11200.0);
        assertTrue(eq[3] > 1200 / 11200.0);
    }

    @Test
    void winnerTakeAllHeadsUpGivesTheChipEvEquilibrium() {
        // En tête-à-tête « le gagnant prend tout », l'ICM est affine en jetons : même équilibre
        PushFoldSolver solver = new PushFoldSolver();
        PushFoldSolver.Strategy chips = solver.solve(10, 2000);
        PushFoldSolver.Strategy icm = solver.solve(
            PushFoldSolver.Payoffs.icm(new double[] {10, 10}, 0, 1, new double[] {1}), 10, 2000);
        assertEquals(chips.pushFrequency(), icm.pushFrequency(), 0.005);
        assertEquals(chips.callFrequency(), icm.callFrequency(), 0.005);
    }

    @Test
    void bubbleMakesCallingMuchTighter() {
        // Trois joueurs à 10 BB, deux places payées : la bulle
        PushFoldSolver solver = new PushFoldSolver();
        PushFoldSolver.Strategy chips = solver.solve(10, 2000);
        PushFoldSolver.Strategy bubble = solver.solve(
            PushFoldSolver.Payoffs.icm(new double[] {10, 10, 10}, 0, 1, new double[] {65, 35}), 10, 3000);
        assertTrue(bubble.exploitability() < 1e-3, "écart à l'équilibre " + bubble.exploitability() + " %");
        assertTrue(bubble.callFrequency() < chips.callFrequency() - 0.10,
            bubble.callFrequency() + " vs " + chips.callFrequency());
        // La BB ne peut plus payer large, donc la SB pousse plus large qu'en jetons
        assertTrue(bubble.pushFrequency() > chips.pushFrequency() + 0.10);
        assertEquals(1.0, bubble.call("AA"), 1e-6);
        assertEquals(0.0, bubble.call("K9o"), 1e-3);

        // Petit tapis face à un gros tapis qui le couvre : il pousse beaucoup plus serré
        PushFoldSolver.Strategy covered = solver.solve(
            PushFoldSolver.Payoffs.icm(new double[] {10, 30, 10}, 0, 1, new double[] {65, 35}), 10, 3000);
        assertTrue(covered.pushFrequency() < chips.pushFrequency() - 0.10, "" + covered.pushFrequency());
    }

    private static List<List<Integer>> permutations(int n) {
        List<List<Integer>> out = new ArrayList<>();
        permute(new ArrayList<>(), n, out);
        return out;
    }

    private static void permute(List<Integer> prefix, int n, List<List<Integer>> out) {
        if (prefix.size() == n) { out.add(new ArrayList<>(prefix)); return; }
        for (int i = 0; i < n; i++) {
            if (prefix.contains(i)) continue;
            prefix.add(i);
            permute(prefix, n, out);
            prefix.remove(prefix.size() - 1);
        }
    }
}
