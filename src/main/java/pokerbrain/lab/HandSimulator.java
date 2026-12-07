package pokerbrain.lab;

import pokerbrain.engine.PokerGame;
import pokerbrain.model.core.Deck;
import pokerbrain.model.game.Player;
import pokerbrain.model.history.Hand;
import pokerbrain.model.history.HandRecord;
import pokerbrain.parser.HandExporter;
import pokerbrain.parser.HistoryManager;
import pokerbrain.simulator.LookupTableCache;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Joue des mains entre agents et les enregistre au même format que les parties de l'interface,
 * un agent tenant le rôle du héros. Sert à produire des données réalistes pour les tests,
 * les statistiques et l'export.
 *
 *   mvn -q compile exec:java -Dexec.mainClass=pokerbrain.lab.HandSimulator \
 *       -Dexec.args="--hero qbot --opponents tag,fish --hands 2000 --export sim"
 */
public final class HandSimulator {

    public static final String HERO_ID = "hero";

    private HandSimulator() {}

    public static List<Hand> simulate(String hero, List<String> opponents, int hands, long seed,
                                      int[] table, int mcIterations) {
        List<Player> players = new ArrayList<>();
        Map<Player, Agent> agents = new HashMap<>();
        Player heroPlayer = new Player(HERO_ID, "Héros", 1000);
        players.add(heroPlayer);
        agents.put(heroPlayer, Agents.byName(hero, table, mcIterations).apply(HERO_ID, seed));
        for (int i = 0; i < opponents.size(); i++) {
            String id = "p" + (i + 1);
            Agent agent = Agents.byName(opponents.get(i), table, mcIterations).apply(id, seed + 31L * (i + 1));
            // Le format texte relie les actions aux joueurs par leur nom : les noms doivent être uniques
            Player p = new Player(id, agent.name() + " " + (i + 1), 1000);
            players.add(p);
            agents.put(p, agent);
        }
        PokerGame game = new PokerGame(players, 5, 10, new Deck(seed));
        List<Hand> out = new ArrayList<>(hands);
        // Les mains sont datées d'une par minute en remontant depuis maintenant
        Instant start = Instant.now().minus(Duration.ofMinutes(hands));
        for (int h = 0; h < hands; h++) {
            for (Player p : players) p.setStack(1000);
            game.startNewHand();
            HandRecord record = new HandRecord(game, HERO_ID);
            HandRunner.finishHand(game, agents, null, record::recordAction);
            Hand built = record.buildHand(game.getHandWinnings());
            out.add(withDate(built, start.plus(Duration.ofMinutes(h))));
        }
        return out;
    }

    private static Hand withDate(Hand h, Instant date) {
        Hand.Builder b = new Hand.Builder().handId(h.getHandId()).heroId(h.getHeroId()).tableName("Simulation")
            .smallBlind(h.getSmallBlind()).bigBlind(h.getBigBlind()).date(date)
            .players(h.getPlayers()).initialStates(h.getInitialStates()).board(h.getBoard());
        h.getActions().forEach(b::addAction);
        h.getWinnings().forEach(b::addWinning);
        return b.build();
    }

    public static void main(String[] args) throws Exception {
        String hero = "qbot";
        List<String> opponents = List.of("tag", "fish");
        int hands = 1000, iterations = 1000;
        long seed = 1;
        boolean save = false;
        Path export = null;
        for (int i = 0; i < args.length; i++) {
            String v = i + 1 < args.length ? args[i + 1] : null;
            switch (args[i]) {
                case "--hero"       -> { hero = v; i++; }
                case "--opponents"  -> { opponents = List.of(v.split(",")); i++; }
                case "--hands"      -> { hands = Integer.parseInt(v); i++; }
                case "--seed"       -> { seed = Long.parseLong(v); i++; }
                case "--iterations" -> { iterations = Integer.parseInt(v); i++; }
                case "--save"       -> save = true;
                case "--export"     -> { export = Paths.get(v); i++; }
                default -> {
                    System.out.println("Options : --hero AGENT --opponents A,B --hands N --seed S --iterations N"
                        + " --save (dans l'historique de l'appli) --export DOSSIER (CSV)\nAgents : " + Agents.NAMES);
                    return;
                }
            }
        }
        List<Hand> result = simulate(hero, opponents, hands, seed, LookupTableCache.get(), iterations);
        int net = 0;
        for (Hand h : result) net += new pokerbrain.model.history.HandReplay(h).netResult(HERO_ID);
        System.out.printf(Locale.ROOT, "%d mains, héros %s : %+.1f BB/100%n", hands, hero, net / 10.0 / hands * 100);
        if (save) {
            HistoryManager history = new HistoryManager();
            result.forEach(history::saveHand);
            System.out.println("Enregistrées dans " + history.getHistoryDir());
        }
        if (export != null) {
            HandExporter.export(result, export);
            System.out.println("Export CSV : " + export.toAbsolutePath());
        }
    }
}
