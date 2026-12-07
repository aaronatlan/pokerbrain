package pokerbrain;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import pokerbrain.bot.Bot;
import pokerbrain.bot.BotProfileFactory;
import pokerbrain.engine.EquityCalculator;
import pokerbrain.engine.HandEvaluator;
import pokerbrain.model.core.*;
import pokerbrain.model.game.*;
import pokerbrain.simulator.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

public class EvaluatorConsistencyTest {

    private static int[] table;
    private static FastHandEvaluator fast;

    @BeforeAll
    static void setup() {
        table = LookupTableGenerator.generate();
        fast = new FastHandEvaluator(table);
    }

    private static int fastValue(List<Card> seven) {
        int[] enc = new int[7];
        int[] idx = new int[7];
        DeckPrimitive.encodeCards(seven, idx, enc);
        return fast.evaluate7(enc, idx);
    }

    private static List<Card> cards(String... s) {
        List<Card> l = new ArrayList<>();
        for (String c : s) l.add(Card.fromString(c));
        return l;
    }

    // 9-8-7-6-5 de cœur + K de cœur : les 5 plus hautes (K,9,8,7,6) ne sont qu'une couleur,
    // la vraie main est une quinte flush.
    @Test
    void straightFlushHiddenBelowHigherFlushCard() {
        List<Card> sf = cards("9h", "8h", "7h", "6h", "5h", "Kh", "2c");
        List<Card> flush = cards("Ah", "Qh", "Th", "4h", "3h", "Kd", "2c");
        assertEquals(HandType.STRAIGHT_FLUSH, HandEvaluator.evaluateBestHand(sf).getType());
        assertTrue(fastValue(sf) > fastValue(flush));
    }

    // Le rapide et le lent doivent classer les mains dans le même ordre.
    @Test
    void fastAndSlowEvaluatorsAgree() {
        Random rng = new Random(7);
        Card[] deck = LookupTableGenerator.buildAllCards();
        for (int t = 0; t < 30_000; t++) {
            List<Card> shuffled = new ArrayList<>(Arrays.asList(deck));
            Collections.shuffle(shuffled, rng);
            List<Card> a = shuffled.subList(0, 7);
            List<Card> b = shuffled.subList(7, 14);
            int slow = Integer.signum(HandEvaluator.evaluateBestHand(a).compareTo(HandEvaluator.evaluateBestHand(b)));
            int quick = Integer.signum(Integer.compare(fastValue(a), fastValue(b)));
            assertEquals(slow, quick, "désaccord sur " + a + " vs " + b);
        }
    }

    @Test
    void exactEquityTieOnCompleteBoard() {
        // Board quinte flush royale : égalité parfaite
        double[] r = EquityCalculator.calculate(cards("2c", "3d"), cards("4c", "5d"),
            cards("As", "Ks", "Qs", "Js", "Ts"));
        assertArrayEquals(new double[]{0.0, 0.0, 100.0}, r, 1e-9);
    }

    @Test
    void botRaiseNeverBelowMinimum() {
        Bot bot = new Bot("t", BotProfileFactory.createTightAggressive());
        Player me = new Player("t", "T", 1000);
        me.receiveHoleCards(Card.fromString("Ah"), Card.fromString("As"));
        me.setPosition(Position.BTN);
        List<ActionType> valid = List.of(ActionType.FOLD, ActionType.CALL, ActionType.RAISE, ActionType.ALL_IN);
        // Face à une relance à 300 avec un min-raise à 500
        Action a = bot.decide(BettingRound.PREFLOP, me, List.of(), 450, 300, 10, valid, 1, 500);
        if (a.getType() == ActionType.RAISE) {
            assertTrue(a.getAmount() >= 500);
        }
    }

    @Test
    void shortStackBotCallsAllIn() {
        Bot bot = new Bot("t", BotProfileFactory.createCallingStation());
        Player me = new Player("t", "T", 50);
        me.receiveHoleCards(Card.fromString("Ah"), Card.fromString("As"));
        me.setPosition(Position.BTN);
        // Doit payer 200 avec 50 jetons : seule option pour suivre = tapis
        List<ActionType> valid = List.of(ActionType.FOLD, ActionType.ALL_IN);
        Action a = bot.decide(BettingRound.PREFLOP, me, List.of(), 300, 200, 10, valid, 1, 400);
        assertEquals(ActionType.ALL_IN, a.getType());
    }
}
