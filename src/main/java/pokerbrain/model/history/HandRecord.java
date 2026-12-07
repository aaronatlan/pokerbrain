package pokerbrain.model.history;

import pokerbrain.Log;
import pokerbrain.engine.PokerGame;
import pokerbrain.model.game.Action;
import pokerbrain.model.game.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Enregistreur de main en temps réel : pont entre PokerGame et Hand.Builder.
 *
 * À créer juste après game.startNewHand(). Il capture l'état initial des joueurs
 * (stack de début de main, avant les blindes), puis chaque action et le GameState
 * qui en résulte. buildHand() produit l'objet immuable à la fin de la main.
 *
 * USAGE :
 *   HandRecord recorder = new HandRecord(game, "hero-id");
 *   recorder.recordAction(game.applyAction(...));
 *   Hand hand = recorder.buildHand(game.getHandWinnings());
 */
public final class HandRecord {
  private final Hand.Builder builder;
  private final PokerGame game;
  private final List<Player> handPlayers;

  public HandRecord(PokerGame game, String heroId) {
    Objects.requireNonNull(game, "Game ne peut pas être null");
    this.game = game;
    this.builder = new Hand.Builder().heroId(heroId)
        .smallBlind(game.getSmallBlind()).bigBlind(game.getBigBlind());

    // Seuls les joueurs qui ont des cartes dans cette main sont enregistrés
    Map<Player, Integer> starting = game.getStartingStacks();
    this.handPlayers = new ArrayList<>();
    List<PlayerState> initStates = new ArrayList<>();
    for (Player player : game.getPlayers()) {
      if (starting.containsKey(player)) {
        handPlayers.add(player);
        initStates.add(PlayerState.of(player, starting.get(player)));
      }
    }
    this.builder.initialStates(initStates);
    this.builder.players(new ArrayList<>(handPlayers));
  }

  public void recordAction(Action action) {
    builder.addAction(action);
    List<PlayerState> playerStates = new ArrayList<>();
    for (Player player : handPlayers) {
      playerStates.add(PlayerState.of(player));
    }

    String currentId = null;
    if (!game.isRoundComplete() && !game.isHandOver()) {
      currentId = game.getCurrentPlayer().getId();
    }

    GameState gs = new GameState.Builder()
            .round(game.getCurrentRound())
            .board(game.getBoard())
            .totalPot(game.getTotalPot())
            .sidePots(game.getSidePots())
            .players(playerStates)
            .currentPlayerId(currentId)
            .currentBetLevel(game.getCurrentBetLevel())
            .lastAction(action)
            .build();
    builder.addGameState(gs);
    Log.debug("HandRecord", action + " | pot " + game.getTotalPot());
  }

  /**
   * Finalise la main.
   * @param winnings jetons récupérés par joueur (PokerGame.getHandWinnings())
   */
  public Hand buildHand(Map<Player, Integer> winnings) {
    builder.board(game.getBoard());
    if (winnings != null) {
      for (Map.Entry<Player, Integer> entry : winnings.entrySet()) {
        if (entry.getValue() > 0) {
          builder.addWinning(entry.getKey().getId(), entry.getValue());
        }
      }
    }
    return builder.build();
  }

  public Hand buildHand() {
    return buildHand(game.getHandWinnings());
  }
}
