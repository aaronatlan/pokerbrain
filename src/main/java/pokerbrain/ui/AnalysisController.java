package pokerbrain.ui;

import pokerbrain.I18n;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import pokerbrain.engine.EquityCalculator;
import pokerbrain.engine.RangeParser;
import pokerbrain.model.core.Card;

import java.util.ArrayList;
import java.util.List;

// Calculateur d'équité : main du héros contre une main exacte (énumération exacte)
// ou contre une range (Monte Carlo).
public class AnalysisController {

    private static final int RANGE_ITERATIONS = 60_000;

    @FXML private TextField heroCard1Field;
    @FXML private TextField heroCard2Field;
    @FXML private TextField board1Field, board2Field, board3Field, board4Field, board5Field;
    @FXML private TextField rangeField;
    @FXML private TextField villainCard1Field;
    @FXML private TextField villainCard2Field;

    @FXML private HBox heroCardsBox;
    @FXML private HBox boardCardsBox;
    @FXML private HBox villainCardsBox;
    @FXML private VBox equityChartContainer;
    @FXML private VBox villainHandBox;
    @FXML private VBox villainRangeBox;

    @FXML private ToggleButton toggleHandMode;
    @FXML private ToggleButton toggleRangeMode;

    @FXML private Label heroEquityLabel;
    @FXML private Label villainEquityLabel;
    @FXML private Label tieLabel;
    @FXML private Label errorLabel;

    @FXML private Button calculateButton;

    private EquityChart equityChart;
    private CardView    heroView1, heroView2;
    private CardView    villainView1, villainView2;
    private CardView[]  boardViews;

    @FXML
    public void initialize() {
        equityChart = new EquityChart();
        equityChartContainer.getChildren().add(equityChart);

        heroView1 = new CardView();
        heroView2 = new CardView();
        heroCardsBox.getChildren().addAll(heroView1, heroView2);

        villainView1 = new CardView();
        villainView2 = new CardView();
        villainCardsBox.getChildren().addAll(villainView1, villainView2);

        boardViews = new CardView[5];
        for (int i = 0; i < 5; i++) {
            boardViews[i] = new CardView();
            boardCardsBox.getChildren().add(boardViews[i]);
        }

        // Prévisualisation en temps réel à chaque frappe clavier
        heroCard1Field.textProperty().addListener((obs, o, val) -> previewCard(heroView1, val));
        heroCard2Field.textProperty().addListener((obs, o, val) -> previewCard(heroView2, val));
        villainCard1Field.textProperty().addListener((obs, o, val) -> previewCard(villainView1, val));
        villainCard2Field.textProperty().addListener((obs, o, val) -> previewCard(villainView2, val));

        TextField[] boardFields = { board1Field, board2Field, board3Field, board4Field, board5Field };
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            boardFields[i].textProperty().addListener((obs, o, val) -> previewCard(boardViews[idx], val));
        }

