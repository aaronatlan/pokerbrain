package pokerbrain.solver;

/**
 * Équilibre de Nash du jeu « tapis ou couché » en tête-à-tête.
 *
 * Le joueur de petite blinde (SB, 0,5 BB) met tapis ou se couche ; la grosse blinde (BB, 1 BB)
 * paie ou se couche. Les deux ont un tapis effectif de S grosses blindes. Gains de la SB en BB :
 *   SB se couche            -0,5
 *   SB tapis, BB se couche  +1
 *   SB tapis, BB paie       S · (2·équité − 1)
 *
 * Résolution par CFR+ (regrets cumulés tronqués à zéro, moyenne pondérée linéairement)
 * sur les 169 classes de mains de chaque joueur, avec la probabilité jointe des deux mains
 * qui tient compte des cartes bloquées.
 */
public final class PushFoldSolver {

    public record Strategy(double stackBB, double[] push, double[] call,
                           double sbValue, double exploitability, int iterations) {

        public double push(String label) { return push[HandClass.fromLabel(label)]; }
        public double call(String label) { return call[HandClass.fromLabel(label)]; }

        /** Part des combinaisons poussées (ou payées) : 1326 combinaisons au total. */
        public double pushFrequency() { return frequency(push); }
        public double callFrequency() { return frequency(call); }

        private static double frequency(double[] s) {
            double sum = 0;
            for (int i = 0; i < HandClass.COUNT; i++) sum += s[i] * HandClass.combos(i).length;
            return sum / 1326.0;
        }
    }

    private final PreflopEquity table;

    public PushFoldSolver(PreflopEquity table) {
        this.table = table;
    }

    public PushFoldSolver() {
        this(PreflopEquity.load());
    }

    /**
     * @param stackBB    tapis effectif en grosses blindes
     * @param iterations nombre d'itérations CFR+ (quelques milliers suffisent)
     */
    public Strategy solve(double stackBB, int iterations) {
        int n = HandClass.COUNT;
        double total = 0;
        double[][] p = new double[n][n];          // probabilité jointe (SB = i, BB = j)
        double[][] allIn = new double[n][n];      // gain de la SB si tapis payé
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                p[i][j] = table.weight(i, j);
                total += p[i][j];
                allIn[i][j] = stackBB * (2 * table.equity(i, j) - 1);
            }
        }
        for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) p[i][j] /= total;

        double[] regPush = new double[n], regFold = new double[n];
        double[] regCall = new double[n], regFoldBB = new double[n];
        double[] push = new double[n], call = new double[n];
        double[] avgPush = new double[n], avgCall = new double[n];
        double weightSum = 0;

        for (int t = 1; t <= iterations; t++) {
            regretMatch(regPush, regFold, push);
            regretMatch(regCall, regFoldBB, call);

            // SB : valeur de chaque action contre la stratégie actuelle de la BB
            for (int i = 0; i < n; i++) {
                double vPush = 0, vFold = 0;
                for (int j = 0; j < n; j++) {
                    vPush += p[i][j] * (call[j] * allIn[i][j] + (1 - call[j]));
                    vFold += p[i][j] * -0.5;
                }
                double v = push[i] * vPush + (1 - push[i]) * vFold;
                regPush[i] = Math.max(0, regPush[i] + vPush - v);
                regFold[i] = Math.max(0, regFold[i] + vFold - v);
            }
            // BB : valeur contrefactuelle (pondérée par la probabilité que la SB pousse)
            for (int j = 0; j < n; j++) {
                double vCall = 0, vFold = 0;
                for (int i = 0; i < n; i++) {
                    double reach = p[i][j] * push[i];
                    vCall += reach * -allIn[i][j];
                    vFold += reach * -1;
                }
                double v = call[j] * vCall + (1 - call[j]) * vFold;
                regCall[j] = Math.max(0, regCall[j] + vCall - v);
                regFoldBB[j] = Math.max(0, regFoldBB[j] + vFold - v);
            }
            // Moyenne linéaire (CFR+) : les itérations récentes comptent plus
            for (int i = 0; i < n; i++) {
                avgPush[i] += t * push[i];
                avgCall[i] += t * call[i];
            }
            weightSum += t;
        }
        for (int i = 0; i < n; i++) {
            avgPush[i] /= weightSum;
            avgCall[i] /= weightSum;
        }
        double value = sbValue(p, allIn, avgPush, avgCall);
        double expl = exploitability(p, allIn, avgPush, avgCall, value);
        return new Strategy(stackBB, avgPush, avgCall, value, expl, iterations);
    }

    /**
     * Espérance de chaque action pour une main donnée, contre la stratégie de l'adversaire
     * dans {@code s}, en BB et conditionnellement à la main (cartes bloquées comprises).
     *
     * @return {ev(tapis ou payer), ev(se coucher)}
     */
    public double[] actionValues(Strategy s, boolean smallBlind, int hand) {
        int n = HandClass.COUNT;
        double w = 0, vAct = 0;
        if (smallBlind) {
            for (int j = 0; j < n; j++) {
                double p = table.weight(hand, j);
                double allIn = s.stackBB() * (2 * table.equity(hand, j) - 1);
                w += p;
                vAct += p * (s.call()[j] * allIn + (1 - s.call()[j]));
            }
            return new double[] {vAct / w, -0.5};
        }
        // Grosse blinde face à un tapis : la main de la SB suit sa stratégie de tapis
        for (int i = 0; i < n; i++) {
            double p = table.weight(i, hand) * s.push()[i];
            w += p;
            vAct += p * s.stackBB() * (2 * table.equity(hand, i) - 1);
        }
        return new double[] {w > 0 ? vAct / w : -1, -1};
    }

    private static void regretMatch(double[] rA, double[] rB, double[] probA) {
        for (int i = 0; i < probA.length; i++) {
            double s = rA[i] + rB[i];
            probA[i] = s > 0 ? rA[i] / s : 0.5;
        }
    }

    /** Gain moyen de la SB (en BB par main) quand les deux jouent les stratégies données. */
    static double sbValue(double[][] p, double[][] allIn, double[] push, double[] call) {
        double v = 0;
        for (int i = 0; i < push.length; i++) {
            for (int j = 0; j < call.length; j++) {
                double pushed = call[j] * allIn[i][j] + (1 - call[j]);
                v += p[i][j] * (push[i] * pushed + (1 - push[i]) * -0.5);
            }
        }
        return v;
    }

    /**
     * Exploitabilité : moyenne de ce que gagnerait une meilleure réponse contre chaque joueur,
     * en BB par main. Vaut 0 à l'équilibre exact.
     */
    static double exploitability(double[][] p, double[][] allIn, double[] push, double[] call, double value) {
        int n = push.length;
        double brSB = 0;
        for (int i = 0; i < n; i++) {
            double vPush = 0, vFold = 0;
            for (int j = 0; j < n; j++) {
                vPush += p[i][j] * (call[j] * allIn[i][j] + (1 - call[j]));
                vFold += p[i][j] * -0.5;
            }
            brSB += Math.max(vPush, vFold);
        }
        double brBB = 0;
        for (int j = 0; j < n; j++) {
            double vCall = 0, vFold = 0, vNoPush = 0;
            for (int i = 0; i < n; i++) {
                vCall += p[i][j] * push[i] * -allIn[i][j];
                vFold += p[i][j] * push[i] * -1;
                vNoPush += p[i][j] * (1 - push[i]) * 0.5;
            }
            brBB += Math.max(vCall, vFold) + vNoPush;
        }
        return ((brSB - value) + (brBB + value)) / 2;
    }
}
