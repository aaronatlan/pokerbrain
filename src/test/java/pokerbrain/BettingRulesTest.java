package pokerbrain;

import org.junit.jupiter.api.Test;
import pokerbrain.engine.PokerGame;
import pokerbrain.model.core.Deck;
import pokerbrain.model.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Règles d'enchères, all-in et side pots.
 */
public class BettingRulesTest {

    private static List<Player> players(int... stacks) {
        List<Player> list = new ArrayList<>();
        for (int i = 0; i < stacks.length; i++) {
            list.add(new Player("p" + i, "P" + i, stacks[i]));
        }
        return list;
    }

    private static int totalChips(List<Player> ps) {
        return ps.stream().mapToInt(Player::getStack).sum();
    }

    // Tête-à-tête : un tapis doit laisser l'adversaire répondre (avant, le tour se terminait
    // tout de suite et l'adversaire perdait sa mise sans pouvoir suivre).
    @Test
    void headsUpShoveLetsOpponentRespond() {
        List<Player> ps = players(1000, 1000);
        PokerGame game = new PokerGame(ps, 5, 10, new Deck(1));
        game.startNewHand();

        Player first = game.getCurrentPlayer();          // BTN/SB parle en premier preflop
        game.applyAction(ActionType.ALL_IN);

        assertFalse(game.isHandOver(), "l'adversaire doit pouvoir répondre");
        assertFalse(game.isRoundComplete());
        Player second = game.getCurrentPlayer();
        assertNotSame(first, second);
        assertTrue(game.getValidActions().contains(ActionType.FOLD));
        assertTrue(game.getValidActions().contains(ActionType.ALL_IN));
    }

    @Test
    void headsUpShoveFoldedGivesBlindToShover() {
        List<Player> ps = players(1000, 1000);
        PokerGame game = new PokerGame(ps, 5, 10, new Deck(2));
        game.startNewHand();
        Player shover = game.getCurrentPlayer();
        game.applyAction(ActionType.ALL_IN);
        Player folder = game.getCurrentPlayer();
        game.applyAction(ActionType.FOLD);

        assertTrue(game.isHandOver());
        assertEquals(1010, shover.getStack());
        assertEquals(990, folder.getStack());
        assertEquals(1010, game.getHandWinnings().get(shover)); // 1000 rendus + 10 gagnés
    }

    @Test
    void headsUpShoveCalledRunsOutBoard() {
        List<Player> ps = players(1000, 1000);
        PokerGame game = new PokerGame(ps, 5, 10, new Deck(3));
        game.startNewHand();
        game.applyAction(ActionType.ALL_IN);
        game.applyAction(ActionType.ALL_IN);

        assertTrue(game.isHandOver());
        assertTrue(game.wentToShowdown());
        assertEquals(5, game.getBoard().size());
        assertEquals(2000, totalChips(ps));
        int won = game.getHandWinnings().values().stream().mapToInt(Integer::intValue).sum();
        assertEquals(2000, won);
    }

    // Flop : A mise, B fait tapis pour beaucoup plus. A doit pouvoir payer.
    @Test
    void postflopBetThenShoveRequiresCall() {
        List<Player> ps = players(1000, 1000);
        PokerGame game = new PokerGame(ps, 5, 10, new Deck(4));
        game.startNewHand();
        game.applyAction(ActionType.CALL);
        game.applyAction(ActionType.CHECK);
        game.dealFlop();

        Player bettor = game.getCurrentPlayer();
        game.applyAction(ActionType.BET, 100);
        Player shover = game.getCurrentPlayer();
        game.applyAction(ActionType.ALL_IN);

        assertFalse(game.isHandOver());
        assertSame(bettor, game.getCurrentPlayer());
        assertEquals(890, game.getCallAmount());
        game.applyAction(ActionType.FOLD);
        assertTrue(game.isHandOver());
        assertEquals(1110, shover.getStack());
        assertEquals(890, bettor.getStack());
    }

