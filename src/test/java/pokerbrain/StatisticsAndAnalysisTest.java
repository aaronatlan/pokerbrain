package pokerbrain;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import pokerbrain.analyser.ActionAdvice;
import pokerbrain.analyser.HandAnalyser;
import pokerbrain.analyser.statistics.PlayerStatistics;
import pokerbrain.analyser.statistics.PlayerStatisticsCalculator;
import pokerbrain.engine.PokerGame;
import pokerbrain.model.core.Card;
import pokerbrain.model.core.Deck;
import pokerbrain.model.game.*;
import pokerbrain.model.history.*;
import pokerbrain.parser.HandHistoryParser;
import pokerbrain.parser.HandHistoryWriter;
import pokerbrain.simulator.LookupTableGenerator;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

public class StatisticsAndAnalysisTest {

    private static int[] table;

    @BeforeAll
    static void setup() {
        table = LookupTableGenerator.generate();
    }

    // Joue une main avec une suite d'actions ; null = passer au tour suivant.
    private static Hand play(PokerGame game, String heroId, Object... script) {
        game.startNewHand();
        HandRecord rec = new HandRecord(game, heroId);
        for (Object step : script) {
            if (game.isHandOver()) break;
            if (step == null) {
                switch (game.getCurrentRound()) {
                    case PREFLOP -> game.dealFlop();
                    case FLOP -> game.dealTurn();
                    case TURN -> game.dealRiver();
                    case RIVER -> game.showdown();
                }
                continue;
            }
            if (step instanceof Object[] pair) {
                rec.recordAction(game.applyAction((ActionType) pair[0], (Integer) pair[1]));
            } else {
                rec.recordAction(game.applyAction((ActionType) step));
            }
        }
        if (!game.isHandOver() && game.isRoundComplete() && game.getCurrentRound() == BettingRound.RIVER) {
            game.showdown();
        }
        return rec.buildHand(game.getHandWinnings());
    }

    private static Object[] bet(ActionType t, int amount) { return new Object[]{t, amount}; }

    private static List<Player> heroVsBot() {
        return new ArrayList<>(List.of(new Player("hero", "Vous", 1000), new Player("bot", "Bot", 1000)));
    }

    @Test
    void afCountsAggressionOverCalls() {
        PokerGame game = new PokerGame(heroVsBot(), 5, 10, new Deck(11));
        List<Hand> hands = new ArrayList<>();
        // Main 1 : hero (BTN) limp, check flop puis mise au turn et à la river
        hands.add(play(game, "hero",
            ActionType.CALL, ActionType.CHECK, null,
            ActionType.CHECK, ActionType.CHECK, null,
            ActionType.CHECK, bet(ActionType.BET, 20), ActionType.CALL, null,
            ActionType.CHECK, bet(ActionType.BET, 40), ActionType.CALL, null));
        PlayerStatistics s = PlayerStatisticsCalculator.calculate(hands, "hero", 10);
        // On ne sait pas qui est hero ou bot dans l'ordre de parole : on vérifie la cohérence
        int aggr = s.getAgressiveCount();
        int calls = s.getCallCount();
        if (calls > 0) assertEquals((double) aggr / calls, s.getAF(), 1e-9);
        assertTrue(s.getWTSD() == 0.0 || s.getWTSD() == 100.0);
    }

    @Test
    void wtsdIsAPercentage() {
        PlayerStatistics s = new PlayerStatistics("h", "H", 100, 30, 20, 10, 20, 30, 9, 5, 0, 0, 0, 10);
        assertEquals(30.0, s.getWTSD(), 1e-9);
        assertEquals(2.0, s.getAF(), 1e-9);
    }

    @Test
    void netResultIncludesBlinds() {
        PokerGame game = new PokerGame(heroVsBot(), 5, 10, new Deck(12));
        Hand h = play(game, "hero", ActionType.FOLD);   // le BTN (premier à parler) se couche
        HandReplay r = new HandReplay(h);
        int heroNet = r.netResult("hero");
        int botNet = r.netResult("bot");
        assertEquals(0, heroNet + botNet, "jeu à somme nulle");
        assertEquals(5, Math.abs(heroNet), "le BTN perd sa small blind de 5");
    }

    @Test
    void winsWithoutShowdownAreRecorded() {
        PokerGame game = new PokerGame(heroVsBot(), 5, 10, new Deck(13));
        Hand h = play(game, "hero", ActionType.FOLD);
        int totalCollected = h.getWinnings().values().stream().mapToInt(Integer::intValue).sum();
        assertEquals(15, totalCollected, "le pot (5 + 10) va au joueur resté");
    }

