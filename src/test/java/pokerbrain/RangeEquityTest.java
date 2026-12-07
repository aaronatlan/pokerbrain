package pokerbrain;

import org.junit.jupiter.api.Test;
import pokerbrain.engine.EquityCalculator;
import pokerbrain.engine.RangeParser;
import pokerbrain.model.core.Card;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class RangeEquityTest {

    private static List<Card> cards(String... s) {
        List<Card> l = new ArrayList<>();
        for (String c : s) l.add(Card.fromString(c));
        return l;
    }

    @Test
    void comboCounts() {
        assertEquals(6, RangeParser.parse("AA").size());
        assertEquals(4, RangeParser.parse("AKs").size());
        assertEquals(12, RangeParser.parse("AKo").size());
        assertEquals(16, RangeParser.parse("AK").size());
        assertEquals(30, RangeParser.parse("TT+").size());
        assertEquals(30, RangeParser.parse("22-66").size());
        assertEquals(16, RangeParser.parse("ATs+").size());
        assertEquals(16, RangeParser.parse("A2s-A5s").size());
        assertEquals(48, RangeParser.parse("AXs").size());
        assertEquals(1326, RangeParser.parse("22+, AX, KX, QX, JX, TX, 9X, 8X, 7X, 6X, 5X, 4X, 3X").size());
        // doublons fusionnés
        assertEquals(6, RangeParser.parse("aa AA,AA").size());
    }

    @Test
    void invalidNotationIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> RangeParser.parse(""));
        assertThrows(IllegalArgumentException.class, () -> RangeParser.parse("AZs"));
        assertThrows(IllegalArgumentException.class, () -> RangeParser.parse("AAs"));
        assertThrows(IllegalArgumentException.class, () -> RangeParser.parse("A2s-K5s"));
    }

    @Test
    void singleComboRangeMatchesExactEquity() {
        List<Card> hero = cards("Ah", "Kh");
        List<Card> board = cards("Qh", "7c", "2d");
        double[] exact = EquityCalculator.calculate(hero, cards("Js", "Jd"), board);
        double[] mc = EquityCalculator.calculateVsRange(hero, List.of(cards("Js", "Jd")), board, 40_000, 1);
        assertEquals(exact[0], mc[0], 1.5);
        assertEquals(exact[1], mc[1], 1.5);
    }

    @Test
    void acesAgainstRandomHand() {
        // AA contre une main au hasard : environ 85 %
        double[] r = EquityCalculator.calculateVsRange(cards("As", "Ad"),
            RangeParser.parse("22+, AX, KX, QX, JX, TX, 9X, 8X, 7X, 6X, 5X, 4X, 3X"), List.of(), 40_000, 2);
        double eq = r[0] + r[2] / 2;
        assertTrue(eq > 83 && eq < 87, "équité = " + eq);
    }

    @Test
    void deadCardsRemovedFromRange() {
        // Le héros a deux as : il ne reste qu'une combinaison d'AA pour l'adversaire
        double[] r = EquityCalculator.calculateVsRange(cards("As", "Ah"), RangeParser.parse("AA"),
            cards("2c", "7d", "9s", "Jc", "4h"), 1000, 3);
        assertEquals(100.0, r[2], 1e-9);
        assertThrows(IllegalArgumentException.class, () -> EquityCalculator.calculateVsRange(
            cards("As", "Ah"), RangeParser.parse("AA"), cards("Ad", "Ac", "2s"), 1000, 4));
    }
}
