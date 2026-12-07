package pokerbrain.parser;

import pokerbrain.Log;
import pokerbrain.model.core.Card;
import pokerbrain.model.game.*;
import pokerbrain.model.history.Hand;
import pokerbrain.model.history.HandReplay;
import pokerbrain.model.history.PlayerState;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Import des historiques PokerStars (Hold'em No Limit, cash game ou tournoi) dans le modèle de
 * l'application, pour analyser de vraies mains avec les statistiques, les leaks et le replay.
 *
 * Conventions :
 * <ul>
 *   <li>le joueur qui reçoit « Dealt to » devient le héros (identifiant {@code hero}) ;</li>
 *   <li>les montants en argent réel sont convertis en centimes, les jetons de tournoi gardés tels quels ;</li>
 *   <li>les positions sont déduites de la grosse blinde, dans l'ordre d'action préflop ;</li>
 *   <li>les antes ne font pas partie du modèle : elles sont retirées du pot gagné, si bien que les
 *       résultats restent cohérents entre joueurs, mais l'ante payée par chacun n'est pas comptée.</li>
 * </ul>
 * Une main qui ne rentre pas dans le modèle (blindes mortes, joueur qui poste hors position, autre
 * variante que le Hold'em No Limit) ou dont les jetons ne s'équilibrent pas est ignorée et comptée.
 */
public final class PokerStarsImporter {

    public record Result(List<Hand> hands, int skipped, List<String> errors) {}

    private static final Pattern HEADER = Pattern.compile("^PokerStars (?:Zoom )?(?:Hand|Game) #(\\d+):.*");
    private static final Pattern BLINDS = Pattern.compile("\\(([$€£]?[\\d.,]+)/([$€£]?[\\d.,]+)(?: [A-Z]{3})?\\)");
    private static final Pattern DATE = Pattern.compile("(\\d{4}/\\d{2}/\\d{2} \\d{1,2}:\\d{2}:\\d{2}) ([A-Z]+)");
    private static final Pattern TABLE = Pattern.compile("^Table '([^']*)'.*Seat #(\\d+) is the button");
    private static final Pattern SEAT = Pattern.compile("^Seat (\\d+): (.+?) \\(([$€£]?[\\d.,]+) in chips(?:, [^)]*)?\\)(.*)$");
    private static final Pattern DEALT = Pattern.compile("^Dealt to (.+?) \\[(\\S\\S) (\\S\\S)\\]");
    private static final Pattern STREET = Pattern.compile("^\\*\\*\\* (FLOP|TURN|RIVER) \\*\\*\\* .*\\[([^\\]]+)\\]\\s*$");
    private static final Pattern UNCALLED = Pattern.compile("^Uncalled bet \\(([$€£]?[\\d.,]+)\\) returned to (.+)$");
    private static final Pattern COLLECTED = Pattern.compile("^(.+?) collected ([$€£]?[\\d.,]+) from .*pot");
    private static final Pattern RAKE = Pattern.compile("Rake ([$€£]?[\\d.,]+)");
    private static final DateTimeFormatter STARS_DATE = DateTimeFormatter.ofPattern("yyyy/MM/dd H:mm:ss");

    private PokerStarsImporter() {}

    public static Result importFile(Path file) throws IOException {
        // Les exports PokerStars sont en UTF-8, parfois avec un BOM
        String text = Files.readString(file, StandardCharsets.UTF_8).replace("﻿", "");
        return parse(text);
    }

    public static Result parse(String text) {
        List<Hand> hands = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        int skipped = 0;
        for (List<String> block : split(text)) {
            try {
                hands.add(parseHand(block));
            } catch (RuntimeException e) {
                skipped++;
                String id = block.isEmpty() ? "?" : block.get(0);
                errors.add(id.length() > 60 ? id.substring(0, 60) : id);
                errors.add("  " + e.getMessage());
                Log.debug("PokerStars", "main ignorée : " + e.getMessage());
            }
        }
        return new Result(hands, skipped, errors);
    }

    private static List<List<String>> split(String text) {
        List<List<String>> blocks = new ArrayList<>();
        List<String> current = null;
        for (String raw : text.replace("\r\n", "\n").split("\n")) {
            String line = raw.strip();
            if (line.startsWith("PokerStars ")) {
                current = new ArrayList<>();
                blocks.add(current);
            }
            if (current != null && !line.isEmpty()) current.add(line);
        }
        return blocks;
    }

    // Une main

    private static Hand parseHand(List<String> lines) {
        String header = lines.get(0);
        Matcher h = HEADER.matcher(header);
        if (!h.matches()) throw new IllegalArgumentException("en-tête inconnu");
        if (!header.contains("Hold'em No Limit")) throw new IllegalArgumentException("variante non prise en charge");

        // Argent réel en centimes ; un tournoi (même avec un buy-in en dollars) se joue en jetons
        int scale = !header.contains("Tournament #") && header.matches(".*[$€£].*") ? 100 : 1;
        Matcher bm = lastMatch(BLINDS, header);
        if (bm == null) throw new IllegalArgumentException("blindes introuvables");
        int sb = amount(bm.group(1), scale), bb = amount(bm.group(2), scale);

        Matcher tm = TABLE.matcher(lines.size() > 1 ? lines.get(1) : "");
        if (!tm.find()) throw new IllegalArgumentException("ligne de table introuvable");
        String tableName = tm.group(1);

        // Sièges (avant les cartes)
        Map<String, Player> byName = new LinkedHashMap<>();
        Map<String, Integer> seatOf = new HashMap<>();
        int i = 2;
        for (; i < lines.size() && lines.get(i).startsWith("Seat "); i++) {
            Matcher sm = SEAT.matcher(lines.get(i));
            if (!sm.matches()) continue;
            if (sm.group(4).contains("sitting out")) continue;
            String name = sm.group(2);
            Player p = new Player("s" + sm.group(1), name, amount(sm.group(3), scale));
            p.setSeat(Integer.parseInt(sm.group(1)));
            byName.put(name, p);
            seatOf.put(name, Integer.parseInt(sm.group(1)));
        }
        if (byName.size() < 2) throw new IllegalArgumentException("moins de deux joueurs");

        String sbPoster = null, bbPoster = null, hero = null;
        int antes = 0;
        List<Action> actions = new ArrayList<>();
        List<Card> board = new ArrayList<>();
        Map<String, Integer> winnings = new LinkedHashMap<>();
        Map<String, Integer> contrib = new HashMap<>();
        BettingRound round = BettingRound.PREFLOP;
        int rake = 0;
        boolean summary = false;

        for (; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.startsWith("*** SUMMARY")) { summary = true; continue; }
            if (summary) {
                Matcher rm = RAKE.matcher(line);
                if (line.startsWith("Total pot") && rm.find()) rake = amount(rm.group(1), scale);
                continue;
            }
            Matcher m;
            if ((m = DEALT.matcher(line)).find()) {
                hero = m.group(1);
                player(byName, hero).receiveHoleCards(Card.fromString(m.group(2)), Card.fromString(m.group(3)));
                continue;
            }
            if ((m = STREET.matcher(line)).find()) {
                round = BettingRound.valueOf(m.group(1));
                for (String c : m.group(2).trim().split("\\s+")) board.add(Card.fromString(c));
                contrib.clear();
                continue;
            }
            if ((m = UNCALLED.matcher(line)).find()) {
                winnings.merge(m.group(2), amount(m.group(1), scale), Integer::sum);
                continue;
            }
            if ((m = COLLECTED.matcher(line)).find()) {
                winnings.merge(m.group(1), amount(m.group(2), scale), Integer::sum);
                continue;
            }
            int colon = actorEnd(line, byName.keySet());
            if (colon < 0) continue; // chat, connexions, « *** SHOW DOWN *** »…
            String name = line.substring(0, colon);
            String rest = line.substring(colon + 2);
            Player p = player(byName, name);

            if (rest.startsWith("posts small blind ")) { sbPoster = name; blind(contrib, name, rest, scale); continue; }
            if (rest.startsWith("posts big blind ")) {
                if (bbPoster != null) throw new IllegalArgumentException("blinde postée hors position");
                bbPoster = name; blind(contrib, name, rest, scale); continue;
            }
            if (rest.startsWith("posts the ante ")) { antes += amount(rest.substring(15), scale); continue; }
            if (rest.startsWith("posts ")) throw new IllegalArgumentException("blinde morte : " + rest);
            if (rest.startsWith("shows [")) {
                String[] cards = rest.substring(7, rest.indexOf(']')).split(" ");
                if (!name.equals(hero) && p.getHoleCards().isEmpty() && cards.length == 2) {
                    p.receiveHoleCards(Card.fromString(cards[0]), Card.fromString(cards[1]));
                }
                continue;
            }
            Action a = action(p, rest, round, contrib, name, scale);
            if (a != null) actions.add(a);
        }

        if (hero == null) throw new IllegalArgumentException("pas de « Dealt to » (main observée)");
        if (bbPoster == null) throw new IllegalArgumentException("pas de grosse blinde");
        assignPositions(byName, seatOf, bbPoster, sbPoster);

        // Identifiant « hero » pour le joueur de l'historique (les écrans de stats le cherchent)
        Player heroPlayer = byName.get(hero);
        Player renamed = new Player("hero", hero, heroPlayer.getStack());
        renamed.setSeat(heroPlayer.getSeat());
        renamed.setPosition(heroPlayer.getPosition());
        renamed.receiveHoleCards(heroPlayer.getHoleCards().get(0), heroPlayer.getHoleCards().get(1));
        byName.put(hero, renamed);
        List<Action> remapped = new ArrayList<>();
        for (Action a : actions) {
            Player owner = a.getPlayer() == heroPlayer ? renamed : a.getPlayer();
            remapped.add(a.getType().involvesMoney() && a.getAmount() > 0
                ? new Action(owner, a.getType(), a.getAmount(), a.getRound())
                : new Action(owner, a.getType(), a.getRound()));
        }

        // Les antes ne sont pas dans le modèle : on les retire du pot remporté
        if (antes > 0) {
            int left = antes;
            for (Map.Entry<String, Integer> e : winnings.entrySet()) {
                int take = Math.min(left, e.getValue());
                e.setValue(e.getValue() - take);
                left -= take;
            }
        }

        List<Player> players = new ArrayList<>(byName.values());
        players.sort(Comparator.comparingInt(Player::getSeat));
        List<PlayerState> states = new ArrayList<>();
        for (Player p : players) states.add(PlayerState.of(p));

        Hand.Builder builder = new Hand.Builder().handId("ps-" + h.group(1)).heroId("hero").tableName(tableName)
            .smallBlind(sb).bigBlind(bb).date(date(header)).players(players).initialStates(states).board(board);
        remapped.forEach(builder::addAction);
        for (Map.Entry<String, Integer> e : winnings.entrySet()) {
            if (e.getValue() > 0) builder.addWinning(byName.get(e.getKey()).getId(), e.getValue());
        }
        Hand hand = builder.build();
        checkChips(hand, rake);
        return hand;
    }

    private static Matcher lastMatch(Pattern p, String s) {
        Matcher m = p.matcher(s);
        int start = -1;
        while (m.find()) start = m.start();
        if (start < 0) return null;
        m = p.matcher(s);
        m.find(start);
        return m;
    }

    // Longueur du nom de joueur en début de ligne (« nom: action »), ou -1
    private static int actorEnd(String line, Set<String> names) {
        int best = -1;
        for (String n : names) {
            if (line.startsWith(n + ": ") && n.length() > best) best = n.length();
        }
        return best;
    }

    private static Player player(Map<String, Player> byName, String name) {
        Player p = byName.get(name);
        if (p == null) throw new IllegalArgumentException("joueur inconnu : " + name);
        return p;
    }

    private static void blind(Map<String, Integer> contrib, String name, String rest, int scale) {
        String value = rest.substring(rest.lastIndexOf(' ') + 1);
        contrib.merge(name, amount(value, scale), Integer::sum);
    }

    private static Action action(Player p, String rest, BettingRound round, Map<String, Integer> contrib,
                                 String name, int scale) {
        String r = rest.replace(" and is all-in", "");
        if (r.equals("folds")) return new Action(p, ActionType.FOLD, round);
        if (r.equals("checks")) return new Action(p, ActionType.CHECK, round);
        if (r.startsWith("calls ")) {
            int amt = amount(r.substring(6), scale);
            contrib.merge(name, amt, Integer::sum);
            return new Action(p, ActionType.CALL, amt, round);
        }
        if (r.startsWith("bets ")) {
            int amt = amount(r.substring(5), scale);
            contrib.merge(name, amt, Integer::sum);
            return new Action(p, ActionType.BET, amt, round);
        }
        if (r.startsWith("raises ")) {
            int to = amount(r.substring(r.lastIndexOf(" to ") + 4), scale);
            int added = to - contrib.getOrDefault(name, 0);
            contrib.put(name, to);
            return new Action(p, ActionType.RAISE, added, round);
        }
        return null; // « doesn't show hand », « mucks hand », « is sitting out »…
    }

    // Positions dans l'ordre d'action préflop, en partant du joueur après la grosse blinde
    private static void assignPositions(Map<String, Player> byName, Map<String, Integer> seatOf,
                                        String bbPoster, String sbPoster) {
        List<String> clockwise = new ArrayList<>(byName.keySet());
        clockwise.sort(Comparator.comparingInt(seatOf::get));
        int n = clockwise.size();
        if (n > 10) throw new IllegalArgumentException("plus de 10 joueurs");
        List<Position> order = new PositionManager(n).getActivePositions();
        int bbIndex = clockwise.indexOf(bbPoster);
        for (int k = 0; k < n; k++) {
            String name = clockwise.get((bbIndex + 1 + k) % n);
            byName.get(name).setPosition(order.get(k));
        }
        Position expectedSb = n == 2 ? Position.BTN : Position.SB;
        if (sbPoster == null || byName.get(sbPoster).getPosition() != expectedSb) {
            throw new IllegalArgumentException("petite blinde absente ou hors position");
        }
    }

    private static Instant date(String header) {
        // « 2026/03/15 3:15:30 CET [2026/03/14 21:15:30 ET] » : l'heure ET entre crochets si elle existe
        Matcher m = DATE.matcher(header);
        String value = null, zone = null;
        while (m.find()) { value = m.group(1); zone = m.group(2); }
        if (value == null) return Instant.now();
        ZoneId z = switch (zone) {
            case "ET" -> ZoneId.of("America/New_York");
            case "CET", "CEST" -> ZoneId.of("Europe/Paris");
            case "GMT", "UTC", "WET" -> ZoneOffset.UTC;
            default -> ZoneOffset.UTC;
        };
        return LocalDateTime.parse(value, STARS_DATE).atZone(z).toInstant();
    }

    static int amount(String text, int scale) {
        String clean = text.replaceAll("[$€£,]", "").trim();
        return new BigDecimal(clean).multiply(BigDecimal.valueOf(scale)).setScale(0, java.math.RoundingMode.HALF_UP)
            .intValueExact();
    }

    // Jetons conservés : la somme des résultats nets vaut moins le rake
    private static void checkChips(Hand hand, int rake) {
        HandReplay replay = new HandReplay(hand);
        int sum = 0;
        for (PlayerState ps : hand.getInitialStates()) sum += replay.netResult(ps.getId());
        if (sum != -rake) {
            throw new IllegalArgumentException("jetons non conservés (" + sum + " au lieu de " + (-rake) + ")");
        }
    }
}