        // Bascule entre mode "main exacte" et "range"
        toggleHandMode.selectedProperty().addListener((obs, o, selected) -> {
            if (!selected && !toggleRangeMode.isSelected()) { toggleRangeMode.setSelected(true); return; }
            villainHandBox.setVisible(selected);
            villainHandBox.setManaged(selected);
            villainRangeBox.setVisible(!selected);
            villainRangeBox.setManaged(!selected);
            updateToggleStyles();
        });
        toggleRangeMode.selectedProperty().addListener((obs, o, selected) -> {
            if (!selected && !toggleHandMode.isSelected()) { toggleHandMode.setSelected(true); return; }
            villainHandBox.setVisible(!selected);
            villainHandBox.setManaged(!selected);
            villainRangeBox.setVisible(selected);
            villainRangeBox.setManaged(selected);
            updateToggleStyles();
        });
    }

    private void previewCard(CardView view, String notation) {
        if (notation.length() == 2) {
            try { view.showCard(Card.fromString(notation)); errorLabel.setText(""); }
            catch (IllegalArgumentException e) { view.showEmpty(); }
        } else {
            view.showEmpty();
        }
    }

    @FXML
    private void onCalculate() {
        errorLabel.setText("");

        boolean rangeMode = toggleRangeMode.isSelected();
        try {
            Card c1 = parseCard(heroCard1Field.getText(), I18n.t("equity.err.heroCard1"));
            Card c2 = parseCard(heroCard2Field.getText(), I18n.t("equity.err.heroCard2"));
            if (c1.equals(c2)) { errorLabel.setText(I18n.t("equity.err.heroSame")); return; }

            List<Card> heroHand = List.of(c1, c2);
            List<Card> board    = parseBoard();
            List<Card> all = new ArrayList<>(heroHand);
            all.addAll(board);

            List<Card> villainHand = null;
            List<List<Card>> villainRange = null;
            if (rangeMode) {
                villainRange = RangeParser.parse(rangeField.getText());
            } else {
                Card v1 = parseCard(villainCard1Field.getText(), I18n.t("equity.err.villainCard1"));
                Card v2 = parseCard(villainCard2Field.getText(), I18n.t("equity.err.villainCard2"));
                if (v1.equals(v2)) { errorLabel.setText(I18n.t("equity.err.villainSame")); return; }
                villainHand = List.of(v1, v2);
                all.addAll(villainHand);
            }

            // Vérifier qu'aucune carte n'apparaît deux fois
            for (int i = 0; i < all.size(); i++)
                for (int j = i + 1; j < all.size(); j++)
                    if (all.get(i).equals(all.get(j)))
                        throw new IllegalArgumentException(I18n.t("equity.err.duplicate", all.get(i)));

            final List<Card> villainFinal = villainHand;
            final List<List<Card>> rangeFinal = villainRange;
            calculateButton.setDisable(true);
            calculateButton.setText(I18n.t("equity.computing"));
            equityChart.reset();

            Task<double[]> task = new Task<>() {
                @Override protected double[] call() {
                    return rangeFinal != null
                        ? EquityCalculator.calculateVsRange(heroHand, rangeFinal, board, RANGE_ITERATIONS, System.nanoTime())
                        : EquityCalculator.calculate(heroHand, villainFinal, board);
                }
            };
            task.setOnSucceeded(e -> {
                double[] r       = task.getValue();
                double heroEq    = r[0] + r[2] / 2.0;
                double villainEq = r[1] + r[2] / 2.0;
                heroEquityLabel.setText(I18n.t("common.percent", heroEq));
                villainEquityLabel.setText(I18n.t("common.percent", villainEq));
                tieLabel.setText(I18n.t("common.percent", r[2]));
                equityChart.setHeroVillain(heroEq);
                calculateButton.setDisable(false);
                calculateButton.setText(I18n.t("equity.calculate"));
            });
            task.setOnFailed(e -> {
                errorLabel.setText(I18n.t("equity.err.generic", task.getException().getMessage()));
                calculateButton.setDisable(false);
                calculateButton.setText(I18n.t("equity.calculate"));
            });
            Thread t = new Thread(task, "equity-calculator");
            t.setDaemon(true);
            t.start();

        } catch (IllegalArgumentException e) {
            errorLabel.setText(e.getMessage());
        }
    }

    private List<Card> parseBoard() {
        TextField[] fields = { board1Field, board2Field, board3Field, board4Field, board5Field };
        List<Card> board = new ArrayList<>();
        boolean gap = false;
        for (TextField f : fields) {
            String txt = f.getText().trim();
            if (txt.isEmpty()) { gap = true; continue; }
            if (gap) throw new IllegalArgumentException(I18n.t("equity.err.boardGap"));
            board.add(parseCard(txt, I18n.t("equity.err.board")));
        }
        if (board.size() == 1 || board.size() == 2)
            throw new IllegalArgumentException(I18n.t("equity.err.boardSize"));
        return board;
    }

    private Card parseCard(String notation, String fieldName) {
        if (notation == null || notation.isBlank())
            throw new IllegalArgumentException(I18n.t("equity.err.empty", fieldName));
        try {
            return Card.fromString(notation.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(I18n.t("equity.err.invalid", fieldName, notation));
        }
    }

    private void updateToggleStyles() {
        String active   = "-fx-background-color: #8e44ad; -fx-text-fill: white; -fx-font-size: 12px;" +
                          "-fx-background-radius: 4px 0 0 4px; -fx-border-color: #8e44ad; -fx-border-radius: 4px 0 0 4px;";
        String inactive = "-fx-background-color: #0a2e18; -fx-text-fill: #a09070; -fx-font-size: 12px;" +
                          "-fx-background-radius: 0 4px 4px 0; -fx-border-color: #2a7a4e; -fx-border-radius: 0 4px 4px 0;";
        if (toggleHandMode.isSelected()) {
            toggleHandMode.setStyle(active);
            toggleRangeMode.setStyle(inactive);
        } else {
            toggleHandMode.setStyle(inactive.replace("0 4px 4px 0", "4px 0 0 4px"));
            toggleRangeMode.setStyle(active.replace("4px 0 0 4px", "0 4px 4px 0"));
        }
    }

    @FXML private void onBackToMenu() { MainController.goToMenu(); }
}
