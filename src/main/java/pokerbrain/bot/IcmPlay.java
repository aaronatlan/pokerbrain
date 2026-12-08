package pokerbrain.bot;

import pokerbrain.engine.PokerGame;
import pokerbrain.engine.Tournament;
import pokerbrain.model.game.Player;
import pokerbrain.model.game.Position;
import pokerbrain.solver.HandClass;
import pokerbrain.solver.Icm;
import pokerbrain.solver.PreflopEquity;
import pokerbrain.solver.PushFoldSolver;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Calculs ICM utilisés par les bots en tournoi.
 *
 * Deux outils :
 * <ul>
 *   <li>l'équité nécessaire pour payer une grosse mise : on évalue par l'ICM les tapis de toute
 *       la table après chaque issue (se coucher, payer et gagner, payer et perdre), puis
 *       e* = (U_couché − U_perdu) / (U_gagné − U_perdu) ;</li>
 *   <li>le push/fold d'équilibre en ICM quand tout le monde s'est couché jusqu'à la petite blinde
 *       et que les tapis sont courts ({@link PushFoldSolver.Payoffs#icm}).</li>
 * </ul>
 *
 * Les joueurs déjà éliminés ont un prix acquis : seuls comptent les prix encore en jeu, au-dessus
 * du prix minimum garanti aux joueurs restants ({@link #prizesAtStake}).
 */
final class IcmPlay {

    /** Tapis effectif maximal (en BB) pour jouer le push/fold d'équilibre en petite blinde. */
    static final double PUSH_FOLD_MAX_BB = 15;
    /** En dessous de ce tapis effectif (en BB), une ouverture se fait à tapis. */
    static final double SHORT_SHOVE_BB = 10;
    /** Une mise à payer est « grosse » quand elle dépasse cette part du tapis restant. */
    static final double BIG_CALL_FRACTION = 1 / 3.0;

    private static final int ICM_ITERATIONS = 1500;
    private static final int CHIP_ITERATIONS = 1500;
    private static final Map<String, PushFoldSolver.Strategy> ICM_CACHE = new ConcurrentHashMap<>();
    private static final Map<Double, PushFoldSolver.Strategy> CHIP_CACHE = new ConcurrentHashMap<>();
    private static volatile PushFoldSolver solver;
    private static volatile PreflopEquity table;

    private IcmPlay() {}

    // ── Prix ────────────────────────────────────────────────────────────────

    /**
     * Prix encore en jeu pour les {@code playersLeft} joueurs restants, moins le prix minimum
     * qu'ils sont sûrs de toucher. Un joueur éliminé dans la main vaut alors 0.
     */
    static double[] prizesAtStake(double[] payouts, int playersLeft) {
        boolean allPaid = playersLeft <= payouts.length;
        double floor = allPaid ? payouts[playersLeft - 1] : 0;
        // Si tout le monde est payé, la dernière place ne rapporte rien de plus que le minimum
        int places = allPaid ? playersLeft - 1 : payouts.length;
        double[] p = new double[places];
        for (int i = 0; i < places; i++) p[i] = payouts[i] - floor;
        return p;
    }

    /** Prix en jeu ; avec le modèle en jetons, un seul prix (l'ICM devient linéaire en jetons). */
    static double[] prizesAtStake(IcmContext c) {
        if (c.chipModel()) return new double[] {1.0};
        return prizesAtStake(c.tournament().payouts(), c.tournament().playersLeft());
    }

    // ── Équité nécessaire pour payer ───────────────────────────────────────

    /** Valeur ICM du joueur après chaque issue d'un call, en fraction du prize pool. */
    record CallSpot(Player aggressor, double fold, double win, double lose) {
        /** Équité minimale pour que payer vaille mieux que se coucher. */
        double requiredEquity() {
            double gain = win - lose;
            if (gain <= 1e-12) return 1.0;
            return Math.max(0, Math.min(1, (fold - lose) / gain));
        }
    }

    /**
     * Issues d'un call face à la plus grosse mise en cours. Le modèle suppose que le call
     * va jusqu'à l'abattage contre le relanceur, et que celui-ci ramasse le pot si l'on se couche.
     *
     * @return null s'il n'y a pas de mise à payer
     */
    static CallSpot callSpot(PokerGame g, IcmContext c, Player me) {
        List<Player> players = g.getPlayers();
        Player aggressor = null;
        for (Player p : players) {
            if (p == me || p.isFolded() || p.isOut()) continue;
            if (aggressor == null || g.getContribution(p) > g.getContribution(aggressor)) aggressor = p;
        }
        if (aggressor == null) return null;
        int toCall = g.getContribution(aggressor) - g.getContribution(me);
        if (toCall <= 0) return null;
        int call = Math.min(toCall, me.getStack());
        int excess = toCall - call;              // part de la mise non couverte, rendue au relanceur
        int pot = g.getTotalPot() + call - excess;

        int hero = players.indexOf(me), agg = players.indexOf(aggressor);
        double[] base = new double[players.size()];
        for (int i = 0; i < base.length; i++) base[i] = players.get(i).getStack();
        double[] prizes = prizesAtStake(c);

        double[] fold = base.clone();
        fold[agg] += g.getTotalPot();
        double[] win = base.clone();
        win[hero] += pot - call;
        win[agg] += excess;
        double[] lose = base.clone();
        lose[hero] -= call;
        lose[agg] += excess + pot;
        return new CallSpot(aggressor, value(fold, hero, prizes), value(win, hero, prizes), value(lose, hero, prizes));
    }

    private static double value(double[] stacks, int hero, double[] prizes) {
        if (prizes.length == 0) return 0;
        return Icm.equities(stacks, prizes)[hero];
    }

    /** La mise à payer est-elle assez grosse pour que l'ICM change la décision ? */
    static boolean isBigCall(PokerGame g, Player me) {
        int toCall = g.getCurrentBetLevel() - me.getCurrentBet();
        if (toCall <= 0) return false;
        if (toCall >= me.getStack()) return true;
        for (Player p : g.getPlayers()) {
            if (p != me && p.isAllIn() && !p.isFolded() && g.getContribution(p) > g.getContribution(me)) return true;
        }
        return toCall >= BIG_CALL_FRACTION * me.getStack();
    }

    // ── Préflop : équité contre la range du relanceur ──────────────────────

    /**
     * Équité préflop d'une main contre la range estimée d'un tapis de {@code effectiveBB} blindes :
     * la range de tapis d'équilibre en jetons pour ce tapis (resserrée au-delà de 20 BB).
     */
    static double equityVsShove(int handClass, double effectiveBB) {
        PreflopEquity eq = table();
        double fraction;
        if (effectiveBB <= 20) {
            fraction = chipStrategy(effectiveBB).pushFrequency();
        } else {
            fraction = Math.max(0.05, chipStrategy(20).pushFrequency() * 20 / effectiveBB);
        }
        double[] range = eq.topRange(fraction);
        double num = 0, den = 0;
        for (int j = 0; j < HandClass.COUNT; j++) {
            if (range[j] == 0) continue;
            double w = eq.weight(handClass, j) * range[j];
            num += w * eq.equity(handClass, j);
            den += w;
        }
        return den == 0 ? 0.5 : num / den;
    }

    // ── Préflop : push/fold d'équilibre en ICM ─────────────────────────────

    /** Joueurs encore dans le tournoi (ceux qui ont reçu des cartes), dans l'ordre de la table. */
    static List<Player> seated(PokerGame g) {
        List<Player> out = new ArrayList<>();
        Map<Player, Integer> start = g.getStartingStacks();
        for (Player p : g.getPlayers()) {
            Integer s = start.get(p);
            if (s != null && s > 0) out.add(p);
        }
        return out;
    }

    static Player smallBlind(List<Player> seated) {
        for (Player p : seated) if (p.getPosition() == Position.SB) return p;
        if (seated.size() == 2) {
            for (Player p : seated) if (p.getPosition() == Position.BTN) return p;
        }
        return null;
    }

    static Player bigBlind(List<Player> seated) {
        for (Player p : seated) if (p.getPosition() == Position.BB) return p;
        return null;
    }

    /** Tapis effectif entre deux joueurs au début de la main, en grosses blindes. */
    static double effectiveBB(PokerGame g, Player a, Player b) {
        Map<Player, Integer> start = g.getStartingStacks();
        return Math.min(start.get(a), start.get(b)) / (double) g.getBigBlind();
    }

    /** Équilibre push/fold ICM entre la SB et la BB, tapis de départ de toute la table. */
    static PushFoldSolver.Strategy icmStrategy(PokerGame g, IcmContext c, List<Player> seated, Player sb, Player bb) {
        double[] stacksBB = new double[seated.size()];
        StringBuilder key = new StringBuilder();
        for (int i = 0; i < stacksBB.length; i++) {
            double s = g.getStartingStacks().get(seated.get(i)) / (double) g.getBigBlind();
            stacksBB[i] = Math.max(0.5, Math.round(s * 2) / 2.0);  // arrondi à la demi-blinde
            key.append(stacksBB[i]).append(',');
        }
        int iSb = seated.indexOf(sb), iBb = seated.indexOf(bb);
        double[] prizes = prizesAtStake(c);
        key.append(iSb).append('|').append(iBb).append('|').append(Arrays.toString(prizes));
        return ICM_CACHE.computeIfAbsent(key.toString(), k -> solver().solve(
            PushFoldSolver.Payoffs.icm(stacksBB, iSb, iBb, prizes), stacksBB[iSb], ICM_ITERATIONS));
    }

    static PushFoldSolver.Strategy chipStrategy(double stackBB) {
        double key = Math.max(1, Math.round(stackBB * 2) / 2.0);
        return CHIP_CACHE.computeIfAbsent(key, s -> solver().solve(s, CHIP_ITERATIONS));
    }

    private static PushFoldSolver solver() {
        if (solver == null) solver = new PushFoldSolver(table());
        return solver;
    }

    private static PreflopEquity table() {
        if (table == null) table = PreflopEquity.load();
        return table;
    }
}
