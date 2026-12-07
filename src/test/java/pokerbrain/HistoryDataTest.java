package pokerbrain;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pokerbrain.analyser.statistics.PlayerStatisticsCalculator;
import pokerbrain.lab.HandSimulator;
import pokerbrain.model.history.Hand;
import pokerbrain.model.history.HandReplay;
import pokerbrain.parser.HandExporter;
import pokerbrain.parser.HistoryManager;
import pokerbrain.simulator.LookupTableGenerator;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HistoryDataTest {

    private static List<Hand> hands;

    @BeforeAll
    static void simulate() {
        hands = HandSimulator.simulate("tag", List.of("fish", "lag"), 300, 5, LookupTableGenerator.generate(), 200);
    }

    @Test
    void simulatedHandsAreZeroSumAndSurviveTheTextFormat(@TempDir Path dir) {
        HistoryManager history = new HistoryManager(dir);
        hands.forEach(history::saveHand);
        List<Hand> loaded = history.loadAllHands();
        assertEquals(hands.size(), loaded.size());
        for (int i = 0; i < hands.size(); i++) {
            HandReplay a = new HandReplay(hands.get(i)), b = new HandReplay(loaded.get(i));
            int sum = 0;
            for (var ps : hands.get(i).getInitialStates()) {
                assertEquals(a.netResult(ps.getId()), b.netResult(ps.getId()));
                sum += a.netResult(ps.getId());
            }
            assertEquals(0, sum, "jetons conservés, main " + i);
        }
    }

    // Deux adversaires du même type : les noms restent distincts et les stats relues restent cohérentes
    @Test
    void duplicateOpponentTypesKeepConsistentStats(@TempDir Path dir) {
        List<Hand> sim = HandSimulator.simulate("tag", List.of("fish", "fish", "tag"), 300, 8,
            LookupTableGenerator.generate(), 200);
        HistoryManager history = new HistoryManager(dir);
        sim.forEach(history::saveHand);
        var stats = PlayerStatisticsCalculator.calculate(history.loadAllHands(), HandSimulator.HERO_ID, 10);
        assertTrue(stats.getWTSD() <= 100, "WTSD " + stats.getWTSD());
        assertEquals(PlayerStatisticsCalculator.calculate(sim, HandSimulator.HERO_ID, 10).getWTSD(), stats.getWTSD(), 1e-9);
    }

    @Test
    void unchangedFilesAreNotParsedAgain(@TempDir Path dir) throws Exception {
        HistoryManager history = new HistoryManager(dir);
        hands.subList(0, 50).forEach(history::saveHand);
        int files = (int) Files.list(dir).count();
        history.loadAllHands();
        assertEquals(files, history.parseCount());
        history.loadAllHands();
        history.countAllHands();
        assertEquals(files, history.parseCount(), "aucune relecture sans modification");

        Path file = Files.list(dir).findFirst().orElseThrow();
        history.saveHand(hands.get(50));
        Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis() + 5000));
        assertEquals(51, history.loadAllHands().size());
        assertTrue(history.parseCount() > files, "le fichier modifié est relu");
    }

    @Test
    void csvExportMatchesTheStatistics(@TempDir Path dir) throws Exception {
        assertEquals(hands.size(), HandExporter.export(hands, dir));
        List<String> rows = Files.readAllLines(dir.resolve("hands.csv"));
        List<String> actions = Files.readAllLines(dir.resolve("actions.csv"));
        assertEquals(HandExporter.HANDS_HEADER, rows.get(0));
        assertEquals(hands.size() + 1, rows.size());
        assertEquals(hands.stream().mapToInt(h -> h.getActions().size()).sum() + 1, actions.size());

        int netCol = List.of(HandExporter.HANDS_HEADER.split(",")).indexOf("hero_net_chips");
        int csvNet = rows.stream().skip(1).mapToInt(r -> Integer.parseInt(r.split(",")[netCol])).sum();
        var stats = PlayerStatisticsCalculator.calculate(hands, HandSimulator.HERO_ID, 10);
        assertEquals(stats.getBBPer100(), csvNet / 10.0 / hands.size() * 100, 1e-9);
    }
}
