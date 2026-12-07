package pokerbrain;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import pokerbrain.analyser.statistics.PlayerStatisticsCalculator;
import pokerbrain.analyser.statistics.ResultsAnalysis;
import pokerbrain.lab.HandSimulator;
import pokerbrain.model.history.Hand;
import pokerbrain.simulator.LookupTableGenerator;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ResultsAnalysisTest {

    private static List<Hand> hands;

    @BeforeAll
    static void simulate() {
        hands = HandSimulator.simulate("tag", List.of("fish", "lag", "tag"), 400, 9, LookupTableGenerator.generate(), 200);
    }

    @Test
    void curveSplitsIntoShowdownAndNonShowdown() {
        ResultsAnalysis.Curve c = ResultsAnalysis.curve(hands, HandSimulator.HERO_ID);
        assertEquals(hands.size(), c.size());
        for (int i = 0; i < c.size(); i++) {
            assertEquals(c.total()[i], c.showdown()[i] + c.nonShowdown()[i], 1e-9);
        }
        double bbPer100 = PlayerStatisticsCalculator.calculate(hands, HandSimulator.HERO_ID, 10).getBBPer100();
        assertEquals(bbPer100, c.total()[c.size() - 1] / hands.size() * 100, 1e-9);
    }

    @Test
    void positionsPartitionTheHands() {
        List<ResultsAnalysis.PositionRow> rows = ResultsAnalysis.byPosition(hands, HandSimulator.HERO_ID);
        assertEquals(4, rows.size(), "4 joueurs : CO, BTN, SB, BB");
        assertEquals(hands.size(), rows.stream().mapToInt(ResultsAnalysis.PositionRow::hands).sum());
        // Le total pondéré des winrates par position redonne le winrate global
        double weighted = rows.stream().mapToDouble(r -> r.winRate().bbPer100() * r.hands()).sum() / hands.size();
        ResultsAnalysis.WinRate all = ResultsAnalysis.winRate(hands, HandSimulator.HERO_ID);
        assertEquals(all.bbPer100(), weighted, 1e-9);
        assertTrue(all.ci95() > 0 && Double.isFinite(all.ci95()));
        rows.forEach(r -> assertTrue(r.vpip() >= 0 && r.vpip() <= 100 && r.pfr() <= r.vpip() + 1e-9, r.toString()));
    }
}
