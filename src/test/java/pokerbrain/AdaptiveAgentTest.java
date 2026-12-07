package pokerbrain;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import pokerbrain.engine.PokerGame;
import pokerbrain.lab.*;
import pokerbrain.model.core.Card;
import pokerbrain.model.core.Deck;
import pokerbrain.model.game.ActionType;
import pokerbrain.model.game.Player;
import pokerbrain.simulator.LookupTableGenerator;
import pokerbrain.solver.HandClass;
import pokerbrain.solver.PreflopEquity;
import pokerbrain.solver.RangeEquity;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class AdaptiveAgentTest {

    private static int[] table;

    @BeforeAll
    static void setup() {
        table = LookupTableGenerator.generate();
    }

    @Test
    void topRangeCoversRequestedFraction() {
        PreflopEquity pe = PreflopEquity.load();
        assertEquals(HandClass.fromLabel("AA"), pe.ranking()[0]);
        for (double f : new double[]{0.05, 0.2, 0.5, 1.0}) {
            double[] w = pe.topRange(f);
            double combos = 0;
            for (int i = 0; i < HandClass.COUNT; i++) combos += w[i] * HandClass.combos(i).length;
            assertEquals(f * 1326, combos, 1e-6);
        }
        assertEquals(1.0, pe.topRange(0.1)[HandClass.fromLabel("KK")]);
        assertEquals(0.0, pe.topRange(0.1)[HandClass.fromLabel("72o")]);
    }

    @Test
    void rangeEquityMatchesExactCase() {
        RangeEquity re = new RangeEquity(table, 1);
        double[] onlyAA = new double[HandClass.COUNT];
        onlyAA[HandClass.fromLabel("AA")] = 1;
        double eq = re.equity(List.of(Card.fromString("Kh"), Card.fromString("Ks")), List.of(), List.of(onlyAA), 40_000);
        assertEquals(0.18, eq, 0.015);   // KK contre AA : environ 18 %
        double[] all = PreflopEquity.load().topRange(1.0);
        double vsRandom = re.equity(List.of(Card.fromString("Ah"), Card.fromString("As")), List.of(), List.of(all), 40_000);
        assertEquals(0.85, vsRandom, 0.015);
    }

    @Test
    void opponentModelCountsPublicActions() {
        Player me = new Player("me", "Moi", 1000), v = new Player("v", "Vilain", 1000);
        OpponentModel model = new OpponentModel("me");
        PokerGame game = new PokerGame(List.of(me, v), 5, 10, new Deck(9));
        for (int h = 0; h < 20; h++) {
            me.setStack(1000); v.setStack(1000);
            game.startNewHand();
            // Le vilain paie tout préflop puis se couche face à chaque mise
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
                List<ActionType> valid = game.getValidActions();
                if (cur == v) {
                    if (game.getCurrentRound() == pokerbrain.model.game.BettingRound.PREFLOP)
                        game.applyAction(valid.contains(ActionType.CALL) ? ActionType.CALL : ActionType.CHECK);
                    else
                        game.applyAction(valid.contains(ActionType.CHECK) ? ActionType.CHECK : ActionType.FOLD);
                } else {
                    if (game.getCurrentRound() == pokerbrain.model.game.BettingRound.PREFLOP)
                        game.applyAction(valid.contains(ActionType.CHECK) ? ActionType.CHECK : ActionType.CALL);
                    else if (valid.contains(ActionType.BET)) game.applyAction(ActionType.BET, 10);
                    else game.applyAction(ActionType.CHECK);
                }
            }
            model.record(game);
        }
        OpponentModel.Stats s = model.of("v");
        assertEquals(20, s.hands());
        assertTrue(s.foldToBet() > 0.8, s.toString());
        assertTrue(s.pfr() < 0.15, s.toString());
    }

    @Test
    void learningBeatsFrozenModel() {
        List<Arena.SeatResult> r = new Arena(List.of(
            Agents.byName("adaptive", table, 300), Agents.byName("adaptive-static", table, 300)), 5, 10, 100)
            .run(20_000, 4, 4);
        assertEquals(0, r.get(0).illegalActions() + r.get(1).illegalActions());
        assertTrue(r.get(0).bbPer100() - r.get(0).ci95() > 0, r.toString());
    }
}
