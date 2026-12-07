package pokerbrain.lab;

import pokerbrain.engine.PokerGame;
import pokerbrain.model.game.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Statistiques observées sur chaque adversaire, main après main, à partir des seules
 * actions publiques. Les taux sont lissés vers une valeur a priori tant que l'échantillon
 * est petit (moyenne bayésienne avec {@link #PRIOR_WEIGHT} observations fictives).
 */
public final class OpponentModel {

    static final double PRIOR_WEIGHT = 10;

    public static final class Stats {
        int hands, vpip, pfr;
        int facedBet, foldedToBet;
        int aggressive, passive;

        public int hands() { return hands; }
        public double vpip()      { return smooth(vpip, hands, 0.30); }
        public double pfr()       { return smooth(pfr, hands, 0.15); }
        public double foldToBet() { return smooth(foldedToBet, facedBet, 0.45); }
        /** Facteur d'agression postflop : (mises + relances) / calls. */
        public double aggression() { return (aggressive + 1.0) / (passive + 1.0); }

        private static double smooth(int k, int n, double prior) {
            return (k + PRIOR_WEIGHT * prior) / (n + PRIOR_WEIGHT);
        }

        @Override
        public String toString() {
            return String.format("%d mains, VPIP %.0f%%, PFR %.0f%%, fold/mise %.0f%%, AF %.1f",
                hands, 100 * vpip(), 100 * pfr(), 100 * foldToBet(), aggression());
        }
    }

    private final String selfId;
    private final Map<String, Stats> stats = new HashMap<>();

    public OpponentModel(String selfId) {
        this.selfId = selfId;
    }

    public Stats of(String playerId) {
        return stats.computeIfAbsent(playerId, k -> new Stats());
    }

    /** Met à jour les statistiques avec une main terminée. */
    public void record(PokerGame game) {
        List<Action> history = game.getHandHistory();
        for (Player p : game.getStartingStacks().keySet()) {
            if (!p.getId().equals(selfId)) of(p.getId()).hands++;
        }
        Map<String, Boolean> vp = new HashMap<>(), pr = new HashMap<>();
        BettingRound round = null;
        boolean betInRound = false;
        for (Action a : history) {
            if (a.getRound() != round) {
                round = a.getRound();
                betInRound = false;
            }
            String id = a.getPlayer().getId();
            ActionType t = a.getType();
            boolean aggressive = t == ActionType.BET || t == ActionType.RAISE || t == ActionType.ALL_IN;
            if (!id.equals(selfId)) {
                Stats s = of(id);
                if (round == BettingRound.PREFLOP) {
                    if (aggressive || t == ActionType.CALL) vp.put(id, true);
                    if (aggressive) pr.put(id, true);
                } else {
                    if (betInRound) {
                        s.facedBet++;
                        if (t == ActionType.FOLD) s.foldedToBet++;
                    }
                    if (aggressive) s.aggressive++;
                    if (t == ActionType.CALL) s.passive++;
                }
            }
            if (aggressive) betInRound = true;
        }
        vp.keySet().forEach(id -> of(id).vpip++);
        pr.keySet().forEach(id -> of(id).pfr++);
    }
}
