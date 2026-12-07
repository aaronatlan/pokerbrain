package pokerbrain.parser;

import pokerbrain.Log;

import pokerbrain.model.core.Card;
import pokerbrain.model.game.*;
import pokerbrain.model.history.Hand;
import pokerbrain.model.history.PlayerState;

import java.io.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;


public final class HandHistoryParser{
  private static final java.util.regex.Pattern PLAYER_LINE = java.util.regex.Pattern.compile(
      "^(?:Player\\s+)?([^:\\s]+)\\s*:\\s*(.+?)\\s+-\\s+Seat\\s+(\\d+)\\s+-\\s+Stack\\s+(\\d+)\\s+-\\s+Position\\s+(\\w+)\\s*$");
  private static final List<String> SECTION_NAMES = Arrays.asList("HEADER", "PLAYERS", "HOLECARDS", "PREFLOP", "FLOP", "TURN", "RIVER", "SHOWDOWN");

  //Parse un fichier contenant une ou plusieurs mains séparées par ---
  public static List<Hand> parseFile(Path path) throws IOException, ParseException {
    String content = Files.readString(path, java.nio.charset.StandardCharsets.UTF_8);
    return parseMultiple(content);
  }

  /**
   * Version tolérante : une main illisible est ignorée (avec un avertissement)
   * au lieu de faire échouer tout le fichier.
   */
  public static List<Hand> parseFileLenient(Path path) throws IOException {
    String content = Files.readString(path, java.nio.charset.StandardCharsets.UTF_8);
    List<Hand> hands = new ArrayList<>();
    int index = 0;
    for (String block : content.replace("\r\n", "\n").split("\\n---\\s*\\n")) {
      index++;
      block = block.trim();
      if (block.isEmpty()) continue;
      try {
        hands.add(parseSingleHand(block));
      } catch (ParseException | RuntimeException e) {
        Log.warn("[Parser] Main n°" + index + " ignorée dans " + path.getFileName() + " : " + e.getMessage());
      }
    }
    return hands;
  }

  //Parse une chaîne contenant une seule main
  public static Hand parseString(String content) throws ParseException {
    List<Hand> hands = parseMultiple(content);
    if (hands.isEmpty()) {
      throw new ParseException("Aucune main trouvée", 0, "");
    }
    return hands.get(0);
    }

  // Parse une chaîne contenant plusieurs mains séparées par ---
  public static List<Hand> parseMultiple(String content) throws ParseException {
    List<Hand> hands = new ArrayList<>();
    String[] blocks = content.replace("\r\n", "\n").split("\\n---\\s*\\n");
    Log.debug("[Parser] Blocs bruts détectés dans le fichier : " + blocks.length);
    for (String handReaded : blocks) {
      handReaded = handReaded.trim();
      if (handReaded.isEmpty()) {
        continue;
      }
      hands.add(parseSingleHand(handReaded));
    }
    return hands;
  }

  //Parsing d'une main
  private static Hand parseSingleHand(String blockDeJeu) throws ParseException {
    Log.debug("[Parser] Début du parsing d'un nouveau bloc de jeu...");
    String[] lines = blockDeJeu.split("\\n");

    Map<String, List<String>> sections = splitSections(lines);
    Log.debug("[Parser] Sections trouvées dans ce bloc : " + sections.keySet());

    Hand.Builder builder = new Hand.Builder();
    List<Player> players = new ArrayList<>();
    Map<String, Player> byId = new LinkedHashMap<>();
    Map<String, Player> byName = new LinkedHashMap<>();

    parseHeader(sections.getOrDefault("HEADER", Collections.emptyList()), builder);
    parsePlayers(sections.getOrDefault("PLAYERS", Collections.emptyList()), players, byId, byName);
    builder.players(players);

    parseHoleCards(sections.getOrDefault("HOLECARDS", Collections.emptyList()), byId);
    
    // Créer les initialStates APRÈS parseHoleCards pour capturer les cartes
    List<PlayerState> initStates = new ArrayList<>();
    for (Player p : players) {
        initStates.add(PlayerState.of(p));
    }
    builder.initialStates(initStates);

    // Board accumulé au fil des rounds
    List<Card> board = new ArrayList<>();

    if (sections.containsKey("PREFLOP")) {
      parseActions(sections.get("PREFLOP"), BettingRound.PREFLOP, byName, builder, board);
    }
    if (sections.containsKey("FLOP")) {
      parseActions(sections.get("FLOP"), BettingRound.FLOP,byName, builder, board);
    }
    if (sections.containsKey("TURN")) {
      parseActions(sections.get("TURN"), BettingRound.TURN,byName, builder, board);
    }
    if (sections.containsKey("RIVER")) {
      parseActions(sections.get("RIVER"), BettingRound.RIVER, byName, builder, board);
    }

    builder.board(board);

    parseShowdown(sections.getOrDefault("SHOWDOWN", Collections.emptyList()), builder);
    Log.debug("[Parser] Fin du parsing du bloc");
    return builder.build();
  }

  //Méthode de découpage en sections (pour récupérer les sections du jeu)
  private static Map<String, List<String>> splitSections(String[] lines) {
    Map<String, List<String>> sections = new LinkedHashMap<>();
    String currentSection = null;

    for (String line : lines) {
      String lineTrimmed = line.trim();
      if (lineTrimmed.isEmpty()){
        continue;
      } 

      if (SECTION_NAMES.contains(lineTrimmed.toUpperCase())) {
        currentSection = lineTrimmed.toUpperCase();
        sections.putIfAbsent(currentSection, new ArrayList<>());
      } else if (currentSection != null) {
        sections.get(currentSection).add(lineTrimmed);
      }
    }
    return sections;
  }

