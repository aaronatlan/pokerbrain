package pokerbrain.lab;

import pokerbrain.engine.PokerGame;
import pokerbrain.model.game.*;
import pokerbrain.solver.HandClass;
import pokerbrain.solver.PushFoldSolver;

import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Joue l'équilibre push/fold en tête-à-tête quand les tapis sont courts
 * (au plus {@link #MAX_STACK_BB} grosses blindes effectives) :
 * en petite blinde, tapis ou couché ; en grosse blinde face à un tapis, paie ou se couche.
 * Face à une relance qui n'est pas un tapis (hors du modèle), il relance à tapis avec sa range
 * de call et se couche sinon.
 * Dans tous les autres cas, il délègue à un autre agent.
 */
public final class PushFoldAgent implements Agent {

    public static final double MAX_STACK_BB = 20;

    private static final Map<Double, PushFoldSolver.Strategy> CACHE = new ConcurrentHashMap<>();
    private static volatile PushFoldSolver solver;

    private final Agent fallback;
    private final SplittableRandom rng;

    public PushFoldAgent(Agent fallback, long seed) {
        this.fallback = fallback;
        this.rng = new SplittableRandom(seed);
    }

    @Override
    public String name() {
        return "Push/fold Nash";
    }

    /** Stratégie d'équilibre pour un tapis effectif, arrondi à la demi-blinde (mise en cache). */
    public static PushFoldSolver.Strategy strategy(double stackBB) {
        double key = Math.max(1, Math.round(stackBB * 2) / 2.0);
        return CACHE.computeIfAbsent(key, s -> {
            if (solver == null) solver = new PushFoldSolver();
            return solver.solve(s, 2000);
        });
    }

    @Override
    public Action decide(PokerGame game, Player me) {
        List<Player> inHand = game.getStartingStacks().keySet().stream().toList();
        if (inHand.size() != 2 || game.getCurrentRound() != BettingRound.PREFLOP) {
            return fallback.decide(game, me);
        }
        double effective = game.getStartingStacks().values().stream().mapToInt(Integer::intValue).min().orElse(0)
            / (double) game.getBigBlind();
        if (effective > MAX_STACK_BB) {
            return fallback.decide(game, me);
        }
        PushFoldSolver.Strategy s = strategy(effective);
        List<ActionType> valid = game.getValidActions();
        int hand = HandClass.of(me.getHoleCards().get(0), me.getHoleCards().get(1));
        int toCall = game.getCallAmount();
        boolean facingShove = toCall > 0 && game.getCurrentBetLevel() > game.getBigBlind();

        if (!facingShove && toCall > 0) {
            // Petite blinde, premier à parler
            return rng.nextDouble() < s.push()[hand] ? shove(me, valid) : new Action(me, ActionType.FOLD, BettingRound.PREFLOP);
        }
        if (facingShove) {
            if (rng.nextDouble() >= s.call()[hand]) {
                return new Action(me, ActionType.FOLD, BettingRound.PREFLOP);
            }
            Player opponent = inHand.get(0) == me ? inHand.get(1) : inHand.get(0);
            if (opponent.isAllIn() && valid.contains(ActionType.CALL)) {
                return new Action(me, ActionType.CALL, toCall, BettingRound.PREFLOP);
            }
            // Relance qui n'est pas un tapis : hors du modèle, on la traite comme un tapis
            // (heuristique) en relançant à tapis avec la range de call.
            return shove(me, valid);
        }
        // La SB a seulement complété : situation hors du modèle
        return fallback.decide(game, me);
    }

    private static Action shove(Player me, List<ActionType> valid) {
        if (valid.contains(ActionType.ALL_IN)) return new Action(me, ActionType.ALL_IN, me.getStack(), BettingRound.PREFLOP);
        return new Action(me, ActionType.CALL, me.getStack(), BettingRound.PREFLOP);
    }
}
