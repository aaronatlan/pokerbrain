package pokerbrain.lab;

import pokerbrain.engine.PokerGame;
import pokerbrain.model.game.Action;
import pokerbrain.model.game.Player;

/**
 * Tout ce qui sait jouer un coup : un bot à profil, une stratégie calculée par un solveur, etc.
 * L'agent ne voit que ce qu'un joueur verrait (ses cartes, le board, les mises).
 */
public interface Agent {

    String name();

    Action decide(PokerGame game, Player me);

    /**
     * Appelé en fin de main avec la partie encore dans son état final
     * (historique des actions, board), pour les agents qui apprennent de leurs adversaires.
     */
    default void handFinished(PokerGame game) {}
}
