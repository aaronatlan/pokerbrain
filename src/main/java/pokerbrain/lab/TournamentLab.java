package pokerbrain.lab;

import pokerbrain.bot.IcmContext;
import pokerbrain.engine.PokerGame;
import pokerbrain.engine.Tournament;
import pokerbrain.model.core.Deck;
import pokerbrain.model.game.Player;
import pokerbrain.simulator.LookupTableCache;

import java.util.*;
import java.util.concurrent.*;

/**
 * Mesure ce que l'ICM rapporte en tournoi : des sit-and-go à 6 où trois bots TAG jouent en ICM
 * et trois bots TAG identiques jouent en jetons, aux places alternées.
 *
 * Chaque donne de cartes est jouée deux fois, en échangeant les places ICM et jetons
 * (même graine de paquet), ce qui retire une bonne partie de la chance des cartes.
 * Le résultat est la part moyenne du prize pool gagnée par chaque groupe (1/6 = neutre).
 *
 *   mvn -q compile exec:java -Dexec.mainClass=pokerbrain.lab.TournamentLab -Dexec.args="--pairs 200"
 *
 * Avec --chip-model, les bots du premier groupe gardent la même logique (push/fold, seuils
 * de call, tapis court) mais évaluent les issues en jetons : la différence entre les deux
 * mesures est ce que l'ICM apporte en propre.
 *
 * Options : --chip-model  --pairs N  --stack BB  --level H (mains par niveau)  --iterations MC  --seed S  --threads T
 */
public final class TournamentLab {

    /** Résultat d'un tournoi : part du prize pool des bots ICM et des bots en jetons. */
    public record Outcome(double icmShare, double chipShare, int icmInMoney, int hands, int illegalActions) {}

    /** Résultat agrégé sur plusieurs paires de tournois. */
    public record Summary(int tournaments, double icmMean, double chipMean, double diffMean, double diffStdErr,
                          double icmItm, double chipItm, double handsMean) {}

    private TournamentLab() {}

    /**
     * Joue un sit-and-go à 6 joueurs.
     *
     * @param icmOnEven bots ICM aux places paires (sinon aux places impaires)
     */
    public static Outcome play(int[] table, long deckSeed, boolean icmOnEven, int stackBB, int handsPerLevel,
                               int mcIterations, long botSeed) {
        return play(table, deckSeed, icmOnEven, stackBB, handsPerLevel, mcIterations, botSeed, false);
    }

    /** @param chipModel les bots « ICM » gardent la même logique mais évaluent les tapis en jetons (ablation) */
    public static Outcome play(int[] table, long deckSeed, boolean icmOnEven, int stackBB, int handsPerLevel,
                               int mcIterations, long botSeed, boolean chipModel) {
        int n = 6, bb = 20;
        Tournament t = new Tournament(n, bb, handsPerLevel);
        List<Player> players = new ArrayList<>();
        Map<Player, Agent> agents = new HashMap<>();
        PokerGame[] holder = new PokerGame[1];
        IcmContext context = new IcmContext(() -> holder[0], t, chipModel);
        Set<Player> icmPlayers = new HashSet<>();
        for (int i = 0; i < n; i++) {
            Player p = new Player("p" + i, "Player " + (i + 1), stackBB * bb);
            players.add(p);
            BotAgent agent = (BotAgent) Agents.byName("tag", table, mcIterations).apply(p.getId(), botSeed + i);
            if ((i % 2 == 0) == icmOnEven) {
                agent.bot().setIcm(context);
                icmPlayers.add(p);
            }
            agents.put(p, agent);
        }
        PokerGame game = new PokerGame(players, t.smallBlind(1), t.bigBlind(1), new Deck(deckSeed));
        holder[0] = game;
        Map<Player, Integer> illegal = new HashMap<>();
        int hand = 0;
        while (!t.isOver() && hand < 5000) {
            hand++;
            game.setBlinds(t.smallBlind(hand), t.bigBlind(hand));
            game.startNewHand();
            Map<Player, Integer> start = new HashMap<>(game.getStartingStacks());
            HandRunner.finishHand(game, agents, illegal);
            t.recordHand(start);
        }
        double icm = 0, chip = 0;
        int itm = 0;
        double[] eq = t.icmEquities(players);
        for (int i = 0; i < n; i++) {
            if (icmPlayers.contains(players.get(i))) {
                icm += eq[i];
                if (t.place(players.get(i)) <= t.payouts().length && t.place(players.get(i)) > 0) itm++;
            } else {
                chip += eq[i];
            }
        }
        return new Outcome(icm, chip, itm, hand, illegal.values().stream().mapToInt(Integer::intValue).sum());
    }

