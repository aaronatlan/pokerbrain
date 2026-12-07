package pokerbrain;

import org.junit.jupiter.api.Test;
import pokerbrain.bot.Bot;
import pokerbrain.bot.BotProfile;
import pokerbrain.bot.BotProfileFactory;
import pokerbrain.engine.PokerGame;
import pokerbrain.model.core.Deck;
import pokerbrain.model.game.*;
import pokerbrain.simulator.LookupTableGenerator;
import pokerbrain.simulator.MonteCarloEngine;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Des bots jouent entre eux sur le vrai moteur : aucune action illégale, jetons conservés.
 */
public class BotSimulationTest {

    @Test
    void botsOnlyPlayLegalActions() {
        int[] table = LookupTableGenerator.generate();
        BotProfile[] profiles = {
            BotProfileFactory.createTightAggressive(),
            BotProfileFactory.createCallingStation(),
            BotProfileFactory.createLooseAggressive()
        };
        Random rng = new Random(3);
        for (int t = 0; t < 6; t++) {
            int n = 2 + rng.nextInt(5);
            List<Player> players = new ArrayList<>();
            Map<Player, Bot> bots = new HashMap<>();
            for (int i = 0; i < n; i++) {
                Player p = new Player("b" + i, "B" + i, 200 + rng.nextInt(800));
                players.add(p);
                bots.put(p, new Bot(p.getId(), profiles[i % 3], new MonteCarloEngine(table)));
            }
            int total = players.stream().mapToInt(Player::getStack).sum();
            PokerGame game = new PokerGame(players, 5, 10, new Deck(rng.nextLong()));

            for (int h = 0; h < 25; h++) {
                if (players.stream().filter(p -> p.getStack() > 0).count() < 2) break;
                game.startNewHand();
                while (!game.isHandOver()) {
                    if (game.isRoundComplete()) {
                        switch (game.getCurrentRound()) {
                            case PREFLOP -> game.dealFlop();
                            case FLOP -> game.dealTurn();
                            case TURN -> game.dealRiver();
                            case RIVER -> game.showdown();
                        }
                        continue;
                    }
                    Player cur = game.getCurrentPlayer();
                    int opp = (int) players.stream()
                        .filter(p -> p != cur && !p.isFolded() && !p.isOut()).count();
                    List<ActionType> valid = game.getValidActions();
                    Action a = bots.get(cur).decide(game.getCurrentRound(), cur, game.getBoard(),
                        game.getTotalPot(), game.getCurrentBetLevel(), 10, valid, opp, game.getMinRaiseTo());
                    assertTrue(valid.contains(a.getType()), a + " hors de " + valid);
                    assertDoesNotThrow(() -> game.applyAction(a.getType(), a.getAmount()), a::toString);
                }
                assertEquals(total, players.stream().mapToInt(Player::getStack).sum());
            }
        }
    }
}
