package pokerbrain.solver;

import pokerbrain.model.core.Card;
import pokerbrain.model.core.Rank;

import java.util.ArrayList;
import java.util.List;

/**
 * Les 169 classes de mains de départ, rangées comme la grille 13×13 habituelle :
 * ligne et colonne 0 = As, 12 = Deux ; diagonale = paires, au-dessus = assorties,
 * en dessous = dépareillées. Index = ligne * 13 + colonne.
 *
 * Les cartes sont manipulées par leur index 0..51 (rang * 4 + couleur, rang 0 = Deux),
 * le même que celui de l'évaluateur rapide.
 */
public final class HandClass {

    public static final int COUNT = 169;
    private static final char[] SYMBOLS = "AKQJT98765432".toCharArray();

    private static final int[][][] COMBOS = new int[COUNT][][];
    private static final int[] CLASS_OF_PAIR = new int[52 * 52];

    static {
        List<List<int[]>> lists = new ArrayList<>();
        for (int i = 0; i < COUNT; i++) lists.add(new ArrayList<>());
        for (int a = 0; a < 52; a++) {
            for (int b = a + 1; b < 52; b++) {
                int c = classOfCards(a, b);
                lists.get(c).add(new int[]{a, b});
                CLASS_OF_PAIR[a * 52 + b] = c;
                CLASS_OF_PAIR[b * 52 + a] = c;
            }
        }
        for (int i = 0; i < COUNT; i++) COMBOS[i] = lists.get(i).toArray(new int[0][]);
    }

    private HandClass() {}

    private static int classOfCards(int a, int b) {
        int ra = a / 4, rb = b / 4;
        int hi = Math.max(ra, rb), lo = Math.min(ra, rb);
        int row = 12 - hi, col = 12 - lo;
        if (hi == lo) return row * 13 + row;
        boolean suited = a % 4 == b % 4;
        return suited ? row * 13 + col : col * 13 + row;
    }

    /** Classe des deux cartes (index 0..51). */
    public static int of(int cardA, int cardB) {
        return CLASS_OF_PAIR[cardA * 52 + cardB];
    }

    public static int of(Card a, Card b) {
        return of(index(a), index(b));
    }

    public static int index(Card c) {
        return (c.getRank().getValue() - 2) * 4 + c.getSuit().ordinal();
    }

    /** Toutes les combinaisons (paires d'index de cartes) de la classe : 6, 4 ou 12. */
    public static int[][] combos(int handClass) {
        return COMBOS[handClass];
    }

    public static boolean isPair(int handClass)   { return handClass / 13 == handClass % 13; }
    public static boolean isSuited(int handClass) { return handClass / 13 < handClass % 13; }

    /** Notation courte : "AA", "AKs", "72o". */
    public static String label(int handClass) {
        int row = handClass / 13, col = handClass % 13;
        if (row == col) return "" + SYMBOLS[row] + SYMBOLS[row];
        return row < col ? "" + SYMBOLS[row] + SYMBOLS[col] + "s" : "" + SYMBOLS[col] + SYMBOLS[row] + "o";
    }

    public static int fromLabel(String label) {
        for (int i = 0; i < COUNT; i++) if (label(i).equalsIgnoreCase(label)) return i;
        throw new IllegalArgumentException("Classe inconnue : " + label);
    }

    /** Rang 0..12 (0 = Deux) au sens de {@link Rank}. */
    static int rankOf(int card) {
        return card / 4;
    }
}
