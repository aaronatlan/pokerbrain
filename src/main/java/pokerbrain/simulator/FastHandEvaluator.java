package pokerbrain.simulator;

import java.util.Arrays;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Évaluation d'une main de 7 cartes en une seule lecture de table, sans allocation.
 *
 * Deux tables dérivées de la lookup table des mains de 5 cartes, construites une fois :
 * <ul>
 *   <li>couleur : avec 7 cartes, une couleur exclut carré et full (il ne reste que 2 cartes
 *       hors couleur), donc la meilleure main ne dépend que des rangs de la couleur.
 *       Table indexée par ce masque de 13 bits (8 192 entrées).</li>
 *   <li>sans couleur : la valeur ne dépend que du multiensemble des 7 rangs.
 *       Il y en a 49 205 ; la clé est la somme des 5^rang (unique car chaque rang
 *       apparaît au plus 4 fois) et la table est un hachage ouvert de 2^17 cases.</li>
 * </ul>
 * Les deux tables sont remplies avec l'ancienne méthode (meilleure des 21 sous-mains de
 * 5 cartes), conservée dans {@link #evaluate7BySubsets} comme référence pour les tests :
 * les valeurs sont donc exactement les mêmes, seule la vitesse change.
 *
 * Sans état mutable après construction : une instance peut être partagée entre threads.
 */
public class FastHandEvaluator {

    private static final int[] POW5 = new int[13];
    static {
        POW5[0] = 1;
        for (int r = 1; r < 13; r++) POW5[r] = POW5[r - 1] * 5;
    }

    private static final int HASH_BITS = 17;
    private static final int HASH_MASK = (1 << HASH_BITS) - 1;

    /** Tables dérivées, partagées par toutes les instances qui utilisent la même lookup table. */
    private record Derived(int[] flush, int[] keys, int[] values) {}

    private static final Map<int[], Derived> CACHE = new WeakHashMap<>();

    private final int[] table;
    private final int[] flush;
    private final int[] keys;
    private final int[] values;

    public FastHandEvaluator(int[] lookupTable) {
        if (lookupTable == null || lookupTable.length != LookupTableGenerator.TABLE_SIZE)
            throw new IllegalArgumentException(
                "Lookup table invalide : taille attendue " + LookupTableGenerator.TABLE_SIZE);
        this.table = lookupTable;
        Derived d;
        synchronized (CACHE) {
            d = CACHE.computeIfAbsent(lookupTable, FastHandEvaluator::derive);
        }
        this.flush = d.flush;
        this.keys = d.keys;
        this.values = d.values;
    }

    /**
     * Valeur de la meilleure main de 5 cartes parmi 7 (plus grand = meilleur).
     *
     * @param enc encodage CactusKev des cartes (gardé pour compatibilité, non utilisé)
     * @param idx index des cartes, rang * 4 + couleur
     */
    public int evaluate7(int[] enc, int[] idx) {
        return evaluate7(idx);
    }

    public int evaluate7(int[] idx) {
        int c0 = 0, c1 = 0, c2 = 0, c3 = 0, key = 0;
        for (int i = 0; i < 7; i++) {
            int card = idx[i];
            switch (card & 3) {
                case 0 -> c0++;
                case 1 -> c1++;
                case 2 -> c2++;
                default -> c3++;
            }
            key += POW5[card >>> 2];
        }
        int suit = c0 >= 5 ? 0 : c1 >= 5 ? 1 : c2 >= 5 ? 2 : c3 >= 5 ? 3 : -1;
        if (suit >= 0) {
            int mask = 0;
            for (int i = 0; i < 7; i++) {
                if ((idx[i] & 3) == suit) mask |= 1 << (idx[i] >>> 2);
            }
            return flush[mask];
        }
        int h = hash(key);
        while (keys[h] != key) h = (h + 1) & HASH_MASK;
        return values[h];
    }

    private static int hash(int key) {
        return (key * 0x9E3779B1) >>> (32 - HASH_BITS);
    }

    // Construction des tables dérivées

    private static Derived derive(int[] table) {
        int[] flush = new int[1 << 13];
        int[] cards = new int[7];
        for (int mask = 0; mask < flush.length; mask++) {
            int n = Integer.bitCount(mask);
            if (n < 5 || n > 7) continue;
            int k = 0;
            for (int r = 0; r < 13; r++) if ((mask & (1 << r)) != 0) cards[k++] = r * 4; // tout en trèfle
            flush[mask] = bestOfSubsets(table, cards, n);
        }

        int[] keys = new int[1 << HASH_BITS];
        int[] values = new int[1 << HASH_BITS];
        Arrays.fill(keys, -1);
        fillNonFlush(table, new int[13], 0, 0, keys, values);
        return new Derived(flush, keys, values);
    }

    // Énumère les multiensembles de 7 rangs (au plus 4 par rang)
    private static void fillNonFlush(int[] table, int[] counts, int rank, int total, int[] keys, int[] values) {
        if (total == 7) {
            // Couleurs attribuées en tourniquet : au plus 2 cartes par couleur, donc jamais de couleur,
            // et les exemplaires d'un même rang (consécutifs) ont des couleurs différentes.
            int[] cards = new int[7];
            int k = 0, key = 0;
            for (int r = 0; r < 13; r++) {
                for (int c = 0; c < counts[r]; c++) {
                    cards[k] = r * 4 + (k & 3);
                    k++;
                }
                key += counts[r] * POW5[r];
            }
            Arrays.sort(cards);
            int h = hash(key);
            while (keys[h] != -1) h = (h + 1) & HASH_MASK;
            keys[h] = key;
            values[h] = bestOfSubsets(table, cards, 7);
            return;
        }
        if (rank == 13) return;
        for (int c = 0; c <= Math.min(4, 7 - total); c++) {
            counts[rank] = c;
            fillNonFlush(table, counts, rank + 1, total + c, keys, values);
        }
        counts[rank] = 0;
    }

    // Meilleure main de 5 parmi les n premières cartes (indices triés par ordre croissant)
    private static int bestOfSubsets(int[] table, int[] sorted, int n) {
        int best = 0;
        for (int a = 0; a < n - 4; a++)
            for (int b = a + 1; b < n - 3; b++)
                for (int c = b + 1; c < n - 2; c++)
                    for (int d = c + 1; d < n - 1; d++)
                        for (int e = d + 1; e < n; e++) {
                            int v = table[LookupTableGenerator.combinatorialIndex(
                                sorted[a], sorted[b], sorted[c], sorted[d], sorted[e])];
                            if (v > best) best = v;
                        }
        return best;
    }

    /** Référence lente : meilleure des 21 sous-mains de 5 cartes. Sert aux tests et aux benchmarks. */
    public int evaluate7BySubsets(int[] idx) {
        int[] sorted = idx.clone();
        Arrays.sort(sorted);
        return bestOfSubsets(table, sorted, 7);
    }
}