  //Parsing du HEADER
  private static void parseHeader(List<String> lines, Hand.Builder builder) throws ParseException {
    for (String line : lines) {
      String[] parts = line.split(":", 2);
      if (parts.length < 2) {
        continue;
      }
      String key = parts[0].trim();
      String value = parts[1].trim();

      switch (key) {
        case "HandId":
          builder.handId(value);
          Log.debug("[Parser] HandId identifié : " + value);
          break;
        case "Table":
          builder.tableName(value); 
          break;
        case "SmallBlind":
          builder.smallBlind(Integer.parseInt(value)); 
          break;
        case "BigBlind":
          builder.bigBlind(Integer.parseInt(value)); 
          break;
        case "Hero":
          builder.heroId(value); 
          break;
        case "Date":
          try { builder.date(Instant.parse(value)); }
          catch (Exception e) { /* date optionnelle */ }
                break;
          default: break;
      }
    }
  }

  //Parsing des PLAYERS
  // Format : Player <id>: <nom> - Seat <n> - Stack <s> - Position <p>
  private static void parsePlayers(List<String> lines, List<Player> players,
                                      Map<String, Player> byId,
                                      Map<String, Player> byName) throws ParseException {
    for (int i = 0; i < lines.size(); i++) {
      String line = lines.get(i);
      try {
        // Le nom peut contenir des tirets ("Jean-Paul") : on lit les champs depuis la fin
        java.util.regex.Matcher m = PLAYER_LINE.matcher(line);
        if (!m.matches()) {
          throw new IllegalArgumentException("ligne joueur mal formée");
        }
        String id = m.group(1);
        String name = m.group(2).trim();
        int seat = Integer.parseInt(m.group(3));
        int stack = Integer.parseInt(m.group(4));
        Position pos = Position.valueOf(m.group(5));

        Player p = new Player(id, name, stack);
        p.setSeat(seat);
        p.setPosition(pos);

        players.add(p);
        byId.put(id, p);
        byName.put(name, p);
      } catch (Exception e) {
          throw new ParseException("Format joueur invalide", i, line, e);
        }
    }
  }


  // Parsing des Holes cards au format : <playerId>: <card1> <card2>
  private static void parseHoleCards(List<String> lines, Map<String, Player> byId) throws ParseException {
    for (int i = 0; i < lines.size(); i++) {
      String line = lines.get(i);
      try {
        String[] parts = line.split(":", 2);
        String playerId = parts[0].trim();
        String[] cards = parts[1].trim().split("\\s+");

        Player p = byId.get(playerId);
        if (p == null) {
          throw new ParseException("Joueur inconnu : " + playerId, i, line);
        }

        p.receiveHoleCards(Card.fromString(cards[0]),Card.fromString(cards[1]));
      } catch (ParseException parsingException) {
        throw parsingException;
      } catch (Exception e) {
        throw new ParseException("Format holecards invalide", i, line, e);
      }
    }
  }

  //Parsing des actions au format : <nom>: <ACTION> [<montant>] ainsi que "Board: <cartes>" dans FLOP/TURN/RIVER
  private static void parseActions(List<String> lines, BettingRound round,
                                      Map<String, Player> byName,
                                      Hand.Builder builder,
                                      List<Card> board) throws ParseException {
    for (int i = 0; i < lines.size(); i++) {
      String line = lines.get(i);
      // Ligne Board:
      if (line.startsWith("Board:")) {
        String cardStr = line.substring(6).trim();
        String[] cardTokens = cardStr.split("\\s+");
        for (String token : cardTokens) {
          board.add(Card.fromString(token));
        }
        continue;
      }

      try {
        String[] parts = line.split(":", 2);
        String playerName = parts[0].trim();
        String[] actionParts = parts[1].trim().split("\\s+");

        Player p = byName.get(playerName);
        if (p == null) {
          throw new ParseException("Joueur inconnu : " + playerName, i, line);
        }

        ActionType type = ActionType.valueOf(actionParts[0].toUpperCase());
        Action action;
        if (type.involvesMoney() && actionParts.length > 1) {
          int amount = Integer.parseInt(actionParts[1]);
          action = new Action(p, type, amount, round);
        } else {
          action = new Action(p, type, round);
        }
        builder.addAction(action);
      } catch (ParseException pe) {
        throw pe;
      } catch (Exception e) {
        throw new ParseException("Format action invalide", i, line, e);
      }
    }
  }

//Parsing du SHOWDOWN
/**
* Format :
*   Winner: <playerId>
*   Amount: <n>
*   (peut se répéter pour split pots)
*/
  private static void parseShowdown(List<String> lines, Hand.Builder builder) {
    String currentWinner = null;

    for (String line : lines) {
      if (line.startsWith("Winner:")) {
        currentWinner = line.substring(7).trim();
      } else if (line.startsWith("Amount:") && currentWinner != null) {
        int amount = Integer.parseInt(line.substring(7).trim());
        builder.addWinning(currentWinner, amount);
        currentWinner = null;
      }
    }
  }
}