package pokerbrain.solver;

/**
 * Équilibre de Nash du jeu « tapis ou couché » en tête-à-tête.
 *
 * Le joueur de petite blinde (SB, 0,5 BB) met tapis ou se couche ; la grosse blinde (BB, 1 BB)
 * paie ou se couche. En jetons (« chip EV »), avec un tapis effectif de S grosses blindes,
 * les gains de la SB en BB sont :
 *   SB se couche            -0,5
 *   SB tapis, BB se couche  +1
 *   SB tapis, BB paie       S · (2·équité − 1)
 *
 * En tournoi, chaque issue est évaluée par l'ICM : l'utilité d'un joueur est sa part du prize pool
 * après la main, calculée sur les tapis de toute la table ({@link Payoffs#icm}). Le jeu n'est plus
 * à somme nulle (les joueurs absents de la main gagnent quand quelqu'un est éliminé).
 *
 * Résolution par CFR+ (regrets cumulés tronqués à zéro, moyenne pondérée linéairement)
 * sur les 169 classes de mains de chaque joueur, avec la probabilité jointe des deux mains
 * qui tient compte des cartes bloquées. Chaque joueur accumule ses regrets selon sa propre
 * utilité ; à somme nulle c'est le CFR+ habituel, et en ICM on vérifie la convergence par
 * l'écart à l'équilibre (ce que gagnerait une meilleure réponse), qui doit tendre vers 0.
 */
public final class PushFoldSolver {

    /**
     * Utilité de chaque issue pour chaque joueur. Une partage du pot (égalité) est comptée
     * comme une demi-victoire, ce qui est exact en jetons et une très bonne approximation en ICM.
     *
     * @param sbFold      SB si elle se couche          @param bbWhenSbFolds BB dans ce cas
     * @param sbSteal     SB si la BB se couche au tapis @param bbFold        BB dans ce cas
     * @param sbWin       SB si elle gagne le tapis      @param bbLose        BB dans ce cas
     * @param sbLose      SB si elle perd le tapis       @param bbWin         BB dans ce cas
     * @param unit        unité des utilités, pour l'affichage (« BB » ou « % »)
     */
    public record Payoffs(double sbFold, double bbWhenSbFolds,
                          double sbSteal, double bbFold,
                          double sbWin, double bbLose,
                          double sbLose, double bbWin,
                          String unit) {

        /** Jeu en jetons : un tapis effectif de {@code stackBB} grosses blindes. */
        public static Payoffs chipEv(double stackBB) {
            return new Payoffs(-0.5, 0.5, 1, -1, stackBB, -stackBB, -stackBB, stackBB, "BB");
        }

        /**
         * Jeu en ICM : tapis de toute la table en grosses blindes, avant les blindes.
         * Les joueurs autres que {@code sb} et {@code bb} se sont couchés. Utilités en
         * pourcentage du prize pool.
         */
        public static Payoffs icm(double[] stacksBB, int sb, int bb, double[] payouts) {
            double[] prizes = Icm.normalize(payouts);
            double eff = Math.min(stacksBB[sb], stacksBB[bb]);
            double sbBlind = Math.min(0.5, stacksBB[sb]);
            double bbBlind = Math.min(1.0, stacksBB[bb]);
            double[] fold  = after(stacksBB, sb, bb, -sbBlind, +sbBlind);
            double[] steal = after(stacksBB, sb, bb, +bbBlind, -bbBlind);
            double[] win   = after(stacksBB, sb, bb, +eff, -eff);
            double[] lose  = after(stacksBB, sb, bb, -eff, +eff);
            double[] eFold = Icm.equities(fold, prizes), eSteal = Icm.equities(steal, prizes);
            double[] eWin = Icm.equities(win, prizes), eLose = Icm.equities(lose, prizes);
            return new Payoffs(100 * eFold[sb], 100 * eFold[bb],
                               100 * eSteal[sb], 100 * eSteal[bb],
                               100 * eWin[sb], 100 * eWin[bb],
                               100 * eLose[sb], 100 * eLose[bb], "%");
        }

        private static double[] after(double[] stacks, int sb, int bb, double dSb, double dBb) {
            double[] s = stacks.clone();
            s[sb] = Math.max(0, s[sb] + dSb);
            s[bb] = Math.max(0, s[bb] + dBb);
            return s;
        }

        /** Espérance de la SB quand son tapis est payé, avec une équité donnée. */
        double sbShowdown(double eq) { return eq * sbWin + (1 - eq) * sbLose; }

        /** Espérance de la BB quand elle paie, avec l'équité de la SB. */
        double bbShowdown(double sbEq) { return sbEq * bbLose + (1 - sbEq) * bbWin; }
    }

