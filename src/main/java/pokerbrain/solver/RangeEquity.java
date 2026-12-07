package pokerbrain.solver;

import pokerbrain.model.core.Card;
import pokerbrain.simulator.DeckPrimitive;
import pokerbrain.simulator.FastHandEvaluator;

import java.util.List;
import java.util.SplittableRandom;

/**
 * Équité rapide d'une main contre un ou plusieurs adversaires, chacun avec sa range
 * (poids par classe de main). Monte Carlo sur l'évaluateur à table de lookup.
 * Une instance par thread.
 */
public final class RangeEquity {

    private final FastHandEvaluator eval;
    private final SplittableRandom rng;
    private final int[] heroEnc = new int[7], heroIdx = new int[7];
    private final int[] villEnc = new int[7], villIdx = new int[7];
    private final boolean[] used = new boolean[52];

    public RangeEquity(int[] lookupTable, long seed) {
        this.eval = new FastHandEvaluator(lookupTable);
        this.rng = new SplittableRandom(seed);
    }

    /**
     * @param ranges une range par adversaire (poids par classe, au moins un poids > 0)
     * @return part du pot gagnée en moyenne (égalités partagées), entre 0 et 1
     */
    public double equity(List<Card> hole, List<Card> board, List<double[]> ranges, int iterations) {
        int nOpp = ranges.size();
        double[][] cumulative = new double[nOpp][];
        for (int o = 0; o < nOpp; o++) cumulative[o] = cumulativeCombos(ranges.get(o));
        int[] known = new int[2 + board.size()];
        known[0] = HandClass.index(hole.get(0));
        known[1] = HandClass.index(hole.get(1));
        for (int b = 0; b < board.size(); b++) known[2 + b] = HandClass.index(board.get(b));

        int[][] opp = new int[nOpp][2];
        double share = 0;
        int done = 0, attempts = 0;
        while (done < iterations && attempts < iterations * 50) {
            attempts++;
            java.util.Arrays.fill(used, false);
            for (int k : known) used[k] = true;
            boolean ok = true;
            for (int o = 0; o < nOpp && ok; o++) {
                int[] combo = drawCombo(cumulative[o]);
                if (combo == null || used[combo[0]] || used[combo[1]]) { ok = false; break; }
                used[combo[0]] = used[combo[1]] = true;
                opp[o] = combo;
            }
            if (!ok) continue;
            // Board complété au hasard
            int k = 0;
            for (; k < board.size(); k++) { set(heroEnc, heroIdx, 2 + k, known[2 + k]); }
            while (k < 5) {
                int c = rng.nextInt(52);
                if (used[c]) continue;
                used[c] = true;
                set(heroEnc, heroIdx, 2 + k, c);
                k++;
            }
            set(heroEnc, heroIdx, 0, known[0]);
            set(heroEnc, heroIdx, 1, known[1]);
            int hv = eval.evaluate7(heroEnc, heroIdx);
            System.arraycopy(heroEnc, 2, villEnc, 2, 5);
            System.arraycopy(heroIdx, 2, villIdx, 2, 5);
            int best = -1, tied = 0;
            for (int o = 0; o < nOpp; o++) {
                set(villEnc, villIdx, 0, opp[o][0]);
                set(villEnc, villIdx, 1, opp[o][1]);
                int v = eval.evaluate7(villEnc, villIdx);
                if (v > best) { best = v; tied = 1; } else if (v == best) tied++;
            }
            if (hv > best) share += 1;
            else if (hv == best) share += 1.0 / (tied + 1);
            done++;
        }
        return done == 0 ? 0.5 : share / done;
    }

    // Cumul des poids × nombre de combinaisons, pour tirer une classe proportionnellement
    private static double[] cumulativeCombos(double[] range) {
        double[] cum = new double[HandClass.COUNT];
        double acc = 0;
        for (int i = 0; i < HandClass.COUNT; i++) {
            acc += range[i] * HandClass.combos(i).length;
            cum[i] = acc;
        }
        return cum;
    }

    private int[] drawCombo(double[] cum) {
        double total = cum[cum.length - 1];
        if (total <= 0) return null;
        double x = rng.nextDouble() * total;
        int lo = 0, hi = cum.length - 1;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (cum[mid] > x) hi = mid; else lo = mid + 1;
        }
        int[][] combos = HandClass.combos(lo);
        return combos[rng.nextInt(combos.length)];
    }

    private static void set(int[] enc, int[] idx, int k, int card) {
        idx[k] = card;
        enc[k] = DeckPrimitive.ALL_ENCODED[card];
    }
}
