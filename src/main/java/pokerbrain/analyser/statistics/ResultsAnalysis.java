package pokerbrain.analyser.statistics;

import pokerbrain.model.game.Position;
import pokerbrain.model.history.Hand;
import pokerbrain.model.history.HandReplay;
import pokerbrain.model.history.PlayerState;

import java.util.*;

/**
 * Résultats du héros dans le temps et par position.
 *
 * La courbe de gains est séparée en deux, comme dans les trackers : ce qui est gagné au showdown
 * et ce qui est gagné sans showdown (pots remportés quand tout le monde se couche, ou perdus en
 * se couchant). Un joueur trop passif voit sa courbe sans showdown descendre régulièrement.
 *
 * Le BB/100 est donné avec un intervalle de confiance à 95 % : avec quelques centaines de mains,
 * l'écart type du résultat par main (souvent 8 à 15 BB) rend tout winrate très incertain.
 */
public final class ResultsAnalysis {

    private ResultsAnalysis() {}

    /** Gains cumulés en BB après chaque main, total et séparés selon qu'il y a eu showdown. */
    public record Curve(double[] total, double[] showdown, double[] nonShowdown) {
        public int size() { return total.length; }
    }

    /** BB/100 avec demi-largeur de l'intervalle de confiance à 95 %. */
    public record WinRate(int hands, double bbPer100, double ci95) {}

    /** Statistiques d'une position. */
    public record PositionRow(Position position, int hands, double vpip, double pfr, WinRate winRate) {}

    public static Curve curve(List<Hand> hands, String heroId) {
        List<Hand> sorted = heroHands(hands, heroId);
        double[] total = new double[sorted.size()], sd = new double[sorted.size()], nsd = new double[sorted.size()];
        double t = 0, s = 0, n = 0;
        for (int i = 0; i < sorted.size(); i++) {
            Hand h = sorted.get(i);
            HandReplay replay = new HandReplay(h);
            double bb = replay.netResult(heroId) / (double) Math.max(1, h.getBigBlind());
            t += bb;
            if (replay.wentToShowdown() && !replay.hasFolded(heroId)) s += bb; else n += bb;
            total[i] = t; sd[i] = s; nsd[i] = n;
        }
        return new Curve(total, sd, nsd);
    }

    public static WinRate winRate(List<Hand> hands, String heroId) {
        int count = 0;
        double sum = 0, sumSq = 0;
        for (Hand h : hands) {
            if (heroState(h, heroId).isEmpty()) continue;
            double bb = new HandReplay(h).netResult(heroId) / (double) Math.max(1, h.getBigBlind());
            count++;
            sum += bb;
            sumSq += bb * bb;
        }
        if (count == 0) return new WinRate(0, 0, Double.NaN);
        double mean = sum / count;
        double ci = Double.NaN;
        if (count > 1) {
            double variance = Math.max(0, (sumSq - count * mean * mean) / (count - 1));
            ci = 1.96 * Math.sqrt(variance / count) * 100;
        }
        return new WinRate(count, mean * 100, ci);
    }

    /** Une ligne par position où le héros a joué, dans l'ordre de la table (UTG à BB). */
    public static List<PositionRow> byPosition(List<Hand> hands, String heroId) {
        Map<Position, List<Hand>> groups = new EnumMap<>(Position.class);
        for (Hand h : hands) {
            heroState(h, heroId).map(PlayerState::getPosition).filter(Objects::nonNull)
                .ifPresent(p -> groups.computeIfAbsent(p, k -> new ArrayList<>()).add(h));
        }
        List<PositionRow> rows = new ArrayList<>();
        for (Map.Entry<Position, List<Hand>> e : groups.entrySet()) {
            List<Hand> group = e.getValue();
            int bb = Math.max(1, group.get(0).getBigBlind());
            PlayerStatistics stats = PlayerStatisticsCalculator.calculate(group, heroId, bb);
            rows.add(new PositionRow(e.getKey(), group.size(), stats.getVPIP(), stats.getPFR(),
                winRate(group, heroId)));
        }
        return rows;
    }

    private static List<Hand> heroHands(List<Hand> hands, String heroId) {
        List<Hand> out = new ArrayList<>();
        for (Hand h : hands) if (heroState(h, heroId).isPresent()) out.add(h);
        out.sort(Comparator.comparing(Hand::getDate, Comparator.nullsFirst(Comparator.naturalOrder())));
        return out;
    }

    private static Optional<PlayerState> heroState(Hand h, String heroId) {
        return h.getInitialStates().stream().filter(ps -> ps.getId().equals(heroId)).findFirst();
    }
}
