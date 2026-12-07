package pokerbrain.solver;

import java.util.Arrays;

/**
 * Independent Chip Model (Malmuth-Harville).
 *
 * En tournoi, les jetons ne sont pas de l'argent : doubler son tapis ne double pas sa part
 * du prize pool. Le modèle transforme les tapis en espérance de gain de chaque joueur, en
 * supposant qu'un joueur finit premier avec une probabilité proportionnelle à son tapis,
 * puis que les places suivantes se tirent de la même façon parmi les joueurs restants.
 *
 * Calcul exact par programmation dynamique sur les sous-ensembles de joueurs déjà classés,
 * en O(2^n · n) : sans problème jusqu'à une quinzaine de joueurs.
 */
public final class Icm {

    private Icm() {}

    /**
     * @param stacks  tapis de chaque joueur (unité quelconque, 0 = déjà éliminé)
     * @param payouts prix de la 1re, 2e... place (unité quelconque, les places manquantes paient 0)
     * @return espérance de gain de chaque joueur, dans l'unité de {@code payouts}
     */
    public static double[] equities(double[] stacks, double[] payouts) {
        int n = stacks.length;
        if (n > 20) throw new IllegalArgumentException("ICM: too many players (" + n + ")");
        double[] eq = new double[n];
        int alive = 0;
        for (int i = 0; i < n; i++) {
            if (stacks[i] < 0) throw new IllegalArgumentException("ICM: negative stack");
            if (stacks[i] > 0) alive |= 1 << i;
        }
        int places = Math.min(payouts.length, Integer.bitCount(alive));
        if (places == 0) return eq;

        // prob[mask] = probabilité que les joueurs de `mask` occupent exactement les |mask|
        // premières places (dans un ordre quelconque). Rempli place par place.
        int size = 1 << n;
        double[] prob = new double[size];
        prob[0] = 1.0;
        for (int mask = 0; mask < size; mask++) {
            double pm = prob[mask];
            if (pm == 0) continue;
            int place = Integer.bitCount(mask);
            if (place >= places) continue;
            int rest = alive & ~mask;
            double remaining = 0;
            for (int i = 0; i < n; i++) if ((rest & (1 << i)) != 0) remaining += stacks[i];
            if (remaining <= 0) continue;
            for (int i = 0; i < n; i++) {
                if ((rest & (1 << i)) == 0) continue;
                double p = pm * stacks[i] / remaining;
                eq[i] += p * payouts[place];
                prob[mask | (1 << i)] += p;
            }
        }
        return eq;
    }

    /** Structure de prix classique de sit-and-go (fractions du prize pool) pour n joueurs. */
    public static double[] standardPayouts(int players) {
        if (players <= 2) return new double[] {1.0};
        if (players <= 6) return new double[] {0.65, 0.35};
        return new double[] {0.50, 0.30, 0.20};
    }

    /** Prix ramenés à une somme de 1. */
    public static double[] normalize(double[] payouts) {
        double s = Arrays.stream(payouts).sum();
        if (s <= 0) throw new IllegalArgumentException("ICM: payouts must be positive");
        return Arrays.stream(payouts).map(p -> p / s).toArray();
    }
}