    /**
     * @param stackBB        tapis effectif (en chip EV) ou tapis de la SB (en ICM)
     * @param sbValue        espérance de la SB à l'équilibre, dans l'unité des utilités
     * @param exploitability écart moyen à l'équilibre (gain d'une meilleure réponse), même unité
     */
    public record Strategy(double stackBB, double[] push, double[] call,
                           double sbValue, double exploitability, int iterations, Payoffs payoffs) {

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
        return solve(Payoffs.chipEv(stackBB), stackBB, iterations);
    }

    public Strategy solve(Payoffs u, double stackBB, int iterations) {
        int n = HandClass.COUNT;
        double total = 0;
        double[][] p = new double[n][n];          // probabilité jointe (SB = i, BB = j)
        double[][] eq = new double[n][n];         // équité de la SB
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                p[i][j] = table.weight(i, j);
                total += p[i][j];
                eq[i][j] = table.equity(i, j);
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
                    vPush += p[i][j] * (call[j] * u.sbShowdown(eq[i][j]) + (1 - call[j]) * u.sbSteal());
                    vFold += p[i][j] * u.sbFold();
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
                    vCall += reach * u.bbShowdown(eq[i][j]);
                    vFold += reach * u.bbFold();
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
        double[] values = values(p, eq, u, avgPush, avgCall);
        double expl = exploitability(p, eq, u, avgPush, avgCall, values);
        return new Strategy(stackBB, avgPush, avgCall, values[0], expl, iterations, u);
    }

    /**
     * Espérance de chaque action pour une main donnée, contre la stratégie de l'adversaire
     * dans {@code s}, dans l'unité des utilités et conditionnellement à la main (cartes bloquées comprises).
     *
     * @return {ev(tapis ou payer), ev(se coucher)}
     */
    public double[] actionValues(Strategy s, boolean smallBlind, int hand) {
        int n = HandClass.COUNT;
        Payoffs u = s.payoffs();
        double w = 0, vAct = 0;
        if (smallBlind) {
            for (int j = 0; j < n; j++) {
                double p = table.weight(hand, j);
                w += p;
                vAct += p * (s.call()[j] * u.sbShowdown(table.equity(hand, j)) + (1 - s.call()[j]) * u.sbSteal());
            }
            return new double[] {vAct / w, u.sbFold()};
        }
        // Grosse blinde face à un tapis : la main de la SB suit sa stratégie de tapis
        for (int i = 0; i < n; i++) {
            double p = table.weight(i, hand) * s.push()[i];
            w += p;
            vAct += p * u.bbShowdown(table.equity(i, hand));
        }
        return new double[] {w > 0 ? vAct / w : u.bbFold(), u.bbFold()};
    }

    private static void regretMatch(double[] rA, double[] rB, double[] probA) {
        for (int i = 0; i < probA.length; i++) {
            double s = rA[i] + rB[i];
            probA[i] = s > 0 ? rA[i] / s : 0.5;
        }
    }

    /** Espérances {SB, BB} quand les deux jouent les stratégies données. */
    static double[] values(double[][] p, double[][] eq, Payoffs u, double[] push, double[] call) {
        double vs = 0, vb = 0;
        for (int i = 0; i < push.length; i++) {
            for (int j = 0; j < call.length; j++) {
                double e = eq[i][j];
                double sbPushed = call[j] * u.sbShowdown(e) + (1 - call[j]) * u.sbSteal();
                double bbPushed = call[j] * u.bbShowdown(e) + (1 - call[j]) * u.bbFold();
                vs += p[i][j] * (push[i] * sbPushed + (1 - push[i]) * u.sbFold());
                vb += p[i][j] * (push[i] * bbPushed + (1 - push[i]) * u.bbWhenSbFolds());
            }
        }
        return new double[] {vs, vb};
    }

    /**
     * Écart à l'équilibre : moyenne, sur les deux joueurs, de ce que gagnerait une meilleure
     * réponse à la stratégie de l'autre. Vaut 0 à l'équilibre exact (en jetons, c'est
     * l'exploitabilité habituelle).
     */
    static double exploitability(double[][] p, double[][] eq, Payoffs u, double[] push, double[] call,
                                 double[] values) {
        int n = push.length;
        double brSB = 0;
        for (int i = 0; i < n; i++) {
            double vPush = 0, vFold = 0;
            for (int j = 0; j < n; j++) {
                vPush += p[i][j] * (call[j] * u.sbShowdown(eq[i][j]) + (1 - call[j]) * u.sbSteal());
                vFold += p[i][j] * u.sbFold();
            }
            brSB += Math.max(vPush, vFold);
        }
        double brBB = 0;
        for (int j = 0; j < n; j++) {
            double vCall = 0, vFold = 0, vNoPush = 0;
            for (int i = 0; i < n; i++) {
                vCall += p[i][j] * push[i] * u.bbShowdown(eq[i][j]);
                vFold += p[i][j] * push[i] * u.bbFold();
                vNoPush += p[i][j] * (1 - push[i]) * u.bbWhenSbFolds();
            }
            brBB += Math.max(vCall, vFold) + vNoPush;
        }
        return ((brSB - values[0]) + (brBB - values[1])) / 2;
    }
}