    @Test
    void statsAfterAllInShowdownCountShowdown() {
        PokerGame game = new PokerGame(heroVsBot(), 5, 10, new Deck(14));
        Hand h = play(game, "hero", ActionType.ALL_IN, ActionType.ALL_IN);
        PlayerStatistics s = PlayerStatisticsCalculator.calculate(List.of(h), "hero", 10);
        assertEquals(1, s.getWentToShowDown());
        assertEquals(100.0, s.getWTSD(), 1e-9);
        assertTrue(s.getTotalWinnings() == 1000 || s.getTotalWinnings() == -1000
            || s.getTotalWinnings() == 0);
    }

    @Test
    void threeBetIsDetected() {
        List<Player> ps = new ArrayList<>(List.of(
            new Player("a", "A", 1000), new Player("hero", "H", 1000), new Player("c", "C", 1000)));
        PokerGame game = new PokerGame(ps, 5, 10, new Deck(15));
        // A (BTN) relance, hero (SB) 3-bet, C (BB) se couche, A se couche
        Hand h = play(game, "hero", bet(ActionType.RAISE, 30), bet(ActionType.RAISE, 90),
            ActionType.FOLD, ActionType.FOLD);
        PlayerStatistics s = PlayerStatisticsCalculator.calculate(List.of(h), "hero", 10);
        assertEquals(1, s.getThreeBetOpportunities());
        assertEquals(100.0, s.getThreeBet(), 1e-9);
    }

    // Revoir une main passée ne doit pas lire les cartes de la main en cours.
    @Test
    void analysisUsesRecordedCardsNotLivePlayers() {
        PokerGame game = new PokerGame(heroVsBot(), 5, 10, new Deck(16));
        Hand first = play(game, "hero", ActionType.CALL, ActionType.CHECK, null,
            ActionType.CHECK, ActionType.CHECK, null);
        List<Card> recorded = first.getInitialStates().stream()
            .filter(ps -> ps.getId().equals("hero")).findFirst().orElseThrow().getHoleCards();

        List<ActionAdvice> before = new HandAnalyser(table).analyse(first);
        // Nouvelle main : les objets Player changent de cartes
        while (!game.isHandOver()) {
            if (!game.isRoundComplete()) game.applyAction(ActionType.CHECK);
            else if (game.getCurrentRound() == BettingRound.TURN) game.dealRiver();
            else game.showdown();
        }
        game.startNewHand();
        List<ActionAdvice> after = new HandAnalyser(table).analyse(first);

        assertEquals(before.size(), after.size());
        for (int i = 0; i < before.size(); i++) {
            assertEquals(before.get(i).getRecommended(), after.get(i).getRecommended());
        }
        assertEquals(recorded, first.getInitialStates().stream()
            .filter(ps -> ps.getId().equals("hero")).findFirst().orElseThrow().getHoleCards());
    }

    // La première action postflop doit être analysée avec le board du flop.
    @Test
    void firstFlopActionGetsAdvice() {
        PokerGame game = new PokerGame(heroVsBot(), 5, 10, new Deck(17));
        Hand h = play(game, "hero", ActionType.CALL, ActionType.CHECK, null,
            ActionType.CHECK, ActionType.CHECK, null);
        HandReplay replay = new HandReplay(h);
        List<ActionAdvice> advices = new HandAnalyser(table).analyse(h);
        long flopAdvices = advices.stream().filter(a -> a.getRound() == BettingRound.FLOP).count();
        assertEquals(1, flopAdvices);
        int flopIdx = advices.stream().filter(a -> a.getRound() == BettingRound.FLOP)
            .findFirst().orElseThrow().getActionIndex();
        assertEquals(3, replay.contextAt(flopIdx).board().size());
    }

    @Test
    void analysisWorksOnHandReloadedFromDisk() throws Exception {
        PokerGame game = new PokerGame(heroVsBot(), 5, 10, new Deck(18));
        Hand h = play(game, "hero", ActionType.CALL, ActionType.CHECK, null,
            ActionType.CHECK, ActionType.CHECK, null,
            ActionType.CHECK, ActionType.CHECK, null,
            ActionType.CHECK, ActionType.CHECK, null);
        Hand reloaded = HandHistoryParser.parseString(HandHistoryWriter.serialize(h));
        List<ActionAdvice> live = new HandAnalyser(table).analyse(h);
        List<ActionAdvice> disk = new HandAnalyser(table).analyse(reloaded);
        assertEquals(live.size(), disk.size());
        assertEquals(h.getWinnings(), reloaded.getWinnings());
        assertEquals(new HandReplay(h).netResult("hero"), new HandReplay(reloaded).netResult("hero"));
    }
}
