package pokerbrain.parser;

import pokerbrain.model.core.Card;
import pokerbrain.model.game.Action;
import pokerbrain.model.history.Hand;
import pokerbrain.model.history.HandReplay;
import pokerbrain.model.history.PlayerState;
import pokerbrain.solver.HandClass;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Export de l'historique en deux tables CSV (format « tidy »), lisibles directement
 * par pandas, R, DuckDB ou un tableur :
 * <ul>
 *   <li>{@code hands.csv} : une ligne par main, avec le résultat net du héros ;</li>
 *   <li>{@code actions.csv} : une ligne par action, reliée à sa main par {@code hand_id}.</li>
 * </ul>
 *
 *   mvn -q compile exec:java -Dexec.mainClass=pokerbrain.parser.HandExporter -Dexec.args="export"
 */
public final class HandExporter {

    private HandExporter() {}

    public static final String HANDS_HEADER = "hand_id,date,table,small_blind,big_blind,players,hero_id,"
        + "hero_position,hero_cards,hero_class,board,went_to_showdown,hero_invested,hero_net_chips,hero_net_bb";
    public static final String ACTIONS_HEADER = "hand_id,seq,round,player_id,is_hero,action,amount";

    /** Écrit hands.csv et actions.csv dans {@code dir} et renvoie le nombre de mains exportées. */
    public static int export(List<Hand> hands, Path dir) throws IOException {
        Files.createDirectories(dir);
        try (BufferedWriter h = Files.newBufferedWriter(dir.resolve("hands.csv"), StandardCharsets.UTF_8);
             BufferedWriter a = Files.newBufferedWriter(dir.resolve("actions.csv"), StandardCharsets.UTF_8)) {
            h.write(HANDS_HEADER);
            h.newLine();
            a.write(ACTIONS_HEADER);
            a.newLine();
            for (Hand hand : hands) {
                writeHand(hand, h);
                writeActions(hand, a);
            }
        }
        return hands.size();
    }

    private static void writeHand(Hand hand, BufferedWriter out) throws IOException {
        HandReplay replay = new HandReplay(hand);
        String hero = hand.getHeroId();
        PlayerState heroState = hero == null ? null : replay.initialState(hero).orElse(null);
        List<Card> cards = heroState == null ? List.of() : heroState.getHoleCards();
        int net = hero == null ? 0 : replay.netResult(hero);
        int bb = Math.max(1, hand.getBigBlind());
        out.write(String.join(",",
            csv(hand.getHandId()),
            hand.getDate() == null ? "" : hand.getDate().toString(),
            csv(hand.getTableName()),
            Integer.toString(hand.getSmallBlind()),
            Integer.toString(hand.getBigBlind()),
            Integer.toString(hand.getInitialStates().size()),
            csv(hero),
            heroState == null || heroState.getPosition() == null ? "" : heroState.getPosition().name(),
            cards(cards),
            cards.size() == 2 ? HandClass.label(HandClass.of(cards.get(0), cards.get(1))) : "",
            cards(hand.getBoard()),
            Boolean.toString(replay.wentToShowdown()),
            Integer.toString(hero == null ? 0 : replay.investedBy(hero)),
            Integer.toString(net),
            String.format(java.util.Locale.ROOT, "%.2f", net / (double) bb)));
        out.newLine();
    }

    private static void writeActions(Hand hand, BufferedWriter out) throws IOException {
        int seq = 0;
        for (Action action : hand.getActions()) {
            String player = action.getPlayer().getId();
            out.write(String.join(",",
                csv(hand.getHandId()),
                Integer.toString(seq++),
                action.getRound().name(),
                csv(player),
                Boolean.toString(player.equals(hand.getHeroId())),
                action.getType().name(),
                Integer.toString(action.getAmount())));
            out.newLine();
        }
    }

    private static String cards(List<Card> cards) {
        return cards.stream().map(Card::toString).collect(Collectors.joining(" "));
    }

    /** Échappement CSV (RFC 4180) : guillemets si la valeur contient une virgule, un guillemet ou un saut de ligne. */
    static String csv(String value) {
        if (value == null) return "";
        if (value.indexOf(',') < 0 && value.indexOf('"') < 0 && value.indexOf('\n') < 0) return value;
        return '"' + value.replace("\"", "\"\"") + '"';
    }

    public static void main(String[] args) throws IOException {
        Path out = Paths.get(args.length > 0 ? args[0] : "export");
        HistoryManager history = args.length > 1 ? new HistoryManager(Paths.get(args[1])) : new HistoryManager();
        int n = export(history.loadAllHands(), out);
        System.out.println(n + " mains exportées dans " + out.toAbsolutePath()
            + " (hands.csv, actions.csv)");
    }
}
