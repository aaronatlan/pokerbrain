package pokerbrain.bot;

import pokerbrain.engine.PokerGame;
import pokerbrain.engine.Tournament;

import java.util.function.Supplier;

/**
 * Ce qu'un bot doit voir pour jouer en ICM pendant un tournoi : la partie en cours
 * (tapis de toute la table) et le tournoi (structure des prix, joueurs restants).
 *
 * @param game       la partie, lue au moment de la décision
 * @param tournament le tournoi en cours
 * @param chipModel  true pour remplacer l'ICM par l'espérance en jetons (même logique de jeu) :
 *                   sert seulement à mesurer ce que l'ICM apporte
 */
public record IcmContext(Supplier<PokerGame> game, Tournament tournament, boolean chipModel) {

    public IcmContext {
        if (game == null || tournament == null) throw new IllegalArgumentException("ICM context incomplet");
    }

    public IcmContext(Supplier<PokerGame> game, Tournament tournament) {
        this(game, tournament, false);
    }
}
