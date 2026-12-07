package pokerbrain.ui;

import pokerbrain.I18n;
import javafx.fxml.FXML;
import javafx.geometry.Side;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.layout.GridPane;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import pokerbrain.parser.PokerStarsImporter;
import pokerbrain.analyser.statistics.ResultsAnalysis;
import pokerbrain.parser.HandExporter;

import java.io.File;
import java.io.IOException;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;
import pokerbrain.analyser.leaks.Leak;
import pokerbrain.analyser.leaks.LeakDetector;
import pokerbrain.analyser.leaks.LeakSeverity;
import pokerbrain.analyser.statistics.PlayerStatistics;
import pokerbrain.analyser.statistics.PlayerStatisticsCalculator;
import pokerbrain.model.history.Hand;
import pokerbrain.model.history.HandReplay;

import java.util.LinkedHashMap;
import java.util.List;

// Affiche les statistiques de jeu d'un joueur (VPIP, PFR, …) et détecte les fuites de jeu.
// Les données sont injectées par le moteur via loadStats() après analyse des mains.
public class StatisticsController {

    @FXML private Label vpipLabel, pfrLabel, threeBetLabel, wtsdLabel, wsdLabel, bbPer100Label;
    @FXML private Label handsPlayedLabel, totalGainLabel, biggestHandLabel;
    @FXML private VBox  leaksContainer;
    @FXML private VBox  statsChartContainer;
    @FXML private VBox  curveContainer;
    @FXML private GridPane positionGrid;
    @FXML private Label winRateLabel, exportLabel;

    private static final String HERO = "hero";
    private static final int MAX_CURVE_POINTS = 600;

    private EquityChart winrateChart;
    private LineChart<Number, Number> curveChart;

    @FXML
    public void initialize() {
        winrateChart = new EquityChart();
        statsChartContainer.getChildren().add(winrateChart);

        NumberAxis x = new NumberAxis();
        x.setLabel(I18n.t("stats.axis.hands"));
        x.setForceZeroInRange(false);
        NumberAxis y = new NumberAxis();
        y.setLabel("BB");
        curveChart = new LineChart<>(x, y);
        curveChart.setCreateSymbols(false);
        curveChart.setAnimated(false);
        curveChart.setPrefHeight(260);
        curveChart.setLegendSide(Side.BOTTOM);
        var css = getClass().getResource("/pokerbrain/ui/css/charts.css");
        if (css != null) curveChart.getStylesheets().add(css.toExternalForm());
        curveContainer.getChildren().add(curveChart);

        loadFromHistory();
    }

    // Courbe de gains : total, au showdown, sans showdown
    private void showCurve(List<Hand> hands) {
        ResultsAnalysis.Curve c = ResultsAnalysis.curve(hands, HERO);
        int step = Math.max(1, c.size() / MAX_CURVE_POINTS);
        XYChart.Series<Number, Number> total = new XYChart.Series<>(), sd = new XYChart.Series<>(),
            nsd = new XYChart.Series<>();
        total.setName(I18n.t("stats.series.total"));
        sd.setName(I18n.t("stats.series.showdown"));
        nsd.setName(I18n.t("stats.series.noShowdown"));
        total.getData().add(new XYChart.Data<>(0, 0));
        sd.getData().add(new XYChart.Data<>(0, 0));
        nsd.getData().add(new XYChart.Data<>(0, 0));
        for (int i = 0; i < c.size(); i++) {
            if ((i + 1) % step != 0 && i != c.size() - 1) continue;
            total.getData().add(new XYChart.Data<>(i + 1, c.total()[i]));
            sd.getData().add(new XYChart.Data<>(i + 1, c.showdown()[i]));
            nsd.getData().add(new XYChart.Data<>(i + 1, c.nonShowdown()[i]));
        }
        curveChart.getData().setAll(List.of(total, sd, nsd));
        NumberAxis x = (NumberAxis) curveChart.getXAxis();
        x.setAutoRanging(false);
        x.setLowerBound(0);
        x.setUpperBound(Math.max(1, c.size()));
        x.setTickUnit(Math.max(1, niceStep(c.size() / 8.0)));

        ResultsAnalysis.WinRate wr = ResultsAnalysis.winRate(hands, HERO);
        winRateLabel.setText(wr.hands() < 2 ? "" : I18n.t("stats.winrate",
            wr.bbPer100(), wr.ci95(), wr.hands()));
    }

