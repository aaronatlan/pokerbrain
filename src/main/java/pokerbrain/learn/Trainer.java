package pokerbrain.learn;

import pokerbrain.engine.PokerGame;
import pokerbrain.lab.*;
import pokerbrain.model.core.Deck;
import pokerbrain.model.game.Player;
import pokerbrain.simulator.LookupTableGenerator;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * Entraîne l'agent {@link QAgent} par « Deep Monte Carlo » :
 *   1. collecte : l'agent (ε-greedy) joue des milliers de mains contre un pool d'adversaires
 *      (bots à profil, agent adaptatif, copies figées de lui-même) sur le vrai moteur ;
 *   2. apprentissage : régression de la valeur de chaque action jouée vers le gain final
 *      de la main (perte de Huber, Adam, écrêtage du gradient) sur un tampon de rejeu ;
 *   3. évaluation régulière en arène duplicate, sans exploration, contre chaque adversaire fixe.
 *
 *   mvn -q compile exec:java -Dexec.mainClass=pokerbrain.learn.Trainer -Dexec.args="--iterations 40"
 */
public final class Trainer {

    static final String[] DEFAULT_POOL = {"tag", "fish", "lag", "adaptive", "adaptive-static", "maniac"};
    String[] opponents = DEFAULT_POOL;
    /** Critère de sélection du meilleur modèle : moyenne, ou pire adversaire (plus robuste). */
    boolean selectWorst = true;

    int iterations = 40;
    int handsPerIteration = 30_000;
    int evalHands = 8_000;
    int evalEvery = 5;
    int batch = 256;
    int epochs = 2;
    int bufferSize = 400_000;
    double lrMax = 1e-3, lrMin = 1e-4;
    double epsStart = 0.25, epsEnd = 0.03;
    int hidden = 64;
    int threads = Runtime.getRuntime().availableProcessors();
    long seed = 7;
    Path out = Paths.get("src/main/resources" + QAgent.RESOURCE);
    Path log = Paths.get("docs/qbot_training.csv");

