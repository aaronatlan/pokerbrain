package pokerbrain.parser;

import pokerbrain.Log;

import pokerbrain.model.history.Hand;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.stream.Stream;

/**
 * Gère la persistence des mains sur disque, organisées par jou
 *
 * STRUCTURE DES FICHIERS :
 *   ~/.pokerbrain/history/
 *   ├── 2026-02-15.txt    ← toutes les mains du 15 février
 *   ├── 2026-04-16.txt    ← toutes les mains du 16 avril
 *   
 *
 * Chaque fichier contient N mains au format PokerBrain séparées par "---"
 * HandHistoryParser les relit, HandHistoryWriter les écrit
 *
 * USAGE :
 *   HistoryManager mgr = new HistoryManager();
 *
 *   // Sauvegarder une main (append au fichier du jour)
 *   mgr.saveHand(hand);
 *
 *   // Charger toutes les mains de tous les jours
 *   List<Hand> allHands = mgr.loadAllHands();
 *
 *   // Charger les mains d'un jour précis
 *   List<Hand> today = mgr.loadHandsForDate(LocalDate.now());
 *
 *   // Lister les fichiers disponibles
 *   List<LocalDate> dates = mgr.getAvailableDates();
 */
public final class HistoryManager {

  private static final String DIR_NAME = ".pokerbrain";
  private static final String HISTORY_DIR = "history";

  private final Path historyDir;

  /**
   * Cache des fichiers déjà lus : un fichier n'est relu que si sa date de modification
   * ou sa taille a changé. Les statistiques et la liste des mains, rouvertes à chaque
   * passage dans le menu, ne reparsent ainsi que le fichier du jour.
   */
  private record CachedFile(FileTime modified, long size, List<Hand> hands) {}
  private final Map<Path, CachedFile> cache = new HashMap<>();
  private int parses;

  //Constructeur qui va créer le dossier d'historique dans le home de l'utilisateur.
  public HistoryManager() {
    this(Paths.get(System.getProperty("user.home"), DIR_NAME, HISTORY_DIR));
  }

  public HistoryManager(Path historyDir) {
    this.historyDir = historyDir;
    Log.debug("[HistoryManager] Dossier d'historique initialisé et valide : " + historyDir.toAbsolutePath());
    try {
      Files.createDirectories(historyDir);
    } catch (IOException e) {
      Log.warn("[HistoryManager] Impossible de créer " + historyDir + " : " + e.getMessage());
    }
  }


  //Principe de sauvegarde
  /**
  * Sauvegarde une main dans le fichier du jour correspondant à sa date de jouabilité
  * Si la main n'a pas de date, utilise la date courante
  * Le fichier est créé s'il n'existe pas, sinon la main est ajoutée à la fin
  */
  public void saveHand(Hand hand) {
    if (hand == null) return;

    LocalDate date = extractDate(hand);
    Path filePath = getFileForDate(date);
    Log.debug("[HistoryManager] Tentative de sauvegarde de la main " + hand.getHandId() + " pour la date : " + date);

    try {
      HandHistoryWriter.appendToFile(hand, filePath);
    } catch (IOException e) {
      Log.warn("[HistoryManager] Erreur sauvegarde main " + hand.getHandId()
        + " dans " + filePath + " : " + e.getMessage());
    }
  }

  //Charge toutes les mains de tous les fichiers d'historique triés par date
  public List<Hand> loadAllHands() {
    List<Hand> allHands = new ArrayList<>();

    List<Path> files = listHistoryFiles();
    Log.debug("[HistoryManager] Chargement global : " + files.size() + " fichiers historiques trouvés (.txt).");
    for (Path file : files) {
      List<Hand> hands = loadFile(file);
      allHands.addAll(hands);
    }
    Log.debug("[HistoryManager] Fin du chargement global. Total de mains chargées en mémoire : " + allHands.size());
    return allHands;
  }

  //Charger les mains d'une certaines dates
  public List<Hand> loadHandsForDate(LocalDate date) {
    Path filePath = getFileForDate(date);
    if (!Files.exists(filePath)){ 
      return Collections.emptyList();
    }
    return loadFile(filePath);
  }

  //Charger les mains d'un fichier donné (depuis le cache s'il n'a pas changé)
  private synchronized List<Hand> loadFile(Path file) {
    try {
      FileTime modified = Files.getLastModifiedTime(file);
      long size = Files.size(file);
      CachedFile cached = cache.get(file);
      if (cached != null && cached.modified().equals(modified) && cached.size() == size) {
        return cached.hands();
      }
      List<Hand> hands = List.copyOf(HandHistoryParser.parseFileLenient(file));
      parses++;
      cache.put(file, new CachedFile(modified, size, hands));
      return hands;
    } catch (Exception e) {
      Log.warn("[HistoryManager] Erreur lecture " + file + " : " + e.getMessage());
      return Collections.emptyList();
    }
  }

  /** Nombre de fichiers effectivement parsés depuis la création (pour les tests du cache). */
  public synchronized int parseCount() {
    return parses;
  }

  //Informations des mains
  public List<LocalDate> getAvailableDates() {
    List<LocalDate> dates = new ArrayList<>();

    for (Path file : listHistoryFiles()) {
      String name = file.getFileName().toString();
      if (name.endsWith(".txt")) {
        String dateStr = name.substring(0, name.length() - 4);
        try {
          dates.add(LocalDate.parse(dateStr));
        } catch (Exception e) {
          //ingorer si nom pas ok
        }
      }
    }
    Collections.sort(dates);
    return dates;
  }

  //Compter le nombre total de mains sauvegardées sur disque.
  public int countAllHands() {
    int count = 0;
    for (Path file : listHistoryFiles()) {
      count += loadFile(file).size();
    }
    return count;
  }

  //Renvoie le chemin du dossier d'historiqu
  public Path getHistoryDir() {
    return historyDir;
  }

  //Helpers

  //Nom du fichier pour une date : "2026-04-21.txt"
  private Path getFileForDate(LocalDate date) {
    return historyDir.resolve(date.toString() + ".txt");
  }

  //Extrait la date d'une Hand. Fallback : aujourd'hui.
  private LocalDate extractDate(Hand hand) {
    Instant instant = hand.getDate();
      if (instant == null) {
        return LocalDate.now();
      }
    return instant.atZone(ZoneId.systemDefault()).toLocalDate();
  }

  //Liste tous les fichiers .txt dans le dossier d'historique, triés par nom.
  private List<Path> listHistoryFiles() {
    List<Path> files = new ArrayList<>();
    if (!Files.isDirectory(historyDir)) {
      return files;
    }

    try (Stream<Path> stream = Files.list(historyDir)) {
      stream.filter(p -> p.toString().endsWith(".txt"))
        .sorted()
          .forEach(files::add);
    } catch (IOException e) {
      Log.warn("[HistoryManager] Erreur listing " + historyDir + " : " + e.getMessage());
    }
    return files;
  }
}
