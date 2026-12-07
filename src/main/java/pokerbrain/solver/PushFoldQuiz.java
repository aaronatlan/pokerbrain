package pokerbrain.solver;

import java.util.SplittableRandom;

/**
 * Entraînement au jeu tapis ou couché : une main, une position et un tapis tirés au hasard,
 * le joueur choisit, et la réponse est notée par sa perte d'espérance face à l'équilibre
 * (0 pour la meilleure action, en BB sinon). Les mains sont tirées en proportion de leurs
 * combinaisons, comme à une vraie table.
 */
public final class PushFoldQuiz {

    public record Question(double stackBB, boolean smallBlind, int hand) {
        public String handLabel() { return HandClass.label(hand); }
    }

    /**
     * @param evAct     espérance de tapis (SB) ou de payer (BB), en BB
     * @param evFold    espérance de se coucher
     * @param nashFreq  fréquence de l'action agressive dans la stratégie d'équilibre
     * @param loss      espérance perdue par le choix du joueur (0 si c'était le meilleur)
     */
    public record Answer(Question question, boolean acted, double evAct, double evFold,
                         double nashFreq, double loss) {
        public boolean correct() { return loss < 1e-9; }
    }

    private final PushFoldSolver solver;
    private final SplittableRandom rng;
    private final double minStack, maxStack;

    private int answered;
    private double totalLoss;

    public PushFoldQuiz(PushFoldSolver solver, long seed, double minStack, double maxStack) {
        this.solver = solver;
        this.rng = new SplittableRandom(seed);
        this.minStack = minStack;
        this.maxStack = maxStack;
    }

    public Question next() {
        // Tapis au demi-BB près, pour profiter du cache de stratégies
        double stack = Math.round((minStack + rng.nextDouble() * (maxStack - minStack)) * 2) / 2.0;
        int combo = rng.nextInt(1326), hand = 0;
        for (int c = 0; c < HandClass.COUNT; c++) {
            combo -= HandClass.combos(c).length;
            if (combo < 0) { hand = c; break; }
        }
        return new Question(stack, rng.nextBoolean(), hand);
    }

    public Answer answer(Question q, boolean acted) {
        PushFoldSolver.Strategy s = StrategyCache.get(solver, q.stackBB());
        double[] v = solver.actionValues(s, q.smallBlind(), q.hand());
        double best = Math.max(v[0], v[1]);
        double loss = best - (acted ? v[0] : v[1]);
        double freq = q.smallBlind() ? s.push()[q.hand()] : s.call()[q.hand()];
        answered++;
        totalLoss += loss;
        return new Answer(q, acted, v[0], v[1], freq, loss);
    }

    public int answered() { return answered; }

    /** Perte moyenne en millièmes de BB par décision. */
    public double averageLossMilliBB() {
        return answered == 0 ? 0 : 1000 * totalLoss / answered;
    }

    /** Stratégies d'équilibre déjà calculées, par tapis. */
    static final class StrategyCache {
        private static final java.util.Map<Double, PushFoldSolver.Strategy> CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

        static PushFoldSolver.Strategy get(PushFoldSolver solver, double stack) {
            return CACHE.computeIfAbsent(stack, k -> solver.solve(k, 2000));
        }
    }
}
