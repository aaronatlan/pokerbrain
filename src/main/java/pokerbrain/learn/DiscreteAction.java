package pokerbrain.learn;

import pokerbrain.engine.PokerGame;
import pokerbrain.model.game.*;

import java.util.List;

/** Les cinq actions entre lesquelles l'agent appris choisit, traduites en actions légales du moteur. */
public enum DiscreteAction {
    FOLD, CHECK_CALL, HALF_POT, POT, ALL_IN;

    public static final int COUNT = values().length;

    /** Actions disponibles et utiles (se coucher quand on peut checker est exclu, ainsi que les doublons). */
    public static boolean[] legal(PokerGame game, Player me) {
        List<ActionType> valid = game.getValidActions();
        int toCall = game.getCallAmount();
        boolean[] ok = new boolean[COUNT];
        ok[FOLD.ordinal()] = valid.contains(ActionType.FOLD) && toCall > 0;
        ok[CHECK_CALL.ordinal()] = valid.contains(ActionType.CHECK) || valid.contains(ActionType.CALL);
        boolean canBet = valid.contains(ActionType.BET) || valid.contains(ActionType.RAISE);
        ok[HALF_POT.ordinal()] = canBet && !isAllInSized(game, me, 0.5);
        ok[POT.ordinal()] = canBet && !isAllInSized(game, me, 1.0);
        ok[ALL_IN.ordinal()] = valid.contains(ActionType.ALL_IN);
        if (!ok[CHECK_CALL.ordinal()] && !ok[FOLD.ordinal()] && !ok[ALL_IN.ordinal()]) ok[FOLD.ordinal()] = true;
        return ok;
    }

    public Action toAction(PokerGame game, Player me) {
        BettingRound r = game.getCurrentRound();
        List<ActionType> valid = game.getValidActions();
        return switch (this) {
            case FOLD -> new Action(me, ActionType.FOLD, r);
            case CHECK_CALL -> valid.contains(ActionType.CHECK)
                ? new Action(me, ActionType.CHECK, r)
                : new Action(me, ActionType.CALL, game.getCallAmount(), r);
            case HALF_POT -> sized(game, me, 0.5);
            case POT -> sized(game, me, 1.0);
            case ALL_IN -> new Action(me, ActionType.ALL_IN, me.getStack(), r);
        };
    }

    // Mise : fraction du pot. Relance : niveau actuel + fraction du pot après avoir payé.
    private static int target(PokerGame game, double fraction) {
        int pot = game.getTotalPot(), toCall = game.getCallAmount(), bb = game.getBigBlind();
        if (game.getCurrentBetLevel() == 0) return Math.max(bb, (int) Math.round(fraction * pot));
        int to = game.getCurrentBetLevel() + (int) Math.round(fraction * (pot + toCall));
        return Math.max(game.getMinRaiseTo(), to);
    }

    private static boolean isAllInSized(PokerGame game, Player me, double fraction) {
        int t = target(game, fraction);
        int added = game.getCurrentBetLevel() == 0 ? t : t - game.getContribution(me);
        return added >= me.getStack();
    }

    private static Action sized(PokerGame game, Player me, double fraction) {
        BettingRound r = game.getCurrentRound();
        int t = target(game, fraction);
        return game.getCurrentBetLevel() == 0
            ? new Action(me, ActionType.BET, t, r)
            : new Action(me, ActionType.RAISE, t, r);
    }
}
