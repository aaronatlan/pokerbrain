package pokerbrain.lab;

import pokerbrain.engine.PokerGame;
import pokerbrain.model.core.Deck;
import pokerbrain.model.game.Player;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.BiFunction;

/**
 * Fait s'affronter des agents en partie cash (tapis remis à niveau à chaque main)
 * et mesure le gain de chacun en BB/100 avec un intervalle de confiance à 95 %.
 *
 * Plusieurs tables tournent en parallèle, chacune avec sa propre graine.
 */
public final class Arena {

    /** Fabrique un agent pour un siège : (identifiant du joueur, graine) -> agent. */
    public interface AgentFactory extends BiFunction<String, Long, Agent> {}

    public record SeatResult(String name, long hands, double bbPer100, double ci95, long illegalActions) {
        @Override
        public String toString() {
            String base = String.format("%-22s %+9.2f BB/100  ± %6.2f  (%d mains)", name, bbPer100, ci95, hands);
            return illegalActions > 0 ? base + "  [" + illegalActions + " actions illégales corrigées]" : base;
        }
    }

    private final List<AgentFactory> seats;
    private final int smallBlind;
    private final int bigBlind;
    private final int stackInBB;
    private boolean duplicate = true;

    public Arena(List<AgentFactory> seats, int smallBlind, int bigBlind, int stackInBB) {
        if (seats.size() < 2 || seats.size() > 8) {
            throw new IllegalArgumentException("Entre 2 et 8 joueurs");
        }
        this.seats = List.copyOf(seats);
        this.smallBlind = smallBlind;
        this.bigBlind = bigBlind;
        this.stackInBB = stackInBB;
    }

    /**
     * Mode duplicate (par défaut) : chaque donne est rejouée autant de fois qu'il y a de joueurs,
     * en faisant tourner les agents d'un siège à chaque fois. Tous reçoivent donc les mêmes cartes
     * aux mêmes places, ce qui retire l'essentiel de la chance. L'intervalle de confiance est
     * calculé sur les groupes de donnes, qui sont indépendants entre eux.
     */
    public Arena duplicate(boolean enabled) {
        this.duplicate = enabled;
        return this;
    }

    public List<SeatResult> run(int hands, long seed, int threads) {
        int tables = Math.max(1, Math.min(threads, hands));
        ExecutorService pool = Executors.newFixedThreadPool(tables, r -> {
            Thread t = new Thread(r, "arena");
            t.setDaemon(true);
            return t;
        });
        try {
            List<Future<double[][]>> futures = new ArrayList<>();
            for (int t = 0; t < tables; t++) {
                int n = hands / tables + (t < hands % tables ? 1 : 0);
                long tableSeed = seed * 1_000_003L + t;
                futures.add(pool.submit(() -> duplicate ? runDuplicate(n, tableSeed) : runTable(n, tableSeed)));
            }
            // Par siège : somme, somme des carrés, nombre de mains, actions illégales
            double[][] acc = new double[seats.size()][4];
            for (Future<double[][]> f : futures) {
                double[][] r = f.get();
                for (int i = 0; i < seats.size(); i++) {
                    for (int k = 0; k < 4; k++) acc[i][k] += r[i][k];
                }
            }
            List<SeatResult> out = new ArrayList<>();
            for (int i = 0; i < seats.size(); i++) {
                // acc[i][2] = nombre d'échantillons indépendants, chacun couvrant handsPerSample mains
                double n = acc[i][2];
                int perSample = duplicate ? seats.size() : 1;
                double mean = acc[i][0] / n;
                double var = Math.max(0, acc[i][1] / n - mean * mean) * n / Math.max(1, n - 1);
                double ci = 1.96 * Math.sqrt(var / n);
                out.add(new SeatResult(seatName(i), (long) n * perSample, mean / perSample * 100,
                    ci / perSample * 100, (long) acc[i][3]));
            }
            return out;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        } finally {
            pool.shutdownNow();
        }
    }

    private String seatName(int i) {
        return seats.get(i).apply("probe-" + i, 0L).name() + " #" + (i + 1);
    }

    // Duplicate : pour chaque donne, une main par rotation des agents. Un échantillon = une donne.
    private double[][] runDuplicate(int deals, long seed) {
        int n = seats.size();
        List<Agent> agents = new ArrayList<>();
        for (int i = 0; i < n; i++) agents.add(seats.get(i).apply("s" + i, seed * 31 + i));
        double[][] acc = new double[n][4];
        Random deckSeeds = new Random(seed);
        int groups = Math.max(1, deals / n);
        for (int d = 0; d < groups; d++) {
            long deckSeed = deckSeeds.nextLong();
            double[] groupNet = new double[n];
            for (int r = 0; r < n; r++) {
                List<Player> players = new ArrayList<>();
                Map<Player, Agent> bySeat = new HashMap<>();
                Map<Player, Integer> agentOf = new HashMap<>();
                for (int s = 0; s < n; s++) {
                    int a = (s + r) % n;
                    Player p = new Player("s" + a, "Siège " + (s + 1), stackInBB * bigBlind);
                    players.add(p);
                    bySeat.put(p, agents.get(a));
                    agentOf.put(p, a);
                }
                PokerGame game = new PokerGame(players, smallBlind, bigBlind, new Deck(deckSeed));
                game.startNewHand();
                Map<Player, Integer> illegal = new HashMap<>();
                HandRunner.finishHand(game, bySeat, illegal);
                for (Player p : players) {
                    int a = agentOf.get(p);
                    groupNet[a] += (p.getStack() - stackInBB * bigBlind) / (double) bigBlind;
                    acc[a][3] += illegal.getOrDefault(p, 0);
                }
            }
            for (int a = 0; a < n; a++) {
                acc[a][0] += groupNet[a];
                acc[a][1] += groupNet[a] * groupNet[a];
                acc[a][2] += 1;
            }
        }
        return acc;
    }

    // Gains en BB de chaque siège, main par main
    private double[][] runTable(int hands, long seed) {
        List<Player> players = new ArrayList<>();
        Map<Player, Agent> agents = new HashMap<>();
        for (int i = 0; i < seats.size(); i++) {
            Player p = new Player("s" + i, "Siège " + (i + 1), stackInBB * bigBlind);
            players.add(p);
            agents.put(p, seats.get(i).apply(p.getId(), seed * 31 + i));
        }
        PokerGame game = new PokerGame(players, smallBlind, bigBlind, new Deck(seed));
        double[][] acc = new double[seats.size()][4];
        for (int h = 0; h < hands; h++) {
            for (Player p : players) p.setStack(stackInBB * bigBlind);
            game.startNewHand();
            Map<Player, Integer> illegal = new HashMap<>();
            HandRunner.finishHand(game, agents, illegal);
            for (int i = 0; i < players.size(); i++) {
                double net = (players.get(i).getStack() - stackInBB * bigBlind) / (double) bigBlind;
                acc[i][0] += net;
                acc[i][1] += net * net;
                acc[i][2] += 1;
                acc[i][3] += illegal.getOrDefault(players.get(i), 0);
            }
        }
        return acc;
    }
}