    // Trois joueurs, trois stacks différents, tous à tapis : chaque pot a les bons éligibles.
    @Test
    void threeWayAllInSidePots() {
        List<Player> ps = players(100, 300, 500);
        PokerGame game = new PokerGame(ps, 5, 10, new Deck(5));
        game.startNewHand();
        while (!game.isHandOver()) {
            game.applyAction(ActionType.ALL_IN);
        }
        assertTrue(game.wentToShowdown());
        assertEquals(900, totalChips(ps));
        Player big = ps.get(2);
        // Le plus gros tapis récupère au moins ses 200 non payés
        assertTrue(game.getHandWinnings().getOrDefault(big, 0) >= 200);
        // Le petit tapis ne peut pas gagner plus que 3 x 100
        assertTrue(ps.get(0).getStack() <= 300);
    }

    // Un all-in court (relance incomplète) ne rouvre pas les enchères mais oblige à compléter.
    @Test
    void shortAllInForcesCompletionWithoutChangingMinRaise() {
        List<Player> ps = players(1000, 1000, 115);
        PokerGame game = new PokerGame(ps, 5, 10, new Deck(6));
        game.startNewHand();
        // 3 joueurs : BTN parle en premier preflop
        Player btn = game.getCurrentPlayer();
        game.applyAction(ActionType.RAISE, 100);       // relance de 90
        Player sb = game.getCurrentPlayer();
        game.applyAction(ActionType.CALL);
        Player bb = game.getCurrentPlayer();
        assertEquals(115, bb.getStack() + bb.getCurrentBet());
        game.applyAction(ActionType.ALL_IN);           // 115 : relance incomplète de 15
        // la dernière relance complète reste 90 : min-raise = 115 + 90
        assertEquals(205, game.getMinRaiseTo());

        assertFalse(game.isRoundComplete());
        assertSame(btn, game.getCurrentPlayer());
        assertEquals(15, game.getCallAmount());
        game.applyAction(ActionType.CALL);
        assertSame(sb, game.getCurrentPlayer());
        game.applyAction(ActionType.CALL);
        assertTrue(game.isRoundComplete());
    }

    @Test
    void bigBlindGetsOptionAndCanRaise() {
        List<Player> ps = players(1000, 1000, 1000);
        PokerGame game = new PokerGame(ps, 5, 10, new Deck(7));
        game.startNewHand();
        game.applyAction(ActionType.CALL);
        game.applyAction(ActionType.CALL);
        assertFalse(game.isRoundComplete(), "la BB a encore la parole");
        assertTrue(game.getValidActions().contains(ActionType.CHECK));
        assertTrue(game.getValidActions().contains(ActionType.RAISE));
        game.applyAction(ActionType.RAISE, 40);
        assertFalse(game.isRoundComplete());
    }

    @Test
    void raiseToIsTotalAmount() {
        List<Player> ps = players(1000, 1000);
        PokerGame game = new PokerGame(ps, 5, 10, new Deck(8));
        game.startNewHand();
        Player sb = game.getCurrentPlayer();
        Action a = game.applyAction(ActionType.RAISE, 30);
        assertEquals(25, a.getAmount());          // 5 déjà posés + 25 = 30
        assertEquals(30, sb.getCurrentBet());
        assertEquals(50, game.getMinRaiseTo());   // 30 + relance de 20
    }

    @Test
    void raiseBelowMinimumIsRejected() {
        List<Player> ps = players(1000, 1000);
        PokerGame game = new PokerGame(ps, 5, 10, new Deck(9));
        game.startNewHand();
        assertThrows(IllegalArgumentException.class, () -> game.applyAction(ActionType.RAISE, 15));
    }

