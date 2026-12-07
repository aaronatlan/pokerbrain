package pokerbrain.learn;

import pokerbrain.engine.PokerGame;
import pokerbrain.lab.Agent;
import pokerbrain.lab.OpponentModel;
import pokerbrain.model.game.Action;
import pokerbrain.model.game.Player;
import pokerbrain.solver.PreflopEquity;
import pokerbrain.solver.RangeEquity;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.function.Consumer;

/**
 * Agent dont les décisions viennent d'un réseau qui estime, pour chaque action discrète,
 * le gain final de la main en BB (méthode « Deep Monte Carlo » : la cible d'apprentissage
 * est simplement le résultat de la main, sans bootstrap).
 *
 * En entraînement, il explore (ε-greedy) et envoie en fin de main chaque décision prise
 * avec le gain obtenu ; en jeu, il prend l'action de plus grande valeur estimée.
 */
public final class QAgent implements Agent {

    /** Une décision et son résultat : la cible d'entraînement de la sortie {@code action}. */
    public record Sample(double[] features, int action, double target) {}

    /** Les gains (en BB) sont divisés par cette échelle pour l'entraînement. */
    public static final double RETURN_SCALE = 10;

    public static final String RESOURCE = "/pokerbrain/learn/qbot.bin";

    private final String selfId;
    private final Mlp net;
    private final double epsilon;
    private final SplittableRandom rng;
    private final OpponentModel model;
    private final RangeEquity rangeEquity;
    private final PreflopEquity preflop = PreflopEquity.load();
    private final Consumer<Sample> sink;
    private final String name;
    private final List<double[]> pendingFeatures = new ArrayList<>();
    private final List<Integer> pendingActions = new ArrayList<>();

    public QAgent(String selfId, Mlp net, int[] lookupTable, long seed, double epsilon,
                  Consumer<Sample> sink, String name) {
        this.selfId = selfId;
        this.net = net;
        this.epsilon = epsilon;
        this.rng = new SplittableRandom(seed);
        this.model = new OpponentModel(selfId);
        this.rangeEquity = new RangeEquity(lookupTable, seed ^ 0xABCDEFL);
        this.sink = sink;
        this.name = name;
    }

    /** Réseau entraîné livré avec l'application. */
    public static Mlp bundledNetwork() {
        try (InputStream in = QAgent.class.getResourceAsStream(RESOURCE)) {
            if (in == null) throw new IllegalStateException("Ressource manquante : " + RESOURCE);
            return Mlp.load(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public Action decide(PokerGame game, Player me) {
        double[] f = Features.encode(game, me, model, rangeEquity, preflop);
        boolean[] legal = DiscreteAction.legal(game, me);
        int choice;
        if (epsilon > 0 && rng.nextDouble() < epsilon) {
            choice = randomLegal(legal);
        } else {
            double[] q = net.predict(f);
            choice = -1;
            for (int a = 0; a < q.length; a++) {
                if (legal[a] && (choice < 0 || q[a] > q[choice])) choice = a;
            }
        }
        if (sink != null) {
            pendingFeatures.add(f);
            pendingActions.add(choice);
        }
        return DiscreteAction.values()[choice].toAction(game, me);
    }

    private int randomLegal(boolean[] legal) {
        int count = 0;
        for (boolean b : legal) if (b) count++;
        int k = rng.nextInt(count);
        for (int a = 0; a < legal.length; a++) if (legal[a] && k-- == 0) return a;
        throw new IllegalStateException();
    }

    @Override
    public void handFinished(PokerGame game) {
        model.record(game);
        if (sink == null || pendingFeatures.isEmpty()) return;
        Player me = null;
        for (Player p : game.getStartingStacks().keySet()) if (p.getId().equals(selfId)) me = p;
        if (me != null) {
            double net = (me.getStack() - game.getStartingStacks().get(me)) / (double) game.getBigBlind();
            double target = Math.max(-10, Math.min(10, net / RETURN_SCALE));
            for (int i = 0; i < pendingFeatures.size(); i++) {
                sink.accept(new Sample(pendingFeatures.get(i), pendingActions.get(i), target));
            }
        }
        pendingFeatures.clear();
        pendingActions.clear();
    }
}