    // Pas de graduation lisible : 1, 2 ou 5 fois une puissance de 10
    private static double niceStep(double raw) {
        if (raw <= 1) return 1;
        double p = Math.pow(10, Math.floor(Math.log10(raw)));
        double m = raw / p;
        return (m <= 1 ? 1 : m <= 2 ? 2 : m <= 5 ? 5 : 10) * p;
    }

    // Tableau par position
    private void showPositions(List<Hand> hands) {
        positionGrid.getChildren().clear();
        String[] headers = {I18n.t("stats.col.position"), I18n.t("stats.col.hands"), "VPIP", "PFR", "BB/100"};
        for (int c = 0; c < headers.length; c++) {
            positionGrid.add(cell(headers[c], "#a09070", true), c, 0);
        }
        int row = 1;
        for (ResultsAnalysis.PositionRow r : ResultsAnalysis.byPosition(hands, HERO)) {
            ResultsAnalysis.WinRate wr = r.winRate();
            String color = wr.bbPer100() >= 0 ? "#2ecc71" : "#e74c3c";
            positionGrid.add(cell(r.position().getCode(), "white", true), 0, row);
            positionGrid.add(cell(Integer.toString(r.hands()), "white", false), 1, row);
            positionGrid.add(cell(I18n.t("common.percent0", r.vpip()), "white", false), 2, row);
            positionGrid.add(cell(I18n.t("common.percent0", r.pfr()), "white", false), 3, row);
            positionGrid.add(cell(Double.isNaN(wr.ci95()) ? String.format(pokerbrain.I18n.locale(), "%+.0f", wr.bbPer100())
                : String.format(pokerbrain.I18n.locale(), "%+.0f ± %.0f", wr.bbPer100(), wr.ci95()), color, false), 4, row);
            row++;
        }
    }

    private static Label cell(String text, String color, boolean bold) {
        Label l = new Label(text);
        l.setStyle("-fx-text-fill: " + color + "; -fx-font-size: 12px;" + (bold ? " -fx-font-weight: bold;" : ""));
        return l;
    }

