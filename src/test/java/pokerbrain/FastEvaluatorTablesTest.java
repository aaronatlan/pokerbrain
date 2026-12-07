package pokerbrain;

import org.junit.jupiter.api.Test;
import pokerbrain.simulator.FastHandEvaluator;
import pokerbrain.simulator.LookupTableGenerator;

import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** L'évaluation en une lecture de table donne exactement la même valeur que la meilleure des 21 sous-mains. */
class FastEvaluatorTablesTest {

    @Test
    void singleLookupMatchesSubsetEnumeration() {
        FastHandEvaluator eval = new FastHandEvaluator(LookupTableGenerator.generate());
        SplittableRandom rng = new SplittableRandom(7);
        int[] deck = new int[52];
        int[] seven = new int[7];
        for (int t = 0; t < 1_000_000; t++) {
            for (int i = 0; i < 52; i++) deck[i] = i;
            // Une main sur quatre est forcée vers une couleur pour bien couvrir les quintes flush
            boolean suited = (t & 3) == 0;
            for (int i = 0; i < 7; i++) {
                int j;
                do { j = i + rng.nextInt(52 - i); } while (suited && i < 5 && (deck[j] & 3) != 0 && rng.nextInt(4) != 0);
                int tmp = deck[i]; deck[i] = deck[j]; deck[j] = tmp;
                seven[i] = deck[i];
            }
            assertEquals(eval.evaluate7BySubsets(seven), eval.evaluate7(seven), java.util.Arrays.toString(seven));
        }
    }
}
