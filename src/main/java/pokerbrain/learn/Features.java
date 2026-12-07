package pokerbrain.learn;

import pokerbrain.engine.PokerGame;
import pokerbrain.lab.OpponentModel;
import pokerbrain.model.game.*;
import pokerbrain.solver.HandClass;
import pokerbrain.solver.PreflopEquity;
import pokerbrain.solver.RangeEquity;

import java.util.*;

/**
 * Encodage d'une situation de jeu en vecteur de nombres, tous ramenés à peu près entre 0 et 1.
 * Ne contient que ce qu'un joueur peut voir : ses cartes, le board, les mises, les statistiques
 * observées sur les adversaires.
 */
public final class Features {

    public static final String[] NAMES = {
        "preflop", "flop", "turn", "river",
        "force préflop (équité contre une main au hasard)",
        "équité contre les ranges estimées",
        "cote du pot (à payer / (pot + à payer))",
        "pot / (pot + tapis)",
        "tapis / 100 BB",
        "adversaires encore en jeu / 7",
        "position : blindes", "position : début", "position : fin (CO, BTN)",
        "relances dans le tour / 3",
        "j'ai relancé préflop",
        "VPIP moyen des adversaires",
        "fold face à une mise moyen des adversaires",
        "agression moyenne des adversaires / 4",
        "agression du dernier relanceur / 4",
        "taille de l'échantillon d'observation / 200",
    };
    public static final int SIZE = NAMES.length;

    private static final int EQUITY_ITERATIONS = 300;

    private Features() {}

    public static double[] encode(PokerGame game, Player me, OpponentModel model,
                                  RangeEquity rangeEquity, PreflopEquity preflop) {
        double[] f = new double[SIZE];
        BettingRound round = game.getCurrentRound();
        f[round.ordinal()] = 1;

        List<pokerbrain.model.core.Card> hole = me.getHoleCards();
        f[4] = preflop.vsRandom(HandClass.of(hole.get(0), hole.get(1)));

        List<Player> opponents = new ArrayList<>();
        for (Player p : game.getStartingStacks().keySet()) {
            if (p != me && !p.isFolded() && !p.isOut()) opponents.add(p);
        }
        Set<String> preflopRaisers = new HashSet<>();
        int raisesThisRound = 0;
        Player lastAggressor = null;
        for (Action a : game.getHandHistory()) {
            boolean aggressive = a.getType() == ActionType.BET || a.getType() == ActionType.RAISE
                || a.getType() == ActionType.ALL_IN;
            if (aggressive && a.getRound() == BettingRound.PREFLOP) preflopRaisers.add(a.getPlayer().getId());
            if (aggressive && a.getRound() == round) { raisesThisRound++; lastAggressor = a.getPlayer(); }
        }

        List<double[]> ranges = new ArrayList<>();
        double vpip = 0, fold = 0, af = 0;
        int minHands = Integer.MAX_VALUE;
        for (Player o : opponents) {
            OpponentModel.Stats s = model.of(o.getId());
            double width = preflopRaisers.contains(o.getId()) ? s.pfr() : s.vpip();
            ranges.add(preflop.topRange(Math.max(0.05, Math.min(1, width))));
            vpip += s.vpip(); fold += s.foldToBet(); af += s.aggression();
            minHands = Math.min(minHands, s.hands());
        }
        int nOpp = Math.max(1, opponents.size());
        f[5] = opponents.isEmpty() ? 1 : rangeEquity.equity(hole, game.getBoard(), ranges, EQUITY_ITERATIONS);

        int toCall = game.getCallAmount(), pot = game.getTotalPot(), stack = me.getStack();
        int bb = game.getBigBlind();
        f[6] = toCall / (double) Math.max(1, pot + toCall);
        f[7] = pot / (double) Math.max(1, pot + stack);
        f[8] = Math.min(2, stack / (100.0 * bb));
        f[9] = opponents.size() / 7.0;

        Position pos = me.getPosition();
        if (pos == Position.SB || pos == Position.BB) f[10] = 1;
        else if (pos == Position.CO || pos == Position.BTN) f[12] = 1;
        else f[11] = 1;

        f[13] = Math.min(1, raisesThisRound / 3.0);
        f[14] = preflopRaisers.contains(me.getId()) ? 1 : 0;
        f[15] = vpip / nOpp;
        f[16] = fold / nOpp;
        f[17] = Math.min(2, af / nOpp / 4);
        f[18] = lastAggressor != null && lastAggressor != me
            ? Math.min(2, model.of(lastAggressor.getId()).aggression() / 4) : 0;
        f[19] = opponents.isEmpty() ? 0 : Math.min(1, minHands / 200.0);
        return f;
    }
}
