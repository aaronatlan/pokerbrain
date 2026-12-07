package pokerbrain.engine;

import pokerbrain.I18n;
import pokerbrain.model.core.Card;
import pokerbrain.model.core.Rank;
import pokerbrain.model.core.Suit;

import java.util.*;

/**
 * Transforme une range en notation poker classique en liste de combinaisons de deux cartes.
 *
 * Notation acceptée (séparateur virgule ou espace, casse indifférente) :
 *   AA          une paire
 *   TT+         TT, JJ, QQ, KK, AA
 *   22-66       paires de 22 à 66
 *   AKs / AKo   assortie / dépareillée
 *   AK          les deux (16 combinaisons)
 *   ATs+        ATs, AJs, AQs, AKs (le kicker monte jusqu'à la carte haute)
 *   A2s-A5s     A2s, A3s, A4s, A5s
 *   AXs / KXo   toutes les mains avec cette carte haute (X = n'importe quel kicker plus petit)
 */
public final class RangeParser {

    private RangeParser() {}

    public static List<List<Card>> parse(String notation) {
        if (notation == null || notation.isBlank()) {
            throw new IllegalArgumentException(I18n.t("range.empty"));
        }
        Set<List<Card>> combos = new LinkedHashSet<>();
        for (String raw : notation.trim().split("[,\\s]+")) {
            if (raw.isEmpty()) continue;
            parseToken(raw.trim(), combos);
        }
        if (combos.isEmpty()) {
            throw new IllegalArgumentException(I18n.t("range.empty"));
        }
        return new ArrayList<>(combos);
    }

    private static void parseToken(String token, Set<List<Card>> out) {
        String t = token.toUpperCase(Locale.ROOT);
        try {
            if (t.contains("-")) {
                String[] ends = t.split("-");
                if (ends.length != 2) throw new IllegalArgumentException();
                parseDash(ends[0], ends[1], out);
                return;
            }
            boolean plus = t.endsWith("+");
            if (plus) t = t.substring(0, t.length() - 1);

            Rank r1 = Rank.fromSymbol(t.charAt(0));
            if (t.length() < 2) throw new IllegalArgumentException();
            char second = t.charAt(1);
            Character kind = t.length() >= 3 ? t.charAt(2) : null;
            if (t.length() > 3 || (kind != null && kind != 'S' && kind != 'O')) {
                throw new IllegalArgumentException();
            }

            if (second == 'X') {
                for (int v = 2; v < r1.getValue(); v++) {
                    addNonPair(r1, Rank.fromValue(v), kind, out);
                }
                return;
            }

            Rank r2 = Rank.fromSymbol(second);
            if (r1 == r2) {
                if (kind != null) throw new IllegalArgumentException();
                int top = plus ? Rank.ACE.getValue() : r1.getValue();
                for (int v = r1.getValue(); v <= top; v++) addPair(Rank.fromValue(v), out);
                return;
            }
            Rank high = r1.getValue() > r2.getValue() ? r1 : r2;
            Rank low  = r1.getValue() > r2.getValue() ? r2 : r1;
            int topKicker = plus ? high.getValue() - 1 : low.getValue();
            for (int v = low.getValue(); v <= topKicker; v++) {
                addNonPair(high, Rank.fromValue(v), kind, out);
            }
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(I18n.t("range.invalid", token));
        }
    }

    // 22-66 ou A2s-A5s
    private static void parseDash(String from, String to, Set<List<Card>> out) {
        Rank a1 = Rank.fromSymbol(from.charAt(0)), a2 = Rank.fromSymbol(from.charAt(1));
        Rank b1 = Rank.fromSymbol(to.charAt(0)),   b2 = Rank.fromSymbol(to.charAt(1));
        if (a1 == a2 && b1 == b2) {
            int lo = Math.min(a1.getValue(), b1.getValue());
            int hi = Math.max(a1.getValue(), b1.getValue());
            for (int v = lo; v <= hi; v++) addPair(Rank.fromValue(v), out);
            return;
        }
        Character kind = from.length() >= 3 ? from.charAt(2) : null;
        Character kindTo = to.length() >= 3 ? to.charAt(2) : null;
        if (a1 != b1 || !Objects.equals(kind, kindTo)) {
            throw new IllegalArgumentException();
        }
        int lo = Math.min(a2.getValue(), b2.getValue());
        int hi = Math.max(a2.getValue(), b2.getValue());
        for (int v = lo; v <= hi; v++) addNonPair(a1, Rank.fromValue(v), kind, out);
    }

    private static void addPair(Rank r, Set<List<Card>> out) {
        Suit[] suits = Suit.values();
        for (int i = 0; i < suits.length; i++) {
            for (int j = i + 1; j < suits.length; j++) {
                out.add(List.of(new Card(r, suits[i]), new Card(r, suits[j])));
            }
        }
    }

    private static void addNonPair(Rank high, Rank low, Character kind, Set<List<Card>> out) {
        for (Suit s1 : Suit.values()) {
            for (Suit s2 : Suit.values()) {
                boolean suited = s1 == s2;
                if (kind != null && kind == 'S' && !suited) continue;
                if (kind != null && kind == 'O' && suited) continue;
                out.add(List.of(new Card(high, s1), new Card(low, s2)));
            }
        }
    }
}