    /** Joue {@code pairs} paires de tournois (chaque donne avec les rôles échangés). */
    public static Summary run(int pairs, int stackBB, int handsPerLevel, int mcIterations, long seed, int threads,
                              boolean chipModel) throws InterruptedException, ExecutionException {
        int[] table = LookupTableCache.get();
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, threads));
        try {
            List<Future<Outcome[]>> futures = new ArrayList<>();
            for (int k = 0; k < pairs; k++) {
                long deckSeed = seed * 1_000_003L + k;
                long botSeed = deckSeed * 31;
                futures.add(pool.submit(() -> new Outcome[] {
                    play(table, deckSeed, true, stackBB, handsPerLevel, mcIterations, botSeed, chipModel),
                    play(table, deckSeed, false, stackBB, handsPerLevel, mcIterations, botSeed, chipModel)
                }));
            }
            double sumIcm = 0, sumChip = 0, sumD = 0, sumD2 = 0, hands = 0;
            int itmIcm = 0, count = 0;
            for (Future<Outcome[]> f : futures) {
                Outcome[] o = f.get();
                // Différence ICM − jetons sur la paire (par bot : trois bots par groupe)
                double d = 0;
                for (Outcome x : o) {
                    sumIcm += x.icmShare();
                    sumChip += x.chipShare();
                    itmIcm += x.icmInMoney();
                    hands += x.hands();
                    d += (x.icmShare() - x.chipShare()) / 3;
                    count++;
                }
                d /= 2;
                sumD += d;
                sumD2 += d * d;
            }
            double meanD = sumD / pairs;
            double var = pairs > 1 ? (sumD2 - pairs * meanD * meanD) / (pairs - 1) : 0;
            // Deux places payées par tournoi : le reste des places payées va aux bots en jetons
            int paid = 2 * count;
            return new Summary(count, sumIcm / count / 3, sumChip / count / 3, meanD, Math.sqrt(var / pairs),
                (double) itmIcm / (3 * count), (double) (paid - itmIcm) / (3 * count), hands / count);
        } finally {
            pool.shutdownNow();
        }
    }

    public static void main(String[] args) throws Exception {
        int pairs = 200, stack = 50, level = 10, iterations = 300;
        int threads = Runtime.getRuntime().availableProcessors();
        long seed = 1;
        boolean chipModel = false;
        for (int i = 0; i < args.length; i++) {
            String v = i + 1 < args.length ? args[i + 1] : "";
            switch (args[i]) {
                case "--pairs"      -> { pairs = Integer.parseInt(v); i++; }
                case "--stack"      -> { stack = Integer.parseInt(v); i++; }
                case "--level"      -> { level = Integer.parseInt(v); i++; }
                case "--iterations" -> { iterations = Integer.parseInt(v); i++; }
                case "--seed"       -> { seed = Long.parseLong(v); i++; }
                case "--threads"    -> { threads = Integer.parseInt(v); i++; }
                case "--chip-model" -> chipModel = true;
                default -> { System.err.println("Unknown option: " + args[i]); System.exit(2); }
            }
        }
        long t0 = System.currentTimeMillis();
        Summary s = run(pairs, stack, level, iterations, seed, threads, chipModel);
        System.out.printf(Locale.ROOT, "%d sit-and-gos (6 players, %d BB, %d hands per level, %.0f hands on average)%n",
            s.tournaments(), stack, level, s.handsMean());
        System.out.printf(Locale.ROOT, (chipModel ? "Short-stack TAG (chips)" : "ICM TAG") + ": %.2f%% of the prize pool per bot, in the money %.1f%%%n",
            100 * s.icmMean(), 100 * s.icmItm());
        System.out.printf(Locale.ROOT, "Plain TAG: %.2f%% of the prize pool per bot, in the money %.1f%%%n",
            100 * s.chipMean(), 100 * s.chipItm());
        System.out.printf(Locale.ROOT, "Difference per bot: %+.2f points +/- %.2f (1 standard error), neutral = 16.67%%%n",
            100 * s.diffMean(), 100 * s.diffStdErr());
        System.out.printf(Locale.ROOT, "(%.0f s)%n", (System.currentTimeMillis() - t0) / 1000.0);
    }
}