    // Import d'historiques PokerStars : les mains déjà présentes (même identifiant) sont ignorées
    @FXML
    private void onImportPokerStars() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(I18n.t("stats.import.title"));
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(I18n.t("stats.import.filter"), "*.txt"));
        List<File> files = chooser.showOpenMultipleDialog(curveContainer.getScene().getWindow());
        if (files == null || files.isEmpty()) return;
        importFiles(files);
    }

    /** Importe des fichiers PokerStars dans l'historique, puis rafraîchit l'écran. */
    public void importFiles(List<File> files) {
        java.util.Set<String> known = new java.util.HashSet<>();
        for (Hand h : SessionData.getAllHands()) known.add(h.getHandId());
        int added = 0, duplicates = 0, skipped = 0;
        for (File f : files) {
            try {
                PokerStarsImporter.Result r = PokerStarsImporter.importFile(f.toPath());
                skipped += r.skipped();
                for (Hand h : r.hands()) {
                    if (!known.add(h.getHandId())) { duplicates++; continue; }
                    SessionData.getHistoryManager().saveHand(h);
                    added++;
                }
            } catch (IOException e) {
                exportLabel.setText(I18n.t("stats.import.unreadable", f.getName()));
                return;
            }
        }
        exportLabel.setText(I18n.t("stats.import.done", added) + (duplicates > 0 ? I18n.t("stats.import.duplicates", duplicates) : "")
            + (skipped > 0 ? I18n.t("stats.import.skipped", skipped) : ""));
        clearLeaks();
        loadFromHistory();
    }

    @FXML
    private void onExportCsv() {
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle(I18n.t("stats.export.title"));
        File dir = chooser.showDialog(curveContainer.getScene().getWindow());
        if (dir == null) return;
        try {
            int n = HandExporter.export(SessionData.getAllHands(), dir.toPath());
            exportLabel.setText(I18n.t("stats.export.done", n));
        } catch (IOException e) {
            exportLabel.setText(I18n.t("stats.export.failed", e.getMessage()));
        }
    }

    private void loadFromHistory() {
        List<Hand> hands = SessionData.getAllHands();

        showCurve(hands);
        showPositions(hands);
        if (hands.isEmpty()) {
            handsPlayedLabel.setText("0");
            totalGainLabel.setText(I18n.t("stats.noHand"));
            biggestHandLabel.setText("—");
            addLeak(false, I18n.t("stats.noData"),
                I18n.t("stats.noData.desc", SessionData.getHistoryManager().getHistoryDir()));
            return;
        }

        PlayerStatistics stats = PlayerStatisticsCalculator.calculate(hands, "hero", 10);
        loadStats(stats.getVPIP(), stats.getPFR(), stats.getThreeBet(),
                  stats.getWTSD(), stats.getWSD(), stats.getBBPer100(),
                  stats.getHandsPlayed(), stats.getTotalWinningsInBB());

        // Plus gros pot gagné par le héros (en BB)
        double best = 0;
        for (Hand h : hands) {
            if (!"hero".equals(h.getHeroId()) || h.getBigBlind() <= 0) continue;
            best = Math.max(best, new HandReplay(h).netResult("hero") / (double) h.getBigBlind());
        }
        biggestHandLabel.setText(best > 0 ? String.format(I18n.locale(), "+%.1f BB", best) : I18n.t("stats.noWin"));

        clearLeaks();
        List<Leak> leaks = LeakDetector.detect(stats);
        for (Leak leak : leaks) {
            addLeak(leak.getSeverity() != LeakSeverity.INFO,
                    leak.getCategory() + " · " + leak.getSeverity().getLabel(),
                    leak.getMessage() + "\n" + leak.getSuggestion());
        }
        if (leaks.isEmpty()) {
            addLeak(false, I18n.t("stats.noLeak"), I18n.t("stats.noLeak.desc"));
        }
    }

    public void loadStats(double vpip, double pfr, double threeBet,
                          double wtsd, double wsd, double bbPer100,
                          int handsPlayed, double totalGain) {
        vpipLabel.setText(I18n.t("common.percent0", vpip));
        pfrLabel.setText(I18n.t("common.percent0", pfr));
        threeBetLabel.setText(I18n.t("common.percent0", threeBet));
        wtsdLabel.setText(I18n.t("common.percent0", wtsd));
        wsdLabel.setText(I18n.t("common.percent0", wsd));
        bbPer100Label.setText(String.format(pokerbrain.I18n.locale(), "%+.1f", bbPer100));
        // BB/100 en vert si positif, rouge si négatif
        bbPer100Label.setStyle("-fx-text-fill: " + (bbPer100 >= 0 ? "#2ecc71" : "#e74c3c")
                + "; -fx-font-size: 24px; -fx-font-weight: bold;");

        handsPlayedLabel.setText(String.valueOf(handsPlayed));
        totalGainLabel.setText(String.format(pokerbrain.I18n.locale(), "%+.1f BB", totalGain));
        totalGainLabel.setStyle("-fx-text-fill: " + (totalGain >= 0 ? "#2ecc71" : "#e74c3c") + "; -fx-font-size: 12px; -fx-font-weight: bold;");

        var chartData = new LinkedHashMap<String, Double>();
        chartData.put("VPIP", vpip); chartData.put("PFR", pfr); chartData.put("3-Bet", threeBet);
        chartData.put("WTSD", wtsd); chartData.put("W$SD", wsd);
        winrateChart.setEquities(chartData);
    }

    // Ajoute une fuite (warning=true) ou un bon point (warning=false) dans le panneau de conseils
    public void addLeak(boolean warning, String title, String description) {
        String color = warning ? "#e67e22" : "#2ecc71";

        Label titleLabel = new Label(title);
        titleLabel.setStyle("-fx-text-fill: " + color + "; -fx-font-size: 13px; -fx-font-weight: bold;");

        Label descLabel = new Label(description);
        descLabel.setWrapText(true);
        descLabel.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        descLabel.setStyle("-fx-text-fill: #a09070; -fx-font-size: 12px;");

        VBox box = new VBox(4, titleLabel, descLabel);
        box.setStyle("-fx-background-color: #0f3020; -fx-background-radius: 6px;"
                + "-fx-border-color: " + color + "; -fx-border-radius: 6px;"
                + "-fx-border-width: 0 0 0 3px; -fx-padding: 8 12 8 12;");
        leaksContainer.getChildren().add(box);
    }

    public void clearLeaks() { leaksContainer.getChildren().clear(); }

    @FXML private void onLoadData()    { clearLeaks(); loadFromHistory();}
    @FXML private void onBackToMenu()  { MainController.goToMenu(); }
}
