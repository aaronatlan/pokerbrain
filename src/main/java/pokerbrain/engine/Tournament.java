package pokerbrain.engine;

import pokerbrain.model.game.Player;
import pokerbrain.solver.Icm;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Sit-and-go : tout le monde part avec le même tapis, les blindes montent tous les
 * {@code handsPerLevel} mains, et le prize pool est partagé entre les premières places.
 *
 * Les éliminations sont enregistrées après chaque main ; si plusieurs joueurs sautent
 * dans la même main, celui qui avait le plus de jetons au début de la main finit devant
 * (règle habituelle des tournois).
 */
public final class Tournament {

    /** Grosses blindes successives, en multiples de la grosse blinde du premier niveau. */
    private static final double[] LEVELS = {1, 1.5, 2, 3, 4, 5, 7.5, 10, 15, 20, 30, 40, 50, 75, 100, 150, 200};

    private final int firstBigBlind;
    private final int handsPerLevel;
    private final int entrants;
    private final double[] payouts;
    private final List<Player> eliminated = new ArrayList<>();  // dans l'ordre de sortie

    /**
     * @param entrants      nombre de joueurs au départ
     * @param firstBigBlind grosse blinde du premier niveau (paire, la petite blinde en est la moitié)
     * @param handsPerLevel nombre de mains par niveau
     */
    public Tournament(int entrants, int firstBigBlind, int handsPerLevel) {
        if (entrants < 2) throw new IllegalArgumentException("Au moins deux joueurs");
        if (firstBigBlind < 2 || firstBigBlind % 2 != 0) throw new IllegalArgumentException("Grosse blinde paire attendue");
        if (handsPerLevel < 1) throw new IllegalArgumentException("Au moins une main par niveau");
        this.entrants = entrants;
        this.firstBigBlind = firstBigBlind;
        this.handsPerLevel = handsPerLevel;
        this.payouts = Icm.standardPayouts(entrants);
    }

    /** Niveau (à partir de 1) de la main numéro {@code hand} (à partir de 1). */
    public int level(int hand) {
        return Math.min(LEVELS.length, (hand - 1) / handsPerLevel + 1);
    }

    public int bigBlind(int hand) {
        int bb = (int) Math.round(firstBigBlind * LEVELS[level(hand) - 1]);
        return bb % 2 == 0 ? bb : bb + 1;
    }

    public int smallBlind(int hand) {
        return bigBlind(hand) / 2;
    }

    /** Nombre de mains avant le prochain niveau, en comptant la main {@code hand}. */
    public int handsLeftInLevel(int hand) {
        if (level(hand) == LEVELS.length) return Integer.MAX_VALUE;
        return handsPerLevel - (hand - 1) % handsPerLevel;
    }

    /** Fractions du prize pool payées à la 1re, 2e... place. */
    public double[] payouts() {
        return payouts.clone();
    }

    public int entrants() {
        return entrants;
    }

    /**
     * Enregistre les joueurs éliminés pendant la main qui vient de se terminer.
     *
     * @param startingStacks tapis de chaque joueur au début de la main
     */
    public void recordHand(Map<Player, Integer> startingStacks) {
        List<Player> busted = new ArrayList<>();
        for (Map.Entry<Player, Integer> e : startingStacks.entrySet()) {
            Player p = e.getKey();
            if (p.getStack() == 0 && !eliminated.contains(p)) busted.add(p);
        }
        // Le plus petit tapis de départ sort en premier (donc finit derrière)
        busted.sort(Comparator.comparingInt(startingStacks::get));
        eliminated.addAll(busted);
    }

    /** Place finale d'un joueur éliminé (1 = vainqueur), ou 0 s'il est encore en jeu. */
    public int place(Player p) {
        int idx = eliminated.indexOf(p);
        if (idx >= 0) return entrants - idx;
        return isOver() ? 1 : 0;
    }

    public int playersLeft() {
        return entrants - eliminated.size();
    }

    public boolean isOver() {
        return playersLeft() <= 1;
    }

    /** Part du prize pool qui revient à une place (0 hors des places payées). */
    public double prize(int place) {
        return place >= 1 && place <= payouts.length ? payouts[place - 1] : 0;
    }

    /** Espérance ICM de chaque joueur (fraction du prize pool), en tenant compte des places déjà attribuées. */
    public double[] icmEquities(List<Player> players) {
        double[] stacks = new double[players.size()];
        for (int i = 0; i < stacks.length; i++) stacks[i] = players.get(i).getStack();
        // Les places restantes sont les premières : 1 à playersLeft()
        double[] remaining = new double[Math.min(payouts.length, playersLeft())];
        System.arraycopy(payouts, 0, remaining, 0, remaining.length);
        double[] eq = Icm.equities(stacks, remaining);
        for (int i = 0; i < stacks.length; i++) {
            int pl = place(players.get(i));
            if (pl > 0) eq[i] = prize(pl);
        }
        return eq;
    }
}
