package pokerbrain.lab;

import pokerbrain.engine.PokerGame;
import pokerbrain.model.game.Action;
import pokerbrain.model.game.ActionType;
import pokerbrain.model.game.Player;

import java.util.Map;
import java.util.function.Consumer;

/** Joue une main complète sur le vrai moteur, sans interface. */
public final class HandRunner {

    private HandRunner() {}

    /**
     * Joue la main déjà démarrée jusqu'au bout. Une action illégale renvoyée par un agent
     * est remplacée par check (ou fold) et comptée dans {@code illegal} (peut être null).
     */
    public static void finishHand(PokerGame game, Map<Player, Agent> agents, Map<Player, Integer> illegal) {
        finishHand(game, agents, illegal, null);
    }

    /** Même chose, en passant chaque action appliquée à {@code onAction} (pour l'enregistrer, par exemple). */
    public static void finishHand(PokerGame game, Map<Player, Agent> agents, Map<Player, Integer> illegal,
                                  Consumer<Action> onAction) {
        while (!game.isHandOver()) {
            if (game.isRoundComplete()) {
                switch (game.getCurrentRound()) {
                    case PREFLOP -> game.dealFlop();
                    case FLOP    -> game.dealTurn();
                    case TURN    -> game.dealRiver();
                    case RIVER   -> game.showdown();
                }
                continue;
            }
            Player current = game.getCurrentPlayer();
            Action a;
            try {
                a = agents.get(current).decide(game, current);
                if (!game.getValidActions().contains(a.getType())) throw new IllegalStateException();
                a = game.applyAction(a.getType(), a.getAmount());
            } catch (RuntimeException e) {
                if (illegal != null) illegal.merge(current, 1, Integer::sum);
                a = game.applyAction(game.getValidActions().contains(ActionType.CHECK) ? ActionType.CHECK : ActionType.FOLD);
            }
            if (onAction != null) onAction.accept(a);
        }
        for (Agent agent : new java.util.LinkedHashSet<>(agents.values())) {
            agent.handFinished(game);
        }
    }
}