    private final int[] table = pokerbrain.simulator.LookupTableCache.get();
    private final List<Mlp> snapshots = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        Trainer t = new Trainer();
        for (int i = 0; i < args.length; i++) {
            String v = i + 1 < args.length ? args[i + 1] : "";
            switch (args[i]) {
                case "--iterations" -> { t.iterations = Integer.parseInt(v); i++; }
                case "--hands"      -> { t.handsPerIteration = Integer.parseInt(v); i++; }
                case "--eval-hands" -> { t.evalHands = Integer.parseInt(v); i++; }
                case "--eval-every" -> { t.evalEvery = Integer.parseInt(v); i++; }
                case "--hidden"     -> { t.hidden = Integer.parseInt(v); i++; }
                case "--lr"         -> { t.lrMax = Double.parseDouble(v); t.lrMin = t.lrMax / 10; i++; }
                case "--threads"    -> { t.threads = Integer.parseInt(v); i++; }
                case "--seed"       -> { t.seed = Long.parseLong(v); i++; }
                case "--out"        -> { t.out = Paths.get(v); i++; }
                case "--log"        -> { t.log = Paths.get(v); i++; }
                case "--pool"       -> { t.opponents = v.split(","); i++; }
                case "--select"     -> { t.selectWorst = v.equals("min"); i++; }
                default -> throw new IllegalArgumentException("Option inconnue : " + args[i]);
            }
        }
        t.run();
    }

    public Mlp run() throws Exception {
        Mlp net = new Mlp(seed, Features.SIZE, hidden, hidden, DiscreteAction.COUNT);
        ArrayDeque<QAgent.Sample> buffer = new ArrayDeque<>();
        Random rng = new Random(seed);
        double best = Double.NEGATIVE_INFINITY;
        StringBuilder csv = new StringBuilder("iteration,samples,loss,grad_norm,epsilon,lr");
        for (String o : opponents) csv.append(",vs_").append(o);
        csv.append(",mean,min\n");

        for (int it = 1; it <= iterations; it++) {
            double progress = (it - 1) / (double) Math.max(1, iterations - 1);
            double eps = epsStart + (epsEnd - epsStart) * progress;
            double lr = lrMin + 0.5 * (lrMax - lrMin) * (1 + Math.cos(Math.PI * progress));
            long t0 = System.currentTimeMillis();

            List<QAgent.Sample> fresh = collect(net, eps, rng.nextLong());
            buffer.addAll(fresh);
            while (buffer.size() > bufferSize) buffer.pollFirst();

            QAgent.Sample[] data = buffer.toArray(new QAgent.Sample[0]);
            int steps = Math.max(1, epochs * fresh.size() / batch);
            double lossSum = 0, normSum = 0;
            for (int s = 0; s < steps; s++) {
                double[][] x = new double[batch][];
                double[][] y = new double[batch][DiscreteAction.COUNT];
                boolean[][] mask = new boolean[batch][DiscreteAction.COUNT];
                for (int k = 0; k < batch; k++) {
                    QAgent.Sample smp = data[rng.nextInt(data.length)];
                    x[k] = smp.features();
                    y[k][smp.action()] = smp.target();
                    mask[k][smp.action()] = true;
                }
                Mlp.StepStats st = net.trainStep(x, y, mask, lr, 1.0, 5.0, 1e-5);
                lossSum += st.loss();
                normSum += st.gradNorm();
            }
            double loss = lossSum / steps, norm = normSum / steps;
            System.out.printf(Locale.ROOT, "it %2d  %6d décisions  perte %.4f  |g| %.3f  eps %.3f  lr %.1e  (%d s)%n",
                it, fresh.size(), loss, norm, eps, lr, (System.currentTimeMillis() - t0) / 1000);

            if (it % 5 == 0 && snapshots.size() < 4) snapshots.add(net.copy());
            if (snapshots.size() == 4 && it % 5 == 0) snapshots.set(rng.nextInt(4), net.copy());

            if (it % evalEvery == 0 || it == iterations) {
                double[] r = evaluate(net, seed + it);
                double mean = Arrays.stream(r).average().orElse(0);
                StringBuilder line = new StringBuilder("  évaluation :");
                for (int o = 0; o < opponents.length; o++) line.append(String.format(Locale.ROOT, "  %s %+.1f", opponents[o], r[o]));
                System.out.println(line.append(String.format(Locale.ROOT, "  moyenne %+.1f BB/100", mean)));
                csv.append(String.format(Locale.ROOT, "%d,%d,%.5f,%.4f,%.4f,%.6f", it, fresh.size(), loss, norm, eps, lr));
                for (double v : r) csv.append(String.format(Locale.ROOT, ",%.2f", v));
                csv.append(String.format(Locale.ROOT, ",%.2f,%.2f%n", mean, Arrays.stream(r).min().orElse(0)));
                double score = selectWorst ? Arrays.stream(r).min().orElse(0) : mean;
                if (score > best) {
                    best = score;
                    Files.createDirectories(out.toAbsolutePath().getParent());
                    try (OutputStream os = Files.newOutputStream(out)) { net.save(os); }
                    System.out.println("  meilleur modèle enregistré : " + out);
                }
                Files.createDirectories(log.toAbsolutePath().getParent());
                Files.writeString(log, csv);
            }
        }
        return net;
    }

    // ── Collecte ────────────────────────────────────────────────────────────

    private List<QAgent.Sample> collect(Mlp net, double eps, long seed) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<List<QAgent.Sample>>> futures = new ArrayList<>();
            int perTable = handsPerIteration / threads;
            for (int t = 0; t < threads; t++) {
                long s = seed * 31 + t;
                futures.add(pool.submit(() -> playTable(net, eps, perTable, s)));
            }
            List<QAgent.Sample> all = new ArrayList<>();
            for (Future<List<QAgent.Sample>> f : futures) all.addAll(f.get());
            return all;
        } finally {
            pool.shutdownNow();
        }
    }

    private Arena.AgentFactory opponent(Random rng) {
        int k = rng.nextInt(opponents.length + snapshots.size());
        if (k < opponents.length) return Agents.byName(opponents[k], table, 500);
        Mlp snap = snapshots.get(k - opponents.length);
        return (id, s) -> new QAgent(id, snap, table, s, 0, null, "Q (copie)");
    }

    private List<QAgent.Sample> playTable(Mlp net, double eps, int hands, long seed) {
        Random rng = new Random(seed);
        List<QAgent.Sample> samples = new ArrayList<>();
        int played = 0;
        while (played < hands) {
            // Nouvelle table toutes les 250 mains : 2 à 4 joueurs, adversaires tirés du pool
            int size = 2 + rng.nextInt(3);
            List<Player> players = new ArrayList<>();
            Map<Player, Agent> agents = new HashMap<>();
            Player me = new Player("learner", "Q", 1000);
            players.add(me);
            agents.put(me, new QAgent("learner", net, table, rng.nextLong(), eps, samples::add, "Q"));
            for (int i = 1; i < size; i++) {
                Player p = new Player("o" + i, "O" + i, 1000);
                players.add(p);
                agents.put(p, opponent(rng).apply(p.getId(), rng.nextLong()));
            }
            Collections.shuffle(players, rng);
            PokerGame game = new PokerGame(players, 5, 10, new Deck(rng.nextLong()));
            for (int h = 0; h < 250 && played < hands; h++, played++) {
                for (Player p : players) p.setStack(1000);
                game.startNewHand();
                HandRunner.finishHand(game, agents, null);
            }
        }
        return samples;
    }

    // ── Évaluation ──────────────────────────────────────────────────────────

    double[] evaluate(Mlp net, long seed) {
        Mlp frozen = net.copy();
        Arena.AgentFactory learner = (id, s) -> new QAgent(id, frozen, table, s, 0, null, "Q");
        double[] r = new double[opponents.length];
        for (int o = 0; o < opponents.length; o++) {
            List<Arena.SeatResult> res = new Arena(List.of(learner, Agents.byName(opponents[o], table, 500)), 5, 10, 100)
                .run(evalHands, seed * 13 + o, threads);
            r[o] = res.get(0).bbPer100();
        }
        return r;
    }
}