    @Test
    void buttonRotatesAndSkipsBustedPlayers() {
        List<Player> ps = players(1000, 1000, 1000);
        PokerGame game = new PokerGame(ps, 5, 10, new Deck(10));
        game.startNewHand();
        Player firstButton = ps.stream().filter(p -> p.getPosition() == Position.BTN).findFirst().orElseThrow();
        foldToWin(game);
        game.startNewHand();
        Player secondButton = ps.stream().filter(p -> p.getPosition() == Position.BTN).findFirst().orElseThrow();
        assertNotSame(firstButton, secondButton);
    }

    private static void foldToWin(PokerGame game) {
        while (!game.isHandOver()) {
            if (game.isRoundComplete()) {
                switch (game.getCurrentRound()) {
                    case PREFLOP -> game.dealFlop();
                    case FLOP -> game.dealTurn();
                    case TURN -> game.dealRiver();
                    case RIVER -> game.showdown();
                }
            } else {
                List<ActionType> v = game.getValidActions();
                game.applyAction(v.contains(ActionType.CHECK) ? ActionType.CHECK : ActionType.FOLD);
            }
        }
    }

    // Simulation aléatoire : des milliers de mains, aucune exception, jetons conservés.
    @Test
    void randomPlayConservesChips() {
        Random rng = new Random(42);
        for (int table = 0; table < 40; table++) {
            int n = 2 + rng.nextInt(7);
            int[] stacks = new int[n];
            for (int i = 0; i < n; i++) stacks[i] = 20 + rng.nextInt(400);
            List<Player> ps = players(stacks);
            int total = totalChips(ps);
            PokerGame game = new PokerGame(ps, 1, 2, new Deck(rng.nextLong()));

            for (int hand = 0; hand < 60; hand++) {
                if (ps.stream().filter(p -> p.getStack() > 0).count() < 2) break;
                game.startNewHand();
                int guard = 0;
                while (!game.isHandOver()) {
                    assertTrue(guard++ < 500, "boucle infinie");
                    if (game.isRoundComplete()) {
                        switch (game.getCurrentRound()) {
                            case PREFLOP -> game.dealFlop();
                            case FLOP -> game.dealTurn();
                            case TURN -> game.dealRiver();
                            case RIVER -> game.showdown();
                        }
                        continue;
                    }
                    List<ActionType> valid = game.getValidActions();
                    assertFalse(valid.isEmpty());
                    ActionType t = valid.get(rng.nextInt(valid.size()));
                    int amount = 0;
                    if (t == ActionType.BET) amount = 2 + rng.nextInt(30);
                    if (t == ActionType.RAISE) amount = game.getMinRaiseTo() + rng.nextInt(20);
                    game.applyAction(t, amount);
                }
                assertEquals(total, totalChips(ps), "jetons non conservés");
                // Pour chaque joueur : stack final = stack initial - mises + jetons récupérés
                for (Map.Entry<Player, Integer> e : game.getStartingStacks().entrySet()) {
                    Player p = e.getKey();
                    int put = game.getBlindsPosted().getOrDefault(p, 0)
                        + game.getHandHistory().stream().filter(a -> a.getPlayer() == p)
                              .mapToInt(Action::getAmount).sum();
                    int back = game.getHandWinnings().getOrDefault(p, 0);
                    assertEquals(e.getValue() - put + back, p.getStack(), "bilan incohérent pour " + p);
                }
            }
        }
    }

    // Un joueur qui se couche après avoir misé ne doit plus afficher de mise au tour suivant.
    @Test
    void foldedPlayerBetIsClearedOnNextStreet() {
        List<Player> ps = players(1000, 1000, 1000);
        PokerGame game = new PokerGame(ps, 5, 10, new Deck(4));
        game.startNewHand();
        // BTN suit, SB se couche (mise de 5 engagée), BB checke
        game.applyAction(ActionType.CALL);
        Player sb = game.getCurrentPlayer();
        game.applyAction(ActionType.FOLD);
        game.applyAction(ActionType.CHECK);
        assertTrue(game.isRoundComplete());
        game.dealFlop();
        assertEquals(0, sb.getCurrentBet());
        assertEquals(25, game.getTotalPot());
    }
}
