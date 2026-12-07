package pokerbrain.lab;

import pokerbrain.learn.DiscreteAction;
import pokerbrain.model.game.Action;
import pokerbrain.model.game.Player;
import pokerbrain.engine.PokerGame;

/**
 * Référence naïve : mise ou relance la taille du pot à chaque décision, sans regarder ses cartes.
 * Sert à mesurer à quel point les bots à profil sont exploitables par une agression aveugle,
 * et donc à donner un point de comparaison aux agents appris.
 */
public final class ManiacAgent implements Agent {

    @Override
    public String name() {
        return "Maniac";
    }

    @Override
    public Action decide(PokerGame game, Player me) {
        boolean[] legal = DiscreteAction.legal(game, me);
        for (DiscreteAction a : new DiscreteAction[] {DiscreteAction.POT, DiscreteAction.HALF_POT,
                DiscreteAction.ALL_IN, DiscreteAction.CHECK_CALL}) {
            if (legal[a.ordinal()]) return a.toAction(game, me);
        }
        return DiscreteAction.FOLD.toAction(game, me);
    }
}
